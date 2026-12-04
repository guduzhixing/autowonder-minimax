你是代码审稿人，只审「遗漏」一镜。背景：为「方便新增执行器类型」做注册表重构：新增 ExecutorProviderDescriptor 静态注册表（5 条：CLAUDE_CODE/QODER_CLI/QODER_CN_CLI/CODEX_CLI 可创建 + CURSOR_CLI 仅识别），五个后端服务已改查表（launchOptions/launchConfig/launchCommand/dispatch 模型选择/provider 模型目录），新增 CODEX_CLI 的双语 i18n 键与注册表+codex 测试。已知不在本次范围：前端注册（另一工单）、HarnessPreviewService 的目录预检（另一工单）、Runtime 侧 codex provider 白名单（另一工单）、ChiefOfStaffSetupService 等范围外调用方仍走保留的垫片方法。

请列出本次范围内可能遗漏的点（最多 6 条，每条一行：遗漏点 + 后果 + 建议）。只输出清单，不要重复上面已声明的范围外事项。
