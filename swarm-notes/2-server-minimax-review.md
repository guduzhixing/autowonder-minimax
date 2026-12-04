# Issue #2 服务端改动 — MiniMax-M4 异构审稿留痕

- 审查者：MiniMax-M4（经 custom.minimax 连接器助手 minimax_api.py 调用，订阅 Key 由连接器托管）
- 被审对象：分支 swarm/server/2-claude-executor 的完整 diff（508 行）。M4 对大 prompt 两次因思考
  长度耗尽 max_tokens（6000 / 20000）未产出正文（finish_reason=length、正文为空），第三次改用
  「核心文件 diff + 其余改动摘要 + 简洁输出约束」后正常返回（finish_reason=stop）。此过程如实记录，
  不以失败的两次调用充数。

## M4 审稿意见原文（第三次调用，2026-12-04）

### 严重问题
- 未发现阻断问题。当前入口仅允许三类客户端；Claude 走静态模型且不访问目录服务，Qoder 的目录/fallback、默认值及选项逻辑保持不变。

### 一般问题
- `launchOptions` 实际将“所有非 Qoder”都视为 Claude，新增的 `isClaudeFamily` 未使用。当前结果正确，但未来扩展可创建类型时可能静默下发 MiniMax 选项。
- Claude 复用完整 `CONTEXT_WINDOWS`，需确认 `1000000` 确实在可选列表，并核实 M4、Flash 均支持所列窗口；否则默认值可能无法提交。
- 未见 Claude 正向创建链路及列表首位断言；仅测试 `launchOptions` 不足以覆盖持久化和启动参数。

### 建议
- 使用 `isClaudeFamily` 显式分支并拒绝未知 provider；补充默认值合法性、Claude 创建链路、列表顺序及 Qoder 回归测试。

### 总体结论
- 核心改动符合目标，Qoder 路径未见行为变化；补齐上述校验和测试后可合入。

## 采纳情况（Agent-Server 判断）

1. **`isClaudeFamily` 未使用 / 非 Qoder 即 Claude** —— ✅ 采纳。
   已改 launchOptions：reasoningEfforts 与 defaultContextWindow 改由 `isClaudeFamily(provider)`
   显式决定，并加注释说明 requireCreatableClientKind 已把 provider 限定为 qoder/qodercn/claude。
   「拒绝未知 provider」未单独加：该入口的未知类型在 requireCreatableClientKind 处已被拒，
   再加一层拒绝属重复防御，不采纳这一半。
2. **确认 1000000 在可选列表内** —— ✅ 已核实（原本即成立）。
   CONTEXT_WINDOWS 首项即 1000000；新增单测同时断言 claude 的 contextWindows=
   [1000000, 400000, 260000] 且默认 1000000 在列表内。M4 的 1M 上下文有 MiniMax 官方文档
   依据（见 docs-minimax/调研与改造方案.md）；M3.1-Flash 的窗口未单独核到官方数字，
   但 Flash 只是可选项、默认是 M4，此风险留待 #5 端到端验收时实测确认。
3. **创建链路与列表首位断言不足** —— ◐ 部分采纳（指出的问题一半不成立）。
   列表首位断言已有：ExecutorLaunchOptionsServiceTest 与 McpToolServiceTest 均断言
   creatable 列表为 [CLAUDE_CODE, QODER_CLI, QODER_CN_CLI] 且首项 label 为 Claude Code。
   创建链路已有存量覆盖：ExecutorLaunchConfigServiceTest 的 resolveForCreate(CLAUDE_CODE) 用例、
   McpToolServiceTest 的 CLAUDE_CODE 创建用例（断言非 Qoder 配置只存 memoryMode、model 等为 null）。
   本次未再新增重复用例；Qoder 回归由原有全套 Qoder 断言保持不变即构成覆盖。
