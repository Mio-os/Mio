> **状态**：CANONICAL · **最后核对**：2026-12-23 · **覆盖范围**：Desktop/Web (`desktop/src/designsystem/theme/`) 与 Android (`client/designsystem/.../theme/`) UI 风格尺寸槽位契约、四层归属标准与门禁体系

# UI 风格尺寸槽位契约与四层归属标准

Mio 三层正交外观架构（**骨相 `StyleKit` × 面料 `SurfacePack` × 色彩 `ColorTheme`**）将全局几何尺寸抽象为**可随 UI 风格整套替换的槽位契约（Slot Contract）**，而非静态常量上帝对象。业务页面与公共组件只消费抽象槽位名；新增第二套 UI 风格时，仅需替换一份风格槽位文件（Desktop/Web `kits/<id>.css`）或预设对象（Android `MioStyleKit`），无需修改业务页面。

---

## 1. 四层归属边界（先定义再使用，严禁裸写魔法数）

| 层级 | 归属职责 | 风格切换是否可替换 | Desktop / Web 落点 | Android 落点 |
|---|---|---|---|---|
| **L1. 风格几何槽位（StyleKit Slots）** | 跨 ≥ 2~3 模块共享且随风格联动的几何标尺（G1~G7 + 动效 + 外壳） | **可整套替换** | `kits/<style-id>.css` + `index.css` (`@theme inline`) + `styleKits.ts` | `MioStyleKit` (`@Immutable` 块) + `MaterialTheme.mio*` (`LocalMioStyleKit`) |
| **L2. 系统硬底线（Fixed Invariants）** | 响应式断点、触控热区下限（44px/44dp）、安全区与弹层防爆屏 `min()` 外壳护栏 | **锁死不可破坏** | `tokens.css` (`--mio-touch-min` / `--mio-viewport-edge-gap` / `--mio-safe-*` / `--mio-dialog-w-*` / `--mio-popover-w-*`) | `Dimens` 系统底线常量 + `WindowInsets` / `widthIn().fillMaxWidth()` 边界 |
| **L3. 组件私有变量（Component Private）** | 仅属单个独立组件内部结构的解剖几何（锁屏胶囊、色板扇形卡、开关滑块、小地图、画布节点） | 默认私有自洽 | 组件选择器内 Lea Verou `--_xxx` 伪私有变量（≥ 100px 必带 `clamp()`） | 组件文件顶部命名 `private val`（大容器须带窄屏/横屏约束） |
| **L4. 算法与引擎阈值** | 滚动吸底判定、拖拽关闭距离、虚拟列表估算块高等纯工程常量 | 与风格无关 | 算法文件顶部 `const`（含 `layers.ts` 碰撞间隙常量） | 算法文件顶部 `private val` |

---

## 2. 全局风格槽位契约字典（G1~G7）

### 2.1 可替换槽位（风格 1 `mio_fluid` / `Classic` 默认填值）

| 编号 | 类别 | Desktop CSS 变量（`kits/mio-fluid.css`） | Desktop Tailwind v4 语义类 | Android 槽位（`MaterialTheme.*`） | 默认基准 |
|---|---|---|---|---|---|
| **G1** | 排版字阶 | `--mio-text-{2xs,xs,sm,base,md,lg,xl,2xl}` | `text-mio-{2xs,xs,sm,base,md,lg,xl,2xl}` | `MaterialTheme.typography.*` | `10.5/11.5/12.5/13/14.5/16/20/24px` |
| **G2** | 骨相圆角 | `--mio-radius-{xs,sm,md,lg,xl,pill}` | `rounded-mio-{xs,sm,md,lg,xl,pill}` | `MaterialTheme.mioShapes.*` + `MaterialTheme.shapes` | `6/9/12/16/20/9999px` · `6/8/12/16/20/4dp` |
| **G3** | 间距韵律 | `--mio-density` · `--mio-space-{2xs,xs,sm,md,compact,base,lg,xl,2xl}`（均按 `calc(Xpx * var(--mio-density))` 联动） | `p-mio-*` / `m-mio-*` / `gap-mio-*` / `var(--mio-space-*)` | `MaterialTheme.mioSpacing.*` | `2/4/6/8/10/12/16/20/24`（`density=1`） |
| **G4** | 标准图标 | `--mio-icon-{xs,sm,md,lg,xl}` | `w-mio-icon-*` / `h-mio-icon-*` / `size-mio-icon-*` | `MaterialTheme.mioIcons.*` | `14/16/18/20/22px` · `14/16/18/20/24dp` |
| **G5** | 控件高度 | `--mio-control-h-{xs,sm,md,lg}` · `--mio-top-bar-inset` | `h-mio-control-{xs,sm,md,lg}` | `MaterialTheme.mioControls.*` | `28/32/36/40` · 顶栏 `54px` / 创建条 `56dp` |
| **G6** | 弹层上限 | `--mio-dialog-ideal-{sm,md,lg,max-h}` · `--mio-popover-ideal-{sm,md,lg,max-h}` | 经 L2 护栏消费：`--mio-dialog-w-*` / `--mio-dialog-max-h` / `--mio-popover-w-*` / `--mio-popover-max-h` | `MaterialTheme.mioControls.{dialogMaxWidth*,popoverMaxHeight}` | Desktop Dialog `376/460/600px`（高 `720px`）· Popover `260/300/360px`（高 `420px`）；Android Dialog `360/460/560dp` · Popover 高 `420dp` |
| **G7** | 描边粗细 | `--mio-border-{hairline,strong}` | `var(--mio-border-hairline)` / `var(--mio-border-strong)` | `MaterialTheme.mioBorders.{hairline,strong}` | `1px / 2px` · `1.dp / 2.dp` |

### 2.2 系统硬底线护栏（L2，声明于 `tokens.css` 与 `Dimens.kt`）
- **最小触控热区**：`--mio-touch-min: 44px`（`h-mio-touch` / `min-h-mio-touch`）/ `Dimens.touchTargetMin = 44.dp`（WCAG / HIG 底线）。
- **视口边距与安全区**：`--mio-viewport-edge-gap: 12px`（与 `layers.ts` `VIEWPORT_EDGE_GAP_PX` 同值，直接参与 `--mio-popover-w-*` 计算）、`--mio-safe-top` / `--mio-safe-bottom`。
- **弹层防溢出流体护栏**：
  - `--mio-dialog-w-sm: min(calc(100vw - var(--mio-space-2xl)), var(--mio-dialog-ideal-sm))`
  - `--mio-dialog-w-md: min(calc(100vw - var(--mio-space-2xl)), var(--mio-dialog-ideal-md))`
  - `--mio-dialog-w-lg: min(calc(100vw - var(--mio-space-2xl)), var(--mio-dialog-ideal-lg))`
  - `--mio-dialog-max-h: min(85dvh, var(--mio-dialog-ideal-max-h))`
  - `--mio-popover-w-{sm,md,lg}: min(var(--mio-popover-ideal-*), calc(100vw - var(--mio-viewport-edge-gap) * 2))`
  - `--mio-popover-max-h: min(68dvh, var(--mio-popover-ideal-max-h))`

---

## 3. 多套 UI 风格落地与扩展步骤

目前已落盘 **Desktop 3 套**（`mio_fluid` / `mio_neumorphism` / `mio_liquid_glass`）与 **Android 4 套**（`mio_classic` / `mio_floating` / `mio_neumorphism` / `mio_liquid_glass`），完整光学 4 通道流水线与示例见 [optical-surface-and-stylekits.md](optical-surface-and-stylekits.md)。继续扩展新风格仅需：

1. **Desktop / Web**：在 `desktop/src/designsystem/theme/kits/` 新增 `<style-id>.css`，在 `:root[data-style-kit="<style-id>"]` 内覆写 G1~G7 槽位（仅改 `--mio-density` 即可按比例联动全部 `--mio-space-*`），并在 `index.css` 引入、`styleKits.ts` 注册 `StyleKitDefinition` 即可；切风格由 `applyStyleKitToDocument()` 仅切 `data-style-kit` / `data-shell-variant` / `data-group-card` / `data-corner-curve` 属性完成，零内联覆写、零闪烁；`Popover` 动态读取 `--mio-radius-xl`，`Select` 动态读取 `--mio-popover-ideal-max-h`。
2. **Android**：在 `MioStyleKits` 新增 `MioStyleKit` 预设对象，覆盖 `shapes` / `spacing` / `icons` / `controls` / `borders` 五个 `@Immutable` 块即可；`MioTheme` 通过 `LocalMioStyleKit`（`staticCompositionLocalOf`）向下派发，`toMaterialShapes()` 完整映射 `extraSmall`/`small`/`medium`/`large`，整树零多余重组切换。

---

## 4. 阶段落地状态与机械门禁记录

- **阶段一（底座就绪）**：双端 G1~G7 槽位契约、系统硬底线、`kits/mio-fluid.css`、`@theme inline` 映射、`LocalMioStyleKit` 五组 `@Immutable` 块与跨端契约单测（`desktop/tests/styleKitDimensionSlots.test.tsx` + `client/designsystem/.../MioStyleKitDimensionSlotsTest.kt`）已落盘并编译通过。
- **阶段二（Desktop/Web 全局槽位清零 + 第 23 条门禁）**：全仓 TSX 文件完成收口——清零全部裸字号 `text-[Npx]` → `text-mio-*`、裸圆角 `rounded-[Npx]` → `rounded-mio-*`、间距/图标/控件高/弹层/浮层/安全区裸写 → 风格槽位与 L2 护栏，`IconButton`/`Button`/`EmptyState`/`TextInput` 加入 Tailwind v4 级联互斥保护，`TactileSwitch` 私有几何迁入 `controls.css`（`--_switch-*`），`Popover`/`Select`/`PetQuickPanels` 同步视口碰撞与实测上限；`desktop/scripts/check-gates.mjs` 升级至 **23 条架构门禁**（新增 `hardcodedSizeLeaks` 并封堵 Gate #14 `2xl` 漏检，配套正反例自测）。
- **阶段三（Android 生产裸 `.dp`/`.sp` 清零 + Gradle `dimensGate`）**：全仓生产 Kotlin 文件（覆盖 `app`/`client`/`feature`/`platform`）完成收口——清零全部裸 `.sp` 与生产函数体内裸 `.dp`（全局共享量迁移至 `MaterialTheme.mioSpacing/mioShapes/mioIcons/mioControls/mioBorders` 与 `Dimens`，单组件专属几何提为文件顶层命名 `private val`）；`tools/dimens_gate.py`（由 `build.gradle.kts` `dimensGate` 任务调用并接入 `qualityCheck`，配套 `tools/test_gates.py` 真实正反例行为自测）以完整模板感知 Kotlin 词法扫描器剥离注释/字符串/4+ 引号原始串/`${...}` 嵌套表达式，按作用域栈仅放行文件顶层、顶层 `object` 与 `companion object` 命名 `val`（拦截函数体/类体/内联 Lambda 与 `.5.dp`/`1_000.dp`/`(-12).dp`/`Dp(value = 12f)`）。
- **阶段四（组件私有变量 `--_xxx` + 大容器响应式 + CSS 尺寸门禁）**：
  - `lockscreen.css` 全面改造为组件私有 `--_capsule-w` / `--_capsule-h`（`clamp()` 响应式边界），外层滚动舞台与弹层改用 `flex-direction: column` + 子项 `margin: auto` 防横屏/键盘截顶，`LockScreenThemeBackdrop` 升级为 `fixed inset-0` 防滚动断底，登录/OOBE 弹层消费 `min(100%, var(--mio-dialog-w-sm))` + `var(--mio-dialog-max-h)` + `overflow-y: auto`；
  - `base.css`、`controls.css`、`surfaces.css`、`swatchDeck.css`、`markdown.css` 统一将共享刻度/描边改用 `var(--mio-*)`、单组件解剖几何提为选择器顶部 `--_*` 私有变量；
  - Android `HostDirectoryBrowserPanel`、`DrawerWorkspaceBar`、`ShellApprovalDialog` 统一采用 `.padding(horizontal = ...).widthIn(max = ...).fillMaxWidth()`（`fraction = 1f`，避免 `< 1f` 叠乘缩窄）正确 Modifier 顺序，消除窄分屏裁切与宽屏失效；
  - Desktop `controls.css` 控件基类统一包入 `@layer components` 防压过 Tailwind v4 `@layer utilities`，`Select` 向上展开改用 CSS `bottom` 锚定，`SessionConfigModal`/`UserProfileModal`/`ConfirmDialog`/`HostDirectoryBrowserPanel` 补齐 `shrink-0` 与 `min-h-0 flex-1 overflow-y-auto`；第 23 条门禁 `hardcodedSizeLeaks` 同步覆盖 TSX 与非 Token/非风格套件 CSS（含嵌套 `@media` 与 CSS 串内 `"//"` 保护，仅放行 `--mio-*` 与 `--_*` 变量声明）。
