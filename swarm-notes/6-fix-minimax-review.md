# Issue #6 — 三镜审稿（MiniMax-M4）与逐条裁决（Agent-Fix）

审稿对象：HarnessPreviewService 修复（resolveCatalog + 静态目录分支）+ 新增/补强测试。
测试证据：首轮 HarnessPreviewServiceTest 22 + executor 相关 156 = 178 全过、BUILD SUCCESS；补强断言后复跑 HarnessPreviewServiceTest 22/22、BUILD SUCCESS。

## 正确性镜

M4 结论：**可合并**，问题清单为空。
裁决：采纳，无异议。

## 兼容性镜

M4 结论：需修改（2 高 3 中）。逐条裁决：

1. **[高] STATIC_CATALOG 是新增线协议值，grep main 不能覆盖枚举/schema/前端/脚本/旧消费者** —— **不成立（已全仓核查）**：对 `src`、`frontend`、`e2e-tests`、`scripts` 全量 grep `modelSource`，除 HarnessPreviewService 写入与测试断言外零读取方；不存在枚举白名单、schema 校验或前端分支消费该字段。快照 JSON 只是多了一个字符串值。
2. **[高] Claude 快照使下游从预检失败转为实际创建执行器，跨版本初始化器接受性未证** —— **属预期行为变更，即本 bug 的修复目标**：此前 CLAUDE_CODE 预检 100% 失败。已读码核实 HarnessInitializationService（第 588 行）直接读快照 spec 的 `model` 建执行器，不按 modelSource 分支、不重查目录。本仓库为单体部署，无跨版本混部场景，不阻塞。
3. **[中] modelSource 无读取方，静态清单变更后可能按失效模型建执行器** —— **与既有冻结语义一致，非回退**：快照按预检时刻目录冻结、30 分钟 TTL，Qoder 实时目录路径同样不在消费时重验，两家族行为对称。
4. **[中] 清单外 override 冲突码由 MODEL_CATALOG_UNAVAILABLE 变为 MODEL_OVERRIDE_UNAVAILABLE；若复用「实时目录」措辞会误述** —— **部分成立、已处理**：冲突码与 Qoder 同情形口径一致，正是任务要求的「与现有语义一致」；文案已按目录类型区分（静态时为「不在静态目录中」），M4 此条基于未见该细节的旧描述。
5. **[中] 缺新 source 的序列化往返与 preview→初始化端到端测试** —— **部分采纳**：已补强默认用例，断言快照 JSON 读回的 executors 模型与来源（序列化往返在本服务内闭环）；preview→initialization 全链路集成超出本工单独占范围，记为残余项转 #5 端到端验收。

## 遗漏镜

M4 结论：需修改（多条标阻塞）。逐条裁决：

1. **[高] WorkspaceConfigurationService 等其他 preview 入口未审计** —— **不成立（已核查）**：该类只持有 HarnessTemplateCatalog（模板目录），不接触 provider 模型目录，且其构造注入的正是 HarnessPreviewService 本身，配置快照复用同一预检路径。全仓 `liveCatalog` 消费方仅 HarnessPreviewService 与 McpToolService 的工具描述后缀拼接（仅 qoder/qodercn、非校验门禁，已逐行核对）。
2. **[高] 其他已支持的非 Qoder 类型仍会恒挂** —— **不成立**：`requireCreatableClientKind` 已把可创建类型限定为 CLAUDE_CODE/QODER_CLI/QODER_CN_CLI，preview 入口先过此门禁，既有测试 `rejectsUnknownOnboardingAndInvalidClientKind` 覆盖非法类型拒绝，不存在「其他已支持类型」。
3. **[中] preview 与 launchOptions 的 Claude 判定集合一致性未证** —— **已由构造保证**：两处都调用同一个 `ExecutorLaunchOptionsService.isClaudeFamily(provider)`，provider 同出 `resolveProvider`，无第二套判定逻辑。
4. **[高] HarnessInitializationService 未适配 STATIC_CATALOG、可能重查目录或族匹配** —— **不成立（已读码）**：该服务不读 modelSource、只读 model（第 588 行），无重查目录/族匹配逻辑。
5. **[高] 新 source 的 JSON/持久化/schema/客户端兼容未验证** —— 同兼容性镜第 1 条，零读取方，不成立。
6. **[高] 缺 preview→快照→initialization 集成测试** —— **部分采纳为残余项**：已补快照 JSON 读回断言；全链路集成归 #5。
7. **[高] 缺快照生成后静态目录变化的消费测试** —— **不成立为缺陷**：冻结语义即按快照内容启动（30 分钟 TTL），与 Qoder 路径对称；模型失效的显式失败属执行器创建/启动阶段既有校验，不在预检职责内。
8. **[中] MiniMax-M4 硬编码默认值缺不变量** —— **不成立为漂移风险**：preview 与 launchOptions 共用同一类中的 `MINIMAX_DEFAULT_MODEL` 常量与 `claudeModels()` 清单（单一来源），且静态分支有 find 守卫：默认模型不在清单时报 MODEL_UNAVAILABLE、不生成快照。
9. **[中] 缺 preview 与 launchOptions 模型集合双向一致性测试** —— **部分采纳为残余建议**：两者同源同一静态清单，构造上一致；未来 launchOptions 若增加过滤规则需补契约测试，记入残余项。
10. **[中] 静态清单为 null/空/缺默认模型的守卫未测** —— **守卫已有**：`find` 对 models==null 返回 null，默认分支报 MODEL_UNAVAILABLE、override 报 MODEL_OVERRIDE_UNAVAILABLE，conflicts 非空即不生成快照。清单为静态常量、运行时不可为空，在不改生产代码的前提下无法构造该状态，不另加测试。
11. **[中] override 边界：显式指定默认模型应保持 MODEL_OVERRIDE** —— **已采纳并补测**：`claudeOverrideInsideStaticCatalogIsFrozen` 增加 AW_AUTO_FS_DEV 显式覆盖 MiniMax-M4、断言来源仍为 MODEL_OVERRIDE；null/空白 override 的拒绝由既有 `blankModelOverrideIsRejected` 等用例覆盖（两家族共用同一 overrideFor 路径）。
12. **[中] 缺 Qoder 与 Claude 混合预览用例** —— **不成立**：一次 preview 只有一个 clientKind、全角色同类型，不存在混合场景。
13. **[低] 快照不应引用可变模型列表** —— **已由实现保证**：resolveCatalog 每次构造新 VO 与新 item 列表，快照内容在 preview 内即序列化为 JSON 字符串落库，不持有引用。

## 总结论

三镜裁决后**无阻塞项**。采纳的补强（快照 JSON 读回断言、显式默认模型 override 断言）已落地并复跑通过。
残余项（转 #5 端到端验收）：① preview→快照→初始化全链路集成验证；② 若 launchOptions 未来对静态清单加过滤规则，补 preview/launchOptions 模型集合契约测试。
