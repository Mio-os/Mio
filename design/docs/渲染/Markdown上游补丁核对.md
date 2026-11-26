# Markdown 上游补丁核对

> 本文保留升级前核对快照及原始对拍；当前基线与回归结果见[解析器升级验证](Markdown解析器升级验证.md)。

截至 2026-11-26。本报告核对当前本地补丁是否已由上游替代，用于决定同步新基线时保留什么；本轮不修改解析器运行源码，不升级版本。

## 1. 核对基线与证据

| 对象 | 固定身份与范围 |
|---|---|
| 旧上游 | JetBrains/markdown `70b10b0aa3b2b8b98920a57f72588676e1b7159a`，版本 0.7.4 |
| 当前 Mio | 仓库 `7415fbd25`，vendor 目录没有工作区修改；96 个 Kotlin、3 个 flex、1 个 Ruby 文件 |
| 新发布版 | Maven Central `org.jetbrains:markdown-jvm:0.7.18` 的官方二进制与 sources JAR，按 SHA-256 固定 |
| 上游 master | `6cf865cae5b8` 的完整提交身份见清单；提交时间 2026-11-26 08:50:06 UTC，仅核对相关源码，不编译运行 master |

对当前全部 100 个 vendor 文件与旧基线比较，忽略换行符差异后，实际有 **18 个改动文件：15 个 Kotlin + 3 个 flex**。此前 NOTICE 的六组登记未覆盖 Android 集合 API、Kotlin 弃用 API 和 lint 三类改动；当前登记将这些补齐为九组。

来源、文件指纹与范围：[inventory-20261126.json](../../testcases/markdown-upstream-audit/inventory-20261126.json)。对拍结果：[observations-20261126.json](../../testcases/markdown-upstream-audit/observations-20261126.json)。输入和运行方法见[材料入口](../../testcases/markdown-upstream-audit/README.md)。这些材料不含手机备份或用户会话正文。

## 2. 逐组处置表

| 本地改动 | 上游覆盖情况 | 同步时的处置 |
|---|---|---|
| CommonDefs 的 KMP/JVM 合并 | 上游仍为 expect/actual；0.7.4 与 0.7.18 的 common 和 JVM 两份源文件分别完全相同 | 保留单平台构建适配，按两份上游重新核对合并结果；没有新增功能补丁的理由 |
| CJK 强调/加粗边界 | 0.7.18 未包含本地 flanking 放宽；master 相关左右 flanking 条件也未加入等价逻辑。四个具体样本结果不同 | 保留 Mio 的中文显示约定及对应测试，按新 API 适配最小改动；不能因新版不崩溃就删除 |
| GFM 表格打断段落 | 0.7.18 和所核对 master 均通过 `getTableColumns` 判断是否打断段落，已覆盖目标能力 | 删除旧补丁，使用上游实现；同时覆盖引用/列表/转义竖线，避免再搬回旧算法 |
| 旧 MathParser 的货币防护 | 新上游已有不同实现的开闭边界与匹配算法；本地此类目前并未挂入 GFM 解析链 | 退役本地 MathParser 修改，保留上游文件；实际生效的 MarkdownPreprocess 货币/公式规则继续保留并测试，不宣称所有规则已与上游等价 |
| 从 GFM 摘除 MathParser | 发布版和 master 默认仍安装 MathParser；原包会把 `$x$` 转成公式节点 | 保留“公式只有公共预处理一个入口”的策略。优先验证自有 flavour 适配能否承载该策略，再决定最小源码补丁；本轮未实现或验证此适配接线 |
| HTML 文本来源钩子 | 发布版的 `TagRenderer` 无 `printHtml(html, sourceNode)`，master 对应 HtmlGenerator 与发布版相同 | 保留来源能力并重新适配受影响的生成器，继续跑来源区间回归。`includeSrcPositions` 的元素属性不能替代文本/实体/合成字符的精确映射 |
| GeneratedLexer 的 Android removeLast 兼容 | 新版及 master 使用 `removeAt(lastIndex)`，本地使用 `removeAt(size - 1)`，均不调用 API 35 的 removeLast | 删除本地兼容补丁，采用上游实现；本轮是源码/字节码层面的判断，没有执行 API 26 设备验收 |
| 三个生成 Kotlin lexer 的 lowercase 兼容 | 0.7.18 及所核对 master 仍使用 `toLowerCase()`；Kotlin 2.4.10 的最小编译例确实报弃用错误 | 保留 Kotlin 源码的最小语言兼容替换。三个 flex 模板的现有替换另作生成工具链核对，不能连带盲搬，见 §4 |
| TopLevelBuilder 的 SuspiciousIndentation 抑制 | 上游仍保留导致本地加抑制的缩进结构；没有功能修复替代关系 | 作为局部 lint 适配候选；升级后按实际 lint 结果决定是否还需保留，不把它当解析行为补丁 |

因此，九组中有两组可直接由上游实现替代，一组失活补丁可退役；CJK、公式单入口、HTML 来源三项产品能力仍需保住；JVM 合并和 Kotlin 语言兼容仍需核对保留，lint 按新源码实测判断。不能重放旧补丁整包。

## 3. 行为对拍结果

使用同一 Java 记录器，在独立 JVM 中运行当前本地产物和 0.7.18 官方产物；JDK 21、Kotlin stdlib 2.4.10。读取 AST、默认 HTML 和来源钩子接口，不经过 Compose 或设备界面。

| 观察 | 本地 | 0.7.18 原包 | 判定 |
|---|---|---|---|
| 27 个样本的解析完成数 | 24，另 3 项抛异常 | 27，无异常 | 仅表示能解析，不表示产品语义全过 |
| 三个已复现 HTML EOF 崩溃 | 均抛 more than one root，包括 0..21 / 21..21 | 均可解析 | 升级可直接获得这些已知修复，不再叠同功能补丁 |
| 四个中文强调样本 | 生成 strong | 保留原始星号、没有 strong | CJK 产品适配尚不能删除 |
| 普通段落紧贴表格 | 生成表格 | HTML 完全相同 | 上游覆盖旧补丁目标 |
| 引用中的表格 | 本样本多出空单元格 | 正常两列 | 使用新算法，并保留该反例；不据此独断旧实现的全部根因 |
| 三个货币样本 | 保持原文 | 保持原文 | 只证明这些输入表现相同；本地旧 MathParser 并未执行 |
| `$x$` 与 `$$x+y$$`，直接送原始解析器 | 保持美元符原文 | 生成 INLINE_MATH/BLOCK_MATH | 证明公式策略差异；不是 Mio 完整公式管线的结果 |
| 来源钩子双参方法 | 1 个 | 0 个 | 新上游没有替代此私有接口 |

在双方都能解析的 24 个样本中，17 个 HTML 完全相同，7 个不同：4 个 CJK、2 个公式策略、1 个引用表格。另有 3 个从本地异常变为上游可解析。不能把上游 27 次“没有抛异常”写成 27 项符合 Mio 约定。

例如 `这是**（加粗）**文本`：本地输出加粗，新上游仍显示星号。这里是本地语言体验约定与上游默认规则的区别，不把它笼统说成上游渲染错误。原本地注释把 CJK 说成“被 CommonMark 归为标点”并不准确；触发差异的是强调内部标点与相邻中文的边界组合。

三项崩溃分别覆盖 HTML 后空白 EOF、引用中未闭注释，以及 21 字符同签名样本。其上游修复已进入发布版：[PR #182](https://github.com/JetBrains/markdown/pull/182)、[PR #240](https://github.com/JetBrains/markdown/pull/240)，版本归属见[上游变更日志](https://github.com/JetBrains/markdown/blob/master/CHANGELOG.md)。本轮使用合成反例，不声称恢复了手机崩溃时的原始片段。

## 4. 额外发现的构建边界

### Kotlin 与生成模板要分开

本地不仅修改三个 `.kt` lexer，也修改 `markdown.flex`、`gfm.flex`、`sfm.flex` 中的 `toLowerCase()`。这三处模板使用 Java 风格动作代码；master 模板仍为 Java 的 `toLowerCase()`，不能将 Kotlin 弃用规则直接套到模板语法上。

本轮只验证 Kotlin 2.4.10 的 `text.toLowerCase()` 会产生编译错误，没有执行 JFlex/Kotlin 转换或模板再生成。因此 Kotlin 产物替换有明确依据，模板替换没有获得再生成验证；同步时应从选定源码提交取得模板并验证生成流程，不自动继承这三处机械替换。它们目前也缺少现行约定的 Mio patch 标记，本轮只登记，未修改生成物或模板。

### 平台合并与语言兼容是两件事

CommonDefs 的 common/JVM 两份文件在所对比版本中均未变化，当前合并结果不需要新增功能逻辑。生成 lexer 的 Kotlin 兼容属于另一处实际编译限制，不能因平台合并仍然有效就一起删掉。

### HTML 源映射仍只服务 HTML 分支

来源钩子用于原生 HTML 上下文中的文本与来源对应。普通 Markdown 的 AST 直出与原生 Compose 路径保持现行职责，不因同步生成器而恢复整篇 Markdown 转 HTML/Jsoup 的旧路径。

## 5. 同步新基线时的执行边界

1. 固定发布源包与校验值，再对应上游提交；本次发布版与 master 核对记录分别保存，不把两者混成一个版本。
2. 以新源码为起点，采用已覆盖的表格/集合兼容实现，恢复未启用 MathParser 的上游文件；仅保留确认仍需要的产品策略和构建适配。
3. 对 CJK、公式入口、来源映射分别验证；不通过时按能力所有者修正，不把全部旧文件覆盖回来。
4. 将三个崩溃反例、27 个对拍样本及上游相关回归纳入引擎验收；再验证 HTML、公式、缓存、31 工具转正文和 Home 接线。当前对拍不替代这些集成验收。
5. 更新解析缓存身份和 NOTICE，重建可再生产物；聊天数据库不因解析器同步清空。完整 Run 气泡与工具内联交互不由本次补丁核对改变。

生成中持续持久化是另一个已确认缺口，升级解析器不会自动补齐。本轮仅完成补丁核对与可复跑证据，不实施持久化、解析器升级、出包或装机。
