> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：Client-Server 线协议、16 种 `ServerEvent`、6 种 `PartPatch`、12 种 `ChatMessagePart`、`SessionSnapshotDto`、鉴权/错误码与 Sidecar/CLI/环境变量规范

# 协议总契约、SSE 事件流与进程启动规范

本篇精确定义客户端（Android / Desktop / Web）与 Rust 真核（`mio-server-rs` / `libmio_ffi.so`）之间的全部线协议、SSE 实时事件载荷、增量分片补丁、鉴权/错误信封，以及服务端启动参数。

核心源码：[protocol.rs](../../core-rs/crates/mio-model/src/protocol.rs) · [part_patch.rs](../../core-rs/crates/mio-model/src/part_patch.rs) · [chat.rs](../../core-rs/crates/mio-model/src/chat.rs) · [config.rs](../../core-rs/crates/mio-server/src/config.rs) · [auth.rs](../../core-rs/crates/mio-server/src/auth.rs) · [web_auth.rs](../../core-rs/crates/mio-server/src/web_auth.rs)

---

## 一、基础约定、鉴权与错误信封

- **协议前缀与版本**：统一 `/api/v1`，协议版本 `PROTOCOL_VERSION = 1`，请求/响应头 `X-Mio-Protocol: 1`。
- **双轨鉴权模式**：
  1. **原生客户端 / Sidecar / 局域网 API**：`Authorization: Bearer <token>`（SSE 兼容 `?token=...` 或 Header；32 字节随机 64-hex，落盘至 `<data_dir>/server.json` 权限 `0600`）。
  2. **独立 Web 外壳（无 Bearer）**：走 `POST /api/v1/auth/login` 口令校验 → 下发 `HttpOnly` Cookie（`SameSite=Lax`），会话池上限 `256`（单客户端 IP/指纹上限 `16`）；前端 401 监听原子清理本地全部 Store。
- **标准错误信封 (`ApiError`)**：`{ "code": "...", "message": "...", "retryable": false }`。
  - `contracts.json` 锁定的 6 项通用码：`UNAUTHORIZED`、`NOT_FOUND`、`BAD_REQUEST`、`CONFLICT`、`NOT_IMPLEMENTED`、`INTERNAL_ERROR`。
  - **额外现网错误码**：[web_auth.rs](../../core-rs/crates/mio-server/src/web_auth.rs#L487) 在登录暴破限流（HTTP 429）时返回 `"RATE_LIMITED"`（尚未写入 `contracts.json`）。
- **两套能力表（绝不混用）**：
  - `nodeCapabilities`（19 项 = 13 通用核心 + 6 平台插头）：由 `GET /api/v1/info` 下发，三端 UI 共集按此动态裁剪业务功能显隐。
  - `shellCapabilities`：由各端外壳本地维护（如 Desktop 6 项：`isTauri`/`os`/`desktopPetOverlay`/`framelessWindow`/`windowControlsSide`/`sidecarSupported`；Android 流体云/桌宠悬浮窗等）。

---

## 二、3 条 SSE 事件流与 16 种 `ServerEvent` 完整线载荷

服务端提供 **0 条 WebSocket**、**3 条 SSE 流**：
1. `GET /api/v1/events`：全局节点事件总线，每帧封装 `ServerEventEnvelope { seq: i64, timestampMs: i64, event: ServerEvent }`，支持 `?afterSeq=<n>` 断线重连追帧。
2. `GET /api/v1/sessions/{id}/stream`：单会话聚焦流，建立后立即推当前 `SessionSnapshot`，并仅转发归属该 `sessionId` 的事件。
3. `GET /api/v1/flow/stream`：全链路运行可观测拓扑流（13 模块 × 7 阶段 × 34 端口），推送 `FlowEvent`。

### 16 种 `ServerEvent`（`#[serde(tag = "type")]`）

| # | `type` 标识 | 关键载荷字段 (`camelCase`) | 触发时机与客户端消费逻辑 |
|---:|---|---|---|
| 1 | `heartbeat` | `serverTimeMs`, `resumed: bool` | 建连首帧（标明 `afterSeq` 是否无缝续传；若 `resumed=false` 或序号回绕，客户端必须重拉快照）及保活心跳 |
| 2 | `invalidate` | `scope`, `id?`, `replyId?`, `message?`, `versions?` | **32 个静态失效域**之一变更；`MESSAGES` 可携带已提交的完整 `message` 供客户端做 SWR 尾部原地合入 |
| 3 | `display_started` | `sessionId`, `replyId?` | 回合开始生成一条助手回复气泡 |
| 4 | `display_ended` | `sessionId`, `replyId?` | 当前回复流结束（常紧随 `invalidate(MESSAGES)` 或 `terminal`） |
| 5 | `display_failed` | `sessionId`, `message`, `runId?` | 回合执行报错，前端弹出错误提示并收口运行态 |
| 6 | `display_parts` | `sessionId`, `replyId?`, `parts: ChatMessagePart[]` | 全量分片帧（兼容/兜底重置） |
| 7 | `display_parts_delta` | `sessionId`, `replyId?`, `baseRev`, `rev`, `ops: PartPatch[]` | **主高频流式帧**：仅当客户端本地 `rev == baseRev` 时原地 `PartPatchCodec::apply`；若版本号失配则自动触发 `GET /sessions/{id}/snapshot` 补水 |
| 8 | `display_stats` | `sessionId`, `replyId?`, `usage: WireTokenUsage`, `stats: GenerationStats` | 实时 Token 用量（含缓存读取/写入与 `reported` 原始回报）、TTFT、请求数与上下文预算 |
| 9 | `terminal` | `sessionId`, `runId`, `kind`, `replyId?`, `message?` | 回合终态通知，`kind` 严格取 4 常量：`COMPLETED` / `FAILED` / `CANCELLED` / `INTERRUPTED` |
| 10 | `live_state` | `sessionId`, `running`, `live?: LiveViewDto`, `goal?` | 实时阶段（`phase`、`flowNode`、`retry` 退避倒计时、`awaitingConfirmation`、插件 `activity` 活动标签）与长期目标态 |
| 11 | `pending_queue` | `sessionId`, `items: PendingMessageDto[]` | 会话待发消息/Steer/回执队列快照变化 |
| 12 | `interactions` | `sessionId`, `approvals: ToolApprovalDto[]`, `questions: PendingQuestionDto[]` | 待裁决工具审批与结构化追问列表快照 |
| 13 | `permission_state` | `sessionId`, `state: SessionPermissionState` | 会话权限档位（`PLAN`/`GUARDED`/`FULL`）、记住规则与沙箱模式变化 |
| 14 | `todo_state` | `sessionId`, `items: TodoItem[]` | 会话任务清单变化 |
| 15 | `session_snapshot` | `snapshot: SessionSnapshotDto` | 整会话 5 域 + 当前 `liveReplyParts` + `liveReplyRev` 原子补水包（Desktop 当前 `chatServerEvents.ts` 未单独 switch 此事件，依赖 HTTP `/snapshot` 拉取） |
| 16 | `hook_executed` | `sessionId`, `hookId`, `event`, `outcome`, `durationMs`, `detail?`, `runId?` | 插件/工作区钩子执行回报，用于前端过程轨迹与缓存新鲜度提示 |

---

## 三、6 种 `PartPatch` 增量补丁与 12 种 `ChatMessagePart`

### 3.1 `PartPatch` 6 原语（[part_patch.rs](../../core-rs/crates/mio-model/src/part_patch.rs)）

| `type` | 字段 | 合并（Coalescing）与重放规则 |
|---|---|---|
| `append_text` | `index`, `delta` | 相邻同 `index` 的 `append_text` 直接拼串；紧跟同 `index` 的 `replace_part(Text)` 时直接合入该 `Text` |
| `append_thinking` | `index`, `delta`, `finishedAt?` | 相邻同 `index` 合并 `delta` 并保留最新 `finishedAt` |
| `append_tool_arguments` | `index`, `delta` | 工具流式入参零拷贝差量追加（无需逐帧解析 JSON），相邻同 `index` 拼串 |
| `append_part` | `part` | 尾部追加新分片（如新思考块、新工具卡、`Deliverable`、`McpApp`） |
| `replace_part` | `index`, `part` | 原位替换单个分片（如工具完成从 `RUNNING` 变 `SUCCEEDED` 并填入 `content`）；连续同 `index` 覆写后者胜出 |
| `reset` | `parts` | 清空并整包替换。当 `next.len() < prev.len()` 或同帧原地改动分片数超过 **`MAX_INPLACE_PATCHES = 3`** 时自动降级为此项 |

### 3.2 `ChatMessagePart` 12 变体（[chat.rs](../../core-rs/crates/mio-model/src/chat.rs#L145-L231)）

| # | `type` | 核心字段 | 用途 |
|---:|---|---|---|
| 1 | `thinking` | `content`, `createdAt`, `finishedAt?`, `signature?` | 思考链文本与厂商签名（Claude/Gemini 跨轮原样回放） |
| 2 | `text` | `content` | 助手/用户正文 Markdown |
| 3 | `tool` | `name`, `content`, `arguments`, `running`, `toolCallId?`, `thoughtSignature?`, `status?: ToolCallStatus`, `jobId?` | 工具调用全周期卡片（10 态 + 后台作业 ID） |
| 4 | `image` | `url` | 图片附件或生图产出引用 |
| 5 | `document` | `url`, `fileName` | 文档附件引用 |
| 6 | `summary` | `content`, `foldedFromId`, `foldedToId`, `createdAt` | L3 上下文压缩摘要锚点（可折叠/展开） |
| 7 | `deliverable` | `path`, `description` | `present` 或工具产出的文件交付卡 |
| 8 | `web_search` | `report` | 联网搜索结构化报告与来源链接 |
| 9 | `a2ui` | `raw` | A2UI 声明式交互卡片原始 JSON 信封 |
| 10 | `mcp_app` | `serverId`, `toolName`, `resourceUri`, `title`, `arguments`, `resultJson` | MCP Apps 沙盒交互应用卡 |
| 11 | `hook` | `hookId`, `stage`, `title`, `detail`, `status`, `durationMs?`, `running` | 钩子执行过程步骤行 |
| 12 | `native_state` | `protocol`, `originProviderId`, `originModelId`, `payload`, `blockOrder?` | 跨轮厂商原生状态载体（`canonical_provider_origin` 精确源匹配，仅在同协议/同提供商/同模型时原样回放） |

### 3.3 `SessionSnapshotDto` 原子补水模型

客户端打开会话、断线重连或发现 `baseRev` 漂移时，通过 `GET /api/v1/sessions/{id}/snapshot` 一次性拿到 `SessionSnapshotDto`（包含 `running`、`live`、`goal`、`approvals`、`questions`、`permission`、`pending`、`todos`、`liveReplyId`、`liveReplyParts`、`liveReplyRev`），并按 **5 域单调版本号**（`interactions` / `pendingQueue` / `todos` / `permission` / `liveState`）避免旧 HTTP 快照覆盖更新的 SSE 增量。

---

## 四、Sidecar 握手、`mio-server` 13 个 CLI 参数与环境变量

### 4.1 Tauri Sidecar 安全握手协议（纠偏历史错文档）
- 启动命令（[sidecar.rs](../../desktop/src-tauri/src/sidecar.rs)）：
  `mio-server-rs --host 127.0.0.1 --port 0 --data-dir <dir> --ready-json`
- **Token 传参红线**：桌面端**严禁**使用 `--token` 命令行参数（防止本机进程列表 `ps` / WMI 泄露密钥），必须且只能通过环境变量 **`MIO_SERVER_TOKEN`** 注入 32 字节随机 64-hex 令牌（由单元测试 `sidecar_command_passes_token_via_env_not_cmdline` 强锁）。
- 端口绑定成功后，`mio-server-rs` 向 `stdout` 刷新单行 `MIO_READY {"baseUrl":"http://127.0.0.1:<port>","host":...,"port":...,"nodeId":...,"name":...,"protocolVersion":1,"stateFile":...}`（超时 15s，150ms 取消切片），宿主立即解析真实随机端口并建立连接。

### 4.2 `mio-server` 全部 13 个 CLI 参数（[config.rs](../../core-rs/crates/mio-server/src/config.rs#L77-L161)）

| CLI 参数 | 对应环境变量 | 默认值 / 行为说明 |
|---|---|---|
| `--data-dir <path>` | `MIO_DATA_DIR` | 节点数据根目录（存放 `server.json`、`databases/`、`tool_spills/`、插件等） |
| `--db <path>` | — | 显式覆盖 `mio.db` 路径（默认优先 `<data_dir>/databases/mio.db`，若不存在则兼容 `<data_dir>/mio.db`） |
| `--host <addr>` | `MIO_HOST` | 监听地址，默认 `127.0.0.1` |
| `--expose-lan` | — | 快捷开关，等效 `--host 0.0.0.0` |
| `--port <u16>` | `MIO_PORT` | 监听端口，默认 `8765`（传 `0` 由 OS 分配随机端口） |
| `--token <str>` | `MIO_SERVER_TOKEN` | 显式节点鉴权令牌（**生产/Sidecar 仅应使用环境变量**；不传时自动读取或生成并写入 `server.json`） |
| `--name <str>` | `MIO_NODE_NAME` | 节点显示名（默认取宿主机名） |
| `--ready-json` | — | Sidecar 握手模式：向 `stdout` 打印 `MIO_READY {...}` 且强制禁用外置静态 Web |
| `--web-dir <path>` | `MIO_WEB_DIR` | 外置 Web UI 静态资源目录（不传时自动探测可执行文件同级 `web/index.html`） |
| `--no-web` | — | 禁用外置 Web UI 托管 |
| `--web-password <str>` | `MIO_WEB_PASSWORD` | 启用独立 Web 口令锁屏鉴权（Cookie 会话） |
| `--hide-lock-profile` | `MIO_HIDE_LOCK_PROFILE` (`1`/`true`/`yes`) | 锁屏页隐藏头像与昵称 |
| `--help` / `-h` | — | 打印帮助并退出 |

### 4.3 其他有效运行期环境变量

| 环境变量 | 生效位置 | 用途 |
|---|---|---|
| `MIO_ENABLE_TOOL_HARNESS=1` | `mio-server/routes/debug_harness.rs` | 开启 `/api/v1/debug/tools*` 内循环工具调试接口（默认关闭） |
| `MIO_SERVER_RS_PATH` | `desktop/src-tauri/src/sidecar.rs` | 覆盖 Tauri 查找 `mio-server-rs` 二进制文件的最高优先级路径 |
| `MIO_SIDECAR_BIN` | `desktop/tests/helpers/sidecarHarness.ts` | 桌面端真 Sidecar 契约互测指定后端可执行文件 |
| `MIO_SANDBOX_CWD` | `core-rs/platforms/windows/src/sandbox.rs` | Windows AppContainer 沙箱子进程工作目录传递 |
| `MIO_HOOK_EVENT` / `MIO_HOOK_PAYLOAD` 等 | `mio-kernel/src/workspace_hooks.rs` | 注入给已信任 `.mio/hooks.json` 命令的上下文环境变量（Payload 硬限 `16 KiB`） |
