# 插件、钩子、技能与 MCP 扩展手册

本手册记录 Mio 的四大开放扩展机制——Agent Plugins 1.0、工作区生命周期钩子、`SKILL.md` 技能系统与 MCP 运行时（工具开发配方见 [tool-and-bridge](../../.agents/skills/tool-and-bridge/SKILL.md)）。

---

## 1. Agent Plugins 1.0（QuickJS / Daemon）

- **统一扩展运行时（`core/crates/mio-plugin`）**：同一插件包（含 `plugin.json`）在 Windows / Linux / Android 全端通用；支持嵌入式 QuickJS 轻量脚本与独立 Daemon 进程两种运行形态。
- **官方示例包（`examples/plugins/`）**：
  - [parallel_review](../../examples/plugins/parallel_review/README.md)：展示 `opt_in` 按需钩子、`Promise.all` 并发 `mio.llm.complete` / `mio.agent.runTask` 与 `mio.turn.reportActivity`；
  - [qq_bot](../../examples/plugins/qq_bot/README.md) 与 [telegram_bot](../../examples/plugins/telegram_bot/README.md)：展示远程终端信号灯驱动、自动化回推、插话、多模态媒体回发与主动推送工具。
- **插件权限隔离**：插件宿主工具经 `plugin_host_tools` 接入，必须服从与主 Runner 100% 一致的 `Tool::effective_access(&args)` 裁决，且不可借 `owner_group` 或 `ToolRevealRegistry` 绕过会话 `localTools` 白名单。

## 2. 工作区生命周期钩子（Hooks）

- **注入环境变量**：内核触发工作区 Hook 子进程时仅注入只读变量 `MIO_HOOK_EVENT`、`MIO_HOOK_PAYLOAD`（JSON 载荷上限 `16 KiB`）与 `MIO_HOOK_TOOL`。
- **`ToolBefore` 防蒙蔽红线**：若 `ToolBefore` Hook 改写工具参数为非 JSON `Object`，内核必须安全阻断或一致生效，严禁蒙蔽下游 Hook 却仍按原始参数执行。
- **IDE/Agent 开发期钩子（`.agents/hooks.json`）**：当前仓库默认未启用；如需新建须遵守 [write-hook-or-gate.md](../../.agents/skills/skill-author/references/write-hook-or-gate.md) 中的 Antigravity 宿主实测协议（`camelCase protojson`、`PreToolUse` 硬阻断必须 `exit 0` + `{"decision": "deny"}` 防 `fail-open`、`name+command` SHA-256 指纹追踪）。

## 3. 工作区 `SKILL.md` 技能规范

- **渐进披露**：目录结构仅允许 `SKILL.md`（核心路由与硬门禁，建议精炼可读）与单层 `references/*.md`（及按需 `scripts/`、`assets/`），禁止平铺冗长文档冲爆上下文。
- **零信任指纹与 XML 防逃逸**：工作区加载的第三方技能必须通过整包 SHA-256 信任确认（反洗白与总字节上限详见 [sandbox-and-security.md](sandbox-and-security.md)）；注入系统提示词的 `<available_skills>` 节点内容须转义闭合标签防止 XML 边界逃逸。

## 4. MCP 运行时（含 OAuth 2.1 与 MCP Apps）

- **命名空间隔离与防劫持**：外部 MCP 工具统一以 `<server>__<tool>` 双下划线前缀注册；内核强制校验 MCP URI 归属与保留前缀冲突，禁止冒充内置核心工具。
- **无状态会话与超长输出分页**：处理无状态外部请求时为**每次请求新建无状态 MCP 实例（per-request stateless instance）**隔离上下文防凭证串线；单次返回超过 `agentLimits.spillThresholdChars`（`32000` 字符，或 `>25K` 分页门槛）时自动落盘并按头尾片段 + 二分偏移指引按需读取。
