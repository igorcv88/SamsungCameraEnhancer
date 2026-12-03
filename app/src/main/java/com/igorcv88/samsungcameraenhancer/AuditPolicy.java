package com.igorcv88.samsungcameraenhancer;

import java.util.Set;

/** Explicit allowlist. Do not log arbitrary metadata or object descriptions. */
final class AuditPolicy {
    static final Set<String> PACKAGES = Set.of(
            "com.sec.android.app.camera", "com.snapchat.android", "com.whatsapp");
    static final Set<String> KEYS = Set.of(
            "android.control.mode", "android.control.captureIntent", "android.control.sceneMode",
            "android.control.effectMode", "android.control.aeMode", "android.control.aeLock",
            "android.control.aeState", "android.control.aeExposureCompensation",
            "android.control.aeTargetFpsRange", "android.control.awbMode",
            "android.control.awbLock", "android.control.awbState",
            "android.control.afMode", "android.control.afState",
            "android.control.videoStabilizationMode", "android.lens.opticalStabilizationMode",
            "android.colorCorrection.mode", "android.colorCorrection.gains",
            "android.colorCorrection.transform", "android.colorCorrection.aberrationMode",
            "android.tonemap.mode", "android.tonemap.curve", "android.tonemap.curveRed",
            "android.tonemap.curveGreen", "android.tonemap.curveBlue",
            "android.tonemap.gamma", "android.tonemap.presetCurve",
            "android.noiseReduction.mode", "android.edge.mode", "android.shading.mode",
            "android.sensor.exposureTime", "android.sensor.sensitivity",
            "android.sensor.frameDuration", "android.sensor.dynamicBlackLevel",
            "android.sensor.dynamicWhiteLevel", "android.sensor.timestamp",
            "android.sensor.pixelMode", "android.sensor.rawBinningFactorUsed",
            "samsung.android.control.recordingMinFps", "samsung.android.control.recordingMaxFps",
            "samsung.android.control.rangeSensorMode", "samsung.android.control.adaptivePixelMode",
            "samsung.android.control.operationMode", "samsung.android.sensor.streamType",
            "samsung.android.sensor.pixelMode",
            "org.codeaurora.qcamera3.sensor_meta_data.sensor_mode_index",
            "org.codeaurora.qcamera3.sensor_meta_data.current_mode",
            "org.codeaurora.qcamera3.sensor_meta_data.targetFPS",
            "org.codeaurora.qcamera3.sensor_meta_data.sensorDynamicFPS",
            "org.codeaurora.qcamera3.sensor_meta_data.dynamicSensorModeSwitch",
            "android.scaler.cropRegion", "android.control.zoomRatio",
            "android.statistics.faceDetectMode",
            "samsung.android.control.cameraClient", "samsung.android.control.shootingMode",
            "samsung.android.control.lightConditionEnableMode", "samsung.android.control.lightCondition",
            "samsung.android.control.liveHdrMode", "samsung.android.control.liveHdrLevel",
            "samsung.android.control.liveHdrState", "samsung.android.control.wbLevel",
            "samsung.android.control.colorTemperature", "samsung.android.control.globalToneMap",
            "samsung.android.control.colorSpaceMode",
            "samsung.android.colorCorrection.transformSwIsp",
            "samsung.android.colorCorrection.gainsSwIsp",
            "samsung.android.control.beautyFaceRetouchLevel",
            "samsung.android.control.beautyFaceSkinColor", "samsung.android.control.beautySceneIndex",
            "samsung.android.control.vdisPreviewMargin", "samsung.android.unihal.videoVdisMode",
            "samsung.android.unihal.videoMode", "samsung.android.unihal.videoBeautyLevel",
            "samsung.android.lens.opticalStabilizationOperationMode"
    );

    static boolean allowedPackage(String packageName) {
        return packageName != null && PACKAGES.contains(packageName);
    }

    static boolean allowedKey(String key) {
        return key != null && KEYS.contains(key);
    }

    /** Rate limit per stream, without reading values on unsampled frames. */
    static final class Sampler {
        private final long intervalMs;
        private final int limit;
        private long last = Long.MIN_VALUE;
        private int count;
        Sampler(long intervalMs, int limit) {
            if (intervalMs < 0 || limit < 1) throw new IllegalArgumentException();
            this.intervalMs = intervalMs;
            this.limit = limit;
        }
        synchronized boolean take(long now) {
            if (count >= limit || (count != 0 && now - last < intervalMs)) return false;
            last = now;
            count++;
            return true;
        }
    }
    private AuditPolicy() {}
}
