# ADR-003：SSE 增量 `PartPatch` Delta、`Last-Event-ID` 续传与单点热扇出

- **状态**：Accepted
- **日期**：2026-12-03
- **取代**：每 token 全量重传 `List<ChatMessagePart>`、无断点续传重连、多订阅者共享冷流解码

## 背景与痛点

1. 云端长回复与多工具调用期间，每帧广播全量 `DisplayParts` 导致 $O(N^2)$ 序列化与带宽开销，弱网/切后台重连会丢帧。
2. 聊天 UI（`KernelEventProjection`）与流体云通知（`AgentLiveUpdateCoordinator`）同时订阅冷 Flow 时，共同竞争同一 `RemotePartsReconstructor`，互相把对方收到的增量误判为 `Duplicate` 丢弃，导致实时工具块丢失。
3. 非终态 `Invalidate(MESSAGES, sid, replyId = null)` 曾误清服务端 `ServerPartsDeltaTracker` 版本号，造成工具期 `rev` 重置与客户端丢弃。

## 行业对标

- **Linear / Discord / W3C SSE 标准**：增量补丁（Delta Patch）+ 单调版本号连续性校验 + `Last-Event-ID` 服务端环形缓冲断点补发 + 客户端连接层单点解码后向多观察者热扇出（Single Collector + Hot Fan-out）。

## 最终决策

1. **增量补丁协议**：新增 `DisplayPartsDelta(baseRev, rev, ops: List<PartPatch>)` 与 `PartPatchCodec`（`AppendText` / `AppendThinking` / `AppendPart` / `ReplacePart` / `Reset`），版本不连续时 O(1) 触发全量快照自愈。
2. **断点续传**：`ServerEventBus` 维护 1024 槽环形事件缓冲；重连携带 `Last-Event-ID` 精准补发缺口，`Heartbeat(resumed = true)` 确认续传成功；`SessionSnapshotDto` 携带 `liveReply*` 支持冷切注水。
3. **单点解码热扇出**：`RemoteSessionHub` 独占一个收集器解码全部 Delta，解码结果经按订阅者隔离的通道热扇出至 UI 与通知消费者；仅在 `replyId != null`（终态落库）时清理服务端 `ServerPartsDeltaTracker`。

## 强约束与落点

- 活文档：[Client-Server 协议与 API 契约](../Client-Server协议与API契约.md)
- 核心入口：`core/server-api/.../ServerEvents.kt`、`PartPatchCodec.kt`、`core/server/.../ServerEventBus.kt`、`core/remote/.../RemoteSessionHub.kt`
