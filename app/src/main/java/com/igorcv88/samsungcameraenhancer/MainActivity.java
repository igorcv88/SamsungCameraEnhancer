package com.igorcv88.samsungcameraenhancer;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

public final class MainActivity extends Activity {
    private static final int WHITE = 0xffedf3ff;
    private static final int MUTED = 0xffb4c3da;
    private static final int ACCENT = 0xffa8c8ff;
    private static final String LOG_COMMAND = "su -c 'logcat -v threadtime -T 1' | grep --line-buffered -Ei "
            + "'SCESnap|SCEAudit|CameraService|Camera3-(Device|OutputStream)|UniHAL|ChiX|CamX|VDIS|MediaCodec|CCodec|ACodec|MediaMuxer'"
            + " > /sdcard/Download/SCE_Camera_Enhancer.log";

    private enum Tab {
        HOME("Início"), APPS("Apps"), COMPATIBILITY("Compat."), ADVANCED("Avançado");

        final String label;
        Tab(String label) { this.label = label; }
    }

    private Tab tab = Tab.HOME;
    private ManagedCameraApp target;
    private ScrollView scroll;
    private LinearLayout content;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            tab = Tab.values()[state.getInt("tab")];
            int app = state.getInt("target", -1);
            if (app >= 0) target = ManagedCameraApp.values()[app];
        }
        getWindow().setDecorFitsSystemWindows(false);
        render(0);
        WindowInsetsController insets = getWindow().getInsetsController();
        if (insets != null) insets.setSystemBarsAppearance(0,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        if (Build.VERSION.SDK_INT >= 33)
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::navigateBack);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("tab", tab.ordinal());
        state.putInt("target", target == null ? -1 : target.ordinal());
    }

    @Override @SuppressWarnings("deprecation")
    public void onBackPressed() { navigateBack(); }

    private void navigateBack() {
        if (target != null) {
            target = null;
            render(0);
        } else if (tab != Tab.HOME) {
            select(Tab.HOME);
        } else {
            finish();
        }
    }

    private void select(Tab next) {
        tab = next;
        target = null;
        render(0);
    }

    private void open(ManagedCameraApp app) {
        tab = Tab.APPS;
        target = app;
        render(0);
    }

    private void render(int restoreScroll) {
        LinearLayout root = column();
        var backdrop = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff192c46, 0xff101c30, 0xff0d1322});
        root.setBackground(backdrop);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            var safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        content = column();
        content.setPadding(dp(22), dp(22), dp(22), dp(25));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(navigation(), new LinearLayout.LayoutParams(-1, dp(66)));
        setContentView(root);

        switch (tab) {
            case HOME -> overview();
            case APPS -> {
                if (target == null) apps();
                else profileScreen(target);
            }
            case COMPATIBILITY -> compatibility();
            case ADVANCED -> advanced();
        }
        if (restoreScroll > 0) scroll.post(() -> scroll.scrollTo(0, restoreScroll));
    }

    private View navigation() {
        LinearLayout dock = new LinearLayout(this);
        dock.setGravity(Gravity.CENTER_VERTICAL);
        dock.setPadding(dp(11), dp(5), dp(11), dp(5));
        dock.setBackgroundColor(0xe0192539);
        for (Tab item : Tab.values()) {
            boolean selected = item == tab;
            TextView button = text(item.label, 13, selected ? WHITE : MUTED, selected);
            button.setGravity(Gravity.CENTER);
            button.setPadding(dp(4), 0, dp(4), 0);
            button.setSelected(selected);
            button.setBackground(surface(18, selected ? 0x414673a6 : 0x00132239,
                    selected ? 0x5580a7dd : 0));
            tap(button, () -> select(item), 18);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -1, 1);
            size.setMargins(dp(3), 0, dp(3), 0);
            dock.addView(button, size);
        }
        return dock;
    }

    private void overview() {
        header("Camera Enhancer", "Perfis de câmera por aplicativo");
        LinearLayout status = panel();
        boolean targetModel = "SM-S938B".equals(Build.MODEL);
        add(status, text(targetModel ? "Galaxy S25 Ultra" : Build.MODEL, 20, WHITE, true), 0);
        add(status, text("Android " + Build.VERSION.RELEASE + "  ·  " + Build.VERSION.INCREMENTAL, 14, MUTED, false), 5);
        boolean auditedFirmware = targetModel && Build.VERSION.SDK_INT == 37
                && (Build.VERSION.INCREMENTAL.endsWith("S938BXXUCDZIF") || Build.DISPLAY.endsWith("S938BXXUCDZIF"));
        String state = auditedFirmware ? "Firmware auditado. Consulte a versão de cada app na aba Compat."
                : "Perfis experimentais preparados para o S25 Ultra com firmware S938BXXUCDZIF.";
        add(status, text(state, 14, MUTED, false), 13);
        add(content, status, 24);
        section("Aplicativos gerenciados");
        for (ManagedCameraApp app : ManagedCameraApp.values()) add(content, appRow(app), 10);
    }

    private void apps() {
        header("Aplicativos", "Escolha um aplicativo para ver seus perfis.");
        for (ManagedCameraApp app : ManagedCameraApp.values()) add(content, appRow(app), 13);
    }

    private View appRow(ManagedCameraApp app) {
        LinearLayout panel = panel();
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        PackageInfo installed = app.installed(this);
        View icon;
        if (installed != null && installed.applicationInfo != null) {
            ImageView image = new ImageView(this);
            image.setImageDrawable(installed.applicationInfo.loadIcon(getPackageManager()));
            image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            image.setPadding(dp(4), dp(4), dp(4), dp(4));
            icon = image;
        } else {
            TextView initials = text(app.monogram, 20, app.accent, true);
            initials.setGravity(Gravity.CENTER);
            initials.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            initials.setBackground(surface(14, 0x303d608e, 0x557aa4d4));
            icon = initials;
        }
        line.addView(icon, new LinearLayout.LayoutParams(dp(45), dp(45)));
        LinearLayout labels = column();
        labels.addView(text(app.title, 18, WHITE, true));
        add(labels, text(selectedLabel(app), 13, MUTED, false), 4);
        LinearLayout.LayoutParams sized = new LinearLayout.LayoutParams(0, -2, 1);
        sized.setMargins(dp(13), 0, dp(6), 0);
        line.addView(labels, sized);
        line.addView(text("›", 26, app.accent, false));
        panel.addView(line);
        tap(panel, () -> open(app), 22);
        return panel;
    }

    private String selectedLabel(ManagedCameraApp app) {
        try {
            String key = app.selectedKey(this);
            for (ManagedCameraApp.Profile profile : app.profiles(this))
                if (profile.key().equals(key)) return profile.label();
        } catch (RuntimeException e) {
            Log.w("SCEAudit", "ui_profile_read_failed target=" + app.packageName, e);
        }
        return getString(R.string.front_video_preferences_unavailable);
    }

    private void profileScreen(ManagedCameraApp app) {
        TextView back = text("‹  Aplicativos", 14, ACCENT, true);
        back.setMinHeight(dp(48));
        back.setGravity(Gravity.CENTER_VERTICAL);
        tap(back, () -> select(Tab.APPS), 12);
        content.addView(back);
        header(app.title, app.scope);
        add(content, text("Após trocar de perfil, force a parada do app alvo e abra a câmera novamente.",
                14, MUTED, false), 16);
        String key;
        try {
            key = app.selectedKey(this);
        } catch (RuntimeException e) {
            add(content, text(getString(R.string.front_video_preferences_unavailable), 14, WHITE, false), 20);
            return;
        }
        List<ManagedCameraApp.Profile> profiles = app.profiles(this);
        for (boolean experimental : new boolean[]{false, true}) {
            section(experimental ? "Experimentais" : "Perfis disponíveis");
            for (ManagedCameraApp.Profile profile : profiles) {
                if (profile.experimental() == experimental) add(content, profileRow(app, profile, key), 8);
            }
        }
    }

    private View profileRow(ManagedCameraApp app, ManagedCameraApp.Profile profile, String key) {
        boolean selected = profile.key().equals(key);
        LinearLayout row = panel();
        if (selected) row.setBackground(surface(22, 0x484873aa, 0xb080b5ff));
        RadioButton button = new RadioButton(this);
        button.setText(profile.label());
        button.setTextSize(16);
        button.setTextColor(WHITE);
        button.setMinHeight(dp(48));
        button.setButtonTintList(ColorStateList.valueOf(selected ? app.accent : MUTED));
        button.setChecked(selected);
        button.setOnClickListener(view -> save(app, profile));
        row.addView(button);
        add(row, text(profile.description(), 13, MUTED, false), 1);
        return row;
    }

    private void save(ManagedCameraApp app, ManagedCameraApp.Profile profile) {
        try {
            if (app.save(this, profile)) {
                Log.i("SCEAudit", "UI profile_saved=" + profile.key() + " target=" + app.packageName);
                Toast.makeText(this, "Perfil salvo. Reinicie " + app.title + " para aplicar.", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, R.string.front_video_save_failed, Toast.LENGTH_SHORT).show();
            }
        } catch (RuntimeException e) {
            Log.w("SCEAudit", "ui_profile_write_failed target=" + app.packageName, e);
            Toast.makeText(this, R.string.front_video_save_failed, Toast.LENGTH_SHORT).show();
        }
        render(scroll.getScrollY());
    }

    private void compatibility() {
        header("Compatibilidade", "Instalação, versão e escopo do LSPosed");
        add(content, text("Marque no LSPosed os aplicativos que deseja gerenciar. A aplicação do perfil é confirmada pelo log após abrir a câmera.",
                15, MUTED, false), 19);
        for (ManagedCameraApp app : ManagedCameraApp.values()) {
            PackageInfo installed = app.installed(this);
            LinearLayout panel = panel();
            panel.addView(text(app.title, 18, WHITE, true));
            add(panel, text(installed == null ? "App não instalado" : "Instalado  ·  " + installed.versionName,
                    14, app.accent, false), 6);
            add(panel, text(app.packageName, 12, MUTED, false), 4);
            if (installed != null) {
                String compatibility = installed.getLongVersionCode() == app.auditedVersion
                        ? "Versão auditada. O módulo verifica o APK antes de aplicar alterações."
                        : "Versão fora da lista auditada para os perfis experimentais.";
                add(panel, text(compatibility, 13, MUTED, false), 9);
                TextView settings = text("Abrir informações do app", 14, ACCENT, true);
                settings.setMinHeight(dp(48));
                settings.setGravity(Gravity.CENTER_VERTICAL);
                tap(settings, () -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + app.packageName))), 12);
                add(panel, settings, 8);
            }
            add(content, panel, 12);
        }
    }

    private void advanced() {
        header("Avançado", "Instrumentação e comparação dos perfis");
        LinearLayout panel = panel();
        panel.addView(text("Coleta de câmera", 19, WHITE, true));
        add(panel, text("O comando grava eventos do módulo, CameraService, UniHAL, VDIS e encoder em Downloads.",
                14, MUTED, false), 8);
        TextView copy = text("Copiar comando Termux", 14, ACCENT, true);
        copy.setMinHeight(dp(48));
        copy.setGravity(Gravity.CENTER_VERTICAL);
        tap(copy, () -> {
            ClipboardManager clipboard = getSystemService(ClipboardManager.class);
            clipboard.setPrimaryClip(ClipData.newPlainText("Camera Enhancer", LOG_COMMAND));
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, "Comando copiado.", Toast.LENGTH_SHORT).show();
        }, 12);
        add(panel, copy, 8);
        add(content, panel, 22);
        add(content, text(getString(R.string.camera_enhancer_name) + "  ·  " + BuildConfig.VERSION_NAME,
                12, MUTED, false), 22);
    }

    private void header(String title, String subtitle) {
        TextView heading = text(title, 34, WHITE, true);
        heading.setAccessibilityHeading(true);
        content.addView(heading);
        add(content, text(subtitle, 15, MUTED, false), 5);
    }

    private void section(String label) {
        TextView title = text(label, 16, WHITE, true);
        title.setAccessibilityHeading(true);
        add(content, title, 23);
    }

    private LinearLayout panel() {
        LinearLayout panel = column();
        panel.setPadding(dp(16), dp(12), dp(16), dp(12));
        panel.setBackground(surface(22, 0x3339577c, 0x557998bc));
        return panel;
    }

    private GradientDrawable surface(int radius, int fill, int border) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        if (border != 0) shape.setStroke(dp(1), border);
        return shape;
    }

    private void tap(View view, Runnable action, int radius) {
        Drawable mask = surface(radius, 0xffffffff, 0);
        view.setForeground(new RippleDrawable(ColorStateList.valueOf(0x3589b8ff), null, mask));
        view.setOnClickListener(clicked -> action.run());
        view.setFocusable(true);
    }

    private TextView text(String value, float size, int color, boolean emphasized) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(Typeface.create(emphasized ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return view;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private void add(LinearLayout container, View child, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(top);
        container.addView(child, params);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
