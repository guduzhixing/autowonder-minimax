# #7 三镜审稿（MiniMax-M4，2026-12-04）与逐条裁决

原始输出：`7-review-{correctness,compat,omission}.out.txt`（JSON）/`.txt`（正文）。
正确性镜首发正文为空（M4 思考耗尽输出的老问题），以短 prompt+16000 tokens 重发成功（`7-review-correctness2.*`）。
三镜均为「要点级」审查（按短 prompt 教训未贴全文 diff），裁决以实际代码与测试为准。

## 正确性镜（重发稿 5 条）——全部已覆盖，无代码变更
1. 注册表不变量/未命中 NPE：静态建图重复 kind/provider 即抛 IllegalStateException；未命中统一走 requireDescriptor 抛 17009，非空指针。已覆盖。
2. FREEFORM 误入静态表分支：launchOptions 入口先 requireCreatableClientKind，CURSOR_CLI(FREEFORM) 直接被拒、到不了模型分支；Config validatePolicy 仅 CATALOG 走目录校验与改造前等价。已覆盖。
3. creatable 非最终门禁：创建链路（ExecutorService/Config resolveForCreate/MCP）统一经 requireCreatableClientKind，CURSOR 拒绝有测试。已覆盖。
4. policy 变窄残留旧字段：requireCompleteConfig 对不下发字段置 null、resolve 仅按 policy 落库、toVo 按当前 policy 暴露（readStoredConfig CURSOR 样本已验）；且平台内 clientKind 创建后不可切换 family，触发条件不成立。已覆盖。
5. argv 值约束：组装前经 requireCompleteConfig 校验；Codex 精确两参有命令测试。已覆盖。

## 兼容性镜（6 条）——全部已覆盖或属本工单明示变更
1. 真值表漂移：isQoderFamily 垫片=catalogFeature 判定（Qoder 两家 true、余 false，与旧集合一致），isClaudeFamily 保留；注册表测试固定每 kind 字段。已覆盖。
2. launchOptions/argv 漂移：既有 Options(30)/Config/Command 测试即黄金断言，改造前后未改（除 CODEX 新增），全过。已覆盖。
3. 配置存取回归：ConfigServiceTest 旧夹具全套（存/读/recovery）通过。已覆盖。
4. CURSOR 历史行误伤：解析（forClientKind）与创建资格（creatable）严格分离，CURSOR 行读取用例在册。已覆盖。
5. 列表顺序/可变性：顺序与旧常量逐项一致（注册表测试断言），紧凑构造器 copyOf+staticModelOptions 新拷贝防篡改。已覆盖。
6. 17009 文案变更：契约明示改四值，原三值顺序不变、CODEX_CLI 追加末尾；全仓断言已同步（含 MCP 三处，见测试记录）。明示变更，接受。

## 遗漏镜（6 条）——范围内不成立或已覆盖
1. 其他硬编码白名单：grep 主代码复核，除描述符注册表与参数化 17009 文案外无三值集合残留；范围外调用方走垫片为契约允许。已核验。
2. 大小写/别名：forClientKind 做 trim+大写归一且有测试；provider 精确匹配与改造前一致。已覆盖。
3. creatable 强制：见正确性镜第 3 条。已覆盖。
4. 结构不变量：建图重复即抛 + 注册表自洽测试。已覆盖（其建议的 TS 式 satisfies 不适用于 Java）。
5. 等价性测试：三家族既有测试全量保留并通过，即逐家族×服务等价锁定。已覆盖。
6. 未知类型失败契约：requireDescriptor 统一 17009，未知 kind/provider 拒绝有测试。已覆盖。

## 测试记录
- 首跑（executor.** + Dispatch + Mcp）：790 run，3 failures——均为 McpToolServiceTest 把可创建列表写死三值
  （listExecutorClientKinds/parity schema/fail-closed 三处），系新增 CODEX_CLI 的预期行为变化，
  已按四值（含 label 列表追加 "Codex CLI"）最小更新该测试文件后复跑。
- 其余全部通过：ExecutorProviderDescriptorTest 7/7、ExecutorLaunchOptionsServiceTest 30/30、
  ExecutorLaunchConfigServiceTest、ExecutorLaunchCommandServiceTest、ProviderModelCatalogServiceTest 25/25、
  ExecutorServiceTest 68/68、ExecutorI18nBoundaryTest、DispatchModelSelectionServiceTest 等。
- 首跑另有一处我方测试编译错误（DescriptorTest 误用实例方法为静态），已修，与产品代码无关。
- 复跑 McpToolServiceTest：396/396 全过，BUILD SUCCESS。合计口径：executor 包 + dispatch + mcp 共 790 个测试全绿（另 1 skipped 为既有）。
