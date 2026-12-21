> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：`sessions.rs`（26）、`runtime.rs`（32）与 `sync.rs` 关联 8 个端点共 **66 个 HTTP/SSE 接口**的端到端多逻辑调用链与副作用全解析

# 会话、对话运行态、审批、后台作业与附件 API（66 端点）

本篇不仅列出端点路径与载荷，更重点拆解**每个 API 背后真正触发的多模块逻辑链路**（例如一次 `POST /api/v1/sessions/send` 会串联 10 个阶段、横跨 9 个 Rust Crate，而一次 `DELETE /api/v1/sessions/{id}` 会执行 7 层级联停机与 6 类磁盘 Sidecar 清理）。

核心源码：[sessions.rs](../../core-rs/crates/mio-server/src/routes/sessions.rs) · [runtime.rs](../../core-rs/crates/mio-server/src/routes/runtime.rs) · [sync.rs](../../core-rs/crates/mio-server/src/routes/sync.rs) · [session_birth.rs](../../core-rs/crates/mio-kernel/src/session_birth.rs) · [session_cleanup.rs](../../core-rs/crates/mio-kernel/src/session_cleanup.rs) · [actor.rs](../../core-rs/crates/mio-kernel/src/actor.rs) · [runner/mod.rs](../../core-rs/crates/mio-kernel/src/runner/mod.rs)

---

## 一、核心全景图：`POST /api/v1/sessions/send` 的 10 阶段跨逻辑总链

这是全系统最重、覆盖逻辑最多的一条 API（单次调用跨越 `mio-server` → `mio-db` → `mio-prompt` → `mio-knowledge` → `mio-llm` → `mio-agent` → `mio-tools` → `mio-plugin` → `mio-session`）：

```mermaid
flowchart TD
    Req["POST /api/v1/sessions/send"] --> S1["1. 会话出生/校验 + 自动标题 + 开场白落库"]
    S1 --> S2["2. SessionActor 懒建 (64槽/10m TTL) -> 忙碌入队(64上限) 或 空闲开跑"]
    S2 --> S3["3. TurnBefore Hook + 用户消息落库(锁单轨) + 三层配置/模型/工作区解析"]
    S3 --> S4["4. 首步 L2/L3 预压缩 + ContextView 投影 + 宏/记忆/技能/知识库 + PromptBuilder"]
    S4 --> S5["5. AgentLoop 步边界: 两段式 Steer 分段落库 + 认领子代理/后台回执"]
    S5 --> S6["6. StreamDriver: 媒体内联 + 方言/ServerState 链 + O(delta) PartPatch + 三重自愈"]
    S6 --> S7["7. tool_exec: 准入 -> ToolBefore -> 校验 -> 审批 -> Shadow-Git -> 超时 -> L1 Spill -> 扇出栅栏"]
    S7 --> S8["8. DoomLoop 熔断检测 + 步间 L2 批遮罩 / L3 行内 KV 复用压缩"]
    S8 -->|"有工具结果/Steer"| S5
    S8 -->|"终结"| S9["9. bg_receipts 双阶段对账 + 0ms 原位升格落库 + TurnAfter + 记忆后台提炼"]
    S9 --> S10["10. RunFinished: 落 run_terminal + 推进 ROUNDS 游标 + 拉起排队/长期目标续跑"]
```

### 10 阶段关键机制与覆盖逻辑清单
1. **会话出生与首轮收敛**：空 `sessionId` 时按 Copy-on-Create 物化 `Global ⊕ Workspace ⊕ draftConfig` 并可选原子写入软配置 `permissionMode`；`source="user"` 时对默认标题自动截取 24 字并广播 `SESSIONS`，空会话首次发消息自动展开宏写入多版本开场白。
2. **Actor 与收件箱双轨**：忙碌时走 `inbox.try_offer_turn`（上限 64 条，白名单读取文档附件 ≤128 KiB/12k 字）返回 `queued=true`；空闲时若客户端传 `requestId` 则确定性使用 `reply_id = requestId` / `user_message_id = "user_{requestId}"` 实现前端 0ms 乐观合并。
3. **前置钩子与单轨锁定**：`HookEvent::TurnBefore` 可 `Block` 拒跑或 `Modify({ promptAdditions })` 尾追提示词（绝不前置插头以保 KV-Cache）；用户消息落库同时删除该会话 `is_selected = 0` 的未选中开场白锁死单轨。
4. **上下文与工具可见性**：第 0 步尝试自动 L2/L3 压缩；投影纯内存 `ContextViewStore`；合并内置 + 插件 + 已启用 MCP 计算 `tools[]`；历史按 `(provider_type, canonical_origin, wire_id)` 过滤异源 `NativeState`；`PromptBuilder` 严格跳过 `chatHistory·*` 防止 OWASP LLM01 提示词宏注入。
5. **步边界 Steer 分段**：有插话时先将前半段回复落库 + `bg_receipts` 对账 → 轮换新 `reply_id` → 落库插话用户消息 → 确认出队并推进 `prefix_len`。
6. **流式解码与三重自愈**：落盘 `RunCheckpoint`；媒体按滞回水位逐出旧图；遇 `ServerState` 锚点失效自动 1-shot 无状态回退、遇拒图自动卸载图片重试、遇上下文溢出自动 L2/L3 行内压缩重试。
7. **工具批调度**：同批动态刷新 `offered` → 连续 ≥2 只读走 `Semaphore(6)` 并发 → 写/外部串行 → 挂起审批/Shadow-Git/外层超时/32k Spill/子代理扇出等待。
8. **防死循环与步间压缩**：8 步窗口检测 3 次同错或 `A-B-A-B` 振荡（先 `Nudge` 后 `Break`）；超 L2/L3 水位自动批遮罩或行内压缩。
9. **双阶段对账与后置提炼**：落库前后均对账 `ProcessManager` 防秒退残留 `BACKGROUNDED`；正常完成触发 `TurnAfter` 与异步 `MemoryAutoExtractor`；取消/报错时只要已有输出即保留半成品（`StreamingArgs → Interrupted`、`Running/AwaitingApproval → Cancelled`、`Backgrounded` 保留活跃）。
10. **终态续跑驱动**：持久化 `run_terminal`（内存留 256 终态）；推进 `ROUNDS` 自动化游标；若未 `hard_stopped`，按 `Steer → Turn → Receipt` 顺序拉起排队项，或驱动 `GoalStore` 自动续跑下一轮。

---

## 二、会话管理、配置与 Shadow-Git 快照（`sessions.rs` 15 端点 + `runtime.rs` 1 端点）

| 方法与路径 | Handler | 覆盖的内部逻辑与关键副作用 |
|---|---|---|
| `GET /api/v1/sessions` | `list_sessions` | 查询 `parentSessionId`（子代理）或 `assistantId`/全量 `MAIN` 会话（置顶+更新时间倒序）；批量合并 `agent_config(SESSION)` 并回填历史 `workspaceCwd`/`workspaceBindingId` 列与派生 `modelId` |
| `GET /api/v1/sessions/{id}` | `get_session` | 单条读取 + 配置合并与历史列兜底 |
| `POST /api/v1/sessions/new` | `new_chat` | 严格校验 `draftConfig` 27 键 Class A 白名单（拒 Class B 凭据）；Copy-on-Create 物化工作区默认快照；核实助手存在性（不偷塞 `"a1"`）；**原子写入软配置初始 `permissionMode`** 到 DB 与 `InteractionHub`；发 `Invalidate(sessions)` |
| `PUT /api/v1/sessions/{id}` | `put_session` | 27 键配置净化 → 单事务更新 `session` 与 `agent_config`（保留历史 `baseline_json`）→ 发 `Invalidate(sessions)` |
| `DELETE /api/v1/sessions/{id}`<br>`POST /api/v1/sessions/batch-delete` | `delete_session`<br>`batch_delete_sessions` | **7 层级联安全拆除**：① BFS 收集全部后代子代理树 → ② RAII `DeletingSessionsGuard` 防回执复活幽灵 Actor → ③ 取消运行期子代理树 → ④ 摘除 Actor 发 `Shutdown(discard_partial=true)` 等 3s + 强杀归属全部 Shell 进程 + 清 6 处内存态 → ⑤ 单事务删 `message`/`agent_config`/`session_permission`/锚定非系统 `automation_tasks`/`session` 并清自动化内存 → ⑥ **清理 6 类磁盘 Sidecar**（`session_logs`、`checkpoints` JSON、`tool_spills`、`subagents` JSON、Shadow-Git `index.db` 与 ref、以及 `prune_unreferenced_blobs` ≥60s 孤儿 Blob）→ ⑦ 发 `HookEvent::SessionDeleted` + `Invalidate(sessions)` |
| `PATCH /api/v1/sessions/{id}/pinned`<br>`POST /api/v1/sessions/batch-pin` | `set_session_pinned`<br>`batch_pin_sessions` | 单事务改 `session.pinned`（不改 `updated_at`）；发 `Invalidate(sessions)` |
| `PATCH /api/v1/sessions/{id}/title`<br>`PATCH /api/v1/sessions/{id}/assistant`<br>`POST /api/v1/sessions/{id}/touch` | `rename_session`<br>`set_session_assistant`<br>`touch_session` | 更新标题 / 助手绑定（空串解绑）/ `updated_at`；发 `Invalidate(sessions)` |
| `PUT /api/v1/sessions/{id}/config` | `put_session_config` | 27 键净化 → 三层物化合并（`Global ⊕ Workspace` 打底 + 旧会话快照 + 补丁覆盖）→ 同事务同步 `session.workspace_cwd`/`workspace_binding_id` 防列漂移 → 发 `Invalidate(sessions)` |
| `POST /api/v1/sessions/{id}/config/reset` | `reset_session_config` | 保留原 3 个工作区定位键，用当前工作区有效默认快照全量重置 `agent_config(SESSION)`；发 `Invalidate(sessions)` |
| `POST /api/v1/sessions/{id}/branch` | `branch_session` | 单事务深拷贝会话、`agent_config`、全量 `message`/`message_part`，并**重映射 `summary` 分片的 `folded_from_id`/`folded_to_id`** 指向新消息 ID；发 `Invalidate(sessions, new_id)` |
| `GET /api/v1/sessions/{id}/checkpoints` | `list_session_checkpoints` | 查 `<data_dir>/checkpoints/index.db`（WAL，limit `1..200`）；未启 Shadow-Git 返 `[]` |
| `POST /api/v1/sessions/{id}/checkpoints/{cpId}/restore` | `restore_session_checkpoint` | 运行中报 `409` → **强制预拍 `pre_restore` 安全快照**（确保恢复可撤销，排除 >5 MiB 大文件，不碰用户 `.git`）→ 差量安全删除快照后新增文件 → `read-tree --reset` + `checkout-index -a -f` 原子检出 → 发 `Invalidate(workenv)` + `Invalidate(workspace)` *(注：无 checkpoint diff 路由)* |

---

## 三、时间线、消息 CRUD 与单轨编辑（`sessions.rs` 11 端点 + `runtime.rs` 5 端点）

| 方法与路径 | Handler | 覆盖的内部逻辑与关键副作用 |
|---|---|---|
| `GET /api/v1/sessions/{id}/messages` | `get_timeline` | 按 `slot_order` 拍平选中行；若已有 `User` 消息则锁死单版本；水合 12 种 `message_part` 与 `mio-blob://v1/` 外置大块（>128 KiB） |
| `POST /api/v1/sessions/{id}/messages/window` | `get_window` | 围绕锚点按固定页宽 **30** 切片（`Around`/`Before`/`After`/`Refresh`）；**懒水合优化**仅加载窗口内消息的 `message_part` 与 Blob |
| `GET /api/v1/sessions/{id}/messages/exists` | `has_any_message` | 快速检查会话是否已有任意消息 |
| `POST /api/v1/sessions/{id}/messages/user` | `append_user` | 单事务先删 `is_selected=0` 锁单轨 → 分配 `slot_order += 10_000` → 外置 >128 KiB 分片至 `part_blobs/` → 发 `Invalidate(messages)` |
| `GET /api/v1/messages/{id}/versions`<br>`POST /api/v1/messages/{id}/select` | `versions_of`<br>`select_version` | 单轨红线：仅首条 `User` 消息前允许切开场白版本；运行中 `409`；发 `Invalidate(messages)` |
| `PUT /api/v1/messages/{id}`<br>`DELETE /api/v1/messages/{id}`<br>`POST /api/v1/messages/{id}/reset-after` | `edit_message`<br>`delete_message`<br>`reset_after` | 均带运行态守卫 `409`。`PUT` 按完整 `parts` 原地覆写并清 `stats_json`；`DELETE` 删选中项时自动升格同槽最高版本；`reset-after` 删后续 `slot_order`；均发 `Invalidate(messages)` |
| `POST /api/v1/messages/unfold-summary` | `unfold_summary` | 强校验目标必含 `type='summary'` 分片（防误删普通消息），删除摘要行即无损还原原时间线；发 `Invalidate(messages)` |
| `POST /api/v1/messages/attachment-referenced` | `is_attachment_referenced` | 查 `message_part(image|document|deliverable)` 引用存在性 |
| `POST /api/v1/sessions/{id}/edit`<br>`POST /api/v1/sessions/{id}/delete-message`<br>`POST /api/v1/sessions/{id}/select-version` | `edit_session_message`<br>`delete_session_message`<br>`select_session_version` | 校验消息归属当前 `session_id` + 运行态 `409`。**`edit` 特有安全语义：原地改首 `Text` 分片并强制剥离全部 `NativeState`** 防旧签名/服务端状态锚点引发上游 400 |
| `POST /api/v1/sessions/{id}/compress` | `compress_session` | 抢占 `SessionCompressGuard`（运行中/并发返回 `SKIPPED`）→ 手动触发 L2 零成本裁剪 + L3 分块 LLM 摘要（120s 超时）→ 精确按 `slot_order` 插入 `Summary` → 清熔断器 → 发 `Invalidate(messages)` |
| `POST /api/v1/models/choose` | `choose_model` | 更新会话 `agent_config`（有 `sessionId`）或全局配置（无 `sessionId`）的 `chatModelId` + 同步 `selection.model_id` → 按需发射 `assistants` / `sessions` / `config` + `selection` 失效 |

---

## 四、实时对话控制、观测流、队列、权限与审批（`runtime.rs` 26 端点）

| 方法与路径 | Handler | 覆盖的内部逻辑与关键副作用 |
|---|---|---|
| `POST /api/v1/sessions/send` | `send_chat` | 见第一节完整 10 阶段全链路；满队/空消息/缺会话返 `409` |
| `POST /api/v1/sessions/{id}/submit`<br>`POST /api/v1/sessions/{id}/submit-card` | `submit_external`<br>`submit_card` | 复用 `send_chat(..., source="external")`（跳过自动标题、开场白与记忆自动提炼，Flow 起点标 `subagent`） |
| `POST /api/v1/sessions/{id}/watch`<br>`POST /api/v1/sessions/{id}/unwatch`<br>`GET /api/v1/sessions/{id}/snapshot` | `watch_session`<br>`unwatch_session`<br>`session_snapshot` | 活跃 Actor 读在飞 `live_state`/5 域快照；无 Actor 零副作用仅懒加载持久化权限返回 `SessionSnapshotDto` |
| `GET /api/v1/sessions/{id}/stream` | `session_stream` | **先订阅再拍快照**防窗口丢帧 → 首帧推 `SessionSnapshot` → 过滤 `session_id` + `seq` 去重 → **通道 `Lagged` 自动 `subscribe_resync` + 重拍 `SessionSnapshot` 0ms 追平** + 15s 心跳（不设 `id` 防覆盖 `Last-Event-ID`） |
| `POST /api/v1/sessions/{id}/stop`<br>`POST /api/v1/sessions/{id}/cancel` | `stop_session`<br>`cancel_session` | 均级联取消子代理树 + 停长期目标 + 触发 3s 协作取消与半成品落库。**核心区别**：`stop` 置 `hard_stopped=true` 阻断后续自动拉队列/回执/目标续跑；`cancel` 仅停当前轮，收口后继续自动跑排队项 |
| `POST /api/v1/sessions/{id}/regenerate` | `regenerate` | 核验会话与消息归属（拒重生成纯开场白）→ 确认 `active_run.is_none()` 后删截断消息 + `prune_unreferenced_blobs` → 发 `Invalidate(messages)` → 拉起新回合 |
| `POST /api/v1/sessions/{id}/enqueue` | `enqueue_steer` | 仅运行中会话接受 `PendingKind::Steer` 入队（64 上限），广播 `PendingQueueState` 并唤醒 `wait_for_receipt_or_steer` |
| `GET /api/v1/sessions/{id}/pending`<br>`POST .../pending/{pid}/promote`<br>`DELETE .../pending/{pid}`<br>`POST .../pending/{pid}/take`<br>`POST .../pending/stop-and-send` | `list_pending`<br>`promote_pending`<br>`remove_pending`<br>`take_pending`<br>`stop_and_send_pending` | 队列管理（提权 `Turn→Steer` / 删除 / 撤回编辑），同步释放排队中自动化任务的并发槽防泄漏。`stop-and-send` 走 **CAS 核验 `expectedRunId`** → 取出排队项 → `stop_session` 等退出（≤1s）→ 立即以该项 `send_chat` |
| `GET /api/v1/sessions/{id}/permission`<br>`POST .../permission`<br>`POST .../permission/confirm`<br>`POST .../permission/cancel` | `get/request/confirm/cancel_session_permission` | **两步安全提权**：升至 `FULL` 不立即生效，生成 `challengeId` 待 `/confirm` 精确核对后落库 `session_permission`；**降级权限时强制清空 `remembered_patterns`** 防低权限绕过；每次变更广播 `ServerEvent::PermissionState` |
| `GET /api/v1/sessions/{id}/todos` | `list_todos` | 首次读取从 `<data_dir>/todos/<sid>.json` 懒加载并缓存于 `InteractionHub` |
| `POST /api/v1/approvals/{requestId}` | `resolve_approval` | 移除挂起审批卡片 → **防伪造校验**（仅当 `rememberPattern` 精确等于卡片自身声明值才写入白名单）→ 广播 `InteractionsSnapshot` → 通过 `oneshot` 唤醒等待中的工具协程 |
| `POST /api/v1/questions/{questionId}` | `answer_question` | 移除待答问题 → 广播 `InteractionsSnapshot` → 经 `oneshot` 唤醒 `ask_user_question` |
| `GET /api/v1/runs`<br>`GET /api/v1/runs/{runId}`<br>`POST /api/v1/runs/{runId}/cancel` | `list_runs`<br>`get_run`<br>`cancel_run` | `list` 返内存全量（运行中 + 最近 256 终态）；`get` 未命中内存自动回查 SQLite `run_terminal` 表；`cancel` 反查所属 `session_id` 委托 `cancel_session` |

---

## 五、后台作业、权限环境与附件存储（`sync.rs` 8 端点）

| 方法与路径 | Handler | 覆盖的内部逻辑与关键副作用 |
|---|---|---|
| `GET /api/v1/background-jobs` | `list_background_jobs` | 三源聚合（Shell `ProcessManager` + Video `CreationProfileStore` + ComfyUI `CreationProfileStore::list_comfy_jobs`）按 `startedAt DESC` 排序 *(注：不含 AI 写进 `CreationService` 的 ComfyUI 任务，且不存在 `/dismiss` 路由)* |
| `GET /api/v1/background-jobs/{id}/output` | `read_background_job_output` | 按 Shell 完整输出 → Video `[phase] detail` → ComfyUI `[state] detail` 顺序回查 |
| `POST /api/v1/background-jobs/{id}/cancel` | `cancel_background_job` | Shell 触发整树强杀（退出后经 `on_change` 广 `background_jobs` + 经 `bg_receipts` 原地刷卡片为 `CANCELLED` 且绝不唤醒会话）；Video 仅停本地轮询置 `PAUSED`；成功发 `Invalidate(background_jobs)` |
| `GET /api/v1/sessions/{id}/permission-env` | `get_permission_env` | 按 ADR-0003 同源优先级（`workspaceCwd > workspaceId > workenv.host_path > default_dir`）探测工作区是否可用（`SHARED` vs `SHARED_UNAVAILABLE`） |
| `POST /api/v1/attachments/retain`<br>`POST /api/v1/attachments/sweep` | `retain_attachments`<br>`sweep_attachments` | `retain` 登记草稿附件（原串/路径/`file://`）进内存白名单；`sweep` 清理超保护窗（默认 5 分钟）且未在白名单与 DB `message_part` 引用的孤儿文档 |
| `POST /api/v1/attachments/documents/upload`<br>`GET /api/v1/attachments/documents` | `upload_attachment_document`<br>`list_attachment_documents` | 清洗文件名防穿越，以 `.tmp → rename` 原子落盘 `<data_dir>/attachments/documents/<uuid8>_<name>`（位于 `MediaResolver.allowed_roots()` 受信任目录）；列表枚举上限 10,000 项跳过符号链接与 `.tmp-*` |
