package com.aliyun.autowonder.executor;

import com.aliyun.autowonder.ai.provider.ModelProviderPreset;
import com.aliyun.autowonder.executor.dto.SelectOptionVO;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Immutable descriptor for one executor client kind: the single place that states which Runtime provider a
 * kind launches, where its models come from, which launch arguments the platform sends and whether the Qoder
 * model-catalog protocol applies. Adding a new executor kind is adding one entry to this registry (plus the
 * matching frontend registration); the launch-options, launch-config, launch-command, dispatch model-selection
 * and catalog services all read their per-family behaviour from here instead of branching on family predicates.
 *
 * <p>The registry also carries kinds that are recognised but not creatable by default (GEMINI_CLI, CURSOR_CLI):
 * historical rows with such a kind still resolve a provider, and deployments can toggle creatable kinds via
 * {@code autowonder.executor.creatable-kinds}.
 */
public record ExecutorProviderDescriptor(
        String clientKind,
        String provider,
        String label,
        String labelKey,
        String descriptionKey,
        String description,
        ModelSource modelSource,
        List<SelectOptionVO> staticModels,
        String defaultModel,
        String defaultCreateModel,
        List<String> contextWindows,
        String defaultContextWindow,
        List<String> reasoningEfforts,
        LaunchArgPolicy launchArgPolicy,
        boolean catalogFeature,
        boolean creatable,
        boolean supportsModelProvider,
        String defaultWireProtocol,
        String defaultModelProvider) {

    /** Where a family's model ids come from. */
    public enum ModelSource {
        /** Live provider catalog (the Qoder family); the platform validates saved model ids against it. */
        CATALOG,
        /** The static table in this descriptor; the platform validates saved model ids against it. */
        STATIC,
        /** Operator-filled ids the platform does not validate; the provider checks them at launch time. */
        FREEFORM
    }

    /** Which launch arguments the platform sends to the Runtime for this family. */
    public record LaunchArgPolicy(boolean model, boolean reasoningEffort, boolean contextWindow,
            boolean tokenAware) {
        /** Nothing is sent; the model is resolved on the executor machine (environment / settings file). */
        public static final LaunchArgPolicy NONE = new LaunchArgPolicy(false, false, false, false);
        /** Model, reasoning effort, context window and the token-aware flag (the Qoder family). */
        public static final LaunchArgPolicy FULL = new LaunchArgPolicy(true, true, true, true);
        /** Only model and reasoning effort; the Runtime accepts those two for the Codex provider. */
        public static final LaunchArgPolicy MODEL_AND_REASONING = new LaunchArgPolicy(true, true, false, false);

        /** Whether this family persists model settings in its launch config at all. */
        public boolean sendsModelSettings() {
            return model || reasoningEffort || contextWindow;
        }
    }

    private static final List<String> ALL_CONTEXT_WINDOWS = List.of("1000000", "400000", "260000");
    private static final List<String> ALL_REASONING_EFFORTS =
            List.of("max", "xhigh", "high", "medium", "low", "none");
    /**
     * Thinking-capable freeform executors default to reasoning levels without {@code none}.
     */
    private static final List<String> REASONING_EFFORTS_WITHOUT_NONE =
            List.of("max", "xhigh", "high", "medium", "low");

    private static final List<ExecutorProviderDescriptor> REGISTRY = List.of(
            new ExecutorProviderDescriptor("CLAUDE_CODE", "claude",
                    "Claude Code", "executor.option.client.claude_code.label",
                    "executor.option.client.claude_code.description", "Claude Code 执行器",
                    ModelSource.FREEFORM, List.of(), "MiniMax-M4", "MiniMax-M4",
                    ALL_CONTEXT_WINDOWS, "1000000", REASONING_EFFORTS_WITHOUT_NONE,
                    LaunchArgPolicy.NONE, false, true,
                    true, "anthropic", "minimax_cn"),
            new ExecutorProviderDescriptor("QODER_CLI", "qoder",
                    "Qoder CLI", "executor.option.client.qoder_cli.label",
                    "executor.option.client.qoder_cli.description", "国际版 Qoder CLI 执行器",
                    ModelSource.CATALOG, List.of(), "qmodel_latest", "auto",
                    ALL_CONTEXT_WINDOWS, "260000", ALL_REASONING_EFFORTS,
                    LaunchArgPolicy.FULL, true, true,
                    false, null, null),
            new ExecutorProviderDescriptor("QODER_CN_CLI", "qodercn",
                    "Qoder CLI CN", "executor.option.client.qoder_cn_cli.label",
                    "executor.option.client.qoder_cn_cli.description", "国内版 Qoder CLI 执行器",
                    ModelSource.CATALOG, List.of(), "qmodel_latest", "auto",
                    ALL_CONTEXT_WINDOWS, "260000", ALL_REASONING_EFFORTS,
                    LaunchArgPolicy.FULL, true, true,
                    false, null, null),
            new ExecutorProviderDescriptor("CODEX_CLI", "codex",
                    "Codex CLI", "executor.option.client.codex_cli.label",
                    "executor.option.client.codex_cli.description", "Codex CLI 执行器",
                    ModelSource.FREEFORM, List.of(), "MiniMax-M4", "MiniMax-M4",
                    ALL_CONTEXT_WINDOWS, "1000000", REASONING_EFFORTS_WITHOUT_NONE,
                    LaunchArgPolicy.MODEL_AND_REASONING, false, true,
                    true, "openai", "minimax_cn"),
            new ExecutorProviderDescriptor("OPENCODE", "opencode",
                    "OpenCode", "executor.option.client.opencode.label",
                    "executor.option.client.opencode.description", "OpenCode 执行器",
                    ModelSource.FREEFORM, List.of(), "MiniMax-M4", "MiniMax-M4",
                    ALL_CONTEXT_WINDOWS, "1000000", REASONING_EFFORTS_WITHOUT_NONE,
                    LaunchArgPolicy.NONE, false, true,
                    true, "openai", "minimax_cn"),
            new ExecutorProviderDescriptor("GEMINI_CLI", "gemini",
                    "Gemini CLI", "executor.option.client.gemini_cli.label",
                    "executor.option.client.gemini_cli.description", "Gemini CLI 执行器",
                    ModelSource.FREEFORM, List.of(), null, null,
                    ALL_CONTEXT_WINDOWS, "1000000", ALL_REASONING_EFFORTS,
                    LaunchArgPolicy.NONE, false, false,
                    true, "openai", "custom"),
            // Recognised for historical rows only; never offered by the create form.
            new ExecutorProviderDescriptor("CURSOR_CLI", "cursor",
                    "Cursor CLI", "executor.option.client.cursor_cli.label",
                    "executor.option.client.cursor_cli.description", "Cursor CLI 执行器",
                    ModelSource.FREEFORM, List.of(), null, null,
                    ALL_CONTEXT_WINDOWS, "260000", ALL_REASONING_EFFORTS,
                    LaunchArgPolicy.NONE, false, false,
                    false, null, null));

    private static final Map<String, ExecutorProviderDescriptor> BY_CLIENT_KIND;
    private static final Map<String, ExecutorProviderDescriptor> BY_PROVIDER;

    static {
        Map<String, ExecutorProviderDescriptor> byKind = new LinkedHashMap<>();
        Map<String, ExecutorProviderDescriptor> byProvider = new LinkedHashMap<>();
        for (ExecutorProviderDescriptor descriptor : REGISTRY) {
            if (byKind.put(descriptor.clientKind(), descriptor) != null) {
                throw new IllegalStateException("duplicate executor client kind " + descriptor.clientKind());
            }
            if (byProvider.put(descriptor.provider(), descriptor) != null) {
                throw new IllegalStateException("duplicate executor provider " + descriptor.provider());
            }
        }
        BY_CLIENT_KIND = Map.copyOf(byKind);
        BY_PROVIDER = Map.copyOf(byProvider);
    }

    public ExecutorProviderDescriptor {
        staticModels = staticModels == null ? List.of() : List.copyOf(staticModels);
        contextWindows = contextWindows == null ? List.of() : List.copyOf(contextWindows);
        reasoningEfforts = reasoningEfforts == null ? List.of() : List.copyOf(reasoningEfforts);
    }

    /** Every registered kind, creatable or not, in registry order. */
    public static List<ExecutorProviderDescriptor> all() {
        return REGISTRY;
    }

    /** The kinds the create form offers, in registry order; the first entry is the create default. */
    public static List<ExecutorProviderDescriptor> creatableKinds() {
        return REGISTRY.stream().filter(ExecutorProviderDescriptor::creatable).toList();
    }

    /** The descriptor for a client kind (trimmed, case-insensitive), or null when the kind is unknown. */
    public static ExecutorProviderDescriptor forClientKind(String clientKind) {
        if (clientKind == null) {
            return null;
        }
        return BY_CLIENT_KIND.get(clientKind.trim().toUpperCase(Locale.ROOT));
    }

    /** The descriptor for a Runtime provider value (exact match), or null when the provider is unknown. */
    public static ExecutorProviderDescriptor forProvider(String provider) {
        return provider == null ? null : BY_PROVIDER.get(provider);
    }

    /** Fresh copies of the static model options, so callers can never mutate the registry's table. */
    public List<SelectOptionVO> staticModelOptions() {
        return staticModels.stream()
                .map(option -> SelectOptionVO.of(option.getValue(), option.getLabel())).toList();
    }

    /** Whether this client kind persists a configured model id in {@code launch_config}. */
    public boolean persistsModel() {
        return launchArgPolicy.model() || supportsModelProvider;
    }

    /** Whether freeform custom model ids are accepted without catalog membership checks. */
    public boolean allowsCustomModel() {
        return modelSource == ModelSource.FREEFORM;
    }

    /** Suggested model options sourced from the descriptor's default model provider preset for FREEFORM kinds. */
    public List<SelectOptionVO> suggestedModelOptions() {
        if (modelSource == ModelSource.FREEFORM) {
            ModelProviderPreset preset = ModelProviderPreset.forId(defaultModelProvider);
            return preset == null ? List.of() : preset.suggestedModelOptions();
        }
        return staticModelOptions();
    }
}
