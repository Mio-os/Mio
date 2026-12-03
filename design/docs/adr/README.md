# Mio 架构决策记录（ADR）索引

> 本目录记录 Mio 关键技术选型与范式切换（每份 ≤80 行，定稿冻结；方向变化时新建 ADR 并标注 `Supersedes`）。
> 查当前系统完整运作方式请看上级 [活文档总目录](../README.md)。

| 编号 | 决策主题 | 状态 | 日期 | 取代 |
|---|---|---|---|---|
| [ADR-001](ADR-001-三领地架构与单总插座.md) | 三领地物理分层、双发行壳与 `MioClient` 单总插座 | Accepted | 2026-12-02 | 旧扁平核心与多路 `Switchable*Backends` |
| [ADR-002](ADR-002-主聊天单轨时间线与单源Store.md) | 主聊天单轨原位升格与单源 `ChatTimelineStore` | Accepted | 2026-12-03 | 旧双轨 `ChatLiveGeneration` / `ChatUiStateProjection` / `HandingOff` |
| [ADR-003](ADR-003-SSE增量Delta与断点续传协议.md) | SSE 增量 `PartPatch` Delta、`Last-Event-ID` 续传与单点热扇出 | Accepted | 2026-12-03 | 旧每帧全量 `DisplayParts` 与多订阅者冷解码 |
| [ADR-004](ADR-004-多节点四层缓存与存储隔离.md) | 多节点四层缓存架构（L0–L3）与六条隔离硬约束 | Accepted | 2026-12-03 | 散落局部缓存与跨节点共享 SP/目录 |
