# client:highlight — 模块铁律（进入本目录自动加载）

> 代码语法高亮引擎：**自研轻量词法扫描器**（2026-10-05 起零 vendored 代码；前身的 vendored
> 移植链与退役登记 = 本目录 `NOTICE.md` ②）。模块详述 = `design/claude/architecture.md`。

1. **包名统一铁律**：本模块全部源码一律 `com.mine.mio.core.highlight.*`
   （子包 `…highlight.core` = 规则模型与引擎，`…highlight.languages` = 语言定义与注册表）。
   不开任何包名例外（2026-09-23 用户拍板，沿用）。
   **自研的配色与渲染一律不在本模块**，见第 4 条。
2. **纯 Kotlin/JVM 铁律**：本模块零 Android、零 Compose、零协程、零 Koin 依赖，唯一外部符号是
   `java.util.regex.Pattern`。加任何 `android.*` / `androidx.*` / `org.koin.*` 依赖或 import 即违规
   —— 这是本模块能被纯 JVM 单测直跑、且不把 Compose 拖进引擎的前提。
3. **引擎不变式（动内核前必读）**：
   - **无状态**：`HighlightEngine` 与 `LineHighlightEngine` 每次调用自建 `Matcher`，任何跨调用共享的可变状态都禁止（`HighlightState` 为纯不可变数据类；守卫 = `CodeHighlighterTest` 并发两例，不得删）；
   - **行级状态机 + 首字符快筛门**：`FirstCharGate` 做零假阴性首字符位掩码剪枝；跨行构造通过 `multilineRule` 声明，行状态机 `tokenizeLine(prevState, line) -> (nextState, tokens)` 支持未闭合跨行构造实时着色、`updateLines` 前序未变行引用复用（`===`）与中间编辑状态收敛 bail-out，且单行 token 永不跨 `\n`；
   - **无灾难回溯**：语言文件里的正则保持分支互斥（字符类不吃同一首字符）、懒量词必须带终结符；
   - **规则顺序 = 优先级**：同一位置先注册先命中，语言文件里的排列本身就是语义——调顺序是
     语义变更，golden 基线须同任务复核；
   - **拼回不变式**：token 拼接恒等于原文。捕获组须平铺覆盖整段命中（引擎有缝兜底，但那是
     防御网不是许可）。
4. **渲染与配色的归属（放错位置就是架构违规）**：
   - 色板（15 槽位 × 明暗两套）→ `client:designsystem/theme/CodeHighlightColors.kt`
   - **scope → SpanStyle 映射（唯一一份，带 `CodeSpanStylePalette` 预分配零分配缓存）→ `client:designsystem/format/CodeSpanStyles.kt`**
   - tokens → 渲染壳的组装（全仓 3 个薄壳按宿主形态各自保留）：
     - `client/contentui/.../render/CodeHighlightText.kt` + `MarkdownCodeSource.kt` + `MarkdownCodeBlock.kt` + `CodeViewer.kt`（聊天/轨迹/工具结果/富内容 8 行冻结行组 + 全屏查看器可见段按需贴色）
     - `client:editor/ui/VisibleBlockHighlighter.kt`（编辑器可见块按行切分 + 窗口化）
     - `feature:netcapture/.../component/VirtualCodeBlock.kt`（网络抓包 SSE/JSON 原始报文虚拟化查看器）
   - 组合外 L0 LRU 缓存 → `client/contentui/.../render/HighlightCache.kt`（含 `HighlightCache` 与主题无关的 `HighlightLinesCache`）

   本模块不导出任何颜色。token 的 scope 词表沿用 highlight.js 习惯，**映射表只有一份**（见上）——加新 scope 前先查那张表（含逐层回退），别发明映射不到的词。
5. **加语言 = 加一个文件 + 注册一行**：在 `languages/` 新建 `XxxLanguage.kt`，照
   `JsonLanguage.kt`（最小）或 `PythonLanguage.kt`（带子语言）的写法：
   `syntax("xxx", setOf(别名…)) { rule(正则, scope) … }`，再到 `languages/Languages.kt`
   的注册区加一行 `register(XXX)`——引擎与规则模型对语言一无所知，其余什么都不用动。
   注册顺序**无关**（没有自动检测）。模板串 / f-string 内文这类「内部语法」不进注册表，
   登记在同一文件的 `internalSyntaxes` 表。
6. **行数规范**：本模块全部文件受常规行数门约束（详版 → `design/claude/ui-rules.md` §3.3；自研模块无豁免——vendored 时代的豁免
   随树退役，`ops.md` §4 豁免名册已同步删除本模块条目）。
7. **退化是预期基线，不是 bug**：现收录 16 门语言（15 门通用编程语言 + 专供抓包的 `sse`）+ 若干有意取舍（JS 正则字面量不着色等）。行状态机模式下，流式未闭合跨行注释/多行串/模板串/`<script>`/`<style>` 可实时着色；全量 `highlight()` 兼容入口保持原 golden 行为。
8. **回归门**：`./gradlew :client:highlight:test`（30 例：原 25 例 golden/并发/前缀契约 + `LineHighlightEngineTest` 5 例行状态机/跨行/增量复用/SSE/性能）。动引擎或语言文件后必须跑；消费侧回归 `:client:contentui:testDebugUnitTest`、`:client:editor:testDebugUnitTest`、`:feature:netcapture:testDebugUnitTest` 与 `:feature:chat:testDebugUnitTest`。
9. 消费方 = `client:contentui`（主聊天 / 轨迹 / 工具结果 / 富内容 / 全屏查看器）+ `client:editor`（高级文本编辑器可见块着色）+ `feature:netcapture`（网络抓包 SSE/JSON 原始查看器）。
   全仓语法高亮统一收口到 `CodeHighlighter` 公开 API（`highlight` / `highlightLine` / `highlightLines` / `updateLines` / `supports`）与 `client:designsystem/format/CodeSpanStyles.kt` 单一色板映射，禁止各模块手写词法扫描器或重复映射表。

