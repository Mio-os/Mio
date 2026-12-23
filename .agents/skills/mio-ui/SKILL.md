---
name: mio-ui
description: >-
  Use whenever creating, modifying, polishing, or reviewing Android Jetpack Compose UI
  (app/, client/, feature/) or Desktop/Web React UI (desktop/src/) in Mio — including
  screens, components, dialogs, bottom sheets, themes, StyleKits, animations, or layout fixes.
---

# Mio UI 开发与走查技能（Android Compose & Desktop React）

凡涉及界面、组件、样式、主题或前端交互改动，动工前按以下 4 步执行。

## 1. 按端加载设计规范（勿跳过直接写布局）

1. 先读全局视觉与动效准则：[DESIGN.md](../../../DESIGN.md) 与跨端组件规范 [ui-rules.md](../../../docs/guides/ui-rules.md)。
2. 按本次修改的客户端加读局部细则：
   - **Android (`app/` · `client/` · `feature/`)**：读 [feature/AGENTS.md](../../../feature/AGENTS.md)。
   - **Desktop / Web (`desktop/src/`)**：读 [desktop/AGENTS.md](../../../desktop/AGENTS.md)。
   - **涉及间距/圆角/字号令牌或新增风格套件**：读 [stylekit-dimension-slots.md](../../../docs/clients/stylekit-dimension-slots.md)。

## 2. 先查现成设计系统原语（禁止手搓重复控件）

写代码前先在对应设计系统里找现成组件，≥ 2 个业务模块复用的控件统一上提至公共层：

| UI 场景 | Android (`:client:designsystem`) | Desktop / Web (`@/designsystem` & `@/shared`) |
|---|---|---|
| **设置 / 配置页骨架** | `SettingsPage`、`SettingsTabsPage`（按 `animatedTab` 取内容） | 主从双栏 / 就地编辑（设置导航最多 2 级，**禁用弹窗编辑配置**） |
| **列表项与操作菜单** | `EntityCard`（只读项保留一致菜单样式，仅省去破坏性动作）、`EntityActionSheet` | `<ListRow>`、`<SectionLabel>`、`<Surface>` |
| **空状态** | `EmptyStateHint`（文案默认「暂无」） | 空态提示统一写「暂无」，不塞长篇教学文案 |
| **表单输入** | `EditorTextField`、单行并排用 `CompactTextField` | `<TextInput>`、`<TextArea>`、`<Select>`、`<Slider>`、`<Checkbox>` |
| **按钮、开关、滑块与筛选芯片** | 插槽原语 `MioButton`、`MioOutlinedButton`、`MioTonalButton`、`MioSwitch`、`MioSlider`、`MioChip`（**禁在业务模块直接调裸 M3 `Button`/`Switch`/`Slider`/`FilterChip`**，受 `styleSocketGate` 检查） | `<Button>`、`<Slider>`、`<Checkbox>`、`<ChoiceChip>`、`<TactileSwitch>`、`<SegmentedPill>` |
| **下拉 / 单选 / 模型选择** | `AppPopover`（受 `popoverGate` 检查）、`ModelSelectMenu`、`EntityOptionRow` | `<OptionRow>`、`<ChoiceChip>`、`<ModelSelect>`、`<ThinkingLevelSelector>` |
| **高亮选中态** | **主题色文字 + 行尾对勾**（不套厚底色外框） | **主题色文字 + 细描边/对勾**（不套 `accent-soft` 底色框） |
| **确认与轻量弹窗** | `ConfirmDialog`、`ConfirmDeleteDialog`、`TextInputDialog`、`SingleOptionPickerDialog`、`MioAlertDialog`（内嵌块用 `AppDialogInsetSurface`，禁裸 `AlertDialog` 与 `surfaceContainerLowest`） | `<ConfirmDialog>`（`await` 成功后才关窗）；`<ModalDialog>` 仅白名单只读图片灯箱 |
| **只读详情展示** | `MioModalBottomSheet` + `SheetDetailSection` / `ReadOnlyFieldRow`（或独立 `NavKey` 页，禁裸 `ModalBottomSheet` 与底抽屉套底抽屉） | `<ReadOnlyFieldRow>`、`<LoadableContent>`、`<ShimmerBox>` |
| **外部 / 动态图片** | 结合节点作用域缓存加载 | `<ImageWithFallback>`（禁裸写无破图兜底的 `<img>`） |
| **色彩与尺寸令牌** | `MaterialTheme.colorScheme.*`、`textColors.*`、`mioSpacing`/`mioShapes`/`Dimens` 或文件顶层 `private val`（函数体内禁裸写 `.dp`/`.sp`，受 `dimensGate` 检查） | `var(--mio-*)` 语义变量、`kits/<id>.css` 风格槽位与 `--_*` 组件私有变量（禁裸十六进制色值与裸像素，受 `check-gates.mjs` 检查） |

## 3. 必查交互与状态守卫

- **能力双表**：业务功能与工具显隐只读所连节点 `/api/v1/info` 的 `nodeCapabilities`；窗口栏、托盘、桌宠、流体云只读本机 `shellCapabilities`。不按客户端平台写死隐藏功能，也不为“怕用户搞混”擅自阉割可用入口。
- **主聊天列表**：保持正向列表（禁 `reverseLayout = true`）+ 单条 `ChatMessage` 对应单列表项（同回合聚合单头像与过程折叠，保持滚动读位稳定）。
- **防卡死与切节点隔离**：
  - Android `ViewModel` 用 `combine(...)` 合并流时，所有非致命辅助流必须加 `.onStart` / `.catch` 兜底；协程内用 `runSuspendCatching` 不吞 `CancellationException`。
  - Desktop Store 订阅必须传 selector 或 `useShallow`；切换远端节点时同步清空旧缓存并以代次/句柄防旧请求晚到覆写。

## 4. 验证与交付方式

- **Android**：运行 `./gradlew :app:compileDebugKotlin lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate`（按需跑对应模块单测）。
- **Desktop / Web**：运行 `cd desktop; pnpm check`（必要时加跑 `pnpm build`）。
- **交付**：输出改动说明、命令验证结果，以及 3～5 条**人工验收清单**（涵盖浅色/深色、`1.3x` 大字号或窄视口等关注点）。除非用户明确要求，不要自行启动界面接管实测。
