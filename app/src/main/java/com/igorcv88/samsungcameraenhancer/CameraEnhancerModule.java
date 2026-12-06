package com.igorcv88.samsungcameraenhancer;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public final class CameraEnhancerModule implements IXposedHookLoadPackage {
    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam loaded) throws Throwable {
        if (SnapProfile.PACKAGE.equals(loaded.packageName)) {
            new SnapExperiment().handleLoadPackage(loaded);
        } else {
            new CameraAuditModule().handleLoadPackage(loaded);
        }
    }
}
