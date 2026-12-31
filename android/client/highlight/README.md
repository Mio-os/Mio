# `:client:highlight` — 自研轻量代码语法高亮引擎

本模块是 Mio 纯 Kotlin 无 Compose 依赖的代码语法高亮引擎（无状态、线性扫描、一文件一语言）。2026-10-05 已全量移除早年 highlight.js vendored 树并重写为自研实现，**不含任何外来源码，因此目录不附外部 `LICENSE`**（溯源总表见 [android/THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md)）。

## 1. 架构与模块边界

- **唯一公开入口**：`CodeHighlighter`（`highlight(code, language): List<HighlightToken>` + `supports(language)`）；空代码返回空列表，未收录语言返回单个 `Plain`。
- **零共享可变状态并发安全**：`HighlightEngine` 每次调用自建 `Matcher`，无跨线程可变状态（根除早年 `passLock` 踩踏缺陷）。
- **语言覆盖（15 门）**：`json`、`javascript`、`typescript`、`xml(html)`、`css`、`kotlin`、`java`、`python`、`cpp(c)`、`go`、`rust`、`sql`、`yaml`、`markdown`、`bash`（一文件一语言 + `Languages.kt` 注册表，含模板串/f-string/Bash 双引号内部子语法）。
- **严格依赖隔离**：本模块严禁引入 Compose 或色板；配色与渲染留在消费侧——色板（15 槽 Atom One 明暗配色，`fallback` 取 `onSurface`）在 `:client:designsystem` 的 `CodeHighlightColors.kt`，异步组合渲染（`rememberHighlightedAsync`：`Dispatchers.Default` 异步分词、流式 `250ms` 节流 + 稳定 `50ms` 出终版、上限 `8192`）与离屏 LRU 缓存（`HighlightCache.kt`）位于 `:feature:chat`。

## 2. 预期行为基线（非 Bug，有意取舍）

- `XmlLanguage.kt` 中 `<script>` / `<style>` 分别交 `JAVASCRIPT` / `CSS` 子语言；流式未闭合时按普通标签着色，闭合后自然切子语言。
- `JavaScriptLanguage.kt` / `TypeScriptLanguage.kt` **故意不对正则字面量 `/.../` 着色**（无完整 AST 时与除法区分误判代价高于漏判）。
- 全部语言流式未闭合的字符串/注释/标签/围栏自动回退纯文本，闭合后自然着色。

## 3. Golden 基线纪律、并发守卫与回归命令

- **Golden 人工复核铁律**：`LanguageGoldenTest` / `ExtendedLanguageGoldenTest` / `CodeHighlighterTest` 与 `Samples.kt` 构成语义期望 + roundtrip 拼回原文 + token 数结构锁。**修改规则顺序、增删规则或改动 `Samples.kt` 时，必须先临时打印实际分词并人工逐条核对语义正确后再更新 golden，严禁看着失败 diff 机械照抄！**
- **并发守卫用例不得删**：`CodeHighlighterTest` 中的共享实例多线程并发 + 热态 200 次重复用例锁定“引擎零共享可变状态”这一核心不变量，**严禁删除或弱化**。
- **回归命令（PowerShell 5.1）**：
  ```powershell
  cd android; .\gradlew.bat :client:highlight:test --rerun --console=plain
  ```
  改动高亮引擎或语言文件后须补跑消费侧 `:feature:chat:testDebugUnitTest --rerun` 与 `:client:editor:testDebugUnitTest --rerun`。
