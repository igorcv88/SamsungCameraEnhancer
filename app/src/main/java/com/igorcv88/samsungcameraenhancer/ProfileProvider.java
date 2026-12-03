package com.igorcv88.samsungcameraenhancer;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;

/** Exposes exactly one read-only setting, never the preference file or arbitrary keys. */
public final class ProfileProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        Context context = getContext();
        if (context == null || !ProfileStore.READ.equals(method) || arg != null || extras != null) return null;

        // ContentProvider verifies getCallingPackage against Binder identity.
        // Resolve the installed camera UID before clearing calling identity.
        int caller = Binder.getCallingUid();
        String pkg;
        int cameraUid = -1;
        try {
            pkg = getCallingPackage();
            cameraUid = context.getPackageManager().getPackageUid(FrontVideoPolicy.PACKAGE, 0);
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            Log.w("SCEAudit", "profile_bridge_identity_unavailable error=" + e.getClass().getSimpleName());
            return null;
        }
        if (!ProfileBridgePolicy.allowed(caller, Process.myUid(), cameraUid, pkg)) {
            Log.w("SCEAudit", "profile_bridge_caller_rejected");
            return null;
        }

        long identity = Binder.clearCallingIdentity();
        try {
            var profile = FrontVideoPolicy.Profile.fromSetting(
                    ProfileStore.local(context).getString(FrontVideoPolicy.PROFILE, null));
            Bundle result = new Bundle();
            result.putInt(ProfileStore.SCHEMA, 1);
            result.putString(ProfileStore.VALUE, profile.setting);
            Log.i("SCEAudit", "profile_bridge_served profile=" + profile.setting);
            return result;
        } catch (RuntimeException e) {
            Log.w("SCEAudit", "profile_bridge_read_failed error=" + e.getClass().getSimpleName());
            return null;
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] selectionArgs, String sortOrder) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection,
                                String[] selectionArgs) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection,
                                String[] selectionArgs) { throw new UnsupportedOperationException(); }
}
