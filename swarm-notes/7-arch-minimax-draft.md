# Issue #7 — MiniMax-M4 重构草案（前置）

## M4 草案原文（短 prompt，441 prompt tokens，正文 196 tokens）

> a) 描述符用 record（字段多），ClientKind/ModelSource 用枚举（需穷尽），策略用嵌套 record；注册表用静态不可变 Map（EnumMap 构建后 Map.copyOf），并防御复制、校验唯一键和默认值。
> b) 若有公开/跨模块调用，暂留 @Deprecated 的 is*Family 薄垫片仅委托查表，迁移后删除；否则直接删除。
> c) 三个坑：旧 family 的多 clientKind/null 归类及 CATALOG 空/失败回退改变；模型顺序、默认模型、上下文/推理校验改变；参数策略改变下发条件、顺序、重复或缺省。
> d) 测试断言键集等于 ClientKind 全集且重复注册失败；Qoder/Claude 逐字段匹配旧行为；Codex 为 STATIC 且只开 model/reasoning；并验不可变性、默认值、模型归属、未知键。

## 协调者（Agent-Arch）采纳情况

- ✅ 采纳：描述符用 record + 嵌套 LaunchArgPolicy record；ModelSource 用枚举；静态注册表不可变 Map + 防御复制。
- ◐ 调整：clientKind 不做枚举——它同时是数据库存量字符串与 MCP/REST 边界值，且注册表需容纳历史类型
  （CURSOR_CLI 这类已知但不可创建的类型），用字符串键 + 注册表校验更贴合现状；以注册表测试断言全集与自洽替代枚举穷尽性。
- ✅ 采纳：isQoderFamily/isClaudeFamily 保留为查表垫片（仓库内确有跨模块调用：ChiefOfStaffSetupService、McpToolService 等不在 #7 独占范围）。
- ✅ 采纳：三个坑全部写进等价性测试与自查清单（null/未知归类、目录回退、模型顺序与默认值、下发参数顺序）。
- ✅ 采纳：注册表测试按 d) 落地（四种可创建 + CURSOR 已知不可创建、字段自洽、未知拒绝、不可变性）。

## M4 直产代码（2026-12-04 22:53 协调者追加指令：M4 从草案/审稿升级为直产）

三单元均以短 prompt（要点+签名+约束）让 MiniMax-M4 直产完整代码，原始输出存本目录
`7-m4-gen-{descriptor,registry-test,codex-options-test}.out.txt`（JSON 原文）与 `.java.txt`（提取代码）。
提示词存 `7-m4-gen-*.md`。审校裁决如下（协调者注：三单元在我方收到追加指令前已按契约手写并通过主代码编译，
故按「M4 稿 vs 已落地稿逐项对版、以测试为准」方式执行升级指令）：

1. **ExecutorProviderDescriptor（M4 稿 196 行）——不采纳，保留已落地实现。** 差异要点：
   - M4 稿按提示词的简化签名生成：缺 `label`/`description` 组件（创建表单 SelectOptionVO 的兜底文案来源，
     ExecutorLaunchOptionsService.creatableClientKinds 实际调用）、`staticModels` 为 List<String>
     （实际须 List<SelectOptionVO>，模型选项带 label）、`contextWindows` 为 List<Integer>
     （实际为 List<String>，与 VO 及存量配置的字符串口径一致）、LaunchArgPolicy 缺第四维 `tokenAware`
     与 `sendsModelSettings()`（Qoder 的 token-aware argv 与「是否落库模型设置」是两个独立行为，消费方在用）、
     查找返回 Optional（实际消费方按 null 契约调用）。采纳 M4 稿将破坏已查表化的五个服务编译与行为等价。
   - 根源在我方提示词欠详（未给出 label/description、SelectOptionVO、tokenAware 等既有契约细节），非 M4 能力问题；
     其注册表结构（LinkedHashMap 保序、紧凑构造器防御复制、creatableKinds 过滤）与落地实现等价。
2. **注册表单元测试（M4 稿 255 行）——不采纳，保留已落地 ExecutorProviderDescriptorTest。**
   M4 稿针对上述简化 API 编写（Optional 断言、List<String> staticModels、List<Integer> 窗口），
   对真实描述符不可编译；覆盖面（四种可创建+顺序、自洽、policy 契约、无 none、未知拒绝、不可变性）
   与落地测试一一对应，无新增有效断言可摘。
3. **CODEX_CLI launchOptions 测试（M4 稿 18 行方法片段）——不采纳，保留已落地用例。** 三处事实性偏差：
   reasoningEfforts 顺序写成升序 [low..max]（实际注册表与改造前一致为 [max, xhigh, high, medium, low]）；
   defaultReasoningEffort 猜 "medium" 恰与实现一致纯属巧合，但 contextWindows 断言为 List<Integer>
   （实际 VO 为 List<String> 的 SelectOptionVO 列表），且使用 record 式访问器（实际 VO 为 getter 类），
   按其稿落盘不可编译。落地用例已按真实 VO API 写全（含 never 触碰目录 mock 的 verify）。

结论：本轮 M4 直产三稿均未过审校，代码以已落地版本为准、由 Maven 测试做最终裁决；
教训与 #1/#2 的「长 prompt 耗尽思考」互补——直产 prompt 必须携带既有类型的真实签名（组件/泛型/访问器风格），
否则产出是「对题但不对码」。三稿原文保留在本目录备查。
