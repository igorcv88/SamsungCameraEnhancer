package com.igorcv88.samsungcameraenhancer;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public final class MainActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (24 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding, padding, padding);
        TextView title = new TextView(this);
        title.setText(getString(R.string.front_video_title, FrontVideoPolicy.VERSION));
        title.setTextSize(20);
        content.addView(title);

        CheckBox experiment = new CheckBox(this);
        experiment.setText(R.string.front_video_option);
        content.addView(experiment);
        TextView instructions = new TextView(this);
        instructions.setText(R.string.front_video_instructions);
        content.addView(instructions);

        try {
            SharedPreferences prefs = experimentPreferences();
            experiment.setChecked(prefs.getBoolean(FrontVideoPolicy.ENABLED, false));
            experiment.setOnClickListener(view -> {
                if (prefs.edit().putBoolean(FrontVideoPolicy.ENABLED, experiment.isChecked()).commit()) {
                    Toast.makeText(this, R.string.front_video_restart, Toast.LENGTH_SHORT).show();
                } else {
                    experiment.setChecked(prefs.getBoolean(FrontVideoPolicy.ENABLED, false));
                    Toast.makeText(this, R.string.front_video_save_failed, Toast.LENGTH_SHORT).show();
                }
            });
        } catch (SecurityException e) {
            experiment.setEnabled(false);
            instructions.setText(R.string.front_video_preferences_unavailable);
        }
        scroll.addView(content);
        setContentView(scroll);
    }

    // LSPosed shares this file with the scoped camera process. It contains a single boolean.
    @SuppressWarnings("deprecation")
    @SuppressLint("WorldReadableFiles")
    private SharedPreferences experimentPreferences() {
        return getSharedPreferences(FrontVideoPolicy.PREFS, Context.MODE_WORLD_READABLE);
    }
}
