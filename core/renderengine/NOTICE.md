# core:renderengine — 渲染引擎（vendored 源码模块）

本模块是 Mio 的富文本渲染引擎，收录**外来源码 vendor + 自研适配层**两类代码。
模块规则（core/renderengine/CLAUDE.md）：**原包名 = 外来源码（可对上游 rebase），`com.mine.mio.core.renderengine` 包名 = 自研适配层。**

## ① Markdown 引擎（已落地，2026-09-19）

- **来源**：[JetBrains/markdown](https://github.com/JetBrains/markdown) @ `70b10b0`（v0.7.4），Apache License 2.0（全文见本目录 `LICENSE`）。
- **vendor 范围**：上游 `src/commonMain/kotlin` 全树 96 文件，**保留原包名 `org.intellij.markdown.*`**（消费方 imports 不变，对上游 rebase 时只覆盖代码行）。
  上游的 buildSrc / 测试 / 其他平台源集（js/native/wasm）一律未收录。
- **改动清单**（Apache 2.0 §4 改动声明，使用 `[Mio patch]` / `[Mio vendored]` 行内标记；三个 flex 模板的既有标记缺口见核对报告）：
  1. `html/CommonDefs.kt` — KMP expect/actual 机械合并为单文件 JVM 实现
     （上游 commonMain/CommonDefs.kt + jvmMain/CommonDefsImplJvm.kt 二合一，语义逐行一致）。
     ⚠ rebase 时此文件需按上游两份源文件**重做合并**，不能直接覆盖。
  2. `parser/sequentialparsers/DelimiterParser.kt` + `parser/sequentialparsers/SequentialParserUtil.kt`
     — CJK 强调/加粗修复（flanking 规则把 CJK 字符视作词边界，commonmark-spec#650）。
     参照上游 markdown 库（Apache 2.0）的同功能补丁。
  3. `flavours/gfm/table/GitHubTableMarkerProvider.kt` — 允许 GFM 表格打断段落。
     参照上游 markdown 库（Apache 2.0）的同功能补丁。
  4. `parser/sequentialparsers/impl/MathParser.kt` — `$` 货币误判防护（`$5 … $10` 不再误解析为公式）。
     参照上游 markdown 库（Apache 2.0）的同功能补丁。
  5. `flavours/gfm/GFMFlavourDescriptor.kt` — **摘除 MathParser 解析链挂载**（2026-11-09）。
     公式定位唯一路径 = `core:contentui` 的 `MarkdownPreprocess` 预抽取；解析器级公式与预抽取双轨不一致
     （latex 关闭时 `$x$` 被剥壳成 span.math 且消费侧无人处理；`$5…$10` 货币防护被预抽取
     先执行绕过），收口单路径后 `$` 在解析器层一律字面输出（无 provider 的 DOLLAR 叶子由
     visitLeaf 按原文输出）。MathParser.kt 本体目前保留，第 4 条防护在现行 GFM 链不生效；同步上游时不再重放该失活补丁。
  6. `html/HtmlGenerator.kt`、`html/GeneratingProviders.kt`、`flavours/commonmark/CommonMarkFlavourDescriptor.kt`、
     `flavours/gfm/GFMFlavourDescriptor.kt`、`flavours/gfm/GFMGeneratingProviders.kt`
     — **可选 HTML 输出来源钩子**（2026-11-25）：`TagRenderer.printHtml(html, sourceNode)` 默认委托原单参方法；
     文本叶、原生 HTML、自动链接、代码/公式内容显式透传最具体 S2 节点或连续内容范围视图，合成标签/补白仍为 null。
     范围视图使用独立 `LeafASTNode`，不改原 AST 的 parent。旧调用和默认 HTML 输出保持不变；
     来源消费者可把生成 HTML 区间与 Jsoup tracked sourceRange 串接，无须反搜显示文字。
  7. `lexer/GeneratedLexer.kt` — Android 集合 API 兼容：`ArrayList.pop()` 使用 `removeAt(size - 1)`，
     避免 Java 21 编译下绑定 API 35 才提供的 `removeLast()`；现行 minSdk 26。
  8. `lexer/_MarkdownLexer.kt`、`flavours/gfm/lexer/_GFMLexer.kt`、`flavours/space/lexer/_SFMLexer.kt`
     以及对应三个 `.flex` 模板 — 现存 `toLowerCase()` → `lowercase()` 替换。
     Kotlin 产物用于本项目编译兼容；模板使用 Java 风格动作代码，现有模板替换尚未通过再生成验证，不能自动重放。
  9. `parser/TopLevelBuilder.kt` — 局部 `SuspiciousIndentation` lint 抑制，不改变解析行为。
- **行为基线**：vendored 树 = 上游基线 + 上述九组本地改动（含构建与兼容适配）。
  当前覆盖 18 个文件，逐文件证据与新基线处置见[Markdown 上游补丁核对](../../design/docs/渲染/Markdown上游补丁核对.md)。
  该报告只是核对：本模块当前仍为 0.7.4 基线，尚未升级到报告中的 0.7.18。
  回归门：`feature/chat` 的 `HtmlPassthroughProbeTest`（探针锁定 HTML passthrough 行为）+
  `core:contentui` 的 `MarkdownMathTest` / `MarkdownMathPipelineTest`（公式边界，2026-11-09 起）。
- **rebase 上游流程**：固定新版源码身份 → 核对上游已覆盖与本地失活的改动 → 以新源码为起点核对 CommonDefs.kt 合并 →
  仅适配仍必需的产品能力与构建限制，已覆盖或失活的补丁不重放 → 跑解析器反例、`HtmlPassthroughProbeTest` 与 richtext 全量回归。
  当前 0.7.18 的逐项取舍与未验证边界以补丁核对报告为准，不机械沿用旧补丁列表。

## ② 公式引擎（已落地，2026-09-19）

- **引擎**：[huarangmeng/latex](https://github.com/huarangmeng/latex)（MIT License），**直接依赖不 vendor**：
  Maven Central 坐标 `io.github.huarangmeng:latex-renderer:1.5.5`（单坐标；`latex-parser` / `latex-base`
  经其 `api` 传递暴露，不重复声明。⚠ 伞包 `io.github.huarangmeng:latex` 是 0.0.1 占位，**禁用**）。
  若将来必须打补丁才转 vendor（届时保留其原包名树 + MIT 版权头，规则同 ①）。
- **自研适配层**：`com.mine.mio.core.renderengine.latex.LatexEngine.kt`——
  `LatexFormula`（块级渲染原语）+ `LatexInlineMeasurer` / `rememberLatexInlineMeasurer`（行内测量器，
  同步非 Composable 测量 + 内置 LRU 缓存，失败返回 null 由调用方降级字面量）。
  **`com.hrm.*` 类型只允许出现在适配层文件内**，feature 层零接触（换引擎收敛点）。
- **块级位图缓存（2026-09-19 滚动卡顿手术）**：`LatexFormula` 不走引擎 `Latex()` 黑盒（其组合内状态随
  LazyColumn 回收销毁，滚回公式消息时逐条「零高度首帧→后台解析→高度跳变」= fling 再锚定卡顿主因），
  改走引擎**公开导出器** `rememberLatexExporter().export(latex, config, ExportConfig(scale=1f, PNG, 透明背景))`
  在 `Dispatchers.Default` 离屏栅格化（官方示例线程模型），成品存**进程级字节预算 LRU**（`BlockLatexBitmapCache`，
  8MB，键=latex+字号+颜色+density+fontScale，值=纯 androidx `ImageBitmap`+尺寸，不持 `com.hrm.*`）。
  命中 → 首帧终尺寸 Canvas 同步直绘（零跳变）；未命中 → **先同步测量终尺寸占位**（公开
  `LatexMeasurerState.measure` 经 `LatexInlineMeasurer.blockSize` + 屏幕级 `LocalLatexMeasurer` 通道，
  冷绑定零高度跳变、只剩像素淡入；每公式每进程至多付一次主线程几 ms，其余命中测量器 LRU-128），
  像素经异步导出回填（流式期间保持上一帧不塌零）。
  字体字节就绪自愈：`rememberLatexExporter` 内部 `remember(fontFamilies)`，KaTeX bytes 异步到达 →
  实例重建 → `LaunchedEffect(exporter, key)` 重启重导出 → 同键覆盖缓存为终版，无需门控。
- **引擎 ABI 依赖面（升级 huarangmeng/latex 前必查）**：仅公开 API——`rememberLatexExporter` /
  `LatexExporterState.export` / `ExportConfig` / `ExportResult` / `rememberLatexMeasurer` /
  `LatexMeasurerState.measure+inlineContent` / `LatexConfig` / `LatexTheme` / `Latex`。
  ⚠ 测量绘制内核（`LatexRenderer`、`RenderStyleKt.toContext`、`defaultLatexFontFamilies`、
  `LatexRenderResult`）在 1.5.5 **Kotlin 元数据即 internal**（字节码名称未混淆是 ABI 假象，编译器按
  元数据判可见性——2026-09-19 直调尝试编译失败实证），master 同源；勿再尝试直调或反射。
- **消费方**：`core/contentui` render——`MathText`（薄壳 → `LatexFormula`）、`MathBlock`（容器语义不变）、
  `MarkdownMath.appendMathInline`（`measurer.inlineContent` 替换手搭 Placeholder + assumeLatexSize 路径；
  测量器自 `MarkdownInline.InlineParagraphText` 的 composition 创建后下传）。
- **验证记录**（第二步五项验证，全部通过）：
  1. 流式容错 ✓ — `IncrementalLatexParser` 半截公式/逐字符喂入/非法命令均不抛（`LatexStreamingToleranceTest` 5 例）；
  2. 版本耦合 ✓ — 1.5.5 由 Kotlin 2.3.10 + CMP 1.10.3 构建，本项目 Kotlin 2.4.10 + Compose BOM 2026.08.00 编译消费无碍；
  3. 真实语料覆盖 ✓（解析级）— 分式/矩阵/cases/中文 \text/上下标/根式/积分/希腊字母/可扩展箭头全部非空文档；
  4. 渲染保真 ✓ — 真机验收通过（2026-09-19）；
  5. 性能 ✓ — 真机验收通过（2026-09-19）。
- **旧引擎铲除记录**（本项目不用 git，删除不可恢复，奉用户明令执行）：真机验收通过后，
  旧 jlatexmath 完整实现 `feature/chat …/richtext/MathTextJLatexMath.kt`（死代码候命态）已删除，
  jlatexmath 三坐标已自 `libs.versions.toml` / `feature/chat/build.gradle.kts` 移除（2026-09-19）。
