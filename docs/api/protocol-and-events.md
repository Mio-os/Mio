> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：客户端与 mio-server 线协议、SSE 事件载荷、分片补丁、鉴权错误码及进程启动参数

# 线协议、SSE 事件与启动参数

本篇定义客户端（Android、Desktop、Web）与 Rust 核心（`mio-server-rs` / `libmio_ffi.so`）之间的线协议约定、SSE 事件载荷、增量分片补丁、鉴权与错误信封，以及服务端进程启动参数。

核心源码：[protocol.rs](../../core-rs/crates/mio-model/src/protocol.rs) · [part_patch.rs](../../core-rs/crates/mio-model/src/part_patch.rs) · [chat.rs](../../core-rs/crates/mio-model/src/chat.rs) · [config.rs](../../core-rs/crates/mio-server/src/config.rs) · [auth.rs](../../core-rs/crates/mio-server/src/auth.rs) · [web_auth.rs](../../core-rs/crates/mio-server/src/web_auth.rs)

---

## 一、基础约定、鉴权与错误格式

- **协议前缀与版本**：统一挂载于 `/api/v1`，协议版本常量 `PROTOCOL_VERSION = 1`，请求与响应头携带 `X-Mio-Protocol: 1`。
- **三层分离鉴权**（详见 [docs/core/auth-and-security.md](../core/auth-and-security.md)）：
  1. **设备 API 连接令牌（PAT / Sidecar）**：仅通过 `Authorization: Bearer <token>` 传递，不支持 URL 查询串 `?token=`（避免令牌进入代理日志与浏览器历史）。独立服务将所有 PAT 以不可逆 SHA-256 哈希存于 `<data_dir>/auth.db`（旧 `server.json` 明文令牌在首次启动时自动迁移并清除明文），不允许用于 Web 登录或安全中心写操作（返回 `403 FORBIDDEN`）。Tauri Sidecar（`--ready-json`）通过环境变量 `MIO_SERVER_TOKEN` 独立握手。
  2. **Web 管理员会话（OOBE + Argon2id + 持久化 `HttpOnly` Cookie）**：首次部署调用 `POST /api/v1/auth/setup` 设置用户名与 Argon2id 密码（非回环访问需校验一次性引导码）；日常登录调用 `POST /api/v1/auth/login` 下发 `HttpOnly; SameSite=Lax` Cookie。会话保存在 `<data_dir>/auth.db`（全局上限 256，单 IP 上限 16，服务端重启后免重新登录），所有基于 Cookie 的写请求均执行同源 CSRF 校验。
  3. **原生跨源管理会话（`X-Mio-Admin-Session`）**：Android 与 Desktop 连接远端节点时，调用 `POST /api/v1/auth/admin-session` 验证管理员密码以换取 15 分钟内存管理令牌，用于管理 PAT、查看或下线网页会话以及修改密码，切换节点即失效。
  4. **签名媒体直链**：`GET /api/v1/media/content?ref=...&sig={exp}.{hmac}` 使用短期 HMAC-SHA256 签名免请求头鉴权，供 `<img>` / `<video>` 直接加载。
- **错误响应信封 (`ApiError`)**：格式为 `{ "code": "...", "message": "...", "retryable": false }`。通用错误码共 8 项：`UNAUTHORIZED`、`FORBIDDEN`、`NOT_FOUND`、`BAD_REQUEST`、`CONFLICT`、`TOO_MANY_REQUESTS`、`NOT_IMPLEMENTED`、`INTERNAL_ERROR`。
- **能力双表分离**：
  - `nodeCapabilities`（19 项，含 13 项公共能力与 6 项平台能力）：由 `GET /api/v1/info` 下发，三端前端按此表控制业务功能显隐。
  - `shellCapabilities`：由各端宿主外壳本地维护（如 Desktop 的 `isTauri`、`os`、`desktopPetOverlay`、`framelessWindow`、`windowControlsSide`、`sidecarSupported`，以及 Android 的流体云与桌宠悬浮窗），与 `nodeCapabilities` 分开维护。

---

## 二、SSE 事件流与 `ServerEvent` 载荷

服务端不提供 WebSocket，所有实时推送通过以下 3 条 SSE 流完成：
1. `GET /api/v1/events`：全局节点事件总线，每帧封装 `ServerEventEnvelope { seq: i64, timestampMs: i64, event: ServerEvent }`，支持 `?afterSeq=<n>` 断线续传。
2. `GET /api/v1/sessions/{id}/stream`：单会话聚焦流，建连首帧推送当前 `SessionSnapshot`，后续仅转发归属该 `sessionId` 的事件。
3. `GET /api/v1/flow/stream`：运行链路拓扑观测流（12 模块 × 7 阶段 × 34 端口），推送 `FlowEvent`。

### 16 种 `ServerEvent`（`#[serde(tag = "type")]`）

| # | `type` 标识 | 载荷字段 (`camelCase`) | 触发时机与客户端消费逻辑 |
|---:|---|---|---|
| 1 | `heartbeat` | `serverTimeMs`, `resumed: bool` | 建连首帧（标明 `afterSeq` 是否无缝衔接；若 `resumed=false` 或序号回绕，客户端重拉快照）及周期保活心跳 |
| 2 | `invalidate` | `scope`, `id?`, `replyId?`, `message?`, `versions?` | 33 个静态失效域之一发生变更；`MESSAGES` 可携带已提交的完整 `message` 供客户端做 SWR 尾部原地合入 |
| 3 | `display_started` | `sessionId`, `replyId?` | 回合开始生成助手回复气泡 |
| 4 | `display_ended` | `sessionId`, `replyId?` | 当前回复流结束（通常紧随 `invalidate(MESSAGES)` 或 `terminal`） |
| 5 | `display_failed` | `sessionId`, `message`, `runId?` | 回合执行失败，前端展示错误提示并收口运行态 |
| 6 | `display_parts` | `sessionId`, `replyId?`, `parts: ChatMessagePart[]` | 全量分片帧（用于兼容或兜底重置） |
| 7 | `display_parts_delta` | `sessionId`, `replyId?`, `baseRev`, `rev`, `ops: PartPatch[]` | 高频流式增量帧：仅当客户端本地 `rev == baseRev` 时原地执行 `PartPatchCodec::apply`；版本号失配时调用 `GET /sessions/{id}/snapshot` 补水 |
| 8 | `display_stats` | `sessionId`, `replyId?`, `usage: WireTokenUsage`, `stats: GenerationStats` | 实时 Token 用量（含缓存读写与 `reported` 原始回报）、TTFT、请求数与上下文预算 |
| 9 | `terminal` | `sessionId`, `runId`, `kind`, `replyId?`, `message?` | 回合终态通知，`kind` 取值为 `COMPLETED`、`FAILED`、`CANCELLED`、`INTERRUPTED` 之一 |
| 10 | `live_state` | `sessionId`, `running`, `live?: LiveViewDto`, `goal?` | 实时阶段（`phase`、`flowNode`、`retry` 退避倒计时、`awaitingConfirmation`、插件 `activity` 标签）与长期目标态 |
| 11 | `pending_queue` | `sessionId`, `items: PendingMessageDto[]` | 会话待发消息、Steer 插话与后台回执队列快照变化 |
| 12 | `interactions` | `sessionId`, `approvals: ToolApprovalDto[]`, `questions: PendingQuestionDto[]` | 待裁决工具审批与结构化追问列表快照 |
| 13 | `permission_state` | `sessionId`, `state: SessionPermissionState` | 会话权限档位（`PLAN` / `GUARDED` / `FULL`）、已记住规则与沙箱模式变化 |
| 14 | `todo_state` | `sessionId`, `items: TodoItem[]` | 会话任务清单变化 |
| 15 | `session_snapshot` | `snapshot: SessionSnapshotDto` | 会话 5 域状态及 `liveReplyParts` / `liveReplyRev` 原子补水包（Desktop `chatServerEvents.ts` 当前未单独处理该事件，通过 HTTP `/snapshot` 拉取） |
| 16 | `hook_executed` | `sessionId`, `hookId`, `event`, `outcome`, `durationMs`, `detail?`, `runId?` | 插件或工作区钩子执行结果，用于过程轨迹展示与缓存新鲜度提示 |

---

## 三、`PartPatch` 增量补丁与 `ChatMessagePart` 分片

### 3.1 `PartPatch` 6 种原语（[part_patch.rs](../../core-rs/crates/mio-model/src/part_patch.rs)）

| `type` | 字段 | 合并（Coalescing）与重放规则 |
|---|---|---|
| `append_text` | `index`, `delta` | 相邻同 `index` 的 `append_text` 直接拼接；紧跟在同 `index` 的 `replace_part(Text)` 后时直接合入该 `Text` |
| `append_thinking` | `index`, `delta`, `finishedAt?` | 相邻同 `index` 合并 `delta` 并保留最新 `finishedAt` |
| `append_tool_arguments` | `index`, `delta` | 工具流式入参零拷贝差量追加（无需逐帧解析 JSON），相邻同 `index` 直接拼接 |
| `append_part` | `part` | 在尾部追加新分片（如新思考块、工具卡、`Deliverable`、`McpApp`） |
| `replace_part` | `index`, `part` | 原位替换单个分片（如工具完成后从 `RUNNING` 变为 `SUCCEEDED` 并填入 `content`）；连续同 `index` 覆写时后者生效 |
| `reset` | `parts` | 清空并整包替换；当 `next.len() < prev.len()` 或同帧原地改动分片数超过 `MAX_INPLACE_PATCHES = 3` 时自动退化为此操作 |

### 3.2 `ChatMessagePart` 12 种变体（[chat.rs](../../core-rs/crates/mio-model/src/chat.rs#L145-L231)）

| # | `type` | 核心字段 | 用途 |
|---:|---|---|---|
| 1 | `thinking` | `content`, `createdAt`, `finishedAt?`, `signature?` | 思考链文本与厂商签名（Claude / Gemini 跨轮原样回放） |
| 2 | `text` | `content` | 助手或用户 Markdown 正文 |
| 3 | `tool` | `name`, `content`, `arguments`, `running`, `toolCallId?`, `thoughtSignature?`, `status?: ToolCallStatus`, `jobId?` | 工具调用卡片（10 种状态及关联后台作业 ID） |
| 4 | `image` | `url` | 图片附件或生图产出引用 |
| 5 | `document` | `url`, `fileName` | 文档附件引用 |
| 6 | `summary` | `content`, `foldedFromId`, `foldedToId`, `createdAt` | L3 上下文压缩摘要锚点（支持折叠与展开还原） |
| 7 | `deliverable` | `path`, `description` | `present` 或工具产出的文件交付卡片 |
| 8 | `web_search` | `report` | 联网搜索结构化报告与来源列表 |
| 9 | `a2ui` | `raw` | A2UI 声明式交互卡片原始 JSON 信封 |
| 10 | `mcp_app` | `serverId`, `toolName`, `resourceUri`, `title`, `arguments`, `resultJson` | MCP Apps 沙箱交互应用卡片 |
| 11 | `hook` | `hookId`, `stage`, `title`, `detail`, `status`, `durationMs?`, `running` | 钩子执行过程步骤行 |
| 12 | `native_state` | `protocol`, `originProviderId`, `originModelId`, `payload`, `blockOrder?` | 跨轮厂商原生状态载体（按 `canonical_provider_origin` 校验来源，仅在同协议、同服务商、同模型时原样回放） |

### 3.3 `SessionSnapshotDto` 补水机制

客户端在打开会话、断线重连或发现 `baseRev` 失配时，调用 `GET /api/v1/sessions/{id}/snapshot` 获取 `SessionSnapshotDto`（含 `running`、`live`、`goal`、`approvals`、`questions`、`permission`、`pending`、`todos`、`liveReplyId`、`liveReplyParts`、`liveReplyRev`），并按 5 个子域的单调版本号（`interactions`、`pendingQueue`、`todos`、`permission`、`liveState`）比对新旧，防止在途的旧 HTTP 响应覆盖更新的 SSE 增量。

---

## 四、Sidecar 握手、CLI 参数与环境变量

### 4.1 Tauri Sidecar 启动与握手（[sidecar.rs](../../desktop/src-tauri/src/sidecar.rs)）

- **启动命令**：`mio-server-rs --host 127.0.0.1 --port 0 --data-dir <dir> --ready-json`
- **令牌注入方式**：桌面端仅通过环境变量 `MIO_SERVER_TOKEN` 传入 32 字节随机 64-hex 令牌，不使用 `--token` 命令行参数，防止本机进程列表（`ps` / WMI）泄露密钥（由单测 `sidecar_command_passes_token_via_env_not_cmdline` 校验）。
- **就绪输出**：端口绑定成功后，`mio-server-rs` 向 `stdout` 输出单行 `MIO_READY {"baseUrl":"http://127.0.0.1:<port>","host":...,"port":...,"nodeId":...,"name":...,"protocolVersion":1,"stateFile":...}`（超时 15s，150ms 取消轮询间隔），宿主解析随机端口后建立连接。

### 4.2 `mio-server` CLI 参数（[config.rs](../../core-rs/crates/mio-server/src/config.rs)）

| CLI 参数 | 对应环境变量 | 默认值与行为说明 |
|---|---|---|
| `--data-dir <path>` | `MIO_DATA_DIR` | 节点数据根目录（存放 `server.json`、`auth.db`、`databases/`、`backgrounds/`、`tool_spills/`、插件等） |
| `--db <path>` | — | 显式指定 `mio.db` 路径（默认优先 `<data_dir>/databases/mio.db`，不存在时兼容 `<data_dir>/mio.db`） |
| `--host <addr>` | `MIO_HOST` | 监听地址，默认 `127.0.0.1` |
| `--expose-lan` | — | 等效于 `--host 0.0.0.0` |
| `--port <u16>` | `MIO_PORT` | 监听端口，默认 `8765`（传 `0` 由操作系统分配随机端口） |
| `--token <str>` | `MIO_SERVER_TOKEN` | 显式指定 API 连接令牌（生产环境与 Sidecar 应使用环境变量；未指定时独立服务由 `auth.db` PAT 哈希表托管） |
| `--name <str>` | `MIO_NODE_NAME` | 节点显示名称（默认取宿主机名） |
| `--ready-json` | — | Sidecar 握手模式：向 `stdout` 打印 `MIO_READY {...}` 并禁用外置静态 Web 托管 |
| `--web-dir <path>` | `MIO_WEB_DIR` | 外置 Web UI 静态资源目录（未指定时自动探测可执行文件同级 `web/index.html`） |
| `--no-web` | — | 禁用外置 Web UI 托管 |
| `--web-password <str>` | `MIO_WEB_PASSWORD` | 兼容参数：仅在首次部署尚无管理员时自动以 Argon2id 初始化 `admin` 账号 |
| `--setup-code <str>` | `MIO_SETUP_CODE` | 预置一次性 OOBE 管理员初始化引导码（未指定时自动生成并输出至终端） |
| `--reset-2fa` | — | 本机运维命令：停用管理员 TOTP 二步验证并清空恢复码，执行后直接退出 |
| `--reset-admin` | — | 本机运维命令：重置管理员账号、下线全部网页会话并重新开启 OOBE 打印新引导码（保留已有 PAT） |
| `--hide-lock-profile` | `MIO_HIDE_LOCK_PROFILE` (`1`/`true`/`yes`/`on`) | 在锁屏页隐藏头像、昵称与锁屏壁纸 |
| `--help` / `-h` | — | 打印帮助信息并退出 |

### 4.3 其他运行期环境变量

| 环境变量 | 生效位置 | 用途 |
|---|---|---|
| `MIO_ENABLE_TOOL_HARNESS=1` | `mio-server/routes/debug_harness.rs` | 启用 `/api/v1/debug/tools*` 内循环工具调试接口（默认关闭） |
| `MIO_SERVER_RS_PATH` | `desktop/src-tauri/src/sidecar.rs` | 覆盖 Tauri 查找 `mio-server-rs` 可执行文件的优先路径 |
| `MIO_SIDECAR_BIN` | `desktop/tests/helpers/sidecarHarness.ts` | 桌面端真 Sidecar 契约互测时指定后端二进制路径 |
| `MIO_SANDBOX_CWD` | `core-rs/platforms/windows/src/sandbox.rs` | Windows AppContainer 沙箱子进程工作目录传递 |
| `MIO_HOOK_EVENT` / `MIO_HOOK_PAYLOAD` 等 | `mio-kernel/src/workspace_hooks.rs` | 注入给已信任 `.mio/hooks.json` 命令的上下文环境变量（Payload 上限 `16 KiB`） |
