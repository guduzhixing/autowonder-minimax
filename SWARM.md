# SWARM.md — 多 Agent 蜂群协调开发协议

本仓库（guduzhixing/autowonder-minimax）的改造由 **Muse 协调者 + MiniMax 蜂群** 完成。
目标：把 AutoWonder 默认执行器从 Qoder 家族改为 **Claude Code harness + MiniMax M4**（方案 A）。
调研依据见 `docs-minimax/调研与改造方案.md`。

## 角色分工

| 角色 | 执行者 | 职责 |
|---|---|---|
| 协调者 Coordinator | Muse（主会话） | 拆解任务、分配工单、冲突仲裁、串行合并、终验、对用户汇报 |
| Agent-Runtime | Muse 子代理 + MiniMax-M4 副驾 | patch 官方 Runtime 的 `bin/cli.js`（放行 claude provider），本地模式验证领单跑通 |
| Agent-Server | Muse 子代理 + MiniMax-M4 副驾 | 服务端解封 `CLAUDE_CODE`：ExecutorLaunchOptionsService、ErrorCode、McpToolService、启动命令 |
| Agent-Frontend | Muse 子代理 + MiniMax-M3.1-Flash 副驾 | 前端创建对话框与 qoderOptions 增加 Claude Code / MiniMax 模型项 |
| Agent-Review | MiniMax-M4（异构审稿） | 对每个 PR 的 diff 做独立审查：正确性、遗漏、与上游的兼容性 |
| Agent-QA | 协调者直跑（确定性工具） | 编译、单测、Runtime 本地 dispatch 冒烟；结论只认日志与测试输出 |

MiniMax 调用通道：`python3 ~/workspace/custom-connectors/custom.minimax/bin/minimax_api.py chat --model MiniMax-M4 --prompt-file <file>`
（订阅 Key 由连接器托管，不落盘、不进仓库、不进日志。M4 编码能力已实测：四道递增难度题全满分，见 minimax-coding-bench。）

## 极致模式（2026-12-04 用户定：MiniMax 为最高额度档，不省着用）

额度不是约束，质量与速度才是。每条工单默认走满配流程：

1. **动手前**：先让 M4 出一版方案/草案（短 prompt、给要点），执行 Agent 对照草案再动手——不许跳过。
2. **完成后三镜审稿并行**：同一 diff 同时发三路 MiniMax 审查——正确性镜、兼容性镜（与上游行为差异）、
   遗漏镜（守卫点/边界/文案同步），三路结论汇总后逐条裁决留痕。
3. **测试失败先问 M4**：失败日志先交 M4 做根因分析（短 prompt + 关键日志片段），再动手修。
4. **模型路由**：质量关键一律 M4；只有纯机械、批量、低风险的活才用 M3.1 Flash。
5. **prompt 纪律**（实测教训）：给 MiniMax 的 prompt 要短、给要点不给全文；长 diff 只给关键片段；
   max_tokens 给足，否则 M4 的思考会耗尽预算、正文为空。
6. **MiniMax 优先产线**（2026-12-05 用户令：让更多 Agent 用 MiniMax）：分工定版为
   「MiniMax 做生产、Muse 做编排与核验」——凡边界清晰的生产单元（代码初稿、脚本、测试用例、
   日志初判、文案）默认先交 M4/Flash 产出，多个单元并行发多个 M4 实例同时干；
   Muse Agent 只做拆解、审校、集成、跑测试与最终裁决，不与 MiniMax 抢生产。
   直产 prompt 必须携带既有类型的真实签名（#7 教训：否则对题不对码）。
7. **编排与审核的 MiniMax 化**（2026-12-05 用户点选定版）：
   - **编排由 M4 出方案**：每条新工单开工前，先由 M4 产出拆解方案与派工计划（短 prompt 给目标与约束），
     Muse 协调者照方案执行；实测与方案不符时协调者纠偏并在工单留痕说明，不许无声偏离。
   - **审核全走 MiniMax**：审稿改为 M4 主审 + M4 交叉复核（不同视角 pass）双层制，原三镜并入此制；
     Muse 只在两层意见冲突时仲裁，并以自动化测试为最终裁判——测试不过，审稿结论再好也不合并。

## 协调规则（铁律）

1. **工单即真相**：每个工作流一条 GitHub Issue；状态以 Issue/PR 为准，本文件与本地看板只是镜像。
2. **文件独占**：同一文件同一时刻只归一个 Agent。分配表写在 Issue 里；撞车由协调者仲裁，先到先得。
3. **分支隔离**：每个 Agent 一个 worktree + 一条分支 `swarm/<agent>/<issue号>-<slug>`，互不写对方工作区。
4. **制作并行、合并串行**：编码可并行；合并回 `dev/minimax-executor` 只能由协调者逐条串行执行，合一条验一条。
5. **副驾留痕**：调用 MiniMax 出的草案/审稿意见存 `swarm-notes/<issue号>-<agent>.md`，采纳与否由执行子代理判断并注明——不许无声吞掉，也不许盲从。
6. **M4 硬约束**：reasoning 不得设 `none`（M4 不支持关闭思考）；默认 effort=medium；effort 不写死在代码里。
7. **密钥零落盘**：任何 Key/Token 不得写入仓库、脚本、日志；需要密钥的网络动作与写文件动作分进程执行。
8. **终验口径**：交付结论必须来自真实运行日志（编译/测试/dispatch 回执），不许以「应该没问题」结案。

## 工作流（每条工单）

```
Issue 建立 → 协调者分配（文件独占表） → Agent 分支开发（MiniMax 副驾草案）
→ Agent-QA 确定性校验 → Agent-Review（MiniMax-M4）异构审稿 → PR
→ 协调者串行合并 → Issue 关闭并回填验证证据
```

## 当前工单

- #1 Runtime patch：放行 claude provider 并本地验证一单（Agent-Runtime）
- #2 服务端解封 CLAUDE_CODE 执行器（Agent-Server）
- #3 前端执行器创建入口增加 Claude Code + MiniMax（Agent-Frontend）
- #4 平台自带 AI 切 MiniMax（配置项，协调者直办）
- #5 端到端验收：同一工单 Qoder 默认 vs MiniMax 执行器对比跑（Agent-QA）

进度以 GitHub Issues 为准：https://github.com/guduzhixing/autowonder-minimax/issues
