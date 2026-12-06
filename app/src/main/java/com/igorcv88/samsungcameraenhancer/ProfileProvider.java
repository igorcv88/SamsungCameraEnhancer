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

/** Exposes a read-only profile to each verified target. */
public final class ProfileProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        Context context = getContext();
        if (context == null || arg != null || extras != null) return null;
        boolean samsung = ProfileStore.READ.equals(method);
        if (!samsung && !SnapProfile.READ.equals(method)) return null;
        String target = samsung ? FrontVideoPolicy.PACKAGE : SnapProfile.PACKAGE;

        // ContentProvider verifies getCallingPackage against Binder identity.
        // Resolve the installed target UID before clearing calling identity.
        int caller = Binder.getCallingUid();
        String pkg;
        int targetUid = -1;
        try {
            pkg = getCallingPackage();
            targetUid = context.getPackageManager().getPackageUid(target, 0);
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            Log.w("SCEAudit", "profile_bridge_identity_unavailable error=" + e.getClass().getSimpleName());
            return null;
        }
        if (!ProfileBridgePolicy.allowed(caller, Process.myUid(), targetUid, pkg, FrontVideoPolicy.MODULE, target)) {
            Log.w("SCEAudit", "profile_bridge_caller_rejected");
            return null;
        }

        long identity = Binder.clearCallingIdentity();
        try {
            String profile = samsung
                    ? FrontVideoPolicy.Profile.fromSetting(ProfileStore.local(context)
                            .getString(FrontVideoPolicy.PROFILE, null)).setting
                    : SnapProfile.local(context).name();
            Bundle result = new Bundle();
            result.putInt(ProfileStore.SCHEMA, 1);
            result.putString(ProfileStore.VALUE, profile);
            Log.i("SCEAudit", "profile_bridge_served profile=" + profile + " target=" + target);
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
