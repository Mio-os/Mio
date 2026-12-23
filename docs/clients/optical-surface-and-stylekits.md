> **状态**：CANONICAL · **最后核对**：2026-12-23 · **覆盖范围**：Desktop/Web (`desktop/src/designsystem/theme/` + `shell/`) 与 Android (`client/datastore` + `client/designsystem` + `feature/{chat,settings}`) 4 通道共用光学底座、纯新拟态（`mio_neumorphism`）与 iOS 液态玻璃（`mio_liquid_glass`）StyleKit 契约及接入示例

# 4 通道光学底座与多风格 StyleKit 接入示例指南

本文作为 **「骨相 `StyleKit` × 面料 `SurfacePack` × 色彩 `ColorTheme`」** 之上扩展多套高辨识度 UI 风格（纯新拟态、iOS 液态玻璃等）的**简洁权威示例文档**；各阶段代码落盘并验证通过后，逐阶段将真实符号、参数与测试锚点补充回本篇对应小节。

---

## 1. 4 通道共用光学流水线（零 `if-else` 特判）

无论哑光一体压模（纯新拟态）还是无色光学水晶（iOS 液态玻璃），双端统一经由同一条 4 通道纯函数管线渲染：

```text
Channel 1: Outer Shadows  ->  Channel 2: Fill / Blur / Grain  ->  Channel 3: Inner Shadows  ->  Channel 4: Directional Rim Stroke
```

| 通道 | 职责 | 纯新拟态 (`Monolith`) 示例 | iOS 液态玻璃 (`LiquidGlass`) 示例 |
|---|---|---|---|
| **Ch1 外阴影** | 抬离画布与方向投影 | 左上亮外影 `-7,-7,15` + 右下同色相暗外影 `+7,+7,15` | 悬浮岛柔和中性接触影；内容卡片零沉重外影 |
| **Ch2 填充/模糊** | 表面基底光学 | 100% 不透明唯一同色母板（亮 `L≈91%` / 暗 `L≈20%`） | 控制岛无色高透模糊（`22px`）；正文/设置卡清爽高对比底 |
| **Ch3 内阴影** | 凹陷深度与内壁反光 | `Inset` 槽位（代码块/输入槽/开关轨）双内影 `inset ±4,9` | 悬浮岛顶边 `1px` 内高光 + 底边 `0.5px` 微焦散回光 |
| **Ch4 方向微边** | 轮廓清晰度与弱光兜底 | `135°` 斜面微高光描边（无伪元素污染定位） | 无色镜面微亮边；Android 悬浮栏直连 `kyant.backdrop` |

---

## 2. 最小接入示例（以新增一套 StyleKit 为例）

1. **声明面料基底（`SurfaceBaseKind`）与默认配方**：在 Desktop `surfaceEngine.ts` 与 Android `SurfacePackRecipe.kt` 同构登记基底枚举与内置 `SurfacePackRecipe`，通过 `composeSurfacePack` / `composeSurfaceSpec` 按槽位拓扑自动合成，严禁写 `if (kit == ... && pack == ...)`。
2. **声明骨相几何与拓扑（`StyleKit`）**：
   - Desktop：在 `styleKits.ts` 注册 `StyleKitDefinition`（含 `shellVariant`、`groupCardVariant`、`cornerCurve` 与 9 槽拓扑含 `inset`），在 `kits/<style-id>.css` 覆写 G1~G7 几何与控件交互态，在 `ShellFrameHost.tsx` 注册窗口外壳；
   - Android：在 `MioStyleKit.kt` 注册 `MioStyleKit`（含 `pageChrome`、`shapes.bubbleTailCorner`、`groupCardVariant`、`cornerCurve` 与 14 槽拓扑含 `Pill` / `Inset`），`CardGroup` 与 `TurnProcessPill` 自动随骨相换装。
3. **壁纸与画布边界**：若新风格要求同色纯底（`canvasMode == "monolith"`），仅在渲染层暂挂壁纸展示、**严禁修改或清空用户已保存的云端/本机壁纸存档**。

---

## 3. 分阶段落盘与验证档案（随阶段推进持续补全）

| 阶段 | 范围与核心落点 | 验证状态 |
|---|---|---|
| **阶段 1** | Desktop 4 通道光学底座（`surfaceLighting.ts`、`surfaceEngine.ts`、`styleKits.ts`、`presets.ts`、`surfaces.css`） | ✅ 已落盘并验证（23 项门禁 + `tsc` + 64 文件 435 用例全绿） |
| **阶段 2** | Desktop 纯新拟态 & iOS 液态玻璃外壳（`DesktopMonolithFrame` / `DesktopFloatingIslandsFrame`）、套件 CSS、设置页与壁纸暂挂 | ✅ 已落盘并验证（23 项门禁 + 435 用例 + `vite build` 全绿） |
| **阶段 3** | Android 数据模型与 4 通道光学底座（`SurfaceOpticalMath.kt`、`SurfaceModifier.kt`、`ViewportClampedGlassSurface.kt` 统一收口） | ✅ 已落盘并验证（`datastore`+`designsystem` 173+ 用例 + `lineGate`/`dimensGate`/`architectureBoundaryGate` 全绿） |
| **阶段 4** | Android 整壳三态 `CardGroup`、`TurnProcessPill` 接入 `Pill` 槽、壁纸暂挂、2×2 外观网格与全量文档对齐 | ✅ 已落盘并验证（`:app:compileDebugKotlin` + 4 模块单测 + 全套 Gradle 门禁全绿） |
| **阶段 5** | 多轮全量工具扫描 + 人工逐文件零缺陷复核与本地提交 | ✅ 已完成（第 1 轮修 6 项 → 第 2 轮修 6 项 → 第 3 轮修 1 处旧注释 → 第 4 轮全量扫描 0 缺陷通过） |

---

## 4. 阶段 1 详细实现档案：Desktop 4 通道光学底座与光影派生

### 4.1 关键源码与职责边界
- **光学色学算子**（[surfaceLighting.ts](../../desktop/src/designsystem/theme/surfaceLighting.ts)）：
  - `deriveMonolithPalette(palette, isDark)`：由当前主题色板派生纯新拟态唯一母板底色——浅色从 `mix(surfaceHigh, surfaceContainer, 0.35)` 起步并将感知亮度 `srgbPerceptualLuma` 钳位在 `[0.88, 0.925]`（杜绝 `#FFFFFF` 纯白致高光失效）；深色从 `surfaceHigh` 起步并将感知亮度钳位在 `[0.155, 0.22]`（杜绝 `#000000` 纯黑致暗影消失）；同时按母板色相派生高光/暗影、135° 斜面微边（`--mio-neu-rim-light/dark`）与 2px 双线物理蚀刻色（`--mio-neu-etch-dark/light`）。
  - `deriveLiquidGlassPalette(palette, isDark)`：派生 Apple HIG 无色光学水晶控制层（浅 `rgba(255,255,255,0.68)`、深 `rgba(38,38,42,0.68)`）与高对比内容层（浅 `#FFFFFF`、深真 OLED `#000000` 画布衬托炭灰实底卡）。
  - `buildMonolithSlotSpecs` / `buildLiquidGlassSlotSpecs` 与 `MONOLITH_ELEVATION_SHADOW_MAP` / `LIQUID_GLASS_ELEVATION_SHADOW_MAP`：由基底材质提供 6 档阴影映射与通道 4 零伪元素斜面背景图，并托管离屏 Canvas 静态颗粒瓷砖烘焙 `buildSlotGrainImage`。
- **表面合成器与 9 槽扩展**（[surfaceEngine.ts](../../desktop/src/designsystem/theme/surfaceEngine.ts) + [surfaces.css](../../desktop/src/designsystem/theme/surfaces.css)）：
  - `SurfaceBaseKind` 扩展至 `"solid" | "grain" | "glass" | "monolith" | "liquid_glass"`；`SurfaceCanvasMode` 新增 `"monolith"`；内置 5 包新增 `neumorphism`（一体压模）与 `liquid_glass`（液态玻璃）。
  - `composeSurfacePack(materialPack, styleKit)` 按 `materialPack.elevationShadows[topology.elevation]` 与 `topology.translucency` 零特判合成，同时把 `inset` 投影档位接入内嵌槽；`buildComposedSlotCssVars` 额外派发 `--mio-slot-<key>-bg-image` 与 `--mio-slot-bg-{repeat,size,origin,clip}`。
  - `surfaces.css` 严守**绝不在 `.mio-slot-*` 写 `position: relative`** 铁律，对不透明母板采用 `background-origin: border-box; background-clip: padding-box, border-box` 实现零伪元素 135° 斜面微边，并同步覆盖 `.mio-surface-opaque` 在 `monolith` / `mio_liquid_glass` 下的弹窗不透明底色。
- **骨相注册表与 DOM 派发**（[styleKits.ts](../../desktop/src/designsystem/theme/styleKits.ts) + [presets.ts](../../desktop/src/designsystem/theme/presets.ts)）：
  - 新增 `StyleKitId = "mio_fluid" | "mio_neumorphism" | "mio_liquid_glass"`、`ShellVariant = "folder_frame" | "monolith_slab" | "floating_islands"`、`GroupCardVariant`（`split` / `single_etched` / `single_hairline_inset`）与 `CornerCurve`（`circular` / `squircle`）。
  - `applyStyleKitToDocument` 同步写入 `data-style-kit` / `data-shell-variant` / `data-group-card` / `data-corner-curve`；`applyMioThemeToDocument` 同步派发 `--mio-neu-*` / `--mio-lg-*` 与材质自洽的 `--mio-user-bubble-fg`。

### 4.2 自动化验证锚点
- [opticalSurfaceEngine.test.ts](../../desktop/tests/opticalSurfaceEngine.test.ts)：覆盖 5 套预设 + 5 组极端自定义 M3 种子色的母板明度边界、OLED 深色画布、3 套 StyleKit × 内嵌零模糊正反例、`borderOpacity=0` 通道 4 退化及 DOM 派发。
- [styleKitDimensionSlots.test.tsx](../../desktop/tests/styleKitDimensionSlots.test.tsx)：全仓 `--mio-*` 悬空变量零漏网扫描已纳入 9 槽 `-bg-image`。

---

## 5. 阶段 2 详细实现档案：Desktop 两套新外壳、套件 CSS、控件皮肤与壁纸暂挂

### 5.1 风格套件 CSS（1:1 对齐 G1~G7，零静态 `will-change`）
- **纯新拟态**（[kits/mio-neumorphism.css](../../desktop/src/designsystem/theme/kits/mio-neumorphism.css)）：
  - 覆写宽松密度 `--mio-density: 1.08`、`--mio-radius-xs: 10px`（气泡尾角防高光挤瘪）与完整 G1~G7 刻度；
  - 方案 A 控件皮肤：`.mio-btn-primary` 与 `.mio-btn-secondary` 保持 100% 同色母板外凸 + 135° 斜面微边，按住 `:active` 翻内凹，`primary` 通过 `::before` 点亮 5px 主题色实体指示灯；`.mio-tactile-switch` 采用内凹母板导轨 + 外凸圆珠 + 中心 5px LED；`.mio-field` / `.mio-select-field` / `.mio-number-field` / `.mio-segmented-track` 统一内凹槽；`.mio-group-divided` 使用 `border-image` 绘制零伪元素 2px 双线物理蚀刻凹缝。
- **iOS 液态玻璃**（[kits/mio-liquid-glass.css](../../desktop/src/designsystem/theme/kits/mio-liquid-glass.css)）：
  - 覆写紧致密度 `--mio-density: 0.96` 与 Apple 紧凑圆角刻度，并通过 `@supports (corner-shape: squircle)` 为 `data-corner-curve="squircle"` 渐进增强超椭圆曲率；
  - 无色水晶悬浮岛原语 `.mio-lg-island` / `.mio-lg-active-pill`、44×26px 经典比例触感开关、纯白/炭灰滑块分段槽，以及 `.mio-group-divided` 左侧 16px 缩进 0.5px 发丝分割线。
- **引入顺序**（[index.css](../../desktop/src/designsystem/theme/index.css)）：两套套件 CSS 位于 `controls.css` 之后，借助 Tailwind v4 层级自然覆盖基础控件态而零 `!important` 滥用。

### 5.2 三外壳派发、设置骨架与壁纸非破坏暂挂
- **平顶一体面板外壳**（[DesktopMonolithFrame.tsx](../../desktop/src/shell/DesktopMonolithFrame.tsx)）：无 S 曲线剪裁，整窗单一母板画布 + 2px 顶部蚀刻底缝 + 居中内凹导航胶囊槽（选中项同色外凸 + 5px LED），复用 `useDesktopWindowChrome`。
- **无框悬浮水晶岛外壳**（[DesktopFloatingIslandsFrame.tsx](../../desktop/src/shell/DesktopFloatingIslandsFrame.tsx)）：全出血画布直铺全窗（支持壁纸/渐变与 OLED `#000000` 暗底），顶部三枚分离式无色光学水晶悬浮岛。
- **派发与移动端**（[ShellFrameHost.tsx](../../desktop/src/shell/ShellFrameHost.tsx) + [MobileShellFrame.tsx](../../desktop/src/shell/MobileShellFrame.tsx)）：`SHELL_FRAME_REGISTRY` 注册全部 3 套外壳；移动端在 `monolith` 母板下同步暂挂壁纸渲染。
- **设置页与分组原语**（[CardGroup.tsx](../../desktop/src/designsystem/components/CardGroup.tsx)、[SegmentedPill.tsx](../../desktop/src/designsystem/components/SegmentedPill.tsx)、[PreferenceUiStyleCard.tsx](../../desktop/src/features/settings/PreferenceUiStyleCard.tsx)、[PreferenceBackgroundCard.tsx](../../desktop/src/features/settings/PreferenceBackgroundCard.tsx)）：`CardGroup` 挂语义类 `.mio-group-shell` / `.mio-group-divided`（规避 Gate #5 旧类名误伤）；外观页按 `shellVariant` 渲染 3 种差异化迷你骨架（`sm:grid-cols-3`）；背景卡片在纯新拟态下顶部显示 `StatusBanner` 提示已暂挂展示且保留存档。

### 5.3 自动化验证锚点
- [styleKitDimensionSlots.test.tsx](../../desktop/tests/styleKitDimensionSlots.test.tsx)：已扩展为逐项核对全部 3 套 `kits/*.css` 与 `STYLE_KITS` 的 G1~G7 及 `--mio-density` 1:1 一致性。
- [styleArchitecture.test.tsx](../../desktop/tests/styleArchitecture.test.tsx)：新增 `ShellFrameHost` 派发 3 套外壳、纯新拟态非破坏性暂挂壁纸、切回后自动恢复与设置页 3 风格卡片回归测试。

---

## 6. 阶段 3 详细实现档案：Android 数据模型与 4 通道光学渲染收口

### 6.1 跨端同构模型与光学算子
- **配方与骨相 ID**（[SurfacePackRecipe.kt](../../client/datastore/src/main/java/com/mine/mio/core/model/SurfacePackRecipe.kt)、[EffectSettings.kt](../../client/datastore/src/main/java/com/mine/mio/core/model/EffectSettings.kt)）：`SurfaceBaseKind` 新增 `Monolith` / `LiquidGlass`；内置 5 包新增 `SurfacePackRecipes.Neumorphism` 与 `LiquidGlass`；`defaultForStyleKit` 映射全部 4 套骨相。
- **光学色学与超椭圆形状**（[SurfaceOpticalMath.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/SurfaceOpticalMath.kt)）：与 Desktop `surfaceLighting.ts` 1:1 算法同构（显式 sRGB 线性混色 `mixSrgb`，规避 Compose `lerp(Color)` 走 Oklab 非线性插值导致 sRGB 明度钳位偏差）；提供轻量 G2 `ContinuousRoundedCornerShape`（支持四角不对称半径与 RTL 镜像）。

### 6.2 4 通道原语与 `ViewportClampedGlassSurface` 统一收口
- **配置与渲染态**（[SurfaceSpec.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/SurfaceSpec.kt)、[SurfaceStyle.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/SurfaceStyle.kt)）：向后兼容扩展 `outerShadows`、`innerShadows`、`rimStroke`（`Uniform` / `DirectionalBevel`）及 `Monolith*`/`LiquidGlass*` `ColorSpec`；`SurfaceStyle.untinted()` 同步清零全部 4 通道。
- **硬件加速四段流水线**（[SurfaceModifier.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/SurfaceModifier.kt) + [ViewportClampedGlassSurface.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/ViewportClampedGlassSurface.kt)）：基于 Compose BOM `2026.11.01` 原生 `Modifier.dropShadow` 与 `Modifier.innerShadow` 抽出 `applyOuterShadows` / `applyInnerShadows` / `applyRimStroke`（支持 135° `Brush.linearGradient` 斜面描边）；`Modifier.surface` 与 `ViewportClampedGlassSurface` 的 `Dynamic`、`PassthroughTint`、`PreBlurredImage` 三分支统一调用该三原语，消除手写重复 `Modifier.shadow`/`Modifier.border`。
- **14 槽拓扑与合成器**（[MioStyleKit.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/MioStyleKit.kt)、[SurfaceSpecPacks.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/SurfaceSpecPacks.kt)、[SurfaceEngine.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/SurfaceEngine.kt)）：新增第 14 槽 `SurfaceSlot.Pill`、`GroupCardVariant`（`Split` / `SingleEtched` / `SingleHairlineInset`）、`CornerCurve`（`Circular` / `Squircle`）与 `shapes.bubbleTailCorner`；注册 `MioStyleKits.Neumorphism` 与 `MioStyleKits.LiquidGlass`（4 套内置骨相）；`SurfaceEngine.isGlass` 同时覆盖 `Glass` 与 `LiquidGlass` 自动激活 `kyant.backdrop` 真折射，并提供 `isMonolith` 与 `userBubbleContentColor()`。

### 6.3 自动化验证锚点
- [SurfaceOpticalMathTest.kt](../../client/designsystem/src/test/java/com/mine/mio/core/designsystem/theme/style/SurfaceOpticalMathTest.kt)：覆盖极端明暗输入钳位、OLED 深色纯黑画布与 `ContinuousRoundedCornerShape` 轮廓。
- [SurfaceEnginePackTest.kt](../../client/designsystem/src/test/java/com/mine/mio/core/designsystem/theme/style/SurfaceEnginePackTest.kt) & [SurfaceSpecPackTest.kt](../../client/designsystem/src/test/java/com/mine/mio/core/designsystem/theme/style/SurfaceSpecPackTest.kt)：覆盖 5 包 14 槽与 4 套骨相 4 通道零特判合成及 `untinted()` 4 通道清零。

---

## 7. 阶段 4 详细实现档案：Android 组件适配、壁纸暂挂与 2×2 外观网格

### 7.1 整壳三态分组与主题画布对齐
- **整壳三态 `CardGroup`**（[CardGroup.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/CardGroup.kt)、[CardGroupEntries.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/CardGroupEntries.kt)）：按 `LocalMioStyleKit.current.shapes.groupCardVariant` 自动分流——`Split` 保持 2dp 拼缝；`SingleEtched` 将整组包进单个 `Modifier.surface(FoldedBox)` 外凸母板大卡（外层不裁切阴影、内层 `clip` 仅裁涟漪）并用 2dp 双线蚀刻凹缝分隔条目；`SingleHairlineInset` 包进超椭圆实底卡并用 16dp 缩进 0.5dp 发丝线分隔条目。
- **全局画布与明暗过渡**（[Theme.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/Theme.kt)）：在 `MioTheme` 中按 `styleKit.id` 覆写 `background`/`surface`（纯新拟态锁母板底，液态玻璃暗色锁 OLED `#000000` 并令 `surfaceBright` 对齐无色水晶卡片底），且不篡改 `surfaceContainer`/`surfaceContainerHigh` 源槽确保下游色学派生 100% 同源，并享受 360ms `animatedColorScheme` 平滑过渡。

### 7.2 聊天流程胶囊、尾角与壁纸非破坏性暂挂
- **流程胶囊入 14 槽**（[TurnProcessPill.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/TurnProcessPill.kt)）：移除手写背景/边框，统一改消费 `LocalSurfaceEngine.current.surface(SurfaceSlot.Pill)` + `Modifier.surface(..., CircleShape)`；纯新拟态下自动呈同色外凸小钮并点亮 5dp 指示灯，液态玻璃下自动呈无色水晶胶囊。
- **气泡尾角与用户气泡对比色**（[ChatTurnPresentation.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/ChatTurnPresentation.kt)、[BubbleParts.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/BubbleParts.kt)、[MessageBodyBubble.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/MessageBodyBubble.kt)）：`chatBubbleShape` 接入 `tailCorner = shapes.bubbleTailCorner`（纯新拟态放润至 `11.dp` 防左上角挤瘪高光）；`UserBodyBubble` 改消费 `engine.userBubbleContentColor()` 保证 4 套风格与自定义主题全高对比。
- **壁纸非破坏性暂挂与 2×2 外观网格**（[AssistantBackground.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/background/AssistantBackground.kt)、[SettingsBackgroundScreen.kt](../../feature/settings/src/main/java/com/mine/mio/feature/settings/SettingsBackgroundScreen.kt)、[VisualStyleSection.kt](../../feature/settings/src/main/java/com/mine/mio/feature/settings/component/VisualStyleSection.kt)、[StyleKitWireframeCard.kt](../../feature/settings/src/main/java/com/mine/mio/feature/settings/component/StyleKitWireframeCard.kt)）：`isMonolith` 下聊天背景锁母板纯底且零修改云端/本机壁纸存档，背景设置页顶部提示暂挂态；外观页升级为 2×2 网格并绘制 4 套辨识度鲜明的迷你手机骨架。

### 7.3 自动化验证锚点
- [CardGroupVariantTest.kt](../../client/designsystem/src/test/java/com/mine/mio/core/designsystem/component/CardGroupVariantTest.kt)：Robolectric SDK 36 验证 `Split` / `SingleEtched` / `SingleHairlineInset` 三态下 `header`/`item`/`expandableItem` 渲染与点击交互、正交混搭以及 0dp 退化安全。
- [SurfacePackDataStoreTest.kt](../../client/datastore/src/test/java/com/mine/mio/core/datastore/SurfacePackDataStoreTest.kt)：新增 4 套骨相独立材质记忆与出厂默认映射回归用例。

---

## 8. 阶段 5 多轮全量扫描与人工零缺陷审查档案

严格按「工具全量扫描 + 逐文件人工复核 → 发现缺陷立即闭环修复并重开整轮扫描 → 直到整轮 0 缺陷才允许结束提交」闭环执行：

- **第 1 轮扫描（发现并根治 6 项缺陷）**：
  1. Tailwind v4 `divide-y` 改用 `> :not(:last-child) { border-bottom }` 导致蚀刻/缩进发丝线双线叠影 → 两套套件 CSS 同步清零 `border-bottom: 0` 并补静态门禁测试；
  2. `.mio-win-btn:hover` 在纯新拟态下被 `controls.css` 冲白抹掉 135° 斜面 → 补齐纯新拟态悬停覆写；
  3. Compose `directionalBevelStroke` 在 0dp 折叠布局下存在退化 `LinearGradient(0,0,0,0)` 风险 → 补 `<= 0.5f` 早退守卫与 0dp 回归测试；
  4. 清理 `SurfaceOpticalMath.kt` 死常量 `ZeroShadowDp`；
  5. Android 四处页面骨架（`SettingsClassicTopBar`/`SettingsLayout`/`TopLevelPage`/`HomeScreen`）硬编码 `SurfaceContainer` 未对齐母板/OLED 画布 → 统一收口 `SurfaceEngine.pageCanvasColor(fallback)`；
  6. 归档踩坑至 [pitfalls.md](../guides/pitfalls.md)。
- **第 2 轮扫描（工具全绿，人工逐行复核 + Compose 字节码排查再揪出并根治 6 项隐蔽缺陷）**：
  1. `ViewportClampedGlassSurface` 的 `Dynamic` 与 `PreBlurredImage` 分支把 `applyInnerShadows` 挂在外层 `Layout` 修饰符上，而 `SimpleInnerShadowNode.draw()` 在 `drawContent()` 之前绘制，致背景模糊子层遮盖液态玻璃内高光 → 移至前景内容层 `Box(Modifier.applyInnerShadows(style, shape))`（层序严格对齐 `Modifier.surface`）；同步给 `SurfaceModifier.segmentStroke` 补 0dp 早退守卫；
  2. `surfaces.css` 中 `mio_liquid_glass` 画布与 `.mio-surface-opaque` 规则晚于 `monolith` 同权重级联 → 调换顺序确保正交混搭「液态玻璃骨相 + 一体压模材质」时母板底色胜出，并补回归测试；
  3. Android `CardGroupEntries.kt` 中 `SingleHairlineInset` 未适配正交 `engine.isMonolith` → 同步接入 `engine.surface(FoldedBox)` 与蚀刻色发丝线并补单测；
  4. 桌面端 `PreferenceUiStyleCard.tsx` 风格选项按钮改用 `bg-[var(--mio-slot-card-bg)]` 消除母板/OLED 下白框割裂；
  5. Android `StyleKitWireframeCard.kt` 卡片底色与圆角改按 `LocalSurfaceEngine` 与 `shapes.shapeFor(...)` 适配；
  6. 同步清理 `surfaceEngine.ts` / `MioStyleKit.kt` / `SurfaceSpecPacks.kt` 中残留的「13 槽 / 内置 3 包」旧注释，并补充归档至 [pitfalls.md](../guides/pitfalls.md)。
- **第 3 轮扫描（自动化全套绿灯，静态扫出 1 处旧注释残留）**：
  1. 清理 `SurfacePackRecipe.kt` 文件头注释中残留的「内置 3 包 / 仅 Glass 生效」旧口径。
- **第 4 轮扫描（终轮 0 缺陷收口）**：Python 契约/文档/卫生门禁（23 项单测）、Desktop 23 项架构门禁 + `tsc` + 全量 65 文件 449 用例 + `vite build`、Android 全模块编译 + 单测 + 4 项 Gradle 门禁及全文件静态/人工复核全部 **0 缺陷**通过。
