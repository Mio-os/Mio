# core:highlight — 代码语法高亮引擎（自研模块）

本模块是 MineChat 的代码块语法高亮引擎：**自研轻量词法扫描器**（无状态、线性、一文件一语言）。
2026-10-05 之前本模块是 highlight.js 的 vendored Kotlin 移植（历史登记见 ②）；引擎换代时
**vendored 树整棵删除**，本模块现已不含任何外来源码，目录 `LICENSE`（BSD-3）随之删除。
模块规则（core/highlight/CLAUDE.md）：**本模块只放引擎；配色与渲染一律在本模块之外**
（`core:designsystem` + `feature:chat`）。

## ① 现行架构（速览）

- **公开 API（唯一入口）= `CodeHighlighter`**：`highlight(code, language): List<HighlightToken>` +
  `supports(language)`。空代码 → 空列表；未收录语言 → 单个 `Plain`（等价纯文本渲染）。
- `core/Syntax.kt` = 规则模型 + DSL：一门语言 = 名字 + 别名 + **有序**规则表；规则 = 锚定正则 +
  发射方式（整段单 scope / 按捕获组拆段 / 交子语言递归分词）。
- `core/HighlightEngine.kt` = 无状态线性扫描器：逐位置锚定试规则，命中发 token 并跳过命中段，
  全不命中并入纯文本段。**每次调用自建 Matcher，零共享可变状态**——并发安全靠构造不靠锁。
- `languages/` = 一文件一语言（Python / JavaScript / Kotlin / Json / Xml）+ `Languages.kt` 注册表
  （名字/别名 → 语法；另有内部语法表登记模板串 / f-string 内文这类不出现在注册表的子语法）。
- 规模：**主体 10 个文件 383 行**（规则模型 57 + 引擎 97 + 门面 16 + token 模型 11 + 五语言 168 + 注册表 34）。

## ② 历史登记：vendored 时代与退役（2026-09-23 ~ 2026-10-05）

本模块曾整棵移植 highlight.js 的 Kotlin 移植链，退役时把链路登记如下，**作为历史事实存档**
（现行代码与该链已无逐行关系）：

```
highlight.js 11.11.1      BSD-3-Clause, © 2006 Ivan Sagalaev   ← 算法 / 语法 / scope 词表的真正来源
  └─ RikkaHub             AGPL-3.0   me.rerere.highlight       ← Kotlin 移植实际在这里完成
       └─ MR              AGPL-3.0   cn.mine.highlight         ← 只改包名（18 文件 17 个字节一致）
            └─ MineChat   vendored 15 文件 3265 行（2026-09-23 收录；包名统一 + passLock 修复）
                          → 2026-10-05 整棵删除，替换为自研引擎（本文件 ①）
```

- **退役决策（2026-10-05 用户明令）**：「彻底摆脱 rikka 的依赖」+ 要求「更轻量、简简单单渲染、
  一个接口多个文件、加语言只多写一个文件」。自研 383 行替换 vendored 3265 行，顺带消灭了
  旧引擎的两处结构负担：
  - **`passLock`**（上游把运行态存在已编译语法对象上，跨线程互相踩踏、静默整块失去着色）——
    新引擎无共享可变状态，这类缺陷结构性不存在；
  - **relevance 自动检测**（`highlightAuto`）与 `subLanguageList` 注册顺序负载——消费方从不
    使用自动检测（语言恒来自围栏串），整套机制随移植退役；`<script>` 内容改为结构性子语言规则。
- **许可实况（事实登记）**：vendored 时代，素材层 BSD-3，但逐字节复制的那份 Kotlin 表达经由
  两段 AGPL-3.0 分发（RikkaHub → MR）到达本项目。**退役后本模块不再分发任何该链代码**，
  `LICENSE`（BSD-3 全文）已随树删除。仍沿用的只有事实性约定（非创作性表达）：scope 词表
  （`keyword` / `string` / `title.function`…）与 5 门语言的选择。
- **Atom One 配色定性（2026-10-05 用户拍板）：消费链的色板与映射零 rikka 依赖**。
  `core/designsystem/theme/CodeHighlightColors.kt` 的 15 槽色值与 `feature:chat` 的
  `CodeHighlightText.kt` scope→槽位分配，**创作源头都是 Atom One 官方主题**（开源配色；
  rikka 在历史链上仅是搬运中转，hex 值为事实数据、不受表达保护）。历史取得路径曾经
  RikkaHub→MR 移植件之手，作为事实如实登记；字节级与现行官方 CSS 的对拍待网络可用时补做
  （只影响个别色号注记，如 hljs 移植版与 Atom 原版的个别微差，不影响零依赖定性）。

## ③ 行为基线 / 已知退化（**预期基线，不是 bug**）

只收录 5 门语法（`json / javascript / xml / kotlin / python`）；加语言是受支持的一等操作
（见 CLAUDE.md 第 5 条），但**默认不加**。当前退化登记：

| 位置 | 退化表现 |
|---|---|
| `XmlLanguage.kt` `<style>` | 内文不着色（css 未收录，未设子语言规则；与旧引擎基线一致） |
| `XmlLanguage.kt` `<script>` | **结构性**交 `JAVASCRIPT` 子语言（不做旧引擎的 relevance 竞争）；流式期未闭合时整块按普通标签着色，闭合后内文才按 JS 着色 |
| `JavaScriptLanguage.kt` | 正则字面量 `/…/` 不着色——与除法运算无法在不解析语法树的前提下区分，误判代价高于漏判（**自研引擎的有意取舍**，替代旧引擎的 graphql 模板串退化） |
| 全部语言 | 流式期未闭合的字符串 / 注释 / 标签落回纯文本，闭合后自然着色（线性扫描的自然性质，非特判） |

任一层退化都保证「拿到能直接渲染的文本」，最坏情况 = 纯文本样子。

## ④ 测试基线（MineChat 自建）

| 文件 | 用例数 | 内容 |
|---|---|---|
| `Samples.kt` | — | 5 个语法各一段样例句（golden 与 API 用例共用，避免两处漂移） |
| `LanguageGoldenTest.kt` | 6 | 语法分词 golden + 全语法 roundtrip 不变式 + 结构锁（token 数：python 31 / xml 15 / json 18 / kotlin 19 / javascript 20） |
| `CodeHighlighterTest.kt` | 13 | API 边界（空串 / 未知语言 / 别名 / 大小写与空白）+ 前缀截断鲁棒性 + 并发守卫 |

**方法**：golden 断言是人工核对过的语义期望（2026-10-05 引擎换代时重立的新基线），配合两条
廉价不变式——roundtrip（token 拼回原文）与 token 数结构锁。**改规则顺序 / 增删规则 /
改 `Samples.kt` = 改基线**：先临时打印实际分词人工复核，再更新预期，不许看着失败信息照抄。

**回归门**：`./gradlew :core:highlight:test`（19 例）。动引擎或语言文件后必须跑；消费侧补
`:feature:chat:test`。并发用例（共享实例多线程 + 热态 200 次重复）锁「引擎无共享可变状态」
这一设计性质，**不得删**。

## ⑤ 消费方（自研，不在本模块）

| 关注点 | 位置 | 说明 |
|---|---|---|
| 色板（15 槽位 × 明暗两套） | `core/designsystem/theme/CodeHighlightColors.kt` | 色值取自 **Atom One 官方配色**（零 rikka 依赖，2026-10-05 拍板定性，历史链路见 ②）；⚠ 唯一偏离：`fallback` 取主题 `onSurface` |
| tokens → `AnnotatedString` | `feature/chat/.../richtext/CodeHighlightText.kt` | scope→`SpanStyle` 分层回退表（`title.function` 逐层回退到 `title`；槽位分配与 Atom One 官方 class→色分组一致，溯源见 ②）；**组合入口 = `rememberHighlightedAsync`（2026-10-05 异步化：Default 侧 tokenize，主线程零成本；2026-10-07 B 去抖——流式增长期至多每 250ms 刷一版 + 稳定 50ms 出终版，上限放宽 4096→8192）** |
| 组合外 LRU 缓存 | `feature/chat/.../richtext/HighlightCache.kt` | LazyColumn 销毁离屏 composition，只靠 `remember` 滚回已读消息就是冷启动重算；读写整体加锁（线程安全），组合初值与 Default 侧补色共用 |

**为什么渲染层不放在本模块或 `core:designsystem`**：本模块必须保持零 Compose；映射层依赖
`HighlightToken`，放 `core:designsystem` 会逼出 `designsystem → core:highlight` 的 **core 间依赖**，
放 `feature:chat` 则零依赖（且按「两次法则」，目前只有 chat 一个消费方）。
