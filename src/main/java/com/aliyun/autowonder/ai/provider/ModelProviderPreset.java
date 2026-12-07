package com.aliyun.autowonder.ai.provider;

import com.aliyun.autowonder.executor.dto.ModelProviderPresetVO;
import com.aliyun.autowonder.executor.dto.SelectOptionVO;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Built-in catalog of supported AI model provider presets, their compatible wire protocols,
 * canonical endpoints, suggested models, and credential environment variables.
 */
public enum ModelProviderPreset {
    MINIMAX_CN(
            "minimax_cn",
            "MiniMax (China)",
            List.of("anthropic", "openai"),
            "anthropic",
            "https://api.minimaxi.com/anthropic",
            "https://api.minimaxi.com/v1",
            "MiniMax-M4",
            List.of("MiniMax-M4", "MiniMax-M3.1-Flash", "MiniMax-M2.7", "MiniMax-M2.7-highspeed",
                    "MiniMax-M2.5", "MiniMax-M2.5-highspeed", "MiniMax-M2.1"),
            "auth_token",
            false,
            true
    ),
    MINIMAX_GLOBAL(
            "minimax_global",
            "MiniMax (Global)",
            List.of("anthropic", "openai"),
            "anthropic",
            "https://api.minimax.io/anthropic",
            "https://api.minimax.io/v1",
            "MiniMax-M4",
            List.of("MiniMax-M4", "MiniMax-M3.1-Flash", "MiniMax-M2.7", "MiniMax-M2.7-highspeed",
                    "MiniMax-M2.5", "MiniMax-M2.5-highspeed", "MiniMax-M2.1"),
            "auth_token",
            false,
            true
    ),
    ANTHROPIC(
            "anthropic",
            "Anthropic",
            List.of("anthropic"),
            "anthropic",
            "https://api.anthropic.com",
            null,
            "claude-sonnet-4-5",
            List.of("claude-sonnet-4-5", "claude-opus-4-1", "claude-haiku-4-5"),
            "api_key",
            false,
            false
    ),
    OPENAI(
            "openai",
            "OpenAI",
            List.of("openai"),
            "openai",
            null,
            "https://api.openai.com/v1",
            "gpt-5-codex",
            List.of("gpt-5-codex", "gpt-5", "gpt-5-mini"),
            "api_key",
            false,
            false
    ),
    CUSTOM(
            "custom",
            "Custom",
            List.of("anthropic", "openai"),
            "anthropic",
            null,
            null,
            null,
            List.of(),
            "auth_token",
            true,
            false
    );

    public static final Pattern MODEL_ID_PATTERN = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._:/@+-]{0,127}$");
    public static final int MAX_BASE_URL_LENGTH = 512;

    private final String id;
    private final String label;
    private final List<String> wireProtocols;
    private final String defaultWireProtocol;
    private final String anthropicBaseUrl;
    private final String openaiBaseUrl;
    private final String defaultModel;
    private final List<String> suggestedModels;
    private final String defaultAuthMode;
    private final boolean requiresBaseUrl;
    private final boolean supportsPlanUsage;

    ModelProviderPreset(String id, String label, List<String> wireProtocols, String defaultWireProtocol,
            String anthropicBaseUrl, String openaiBaseUrl, String defaultModel,
            List<String> suggestedModels, String defaultAuthMode,
            boolean requiresBaseUrl, boolean supportsPlanUsage) {
        this.id = id;
        this.label = label;
        this.wireProtocols = List.copyOf(wireProtocols);
        this.defaultWireProtocol = defaultWireProtocol;
        this.anthropicBaseUrl = anthropicBaseUrl;
        this.openaiBaseUrl = openaiBaseUrl;
        this.defaultModel = defaultModel;
        this.suggestedModels = List.copyOf(suggestedModels);
        this.defaultAuthMode = defaultAuthMode;
        this.requiresBaseUrl = requiresBaseUrl;
        this.supportsPlanUsage = supportsPlanUsage;
    }

    public String id() { return id; }
    public String label() { return label; }
    public List<String> wireProtocols() { return wireProtocols; }
    public String defaultWireProtocol() { return defaultWireProtocol; }
    public String anthropicBaseUrl() { return anthropicBaseUrl; }
    public String openaiBaseUrl() { return openaiBaseUrl; }
    public String defaultModel() { return defaultModel; }
    public List<String> suggestedModels() { return suggestedModels; }
    public String defaultAuthMode() { return defaultAuthMode; }
    public boolean requiresBaseUrl() { return requiresBaseUrl; }
    public boolean supportsPlanUsage() { return supportsPlanUsage; }

    public boolean supportsWireProtocol(String protocol) {
        return protocol != null && wireProtocols.contains(protocol.trim().toLowerCase(Locale.ROOT));
    }

    public String baseUrlFor(String protocol) {
        if (protocol == null) {
            return null;
        }
        String normalized = protocol.trim().toLowerCase(Locale.ROOT);
        if ("anthropic".equals(normalized)) {
            return anthropicBaseUrl;
        }
        if ("openai".equals(normalized)) {
            return openaiBaseUrl;
        }
        return null;
    }

    public List<SelectOptionVO> suggestedModelOptions() {
        return suggestedModels.stream()
                .map(model -> SelectOptionVO.of(model, model))
                .toList();
    }

    public Map<String, String> credentialEnvVars() {
        Map<String, String> vars = new LinkedHashMap<>();
        if (wireProtocols.contains("anthropic")) {
            vars.put("anthropic", "api_key".equals(defaultAuthMode) ? "ANTHROPIC_API_KEY" : "ANTHROPIC_AUTH_TOKEN");
        }
        if (wireProtocols.contains("openai")) {
            vars.put("openai", "OPENAI_API_KEY");
        }
        return Map.copyOf(vars);
    }

    public ModelProviderPresetVO toVO() {
        return new ModelProviderPresetVO(
                id,
                label,
                wireProtocols,
                defaultWireProtocol,
                anthropicBaseUrl,
                openaiBaseUrl,
                defaultModel,
                suggestedModelOptions(),
                credentialEnvVars(),
                requiresBaseUrl,
                supportsPlanUsage
        );
    }

    public static ModelProviderPreset forId(String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        String normalized = id.trim().toLowerCase(Locale.ROOT);
        for (ModelProviderPreset preset : values()) {
            if (preset.id.equals(normalized)) {
                return preset;
            }
        }
        return null;
    }

    public static List<String> ids() {
        return Arrays.stream(values()).map(ModelProviderPreset::id).toList();
    }

    public static List<ModelProviderPresetVO> allVOs() {
        return Arrays.stream(values()).map(ModelProviderPreset::toVO).toList();
    }

    public static boolean isValidModelId(String model) {
        return model != null && MODEL_ID_PATTERN.matcher(model).matches();
    }

    public static boolean isValidHttpUrl(String url) {
        if (url == null || url.isBlank() || url.length() > MAX_BASE_URL_LENGTH) {
            return false;
        }
        try {
            URI uri = new URI(url.trim());
            String scheme = uri.getScheme() == null ? null : uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost();
            return ("http".equals(scheme) || "https".equals(scheme)) && host != null && !host.isBlank();
        } catch (URISyntaxException | IllegalArgumentException e) {
            return false;
        }
    }
}
