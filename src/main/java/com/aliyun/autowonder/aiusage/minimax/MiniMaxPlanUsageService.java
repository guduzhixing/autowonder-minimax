package com.aliyun.autowonder.aiusage.minimax;

import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxModelQuotaVO;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxPlanTestRequest;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxPlanUsageVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class MiniMaxPlanUsageService {

    public static final String SOURCE_LIVE = "LIVE";
    public static final String SOURCE_CACHE = "CACHE";
    public static final String SOURCE_MOCK = "MOCK";
    public static final String SOURCE_NONE = "NONE";

    private final MiniMaxPlanConfigResolver configResolver;
    private final MiniMaxPlanClient client;
    private final MiniMaxPlanResponseParser parser;
    private final MiniMaxPlanMockFixture mockFixture;
    private final MiniMaxPlanProperties properties;
    private final Clock clock;

    private final ConcurrentHashMap<Long, TenantCacheState> cacheByTenant = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Object> lockByTenant = new ConcurrentHashMap<>();

    @Autowired
    public MiniMaxPlanUsageService(
            MiniMaxPlanConfigResolver configResolver,
            MiniMaxPlanClient client,
            MiniMaxPlanResponseParser parser,
            MiniMaxPlanMockFixture mockFixture,
            MiniMaxPlanProperties properties) {
        this(configResolver, client, parser, mockFixture, properties, Clock.systemUTC());
    }

    public MiniMaxPlanUsageService(
            MiniMaxPlanConfigResolver configResolver,
            MiniMaxPlanClient client,
            MiniMaxPlanResponseParser parser,
            MiniMaxPlanMockFixture mockFixture,
            MiniMaxPlanProperties properties,
            Clock clock) {
        this.configResolver = configResolver;
        this.client = client;
        this.parser = parser;
        this.mockFixture = mockFixture;
        this.properties = properties;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public MiniMaxPlanUsageVO getUsage(long tenantId, boolean refresh) {
        MiniMaxPlanConfig config = configResolver.resolve(tenantId);
        long nowMs = clock.millis();
        long minRefreshIntervalMs = Math.max(0, properties.getMinRefreshIntervalSeconds()) * 1000L;

        if (!config.isEnabled()) {
            return buildStaticVo(config, MiniMaxPlanResponseParser.STATE_DISABLED, null, null, nowMs);
        }

        if (!config.isKeyConfigured()) {
            if (properties.isMockEnabled()) {
                return mockFixture.build(config, nowMs, minRefreshIntervalMs);
            }
            return buildStaticVo(config, MiniMaxPlanResponseParser.STATE_UNCONFIGURED, null, null, nowMs);
        }

        if (config.isConfigInvalid()) {
            return buildStaticVo(
                    config,
                    MiniMaxPlanResponseParser.STATE_UPSTREAM_ERROR,
                    MiniMaxPlanResponseParser.ERROR_INVALID_CONFIG,
                    config.getConfigErrorMessage(),
                    nowMs);
        }

        String configFingerprint = config.cacheFingerprint();
        MiniMaxPlanUsageVO fastHit = tryReadCache(tenantId, configFingerprint, config, refresh, nowMs, minRefreshIntervalMs);
        if (fastHit != null) {
            return fastHit;
        }

        Object tenantLock = lockByTenant.computeIfAbsent(tenantId, k -> new Object());
        synchronized (tenantLock) {
            long lockedNow = clock.millis();
            MiniMaxPlanUsageVO secondHit = tryReadCache(
                    tenantId, configFingerprint, config, refresh, lockedNow, minRefreshIntervalMs);
            if (secondHit != null) {
                return secondHit;
            }

            TenantCacheState state = cacheByTenant.get(tenantId);
            if (state == null || !Objects.equals(state.configFingerprint, configFingerprint)) {
                state = new TenantCacheState(configFingerprint);
            }

            MiniMaxPlanUsageVO liveVo = executeLiveFetch(config, lockedNow, minRefreshIntervalMs);
            long staleMaxAgeMs = Math.max(0, properties.getStaleMaxAgeSeconds()) * 1000L;

            if (MiniMaxPlanResponseParser.STATE_OK.equals(liveVo.getState())) {
                liveVo.setStale(false);
                state.lastGoodSnapshot = liveVo.copy();
                state.lastGoodAtMs = lockedNow;
                long expiresAtMs = lockedNow + config.getCacheTtlSeconds() * 1000L;
                state.lastEntry = new CacheEntry(liveVo.copy(), expiresAtMs);
            } else {
                if (isStaleEligibleFailure(liveVo.getState())
                        && state.lastGoodSnapshot != null
                        && (lockedNow - state.lastGoodAtMs) <= staleMaxAgeMs) {
                    applyStaleSnapshot(liveVo, state.lastGoodSnapshot);
                } else {
                    liveVo.setStale(false);
                }
                long errorTtlMs = Math.max(1, properties.getErrorCacheSeconds()) * 1000L;
                state.lastEntry = new CacheEntry(liveVo.copy(), lockedNow + errorTtlMs);
            }
            state.lastUpstreamCallAtMs = lockedNow;
            cacheByTenant.put(tenantId, state);
            return liveVo.copy();
        }
    }

    public MiniMaxPlanUsageVO testConnection(long tenantId, MiniMaxPlanTestRequest request) {
        MiniMaxPlanConfig config = configResolver.resolveForTest(tenantId, request);
        long nowMs = clock.millis();
        long minRefreshIntervalMs = Math.max(0, properties.getMinRefreshIntervalSeconds()) * 1000L;

        if (!config.isKeyConfigured()) {
            return buildStaticVo(config, MiniMaxPlanResponseParser.STATE_UNCONFIGURED, null, null, nowMs);
        }

        return executeLiveFetch(config, nowMs, minRefreshIntervalMs);
    }

    public void evictTenantCache(long tenantId) {
        cacheByTenant.remove(tenantId);
    }

    private MiniMaxPlanUsageVO tryReadCache(
            long tenantId,
            String configFingerprint,
            MiniMaxPlanConfig config,
            boolean refresh,
            long nowMs,
            long minRefreshIntervalMs) {
        TenantCacheState state = cacheByTenant.get(tenantId);
        if (state == null || !Objects.equals(state.configFingerprint, configFingerprint) || state.lastEntry == null) {
            return null;
        }
        long nextAllowed = state.lastUpstreamCallAtMs + minRefreshIntervalMs;
        if (!refresh && nowMs < state.lastEntry.expiresAtMs) {
            MiniMaxPlanUsageVO cached = state.lastEntry.snapshot.copy();
            cached.setSource(SOURCE_CACHE);
            cached.setThrottled(false);
            cached.setNextRefreshAllowedAt(nextAllowed);
            cached.setPlan(config.getPlanInfo());
            return cached;
        }
        if (refresh && state.lastUpstreamCallAtMs > 0 && (nowMs - state.lastUpstreamCallAtMs) < minRefreshIntervalMs) {
            MiniMaxPlanUsageVO cached = state.lastEntry.snapshot.copy();
            cached.setSource(SOURCE_CACHE);
            cached.setThrottled(true);
            cached.setNextRefreshAllowedAt(nextAllowed);
            cached.setPlan(config.getPlanInfo());
            return cached;
        }
        return null;
    }

    private MiniMaxPlanUsageVO executeLiveFetch(MiniMaxPlanConfig config, long nowMs, long minRefreshIntervalMs) {
        MiniMaxPlanClient.MiniMaxHttpResult httpResult = client.fetch(config.getRemainsUrl(), config.getApiKey());
        MiniMaxPlanUsageVO vo;
        switch (httpResult.getStatus()) {
            case SUCCESS -> vo = parser.parse(
                    httpResult.getHttpStatus(),
                    httpResult.getBody(),
                    config.getUsageSemantics(),
                    config.getDefaultModel(),
                    nowMs);
            case TIMEOUT -> {
                vo = new MiniMaxPlanUsageVO();
                vo.setState(MiniMaxPlanResponseParser.STATE_NETWORK_ERROR);
                vo.setErrorKind(MiniMaxPlanResponseParser.ERROR_TIMEOUT);
                vo.setUpstreamStatusMessage(httpResult.getErrorMessage());
                vo.setModels(new ArrayList<>());
            }
            case NETWORK_ERROR -> {
                vo = new MiniMaxPlanUsageVO();
                vo.setState(MiniMaxPlanResponseParser.STATE_NETWORK_ERROR);
                vo.setErrorKind(MiniMaxPlanResponseParser.ERROR_NETWORK);
                vo.setUpstreamStatusMessage(httpResult.getErrorMessage());
                vo.setModels(new ArrayList<>());
            }
            case INVALID_CONFIG -> {
                vo = new MiniMaxPlanUsageVO();
                vo.setState(MiniMaxPlanResponseParser.STATE_UPSTREAM_ERROR);
                vo.setErrorKind(MiniMaxPlanResponseParser.ERROR_INVALID_CONFIG);
                vo.setUpstreamStatusMessage(httpResult.getErrorMessage());
                vo.setModels(new ArrayList<>());
            }
            default -> {
                vo = new MiniMaxPlanUsageVO();
                vo.setState(MiniMaxPlanResponseParser.STATE_NETWORK_ERROR);
                vo.setErrorKind(MiniMaxPlanResponseParser.ERROR_NETWORK);
                vo.setModels(new ArrayList<>());
            }
        }

        vo.setSource(SOURCE_LIVE);
        applyConfigMetadata(vo, config, nowMs, nowMs + minRefreshIntervalMs);
        vo.setThrottled(false);
        return vo;
    }

    private MiniMaxPlanUsageVO buildStaticVo(
            MiniMaxPlanConfig config,
            String state,
            String errorKind,
            String statusMessage,
            long nowMs) {
        MiniMaxPlanUsageVO vo = new MiniMaxPlanUsageVO();
        vo.setState(state);
        vo.setSource(SOURCE_NONE);
        vo.setErrorKind(errorKind);
        vo.setUpstreamStatusMessage(statusMessage);
        vo.setModels(new ArrayList<>());
        vo.setSummary(null);
        vo.setStale(false);
        vo.setThrottled(false);
        applyConfigMetadata(vo, config, nowMs, nowMs);
        return vo;
    }

    private void applyConfigMetadata(
            MiniMaxPlanUsageVO vo,
            MiniMaxPlanConfig config,
            long fetchedAtMs,
            long nextRefreshAllowedAtMs) {
        vo.setRegion(config.getRegion());
        vo.setEndpointHost(config.getEndpointHost());
        vo.setKeyConfigured(config.isKeyConfigured());
        vo.setKeySource(config.getKeySource());
        vo.setKeyMasked(config.getKeyMasked());
        vo.setUsageSemantics(config.getUsageSemantics().name());
        vo.setPlan(config.getPlanInfo());
        vo.setFetchedAt(fetchedAtMs);
        vo.setCacheTtlSeconds(config.getCacheTtlSeconds());
        vo.setNextRefreshAllowedAt(nextRefreshAllowedAtMs);
    }

    private static boolean isStaleEligibleFailure(String state) {
        return MiniMaxPlanResponseParser.STATE_UPSTREAM_ERROR.equals(state)
                || MiniMaxPlanResponseParser.STATE_NETWORK_ERROR.equals(state);
    }

    private static void applyStaleSnapshot(MiniMaxPlanUsageVO target, MiniMaxPlanUsageVO lastGood) {
        List<MiniMaxModelQuotaVO> models = new ArrayList<>();
        if (lastGood.getModels() != null) {
            for (MiniMaxModelQuotaVO m : lastGood.getModels()) {
                if (m != null) {
                    models.add(m.copy());
                }
            }
        }
        target.setModels(models);
        target.setSummary(lastGood.getSummary() == null ? null : lastGood.getSummary().copy());
        target.setStale(true);
    }

    private static final class TenantCacheState {
        final String configFingerprint;
        volatile CacheEntry lastEntry;
        volatile MiniMaxPlanUsageVO lastGoodSnapshot;
        volatile long lastGoodAtMs;
        volatile long lastUpstreamCallAtMs;

        TenantCacheState(String configFingerprint) {
            this.configFingerprint = configFingerprint;
        }
    }

    private static final class CacheEntry {
        final MiniMaxPlanUsageVO snapshot;
        final long expiresAtMs;

        CacheEntry(MiniMaxPlanUsageVO snapshot, long expiresAtMs) {
            this.snapshot = snapshot;
            this.expiresAtMs = expiresAtMs;
        }
    }
}
