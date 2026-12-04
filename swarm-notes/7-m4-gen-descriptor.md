请直接输出一个完整 Java 17 源文件（只要代码，不要解释）。

包：com.aliyun.autowonder.executor。类名：ExecutorProviderDescriptor（record）。

组件（顺序固定）：String clientKind, String provider, String labelKey, String descriptionKey,
ModelSource modelSource, List<String> staticModels, String defaultModel, String defaultCreateModel,
List<Integer> contextWindows, Integer defaultContextWindow, List<String> reasoningEfforts,
LaunchArgPolicy launchArgPolicy, boolean catalogFeature, boolean creatable。

嵌套类型：enum ModelSource { CATALOG, STATIC, FREEFORM }；
record LaunchArgPolicy(boolean model, boolean reasoningEffort, boolean contextWindow)，
含常量 NONE(false,false,false)、FULL(true,true,true)、MODEL_AND_REASONING(true,true,false)。

静态注册表（不可变 Map，按 clientKind 大写键）五条：
1. CLAUDE_CODE / provider=claude / labelKey=executor.option.client.claude_code.label / descriptionKey=executor.option.client.claude_code.description / STATIC / staticModels=[MiniMax-M4, MiniMax-M3.1-Flash] / defaultModel=MiniMax-M4 / defaultCreateModel=MiniMax-M4 / contextWindows=[1000000] / defaultContextWindow=1000000 / reasoningEfforts=[low, medium, high, xhigh, max]（无 none）/ NONE / catalogFeature=false / creatable=true
2. QODER_CLI / qoder / executor.option.client.qoder_cli.label / .description / CATALOG / staticModels 空 / defaultModel=qmodel_latest / defaultCreateModel=null / contextWindows=[1000000, 512000, 256000] / defaultContextWindow=260000 / reasoningEfforts=[none, low, medium, high, xhigh, max] / FULL / true / true
3. QODER_CN_CLI / qodercn / executor.option.client.qoder_cn_cli.label / .description / CATALOG / 空 / defaultModel=auto / null / 同 QODER 窗口 / 260000 / 同 QODER 推理 / FULL / true / true
4. CODEX_CLI / codex / executor.option.client.codex_cli.label / .description / STATIC / 同 CLAUDE 的 MiniMax 模型表 / MiniMax-M4 / MiniMax-M4 / [1000000] / 1000000 / [low, medium, high, xhigh, max] / MODEL_AND_REASONING / false / true
5. CURSOR_CLI / cursor / labelKey=null / descriptionKey=null / FREEFORM / 空 / defaultModel=null / null / 空 / null / [none, low, medium, high, xhigh, max] / NONE / false / false（仅历史识别，不可创建）

紧凑构造器：对三个 List 做 List.copyOf 防御复制（null 转空列表）。
静态方法：Optional<ExecutorProviderDescriptor> forClientKind(String raw)（trim+大写归一，null/空返回 empty）；
Optional<ExecutorProviderDescriptor> forProvider(String raw)（trim+小写比对）；
List<ExecutorProviderDescriptor> creatableKinds()（注册顺序过滤 creatable）；
List<String> staticModelOptions()（返回 new ArrayList<>(staticModels) 可变拷贝）。
注意：record 组件名 creatable 与静态方法不能同名冲突。
