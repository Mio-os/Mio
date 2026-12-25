# feature/AGENTS.md — Android Compose 业务页面规约

本目录包含 Android 客户端各独立业务功能模块（`:feature:*`）。**若修改主聊天（`feature/chat/**`），必须先读 [feature/chat/AGENTS.md](chat/AGENTS.md)**（正向列表与既有追底状态机已永久锁死，严禁提议 `reverseLayout` 或重写滚动状态机）。UI 视觉与布局由用户自行设计，未经明确要求严禁擅自改动既有控件尺寸、间距、配色与排版；组件复用与状态约束见本文与 [ui-rules.md](../docs/guides/ui-rules.md)。

## 常用命令

```powershell
./gradlew :app:compileDebugKotlin
./gradlew lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate
```

## 模块与组件规则

1. **模块隔离**：`feature/*` 只依赖 `core:domain`、`core:model` 与 `client/*`；**`feature` 模块之间禁止互相依赖，禁止依赖 `:app`**。每个模块在 `navigation/<Name>Route.kt` 定义 `@Serializable NavKey`，由 `:app` 汇总；「列表 → 详情」子页必须走独立 `NavKey` 路由，不在单个页面内用 ViewModel 状态切整页。
2. **页面四件套**：
   - `XxxScreen.kt`：薄入口（`koinViewModel()` + `collectAsStateWithLifecycle()`，建议 ≤ 250 行），无状态 `XxxScreenContent` 配套 `@Preview`。
   - `XxxUiState.kt`：不可变 `data class`（类体内禁放可变 `var`），按 `nodeCapabilities` 控制业务显隐。
   - `XxxViewModel.kt`：唯一状态修改点 `_uiState.update`；使用 `combine(...)` 合并仓库流时，所有辅助流必须带 `.onStart` / `.catch` 兜底（防止单条辅流报错把整页卡死在骨架屏，`hygieneGate[H4]` 会检查）；`runCatching` 必须配套 `.onFailure` 且在 `suspend` 中用 `runSuspendCatching` 不吞 `CancellationException`。
   - `component/`：仅放本模块私有子组件；≥ 2 个模块共用时上提到 `:client:designsystem`。
3. **复用 `:client:designsystem` 标准原语（禁止绕过设计系统构建重复基础控件）**：
   - 页面容器：设置与编辑页统一使用 `SettingsPage` 或 `SettingsTabsPage`（按 `animatedTab` 分发内容），不自行拼装顶层 `Scaffold` / `TopAppBar`。
   - 列表与空态：列表项用 `EntityCard`，空态用 `EmptyStateHint`（默认文案「暂无」），动作菜单用 `EntityActionSheet`。
   - 输入、基础控件与浮层：输入框用 `EditorTextField` / `CompactTextField`；按钮/开关/滑块/芯片统一使用设计系统组件 `MioButton` / `MioOutlinedButton` / `MioTonalButton` / `MioSwitch` / `MioSlider` / `MioChip`（禁止在业务模块直接调用裸 M3 `Button`/`Switch`/`Slider`/`FilterChip`/`Card`/`AlertDialog`/`ModalBottomSheet` 或硬编码风格分支，受 `styleSocketGate` 检查）；锚点菜单用 `AppPopover`（受 `popoverGate` 检查）；确认/删除/单行输入/单选弹窗复用 `ConfirmDialog` / `ConfirmDeleteDialog` / `TextInputDialog` / `SingleOptionPickerDialog` / `MioAlertDialog`（内嵌容器用 `AppDialogInsetSurface`，禁用 `surfaceContainerLowest`）；底抽屉用 `MioModalBottomSheet`。
   - 图标、颜色与尺寸：图标走 `AppIcons.*`；文字颜色走 `MaterialTheme.textColors.*`；尺寸走 `MaterialTheme.mioSpacing` / `mioShapes` / `mioControls` / `Dimens` 或文件顶层 `private val`（禁止在函数体内写裸 `.dp` / `.sp`，受 `dimensGate` 检查）。
4. **行数上限**：生产 `.kt` ≤ **600** 行（400 行提醒），测试 ≤ **800** 行。
