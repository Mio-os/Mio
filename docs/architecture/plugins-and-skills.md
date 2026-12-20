# 插件、技能与 MCP 扩展体系

> **状态**：CANONICAL · **最后核对**：2026-12-20 · **覆盖范围**：Rust / Android / Desktop

本篇描述 Mio 当前的开放生态标准扩展架构（决策见 [ADR-0006](../adr/0006-open-plugin-and-skill-standards.md)），覆盖 Rust 单核正式实现与三端 UI 的技能/工具边界。

---

## 1. Agent Plugins 1.0.0 标准插件体系

- **标准包格式**：
  - `plugin.json`（`$schema` 指向 `agent-plugins.org/schemas/1.0.0/`）：标准插件元数据、可选内置 `skills/<name>/SKILL.md` 与随包 `mcp.json`（`mcpServers` 自动注册为 `plugin::<pid>::<key>`）；
  - `com.mine.mio/extension.json` + `com.mine.mio/main.js` + 可选 `ui/`：Mio 扩展脚本、钩子、工具、常驻守护进程与独立 UI 声明；支持无 JS 的纯技能/MCP 社区包。
  - **Rust 正式核加载器**（[agent_plugin.rs](../../core-rs/crates/mio-plugin/src/agent_plugin.rs)）：严格实施 Agent Plugins 1.0.0 并拒绝旧 `manifest.json`，直接加载 [examples/plugins/](../../examples/plugins/)（`qq_bot`、`telegram_bot`、`parallel_review`）。
- **沙箱运行时、有界队列与内存上限**：
  - **QuickJS 常驻隔离池**（[quickjs_engine.rs](../../core-rs/crates/mio-plugin/src/quickjs_engine.rs)）：进程内嵌 `rquickjs` 隔离池（`max_isolates = 6`、空闲 TTL `300s`、淘汰前持 `try_lock` 核验、接 `shrink_memory` 驱逐空闲槽，单槽 `64 MiB` 堆 / `256 KiB` 栈），内置轻量 Web API Polyfill（[web_polyfills.rs](../../core-rs/crates/mio-plugin/src/web_polyfills.rs)）；KV `512 KiB`、HTTP 文本 `2 MiB`/二进制 `10 MiB`、WS `4` 连接。
  - **有界反压队列与 WebSocket 防护**（[ws_hub.rs](../../core-rs/crates/mio-plugin/src/ws_hub.rs) · [ws_bridge.rs](../../core-rs/crates/mio-plugin/src/ws_bridge.rs) · [daemon.rs](../../core-rs/crates/mio-plugin/src/daemon.rs)）：WebSocket 强制 `20s` 握手超时、`4 MiB` 消息 / `2 MiB` 帧上限、`2s` Close/Pong 发送超时、锁内 TOCTOU 配额复查，出站命令队列（`WS_CMD_QUEUE_CAPACITY = 256`）与守护事件队列（`PLUGIN_EVENT_QUEUE_CAPACITY = 512`）全部采用有界 `mpsc::channel` + `try_send` 告警降级，并配 `CancellationToken` 确保队列打满时仍可瞬时关停连接。
- **三级权限、`mio.*` 宿主桥与生命周期联清**：
  - 安装期 41 项权限分 `STANDARD` / `PRIVACY` / `HIGH_RISK`（Tier-3 需 `confirmHighRisk` 二次确认）。强制校验 ZIP 体积/条目/符号链接防炸弹边界、逐跳 `http:<domain>`/`ws:<domain>` 白名单与 SSRF 防护，在读取 Provider/MCP 桥接中脱敏 `apiKey`/`headersJson`，`__mio_voice_asr` 封顶 `36 MiB` base64 并在所有记忆/知识/自动化/工作区写桥接成功后广播 `ServerEvent::Invalidate`（[plugin_host.rs](../../core-rs/crates/mio-kernel/src/plugin_host.rs) · [plugin_host_domain.rs](../../core-rs/crates/mio-kernel/src/plugin_host_domain.rs) · [plugin_host_extra.rs](../../core-rs/crates/mio-kernel/src/plugin_host_extra.rs)）。
  - 停用/重启/卸载插件（[kernel_accessors.rs](../../core-rs/crates/mio-kernel/src/kernel_accessors.rs)）及编辑/删除 MCP 配置（[routes/workenv.rs](../../core-rs/crates/mio-server/src/routes/workenv.rs)）均立即 `mcp_runtime.invalidate(&srv_id)`（删除/卸载同步 `clear_oauth`），杜绝孤儿 STDIO 子进程、遗留 SSE 流与幽灵工具缓存。

---

## 2. 技能体系（SKILL.md / Skills over MCP）与工具页边界

| 能力域 | Rust 正式核现态 | 双端 UI 归属与呈现 | 权威源码落点 |
|---|---|---|---|
| **统一技能目录（`/api/v1/skills/catalog`）** | 后端聚合 `local`（用户自定义 `SKILL.md`）+ `plugin`（插件附带技能）+ `mcp`（SEP-2640 远端技能）+ `builtin`（25 个内置工具组渐进披露描述），供模型经 `skill_list`/`skill` 按 `skill://` URI 渐进加载 | **技能页**（Android [SkillListScreen.kt](../../feature/skill/src/main/java/com/mine/mio/feature/skill/SkillListScreen.kt) / Desktop [SkillsSection.tsx](../../desktop/src/features/skill/SkillsSection.tsx)）仅展示真正属于「技能」的知识/操作包（自定义 `SKILL.md`、内置 `SKILL.md`、插件技能与 MCP 远端技能）；**内置工具组（`builtin`）归属工具页**，严禁混入技能列表 | [unified_skills.rs](../../core-rs/crates/mio-kernel/src/unified_skills.rs) · [SkillListViewModel.kt](../../feature/skill/src/main/java/com/mine/mio/feature/skill/SkillListViewModel.kt) |
| **MCP 传输协议与版本** | **Stateless HTTP（`2026-07-28`）** + Streamable HTTP（`2025-11-25`，含 404 自动重初始化与 `DELETE` 关会话）+ **常驻池化 Legacy SSE** + **常驻池化 Stdio** | 统一由工具页 MCP 子页管理连接、刷新工具与 OAuth 授权 | [mcp.rs](../../core-rs/crates/mio-tools/src/mcp.rs) · [mcp_transport.rs](../../core-rs/crates/mio-tools/src/mcp_transport.rs) |
| **MCP 扩展能力矩阵** | ✅ **Prompts** · ✅ **Resources 列表/读取** · ✅ **SEP-2640 Skills**（SHA-256 校验）· ✅ **MCP Apps**（`_meta.ui`/CSP/`ChatMessagePart.McpApp`）· ✅ **MCP Tasks** 轮询 · ✅ `tools/list` 游标分页 · ✅ **OAuth 2.1 PKCE**（带 `expires_at` 刷新与 401 自动重试） | Android/Desktop 均支持 MCP 远端技能校验预览与 MCP Apps 隔离沙箱渲染 | [mcp_runtime.rs](../../core-rs/crates/mio-kernel/src/mcp_runtime.rs) · [mcp_skills.rs](../../core-rs/crates/mio-tools/src/mcp_skills.rs) · [mcp_oauth.rs](../../core-rs/crates/mio-kernel/src/mcp_oauth.rs) |

---

## 3. 工作区零信任钩子与受控 Code Mode（`code_exec`）

- **`.mio/hooks.json` 零信任门**：工作区钩子按 SHA-256 验签托管，读取文件封顶 `512 KiB`（失败关闭），超时上限 `120s` 且超时强杀；详见 [permissions-and-safety.md](permissions-and-safety.md) 与 [agent-loop-and-harness.md](agent-loop-and-harness.md)。
- **受控 QuickJS `code_exec`**：注册于 `agent` 工具组（[code_mode_tool.rs](../../core-rs/crates/mio-kernel/src/code_mode_tool.rs) · [code_mode.rs](../../core-rs/crates/mio-plugin/src/code_mode.rs)），在 `64 MiB` 堆 / `256 KiB` 栈的临时 QuickJS 隔离区内执行数据整理/多工具串联脚本（单次上限 `20` 次嵌套调用、禁递归调用 `code_exec`、无宿主机 FS 与网络直连；**严格失败关闭校验当前会话已开放工具集合，且所有嵌套工具输出统一经过 L1 外置膜 `maybe_spill`**）。

---

## 4. 功能文件簇映射表（Feature File-Cluster Map）

| 功能文件簇 | 核心文件落点 | 职责与安全不变量 |
|---|---|---|
| **Agent Plugins 运行时与安装簇** | [agent_plugin.rs](../../core-rs/crates/mio-plugin/src/agent_plugin.rs) · [quickjs_engine.rs](../../core-rs/crates/mio-plugin/src/quickjs_engine.rs) · [quickjs_helpers.rs](../../core-rs/crates/mio-plugin/src/quickjs_helpers.rs) · [preamble.rs](../../core-rs/crates/mio-plugin/src/preamble.rs) · [web_polyfills.rs](../../core-rs/crates/mio-plugin/src/web_polyfills.rs) · [kv_store.rs](../../core-rs/crates/mio-plugin/src/kv_store.rs) · [store_fs.rs](../../core-rs/crates/mio-plugin/src/store_fs.rs) · [ws_hub.rs](../../core-rs/crates/mio-plugin/src/ws_hub.rs) · [daemon.rs](../../core-rs/crates/mio-plugin/src/daemon.rs) · [host_bridge.rs](../../core-rs/crates/mio-plugin/src/host_bridge.rs) | 严格解析 Agent Plugins 1.0.0、ZIP 炸弹/符号链接防穿越、有界读盘与原子落盘（`read_to_string_bounded`/`atomic_write_bytes`）、QuickJS 隔离池与有界队列（WS `256` / 守护事件 `512`）。 |
| **插件宿主桥与双端配置隔离簇** | [plugin_host.rs](../../core-rs/crates/mio-kernel/src/plugin_host.rs) · [plugin_host_domain.rs](../../core-rs/crates/mio-kernel/src/plugin_host_domain.rs) · [plugin_host_extra.rs](../../core-rs/crates/mio-kernel/src/plugin_host_extra.rs) · [plugin_host_helpers.rs](../../core-rs/crates/mio-kernel/src/plugin_host_helpers.rs) · [plugin_host_messages.rs](../../core-rs/crates/mio-kernel/src/plugin_host_messages.rs) · [plugin_host_tools.rs](../../core-rs/crates/mio-kernel/src/plugin_host_tools.rs) · [PluginConfigPanel.tsx](../../desktop/src/features/tools/PluginConfigPanel.tsx) · [PluginUiPanel.tsx](../../desktop/src/features/tools/PluginUiPanel.tsx) · [PluginDetailViewModel.kt](../../feature/tools/src/main/java/com/mine/mio/feature/tools/PluginDetailViewModel.kt) | 41 项权限校验与密钥脱敏；切换节点或切换插件瞬间同步清空 `values`/`_configValues` 并以 `useClientScope` + `useLayoutEffect` + `iframe` 身份双向守卫，杜绝跨插件/跨节点凭据与 RPC 回包串味。 |
| **MCP 运行时、传输与 OAuth 簇** | [mcp.rs](../../core-rs/crates/mio-tools/src/mcp.rs) · [mcp_transport.rs](../../core-rs/crates/mio-tools/src/mcp_transport.rs) · [mcp_skills.rs](../../core-rs/crates/mio-tools/src/mcp_skills.rs) · [mcp_runtime.rs](../../core-rs/crates/mio-kernel/src/mcp_runtime.rs) · [mcp_oauth.rs](../../core-rs/crates/mio-kernel/src/mcp_oauth.rs) · [routes/mcp_runtime.rs](../../core-rs/crates/mio-server/src/routes/mcp_runtime.rs) | Stateless/Streamable/Legacy SSE/Stdio 连接池、9 操作 401 刷新重试与 OAuth 元数据/Token SSRF 协议校验。 |
| **统一技能目录与受控脚本簇** | [skills.rs](../../core-rs/crates/mio-tools/src/skills.rs) · [unified_skills.rs](../../core-rs/crates/mio-kernel/src/unified_skills.rs) · [unified_skills_catalog.rs](../../core-rs/crates/mio-kernel/src/unified_skills_catalog.rs) · [code_mode_tool.rs](../../core-rs/crates/mio-kernel/src/code_mode_tool.rs) · [workspace_hooks.rs](../../core-rs/crates/mio-kernel/src/workspace_hooks.rs) · [SkillsSection.tsx](../../desktop/src/features/skill/SkillsSection.tsx) · [SkillListViewModel.kt](../../feature/skill/src/main/java/com/mine/mio/feature/skill/SkillListViewModel.kt) | 统一聚合 `local`/`plugin`/`mcp` 技能供 `skill_list`/`skill` 渐进揭露（`SkillStore` 目录遍历采用 `symlink_metadata` + `10,000` 条目封顶，文件读取封顶 `2 MiB`），UI 严格剥离内置工具组；`code_exec` 与 `.mio/hooks.json` 均失败关闭。 |
