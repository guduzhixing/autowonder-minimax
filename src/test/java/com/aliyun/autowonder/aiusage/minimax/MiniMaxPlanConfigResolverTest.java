package com.aliyun.autowonder.aiusage.minimax;

import com.aliyun.autowonder.aiusage.minimax.MiniMaxPlanConfig.UsageSemantics;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxPlanTestRequest;
import com.aliyun.autowonder.common.error.BizException;
import com.aliyun.autowonder.common.error.ErrorCode;
import com.aliyun.autowonder.setting.SystemSettingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MiniMaxPlanConfigResolverTest {

    private static final long TENANT_ID = 42L;
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-07T00:00:00Z"), ZoneOffset.UTC);

    private SystemSettingService settingService;
    private MiniMaxPlanProperties properties;
    private Map<String, String> settings;
    private Map<String, String> env;

    @BeforeEach
    void setUp() {
        settingService = mock(SystemSettingService.class);
        properties = new MiniMaxPlanProperties();
        settings = new HashMap<>();
        env = new HashMap<>();
        when(settingService.getDecryptedValue(anyString(), anyString(), anyLong()))
                .thenAnswer(inv -> {
                    String group = inv.getArgument(0);
                    String key = inv.getArgument(1);
                    if (!"AI".equals(group)) {
                        return null;
                    }
                    return settings.get(key);
                });
    }

    private MiniMaxPlanConfigResolver resolver(String aiAnthropicBaseUrl) {
        return new MiniMaxPlanConfigResolver(settingService, properties, aiAnthropicBaseUrl, env::get, FIXED_CLOCK);
    }

    @Test
    void unwrapsJsonQuotedScalarsAndResolvesPlanMetadata() {
        settings.put("provider", "\"minimax_global\"");
        settings.put("default_model", "\"MiniMax-M2.7\"");
        settings.put("minimax_plan_enabled", "\"true\"");
        settings.put("minimax_plan_api_key", "sk-cp-secret-key-987654");
        settings.put("minimax_plan_tier", "\"M Plan Scale\"");
        settings.put("minimax_plan_billing_cycle", "\"YEARLY\"");
        settings.put("minimax_plan_expires_at", "\"2027-03-04\"");
        settings.put("minimax_plan_usage_semantics", "\"consumed\"");
        settings.put("minimax_plan_cache_ttl_seconds", "\"120\"");

        MiniMaxPlanConfig config = resolver("").resolve(TENANT_ID);

        assertTrue(config.isEnabled());
        assertEquals("global", config.getRegion());
        assertEquals("https://api.minimax.io/v1/api/openplatform/coding_plan/remains", config.getRemainsUrl());
        assertEquals("api.minimax.io", config.getEndpointHost());
        assertTrue(config.isKeyConfigured());
        assertEquals("PLAN_SETTING", config.getKeySource());
        assertEquals("sk-c****7654", config.getKeyMasked());
        assertFalse(config.toString().contains("sk-cp-secret-key-987654"));
        assertEquals(UsageSemantics.CONSUMED, config.getUsageSemantics());
        assertEquals(120, config.getCacheTtlSeconds());
        assertEquals("MiniMax-M2.7", config.getDefaultModel());
        assertEquals("M Plan Scale", config.getPlanInfo().getTierName());
        assertEquals("YEARLY", config.getPlanInfo().getBillingCycle());
        assertEquals("2027-03-04", config.getPlanInfo().getExpiresAt());
        assertEquals(87, config.getPlanInfo().getDaysUntilExpiry());
        assertFalse(config.isConfigInvalid());
    }

    @Test
    void resolvesFullKeyFallbackChainInExactOrder() {
        // 5. ENV_ANTHROPIC_AUTH_TOKEN only when base URL contains minimax
        env.put("ANTHROPIC_AUTH_TOKEN", "sk-cp-env-anthropic-0005");
        MiniMaxPlanConfig nonMiniMaxBase = resolver("https://api.anthropic.com").resolve(TENANT_ID);
        assertFalse(nonMiniMaxBase.isKeyConfigured());
        assertEquals("NONE", nonMiniMaxBase.getKeySource());
        assertFalse(nonMiniMaxBase.isEnabled());

        MiniMaxPlanConfig withMiniMaxBase = resolver("https://api.minimaxi.com/anthropic").resolve(TENANT_ID);
        assertTrue(withMiniMaxBase.isKeyConfigured());
        assertEquals("ENV_ANTHROPIC_AUTH_TOKEN", withMiniMaxBase.getKeySource());
        assertEquals("sk-c****0005", withMiniMaxBase.getKeyMasked());
        assertTrue(withMiniMaxBase.isEnabled());

        // 4. ENV_MINIMAX_API_KEY takes precedence over ANTHROPIC_AUTH_TOKEN
        env.put("MINIMAX_API_KEY", "sk-cp-env-minimax-0004");
        MiniMaxPlanConfig fromMiniMaxEnv = resolver("https://api.minimaxi.com/anthropic").resolve(TENANT_ID);
        assertEquals("ENV_MINIMAX_API_KEY", fromMiniMaxEnv.getKeySource());
        assertEquals("sk-c****0004", fromMiniMaxEnv.getKeyMasked());

        // 3. SERVER_PROPERTY takes precedence over env
        properties.setApiKey("sk-cp-server-prop-0003");
        MiniMaxPlanConfig fromProp = resolver("https://api.minimaxi.com/anthropic").resolve(TENANT_ID);
        assertEquals("SERVER_PROPERTY", fromProp.getKeySource());
        assertEquals("sk-c****0003", fromProp.getKeyMasked());

        // 2. AI_SETTING only applies when provider is minimax_cn or minimax_global
        settings.put("provider", "openai");
        settings.put("api_key", "sk-openai-should-not-match");
        MiniMaxPlanConfig openaiProvider = resolver("https://api.minimaxi.com/anthropic").resolve(TENANT_ID);
        assertEquals("SERVER_PROPERTY", openaiProvider.getKeySource());

        settings.put("provider", "minimax_cn");
        settings.put("api_key", "sk-cp-ai-setting-0002");
        MiniMaxPlanConfig fromAiSetting = resolver("").resolve(TENANT_ID);
        assertEquals("AI_SETTING", fromAiSetting.getKeySource());
        assertEquals("sk-c****0002", fromAiSetting.getKeyMasked());

        // 1. PLAN_SETTING has highest precedence
        settings.put("minimax_plan_api_key", "sk-cp-plan-setting-0001");
        MiniMaxPlanConfig fromPlanSetting = resolver("").resolve(TENANT_ID);
        assertEquals("PLAN_SETTING", fromPlanSetting.getKeySource());
        assertEquals("sk-c****0001", fromPlanSetting.getKeyMasked());
    }

    @Test
    void enforcesLoopbackAndHttpsGuardForCustomUrl() {
        settings.put("minimax_plan_enabled", "true");
        settings.put("minimax_plan_region", "custom");
        settings.put("minimax_plan_api_key", "sk-cp-test-123456");

        // Remote insecure HTTP rejected by default
        settings.put("minimax_plan_remains_url", "http://api.minimaxi.com/v1/remains");
        MiniMaxPlanConfig remoteHttp = resolver("").resolve(TENANT_ID);
        assertTrue(remoteHttp.isConfigInvalid());

        // Loopback HTTP allowed
        settings.put("minimax_plan_remains_url", "http://127.0.0.1:18991/v1/api/openplatform/coding_plan/remains");
        MiniMaxPlanConfig loopbackHttp = resolver("").resolve(TENANT_ID);
        assertFalse(loopbackHttp.isConfigInvalid());
        assertEquals("127.0.0.1", loopbackHttp.getEndpointHost());

        // IPv6 loopback allowed
        settings.put("minimax_plan_remains_url", "http://[::1]:18991/v1/remains");
        MiniMaxPlanConfig ipv6Loopback = resolver("").resolve(TENANT_ID);
        assertFalse(ipv6Loopback.isConfigInvalid());

        // Remote HTTP allowed only when allowInsecureHttp=true
        properties.setAllowInsecureHttp(true);
        settings.put("minimax_plan_remains_url", "http://internal.corp.local/v1/remains");
        MiniMaxPlanConfig allowedInsecure = resolver("").resolve(TENANT_ID);
        assertFalse(allowedInsecure.isConfigInvalid());
        assertEquals("internal.corp.local", allowedInsecure.getEndpointHost());

        // Credentials in URL rejected
        settings.put("minimax_plan_remains_url", "https://user:pass@api.minimaxi.com/v1/remains");
        MiniMaxPlanConfig withUserInfo = resolver("").resolve(TENANT_ID);
        assertTrue(withUserInfo.isConfigInvalid());
    }

    @Test
    void clampsCacheTtlAndHandlesShortKeysAndMasking() {
        settings.put("minimax_plan_enabled", "true");
        settings.put("minimax_plan_cache_ttl_seconds", "5");
        assertEquals(15, resolver("").resolve(TENANT_ID).getCacheTtlSeconds());

        settings.put("minimax_plan_cache_ttl_seconds", "9999");
        assertEquals(600, resolver("").resolve(TENANT_ID).getCacheTtlSeconds());

        settings.put("minimax_plan_cache_ttl_seconds", "not-a-number");
        assertEquals(60, resolver("").resolve(TENANT_ID).getCacheTtlSeconds());

        assertNull(MiniMaxPlanConfigResolver.maskKey(null));
        assertNull(MiniMaxPlanConfigResolver.maskKey("   "));
        assertEquals("********", MiniMaxPlanConfigResolver.maskKey("abcd"));
        assertEquals("ab****gh", MiniMaxPlanConfigResolver.maskKey("abcdefgh"));
        assertEquals("sk-c****wxyz", MiniMaxPlanConfigResolver.maskKey("sk-cp-123456wxyz"));
    }

    @Test
    void resolveForTestAppliesOverridesAndValidatesStrictly() {
        settings.put("minimax_plan_region", "cn");
        settings.put("minimax_plan_api_key", "sk-cp-stored-1111");

        MiniMaxPlanTestRequest req = new MiniMaxPlanTestRequest();
        req.setRegion("global");
        req.setUsageSemantics("consumed");
        MiniMaxPlanConfig resolved = resolver("").resolveForTest(TENANT_ID, req);
        assertEquals("global", resolved.getRegion());
        assertEquals("https://api.minimax.io/v1/api/openplatform/coding_plan/remains", resolved.getRemainsUrl());
        assertEquals("sk-cp-stored-1111", resolved.getApiKey());
        assertEquals("sk-c****1111", resolved.getKeyMasked());
        assertEquals(UsageSemantics.CONSUMED, resolved.getUsageSemantics());

        MiniMaxPlanTestRequest badRegion = new MiniMaxPlanTestRequest();
        badRegion.setRegion("mars");
        BizException ex1 = assertThrows(BizException.class, () -> resolver("").resolveForTest(TENANT_ID, badRegion));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex1.getCode());

        MiniMaxPlanTestRequest badSemantics = new MiniMaxPlanTestRequest();
        badSemantics.setUsageSemantics("percentage");
        BizException ex2 = assertThrows(BizException.class, () -> resolver("").resolveForTest(TENANT_ID, badSemantics));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex2.getCode());

        MiniMaxPlanTestRequest badUrl = new MiniMaxPlanTestRequest();
        badUrl.setRegion("custom");
        badUrl.setRemainsUrl("http://evil.example.com/remains");
        BizException ex3 = assertThrows(BizException.class, () -> resolver("").resolveForTest(TENANT_ID, badUrl));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex3.getCode());
    }

    @Test
    void handlesSettingDecryptionExceptionGracefully() {
        when(settingService.getDecryptedValue("AI", "minimax_plan_api_key", TENANT_ID))
                .thenThrow(new IllegalStateException("crypto failure"));
        settings.put("provider", "minimax_cn");

        MiniMaxPlanConfig config = resolver("").resolve(TENANT_ID);

        assertTrue(config.isEnabled());
        assertFalse(config.isKeyConfigured());
        assertEquals("NONE", config.getKeySource());
    }
}
