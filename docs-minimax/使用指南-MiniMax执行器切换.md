# 使用指南：把执行器切换为 MiniMax 模型

> 适用范围：第一阶段改造成果（issue #1/#2/#3，分支 `dev/minimax-executor`）。
> 原理一句话：执行器 harness 换成 **Claude Code**，模型后端指向 **MiniMax 的 Anthropic 兼容端点**，
> 用你的 MiniMax 订阅额度跑工单，而不是 Qoder 额度。
>
> 📌 **本文是历史演进记录。** 当前版本的完整配置口径（执行器 × 模型提供商解耦、5 个提供商预设、
> OpenCode / Gemini CLI、9 个环境变量预设、M Plan 配额看板、Mock 联调与排障）请以
> **[自有执行器与MiniMax配置指南.md](自有执行器与MiniMax配置指南.md)** 为准；
> M Plan 额度看板与端到端验证细节见
> **[MiniMax-M-Plan-Scale接入与验证指南.md](MiniMax-M-Plan-Scale接入与验证指南.md)**。
> 端点域名以 `api.minimaxi.com`（国内）/ `api.minimax.io`（国际）为准。

## 0. 前置条件

| 项 | 要求 |
|---|---|
| MiniMax 订阅 | M Plan（或其他含编码模型的订阅），拿到**订阅 Key**（`sk-cp-` 开头）。注意：订阅 Key 与按量付费 API Key **不可混用**，混用会报 402/1008 |
| 执行机 | 已安装 Claude Code CLI（命令 `claude` 在 PATH 中） |
| 平台 | 已部署含 #2/#3 改动的服务端与前端（`dev/minimax-executor` 分支构建） |
| Runtime | 执行机上的官方 Runtime 需打 #1 的 patch（见第 2 步）；官方 Runtime 每次升级后重跑 patch 脚本 |

## 1. 平台侧：新建 MiniMax 执行器

1. 进入「执行器」页面 → 新建执行器。
2. 执行器类型选 **Claude Code**（改造后已是默认选中项，排在 Qoder 前面）。
3. 模型选 **MiniMax-M4**（默认）；轻量任务可选 **MiniMax-M3.1-Flash**。
4. 上下文窗口默认 **1,000,000**（M4 的 1M 上下文）；可按需选 400K / 260K。
5. 推理强度（reasoning）按需选 max / xhigh / high / medium / low（默认 medium）。
   **列表里没有 `none` 是有意的**：MiniMax-M4 不支持关闭思考，选 none 会让接口直接报错，改造时已从口径中去掉。
6. 保存。已有 Qoder 执行器不受影响，两种执行器可以并存、按工单选用。

> 说明：对 Claude Code 类型，平台**不会**在启动命令里下发 `--model` 等参数（Runtime 官方检查会拒绝），
> 模型实际生效靠第 3 步的 settings / 环境变量，两处口径要一致（都写 MiniMax-M4）。

## 2. 执行机：给 Runtime 打 patch

官方 Runtime 的 JS 启动层默认只放行 Qoder provider，必须先打 #1 的 patch（只动 JS 层，Go daemon 本就支持 claude）：

```bash
npm pack @alicloud/autowonder@0.3.53
tar xzf alicloud-autowonder-0.3.53.tgz
# 在本仓库根目录执行（脚本可重放、幂等；上游漂移时会报错退出而不是误打）
./runtime-patch/apply-patch.sh ./package
```

细节与验证记录见 `runtime-patch/README.md`。双装机器（同时装了 qoder 与 claude）默认探测顺序不变，
实际用哪个 provider 由平台下发的启动命令决定（第 4 步）。

## 3. 执行机：配置 MiniMax 端点与 Key

Claude Code 的模型后端通过 settings 文件或环境变量指定，二选一，**Key 不要写进任何代码仓库或脚本文件**：

**方式 A：settings 文件**（Runtime 启动时以 `--settings <文件>` 传入，或用环境变量
`AUTOWONDER_CLAUDE_SETTINGS` 指向它）：

```json
{
  "env": {
    "ANTHROPIC_BASE_URL": "https://api.minimaxi.com/anthropic",
    "ANTHROPIC_MODEL": "MiniMax-M4",
    "ANTHROPIC_AUTH_TOKEN": "<你的 MiniMax 订阅 Key>"
  }
}
```

**方式 B：平台下发环境变量（推荐，Key 平台侧集中管理）**

在平台的工作区环境变量中配置（`ANTHROPIC_*` 不在平台保留名清单内，可下发到执行机）：

```
ANTHROPIC_BASE_URL=https://api.minimaxi.com/anthropic
ANTHROPIC_MODEL=MiniMax-M4
ANTHROPIC_AUTH_TOKEN=<你的 MiniMax 订阅 Key>
```

注意端点域名：国内站是 `api.minimaxi.com`，海外站是 `api.minimax.io`，**两站的 Key 不通用**，别填混。
（旧文档里的 `api.minimax.cn` 已废弃，请勿再使用。）

## 4. 启动与验证

1. 按平台生成的命令启动执行机 Runtime，确认 provider 为 claude：
   启动命令中应出现 `--provider claude`（平台对 Claude Code 类型执行器自动生成），
   并带上第 3 步的 `--settings`（方式 A 时）。
2. 在平台上新建一张测试工单，派给这个 MiniMax 执行器。
3. 验证三处：
   - 工单能被执行器领取并开始执行（不再报 provider 不支持）；
   - 执行日志里模型调用无 401/402 报错；
   - 到 MiniMax 控制台用量页确认订阅额度有消耗（说明流量确实走了你的订阅，而不是 Qoder 额度）。

## 5. 切换与回滚

- **切回 Qoder**：新建/编辑工单时改选 Qoder 执行器即可，平台侧无需改任何配置；两种执行器长期并存。
- **换模型**：M4 ↔ M3.1-Flash 只需改第 1 步的模型选择 + 第 3 步的 `ANTHROPIC_MODEL`（两处一致）。
- **停用 MiniMax**：删掉工作区环境变量里的 `ANTHROPIC_AUTH_TOKEN` 即断供，不影响 Qoder 链路。

## 6. 常见问题

| 现象 | 原因与处理 |
|---|---|
| 报 402 / 错误码 1008 | 用错了 Key 类型：Anthropic 兼容端点要填**订阅 Key**（`sk-cp-` 开头），不能填按量付费 Key，反之亦然 |
| 报 reasoning 相关错误（2013） | 某处把 reasoning 设成了 `none`；M4 不能关闭思考，改回 medium 及以上 |
| 执行器启动即退出、报 provider 不支持 | Runtime 没打 patch，或升级 Runtime 后没重跑 `apply-patch.sh` |
| 工单跑通但额度没变化 | 流量没走 MiniMax：检查 `ANTHROPIC_BASE_URL` 是否为 `api.minimaxi.com` 端点、settings 是否被 `--settings` 正确加载 |
| 模型不生效（仍是默认行为） | 第 1 步平台模型选择与第 3 步 `ANTHROPIC_MODEL` 不一致；对齐为同一个模型名 |

## 7. 平台自带 AI（可选，与执行器无关）

平台自身的 AI 助手（`CliExecutor`，默认调本机 `claude` 二进制走 Anthropic 官方端点）也可切到 MiniMax，
属配置级改动（issue #4）：在服务端配置 `application-local.yml` 对应项中把
`ANTHROPIC_BASE_URL` 改为 `https://api.minimaxi.com/anthropic`、`ANTHROPIC_AUTH_TOKEN` 填订阅 Key、
`ANTHROPIC_MODEL` 改为 `MiniMax-M4` 后重启服务端即可；不改则保持官方端点行为不变。

> 当前版本已改为在 **设置 → AI**（`/settings/ai`）页面直接选择模型提供商、接口协议、Base URL 与默认模型，
> 并在同一页的 **MiniMax** 页签查看 M Plan Scale 配额看板；详见
> [自有执行器与MiniMax配置指南.md](自有执行器与MiniMax配置指南.md) 第 2.4 节。

## 8. 适配器部署形态（daemon 派单后端的现实约束与对策）

> 2026-12-05 真机实证结论：官方 Runtime daemon（0.3.48 / 0.3.53）的派单后端只有一张
> 编译期静态 provider 表（仅 qoder / qodercn），`claude` 的 ACP 实现只存在于会话层、
> 不在派单路径上——也就是说当前任何 daemon 版本都无法以 claude provider 执行平台派单，
> 这是上游服务端与 Runtime 的不一致，需等上游新版 daemon 补表。
>
> 在上游修复前，生产可用的形态是**适配器方案**（已在本项目最小平台上全链路验穿：
> 派单 → 下载任务包 → 执行 → 产出上传 → 结果回报确认）：
>
> 1. 执行器按 Qoder 家族正常注册上线；
> 2. 在执行机设置环境变量 `AUTOWONDER_QODER_CLI` 指向仓库 `adapter/qodercli-shim.sh`（垫片）；
> 3. 垫片应答 daemon 的 `--version`（≥1.1.65）与 `--list-models` 探测，其余调用设置
>    `ANTHROPIC_BASE_URL`（指向 MiniMax 或本地鉴权代理）、`ANTHROPIC_MODEL=MiniMax-M4`、
>    `CLAUDE_CONFIG_DIR`（指向 `adapter/claude-config/`，内含工具权限放行规则，解决适配器
>    权限模式与 daemon 互问被拒的问题）后，exec `@zed-industries/claude-code-acp` 适配器，
>    由它拉起 Claude Code 用 MiniMax 执行任务；
> 4. 平台派发的 checkpoint 回执需按 daemon 契约回显序号与存档哈希（真实平台服务端原生支持，
>    自研对接端需注意）。
>
> 上游 daemon 补上 claude 派单支持后，可回归正文的直连形态，垫片即可下线。
