# client:highlight — 代码语法高亮引擎规约

本模块是纯 Kotlin 自研轻量词法扫描器（无外来源码，历史演进见 [NOTICE.md](NOTICE.md)）。

1. **包名与零平台依赖**：统一使用 `com.mine.mio.core.highlight.*`（`core` 放规则引擎，`languages` 放语法定义）。本模块只依赖标准库 `java.util.regex.Pattern`，不引入任何 `android.*`、`androidx.*`、协程或 Koin 依赖，确保纯 JVM 单测可直接运行。
2. **引擎核心约束**：
   - **无共享可变状态**：`HighlightEngine` 与 `LineHighlightEngine` 每次调用自建 `Matcher`，`HighlightState` 保持纯不可变（由 `CodeHighlighterTest` 并发用例守护）。
   - **行状态机与性能**：`FirstCharGate` 做首字符位掩码快筛；跨行语法通过 `multilineRule` 声明，单行 token 不跨 `\n`；语言正则保持分支互斥、懒量词必带终结符，避免灾难性回溯。
   - **顺序即优先级、拼接即原文**：先注册的规则先命中（调顺序属于语义变更，需复核 golden 测试）；所有输出 token 拼回必须恒等于输入原文。
3. **职责分工（本模块不负责配色与 UI）**：
   - 15 槽明暗色板 → `client:designsystem/.../theme/CodeHighlightColors.kt`
   - `scope -> SpanStyle` 唯一映射表 → `client:designsystem/.../format/CodeSpanStyles.kt`（新增 scope 前先查此表）
   - UI 渲染宿主 → `client:contentui`（聊天/代码块/查看器）、`client:editor`（文本编辑器）、`feature:netcapture`（抓包报文查看器）
4. **新增一门语言**：参照 `JsonLanguage.kt` 或 `PythonLanguage.kt` 在 `languages/` 下新建 `XxxLanguage.kt`，再到 `languages/Languages.kt` 注册一行 `register(XXX)` 即可（模板字符串内嵌子语法放同文件的 `internalSyntaxes`）。
5. **回归验证**：修改引擎或语法规则后运行 `./gradlew :client:highlight:test`，按需加跑 `:client:contentui:testDebugUnitTest`、`:client:editor:testDebugUnitTest`、`:feature:netcapture:testDebugUnitTest`。
