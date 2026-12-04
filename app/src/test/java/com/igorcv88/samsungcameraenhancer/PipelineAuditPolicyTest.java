package com.igorcv88.samsungcameraenhancer;

import org.junit.Test;
import static org.junit.Assert.*;

public final class PipelineAuditPolicyTest {
    @Test public void recordsFeaturesWithoutSource() {
        String source = "uniform samplerExternalOES camera; uniform mat3 colorCorrection; // PRIVATE_MARKER";
        String summary = PipelineAuditPolicy.shaderSummary(source);
        assertTrue(summary.matches("sha256=[0-9a-f]{64} .*"));
        assertTrue(summary.contains("external=true"));
        assertTrue(summary.contains("matrix=true"));
        assertTrue(summary.contains("color_token=true"));
        assertFalse(summary.contains("PRIVATE_MARKER"));
        assertEquals(summary, PipelineAuditPolicy.shaderSummary(source));
        assertNotEquals(summary, PipelineAuditPolicy.shaderSummary(source + " "));
    }

    @Test public void distinguishesCoarseShaderFeaturesAndLimitsInput() {
        assertEquals("source=absent", PipelineAuditPolicy.shaderSummary(null));
        assertTrue(PipelineAuditPolicy.shaderSummary("x".repeat(PipelineAuditPolicy.MAX_SHADER_CHARS + 1))
                .startsWith("source=oversize"));
        String summary = PipelineAuditPolicy.shaderSummary("uniform sampler2D tex; uniform sampler3D lut; // tonemap");
        assertTrue(summary.contains("sampler2d=true"));
        assertTrue(summary.contains("sampler3d=true"));
        assertTrue(summary.contains("lut_token=true"));
        assertTrue(summary.contains("tone_token=true"));
        assertTrue(summary.contains("external=false"));
    }
}
