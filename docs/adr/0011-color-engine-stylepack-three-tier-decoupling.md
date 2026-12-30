# ADR-0011: 独立色彩引擎与全局风格包三层无环解耦及零静默兜底

- **状态**：Accepted（注：2026-12-30 后续收口已将双端扩充至对称 12 套风格包 `Android 6 + Desktop 6`，并物理退役 `tools/android_color_scheme_ratchet.json`、将 Android 门禁升级至 S1–S9 全仓严格 0 容忍）
- **日期**：2026-12-29
- **关联**：承接 [ADR-0009](0009-android-workspace-isolation-and-legacy-core-purge.md) 与 [ADR-0010](0010-core-directory-unification-and-desktop-host-consolidation.md)（不回改既有已生效决议）

## 背景

在原有双端设计系统中，独立色彩计算引擎（Google Material Color Utilities / MCU 43 文件移植树、预设主题与自定义 48 槽/色板管理、Desktop 渐变墨水引擎）与定向风格包（`MioOriginal` / `Fluid`、`Neumorphism`、`LiquidGlass`、`M3e` 及 Debug 试金石 `DevBrutalist` / `DevEink`）耦合在同一模块与目录内，且存在四类结构性隐患：

1. **色彩调用绕过风格包**：UI 业务与组件可直接访问原始色板、`MaterialTheme.colorScheme`、独立 `LocalExtendColors`/`LocalTextColors`/`LocalCodeHighlightColors` 或 `applyInkPackToDocument` 旁路，导致定向风格包（如 `Neumorphism`、`LiquidGlass`、`DevEink`）无法建立权威色彩收口。
2. **内核硬编码具体风格与静默兜底**：设计系统核心层持有内置默认兜底风格包、静态 `tokens.css` 色板默认值、`ColorSpec.Named` 静默 fallback 及 `safeCssOr`/`finiteOr` 静默清洗，导致风格包漏写色槽或宿主漏装配被静默掩盖，难以在开发/测试阶段暴露缺槽。
3. **风格包与色彩引擎边界不清**：新风格包接入（尤其是未来外部纯数据 JSON / DTCG 风格包）缺少显式 `ColorPolicy`（色彩采纳策略）与前置 Schema 校验，且 `Neumorphism`/`LiquidGlass`/`DevBrutalist`/`DevEink` 在极端种子色下存在表面槽或扩展色穿透。
4. **预览与调试夹具隔离边界不对称**：Android `src/main` `@Preview` 存在直连 L1/L2B 残留，且双端缺少统一的零字节 Release 隔离与色彩漏斗 L0 物理门禁。

## 决策

采用**拓扑 2（三层无环插件架构）**在 Android 与 Desktop 双端同步完成物理/模块级分层，确立单向色彩漏斗 `L1 独立色彩引擎 → L2 全局风格包（带 ColorPolicy）→ L3 UI 消费层`：

```mermaid
flowchart LR
    L1["L1 独立色彩引擎<br/>Android :client:color<br/>Desktop designsystem/color/"]
    L2A["L2A 风格系统契约与组件槽位<br/>Android :client:designsystem<br/>Desktop designsystem/core/ + components/"]
    L2B["L2B 风格包插件实现<br/>Android :client:stylepacks<br/>Desktop designsystem/packs/"]
    ROOT["唯一装配根<br/>Android :app (MioApp)<br/>Desktop bootstrapStyleSystem.ts"]
    UI["L3 业务 UI 消费层<br/>Android :feature:* / 兄弟 :client:*<br/>Desktop features/* / shell/*"]

    L1 --> L2A
    L2B --> L2A
    ROOT --> L1
    ROOT --> L2A
    ROOT --> L2B
    UI --> L2A
```

1. **Android 物理三模块无环拆分**：
   - **`:client:color`（L1）**：承载 MCU 43 文件移植树、预设主题、`CustomThemeScheme`、`ColorSchemeArgb`、扩展色/代码高亮基线，以及 `AndroidColorSource` / `AndroidColorCatalogFacade` 实现；仅依赖 `:api:model` 与 `:client:designsystem`，与 `:client:stylepacks` 互不可见。
   - **`:client:designsystem`（L2A）**：仅承载纯契约（`ColorPolicy`、`BaseColorInput`、`ResolvedStyleColors`、`LocalStyleColors` / `MaterialTheme.styleColors`、`ColorSource`、`ColorCatalogFacade`、`DevStylePackController`、`StyleSystemBootstrap`、`StylePackValidator`、`ExternalStylePackValidator`）、插槽组件与 4 类中性默认交互渲染器；生产配置零依赖 `:client:color` 与 `:client:stylepacks`。
   - **`:client:stylepacks`（L2B）**：承载全部内置正式风格包与 Debug 试金石包、`MioBuiltInStylePacks` 及 Debug/Release 控制器变体；生产配置仅依赖 `:api:model` 与 `:client:designsystem`（零生产依赖 `:client:color`）。
   - **`:app` 为唯一生产装配根**：在 `MioApp.onCreate()` 主进程初始化阶段（早于 Compose 渲染与 Koin 启动）同步调用 `StyleSystemBootstrap.initialize(...)`；全部 `:feature:*` 与兄弟 `:client:*` 生产配置仅依赖 `:client:designsystem`，编译期不可见 L1/L2B。
2. **Desktop 三层目录拆分与 Barrel 封口**：
   - 物理退役 `desktop/src/designsystem/theme/`，拆分为 `desktop/src/designsystem/{color,core,packs}`；`desktop/src/designsystem/index.ts` 移除原始色源、具体风格包与 `getColorSource` 导出；`ShellFrameHost` 未覆写 `chrome.DesktopShell` 时回落中立 `core/defaults/DefaultDesktopShell`。
   - 新增唯一装配入口 `desktop/src/bootstrapStyleSystem.ts`（在 `desktop/src/main.tsx` 中紧随 `index.css` 导入，先于 `useThemeStore` 执行）；渐变墨水引擎迁入 `color/inkEngine.ts` 并统一并入 `StylePack.resolveColors` 与 `ResolvedStyleColors`（彻底清零 `applyInkPackToDocument` 旁路与 `--mio-flow-*` 静态默认值）。
3. **数据与色彩零静默兜底 + Fail-Fast**：
   - L2A 运行期不内置任何兜底风格包；未装配前读取 `StylePackRegistry`、`LocalStyleColors`、`LocalMioStyleKit`、`LocalSurfaceEngine`、`getColorCatalogFacade` 等立即抛错。
   - 全部核心色槽与表面槽强必填非空：Android `ColorSpec.Named` 移除静默 fallback、`SurfaceEngine` 移除 `DefaultEngine` 与二次变换重载、统一经 `LocalStyleColors` 单源出口（保留 `MaterialTheme.{textColors,extendColors,codeHighlightColors}` 为指向 `LocalStyleColors` 的薄委托访问器）；Desktop `core/styles/tokens.css` 仅保留 30 项物理/布局/阅读不变量（清零全部静态色彩/流色/fluid 默认值），`stylePackApplier` / `styleKitCssCompiler` 移除静默字段清洗与 Claude hex 硬编码。
   - 保留 4 类可选交互渲染器扩展槽（`chrome`/`controls`/`iconPack`/`chatStage`）中性默认实现，支持未来纯数据外部风格包接入；双端落地 v1 外部序列化风格包纯校验器（`validateExternalStylePackPayload`，含递归原型污染键与 CSS/控制字符注入拦截），残缺或非法包一律原子拒载。
4. **`ColorPolicy` 三档策略与全内置风格包全槽覆盖**：
   - 确立 `Full` / `AccentAndTint` / `Locked` 三档策略并在双端全部 11 套风格包（Android 6 + Desktop 5）显式声明；`Neumorphism` 与 `LiquidGlass` 覆写全部表面/容器/描边槽位杜绝极端种子色穿透；`DevBrutalist` 与 `DevEink` 严格 `Locked`（输出与输入色源/扩展色/墨水完全无关）。
   - 双端设置页统一经 `ColorCatalogFacade` 消费目录，按激活包 `ColorPolicy` 展示非破坏性提示且保持用户配色存档可编辑；修复 Android `StyleKitWireframeCard` 在 E-Ink 下预览变黑白的缺陷。
5. **双端 Release 物理 0 字节隔离与全套 L0 门禁沉淀**：
   - Android `android/build.gradle.kts` `agentBoundaryGate` 锁死三模块单向 DAG 并禁止 `:feature:*`/兄弟 `:client:*` 在任何非测试配置依赖 `:client:color` / `:client:stylepacks`；`qualityCheck` 同时挂载 `:client:designsystem:testReleaseUnitTest` 与 `:client:stylepacks:testReleaseUnitTest`。
   - Android `tools/style_socket_gate.py` 升级至 S1–S8c：S5 核纯度白名单清零；S7/S7b 覆盖双模块 Release 0 字节隔离（含 `:client:designsystem` Debug 专属且严格受 `LocalInspectionMode == true` 守卫的 `IdePreviewStyleFixture`）；新增 **S8a**（`ColorCatalogFacade`/`ColorSource`/`StyleSystemBootstrap` 白名单）、**S8b**（`designsystem/component/` 与 `GlassStyle.kt` 严格 0 `MaterialTheme.colorScheme`）及 **S8c**（非 `designsystem` 存量业务 `MaterialTheme.colorScheme` Fail-Closed 棘轮 `tools/android_color_scheme_ratchet.json`）。
   - Desktop `desktop/scripts/check-gates.mjs` 升级至 28 条门禁（新增 **Gate #28a/28b/28c** 封死三层导入方向、白名单门面与非 `packs/` CSS 静态色彩兜底，并禁止 `designsystem/theme/` 复辟）；`devStylePackStripPlugin.mjs` + `verify-release-strip.mjs` 实扫 `dist/**/*` 保证 0 字节残留。

## 后果与强约束

- **唯一色彩消费口**：新增 UI 与组件在 Android 端一律经 `MaterialTheme.styleColors` / `LocalSurfaceEngine`，在 Desktop 端一律经风格包编译输出的语义/槽位 CSS 变量与 `designsystem/index.ts` 受控导出；禁止绕过风格包直调 L1 色彩引擎。
- **阶段性显式豁免边界**：
  1. Android 非 `designsystem` 存量业务 `MaterialTheme.colorScheme` 经 `tools/android_color_scheme_ratchet.json` 按模块锁定只减不增（新模块与 `:client:color` 严格 0 容忍；`designsystem/component/` 已清零至 0）。
  2. Android `src/main` `@Preview` 通过 `:client:designsystem/src/debug/.../IdePreviewStyleFixture.kt` 渲染（严格 `check(inspectionMode)`，Release 物理 0 字节）。
  3. 4 类可选交互渲染器扩展槽由 L2A 提供中性默认实现；Desktop MCU 算法扩展与第三方皮肤导入 UI 留待后续阶段。
- **门禁回归防线**：修改 `tools/android_color_scheme_ratchet.json`、`tools/style_socket_*.py`、`desktop/scripts/*` 或客户端代码均由 `pre-commit` 与全量验证门禁确定性拦截。
