# 架构决策记录（ADR）

本目录保存重大的历史架构决策与工程知识边界。已生效（`Accepted`）的记录保留当时的决策背景不做回改；若后续架构演进推翻了旧方案，新建下一编号 ADR 并注明 `Supersedes: ADR-NNNN`。

## 历史知识与边界记录约定

- **封闭范围与 `Out of Scope`**：每份新 ADR 须在《后果与强约束》中显式写明本期**不做/延后**的边界与基线上限；跨会话审计以该边界为准，防止无限扩界或重复开战线。
- **被否决方案（`REJECTED ≠ PROHIBITED`）**：淘汰或未选用的备选方案须注明当时的版本、环境约束与重评前提；仅写入 `.agents/rules/` 或 L0 门禁的条目才构成当前硬禁令。
- **技术实验结论分离**：若决策引用了探路实验/Spike，须分开记录实验**执行态**（`PLANNED / RUNNING / COMPLETED / ABORTED`）与**结论**（`SUPPORTED / NOT_SUPPORTED / INCONCLUSIVE`），禁止将中途终止的实验误记为“方案不可行”。

| 编号 | 主题 | 状态 | 日期 |
|---|---|---|---|
| [ADR-0001](0001-dual-kernel-shared-protocol.md) | 双核同协议无头架构与平台私有插头解耦 | Superseded by ADR-0007 | 2026-12-15 |
| [ADR-0002](0002-union-ui-and-dual-capability-tables.md) | 三端 UI 全能力共集与双能力表分离 | Accepted | 2026-12-15 |
| [ADR-0003](0003-workspace-workenv-separation-and-os-sandbox.md) | 工作区与工作环境解耦及全平台 OS 级沙箱 | Accepted | 2026-12-15 |
| [ADR-0004](0004-single-track-timeline-and-sse-delta.md) | 主聊天单轨时间线与 SSE 增量断线续传 | Accepted | 2026-12-15 |
| [ADR-0005](0005-multi-node-four-tier-isolation.md) | 多节点四层存储与缓存隔离架构 | Accepted | 2026-12-15 |
| [ADR-0006](0006-open-plugin-and-skill-standards.md) | Agent Plugins 1.0.0、SEP-2640 技能与内嵌 QuickJS 沙箱 | Accepted | 2026-12-15 |
| [ADR-0007](0007-rust-single-core-retirement-of-jvm.md) | Rust 单核收口与旧 JVM 后端退役 | Accepted | 2026-12-19 |
| [ADR-0008](0008-tool-execution-occupancy-and-ten-state-lifecycle.md) | 工具前后台占用语义、10 态生命周期与流式入参契约 | Accepted | 2026-12-21 |
| [ADR-0009](0009-android-workspace-isolation-and-legacy-core-purge.md) | Android 独立工程隔离、历史 `:core:*` 彻底清退与四层架构收口 | Accepted | 2026-12-28 |
| [ADR-0010](0010-core-directory-unification-and-desktop-host-consolidation.md) | `core/` 根目录统一、桌面宿主 Rust 收口与核心边界提纯 | Accepted | 2026-12-28 |
| [ADR-0011](0011-color-engine-stylepack-three-tier-decoupling.md) | 独立色彩引擎与全局风格包三层无环解耦及零静默兜底 | Accepted | 2026-12-29 |
| [ADR-0012](0012-global-stylepack-color-orthogonality-and-zero-ratchet-convergence.md) | 双端色彩与风格包全局正交收口、M3E 全栈对齐及棘轮物理清退 | Accepted | 2026-12-30 |
