# Mio 高质量测试编写铁律

写测试的唯一标准：**如果对应的生产代码或安全防线被删掉、改反或绕过，这个测试必须立刻变红。**

## 一、必须规避的四大假测试红旗（编码期提前杜绝）

1. **同义反复助手测试**：只测一行布尔公式或常量包含某几个字，却不测真实编排入口（`MainActivity`、Runner、真实 HTTP 路由、真实 Compose 宿主屏）。
2. **绕过真实生产入口（mock 测 mock）**：用假 lambda 调内部 helper，绕开真实依赖（例如跳过真实 `MioDb`/SQLite、跳过真实 `HttpServer` + `RemoteHttpClient`、跳过真实 `SessionConfigScreen` 宿主编排只渲染子卡片）。
3. **测试环境失明**：
   - 在 jsdom 下宣称验证了 CSS 叠层/遮挡；
   - 在 Windows 主机上写路径/权限测试却忽略 Unix 差异（`Path::new("/").is_absolute()`、`File.canExecute()` 在 Windows 恒为 `true`、Linux `errno 17 = EEXIST` 而 Windows `17 = EXDEV`）；
   - 仓库已有 Robolectric `@GraphicsMode(GraphicsMode.Mode.NATIVE)`（SDK 36）时仍只用纯 JVM 假测 Compose 渲染。
4. **变异失明**：只写非空断言、只测 `Strict` 漏测 `Off`、只测相对路径删软链漏测绝对路径、或只跑 `echo ok` 却不验证真实工作目录 `pwd`——即使真实 Bug 就在代码里，测试依然绿灯。

## 二、Mio 各端真入口测试基线

- **Rust（`core-rs/`）**：
  - 优先使用真实临时目录、`MioDb` 内存/临时 SQLite、本地 TCP Mock LLM / Axum 路由跑真实工具与 Runner 入口；
  - 涉及路径/软链/权限的测试，必须同时测 `SandboxMode::Off` 与 `Strict`、相对路径与绝对路径、存在目标与悬空软链、正常用例与越权负向用例；
  - 跨平台差异（如 `errno`、`is_absolute`、尾随 `.`）必须显式写清平台条件与契约测试。
- **Android（Kotlin / Compose）**：
  - 网络/协议层使用真实 `HttpServer` + `RemoteHttpClient` + `ServerEventStream` 测线协议、错误码、取消传播与 SSE 失效（覆盖退订/切后台场景）；
  - UI 编排层用 Robolectric（SDK 36）渲染**真实宿主屏**（如 `SessionConfigScreen`、`WorkspaceProjectSkillsGateHost`），禁止仅拼假 lambda 测无状态子控件；
  - 拒绝静默空操作（如 `findObject(...)?.click()`），必须用 `checkNotNull` 硬断言。
- **Desktop / Web（`desktop/`）**：
  - 除组件行为外，覆盖状态失败态（`res.ok === false`、`res.status == null`、`status.trusted === false`）、工作区/节点切换丢弃过期响应与保活页闭包；
  - 禁止靠固定 `setTimeout` 赌时序，改用条件等待（参见 `code-debug` 中的条件等待指南）。

## 三、测试代码卫生铁律

- **测行为，不测实现细节**：不给生产类添加仅供测试用的后门方法；不在测试里断言日志措辞或私有字段，只断言对外可观测行为与状态变化。
- **少 Mock，真依赖优先**：仅在外部网络、系统硬件或不可控外部进程边界做隔离；一旦用 Mock，严禁只断言“Mock 被调了一次”而跳过真实结果断言。
- **每写完一条负向测试做一次心智变异校验**：反问自己“如果我把刚加的那行安全拦截注释掉，这条测试会挂吗？”——不会挂就立刻重写断言。
