> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：`SubagentManager` 持久化与 `Lost` 回收、`SubagentStallMonitor`、`GoalStore` 4 态机、`AutomationTask` 7 触发器与 `ROUNDS` 游标去重

# 子代理树、长期目标与自动化调度引擎

核心源码：[subagent.rs](../../core-rs/crates/mio-kernel/src/subagent.rs) · [subagent_stall.rs](../../core-rs/crates/mio-kernel/src/subagent_stall.rs) · [kernel_subagent_ops.rs](../../core-rs/crates/mio-kernel/src/kernel_subagent_ops.rs) · [job_goal_tools.rs](../../core-rs/crates/mio-kernel/src/job_goal_tools.rs) · [automation.rs](../../core-rs/crates/mio-kernel/src/automation.rs) · [automation_schedule.rs](../../core-rs/crates/mio-kernel/src/automation_schedule.rs) · [automation_runs.rs](../../core-rs/crates/mio-kernel/src/automation_runs.rs)

---

## 一、子代理编排（`SubagentManager` + `SubagentStallMonitor`）

1. **拓扑与硬上限（受 `contractGate` 锁定）**：
   - 最大嵌套深度 **`MAX_SUBAGENT_DEPTH = 3`**（主会话 0 → 子 1 → 孙 2 → 曾孙 3）；
   - 单锁原子并发占位（`try_register_running_guarded`）：单父会话并发上限 **`12`**、整棵根会话树并发上限 **`24`**，返回 RAII `SubagentSlotGuard` 杜绝早退泄漏；
   - 内存终态快照上限 `MAX_TERMINAL_SNAPSHOTS_IN_MEMORY = 200`。
2. **持久化与冷启 `Lost` 回收**：
   - 每个子代理快照落盘至 `<data_dir>/subagents/<agent_id>.json`；
   - 节点重启启动时扫描所有历史快照，将异常残留的 `Running` 态统一回收标记为 **`Lost`**，避免僵尸计数永久占满并发槽位。
3. **异步扇出与广播 Lag 仲裁**：
   - `agent_run(require_result=true)` 立即返回 `required_receipt_id = "subagent:<id>"`，使父 `AgentLoop` 在同批全派发完后进入并发扇出等待（可被 Steer/Cancel 打断）；
   - 监控协程若订阅 `ServerEvent::Terminal` 遭遇 broadcast `Lagged`，自动查 `RunCheckpoint::latest_for_session()` 还原真实终态，绝不假报成功；
   - `SubagentStallMonitor` 监控运行中子代理工具/流活跃时间戳，按退避阶梯向卡顿子代理注入进度自检提醒。
4. **级联停机**：父会话执行 `stop` / `cancel` / `delete` 时，均经 `cancel_subtree()` 递归取消全部后代子代理并清理无改动 Git Worktree。

---

## 二、长期自主目标（`GoalStore`，纯内存 4 态机）

源码：[job_goal_tools.rs](../../core-rs/crates/mio-kernel/src/job_goal_tools.rs) · [actor.rs:644-697](../../core-rs/crates/mio-kernel/src/actor.rs#L644-L697)

- **4 种状态**：`ACTIVE` → `COMPLETED`（`goal_complete`） / `STOPPED`（用户 `stop`/`cancel`） / `EXHAUSTED`（触达 `max_turns`）。
- **自动续跑触发**：每当主回合正常 `COMPLETED`、未 `hard_stopped` 且收件箱 `inbox` 为空时，`SessionActor` 调用 `goals.advance_for_next_turn(sid)`：
  - 先 `turn_count += 1`，再判断 `max_turns > 0 && turn_count >= max_turns` → 若触发则置 `EXHAUSTED` 停止续跑；
  - 否则自动以 `RunSource::Goal`（`user_source = "goal"`）发起下一轮推动目标继续前进。
  - **计数实测细节**：调用 `goal_set` 的当轮计为第 1 轮，故 `max_turns = N` 最多自动续跑 `N - 1` 轮（`max_turns = 0` 表示无硬轮次上限）。`GoalStore` 仅驻留内存，重启后不自动恢复。

---

## 三、自动化任务调度器（`AutomationStore`，7 触发器 + 并发护栏）

源码：[automation.rs](../../core-rs/crates/mio-kernel/src/automation.rs) · [automation_schedule.rs](../../core-rs/crates/mio-kernel/src/automation_schedule.rs)

1. **持久化与系统保护**：
   - 存于 `mio.db` `automation_tasks` + `agent_config(scope='AUTOMATION')` + `automation_round_cursors`；
   - `AutomationKind::System` 任务对用户列表不可见且 API 写删一律返 `403`。
2. **7 种触发器全集与 `ROUNDS` 游标去重**：
   - **时间类 5 种**（`schedule_create` 工具开放这 5 种）：`After`（N 秒后一次）、`At`（绝对时间一次）、`Daily`（`HH:MM`）、`Weekly`（时间 + 周几 `1..=7`）、`Cron`（5 段标准 Cron，支持 IANA/偏移时区与 8 年 DST 前瞻）；
   - **间隔与轮次类 2 种**（仅经 HTTP `/api/v1/automations/*` 创建）：`Every`（周期秒数）、`Rounds`（每对话 N 轮触发——在 `SessionActor::RunFinished` 仅对非 `Schedule` 的 `COMPLETED` 回合原子推进 `automation_round_cursors` 游标防重复触发）。
3. **三种执行形态 (`ExecutionKind`)**：
   - `SessionWake`：唤醒锚点会话执行（附 `binding_overrides` 配置覆盖）；
   - `Inject`：优先走 `enqueue_steer` 注入运行中会话，空闲则唤醒；
   - `Child`：创建独立子会话执行（`dispatched_by_automation = true`）。
4. **并发护栏与宿主机唤醒**：
   - **同 `task_id` 单飞锁 + 全局硬上限 `MAX_CONCURRENT_AUTOMATIONS = 4`**，由 `claim_due_with_guards` + RAII `AutomationRunGuard` 强锁防调度雪崩；
   - 任何增删改/触发后均调用 `sync_next_wakeup()` 将最近下次触发时间戳同步给 `WakeupSchedulerBackend`（Android 挂接系统闹钟）；
   - `cancel_on_job_id` 若关联的后台作业已结束则自动停用该任务不再触发；执行错误缓存按时间裁剪上限 `200` 条。
