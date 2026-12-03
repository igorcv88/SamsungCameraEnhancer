package com.igorcv88.samsungcameraenhancer;

import android.annotation.TargetApi;
import android.app.Application;
import android.content.Context;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.DynamicRangeProfiles;
import android.hardware.camera2.params.OutputConfiguration;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.util.Pair;
import android.util.Range;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

final class FrontVideoExperiment {
    private static final String CORE = "com.samsung.android.camera.core2.";
    private static final String TAG = "SCEAudit";
    private static final String PRIOR_DEVICE = "sce_prior_recording_device";
    private static final String PRIOR_SDR = "sce_prior_session_sdr";
    private static final String SDR = "sce_front_video_sdr";
    private static final String STOCK_REQUEST = "sce_stock_request";
    private static final Object[] NO_ARGUMENTS = new Object[0];
    private static final String CHANGED_SEQUENCE = "sce_changed_sequence";

    static void installAfterAttach(ClassLoader loader) {
        try {
            Method attach = method(Application.class, "attach", void.class, Context.class);
            XposedBridge.hookMethod(attach, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable() || !(p.args[0] instanceof Context context)
                            || !FrontVideoPolicy.PACKAGE.equals(context.getPackageName())) return;
                    try {
                        var preferences = new XSharedPreferences(FrontVideoPolicy.MODULE, FrontVideoPolicy.PREFS);
                        if (!preferences.getBoolean(FrontVideoPolicy.ENABLED, false)) {
                            log("disabled_or_preference_unavailable");
                            return;
                        }
                        long version = context.getPackageManager()
                                .getPackageInfo(FrontVideoPolicy.PACKAGE, 0).getLongVersionCode();
                        if (!FrontVideoPolicy.supported(Build.MODEL, Build.VERSION.SDK_INT,
                                Build.DISPLAY, Build.VERSION.INCREMENTAL, version, dexHash(context.getApplicationInfo().sourceDir))) {
                            log("unsupported_build");
                            return;
                        }
                        new FrontVideoExperiment(loader).install();
                        log("armed");
                    } catch (Exception | LinkageError e) {
                        log("unavailable error=" + e.getClass().getSimpleName());
                    }
                }
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            log("attach_unavailable error=" + e.getClass().getSimpleName());
        }
    }

    private final ThreadLocal<XC_MethodHook.MethodHookParam> recording = new ThreadLocal<>();
    private final ThreadLocal<Boolean> creatingSdrSession = new ThreadLocal<>();
    private final AuditPolicy.Sampler sequenceLogs = new AuditPolicy.Sampler(0, 32);
    private final AuditPolicy.Sampler errors = new AuditPolicy.Sampler(0, 8);
    private volatile boolean disabledAfterRestoreFailure;
    private final Method start, build, capability, facing, configure, configured;
    private final Constructor<?> sessionCallback;
    private final Field session, outputs, recordBuilders, sessionParameters, parameterString;
    private final CaptureRequest.Key<Integer> light, client, mode;

    private FrontVideoExperiment(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> device = Class.forName(CORE + "device.CamDeviceImpl", false, loader);
        Class<?> base = Class.forName(CORE + "CamDevice", false, loader);
        Class<?> caps = Class.forName(CORE + "CamCapability", false, loader);
        Class<?> count = Class.forName(CORE + "CamDeviceRepeatingRequestCnt", false, loader);
        Class<?> callback = Class.forName(CORE + "CamDevice$RecordStateCallback", false, loader);
        Class<?> keys = Class.forName(CORE + "local.vendorkey.SemCaptureRequest", false, loader);
        Class<?> config = Class.forName(CORE + "container.SessionConfig", false, loader);
        Class<?> params = Class.forName(CORE + "local.parameter.SemCameraParameter", false, loader);
        Class<?> sessionMode = Class.forName(CORE + "CamDevice$SessionMode", false, loader);
        Class<?> clientCallback = Class.forName(CORE + "CamDevice$SessionStateCallback", false, loader);
        Class<?> coreCallback = Class.forName(device.getName() + "$CaptureSessionStateCallback", false, loader);
        configure = method(device, "X", void.class, config, sessionMode);
        sessionCallback = coreCallback.getDeclaredConstructor(device, clientCallback);
        configured = method(coreCallback, "onConfigured", void.class, CameraCaptureSession.class);
        sessionParameters = field(config, "l", params);
        parameterString = field(params, "a", String.class);
        start = method(device, "z0", int.class, count, callback, boolean.class);
        build = method(CaptureRequest.Builder.class, "build", CaptureRequest.class);
        capability = method(device, "j", caps);
        facing = method(caps, "d", Integer.class);
        session = field(device, "K", CameraCaptureSession.class);
        outputs = field(base, "c", java.util.ArrayList.class);
        recordBuilders = field(device, "H", Map.class);
        light = key(keys, "M", FrontVideoPolicy.LIGHT);
        client = key(keys, "l", "samsung.android.control.cameraClient");
        mode = key(keys, "j0", "samsung.android.control.shootingMode");
    }

    private void install() {
        List<XC_MethodHook.Unhook> hooks = new ArrayList<>();
        try {
            installSessionHooks(hooks);
            hooks.add(XposedBridge.hookMethod(build, builderHook()));
            hooks.add(XposedBridge.hookMethod(start, recordingHook()));
        } catch (RuntimeException | LinkageError e) {
            for (var hook : hooks) hook.unhook();
            throw e;
        }
    }

    private void installSessionHooks(List<XC_MethodHook.Unhook> hooks) {
        hooks.add(XposedBridge.hookMethod(configure, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                p.setObjectExtra(PRIOR_SDR, creatingSdrSession.get());
                creatingSdrSession.remove();
                try {
                    XposedHelpers.removeAdditionalInstanceField(p.thisObject, SDR);
                    Object params = sessionParameters.get(p.args[0]);
                    if (params != null && FrontVideoPolicy.isSdr((String) parameterString.get(params))) {
                        creatingSdrSession.set(true);
                    }
                } catch (Exception | LinkageError e) {
                    failure("session_parameters_unavailable", e);
                }
            }

            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (p.getObjectExtra(PRIOR_SDR) == null) creatingSdrSession.remove();
                else creatingSdrSession.set(true);
            }
        }));
        hooks.add(XposedBridge.hookMethod(sessionCallback, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                // Core2 has swapped its builder maps under the device lock at this point.
                // Invalidate the previous session even if callbacks arrive out of order.
                if (p.hasThrowable()) return;
                Object device = p.args[0];
                XposedHelpers.removeAdditionalInstanceField(device, SDR);
                if (Boolean.TRUE.equals(creatingSdrSession.get())) {
                    Object configuration = new Object();
                    XposedHelpers.setAdditionalInstanceField(device, SDR, configuration);
                    XposedHelpers.setAdditionalInstanceField(p.thisObject, SDR, configuration);
                }
            }
        }));
        hooks.add(XposedBridge.hookMethod(configured, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                Object configuration = XposedHelpers.getAdditionalInstanceField(p.thisObject, SDR);
                if (p.args[0] != null && configuration != null) {
                    XposedHelpers.setAdditionalInstanceField(p.args[0], SDR, configuration);
                }
            }
        }));
    }

    private XC_MethodHook builderHook() {
        return new XC_MethodHook(XC_MethodHook.PRIORITY_LOWEST) {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                var scope = recording.get();
                if (scope == null || disabledAfterRestoreFailure) return;
                var builder = (CaptureRequest.Builder) p.thisObject;
                try {
                    if (!eligible(scope.thisObject, builder)) return;
                    CaptureRequest stock = (CaptureRequest) XposedBridge.invokeOriginalMethod(
                            build, builder, NO_ARGUMENTS);
                    p.setObjectExtra(STOCK_REQUEST, stock);
                    builder.set(light, 1);
                } catch (Exception | LinkageError e) {
                    failure("request_skipped", e);
                }
            }

            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (!(p.getObjectExtra(STOCK_REQUEST) instanceof CaptureRequest stock)) return;
                try {
                    ((CaptureRequest.Builder) p.thisObject).set(light, 0);
                } catch (RuntimeException | LinkageError e) {
                    disabledAfterRestoreFailure = true;
                    p.setResult(stock);
                    failure("builder_restore_failed_restart_required", e);
                    return;
                }
                if (p.hasThrowable()) {
                    failure("build_failed_using_stock", p.getThrowable());
                    p.setResult(stock);
                } else if (p.getResult() instanceof CaptureRequest request
                        && Integer.valueOf(1).equals(request.get(light))) {
                    var scope = recording.get();
                    if (scope != null) scope.setObjectExtra(CHANGED_SEQUENCE, Boolean.TRUE);
                }
            }
        };
    }

    private XC_MethodHook recordingHook() {
        return new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                p.setObjectExtra(PRIOR_DEVICE, recording.get());
                recording.remove();
                if (Boolean.FALSE.equals(p.args[2])) recording.set(p);
            }

            @Override protected void afterHookedMethod(MethodHookParam p) {
                var previous = (MethodHookParam) p.getObjectExtra(PRIOR_DEVICE);
                if (previous == null) recording.remove();
                else recording.set(previous);
                if (p.getObjectExtra(CHANGED_SEQUENCE) != null
                        && sequenceLogs.take(SystemClock.elapsedRealtime())) {
                    log(p.hasThrowable()
                            ? "submit_failed camera=1 light_requested=1"
                            : "submitted camera=1 sequence=" + p.getResult() + " light_requested=1");
                }
            }
        };
    }

    @TargetApi(33) // Installation is limited to the audited SDK 37 firmware.
    private boolean eligible(Object coreDevice, CaptureRequest.Builder builder)
            throws ReflectiveOperationException {
        if (!(session.get(coreDevice) instanceof CameraCaptureSession cameraSession)) return false;
        Object configuration = XposedHelpers.getAdditionalInstanceField(coreDevice, SDR);
        if (configuration == null
                || configuration != XposedHelpers.getAdditionalInstanceField(cameraSession, SDR)) return false;
        CameraDevice device = cameraSession.getDevice();
        if (device == null || !"1".equals(device.getId())) return false;
        if (!(recordBuilders.get(coreDevice) instanceof Map<?, ?> builders)
                || builders.get(new Pair<String, Object>(device.getId(), null)) != builder) return false;
        if (!(outputs.get(coreDevice) instanceof List<?> configured) || configured.isEmpty()) return false;
        for (Object item : configured) {
            if (!(item instanceof Pair<?, ?> pair) || pair.second != null
                    || !(pair.first instanceof OutputConfiguration output)
                    || output.getDynamicRangeProfile() != DynamicRangeProfiles.STANDARD) return false;
        }
        Range<Integer> fps = builder.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE);
        return fps != null && FrontVideoPolicy.eligible(device.getId(),
                Integer.valueOf(CameraCharacteristics.LENS_FACING_FRONT)
                        .equals(facing.invoke(capability.invoke(coreDevice))),
                true, builder.get(CaptureRequest.CONTROL_CAPTURE_INTENT),
                builder.get(client), builder.get(mode), builder.get(light), fps.getLower(), fps.getUpper());
    }

    private void failure(String stage, Throwable e) {
        if (errors.take(SystemClock.elapsedRealtime())) log(stage + " error=" + e.getClass().getSimpleName());
    }

    private static Method method(Class<?> holder, String name, Class<?> result, Class<?>... parameters)
            throws ReflectiveOperationException {
        Method method = holder.getDeclaredMethod(name, parameters);
        if (method.getReturnType() != result) throw new NoSuchMethodException(name);
        method.setAccessible(true);
        return method;
    }

    private static Field field(Class<?> holder, String name, Class<?> type)
            throws ReflectiveOperationException {
        Field field = holder.getDeclaredField(name);
        if (field.getType() != type) throw new NoSuchFieldException(name);
        field.setAccessible(true);
        return field;
    }

    @SuppressWarnings("unchecked")
    private static CaptureRequest.Key<Integer> key(Class<?> holder, String field, String name)
            throws ReflectiveOperationException {
        Object key = field(holder, field, CaptureRequest.Key.class).get(null);
        if (!(key instanceof CaptureRequest.Key<?> actual) || !name.equals(actual.getName()))
            throw new NoSuchFieldException(name);
        return (CaptureRequest.Key<Integer>) actual;
    }

    private static String dexHash(String apk) throws Exception {
        try (ZipFile zip = new ZipFile(apk)) {
            var entry = zip.getEntry("classes2.dex");
            if (entry == null || entry.getSize() != 10053532) return "";
            var digest = MessageDigest.getInstance("SHA-256");
            try (InputStream stream = zip.getInputStream(entry)) {
                byte[] buffer = new byte[16384];
                for (int n; (n = stream.read(buffer)) != -1;) digest.update(buffer, 0, n);
            }
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest.digest()) {
                hex.append(Character.forDigit((b >> 4) & 15, 16));
                hex.append(Character.forDigit(b & 15, 16));
            }
            return hex.toString();
        }
    }

    private static void log(String message) {
        Log.i(TAG, "pkg=" + FrontVideoPolicy.PACKAGE + " EXPERIMENT " + message);
    }
}
