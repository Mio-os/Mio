> **状态**：CANONICAL · **最后核对**：2026-12-25 · **覆盖范围**：Desktop/Web（`desktop/src/designsystem/theme/`）与 Android（`client/designsystem/.../theme/`）UI 风格尺寸槽位契约、开放式动态注册表、四层归属标准与静态门禁

# UI 风格尺寸槽位契约与四层归属标准

Mio 的三层正交外观架构——风格骨架 (`StyleKit`) × 光学表面 (`SurfacePack`) × 色彩方案 (`ColorTheme`)——将全局几何尺寸抽象为可随风格整套替换的槽位契约（Slot Contract），替代全局静态常量表。业务页面与公共组件只消费抽象槽位名；新增一套 UI 风格时，只需提供一份风格槽位文件（Desktop/Web `kits/<id>.css`）或预设对象（Android `MioStyleKit`），无需改动业务页面代码。

---

## 1. 尺寸四层归属标准

所有几何尺寸按职责归入以下四层，禁止在业务代码中硬编码像素或 `dp`/`sp` 字面量：

| 层级 | 归属职责 | 随风格切换行为 | Desktop / Web 落点 | Android 落点 |
|---|---|---|---|---|
| **L1. 风格几何槽位（StyleKit Slots）** | 跨 2~3 个以上模块共享、随风格联动的几何标尺（G1~G7、动效与窗口外壳） | 随风格整套替换 | `kits/<style-id>.css` + `index.css`（`@theme inline`）+ `styleKits.ts` | `MioStyleKit`（`@Immutable` 块）+ `MaterialTheme.mio*`（`LocalMioStyleKit`） |
| **L2. 系统固定护栏（Fixed Invariants）** | 响应式断点、最小触控热区（44px/44dp）、安全区与弹层防溢出 `min()` 护栏 | 固定不随风格变化 | `tokens.css`（`--mio-touch-min` / `--mio-viewport-edge-gap` / `--mio-safe-*` / `--mio-dialog-w-*` / `--mio-popover-w-*`） | `Dimens` 系统底线常量 + `WindowInsets` / `widthIn().fillMaxWidth()` 边界 |
| **L3. 组件私有变量（Component Private）** | 仅属单个独立组件内部结构的局部尺寸（锁屏胶囊、色板扇形卡、开关滑块、小地图、画布节点） | 组件内部自洽 | 组件选择器内 `--_xxx` 私有 CSS 变量（`>= 100px` 需配 `clamp()`） | 组件文件顶层命名 `private val`（大容器需配窄屏/横屏约束） |
| **L4. 算法与引擎阈值** | 滚动吸底判定、拖拽关闭阈值、虚拟列表估算块高等纯工程常量 | 与视觉风格无关 | 算法文件顶层 `const`（含 `layers.ts` 碰撞间距常量） | 算法文件顶层 `private val` |

---

## 2. 全局风格槽位契约字典（G1~G7）

### 2.1 可替换槽位（以默认风格 `mio_fluid` / `Classic` 为基准）

| 编号 | 类别 | Desktop CSS 变量（`kits/mio-fluid.css`） | Desktop Tailwind v4 语义类 | Android 槽位（`MaterialTheme.*`） | 默认基准值 |
|---|---|---|---|---|---|
| **G1** | 排版字阶 | `--mio-text-{2xs,xs,sm,base,md,lg,xl,2xl}` | `text-mio-{2xs,xs,sm,base,md,lg,xl,2xl}` | `MaterialTheme.typography.*` | `10.5/11.5/12.5/13/14.5/16/20/24px` |
| **G2** | 容器圆角 | `--mio-radius-{xs,sm,md,lg,xl,pill}` | `rounded-mio-{xs,sm,md,lg,xl,pill}` | `MaterialTheme.mioShapes.*` + `MaterialTheme.shapes` | `6/9/12/16/20/9999px` · `6/8/12/16/20/4dp` |
| **G3** | 间距韵律 | `--mio-density` · `--mio-space-{2xs,xs,sm,md,compact,base,lg,xl,2xl}`（均按 `calc(Xpx * var(--mio-density))` 缩放） | `p-mio-*` / `m-mio-*` / `gap-mio-*` / `var(--mio-space-*)` | `MaterialTheme.mioSpacing.*` | `2/4/6/8/10/12/16/20/24`（`density=1`） |
| **G4** | 标准图标 | `--mio-icon-{xs,sm,md,lg,xl}` | `w-mio-icon-*` / `h-mio-icon-*` / `size-mio-icon-*` | `MaterialTheme.mioIcons.*` | `14/16/18/20/22px` · `14/16/18/20/24dp` |
| **G5** | 控件高度 | `--mio-control-h-{xs,sm,md,lg}` · `--mio-top-bar-inset` | `h-mio-control-{xs,sm,md,lg}` | `MaterialTheme.mioControls.*` | `28/32/36/40` · 顶栏 `54px` / 创建条 `56dp` |
| **G6** | 弹层上限 | `--mio-dialog-ideal-{sm,md,lg,max-h}` · `--mio-popover-ideal-{sm,md,lg,max-h}` | 经 L2 护栏消费：`--mio-dialog-w-*` / `--mio-dialog-max-h` / `--mio-popover-w-*` / `--mio-popover-max-h` | `MaterialTheme.mioControls.{dialogMaxWidth*,popoverMaxHeight}` | Desktop Dialog `376/460/600px`（高 `720px`）· Popover `260/300/360px`（高 `420px`）；Android Dialog `360/460/560dp` · Popover 高 `420dp` |
| **G7** | 描边粗细 | `--mio-border-{hairline,strong}` | `var(--mio-border-hairline)` / `var(--mio-border-strong)` | `MaterialTheme.mioBorders.{hairline,strong}` | `1px / 2px` · `1.dp / 2.dp` |

### 2.2 系统固定护栏（L2，声明于 `tokens.css` 与 `Dimens.kt`）

- **最小触控热区**：`--mio-touch-min: 44px`（`h-mio-touch` / `min-h-mio-touch`）与 `Dimens.touchTargetMin = 44.dp`（符合 WCAG / HIG 触控下限）。
- **视口边距与安全区**：`--mio-viewport-edge-gap: 12px`（与 `layers.ts` 中 `VIEWPORT_EDGE_GAP_PX` 保持同值，参与 `--mio-popover-w-*` 计算）、`--mio-safe-top`、`--mio-safe-bottom`。
- **弹层防溢出流体护栏**：
  - `--mio-dialog-w-sm: min(calc(100vw - var(--mio-space-2xl)), var(--mio-dialog-ideal-sm))`
  - `--mio-dialog-w-md: min(calc(100vw - var(--mio-space-2xl)), var(--mio-dialog-ideal-md))`
  - `--mio-dialog-w-lg: min(calc(100vw - var(--mio-space-2xl)), var(--mio-dialog-ideal-lg))`
  - `--mio-dialog-max-h: min(85dvh, var(--mio-dialog-ideal-max-h))`
  - `--mio-popover-w-{sm,md,lg}: min(var(--mio-popover-ideal-*), calc(100vw - var(--mio-viewport-edge-gap) * 2))`
  - `--mio-popover-max-h: min(68dvh, var(--mio-popover-ideal-max-h))`

---

## 3. 多套 UI 风格扩展方式

当前已内置 Desktop 3 套（`mio_fluid` / `mio_neumorphism` / `mio_liquid_glass`）与 Android 4 套（`mio_classic` / `mio_floating` / `mio_neumorphism` / `mio_liquid_glass`）风格骨架，完整的 4 通道光学管线见 [optical-surface-and-stylekits.md](optical-surface-and-stylekits.md)。新增一套风格骨架的步骤如下：

- **Desktop / Web**：
  1. 内置风格在 `desktop/src/designsystem/theme/kits/` 下提供纯 `:root[data-style-kit="<style-id>"]` 变量表并在 `index.css` / `styleKits.ts` 登记；运行期动态扩展或导入的自定义风格可直接调用 `registerStyleKit(def)`，由 `styleKitCssCompiler.ts` 在 `<style id="mio-dynamic-style-kits">` 中生成并注入对应的 G1~G7、密度与动效变量，无需手写静态 CSS 文件；
  2. 运行期切换由 `applyStyleKitToDocument()` 同步更新根节点 `data-style-kit` / `data-shell-variant` / `data-group-card` / `data-corner-curve` / `data-canvas-theme` 属性，无内联样式覆盖与重排闪烁；`Popover` 动态读取 `--mio-radius-xl` 并遵循 `prefers-reduced-motion`，`Select` 动态读取 `--mio-popover-ideal-max-h`。
- **Android**：
  1. 内置或运行期动态扩展风格均通过 `MioStyleKits.register(kit)` 登记 `MioStyleKit`（含 `shapes`、`spacing`、`icons`、`controls`、`borders` 五个 `@Immutable` 数据块，四角圆角统一经 `shapes.shapeFor(topStart, topEnd, bottomEnd, bottomStart)` 响应 `Circular` / `Squircle` 曲率）；
  2. `MioTheme` 通过 `LocalMioStyleKit`（`staticCompositionLocalOf`）向下派发，`toMaterialShapes()` 自动映射 `extraSmall` / `small` / `medium` / `large`。

---

## 4. 双端静态尺寸门禁与组件布局约束

### 4.1 Desktop / Web 门禁与 CSS 层叠约定

- **`hardcodedSizeLeaks`（第 23 项）、`styleSocketLeaks`（第 24 项）与 `rawImgLeaks`（第 25 项）门禁（`desktop/scripts/check-gates.mjs`）**：
  - 第 23 项扫描全仓 TSX 与非 Token / 非风格套件 CSS（支持嵌套 `@media` 解析与 CSS 字符串内 `"//"` 保护），拦截裸字号 `text-[Npx]`、裸圆角 `rounded-[Npx]` 及未走槽位的裸像素尺寸，CSS 中仅放行 `--mio-*` 与 `--_*` 变量声明；
  - 第 24 项校验风格套件隔离边界：`designsystem/theme/` 外禁止硬编码具体风格 ID、`baseKind` 材质判断或 `--mio-neu-*`/`--mio-lg-*`/`.mio-neu-*`/`.mio-lg-*` 预设前缀，`kits/*.css` 严禁出现任何非 `:root` 选择器（100% 纯化为变量表），`surfaces.css` 仅消费能力属性；
  - 第 25 项校验图片错误回退边界（禁止无回退的裸 `<img>`）；
  - 契约单测：`desktop/tests/styleKitDimensionSlots.test.tsx` 校验全部 `kits/*.css` 与 `STYLE_KITS` 的 G1~G7 变量一致性、全仓 `--mio-*` 引用完整性及 Gate #23/#24 正反例自测。
- **Tailwind v4 层级与组件私有变量约定**：
  - `controls.css` 与 `controlSockets.css` 中的控件基类统一放入 `@layer components`，消费 `tokens.css` 声明的标准化 `--mio-*` 语义令牌，避免压过 Tailwind v4 `@layer utilities`；`IconButton`、`Button`、`EmptyState`、`TextInput` 设有级联互斥保护；
  - `base.css`、`controls.css`、`surfaces.css`、`swatchDeck.css`、`markdown.css` 中跨模块刻度统一引用 `var(--mio-*)`，单组件内部几何（如 `TactileSwitch` 的 `--_switch-*`、`lockscreen.css` 带 `clamp()` 的 `--_capsule-w` / `--_capsule-h`）声明为选择器顶部的 `--_*` 私有变量；
  - 响应式弹层与浮层：`LockScreenThemeBackdrop` 使用 `fixed inset-0`，锁屏舞台与弹层采用 `flex-direction: column` + 子项 `margin: auto` 防止横屏或软键盘顶起时裁切顶部；登录/OOBE 弹层消费 `min(100%, var(--mio-dialog-w-sm))` + `var(--mio-dialog-max-h)` + `overflow-y: auto`；`SessionConfigModal`、`UserProfileModal`、`ConfirmDialog`、`HostDirectoryBrowserPanel` 固定头部 `shrink-0` 与内容区 `min-h-0 flex-1 overflow-y-auto`；`Select` 向上展开采用 CSS `bottom` 锚定，并与 `Popover`、`PetQuickPanels` 共享视口碰撞上限。

### 4.2 Android `dimensGate` 与大容器自适应约定

- **`dimensGate`（`tools/dimens_gate.py`）与 `styleSocketGate`（`tools/style_socket_gate.py`）静态门禁（均接入 Gradle `qualityCheck`）**：
  - `dimensGate` 使用模板感知的 Kotlin 词法扫描器剥离注释、常规字符串、4+ 引号原始字符串及 `${...}` 嵌套表达式，按作用域栈清零生产函数体/类体/内联 Lambda 内的裸 `.dp`/`.sp`/`Dp(...)`；
  - `styleSocketGate` 拦截业务模块调用未接插槽的裸 Material3 控件（`Switch`/`Slider`/`FilterChip`/`Button`/`AlertDialog`/`ModalBottomSheet`/`Card`/`OutlinedTextField` 等，含尾随 Lambda 与别名/全限定调用）、具体风格 ID / `SurfaceBaseKind.*` / `.isGlass` 基底特判、`rememberMonolithColors` / `rememberLiquidGlassColors` 泄漏与 `solidStyle(` 绕过；
  - 配套测试：`tools/test_gates.py` 门禁正反例自测与 `client/designsystem/.../MioStyleKitDimensionSlotsTest.kt` 契约单测。
- **弹层与侧栏 Modifier 顺序约定**：
  - `HostDirectoryBrowserPanel`、`DrawerWorkspaceBar`、`ShellApprovalDialog` 等大容器统一采用 `.padding(horizontal = ...).widthIn(max = ...).fillMaxWidth()`（`fraction = 1f`，不使用 `< 1f` 比例叠乘），保证窄分屏不裁切、宽屏受 `max` 约束居中。
