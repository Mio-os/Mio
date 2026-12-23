> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：会话生命周期、消息时间线、POST /sessions/send 执行链路、流式订阅、审批队列、后台作业与附件接口

# 会话、对话运行态、审批与后台作业接口

本篇涵盖 `routes/sessions.rs`、`routes/runtime.rs` 及 `routes/sync.rs` 中的后台作业、权限环境与附件路由，详细说明各接口背后的 Actor 调度、数据库事务、磁盘 Sidecar 清理与 SSE 事件推送。

核心源码：[sessions.rs](../../core-rs/crates/mio-server/src/routes/sessions.rs) · [runtime.rs](../../core-rs/crates/mio-server/src/routes/runtime.rs) · [sync.rs](../../core-rs/crates/mio-server/src/routes/sync.rs) · [session_birth.rs](../../core-rs/crates/mio-kernel/src/session_birth.rs) · [session_cleanup.rs](../../core-rs/crates/mio-kernel/src/session_cleanup.rs) · [actor.rs](../../core-rs/crates/mio-kernel/src/actor.rs) · [runner/mod.rs](../../core-rs/crates/mio-kernel/src/runner/mod.rs)

---

## 一、`POST /api/v1/sessions/send` 的 10 阶段执行链路

单次 `POST /api/v1/sessions/send` 请求依次跨越 `mio-server` → `mio-db` → `mio-prompt` → `mio-knowledge` → `mio-llm` → `mio-agent` → `mio-tools` → `mio-plugin` → `mio-session`：

```mermaid
flowchart TD
    Req["POST /api/v1/sessions/send"] --> S1["1. 会话出生/校验 + 自动标题 + 开场白落库"]
    S1 --> S2["2. SessionActor 懒建 (64槽/10m TTL) -> 忙碌入队(64上限) 或 空闲开跑"]
    S2 --> S3["3. TurnBefore Hook + 用户消息落库(单轨收敛) + 三层配置/模型/工作区解析"]
    S3 --> S4["4. 首步 L2/L3 预压缩 + ContextView 投影 + 宏/记忆/技能/知识库 + PromptBuilder"]
    S4 --> S5["5. AgentLoop 步边界: 两段式 Steer 分段落库 + 认领子代理/后台回执"]
    S5 --> S6["6. StreamDriver: 媒体内联 + 方言/ServerState 链 + O(delta) PartPatch + 三重自愈"]
    S6 --> S7["7. tool_exec: 准入 -> ToolBefore -> 校验 -> 审批 -> Shadow-Git -> 超时 -> L1 Spill -> 扇出栅栏"]
    S7 --> S8["8. DoomLoop 熔断检测 + 步间 L2 批遮罩 / L3 行内 KV 复用压缩"]
    S8 -->|"有工具结果/Steer"| S5
    S8 -->|"终结"| S9["9. bg_receipts 双阶段对账 + 原位升格落库 + TurnAfter + 记忆后台提炼"]
    S9 --> S10["10. RunFinished: 落 run_terminal + 推进 ROUNDS 游标 + 拉起排队/长期目标续跑"]
```

1. **会话创建与首轮初始化**：未传 `sessionId` 时按 Copy-on-Create 物化 `Global ⊕ Workspace ⊕ draftConfig` 并可选原子写入初始 `permissionMode`；`source="user"` 时为默认标题截取前 24 字并广播 `SESSIONS`，空会话首次发消息时展开宏写入多版本开场白。
2. **Actor 调度与收件箱**：会话忙碌时调用 `inbox.try_offer_turn` 入队（上限 64 条，按白名单预读文档附件 ≤128 KiB / 12k 字）并返回 `queued=true`；空闲时若客户端传入 `requestId`，则确定性生成 `reply_id = requestId` 与 `user_message_id = "user_{requestId}"` 供前端乐观合并。
3. **前置钩子与单轨收敛**：触发 `HookEvent::TurnBefore`，支持 `Block` 中止或 `Modify({ promptAdditions })` 尾部追加提示词（不在头部插入以保持 KV-Cache 命中）；用户消息落库时同步删除该会话 `is_selected = 0` 的未选中开场白。
4. **上下文构建与工具装配**：第 0 步按水位尝试 L2 / L3 预压缩；投影内存 `ContextViewStore`；汇总内置、插件与已启用 MCP 生成 `tools[]`；按 `(provider_type, canonical_origin, wire_id)` 过滤异源 `NativeState`；`PromptBuilder` 跳过 `chatHistory·*` 的宏展开以防止 OWASP LLM01 提示词宏注入。
5. **步边界 Steer 分段**：检测到插话时，先将前半段助手回复落库并对账 `bg_receipts`，轮换新 `reply_id` 后落库插话用户消息，确认出队并推进 `prefix_len`。
6. **流式解码与异常自愈**：落盘 `RunCheckpoint`；按滞回水位逐出旧图片；遇到 `ServerState` 锚点失效时执行单次无状态回退，遇到上游拒图时自动卸载图片重试，遇到上下文超限时执行行内 L2 / L3 压缩后重试。
7. **工具批执行**：同批内动态刷新 `offered`；连续 ≥2 个只读工具通过 `Semaphore(6)` 并发执行，写入或外部副作用工具串行执行；按需经历挂起审批、Shadow-Git 快照、外层超时、32k L1 Spill 落盘及子代理扇出汇合。
8. **循环熔断与步间压缩**：在 8 步滑窗内检测连续 3 次相同错误或 `A-B-A-B` 振荡（先注入 `Nudge` 提醒，再次命中则 `Break`）；超水位时执行步间 L2 批遮罩或 L3 行内压缩。
9. **双阶段对账与后置提炼**：落库前后两次对账 `ProcessManager` 以免短命进程残留 `BACKGROUNDED` 状态；正常结束触发 `TurnAfter` 与异步 `MemoryAutoExtractor`；取消或报错时若已有输出则保留半成品（`StreamingArgs → Interrupted`、`Running/AwaitingApproval → Cancelled`、`Backgrounded` 保持运行）。
10. **终态记录与队列续跑**：写入 `run_terminal`（内存保留最近 256 条终态）并推进 `ROUNDS` 自动化游标；若未置 `hard_stopped`，按 `Steer → Turn → Receipt` 优先级拉起下一排队项，或驱动 `GoalStore` 续跑下一轮。

---

## 二、会话管理、配置与 Shadow-Git 快照（`sessions.rs`、`runtime.rs`）

| 方法与路径 | Handler | 内部逻辑与副作用 |
|---|---|---|
| `GET /api/v1/sessions` | `list_sessions` | 按 `parentSessionId`（子代理）或 `assistantId` / 全量 `MAIN` 会话查询（置顶优先、更新时间倒序）；批量合并 `agent_config(SESSION)` 并回填历史 `workspaceCwd`、`workspaceBindingId` 与派生 `modelId` |
| `GET /api/v1/sessions/{id}` | `get_session` | 单会话读取、配置合并与历史字段回填 |
| `POST /api/v1/sessions/new` | `new_chat` | 校验 `draftConfig` 27 键 Class A 白名单（拒绝 Class B 凭据）；Copy-on-Create 物化工作区默认快照；校验助手存在性（不静默回退 `"a1"`）；原子写入初始 `permissionMode` 至数据库与 `InteractionHub`；广播 `Invalidate(sessions)` |
| `PUT /api/v1/sessions/{id}` | `put_session` | 净化 27 键配置，单事务更新 `session` 与 `agent_config`（保留原 `baseline_json`），广播 `Invalidate(sessions)` |
| `DELETE /api/v1/sessions/{id}`<br>`POST /api/v1/sessions/batch-delete` | `delete_session`<br>`batch_delete_sessions` | 执行 7 步级联拆除与 6 类磁盘 Sidecar 清理（详见表后说明），触发 `HookEvent::SessionDeleted` 并广播 `Invalidate(sessions)` |
| `PATCH /api/v1/sessions/{id}/pinned`<br>`POST /api/v1/sessions/batch-pin` | `set_session_pinned`<br>`batch_pin_sessions` | 单事务更新 `session.pinned`（不修改 `updated_at`），广播 `Invalidate(sessions)` |
| `PATCH /api/v1/sessions/{id}/title`<br>`PATCH /api/v1/sessions/{id}/assistant`<br>`POST /api/v1/sessions/{id}/touch` | `rename_session`<br>`set_session_assistant`<br>`touch_session` | 更新标题、助手绑定（空串解绑）或 `updated_at`，广播 `Invalidate(sessions)` |
| `PUT /api/v1/sessions/{id}/config` | `put_session_config` | 净化 27 键后执行三层合并（`Global ⊕ Workspace` 基线 + 旧会话快照 + 补丁），同事务同步 `session.workspace_cwd` 与 `workspace_binding_id`，广播 `Invalidate(sessions)` |
| `POST /api/v1/sessions/{id}/config/reset` | `reset_session_config` | 保留原 3 个工作区定位键，使用当前工作区有效默认快照重置 `agent_config(SESSION)`，广播 `Invalidate(sessions)` |
| `POST /api/v1/sessions/{id}/branch` | `branch_session` | 单事务深拷贝会话、`agent_config` 与全部 `message` / `message_part`，并将 `summary` 分片的 `folded_from_id` / `folded_to_id` 重映射至新消息 ID，广播 `Invalidate(sessions, new_id)` |
| `GET /api/v1/sessions/{id}/checkpoints` | `list_session_checkpoints` | 查询 `<data_dir>/checkpoints/index.db`（WAL，上限 `1..200`）；未启用 Shadow-Git 时返回 `[]` |
| `POST /api/v1/sessions/{id}/checkpoints/{cpId}/restore` | `restore_session_checkpoint` | 会话运行中返回 `409`；恢复前先拍摄 `pre_restore` 快照（排除 >5 MiB 文件，不触碰用户 `.git`），差量删除快照后新增的文件，再经 `read-tree --reset` 与 `checkout-index -a -f` 原子检出，广播 `Invalidate(workenv)` 与 `Invalidate(workspace)`（注：无 checkpoint diff 路由） |

### 会话删除的 7 步拆除链路
1. BFS 收集目标会话及全部后代子代理会话树。
2. 挂载 RAII `DeletingSessionsGuard`，拦截在途回执防止重新拉起已删 Actor。
3. 级联取消运行中的子代理任务树。
4. 摘除 `SessionActor`，发送 `Shutdown(discard_partial=true)`（最多等待 3s），终止归属该会话的全部 Shell 子进程并清理 6 处内存状态。
5. 单事务删除 `message`、`agent_config`、`session_permission`、绑定的非系统 `automation_tasks` 及 `session` 行，同步移除内存调度项。
6. 清理 6 类磁盘 Sidecar：`session_logs`、`checkpoints` JSON、`tool_spills`、`subagents` JSON、Shadow-Git `index.db` 记录与 git ref，并执行 `prune_unreferenced_blobs` 回收满 60s 的孤儿 Blob。
7. 发射 `HookEvent::SessionDeleted` 与 `Invalidate(sessions)`。

---

## 三、时间线、消息读写与单轨编辑（`sessions.rs`、`runtime.rs`）

| 方法与路径 | Handler | 内部逻辑与副作用 |
|---|---|---|
| `GET /api/v1/sessions/{id}/messages` | `get_timeline` | 按 `slot_order` 拍平当前选中消息；存在 `User` 消息后固定为单版本；水合 12 种 `message_part` 与 `mio-blob://v1/` 外置大块（>128 KiB） |
| `POST /api/v1/sessions/{id}/messages/window` | `get_window` | 围绕锚点按固定页宽 30 切片（`Around` / `Before` / `After` / `Refresh`），仅懒加载窗口内消息的 `message_part` 与外置 Blob |
| `GET /api/v1/sessions/{id}/messages/exists` | `has_any_message` | 检查会话是否已存在任意消息 |
| `POST /api/v1/sessions/{id}/messages/user` | `append_user` | 单事务内先清理 `is_selected=0` 分支，按 `slot_order += 10_000` 追加消息，>128 KiB 分片外置至 `part_blobs/`，广播 `Invalidate(messages)` |
| `GET /api/v1/messages/{id}/versions`<br>`POST /api/v1/messages/{id}/select` | `versions_of`<br>`select_version` | 仅允许在首条 `User` 消息之前切换开场白版本；会话运行中返回 `409`；切换后广播 `Invalidate(messages)` |
| `PUT /api/v1/messages/{id}`<br>`DELETE /api/v1/messages/{id}`<br>`POST /api/v1/messages/{id}/reset-after` | `edit_message`<br>`delete_message`<br>`reset_after` | 会话运行中均返回 `409`。`PUT` 按完整 `parts` 覆写并清空 `stats_json`；`DELETE` 删除选中版本时自动升格同槽最高版本；`reset-after` 删除后续 `slot_order` 消息；均广播 `Invalidate(messages)` |
| `POST /api/v1/messages/unfold-summary` | `unfold_summary` | 校验目标消息包含 `type='summary'` 分片（防止误删普通消息），删除摘要行以还原被折叠的原始时间线，广播 `Invalidate(messages)` |
| `POST /api/v1/messages/attachment-referenced` | `is_attachment_referenced` | 查询指定路径是否仍被 `message_part(image|document|deliverable)` 引用 |
| `POST /api/v1/sessions/{id}/edit`<br>`POST /api/v1/sessions/{id}/delete-message`<br>`POST /api/v1/sessions/{id}/select-version` | `edit_session_message`<br>`delete_session_message`<br>`select_session_version` | 校验消息归属当前 `session_id`（运行中返回 `409`）。`edit` 原地替换首个 `Text` 分片并剥离全部 `NativeState`，避免旧签名或服务端状态锚点导致上游报错 400 |
| `POST /api/v1/sessions/{id}/compress` | `compress_session` | 获取 `SessionCompressGuard`（运行中或并发压缩返回 `SKIPPED`），依次执行 L2 裁剪与 L3 分块 LLM 摘要（120s 超时），按 `slot_order` 插入 `Summary` 并重置熔断计数，广播 `Invalidate(messages)` |
| `POST /api/v1/models/choose` | `choose_model` | 更新指定会话 `agent_config`（传 `sessionId`）或全局配置（未传 `sessionId`）的 `chatModelId`，同步写入 `selection.model_id`，按需广播 `assistants` / `sessions` / `config` 与 `selection` |

---

## 四、实时对话控制、观测流、队列、权限与审批（`runtime.rs`）

| 方法与路径 | Handler | 内部逻辑与副作用 |
|---|---|---|
| `POST /api/v1/sessions/send` | `send_chat` | 执行第一节 10 阶段链路；队列已满、消息为空或目标会话不存在时返回 `409` |
| `POST /api/v1/sessions/{id}/submit`<br>`POST /api/v1/sessions/{id}/submit-card` | `submit_external`<br>`submit_card` | 复用 `send_chat(..., source="external")`（跳过自动标题、开场白落库与记忆自动提炼，Flow 起点标记为 `subagent`） |
| `POST /api/v1/sessions/{id}/watch`<br>`POST /api/v1/sessions/{id}/unwatch`<br>`GET /api/v1/sessions/{id}/snapshot` | `watch_session`<br>`unwatch_session`<br>`session_snapshot` | 存在活跃 Actor 时读取内存 `live_state` 与 5 域快照；无活跃 Actor 时不创建 Actor，仅懒加载持久化权限组装 `SessionSnapshotDto` |
| `GET /api/v1/sessions/{id}/stream` | `session_stream` | 先订阅事件总线再拍取初始快照以避免建连窗口丢帧；首帧推送 `SessionSnapshot`，后续按 `session_id` 过滤与 `seq` 去重；发生 `Lagged` 时自动 `subscribe_resync` 并重推 `SessionSnapshot`；每 15s 发送不带 `id` 的心跳帧 |
| `POST /api/v1/sessions/{id}/stop`<br>`POST /api/v1/sessions/{id}/cancel` | `stop_session`<br>`cancel_session` | 均级联取消子代理树、停止长期目标并触发 3s 协作取消与半成品落库。区别在于：`stop` 设置 `hard_stopped=true` 阻断后续队列、回执与目标自动续跑；`cancel` 仅中止当前轮，收口后继续消费排队项 |
| `POST /api/v1/sessions/{id}/regenerate` | `regenerate` | 校验会话与消息归属（拒绝重生成纯开场白），确认 `active_run.is_none()` 后删除截断点消息并执行 `prune_unreferenced_blobs`，广播 `Invalidate(messages)` 后拉起新回合 |
| `POST /api/v1/sessions/{id}/enqueue` | `enqueue_steer` | 仅在会话运行中接受 `PendingKind::Steer` 入队（上限 64），广播 `PendingQueueState` 并唤醒 `wait_for_receipt_or_steer` |
| `GET /api/v1/sessions/{id}/pending`<br>`POST /api/v1/sessions/{id}/pending/{pid}/promote`<br>`DELETE /api/v1/sessions/{id}/pending/{pid}`<br>`POST /api/v1/sessions/{id}/pending/{pid}/take`<br>`POST /api/v1/sessions/{id}/pending/stop-and-send` | `list_pending`<br>`promote_pending`<br>`remove_pending`<br>`take_pending`<br>`stop_and_send_pending` | 管理待发队列（`Turn→Steer` 提权、删除、撤回编辑），移除排队自动化项时同步释放并发槽。`stop-and-send` 按 CAS 校验 `expectedRunId`，取出目标排队项后调用 `stop_session` 等待退出（≤1s），随即以该项发起 `send_chat` |
| `GET /api/v1/sessions/{id}/permission`<br>`POST /api/v1/sessions/{id}/permission`<br>`POST /api/v1/sessions/{id}/permission/confirm`<br>`POST /api/v1/sessions/{id}/permission/cancel` | `get/request/confirm/cancel_session_permission` | 切换至 `FULL` 采用两步确认：先返回 `challengeId` 暂不生效，待 `/confirm` 校验通过后写入 `session_permission`；权限降级时清空 `remembered_patterns`；每次变更广播 `ServerEvent::PermissionState` |
| `GET /api/v1/sessions/{id}/todos` | `list_todos` | 首次读取从 `<data_dir>/todos/<sid>.json` 懒加载并缓存于 `InteractionHub` |
| `POST /api/v1/approvals/{requestId}` | `resolve_approval` | 移除挂起审批项，校验 `rememberPattern` 必须与原审批卡片声明值完全一致方可写入白名单，广播 `InteractionsSnapshot` 并通过 `oneshot` 唤醒等待中的工具协程 |
| `POST /api/v1/questions/{questionId}` | `answer_question` | 移除待答问题，广播 `InteractionsSnapshot` 并通过 `oneshot` 唤醒 `ask_user_question` |
| `GET /api/v1/runs`<br>`GET /api/v1/runs/{runId}`<br>`POST /api/v1/runs/{runId}/cancel` | `list_runs`<br>`get_run`<br>`cancel_run` | `list` 返回内存中的运行中回合及最近 256 条终态；`get` 未命中内存时回查 SQLite `run_terminal` 表；`cancel` 反查所属 `session_id` 后委托 `cancel_session` |

---

## 五、后台作业、权限环境与附件存储（`sync.rs`）

| 方法与路径 | Handler | 内部逻辑与副作用 |
|---|---|---|
| `GET /api/v1/background-jobs` | `list_background_jobs` | 聚合 Shell `ProcessManager`、Video `CreationProfileStore` 与 ComfyUI `CreationProfileStore::list_comfy_jobs` 三路任务并按 `startedAt DESC` 排序（注：不含 AI 工具写入 `CreationService` 的 ComfyUI 任务，且无 `/dismiss` 路由） |
| `GET /api/v1/background-jobs/{id}/output` | `read_background_job_output` | 按 Shell 完整输出 → Video `[phase] detail` → ComfyUI `[state] detail` 顺序回查 |
| `POST /api/v1/background-jobs/{id}/cancel` | `cancel_background_job` | Shell 任务终止整棵进程树（退出后经 `on_change` 广播 `background_jobs`，并通过 `bg_receipts` 原地将消息内工具卡更新为 `CANCELLED`，不唤醒会话续跑）；Video 任务停止本地轮询并置为 `PAUSED`；成功返回后广播 `Invalidate(background_jobs)` |
| `GET /api/v1/sessions/{id}/permission-env` | `get_permission_env` | 按 ADR-0003 优先级（`workspaceCwd > workspaceId > workenv.host_path > default_dir`）探测工作区目录可用性（`SHARED` 或 `SHARED_UNAVAILABLE`） |
| `POST /api/v1/attachments/retain`<br>`POST /api/v1/attachments/sweep` | `retain_attachments`<br>`sweep_attachments` | `retain` 将草稿中的附件引用（原始串、路径或 `file://`）登记至内存白名单；`sweep` 清理超过保护窗（默认 5 分钟）且未被内存白名单或 `message_part` 引用的孤儿文档 |
| `POST /api/v1/attachments/documents/upload`<br>`GET /api/v1/attachments/documents` | `upload_attachment_document`<br>`list_attachment_documents` | 清洗文件名后通过 `.tmp → rename` 原子写入 `<data_dir>/attachments/documents/<uuid8>_<name>`（位于 `MediaResolver.allowed_roots()` 受控目录内）；列表枚举上限 10,000 项，自动跳过符号链接与 `.tmp-*` |
