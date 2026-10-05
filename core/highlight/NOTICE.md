# core:highlight — 代码语法高亮引擎（vendored 源码模块）

本模块是 MineChat 的代码块语法高亮引擎，收录**外来源码 vendor**（移植链见 ①：
`highlight.js` → RikkaHub → MR → 本项目，**包名已全量统一为 `com.mine.minechat.core.highlight`**）
+ **两处 MineChat patch**（带 `[MineChat patch]` 标记）。
模块规则（core/highlight/CLAUDE.md）：**本模块只放引擎；自研的配色与渲染一律在本模块之外**
（`core:designsystem` + `feature:chat`）。

## ① 来源链与许可

**移植链条（四段，2026-09-23 逐文件核实上网对拍）**：

```
highlight.js 11.11.1      BSD-3-Clause, © 2006 Ivan Sagalaev   ← 算法 / 语法 / 词表 / scope 词表的真正来源
  └─ RikkaHub             AGPL-3.0   me.rerere.highlight       ← Kotlin 移植实际在这里完成（模块 + app 侧色板）
       └─ MR              AGPL-3.0   cn.mine.highlight         ← 只改包名（18 文件中 17 个字节一致）
            └─ MineChat   ——         com.mine.minechat.core.highlight
                                      ← 本项目：改包名 + 三层拆分 + passLock 修 bug（③.3）
```

- **素材层 = BSD-3**：[highlightjs/highlight.js](https://github.com/highlightjs/highlight.js) 11.11.1，
  **BSD-3-Clause**，© 2006 Ivan Sagalaev（全文见本目录 `LICENSE`，
  [上游 LICENSE](https://github.com/highlightjs/highlight.js/blob/main/LICENSE)）。
  证据是文件内的自证：`core/HighlightEngine.kt` 写 `ported from `_highlight()` in `highlight.js` 11.11.1`、
  `core/Regexes.kt` 写 `ported from … (`lib/core.js`)`、`core/MultiRegex.kt` 写
  `Mirrors `ResumableMultiRegex` in `highlight.js``，30 个语法文件逐个写着
  `ported from `lib/languages/<name>.js` of `highlight.js` 11.11.1`。
- **Kotlin 移植的作者是 RikkaHub**（不是 MR）：`me.rerere.highlight` 是 RikkaHub 自有命名空间；
  本模块的**全部**引擎件与语法件、以及 app 侧那两套 15 槽色板（`ui/theme/CodeColor.kt` 的
  `AtomOneDarkPalette` / `AtomOneLightPalette`，连中文色值注释都是它的）都出自 RikkaHub。
- **MR 的角色 = 搬运 + 改包名**：2026-09-23 把 RikkaHub master 的 `me.rerere.highlight` 归一包名后与
  `D:\Mine\MR\highlight` 逐文件 diff —— **18 个文件 17 个完全一致**，唯一差异是 `Highlighter.kt`
  少了 1 行 import 与 1 行 `style = LocalTextStyle.current.copy(fontFeatureSettings = "'calt' 0, 'liga' 0, 'clig' 0")`。
  ⚠ 所以「MR 搬了什么」不要写成「MR 移植了什么」——移植不是它做的。
- ⚠ **许可实况（事实登记，不是法律意见）**：素材是 BSD-3，**而我们逐字节复制的这份 Kotlin 表达，
  是经由两段 AGPL-3.0 分发（RikkaHub → MR）到达我们手里的** —— RikkaHub 与 MR 两仓的根 `LICENSE`
  实测均为 **GNU AGPL v3.0**（MR 的 `README.md` 明写「与上游 RikkaHub 保持一致」），且
  **两边的 `highlight` 模块自身都不带 LICENSE / NOTICE**，溯源只散落在各文件 KDoc 里。
  本项目按 **BSD-3 保留素材归属**（本目录 `LICENSE`），并**把完整四段链路 + AGPL 途经记录在此**
  （不粉饰成只有 BSD 一环）。再上游的 AGPL 全文见 RikkaHub 仓库根 `LICENSE`。
- **本文件是这条链第一次被记录成文**：RikkaHub、MR 两侧都没有 NOTICE，后续 rebase 时须对照本文件
  核对链条是否仍然成立。

**为什么不保留原包名（2026-09-23 用户拍板，全量改名）**：本模块最初照 `core/renderengine` 保留
`org.intellij.markdown` 的先例，保留了移植链上紧邻上游（MR）的包名 `cn.mine.highlight`。用户否掉了这个做法，理由：
**命名规则要统一为 `com.mine.minechat.core.<模块名>`，不能开例外 —— 「有了例外就会有第二次例外，
越来越多，就形成了技术债」。** 故本模块（含 vendored 树）已全量改名为
`com.mine.minechat.core.highlight`（含 `…highlight.core` / `…highlight.languages` 两个子包，
子包名保持与上游一致以便对拍）。

**代价（已确认接受）**：包名即 vendor 标记这一「一眼分辨」的便利没有了；且 rebase 不能直接覆盖
代码行 —— **每次同步上游都必须重放一遍包名 / import 改写**（见 ⑥）。换来的是全库无包名例外。
⚠ 本改名只涉及**我们自己编译的源码**。第三方**编译产物**的包名物理上不可改（如 `core:renderengine`
公式侧的 Maven 坐标 `com.hrm.*`），不在此原则覆盖范围内。

## ② vendor 范围

**逐文件对拍结果（相对上游）：15 个 vendor 文件中 14 个与上游原件逻辑一致，仅 1 个带逻辑 patch。**

⚠ **但已无任何文件与上游逐字节一致**：2026-09-23 全量包名改名（见 ①）改写了每个文件的
`package` 行与 `import` 行。故下表「原样」= **除包名/import 改写外与上游一致、无逻辑改动**；
与上游的 diff 现在恒含一组机械的包名改写，对拍时先剥掉这层再看。
✎ 「上游」既指 RikkaHub 也指 MR —— 2026-09-23 已核实这两者在 `highlight` 模块上**只差包名**
（18 文件 17 个字节一致），故对拍用哪一侧都行；**涉及时效性优先用 RikkaHub**（MR 只是它的快照）。

| 文件（`src/main/java/com/mine/minechat/core/highlight/`） | 行数 | 状态 |
|---|---|---|
| `HighlightToken.kt` | 14 | 原样 |
| `core/CommonModes.kt` | 183 | 原样 |
| `core/HighlightEngine.kt` | 458（上游 436） | ⚠ **带 patch**（见 ③.3） |
| `core/Keywords.kt` | 123 | 原样 |
| `core/Mode.kt` | 360 | 原样 |
| `core/ModeCompiler.kt` | 249 | 原样 |
| `core/MultiRegex.kt` | 152 | 原样 |
| `core/Regexes.kt` | 246 | 原样 |
| `core/TokenEmitter.kt` | 63 | 原样 |
| `languages/java/JavaShared.kt` | 53 | 原样（⚠ 见下） |
| `languages/javascript/JavaScript.kt` | 602 | 原样 |
| `languages/json/Json.kt` | 50 | 原样 |
| `languages/kotlin/Kotlin.kt` | 239 | 原样 |
| `languages/python/Python.kt` | 257 | 原样 |
| `languages/xml/Xml.kt` | 216 | 原样 |

vendor 行数合计 **3265 行**（全量移植为 9313 行，见 ③.4 的裁剪范围）。

⚠ **`languages/java/JavaShared.kt` 必须保留，不是可选项**：`Kotlin.kt` 编译期硬依赖其中的
`javaNumeric`。`languages/java/Java.kt`（181 行，java 语法本体）**未收录**，所以 `java/` 目录是
**部分 vendor**，rebase 时不要因为「java 没注册」就把整个目录删掉。

## ③ 改动清单

改动处均有 `[MineChat patch]` 行内标记（全树共 4 处标记，分布在 3 个文件）。
⚠ 另有一项**全树机械改写**（③.5 全量包名统一）**刻意不打行内标记**——它改写了全部 20 个文件的
`package` / `import` 行，逐行打标记只是噪音；它记录在此处 + `build.gradle.kts` 注释 + 模块 `CLAUDE.md`。

### 1. `Highlighter.kt` 拆分 → `CodeHighlighter.kt`（32 行）

上游的 `Highlighter.kt`（84 行，RikkaHub 与 MR 此文件亦只差包名）一半是纯 Kotlin、一半是 Compose：`CodeHighlighter` 类 +
`CodeHighlightText` 可组合函数 + `LocalCodeHighlighter` 组合局部 + `MAX_CODE_LENGTH` 常量。

- **收录**：只取纯 Kotlin 的 `CodeHighlighter` 类
  （`highlight(code, language): List<HighlightToken>`，未知语言 → `listOf(Plain(code))`），
  独立成 `CodeHighlighter.kt`。
- **不收录**：Compose 半边 —— 由 MineChat 自研重写（见 ④）。
- 原文件 `Highlighter.kt` 本身**不再存在**于本模块。

### 2. `languages/Languages.kt` 精简（71 → 29 行）

上游注册 **30 个语法**，本模块保留 **5 个**：`json / javascript / xml / kotlin / python`。
其余 **25 个语法包未收录**（`bash / c / cmake / cpp / csharp / css / dart / diff / dockerfile / glsl /
go / ini / java / latex / lua / markdown / php / powershell / properties / ruby / rust / sql / swift /
typescript / yaml`）。

⚠ **注册表顺序是有意义的负载（load bearing），不是审美问题**：`HighlightEngine.highlightAuto`
用 `maxByOrNull { it.relevance }` 取最高分，**平分时取先出现者**，而 `subLanguageList` 正是按
注册表顺序决定平局归属。`Xml.kt:165` 的 `<script>` 子语言列表是
`["javascript", "handlebars", "xml"]`，`handlebars` 已未注册，于是 **javascript 必须排在 xml 之前**，
`<script>` 里的真实 JavaScript 才会胜出。改这个 list 的顺序前请先读 `Xml.kt` 的
`subLanguageList`。

### 3. `core/HighlightEngine.kt` 加 `passLock`（+22 行）—— **这是真实缺陷修复，不是装饰**

**上游是单线程 JavaScript**，其解析器把运行态保存在**属于「已编译语法」而非「本次遍历」**的对象上：
`Run.scan()` 会改写每个 `Mode` 上那个 matcher 的 `ResumableMultiRegex.lastIndex` /
`.regexIndex`，而 `ResumableMultiRegex.multiRegexes` 是一个**未同步的、懒填充的 `HashMap`**。
同一语言的两次遍历因此会互相踩踏。

**失败形态是最坏的一种：静默**。`HighlightEngine` 的错误处理把遍历中抛出的 `RuntimeException`
吞成「safe mode」降级为纯文本 —— 于是症状不是报错，而是**代码块随机地、间歇地整块失去着色**，
看起来像「这个语言没支持」。

- **上游（RikkaHub / MR）为什么都没踩到**：它的 highlighter 只在 composition 里被调用，单线程。
  ⚠ 2026-09-23 已核实：**RikkaHub 的 `HighlightEngine.kt` 与 MR 字节一致 ⇒ 这个缺陷在两家上游里都还活着**，
  两边都没修 —— 该 patch 是本项目**唯一**的引擎侧真贡献。
- **MineChat 为什么必然踩到**：引擎是进程级单例（`CodeHighlighter` 由 `lazy` 持有），
  同时服务主线程冷路径与流式异步路径。
- **修复**：`private val passLock = Any()`，整个遍历在 `synchronized(passLock)` 内跑完；
  子语言遍历在同一临界区内递归，所以不引入死锁。预期调用形态（每帧每个代码块一次遍历）下
  锁无竞争，开销不可测。

⚠ **本模块新增任何入口都必须走 `HighlightEngine.highlight()`**，不得绕过锁去直接跑 `Run`。

### 4. 明确不收录

| 不收录 | 行数 | 原因 |
|---|---|---|
| `HighlightStyle.kt` | 124 | 含 Atom One 硬编码色板 + token→`SpanStyle` 映射。**逻辑不自研丢弃**，而是由 ④ 的两层重写：映射逻辑移植进消费方，色板改为可随主题切换（上游的 `HighlightTextColorPalette` 是 Compose 类型，本模块不允许依赖 Compose） |
| `HighlighterPreview.kt` | 410 | 纯 Compose 预览样例数据 |
| `proguard-rules.pro` / `consumer-rules.pro` | — | AS 模板空壳。⚠ 已核实本模块**无反射**（无 `Class.forName` / `::class.java` / `getDeclared*`），R8 收缩安全，无需 keep 规则；`app:assembleRelease` 实测通过 |
| `AndroidManifest.xml` | — | AS 模板空壳（纯 JVM 模块不需要） |
| 两个 AS 模板测试 | — | 空壳（真正的基线测试由 MineChat 补，见 ⑤） |

### 5. 全量包名统一：`cn.mine.highlight` → `com.mine.minechat.core.highlight`（2026-09-23）

**性质**：机械改写，非逻辑改动 —— 全部 20 个 .kt（17 main + 3 test）的 `package` 行 + 74 条
`import` 行，以及 1 处 KDoc 交叉引用（`Samples.kt` 的 `[builtinLanguages]` 链接）。
目录同步由 `src/{main,test}/java/cn/mine/highlight/` 迁至
`…/java/com/mine/minechat/core/highlight/`；子包名 `core` / `languages` **保持与上游一致**
（对拍时目录结构可比）。

**动机与代价**：见 ①（用户拍板：包名规则不留例外，例外会自我复制成技术债）。
代价是 rebase 时须重放本改名 —— 见 ⑥ 第 2 步。
⚠ **改名的起点包名取决于对拍对象**：MR 侧是 `cn.mine.highlight`，RikkaHub 侧是 `me.rerere.highlight`；
从 RikkaHub 直接对拍时 sed 的源串是**后者**（⑥ 已按此写）。

**已验证**：`./gradlew :core:highlight:test` 19/19 通过（包名与目录双改后重跑，非 up-to-date）；
`:feature:chat:test` 与 `:app:assembleRelease` 通过；全库源码再无 `cn.mine.*` 引用
（唯一残留是 `build.gradle.kts` 里一句记录原包名的注释，属有意保留的历史信息）。

## ④ 行为基线 / 已知退化（**预期基线，不是 bug**）

以下退化都是「25 个语法只保留了 5 个」的必然结果。**rebase 时不得当作 bug 顺手「修掉」**——
要动必须先重新决策（加装语法，或明确接受退化）。

| 位置 | 子语言列表 | 退化表现 |
|---|---|---|
| `Xml.kt:152` `<style>` | `["css", "xml"]` | css 未注册 → 子集只剩 xml。典型 CSS 文本（无标签）在 xml 语法下 relevance 为 0，`highlightAuto` 因此走 `plainTokens` 退回**纯文本**；若内容含 xml 能识别的结构，则会被**按 XML 着色**（错误但无害） |
| `Xml.kt:165` `<script>` | `["javascript", "handlebars", "xml"]` | handlebars 未注册 → 由 javascript / xml 按 relevance 竞争，真实 JS 内容 javascript 胜出（这正是 ③.2 顺序约束的由来） |
| `JavaScript.kt:224` | `` gql`` / `` graphql`` `` 模板串 | graphql 未注册 → 模板串内容退化为**纯文本** |

**可选加装**（默认不加，要就说）：`languages/css/Css.kt`（126 行）+ `languages/css/CssShared.kt`
（229 行）= **+355 行**，可点亮 HTML 内联 `<style>` 与 JS 里 `` css`` `` 模板串的高亮。

**退化不是错误**：任一层退化都保证「拿到能直接渲染的文本」，最坏情况 = 回到本功能上线前的
纯文本样子。

## ⑤ 测试基线

⚠ **上游（RikkaHub → MR）的 `highlight` 模块零测试基线**（只有两个 AS 模板空壳），所以本模块的基线是 MineChat 自建的：

| 文件 | 用例数 | 内容 |
|---|---|---|
| `Samples.kt` | — | 5 个语法各一段样例句（golden 与 API 用例共用，避免两处漂移） |
| `LanguageGoldenTest.kt` | 6 | 语法分词 golden + 全语法 roundtrip 不变式 |
| `CodeHighlighterTest.kt` | 13 | API 边界（空串 / 未知语言 / 别名 / 大小写与空白）+ 前缀截断鲁棒性 + **并发** |

**方法说明（重要，别误读为全量对拍）**：golden 断言是**对照 highlight.js 语义人工挑选**的
scope 期望（如 `greet` → `title.function`、`{name}` → `subst`、`&amp;` → `symbol`），
配合两条廉价不变式：
1. **roundtrip 不变式**：`tokens.joinToString { it.content } == code`（token 拼回原文），一条就能
   拦住绝大多数分词 bug；
2. **结构锁**：token 总数锁死 —— python 28 / xml 15 / json 18 / kotlin 15 / javascript 18。

**为什么不用「自生成全量 dump」当基线**：那样的 dump 主要是在锁定「这份移植当前恰好怎么做」
（**包括它的 bug**），不构成证据；而对照 highlight.js 语义挑选的期望才是真证据。
代价是覆盖面窄 —— 它锁的是核心路径，不是全量行为。

**回归门**：`./gradlew :core:highlight:test`。动 vendored 树后必须跑；改 `Samples.kt` 等于改基线，
须同步复核预期。并发用例（冷启动首次编译、热态 200 次重复）是 ③.3 那个缺陷的守卫，**不得删**。

## ⑥ rebase 上游流程

上游出新版时（**首选对拍对象 = RikkaHub**，它才是这份移植的作者；MR 只是它的机械快照，见 ①）：

1. 取新版 RikkaHub `highlight/src/main/java/me/rerere/highlight`（⚠ **RikkaHub 是 `me/rerere/highlight`，
   MR 是 `cn/mine/highlight`，本项目是 `com/mine/minechat/core/highlight`**）全树，与本地 15 个 vendor
   文件**逐文件 diff**。正常情况下 diff 只应有两类内容：① 一组机械的包名/import 改写（③.5，
   **每个文件都有**）；② `HighlightEngine.kt` 的 `passLock` patch。剥掉这两类后应当无差异。
   ✎ 若只有 MR 动了（RikkaHub 未动），先按 ① 的对拍结论判断 MR 是不是只改了包名 —— 是则**不必 rebase**。
2. **重做 5 处改动**（照 ③ 的清单，不要直接覆盖）：
   - **③.5 包名/import 改写（先在文件副本上做，再比对）** —— ⚠ **顺序上第一步就要做**，否则
     与本地 diff 全是噪音、看不出上游真正的逻辑变化。做法：对上游新文件
     `sed -i 's/me\.rerere\.highlight/com.mine.minechat.core.highlight/g'`（⚠ 若改用 MR 作对拍源，
     源串换成 `cn\.mine\.highlight`），并按 ③.5 迁移目录 `me/rerere/highlight` → `com/mine/minechat/core/highlight`；
   - `HighlightEngine.kt` 的 `passLock`（整段 KDoc + `synchronized` 包裹）—— ⚠ 最容易被覆盖丢掉，
     丢了就是静默失去着色，且不会报错；
   - `Languages.kt` 重做裁剪，并**核对 ③.2 的顺序约束**（上游若改了 `Xml.kt` 的
     `subLanguageList`，顺序结论要重新推）；
   - `CodeHighlighter.kt` 从新版 `Highlighter.kt` 重新拆出（新版若改了 `CodeHighlighter` 的
     API 形态，消费方 `feature:chat` 的调用点要跟着改）；
   - 新增/删除的语法文件按 ② 的范围重新裁。
   ⚠ **不要因为「包名应该跟上游一致」而把包名改回去** —— 统一包名是 2026-09-23 的明确决定（①）。
   ⚠ 色板若跟着上游变：RikkaHub 侧在 `app/src/main/java/me/rerere/rikkahub/ui/theme/CodeColor.kt`
   （MR 侧 `app/.../cn/mine/minestars/ui/theme/CodeColor.kt`），同步改 `core/designsystem/theme/CodeHighlightColors.kt`。
3. **跑回归门** `./gradlew :core:highlight:test`。golden 用例即基线：若新版语义变化导致断言失败，
   **逐条判断是上游修好了还是改坏了**，不许直接改期望值把测试刷绿。
4. 核对本文件 ② 的行数表与 ④ 的退化表是否仍然成立，同步更新。
5. 消费侧回归：`./gradlew :feature:chat:test` + `:app:assembleRelease`。

## ⑦ 消费方（自研，不在本模块）

| 关注点 | 位置 | 说明 |
|---|---|---|
| 色板（15 槽位 × 明暗两套） | `core/designsystem/theme/CodeHighlightColors.kt` | 色值照搬上游 RikkaHub 的 `app/src/main/java/me/rerere/rikkahub/ui/theme/CodeColor.kt`（`AtomOneDarkPalette` / `AtomOneLightPalette`；MR 侧同文件仅改包名）。⚠ 唯一偏离：`fallback` 取主题 `onSurface` 而非上游字面值 |
| tokens → `AnnotatedString` | `feature/chat/.../richtext/CodeHighlightText.kt` | 移植上游 `HighlightStyle.kt` 的 scope→`SpanStyle` 分层回退表 |
| 组合外 LRU 缓存 | `feature/chat/.../richtext/HighlightCache.kt` | LazyColumn 销毁离屏 composition，只靠 `remember` 滚回已读消息就是冷启动重算 |

**为什么渲染层不放在本模块或 `core:designsystem`**：本模块必须保持零 Compose；映射层依赖
`HighlightToken`，放 `core:designsystem` 会逼出 `designsystem → core:highlight` 的 **core 间依赖**，
放 `feature:chat` 则零依赖（且按「两次法则」，目前只有 chat 一个消费方）。