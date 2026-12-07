package com.aliyun.autowonder.environment;

import com.aliyun.autowonder.common.i18n.SystemLabelKeys;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class EnvironmentVariablePresetTest {

    @Test
    void resolvesRegisteredPresetOnlyForItsOwnVariableName() {
        assertEquals(SystemLabelKeys.ENV_PRESET_QODER,
                EnvironmentVariablePreset.labelKeyFor("qoder", "QODER_PERSONAL_ACCESS_TOKEN"));
        assertEquals(SystemLabelKeys.ENV_PRESET_QODER_CN,
                EnvironmentVariablePreset.labelKeyFor("qodercn", "QODERCN_PERSONAL_ACCESS_TOKEN"));
        assertEquals(SystemLabelKeys.ENV_PRESET_MINIMAX_API_KEY,
                EnvironmentVariablePreset.labelKeyFor("minimax_api_key", "MINIMAX_API_KEY"));
        assertEquals(SystemLabelKeys.ENV_PRESET_ANTHROPIC_AUTH_TOKEN,
                EnvironmentVariablePreset.labelKeyFor("anthropic_auth_token", "ANTHROPIC_AUTH_TOKEN"));
        assertEquals(SystemLabelKeys.ENV_PRESET_ANTHROPIC_API_KEY,
                EnvironmentVariablePreset.labelKeyFor("anthropic_api_key", "ANTHROPIC_API_KEY"));
        assertEquals(SystemLabelKeys.ENV_PRESET_ANTHROPIC_BASE_URL,
                EnvironmentVariablePreset.labelKeyFor("anthropic_base_url", "ANTHROPIC_BASE_URL"));
        assertEquals(SystemLabelKeys.ENV_PRESET_ANTHROPIC_MODEL,
                EnvironmentVariablePreset.labelKeyFor("anthropic_model", "ANTHROPIC_MODEL"));
        assertEquals(SystemLabelKeys.ENV_PRESET_OPENAI_API_KEY,
                EnvironmentVariablePreset.labelKeyFor("openai_api_key", "OPENAI_API_KEY"));
        assertEquals(SystemLabelKeys.ENV_PRESET_OPENAI_BASE_URL,
                EnvironmentVariablePreset.labelKeyFor("openai_base_url", "OPENAI_BASE_URL"));
        assertEquals(9, EnvironmentVariablePreset.values().length);
    }

    @Test
    void rejectsUnknownPresetAndMismatchedName() {
        assertNull(EnvironmentVariablePreset.labelKeyFor(null, "QODER_PERSONAL_ACCESS_TOKEN"));
        assertNull(EnvironmentVariablePreset.labelKeyFor("unknown", "QODER_PERSONAL_ACCESS_TOKEN"));
        assertNull(EnvironmentVariablePreset.labelKeyFor("qoder", "QODERCN_PERSONAL_ACCESS_TOKEN"));
        assertNull(EnvironmentVariablePreset.labelKeyFor("qoder", "CUSTOM_TOKEN"));
        assertNull(EnvironmentVariablePreset.labelKeyFor("qoder", null));
    }
}
