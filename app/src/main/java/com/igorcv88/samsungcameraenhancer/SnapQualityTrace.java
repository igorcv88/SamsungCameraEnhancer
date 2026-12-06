package com.igorcv88.samsungcameraenhancer;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.function.BooleanSupplier;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/** Observes the recorder's quality decisions on the verified Snapchat build. */
final class SnapQualityTrace {
    private static final String TAG = "SCESnap";

    private final ClassLoader loader;
    private final BooleanSupplier frontSelected;
    private final Method width;
    private final Method height;
    private final Class<?> size;

    static void install(ClassLoader loader, BooleanSupplier frontSelected, BooleanSupplier nativeQhd) {
        try {
            SnapQualityTrace trace = new SnapQualityTrace(loader, frontSelected);
            trace.installRecorder();
            trace.installConfig();
            trace.installRecorderFormat();
            if (nativeQhd != null) trace.installQhdSelector(nativeQhd);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            log("quality_observer_unavailable error=" + unavailable.getClass().getSimpleName());
        }
    }

    private SnapQualityTrace(ClassLoader loader, BooleanSupplier frontSelected)
            throws ReflectiveOperationException {
        this.loader = loader;
        this.frontSelected = frontSelected;
        size = Class.forName("ddn0", false, loader);
        width = size.getMethod("getWidth");
        height = size.getMethod("getHeight");
    }

    private void installRecorder() throws ReflectiveOperationException {
        Class<?> recorder = Class.forName("lvo0", false, loader);
        Class<?> options = Class.forName("dga", false, loader);
        Method select = recorder.getDeclaredMethod("z", size, options, boolean.class, boolean.class);
        Field selectedSize = recorder.getDeclaredField("m0");
        Field selectedBitrate = recorder.getDeclaredField("n0");
        if (select.getReturnType() != void.class || selectedSize.getType() != size
                || selectedBitrate.getType() != int.class) throw new NoSuchFieldException("recorder format");
        selectedSize.setAccessible(true);
        selectedBitrate.setAccessible(true);
        observe(select, 40, p -> "quality_recording requested=" + dimensions(p.args[0])
                + " selected=" + dimensions(selectedSize.get(p.thisObject))
                + " bitrate=" + selectedBitrate.getInt(p.thisObject)
                + " recompute=" + p.args[2] + " context_flag=" + p.args[3]);
    }

    private void installConfig() throws ReflectiveOperationException {
        Class<?> config = Class.forName("jlf", false, loader);
        Method override = config.getDeclaredMethod("b", boolean.class);
        Method downscale = config.getDeclaredMethod("b0", boolean.class);
        if (override.getReturnType() != size || downscale.getReturnType() != int.class)
            throw new NoSuchMethodException("recorder configuration");

        observe(override, 24, p -> "quality_resolution_override context_flag=" + p.args[0]
                + " resolved=" + dimensions(p.getResult()));
        observe(downscale, 32, p -> "quality_downscale_step context_flag=" + p.args[0]
                + " step=" + p.getResult());

        Class<?> selector = Class.forName("ew0", false, loader);
        Method bitrate = selector.getDeclaredMethod("a", int.class);
        if (bitrate.getReturnType() != int.class) throw new NoSuchMethodException("recorder bitrate");
        observe(bitrate, 32, p -> "quality_bitrate short_side=" + p.args[0] + " bitrate=" + p.getResult());
    }

    private void installRecorderFormat() throws ReflectiveOperationException {
        Class<?> renderer = Class.forName("ed90", false, loader);
        Class<?> params = Class.forName("a4m0", false, loader);
        Class<?> track = Class.forName("bqr", false, loader);
        Class<?> callbacks = Class.forName("wc90", false, loader);
        Class<?> output = Class.forName("h951", false, loader);
        Method configure = renderer.getDeclaredMethod("l", params, callbacks, Handler.class, output);
        Field video = params.getField("a");
        Field formatField = track.getField("b");
        if (configure.getReturnType() != void.class || video.getType() != track
                || formatField.getType() != MediaFormat.class) throw new NoSuchFieldException("recorder setup");
        AuditPolicy.Sampler samples = new AuditPolicy.Sampler(0, 40);
        XposedBridge.hookMethod(configure, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                if (!frontSelected.getAsBoolean() || !params.isInstance(p.args[0])
                        || !samples.take(SystemClock.elapsedRealtime())) return;
                try {
                    Object videoTrack = video.get(p.args[0]);
                    if (videoTrack == null || !(formatField.get(videoTrack) instanceof MediaFormat format)) return;
                    log("quality_recorder_format mime=" + format.getString(MediaFormat.KEY_MIME)
                            + " width=" + format.getInteger(MediaFormat.KEY_WIDTH, -1)
                            + " height=" + format.getInteger(MediaFormat.KEY_HEIGHT, -1)
                            + " fps=" + format.getInteger(MediaFormat.KEY_FRAME_RATE, -1)
                            + " bitrate=" + format.getInteger(MediaFormat.KEY_BIT_RATE, -1));
                } catch (ReflectiveOperationException | RuntimeException unavailable) {
                    log("quality_sample_unavailable error=" + unavailable.getClass().getSimpleName());
                }
            }
        });
    }

    private void installQhdSelector(BooleanSupplier nativeQhd) throws ReflectiveOperationException {
        if (!hasQhdEncoder()) {
            log("quality_qhd_skipped reason=codec_capability");
            return;
        }
        Class<?> recorder = Class.forName("lvo0", false, loader);
        Class<?> options = Class.forName("dga", false, loader);
        Class<?> config = Class.forName("jlf", false, loader);
        Method choose = recorder.getDeclaredMethod("z", size, options, boolean.class, boolean.class);
        Method override = config.getDeclaredMethod("b", boolean.class);
        if (choose.getReturnType() != void.class || override.getReturnType() != size)
            throw new NoSuchMethodException("QHD override");
        ThreadLocal<RecordingChoice> recordingSelection = new ThreadLocal<>();
        XposedBridge.hookMethod(choose, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                p.setObjectExtra("qhd_selection_parent", recordingSelection.get());
                recordingSelection.remove();
                if (!Boolean.TRUE.equals(p.args[2])) return;
                try {
                    if (!qhd(p.args[0])) return;
                    if (nativeQhd.getAsBoolean()) {
                        recordingSelection.set(new RecordingChoice(p.args[0]));
                        log("quality_qhd_scope requested=2560x1440 live_source=true");
                    } else {
                        log("quality_qhd_skipped reason=no_live_qhd_source");
                    }
                } catch (ReflectiveOperationException unavailable) {
                    log("quality_qhd_skipped reason=recording_dimensions");
                }
            }

            @Override protected void afterHookedMethod(MethodHookParam p) {
                RecordingChoice selection = recordingSelection.get();
                if (selection != null && !selection.applied)
                    log("quality_qhd_skipped reason=override_not_applied observed=" + selection.observed);
                if (p.getObjectExtra("qhd_selection_parent") instanceof RecordingChoice parent)
                    recordingSelection.set(parent);
                else recordingSelection.remove();
            }
        });
        XposedBridge.hookMethod(override, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                RecordingChoice selection = recordingSelection.get();
                if (selection == null || selection.observed) return;
                selection.observed = true;
                if (p.hasThrowable() || p.getResult() != null || !nativeQhd.getAsBoolean()) {
                    log("quality_qhd_override declined=" + (p.hasThrowable() ? "provider_error"
                            : p.getResult() != null ? "explicit_override" : "source_changed"));
                    return;
                }
                // zg51.b honors this value before it consults either resolution provider.
                p.setResult(selection.requested);
                selection.applied = true;
                log("quality_qhd_override applied=true size=2560x1440");
            }
        });
        log("quality_qhd_ready selector=jlf.b");
    }

    private static final class RecordingChoice {
        private final Object requested;
        private boolean observed;
        private boolean applied;

        private RecordingChoice(Object requested) { this.requested = requested; }
    }

    private boolean qhd(Object value) throws ReflectiveOperationException {
        return size.isInstance(value) && SnapCadencePolicy.qhdInput(
                (int) width.invoke(value), (int) height.invoke(value));
    }

    private static boolean hasQhdEncoder() {
        for (MediaCodecInfo codec : new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos()) {
            if (!codec.isEncoder() || !codec.isHardwareAccelerated() || !codec.getName().equals("c2.qti.hevc.encoder"))
                continue;
            MediaCodecInfo.CodecCapabilities caps = codec.getCapabilitiesForType("video/hevc");
            for (int color : caps.colorFormats)
                if (color == MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                        && caps.getVideoCapabilities() != null
                        && caps.getVideoCapabilities().areSizeAndRateSupported(2560, 1440, 30)) return true;
        }
        return false;
    }

    private String dimensions(Object value) throws ReflectiveOperationException {
        return size.isInstance(value) ? width.invoke(value) + "x" + height.invoke(value) : "none";
    }

    private void observe(Method method, int limit, Event event) {
        AuditPolicy.Sampler samples = new AuditPolicy.Sampler(0, limit);
        XposedBridge.hookMethod(method, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (p.hasThrowable() || !frontSelected.getAsBoolean()
                        || !samples.take(SystemClock.elapsedRealtime())) return;
                try {
                    log(event.message(p));
                } catch (ReflectiveOperationException | RuntimeException unavailable) {
                    log("quality_sample_unavailable error=" + unavailable.getClass().getSimpleName());
                }
            }
        });
    }

    private interface Event {
        String message(XC_MethodHook.MethodHookParam p) throws ReflectiveOperationException;
    }

    private static void log(String message) {
        Log.i(TAG, "elapsed_ms=" + SystemClock.elapsedRealtime() + " " + message);
    }
}
