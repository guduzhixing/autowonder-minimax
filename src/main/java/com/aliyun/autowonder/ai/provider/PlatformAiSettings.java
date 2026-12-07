package com.aliyun.autowonder.ai.provider;

/**
 * Effective platform AI execution settings resolved for a workspace.
 */
public record PlatformAiSettings(
        String provider,
        String wireProtocol,
        String baseUrl,
        String model,
        String authMode,
        String credential,
        int timeoutSeconds) {
}
