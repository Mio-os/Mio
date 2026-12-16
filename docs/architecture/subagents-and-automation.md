# 子代理编排、长期目标与后台自动化调度

> **状态**：CANONICAL · **最后核对**：2026-12-16 · **覆盖范围**：Rust / JVM

本篇定义 Mio 的**子代理并发协作（`SUBAGENT`）、长期目标持续推演（`Goal`）、统一后台作业中心（`BackgroundJobCenter`）与多触发器自动化引擎（`Automation`）**；物理护栏限值见 [agent-limits.md](../specs/agent-limits.md)。

---

## 1. 子代理协作与隔离模型（`SUBAGENT`）

子代理并非独立实体表，而是以 `sessionType = SUBAGENT`、`parentSessionId`、`depth = parent.depth + 1` 挂载于 `session` 表的标准会话（无独立 `/api/v1/subagents` 路由），受 **`MAX_DEPTH = 3`**、每父会话 **`MAX_CONCURRENT_PER_PARENT = 12`** 与每根会话树 **`MAX_CONCURRENT_SUBAGENTS_PER_TREE = 24`** 物理护栏保护：

```mermaid
flowchart TD
    Parent["父会话调用 agent_run(prompt, isolation, require_result)"] --> Guard["护栏校验: depth < 3 & 并发槽 <= 12 (RAII Guard)"]
    Guard --> Iso{"isolation == worktree?"}
    Iso -->|是| WT["创建独立 Git Worktree + mio/subagent/* 分支"]
    Iso -->|否| Inherit["共享父工作区目录"]
    WT --> Spawn["创建 SUBAGENT 会话 (收窄继承父权限)"]
    Inherit --> Spawn
    Spawn --> Mode{"require_result?"}
    Mode -->|双核异步回执扇出| Async["立即返回 requiredReceiptId -> 并行扇出并在 AgentLoop 汇合回执"]
```

### 双核子代理关键差异
| 维度 | Rust 核现态 | JVM 核现态 | 源码落点 |
|---|---|---|---|
| **嵌套深度生效** | ✅ 完整支持至 `3` 层（每父 `12` / 每树 `24`） | ✅ 完整支持至 `3` 层（`SubagentTurnRunner` 默认 `allowNestedAgent = true`） | [subagent.rs](../../core-rs/crates/mio-kernel/src/subagent.rs) · [SubagentTurnRunner.kt](../../core/agent/src/main/java/com/mine/mio/core/agent/orchestrate/SubagentTurnRunner.kt) |
| **并发槽与 Worktree 回收** | `SubagentSlotGuard` + `WorktreeGuard` 双 RAII 守卫（`Drop` + `.disarm()`），派发异常零泄漏 | `AtomicInteger` + `try/finally` 释放并发槽与 Worktree；`onFinished` 完整透传 `WorktreeFinishOutcome.Preserved` 变更报告 | [kernel_subagent_ops.rs](../../core-rs/crates/mio-kernel/src/kernel_subagent_ops.rs) · [AgentBackgroundJobs.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/local/AgentBackgroundJobs.kt) |
| **`require_result` 与静默监控** | ✅ 异步并行扇出（`require_result=true` 登记回执并异步汇合）+ `SubagentStallMonitor`（15m→4h 退避提醒）+ `Lagged` 快照复查；内存快照封顶 `200` | ✅ 异步并行扇出，`RuntimeBackgroundDelivery`（2s 合并/64 批）投递结构化回执；纯磁盘快照 + `SubagentStallMonitor`（15m→4h 退避提醒） | [agent_tools.rs](../../core-rs/crates/mio-kernel/src/agent_tools.rs) · [SubagentStallMonitor.kt](../../core/runtime/src/main/java/com/mine/mio/core/runtime/SubagentStallMonitor.kt) |
| **`agent_run` 参数集** | 7 参数，`isolation` 枚举为 `"inherit" \| "worktree"` | 12 参数（多出 `fork_parent`/`fork_mode`/`allowed_tools`/`role_prompt`/`detach`），`isolation` 为 `"none" \| "worktree"` | [agent_tools.rs](../../core-rs/crates/mio-kernel/src/agent_tools.rs) · [AgentRunTool.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/local/AgentRunTool.kt) |

---

## 2. 长期目标（`Goal`）与后台作业中心（`BackgroundJobCenter`）

- **长期目标（`goal_set` / `goal_complete`）**：
  - 双核默认 `max_turns = 0`（无硬轮次封顶，持续推演直至 `goal_complete`、死循环熔断或用户中止）。
  - **差异**：JVM（[KernelGoalStore.kt](../../core/kernel/src/main/java/com/mine/mio/core/kernel/KernelGoalStore.kt) · [GoalRoundDriverPlugin.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/harness/GoalRoundDriverPlugin.kt)）持久化到 `KernelStore`、`5` 分钟终态过期、仅响应 `RunSource.GOAL` 取消、续跑 `maxTurns` 次；Rust（[job_goal_tools.rs](../../core-rs/crates/mio-kernel/src/job_goal_tools.rs)）纯内存存储、任意取消即停、总计运行 `max_turns` 轮（含首轮，差 1 轮）。
- **后台作业中心（`/api/v1/background-jobs*` & `job_*`）**：
  - 统一全小写状态枚举：`running` / `finished` / `failed` / `cancelled`（子代理不入作业中心）。
  - JVM `CompositeBackgroundJobCenter`（[CompositeBackgroundJobCenter.kt](../../core/runtime/src/main/java/com/mine/mio/core/runtime/CompositeBackgroundJobCenter.kt)）在工具与 HTTP 路由统一聚合 `SHELL` + `MCP` + `MEDIA`；Rust `job_list` 与 HTTP `/api/v1/background-jobs*` 已统一聚合 `SHELL` + `Video` + `ComfyUI` 作业视图（见 [routes/ops.rs](../../core-rs/crates/mio-server/src/routes/ops.rs)）。

---

## 3. 自动化与定时调度引擎（`Automation`）

双核支持 7 类触发器：`At`、`After`、`Every`、`Daily`、`Weekly`、`Cron`、`Rounds`（回合计数触发），由 `schedule_{create,list,update,delete}` 与 `/api/v1/automations*` 管理：

| 机制 | Rust 核现态 | JVM 核现态 | 源码落点 |
|---|---|---|---|
| **调度拍与 Android Doze 唤醒** | `5s` 后台轮询 + `WakeupSchedulerBackend` + `POST /api/v1/automations/tick` 即刻补跑 | `30s` `TimeTriggerEngine`（`tickMutex`）+ Android 同进程直调 `tickNow()` | [automation.rs](../../core-rs/crates/mio-kernel/src/automation.rs) · [kernel_ops.rs](../../core-rs/crates/mio-kernel/src/kernel_ops.rs) · [TimeTriggerEngine.kt](../../core/automation/src/main/java/com/mine/mio/core/automation/trigger/TimeTriggerEngine.kt) |
| **并发与单飞护栏** | 同任务互斥 + 全局最大并发 **`4`**（带 `AutomationRunGuard` RAII + `AutomationKind::System` 禁止编辑删除 + 仅 `Schedule` 源运行才清活跃标） | 同任务 `inFlight` 互斥 + 64 分片 `Mutex`；**尚缺全局并发 4 硬上限** | [automation.rs](../../core-rs/crates/mio-kernel/src/automation.rs) · [ConfiguredAutomationDispatch.kt](../../core/automation/src/main/java/com/mine/mio/core/automation/engine/ConfiguredAutomationDispatch.kt) |
| **运行历史留存（`200`/任务）** | 内存错误表按上限裁剪（未写 `runtime.db`） | 完整写入 `automation_runs` 与投递账本，`sweepRuns(200)` 保留近 200 条 | [AutomationRepositoryImpl.kt](../../core/repository/src/main/java/com/mine/mio/core/repository/AutomationRepositoryImpl.kt) |
| **Cron 时区与 `ROUNDS` 游标** | 完整 `chrono-tz` IANA 时区与真夏令时（DST）计算；`cancel_on_job_id` 统一小写枚举匹配；`automation_round_cursors` 存 `run_id` 数组 | `CronExpression` 支持真 DST + Vixie 语义（8 年前瞻）；支持 `BEFORE_REPLY`/`AFTER_REPLY`、`recipe` 与回执投递；`automation_round_cursors` 存用户消息时间戳/ID | [automation_schedule.rs](../../core-rs/crates/mio-kernel/src/automation_schedule.rs) · [CronExpression.kt](../../core/automation/src/main/java/com/mine/mio/core/automation/trigger/CronExpression.kt) · [RoundAutomationEngine.kt](../../core/automation/src/main/java/com/mine/mio/core/automation/engine/RoundAutomationEngine.kt) |
