package com.igorcv88.samsungcameraenhancer;

import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.HardwareBuffer;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaRecorder;
import android.opengl.EGL14;
import android.opengl.EGLContext;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.util.Size;
import android.view.Surface;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * R10 read-only topology observer. No frame readback or writes,
 * source dumps, native pointers, or arbitrary argument serialization.
 * IDs are Java object identity hashes within a process, not native handles.
 */
final class PipelineAudit {
    private final String prefix;
    private final boolean snapchat;
    private final ThreadLocal<GlRoute> gl = ThreadLocal.withInitial(GlRoute::new);
    private final Map<EGLSurface, String> eglWindows = Collections.synchronizedMap(new HashMap<>());
    private volatile long encoderEpoch;
    private final Map<Image, String> sampledImages = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<HardwareBuffer, String> cameraBuffers =
            Collections.synchronizedMap(new WeakHashMap<>());
    private final AuditPolicy.Sampler imageSample = new AuditPolicy.Sampler(350, 96);
    private final ClassLoader loader;
    private final Map<String, AuditPolicy.Sampler> budgets = new ConcurrentHashMap<>();
    private final Map<Object, Boolean> videoEncoders = Collections.synchronizedMap(new WeakHashMap<>());
    private final Method surfaceSize, surfaceFormat, surfaceDataspace;

    static void install(String pkg, String process, ClassLoader loader) {
        try {
            new PipelineAudit(pkg, process, loader).install();
        } catch (Throwable e) {
            Log.w("SCEAudit", "PIPELINE init_failed error=" + e.getClass().getSimpleName());
        }
    }

    private PipelineAudit(String pkg, String process, ClassLoader loader) {
        snapchat = "com.snapchat.android".equals(pkg);
        this.prefix = "pkg=" + pkg + " proc=" + process + " PIPELINE ";
        this.loader = loader;
        surfaceSize = surfaceMethod("getSurfaceSize");
        surfaceFormat = surfaceMethod("getSurfaceFormat");
        surfaceDataspace = surfaceMethod("getSurfaceDataspace");
    }

    private Method surfaceMethod(String name) {
        try {
            Class<?> c = Class.forName("android.hardware.camera2.utils.SurfaceUtils");
            Method m = c.getDeclaredMethod(name, Surface.class);
            m.setAccessible(true);
            return m;
        } catch (Throwable e) { return null; }
    }

    private static String id(Object object) {
        return object == null ? "-" : Integer.toHexString(System.identityHashCode(object));
    }

    private void line(String s) {
        try { Log.i("SCEAudit", prefix + "elapsed_ms=" + SystemClock.elapsedRealtime() + " " + s); }
        catch (Throwable ignored) {}
    }

    private boolean take(String key) {
        return budgets.computeIfAbsent(key, k -> new AuditPolicy.Sampler(0, 64))
                .take(SystemClock.elapsedRealtime());
    }

    interface Observer { void run(XC_MethodHook.MethodHookParam p) throws Throwable; }

    private XC_MethodHook observe(String kind, Observer action) {
        return new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                try {
                    if (!p.hasThrowable() && take(kind)) action.run(p);
                } catch (Throwable e) {
                    if (take("error_" + kind))
                        line("error kind=" + kind + " type=" + e.getClass().getSimpleName());
                }
            }
        };
    }

    private void hook(Class<?> c, String name, String kind, Observer observer) {
        try {
            int n = XposedBridge.hookAllMethods(c, name, observe(kind, observer)).size();
            line("hook class=" + c.getName() + " method=" + name + " count=" + n);
        } catch (Throwable e) {
            line("hook_unavailable class=" + c.getName() + " method=" + name
                    + " error=" + e.getClass().getSimpleName());
        }
    }

    private Object surfaceValue(Method m, Surface s) {
        if (m == null) return null;
        try { return m.invoke(null, s); }
        catch (Throwable e) { return null; }
    }

    private String describeSurface(Surface s) {
        if (s == null) return "surface=-";
        Object size = surfaceValue(surfaceSize, s);
        Object format = surfaceValue(surfaceFormat, s);
        Object dataspace = surfaceValue(surfaceDataspace, s);
        String detail = "surface=" + id(s);
        if (size instanceof Size v) detail += " size=" + v.getWidth() + "x" + v.getHeight();
        if (format instanceof Integer v) detail += " format=" + v;
        if (dataspace instanceof Integer v) detail += " dataspace=" + v;
        return detail;
    }

    private static String numericFormat(MediaFormat f) {
        StringBuilder out = new StringBuilder();
        for (String key : new String[]{"width","height","frame-rate","bitrate","profile","level",
                "color-format","color-standard","color-range","color-transfer"}) {
            try {
                if (f.containsKey(key)) out.append(" ").append(key).append("=").append(f.getInteger(key));
            } catch (RuntimeException ignored) {
                try { out.append(" ").append(key).append("=").append(f.getFloat(key)); }
                catch (RuntimeException ignored2) {}
            }
        }
        return out.toString();
    }

    private static final class GlRoute {
        EGLContext context;
        EGLSurface window;
        final int[] query = new int[1];
        final int[] drawn = new int[8];
        final int[] lowLightAtDraw = new int[8];
        final int[] oesAtDraw = new int[8];
        Boolean externalTextureSupported;
        final ArrayList<WindowSample> windows = new ArrayList<>();
        WindowSample sample;
        int count;
        boolean truncated;
        void selectWindow(EGLSurface surface) {
            sample = null;
            for (WindowSample entry : windows) {
                if (surface.equals(entry.surface)) {
                    sample = entry;
                    return;
                }
            }
            if (windows.size() >= 16) return;
            sample = new WindowSample(surface);
            windows.add(sample);
        }

        void draw(long epoch) {
            if (sample == null) return;
            if (sample.epoch != epoch) {
                sample.epoch = epoch;
                sample.attempts = 0;
                sample.swaps = 0;
                count = 0;
                truncated = false;
            }
            if (sample.swaps >= 3 || sample.attempts >= 24) return;
            sample.attempts++;
            if (!window.equals(EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW))
                    || !context.equals(EGL14.eglGetCurrentContext())) return;

            // Query the driver only within the window budget. Leave the GL error queue alone.
            query[0] = -1;
            GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, query, 0);
            if (query[0] != 0) return;
            query[0] = 0;
            GLES20.glGetIntegerv(GLES20.GL_CURRENT_PROGRAM, query, 0);
            int program = query[0];
            if (program == 0) return;

            int location = GLES20.glGetUniformLocation(program, "uIsLowLightOn");
            query[0] = -1;
            if (location >= 0) GLES20.glGetUniformiv(program, location, query, 0);
            int lowLight = query[0];
            int oes = externalTexture(program);
            for (int i = 0; i < count; i++) {
                if (drawn[i] == program && lowLightAtDraw[i] == lowLight && oesAtDraw[i] == oes) return;
            }
            if (count == drawn.length) {
                truncated = true;
            } else {
                drawn[count] = program;
                lowLightAtDraw[count] = lowLight;
                oesAtDraw[count++] = oes;
            }
        }

        private int externalTexture(int program) {
            if (externalTextureSupported == null) {
                String extensions = GLES20.glGetString(GLES20.GL_EXTENSIONS);
                externalTextureSupported = extensions != null
                        && (" " + extensions + " ").contains(" GL_OES_EGL_image_external ");
            }
            if (!externalTextureSupported) return -1;
            int sampler = GLES20.glGetUniformLocation(program, "sVideoTexture");
            if (sampler < 0) return -1;
            query[0] = -1;
            GLES20.glGetUniformiv(program, sampler, query, 0);
            int unit = query[0];
            query[0] = 0;
            GLES20.glGetIntegerv(GLES20.GL_ACTIVE_TEXTURE, query, 0);
            if (unit < 0 || query[0] - GLES20.GL_TEXTURE0 != unit) return -1;
            // Reading the already active unit avoids changing application GL state.
            query[0] = -1;
            GLES20.glGetIntegerv(GLES11Ext.GL_TEXTURE_BINDING_EXTERNAL_OES, query, 0);
            return query[0];
        }
    }

    private static final class WindowSample {
        final EGLSurface surface;
        long epoch;
        int attempts;
        int swaps;

        WindowSample(EGLSurface surface) {
            this.surface = surface;
        }
    }

    // These callbacks sample Java GLES calls only. Native GLES calls can bypass them.
    private void hookGl(Class<?> owner, String name, Observer action) {
        try {
            int n = XposedBridge.hookAllMethods(owner, name, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        if (!p.hasThrowable()) action.run(p);
                    } catch (Throwable e) {
                        if (take("error_" + name))
                            line("error kind=" + name + " type=" + e.getClass().getSimpleName());
                    }
                }
            }).size();
            line("hook class=" + owner.getName() + " method=" + name + " count=" + n);
        } catch (Throwable e) {
            line("hook_unavailable class=" + owner.getName() + " method=" + name
                    + " error=" + e.getClass().getSimpleName());
        }
    }

    private void installGlRoute() {
        hookGl(EGL14.class, "eglMakeCurrent", p -> {
            if (!Boolean.TRUE.equals(p.getResult())) return;
            GlRoute route = gl.get();
            EGLContext context = (EGLContext) p.args[3];
            EGLSurface window = (EGLSurface) p.args[1];
            boolean contextChanged = !context.equals(route.context);
            boolean windowChanged = !window.equals(route.window);
            if (!contextChanged && !windowChanged) return;
            route.context = context;
            if (contextChanged) route.externalTextureSupported = null;
            if (windowChanged) {
                route.window = window;
                route.selectWindow(window);
            }
            route.count = 0;
            route.truncated = false;
        });
        hookGl(GLES20.class, "glDrawArrays", p -> {
            if ((int) p.args[2] > 0) gl.get().draw(encoderEpoch);
        });
        hookGl(GLES20.class, "glDrawElements", p -> {
            if ((int) p.args[1] > 0) gl.get().draw(encoderEpoch);
        });
        hookGl(EGL14.class, "eglSwapBuffers", p -> {
            GlRoute route = gl.get();
            if (!p.args[1].equals(route.window)) return;
            if (Boolean.TRUE.equals(p.getResult()) && route.count > 0 && route.sample != null
                    && route.sample.swaps < 3 && take("gl_swap_programs")) {
                StringBuilder programs = new StringBuilder();
                StringBuilder oes = new StringBuilder();
                for (int i = 0; i < route.count; i++) {
                    if (i > 0) {
                        programs.append(',');
                        oes.append(',');
                    }
                    programs.append(route.drawn[i]).append('/').append(route.lowLightAtDraw[i]);
                    oes.append(route.oesAtDraw[i]);
                }
                line("gl_swap_programs egl_surface=" + eglWindows.getOrDefault(route.window, "-")
                        + " context=" + id(route.context) + " framebuffer=0"
                        + " encoder_epoch=" + route.sample.epoch + " programs=" + programs
                        + " oes_textures=" + oes + " truncated=" + route.truncated);
                route.sample.swaps++;
            }
            route.count = 0;
            route.truncated = false;
        });
    }

    private String glContext() {
        return snapchat ? " context=" + id(gl.get().context) : "";
    }

    private void install() {
        line("start observer=R10 surface_size=" + (surfaceSize != null)
                + " surface_format=" + (surfaceFormat != null)
                + " surface_dataspace=" + (surfaceDataspace != null));
        try {
            Class<?> device = Class.forName("android.hardware.camera2.impl.CameraDeviceImpl");
            hook(device, "createCaptureSession", "session", p -> {
                if (!(p.thisObject instanceof CameraDevice d)) return;
                for (Object arg : p.args) {
                    if (!(arg instanceof SessionConfiguration c)) continue;
                    int index = 0;
                    for (OutputConfiguration out : c.getOutputConfigurations()) {
                        if (++index > 16) break;
                        String detail = "session_output camera=" + d.getId() + " session=" + id(c)
                                + " index=" + index;
                        if (Build.VERSION.SDK_INT >= 33)
                            detail += " dynamic_range=" + out.getDynamicRangeProfile()
                                    + " stream_use_case=" + out.getStreamUseCase();
                        if (Build.VERSION.SDK_INT >= 34) {
                            try {
                                Object color = OutputConfiguration.class.getMethod("getColorSpace").invoke(out);
                                if (color instanceof android.graphics.ColorSpace cs)
                                    detail += " colorspace_id=" + cs.getId();
                            } catch (ReflectiveOperationException | RuntimeException ignored) {}
                        }
                        int surfaceIndex = 0;
                        for (Surface surface : out.getSurfaces()) {
                            if (++surfaceIndex > 8) break;
                            line(detail + " surface_index=" + surfaceIndex + " " + describeSurface(surface));
                        }
                    }
                    CaptureRequest sessionRequest = c.getSessionParameters();
                    if (sessionRequest != null) {
                        line("session_request camera=" + d.getId() + " session=" + id(c)
                                + " intent=" + sessionRequest.get(CaptureRequest.CONTROL_CAPTURE_INTENT)
                                + " ae=" + sessionRequest.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE)
                                + " tonemap=" + sessionRequest.get(CaptureRequest.TONEMAP_MODE)
                                + " cc=" + sessionRequest.get(CaptureRequest.COLOR_CORRECTION_MODE));
                    }
                }
            });
        } catch (Throwable e) { line("session_observer_unavailable error=" + e.getClass().getSimpleName()); }

        hook(ImageReader.class, "getSurface", "image_reader", p -> {
            if (p.thisObject instanceof ImageReader reader && p.getResult() instanceof Surface s)
                line("image_reader reader=" + id(reader) + " width=" + reader.getWidth()
                        + " height=" + reader.getHeight() + " image_format=" + reader.getImageFormat()
                        + " " + describeSurface(s));
        });
        hook(SurfaceTexture.class, "setDefaultBufferSize", "texture_size", p -> {
            if (p.args.length == 2 && p.args[0] instanceof Integer w && p.args[1] instanceof Integer h)
                line("texture_size texture=" + id(p.thisObject) + " width=" + w + " height=" + h);
        });
        try {
            int n = XposedBridge.hookAllConstructors(Surface.class, observe("surface_ctor", p -> {
                for (Object arg : p.args) if (arg instanceof SurfaceTexture t && p.thisObject instanceof Surface s)
                    line("texture_surface texture=" + id(t) + " " + describeSurface(s));
            })).size();
            line("hook class=android.view.Surface constructors=" + n);
        } catch (Throwable e) { line("surface_ctor_unavailable error=" + e.getClass().getSimpleName()); }

        hook(MediaCodec.class, "createPersistentInputSurface", "persistent_encoder_surface", p -> {
            if (p.getResult() instanceof Surface s)
                line("persistent_encoder_surface " + describeSurface(s));
        });
        hook(MediaRecorder.class, "setInputSurface", "recorder_set_surface", p -> {
            if (p.args[0] instanceof Surface s)
                line("recorder_set_surface recorder=" + id(p.thisObject) + " " + describeSurface(s));
        });
        hook(MediaRecorder.class, "getSurface", "recorder_surface", p -> {
            if (p.getResult() instanceof Surface s)
                line("recorder_surface recorder=" + id(p.thisObject) + " " + describeSurface(s));
        });
        hook(MediaCodec.class, "configure", "encoder_config", p -> {
            if (p.args.length < 4 || !(p.args[0] instanceof MediaFormat f)) return;
            int flags = 0;
            for (int i = p.args.length - 1; i >= 1; i--) {
                if (p.args[i] instanceof Integer v) { flags = v; break; }
            }
            String mime = f.getString(MediaFormat.KEY_MIME);
            if ((flags & MediaCodec.CONFIGURE_FLAG_ENCODE) == 0 || mime == null
                    || !mime.matches("video/[a-zA-Z0-9._+-]{1,40}")) {
                videoEncoders.remove(p.thisObject);
                return;
            }
            videoEncoders.put(p.thisObject, true);
            line("encoder_config codec=" + id(p.thisObject) + " mime=" + mime + numericFormat(f));
        });
        hook(MediaCodec.class, "createInputSurface", "encoder_surface", p -> {
            if (videoEncoders.containsKey(p.thisObject) && p.getResult() instanceof Surface s) {
                if (snapchat) encoderEpoch = SystemClock.elapsedRealtimeNanos();
                line("encoder_surface codec=" + id(p.thisObject) + " " + describeSurface(s));
            }
        });
        hook(MediaCodec.class, "setInputSurface", "encoder_set_surface", p -> {
            if (videoEncoders.containsKey(p.thisObject) && p.args.length == 1 && p.args[0] instanceof Surface s) {
                if (snapchat) encoderEpoch = SystemClock.elapsedRealtimeNanos();
                line("encoder_surface codec=" + id(p.thisObject) + " " + describeSurface(s));
            }
        });
        hook(MediaCodec.class, "getOutputFormat", "encoder_format", p -> {
            if (videoEncoders.containsKey(p.thisObject) && p.getResult() instanceof MediaFormat f)
                line("encoder_output_format codec=" + id(p.thisObject) + numericFormat(f));
        });

        hook(EGL14.class, "eglCreateWindowSurface", "egl_window", p -> {
            if (p.args.length >= 3 && p.args[2] instanceof Surface s) {
                if (snapchat && p.getResult() instanceof EGLSurface window
                        && !EGL14.EGL_NO_SURFACE.equals(window))
                    eglWindows.put(window, id(window));
                line("egl_window egl_surface=" + id(p.getResult()) + " " + describeSurface(s));
            } else if (p.args.length >= 3 && p.args[2] instanceof SurfaceTexture t)
                line("egl_window egl_surface=" + id(p.getResult()) + " texture=" + id(t));
        });
        if (snapchat) {
            installGlRoute();
            installSnapTextureImport();
        }
        hook(GLES20.class, "glShaderSource", "shader_source", p -> {
            if (p.args.length == 2 && p.args[0] instanceof Integer shader && p.args[1] instanceof String source)
                line("shader_source shader=" + shader + glContext() + " " + PipelineAuditPolicy.shaderSummary(source));
        });
        hook(GLES20.class, "glAttachShader", "shader_attach", p -> {
            if (p.args.length == 2 && p.args[0] instanceof Integer program && p.args[1] instanceof Integer shader)
                line("shader_attach program=" + program + " shader=" + shader + glContext());
        });
        hook(GLES20.class, "glLinkProgram", "shader_link", p -> {
            if (p.args.length != 1 || !(p.args[0] instanceof Integer program)) return;
            line("shader_link_called program=" + program + glContext());
        });

        if (!snapchat) {
            installSamsungEffectRoute("SecEffectProcessor");
            installSamsungEffectRoute("SecMultiProcessor");
        }
        // The class is confirmed active by the R7 SDK logs. Hook only fixed
        // method names if present; no guesses at obfuscated/native methods.
        try {
            Class<?> sdk = Class.forName(
                    "com.samsung.android.v4.sdk.camera.processors.effect.SCameraEffectProcessor", false, loader);
            for (String name : new String[]{"initialize","deinitialize","createSessionConfiguration",
                    "setInputSurface","setOutputSurface","setPreviewSurface","setRecordingSurface",
                    "getInputSurface","getOutputSurface","start","stop"}) {
                hook(sdk, name, "sdk_" + name, p -> {
                    String detail = "sdk_route method=" + name + " instance=" + id(p.thisObject);
                    for (int i = 0; i < p.args.length; i++) {
                        if (p.args[i] instanceof Surface s)
                            detail += " arg" + i + "_" + describeSurface(s);
                        else if (p.args[i] instanceof SurfaceTexture t)
                            detail += " arg" + i + "_texture=" + id(t);
                    }
                    if (p.getResult() instanceof Surface s)
                        detail += " result_" + describeSurface(s);
                    line(detail);
                });
            }
        } catch (ClassNotFoundException ignored) {
            line("sdk_route_class_absent");
        } catch (Throwable e) { line("sdk_route_unavailable error=" + e.getClass().getSimpleName()); }
        line("ready");
    }
    private void installSnapTextureImport() {
        if (Build.VERSION.SDK_INT < 33) return;
        try {
            Class<?> importer = Class.forName(
                    "com.snapchat.client.snap_egl_ext.SnapEglExt$CppProxy", false, loader);
            Class<?> surfaceImage = Class.forName("android.media.ImageReader$SurfaceImage");
            hookGl(ImageReader.class, "acquireNextImage", p -> {
                if (!(p.thisObject instanceof ImageReader reader)
                        || !(p.getResult() instanceof Image image)
                        || reader.getImageFormat() != ImageFormat.PRIVATE
                        || !imageSample.take(SystemClock.elapsedRealtime())) return;
                sampledImages.put(image, "reader=" + id(reader) + " image=" + id(image)
                        + " timestamp_ns=" + image.getTimestamp()
                        + " image_dataspace=" + image.getDataSpace());
            });
            hookGl(surfaceImage, "getHardwareBuffer", p -> {
                if (!(p.thisObject instanceof Image image)
                        || !(p.getResult() instanceof HardwareBuffer buffer)) return;
                String sample = sampledImages.remove(image);
                if (sample == null) return;
                cameraBuffers.put(buffer, sample + " buffer=" + id(buffer)
                        + " hardware_format=" + buffer.getFormat() + " width=" + buffer.getWidth()
                        + " height=" + buffer.getHeight());
            });
            hookGl(importer, "bindToTexture", p -> {
                if (!(p.args[0] instanceof HardwareBuffer buffer)
                        || !(p.args[1] instanceof Integer texture)
                        || !(p.getResult() instanceof Long result) || result == 0) return;
                String origin = cameraBuffers.remove(buffer);
                if (origin == null) return;
                EGLContext current = EGL14.eglGetCurrentContext();
                GlRoute route = gl.get();
                String context = current.equals(route.context) ? id(route.context) : "-";
                line("snap_texture_import context=" + context + " texture=" + texture + " " + origin);
            });
        } catch (Throwable e) {
            line("snap_texture_import_unavailable error=" + e.getClass().getSimpleName());
        }
    }

    private void installSamsungEffectRoute(String processor) {
        try {
            Class<?> effect = Class.forName(
                    "com.samsung.android.camera.effect." + processor, false, loader);
            for (String name : new String[]{"setInputSurface", "setOutputSurface",
                    "setRecordingSurface", "start", "stop"}) {
                hook(effect, name, "effect_" + processor + "_" + name, p -> {
                    String detail = "samsung_effect processor=" + processor + " method=" + name
                            + " instance=" + id(p.thisObject);
                    for (int i = 0; i < p.args.length; i++) {
                        if (p.args[i] instanceof Surface surface)
                            detail += " arg" + i + "_" + describeSurface(surface);
                        else if (p.args[i] instanceof SurfaceTexture texture)
                            detail += " arg" + i + "_texture=" + id(texture);
                    }
                    if (p.getResult() instanceof Boolean result) detail += " result=" + result;
                    line(detail);
                });
            }
        } catch (Throwable e) {
            line("samsung_effect_unavailable processor=" + processor
                    + " error=" + e.getClass().getSimpleName());
        }
    }

}
