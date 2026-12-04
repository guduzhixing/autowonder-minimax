请直接输出 Java 代码片段：一个 JUnit 5 测试方法（只要该方法代码，不要类壳、不要解释）。

上下文（已存在）：测试类 ExecutorLaunchOptionsServiceTest，字段：
- ExecutorLaunchOptionsService service = new ExecutorLaunchOptionsService(catalogService)，其中 catalogService 是 ProviderModelCatalogService 的 Mockito mock。
- record ExecutorLaunchOptionsVO(String clientKind, String provider, List<ModelOptionVO> models, String defaultModel, List<String> reasoningEfforts, String defaultReasoningEffort, List<Integer> contextWindows, Integer defaultContextWindow)
- record ModelOptionVO(String value, String label, String description)
- 方法：service.launchOptions(String clientKind) 返回 ExecutorLaunchOptionsVO；service.isCreatableClientKind(String) 返回 boolean。

要写的测试方法名：launchOptionsForCodexUseStaticMiniMaxModelsWithoutCatalog。
断言目标（CODEX_CLI 的 launchOptions 行为）：provider="codex"；models 恰为 [MiniMax-M4, MiniMax-M3.1-Flash] 且第一项 label 含 "default"；defaultModel="MiniMax-M4"；reasoningEfforts=[low, medium, high, xhigh, max]（不含 none）；defaultReasoningEffort="medium"；contextWindows=[1000000]；defaultContextWindow=1000000；且 verify(catalogService, never()).getSnapshot(anyString())（STATIC 家族不得触碰实时目录 mock）。需要 import 的静态方法（Mockito verify/never/anyString、JUnit Assertions）假定类里已有同类测试在用，直接使用即可。
