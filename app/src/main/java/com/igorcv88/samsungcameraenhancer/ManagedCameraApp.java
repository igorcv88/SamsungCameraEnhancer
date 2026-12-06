package com.igorcv88.samsungcameraenhancer;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import java.util.ArrayList;
import java.util.List;

enum ManagedCameraApp {
    SAMSUNG(FrontVideoPolicy.PACKAGE, "Câmera Samsung", "Foto frontal e vídeo SDR", "C", 0xffa8c8ff, 1700043000L),
    SNAPCHAT(SnapProfile.PACKAGE, "Snapchat", "Vídeo frontal experimental", "S", 0xffffd879, 323222L);

    record Profile(String key, String label, String description, boolean experimental) {}

    final String packageName;
    final String title;
    final String scope;
    final String monogram;
    final int accent;
    final long auditedVersion;

    ManagedCameraApp(String packageName, String title, String scope, String monogram, int accent, long auditedVersion) {
        this.packageName = packageName;
        this.title = title;
        this.scope = scope;
        this.monogram = monogram;
        this.accent = accent;
        this.auditedVersion = auditedVersion;
    }

    PackageInfo installed(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(packageName, 0);
        } catch (PackageManager.NameNotFoundException ignored) {
            return null;
        }
    }

    List<Profile> profiles(Context context) {
        List<Profile> profiles = new ArrayList<>();
        if (this == SNAPCHAT) {
            for (SnapProfile.Mode mode : SnapProfile.Mode.values())
                profiles.add(new Profile(mode.name(), mode.label, mode.description, mode != SnapProfile.Mode.STOCK));
            return profiles;
        }
        for (FrontVideoPolicy.Profile profile : FrontVideoPolicy.Profile.values()) {
            String description = switch (profile) {
                case STOCK -> "Usa a captura original da Samsung.";
                case ISP_RECORD_USE_CASE -> "R16 aprovado para foto frontal comum e vídeo frontal UHD60 SDR.";
                case CLIENT_REPEAT_FIXED -> "Referência Tardio 1 para vídeo frontal UHD60 SDR.";
                default -> "Experimento de vídeo frontal SDR para o firmware DZIF.";
            };
            boolean experimental = profile != FrontVideoPolicy.Profile.STOCK
                    && profile != FrontVideoPolicy.Profile.ISP_RECORD_USE_CASE
                    && profile != FrontVideoPolicy.Profile.CLIENT_REPEAT_FIXED;
            profiles.add(new Profile(profile.setting, context.getString(samsungLabel(profile)), description, experimental));
        }
        return profiles;
    }

    String selectedKey(Context context) {
        if (this == SNAPCHAT) return SnapProfile.local(context).name();
        return FrontVideoPolicy.Profile.fromSetting(ProfileStore.local(context)
                .getString(FrontVideoPolicy.PROFILE, null)).setting;
    }

    boolean save(Context context, Profile profile) {
        if (this == SNAPCHAT) return SnapProfile.save(context, SnapProfile.Mode.parse(profile.key()));
        return ProfileStore.local(context).edit().putString(FrontVideoPolicy.PROFILE, profile.key()).commit();
    }

    private static int samsungLabel(FrontVideoPolicy.Profile profile) {
        return switch (profile) {
            case STOCK -> R.string.profile_stock;
            case CLIENT_FIXED -> R.string.profile_client_fixed;
            case CLIENT_REPEAT -> R.string.profile_client_repeat;
            case CLIENT_SYNC -> R.string.profile_client_sync;
            case CLIENT_REPEAT_FIXED -> R.string.profile_client_repeat_fixed;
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
        };
    }
}
