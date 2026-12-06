package com.igorcv88.samsungcameraenhancer;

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

    static void install(ClassLoader loader, BooleanSupplier frontSelected) {
        try {
            SnapQualityTrace trace = new SnapQualityTrace(loader, frontSelected);
            trace.installRecorder();
            trace.installConfig();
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
