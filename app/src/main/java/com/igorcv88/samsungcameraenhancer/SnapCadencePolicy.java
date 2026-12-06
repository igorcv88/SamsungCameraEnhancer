package com.igorcv88.samsungcameraenhancer;

/** Limits the treatment to the observed Samsung front-camera recording route. */
final class SnapCadencePolicy {
    static final int WIDTH = 1920;
    static final int HEIGHT = 1080;
    static final int FPS_60 = 60;
    static final long MAX_60FPS_DURATION_NS = 16_700_000L;

    static boolean target(String model, int sdk, String firmware, long version, String hash) {
        return targetDevice(model, sdk, firmware) && version == 323222L
                && "f9b88179d95a07dbb24f202606edabbf79d9c732ddd33c562153140116cd7e4e".equals(hash);
    }

    static boolean targetDevice(String model, int sdk, String firmware) {
        return "SM-S938B".equals(model) && sdk == 37 && firmware != null
                && firmware.endsWith("S938BXXUCDZIF");
    }

    static boolean stockRange(int lower, int upper) {
        return (lower == 15 || lower == 30) && upper == 30;
    }

    static boolean sixtyCapable(long minimum) {
        return minimum > 0 && minimum <= MAX_60FPS_DURATION_NS;
    }

    static boolean sourceSize(int width, int height) {
        return width == WIDTH && height == HEIGHT;
    }

    static boolean qhdInput(int width, int height) {
        return width == 2560 && height == 1440;
    }

    static boolean primaryEncoder(String mime, int width, int height, int fps, int bitrate, int colorFormat) {
        return "video/hevc".equals(mime) && sourceSize(width, height) && fps == 30
                && bitrate == 8_000_000 && colorFormat == 0x7f000789;
    }

    static int consecutiveFastFrames(int count, long previous, long now) {
        long delta = now - previous;
        return previous > 0 && delta >= 16_200_000L && delta <= 17_100_000L ? Math.min(12, count + 1) : 0;
    }

    private SnapCadencePolicy() {}
}
