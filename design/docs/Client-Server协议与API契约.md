# Mio Client-Server 协议与 API 契约

> 最后核对：2026-12-10 · 相关决策：[ADR-001](adr/ADR-001-三领地架构与单总插座.md)、[ADR-003](adr/ADR-003-SSE增量Delta与断点续传协议.md)

---

## 1. 传输总览与鉴权

- **协议版本**：`ServerProtocol.PROTOCOL_VERSION = 1`，统一路由前缀 `/api/v1`。
- **服务端实现**：`core:server`（Ktor Server CIO，纯 JVM），由 `:server`（独立 `mio-server`）或 Android 独立进程 `:mio_server` 托管。
- **客户端实现**：`core:remote`（OkHttp + 单连接 SSE + `BackendRouter` 单总插座 `MioClient`）。
- **鉴权机制**：
  - 常规 API / SSE：`Authorization: Bearer <token>`，服务端 `ServerAuth` 常量时间比对。
  - 媒体直链（图片 / 视频 Range 流 / 头像）：`GET /api/v1/media/sign` 签发短时 HMAC-SHA256 签名参数，免在 `<img/video>` URL 暴露长期 Token。
  - 健康探测：`GET /api/v1/health` 免鉴权，返回 `{ "ok": true, "protocolVersion": 1 }`；节点元信息：`GET /api/v1/info`（鉴权后返回 `nodeId` / `osName` / `arch` / `capabilities`）。

---

## 2. HTTP REST 路由总览（前缀 `/api/v1`）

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
| **媒体与创作** | `routes/MediaRoutes.kt`、`VoiceAndCreationRoutes.kt` | `/media/images/*`、`upload`、`sign`、`content`（支持 Range）；`/voice/*`（`profiles` / `asr/transcribe` / `tts/synthesize` / `tts/stream-pcm` / `gemini/*`）；`/creation/*`（生图/视频配置与任务队列） |
| **平台、运维与插件** | `routes/PlatformRoutes.kt`、`OpsAndPluginRoutes.kt` | `/providers/remote-models\|test-connection`、`/linux-env/*`、`/backup/*`（纯标准 ZIP：`estimate`/`inspect`/`export`/`import`/`cancel`）、`/storage/cleaner/*`、`/attachments/*`、`/web-search/*`、`/network-logs/*`、`/session-logs/*`、`/plugins/*`（安装/启停/配置/UI 资产与动作桥） |

---

## 3. 实时 SSE 事件流与增量同步协议

客户端与服务端只维护**一条长连接 SSE**：`GET /api/v1/events`。

### 3.1 信封与断点续传（`Last-Event-ID`）

- 每条事件包装为 `ServerEventEnvelope(seq: Long, timestampMs: Long, event: ServerEvent)`，SSE 行内同步输出 `id: <seq>`。
- 服务端 `ServerEventBus` 维护 **1024 槽单调递增环形缓冲**；客户端断线重连携带 `Last-Event-ID: <lastSeq>`：
  - 若缺口仍在环形缓冲内，服务端按序补发遗漏事件，并发送 `Heartbeat(resumed = true)`；
  - 若缺口超出缓冲，服务端直接发 `Heartbeat(resumed = false)`，客户端触发受控对账刷新（`acquireWatch` + 失效重拉）。

### 3.2 流式增量 `PartPatch` 协议

| 事件类型 | 作用 | 关键字段与契约 |
|---|---|---|
| `display_started` / `display_ended` / `display_failed` | 回复展示生命周期边界 | `sessionId`、`replyId` |
| `display_parts_delta` | **主通道**：增量分片补丁流（$O(\Delta)$） | `baseRev -> rev` 严格连续；`ops: List<PartPatch>` 支持 `AppendText` / `AppendThinking` / `AppendPart` / `ReplacePart` / `Reset`。客户端校验 `baseRev` 断裂时 O(1) 触发快照自愈。 |
| `display_parts` | 兼容/全量重置快照 | `parts: List<ChatMessagePart>` |
| `display_stats` | Token 与速度统计更新 | `usage`、`stats` |
| `invalidate` | 数据域失效与终态升格 | `scope`（见 `InvalidateScopes` 32 个域）、`id`；终态回复落库时携带 `replyId` + `message` + `versions` 供客户端 0ms 原位升格，**仅 `replyId != null` 才清理服务端 `ServerPartsDeltaTracker`**。 |
| `session_snapshot` | 会话运行态全量注水 | 包含运行态、审批、待回答、权限、排队、Todo 及 `liveReply*` 在飞回复快照。 |
| `live_state` / `interactions` / `permission_state` / `pending_queue` / `todo_state` / `hook_executed` / `terminal` | 会话运行态与钩子轨迹实时投影 | 全部由 `RemoteSessionHub` 统一收口并维护按会话 `StateFlow` 盒。 |

---

## 4. 权威源码入口

- 协议与 DTO：`core/server-api/src/main/java/com/mine/mio/core/server/api/`（[ServerEvents.kt](../../core/server-api/src/main/java/com/mine/mio/core/server/api/ServerEvents.kt)、[PartPatchCodec.kt](../../core/server-api/src/main/java/com/mine/mio/core/server/api/PartPatchCodec.kt)）
- 服务端事件总线与路由：`core/server/src/main/java/com/mine/mio/core/server/`（[ServerEventBus.kt](../../core/server/src/main/java/com/mine/mio/core/server/ServerEventBus.kt)、[MioServerApp.kt](../../core/server/src/main/java/com/mine/mio/core/server/MioServerApp.kt)）
- 客户端远端核心：`core/remote/src/main/java/com/mine/mio/core/remote/`（[BackendRouter.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/BackendRouter.kt)、[RemoteSessionHub.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteSessionHub.kt)）
