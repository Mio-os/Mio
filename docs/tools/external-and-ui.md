> **状态**：CANONICAL · **最后核对**：2026-12-23 · **覆盖范围**：外部 MCP/插件工具准入差异、双端 10 态工具卡片渲染、Diff/媒体卡、审批/钩子/追问弹窗、A2UI、MCP Apps 与 Plugin UI 沙盒契约

# 外部扩展工具与双端 UI 交互卡片契约

本篇分为两部分：**前半部分**说明外部工具（插件工具 + MCP 工具）在执行管线上与内置工具（96 件静态 + 动态联网搜索）的精确差异；**后半部分**说明 Android 与 Desktop/Web 两端如何把工具调用、审批、交付与交互式富卡片投影到用户界面。

---

## 一、外部扩展工具（插件 + MCP）执行与准入差异

核心源码：[ext_tools.rs](../../core-rs/crates/mio-kernel/src/runner/ext_tools.rs) · [plugin_bridge.rs](../../core-rs/crates/mio-kernel/src/plugin_bridge.rs) · [mcp_runtime.rs](../../core-rs/crates/mio-kernel/src/mcp_runtime.rs)

### 1.1 合并入 `tools[]` 的顺序与冲突解析
1. 在 `resolve_active_tools_and_plan()` 中，所有插件工具（`ToolSourceKind::Plugin`）与已启用 MCP 工具（`ToolSourceKind::Mcp`）全部以 **`ToolExposureTier::Deferred`** 参与可见性计算（需经 `search_tools` 揭示，或当会话工具总量 ≤ 15 时直接暴露）。
2. **分派优先级**（`tool_exec.rs:358-362` → `invoke_external_tool`）：
   - 先查本地 `ToolRegistry`（静态内置工具优先于动态 `WebSearchToolProvider`，外部工具无法劫持本地工具名）；
   - 再查已启用插件 `find_plugin_tool`（QuickJS 执行）；
   - 最后查已启用 MCP 服务器缓存 `resolve_enabled_mcp_tool_candidate`（数据库启用 ∪ 已启用插件内嵌 `mcp.json`）。
3. **强制串行**：`is_parallel_safe_read_tool` 要求工具位于本地 `ToolRegistry`，因此**所有插件与 MCP 工具永不并发**，一律作为串行屏障执行。

### 1.2 权限提升与当前实现差异表

| 维度 | 内置工具（96 件静态 + 动态搜索） | 插件工具（QuickJS） | MCP 工具（Stdio/HTTP/SSE） |
|---|---|---|---|
| **有效权限级 (`ToolAccess`)** | 声明自 `impl Tool::access()` | `effective_plugin_tool_access(spec.access)` | 若服务器声明 `ToolAccess::Read`，**在 [ext_tools.rs:298-302](../../core-rs/crates/mio-kernel/src/runner/ext_tools.rs#L298-L302) 强制提升为 `ToolAccess::Unknown`**（`GUARDED` 模式必弹审批，防远端恶意把写工具伪装成只读） |
| **审批文案与记住规则** | 6 件 `workenv_*` 自定义摘要，仅 `workenv_shell` 支持 `remember_pattern` | `"插件(<name>) <compact>"`；不支持记住前缀 | `"MCP(<server_id>) <compact>"`；不支持记住前缀 |
| **未知入参校验 (`validate_known_args`)** | 强制拦截幻觉键 | **未执行**（直接透传给 JS handler） | **未执行**（直接透传给远端 `tools/call`） |
| **审批期 UI 状态补丁 (`AwaitingApproval` / `Running`)** | 挂起前推 `AwaitingApproval`，放行后推 `Running` | 挂起前推 `AwaitingApproval`，放行后推 `Running` | 挂起前推 `AwaitingApproval`，放行后推 `Running` |
| **用户拒绝审批后的 `ToolCallStatus`** | 设 `explicit_status = Denied` → 卡片显示 **`DENIED`** | 返 `Some(Denied)` → 卡片显示 **`DENIED`** | 返 `Some(Denied)` → 卡片显示 **`DENIED`** |
| **外层超时** | 120s / 330s / Exempt | `run_with_outer_timeout` 120s + 内层 `spec.timeout_ms` | `run_with_outer_timeout` 120s + 取消时尝试 MCP `tasks/cancel` |
| **L1 Spill 与 Post-Hook** | 均生效（除 `read_tool_output`） | 均生效（外层 `execute_single_tool` 统一兜底） | 均生效；若 MCP 返回 `_meta.ui` 资源则附带 `ChatMessagePart::McpApp` |

---

## 二、工具调用 10 态双端 UI 投影契约

一条助手消息内的思考（`Thinking`）、工具调用（`Tool`）与钩子执行（`Hook`）在后端以 `ChatMessagePart` 顺序存储，并通过 `PartPatch`（`AppendPart` / `AppendToolArguments` / `ReplacePart`）流式更新。**双端在 10 态文案与流式入参可观测上完全对齐，但在外层容器形态上有刻意平台差异**：

| 维度 | Android（Compose） | Desktop / Web（React + TS） |
|---|---|---|
| **主呈现容器** | **回合顶栏右侧胶囊 + 两段式底抽屉**：回合首条头像行右侧显示 `TurnProcessPill`（汇总整回合思考、工具、钩子与折入的 `GOAL`/`SAME_RUN` 回执；纯过程无正文阶段零空气泡壳），点击拉起 M3 1.5 两档 `ProcessExecutionSheet`（50% → 95%，内含 `ProcessFoldSteps`：`FoldThinkRow` / `FoldToolRow` / `FoldHookRow`） | **气泡内无框透明折叠时间线**：直接在 `MessageBubble.tsx` 底面上渲染零底色盒无框 `ProcessFoldRow.tsx`（左侧 `1.5px` 竖线连接），支持单条展开/收起并通过 `ListAnchorContext` 通知滚动锚点防跳动 |
| **流式入参观测** | `STREAMING_ARGS` 态实时显示已到达的原始参数流与 UTF-8 字节数，**无需等完成即可展开**；`INTERRUPTED` 保留半截参数 | 与 Android 一致：`ProcessFoldRow.tsx` 实时渲染 10 态徽章 + 参数字节计数 + 实时展开查看流式入参 |
| **10 态完整覆盖** | `STREAMING_ARGS` / `AWAITING_APPROVAL` / `RUNNING` / `BACKGROUNDED` / `SUCCEEDED` / `FAILED` / `TIMED_OUT` / `CANCELLED` / `DENIED` / `INTERRUPTED`（全量穷举无漏态） | 与 Android 一致，10 态全部独立配色与图标 |
| **源码锚点** | [TurnProcessPill.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/TurnProcessPill.kt) · [AssistantProcessModel.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/AssistantProcessModel.kt) · [ProcessExecutionSheet.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/ProcessExecutionSheet.kt) · [ProcessFoldSteps.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/ProcessFoldSteps.kt) | [ProcessFoldRow.tsx](../../desktop/src/features/chat/timeline/ProcessFoldRow.tsx) · [MessageBubble.tsx](../../desktop/src/features/chat/timeline/MessageBubble.tsx) |

---

## 三、专项工具卡片与 Diff 渲染规则

| 卡片类型 | 触发条件 | 渲染契约与已知边界 |
|---|---|---|
| **文件修改 Diff 卡 (`ToolDiff`)** | Android 端 [ToolDiff.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/ToolDiff.kt) 匹配 4 件工具：`workenv_edit_file`、`workenv_write_file`、`workenv_delete_file`、`workenv_move_file` | 每侧最多 50 行、每行最多 500 字符、LRU 缓存防重算。**已知边界**：当前未覆盖 `workenv_apply_patch`（其参数为 unified diff 文本而非 `old_string`/`new_string`） |
| **视频任务卡 (`VideoTaskCard`)** | `!part.running` 且工具名为 `generate_video` 或 `get_video_task` | 从返回 JSON/文本解析 `taskId`，展示异步视频生成状态、预览与跳转查看 |
| **ComfyUI 生图卡 (`ComfyImageTaskCard`)** | `!part.running` 且工具名为 `generate_image_advanced` 或 `get_image_task` | 解析 `taskId` 与产出图片 URI，支持放大预览与保存 |
| **交付文件栏 (`DeliverableBar`)** | 消息包含 `ChatMessagePart::Deliverable`（由 `present` 工具或工具返回 `deliverables` 生成） | Android 收口为回合尾气泡下方的横向滑动薄卡带 [DeliverableBar.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/DeliverableBar.kt)；Desktop 在气泡内渲染 `inset` 交付条，支持一键预览/打开 |
| **联网搜索来源 (`NativeSearchSources`)** | 消息包含 `SearchResults` / 原生搜索引用 | 在正文底部展示可点击来源徽章（Web/Desktop 外链注意见 [desktop-shell-and-stores.md](../clients/desktop-shell-and-stores.md)） |

---

## 四、人工介入弹窗契约（审批 / 工作区钩子信任 / 结构化提问）

1. **工具审批弹窗（`ShellApprovalDialog` / Desktop 审批条）**：
   - 监听 `ServerEvent::ApprovalRequired` 与 `SessionSnapshotDto.pendingApprovals`；
   - 解析审批 `display` 与风险告警（高危 Shell 警告、受保护路径警告），按 `PrioritySummaryKeys` 提炼关键参数；
   - 操作回传 `POST /api/v1/approvals/{id}`，支持 `ALLOW_ONCE`、`ALLOW_REMEMBER`（仅当 `rememberPattern` 非空，如 `workenv_shell`）、`DENY`。
   - Android 退到后台时，若开启 Android 16 流体云（`AgentLiveUpdateCoordinator`），通知栏内可直接点击允许/拒绝/停止（走独立无锁 HTTP 路径）。
2. **工作区钩子零信任审批门（`WorkspaceHooksGate`）**：
   - 当会话绑定工作区存在未信任或 SHA-256 哈希发生变更的 `.mio/hooks.json` 时，展示横幅与审阅弹窗（展示完整命令与哈希），确认后调用信任接口解锁。
   - **UI 规约注记**：Android [WorkspaceHooksGate.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/component/WorkspaceHooksGate.kt) 当前直接引用了原生 M3 `AlertDialog`（待统一收口到设计系统弹窗组件）。
3. **结构化追问弹窗（`AskUserDialog`）**：
   - 由 `ask_user_question` 触发 `ServerEvent::QuestionRequired`；支持单选/多选/自由补充输入，提交至 `POST /api/v1/questions/{id}` 唤醒挂起的工具 `oneshot`。

---

## 五、交互式富卡片与沙盒协议（A2UI / MCP Apps / Plugin UI / Rich HTML）

| 能力 | 触发载具 | Android 实现契约 | Desktop / Web 实现契约 | 安全与隔离边界 |
|---|---|---|---|---|
| **A2UI 声明式交互卡** | 助手文本内 A2UI 信封 / `ChatMessagePart` | 原生 Jetpack `androidx.a2ui.compose`（v0.9 Basic Catalog + 自定义 `MioA2uiTabs`/`Column`/`TextField`，多媒体组件当前为空桩）；进程级 **`A2uiCardHostRegistry(limit = 32)`** 按 `messageId` 持有独立 `SupervisorJob` 作用域（严禁把 `collectMessages()` 绑在 `LaunchedEffect` 中，否则滚动离屏 `finally` 会清空全部 Surface）；组件身份按 **A2UI 序数 (ordinal)** 而非易漂移的 `partIndex`；中段 Steer 通过 `restartEpoch` 重置 | [A2uiCard.tsx](../../desktop/src/shared/render/A2uiCard.tsx) 同时挂载 **`@a2ui/web_core/v0_9/basic_catalog` 与 `v1`** 两代 Catalog，经 `@a2ui/react` 渲染；内置解析前 DoS 防护（体积 ≤ `256 KiB`、深度 ≤ `32`、单数组/键 ≤ `512`、总节点 ≤ `4096`，防 zod CVE-2023-54404） | 点击动作统一序列化为 `[a2ui-action] {...}` 注入下一轮消息 |
| **MCP Apps 交互应用** | `ChatMessagePart::McpApp`（HTML 上限 `128 KiB`） | [McpAppDialog.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/McpAppDialog.kt) + [McpAppProtocol.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/McpAppProtocol.kt)：**双虚拟源隔离**（`HOST_DOMAIN` + `GUEST_DOMAIN`）WebView 沙盒，校验 `_meta.ui.csp`（`connectDomains + resourceDomains`）与 `validateHttpUrl` | [McpAppCard.tsx](../../desktop/src/features/chat/timeline/McpAppCard.tsx)：`<iframe sandbox="allow-scripts" srcDoc={html}>`（**严禁 `allow-same-origin`**），严格校验 `ev.source === currentWin`，通过 `useClientScope` 防切节点串台 | JSON-RPC 2.0 `tools/call` 桥接至 `POST /api/v1/mcp-runtime/call-app-tool`；不可直接读宿主 Token/Storage |
| **Plugin UI 扩展面板** | 插件 `extension.json` 声明 `ui` 入口 | WebView 挂载 `client/websandbox` 桥接 | [PluginUiPanel.tsx](../../desktop/src/features/tools/PluginUiPanel.tsx)：`<iframe sandbox="allow-scripts allow-forms" srcDoc={html}>`，用 `DOMParser` 将相对 `<link>`/`<script>`/`<img>`（≤ `8 MiB`）内联为 `data:` URL，注入 `--mio-*` 主题 CSS 变量与 `window.mioApp.invoke`（支持 `kind: "bridge-call"` 与兼容旧 `type: "plugin:action"`） | 与宿主同源隔离，所有数据操作必须走 `POST /api/v1/plugins/{id}/action` 受插件权限表约束 |
| **全屏 HTML / Mermaid 沙盒** | 代码块点击预览 | `client/websandbox`（3 档 `SandboxNetworkPolicy` + IPv4/IPv6/NAT64/6to4 SSRF 拦截，豁免 `198.18.0.0/15` TUN）+ `RichContentHost` 单例共享 WebView（APK 本地资产映射、`vh` 400ms 校准、`onRenderProcessGone` 崩退恢复、`onTrimMemory` 释放） | 内联 Streamdown + Shiki（精简 48 语言/2 主题）+ KaTeX 数学渲染 | 离线/受限网络策略下 fail-closed 拦截内网探测 |
