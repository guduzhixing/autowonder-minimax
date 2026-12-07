package com.aliyun.autowonder.executor;

import com.aliyun.autowonder.common.error.BizException;
import com.aliyun.autowonder.executor.dto.ExecutorLaunchOptionsVO;
import com.aliyun.autowonder.executor.dto.ProviderModelCatalogItemVO;
import com.aliyun.autowonder.executor.dto.ProviderModelCatalogVO;
import com.aliyun.autowonder.executor.dto.SelectOptionVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * The MCP tools must offer exactly the choices frontend/src/features/executor/qoderOptions.ts offers,
 * so these tests pin both the option lists and the page's default-selection behaviour.
 */
class ExecutorLaunchOptionsServiceTest {

    private static final long WORKSPACE = 100L;

    ProviderModelCatalogService modelCatalogService;
    ExecutorLaunchOptionsService service;

    @BeforeEach
    void setUp() {
        modelCatalogService = mock(ProviderModelCatalogService.class);
        service = new ExecutorLaunchOptionsService(modelCatalogService);
    }

    @Test
    void launchOptionsFallsBackToTheStaticModelListWithoutACatalog() {
        when(modelCatalogService.read(WORKSPACE, "qoder")).thenReturn(new ProviderModelCatalogVO("qoder", List.of(), null));

        ExecutorLaunchOptionsVO vo = service.launchOptions(WORKSPACE, "QODER_CLI");

        assertEquals("QODER_CLI", vo.getClientKind());
        assertEquals("qoder", vo.getProvider());
        assertEquals(ExecutorLaunchOptionsService.fallbackModels(), vo.getModels());
        assertEquals("qmodel_latest", vo.getDefaultModel());
        assertEquals("auto", vo.getDefaultCreateModel());
        assertEquals("medium", vo.getDefaultReasoningEffort());
        assertEquals("260000", vo.getDefaultContextWindow());
        assertEquals("platform", vo.getDefaultMemoryMode());
        assertNull(vo.getModelCatalogLastSuccessfulAt());
    }

    @Test
    void launchOptionsPrefersTheLiveCatalogAndReportsItsRefreshTime() {
        Date refreshedAt = new Date(1_800_000_000_000L);
        when(modelCatalogService.read(WORKSPACE, "qodercn")).thenReturn(new ProviderModelCatalogVO("qodercn",
                java.util.Arrays.asList(new ProviderModelCatalogItemVO("qmodel_latest", "Qwen3.7-Max"),
                        new ProviderModelCatalogItemVO("lite", null),
                        new ProviderModelCatalogItemVO("  ", "ignored"),
                        null),
                refreshedAt));

        ExecutorLaunchOptionsVO vo = service.launchOptions(WORKSPACE, "qoder_cn_cli");

        assertEquals("QODER_CN_CLI", vo.getClientKind());
        assertEquals("qodercn", vo.getProvider());
        assertEquals(List.of(new SelectOptionVO("qmodel_latest", "Qwen3.7-Max", null),
                new SelectOptionVO("lite", "lite", null)), vo.getModels());
        assertEquals("qmodel_latest", vo.getDefaultModel());
        assertEquals("qmodel_latest", vo.getDefaultCreateModel());
        assertEquals(refreshedAt, vo.getModelCatalogLastSuccessfulAt());
    }

    @Test
    void launchOptionsKeepsTheAutoDefaultWhenTheCatalogDropsThePreferredModel() {
        when(modelCatalogService.read(WORKSPACE, "qoder")).thenReturn(new ProviderModelCatalogVO("qoder",
                List.of(new ProviderModelCatalogItemVO("auto", "Auto (default)"),
                        new ProviderModelCatalogItemVO("ultimate", "Ultimate")), null));

        ExecutorLaunchOptionsVO vo = service.launchOptions(WORKSPACE, "QODER_CLI");

        assertEquals("auto", vo.getDefaultModel());
        assertEquals("auto", vo.getDefaultCreateModel());
        assertEquals("medium", vo.getDefaultReasoningEffort());
    }

    @Test
    void launchOptionsUsesTheUltimateReasoningEffortWhenOnlyUltimateIsOffered() {
        when(modelCatalogService.read(WORKSPACE, "qoder")).thenReturn(new ProviderModelCatalogVO("qoder",
                List.of(new ProviderModelCatalogItemVO("ultimate", "Ultimate")), null));

        ExecutorLaunchOptionsVO vo = service.launchOptions(WORKSPACE, "QODER_CLI");

        assertEquals("ultimate", vo.getDefaultModel());
        assertEquals("high", vo.getDefaultReasoningEffort());
    }

    @Test
    void launchOptionsSurvivesAnUnavailableCatalog() {
        when(modelCatalogService.read(WORKSPACE, "qoder")).thenThrow(new IllegalStateException("redis down"));

        ExecutorLaunchOptionsVO vo = assertDoesNotThrow(() -> service.launchOptions(WORKSPACE, "QODER_CLI"));

        assertEquals(ExecutorLaunchOptionsService.fallbackModels(), vo.getModels());
        assertNull(vo.getModelCatalogLastSuccessfulAt());
    }

    @Test
    void modelsFallsBackWhenTheCatalogReadFails() {
        when(modelCatalogService.read(WORKSPACE, "qoder")).thenThrow(new IllegalStateException("redis down"));

        assertEquals(ExecutorLaunchOptionsService.fallbackModels(), service.models(WORKSPACE, "qoder"));
    }

    @Test
    void aCatalogSnapshotWithoutModelsKeepsTheFallbackList() {
        when(modelCatalogService.read(WORKSPACE, "qoder")).thenReturn(new ProviderModelCatalogVO("qoder", null, new Date()));

        assertEquals(ExecutorLaunchOptionsService.fallbackModels(), service.models(WORKSPACE, "qoder"));
    }

    @Test
    void anAbsentCatalogServiceStillOffersTheFallbackList() {
        ExecutorLaunchOptionsService withoutCatalog = new ExecutorLaunchOptionsService(null);

        assertEquals(ExecutorLaunchOptionsService.fallbackModels(), withoutCatalog.models(WORKSPACE, "qoder"));
        ExecutorLaunchOptionsVO vo = withoutCatalog.launchOptions(WORKSPACE, "QODER_CLI");
        assertEquals(ExecutorLaunchOptionsService.fallbackModels(), vo.getModels());
        assertEquals("qmodel_latest", vo.getDefaultModel());
        assertNull(vo.getModelCatalogLastSuccessfulAt());
    }

    @Test
    void launchOptionsRejectsClientKindsTheCreateFormHides() {
        for (String clientKind : new String[]{"CURSOR_CLI", "GEMINI_CLI", "QODER_WEB", null, " "}) {
            BizException ex = assertThrows(BizException.class, () -> service.launchOptions(WORKSPACE, clientKind),
                    String.valueOf(clientKind));
            assertEquals("27003", ex.getCode(), String.valueOf(clientKind));
            assertTrue(ex.getMessage().contains("clientKind 仅支持 CLAUDE_CODE/QODER_CLI/QODER_CN_CLI/CODEX_CLI/OPENCODE"),
                    ex.getMessage());
        }
        verify(modelCatalogService, never()).read(anyLong(), anyString());
    }

    @Test
    void launchOptionsForClaudeCodeOfferFreeformSuggestionsAndProviderMetadata() {
        ExecutorLaunchOptionsVO vo = service.launchOptions(WORKSPACE, "CLAUDE_CODE");

        assertEquals("CLAUDE_CODE", vo.getClientKind());
        assertEquals("claude", vo.getProvider());
        assertEquals(List.of("MiniMax-M4", "MiniMax-M3.1-Flash", "MiniMax-M2.7", "MiniMax-M2.7-highspeed",
                "MiniMax-M2.5", "MiniMax-M2.5-highspeed", "MiniMax-M2.1"), values(vo.getModels()));
        assertEquals("MiniMax-M4", vo.getDefaultModel());
        assertEquals("MiniMax-M4", vo.getDefaultCreateModel());
        assertEquals("medium", vo.getDefaultReasoningEffort());
        assertEquals("1000000", vo.getDefaultContextWindow());
        assertEquals("platform", vo.getDefaultMemoryMode());
        assertNull(vo.getModelCatalogLastSuccessfulAt());
        assertEquals("FREEFORM", vo.getModelSource());
        assertTrue(vo.isAllowCustomModel());
        assertTrue(vo.isPersistsModel());
        assertTrue(vo.isSupportsModelProvider());
        assertEquals("anthropic", vo.getDefaultWireProtocol());
        assertEquals("minimax_cn", vo.getDefaultModelProvider());
        assertEquals(5, vo.getModelProviders().size());
        assertFalse(vo.getLaunchArgPolicy().isModel());
        assertEquals(List.of("max", "xhigh", "high", "medium", "low"), values(vo.getReasoningEfforts()));
        assertEquals(List.of("1000000", "400000", "260000"), values(vo.getContextWindows()));
        verify(modelCatalogService, never()).read(anyLong(), anyString());
    }

    @Test
    void launchOptionsForClaudeCodeCanonicalizesTheClientKind() {
        ExecutorLaunchOptionsVO vo = service.launchOptions(WORKSPACE, " claude_code ");

        assertEquals("CLAUDE_CODE", vo.getClientKind());
        assertEquals("MiniMax-M4", vo.getDefaultModel());
    }

    @Test
    void launchOptionsAlwaysOffersTheSameMemoryReasoningAndContextChoices() {
        when(modelCatalogService.read(anyLong(), anyString())).thenReturn(new ProviderModelCatalogVO("qoder", List.of(), null));

        ExecutorLaunchOptionsVO vo = service.launchOptions(WORKSPACE, "QODER_CLI");

        assertEquals(List.of("platform", "provider-local", "none"), values(vo.getMemoryModes()));
        assertEquals(List.of("1000000", "400000", "260000"), values(vo.getContextWindows()));
        assertEquals(List.of("max", "xhigh", "high", "medium", "low", "none"), values(vo.getReasoningEfforts()));
        assertEquals("平台记忆（推荐）", vo.getMemoryModes().get(0).getLabel());
        assertEquals("1M", vo.getContextWindows().get(0).getLabel());
        assertEquals("极高", vo.getReasoningEfforts().get(1).getLabel());
    }

    @Test
    void creatableClientKindsOfferClaudeCodeFirstThenTheQoderCliFamily() {
        assertEquals(List.of("CLAUDE_CODE", "QODER_CLI", "QODER_CN_CLI", "CODEX_CLI", "OPENCODE"),
                ExecutorLaunchOptionsService.creatableClientKindValues());
        assertEquals(List.of("Claude Code", "Qoder CLI", "Qoder CLI CN", "Codex CLI", "OpenCode"),
                ExecutorLaunchOptionsService.creatableClientKinds().stream()
                        .map(SelectOptionVO::getLabel).toList());
        assertEquals("Claude Code 执行器",
                ExecutorLaunchOptionsService.creatableClientKinds().get(0).getDescription());
        assertEquals("国际版 Qoder CLI 执行器",
                ExecutorLaunchOptionsService.creatableClientKinds().get(1).getDescription());
        assertEquals("Codex CLI 执行器",
                ExecutorLaunchOptionsService.creatableClientKinds().get(3).getDescription());
        assertEquals("OpenCode 执行器",
                ExecutorLaunchOptionsService.creatableClientKinds().get(4).getDescription());
    }

    @Test
    void launchOptionsForCodexAndOpenCodeOfferFreeformSuggestionsAndProviderMetadata() {
        ExecutorLaunchOptionsVO codex = service.launchOptions(WORKSPACE, "CODEX_CLI");

        assertEquals("CODEX_CLI", codex.getClientKind());
        assertEquals("codex", codex.getProvider());
        assertEquals(List.of("MiniMax-M4", "MiniMax-M3.1-Flash", "MiniMax-M2.7", "MiniMax-M2.7-highspeed",
                "MiniMax-M2.5", "MiniMax-M2.5-highspeed", "MiniMax-M2.1"), values(codex.getModels()));
        assertEquals("MiniMax-M4", codex.getDefaultModel());
        assertEquals("MiniMax-M4", codex.getDefaultCreateModel());
        assertEquals("medium", codex.getDefaultReasoningEffort());
        assertEquals("1000000", codex.getDefaultContextWindow());
        assertEquals("platform", codex.getDefaultMemoryMode());
        assertNull(codex.getModelCatalogLastSuccessfulAt());
        assertEquals("FREEFORM", codex.getModelSource());
        assertTrue(codex.isAllowCustomModel());
        assertTrue(codex.isSupportsModelProvider());
        assertEquals("openai", codex.getDefaultWireProtocol());
        assertEquals("minimax_cn", codex.getDefaultModelProvider());
        assertTrue(codex.getLaunchArgPolicy().isModel());
        assertTrue(codex.getLaunchArgPolicy().isReasoningEffort());
        assertFalse(codex.getLaunchArgPolicy().isContextWindow());

        ExecutorLaunchOptionsVO opencode = service.launchOptions(WORKSPACE, "OPENCODE");
        assertEquals("OPENCODE", opencode.getClientKind());
        assertEquals("opencode", opencode.getProvider());
        assertEquals("FREEFORM", opencode.getModelSource());
        assertTrue(opencode.isSupportsModelProvider());
        assertEquals("openai", opencode.getDefaultWireProtocol());
        assertEquals("minimax_cn", opencode.getDefaultModelProvider());
        assertFalse(opencode.getLaunchArgPolicy().isModel());
        assertEquals(List.of("max", "xhigh", "high", "medium", "low"), values(codex.getReasoningEfforts()));
        assertEquals(List.of("1000000", "400000", "260000"), values(codex.getContextWindows()));
        verify(modelCatalogService, never()).read(anyLong(), anyString());
    }

    @Test
    void fallbackModelsMatchThePageList() {
        assertEquals(List.of("auto", "ultimate", "performance", "efficient", "lite", "qmodel_38max",
                        "qfmodel", "qmodel_latest", "qmodel", "kmodel_latest", "kmodel", "gmodel",
                        "gfmodel", "dmodel", "dfmodel", "mmodel"),
                values(ExecutorLaunchOptionsService.fallbackModels()));
        assertEquals("Qwen3.7-Max", ExecutorLaunchOptionsService.fallbackModels().get(7).getLabel());
    }

    @Test
    void resolveProviderMapsEveryKnownClientKind() {
        assertEquals("qoder", ExecutorLaunchOptionsService.resolveProvider("QODER_CLI"));
        assertEquals("qodercn", ExecutorLaunchOptionsService.resolveProvider("QODER_CN_CLI"));
        assertEquals("claude", ExecutorLaunchOptionsService.resolveProvider("CLAUDE_CODE"));
        assertEquals("codex", ExecutorLaunchOptionsService.resolveProvider("CODEX_CLI"));
        assertEquals("cursor", ExecutorLaunchOptionsService.resolveProvider("CURSOR_CLI"));
        assertEquals("claude", ExecutorLaunchOptionsService.resolveProvider("UNKNOWN"));
        assertEquals("claude", ExecutorLaunchOptionsService.resolveProvider(null));
    }

    @Test
    void clientKindHelpersCanonicalizeAndClassify() {
        assertEquals("QODER_CLI", ExecutorLaunchOptionsService.canonicalClientKind(" qoder_cli "));
        assertNull(ExecutorLaunchOptionsService.canonicalClientKind("QODER_WEB"));
        assertNull(ExecutorLaunchOptionsService.canonicalClientKind(null));
        assertTrue(ExecutorLaunchOptionsService.isCreatableClientKind("Qoder_Cn_Cli"));
        assertTrue(ExecutorLaunchOptionsService.isCreatableClientKind("CLAUDE_CODE"));
        assertTrue(ExecutorLaunchOptionsService.isCreatableClientKind("CODEX_CLI"));
        assertFalse(ExecutorLaunchOptionsService.isCreatableClientKind("CURSOR_CLI"));
        assertTrue(ExecutorLaunchOptionsService.isQoderFamily("qoder"));
        assertTrue(ExecutorLaunchOptionsService.isQoderFamily("qodercn"));
        assertFalse(ExecutorLaunchOptionsService.isQoderFamily("claude"));
    }

    @Test
    void modelsReturnsNothingForProvidersWithoutAModelCatalog() {
        assertEquals(List.of(), service.models(WORKSPACE, "claude"));
        verify(modelCatalogService, never()).read(anyLong(), anyString());
    }

    @Test
    void resolveMemoryModeAppliesThePageDefaultAndRejectsUnknownValues() {
        assertEquals("platform", service.resolveMemoryMode(null));
        assertEquals("platform", service.resolveMemoryMode("  "));
        assertEquals("none", service.resolveMemoryMode(" none "));
        assertEquals("provider-local", service.resolveMemoryMode("provider-local"));

        BizException ex = assertThrows(BizException.class, () -> service.resolveMemoryMode("hybrid"));
        assertEquals("27003", ex.getCode());
        assertEquals("memoryMode 仅支持 platform/provider-local/none", ex.getMessage());
    }

    @Test
    void liveCatalogIsNullForProvidersWithoutAModelCatalog() {
        assertNull(service.liveCatalog(WORKSPACE, "claude"));
        assertNull(service.liveCatalog(WORKSPACE, null));
        verify(modelCatalogService, never()).read(anyLong(), anyString());
    }

    @Test
    void liveCatalogIsNullUntilRedisHoldsUsableIds() {
        when(modelCatalogService.read(WORKSPACE, "qoder")).thenReturn(new ProviderModelCatalogVO("qoder", List.of(), null));
        assertNull(service.liveCatalog(WORKSPACE, "qoder"));

        when(modelCatalogService.read(WORKSPACE, "qoder")).thenReturn(new ProviderModelCatalogVO("qoder", null, new Date()));
        assertNull(service.liveCatalog(WORKSPACE, "qoder"));

        when(modelCatalogService.read(WORKSPACE, "qodercn")).thenReturn(new ProviderModelCatalogVO("qodercn",
                java.util.Arrays.asList(new ProviderModelCatalogItemVO("  ", "blank"), null), null));
        assertNull(service.liveCatalog(WORKSPACE, "qodercn"));
    }

    @Test
    void liveCatalogIsNullWhenTheCatalogStoreIsUnavailable() {
        when(modelCatalogService.read(WORKSPACE, "qoder")).thenThrow(new IllegalStateException("redis down"));

        assertNull(service.liveCatalog(WORKSPACE, "qoder"));
    }

    @Test
    void liveCatalogReturnsTheSnapshotTheServerResolvesAgainst() {
        Date refreshedAt = new Date(1_800_000_000_000L);
        when(modelCatalogService.read(WORKSPACE, "qodercn")).thenReturn(new ProviderModelCatalogVO("qodercn",
                List.of(new ProviderModelCatalogItemVO("qmodel_latest", "Qwen3.7-Max")), refreshedAt));

        ProviderModelCatalogVO catalog = service.liveCatalog(WORKSPACE, "qodercn");

        assertNotNull(catalog);
        assertEquals("qodercn", catalog.getProvider());
        assertEquals(refreshedAt, catalog.getLastSuccessfulAt());
        assertEquals(List.of("qmodel_latest"),
                catalog.getModels().stream().map(ProviderModelCatalogItemVO::getId).toList());
    }

    @Test
    void liveModelIdsReturnsTheCatalogOrderAndSkipsUnusableEntries() {
        when(modelCatalogService.read(WORKSPACE, "qodercn")).thenReturn(new ProviderModelCatalogVO("qodercn",
                java.util.Arrays.asList(new ProviderModelCatalogItemVO("qmodel_latest", "Qwen3.7-Max"),
                        new ProviderModelCatalogItemVO("  ", "blank"),
                        null,
                        new ProviderModelCatalogItemVO("lite", null)), new Date()));

        assertEquals(List.of("qmodel_latest", "lite"), service.liveModelIds(WORKSPACE, "qodercn"));
    }

    @Test
    void liveModelIdsIsEmptyRatherThanFallingBackToTheBuiltinList() {
        assertEquals(List.of(), service.liveModelIds(WORKSPACE, "claude"));
        assertEquals(List.of(), service.liveModelIds(WORKSPACE, null));
        verify(modelCatalogService, never()).read(anyLong(), anyString());

        when(modelCatalogService.read(WORKSPACE, "qoder")).thenReturn(new ProviderModelCatalogVO("qoder", List.of(), null));
        assertEquals(List.of(), service.liveModelIds(WORKSPACE, "qoder"));

        when(modelCatalogService.read(WORKSPACE, "qoder")).thenThrow(new IllegalStateException("redis down"));
        assertEquals(List.of(), service.liveModelIds(WORKSPACE, "qoder"));
    }

    @Test
    void resolveContextWindowAppliesThePageDefaultAndRejectsUnknownValues() {
        assertEquals("260000", service.resolveContextWindow(null));
        assertEquals("1000000", service.resolveContextWindow("1000000"));

        BizException ex = assertThrows(BizException.class, () -> service.resolveContextWindow("128000"));
        assertEquals("27003", ex.getCode());
        assertEquals("contextWindow 仅支持 1000000/400000/260000", ex.getMessage());
    }

    @Test
    void resolveReasoningEffortDependsOnTheSelectedModel() {
        assertEquals("medium", service.resolveReasoningEffort("qmodel_latest", null));
        assertEquals("high", service.resolveReasoningEffort("ultimate", " "));
        assertEquals("xhigh", service.resolveReasoningEffort("auto", "xhigh"));

        BizException ex = assertThrows(BizException.class, () -> service.resolveReasoningEffort("auto", "ultra"));
        assertEquals("27003", ex.getCode());
        assertEquals("reasoningEffort 仅支持 max/xhigh/high/medium/low/none", ex.getMessage());
    }

    @Test
    void chooseModelMirrorsThePageSelectionRules() {
        List<SelectOptionVO> models = List.of(SelectOptionVO.of("ultimate", "Ultimate"),
                SelectOptionVO.of("auto", "Auto"), SelectOptionVO.of("lite", "Lite"));

        assertEquals("lite", ExecutorLaunchOptionsService.chooseModel(models, "lite"));
        assertEquals("auto", ExecutorLaunchOptionsService.chooseModel(models, "gpt-5"));
        assertEquals("ultimate", ExecutorLaunchOptionsService.chooseModel(
                List.of(SelectOptionVO.of("ultimate", "Ultimate")), null));
        assertEquals("auto", ExecutorLaunchOptionsService.chooseModel(List.of(), "auto"));
    }

    @Test
    void theSameClientKindReadsEachWorkspaceCatalogIndependently() {
        when(modelCatalogService.read(100L, "qoder")).thenReturn(new ProviderModelCatalogVO("qoder",
                List.of(new ProviderModelCatalogItemVO("auto", "Auto (default)")), new Date(1L)));
        when(modelCatalogService.read(200L, "qoder")).thenReturn(new ProviderModelCatalogVO("qoder",
                List.of(new ProviderModelCatalogItemVO("auto", "Auto (default)"),
                        new ProviderModelCatalogItemVO("ultimate", "Ultimate")), new Date(2L)));

        ExecutorLaunchOptionsVO restricted = service.launchOptions(100L, "QODER_CLI");
        ExecutorLaunchOptionsVO complete = service.launchOptions(200L, "QODER_CLI");

        assertEquals(List.of("auto"), values(restricted.getModels()));
        assertEquals(List.of("auto", "ultimate"), values(complete.getModels()));
        assertEquals(List.of("auto"), service.liveModelIds(100L, "qoder"));
        assertEquals(List.of("auto", "ultimate"), service.liveModelIds(200L, "qoder"));
        assertEquals(List.of("auto"), values(service.models(100L, "qoder")));
        assertEquals(List.of("auto", "ultimate"), values(service.models(200L, "qoder")));
        verify(modelCatalogService, never()).read(200L, "qodercn");
    }

    @Test
    void aWorkspaceWithoutASnapshotGetsTheBuiltinFallbackNotAnotherWorkspacesList() {
        when(modelCatalogService.read(200L, "qoder")).thenReturn(new ProviderModelCatalogVO("qoder",
                List.of(new ProviderModelCatalogItemVO("ultimate", "Ultimate")), new Date()));
        // Workspace 100 has no snapshot at all.
        when(modelCatalogService.read(100L, "qoder"))
                .thenReturn(new ProviderModelCatalogVO("qoder", List.of(), null));

        assertEquals(ExecutorLaunchOptionsService.fallbackModels(), service.models(100L, "qoder"));
        assertEquals(List.of(), service.liveModelIds(100L, "qoder"));
        assertEquals(List.of("ultimate"), service.liveModelIds(200L, "qoder"));
    }

    private static List<String> values(List<SelectOptionVO> options) {
        return options.stream().map(SelectOptionVO::getValue).toList();
    }
}
