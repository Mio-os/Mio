# 插件、技能与 MCP 扩展体系

> **状态**：CANONICAL · **最后核对**：2026-12-16 · **覆盖范围**：Rust / JVM / Android / Desktop

本篇描述 Mio 当前的开放生态标准扩展架构（决策见 [ADR-0006](../adr/0006-open-plugin-and-skill-standards.md)），并如实核对 Rust 正式核与 JVM 先锋核之间的真实实现边界。

---

## 1. Agent Plugins 1.0.0 标准插件体系

- **标准包格式**：
  - `plugin.json`（`$schema` 指向 `agent-plugins.org/schemas/1.0.0/`）：标准插件元数据、可选内置 `skills/<name>/SKILL.md` 与随包 `mcp.json`（`mcpServers` 自动注册为 `plugin::<pid>::<key>`）；
  - `com.mine.mio/extension.json` + `com.mine.mio/main.js` + 可选 `ui/`：Mio 扩展脚本、钩子、工具、常驻守护进程与独立 UI 声明；支持无 JS 的纯技能/MCP 社区包。
  - **双核格式现态**：**Rust 核**（[agent_plugin.rs](../../core-rs/crates/mio-plugin/src/agent_plugin.rs)）严格实施 Agent Plugins 1.0.0 并拒绝旧 `manifest.json`，直接加载 [examples/plugins/](../../examples/plugins/)（`qq_bot`、`telegram_bot`、`parallel_review`）；**JVM 核**（[AgentPluginLoader.kt](../../core/plugin/src/main/java/com/mine/mio/core/plugin/AgentPluginLoader.kt) · [PluginManager.kt](../../core/plugin/src/main/java/com/mine/mio/core/plugin/PluginManager.kt)）已接入 Agent Plugins 1.0.0 加载器（自动解析 `plugin.json` + `com.mine.mio/extension.json` + `mcp.json` + `skills/` 并展平单层包目录），同时向后兼容历史根目录 `manifest.json` + `main.js`。
- **沙箱运行时与内存上限**：
  - **Rust 核**（[quickjs_engine.rs](../../core-rs/crates/mio-plugin/src/quickjs_engine.rs)）：进程内嵌常驻 **QuickJS (`rquickjs`)** 隔离池（`max_isolates = 6`、空闲 TTL `300s`、淘汰前持 `try_lock` 核验、接 `shrink_memory` 驱逐空闲槽，单槽 `64 MiB` 堆 / `256 KiB` 栈），内置轻量 Web API Polyfill（[web_polyfills.rs](../../core-rs/crates/mio-plugin/src/web_polyfills.rs)）并全场景复用池化隔离区；KV `512 KiB`、HTTP 文本 `2 MiB`/二进制 `10 MiB`、WS `4` 连接。
  - **JVM 核**：桌面/服务端走 [NodeJsSandboxEngine.kt](../../core/plugin/src/main/java/com/mine/mio/core/plugin/NodeJsSandboxEngine.kt)（`node --permission` + `ManagedNodeRuntime` 自动托管 Node 22），Android 走 Jetpack `JavaScriptSandbox`（独立进程 V8，堆限 `64 MiB`）；池限 `8` 槽/`60s`（仅用于钩子与斜杠命令，工具/UI/Daemon 为每次冷启动，且 LRU 淘汰未检 `callMutex`）。
- **三级权限与 `mio.*` 宿主桥差异**：
  - 安装期 41 项权限分 `STANDARD` / `PRIVACY` / `HIGH_RISK`（Tier-3 需 `confirmHighRisk` 二次确认）。双核均已强制 `confirmHighRisk`、ZIP 体积/条目/符号链接防炸弹边界、逐跳 `http:<domain>`/`ws:<domain>` 白名单与 SSRF 防护，并在读取 Provider/MCP 桥接中脱敏 `apiKey`/`headersJson`（[plugin_host.rs](../../core-rs/crates/mio-kernel/src/plugin_host.rs) · [PluginNetworkGuard.kt](../../core/plugin/src/main/java/com/mine/mio/core/plugin/PluginNetworkGuard.kt) · [PluginConfigAndProviderApiImpl.kt](../../core/runtime/src/main/java/com/mine/mio/core/runtime/PluginConfigAndProviderApiImpl.kt)）。
  - **宿主桥覆盖实态**：Rust 已打通 `config`/`kv`/`log`/`http`/`ws`/`events`/`sessions`/`messages`/`assistants`/`models(只读)`/`agent`/`llm`/`media`/`voice`/`tools`/`memory`/`knowledge`/`presets`/`workenv`/`automation`/`skills(只读)`/`settings`/`stats`/`providers(只读)`/`mcp(只读)`/`backup`/`storage`/`debug`/`device`（[plugin_host_domain.rs](../../core-rs/crates/mio-kernel/src/plugin_host_domain.rs) · [plugin_host_extra.rs](../../core-rs/crates/mio-kernel/src/plugin_host_extra.rs)）；**Rust 暂缺 `mio.regex.*` 及多域写接口，双核均无 `mio.creation.*`**，且 `workenv`/`settings`/`stats` 方法签名在双核间尚未统一。

---

## 2. 4 合 1 统一技能目录与 MCP 全量扩展（双核能力分裂核对）

| 能力域 | Rust 核现态 | JVM 核现态 | 权威源码落点 |
|---|---|---|---|
| **4 合 1 技能目录（`/api/v1/skills/catalog`）** | ✅ 聚合 `local` + `plugin` + `mcp`（SEP-2640）+ `builtin`（25 组），统一 `skill://` URI，`skill_list`/`skill` 支持按 `source` 筛选与读子文件（注：项目技能未接零信任门） | ❌ 无 4 合 1 目录与 SEP-2640；支持自定义 + 插件 + 工作区 4 布局项目技能（完整 SnakeYAML + `FileWorkspaceTrustStore` SHA-256 零信任门） | [unified_skills.rs](../../core-rs/crates/mio-kernel/src/unified_skills.rs) · [SkillRepositoryImpl.kt](../../core/skill/src/main/java/com/mine/mio/core/skill/SkillRepositoryImpl.kt) · [ProjectSkills.kt](../../core/skill/src/main/java/com/mine/mio/core/skill/ProjectSkills.kt) |
| **MCP 传输协议与版本** | **Stateless HTTP（`2026-07-28`）** + Streamable HTTP（`2025-11-25`，含 404 自动重初始化与 `DELETE` 关会话）+ **常驻池化 Legacy SSE** + **常驻池化 Stdio** | **Stateless HTTP（`2026-07-28`）** + Streamable HTTP（`2025-11-25`）+ 持久 SSE；**无 Stdio** | [mcp.rs](../../core-rs/crates/mio-tools/src/mcp.rs) · [mcp_transport.rs](../../core-rs/crates/mio-tools/src/mcp_transport.rs) · [McpClient.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/mcp/McpClient.kt) |
| **MCP 扩展能力矩阵** | ✅ **Prompts** · ✅ **Resources 列表/读取** · ✅ **SEP-2640 Skills**（SHA-256 校验）· ✅ **MCP Apps**（`_meta.ui`/CSP/`ChatMessagePart.McpApp`）· ✅ **MCP Tasks** 轮询 · ✅ `tools/list` 游标分页 · ✅ **OAuth 2.1 PKCE**（带 `expires_at` 刷新与 401 自动重试） | ✅ **MCP Apps**（`_meta.ui`/CSP/`ChatMessagePart.McpApp`）· ✅ **MCP Tasks**（`io.modelcontextprotocol/tasks` 后台轮询）· ✅ `tools/list` 分页 + 多模态解析 + **OAuth 2.1 PKCE**；❌ 无 Prompts / Resources 列表 / SEP-2640 | [mcp_runtime.rs](../../core-rs/crates/mio-kernel/src/mcp_runtime.rs) · [mcp_skills.rs](../../core-rs/crates/mio-tools/src/mcp_skills.rs) · [mcp_oauth.rs](../../core-rs/crates/mio-kernel/src/mcp_oauth.rs) · [McpBackgroundTaskManager.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/mcp/McpBackgroundTaskManager.kt) |
| **插件斜杠命令** | 仅解析 `manifest.commands`，未接线执行 | ✅ `PluginSlashCommandBridge` 热同步接入 `/cmd` | [PluginSlashCommandBridge.kt](../../core/plugin/src/main/java/com/mine/mio/core/plugin/PluginSlashCommandBridge.kt) |

---

## 3. 工作区零信任钩子与受控 Code Mode（`code_exec`）

- **`.mio/hooks.json` 零信任门**：工作区钩子按 SHA-256 验签托管，超时上限 `120s` 且超时强杀；详见 [permissions-and-safety.md](permissions-and-safety.md) 与 [agent-loop-and-harness.md](agent-loop-and-harness.md)。
- **受控 QuickJS `code_exec`（仅 Rust）**：注册于 `agent` 工具组（[code_mode_tool.rs](../../core-rs/crates/mio-kernel/src/code_mode_tool.rs) · [code_mode.rs](../../core-rs/crates/mio-plugin/src/code_mode.rs)），在 `64 MiB` 堆 / `256 KiB` 栈的临时 QuickJS 隔离区内执行数据整理/多工具串联脚本（单次上限 `20` 次嵌套调用、禁递归调用 `code_exec`、无宿主机 FS 与网络直连；**严格失败关闭校验当前会话已开放工具集合，且所有嵌套工具输出统一经过 L1 外置膜 `maybe_spill`**）。
