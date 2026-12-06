package com.igorcv88.samsungcameraenhancer;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Application;
import android.content.Context;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.DynamicRangeProfiles;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.opengl.EGL14;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.util.Range;
import android.util.Size;
import android.view.Surface;

import java.io.FileInputStream;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public final class SnapExperiment implements IXposedHookLoadPackage {
    private static final String TAG = "SCESnap";
    private static final String FRONT = "1";
    private static final Range<Integer> RANGE_60 = new Range<>(60, 60);
    private static final long SAMSUNG_AUX_USE_CASE = 131072;
    private static final String SDK = "com.samsung.android.v4.sdk.camera.";
    private static final AuditPolicy.Sampler FAILURE_LIMIT = new AuditPolicy.Sampler(2000, 24);

    private final SnapProfile.Mode profile;
    private final CameraManager cameras;
    private final ClassLoader loader;
    private final Map<CaptureRequest.Builder, CameraDevice> builders = weakMap();
    private final Map<Surface, ReaderOutput> readerOutputs = weakMap();
    private final Map<MediaMuxer, Map<Integer, TimestampSeries>> muxerTracks = weakMap();
    private final Map<CameraDevice, Map<Surface, Boolean>> observedOutputs = weakMap();
    private final AuditPolicy.Sampler captureLog = new AuditPolicy.Sampler(0, 120);
    private final AuditPolicy.Sampler repeatLog = new AuditPolicy.Sampler(150, 120);
    private final AuditPolicy.Sampler videoRecordProbe = new AuditPolicy.Sampler(0, 1);
    private final AuditPolicy.Sampler topologyProbe = new AuditPolicy.Sampler(0, 1);
    private final AuditPolicy.Sampler sensorLog = new AuditPolicy.Sampler(500, 100);
    private final Map<Surface, TimestampSeries> sensorTimestamps = weakMap();
    private final Map<Surface, Boolean> frontPrivateOutputs = weakMap();
    private final Map<CameraCaptureSession.StateCallback, SessionArm> pending = weakMap();
    private final Map<CameraCaptureSession, SessionArm> armed = weakMap();
    private final Map<Object, TimestampSeries> readerTimestamps = weakMap();
    private final Map<Object, TimestampSeries> eglTimestamps = weakMap();
    private final Map<MediaCodec, TimestampSeries> codecTimestamps = weakMap();
    private final Map<Surface, String> codecSurfaces = weakMap();
    private final Map<EGLSurface, String> codecWindows = weakMap();
    private final Set<Method> callbackMethods = new HashSet<>();
    private final AuditPolicy.Sampler readerLog = new AuditPolicy.Sampler(1000, 25);
    private final AuditPolicy.Sampler sdkLog = new AuditPolicy.Sampler(400, 35);
    private final AuditPolicy.Sampler surfaceLog = new AuditPolicy.Sampler(0, 24);
    private final Object sensorLock = new Object();
    private volatile boolean mutationsReady;
    private volatile boolean fhdRecordingAdmitted;
    private volatile long fhdRecordingAtMs;
    private volatile long qhdVdisReaderAtMs;
    private volatile CameraDevice combinedVdisDevice;
    private volatile String selectedCamera;
    private volatile SessionArm active;
    private volatile SessionArm latestCandidate;
    private volatile long validSensorAtMs;
    private volatile long qhdSensorAtMs;
    private volatile Surface qhdSessionSource;
    private long previousSensorTs;
    private int fastFrames;

    private Constructor<CaptureRequest> requestCopy;
    private Field logicalSettings;
    private Method setMetadata;
    private Method requestTargets;
    private Field sessionColor;
    private Constructor<OutputConfiguration> outputCopy;
    private Method physicalOutputId;

    private record ReaderOutput(int format, Size size) {
        @Override public String toString() { return format + "/" + size; }
    }

    private record SessionArm(CameraDevice device, Surface source) {}

    public SnapExperiment() {
        profile = SnapProfile.Mode.STOCK;
        cameras = null;
        loader = null;
    }

    private SnapExperiment(SnapProfile.Mode profile, Context context, ClassLoader loader) {
        this.profile = profile;
        this.cameras = context.getSystemService(CameraManager.class);
        this.loader = loader;
    }

    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) throws Throwable {
        if (!SnapProfile.PACKAGE.equals(lp.packageName)) return;
        new CameraAuditModule().handleLoadPackage(lp);
        if (!SnapProfile.PACKAGE.equals(lp.processName)) return;
        Method attach = Application.class.getDeclaredMethod("attach", Context.class);
        XposedBridge.hookMethod(attach, after("attach", p -> {
            if (!(p.args[0] instanceof Context context) || !SnapProfile.PACKAGE.equals(context.getPackageName())) return;
            SnapProfile.Mode selected = SnapProfile.read(context);
            boolean verified = verifiedBuild(context);
            if (selected != SnapProfile.Mode.STOCK && !verified) {
                log("unsupported_build profile=" + selected);
                return;
            }
            new SnapExperiment(selected, context, lp.classLoader).install(verified);
        }));
    }

    private static boolean verifiedBuild(Context context) {
        String firmware = Build.VERSION.INCREMENTAL;
        if (!SnapCadencePolicy.targetDevice(Build.MODEL, Build.VERSION.SDK_INT, firmware)) firmware = Build.DISPLAY;
        if (!SnapCadencePolicy.targetDevice(Build.MODEL, Build.VERSION.SDK_INT, firmware)) return false;
        try {
            long version = context.getPackageManager().getPackageInfo(SnapProfile.PACKAGE, 0).getLongVersionCode();
            String hash = apkHash(context.getApplicationInfo().sourceDir);
            return SnapCadencePolicy.target(Build.MODEL, Build.VERSION.SDK_INT, firmware, version, hash);
        } catch (Exception unavailable) {
            failure("verify_build", unavailable);
            return false;
        }
    }

    private boolean testsCadence() {
        return profile == SnapProfile.Mode.FPS_60 || profile == SnapProfile.Mode.VIDEO_RECORD_60;
    }

    private boolean testsQhdRoute() {
        return profile == SnapProfile.Mode.VIDEO_RECORD || profile == SnapProfile.Mode.VIDEO_RECORD_VDIS;
    }

    private boolean testsVdis() {
        return profile == SnapProfile.Mode.VDIS_30 || profile == SnapProfile.Mode.VIDEO_RECORD_VDIS;
    }

    private void install(boolean verified) throws Exception {
        if (testsCadence()) {
            resolveCaptureRequests();
            installAdmittedRecordingReader();
        }
        requestTargets = accessibleMethod(CaptureRequest.class, "getTargets");
        installReaders();
        installCadenceObservers();
        installSessionObservers();
        installMuxerObserver();
        if (verified) {
            installVdisObserver();
            SnapQualityTrace.install(loader, () -> FRONT.equals(selectedCamera),
                    profile == SnapProfile.Mode.NATIVE_QHD ? this::hasLiveQhdSource : null);
        }
        if (testsQhdRoute() && Build.VERSION.SDK_INT >= 35) installVideoRecordRoute();
        hook(CameraManager.class, "openCamera", before("camera_open", p -> {
            if (p.args[0] instanceof String id) {
                selectedCamera = id;
                qhdVdisReaderAtMs = 0;
                combinedVdisDevice = null;
                fhdRecordingAtMs = 0;
                if (!FRONT.equals(id)) fhdRecordingAdmitted = false;
                qhdSessionSource = null;
                qhdSensorAtMs = 0;
                latestCandidate = null;
                resetSensor(null);
                log("camera_open id=" + id);
            }
        }));
        if (testsVdis() || testsCadence()) {
            Class<?> device = Class.forName("android.hardware.camera2.impl.CameraDeviceImpl");
            if (testsVdis()) {
                hook(device, "createCaptureRequest", after("builder", p -> {
                    if (p.thisObject instanceof CameraDevice camera
                            && FRONT.equals(camera.getId())
                            && p.getResult() instanceof CaptureRequest.Builder builder) builders.put(builder, camera);
                }));
                installVendorSdk();
            }
            hook(device, "close", after("camera_close", p -> {
                SessionArm current = active;
                if (current != null && current.device == p.thisObject) resetSensor(null);
            }));
            if (testsCadence()) installFrameRate(device);
            mutationsReady = true;
        }
        log("armed profile=" + profile + " version=" + BuildConfig.VERSION_NAME);
    }

    @TargetApi(35)
    @SuppressLint("SoonBlockedPrivateApi")
    private void installVideoRecordRoute() throws ReflectiveOperationException {
        Constructor<OutputConfiguration> copy = OutputConfiguration.class
                .getDeclaredConstructor(OutputConfiguration.class);
        copy.setAccessible(true);
        // Copy the session color independently of its outputs. The public setter
        // would overwrite the individually configured color of every output.
        Field color = SessionConfiguration.class.getDeclaredField("mColorSpace");
        color.setAccessible(true);
        Method physicalCamera = accessibleMethod(OutputConfiguration.class, "getPhysicalCameraId");
        Class<?> deviceClass = Class.forName("android.hardware.camera2.impl.CameraDeviceImpl");
        Method create = deviceClass.getDeclaredMethod("createCaptureSession", SessionConfiguration.class);
        XposedBridge.hookMethod(create, around(XC_MethodHook.PRIORITY_HIGHEST, "video_record_route", p -> {
            if (!(p.thisObject instanceof CameraDevice device) || !FRONT.equals(device.getId())
                    || !FRONT.equals(selectedCamera) || !(p.args[0] instanceof SessionConfiguration stock)
                    || stock.getSessionType() != SessionConfiguration.SESSION_REGULAR
                    || stock.getInputConfiguration() != null || stock.getOutputConfigurations().size() != 4) return;
            long[] cases = cameras.getCameraCharacteristics(device.getId())
                    .get(CameraCharacteristics.SCALER_AVAILABLE_STREAM_USE_CASES);
            long video = CameraMetadata.SCALER_AVAILABLE_STREAM_USE_CASES_VIDEO_RECORD;
            if (cases == null || Arrays.stream(cases).noneMatch(value -> value == video)) return;
            ArrayList<OutputConfiguration> outputs = new ArrayList<>();
            Set<Integer> formats = new HashSet<>();
            OutputConfiguration privateOutput = null;
            for (OutputConfiguration output : stock.getOutputConfigurations()) {
                if (output.getSurfaces().size() != 1 || physicalCamera.invoke(output) != null
                        || output.getDynamicRangeProfile() != DynamicRangeProfiles.STANDARD) return;
                ReaderOutput reader = readerOutputs.get(output.getSurface());
                if (reader == null || !formats.add(reader.format) || !knownRouteOutput(reader, output.getStreamUseCase())) {
                    log("video_record_route_skipped reason=unexpected_output reader=" + reader
                            + " use_case=" + output.getStreamUseCase());
                    return;
                }
                OutputConfiguration replacement = copy.newInstance(output);
                if (!replacement.equals(output) || replacement.getSurface() != output.getSurface()) return;
                outputs.add(replacement);
                if (reader.format == ImageFormat.PRIVATE) privateOutput = replacement;
            }
            if (privateOutput == null || !videoRecordProbe.take(SystemClock.elapsedRealtime())) return;
            SessionConfiguration candidate = copySession(stock, outputs, stock.getSessionParameters(), color);
            privateOutput.setStreamUseCase(video);
            // The DZIF public query rejects 131072 even on the working stock session.
            // Probe equivalent normalized copies, then submit the exact intended route once.
            boolean stockSupported = querySupport(device, "video_record_original_stock", stock);
            boolean normalizedStock = querySupport(device, "video_record_normalized_stock",
                    copySession(stock, normalizedOutputs(stock.getOutputConfigurations(), copy),
                            stock.getSessionParameters(), color));
            boolean normalizedCandidate = querySupport(device, "video_record_normalized_candidate",
                    copySession(stock, normalizedOutputs(outputs, copy), stock.getSessionParameters(), color));
            log("video_record_route_admission stock_supported=" + stockSupported
                    + " normalized_stock=" + normalizedStock + " normalized_candidate=" + normalizedCandidate
                    + " policy=audited_single_submission");
            CameraCaptureSession.StateCallback callback = stock.getStateCallback();
            registerCallback(callback);
            SessionArm request = new SessionArm(device, privateOutput.getSurface());
            pending.put(callback, request);
            latestCandidate = request;
            p.setObjectExtra("r3_video_record_candidate", request);
            p.args[0] = candidate;
            if (profile == SnapProfile.Mode.VIDEO_RECORD_VDIS) combinedVdisDevice = device;
            log("video_record_route_requested surface=" + id(privateOutput.getSurface()) + " use_case=" + video);
        }, p -> {
            if (p.getObjectExtra("r3_video_record_candidate") instanceof SessionArm request
                    && p.hasThrowable() && p.args[0] instanceof SessionConfiguration candidate) {
                pending.remove(candidate.getStateCallback(), request);
                if (combinedVdisDevice == request.device) combinedVdisDevice = null;
                log("video_record_route_dispatch_failed error=" + p.getThrowable().getClass().getSimpleName());
            }
        }));
    }

    private static boolean knownRouteOutput(ReaderOutput reader, long useCase) {
        return switch (reader.format) {
            case ImageFormat.PRIVATE -> useCase == 0 && SnapCadencePolicy.qhdInput(
                    reader.size.getWidth(), reader.size.getHeight());
            case ImageFormat.YUV_420_888, ImageFormat.JPEG -> useCase == SAMSUNG_AUX_USE_CASE
                    && SnapCadencePolicy.qhdInput(reader.size.getWidth(), reader.size.getHeight());
            case ImageFormat.RAW10 -> useCase == SAMSUNG_AUX_USE_CASE
                    && reader.size.getWidth() == 4000 && reader.size.getHeight() == 3000;
            default -> false;
        };
    }

    private void installVendorSdk() throws Exception {
        Class<?> sdkProcessor = Class.forName(SDK + "processors.effect.SCameraEffectProcessor", false, loader);
        Class<?> parameter = Class.forName(SDK + "utils.CameraConfigParameter", false, loader);
        Class<?> enumType = Class.forName(SDK + "utils.CameraConfigParameter$VideoVDISMode", false, loader);
        Object vdisControl = sdkProcessor.getField("CAMERA_CONFIG_VDIS_CONTROL_MODE").get(null);
        Object on = enumValue(enumType, "VIDEO_VDIS_MODE_ON");
        Object off = enumValue(enumType, "VIDEO_VDIS_MODE_OFF");
        Class<?> delegate = Class.forName("y5k0", false, loader);
        Method original = delegate.getDeclaredMethod("A", CaptureRequest.Builder.class, parameter, Enum.class);
        XposedBridge.hookMethod(original, around(
                "vendor_vdis",
                p -> {
                    if (!mutationsReady || p.args[1] != vdisControl || (p.args[2] != on && p.args[2] != off)
                            || !FRONT.equals(selectedCamera) || !builders.containsKey(p.args[0])) return;
                    if (profile == SnapProfile.Mode.VIDEO_RECORD_VDIS) {
                        CameraDevice owner = builders.get(p.args[0]);
                        long readerAt = qhdVdisReaderAtMs;
                        if (owner == null || (owner != combinedVdisDevice
                                && (readerAt == 0 || SystemClock.elapsedRealtime() - readerAt > 1000))) return;
                    }
                    p.setObjectExtra("requested", on);
                    p.setObjectExtra("stock", p.args[2]);
                    p.args[2] = on;
                },
                p -> {
                    Object requested = p.getObjectExtra("requested");
                    if (requested != null && sdkLog.take(SystemClock.elapsedRealtime()))
                        log("sdk_vdis original=" + p.getObjectExtra("stock") + " requested=" + requested);
                }));
    }

    // This is an opt-in LSPosed hook, not an ordinary SDK client. The exact
    // device/firmware/APK guard precedes install(), and failure to resolve any
    // member leaves mutationsReady false. Keep the exception local to the
    // two intentionally private Camera2 metadata members.
    @SuppressLint("SoonBlockedPrivateApi")
    private void resolveCaptureRequests() throws Exception {
        Class<?> metadata = Class.forName("android.hardware.camera2.impl.CameraMetadataNative");
        requestCopy = CaptureRequest.class.getDeclaredConstructor(CaptureRequest.class);
        requestCopy.setAccessible(true);
        logicalSettings = CaptureRequest.class.getDeclaredField("mLogicalCameraSettings");
        if (logicalSettings.getType() != metadata) throw new IllegalStateException("logical_metadata");
        logicalSettings.setAccessible(true);
        setMetadata = metadata.getDeclaredMethod("set", CaptureRequest.Key.class, Object.class);
        if (setMetadata.getReturnType() != void.class) throw new IllegalStateException("metadata_setter");
        setMetadata.setAccessible(true);
        sessionColor = SessionConfiguration.class.getDeclaredField("mColorSpace");
        sessionColor.setAccessible(true);
        physicalOutputId = accessibleMethod(OutputConfiguration.class, "getPhysicalCameraId");
        outputCopy = OutputConfiguration.class.getDeclaredConstructor(OutputConfiguration.class);
        outputCopy.setAccessible(true);
    }

    private void installFrameRate(Class<?> deviceClass) throws Exception {
        // The OEM input topology can be checked only after the app constructs the outputs.
        Method createSession = deviceClass.getDeclaredMethod("createCaptureSession", SessionConfiguration.class);
        XposedBridge.hookMethod(createSession, around("session", this::prepareSession, p -> {
            if (p.hasThrowable() && p.getObjectExtra("candidate") instanceof SessionArm candidate
                    && p.args[0] instanceof SessionConfiguration config) {
                pending.remove(config.getStateCallback(), candidate);
                if (latestCandidate == candidate) latestCandidate = null;
                log("fps_session_dispatch_failed");
            }
        }));
        Class<?> sessionClass = Class.forName("android.hardware.camera2.impl.CameraCaptureSessionImpl");
        hook(sessionClass, "setRepeatingRequest", before("repeat", this::repeat));
        hook(sessionClass, "setSingleRepeatingRequest", before("repeat", this::repeat));
        hook(sessionClass, "setRepeatingBurst", before("burst", this::repeat));
        hook(sessionClass, "setRepeatingBurstRequests", before("burst", this::repeat));
    }

    private void prepareSession(XC_MethodHook.MethodHookParam p) throws Exception {
        if (!mutationsReady || Build.VERSION.SDK_INT < 33 || !(p.thisObject instanceof CameraDevice device)
                || !FRONT.equals(device.getId()) || !(p.args[0] instanceof SessionConfiguration config)) return;
        latestCandidate = null;
        resetSensor(null);
        if (!supportsFixed60() || config.getSessionType() != SessionConfiguration.SESSION_REGULAR
                || config.getInputConfiguration() != null) return;
        Surface candidate = null;
        for (OutputConfiguration output : config.getOutputConfigurations()) {
            if (output.getDynamicRangeProfile() != DynamicRangeProfiles.STANDARD) return;
            if (output.getSurfaces().size() != 1 || output.getStreamUseCase() != 0) continue;
            Surface surface = output.getSurface();
            ReaderOutput reader = readerOutputs.get(surface);
            if (reader == null || reader.format != ImageFormat.PRIVATE) continue;
            Size size = reader.size;
            if (candidate != null || !SnapCadencePolicy.sourceSize(size.getWidth(), size.getHeight())) {
                log("fps_session_skipped reason=preserve_native_reader private_size=" + size);
                return;
            }
            candidate = surface;
        }
        CaptureRequest stock = config.getSessionParameters();
        if (candidate == null || stock == null || !targets(stock).isEmpty() && !isPrivateOnly(stock, candidate)) {
            log("fps_session_skipped reason=unrecognized_topology");
            return;
        }
        Map<Integer, OutputConfiguration> topology = cadenceTopology(config, candidate);
        if (topology == null) {
            log("fps_session_skipped reason=unrecognized_auxiliary_outputs");
            return;
        }
        CaptureRequest changed = requestAt60(stock);
        if (changed == null) return;
        List<OutputConfiguration> outputs = config.getOutputConfigurations();
        long recordingAt = fhdRecordingAtMs;
        boolean tryRecord = profile == SnapProfile.Mode.VIDEO_RECORD_60 && recordingAt > 0
                && SystemClock.elapsedRealtime() - recordingAt < 1500;
        if (tryRecord) {
            fhdRecordingAtMs = 0;
            long video = CameraMetadata.SCALER_AVAILABLE_STREAM_USE_CASES_VIDEO_RECORD;
            long[] cases = cameras.getCameraCharacteristics(FRONT).get(CameraCharacteristics.SCALER_AVAILABLE_STREAM_USE_CASES);
            if (cases != null && Arrays.stream(cases).anyMatch(value -> value == video)) {
                outputs = new ArrayList<>(outputs);
                OutputConfiguration original = topology.get(ImageFormat.PRIVATE);
                OutputConfiguration record = outputCopy.newInstance(original);
                if (!record.equals(original) || record.getSurface() != candidate) return;
                outputs.set(outputs.indexOf(original), record);
                record.setStreamUseCase(video);
                changed = withAdvertisedRecordingRate(changed);
                log("fps_record_route_candidate use_case=3 ae=" + RANGE_60 + " auxiliaries=original");
            }
        }
        SessionConfiguration proposedConfig = copySession(config, outputs, changed);
        try {
            if (!device.isSessionConfigurationSupported(proposedConfig)) {
                probeReducedTopology(device, config, topology, changed);
                if (!querySupport(device, "fps_normalized_fixed60",
                        copySession(config, normalizedOutputs(outputs, outputCopy),
                                changed, sessionColor))) {
                    log("fps_session_initial_rejected fallback=stock");
                    return;
                }
                log("fps_session_admitted normalized=true preserve_vendor_use_cases=true");
            }
        } catch (UnsupportedOperationException unavailable) {
            log("fps_session_query_unavailable fallback=stock");
            return;
        } catch (IllegalArgumentException rejected) {
            log("fps_session_invalid fallback=stock");
            return;
        }
        CameraCaptureSession.StateCallback callback = config.getStateCallback();
        registerCallback(callback);
        SessionArm proposed = new SessionArm(device, candidate);
        latestCandidate = proposed;
        pending.put(callback, proposed);
        p.setObjectExtra("candidate", proposed);
        p.args[0] = proposedConfig;
        log("fps_session_requested ae=" + RANGE_60
                + " private=1920x1080 outputs=" + config.getOutputConfigurations().size());
    }

    private CaptureRequest withAdvertisedRecordingRate(CaptureRequest fixed) throws Exception {
        List<CaptureRequest.Key<?>> keys = cameras.getCameraCharacteristics(FRONT).getAvailableSessionKeys();
        CaptureRequest.Key<Integer> min = integerSessionKey(keys, FrontVideoPolicy.RECORD_MIN);
        CaptureRequest.Key<Integer> max = integerSessionKey(keys, FrontVideoPolicy.RECORD_MAX);
        if (min == null || max == null) {
            log("fps_record_vendor_rate unavailable=true");
            return fixed;
        }
        try {
            CaptureRequest changed = requestCopy.newInstance(fixed);
            Object metadata = logicalSettings.get(changed);
            if (metadata == null || metadata == logicalSettings.get(fixed)) return fixed;
            setMetadata.invoke(metadata, min, 60);
            setMetadata.invoke(metadata, max, 60);
            if (Integer.valueOf(60).equals(changed.get(min)) && Integer.valueOf(60).equals(changed.get(max))) {
                log("fps_record_vendor_rate requested=60");
                return changed;
            }
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            log("fps_record_vendor_rate rejected=" + unavailable.getClass().getSimpleName());
        }
        return fixed;
    }

    @SuppressWarnings("unchecked")
    private static CaptureRequest.Key<Integer> integerSessionKey(List<CaptureRequest.Key<?>> keys, String name) {
        if (keys != null)
            for (CaptureRequest.Key<?> key : keys)
                if (key.getName().equals(name)) return (CaptureRequest.Key<Integer>) key;
        return null;
    }

    @TargetApi(33)
    private Map<Integer, OutputConfiguration> cadenceTopology(SessionConfiguration config, Surface source)
            throws ReflectiveOperationException {
        if (config.getOutputConfigurations().size() != 4) return null;
        Map<Integer, OutputConfiguration> byFormat = new HashMap<>();
        for (OutputConfiguration output : config.getOutputConfigurations()) {
            ReaderOutput reader = readerOutputs.get(output.getSurface());
            if (output.getSurfaces().size() != 1 || physicalOutputId.invoke(output) != null
                    || reader == null || byFormat.put(reader.format, output) != null) return null;
            if (output.getSurface() != source && !knownRouteOutput(reader, output.getStreamUseCase())) return null;
        }
        OutputConfiguration privateOutput = byFormat.get(ImageFormat.PRIVATE);
        return privateOutput != null && privateOutput.getSurface() == source
                && byFormat.containsKey(ImageFormat.YUV_420_888)
                && byFormat.containsKey(ImageFormat.JPEG) && byFormat.containsKey(ImageFormat.RAW10)
                ? byFormat : null;
    }

    private void probeReducedTopology(CameraDevice device, SessionConfiguration stock,
                                      Map<Integer, OutputConfiguration> byFormat, CaptureRequest fixed) throws Exception {
        if (!topologyProbe.take(SystemClock.elapsedRealtime())) return;
        List<OutputConfiguration> original = stock.getOutputConfigurations();
        OutputConfiguration privateOutput = byFormat.get(ImageFormat.PRIVATE);
        // Camera2 support queries use the real app surfaces and are isolated
        // from the original SessionConfiguration and session parameters.
        queryTopology(device, stock, "all_stock", original, stock.getSessionParameters());
        List<OutputConfiguration> normalized = normalizedOutputs(original, outputCopy);
        queryTopology(device, stock, "all_normalized_stock", normalized, stock.getSessionParameters());
        List<OutputConfiguration> privateOnly = List.of(privateOutput);
        queryTopology(device, stock, "private_stock", privateOnly, stock.getSessionParameters());
        queryTopology(device, stock, "private_fixed60", privateOnly, fixed);
        for (int format : new int[]{ImageFormat.YUV_420_888, ImageFormat.JPEG, ImageFormat.RAW10}) {
            List<OutputConfiguration> reduced = new ArrayList<>(original);
            reduced.remove(byFormat.get(format));
            queryTopology(device, stock, "omit_" + format + "_normalized_fixed60",
                    normalizedOutputs(reduced, outputCopy), fixed);
        }
    }

    private SessionConfiguration copySession(SessionConfiguration stock, List<OutputConfiguration> outputs,
                                             CaptureRequest parameters) throws ReflectiveOperationException {
        return copySession(stock, outputs, parameters, sessionColor);
    }

    private static SessionConfiguration copySession(SessionConfiguration stock, List<OutputConfiguration> outputs,
                                                    CaptureRequest parameters, Field color)
            throws ReflectiveOperationException {
        SessionConfiguration candidate = new SessionConfiguration(stock.getSessionType(), outputs,
                stock.getExecutor(), stock.getStateCallback());
        color.setInt(candidate, color.getInt(stock));
        candidate.setSessionParameters(parameters);
        return candidate;
    }

    @TargetApi(33)
    private static List<OutputConfiguration> normalizedOutputs(List<OutputConfiguration> outputs,
                                                                Constructor<OutputConfiguration> copy)
            throws ReflectiveOperationException {
        List<OutputConfiguration> normalized = new ArrayList<>(outputs.size());
        for (OutputConfiguration output : outputs) {
            OutputConfiguration diagnostic = copy.newInstance(output);
            if (!diagnostic.equals(output) || !diagnostic.getSurfaces().equals(output.getSurfaces()))
                throw new IllegalStateException("output_copy_mismatch");
            if (diagnostic.getStreamUseCase() == SAMSUNG_AUX_USE_CASE)
                diagnostic.setStreamUseCase(CameraMetadata.SCALER_AVAILABLE_STREAM_USE_CASES_DEFAULT);
            normalized.add(diagnostic);
        }
        return normalized;
    }

    private static boolean querySupport(CameraDevice device, String variant, SessionConfiguration config)
            throws android.hardware.camera2.CameraAccessException {
        try {
            boolean supported = device.isSessionConfigurationSupported(config);
            log("session_support variant=" + variant + " supported=" + supported);
            return supported;
        } catch (IllegalArgumentException | UnsupportedOperationException unavailable) {
            log("session_support variant=" + variant + " error=" + unavailable.getClass().getSimpleName());
            return false;
        }
    }

    private void queryTopology(CameraDevice device, SessionConfiguration stock, String label,
                               List<OutputConfiguration> outputs, CaptureRequest parameters) throws Exception {
        SessionConfiguration candidate = copySession(stock, outputs, parameters);
        try {
            boolean supported = device.isSessionConfigurationSupported(candidate);
            log("fps_topology_probe variant=" + label + " supported=" + supported
                    + " outputs=" + outputs.size() + " ae=" + parameters.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE));
        } catch (IllegalArgumentException rejected) {
            log("fps_topology_probe variant=" + label + " rejected_argument=true outputs=" + outputs.size());
        }
    }

    private synchronized void registerCallback(CameraCaptureSession.StateCallback callback) throws Exception {
        Method m = callback.getClass().getMethod("onConfigured", CameraCaptureSession.class);
        if (callbackMethods.contains(m)) return;
        XposedBridge.hookMethod(m, before("configured", p -> {
            if (!(p.thisObject instanceof CameraCaptureSession.StateCallback c)
                    || !(p.args[0] instanceof CameraCaptureSession session)) return;
            SessionArm request = pending.get(c);
            if (request != null && request == latestCandidate && request.device == session.getDevice()
                    && FRONT.equals(selectedCamera) && pending.remove(c, request)) {
                if (testsQhdRoute()) {
                    log("video_record_route_configured session=" + id(session) + " surface=" + id(request.source));
                } else {
                    armed.put(session, request);
                    fhdRecordingAdmitted = true;
                    resetSensor(request);
                    log("fps_session_configured source=" + id(request.source));
                }
            }
        }));
        callbackMethods.add(m);
        Method failed = callback.getClass().getMethod("onConfigureFailed", CameraCaptureSession.class);
        if (callbackMethods.add(failed)) {
            XposedBridge.hookMethod(failed, before("session_configure_failed", p -> {
                if (!(p.thisObject instanceof CameraCaptureSession.StateCallback c)
                        || !(p.args[0] instanceof CameraCaptureSession session)) return;
                SessionArm request = pending.get(c);
                if (request == null || request.device != session.getDevice() || !pending.remove(c, request)) return;
                if (testsQhdRoute()) {
                    if (combinedVdisDevice == request.device) combinedVdisDevice = null;
                    log("video_record_route_configure_failed surface=" + id(request.source));
                } else {
                    fhdRecordingAdmitted = false;
                    log("fps_session_configure_failed source=" + id(request.source));
                }
            }));
        }
    }

    private void repeat(XC_MethodHook.MethodHookParam p) throws Exception {
        SessionArm current = active;
        if (!mutationsReady || !(p.thisObject instanceof CameraCaptureSession session) || current == null
                || !FRONT.equals(selectedCamera) || armed.get(session) != current) return;
        if (p.args[0] instanceof CaptureRequest request && isPrivateOnly(request, current.source)) {
            CaptureRequest replacement = requestAt60(request);
            if (replacement != null) p.args[0] = replacement;
        } else if (p.args[0] instanceof java.util.List<?> list && !list.isEmpty()) {
            var copied = new ArrayList<CaptureRequest>();
            for (Object item : list) {
                if (!(item instanceof CaptureRequest request) || !isPrivateOnly(request, current.source)) return;
                CaptureRequest replacement = requestAt60(request);
                if (replacement == null) return;
                copied.add(replacement);
            }
            p.args[0] = copied;
        }
    }

    private boolean isPrivateOnly(CaptureRequest request, Surface source) throws ReflectiveOperationException {
        Collection<?> requestSurfaces = targets(request);
        return requestSurfaces.size() == 1 && requestSurfaces.contains(source);
    }

    private Collection<?> targets(CaptureRequest request) throws ReflectiveOperationException {
        return (Collection<?>) requestTargets.invoke(request);
    }

    private static Method accessibleMethod(Class<?> type, String name, Class<?>... signature)
            throws ReflectiveOperationException {
        Method method = type.getDeclaredMethod(name, signature);
        method.setAccessible(true);
        return method;
    }

    private CaptureRequest requestAt60(CaptureRequest stock) throws Exception {
        Range<Integer> range = stock.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE);
        if (stock.isReprocess() || range == null || !Integer.valueOf(CaptureRequest.CONTROL_AE_MODE_ON)
                .equals(stock.get(CaptureRequest.CONTROL_AE_MODE))) return null;
        if (RANGE_60.equals(range)) return stock;
        if (!SnapCadencePolicy.stockRange(range.getLower(), range.getUpper())) return null;
        CaptureRequest changed = requestCopy.newInstance(stock);
        Object nativeMetadata = logicalSettings.get(changed);
        if (nativeMetadata == null || nativeMetadata == logicalSettings.get(stock)) return null;
        setMetadata.invoke(nativeMetadata, CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, RANGE_60);
        return RANGE_60.equals(changed.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE)) ? changed : null;
    }

    private boolean supportsFixed60() throws Exception {
        if (cameras == null) return false;
        CameraCharacteristics caps = cameras.getCameraCharacteristics(FRONT);
        Range<Integer>[] rates = caps.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        var streams = caps.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        return Integer.valueOf(CameraCharacteristics.LENS_FACING_FRONT)
                .equals(caps.get(CameraCharacteristics.LENS_FACING))
                && rates != null && Arrays.asList(rates).contains(RANGE_60) && streams != null
                && SnapCadencePolicy.sixtyCapable(streams.getOutputMinFrameDuration(
                        ImageFormat.PRIVATE, new Size(SnapCadencePolicy.WIDTH, SnapCadencePolicy.HEIGHT)));
    }

    private void installAdmittedRecordingReader() throws Exception {
        // ed8.run case 0 feeds the same ddn0 to the reader allocator and fn9.c.
        Class<?> task = Class.forName("ed8", false, loader);
        Class<?> dimensions = Class.forName("ddn0", false, loader);
        Constructor<?> size = dimensions.getDeclaredConstructor(int.class, int.class);
        size.setAccessible(true);
        Method width = dimensions.getMethod("getWidth");
        Method height = dimensions.getMethod("getHeight");
        Field action = task.getDeclaredField("a");
        Field streamSize = task.getDeclaredField("I");
        action.setAccessible(true);
        streamSize.setAccessible(true);
        if (action.getType() != int.class) throw new IllegalStateException("reader_action");
        Method run = task.getDeclaredMethod("run");
        XposedBridge.hookMethod(run, around("reader_allocator", p -> {
            if (!mutationsReady || !fhdRecordingAdmitted || action.getInt(p.thisObject) != 0
                    || !FRONT.equals(selectedCamera)) return;
            Object current = streamSize.get(p.thisObject);
            if (!dimensions.isInstance(current)
                    || !SnapCadencePolicy.qhdInput((int) width.invoke(current), (int) height.invoke(current))
                    || !supportsFixed60()) return;
            Object changed = size.newInstance(SnapCadencePolicy.WIDTH, SnapCadencePolicy.HEIGHT);
            streamSize.set(p.thisObject, changed);
            fhdRecordingAdmitted = false;
            fhdRecordingAtMs = SystemClock.elapsedRealtime();
            p.setObjectExtra("stock_size", current);
            log("fps_recording_reader_requested from=2560x1440 to=1920x1080 admission=full_fhd");
        }, p -> {
            Object stock = p.getObjectExtra("stock_size");
            if (stock != null) {
                streamSize.set(p.thisObject, stock);
                if (p.hasThrowable()) fhdRecordingAtMs = 0;
            }
        }));
    }

    private void installReaders() {
        hook(ImageReader.class, "getSurface", after("reader_surface", p -> {
            if (p.thisObject instanceof ImageReader reader && p.getResult() instanceof Surface surface) {
                readerOutputs.put(surface, new ReaderOutput(reader.getImageFormat(),
                        new Size(reader.getWidth(), reader.getHeight())));
                if (profile == SnapProfile.Mode.VIDEO_RECORD_VDIS && FRONT.equals(selectedCamera)
                        && reader.getImageFormat() == ImageFormat.PRIVATE
                        && SnapCadencePolicy.qhdInput(reader.getWidth(), reader.getHeight())
                        && qhdVdisReaderAtMs == 0) qhdVdisReaderAtMs = SystemClock.elapsedRealtime();
                if (reader.getImageFormat() == ImageFormat.PRIVATE && surfaceLog.take(SystemClock.elapsedRealtime()))
                    log("reader_surface reader=" + id(reader) + " surface=" + id(surface)
                            + " dimensions=" + reader.getWidth() + "x" + reader.getHeight());
            }
        }));
        hook(ImageReader.class, "acquireNextImage", after("reader_pts", p -> {
            if (!(p.thisObject instanceof ImageReader reader) || reader.getImageFormat() != ImageFormat.PRIVATE
                    || !(p.getResult() instanceof Image frame)) return;
            cadence(readerTimestamps, reader, frame.getTimestamp(), "reader");
            if (Build.VERSION.SDK_INT >= 33 && readerLog.take(SystemClock.elapsedRealtime()))
                log("reader_sample reader=" + id(reader) + " timestamp_ns=" + frame.getTimestamp()
                        + " dataspace=" + frame.getDataSpace());
        }));
    }

    private void installSessionObservers() throws ClassNotFoundException {
        Class<?> deviceClass = Class.forName("android.hardware.camera2.impl.CameraDeviceImpl");
        hook(deviceClass, "createCaptureSession", before("observe_topology", p -> {
            if (!(p.thisObject instanceof CameraDevice device) || !FRONT.equals(device.getId())
                    || !(p.args[0] instanceof SessionConfiguration config)) return;
            qhdSessionSource = null;
            qhdSensorAtMs = 0;
            Map<Surface, Boolean> surfaces = weakMap();
            observedOutputs.put(device, surfaces);
            for (OutputConfiguration output : config.getOutputConfigurations()) {
                for (Surface surface : output.getSurfaces()) {
                    surfaces.put(surface, true);
                    ReaderOutput reader = readerOutputs.get(surface);
                    if (reader != null && reader.format == ImageFormat.PRIVATE) {
                        frontPrivateOutputs.put(surface, true);
                        if (profile == SnapProfile.Mode.NATIVE_QHD
                                && SnapCadencePolicy.qhdInput(reader.size.getWidth(), reader.size.getHeight())
                                && Build.VERSION.SDK_INT >= 33
                                && output.getDynamicRangeProfile() == DynamicRangeProfiles.STANDARD
                                && output.getSurfaces().size() == 1) qhdSessionSource = surface;
                    }
                    if (Build.VERSION.SDK_INT >= 33)
                        log("session_output device=" + id(device) + " surface=" + id(surface)
                                + " reader=" + reader + " use_case=" + output.getStreamUseCase());
                }
            }
        }));
        Class<?> sessionClass = Class.forName("android.hardware.camera2.impl.CameraCaptureSessionImpl");
        for (String method : new String[]{"capture", "captureSingleRequest", "captureBurst",
                "captureBurstRequests", "setRepeatingRequest", "setSingleRepeatingRequest",
                "setRepeatingBurst", "setRepeatingBurstRequests"}) {
            AuditPolicy.Sampler sampler = method.startsWith("set") ? repeatLog : captureLog;
            hook(sessionClass, method, before("observe_targets", p -> {
                if (!(p.thisObject instanceof CameraCaptureSession session)
                        || !FRONT.equals(session.getDevice().getId())) return;
                Map<Surface, Boolean> surfaces = observedOutputs.get(session.getDevice());
                if (surfaces == null || !sampler.take(SystemClock.elapsedRealtime())) return;
                if (p.args[0] instanceof CaptureRequest request) logTargets(session, surfaces, method, request);
                if (p.args[0] instanceof Collection<?> requests) {
                    int sampled = 0;
                    for (Object item : requests) {
                        if (sampled++ == 4) break;
                        if (item instanceof CaptureRequest request) logTargets(session, surfaces, method, request);
                    }
                }
            }));
        }
    }

    private void logTargets(CameraCaptureSession session, Map<Surface, Boolean> surfaces,
                            String method, CaptureRequest request) throws ReflectiveOperationException {
        ArrayList<String> targets = new ArrayList<>();
        for (Object target : targets(request)) {
            if (target instanceof Surface surface)
                targets.add(id(surface) + "/" + readerOutputs.get(surface) + (surfaces.containsKey(surface) ? "" : "/unmapped"));
        }
        log("request_targets session=" + id(session) + " method=" + method
                + " intent=" + request.get(CaptureRequest.CONTROL_CAPTURE_INTENT)
                + " ae=" + request.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE) + " targets=" + targets);
    }

    private void installMuxerObserver() {
        hook(MediaMuxer.class, "addTrack", after("mux_track", p -> {
            if (!(p.thisObject instanceof MediaMuxer muxer) || !(p.args[0] instanceof MediaFormat format)
                    || !(p.getResult() instanceof Integer track) || track < 0) return;
            muxerTracks.computeIfAbsent(muxer, ignored -> Collections.synchronizedMap(new HashMap<>()))
                    .put(track, new TimestampSeries());
            log("mux_track muxer=" + id(muxer) + " track=" + track
                    + " mime=" + format.getString(MediaFormat.KEY_MIME)
                    + " width=" + format.getInteger(MediaFormat.KEY_WIDTH, -1)
                    + " height=" + format.getInteger(MediaFormat.KEY_HEIGHT, -1)
                    + " fps=" + format.getInteger(MediaFormat.KEY_FRAME_RATE, -1)
                    + " bitrate=" + format.getInteger(MediaFormat.KEY_BIT_RATE, -1)
                    + " color_standard=" + format.getInteger(MediaFormat.KEY_COLOR_STANDARD, -1)
                    + " color_range=" + format.getInteger(MediaFormat.KEY_COLOR_RANGE, -1)
                    + " color_transfer=" + format.getInteger(MediaFormat.KEY_COLOR_TRANSFER, -1));
        }));
        hook(MediaMuxer.class, "writeSampleData", after("mux_sample", p -> {
            if (p.hasThrowable() || !(p.args[0] instanceof Integer track)
                    || !(p.args[2] instanceof MediaCodec.BufferInfo info) || info.size <= 0
                    || (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) return;
            Map<Integer, TimestampSeries> tracks = muxerTracks.get(p.thisObject);
            if (tracks == null) return;
            TimestampSeries series = tracks.get(track);
            if (series != null) series.sample(info.presentationTimeUs * 1000L, "mux track=" + track, p.thisObject);
        }));
        try {
            Class<?> factory = Class.forName("com.snapchat.client.mediaengine.IMediaProcessorFactory$CppProxy",
                    false, loader);
            hook(factory, "createMediaMuxer", after("native_muxer", p -> {
                Object result = p.getResult();
                if (result != null && FRONT.equals(selectedCamera))
                    log("native_muxer_factory_return result=" + id(result)
                            + " class=" + result.getClass().getSimpleName());
            }));
        } catch (ClassNotFoundException unavailable) {
            log("native_muxer_observer_unavailable");
        }
    }

    private void installVdisObserver() {
        try {
            Class<?> processor = Class.forName(SDK + "processors.video.SCameraVideoVDISProcessor", false, loader);
            Class<?> config = Class.forName(SDK + "config.SVideoConfig", false, loader);
            Method cameraId = config.getMethod("getCameraId");
            Method videoProfile = config.getMethod("getCurrentVideoProfile");
            Method initialize = processor.getMethod("initialize", config);
            XposedBridge.hookMethod(initialize, after("sdk_video_vdis", p -> {
                if (p.hasThrowable() || !config.isInstance(p.args[0]) || !FRONT.equals(cameraId.invoke(p.args[0]))) return;
                Object selected = videoProfile.invoke(p.args[0]);
                log("sdk_video_vdis_initialize processor=" + id(p.thisObject) + " profile=" + selected);
            }));
            if (profile == SnapProfile.Mode.VDIS_30) installVdisProfileQuery();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            log("sdk_video_vdis_observer_unavailable error=" + unavailable.getClass().getSimpleName());
        }
    }

    private void installVdisProfileQuery() throws ReflectiveOperationException {
        Class<?> sdk = Class.forName(SDK + "SCamera", false, loader);
        Class<?> processorType = Class.forName(SDK + "processors.SProcessor", false, loader);
        Object vdis = processorType.getField("TYPE_VIDEO_VDIS_PROCESSOR").get(null);
        Method instance = sdk.getMethod("getInstance");
        Method profiles = sdk.getMethod("getSupportedVideoProfiles", Context.class, String.class, processorType);

        Class<?> captureProcessor = Class.forName(SDK + "processors.effect.SCameraCaptureProcessor", false, loader);
        Class<?> config = Class.forName(SDK + "config.SProcessorConfig", false, loader);
        Method cameraId = config.getMethod("getCameraId");
        Method context = config.getMethod("getContext");
        Method initialize = captureProcessor.getMethod("initialize", config);
        AuditPolicy.Sampler once = new AuditPolicy.Sampler(0, 1);
        XposedBridge.hookMethod(initialize, after("sdk_vdis_profiles", p -> {
            Object input = p.args[0];
            if (p.hasThrowable() || !config.isInstance(input) || !FRONT.equals(cameraId.invoke(input))
                    || !once.take(SystemClock.elapsedRealtime())) return;
            CameraCharacteristics characteristics = cameras.getCameraCharacteristics(FRONT);
            log("sdk_vdis_characteristics public_modes=" + Arrays.toString(characteristics.get(
                    CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)));
            for (CameraCharacteristics.Key<?> key : characteristics.getKeys()) {
                if (!key.getName().equals("samsung.android.unihal.videoAvailableVdisStreamConfigurations")) continue;
                Object value = characteristics.get(key);
                if (value instanceof int[] modes)
                    log("sdk_vdis_characteristics vendor_modes=" + Arrays.toString(Arrays.copyOf(
                            modes, Math.min(modes.length, 96))) + " length=" + modes.length);
            }
            Object available;
            try {
                available = profiles.invoke(instance.invoke(null), context.invoke(input), FRONT, vdis);
            } catch (InvocationTargetException invocation) {
                Throwable cause = invocation.getCause();
                while (cause != null && cause.getCause() != null && cause.getCause() != cause
                        && cause instanceof InvocationTargetException) cause = cause.getCause();
                if (cause == null) throw invocation;
                StackTraceElement[] trace = cause.getStackTrace();
                log("sdk_vdis_profiles failed cause=" + cause.getClass().getName()
                        + (trace.length == 0 ? "" : " origin=" + trace[0]));
                return;
            }
            if (!(available instanceof List<?> list)) {
                log("sdk_vdis_profiles result=unavailable");
                return;
            }
            log("sdk_vdis_profiles count=" + list.size() + " profiles="
                    + list.subList(0, Math.min(list.size(), 24)));
        }));
    }

    private boolean hasLiveQhdSource() {
        long observed = qhdSensorAtMs;
        return FRONT.equals(selectedCamera) && qhdSessionSource != null && observed > 0
                && SystemClock.elapsedRealtime() - observed < 500;
    }

    private static void logVdisResult(TotalCaptureResult result, Surface surface) {
        for (CaptureResult.Key<?> key : result.getKeys()) {
            String name = key.getName();
            if (!name.equals("samsung.android.control.vdisPreviewMargin")
                    && !name.equals("samsung.android.uniplugin.vdisCropRegion")
                    && !name.equals("samsung.android.unihal.videoVdisMode")
                    && !name.equals("com.samsung.node.uniplugin_vdis.FrameCropInfo")
                    && !name.equals("com.samsung.node.uniplugin_vdis.ProcessedFrameNumber")) continue;
            Object value = result.get(key);
            if (value instanceof int[] array) value = Arrays.toString(Arrays.copyOf(array, Math.min(array.length, 16)));
            if (value instanceof Number || value instanceof String)
                log("sdk_vdis_result surface=" + id(surface) + " frame=" + result.getFrameNumber()
                        + " key=" + name + " value=" + value);
        }
    }

    private void installCadenceObservers() {
        XposedBridge.hookAllConstructors(TotalCaptureResult.class, after("sensor", p -> {
            if (!(p.thisObject instanceof TotalCaptureResult result)) return;
            CaptureRequest request = result.getRequest();
            Long timestamp = result.get(CaptureResult.SENSOR_TIMESTAMP);
            if (request == null || timestamp == null || !FRONT.equals(selectedCamera)) return;
            Collection<?> requestSurfaces = targets(request);
            for (Object target : requestSurfaces) {
                if (!(target instanceof Surface surface) || !frontPrivateOutputs.containsKey(surface)) continue;
                if (surface == qhdSessionSource) qhdSensorAtMs = SystemClock.elapsedRealtime();
                cadence(sensorTimestamps, surface, timestamp, "sensor");
                if (sensorLog.take(SystemClock.elapsedRealtime())) {
                    log("sensor_sample surface=" + id(surface) + " timestamp_ns=" + timestamp
                            + " frame_duration_ns=" + result.get(CaptureResult.SENSOR_FRAME_DURATION)
                            + " exposure_ns=" + result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
                            + " result_ae=" + result.get(CaptureResult.CONTROL_AE_TARGET_FPS_RANGE)
                            + " crop=" + result.get(CaptureResult.SCALER_CROP_REGION));
                    if (profile == SnapProfile.Mode.VIDEO_RECORD_VDIS) logVdisResult(result, surface);
                }
            }
            if (!testsCadence()) return;
            synchronized (sensorLock) {
                SessionArm current = active;
                if (current == null || requestSurfaces.size() != 1 || !requestSurfaces.contains(current.source)
                        || !RANGE_60.equals(request.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE))
                        || timestamp <= previousSensorTs) return;
                fastFrames = SnapCadencePolicy.consecutiveFastFrames(fastFrames, previousSensorTs, timestamp);
                previousSensorTs = timestamp;
                if (fastFrames >= 8) {
                    if (validSensorAtMs == 0) log("sensor_60_confirmed timestamp_ns=" + timestamp);
                    validSensorAtMs = SystemClock.elapsedRealtime();
                } else {
                    validSensorAtMs = 0;
                }
            }
        }));
        hook(EGL14.class, "eglCreateWindowSurface", after("egl_window", p -> {
            if (p.args[2] instanceof Surface surface && p.getResult() instanceof EGLSurface window
                    && !EGL14.EGL_NO_SURFACE.equals(window)) {
                String codec = codecSurfaces.get(surface);
                if (codec != null) {
                    codecWindows.put(window, codec);
                    log("encoder_window codec=" + codec + " egl=" + id(window) + " surface=" + id(surface));
                }
            }
        }));
        hook(EGLExt.class, "eglPresentationTimeANDROID", after("egl_pts", p -> {
            if (!p.hasThrowable() && Boolean.TRUE.equals(p.getResult()) && p.args[2] instanceof Long timestamp) {
                String codec = codecWindows.get(p.args[1]);
                if (codec != null) cadence(eglTimestamps, p.args[1], timestamp, "egl_encoder codec=" + codec);
            }
        }));
        hook(MediaCodec.class, "dequeueOutputBuffer", after("codec_pts", p -> {
            if (p.hasThrowable() || !(p.getResult() instanceof Integer index) || index < 0
                    || !(p.args[0] instanceof MediaCodec.BufferInfo info)
                    || !(p.thisObject instanceof MediaCodec codec)) return;
            codecSample(codec, info);
        }));
        hook(MediaCodec.class, "createInputSurface", after("codec_surface", p -> {
            if (p.thisObject instanceof MediaCodec codec && p.getResult() instanceof Surface surface) {
                codecTimestamps.put(codec, new TimestampSeries());
                codecSurfaces.put(surface, id(codec));
                if (surfaceLog.take(SystemClock.elapsedRealtime()))
                    log("encoder_surface codec=" + id(codec) + " surface=" + id(surface));
            }
        }));
        hook(MediaCodec.class, "setCallback", after("codec_callback", p -> {
            if (p.args[0] instanceof MediaCodec.Callback callback) registerCodecCallback(callback);
        }));
        hook(MediaCodec.class, "configure", before("encoder_config", p -> {
            if (!(p.args[0] instanceof MediaFormat format) || p.args.length < 4
                    || !(p.args[p.args.length - 1] instanceof Integer flags)
                    || (flags & MediaCodec.CONFIGURE_FLAG_ENCODE) == 0) return;
            String mime = format.getString(MediaFormat.KEY_MIME);
            if (!"video/hevc".equals(mime) && !"video/avc".equals(mime)) return;
            int width = format.getInteger(MediaFormat.KEY_WIDTH, -1);
            int height = format.getInteger(MediaFormat.KEY_HEIGHT, -1);
            int fps = format.getInteger(MediaFormat.KEY_FRAME_RATE, -1);
            int bitrate = format.getInteger(MediaFormat.KEY_BIT_RATE, -1);
            long sensorAt = validSensorAtMs;
            if (surfaceLog.take(SystemClock.elapsedRealtime()))
                log("encoder_request codec=" + id(p.thisObject) + " mime=" + mime + " width=" + width
                        + " height=" + height + " fps=" + fps + " bitrate=" + bitrate
                        + " sensor60_age_ms=" + (sensorAt == 0 ? -1 : SystemClock.elapsedRealtime() - sensorAt)
                        + " color_standard=" + format.getInteger(MediaFormat.KEY_COLOR_STANDARD, -1)
                        + " color_range=" + format.getInteger(MediaFormat.KEY_COLOR_RANGE, -1)
                        + " color_transfer=" + format.getInteger(MediaFormat.KEY_COLOR_TRANSFER, -1));
        }));
    }

    private synchronized void registerCodecCallback(MediaCodec.Callback callback) throws Exception {
        Method m = callback.getClass().getMethod("onOutputBufferAvailable",
                MediaCodec.class, int.class, MediaCodec.BufferInfo.class);
        if (callbackMethods.contains(m)) return;
        XposedBridge.hookMethod(m, before("codec_callback_pts", p -> {
            if (p.args[0] instanceof MediaCodec codec && p.args[2] instanceof MediaCodec.BufferInfo info)
                codecSample(codec, info);
        }));
        callbackMethods.add(m);
    }

    private void codecSample(MediaCodec codec, MediaCodec.BufferInfo info) {
        if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
            TimestampSeries series = codecTimestamps.get(codec);
            if (series != null) series.sample(info.presentationTimeUs * 1000L, "codec", codec);
        }
    }

    private <K> void cadence(Map<K, TimestampSeries> counters, K key, long timestamp, String stage) {
        if (key != null) counters.computeIfAbsent(key, ignored -> new TimestampSeries()).sample(timestamp, stage, key);
    }

    private void resetSensor(SessionArm session) {
        synchronized (sensorLock) {
            active = session;
            previousSensorTs = 0;
            fastFrames = 0;
            validSensorAtMs = 0;
        }
    }

    private static final class TimestampSeries {
        private long first;
        private long last;
        private int count;
        private int repeated;
        private int windows;

        synchronized void sample(long timestamp, String stage, Object key) {
            if (timestamp <= 0 || windows >= 24) return;
            if (timestamp <= last) {
                repeated++;
                return;
            }
            if (count == 0) first = timestamp;
            last = timestamp;
            count++;
            if (timestamp - first < 1_000_000_000L) return;
            log("cadence stage=" + stage + " object=" + id(key)
                    + " unique_increasing=" + count + " nonincreasing=" + repeated
                    + " duration_ns=" + (timestamp - first));
            windows++;
            count = 0;
            repeated = 0;
        }
    }

    private static String apkHash(String file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream stream = new FileInputStream(file)) {
            byte[] buffer = new byte[65536];
            for (int count; (count = stream.read(buffer)) != -1;) digest.update(buffer, 0, count);
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte b : digest.digest()) hex.append(Character.forDigit((b >>> 4) & 15, 16))
                .append(Character.forDigit(b & 15, 16));
        return hex.toString();
    }

    private static Object enumValue(Class<?> type, String name) {
        for (Object item : type.getEnumConstants()) if (((Enum<?>) item).name().equals(name)) return item;
        throw new IllegalArgumentException(name);
    }

    private static <K,V> Map<K,V> weakMap() {
        return Collections.synchronizedMap(new WeakHashMap<>());
    }

    private static void hook(Class<?> type, String method, XC_MethodHook action) {
        XposedBridge.hookAllMethods(type, method, action);
    }

    private interface Action { void run(XC_MethodHook.MethodHookParam p) throws Throwable; }

    private static XC_MethodHook before(String name, Action action) { return around(name, action, null); }
    private static XC_MethodHook after(String name, Action action) { return around(name, null, action); }

    private static XC_MethodHook around(String name, Action before, Action after) {
        return around(XC_MethodHook.PRIORITY_DEFAULT, name, before, after);
    }

    private static XC_MethodHook around(int priority, String name, Action before, Action after) {
        return new XC_MethodHook(priority) {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                try { if (before != null) before.run(p); }
                catch (Throwable t) { failure(name, t); }
            }
            @Override protected void afterHookedMethod(MethodHookParam p) {
                try { if (after != null) after.run(p); }
                catch (Throwable t) { failure(name, t); }
            }
        };
    }

    private static String id(Object o) { return Integer.toHexString(System.identityHashCode(o)); }
    private static void log(String text) { Log.i(TAG, "elapsed_ms=" + SystemClock.elapsedRealtime() + " " + text); }

    private static void failure(String stage, Throwable t) {
        if (FAILURE_LIMIT.take(SystemClock.elapsedRealtime()))
            log("error stage=" + stage + " type=" + t.getClass().getSimpleName());
    }
}
