package com.aliyun.autowonder.ai.provider;

import com.aliyun.autowonder.setting.SystemSettingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Locale;

/**
 * Resolves effective platform AI CLI settings for a workspace using the precedence:
 * workspace {@code system_setting} group {@code AI} > {@code autowonder.ai.*} properties > {@link ModelProviderPreset} defaults.
 */
@Service
public class PlatformAiSettingsResolver {

    private static final Logger log = LoggerFactory.getLogger(PlatformAiSettingsResolver.class);

    private final SystemSettingService systemSettingService;
    private final int ymlTimeoutSeconds;
    private final String ymlAnthropicApiKey;
    private final String ymlAnthropicAuthToken;
    private final String ymlAnthropicBaseUrl;
    private final String ymlAnthropicModel;

    @Autowired
    public PlatformAiSettingsResolver(
            @Autowired(required = false) SystemSettingService systemSettingService,
            @Value("${autowonder.ai.cli-timeout-sec:300}") int ymlTimeoutSeconds,
            @Value("${autowonder.ai.anthropic-api-key:}") String ymlAnthropicApiKey,
            @Value("${autowonder.ai.anthropic-auth-token:}") String ymlAnthropicAuthToken,
            @Value("${autowonder.ai.anthropic-base-url:}") String ymlAnthropicBaseUrl,
            @Value("${autowonder.ai.anthropic-model:}") String ymlAnthropicModel) {
        this.systemSettingService = systemSettingService;
        this.ymlTimeoutSeconds = ymlTimeoutSeconds;
        this.ymlAnthropicApiKey = ymlAnthropicApiKey;
        this.ymlAnthropicAuthToken = ymlAnthropicAuthToken;
        this.ymlAnthropicBaseUrl = ymlAnthropicBaseUrl;
        this.ymlAnthropicModel = ymlAnthropicModel;
    }

    public PlatformAiSettings resolve(long tenantId) {
        String rawProvider = readDb(tenantId, AiSettingKeys.PROVIDER);
        ModelProviderPreset dbProvider = ModelProviderPreset.forId(rawProvider);
        String dbWireProtocol = normalizeLower(readDb(tenantId, AiSettingKeys.WIRE_PROTOCOL));
        String dbBaseUrl = readDb(tenantId, AiSettingKeys.BASE_URL);
        String dbModel = readDb(tenantId, AiSettingKeys.DEFAULT_MODEL);
        String dbAuthMode = normalizeLower(readDb(tenantId, AiSettingKeys.AUTH_MODE));
        String dbApiKey = readDb(tenantId, AiSettingKeys.API_KEY);
        Integer dbTimeout = parseTimeout(readDb(tenantId, AiSettingKeys.REQUEST_TIMEOUT_SECONDS));

        int timeoutSeconds = dbTimeout != null ? dbTimeout : ymlTimeoutSeconds;

        String effectiveWireProtocol = resolveWireProtocol(dbProvider, dbWireProtocol);
        String effectiveBaseUrl = resolveBaseUrl(tenantId, dbProvider, effectiveWireProtocol, dbBaseUrl);
        String effectiveModel = resolveModel(dbProvider, dbModel);
        String effectiveAuthMode = resolveAuthMode(dbProvider, dbAuthMode);
        String effectiveCredential = resolveCredential(effectiveAuthMode, dbApiKey);

        String providerId = dbProvider != null ? dbProvider.id() : ModelProviderPreset.MINIMAX_CN.id();
        return new PlatformAiSettings(
                providerId,
                effectiveWireProtocol,
                effectiveBaseUrl,
                effectiveModel,
                effectiveAuthMode,
                effectiveCredential,
                timeoutSeconds
        );
    }

    private String resolveWireProtocol(ModelProviderPreset dbProvider, String dbWireProtocol) {
        if (dbWireProtocol != null) {
            if (dbProvider == null || dbProvider.supportsWireProtocol(dbWireProtocol)) {
                return dbWireProtocol;
            }
            return dbProvider.defaultWireProtocol();
        }
        return dbProvider != null ? dbProvider.defaultWireProtocol() : "anthropic";
    }

    private String resolveBaseUrl(long tenantId, ModelProviderPreset dbProvider,
            String effectiveWireProtocol, String dbBaseUrl) {
        String ymlBase = nonBlank(ymlAnthropicBaseUrl);
        if (dbProvider == null) {
            if (dbBaseUrl != null) {
                return dbBaseUrl;
            }
            return ymlBase != null ? ymlBase : ModelProviderPreset.MINIMAX_CN.anthropicBaseUrl();
        }
        // CliExecutor drives the Claude CLI over the Anthropic wire protocol.
        if ("anthropic".equals(effectiveWireProtocol)) {
            if (dbBaseUrl != null) {
                return dbBaseUrl;
            }
            if (dbProvider.anthropicBaseUrl() != null) {
                return dbProvider.anthropicBaseUrl();
            }
            return ymlBase;
        }
        // DB selected openai wire protocol: dual-protocol presets still supply their Anthropic endpoint.
        if (dbProvider.supportsWireProtocol("anthropic") && dbProvider.anthropicBaseUrl() != null) {
            return dbProvider.anthropicBaseUrl();
        }
        log.info("Platform AI provider={} uses openai wire protocol without an Anthropic endpoint; "
                + "falling back to yml anthropic-base-url for tenantId={}", dbProvider.id(), tenantId);
        return ymlBase;
    }

    private String resolveModel(ModelProviderPreset dbProvider, String dbModel) {
        if (dbModel != null) {
            return dbModel;
        }
        String ymlModel = nonBlank(ymlAnthropicModel);
        if (dbProvider == null) {
            return ymlModel != null ? ymlModel : ModelProviderPreset.MINIMAX_CN.defaultModel();
        }
        if (dbProvider.defaultModel() != null) {
            return dbProvider.defaultModel();
        }
        return ymlModel != null ? ymlModel : ModelProviderPreset.MINIMAX_CN.defaultModel();
    }

    private String resolveAuthMode(ModelProviderPreset dbProvider, String dbAuthMode) {
        if ("api_key".equals(dbAuthMode) || "auth_token".equals(dbAuthMode)) {
            return dbAuthMode;
        }
        if (dbProvider != null) {
            return dbProvider.defaultAuthMode();
        }
        if (nonBlank(ymlAnthropicAuthToken) != null) {
            return "auth_token";
        }
        if (nonBlank(ymlAnthropicApiKey) != null) {
            return "api_key";
        }
        return "auth_token";
    }

    private String resolveCredential(String effectiveAuthMode, String dbApiKey) {
        if (dbApiKey != null) {
            return dbApiKey;
        }
        if ("api_key".equals(effectiveAuthMode)) {
            String key = nonBlank(ymlAnthropicApiKey);
            return key != null ? key : nonBlankOrEmpty(ymlAnthropicAuthToken);
        }
        String token = nonBlank(ymlAnthropicAuthToken);
        return token != null ? token : nonBlankOrEmpty(ymlAnthropicApiKey);
    }

    private String readDb(long tenantId, String key) {
        if (systemSettingService == null || tenantId <= 0) {
            return null;
        }
        try {
            return AiSettingKeys.unwrapNonBlank(systemSettingService.getDecryptedValue(AiSettingKeys.GROUP_AI, key, tenantId));
        } catch (RuntimeException e) {
            log.info("Failed to read AI setting key={} tenantId={}, using fallback", key, tenantId, e);
            return null;
        }
    }

    private static Integer parseTimeout(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            int parsed = Integer.parseInt(raw.trim());
            return parsed >= 30 && parsed <= 3600 ? parsed : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String normalizeLower(String value) {
        return value == null ? null : value.trim().toLowerCase(Locale.ROOT);
    }

    private static String nonBlank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String nonBlankOrEmpty(String value) {
        String nb = nonBlank(value);
        return nb == null ? "" : nb;
    }
}
