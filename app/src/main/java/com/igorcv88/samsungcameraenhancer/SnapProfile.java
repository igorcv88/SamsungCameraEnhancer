package com.igorcv88.samsungcameraenhancer;

import android.app.Activity;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

public final class SnapProfile {
    static final String PACKAGE = "com.snapchat.android";
    static final String AUTHORITY = BuildConfig.APPLICATION_ID + ".profile";
    private static final String READ = "read_snap_profile_v1";
    private static final String PROFILE = "profile";

    enum Mode {
        STOCK("Snapchat original"), VDIS_30("30 FPS + VDIS Samsung"), FPS_60("60 FPS + VDIS desligado"),
        VIDEO_RECORD("Roteamento VIDEO_RECORD");

        final String label;
        Mode(String label) { this.label = label; }

        static Mode parse(String value) {
            for (Mode mode : values()) if (mode.name().equals(value)) return mode;
            return STOCK;
        }
    }

    static Mode read(Context context) {
        Bundle bundle = context.getContentResolver().call(Uri.parse("content://" + AUTHORITY), READ, null, null);
        return bundle == null ? Mode.STOCK : Mode.parse(bundle.getString(PROFILE));
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("snap_capture", Context.MODE_PRIVATE);
    }

    public static final class Picker extends Activity {
        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            LinearLayout content = new LinearLayout(this);
            content.setOrientation(LinearLayout.VERTICAL);
            int pad = (int) (24 * getResources().getDisplayMetrics().density);
            content.setPadding(pad, pad, pad, pad);
            TextView title = new TextView(this);
            title.setText("Snapchat VDIS e cadência · " + BuildConfig.VERSION_NAME);
            title.setTextSize(20);
            content.addView(title);
            RadioGroup choices = new RadioGroup(this);
            Mode stored = Mode.parse(prefs(this).getString(PROFILE, null));
            for (Mode mode : Mode.values()) {
                RadioButton choice = new RadioButton(this);
                choice.setId(View.generateViewId());
                choice.setText(mode.label);
                choice.setOnClickListener(view -> {
                    if (prefs(this).edit().putString(PROFILE, mode.name()).commit()) {
                        Toast.makeText(this, "Force a parada do Snapchat e abra novamente.", Toast.LENGTH_LONG).show();
                    } else {
                        recreate();
                    }
                });
                choices.addView(choice);
                if (mode == stored) choices.check(choice.getId());
            }
            content.addView(choices);
            setContentView(content);
        }
    }

    public static final class Provider extends ContentProvider {
        @Override public boolean onCreate() { return true; }

        @Override public Bundle call(String method, String arg, Bundle extras) {
            Context context = getContext();
            if (context == null || !READ.equals(method) || arg != null || extras != null) return null;
            try {
                String caller = getCallingPackage();
                int uid = Binder.getCallingUid();
                int snapchat = context.getPackageManager().getPackageUid(PACKAGE, 0);
                if (!ProfileBridgePolicy.allowed(uid, Process.myUid(), snapchat, caller, BuildConfig.APPLICATION_ID, PACKAGE)) return null;
                long identity = Binder.clearCallingIdentity();
                try {
                    Bundle result = new Bundle();
                    result.putString(PROFILE, Mode.parse(prefs(context).getString(PROFILE, null)).name());
                    return result;
                } finally {
                    Binder.restoreCallingIdentity(identity);
                }
            } catch (Exception e) {
                return null;
            }
        }

        @Override public Cursor query(Uri uri, String[] projection, String selection,
                                      String[] args, String order) { return null; }
        @Override public String getType(Uri uri) { return null; }
        @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
        @Override public int update(Uri uri, ContentValues values, String selection,
                                    String[] args) { throw new UnsupportedOperationException(); }
        @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    }

    private SnapProfile() {}
}
