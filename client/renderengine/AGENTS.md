# client:renderengine — Markdown 与公式渲染引擎规约

本模块包含 vendored Markdown 解析器与公式适配层。上游基线、补丁清单与升级步骤见同目录 [NOTICE.md](NOTICE.md)，模块边界见 [architecture-rules.md](../../docs/guides/architecture-rules.md)。

1. **包名分界**：`org.intellij.markdown.*` 为 JetBrains Markdown 外来源码，保留原包名以便对比上游；`com.mine.mio.core.renderengine` 为自研适配层。自研代码不放进上游包名目录，外来源码内若有必要修改需标注 `[Mio patch]`。
2. **手工合并文件**：`html/CommonDefs.kt` 由上游 KMP `expect`/`actual` 两份文件合并而成，升级上游时需重新对照合并，不可直接覆盖。
3. **公式库隔离**：`com.hrm.*`（Maven Central `io.github.huarangmeng:latex-renderer:1.5.5`，勿用 `0.0.1` 占位伞包 `latex`）类型仅允许出现在本模块 `latex/` 适配层，严禁泄露到 `feature/*`。
4. **行数豁免范围**：`org.intellij.markdown.*` 生成态源码豁免行数门禁；`com.mine.mio.*` 自研代码仍遵守常规 600 行上限。
5. **回归验证**：修改本模块后运行 `./gradlew :client:contentui:testDebugUnitTest :feature:chat:testDebugUnitTest`（注意 `HtmlPassthroughProbeTest` 仅做观察记录，不能替代语义断言）。
