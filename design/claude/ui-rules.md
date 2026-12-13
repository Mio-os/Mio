# Mio UI 开发规范

> 本文件分为两块：**§1 全平台通用 UI 铁律**（Android 与桌面端共用）与 **§2 Android Compose 细则**。
> 桌面端 React / Tailwind / 17 条架构门禁见 [desktop/AGENTS.md](../../desktop/AGENTS.md)。
> **验收分工**：改完 UI 默认交付代码、机器验证与简明验收清单，由用户自行检验；仅在用户明确要求时接管实测。

---

## 1. 全平台通用 UI 铁律

1. **文案从简，空态默认「暂无」**：不写教学式长文案与示例占位；空列表与空卡片统一展示「暂无」。
2. **主聊天列表两条永久死线**：
   - 永远**正向列表**（AI 回复与折叠展开向下生长，严禁 `reverseLayout = true`）；
   - 永远**一条消息 = 一个完整气泡**（严禁把单条消息拆成外层列表多 item，保住整气泡质感与跨段选字）。
3. **滚动稳定性优先于对齐精度**：
   - 优先级：**页面不跳不抖 > 读者正在看的内容不动 > 跟随贴底 > 精确对齐**。
   - 滚动容器内禁止一帧砸入大高度增量（暴涨/瞬消）；流式增长平滑追赶，离散展开收起走自然缓动（~200–300ms）。
   - 跟随带宽取软阈值带滞回（防正常增长误判离底）；用户手动展开或滑离后保住读位，**绝不主动瞬跳回底**。
4. **同类页面共用同一套组件**：禁止同一视觉语义在不同页面手搓样式不一的副本；列表气泡、设置项、选择器、输入框全站统一口径。
5. **组件放置「两次法则」**：只被 1 个 feature 用留在内部；≥ 2 个 feature 复用时才上提至公共设计系统（Android `client:designsystem` / Desktop `src/designsystem/`）。
6. **配置页无双编辑入口**：详情页即配置页（就地改/分栏改），禁止列表→详情→再跳第二张重复表单页。
7. **三层正交外观架构与零造假铁律**：
   - 双端共享 **骨相（StyleKit）× 面料（SurfacePack）× 色彩（ColorTheme）** 三层正交模型：骨相管几何圆角/外壳骨架/动效与槽位空间拓扑（`elevation` + `translucency`），面料只管纯光学质感（模糊/颗粒/描边），合成器纯函数零特判合并（Desktop `composeSurfacePack` / Android `composeSurfaceSpec`）。
   - **禁止任何造假**：严禁假抽象（不被真实渲染消费的字段或枚举）、假接口、假数据（如"敬请期待"禁用占位卡）与假逻辑（写而不读的死 CSS 变量或空转分支）。

---

## 2. Android Compose 细则

### 2.1 页面四件套与单向数据流
- 每个 feature 按 `XxxScreen.kt`（薄壳：`koinViewModel()` + `collectAsStateWithLifecycle()`）、`XxxUiState.kt`（不可变 data class）、`XxxViewModel.kt`（唯一状态修改点 `_uiState.update`）、`component/` 组织；UI 在无状态 `XxxScreenContent` 中渲染，**每个页面/组件必须写 `@Preview`**。
- 事件回调命名 `on + 动词 + 名词`（如 `onSessionClick`）。

### 2.2 公共页面骨架与导航（Navigation 3）
- **路由自持**：每个 feature 在 `navigation/<Name>Route.kt` 定义 `@Serializable` `NavKey`，`:app` 在 `AppNavHost` 汇总。**任何「列表 → 详情」子页必须是一等 `NavKey` 路由**，禁止在单 entry 内用 VM 状态机切整页（防系统返回跨级退页）。
- **公共骨架**：
  - 设置/编辑页只准套 `SettingsPage`（单滚动）或 `SettingsTabsPage`（底部悬浮药丸页签 + `HorizontalPager`），**禁止手搭 `Scaffold` / `TopAppBar` / `NavigationBar`**（全屏沉浸页 `ChatScreen`/`HomeScreen` 及 4 个 `TopLevelPage` 顶层页签除外）。
  - `SettingsTabsPage` 的 `content(animatedTab)` 必须**按 `animatedTab` 寻址取数据**（VM 暴露按页签可寻址的数据，禁止读全局单值 `selectedTab` 导致翻页双副本内容串页）。
  - 公共骨架内置消费 IME inset，且不挂 `snackbarHost`（提示条统一由 app 根层宿主承载）。

### 2.3 公共组件硬约束
- **列表气泡**：唯一标准 `EntityCard`，禁止自造私有列表卡变体。
- **空态提示**：唯一组件 `EmptyStateHint`（整页列表空态传 `contentScrollable = items.isNotEmpty()` 双轴居中；页内区块空态随流排布）。
- **输入框分家**：
  - 一行并排多框 → `CompactTextField`；
  - 其余表单/弹窗单行与多行输入 → `EditorTextField`（基于 `TextFieldState`）；仅 `CompactTextField`、`ComposerBar` 输入框、`client:editor` 分块编辑器三处例外。
  - **禁止**把带框内滚动的多行可编辑框放进 `CardGroup.item(supportingContent = ...)`（改用自由 `Card { Column { ... } }`）。
- **滑条**：统一使用原生 M3 `Slider(value = ..., onValueChange = ...)`（离散思考档位复用 `ThinkingLevelSlider`）。
- **锚点菜单（`AppPopover`）**：全仓锚点菜单必须走 `AppPopover`（`onClick = state::toggle`，支持二次点击收起、无焦点拦截层与返回键收口），受机械门禁 `./gradlew popoverGate` 校验。

### 2.4 图标、尺寸与文字颜色
- **图标（`AppIcons`）**：全项目只通过 `AppIcons.*` 引用自绘 `ImageVector`（`viewport 24×24`，`Color.Black` + 外部 `tint`，嵌入处显式写 `Modifier.size(...)`），不引入第三方图标库；品牌 logo 走 `assets/icons/{provider,model,tools}/` SVG（见 [ops.md](ops.md) §1.2）。
  - 移植外来 SVG 时按**内容包围盒**归一化到中心 `(12, 12)`、最长边 ≈ 18（描边稿按几何中心线归一化，使落墨最长边 ≈ 19.5~20），禁止直接搬源坐标。
- **尺寸（`Dimens`）**：禁止把 dp/sp 内联散落在组件代码里；单文件私有放顶部 `private val`，feature 内共享放 `XxxDimens.kt`，跨 feature 上提 `client/designsystem/theme/Dimens.kt`（camelCase）。
- **文字颜色语义层**：`Text` 的 `color=` 只允许使用 `MaterialTheme.textColors.*`（8 角色闭集）、对应容器 `on*Container` 或默认 `LocalContentColor`，禁止直接读 `MaterialTheme.colorScheme.*` 作为文字色，禁止对文字色随意 `.copy(alpha=)`。

### 2.5 动画与流式渲染要点
- **谁拥有圆角，谁拥有高度动画**：`animateContentSize` 挂在拥有形状的 `Surface`/`Card` 内侧内容列上，禁止挂在圆角外侧（防直角↔圆角闪烁）。
- **先判内容来源，再决定是否入场**：只有当前前台观察期间确认的新实时块才走流式增长；切回前台、切会话、列表复入与终态恢复一律先按快照恢复正常字号与读位，禁止用 `scaleX/scaleY` 缩放文字或整块裁剪揭幕。
- **生命周期行组**（快捷栏/统计行等）：缺席不留假占位，到场走 `expandVertically + fadeIn` 在气泡底边生长，保持竖序恒定；等待提示用零布局高度浮层悬挂在末条下方空白带。
- 详细时序与滚动实现见 [聊天单轨时间线与流式渲染](../docs/聊天单轨时间线与流式渲染.md) 与 [滚动与跟随实现全账](../docs/渲染/滚动与跟随实现全账.md)。
