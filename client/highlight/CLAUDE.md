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
   - **无状态**：`HighlightEngine` 每次调用自建 `Matcher`，任何跨调用共享的可变状态都禁止
     （旧引擎 `passLock` 防的竞态靠结构性消除；守卫 = `CodeHighlighterTest` 并发两例，不得删）；
   - **无灾难回溯**：语言文件里的正则保持分支互斥（字符类不吃同一首字符）、懒量词必须带终结符；
   - **规则顺序 = 优先级**：同一位置先注册先命中，语言文件里的排列本身就是语义——调顺序是
     语义变更，golden 基线须同任务复核；
   - **拼回不变式**：token 拼接恒等于原文。捕获组须平铺覆盖整段命中（引擎有缝兜底，但那是
     防御网不是许可）。
4. **渲染与配色的归属（放错位置就是架构违规）**：
   - 色板（15 槽位 × 明暗两套）→ `client:designsystem/theme/CodeHighlightColors.kt`
   - **scope → SpanStyle 映射（唯一一份）→ `client:designsystem/format/CodeSpanStyles.kt`**
     （2026-11-14 自 `feature/chat/.../richtext/CodeHighlightText.kt` 上提：编辑器成为第二个消费方，映射再放消费方必然漂移）
   - tokens → `AnnotatedString` 的组装（各自保留）→ `client/contentui/.../render/CodeHighlightText.kt`（整块）与 `client:editor/ui/VisibleBlockHighlighter.kt`（按行切分 + 窗口化）
   - 组合外 LRU 缓存 → `client/contentui/.../render/HighlightCache.kt`

   本模块不导出任何颜色。token 的 scope 词表沿用 highlight.js 习惯，**映射表只有一份**（见上）——加新 scope 前先查那张表（含逐层回退），别发明映射不到的词。
5. **加语言 = 加一个文件 + 注册一行**：在 `languages/` 新建 `XxxLanguage.kt`，照
   `JsonLanguage.kt`（最小）或 `PythonLanguage.kt`（带子语言）的写法：
   `syntax("xxx", setOf(别名…)) { rule(正则, scope) … }`，再到 `languages/Languages.kt`
   的注册区加一行 `register(XXX)`——引擎与规则模型对语言一无所知，其余什么都不用动。
   注册顺序**无关**（没有自动检测）。模板串 / f-string 内文这类「内部语法」不进注册表，
   登记在同一文件的 `internalSyntaxes` 表。
6. **行数规范**：本模块全部文件受常规行数门约束（详版 → `design/claude/ui-rules.md` §3.3；自研模块无豁免——vendored 时代的豁免
   随树退役，`ops.md` §4 豁免名册已同步删除本模块条目）。
7. **退化是预期基线，不是 bug**：现收录 15 门常用语言（详见 `NOTICE.md` ③）+ 若干有意取舍（JS 正则字面量不着色、流式未闭合结构落回纯文本等）。不得顺手改既定取舍，要动先重新决策。
8. **回归门**：`./gradlew :client:highlight:test`（25 例：原 5 语言 golden 6 + 扩展 10 语言与 `<style>` 6 + API/并发 13）。动引擎或语言文件后必须跑；改 `Samples.kt` 原 5 语言 = 改基线，须同步复核预期。消费侧回归 `:client:contentui:testDebugUnitTest`、`:feature:chat:testDebugUnitTest` 与 `:client:editor:testDebugUnitTest`。
9. 消费方 = `feature:chat`（richtext 管线的代码块渲染）+ **`client:editor`（高级文本编辑器可见块着色，2026-11-14 新增）**。
   其他模块要复用先过「两次法则」，且**只准经 `CodeHighlighter` 公开 API**（`highlight` / `supports`），不得伸手进 `core/` 内部类型。
   - ⚠ 第二个消费方出现后，`token → SpanStyle` 映射已**上提到 `client:designsystem/format/CodeSpanStyles.kt`**（唯一一份）——加新 scope 去那里加，**不要在各消费方各写一张表**（必然漂移）。
   - 编辑器口径与聊天不同：只染**可见块**（窗口化），且样式区间**必须按行切分**（跨 `\n` 的 addStyle 会着色不均或整段丢失）。这两条钉在 `client:editor/ui/VisibleBlockHighlighter.kt` 与其测试里，**不要把编辑器需求回填进本模块**。

