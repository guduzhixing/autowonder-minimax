# runtime-patch — 放行官方 Runtime 的 claude provider（issue #1）

官方 Runtime（npm 包 `@alicloud/autowonder`）的 Go daemon 本已实现 claude provider，
但 JS 启动层 `bin/cli.js` 硬拒绝一切非 Qoder provider。本 patch 只动 JS 层、最小化放行 claude，
使执行器可以「Claude Code harness + MiniMax M4」方式运行（方案 A）。

## 内容

- `apply-patch.sh` — 可重放、幂等的 patch 脚本（带 `autowonder-minimax patch #1` 标记判断；
  每处替换锚定 0.3.53 原文并断言出现次数，上游漂移时报错退出而非误打）
- `cli.js` — 脚本对 0.3.53 产出的 patched 全文（与脚本产出一致，可直接替换包内同名文件）
- `verification.log` — 对照/消融/本体的三轮真实验证输出与验证边界

## 改动点（共 8 处）

1. 从 `./shared` 追加导入既有的 `findOnPath`。
2. `detectProvider()`：qoder 之后追加 claude 探测（qoder 仍排第一，双装机器默认行为不变）。
3. `assertSupportedProvider()`：放行 `claude`，拒绝文案同步；其他 provider 仍硬拒绝。
4. `cmdStart` 守卫：`ensureQoderReady` 改为仅 Qoder 家族调用（消融实测证明对 claude 必崩，必需项）。
5. connect 用法行、`No agent CLI detected`（connect/start 两处）、帮助文本同步加入 claude。

Qoder 逻辑零改动。

## 使用

```bash
npm pack @alicloud/autowonder@0.3.53
tar xzf alicloud-autowonder-0.3.53.tgz
./apply-patch.sh ./package
# 然后按平台生成的启动命令运行，把 --provider 改为 claude，并加 --settings 指向 Claude 配置
```

## 已知边界

- `--model` / `--reasoning-effort` 对 claude 仍会被官方既有检查拒绝——这是有意的：
  claude 的模型走 `--settings` 文件或 `ANTHROPIC_MODEL` 环境变量，与服务端对非 Qoder 家族
  不下发 `--model` 的现状契合。接 MiniMax 时 settings 里写
  `ANTHROPIC_BASE_URL=https://api.minimax.cn/anthropic`、`ANTHROPIC_MODEL=MiniMax-M4`，
  Key 走平台工作区环境变量下发，不写进任何文件。
- reasoning 不得设 `none`（MiniMax-M4 不支持关闭思考）。
- 每次官方 Runtime 升级后重跑 `apply-patch.sh`；若锚点断言失败，说明上游已漂移，
  需人工比对新版 cli.js 后更新脚本，不要强行套用旧 patched 全文。
