---
name: mio-ui
description: >-
  Use whenever creating, modifying, polishing, or reviewing Android Jetpack Compose UI
  (app/, client/, feature/) or Desktop/Web React UI (desktop/src/) in Mio — including
  screens, components, dialogs, bottom sheets, themes, StyleKits, animations, or layout fixes.
---

# Mio 客户端界面开发与审查规范（Android Compose & Desktop React）

凡涉及客户端界面、组件、样式、主题或交互状态变更，按以下四步执行。

## 1. 加载设计系统与平台规范

1. 阅读全局视觉与交互规范：[DESIGN.md](../../../DESIGN.md) 与跨端 UI 规则 [ui-rules.md](../../../docs/guides/ui-rules.md)。
2. 按目标端加载模块规约：
   - **Android (`app/` · `client/` · `feature/`)**：阅读 [feature/AGENTS.md](../../../feature/AGENTS.md)。
   - **Desktop / Web (`desktop/src/`)**：阅读 [desktop/AGENTS.md](../../../desktop/AGENTS.md)。
   - **涉及尺寸令牌或风格套件（`StyleKit` / `SurfacePack`）**：阅读 [stylekit-dimension-slots.md](../../../docs/clients/stylekit-dimension-slots.md)。

## 2. 接口抽象与设计系统原语复用

业务视图与视觉主题之间通过设计系统标准组件和语义令牌解耦：
- **禁止硬编码具体风格分支**：业务模块（`feature/*`、`desktop/src/features/*`）只消费语义令牌与公共组件接口，不得在业务代码中按特定主题 ID（如 `ID_NEUMORPHISM`、`ID_LIQUID_GLASS`）写条件分支，也不得绕过设计系统直接堆砌底层原生裸控件。
- **保持单组件细节私有**：≥ 2 个业务模块共享的通用控件上提至公共设计系统；仅服务于单个组件的内部解剖尺寸与局部子视图保留在该组件内部（CSS `--_*` 私有变量 / Kotlin 文件顶层 `private val`），不写入全局主题令牌。

| 界面场景 | Android (`:client:designsystem`) | Desktop / Web (`@/designsystem` & `@/shared`) |
|---|---|---|
| **设置与配置页容器** | `SettingsPage`、`SettingsTabsPage`（按 `animatedTab` 分发内容） | 主从双栏或就地编辑（设置导航层级 ≤ 2 级，不使用弹窗承载编辑表单） |
| **列表项与操作菜单** | `EntityCard`（只读项保持一致菜单结构，仅省去写操作）、`EntityActionSheet` | `<ListRow>`、`<SectionLabel>`、`<Surface>` |
| **空状态** | `EmptyStateHint`（默认文案统一为「暂无」） | 空状态统一显示「暂无」，不添加冗余引导长文 |
| **文本输入** | `EditorTextField`、单行紧凑并排用 `CompactTextField` | `<TextInput>`、`<TextArea>`、`<Select>` |
| **按钮、开关、滑块与芯片** | `MioButton`、`MioOutlinedButton`、`MioTonalButton`、`MioSwitch`、`MioSlider`、`MioChip`（受 `styleSocketGate` 校验） | `<Button>`、`<Slider>`、`<Checkbox>`、`<ChoiceChip>`、`<TactileSwitch>`、`<SegmentedPill>` |
| **浮层菜单与模型选择** | `AppPopover`（受 `popoverGate` 校验）、`ModelSelectMenu`、`EntityOptionRow` | `<OptionRow>`、`<ModelSelect>`、`<ModelCapsule>`、`<ThinkingLevelSelector>` |
| **单选高亮样式** | 主题色文字 + 行尾对勾（不叠加厚重外框底色） | 主题色文字 + 细描边/对勾（不使用 `accent-soft` 填充块） |
| **确认与轻量弹窗** | `ConfirmDialog`、`ConfirmDeleteDialog`、`TextInputDialog`、`SingleOptionPickerDialog`、`MioAlertDialog`（内嵌容器用 `AppDialogInsetSurface`） | `<ConfirmDialog>`（异步操作完成后再关闭）；`<ModalDialog>` 仅用于只读媒体灯箱 |
| **只读详情面板** | `MioModalBottomSheet` + `SheetDetailSection` / `ReadOnlyFieldRow`（或独立 `NavKey` 路由，禁止嵌套底抽屉） | `<ReadOnlyFieldRow>`、`<LoadableContent>`、`<ShimmerBox>` |
| **动态与外部图片** | 按节点作用域缓存加载 | `<ImageWithFallback>`（禁止使用无错误回退的裸 `<img>`） |
| **色彩与尺寸令牌** | `MaterialTheme.colorScheme.*`、`textColors.*`、`mioSpacing`/`mioShapes`/`Dimens` 或文件顶层 `private val`（受 `dimensGate` 校验） | `var(--mio-*)` 语义变量、`kits/<id>.css` 风格令牌与 `--_*` 私有变量（受 `check-gates.mjs` 校验） |

## 3. 状态管理与体验校验项

- **双能力表驱动**：业务模块与工具显隐仅依据所连节点 `/api/v1/info` 的 `nodeCapabilities`；窗口控制、托盘、桌宠、流体云等宿主特性仅依据本机 `shellCapabilities`。如实呈现可用能力，不按客户端系统硬编码隐藏远端能力。
- **主聊天时间线不变式**：保持正向布局（禁用 `reverseLayout = true`）与单条 `ChatMessage` 单列表项结构，按回合聚合头像与执行过程，优先保证阅读滚动位置稳定。
- **异常兜底与节点隔离**：
  - Android `ViewModel` 使用 `combine(...)` 聚合多路数据流时，非核心辅助流必须附带 `.onStart` / `.catch` 降级，防止单路异常阻塞页面首帧；挂起函数中使用 `runSuspendCatching` 保留协程取消信号。
  - Desktop Store 订阅必须传入 selector 或 `useShallow`；切换节点时清空旧节点缓存并通过请求代次守卫丢弃过期响应。

## 4. 验证与交付标准

- **Android**：`./gradlew :app:compileDebugKotlin lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate`（按需补充对应模块单测）。
- **Desktop / Web**：`cd desktop; pnpm check`（涉及构建产物时加跑 `pnpm build`）。
- **交付输出**：提供变更摘要、门禁执行结果及简明人工验收要点（含浅色/深色主题、`1.3x` 字体放缩或响应式窄视口表现）；未经用户明确要求，不主动接管客户端窗口或真机执行 UI 实测。
