package com.igorcv88.samsungcameraenhancer;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;
import android.widget.ScrollView;

public final class MainActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        TextView text = new TextView(this);
        int padding = (int) (24 * getResources().getDisplayMetrics().density);
        text.setPadding(padding, padding, padding, padding);
        text.setTextSize(16);
        text.setText("SamsungCameraEnhancer\n0.1.0-audit\n\n"
                + "Read-only diagnostic build. No image, video, camera setting or capture result is modified.\n\n"
                + "1. Enable the module in LSPosed.\n"
                + "2. Select Samsung Camera, Snapchat and WhatsApp only.\n"
                + "3. Force-stop and reopen each app before recording.\n"
                + "4. Use scripts/collect-camera-audit.sh from the repository in Termux.\n\n"
                + "Metadata goes to the local Android log (SCEAudit). No media, face coordinates, account information, paths or network transmission.\n\n"
                + "Disable the module after testing and restart the three apps. This screen does not report LSPosed activation.");
        scroll.addView(text);
        setContentView(scroll);
    }
}
