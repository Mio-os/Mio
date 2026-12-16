# Agent 运行限制、上下文漏斗与物理安全底座契约

> **状态**：CANONICAL · **最后核对**：2026-12-16 · **覆盖范围**：Rust / JVM / Android / Desktop

本规范是 Mio 全仓 Agent 限制与护栏策略的**唯一权威真相源**。设计遵循三项第一性原则，吸收业界实践（Claude Code、Codex CLI、OpenCode、Gemini CLI）与学术实证研究（Chroma *Context Rot*、NVIDIA *RULER*、*NoLiMa*、JetBrains Research NeurIPS *The Complexity Trap*、Manus *Context Engineering*）：

1. **不限正常干活的总量，只限原地打转与单机物理红线**——拔除「拍脑袋假上限」，绝不用把 64 改 120 敷衍了事；
2. **可逆外置优先、先遮蔽后摘要、严格保 KV-Cache**——能落盘回读或软着陆，绝不粗暴报错强杀；
3. **一份真相、双核共守**——凡调整以下任一限值，必须同提交更新本文件并通过 `docGate`。

---

## 1. 底层彻底取消的「非物理限制」（Unbounded by Design）

| 能力项 | 设计口径 | 撞线 / 终止机制 | 权威源码落点 |
|---|---|---|---|
| **主循环最大步数** | 默认 `None`（**无硬上限**）；仅调用方显式指定可选 `max_steps` 时生效 | 自然终止（模型不再调用工具）/ 死循环熔断 / 用户中断；显式指定 `max_steps` 到达最后一步时**软着陆**（保留 `tools` 列表并通过各协议 `tool_choice: none` / `functionCallingConfig.mode = "NONE"` 禁调工具，保护 KV-Cache 且兼容 Claude 历史 `tool_use` 校验，双核统一返回 `steps = limit`） | [loop_runner.rs](../../core-rs/crates/mio-agent/src/loop_runner.rs) · [AgentLoop.kt](../../core/agent/src/main/java/com/mine/mio/core/agent/AgentLoop.kt) |
| **子代理最大步数** | 默认 `None`（**无硬上限**）；允许 `agent_run` 传任意正整数 `max_steps`（取消 1–64 死锁） | 同主循环：自然收尾 / 死循环熔断 / 可选上限软着陆 | [agent_tools.rs](../../core-rs/crates/mio-kernel/src/agent_tools.rs) · [AgentRunTool.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/local/AgentRunTool.kt) |
| **长期目标（`Goal.max_turns`）** | 默认无硬上限（`0` / `None` = 持续推演至达成）；可选设正整数（取消 1–20 硬封顶） | 目标完成标记 / 死循环熔断 / 用户停止 / 可选轮次软停 | [job_goal_tools.rs](../../core-rs/crates/mio-kernel/src/job_goal_tools.rs) · [GoalTools.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/local/GoalTools.kt) |
| **健康构建与流式推理总时长** | **无总时长硬上限** | Shell 前台默认等 **30s**（可调 `1..300s`），超时**自动无缝转后台**不杀健康进程；LLM 仅测真实活性（首字节 **180s**、流空闲 **180s**，瞬时错误重试 **5** 次，Claude 兜底 `max_tokens = 16384`）；MCP 普通调用 **120s**、长任务 **300s** | [shell_tools.rs](../../core-rs/crates/mio-tools/src/shell_tools.rs) · [retry.rs](../../core-rs/crates/mio-llm/src/retry.rs) · [mcp_runtime.rs](../../core-rs/crates/mio-kernel/src/mcp_runtime.rs) |

---

## 2. 动态三层上下文漏斗（默认 162K 窗口 · 50% 预压 · 75% 硬压）

依据 *The Complexity Trap*（84% 上下文为工具输出；先观察遮蔽再摘要更省更准）与 *Manus*（KV-Cache 要求平时严格 Append-Only），Mio 收口为统一动态三层漏斗——**绝不硬编码截断用户已配置的模型上下文窗口**：未填写模型窗口时默认按 `162K` 计算，填写/选择真实模型窗口（如 `128K`/`200K`/`400K`/`1M`）后直接跟随该真实窗口动态缩放，且 `compressPrecompactPercent`（默认 `50%`）与 `compressTriggerPercent`（默认 `75%`）均可在配置页随时动态调整或设为 `0` 关闭：

| 层级 | 名称与定位 | 默认参数与触发条件 | 行为与不变量 | 权威源码落点 |
|---|---|---|---|---|
| **L1** | **唯一入场外置膜（Offloading Membrane）** | 工具输出 `> 32,000` 字符触发落盘；内联留 **8,000 头 + 16,000 尾**（尾多头少保报错）；`read_tool_output` 单次默认 `8,000`、上限 `20,000`；`workenv_read_file` 默认分页 **400** 行、单行截断 **4,000** 字符 | 所有工具（含 `code_exec` 嵌套调用与错误输出）统一走此唯一关卡，取消各工具随意小截断；落盘目录受磁盘 LRU 约束（**32 份/会话、32 MiB 全局**），超限自动清理最旧文件 | [tool_spills.rs](../../core-rs/crates/mio-kernel/src/tool_spills.rs) · [workenv_files.rs](../../core-rs/crates/mio-tools/src/workenv_files.rs) · [ToolOutputSpillHook.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/ToolOutputSpillHook.kt) |
| **L2** | **批量观察遮蔽（Batch Observation Masking，对应「预压缩」）** | 窗口 = 模型配置的真实 `contextTokens`（未手填时双核与前端统一默认 **`162,000`**，绝不硬编码截断）；默认在窗口 **50%**（`compressPrecompactPercent`，可动态调整 `0` 关闭 / `30–90%`）触发 | 平时严格 **Append-Only** 绝不逐微步改写历史（彻底移除步内逐次裁剪 `prune_step_tool_messages`）；跨过 L2 线后**一次性批量遮蔽**早期非置顶工具原始输出（保留最近 **8** 条消息原文及全部推理/动作），遮蔽后立即从预算扣减真实释放量再判 L3，零 LLM 成本，KV-Cache 仅重建一次（双核对齐） | [compressor.rs](../../core-rs/crates/mio-kernel/src/compressor.rs) · [runner/target.rs](../../core-rs/crates/mio-kernel/src/runner/target.rs) · [ContextBudgetImpl.kt](../../core/agent/src/main/java/com/mine/mio/core/agent/orchestrate/ContextBudgetImpl.kt) |
| **L3** | **动态触顶 LLM 摘要（Compaction，对应「硬压缩 / 触顶压缩」）** | 经 L2 遮蔽后仍超过 `model_window × compressTriggerPercent`（默认 **75%**，可动态调整 `0` 关闭 / `50–95%`）触发；摘要超时 **120s**、单片 **256** 条、保留最近 **30%** | 仅作 L2 兜底；双核均支持同模型内联 KV 复用摘要与**按会话连续失败 3 次熔断器**防止无限重试压缩（JVM `ToolLoopCompactor` 步间压缩同步跟随动态 `compressTriggerPercent`）；同步执行**历史旧图滞回批量逐出**（Rust：历史图 `<= 10` 张期间前缀零变异保 KV-Cache，超 `10` 张一次性批量回落至保留最近 `4` 张，当前轮图片 100% 保留） | [compressor.rs](../../core-rs/crates/mio-kernel/src/compressor.rs) · [mio-llm/src/util.rs](../../core-rs/crates/mio-llm/src/util.rs) · [CompactionBreaker.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/task/CompactionBreaker.kt) |

---

## 3. 极简物理安全底座（双核共守红线）

仅保留真正防止 OOM、写爆磁盘、指数级派发与安全绕过的物理红线：

| 类别 | 护栏项 | 统一标准值 | 撞线行为 | 权威源码落点 |
|---|---|---|---|---|
| **防跑飞** | 死循环熔断（`DoomLoop`） | 滑窗 `8`；连续 `3` 次同错/零进展或 `2` 周期 A↔B 震荡 | 第 1 次注入纠偏提醒，第 2 次终止回合（`DoomLoopTripped`） | [doom_loop.rs](../../core-rs/crates/mio-agent/src/doom_loop.rs) |
| **防爆炸** | 子代理嵌套与并发 | 最大深度 **3** 层（双核对齐）；每父会话最大并发 **12** 个、每根会话树总并发 **24** 个；`require_result` 支持异步并行扇出 + `SubagentStallMonitor` + `Lagged` 快照复查 | 拒绝越界/超并发派发并提示等待空位；派发提交失败由 `SubagentSlotGuard` / `WorktreeGuard` RAII（JVM `try/finally`）自动回滚槽位与 Worktree；永不因广播丢失死等 | [subagent.rs](../../core-rs/crates/mio-kernel/src/subagent.rs) · [kernel_subagent_ops.rs](../../core-rs/crates/mio-kernel/src/kernel_subagent_ops.rs) · [SubagentTurnRunner.kt](../../core/agent/src/main/java/com/mine/mio/core/agent/orchestrate/SubagentTurnRunner.kt) |
| **防重入** | 自动化并发与历史 | 同任务单飞互斥；全局最大并发 **4** 个；每任务保留最近 **200** 条记录；`AutomationKind::System` 禁编辑删除 | 运行中跳过重叠触发；超并发顺延至下一调度拍 | [automation.rs](../../core-rs/crates/mio-kernel/src/automation.rs) · [kernel_ops.rs](../../core-rs/crates/mio-kernel/src/kernel_ops.rs) |
| **防堆爆** | 进程、作业与排队队列 | 双核统一 `SessionInbox` 上限 **64** 条；后台运行进程 **16/会话、32/全局**、保留 **30** 条已完成记录；Rust 日志环 **4 MiB**；JVM `AgentKernelOps`/`FileKernelStore` 终态封顶 **500**、媒体/MCP 后台终态封顶 **100–200** | 超上限拒绝入队/启动或按 LRU 裁剪旧终态，严禁无界增长 | [inbox.rs](../../core-rs/crates/mio-agent/src/inbox.rs) · [process.rs](../../core-rs/crates/mio-tools/src/process.rs) · [SessionInbox.kt](../../core/agent/src/main/java/com/mine/mio/core/agent/SessionInbox.kt) · [ProcessSessionManager.kt](../../core/workenv/src/main/java/com/mine/mio/core/workenv/process/ProcessSessionManager.kt) |
| **防注爆** | 规范与记忆注入预算 | 项目规范（`AGENTS.md`/`CLAUDE.md`）**48 KiB**；单记忆文件 **48 KiB**；常驻（Pinned）记忆总预算 **48 KiB**（双核均按 UTF-8 字节截断） | 超预算按排序截断并附 `memory_read` 索引提示，不静默撑爆系统提示 | [runner/target.rs](../../core-rs/crates/mio-kernel/src/runner/target.rs) · [memory_format.rs](../../core-rs/crates/mio-knowledge/src/memory_format.rs) · [MemoryPoolBuilder.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/memory/MemoryPoolBuilder.kt) |
| **防 OOM** | 文件 / 搜索 / 下载 / 插件 / 浏览器 / 备份 | 写/改/补丁单文件 **2 MiB**；Grep 跳过 `> 16 MiB` 单文件且单行截 **500** 字；`web_grab` 下载上限 **10 MiB**；QuickJS **64 MiB 堆 / 256 KiB 栈**；插件 KV **512 KiB**、WS **4 连接**、HTTP 文本 **2 MiB**（JVM **16 MiB**）/ `base64` 二进制 **10 MiB**；`browser_eval` **16,000** 字符、`browser_wait` **15s**、双核浏览器最大 **12** 标签页；常规 HTTP 请求体 **64 MiB**、流式 ZIP v3 备份导入 **1 GiB**（64 KiB 分块流式读写） | 显式拒绝或安全截断，严禁无界缓冲 | [workenv_files.rs](../../core-rs/crates/mio-tools/src/workenv_files.rs) · [search.rs](../../core-rs/crates/mio-tools/src/search.rs) · [web_grab.rs](../../core-rs/crates/mio-tools/src/web_grab.rs) · [host_bridge.rs](../../core-rs/crates/mio-plugin/src/host_bridge.rs) · [ops.rs](../../core-rs/crates/mio-server/src/routes/ops.rs) |
| **防盘爆** | 磁盘 LRU 留存 | Spill **32 份/会话、32 MiB 全局**；Shadow-Git 单文件 **5 MiB**、**30** 快照；截屏前后台统一保留 **16** 张；JSONL 单段 **16 MiB** 最多留 **5** 段 | 自动按时间淘汰最旧文件 | [tool_spills.rs](../../core-rs/crates/mio-kernel/src/tool_spills.rs) · [checkpoint.rs](../../core-rs/crates/mio-tools/src/checkpoint.rs) · [screenshot.rs](../../core-rs/platforms/windows/src/screenshot.rs) · [jsonl_log.rs](../../core-rs/crates/mio-session/src/jsonl_log.rs) |
| **防逃逸** | 鉴权与工作区钩子 | 登录失败 **5** 次指数锁定 `60→900s`；`.mio/hooks.json` 超时上限 **120s** 且**超时必立刻强杀进程**再按 `onError` 裁决 | 返回 `429`；绝不把超时钩子遗留在后台或默认放行 | [web_auth.rs](../../core-rs/crates/mio-server/src/web_auth.rs) · [workspace_hooks.rs](../../core-rs/crates/mio-kernel/src/workspace_hooks.rs) |
