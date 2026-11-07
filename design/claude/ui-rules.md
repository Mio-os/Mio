# MineChat UI 开发规范（权威详版）

> 本文件 = UI 组件放置 / 文件命名 / UI 层开发规范的**唯一权威详版**（原根 CLAUDE.md §5 + §6 + §7 拆出，2026-09-22）。
> 根 `CLAUDE.md` 只留铁律摘要；新增或修改 UI / 页面 / 组件 / 路由 / 图标 / 尺寸前先读本文件。
> **⚠ 2026-10-26 用户立最高命令：UI 验收一律归用户**——我**不驱动界面、不自行检查界面、不逐页翻页**；本文件里一切「真机 / 帧级 / 目视验收」的依据只作**规则由来**引用。验收口径详情 → `design/claude/ops.md` §9（速览 → CLAUDE.md §0.0①）。

---

## 1. UI 组件放置规则（两次法则）

> **当第二个 feature 也要用同一个组件时，才把它"上提"到 `core/designsystem/component/`。**

| 情况 | 位置 |
|---|---|
| 只有一个 feature 用 | `feature/<xxx>/` 内部 |
| ≥2 个 feature 都要用 | `core/designsystem/component/`（上提） |
| 全页面共用的主题/字体/尺寸 | `core/designsystem/theme/` |
| 通用图标 | `core/designsystem/icon/` |

不要一开始就堆"以为会复用、其实没人用"的公共组件。

**列表气泡唯一标准 = `EntityCard`**（`core/designsystem/component/`，subtitle / badge / trailing 槽位）；**禁止私有列表卡变体**——第二个 feature 的列表卡必须复用它，而不是新造一个。

**滑条纪律（2026-10-26 事故立规，M3 1.5 陷阱）**：凡用 `Slider(state = rememberSliderState(...), onValueChange = ...)` 的 **state 重载**，M3 **不会自己写 `state.value`**（源码 `dispatchRawDeltaInternal`：`onValueChange != null` ⇒ 认为调用方会写）。所以**组件层必须 `state.value = raw` 再回调外部**——只回调不写回 = 拖动手势被吃掉、环原地不动（表现为「无法左右滑动」）。公共件 [HollowThumbSlider](core/designsystem/src/main/java/com/mine/minechat/core/designsystem/component/HollowThumbSlider.kt) 与 `ThinkingLevelSlider` 已各自写回；新增滑条一律走这两个公共件，禁止在 feature 内直接 `Slider(state=…)`。

**输入框选件分家（2026-10-26 事故立规）**：**表格化「一行并排多个框」= `CompactTextField`**（36dp 紧凑框、无浮动 label，整行 ≈52dp）；**一栏一个大框的表单/编辑器 = `EditorTextField`**（M3 `OutlinedTextField`，最小 56dp + 常驻浮动 label）。两者都住 `component/`，**不得在 feature 内手搓紧凑框副本**（同款曾散在助手 `LevelField.kt`，已删并入公共件）。教训：聊天「思考」详情页档位行误用 `EditorTextField` ⇒ 每行 72dp，同一功能在设置页是 52dp，用户一眼看出「差那么大、那么高」——**同一视觉语义跨页面必须同一件、同一尺寸**。

**多行输入框的宿主禁令（2026-10-27 事故立规）**：`CursorFollowTextField` / `EditorTextField(minLines>1)` 这类**带框内滚动的可编辑框，禁止放进 `CardGroup.item(supportingContent = …)`**。那一格是 M3 `ListItem` 的 supporting 槽，不是自由容器：整行 `semantics(mergeDescendants = true)` 把可编辑框并进列表行语义、文本样式被 `ProvideTextStyleFromToken` 改写、高度走「intrinsic 预判 + 两/三行档 + `paddedLooseConstraints`」的非自由测量路径。症状极具误导性——**页面能滚、框内文字拖不动**，而同一个组件换个页面（角色卡 `CardField`）完全正常，容易误判成组件坏了。正确形态 = 自由容器 `Card { Column { 标题; 框 } }`，公共实现见 `feature:tools/component/ToolDescriptionCard`。同页其余纯文本 `supportingContent` 照用无妨，禁的只是**可编辑框**。

---

## 1.5 弹窗详情页高度纪律（**已随 SheetDetailPage 退役整体封存**，2026-11-05 配置盒改版）

> 「弹窗内详情页」形态（ModalBottomSheet 内左右换页 + 动态量高）已整体退役：配置入口 = 底部行配置盒（锚定菜单）+ 整页路由（SessionConfigRoute 四目标）+ 会话记忆整页（SessionMemoryRoute）。`SheetDetailPage` 壳已删除，`SheetDetailSection` 仍存（netcapture / 压缩页分区消费）。本节以下条款只作**历史规则由来**保留引用，不再约束新代码；整页固定视口不受弹窗量高物理限制。

1. **按内容自适应，无下限、只封顶，计量单位 = 整个弹窗可见高**（2026-10-27 用户令定稿）：
   **整高 = 拖把手柄 + 标题栏 + 内容滚动区 + 底部导航栏占位**，只封顶 [整高可用 × 80%]——**40% 下限已撤**
   （下限 322dp 高于单行内容 48~80dp，0–2 条全被抹平看不出动态；用户拍板「删 40%，保动态撑高」。
   空态/短内容页因此明显变矮是拍板代价，**不是 bug，不得据此回加下限或按空/非空分档**）。
   内容滚动区严格在**标题栏下缘 ⇆ 底部导航栏上缘**之间——悬浮栏的占位带底下看不到内容，**不是内容滚动区**，
   只作真实占位进整高账；把手在页外由弹窗壳持有，占位实测 48dp（SheetHandleFootprint），页高 = 整高 − 把手。
   每加一行内容长一行高（空态 = 纯结构件高，页小属正常），长内容到 80% 后列内滚动。
   **不得写死单一比例**（fillMaxHeight(0.9f) 与 height(0.8 × 可用高) 都是错）——用户要的是「矮页矮、高页高」。
   **80 是夹面不是档位**：只准出现在 `coerceAtMost` 的参数位上；高度路径上禁止任何按空/非空分档的 `if`
   （`floor = if (contentPx == 0) …` = 档位化回归——2026-10-27 事故）。
2. **量内容、不量视口，被测节点禁 fill/weight**：onSizeChanged 必须挂在**滚动容器内部的包裹列**上（被无界高测量 ⇒ 拿到内容自然高）；
   挂在滚动容器/视口上 = 自指循环（视口←页高←实测←视口），页高会在 40/80 间反复跳。
   被测列**及其内部**禁止 `fillMaxSize` / `weight(fill = true)` 等一切「吃分配高」的写法——撑满量到的是分配高，
   分配高参与算高 = 页高顶死在两档（空态 80% / 其余无中间值——2026-10-27 事故：AnimatedContent(fillMaxSize) +
   空态 Box(weight(1f, fill=true)) 把记忆页顶死 80%）。空态/短内容的**双轴居中一律交壳的占位 Box**（contentAlignment），
   内容本体只按自然高摆。
   居中用的 heightIn(min = …) 要挂**外层 Box**，不能与量高同一节点，否则下限会被算进「内容高」（只增不减）。
   **页高不反哺量高**（2026-10-27 撤下限后立规）：撤下限后页高可小于结构件自然高，页 Box 内层量高列必须
   `wrapContentHeight(unbounded)` 无界量高——页高动画值一旦成为标头/内容的测量上限，「页高←实测←页高」自指环会把
   最弱节点压坍（实测：标头量成 0 骑到内容上 / 空态内容压成 0 提示消失）；页高只管放置与裁切（页 Box clipToBounds），
   滚动视口用显式高度跟页高（只定视口、不参与量高）。
3. **手势 / 键盘期间冻结视口**：外层 ScrollState.isScrollInProgress 或 IME 在场时不更新页高，收手后再动画收口。
   多行输入框的框内滚动依赖手势期间恒定的视口；视口跟着动画变 = 内层到边界与外层 maxValue 互推
   （症状：框内拖不动 / 页面抢手指）。对照：SettingsPage 页高恒定，所以角色卡页同组件一直正常。
4. **自滚容器禁入内容区**（2026-10-27 定稿；SheetDetailPage 自滚路径已整体拔除）：内容一律走**壳滚**。
   自滚容器（尤其 LazyColumn）在动态量高架构里无解——**有界必填满**（量到的是测量上限而非自然高：
   实测 4 条文件也被顶到 80% 封顶 + 底部死白），**无界直接崩**。记忆页为此退役拖拽排序改静态卡列
   （`onMove = null`，2026-10-27 用户拍板「本来就应该这么做」）；固定视口宿主（整页 SettingsPage）不受此限。
   静态卡列**不自滚、不自避让**（同轴双滚 + 双重避让都会顶进量高账）。
5. **页脚叠底**：align(BottomCenter)，不参与高度计算；内容列留 segmentTabClearance 避让。

## 2. 文件命名规则

| 类型 | 命名 | 例子 |
|------|------|------|
| 页面 | `XxxScreen.kt` | `ChatScreen.kt` |
| ViewModel | `XxxViewModel.kt` | `ChatViewModel.kt` |
| UI 状态 | `XxxUiState.kt` | `ChatUiState.kt` |
| 组件 | 描述性命名，不加 Component 后缀 | `MessageBubble.kt` |
| 领域模型 | `Xxx.kt` / `XxxModel.kt` | `ChatMessagePart.kt` |
| 仓库接口 | `XxxRepository.kt`（接口在 core/domain，实现在 core/repository） | `SessionRepository.kt` |
| Room 实体 | `XxxEntity.kt` | `ChatSessionEntity.kt` |
| DAO | `XxxDao.kt` | `ChatMessageDao.kt` |

---

## 3. UI 层开发规范

### 3.1 页面四件套（每个 feature 固定）

| 文件 | 职责 |
|---|---|
| `XxxScreen.kt` | 页面入口 + 路由绑定 |
| `XxxViewModel.kt` | 持有状态、处理事件 |
| `XxxUiState.kt` | 页面状态的不可变 data class |
| `component/` | 本页私有子组件（页面变长时才拆出） |

### 3.2 单向数据流（强制）

- 数据只走一条路：`ViewModel 状态 → Screen 渲染`；用户操作 → 回调 → ViewModel。
- **Screen 无状态**：只接收 `state + 回调`，绝不自己改状态、不碰业务逻辑。
- 状态只由 ViewModel 改：`_uiState.update { ... }`。
- 事件方法命名 `on + 动词 + 名词`（如 `onSessionClick`），回调参数 `(参数) -> Unit`。
- UI 阶段 ViewModel 先塞 `mock()` 假数据纯渲染，业务逻辑后续再接。

### 3.3 行数规范（软上限，超出即重构）

| 对象 | 上限 | 动作 |
|---|---|---|
| 单个 Composable 函数 | 60 行 | 拆私有 Composable |
| `XxxScreen.kt` 文件 | 200 行 | 长段 UI 拆进 `component/` |
| 单个 .kt 文件（硬） | 300 行 | 必须拆文件 |

> **例外**：vendored / 外来移植源码不受本表约束——名册（renderengine 上游树 / designsystem MCU 色彩树）与条款详版**唯一权威源在 `design/claude/ops.md` §4**。⚠ 外来移植文件包名也可能是 `com.mine.minechat.*`（MCU 即如此），**别按包名认自研**，认 ops.md §4 名册。（`core:highlight` 曾在名册内，2026-10-05 vendored 树退役后回归本表约束。）

### 3.4 页面骨架（每个页面照此写）

- Screen 是薄壳：只做注入（`koinViewModel()`）+ 收集（`collectAsStateWithLifecycle()`）+ 转交。
- 真正 UI 在 `XxxScreenContent` 里，无状态纯函数。
- **每个页面/组件必须写 `@Preview`**。

### 3.5 路由规范（Navigation 3 · NavKey，每 feature 自持路由）

- 用 Navigation 3 类型安全路由：每个页面 = 一个 `@Serializable` 的 `data object/class`（实现 `NavKey`）。
- **路由对象本身就是页面的唯一标识**，不手写 UUID、不散落字符串。
- 路由**不再集中**：每个 feature 在自己的 `navigation/<Name>Route.kt` 里定义（如 `feature/chat/.../navigation/ChatRoute.kt` 的 `ChatRoute`）；app 壳只在 `navigation/AppNavHost.kt` 里 `entryProvider { entry<XxxRoute> { ... } }` 组装。
- 启动页 = `ChatRoute`，由 `rememberNavBackStack(ChatRoute)` 决定；跳转 = `backStack.add(...)`，返回 = `backStack.removeLastOrNull()`。
- 带参数页面：`@Serializable data class Xxx(val id: String? = null) : NavKey`。

### 3.6 图标系统规范（自绘 ImageVector，不依赖第三方图标库）

**目录结构**：图标「原料」和「入口」分开，全项目只从入口引用。

```
core/designsystem/src/main/java/com/mine/minechat/core/designsystem/icon/
├── imagevector/            # 原料库：一个文件 = 一个图标（internal，绕不开入口）
│   ├── Ic_Chat_Copy.kt
│   ├── Ic_Chat_Retry.kt
│   └── ...
└── AppIcons.kt             # 统一入口：object AppIcons 聚合全部图标
```

**单个图标文件**（`Ic_Chat_Copy.kt`）：

```kotlin
internal val Ic_Chat_Copy: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Chat_Copy",
        defaultWidth = Dimens.iconMedium, defaultHeight = Dimens.iconMedium,   // 兜底默认尺寸（统一走 Dimens.iconMedium）
        viewportWidth = 24f, viewportHeight = 24f,       // 画布坐标系（坐标 0..24）
    ).apply {
        path(fill = SolidColor(Color.Black)) { moveTo(...); lineTo(...) }
    }.build()
}
```

**统一入口**（`AppIcons.kt`）：每加一个图标在此加一行 `val 页面_作用 get() = Ic_页面_作用`。

```kotlin
object AppIcons {
    val Chat_Copy: ImageVector get() = Ic_Chat_Copy
    val Chat_Retry: ImageVector get() = Ic_Chat_Retry
}
```

**命名与可见性约定**（`Ic_页面_作用`：下划线分隔，页面/作用用英文，页面不明确时先问）：

| 东西 | 命名 | 例子 | 可见性 |
|---|---|---|---|
| 文件 | `Ic_页面_作用.kt` | `Ic_Chat_Copy.kt` | — |
| 单个图标 | `Ic_页面_作用` | `Ic_Chat_Copy` | `internal`（模块私有） |
| 入口 | `AppIcons.页面_作用` | `AppIcons.Chat_Copy` | `public` |

**尺寸三参数**（谁决定显示多大）：

| 参数 | 在哪 | 作用 |
|---|---|---|
| `viewportWidth/Height` | 图标文件 | 画布坐标系（决定长宽比 + 缩放基准），不直接定显示大小 |
| `defaultWidth/Height` | 图标文件 | 兜底默认 dp（= `Dimens.iconMedium`，只在嵌入处没写 size 时生效） |
| `Modifier.size(...)` | **嵌入处** | **真正决定最终大小**，覆盖上面所有 |

**铁律**：

1. 全项目**只** `import com.mine.minechat.core.designsystem.icon.AppIcons`，禁止直接 import `imagevector` 下的 `Ic_页面_作用`（`internal` 已是编译器强制）。
2. viewport 统一 **24×24**、default 统一 **`Dimens.iconMedium`（24dp）**，保持 1:1，避免 16/24 混用。
3. 实际大小一律在嵌入处显式 `Modifier.size(...)` 写，不依赖 defaultWidth 兜底。
4. 图标里填 `Color.Black` 即可，`Icon()` 会用 `tint` 覆盖成主题色（跟随明暗）。
5. 加新图标 = 建一个 `Ic_页面_作用.kt` + 在 `AppIcons` 加一行；图标**只走自绘**，不引入第三方图标库（`huge-icons` / `material-icons-extended` 已移除）。品牌 logo 例外，走 SVG 资产（见 `design/claude/ops.md` §1.4）。
6. **移植外来 SVG 必须按「内容包围盒」归一化，不认 `viewBox`**：`viewBox="0 0 24 24"` 只声明**画框**，不保证路径铺满 0..24。落地前先量路径包围盒，再用 `group(scaleX = scaleY = 18/最长边, pivotX/pivotY = 包围盒中心, translationX/Y = 12 − 中心)` 把**包围盒中心归到 (12,12)、最长边缩到 18**（等比缩放保字形不走形）；**禁止直接搬源坐标**。⚠ 2026-10-23 子代理图标事故：`agent.svg` 画框写 24 但内容仅 (0.227,1.000)-(15.774,15.000)，中心 (8,8)、15.55×14.00 ⇒ 嵌入 18dp 后实体只剩 ~11.7dp 且偏上偏左 3dp，用户一眼看出「跟其他图标不一致」。同基准验收：**任何图标的内容包围盒中心必须是 (12,12)、最长边 ≈18**。Material Symbols 960 栅格用 `group(translationY = 960f)` 只是本条退化特例（内容本就满 960、无需缩放）。

### 3.7 尺寸规范（私有集中 / 公共进 theme）

> 尺寸（dp/sp）**不允许内联散落在构建组件的代码中间**，必须集中、带名、可一处修改。

| 尺寸被谁用 | 放哪 |
|---|---|
| 只被 1 个文件用（私有组件） | 该组件**文件顶部** `private val` 集中声明（加注释分组），构建代码里不写死具体值 |
| 同 feature 内多个文件共用 | `feature/xxx/` 下建 `XxxDimens.kt`（`internal object XxxDimens`），feature 级共享 |
| 跨 feature 共用 / 组件上提公共 | 上提 `core/designsystem/theme/Dimens.kt`（**公共组件的尺寸一律进 theme**） |

- 是否抽「独立尺寸文件」看**共享性**而非**数量**：三五个私有尺寸留在组件文件顶部即可，不为数量拆碎文件。
- 组件从私有上提为公共时，其尺寸随之上提 `Dimens`，不做返工。
- `Dimens` 内常量一律 **camelCase** 命名，结构「用途 + 尺寸档位」（如 `iconMedium` / `circleButtonIconMedium` / `cardGroupCorner`）；下划线风格 `Ic_页面_作用` 仅用于图标原料与 `AppIcons`。

### 3.8 列表空态规范（EmptyStateHint 唯一公共组件，2026-10-02）

> 空态提示唯一组件 = `EmptyStateHint`（`core/designsystem/component/`）：bodyMedium 灰字（onSurfaceVariant）、水平居中、多行文本 textAlign 居中。**禁止私有空态 Text 变体**（历史私有件 CenteredHint / CenteredEmptyHint / RegexEmptyHint 已全部铲除）。

按落位语境分两档：

| 语境 | 标准 | 写法 |
|---|---|---|
| **整页列表空态**（整页只有这个列表：预设/世界书/正则组/正则脚本/MCP/助手/知识库列表） | **双轴居中** | 骨架传 `contentScrollable = items.isNotEmpty()`，空分支 `EmptyStateHint(text, Modifier.fillMaxSize())`；内容本身是 LazyColumn 的页恒传 `contentScrollable = false` + `LazyColumn(Modifier.fillMaxSize())`（同向嵌套滚动必崩） |
| **页内区块 in-flow 空态**（上方恒有其他内容：名称字段/组头/预设网格——条目页签、设置主题/字体区块、动态颜色提示） | 随文档流排布，**不垂直居中** | `EmptyStateHint(text, Modifier.padding(...))`，外边距文件顶部 `private val` 具名 |

- 双轴居中的物理原理：`verticalScroll` 下内容高度约束无穷大，`fillMaxSize()` 撑不满屏 → 空态必须**退出滚动模式**（`contentScrollable` 参数为此而生；非空列表照旧可滚）。
- 页签空态（`SettingsTabsPage` 承载，如知识库文件页签）：宿主给页签 `Modifier.weight(1f)` 高度有界，`EmptyStateHint` 直接双轴居中，无需 contentScrollable。
- 空态文案进各 feature 自己的 strings.xml，措辞带下一步动作（如「暂无助手，点击右上角 + 新建或导入」）；**列表为空时页面不许白屏**（MCP 页历史缺陷：空列表什么都不渲染）。

### 3.9 高度动画纪律（反「一帧暴增」/ 反「裁剪闪烁」，2026-10-14 用户裁定全局铁律）

> **UI 交互观感 = 用户使用体验的第一评价**（用户原话：暴增型跳变「能让人难受死」，本项目一半以上观感问题属此类）。滚动容器内的任何高度变化**不许一帧砸入大增量**——本条是全局铁律，不是单个 bug 的修复笔记。
> **⚠ 2026-11-05 边界补充**：本节约束**“怎么变”**（别一帧砸入），不约束**“必须对齐到哪”**。对齐目标已于同日降级——见本节末「第 6 条补充：稳定性优先于对齐精度」。同时**撤销**本节内一切「顶边锁死」式的绝对化表述：顶边只是“读者内容位置”的一个特例。
> 实证基础：2026-10-13/14 帧级取证（GeoProbe，正文窗五窗口 + 思考窗三窗口）：思考卡成型 **354px 单帧**、正文块 **+156px 单帧**、思考预览区 **+84px 单帧**；跟随系统对 ≤7px/帧 完美（零越线）、对单帧 ≥80px 必露馅。同日回退实测：动画挂圆角外侧 ⇒ 直角↔圆角逐帧互切（闪烁类）。同日（晚）二次裁定：转圈瞬消 + 消息瞬插 = 测端 clamp 单帧下沉 + 插入 settle 单帧上拽的「下-上」回弹（geo8 帧证 + 用户目视）；**幕布式入场揭示**（`AnimatedVisibility(expandVertically)` 包整块）被用户逐帧目视否决——「内容是被写出来的，不是被掀开的」。⚠ 帧证判读注意：LazyList `layoutInfo` 的 item 尺寸是**结构性快照**（不随帧内动画增长更新；geo8 实证 item 冻结 438 而卡片本体 GeoNode 0→214），元素级 GeoNode 才是活值。同日（夜）geo9 三判：回弹已死（占位 0→354 原地长出、item 总数恒定、首偏移不掀），但**首帧位置错**——内容先落底部、下一帧才被 Pin 顶上去（反应式 Pin 重组后再派发一跳，f=+01 才补正 = 探底帧可见）；修法 = **前置合流**（末条 parts 签名参数效应：chunk 落屏的重组 apply 期即入队 Pin，requestScrollToItem 电平 pending 在增长自己的测量 pass 里被消费 ⇒ 首帧就位 + 上文同帧被顶上去，学意图② settle 的同帧原子时序）+ 生成期 chrome 门控（操作行/统计行整组离场、生成结束缓入 ~200ms）。geo10 验收：幅度收窄全生效（② 首帧 354→252、④ +156→+144、上跳 354→252），前置参数效应把点火提前进增长帧（pin 标记 f=+00）——**但补正仍 f=+01 落地**：参数效应在遍历内（重组 apply 期）重启、派发链晚于增长的测量，而 requestScrollToItem 消费点 = 下一次测量 ⇒ **首帧两拍残留**（内容先在输入框上方空白带落低一整卡、下一帧整体上顶，可见 ~147px 一帧），用户裁定**暂时接受**；确定性根治方案（帧前收集器：发射链在下一帧 Choreographer CALLBACK_ANIMATION 段——恒先于 TRAVERSAL（重组+测量+绘制）——排干，电平在增长测量前挂起）已设计停档，全记录 → 待办 #35 ①。

> **感知交付定调（2026-10-16 用户正名，旧引语「首帧 = 终帧」就此废黜）**：本节治理对象 = **突兀感**，不是延迟本身——延迟无法消灭，只能转化为**可感知的进度**（用户原话：「我们解决的是事件产生的问题，不是事件本身」）。分档处置：**一帧内可算完的瞬时内容**直接给终态（原「首帧 = 终帧」只是此档特例，禁止再当全局铁律引用——跨帧交付的大内容不可能首帧=终帧，行业通例）；**跨帧大内容** = 占位已在（等高/预估高）+ 内容原地渐进填充——用户感知「正在到来」，**禁无占位的裸替换**（空→满 / 纯文本→富结构：闪一帧 + 整体重排 = 突兀感本体）。两环分工：**渐进管首次，缓存管回滚**——回滚场景用户预期「它就在那里」，给占位 = 「怎么又要加载一遍」的退步观感，缓存秒回终态才是正解（位图快照 / 解析缓存的存在意义）。

**两类症状同根**：

| 症状 | 根因 |
|---|---|
| 暴涨/瞬消（内容一帧成型或一帧消失，列表被掀、底边探线、下-上回弹） | **动画缺席**——新节点以终值高度直接进列表，或旧节点从终值高度直接消失 |
| 闪烁（直角↔圆角互切、基线漂移） | **动画层错**——高度动画挂在形状 Surface 外侧 |

**铁律四条**：

1. **谁拥有圆角，谁拥有高度动画**：滚动容器内任何会改自身高度的组件，`animateContentSize` 必须挂在**拥有形状（圆角/描边）的 Surface 内侧**的内容列上；禁止挂外层包装容器（MessageBubble 2026-10-13 实测回退的直接教训；正确同构姿势 `Card(shape){ Column(animateContentSize()) }`）。
2. **首现 = 占位已在 + 原地小尺寸长出 + 首帧就位；消失 = 缓收，禁止瞬消**：新内容第一帧必须是**小的自然尺寸**（≈一行 + 边距；实测姿势：助手占位消息从发送起就在列表、空 parts 渲染 ≈0，首 delta **原地长出**——列表结构零变化，从根上杜绝「删指示器 + 插消息」的交换回弹）且**已在正确位置、上文同帧被顶上去**（用户 2026-10-14 geo9 裁定「消息生成的瞬间就是正确的位置，然后当时的内容会被直接顶上去」）——补偿电平必须 pending 在**增长自己的**测量 pass 里被消费（参数效应 apply 期入队），反应式观察晚一帧 = 内容先探底再被拽回，逐帧可见；首帧后的增长必须补间（`animateContentSize` 有历史尺寸，担此职）。**禁止幕布式入场揭示**：`AnimatedVisibility(expandVertically)` 包住整块 = 内容预成型再被一寸寸揭开——用户逐帧裁定否决（2026-10-14：「内容必须是被写出来的，不是被掀开的」）。⚠ `animateContentSize` 对**首次组合不产生补间**（节点无历史尺寸；实测 item 690→846 一帧到满，内侧/外侧皆然）——首帧尺寸必须**天然小**，不能指望补间救首帧。消失反着用同一纪律：瞬消 = 内容单帧收缩 ⇒ 测端 clamp 单帧下沉（转圈实测），一律 shrink 缓收（~300ms）。
3. **每帧增量预算 ≈ ≤20px（≈7dp）**：摊开后的高度变化每帧增量控制在该量级；超过即属暴增，要么入场动画摊平，要么改设计。
4. **在源头摊平，不在下游硬接**：滚动补偿系统（ScrollDirector 等）不得为「吃暴增」加码——补偿只能接住已砸下来的东西，接的动作幅度 = 增量本身，肉眼可见。渲染层负责不制造瞬跳，滚动层负责跟随渐变（分工定死，2026-10-14 与外审共识）。
5. **生命周期行组高度恒定（甲案 2026-11-02 用户拍板）**：滚动容器内**随生命周期出现的行组**（操作行/统计行/同类流式 chrome）高度在「缺席期」即由**同构占位**撑住——占位与真行同构（同字号空文本/同尺寸槽位；**禁写死 dp**——文字行高随字体缩放变，占位必须同源跟随），状态切换只做**同帧等高换装**，高度零增量。病根（收尾 B<A 偏差实测）：行组缺席时 0 高、到场时才长高（`AnimatedVisibility(expandVertically)` ≈50dp），若生长落在底部跟随停火之后（Pin 三源被 `generating` 门关死），列表停旧 max、底边被推低、残差 >带宽 还亮回底 FAB——「跟随停火后长高」×「滚动层不接暴增」（第 4 条）叠加 = 结构性偏差。同帧换装无高度动画，天然满足第 3 条预算（0px/帧）。官方依据：Compose lists 文档「异步数据落地前后保持 item 尺寸一致 + 占位，有助维持滚动位置」；结构级正解 = reverseLayout 构造性贴底（谷歌 JetChat 同构，**2026-11-08 已采纳**，见 ChangeLogs 同日条目与滚动全账 §13）。

**适用范围**：主战场 = 聊天列表（消息气泡、思考卡、正文块、按钮行、统计行、图片/附件、指示器……一切影响列表高度的元素）；一般化到任何滚动容器内的动态高度内容。非滚动的静态布局可豁免首现约束（无跟随压力），但第 1 条（层位规则）全局适用。

**⚠ 第 6 条补充（2026-11-05 用户裁定，「稳定性优先于对齐精度」）**——上面五条治的是**制造**瞬跳，不是**对齐**本身。判据必须按这个优先级排序：

1. **页面不跳、不抖** —— 最高优先。任何“为了对齐某条边”而引入的位移，只要用户能看见，就不合格。
2. **正在读的内容位置不动** —— 稳定量是“读者眼睛所在的那一行”，**不是列表顶边、也不是气泡顶边**。行业同名概念 = scroll anchoring（浏览器原生 `overflow-anchor` 的语义就是“内容变化别让用户正在看的东西动”，**不是**“顶边锁死”）。
3. **跟随中就让底边贴锚线** —— 只看底边，别要求顶边也不动。
4. **精确对齐** —— 最后才谈；且只允许“停稳后一次性”对齐，**禁止逐帧重新对齐**（逐帧对齐会把弹性变成新的抖动，见 yepanywhere《Scrollback View Stability》“Re-snapping each frame turns the ±T flex into its own jitter”）。

由此收回两条被当成全局铁律的过度约束：

- **「顶边一格不许动」不再全局适用**。它是 2026-10-29 为「思考框自动闭合」这一个场景定的**局部**规则；把它铺到所有场景的结果 = `CollapseSlack` 透明垫高 → 用户看到“中间留一小截空白”。**跟随中不垫保底**（跟随中让 `animateContentSize` 平滑变矮、库自己 clamp 到底即可）；只有“用户已翻回去读（following=false）”时才值得垫。
- **不存在“读位结束必须归位”**。用户读完（收起卡片/把预览划回尾）后**不主动瞬跳回底**；恢复跟随只走两条路：① 用户自己下拉到底（回到边缘区自动接上）；② 仍在跟随区时下一次内容增长自然钉回。**任何“补一次落底”的硬跳都属于不合格的位移**。

**跟随带宽是容错，不是精确阈值**：`followBand` 一类“距底多远算还在跟随”的量取**软阈值**（按屏密度 ~24–32dp 量级；业界参照 MUI X Chat 默认 buffer 150px、multica 120px、use-stick-to-bottom 70px，我们按密度折算取小值），**不得写死 5dp 这类过敏感值**——过小的带宽会让一帧正常增长被误判成“用户离底”，反而制造抖动。现行取值：`FollowBandDp = 24dp`（脱离），复跟取一半 12dp 做**滞回**。

**意图判定以“输入被列表自身位移确认”为准**（目标模型）：触摸/滚轮/按键先挂起，**只有列表自己真的滚动确认了**才算用户意图；被嵌套 scroller 吃掉、或内容太短根本滚不动的输入，**一律作废**。**现实现（2026-11-08 reverseLayout 地基定稿，详版 → `design/docs/渲染/滚动与跟随实现全账.md` §13）**：列表 `reverseLayout = true`，**原点 = index 0 = 视觉底**——流式增长/图片落地/展开收起零滚动调用（原点不动，内容自底向上长）；跟随 = `Following / Detached` 意图态（翻过原点项或原点项内偏移越 24dp 脱离、回 index 0 且 ≤12dp 复跟，滞回），**禁止用“每帧量几何”直接充当跟随判定**；程序滚动只剩显式意图（发送 / 回底 FAB / 跟随中新消息 / 跟随带内扫残差——后者带三重现场闸 `following && !touching && !isScrolling`），全部挂起式让位手势；**`requestScrollToItem` 一类 fire-and-forget 电平全链路禁用**（派发时合法 ≠ 生效时合法，冷启动首滑被拽回底就是它）；首帧位置用 `initialFirstVisibleItemIndex` 一次就位，**禁止“先渲染再追打中绝对落点”**；**新消息插入不自动进视口**（key 锚定保旧位）——跟随时的显式回原点是功能，不是可清理的冗余。

**参照姿势（2026-10-14 二次核实）**：内容块**无任何首现入场动画**——首 chunk 按自然小尺寸（一行 + 边距）直接出现，此后增量由各容器 `animateContentSize` 补间；助手消息项从发送起就在列表（空 parts 占位 ≈0 高，`isEmptyUIMessage` 门）；操作行出现/消失才用 `AnimatedVisibility(slideIn+fadeIn)`。流畅的本质是「让暴增不出现」，不是「把暴增解掉」。代价照记：一切高度变化 ~300ms 迟到、多层嵌套动画债、内部 `animateScrollTo` 尾钉有取消重启隐患（勿抄）。

### 3.10 键盘瞬态滚动纪律（IME 动窗物理，2026-10-14 九轮收官正典）

> 键盘开/收 = 「列表锚线（viewportEnd − bottom contentPadding）随 IME inset 平移」的瞬态。正文底边必须**全程贴锚线走**——本节是该瞬态滚动补偿的正典（九轮根因链终态，GeoProbe geoIME1~9 帧证链）。
> **适用面（2026-11-08 修订）**：主聊天列表已改 reverseLayout 原点结构——原点不动，键盘起落只缩视口、底边自动贴新底，**聊天列表侧的差值补偿效应已删除**，本节四条降级为「顶锚滚动容器遇 IME」的通例（仍适用于任何自建补偿的场景）；insets 布局管线（`imePadding` / Scaffold 骨架 / CursorFollowTextField 协议）不受影响。新结构下的键盘行为属真机验收项。

**四条铁律**：

1. **动窗前馈独占、反馈环静默**：IME 动画期由 ImeDelta 前馈专线补偿（effects 收集器逐 inset 步 send，导演串行落地，`imeScrolling` 敌我豁免防观察器饿死）；观察器 ①②④ 持火（`imeHoldFire` = imeMoving ∧ imeClosing）、③ 静默（imeMoving）——反馈环在动窗打架 = 双驱动闪烁（geoIME4：① 被自家滚动饿死、增长欠账 +329px，150ms 窗末 ③ 重入瞬时 Pin 单帧 slam）。
2. **关窗下扎钳锚线（九轮之根）**：补偿按**原始 inset 即时**落地，布局锚线（contentPadding 收缩→测量）**迟 1~3 帧**——不钳则正文速度 = 锚线 + 补偿 > 键盘（geoIME8 帧证：快关哨底比键盘多扎 356px、伸进输入栏玻璃底下、收口 Trim 拽回 = 用户口中的「冲撞 + 回弹」；换向/起步/尾段三触发面同源，**静态关窗也中**——叠加项不是流式增长而是布局滞后）。钳法：下扎增量每帧钳到**同帧 layoutInfo** 的「末项底边到锚线（viewportEndOffset − afterContentPadding）上方余量」，余量尽则零——锚线未到的量不预付。钳后正文与锚线锁步（落后键盘 1~2 帧，与开窗方向**对称**）；尾段 inset 低于导航栏阈值部分布局不消费，钳位天然不付。
3. **开窗不钳（追锚物理）**：锚线先升、补偿后到，慢半拍收敛 = 方向安全的滞后，保持原样。本项目 raw inset 前馈 + 关窗钳位，刚性与残差同级。流式增长走 ImeGrowth 相对专线（长了多少即时多滚多少，正向有空间不钳、无掐 Trim 特权）。
4. **静止后一次性修剪**：动窗静默 ≥24ms 按实测越线条件发 Trim（animateScrollBy 50ms 摊开，每窗至多一发 latch，≥2px 才发）；动窗本体 150ms 静默收口。**禁止瞬时 Pin 收口**（旧「关沿闪一帧」事故，geoIME1/3——收起钳位不对称留缝被一帧砸平）。钳位后残差 ≈0，Trim 几乎不再触发，降级为兜底。

**取证面**：FrameGeometryProbe 全家（**采集闸 = 全局 ProbeGate**（2026-10-16 旧 GEO_ON 折叠并入，全仓唯一开关、默认关；发射层 = app 壳按关态 MineLog.silence 静默全部取证标签——logcat 与 mine.log 同步安静）= 采集/采样/落盘全静默、运行时 ≈0；翻 true 重编译即唤醒）。键盘窗 64 帧全列：越线 / 哨底（正文物理底边根坐标）/ 栏域（输入气泡 top/h/底 ≈ 键盘顶缘）/ 锚线 / 活 PD / pin/imeD/imeS 时刻——「正文 vs 键盘 vs 锚线」三方逐帧对拍即在此。⚠ 布尔武装键的坑（已修）：窗口结束置假与下一动武装落同一帧间隙时重组观测不到、LaunchedEffect 不重启 = 紧跟的关窗整段漏采——武装键必须用**单调递增 id**。

---

### 3.11 毛玻璃（haze）适用范围铁律（2026-10-23 用户拍板）

**haze 只属于「消息内容层」，独立窗口一律不采样。**

| 层级 | 允许 haze？ | 口径 |
|---|---|---|
| 页面内内容容器（气泡 / 思考卡 / 代码块 / details / 图片框 / 摘要卡 / 盒头卡 / 输入栏） | ✅ | 有 `hazeSource`（聊天页 `AssistantBackground`）才成立，判据 = `glassBlur && hazeState != null` |
| 独立窗口（Dialog / Popup / ModalBottomSheet）的**壳与内部全部内容** | ❌ | 一律走 `softNoise` 噪点颗粒贴纸（MineSolid 配方），见下 |
| 顶部身份区（头像 / 名称 / 时间）、底部操作行与统计行 | ❌ | 无表面，恒透明 |

**为何窗口层禁止**：采样源挂在主窗口的背景层上；跨窗口时 haze 走 `HazePositionStrategy.Screen` 降级，模糊出来的是「窗后那层背景」，而不是「这张卡身后那层」——观感错位（透出的东西不在它身后），且尺寸/内容变化会逐帧全价重模糊。窗口内一律颗粒，观感自洽且零模糊成本。

**落地口径**（消费方无需改组件）：
- 风格包为窗口表面单列**两包同配的恒颗粒槽**（现存 `foldedBoxDialog`），不随玻璃闸翻面；
- 窗口内要渲染既有内容组件时，喂一份 `glassBlur = false` + `hazeState = null` 的局部 config ⇒ 全部下游自动落颗粒包（连带其内嵌代码块），无需给组件加「我在窗口里」的布尔；
- **日后要做弹窗玻璃**：须先解决跨窗口采样语义（源与效果同窗、或显式声明屏幕坐标采样），不得直接把 `hazeState` 递进去。
- **例外登记**：唯一破例 = 模型 chip 两叉弹窗 + 后台中心三分区菜单（小面积浮层，允许跨窗采毛玻璃）——详版与边界见 `design/claude/exceptions.md` **E-001**；其它窗口一律照本节。

---

### 3.12 「显示消息气泡」的作用范围铁律（2026-10-23 用户拍板）

**该开关作用于消息内的全部表面，不是只作用于气泡壳。**

| 范围 | 表面 |
|---|---|
| ✅ 受开关控制 | 助手/用户气泡、思考卡、摘要卡、**代码块**、details 折叠卡、**图片框**、**盒头卡**、富内容卡（mermaid/SVG 面）、文件附件卡 |
| ❌ 不受控制 | 盒子弹窗与其内部全部内容、工具详情面板、图片全屏预览、富内容激活页（**独立窗口恒有实体底**） |
| ❌ 无关 | 输入栏、提示条、home 底栏（非消息内容） |

**语义 = `untinted()` 契约的完整铺开**（关 = 开玻璃时无色玻璃〔仍糊 + 发丝边，复杂背景可读〕、关玻璃时完全隐身〔无填充/描边/投影〕）。此前只有气泡吃这条，其余槽恒实心 ⇒ 「气泡关 + 玻璃关 + 图片背景」下正文裸浮、代码块与盒头卡却是实心磨砂板。

**实现口径 = `LocalMessageSurfaceVisible` 组合局部**（`message/parts/MessageSurfaceLocal.kt`）：
- `MessageBubble` 就地 provide `config.messageBubble`；各表面组件解析完槽位后挂一手 `.respectMessageSurface()`，**组件签名零改动**（richtext 深几层，逐层加参会改十几个签名）；
- **独立窗口必须重设为 `true`**：`FoldBoxDialog`、`ToolResultSheet` 各一处 `CompositionLocalProvider`——窗口要抬出聊天流读，跟着隐形 = 「一堆字浮在照片上 + 点按区还在」；
- 不走 `surfaceStylePack` 收口的自绘面（`RichContentBlockCard` 的裸 `border`/`background`、`DocumentAttachment` 的 M3 扁平 Surface）需**单独读门**，新增此类表面时同样处理。

---

### 3.13 提示条 = 全局单宿主（2026-10-26 用户拍板，铁律）

**唯一宿主**：`AppSnackbarRoot`（`app/navigation/AppSnackbarRoot.kt`）在 `MainActivity.setContent` 内包住全部页面，内部挂**全项目唯一一处** `AppSnackbarHost`：
- 位置 = `Top` 放置 + `Modifier.align(TopCenter)`，参照系 = **Activity 根盒顶边（= 整个窗口）**，挂在**导航容器之外** ⇒ 换页/进详情/开抽屉都不重挂，位置恒定；
- 避让 = `WindowInsets.safeDrawing.only(Top + Horizontal)` **系统 inset 实值**（状态栏/刘海/横屏侧挖孔自动跟随，**禁止写常量**）；
- 独立窗口层例外：`ModalBottomSheet` / Dialog 是另一套 window，屏幕级宿主会被盖住 ⇒ 只有这种场合允许层内自挂（本地 `remember { AppSnackbarState() }` + `Bottom` 宿主，参照系 = 弹层盒子底边）。**层内禁止用 `rememberAppSnackbarState()`**——那拿到的是全局态，会与根层宿主重复渲染同一份。

**发条口径**：页面/消息树一律 `rememberAppSnackbarState().show(msg[, AppSnackbarType.Error])`。`rememberAppSnackbarState()` = `LocalAppSnackbarState.current ?: remember { AppSnackbarState() }`：根层提供就是那一份全局态，`@Preview` 无根层时自动退化为本地态（预览不需要额外接线）。

**禁止清单**：页面/Screen/Content 自挂 `AppSnackbarHost`、给公共骨架加 `snackbarHost` 槽、为让位提示条写「状态栏 + 顶栏高度」这类常量推算、以及在 `Scaffold(snackbarHost = ...)` 槽里放自家宿主——均为违规形态（2026-10-26 前的实现即此类：chat 顶部 overlay + 列表页 Scaffold 底槽 + 弹层内自挂，三种参照系并存）。

**不变的部分**：语义只两色（Success 绿 / Error 红）；满宽横条左对齐、`snackbarMaxWidth` 封顶、右上角圆叉手动关闭——这些是外观口径，与宿主位置无关。

**存活 / 折叠 / 固定规格（2026-10-31 用户拍板；实现 = `AppSnackbar.kt` + `AppSnackbarContent.kt`，契约单测 `AppSnackbarStateTest` 6 例）**：

1. **时长按语义分档**，不再一刀切 3 秒：绿条（`Success`）**3 秒自消**；红条（`Error`）**不自动消失**，留到用户点叉——「报错 3 秒读不完」是本次改版的原始痛点。判据唯一出口 = `AppSnackbarEntry.shouldAutoDismiss()`（`Success && !pinned && !expanded`），宿主只问它，不许在别处各写一套。
2. **折叠**：正文收起态最多 **3 行** + `ellipsis`（`SnackbarCollapsedMaxLines`）。**只在 `onTextLayout.hasVisualOverflow` 真截断时**右下角出「详情」——没超行数不出按钮，避免用户点了看到一模一样的全文（按字数猜行数 = 违规）。
3. **展开**：限高 `Dimens.snackbarExpandedMaxHeight`（240dp ≈ 10 行）+ 内部竖向滚动，按钮变「收起」；展开 / 收起的高度变化由**条内** `Column.animateContentSize` 补间——动画必须住在拥有圆角的 `Surface` 内侧（§3.9 第 1 条），禁止挂外层。
4. **点条身 = 固定**（`AppSnackbarState.pin()`，幂等）：固定条**不自动消失**，且**不被任何新提示顶掉**——新提示进 `queued`（只留最新一条），固定条关掉后补显。这是「用户亲手钉住的信息资产」的语义，也是本组件唯一允许破坏抢占式的地方。固定态 footer 显示「已固定」。
5. **展开即固定**：点「详情」= 展开 + 固定（展开着读全文时被计时带走 = 原痛点复现，禁止）；**收起不回退固定**（用户已享受常驻，不能因为收文字突然被计时）。
6. **关闭口径**：只有右上角叉号能关（含固定态 / 展开态）；`dismiss()` 先清当前条、再补显 `queued`。退场仍走既有 150ms fade+slide。
7. **换文案的高度**：新条到达同帧换字（抢占式口径不变），不做过场动画；`overflowed` 判定按 `message` 重置，固定 / 展开两态不跨条继承（新 `AppSnackbarEntry` 恒为 false）。

**为什么不用「整条可点展开」**：整条可点的点击域会与「点条身 = 固定」打架，且展开入口不可发现。显式「详情 / 收起」按钮是 Flutter `elegant_toast` `Show more / Show less` 的同款形态（2026-10-31 组件库文档对拍结论：业界无一家做「点击 toast 本体常驻」，常驻一律由调用方决定；唯一做折叠展开的是显式按钮）。

### 3.14 注释纪律（2026-11-05 用户立为铁律；全仓源码适用，不限于 UI 层）

- **每处注释 ≤ 2 行、单处 ≤ 100 字**，一律 `//` 行注释；**禁止 KDoc / 块注释**（`/** */`、`/* */`）。
- **只许写**：这个类/函数/组件是干什么的、给谁用、提供什么。
- **禁止写**：修复历史、原因分析、怎么修复、踩坑过程、逐行翻译代码逻辑、过时 TODO、装饰分隔线滥用。
- **例外（唯一三种）**：① 版权/许可头（Apache 2.0 等许可要求保留）；② 被**代码消费**的功能性 KDoc——唯一已知例 = `@AppFunctionDeclaration(isDescribedByKDoc = true)`（AppFunctions 平台发现用描述，`BaseMineChatKernelService.kt`）；③ vendored / 外来源码（ops.md §4 名册，一字不动）。
- **判定口径**：`/**` 出现在自研源码即违规（例外②须同时有 `isDescribedByKDoc = true` 消费点）；同一处连续注释 > 2 行即违规。
- **背景**：2026-11-05 全仓收缩 20,634 → 10,803 行（KDoc 16,334 → 0，余 666 = 版权头 + 功能性 KDoc），本条即那次收缩的固化规则。

### 3.15 文字颜色语义层门禁（2026-11-06 #74 P2 落地立规；方案与角色派生 → design/功能/文字颜色语义层/方案.md）

- **文字颜色只准三个入口**：`MaterialTheme.textColors.*`（8 角色闭集，`core/designsystem/theme/TextColors.kt` 唯一派生口）／容器相对 `on*Container`（在对应容器内）／缺省继承 `LocalContentColor`。**`Text` 的 `color=` 直接读 `MaterialTheme.colorScheme.*` 即违规**（背景/描边/图标 tint 不受限，仍走 colorScheme）。
- **角色闭集 = 8 个**（primary/secondary/tertiary/disabled/link/danger/success/warning），**新增角色 = 设计决策**，禁止按组件随手加；alpha 收在角色内（disabled=38%），调用点禁止对文字色 `.copy(alpha=)`（装饰性发光/遮罩例外）。
- **自查命令**：`Select-String -Path (gci -Recurse -Filter *.kt | ? FullName -notmatch '\\build\\').FullName -Pattern 'color\s*=\s*MaterialTheme\.colorScheme\.'`——命中即违规（`on*Container` 与 `tint=`/`containerColor=` 不在违规面）。
- **存量豁免（P3 清偿前合法）**：`outline/outlineVariant` 当文字 14 处、别名与多行条件表达式约 20 处（分家台账 T3 清偿）；`on*Container` 永久合法。

---

## 4. 页面骨架铁律（设置/编辑类页面只准套公共骨架）

- 设置/编辑类页面只准套公共骨架：整页单滚动用 `SettingsPage`，固定页签+页签内滚用 `SettingsTabsPage`；**禁止页面手搭 Scaffold**。**收编史（勿再回退）**：`LogcatScreen`、`McpServerDetailScreen` 曾手搭 Scaffold/顶栏/导航栏，2026-10-25 已收编进公共骨架——前者原借口「骨架自带 verticalScroll 不适用终端列表」在 `contentScrollable = false` 落地后即不成立；后者是 `SettingsTabsPage` 的完整重复实现（Scaffold + TopAppBar + NavigationBar 三重自建）。**判定口径：Screen 里出现 `Scaffold(` / `TopAppBar(` / `NavigationBar(` 即违规**（全屏沉浸页如 Chat，以及根级页 Home/设置主页除外——它们没有返回顶栏语义，见下条）。
- **不受骨架约束的页面（自建合理，非欠账）**：① 根级/全屏沉浸页 —— `ChatScreen`（聊天主界面，自带毛玻璃背景 + 悬浮顶栏 + 输入栏；子代理入口直接复用同一页，仅会话作用域不同）、`HomeScreen`（双页签容器 + 悬浮底栏，底栏是**真实底部导航**不是页签药丸）、`SettingsScreen`（设置主页，顶栏钉死无返回、内容全出血从悬浮底栏下穿过）；② **经 `component/` 间接套骨架的薄壳页**（Screen 自身不出现骨架调用，属正常分层）—— `PresetScreen`/`ProviderScreen`（→ `XxxListContent`）、`PresetDetailScreen`/`ProviderDetailScreen`/`WorkEnvDetailScreen`（→ `XxxDetailContent`）、`DataManageScreen`（→ `DataManageContent`）、记忆三级 `MemoryScreen`/`AssistantMemoryScreen`/`SessionMemoryScreen`（→ `MemoryContent`）。**判定时勿只看 Screen 文件本身**——间接消费是合法形态。
- `SettingsPage` 参数面：`contentScrollable`（false = 内容区不套 verticalScroll、Column 高度有界；列表页/空态双轴居中/自持 LazyColumn 页用，详见 §3.8）、`bottomBar`（可选底栏槽）。折叠联动不受影响——nestedScroll 连接恒在骨架上，子级滚动位移照样冒泡收顶栏。**两骨架一律没有 `snackbarHost` 槽**（2026-10-26 全局单宿主化整条删除，见 §3.13）——页面不得自挂提示条宿主，也不再因此手搭 Scaffold。
- `SettingsTabsPage` 参数面同款（`bottomBarLeading` / `bottomBarTrailing` / `content(animatedTab)` 三项 + **页签形态恒为翻页器（2026-10-31 统一：`swipeable` 与 `contentTransition` 两参数已删、`AnimatedContent` 分支整段退役）**——`HorizontalPager` 横拖跟手/物理吸附、点药丸 = 同一位置被动画送过去、**视口高度恒定**、每页各自独立竖滚；**唯一位置 = `pagerState`（`currentPage + currentPageOffsetFraction`）**（2026-10-31 重写：内容与药丸**同读这一个量** ⇒ 不存在「等落定才动」，也不存在两段动画交接。旧「拖动双通道 `progress` 插值 / 点击弹簧」已整体删除——那套在落定瞬间会掉回上一页基线再跑一遍 = 用户报的「到站后又瞬移回去」）：点药丸 = 给**同一位置**下达移动任务（`animateScrollToPage`）；横拖页面、**横拖气泡本体**（骨架给药丸 `Modifier.draggable` 回调：手指位移 ÷ 格距 = 位置增量，**拖滑块语义——向右 = 前进**，松手按「就近 + 甩动」吸附）= 直接写位置，上下两个写入口一一对应；指示器形态 = **elastic 拉伸**（`SegmentTabMath.indicatorSpan`：以线性位置为中心对称张开，张开量 `δ(u) = decelerate(u) − u`，中途峰值 ≈ 一格+41% 格距、到站收回整格 ⇒ 拖动/点击/拖药丸三种输入同一套；方向用 `[-1,1]` 连续权重 `rememberTabDirection` 混合，换向不跳），拖动/点击同一套身体感；**窗口起点 = `segmentWindowStartContinuous`（同一位置的连续推导，字条与指示器同一时钟）**——旧「整数窗口 + 260ms 补间」已删（那套跨半格闪一格）；`selectedTab` 仍是**语义**事实源（内容页 + 无障碍选中态），**回写只认手势造成的落定**（`SwipeTabSync`；药丸点击作废悬挂手势 ⇒ 程序化翻页的过路落定静默，2026-10-27 修「快速连点卡手」）；beyondViewportPageCount=1 预组合相邻页；**手势红线改为运行时规则**——键盘在场（IME inset > 0）骨架自动关横拖（`userScrollEnabled = false`，药丸拖动同一闸），框内竖滚让给输入框，**不再有「哪一页能滑」的页级台账**（原「含 CursorFollowTextField 的页面禁用」开关已删））** 等），**同样没有 `snackbarHost` 槽**：需要提示条的页签页只需 `rememberAppSnackbarState().show(...)`，宿主在 app 根层（§3.13）。
- **页签条 = 底部悬浮药丸（2026-10-07 批一底部化 + 同日悬浮/宽度/人因学三轮修正，用户拍板）**：`SettingsTabsPage` 的 `tabs`/`selectedTab`/`onTabSelect` 是骨架参数，页签条由骨架渲染为**悬浮覆盖层**（content 全高，`SegmentTabRow` 药丸浮于内容之上 + 投影，内容从条底下穿过——世界书悬浮「添加条目」按钮同款语义）——**调用方 content 里禁止自放页签条**；tabs 传 null = 单页形态（世界书详情同款借用）。**宽度动态撑开（禁止写死）**：左右各留 `pageSideInset` 屏幕边距，药丸在范围内 `fillMaxWidth` 撑满、分段 `weight(1f)` 等分（纯 wrap 随文字 =「小虫」被用户否决；wrap 模式残留 `fillMaxSize` 曾致首段吃满全宽、余段推出屏——悬浮 wrap 结构里子项禁用无约束 fillMaxSize）。**人因学位置/尺寸**：底边距 `segmentTabBottomMargin` 28dp（12dp 贴底被用户判「太低」——落拇指遮挡区 + 周边视野边缘 + 悬浮感不成立）；段高 36 / 容器 44dp（iOS HIG 触控甜区）；分段 Surface 需 `LocalMinimumInteractiveComponentEnforcement=false`（否则 M3 48dp 最小触达把布局撑虚胖）。**键盘沉降内置**：键盘弹出悬浮条沉降隐藏、收起浮回（IME inset 快照态驱动），页面零代码。**宿主滚动容器底部避让规约：各 tab 的列表/表单滚动容器 bottom = `Dimens.segmentTabClearance`**（108dp，内容可穿、静止时最后内容露在条上方；世界书悬浮「添加条目」按钮仍用 `fabClearance`=88，两 token 分工）。选中段 = `surfaceBright` 浮起胶囊（原 primaryContainer 品牌蓝「太重」同日收敛；再早「选中段与容器同色」缺陷批一修复）。**页边距 = 排版留白，不是动画裁剪边界（2026-10-24 用户裁定「纸」语义）**：`horizontalPadding = true` 时 `pageSideInset` 在**页签形态下沉到滑动页内部**（随内容一起滑），`clipToBounds` 裁剪盒回到**整屏宽**——旧版挂在外层，裁剪矩形 = 屏宽−32dp，边距带静止不动，观感是「四周一圈框把内容框住、像被裁了」；单页形态（`tabs == null`）无动画无裁剪，边距仍挂外层、行为逐字不变。裁剪只负责「不画到屏外」，禁止再借它制造内容边界。
- **页签内容数据必须「按页签可寻址」（2026-10-25 用户逐帧取证，铁律）**：`SettingsTabsPage` 的 `content` 回调入参 `animatedTab` = **该副本自己的页签字号**（离场副本拿旧值、进场副本拿新值），`Slide` 转场靠两份副本各自渲染自己的那一份才能拼成「一张连续胶片」。**页面读全局「当前页签」投影（如 `viewModel.tab` / `uiState.tab` 单值派生的唯一列表）即违规**——点击瞬间该投影已切到新值，两份副本同时重组、离场页被换成新页签数据：左→右时内容原地蒸发、右→左时内容原地冒出，然后才滑一段空动画（与手机翻屏「两页无缝衔接」的根本差别，用户 2026-10-25 逐帧指出）。正确形态 = **VM 暴露按栏/按页签可寻址的多份数据（Map<Key, List<T>>）**，页面在 content 内用 `animatedTab` 取自己那一份；单栏为空是合法独立态（空态页跟着一起滑），不得回落到另一栏。**同病自查清单**：`content(as animatedTab)` 里出现 `selectedTab`/`tab` 派生数据、或 VM 只给单一「当前页签」流 = 违规。无此病参照 = `HomeScreen`（`when (tab)` 按入参分发，两页各自独立，2026-10-25 核）。
- **硬约束：公共页面骨架必须消费 IME inset（imePadding 内置在骨架里）**——这是 `CursorFollowTextField` 外层顶起（bringIntoView）协议的物理前提；material3 `Scaffold` 的 innerPadding 不含 IME（`ScaffoldDefaults.contentWindowInsets` = systemBars，反编译已证实），骨架不消费键盘 inset 则视口永不压缩、顶起永远空转（历史缺陷：四页手搭骨架全漏 imePadding，键盘盖住多行输入框）。
- 默认「品牌蓝」主题色板在 `core/designsystem/theme/preset/BrandPreset.kt`（primary `#1F6FEB`、primaryContainer `#D9E2FF`、surfaceContainerLow `#F3F4F9`、surfaceContainerHigh `#E6E8EF`、onSurfaceVariant `#44464F`…），按槽位一一对位即可。
