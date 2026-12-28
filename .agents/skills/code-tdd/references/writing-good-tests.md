# Mio 高质量测试编写铁律

**唯一标准：如果对应的生产代码或安全防线被删掉、改反或绕过，这个测试必须立刻变红。**

*(各端专属平台与安全约束实行单源路由，写对应端测试前直接查阅：[rust-core.md](../../../rules/rust-core.md) · [android-testing.md](../../../rules/android-testing.md) · [desktop-ui.md](../../../rules/desktop-ui.md)。)*

## 一、必须杜绝的四大假测试红旗

1. **RF1 同义反复助手测试**：只测一行布尔公式或常量字串，真实编排入口（`MainActivity`、Runner、真实 HTTP/Compose 宿主屏）零覆盖。
2. **RF2 绕过真实生产入口**：用假 lambda / 无状态回流假仓库 / mock 测 mock，绕开真实 SQLite/`DataStore`、真实 `HttpServer`、真实 `PreBlurredImage` 主分支或真实宿主屏；或把生产宿主胶水代码复制进测试文件。
3. **RF3 测试环境失明**：用 jsdom 宣称验证了 CSS 叠层；在 Windows 主机盲视 Unix 差异（`errno`、`is_absolute("/")`、`canExecute()`）或 Android Library Windows `DataStore` 差异（见 `android-testing.md`）；有 Robolectric SDK 36 能力仍用纯 JVM 假测 Compose 渲染。
4. **RF4 变异失明与自我治愈断言**：只写非空断言、只测 `Strict` 漏测 `Off`；或写自我治愈断言（`actual ?: expected` 再 `assertEquals(expected, actual)`），或异步回调吞异常伪装成超时。

## 二、真入口测试基线与卫生

- **Rust**：真实临时目录、内存/临时 `MioDb`、本地 TCP Mock LLM / Axum 路由跑真实工具与 Runner，覆盖 `Off`/`Strict`、相对/绝对路径、正常/越权负向用例。
- **Android**：按 [android-testing.md](../../../rules/android-testing.md) 执行（真实 `HttpServer`、Robolectric SDK 36 真实宿主屏、`OkioStorage`、`compose.waitUntil`）。
- **Desktop / Web**：覆盖失败/空态（`res.ok === false`、`res.status == null`、`trusted === false`）、工作区/节点切换丢弃过期响应与保活页闭包；禁用固定 `setTimeout` 赌时序，改用条件等待（参见 [condition-based-waiting.md](../../code-debug/references/condition-based-waiting.md)）。
- **测试卫生**：测对外可观测行为不测私有细节，不给生产类开测试后门；少 Mock，真依赖优先；**每写完一条负向测试做心智变异自问**：“把刚加的那行拦截注释掉，它会不会立刻变红？”——不会立刻重写。
