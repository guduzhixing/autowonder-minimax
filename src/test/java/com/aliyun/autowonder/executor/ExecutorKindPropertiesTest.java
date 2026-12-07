package com.aliyun.autowonder.executor;

import com.aliyun.autowonder.common.error.BizException;
import com.aliyun.autowonder.common.error.ErrorCode;
import com.aliyun.autowonder.executor.dto.ExecutorClientKindVO;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class ExecutorKindPropertiesTest {

    @Test
    void overrideCanEnableGeminiAndDisableCodexWhilePreservingRegistryOrder() {
        ExecutorKindProperties props = new ExecutorKindProperties();
        props.setCreatableKinds("gemini_cli, claude_code, qoder_cli");
        props.validate();

        ExecutorLaunchOptionsService options = new ExecutorLaunchOptionsService(mock(ProviderModelCatalogService.class));
        options.setExecutorKindProperties(props);

        assertEquals(List.of("CLAUDE_CODE", "QODER_CLI", "GEMINI_CLI"),
                options.effectiveCreatableClientKindValues());
        assertTrue(options.isEffectiveCreatableClientKind("GEMINI_CLI"));
        assertFalse(options.isEffectiveCreatableClientKind("CODEX_CLI"));
        assertThrows(BizException.class,
                () -> options.launchOptions(100L, "CODEX_CLI", ErrorCode.EXECUTOR_CLIENT_KIND_INVALID));
        assertEquals("GEMINI_CLI", options.launchOptions(100L, "gemini_cli").getClientKind());

        List<ExecutorClientKindVO> allKinds = options.listClientKinds();
        assertEquals(7, allKinds.size());
        assertTrue(allKinds.stream().filter(k -> "GEMINI_CLI".equals(k.getClientKind()))
                .findFirst().orElseThrow().isCreatable());
        assertFalse(allKinds.stream().filter(k -> "CODEX_CLI".equals(k.getClientKind()))
                .findFirst().orElseThrow().isCreatable());
    }

    @Test
    void blankPropertyKeepsDescriptorDefaultsAndInvalidKindFailsFast() {
        ExecutorKindProperties props = new ExecutorKindProperties();
        props.setCreatableKinds("  ");
        props.validate();
        assertFalse(props.hasOverride());

        ExecutorKindProperties invalid = new ExecutorKindProperties();
        assertThrows(IllegalStateException.class, () -> invalid.setCreatableKinds("CLAUDE_CODE,UNKNOWN_CLI"));
        assertThrows(IllegalStateException.class, () -> invalid.setCreatableKinds("CLAUDE_CODE,"));
    }
}
