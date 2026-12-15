# 插件、技能与 MCP 扩展体系

> **状态**：CANONICAL · **最后核对**：2026-12-15 · **覆盖范围**：Rust / JVM / Android / Desktop

本篇描述 Mio 当前的开放生态标准扩展架构（决策见 [ADR-0006](../adr/0006-open-plugin-and-skill-standards.md)）。

---

## 1. Agent Plugins 1.0.0 标准插件体系

- **包格式（零旧版 `manifest.json` 兼容包袱）**：
  - `plugin.json`：标准插件元数据、可选内置 `skills/` 目录与随包 `mcpServers` 声明；
  - `com.mine.mio/extension.json` + `com.mine.mio/main.js`：可选 Mio 扩展脚本、钩子、工具、常驻守护进程与独立 UI 声明。
- **沙箱运行时**：
  - **Rust 核**（[mio-plugin/src/lib.rs](../../core-rs/crates/mio-plugin/src/lib.rs)）：直接内嵌常驻 **QuickJS (`rquickjs`)**，零外部 Node.js 依赖，内置轻量 Web API Polyfill（`atob` / `btoa` / `TextEncoder` / `TextDecoder` / `URL` / `URLSearchParams`，见 [web_polyfills.rs](../../core-rs/crates/mio-plugin/src/web_polyfills.rs)），完整打通全量 `mio.*` 异步宿主桥（HTTP/WS/KV/LLM/Agent/Sessions/Providers/Models/Assistants/Presets/Regex/WorkEnv/Knowledge/Memory/Skills/MCP/Creation/Voice/Media/Backup/Storage/Debug/Device 等，见 [plugin_host.rs](../../core-rs/crates/mio-kernel/src/plugin_host.rs) · [plugin_host_extra.rs](../../core-rs/crates/mio-kernel/src/plugin_host_extra.rs) · [plugin_host_domain.rs](../../core-rs/crates/mio-kernel/src/plugin_host_domain.rs)）、常驻 Daemon 信号灯与 WebSocket 托管；
  - **JVM 核**：桌面/服务端走 `NodeJsSandboxEngine`（`node --permission`），Android 走 Jetpack `JavaScriptEngine`（V8）。
- **三档安全围栏与细粒度权限**：
  - 支持 `http:<domain>` 与 `ws:<domain>` 域名白名单；
  - 安装期严格分级：`STANDARD`、`PRIVACY`、`HIGH_RISK`（Tier-3 高危及 `agent.hooks` 必经 `confirmHighRisk` 二次确认与运行时权限拦截）；
  - 插件内调 `run_isolated_agent_task` 与工具桥严守审批与沙箱围栏，纯聊天模式不泄漏插件工具，且对模型/渠道密钥做统一脱敏。
- **官方可运行样例**：统一维护于 [examples/plugins/](../../examples/plugins/)（`qq_bot`、`telegram_bot`、`parallel_review` 源码与 `.zip` 产物），由 Rust 与 JVM 端到端测试直接加载验证。

---

## 2. 4 合 1 统一技能目录与 SEP-2640 Skills over MCP

- **统一渐进式披露**：`GET /api/v1/skills/catalog` 与 AI 工具 `skill_list` / `skill` 聚合四类来源，支持按需加载全文，避免提示词膨胀：
  1. **自定义技能**（节点 `skills/*/SKILL.md`）；
  2. **插件自带技能**（Agent Plugins `skills/`）；
  3. **MCP 技能**（官方 `SEP-2640` `io.modelcontextprotocol/skills` 扩展 + SHA-256 内容校验）；
  4. **内置工具组技能**。
- **MCP 全量扩展**：除基础 Tool 外，Rust 与客户端同步打通 MCP **Prompts**（模板列表与填参渲染）、**Resources**（资源列表与读取）、**SEP-2640 Skills**、**MCP Apps** 与 **OAuth PKCE**。

---

## 3. 工作区零信任钩子与受控 Code Mode

- **`.mio/hooks.json` 零信任门**：工作区自定义钩子首次发现或 SHA-256 变更后强制拦截，必须经用户显式信任（`POST /api/v1/workspaces/{id}/hooks/trust`）后才可执行，随时可一键撤销（`DELETE .../trust`）。
- **受控 QuickJS `code_exec`**：注册于 `agent` 工具组，在内存与执行步数受限的嵌入式 QuickJS 沙箱中运行短计算/数据整理脚本，仅放行当前会话已允许且已揭示（`ToolRevealRegistry`）的工具，无宿主机文件系统与网络直连权限。
