> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：插件、生命周期钩子、技能与 MCP 扩展模块总览与目录导航

# 插件、钩子、技能与 MCP 扩展总览

Mio 提供四套开放扩展机制：Agent Plugins 1.0.0 插件、工作区命令钩子、Agent Skills 技能文件与 MCP 服务器。四套机制均由 Rust 核心（`mio-plugin`、`mio-agent`、`mio-tools`、`mio-kernel`）统一托管，并通过同一套 HTTP/SSE 协议向 Android、Desktop、Web 三端暴露。

---

## 一、模块文档导航

| 文档 | 覆盖范围 | 主要内容 |
|---|---|---|
| [sdk-and-permissions.md](sdk-and-permissions.md) | Agent Plugins 1.0.0 包规范、SDK 与权限分级 | `plugin.json`、`extension.json`、`mcp.json` 目录结构，30 个命名空间 / 107 个 `mio.*` JS API（对应 113 个 `__mio_*` 宿主原语），53 项 Tier-2/3 权限分类，QuickJS 沙盒，Daemon 守护进程与 `window.mioApp.invoke` 轻 UI 桥 |
| [hooks-and-skills.md](hooks-and-skills.md) | 生命周期钩子总线与统一技能系统 | 28 种 `HookEvent` 清单（16 种已发射、12 种预留未发射），4 路钩子执行顺序，`.mio/hooks.json` SHA-256 信任校验与 `16 KiB` 环境载荷上限，`SKILL.md` 按需加载与项目技能信任机制 |
| [mcp-runtime.md](mcp-runtime.md) | MCP 运行时、传输状态机与 OAuth 2.1 | 三代协议版本（`2026-07-28`、`2025-11-25`、`2024-11-05`），Stdio 常驻子进程池，Streamable HTTP/SSE 会话恢复，OAuth 2.1 鉴权，MCP Tasks/UI 扩展及 `Read` 到 `Unknown` 的权限升级规则 |

---

## 二、四套扩展机制的分工

```mermaid
flowchart LR
    Pkg["Agent Plugin 1.0.0 包 (plugin.json)"]
    Pkg --> Skills["skills/<name>/SKILL.md — 提示词指令与 allowed-tools 揭示"]
    Pkg --> Mcp["mcp.json — 声明式 Stdio/HTTP/SSE MCP 服务器"]
    Pkg --> Ext["com.mine.mio/ (extension.json + main.js + ui/) — QuickJS 工具、钩子、守护与轻 UI"]
    WsHook["工作区 <root>/.mio/hooks.json — SHA-256 信任校验的本地命令钩子"] --> Bus["AgentHookBus (28 种 HookEvent)"]
    Ext --> Bus
    Ext --> ToolPool["统一工具池 (按 Deferred 延迟暴露)"]
    Mcp --> ToolPool
    Skills --> ToolPool
```

| 扩展类型 | 载体与配置 | 运行位置 | 典型用途 | 权限与隔离边界 |
|---|---|---|---|---|
| **Agent Plugin 1.0.0** | 根目录 `plugin.json`（不兼容旧版 `manifest.json`）及可选 `com.mine.mio/` | Rust 内嵌 QuickJS 隔离实例池，可选后台 Daemon 任务 | IM 机器人（`qq_bot`、`telegram_bot`）、并行评审钩子（`parallel_review`）、自定义工具与面板 | 安装期按 Tier-1/2/3 分级提示与确认；运行期按权限白名单动态挂载 `mio.*` 方法 |
| **工作区 Hooks** | `<workspace_root>/.mio/hooks.json` | 经 `ProcessManager` 在工作区或 OS 沙箱内执行本地命令 | 工具调用前后自动执行格式化、静态检查或拦截高风险修改 | 默认拒绝（Fail-Closed）；首次加载或 SHA-256 变化后需经 `/api/v1/workspaces/{id}/hooks/trust` 人工确认 |
| **Agent Skills** | 全局技能目录、插件 `skills/` 或项目 `.agents/skills/` 下的 `SKILL.md` | 提示词按需注入，配合 `allowed-tools` 动态揭示工具 | 封装领域操作规程、代码规范与标准工作流 | 项目级 `SKILL.md` 校验 SHA-256 信任状态（当前尚缺独立的项目技能信任 HTTP 路由） |
| **MCP Servers** | 独立服务配置或插件内嵌 `mcp.json` | 外部 `Stdio` 子进程或远端 `HTTP` / `SSE` 服务 | 接入第三方工具、数据源、OAuth 2.1 鉴权服务与 MCP Apps 交互卡片 | `GUARDED` 模式下将远端声明的 `Read` 升为 `Unknown` 并要求审批；单条消息上限 `16 MiB` |

---

## 三、内置示例插件（`examples/plugins/`）

仓库内置 3 套可直接安装的 Agent Plugins 1.0.0 示例（同时包含源码目录与打包好的 `.zip`）：

- **[examples/plugins/parallel_review](../../examples/plugins/parallel_review)**
  - 声明 3 项权限：`agent.hooks`、`llm.complete`、`agent.run_task`。
  - 演示会话级 `opt_in` 钩子（`turn.before` / `turn.after`）、`Promise.all` 多路并行评审与 `mio.turn.reportActivity` 实时进度上报。
- **[examples/plugins/qq_bot](../../examples/plugins/qq_bot)**
  - 版本 v3.0.0，声明 11 项权限。
  - 演示常驻 Daemon（`on_start` / `on_poll` / `on_event` 与 WebSocket 连接）、3 个 AI 工具（`qq_list_targets`、`qq_send_message`、`qq_send_media`）以及内嵌技能 `skills/qq_style/SKILL.md`。
- **[examples/plugins/telegram_bot](../../examples/plugins/telegram_bot)**
  - 声明 10 项权限。
  - 演示 Daemon 长轮询、4 个 AI 工具（含语音消息发送）以及内嵌技能 `skills/telegram_style/SKILL.md`。
