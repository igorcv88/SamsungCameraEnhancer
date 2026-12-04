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
        assertEquals(FrontVideoPolicy.Profile.ISP_RECORD_USE_CASE, FrontVideoPolicy.Profile.fromSetting(null));
        assertEquals(STOCK, FrontVideoPolicy.Profile.fromSetting("stock"));
        assertEquals(FrontVideoPolicy.Profile.ISP_RECORD_USE_CASE, FrontVideoPolicy.Profile.fromSetting("client_repeat_fixed_photo"));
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

    @Test public void cadenceArmsKeepTheNativeShootingModeAndVaryOneControlAtATime() {
        var fixed = FrontVideoPolicy.Profile.CLIENT_FIXED;
        var late = FrontVideoPolicy.Profile.CLIENT_REPEAT;
        var sync = FrontVideoPolicy.Profile.CLIENT_SYNC;
        assertEquals(FrontVideoPolicy.Cadence.FIXED_AE, fixed.cadence);
        assertEquals(FrontVideoPolicy.Cadence.FIXED_AE_AND_VENDOR, sync.cadence);
        assertEquals(FrontVideoPolicy.Cadence.NATIVE, late.cadence);
        for (var profile : new FrontVideoPolicy.Profile[]{fixed, late, sync}) {
            assertTrue(profile.requiresNative60());
            assertEquals(3, profile.mode);
            assertEquals(4, profile.clientFor(false));
            assertEquals(PARAMS, FrontVideoPolicy.cameraParametersFor(profile, PARAMS));
        }
        assertEquals(4, fixed.clientFor(true));
        assertEquals(4, sync.clientFor(true));
        assertEquals(0, late.clientFor(true));
        assertFalse(CLIENT.requiresNative60());
        assertFalse(MODE.requiresNative60());
    }

    @Test public void initialSessionCadenceAcceptsR4SignatureButRepeatingDoesNot() {
        assertTrue(FrontVideoPolicy.supportsStockAeCadence(true, 15, 30));
        assertFalse(FrontVideoPolicy.supportsStockAeCadence(false, 15, 30));
        for (boolean session : new boolean[]{true, false}) {
            assertTrue(FrontVideoPolicy.supportsStockAeCadence(session, 15, 60));
            assertTrue(FrontVideoPolicy.supportsStockAeCadence(session, 60, 60));
            assertFalse(FrontVideoPolicy.supportsStockAeCadence(session, 30, 30));
            assertFalse(FrontVideoPolicy.supportsStockAeCadence(session, 7, 30));
            assertFalse(FrontVideoPolicy.supportsStockAeCadence(session, 30, 60));
            assertFalse(FrontVideoPolicy.supportsStockAeCadence(session, null, 60));
            assertFalse(FrontVideoPolicy.supportsStockAeCadence(session, 15, null));
        }
    }

    @Test public void lateFixedArmsNeverChangeInitialSession() {
        var lateFixed = FrontVideoPolicy.Profile.CLIENT_REPEAT_FIXED;
        var lateSync = FrontVideoPolicy.Profile.CLIENT_REPEAT_SYNC;
        assertEquals(lateFixed, FrontVideoPolicy.Profile.fromSetting("client_repeat_fixed"));
        assertEquals(lateSync, FrontVideoPolicy.Profile.fromSetting("client_repeat_sync"));
        for (var profile : new FrontVideoPolicy.Profile[]{lateFixed, lateSync}) {
            assertEquals(0, profile.clientFor(true));
            assertEquals(4, profile.clientFor(false));
            assertFalse(profile.changesCadence(true));
            assertFalse(profile.changesVendorMinimum(true));
            assertTrue(profile.changesCadence(false));
            assertTrue(profile.requiresNative60());
            assertEquals(3, profile.mode);
            assertEquals(PARAMS, FrontVideoPolicy.cameraParametersFor(profile, PARAMS));
        }
        assertFalse(lateFixed.changesVendorMinimum(false));
        assertTrue(lateSync.changesVendorMinimum(false));
        assertTrue(FrontVideoPolicy.Profile.CLIENT_FIXED.changesCadence(true));
        assertTrue(FrontVideoPolicy.Profile.CLIENT_SYNC.changesVendorMinimum(true));
        assertFalse(FrontVideoPolicy.Profile.CLIENT_REPEAT.changesCadence(false));
    }

    @Test public void requiresTheStockHighFrequencyConfiguration() {
        assertTrue(FrontVideoPolicy.isConfiguredForNative60(PARAMS));
        assertFalse(FrontVideoPolicy.isConfiguredForNative60(PARAMS.replace("60", "30")));
        assertFalse(FrontVideoPolicy.isConfiguredForNative60(PARAMS + "recording-fps=60;"));
        assertFalse(FrontVideoPolicy.isConfiguredForNative60("other-recording-fps=60;"));
        assertFalse(FrontVideoPolicy.isConfiguredForNative60(null));
        assertTrue(FrontVideoPolicy.supportsStockVendorCadence(15, 60));
        assertTrue(FrontVideoPolicy.supportsStockVendorCadence(60, 60));
        assertFalse(FrontVideoPolicy.supportsStockVendorCadence(15, 30));
        assertFalse(FrontVideoPolicy.supportsStockVendorCadence(null, 60));
        assertFalse(FrontVideoPolicy.supportsStockVendorCadence(15, null));
    }

    @Test public void photoScopePreservesStillAndExcludesVideoAndPro() {
        String photo = "shootingmode=2;recording-fps=0;recording_dr_mode=sdr;";
        assertTrue(FrontVideoPolicy.isNormalPhotoParameters(photo));
        assertFalse(FrontVideoPolicy.isNormalPhotoParameters(photo.replace("mode=2", "mode=5")));
        assertFalse(FrontVideoPolicy.isNormalPhotoParameters(photo.replace("mode=2", "mode=3")));
        assertFalse(FrontVideoPolicy.isNormalPhotoParameters(photo.replace("fps=0", "fps=60")));
        assertFalse(FrontVideoPolicy.isNormalPhotoParameters(photo + "shootingmode=2;"));
        assertFalse(FrontVideoPolicy.isNormalPhotoParameters(photo.replace("sdr", "hlg")));
        assertTrue(FrontVideoPolicy.isNormalPhotoRequest(1, 0, 2, 0));
        assertTrue(FrontVideoPolicy.isNormalPhotoRequest(2, 0, 2, null));
        assertFalse(FrontVideoPolicy.isNormalPhotoRequest(5, 4, 2, 0));
        assertTrue(FrontVideoPolicy.isNormalPhotoRequest(5, 0, 2, 0));
        assertFalse(FrontVideoPolicy.isNormalPhotoRequest(3, 0, 2, 0));
        assertFalse(FrontVideoPolicy.isNormalPhotoRequest(2, 0, 5, 0));
        assertFalse(FrontVideoPolicy.isNormalPhotoRequest(2, 0, 2, 60));
        var p = FrontVideoPolicy.Profile.ISP_RECORD_USE_CASE;
        assertEquals(0, p.clientFor(true));
        assertEquals(4, p.clientFor(false));
        assertEquals(FrontVideoPolicy.Cadence.FIXED_AE, p.cadence);
    }

    @Test public void mode2OnlyAdmitsExactFrontNormalMakersAndPrimaryPhotoPair() {
        String prefix = "com.samsung.android.camera.core2.maker.";
        assertTrue(FrontVideoPolicy.normalFrontMaker("1", prefix + "SelfiePhotoMaker", true));
        assertTrue(FrontVideoPolicy.normalFrontMaker("1", prefix + "VideoMaker", false));
        for (String camera : new String[]{"0", "20", "2", "4", null}) {
            assertFalse(FrontVideoPolicy.normalFrontMaker(camera, prefix + "SelfiePhotoMaker", true));
            assertFalse(FrontVideoPolicy.normalFrontMaker(camera, prefix + "VideoMaker", false));
        }
        for (String maker : new String[]{"RearPhotoMaker", "BeautyPhotoMaker", "ProPhotoMaker", "ProVideoMaker", "PortraitPhotoMaker", "VideoMaker"}) {
            assertFalse(FrontVideoPolicy.normalFrontMaker("1", prefix + maker, true));
        }
        assertFalse(FrontVideoPolicy.normalFrontMaker("1", prefix + "ProVideoMaker", false));
        assertTrue(FrontVideoPolicy.photoOutputCandidate(0x20000, 33, 4000, 2252, 1));
        assertTrue(FrontVideoPolicy.photoOutputCandidate(0x20000, 35, 4000, 3000, 1));
        assertFalse(FrontVideoPolicy.photoOutputCandidate(0x20000, 37, 4000, 3000, 1));
        assertFalse(FrontVideoPolicy.photoOutputCandidate(0x2020000, 33, 3392, 1908, 1));
        assertFalse(FrontVideoPolicy.photoOutputCandidate(0x40000, 35, 512, 288, 1));
        assertFalse(FrontVideoPolicy.photoOutputCandidate(0x20000, 33, 4000, 2252, 2));
        assertTrue(FrontVideoPolicy.supportsStillCaptureUseCase(new long[]{0, 2, 3}));
        assertFalse(FrontVideoPolicy.supportsStillCaptureUseCase(new long[]{0, 3}));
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
