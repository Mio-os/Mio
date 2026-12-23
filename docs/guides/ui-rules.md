# UI 开发规范（跨端通用 + Android Compose）

> **状态**：CANONICAL · **最后核对**：2026-12-23 · **覆盖范围**：Android / Desktop

桌面端专属 23 条架构门禁见 [desktop/AGENTS.md](../../desktop/AGENTS.md)；全端全局视觉与微交互设计语言见 [DESIGN.md](../../DESIGN.md)（仅含全局视觉原则，严禁写入页面 UI 结构）。UI 改动默认交付代码、机器验证与简明验收清单，由用户自行检验；仅在用户明确要求时接管实测。

---

## 1. 全平台通用 UI 铁律

1. **三端 UI 全能力共集**：每套外壳完整实现全部业务页面与交互，严格按当前所连节点 `/api/v1/info` 的 `nodeCapabilities` 自适应显隐，绝不按客户端自身平台写死阉割；壳子专属特性（托盘/桌宠/窗口/流体云）只听本机 `shellCapabilities`。
2. **文案从简，空态默认「暂无」**：不写教学式长文案与示例占位；空列表与空卡片统一展示「暂无」。
3. **主聊天列表两条永久死线**：
   - 永远**正向列表**（回复与折叠向下生长，严禁 `reverseLayout = true`）；
   - 永远**单消息单列表项 + 回合（Turn）级分层聚合**（严禁把单条 `ChatMessage` 拆成外层列表多 item 破坏锚定；同回合多条助手消息按可见切片聚合单头像，Android 将思考/工具/钩子/折入回执上提至回合头右侧 `TurnProcessPill` + `ProcessExecutionSheet` 底抽屉、同回合多段正文气泡按 `CardGroup` 圆角组合、交付物下置 `DeliverableBar`、`Summary` 免气泡壳，Desktop 在气泡内铺无框透明时间线 `ProcessFoldRow`）。
4. **滚动稳定性优先**：优先级为 `页面不跳不抖 > 当前阅读位置不动 > 跟随贴底 > 精确对齐`。禁止一帧砸入大高度增量；用户滑离或手动展开后保住读位，绝不瞬跳回底。
5. **同类组件统一 + 两次法则 + 全局选择态口径**：禁止同语义手搓重复样式；只被 1 个 feature 用留在内部，≥ 2 个 feature 复用时上提公共设计系统（Android `client:designsystem` / Desktop `src/designsystem/` 与 `src/shared/`）。浮层、下拉与单选菜单的高亮选中态统一为「**主题色文字高亮 + 行尾对勾**」，不额外套外层高亮底色框（Android `ModelSelectMenu`/`EntityOptionRow` 与 Desktop `OptionRow`/`Select`/`ModelOptionList` 同源）。
6. **配置页无双编辑入口**：详情页即配置页（就地改或主从双栏改），禁止列表 → 详情 → 再跳第二张重复表单。
7. **三层正交外观与零造假**：双端共享 `骨相 (StyleKit) × 面料 (SurfacePack) × 色彩 (ColorTheme)` 纯函数合成模型；严禁假抽象、假接口、禁用占位卡与死 CSS 变量。
8. **尺寸先定义再使用、按四层严格分流（风格槽位 ≠ 上帝对象）**：禁止在 JSX/CSS 规则体/Composable 函数体内裸写无名魔法尺寸；跨模块共享且随风格联动的 G1~G7 尺寸归口风格槽位（Desktop `kits/<id>.css` + `@theme inline` 语义类 / Android `LocalMioStyleKit` + `MaterialTheme.mio*`），触控下限/安全区/弹层防爆屏 `min()` 锁死为系统硬底线，单组件专属解剖几何保留为组件私有变量（CSS `--_xxx` / Kotlin 文件顶部 `private val`，≥100px/dp 大容器须带响应式约束），算法阈值保持私有常量（详见 [stylekit-dimension-slots.md](../clients/stylekit-dimension-slots.md)）。
9. **技能页与工具页边界清晰**：技能页（Android `SkillListScreen` / Desktop `SkillsSection`）仅展示真正属于「技能」域的知识/操作包（用户自定义 `SKILL.md`、内置 `SKILL.md`、插件附带技能与 MCP 远端技能 SEP-2640）；内置工具组（`builtin`）属于工具域，归属工具页管理，严禁混入技能列表。
10. **禁止保姆式替用户瞎操心、禁止过度设计**：界面如实反映当前能力与运行态，绝不以“怕用户搞混本机/远端或误操作”为由擅自隐藏可用入口、强行阉割本机可用工具或堆砌教程式干扰弹层；能一步直达的交互绝不绕弯或强加未要求的重型方案，把判断与选择权留给用户。

---

## 2. Android Compose 细则

### 2.1 状态流与导航（Navigation 3）
- 页面四件套：`XxxScreen.kt`（薄壳：`koinViewModel()` + `collectAsStateWithLifecycle()`）、`XxxUiState.kt`（不可变 data class）、`XxxViewModel.kt`（唯一修改点 `_uiState.update`）、`component/`；无状态 `XxxScreenContent` 必写 `@Preview`；回调统一 `on + 动词 + 名词`。
- 每个 feature 自持 `navigation/<Name>Route.kt`（`@Serializable NavKey`），`:app` 汇总。凡「列表 → 详情」子页必须是一等 `NavKey` 路由，禁止在单 entry 内用 VM 状态机切整页。

### 2.2 公共骨架与组件红线
- **公共骨架**：设置/编辑页只准套 `SettingsPage` 或 `SettingsTabsPage`（`content(animatedTab)` 必按 `animatedTab` 寻址防串页），禁止手搭 `Scaffold` / `TopAppBar` / `NavigationBar`（全屏沉浸页及顶层页签除外）。
- **唯一原语**：列表卡用 `EntityCard`（同列表内只读项亦须保持三点 `onMore` 菜单视觉一致，按权限仅省略删除等破坏性动作而非裸删按钮）；空态用 `EmptyStateHint`（整页空态传 `contentScrollable = items.isNotEmpty()`）；单行并排输入框用 `CompactTextField`，其余表单用 `EditorTextField`；锚点浮层统一走 `AppPopover`（受 `./gradlew popoverGate` 校验）；无焦点弹窗统一走 `FocuslessScrimDialog` + `AppDialogSurface`。
- **弹窗与底抽屉收口**：通用确认/删除/单行新建输入/单选弹窗一律复用 `ConfirmDialog` / `ConfirmDeleteDialog` / `TextInputDialog` / `SingleOptionPickerDialog`（禁止在 `feature/*` 手搓重复 `AlertDialog`）；动作菜单一律走 `EntityActionSheet`；只读实体详情统一走 `ModalBottomSheet` + `SheetDetailSection` / `ReadOnlyFieldRow`（或独立 `NavKey` 详情页），禁止用裸 Material `AlertDialog` 堆叠只读属性。
- **图标 / 尺寸 / 文字色**：图标统一走 `AppIcons.*`（24×24 自绘 `ImageVector`），品牌 SVG 放 `assets/icons/{provider,model,tools}/`；尺寸按四层分流（跨端风格槽位走 `MaterialTheme.mioSpacing` / `mioShapes` / `mioIcons` / `mioControls` / `mioBorders`，系统硬底线走 `Dimens`，单组件专属几何走文件顶层命名 `private val`，禁止函数体内联魔法数，受 `./gradlew dimensGate` 校验）；`Text` 颜色只准用 `MaterialTheme.textColors.*`、`on*Container` 或默认 `LocalContentColor`。
- **玻璃前景与转场防闪**：顶栏/底栏覆盖玻璃材质层时通过 `LocalNavForeground` 与 `LocalInsideGlassSurface` 传递前景色并由玻璃层单点处理对比度；详情页导航通过 `DetailSnapshotSlots` 预存首帧快照防空屏闪烁；非可拖底抽屉手柄用 `InertSheetDragHandle`，内容显隐过渡与无波纹点击统一复用 `ContentReveal` / `NoRippleClickable`（详见 [android-appearance-and-platform.md](../clients/android-appearance-and-platform.md)）。
- **流式与动效**：`animateContentSize` 挂在拥有圆角的 `Surface`/`Card` 内侧内容列；仅前台观察期新块走流式增长，切回前台或复入一律先按快照直出正常字号与读位（详见 [chat-render-and-playout.md](../clients/chat-render-and-playout.md)）。
