# UI 开发规范（跨端通用 + Android Compose）

> **状态**：CANONICAL · **最后核对**：2026-12-15 · **覆盖范围**：Android / Desktop

桌面端专属 17 条架构门禁见 [desktop/AGENTS.md](../../desktop/AGENTS.md)；全端全局视觉与微交互设计语言见 [DESIGN.md](../../DESIGN.md)（仅含全局视觉原则，严禁写入页面 UI 结构）。UI 改动默认交付代码、机器验证与简明验收清单，由用户自行检验；仅在用户明确要求时接管实测。

---

## 1. 全平台通用 UI 铁律

1. **三端 UI 全能力共集**：每套外壳完整实现全部业务页面与交互，严格按当前所连节点 `/api/v1/info` 的 `nodeCapabilities` 自适应显隐，绝不按客户端自身平台写死阉割；壳子专属特性（托盘/桌宠/窗口/流体云）只听本机 `shellCapabilities`。
2. **文案从简，空态默认「暂无」**：不写教学式长文案与示例占位；空列表与空卡片统一展示「暂无」。
3. **主聊天列表两条永久死线**：
   - 永远**正向列表**（回复与折叠向下生长，严禁 `reverseLayout = true`）；
   - 永远**一条消息 = 一个完整气泡**（严禁把单条消息拆成外层列表多 item）。
4. **滚动稳定性优先**：优先级为 `页面不跳不抖 > 当前阅读位置不动 > 跟随贴底 > 精确对齐`。禁止一帧砸入大高度增量；用户滑离或手动展开后保住读位，绝不瞬跳回底。
5. **同类组件统一 + 两次法则**：禁止同语义手搓重复样式；只被 1 个 feature 用留在内部，≥ 2 个 feature 复用时上提公共设计系统（Android `client:designsystem` / Desktop `src/designsystem/`）。
6. **配置页无双编辑入口**：详情页即配置页（就地改或主从双栏改），禁止列表 → 详情 → 再跳第二张重复表单。
7. **三层正交外观与零造假**：双端共享 `骨相 (StyleKit) × 面料 (SurfacePack) × 色彩 (ColorTheme)` 纯函数合成模型；严禁假抽象、假接口、禁用占位卡与死 CSS 变量。

---

## 2. Android Compose 细则

### 2.1 状态流与导航（Navigation 3）
- 页面四件套：`XxxScreen.kt`（薄壳：`koinViewModel()` + `collectAsStateWithLifecycle()`）、`XxxUiState.kt`（不可变 data class）、`XxxViewModel.kt`（唯一修改点 `_uiState.update`）、`component/`；无状态 `XxxScreenContent` 必写 `@Preview`；回调统一 `on + 动词 + 名词`。
- 每个 feature 自持 `navigation/<Name>Route.kt`（`@Serializable NavKey`），`:app` 汇总。凡「列表 → 详情」子页必须是一等 `NavKey` 路由，禁止在单 entry 内用 VM 状态机切整页。

### 2.2 公共骨架与组件红线
- **公共骨架**：设置/编辑页只准套 `SettingsPage` 或 `SettingsTabsPage`（`content(animatedTab)` 必按 `animatedTab` 寻址防串页），禁止手搭 `Scaffold` / `TopAppBar` / `NavigationBar`（全屏沉浸页及顶层页签除外）。
- **唯一原语**：列表卡用 `EntityCard`；空态用 `EmptyStateHint`（整页空态传 `contentScrollable = items.isNotEmpty()`）；单行并排输入框用 `CompactTextField`，其余表单用 `EditorTextField`；锚点浮层统一走 `AppPopover`（受 `./gradlew popoverGate` 校验）；无焦点弹窗统一走 `FocuslessScrimDialog` + `AppDialogSurface`。
- **图标 / 尺寸 / 文字色**：图标统一走 `AppIcons.*`（24×24 自绘 `ImageVector`），品牌 SVG 放 `assets/icons/{provider,model,tools}/`；尺寸放 `Dimens` 禁止内联魔法数；`Text` 颜色只准用 `MaterialTheme.textColors.*`、`on*Container` 或默认 `LocalContentColor`。
- **流式与动效**：`animateContentSize` 挂在拥有圆角的 `Surface`/`Card` 内侧内容列；仅前台观察期新块走流式增长，切回前台或复入一律先按快照直出正常字号与读位。
