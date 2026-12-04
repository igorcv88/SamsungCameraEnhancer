package com.igorcv88.samsungcameraenhancer;

final class FrontVideoPolicy {
    static final String PACKAGE = "com.sec.android.app.camera";
    static final String MODULE = "com.igorcv88.samsungcameraenhancer";
    static final String PREFS = "front_video";
    static final String PROFILE = "isp_profile";
    static final String VERSION = "0.10.0-front-mode2-photo-stream";
    static final String CLIENT = "samsung.android.control.cameraClient";
    static final String MODE = "samsung.android.control.shootingMode";
    static final String LIGHT = "samsung.android.control.lightConditionEnableMode";
    static final String RECORD_MIN = "samsung.android.control.recordingMinFps";
    static final String RECORD_MAX = "samsung.android.control.recordingMaxFps";
    static final int TARGET_FPS = 60;

    enum Cadence { NATIVE, FIXED_AE, FIXED_AE_AND_VENDOR }
    enum ColorProbe { NONE, LIGHT_CONDITION, AE_BIAS, HIGH_QUALITY, CAPTURE_INTENT, SHOOTING_MODE, STREAM_USE_CASE }

    enum Profile {
        STOCK("stock", 0, 3),
        CLIENT_FIXED("client_fixed", 4, 3, Cadence.FIXED_AE, false),
        CLIENT_REPEAT("client_repeat", 4, 3, Cadence.NATIVE, true),
        CLIENT_SYNC("client_sync", 4, 3, Cadence.FIXED_AE_AND_VENDOR, false),
        CLIENT_REPEAT_FIXED("client_repeat_fixed", 4, 3, Cadence.FIXED_AE, true),
        CLIENT_REPEAT_SYNC("client_repeat_sync", 4, 3, Cadence.FIXED_AE_AND_VENDOR, true),
        COLOR_LIGHT("color_light", 4, 3, Cadence.FIXED_AE, true, ColorProbe.LIGHT_CONDITION),
        COLOR_EXPOSURE("color_exposure", 4, 3, Cadence.FIXED_AE, true, ColorProbe.AE_BIAS),
        COLOR_HQ("color_hq", 4, 3, Cadence.FIXED_AE, true, ColorProbe.HIGH_QUALITY),
        ISP_PREVIEW_INTENT("isp_preview_intent", 4, 3, Cadence.FIXED_AE, true, ColorProbe.CAPTURE_INTENT),
        ISP_LATE_MODE("isp_late_mode", 4, 3, Cadence.FIXED_AE, true, ColorProbe.SHOOTING_MODE),
        ISP_RECORD_USE_CASE("isp_record_use_case", 4, 3, Cadence.FIXED_AE, true, ColorProbe.STREAM_USE_CASE),
        CLIENT("client", 4, 3),
        MODE("mode", 0, 1),
        BOTH("both", 4, 1);

        final String setting;
        final int client;
        final int mode;
        final Cadence cadence;
        final boolean clientInRepeatingOnly;
        final ColorProbe colorProbe;

        Profile(String setting, int client, int mode) {
            this(setting, client, mode, Cadence.NATIVE, false);
        }

        Profile(String setting, int client, int mode, Cadence cadence, boolean clientInRepeatingOnly) {
            this(setting, client, mode, cadence, clientInRepeatingOnly, ColorProbe.NONE);
        }

        Profile(String setting, int client, int mode, Cadence cadence, boolean clientInRepeatingOnly,
                ColorProbe colorProbe) {
            this.setting = setting;
            this.client = client;
            this.mode = mode;
            this.cadence = cadence;
            this.clientInRepeatingOnly = clientInRepeatingOnly;
            this.colorProbe = colorProbe;
        }

        int requestModeFor(boolean session) {
            return colorFor(session) == ColorProbe.SHOOTING_MODE ? 1 : mode;
        }

        boolean requiresObservedUhd() {
            return colorProbe == ColorProbe.CAPTURE_INTENT || colorProbe == ColorProbe.SHOOTING_MODE
                    || colorProbe == ColorProbe.STREAM_USE_CASE;
        }

        int clientFor(boolean session) {
            return session && clientInRepeatingOnly ? 0 : client;
        }

        // Late arms preserve the entire initial session request, not just cameraClient.
        boolean changesCadence(boolean session) {
            return cadence != Cadence.NATIVE && !(session && clientInRepeatingOnly);
        }

        boolean changesVendorMinimum(boolean session) {
            return cadence == Cadence.FIXED_AE_AND_VENDOR && changesCadence(session);
        }

        ColorProbe colorFor(boolean session) {
            return session ? ColorProbe.NONE : colorProbe;
        }

        boolean requiresNative60() {
            return cadence != Cadence.NATIVE || clientInRepeatingOnly;
        }

        static Profile fromSetting(String setting) {
            if (setting == null || "client_repeat_fixed_photo".equals(setting)) return ISP_RECORD_USE_CASE;
            for (Profile profile : values()) {
                if (profile.setting.equals(setting)) return profile;
            }
            return STOCK;
        }
    }

    static boolean supported(String model, int sdk, String display, String incremental, long appVersion, String dexHash) {
        return "SM-S938B".equals(model) && sdk == 37
                && ("S938BXXUCDZIF".equals(incremental) || "S938BXXUCDZIF".equals(display)
                    || (display != null && display.endsWith(".S938BXXUCDZIF")))
                && appVersion == 1700043000L
                && "49b82c37a7a17c6762cfb537b9a03be2143711313ea454edcef3f6c2e3530b8c".equals(dexHash);
    }

    // Exact front selfie maker (mode 2), not normal rear/Pro/portrait modes.
    static boolean isNormalPhotoParameters(String parameters) {
        if (parameters == null) return false;
        boolean photo = false, nonRecording = false, sdr = false;
        for (String p : parameters.split(";")) {
            if (p.startsWith("shootingmode=")) {
                if (photo || !p.equals("shootingmode=2")) return false;
                photo = true;
            } else if (p.startsWith("recording-fps=")) {
                if (nonRecording || !p.equals("recording-fps=0")) return false;
                nonRecording = true;
            } else if (p.startsWith("recording_dr_mode=")) {
                if (sdr || !p.equals("recording_dr_mode=sdr")) return false;
                sdr = true;
            }
        }
        return photo && nonRecording && sdr;
    }

    static boolean isNormalPhotoRequest(Integer intent, Integer client, Integer mode, Integer maxFps) {
        return (Integer.valueOf(1).equals(intent) || Integer.valueOf(2).equals(intent)
                || Integer.valueOf(5).equals(intent))
                && Integer.valueOf(0).equals(client)
                && Integer.valueOf(2).equals(mode) && (maxFps == null || maxFps == 0);
    }

    static boolean isStockSdrVideo(String cameraParameters) {
        if (cameraParameters == null) return false;
        boolean sdr = false;
        boolean video = false;
        for (String parameter : cameraParameters.split(";")) {
            if (parameter.startsWith("recording_dr_mode=")) {
                if (sdr || !parameter.equals("recording_dr_mode=sdr")) return false;
                sdr = true;
            } else if (parameter.startsWith("shootingmode=")) {
                if (video || !parameter.equals("shootingmode=3")) return false;
                video = true;
            }
        }
        return sdr && video;
    }

    static String cameraParametersFor(Profile profile, String stock) {
        if (!isStockSdrVideo(stock)) return null;
        if (profile.mode == 3) return stock;
        String[] parameters = stock.split(";", -1);
        for (int index = 0; index < parameters.length; index++) {
            if (parameters[index].equals("shootingmode=3")) parameters[index] = "shootingmode=1";
        }
        return String.join(";", parameters);
    }

    static boolean isConfiguredForNative60(String parameters) {
        if (parameters == null) return false;
        boolean found = false;
        for (String parameter : parameters.split(";")) {
            if (!parameter.startsWith("recording-fps=")) continue;
            if (found || !parameter.equals("recording-fps=" + TARGET_FPS)) return false;
            found = true;
        }
        return found;
    }

    // Only called after the exact build, SDR video, native recording-fps=60,
    // logical front camera and advertised [60,60] checks in the hook.
    // R4 initial session AE=[15,30], private recording range=[15,60].
    static boolean supportsStockAeCadence(boolean session, Integer lower, Integer upper) {
        if (lower == null || upper == null) return false;
        if (lower == 15 && upper == TARGET_FPS || lower == TARGET_FPS && upper == TARGET_FPS) return true;
        return session && lower == 15 && upper == 30;
    }

    static boolean supportsStockVendorCadence(Integer minimum, Integer maximum) {
        return maximum != null && maximum == TARGET_FPS
                && minimum != null && (minimum == 15 || minimum == TARGET_FPS);
    }

    // Camera2 PREVIEW (1) and VIDEO_RECORD (3) are the values verified in R9/R10.
    static Integer captureIntentFor(Profile profile, boolean session, Integer stockIntent) {
        if (profile.colorFor(session) == ColorProbe.CAPTURE_INTENT && Integer.valueOf(3).equals(stockIntent))
            return 1;
        return stockIntent;
    }

    static final long OBSERVED_UHD_RECORD_USE_CASE = 0x410000L;
    static final long VIDEO_RECORD_USE_CASE = 3L;
    static final long OBSERVED_PHOTO_USE_CASE = 0x20000L;
    static final long STILL_CAPTURE_USE_CASE = 2L;

    static boolean normalFrontMaker(String cameraId, String maker, boolean photo) {
        return "1".equals(cameraId) && (photo ? "com.samsung.android.camera.core2.maker.SelfiePhotoMaker"
                : "com.samsung.android.camera.core2.maker.VideoMaker").equals(maker);
    }

    // Native full-resolution pair only: JPEG/BLOB and YUV, not RAW or draft/thumbnail.
    static boolean photoOutputCandidate(long useCase, int format, int width, int height, int surfaces) {
        return useCase == OBSERVED_PHOTO_USE_CASE && surfaces == 1
                && (format == 33 || format == 35) && width == 4000 && height >= 2252 && height <= 3000;
    }

    static boolean supportsStillCaptureUseCase(long[] available) {
        if (available == null) return false;
        for (long value : available) if (value == STILL_CAPTURE_USE_CASE) return true;
        return false;
    }

    static boolean supportsVideoRecordUseCase(long[] available) {
        if (available == null) return false;
        for (long value : available) if (value == VIDEO_RECORD_USE_CASE) return true;
        return false;
    }

    static boolean isUhdRecordingSize(int width, int height) {
        return width == 3840 && height == 2160;
    }

    static boolean isStockVideoRequest(Integer intent, Integer client, Integer mode) {
        return (Integer.valueOf(1).equals(intent) || Integer.valueOf(3).equals(intent))
                && Integer.valueOf(0).equals(client) && Integer.valueOf(3).equals(mode);
    }

    // R5 exposureTime*ISO differs by ~0.88 EV in representative, not perfectly
    // matched frames. Test a bounded +0.75 EV AE target, not manual gain.
    // Return null if the stock request is already user-compensated or locked,
    // or the advertised range/step cannot implement a small positive bias.
    static Integer exposureProbeSteps(Integer stock, Boolean locked, double step, int lower, int upper) {
        if (!Integer.valueOf(0).equals(stock) || !Boolean.FALSE.equals(locked)
                || !Double.isFinite(step) || step <= 0 || lower > 0 || upper <= 0) return null;
        long rounded = Math.round(0.75 / step);
        if (rounded < 1 || rounded > upper) return null;
        double actual = rounded * step;
        return actual >= 0.5 && actual <= 1.0 ? (int) rounded : null;
    }

    static boolean supportsMode(int[] advertised, int desired) {
        if (advertised == null) return false;
        for (int value : advertised) if (value == desired) return true;
        return false;
    }

    private FrontVideoPolicy() {}
}
