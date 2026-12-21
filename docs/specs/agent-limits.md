# Agent 运行限制、上下文漏斗与物理安全底座契约

> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：Rust 真核 / Android & Desktop 外壳

本规范是 Mio 全仓 Agent 限制与护栏策略的**唯一权威真相源**，其中核心 14 项常量由 [contracts.json](contracts.json) 与 `contractGate` 三端机械锁死：

1. **不限正常干活的总量，只限原地打转与单机物理红线**；
2. **可逆外置优先、先遮蔽后摘要、严格保 KV-Cache**；
3. **一份真相、单核共守**——改动任一限值必须同步本文件与 `contracts.json`。

---

## 1. 底层彻底取消的「非物理限制」（Unbounded by Design）

| 能力项 | 设计口径 | 撞线 / 终止机制 | 权威源码落点 |
|---|---|---|---|
| **主循环与子代理最大步数** | 默认 `None`（**无硬上限**）；仅调用方显式指定正整数 `max_steps` 时生效 | 自然终止 / 死循环熔断 / 用户中断；指定 `max_steps` 到达末步时保留 `tools[]` 通过协议 `tool_choice: none` 软着陆 | [loop_runner.rs](../../core-rs/crates/mio-agent/src/loop_runner.rs) · [agent_tools.rs](../../core-rs/crates/mio-kernel/src/agent_tools.rs) |
| **长期目标（`Goal.max_turns`）** | 默认 `0`（无硬上限）；设正整数 `N` 时最多自动续跑 `N - 1` 轮（设定当轮计第 1 轮） | 目标完成 / 死循环熔断 / 用户停止 / 达轮次置 `EXHAUSTED` | [job_goal_tools.rs](../../core-rs/crates/mio-kernel/src/job_goal_tools.rs) |
| **健康构建与流式推理总时长** | **无总时长硬上限** | Shell 前台默认等 **30s**（可调 `1..300s`），超时无缝转后台不杀健康进程；LLM 仅测真实活性（首字节 **180s**、流空闲 **180s**，重试 **5** 次，Claude 兜底 `max_tokens = 16384`）；MCP 普通 **120s**、长任务 **300s** | [shell_tools.rs](../../core-rs/crates/mio-tools/src/shell_tools.rs) · [retry.rs](../../core-rs/crates/mio-llm/src/retry.rs) · [mcp_runtime.rs](../../core-rs/crates/mio-kernel/src/mcp_runtime.rs) |

---

## 2. 动态三层上下文漏斗（默认 162K 窗口 · 50% 预压 · 75% 硬压）

| 层级 | 默认参数与触发条件 | 行为与不变量 | 权威源码落点 |
|---|---|---|---|
| **L1 唯一入场外置膜** | 工具输出 **`> 32,000`** 字符触发落盘；内联留 **8,000 头 + 16,000 尾**；`read_tool_output` 默认 `8,000`、上限 `20,000`；`workenv_read_file` 默认 **400** 行、单行 **4,000** 字 / `64 KiB` 缓冲 / `512 KiB` 单次输出 | 覆盖工具批出口（注意：当前 `code_exec` 嵌套内部调用绕过 L1，仅外层 64 KiB 截断后再过 L1）；目录 LRU **32 份/会话、32 MiB 全局** | [tool_spills.rs](../../core-rs/crates/mio-kernel/src/tool_spills.rs) · [workenv_files.rs](../../core-rs/crates/mio-tools/src/workenv_files.rs) |
| **L2 批量观察遮蔽（预压缩）** | 未填模型窗口时统一默认 **`162,000`**；默认在窗口 **50%**（`compressPrecompactPercent`）且累积大工具输出达 **`16,000`** 字符滞回线时触发 | 平时严格 Append-Only；跨线后一次性遮蔽早期非置顶大工具输出（保护最近 **8** 条消息）至纯内存 `ContextViewStore`，零 LLM 成本 | [compressor.rs](../../core-rs/crates/mio-kernel/src/compressor.rs) · [context_view_tools.rs](../../core-rs/crates/mio-kernel/src/context_view_tools.rs) |
| **L3 动态触顶 LLM 摘要（硬压缩）** | 经 L2 扣减后仍超窗口 **75%**（`compressTriggerPercent`）触发；摘要超时 **120s**、保留最近 **30%** | 支持行内 KV 复用摘要与**连续失败 3 次熔断器**；同步执行历史旧图滞回逐出（`<= 10` 张零变异，超 `10` 张批量回落留最近 `4` 张） | [compressor.rs](../../core-rs/crates/mio-kernel/src/compressor.rs) · [media_resolve.rs](../../core-rs/crates/mio-kernel/src/media_resolve.rs) |

---

## 3. 全仓物理安全底座（完整硬上限总表）

| 类别 | 护栏项 | 真实代码上限值 | 权威源码落点 |
|---|---|---|---|
| **防跑飞** | 死循环熔断 (`DoomLoop`) | 滑窗 **8** 步；连错/零进展 **3** 次或 **2** 轮 A↔B 振荡（1 次 `Nudge` → 2 次 `Break`） | [doom_loop.rs](../../core-rs/crates/mio-agent/src/doom_loop.rs) |
| **防爆炸** | 子代理树 & 自动化 | 子代理最大深度 **3** 层、单父并发 **12**、整树并发 **24**、终态快照 **200**；自动化全局并发 **4**、单飞互斥、历史错 **200**、`round_auto_tx` **256** | [subagent.rs](../../core-rs/crates/mio-kernel/src/subagent.rs) · [automation.rs](../../core-rs/crates/mio-kernel/src/automation.rs) |
| **工具与揭示** | `ToolReveal` / `code_exec` / 批并发 / 超时 | 揭示池 **512 会话 × 256 工具**；并发只读 `Semaphore(6)`；外层超时 Default **120s** / LongWait **330s** / 取消宽限 **3s**；`code_exec` 堆 **64 MiB** / 栈 **256 KiB** / 嵌套调用 **20 次** / 超时 **500..60,000ms** / 输出 **64 KiB** / 日志 **100 条×1000 字** | [reveal.rs](../../core-rs/crates/mio-tools/src/reveal.rs) · [tool_exec.rs](../../core-rs/crates/mio-kernel/src/runner/tool_exec.rs) · [code_mode_tool.rs](../../core-rs/crates/mio-kernel/src/code_mode_tool.rs) |
| **工作区与搜索** | 文件 / Glob / Grep / 导出 | `list_files` **500** 条；写/改/补丁单文件 **2 MiB**；`context_export_file` **4 MiB**；`glob` 遍历 **200k** 文件 / **50k** 命中；`grep` 跳过 `> 16 MiB`、正则编译 **1 MiB**、模式 **2 KiB**、单行 **500** 字、收集上限 **1,000** | [workenv_files.rs](../../core-rs/crates/mio-tools/src/workenv_files.rs) · [search.rs](../../core-rs/crates/mio-tools/src/search.rs) · [context_view_tools.rs](../../core-rs/crates/mio-kernel/src/context_view_tools.rs) |
| **提示词与宏** | 宏 / 正则 / 记忆 / 知识库 | 宏展开 **2 MiB**、变量 **512 条 / 256 KiB**；显示正则 `backtrack_limit = 100,000` / `4 MiB`；项目规范 **48 KiB**、单记忆 **48 KiB**、常驻记忆注入总预算 **48 KiB**；DOCX XML **32 MiB**、FTS5 查询 **64 词项** | [macro_engine.rs](../../core-rs/crates/mio-prompt/src/macro_engine.rs) · [regex_engine.rs](../../core-rs/crates/mio-prompt/src/regex_engine.rs) · [memory_format.rs](../../core-rs/crates/mio-knowledge/src/memory_format.rs) · [docx.rs](../../core-rs/crates/mio-knowledge/src/docx.rs) |
| **MCP 与插件** | 传输 / 卡片 / ZIP / 沙盒 | MCP 单消息 **16 MiB**、分页 **50 页**、McpApp HTML **128 KiB**；Plugin ZIP **32 MiB** / **1000 项** / 解压 **64 MiB**、QuickJS **64 MiB 堆 / 256 KiB 栈** / 缓存 **6 Isolate**、Daemon 事件队列 **512**、KV **512 KiB**、WS **4 连接** | [mcp_transport.rs](../../core-rs/crates/mio-tools/src/mcp_transport.rs) · [quickjs_engine.rs](../../core-rs/crates/mio-plugin/src/quickjs_engine.rs) · [store.rs](../../core-rs/crates/mio-plugin/src/store.rs) |
| **进程与队列** | 内存表与缓冲 | `SessionInbox` **64** 条；Shell 进程 **16/会话、32/全局**、历史 **30 条**、`OutputBuffer` **4 MiB**；终态 Run **256**；网络日志环 **128** 槽（体 **256 KiB**）；消息外置 Blob 阈值 **128 KiB** | [inbox.rs](../../core-rs/crates/mio-agent/src/inbox.rs) · [process.rs](../../core-rs/crates/mio-tools/src/process.rs) · [blob_store.rs](../../core-rs/crates/mio-db/src/blob_store.rs) |
| **媒体 / 浏览器 / 备份 / 鉴权** | 网络、UI 与安全 | `web_grab` **10 MiB** / 6 跳；媒体上传 **32 MiB** / 头像 **10 MiB** / 视频下载 **128 MiB** / ComfyUI 单任务 **16 图 × 20 MiB**；浏览器 **12** 标签 / `eval` **16,000** 字 / `wait` **15s**；Windows 剪贴板 **8 MiB**；常规 HTTP **64 MiB** / 备份导入 **1 GiB**；JSONL **16 MiB × 5 段**；Shadow-Git **5 MiB / 30 快照**；WebAuth **256 全局 / 16 单端**、连错 **5** 次锁 `60→900s`；`.mio/hooks.json` **512 KiB** / 超时 **120s** / 载荷 **16 KiB** | [web_grab.rs](../../core-rs/crates/mio-tools/src/web_grab.rs) · [web_auth.rs](../../core-rs/crates/mio-server/src/web_auth.rs) · [workspace_hooks.rs](../../core-rs/crates/mio-kernel/src/workspace_hooks.rs) · [ops_backup.rs](../../core-rs/crates/mio-server/src/routes/ops_backup.rs) |
