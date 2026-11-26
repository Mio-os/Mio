# core:renderengine — 渲染引擎（vendored 源码模块）

本模块是 Mio 的富文本渲染引擎，收录**外来源码 vendor + 自研适配层**两类代码。
模块规则（core/renderengine/CLAUDE.md）：**原包名 = 外来源码（可对上游 rebase），`com.mine.mio.core.renderengine` 包名 = 自研适配层。**

## ① Markdown 引擎

- **发布基线**：[JetBrains/markdown](https://github.com/JetBrains/markdown)，Maven Central `org.jetbrains:markdown-jvm:0.7.18` 的官方 sources JAR，Apache License 2.0（全文见本目录 `LICENSE`）。本模块内置源码，不依赖该 Maven 二进制。
- **固定源码身份**：发布源包全部 102 个 Kotlin 文件（101 common + 1 JVM）与上游提交 [`c9d0b18441b9fe27e1eaddcb138b41f17e4be7de`](https://github.com/JetBrains/markdown/tree/c9d0b18441b9fe27e1eaddcb138b41f17e4be7de) 对应文件逐一相同（只忽略换行符）。不是 master，也不是另一个补丁标签。
- **源包校验**：`markdown-jvm-0.7.18-sources.jar` SHA-256 = `b10abb1daf5b2dd3ff1a419afd1713707ba0b5de2bc356a4b3066fa0f880269b`；同提交仓库归档 SHA-256 = `9e9f98edd0185644caf12057e0de7e0694242cfbbddbdd9be2da8b5a5c8388a7`。
- **vendor 范围**：101 个 common Kotlin 文件，其中 CommonDefs 合并 JVM 实现；另含同提交的 3 个 flex 模板和 1 个 Ruby 转换器。保留原包名 `org.intellij.markdown.*`，不收录其他平台、上游构建或测试源集。
- **本地适配**（Apache 2.0 §4 修改声明；改动处带 `[Mio patch]` / `[Mio vendored]`）：
  1. `html/CommonDefs.kt`：按该发布版 common/JVM 两份源文件重新核对的单平台合并；去除 expect/actual，保留 JVM 行为。
  2. `parser/sequentialparsers/DelimiterParser.kt`、`SequentialParserUtil.kt`：中文相邻强调边界；保留 Mio 的 CJK 显示约定，英文边界与代码字面量仍执行原规则。
  3. `flavours/gfm/GFMFlavourDescriptor.kt`：摘除默认 MathParser 挂载。公式入口归 `core:contentui` 的 MarkdownPreprocess；关闭公式时美元符按原文显示。这里保留最小源码摘挂，避免各个原始 GFM 消费者再次形成公式双轨。
  4. `html/HtmlGenerator.kt`、`GeneratingProviders.kt`、`flavours/commonmark/CommonMarkFlavourDescriptor.kt`、`flavours/gfm/GFMFlavourDescriptor.kt`、`GFMGeneratingProviders.kt`：显式可选 HTML 来源钩子，默认输出不变；含新上游 Diff 行包装分支的代码来源。合成标签/补白没有原文来源，不改变原 AST parent。
  5. `lexer/_MarkdownLexer.kt`、`flavours/gfm/lexer/_GFMLexer.kt`、`flavours/space/lexer/_SFMLexer.kt`：Kotlin 2.4 所需的 `toLowerCase()` → `lowercase()`。Java 风格 flex 模板保持上游原样，不机械改为 Kotlin 调用。
  6. `parser/TopLevelBuilder.kt`：Android lint 实测仍报告 SuspiciousIndentation，局部文件抑制保留上游布局，不改变解析行为。
- **上游原生能力**：HTML EOF/容器约束修复、表格打断段落、Android 安全的 `removeAt(lastIndex)` 均使用上游实现；未启用的 MathParser 本体保持上游代码。
- **缓存边界**：`core:contentui` 的 FinalMarkdownCodec 版本同时进入文件键，升级后拒绝旧解析产物，按原文重新生成；不变更聊天数据库。
- **回归入口**：`core:contentui` MarkdownParserUpgradeTest、MarkdownParserCacheUpgradeTest、HtmlSourceMappingTest、MarkdownMathTest/MarkdownMathPipelineTest；`feature:chat` HtmlPassthroughProbeTest（仅记录型观察）、LatexStreamingToleranceTest 及完整聊天回归。结果和复跑证据见[升级验证](../../design/docs/渲染/Markdown解析器升级验证.md)。
- **同步纪律**：固定发布源码及校验 → 核对上游覆盖/失活补丁 → 按该版本两份 CommonDefs 合并 → 仅适配仍必需能力 → 跑解析反例与消费层回归。历史取舍证据见[升级前核对](../../design/docs/渲染/Markdown上游补丁核对.md)；生成 Kotlin 直接来自发布源码，不将未执行的 JFlex 再生成宣称为通过。

## ② 公式引擎（已落地，2026-09-19）

- **引擎**：[huarangmeng/latex](https://github.com/huarangmeng/latex)（MIT License），**直接依赖不 vendor**：
  Maven Central 坐标 `io.github.huarangmeng:latex-renderer:1.5.5`（单坐标；`latex-parser` / `latex-base`
  经其 `api` 传递暴露，不重复声明。⚠ 伞包 `io.github.huarangmeng:latex` 是 0.0.1 占位，**禁用**）。
  若将来必须打补丁才转 vendor（届时保留其原包名树 + MIT 版权头，规则同 ①）。
- **自研适配层**：`com.mine.mio.core.renderengine.latex.LatexEngine.kt`——
  `LatexFormula`（块级渲染原语）+ `LatexInlineMeasurer` / `rememberLatexInlineMeasurer`（行内测量器，
  同步非 Composable 测量 + 内置 LRU 缓存，失败返回 null 由调用方降级字面量）。
  **`com.hrm.*` 类型只允许出现在适配层文件内**，feature 层零接触（换引擎收敛点）。
- **块级位图缓存**：`LatexFormula` 使用公开导出器离屏栅格化，`core:model` 的 WeightedLruCache 同时限制 128 项/8MiB；同键替换扣除旧位图重量并循环逐出。键包含 LaTeX、字号、颜色、密度、fontScale 和阅读窗口的 LatexEnvironment。环境统一持有公开 exporter 与 measurer，字体就绪替换环境，旧字体结果不能成为新环境命中。相同冷导出在飞合并，全局串行执行。
  命中同步直绘；冷尺寸测量和导出都在后台准备，等待时保留上一份可读位图或小占位。具体高度交接由消费面负责；不把单测通过称作真机视觉验收。适配层只调用公开 API，新增类型仍全部位于 `latex/`。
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
