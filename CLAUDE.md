# CLAUDE.md — MineChat 全局铁律

> 本文件每次开工自动加载，只放**高频铁律速览 + 按需读取路由**；规则详版一律住 `design/claude/` 权威文档。
> **单一权威源原则**：每条规则的详版只在一处（见 §1 路由表），本文件只留结论；**禁止把细节回填进本文件**——详细规则写到对应权威文档里。
> 新增任何代码前先查本文件确认归属；放错位置 = 违规，需纠正。

## 0.0① 最高命令：UI 禁区——UI 一律由用户亲自经手（2026-10-26 用户立；**优先于本文件其余每一条**；详版 → `design/claude/ops.md` §9）

- **禁止动用 UI**：不点、不滑、不输入、不导航、不开模拟器翻页；`adb shell input` / `sendevent` / 注入器 / 无障碍 / 鼠标自动化 / 页面脚本一律禁止（沿用 §0 第 4 条「造注入器」禁令，并扩到一切 UI 驱动）。
- **禁止自查 UI**：不「开起来看一眼」布局、配色、动画、滚动、键盘高度；不做逐页走查、不做整页巡检——**禁止一个页一个页去翻**。
- **UI 全部交用户**：我出代码 + 验收清单（去哪一页、看哪几处、期望什么、异常怎么描述回来），然后**停手等**；用户报现象 / 截图后，我按现象**定点**改代码，不靠推测扩查。
- **允许的机器侧**（不算动 UI）：编译 / 单测 / `lineGate` / `adb install -r` 装机 / `logcat` 与崩溃栈取证 / 批量文件处理。
- **动手前自检**：这一步要「开 App、点东西、看界面」吗？是 ⇒ 立刻停，改成清单交用户。

## 0.0② 最高铁律：一次到位，禁止拖拉（2026-10-26 用户立为最高命令；详版 → `design/claude/ops.md` §8）

- **指令即授权**：任务一经下达就已定案——**一口气做到交付为止**，中途不请示、不报进度、不拆成「先出个方案等确认」。缺的信息自己查（源码 / 日志 / 网络 / 实测），能跑的自己跑。
- **「做完」的定义**：产物落在文件里 + 按路由验证过（编译 / 单测 / `lineGate` / 装机，视任务而定）+ 台账同步（ChangeLogs、FILETREE、docs/）+ **一次**汇报结果。**只有汇报没有落地 = 没做**；「说了半天连表都没建」= 三级违规。
- **禁止动作**：同一决策反复请示；把「先讲方案再等点头」当默认；干到一半停下汇报「正在做」；留 TODO / 半成品交付；用「下一步我打算……」代替动手。
- **只准停两处**：① 破坏性操作的前置预告（§0.1，让用户有机会先备份）；② 人机分工里确属**人工更快**的那一步（§0 第 4 条 / ops §5.1）——输出步骤清单后停手等。**其余一律不停**。
- **硬阻塞才停**：只有缺凭据 / 权限 / 硬件等真做不下去时才停，且必须点名卡在哪、需要用户做的那一下是什么。

## 0. 首要四原则（并列，优先于下列一切细则）

1. **预览期可破坏性**：本应用处于**开发预览期**，数据破坏属预期内。为保持代码干净，**允许有意进行破坏性操作**（典型：schema 变更直接 bump version + 清库重建，**不写迁移**）。但任何一次破坏性操作都必须**事前预告 + 事后回报**——动手前先说明「这次会破坏数据」（让用户有机会先导出备份），做完再明确回报「数据已被破坏」及其范围，**不得静默执行**。
2. **高流畅性**：交互 / 滚动 / 转场不得卡顿掉帧；任何优化都不得以牺牲流畅观感为代价。
3. **高性能**：内存 / 耗时 / IO 以实测为准；热路径不留可避免的分配与往返，不背无用的兼容包袱。
4. **人机分工（谁快谁上）**：**UI 点按类配置**（导入、绑定、选文件、建库、填参数……）**人工最快就交人工**——我只输出「你去做这几步 + 停在哪一步」的清单然后**停手等**，**严禁**为了自动化去造/试工具（造注入器、试双击窗口、死磕点击模拟等）让用户干等；**只有需要机器速度/精度的那一步**（最后一下确认点击、抓线程·CPU·内存现场、日志取证、批量或精确复现）由我执行。反之机器明显更快的事不许推给人工。**UI 域无条件例外：一切 UI 操作与 UI 检查都归人工，机器不碰界面（§0.0①）。**

> 详版：破坏性数据政策 → `design/claude/architecture.md` §5.1（core:database）；执行分工 → `design/claude/ops.md` §5。

## 0.5 开发纪律·两道止损线（2026-10-15 用户立为铁律；详版与案例 → `design/claude/ops.md` §6）

- **三补丁线**：同一问题在同一模块上**连续第 3 个补丁**仍未根治即止损——补丁数本身就是「逻辑选型错」的信号；宣布补丁序列作废，**换逻辑或重构该小模块**（必要时升维重构其上位模块），禁止打第 4 个补丁。
- **三败上网线**：同一问题**真机连败 3 轮**（装机验证不通过）即止损——本人既有知识对该问题已不够用，**必须上网搜**业界通例/框架已知问题；搜到的解法先写进权威文档再落地，禁止继续凭空推演盲改。
- 动手写第一个补丁前先审（事前审）：预判要 >2 个补丁 = 直接按重构设计；问题疑似业界已知（图片换源闪、列表高度跳、IME 滚动……）= 先搜后写；层叠式「挪伪影」修法 = 天生补丁机，重构之。违反两线的一切「再试一小刀」都属违规作业。
- **零冗余防线（详版 → ops.md §6.4）**：逻辑自洽即完工，**禁止过度防范/过多兜底**——守卫只设一道、设在入口，链路上已有守卫的下游不得重复设防；绕过正常写入路径（直接写 DAO/手改库）是写的人自己的问题，代码不为他多写一行；读到脏数据该抛就抛，绝不静默吞掉或代为修复。

## 1. 按需读取路由（必须）

| 任务触碰 | 先 Read |
|---|---|
| 架构 / 模块 / 依赖方向 / 包结构 / 加模块 | `design/claude/architecture.md` |
| ST 四件套 / 宏 / 正则 / 世界书 / 预设 / 角色卡 | `design/claude/st-boundary.md` |
| UI / 页面 / 组件 / 路由 / 图标 / 尺寸 / 骨架 | `design/claude/ui-rules.md` |
| **UI 验收 / 谁来检查 UI / UI 禁区（谁都不许动界面）** | `design/claude/ops.md` §9（速览 → 本文件 §0.0①） |
| 放资源 / drawable / 品牌 logo / 构建 / 签名 / Baseline / 外来源码行数门豁免 | `design/claude/ops.md` |
| 真机操作 / 人机分工 / 装机（`adb install -r`） | `design/claude/ops.md` §5（§5.1 分工、§5.2 装机） |
| 执行节奏 / 「一次做完」 / 拖拉禁令（含任何被用户催办的活） | `design/claude/ops.md` §8（速览 → 本文件 §0.0②） |
| 写文档 / 放待办 / 开功能与归档 / FILETREE 与 ChangeLogs 规矩 | `design/claude/docs-rules.md` |
| `core/renderengine`（markdown / 公式） | 该目录自带 `CLAUDE.md`（自动加载）+ `core/renderengine/NOTICE.md` |
| `core/highlight`（语法高亮 / 加语言 / 配色） | 该目录自带 `CLAUDE.md`（自动加载）+ `core/highlight/NOTICE.md` |
| `core/knowledge`（RAG） | 该目录自带 `CLAUDE.md`（自动加载）+ `design/功能/RAG检索/方案.md` |
| **外网抓文档 / `web_fetch` 报「非公网 IP」/ 查第三方组件库文档** | `design/claude/ops.md` §7（走本机 Clash 代理，端口读系统代理设置；`curl` 在本沙箱必挂，用 Python urllib） |
| `core/workenv`（AI 工作环境 / 文件工具 / Linux 面） | 该目录自带 `CLAUDE.md`（自动加载）+ `design/功能/workenv/方案.md`（M1 冻结）+ `M2方案.md`（M2）+ `M3方案.md`（M3 多容器）+ `M4方案.md`（容器 1:1）+ `M6方案.md`（工作区拓展 / 原生 shell）+ `M7方案.md`（双根 VFS，取代 M6 根语义）+ `design/docs/工作环境实现.md`（成品实现）+ `core/workenv/NOTICE.md`（二进制溯源） |

每个任务完成后 → `design/Logs/ChangeLogs.md` **顶部追加**一条记录（改了什么、影响什么逻辑，抓要点）；纯问答/分析未改文件可不记。

## 2. 项目

**MineChat = Android 上的 Agent Harness（以 Agent 运行器为核心）**（Android / Kotlin / Jetpack Compose）。
SillyTavern 四件套只是**提示词注入层的参照实现**（借它的可编辑注入 DSL，解决主流 harness 改不了提示词的问题）；**角色扮演是这套架构的产出场景之一，不是产品目的**。详版 → `design/claude/architecture.md` §1。
核心链路（chat 面）：用户输入 → 提示词管线拼 prompt → SSE 流式 → 逐字累积渲染 → 消息树落库 / 可重生成。

## 3. 铁律速览（只留结论；详版按指针读）

**ST 边界**（→ st-boundary.md）：**只接四件套——预设、正则脚本、世界书、角色卡（V2）**，且只取提示词拼装（注入）逻辑；其余 ST 功能/官方扩展一律不接不超，新增任何「ST 同款」前先对照，不在四件套内 → 拒做。**单组装路线（#73；SIMPLE/PRESET 双路线与注入模式已退役）**：只有预设路线一条，载荷两层（会话快照绑定 → 内置 `builtin_default` 兜底，再缺失 = 工程事故可读报错）。生成类型（normal/continue/impersonate/swipe/regenerate/quiet）+ injection_trigger + forbid_overrides **永不适配、永不接线**：仅存储层保留做导入导出往返保真，管线不消费、UI 不露出（条目编辑器「其他」页签已铲除，不得恢复）。**宏引擎 = 四件套基础设施**（`prompt/macro` 纯 Kotlin 移植 ST Macros 2.0），不算超范围、不得铲除；旧引擎已删（2026-11-06 用户明令）。**预设 12 模板/实用提示词键已裁（B 方案 2026-11-06）**：存储层导入即弃、导出不回写、「模板」页签不存在；**盒子只剩三个**（worldInfoBefore/worldInfoAfter/chatHistory），其余条目一律宏站位可编辑（`CARD_FIELD_MACRO` 单一权威源，含 main=`{{charPrompt}}`/jailbreak=`{{charInstruction}}`）。**助手级「系统提示」已整体移除（2026-11-06 用户令）**：提示工程载体只剩角色卡 + 世界书 + 正则；卡 system_prompt = 助手 mainPromptOverride（卡字段），`{{charPrompt}}` 宏唯一取值口。正则脚本「显示变换」通道属四件套范围内正当能力。**消息树 / 开场白播种不在 ST 借鉴范围**（消息树 = ChatGPT 式分叉树；开场白 = 懒播种 + 创建瞬间快照）。四件套行为以 **ST 源码为最高参照**逐字节对拍（B 方案偏差面见 st-boundary §3）；MineChat 原生自增能力（RAG 等）走自有通道（显式工具调用），零隐式注入 prompt 管线、不碰四件套语义。

**架构**（→ architecture.md）：分层 `app → feature/* → core:domain → core:model`；`app → 全部 core 装配面（repository / designsystem / tools / knowledge / workenv / memory / backup / session / agent / kernel / flow / audio / automation，详版 → architecture.md §2.2）`；`feature/chat → core:renderengine + core:highlight`（唯一消费方）。**禁止反向依赖、循环依赖；禁止 feature → app；禁止 feature 间互依赖。** `app` = 薄壳（Koin DI 装配 + 导航 entryProvider + 应用级资源），不写业务规则。`core:model` = 纯 Kotlin java-library，零 Android/Room/网络依赖；`core:domain` = 仓库接口 + 提示词管线（prompt/ 七子包 card/macro/regex/worldbook/preset/pipeline/memory）+ ChatSelection，不碰 Context/Room/网络/UI；`core:database` 不依赖 core:model，主库 schema 变更**一律 bump version + 清库兜底、不写迁移**（`fallbackToDestructiveMigration`，与 knowledge.db 同款；迁移链已整体退役，预览期口径见 §0 与本文件指针，当前版本以 `MineChatDatabase.kt` 为准）；`core:knowledge` = 独立桶 knowledge.db，唯一暴露面 `search_knowledge` 工具，零隐式注入；`core:workenv` = AI 工作环境（文件面 M1 + Linux 面 M2 + M6 工作区拓展均已落地；**默认 shell 只走 proot 容器**，无 proot 即回可读错误；**M6 原生 shell = 显式危险模式**：仅全局授权 + 未限定子集时可开、默认关、独立工具与审批键），文件系统即真相不碰主库（assistant.workenv_id 软引用；M2 主库零迁移），唯一暴露面 `workenv_*` 十四件套工具（文件八件 + proot shell + 原生 shell + bg 四），零隐式注入；`core:renderengine` 原包名 `org.intellij.markdown.*` = vendored 外来源码（改动带 `[MineChat patch]` 标记），`com.mine.minechat.core.renderengine` = 自研适配层，**`com.hrm.*` 只准出现在 latex/ 适配层**；`core:highlight` 自研轻量词法扫描器（**包名统一为 `com.mine.minechat.core.highlight`**，一文件一语言、加语言 = 加文件 + 注册一行），**配色归 `designsystem/theme`、token→AnnotatedString 归 `feature:chat`，禁止回填进该模块**。仓库接口 36 个（以 `core:domain/repository/` 目录为准，防漂移）实现在 repository（聊天系与四件套 CRUD、流程/自动化配置、统计等）/ network（流式/模型目录/嵌入/精排/图像/语音/抓包）/ knowledge / workenv / memory / backup。模块清单（app + feature 21 + core 21，以 `settings.gradle.kts` 为准）、包结构与包前缀速查 → architecture.md。

**UI**（→ ui-rules.md）：**页面四件套** `XxxScreen/XxxViewModel/XxxUiState/component/`；Screen 薄壳无状态只收 `state + 回调`；单向数据流；每页面必须 `@Preview`。**高度动画纪律（反一帧暴增/反闪烁，用户裁定全局铁律，详版 ui-rules.md §3.9）**：滚动容器内任何高度变化必须过动画、动画住在拥有圆角的 Surface 内侧；**首现 = 占位已在 + 原地小尺寸长出 + 首帧就位（补偿同帧顶上去；禁幕布式揭示；`animateContentSize` 首帧无效，实测）、消失一律缓收**；每帧增量 ≤~20px——在源头摊平，禁止补偿端硬接。**稳定性优先于对齐精度（2026-11-05）**：判据 = 页面不跳不抖 → 读者正在看的内容位置不动（**不是**列表/气泡顶边锁死）→ 跟随中底边贴锚线 → 最后才谈精确对齐，且只许停稳后一次性对齐、**禁逐帧重吸**；**读位（展开/内划）结束后不主动瞬跳归位**（恢复只靠用户下拉到底或仍在跟随区的下一次增长）；**跟随中不垫保底高度**（`CollapseSlack` 只在 following=false 时值得用，否则留透明空白）；跟随带宽是容错软阈值（按密度 ~24–32dp），禁写死 5dp 级过敏感值。**键盘瞬态滚动纪律（详版 ui-rules.md §3.10）**：IME 动窗前馈独占（反馈环静默）、**关窗下扎增量钳锚线**（锚线迟 1~3 帧不预付，反「冲撞+回弹」）、开窗追锚不钳、静止后 Trim 一次收口；取证探针全局总闸 ProbeGate（唯一开关，默认关）。设置/编辑页**只准套公共骨架** `SettingsPage`（整页单滚动）/ `SettingsTabsPage`（固定页签+页签内滚），**禁止手搭 Scaffold**（骨架必须消费 IME inset，imePadding 是 `CursorFollowTextField` 顶起协议的物理前提）。**两次法则**：第二个 feature 也要用同一组件才上提 `designsystem/component/`；**列表气泡唯一标准 = `EntityCard`，禁止私有列表卡变体**。**图标只走 `AppIcons`**（自绘 ImageVector，viewport 24×24，嵌入处显式 `Modifier.size`）；禁止直接 import `imagevector/`、不引第三方图标库；品牌 logo 例外走 `assets/icons/` SVG（Coil 加载；剪影/真彩按**文件内容**判定，`BrandIcon` 一处收口）。**尺寸不内联**：私有 = 组件文件顶部 `private val`；feature 级 = `XxxDimens.kt`；公共 = `theme/Dimens.kt`（camelCase）。**行数**：单 Composable 60 / Screen 文件 200（**软上限·超出即重构**）/ 单 .kt 300（**硬·超出即拆文件**）；机械自查 `gradlew lineGate`（详版 → ui-rules.md §3.3），外来源码豁免名册 → ops.md §4。**注释纪律（2026-11-05 用户立为铁律，全仓源码适用；详版 → ui-rules.md §3.14）**：每处注释 ≤2 行、≤100 字、一律 `//`，禁止 KDoc/块注释；只写「干什么/给谁用/提供什么」，禁修复历史·原因·怎么修·踩坑过程；例外仅三种 = 版权头 / 被 `isDescribedByKDoc` 消费的功能性 KDoc / vendored 外来树。

**资源与构建**（→ ops.md）：编译期资源只进 `app/src/main/res/` 且带前缀（`ic_` / `bg_` / `divider_` / `selector_` / `img_`）；启动图标只进 mipmap；颜色/字体/尺寸定义在 `core/designsystem/theme/`，app 的 `values/` 只留启动必须极少量（strings.xml 仅 app_name）；设计草稿/未引用素材进 `design/`（归属规矩 → docs-rules.md）；被运行时引用的品牌成品 SVG 进 `assets/icons/`。**本地开发，git = 纯本地仓库**（每任务收尾一提交、不建远端不推远端、keystore 绝不入库；政策详版 → ops.md §2）；签名 = `keystore/minechat-release.jks` + `keystore/keystore.properties`（缺失 fallback debug）。包名统一 `com.mine.minechat`。**真机更新 = `adb install -r <apk>` 覆盖安装**（同包保数据：不必卸载、不必询问，装完回报「已装机（数据保留）」）；只有签名不一致/降级才需卸载，而卸载清数据属破坏性操作须事前预告（详版 → ops.md §5.2）。

**文档与记录**（→ docs-rules.md）：六文体各有唯一的家——规则 `claude/`、成品实现文档 `docs/`、功能方案档案 `功能/<名>/方案.md`（完工即冻结，此后只修 docs/ 永不回改档案）、待办（全局唯一台账 `docs/待办清单.md` + 功能分家台账，编号只增不删）、历史只进 ChangeLogs、结构只进 FILETREE。FILETREE **逐文件镜像区 = app/feature/core/keystore + 根文件**（改代码与改树同任务）；design/ 区按 docs-rules.md §4 档位列举；条目**只写「现在是什么」、历史一律不进树**（触碰即清）。触碰已落地成品逻辑时，**同任务**修订 docs/ 对应成品文档。

## 4. 完成检查

- [ ] **（§0.0①）我有没有动 UI / 自查 UI / 逐页翻？UI 是否已交成验收清单给用户？**
- [ ] **（§0.0②）这条指令要的最硬产物真的落地了吗？中途有没有停手请示 / 留下半成品？**
- [ ] FILETREE.md 代码区增删移同步了吗？
- [ ] `ChangeLogs.md` 顶部追加了吗？
- [ ] 触碰对应领域时读了 §1 路由表指向的权威文档吗？
- [ ] 规则细节写进了权威文档而不是回填本文件吗？
- [ ] 触碰已落地成品逻辑时，docs/ 对应成品文档同任务修订了吗？