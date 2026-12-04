package com.igorcv88.samsungcameraenhancer;

import android.app.Application;
import android.content.Context;
import android.graphics.ColorSpace;
import java.util.concurrent.Executor;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.DynamicRangeProfiles;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.util.Pair;
import android.util.Range;
import android.util.Size;
import android.view.Surface;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.Collections;
import java.util.zip.ZipFile;
import java.util.concurrent.atomic.AtomicLong;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

final class FrontVideoExperiment {
    private static final String CORE = "com.samsung.android.camera.core2.";
    private static final String TAG = "SCEAudit";
    private static final String PREVIOUS = "sce_prior_configuration";
    private static final String GENERATION = "sce_isp_generation";
    private static final Range<Integer> FIXED_60 = new Range<>(FrontVideoPolicy.TARGET_FPS, FrontVideoPolicy.TARGET_FPS);
    private static final String ATTEMPT = "sce_isp_attempt";
    private static final String LATE_ACTIVE = "sce_isp_late_active_generation";
    private static final String PHOTO_PREPARED = "sce_photo_prepared_generation";
    private static final String INTENT_SURFACE = "sce_intent_probe_surface";

    static void installAfterAttach(ClassLoader loader) {
        try {
            Method attach = method(Application.class, "attach", void.class, Context.class);
            XposedBridge.hookMethod(attach, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable() || !(p.args[0] instanceof Context context)
                            || !FrontVideoPolicy.PACKAGE.equals(context.getPackageName())) return;
                    try {
                        // Explicit read-only Binder bridge. No legacy world-readable preferences.
                        var profile = ProfileStore.readFromCamera(context);
                        if (profile == null) {
                            log("profile_bridge_unavailable_using_stock");
                            return;
                        }
                        log("profile_bridge_read profile=" + profile.setting);
                        if (profile == FrontVideoPolicy.Profile.STOCK) {
                            log("stock_selected");
                            return;
                        }
                        long version = context.getPackageManager()
                                .getPackageInfo(FrontVideoPolicy.PACKAGE, 0).getLongVersionCode();
                        if (!FrontVideoPolicy.supported(Build.MODEL, Build.VERSION.SDK_INT,
                                Build.DISPLAY, Build.VERSION.INCREMENTAL, version, dexHash(context.getApplicationInfo().sourceDir))) {
                            log("unsupported_build");
                            return;
                        }
                        new FrontVideoExperiment(loader, profile, context.getSystemService(CameraManager.class)).install();
                        log("armed profile=" + profile.setting);
                    } catch (Exception | LinkageError e) {
                        log("unavailable error=" + e.getClass().getSimpleName());
                    }
                }
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            log("attach_unavailable error=" + e.getClass().getSimpleName());
        }
    }

    private final FrontVideoPolicy.Profile profile;
    private final CameraManager cameraManager;
    private final ThreadLocal<Configuration> configuring = new ThreadLocal<>();
    private final AtomicLong generations = new AtomicLong();
    private final AuditPolicy.Sampler logs = new AuditPolicy.Sampler(0, 48);
    private final AuditPolicy.Sampler errors = new AuditPolicy.Sampler(0, 12);
    private final Method configure, applyParameters, createSession, configured, repeatingBurst, submitRequest;
    private final Field sessionColorSpace;
    private final Method capability, facing, setMetadata, surfaceSize, surfaceFormat;
    private final Field frameworkDevice, previewBuilders, outputs, parameterString, logicalMetadata;
    private final Constructor<?> copyRequest, cameraParameters;
    private final Constructor<OutputConfiguration> copyOutput;
    private final CaptureRequest.Key<Integer> client, mode, recordMin, recordMax, light;
    private final Class<?> coreSessionCallback, previewCallback, recordCallback;
    private final Map<MediaRecorder, RecorderSpec> recorders = new WeakHashMap<>();
    private final Map<Object, String> makerByCore = Collections.synchronizedMap(new WeakHashMap<>());
    private final List<Method> makerConnections = new ArrayList<>();

    private static final class RecorderSpec {
        int width, height, fps;
        Surface surface;
    }

    private static final class Configuration {
        final Object core;
        final CameraDevice device;
        final long generation;
        final boolean eligible;
        boolean prepared;
        boolean photo;
        Object stockParameters;
        Object experimentalParameters;

        Configuration(Object core, CameraDevice device, long generation, boolean eligible) {
            this.core = core;
            this.device = device;
            this.generation = generation;
            this.eligible = eligible;
        }
    }

    private FrontVideoExperiment(ClassLoader loader, FrontVideoPolicy.Profile profile, CameraManager cameraManager)
            throws ReflectiveOperationException {
        this.profile = profile;
        this.cameraManager = cameraManager;
        Class<?> device = Class.forName(CORE + "device.CamDeviceImpl", false, loader);
        Class<?> base = Class.forName(CORE + "CamDevice", false, loader);
        Class<?> caps = Class.forName(CORE + "CamCapability", false, loader);
        Class<?> keys = Class.forName(CORE + "local.vendorkey.SemCaptureRequest", false, loader);
        Class<?> config = Class.forName(CORE + "container.SessionConfig", false, loader);
        Class<?> params = Class.forName(CORE + "local.parameter.SemCameraParameter", false, loader);
        Class<?> sessionMode = Class.forName(CORE + "CamDevice$SessionMode", false, loader);
        coreSessionCallback = Class.forName(device.getName() + "$CaptureSessionStateCallback", false, loader);
        previewCallback = Class.forName(CORE + "device.CamDevicePrevCaptureCallback", false, loader);
        recordCallback = Class.forName(CORE + "device.CamDeviceRecCaptureCallback", false, loader);
        Class<?> impl = Class.forName("android.hardware.camera2.impl.CameraDeviceImpl");
        Class<?> sessionImpl = Class.forName("android.hardware.camera2.impl.CameraCaptureSessionImpl");
        Class<?> metadata = Class.forName("android.hardware.camera2.impl.CameraMetadataNative");

        configure = method(device, "X", void.class, config, sessionMode);
        applyParameters = method(device, "u0", void.class, params);
        createSession = method(impl, "createCaptureSession", void.class, SessionConfiguration.class);
        configured = method(coreSessionCallback, "onConfigured", void.class, CameraCaptureSession.class);
        repeatingBurst = method(sessionImpl, "setRepeatingBurst", int.class, List.class,
                CameraCaptureSession.CaptureCallback.class, Handler.class);
        surfaceSize = profile.requiresObservedUhd()
                ? method(Class.forName("android.hardware.camera2.utils.SurfaceUtils"),
                        "getSurfaceSize", Size.class, Surface.class) : null;
        if (profile == FrontVideoPolicy.Profile.ISP_RECORD_USE_CASE) {
            surfaceFormat = method(Class.forName("android.hardware.camera2.utils.SurfaceUtils"), "getSurfaceFormat", int.class, Surface.class);
            copyOutput = OutputConfiguration.class.getDeclaredConstructor(OutputConfiguration.class);
            copyOutput.setAccessible(true);
            sessionColorSpace = field(SessionConfiguration.class, "mColorSpace", int.class);
        } else {
            surfaceFormat = null;
            copyOutput = null;
            sessionColorSpace = null;
        }
        // AOSP/One UI use one submitCaptureRequest(List, callback, executor, repeating)
        // boundary. Restrict the fix to non-repeating requests in an armed video generation.
        Method submit = null;
        for (Method member : impl.getDeclaredMethods()) {
            Class<?>[] args = member.getParameterTypes();
            if ("submitCaptureRequest".equals(member.getName()) && member.getReturnType() == int.class
                    && args.length == 4 && args[0] == List.class
                    && args[3] == boolean.class
                    && (args[2] == Executor.class || args[2] == Handler.class)) {
                if (submit != null) throw new NoSuchMethodException("ambiguous submitCaptureRequest");
                submit = member;
            }
        }
        if (submit == null) throw new NoSuchMethodException("submitCaptureRequest");
        submit.setAccessible(true);
        submitRequest = submit;
        capability = method(device, "j", caps);
        facing = method(caps, "d", Integer.class);
        setMetadata = method(metadata, "set", void.class, CaptureRequest.Key.class, Object.class);
        frameworkDevice = field(device, "I", CameraDevice.class);
        previewBuilders = field(device, "F", Map.class);
        outputs = field(base, "c", ArrayList.class);
        parameterString = field(params, "a", String.class);
        logicalMetadata = field(CaptureRequest.class, "mLogicalCameraSettings", metadata);
        copyRequest = CaptureRequest.class.getDeclaredConstructor(CaptureRequest.class);
        copyRequest.setAccessible(true);
        if (profile == FrontVideoPolicy.Profile.ISP_RECORD_USE_CASE) {
            Class<?> configuration = Class.forName(CORE + "container.DeviceConfiguration", false, loader);
            Class<?> callback = Class.forName(CORE + "callback.MakerStateCallback", false, loader);
            for (String name : new String[]{"PhotoMakerBase", "VideoMakerBase"}) {
                Class<?> maker = Class.forName(CORE + "maker." + name, false, loader);
                makerConnections.add(method(maker, "connectCamDevice", void.class,
                        base, configuration, callback, Handler.class));
            }
        }
        cameraParameters = params.getDeclaredConstructor(String.class);
        cameraParameters.setAccessible(true);
        client = key(keys, "l", FrontVideoPolicy.CLIENT);
        mode = key(keys, "j0", FrontVideoPolicy.MODE);
        recordMin = key(keys, "c0", FrontVideoPolicy.RECORD_MIN);
        recordMax = key(keys, "b0", FrontVideoPolicy.RECORD_MAX);
        // M was verified against the exact APK and used successfully in R1.
        // Resolve only for the new light arm, so old profiles cannot regress.
        light = profile.colorProbe == FrontVideoPolicy.ColorProbe.LIGHT_CONDITION
                ? key(keys, "M", FrontVideoPolicy.LIGHT) : null;
    }

    private void install() {
        List<XC_MethodHook.Unhook> hooks = new ArrayList<>();
        try {
            if (copyOutput != null) installRecorderTracking(hooks);
            for (Method connect : makerConnections) {
                hooks.add(XposedBridge.hookMethod(connect, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        if (p.args[0] == null) return;
                        String name = p.thisObject.getClass().getName();
                        makerByCore.put(p.args[0], name);
                        log("normal_mode_maker=" + name);
                    }
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        if (p.hasThrowable() && p.args[0] != null)
                            makerByCore.remove(p.args[0]);
                    }
                }));
            }
            hooks.add(XposedBridge.hookMethod(configure, configureHook()));
            hooks.add(XposedBridge.hookMethod(applyParameters, parametersHook()));
            hooks.add(XposedBridge.hookMethod(createSession, sessionHook()));
            hooks.add(XposedBridge.hookMethod(configured, configuredHook()));
            hooks.add(XposedBridge.hookMethod(repeatingBurst, repeatingHook()));
            hooks.add(XposedBridge.hookMethod(submitRequest, singleRequestHook()));
        } catch (RuntimeException | LinkageError e) {
            for (var hook : hooks) hook.unhook();
            throw e;
        }
    }

    private void installRecorderTracking(List<XC_MethodHook.Unhook> hooks) {
        for (String name : new String[]{"setVideoSize", "setVideoFrameRate", "setInputSurface", "reset", "release"}) {
            hooks.addAll(XposedBridge.hookAllMethods(MediaRecorder.class, name, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable() || !(p.thisObject instanceof MediaRecorder recorder)) return;
                    synchronized (recorders) {
                        if ("reset".equals(name) || "release".equals(name)) {
                            recorders.remove(recorder);
                            return;
                        }
                        RecorderSpec spec = recorders.computeIfAbsent(recorder, ignored -> new RecorderSpec());
                        if ("setVideoSize".equals(name)) {
                            spec.width = (int) p.args[0];
                            spec.height = (int) p.args[1];
                        } else if ("setVideoFrameRate".equals(name)) {
                            spec.fps = (int) p.args[0];
                        } else if (p.args[0] instanceof Surface surface) {
                            spec.surface = surface;
                        }
                    }
                }
            }));
        }
    }

    private boolean isConfiguredUhdRecorder(Surface surface) {
        synchronized (recorders) {
            for (RecorderSpec spec : recorders.values()) {
                if (spec.surface == surface && spec.fps == FrontVideoPolicy.TARGET_FPS
                        && FrontVideoPolicy.isUhdRecordingSize(spec.width, spec.height)) return true;
            }
        }
        return false;
    }

    private XC_MethodHook configureHook() {
        return new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                p.setObjectExtra(PREVIOUS, configuring.get());
                configuring.remove();
                try {
                    if (!(frameworkDevice.get(p.thisObject) instanceof CameraDevice device)
                            || !"1".equals(device.getId())) return;
                    XposedHelpers.removeAdditionalInstanceField(device, GENERATION);
                    XposedHelpers.removeAdditionalInstanceField(device, LATE_ACTIVE);
                    XposedHelpers.removeAdditionalInstanceField(device, PHOTO_PREPARED);
                    boolean eligible = p.args[1] instanceof Enum<?> sessionMode
                            && "DEFAULT".equals(sessionMode.name())
                            && Integer.valueOf(CameraCharacteristics.LENS_FACING_FRONT)
                                .equals(facing.invoke(capability.invoke(p.thisObject)));
                    configuring.set(new Configuration(p.thisObject, device, generations.incrementAndGet(), eligible));
                } catch (Exception | LinkageError e) {
                    failure("core_config_unavailable", e);
                }
            }

            @Override protected void afterHookedMethod(MethodHookParam p) {
                var current = configuring.get();
                if (current != null && p.hasThrowable()) invalidate(current);
                if (p.getObjectExtra(PREVIOUS) instanceof Configuration previous) configuring.set(previous);
                else configuring.remove();
            }
        };
    }

    private XC_MethodHook parametersHook() {
        return new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                var config = configuring.get();
                if (config == null || p.thisObject != config.core) return;
                // X holds the Core2 device lock and has installed the new builder maps and outputs.
                XposedHelpers.removeAdditionalInstanceField(config.device, GENERATION);
                try {
                    if (!config.eligible || p.args[0] == null || !logicalSdrOutputs(config.core)) return;
                    String stock = (String) parameterString.get(p.args[0]);
                    if (profile == FrontVideoPolicy.Profile.ISP_RECORD_USE_CASE) {
                        String maker = makerByCore.get(config.core);
                        if (FrontVideoPolicy.normalFrontMaker(config.device.getId(), maker, true)
                                && FrontVideoPolicy.isNormalPhotoParameters(stock)) {
                            config.photo = true;
                            config.prepared = true;
                            event("photo_prepared maker=SelfiePhotoMaker", config.generation);
                            return;
                        }
                        if (!FrontVideoPolicy.normalFrontMaker(config.device.getId(), maker, false)) {
                            event("normal_mode_skipped maker=" + maker, config.generation);
                            return;
                        }
                    }
                    String parameters = FrontVideoPolicy.cameraParametersFor(profile, stock);
                    if (parameters == null || !(previewBuilders.get(config.core) instanceof Map<?, ?> builders)
                            || !(builders.get(new Pair<>(config.device.getId(), null))
                                instanceof CaptureRequest.Builder preview)) return;
                    if (!FrontVideoPolicy.isStockVideoRequest(preview.get(CaptureRequest.CONTROL_CAPTURE_INTENT),
                            preview.get(client), preview.get(mode))) {
                        event("skipped_template", config.generation);
                        return;
                    }
                    if (profile.requiresNative60() && !FrontVideoPolicy.isConfiguredForNative60(stock)) {
                        event("skipped_native_recording_fps", config.generation);
                        return;
                    }
                    if (profile.cadence != FrontVideoPolicy.Cadence.NATIVE && !supportsFixed60(config.device)) {
                        event("skipped_fixed_ae_not_advertised", config.generation);
                        return;
                    }
                    if (profile.mode != 3) {
                        config.experimentalParameters = cameraParameters.newInstance(parameters);
                        config.stockParameters = p.args[0];
                        // X builds the Camera2 template after u0. Defer the vendor write to just
                        // before createCaptureSession, still under the same Core2 device lock.
                        p.setResult(null);
                    }
                    config.prepared = true;
                } catch (Exception | LinkageError e) {
                    failure("profile_preparation_skipped", e);
                }
            }
        };
    }

    private XC_MethodHook sessionHook() {
        return new XC_MethodHook(XC_MethodHook.PRIORITY_LOWEST) {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                var config = configuring.get();
                if (config == null || p.thisObject != config.device || !config.prepared) return;
                if (!(p.args[0] instanceof SessionConfiguration session)
                        || session.getSessionType() != SessionConfiguration.SESSION_REGULAR
                        || !coreSessionCallback.isInstance(session.getStateCallback())) {
                    restoreVendorParameters(config);
                    return;
                }
                CaptureRequest stock = session.getSessionParameters();
                try {
                    if (config.photo) {
                        if (stock == null || !FrontVideoPolicy.isNormalPhotoRequest(
                                stock.get(CaptureRequest.CONTROL_CAPTURE_INTENT), stock.get(client),
                                stock.get(mode), stock.get(recordMax))) {
                            event("photo_stream_blocked reason=stock_signature", config.generation);
                            return;
                        }
                        SessionConfiguration candidate = photoUseCaseSession(session, config.device, config.generation);
                        if (candidate == null) return;
                        // Preserve the original session parameters and *every* CaptureRequest
                        // object. Core2 keeps a per-request map for the multi-picture capture.
                        p.args[0] = candidate;
                        XposedHelpers.setAdditionalInstanceField(config.device, GENERATION, config.generation);
                        XposedHelpers.setAdditionalInstanceField(config.device, PHOTO_PREPARED, config.generation);
                        XposedHelpers.setAdditionalInstanceField(session.getStateCallback(), GENERATION, config.generation);
                        p.setObjectExtra(ATTEMPT, config);
                        event("photo_stream_requested use_case=2 client=0 mode=2 requests=original", config.generation);
                        return;
                    }
                    Surface recordingSurface = null;
                    if (surfaceSize != null) {
                        recordingSurface = observedRecordingSurface(session);
                        if (recordingSurface == null) {
                            event("isp_probe_skipped_recording_use_case", config.generation);
                            return;
                        }
                    }
                    CaptureRequest candidate = changeRequest(stock, true, config.device);
                    if (candidate == null) {
                        restoreVendorParameters(config);
                        event("skipped_session_request_signature"
                                + (stock == null ? " request=absent" : " ae="
                                + stock.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE)
                                + " ae_mode=" + stock.get(CaptureRequest.CONTROL_AE_MODE)
                                + " intent=" + stock.get(CaptureRequest.CONTROL_CAPTURE_INTENT)
                                + " client=" + stock.get(client) + " mode=" + stock.get(mode)
                                + " vendor_min=" + stock.get(recordMin)
                                + " vendor_max=" + stock.get(recordMax)), config.generation);
                        return;
                    }
                    if (copyOutput != null) {
                        SessionConfiguration experimental = recordingUseCaseSession(session, recordingSurface, config.device, config.generation);
                        if (experimental == null) {
                            // A rejected alternative is not a reason to lose the validated
                            // late client/fixed-AE baseline. Keep the stock outputs and
                            // arm the normal late request path below.
                            event("stream_probe_skipped_unsupported_configuration fallback=tardio1", config.generation);
                        } else {
                            p.args[0] = experimental;
                            event("stream_probe_requested use_case=" + FrontVideoPolicy.VIDEO_RECORD_USE_CASE,
                                    config.generation);
                        }
                    }
                    if (config.experimentalParameters != null) {
                        XposedBridge.invokeOriginalMethod(applyParameters, config.core,
                                new Object[]{config.experimentalParameters});
                        event("vendor_mode_requested=1", config.generation);
                    }
                    if (candidate != stock) session.setSessionParameters(candidate);
                    XposedHelpers.setAdditionalInstanceField(config.device, GENERATION, config.generation);
                    XposedHelpers.setAdditionalInstanceField(session.getStateCallback(), GENERATION, config.generation);
                    if (recordingSurface != null)
                        XposedHelpers.setAdditionalInstanceField(session.getStateCallback(), INTENT_SURFACE, recordingSurface);
                    p.setObjectExtra(ATTEMPT, config);
                    event("session_requested client=" + profile.clientFor(true) + " mode=" + profile.mode
                            + " ae=" + candidate.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE)
                            + " vendor_min=" + candidate.get(recordMin) + " vendor_max=" + candidate.get(recordMax),
                            config.generation);
                } catch (Exception | LinkageError e) {
                    p.args[0] = session;
                    session.setSessionParameters(stock);
                    invalidate(config);
                    restoreVendorParameters(config);
                    failure("session_configuration_skipped", e);
                }
            }

            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (p.hasThrowable() && p.getObjectExtra(ATTEMPT) instanceof Configuration config) {
                    if (p.args[0] instanceof SessionConfiguration session)
                        XposedHelpers.removeAdditionalInstanceField(session.getStateCallback(), INTENT_SURFACE);
                    invalidate(config);
                    event("session_dispatch_failed_restart_required", config.generation);
                }
            }
        };
    }

    private XC_MethodHook configuredHook() {
        return new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                if (!(p.args[0] instanceof CameraCaptureSession session)) return;
                Object generation = XposedHelpers.getAdditionalInstanceField(p.thisObject, GENERATION);
                if (generation instanceof Long id
                        && generation.equals(XposedHelpers.getAdditionalInstanceField(session.getDevice(), GENERATION))) {
                    if (id.equals(XposedHelpers.getAdditionalInstanceField(session.getDevice(), PHOTO_PREPARED))) {
                        // Deliberately do not arm the video repeating/single-request hooks.
                        event("photo_stream_configured requests=original", id);
                        return;
                    }
                    if (surfaceSize != null) {
                        Object candidate = XposedHelpers.removeAdditionalInstanceField(p.thisObject, INTENT_SURFACE);
                        try {
                            if (!(candidate instanceof Surface surface)
                                    || !(surfaceSize.invoke(null, surface) instanceof Size size)
                                    || !FrontVideoPolicy.isUhdRecordingSize(size.getWidth(), size.getHeight())) {
                                event("isp_probe_skipped_uhd_size", id);
                                return;
                            }
                        } catch (Exception | LinkageError e) {
                            failure("isp_probe_size_unavailable", e);
                            return;
                        }
                    }
                    XposedHelpers.setAdditionalInstanceField(session, GENERATION, id);
                    event("session_configured", id);
                }
            }
        };
    }

    private XC_MethodHook repeatingHook() {
        return new XC_MethodHook(XC_MethodHook.PRIORITY_LOWEST) {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                if (!(p.thisObject instanceof CameraCaptureSession session)
                        || !(p.args[0] instanceof List<?> requests) || requests.isEmpty()
                        || (!previewCallback.isInstance(p.args[1]) && !recordCallback.isInstance(p.args[1]))) return;
                Object marker = XposedHelpers.getAdditionalInstanceField(session, GENERATION);
                if (!(marker instanceof Long id)
                        || !marker.equals(XposedHelpers.getAdditionalInstanceField(session.getDevice(), GENERATION))) return;
                String stage = recordCallback.isInstance(p.args[1]) ? "record" : "preview";
                try {
                    var copies = new ArrayList<CaptureRequest>(requests.size());
                    for (Object item : requests) {
                        if (!(item instanceof CaptureRequest request)) return;
                        CaptureRequest changed = changeRequest(request, false, session.getDevice());
                        if (changed == null) {
                            event("skipped_repeating_stock_signature stage=" + stage
                                    + " ae=" + request.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE)
                                    + " ae_mode=" + request.get(CaptureRequest.CONTROL_AE_MODE)
                                    + " intent=" + request.get(CaptureRequest.CONTROL_CAPTURE_INTENT)
                                    + " client=" + request.get(client) + " mode=" + request.get(mode)
                                    + " vendor_min=" + request.get(recordMin)
                                    + " vendor_max=" + request.get(recordMax), id);
                            return;
                        }
                        copies.add(changed);
                    }
                    p.args[0] = copies;
                    p.setObjectExtra(ATTEMPT, id);
                } catch (Exception | LinkageError e) {
                    event("burst_copies_discarded stage=" + stage + " error=" + e.getClass().getSimpleName(), id);
                }
            }

            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (!(p.getObjectExtra(ATTEMPT) instanceof Long id)) return;
                String stage = recordCallback.isInstance(p.args[1]) ? "record" : "preview";
                if (p.hasThrowable()) {
                    event("burst_dispatch_failed stage=" + stage, id);
                } else {
                    CaptureRequest sent = (CaptureRequest) ((List<?>) p.args[0]).get(0);
                    if (profile.clientInRepeatingOnly && profile.requestModeFor(false) == 3
                            && Integer.valueOf(4).equals(sent.get(client))
                            && p.thisObject instanceof CameraCaptureSession session
                            && id.equals(XposedHelpers.getAdditionalInstanceField(session.getDevice(), GENERATION)))
                        XposedHelpers.setAdditionalInstanceField(session.getDevice(), LATE_ACTIVE, id);
                    event("burst_submitted stage=" + stage + " sequence=" + p.getResult()
                            + " client=" + sent.get(client) + " mode=" + sent.get(mode)
                            + " intent=" + sent.get(CaptureRequest.CONTROL_CAPTURE_INTENT)
                            + " ae=" + sent.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE)
                            + " vendor_min=" + sent.get(recordMin) + " vendor_max=" + sent.get(recordMax)
                            + " cadence=" + profile.cadence.name()
                            + " color_probe=" + profile.colorProbe.name()
                            + " ev_steps=" + sent.get(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION)
                            + " nr=" + sent.get(CaptureRequest.NOISE_REDUCTION_MODE)
                            + " edge=" + sent.get(CaptureRequest.EDGE_MODE)
                            + (light == null ? "" : " light=" + sent.get(light)), id);
                }
            }
        };
    }

    private XC_MethodHook singleRequestHook() {
        return new XC_MethodHook(XC_MethodHook.PRIORITY_LOWEST) {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                if (!(p.thisObject instanceof CameraDevice device) || !"1".equals(device.getId())
                        || !(p.args[0] instanceof List<?> requests) || requests.isEmpty()) return;
                if (!profile.clientInRepeatingOnly || profile.requestModeFor(false) != 3
                        || !Boolean.FALSE.equals(p.args[3])) return;
                Object marker = XposedHelpers.getAdditionalInstanceField(device, LATE_ACTIVE);
                if (!(marker instanceof Long id)
                        || !id.equals(XposedHelpers.getAdditionalInstanceField(device, GENERATION))) return;
                try {
                    var copies = new ArrayList<CaptureRequest>(requests.size());
                    for (Object item : requests) {
                        if (!(item instanceof CaptureRequest stock) || stock.isReprocess()
                                || !FrontVideoPolicy.isStockVideoRequest(stock.get(CaptureRequest.CONTROL_CAPTURE_INTENT),
                                    stock.get(client), stock.get(mode))) return;
                        Range<Integer> ae = stock.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE);
                        if (ae == null || !FrontVideoPolicy.supportsStockAeCadence(false, ae.getLower(), ae.getUpper())
                                || !FrontVideoPolicy.supportsStockVendorCadence(stock.get(recordMin), stock.get(recordMax))
                                || !Integer.valueOf(CaptureRequest.CONTROL_AE_MODE_ON).equals(stock.get(CaptureRequest.CONTROL_AE_MODE))) return;
                        // Copy the entire original trigger, including recordingTrigger,
                        // targets, capture intent and all other metadata. Only align the
                        // session-related values already applied to repeating requests.
                        CaptureRequest copy = (CaptureRequest) copyRequest.newInstance(stock);
                        Object settings = logicalMetadata.get(copy);
                        if (settings == null || settings == logicalMetadata.get(stock)) return;
                        setMetadata.invoke(settings, client, profile.client);
                        if (profile.changesCadence(false))
                            setMetadata.invoke(settings, CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, FIXED_60);
                        if (profile.changesVendorMinimum(false))
                            setMetadata.invoke(settings, recordMin, FrontVideoPolicy.TARGET_FPS);
                        if (!Integer.valueOf(profile.client).equals(copy.get(client))
                                || (profile.changesCadence(false) && !FIXED_60.equals(copy.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE)))
                                || (profile.changesVendorMinimum(false)
                                    && !Integer.valueOf(FrontVideoPolicy.TARGET_FPS).equals(copy.get(recordMin)))) return;
                        copies.add(copy);
                    }
                    p.args[0] = copies;
                    p.setObjectExtra(ATTEMPT, id);
                } catch (Exception | LinkageError e) {
                    failure("single_request_alignment_skipped", e);
                }
            }
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (p.getObjectExtra(ATTEMPT) instanceof Long id)
                    event("single_request_aligned success=" + !p.hasThrowable()
                            + " count=" + ((List<?>) p.args[0]).size()
                            + " client=" + profile.client + " sequence=" + (p.hasThrowable() ? "failed" : p.getResult()), id);
            }
        };
    }

    // R16: translate the two full-size photo outputs to the standard still
    // use case without changing client, capture graph inputs or request identity.
    // Copy and verify all session metadata exactly as in the successful R15
    // video route. Unlike video, do not force an unsupported still topology:
    // the native graph has eight outputs and a failed capture locks Core2.
    private SessionConfiguration photoUseCaseSession(SessionConfiguration stock, CameraDevice device, long generation)
            throws ReflectiveOperationException, android.hardware.camera2.CameraAccessException {
        if (Build.VERSION.SDK_INT < 34 || cameraManager == null || stock.getInputConfiguration() != null
                || !"1".equals(device.getId()) || copyOutput == null || surfaceFormat == null) {
            event("photo_stream_blocked reason=environment_or_input", generation);
            return null;
        }
        var caps = cameraManager.getCameraCharacteristics(device.getId());
        if (!FrontVideoPolicy.supportsStillCaptureUseCase(
                caps.get(CameraCharacteristics.SCALER_AVAILABLE_STREAM_USE_CASES))) {
            event("photo_stream_blocked reason=still_use_case_not_advertised", generation);
            return null;
        }
        var originals = stock.getOutputConfigurations();
        var copies = new ArrayList<OutputConfiguration>(originals.size());
        OutputConfiguration jpeg = null, yuv = null;
        Size jpegSize = null, yuvSize = null;
        for (OutputConfiguration output : originals) {
            OutputConfiguration copy = copyOutput.newInstance(output);
            if (!copy.equals(output) || !copy.getSurfaces().equals(output.getSurfaces())) {
                event("photo_stream_blocked reason=output_copy_mismatch", generation);
                return null;
            }
            copies.add(copy);
            if (output.getStreamUseCase() != FrontVideoPolicy.OBSERVED_PHOTO_USE_CASE
                    || output.getSurfaces().size() != 1) continue;
            Surface surface = output.getSurface();
            if (surface == null || !(surfaceSize.invoke(null, surface) instanceof Size size)
                    || !(surfaceFormat.invoke(null, surface) instanceof Integer format)) continue;
            if (!FrontVideoPolicy.photoOutputCandidate(output.getStreamUseCase(), format,
                    size.getWidth(), size.getHeight(), output.getSurfaces().size())) continue;
            if (format == 33) {
                if (jpeg != null) return null;
                jpeg = copy;
                jpegSize = size;
            } else if (format == 35) {
                if (yuv != null) return null;
                yuv = copy;
                yuvSize = size;
            }
        }
        if (jpeg == null || yuv == null || !jpegSize.equals(yuvSize)) {
            event("photo_stream_blocked reason=primary_pair_missing", generation);
            return null;
        }
        var candidate = new SessionConfiguration(stock.getSessionType(), copies,
                stock.getExecutor(), stock.getStateCallback());
        candidate.setSessionParameters(stock.getSessionParameters());
        sessionColorSpace.setInt(candidate, sessionColorSpace.getInt(stock));
        if (!java.util.Objects.equals(stock.getColorSpace(), candidate.getColorSpace())
                || candidate.getSessionParameters() != stock.getSessionParameters()) {
            event("photo_stream_blocked reason=session_copy_mismatch", generation);
            return null;
        }
        for (int i = 0; i < copies.size(); i++) {
            if (!copies.get(i).equals(originals.get(i))) {
                event("photo_stream_blocked reason=output_copy_changed index=" + i, generation);
                return null;
            }
        }
        jpeg.setStreamUseCase(CameraMetadata.SCALER_AVAILABLE_STREAM_USE_CASES_STILL_CAPTURE);
        yuv.setStreamUseCase(CameraMetadata.SCALER_AVAILABLE_STREAM_USE_CASES_STILL_CAPTURE);
        if (jpeg.getStreamUseCase() != FrontVideoPolicy.STILL_CAPTURE_USE_CASE
                || yuv.getStreamUseCase() != FrontVideoPolicy.STILL_CAPTURE_USE_CASE)
            throw new IllegalStateException("photo_stream_use_case_not_written");
        // The native photo surfaces already have their final dimensions.
        // Unlike the persistent video recorder, no 1x1 placeholder applies.
        try {
            boolean supported = device.isSessionConfigurationSupported(candidate);
            event("photo_stream_support_query supported=" + supported + " size=" + jpegSize, generation);
            if (!supported) {
                event("photo_stream_blocked reason=unsupported_combination", generation);
                return null;
            }
        } catch (UnsupportedOperationException | IllegalArgumentException e) {
            event("photo_stream_blocked reason=support_query_unavailable", generation);
            return null;
        }
        return candidate;
    }

    private CaptureRequest changeRequest(CaptureRequest stock, boolean session, CameraDevice device)
            throws ReflectiveOperationException, android.hardware.camera2.CameraAccessException {
        if (stock == null || stock.isReprocess()
                || !FrontVideoPolicy.isStockVideoRequest(stock.get(CaptureRequest.CONTROL_CAPTURE_INTENT),
                        stock.get(client), stock.get(mode))) return null;
        int requestedClient = profile.clientFor(session);
        boolean fixed = profile.changesCadence(session);
        boolean sync = profile.changesVendorMinimum(session);
        if (profile.cadence != FrontVideoPolicy.Cadence.NATIVE) {
            Range<Integer> range = stock.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE);
            if (!Integer.valueOf(CaptureRequest.CONTROL_AE_MODE_ON).equals(stock.get(CaptureRequest.CONTROL_AE_MODE))
                    || range == null || !FrontVideoPolicy.supportsStockAeCadence(session, range.getLower(), range.getUpper())) return null;
            // In the initial template [15,30] is valid only because the private
            // recording range independently confirms 60 fps. Do not broaden the
            // guard to genuine 30-fps sessions or repeating requests.
            if ((session || sync) && !FrontVideoPolicy.supportsStockVendorCadence(
                    stock.get(recordMin), stock.get(recordMax))) return null;
        }
        if (profile.clientInRepeatingOnly && session) return stock;
        // The platform copy constructor duplicates native settings and preserves targets and tags.
        // Mutate the disposable copy only. If either write fails the original remains usable.
        CaptureRequest copy = (CaptureRequest) copyRequest.newInstance(stock);
        Object settings = logicalMetadata.get(copy);
        if (settings == null || settings == logicalMetadata.get(stock)) throw new IllegalStateException();
        if (requestedClient != 0) setMetadata.invoke(settings, client, requestedClient);
        int requestMode = profile.requestModeFor(session);
        if (requestMode != 3) setMetadata.invoke(settings, mode, requestMode);
        if (fixed) setMetadata.invoke(settings, CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, FIXED_60);
        if (sync) setMetadata.invoke(settings, recordMin, FrontVideoPolicy.TARGET_FPS);
        Integer stockIntent = stock.get(CaptureRequest.CONTROL_CAPTURE_INTENT);
        Integer candidateIntent = FrontVideoPolicy.captureIntentFor(profile, session, stockIntent);
        if (!candidateIntent.equals(stockIntent))
            setMetadata.invoke(settings, CaptureRequest.CONTROL_CAPTURE_INTENT, candidateIntent);
        if (!applyColorProbe(profile.colorFor(session), stock, copy, settings, device)) return null;
        if (!Integer.valueOf(requestedClient).equals(copy.get(client))
                || !Integer.valueOf(requestMode).equals(copy.get(mode))
                || !candidateIntent.equals(copy.get(CaptureRequest.CONTROL_CAPTURE_INTENT))
                || (fixed && !FIXED_60.equals(copy.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE)))
                || (sync && !Integer.valueOf(FrontVideoPolicy.TARGET_FPS).equals(copy.get(recordMin)))) {
            throw new IllegalStateException();
        }
        return copy;
    }

    // All probes modify only the disposable copy of the late repeating request.
    // No writes to result-only liveHdrState, AWB, matrices, or frame timing.
    private boolean applyColorProbe(FrontVideoPolicy.ColorProbe probe, CaptureRequest stock,
                                    CaptureRequest copy, Object settings, CameraDevice device)
            throws ReflectiveOperationException, android.hardware.camera2.CameraAccessException {
        if (probe == FrontVideoPolicy.ColorProbe.NONE
                || probe == FrontVideoPolicy.ColorProbe.CAPTURE_INTENT
                || probe == FrontVideoPolicy.ColorProbe.SHOOTING_MODE
                || probe == FrontVideoPolicy.ColorProbe.STREAM_USE_CASE) return true;
        if (probe == FrontVideoPolicy.ColorProbe.LIGHT_CONDITION) {
            Integer value = stock.get(light);
            if (!Integer.valueOf(0).equals(value) && !Integer.valueOf(1).equals(value)) return false;
            setMetadata.invoke(settings, light, 1);
            return Integer.valueOf(1).equals(copy.get(light));
        }
        if (cameraManager == null) return false;
        CameraCharacteristics caps = cameraManager.getCameraCharacteristics(device.getId());
        if (probe == FrontVideoPolicy.ColorProbe.AE_BIAS) {
            var range = caps.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
            var step = caps.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP);
            if (range == null || step == null) return false;
            Integer target = FrontVideoPolicy.exposureProbeSteps(
                    stock.get(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION),
                    stock.get(CaptureRequest.CONTROL_AE_LOCK), step.doubleValue(),
                    range.getLower(), range.getUpper());
            if (target == null) return false;
            setMetadata.invoke(settings, CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, target);
            return target.equals(copy.get(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION));
        }
        if (probe == FrontVideoPolicy.ColorProbe.HIGH_QUALITY) {
            if (!FrontVideoPolicy.supportsMode(caps.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES),
                    CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)
                    || !FrontVideoPolicy.supportsMode(caps.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES),
                    CaptureRequest.EDGE_MODE_HIGH_QUALITY)) return false;
            if (!Integer.valueOf(CaptureRequest.NOISE_REDUCTION_MODE_FAST).equals(stock.get(CaptureRequest.NOISE_REDUCTION_MODE))
                    || !Integer.valueOf(CaptureRequest.EDGE_MODE_FAST).equals(stock.get(CaptureRequest.EDGE_MODE))) return false;
            setMetadata.invoke(settings, CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY);
            setMetadata.invoke(settings, CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY);
            return Integer.valueOf(CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY).equals(copy.get(CaptureRequest.NOISE_REDUCTION_MODE))
                    && Integer.valueOf(CaptureRequest.EDGE_MODE_HIGH_QUALITY).equals(copy.get(CaptureRequest.EDGE_MODE));
        }
        return false;
    }

    private boolean supportsFixed60(CameraDevice device) throws android.hardware.camera2.CameraAccessException {
        if (cameraManager == null) return false;
        Range<Integer>[] advertised = cameraManager.getCameraCharacteristics(device.getId())
                .get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        if (advertised == null) return false;
        for (Range<Integer> range : advertised) {
            if (FIXED_60.equals(range)) return true;
        }
        return false;
    }

    private SessionConfiguration recordingUseCaseSession(SessionConfiguration stock, Surface recording,
                                                         CameraDevice device, long generation)
            throws ReflectiveOperationException, android.hardware.camera2.CameraAccessException {
        if (Build.VERSION.SDK_INT < 34 || cameraManager == null || recording == null) {
            event("stream_probe_blocked reason=environment", generation);
            return null;
        }
        if (stock.getInputConfiguration() != null) {
            event("stream_probe_blocked reason=reprocessing_input", generation);
            return null;
        }
        ColorSpace originalColor = stock.getColorSpace();
        ColorSpace.Named namedColor = null;
        if (originalColor != null) {
            for (ColorSpace.Named named : ColorSpace.Named.values()) {
                if (originalColor.equals(ColorSpace.get(named))) {
                    namedColor = named;
                    break;
                }
            }
            if (namedColor == null) {
                event("stream_probe_blocked reason=unrecognized_color_space id=" + originalColor.getId(), generation);
                return null;
            }
        }
        event("stream_probe_original_color_space=" + (namedColor == null ? "default" : namedColor.name()), generation);
        // The persistent input surface can still be 1x1 until the session is
        // configured. Authenticate the UHD60 target using successful native
        // recorder setters and exact Surface identity, not provisional size.
        if (!isConfiguredUhdRecorder(recording)) {
            event("stream_probe_blocked reason=recorder_identity_or_configuration", generation);
            return null;
        }
        Object measured = surfaceSize.invoke(null, recording);
        if (!(measured instanceof Size size)) {
            event("stream_probe_blocked reason=surface_size_unavailable", generation);
            return null;
        }
        if (!FrontVideoPolicy.isUhdRecordingSize(size.getWidth(), size.getHeight())
                && !(size.getWidth() == 1 && size.getHeight() == 1)) {
            event("stream_probe_blocked reason=unexpected_surface_size size=" + size, generation);
            return null;
        }
        event("stream_probe_recorder_verified requested=3840x2160@60 surface_size=" + size, generation);
        var caps = cameraManager.getCameraCharacteristics(device.getId());
        if (!FrontVideoPolicy.supportsVideoRecordUseCase(
                caps.get(CameraCharacteristics.SCALER_AVAILABLE_STREAM_USE_CASES))) {
            event("stream_probe_blocked reason=use_case_not_advertised", generation);
            return null;
        }
        var originals = stock.getOutputConfigurations();
        var outputs = new ArrayList<OutputConfiguration>(originals.size());
        OutputConfiguration recorderOutput = null;
        for (OutputConfiguration output : originals) {
            // setColorSpace propagates to every output. Work exclusively on
            // copies so neither the original session nor Core2 is modified.
            OutputConfiguration replacement = copyOutput.newInstance(output);
            if (!replacement.equals(output) || !replacement.getSurfaces().equals(output.getSurfaces())) {
                event("stream_probe_blocked reason=output_copy_mismatch", generation);
                return null;
            }
            outputs.add(replacement);
            if (output.getStreamUseCase() == FrontVideoPolicy.OBSERVED_UHD_RECORD_USE_CASE
                    && output.getSurface() == recording) {
                if (recorderOutput != null) return null;
                recorderOutput = replacement;
            }
        }
        if (recorderOutput == null) {
            event("stream_probe_blocked reason=recording_output_missing", generation);
            return null;
        }
        var experimental = new SessionConfiguration(stock.getSessionType(), outputs,
                stock.getExecutor(), stock.getStateCallback());
        experimental.setSessionParameters(stock.getSessionParameters());
        // AOSP's setter propagates the session value into every output.
        // Samsung's original outputs deliberately have color_space=-1 even
        // with an SRGB session. Preserve the raw session field without
        // re-running that propagation on the copied outputs.
        sessionColorSpace.setInt(experimental, sessionColorSpace.getInt(stock));
        if (!java.util.Objects.equals(originalColor, experimental.getColorSpace())) {
            event("stream_probe_blocked reason=session_color_space_mismatch", generation);
            return null;
        }
        for (int i = 0; i < originals.size(); i++) {
            if (!outputs.get(i).equals(originals.get(i))) {
                event("stream_probe_blocked reason=output_changed_while_copying_color_space index=" + i, generation);
                return null;
            }
        }
        recorderOutput.setStreamUseCase(CameraMetadata.SCALER_AVAILABLE_STREAM_USE_CASES_VIDEO_RECORD);
        if (recorderOutput.getStreamUseCase() != FrontVideoPolicy.VIDEO_RECORD_USE_CASE)
            throw new IllegalStateException("stream_use_case_not_written");
        // The user explicitly selected this experimental stream arm.
        // A support query is advisory here, not proof of the actual outcome
        // with the OEM persistent recorder surface. Submit the exact candidate
        // once, without retry or fabricating support, and let Camera2/HAL
        // accept or reject it. The normal onConfigured UHD check remains.
        try {
            boolean supported = device.isSessionConfigurationSupported(experimental);
            event("stream_probe_support_query supported=" + supported, generation);
        } catch (UnsupportedOperationException unavailable) {
            event("stream_probe_support_query unavailable", generation);
        } catch (IllegalArgumentException rejected) {
            event("stream_probe_support_query invalid_argument", generation);
        }
        return experimental;
    }

    private static Surface observedRecordingSurface(SessionConfiguration session) {
        if (Build.VERSION.SDK_INT < 33) return null;
        Surface candidate = null;
        for (OutputConfiguration output : session.getOutputConfigurations()) {
            if (output.getStreamUseCase() != FrontVideoPolicy.OBSERVED_UHD_RECORD_USE_CASE) continue;
            if (candidate != null || output.getSurfaces().size() != 1) return null;
            candidate = output.getSurface();
        }
        return candidate;
    }

    private boolean logicalSdrOutputs(Object core) throws ReflectiveOperationException {
        if (!(outputs.get(core) instanceof List<?> configured) || configured.isEmpty()
                || Build.VERSION.SDK_INT < 33) return false;
        for (Object item : configured) {
            if (!(item instanceof Pair<?, ?> pair) || pair.second != null
                    || !(pair.first instanceof OutputConfiguration output)
                    || output.getDynamicRangeProfile() != DynamicRangeProfiles.STANDARD) return false;
        }
        return true;
    }

    private void restoreVendorParameters(Configuration config) {
        if (config.stockParameters == null) return;
        try {
            XposedBridge.invokeOriginalMethod(applyParameters, config.core,
                    new Object[]{config.stockParameters});
            config.stockParameters = null;
        } catch (Exception | LinkageError e) {
            failure("vendor_restore_failed_restart_required", e);
        }
    }

    private void invalidate(Configuration config) {
        if (Long.valueOf(config.generation).equals(
                XposedHelpers.getAdditionalInstanceField(config.device, GENERATION))) {
            XposedHelpers.removeAdditionalInstanceField(config.device, GENERATION);
            XposedHelpers.removeAdditionalInstanceField(config.device, LATE_ACTIVE);
            XposedHelpers.removeAdditionalInstanceField(config.device, PHOTO_PREPARED);
        }
    }

    private void event(String text, long generation) {
        if (logs.take(SystemClock.elapsedRealtime())) log(text + " profile=" + profile.setting + " gen=" + generation);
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
