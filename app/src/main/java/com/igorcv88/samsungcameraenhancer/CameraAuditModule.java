package com.igorcv88.samsungcameraenhancer;

import android.graphics.Rect;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.ColorSpaceTransform;
import android.hardware.camera2.params.RggbChannelVector;
import android.hardware.camera2.params.TonemapCurve;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.OutputConfiguration;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.util.Range;
import android.util.Rational;
import android.util.Size;

import java.lang.reflect.Array;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Set;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Observation only. Never alter hook arguments, results, or camera state. */
public final class CameraAuditModule implements IXposedHookLoadPackage {
    private static final String TAG = "SCEAudit";
    private static final int VALUE_CHUNK = 1800;
    private static final int MAX_ARRAY = 2048;
    private static final Set<String> INITIALIZED = ConcurrentHashMap.newKeySet();

    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!AuditPolicy.allowedPackage(lp.packageName)) return;
        if (lp.processName == null || !(lp.processName.equals(lp.packageName)
                || lp.processName.startsWith(lp.packageName + ":"))) return;
        if (!INITIALIZED.add(lp.processName)) return;
        // The two APK variants can both be enabled in the Snapchat process.
        // A boot-class-keyed marker is shared by the LSPosed API across
        // module classloaders; the ordinary static Set above is not.
        if ("com.snapchat.android".equals(lp.packageName)) {
            synchronized (CameraManager.class) {
                final String sharedKey = "sce_shared_camera_observer_v1";
                if (Boolean.TRUE.equals(XposedHelpers.getAdditionalStaticField(CameraManager.class, sharedKey))) {
                    Log.i(TAG, "shared_snap_observer_already_installed");
                    return;
                }
                XposedHelpers.setAdditionalStaticField(CameraManager.class, sharedKey, Boolean.TRUE);
            }
        }
        new Probe(lp.packageName, lp.processName, lp.classLoader).install();
        if ("com.sec.android.app.camera".equals(lp.packageName)
                || "com.snapchat.android".equals(lp.packageName)) {
            PipelineAudit.install(lp.packageName, lp.processName, lp.classLoader);
        }
        if (FrontVideoPolicy.PACKAGE.equals(lp.packageName) && lp.packageName.equals(lp.processName)) {
            FrontVideoExperiment.installAfterAttach(lp.classLoader);
        }
    }

    private static final class Probe {
        final String prefix;
        final String pkg;
        final ClassLoader loader;
        final AtomicLong sequence = new AtomicLong();
        final AuditPolicy.Sampler built = new AuditPolicy.Sampler(2000, 100);
        final AuditPolicy.Sampler submitted = new AuditPolicy.Sampler(2000, 100);
        final AuditPolicy.Sampler result = new AuditPolicy.Sampler(2000, 100);
        final AuditPolicy.Sampler corePreview = new AuditPolicy.Sampler(2000, 100);
        final AuditPolicy.Sampler coreRecord = new AuditPolicy.Sampler(2000, 100);
        final AuditPolicy.Sampler events = new AuditPolicy.Sampler(0, 240);
        final Set<String> errors = ConcurrentHashMap.newKeySet();

        Probe(String pkg, String process, ClassLoader loader) {
            this.pkg = pkg;
            this.prefix = "pkg=" + pkg + " proc=" + process + " ";
            this.loader = loader;
        }

        void line(String message) {
            try { Log.i(TAG, prefix + message); } catch (Throwable ignored) { }
        }
        void failure(String where, Throwable error) {
            if (errors.size() < 64 && errors.add(where)) {
                line("WARN stage=" + where + " error=" + error.getClass().getSimpleName());
            }
        }
        void event(String name, String details) {
            if (events.take(SystemClock.elapsedRealtime())) line("EVENT " + name + " " + details);
        }

        interface Observer { void run(XC_MethodHook.MethodHookParam p) throws Throwable; }
        XC_MethodHook before(String name, Observer action) {
            return new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    try { action.run(p); } catch (Throwable e) { failure(name, e); }
                }
            };
        }
        XC_MethodHook after(String name, Observer action) {
            return new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    try { if (!p.hasThrowable()) action.run(p); }
                    catch (Throwable e) { failure(name, e); }
                }
            };
        }
        void hooks(Class<?> cls, String name, XC_MethodHook callback) {
            try {
                int n = XposedBridge.hookAllMethods(cls, name, callback).size();
                line("HOOK class=" + cls.getName() + " method=" + name + " count=" + n);
            } catch (Throwable e) { failure(cls.getName() + "." + name, e); }
        }
        Class<?> optional(String name, ClassLoader cl) {
            try { return Class.forName(name, false, cl); }
            catch (Throwable e) { failure(name, e); return null; }
        }

        void install() {
            line("START build=" + BuildConfig.VERSION_NAME + " policy=" + FrontVideoPolicy.VERSION + " sdk=" + Build.VERSION.SDK_INT);
            hooks(CameraManager.class, "openCamera", before("open", p -> {
                if (p.args.length > 0 && p.args[0] instanceof String id && id.matches("[0-9]{1,4}")) {
                    event("camera_open_requested", "id=" + id);
                }
            }));
            hooks(CaptureRequest.Builder.class, "build", after("builder", p -> {
                if (p.getResult() instanceof CaptureRequest r && built.take(SystemClock.elapsedRealtime())) {
                    request("BUILD", r, "");
                }
            }));
            Class<?> device = optional("android.hardware.camera2.impl.CameraDeviceImpl", null);
            if (device != null) {
                hooks(device, "submitCaptureRequest", after("submit", p -> {
                    if (submitted.take(SystemClock.elapsedRealtime())) {
                        for (Object arg : p.args) {
                            if (arg instanceof List<?> requests && !requests.isEmpty()
                                    && requests.get(0) instanceof CaptureRequest r) {
                                request("SUBMIT_OK", r, cameraId(p.thisObject)
                                        + " burst=" + requests.size());
                                return;
                            }
                            if (arg instanceof CaptureRequest r) {
                                request("SUBMIT_OK", r, cameraId(p.thisObject));
                                return;
                            }
                        }
                        event("submit_unrecognized", "");
                    }
                }));
                XC_MethodHook session = before("session", p -> {
                    String detail = cameraId(p.thisObject) + " method=" + p.method.getName();
                    for (Object arg : p.args) {
                        if (arg instanceof SessionConfiguration config) {
                            detail += " type=" + config.getSessionType()
                                    + " outputs=" + config.getOutputConfigurations().size();
                            int i = 0;
                            for (OutputConfiguration out : config.getOutputConfigurations()) {
                                if (i++ >= 12) break;
                                detail += " out" + i + "_surfaces=" + out.getSurfaces().size();
                                if (Build.VERSION.SDK_INT >= 33)
                                    detail += " out" + i + "_dynamic_range=" + out.getDynamicRangeProfile();
                            }
                        } else if (arg instanceof List<?> list) {
                            detail += " list_size=" + list.size();
                        }
                    }
                    event("session_requested", detail);
                });
                for (String name : new String[]{"createCaptureSession", "createCaptureSessionByOutputConfigurations",
                        "createConstrainedHighSpeedCaptureSession", "createCaptureSessionInternal",
                        "createReprocessableCaptureSession", "createReprocessableCaptureSessionByConfigurations"}) {
                    hooks(device, name, session);
                }
                hooks(device, "close", before("close", p -> event("camera_close", cameraId(p.thisObject))));
            }
            try {
                int n = XposedBridge.hookAllConstructors(TotalCaptureResult.class, after("total_result", p -> {
                    if (p.thisObject instanceof TotalCaptureResult r && result.take(SystemClock.elapsedRealtime())) {
                        captureResult("RESULT", r, "");
                        CaptureRequest associated = r.getRequest();
                        if (associated != null) request("RESULT_REQUEST", associated,
                                "frame=" + r.getFrameNumber() + " sequence=" + r.getSequenceId());
                    }
                })).size();
                line("HOOK class=TotalCaptureResult method=constructors count=" + n);
            } catch (Throwable e) { failure("TotalCaptureResult", e); }

            for (String name : new String[]{"setVideoSize", "setVideoFrameRate", "setVideoEncodingBitRate",
                    "setVideoEncoder", "setVideoSource", "start", "stop"}) {
                hooks(MediaRecorder.class, name, after("recorder_" + name, p -> {
                    StringBuilder values = new StringBuilder();
                    for (Object arg : p.args) if (arg instanceof Integer i) values.append(" ").append(i);
                    event("recorder_" + name, values.toString());
                }));
            }
            hooks(MediaCodec.class, "configure", after("codec", p -> {
                if (p.args.length < 4 || !(p.args[0] instanceof MediaFormat f)) return;
                // Only video encoders; don't log decode/audio or arbitrary format contents.
                int flags = 0;
                for (int i = p.args.length - 1; i >= 1; i--) {
                    if (p.args[i] instanceof Integer v) { flags = v; break; }
                }
                if ((flags & MediaCodec.CONFIGURE_FLAG_ENCODE) == 0) return;
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime == null || !mime.matches("video/[a-zA-Z0-9._+-]{1,40}")) return;
                StringBuilder details = new StringBuilder("mime=").append(mime);
                for (String key : new String[]{"width", "height", "frame-rate", "bitrate", "profile",
                        "level", "color-format", "color-standard", "color-range", "color-transfer"}) {
                    if (f.containsKey(key)) {
                        try { details.append(" ").append(key).append("=").append(f.getInteger(key)); }
                        catch (RuntimeException ignored) {
                            try { details.append(" ").append(key).append("=").append(f.getFloat(key)); }
                            catch (RuntimeException ignored2) { }
                        }
                    }
                }
                event("codec_configured", details.toString());
            }));
            if ("com.sec.android.app.camera".equals(pkg)) core2Hooks();
            if ("com.snapchat.android".equals(pkg)) sdkHooks();
            line("READY");
        }

        String cameraId(Object device) {
            if (device instanceof CameraDevice d) {
                String id = d.getId();
                if (id != null && id.matches("[0-9]{1,4}")) return "camera=" + id;
            }
            return "camera=unknown";
        }
        // Exact callbacks verified in the supplied Samsung Camera 17.0.00.43 classes2.dex.
        // Independent of constructor interception: the recording callback proves which results
        // reached Core2's recording pipeline and the request paired with each result.
        void core2Hooks() {
            String base = "com.samsung.android.camera.core2.device.";
            for (String suffix : new String[]{"CamDevicePrevCaptureCallback", "CamDeviceRecCaptureCallback"}) {
                Class<?> cls = optional(base + suffix, loader);
                if (cls == null) continue;
                boolean recording = suffix.equals("CamDeviceRecCaptureCallback");
                AuditPolicy.Sampler sampler = recording ? coreRecord : corePreview;
                String stage = recording ? "CORE2_RECORD" : "CORE2_PREVIEW";
                hooks(cls, "onCaptureCompleted", before(stage, p -> {
                    if (p.args.length != 3 || !(p.args[1] instanceof CaptureRequest request)
                            || !(p.args[2] instanceof TotalCaptureResult r)
                            || !sampler.take(SystemClock.elapsedRealtime())) return;
                    String cam = p.args[0] instanceof android.hardware.camera2.CameraCaptureSession session
                            ? cameraId(session.getDevice()) : "camera=unknown";
                    captureResult(stage + "_RESULT", r, cam);
                    request(stage + "_REQUEST", request, cam + " frame=" + r.getFrameNumber()
                            + " sequence=" + r.getSequenceId());
                }));
            }
        }

        void sdkHooks() {
            String base = "com.samsung.android.v4.sdk.camera.";
            String[] classes = {base + "SCamera",
                    base + "config.SVideoConfig", base + "config.SVideoConfig$VideoConfigBuilder",
                    base + "processors.effect.SCameraEffectProcessor",
                    base + "processors.video.SCameraVideoProcessor",
                    base + "processors.video.SCameraVideoVDISProcessor"};
            for (String name : classes) {
                Class<?> cls = optional(name, loader);
                if (cls == null) continue;
                for (String method : new String[]{"initialize", "deinitialize", "createSessionConfiguration",
                        "setCameraConfigParameter", "setVideoProfile", "isVideoHDRSupported",
                        "isPreviewVDISSupported", "getSupportedVideoProfiles"}) {
                    hooks(cls, method, after("sdk_" + method, p -> {
                        StringBuilder detail = new StringBuilder("class=").append(cls.getSimpleName())
                                .append(" method=").append(method);
                        for (int i = 0; i < p.args.length; i++) {
                            Object v = p.args[i];
                            if (v instanceof Enum<?> en) detail.append(" arg").append(i).append("=").append(en.name());
                            else if (v instanceof Number || v instanceof Boolean)
                                detail.append(" arg").append(i).append("=").append(encode(v));
                            else if (v instanceof String str && str.matches("CAMERA_CONFIG_[A-Z0-9_]{1,80}"))
                                detail.append(" arg").append(i).append("=").append(str);
                        }
                        if (p.getResult() instanceof Boolean b) detail.append(" result=").append(b);
                        event("samsung_sdk", detail.toString());
                    }));
                }
            }
        }

        void request(String stage, CaptureRequest request, String details) {
            long id = sequence.incrementAndGet();
            int count = 0;
            line("BEGIN id=" + id + " stage=" + stage + " elapsed_ms=" + SystemClock.elapsedRealtime()
                    + " " + details);
            try {
                for (CaptureRequest.Key<?> key : request.getKeys()) {
                    if (!AuditPolicy.allowedKey(key.getName())) continue;
                    try { if (value(id, key.getName(), request.get(key))) count++; }
                    catch (Throwable e) { failure(stage + "_" + key.getName(), e); }
                }
            } finally { line("END id=" + id + " keys=" + count); }
        }
        void captureResult(String stage, TotalCaptureResult r, String details) {
            long id = sequence.incrementAndGet();
            int count = 0;
            line("BEGIN id=" + id + " stage=" + stage + " elapsed_ms=" + SystemClock.elapsedRealtime()
                    + " frame=" + r.getFrameNumber() + " sequence=" + r.getSequenceId() + " " + details);
            try {
                for (CaptureResult.Key<?> key : r.getKeys()) {
                    if (!AuditPolicy.allowedKey(key.getName())) continue;
                    try { if (value(id, key.getName(), r.get(key))) count++; }
                    catch (Throwable e) { failure(stage + "_" + key.getName(), e); }
                }
            } finally { line("END id=" + id + " keys=" + count); }
        }

        boolean value(long id, String key, Object v) {
            String s = encode(v);
            if (s == null) return false;
            int parts = Math.max(1, (s.length() + VALUE_CHUNK - 1) / VALUE_CHUNK);
            for (int i = 0; i < parts; i++) {
                line("META id=" + id + " key=" + key + " part=" + (i + 1) + "/" + parts
                        + " value=" + s.substring(i * VALUE_CHUNK, Math.min(s.length(), (i + 1) * VALUE_CHUNK)));
            }
            return true;
        }

        static String encode(Object v) {
            if (v == null) return null;
            if (v instanceof Byte || v instanceof Short || v instanceof Integer || v instanceof Long
                    || v instanceof Float || v instanceof Double || v instanceof Boolean) return String.valueOf(v);
            if (v instanceof Rational r) return r.getNumerator() + "/" + r.getDenominator();
            if (v instanceof Range<?> r) {
                String a = encode(r.getLower()), b = encode(r.getUpper());
                return a == null || b == null ? null : "[" + a + "," + b + "]";
            }
            if (v instanceof Rect r) return "[" + r.left + "," + r.top + "," + r.right + "," + r.bottom + "]";
            if (v instanceof Size s) return "[" + s.getWidth() + "," + s.getHeight() + "]";
            if (v instanceof RggbChannelVector g) return "[" + g.getRed() + "," + g.getGreenEven()
                    + "," + g.getGreenOdd() + "," + g.getBlue() + "]";
            if (v instanceof ColorSpaceTransform t) {
                StringBuilder b = new StringBuilder("[");
                for (int row = 0; row < 3; row++) for (int col = 0; col < 3; col++) {
                    if (row != 0 || col != 0) b.append(",");
                    b.append(encode(t.getElement(col, row)));
                }
                return b.append("]").toString();
            }
            if (v instanceof TonemapCurve t) {
                StringBuilder b = new StringBuilder("[");
                for (int channel = 0; channel < 3; channel++) {
                    if (channel != 0) b.append(",");
                    int n = Math.min(t.getPointCount(channel), MAX_ARRAY / 2);
                    float[] points = new float[t.getPointCount(channel) * 2];
                    t.copyColorCurve(channel, points, 0);
                    b.append(encode(java.util.Arrays.copyOf(points, n * 2)));
                }
                return b.append("]").toString();
            }
            // The vendor SW-ISP transform can be exposed as Rational[].
            // Keep its existing exact key allowlist; never serialize arbitrary objects.
            if (v instanceof Rational[] matrix) {
                if (matrix.length > 64) return null;
                StringBuilder b = new StringBuilder("[");
                for (int i = 0; i < matrix.length; i++) {
                    if (matrix[i] == null) return null;
                    if (i != 0) b.append(",");
                    b.append(encode(matrix[i]));
                }
                return b.append("]").toString();
            }
            if (v.getClass().isArray() && v.getClass().getComponentType().isPrimitive()
                    && v.getClass().getComponentType() != char.class) {
                int n = Array.getLength(v);
                StringBuilder b = new StringBuilder("[");
                for (int i = 0; i < Math.min(n, MAX_ARRAY); i++) {
                    if (i != 0) b.append(",");
                    b.append(Array.get(v, i));
                }
                if (n > MAX_ARRAY) b.append(",TRUNCATED");
                return b.append("]").toString();
            }
            return null; // No arbitrary object.toString, strings, blobs or image/face data.
        }
    }
}
