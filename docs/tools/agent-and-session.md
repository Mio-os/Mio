> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：子代理与代码编排、会话检索、上下文视图、人工提问、目标清单、定时唤醒、技能揭示与应用配置共 27 件内置工具的参数与执行逻辑

# 子代理、代码编排、会话控制与配置工具（27 件）

本文档覆盖用于 Agent 编排、上下文管理、任务追踪、定时唤醒、技能/工具按需揭示及应用配置的 10 个分组共 27 件内置工具。

相关源码：[agent_tools.rs](../../core-rs/crates/mio-kernel/src/agent_tools.rs) · [code_mode_tool.rs](../../core-rs/crates/mio-kernel/src/code_mode_tool.rs) · [tool_spills.rs](../../core-rs/crates/mio-kernel/src/tool_spills.rs) · [context_view_tools.rs](../../core-rs/crates/mio-kernel/src/context_view_tools.rs) · [interaction.rs](../../core-rs/crates/mio-tools/src/interaction.rs) · [present_tool.rs](../../core-rs/crates/mio-tools/src/present_tool.rs) · [job_goal_tools.rs](../../core-rs/crates/mio-kernel/src/job_goal_tools.rs) · [todo_store.rs](../../core-rs/crates/mio-tools/src/todo_store.rs) · [schedule_tools.rs](../../core-rs/crates/mio-kernel/src/schedule_tools.rs) · [unified_skills.rs](../../core-rs/crates/mio-kernel/src/unified_skills.rs) · [search_tools.rs](../../core-rs/crates/mio-tools/src/search_tools.rs) · [appconfig_tools.rs](../../core-rs/crates/mio-kernel/src/appconfig_tools.rs)

---

## 一、27 件工具元数据总览

本篇 27 件工具均通过外层 `validate_known_args` 拦截未声明顶层参数；其中仅 `agent_list` 与 `session_search` 可进入 `Semaphore(6)` 并发只读批次，其余 25 件均按串行方式执行。

| 分组 | 工具名 | 暴露层 | Access | Occupancy | Lock | 超时 | 内部状态变更与事件广播 |
|---|---|---|---|---|---|---|---|
| `agent` | `agent_run` | `Deferred` | `Change` | `BackgroundCapable` | `None` | `Exempt` | 广播 `SESSIONS` + `BACKGROUND_JOBS` |
| `agent` | `agent_list` | `Deferred` | `Read` | `ForegroundParallel` | `None` | 120s | — |
| `agent` | `agent_send` | `Deferred` | `Change` | `ForegroundExclusive` | `None` | 120s | 触发子会话 Steer 或开启新回合 |
| `agent` | `agent_interrupt` | `Deferred` | `Change` | `ForegroundParallel` *(偏差)* | `None` | 120s | 递归停止子代理树 |
| `agent` | `code_exec` | `Deferred` | `Change` | `ForegroundExclusive` | `None` | 120s | — |
| `session` | `session_search` | `Deferred` | `Read` | `ForegroundParallel` | `None` | 120s | — |
| `session` | `read_tool_output` | `Deferred` | `Read` (`Exclusive`) | `ForegroundExclusive` | `None` | 120s | 豁免二次 Spill，按需自动揭示 |
| `context_view` | `context_manage` | `Deferred` | `Read` (`Exclusive`) | `ForegroundExclusive` | `SessionState` | 120s | 递增 `view.revision` |
| `context_view` | `context_export_file` | `Deferred` | `Write` | `ForegroundExclusive` | `SessionState` *(缺口)* | 120s | 未标 `mutates_workspace`，无失效广播 |
| `interaction` | `ask_user_question` | `Deferred` | `Read` (`Exclusive`) | `ForegroundExclusive` | `None` | 120s | 广播 `InteractionsSnapshot` |
| `interaction` | `present` | `Deferred` | `Change` | `ForegroundExclusive` | `None` | 120s | 追加 `Deliverable` 分片 |
| `goal` | `goal_set` / `goal_complete` | `Deferred` | `Change` / `Write` | `ForegroundExclusive` | `SessionState` | 120s | 广播 `LiveState` |
| `todo` | `todo_write` / `todo_read` | `Core` | `Write` / `Read` | `ForegroundExclusive` | `SessionState` | 120s | 广播 `TodoState` |
| `schedule` | `schedule_{create,list,update,delete}` (4) | `Deferred` | `1R / 3C` | `ForegroundExclusive` | `None` | 120s | 广播 `AUTOMATIONS` 并同步系统唤醒 |
| `skill` | `skill_list` / `skill` | `Entry` | `Read`（`skill` 为 `Exclusive`） | `ForegroundExclusive` | `SessionState` | 120s | 递增 `tool_reveal.revision` |
| `search` | `search_tools` | `Entry` | `Read` (`Exclusive`) | `ForegroundExclusive` | `SessionState` | 120s | 递增 `tool_reveal.revision` |
| `appconfig` | `config_{schema,get,create,patch,delete}` (5) | `Deferred` | `2R / 3C` | `ForegroundExclusive` | `SessionState` | 120s | 按域广播 `CONFIG` / `SESSIONS` / `PROVIDERS` 等 |

---

## 二、子代理与 QuickJS 代码编排（5 件）

### 1. `agent_run`

- **参数**（`#[serde(deny_unknown_fields)]`）：`task*`，`title?`（缺省取 `task` 前 24 字），`model_id?`（缺省继承父会话），`require_result? = false`，`permission_mode?`（`"plan" | "guarded" | "full"`），`isolation?`（`"inherit" | "worktree"`），`max_steps?`（`>= 1`，省略时无步数上限）。
- **深度与并发限额**：校验 `parent_depth < MAX_SUBAGENT_DEPTH (3)`（最多 3 层子代理）；`try_register_running_guarded` 在同一把锁内校验 `MAX_CONCURRENT_SUBAGENTS_PER_PARENT = 12` 与 `MAX_CONCURRENT_SUBAGENTS_PER_TREE = 24`，持久化 `subagents/<agent_id>.json` 并绑定 RAII `SubagentSlotGuard`。
- **Git Worktree 隔离（`isolation="worktree"`）**：校验工作区为存在 `HEAD` 的 Git 仓库，在 `<data_dir>/worktrees/<slug>` 创建分支 `mio/subagent/<slug>`，重写子会话 `workspaceCwd` 并清除 `workenvId`。子代理结束后若无新提交且无未提交改动，自动清理 worktree 与分支；有改动则保留目录并在回执末尾附上 diff 摘要。
- **权限收敛（`narrow_permission`）**：按 `Plan < Guarded < Full` 比较，若请求的 `permission_mode` 宽于父会话，自动钳制到父会话权限级别。
- **异步扇出等待**：工具派发后立即返回 `SUCCEEDED`（不进入 `BACKGROUNDED`）。当 `require_result=true` 时，返回 `required_receipt_id = "subagent:<agent_id>"`，`AgentLoop` 会在同批多个 `agent_run` 全部派发完成后进入 `wait_for_receipt_or_steer` 并发等待所有子代理回执（等待期间可随时响应 Steer 或 Cancel）。子代理达到 `max_steps` 时会禁用工具并执行最后一步纯文本总结。

### 2～4. `agent_list` / `agent_send` / `agent_interrupt`

- **`agent_list`**（无参）：优先读取内存快照并按 `parent_session_id` 过滤前 20 条；仅在内存无匹配记录时回查数据库历史子会话（内存快照全局上限 200 条，存在至少 1 条内存项时不再合并数据库历史项）。
- **`agent_send`**（`agent_id*` [兼容 `child_session_id`]，`message*`，`summary?` [截断为 60 字]）：经 `resolve_owned_subagent` 校验子代理归属当前父会话；子代理运行中时调用 `enqueue_steer` 在步边界注入消息，空闲时调用 `send_chat` 沿原上下文继续运行。注意：唤醒已结束的子代理不会重新挂载原 `monitor` 回执监听，且若此前因无改动已清理 worktree，原工作目录可能已不存在。
- **`agent_interrupt`**（`agent_id*`）：校验归属后调用 `subagents.cancel_one` 与 `kernel.stop_session(&child_id)`，递归停止该子代理及其所有后代子代理。（已知元数据偏差：`descriptors.rs:306` 误写 `"agent_cancel"` 使其 `tool_occupancy` 落为 `ForegroundParallel`，但 `access=Change` 仍保证其串行执行。）

### 5. `code_exec`

- **参数**：`code*`（异步 JS 函数体），`timeout_ms? = 15000`（钳制在 `500..60000`）。
- **沙盒限额**：每次调用创建独立 QuickJS 实例，堆上限 `64 MiB`、栈上限 `256 KiB`、日志最多 `100` 条（单条 `<= 1,000` 字符）、嵌套 `mio.callTool` 最多 `20` 次、禁止递归调用 `code_exec`、最终 JSON 输出截断为 `65,536` 字符（返回后仍走外层 32k L1 Spill）。沙盒内仅暴露 `mio.{callTool,listTools}`、`callTool` 与 `console.{log,warn,error}`，不提供宿主文件或网络 IO。
- **嵌套调用规则与已知限制**：
  - 嵌套工具按“内置 → 插件 → MCP”顺序解析，执行 `validate_known_args`、MCP `Read -> Unknown` 权限提升以及 `check_and_approve`（审批标题带 `[code_exec]` 前缀，不支持记住规则）。
  - 嵌套调用不经过 `ToolBefore` / `ToolAfter` 钩子、不触发嵌套 L1 Spill、不拍摄 Shadow-Git 快照、不广播 `invalidate_scopes`，并会丢弃子工具返回的 `deliverables`、`model_images`、`mcp_app`、`required_receipt_id` 与 `background_job_id`。
  - 已知缺陷（[policy.rs](../../core-rs/crates/mio-tools/src/policy.rs#L129)）：检查 `search_tools` 授权时误用了旧组名 `"tool_search"`（实际组名为 `"search"`），导致按组授权 `"search"` 时 `code_exec` 会拦截经 `search_tools` 揭示的工具；此外可见工具集在 `code_exec` 入口处一次性快照，脚本内部新揭示的工具无法在同一次 `code_exec` 中立即调用。

---

## 三、会话检索、外置输出读取与无损上下文（4 件）

### 6. `session_search`

- **参数**：`query*`，`session_id?`，`limit? = 10`（`1..30`），`in_events? = false`。
- **行为**：`in_events=true` 时扫描当前会话 JSONL 日志尾部 500 条事件；`in_events=false` 时倒序扫描指定会话或全部会话的 `Text`、`Thinking`、`Tool`、`Summary` 分片，每条消息取首个命中片段并截取 140 字。

### 7. `read_tool_output`

- **参数**：`spill_id*`（仅允许 `[A-Za-z0-9_-]`），`offset? = 0`，`limit? = 8000`（`1..20000`），`tail_chars?`（`1..20000`，优先于 `offset`）。
- **行为**：按 Unicode 字符边界分段读取 `<data_dir>/tool_spills/<sid>/<spill_id>.txt`（单会话 32 份、全局 32 MiB LRU，外置触发阈值为 `32,000` 字符）。该工具在 `policy.rs` 中豁免 `localTools` 组开关限制，并在 `tool_exec` 中豁免二次 Spill。

### 8. `context_manage`

- **参数**：`action*: "list" | "hide" | "collapse" | "pin" | "restore" | "read_message"`，`message_ids?`，`message_id?`，`from_message_id?`，`to_message_id?`，`summary?`，`block_index?`，`start_line?`，`end_line?`。
- **行为**：操作内存中的 `ContextViewStore`（进程重启后清空，不修改 SQLite 原始消息记录），每次写操作递增 `view.revision` 以通知 `AgentLoop` 重新投影提示词。`list` 与 `collapse` 作用于 `ChainWindow::prompt_window`（最新摘要之后的消息窗口）；`read_message` 可读取完整时间线内的 `Text` / `Summary` 及 1-based 围栏代码块（```` ``` ````）。
- **已知缺陷**：`project()` 先判断 `collapsed_spans` 再判断 `pinned_ids`（与 `list` 展示顺序相反），因此位于折叠区间内的 `pinned` 消息仍会被折叠；`restore(ids)` 仅匹配折叠区间的首尾消息 ID，传入区间中间的消息 ID 不会展开该区间。

### 9. `context_export_file`

- **参数**：`message_id*`，`target_path*`，`block_index?`，`start_line?`，`end_line?`。
- **行为**：经 `resolve_safe_path` 校验后，将指定消息或代码块直接写入工作区文件（上限 `4 MiB`），无需模型在回复中重新输出长文本。
- **已知元数据缺口**：`descriptors.rs:199` 将其标记为 `mutates_workspace = false`、`Lock = SessionState`、`invalidate_scopes = []`，因此写入前不会触发 Shadow-Git 快照，写入后也不会广播工作区文件刷新事件。

---

## 四、人工交互、长期目标、任务清单与定时唤醒（10 件）

### 10. `ask_user_question`

- **参数**：`questions*: [{ question*, header?, options[], multi_select? }]`（每次 1..=4 题）。
- **行为**：逐题在 `InteractionHub` 挂起 `oneshot` 通道（绑定 `PendingDropGuard`）并广播 `InteractionsSnapshot`。
- **已知边界**：
  1. 实现中保留的扁平单题参数兼容分支未在 `extra_allowed_arg_keys()` 中声明，会被外层 `validate_known_args` 拦截而无法触发；
  2. 外层超时为默认 `120s`，用户超过 2 分钟未作答会触发工具超时；
  3. `access = Read` 使其在无人值守定时任务中不会触发审批快拒，而是等待满 `120s` 后超时。

### 11. `present`

- **参数**：`path*`，`description*`。
- **行为**：`SandboxMode::Strict` 下通过 `resolve_safe_path` 限制在工作区内；`Off` 模式下允许传入 `file://` 或宿主机绝对路径（需满足 `is_file()`），生成 `ChatMessagePart::Deliverable` 交付卡片。注意：Windows 下 `canonicalize()` 返回的 `\\?\` 前缀经归一化后会生成 `file:////?/D:/...` 形式的 URI。

### 12～13. `goal_set` / `goal_complete`

- **参数**：`goal_set` 接收 `text*`、`max_turns? = 0`（`0` 表示不限轮数）；`goal_complete` 接收 `summary?`。
- **行为**：写入内存 `GoalStore`（重启清空）并广播 `LiveState`。当回合正常 `COMPLETED` 且无排队消息时，`SessionActor` 先执行 `turn_count += 1` 再判断 `turn_count >= max_turns`，因此调用 `goal_set` 的当前回合计为第 1 轮，`max_turns = N` 最多自动续跑 `N - 1` 轮（`max_turns = 1` 不会触发续跑）。

### 14～15. `todo_write` / `todo_read`

- **`todo_write`**（`Core`，参数 `items*: [{ content|text*, status?, priority? }]`）：整表替换并原子写入 `<data_dir>/todos/<sid>.json`（传入空数组时删除该文件），同时广播 `TodoState`。注意：`backup.rs` 白名单当前误写为单数 `"todo"`，导出备份时会遗漏 `todos` 目录。
- **`todo_read`**（`Core`，无参）：按需读取磁盘文件并格式化为 `[x]`、`[>]`、`[ ]`、`[-]`、`[!]` 文本列表。

### 16～19. `schedule_create` / `schedule_list` / `schedule_update` / `schedule_delete`

- **触发模型**：固定创建绑定当前会话的 `ExecutionKind::SessionWake` 任务；支持 5 种互斥时间配置：`after_seconds`（`>= 1`）、`at`（晚于当前时间）、`daily`（`HH:MM`）、`weekly`（`{time, weekdays 1..7}`）、`cron`（5 段标准 Cron，向前搜索上限 8 年），不支持 `Every` 与 `Rounds`。
- **默认启停与条件取消**：`schedule_create` 设置 `enabled = !is_recurring`，即一次性任务创建后立即启用，周期任务默认停用（需用户在界面确认开启）；`cancel_on_job_id` 仅适用于一次性任务，到期时若关联后台作业已结束则自动跳过唤醒。
- **已知缺陷**：`schedule_update` 的 Schema 声明了 `cancel_on_job_id`，但 `invoke` 未读取或更新该字段；将已启用的一次性任务修改为周期任务时，若未显式传入 `enabled: false`，任务会继续保持启用状态。

---

## 五、技能揭示、工具搜索与应用配置（8 件）

### 20～21. `skill_list` / `skill`

- **`skill_list`**（`Entry`，参数 `source?: "all" | "local" | "plugin" | "mcp" | "builtin"`，`offset? = 0`，每页固定 16 项）：列出全局、插件、MCP 与内置分组技能（不包含工作区项目级技能）。
- **`skill`**（`Entry`，参数 `name*`，`file? = "SKILL.md"`）：按 6 级顺序解析技能文件：
  1. 内置分组技能（Builtin）；
  2. 远端 SEP-2640 MCP 技能（校验 SHA-256）；
  3. 已启用插件技能（文件上限 `2 MiB`）；
  4. 工作区项目级 `.agents/skills` 或 `skills`（须通过零信任 SHA-256 审批门禁）；
  5. 全局本地技能；
  6. 插件短名兜底匹配。
  加载后自动解析 YAML Frontmatter 中的 `allowed-tools`，在会话授权白名单范围内写入 `ToolRevealRegistry`，同批后续工具调用即可直接命中。

### 22. `search_tools`

- **参数**（`Entry`）：`query*`（自然语言关键词，或 `select:toolA,toolB` 精确批量选择），`limit? = 5`（`1..10`）。
- **检索评分与揭示**：`select:` 精确点名记 100 分；工具名完全相等记 100 分、子串包含记 80 分、命中组名加 60 分、分词命中每词加 10 分（上限 40 分）、无分词命中时回退 CJK 双字二元组匹配每组加 12 分（上限 36 分）。新揭示工具写入后递增 `reveal.revision`，同批内立即刷新 `offered`，并在下一步追加至 `tools[]` 尾部。

### 23～27. `config_schema` / `config_get` / `config_create` / `config_patch` / `config_delete`

- **支持配置域（9 个）**：`global_config`、`session_config`、`selection`、`provider`、`model`、`assistant`、`preset`、`regex`、`regex_group`。
- **安全与一致性约束**：
  - **密钥脱敏**：`config_get` 与 `config_patch` 返回 `provider` 时通过 `mask_provider` 脱敏 `apiKey`（长度 `<= 4` 显示 `"***"`，`> 4` 显示前 4 位加 `"***"`）。
  - **字段白名单**：`config_create` 与 `config_patch` 均通过 `validate_domain_fields` 拒绝未定义字段。
  - **防提权限制**：`config_patch` 禁止修改 `localTools`、`workenvId`、`sandboxMode`、`sandboxNetwork`，且修改 `session_config` 时仅允许操作当前会话 `ctx.session_id`（注：`config_get` 目前未限制跨会话读取 `session_config`）。
  - **内置项保护与广播**：`config_delete` 拒绝删除内置默认助手与内置预设；创建、修改或删除成功后均主动广播对应的 `InvalidateScope`。
