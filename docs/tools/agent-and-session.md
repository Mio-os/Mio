> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：子代理与代码编排（5）、会话检索与外置读（2）、无损上下文（2）、提问与交付（2）、目标与清单（4）、定时唤醒（4）、技能与工具搜索（3）、应用配置（5）共 27 件内置工具的完整逻辑与缺陷边界

# 子代理、代码编排、会话控制与配置工具（27 件）

本篇覆盖控制 Agent 自身运行、上下文、任务编排、定时唤醒、渐进式技能/工具揭示与应用配置的 **10 组 / 27 件内置工具**。

核心源码：[agent_tools.rs](../../core-rs/crates/mio-kernel/src/agent_tools.rs) · [code_mode_tool.rs](../../core-rs/crates/mio-kernel/src/code_mode_tool.rs) · [tool_spills.rs](../../core-rs/crates/mio-kernel/src/tool_spills.rs) · [context_view_tools.rs](../../core-rs/crates/mio-kernel/src/context_view_tools.rs) · [interaction.rs](../../core-rs/crates/mio-tools/src/interaction.rs) · [present_tool.rs](../../core-rs/crates/mio-tools/src/present_tool.rs) · [job_goal_tools.rs](../../core-rs/crates/mio-kernel/src/job_goal_tools.rs) · [todo_store.rs](../../core-rs/crates/mio-tools/src/todo_store.rs) · [schedule_tools.rs](../../core-rs/crates/mio-kernel/src/schedule_tools.rs) · [unified_skills.rs](../../core-rs/crates/mio-kernel/src/unified_skills.rs) · [search_tools.rs](../../core-rs/crates/mio-tools/src/search_tools.rs) · [appconfig_tools.rs](../../core-rs/crates/mio-kernel/src/appconfig_tools.rs)

---

## 一、27 件工具元数据总览表

> 并发共性：本 27 件中**仅 `agent_list` 与 `session_search` 2 件**可进入 `Semaphore(6)` 并发只读批；其余 25 件因权限、显式 `Exclusive`、`ForegroundExclusive` 或 `SessionState` 锁槽均强制串行。全部 27 件均过外层 `validate_known_args` 拒收未声明顶层键。

| 分组 | 工具名 | 暴露层 | Access | Occupancy | Lock | 超时 | 内部事件/广播 |
|---|---|---|---|---|---|---|---|
| `agent` | `agent_run` | Deferred | `Change` | **`BackgroundCapable`** | `None` | **`Exempt`** | 内部发 `SESSIONS` + `BACKGROUND_JOBS` |
| `agent` | `agent_list` | Deferred | `Read` | `ForegroundParallel` | `None` | 120s | — |
| `agent` | `agent_send` | Deferred | `Change` | `ForegroundExclusive` | `None` | 120s | 触发子会话 Steer / 新回合 |
| `agent` | `agent_interrupt` | Deferred | `Change` | `ForegroundParallel` *(Bug)* | `None` | 120s | 级联停止子代理树 |
| `agent` | `code_exec` | Deferred | `Change` | `ForegroundExclusive` | `None` | 120s | — |
| `session` | `session_search` | Deferred | `Read` | `ForegroundParallel` | `None` | 120s | — |
| `session` | `read_tool_output` | Deferred | `Read` (`Exclusive`) | `ForegroundExclusive` | `None` | 120s | 免二次 Spill；自动揭示 |
| `context_view` | `context_manage` | Deferred | `Read` (`Exclusive`) | `ForegroundExclusive` | `SessionState` | 120s | 递增 `view.revision` |
| `context_view` | `context_export_file` | Deferred | `Write` | `ForegroundExclusive` | `SessionState` *(缺口)* | 120s | **缺 `mutates_workspace` 与刷新** |
| `interaction` | `ask_user_question` | Deferred | `Read` (`Exclusive`) | `ForegroundExclusive` | `None` | 120s | 广播 `InteractionsSnapshot` |
| `interaction` | `present` | Deferred | `Change` | `ForegroundExclusive` | `None` | 120s | 追加 `Deliverable` 分片 |
| `goal` | `goal_set` / `goal_complete` | Deferred | `Change` / `Write` | `ForegroundExclusive` | `SessionState` | 120s | 广播 `LiveState` |
| `todo` | `todo_write` / `todo_read` | **Core** | `Write` / `Read` | `ForegroundExclusive` | `SessionState` | 120s | 广播 `TodoState` |
| `schedule` | `schedule_{create,list,update,delete}` (4) | Deferred | `1R / 3C` | `ForegroundExclusive` | `None` | 120s | 广播 `AUTOMATIONS` + 同步 OS 唤醒 |
| `skill` | `skill_list` / `skill` | **Entry** | `Read` (`skill` 显式 `Exclusive`) | `ForegroundExclusive` | `SessionState` | 120s | 递增 `tool_reveal.revision` |
| `search` | `search_tools` | **Entry** | `Read` (`Exclusive`) | `ForegroundExclusive` | `SessionState` | 120s | 递增 `tool_reveal.revision` |
| `appconfig` | `config_{schema,get,create,patch,delete}` (5) | Deferred | `2R / 3C` | `ForegroundExclusive` | `SessionState` | 120s | 按域发 `CONFIG`/`SESSIONS`/`PROVIDERS` 等 |

---

## 二、子代理与 QuickJS 代码编排（5 件）

### 1. `agent_run`（异步派发 + 可选扇出等待）
- **参数**（`#[serde(deny_unknown_fields)]`）：`task*`, `title?`（缺省取 `task` 前 24 字）, `model_id?`（继承父）, `require_result?=false`, `permission_mode?`（严格 `"plan"|"guarded"|"full"`）, `isolation?`（严格 `"inherit"|"worktree"`）, `max_steps?`（`>= 1`，省略无硬步数上限）。
- **完整执行逻辑**：
  1. **深度与单锁并发占位**：校验 `parent_depth < MAX_SUBAGENT_DEPTH (3)`（最多 3 层子代理）；`try_register_running_guarded` 在同一把锁内守 **`MAX_CONCURRENT_SUBAGENTS_PER_PARENT = 12`** 与 **`MAX_CONCURRENT_SUBAGENTS_PER_TREE = 24`**，持久化 `subagents/<agent_id>.json` 并套 RAII `SubagentSlotGuard`。
  2. **Git Worktree 隔离（`isolation="worktree"`）**：校验合法 Git 仓库且存在 `HEAD`，在 `<data_dir>/worktrees/<slug>` 创建分支 `mio/subagent/<slug>`，重写子会话 `workspaceCwd` 并移除 `workenvId`。子代理结束后若无任何提交或工作区改动则自动清理 worktree 与分支；有改动则保留并在回执尾部附 diff 报告。
  3. **权限只收不放（`narrow_permission`）**：`Plan < Guarded < Full`，若子代理请求的权限比父宽则静默钳回父权限，绝不越权提权。
  4. **异步扇出栅栏**：工具本身**秒返回 `SUCCEEDED`**（从不进 `BACKGROUNDED`）；若 `require_result=true`，设置 `required_receipt_id = "subagent:<agent_id>"`，使 `AgentLoop` 在**同批多个 `agent_run` 全部派发完毕后**进入 `wait_for_receipt_or_steer` 并发等待所有子回执（全程可被用户 Steer 或 Cancel 秒打断）。子代理若达 `max_steps` 会禁工具做纯文字软着陆总结。

### 2～4. `agent_list` / `agent_send` / `agent_interrupt`
- **`agent_list`**（无参）：优先返回内存快照（按 `parent_session_id` 过滤前 20 条）；仅当内存为空才回查 DB 历史子会话（注意：内存快照上限 200 条，有 1 条内存项时不再合并历史 DB 项）。
- **`agent_send`**（`agent_id*` [兼容 `child_session_id`], `message*`, `summary?` [截 60 字]）：先经 `resolve_owned_subagent` 强校验归属当前父会话；子代理运行中走 `enqueue_steer` 步边界插话，空闲则走 `send_chat` 沿原上下文续跑（注意：对已结束子代理续跑不会重启原 `monitor` 回执监听，且若无改动的 worktree 已被清理可能路径失效）。
- **`agent_interrupt`**（`agent_id*`）：校验归属 → `subagents.cancel_one` → `kernel.stop_session(&child_id)` 递归级联停掉全部孙代子代理。*(已知 Bug：`descriptors.rs:306` 误写 `"agent_cancel"` 导致其 `tool_occupancy` 落为 `ForegroundParallel`，但 `access=Change` 仍使其实际串行。)*

### 5. `code_exec`（QuickJS 临时沙盒编排）
- **参数**：`code*`（async 函数体）, `timeout_ms?=15000`（clamp `500..60000`）。
- **沙盒硬限额**：单次新建洁净 QuickJS 隔离体，堆 **`64 MiB`**、栈 **`256 KiB`**、日志 ≤ `100` 条（每条 ≤ `1,000` 字）、嵌套 `mio.callTool` 硬上限 **`20` 次**、禁止递归调 `code_exec`、最终 JSON 输出硬截断 **`65,536` 字符**（外层再经 32k Spill）。仅暴露 `mio.{callTool,listTools}`、`callTool` 与 `console.{log,warn,error}`，零宿主 IO。
- **嵌套调用重要边界与 2 处真实缺陷**：
  1. 嵌套调用按「内置 → 插件 → MCP」解析，执行 `validate_known_args`、MCP `Read → Unknown` 提权和 `check_and_approve`（前缀 `[code_exec]`，不支持记住模式）；
  2. **刻意/现存绕过清单**：嵌套调用**不经过** `ToolBefore`/`ToolAfter` 钩子、**不经过**嵌套 L1 Spill、**不触发** Shadow-Git 快照、**不广播** `invalidate_scopes`，且**丢弃** `deliverables`/`model_images`/`mcp_app`/`required_receipt_id`/`background_job_id`；
  3. **已确认缺陷（[policy.rs:129](../../core-rs/crates/mio-tools/src/policy.rs#L129)）**：判断 `search_tools` 授权时写错了旧组名 `"tool_search"` 而非 `"search"`，导致按组 `"search"` 授权时 `code_exec` 会拦截经 `search_tools` 揭示的工具；且策略在入口快照，脚本内揭示的新工具无法在同一次脚本里立即可调。

---

## 三、会话检索、外置输出回查与无损上下文（4 件）

### 6. `session_search`
- **参数**：`query*`, `session_id?`, `limit?=10 (1..30)`, `in_events?=false`。
- **逻辑**：`in_events=true` 扫当前会话 JSONL 尾 500 条事件；`in_events=false` 倒序扫指定会话或**全部会话**的 `Text`/`Thinking`/`Tool`/`Summary` 分片（单条取首个命中截取 140 字）。

### 7. `read_tool_output`
- **参数**：`spill_id*`（`[A-Za-z0-9_-]` 防穿越）, `offset?=0`, `limit?=8000 (1..20000)`, `tail_chars? (1..20000，优先)`.
- **逻辑**：按 Unicode 字符边界分段读取 `<data_dir>/tool_spills/<sid>/<spill_id>.txt`（单会话 32 份 / 全局 32 MiB 磁盘 LRU；触发阈值 **`32,000` 字符**）。被 `policy.rs` 豁免 `localTools` 限制，被 `tool_exec` 豁免二次外置。

### 8～9. `context_manage` & `context_export_file`
- **`context_manage`**（`action*: list|hide|collapse|pin|restore|read_message`, `message_ids?`, `message_id?`, `from_message_id?`, `to_message_id?`, `summary?`, `block_index?`, `start_line?`, `end_line?`）：
  - 操作纯内存 **`ContextViewStore`**（**重启丢失，绝不改写 SQLite 原始消息**），每次写操作递增 `view.revision` 通知 `AgentLoop` 重拼提示词；
  - `list`/`collapse` 作用于 `ChainWindow::prompt_window`（最新摘要之后）；`read_message` 读取全量时间线的 `Text`/`Summary` 与 1-based ```` ``` ```` 代码块；
  - **已知小缺陷**：`project()` 先判 `collapsed_spans` 再判 `pinned_ids`，与 `list` 相反，导致落在折叠区间内的 `pinned` 消息会被实际折叠；`restore(ids)` 仅匹配折叠段首尾端，传中间消息 ID 不会展开。
- **`context_export_file`**（`message_id*`, `target_path*`, `block_index?`, `start_line?`, `end_line?`）：
  - 经 `resolve_safe_path` 把指定消息/代码块零重吐直接写入工作区（上限 **`4 MiB`**），避免模型重新吐一遍长代码。
  - **已知元数据缺口**：`descriptors.rs:199` 标为 `mutates_workspace = false`、`Lock = SessionState`、`invalidate_scopes = []`，故跳过 Shadow-Git 快照且不广播工作区刷新。

---

## 四、人工交互、长期目标、任务清单与定时唤醒（10 件）

### 10～11. `ask_user_question` & `present`
- **`ask_user_question`**（`questions*: [{ question*, header?, options[], multi_select? }]`，1..=4 题）：
  - 逐题在 `InteractionHub` 挂起 `oneshot` + `PendingDropGuard` + 广播 `InteractionsSnapshot`。
  - **已知 3 处边界**：① 代码里的扁平单题参数兼容分支因未覆写 `extra_allowed_arg_keys()` 被外层 `validate_known_args` 挡成死代码；② 外层超时为默认 `120s`（用户思考超 2 分钟会被超时中止）；③ `access=Read` 导致无人值守定时任务不会快拒而是硬等 120s。
- **`present`**（`path*`, `description*`）：
  - `SandboxMode::Strict` 下严锁 `resolve_safe_path`；`Off` 模式下允许 `file://` 或绝对路径（需 `is_file()`）；生成 `ChatMessagePart::Deliverable` 交付卡。*(注意：Windows `canonicalize()` 产生的 `\\?\` 前缀经归一化会生成 `file:////?/D:/...` URI。)*

### 12～13. `goal_set` & `goal_complete`
- **`goal_set`**（`text*`, `max_turns?=0` [0=无上限]）& **`goal_complete`**（`summary?`）：
  - 写入纯内存 `GoalStore`（重启丢失）并广播 `LiveState`；
  - **自动续跑计数规则**：当回合正常 `COMPLETED` 且无队列项时，`SessionActor` 先 `turn_count += 1` 再检查 `turn_count >= max_turns`——因此**设定 `goal_set` 当轮计第 1 轮，`max_turns = N` 最多自动续跑 `N - 1` 轮**（`max_turns = 1` 实际不续跑）。

### 14～15. `todo_write` & `todo_read`（`Core` 首轮直出）
- **`todo_write`**（`items*: [{ content|text*, status?, priority? }]`）：整表替换并原子写入 `<data_dir>/todos/<sid>.json`（空数组删文件）+ 广播 `TodoState`（注意：`backup.rs` 当前白名单误写单数 `"todo"`，备份会漏掉此目录）。
- **`todo_read`**（无参）：懒加载磁盘并渲染 `[x]`/`[>]`/`[ ]`/`[-]`/`[!]`。

### 16～19. `schedule_create` / `schedule_list` / `schedule_update` / `schedule_delete`
- 全部锚定当前会话的 `ExecutionKind::SessionWake`；仅支持 **5 种互斥时机**：`after_seconds`（≥1）、`at`（>now）、`daily`（`HH:MM`）、`weekly`（`{time, weekdays 1..7}`）、`cron`（5 段标准 Cron，8 年地平线）——**不支持 `Every` 与 `Rounds`**。
- **周期任务默认停用**：`schedule_create` 设 `enabled = !is_recurring`（一次性立刻启用，周期任务默认停用防无人值守滥用）；`cancel_on_job_id` 仅限一次性任务，到期若目标后台作业已结束则自动取消触发。
- **已知缺陷**：`schedule_update` Schema 声明了 `cancel_on_job_id` 但 `invoke` 未读取/修改它，且把一次性任务改为周期任务时若未显式传 `enabled: false` 会保持启用态。

---

## 五、渐进式技能、工具搜索与应用配置（8 件）

### 20～21. `skill_list` & `skill`（`Entry` 永不延迟）
- **`skill_list`**（`source?: all|local|plugin|mcp|builtin`, `offset?=0`，固定每页 16 项）：汇总全局、插件、MCP 与内置组技能（不含工作区项目级技能）。
- **`skill`**（`name*`, `file?="SKILL.md"`）：6 级解析链（Builtin 组 → 远端 SEP-2640 MCP 技能[带 SHA-256 校验] → 已启用插件技能[≤2 MiB] → **工作区项目级 `.agents/skills`/`skills` 零信任 SHA-256 门禁** → 全局技能 → 插件简称兜底）；解析 YAML Frontmatter `allowed-tools` 并按会话授权白名单揭示入 `ToolRevealRegistry`（同批立即生效！）。

### 22. `search_tools`（`Entry` 永不延迟）
- **参数**：`query*`（关键词或精确批量 `select:toolA,toolB`）, `limit?=5 (1..10)`。
- **打分与揭示**：`select:` 100 分；名称全等 100、包含 80、组名 +60、分词命中 +10×N（≤40）、无分词命中时回退 CJK 双字二元组 +12×N（≤36）。新增揭示工具后递增 `reveal.revision`，**同批内立刻重算 `offered`**，下步尾追入 `tools[]` 保护 KV-Cache。

### 23～27. `config_schema` / `config_get` / `config_create` / `config_patch` / `config_delete`
- 覆盖 **9 个配置域**：`global_config`、`session_config`、`selection`、`provider`、`model`、`assistant`、`preset`、`regex`、`regex_group`。
- **强安全守卫**：
  1. `config_get` / `config_patch` 返回 `provider` 时强制 `mask_provider` 脱敏 `apiKey`（≤4 字→`"***"`，>4 字→前 4 字+`"***"`）；
  2. `config_create` / `config_patch` 全量走 `validate_domain_fields` 白名单，拒收幻觉字段；
  3. **`config_patch` 防提权硬拦截**：禁止修改 `localTools`、`workenvId`、`sandboxMode`、`sandboxNetwork`，且 **`session_config` 禁止跨会话修改**（仅允许改 `ctx.session_id`；注：`config_get` 暂未拦截跨会话读）；
  4. `config_delete` 保护内置默认助手与内置预设不可删除，并在删除/创建/更新后主动发射对应 `InvalidateScope`。
