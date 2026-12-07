package com.aliyun.autowonder.ai.provider;

import com.aliyun.autowonder.setting.SystemSettingService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PlatformAiSettingsResolverTest {

    @Test
    void fallsBackToYmlThenPresetDefaultsWhenDbIsUnset() {
        SystemSettingService settingService = mock(SystemSettingService.class);
        PlatformAiSettingsResolver withYml = new PlatformAiSettingsResolver(
                settingService, 450, "", "yml-token", "https://api.minimaxi.com/anthropic", "MiniMax-M2.7");

        PlatformAiSettings resolved = withYml.resolve(10L);
        assertEquals("minimax_cn", resolved.provider());
        assertEquals("anthropic", resolved.wireProtocol());
        assertEquals("https://api.minimaxi.com/anthropic", resolved.baseUrl());
        assertEquals("MiniMax-M2.7", resolved.model());
        assertEquals("auth_token", resolved.authMode());
        assertEquals("yml-token", resolved.credential());
        assertEquals(450, resolved.timeoutSeconds());

        PlatformAiSettingsResolver noYml = new PlatformAiSettingsResolver(
                null, 300, "", "", "", "");
        PlatformAiSettings presetDefaults = noYml.resolve(10L);
        assertEquals("https://api.minimaxi.com/anthropic", presetDefaults.baseUrl());
        assertEquals("MiniMax-M4", presetDefaults.model());
        assertEquals("auth_token", presetDefaults.authMode());
    }

    @Test
    void unwrapsJsonQuotedScalarsAndAppliesDbPrecedence() {
        SystemSettingService settingService = mock(SystemSettingService.class);
        when(settingService.getDecryptedValue("AI", AiSettingKeys.PROVIDER, 10L)).thenReturn("\"anthropic\"");
        when(settingService.getDecryptedValue("AI", AiSettingKeys.WIRE_PROTOCOL, 10L)).thenReturn("\"anthropic\"");
        when(settingService.getDecryptedValue("AI", AiSettingKeys.DEFAULT_MODEL, 10L)).thenReturn("\"claude-opus-4-1\"");
        when(settingService.getDecryptedValue("AI", AiSettingKeys.AUTH_MODE, 10L)).thenReturn("\"api_key\"");
        when(settingService.getDecryptedValue("AI", AiSettingKeys.API_KEY, 10L)).thenReturn("sk-ant-db");
        when(settingService.getDecryptedValue("AI", AiSettingKeys.REQUEST_TIMEOUT_SECONDS, 10L)).thenReturn("\"600\"");

        PlatformAiSettingsResolver resolver = new PlatformAiSettingsResolver(
                settingService, 300, "", "yml-token", "https://api.minimaxi.com/anthropic", "MiniMax-M2.7");

        PlatformAiSettings resolved = resolver.resolve(10L);
        assertEquals("anthropic", resolved.provider());
        assertEquals("https://api.anthropic.com", resolved.baseUrl());
        assertEquals("claude-opus-4-1", resolved.model());
        assertEquals("api_key", resolved.authMode());
        assertEquals("sk-ant-db", resolved.credential());
        assertEquals(600, resolved.timeoutSeconds());
    }

    @Test
    void dualProtocolPresetResolvesAnthropicBaseUrlEvenWhenDbSelectsOpenAiProtocol() {
        SystemSettingService settingService = mock(SystemSettingService.class);
        when(settingService.getDecryptedValue("AI", AiSettingKeys.PROVIDER, 10L)).thenReturn("minimax_global");
        when(settingService.getDecryptedValue("AI", AiSettingKeys.WIRE_PROTOCOL, 10L)).thenReturn("openai");
        when(settingService.getDecryptedValue("AI", AiSettingKeys.BASE_URL, 10L)).thenReturn("https://api.minimax.io/v1");

        PlatformAiSettingsResolver resolver = new PlatformAiSettingsResolver(
                settingService, 300, "", "yml-token", "https://api.minimaxi.com/anthropic", "MiniMax-M2.7");

        PlatformAiSettings resolved = resolver.resolve(10L);
        assertEquals("https://api.minimax.io/anthropic", resolved.baseUrl());
        assertEquals("MiniMax-M4", resolved.model());
    }

    @Test
    void customOpenAiOnlyFallsBackToYmlAnthropicBaseUrlWithoutFailing() {
        SystemSettingService settingService = mock(SystemSettingService.class);
        when(settingService.getDecryptedValue("AI", AiSettingKeys.PROVIDER, 10L)).thenReturn("custom");
        when(settingService.getDecryptedValue("AI", AiSettingKeys.WIRE_PROTOCOL, 10L)).thenReturn("openai");
        when(settingService.getDecryptedValue("AI", AiSettingKeys.BASE_URL, 10L)).thenReturn("https://relay.example/v1");

        PlatformAiSettingsResolver resolver = new PlatformAiSettingsResolver(
                settingService, 300, "", "yml-token", "https://api.minimaxi.com/anthropic", "MiniMax-M2.7");

        PlatformAiSettings resolved = resolver.resolve(10L);
        assertEquals("https://api.minimaxi.com/anthropic", resolved.baseUrl());
    }
}
