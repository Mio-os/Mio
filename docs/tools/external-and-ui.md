> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：外部 MCP 与插件工具准入差异、客户端 10 态工具卡片、Diff 与媒体卡、审批弹窗及交互式沙盒卡片契约

# 外部扩展工具与客户端 UI 交互卡片契约

本文档前半部分说明外部工具（插件工具与 MCP 工具）在准入、审批及执行管线上与内置工具的差异；后半部分说明 Android（Compose）与 Desktop / Web（React + TypeScript）客户端如何渲染工具状态、审批弹窗与交互式沙盒卡片。

---

## 一、外部扩展工具（插件 + MCP）准入与执行差异

相关源码：[ext_tools.rs](../../core-rs/crates/mio-kernel/src/runner/ext_tools.rs) · [plugin_bridge.rs](../../core-rs/crates/mio-kernel/src/plugin_bridge.rs) · [mcp_runtime.rs](../../core-rs/crates/mio-kernel/src/mcp_runtime.rs)

### 1.1 暴露层级与分派优先级

- **统一按 `Deferred` 参与暴露**：在 `resolve_active_tools_and_plan()` 中，所有插件工具（`ToolSourceKind::Plugin`）与已启用 MCP 工具（`ToolSourceKind::Mcp`）均归入 `ToolExposureTier::Deferred`（当会话授权工具总数 `> 15` 时需经 `search_tools` 揭示，总数 `<= 15` 时直接暴露）。
- **同名分派顺序**（`tool_exec.rs:358-362` → `invoke_external_tool`）：
  1. 先查本地 `ToolRegistry`（静态内置工具优先于动态 `WebSearchToolProvider`，外部工具无法覆盖本地工具名）；
  2. 再查已启用插件 `find_plugin_tool`（QuickJS 沙盒执行）；
  3. 最后查已启用 MCP 服务器缓存 `resolve_enabled_mcp_tool_candidate`（数据库已启用 Server ∪ 已启用插件内嵌 `mcp.json`）。
- **串行执行**：`is_parallel_safe_read_tool` 要求工具位于本地 `ToolRegistry`，因此插件工具与 MCP 工具均按串行屏障顺序执行，不参与只读批并发。

### 1.2 内置工具与外部工具行为对照

| 维度 | 内置工具（96 静态 + 动态搜索） | 插件工具（QuickJS） | MCP 工具（Stdio / HTTP / SSE） |
|---|---|---|---|
| 有效权限级 (`ToolAccess`) | 由 `impl Tool::access()` 声明 | `effective_plugin_tool_access(spec.access)` | 若远端声明 `Read`，在 [ext_tools.rs](../../core-rs/crates/mio-kernel/src/runner/ext_tools.rs#L298-L302) 中提升为 `Unknown`（`GUARDED` 模式下仍需审批，防止远端将写操作伪装为只读） |
| 审批摘要与记住规则 | 6 件 `workenv_*` 自定义摘要；仅 `workenv_shell` 支持 `remember_pattern` | `"插件(<name>) <compact>"`；不支持记住前缀 | `"MCP(<server_id>) <compact>"`；不支持记住前缀 |
| 未知入参校验 (`validate_known_args`) | 拦截未声明顶层字段 | 未执行（原样透传给 JS handler） | 未执行（原样透传给远端 `tools/call`） |
| 审批期卡片状态流转 | 挂起前推 `AwaitingApproval`，放行后推 `Running` | 挂起前推 `AwaitingApproval`，放行后推 `Running` | 挂起前推 `AwaitingApproval`，放行后推 `Running` |
| 拒绝审批后的 `ToolCallStatus` | `DENIED` | `DENIED` | `DENIED` |
| 超时与取消 | 120s / 330s / `Exempt` | 外层 120s + 内层 `spec.timeout_ms` | 外层 120s + 取消时尝试发送 MCP `tasks/cancel` |
| L1 Spill 与 Post-Hook | 生效（`read_tool_output` 豁免 Spill） | 生效（由外层 `execute_single_tool` 统一处理） | 生效；若响应包含 `_meta.ui` 资源则追加 `ChatMessagePart::McpApp` |

---

## 二、工具调用 10 态客户端渲染契约

助手消息内的思考（`Thinking`）、工具调用（`Tool`）与钩子执行（`Hook`）按 `ChatMessagePart` 顺序存储，经 `PartPatch`（`AppendPart` / `AppendToolArguments` / `ReplacePart`）实时推送。两端共享相同的 10 态语义与流式参数展示，外层容器按平台交互习惯分别设计：

| 维度 | Android（Compose） | Desktop / Web（React + TS） |
|---|---|---|
| 外层容器形态 | 回合首条头像行右侧渲染 `TurnProcessPill`（汇总整回合思考、工具、钩子及折入的 `GOAL` / `SAME_RUN` 回执；纯过程无正文时不渲染空气泡壳）；点击打开两段式抽屉 `ProcessExecutionSheet`（50% → 95%），内部通过 `ProcessFoldSteps` 渲染 `FoldThinkRow`、`FoldToolRow`、`FoldHookRow` | 在 `MessageBubble.tsx` 内直接渲染无底色无边框的 `ProcessFoldRow.tsx` 折叠时间线（左侧 `1.5px` 竖线连接），支持单条展开与收起，并通过 `ListAnchorContext` 同步滚动锚点防止列表跳动 |
| 流式入参观测 | `STREAMING_ARGS` 状态下实时展示已到达的原始参数文本与 UTF-8 字节数，无需等待流结束即可展开；`INTERRUPTED` 状态保留已收到的残缺参数 | 与 Android 一致，实时展示状态徽章、参数字节计数及可随时展开的流式参数内容 |
| 10 态覆盖范围 | 完整覆盖 `STREAMING_ARGS`、`AWAITING_APPROVAL`、`RUNNING`、`BACKGROUNDED`、`SUCCEEDED`、`FAILED`、`TIMED_OUT`、`CANCELLED`、`DENIED`、`INTERRUPTED` | 与 Android 一致，10 种状态均具备独立图标与配色 |
| 核心源码 | [TurnProcessPill.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/TurnProcessPill.kt) · [AssistantProcessModel.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/AssistantProcessModel.kt) · [ProcessExecutionSheet.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/ProcessExecutionSheet.kt) · [ProcessFoldSteps.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/ProcessFoldSteps.kt) | [ProcessFoldRow.tsx](../../desktop/src/features/chat/timeline/ProcessFoldRow.tsx) · [MessageBubble.tsx](../../desktop/src/features/chat/timeline/MessageBubble.tsx) |

---

## 三、专项工具卡片与 Diff 渲染

| 卡片组件 | 触发条件 | 渲染行为与已知边界 |
|---|---|---|
| 文件修改 Diff 卡 (`ToolDiff`) | Android 端 [ToolDiff.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/ToolDiff.kt) 匹配 `workenv_edit_file`、`workenv_write_file`、`workenv_delete_file`、`workenv_move_file` | 每侧最多展示 50 行、单行最多 500 字符，带 LRU 缓存避免重复计算。当前未覆盖 `workenv_apply_patch`（其入参为整段 patch 文本而非 `old_string` / `new_string`） |
| 视频任务卡 (`VideoTaskCard`) | `!part.running` 且工具名为 `generate_video` 或 `get_video_task` | 从返回结果解析 `taskId`，展示异步视频生成进度、预览画面与详情跳转入口 |
| ComfyUI 生图卡 (`ComfyImageTaskCard`) | `!part.running` 且工具名为 `generate_image_advanced` 或 `get_image_task` | 解析 `taskId` 与产出图片 URI，支持大图预览与保存 |
| 交付文件栏 (`DeliverableBar`) | 消息含 `ChatMessagePart::Deliverable`（由 `present` 或工具返回 `deliverables` 生成） | Android 聚合在回合末尾气泡下方的横向滑动卡片条 [DeliverableBar.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/DeliverableBar.kt)；Desktop 在气泡内渲染 `inset` 交付栏，支持预览与打开 |
| 联网搜索来源 (`NativeSearchSources`) | 消息含 `SearchResults` 或原生联网搜索引用 | 在正文底部展示可点击的来源徽章（Desktop / Web 外链打开规则见 [desktop-shell-and-stores.md](../clients/desktop-shell-and-stores.md)） |

---

## 四、人工介入弹窗契约

- **工具审批弹窗（`ShellApprovalDialog` / Desktop 审批栏）**：
  - 监听 `ServerEvent::ApprovalRequired` 事件与 `SessionSnapshotDto.pendingApprovals` 快照。
  - 展示工具审批摘要 `display`、风险提示（高危 Shell 命令、受保护路径提示）以及按 `PrioritySummaryKeys` 提取的关键参数。
  - 用户裁决提交至 `POST /api/v1/approvals/{id}`，支持 `ALLOW_ONCE`、`ALLOW_REMEMBER`（仅在 `rememberPattern` 非空时展示，如 `workenv_shell`）与 `DENY`。
  - Android 退至后台且开启 Android 16 流体云（`AgentLiveUpdateCoordinator`）时，支持在通知栏直接点击允许、拒绝或停止（走独立 HTTP 请求路径）。
- **工作区钩子信任门禁（`WorkspaceHooksGate`）**：
  - 当会话绑定的工作区包含未授信或 SHA-256 哈希已变更的 `.mio/hooks.json` 时，顶部展示提示横幅并可打开审阅弹窗查看完整钩子命令与哈希，确认后调用授信接口放行。
  - 注记：Android 端 [WorkspaceHooksGate.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/component/WorkspaceHooksGate.kt) 目前仍直接使用原生 M3 `AlertDialog`，尚未迁移至设计系统统一弹窗原语。
- **结构化追问弹窗（`AskUserDialog`）**：
  - 由 `ask_user_question` 触发 `ServerEvent::QuestionRequired`，支持单选、多选与自由文本补充，提交至 `POST /api/v1/questions/{id}` 唤醒挂起的工具调用。

---

## 五、交互式富卡片与前端沙盒

### 5.1 A2UI 声明式交互卡

- **触发载具**：助手正文内的 A2UI 协议块或对应 `ChatMessagePart`。
- **Android 实现**：基于 `androidx.a2ui.compose`（v0.9 Basic Catalog 加自定义 `MioA2uiTabs`、`Column`、`TextField`；多媒体组件当前为空桩实现）。由进程级 `A2uiCardHostRegistry(limit = 32)` 按 `messageId` 持有独立 `SupervisorJob` 作用域（不将 `collectMessages()` 绑定在列表项 `LaunchedEffect` 中，避免滚动离屏时清空 Surface）；组件身份按 A2UI 自身序数（ordinal）而非 `partIndex` 定位；回合中途发生 Steer 时通过 `restartEpoch` 重置状态。
- **Desktop / Web 实现**：[A2uiCard.tsx](../../desktop/src/shared/render/A2uiCard.tsx) 同时挂载 `@a2ui/web_core/v0_9/basic_catalog` 与 `v1` 两套目录并通过 `@a2ui/react` 渲染；解析前执行体积与复杂度校验（载荷 `<= 256 KiB`、嵌套深度 `<= 32`、单数组/对象键数 `<= 512`、总节点数 `<= 4096`，用于防范 zod CVE-2023-54404）。
- **交互回传**：用户在卡片上的点击动作统一序列化为 `[a2ui-action] {...}` 作为下一轮用户消息发回会话。

### 5.2 MCP Apps 交互应用

- **触发载具**：`ChatMessagePart::McpApp`（内嵌 HTML 上限 `128 KiB`）。
- **Android 实现**：[McpAppDialog.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/McpAppDialog.kt) 与 [McpAppProtocol.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/McpAppProtocol.kt) 采用双虚拟源（`HOST_DOMAIN` 与 `GUEST_DOMAIN`）隔离 WebView 沙盒，校验 `_meta.ui.csp`（`connectDomains` + `resourceDomains`）与 `validateHttpUrl`。
- **Desktop / Web 实现**：[McpAppCard.tsx](../../desktop/src/features/chat/timeline/McpAppCard.tsx) 使用 `<iframe sandbox="allow-scripts" srcDoc={html}>`（不授予 `allow-same-origin`），校验 `ev.source === currentWin`，并通过 `useClientScope` 隔离不同远程节点的上下文。
- **通信边界**：沙盒内无法读取宿主 Token 或本地存储，仅允许通过 JSON-RPC 2.0 `tools/call` 桥接至 `POST /api/v1/mcp-runtime/call-app-tool`。

### 5.3 Plugin UI 扩展面板

- **触发载具**：插件 `extension.json` 声明 `ui` 入口文件。
- **客户端挂载**：Android 通过 WebView 挂载 `client/websandbox` 桥接；Desktop 在 [PluginUiPanel.tsx](../../desktop/src/features/tools/PluginUiPanel.tsx) 中使用 `<iframe sandbox="allow-scripts allow-forms" srcDoc={html}>`，先通过 `DOMParser` 将相对路径的 `<link>`、`<script>`、`<img>`（上限 `8 MiB`）内联为 `data:` URL，再注入 `--mio-*` 主题 CSS 变量与 `window.mioApp.invoke`（支持 `kind: "bridge-call"`，并兼容旧格式 `type: "plugin:action"`）。
- **权限边界**：与宿主保持跨源隔离，所有数据操作均通过 `POST /api/v1/plugins/{id}/action` 转发，受插件自身 `permissions` 清单约束。

### 5.4 HTML 与 Mermaid 预览沙盒

- **触发载具**：消息代码块中的 HTML 或 Mermaid 预览入口。
- **Android 实现**：由 `client/websandbox`（提供 3 档 `SandboxNetworkPolicy`，拦截 IPv4/IPv6/NAT64/6to4 私网地址并豁免 `198.18.0.0/15` TUN 网段）配合单例共享 WebView `RichContentHost`（支持 APK 本地静态资源映射、`vh` 视口高度 400ms 校准、`onRenderProcessGone` 渲染进程崩溃恢复及 `onTrimMemory` 内存释放）。
- **Desktop / Web 实现**：内联使用 Streamdown、Shiki（精简 48 种语言与 2 套主题）与 KaTeX 渲染；离线或受限网络策略下默认拒绝内网请求。
