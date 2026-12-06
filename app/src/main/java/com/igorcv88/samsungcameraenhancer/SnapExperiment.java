package com.igorcv88.samsungcameraenhancer;

import android.annotation.SuppressLint;
import android.app.Application;
import android.content.Context;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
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
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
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
    private static final String SDK = "com.samsung.android.v4.sdk.camera.";
    private static final AuditPolicy.Sampler FAILURE_LIMIT = new AuditPolicy.Sampler(2000, 24);

    private final SnapProfile.Mode profile;
    private final CameraManager cameras;
    private final ClassLoader loader;
    private final Map<CaptureRequest.Builder, CameraDevice> builders = weakMap();
    private final Map<Surface, ReaderOutput> readerOutputs = weakMap();
    private final Map<MediaMuxer, Map<Integer, TimestampSeries>> muxerTracks = weakMap();
    private final Map<CameraDevice, Map<Surface, Boolean>> observedOutputs = weakMap();
    private final AuditPolicy.Sampler captureLog = new AuditPolicy.Sampler(2000, 120);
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
    private volatile String selectedCamera;
    private volatile SessionArm active;
    private volatile SessionArm latestCandidate;
    private volatile long validSensorAtMs;
    private long previousSensorTs;
    private int fastFrames;

    private Constructor<CaptureRequest> requestCopy;
    private Field logicalSettings;
    private Method setMetadata;
    private Method requestTargets;
    private Field settingsBuilder;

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
            if (selected != SnapProfile.Mode.STOCK) {
                long version = context.getPackageManager().getPackageInfo(SnapProfile.PACKAGE, 0).getLongVersionCode();
                String hash = apkHash(context.getApplicationInfo().sourceDir);
                if (!SnapCadencePolicy.target(Build.MODEL, Build.VERSION.SDK_INT, Build.VERSION.INCREMENTAL, version, hash)
                        && !SnapCadencePolicy.target(Build.MODEL, Build.VERSION.SDK_INT, Build.DISPLAY, version, hash)) {
                    log("unsupported_build profile=" + selected);
                    return;
                }
            }
            new SnapExperiment(selected, context, lp.classLoader).install();
        }));
    }

    private void install() throws Exception {
        if (profile == SnapProfile.Mode.FPS_60) {
            resolveCaptureRequests();
            installSourceSize();
        }
        installReaders();
        installCadenceObservers();
        requestTargets = accessibleMethod(CaptureRequest.class, "getTargets");
        installSessionObservers();
        installMuxerObserver();
        hook(CameraManager.class, "openCamera", before("camera_open", p -> {
            if (p.args[0] instanceof String id) {
                selectedCamera = id;
                latestCandidate = null;
                resetSensor(null);
                log("camera_open id=" + id);
            }
        }));
        if (profile == SnapProfile.Mode.VDIS_30 || profile == SnapProfile.Mode.FPS_60) {
            Class<?> device = Class.forName("android.hardware.camera2.impl.CameraDeviceImpl");
            hook(device, "createCaptureRequest", after("builder", p -> {
                if (p.thisObject instanceof CameraDevice camera
                        && FRONT.equals(camera.getId())
                        && p.getResult() instanceof CaptureRequest.Builder builder) builders.put(builder, camera);
            }));
            hook(device, "close", after("camera_close", p -> {
                SessionArm current = active;
                if (current != null && current.device == p.thisObject) resetSensor(null);
            }));
            installVendorSdk();
            if (profile == SnapProfile.Mode.FPS_60) installFrameRate(device);
            mutationsReady = true;
        }
        log("armed profile=" + profile + " version=" + BuildConfig.VERSION_NAME);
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
                    Object selected = profile == SnapProfile.Mode.VDIS_30 ? on : off;
                    p.setObjectExtra("requested", selected);
                    p.setObjectExtra("stock", p.args[2]);
                    p.args[2] = selected;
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
        settingsBuilder = Class.forName("y1b", false, loader).getDeclaredField("c");
        settingsBuilder.setAccessible(true);
        if (settingsBuilder.getType() != CaptureRequest.Builder.class) throw new IllegalStateException("builder");
    }

    private void installFrameRate(Class<?> deviceClass) throws Exception {
        // The OEM input topology can be checked only after the app constructs the outputs.
        Method createSession = deviceClass.getDeclaredMethod("createCaptureSession", SessionConfiguration.class);
        XposedBridge.hookMethod(createSession, around("session", this::prepareSession, p -> {
            if (p.getObjectExtra("stock") instanceof CaptureRequest stock
                    && p.args[0] instanceof SessionConfiguration config) {
                config.setSessionParameters(stock);
                if (p.hasThrowable() && p.getObjectExtra("candidate") instanceof SessionArm candidate) {
                    pending.remove(config.getStateCallback(), candidate);
                    if (latestCandidate == candidate) latestCandidate = null;
                    log("fps_session_dispatch_failed");
                }
            }
        }));
        Class<?> sessionClass = Class.forName("android.hardware.camera2.impl.CameraCaptureSessionImpl");
        hook(sessionClass, "setRepeatingRequest", before("repeat", this::repeat));
        hook(sessionClass, "setSingleRepeatingRequest", before("repeat", this::repeat));
        hook(sessionClass, "setRepeatingBurst", before("burst", this::repeat));
        hook(sessionClass, "setRepeatingBurstRequests", before("burst", this::repeat));
        Class<?> selector = Class.forName("l601", false, loader);
        Class<?> phase = settingsBuilder.getDeclaringClass();
        Class<?> range = Class.forName("xnl0", false, loader);
        Constructor<?> newRange = range.getDeclaredConstructor(Comparable.class, Comparable.class);
        newRange.setAccessible(true);
        Method choose = selector.getDeclaredMethod("a", Object.class, phase);
        XposedBridge.hookMethod(choose, before("app_fps_setting", p -> {
            SessionArm current = active;
            if (mutationsReady && current != null && FRONT.equals(selectedCamera) && range.isInstance(p.args[0])
                    && builders.get(settingsBuilder.get(p.args[1])) == current.device)
                p.args[0] = newRange.newInstance(60, 60);
        }));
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
                log("fps_session_skipped private_size=" + size);
                return;
            }
            candidate = surface;
        }
        CaptureRequest stock = config.getSessionParameters();
        if (candidate == null || stock == null || !targets(stock).isEmpty() && !targets(stock).contains(candidate)) {
            log("fps_session_skipped reason=unrecognized_topology");
            return;
        }
        CaptureRequest changed = requestAt60(stock);
        if (changed == null) return;
        CameraCaptureSession.StateCallback callback = config.getStateCallback();
        registerCallback(callback);
        config.setSessionParameters(changed);
        boolean dispatch = false;
        try {
            // The R1 physical session rejected fixed AE in its initial
            // parameters. Preserve the admitted stock topology and test
            // fixed AE only after onConfigured, as a separate late probe.
            boolean lateOnly = false;
            try {
                if (!device.isSessionConfigurationSupported(config)) {
                    config.setSessionParameters(stock);
                    lateOnly = true;
                    log("fps_session_initial_rejected fallback=late_only");
                }
            } catch (UnsupportedOperationException e) {
                config.setSessionParameters(stock);
                lateOnly = true;
                log("fps_session_query_unavailable fallback=late_only");
            }
            SessionArm proposed = new SessionArm(device, candidate);
            latestCandidate = proposed;
            pending.put(callback, proposed);
            p.setObjectExtra("candidate", proposed);
            p.setObjectExtra("stock", stock);
            dispatch = true;
            log("fps_session_requested phase=" + (lateOnly ? "late_only" : "initial_and_late")
                    + " ae=" + (lateOnly ? stock.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE) : RANGE_60)
                    + " private=1920x1080 outputs=" + config.getOutputConfigurations().size());
        } finally {
            if (!dispatch) config.setSessionParameters(stock);
        }
    }

    private synchronized void registerCallback(CameraCaptureSession.StateCallback callback) throws Exception {
        Method m = callback.getClass().getMethod("onConfigured", CameraCaptureSession.class);
        if (callbackMethods.contains(m)) return;
        XposedBridge.hookMethod(m, before("configured", p -> {
            if (!(p.thisObject instanceof CameraCaptureSession.StateCallback c)
                    || !(p.args[0] instanceof CameraCaptureSession session)) return;
            SessionArm request = pending.remove(c);
            if (request != null && request == latestCandidate && request.device == session.getDevice() && FRONT.equals(selectedCamera)) {
                armed.put(session, request);
                resetSensor(request);
                log("fps_session_configured source=" + id(request.source));
            }
        }));
        callbackMethods.add(m);
    }

    private void repeat(XC_MethodHook.MethodHookParam p) throws Exception {
        SessionArm current = active;
        if (!mutationsReady || !(p.thisObject instanceof CameraCaptureSession session) || current == null
                || !FRONT.equals(selectedCamera) || armed.get(session) != current) return;
        if (p.args[0] instanceof CaptureRequest request && targets(request).contains(current.source)) {
            CaptureRequest replacement = requestAt60(request);
            if (replacement != null) p.args[0] = replacement;
        } else if (p.args[0] instanceof java.util.List<?> list && !list.isEmpty()) {
            var copied = new ArrayList<CaptureRequest>();
            for (Object item : list) {
                if (!(item instanceof CaptureRequest request) || !targets(request).contains(current.source)) return;
                CaptureRequest replacement = requestAt60(request);
                if (replacement == null) return;
                copied.add(replacement);
            }
            p.args[0] = copied;
        }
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

    private void installSourceSize() throws Exception {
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
            if (!mutationsReady || action.getInt(p.thisObject) != 0 || !FRONT.equals(selectedCamera)) return;
            Object current = streamSize.get(p.thisObject);
            if (!dimensions.isInstance(current)
                    || !SnapCadencePolicy.qhdInput((int) width.invoke(current), (int) height.invoke(current))
                    || !supportsFixed60()) return;
            Object changed = size.newInstance(SnapCadencePolicy.WIDTH, SnapCadencePolicy.HEIGHT);
            streamSize.set(p.thisObject, changed);
            p.setObjectExtra("stock_size", current);
            log("reader_dimensions_requested 2560x1440_to_1920x1080");
        }, p -> {
            Object stock = p.getObjectExtra("stock_size");
            if (stock != null) streamSize.set(p.thisObject, stock);
        }));
    }

    private void installReaders() {
        hook(ImageReader.class, "getSurface", after("reader_surface", p -> {
            if (p.thisObject instanceof ImageReader reader && p.getResult() instanceof Surface surface) {
                readerOutputs.put(surface, new ReaderOutput(reader.getImageFormat(),
                        new Size(reader.getWidth(), reader.getHeight())));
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
            Map<Surface, Boolean> surfaces = weakMap();
            observedOutputs.put(device, surfaces);
            for (OutputConfiguration output : config.getOutputConfigurations()) {
                for (Surface surface : output.getSurfaces()) {
                    surfaces.put(surface, true);
                    if (Build.VERSION.SDK_INT >= 33)
                        log("session_output device=" + id(device) + " surface=" + id(surface)
                                + " reader=" + readerOutputs.get(surface) + " use_case=" + output.getStreamUseCase());
                }
            }
        }));
        Class<?> sessionClass = Class.forName("android.hardware.camera2.impl.CameraCaptureSessionImpl");
        for (String method : new String[]{"capture", "captureSingleRequest", "captureBurst",
                "captureBurstRequests", "setRepeatingRequest", "setSingleRepeatingRequest",
                "setRepeatingBurst", "setRepeatingBurstRequests"}) {
            hook(sessionClass, method, before("observe_targets", p -> {
                if (!(p.thisObject instanceof CameraCaptureSession session)
                        || !FRONT.equals(session.getDevice().getId())) return;
                Map<Surface, Boolean> surfaces = observedOutputs.get(session.getDevice());
                if (surfaces == null || !captureLog.take(SystemClock.elapsedRealtime())) return;
                if (p.args[0] instanceof CaptureRequest request) logTargets(session, surfaces, method, request);
                if (p.args[0] instanceof Collection<?> requests)
                    for (Object item : requests)
                        if (item instanceof CaptureRequest request && captureLog.take(SystemClock.elapsedRealtime()))
                            logTargets(session, surfaces, method, request);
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
    }

    private void installCadenceObservers() {
        if (profile == SnapProfile.Mode.FPS_60) XposedBridge.hookAllConstructors(TotalCaptureResult.class, after("sensor", p -> {
            if (!(p.thisObject instanceof TotalCaptureResult result)) return;
            CaptureRequest request = result.getRequest();
            Long timestamp = result.get(CaptureResult.SENSOR_TIMESTAMP);
            if (request == null || timestamp == null) return;
            synchronized (sensorLock) {
                SessionArm current = active;
                if (current == null || !targets(request).contains(current.source)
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
        hook(MediaCodec.class, "configure", around("encoder_config", p -> {
            if (!(p.args[0] instanceof MediaFormat format) || p.args.length < 4
                    || !(p.args[p.args.length - 1] instanceof Integer flags)
                    || (flags & MediaCodec.CONFIGURE_FLAG_ENCODE) == 0) return;
            String mime = format.getString(MediaFormat.KEY_MIME);
            if (!"video/hevc".equals(mime) && !"video/avc".equals(mime)) return;
            int width = format.getInteger(MediaFormat.KEY_WIDTH, -1);
            int height = format.getInteger(MediaFormat.KEY_HEIGHT, -1);
            int fps = format.getInteger(MediaFormat.KEY_FRAME_RATE, -1);
            int bitrate = format.getInteger(MediaFormat.KEY_BIT_RATE, -1);
            int pixelFormat = format.getInteger(MediaFormat.KEY_COLOR_FORMAT, -1);
            if (mutationsReady && profile == SnapProfile.Mode.FPS_60 && FRONT.equals(selectedCamera)
                    && SnapCadencePolicy.primaryEncoder(mime, width, height, fps, bitrate, pixelFormat)) {
                if (freshSensor60()) {
                    MediaFormat changed = new MediaFormat(format);
                    changed.setInteger(MediaFormat.KEY_FRAME_RATE, 60);
                    p.args[0] = changed;
                    p.setObjectExtra("rate_changed", true);
                    fps = 60;
                } else if (sdkLog.take(SystemClock.elapsedRealtime())) {
                    log("encoder_60_skipped reason=sensor_not_confirmed");
                }
            }
            if (surfaceLog.take(SystemClock.elapsedRealtime()))
                log("encoder_request codec=" + id(p.thisObject) + " mime=" + mime + " width=" + width
                        + " height=" + height + " fps=" + fps + " bitrate=" + bitrate
                        + " sensor60_age_ms=" + (validSensorAtMs == 0 ? -1
                                : SystemClock.elapsedRealtime() - validSensorAtMs)
                        + " color_standard=" + format.getInteger(MediaFormat.KEY_COLOR_STANDARD, -1)
                        + " color_range=" + format.getInteger(MediaFormat.KEY_COLOR_RANGE, -1)
                        + " color_transfer=" + format.getInteger(MediaFormat.KEY_COLOR_TRANSFER, -1));
        }, p -> {
            if (p.hasThrowable() && Boolean.TRUE.equals(p.getObjectExtra("rate_changed")))
                log("encoder_60_config_failed");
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

    private void cadence(Map<Object, TimestampSeries> counters, Object key, long timestamp, String stage) {
        if (key != null) counters.computeIfAbsent(key, ignored -> new TimestampSeries()).sample(timestamp, stage, key);
    }

    private boolean freshSensor60() {
        long validAt = validSensorAtMs;
        return validAt > 0 && SystemClock.elapsedRealtime() - validAt < 1200;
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
        return new XC_MethodHook() {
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
