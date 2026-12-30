---
name: stylepack-ui
description: 在 Android（:client:color / :client:designsystem / :client:stylepacks / :feature:*）或 Desktop（desktop/src/designsystem/{color,core,components,packs} / features/*）及官网（website/）新增或修改 UI 组件、色彩主题、Surface 槽位、弹窗菜单、动效或 z-index 叠层时使用。
---

# Mio 色彩引擎与 StylePack 三层视觉架构配方

**核心原则：双端统一三层无环插件架构（L1 色彩引擎 / L2A 契约插槽核心 / L2B 风格包插件），业务层 100% 面向插槽编程，绝不硬编码颜色、风格 ID 特判或魔法叠层。**

动手前必读对应端静态红线：[android-ui.md](../../rules/android-ui.md) · [desktop-ui.md](../../rules/desktop-ui.md) · [ux-copy-and-strings.md](../../rules/ux-copy-and-strings.md)，面向用户文案、设置项开关与全量词汇审查清单见 [references/ux-string-review-guide.md](references/ux-string-review-guide.md)，架构详情见 [docs/guides/design-system-and-stylepacks.md](../../../docs/guides/design-system-and-stylepacks.md) 与 [ADR-0011](../../../docs/adr/0011-color-engine-stylepack-three-tier-decoupling.md)。

## 一、双端三层接线边界（静态门禁强拦）

| 层级 | Android 落位 | Desktop 落位 | 绝对红线 |
|---|---|---|---|
| **L1 色彩引擎** | `:client:color` | `desktop/src/designsystem/color/` | 纯算法与调色板生成，禁依 L2B 与业务层 |
| **L2A 插槽契约核心** | `:client:designsystem` | `desktop/src/designsystem/core/` | **零静态色板静默兜底**；禁依 L1 与 L2B；Compose `interface` `@Composable fun` 禁默认体（S5） |
| **L2B 风格包插件** | `:client:stylepacks` | `desktop/src/designsystem/packs/` | 实现视觉槽位渲染，与 L1 互不可见 |
| **唯一装配根** | `:app` | `desktop/src/bootstrapStyleSystem.ts` | 唯一允许将 L1 + L2A + L2B 装配并注入运行时 |

## 二、视觉组件实现五条铁律

1. **极端风格不覆写**：封装助手在极端风格（0dp 直角、零阴影、零模糊、粗边框 Brutalist）下不得暗中硬覆写圆角、阴影或描边。
2. **禁 Write-Only Token**：任何新增样式字段、`data-*` 属性或转场枚举必须在下游渲染器/CSS 中有真实消费分支。
3. **弹窗与叠层统一收口**：Android 菜单锚点必走 `AppPopover`（`popoverGate`），禁裸写 `.dp`/`.sp`（`dimensGate`）；Desktop 一律用 `desktop/src/designsystem/core/layers.ts`（`Z_CLASS`/`Z_LAYER`），禁裸 `z-20`/`z-50`。
4. **新界面 Anti-AI-Slop 自检**：克制信息密度与焦点数量（单屏一焦点）、保持稳定对齐网格与真实排版层级，杜绝堆砌无意义渐变、霓虹边框、虚假装饰徽章与千篇一律卡片海；官网严格遵守 [website/README.md](../../../website/README.md) 黑曜石暗房视觉规范。
5. **零棘轮欠债**：新增代码绝不往 `baseline.json` 塞新豁免；如任务要求清零，必跑 `python tools/style_socket_gate.py --zero-debt`。

## 三、双端视觉门禁验收命令（PowerShell 5.1）

```powershell
# Android 五大静态视觉/架构门禁 + 受影响 Compose Robolectric 测试（--rerun）
cd android; .\gradlew.bat :app:compileDebugKotlin lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate --console=plain

# Desktop 28 项静态门禁（含 Gate #28 三层解耦与 z-index 校验）+ 全测 + 构建
cd desktop; pnpm.cmd check; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; pnpm.cmd build
```
