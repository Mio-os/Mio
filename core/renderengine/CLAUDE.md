# core:renderengine — 模块铁律（进入本目录自动加载）

> 渲染引擎：vendored markdown + 公式适配层。权威溯源/改动清单/rebase 流程 = 本目录 `NOTICE.md`；模块详述 = `design/claude/architecture.md` §8。

1. **包名分界铁律**：`org.intellij.markdown.*` = vendored 外来源码（JetBrains/markdown@70b10b0，可对上游 rebase）；`com.mine.minechat.core.renderengine` = 自研适配层。**自研代码禁止混进原包名树，vendored 代码禁止改原包名。**
2. vendored 树内一切改动必须带 `[MineChat patch]` / `[MineChat vendored]` 行内标记。
3. `html/CommonDefs.kt` 是 KMP expect/actual 手工合并件——rebase 时须按上游两份源文件**重做合并**，不能直接覆盖。
4. **`com.hrm.*`（latex-renderer）类型只准出现在 `latex/` 适配层文件内**；feature 层零接触，禁止直接 import `com.hrm.*`。
5. 公式坐标 = Maven Central `io.github.huarangmeng:latex-renderer:1.5.5` 单坐标；⚠ 伞包 `latex` 是 0.0.1 占位，禁用。
6. 唯一消费方 = `feature:chat`（richtext 管线：parse → HTML → jsoup → Compose）。
7. vendored 源码**不受行数规范约束**（生成态 lexer 上千行属正常）；行数规范只约束 `com.mine.minechat.*` 自研代码。
8. 回归门：`feature:chat` HtmlPassthroughProbeTest（39 例）+ LatexStreamingToleranceTest（5 例）；动 vendored 树后必须跑。
9. rebase 上游流程：新版 commonMain 全树覆盖 → 重做 CommonDefs 合并 → 重放四组功能补丁（CJK 强调 / GFM 表格 / `$` 货币防护 / MathParser 摘挂）→ 跑探针 + richtext 全量回归（详见 `NOTICE.md`）。
