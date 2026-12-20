# 工具执行语义、生命周期状态机与可观测性总契约

> **状态**：CANONICAL · **最后核对**：2026-12-20 · **覆盖范围**：Rust 真核（`mio-llm` / `mio-model` / `mio-tools` / `mio-agent` / `mio-prompt` / `mio-db` / `mio-kernel` / `mio-server`）与 Android / Desktop 双端 UI

本篇是 Mio **工具运行语义的顶层权威总契约**，统一收口以下 4 项横切不变量，消除原先分散在多篇文档中的模糊地带与口径冲突：
1. **前台占用 vs 后台不占用** 的声明式分类与互斥资源槽规则；
2. **工具完整生命周期状态机**（显式 `ToolCallStatus`，彻底终结靠 `running: bool` 把断流/取消/拒绝洗白成空白完成态的问题）；
3. **流式入参可观测与零 `O(n²)` 增量协议**（`ToolCallArgsDelta` → `PartPatch::AppendToolArguments`）；
4. **后台作业完成异步回执与工具卡原地回填机制**（复用 `SessionInbox` `PendingKind::Receipt`，禁止模型拿 `job_output` 轮询死等）。

---

## 1. 前台占用 vs 后台不占用（声明式单源）

工具运行语义严禁在调度层写散落的 `if name == ...` 分支，统一声明于唯一真相源 [descriptors.rs](../../core-rs/crates/mio-tools/src/descriptors.rs) 的 `ToolDescriptor`（及外部 MCP/插件工具的默认语义）：

| 占用档位（`ToolOccupancy`） | 调度与互斥语义 | 典型工具 | 用户点「停止」时的行为 |
|---|---|---|---|
| **`ForegroundParallel`**（前台可并发） | 占用当前步等待时间；同批连续只读无冲突调用按 `Semaphore(6)` 并发执行并保原序回写。 | `workenv_{list,read,glob,grep}`、联网搜索、`webgrab`、知识库检索、`memory_read`、`job_list`、`session_*` | 立即经 `CancellationToken` 协作取消并落 `CANCELLED`。 |
| **`ForegroundExclusive`**（前台独占） | 占用当前步且触发串行屏障；同互斥资源槽（`ToolResourceLock`：`WorkspaceWrite` / `Browser` / `Device` / `SessionState`）绝不并发冲突。 | `workenv_{write,edit,apply_patch,delete,move}`、`git_*`、`browser_*`、`device_*`、`ask_user_question`、`search_tools`、`skill`、`context_manage`、`config_*`、外部 MCP/插件写工具 | 立即协作取消（审批中则撤卡），落 `CANCELLED`，绝不静默跳过或伪装成功。 |
| **`BackgroundCapable`**（可转后台异步） | 天生长耗时，**不该长期锁死主对话**；支持显式后台启动或前台超时（如 `workenv_shell` 默认 `30s`）后无缝转后台并立刻返回 `job_id`，释放前台占用让主循环继续推进或收口。 | `workenv_shell`、`agent_run`、`generate_video`、`comfy_generate`（高级生图） | **仅强杀仍在占着前台等待中的调用**（经 `ForegroundKillGuard` 整树强杀）；已经正式转入后台的 `BACKGROUNDED` 健康作业默认保留运行，仅在显式 `job_stop` 或 `DELETE /sessions/{id}` 时级联终止。 |

---

## 2. 工具全生命周期状态机（`ToolCallStatus`）

`ChatMessagePart::Tool` 保留 `running: bool` 用于向前兼容旧客户端/旧库，同时以显式枚举 `status: Option<ToolCallStatus>` 作为唯一权威状态机（历史旧记录缺失 `status` 时按 `running ? RUNNING : SUCCEEDED` 确定性推导）：

```mermaid
stateDiagram-v2
    [*] --> STREAMING_ARGS: 模型吐出工具名 + call_id
    STREAMING_ARGS --> AWAITING_APPROVAL: 流尾 JSON 校验通过 & 需用户审批
    STREAMING_ARGS --> RUNNING: 流尾 JSON 校验通过 & 免审批
    STREAMING_ARGS --> INTERRUPTED: 生成入参中途断流 / 取消 / JSON 损坏

    AWAITING_APPROVAL --> RUNNING: 用户批准
    AWAITING_APPROVAL --> DENIED: 用户拒绝
    AWAITING_APPROVAL --> CANCELLED: 等待审批期间用户停止

    RUNNING --> BACKGROUNDED: 显式后台 / 前台超时无缝转后台 (附 jobId)
    RUNNING --> SUCCEEDED: 执行成功
    RUNNING --> FAILED: 执行报错 / 脏入参拒收
    RUNNING --> TIMED_OUT: 触达外层兜底超时
    RUNNING --> CANCELLED: 执行中被用户取消

    BACKGROUNDED --> SUCCEEDED: 后台作业完成回执回填
    BACKGROUNDED --> FAILED: 后台作业异常退出回填
    BACKGROUNDED --> CANCELLED: 后台作业被手动停止回填
```

### 状态不变量与历史回放硬红线
1. **十态语义不混淆**：
   - 活跃态（`running = true`）：`STREAMING_ARGS`、`AWAITING_APPROVAL`、`RUNNING`、`BACKGROUNDED`；
   - 终态（`running = false`）：`SUCCEEDED`、`FAILED`、`TIMED_OUT`、`CANCELLED`、`DENIED`、`INTERRUPTED`。
2. **禁止断流洗白空白卡**：
   - 若 LLM 流在 `STREAMING_ARGS` 阶段断线、取消或参数 JSON 损坏，工具卡必须定格为 `INTERRUPTED`（保留已流式收到的全部原始入参文本 + 明确中断说明），绝不允许仅把 `running` 翻成 `false` 伪装成空白成功卡；
   - 若在 `AWAITING_APPROVAL` 或 `RUNNING` 阶段遇到用户停止/取消，统一落 `CANCELLED`；审批拒绝落 `DENIED`；外层超时落 `TIMED_OUT`。
3. **上游 LLM 回放安全门（防 `orphan tool_use` 400）**：
   - `mio-prompt/src/history.rs` 回放助手历史消息时，仅将**实际进入过执行并具备对应工具结果**（非 `INTERRUPTED`）的工具调用编码为协议 `tool_use + tool_result`；
   - `INTERRUPTED` 工具卡仅保留在数据库与三端 UI 时间线中供用户审计，**严禁作为裸 `tool_use` 送往 Claude / OpenAI / Gemini 上游**。

---

## 3. 入参流式可观测与零 `O(n²)` 增量协议

1. **LLM 协议归一化事件（`mio-llm`）**：
   - `ChatStreamEvent::ToolCallStart { index, id, name }`：模型吐出工具头即发射，前端立刻创建 `status = STREAMING_ARGS` 的工具卡；
   - `ChatStreamEvent::ToolCallArgsDelta { index, id, delta }`：五协议（OpenAI Chat `tool_calls[].function.arguments`、OpenAI Responses `response.function_call_arguments.delta`、Claude `content_block_delta(input_json_delta)`、Gemini / Interactions 函数参数块）收到参数碎片立即按字符串增量透出，**流式期只做 `O(delta)` 字符串追加、严禁每帧重复 `JSON.parse`**；
   - 完整参数 JSON 校验仍严格保留在流尾协议终态（`ChatStreamEvent::ToolCalls`）一次性执行，兼顾“边吐边看”与“执行前零脏参数”。
2. **增量补丁线协议（`PartPatch` 6 操作）**：
   - 在既有 5 种补丁（`append_text`、`append_thinking`、`append_part`、`replace_part`、`reset`）基础上新增 **`append_tool_arguments { index, delta }`**（Rust `part_patch.rs` / Kotlin `PartPatchCodec.kt` / Desktop `partPatch.ts` 1:1 对齐，支持背压相邻合并）。
3. **双端 UI 展示规范（不跳滚动、点开可见）**：
   - 折叠态：仅在紧凑单行头实时更新状态与简明摘要（如 `正在准备参数 · 1.4 KB` / 命令首行预览、审批等待、后台运行中、已中断、已拒绝、已超时），绝不在折叠态把数百行文件写入参数撑爆列表高度导致滚屏抖动；
   - 展开态：实时展示流式原始入参（断流后完整留存），终态清晰区分成功、失败、超时、取消、拒绝与中断徽章。

---

## 4. 后台作业完成异步回执与工具卡原地回填

后台任务（`SHELL` 后台进程、`Video` 视频生成、`ComfyUI` 高级生图）与子代理统一汇入 **`SessionInbox`（`PendingKind::Receipt`）** 事件驱动回执总线，彻底终结模型靠 `job_output(wait_seconds)` 阻塞轮询：

```mermaid
flowchart LR
    Job["后台作业终态 (Shell / Video / ComfyUI)"] --> Card["按 jobId 原地回填历史消息工具卡 (BACKGROUNDED -> SUCCEEDED/FAILED/CANCELLED) + Invalidate(MESSAGES)"]
    Job --> Mode{"静默常驻服务?"}
    Mode -->|是 daemon/silent| Quiet["仅更新后台中心与工具卡，不打扰主对话"]
    Mode -->|否 普通耗时任务| Busy{"所属会话当前正在运行?"}
    Busy -->|运行中| Inbox["投递 SessionInbox PendingKind::Receipt -> 下个步边界注入上下文"]
    Busy -->|空闲| Wake["自动触发一次轻量续跑 -> 模型汇总结果汇报用户"]
```

### 核心不变量
1. **双态投递语义**：
   - 会话运行中：后台作业终态经 `SessionInbox::offer_receipt` 写入收件箱，由 `AgentLoop` 在下一个步边界自动认领并作为结构化结果注入模型上下文；
   - 会话空闲中：普通耗时任务（超时转后台的 Shell 命令、非静默后台命令、视频生成、ComfyUI 生图）完成后自动触发**单次轻量续跑**，让模型把终态摘要和产物路径汇报给用户；显式标记为常驻守护/静默任务（或用户已主动删除/停止目标会话）则只更新后台中心与工具卡，绝不打断或复活已删会话。
2. **工具卡原地回填**：
   - `ChatMessagePart::Tool` 携带可选 `job_id: Option<String>`；后台作业终态时，内核按 `(session_id, job_id)` 原地更新持久化消息中对应 `BACKGROUNDED` 工具卡的状态与紧凑终态摘要，并广播 `Invalidate(MESSAGES, Some(session_id))` + `Invalidate(BACKGROUND_JOBS)`，让聊天页里的那张旧卡片自动从“后台运行中”跃迁为真实终态。
3. **`job_output` 角色降级**：
   - 明确约定 `job_output` 仅用于按需查看完整日志或提前介入，提示词禁止模型循环调用 `job_output(wait_seconds=...)` 死等后台结果。

---

## 5. 功能文件簇映射表（Feature File-Cluster Map）

| 功能文件簇 | 核心文件落点 | 职责与不变量 |
|---|---|---|
| **协议事件与线模型簇** | [mio-llm/src/types.rs](../../core-rs/crates/mio-llm/src/types.rs) · [format/mod.rs](../../core-rs/crates/mio-llm/src/format/mod.rs) · [chat.rs](../../core-rs/crates/mio-model/src/chat.rs) · [part_patch.rs](../../core-rs/crates/mio-model/src/part_patch.rs) | 归一化 5 协议 `ToolCallStart` / `ToolCallArgsDelta`、`ToolCallStatus` 十态、`job_id` 与 `PartPatch::AppendToolArguments`。 |
| **声明式占用与执行调度簇** | [descriptors.rs](../../core-rs/crates/mio-tools/src/descriptors.rs) · [registry.rs](../../core-rs/crates/mio-tools/src/registry.rs) · [stream_applier.rs](../../core-rs/crates/mio-agent/src/stream_applier.rs) · [stream_applier_tools.rs](../../core-rs/crates/mio-agent/src/stream_applier_tools.rs) · [history.rs](../../core-rs/crates/mio-prompt/src/history.rs) · [runner/stream.rs](../../core-rs/crates/mio-kernel/src/runner/stream.rs) · [runner/tool_exec.rs](../../core-rs/crates/mio-kernel/src/runner/tool_exec.rs) | 维护 `ToolOccupancy` / `ToolResourceLock`、状态机跃迁、断流 `INTERRUPTED` 留痕与历史回放过滤。 |
| **后台回执与原地回填簇** | [inbox.rs](../../core-rs/crates/mio-agent/src/inbox.rs) · [loop_runner.rs](../../core-rs/crates/mio-agent/src/loop_runner.rs) · [process.rs](../../core-rs/crates/mio-tools/src/process.rs) · [bg_receipts.rs](../../core-rs/crates/mio-kernel/src/bg_receipts.rs) · [creation.rs](../../core-rs/crates/mio-kernel/src/creation.rs) · [actor.rs](../../core-rs/crates/mio-kernel/src/actor.rs) · [messages_write.rs](../../core-rs/crates/mio-db/src/messages_write.rs) | 后台作业（Shell/Video/ComfyUI）终态事件驱动投递 `Receipt`、空闲会话自动唤醒汇报及按 `job_id` 原地回填持久化工具卡（`daemon=true` 静默不打扰）。 |
| **双端流式补丁与工具卡 UI 簇** | [ChatMessagePart.kt](../../core/model/src/main/java/com/mine/mio/core/model/ChatMessagePart.kt) · [LivePartBuffer.kt](../../core/model/src/main/java/com/mine/mio/core/model/LivePartBuffer.kt) · [PartPatchCodec.kt](../../core/server-api/src/main/java/com/mine/mio/core/server/api/PartPatchCodec.kt) · [ProcessFoldSteps.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/ProcessFoldSteps.kt) · [desktop/src/api/partPatch.ts](../../desktop/src/api/partPatch.ts) · [ProcessFoldRow.tsx](../../desktop/src/features/chat/timeline/ProcessFoldRow.tsx) | Android 与 Desktop 1:1 解码 `append_tool_arguments` 与 `ToolCallStatus`，折叠条实时摘要 + 展开看流式入参 + 终态零洗白。 |
