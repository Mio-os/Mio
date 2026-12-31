# Mio Desktop / Web 客户端（`desktop/`）

<!-- BEGIN:mio-agent-rules -->
- **必读规则**：动手前先读 [desktop-ui.md](../.agents/rules/desktop-ui.md) 与 [global-redlines.md](../.agents/rules/global-redlines.md)。
- **视觉与叠层纪律**：组件、色彩引擎与风格包走 [stylepack-ui](../.agents/skills/stylepack-ui/SKILL.md)；所有悬浮层/弹窗 `z-index` 必须取自 `desktop/src/designsystem/core/layers.ts`（`Z_CLASS`/`Z_LAYER`），严禁裸写魔法值。
- **命令前缀**：Windows PowerShell 5.1 统一调用 `pnpm.cmd`（避免脚本策略阻断）。
<!-- END:mio-agent-rules -->

## 1. 工程结构（Tauri 2 + React 19 + TypeScript）

- **`src/api/`**：唯一后端通信层 `MioBackendClient`、`capabilities.ts` 与脚本生成契约 `src/api/generated/`（严禁手改生成文件）。
- **`src/designsystem/`（零业务/状态/宿主依赖）**：三层无环拆分——`color/`（L1 色彩引擎）· `core/`（L2A 纯契约核心，零默认组件/图标/中性 CSS 引脚与静态色板兜底，`StylePack` 8 槽编译期必填）· `packs/`（L2B 风格包插件，6 套 OS 100% 原生自供与 121 引脚自主化），由 `src/bootstrapStyleSystem.ts` 唯一装配（Gate #28–#31 强校验）。
- **`src/shared/`**：跨模块纯工具与公共状态原语（禁反向依赖 `shell/` 或 `features/`）。
- **`src/shell/`**：窗口框架、停靠栏、多节点切换、路由与保活页容器。
- **`src/features/<name>/`**：独立业务特性（彼此禁止跨模块直引）。
- **`src-tauri/`**：Tauri 2 原生宿主壳与 `mio-server-rs` Sidecar 生命周期管理（不承载通用业务后端）。
- **`scripts/check-gates.mjs`**：桌面静态架构与视觉门禁（Gate #1–#31）。

## 2. 常用验证命令（PowerShell 5.1）

```powershell
# 秒级定向检查
cd desktop; pnpm.cmd typecheck
cd desktop; pnpm.cmd gates
cd desktop; pnpm.cmd test -- tests/turnProcessModel.test.tsx

# 交付前全量终验（类型 + 全量门禁 + Vitest + 生产构建与 Release 剥离校验）
cd desktop; pnpm.cmd check; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; pnpm.cmd build

# 修改 src-tauri/ 时的独立 Rust 校验
cd desktop\src-tauri; cargo test; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; cargo clippy --all-targets -- -D warnings
```

## 3. Known Tradeoffs

- **桌面端与纯 Web 共享同一套 React 前端**：同一构建产物可嵌入 Tauri 也可由 `mio-server --web-dir` 托管，代价是原生桌面宿主能力必须通过 `shellCapabilities` 渐进探测而非假设存在。
- **保活页（Keep-Alive）切换延迟优化**：切换设置/聊天页保活 DOM 状态以消除重渲染闪烁，代价是必须显式防范过期闭包并在切换节点/工作区时清零旧上下文。
- **`vite.config.ts` 与 `vitest.config.ts` 宏同步**：维护双配置增加少量同步负担，换取单测与生产裁剪行为高度一致（生产裁剪最终以 `pnpm.cmd build` 实扫 `desktop/dist` 为准）。

## 4. 关联手册

- [色彩引擎与风格包](../docs/guides/design-system-and-stylepacks.md) · [构建与运维](../docs/guides/ops-and-build.md) · [协议鉴权与排障](../docs/guides/protocol-and-auth.md)
