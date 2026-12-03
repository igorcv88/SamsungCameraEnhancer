package com.igorcv88.samsungcameraenhancer;

/** Signature of the stock front video requests observed on DZIF. */
final class FrontVideoPolicy {
    static final String PACKAGE = "com.sec.android.app.camera";
    static final String MODULE = "com.igorcv88.samsungcameraenhancer";
    static final String PREFS = "front_video";
    static final String ENABLED = "light_condition";
    static final String VERSION = "0.2.0-front-video";
    static final String LIGHT = "samsung.android.control.lightConditionEnableMode";

    static boolean supported(String model, int sdk, String display, String incremental, long appVersion, String dexHash) {
        return "SM-S938B".equals(model) && sdk == 37
                && ("S938BXXUCDZIF".equals(incremental) || "S938BXXUCDZIF".equals(display)
                    || (display != null && display.endsWith(".S938BXXUCDZIF")))
                && appVersion == 1700043000L
                && "49b82c37a7a17c6762cfb537b9a03be2143711313ea454edcef3f6c2e3530b8c".equals(dexHash);
    }

    static boolean isSdr(String cameraParameters) {
        if (cameraParameters == null) return false;
        boolean sdr = false;
        for (String parameter : cameraParameters.split(";")) {
            if (!parameter.startsWith("recording_dr_mode=")) continue;
            if (sdr || !parameter.equals("recording_dr_mode=sdr")) return false;
            sdr = true;
        }
        return sdr;
    }

    static boolean eligible(String cameraId, boolean front, boolean regularSdr,
                            Integer intent, Integer client, Integer mode, Integer light,
                            int lowerFps, int upperFps) {
        return "1".equals(cameraId) && front && regularSdr
                && Integer.valueOf(3).equals(intent)
                && Integer.valueOf(0).equals(client)
                && Integer.valueOf(3).equals(mode)
                && Integer.valueOf(0).equals(light)
                && lowerFps == 15 && (upperFps == 30 || upperFps == 60);
    }

    private FrontVideoPolicy() {}
}
