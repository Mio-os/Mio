> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：工具暴露与按需揭示、10 态生命周期状态机、11 步执行管线与后台作业回执总线

# 工具执行管线与状态契约

本文档记录一次工具调用从模型流式输出首个参数分片，到终态落库、结果回传及后台回执唤醒的完整执行流程。相关源码如下：

- **描述符与暴露策略**：[descriptors.rs](../../core-rs/crates/mio-tools/src/descriptors.rs) · [policy.rs](../../core-rs/crates/mio-tools/src/policy.rs) · [reveal.rs](../../core-rs/crates/mio-tools/src/reveal.rs) · [registry.rs](../../core-rs/crates/mio-tools/src/registry.rs)
- **流式拼装与消息补丁**：[format/mod.rs](../../core-rs/crates/mio-llm/src/format/mod.rs) · [stream_applier_tools.rs](../../core-rs/crates/mio-agent/src/stream_applier_tools.rs) · [chat.rs](../../core-rs/crates/mio-model/src/chat.rs)
- **批调度、准入与外部桥**：[tool_exec.rs](../../core-rs/crates/mio-kernel/src/runner/tool_exec.rs) · [ext_tools.rs](../../core-rs/crates/mio-kernel/src/runner/ext_tools.rs) · [tool_spills.rs](../../core-rs/crates/mio-kernel/src/tool_spills.rs)
- **后台回执与主循环**：[bg_receipts.rs](../../core-rs/crates/mio-kernel/src/bg_receipts.rs) · [loop_runner.rs](../../core-rs/crates/mio-agent/src/loop_runner.rs)

---

## 一、工具暴露与按需揭示

每步请求发往 LLM 前，`DbChatPorts::resolve_active_tools_and_plan()`（[ext_tools.rs](../../core-rs/crates/mio-kernel/src/runner/ext_tools.rs#L24-L102)）统一计算当前步暴露给模型的 `tools[]`。

### 1.1 候选工具汇合

- **本地内置工具（`self.tools.catalog_metas()`）**：在 `AgentKernel` 启动时按宿主机能力注册。桌面端与 Android 注册 96 件静态工具加 `web_search_api` 动态工具；无头节点跳过 `browser`（12）与 `device`（21），注册 63 件静态工具加动态搜索工具。
- **插件工具（`plugin_tool_catalog`）**：已启用插件声明的工具，暴露层级统一为 `Deferred`。
- **MCP 工具**：数据库已启用 MCP Server 与已启用插件内嵌 `mcp.json` 的缓存工具，暴露层级统一为 `Deferred`。

### 1.2 三层暴露决策（`resolve_tool_visibility`）

- **`Entry`（3 件）**：`skill`、`skill_list`、`search_tools`。只要会话已授权即直接暴露，并固定排在 `tools[]` 前部。
- **`Core`（9 件）**：`workenv_{list_files,read_file,write_file,edit_file,glob,grep,shell}`、`todo_{write,read}`。只要会话已授权，首轮直接暴露。
- **`Deferred`（84 件静态内置 + 动态联网搜索 + 全部 MCP/插件工具）**：当会话已授权工具总数超过阈值（默认 `15`）且存在可用 `Entry` 工具时，首轮不放入 `tools[]`，而是折叠为系统提示词中的 `<available_skills>` 与工具目录摘要，以降低 Token 消耗并保持 KV-Cache 稳定。

### 1.3 按需揭示（`ToolRevealRegistry`）

[reveal.rs](../../core-rs/crates/mio-tools/src/reveal.rs) 维护会话级已揭示工具表：

- **触发时机**：模型调用 `search_tools`、调用带 `allowed-tools` 的 `skill`，或因输出超长触发 L1 Spill 自动揭示 `read_tool_output` 时，目标工具名写入当前会话的 `ToolRevealRegistry` 并递增 `revision`。
- **缓存上限**：最多保留 `512` 个会话，单会话最多记录 `256` 个已揭示工具（超出按 LRU 淘汰）。
- **前缀稳定追加**：已揭示工具按首次揭示顺序追加到 `tools[]` 末尾，不改动已有工具前缀顺序，避免破坏 LLM Prompt KV-Cache。
- **描述覆写**：若用户在设置中配置了自定义 `tool_descriptions`，发送给模型时直接替换对应工具的默认 `description`。

---

## 二、10 态生命周期状态机（`ToolCallStatus`）

`ToolCallStatus` 枚举由 `contractGate` 对照 [contracts.json](../specs/contracts.json) 自动校验，同时保留布尔字段 `running` 兼容旧端判断：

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

| 序号 | 线上枚举值 | `running` | 状态语义 |
|---:|---|---:|---|
| 1 | `STREAMING_ARGS` | `true` | 模型正在流式生成入参，客户端可展开查看实时参数文本与字节数 |
| 2 | `AWAITING_APPROVAL` | `true` | 工具挂起在 `InteractionHub` 等待用户审批 |
| 3 | `RUNNING` | `true` | 正在前台执行（含并发只读批次中的各工具） |
| 4 | `BACKGROUNDED` | `true` | 已释放前台执行槽位，交由后台进程或媒体轮询器托管，卡片携带 `jobId` |
| 5 | `SUCCEEDED` | `false` | 执行成功（含 `agent_run` 派发成功） |
| 6 | `FAILED` | `false` | 参数校验失败、工具返回错误或后台作业失败 |
| 7 | `TIMED_OUT` | `false` | 超过外层兜底超时（120s / 330s）被中止 |
| 8 | `CANCELLED` | `false` | 用户停止当前回合或取消后台作业 |
| 9 | `DENIED` | `false` | 调用未开放工具、被 Hook `Block` 拦截、审批被拒或无人值守自动拒批 |
| 10 | `INTERRUPTED` | `false` | 参数流在完成前因断流、取消或 JSON 截断而中断，卡片保留已收到的残缺参数 |

---

## 三、11 步执行管线

### 3.1 阶段 1～2：流式入参推送与流收口

`StreamDriver`（[format/mod.rs](../../core-rs/crates/mio-llm/src/format/mod.rs)）跨 OpenAI Chat、OpenAI Responses、Claude、Gemini 与 Gemini Interactions 五种协议统一维护 `tool_calls_acc`，按字节偏移增量向 `RoundStreamApplier` 推送补丁：

- **首包到达**：发出 `ToolCallStart`，转换为 `PartPatch::AppendPart(ChatMessagePart::Tool { status: STREAMING_ARGS, running: true, ... })`。
- **后续分片**：发出 `ToolCallArgsDelta`，转换为 `PartPatch::AppendToolArguments { part_index, delta }`；客户端直接拼接字符串展示，不在每帧执行 `JSON.parse`。
- **正常结束（`Done`）**：`completed_tool_calls()` 一次性解析完整 JSON，`apply_tool_calls_final()` 通过 `ReplacePart` 将卡片状态切为 `RUNNING`。
- **异常中断或取消**：`finalize_interrupted_streaming_tools()` 将未闭合的 `STREAMING_ARGS` 卡片收口为 `INTERRUPTED`（`running=false`），保留已收到的 `arguments` 便于排查。
- **已知边界**：[runner/stream.rs](../../core-rs/crates/mio-kernel/src/runner/stream.rs#L46-L49) 中的 `saw_visible_delta` 目前未将 `ToolCallStart` 与 `ThinkingDelta` 计入可见增量，断网重连分支存在小概率重复重试窗口；取消回合时由回合收尾的 `persist_partial_if_any()` 统一将残留 `STREAMING_ARGS` 转为 `INTERRUPTED`。

### 3.2 阶段 3：同批并发切片、动态重算与资源锁

模型单步返回 `calls: &[ToolCall]` 后，内核按顺序切分执行（[tool_exec.rs](../../core-rs/crates/mio-kernel/src/runner/tool_exec.rs#L152-L212)）：

- **批内刷新 `offered`**：每段执行前检查 `tool_reveal.revision(session_id)` 是否递增。若同批前序的 `search_tools` 或 `skill` 揭示了新工具，内核立即重算 `offered`，支持模型在同一批次内先揭示再调用；重算结果仍受 `resolve_tool_visibility` 会话授权白名单约束。
- **并发只读判定（`is_parallel_safe_read_tool`）**：工具必须同时满足以下 4 项条件才允许并发：
  1. 注册在本地 `ToolRegistry`（外部 MCP 与插件工具不参与并发）；
  2. `tool.access() == ToolAccess::Read`；
  3. `tool.effective_execution_mode() == ToolExecutionMode::Parallel`（排除 8 件显式 `Exclusive` 的只读工具：`skill`、`search_tools`、`read_tool_output`、`context_manage`、`ask_user_question`、`browser_screenshot`、`browser_wait`、`device_wait_for`）；
  4. `tool_occupancy(name) == ForegroundParallel` 且 `tool_resource_lock(name) == ToolResourceLock::None`。
- **并发与串行调度**：
  - 连续命中 ≥ 2 个并发安全只读工具时，使用 `join_all` 配合 `Semaphore(6)` 并发执行，写回 `applier` 与 `PromptMessage::tool_result` 时保持原调用顺序。
  - 其余工具（单件只读、写/改/Shell、浏览器/设备、外部 MCP/插件）均作为全局串行屏障逐一顺序执行。
  - 当前 `tool_exec.rs` 中的 `ToolResourceLock`（`WorkspaceWrite` / `Browser` / `Device` / `SessionState`）不做跨槽并发调度，只要锁类型不为 `None` 即按全局串行屏障处理。

### 3.3 阶段 4～8：准入、钩子、入参校验、审批与快照

单件工具在真正执行前依次经过 5 步检查（[tool_exec.rs](../../core-rs/crates/mio-kernel/src/runner/tool_exec.rs#L328-L484)）：

1. **Offer 准入检查**：若 `!offered.contains(name)`，直接返回 `Denied`，拒绝未开放或模型臆造的工具名。
2. **`HookEvent::ToolBefore` 钩子**：依次调用 `PluginHookDispatcher` 与 `WorkspaceHookRunner`（`.mio/hooks.json`）。返回 `HookVerdict::Block(reason)` 时落为 `Denied`；返回 `HookVerdict::Modify(Object)` 时替换 `effective_args`。
3. **未知入参校验（`validate_known_args`）**：校验本地工具 `effective_args` 的所有顶层键均属于 `parameters_schema().properties` ∪ `extra_allowed_arg_keys()`，存在未声明键时返回 `Failed`（外部 MCP 与插件分支当前未执行该校验）。
4. **权限审批（`InteractionHub`）**：
   - 先执行 `check_headless_approval_block`：若回合来源为 `SCHEDULE`（定时唤醒）、当前 SSE 订阅者数为 `0` 且工具需要人工审批，立即返回 `Denied`，避免无人值守任务无限等待。
   - 需要等待审批时（`would_wait_for_approval`），先将卡片状态推为 `AwaitingApproval`，在 `oneshot` 通道上等待裁决（同时挂载 `CancellationToken` 与 `PendingDropGuard`）。
   - 用户拒绝时返回 `Denied`；用户批准、处于 `FULL` 模式或命中已记住规则时，将卡片切回 `Running`。外部插件与 MCP 工具（[ext_tools.rs](../../core-rs/crates/mio-kernel/src/runner/ext_tools.rs)）遵循相同的 `AwaitingApproval -> Running / Denied` 状态流转。
5. **Shadow-Git 自动快照**：当 `effective_config.autoCheckpoints == true` 且 `is_workspace_mutating_tool(name)` 为真（覆盖 6 件工具：`workenv_{write_file,edit_file,delete_file,move_file,apply_patch,shell}`）时，由每回合原子标志 `turn_checkpoint_taken` 控制在首次修改前拍摄一次快照（默认关闭）。

### 3.4 阶段 9～11：外层超时、L1 Spill、Post-Hook 与结果回传

执行与收尾逻辑位于 [tool_exec.rs](../../core-rs/crates/mio-kernel/src/runner/tool_exec.rs#L485-L619)：

1. **外层兜底超时与协作取消（`run_with_outer_timeout`）**：
   - `Default`：`120s`（90 件内置工具及外部工具）。
   - `LongWait`：`330s`（6 件：`workenv_shell`、`workenv_process`、`generate_image`、`generate_image_advanced`、`generate_video`、`browser_wait`）。
   - `Exempt`：无外层超时（仅 `agent_run` 1 件，由子代理自身生命周期管理）。
   - 收到 `CancellationToken` 时，给予正在运行的工具 `COOPERATIVE_CANCEL_GRACE = 3s` 协作收尾窗口（用于终止子进程树、发送 MCP `tasks/cancel` 等），随后返回 `AgentLoopError::Cancelled`。
   - 外层超时错误消息固定包含 `"执行超过外层兜底超时"`，据此映射为 `ToolCallStatus::TimedOut`。
2. **L1 超长输出外置（[tool_spills.rs](../../core-rs/crates/mio-kernel/src/tool_spills.rs)）**：
   - 除 `read_tool_output` 自身外，任意工具（含外部工具）返回文本超过 `32,000` 字符时，全文自动写入 `<data_dir>/tool_spills/<session_id>/<spill_id>.txt`（单会话最多 32 份，全局 32 MiB LRU）。
   - 主对话仅保留前 `8,000` 字符、后 `16,000` 字符与 `spill_id` 读取提示，并自动将 `read_tool_output` 加入当前会话的 `ToolRevealRegistry`。
3. **Post-Hook、卡片收口与消息拼装**：
   - 写入 JSONL `tool/result` 事件并触发 `HookEvent::ToolAfter`。
   - 按 `explicit_status` → `background_job_id.is_some()`（`Backgrounded`）→ `is_error`（`TimedOut` / `Failed`）→ `Succeeded` 的优先级确定 `final_status`。
   - 更新 `RoundStreamApplier` 中的工具卡片，追加 `Deliverable` 与 `McpApp` 分片并推送 `PartPatch`。
   - 当 `!is_error` 时调用 `emit_tool_mutation_invalidate`，按 `tool_invalidate_scopes(name)` 广播 SSE `Invalidate`（共 11 件工具声明静态失效域；`todo`、`goal`、`config`、`schedule` 在工具内部自行广播）。
   - 将整批 `PromptMessage::tool_result` 写入对话上下文；若结果携带 `model_images` 且当前模型支持 `Modality::Image`，在整批 `tool_result` 之后追加用户图片消息。

---

## 四、后台作业回执闭环（`bg_receipts` + `SessionInbox`）

工具返回 `ToolResult::with_background_job(job_id)` 后，卡片状态变为 `BACKGROUNDED` 并释放前台。后续终态统一汇总至 `AgentKernel::handle_background_job_completion()`（[bg_receipts.rs](../../core-rs/crates/mio-kernel/src/bg_receipts.rs#L205-L270)）：

| 后台作业来源 | 终态信号入口 | 卡片回填与唤醒行为 | 已知边界 |
|---|---|---|---|
| 后台 Shell（`workenv_shell`） | `AgentKernel` 初始化时注册 `ProcessManager::set_on_terminal` 回调 | 原地将卡片更新为 `SUCCEEDED` / `FAILED` / `CANCELLED` 并广播 `MESSAGES` 失效；若 `!daemon` 且非取消，向 `SessionActor` 投递 `SessionCommand::DeliverReceipt(bgjob:<id>)` | 回合落库前后会执行 `reconcile_background_tool_parts` 与 `reconcile_persisted_background_tools`，消除进程快速退出时的竞态 |
| 视频生成（`generate_video`） | 轮询器广播 `Invalidate(VIDEO_GEN, id)`，由 `spawn_background_receipt_dispatcher` 捕获 | 原地回填卡片并投递 `Receipt`（提示模型可调用 `get_video_task` 查看详情） | 落库前后的兜底对账仅查询 `ProcessManager`，未覆盖快速失败的视频任务 |
| ComfyUI 生图（`generate_image_advanced`） | `poll_comfy_task_until_terminal` 结束时广播 `Invalidate(IMAGE_GEN, id)` | 原地回填卡片并投递 `Receipt` | 轮询满 180 次（约 8.9 分钟）仍未结束时协程静默退出，不发终态事件；`CreationService` 与 `job_*` 存在双存储未打通问题（见 [web-knowledge-media.md](web-knowledge-media.md)） |
| 子代理（`agent_run`） | 不经 `bg_receipts`；子会话结束后由 `SubagentManager` 直接投递 `DeliverReceipt(subagent:<id>)` | 若 `require_result=true`，父回合在 `AgentLoop::run`（[loop_runner.rs](../../core-rs/crates/mio-agent/src/loop_runner.rs#L220-L240)）步尾停在异步扇出栅栏等待回执，等待期间可响应 Steer 或 Cancel | `agent_run` 不进入 `BACKGROUNDED`，派发完成即为 `SUCCEEDED` |

回执投递遵循以下过滤规则：

- **静默与取消不唤醒**：`daemon = true` 的常驻服务或状态为 `Cancelled` 的作业，仅原地更新卡片状态，不向空闲会话投递 `Receipt`。
- **去重与已删会话过滤**：正在删除或已删除的会话，以及命中 `seen` 去重表（容量上限 `2,048` 条）的终态作业会被直接忽略，避免重复唤醒。
