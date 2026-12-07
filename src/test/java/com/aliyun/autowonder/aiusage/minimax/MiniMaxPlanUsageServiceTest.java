package com.aliyun.autowonder.aiusage.minimax;

import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxPlanTestRequest;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxPlanUsageVO;
import com.aliyun.autowonder.setting.SystemSettingService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MiniMaxPlanUsageServiceTest {

    private static final long TENANT_1 = 101L;
    private static final long TENANT_2 = 202L;

    private HttpServer server;
    private String endpointUrl;
    private AtomicInteger upstreamStatus;
    private AtomicReference<String> upstreamBody;
    private AtomicInteger callCount;
    private AtomicReference<String> lastAuth;

    private MutableClock clock;
    private MiniMaxPlanProperties properties;
    private Map<Long, Map<String, String>> tenantSettings;
    private MiniMaxPlanUsageService service;

    @BeforeEach
    void setUp() throws IOException {
        upstreamStatus = new AtomicInteger(200);
        upstreamBody = new AtomicReference<>(loadFixture("scale-normal.json"));
        callCount = new AtomicInteger(0);
        lastAuth = new AtomicReference<>();

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/api/openplatform/coding_plan/remains", exchange -> {
            callCount.incrementAndGet();
            lastAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] bytes = upstreamBody.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(upstreamStatus.get(), bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        endpointUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/api/openplatform/coding_plan/remains";

        clock = new MutableClock(1765076400000L);
        properties = new MiniMaxPlanProperties();
        properties.setCnRemainsUrl(endpointUrl);
        properties.setMinRefreshIntervalSeconds(10);
        properties.setErrorCacheSeconds(15);
        properties.setStaleMaxAgeSeconds(600);

        tenantSettings = new HashMap<>();
        SystemSettingService settingService = mock(SystemSettingService.class);
        when(settingService.getDecryptedValue(anyString(), anyString(), anyLong())).thenAnswer(inv -> {
            String group = inv.getArgument(0);
            String key = inv.getArgument(1);
            long tenantId = inv.getArgument(2);
            if (!"AI".equals(group)) {
                return null;
            }
            return tenantSettings.getOrDefault(tenantId, Map.of()).get(key);
        });

        MiniMaxPlanConfigResolver resolver = new MiniMaxPlanConfigResolver(
                settingService, properties, "", k -> null, clock);
        MiniMaxPlanClient client = new MiniMaxPlanClient(properties);
        MiniMaxPlanResponseParser parser = new MiniMaxPlanResponseParser();
        MiniMaxPlanMockFixture mockFixture = new MiniMaxPlanMockFixture();
        service = new MiniMaxPlanUsageService(resolver, client, parser, mockFixture, properties, clock);
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private String loadFixture(String name) throws IOException {
        try (InputStream is = getClass().getClassLoader().getResourceAsStream("minimax/" + name)) {
            assertNotNull(is);
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private Map<String, String> settingsFor(long tenantId) {
        return tenantSettings.computeIfAbsent(tenantId, k -> new HashMap<>());
    }

    @Test
    void returnsDisabledUnconfiguredAndMockStates() {
        // Nothing configured & mock disabled -> DISABLED
        MiniMaxPlanUsageVO disabled = service.getUsage(TENANT_1, false);
        assertEquals("DISABLED", disabled.getState());
        assertEquals("NONE", disabled.getSource());
        assertEquals(0, callCount.get());

        // Explicitly enabled but no key -> UNCONFIGURED
        settingsFor(TENANT_1).put("minimax_plan_enabled", "true");
        MiniMaxPlanUsageVO unconfigured = service.getUsage(TENANT_1, false);
        assertEquals("UNCONFIGURED", unconfigured.getState());
        assertEquals("NONE", unconfigured.getSource());
        assertFalse(unconfigured.isKeyConfigured());

        // Mock mode enabled & no key -> MOCK with M Plan Scale fixture
        properties.setMockEnabled(true);
        MiniMaxPlanUsageVO mockVo = service.getUsage(TENANT_1, false);
        assertEquals("OK", mockVo.getState());
        assertEquals("MOCK", mockVo.getSource());
        assertEquals("M Plan Scale", mockVo.getPlan().getTierName());
        assertEquals("MONTHLY", mockVo.getPlan().getBillingCycle());
        assertNotNull(mockVo.getSummary());
        assertEquals("general", mockVo.getSummary().getModelName());
        assertEquals(1, mockVo.getModels().size());
        // M Plan Scale reports percentage-only quotas: no counts, never UNLIMITED.
        assertNull(mockVo.getSummary().getInterval().getTotal());
        assertEquals(100.0, mockVo.getSummary().getInterval().getRemainingPercent());
        assertEquals(0.0, mockVo.getSummary().getInterval().getUsedPercent());
        assertEquals("COUNTING", mockVo.getSummary().getInterval().getStatus());
        assertEquals(99.0, mockVo.getSummary().getWeekly().getRemainingPercent());
        assertEquals(1.0, mockVo.getSummary().getWeekly().getUsedPercent());
        assertEquals("COUNTING", mockVo.getSummary().getWeekly().getStatus());
        assertEquals(0, callCount.get());

        // Explicit minimax_plan_enabled=false still returns DISABLED even when mockEnabled=true
        settingsFor(TENANT_1).put("minimax_plan_enabled", "false");
        assertEquals("DISABLED", service.getUsage(TENANT_1, false).getState());
    }

    @Test
    void cachesLiveResponseEnforcesCooldownAndHandlesConfigChange() {
        settingsFor(TENANT_1).put("minimax_plan_enabled", "true");
        settingsFor(TENANT_1).put("minimax_plan_api_key", "sk-cp-tenant1-aaaa");
        settingsFor(TENANT_1).put("minimax_plan_cache_ttl_seconds", "60");

        // 1. First fetch hits upstream
        MiniMaxPlanUsageVO first = service.getUsage(TENANT_1, false);
        assertEquals("OK", first.getState());
        assertEquals("LIVE", first.getSource());
        assertFalse(first.isThrottled());
        assertEquals("sk-c****aaaa", first.getKeyMasked());
        assertEquals(1, callCount.get());

        // 2. Within TTL -> CACHE
        clock.advanceSeconds(5);
        MiniMaxPlanUsageVO cached = service.getUsage(TENANT_1, false);
        assertEquals("CACHE", cached.getSource());
        assertFalse(cached.isThrottled());
        assertEquals(1, callCount.get());

        // 3. Force refresh within 10s cooldown -> CACHE + throttled=true
        MiniMaxPlanUsageVO throttled = service.getUsage(TENANT_1, true);
        assertEquals("CACHE", throttled.getSource());
        assertTrue(throttled.isThrottled());
        assertEquals(1, callCount.get());

        // 4. Force refresh after 10s cooldown -> LIVE
        clock.advanceSeconds(6); // total 11s
        MiniMaxPlanUsageVO refreshed = service.getUsage(TENANT_1, true);
        assertEquals("LIVE", refreshed.getSource());
        assertFalse(refreshed.isThrottled());
        assertEquals(2, callCount.get());

        // 5. Tenant 2 is completely isolated
        settingsFor(TENANT_2).put("minimax_plan_enabled", "true");
        settingsFor(TENANT_2).put("minimax_plan_api_key", "sk-cp-tenant2-bbbb");
        MiniMaxPlanUsageVO tenant2 = service.getUsage(TENANT_2, false);
        assertEquals("LIVE", tenant2.getSource());
        assertEquals("sk-c****bbbb", tenant2.getKeyMasked());
        assertEquals(3, callCount.get());

        // 6. Changing tenant 1 key invalidates cache immediately without cooldown throttling
        settingsFor(TENANT_1).put("minimax_plan_api_key", "sk-cp-tenant1-cccc");
        MiniMaxPlanUsageVO rotated = service.getUsage(TENANT_1, false);
        assertEquals("LIVE", rotated.getSource());
        assertEquals("sk-c****cccc", rotated.getKeyMasked());
        assertEquals(4, callCount.get());
    }

    @Test
    void fallsBackToStaleDataOnUpstreamFailureAndCachesErrors() throws IOException {
        settingsFor(TENANT_1).put("minimax_plan_enabled", "true");
        settingsFor(TENANT_1).put("minimax_plan_api_key", "sk-cp-tenant1-1111");
        settingsFor(TENANT_1).put("minimax_plan_cache_ttl_seconds", "60");

        // Initial good snapshot
        MiniMaxPlanUsageVO good = service.getUsage(TENANT_1, false);
        assertEquals("OK", good.getState());
        assertFalse(good.isStale());
        assertEquals(1, good.getModels().size());

        // After TTL expires, upstream returns HTTP 500 -> UPSTREAM_ERROR with stale=true + last-good models
        clock.advanceSeconds(65);
        upstreamStatus.set(500);
        upstreamBody.set("Internal Server Error");

        MiniMaxPlanUsageVO staleFailure = service.getUsage(TENANT_1, false);
        assertEquals("UPSTREAM_ERROR", staleFailure.getState());
        assertEquals("HTTP_ERROR", staleFailure.getErrorKind());
        assertEquals("LIVE", staleFailure.getSource());
        assertTrue(staleFailure.isStale());
        assertNotNull(staleFailure.getSummary());
        assertEquals("MiniMax-M2.7", staleFailure.getSummary().getModelName());
        assertEquals(1, staleFailure.getModels().size());
        assertEquals(2, callCount.get());

        // Within errorCacheSeconds (15s), failure is served from CACHE
        clock.advanceSeconds(5);
        MiniMaxPlanUsageVO cachedError = service.getUsage(TENANT_1, false);
        assertEquals("CACHE", cachedError.getSource());
        assertEquals("UPSTREAM_ERROR", cachedError.getState());
        assertTrue(cachedError.isStale());
        assertEquals(2, callCount.get());

        // After staleMaxAgeSeconds (600s from last good), stale fallback expires
        clock.advanceSeconds(600);
        MiniMaxPlanUsageVO expiredStale = service.getUsage(TENANT_1, false);
        assertEquals("UPSTREAM_ERROR", expiredStale.getState());
        assertFalse(expiredStale.isStale());
        assertTrue(expiredStale.getModels().isEmpty());
        assertNull(expiredStale.getSummary());
        assertEquals(3, callCount.get());

        // AUTH_FAILED (1004) never returns stale models even if fresh good snapshot existed
        upstreamStatus.set(200);
        upstreamBody.set(loadFixture("scale-normal.json"));
        clock.advanceSeconds(20);
        assertEquals("OK", service.getUsage(TENANT_1, false).getState());

        clock.advanceSeconds(65);
        upstreamBody.set(loadFixture("error-cookie-required-1004.json"));
        MiniMaxPlanUsageVO cookieErr = service.getUsage(TENANT_1, false);
        assertEquals("AUTH_FAILED", cookieErr.getState());
        assertEquals("COOKIE_REQUIRED", cookieErr.getErrorKind());
        assertFalse(cookieErr.isStale());
        assertTrue(cookieErr.getModels().isEmpty());
    }

    @Test
    void testConnectionRunsUncachedProbeWithOverridesWithoutMutatingCacheOrLeakingKey() {
        settingsFor(TENANT_1).put("minimax_plan_enabled", "true");
        settingsFor(TENANT_1).put("minimax_plan_api_key", "sk-cp-stored-9999");

        // Prime cache
        MiniMaxPlanUsageVO initial = service.getUsage(TENANT_1, false);
        assertEquals("LIVE", initial.getSource());
        assertEquals(1, callCount.get());

        // Run test probe with override key + consumed semantics
        MiniMaxPlanTestRequest req = new MiniMaxPlanTestRequest();
        req.setRegion("custom");
        req.setRemainsUrl(endpointUrl);
        req.setApiKey("sk-cp-override-secret-7777");
        req.setUsageSemantics("consumed");

        MiniMaxPlanUsageVO probe = service.testConnection(TENANT_1, req);
        assertEquals("OK", probe.getState());
        assertEquals("LIVE", probe.getSource());
        assertEquals("CONSUMED", probe.getUsageSemantics());
        assertEquals("sk-c****7777", probe.getKeyMasked());
        assertEquals("Bearer sk-cp-override-secret-7777", lastAuth.get());
        assertEquals(3600L, probe.getSummary().getInterval().getUsed());
        assertEquals(2, callCount.get());

        // Cached entry for stored config remains untouched (REMAINING semantics, stored key)
        MiniMaxPlanUsageVO stillCached = service.getUsage(TENANT_1, false);
        assertEquals("CACHE", stillCached.getSource());
        assertEquals("REMAINING", stillCached.getUsageSemantics());
        assertEquals("sk-c****9999", stillCached.getKeyMasked());
        assertEquals(2, callCount.get());
    }

    private static final class MutableClock extends Clock {
        private final AtomicLong millis;

        MutableClock(long initialMillis) {
            this.millis = new AtomicLong(initialMillis);
        }

        void advanceSeconds(long seconds) {
            millis.addAndGet(seconds * 1000L);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis.get());
        }
    }
}
