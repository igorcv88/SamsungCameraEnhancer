package com.igorcv88.samsungcameraenhancer;

/** Only the module and the verified Samsung camera identity may read the profile. */
final class ProfileBridgePolicy {
    static boolean allowed(int callingUid, int ownUid, int cameraUid, String callingPackage) {
        return allowed(callingUid, ownUid, cameraUid, callingPackage,
                FrontVideoPolicy.MODULE, FrontVideoPolicy.PACKAGE);
    }

    static boolean allowed(int callingUid, int ownUid, int targetUid, String callingPackage,
                           String ownPackage, String targetPackage) {
        if (callingUid < 10000) return false; // no root, shell, system or unresolved UID
        if (callingUid == ownUid) return ownPackage.equals(callingPackage);
        return targetUid >= 10000 && callingUid == targetUid && targetPackage.equals(callingPackage);
    }

    private ProfileBridgePolicy() {}
}
