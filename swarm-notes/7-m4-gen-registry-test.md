请直接输出一个完整 Java 17 JUnit 5 测试类源文件（只要代码，不要解释）。

包：com.aliyun.autowonder.executor。类名：ExecutorProviderDescriptorTest。

被测 API（已存在，按此签名写测试）：
- record ExecutorProviderDescriptor(String clientKind, String provider, String labelKey, String descriptionKey, ModelSource modelSource, List<String> staticModels, String defaultModel, String defaultCreateModel, List<Integer> contextWindows, Integer defaultContextWindow, List<String> reasoningEfforts, LaunchArgPolicy launchArgPolicy, boolean catalogFeature, boolean creatable)
- enum ModelSource { CATALOG, STATIC, FREEFORM }
- record LaunchArgPolicy(boolean model, boolean reasoningEffort, boolean contextWindow)，常量 NONE/FULL/MODEL_AND_REASONING
- 静态：Optional forClientKind(String)（大小写/空白不敏感）、Optional forProvider(String)、List creatableKinds()、实例 List<String> staticModelOptions()
- 注册表事实：可创建恰为 [CLAUDE_CODE, QODER_CLI, QODER_CN_CLI, CODEX_CLI]（顺序即创建顺序）；CURSOR_CLI 已注册但 creatable=false；CLAUDE_CODE 与 CODEX_CLI 为 STATIC、staticModels=[MiniMax-M4, MiniMax-M3.1-Flash]、defaultModel=MiniMax-M4、contextWindows=[1000000]、reasoningEfforts 不含 "none"；CODEX_CLI 的 launchArgPolicy=MODEL_AND_REASONING；QODER 两家 CATALOG 且 catalogFeature=true、policy=FULL；CLAUDE_CODE policy=NONE；CURSOR_CLI 为 FREEFORM。

测试须覆盖：①creatableKinds 恰为四种且顺序正确；②每个描述符字段自洽（creatable 者 labelKey/descriptionKey 非空；STATIC 者 staticModels 非空且含 defaultModel；CATALOG 者 staticModels 空；reasoningEfforts 非空；defaultContextWindow 若非空须在 contextWindows 内）；③policy 契约（NONE 全 false、FULL 全 true、MODEL_AND_REASONING 仅 contextWindow 为 false）；④MiniMax 两家 reasoningEfforts 不含 none；⑤未知 kind（QODER_WEB、空串、null）forClientKind 返回 empty，未知 provider 返回 empty；⑥不可变性（staticModels().add 抛 UnsupportedOperationException；staticModelOptions() 返回的拷贝可改且不影响描述符）。
