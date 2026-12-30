# ADR-0012: 双端色彩与风格包全局正交收口、M3E 全栈对齐及棘轮物理清退

- **状态**：Accepted
- **日期**：2026-12-30
- **关联**：承接 [ADR-0011](0011-color-engine-stylepack-three-tier-decoupling.md)（完成其阶段性存量棘轮清零与双端 4 正式风格包对称收口）

## 背景

[ADR-0011](0011-color-engine-stylepack-three-tier-decoupling.md) 确立了 `L1 独立色彩引擎 → L2 全局风格包 → L3 UI 消费层` 三层无环架构，但遗留了五项影响全局正交观感与防绕过完整性的工程缺口：

1. **预设色板与 M3E 暗色表面阶梯倒挂**：Android 3 套预设（`Claude`、`PineInk`、`Inkstone`）共 72 个 `*Fixed` 槽位残留占位白，`Claude` 主题 `secondaryContainer` 饱和度缺失导致 M3E 选中胶囊与容器糊成灰团；`M3eSurface` 在亮暗模式共用同一套槽位映射，导致暗色下卡片（`SurfaceContainerLowest`）比画布（`SurfaceContainerLow`）更黑；Desktop `m3Generator.ts` 暗色表面阶梯折叠退化。
2. **双端 M3E 与组件插槽未彻底对称**：Android `:client:designsystem` 仍存在 15 个直调底层 M3 控件的薄壳原语，`M3ePack` 尚未接入专属 `M3eChatStageRenderer` 与完整 M3 1.5.0 Expressive 控件形态，`DevBrutalist` / `DevEink` 试金石存在未覆写控件回退圆角默认实现；Desktop 缺少正式 `mio_m3e` 风格包及表单输入/下拉/滑块/复选框风格插槽。
3. **347 处存量色彩旁路与业务手画控件残留**：Android 23 个业务/客户端模块仍保留 347 处 `MaterialTheme.colorScheme` 棘轮欠债，且 `StyleKitWireframeCard`、`CustomThemeSection`、`RichActivationSession`、`LatexFormula` 与 `BrowserOverflowMenu` 存在局部色彩或手画控件绕过。
4. **L0 门禁存在扫描盲区**：Android 缺少业务层硬编码颜色字面量门禁（S9），`styleSocketGate` 未覆盖 `android/platform` 与 `renderengine` 自研层，`dimensGate` 存在 `endswith("Dimens.kt")` 文件名通配豁免；Desktop Gate #9 未扫非 `packs/` CSS 与全格式函数色/Tailwind 调色板类，Gate #26 未在 AST 层拦截裸 `<textarea>` / `<select>`。

## 决策

在 Android 与 Desktop 双端执行**零豁免全局正交收口**，实现「色彩预设/自定义色板 × 任意 UI 风格包」在明暗双模式下 100% 正交组合与零旁路强制门禁：

```mermaid
flowchart TD
    P["L1 双端 5 套 48 槽 HCT 校准色板<br/>Claude · Holst · PineInk · Inkstone · Indigo"] --> S["L2 对称 6 套风格包（4 正式 + 2 Debug 试金石）<br/>Original/Fluid · Neumorphism · LiquidGlass · M3E · DevBrutalist · DevEink"]
    S --> C["L2A 全组件真插槽派发<br/>Control · PageChrome · ChatStage · SurfaceEngine"]
    C --> U["L3 全业务零旁路消费<br/>0 MaterialTheme.colorScheme · 0 非白名单硬编码色值"]
    G["L0 零豁免物理门禁<br/>Android S1-S9 + dimensGate + popoverGate<br/>Desktop Gate #1-#28"] -. "确定性硬阻断" .-> U
```

1. **双端 5 套预设 48 槽校准与暗色单调表面阶梯**：
   - Android `:client:color` 与 Desktop `desktop/src/designsystem/color/` 同步校准 5 套内置预设：补齐全部 `*Fixed` 槽位（HCT Tone `90/80/10/30` 亮暗恒等）、恢复 `Claude` 赤陶主题色度与 WCAG AA 对比度（消除容器与画布撞色）、保证亮色 `surfaceDim <= surfaceContainerHighest < surfaceContainerHigh < surfaceContainer < surfaceContainerLow < surface <= surfaceBright <= surfaceContainerLowest`，以及暗色 Android M3 HCT `surfaceContainerLowest < surfaceDim <= surface < surfaceContainerLow < surfaceContainer < surfaceContainerHigh < surfaceContainerHighest <= surfaceBright` 与 Desktop 6 阶 CSS 表面 `bg < surfaceLow < surface < surfaceContainer < surfaceHigh < surfaceHighest` 单调递增。
   - Android `M3eSurface` 与 `OriginalSurface` 按 `isDark` 拆分明暗正交表面编译表：`M3eSurface` 亮色采用白卡与浮层输入舱浮于浅暖灰画布（`pageCanvas = SurfaceContainerLow`、`Card / Composer = SurfaceContainerLowest`），暗色采用高阶容器逐层提亮于深底画布（`pageCanvas = Surface`、`Card = SurfaceContainer`、`ControlRaised / AssistantBubble = SurfaceContainerHigh`、`DialogSurface / BottomBar / Composer = SurfaceContainerHighest`），彻底消除暗色黑坑倒挂与亮色灰暗输入舱。
2. **全组件真插槽化与双端 M3E 全栈对齐**：
   - Android `:client:designsystem` 扩充 `MioControlRenderer`（12 项控件插槽）与 `MioPageChromeRenderer`（`Scaffold`/`ModalNavigationDrawer`/`TopAppBar`），全量消除直调底层 M3 的薄壳组件；修复 `DefaultControlRenderer` 激活/禁用语义色、`SurfaceSlot.CardSelected` 消费与 `LocalReducedMotion` 首帧无插值直切。
   - Android `:client:stylepacks` 深度接入 Compose Material 3 `1.5.0` Expressive 原生能力：新增 `M3eChatStageRenderer`（多边形变形 `LoadingIndicator` 流程胶囊、焦点描边输入舱、`28.dp` 抽屉壳），补齐 `M3eControlRenderer` 按压变形图标按钮、分段列表项、`SliderState` 滑块、菜单与底抽屉覆写，`M3ePageChrome` 统一消费 `LocalSurfaceEngine.current.pageCanvasColor()`；`DevBrutalist` 与 `DevEink` 补齐全部 13 类交互原语 `0.dp` `RectangleShape` 覆写。
   - Desktop 新增正式内置风格包 `mio_m3e`（达成双端 `4 正式 + 2 试金石` 完全对称），在 `StylePackControls` 接入 `TextInput`/`TextArea`/`Select`/`Checkbox`/`Slider` 插槽，收口 `ComposerBar` 裸 `<textarea>`，实效化 `[data-motion-mode="expressive"|"stepped"]` 与 `[data-corner-curve="squircle"]` CSS 消费链路。
3. **存量棘轮物理清退与 L0 零豁免门禁封口**：
   - 全仓 23 个 Android 模块共 347 处 `MaterialTheme.colorScheme` 100% 迁移至 `MaterialTheme.styleColors.colorScheme`，物理删除 `tools/android_color_scheme_ratchet.json`，并写入 `tools/pre_commit_check.py` 与 `tools/style_socket_gate.py` 退役防复辟黑名单。
   - Android `styleSocketGate` 升级至 **S1–S9 全仓严格 0 容忍**：`CODE_ROOTS` 扩展纳入 `android/platform`、`renderengine` 自研层与 `designsystem/{diagnostics,format,icon,motion}`；`RAW_M3_CONTROLS` 扩展至 112 项 M3/M3E 原语并拦截包别名导入（`import androidx.compose.material3 as m3`）；新增 **S9** 拦截非光学/算法白名单的生产硬编码颜色字面量；移除 `dimensGate` 的 `*Dimens.kt` 后缀通配豁免；`popoverGate` 增补拦截 `DropdownMenuPopup` 并仅在插槽实现函数级放行底层 `DropdownMenu`。
   - Desktop **Gate #9** 扩展扫描全部非 `packs/` CSS 与 3/4/6/8 位 `#hex`、`rgb/rgba/hsl/hsla/oklch` 及 Tailwind 调色板/黑白工具类；**Gate #26** 在 TSX AST 层拦截业务侧裸 `<textarea>` 与全仓裸 `<select>`。

## 被否决方案（`REJECTED ≠ PROHIBITED`）

- **在 `SettingsThemeEditScreen`（48 槽 L1 色板编辑器）强制套用当前激活 `Locked` 风格包滤镜**：被否决（保留 [ADR-0011](0011-color-engine-stylepack-three-tier-decoupling.md) 非破坏性编辑契约）。用户在激活 `DevEinkPack` 时仍须能查看并编辑已保存自定义主题的真实 48 槽彩色存档，顶部已由 `ColorPolicyNoticeBanner` 明确告知当前风格包锁定色板；若后续引入双栏“原始色板 vs 当前风格包投影”分屏预览可重评。

## 后果与强约束

- **零棘轮常态化**：双端不再保留任何 UI 风格或色彩迁移棘轮基线 JSON；任何新增 `MaterialTheme.colorScheme`、裸 M3/HTML 控件或非光学白名单硬编码色值均在 `pre-commit` 与 CI 阶段直接阻断。
- **本期 `Out of Scope` 边界**：
  1. 10 个 Android 物理光学/算法与无头栅格化文件（二维码黑白对比、HSV 色盘光谱、WCAG 对比度锚点、`BlendMode.Clear`/`DstIn` 纯 Alpha 遮罩、桌宠像素插画、`:platform:browser` 无头 WebView JPEG/RGB_565 画布底色与视觉坐标网格）与 Desktop 3 个底层阴影/高光/渐变编译文件保留受 S9 / Gate #9 精确路径白名单锁定的物理常量，严禁外溢至普通业务组件。
  2. 第三方外部 JSON / DTCG 皮肤包文件选择器导入 UI 与在线皮肤市场不在本期范围内。
