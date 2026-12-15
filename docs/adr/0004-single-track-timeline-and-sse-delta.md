# ADR-0004: 主聊天单轨时间线与 SSE 增量 Delta 断线续传

- **状态**：Accepted
- **日期**：2026-12-15

## 背景
双轨状态（历史列表 + 独立流式临时条）会在回合结束瞬间产生闪烁、跳滚与消息重复；全量消息体 SSE 推送在长回复下带来带宽与重排压力。

## 决策
1. **单轨时间线与 0ms 原位升格**：客户端主聊天维护单源权威时间线（Android `ChatTimelineStore` / Desktop `chatStore`），在飞回复作为同一列表项直接原位演进至持久终态，实现零闪烁提交。
2. **两条永久列表死线**：永远正向列表（禁 `reverseLayout`）；永远一条消息对应一个完整气泡（禁把单条消息拆为多个外层列表项）。
3. **单一 SSE 连接 + 增量 `PartPatch` + `Last-Event-ID` 续传**：服务端统一经 `/api/v1/events` 推送带单调序号 `seq` 的 `ServerEventEnvelope`，环形缓冲支持 `Last-Event-ID` 断线重连补发；数据变更统一广播结构化 `invalidate(scope, id)`，客户端按域精准刷新。

## 后果与强约束
- 所有 32 个 `InvalidateScopes` 常量由 [docs/specs/contracts.json](../specs/contracts.json) 锁定，`contractGate` 强制校验双核一致。
- 所有写路由与内核后台任务状态变迁必须发射对应 `scope`（消息类必带真实 `Some(sessionId)`），避免客户端静态僵死。
