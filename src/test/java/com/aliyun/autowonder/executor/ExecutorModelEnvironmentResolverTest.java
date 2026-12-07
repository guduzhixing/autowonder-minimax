package com.aliyun.autowonder.executor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExecutorModelEnvironmentResolverTest {

    private ExecutorDao executorDao;
    private ExecutorModelEnvironmentResolver resolver;

    @BeforeEach
    void setUp() {
        executorDao = mock(ExecutorDao.class);
        resolver = new ExecutorModelEnvironmentResolver(executorDao);
    }

    @Test
    void resolvesAnthropicEnvVarsForClaudeCodeWithoutEmittingSecrets() {
        ExecutorDO row = executor(17L, 8L, "CLAUDE_CODE",
                "{\"memoryMode\":\"platform\",\"model\":\"MiniMax-M2.7\",\"modelProvider\":\"minimax_cn\","
                        + "\"modelWireProtocol\":\"anthropic\",\"injectModelEnv\":true}");
        when(executorDao.findById(17L)).thenReturn(row);

        Map<String, String> env = resolver.resolveForExecutor(17L, 8L);
        assertEquals("https://api.minimaxi.com/anthropic", env.get("ANTHROPIC_BASE_URL"));
        assertEquals("MiniMax-M2.7", env.get("ANTHROPIC_MODEL"));
        assertEquals("MiniMax-M2.7", env.get("ANTHROPIC_DEFAULT_SONNET_MODEL"));
        assertEquals("MiniMax-M2.7", env.get("ANTHROPIC_DEFAULT_OPUS_MODEL"));
        assertEquals("MiniMax-M2.7", env.get("ANTHROPIC_DEFAULT_HAIKU_MODEL"));
        assertEquals("MiniMax-M2.7", env.get("ANTHROPIC_SMALL_FAST_MODEL"));
        assertFalse(env.containsKey("ANTHROPIC_AUTH_TOKEN"));
        assertFalse(env.containsKey("ANTHROPIC_API_KEY"));
    }

    @Test
    void resolvesOpenAiEnvVarsAndCustomBaseUrlOverride() {
        ExecutorDO row = executor(18L, 8L, "OPENCODE",
                "{\"memoryMode\":\"platform\",\"model\":\"gpt-5-codex\",\"modelProvider\":\"custom\","
                        + "\"modelWireProtocol\":\"openai\",\"modelBaseUrl\":\"https://relay.example/v1\"}");
        when(executorDao.findById(18L)).thenReturn(row);

        Map<String, String> env = resolver.resolveForExecutor(18L, 8L);
        assertEquals(Map.of(
                "OPENAI_BASE_URL", "https://relay.example/v1",
                "OPENAI_MODEL", "gpt-5-codex"), env);
    }

    @Test
    void respectsInjectModelEnvFalseAndNonProviderFamiliesAndTenantBoundary() {
        when(executorDao.findById(19L)).thenReturn(executor(19L, 8L, "CLAUDE_CODE",
                "{\"memoryMode\":\"platform\",\"model\":\"MiniMax-M2.7\",\"modelProvider\":\"minimax_cn\","
                        + "\"injectModelEnv\":false}"));
        assertTrue(resolver.resolveForExecutor(19L, 8L).isEmpty());

        when(executorDao.findById(20L)).thenReturn(executor(20L, 8L, "QODER_CLI",
                "{\"memoryMode\":\"platform\",\"model\":\"auto\",\"modelProvider\":\"minimax_cn\"}"));
        assertTrue(resolver.resolveForExecutor(20L, 8L).isEmpty());

        when(executorDao.findById(21L)).thenReturn(executor(21L, 9L, "CLAUDE_CODE",
                "{\"memoryMode\":\"platform\",\"model\":\"MiniMax-M2.7\",\"modelProvider\":\"minimax_cn\"}"));
        assertTrue(resolver.resolveForExecutor(21L, 8L).isEmpty());
    }

    private static ExecutorDO executor(long id, long tenantId, String clientKind, String launchConfig) {
        ExecutorDO row = new ExecutorDO();
        row.setId(id);
        row.setTenantId(tenantId);
        row.setClientKind(clientKind);
        row.setLaunchConfig(launchConfig);
        return row;
    }
}
