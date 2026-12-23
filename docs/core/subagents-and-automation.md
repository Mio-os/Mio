> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：`SubagentManager` 并发编排与快照回收、`SubagentStallMonitor`、`GoalStore` 四态状态机、`AutomationStore` 七类触发器与游标去重

# 子代理树、长期目标与自动化调度引擎

核心源码：[subagent.rs](../../core-rs/crates/mio-kernel/src/subagent.rs) · [subagent_stall.rs](../../core-rs/crates/mio-kernel/src/subagent_stall.rs) · [kernel_subagent_ops.rs](../../core-rs/crates/mio-kernel/src/kernel_subagent_ops.rs) · [job_goal_tools.rs](../../core-rs/crates/mio-kernel/src/job_goal_tools.rs) · [automation.rs](../../core-rs/crates/mio-kernel/src/automation.rs) · [automation_schedule.rs](../../core-rs/crates/mio-kernel/src/automation_schedule.rs) · [automation_runs.rs](../../core-rs/crates/mio-kernel/src/automation_runs.rs)

---

## 1. 子代理编排（`SubagentManager` 与 `SubagentStallMonitor`）

### 1.1 拓扑与并发上限（受 `contractGate` 校验）
- **嵌套深度**：`MAX_SUBAGENT_DEPTH = 3`（主会话 `0` → 子 `1` → 孙 `2` → 曾孙 `3`）。
- **并发槽位**：`try_register_running_guarded` 在单把锁内完成原子占位，单父会话并发上限为 12，单棵根会话树并发上限为 24，返回 RAII `SubagentSlotGuard` 确保提前退出时自动释放槽位。
- **内存快照容量**：终态快照在内存中最多保留 `MAX_TERMINAL_SNAPSHOTS_IN_MEMORY = 200` 条。

### 1.2 快照持久化与冷启动 `Lost` 回收
- 每个子代理的状态快照写入 `<data_dir>/subagents/<agent_id>.json`。
- 节点启动时扫描全部历史快照，将上次进程异常退出残留的 `Running` 状态统一标记为 `Lost`，防止残留记录占用并发额度。

### 1.3 异步扇出、滞后补偿与级联取消
- **并发扇出等待**：`agent_run(require_result=true)` 立即返回 `required_receipt_id = "subagent:<id>"`；父级 `AgentLoop` 将同一批子代理全部派发完毕后再统一进入等待，期间可被 Steer 或 Cancel 打断。
- **广播滞后补偿**：监控协程订阅 `ServerEvent::Terminal` 时若遇到 broadcast `Lagged`，自动查询 `RunCheckpoint::latest_for_session()` 还原真实终态。
- **卡顿检测**：`SubagentStallMonitor` 跟踪运行中子代理的工具执行与流式输出时间戳，超时未推进时按退避周期向子代理注入进度自检提示。
- **级联停机**：父会话触发 `stop`、`cancel` 或 `delete` 时，调用 `cancel_subtree()` 递归取消所有后代子代理，并清理未产生改动的 Git Worktree。

---

## 2. 长期自主目标（`GoalStore` 内存四态状态机）

源码：[job_goal_tools.rs](../../core-rs/crates/mio-kernel/src/job_goal_tools.rs) · [actor.rs:644-697](../../core-rs/crates/mio-kernel/src/actor.rs#L644-L697)

- **状态流转**：`ACTIVE` 可转移至 `COMPLETED`（调用 `goal_complete`）、`STOPPED`（用户执行 `stop` / `cancel`）或 `EXHAUSTED`（达到 `max_turns` 轮次上限）。
- **自动续跑机制**：主回合正常 `COMPLETED`、未处于 `hard_stopped` 且 `inbox` 为空时，`SessionActor` 调用 `goals.advance_for_next_turn(sid)`：
  1. 先执行 `turn_count += 1`；
  2. 若 `max_turns > 0 && turn_count >= max_turns`，将状态置为 `EXHAUSTED` 并停止续跑；
  3. 否则以 `RunSource::Goal`（`user_source = "goal"`）自动发起下一回合。
- **轮次计数与生命周期**：调用 `goal_set` 的当前回合计为第 1 轮，因此 `max_turns = N` 最多自动续跑 `N - 1` 轮（`max_turns = 0` 表示不限轮次）。`GoalStore` 仅驻留内存，进程重启后不自动恢复。

---

## 3. 自动化任务调度器（`AutomationStore`）

源码：[automation.rs](../../core-rs/crates/mio-kernel/src/automation.rs) · [automation_schedule.rs](../../core-rs/crates/mio-kernel/src/automation_schedule.rs)

### 3.1 存储表与系统任务隔离
- 持久化于 `mio.db` 的 `automation_tasks`、`agent_config(scope='AUTOMATION')` 与 `automation_round_cursors` 三张表。
- `AutomationKind::System` 任务不对用户列表展示，通过 HTTP API 修改或删除均返回 `403`。

### 3.2 七类触发器与 `Rounds` 游标去重

| 分类 | 触发器 | 创建入口 | 触发规则 |
|---|---|---|---|
| 时间类（5 种） | `After` | `schedule_create` 工具 / HTTP API | 延迟 N 秒后单次触发 |
| 时间类（5 种） | `At` | `schedule_create` 工具 / HTTP API | 指定绝对时间戳单次触发 |
| 时间类（5 种） | `Daily` | `schedule_create` 工具 / HTTP API | 每日固定 `HH:MM` 触发 |
| 时间类（5 种） | `Weekly` | `schedule_create` 工具 / HTTP API | 指定周几（`1..=7`）与时间触发 |
| 时间类（5 种） | `Cron` | `schedule_create` 工具 / HTTP API | 5 段标准 Cron，支持 IANA / 偏移时区与 8 年夏令时（DST）前瞻 |
| 间隔与轮次（2 种） | `Every` | 仅 `/api/v1/automations/*` | 按固定周期秒数循环触发 |
| 间隔与轮次（2 种） | `Rounds` | 仅 `/api/v1/automations/*` | 每满 N 个对话回合触发；`SessionActor::RunFinished` 仅对非 `Schedule` 来源的 `COMPLETED` 回合原子推进 `automation_round_cursors` 游标，避免调度回合自我触发 |

### 3.3 执行形态（`ExecutionKind`）与并发控制
- **三种执行形态**：
  - `SessionWake`：唤醒绑定的锚点会话执行（可附带 `binding_overrides` 配置覆盖）。
  - `Inject`：目标会话运行中时经 `enqueue_steer` 注入消息，空闲时直接唤醒。
  - `Child`：派生独立子会话执行（标记 `dispatched_by_automation = true`）。
- **并发限制**：`claim_due_with_guards` 配合 RAII `AutomationRunGuard` 保证同一 `task_id` 单飞执行，并限制全局并发任务数不超过 `MAX_CONCURRENT_AUTOMATIONS = 4`。
- **宿主机唤醒与自动停用**：任务增删改或触发后均调用 `sync_next_wakeup()`，将最近一次触发时间戳同步至 `WakeupSchedulerBackend`（Android 端对接系统闹钟）。配置了 `cancel_on_job_id` 的任务在关联后台作业结束后自动停用；执行错误记录按时间裁剪，最多保留 200 条。
