# MineChat UI 开发规范（权威详版）

> 本文件 = UI 组件放置 / 文件命名 / UI 层开发规范的**唯一权威详版**（原根 CLAUDE.md §5 + §6 + §7 拆出，2026-09-22）。
> 根 `CLAUDE.md` 只留铁律摘要；新增或修改 UI / 页面 / 组件 / 路由 / 图标 / 尺寸前先读本文件。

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
2. viewport 统一 **24×24**、default 统一 **`Dimens.iconMedium`（24dp）**，保持 1:1，避免 MR 那种 16/24 混用。
3. 实际大小一律在嵌入处显式 `Modifier.size(...)` 写，不依赖 defaultWidth 兜底。
4. 图标里填 `Color.Black` 即可，`Icon()` 会用 `tint` 覆盖成主题色（跟随明暗）。
5. 加新图标 = 建一个 `Ic_页面_作用.kt` + 在 `AppIcons` 加一行；图标**只走自绘**，不引入第三方图标库（`huge-icons` / `material-icons-extended` 已移除）。品牌 logo 例外，走 SVG 资产（见 `design/claude/ops.md` §1.4）。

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

---

## 4. MR 参考边界（页面脱钩，仅数据处理逻辑 + 配色可参考）

- 参考项目 **MR（`D:\Mine\MR`）**只允许参考两类东西：① **数据处理逻辑**（SillyTavern 兼容语义：字段含义、导入导出、提示词拼装顺序等）；② **配色**——拿不准的颜色（色值、色槽、明暗、tint、logo 用色）先翻 MR 对应实现，**照搬，不要自己猜**。除此之外（页面骨架、交互机制、滚动/键盘策略）**一律自建，不对齐 MR**——MR 自身有缺陷（键盘 inset 手写散落 20+ 处、同类页面骨架拓扑不统一），未明说要参考的就不能去参考。
- 设置/编辑类页面只准套公共骨架：整页单滚动用 `SettingsPage`，固定页签+页签内滚用 `SettingsTabsPage`；**禁止页面手搭 Scaffold**。
- `SettingsPage` 参数面（2026-10-02 扩展）：`snackbarHost`（零参 lambda 直传 Scaffold 同名槽，页面自持 `AppSnackbarState`、槽内写 `{ AppSnackbarHost(snackbarState) }`——需要 snackbar 的页**不再因此手搭 Scaffold**）、`contentScrollable`（false = 内容区不套 verticalScroll、Column 高度有界；列表页/空态双轴居中/自持 LazyColumn 页用，详见 §3.8）。折叠联动不受影响——nestedScroll 连接恒在骨架上，子级滚动位移照样冒泡收顶栏。
- `SettingsTabsPage` 同款 `snackbarHost` 扩展（2026-10-04，工作环境详情页首用）：语义与 `SettingsPage` 版完全一致，纯增量默认空 lambda，既有五消费页零改动。
- **页签条 = 底部悬浮药丸（2026-10-07 批一底部化 + 同日悬浮/宽度/人因学三轮修正，用户拍板）**：`SettingsTabsPage` 的 `tabs`/`selectedTab`/`onTabSelect` 是骨架参数，页签条由骨架渲染为**悬浮覆盖层**（content 全高，`SegmentTabRow` 药丸浮于内容之上 + 投影，内容从条底下穿过——世界书悬浮「添加条目」按钮同款语义）——**调用方 content 里禁止自放页签条**；tabs 传 null = 单页形态（世界书详情同款借用）。**宽度动态撑开（禁止写死）**：左右各留 `pageSideInset` 屏幕边距，药丸在范围内 `fillMaxWidth` 撑满、分段 `weight(1f)` 等分（纯 wrap 随文字 =「小虫」被用户否决；wrap 模式残留 `fillMaxSize` 曾致首段吃满全宽、余段推出屏——悬浮 wrap 结构里子项禁用无约束 fillMaxSize）。**人因学位置/尺寸**：底边距 `segmentTabBottomMargin` 28dp（12dp 贴底被用户判「太低」——落拇指遮挡区 + 周边视野边缘 + 悬浮感不成立）；段高 36 / 容器 44dp（iOS HIG 触控甜区）；分段 Surface 需 `LocalMinimumInteractiveComponentEnforcement=false`（否则 M3 48dp 最小触达把布局撑虚胖）。**键盘沉降内置**：键盘弹出悬浮条沉降隐藏、收起浮回（IME inset 快照态驱动），页面零代码。**宿主滚动容器底部避让规约：各 tab 的列表/表单滚动容器 bottom = `Dimens.segmentTabClearance`**（108dp，内容可穿、静止时最后内容露在条上方；世界书悬浮「添加条目」按钮仍用 `fabClearance`=88，两 token 分工）。选中段 = `surfaceBright` 浮起胶囊（原 primaryContainer 品牌蓝「太重」同日收敛；再早「选中段与容器同色」缺陷批一修复）。
- **硬约束：公共页面骨架必须消费 IME inset（imePadding 内置在骨架里）**——这是 `CursorFollowTextField` 外层顶起（bringIntoView）协议的物理前提；material3 `Scaffold` 的 innerPadding 不含 IME（`ScaffoldDefaults.contentWindowInsets` = systemBars，反编译已证实），骨架不消费键盘 inset 则视口永不压缩、顶起永远空转（历史缺陷：四页手搭骨架全漏 imePadding，键盘盖住多行输入框）。
- 默认「品牌蓝」主题色板在 `core/designsystem/theme/preset/BrandPreset.kt`（primary `#1F6FEB`、primaryContainer `#D9E2FF`、surfaceContainerLow `#F3F4F9`、surfaceContainerHigh `#E6E8EF`、onSurfaceVariant `#44464F`…），与 MR 槽位一一对位即可。
