# 工具管线、渐进披露与内置工具生态

> **状态**：CANONICAL · **最后核对**：2026-12-20 · **覆盖范围**：Rust 真核（`mio-tools` / `mio-kernel`）与客户端目录适配

本篇定义 Mio Rust 真核的**工具注册与声明式描述符、统一准入与自动延迟暴露（`ToolAccessPolicy` / `ToolExposureTier`）、按需渐进揭示（`ToolRevealRegistry`）、入参防御契约、L1 输出外置膜（Spill）与内置工具家族全景**；工具前台/后台占用边界、生命周期状态机、流式入参可观测与后台异步回执见顶层总契约 [tool-execution-semantics.md](tool-execution-semantics.md)，限值总表见 [agent-limits.md](../specs/agent-limits.md)。

---

## 1. 工具暴露、渐进披露与分发主线

```mermaid
flowchart LR
    Catalog["25 标准工具组 (默认全关) + MCP + 插件工具"] --> Filter["ToolAccessPolicy + ToolExposureTier 自动延迟装配"]
    Filter --> LLM["Batch-1 tools[] (Entry/Core + 尾追揭示集) + available_skills"]
    LLM --> Call["模型调用 tool(args)"]
    Call --> Gate["开放白名单门 -> 脏入参校验 -> 权限审批 -> tool.before"]
    Gate --> Run["Tool.invoke (内置 / MCP / 插件 / code_exec)"]
    Run --> Spill{"输出 > 32,000 字符?"}
    Spill -->|是| Offload["L1 外置膜落盘 + 内联 8k 头 + 16k 尾 + 揭示 read_tool_output"]
    Spill -->|否| Back["回填 tool_result (视觉截图仅走 model_images 禁挂 deliverable)"]
    Offload --> Back
```

### 核心机制
1. **25 个标准工具组与声明式描述符单源（默认全关）**：
   - `web_search_api`、`vercel_gateway`、`moegirl`、`google`、`hanime`、`webgrab`、`knowledge`、`workenv`、`image`、`image_advanced`、`video_generation`、`memory`、`skill`、`agent`、`session`、`context_view`、`job`、`interaction`、`goal`、`todo`、`schedule`、`search`、`device`、`browser`、`appconfig`（[descriptors.rs](../../core-rs/crates/mio-tools/src/descriptors.rs) · [registry.rs](../../core-rs/crates/mio-tools/src/registry.rs)）。
   - 统一由 `ToolDescriptor` 声明分组、展示名、`ToolExposureTier`（`Entry` / `Core` / `Deferred`）、外层超时档位、工作区写变更标记与失效广播域（`invalidate_scopes`）。
2. **统一 `ToolAccessPolicy` 与 `ToolExposureTier` 自动延迟暴露**：
   - 全部准入判定（`ToolRegistry`、`runner/ext_tools.rs`、`unified_skills.rs`、`code_mode_tool.rs`）收口单一纯原语 [policy.rs](../../core-rs/crates/mio-tools/src/policy.rs)：统一大小写不敏感匹配组名/工具名、插件 `"plugins"` 总开关与 `skill://builtin/<group>` 会话授权拦截（禁用组不可借技能越权揭示）。
   - **自动延迟阈值（默认 `15` 件已授权工具）**：已授权总数 `<= 15`（或未启用 `skill`/`search_tools` 发现入口）时首轮全量直出零额外延迟；当总数 `> 15` 且具备发现入口时，Batch 1 仅直出 `{Entry, Core} ∩ authorized`（`Entry`: `skill`/`skill_list`/`search_tools`；`Core`: 高频 `workenv_*` 读写搜索终端 + `todo_{read,write}`），剩余 `Deferred ∩ authorized` 工具与本地/插件/MCP SEP-2640 技能一并收入 `<available_skills>`，按需激活后严格尾追至 `tools[]` 末尾保护顶层 KV-Cache 前缀。
3. **渐进披露（`search_tools` + `ToolRevealRegistry`）**：
   - 5 档相关性打分（精确名 `100` / 名称包含 `80` / 组命中 `60` / 词元 `×10` 封顶 `40` / CJK 二元组 `×12` 封顶 `36`），支持 `select:a,b` 批量揭示，并支持读取 `SKILL.md` 时按 `allowed-tools` 在会话授权交集内自动揭示（[search_tools.rs](../../core-rs/crates/mio-tools/src/search_tools.rs)）。
   - `ToolRevealRegistry` 为有界 LRU（`32` 会话 × `32` 工具，[reveal.rs](../../core-rs/crates/mio-tools/src/reveal.rs)），按需揭示不无界膨胀。
4. **L1 唯一入场外置膜（Spill）**：
   - 阈值 `32,000` 字符，内联保留 **`8,000` 头 + 落盘指针 + `16,000` 尾**，磁盘 LRU 上限 `32` 份/会话、`32 MiB` 全局，`read_tool_output` 单次默认 `8,000`、上限 `20,000` 字符（[tool_spills.rs](../../core-rs/crates/mio-kernel/src/tool_spills.rs)）。
5. **LLM 脏入参四件套强制契约**（见 [pitfalls.md](../guides/pitfalls.md)）：
   - ① 省略可选字段；② 显式 `null` 等价省略；③ 可选正整数传 `0`/空串一律由 `opt_positive_usize()` 视作 `None`（禁 `.clamp(1, N)` 夹为 `1`，受 `hygieneGate[H5]` 机械锁死）；④ 未知幻觉字段拒收并返回合法参数清单（受 [tool_dirty_args_contract.rs](../../core-rs/crates/mio-kernel/tests/tool_dirty_args_contract.rs) 与 `hygieneGate[H6]` 锁死）。

---

## 2. 内置工具家族与功能文件簇映射表

Rust 真核注册 **97 个内置工具**（不含动态 MCP 与插件工具），按职责聚簇如下：

| 工具家族 / 文件簇 | 代表工具 | 职责、依赖与关键不变量 | 权威源码落点 |
|---|---|---|---|
| **工具注册、策略与渐进揭示簇** | `search_tools`、`skill`、`skill_list`、`read_tool_output` | 声明式描述符、统一权限与延迟暴露策略、有界 LRU 揭示、L1 大输出落盘膜与统一技能目录。 | [descriptors.rs](../../core-rs/crates/mio-tools/src/descriptors.rs) · [policy.rs](../../core-rs/crates/mio-tools/src/policy.rs) · [registry.rs](../../core-rs/crates/mio-tools/src/registry.rs) · [reveal.rs](../../core-rs/crates/mio-tools/src/reveal.rs) · [search_tools.rs](../../core-rs/crates/mio-tools/src/search_tools.rs) · [skill_tools.rs](../../core-rs/crates/mio-tools/src/skill_tools.rs) · [unified_skills.rs](../../core-rs/crates/mio-kernel/src/unified_skills.rs) · [tool_spills.rs](../../core-rs/crates/mio-kernel/src/tool_spills.rs) |
| **工作区文件、补丁与检索簇** | `workenv_{list,read,write,edit,apply_patch,delete,move,glob,grep}`、`git_*` | 严格沙箱路径收口、`2 MiB` 单文件写/改上限、`400` 行默认分页、进程内 `ignore`+`globset`+`regex` 零外部依赖检索、跨 UID 特权文件桥（`strict` 沙箱强制禁用）。 | [workenv_files.rs](../../core-rs/crates/mio-tools/src/workenv_files.rs) · [workenv_priv.rs](../../core-rs/crates/mio-tools/src/workenv_priv.rs) · [search.rs](../../core-rs/crates/mio-tools/src/search.rs) · [search_priv.rs](../../core-rs/crates/mio-tools/src/search_priv.rs) · [patch_git.rs](../../core-rs/crates/mio-tools/src/patch_git.rs) · [patch_parser.rs](../../core-rs/crates/mio-tools/src/patch_parser.rs) |
| **Shell 与后台进程控制簇** | `workenv_shell`、`workenv_process` | 四轨执行路由（`native`/`sandbox`/`container`/`adb`/`root`）、前台 `30s` 超时无缝转后台、`ForegroundKillGuard` 协作取消整树强杀、失败关闭记住前缀过滤。 | [shell_tools.rs](../../core-rs/crates/mio-tools/src/shell_tools.rs) · [process.rs](../../core-rs/crates/mio-tools/src/process.rs) · [process_os.rs](../../core-rs/crates/mio-tools/src/process_os.rs) · [sandbox.rs](../../core-rs/crates/mio-tools/src/sandbox.rs) |
| **浏览器控制簇（12 工具）** | `browser_{session,tabs,open,handoff,observe,read,screenshot,wait,act,touch,eval,cookies}` | 经 `BrowserBackend` 注入（桌面 CDP / Android WebView 桥）；截图严格仅走 `model_images` 禁挂 `deliverable`；硬限 `12` 标签、`browser_wait` 限 `50..15000ms`、`browser_eval` 限 `16,000` 字。 | [browser_tools.rs](../../core-rs/crates/mio-tools/src/browser_tools.rs) · [browser_action_tools.rs](../../core-rs/crates/mio-tools/src/browser_action_tools.rs) · [browser_helpers.rs](../../core-rs/crates/mio-tools/src/browser_helpers.rs) · [browser_locator.rs](../../core-rs/crates/mio-tools/src/browser_locator.rs) · [platform.rs](../../core-rs/crates/mio-tools/src/platform.rs) |
| **设备自动化簇（21 工具）** | `device_{screenshot,dump_ui,find_element,tap,swipe,input_text,open_url,adb_shell,...}` | 经 `DeviceBackend` 注入（Windows UIA / Android 无障碍与 Shizuku）；`device_open_url` 工具入口 + 平台后端双层校验 `http(s)`。 | [device.rs](../../core-rs/crates/mio-tools/src/device.rs) · [device_tools.rs](../../core-rs/crates/mio-tools/src/device_tools.rs) · [device_extra_tools.rs](../../core-rs/crates/mio-tools/src/device_extra_tools.rs) |
| **联网搜索与网页抓取簇** | `web_search`、`url_content`、`google_*`、`moegirl_*`、`hanime_*`、`vercel_deepseek_*` | 全部外部 HTTP 读体强制走 `text_capped` / `json_capped`；`web_grab` 逐跳无自动重定向 SSRF 防护、`10 MiB` 上限。 | [web_search.rs](../../core-rs/crates/mio-tools/src/web_search.rs) · [web_grab.rs](../../core-rs/crates/mio-tools/src/web_grab.rs) · [google_tools.rs](../../core-rs/crates/mio-tools/src/google_tools.rs) · [vertical_search_tools.rs](../../core-rs/crates/mio-tools/src/vertical_search_tools.rs) · [video_vercel_tools.rs](../../core-rs/crates/mio-kernel/src/video_vercel_tools.rs) |
| **编排、上下文、脚本与自配置簇** | `agent_*`、`job_*`、`goal_*`、`schedule_*`、`todo_*`、`context_*`、`present`、`generate_*`、`code_exec`、`config_*` | `code_exec` 在 QuickJS 受控沙箱内按当回合白名单执行（单次 ≤ 20 嵌套调用、禁递归）；`config_*` 覆盖 9 域并阻断自提权字段；`present` 产出结构化 A2UI/交付卡片。 | [code_mode_tool.rs](../../core-rs/crates/mio-kernel/src/code_mode_tool.rs) · [context_view_tools.rs](../../core-rs/crates/mio-kernel/src/context_view_tools.rs) · [agent_tools.rs](../../core-rs/crates/mio-kernel/src/agent_tools.rs) · [job_goal_tools.rs](../../core-rs/crates/mio-kernel/src/job_goal_tools.rs) · [schedule_tools.rs](../../core-rs/crates/mio-kernel/src/schedule_tools.rs) · [appconfig_tools.rs](../../core-rs/crates/mio-kernel/src/appconfig_tools.rs) · [present_tool.rs](../../core-rs/crates/mio-tools/src/present_tool.rs) · [todo_store.rs](../../core-rs/crates/mio-tools/src/todo_store.rs) |
| **MCP 运行时与扩展簇** | 动态 `mcp_*` 工具、`McpApps`、SEP-2640 Skills | Streamable HTTP / 无状态 HTTP / Legacy SSE / STDIO 四传输；OAuth 2.1（PKCE + SSRF/协议校验 + 401 统一单次刷新重试）；`/api/v1/mcp-runtime/*` 暴露探测/资源/提示/技能。 | [mcp.rs](../../core-rs/crates/mio-tools/src/mcp.rs) · [mcp_http.rs](../../core-rs/crates/mio-tools/src/mcp_http.rs) · [mcp_sse.rs](../../core-rs/crates/mio-tools/src/mcp_sse.rs) · [mcp_transport.rs](../../core-rs/crates/mio-tools/src/mcp_transport.rs) · [mcp_apps.rs](../../core-rs/crates/mio-tools/src/mcp_apps.rs) · [mcp_skills.rs](../../core-rs/crates/mio-tools/src/mcp_skills.rs) · [mcp_runtime.rs](../../core-rs/crates/mio-kernel/src/mcp_runtime.rs) · [mcp_oauth.rs](../../core-rs/crates/mio-kernel/src/mcp_oauth.rs) |
