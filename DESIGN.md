---
name: mio-design-system
description: >
  Global visual, spatial, and motion design guidelines for Mio (Android Material 3
  + Desktop/Web). Defines cross-screen tokens and interaction principles only —
  no page-specific layouts.
---

# DESIGN.md — Mio 全局视觉与交互设计语言

> 本文只定义跨页面的全局视觉、色彩、排版、间距与动效原则。双端具体组件选型与代码约束见 [docs/guides/ui-rules.md](docs/guides/ui-rules.md) 与技能 [.agents/skills/mio-ui/SKILL.md](.agents/skills/mio-ui/SKILL.md)。

## 1. 设计基调

Mio 的绝大多数页面处于**高频操作**与**长文阅读**场景：
- **内容优先**：把 90% 的视觉注意力留给对话正文与真实数据，外框、分割线与次要元数据主动退后。
- **克制干净**：避免紫粉霓虹渐变、无意义的高饱和彩色标签堆砌、悬浮发光描边或套路化的三列卡片墙。
- **三轴主题合成**：外观由 `风格骨架 (StyleKit) × 材质表面 (SurfacePack) × 色彩方案 (ColorTheme)` 组合生成，不在业务组件里写死单套十六进制颜色覆盖主题引擎。

## 2. 色彩与明暗层次

- **只用语义令牌，不写裸色值**：
  - Android：使用 `MaterialTheme.colorScheme.*`、`MaterialTheme.textColors.*` 与 `SurfaceSpec`（[SurfaceSpec.kt](client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/SurfaceSpec.kt)）。
  - Desktop/Web：只消费 `var(--mio-*)` CSS 变量（由桌面端门禁自动检查）。
- **深色模式靠表面阶梯拉开层次**：使用 `Surface` → `SurfaceContainerLow` → `SurfaceContainer` → `SurfaceContainerHigh` 区分层级，不靠厚重的纯黑阴影；Android 弹窗内部嵌块统一用 `AppDialogInsetSurface`，不在亮灰弹窗里直接放 `surfaceContainerLowest`（会在暗色下产生刺眼的纯黑凹坑）。
- **克制使用强调色**：主色只用于当前主操作按钮与选中/激活态；红/黄/绿仅表达真实的错误、警告与在线状态。

## 3. 排版与文案

- **字阶与放缩**：Android 文字全部走 `MaterialTheme.typography.*` 并使用 `sp` 单位，在系统 `1.3x` 大字号下不得截断或重叠。
- **主次分明**：正文保持高对比度（`onSurface`）与舒适行高；时间戳、耗时、步骤摘要统一降为次级文字色（`textColors.tertiary` / `onSurfaceVariant`）。
- **精简文案**：列表与卡片空态默认只写「暂无」，不写冗长的教学式副标题或虚假占位数据。

## 4. 空间节奏与触控

- **尺寸令牌化**：共享间距与控件尺度走风格槽位与 `Dimens`（[Dimens.kt](client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/Dimens.kt)：`4 / 8 / 12 / 16 / 24dp`），不在业务代码里散落魔法数字。
- **触控热区**：Android 可点击目标最小 `48×48dp`（Desktop 最小 `44px` 触控护栏），相邻可点控件间距 ≥ `8dp`。
- **原生安全区避让**：完整适配状态栏、手势导航条、刘海与软键盘 `WindowInsets`；底抽屉背景延伸到底部边缘，仅在内部滚动列表末尾叠加 `navigationBars` 内边距，避免双重留白或内容被裁切。

## 5. 层级深度：避免「卡片套卡片」

- 已在卡片、气泡或底抽屉内部时，**不再嵌套第二层带阴影或厚底色的圆角卡片**。
- 容器内部的分段优先用**无框轻交互行 + 细分割线（`outlineVariant`）或时间轴细竖线**，减少视觉杂乱和 GPU 离屏合成开销。
- 高亮选中态（下拉菜单、模型选择、单选行）双端统一为**「主题色文字 + 行尾对勾」**，不额外套厚底色外框。

## 6. 圆角规范

- 同回合组合气泡外角 `20dp` / 相邻内角 `4dp`；常规消息气泡与主容器 `16dp`；输入框 `12dp`；紧凑小控件 `8dp`；状态胶囊全圆角（`CircleShape` / `999px`）。
- 同一容器不要重复叠加 `.clip(shape)`；`animateContentSize` 放在拥有圆角的 `Surface`/`Card` 内层内容列上。

## 7. 动效与微交互

- **高频零干扰，低频有反馈**：列表滚动、键盘连按、快速切页不加多余过渡；浮层开合、底抽屉升降使用干净的短过渡（常规 ≤ `300ms`）。
- **按压反馈**：Android 胶囊与轻量触发行复用 `Modifier.pressScale(interactionSource, pressedScale = 0.97f, durationMs = 140)`（空闲期零额外 `RenderNode`，松手平滑回弹），不在列表项里写 `if (isPressed) Modifier.graphicsLayer`。
- **进出场曲线**：浮层从 `scale(0.95) + alpha(0)` 切入（入场 `180ms ease-out`、退场 `120ms ease-out`），不从 `scale(0)` 突兀弹出，也不使用起手迟滞的 `ease-in`。
- **尊重系统「减弱动画」**：无限呼吸/旋转动效（`rememberInfiniteTransition`）必须读取 `LocalReducedMotion.current`，开启减动效时切换为静态指示器。

## 8. 平台习惯与模态纪律

- **遵循原生交互**：Android 保持 Material 3 手势、预测性返回（Predictive Back）与原生 `ModalBottomSheet`，不照搬 iOS 控件。
- **禁止模态套模态**：不在 `ModalBottomSheet` 里再弹第二个底抽屉；更深层的信息在同抽屉内原地展开，或跳往独立路由页 / 全屏查看器。

## 9. 常见正反对照

| 推荐做法 | 避免做法 |
|---|---|
| 正文留白清晰，次要信息用弱对比色退后 | 气泡或抽屉里层层套圆角卡片、贴满彩色小徽章 |
| 复用 `Modifier.pressScale` 提供轻量按压反馈 | 滚动列表行常驻无条件 `graphicsLayer` 或中途打断回弹 |
| 用 `LocalReducedMotion` 关停循环呼吸动效 | 忽略系统无障碍减动效设置 |
| 同时检查浅色、深色与 `1.3x` 字体放缩表现 | 只看浅色默认字号就认定布局没问题 |
