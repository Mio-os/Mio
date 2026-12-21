> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：工具全生命周期管线、10 态状态机、渐进式暴露、批次并发与串行栅栏、脏入参校验、审批/钩子/超时/Spill 与后台作业回执总线

# 工具执行总管线与语义契约

本篇完整记录一次工具调用从**模型吐出第一个入参字节**到**终态落库、结果回灌、后台回执唤醒**的全链路真实逻辑。对应核心源码：

- 描述符与策略：[descriptors.rs](../../core-rs/crates/mio-tools/src/descriptors.rs) · [policy.rs](../../core-rs/crates/mio-tools/src/policy.rs) · [reveal.rs](../../core-rs/crates/mio-tools/src/reveal.rs) · [registry.rs](../../core-rs/crates/mio-tools/src/registry.rs)
- 流式拼装与补丁：[format/mod.rs](../../core-rs/crates/mio-llm/src/format/mod.rs) · [stream_applier_tools.rs](../../core-rs/crates/mio-agent/src/stream_applier_tools.rs) · [chat.rs](../../core-rs/crates/mio-model/src/chat.rs)
- 批调度、准入与外部桥：[tool_exec.rs](../../core-rs/crates/mio-kernel/src/runner/tool_exec.rs) · [ext_tools.rs](../../core-rs/crates/mio-kernel/src/runner/ext_tools.rs) · [tool_spills.rs](../../core-rs/crates/mio-kernel/src/tool_spills.rs)
- 后台作业回执总线：[bg_receipts.rs](../../core-rs/crates/mio-kernel/src/bg_receipts.rs) · [loop_runner.rs](../../core-rs/crates/mio-agent/src/loop_runner.rs)

---

## 一、工具暴露与渐进式揭示（怎么决定模型能看到哪些工具？）

每一步发往 LLM 之前，`DbChatPorts::resolve_active_tools_and_plan()`（[ext_tools.rs](../../core-rs/crates/mio-kernel/src/runner/ext_tools.rs#L24-L102)）按**单一真相源**计算当前步暴露给模型的 `tools[]`：

1. **三类候选汇合**：
   - 本地内置工具（`self.tools.catalog_metas()`）：在 `AgentKernel` 启动时按宿主机能力条件注册——桌面/Android 注册 97 件，无头节点跳过 `browser`(12) 与 `device`(21) 仅注册 64 件。
   - 已启用插件工具（`plugin_tool_catalog`）：层级统一为 `Deferred`。
   - 已启用 MCP 服务器缓存工具（数据库已启用 Server ∪ 已启用插件内嵌 `mcp.json`）：层级统一为 `Deferred`。
2. **三层暴露决策（`resolve_tool_visibility`）**：
   - `Entry`（3 件：`skill`、`skill_list`、`search_tools`）：只要被会话授权，**永不延迟**，始终位于 `tools[]` 前部。
   - `Core`（9 件：`workenv_{list_files,read_file,write_file,edit_file,glob,grep,shell}`、`todo_{write,read}`）：只要被会话授权，首轮直接暴露。
   - `Deferred`（85 件内置 + 全部 MCP/插件工具）：当会话已授权工具总数超过阈值（默认 **15**）且存在入口工具时，自动延迟折叠到系统提示词的 `<available_skills>` / 工具目录摘要中，不塞入首轮 `tools[]` 以节省 Token 并保护 KV-Cache。
3. **按需揭示与 `ToolRevealRegistry`**（[reveal.rs](../../core-rs/crates/mio-tools/src/reveal.rs)）：
   - 模型调用 `search_tools`、`skill`（`allowed-tools`）、或触发 L1 Spill 自动揭示 `read_tool_output` 时，将工具名写入会话级 `ToolRevealRegistry` 并递增 `revision`。
   - 容量上限：**最多 512 个会话 × 每会话最多 256 个已揭示工具**（LRU 淘汰）。
   - 已揭示工具按**首次揭示顺序尾追**到 `tools[]` 末尾，不破坏前序工具定义前缀，从而保持 LLM Prompt KV-Cache 命中率。
   - 任何工具描述若有用户在设置中自定义的 `tool_descriptions` 覆盖文本，会直接替换发给模型的 `description`。

---

## 二、10 态工具生命周期状态机（`ToolCallStatus`）

`ToolCallStatus` 受 `contractGate` 三端强锁（[contracts.json](../specs/contracts.json)），同时兼容旧版 `running: bool` 字段：

```mermaid
stateDiagram-v2
    [*] --> STREAMING_ARGS : "StreamDriver 收到首个工具调用增量"
    STREAMING_ARGS --> INTERRUPTED : "断流 / 取消 / JSON 损坏"
    STREAMING_ARGS --> RUNNING : "Stream Done 且参数解析成功"
    RUNNING --> AWAITING_APPROVAL : "GUARDED 模式等待人工裁决"
    AWAITING_APPROVAL --> DENIED : "用户拒绝 / 无人值守快拒"
    AWAITING_APPROVAL --> CANCELLED : "等待期间用户点击停止"
    AWAITING_APPROVAL --> RUNNING : "用户批准放行"
    RUNNING --> DENIED : "未在 offered 中 / ToolBefore Hook 拦截"
    RUNNING --> BACKGROUNDED : "返回 background_job_id (释放前台)"
    RUNNING --> SUCCEEDED : "同步完成且 !is_error"
    RUNNING --> FAILED : "参数错 / 工具返回 is_error"
    RUNNING --> TIMED_OUT : "触发外层兜底超时"
    RUNNING --> CANCELLED : "用户取消 (3s 协作收尾)"
    BACKGROUNDED --> SUCCEEDED : "bg_receipts 终态回填"
    BACKGROUNDED --> FAILED : "bg_receipts 终态回填"
    BACKGROUNDED --> CANCELLED : "job_cancel / 进程中止回填"
```

| 状态 | 线上枚举值 | `running` 布尔值 | 含义与前端展示语义 |
|---|---|---:|---|
| 1 | `STREAMING_ARGS` | `true` | 模型正在流式生成入参，前端可实时展开查看已到达的入参流与字节计数 |
| 2 | `AWAITING_APPROVAL` | `true` | 工具已挂起在 `InteractionHub` 等待审批（不计入执行卡死） |
| 3 | `RUNNING` | `true` | 正在占用前台执行（含并行只读批中的各工具） |
| 4 | `BACKGROUNDED` | `true` | **已释放前台占用**，交由后台进程/媒体轮询器托管，卡片携带 `jobId` |
| 5 | `SUCCEEDED` | `false` | 正常完成（含 `agent_run` 异步派发成功） |
| 6 | `FAILED` | `false` | 校验失败、业务报错或后台作业失败 |
| 7 | `TIMED_OUT` | `false` | 超过外层兜底超时（120s / 330s）被强行中止 |
| 8 | `CANCELLED` | `false` | 用户主动停止回合或取消后台作业 |
| 9 | `DENIED` | `false` | 越权直调未开放工具、Hook `Block` 拦截、审批拒绝或无人值守自动拒批 |
| 10 | `INTERRUPTED` | `false` | 参数流阶段因断网/取消/JSON 截断异常中断，卡片保留当时已吐出的半截入参 |

---

## 三、全链路 11 步执行管线（源码逐阶段拆解）

### 阶段 1～2：流式入参可观测（跨 5 协议统一实现）
1. **增量字节差量推送**：`StreamDriver`（[format/mod.rs](../../core-rs/crates/mio-llm/src/format/mod.rs)）统一维护 `tool_calls_acc`，跨 OpenAI Chat / OpenAI Responses / Claude / Gemini / Gemini Interactions 五种协议，按新增字节偏移向 `RoundStreamApplier` 发射：
   - 首个片段：`ToolCallStart` → `PartPatch::AppendPart(ChatMessagePart::Tool { status: STREAMING_ARGS, running: true, ... })`；
   - 后续片段：`ToolCallArgsDelta` → `PartPatch::AppendToolArguments { part_index, delta }`（前端直接字符串拼接展示，**零逐帧 `JSON.parse`**）。
2. **流结束收口**：
   - 正常 `Done`：`completed_tool_calls()` 一次性解析 JSON → `apply_tool_calls_final()` 将卡片转为 `RUNNING`（`ReplacePart`）；
   - 流中断/报错/取消：`finalize_interrupted_streaming_tools()` 将未闭合的 `STREAMING_ARGS` 卡片收口为 `INTERRUPTED`（`running=false`），保留残缺 `arguments` 供排障。
   - **已知边角**：[runner/stream.rs](../../core-rs/crates/mio-kernel/src/runner/stream.rs#L46-L49) 中 `saw_visible_delta` 目前未把 `ToolCallStart`/`ThinkingDelta` 算作可见增量，网络重连分支存在极小概率误判重试窗口；取消分支依赖回合结束的 `persist_partial_if_any()` 统一收口 `STREAMING_ARGS -> INTERRUPTED`。

### 阶段 3：同批并发切片、动态重算与资源锁（[tool_exec.rs:152-212](../../core-rs/crates/mio-kernel/src/runner/tool_exec.rs#L152-L212)）
模型单步返回 `calls: &[ToolCall]` 后，内核按顺序扫描：
1. **批内动态刷新 `offered`**：每处理完一段前，检查 `tool_reveal.revision(session_id)` 是否递增。若前序 `search_tools` 或 `skill` 刚刚揭示了新工具，**立即重算 `offered`**，允许模型在同一批内“先揭示再调用”，且仍受 `resolve_tool_visibility` 授权白名单约束，无法越权绕过禁用组。
2. **并发只读判定**（`is_parallel_safe_read_tool`）：仅当同时满足全部 4 个条件才可并发：
   - 工具已注册在本地 `ToolRegistry`（外部 MCP/插件工具**永不并发**）；
   - `tool.access() == ToolAccess::Read`；
   - `tool.effective_execution_mode() == ToolExecutionMode::Parallel`（8 件显式 `Exclusive` 的只读工具会被拦截：`skill`、`search_tools`、`read_tool_output`、`context_manage`、`ask_user_question`、`browser_screenshot`、`browser_wait`、`device_wait_for`）；
   - `tool_occupancy(name) == ForegroundParallel` 且 `tool_resource_lock(name) == ToolResourceLock::None`。
3. **执行调度**：
   - 连续命中 **≥2 个**并发安全只读工具 → 用 `join_all` + `Semaphore(6)` 并发执行，但写回 `applier` 与 `PromptMessage::tool_result` 时**严格保持原调用顺序**；
   - 其他任意工具（单件只读、写/改/Shell、浏览器/设备、外部 MCP/插件）→ **作为全局串行屏障**逐一顺序执行。
   - **重要澄清**：`ToolResourceLock`（`WorkspaceWrite` / `Browser` / `Device` / `SessionState`）在当前 `tool_exec.rs` 中并不是“不同槽位之间可以并发”的细粒度锁，而是**只要非 `None` 即降级为全局串行屏障**，因此同槽和跨槽非只读工具当前均严格串行，零并发冲突。

### 阶段 4～8：单工具准入、钩子、入参校验、审批与快照（[tool_exec.rs:328-484](../../core-rs/crates/mio-kernel/src/runner/tool_exec.rs#L328-L484)）
单件工具按严格不可跳过的顺序穿越 5 道闸门：
1. **Offer 准入闸门**：`!offered.contains(name)` → 立刻返回 `Denied`（杜绝模型凭幻觉猜名直调未开放工具）。
2. **`HookEvent::ToolBefore` 拦截总线**：依次经过 `PluginHookDispatcher` 与 `WorkspaceHookRunner`（`.mio/hooks.json`）。返回 `HookVerdict::Block(reason)` → `Denied`；返回 `HookVerdict::Modify(Object)` → 替换 `effective_args`。
3. **脏入参校验（`validate_known_args`）**：对本地工具校验 `effective_args` 中所有键必须位于 `parameters_schema().properties` ∪ `extra_allowed_arg_keys()`，拒绝任何幻觉参数名 → `Failed`（**注意**：外部 MCP/插件分支目前未走此校验）。
4. **权限审批闸门（`InteractionHub`）**：
   - 先走 `check_headless_approval_block`：若本次回合来源是 `SCHEDULE`（定时任务）且当前 SSE 订阅者数为 `0`，而工具又需要人工审批，则直接快拒返回 `Denied`，防止无人值守永久死等；
   - 若 `would_wait_for_approval` 为真：将工具卡片实时切为 **`AwaitingApproval`** 并挂起在 `oneshot` 通道（同时监听 `CancellationToken` 与 `PendingDropGuard` 清理）；
   - 用户拒绝 → `Denied`；用户允许（或 `FULL` 权限/已命中记住规则）→ 卡片切回 **`Running`**。
   - **已知外部工具落差（[ext_tools.rs:162-186,303-325](../../core-rs/crates/mio-kernel/src/runner/ext_tools.rs#L162-L186)）**：外部插件与 MCP 工具虽然走 `check_and_approve`，但当前未在审批前发送 `AwaitingApproval` 补丁、未在放行后发 `Running` 补丁，且拒绝时未设置 `explicit_status = Denied`，导致被拒绝的 MCP/插件调用在卡片上会落成 `Failed`。
5. **Shadow-Git 自动快照**：仅当 `effective_config.autoCheckpoints == true` 且 `is_workspace_mutating_tool(name)`（仅 6 件：`workenv_{write_file,edit_file,delete_file,move_file,apply_patch,shell}`）时，每回合原子标志 `turn_checkpoint_taken` 触发一次前置快照（默认关闭，零开销）。

### 阶段 9～11：外层超时、L1 Spill、Post-Hook 与结果回灌（[tool_exec.rs:485-619](../../core-rs/crates/mio-kernel/src/runner/tool_exec.rs#L485-L619)）
1. **外层兜底超时与 3s 协作取消**：
   - `run_with_outer_timeout` 读取 `tool_timeout_class(name)`：
     - `Default`：**120s**（90 件工具）；
     - `LongWait`：**330s**（6 件：`workenv_shell`、`workenv_process`、`generate_image`、`generate_image_advanced`、`generate_video`、`browser_wait`）；
     - `Exempt`：**无外层硬超时**（仅 `agent_run` 1 件，由子代理自身生命周期托管）。
   - 若期间收到 `CancellationToken`，给正在执行的工具 **`COOPERATIVE_CANCEL_GRACE = 3s`** 的协作收尾窗口（用于杀子进程树、发 MCP `tasks/cancel` 等），随后统一返回 `AgentLoopError::Cancelled`。
   - 超时错误文本固定包含 `"执行超过外层兜底超时"`，据此归类为 `ToolCallStatus::TimedOut`。
2. **L1 超长工具输出外置膜（[tool_spills.rs](../../core-rs/crates/mio-kernel/src/tool_spills.rs)）**：
   - 除 `read_tool_output` 自身外，任意工具（含外部工具）返回文本只要超过 **`32,000` 字符**，自动将全文落盘到 `<data_dir>/tool_spills/<session_id>/<spill_id>.txt`（每会话最多 32 份、全局 32 MiB LRU），主对话只保留 **8,000 头 + 16,000 尾 + `spill_id` 导引**，并自动将 `read_tool_output` 加入该会话 `ToolRevealRegistry`。
3. **Post-Hook、卡片收口、失效广播与图像回灌**：
   - 记录 JSONL 事件 `tool/result` 并发射 `HookEvent::ToolAfter`；
   - 按优先级推导 `final_status`：`explicit_status` → `background_job_id.is_some()` (`Backgrounded`) → `is_error` (`TimedOut` / `Failed`) → `Succeeded`；
   - 批量回写 `RoundStreamApplier`：更新工具卡片、追加 `Deliverable` 卡片、追加 `McpApp` 卡片，推送 `PartPatch`；
   - 调用 `emit_tool_mutation_invalidate`：仅在 `!is_error` 时按 `tool_invalidate_scopes(name)` 广播 SSE `Invalidate`（共 11 件工具声明静态作用域；`todo`/`goal`/`config`/`schedule` 在工具内部自发事件）；
   - 将所有 `PromptMessage::tool_result` 拼入本步消息，若有 `model_images` 且当前模型支持 `Modality::Image`，在整批 `tool_result` 之后统一追加用户图片消息。

---

## 四、后台作业回执闭环（`bg_receipts` + `SessionInbox`）

工具返回 `ToolResult::with_background_job(job_id)` 后，前台卡片落为 `BACKGROUNDED` 并释放前台；后续终态回传分三条链路，全部汇入 `AgentKernel::handle_background_job_completion()`（[bg_receipts.rs:205-270](../../core-rs/crates/mio-kernel/src/bg_receipts.rs#L205-L270)）：

| 后台作业来源 | 触发信号 | 回填与唤醒行为 | 已知边界 |
|---|---|---|---|
| **后台 Shell (`workenv_shell`)** | `AgentKernel` 构造期直接挂载 `ProcessManager::set_on_terminal` 回调 | 原地将原工具卡片从 `BACKGROUNDED` 改为 `SUCCEEDED`/`FAILED`/`CANCELLED` + 广播 `MESSAGES` 失效；若 `!daemon`（非静默）且非取消，向 `SessionActor` 投递 `SessionCommand::DeliverReceipt(bgjob:<id>)` | 回合落库前后额外执行 `reconcile_background_tool_parts` 与 `reconcile_persisted_background_tools` 消除秒退竞态 |
| **视频生成 (`generate_video`)** | 异步轮询器向总线广播 `Invalidate(VIDEO_GEN, id)`，`spawn_background_receipt_dispatcher` 订阅捕获 | 同上原地回填卡片 + 投递 `Receipt`（提示模型可用 `get_video_task` 查看完整产出） | 落库前后兜底对账目前仅查 `ProcessManager`，不查秒败的视频任务 |
| **ComfyUI 高级生图 (`generate_image_advanced`)** | `poll_comfy_task_until_terminal` 终态后广播 `Invalidate(IMAGE_GEN, id)` | 同上原地回填卡片 + 投递 `Receipt` | 若 180 次轮询（~8.9 分钟）仍未结束，轮询协程静默退出不发终态事件，且 `CreationService` 与 `job_*` 存在双存储脑裂（详见 [web-knowledge-media.md](web-knowledge-media.md)） |
| **子代理 (`agent_run`)** | 不走 `bg_receipts`；子会话跑完后由 `SubagentManager` 直接向父 `SessionActor` 投递 `DeliverReceipt(subagent:<id>)` | 若 `require_result=true`，父回合在 `AgentLoop::run`（[loop_runner.rs:220-240](../../core-rs/crates/mio-agent/src/loop_runner.rs#L220-L240)）步尾停在异步扇出栅栏等待回执，等待期间仍可被用户 Steer 或 Cancel 打断 | `agent_run` 本身永不进 `BACKGROUNDED`，派发即 `SUCCEEDED` |

**不打断原则**：
- 标为 `daemon = true` 的常驻服务或被用户取消（`Cancelled`）的作业，**只做原地卡片回填，绝不向空闲会话投递 `Receipt` 唤醒 AI**；
- 正在删除或已被删除的会话、以及 `seen` 去重表（上限 2,048 条）已处理过的终态作业，直接丢弃，防重复唤醒与幽灵会话复活。
