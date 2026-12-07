package com.aliyun.autowonder.ai.provider;

import com.aliyun.autowonder.executor.dto.ModelProviderPresetVO;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelProviderPresetTest {

    @Test
    void allPresetsMatchContractOrderAndEndpoints() {
        List<ModelProviderPresetVO> presets = ModelProviderPreset.allVOs();
        assertEquals(List.of("minimax_cn", "minimax_global", "anthropic", "openai", "custom"),
                presets.stream().map(ModelProviderPresetVO::getId).toList());

        ModelProviderPreset cn = ModelProviderPreset.MINIMAX_CN;
        assertEquals("https://api.minimaxi.com/anthropic", cn.anthropicBaseUrl());
        assertEquals("https://api.minimaxi.com/v1", cn.openaiBaseUrl());
        assertEquals("MiniMax-M4", cn.defaultModel());
        assertEquals(List.of("MiniMax-M4", "MiniMax-M3.1-Flash", "MiniMax-M2.7", "MiniMax-M2.7-highspeed",
                "MiniMax-M2.5", "MiniMax-M2.5-highspeed", "MiniMax-M2.1"), cn.suggestedModels());
        assertFalse(cn.requiresBaseUrl());
        assertTrue(cn.supportsPlanUsage());
        assertEquals("ANTHROPIC_AUTH_TOKEN", cn.credentialEnvVars().get("anthropic"));
        assertEquals("OPENAI_API_KEY", cn.credentialEnvVars().get("openai"));

        ModelProviderPreset global = ModelProviderPreset.MINIMAX_GLOBAL;
        assertEquals("https://api.minimax.io/anthropic", global.anthropicBaseUrl());
        assertEquals("https://api.minimax.io/v1", global.openaiBaseUrl());
        assertEquals("MiniMax-M4", global.defaultModel());
        assertEquals(List.of("MiniMax-M4", "MiniMax-M3.1-Flash", "MiniMax-M2.7", "MiniMax-M2.7-highspeed",
                "MiniMax-M2.5", "MiniMax-M2.5-highspeed", "MiniMax-M2.1"), global.suggestedModels());
        assertTrue(global.supportsPlanUsage());

        ModelProviderPreset anthropic = ModelProviderPreset.ANTHROPIC;
        assertEquals("https://api.anthropic.com", anthropic.anthropicBaseUrl());
        assertNull(anthropic.openaiBaseUrl());
        assertEquals("ANTHROPIC_API_KEY", anthropic.credentialEnvVars().get("anthropic"));
        assertFalse(anthropic.supportsPlanUsage());

        ModelProviderPreset openai = ModelProviderPreset.OPENAI;
        assertNull(openai.anthropicBaseUrl());
        assertEquals("https://api.openai.com/v1", openai.openaiBaseUrl());
        assertFalse(openai.supportsPlanUsage());

        ModelProviderPreset custom = ModelProviderPreset.CUSTOM;
        assertTrue(custom.requiresBaseUrl());
        assertTrue(custom.suggestedModels().isEmpty());
        assertNull(custom.defaultModel());
    }

    @Test
    void lookupAndValidationHelpersWorkCleanly() {
        assertEquals(ModelProviderPreset.MINIMAX_CN, ModelProviderPreset.forId(" MiniMax_CN "));
        assertNull(ModelProviderPreset.forId("unknown"));
        assertNull(ModelProviderPreset.forId(null));

        assertTrue(ModelProviderPreset.isValidModelId("MiniMax-M2.7"));
        assertTrue(ModelProviderPreset.isValidModelId("org/model:v1+tag@2026"));
        assertFalse(ModelProviderPreset.isValidModelId("bad model"));
        assertFalse(ModelProviderPreset.isValidModelId(".starts-with-dot"));
        assertFalse(ModelProviderPreset.isValidModelId(""));

        assertTrue(ModelProviderPreset.isValidHttpUrl("https://api.minimaxi.com/anthropic"));
        assertTrue(ModelProviderPreset.isValidHttpUrl("http://127.0.0.1:18991"));
        assertFalse(ModelProviderPreset.isValidHttpUrl("ftp://example.com"));
        assertFalse(ModelProviderPreset.isValidHttpUrl("not-a-url"));
    }
}
