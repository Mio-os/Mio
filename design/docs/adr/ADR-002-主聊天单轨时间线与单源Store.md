# ADR-002：主聊天单轨时间线与单源 `ChatTimelineStore`

- **状态**：Accepted
- **日期**：2026-12-03
- **取代**：旧双轨（持久消息轨 + `ChatLiveGeneration` / `ChatUiStateProjection` 四流 `combine` + `HandingOff` / `finishingReplies` / `ShownReplies` + `requestId` 假助手占位气泡）

## 背景与痛点

原有聊天页维护「落库历史轨」与「在飞生成轨」两套并行状态，经四流 `combine` 与 `withLive` 叠加拼装列表，再用 `HandingOff` 过渡交接。结果在流式结束、工具分段与云端回传时反复出现气泡闪烁、表格重绘跳动、收尾重复 HTTP 拉取以及状态不同步，连续修补半个月仍此起彼伏。

## 行业对标

- **Telegram / Discord / ChatGPT / Linear**：统一走**单一权威消息时间线（Single Source of Truth）**——流式增量直接原地更新时间线中对应 `replyId` 的条目，落库终态 0ms 原位升格，列表渲染只消费一份有序消息列表。

## 最终决策

1. **单源写入器 `ChatTimelineStore`**：主线程（`Main.immediate`）独占维护每会话唯一权威 `messages` / `versions` / `ObservedTurn`；删除 `ChatTimelineWriter`、`ChatLiveGeneration`、`ChatUiStateProjection`。
2. **0ms 原位升格**：发送瞬间只追真实用户行 + `PendingSend`（不造 `requestId` 假助手气泡）；首事件到达按真实 `replyId` 原位插入助手行；终态事件携带权威消息与版本列表，原位落定（`commitLiveReply`），正常收尾 0 次 HTTP 重拉。
3. **前端平滑排空（Drain）**：前台消费层经 `ContentDelivery`（`liveForeground` + `DrainTextCatchUpMs = 70ms`）+ `BubbleDrainTracker` 平滑释放文本，消除大块到达的瞬时跳帧。

## 淘汰方案与代价

- 放弃「历史列表 + 独立在飞覆盖层 + HandingOff 交接状态机」双轨设计：双轨天生存在切换瞬间身份/高度/布局跳变。

## 强约束与落点

- 活文档：[聊天单轨时间线与流式渲染](../聊天单轨时间线与流式渲染.md)
- 核心入口：`feature/chat/.../ChatTimelineStore.kt`、`ChatGenerationHost.kt`、`message/parts/BodyStreamingLocal.kt`（`BubbleDrainTracker`）
