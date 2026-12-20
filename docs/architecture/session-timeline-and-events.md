# 会话树、单轨时间线、SSE 事件总线与可观测性

> **状态**：CANONICAL · **最后核对**：2026-12-20 · **覆盖范围**：Rust 真核（`mio-db` / `mio-session` / `mio-server`）与双端客户端

本篇定义 Mio 的**三层配置模型、单轨 Agent 线性时间线（开场白唯一可切窗口）、大部件 Blob 外置、单连接 SSE 事件总线与 `PartPatch` 增量协议，以及 JSONL 旁路审计、Flow 活体探针与离线评测底座**（决策见 [ADR-0004](../adr/0004-single-track-timeline-and-sse-delta.md)，线协议见 [api-and-protocol.md](../specs/api-and-protocol.md)）。

---

## 1. 逻辑三层 × 配置三层模型

- **组织与配置三层**：`全局（GLOBAL） → 工作区默认（WORKSPACE） → 会话覆盖（SESSION）`（由 `agent_config` 与 `workspace_config` 承载，会话绑定 `workspaceId` / `workspace_cwd` / `workspace_binding_id` 落在 `session` 表列）。
- **27 项 `SessionConfig` 契约**（经 [contracts.json](../specs/contracts.json) 机械锁死）：
  - 全部合并逻辑统一收口至单一原语 [effective_config.rs](../../core-rs/crates/mio-kernel/src/effective_config.rs)，合并时严格剥离 `Value::Null` 防止击穿客户端强类型解码；
  - 新建会话采用「草稿软配置 → 落户固化副本」语义：未发首条消息前随工作区默认配置联动，一旦发消息建会话即按 `NewChatDto` 原子物化配置副本，不受后续全局或他工作区修改污染；
  - `unfold_summary` 严格校验目标消息含 `summary` 部件，拒删普通消息（HTTP 400）。

---

## 2. 单轨 Agent 线性时间线与 Blob 外置

系统采用**单轨 Agent 线性时间线**（底层复用 `(slot_id, slot_order, version_index, is_selected)` 表结构，零额外分支膨胀）：

- **开场白唯一可切窗口（发消息即锁死清废稿）**：仅在会话**尚未出现任何 `User` 消息前**允许切换多版本开场白（`versions` 暴露全部版本、`select_version` 返回成功，且禁止直接对开场白调 `regenerate`）。一旦写入首条 `User` 消息（`append_user`），同一 SQLite 写事务内立即物理删除本会话全部 `is_selected = 0` 废稿并锁死版本切换——此后 `select_version` 恒拒，`get_timeline`/`get_window`/`list_message_versions` 仅返回单元素 `[selected.id]`（全端 UI 自动隐藏非开场白 `< 1/N >` 切换器），并发射 `Invalidate(MESSAGES)` 刷新前端（[messages.rs](../../core-rs/crates/mio-db/src/messages.rs) · [messages_write.rs](../../core-rs/crates/mio-db/src/messages_write.rs)）。
- **单轨重试与原地编辑**：重试用户消息调用 `reset_after`（删其后槽位并重答）；重试助手消息调用 `reset_from`（删本消息及全部下游轮次并重答，保证文件改动/子代理/检查点与 KV-Cache 因果单一）；编辑消息原地更新目标行正文并清空过时 `stats_json`/`receipt_placement`（同时过滤 `NativeState` 防脏状态残留）。多路线探索统一走**会话分叉（`POST /sessions/{id}/branch`）**。
- **摘要锚点与分叉**：槽位步长 `SLOT_STEP = 10_000`，摘要作为标准 Assistant 行插在 `tailOrder` 与 `nextOrder` 中点；上下文窗口 `ChainWindow` 从最新 `Summary` 切到尾部。分叉复制全部消息与部件并重映射 `foldedFromId`/`foldedToId`。
- **大部件 Blob 外置**：单部件超 **`131,072`** 字符自动原子落盘 `<data_root>/part_blobs/<sha256>.utf8`，SQLite 存哨兵 `mio-blob://v1/<sha256>?chars=<len>\n<2048字预览>`，防止 WAL 写放大与 SSE 帧膨胀（[blob_store.rs](../../core-rs/crates/mio-db/src/blob_store.rs)）。
- **容错反序列化**：`ChatRole::parse_db` 与 `ReceiptPlacement::parse_db` 均为大小写不敏感匹配（兼容历史 `"USER"` 行）；`mcp_app` 与 `hook` 部件读取兼容带/不带 `"type"` 标签，单行异常降级不崩整条时间线。

---

## 3. 单连接 SSE 事件总线、`PartPatch` 与 0ms 升格

```mermaid
flowchart LR
    Runner["TurnRunner / Route 写操作"] --> Bus["ServerEventBus (1024 槽环形缓冲 + 单调 seq)"]
    Bus -->|"GET /api/v1/events (Last-Event-ID)"| Client["客户端单一 SSE 连接"]
    Bus -.->|"PartPatch (6 op, base_rev/rev)"| Client
    Bus -.->|"Invalidate(scope, id) + committedMessage"| Client
    Bus -.->|"断线跨圈 / 重启 -> Invalidate(ALL)"| Client
```

- **16 类事件 × 32 个 `InvalidateScopes`**：严格对齐 [contracts.json](../specs/contracts.json)，`PartPatch` 统一 6 种操作（`append_text`、`append_thinking`、`append_tool_arguments`、`append_part`、`replace_part`、`reset`，其中工具入参流式增量与 `ToolCallStatus` 状态机详见 [tool-execution-semantics.md](tool-execution-semantics.md)）与 `MAX_INPLACE_PATCHES = 3`（[part_patch.rs](../../core-rs/crates/mio-model/src/part_patch.rs) · [PartPatchCodec.kt](../../core/server-api/src/main/java/com/mine/mio/core/server/api/PartPatchCodec.kt)）。
- **0ms 原位升格**：回复终态提交时在 `Invalidate(MESSAGES, Some(sessionId))` 中附带完整 `committedMessage` 与 `versions`，客户端原地替换在飞气泡，零闪烁。
- **心跳与五域版本防覆写**：SSE 心跳帧严禁携带 `.id("0")` 避免覆写客户端 `Last-Event-ID`；客户端（Android `RemoteSessionHub` 与 Desktop `chatStreamLifecycle`/`chatSnapshotSync`）均维护五域单调版本号（`interactions`/`pendingQueue`/`todos`/`permission`/`liveState`），防止慢 HTTP `watchSession` 快照倒写更新鲜的 SSE 态。

---

## 4. 可观测性、JSONL 旁路日志与离线评测

| 能力 | 实现规格与硬上限 | 权威源码落点 |
|---|---|---|
| **JSONL 旁路审计** | 落盘 `<data_dir>/session_logs/`，单段 **`16 MiB`** 切段、最多保留 **`5`** 历史段、`64 KiB` 尾扫续号；单行读取硬上限 **`4 MiB`**（超长损坏行零分配跳过并保持后续 `offset` 精确），`read_tail` 用有界 `VecDeque` 环，HTTP 查询 `limit` 钳制 `<= 5000`（全磁盘读走 `spawn_blocking`）。 | [jsonl_log.rs](../../core-rs/crates/mio-session/src/jsonl_log.rs) · [routes/observability.rs](../../core-rs/crates/mio-server/src/routes/observability.rs) |
| **提示词快照** | 内容寻址 `blobs/<sha256>.json[.gz]`（`> 8 KiB` 自动 gzip 压缩，兼容 `snapshotHash`/`hash` 键）。 | [snapshot_store.rs](../../core-rs/crates/mio-session/src/snapshot_store.rs) |
| **活体数据流（`FlowHub`）** | 12 模块 × 7 相位 × 31 端口，`150ms` 节流、`256` 最近环、`300s` TTL、`512` 总线；无订阅者零高频推送开销，经 `/api/v1/flow/{snapshot,stream}` 暴露。 | [flow_hub.rs](../../core-rs/crates/mio-session/src/flow_hub.rs) · [flow_redact.rs](../../core-rs/crates/mio-session/src/flow_redact.rs) · [flow.rs](../../core-rs/crates/mio-model/src/flow.rs) |
| **会话删级联** | 递归收集整棵父子会话树 → 停跑拆 Actor 与子代理取消树 → 终止该会话全部运行中后台 Shell 进程 → 删 DB 行与会话锚定自动化 → 异步清理 6 类磁盘 Sidecar（`session_logs`、`checkpoints`、`tool_spills`、`subagents`、`checkpoints/index.db`、孤儿 `part_blobs`）。 | [session_cleanup.rs](../../core-rs/crates/mio-kernel/src/session_cleanup.rs) |
| **离线评测（`mio_eval`）** | 独立评测库与 CLI，基于 JSONL 轨迹回放与规则/成本指标打分。 | [eval.rs](../../core-rs/crates/mio-session/src/eval.rs) · [mio_eval.rs](../../core-rs/crates/mio-server/src/bin/mio_eval.rs) |

---

## 5. 功能文件簇映射表（Feature File-Cluster Map）

| 功能文件簇 | 核心文件落点 | 职责与依赖关系 |
|---|---|---|
| **会话与时间线存储簇** | [sessions_db.rs](../../core-rs/crates/mio-db/src/sessions_db.rs) · [workspace_config_db.rs](../../core-rs/crates/mio-db/src/workspace_config_db.rs) · [messages.rs](../../core-rs/crates/mio-db/src/messages.rs) · [messages_write.rs](../../core-rs/crates/mio-db/src/messages_write.rs) · [message_parts_write.rs](../../core-rs/crates/mio-db/src/message_parts_write.rs) · [blob_store.rs](../../core-rs/crates/mio-db/src/blob_store.rs) · [routes/sessions.rs](../../core-rs/crates/mio-server/src/routes/sessions.rs) | 负责会话 CRUD、三层配置读写、单轨时间线窗口/分叉/清理废稿与大部件外置。 |
| **SSE 事件总线与实时流簇** | [event_bus.rs](../../core-rs/crates/mio-server/src/event_bus.rs) · [mio-server/src/lib.rs](../../core-rs/crates/mio-server/src/lib.rs) · [routes/runtime.rs](../../core-rs/crates/mio-server/src/routes/runtime.rs) · [part_patch.rs](../../core-rs/crates/mio-model/src/part_patch.rs) · [ServerEventStream.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/ServerEventStream.kt) · [httpTransport.ts](../../desktop/src/api/httpTransport.ts) | 单调序列号广播、`Last-Event-ID` 断线续播、跨圈 `Invalidate(ALL)` 与双端 SSE 客户端恢复。 |
| **可观测性与抓包日志簇** | [jsonl_log.rs](../../core-rs/crates/mio-session/src/jsonl_log.rs) · [snapshot_store.rs](../../core-rs/crates/mio-session/src/snapshot_store.rs) · [network_log.rs](../../core-rs/crates/mio-session/src/network_log.rs) · [flow_hub.rs](../../core-rs/crates/mio-session/src/flow_hub.rs) · [routes/observability.rs](../../core-rs/crates/mio-server/src/routes/observability.rs) · [RemoteFlowTelemetrySource.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteFlowTelemetrySource.kt) | 统一提供会话审计轨迹、提示词快照、HTTP 抓包脱敏与活体数据流探针。 |
| **HTTP 路由分域总簇（19 文件）** | [routes/mod.rs](../../core-rs/crates/mio-server/src/routes/mod.rs) · [core.rs](../../core-rs/crates/mio-server/src/routes/core.rs) · [sessions.rs](../../core-rs/crates/mio-server/src/routes/sessions.rs) · [runtime.rs](../../core-rs/crates/mio-server/src/routes/runtime.rs) · [assets.rs](../../core-rs/crates/mio-server/src/routes/assets.rs) · [files.rs](../../core-rs/crates/mio-server/src/routes/files.rs) · [host_fs.rs](../../core-rs/crates/mio-server/src/routes/host_fs.rs) · [workenv.rs](../../core-rs/crates/mio-server/src/routes/workenv.rs) · [workenvs_full.rs](../../core-rs/crates/mio-server/src/routes/workenvs_full.rs) · [knowledge_memory.rs](../../core-rs/crates/mio-server/src/routes/knowledge_memory.rs) · [automations.rs](../../core-rs/crates/mio-server/src/routes/automations.rs) · [creation.rs](../../core-rs/crates/mio-server/src/routes/creation.rs) · [mcp_runtime.rs](../../core-rs/crates/mio-server/src/routes/mcp_runtime.rs) · [plugins.rs](../../core-rs/crates/mio-server/src/routes/plugins.rs) · [ops.rs](../../core-rs/crates/mio-server/src/routes/ops.rs) · [ops_backup.rs](../../core-rs/crates/mio-server/src/routes/ops_backup.rs) · [sync.rs](../../core-rs/crates/mio-server/src/routes/sync.rs) · [observability.rs](../../core-rs/crates/mio-server/src/routes/observability.rs) · [debug_harness.rs](../../core-rs/crates/mio-server/src/routes/debug_harness.rs) | Axum `/api/v1/*` 全部业务路由按域解耦拆分，统一走 `ApiError`（剥离内部错误前缀）、Bearer/Web Cookie 鉴权与 `invalidate()` 广播。 |
