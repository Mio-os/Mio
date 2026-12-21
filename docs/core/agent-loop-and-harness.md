> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：`SessionActor` 命令机、`AgentLoop` 步进状态机、`DoomLoopDetector` 熔断器、`SessionInbox` 双轨收件箱与 `RunCheckpoint` 崩溃恢复

# Agent 主循环、`SessionActor` 与崩溃恢复引擎

本篇定义 Mio 对话回合运行时的核心控制平面，横跨 `mio-agent`、`mio-kernel/{actor,runner}` 与 `mio-session/checkpoint`。

核心源码：[actor.rs](../../core-rs/crates/mio-kernel/src/actor.rs) · [actor_guards.rs](../../core-rs/crates/mio-kernel/src/actor_guards.rs) · [loop_runner.rs](../../core-rs/crates/mio-agent/src/loop_runner.rs) · [inbox.rs](../../core-rs/crates/mio-agent/src/inbox.rs) · [doom_loop.rs](../../core-rs/crates/mio-agent/src/doom_loop.rs) · [checkpoint.rs](../../core-rs/crates/mio-session/src/checkpoint.rs)

---

## 一、`SessionActor` 单会话串行控制机

每个活跃会话最多拥有一个 `SessionActor`（由 `AgentKernel::ensure_live_session_actor` 懒建，带 `deleting_sessions` 双检防删库复活）：
- **通信通道**：有界 `mpsc(64)`，空闲 **10 分钟 TTL** 自动零竞态自驱逐（`try_idle_evict`）。
- **核心 `SessionCommand` 集合**：
  - `Send`：清除 `hard_stopped`；空闲时立即 `start_turn`（挂 RAII `ActiveRunCleanupGuard`），忙碌时投入 `SessionInbox`（`Turn`，满 64 拒收）。
  - `Regenerate`：确认 `active_run.is_none()` 后原子截断目标消息并 `start_turn`。
  - `Steer`：仅运行中接受，写入 `SessionInbox`（`Steer`）并唤醒步边界/扇出等待。
  - `DeliverReceipt`：接收子代理或 `bg_receipts` 后台作业回执；运行中入队供步边界消费，空闲且未 `hard_stopped` 时自动拉起新回合汇报结果。
  - `Stop` / `Cancel`：均触发活跃回合 `CancellationToken`、递归取消子代理树并停掉长期目标；**区别在于 `Stop` 置 `hard_stopped = true` 阻断后续队列/回执/目标自动续跑，而 `Cancel` 仅停当前轮**。
  - `Shutdown(discard_partial)`：删会话专用，强制置 `discard_on_cancel = true` 丢弃半成品并返 `JoinHandle` 供调用方等待退出。
  - `PendingList` / `PromotePending` / `RemovePending` / `TakePending` / `Snapshot` / `RunFinished`。

---

## 二、`SessionInbox` 双轨收件箱与两阶段确认协议

源码：[inbox.rs](../../core-rs/crates/mio-agent/src/inbox.rs)

1. **三类条目与物理上限**：单会话硬上限 **`MAX_INBOX_ITEMS = 64`**，支持三种 `PendingKind`：
   - `Steer`（最高优先级）：在当前活跃回合的下一个**步边界**插入，触发「前半段回复落库 → 轮换 `reply_id` → 插入用户插话 → 继续同回合」；
   - `Turn`：在当前回合 `RunFinished` 后按 FIFO 拉起新回合（可经 `/pending/{id}/promote` 原地升格为 `Steer`）；
   - `Receipt`：子代理（`subagent:<id>`）或后台作业（`bgjob:<id>`）终态回执。
2. **两阶段 Steer 确认（零丢消息）**：`AgentLoop` 在步边界先 `peek_steers()` → 完成前段落库与插话消息落盘 → 再 `confirm_steers()` 从收件箱正式摘除；若中途崩溃/取消，未确认插话仍留在队列中。
3. **附件安全读取**：入队解析文档附件时仅允许读取 `MediaResolver.allowed_roots()` 白名单目录内文件（单文件 ≤ `128 KiB` / `12,000` 字符截断），越界或黑名单文件 Fail-Closed 仅留文件名标签不读盘。

---

## 三、`AgentLoop` 步进状态转移机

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
    DoomCheck --> Finished : "二次命中 -> DoomLoopAction::Break 熔断"
    DoomCheck --> StepCompress : "Continue 或首次 Nudge 注入纠偏"
    StepCompress --> StepBoundary : "步间 L2 批遮罩 / L3 行内 KV 复用压缩"
```

- **单回合 KV-Cache 前缀不变性**：默认仅在 `prefix_revision()`（`(context_view.revision << 32) ^ tool_reveal.revision`）变化且未被压缩冻结时重拼系统前缀，其余步一律 Append-Only 尾追消息。
- **可选 `max_steps` 软着陆**：默认无硬步数上限；若子代理或调用方指定了 `max_steps`，超限时禁用工具调用 `request_final_summary(allow_tools = false)` 输出纯文字总结。

---

## 四、`DoomLoopDetector` 死循环熔断器

源码：[doom_loop.rs](../../core-rs/crates/mio-agent/src/doom_loop.rs)

- **精确常量**：`DOOM_LOOP_WINDOW = 8`、`REPEAT_THRESHOLD = 3`、`OSCILLATION_CYCLES = 2`。
- **指纹构造**：用 64 位 FNV-1a 哈希规范化每步工具批的 `(tool_name, 排序键 JSON 参数, is_error, 输出前缀)`。
- **两级熔断**：
  1. 命中「连续 3 次相同失败 / 零进展重复」或「2 轮 `A → B → A → B` 振荡」：
     - 首次返回 `DoomLoopAction::Nudge`（注入 `[系统熔断提醒]` 给模型一次换策略自救机会）；
     - 再次命中返回 `DoomLoopAction::Break` 优雅熔断当前回合（避免烧光 Token）。
  2. 一旦模型产出**无错且不同于最近 2 步的全新指纹**，`nudged` 锁存自动复位。

---

## 五、`RunCheckpoint` 步级检查点与冷启崩溃恢复

源码：[checkpoint.rs](../../core-rs/crates/mio-session/src/checkpoint.rs)

- **落盘位置与原子性**：每步发 LLM 请求前，原子写入（`.tmp → rename`）到 `<data_dir>/session_logs/checkpoints/<run_id>.json`（读取硬限 `2 MiB`，`sanitize_id` 拒路径穿越与控制字符）。
- **两大运行用途**：
  1. **广播 Lagged 终态仲裁**：当 `SubagentManager` 监听子会话 `ServerEvent::Terminal` 遭遇 broadcast 通道 `Lagged` 时，调用 `latest_for_session()` 查磁盘检查点还原真实终态，绝不假报 `COMPLETED`；
  2. **冷启崩溃收口**：节点启动时 `reconcile_and_prune_on_startup(now_ms, keep_recent)` 自动将异常崩退遗留的 `RUNNING` 检查点统一改写为 `INTERRUPTED`，并按时间裁剪超出保留上限的历史终态文件；删除会话时同步调用 `delete_for_session` 清理残留。
