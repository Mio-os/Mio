# Agent 运行限制与上下文压缩契约

> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：Rust 核心与客户端共享的运行限值、三层上下文漏斗与资源保护边界

核心跨端限值集中在 [contracts.json](contracts.json) 的 `agentLimits` 段，由 `contractGate` 校验三端源码一致。设计原则只有三条：

1. **不限制正常长任务的总工作量**，只拦截死循环与单机内存/磁盘越界；
2. **大输出优先可逆外置**，先遮蔽早期大块观察结果、触顶再调模型做摘要，保护前缀 KV-Cache；
3. 修改限值时同步更新 `contracts.json` 与对应源码常量。

---

## 1. 默认不设硬上限的维度

| 项目 | 默认行为 | 终止或切换机制 | 源码位置 |
|---|---|---|---|
| **主循环与子代理步数** | 默认 `None`（不限步数），仅调用方显式传正整数 `max_steps` 时生效 | 任务完成、死循环熔断或用户停止；达 `max_steps` 末步时保留原 `tools[]` 并设协议 `tool_choice: none` 收尾 | [loop_runner.rs](../../core-rs/crates/mio-agent/src/loop_runner.rs) · [agent_tools.rs](../../core-rs/crates/mio-kernel/src/agent_tools.rs) |
| **长期目标轮次 (`Goal.max_turns`)** | 默认 `0`（不限轮次）；设正整数 `N` 时最多自动续跑 `N - 1` 轮 | 目标完成、死循环熔断、用户停止，或达轮次后置为 `EXHAUSTED` | [job_goal_tools.rs](../../core-rs/crates/mio-kernel/src/job_goal_tools.rs) |
| **构建命令与流式推理总时长** | 不设总墙钟硬上限 | Shell 前台默认等待 `30s`（可调 `1..300s`），超时自动转后台不杀进程；LLM 只测活性（首字节 `180s`、流空闲 `180s`，最多重试 `5` 次，Claude 缺省 `max_tokens = 16384`）；MCP 普通调用 `120s`、长任务 `300s` | [shell_tools.rs](../../core-rs/crates/mio-tools/src/shell_tools.rs) · [retry.rs](../../core-rs/crates/mio-llm/src/retry.rs) · [mcp_runtime.rs](../../core-rs/crates/mio-kernel/src/mcp_runtime.rs) |

---

## 2. 三层上下文压缩漏斗

> 注意：`162,000` 仅在模型未配置上下文窗口（`<= 0`）时作为**缺省值**生效；用户或词典填了真实窗口（如 `200K` / `1M`）时按真实窗口比例计算，严禁用 `min(window, 162_000)` 硬截断。

| 层级 | 默认触发条件 | 处理方式 | 源码位置 |
|---|---|---|---|
| **L1 工具输出外置（Spill）** | 单次工具返回 `> 32,000` 字符 | 原文落盘（单会话 LRU 32 份、全局 32 MiB），上下文内保留 `8,000 头 + 16,000 尾`，后续可用 `read_tool_output` 按需分段读取（单次默认 `8,000`、上限 `20,000`）。注：`code_exec` 内部嵌套调用只过外层 `64 KiB` 截断与出口 L1 | [tool_spills.rs](../../core-rs/crates/mio-kernel/src/tool_spills.rs) · [workenv_files.rs](../../core-rs/crates/mio-tools/src/workenv_files.rs) |
| **L2 早期大输出遮蔽（预压缩）** | 上下文达窗口 **50%**（`compressPrecompactPercent`）且早期大工具输出累计 ≥ `16,000` 字符 | 平时保持 Append-Only 不破坏缓存；跨线后一次性把较早的大工具输出（保留最近 `8` 条消息不动）折叠进内存 `ContextViewStore`，不消耗 LLM 调用 | [compressor.rs](../../core-rs/crates/mio-kernel/src/compressor.rs) · [context_view_tools.rs](../../core-rs/crates/mio-kernel/src/context_view_tools.rs) |
| **L3 模型摘要（触顶压缩）** | 经 L2 扣减后仍超窗口 **75%**（`compressTriggerPercent`） | 调模型生成摘要（超时 `120s`，保留最近 `30%` 原文，连续失败 `3` 次熔断）；同时对历史图片做滞回淘汰（`<= 10` 张不动，超 `10` 张回落保留最近 `4` 张） | [compressor.rs](../../core-rs/crates/mio-kernel/src/compressor.rs) · [media_resolve.rs](../../core-rs/crates/mio-kernel/src/media_resolve.rs) |

---

## 3. 资源与安全保护上限速查

| 领域 | 保护项 | 当前上限 | 源码位置 |
|---|---|---|---|
| **防死循环** | `DoomLoopDetector` | 滑窗 `8` 步；连续报错/无进展 `3` 次或 `2` 轮 A↔B 往复（先 `Nudge` 提醒 1 次，再犯 `Break` 中止） | [doom_loop.rs](../../core-rs/crates/mio-agent/src/doom_loop.rs) |
| **子代理与自动化** | 并发度与历史 | 子代理深度 `3` 层、单父并发 `12`、整树并发 `24`、终态快照 `200`；自动化全局并发 `4`、单任务互斥、错误记录 `200` | [subagent.rs](../../core-rs/crates/mio-kernel/src/subagent.rs) · [automation.rs](../../core-rs/crates/mio-kernel/src/automation.rs) |
| **工具调度与 `code_exec`** | 并发、超时与沙盒 | 只读批并发 `Semaphore(6)`；外层超时 `120s` / 长等待 `330s` / 取消收尾宽限 `3s`；揭示池 `512 会话 × 256 工具`；`code_exec` 堆 `64 MiB`、栈 `256 KiB`、嵌套调用 `20` 次、超时 `500..60,000ms`、输出 `64 KiB` | [reveal.rs](../../core-rs/crates/mio-tools/src/reveal.rs) · [tool_exec.rs](../../core-rs/crates/mio-kernel/src/runner/tool_exec.rs) · [code_mode_tool.rs](../../core-rs/crates/mio-kernel/src/code_mode_tool.rs) |
| **文件与搜索** | 读写、Glob 与 Grep | `workenv_read_file` 默认 `400` 行（单行 `4,000` 字 / `64 KiB` 行缓冲 / 单次 `512 KiB`）；`list_files` `500` 条；写/改/补丁单文件 `2 MiB`；`glob` 遍历 `200k` 文件 / `50k` 命中；`grep` 跳过 `> 16 MiB` 文件、单行 `500` 字、最多 `1,000` 条 | [workenv_files.rs](../../core-rs/crates/mio-tools/src/workenv_files.rs) · [search.rs](../../core-rs/crates/mio-tools/src/search.rs) |
| **提示词、宏与知识库** | 展开与检索预算 | 宏展开 `2 MiB`、变量 `512 条 / 256 KiB`；显示正则 `backtrack_limit = 100,000` / `4 MiB`；项目规范、单条记忆与常驻记忆总注入上限均为 `48 KiB`；DOCX XML `32 MiB`、FTS5 查询 `64` 词项 | [macro_engine.rs](../../core-rs/crates/mio-prompt/src/macro_engine.rs) · [regex_engine.rs](../../core-rs/crates/mio-prompt/src/regex_engine.rs) · [memory_format.rs](../../core-rs/crates/mio-knowledge/src/memory_format.rs) · [docx.rs](../../core-rs/crates/mio-knowledge/src/docx.rs) |
| **MCP 与插件** | 报文、包体积与运行时 | MCP 单帧 `16 MiB`、分页 `50` 页、McpApp HTML `128 KiB`；插件 ZIP `32 MiB` / `1,000` 条目 / 解压 `64 MiB`；QuickJS 堆 `64 MiB`、栈 `256 KiB`、池缓存 `6` 实例；Daemon 队列 `512`、KV `512 KiB`、WS `4` 连接 | [mcp_transport.rs](../../core-rs/crates/mio-tools/src/mcp_transport.rs) · [quickjs_engine.rs](../../core-rs/crates/mio-plugin/src/quickjs_engine.rs) · [store.rs](../../core-rs/crates/mio-plugin/src/store.rs) |
| **进程、队列与存储** | 内存环与外部 Blob | `SessionInbox` `64` 条；Shell 进程 `16/会话`、`32/全局`、`OutputBuffer` `4 MiB`；终态 Run `256`；网络抓包环 `128` 槽（单包体 `256 KiB`）；消息字段超 `128 KiB` 自动外置 Blob | [inbox.rs](../../core-rs/crates/mio-agent/src/inbox.rs) · [process.rs](../../core-rs/crates/mio-tools/src/process.rs) · [blob_store.rs](../../core-rs/crates/mio-db/src/blob_store.rs) |
| **网络、媒体、备份与鉴权** | 请求体积与限流 | `web_grab` `10 MiB` / `6` 跳；媒体上传 `32 MiB`、头像 `10 MiB`、视频下载 `128 MiB`、ComfyUI `16 图 × 20 MiB`；浏览器 `12` 标签、`eval` `16,000` 字、`wait` `50..15,000ms`；常规 HTTP 请求体 `64 MiB`、备份导入 `1 GiB`；JSONL 轨迹 `16 MiB × 5`；Shadow-Git `5 MiB / 30 快照`；Web 登录连错 `5` 次指数锁定 `60→900s`；`.mio/hooks.json` `512 KiB` / 载荷 `16 KiB` | [web_grab.rs](../../core-rs/crates/mio-tools/src/web_grab.rs) · [web_auth.rs](../../core-rs/crates/mio-server/src/web_auth.rs) · [workspace_hooks.rs](../../core-rs/crates/mio-kernel/src/workspace_hooks.rs) · [ops_backup.rs](../../core-rs/crates/mio-server/src/routes/ops_backup.rs) |
