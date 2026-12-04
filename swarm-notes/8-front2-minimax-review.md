# Issue #8 — MiniMax-M4 三镜审稿与裁决（Agent-Frontend）

审稿方式：同一改动要点底稿、三路并行短 prompt（正确性 / 兼容性 / 遗漏），M4 独立出镜；裁决由 Agent-Frontend 结合代码实证做出。

## 镜1 · 正确性

M4 结论：未发现可确认的正确性风险——四家族默认值、STATIC/CATALOG 分流、推理 none 边界、Qoder ultimate 的 effort 规则语义一致；整组归一避免非法模型与旧窗口/effort 混用；页面 effect 已按 STATIC 家族门控且有双向切换用例；两条失败均可在未改基线复现，不构成回归。

**裁决：接受，无修改。**

## 镜2 · 兼容性

- 「Qoder 目录优先/空异常才兜底未明确测试（中）」→ **驳回（已有覆盖）**：qoderOptions.test.ts 存量用例覆盖目录为空时回退静态表（falls back to the static Qoder model table when the catalog is empty），页面存量用例覆盖目录驱动的选项与预览；facade 的 QODER_MODELS 兜底表位置与语义未动，ModelUpgradePolicyEditor.test.tsx 全过。
- 「Claude 整组归一可能比旧 effect 多改 effort/context（低）」→ **驳回（已有覆盖）**：resolveLaunchOptionsForKind 只回退非法值、合法值（260000 等）原样保留，executorOptions.test.ts 有逐项断言；页面双向切换用例断言切回后整组为家族默认、无残留。
- 「facade 可选参数 undefined / 抛错 / 返回引用语义未锁定（低）」→ **部分接受（记录）**：全部真实 kind（服务端枚举内）行为与旧实现一致且有测试；抛错仅发生在枚举外 kind，见下一条处理。
- 「注册表外 kind 抛错可能使新链路崩溃（高）」→ **部分接受并已加固**：实证审计全部调用点——resolveLaunchOptionsForKind 仅在 STATIC 门控内调用、facade 内部只传 Qoder 常量 kind；唯一无条件调用是页面渲染期的 `optionsForModel(clientKind, …)`，其 clientKind 受创建表单可选集约束本不可为枚举外值，但为消除理论风险已改为仅 STATIC 家族时才计算（非 STATIC 复用 qoderModelOptions），渲染期不再对注册表外 kind 做解析。descriptorForClientKind 保持抛错语义：注册表是封闭集合，静默降级反而会掩盖前后端枚举不一致，属有意设计。
- 「顺序/共享常量（无）」→ 接受，无修改（共享表只读使用，测试断言引用相等）。

## 镜3 · 遗漏

- 「启动契约：STATIC 家族启动弹窗不展示模型字段，须验证启动读取已保存 options 且服务端接受 Codex 的 kind/provider/model（高）」→ **接受为跨工单事项**：前端行为与 #3 的 Claude 口径一致（启动弹窗非 Qoder 家族不展示模型字段，沿用已保存配置），Codex 的服务端启动参数下发属 #7 描述符 launchArgPolicy 与 #5 端到端验收范围，不在本工单文件独占范围内改动；已在本记录标注，归协调者在 #5 验证。
- 「编辑回显/旧记录迁移未覆盖（中）」→ **驳回（无此入口）**：本页面不存在执行器启动选项的编辑流（#3 基线同样没有），创建即唯一写入路径；无旧 Codex 记录可迁移（新家族）。
- 「硬编码清单审计：升级策略/筛选/图标/isClaude 等仍需审计（中）」→ **部分接受（已审计）**：选项解析相关硬编码已全部收敛注册表；页面余下的 clientKindMap 是全枚举的展示元数据（名称/图标，含不可创建家族），与选项解析无关且按契约不在本工单收敛范围；ModelUpgradePolicyEditor 经 facade 的 qoderProviderForClientKind 工作，其 provider 映射已由注册表派生。
- 「QODER_MODELS 只在 facade、通用入口直读 descriptor 时兜底分叉（中）」→ **驳回（设计如此且无分叉路径）**：目录兜底是 CATALOG 家族专属语义，按契约留在 facade；页面对 CATALOG 家族只走 facade 函数（qoderOptionsForModel 等），通用层 optionsForModel 仅用于 STATIC 家族，不存在两条路径算出不同结果的入口。
- 「未测路径：同家族换模归一、catalog 空/失败、脏值、facade/通用一致性（中）」→ **驳回（已有覆盖）**：同家族换模与脏值归一在 executorOptions.test.ts（resolve 系列用例）；catalog 空回退在 qoderOptions.test.ts；facade 委托一致性在 executorOptions.test.ts 的 facade describe 块；catalog 失败/加载中由页面存量用例覆盖。
- 「i18n 漏键（低）」→ **驳回**：check:i18n 通过且 baseline 未动；Codex 名称走既有 clientKindMap 的服务端枚举展示（非前端文案），模型标签/校验两键已中英成对新增。

## 审稿后改动汇总

仅 1 处加固：ExecutorListPage.tsx 中 staticModelOptions 改为仅 STATIC 家族时经通用层计算。改后 tsc -b 通过，executorOptions/qoderOptions 两测试文件 25/25 通过。
