package com.aliyun.autowonder.aiusage.minimax;

import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxPlanInfoVO;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class MiniMaxPlanConfig {

    public enum UsageSemantics {
        REMAINING,
        CONSUMED
    }

    private final boolean enabled;
    private final String region;
    private final String remainsUrl;
    private final String endpointHost;
    private final boolean keyConfigured;
    private final String keySource;
    private final String apiKey;
    private final String keyMasked;
    private final UsageSemantics usageSemantics;
    private final int cacheTtlSeconds;
    private final String defaultModel;
    private final MiniMaxPlanInfoVO planInfo;
    private final boolean configInvalid;
    private final String configErrorMessage;

    public MiniMaxPlanConfig(
            boolean enabled,
            String region,
            String remainsUrl,
            String endpointHost,
            boolean keyConfigured,
            String keySource,
            String apiKey,
            String keyMasked,
            UsageSemantics usageSemantics,
            int cacheTtlSeconds,
            String defaultModel,
            MiniMaxPlanInfoVO planInfo,
            boolean configInvalid,
            String configErrorMessage) {
        this.enabled = enabled;
        this.region = region;
        this.remainsUrl = remainsUrl;
        this.endpointHost = endpointHost;
        this.keyConfigured = keyConfigured;
        this.keySource = keySource;
        this.apiKey = apiKey;
        this.keyMasked = keyMasked;
        this.usageSemantics = usageSemantics == null ? UsageSemantics.REMAINING : usageSemantics;
        this.cacheTtlSeconds = cacheTtlSeconds;
        this.defaultModel = defaultModel;
        this.planInfo = planInfo == null ? new MiniMaxPlanInfoVO() : planInfo.copy();
        this.configInvalid = configInvalid;
        this.configErrorMessage = configErrorMessage;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String getRegion() {
        return region;
    }

    public String getRemainsUrl() {
        return remainsUrl;
    }

    public String getEndpointHost() {
        return endpointHost;
    }

    public boolean isKeyConfigured() {
        return keyConfigured;
    }

    public String getKeySource() {
        return keySource;
    }

    public String getApiKey() {
        return apiKey;
    }

    public String getKeyMasked() {
        return keyMasked;
    }

    public UsageSemantics getUsageSemantics() {
        return usageSemantics;
    }

    public int getCacheTtlSeconds() {
        return cacheTtlSeconds;
    }

    public String getDefaultModel() {
        return defaultModel;
    }

    public MiniMaxPlanInfoVO getPlanInfo() {
        return planInfo.copy();
    }

    public boolean isConfigInvalid() {
        return configInvalid;
    }

    public String getConfigErrorMessage() {
        return configErrorMessage;
    }

    public String cacheFingerprint() {
        String raw = safe(region)
                + "|" + safe(remainsUrl)
                + "|" + safe(apiKey)
                + "|" + usageSemantics.name();
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    @Override
    public String toString() {
        return "MiniMaxPlanConfig{"
                + "enabled=" + enabled
                + ", region='" + region + '\''
                + ", endpointHost='" + endpointHost + '\''
                + ", keyConfigured=" + keyConfigured
                + ", keySource='" + keySource + '\''
                + ", keyMasked='" + keyMasked + '\''
                + ", usageSemantics=" + usageSemantics
                + ", cacheTtlSeconds=" + cacheTtlSeconds
                + ", configInvalid=" + configInvalid
                + '}';
    }
}
