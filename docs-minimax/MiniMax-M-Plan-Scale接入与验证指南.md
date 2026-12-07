# MiniMax M Plan Scale 接入与验证指南

> 适用范围：AutoWonder Community 多连接器版（MiniMax 执行器）。
> 目标读者：需要在自有执行机上把工单跑在 **MiniMax M Plan Scale（月度会员）** 额度上的部署者。
> 覆盖内容：执行器配置 → 模型与端点 → 凭据放置（`~/.config/autowonder/minimax.env`）→
> `adapter/claude-minimax.sh` 与 `adapter/qodercli-shim.sh` → 本地离线验证（`mock-platform/mock_minimax.py`）。

---

## 0. 组件关系速览

| 组件 | 位置 | 职责 |
|---|---|---|
| 平台执行器配置 | 平台「执行器」页面 | 选定 Claude Code 家族、模型、上下文窗口、推理档位 |
| Runtime 放行补丁 | `runtime-patch/` | 让官方 Runtime 接受 `claude` / `codex` / `opencode` provider（`AW_ALLOWED_PROVIDERS`） |
| 可移植垫片 | `adapter/qodercli-shim.sh` | 把 AutoWonder 的调用桥接到 Claude Code / Codex / OpenCode，并统一下发 MiniMax 端点与模型 |
| 直连脚本 | `adapter/claude-minimax.sh` | 本机直接用 Claude Code CLI 走 MiniMax（临时验证、排障） |
| 用户级凭据 | `~/.config/autowonder/minimax.env` | 只放 MiniMax 订阅 Key 与可选端点/模型，不进 Git |
| 本地 Mock | `mock-platform/mock_minimax.py` | 离线复现额度查询与对话接口，含错误场景 |

---

## 1. 前置条件

| 项 | 要求 |
|---|---|
| MiniMax 订阅 | M Plan Scale（或含编码模型的订阅），**订阅 Key** 以 `sk-cp-` 开头。订阅 Key 与按量付费 API Key 不可混用，混用会返回 1008/402 |
| 执行机 | 已安装 Node.js 18+（Runtime 与 ACP 垫片需要）与 Claude Code CLI（`claude` 在 PATH 中） |
| 区域 | 中国区 `api.minimaxi.com`，全球区 `api.minimax.io`；Key 与区域必须匹配 |
| 平台 | 部署含多执行器改动的服务端 + 前端（`frontend/src/features/executor/`、`src/main/java/.../executor/`） |

---

## 2. 平台侧：配置 MiniMax 执行器

1. 进入「执行器」页面 → 新建执行器。
2. **执行器类型**选 **Claude Code**（`CLAUDE_CODE`）。该家族默认使用 MiniMax 静态模型表，
   与 Qoder（`QODER_CLI`）、Qoder CN（`QODER_CN_CLI`）、Codex CLI（`CODEX_CLI`）并列，可同时存在。
3. **模型**：
   | 模型 | 定位 | 说明 |
   |---|---|---|
   | `MiniMax-M4` | 默认主模型 | 1M 上下文；推理档位不含 `none`（M4 不支持关闭思考） |
   | `MiniMax-M3.1-Flash` | 次要 / 轻量模型 | 适合快速子任务与小上下文工作 |
4. **上下文窗口**：`1,000,000`（M4 默认）/ `400K` / `260K`。
5. **推理强度**：按需选 `max / xhigh / high / medium / low`（默认 `medium`）。
6. **保存**。已有 Qoder 执行器不受影响。

> 平台**不会**给 Claude Code 类型下发 `--model` / `--reasoning-effort`（Runtime 官方只允许 codex 与 Qoder 家族使用这两个参数）。
> 模型实际生效路径是**环境变量 / settings**，因此第 3、4 节的口径必须与平台里的模型选择一致。

### 2.1 执行器下发的环境变量

平台在派单时为 Claude Code 家族下发（见 `ExecutorModelEnvironmentResolver`）：

```
ANTHROPIC_BASE_URL=<端点>
ANTHROPIC_MODEL=<模型>
ANTHROPIC_DEFAULT_SONNET_MODEL=<模型>
ANTHROPIC_DEFAULT_OPUS_MODEL=<模型>
ANTHROPIC_DEFAULT_HAIKU_MODEL=<模型>
ANTHROPIC_SMALL_FAST_MODEL=<模型>
```

OpenAI 家族（Codex CLI / OpenCode）对应 `OPENAI_BASE_URL` / `OPENAI_MODEL` / `OPENAI_API_KEY`。
凭据（`ANTHROPIC_AUTH_TOKEN` 或 `MINIMAX_API_KEY`）建议在平台「环境变量」页维护，不要落到脚本或仓库里。

---

## 3. 模型与端点

| Provider 预设 | Anthropic 兼容端点 | OpenAI 兼容端点 | 默认模型 | 次要模型 |
|---|---|---|---|---|
| `minimax_cn`（默认） | `https://api.minimaxi.com/anthropic` | `https://api.minimaxi.com/v1` | `MiniMax-M4` | `MiniMax-M3.1-Flash` |
| `minimax_global` | `https://api.minimax.io/anthropic` | `https://api.minimax.io/v1` | `MiniMax-M4` | `MiniMax-M3.1-Flash` |
| `anthropic` | `https://api.anthropic.com` | — | `claude-sonnet-4-5` | `claude-haiku-4-5` |
| `openai` | — | `https://api.openai.com/v1` | `gpt-5-codex` | `gpt-5-mini` |
| `custom` | 由 `AW_BASE_URL` 指定 | 由 `AW_BASE_URL` 指定 | `MiniMax-M4` | 跟随主模型 |

垫片 `adapter/qodercli-shim.sh` 的协议选择规则：

* `claude` 家族 → `anthropic` 协议；`codex` / `opencode` 家族 → `openai` 协议；
* `AW_WIRE_PROTOCOL` 可显式覆盖；`anthropic` / `openai` 官方 provider 与协议强绑定。

---

## 4. 凭据：`~/.config/autowonder/minimax.env`

`adapter/qodercli-shim.sh` 与 `adapter/claude-minimax.sh` 都会**自动读取**该文件（存在才读）：

```bash
mkdir -p ~/.config/autowonder
chmod 700 ~/.config/autowonder
cat > ~/.config/autowonder/minimax.env <<'EOF'
MINIMAX_API_KEY=sk-cp-xxxxxxxxxxxxxxxx
# 可选：显式端点（不写则用 provider 预设）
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

### 4.1 优先级（从高到低）

1. 显式进程环境变量（平台工作空间环境变量、CI 注入等）
2. `adapter/shim.env`（`AW_SHIM_ENV_FILE` 指定）
3. `~/.config/autowonder/minimax.env`（**只填补空缺，永不覆盖 1、2**）

> 例外说明：显式指定 `AW_MODEL_PROVIDER` 时，端点取该 provider 的预设；平台已注入
> `ANTHROPIC_BASE_URL` / `OPENAI_BASE_URL` 时同样优先于用户级 profile 中的端点。
> 用 `AW_MINIMAX_ENV_FILE` 可指定别的 profile 路径。

### 4.2 与平台环境变量的关系

平台侧「环境变量」页登记的预置键为：`MINIMAX_API_KEY`、`ANTHROPIC_AUTH_TOKEN`、`ANTHROPIC_API_KEY`、
`ANTHROPIC_BASE_URL`、`ANTHROPIC_MODEL`、`OPENAI_API_KEY`、`OPENAI_BASE_URL`。
容器部署时的默认项见 `docs/community/application.env.example`（全部为注释态、零密钥）。

---

## 5. 执行机直连：`adapter/claude-minimax.sh`

本机直接用 Claude Code CLI 访问 MiniMax（不经过平台），用于排障与人工验证：

```bash
# 首次：准备 profile（见第 4 节）
bash adapter/claude-minimax.sh --print "用一句话介绍你自己"
```

脚本行为：

1. 自动 source `~/.config/autowonder/minimax.env`（`MINIMAX_ENV_FILE` 可覆盖路径）；
2. 缺 `MINIMAX_API_KEY` 时**快速失败**（退出码 1），不静默降级；
3. 生成一份**临时** `--settings` JSON（`chmod 600`，`trap ... EXIT` 退出即删），
   写入 `ANTHROPIC_BASE_URL` / `ANTHROPIC_AUTH_TOKEN` / 各模型槽位，
   再执行 `claude --settings <临时文件> --model <模型>`；
4. 因为 settings 通过命令行传入（优先级高于 `~/.claude/settings.json`），
   用户本机已有的 qwen 等配置**不会**覆盖 MiniMax 端点与模型。

可覆盖的变量：`MINIMAX_ANTHROPIC_BASE_URL`、`MINIMAX_MODEL`、`MINIMAX_OPUS_MODEL`、
`MINIMAX_SONNET_MODEL`、`MINIMAX_HAIKU_MODEL`、`MINIMAX_FAST_MODEL`、`API_TIMEOUT_MS`、`CLAUDE_BIN`。

---

## 6. 可移植垫片：`adapter/qodercli-shim.sh`

AutoWonder 的执行器调用经过该垫片时，模型后端切换为 MiniMax：

```bash
# 自检（不发起任何网络请求）
AW_SHIM_LOG_DIR=/tmp/aw-shim-log bash adapter/qodercli-shim.sh --self-check
```

自检输出包含：`executorBackend` / `modelProvider` / `wireProtocol` / `baseUrl` / `model` /
`smallFastModel` / `apiKeySource` / `apiKeyMasked` / `envFileLoaded` / `minimaxEnvFileLoaded`。

要点：

* **零硬编码路径**：不含任何作者机器上的绝对路径，兼容 macOS Bash 3.2 与 Linux Bash 4+/5+；
* **默认预设**：`minimax_cn` + `MiniMax-M4`（次要模型 `MiniMax-M3.1-Flash`）；
* **Key 掩码**：日志与自检输出只出现 `sk-c****1234` 形式，绝不打印明文；
* **CLI 隔离**：以 `AW_CLAUDE_LAUNCH_MODE=cli` 启动 Claude Code CLI 时，垫片会生成
  **独立临时 settings**（`chmod 600`，退出即删）并通过 `--settings` 传入，
  保证用户 `~/.claude/settings.json`（例如 qwen）不会覆盖 MiniMax 环境变量；
  用户自己显式传了 `--settings` 时以用户的为准；
* **ACP 隔离**：ACP 模式通过 `CLAUDE_CONFIG_DIR` 指向 `adapter/claude-config/`，不读用户 `~/.claude`。

完整示例见 `adapter/shim.env.example`（复制为 `adapter/shim.env` 后按需修改）。

---

## 7. Runtime 放行补丁

官方 Runtime 默认只放行 Qoder provider，Claude Code / Codex / OpenCode 需要打补丁：

```bash
npm pack @alicloud/autowonder@0.3.53
tar xzf alicloud-autowonder-0.3.53.tgz
./runtime-patch/apply-patch.sh ./package
```

* 脚本**可重放、幂等**：已打过补丁时直接退出 0；上游文本漂移时**报错退出**而不是误打；
* 白名单由 `AW_ALLOWED_PROVIDERS` 控制，默认 `qoder,qodercn,claude,codex,opencode`；
* 参数守卫保持兼容：`--model` / `--reasoning-effort` 仅 `codex`、`qoder`、`qodercn`；
  `--context-window` 仅 `qoder` 家族；`--settings` 仅 `claude`。

细节见 `runtime-patch/README.md`。

---

## 8. 本地离线验证（不需要真实 Key）

### 8.1 启动 Mock 平台

```bash
python3 mock-platform/mock_minimax.py --port 18991
# 默认接受 Bearer sk-cp-mock-minimax-token，可用 --token 或 MOCK_MINIMAX_TOKEN 覆盖
```

| 接口 | 说明 |
|---|---|
| `GET /v1/api/openplatform/coding_plan/remains` | M Plan Scale 额度快照（需 Bearer） |
| `POST /anthropic/v1/messages` | Anthropic 兼容对话（含 usage token） |
| `POST /v1/chat/completions` | OpenAI 兼容对话（含 usage token） |
| `GET /v1/models` | 模型目录（`MiniMax-M4`、`MiniMax-M3.1-Flash`） |
| `GET /health` | 存活探针 |

场景通过 `?scenario=<name>` 或请求头 `X-Mock-Scenario: <name>` 选择（同时给出时以查询参数为准）：

| 场景 | 结果 |
|---|---|
| `scale_live_percent`（默认） | 真实 M Plan Scale 载荷：`model_name="general"`、区间剩余 100%、周剩余 99%、`base_resp.status_code=0` |
| `scale_high_usage` | 高用量：区间剩余 5%、周剩余 10% |
| `scale_weekly_exhausted` | 周额度耗尽：`current_weekly_status=2`、周剩余 0% |
| `scale_count_based` | 计数口径：`current_interval_total_count=4500`、已用 900 |
| `cookie_required_1004` | `base_resp.status_code=1004`（Cookie 失效） |
| `unauthorized_1008` | `base_resp.status_code=1008`（Key 非法/欠费） |
| `rate_limited_429` | HTTP 429（限流） |

```bash
TOKEN=sk-cp-mock-minimax-token
curl -s -H "Authorization: Bearer $TOKEN" \
  "http://127.0.0.1:18991/v1/api/openplatform/coding_plan/remains"
curl -s -H "Authorization: Bearer $TOKEN" \
  "http://127.0.0.1:18991/v1/api/openplatform/coding_plan/remains?scenario=scale_high_usage"
```

### 8.2 让垫片指向 Mock

```bash
AW_BASE_URL=http://127.0.0.1:18991/anthropic \
AW_MODEL_PROVIDER=minimax_cn \
AW_MODEL=MiniMax-M4 \
AW_API_KEY=sk-cp-mock-minimax-token \
AW_SHIM_DRY_RUN=1 \
bash adapter/qodercli-shim.sh --self-check
```

### 8.3 自动化检查

```bash
node --check runtime-patch/cli.js
bash -n adapter/qodercli-shim.sh runtime-patch/apply-patch.sh adapter/claude-minimax.sh
node --test runtime-patch/tests/*.test.*
bash adapter/tests/test_shim.sh
python3 -m unittest discover -s mock-platform/tests -p "test_*.py"
python3 -m unittest discover -s scripts/tests -p "test_*.py"
```

覆盖内容：

| 脚本 | 覆盖点 |
|---|---|
| `runtime-patch/tests/cli-patch.test.mjs` | `AW_ALLOWED_PROVIDERS` 默认值与解析、provider 校验与探测优先级、`--model`/`--reasoning-effort`/`--context-window`/`--settings` 守卫、`apply-patch.sh` 幂等与漂移拒绝 |
| `adapter/tests/test_shim.sh` | 零硬编码路径、端点/模型矩阵、`shim.env` 与用户级 profile 的优先级、Key 掩码、Claude CLI 隔离 settings（`0600`、退出即删、退出码透传、用户 `--settings` 优先）、各后端实际拉起 |
| `mock-platform/tests/test_mock_minimax.py` | 健康检查、Bearer 鉴权、7 个场景、查询参数与请求头选场景、Anthropic/OpenAI 对话响应与 usage token、未知路径 404 |

---

## 9. 故障排查

| 现象 | 排查 |
|---|---|
| `Unsupported provider: claude` | Runtime 未打补丁，或 `AW_ALLOWED_PROVIDERS` 不含 `claude` |
| `1008` / 402 | 订阅 Key 与按量 Key 混用，或 Key 与区域不匹配（中国区 vs 全球区） |
| `1004` | MiniMax 登录态/Cookie 失效，需要重新登录控制台获取订阅 Key |
| 请求仍打到 qwen | 检查 `~/.claude/settings.json` 是否被读取：`adapter/claude-minimax.sh` 与垫片 CLI 模式都会用独立 settings 覆盖 |
| 额度面板一直 UNCONFIGURED | 未配置 `MINIMAX_API_KEY` / `ANTHROPIC_AUTH_TOKEN`；或 Mock 未启动且端点不可达 |
| `--model` 被 Runtime 拒绝 | Claude Code 家族不接受 `--model`，模型要走环境变量 / settings 下发 |

---

## 10. 相关文档

* `docs-minimax/自有执行器与MiniMax配置指南.md` — **主指南**：执行器 × 模型提供商解耦矩阵、5 个提供商预设、
  9 个环境变量预设、自有执行器（Claude Code / Codex CLI / OpenCode / 自定义网关）配置全攻略、Mock 联调与排障
* `docs-minimax/executor-provider-contract.md` — 多执行器描述符契约（模型表、参数下发策略）
* `docs-minimax/使用指南-MiniMax执行器切换.md` — 从 Qoder 切到 MiniMax 的整体流程（历史演进记录）
* `docs-minimax/多连接器配置指南.md` — 多连接器配置总览
* `runtime-patch/README.md` — Runtime 放行补丁说明与测试
* `docs/community/application.env.example` — 容器部署环境变量样例（MiniMax 段全为注释态、零密钥）
