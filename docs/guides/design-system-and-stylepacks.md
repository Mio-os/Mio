# 色彩引擎与 StylePack 设计系统手册

本手册记录 Mio Android 与 Desktop/Web 双端统一的三层无环视觉架构（见 [ADR-0011](../adr/0011-color-engine-stylepack-three-tier-decoupling.md)）、叠层纪律、静态门禁与官网视觉边界（组件开发配方见 [stylepack-ui](../../.agents/skills/stylepack-ui/SKILL.md)）。

---

## 1. 双端三层无环插件架构（L1 / L2A / L2B）

| 层次 | 职责 | Android 模块 | Desktop 目录 | 物理依赖红线 |
|---|---|---|---|---|
| **L1 色彩引擎** | 动态色板计算、对比度校正与语义色生成（含 Material Color Utilities 移植） | `:client:color` | `desktop/src/designsystem/color/` | 零业务、零 UI 控件；与 L2B 互不可见 |
| **L2A 插槽契约核心** | Surface/控件/排版/圆角/动效插槽接口、语义 Token 与叠层常数 | `:client:designsystem` | `desktop/src/designsystem/core/`（Token 样式见 `desktop/src/designsystem/core/styles/tokens.css`，叠层见 `desktop/src/designsystem/core/layers.ts`） | **零静态色板静默兜底**；禁依 L1 与 L2B；Compose `interface` `@Composable fun` 禁默认方法体（S5） |
| **L2B 风格包插件** | 各具象风格包实现（暖纸阅读、极简高对比、粗野主义 Brutalist 等） | `:client:stylepacks` | `desktop/src/designsystem/packs/` | 仅依 L2A 契约实现插槽；与 L1 互不可见 |
| **唯一装配根** | 组合 L1 + L2A + L2B 并注入应用运行时 | `:app` | `desktop/src/bootstrapStyleSystem.ts` | 唯一允许同时引用三层的模块 |

## 2. 视觉不变量与叠层规范

- **业务层 100% 面向插槽编程**：`:feature:*` 与 `desktop/src/features/*` 严禁裸写 M3 控件绕过 StylePack、严禁按风格 ID/基底写 `if/when` 特判、严禁 `solidStyle(...)` 绕过。
- **极端风格不覆写 & 禁 Write-Only Token**：在 0dp 直角、零阴影、零模糊或高对比粗边框风格下，封装助手与遮罩 CSS 不得暗中硬覆写圆角/阴影；任何新增样式字段或 `data-*` 属性必须在下游存在真实可执行消费分支。
- **弹窗与 `z-index` 收口**：
  - Android 菜单统一挂 `AppPopover`（`popoverGate`），禁裸 `.dp`/`.sp`（`dimensGate`），聊天列表严禁 `reverseLayout = true`（`hygieneGate[H20]`）；
  - Desktop 所有悬浮条、弹层、模态框一律取自 `desktop/src/designsystem/core/layers.ts`（`Z_CLASS` / `Z_LAYER`），严禁裸写 `z-20`/`z-50`；`backdrop-filter` 须位于已绘制像素层之上。
- **与官网视觉刻意解耦**：官网（`website/`）采用碳黑高对比暗房风格（Obsidian Studio Gallery，`#050507` 画布、`#34D399` 仅限在线/已复制状态），详见 [website/README.md](../../website/README.md)。

## 3. 双端视觉与架构门禁

- **Android 五大门禁**：`cd android; .\gradlew.bat lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate --console=plain`（全量零欠债终验加跑 `python tools/style_socket_gate.py --zero-debt`）。
- **Desktop 28 项门禁**：`cd desktop; pnpm.cmd check; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; pnpm.cmd build`（含 Gate #28 三层无环校验与 Release 调试面板剥离校验）。
