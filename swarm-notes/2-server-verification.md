# Issue #2 校验实录（Agent-Server，2026-12-04）

## 结论先行

**Maven 编译/单测未能在本环境跑通，原因是环境网络权限拦截，不是代码报错。**
不得据此宣称「测试通过」。已完成的替代校验见下文第 3 节；真实构建请在 CI 或
other_tcp 放行后的环境补跑：
`mvn -Dtest=ExecutorLaunchOptionsServiceTest,ExecutorI18nBoundaryTest,ExecutorServiceTest,ExecutorLaunchConfigServiceTest,McpToolServiceTest test`

## 1. 工具链准备（成功）

- 本机初始无 java/mvn。已 apt 安装 openjdk-21-jdk-headless（21.0.13.1，匹配 pom 的 java.version=21）
  与 maven 3.8.7；另从阿里云镜像下载 Maven 3.9.9 备用。

## 2. 构建失败的真实过程（按时间顺序）

1. Maven 3.8.7 直连 central：
   `Non-resolvable parent POM ... Could not transfer artifact org.springframework.boot:spring-boot-starter-parent:pom:2.7.18 from/to central: Unsupported or unrecognized SSL message`
2. 配 ~/.m2/settings.xml（出口代理 + 阿里云镜像）后，Maven 3.8.7 wagon：
   根因 `ProtocolException: The server failed to respond with a valid HTTP response`（经代理 CONNECT）。
3. Maven 3.9.9（原生 HttpClient 传输）经阿里云镜像：`Connection reset`；
   改走本地中继代理：`ClientProtocolException`；改走明文 HTTP 镜像
   （insecure.repo1.maven.org，curl 实测 200）：仍 `ClientProtocolException`，
   且 debug 日志确认请求确实指向本地中继（via 127.0.0.1:18080）却无连接到达。
4. 定性验证：用 Java 原生 Socket 直连本地中继端口，收到的不是中继响应，而是平台的
   拦截提示原文（大意）：「Other TCP connections is turned off for this assistant.
   To allow it, ask the user to open Muse settings -> Permissions -> Direct network
   protocols and switch other_tcp from Deny to Ask.」
   即本执行环境对 Java 进程的直连 TCP 被权限层拦截并回注提示文本，Java HTTP 栈
   （HttpURLConnection / wagon / HttpClient）一律解析失败。curl/git/npm 走的是
   已放行通道，所以克隆与包下载正常，唯独 Java 构建被挡。
5. 未尝试用 curl 预下载依赖塞本地仓库绕过该拦截——那等于绕开平台权限设置，
   应由用户把 other_tcp 改为 Ask 或由 CI 环境执行构建，不在本 Agent 职权内。

## 3. 已完成的替代校验（真实执行）

- `javac -proc:none` 对全部 8 个改动 Java 文件（3 个 main + 5 个 test）做解析校验：
  报错总数 92–100 条，**全部**为 `package ... does not exist` / `cannot find symbol`
  类依赖解析错误（无 classpath 所致），**语法错误 0 条**。采纳 M4 审稿意见修改后复验同样 0 语法错误。
- 人工逐项核对：launchOptions 的 Qoder 分支与改前逐行等价（models / 默认值 / catalog 时间戳）；
  CONTEXT_WINDOWS 含 1000000；ExecutorLaunchConfigService 对非 Qoder 家族本就只存 memoryMode、
  requireCompleteConfig 对非 Qoder 直接放行，解封不改变其行为；全仓 grep 已无
  「仅支持 QODER」旧口径残留（src 下 java + properties）。
- i18n 资源键核对：zh_CN 与 en_US 两份 properties 同步新增
  `executor.option.client.claude_code.description` 并同步更新
  `error.executor_client_kind_invalid`，与 ErrorCode 17009 诊断文案一致。

## 4. 遗留待办（给协调者 / Agent-QA）

- 在可构建环境补跑第 1 节所列 5 个测试类，重点看 ExecutorI18nBoundaryTest 与
  McpToolServiceTest（断言面最广）。
- 已知范围外问题：HarnessPreviewService 对 claude 类型会因 liveCatalog 恒为 null 而报
  MODEL_CATALOG_UNAVAILABLE 冲突（模板初始化预检走不通 claude）——该文件不在 #2 独占
  范围内，建议单开工单处理（让 claude 家族改用 launchOptions 的静态模型清单做预检）。
