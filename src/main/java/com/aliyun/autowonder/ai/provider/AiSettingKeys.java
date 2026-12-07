package com.aliyun.autowonder.ai.provider;

import com.aliyun.autowonder.json.JSON;

/**
 * Keys and JSON-scalar helpers for workspace-scoped {@code system_setting} group {@code AI}.
 */
public final class AiSettingKeys {

    public static final String GROUP_AI = "AI";

    public static final String PROVIDER = "provider";
    public static final String WIRE_PROTOCOL = "wire_protocol";
    public static final String BASE_URL = "base_url";
    public static final String DEFAULT_MODEL = "default_model";
    public static final String CUSTOM_MODELS = "custom_models";
    public static final String AUTH_MODE = "auth_mode";
    public static final String API_KEY = "api_key";
    public static final String REQUEST_TIMEOUT_SECONDS = "request_timeout_seconds";

    public static final String MINIMAX_PLAN_ENABLED = "minimax_plan_enabled";
    public static final String MINIMAX_PLAN_REGION = "minimax_plan_region";
    public static final String MINIMAX_PLAN_REMAINS_URL = "minimax_plan_remains_url";
    public static final String MINIMAX_PLAN_API_KEY = "minimax_plan_api_key";
    public static final String MINIMAX_PLAN_TIER = "minimax_plan_tier";
    public static final String MINIMAX_PLAN_BILLING_CYCLE = "minimax_plan_billing_cycle";
    public static final String MINIMAX_PLAN_EXPIRES_AT = "minimax_plan_expires_at";
    public static final String MINIMAX_PLAN_USAGE_SEMANTICS = "minimax_plan_usage_semantics";
    public static final String MINIMAX_PLAN_CACHE_TTL_SECONDS = "minimax_plan_cache_ttl_seconds";

    private AiSettingKeys() {
    }

    /**
     * Unwraps a JSON-encoded scalar string (e.g. {@code "\"minimax_cn\""} -> {@code "minimax_cn"}),
     * while accepting raw unquoted values from unit-test mocks seamlessly.
     */
    public static String unwrapJsonScalar(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"") && trimmed.length() >= 2) {
            try {
                Object parsed = JSON.parse(trimmed);
                if (parsed instanceof String text) {
                    return text;
                }
            } catch (RuntimeException ignored) {
                return trimmed;
            }
        }
        return trimmed;
    }

    public static String unwrapNonBlank(String raw) {
        String unwrapped = unwrapJsonScalar(raw);
        if (unwrapped == null || unwrapped.isBlank()) {
            return null;
        }
        return unwrapped.trim();
    }
}
