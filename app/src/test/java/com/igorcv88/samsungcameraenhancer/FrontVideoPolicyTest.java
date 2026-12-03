package com.igorcv88.samsungcameraenhancer;

import org.junit.Test;

import static com.igorcv88.samsungcameraenhancer.FrontVideoPolicy.Profile.BOTH;
import static com.igorcv88.samsungcameraenhancer.FrontVideoPolicy.Profile.CLIENT;
import static com.igorcv88.samsungcameraenhancer.FrontVideoPolicy.Profile.MODE;
import static com.igorcv88.samsungcameraenhancer.FrontVideoPolicy.Profile.STOCK;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class FrontVideoPolicyTest {
    private static final String DISPLAY = "BP4A.260901.001.S938BXXUCDZIF";
    private static final String DEX = "49b82c37a7a17c6762cfb537b9a03be2143711313ea454edcef3f6c2e3530b8c";
    private static final String PARAMS = "first-entrance=false;shootingmode=3;recording-fps=60;sw-vdis=true;"
            + "recording_dr_mode=sdr;sw-super_vdis=false;stream_type=0;";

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

    @Test public void profilesAreIndependentAndLegacySettingIsNotReused() {
        assertEquals(STOCK, FrontVideoPolicy.Profile.fromSetting(null));
        assertEquals(STOCK, FrontVideoPolicy.Profile.fromSetting("light_condition"));
        assertEquals(CLIENT, FrontVideoPolicy.Profile.fromSetting("client"));
        assertEquals(MODE, FrontVideoPolicy.Profile.fromSetting("mode"));
        assertEquals(BOTH, FrontVideoPolicy.Profile.fromSetting("both"));
        assertEquals(4, CLIENT.client);
        assertEquals(3, CLIENT.mode);
        assertEquals(0, MODE.client);
        assertEquals(1, MODE.mode);
        assertEquals(CLIENT.client, BOTH.client);
        assertEquals(MODE.mode, BOTH.mode);
    }

    @Test public void modifiesOnlyExactShootingModeParameter() {
        assertEquals(PARAMS, FrontVideoPolicy.cameraParametersFor(CLIENT, PARAMS));
        String expected = PARAMS.replace("shootingmode=3;", "shootingmode=1;");
        assertEquals(expected, FrontVideoPolicy.cameraParametersFor(MODE, PARAMS));
        assertEquals(expected, FrontVideoPolicy.cameraParametersFor(BOTH, PARAMS));
        assertEquals("recording_dr_mode=sdr;shootingmode=1",
                FrontVideoPolicy.cameraParametersFor(MODE, "recording_dr_mode=sdr;shootingmode=3"));
    }

    @Test public void rejectsAmbiguousAndNonSdrVideoConfiguration() {
        assertNull(FrontVideoPolicy.cameraParametersFor(BOTH, null));
        assertNull(FrontVideoPolicy.cameraParametersFor(CLIENT, "shootingmode=2;recording_dr_mode=sdr;"));
        assertNull(FrontVideoPolicy.cameraParametersFor(CLIENT, "shootingmode=3;recording_dr_mode=hlg;"));
        assertNull(FrontVideoPolicy.cameraParametersFor(BOTH, "shootingmode=3;recording_dr_mode=log10;"));
        assertNull(FrontVideoPolicy.cameraParametersFor(MODE, "shootingmode=3;shootingmode=1;recording_dr_mode=sdr;"));
        assertNull(FrontVideoPolicy.cameraParametersFor(MODE, "shootingmode=3;recording_dr_mode=sdr;recording_dr_mode=hdr10;"));
        assertNull(FrontVideoPolicy.cameraParametersFor(CLIENT, "shootingmode=3;"));
    }

    @Test public void admitsBothStockVideoIntentsAndRequiresStockVendorValues() {
        assertTrue(FrontVideoPolicy.isStockVideoRequest(1, 0, 3));
        assertTrue(FrontVideoPolicy.isStockVideoRequest(3, 0, 3));
        assertFalse(FrontVideoPolicy.isStockVideoRequest(2, 0, 3));
        assertFalse(FrontVideoPolicy.isStockVideoRequest(1, null, 3));
        assertFalse(FrontVideoPolicy.isStockVideoRequest(1, 4, 3));
        assertFalse(FrontVideoPolicy.isStockVideoRequest(3, 0, 1));
    }
}
