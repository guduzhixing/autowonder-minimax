代码审稿，只审正确性。Java 重构：执行器家族判断改为查 record 描述符注册表（字段：ModelSource{CATALOG,STATIC,FREEFORM}、LaunchArgPolicy{model,reasoningEffort,contextWindow,tokenAware}、catalogFeature、creatable）。五服务按字段分支：launchOptions 按 modelSource 选实时目录或静态表；配置存取按 policy 决定落库字段；argv 按 policy 组装；dispatch 复验仅 CATALOG 查目录；目录服务按 catalogFeature 判定 provider 映射。新增 CODEX_CLI：STATIC+policy(model,reasoning) 下发两参。

列最多 5 条正确性风险，每条一行：风险+触发条件+建议。只输出清单。
