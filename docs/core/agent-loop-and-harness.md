> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：`SessionActor` 会话控制机、`AgentLoop` 步进状态机、`SessionInbox` 收件箱、`DoomLoopDetector` 循环检测与 `RunCheckpoint` 崩溃恢复

# Agent 主循环、`SessionActor` 与崩溃恢复

本文说明 Mio 对话回合运行时的控制流与恢复机制，覆盖 `mio-agent`、`mio-kernel/{actor,runner}` 与 `mio-session/checkpoint`。

核心源码：[actor.rs](../../core-rs/crates/mio-kernel/src/actor.rs) · [actor_guards.rs](../../core-rs/crates/mio-kernel/src/actor_guards.rs) · [loop_runner.rs](../../core-rs/crates/mio-agent/src/loop_runner.rs) · [inbox.rs](../../core-rs/crates/mio-agent/src/inbox.rs) · [doom_loop.rs](../../core-rs/crates/mio-agent/src/doom_loop.rs) · [checkpoint.rs](../../core-rs/crates/mio-session/src/checkpoint.rs)

---

## 一、`SessionActor` 单会话串行控制

每个活跃会话最多持有一个 `SessionActor` 实例，由 `AgentKernel::ensure_live_session_actor` 按需创建，并通过 `deleting_sessions` 双重检查避免删除会话期间意外重建。

- **通道与空闲回收**：使用有界 `mpsc(64)` 队列驱动；连续空闲达 10 分钟 TTL 后通过 `try_idle_evict` 无竞态自动退出。
- **`SessionCommand` 命令集**：
  - `Send`：清除 `hard_stopped` 标记；空闲时直接调用 `start_turn` 并挂载 RAII `ActiveRunCleanupGuard`，运行中则作为 `Turn` 写入 `SessionInbox`（满 64 条拒收）。
  - `Regenerate`：确认 `active_run.is_none()` 后，原子截断目标消息及后续历史并启动 `start_turn`。
  - `Steer`：仅在活跃回合运行期接受，写入 `SessionInbox`（`Steer`）并唤醒步边界或扇出等待。
  - `DeliverReceipt`：接收子代理或 `bg_receipts` 后台作业回执；回合运行中入队等待步边界消费，空闲且未处于 `hard_stopped` 时自动拉起新回合汇报结果。
  - `Stop` / `Cancel`：两者都会触发当前回合的 `CancellationToken`、递归取消子代理树并暂停长期目标。区别在于 `Stop` 同时将 `hard_stopped` 置为 `true`，阻断后续排队消息、回执与目标的自动续跑；`Cancel` 仅中止当前轮。
  - `Shutdown(discard_partial)`：删除会话时使用，置 `discard_on_cancel = true` 丢弃未落定输出，并返回 `JoinHandle` 供调用方等待 Actor 退出。
  - 队列与状态查询：`PendingList`、`PromotePending`、`RemovePending`、`TakePending`、`Snapshot`、`RunFinished`。

---

## 二、`SessionInbox` 收件箱与两阶段确认

源码：[inbox.rs](../../core-rs/crates/mio-agent/src/inbox.rs)

- **容量与条目类型**：单会话队列上限为 `MAX_INBOX_ITEMS = 64`，区分三种 `PendingKind`：
  - `Steer`（最高优先级）：在当前回合的下一个步边界消费，依次执行前半段助手回复落库、轮换 `reply_id`、插入用户插话消息，随后在同一回合内继续推进。
  - `Turn`：在当前回合 `RunFinished` 后按 FIFO 顺序启动新回合；可通过 `/pending/{id}/promote` 原地提升为 `Steer`。
  - `Receipt`：子代理（`subagent:<id>`）或后台作业（`bgjob:<id>`）的终态回执。
- **两阶段 `Steer` 确认**：`AgentLoop` 在步边界先调用 `peek_steers()` 读取待处理插话，待前段回复与插话消息均写入数据库后，再调用 `confirm_steers()` 从队列移除。若中途发生取消或崩溃，未确认的插话保留在队列中不会丢失。
- **附件路径校验**：入队解析文档附件时仅读取 `MediaResolver.allowed_roots()` 允许目录内的文件（单文件上限 `128 KiB` / `12,000` 字符截断）；越界或命中敏感文件黑名单时按 Fail-Closed 处理，仅保留文件名标签而不读取磁盘。

---

## 三、`AgentLoop` 步进状态机

源码：[loop_runner.rs](../../core-rs/crates/mio-agent/src/loop_runner.rs)

```mermaid
stateDiagram-v2
    [*] --> Assemble : "步 0 预压缩 + ContextView + PromptBuilder + 锁定 prefix_revision"
    Assemble --> StepBoundary : "进入步循环"
    StepBoundary --> SteerFlush : "peek_steers 非空 -> 前段落库 + 轮换 reply_id + 落插话"
    SteerFlush --> StreamLLM
    StepBoundary --> StreamLLM : "认领到达的 Receipt + 检查 max_steps 软着陆"
    StreamLLM --> ToolBatch : "返回 ToolCalls"
    StreamLLM --> FanoutWait : "无 ToolCalls 但尚有未到达的 required_receipt_id"
    StreamLLM --> PauseTurn : "Claude pause_turn (连续 <= 8 次)"
    PauseTurn --> StepBoundary
    StreamLLM --> Finished : "无 ToolCalls 且无待等回执 -> 终态落库"
    ToolBatch --> FanoutWait : "收集新 required_receipt_id -> 等回执或 Steer 打断"
    FanoutWait --> StepBoundary : "回执到达或被 Steer 唤醒"
    ToolBatch --> DoomCheck : "DoomLoopDetector 8 步窗口检测"
    DoomCheck --> Finished : "二次命中 -> DoomLoopAction::Break 中止回合"
    DoomCheck --> StepCompress : "Continue 或首次 Nudge 注入纠偏"
    StepCompress --> StepBoundary : "步间 L2 批遮罩 / L3 行内 KV 复用压缩"
```

- **单回合 KV-Cache 前缀稳定性**：仅当 `prefix_revision()`（`(context_view.revision << 32) ^ tool_reveal.revision`）发生变化且前缀未被行内压缩冻结时，才会重新拼装系统前缀；其余步均采用 Append-Only 在尾部追加消息。
- **可选 `max_steps` 软着陆**：默认不设固定步数上限；若子代理或调用方配置了 `max_steps`，达到上限后将禁用工具调用并执行 `request_final_summary(allow_tools = false)` 输出收尾总结。

---

## 四、`DoomLoopDetector` 循环检测与中止

源码：[doom_loop.rs](../../core-rs/crates/mio-agent/src/doom_loop.rs)

- **窗口常量**：`DOOM_LOOP_WINDOW = 8`、`REPEAT_THRESHOLD = 3`、`OSCILLATION_CYCLES = 2`。
- **步指纹计算**：使用 64 位 FNV-1a 哈希对每步工具批次的 `(tool_name, 按键排序的 JSON 参数, is_error, 输出前缀)` 生成规范化指纹。
- **两级干预策略**：
  - 触发条件：连续 3 次相同错误或无进展重复调用，或出现 2 轮 `A -> B -> A -> B` 交替振荡。
  - 首次命中返回 `DoomLoopAction::Nudge`，向上下文注入系统提醒，提示模型更换策略。
  - 再次命中返回 `DoomLoopAction::Break`，直接结束当前回合以避免无效消耗 Token。
  - 复位条件：只要模型产出一个无错误且指纹不同于最近 2 步的步骤，`nudged` 状态即自动清零。

---

## 五、`RunCheckpoint` 步级检查点与冷启动恢复

源码：[checkpoint.rs](../../core-rs/crates/mio-session/src/checkpoint.rs)

- **原子写入与路径过滤**：每步发起 LLM 请求前，通过 `.tmp` 写入加 `rename` 原子落盘至 `<data_dir>/session_logs/checkpoints/<run_id>.json`（读取上限 `2 MiB`，`sanitize_id` 过滤路径穿越与控制字符）。
- **广播 `Lagged` 终态回查**：当 `SubagentManager` 监听子会话 `ServerEvent::Terminal` 遇到 broadcast 通道 `Lagged` 丢包时，调用 `latest_for_session()` 读取磁盘检查点确认真实终态，避免误报 `COMPLETED`。
- **冷启动收敛与清理**：服务启动时执行 `reconcile_and_prune_on_startup(now_ms, keep_recent)`，将异常退出遗留的 `RUNNING` 检查点统一改写为 `INTERRUPTED`，并按时间裁剪超出保留数量的历史终态文件；删除会话时调用 `delete_for_session` 同步清理对应文件。
