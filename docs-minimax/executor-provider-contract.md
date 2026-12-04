# 执行器 Provider 描述符契约（多执行器可插拔架构）

目标：新增一种执行器 = 新增一条描述符 + 前端一条注册，不再到处改 `isQoderFamily / isClaudeFamily` 分支。
本契约由协调者定版，#7（服务端）与 #8（前端）共同遵守；字段命名以服务端 VO 为准，前端镜像。

## 描述符字段（每个 clientKind 一条）

| 字段 | 含义 | 例（CLAUDE_CODE） | 例（QODER_CLI） | 例（CODEX_CLI，#7 顺带新增验证可扩展性） |
|---|---|---|---|---|
| clientKind | 执行器类型 | CLAUDE_CODE | QODER_CLI | CODEX_CLI |
| provider | Runtime `--provider` 值 | claude | qoder | codex |
| labelKey / descKey | i18n 语义键 | executor.option.client.claude_code.* | …qoder_cli.* | …codex_cli.*（新增双语） |
| modelSource | 模型来源：CATALOG（实时目录）/ STATIC（静态表）/ FREEFORM（手填） | STATIC | CATALOG | STATIC |
| staticModels | STATIC 时的模型表 | MiniMax-M4, MiniMax-M3.1-Flash | — | MiniMax-M4, MiniMax-M3.1-Flash |
| defaultModel / defaultCreateModel | 默认模型 | MiniMax-M4 | 目录选（qmodel_latest/auto） | MiniMax-M4 |
| contextWindows / defaultContextWindow | 上下文档位 | [1M,400K,260K] / 1000000 | 同左 / 260000 | [1M,400K,260K] / 1000000 |
| reasoningEfforts | 推理档位（可按家族过滤） | 无 none（M4 约束） | 全量（含 none） | 无 none（M4 约束） |
| launchArgPolicy | 启动命令是否下发 --model/--reasoning-effort/--context-window/--token-aware-enable | 全不下发（模型靠环境变量/settings） | 全下发 | 下发 --model 与 --reasoning-effort（对齐 Runtime 既有检查：model/reasoning 仅 codex 与 qoder 家族可用） |
| catalogFeature | 是否走 QODER_MODEL_CATALOG_V1 目录协议 | 否 | 是 | 否 |

## 服务端改造原则（#7）

- 新增 `ExecutorProviderDescriptor`（不可变描述符 + 静态注册表，位于 executor 包），
  `ExecutorLaunchOptionsService` 的家族判断改为查表；`isQoderFamily/isClaudeFamily` 保留为兼容垫片或删除（以测试为准）。
- `ExecutorLaunchConfigService`、`ExecutorLaunchCommandService`、`DispatchModelSelectionService`、
  `ProviderModelCatalogService` 中的家族分支，凡能以描述符字段（modelSource/launchArgPolicy/catalogFeature）表达的，一律改查表；
  改不动的（如 Qoder 目录协议细节）在代码注释里标明「家族专属逻辑」并说明原因。
- **行为等价是硬门禁**：CLAUDE_CODE / QODER_CLI / QODER_CN_CLI 三种既有类型的 launchOptions、启动命令、配置存取
  与改造前逐项一致（以现有单测 + 新增等价性断言为证）。
- CODEX_CLI 作为第四种可创建类型加入注册表（STATIC MiniMax 模型），证明「加描述符即支持新执行器」；
  其 Runtime 侧白名单放行（cli.js patch #2）不在 #7 范围，单开后续工单，先保证平台侧可建可配。

## 前端改造原则（#8）

- `qoderOptions.ts` 演进为按 clientKind 查表的通用 `executorOptions` 解析：输入 clientKind + 服务端 launchOptions，
  输出该家族的模型/上下文/推理选项与默认值；Qoder 与 Claude 的现有行为（含双向整组重置）保持不变。
- 创建弹窗的 clientKind 列表与顺序改为单一注册表（含 CODEX_CLI，排在 Claude、Qoder 之后），文案全走双语 i18n。
- Codex 家族的选项口径复用 Claude 的 MiniMax 静态表（同一描述符数据），不另写一份。

## 验收

- 服务端：executor 相关全部单测通过 + 新增描述符注册表测试（四种类型齐全、字段自洽、未知类型拒绝）。
- 前端：executor 相关单测全过 + 新增 codex 家族用例。
- 两条线各走极致模式：M4 草案前置、三镜审稿、失败先 M4 根因分析。
