# 自有执行器与 MiniMax 配置指南

> 适用范围：AutoWonder Community 多连接器版（v1.0.0 及后续）。
> 目标读者：需要在自有执行机上接入**自有执行器**（Claude Code / Codex CLI / OpenCode / Qoder CLI 等），
> 并把模型后端指向 **MiniMax M Plan Scale（月度会员）** 或其他自有模型提供商的部署者。
> 覆盖内容：架构总览 → 快速上手 → 自有执行器配置全攻略 → 本地验证与 Mock 联调 → 常见问题排查。

配套文档：

* [MiniMax-M-Plan-Scale接入与验证指南.md](MiniMax-M-Plan-Scale接入与验证指南.md) — M Plan 额度看板与端到端验证细节
* [使用指南-MiniMax执行器切换.md](使用指南-MiniMax执行器切换.md) — 从 Qoder 切到 MiniMax 的整体流程
* [多连接器配置指南.md](多连接器配置指南.md) — 多连接器配置总览
* [executor-provider-contract.md](executor-provider-contract.md) — 执行器 Provider 描述符契约

---

## 目录

1. [架构总览：执行器与模型提供商解耦](#1-架构总览执行器与模型提供商解耦)
2. [快速上手：MiniMax M Plan Scale 接入](#2-快速上手minimax-m-plan-scale-接入)
3. [自有执行器配置全攻略](#3-自有执行器配置全攻略)
4. [切换其他自有模型提供商](#4-切换其他自有模型提供商)
5. [本地验证与 Mock 联调](#5-本地验证与-mock-联调)
6. [常见问题排查](#6-常见问题排查)

---

## 1. 架构总览：执行器与模型提供商解耦

AutoWonder 把「**谁来执行工单**」和「**用哪个模型执行**」拆成两个正交维度：

```
工单 ──► 执行器（clientKind）              ──► 模型提供商（modelProvider）
        CLAUDE_CODE / CODEX_CLI /               minimax_cn / minimax_global /
        OPENCODE / QODER_CLI /                  anthropic / openai / custom
        QODER_CN_CLI / GEMINI_CLI                       │
                │                                        ├─ 接口协议（anthropic / openai）
                │                                        ├─ Base URL
                │                                        └─ 模型 ID（目录 / 静态表 / 手填）
                └─► Runtime provider
                    （claude / codex / opencode / qoder / qodercn / gemini）
```

* **执行器**决定 harness（CLI 形态）、Runtime `--provider` 值、启动参数下发策略与可选模型来源。
* **模型提供商**决定接口协议、Base URL、建议模型清单与凭据环境变量名。
* 两者通过描述符注册表组合，**新增一种执行器 = 新增一条描述符**；新增一种模型提供商 = 新增一条预设。
* 密钥**不在这两层里**：模型提供商只声明「凭据应该放在哪个环境变量」，实际密钥由工作区环境变量或执行机用户级 profile 提供。

### 1.1 执行器注册表

服务端 `ExecutorProviderDescriptor` 与前端 `EXECUTOR_PROVIDER_REGISTRY` 保持镜像：

| clientKind | Runtime provider | 模型来源 | 默认模型 | 默认上下文 | 推理档位 | 启动参数下发 | 支持模型提供商 | 默认协议 | 默认提供商 | 可新建 |
|---|---|---|---|---|---|---|---|---|---|---|
| `CLAUDE_CODE` | `claude` | FREEFORM | `MiniMax-M4` | 1,000,000 | 无 `none` | 全不下发 | 是 | `anthropic` | `minimax_cn` | 是 |
| `CODEX_CLI` | `codex` | FREEFORM | `MiniMax-M4` | 1,000,000 | 无 `none` | `--model` + `--reasoning-effort` | 是 | `openai` | `minimax_cn` | 是 |
| `OPENCODE` | `opencode` | FREEFORM | `MiniMax-M4` | 1,000,000 | 无 `none` | 全不下发 | 是 | `openai` | `minimax_cn` | 是 |
| `QODER_CLI` | `qoder` | CATALOG | `qmodel_latest` | 260,000 | 全量（含 `none`） | 全下发 | 否 | — | — | 是 |
| `QODER_CN_CLI` | `qodercn` | CATALOG | `qmodel_latest` | 260,000 | 全量（含 `none`） | 全下发 | 否 | — | — | 是 |
| `GEMINI_CLI` | `gemini` | FREEFORM | 无默认 | 1,000,000 | 全量 | 全不下发 | 是 | `openai` | `custom` | 否（见下） |
| `CURSOR_CLI` | `cursor` | FREEFORM | 无默认 | 260,000 | 全量 | 全不下发 | 否 | — | — | 否（历史识别） |

要点：

* **模型来源**：`CATALOG` 走 Qoder 实时模型目录协议；`FREEFORM` 由用户从建议清单里选或**直接手填模型 ID**
  （校验正则 `^[A-Za-z0-9][A-Za-z0-9._:/@+-]{0,127}$`）；`STATIC` 为固定静态表（当前注册表未使用）。
* **推理档位**：默认 `max / xhigh / high / medium / low`；`MiniMax-M4` 不支持关闭思考，所以 MiniMax 家族**不含 `none`**。
* **启动参数下发**：Runtime 官方只允许 `codex` 与 Qoder 家族使用 `--model` / `--reasoning-effort`，
  `--context-window` 仅 Qoder 家族，`--settings` 仅 `claude`。因此 `CLAUDE_CODE` 与 `OPENCODE` 的模型
  **只能靠环境变量 / settings 生效**，创建执行器时选的模型必须与执行机上的环境变量口径一致。
* **`GEMINI_CLI`** 默认不可新建（仅识别历史数据），可通过部署配置 `autowonder.executor.creatable-kinds` 打开。
* **Qoder 家族不支持模型提供商**：模型走 Qoder 自家目录，用的是 Qoder 额度，不是 MiniMax 订阅额度。

### 1.2 模型提供商预设

服务端 `ModelProviderPreset` 与前端 `MODEL_PROVIDER_PRESETS` 保持镜像：

| 预设 ID | 支持协议 | Anthropic Base URL | OpenAI Base URL | 默认模型 | 建议模型清单 | 凭据环境变量 | 必须填 Base URL | 支持 M Plan 用量 |
|---|---|---|---|---|---|---|---|---|
| `minimax_cn` | `anthropic`（默认）/ `openai` | `https://api.minimaxi.com/anthropic` | `https://api.minimaxi.com/v1` | `MiniMax-M4` | `MiniMax-M4`、`MiniMax-M3.1-Flash`、`MiniMax-M2.7`、`MiniMax-M2.7-highspeed`、`MiniMax-M2.5`、`MiniMax-M2.5-highspeed`、`MiniMax-M2.1` | `ANTHROPIC_AUTH_TOKEN` / `OPENAI_API_KEY` | 否 | 是 |
| `minimax_global` | `anthropic`（默认）/ `openai` | `https://api.minimax.io/anthropic` | `https://api.minimax.io/v1` | `MiniMax-M4` | 同上 | `ANTHROPIC_AUTH_TOKEN` / `OPENAI_API_KEY` | 否 | 是 |
| `anthropic` | `anthropic` | `https://api.anthropic.com` | — | `claude-sonnet-4-5` | `claude-sonnet-4-5`、`claude-opus-4-1`、`claude-haiku-4-5` | `ANTHROPIC_API_KEY` | 否 | 否 |
| `openai` | `openai` | — | `https://api.openai.com/v1` | `gpt-5-codex` | `gpt-5-codex`、`gpt-5`、`gpt-5-mini` | `OPENAI_API_KEY` | 否 | 否 |
| `custom` | `anthropic`（默认）/ `openai` | 由用户填写 | 由用户填写 | 无（必填模型） | 空（全部手填） | `ANTHROPIC_AUTH_TOKEN` / `OPENAI_API_KEY` | **是** | 否 |

要点：

* `anthropic` 与 `openai` 两个官方预设**与协议强绑定**（选 `anthropic` 就不能切 `openai` 协议，反之亦然）；
  `minimax_cn` / `minimax_global` / `custom` 支持双协议，由「接口协议」字段决定取哪个 Base URL。
* 只有 `minimax_cn` / `minimax_global` 支持 **M Plan 用量看板**（`supportsPlanUsage`）。
* `custom` 预设必须填写以 `http://` 或 `https://` 开头的 Base URL（长度 ≤ 512）。

### 1.3 执行器 × 模型提供商 配置矩阵

| 执行器 | 协议 | 可用模型提供商 | 典型用途 |
|---|---|---|---|
| `CLAUDE_CODE` | `anthropic` | `minimax_cn`、`minimax_global`、`anthropic`、`custom`（Anthropic 兼容网关） | 用 MiniMax M Plan 额度跑工单；或直连 Anthropic 官方 |
| `CODEX_CLI` | `openai` | `minimax_cn`、`minimax_global`、`openai`、`custom`（OpenAI 兼容网关） | Codex 形态 harness 走 MiniMax OpenAI 兼容端点 |
| `OPENCODE` | `openai` | `minimax_cn`、`minimax_global`、`openai`、`custom` | OpenCode 形态 harness，模型全靠环境变量下发 |
| `QODER_CLI` / `QODER_CN_CLI` | — | 不支持（走 Qoder 自家目录） | 保持官方行为，用 Qoder 额度 |
| `GEMINI_CLI` | `openai` | `custom`（需自行提供 OpenAI 兼容网关） | 默认不可新建，仅历史数据识别 |

> 交叉组合（如 `CLAUDE_CODE` × `openai` 协议）在界面上不可选：创建表单会按执行器的默认协议过滤可选协议，
> 服务端 `ExecutorModelEnvironmentResolver` 也会按最终协议决定下发 `ANTHROPIC_*` 还是 `OPENAI_*` 变量。

### 1.4 模型环境变量注入（不含密钥）

创建/编辑执行器时打开「**注入模型环境变量**」后，服务端 `ExecutorModelEnvironmentResolver`
会在派单时为该执行器追加以下**非敏感**变量：

| 协议 | 下发变量 |
|---|---|
| `anthropic` | `ANTHROPIC_BASE_URL`、`ANTHROPIC_MODEL`、`ANTHROPIC_DEFAULT_SONNET_MODEL`、`ANTHROPIC_DEFAULT_OPUS_MODEL`、`ANTHROPIC_DEFAULT_HAIKU_MODEL`、`ANTHROPIC_SMALL_FAST_MODEL`（后四个均等于所选模型） |
| `openai` | `OPENAI_BASE_URL`、`OPENAI_MODEL` |

* **密钥永不由这里下发**：凭据仍来自工作区环境变量（Agent Environment Variables），且**显式环境变量优先级更高**，
  会覆盖这里下发的同名变量。
* 未勾选「注入模型环境变量」、或未选模型提供商时，这里返回空集合，模型完全由执行机侧决定。

---

## 2. 快速上手：MiniMax M Plan Scale 接入

### 2.1 前置条件

| 项 | 要求 |
|---|---|
| MiniMax 订阅 | **M Plan Scale（月度会员）**，拿到 **Coding Plan 订阅 Key**（以 `sk-cp-` 开头）。订阅 Key 与按量付费 API Key **不可混用**，混用返回 `402` / `1008` |
| 区域 | 中国区 `api.minimaxi.com`、全球区 `api.minimax.io`；**Key 与区域必须匹配**，两站 Key 不通用 |
| 执行机 | Node.js 18+（Runtime 与 ACP 垫片需要）；按执行器类型安装 `claude` / `codex` / `opencode` / `qodercli` |
| 平台 | 已部署含多执行器改动的服务端与前端（`src/main/java/.../executor/`、`frontend/src/features/executor/`） |

### 2.2 第一步：安全存放密钥

**密钥绝不进 Git、绝不写进脚本或文档。** 推荐放在执行机的用户级 profile：

```bash
mkdir -p ~/.config/autowonder
chmod 700 ~/.config/autowonder
cat > ~/.config/autowonder/minimax.env <<'EOF'
MINIMAX_API_KEY=sk-cp-xxxxxxxxxxxxxxxx
# 可选：显式端点（不写则按 provider 预设自动解析）
# MINIMAX_ANTHROPIC_BASE_URL=https://api.minimaxi.com/anthropic
# MINIMAX_OPENAI_BASE_URL=https://api.minimaxi.com/v1
# 可选：模型覆盖（不写则用 MiniMax-M4 / MiniMax-M3.1-Flash）
# MINIMAX_MODEL=MiniMax-M4
# MINIMAX_SMALL_FAST_MODEL=MiniMax-M3.1-Flash
EOF
chmod 600 ~/.config/autowonder/minimax.env
```

支持的键：`MINIMAX_API_KEY`、`MINIMAX_ANTHROPIC_BASE_URL`、`MINIMAX_OPENAI_BASE_URL`、`MINIMAX_BASE_URL`、
`MINIMAX_MODEL`、`MINIMAX_SMALL_FAST_MODEL`。

`adapter/claude-minimax.sh` 与 `adapter/qodercli-shim.sh` 都会**自动读取**该文件（存在才读），
且它**只填补空缺、永不覆盖**显式进程环境变量与 `adapter/shim.env`。

> 平台侧集中管理时，可改用「工作区环境变量」页登记 `MINIMAX_API_KEY` / `ANTHROPIC_AUTH_TOKEN` /
> `OPENAI_API_KEY`（见 [3.2](#32-工作区环境变量预设9-个内置预设)），执行机 profile 留空即可。

### 2.3 第二步：确认端点与模型

中国区官方端点（**注意域名是 `api.minimaxi.com`，不是 `api.minimax.cn`**）：

| 协议 | 端点 | 适配执行器 |
|---|---|---|
| Anthropic 协议 | `https://api.minimaxi.com/anthropic` | `CLAUDE_CODE`（主推） |
| OpenAI 协议 | `https://api.minimaxi.com/v1` | `CODEX_CLI`、`OPENCODE` |

主推模型：

| 模型 | 定位 | 说明 |
|---|---|---|
| `MiniMax-M4` | **默认主模型** | 1M 上下文旗舰；推理档位**不含 `none`**（M4 不支持关闭思考） |
| `MiniMax-M3.1-Flash` | 次要 / 轻量模型 | Frontier Coding；适合快速子任务与小上下文工作 |

同时支持的其它模型 ID（可直接在界面上手填）：`MiniMax-M2.7`、`MiniMax-M2.7-highspeed`、
`MiniMax-M2.5`、`MiniMax-M2.5-highspeed`、`MiniMax-M2.1`；任何符合
`^[A-Za-z0-9][A-Za-z0-9._:/@+-]{0,127}$` 的自定义模型 ID 也能通过 FREEFORM 输入。

全球区把域名换成 `api.minimax.io`，其余一致。

### 2.4 第三步：平台 UI 配置

#### 2.4.1 AI 提供商设置（`/settings/ai`）

进入 **设置 → AI**（路由 `/settings/ai`，默认 `AI` 页签），配置平台自带 AI 助手与全局默认模型：

| 配置项 | 建议值（MiniMax M Plan Scale） |
|---|---|
| 模型提供商（`provider`） | `minimax_cn`（国内版）/ `minimax_global`（国际版） |
| 接口协议（`wire_protocol`） | `anthropic`（Claude Code 形态）/ `openai`（Codex 形态） |
| API Base URL（`base_url`） | 留空即用预设默认；也可显式填 `https://api.minimaxi.com/anthropic` |
| 默认模型（`default_model`） | `MiniMax-M4` |
| 自定义模型（`custom_models`） | 逗号分隔的补充模型 ID，会并入建议清单 |
| 鉴权方式（`auth_mode`） | `auth_token`（Bearer，走 `ANTHROPIC_AUTH_TOKEN`）/ `api_key`（走 `ANTHROPIC_API_KEY`） |
| 请求超时（`request_timeout_seconds`） | 按需 |
| API Key（`api_key`） | 订阅 Key（`sk-cp-` 开头）；保存后**脱敏展示**，不修改时留空即可 |

保存后平台自带 AI（`CliExecutor`）即走 MiniMax 端点。

#### 2.4.2 MiniMax M Plan 资源配额看板

同一页面的 **MiniMax** 页签（`/settings/ai?tab=minimax`）是 M Plan Scale 专用配置与看板：
「配置与详情」卡片同时出现在 **执行器列表页** 与 **空间看板** 上（当存在使用 MiniMax 提供商的执行器时）。

看板展示的是 **M Plan Scale 特有的百分比配额**：

* M Plan Scale 的额度接口返回 `model_name="general"`（通用资源池），界面把它显示为
  「通用资源池 (general)」，而不是某个具体模型名。
* 该订阅**只暴露百分比配额**：`current_interval_total_count` / `current_weekly_total_count` 为 0 或缺失，
  真实信号在 `current_interval_remaining_percent` / `current_weekly_remaining_percent`。
  解析器遇到这种窗口时把它判定为「**受限且可计量**」（`limited=true`），**绝不当作「不限额」**，
  因此界面会渲染进度条而不是「不限额」文案。
* 两个窗口分别是 **5 小时滚动窗口**（`interval`）与 **每周配额**（`weekly`），文案形如
  「剩余 100% · 已用 0%」，并显示「`Xh Ym` 后重置」倒计时。
* 窗口状态：`COUNTING`（计费中）/ `EXHAUSTED`（已耗尽，`current_weekly_status=2` 或剩余 ≤ 0）/
  `UNLIMITED`（不限额）/ `UNKNOWN`。
* 摘要模型选取：优先匹配 AI 设置里的 `default_model`；匹配不到时取区间总量最大的那个模型行。
* 数据来源标签：`LIVE`（实时）/ `CACHE`（缓存）/ `MOCK`（模拟数据）/ `NONE`（未获取）；
  上游不可用时展示「缓存兜底」徽标，刷新过于频繁时展示「当前展示缓存结果」提示。

M Plan 配置项（保存到 `AI` 设置组）：

| 配置项 | 键 | 说明 |
|---|---|---|
| 启用 M Plan 用量监控 | `minimax_plan_enabled` | 关闭时看板卡片不展示（`DISABLED`） |
| 服务区域 | `minimax_plan_region` | `cn` / `global` / `custom` |
| 自定义用量查询 URL | `minimax_plan_remains_url` | `custom` 区域必填，须为 `http(s)://` |
| Coding Plan API Key | `minimax_plan_api_key` | `sk-cp-` 开头；保存后脱敏 |
| 订阅档位名称 | `minimax_plan_tier` | 如 `M Plan Scale` |
| 计费周期 | `minimax_plan_billing_cycle` | `MONTHLY` / `YEARLY` |
| 到期日期 | `minimax_plan_expires_at` | `YYYY-MM-DD` |
| `usage_count` 字段语义 | `minimax_plan_usage_semantics` | `remaining`（MiniMax 默认）/ `consumed` |
| 缓存有效期（秒） | `minimax_plan_cache_ttl_seconds` | 15 ~ 600，默认 60 |

**密钥来源优先级**（从高到低，界面会显示实际命中的来源与掩码）：

1. `PLAN_SETTING` — M Plan 专用密钥（`minimax_plan_api_key`）
2. `AI_SETTING` — AI 配置密钥（`api_key`，仅当 provider 为 MiniMax 时）
3. `SERVER_PROPERTY` — 服务端配置 `autowonder.minimax.plan.api-key`
4. `ENV_MINIMAX_API_KEY` — 环境变量 `MINIMAX_API_KEY`
5. `ENV_ANTHROPIC_AUTH_TOKEN` — 环境变量 `ANTHROPIC_AUTH_TOKEN`（仅当 Base URL 主机含 minimax 时）
6. `NONE` — 未配置（看板显示 `UNCONFIGURED`）

服务端默认端点（可通过 `autowonder.minimax.plan.*` 覆盖，见 `docs/community/application.env.example`）：

| 区域 | 默认用量查询 URL |
|---|---|
| `cn` | `https://api.minimaxi.com/v1/api/openplatform/coding_plan/remains` |
| `global` | `https://api.minimax.io/v1/api/openplatform/coding_plan/remains` |

#### 2.4.3 用量接口

| 接口 | 方法 | 权限 | 说明 |
|---|---|---|---|
| `/api/ai-usage/minimax-plan` | `GET` | 工作区只读（`查看AI用量`） | 读取当前 M Plan 用量快照；`?refresh=true` 强制穿透缓存 |
| `/api/ai-usage/minimax-plan/test` | `POST` | 工作区管理员（`管理系统设置`） | 连接测试；请求体可临时覆盖 `region` / `remainsUrl` / `apiKey` / `usageSemantics` |

`GET` 响应（`MiniMaxPlanUsageVO`）关键字段：

```jsonc
{
  "state": "OK",                  // OK | UNCONFIGURED | DISABLED | AUTH_FAILED | UPSTREAM_ERROR | NETWORK_ERROR
  "source": "LIVE",               // LIVE | CACHE | MOCK | NONE
  "errorKind": null,              // COOKIE_REQUIRED | UNAUTHORIZED | RATE_LIMITED | HTTP_ERROR | TIMEOUT | NETWORK | PARSE | UPSTREAM_STATUS | INVALID_CONFIG
  "upstreamStatusCode": 0,        // MiniMax base_resp.status_code
  "region": "cn",
  "endpointHost": "api.minimaxi.com",
  "keyConfigured": true,
  "keySource": "PLAN_SETTING",
  "keyMasked": "sk-c****1234",
  "usageSemantics": "REMAINING",
  "plan": { "tierName": "M Plan Scale", "billingCycle": "MONTHLY", "expiresAt": "2027-03-04", "daysUntilExpiry": 452 },
  "fetchedAt": 1796553600000,
  "cacheTtlSeconds": 60,
  "stale": false,
  "throttled": false,
  "summary": {                     // 摘要模型行
    "modelName": "general",
    "interval": { "remainingPercent": 100, "usedPercent": 0, "limited": true, "status": "COUNTING", "resetAt": 1796571600000 },
    "weekly":   { "remainingPercent": 99,  "usedPercent": 1, "limited": true, "status": "COUNTING" }
  },
  "models": [ /* 全部模型行 */ ]
}
```

自检查询（需要管理员会话）：

```bash
# 读取用量快照
curl -s -b cookies.txt "http://<platform>/api/ai-usage/minimax-plan"

# 强制刷新
curl -s -b cookies.txt "http://<platform>/api/ai-usage/minimax-plan?refresh=true"

# 连接测试（可临时覆盖区域 / 端点 / 密钥）
curl -s -b cookies.txt -X POST "http://<platform>/api/ai-usage/minimax-plan/test" \
  -H 'Content-Type: application/json' \
  -d '{"region":"cn"}'
```

---

## 3. 自有执行器配置全攻略

### 3.1 平台界面创建执行器

进入「**执行器**」页面 → **新建执行器**：

1. **执行器类型**：选 `CLAUDE_CODE`（Claude Code）、`CODEX_CLI`（Codex CLI）、`OPENCODE`（OpenCode）
   或 Qoder 家族。可新建的四种自有/官方类型在界面上按注册表顺序排列；`CURSOR_CLI` 仅历史识别。
2. **模型提供商**：从 5 个预设中选（`minimax_cn` / `minimax_global` / `anthropic` / `openai` / `custom`）。
   Qoder 家族没有这一项。
3. **接口协议**：按所选提供商可选的协议过滤（`anthropic` 官方只给 `anthropic`，`openai` 官方只给 `openai`）。
4. **API Base URL**：留空用预设默认；`custom` 必填 `http(s)://`（≤ 512 字符）。
5. **模型**：可从建议清单里选，也可**直接手填任意模型 ID**（FREEFORM）。
   MiniMax 建议清单含 `MiniMax-M4`、`MiniMax-M3.1-Flash`、`MiniMax-M2.7`、`MiniMax-M2.7-highspeed`、
   `MiniMax-M2.5`、`MiniMax-M2.5-highspeed`、`MiniMax-M2.1`。
6. **注入模型环境变量**：建议打开——派单时自动下发 Base URL 与模型变量（**不含密钥**，
   显式环境变量优先级更高）。
7. **上下文窗口**：`1M` / `400K` / `260K`；MiniMax 家族默认 `1M`（1,000,000），Qoder 家族默认 `260K`。
8. **推理强度**：`max / xhigh / high / medium / low`（默认 `medium`）。MiniMax 家族**没有 `none`**，
   因为 `MiniMax-M4` 不支持关闭思考，设为 `none` 会让接口直接报错。
9. **保存**。已有其它执行器不受影响，多种执行器可长期并存、按工单选用。

> 平台**不会**给 `CLAUDE_CODE` / `OPENCODE` 下发 `--model` / `--reasoning-effort`（Runtime 官方只允许
> `codex` 与 Qoder 家族使用这两个参数）。模型实际生效路径是**环境变量 / settings**，
> 所以界面上选的模型必须与执行机侧下发的模型一致。

### 3.2 工作区环境变量预设（9 个内置预设）

在「**环境变量**」页新建变量时，顶部提供 9 个一键预设（选中后**变量名固定不可改**，说明按预设填充）：

| 预设 | 变量名 | 密文 | 默认值 | 用途 |
|---|---|---|---|---|
| Qoder 密钥 PAT | `QODER_PERSONAL_ACCESS_TOKEN` | 是 | — | 国际版 Qoder 执行器（`QODER_CLI`）启动认证 |
| Qoder 国内版密钥 PAT | `QODERCN_PERSONAL_ACCESS_TOKEN` | 是 | — | 国内版 Qoder 执行器（`QODER_CN_CLI`）启动认证 |
| MiniMax API Key | `MINIMAX_API_KEY` | 是 | — | MiniMax M Plan 用量查询与通用 API 鉴权 |
| ANTHROPIC_AUTH_TOKEN | `ANTHROPIC_AUTH_TOKEN` | 是 | — | Anthropic 兼容协议 Bearer Token（**Claude Code / MiniMax 推荐**） |
| ANTHROPIC_API_KEY | `ANTHROPIC_API_KEY` | 是 | — | Anthropic API Key（`x-api-key` 请求头模式） |
| ANTHROPIC_BASE_URL | `ANTHROPIC_BASE_URL` | 否 | `https://api.minimaxi.com/anthropic` | Anthropic 兼容接口 Base URL（默认 MiniMax 国内版） |
| ANTHROPIC_MODEL | `ANTHROPIC_MODEL` | 否 | `MiniMax-M2.7` | Anthropic 兼容协议默认模型 ID |
| OPENAI_API_KEY | `OPENAI_API_KEY` | 是 | — | OpenAI 兼容协议 API Key（Codex CLI / OpenCode） |
| OPENAI_BASE_URL | `OPENAI_BASE_URL` | 否 | `https://api.minimaxi.com/v1` | OpenAI 兼容接口 Base URL（默认 MiniMax 国内版） |

> 提示：执行器启动认证**只读取数字员工「在线版本」挂载的环境变量**；Qoder PAT 需挂载并上线后
> **重启执行器**才会生效。密文变量保存后以掩码展示，留空或保持掩码即表示不修改。

**典型 MiniMax 配置**（在环境变量页登记，然后挂到执行器）：

```bash
# Anthropic 协议（Claude Code）
ANTHROPIC_BASE_URL=https://api.minimaxi.com/anthropic
ANTHROPIC_MODEL=MiniMax-M4
ANTHROPIC_AUTH_TOKEN=<你的 MiniMax 订阅 Key，sk-cp- 开头>

# OpenAI 协议（Codex CLI / OpenCode）
OPENAI_BASE_URL=https://api.minimaxi.com/v1
OPENAI_MODEL=MiniMax-M4
OPENAI_API_KEY=<你的 MiniMax 订阅 Key，sk-cp- 开头>
```

容器部署时的默认项见 `docs/community/application.env.example`（MiniMax 段**全部为注释态、零密钥**）。

### 3.3 本地隔离运行：`adapter/claude-minimax.sh`

不经过平台，在执行机上直接用 Claude Code CLI 走 MiniMax——用于临时验证与排障：

```bash
# 首次：按 2.2 准备 ~/.config/autowonder/minimax.env
bash adapter/claude-minimax.sh --print "用一句话介绍你自己"
```

脚本行为：

1. 自动 source `~/.config/autowonder/minimax.env`（`MINIMAX_ENV_FILE` 可覆盖路径）；
2. 缺 `MINIMAX_API_KEY` 时**快速失败**（退出码 1），不静默降级；
3. 生成一份**临时** `--settings` JSON（`chmod 600`，`trap ... EXIT` 退出即删），写入
   `ANTHROPIC_BASE_URL` / `ANTHROPIC_AUTH_TOKEN` / 各模型槽位 / `API_TIMEOUT_MS`；
4. 因为 settings 通过**命令行**传入（优先级高于 `~/.claude/settings.json`），
   用户本机已有的 qwen 等配置**不会**覆盖 MiniMax 端点与模型——**不需要改动你已有的
   `~/.claude/settings.json`**。

可覆盖的变量：`MINIMAX_ANTHROPIC_BASE_URL`（默认 `https://api.minimaxi.com/anthropic`）、
`MINIMAX_MODEL`（默认 `MiniMax-M4`）、`MINIMAX_OPUS_MODEL`、`MINIMAX_SONNET_MODEL`、
`MINIMAX_HAIKU_MODEL`、`MINIMAX_FAST_MODEL`（后两个默认 `MiniMax-M3.1-Flash`）、
`API_TIMEOUT_MS`（默认 `3000000`）、`CLAUDE_BIN`。

### 3.4 ACP/CLI 跨平台适配层：`adapter/qodercli-shim.sh`

AutoWonder 的执行器调用经过该垫片时，模型后端切换为 MiniMax（或任意兼容网关）。
它同时是 **ACP 适配器**（供官方 Runtime daemon 派单）与 **CLI 直跑入口**。

#### 3.4.1 配置文件

```bash
cp adapter/shim.env.example adapter/shim.env
# ⚠️ adapter/shim.env 未被 .gitignore 忽略，请自行加入 .git/info/exclude 或本地忽略规则，
#    绝不要把它提交进仓库；或用 AW_SHIM_ENV_FILE 指向仓库外的任意路径
```

`adapter/shim.env.example` 的关键项：

| 变量 | 默认 | 说明 |
|---|---|---|
| `AW_EXECUTOR_BACKEND` | `claude` | `claude` / `codex` / `opencode` / `custom`（`custom` 需配 `AW_SHIM_CUSTOM_CMD`） |
| `AW_MODEL_PROVIDER` | `minimax_cn` | `minimax_cn` / `minimax_global` / `anthropic` / `openai` / `custom` |
| `AW_MODEL` | `MiniMax-M4` | 主模型 ID |
| `AW_MODEL_SMALL_FAST` | `MiniMax-M3.1-Flash` | 轻量模型（可选） |
| `AW_MODEL_LIST` | 预设清单 | `--list-models` 应答内容（可选） |
| `AW_BASE_URL` | 按预设解析 | 显式端点覆盖（`AW_MODEL_BASE_URL` / `AW_SHIM_PROXY_URL` 同效） |
| `AW_WIRE_PROTOCOL` | 按后端推导 | `anthropic` / `openai`；显式设置时与官方 provider 强绑定校验 |
| `AW_AUTH_MODE` | `auth_token` | 凭据注入方式 |
| `AW_API_KEY` | 空 | 建议留空，改由平台环境变量或用户级 profile 提供 |
| `AW_CLAUDE_LAUNCH_MODE` | `acp` | `acp`（经 `@zed-industries/claude-code-acp`）/ `cli`（直接拉起 Claude Code CLI） |
| `AW_MINIMAX_ENV_FILE` | `~/.config/autowonder/minimax.env` | 用户级 profile 路径 |
| `AW_SHIM_LOG_DIR` | 系统临时目录 | 日志目录 |
| `AW_EXTRA_PATH` / `AW_SHIM_*_BIN` / `AW_SHIM_ACP_ENTRY` / `AW_SHIM_CLAUDE_CONFIG_DIR` | 自动探测 | 跨 macOS / Linux 的可移植性覆盖项 |

**优先级（从高到低）**：

1. 显式进程环境变量（平台工作区环境变量、CI 注入等）
2. `adapter/shim.env`（`AW_SHIM_ENV_FILE` 指定）
3. `~/.config/autowonder/minimax.env`（**只填补空缺，永不覆盖 1、2**）

Base URL 解析顺序：`AW_BASE_URL` / `AW_MODEL_BASE_URL` / `AW_SHIM_PROXY_URL` → 显式
`AW_MODEL_PROVIDER` 预设 → 平台已注入的 `ANTHROPIC_BASE_URL` / `OPENAI_BASE_URL` →
用户级 profile 端点 → 默认预设。

协议推导规则：`claude` 家族 → `anthropic`；`codex` / `opencode` 家族 → `openai`；
`anthropic` / `openai` 官方 provider 与协议强绑定；`AW_WIRE_PROTOCOL` 可显式覆盖。

#### 3.4.2 自检（不发起任何网络请求）

```bash
AW_SHIM_LOG_DIR=/tmp/aw-shim-log bash adapter/qodercli-shim.sh --self-check
```

输出 JSON 字段：`ok` / `mode` / `shimHome` / `envFile` / `envFileLoaded` / `minimaxEnvFile` /
`minimaxEnvFileLoaded` / `logDir` / `reportedVersion` / `executorBackend` / `claudeLaunchMode` /
`modelProvider` / `wireProtocol` / `authMode` / `baseUrl` / `model` / `smallFastModel` /
`apiKeyConfigured` / `apiKeySource` / `apiKeyMasked` / `nodeBin` / `backendBin` / `acpEntry` /
`claudeConfigDir` / `exportedEnv`。

四种后端的自检示例：

```bash
# Claude Code（ACP） + MiniMax 国内版
AW_EXECUTOR_BACKEND=claude AW_MODEL_PROVIDER=minimax_cn \
  bash adapter/qodercli-shim.sh --self-check

# Codex CLI + MiniMax 国内版（OpenAI 协议）
AW_EXECUTOR_BACKEND=codex AW_MODEL_PROVIDER=minimax_cn \
  bash adapter/qodercli-shim.sh --self-check

# OpenCode + MiniMax 国内版 + 自定义模型 ID
AW_EXECUTOR_BACKEND=opencode AW_MODEL_PROVIDER=minimax_cn AW_MODEL=MiniMax-M2.7-highspeed \
  bash adapter/qodercli-shim.sh --self-check

# 自定义命令后端 + 自定义网关
AW_EXECUTOR_BACKEND=custom AW_SHIM_CUSTOM_CMD='my-cli --acp' \
AW_MODEL_PROVIDER=custom AW_BASE_URL=https://gw.example.com/v1 \
  bash adapter/qodercli-shim.sh --self-check
```

要点：

* **零硬编码路径**：不含任何作者机器上的绝对路径，兼容 macOS Bash 3.2 与 Linux Bash 4+/5+；
* **默认预设**：`minimax_cn` + `MiniMax-M4`（次要模型 `MiniMax-M3.1-Flash`）；
* **Key 掩码**：日志与自检输出只出现 `sk-c****1234` 形式，**绝不打印明文**；
* **CLI 隔离**：以 `AW_CLAUDE_LAUNCH_MODE=cli` 启动时，垫片生成**独立临时 settings**
  （`chmod 600`，退出即删）并通过 `--settings` 传入，保证用户 `~/.claude/settings.json`
  （例如 qwen）不会覆盖 MiniMax 环境变量；用户自己显式传了 `--settings` 时以用户的为准；
* **ACP 隔离**：ACP 模式通过 `CLAUDE_CONFIG_DIR` 指向 `adapter/claude-config/`（内含工具权限放行规则），
  完全不读用户 `~/.claude`。

#### 3.4.3 接入官方 Runtime daemon

当前闭源 daemon 的派单路径只有编译期静态 provider 表（`qoder` / `qodercn`），
生产可用的形态是**适配器方案**（已在本项目最小平台上全链路验穿：派单 → 下载任务包 → 执行 →
产出上传 → 结果回报确认）：

1. 执行器按 **Qoder 家族**正常注册上线；
2. 在执行机设置环境变量 `AUTOWONDER_QODER_CLI` 指向仓库 `adapter/qodercli-shim.sh`；
3. 垫片应答 daemon 的 `--version`（≥ 1.1.65）与 `--list-models` 探测，其余调用按
   `adapter/shim.env` 下发 MiniMax 端点与模型，再 exec `@zed-industries/claude-code-acp`
   拉起 Claude Code 执行任务；
4. 平台派发的 checkpoint 回执需按 daemon 契约回显序号与存档哈希（真实平台服务端原生支持，
   自研对接端需注意）。

上游 daemon 补上 `claude` 派单支持后，可回归直连形态，垫片即可下线。

### 3.5 Runtime Patch：放行自有 provider

官方 Runtime（npm 包 `@alicloud/autowonder`）的 JS 启动层默认硬拒绝一切非 Qoder provider：

```bash
npm pack @alicloud/autowonder@0.3.53
tar xzf alicloud-autowonder-0.3.53.tgz
./runtime-patch/apply-patch.sh ./package
```

* 脚本**可重放、幂等**：已打过补丁时直接退出 0；上游文本漂移时**报错退出**而不是误打；
* 白名单由 **`AW_ALLOWED_PROVIDERS`** 控制，默认 `qoder,qodercn,claude,codex,opencode`；
  需要放行 `gemini` 时：

  ```bash
  export AW_ALLOWED_PROVIDERS=qoder,qodercn,claude,codex,opencode,gemini
  ```

* 探测优先级：`qoder` 始终排第一（双装机器默认行为不变，`qodercn` 仍需显式指定），
  随后按白名单顺序探测 `claude`、`codex`、`opencode` 及扩展项；
* 参数守卫保持兼容：`--model` / `--reasoning-effort` 仅 `codex`、`qoder`、`qodercn`；
  `--context-window` 仅 Qoder 家族；`--settings` 仅 `claude`；
* **Runtime 每次升级后需重跑 patch 脚本**。

细节见 `runtime-patch/README.md`。

---

## 4. 切换其他自有模型提供商

模型提供商与执行器解耦，切换模型后端**不需要新建执行器**，只改「模型提供商 / 接口协议 /
Base URL / 模型」四项即可（记得同步执行机侧的凭据环境变量）。

### 4.1 Anthropic 官方

```bash
# 平台：执行器 → 模型提供商 = anthropic，接口协议 = anthropic（强制），模型 = claude-sonnet-4-5
# 工作区环境变量：
ANTHROPIC_BASE_URL=https://api.anthropic.com
ANTHROPIC_MODEL=claude-sonnet-4-5
ANTHROPIC_API_KEY=<你的 Anthropic API Key>
```

垫片等价配置：

```bash
AW_EXECUTOR_BACKEND=claude \
AW_MODEL_PROVIDER=anthropic \
AW_MODEL=claude-sonnet-4-5 \
bash adapter/qodercli-shim.sh --self-check
# 预设：baseUrl=https://api.anthropic.com，模型清单 claude-sonnet-4-5,claude-opus-4-1,claude-haiku-4-5
#      smallFastModel=claude-haiku-4-5
```

> `anthropic` 官方预设与 `anthropic` 协议强绑定：显式设置 `AW_WIRE_PROTOCOL=openai` 会被拒绝（退出码 2）。
> 官方 Anthropic 用 `ANTHROPIC_API_KEY`（`x-api-key` 请求头），MiniMax 用 `ANTHROPIC_AUTH_TOKEN`（Bearer）。

### 4.2 OpenAI 官方

```bash
# 平台：执行器 = CODEX_CLI / OPENCODE，模型提供商 = openai，接口协议 = openai（强制）
# 工作区环境变量：
OPENAI_BASE_URL=https://api.openai.com/v1
OPENAI_MODEL=gpt-5-codex
OPENAI_API_KEY=<你的 OpenAI API Key>
```

垫片等价配置：

```bash
AW_EXECUTOR_BACKEND=codex \
AW_MODEL_PROVIDER=openai \
AW_MODEL=gpt-5-codex \
bash adapter/qodercli-shim.sh --self-check
# 预设：baseUrl=https://api.openai.com/v1，模型清单 gpt-5-codex,gpt-5,gpt-5-mini
```

### 4.3 DeepSeek / OneAPI 等自定义网关

任何 OpenAI 或 Anthropic 兼容网关都用 `custom` 预设：

**OpenAI 兼容（OneAPI / NewAPI / vLLM / DeepSeek 等）**

```bash
# 平台：模型提供商 = custom，接口协议 = openai，Base URL = 你的网关，模型 = 手填模型 ID
OPENAI_BASE_URL=https://your-gateway.example.com/v1
OPENAI_MODEL=deepseek-chat
OPENAI_API_KEY=<网关签发的 Key>
```

```bash
# 垫片
AW_EXECUTOR_BACKEND=codex \
AW_MODEL_PROVIDER=custom \
AW_WIRE_PROTOCOL=openai \
AW_BASE_URL=https://your-gateway.example.com/v1 \
AW_MODEL=deepseek-chat \
bash adapter/qodercli-shim.sh --self-check
```

**Anthropic 兼容网关**

```bash
ANTHROPIC_BASE_URL=https://your-gateway.example.com/anthropic
ANTHROPIC_MODEL=deepseek-chat
ANTHROPIC_AUTH_TOKEN=<网关签发的 Key>
```

```bash
AW_EXECUTOR_BACKEND=claude \
AW_MODEL_PROVIDER=custom \
AW_WIRE_PROTOCOL=anthropic \
AW_BASE_URL=https://your-gateway.example.com/anthropic \
AW_MODEL=deepseek-chat \
bash adapter/qodercli-shim.sh --self-check
```

要点：

* `custom` 预设**必须**提供 Base URL（`AW_BASE_URL` / `AW_MODEL_BASE_URL` / 或已导出的
  `ANTHROPIC_BASE_URL` / `OPENAI_BASE_URL`），缺失时垫片以退出码 2 报错；
* `custom` 预设的模型清单为空，模型 ID 完全手填（正则
  `^[A-Za-z0-9][A-Za-z0-9._:/@+-]{0,127}$`）；
* `custom` **不支持 M Plan 用量看板**（`supportsPlanUsage=false`）；
* 想让某个自定义模型出现在建议清单里，可在 `/settings/ai` 的「自定义模型」里填逗号分隔的模型 ID。

### 4.4 回滚与并存

* **切回 Qoder**：新建/编辑工单时改选 Qoder 执行器即可，平台侧无需改任何配置；
  多种执行器长期并存。
* **换模型**：只需同时改平台模型选择与执行机侧 `ANTHROPIC_MODEL` / `OPENAI_MODEL`（两处一致）。
* **停用 MiniMax**：删掉工作区环境变量里的 `ANTHROPIC_AUTH_TOKEN` / `MINIMAX_API_KEY` 即断供，
  不影响其它链路。

---

## 5. 本地验证与 Mock 联调

> 全流程**不需要真实 Key**：`mock-platform/mock_minimax.py` 离线复现额度查询与对话接口（含错误场景）。

### 5.1 启动 Mock 平台

```bash
python3 mock-platform/mock_minimax.py --port 18991
# 默认接受 Bearer sk-cp-mock-minimax-token
# 可用 --token 或 MOCK_MINIMAX_TOKEN 覆盖；默认端口 18991，可用 --port 或 MOCK_MINIMAX_PORT 覆盖
```

| 接口 | 说明 |
|---|---|
| `GET /v1/api/openplatform/coding_plan/remains` | M Plan Scale 额度快照（需 Bearer） |
| `POST /anthropic/v1/messages` | Anthropic 兼容对话（含 usage token） |
| `POST /v1/chat/completions` | OpenAI 兼容对话（含 usage token） |
| `GET /v1/models` | 模型目录（`MiniMax-M4`、`MiniMax-M3.1-Flash`） |
| `GET /health` | 存活探针（返回默认场景与全部场景列表） |

**7 个场景**（通过 `?scenario=<name>` 或请求头 `X-Mock-Scenario: <name>` 选择，
两者同时给出时**以查询参数为准**；未知场景返回 400 并列出全部场景）：

| 场景 | HTTP | 结果 |
|---|---|---|
| `scale_live_percent`（默认） | 200 | 真实 M Plan Scale 载荷：`model_name="general"`、区间剩余 100%、周剩余 99%、`base_resp.status_code=0` |
| `scale_high_usage` | 200 | 高用量：区间剩余 5%、周剩余 10% |
| `scale_weekly_exhausted` | 200 | 周额度耗尽：`current_weekly_status=2`、周剩余 0% |
| `scale_count_based` | 200 | 计数口径：`current_interval_total_count=4500`、已用 900 |
| `cookie_required_1004` | 200 | `base_resp.status_code=1004`（Cookie 失效 / 端点不匹配） |
| `unauthorized_1008` | 200 | `base_resp.status_code=1008`（Key 非法 / 欠费） |
| `rate_limited_429` | 429 | HTTP 429（限流） |

```bash
TOKEN=sk-cp-mock-minimax-token
curl -s -H "Authorization: Bearer $TOKEN" \
  "http://127.0.0.1:18991/v1/api/openplatform/coding_plan/remains"
curl -s -H "Authorization: Bearer $TOKEN" \
  "http://127.0.0.1:18991/v1/api/openplatform/coding_plan/remains?scenario=scale_high_usage"
curl -s -H "Authorization: Bearer $TOKEN" \
  "http://127.0.0.1:18991/v1/api/openplatform/coding_plan/remains?scenario=cookie_required_1004"
```

### 5.2 让垫片指向 Mock

```bash
AW_BASE_URL=http://127.0.0.1:18991/anthropic \
AW_MODEL_PROVIDER=minimax_cn \
AW_MODEL=MiniMax-M4 \
AW_API_KEY=sk-cp-mock-minimax-token \
AW_SHIM_DRY_RUN=1 \
bash adapter/qodercli-shim.sh --self-check
```

服务端 M Plan 看板指向 Mock（`custom` 区域 + loopback HTTP，需显式放开非安全 HTTP）：

```bash
# 服务端配置（application-local.yml 或环境变量）
autowonder.minimax.plan.allow-insecure-http=true   # 仅允许 loopback 主机的 http://
# 然后在 /settings/ai?tab=minimax 选择「自定义端点」并填：
#   http://127.0.0.1:18991/v1/api/openplatform/coding_plan/remains
# 或用连接测试接口临时覆盖：
curl -s -b cookies.txt -X POST "http://<platform>/api/ai-usage/minimax-plan/test" \
  -H 'Content-Type: application/json' \
  -d '{"region":"custom","remainsUrl":"http://127.0.0.1:18991/v1/api/openplatform/coding_plan/remains","apiKey":"sk-cp-mock-minimax-token"}'
```

> `allow-insecure-http` **只对 loopback 主机生效**（`localhost` / `127.0.0.0/8` / `::1`），
> 公网 http:// 端点一律被拒绝。

### 5.3 完整验收命令

> 说明：Community 正式发布验收必须走唯一编排入口
> `./e2e-tests/verify.sh`（见 `e2e-tests/AGENT_GUIDE.md`）。下面的命令用于**本地开发期的快速回归**，
> 不替代正式验收。

**Bash / Node / Python（适配层、补丁、Mock）**

```bash
# 语法检查
node --check runtime-patch/cli.js
bash -n adapter/qodercli-shim.sh runtime-patch/apply-patch.sh adapter/claude-minimax.sh

# 单元测试
node --test runtime-patch/tests/*.test.*
bash adapter/tests/test_shim.sh
python3 -m unittest discover -s mock-platform/tests -p "test_*.py"
python3 -m unittest discover -s scripts/tests -p "test_*.py"
```

**后端（Maven）**

```bash
# 全量
mvn -B -DskipGitCommitId=true -f pom.xml clean verify

# 只跑执行器与 M Plan 相关测试
mvn -B -DskipGitCommitId=true test \
  -Dtest='ExecutorProviderDescriptorTest,ExecutorModelEnvironmentResolverTest,MiniMaxPlan*Test,ModelProviderPresetTest'
```

**前端（Vitest + i18n 检查）**

```bash
cd frontend
npm run check:i18n          # 国际化检查（含遗留基线）
npx tsc -b                  # 类型检查
npm run test:run            # 全量单测
npx vitest run src/features/executor src/features/modelProvider src/features/minimaxPlan \
  src/features/environmentVariables src/features/settings
```

覆盖内容：

| 脚本 / 套件 | 覆盖点 |
|---|---|
| `runtime-patch/tests/cli-patch.test.mjs` | `AW_ALLOWED_PROVIDERS` 默认值与解析、provider 校验与探测优先级、`--model`/`--reasoning-effort`/`--context-window`/`--settings` 守卫、`apply-patch.sh` 幂等与漂移拒绝 |
| `adapter/tests/test_shim.sh` | 零硬编码路径、端点/模型矩阵、`shim.env` 与用户级 profile 的优先级、Key 掩码、Claude CLI 隔离 settings（`0600`、退出即删、退出码透传、用户 `--settings` 优先）、各后端实际拉起 |
| `mock-platform/tests/test_mock_minimax.py` | 健康检查、Bearer 鉴权、7 个场景、查询参数与请求头选场景、Anthropic/OpenAI 对话响应与 usage token、未知路径 404 |
| `MiniMaxPlanUsageControllerTest` | `GET /api/ai-usage/minimax-plan` 与 `POST /api/ai-usage/minimax-plan/test` 的权限与响应边界 |
| `frontend/src/features/minimaxPlan/minimaxPlan.test.tsx` | 看板渲染、百分比配额、连接测试、UNCONFIGURED / DISABLED 状态 |
| `frontend/src/features/executor/executorOptions.test.ts` | 各 clientKind 的模型 / 上下文 / 推理档位解析与默认值 |
| `frontend/src/features/modelProvider/modelProvider.test.tsx` | 提供商预设、协议过滤、Base URL 校验、自定义模型合并 |

---

## 6. 常见问题排查

### 6.1 密钥与区服

| 现象 | 原因 | 处理 |
|---|---|---|
| `402` / `base_resp.status_code=1008` | **订阅 Key 与按量 Key 混用**：Anthropic / OpenAI 兼容端点要填**订阅 Key**（`sk-cp-` 开头），不能填按量付费 Key，反之亦然 | 到 MiniMax 控制台重新复制 Coding Plan 订阅 Key；按量 Key 只能用于按量端点 |
| `1008` / `2049`，且 Key 类型确认无误 | **区服不匹配**：中国区 Key 打到了 `api.minimax.io`，或全球区 Key 打到了 `api.minimaxi.com` | 对齐区域：`sk-cp-` Key + `api.minimaxi.com`（国内版）或 `api.minimax.io`（国际版）；两站 Key 不通用 |
| `base_resp.status_code=1004` | **Cookie 失效 / 端点不匹配**：`1004` 表示上游要求浏览器登录态 Cookie，或你填的是网页端接口而非 Coding Plan 端点 | 用 `https://api.minimaxi.com/v1/api/openplatform/coding_plan/remains`（或 `api.minimax.io` 对应路径）+ `sk-cp-` 开头的 Coding Plan API Key；**不要用 `www.minimaxi.com` 网页端接口**。看板上会显示「上游返回 1004（需要 Cookie / 端点不匹配）」 |
| HTTP `401` / `403` | Bearer Token 缺失或无效 | 检查 `Authorization: Bearer <key>`；服务端会把 `401`/`403` 归类为 `AUTH_FAILED` / `UNAUTHORIZED` |
| HTTP `429` | 上游查询限流 | 稍后重试；调大 `minimax_plan_cache_ttl_seconds`（建议 ≥ 60 秒）。看板会显示「刷新过于频繁，当前展示缓存结果」 |
| 看板一直 `UNCONFIGURED` | 未配置任何可用密钥 | 按 [2.4.2](#242-minimax-m-plan-资源配额看板) 填 M Plan 专用密钥，或在平台环境变量 / AI 配置里设置 MiniMax 密钥；看板会显示实际命中的密钥来源与掩码 |
| 看板显示 `NETWORK_ERROR` | 服务端出网不通或自定义端点地址写错 | 检查服务端出网连通性与 `remainsUrl` |

### 6.2 `~/.claude/settings.json` 覆盖冲突

Claude Code CLI 会合并读取 `~/.claude/settings.json`，其 `env` 块可能指向另一家供应商（例如 qwen），
导致「明明配了 MiniMax，请求却仍打到 qwen」。

| 形态 | 隔离机制 |
|---|---|
| `adapter/claude-minimax.sh` | 生成临时 settings（`chmod 600`，退出即删）并用 `--settings` **从命令行传入**，优先级高于 `~/.claude/settings.json` |
| `adapter/qodercli-shim.sh` + `AW_CLAUDE_LAUNCH_MODE=cli` | 同上；用户自己显式传了 `--settings` 时**以用户的为准** |
| `adapter/qodercli-shim.sh` + `AW_CLAUDE_LAUNCH_MODE=acp`（默认） | 通过 `CLAUDE_CONFIG_DIR` 指向 `adapter/claude-config/`，**完全不读** `~/.claude` |
| 平台直连形态 | 由 Runtime 以 `--settings <文件>` 传入，或用 `AUTOWONDER_CLAUDE_SETTINGS` 指定 |

**结论：不需要改动你已有的 `~/.claude/settings.json`。** 如果仍然看到 qwen 流量，
逐项确认：启动命令里是否带上了 `--settings`、垫片是否走了预期的 `AW_CLAUDE_LAUNCH_MODE`、
`ANTHROPIC_BASE_URL` 是否被显式环境变量覆盖成了别的域名。

### 6.3 执行器与 Runtime

| 现象 | 原因 | 处理 |
|---|---|---|
| `Unsupported provider: claude` / `codex` / `opencode` | Runtime 未打补丁，或 `AW_ALLOWED_PROVIDERS` 不含该 provider | 重跑 `./runtime-patch/apply-patch.sh ./package`；确认 `AW_ALLOWED_PROVIDERS`（默认 `qoder,qodercn,claude,codex,opencode`） |
| 执行器启动即退出、报 provider 不支持 | 升级 Runtime 后没重跑 patch 脚本 | **每次升级 Runtime 都要重跑** `apply-patch.sh` |
| `--model` 被 Runtime 拒绝 | `claude` / `opencode` 家族不接受 `--model`（仅 `codex` 与 Qoder 家族可用） | 模型改走环境变量 / `--settings` 下发；界面上选的模型与 `ANTHROPIC_MODEL` / `OPENAI_MODEL` 保持一致 |
| 报 reasoning 相关错误（`2013`） | 某处把 reasoning 设成了 `none` | `MiniMax-M4` 不能关闭思考，改回 `medium` 及以上；MiniMax 家族的档位列表本就不含 `none` |
| 工单跑通但 MiniMax 额度没变化 | 流量没走 MiniMax | 检查 `ANTHROPIC_BASE_URL` / `OPENAI_BASE_URL` 是否为 MiniMax 端点、settings 是否被正确加载；到 MiniMax 控制台用量页复核 |
| 模型不生效（仍是默认行为） | 平台模型选择与执行机侧 `ANTHROPIC_MODEL` / `OPENAI_MODEL` 不一致 | 对齐为同一个模型 ID |
| 派单后 daemon 不认 `claude` provider | 当前闭源 daemon 派单路径只有 `qoder` / `qodercn` 静态表 | 改用 [3.4.3](#343-接入官方-runtime-daemon) 的适配器形态 |
| 自定义网关报 `AW_MODEL_PROVIDER=custom requires AW_BASE_URL` | `custom` 预设未提供 Base URL | 显式设置 `AW_BASE_URL`（或 `AW_MODEL_BASE_URL` / 已导出的 `ANTHROPIC_BASE_URL` / `OPENAI_BASE_URL`） |
| `AW_MODEL_PROVIDER=anthropic requires AW_WIRE_PROTOCOL=anthropic` | 官方 provider 与协议强绑定 | 去掉冲突的 `AW_WIRE_PROTOCOL`，或改用 `custom` 预设 |

### 6.4 排查顺序建议

1. **先自检**：`bash adapter/qodercli-shim.sh --self-check` —— 确认 `baseUrl` / `model` / `wireProtocol` /
   `apiKeySource` / `apiKeyMasked` / `envFileLoaded` 是否符合预期（不发网络请求，Key 只出掩码）。
2. **再离线验**：`python3 mock-platform/mock_minimax.py --port 18991` + `AW_BASE_URL=http://127.0.0.1:18991/anthropic`
   排除真实网络与真实额度的影响。
3. **再看服务端**：M Plan 看板的 `state` / `errorKind` / `upstreamStatusCode` / `keySource` /
   `endpointHost` 已经把绝大多数密钥与端点问题定位到位。
4. **最后看平台日志**：确认派单命令里是否带上了预期的 `--provider` 与 `--settings`，
   以及执行器是否真的领取了工单。

---

## 附录：相关文件速查

| 路径 | 说明 |
|---|---|
| `adapter/claude-minimax.sh` | 执行机直连 Claude Code CLI + MiniMax（临时隔离 settings） |
| `adapter/qodercli-shim.sh` | 可移植 ACP/CLI 垫片（claude / codex / opencode / custom） |
| `adapter/shim.env.example` | 垫片配置样例（复制为 `adapter/shim.env` 后按需修改，勿入库） |
| `adapter/claude-config/` | ACP 模式使用的隔离 Claude 配置目录（含工具权限放行规则） |
| `adapter/tests/test_shim.sh` | 垫片自动化测试 |
| `runtime-patch/apply-patch.sh` / `cli.js` / `README.md` | Runtime 放行补丁（`AW_ALLOWED_PROVIDERS`） |
| `mock-platform/mock_minimax.py` / `fixtures/` | 离线 Mock（7 个场景）与载荷夹具 |
| `docs/community/application.env.example` | 容器部署环境变量样例（MiniMax 段全为注释态、零密钥） |
| `src/main/java/.../executor/ExecutorProviderDescriptor.java` | 执行器描述符注册表（服务端） |
| `src/main/java/.../executor/ExecutorModelEnvironmentResolver.java` | 模型环境变量注入（不含密钥） |
| `src/main/java/.../ai/provider/ModelProviderPreset.java` | 模型提供商预设（服务端） |
| `src/main/java/.../aiusage/minimax/` | M Plan 用量客户端、解析器、配置解析与控制器 |
| `frontend/src/features/executor/executorOptions.ts` | 执行器描述符注册表（前端镜像） |
| `frontend/src/features/modelProvider/presets.ts` | 模型提供商预设（前端镜像） |
| `frontend/src/features/minimaxPlan/` | M Plan 看板、配置面板与接口封装 |
| `frontend/src/features/environmentVariables/presets.ts` | 9 个工作区环境变量预设 |
