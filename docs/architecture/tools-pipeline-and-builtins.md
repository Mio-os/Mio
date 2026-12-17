# 工具管线、渐进披露与内置工具生态

> **状态**：CANONICAL · **最后核对**：2026-12-17 · **覆盖范围**：Rust / JVM

本篇定义 Mio 公共核的**工具注册与分组目录、按需渐进揭示（`ToolRevealRegistry`）、入参防御契约、L1 输出外置膜（Spill）与内置工具家族全景**；限值总表见 [agent-limits.md](../specs/agent-limits.md)。

---

## 1. 工具暴露、渐进披露与分发主线

```mermaid
flowchart LR
    Catalog["25 标准工具组 (默认全关) + MCP + 插件工具"] --> Filter["ToolAccessPolicy + ToolExposureTier 自动延迟装配"]
    Filter --> LLM["Batch-1 tools[] (Entry/Core + 尾追揭示集) + available_skills"]
    LLM --> Call["模型调用 tool(args)"]
    Call --> Gate["准入/脏入参校验 -> 权限审批 -> tool.before"]
    Gate --> Run["Tool.invoke (内置 / MCP / 插件 / code_exec)"]
    Run --> Spill{"输出 > 32,000 字符?"}
    Spill -->|是| Offload["L1 外置膜落盘 + 内联 8k 头 + 16k 尾 + 揭示 read_tool_output"]
    Spill -->|否| Back["回填 tool_result (视觉截图仅走 model_images 禁挂 deliverable)"]
    Offload --> Back
```

### 核心机制
1. **25 个标准工具组与声明式描述符单源（双核全量对齐，默认关闭）**：
   - `web_search_api`、`vercel_gateway`、`moegirl`、`google`、`hanime`、`webgrab`、`knowledge`、`workenv`、`image`、`image_advanced`、`video_generation`、`memory`、`skill`、`agent`、`session`、`context_view`、`job`、`interaction`、`goal`、`todo`、`schedule`、`search`、`device`、`browser`、`appconfig`（[descriptors.rs](../../core-rs/crates/mio-tools/src/descriptors.rs) · [registry.rs](../../core-rs/crates/mio-tools/src/registry.rs) · [ToolGroups.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/tool/ToolGroups.kt)）。
   - Rust 侧已彻底移除历史死字段 `always_on`，统一由 `ToolDescriptor` 声明分组、展示名、`ToolExposureTier`（`Entry` / `Core` / `Deferred`）、外层超时档位（已移除幽灵 `"job_wait"`）、工作区写变更标记与失效广播域（`invalidate_scopes`）。
2. **统一 `ToolAccessPolicy` 与 `ToolExposureTier` 自动延迟暴露**：
   - 全部准入判定（`ToolRegistry`、`runner/ext_tools.rs`、`unified_skills.rs`、`code_mode_tool.rs`）收口单一纯原语 [policy.rs](../../core-rs/crates/mio-tools/src/policy.rs)：统一大小写不敏感匹配组名/工具名、插件 `"plugins"` 总开关与 `skill://builtin/<group>` 会话授权拦截（禁用组不可借技能越权揭示）。
   - **自动延迟阈值（默认 `15` 件已授权工具）**：已授权总数 `<= 15`（或未启用 `skill`/`search_tools` 发现入口）时首轮全量直出零额外延迟；当总数 `> 15` 且具备发现入口时，Batch 1 仅直出 `{Entry, Core} ∩ authorized`（`Entry`: `skill`/`skill_list`/`search_tools`；`Core`: 高频 `workenv_*` 读写搜索终端 + `todo_{read,write}`），剩余 `Deferred ∩ authorized` 工具与本地/插件/MCP SEP-2640 技能一并收入 `<available_skills>`，按需激活后严格尾追至 `tools[]` 末尾保护顶层 KV-Cache 前缀。
3. **渐进披露（`search_tools` + `ToolRevealRegistry`）**：
   - 双核共享 5 档相关性打分（精确名 `100` / 名称包含 `80` / 组命中 `60` / 词元 `×10` 封顶 `40` / CJK 二元组 `×12` 封顶 `36`），支持 `select:a,b` 批量揭示，并支持读取 `SKILL.md` 时按 `allowed-tools` 在会话授权交集内自动揭示（[search_tools.rs](../../core-rs/crates/mio-tools/src/search_tools.rs) · [SearchToolsTool.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/local/SearchToolsTool.kt)）。
   - 双核 `ToolRevealRegistry` 均为有界 LRU（`32` 会话 × `32` 工具，[reveal.rs](../../core-rs/crates/mio-tools/src/reveal.rs) · [ToolRevealRegistry.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/tool/ToolRevealRegistry.kt)），按需揭示不无界膨胀。
4. **L1 唯一入场外置膜（Spill）**：
   - 阈值 `32,000` 字符，内联保留 **`8,000` 头 + 落盘指针 + `16,000` 尾**，磁盘 LRU 上限 `32` 份/会话、`32 MiB` 全局，`read_tool_output` 单次默认 `8,000`、上限 `20,000` 字符（[tool_spills.rs](../../core-rs/crates/mio-kernel/src/tool_spills.rs) · [ToolOutputSpillStore.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/ToolOutputSpillStore.kt)）。
5. **LLM 脏入参四件套强制契约**（见 [pitfalls.md](../guides/pitfalls.md)）：
   - ① 省略可选字段；② 显式 `null` 等价省略；③ 可选正整数传 `0`/空串一律由唯一原语 `opt_positive_usize()`（JVM [ToolArgGuards.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/ToolArgGuards.kt)）视作 `None`（禁 `.clamp(1, N)` 夹为 `1`，受 `hygieneGate[H5]` 机械锁死）；④ 未知幻觉字段拒收并返回合法参数清单（受 [tool_dirty_args_contract.rs](../../core-rs/crates/mio-kernel/tests/tool_dirty_args_contract.rs) 与 `hygieneGate[H6]` 锁死）。

---

## 2. 内置工具家族与双核对齐表

全仓内置工具总计 **Rust 97 个 / JVM 96 个**（不含动态检索服务与 MCP/插件工具）：

| 工具家族 | 代表工具 | 双核现态关键差异 | 源码落点 |
|---|---|---|---|
| **工作区文件与搜索** | `workenv_{list,read,write,edit,apply_patch,delete,move,glob,grep}` | `workenv_edit_file` 参数名不兼容（JVM `old_text`/`new_text`+`edits[]`+3 档模糊匹配 vs Rust `old_string`/`new_string` 精确匹配）；JVM `read_file` 支持图片/MP4 与陈旧文件锁；Rust 全量接入跨 UID 特权文件桥，JVM `KotlinSearch` 仍会静默吞 IO 错 | [workenv_files.rs](../../core-rs/crates/mio-tools/src/workenv_files.rs) · [search.rs](../../core-rs/crates/mio-tools/src/search.rs) · [patch_git.rs](../../core-rs/crates/mio-tools/src/patch_git.rs) · [WorkEnvWriteTools.kt](../../core/workenv/src/main/java/com/mine/mio/core/workenv/tool/WorkEnvWriteTools.kt) |
| **Shell 与进程控制** | `workenv_shell`、`workenv_process` | Rust 支持 `target="sandbox"` 且 `deny_unknown_fields` 拒收 `is_daemon`/`timeout_seconds`/`notify_after_seconds`；JVM 支持 `SleepCommandGuard` 与真 POSIX `SIGINT` | [shell_tools.rs](../../core-rs/crates/mio-tools/src/shell_tools.rs) · [WorkEnvShellTools.kt](../../core/workenv/src/main/java/com/mine/mio/core/workenv/tool/WorkEnvShellTools.kt) |
| **浏览器控制（12 工具）** | `browser_{session,tabs,open,handoff,observe,read,screenshot,wait,act,touch,eval,cookies}` | 截图双核均严守仅走 `model_images`、禁挂 `deliverable`；双核统一 12 标签上限（JVM [BrowserSessionCoordinator.kt](../../platform/android/browser/src/main/java/com/mine/mio/core/browser/BrowserSessionCoordinator.kt) + Rust [cdp_browser.rs](../../core-rs/platforms/desktop/src/cdp_browser.rs)）、`browser_tabs(action="new")` 空白页契约与 `browser_wait` 严格 `50..15000ms` 边界；参数键微差（JVM `browser_id` vs Rust `tab_id`） | [browser_tools.rs](../../core-rs/crates/mio-tools/src/browser_tools.rs) · [browser_action_tools.rs](../../core-rs/crates/mio-tools/src/browser_action_tools.rs) · [BrowserTools.kt](../../core/browser-core/src/main/java/com/mine/mio/core/browser/BrowserTools.kt) |
| **设备自动化（18+3 工具）** | `device_{screenshot,dump_ui,find_element,tap,swipe,input_text,adb_shell,...}` | 21 个工具名 1:1 对齐；权限级别微漂移（JVM 改写与 `wait_for` 标 `CHANGE`，Rust 改写标 `Write`、`wait_for` 标 `Read`） | [device_tools.rs](../../core-rs/crates/mio-tools/src/device_tools.rs) · [DeviceTools.kt](../../core/device/src/main/java/com/mine/mio/core/device/tool/DeviceTools.kt) |
| **检索与抓取** | `web_search`、`url_content`、`google_*`、`moegirl_*`、`hanime_*`、`vercel_deepseek_*` | JVM 按服务动态注册批量 `queries[]` 搜索工具；Rust 为单一静态 `web_search(query, service_id)`；JVM Google 含 10 分钟缓存与 R2 识图中转 | [web_search.rs](../../core-rs/crates/mio-tools/src/web_search.rs) · [web_grab.rs](../../core-rs/crates/mio-tools/src/web_grab.rs) · [google_tools.rs](../../core-rs/crates/mio-tools/src/google_tools.rs) · [WebSearchTool.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/local/WebSearchTool.kt) |
| **自配置（`appconfig`）** | `config_{schema,get,create,patch,delete}` | JVM 覆盖 **23 域**（`snake_case` + 软引用保护）；Rust 覆盖 **9 域**（`camelCase` + 独有 `selection` 域） | [appconfig_tools.rs](../../core-rs/crates/mio-kernel/src/appconfig_tools.rs) · [AppConfigTools.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/local/appconfig/AppConfigTools.kt) |
| **编排、上下文与创作** | `agent_*`、`job_*`、`goal_*`、`schedule_*`、`todo_*`、`context_*`、`present`、`generate_*`、`code_exec` | `code_exec`（QuickJS 受控脚本模式，单次≤20 嵌套调用、禁递归）仅 Rust；`todo_write` 在 Rust 误标为 `Read` 且不落盘；`agent_run` 与生图/视频工具参数存在结构漂移 | [code_mode_tool.rs](../../core-rs/crates/mio-kernel/src/code_mode_tool.rs) · [context_view_tools.rs](../../core-rs/crates/mio-kernel/src/context_view_tools.rs) · [ToolDispatcherImpl.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/ToolDispatcherImpl.kt) |

---

## 3. 分发层关键行为差异

1. **未提供工具准入拦截**：双核均严格拒绝任何不在当回合已开放工具列表内的调用（JVM `ToolDispatcherImpl` 判 `offeredToolNames`，Rust `DbChatPorts::execute_tools` 与 `code_exec` 均执行开放工具白名单门）。
2. **Spill 与 `tool.after` 钩子顺序**：JVM 先执行插件 `tool.after`（可看完整原文）再过 `ToolOutputSpillHook(900)`；Rust 先 `maybe_spill` 再触发 `HookEvent::ToolAfter`（仅见截断摘要），且落盘失败时未强制内联截断。
3. **跨宿主透明扩展**：浏览器（`BrowserBackend`）、设备（`DeviceBackend`）、特权文件（`PrivilegedFileBackend`）与抓取引擎均通过公共 trait/接口注入，保持公共核零平台条件业务分支（[platform.rs](../../core-rs/crates/mio-tools/src/platform.rs)）。
