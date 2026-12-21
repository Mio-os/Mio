# Architecture Decision Records (ADR)

本目录记录不可变的重大架构决策。已定稿（`Accepted`）的 ADR 不做回改；若未来推翻或替代，新建下一编号 ADR 并标注 `Supersedes: ADR-NNNN`。

| 编号 | 决策主题 | 状态 | 日期 |
|---|---|---|---|
| [ADR-0001](0001-dual-kernel-shared-protocol.md) | 双核同协议无头架构与平台私有插头解耦 | Superseded by ADR-0007 | 2026-12-15 |
| [ADR-0002](0002-union-ui-and-dual-capability-tables.md) | 三端 UI 全能力共集与双能力表分离 | Accepted | 2026-12-15 |
| [ADR-0003](0003-workspace-workenv-separation-and-os-sandbox.md) | 工作区与工作环境解耦及全平台 OS 级严格沙箱 | Accepted | 2026-12-15 |
| [ADR-0004](0004-single-track-timeline-and-sse-delta.md) | 主聊天单轨时间线与 SSE 增量 Delta 断线续传 | Accepted | 2026-12-15 |
| [ADR-0005](0005-multi-node-four-tier-isolation.md) | 多节点四层存储与缓存隔离架构 | Accepted | 2026-12-15 |
| [ADR-0006](0006-open-plugin-and-skill-standards.md) | 开放标准 Agent Plugins 1.0.0、SEP-2640 技能与内嵌 QuickJS 沙箱 | Accepted | 2026-12-15 |
| [ADR-0007](0007-rust-single-core-retirement-of-jvm.md) | Rust 单核收口与 JVM 后端核物理退役 | Accepted | 2026-12-19 |
| [ADR-0008](0008-tool-execution-occupancy-and-ten-state-lifecycle.md) | 工具前后台占用语义、十态生命周期与流式入参可观测契约 | Accepted | 2026-12-21 |
