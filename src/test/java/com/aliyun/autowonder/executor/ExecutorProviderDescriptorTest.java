package com.aliyun.autowonder.executor;

import com.aliyun.autowonder.common.error.BizException;
import com.aliyun.autowonder.executor.ExecutorProviderDescriptor.LaunchArgPolicy;
import com.aliyun.autowonder.executor.ExecutorProviderDescriptor.ModelSource;
import com.aliyun.autowonder.executor.dto.SelectOptionVO;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The descriptor registry is the contract every executor service reads its per-family behaviour from, so
 * these tests pin the registry's shape: adding a kind means adding a descriptor that satisfies all of them.
 */
class ExecutorProviderDescriptorTest {

    @Test
    void registryOffersFiveCreatableKindsWithClaudeCodeFirst() {
        assertEquals(List.of("CLAUDE_CODE", "QODER_CLI", "QODER_CN_CLI", "CODEX_CLI", "OPENCODE"),
                ExecutorProviderDescriptor.creatableKinds().stream().map(ExecutorProviderDescriptor::clientKind).toList());
        // GEMINI_CLI and CURSOR_CLI stay registered for non-creatable/historical rows.
        assertEquals(List.of("CLAUDE_CODE", "QODER_CLI", "QODER_CN_CLI", "CODEX_CLI", "OPENCODE",
                        "GEMINI_CLI", "CURSOR_CLI"),
                ExecutorProviderDescriptor.all().stream().map(ExecutorProviderDescriptor::clientKind).toList());
        assertFalse(ExecutorProviderDescriptor.forClientKind("GEMINI_CLI").creatable());
        assertFalse(ExecutorProviderDescriptor.forClientKind("CURSOR_CLI").creatable());
    }

    @Test
    void everyDescriptorIsSelfConsistent() {
        for (ExecutorProviderDescriptor descriptor : ExecutorProviderDescriptor.all()) {
            assertEquals(descriptor.provider(),
                    ExecutorLaunchOptionsService.resolveProvider(descriptor.clientKind()), descriptor.clientKind());
            assertEquals(descriptor, ExecutorProviderDescriptor.forProvider(descriptor.provider()),
                    descriptor.clientKind());
            assertTrue(descriptor.contextWindows().contains(descriptor.defaultContextWindow()),
                    descriptor.clientKind());
            assertFalse(descriptor.reasoningEfforts().isEmpty(), descriptor.clientKind());
            if (descriptor.modelSource() == ModelSource.STATIC) {
                assertFalse(descriptor.staticModels().isEmpty(), descriptor.clientKind());
                assertTrue(descriptor.staticModels().stream()
                        .map(SelectOptionVO::getValue).toList().contains(descriptor.defaultModel()),
                        descriptor.clientKind());
                assertEquals(descriptor.defaultModel(), descriptor.defaultCreateModel(), descriptor.clientKind());
                assertFalse(descriptor.catalogFeature(), descriptor.clientKind());
            }
            if (descriptor.modelSource() == ModelSource.CATALOG) {
                assertTrue(descriptor.catalogFeature(), descriptor.clientKind());
                assertTrue(descriptor.staticModels().isEmpty(), descriptor.clientKind());
            }
            if (descriptor.modelSource() == ModelSource.FREEFORM) {
                assertTrue(descriptor.staticModels().isEmpty(), descriptor.clientKind());
                assertFalse(descriptor.catalogFeature(), descriptor.clientKind());
            }
        }
    }

    @Test
    void launchArgPoliciesMatchTheContractPerFamily() {
        assertEquals(LaunchArgPolicy.NONE,
                ExecutorProviderDescriptor.forClientKind("CLAUDE_CODE").launchArgPolicy());
        assertEquals(LaunchArgPolicy.FULL,
                ExecutorProviderDescriptor.forClientKind("QODER_CLI").launchArgPolicy());
        assertEquals(LaunchArgPolicy.FULL,
                ExecutorProviderDescriptor.forClientKind("QODER_CN_CLI").launchArgPolicy());
        LaunchArgPolicy codex = ExecutorProviderDescriptor.forClientKind("CODEX_CLI").launchArgPolicy();
        assertTrue(codex.model());
        assertTrue(codex.reasoningEffort());
        assertFalse(codex.contextWindow());
        assertFalse(codex.tokenAware());
    }

    @Test
    void freeformProviderConfigurableFamiliesMatchContract() {
        for (String clientKind : List.of("CLAUDE_CODE", "CODEX_CLI", "OPENCODE")) {
            ExecutorProviderDescriptor descriptor = ExecutorProviderDescriptor.forClientKind(clientKind);
            assertEquals(ModelSource.FREEFORM, descriptor.modelSource(), clientKind);
            assertTrue(descriptor.supportsModelProvider(), clientKind);
            assertTrue(descriptor.persistsModel(), clientKind);
            assertTrue(descriptor.allowsCustomModel(), clientKind);
            assertEquals("minimax_cn", descriptor.defaultModelProvider(), clientKind);
            assertFalse(descriptor.reasoningEfforts().contains("none"), clientKind);
            assertEquals("MiniMax-M4", descriptor.defaultModel(), clientKind);
            assertEquals("MiniMax-M4", descriptor.defaultCreateModel(), clientKind);
            assertEquals("1000000", descriptor.defaultContextWindow(), clientKind);
        }
        assertEquals("anthropic", ExecutorProviderDescriptor.forClientKind("CLAUDE_CODE").defaultWireProtocol());
        assertEquals("openai", ExecutorProviderDescriptor.forClientKind("CODEX_CLI").defaultWireProtocol());
        assertEquals("openai", ExecutorProviderDescriptor.forClientKind("OPENCODE").defaultWireProtocol());
        ExecutorProviderDescriptor gemini = ExecutorProviderDescriptor.forClientKind("GEMINI_CLI");
        assertTrue(gemini.supportsModelProvider());
        assertEquals("custom", gemini.defaultModelProvider());
        assertEquals("openai", gemini.defaultWireProtocol());
        assertFalse(ExecutorProviderDescriptor.forClientKind("QODER_CLI").supportsModelProvider());
        assertFalse(ExecutorProviderDescriptor.forClientKind("CURSOR_CLI").supportsModelProvider());
        assertTrue(ExecutorProviderDescriptor.forClientKind("QODER_CLI").reasoningEfforts().contains("none"));
    }

    @Test
    void unknownKindsResolveToNothingAndAreRejectedAtTheCreateGate() {
        assertNull(ExecutorProviderDescriptor.forClientKind("QODER_WEB"));
        assertNull(ExecutorProviderDescriptor.forClientKind(null));
        assertNull(ExecutorProviderDescriptor.forProvider("unknown-provider"));
        assertNull(ExecutorProviderDescriptor.forProvider(null));
        ExecutorLaunchOptionsService options = new ExecutorLaunchOptionsService(null);
        BizException ex = assertThrows(BizException.class,
                () -> options.requireCreatableClientKind("QODER_WEB"));
        assertTrue(ex.getMessage().contains("CODEX_CLI"), ex.getMessage());
        // A registered but non-creatable kind is rejected at the same gate.
        assertThrows(BizException.class,
                () -> options.requireCreatableClientKind("CURSOR_CLI"));
    }

    @Test
    void registryStateCannotBeMutatedThroughTheDescriptor() {
        ExecutorProviderDescriptor descriptor = ExecutorProviderDescriptor.forClientKind("CLAUDE_CODE");
        assertThrows(UnsupportedOperationException.class,
                () -> descriptor.staticModels().add(SelectOptionVO.of("x", "x")));
        assertThrows(UnsupportedOperationException.class,
                () -> descriptor.contextWindows().add("1"));
        assertThrows(UnsupportedOperationException.class,
                () -> ExecutorProviderDescriptor.all().clear());
        // suggestedModelOptions hands out fresh copies, so mutating one never poisons the preset.
        descriptor.suggestedModelOptions().get(0).setLabel("poison");
        assertEquals("MiniMax-M4", descriptor.suggestedModelOptions().get(0).getLabel());
    }

    @Test
    void lookupsCanonicalizeClientKinds() {
        assertEquals("CLAUDE_CODE", ExecutorProviderDescriptor.forClientKind(" claude_code ").clientKind());
        assertEquals("codex", ExecutorProviderDescriptor.forClientKind("Codex_Cli").provider());
    }
}
