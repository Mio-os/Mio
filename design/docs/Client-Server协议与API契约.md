# Mio Client-Server 协议与 API 契约

> 最后核对：2026-12-13 · 相关决策：[ADR-001](adr/ADR-001-三领地架构与单总插座.md)、[ADR-003](adr/ADR-003-SSE增量Delta与断点续传协议.md)

---

## 1. 传输总览与鉴权

- **协议版本**：`ServerProtocol.PROTOCOL_VERSION = 1`（Rust `mio_model::PROTOCOL_VERSION = 1`），统一路由前缀 `/api/v1`。
- **双核服务端实现（100% 同协议互通）**：
  - **JVM 版**：`core:server`（Ktor Server CIO），由 `:server`（独立 `mio-server`）或 Android 独立进程 `:mio_server` 托管；
  - **Rust 版**：`core-rs/crates/mio-server`（Axum + Tokio，单文件 `mio-server-rs`），支持独立部署为无头服务器（如云端 Ubuntu `systemd`）、桌面端 Tauri 2 Sidecar 托管，或通过 `mio-ffi`（Android `arm64-v8a` 16KB 对齐 `libmio_ffi.so` + 5 项 JNI 平台桥）同进程直嵌移动端。
  - **统一 SQLite 清洁基线**：JVM Room `MioDatabase` v1 与 Rust `mio-db` 共享完全一致的 19 张表结构、`room_master_table`（`identityHash = 27d37e7596f1bcbfebbba75182f9e1e6`）与 `PRAGMA user_version = 1`；双核标准 ZIP v3 备份均执行 WAL 合并一致性快照（JVM `wal_checkpoint(TRUNCATE)` / Rust `VACUUM INTO`）与 `PRAGMA quick_check`，支持跨引擎无损互导。
- **客户端实现**：
  - Android / JVM：`core:remote`（OkHttp + 单连接 SSE + `BackendRouter` 单总插座 `MioClient : MioApi`）；
  - 桌面端（Windows / macOS / Linux）：`desktop/src/` 统一单总插座 `MioBackendClient`（同走 `/api/v1/*` + SSE）。
- **鉴权与错误响应机制**：
  - 常规 API / SSE：`Authorization: Bearer <token>`，服务端 `ServerAuth` 常量时间比对。
  - 媒体直链（图片 / 视频 Range 流 / 头像）：`GET /api/v1/media/sign?ref=...` 签发两参短时 HMAC-SHA256 签名路径（`?ref=<ref>&sig=<exp>.<b64url>`，免在 `<img/video>` URL 暴露长期 Token）；`GET /api/v1/media/content` 支持 `ETag` / `If-None-Match`（304）与单段 `Range`（206 / 416）。
  - 健康探测：`GET /api/v1/health` 免鉴权，返回 `{ "ok": true, "protocolVersion": 1 }`；节点元信息：`GET /api/v1/info`（鉴权后返回 `nodeId` / `name` / `osName` / `arch` / `protocolVersion` / `capabilities` / `platform` / `runtimeMode`，双核统一 `runtimeMode = "server"`）。
  - 统一错误口径：双核对鉴权失败（401）、畸形 JSON / 缺参（400）、未实现平台能力（501）与业务错误一律返回结构化 `ApiError { code, message }` JSON。

### 1.1 节点能力标准词典（`GET /api/v1/info` `capabilities`）

> **双能力表分离铁律**：`/api/v1/info` 下发的 `capabilities` **仅描述当前所连 Agent 节点的后端与宿主机工具能力（`nodeCapabilities`）**；客户端窗口壳自身能力（桌面悬浮伙伴、系统托盘、开机自启、窗口标题栏风格、Android 流体云通知等）归属**本机壳子能力表（`shellCapabilities`）**，由各端客户端本地维护，绝不混入 `/api/v1/info`。

JVM（[ServerProtocol.kt](../../core/server-api/src/main/java/com/mine/mio/core/server/api/ServerProtocol.kt)）与 Rust（[protocol.rs](../../core-rs/crates/mio-model/src/protocol.rs)）严格共用下列精确字符串常量：

| 分组 | 标准常量字符串 | 含义与 UI 显隐归属 |
|---|---|---|
| **通用核心（13 项，双核常态宣告）** | `core.chat` | 基础对话、服务商、模型、角色卡、预设、正则、全局/会话配置 |
| | `workenv` | 宿主机真实工作区目录、文件读写、搜索、Shell 终端与审批 |
| | `knowledge` | 知识库（向量检索 + FTS 混合 RAG） |
| | `memory` | 全局 + 工作区两层记忆 |
| | `skills` | `SKILL.md` 技能目录与按需加载 |
| | `plugins` | 插件管理、三档安装围栏、插件配置与沙箱运行 |
| | `automation` | 定时 Cron / 轮次自动化任务（旧别名 `flows` 已彻底移除） |
| | `media` | 图库、媒体上传、签名直链与 Range 播放 |
| | `stats` | 用量统计、存储占用与清理 |
| | `web_search` | 网页搜索引擎配置与 `web_search` 工具 |
| | `voice` | 语音配置、ASR 语音转写与 TTS 语音合成 |
| | `creation` | 简单生图、ComfyUI 高级生图与视频生成任务 |
| | `observability.flow` | 活体数据流可观测性外挂通道（`/api/v1/flow/stream` + `/api/v1/flow/snapshot`，12 模块真实数据流向与零开销订阅） |
| **平台插头（5 项，按插头与探测动态宣告）** | `browser` | 无头/嵌入式浏览器控制（安卓 WebView / 桌面 CDP，按本机探测动态宣告） |
| | `mobile` | Android 手机自动化操控（无障碍 / 截屏 / Shizuku ADB，20 件 `mobile_*` 工具） |
| | `device` | 宿主机设备级桥接能力（Android / Windows 专属设备桥） |
| | `workenv.proot` | Android 专属 PRoot Linux 容器工具链（桌面与无头 Linux 原生 Shell 节点**不宣告**） |
| | `local_audio` | 节点本机音频录音/直出能力 |

### 1.2 桌面端 Sidecar 启动与握手契约（`mio-server-rs --ready-json`）

桌面端（`desktop/src-tauri`）托管本地 Rust 内核时，推荐以 Tauri 2 Sidecar 方式拉起 `mio-server-rs`，避免把 13 Crate 编入窗口壳：

- **推荐启动参数**：
  ```text
  mio-server-rs --host 127.0.0.1 --port 0 --token <宿主生成的32字节随机Token> --data-dir <应用数据目录> --ready-json
  ```
- **日志与握手隔离**：携带 `--ready-json` 后，服务端将全部 `tracing` 运行日志导向 `stderr`，`stdout` 保持绝对纯净；在 TCP 端口绑定就绪后立即向 `stdout` 刷出**单行**握手记录（不含 `token`，避免凭据落入日志）：
  ```text
  MIO_READY {"baseUrl":"http://127.0.0.1:54321","host":"127.0.0.1","port":54321,"nodeId":"...","name":"...","protocolVersion":1,"stateFile":"..."}
  ```
- **一键构建 Sidecar 二进制**：执行 `powershell -NoProfile -ExecutionPolicy Bypass -File .\core-rs\scripts\build-sidecar.ps1`（默认输出至 `out/sidecar/mio-server-rs-<target-triple>.exe`，加 `-OutDir` 可直接落入桌面端 `src-tauri/binaries/`）。
- **宿主接管流程**：`src-tauri` 读取到以 `MIO_READY ` 开头的首行 → 解析 `baseUrl`（配合宿主自持的 `token`）→ 注入前端唯一插座 `MioBackendClient` → 后续全链路与连接远端服务器 100% 一致；窗口退出时向子进程发送终止信号优雅停机。

### 1.3 外置 Web UI 同端口托管与 Cookie 锁屏会话契约

`mio-server-rs` 保持无头源码纯粹性，通过外置目录挂载 `desktop/dist` 静态产物，与 `/api/v1/*` 同端口运行：

- **启动参数与环境变量**：
  - `--web-dir <path>` / `MIO_WEB_DIR`：外置静态 Web UI 根目录（非 Sidecar 模式下未显式传参时亦自动探测可执行文件同级 `./web/index.html`；`--no-web` 可显式关闭）；Vite hashed `/assets/*` 返回 `immutable` 强缓存，`index.html` / `manifest.webmanifest` 返回 `no-cache` 支持不停服热替换，非 `/api/` SPA 路径自动回退 `index.html`，严格拦截路径穿越。
  - `--web-password <pwd>` / `MIO_WEB_PASSWORD`：可选 Web 专用登录口令；缺省时直接复用服务端 `--token` 解锁（常量时间比对）。
  - `--hide-lock-profile` / `MIO_HIDE_LOCK_PROFILE=1`：可选公网隐身开关，未登录锁屏态隐藏用户头像与昵称。
- **Web 锁屏会话端点（`/api/v1/auth/*`，与原有 `Authorization: Bearer` 鉴权并存）**：
  - `GET /api/v1/auth/status`（免鉴权）：仅返回 `{ authRequired, authenticated, nodeId, nodeName, displayName, hasAvatar, avatarUrl, webMode, hasCustomPassword }`，未认证前严禁泄露任何业务数据。
  - `GET /api/v1/auth/lock-avatar`（免鉴权）：未启用 `--hide-lock-profile` 时返回用户头像字节流（`no-cache`），否则返回 404。
  - `POST /api/v1/auth/unlock`（免鉴权，内置按 IP 连续错 5 次锁 60s 指数退避防爆破限流）：接受 `{ passphrase, remember }`，校验通过后签发 `mio_session=<32B-rand>; Path=/; HttpOnly; SameSite=Lax`（勾选 `remember` 追加 `Max-Age=604800`，识别 `X-Forwarded-Proto: https` 自动附加 `Secure`，兼容局域网纯 HTTP 与反代 HTTPS）。
  - `POST /api/v1/auth/logout`（支持 `?all=1` 撤销全部设备）：服务端销毁会话记录并下发 `Max-Age=0` 清除 Cookie。

---

## 2. HTTP REST 路由总览（前缀 `/api/v1`，JVM 与 Rust 301/301 全量对齐）

> 2026-12-13 经全量机扫复核确认：JVM `core:server` 与 Rust `mio-server` 共 **301** 个 `/api/v1/*` 端点 **100% 路由与线协议对齐**（0 缺失、0 私有分叉路由）；所有历史废弃能力（`.mcb`/AES 密码备份、`/backup/restore`、旧 `ServerCapabilities.FLOWS`、`ModelType.VIDEO`、旧非标 `/images/generate` / `/comfy/*` / `/videos/*` / `/voice/{asr,tts}`、`Tavily`/`Google` 搜索引擎、`/plugins/{id}/invoke/*`、`/subagents*` 与 `/checkpoints` HTTP 路由、`_noop` 占位路由）已双核清零。

| 路由域 | 源码文件 | 核心端点 |
|---|---|---|
| **健康与节点信息** | `MioServerApp.kt` | `GET /health`、`GET /info`、`GET /events`（唯一 SSE 事件流） |
| **核心实体与消息树** | `routes/CoreRoutes.kt` | `/providers/*`、`/models/*`、`/assistants/*`（仅角色卡 CRUD / `copy` / `session-ids`）、`/sessions/*`（CRUD / `batch-delete` / `batch-pin` / `title` / `assistant` / `pinned` / `config` / `config/reset` / `touch` / `branch` / `messages` / `messages/window` / `messages/user`）、`/messages/*`（`versions` / `select` / `reset-after` / `unfold-summary`）、`/config`、`/selection` |
| **运行时调度与交互** | `routes/RuntimeRoutes.kt` | `/sessions/new`、`/sessions/send`、`/sessions/{id}/watch\|unwatch\|snapshot`、`permission/*`、`pending/*`（`promote` / `take` / `stop-and-send`）、`todos`、`submit`、`submit-card`、`stop`、`cancel`、`regenerate`、`edit`、`delete-message`、`select-version`、`compress`、`enqueue`、`/approvals/{requestId}`、`/questions/{questionId}`、`/runs/{runId}` |
| **运行时同步与 MCP** | `routes/RuntimeSyncRoutes.kt` | `/background-jobs/*`、`/runs/active-automations`、`/user-profile/*`（含 `/avatar`）、`/tools/catalog/*`、`/sessions/{id}/permission-env`、`/workenvs/workspace-sources`、`/mcp-runtime/*`（`snapshot` / `list-tools` / `check` / `invalidate` / `read-resource` / `call-app-tool` / `oauth/*`） |
| **资产、技能与统计** | `routes/AssetsRoutes.kt`、`AssistantAssetRoutes.kt` | `/presets/*`、`/regex/*`、`/regex-groups/*`、`/skills/*`（含 `bundled` 与文件树读写）、`/mcp-servers/*`、`/tools/settings\|descriptions`、`/stats/usage\|storage`、`/assistants/{id}/asset/{kind}` |
| **自动化** | `routes/AutomationRoutes.kt` | `/automations/*`（CRUD / `copy` / `scope` / `binding` / `run` / `config-base` / `execution-error/{sessionId}`） |
| **工作环境、工作区与文件** | `routes/WorkEnvRoutes.kt`、`FileRoutes.kt` | `/workspaces/*`（工作区真实目录 CRUD、改名、`PATCH /workspaces/{id}/avatar` 改头像）、`/workenvs/*`（多独立容器工作环境管理、无限制宿主机目录/文件浏览 `includeFiles=true`、容器内部文件树读写与导入导出 ZIP）、`/files/stat\|text\|raw`（支持 ETag 304） |
| **知识库与记忆** | `routes/KnowledgeMemoryRoutes.kt` | `/knowledge/bases/*`（文档导入/搜索/重建/重试/源文）、`/memory/*`（`files` / `file` / `write` / `replace` / `append` / `fields` / `pin` / `reorder`） |
| **媒体与创作** | `routes/MediaRoutes.kt`、`VoiceAndCreationRoutes.kt` | `/media/images/*`（含可选 `creation` 来源元数据以区分创作作品与聊天附件）、`upload`、`creations`（`POST` 发布创作作品）、`settings`（`GET` 读状态、`PUT /settings/r2` 校验保存加密凭据、`POST /settings/test` 测连通、`PATCH /settings/cloud-output` 切云端中转）、`sign`、`content`（支持 Range）；`/voice/*`（`profiles` / `asr/transcribe` / `tts/synthesize` / `tts/stream-pcm` / `gemini/*`）；`/creation/*`（生图/视频配置与任务队列） |
| **平台、运维与插件** | `routes/PlatformRoutes.kt`、`OpsAndPluginRoutes.kt`、`FlowRoutes.kt`（Rust `routes/observability.rs`） | `/providers/remote-models\|test-connection`、`/linux-env/*`、`/backup/*`（纯标准 ZIP：`estimate`/`inspect`/`export`/`import`/`cancel`）、`/storage/cleaner/*`、`/attachments/*`、`/web-search/*`、`/network-logs/*`、`/session-logs/*`、`/flow/snapshot`、`/flow/stream`（独立外挂 SSE）、`/plugins/*`（安装/启停/配置/UI 资产与动作桥） |

---

## 3. 实时 SSE 事件流与增量同步协议

客户端与服务端只维护**一条长连接 SSE**：`GET /api/v1/events`。

### 3.1 信封与断点续传（`Last-Event-ID`）

- 每条事件包装为 `ServerEventEnvelope(seq: Long, timestampMs: Long, event: ServerEvent)`，SSE 行内同步输出 `id: <seq>`；双核 `ServerEventBus` 均在总线锁内完成原子增序与分发（JVM 合并队列在跨事件合并时移至队尾），保证多并发发布下线上 `seq` 100% 严格单调递增、永不倒退。
- 服务端 `ServerEventBus` 维护 **1024 槽单调递增环形缓冲**；客户端断线重连携带 `Last-Event-ID: <lastSeq>`：
  - 若缺口仍在环形缓冲内，服务端按序补发遗漏事件，并发送 `Heartbeat(resumed = true)`；
  - 若服务端重启（`lastSeq > latestSeq`）或缓冲溢出（`lastSeq + 1 < oldestSeq`），双核均补发携带当前最新 `seq` 的全量 `Invalidate(scope = "all")` 推进客户端水位，避免重连循环；实时订阅通道发生 lag 溢出时同样发送全量失效或会话快照自愈。

### 3.2 流式增量 `PartPatch` 协议

| 事件类型 | 作用 | 关键字段与契约 |
|---|---|---|
| `display_started` / `display_ended` / `display_failed` | 回复展示生命周期边界 | `sessionId`、`replyId` |
| `display_parts_delta` | **主通道**：增量分片补丁流（$O(\Delta)$） | `baseRev -> rev` 严格连续；`ops: List<PartPatch>` 支持 `AppendText` / `AppendThinking` / `AppendPart` / `ReplacePart` / `Reset`。客户端校验 `baseRev` 断裂时 O(1) 触发快照自愈。 |
| `display_parts` | 兼容/全量重置快照 | `parts: List<ChatMessagePart>` |
| `display_stats` | Token 与速度统计更新 | `usage`、`stats` |
| `invalidate` | 数据域失效与终态升格 | `scope`（见 `InvalidateScopes` 32 个域）、`id`；终态回复落库时携带 `replyId` + `message` + `versions` 供客户端 0ms 原位升格，**仅 `replyId != null` 才清理服务端 `ServerPartsDeltaTracker`**。 |
| `session_snapshot` | 会话运行态全量注水 | 包含运行态、审批、待回答、权限、排队、Todo 及 `liveReply*` 在飞回复快照。 |
| `live_state` / `interactions` / `permission_state` / `pending_queue` / `todo_state` / `hook_executed` / `terminal` | 会话运行态与钩子轨迹实时投影 | 全部由 `RemoteSessionHub` 统一收口并维护按会话 `StateFlow` 盒；JVM 与 Rust 统一使用大写 `live.phase`（`ASSEMBLING` / `AWAITING_FIRST` / `STREAMING` / `TOOL_EXECUTING` / `AWAITING_ROUND` / `COMPLETED` / `FAILED`）。 |

### 3.3 活体数据流可观测性（Flow Tap）外挂通道契约

为避免高频模块遥测污染 `/api/v1/events` 的 1024 槽业务续传缓冲，活体拓扑观测走**按需订阅的独立示波器通道**（由 `/api/v1/info` 的 `observability.flow` 宣告支持；Android 同进程直连经 `MioApi.system.flowTelemetry.observe(sessionId)` 零 HTTP 消费）：

- **端点**：
  - `GET /api/v1/flow/snapshot?sessionId=<可选>`：拉取当前 `FlowSnapshot`；
  - `GET /api/v1/flow/stream?sessionId=<可选>`：独立 SSE 长连接（鉴权同 `/api/v1/events`）；省略 `sessionId` 观察**全节点全局活体流**（含后台记忆提炼、知识库索引、定时任务、多会话并发），传入 `sessionId` 观察**该会话及其派生子代理的聚合数据流**（按 `sessionId == target || parentSessionId == target` 匹配）。
- **首帧与实时帧**：
  - 建连首帧立即推送 `event: flow_snapshot`（`{ topologyVersion: 1, serverTimeMs, activeFlows, recentFlows }`，近期环形保留 **256 条**，保障持续光纤尾迹与多轮历史回看），保证中途点开实况页立即可见当下在飞连线；
  - 后续实时推送 `event: flow_signal`（`id: <seq>`），每 15 秒推送 `event: heartbeat`；断开连接自动递减服务端订阅计数，无订阅者时高频 `stream` 脉冲与 `detail` 生成零分配跳过。
- **12 个标准模块 ID（`from` / `to`）**：
  `client`、`inbox`、`prompt`、`memory`、`knowledge`、`compaction`、`guard`、`llm`、`tools`、`runtime`、`subagent`、`storage`（其中 `runtime` 通过 `subTarget` 细分为 `workenv.shell` / `workenv.file` / `browser.cdp` / `device.desktop` / `device.mobile` / `mcp.<server>` / `plugin.<id>` / `web_search` / `creation`）。
- **端口针脚与父子谱系扩展字段（100% 向后兼容可选字段）**：
  - `fromPort` / `toPort`（可选字符串，对齐 `FlowPorts` / `flow_ports`）：把每条光纤精确锚定到卡片针脚，支撑**左侧数据源 → 中央上下文总线（`prompt`）→ 右侧推理/工具/子代理分支**拓扑：
    - 左侧数据源入总线：`storage:preset -> prompt:bus.preset`（`context.preset`）、`storage:history -> prompt:bus.history`（`context.history`）、`memory:recall -> prompt:bus.memory`（`context.memory`）、`storage:skills -> prompt:bus.skills`（`context.skills`）、`tools:catalog -> prompt:bus.tools`（`context.tools`）、`knowledge:search -> prompt:bus.knowledge`（`context.knowledge`）、`tools:results -> prompt:bus.tool_result`（`context.tool_result`）；
    - 总线出推理与双轨推流：`prompt:bus.out -> llm:llm.request`、`llm:llm.thinking -> client:client.thinking`（`thinking_stream`）、`llm:llm.reply -> client:client.reply`（`text_stream`）、`llm:llm.commit -> storage:storage.messages`；
    - 工具与门禁精确针脚：`llm:llm.tool_call -> tools:tools.dispatch`、`tools:tools.exec -> runtime/memory/knowledge:tool.<exact_name>`（MCP 为 `mcp.<server>.<tool>`）、`tools:<tool_port> -> guard:guard.approval|guard.permission|guard.hook`；
    - 子代理动态分支：`tools:tools.exec -> subagent:subagent.<agentId>`（活跃持续至子代理结束）与回执 `subagent:subagent.<agentId> -> tools:tools.subagent_result`；
  - `parentSessionId`（可选字符串）：子代理内部发射的所有信号自动携带父会话 ID，前端聚焦父会话即可实时动态生长子代理分支并联动其内部连线。
- **7 态生命周期（`phase`）**：
  - 活跃态：`start`（通道开启）、`stream`（150ms 窗口节流持续流脉冲，如 `llm -> client` 思考/正文双轨推字）、`wait`（人工审批 / 退避重试挂起）；
  - 终态：`ok`、`deny`、`error`、`cancelled`（携带自 `start` 起的真实 `durationMs`；双内核由 RAII / `try-finally` 保证 100% 闭合，杜绝僵尸连线）。

---

## 4. 权威源码入口

- 协议与 DTO：`core/server-api/src/main/java/com/mine/mio/core/server/api/`（[ServerEvents.kt](../../core/server-api/src/main/java/com/mine/mio/core/server/api/ServerEvents.kt)、[PartPatchCodec.kt](../../core/server-api/src/main/java/com/mine/mio/core/server/api/PartPatchCodec.kt)）、[FlowTelemetry.kt](../../core/model/src/main/java/com/mine/mio/core/model/observability/FlowTelemetry.kt) 与 Rust [flow.rs](../../core-rs/crates/mio-model/src/flow.rs)
- 服务端事件总线与路由：`core/server/src/main/java/com/mine/mio/core/server/`（[ServerEventBus.kt](../../core/server/src/main/java/com/mine/mio/core/server/ServerEventBus.kt)、[MioServerApp.kt](../../core/server/src/main/java/com/mine/mio/core/server/MioServerApp.kt)、[FlowRoutes.kt](../../core/server/src/main/java/com/mine/mio/core/server/routes/FlowRoutes.kt)）与 Rust [observability.rs](../../core-rs/crates/mio-server/src/routes/observability.rs)
- 活体探针中心：JVM [FlowTelemetryHub.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/observability/FlowTelemetryHub.kt) 与 Rust [flow_hub.rs](../../core-rs/crates/mio-session/src/flow_hub.rs)
- 客户端远端核心：`core/remote/src/main/java/com/mine/mio/core/remote/`（[BackendRouter.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/BackendRouter.kt)、[RemoteSessionHub.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteSessionHub.kt)、[RemoteFlowTelemetrySource.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteFlowTelemetrySource.kt)）
