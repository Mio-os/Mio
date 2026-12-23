> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：Mio 工具体系总览、元数据与执行接口、前后台占用模型及 25 个内置工具组目录导航

# 工具模块总览（Mio Tools）

本目录记录 Mio Rust 核心的工具体系设计，涵盖 25 个内置工具组（96 件静态工具与 `web_search_api` 动态注册工具）、QuickJS 代码编排（`code_exec`）、外部 MCP 与插件工具，以及 Android、Desktop 与 Web 客户端的工具卡片渲染规则。

---

## 一、文档导航

| 文档 | 覆盖范围 | 适用场景 |
|---|---|---|
| [execution-semantics.md](execution-semantics.md) | 工具执行管线与状态契约 | 查阅入参流式推送、10 态生命周期、前后台占用、批并发与串行屏障、审批、Hook、L1 Spill、Shadow-Git 快照与 `bg_receipts` 回执流程 |
| [workenv-and-shell.md](workenv-and-shell.md) | 工作区文件、搜索、补丁、Shell 与后台作业（14 件） | 查阅 `workenv_*`（11 件）与 `job_*`（3 件）参数、路径沙箱、`adb`/`root` 特权通道、Shell 超时转后台及 `workenv_process` 与 `job_*` 的分工 |
| [agent-and-session.md](agent-and-session.md) | 子代理、代码编排、会话、上下文、任务、定时与配置（27 件） | 查阅 `agent_*`（4）、`code_exec`（1）、`session_*`（2）、`context_*`（2）、`interaction`（2）、`goal_*`（2）、`todo_*`（2）、`schedule_*`（4）、`skill*`（2）、`search_tools`（1）、`config_*`（5） |
| [browser-and-device.md](browser-and-device.md) | 浏览器自动化与设备操控（33 件） | 查阅 `browser_*`（12 件，CDP / Android WebView）与 `device_*`（21 件，Win32 UIA / Android 无障碍、Shizuku、Root、虚拟屏）的参数、按能力裁剪规则与资源锁 |
| [web-knowledge-media.md](web-knowledge-media.md) | 联网搜索、网页抓取、知识库、记忆与多模态创作（22 件静态 + 动态） | 查阅 `web_search_api` 动态注册、`url_content`、`google_*`、`vercel_deepseek_*`、`moegirl_*`、`hanime_*`（12）、`search_knowledge`（1）、`memory_*`（4）及生图/视频工具（5） |
| [external-and-ui.md](external-and-ui.md) | 外部 MCP / 插件工具准入与客户端 UI 卡片契约 | 查阅外部工具接入 `tools[]` 的优先级、审批与状态差异，以及客户端对 10 态卡片、Diff、媒体任务卡、审批弹窗、A2UI、MCP Apps 与 Plugin UI 的渲染方式 |

---

## 二、工具定义与运行期接口

每件内置工具由声明式元数据与运行期 `Tool` Trait 两部分组成，不在业务代码各处分散硬编码属性。

### 2.1 声明式元数据

[descriptors.rs](../../core-rs/crates/mio-tools/src/descriptors.rs) 中的 `TOOL_GROUPS`（25 组）与 `TOOL_DESCRIPTORS`（96 条静态 `ToolDescriptor`；`web_search_api` 组由 `WebSearchToolProvider` 按用户配置的搜索服务动态注入）集中定义以下字段：

- `name`：全局唯一蛇形工具名（如 `workenv_read_file`）。
- `group_id`：所属工具组 ID，对应设置页分组开关与权限策略归属。
- `display_name`：客户端展示的中文短名。
- `exposure_tier`：渐进式暴露层级（`Entry` / `Core` / `Deferred`）。
- `timeout`：外层兜底超时档位（`Default` 120s / `LongWait` 330s / `Exempt` 豁免）。
- `mutates_workspace`：是否修改工作区文件，用于决定是否触发 Shadow-Git 回合快照及分配 `WorkspaceWrite` 资源槽。
- `invalidate_scopes`：执行成功后自动向客户端广播的 SSE 失效域。

前后台占用档位与互斥资源槽通过纯函数 `tool_occupancy(name)` 与 `tool_resource_lock(name)` 从上述描述符派生。

### 2.2 运行期执行契约

[registry.rs](../../core-rs/crates/mio-tools/src/registry.rs) 中的 `trait Tool` 定义运行期行为：

- **Schema 与标识**：`name()`、`description()`、`parameters_schema()`（输出标准 JSON Schema `{"type": "object", "properties": ..., "required": ...}`，直接写入 LLM `tools[]`）。
- **权限与并发**：
  - `access() -> ToolAccess`：返回 `Read`、`Write`、`Change`、`Shell`、`Native`、`AlwaysAsk` 或 `Unknown`。
  - `execution_mode() -> ToolExecutionMode`：默认 `Auto`（`Read` 映射为 `Parallel`，其余映射为 `Exclusive`），工具也可显式指定 `Exclusive`。
- **审批展示与参数白名单**：
  - `approval_display(args)` / `remember_pattern(args)`：生成审批摘要与“记住规则”匹配键。目前仅 6 件 `workenv_*` 自定义 `approval_display`，仅 `workenv_shell` 实现 `remember_pattern`。
  - `extra_allowed_arg_keys()`：未知入参校验的额外白名单键，默认为空，用于拦截模型传入未声明字段。
- **执行返回值（`invoke(args, ctx) -> ToolResult`）**：
  - `text` + `is_error`：主文本结果；超过 `32,000` 字符时自动触发 L1 Spill 落盘外置。
  - `background_job_id`：非空时表示任务已转交后台托管，工具卡片进入 `BACKGROUNDED` 并释放前台槽位。
  - `required_receipt_id`：非空时通知 `AgentLoop` 在当前批次结束后进入异步扇出栅栏等待回执（如 `agent_run(require_result=true)`）。
  - `deliverables`：自动在消息中追加 `ChatMessagePart::Deliverable` 交付文件卡片。
  - `model_images`：当前模型支持视觉输入时，自动在工具结果后附带图片消息回传给模型。
  - `mcp_app`：自动追加 `ChatMessagePart::McpApp` 交互式沙盒应用卡片。

---

## 三、工具来源与命名边界

### 3.1 工具来源清单

| 来源 | 数量与形态 | 注册与可见规则 |
|---|---|---|
| 内置工具 + 动态联网搜索 | 桌面端与 Android 全量 25 组 / 96 件静态 + `web_search_api` 动态工具；无头节点跳过 `browser`（12）与 `device`（21），注册 63 件静态 + 动态工具（见 [mio-kernel/src/lib.rs](../../core-rs/crates/mio-kernel/src/lib.rs)） | 受会话 `localTools` 授权与渐进式暴露控制（静态含 3 件 `Entry`、9 件 `Core`、84 件 `Deferred`；动态搜索工具均为 `Deferred`） |
| 外部 MCP 工具 | 来自数据库已启用的 MCP Server 及已启用插件内嵌的 `mcp.json` | 统一按 `Deferred` 层级按需揭示；`GUARDED` 模式下，`Read` 权限的 MCP 工具会提升为 `Unknown` 并要求审批 |
| 外部插件工具 | 来自已启用 Agent Plugin `extension.json` 中的 `tools[]`（QuickJS 执行） | 统一按 `Deferred` 层级按需揭示；按 `spec.access` 审批，受 `plugin.permissions` 沙盒约束 |
| QuickJS 代码编排（`code_exec`） | `agent` 组内置工具，在单次临时 QuickJS 实例内通过 `mio.callTool()` 串联最多 20 次工具调用 | 适用于批量读取与结果过滤；嵌套调用绕过 L1 Spill 与 Hooks（详见 [agent-and-session.md](agent-and-session.md)） |

### 3.2 不存在的旧工具名

以下名称仅存在于早期草案或旧版代码中，当前 Rust 核心并未注册：

- **`git_*` 系列独立工具**：Git 命令统一通过 `workenv_shell` 执行；代码快照由内核 Shadow-Git 自动管理，不向模型暴露 `git_*` 工具。
- **静态 `web_search` 单工具**：`web_search_api` 组由 `WebSearchToolProvider` 按已启用且配置完整的搜索服务动态注册，工具名取服务配置的 `toolName`（如 `zhipu_search`、`my_searx`）。
- **`comfy_generate`**：ComfyUI 生图工具名为 `generate_image_advanced`，状态查询工具名为 `get_image_task`。
- **`job_stop` / `job_wait`**：取消后台作业使用 `job_cancel`，读取输出与短时等待使用 `job_output`。
- **`agent_cancel`**：中止子代理使用 `agent_interrupt`。
- **持久化 Python / Node REPL 工具**：常驻进程或脚本通过 `workenv_shell` 运行；轻量工具编排使用 `code_exec`（每次调用均新建独立 QuickJS 实例，不跨次保留内存状态）。

---

## 四、前后台占用模型与分组索引

### 4.1 前后台占用档位（`ToolOccupancy`）

前台工具在返回结果、超时或取消前持续占用当前执行槽位；支持后台托管的工具可在启动后返回后台作业 ID、释放前台继续对话，待完成后通过回执更新原卡片并按需唤醒会话。

| 占用档位 | 语义 | 覆盖工具范围 | 调度规则 |
|---|---|---|---|
| `ForegroundParallel` | 无副作用、不独占宿主界面的轻量只读工具 | 24 件并发安全只读工具：`workenv_{list_files,read_file,glob,grep}`、13 件联网/搜索工具、`search_knowledge`、`memory_read`、`get_image_task`、`get_video_task`、`agent_list`、`session_search`、`job_list`、`job_output` 等 | 同批连续出现 ≥ 2 件时，经 `Semaphore(6)` 并发执行，结果按原调用顺序写回 |
| `ForegroundExclusive` | 修改文件或状态、触发弹窗交互，或独占浏览器与屏幕设备的工具 | 全部写/改工具、全部 `browser_*`（12）、全部 `device_*`（21）、`skill`、`search_tools`、`read_tool_output`、`context_*`、`todo_*`、`goal_*`、`schedule_*`、`config_*`、`ask_user_question`、`present`、`workenv_process`、`code_exec`、`job_cancel`、`agent_send`、`agent_interrupt`，以及全部外部 MCP 与插件工具 | 作为全局串行屏障打断并发只读段，逐一顺序执行 |
| `BackgroundCapable` | 可转交后台托管并释放前台的工具 | `workenv_shell`、`generate_video`、`generate_image_advanced`、`agent_run`（共 4 件） | 见下方各工具后台化细则 |

4 件 `BackgroundCapable` 工具的实际托管方式略有差异：

- **`workenv_shell`**：默认前台等待 30s，等待超时、`run_in_background=true` 或 `daemon=true` 时转为 `BACKGROUNDED`；`adb` 与 `root` 特权目标不支持转后台。
- **`generate_video` / `generate_image_advanced`**：提交任务后立即返回 `background_job_id` 进入 `BACKGROUNDED`，结束后经 `bg_receipts` 原地更新卡片并投递 `Receipt`。
- **`agent_run`**：派发后立即返回 `SUCCEEDED`（不设置 `background_job_id`，不进入 `BACKGROUNDED`）；当 `require_result=true` 时通过 `required_receipt_id` 在步尾异步扇出栅栏等待子代理回执。

> [!WARNING]
> **已知元数据偏差（[descriptors.rs](../../core-rs/crates/mio-tools/src/descriptors.rs#L295-L307)）**
> 1. `tool_occupancy()` 第 306 行匹配了旧名称 `"agent_cancel"` 而非 `"agent_interrupt"`，使 `agent_interrupt` 落入默认分支 `ForegroundParallel`；但因其 `ToolAccess::Change` 使 `is_parallel_safe_read_tool` 返回 `false`，运行期仍按串行执行。
> 2. 第 295 行仍保留未注册的旧名称 `"comfy_generate"`，实际生效的是同行的 `"generate_image_advanced"`。

### 4.2 25 组内置工具速查表

| # | 分组 ID | 数量 | 暴露层 (`E`/`C`/`D`) | 权限分布 | 详情文档 |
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
| 合计 | 25 组 | 96 静态 + 动态 | 3E / 9C / 84D+ | 44R+ / 31W / 19C / 2S | 权限简写：`R=Read` `W=Write` `C=Change` `S=Shell` |
