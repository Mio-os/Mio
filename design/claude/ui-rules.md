# Mio UI 开发规范（权威详版）

> 本文件 = UI 组件放置 / 文件命名 / UI 层开发规范的**唯一权威详版**（原根 CLAUDE.md §5 + §6 + §7 拆出，2026-09-22）。
> 根 `CLAUDE.md` 只留铁律摘要；新增或修改 UI / 页面 / 组件 / 路由 / 图标 / 尺寸前先读本文件。
> **⚠ 2026-10-26 用户立最高命令：UI 验收一律归用户**——我**不驱动界面、不自行检查界面、不逐页翻页**；本文件里一切「真机 / 帧级 / 目视验收」的依据只作**规则由来**引用。验收口径详情 → `design/claude/ops.md` §9（速览 → CLAUDE.md §0.0①）。

---

## 1. UI 组件放置规则（两次法则）

> **当第二个 feature 也要用同一个组件时，才把它"上提"到 `client/designsystem/component/`。**

| 情况 | 位置 |
|---|---|
| 只有一个 feature 用 | `feature/<xxx>/` 内部 |
| ≥2 个 feature 都要用 | `client/designsystem/component/`（上提） |
| 全页面共用的主题/字体/尺寸 | `client/designsystem/theme/` |
| 通用图标 | `client/designsystem/icon/` |

不要一开始就堆"以为会复用、其实没人用"的公共组件。

**列表气泡唯一标准 = `EntityCard`**（`client/designsystem/component/`，subtitle / badge / trailing 槽位）；**禁止私有列表卡变体**——第二个 feature 的列表卡必须复用它，而不是新造一个。

**滑条纪律（2026-10-26 事故立规，2026-11-22 收口为原生 M3）**：全仓滑条统一使用谷歌官方 Material 3 `Slider(value = ..., onValueChange = ...)` 值重载（离散带刻度文字行复用公共 [ThinkingLevelSlider](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/ThinkingLevelSlider.kt)，与 A2UI 卡片保持同一套视觉；旧自绘 `HollowThumbSlider` / `HollowSliderTrack` 已退役）。若特殊场景必须使用 `Slider(state = rememberSliderState(...), onValueChange = ...)` 重载，注意 M3 1.5 陷阱：传入 `onValueChange` 时内部**不会自己写 `state.value`**，调用方必须就地 `state.value = raw`，否则滑块拖动无效。

**输入框选件分家（2026-10-26 事故立规；2026-11-14 收敛为唯一入口；2026-11-23 全量迁至 `TextFieldState`）**：**表格化「一行并排多个框」= `CompactTextField`**（36dp 紧凑框、无浮动 label，整行 ≈52dp，走 `BasicTextField(state=)` 单行重载）；**其余一切表单/编辑器/弹窗的单行与多行输入 = `EditorTextField`**（单行 `minLines=1` 与多行 `minLines>1` 均走 M3 `OutlinedTextField(state=)` + `rememberTextFieldState(initialSelection = TextRange.Zero)` + `rememberScrollState()`，规避旧 `CoreTextField` 横滑后点按获焦把视口拽回文首与 `LaunchedEffect(Unit)` 列表出屏重置选区）。两者都住 `component/`，**不得在 feature 内手搓输入框副本**，也**不得绕过 `EditorTextField` 直调 `CursorFollowTextField`**（同款曾散在助手 `LevelField.kt`，已删并入公共件）。教训：聊天「思考」详情页档位行误用 `EditorTextField` ⇒ 每行 72dp，同一功能在设置页是 52dp，用户一眼看出「差那么大、那么高」——**同一视觉语义跨页面必须同一件、同一尺寸**。

**`EditorTextField` 参数面与三处例外**（2026-11-14 全量收敛）：能力面 = `label`（可空）/ `minLines` / `maxLines` / `placeholder` / `readOnly` / `enabled` / `keyboardType` / `labelStyle` / `textStyle` / `visualTransformation` / `isError` / `supportingText`，**单行与多行两分支同口径生效**（`visualTransformation` 除外，见下）。圆角统一 `editorFieldCorner`（12dp），多行同值。**唯一三处不并入**（刻意设计，其余一律不得例外）：① `CompactTextField`（一行多框分家口径）；② `ComposerBar` 的 `TextField`（5 行封顶 + 底部锚线 + 钉底协议绑定聊天列表滚动契约）；③ `client:editor` 的 `EditableBlock` `BasicTextField`（分块虚拟化，每块独立排版）。**A2UI 卡片内输入框同样归口**：`MioA2uiTextField` 渲染器把官方 catalog 的 `TextField` 转派 `EditorTextField`（见 `feature:chat/message/parts/A2uiTextField.kt`）。`visualTransformation` 仅在单行分支经 `OutputTransformation` 适配生效（密码掩码逐字符替换保 1:1 光标映射），项目内无多行遮蔽场景。

**多行输入框的宿主禁令（2026-10-27 事故立规）**：`CursorFollowTextField` / `EditorTextField(minLines>1)` 这类**带框内滚动的可编辑框，禁止放进 `CardGroup.item(supportingContent = …)`**。那一格是 M3 `ListItem` 的 supporting 槽，不是自由容器：整行 `semantics(mergeDescendants = true)` 把可编辑框并进列表行语义、文本样式被 `ProvideTextStyleFromToken` 改写、高度走「intrinsic 预判 + 两/三行档 + `paddedLooseConstraints`」的非自由测量路径。症状极具误导性——**页面能滚、框内文字拖不动**，而同一个组件换个页面（角色卡 `CardField`）完全正常，容易误判成组件坏了。正确形态 = 自由容器 `Card { Column { 标题; 框 } }`，公共实现见 `feature:tools/component/ToolDescriptionCard`。同页其余纯文本 `supportingContent` 照用无妨，禁的只是**可编辑框**。

---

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

### 3.3 行数规范（原始总行数，软限制「超出需审查」）

| 对象 | 提醒（超出需审查） | 强制上限（硬门） | 动作 |
|---|---|---|---|
| 生产 `.kt` 文件 | 400 行 | 600 行 | 超提醒按职责、状态归属与可读性审查；超硬门必须拆文件 |
| `XxxScreen.kt` 文件 | 250 行 | 600 行（同生产） | 长段 UI 审查拆进 `component/`，守住 Screen 薄壳 |
| 测试 `.kt` 文件（按源码目录识别） | — | 800 行 | 覆盖 `src/test*`、`src/androidTest*`、`app/baselineprofile/` 等测试目录；超硬门必须拆文件 |
| 单个函数 / Composable | 60 行 | —（不做机械阻断） | 超提醒按职责与可读性审查，必要时拆私有函数 / Composable |

- **统计与审查口径**：继续统计原始总行数（不做简易注释/字符串过滤）。提醒线用于尽早检查，硬上限用于约束规模，无需把文件写到上限附近；软限制超线是否拆分依据职责、状态归属与可读性判定。
- **例外**：vendored / 外来移植源码不受本表约束——名册（renderengine 上游树 / designsystem MCU 色彩树）与条款详版**唯一权威源在 `design/claude/ops.md` §4**。⚠ 外来移植文件包名也可能是 `com.mine.mio.*`（MCU 即如此），**别按包名认自研**，认 ops.md §4 名册。（`client:highlight` 曾在名册内，2026-10-05 vendored 树退役后回归本表约束。）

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
- **子页必须是一等路由（2026-11-09 用户定谳，自动化页事故立规）**：任何「列表 → 详情 / 编辑」层级，子页 = 独立 `NavKey` + 独立 entry，**禁止**用 ViewModel 内部状态机（`sealed interface XxxPage`）或 `remember { mutableStateOf(...) }` 在同一个 entry 里切整页。理由：内部页面态不进返回栈 ⇒ 系统返回/手势返回由 `NavDisplay.onBack` 直接 pop 掉整条路由，一跳跨两级落回上上层页面；且顶栏返回箭头（走 VM 的 back()）与系统返回（走栈）行为分叉，同一页面两条返回路径不一致 = 必然事故。判据：子页有没有自己的 `NavKey`；没有 = 违规。
- **配置页不设第二个编辑页（2026-11-09 用户定谳，自动化页立规）**：详情页 = 配置页本身——开关、触发、绑定一律在详情页就地改（点行开弹层 / 进更细的子页），**禁止**在右上角挂「编辑」把用户再送进一张重复的表单页；表单页只留「新建」（既有条目最多改身份与范围这类一次性字段）。判据：同一字段能不能在两处编辑；能 = 违规（两处写同一行，必有一处覆盖另一处）。列表页同理：**开关归详情页**，列表气泡只留「点进 + 三点动作」。
- **同类页面必须共用同一个组件（2026-11-09 用户明令）**：新页不得自造列表卡/配置行——列表气泡 = `EntityCard`（与提供商页同款），设置行 = `CardGroup.item`，胶囊 = `ModelCapsule` / `WideCapsule`，选择清单 = `SingleOptionPickerDialog` / `EntityOptionRow`。用户判据原话：「自动化页面应该跟提供商页面一样，使用同一个组件来创建」。
- 执行配置项按主名称、简短介绍、当前值胶囊排列。步骤内轻点预设或模型直接选择，长按已指定的值恢复沿用会话。工具打开公共工具组页。
- 运行干预在列表内添加步骤，点行进详情，长按整行在同一阶段排序，删除放右侧三点。详情将执行配置放在同一个公共分组气泡内。读取上下文用分段按钮选择「全部」「空」「指定」，选「指定」才在下方显示条数，点开用字号同款滚轮选 1～30 条。

### 3.6 图标系统规范（自绘 ImageVector，不依赖第三方图标库）

**目录结构**：图标「原料」和「入口」分开，全项目只从入口引用。

```
client/designsystem/src/main/java/com/mine/mio/core/designsystem/icon/
├── imagevector/            # 原料库：一个文件 = 一个图标（internal，绕不开入口）
│   ├── Ic_Chat_CopyOutline.kt
│   ├── Ic_Chat_Retry.kt
│   └── ...
└── AppIcons.kt             # 统一入口：object AppIcons 聚合全部图标
```

**单个图标文件**（`Ic_Chat_CopyOutline.kt`）：

```kotlin
internal val Ic_Chat_CopyOutline: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Chat_CopyOutline",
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
    val Chat_CopyOutline: ImageVector get() = Ic_Chat_CopyOutline
    val Chat_Retry: ImageVector get() = Ic_Chat_Retry
}
```

**命名与可见性约定**（`Ic_页面_作用`：下划线分隔，页面/作用用英文，页面不明确时先问）：

| 东西 | 命名 | 例子 | 可见性 |
|---|---|---|---|
| 文件 | `Ic_页面_作用.kt` | `Ic_Chat_CopyOutline.kt` | — |
| 单个图标 | `Ic_页面_作用` | `Ic_Chat_CopyOutline` | `internal`（模块私有） |
| 入口 | `AppIcons.页面_作用` | `AppIcons.Chat_Copy` | `public` |

**尺寸三参数**（谁决定显示多大）：

| 参数 | 在哪 | 作用 |
|---|---|---|
| `viewportWidth/Height` | 图标文件 | 画布坐标系（决定长宽比 + 缩放基准），不直接定显示大小 |
| `defaultWidth/Height` | 图标文件 | 兜底默认 dp（= `Dimens.iconMedium`，只在嵌入处没写 size 时生效） |
| `Modifier.size(...)` | **嵌入处** | **真正决定最终大小**，覆盖上面所有 |

**铁律**：

1. 全项目**只** `import com.mine.mio.core.designsystem.icon.AppIcons`，禁止直接 import `imagevector` 下的 `Ic_页面_作用`（`internal` 已是编译器强制）。
2. viewport 统一 **24×24**、default 统一 **`Dimens.iconMedium`（24dp）**，保持 1:1，避免 16/24 混用。
3. 实际大小一律在嵌入处显式 `Modifier.size(...)` 写，不依赖 defaultWidth 兜底。
4. 图标里填 `Color.Black` 即可，`Icon()` 会用 `tint` 覆盖成主题色（跟随明暗）。
5. 加新图标 = 建一个 `Ic_页面_作用.kt` + 在 `AppIcons` 加一行；图标**只走自绘**，不引入第三方图标库（`huge-icons` / `material-icons-extended` 已移除）。品牌 logo 例外，走 SVG 资产（见 `design/claude/ops.md` §1.4）。
6. **移植外来 SVG 必须按「内容包围盒」归一化，不认 `viewBox`**：`viewBox="0 0 24 24"` 只声明**画框**，不保证路径铺满 0..24。落地前先量路径包围盒，再用 `group(scaleX = scaleY = 18/最长边, pivotX/pivotY = 包围盒中心, translationX/Y = 12 − 中心)` 把**包围盒中心归到 (12,12)、最长边缩到 18**（等比缩放保字形不走形）；**禁止直接搬源坐标**。⚠ 2026-10-23 子代理图标事故：`agent.svg` 画框写 24 但内容仅 (0.227,1.000)-(15.774,15.000)，中心 (8,8)、15.55×14.00 ⇒ 嵌入 18dp 后实体只剩 ~11.7dp 且偏上偏左 3dp，用户一眼看出「跟其他图标不一致」。同基准验收：**任何图标的内容包围盒中心必须是 (12,12)、最长边 ≈18**。Material Symbols 960 栅格用 `group(translationY = 960f)` 只是本条退化特例（内容本就满 960、无需缩放）。
   - **描边稿（`fill = null` + `stroke`）例外——包围盒只量「路径中心线」（几何 bbox），不含描边半宽**：描边半宽会跟着 `scale` 一起缩，若把它算进 18 的额度，落墨反而缩到 ~18 且线宽同时被压细，视觉上比同排实心件小一档（⚠ 2026-11-13 语音图标事故：`speech2.svg` 按含描边 bbox 21.5 归一化 ⇒ 落墨只剩 18 宽 × 16.22 高、线宽 1.674，用户在消息快捷栏 / 设置页一眼看出「比一圈都小」；改按几何 bbox 19.5 归一化后落墨 19.85 × 17.89、线宽 1.85 才对上）。描边稿验收口径 = **落墨**（含描边）最长边 ≈ 19.5~20、落墨线宽 ≈ 2，与手绘描边邻居（`Chat_Retry` 落墨 20、`Chat_CopyOutline` 落墨 22）同档。

### 3.7 尺寸规范（私有集中 / 公共进 theme）

> 尺寸（dp/sp）**不允许内联散落在构建组件的代码中间**，必须集中、带名、可一处修改。

| 尺寸被谁用 | 放哪 |
|---|---|
| 只被 1 个文件用（私有组件） | 该组件**文件顶部** `private val` 集中声明（加注释分组），构建代码里不写死具体值 |
| 同 feature 内多个文件共用 | `feature/xxx/` 下建 `XxxDimens.kt`（`internal object XxxDimens`），feature 级共享 |
| 跨 feature 共用 / 组件上提公共 | 上提 `client/designsystem/theme/Dimens.kt`（**公共组件的尺寸一律进 theme**） |

- 是否抽「独立尺寸文件」看**共享性**而非**数量**：三五个私有尺寸留在组件文件顶部即可，不为数量拆碎文件。
- 组件从私有上提为公共时，其尺寸随之上提 `Dimens`，不做返工。
- `Dimens` 内常量一律 **camelCase** 命名，结构「用途 + 尺寸档位」（如 `iconMedium` / `circleButtonIconMedium` / `cardGroupCorner`）；下划线风格 `Ic_页面_作用` 仅用于图标原料与 `AppIcons`。

### 3.8 列表空态规范（EmptyStateHint 唯一公共组件，2026-10-02）

> 空态提示唯一组件 = `EmptyStateHint`（`client/designsystem/component/`）：bodyMedium 灰字（onSurfaceVariant）、水平居中、多行文本 textAlign 居中。**禁止私有空态 Text 变体**（历史私有件 CenteredHint / CenteredEmptyHint / RegexEmptyHint 已全部铲除）。

按落位语境分两档：

| 语境 | 标准 | 写法 |
|---|---|---|
| **整页列表空态**（整页只有这个列表：预设/世界书/正则组/正则脚本/MCP/助手/知识库列表） | **双轴居中** | 骨架传 `contentScrollable = items.isNotEmpty()`，空分支 `EmptyStateHint(text, Modifier.fillMaxSize())`；内容本身是 LazyColumn 的页恒传 `contentScrollable = false` + `LazyColumn(Modifier.fillMaxSize())`（同向嵌套滚动必崩） |
| **页内区块 in-flow 空态**（上方恒有其他内容：名称字段/组头/预设网格——条目页签、设置主题/字体区块、动态颜色提示） | 随文档流排布，**不垂直居中** | `EmptyStateHint(text, Modifier.padding(...))`，外边距文件顶部 `private val` 具名 |

- 双轴居中的物理原理：`verticalScroll` 下内容高度约束无穷大，`fillMaxSize()` 撑不满屏 → 空态必须**退出滚动模式**（`contentScrollable` 参数为此而生；非空列表照旧可滚）。
- 页签空态（`SettingsTabsPage` 承载，如知识库文件页签）：宿主给页签 `Modifier.weight(1f)` 高度有界，`EmptyStateHint` 直接双轴居中，无需 contentScrollable。
- 空态文案默认只显示「暂无」（公共资源 `client/designsystem` `common_empty`）；选择弹窗（`SingleOptionPickerDialog`）与模型选择浮层（`ModelSelectMenu`）空列表均正常弹出并显示 `EmptyStateHint(..., scrollable = false)`，避开 `BoxWithConstraints`（SubcomposeLayout）与固有尺寸测量冲突。

### 3.9 高度动画纪律（反「一帧暴增」/ 反「裁剪闪烁」，2026-10-14 用户裁定全局铁律）

> 流式块的首现资格按 §3.9.1 判定。恢复已有内容时以正常字号和读位作为首帧基线。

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
3. **防一帧暴涨、禁长出后反复横跳（2026-11-25 细化，取代旧「死卡 ≤20px/帧」）**：本条治的是**整段/多屏一帧砸出**和**长出后反复跳动**造成的视觉冲突，追求流畅顺滑，**不是**要求每一帧硬卡死固定像素上限。**禁止**用固定 px/帧的 `clipToBounds` 硬裁剪卷帘门（如每帧强限 20px、锁死字流等裁剪追完）来约束流式正文——这会把顺滑吐字变成机械卡顿。正文流式增长采用**自适应字流追赶**（按帧时间比例平滑追平积压并设软单帧字数上限，杜绝单帧倾倒全屏、快到慢自适应）配合自然 `animateContentSize` 缓动；其他离散块（行组/卡片）的展开收起走 200–300ms 标准缓动，不硬生生一帧跳变。

   **聊天生成内容允许晚一帧**：新正文、思考、工具和其他生成块可以先建立零高槽，下一帧起原位增长。等待提示使用末条下方留白，显隐不参与列表高度。已显示的内容继续按原有局部动画更新，历史内容复入视口直接用已有尺寸。Compose 的尺寸动画必须由已经存在的尺寸节点承接，参见[官方尺寸动画说明](https://developer.android.com/develop/ui/compose/animation/composables-modifiers#animate-composable-size)。
4. **在源头摊平，不在下游硬接**：滚动补偿系统（ScrollDirector 等）不得为「吃暴增」加码——补偿只能接住已砸下来的东西，接的动作幅度 = 增量本身，肉眼可见。渲染层负责不制造瞬跳，滚动层负责跟随渐变（分工定死，2026-10-14 与外审共识）。
5. **生命周期行组：缺席不留占位，到场原地长出（2026-11-11 用户拆占位令；甲案 2026-11-02「同构占位高度恒定」整体退役）**：滚动容器内**随生命周期出现的行组**（快捷栏/统计行/同类流式 chrome）缺席期**整个不在**——不放假占位（空占位行夹在正文与实时统计之间 = 用户目视的「掺了个站位」，2026-11-11 实测否决）；到场走**入场动画**（`AnimatedVisibility(expandVertically(expandFrom = Top) + fadeIn)` ~220ms——增量摊进第 3 条每帧预算），消失一律 shrink+fade 缓收（rikkahub 同款语义参考：loading 期操作行整个隐藏、结束滑入）。**配套硬条件（2026-11-11 复裁定）：竖序恒定 = 正文 → 交付栏 → 快捷栏 → 统计栏（最底）——隐藏只是显隐，顺序永不因状态变**（首版曾把统计行挪到正文下、快捷栏挪到最底，被用户驳回：「人家虽然隐藏了，但最终顺序没变」）；生长永远落在气泡底边，增量由跟随钉底接住。**等待转圈 = ghost 悬挂层（2026-11-11 用户令「它本来就站在空白地方，不要补」）**：零布局高度画在末条气泡底边之下的空白带（自写 `Modifier.layout` 上报 0 高、place 下移自身高度）——出现/消失零高度变化 ⇒ 永不触发钉底补偿、内容永不被它顶起；挂在 item 上随内容滚动，viewport 裁剪照常。旧病根（收尾 B<A 偏差实测）：行组缺席 0 高、到场一帧长高 ~50dp，若生长落在底部跟随停火之后，列表停旧 max、底边被推低、残差 >带宽 还亮回底 FAB——占位换装是当时的解，2026-11-11 起以「入场动画 + 最底生长 + 转圈 ghost」替代；正解 = 正向布局 + 跟随钉底（2026-11-09 弃 reverseLayout 重写，见 ChangeLogs 同日条目与滚动全账 §14）。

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

**跟随是持续意图，几何只说明需要补多少**：主列表使用正向布局与 `Following / Detached` 两态。用户真实滑离超过 24dp、手动展开预计越带、明确进入阅读、历史窗口和 Home 恢复保护可以脱离；正文、思考、工具、图片、公式、富内容快照、宽度重排和 IME 造成的布局变化都不能自行取消跟随。普通前台 Following 持续有效，不以 `generating`、writer 数量或 600ms 静默作许可截止。几何回到 12dp 内只允许恢复未被显式读位保护的跟随。

**一个控制器拥有滚动许可和执行**：`MessageScrollController` 统一新块落位、连续增长、发送和 FAB 回底；`MessageFollowEffect` 同时观察布局与许可变化，暂时忙滚、触摸、展开动画和批量接页只让位，恢复后重试。真实历史窗口与尚未交付完的尾页分别处理；显式回底覆盖之前的读位意图，等真实尾页可用后执行，不把当前批次末行当消息末尾。详情展开状态归组件保存，不能再次否决已恢复的跟随。

**意图判定必须有真实输入来源与列表位移两项证据**：触摸先让位；拖动、惯性、滚轮、翻页键和无障碍滚动共用输入入口，列表确实移动后才改变跟随。Compose 的 `NestedScrollSource.UserInput` 也用于程序 BringIntoView，不能单凭标签判断。触边未位移的真实输入可触发分页，程序滚动不能冒充分页意图。阅读事件只由真实点击/聚焦/打开触发，关闭和恢复展开不重发。Home 使用明确源检查点与实际交付回执，不按增量大小猜来源。详见 `design/docs/渲染/滚动与跟随实现全账.md` §14。

**滚动执行约束**：脱离时保持正向列表的读位锚点，跟随时按真实末项相对锚线（视口底 − 底 contentPadding）的探出量补滚；真实末项离屏是待追回的几何状态，不是用户离底证据。禁止 `reverseLayout`、逐帧重吸和 `requestScrollToItem` 一类 fire-and-forget 指令；首帧用初始位置就位，稳定 key 保住历史阅读位置。手动展开按下一条的一次事务处理，不能与自动增长混判。

**参照姿势（2026-10-14 二次核实）**：内容块**无任何首现入场动画**——首 chunk 按自然小尺寸（一行 + 边距）直接出现，此后增量由各容器 `animateContentSize` 补间；助手消息项从发送起就在列表（空 parts 占位 ≈0 高，`isEmptyUIMessage` 门）；操作行出现/消失才用 `AnimatedVisibility(slideIn+fadeIn)`。流畅的本质是「让暴增不出现」，不是「把暴增解掉」。代价照记：一切高度变化 ~300ms 迟到、多层嵌套动画债、内部 `animateScrollTo` 尾钉有取消重启隐患（勿抄）。

**手动展开过程折叠**。点击记录真实尾距；初次呈现必须等首批异步内容就绪，不能把 JSON/Diff 占位或图片未知尺寸当成完整展开高度。测量阶段只记录几何，测量外一次判断完整增量：超出 24dp 保住读位，带内保留 Following 并在动画完成后接续。等待可由新的阅读、手势、回底或发送覆盖；后续自动更新不加入旧事务。禁止在测量回调里反写此前组合读取的跟随状态。

#### 3.9.1 流式内容来源与恢复

**先判断内容来源，再决定是否入场。** 任务在运行、组件初次组合、列表复入视口、首次收到快照和正文刚在前台生成是不同的事实。运行时与页面状态的归属见 [架构 §3.1.1](architecture.md#311-任务页面与呈现的生命周期)。

| 来源 | 首帧行为 | 后续行为 |
|---|---|---|
| 当前前台观察期间，空槽收到可确认的实时新内容 | 按自然字号落位，可保留原画面一帧。贴底时，新块与末条底边在同一次实际测量中就位。 | 按实时增量续写，同一块只允许一次入场。 |
| 同一可见正文、思考或工具块追加 | 保留该块身份、已有文字和阅读位置。 | 追加内容及其高度归原容器管理。块的入场动画只触发于符合条件的新块。 |
| 返回前台、切会话返回、组件重挂或列表复入后收到已存在内容 | 先接入最新快照，恢复正常字号、已有排版和读位。即使内容从未上屏，也按快照恢复。 | 只对恢复基线之后、确认属于本次前台观察的实时增量应用流式增长。 |
| 后台已完成、已取消或已失败 | 采用收到的任务状态和对应可显示内容。 | 终态准备期间维持已显示内容，沿终态接替交付。 |

- 入场资格由页面投影和统一的渲染入口传给组件。使用已有会话、回复、块身份与前台观察基线。列表索引、文本长度、短时间间隔、组件的 `remember` / `rememberSaveable` 和 `generating` 都不能单独证明来源。没有实时增量证据时，按快照接入。
- 中断中的入场在恢复时从当前内容与几何重新建立展示基线。挂起期间累计的高度不承接成待播放动画。恢复快照和恢复读位使用同一次布局交接。主 Chat 从 Home 返回同一会话时，离场前贴底和离底都恢复实际阅读行。首屏已就绪的正文按快照显示。新增内容使原位离开跟随带时，保住读位，用户回底后恢复跟随。其余恢复入口沿用各自的贴底与读位约定。单帧增长预算用于连续可见的实时增长。
- 真正的切换提交只发生一次。在新展示就绪前保留已有可读内容和有效读位，富内容缺席时沿用相应占位或降级协议。完成接替和收起行为继续走 §3.9 的高度纪律。
- 主 Chat 按阅读意图处理追加。发送行进入尾部窗口后回底；普通前台 Following 持续接续大段追加，历史阅读保持位置。Home 离场保存读位，返回前捕获源检查点，包含尚未向 UI 发布的内容；恢复目标实际呈现后一次判断跟随带。返回后的新实时更新按来源识别，大小和延迟不能改变其身份。
- 同批前台新块合并落位。起步时保持旧几何，交付时在当前滚动事务中量出实际末项底边。手势、离底读位和手动展开仍使用各自的跟随判定。

#### 3.9.2 布局动画、过渡和文字绘制的使用界限

| 机制 | 使用条件 | 约束 |
|---|---|---|
| 流式新块落位 | 已验证为本次前台新增的可显示块 | 从该块的自然尺寸开始。长快照、历史块和已创建过的槽走 §3.9.1 的恢复契约。 |
| `animateContentSize` | 已存在的内容容器发生实际尺寸增减 | 动画放在拥有形状的 Surface 内侧。字体按正常字号与基线排版，动画调整布局，文字绘制保留自然比例。 |
| `AnimatedVisibility` 或透明过渡 | 工具按钮、统计等生命周期行组，或用户显式展开与关闭 | 过渡归当前槽位负责，显隐状态和可读内容一起交接。实时追加和快照恢复禁用整块裁剪揭幕。用户主动展开遵守该折叠组件的容器约束。 |
| `graphicsLayer` 与 `placeRelativeWithLayer` | 需要隔离稳定内容的显示列表，或动画只变动位置等绘制属性 | 稳定块的层保持身份，包括同一气泡正文更新时已经完成的思考。只为实测的绘制热点加隔离，测首绘、复用和资源回收。 |
| `drawWithCache` | 画刷、路径、Shader 等对象可以按尺寸与依赖复用 | 缓存对象构建，用显示列表隔离解决文字重录制。缓存随颜色、尺寸、布局方向和所读状态正确失效。 |

- 文字可见时沿原字号、行距和基线绘制。禁止用 `scaleX/scaleY` 或将整段内容缩放到当前已交付高度来实现入场。容器增长使用内容增量或布局尺寸，持续时间不能由完整文本高度除以固定步长来决定。
- 同一入口管理一次尺寸过渡。父层和内容层各自的任务必须清楚，避免同时对同一次增量做尺寸动画、缩字和补滚。跟随侧的职责是接住布局已提交的合法变化及恢复读位。

#### 3.9.3 流式内容的解析、排版和绘制

1. 网络 chunk 维持传输顺序。UI 可合并更新并读取最新快照。Markdown、公式和工具数据按各自语义边界处理，软换行、CRLF、双向文本和复制原文须一致。文本块大小与网络 chunk 边界独立。
2. 长文本使用已稳定前缀与活动尾段。冻结边界按实际段落或上下文已够的折行确定，正文与思考分别维护各自的解析和排版结果。涉及定义、未闭合标记等能改变前文的结构时，重算受影响的范围。
3. 排版复用与绘制复用分别验证。稳定文本的放置或同气泡的其他内容失效时，优先复用其显示列表。宽度、字号、方向、着色或选区改变时，按被影响的块更新。切到正文后检查已完成思考的绘制成本。
4. 测量与滚动增强前先核对自然宽高、基线、读位和最新内容身份。需要改变布局树时，以首帧几何、跨块选择与最终文本一致性验证用户可读内容。验证方法见 [测量与归因](ops.md#65-流式与生命周期问题的测量与归因)。

### 3.10 键盘瞬态滚动纪律（IME 动窗物理，2026-10-14 九轮收官正典）

> 键盘开/收 = 「列表锚线（viewportEnd − bottom contentPadding）随 IME inset 平移」的瞬态。正文底边必须**全程贴锚线走**——本节是该瞬态滚动补偿的正典（九轮根因链终态，GeoProbe geoIME1~9 帧证链）。
> **适用面（2026-11-09 修订）**：主聊天列表已改**正向布局 + 跟随钉底**（弃 reverseLayout）——键盘起落缩视口 ⇒ 锚线随之上移 ⇒ 探出量增长 ⇒ 钉底效应同一口补滚到底边贴新锚线，**聊天列表侧不再需要独立 IME 差值补偿效应**，本节四条降级为「顶锚滚动容器遇 IME」的通例（仍适用于任何自建补偿的场景）；insets 布局管线（`imePadding` / Scaffold 骨架 / CursorFollowTextField 协议）不受影响。新结构下的键盘行为属真机验收项。

**四条铁律**：

1. **动窗前馈独占、反馈环静默**：IME 动画期由 ImeDelta 前馈专线补偿（effects 收集器逐 inset 步 send，导演串行落地，`imeScrolling` 敌我豁免防观察器饿死）；观察器 ①②④ 持火（`imeHoldFire` = imeMoving ∧ imeClosing）、③ 静默（imeMoving）——反馈环在动窗打架 = 双驱动闪烁（geoIME4：① 被自家滚动饿死、增长欠账 +329px，150ms 窗末 ③ 重入瞬时 Pin 单帧 slam）。
2. **关窗下扎钳锚线（九轮之根）**：补偿按**原始 inset 即时**落地，布局锚线（contentPadding 收缩→测量）**迟 1~3 帧**——不钳则正文速度 = 锚线 + 补偿 > 键盘（geoIME8 帧证：快关哨底比键盘多扎 356px、伸进输入栏玻璃底下、收口 Trim 拽回 = 用户口中的「冲撞 + 回弹」；换向/起步/尾段三触发面同源，**静态关窗也中**——叠加项不是流式增长而是布局滞后）。钳法：下扎增量每帧钳到**同帧 layoutInfo** 的「末项底边到锚线（viewportEndOffset − afterContentPadding）上方余量」，余量尽则零——锚线未到的量不预付。钳后正文与锚线锁步（落后键盘 1~2 帧，与开窗方向**对称**）；尾段 inset 低于导航栏阈值部分布局不消费，钳位天然不付。
3. **开窗不钳（追锚物理）**：锚线先升、补偿后到，慢半拍收敛 = 方向安全的滞后，保持原样。本项目 raw inset 前馈 + 关窗钳位，刚性与残差同级。流式增长走 ImeGrowth 相对专线（长了多少即时多滚多少，正向有空间不钳、无掐 Trim 特权）。
4. **静止后一次性修剪**：动窗静默 ≥24ms 按实测越线条件发 Trim（animateScrollBy 50ms 摊开，每窗至多一发 latch，≥2px 才发）；动窗本体 150ms 静默收口。**禁止瞬时 Pin 收口**（旧「关沿闪一帧」事故，geoIME1/3——收起钳位不对称留缝被一帧砸平）。钳位后残差 ≈0，Trim 几乎不再触发，降级为兜底。

**取证面**：FrameGeometryProbe 全家（**采集闸 = 全局 ProbeGate**（2026-10-16 旧 GEO_ON 折叠并入，全仓唯一开关、默认关；发射层 = app 壳按关态 MineLog.silence 静默全部取证标签——logcat 与 mine.log 同步安静）= 采集/采样/落盘全静默、运行时 ≈0；翻 true 重编译即唤醒）。键盘窗 64 帧全列：越线 / 哨底（正文物理底边根坐标）/ 栏域（输入气泡 top/h/底 ≈ 键盘顶缘）/ 锚线 / 活 PD / pin/imeD/imeS 时刻——「正文 vs 键盘 vs 锚线」三方逐帧对拍即在此。⚠ 布尔武装键的坑（已修）：窗口结束置假与下一动武装落同一帧间隙时重组观测不到、LaunchedEffect 不重启 = 紧跟的关窗整段漏采——武装键必须用**单调递增 id**。

---

### 3.11 毛玻璃（haze）跨窗采样（技术事实注；「窗口层禁玻璃」禁令已于 2026-11-08 退役）

**这是 haze 库的客观行为记录，不是本仓立法**：

- 采样源挂主窗口背景层（聊天页 `AssistantBackground`），判据 = `glassBlur && hazeState != null`；独立窗口（Dialog / Popup / ModalBottomSheet）内 haze 走 `HazePositionStrategy.Screen` 降级——模糊出的是「窗后那层背景」而非「卡身后那层」= 观感错位；窗口尺寸/内容变化还会逐帧全价重模糊。
- 做窗口层玻璃前须先解决跨窗采样语义（源与效果同窗、或显式声明屏幕坐标采样）。
- 现行配方（可随材质系统重裁，非约束）：窗口表面走恒颗粒槽（`dialogGrainSlot` / `foldedBoxDialog`）；窗口内渲染既有内容组件时喂 `glassBlur = false` + `hazeState = null` 的局部 config ⇒ 下游自动落颗粒包；聊天页输入栏周边小面积锚定菜单走跨窗采样（`composer` 槽 + 传入 `hazeState`）。

---

### 3.12 浮层语义：锚点菜单唯一收口 `AppPopover`（2026-11-13 用户立法；全局）

- **语义铁律（用户原话）**：**点一次没弹出来就弹出来，已经弹着再点一次就是收回去**。任何「永远只弹不收」的触发点都算违规。
- **实现口径**：锚点菜单只准走公共件 `AppPopover`（`client/designsystem/component/AppPopover.kt`），它一次给四件事：
  1. **toggle**：状态 = `AppPopoverState`（`toggle()` / `open()` / `dismiss()`）；触发点写 `onClick = state::toggle`，**禁止**写 `xxx = true`（「只开不收」事故的根因就是这个赋值）；
  2. **无焦点**：浮层 `PopupProperties(focusable = false)`——不抢窗口焦点、不收键盘、不断焦点链（全局口径）；
  3. **拦截层**：开着时铺一层全屏透明 Popup 接住点按（点它 = 收）⇒「二次点锚点 = 收」「点外部 = 收」同时成立，且**不穿透**到底层控件；
  4. **返回键归属**：收口件自己注册 `BackHandler`，宿主不再逐处手补（否则返回会直接 pop 页面）。
- **为什么拦截层不可省**：无焦点窗口收不到 `ACTION_OUTSIDE`，**Popup 的 `onDismissRequest` 在 focusless 下不触发**（`FocuslessScrimDialog` 同款实证）。只把 `expanded` 改成取反，会撞上「外部点击 dismiss 与穿透点击同帧双触发 ⇒ 收了又弹」，比原来更糟。
- **三类浮层，焦点策略别一刀切**：① **锚点菜单** = 无焦点 + 拦截层（`AppPopover`）；② **输入对话框**（`AlertDialog` / `TextInputDialog` 等 40+ 处）= 保持可聚焦——它们的「抢焦点」就是功能本身（要拿键盘，剥掉等于打不了字）；③ **页级浮窗**（思考档位 / 后台中心二级窗）= `FocuslessScrimDialog`（无焦点 + 遮罩）。**表单下拉**（`ExposedDropdownMenuBox`）由 Material 自管开合，不在此列。
- **锚点唯一**：菜单锚点 = `DropdownMenu` 的宿主节点；想拿整行当锚点会把菜单下移一整行（`DrawerSessionRow` 的 0 尺寸 wrapper 注释即此）。
- **单个布局根节点**：`AppPopover` 把透明拦截层和锚点放在同一个 `Box` 内。Android Compose 的 `Popup` 会在宿主生成零尺寸节点，放到外部 `Row` 时仍会多占一份子项间距。
- **机械闸门**：`./gradlew popoverGate`——`app/`、`feature/`、`client/`、`platform/`、`core/` 任一文件出现 `DropdownMenu(` 必须同文件出现 `AppPopover`（`client/designsystem/component/` 豁免），否则**构建失败**；已并入 `qualityCheck`。
- **已知取舍**：整段手势归拦截层窗口（点按与拖动都不落到背后）⇒ 浮层开着时底层既不可滚也不会被误触，与 `FocuslessScrimDialog` 同口径；这是标准菜单语义，不算副作用。

**跨应用桌宠**使用 `WindowManager` 的局部窗口。宠物窗口接收窗口外点按以关闭菜单，当前 App 正常处理该次点按。半轮盘和任务卡保持无焦点，只有输入窗接入 IME。应用内锚点菜单继续走 `AppPopover`。

---

### 3.15 文字颜色语义层门禁（2026-11-06 #74 P2 落地立规；方案与角色派生 → design/功能/文字颜色语义层/方案.md）

- **文字颜色只准三个入口**：`MaterialTheme.textColors.*`（8 角色闭集，`client/designsystem/theme/TextColors.kt` 唯一派生口）／容器相对 `on*Container`（在对应容器内）／缺省继承 `LocalContentColor`。**`Text` 的 `color=` 直接读 `MaterialTheme.colorScheme.*` 即违规**（背景/描边/图标 tint 不受限，仍走 colorScheme）。
- **角色闭集 = 8 个**（primary/secondary/tertiary/disabled/link/danger/success/warning），**新增角色 = 设计决策**，禁止按组件随手加；alpha 收在角色内（disabled=38%），调用点禁止对文字色 `.copy(alpha=)`（装饰性发光/遮罩例外）。
- **自查命令**：`Select-String -Path (gci -Recurse -Filter *.kt | ? FullName -notmatch '\\build\\').FullName -Pattern 'color\s*=\s*MaterialTheme\.colorScheme\.'`——命中即违规（`on*Container` 与 `tint=`/`containerColor=` 不在违规面）。
- **存量豁免（P3 清偿前合法）**：`outline/outlineVariant` 当文字 14 处、别名与多行条件表达式约 20 处（分家台账 T3 清偿）；`on*Container` 永久合法。

---

## 4. 页面骨架铁律（设置/编辑类页面只准套公共骨架）

**工具配置职责**：工具开关页只管理工具组常驻状态。生图模型、知识库、工作区等资源引用以及挂载相关选项统一由对应作用域的「绑定」页管理。

- 设置/编辑类页面只准套公共骨架：整页单滚动用 `SettingsPage`，固定页签+页签内滚用 `SettingsTabsPage`；**禁止页面手搭 Scaffold**。**收编史（勿再回退）**：`LogcatScreen`、`McpServerDetailScreen` 曾手搭 Scaffold/顶栏/导航栏，2026-10-25 已收编进公共骨架——前者原借口「骨架自带 verticalScroll 不适用终端列表」在 `contentScrollable = false` 落地后即不成立；后者是 `SettingsTabsPage` 的完整重复实现（Scaffold + TopAppBar + NavigationBar 三重自建）。**判定口径：Screen 里出现 `Scaffold(` / `TopAppBar(` / `NavigationBar(` 即违规**（全屏沉浸页如 Chat，以及根级页 Home/设置主页除外——它们没有返回顶栏语义，见下条）。
- **不受 `SettingsPage` 骨架约束的页面（自建合理，非欠账）**：① 全屏沉浸页 —— `ChatScreen`（聊天主界面，自带毛玻璃背景 + 悬浮顶栏 + 输入栏；子代理入口直接复用同一页，仅会话作用域不同）与 `HomeScreen` 外层页签容器（`HorizontalPager` + 悬浮真实底栏）；② **Home 家族 4 个顶层页签**（`HomeDashboard` / `PetsScreen` / `CreationLibraryScreen` / `SettingsScreen`）——统一收口至无返回钮公共骨架 `TopLevelPage`（`client/designsystem/component/TopLevelPage.kt`，不覆盖外层 `HomeScreen` 底色与 `LocalTopLevelGlassBackdrop`，同时适配简洁/进阶双模式与滚动/瀑布流/居中容器）；③ **经 `component/` 间接套骨架的薄壳页**（Screen 自身不出现骨架调用，属正常分层）—— `PresetScreen`（→ 列表内容）、通用模型/图片生成/ASR/TTS 配置列表（→ `ProviderHubScreen` 统一套骨架）、`PresetDetailScreen`/`ProviderDetailScreen`/`WorkEnvDetailScreen`（→ `XxxDetailContent`）、`DataManageScreen`（→ `DataManageContent`）、记忆三级 `MemoryScreen`/`AssistantMemoryScreen`/`SessionMemoryScreen`（→ `MemoryContent`）。**判定时勿只看 Screen 文件本身**——间接消费是合法形态。
- `SettingsPage` 参数面：`contentScrollable`（false = 内容区不套 verticalScroll、Column 高度有界；列表页/空态双轴居中/自持 LazyColumn 页用，详见 §3.8）、`bottomBar`（可选底栏槽）。折叠联动不受影响——nestedScroll 连接恒在骨架上，子级滚动位移照样冒泡收顶栏。**两骨架一律没有 `snackbarHost` 槽**（见 `design/docs/提示条实现.md`）——页面不得自挂提示条宿主，也不再因此手搭 Scaffold。
- `SettingsTabsPage` 参数面同款（`bottomBarLeading` / `bottomBarTrailing` / `content(animatedTab)` 三项 + **页签形态恒为翻页器（2026-10-31 统一：`swipeable` 与 `contentTransition` 两参数已删、`AnimatedContent` 分支整段退役）**——`HorizontalPager` 横拖跟手/物理吸附、点药丸 = 同一位置被动画送过去、**视口高度恒定**、每页各自独立竖滚；**唯一位置 = `pagerState`（`currentPage + currentPageOffsetFraction`）**（2026-10-31 重写：内容与药丸**同读这一个量** ⇒ 不存在「等落定才动」，也不存在两段动画交接。旧「拖动双通道 `progress` 插值 / 点击弹簧」已整体删除——那套在落定瞬间会掉回上一页基线再跑一遍 = 用户报的「到站后又瞬移回去」）：点药丸 = 给**同一位置**下达移动任务（`animateScrollToPage`）；横拖页面、**横拖气泡本体**（骨架给药丸 `Modifier.draggable` 回调：手指位移 ÷ 格距 = 位置增量，**拖滑块语义——向右 = 前进**，松手按「就近 + 甩动」吸附）= 直接写位置，上下两个写入口一一对应；指示器形态 = **elastic 拉伸**（`SegmentTabMath.indicatorSpan`：以线性位置为中心对称张开，张开量 `δ(u) = decelerate(u) − u`，中途峰值 ≈ 一格+41% 格距、到站收回整格 ⇒ 拖动/点击/拖药丸三种输入同一套；方向用 `[-1,1]` 连续权重 `rememberTabDirection` 混合，换向不跳），拖动/点击同一套身体感；**窗口起点 = `segmentWindowStartContinuous`（同一位置的连续推导，字条与指示器同一时钟）**——旧「整数窗口 + 260ms 补间」已删（那套跨半格闪一格）；`selectedTab` 仍是**语义**事实源（内容页 + 无障碍选中态），**回写只认手势造成的落定**（`SwipeTabSync`；药丸点击作废悬挂手势 ⇒ 程序化翻页的过路落定静默，2026-10-27 修「快速连点卡手」）；beyondViewportPageCount=1 预组合相邻页；**手势红线改为运行时规则**——键盘在场（IME inset > 0）骨架自动关横拖（`userScrollEnabled = false`，药丸拖动同一闸），框内竖滚让给输入框，**不再有「哪一页能滑」的页级台账**（原「含 CursorFollowTextField 的页面禁用」开关已删））** 等），**同样没有 `snackbarHost` 槽**：提示条调用显式提供 `Success` 或 `Error`，宿主在 app 根层（`design/docs/提示条实现.md`）。
- **页签条 = 底部悬浮药丸（2026-10-07 批一底部化 + 同日悬浮/宽度/人因学三轮修正，用户拍板）**：`SettingsTabsPage` 的 `tabs`/`selectedTab`/`onTabSelect` 是骨架参数，页签条由骨架渲染为**悬浮覆盖层**（content 全高，`SegmentTabRow` 药丸浮于内容之上 + 投影，内容从条底下穿过——世界书悬浮「添加条目」按钮同款语义）——**调用方 content 里禁止自放页签条**；tabs 传 null = 单页形态（世界书详情同款借用）。**宽度动态撑开（禁止写死）**：左右各留 `pageSideInset` 屏幕边距，药丸在范围内 `fillMaxWidth` 撑满、分段 `weight(1f)` 等分（纯 wrap 随文字 =「小虫」被用户否决；wrap 模式残留 `fillMaxSize` 曾致首段吃满全宽、余段推出屏——悬浮 wrap 结构里子项禁用无约束 fillMaxSize）。**人因学位置/尺寸**：底边距 `segmentTabBottomMargin` 28dp（12dp 贴底被用户判「太低」——落拇指遮挡区 + 周边视野边缘 + 悬浮感不成立）；段高 36 / 容器 44dp（iOS HIG 触控甜区）；分段 Surface 需 `LocalMinimumInteractiveComponentEnforcement=false`（否则 M3 48dp 最小触达把布局撑虚胖）。**键盘沉降内置**：键盘弹出悬浮条沉降隐藏、收起浮回（IME inset 快照态驱动），页面零代码。**宿主滚动容器底部避让规约：各 tab 的列表/表单滚动容器 bottom = `Dimens.segmentTabClearance`**（108dp，内容可穿、静止时最后内容露在条上方；世界书悬浮「添加条目」按钮仍用 `fabClearance`=88，两 token 分工）。选中段 = `surfaceBright` 浮起胶囊（原 primaryContainer 品牌蓝「太重」同日收敛；再早「选中段与容器同色」缺陷批一修复）。**骨架无左右框（2026-11-13 用户裁定「组件自带间距，骨架不套框」；`horizontalPadding` 参数已删）**：骨架只出上（顶栏）/下（页签条避让）两向，content 左右**全出血**；水平边距一律由**页面内容自管**——需要留白的在滚动容器**外侧**静态收 `pageSideInset`（先 padding 后 verticalScroll/LazyColumn），全出血内容（流程图画布等）不补；与独立页共用的列表体（工具集合/提示注入聚合页）由聚合页在 content 外层统一收口，防与 `SettingsPage` 的框叠成双层。裁剪只负责「不画到屏外」，禁止再借它制造内容边界。
- **页签内容数据必须「按页签可寻址」（2026-10-25 用户逐帧取证，铁律）**：`SettingsTabsPage` 的 `content` 回调入参 `animatedTab` = **该副本自己的页签字号**（离场副本拿旧值、进场副本拿新值），`Slide` 转场靠两份副本各自渲染自己的那一份才能拼成「一张连续胶片」。**页面读全局「当前页签」投影（如 `viewModel.tab` / `uiState.tab` 单值派生的唯一列表）即违规**——点击瞬间该投影已切到新值，两份副本同时重组、离场页被换成新页签数据：左→右时内容原地蒸发、右→左时内容原地冒出，然后才滑一段空动画（与手机翻屏「两页无缝衔接」的根本差别，用户 2026-10-25 逐帧指出）。正确形态 = **VM 暴露按栏/按页签可寻址的多份数据（Map<Key, List<T>>）**，页面在 content 内用 `animatedTab` 取自己那一份；单栏为空是合法独立态（空态页跟着一起滑），不得回落到另一栏。**同病自查清单**：`content(as animatedTab)` 里出现 `selectedTab`/`tab` 派生数据、或 VM 只给单一「当前页签」流 = 违规。无此病参照 = `HomeScreen`（`when (tab)` 按入参分发，两页各自独立，2026-10-25 核）。
- **硬约束：公共页面骨架必须消费 IME inset（imePadding 内置在骨架里）**——这是 `CursorFollowTextField` 外层顶起（bringIntoView）协议的物理前提；material3 `Scaffold` 的 innerPadding 不含 IME（`ScaffoldDefaults.contentWindowInsets` = systemBars，反编译已证实），骨架不消费键盘 inset 则视口永不压缩、顶起永远空转（历史缺陷：四页手搭骨架全漏 imePadding，键盘盖住多行输入框）。
- 默认「品牌蓝」主题色板在 `client/designsystem/theme/preset/BrandPreset.kt`（primary `#1F6FEB`、primaryContainer `#D9E2FF`、surfaceContainerLow `#F3F4F9`、surfaceContainerHigh `#E6E8EF`、onSurfaceVariant `#44464F`…），按槽位一一对位即可。
