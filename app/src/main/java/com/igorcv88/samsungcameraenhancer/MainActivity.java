package com.igorcv88.samsungcameraenhancer;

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
        title.setText("SamsungCameraEnhancer\n" + FrontVideoPolicy.VERSION);
        title.setTextSize(20);
        content.addView(title);

        CheckBox experiment = new CheckBox(this);
        experiment.setText("Processamento adaptativo de iluminação no vídeo frontal (experimental)");
        content.addView(experiment);
        TextView instructions = new TextView(this);
        instructions.setText("Exige LSPosed com preferências compartilhadas. Ative o módulo no escopo "
                + "da Câmera Samsung. Sempre force a parada da Câmera após mudar a opção. "
                + "No S25 Ultra DZIF, teste no modo Vídeo frontal SDR. "
                + "A opção começa desligada. Os logs de diagnóstico ficam no aparelho.");
        content.addView(instructions);

        try {
            @SuppressWarnings("deprecation")
            SharedPreferences prefs = getSharedPreferences(FrontVideoPolicy.PREFS, Context.MODE_WORLD_READABLE);
            experiment.setChecked(prefs.getBoolean(FrontVideoPolicy.ENABLED, false));
            experiment.setOnClickListener(view -> {
                if (prefs.edit().putBoolean(FrontVideoPolicy.ENABLED, experiment.isChecked()).commit()) {
                    Toast.makeText(this, "Force a parada da Câmera Samsung para aplicar.", Toast.LENGTH_SHORT).show();
                } else {
                    experiment.setChecked(prefs.getBoolean(FrontVideoPolicy.ENABLED, false));
                    Toast.makeText(this, "Não foi possível salvar a opção.", Toast.LENGTH_SHORT).show();
                }
            });
        } catch (SecurityException e) {
            experiment.setEnabled(false);
        }
        scroll.addView(content);
        setContentView(scroll);
    }
}
