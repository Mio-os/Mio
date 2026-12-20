# 子代理编排、长期目标与后台自动化调度

> **状态**：CANONICAL · **最后核对**：2026-12-20 · **覆盖范围**：Rust 真核（`mio-kernel` / `mio-server`）与双端 UI

本篇定义 Mio 的**子代理并发协作（`SUBAGENT`）、长期目标持续推演（`Goal`）、统一后台作业中心（`BackgroundJobCenter`）与多触发器自动化引擎（`Automation`）**；物理护栏限值见 [agent-limits.md](../specs/agent-limits.md)。

---

## 1. 子代理协作与隔离模型（`SUBAGENT`）

子代理并非独立实体表，而是以 `sessionType = SUBAGENT`、`parentSessionId`、`depth = parent.depth + 1` 挂载于 `session` 表的标准会话，受 **`MAX_DEPTH = 3`**、每父会话 **`MAX_CONCURRENT_PER_PARENT = 12`** 与每根会话树 **`MAX_CONCURRENT_SUBAGENTS_PER_TREE = 24`** 物理护栏保护：

```mermaid
flowchart TD
    Parent["父会话调用 agent_run(prompt, isolation, require_result)"] --> Guard["护栏校验: depth < 3 & 并发槽 <= 12 (SubagentSlotGuard RAII)"]
    Guard --> Iso{"isolation == worktree?"}
    Iso -->|是| WT["创建独立 Git Worktree + mio/subagent/* 分支 (WorktreeGuard RAII)"]
    Iso -->|否| Inherit["共享父工作区目录"]
    WT --> Spawn["创建 SUBAGENT 会话 (收窄继承父权限)"]
    Inherit --> Spawn
    Spawn --> Async["异步并行扇出 -> require_result 登记必达回执并在 AgentLoop 汇合"]
```

### 核心不变量
- **双 RAII 零泄漏**：`SubagentSlotGuard` 与 `WorktreeGuard`（在 Tokio 上下文 Drop 时卸载到 `spawn_blocking` 清理，防阻塞异步线程）通过 `.disarm()` 保证派发失败或异常中止零槽位/Worktree 泄漏。
- **异步并行扇出与防死等**：`require_result = true` 立即登记回执并异步汇合，绝不串行阻塞父回合；配合 `SubagentStallMonitor`（`15m → 4h` 指数退避活动提醒）与广播 `Lagged` 快照复查终态，杜绝因事件丢失误报 `COMPLETED` 或永久死等；内存子代理快照封顶 `200` 条。
- **权限收窄继承**：派发时单次收窄复制父会话权限档位；受限参数集为 7 参数，`isolation` 严格校验 `"inherit" | "worktree"`。

---

## 2. 长期目标（`Goal`）与统一后台作业中心

- **长期目标（`goal_set` / `goal_complete`）**：
  - 默认 `max_turns = 0`（无硬轮次封顶，持续推演直至模型调用 `goal_complete`、死循环熔断或用户中止）；用户任意停止/取消立即终止自动续跑。
- **统一后台作业中心与异步回执（`/api/v1/background-jobs*` & `job_*`）**：
  - 统一全小写状态枚举：`running` / `finished` / `failed` / `cancelled`（子代理不入作业中心）；
  - `job_list` 与 HTTP `/api/v1/background-jobs*` 统一聚合 **`SHELL` + `Video` + `ComfyUI`** 后台作业视图；终态通过统一回执总线推送 `SessionInbox`（运行中步边界注入 / 空闲自动唤醒汇报）并按 `job_id` 原地回填工具卡，`job_output` 仅作按需日志查询（详见 [tool-execution-semantics.md](tool-execution-semantics.md)）。

---

## 3. 自动化与定时调度引擎（`Automation`）

支持 7 类触发器：`At`、`After`、`Every`、`Daily`、`Weekly`、`Cron`、`Rounds`（回合计数触发），由 `schedule_{create,list,update,delete}` 与 `/api/v1/automations*` 管理：

- **调度拍与 Android Doze 唤醒**：每 `5s` 后台轮询 + 平台 `WakeupSchedulerBackend`（Android `WorkManager` / `AlarmManager`）+ `POST /api/v1/automations/tick` 唤醒即刻补跑。
- **单飞互斥与全局并发护栏**：同任务单飞互斥 + 全局最大并发 **`4`**（经 `AutomationRunGuard` RAII 保护）；仅 `RunSource::Schedule` 运行结束才清理自动化活跃标，避免手动/普通聊天误清状态；`AutomationKind::System` 系统内置任务禁止编辑或删除（返 `403 FORBIDDEN`）。
- **Cron 时区、`ROUNDS` 游标与删除联清**：内置 `chrono-tz` IANA 时区与真夏令时（DST）推进计算；`cancel_on_job_id` 统一小写状态比对；`automation_round_cursors` 记录已消费回合 `run_id`，`round_auto_tx` 有界队列（`256`）防高频触发爆内存；`AutomationStore::delete` 先落库再改内存并清活跃槽；删除会话（[session_cleanup.rs](../../core-rs/crates/mio-kernel/src/session_cleanup.rs)）必调 `purge_for_deleted_sessions` 级联清扫内存态非系统会话锚定任务并广播 `AUTOMATIONS` 失效。

---

## 4. 功能文件簇映射表（Feature File-Cluster Map）

| 功能文件簇 | 核心文件落点 | 职责与关键不变量 |
|---|---|---|
| **子代理与 Worktree 隔离簇** | [subagent.rs](../../core-rs/crates/mio-kernel/src/subagent.rs) · [subagent_stall.rs](../../core-rs/crates/mio-kernel/src/subagent_stall.rs) · [kernel_subagent_ops.rs](../../core-rs/crates/mio-kernel/src/kernel_subagent_ops.rs) · [agent_tools.rs](../../core-rs/crates/mio-kernel/src/agent_tools.rs) · [worktree.rs](../../core-rs/crates/mio-tools/src/worktree.rs) | 管理 3 层嵌套、12/父 & 24/树并发槽、`WorktreeGuard` 异步安全销毁与静默监测。 |
| **长期目标与后台作业簇** | [job_goal_tools.rs](../../core-rs/crates/mio-kernel/src/job_goal_tools.rs) · [process.rs](../../core-rs/crates/mio-tools/src/process.rs) · [creation_workers.rs](../../core-rs/crates/mio-kernel/src/creation_workers.rs) · [creation_video_worker.rs](../../core-rs/crates/mio-kernel/src/creation_video_worker.rs) · [routes/sync.rs](../../core-rs/crates/mio-server/src/routes/sync.rs) | 聚合 Shell/ComfyUI/视频长任务视图，驱动 Goal 自动续跑与取消联动。 |
| **自动化调度与双端管理簇** | [automation.rs](../../core-rs/crates/mio-kernel/src/automation.rs) · [automation_schedule.rs](../../core-rs/crates/mio-kernel/src/automation_schedule.rs) · [automation_runs.rs](../../core-rs/crates/mio-kernel/src/automation_runs.rs) · [schedule_tools.rs](../../core-rs/crates/mio-kernel/src/schedule_tools.rs) · [routes/automations.rs](../../core-rs/crates/mio-server/src/routes/automations.rs) · [AutomationSection.tsx](../../desktop/src/features/automation/AutomationSection.tsx) | 7 类触发器解析/推进、4 路并发门、Doze 唤醒补跑及 Android/Desktop 管理页。 |
