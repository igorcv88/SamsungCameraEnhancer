package com.igorcv88.samsungcameraenhancer;

import org.junit.Test;

import static org.junit.Assert.*;

public final class SnapCadencePolicyTest {
    private static final String SHA = "f9b88179d95a07dbb24f202606edabbf79d9c732ddd33c562153140116cd7e4e";

    @Test public void interventionNeedsTheVerifiedFirmwareAndApk() {
        assertTrue(SnapCadencePolicy.target("SM-S938B", 37, "S938BXXUCDZIF", 323222L, SHA));
        assertFalse(SnapCadencePolicy.target("SM-S938B", 37, "S938BXXUCDZIF", 323223L, SHA));
        assertFalse(SnapCadencePolicy.target("SM-S938B", 37, "S938BXXUCDZIF", 323222L, ""));
        assertFalse(SnapCadencePolicy.target("SM-S938B", 36, "S938BXXUCDZIF", 323222L, SHA));
    }

    @Test public void fhdCanAttemptSixtyAtTheReportedImageReaderRate() {
        assertTrue(SnapCadencePolicy.sixtyCapable(16_666_666L));
        assertFalse(SnapCadencePolicy.sixtyCapable(33_333_333L));
        assertFalse(SnapCadencePolicy.sixtyCapable(0));
        assertTrue(SnapCadencePolicy.stockRange(15, 30));
        assertTrue(SnapCadencePolicy.stockRange(30, 30));
        assertFalse(SnapCadencePolicy.stockRange(15, 60));
        assertTrue(SnapCadencePolicy.qhdInput(2560, 1440));
        assertFalse(SnapCadencePolicy.qhdInput(1440, 2560));
    }

    @Test public void onlyTheKnownEncoderReceivesTheFpsTreatment() {
        assertTrue(SnapCadencePolicy.primaryEncoder("video/hevc", 1920, 1080, 30, 8_000_000, 0x7f000789));
        assertFalse(SnapCadencePolicy.primaryEncoder("video/hevc", 1440, 2560, 30, 8_000_000, 0x7f000789));
        assertFalse(SnapCadencePolicy.primaryEncoder("video/hevc", 1920, 1080, 30, 8_000_000, 21));
        assertFalse(SnapCadencePolicy.primaryEncoder("video/hevc", 544, 960, 29, 8_000_000, 0x7f000789));
    }

    @Test public void duplicateOrThirtyFpsSensorTimestampsDoNotCount() {
        assertEquals(3, SnapCadencePolicy.consecutiveFastFrames(2, 100_000_000, 116_666_667));
        assertEquals(0, SnapCadencePolicy.consecutiveFastFrames(8, 100_000_000, 133_333_333));
        assertEquals(0, SnapCadencePolicy.consecutiveFastFrames(8, 100_000_000, 120_000_000));
        assertEquals(0, SnapCadencePolicy.consecutiveFastFrames(8, 100_000_000, 100_000_000));
        assertEquals(0, SnapCadencePolicy.consecutiveFastFrames(8, 0, 16_666_667));
    }

    @Test public void providerOnlyAcceptsSnapchatAtItsResolvedUidOrItsOwnApp() {
        String module = "com.igorcv88.snapchatcapture";
        assertTrue(ProfileBridgePolicy.allowed(10101, 10100, 10101, "com.snapchat.android", module, "com.snapchat.android"));
        assertTrue(ProfileBridgePolicy.allowed(10100, 10100, 10101, module, module, "com.snapchat.android"));
        assertFalse(ProfileBridgePolicy.allowed(10101, 10100, 10101, "com.android.camera", module, "com.snapchat.android"));
        assertFalse(ProfileBridgePolicy.allowed(10102, 10100, 10101, "com.snapchat.android", module, "com.snapchat.android"));
    }
}
