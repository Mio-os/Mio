> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：`docs/plugins/` 插件、生命周期钩子、技能与 MCP 扩展生态总览与目录导航

# 插件、钩子、技能与 MCP 扩展模块总览

本目录集中说明 Mio 的 **4 套开放扩展机制**如何协作、各自的安全边界与完整开发契约。所有扩展均在 Rust 真核（`mio-plugin` / `mio-agent` / `mio-tools` / `mio-kernel`）内统一托管，通过同一 HTTP/SSE 协议向 Android、Desktop、Web 三端呈现。

---

## 一、模块文档目录

| 文档 | 覆盖范围 | 核心内容 |
|---|---|---|
| [sdk-and-permissions.md](sdk-and-permissions.md) | **Agent Plugins 1.0.0 包规范、SDK 与权限矩阵** | `plugin.json` + `extension.json` + `mcp.json` 目录格式、30 命名空间 / 107 个 `mio.*` JS API（113 `__mio_*` 原语）、53 项 Tier-2/3 权限分类、QuickJS 沙盒、Daemon 守护进程与 `window.mioApp.invoke` 轻 UI 桥 |
| [hooks-and-skills.md](hooks-and-skills.md) | **生命周期钩子总线与统一技能系统** | 28 种 `HookEvent` 全清单（精确标清 16 活 / 12 未发射）、4 路钩子执行顺序、`.mio/hooks.json` 零信任指纹与 `16 KiB` 限额、`SKILL.md` 渐进加载与项目技能信任门禁 |
| [mcp-runtime.md](mcp-runtime.md) | **MCP 运行时、传输状态机与 OAuth 2.1** | 3 代协议版本（`2026-07-28` / `2025-11-25` / `2024-11-05`）、Stdio 常驻子进程池、Streamable HTTP/SSE 断线重初始化、MCP Tasks/UI 扩展、`Read → Unknown` 安全升级 |

---

## 二、四套扩展机制怎么分工？（不混淆原则）

```mermaid
flowchart LR
    Pkg["Agent Plugin 1.0.0 压缩包 (plugin.json)"]
    Pkg --> Skills["skills/<name>/SKILL.md<br/>(提示词指令 + allowed-tools 揭示)"]
    Pkg --> Mcp["mcp.json<br/>(声明式 Stdio/HTTP/SSE MCP 服务器)"]
    Pkg --> Ext["com.mine.mio/extension.json + main.js + ui/<br/>(Mio QuickJS 扩展: 工具/钩子/守护/设置/轻 UI)"]
    WsHook["工作区 <root>/.mio/hooks.json<br/>(零信任 SHA-256 确认的本地命令钩子)"] --> Bus["AgentHookBus (28 HookEvent)"]
    Ext --> Bus
    Ext --> ToolPool["统一工具可见池 (均按 Deferred 延迟暴露)"]
    Mcp --> ToolPool
    Skills --> ToolPool
```

| 扩展类型 | 载体与标准 | 运行位置 | 典型用途 | 安全围栏 |
|---|---|---|---|---|
| **Agent Plugin 1.0.0** | 根目录 `plugin.json`（严格拒绝旧版 `manifest.json`）+ 可选 `com.mine.mio/` | Rust 内嵌 QuickJS 隔离体池 + 可选 Daemon 协程 | 聊天机器人（`qq_bot`/`telegram_bot`）、并行评审钩子（`parallel_review`）、自定义工具与面板 | 安装期三档风险评估（Tier-1/2/3 二次确认）；按权限白名单动态绑定 `mio.*` 方法 |
| **工作区 Hooks** | `<workspace_root>/.mio/hooks.json` | 经 `ProcessManager` 在工作区/OS 沙箱内执行命令 | 在工具调用前后自动跑格式化、安全检查或拦截危险修改 | **零信任 Fail-Closed**：首次或 SHA-256 变更后必须经 `/api/v1/workspaces/{id}/hooks/trust` 人工确认 |
| **Agent Skills** | 全局技能目录 / 插件 `skills/` / 项目 `.agents/skills/` 下的 `SKILL.md` | 提示词按需注入 + `allowed-tools` 揭示 | 把领域 SOP、代码规范、工作流封装成可复用技能 | 项目级 `SKILL.md` 走 SHA-256 零信任校验（注意：当前尚缺独立信任 HTTP 路由） |
| **MCP Servers** | 独立配置或插件内嵌 `mcp.json` | 外部进程（Stdio）或远端 HTTP/SSE 服务 | 接入第三方工具、数据源、OAuth 鉴权服务与 MCP Apps 交互 UI | `GUARDED` 模式下强制将远端声明的 `Read` 升格为 `Unknown` 必须审批；单消息硬限 `16 MiB` |

---

## 三、官方样例对照（`examples/plugins/`）

仓库内置 3 套完整可安装的 Agent Plugins 1.0.0 样例（源码目录 + `.zip` 成品）：

- [examples/plugins/parallel_review](../../examples/plugins/parallel_review)：3 权限（`agent.hooks`、`llm.complete`、`agent.run_task`），演示 `opt_in` 钩子（`turn.before` / `turn.after`）、`Promise.all` 并行评审与 `mio.turn.reportActivity`。
- [examples/plugins/qq_bot](../../examples/plugins/qq_bot)：v3.0.0，11 权限，演示长驻 Daemon（`on_start`/`on_poll`/`on_event` + WebSocket）、3 个 AI 工具（`qq_list_targets`/`qq_send_message`/`qq_send_media`）与内嵌 `skills/qq_style/SKILL.md`。
- [examples/plugins/telegram_bot](../../examples/plugins/telegram_bot)：10 权限，演示 Daemon 长轮询、4 个 AI 工具（含语音发送）与内嵌 `skills/telegram_style/SKILL.md`。
