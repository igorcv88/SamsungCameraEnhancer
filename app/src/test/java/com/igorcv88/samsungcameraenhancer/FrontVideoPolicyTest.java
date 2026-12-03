package com.igorcv88.samsungcameraenhancer;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class FrontVideoPolicyTest {
    private static final String DISPLAY = "BP4A.260901.001.S938BXXUCDZIF";
    private static final String DEX = "49b82c37a7a17c6762cfb537b9a03be2143711313ea454edcef3f6c2e3530b8c";

    @Test public void exactTargetBuildOnly() {
        assertTrue(FrontVideoPolicy.supported("SM-S938B", 37, DISPLAY, null, 1700043000L, DEX));
        assertFalse(FrontVideoPolicy.supported("SM-S938U", 37, DISPLAY, null, 1700043000L, DEX));
        assertFalse(FrontVideoPolicy.supported("SM-S938B", 36, DISPLAY, null, 1700043000L, DEX));
        assertFalse(FrontVideoPolicy.supported("SM-S938B", 37, DISPLAY + "1", null, 1700043000L, DEX));
        assertFalse(FrontVideoPolicy.supported("SM-S938B", 37, DISPLAY, null, 1700043001L, DEX));
        assertFalse(FrontVideoPolicy.supported("SM-S938B", 37, DISPLAY, null, 1700043000L, ""));
    }

    @Test public void recognizesExactFirmwareFromIncremental() {
        assertTrue(FrontVideoPolicy.supported("SM-S938B", 37, null, "S938BXXUCDZIF", 1700043000L, DEX));
    }

    @Test public void requiresExplicitUnambiguousSdr() {
        assertTrue(FrontVideoPolicy.isSdr("shootingmode=3;recording_dr_mode=sdr;sw-vdis=true;"));
        assertFalse(FrontVideoPolicy.isSdr("shootingmode=3;"));
        assertFalse(FrontVideoPolicy.isSdr("recording_dr_mode=hlg;"));
        assertFalse(FrontVideoPolicy.isSdr("recording_dr_mode=log10;"));
        assertFalse(FrontVideoPolicy.isSdr("recording_dr_mode=sdr;recording_dr_mode=hlg;"));
    }

    @Test public void acceptsAuditedFrameRateRanges() {
        assertTrue(FrontVideoPolicy.eligible("1", true, true, 3, 0, 3, 0, 15, 30));
        assertTrue(FrontVideoPolicy.eligible("1", true, true, 3, 0, 3, 0, 15, 60));
        assertFalse(FrontVideoPolicy.eligible("1", true, true, 3, 0, 3, 0, 60, 60));
    }

    @Test public void rejectsRearHdrAndOtherCaptureModes() {
        assertFalse(FrontVideoPolicy.eligible("20", true, true, 3, 0, 3, 0, 15, 60));
        assertFalse(FrontVideoPolicy.eligible("1", false, true, 3, 0, 3, 0, 15, 60));
        assertFalse(FrontVideoPolicy.eligible("1", true, false, 3, 0, 3, 0, 15, 60));
        assertFalse(FrontVideoPolicy.eligible("1", true, true, 1, 0, 3, 0, 15, 60));
        assertFalse(FrontVideoPolicy.eligible("1", true, true, 3, 0, 1, 0, 15, 60));
        assertFalse(FrontVideoPolicy.eligible("1", true, true, 3, 4, 3, 0, 15, 60));
    }

    @Test public void requiresKnownStockLightCondition() {
        assertFalse(FrontVideoPolicy.eligible("1", true, true, 3, 0, 3, null, 15, 60));
        assertFalse(FrontVideoPolicy.eligible("1", true, true, 3, 0, 3, 1, 15, 60));
    }
}
