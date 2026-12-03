package com.igorcv88.samsungcameraenhancer;

import org.junit.Test;
import static org.junit.Assert.*;

public final class ProfileBridgePolicyTest {
    @Test public void onlyExactCameraAndModuleIdentityCanRead() {
        int own = 10538, camera = 10133;
        assertTrue(ProfileBridgePolicy.allowed(own, own, camera, FrontVideoPolicy.MODULE));
        assertTrue(ProfileBridgePolicy.allowed(camera, own, camera, FrontVideoPolicy.PACKAGE));
        assertFalse(ProfileBridgePolicy.allowed(10392, own, camera, "com.whatsapp"));
        assertFalse(ProfileBridgePolicy.allowed(10459, own, camera, "com.snapchat.android"));
        assertFalse(ProfileBridgePolicy.allowed(99999, own, camera, FrontVideoPolicy.PACKAGE));
        assertFalse(ProfileBridgePolicy.allowed(camera, own, camera, "another.package"));
        assertFalse(ProfileBridgePolicy.allowed(camera, own, camera, null));
        assertFalse(ProfileBridgePolicy.allowed(0, own, camera, FrontVideoPolicy.PACKAGE));
        assertFalse(ProfileBridgePolicy.allowed(2000, own, camera, FrontVideoPolicy.PACKAGE));
        assertFalse(ProfileBridgePolicy.allowed(camera, own, -1, FrontVideoPolicy.PACKAGE));
    }
}
