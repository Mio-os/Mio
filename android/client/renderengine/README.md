# `:client:renderengine` — Markdown 与 LaTeX 富文本渲染引擎

本模块由两层组成：**`org.intellij.markdown.*` 原包名树（JetBrains Markdown 0.7.18 vendored 源码，可对上游 rebase）** 与 **`com.mine.mio.core.renderengine.*`（自研适配层）**。第三方许可与哈希登记见 [android/THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md)。

## 1. Markdown 引擎（JetBrains/markdown `0.7.18`）

- **上游基线**：Maven Central `org.jetbrains:markdown-jvm:0.7.18` sources JAR（提交 `c9d0b18441b9fe27e1eaddcb138b41f17e4be7de`，Apache 2.0 见 [LICENSE](LICENSE)），仅收录 101 个 common 文件（合并 JVM `CommonDefs`）+ 3 个 flex 模板 + 1 个 Ruby 转换器；所有本地修改标注 `[Mio patch]` / `[Mio vendored]`：
  1. `html/CommonDefs.kt`：单平台合并（去 `expect/actual`，保留 JVM 行为）；
  2. `parser/sequentialparsers/{DelimiterParser,SequentialParserUtil}.kt`：保留 Mio CJK 中文相邻强调边界，英文与代码字面量遵循原规则；
  3. `flavours/gfm/GFMFlavourDescriptor.kt`：摘除默认 `MathParser` 挂载（统一收口至 `:client:contentui` `MarkdownPreprocess`，避免公式双轨）；
  4. `html/HtmlGenerator.kt`、`GeneratingProviders.kt`、`CommonMarkFlavourDescriptor.kt`、`GFMFlavourDescriptor.kt`、`GFMGeneratingProviders.kt`：可选 HTML 原文来源映射钩子（默认输出不变）；
  5. `lexer/_MarkdownLexer.kt`、`flavours/{gfm,space}/lexer/_{GFM,SFM}Lexer.kt`：Kotlin 2.4 `toLowerCase()` → `lowercase()`；
  6. `parser/TopLevelBuilder.kt`：局部抑制 Android Lint `SuspiciousIndentation`。
- **缓存键版本强耦合**：`:client:contentui` 的 **`FinalMarkdownCodec.VERSION`** 进入持久化解析缓存键；凡升级 Markdown 解析器或变更 AST/补丁行为，必须递增 `FinalMarkdownCodec.VERSION`，自动拒绝旧缓存并按原文重生成（不改动聊天数据库）。
- **同步纪律**：固定官方 sources JAR SHA-256 → 逐条核对上游已覆盖补丁 → 合并 `CommonDefs` → 不将未执行的 JFlex 再生成宣称为已通过。

## 2. 公式引擎（`huarangmeng/latex` `1.5.5` 适配层）

- **单点隔离边界**：直接依赖 `io.github.huarangmeng:latex-renderer:1.5.5`（MIT；禁用 `0.0.1` 占位伞包 `io.github.huarangmeng:latex`），所有 `com.hrm.*` 类型**严格限制在 [LatexEngine.kt](src/main/java/com/mine/mio/core/renderengine/latex/LatexEngine.kt) 内**，向外仅暴露 `LatexFormula` 与 `LatexInlineMeasurer` / `rememberLatexInlineMeasurer`（失败返回 `null` 由调用方降级字面量）。
- **进程级位图 LRU 缓存（以源码 `LatexEngine.kt:73` 为准）**：`BlockLatexBitmapCache` 使用 `WeightedLruCache` 限制 **`256` 项 / `8 MiB`**；缓存键包含 LaTeX 原文、字号、颜色、密度、`fontScale` 与 `environmentEpoch`（字体就绪后重建环境并淘汰旧命中）；同键并发导出在飞合并且串行调度，命中同步直绘。
- **ABI 陷阱警示（升级 `huarangmeng/latex` 前必读）**：
  - 仅允许调用公开 API（`rememberLatexExporter` / `LatexExporterState.export` / `ExportConfig` / `ExportResult` / `rememberLatexMeasurer` / `LatexMeasurerState` / `LatexConfig` / `LatexTheme` / `Latex`）；
  - 内部测量绘制内核（**`LatexRenderer`**、**`RenderStyleKt.toContext`**、**`defaultLatexFontFamilies`**、**`LatexRenderResult`**）在 `1.5.5` 的 **Kotlin 元数据为 `internal`**（字节码名称未混淆是 ABI 假象，编译器按元数据判可见性，直调必编译失败），严禁直调或反射依赖。

## 3. 回归验证命令（PowerShell 5.1）

```powershell
# Markdown 升级/缓存/公式管线 + 聊天流式容错回归（每个测试任务必单独附 --rerun）
cd android; .\gradlew.bat :client:contentui:testDebugUnitTest --rerun :feature:chat:testDebugUnitTest --tests "com.mine.mio.feature.chat.*Latex*" --rerun --console=plain
```
