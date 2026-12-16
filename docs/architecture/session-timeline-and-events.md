# 会话树、单轨时间线、SSE 事件总线与可观测性

> **状态**：CANONICAL · **最后核对**：2026-12-16 · **覆盖范围**：Rust / JVM

本篇定义 Mio 的**三层逻辑与二层配置模型、单轨 Agent 线性时间线（首条用户消息前开场白可切、发消息后锁死清废稿）、大部件 Blob 外置、单连接 SSE 事件总线与 `PartPatch` 增量协议以及可观测性底座**（决策见 [ADR-0004](../adr/0004-single-track-timeline-and-sse-delta.md)，线协议见 [api-and-protocol.md](../specs/api-and-protocol.md)）。

---

## 1. 逻辑三层 × 配置二层模型

- **组织三层**：`全局（Global） → 工作区（Workspace） → 会话（Session）`（注：`agent_config` 表作用域为 `GLOBAL`、`SESSION`、`AUTOMATION`，工作区绑定存为会话的 `workspaceId` 及 `session.workspace_cwd`/`workspace_binding_id` 列）。
- **配置二层（27 项 `SessionConfig` 字段，经 [contracts.json](../specs/contracts.json) 锁死）**：
  - **JVM 稀疏实时继承**（[AgentConfigResolver.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/session/AgentConfigResolver.kt) · [AgentConfigRows.kt](../../core/repository/src/main/java/com/mine/mio/core/repository/AgentConfigRows.kt)）：活跃会话（`baseline_json == null`）读时动态合并 `GLOBAL + SESSION overrides`；仅写入差异键，清空 13 个绑定键时存 `JsonNull` 并在解析时映射为 `""` 以覆盖非空全局绑定；`workspaceCwd`/`workspaceBindingId` 单独落在 `session` 表列。
  - **Rust 现态对齐**（[sessions_db.rs](../../core-rs/crates/mio-db/src/sessions_db.rs) · [kernel_sessions.rs](../../core-rs/crates/mio-kernel/src/kernel_sessions.rs)）：合并时严格剥离 `Value::Null` 防止击穿强类型客户端解码（[pitfalls.md](../guides/pitfalls.md)），`list_sessions`/`get_session` 已完整回读 `session.workspace_cwd`/`workspace_binding_id` 并补填至会话配置；`/sessions/{id}/send` 透传 `greeting` 并在空会话自动种入开场白；`unfold_summary` 严格校验目标消息含 `summary` 部件，拒删普通消息（HTTP 400）。

---

## 2. 单轨 Agent 线性时间线与 Blob 外置

双核未采用多分支树或中段历史版本切换，而是统一为**单轨 Agent 线性时间线**（表结构沿用 `(slot_id, slot_order, version_index, is_selected)`，零 Schema 变更，保持双核 Room v1 互通）：

- **开场白唯一可切窗口（发消息即锁死清废稿）**：仅在会话**尚未出现任何 `User` 消息前**允许切换多版本开场白（`versions` 暴露全部开场白版本、`selectVersion`/`select_version` 返回成功，且拒绝直接对开场白调 `regenerate`）。一旦写入首条 `User` 消息（`appendUser`/`append_user`），双核立即在同一写事务内物理删除本会话全部 `is_selected = 0` 废稿并锁死版本切换——此后 `selectVersion`/`select_version` 恒拒（`false`/无操作），`getTimeline`/`getWindow`/`versionsOf` 对全部消息均仅返回单元素 `[selected.id]`（全端 UI 自动隐藏非开场白 `< 1/N >` 切换器），并发射全量 `MESSAGES` 失效刷新前端（[MessageTimeline.kt](../../core/repository/src/main/java/com/mine/mio/core/repository/MessageTimeline.kt) · [MessageRepositoryImpl.kt](../../core/repository/src/main/java/com/mine/mio/core/repository/MessageRepositoryImpl.kt) · [messages.rs](../../core-rs/crates/mio-db/src/messages.rs) · [messages_write.rs](../../core-rs/crates/mio-db/src/messages_write.rs)）。
- **单轨重试与原地编辑**：重试用户消息调用 `resetAfter`（删除其后全部槽位并重答）；重试助手消息调用 `resetFrom`（删除本消息及全部下游轮次并重答，均不派生历史版本分支，保证文件改动/子代理/检查点与 KV-Cache 因果单一）；编辑消息原地更新目标行正文并清空过时 `stats_json`/`receipt_placement`（同 `id` 不派生分支）。多路线探索统一走**会话分叉（`branch`/`fork`）**（[TurnPipelines.kt](../../core/agent/src/main/java/com/mine/mio/core/agent/orchestrate/TurnPipelines.kt) · [actor.rs](../../core-rs/crates/mio-kernel/src/actor.rs) · [kernel_sessions.rs](../../core-rs/crates/mio-kernel/src/kernel_sessions.rs)）。
- **摘要锚点与分叉**：槽位步长 `SLOT_STEP = 10_000`，摘要作为标准 Assistant 行插在 `tailOrder` 与 `nextOrder` 中点；上下文窗口 `ChainWindow` 从最新 `Summary` 切到尾部。分叉（`fork`）复制全部消息与部件并重映射 `foldedFromId`/`foldedToId`。
- **大部件 Blob 外置**：单部件超 **`131,072`** 字符自动原子落盘 `<data_root>/part_blobs/<sha256>.utf8`，SQLite 存哨兵 `mio-blob://v1/<sha256>?chars=<len>\n<2048字预览>`，防止 WAL 写放大与 SSE 帧膨胀（[blob_store.rs](../../core-rs/crates/mio-db/src/blob_store.rs) · [MessagePartBlobStore.kt](../../core/repository/src/main/java/com/mine/mio/core/repository/MessagePartBlobStore.kt)）。
- **跨核序列化对齐**：`mcp_app` 与 `hook` 部件双核均落盘无 `"type"` 标签的扁平 JSON，且双核读取均兼容带/不带 `"type"` 行并单行降级不崩（[MessagePartMapping.kt](../../core/repository/src/main/java/com/mine/mio/core/repository/MessagePartMapping.kt) · [messages.rs](../../core-rs/crates/mio-db/src/messages.rs) · [messages_write.rs](../../core-rs/crates/mio-db/src/messages_write.rs)）；`run_terminal` 终态统一收口到 `RunState`（熔断落 `FAILED` + `failureCode="doom_loop_tripped"`，JVM [KernelRunRecordWire.kt](../../core/kernel/src/main/java/com/mine/mio/core/kernel/KernelRunRecordWire.kt) 亦兼容映射历史 `DOOM_LOOP_TRIPPED` 行）；空槽位 `save_assistant_reply` 安全处理聚合 `NULL`。

---

## 3. 单连接 SSE 事件总线、`PartPatch` 与 0ms 升格

```mermaid
flowchart LR
    Runner["TurnRunner / Route 写操作"] --> Bus["EventBus (1024 槽环形缓冲 + 单调 seq)"]
    Bus -->|"GET /api/v1/events (Last-Event-ID)"| Client["客户端单一 SSE 连接"]
    Bus -.->|"PartPatch (5 op, base_rev/rev)"| Client
    Bus -.->|"Invalidate(scope, id) + committedMessage"| Client
    Bus -.->|"断线跨圈 / 重启 -> Invalidate(ALL)"| Client
```

- **16 类事件 × 32 个 `InvalidateScopes`**：严格对齐 [contracts.json](../specs/contracts.json)，`PartPatch` 统一 5 种操作（`append_text`、`append_thinking`、`append_part`、`replace_part`、`reset`）与 `MAX_INPLACE_PATCHES = 3`（[part_patch.rs](../../core-rs/crates/mio-model/src/part_patch.rs) · [PartPatchCodec.kt](../../core/server-api/src/main/java/com/mine/mio/core/server/api/PartPatchCodec.kt)）。
- **0ms 原位升格**：回复终态提交时在 `Invalidate(MESSAGES, Some(sessionId))` 中附带完整 `committedMessage` 与 `versions`，客户端原地替换在飞气泡，零闪烁。
- **双核总线对齐**：JVM [ServerEventBus.kt](../../core/server/src/main/java/com/mine/mio/core/server/ServerEventBus.kt) 为每订阅者维护 `2048` 槽独立队列并合并连续增量（`coalesceServerEventTail`），5 条 `/messages/*` 写路由已全部回传真实 `sessionId`（[CoreRoutes.kt](../../core/server/src/main/java/com/mine/mio/core/server/routes/CoreRoutes.kt)）；Rust [event_bus.rs](../../core-rs/crates/mio-server/src/event_bus.rs) 与 [routes/runtime.rs](../../core-rs/crates/mio-server/src/routes/runtime.rs) 心跳事件省略 `.id("0")` 绝不覆写浏览器 `Last-Event-ID`，断连/跨圈统一发 `Invalidate(ALL)`。

---

## 4. 可观测性、JSONL 旁路日志与离线评测

| 能力 | Rust 核现态 | JVM 核现态 | 源码落点 |
|---|---|---|---|
| **JSONL 旁路审计** | `<data_dir>/session_logs/`，`16 MiB` 切段、保留 **`5`** 历史段、`64 KiB` 尾扫续号 | `<data_dir>/session-log/`，`16 MiB` 切段、**当前无 5 段裁剪上限**，带索引摘要与 8 KiB 倒扫分页 | [jsonl_log.rs](../../core-rs/crates/mio-session/src/jsonl_log.rs) · [JsonlSessionLog.kt](../../core/session/src/main/java/com/mine/mio/core/session/JsonlSessionLog.kt) |
| **提示词快照** | 内容寻址 `blobs/<sha256>.json[.gz]`（`>8 KiB` 压缩，键 `snapshotHash`/`hash` 双兼容；全部磁盘读路由在 `spawn_blocking` 中执行） | 同路径与 `8 KiB` 阈值（键 `hash`） | [snapshot_store.rs](../../core-rs/crates/mio-session/src/snapshot_store.rs) · [observability.rs](../../core-rs/crates/mio-server/src/routes/observability.rs) · [PromptSnapshotStore.kt](../../core/session/src/main/java/com/mine/mio/core/session/PromptSnapshotStore.kt) |
| **活体数据流（`FlowHub`）** | 12 模块 × 7 相位 × 31 端口，`150ms` 节流、`256` 最近环、`300s` TTL、`512` 总线 | 100% 对称模型与限值（双核无订阅时跳过推送与 detail 构造，但仍记录 active/recent 以支持随时拉取 snapshot） | [flow_hub.rs](../../core-rs/crates/mio-session/src/flow_hub.rs) · [FlowTelemetryHub.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/observability/FlowTelemetryHub.kt) |
| **会话删级联** | ✅ 递归收集整棵父子会话树 → 停跑拆 Actor 与子代理取消树 → 删 DB 行与会话锚定自动化 → 异步清理全部 6 类磁盘 Sidecar（`session_logs`+`session-log`、`checkpoints`、`tool_spills`、`subagents`、`checkpoints/index.db`、孤儿 `part_blobs`） | 挂起会话树 → `WITH RECURSIVE` 删整棵树 → 清理附件/自动化/日志/Spill/ContextView/记忆游标 | [session_cleanup.rs](../../core-rs/crates/mio-kernel/src/session_cleanup.rs) · [SessionLifecycle.kt](../../core/runtime/src/main/java/com/mine/mio/core/runtime/SessionLifecycle.kt) |
| **离线评测（`mio_eval`）** | ✅ 独立评测库与 CLI（[eval.rs](../../core-rs/crates/mio-session/src/eval.rs) · [mio_eval.rs](../../core-rs/crates/mio-server/src/bin/mio_eval.rs)） | ❌ 仅 Rust 提供 | [eval.rs](../../core-rs/crates/mio-session/src/eval.rs) |
