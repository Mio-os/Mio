# UI 开发规范（跨端通用 + Android Compose）

> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：Android 与 Desktop/Web 客户端界面规范

> **视觉设计主权与冻结原则**：Mio 的视觉风格、控件紧凑比例与页面布局由用户自行设计把控。**未经用户明确要求改外观，严禁擅自修改现有控件尺寸、间距、圆角、配色与布局结构，严禁调用外部第三方 UI 设计技能或套用通用无障碍尺寸（如强制 44px/48dp、极端字号折行）去改造既有界面**。桌面端架构门禁见 [desktop/AGENTS.md](../../desktop/AGENTS.md)，Android 业务模块边界见 [feature/AGENTS.md](../../feature/AGENTS.md)。

---

## 1. 跨端通用规则

1. **三端业务共集与双能力表**：每套客户端实现完整业务功能，按当前所连节点 `/api/v1/info` 的 `nodeCapabilities` 动态展示或隐藏业务入口，不按客户端自身设备写死阉割；托盘、桌宠、窗口栏、流体云等宿主特性只读本机 `shellCapabilities`。
2. **简洁文案与统一空态**：空列表、空卡片默认统一显示「暂无」，不塞冗长的教学说明或假示例数据。
3. **完整呈现可用能力**：界面如实反映当前节点上报的能力与运行状态，不因主观预设用户容易混淆而隐藏可用入口或叠加冗余拦截弹层。
4. **主聊天时间线约束**：
   - **正向列表**：消息与展开块统一向下生长，严禁设置 `reverseLayout = true`。
   - **回合级聚合与极简拍平积木行**：同一回合内的连续助手输出共用单个头像。Android 将主列表拍平为原生 `LazyColumn` 原子行（[ChatTimelineRows.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/ChatTimelineRows.kt)）：独立回合顶栏行（32dp 单层头像 + 名称/时间 + 右侧 `TurnProcessPill` 入口与 `ProcessExecutionSheet` 底抽屉，思考/工具/钩子/回执绝不进正文）、严格按过程分隔拆分的 TG 积木气泡行（严禁将多轮正文合并成单一大泡；中间块四角 `4dp`）、历史长正文按 `MarkdownRenderSegment` 无缝 `openTop`/`openBottom` 拍平切片行（零气泡内二次虚拟化）及独立回合底栏行（`DeliverableBar` + 快捷操作 + 统计）；Desktop 保持单消息行与无框透明折叠行 `ProcessFoldRow`。
   - **滚动读位优先**：优先级为 `不跳不抖 > 保持当前阅读位置 > 贴底跟随 > 精确对齐`。用户上滑阅读或手动展开折叠块后保持读位，不强制瞬跳回底。
5. **组件复用与统一选中态**：
   - 只被 1 个业务模块使用的子组件留在模块内；≥ 2 个模块共用时上提至公共设计系统（Android `:client:designsystem` / Desktop `src/designsystem/` 与 `src/shared/`）。
   - 下拉菜单、浮层与单选列表的高亮选中态双端统一为**「主题色文字 + 行尾对勾」**，不额外套厚底色框。
6. **配置页直达编辑**：详情页本身即可编辑（就地编辑或主从双栏），避免「列表 → 只读详情 → 再跳编辑弹窗/表单」的双重跳转。
7. **三层主题与四层尺寸归属**：
   - 外观由 `StyleKit（骨架尺寸） × SurfacePack（光学材质） × ColorTheme（色板）` 组合生成，严禁硬编码裸色值或留死 CSS 变量。
   - 尺寸先定义后使用（详见 [stylekit-dimension-slots.md](../clients/stylekit-dimension-slots.md)）：① 跨模块随风格联动的 G1~G7 尺寸走风格槽位（Desktop `kits/<id>.css` / Android `MaterialTheme.mio*`）；② 触控下限、安全区与弹层防爆屏 `min()` 走系统护栏（`Dimens`）；③ 单组件专属几何放组件私有常量（CSS `--_xxx` / Kotlin 文件顶层 `private val`）；④ 算法阈值保留为代码常量。
8. **技能页与工具页分界**：技能页只展示 `SKILL.md` 形态的知识与操作包（自定义技能、内置技能、插件附带技能、MCP 远端技能）；内置工具分组（`builtin`）统一在工具页管理，不混入技能列表。

---

## 2. Android Compose 细则

### 2.1 页面结构与导航（Navigation 3）
- 每个页面保持四件套：`XxxScreen.kt`（薄壳：`koinViewModel()` + `collectAsStateWithLifecycle()`）、`XxxUiState.kt`（不可变 `data class`，类体内不放可变 `var`）、`XxxViewModel.kt`（唯一状态更新点 `_uiState.update`）、`component/`。无状态 `XxxScreenContent` 需写 `@Preview`，事件回调统一按 `on + 动词 + 名词` 命名。
- 各 `feature` 模块在 `navigation/<Name>Route.kt` 声明 `@Serializable NavKey`，由 `:app` 汇总；「列表 → 详情」子页必须是独立 `NavKey` 路由，不在单个路由内靠 ViewModel 状态切换整页。

### 2.2 公共骨架与标准控件
- **页面骨架**：设置与编辑页统一套 `SettingsPage` 或 `SettingsTabsPage`（内部 `content(animatedTab)` 必须按 `animatedTab` 分支防串页），除全屏沉浸页和顶层导航壳外不手搭 `Scaffold` / `TopAppBar`。
- **列表、输入与浮层**：
  - 列表卡用 `EntityCard`（只读条目保留一致的三点菜单入口，仅省略删除等写操作）；空态用 `EmptyStateHint`（传 `contentScrollable = items.isNotEmpty()`）；动作菜单用 `EntityActionSheet`。
  - 常规表单用 `EditorTextField`，单行紧凑并排用 `CompactTextField`。
  - 锚点菜单统一用 `AppPopover`（受 `./gradlew popoverGate` 检查）；无焦点弹窗用 `FocuslessScrimDialog` + `AppDialogSurface`。
- **标准设计系统控件、弹窗与底抽屉**：
  - 按钮、开关、滑块与芯片统一使用 `:client:designsystem` 标准原语 `MioButton`、`MioOutlinedButton`、`MioTonalButton`、`MioSwitch`、`MioSlider`、`MioChip`（禁止在业务模块直接调用裸 Material 3 `Button`、`Switch`、`Slider`、`FilterChip`、`Card` 等控件或硬编码具体风格 ID 分支，受 `./gradlew styleSocketGate` 检查）。
  - 确认、删除、单行输入、单选弹窗统一复用 `ConfirmDialog`、`ConfirmDeleteDialog`、`TextInputDialog`、`SingleOptionPickerDialog`、`MioAlertDialog`，不在 `feature/*` 手写裸 `AlertDialog`；弹窗内嵌块用 `AppDialogInsetSurface`（禁用 `surfaceContainerLowest`）。
  - 只读属性详情走 `MioModalBottomSheet` + `SheetDetailSection` / `ReadOnlyFieldRow`（不可拖抽屉顶条用 `InertSheetDragHandle`），禁止底抽屉内再套底抽屉。
- **图标、文字色与玻璃材质**：
  - 图标统一取 `AppIcons.*`，品牌 SVG 放在 `client/designsystem/src/main/assets/icons/{provider,model,tools}/`。
  - `Text` 颜色只用 `MaterialTheme.textColors.*`、`on*Container` 或默认 `LocalContentColor`。
  - 顶栏/底栏覆盖玻璃层时通过 `LocalNavForeground` 与 `LocalInsideGlassSurface` 传递前景色；详情页转场用 `DetailSnapshotSlots` 预存首帧快照防白闪；流式气泡 `animateContentSize` 挂在圆角容器内层列上（详见 [android-appearance-and-platform.md](../clients/android-appearance-and-platform.md) 与 [chat-render-and-playout.md](../clients/chat-render-and-playout.md)）。
