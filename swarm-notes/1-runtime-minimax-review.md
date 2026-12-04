# Issue #1 — MiniMax-M4 异构审稿记录

## 审稿过程（如实）

- 第一轮把完整 diff（90 行）作为 prompt 交 M4 审查：OpenAI 协议 3000/8000 tokens、Anthropic 协议
  8000/16000 tokens 共四次调用，输出全部耗在 thinking 上、正文为空（M4 未设 effort 时默认按 max 思考，
  长审查 prompt 会触发思考膨胀）。M3.1 Flash 同 prompt 亦然。
- 改用短 prompt（只给改动要点、不贴 diff）后 M4 正常返回正文（1954 completion tokens）。
- **蜂群操作教训：给 MiniMax 的审稿 prompt 要短、要给要点而非全文；max_tokens 需给足（≥16000 档或短 prompt）。**

## M4 审稿原文（短 prompt 版）

> a) 容易遗漏 provider 规范化/别名、显式参数或配置校验、daemon 参数透传，以及其他命令中的 Qoder 专属安装、就绪和路径守卫。
> b) 合理，Qoder 优先可保持向后兼容，但显式 provider 应高于 PATH 自动探测。
> c) 结论：需修改，补齐上述检查及 claude 显式指定、双 PATH、缺失或启动失败测试后再合并。

## 协调者核验与裁决

- 对 a)：协调者已对 patched cli.js 全文 grep 复核——`ensureQoderReady` / `ensureQoderNodeVersion` /
  `findQoderExecutable` 的全部剩余调用点均位于 `isQoderFamilyProvider(provider)` 守卫之内
  （connect 路径 435/456 行、start 路径 625 行已由 patch 加守卫），无遗漏守卫点。daemon 参数透传
  （AUTOWONDER_PROVIDER / AUTOWONDER_CLAUDE_SETTINGS）在原版即按 provider 通用处理，无需改。
- 对 b)：原版逻辑即 `requestedProvider || providers[0]`，显式指定本就高于自动探测，满足。
- 对 c) 的测试要求：部分采纳——「claude 显式指定」已由 RUN2 实测覆盖；「双机双 PATH（qoder+claude 同装）」
  与「claude 缺失/启动失败」两项测试转入 issue #5 端到端验收，不阻塞本 patch 合并。
- 裁决：**可合并**（M4 的必改项经核验均已满足或已转工单跟踪）。
