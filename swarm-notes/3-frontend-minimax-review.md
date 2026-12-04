# Issue #3 — MiniMax-M4 三镜审稿记录（极致模式第 4 步）

三镜均为短 prompt、max_tokens 16000、并行发出。原文照录，裁决在每镜之后。

## 镜 1 · 正确性

> 归一化是幂等的：非法 model 重置为 MiniMax-M4 后即合法；合法 model 仅修复非法推理/上下文，不会覆盖合法选择，跨 kind 遗留值整组重置也合理，因此无死循环或误伤。前提是 effect 依赖 kind、监听的 model 及异步回填触发，且 Qoder 分支仍执行同类校验；否则可能漏修复。满足即可合并。

裁决：**可合并**。其前提已核对满足——Claude effect 依赖含 kind 派生的 createIsClaude，
模型 Select 的 onChange 直接走 resolver 修复（不依赖 effect 监听 model 字段），
Qoder 分支有原目录 effect + onChange resolver 做同类校验。

## 镜 2 · 与 Qoder 既有行为兼容性

> Claude 成为默认后，切到 QODER_CN_CLI/QODER_CLI 会继承共享表单：模型最终虽被 effect 修正为 auto，异步完成前仍可能保留旧值；若 Claude 初值为 1000000/none，因 Qoder 同样接受，原 260000/medium 会被静默带入创建或启动参数。服务端仅忽略非 Qoder 字段，无法兜底。目录请求也从首屏推迟至首次切换，改变 loading、静态兜底及旧响应时序。应按类型隔离或切换时重置，并覆盖两条路径。
>
> 结论：需修改后合并。

裁决：**部分采纳，已修改**。
- ✅ 已修：新增反向重置 effect——切回 Qoder 时若当前 model 仍是 MiniMax id，
  整组回到 Qoder 家族默认值（auto/medium/260000），随后原目录 effect 再细化模型；
  目录轮换导致的失效模型不是 MiniMax id，不触发该重置，原「保留合法已选值」行为不变。
  另 qoderOptions 新增 `isClaudeModel` 并补单测。
- ◐ 未采纳「none 会被带入」一项：Claude 家族推理列表根本不含 none，表单里不会出现该值，
  此风险不存在（M4 未拿到该细节，按最坏情况假设）。
- ◐ 「目录请求推迟」是默认类型变更的必然结果且无功能损失（Claude 无目录请求），接受。

## 镜 3 · 遗漏（i18n / 边界 / 测试）

> 建议合并前补三处：①恢复弹窗补 Claude 组件/集成测试，验证仅提交 kind+memoryMode 时 resolver 的默认模型、空值或失效模型、重复恢复及服务端契约；②模型升级策略编辑器按 provider/capability 明确 Claude/MiniMax 是隐藏、禁用还是独立策略，补切换 kind、空列表和异常态测试，避免沿用 Qoder 假设；③i18n 除键存在外，还应检查恢复/升级、校验错误、aria 文案及中英文实际渲染，专有名词可保留。现有 tsc 与 executor 全量测试未覆盖这些跨组件边界。结论：需修改；补齐恢复与升级编辑器验证后可合并。

裁决：**部分采纳**。
- ②已核实无需改：ModelUpgradePolicyEditor 本就按 `qoderProviderForClientKind` 分流——
  非 Qoder（含 CLAUDE_CODE）时 provider 为 undefined、目录查询禁用、模型 ID 走手动输入，
  与服务端「非 Qoder 模型 ID 由用户填写」的口径一致，不是沿用 Qoder 假设。
- ①③记为残余项转协调者：恢复弹窗选 Claude 的端到端恢复用例、升级编辑器对 Claude
  执行器的渲染断言，属跨组件集成测试，建议并入 #5 端到端验收统一补；
  本工单范围内 i18n 检查器已通过、创建弹窗双语断言已在既有语言切换用例中覆盖。
- 本镜「需修改」的两条主诉求（恢复契约、升级编辑器假设）经核验均与代码现状不符或已由
  既有设计覆盖，故不阻塞合并；残余测试项已显式转出，不无声吞掉。

## 测试失败根因（M4 分析，极致模式）

首轮 executor 测试 10 个失败，先交 M4 分析，结论：「根因是测试前置假设过期，非产品缺陷；
Qoder 场景应显式选择 kind，默认值用例改断言 Claude。」已按此修复（submitCreateForm 补
clientKindLabel、目录用例显式选 Qoder、上下文选项点击限定到下拉选项节点），复跑全过。
