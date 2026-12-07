package com.aliyun.autowonder.aiusage.minimax;

import com.aliyun.autowonder.aiusage.minimax.MiniMaxPlanConfig.UsageSemantics;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxPlanInfoVO;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxPlanTestRequest;
import com.aliyun.autowonder.common.error.BizException;
import com.aliyun.autowonder.common.error.ErrorCode;
import com.aliyun.autowonder.setting.SystemSettingService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

@Component
public class MiniMaxPlanConfigResolver {

    private static final Logger log = LoggerFactory.getLogger(MiniMaxPlanConfigResolver.class);

    public static final String SETTING_GROUP_AI = "AI";
    public static final String KEY_PROVIDER = "provider";
    public static final String KEY_DEFAULT_MODEL = "default_model";
    public static final String KEY_API_KEY = "api_key";
    public static final String KEY_MINIMAX_PLAN_ENABLED = "minimax_plan_enabled";
    public static final String KEY_MINIMAX_PLAN_REGION = "minimax_plan_region";
    public static final String KEY_MINIMAX_PLAN_REMAINS_URL = "minimax_plan_remains_url";
    public static final String KEY_MINIMAX_PLAN_API_KEY = "minimax_plan_api_key";
    public static final String KEY_MINIMAX_PLAN_TIER = "minimax_plan_tier";
    public static final String KEY_MINIMAX_PLAN_BILLING_CYCLE = "minimax_plan_billing_cycle";
    public static final String KEY_MINIMAX_PLAN_EXPIRES_AT = "minimax_plan_expires_at";
    public static final String KEY_MINIMAX_PLAN_USAGE_SEMANTICS = "minimax_plan_usage_semantics";
    public static final String KEY_MINIMAX_PLAN_CACHE_TTL_SECONDS = "minimax_plan_cache_ttl_seconds";

    public static final String REGION_CN = "cn";
    public static final String REGION_GLOBAL = "global";
    public static final String REGION_CUSTOM = "custom";

    public static final String KEY_SOURCE_PLAN_SETTING = "PLAN_SETTING";
    public static final String KEY_SOURCE_AI_SETTING = "AI_SETTING";
    public static final String KEY_SOURCE_SERVER_PROPERTY = "SERVER_PROPERTY";
    public static final String KEY_SOURCE_ENV_MINIMAX_API_KEY = "ENV_MINIMAX_API_KEY";
    public static final String KEY_SOURCE_ENV_ANTHROPIC_AUTH_TOKEN = "ENV_ANTHROPIC_AUTH_TOKEN";
    public static final String KEY_SOURCE_NONE = "NONE";

    public static final String BILLING_CYCLE_MONTHLY = "MONTHLY";
    public static final String BILLING_CYCLE_YEARLY = "YEARLY";

    private static final Set<String> VALID_REGIONS = Set.of(REGION_CN, REGION_GLOBAL, REGION_CUSTOM);
    private static final Set<String> MINIMAX_PROVIDERS = Set.of("minimax_cn", "minimax_global");
    private static final Pattern IPV4_LOOPBACK_PATTERN = Pattern.compile("^127(?:\\.(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$");
    private static final Pattern DATE_PATTERN = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");
    private static final int MIN_CACHE_TTL_SECONDS = 15;
    private static final int MAX_CACHE_TTL_SECONDS = 600;
    private static final int DEFAULT_CACHE_TTL_SECONDS = 60;
    private static final int MAX_URL_LENGTH = 512;
    private static final int MAX_TIER_LENGTH = 64;

    private final SystemSettingService systemSettingService;
    private final MiniMaxPlanProperties properties;
    private final String aiAnthropicBaseUrl;
    private final Function<String, String> envLookup;
    private final Clock clock;
    private final ObjectMapper objectMapper;

    @Autowired
    public MiniMaxPlanConfigResolver(
            SystemSettingService systemSettingService,
            MiniMaxPlanProperties properties,
            @Value("${autowonder.ai.anthropic-base-url:}") String aiAnthropicBaseUrl) {
        this(systemSettingService, properties, aiAnthropicBaseUrl, System::getenv, Clock.systemDefaultZone());
    }

    public MiniMaxPlanConfigResolver(
            SystemSettingService systemSettingService,
            MiniMaxPlanProperties properties,
            String aiAnthropicBaseUrl,
            Function<String, String> envLookup,
            Clock clock) {
        this.systemSettingService = systemSettingService;
        this.properties = properties;
        this.aiAnthropicBaseUrl = aiAnthropicBaseUrl == null ? "" : aiAnthropicBaseUrl.trim();
        this.envLookup = envLookup == null ? System::getenv : envLookup;
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
        this.objectMapper = new ObjectMapper();
    }

    public MiniMaxPlanConfig resolve(long tenantId) {
        String provider = normalizeLower(readScalarSetting(tenantId, KEY_PROVIDER));
        boolean isMiniMaxProvider = provider != null && MINIMAX_PROVIDERS.contains(provider);
        String defaultModel = readScalarSetting(tenantId, KEY_DEFAULT_MODEL);

        ResolvedKey resolvedKey = resolveApiKey(tenantId, isMiniMaxProvider);

        String enabledRaw = readScalarSetting(tenantId, KEY_MINIMAX_PLAN_ENABLED);
        boolean enabled;
        if ("true".equalsIgnoreCase(enabledRaw)) {
            enabled = true;
        } else if ("false".equalsIgnoreCase(enabledRaw)) {
            enabled = false;
        } else {
            enabled = isMiniMaxProvider || resolvedKey.configured || properties.isMockEnabled();
        }

        String rawRegion = normalizeLower(readScalarSetting(tenantId, KEY_MINIMAX_PLAN_REGION));
        boolean configInvalid = false;
        String configError = null;
        String region;
        if (rawRegion == null) {
            region = "minimax_global".equals(provider) ? REGION_GLOBAL : REGION_CN;
        } else if (VALID_REGIONS.contains(rawRegion)) {
            region = rawRegion;
        } else {
            region = rawRegion;
            configInvalid = true;
            configError = "Invalid MiniMax Plan region: " + rawRegion;
        }

        String remainsUrl = null;
        String endpointHost = null;
        if (!configInvalid) {
            remainsUrl = resolveUrlForRegion(region, readScalarSetting(tenantId, KEY_MINIMAX_PLAN_REMAINS_URL));
            UrlCheck urlCheck = validateRemainsUrl(remainsUrl, properties.isAllowInsecureHttp());
            if (!urlCheck.valid) {
                configInvalid = true;
                configError = urlCheck.error;
            } else {
                remainsUrl = urlCheck.normalizedUrl;
                endpointHost = urlCheck.host;
            }
        }

        String semanticsRaw = normalizeLower(readScalarSetting(tenantId, KEY_MINIMAX_PLAN_USAGE_SEMANTICS));
        UsageSemantics usageSemantics = UsageSemantics.REMAINING;
        if (semanticsRaw != null) {
            if ("consumed".equals(semanticsRaw)) {
                usageSemantics = UsageSemantics.CONSUMED;
            } else if ("remaining".equals(semanticsRaw)) {
                usageSemantics = UsageSemantics.REMAINING;
            } else if (!configInvalid) {
                configInvalid = true;
                configError = "Invalid MiniMax Plan usage semantics: " + semanticsRaw;
            }
        }

        int cacheTtlSeconds = resolveCacheTtlSeconds(readScalarSetting(tenantId, KEY_MINIMAX_PLAN_CACHE_TTL_SECONDS));
        MiniMaxPlanInfoVO planInfo = buildPlanInfo(
                readScalarSetting(tenantId, KEY_MINIMAX_PLAN_TIER),
                readScalarSetting(tenantId, KEY_MINIMAX_PLAN_BILLING_CYCLE),
                readScalarSetting(tenantId, KEY_MINIMAX_PLAN_EXPIRES_AT));

        return new MiniMaxPlanConfig(
                enabled,
                region,
                remainsUrl,
                endpointHost,
                resolvedKey.configured,
                resolvedKey.source,
                resolvedKey.apiKey,
                resolvedKey.masked,
                usageSemantics,
                cacheTtlSeconds,
                defaultModel,
                planInfo,
                configInvalid,
                configError);
    }

    public MiniMaxPlanConfig resolveForTest(long tenantId, MiniMaxPlanTestRequest request) {
        MiniMaxPlanConfig base = resolve(tenantId);
        if (request == null) {
            if (base.isConfigInvalid()) {
                throw new BizException(ErrorCode.PARAM_INVALID);
            }
            return base;
        }

        String region = base.getRegion();
        if (isNonBlank(request.getRegion())) {
            String candidateRegion = request.getRegion().trim().toLowerCase(Locale.ROOT);
            if (!VALID_REGIONS.contains(candidateRegion)) {
                throw new BizException(ErrorCode.PARAM_INVALID);
            }
            region = candidateRegion;
        } else if (!VALID_REGIONS.contains(region)) {
            throw new BizException(ErrorCode.PARAM_INVALID);
        }

        UsageSemantics semantics = base.getUsageSemantics();
        if (isNonBlank(request.getUsageSemantics())) {
            String candidateSemantics = request.getUsageSemantics().trim().toLowerCase(Locale.ROOT);
            if ("remaining".equals(candidateSemantics)) {
                semantics = UsageSemantics.REMAINING;
            } else if ("consumed".equals(candidateSemantics)) {
                semantics = UsageSemantics.CONSUMED;
            } else {
                throw new BizException(ErrorCode.PARAM_INVALID);
            }
        }

        String explicitUrl = isNonBlank(request.getRemainsUrl()) ? request.getRemainsUrl().trim() : null;
        if (explicitUrl != null) {
            UrlCheck explicitCheck = validateRemainsUrl(explicitUrl, properties.isAllowInsecureHttp());
            if (!explicitCheck.valid) {
                throw new BizException(ErrorCode.PARAM_INVALID);
            }
        }

        String storedCustomUrl = REGION_CUSTOM.equals(region)
                ? readScalarSetting(tenantId, KEY_MINIMAX_PLAN_REMAINS_URL)
                : null;
        String candidateUrl = resolveUrlForRegion(region, explicitUrl != null ? explicitUrl : storedCustomUrl);
        UrlCheck urlCheck = validateRemainsUrl(candidateUrl, properties.isAllowInsecureHttp());
        if (!urlCheck.valid) {
            throw new BizException(ErrorCode.PARAM_INVALID);
        }

        boolean keyConfigured = base.isKeyConfigured();
        String keySource = base.getKeySource();
        String apiKey = base.getApiKey();
        String keyMasked = base.getKeyMasked();
        if (isNonBlank(request.getApiKey())) {
            apiKey = request.getApiKey().trim();
            keyConfigured = true;
            keySource = KEY_SOURCE_PLAN_SETTING;
            keyMasked = maskKey(apiKey);
        }

        return new MiniMaxPlanConfig(
                true,
                region,
                urlCheck.normalizedUrl,
                urlCheck.host,
                keyConfigured,
                keySource,
                apiKey,
                keyMasked,
                semantics,
                base.getCacheTtlSeconds(),
                base.getDefaultModel(),
                base.getPlanInfo(),
                false,
                null);
    }

    private ResolvedKey resolveApiKey(long tenantId, boolean isMiniMaxProvider) {
        String planKey = readSecretSetting(tenantId, KEY_MINIMAX_PLAN_API_KEY);
        if (isNonBlank(planKey)) {
            return ResolvedKey.of(planKey, KEY_SOURCE_PLAN_SETTING);
        }

        if (isMiniMaxProvider) {
            String aiKey = readSecretSetting(tenantId, KEY_API_KEY);
            if (isNonBlank(aiKey)) {
                return ResolvedKey.of(aiKey, KEY_SOURCE_AI_SETTING);
            }
        }

        String propKey = trimToNull(properties.getApiKey());
        if (isNonBlank(propKey)) {
            return ResolvedKey.of(propKey, KEY_SOURCE_SERVER_PROPERTY);
        }

        String envMiniMaxKey = trimToNull(envLookup.apply("MINIMAX_API_KEY"));
        if (isNonBlank(envMiniMaxKey)) {
            return ResolvedKey.of(envMiniMaxKey, KEY_SOURCE_ENV_MINIMAX_API_KEY);
        }

        if (isMiniMaxAnthropicBaseUrl()) {
            String envAnthropicToken = trimToNull(envLookup.apply("ANTHROPIC_AUTH_TOKEN"));
            if (isNonBlank(envAnthropicToken)) {
                return ResolvedKey.of(envAnthropicToken, KEY_SOURCE_ENV_ANTHROPIC_AUTH_TOKEN);
            }
        }

        return ResolvedKey.none();
    }

    private boolean isMiniMaxAnthropicBaseUrl() {
        return hostContainsMiniMax(aiAnthropicBaseUrl)
                || hostContainsMiniMax(trimToNull(envLookup.apply("ANTHROPIC_BASE_URL")));
    }

    static boolean hostContainsMiniMax(String url) {
        if (!isNonBlank(url)) {
            return false;
        }
        try {
            URI uri = URI.create(url.trim());
            String host = uri.getHost();
            return host != null && host.toLowerCase(Locale.ROOT).contains("minimax");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private String resolveUrlForRegion(String region, String customUrl) {
        if (REGION_CN.equals(region)) {
            return trimToNull(properties.getCnRemainsUrl());
        }
        if (REGION_GLOBAL.equals(region)) {
            return trimToNull(properties.getGlobalRemainsUrl());
        }
        if (REGION_CUSTOM.equals(region)) {
            return trimToNull(customUrl);
        }
        return null;
    }

    public static UrlCheck validateRemainsUrl(String rawUrl, boolean allowInsecureHttp) {
        if (!isNonBlank(rawUrl)) {
            return UrlCheck.invalid("MiniMax Plan remains URL is blank");
        }
        String trimmed = rawUrl.trim();
        if (trimmed.length() > MAX_URL_LENGTH) {
            return UrlCheck.invalid("MiniMax Plan remains URL exceeds maximum length");
        }
        final URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException e) {
            return UrlCheck.invalid("MiniMax Plan remains URL is malformed");
        }
        String scheme = uri.getScheme();
        if (scheme == null) {
            return UrlCheck.invalid("MiniMax Plan remains URL scheme is missing");
        }
        String lowerScheme = scheme.toLowerCase(Locale.ROOT);
        if (!"https".equals(lowerScheme) && !"http".equals(lowerScheme)) {
            return UrlCheck.invalid("MiniMax Plan remains URL must use http or https");
        }
        if (uri.getRawUserInfo() != null) {
            return UrlCheck.invalid("MiniMax Plan remains URL must not contain credentials");
        }
        String host = uri.getHost();
        if (!isNonBlank(host)) {
            return UrlCheck.invalid("MiniMax Plan remains URL host is missing");
        }
        if ("http".equals(lowerScheme) && !allowInsecureHttp && !isLoopbackHost(host)) {
            return UrlCheck.invalid("Insecure HTTP is only allowed for loopback hosts");
        }
        return UrlCheck.valid(trimmed, host);
    }

    public static boolean isLoopbackHost(String host) {
        if (!isNonBlank(host)) {
            return false;
        }
        String normalized = host.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("[") && normalized.endsWith("]")) {
            normalized = normalized.substring(1, normalized.length() - 1);
        }
        return "localhost".equals(normalized)
                || "::1".equals(normalized)
                || "0:0:0:0:0:0:0:1".equals(normalized)
                || IPV4_LOOPBACK_PATTERN.matcher(normalized).matches();
    }

    public static String maskKey(String rawKey) {
        if (!isNonBlank(rawKey)) {
            return null;
        }
        String trimmed = rawKey.trim();
        int len = trimmed.length();
        if (len <= 4) {
            return "********";
        }
        if (len <= 8) {
            return trimmed.substring(0, 2) + "****" + trimmed.substring(len - 2);
        }
        return trimmed.substring(0, 4) + "****" + trimmed.substring(len - 4);
    }

    String unwrapJsonScalar(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || "null".equalsIgnoreCase(trimmed)) {
            return null;
        }
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"") && trimmed.length() >= 2) {
            try {
                String decoded = objectMapper.readValue(trimmed, String.class);
                return trimToNull(decoded);
            } catch (Exception e) {
                log.debug("MiniMax setting value looked quoted but failed JSON string decode; falling back to trimmed raw value");
                return trimToNull(trimmed.substring(1, trimmed.length() - 1));
            }
        }
        return trimmed;
    }

    private String readScalarSetting(long tenantId, String key) {
        try {
            return unwrapJsonScalar(systemSettingService.getDecryptedValue(SETTING_GROUP_AI, key, tenantId));
        } catch (RuntimeException e) {
            log.info("Unable to read AI setting key={} for tenant={}: {}", key, tenantId, e.getClass().getSimpleName());
            return null;
        }
    }

    private String readSecretSetting(long tenantId, String key) {
        try {
            return trimToNull(systemSettingService.getDecryptedValue(SETTING_GROUP_AI, key, tenantId));
        } catch (RuntimeException e) {
            log.info("Unable to decrypt AI secret key={} for tenant={}: {}", key, tenantId, e.getClass().getSimpleName());
            return null;
        }
    }

    private int resolveCacheTtlSeconds(String raw) {
        if (!isNonBlank(raw)) {
            return DEFAULT_CACHE_TTL_SECONDS;
        }
        try {
            int parsed = Integer.parseInt(raw.trim());
            if (parsed < MIN_CACHE_TTL_SECONDS) {
                return MIN_CACHE_TTL_SECONDS;
            }
            if (parsed > MAX_CACHE_TTL_SECONDS) {
                return MAX_CACHE_TTL_SECONDS;
            }
            return parsed;
        } catch (NumberFormatException e) {
            return DEFAULT_CACHE_TTL_SECONDS;
        }
    }

    private MiniMaxPlanInfoVO buildPlanInfo(String rawTier, String rawCycle, String rawExpiresAt) {
        MiniMaxPlanInfoVO info = new MiniMaxPlanInfoVO();
        String tier = rawTier == null ? "" : rawTier.trim();
        if (tier.length() > MAX_TIER_LENGTH) {
            tier = tier.substring(0, MAX_TIER_LENGTH);
        }
        info.setTierName(tier);

        String cycle = rawCycle == null ? "" : rawCycle.trim().toUpperCase(Locale.ROOT);
        info.setBillingCycle(BILLING_CYCLE_YEARLY.equals(cycle) ? BILLING_CYCLE_YEARLY : BILLING_CYCLE_MONTHLY);

        String expiresAt = rawExpiresAt == null ? "" : rawExpiresAt.trim();
        if (DATE_PATTERN.matcher(expiresAt).matches()) {
            try {
                LocalDate expiryDate = LocalDate.parse(expiresAt);
                LocalDate today = LocalDate.now(clock);
                info.setExpiresAt(expiresAt);
                info.setDaysUntilExpiry((int) ChronoUnit.DAYS.between(today, expiryDate));
            } catch (DateTimeParseException e) {
                info.setExpiresAt("");
                info.setDaysUntilExpiry(null);
            }
        } else {
            info.setExpiresAt("");
            info.setDaysUntilExpiry(null);
        }
        return info;
    }

    private static String normalizeLower(String value) {
        String trimmed = trimToNull(value);
        return trimmed == null ? null : trimmed.toLowerCase(Locale.ROOT);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean isNonBlank(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static final class ResolvedKey {
        final boolean configured;
        final String apiKey;
        final String source;
        final String masked;

        private ResolvedKey(boolean configured, String apiKey, String source, String masked) {
            this.configured = configured;
            this.apiKey = apiKey;
            this.source = source;
            this.masked = masked;
        }

        static ResolvedKey of(String apiKey, String source) {
            String trimmed = apiKey.trim();
            return new ResolvedKey(true, trimmed, source, maskKey(trimmed));
        }

        static ResolvedKey none() {
            return new ResolvedKey(false, null, KEY_SOURCE_NONE, null);
        }
    }

    public static final class UrlCheck {
        public final boolean valid;
        public final String normalizedUrl;
        public final String host;
        public final String error;

        private UrlCheck(boolean valid, String normalizedUrl, String host, String error) {
            this.valid = valid;
            this.normalizedUrl = normalizedUrl;
            this.host = host;
            this.error = error;
        }

        static UrlCheck valid(String normalizedUrl, String host) {
            return new UrlCheck(true, normalizedUrl, host, null);
        }

        static UrlCheck invalid(String error) {
            return new UrlCheck(false, null, null, error);
        }
    }
}
