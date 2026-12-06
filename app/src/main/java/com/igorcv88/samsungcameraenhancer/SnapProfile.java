package com.igorcv88.samsungcameraenhancer;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

final class SnapProfile {
    static final String PACKAGE = "com.snapchat.android";
    static final String READ = "read_snap_profile_v1";
    private static final String PROFILE = "profile";

    enum Mode {
        STOCK("Snapchat original", "Captura e exportação do Snapchat com telemetria."),
        NATIVE_QHD("Preservar QHD nativo", "Mantém QHD quando a frontal entrega QHD e o Snapchat solicita essa resolução."),
        VDIS_30("Sonda VDIS Samsung", "Solicita o flag Samsung no EffectProcessor. A estabilização ainda precisa ser demonstrada."),
        FPS_60("Sonda de cadência a 60 FPS", "Testa a negociação frontal em FHD. O R3 anterior mediu 30 quadros por segundo."),
        VIDEO_RECORD("Roteamento VIDEO_RECORD", "Testa a rota Samsung na saída PRIVATE original, com qualidade e VDIS escolhidos pelo Snapchat."),
        VIDEO_RECORD_VDIS("VIDEO_RECORD + VDIS", "Solicita VDIS Samsung para a sessão frontal QHD que usa o stream RECORD."),
        VIDEO_RECORD_60("VIDEO_RECORD + cadência FHD", "Testa o stream RECORD no reader de vídeo FHD junto com AE60 e as saídas fotográficas originais.");

        final String label;
        final String description;

        Mode(String label, String description) {
            this.label = label;
            this.description = description;
        }

        static Mode parse(String value) {
            for (Mode mode : values()) if (mode.name().equals(value)) return mode;
            return STOCK;
        }
    }

    static Mode read(Context context) {
        try {
            Bundle bundle = context.getContentResolver().call(
                    Uri.parse("content://" + ProfileStore.AUTHORITY), READ, null, null);
            if (bundle != null && bundle.getInt(ProfileStore.SCHEMA, -1) == 1)
                return Mode.parse(bundle.getString(ProfileStore.VALUE));
            Log.w("SCESnap", "profile_bridge_unavailable");
        } catch (RuntimeException e) {
            Log.w("SCESnap", "profile_bridge_call_failed error=" + e.getClass().getSimpleName());
        }
        return Mode.STOCK;
    }

    static Mode local(Context context) {
        return Mode.parse(prefs(context).getString(PROFILE, null));
    }

    static boolean save(Context context, Mode mode) {
        return prefs(context).edit().putString(PROFILE, mode.name()).commit();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("snap_capture", Context.MODE_PRIVATE);
    }

    private SnapProfile() {}
}
