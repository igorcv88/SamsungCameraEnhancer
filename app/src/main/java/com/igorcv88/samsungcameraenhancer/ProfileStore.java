package com.igorcv88.samsungcameraenhancer;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

/** The module owns the preference; the Samsung camera receives only its selected enum value. */
final class ProfileStore {
    static final String AUTHORITY = FrontVideoPolicy.MODULE + ".profile";
    static final String READ = "read_profile_v1";
    static final String VALUE = "profile";
    static final String SCHEMA = "schema";

    static SharedPreferences local(Context context) {
        return context.getSharedPreferences(FrontVideoPolicy.PREFS, Context.MODE_PRIVATE);
    }

    /** Null means transport failure, not a successful stock selection. */
    static FrontVideoPolicy.Profile readFromCamera(Context context) {
        try {
            Bundle result = context.getContentResolver().call(
                    Uri.parse("content://" + AUTHORITY), READ, null, null);
            if (result == null || result.getInt(SCHEMA, -1) != 1) return null;
            return FrontVideoPolicy.Profile.fromSetting(result.getString(VALUE));
        } catch (RuntimeException | LinkageError e) {
            Log.w("SCEAudit", "profile_bridge_call_failed error=" + e.getClass().getSimpleName());
            return null;
        }
    }

    private ProfileStore() {}
}
