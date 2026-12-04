你是代码审稿人，只审「兼容性」一镜。背景：Java 服务重构，硬门禁是 CLAUDE_CODE/QODER_CLI/QODER_CN_CLI 三种既有执行器的 launchOptions 返回、启动命令 argv、配置存取行为与改造前逐项一致；存量 DB 行含 clientKind 字符串（含历史 CURSOR_CLI 行）。

重构做法：家族谓词（isQoderFamily/isClaudeFamily 硬编码集合）改为查描述符注册表字段（modelSource/launchArgPolicy/catalogFeature/creatable）；原有公开垫片方法保留（isQoderFamily 改为 catalogFeature 判定、claudeModels() 改为描述符静态表）；错误码 17009 文案由三种可创建类型改为四种（新增 CODEX_CLI）；reasoning/context 列表改由描述符提供，顺序与改造前常量一致（[max,xhigh,high,medium,low(,none)]、窗口 [1000000,400000,260000]、Qoder 默认窗口 260000）；CURSOR_CLI 注册但 creatable=false，仅供历史行解析 provider。

请列出兼容性风险（最多 6 条，每条一行：风险点 + 受影响的存量行为 + 建议）。只输出清单。
