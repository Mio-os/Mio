# client:renderengine — 模块铁律（进入本目录自动加载）

> 渲染引擎：vendored markdown + 公式适配层。权威溯源/改动清单/rebase 流程 = 本目录 `NOTICE.md`；架构边界 = `docs/guides/architecture-rules.md`。

1. **包名分界铁律**：`org.intellij.markdown.*` = vendored 外来源码（JetBrains/markdown，固定基线以 NOTICE.md 为准，可对上游 rebase）；`com.mine.mio.core.renderengine` = 自研适配层。**自研代码禁止混进原包名树，vendored 代码禁止改原包名。**
2. vendored 树内一切改动必须带 `[Mio patch]` / `[Mio vendored]` 行内标记。
3. `html/CommonDefs.kt` 是 KMP expect/actual 手工合并件——rebase 时须按上游两份源文件**重做合并**，不能直接覆盖。
4. **`com.hrm.*`（latex-renderer）类型只准出现在 `latex/` 适配层文件内**；feature 层零接触，禁止直接 import `com.hrm.*`。
5. 公式坐标 = Maven Central `io.github.huarangmeng:latex-renderer:1.5.5` 单坐标；⚠ 伞包 `latex` 是 0.0.1 占位，禁用。
6. 消费方 = `client:contentui`（AST 文档与原生内容组件）及 `feature:chat`（列表级公式测量与宿主回归）；原生 HTML 按完整上下文适配。
7. vendored 源码**不受行数规范约束**（生成态 lexer 上千行属正常）；行数规范只约束 `com.mine.mio.*` 自研代码。
8. 动 vendored 树后必须跑 `client:contentui` 解析/公式/来源/缓存断言与 `feature:chat` 消费回归，入口见 NOTICE.md；HtmlPassthroughProbeTest 是记录型观察，不能代替语义断言。
9. rebase 上游流程：先核对上游覆盖与本地仍生效的改动，再以固定新版源码适配必要能力；已覆盖或失活补丁不重放。平台合并、补丁处置与回归门详见 `NOTICE.md`。
