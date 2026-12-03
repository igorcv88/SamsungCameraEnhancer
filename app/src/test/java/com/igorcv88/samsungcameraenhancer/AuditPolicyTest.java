package com.igorcv88.samsungcameraenhancer;
import org.junit.Test;
import static org.junit.Assert.*;

public final class AuditPolicyTest {
    @Test public void scopeIsClosed() {
        assertTrue(AuditPolicy.allowedPackage("com.sec.android.app.camera"));
        assertTrue(AuditPolicy.allowedPackage("com.snapchat.android"));
        assertTrue(AuditPolicy.allowedPackage("com.whatsapp"));
        assertFalse(AuditPolicy.allowedPackage("com.whatsapp.w4b"));
        assertFalse(AuditPolicy.allowedPackage("android"));
        assertFalse(AuditPolicy.allowedPackage(null));
    }
    @Test public void metadataAllowlistExcludesPrivateFields() {
        assertTrue(AuditPolicy.allowedKey("android.colorCorrection.gains"));
        assertTrue(AuditPolicy.allowedKey("samsung.android.control.globalToneMap"));
        assertFalse(AuditPolicy.allowedKey("android.statistics.faces"));
        assertFalse(AuditPolicy.allowedKey("android.statistics.faceRectangles"));
        assertFalse(AuditPolicy.allowedKey("android.jpeg.gpsLocation"));
        assertFalse(AuditPolicy.allowedKey("samsung.android.private.metadata"));
        assertFalse(AuditPolicy.allowedKey(null));
    }
    @Test public void samplingBounded() {
        AuditPolicy.Sampler s = new AuditPolicy.Sampler(2000, 3);
        assertTrue(s.take(0));
        assertFalse(s.take(1999));
        assertTrue(s.take(2000));
        assertFalse(s.take(2000));
        assertTrue(s.take(4000));
        assertFalse(s.take(100000));
    }
}
