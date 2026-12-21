> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：`docs/tools/` 工具模块总览、统一格式规范、前台/后台占用模型、25 组（96 件静态 + `web_search_api` 动态注入）内置工具与外部工具目录导航

# 工具模块总览（Mio Tools）

本目录是 Mio **全部工具体系**的唯一权威说明书，覆盖 Rust 真核中的 **25 个工具组（96 件静态内置工具 + `web_search_api` 按服务动态注入工具）**、**QuickJS 代码编排 (`code_exec`)**、**外部 MCP / 插件工具**，以及**双端（Android / Desktop / Web）工具卡片与交互 UI** 的完整逻辑。

---

## 一、工具模块文档目录

| 文档 | 覆盖范围 | 什么时候看这篇 |
|---|---|---|
| [execution-semantics.md](execution-semantics.md) | **工具执行总管线与语义契约** | 查工具如何流式输出入参、10 态生命周期、前台/后台占用、批次并发与串行栅栏、审批、Hook 拦截、L1 超长外置 Spill、Shadow-Git 快照与 `bg_receipts` 后台回执闭环 |
| [workenv-and-shell.md](workenv-and-shell.md) | **工作区文件、搜索、补丁、Shell 与后台作业（14 件）** | 查 `workenv_*`（11 件）和 `job_*`（3 件）的入参、沙箱路径限制、`adb`/`root` 特权轨、Shell 前台等超时无缝转后台、以及 `workenv_process` vs `job_*` 分工 |
| [agent-and-session.md](agent-and-session.md) | **子代理、代码编排、会话、上下文、任务、定时与配置（27 件）** | 查 `agent_*`（4）+ `code_exec`（1）+ `session_*`（2）+ `context_*`（2）+ `interaction`（2）+ `goal_*`（2）+ `todo_*`（2）+ `schedule_*`（4）+ `skill*`（2）+ `search_tools`（1）+ `config_*`（5） |
| [browser-and-device.md](browser-and-device.md) | **浏览器自动化与设备操控（33 件）** | 查 `browser_*`（12 件，CDP / Android WebView）和 `device_*`（21 件，Win32 UIA / Android 无障碍·Shizuku·Root·虚拟屏）的参数、能力动态裁剪与锁边界 |
| [web-knowledge-media.md](web-knowledge-media.md) | **联网搜索、网页抓取、知识库、记忆与多模态创作（22 件静态 + 动态）** | 查 `web_search_api` 按服务动态注册、`url_content`/`google_*`/`vercel_deepseek_*`/`moegirl_*`/`hanime_*`（12）、`search_knowledge`（1）、`memory_*`（4）、`generate_image*`/`get_image_task`/`generate_video`/`get_video_task`（5） |
| [external-and-ui.md](external-and-ui.md) | **外部 MCP / 插件工具准入差异 + 双端 UI 与交互富卡片契约** | 查外部工具如何拼入 `tools[]`、审批与状态差异、以及 Android/Desktop 如何渲染 10 态卡片、Diff、媒体任务卡、审批/钩子弹窗、A2UI、MCP Apps 与 Plugin UI |

---

## 二、Mio 的工具整体是什么格式？

在 Mio 里，每一件内置工具都由**“声明式元数据 + 运行期 Trait 实现”**两层组成，绝不允许把工具属性散落到各处硬编码：

1. **声明式单源元数据**（[descriptors.rs](../../core-rs/crates/mio-tools/src/descriptors.rs)）：
   - `TOOL_GROUPS`（25 组）与 `TOOL_DESCRIPTORS`（96 条静态 `ToolDescriptor`；其中 `web_search_api` 组由 `WebSearchToolProvider` 按用户已配置搜索服务动态注入）统一声明：
     - `name`：全局唯一蛇形工具名（例如 `workenv_read_file`）。
     - `group_id`：所属 25 组之一（决定设置页分组开关与权限策略归属）。
     - `display_name`：前端可读中文短名。
     - `exposure_tier`：渐进式暴露层级（`Entry` / `Core` / `Deferred`）。
     - `timeout`：外层兜底超时档位（`Default` 120s / `LongWait` 330s / `Exempt` 豁免）。
     - `mutates_workspace`：是否修改工作区文件（决定是否触发 Shadow-Git 回合快照及 `WorkspaceWrite` 槽位）。
     - `invalidate_scopes`：执行成功后自动广播给客户端刷新的 SSE 失效域。
   - 基于上述单源，通过纯函数 `tool_occupancy(name)` 与 `tool_resource_lock(name)` 派生**前后台占用档位**与**互斥资源槽**。
2. **运行期执行契约**（`trait Tool`，[registry.rs](../../core-rs/crates/mio-tools/src/registry.rs)）：
   - `name()` / `description()` / `parameters_schema()`（标准 JSON Schema `{"type": "object", "properties": ..., "required": ...}`，送入 LLM `tools[]`）。
   - `access() -> ToolAccess`：权限敏感级（`Read` / `Write` / `Change` / `Shell` / `Native` / `AlwaysAsk` / `Unknown`）。
   - `execution_mode() -> ToolExecutionMode`：并发倾向（默认 `Auto`：`Read -> Parallel`，非 `Read -> Exclusive`；可显式覆盖为 `Exclusive`）。
   - `approval_display(args)` / `remember_pattern(args)`：人类可读审批摘要与“记住前缀”键（当前仅 6 件 `workenv_*` 自定义 `approval_display`，仅 `workenv_shell` 实现 `remember_pattern`）。
   - `extra_allowed_arg_keys()`：未知入参校验白名单扩展（默认空，防模型幻觉字段静默落默认）。
   - `invoke(args, ctx) -> ToolResult`：返回统一结构 `ToolResult`，可携带：
     - `text` + `is_error`（主文本回报，超 `32,000` 字符自动走 L1 Spill 外置）；
     - `background_job_id`（非空即表示**已转为后台托管**，卡片进入 `BACKGROUNDED`）；
     - `required_receipt_id`（非空即通知 `AgentLoop` 在本批工具结束后进入异步扇出栅栏等待回执，如 `agent_run(require_result=true)`）；
     - `deliverables`（自动追加 `ChatMessagePart::Deliverable` 文件交付卡）；
     - `model_images`（若当前模型支持视觉输入，自动拼成尾随图片消息回灌给模型）；
     - `mcp_app`（自动追加 `ChatMessagePart::McpApp` 交互式沙盒应用卡）。

---

## 三、我们有什么，没有什么？（边界清单）

### 3.1 我们有什么

| 来源 | 数量 / 形态 | 注册与可见条件 |
|---|---|---|
| **内置静态工具 (`TOOL_DESCRIPTORS`) + 动态联网搜索** | **25 组 / 96 件静态 + `web_search_api` 动态按服务注册**（桌面/Android 全量）；**无头服务器静态 63 件**（自动跳过 `browser` 12 件 + `device` 21 件，见 [mio-kernel/src/lib.rs](../../core-rs/crates/mio-kernel/src/lib.rs)） | 受会话 `localTools` 授权与渐进式暴露控制（静态 3 件 `Entry` + 9 件 `Core` + 84 件 `Deferred`；动态联网搜索工具全部为 `Deferred`） |
| **外部 MCP 工具** | 动态挂载，来自数据库已启用 MCP Server + 已启用插件携带的 `mcp.json` | 统一按 `Deferred` 层级按需揭示；在 `GUARDED` 模式下，`Read` 权限的 MCP 工具会被强制提升为 `Unknown`（必须审批） |
| **外部插件工具** | 动态挂载，来自已启用 Agent Plugin `extension.json` 的 `tools[]`（QuickJS 执行） | 统一按 `Deferred` 层级按需揭示；按 `spec.access` 走审批，执行受 `plugin.permissions` 沙盒约束 |
| **QuickJS 代码编排 (`code_exec`)** | 内置 `agent` 组工具，在单次临时 QuickJS 沙盒内通过 `mio.callTool()` 串联最多 20 次嵌套工具调用 | 适合批量读写/聚合过滤；注意当前实现绕过 L1 Spill 与 Hooks（详见 [agent-and-session.md](agent-and-session.md)） |

### 3.2 我们没有什么（严禁凭猜名调用或写进文档）

以下名字曾在旧方案、早期 JVM 代码或历史草案中出现，在当前 Rust 真核里**不存在**：

- **没有 `git_*` 系列独立工具**：Git 操作一律走 `workenv_shell` 执行 `git ...`，代码回退快照由内核 Shadow-Git 自动拍摄（非模型直接调用的 `git_*` 工具）。
- **没有静态 `web_search` 单工具**：`web_search_api` 分组由 `WebSearchToolProvider` 按用户启用且配置完备的搜索服务实时动态注册为独立工具（以服务自定义 `toolName` 命名，如 `zhipu_search` / `my_searx`）。
- **没有 `comfy_generate`**：ComfyUI 生图工具真名叫 **`generate_image_advanced`**（查询叫 `get_image_task`）。
- **没有 `job_stop` / `job_wait`**：后台作业取消真名叫 **`job_cancel`**，读取/短等待真名叫 **`job_output`**。
- **没有 `agent_cancel`**：中止子代理真名叫 **`agent_interrupt`**。
- **没有内置代码解释器 Python/Node 持久化 REPL**：终端脚本走 `workenv_shell`（可保持后台进程），纯轻量工具编排走 `code_exec`（每次调用为独立临时 QuickJS 隔离体，不跨次留存内存变量）。

---

## 四、核心总模型：前台 vs 后台、并发与锁、暴露与权限

### 4.1 前台占用 vs 后台释放（`ToolOccupancy`）

一句话原则：**前台工具必须占用当前执行槽位（直到出结果、超时或取消才继续）；只有明确支持异步托管的工具才能转入后台（释放前台占用、继续对话，等跑完后靠回执主动回填原卡片并唤醒会话）。**

| 占用档位 | 语义 | 真实工具归属（代码现状） | 并发与交互规则 |
|---|---|---|---|
| **`ForegroundParallel`**（前台可并发只读） | 短平快、无副作用、不独占宿主机唯一界面 | **24 件**真并发安全只读工具（`workenv_{list_files,read_file,glob,grep}`、13 件联网/搜索工具、`search_knowledge`、`memory_read`、`get_image_task`、`get_video_task`、`agent_list`、`session_search`、`job_list`、`job_output` 等） | 同一轮中连续出现 ≥2 件时，经 `Semaphore(6)` 并发执行，结果按原调用顺序回灌 |
| **`ForegroundExclusive`**（前台独占串行屏障） | 会改文件/状态、要弹审批/提问、或独占唯一浏览器/屏幕设备 | 全部写/改工具、全部 `browser_*`（12）、全部 `device_*`（21）、`skill`/`search_tools`/`read_tool_output`/`context_*`/`todo_*`/`goal_*`/`schedule_*`/`config_*`/`ask_user_question`/`present`/`workenv_process`/`code_exec`/`job_cancel`/`agent_send`/`agent_interrupt`、以及全部外部 MCP/插件工具 | **全局串行屏障**：打断并发只读段，独占前景逐一顺序执行 |
| **`BackgroundCapable`**（可转后台异步托管） | 启动后可转交给后台托管系统，卡片落为 `BACKGROUNDED` 并释放前台 | 声明了 4 件真实工具：`workenv_shell`、`generate_video`、`generate_image_advanced`、`agent_run` | - `workenv_shell`：支持前台等待（默认 30s）→ 超时自动转后台 / `run_in_background=true` / `daemon=true`（但 `adb`/`root` 特权轨**不可后台化**）<br>- `generate_video` / `generate_image_advanced`：提交后立即返回 `background_job_id` 进入 `BACKGROUNDED`，终态经 `bg_receipts` 回填卡片并投递 `Receipt`<br>- `agent_run`：**特例**——从不设 `background_job_id`（不进 `BACKGROUNDED`，直接 `SUCCEEDED`），若 `require_result=true` 则走 `required_receipt_id` 异步扇出栅栏等待子代理回执 |

> [!WARNING]
> **当前代码已知两处元数据偏移（核对自 [descriptors.rs](../../core-rs/crates/mio-tools/src/descriptors.rs#L295-L307)）**：
> 1. `tool_occupancy()` 第 306 行写了幽灵名 `"agent_cancel"` 而非 `"agent_interrupt"`，导致 `agent_interrupt` 掉进默认分支被归为 `ForegroundParallel`（好在其 `ToolAccess::Change` 使 `is_parallel_safe_read_tool` 仍为 `false`，运行期仍被强制串行）。
> 2. 第 295 行仍残留幽灵名 `"comfy_generate"`（无害冗余，真正匹配的是同行的 `"generate_image_advanced"`）。

### 4.2 全量 25 组内置工具速查索引（96 件静态 + `web_search_api` 动态注入）

| # | 分组 ID | 数量 | 暴露层 (`E`/`C`/`D`) | 权限分布 | 所属详情文档 |
|---|---|---:|---|---|---|
| 1 | `workenv` | 11 | 7C, 4D | 4R, 4W, 2C, 1S | [workenv-and-shell.md](workenv-and-shell.md) |
| 2 | `job` | 3 | 3D | 2R, 1C | [workenv-and-shell.md](workenv-and-shell.md) |
| 3 | `agent` | 5 | 5D | 1R, 4C | [agent-and-session.md](agent-and-session.md) |
| 4 | `session` | 2 | 2D | 2R | [agent-and-session.md](agent-and-session.md) |
| 5 | `context_view` | 2 | 2D | 1R, 1W | [agent-and-session.md](agent-and-session.md) |
| 6 | `interaction` | 2 | 2D | 1R, 1C | [agent-and-session.md](agent-and-session.md) |
| 7 | `goal` | 2 | 2D | 1W, 1C | [agent-and-session.md](agent-and-session.md) |
| 8 | `todo` | 2 | 2C | 1R, 1W | [agent-and-session.md](agent-and-session.md) |
| 9 | `schedule` | 4 | 4D | 1R, 3C | [agent-and-session.md](agent-and-session.md) |
| 10 | `skill` | 2 | 2E | 2R | [agent-and-session.md](agent-and-session.md) |
| 11 | `search` | 1 | 1E | 1R | [agent-and-session.md](agent-and-session.md) |
| 12 | `appconfig` | 5 | 5D | 2R, 3C | [agent-and-session.md](agent-and-session.md) |
| 13 | `browser` | 12 | 12D | 4R, 8W | [browser-and-device.md](browser-and-device.md) |
| 14 | `device` | 21 | 21D | 10R, 10W, 1S | [browser-and-device.md](browser-and-device.md) |
| 15 | `web_search_api` | 动态 | D | R | [web-knowledge-media.md](web-knowledge-media.md) |
| 16 | `webgrab` | 1 | 1D | 1R | [web-knowledge-media.md](web-knowledge-media.md) |
| 17 | `google` | 4 | 4D | 4R | [web-knowledge-media.md](web-knowledge-media.md) |
| 18 | `vercel_gateway` | 2 | 2D | 2R | [web-knowledge-media.md](web-knowledge-media.md) |
| 19 | `moegirl` | 3 | 3D | 3R | [web-knowledge-media.md](web-knowledge-media.md) |
| 20 | `hanime` | 2 | 2D | 2R | [web-knowledge-media.md](web-knowledge-media.md) |
| 21 | `knowledge` | 1 | 1D | 1R | [web-knowledge-media.md](web-knowledge-media.md) |
| 22 | `memory` | 4 | 4D | 1R, 1W, 2C | [web-knowledge-media.md](web-knowledge-media.md) |
| 23 | `image` | 1 | 1D | 1W | [web-knowledge-media.md](web-knowledge-media.md) |
| 24 | `image_advanced` | 2 | 2D | 1R, 1W | [web-knowledge-media.md](web-knowledge-media.md) |
| 25 | `video_generation` | 2 | 2D | 1R, 1C | [web-knowledge-media.md](web-knowledge-media.md) |
| **合计** | **25 组** | **96 静态 + 动态** | **3E / 9C / 84D+** | **44R+ / 31W / 19C / 2S** | 权限简写：`R=Read` `W=Write` `C=Change` `S=Shell` |
