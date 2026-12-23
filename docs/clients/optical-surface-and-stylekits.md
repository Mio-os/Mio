> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：Desktop/Web 与 Android 共用的 4 通道光学表面管线、新拟态（`mio_neumorphism`）与液态玻璃（`mio_liquid_glass`）风格骨架实现及接入规范

# 4 通道光学底座与多风格 StyleKit 规范

Mio 的外观系统由「风格骨架 (`StyleKit`) × 光学表面 (`SurfacePack`) × 色彩方案 (`ColorTheme`)」三层正交组合驱动。本文说明双端共用的 4 通道光学渲染流水线，以及新拟态（`mio_neumorphism`）与液态玻璃（`mio_liquid_glass`）两套风格骨架的实现架构、跨层约束与测试索引。

---

## 1. 4 通道共用光学流水线

无论是哑光一体压模的新拟态表面，还是高透折射的液态玻璃表面，Desktop 与 Android 均通过同一条无组合分支（零 `if (kit == ... && pack == ...)` 特判）的 4 通道纯函数流水线合成：

```text
Channel 1: Outer Shadows  ->  Channel 2: Fill / Blur / Grain  ->  Channel 3: Inner Shadows  ->  Channel 4: Directional Rim Stroke
```

| 通道 | 职责 | 新拟态 (`Monolith`) 参数示例 | 液态玻璃 (`LiquidGlass`) 参数示例 |
|---|---|---|---|
| **Ch1 外阴影** | 抬离画布与方向投影 | 左上亮外影 `-7,-7,15` + 右下同色相暗外影 `+7,+7,15` | 悬浮岛柔和中性接触影；内容卡片无厚重外影 |
| **Ch2 填充/模糊** | 表面基底光学 | 100% 不透明同色母板（浅色 `L≈91%` / 深色 `L≈20%`） | 控制岛无色高透模糊（`22px`）；正文与设置卡采用高对比实底 |
| **Ch3 内阴影** | 凹陷深度与内壁反光 | `Inset` 槽位（代码块、输入槽、开关导轨）双内影 `inset ±4,9` | 悬浮岛顶边 `1px` 内高光 + 底边 `0.5px` 微焦散回光 |
| **Ch4 方向微边** | 轮廓清晰度与弱光边界 | `135°` 斜面微高光描边（无伪元素，不干扰子元素定位） | 无色镜面微亮边；Android 悬浮栏直连 `kyant.backdrop` 折射 |

---

## 2. 新增 StyleKit 接入步骤

1. **声明光学表面基底（`SurfaceBaseKind`）与默认配方**：
   - 在 Desktop [surfaceEngine.ts](../../desktop/src/designsystem/theme/surfaceEngine.ts) 与 Android [SurfacePackRecipe.kt](../../client/datastore/src/main/java/com/mine/mio/core/model/SurfacePackRecipe.kt) 中同构登记基底枚举与内置 `SurfacePackRecipe`；
   - 由 `composeSurfacePack` / `composeSurfaceSpec` 按槽位拓扑自动合成 4 通道参数，不编写针对「特定骨架 + 特定表面」的硬编码分支。
2. **声明风格骨架几何与拓扑（`StyleKit`）**：
   - Desktop：在 [styleKits.ts](../../desktop/src/designsystem/theme/styleKits.ts) 注册 `StyleKitDefinition`（含 `shellVariant`、`groupCardVariant`、`cornerCurve` 及含 `inset` 在内的 9 槽拓扑），在 `kits/<style-id>.css` 覆写 G1~G7 几何槽位与控件交互态，并在 [ShellFrameHost.tsx](../../desktop/src/shell/ShellFrameHost.tsx) 登记窗口外壳；
   - Android：在 [MioStyleKit.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/MioStyleKit.kt) 注册 `MioStyleKit`（含 `pageChrome`、`shapes.bubbleTailCorner`、`groupCardVariant`、`cornerCurve` 及含 `Pill` / `Inset` 在内的 14 槽拓扑），`CardGroup` 与 `TurnProcessPill` 自动按槽位切换外观。
3. **画布与壁纸非破坏性边界**：
   - 当某套表面要求纯色母板画布（`canvasMode == "monolith"`）时，仅在渲染层暂挂壁纸展示，不修改或清空用户已保存的云端与本机壁纸存档，切回其他风格后立即恢复展示。

---

## 3. Desktop / Web 光学引擎与外壳实现

### 3.1 色学派生与光影计算（[surfaceLighting.ts](../../desktop/src/designsystem/theme/surfaceLighting.ts)）

- **`deriveMonolithPalette(palette, isDark)`**：由当前主题色板派生新拟态唯一母板底色：
  - 浅色模式从 `mix(surfaceHigh, surfaceContainer, 0.35)` 起步，将感知亮度 `srgbPerceptualLuma` 钳位在 `[0.88, 0.925]`（避免 `#FFFFFF` 纯白导致左上高光不可见）；
  - 深色模式从 `surfaceHigh` 起步，将感知亮度钳位在 `[0.155, 0.22]`（避免 `#000000` 纯黑导致右下暗影消失）；
  - 同步按母板色相派生高光/暗影色、135° 斜面微边（`--mio-neu-rim-light/dark`）与 2px 双线物理蚀刻色（`--mio-neu-etch-dark/light`）。
- **`deriveLiquidGlassPalette(palette, isDark)`**：派生无色光学水晶控制层（浅色 `rgba(255,255,255,0.68)`、深色 `rgba(38,38,42,0.68)`）与高对比内容层（浅色 `#FFFFFF`、深色 `#000000` OLED 画布衬托炭灰实底卡片）。
- **槽位规格与颗粒烘焙**：`buildMonolithSlotSpecs`、`buildLiquidGlassSlotSpecs` 配合 `MONOLITH_ELEVATION_SHADOW_MAP` 与 `LIQUID_GLASS_ELEVATION_SHADOW_MAP` 提供 6 档高度阴影映射与通道 4 无伪元素斜面背景图；`buildSlotGrainImage` 负责离屏 Canvas 静态颗粒贴图烘焙。

### 3.2 9 槽表面合成与 CSS 层叠约束（[surfaceEngine.ts](../../desktop/src/designsystem/theme/surfaceEngine.ts) · [surfaces.css](../../desktop/src/designsystem/theme/surfaces.css)）

- **类型与预设**：`SurfaceBaseKind` 支持 `"solid" | "grain" | "glass" | "monolith" | "liquid_glass"`，`SurfaceCanvasMode` 支持 `"monolith"`；内置 5 套表面配方包（含 `neumorphism` 与 `liquid_glass`）。
- **零特判合成与变量派发**：`composeSurfacePack(materialPack, styleKit)` 按 `materialPack.elevationShadows[topology.elevation]` 与 `topology.translucency` 合成，并将 `inset` 投影档位接入内嵌槽；`buildComposedSlotCssVars` 派发 `--mio-slot-<key>-bg-image` 与 `--mio-slot-bg-{repeat,size,origin,clip}`。
- **CSS 定位与混搭级联规则**：
  - `surfaces.css` 不在 `.mio-slot-*` 上声明 `position: relative`，对不透明母板采用 `background-origin: border-box; background-clip: padding-box, border-box` 绘制无伪元素的 135° 斜面微边；
  - `.mio-surface-opaque` 与画布底色规则保证 `monolith` 声明晚于 `mio_liquid_glass`，使「液态玻璃风格骨架 + 一体压模光学表面」正交混搭时由母板不透明底色胜出。

### 3.3 风格骨架注册与套件 CSS

相关源码：[styleKits.ts](../../desktop/src/designsystem/theme/styleKits.ts) · [presets.ts](../../desktop/src/designsystem/theme/presets.ts) · [kits/mio-neumorphism.css](../../desktop/src/designsystem/theme/kits/mio-neumorphism.css) · [kits/mio-liquid-glass.css](../../desktop/src/designsystem/theme/kits/mio-liquid-glass.css) · [index.css](../../desktop/src/designsystem/theme/index.css)

- **注册与 DOM 属性派发**：
  - 定义 `StyleKitId = "mio_fluid" | "mio_neumorphism" | "mio_liquid_glass"`、`ShellVariant = "folder_frame" | "monolith_slab" | "floating_islands"`、`GroupCardVariant`（`split` / `single_etched` / `single_hairline_inset`）与 `CornerCurve`（`circular` / `squircle`）；
  - `applyStyleKitToDocument` 写入 `data-style-kit` / `data-shell-variant` / `data-group-card` / `data-corner-curve`；`applyMioThemeToDocument` 派发 `--mio-neu-*`、`--mio-lg-*` 与保证对比度的 `--mio-user-bubble-fg`。
- **`kits/mio-neumorphism.css`**：
  - 覆写宽松密度 `--mio-density: 1.08`、`--mio-radius-xs: 10px`（放大气泡尾角以防左上高光受挤压）及 G1~G7 刻度；
  - 控件皮肤：`.mio-btn-primary` 与 `.mio-btn-secondary` 保持 100% 同色母板外凸 + 135° 斜面微边，`:active` 按压转为内凹，`primary` 通过 `::before` 点亮 5px 主题色指示灯；`.mio-win-btn:hover` 覆写悬停态以保留 135° 斜面；`.mio-tactile-switch` 采用内凹导轨 + 外凸圆珠 + 中心 5px LED；`.mio-field`、`.mio-select-field`、`.mio-number-field`、`.mio-segmented-track` 统一为内凹槽；
  - 分组凹缝：`.mio-group-divided` 使用 `border-image` 绘制无伪元素的 2px 双线物理蚀刻凹缝，并显式置 `border-bottom: 0` 清除 Tailwind v4 `divide-y`（`> :not(:last-child)`）产生的叠线。
- **`kits/mio-liquid-glass.css`**：
  - 覆写紧凑密度 `--mio-density: 0.96` 与紧凑圆角刻度，并通过 `@supports (corner-shape: squircle)` 为 `data-corner-curve="squircle"` 渐进增强超椭圆曲率；
  - 提供无色水晶悬浮岛 `.mio-lg-island` / `.mio-lg-active-pill`、44×26px 比例开关、纯白/炭灰滑块分段槽，以及 `.mio-group-divided` 左侧 16px 缩进的 0.5px 发丝分割线（同样置 `border-bottom: 0` 避免与 `divide-y` 双线重叠）。
- **引入顺序**：两套套件 CSS 在 `index.css` 中位于 `controls.css` 之后，利用 Tailwind v4 级联顺序覆盖默认控件样式，不使用静态 `will-change` 或滥用 `!important`。

### 3.4 三套桌面外壳、分组卡片与设置预览

- **平顶一体面板外壳（[DesktopMonolithFrame.tsx](../../desktop/src/shell/DesktopMonolithFrame.tsx)）**：取消文件夹 S 曲线裁切，采用整窗单一母板画布、2px 顶部蚀刻底缝与居中内凹导航胶囊槽（选中项同色外凸并点亮 5px LED），复用 `useDesktopWindowChrome`。
- **无框悬浮水晶岛外壳（[DesktopFloatingIslandsFrame.tsx](../../desktop/src/shell/DesktopFloatingIslandsFrame.tsx)）**：全窗铺底画布（支持壁纸、渐变与 OLED `#000000` 深色纯底），顶栏拆分为三枚分离式无色光学水晶悬浮岛。
- **外壳派发与移动端（[ShellFrameHost.tsx](../../desktop/src/shell/ShellFrameHost.tsx) · [MobileShellFrame.tsx](../../desktop/src/shell/MobileShellFrame.tsx)）**：`SHELL_FRAME_REGISTRY` 注册全部 3 套外壳；移动端在 `monolith` 模式下同步暂挂壁纸渲染。
- **设置页与分组组件（[CardGroup.tsx](../../desktop/src/designsystem/components/CardGroup.tsx) · [SegmentedPill.tsx](../../desktop/src/designsystem/components/SegmentedPill.tsx) · [PreferenceUiStyleCard.tsx](../../desktop/src/features/settings/PreferenceUiStyleCard.tsx) · [PreferenceBackgroundCard.tsx](../../desktop/src/features/settings/PreferenceBackgroundCard.tsx)）**：`CardGroup` 挂载语义类 `.mio-group-shell` / `.mio-group-divided`；外观设置卡片按 `shellVariant` 渲染 3 列迷你窗口骨架（`sm:grid-cols-3`，卡片底色消费 `bg-[var(--mio-slot-card-bg)]`）；背景设置卡片在新拟态模式下通过顶部 `StatusBanner` 提示壁纸已暂挂展示且原存档保留。

---

## 4. Android 光学引擎与组件适配实现

### 4.1 数据模型与光学色学算子

相关源码：[SurfacePackRecipe.kt](../../client/datastore/src/main/java/com/mine/mio/core/model/SurfacePackRecipe.kt) · [EffectSettings.kt](../../client/datastore/src/main/java/com/mine/mio/core/model/EffectSettings.kt) · [SurfaceOpticalMath.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/SurfaceOpticalMath.kt)

- **配方与默认映射**：`SurfaceBaseKind` 包含 `Monolith` 与 `LiquidGlass`；内置 5 套表面配方含 `SurfacePackRecipes.Neumorphism` 与 `LiquidGlass`；`defaultForStyleKit` 映射全部 4 套风格骨架并持久化每套骨架的独立表面记忆。
- **线性 sRGB 色学与连续曲率圆角**：`SurfaceOpticalMath.kt` 与 Desktop `surfaceLighting.ts` 保持 1:1 同构，使用显式 sRGB 线性混色 `mixSrgb`（规避 Compose `lerp(Color)` 走 Oklab 非线性插值带来的 sRGB 明度钳位偏差），并提供支持四角不对称半径与 RTL 镜像的 G2 连续曲率形状 `ContinuousRoundedCornerShape`。

### 4.2 4 通道渲染原语与 14 槽拓扑合成

相关源码：[SurfaceSpec.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/SurfaceSpec.kt) · [SurfaceStyle.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/SurfaceStyle.kt) · [SurfaceModifier.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/SurfaceModifier.kt) · [ViewportClampedGlassSurface.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/ViewportClampedGlassSurface.kt) · [MioStyleKit.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/MioStyleKit.kt) · [SurfaceSpecPacks.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/SurfaceSpecPacks.kt) · [SurfaceEngine.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/SurfaceEngine.kt)

- **4 通道规格**：`SurfaceSpec` 与 `SurfaceStyle` 承载 `outerShadows`、`innerShadows`、`rimStroke`（`Uniform` / `DirectionalBevel`）及 `Monolith*` / `LiquidGlass*` `ColorSpec`；`SurfaceStyle.untinted()` 同步清零全部 4 通道。
- **硬件加速修饰符与绘制层序**：
  - `SurfaceModifier.kt` 基于 Compose BOM `2026.11.01` 原生 `Modifier.dropShadow` 与 `Modifier.innerShadow` 封装 `applyOuterShadows`、`applyInnerShadows`、`applyRimStroke`（135° `Brush.linearGradient` 斜面描边；`directionalBevelStroke` 与 `segmentStroke` 均带 `<= 0.5f` / 0dp 早退保护，防止 0dp 折叠态构造退化 `LinearGradient(0,0,0,0)`）；
  - `Modifier.surface` 与 `ViewportClampedGlassSurface` 的 `Dynamic`、`PassthroughTint`、`PreBlurredImage` 三分支统一复用上述三原语；在 `ViewportClampedGlassSurface` 的 `Dynamic` 与 `PreBlurredImage` 分支中，`applyInnerShadows` 挂载于前景内容层 `Box` 而非外层 `Layout`（因 `SimpleInnerShadowNode.draw()` 先于 `drawContent()` 执行，挂在外层会被背景模糊子层遮盖内高光）。
- **14 槽拓扑与画布辅助方法**：
  - 包含第 14 槽 `SurfaceSlot.Pill`、`GroupCardVariant`（`Split` / `SingleEtched` / `SingleHairlineInset`）、`CornerCurve`（`Circular` / `Squircle`）及 `shapes.bubbleTailCorner`；内置 `Classic`、`Floating`、`Neumorphism`、`LiquidGlass` 4 套风格骨架；
  - `SurfaceEngine.isGlass` 同时覆盖 `Glass` 与 `LiquidGlass` 以激活 `kyant.backdrop` 折射；`SurfaceEngine` 同时提供 `isMonolith`、`userBubbleContentColor()` 以及统一 `SettingsClassicTopBar` / `SettingsLayout` / `TopLevelPage` / `HomeScreen` 画布底色的 `pageCanvasColor(fallback)`。

### 4.3 分组卡片、聊天气泡与 2×2 外观设置网格

- **三态分组卡片（[CardGroup.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/CardGroup.kt) · [CardGroupEntries.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/CardGroupEntries.kt)）**：按 `LocalMioStyleKit.current.shapes.groupCardVariant` 分流：
  - `Split`：保持 2dp 独立条目拼缝；
  - `SingleEtched`：将整组包裹在单个 `Modifier.surface(FoldedBox)` 外凸母板卡片内（外层不裁切外阴影，内层 `clip` 仅裁切点击涟漪），条目间以 2dp 双线蚀刻凹缝分隔；
  - `SingleHairlineInset`：包裹在超椭圆实底卡片内并以 16dp 缩进的 0.5dp 发丝线分隔（当正交混搭 `engine.isMonolith` 时自动切至 `engine.surface(FoldedBox)` 与蚀刻色发丝线）。
- **全局画布与平滑过渡（[Theme.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/Theme.kt)）**：`MioTheme` 按 `styleKit.id` 覆写 `background` / `surface`（新拟态使用母板底色，液态玻璃深色模式使用 OLED `#000000` 并将 `surfaceBright` 对齐无色水晶卡片底），同时保持 `surfaceContainer` 与 `surfaceContainerHigh` 原始槽位不变以保证下游色学派生同源，支持 360ms `animatedColorScheme` 明暗与主题过渡。
- **流程胶囊与气泡尾角（[TurnProcessPill.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/TurnProcessPill.kt) · [ChatTurnPresentation.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/ChatTurnPresentation.kt) · [BubbleParts.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/BubbleParts.kt) · [MessageBodyBubble.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/MessageBodyBubble.kt)）**：`TurnProcessPill` 统一消费 `SurfaceSlot.Pill` + `CircleShape`（新拟态下呈同色外凸小钮配 5dp 指示灯，液态玻璃下呈无色水晶胶囊）；`chatBubbleShape` 读取 `tailCorner = shapes.bubbleTailCorner`（新拟态放宽至 `11.dp`），`UserBodyBubble` 读取 `engine.userBubbleContentColor()`。
- **壁纸暂挂与 2×2 外观网格（[AssistantBackground.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/background/AssistantBackground.kt) · [SettingsBackgroundScreen.kt](../../feature/settings/src/main/java/com/mine/mio/feature/settings/SettingsBackgroundScreen.kt) · [VisualStyleSection.kt](../../feature/settings/src/main/java/com/mine/mio/feature/settings/component/VisualStyleSection.kt) · [StyleKitWireframeCard.kt](../../feature/settings/src/main/java/com/mine/mio/feature/settings/component/StyleKitWireframeCard.kt)）**：`isMonolith` 激活时聊天背景渲染纯母板底色且不改动壁纸存档，背景设置页顶部提示暂挂状态；外观设置页以 2×2 网格绘制 4 套迷你手机线框预览，卡片底色与圆角跟随 `LocalSurfaceEngine` 与 `shapes.shapeFor(...)`。

---

## 5. 自动化回归测试与经验归档索引

实现过程中沉淀的 Compose 内阴影层序、0dp 渐变退化、Tailwind v4 `divide-y` 冲突与正交混搭级联顺序等运行期陷阱均已归档至 [pitfalls.md](../guides/pitfalls.md)。对应自动化回归测试索引如下：

| 平台 | 测试文件 | 覆盖范围 |
|---|---|---|
| Desktop | [opticalSurfaceEngine.test.ts](../../desktop/tests/opticalSurfaceEngine.test.ts) | 5 套预设 + 5 组极端自定义 M3 种子色明度钳位边界、OLED 深色画布、3 套 StyleKit × 内嵌槽零模糊、`borderOpacity=0` 通道 4 退化与 DOM 属性派发 |
| Desktop | [styleKitDimensionSlots.test.tsx](../../desktop/tests/styleKitDimensionSlots.test.tsx) | 3 套 `kits/*.css` 与 `STYLE_KITS` 的 G1~G7 及 `--mio-density` 1:1 对齐、全仓 `--mio-*`（含 9 槽 `-bg-image`）零悬空引用扫描 |
| Desktop | [styleArchitecture.test.tsx](../../desktop/tests/styleArchitecture.test.tsx) | `ShellFrameHost` 三外壳派发、新拟态壁纸非破坏性暂挂与切回恢复、外观页 3 风格卡片与正交混搭级联回归 |
| Android | [SurfaceOpticalMathTest.kt](../../client/designsystem/src/test/java/com/mine/mio/core/designsystem/theme/style/SurfaceOpticalMathTest.kt) | 极端明暗输入钳位、线性 sRGB 混色、OLED 纯黑画布与 `ContinuousRoundedCornerShape` 轮廓 |
| Android | [SurfaceEnginePackTest.kt](../../client/designsystem/src/test/java/com/mine/mio/core/designsystem/theme/style/SurfaceEnginePackTest.kt) · [SurfaceSpecPackTest.kt](../../client/designsystem/src/test/java/com/mine/mio/core/designsystem/theme/style/SurfaceSpecPackTest.kt) | 5 套表面包 × 14 槽 × 4 套风格骨架的 4 通道零特判合成、`untinted()` 4 通道清零及 0dp 渐变早退安全 |
| Android | [CardGroupVariantTest.kt](../../client/designsystem/src/test/java/com/mine/mio/core/designsystem/component/CardGroupVariantTest.kt) | Robolectric SDK 36 下 `Split` / `SingleEtched` / `SingleHairlineInset` 三态渲染、点击交互、正交 `isMonolith` 混搭与 0dp 退化 |
| Android | [SurfacePackDataStoreTest.kt](../../client/datastore/src/test/java/com/mine/mio/core/datastore/SurfacePackDataStoreTest.kt) | 4 套风格骨架独立表面记忆与出厂默认映射回归 |
