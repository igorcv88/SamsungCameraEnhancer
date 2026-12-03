package com.igorcv88.samsungcameraenhancer;

/** Only the module and the verified Samsung camera identity may read the profile. */
final class ProfileBridgePolicy {
    static boolean allowed(int callingUid, int ownUid, int cameraUid, String callingPackage) {
        if (callingUid < 10000) return false; // no root, shell, system or unresolved UID
        if (callingUid == ownUid) return FrontVideoPolicy.MODULE.equals(callingPackage);
        return cameraUid >= 10000 && callingUid == cameraUid
                && FrontVideoPolicy.PACKAGE.equals(callingPackage);
    }

    private ProfileBridgePolicy() {}
}
