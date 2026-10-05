# core:highlight — 模块铁律（进入本目录自动加载）

> 代码语法高亮引擎：vendored 移植件（移植链 **`highlight.js`(BSD-3) → RikkaHub(AGPL) → MR → 本项目**，
> **包名已统一为 `com.mine.minechat.core.highlight`**，紧邻上游包名 `cn.mine.highlight`）。权威溯源 /
> vendor 范围 / 改动清单 / 行为基线 / rebase 流程 = 本目录 `NOTICE.md`；素材许可全文 = 本目录
> `LICENSE`（BSD-3-Clause）—— ⚠ **链路含两段 AGPL-3.0 分发，事实登记见 NOTICE ①**。
> 模块详述 = `design/claude/architecture.md`。

1. **包名统一铁律（2026-09-23 用户拍板）**：本模块全部源码 —— **含 vendored 树** —— 一律使用
   `com.mine.minechat.core.highlight.*`（子包 `…highlight.core` / `…highlight.languages`）。
   ⚠ **不保留上游原包名 `cn.mine.highlight`**，**不开任何例外**：用户明确「有了例外就会有第二次例外，
   越来越多，就形成了技术债」。故本模块**没有** `core:renderengine` 那种「原包名 = vendored 标记」
   的双轨分界 —— 别再照 renderengine 的写法把哪个文件改回 `cn.mine.*`。
   **自研的配色与渲染一律不在本模块**，见第 5 条。
   代价与 rebase 影响见 `NOTICE.md` ①/③.5/⑥。
2. **纯 Kotlin/JVM 铁律**：本模块**零 Android、零 Compose、零协程、零 Koin 依赖**，唯一外部符号是
   `java.util.regex.Pattern`。加任何 `android.*` / `androidx.*` / `org.koin.*` 依赖或 import 即违规
   —— 这是本模块能被纯 JVM 单测直跑、且不把 Compose 拖进引擎的前提。
   （MR 原版把 Compose 渲染和引擎混在一个模块里，本模块拆开正是为了这条。）
3. vendored 树内一切改动必须带 `[MineChat patch]` 行内标记，并在 `NOTICE.md` ③ 登记。
   ⚠ 该树目前**只有 3 个文件被动过逻辑**（`HighlightEngine.kt` / `Languages.kt` / `CodeHighlighter.kt`），
   其余 14 个无逻辑改动 —— 保持这个比率，逻辑改动越少越好 rebase。
   （比率是**相对上游 RikkaHub** 算的；MR 相对 RikkaHub 只改了包名，别拿 MR 当基准去数改动。）
   （但**已无文件与上游逐字节一致**：2026-09-23 全量包名改写触及每个文件的 `package` / `import` 行，见 ③.5。）
4. **`HighlightEngine.kt` 的 `passLock` 不得删除或绕过**：MR 的解析器把运行态存在**已编译语法**
   持有的对象上（`ResumableMultiRegex.lastIndex` / `.regexIndex` 是同语言所有遍历共享的，
   `multiRegexes` 还是未同步的懒填充 `HashMap`）。跨线程并发会互相踩踏，而错误处理把它吞成
   「safe mode」降级纯文本 —— **失败形态是静默地整块失去着色，不报错**。本模块引擎是进程级单例，
   同时服务主线程与流式异步路径，所以**任何新入口都必须走 `HighlightEngine.highlight()`**。
   守卫 = `CodeHighlighterTest` 的两个并发用例，**不得删**。
5. **渲染与配色的归属（放错位置就是架构违规）**：
   - 色板（15 槽位 × 明暗两套）→ `core:designsystem/theme/CodeHighlightColors.kt`
   - tokens → `AnnotatedString` 映射 → `feature/chat/.../richtext/CodeHighlightText.kt`
   - 组合外 LRU 缓存 → `feature/chat/.../richtext/HighlightCache.kt`

   **为什么不能塞进本模块**：本模块零 Compose（第 2 条）。**为什么不能塞进 `core:designsystem`**：
   映射层依赖 `HighlightToken`，放那儿会逼出 `designsystem → core:highlight` 的 **core 间依赖**；
   放 `feature:chat` 零依赖（按「两次法则」，目前也只有 chat 一个消费方）。
   ⚠ 本模块**不导出任何颜色**，颜色是消费方的事。
6. **加语言 = 加文件 + 注册，且留意顺序**：在 `languages/<name>/` 放语法文件（照写 `Language` DSL），
   在 `languages/Languages.kt` 的 `builtinLanguages()` 里登记。
   ⚠ **注册表顺序是 load bearing**：`highlightAuto` 平分时取先出现者，而 `subLanguageList` 靠注册表
   顺序决定平局归属 —— `javascript` 必须排在 `xml` 之前（`<script>` 的子语言列表里 `handlebars`
   已未注册），详见 `NOTICE.md` ③.2。改顺序前先查 `Xml.kt` 的 `subLanguageList`。
7. **行数规范豁免**：vendored 源码**不受 300 行硬限约束**（`HighlightEngine.kt` 458 行、
   `JavaScript.kt` 602 行属正常）；`ui-rules.md` §3.3 的行数规范**只约束 `com.mine.minechat.*` 包名的
   自研代码**。⚠ 但第 5 条那三个自研文件在模块外，受常规行数约束。
8. **退化是预期基线，不是 bug**：本模块只保留 5 个语法（`json / javascript / xml / kotlin / python`），
   由此产生的 `<style>` / `graphql` 模板串等退化见 `NOTICE.md` ④。**rebase 时不得顺手「修掉」**，
   要动先重新决策。
9. **回归门**：`./gradlew :core:highlight:test`（golden 6 例 + API 边界与并发 13 例）。动 vendored 树后
   必须跑；改 `Samples.kt` 等于改基线，须同步复核预期。golden 失败时**逐条判断上游是修好还是改坏**，
   不许改期望值把测试刷绿。
10. **rebase 流程**：见 `NOTICE.md` ⑥——**① 先对上游新文件重放包名/import 改写 + 目录迁移**
    （不做这步 diff 全是噪音，看不出上游真实变化）→ 逐文件 diff → 重做 4 处逻辑 patch
    （⚠ `passLock` 最易被覆盖丢掉）→ 跑回归门 → 同步 `NOTICE.md` 的行数表与退化表 →
    消费侧 `:feature:chat:test` + `:app:assembleRelease`。
    ⚠ **对拍源首选 RikkaHub**（`me.rerere.highlight`，这份 Kotlin 移植的作者），MR 只是它的快照；
    用 MR 作源时 sed 源串换成 `cn.mine.highlight`。
    ⚠ **不得因「与上游一致」把包名改回 `cn.mine.*`**（第 1 条）。
11. 唯一消费方 = `feature:chat`（richtext 管线的代码块渲染）。⚠ `feature:chat` 之外的模块要复用时
    先过「两次法则」，且**只准经 `CodeHighlighter` 公开 API**（`highlight` / `supports`），不得伸手进
    `core/` 内部类型。