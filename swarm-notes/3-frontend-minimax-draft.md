# Issue #3 — MiniMax-M4 草案与采纳记录（极致模式第 1 步）

调用：`minimax_api.py chat --model MiniMax-M4 --max-tokens 16000`，短 prompt（要点式，未贴代码）。
M4 用量：prompt 466 / completion 6568（其中 reasoning 6290）tokens。

## M4 草案原文

> 1. **状态**：按 kind 维护 `defaultsByKind`，不共用默认值。打开/重开初始化为 `CLAUDE_CODE、MiniMax-M4、medium、1000000`；切换时用 `setFieldsValue` 同步覆盖模型、推理、上下文并清错误。切回 `QODER_CLI/QODER_CN_CLI` 均恢复 `auto、medium、260000`；提交按当前 kind 裁剪，避免隐藏旧值。
> 2. **数据源**：新增 `clientKindOptions.ts` 注册 kind→选项/默认值/加载器，`qoderOptions.ts` 原样复用。Claude 模型仅为 `MiniMax-M4/MiniMax-M3.1-Flash`、推理无 `none`，统一从 `launchOptions` 归一化；Qoder 目录、兜底及 `none` 档不改。kind 顺序服从服务端，Claude 第一。
> 3. **易漏点**：① 只过滤选项会残留旧 `none/auto/260000`，必须重置。② Qoder 异步目录可能晚到覆盖 Claude；按 kind 缓存并丢弃过期响应，列表加载/重开不能把默认改回 Qoder。③ 新标签、说明、校验、空态补中英 i18n，并回归两 Qoder 与 Claude 的默认值及 payload。

## 采纳 / 调整（Agent-Frontend 裁决）

- ✅ 采纳「按 kind 分开默认值 + 切换时整组重置」：用既有 `resolveQoderLaunchOptions` 模式新增
  `resolveClaudeLaunchOptions`，创建弹窗加 clientKind 监听 effect 做整组重置，防旧值串味（易漏点①）。
- ✅ 采纳「Claude 静态模型表、推理去 none、kind 顺序 Claude 第一」。
- ✅ 采纳易漏点②的防范：既有 Qoder 目录 effect 在 provider 非 qoder 时直接 return，Claude 的重置
  effect 与之互斥触发，不会被异步目录覆盖；实现后在测试中固定该行为预期。
- ✅ 采纳易漏点③：新增文案键 `claudeModel` / `selectClaudeModel` 双语入 executor 命名空间。
- ◐ 调整「新增 clientKindOptions.ts」：**不新建文件**。本仓库既有约定是 qoderOptions.ts 为
  选项单一来源、测试也从该文件导入 resolver；再拆一个注册表文件会割裂单一来源、扩大改动面。
  改为在 qoderOptions.ts 内新增 Claude/MiniMax 一节（文件头注释标明），保持导入路径不变。
- ◐ 调整「统一从 launchOptions 归一化」：**不接 launchOptions API**。前端现状从不调用该接口，
  模型选项走本地表 + Qoder 目录 API；Claude 侧按服务端 #2 的静态口径在本地镜像一份静态表，
  与现有架构一致，避免为一个静态列表新开一条请求链路。
