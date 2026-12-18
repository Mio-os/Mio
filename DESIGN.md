---
name: mio-design-system
description: >
  Global visual, tactile, and motion design language for Mio (Android Material 3 +
  Desktop/Web). Synthesizes Anthropic editorial restraint, OpenAI Apps SDK UI flat
  hierarchy, Emil Kowalski motion craft, and Mio's 3-axis orthogonal theme engine.
  Strictly global tokens & principles only — zero page-specific layout structures.
---

# DESIGN.md — Mio 全局视觉与微交互设计语言

> 本文只定义**跨页面的全局视觉、材质、排版、层级与动效语言**（单源设计宪法），**严禁写入任何具体页面的布局结构**。工程硬红线见 [docs/guides/ui-rules.md](docs/guides/ui-rules.md)。

## 1. Overview & Visitor Mode

Mio 是本地优先的多平台个人 AI Agent 应用，绝大多数界面属于 **Operate（高频操控）** 与 **Read（长文阅读）** 模式：
- **视觉权重分配（Anthropic 编辑感克制）**：90% 注意力让给真实内容与正文阅读，界面框架（Chrome）与元数据主动退后；克制、清晰、高扫描效率优先于装饰性炫技。
- **反“AI 模板味”铁律**：禁止紫粉渐变、霓虹外发光描边、无意义的彩色药丸徽章堆砌、千篇一律的三列悬浮卡片墙。
- **三层正交外观真相源**：外观由 `骨相 (StyleKit) × 面料 (SurfacePack) × 色彩 (ColorTheme)` 纯函数合成，严禁在此写死单套十六进制色表覆盖运行时主题。

## 2. Colors & Tonal Hierarchy

- **严格角色令牌，零硬编码裸色**：
  - Android：`MaterialTheme.colorScheme.*`、`MaterialTheme.textColors.*`、`ColorSpec.Scheme` / `ColorSpec.Extend`（[SurfaceSpec.kt](client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/SurfaceSpec.kt)）。
  - Desktop/Web：仅允许消费 `var(--mio-*)` 语义 CSS 变量，受桌面门禁机械锁死。
- **暗色模式是一等公民**：层次依靠 Material 3 Tonal Surface 阶梯（`Surface` → `SurfaceContainerLow` → `SurfaceContainer` → `SurfaceContainerHigh`）拉开，而非靠加重纯黑投影；弹窗内嵌容器统一用 `AppDialogInsetSurface`（禁用 `surfaceContainerLowest` 挖黑洞，受 `hygieneGate[H7]` 锁死）。
- **语义色克制使用**：主强调色仅落于首要动作与激活态；成功/警告/错误色仅表达真实状态灯与反馈，不作纯装饰。

## 3. Typography

- **Android Material 3 Type Scale**：所有文字映射到 `MaterialTheme.typography.*`（Display / Headline / Title / Body / Label），全部采用 `sp` 单位，严禁固定 `px`；必须通过系统 `font_scale = 1.3x` 放缩测试无截断。
- **正文阅读优先**：正文采用高对比 `onSurface` 与舒适行高，次级元数据、耗时、步骤摘要统一降权至 `MaterialTheme.textColors.tertiary` / `onSurfaceVariant`。
- **文案从简**：空态统一「暂无」，避免说教式长副标题与冗余引导词。

## 4. Layout & Spatial Rhythm

- **统一间距标尺**：Android 一律从 `Dimens` 取值（[Dimens.kt](client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/Dimens.kt)：`spacingXs = 4dp`、`spacingS = 8dp`、`spacingM = 12dp`、`spacingL = 16dp`、`spacingXl = 24dp`、`pageSideInset = 16dp`），严禁散落魔法数字。
- **触控热区铁律**：Android 所有可点击交互目标至少 `48×48dp`（`minimumInteractiveComponentSize()` 或 `heightIn(min = 48.dp)`），相邻目标间距 ≥ `8dp`。
- **Edge-to-Edge 原生避让**：严格消费状态栏、导航栏、刘海与输入法 `WindowInsets`；底抽屉表面贯通手势条底部，仅在内层滚动列表底部叠加 `navigationBars` 内边距，严禁双重叠加或裁切滚动内容。

## 5. Elevation, Depth & No Card-in-Card

- **禁止卡片套卡片（OpenAI Apps SDK UI 核心准则）**：
  - 容器之内不再套带阴影或厚底色的二级圆角卡片；
  - 容器内部的分层与状态入口优先采用**无边框轻交互行 + 发丝分割线（`outlineVariant`）或扁平时间轴竖线**，降低视觉噪音与 GPU 合成层开销。
- **单一材质收口**：Android 表面统一经 `MioStyleKit` / `SurfaceEngine` / `SurfaceSlot` 渲染；非必要绝不为静态列表行额外叠加 `graphicsLayer` 或每帧高级 `BlendMode`（如 `Softlight` 一律预烘焙为 `SrcOver` 瓦片）。

## 6. Shapes

- **圆角家族统一**：
  - 分组大气泡外角 `Dimens.cardGroupCorner (20dp)` / 内角 `4dp`；
  - 助手/用户消息与主要容器 `16dp`；编辑输入框 `12dp`；紧凑控件 `8dp`；药丸与状态胶囊全圆角（`CircleShape` / `999px`）。
- **无冲突裁切**：禁止对同一圆角容器叠套双重 `.clip(shape)` 或在圆角 `Surface` 外侧挂 `animateContentSize`。

## 7. Motion & Tactile Craft (Emil Kowalski + Material 3)

- **频率决定动效**：
  - 高频操作（列表滚动、键盘快捷键、连续切步）：**零多余动画**；
  - 偶发态变更（胶囊浮现、底抽屉升降、弹窗开关）：使用清晰、有空间一致性的轻量过渡。
- **微交互按压反馈（零 `NodeChain` 抖动）**：
  - Android 交互胶囊与轻量触发行统一使用 `:client:designsystem` 的 **`Modifier.pressScale(interactionSource, pressedScale = 0.97f, durationMs = 140)`**（基于 `ModifierNodeElement` + `DrawModifierNode`，空闲时短路零 `RenderNode`，按下柔和缩至 `0.97`，松手走 `CubicBezierEasing(0.23f, 1f, 0.32f, 1f)` 完整回弹）。
- **自然进出场与时长**：
  - 严禁从 `scale(0)` 凭空蹦出——浮层与胶囊统一从 `scale(0.95) + alpha(0)` 切入，非对称时长（入场 `180ms ease-out`、退场 `120ms ease-out`），常规 UI 动效不超过 `300ms`；抽屉与拖拽手势走无回弹物理弹簧（可随时打断）。
  - 严禁对 UI 交互过渡使用 `ease-in`（起手发粘）。
- **无障碍减动效（Reduce Motion）**：
  - 有限过渡天然交由 Compose `MotionDurationScale` 响应系统设置；
  - 所有无限循环呼吸/闪烁动效（`rememberInfiniteTransition`）必须读取 **`LocalReducedMotion.current`**，开启系统「移除动画」时即时切为静态清晰指示器。

## 8. Native Platform & Component Discipline

- **Android 原生即正义**：遵守 Material Design 3 结构与手势（原生预测性返回 Predictive Back、原生 `ModalBottomSheet` 50%→95% 两段吸附、原生 `AppPopover` 与 `FocuslessScrimDialog`），绝不硬抄 iOS 控件。
- **严禁嵌套模态层**：禁止 `ModalBottomSheet` 内再弹第二个 `ModalBottomSheet`；深层详情优先在同抽屉内行内手风琴展开，超大原始内容退回一等 Navigation 3 `NavKey` 路由或全屏查看器。
- **行内轻、沉浸深**：行内入口只承载单一明确动作；复杂多步过程、日志或配置交由独立底抽屉或独立页承载。

## 9. Do's and Don'ts（验收红黑榜）

| ✅ Do（必须做到） | ❌ Don't（严格禁止） |
|---|---|
| 正文留白充足、次级信息降权，一眼区分主内容与元数据 | 在气泡或抽屉内卡片套卡片、满屏高饱和彩色徽章 |
| 用 `Modifier.pressScale`（`DrawModifierNode`）提供按压手感 | 在列表行用 `if (isPressed) Modifier.graphicsLayer` 破坏 `NodeChain` 或截断回弹 |
| 用 M3 1.5 `rememberBottomSheetState` + 原生预测返回 | 使用已废弃 `rememberModalBottomSheetState` 或禁用 `shouldDismissOnBackPress` |
| 用 `LocalReducedMotion` 关停无限呼吸脉冲 | 忽略系统「移除动画」或在滚动列表常驻无条件 `graphicsLayer` |
| 真实机验收必查：浅色 + 深色 + `font_scale = 1.3x` 截图 | 仅靠脑补或浅色单字号就宣称 UI 验收通过 |
