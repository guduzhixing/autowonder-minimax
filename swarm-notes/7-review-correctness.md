你是代码审稿人，只审「正确性」一镜。背景：Java 17 Spring 服务，把执行器家族判断重构为描述符注册表。

改动要点：
- 新增 record ExecutorProviderDescriptor：组件含 clientKind/provider/label/labelKey/descriptionKey/description、enum ModelSource{CATALOG,STATIC,FREEFORM}、List<SelectOptionVO> staticModels、defaultModel/defaultCreateModel、List<String> contextWindows、defaultContextWindow、List<String> reasoningEfforts、record LaunchArgPolicy{model,reasoningEffort,contextWindow,tokenAware}（常量 NONE 全 false、FULL 全 true、MODEL_AND_REASONING 仅 contextWindow/tokenAware 为 false）、catalogFeature、creatable。静态注册表 5 条：CLAUDE_CODE(STATIC MiniMax[NONE])、QODER_CLI/QODER_CN_CLI(CATALOG[FULL] catalogFeature=true)、CODEX_CLI 新增可创建(STATIC MiniMax[MODEL_AND_REASONING])、CURSOR_CLI(FREEFORM, creatable=false)。紧凑构造器对三个 List 做 copyOf 防御复制；静态索引建图时重复 kind/provider 抛 IllegalStateException。
- 五个服务改查表：Options 的可创建集合/provider 映射由注册表派生，launchOptions 按 modelSource 分支（CATALOG 读实时目录、STATIC 用静态表）；Config 的 toVo/resolve/requireCompleteConfig 按 launchArgPolicy 决定暴露与落库字段，升级模型校验仅 CATALOG 家族走目录校验；Command 的 argv 按 policy 组装（Qoder 四段、Codex 仅 --model/--reasoning-effort、Claude 无）；Dispatch 冻结模型复验仅 modelSource==CATALOG 时查目录；Catalog 服务的 provider/kind 映射改 catalogFeature 判定。

请列出正确性风险（最多 6 条，每条一行：风险点 + 触发条件 + 建议）。只输出清单，不要复述背景。
