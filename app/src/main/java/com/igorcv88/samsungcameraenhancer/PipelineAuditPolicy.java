package com.igorcv88.samsungcameraenhancer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/** Only bounded shader fingerprints and coarse features, never source or uniform values. */
final class PipelineAuditPolicy {
    static final int MAX_SHADER_CHARS = 131072;

    static String shaderSummary(String source) {
        if (source == null) return "source=absent";
        if (source.length() > MAX_SHADER_CHARS) return "source=oversize chars=" + source.length();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(source.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte v : digest) {
                hex.append(Character.forDigit((v >>> 4) & 15, 16));
                hex.append(Character.forDigit(v & 15, 16));
            }
            String s = source.toLowerCase(Locale.ROOT);
            return "sha256=" + hex + " chars=" + source.length()
                    + " external=" + s.contains("samplerexternaloes")
                    + " sampler2d=" + s.contains("sampler2d")
                    + " sampler3d=" + s.contains("sampler3d")
                    + " matrix=" + (s.contains("mat3") || s.contains("mat4"))
                    + " lut_token=" + s.contains("lut")
                    + " tone_token=" + (s.contains("tonemap") || s.contains("tone_map"))
                    + " color_token=" + (s.contains("colorcorrection") || s.contains("color_correction")
                            || s.contains("saturation") || s.contains("whitebalance"));
        } catch (Exception e) {
            return "source=hash_unavailable";
        }
    }
    private PipelineAuditPolicy() {}
}
