# runtime-patch — 放行官方 Runtime 多执行器 Provider（patch #1 + #2）

官方 Runtime（npm 包 `@alicloud/autowonder@0.3.53`）的 JS 启动层 `bin/cli.js` 默认硬拒绝一切非 Qoder provider。
本目录提供可重放、幂等的 `apply-patch.sh` 与预打好补丁的 `cli.js`，放行多执行器 Provider 并支持通过环境变量 `AW_ALLOWED_PROVIDERS` 动态控制白名单。

## 内容

- `apply-patch.sh` — 可重放、幂等的 patch 脚本（兼容未打补丁的官方 `0.3.53` 原文与已打 `#1` 的 `cli.js`；每处替换做精确锚点次数断言，上游漂移时报错退出而非误打）
- `cli.js` — 脚本对 `@alicloud/autowonder@0.3.53` 产出的 patched 全文（含 `#1` + `#2`）
- `tests/cli-patch.test.mjs` — 自动化单元测试（覆盖 `0.3.53 → #2`、`#1 → #2` 幂等升级、`AW_ALLOWED_PROVIDERS` 白名单解析、探测优先级、各 Provider 参数校验与真实子进程连接传递）

## 改动点

1. **导入 `findOnPath`**：从 `./shared` 导入既有 `findOnPath`，用于非 Qoder CLI 的 PATH 探测。
2. **`AW_ALLOWED_PROVIDERS` 可配置白名单（patch #2）**：
   - 默认值：`qoder,qodercn,claude,codex,opencode`
   - 可通过环境变量覆盖（逗号分隔），例如：`AW_ALLOWED_PROVIDERS=qoder,qodercn,claude,codex,opencode,gemini`
3. **`detectProvider()`**：`qoder` 始终排第一（双装机器默认行为不变，`qodercn` 仍需显式指定），随后按顺序探测白名单中允许的 `claude`、`codex`、`opencode`（及扩展项）。
4. **`assertSupportedProvider()`**：放行 Qoder 家族（`qoder`、`qodercn`）及 `AW_ALLOWED_PROVIDERS` 中的 Provider；不在白名单内的 Provider 仍前置拒绝并给出清晰提示。
5. **`cmdStart` 守卫**：`ensureQoderReady` 仅对 `isQoderFamilyProvider(provider)` 调用，避免非 Qoder Provider 启动崩溃。
6. **参数守卫保持兼容**：
   - `--model` / `--reasoning-effort`：支持 `codex`、`qoder`、`qodercn`（`claude` / `opencode` 模型通过平台环境变量或 `--settings` 下发）
   - `--context-window`：仅 `qoder`、`qodercn`
   - `--settings`：仅 `claude`
7. **`require.main === module` 入口守卫**：命令行直跑行为不变，同时支持测试脚本安全导入内部解析函数。

## 使用方法

```bash
npm pack @alicloud/autowonder@0.3.53
tar xzf alicloud-autowonder-0.3.53.tgz
./runtime-patch/apply-patch.sh ./package

# 运行单元测试
node --test runtime-patch/tests/*.test.*
```

> **提示（关于 Go daemon 派单表约束）**：若当前版本的闭源 `autowonder-daemon` 二进制在派单路径仅内置 `qoder`/`qodercn`，请搭配仓库 `adapter/qodercli-shim.sh`（可移植 ACP/CLI 垫片）使用，详见 `docs-minimax/`。
