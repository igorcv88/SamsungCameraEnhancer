package com.igorcv88.samsungcameraenhancer;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.EnumMap;
import java.util.Map;

public final class MainActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (24 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding, padding, padding);
        TextView title = new TextView(this);
        title.setText(getString(R.string.front_video_title, BuildConfig.VERSION_NAME));
        title.setTextSize(20);
        content.addView(title);

        RadioGroup profiles = new RadioGroup(this);
        Map<FrontVideoPolicy.Profile, RadioButton> buttons = new EnumMap<>(FrontVideoPolicy.Profile.class);
        for (var profile : FrontVideoPolicy.Profile.values()) {
            RadioButton button = new RadioButton(this);
            button.setId(View.generateViewId());
            button.setText(switch (profile) {
                case STOCK -> R.string.profile_stock;
                case CLIENT_FIXED -> R.string.profile_client_fixed;
                case CLIENT_REPEAT -> R.string.profile_client_repeat;
                case CLIENT_SYNC -> R.string.profile_client_sync;
                case CLIENT_REPEAT_FIXED -> R.string.profile_client_repeat_fixed;
                case CLIENT_REPEAT_FIXED_PHOTO -> R.string.profile_client_repeat_fixed_photo;
                case CLIENT_REPEAT_SYNC -> R.string.profile_client_repeat_sync;
                case COLOR_LIGHT -> R.string.profile_color_light;
                case COLOR_EXPOSURE -> R.string.profile_color_exposure;
                case COLOR_HQ -> R.string.profile_color_hq;
                case ISP_PREVIEW_INTENT -> R.string.profile_isp_preview_intent;
                case ISP_LATE_MODE -> R.string.profile_isp_late_mode;
                case ISP_RECORD_USE_CASE -> R.string.profile_isp_record_use_case;
                case CLIENT -> R.string.profile_client;
                case MODE -> R.string.profile_mode;
                case BOTH -> R.string.profile_both;
            });
            profiles.addView(button);
            buttons.put(profile, button);
        }
        content.addView(profiles);
        TextView instructions = new TextView(this);
        instructions.setText(R.string.front_video_instructions);
        content.addView(instructions);

        try {
            SharedPreferences prefs = ProfileStore.local(this);
            profiles.check(buttons.get(savedProfile(prefs)).getId());
            buttons.forEach((profile, button) -> button.setOnClickListener(view -> {
                if (prefs.edit().putString(FrontVideoPolicy.PROFILE, profile.setting).commit()) {
                    Log.i("SCEAudit", "UI profile_saved=" + profile.setting);
                    Toast.makeText(this, R.string.front_video_restart, Toast.LENGTH_SHORT).show();
                } else {
                    profiles.check(buttons.get(savedProfile(prefs)).getId());
                    Toast.makeText(this, R.string.front_video_save_failed, Toast.LENGTH_SHORT).show();
                }
            }));
        } catch (RuntimeException e) {
            Log.w("SCEAudit", "UI local_preferences_unavailable error=" + e.getClass().getSimpleName());
            buttons.values().forEach(button -> button.setEnabled(false));
            instructions.setText(R.string.front_video_preferences_unavailable);
        }
        scroll.addView(content);
        setContentView(scroll);
    }

    private FrontVideoPolicy.Profile savedProfile(SharedPreferences prefs) {
        return FrontVideoPolicy.Profile.fromSetting(prefs.getString(FrontVideoPolicy.PROFILE, null));
    }

}
