package com.aliyun.autowonder.executor;

import com.aliyun.autowonder.ai.provider.ModelProviderPreset;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Resolves non-secret model and endpoint environment variables for an executor from its persisted
 * {@code launch_config}. Secrets never originate here; they remain in Agent Environment Variables,
 * which override any entries emitted by this resolver.
 */
@Service
public class ExecutorModelEnvironmentResolver {

    private final ExecutorDao executorDao;

    public ExecutorModelEnvironmentResolver(ExecutorDao executorDao) {
        this.executorDao = executorDao;
    }

    public Map<String, String> resolveForExecutor(long executorId, long tenantId) {
        if (executorDao == null) {
            return Map.of();
        }
        ExecutorDO executor = executorDao.findById(executorId);
        if (executor == null || !Long.valueOf(tenantId).equals(executor.getTenantId())) {
            return Map.of();
        }
        ExecutorProviderDescriptor descriptor = ExecutorProviderDescriptor.forClientKind(executor.getClientKind());
        if (descriptor == null || !descriptor.supportsModelProvider()) {
            return Map.of();
        }
        ExecutorLaunchConfigService.LaunchConfig cfg = ExecutorLaunchConfigService.parse(executor.getLaunchConfig());
        if (cfg.modelProvider == null || cfg.modelProvider.isBlank() || Boolean.FALSE.equals(cfg.injectModelEnv)) {
            return Map.of();
        }
        ModelProviderPreset preset = ModelProviderPreset.forId(cfg.modelProvider);
        if (preset == null) {
            return Map.of();
        }
        String protocol = resolveProtocol(descriptor, preset, cfg.modelWireProtocol);
        String baseUrl = isNonBlank(cfg.modelBaseUrl) ? cfg.modelBaseUrl.trim() : preset.baseUrlFor(protocol);

        Map<String, String> env = new LinkedHashMap<>();
        if ("anthropic".equals(protocol)) {
            if (isNonBlank(baseUrl)) {
                env.put("ANTHROPIC_BASE_URL", baseUrl);
            }
            if (isNonBlank(cfg.model)) {
                String model = cfg.model.trim();
                env.put("ANTHROPIC_MODEL", model);
                env.put("ANTHROPIC_DEFAULT_SONNET_MODEL", model);
                env.put("ANTHROPIC_DEFAULT_OPUS_MODEL", model);
                env.put("ANTHROPIC_DEFAULT_HAIKU_MODEL", model);
                env.put("ANTHROPIC_SMALL_FAST_MODEL", model);
            }
        } else if ("openai".equals(protocol)) {
            if (isNonBlank(baseUrl)) {
                env.put("OPENAI_BASE_URL", baseUrl);
            }
            if (isNonBlank(cfg.model)) {
                env.put("OPENAI_MODEL", cfg.model.trim());
            }
        }
        return env.isEmpty() ? Map.of() : Collections.unmodifiableMap(env);
    }

    private static String resolveProtocol(ExecutorProviderDescriptor descriptor, ModelProviderPreset preset,
            String configuredProtocol) {
        if (isNonBlank(configuredProtocol)) {
            String normalized = configuredProtocol.trim().toLowerCase(Locale.ROOT);
            if (preset.supportsWireProtocol(normalized)) {
                return normalized;
            }
        }
        if (descriptor.defaultWireProtocol() != null && preset.supportsWireProtocol(descriptor.defaultWireProtocol())) {
            return descriptor.defaultWireProtocol();
        }
        return preset.defaultWireProtocol();
    }

    private static boolean isNonBlank(String value) {
        return value != null && !value.isBlank();
    }
}
