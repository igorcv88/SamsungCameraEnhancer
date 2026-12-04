package com.igorcv88.samsungcameraenhancer;

import org.junit.Test;
import static org.junit.Assert.*;

public final class ColorProbePolicyTest {
    @Test public void newArmsPreserveLateFixedBaselineAndInitialSession() {
        var baseline = FrontVideoPolicy.Profile.CLIENT_REPEAT_FIXED;
        var arms = new FrontVideoPolicy.Profile[]{FrontVideoPolicy.Profile.COLOR_LIGHT,
                FrontVideoPolicy.Profile.COLOR_EXPOSURE, FrontVideoPolicy.Profile.COLOR_HQ};
        for (var arm : arms) {
            assertEquals(baseline.cadence, arm.cadence);
            assertEquals(baseline.mode, arm.mode);
            assertEquals(0, arm.clientFor(true));
            assertEquals(4, arm.clientFor(false));
            assertFalse(arm.changesCadence(true));
            assertTrue(arm.changesCadence(false));
            assertFalse(arm.changesVendorMinimum(false));
            assertTrue(arm.requiresNative60());
            assertEquals(FrontVideoPolicy.ColorProbe.NONE, arm.colorFor(true));
            assertNotEquals(FrontVideoPolicy.ColorProbe.NONE, arm.colorFor(false));
            assertEquals(arm, FrontVideoPolicy.Profile.fromSetting(arm.setting));
        }
        assertEquals(FrontVideoPolicy.ColorProbe.NONE, baseline.colorFor(false));
        assertEquals(FrontVideoPolicy.ColorProbe.LIGHT_CONDITION, arms[0].colorFor(false));
        assertEquals(FrontVideoPolicy.ColorProbe.AE_BIAS, arms[1].colorFor(false));
        assertEquals(FrontVideoPolicy.ColorProbe.HIGH_QUALITY, arms[2].colorFor(false));
    }

    @Test public void previewIntentIsOptInAndLateOnly() {
        var arm = FrontVideoPolicy.Profile.ISP_PREVIEW_INTENT;
        var baseline = FrontVideoPolicy.Profile.CLIENT_REPEAT_FIXED;
        assertEquals(arm, FrontVideoPolicy.Profile.fromSetting("isp_preview_intent"));
        assertEquals(baseline.cadence, arm.cadence);
        assertEquals(baseline.mode, arm.mode);
        assertEquals(baseline.clientFor(false), arm.clientFor(false));
        assertEquals(baseline.clientFor(true), arm.clientFor(true));
        assertFalse(arm.changesCadence(true));
        assertFalse(arm.changesVendorMinimum(false));
        assertEquals(Integer.valueOf(3), FrontVideoPolicy.captureIntentFor(arm, true, 3));
        assertEquals(Integer.valueOf(1), FrontVideoPolicy.captureIntentFor(arm, false, 3));
        assertEquals(Integer.valueOf(1), FrontVideoPolicy.captureIntentFor(arm, false, 1));
        assertEquals(Integer.valueOf(3), FrontVideoPolicy.captureIntentFor(baseline, false, 3));
        assertNull(FrontVideoPolicy.captureIntentFor(arm, false, null));
    }

    @Test public void intentArmRequiresObservedUhdOutputSignature() {
        assertEquals(0x410000L, FrontVideoPolicy.OBSERVED_UHD_RECORD_USE_CASE);
        assertTrue(FrontVideoPolicy.isUhdRecordingSize(3840, 2160));
        assertFalse(FrontVideoPolicy.isUhdRecordingSize(1920, 1080));
    }

    @Test public void r12ModesSeparateSetupFromLateRequestsAndStreamSelection() {
        var mode = FrontVideoPolicy.Profile.ISP_LATE_MODE;
        var stream = FrontVideoPolicy.Profile.ISP_RECORD_USE_CASE;
        for (var arm : new FrontVideoPolicy.Profile[]{mode, stream}) {
            assertEquals(3, arm.mode);
            assertEquals(3, arm.requestModeFor(true));
            assertEquals(0, arm.clientFor(true));
            assertEquals(4, arm.clientFor(false));
            assertFalse(arm.changesCadence(true));
            assertTrue(arm.changesCadence(false));
            assertFalse(arm.changesVendorMinimum(false));
            assertTrue(arm.requiresObservedUhd());
            assertEquals(Integer.valueOf(3), FrontVideoPolicy.captureIntentFor(arm, false, 3));
        }
        assertEquals(1, mode.requestModeFor(false));
        assertEquals(3, stream.requestModeFor(false));
        assertFalse(FrontVideoPolicy.Profile.CLIENT_REPEAT_FIXED.requiresObservedUhd());
        assertTrue(FrontVideoPolicy.supportsVideoRecordUseCase(new long[]{0, 3}));
        assertFalse(FrontVideoPolicy.supportsVideoRecordUseCase(new long[]{0, 0x410000L}));
        assertFalse(FrontVideoPolicy.supportsVideoRecordUseCase(null));
    }

    @Test public void exposureUsesAdvertisedStepsAndBounds() {
        assertEquals(Integer.valueOf(2), FrontVideoPolicy.exposureProbeSteps(0, false, 1.0/3, -6, 6));
        assertEquals(Integer.valueOf(2), FrontVideoPolicy.exposureProbeSteps(0, false, 0.5, -6, 6));
        assertEquals(Integer.valueOf(3), FrontVideoPolicy.exposureProbeSteps(0, false, 0.25, -8, 8));
        assertNull(FrontVideoPolicy.exposureProbeSteps(0, false, 1.5, -4, 4));
        assertNull(FrontVideoPolicy.exposureProbeSteps(0, false, 0.25, -1, 2));
        assertNull(FrontVideoPolicy.exposureProbeSteps(0, false, 0, -6, 6));
        assertNull(FrontVideoPolicy.exposureProbeSteps(0, false, Double.NaN, -6, 6));
        assertNull(FrontVideoPolicy.exposureProbeSteps(0, false, Double.POSITIVE_INFINITY, -6, 6));
        assertNull(FrontVideoPolicy.exposureProbeSteps(0, false, Double.MIN_VALUE, -6, 6));
        assertNull(FrontVideoPolicy.exposureProbeSteps(0, false, 0.25, 1, 4));
    }

    @Test public void exposureDoesNotOverrideExistingCompensationOrLock() {
        assertNull(FrontVideoPolicy.exposureProbeSteps(1, false, 0.25, -8, 8));
        assertNull(FrontVideoPolicy.exposureProbeSteps(-1, false, 0.25, -8, 8));
        assertNull(FrontVideoPolicy.exposureProbeSteps(0, true, 0.25, -8, 8));
        assertNull(FrontVideoPolicy.exposureProbeSteps(0, null, 0.25, -8, 8));
        assertNull(FrontVideoPolicy.exposureProbeSteps(null, false, 0.25, -8, 8));
    }

    @Test public void qualityModeMustBeAdvertised() {
        assertTrue(FrontVideoPolicy.supportsMode(new int[]{0,1,2}, 2));
        assertFalse(FrontVideoPolicy.supportsMode(new int[]{0,1}, 2));
        assertFalse(FrontVideoPolicy.supportsMode(null, 2));
    }
}
