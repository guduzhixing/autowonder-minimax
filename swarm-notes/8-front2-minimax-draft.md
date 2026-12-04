# Issue #8 — MiniMax-M4 草案与采纳记录（Agent-Frontend）

## M4 草案原文（短 prompt，max-tokens 16000）

**a) 描述符**
- `clientKind`、`family`、展示信息；注册表用显式有序数组：`CLAUDE_CODE, QODER_CN_CLI, QODER_CLI, CODEX_CLI`。
- `modelSource`：静态表引用，或远程 `load/cacheKey/fallback`；提供 `resolveModels(catalog)`。
- `defaults(catalog?)`（model/reasoningEffort/contextWindow）、推理与上下文约束（含 `allowNone`）、`normalizeSelection`。Claude/Codex 共用同一 MiniMax 表；Codex 为 M4、1M、无 `none`。描述符不持有 React 状态。

**b) 重置**
- 解析层提供纯 `switchSelection`，返回目标家族完整默认组；由 reducer/事件一次提交三字段，所有 `clientKind` 变化统一走该 action，不用页面 effect，kind 未变不重置。
- Qoder effect 只负责目录：按 kind 缓存，切换先用缓存/兜底；用请求令牌或 `AbortController`，响应必须匹配当前 kind 与 epoch。目录到达后只校验/修正受影响字段，保留合法用户值，非法才取默认；旧响应直接丢弃。

**c) 兼容层**
- `qoderOptions.ts` 做 facade，保留路径、导出名、类型、签名及 Promise/错误/兜底语义；显式 re-export，避免 `export *` 冲突。依赖方向为 facade→registry，MiniMax 表独立，避免循环依赖。
- 保持 CN 优先、目录优先、`none`、260000 等旧语义；内部共享表只读，兼容层不改变旧数组可变性/引用契约；审计新增 kind 后的穷举分支。

**d) 测试**
1. 注册顺序及 Claude/Codex 表引用同一对象。
2. 四家族默认值与选项边界（M4、1M、`none`、260000）。
3. 4×4 切换、快速往返、同 kind 不重置，三字段无残留。
4. Qoder 旧响应晚到、失败兜底、目录优先、切换回来。
5. 旧 API 的 TS/运行时回归，以及非法值归一化。

## 采纳裁决

- ✅ 采纳 a)：新建 `executorOptions.ts` 描述符注册表（clientKind / provider / modelSource / staticModels 引用 / defaultModel / defaultContextWindow / allowReasoningNone），Claude 与 Codex 的 staticModels 指向同一份 `MINIMAX_STATIC_MODELS` 常量（测试断言引用相等）。
- ✅ 采纳 b) 的「解析层纯函数返回完整默认组」：新增 `defaultLaunchOptionsForKind(kind)` 与 `resolveLaunchOptionsForKind(kind, model, current)`，页面重置时一次 setFieldsValue 提交三字段。
- ◐ 部分采纳 b) 的「不用页面 effect、改 reducer/action」：现有页面是 antd Form + 既有 effect 体系（#3 已验证），全量改 reducer 超出最小破坏范围；改为把两个既有重置 effect 推广到通用层（STATIC 家族统一重置 effect + Qoder 反向重置 effect），语义与草案一致（kind 变化才触发、整组提交）。Qoder 目录 effect 保持现状（其本身只做校验/修正、保留合法值，且按 provider key 拉取，不存在跨 kind 旧响应覆盖问题——该行为 #3 已有测试覆盖）。
- ✅ 采纳 c)：qoderOptions.ts 转 facade，显式逐个 re-export / 委托实现，导出名与签名不变；依赖方向 facade → executorOptions，executorOptions 不反向 import。
- ✅ 采纳 d) 1/2/3/5：新增 executorOptions.test.ts 覆盖注册顺序、共享表引用、四家族默认值、切换归一化、旧 API 回归（既有 qoderOptions.test.ts 保持全过即为回归证据）；d) 4 的目录时序已有 #3 存量用例覆盖，本轮补「切回 Qoder 时 MiniMax 残留被重置」的页面级用例。

## M4 直产代码（协调者 22:53 追加指令后补跑）

说明：本节三个单元的第一版在追加指令到达前已由我手写落盘并通过 tsc；追加指令后按要求让 M4 对同一批单元直产完整代码稿，我逐份审校，结论如下（不为换而换，已验证实现不做无谓替换）。

1. **i18n 英文文案**（codexModel / selectCodexModel）：M4 产出 `{"codexModel": "Codex model", "selectCodexModel": "Select a Codex model"}`，与已落盘文案逐字一致 → 视为采纳，无差异。
2. **CODEX_CLI 测试用例**（executorOptions.test.ts 对应 describe 块）：M4 稿覆盖点是已落盘用例的子集，且有一处真缺陷——`expect(options.reasoningEfforts).toEqual(['max','xhigh','high','medium','low'])` 把选项对象数组误断言为字符串数组，照抄必挂；另 `Object.values(EXECUTOR_PROVIDER_REGISTRY)` 对数组注册表写法迂回。→ 不采纳其文本，保留已落盘版本（其断言用 `.map(({value}) => value)` 且覆盖面更广：含 Qoder 描述符、未知 kind 抛错、反向归一化、facade 委托）。
3. **executorOptions 纯函数层**：M4 稿核心行为与已落盘实现等价（注册顺序、共享表引用、默认值、窗口 label 派生、归一化逻辑一致），但与代码库现状不兼容：① 自创字符串联合类型 `ExecutorClientKind`，与 api.ts 的 `ExecutorClientKindValue` 枚举脱钩；② `descriptorForClientKind` 返回 `| undefined` 而非抛错，会把未定义处理扩散到全部调用点；③ 缺 facade 必需导出（`qoderProviderForClientKind`、`optionsForClientKind`、`MINIMAX_DEFAULT_MODEL`、`isClaudeModel` 别名等），照抄将打断 ModelUpgradePolicyEditor 与页面的既有引用。→ 不整体采纳，保留已落盘实现；其 `CATALOG_DEFAULT_MODEL` 命名常量写法更清晰，但仅属风格差异，不值得为此动已验证代码。

## 测试失败根因（M4 分析 + 本地 base 对照实证）

- 全目录首跑 245 过 / 6 失败。M4 根因分析要点：637s 约为常态 3 倍、15s 固定阈值最敏感，环境慢嫌疑最大；须先补齐失败清单，再用 base/HEAD 同环境对照判别，仅放宽 timeout 不能排除性能回归。
- 实证结果：① 1 条为我漏改的旧断言（断言 Codex 不应出现），已修复；② ExecutorListPage.test.tsx 单文件复跑 183/185，剩余 2 条在未改动的基线提交 8f7c0cf 上同样失败——「switches a routed create draft」基线 16408ms / 改后 16374ms，同为 15s 超时；「preserves edited options when saving after a model switch」基线与改后均在展开分组的 `ant-collapse-item-active` 类名断言处失败（jsdom 动画时序 flake）。→ 两条均判环境 flake、非本次回归，不在本工单内修（基线问题，归协调者知悉）。
- 其余 executor 测试文件 8 个 66/66 全过（含新增 executorOptions.test.ts 与存量 qoderOptions.test.ts）。
