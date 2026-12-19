# Client-Server 协议与 API 契约

> **状态**：CANONICAL · **最后核对**：2026-12-19 · **覆盖范围**：Rust / JVM / Android / Desktop

本规范为 `/api/v1/*` 通信协议的唯一权威说明；所有标准能力词典、SSE `invalidate` 作用域、错误码与核心线协议枚举的**唯一机器真相**位于 [contracts.json](contracts.json)，由 `contractGate` 对 Rust、JVM 与 Desktop 三方机械校验。

---

## 1. 传输、鉴权与错误口径

- **协议基线**：`protocolVersion = 1`，统一路由前缀 `/api/v1`，协议头 `X-Mio-Protocol`。
- **鉴权机制**：
  - 常规 API / SSE：`Authorization: Bearer <token>`（常量时间比对）；
  - 媒体直链：`GET /api/v1/media/sign?ref=...` 签发短时 HMAC-SHA256 签名路径，`GET /api/v1/media/content` 支持 `ETag`（304）与单段 `Range`（206 / 416）；
  - 外置 Web UI 锁屏会话（`/api/v1/auth/{status,lock-avatar,unlock,logout}`）：`HttpOnly; SameSite=Lax` Cookie + 按真实对端 IP 防爆破限流（`logout?all=true` 需校验已认证会话或 Bearer Token）。
- **节点探测**：
  - `GET /api/v1/health`（免鉴权）：`{ ok, protocolVersion }`；
  - `GET /api/v1/info`（鉴权）：返回 `nodeId`、`name`、`osName`、`arch`、`protocolVersion`、`capabilities`（`nodeCapabilities`）、`platform`、`runtimeMode`、`sandboxBackend`、`sandboxReady`。
- **统一错误体**：所有 4xx / 5xx 返回结构化 `ApiError { code, message, retryable }`（标准 `code` 见 [contracts.json](contracts.json)）。

---

## 2. 节点能力双表与线协议关键约定

1. **能力词典（19 项 = 13 通用核心 + 6 平台插头）**：精确枚举见 [contracts.json](contracts.json)；三端权威代码位置：
   - Rust：[mio-model/src/protocol.rs](../../core-rs/crates/mio-model/src/protocol.rs)
   - Kotlin 客户端：[ServerProtocol.kt](../../core/server-api/src/main/java/com/mine/mio/core/server/api/ServerProtocol.kt)
   - Desktop：[capabilities.ts](../../desktop/src/api/capabilities.ts)
2. **核心线协议字面量红线**（经 `contractGate` 锁死，严禁各端自造别名）：
   - `backgroundJobState`：全小写 `running` / `finished` / `failed` / `cancelled`；
   - `sessionStorageAccess`（`/sessions/{id}/permission-env`）：`NONE` / `SHARED` / `SHARED_UNAVAILABLE`；
   - `toolApproval`：`ALLOW` / `ASK` / `DENY`；
   - `sandboxMode`：`off` / `strict`；`sandboxNetwork`：`inherit` / `deny`；
   - `ProviderType`（5 原生协议）：`OpenAI`（统一发送现代 `max_completion_tokens` 并原样透传宏引擎/预设 `system`/`developer` 角色，不提供旧 `max_tokens` 与冗余方言 UI）/ `OpenAIResponses` / `Google` / `GeminiInteractions`（默认 GA `https://generativelanguage.googleapis.com/v1` + `/interactions`）/ `Claude`；
   - `Provider.protocolConfig`（`mio.db` v2 `provider.protocol_config`）：稀疏 `ProtocolDialectPatch` JSON 字符串。`PUT /api/v1/providers/{id}` 在写入边界执行严格校验（未知字段、正整数字段为 `0`/`""`、未知 `presetId`、空白 `anthropicVersion`、空或越界 `retryableHttpStatuses` 均返回 HTTP `400 BAD_REQUEST`；空串与显式 `null` 合法放行）；SQLite 读取侧前向容错跳过未来版本未知字段；
   - `agent_config` 合并输出严禁泄露 `null` 字段，防止击穿强类型客户端解码；
   - **三层配置与 Copy-on-Create 快照**：`agent_config` 复用 `(scope, owner_id)` 存 `GLOBAL` / `WORKSPACE` / `SESSION` 三层（零 SQLite schema 变更）。未落户新对话改配置只写端侧 `(nodeId, workspaceId)` 稀疏草稿，绝不静默写穿 `GLOBAL`；同作用域的软配置权限草稿（默认 `GUARDED`，升 `FULL` 走端侧二次确认，绝不提升进 `GLOBAL` / `WORKSPACE` 默认）随 `NewChatDto { workspaceId, draftConfig, permissionMode }` 一并送达内核。首条消息建会话时，内核按 `Builtin → Global → Workspace[W] → draftConfig` 一次性物化 27 项 Class A 字段为完整 `SESSION` 快照（空白 `assistantId` 绝不静默补 `"a1"`），若带合法 `permissionMode` 同步原子落盘 `session_permission`（`FULL` 签发独立 `grant_id` UUID）并预热运行态，非法枚举返回 HTTP `400`；此后改全局或工作区默认绝不反向污染历史会话；Class B 运行时依赖（Provider 密钥、全局 MCP `enabled` 总闸、全局 `deny`）始终实时回查。

---

## 3. SSE 事件流与刷新闭环

- **唯一事件端点**：`GET /api/v1/events`（支持 `Last-Event-ID` 环形缓冲断点续传），所有事件封装为 `ServerEventEnvelope { seq, timestampMs, event }`。
- **数据失效刷新（`invalidate`）**：32 个标准作用域见 [contracts.json](contracts.json) 与 [ServerEvents.kt](../../core/server-api/src/main/java/com/mine/mio/core/server/api/ServerEvents.kt)。
  - 全部 `/messages/*` 写路由发射 `messages` 时必须携带真实 `Some(sessionId)`；
  - 后台作业、自动化、插件运行态、生图落库、内置写工具与插件写桥均实时发射对应 `scope`。
- **活体数据流可观测性（独立外挂）**：节点宣告 `observability.flow` 时提供 `GET /api/v1/flow/stream` 与 `GET /api/v1/flow/snapshot`。

---

## 4. 路由模块域地图（前缀 `/api/v1`）

| 域 | Rust 路由入口（`core-rs/crates/mio-server/src/`） | 核心能力范围 |
|---|---|---|
| 健康 / 节点 / 鉴权 / 事件 / 核心模型 | [lib.rs](../../core-rs/crates/mio-server/src/lib.rs) · [web_auth.rs](../../core-rs/crates/mio-server/src/web_auth.rs) · [routes/core.rs](../../core-rs/crates/mio-server/src/routes/core.rs) | `lib.rs`：`/health`、`/info`、`/events`；`web_auth.rs`：`/auth/*`；`routes/core.rs`：`/providers/*`、`/models/*`、`/assistants/*`、`/config`、`/selection` |
| 会话 / 消息树 / 快照 | [routes/sessions.rs](../../core-rs/crates/mio-server/src/routes/sessions.rs) | `/sessions/*`、`/messages/*`、`/sessions/{id}/checkpoints*` |
| 运行时与交互 | [routes/runtime.rs](../../core-rs/crates/mio-server/src/routes/runtime.rs) | `/sessions/{send,watch,snapshot,permission,pending,todos,stop,cancel,compress}`、`/sessions/{id}/stream`、`/runs*`、`/approvals/*`、`/questions/*` |
| 运行时同步 / 工具设置 / 统计 / Linux 容器 | [routes/sync.rs](../../core-rs/crates/mio-server/src/routes/sync.rs) | `/background-jobs*`、`/runs/active-automations`、`/user-profile*`、`/stats/*`、`/storage/cleaner/*`、`/tools/settings*`、`/tools/vercel/*`、`/attachments/*`、`/linux-env*` |
| 工作区 / 工作环境 / 技能 / 宿主机 FS | [routes/workenv.rs](../../core-rs/crates/mio-server/src/routes/workenv.rs) · [routes/workenvs_full.rs](../../core-rs/crates/mio-server/src/routes/workenvs_full.rs) · [routes/host_fs.rs](../../core-rs/crates/mio-server/src/routes/host_fs.rs) | `/workspaces/*`（含 `{id}/config`、`{id}/config/reset`、`hooks`、`hooks/trust`）、`/skills/*`（含 `/skills/catalog`）、`/mcp-servers/*`、`/workenvs/*`、`/workenvs/fs/*` |
| 资产 / 知识 / 记忆 | [routes/assets.rs](../../core-rs/crates/mio-server/src/routes/assets.rs) · [routes/knowledge_memory.rs](../../core-rs/crates/mio-server/src/routes/knowledge_memory.rs) | `/presets/*`、`/regex/*`、`/regex-groups/*`、`/knowledge/*`、`/memory/*` |
| MCP / 插件 / 自动化 | [routes/mcp_runtime.rs](../../core-rs/crates/mio-server/src/routes/mcp_runtime.rs) · [routes/plugins.rs](../../core-rs/crates/mio-server/src/routes/plugins.rs) · [routes/automations.rs](../../core-rs/crates/mio-server/src/routes/automations.rs) | `/mcp-runtime/*`（Tools / Prompts / Resources / Skills / OAuth）、`/tools/catalog/refresh-mcp`、`/plugins/*`、`/automations/*`（含 `/automations/tick` Doze 即刻触发） |
| 创作 / 语音 / 媒体 / 运维 / 可观测 | [routes/creation.rs](../../core-rs/crates/mio-server/src/routes/creation.rs) · [routes/files.rs](../../core-rs/crates/mio-server/src/routes/files.rs) · [routes/ops.rs](../../core-rs/crates/mio-server/src/routes/ops.rs) · [routes/observability.rs](../../core-rs/crates/mio-server/src/routes/observability.rs) · [routes/debug_harness.rs](../../core-rs/crates/mio-server/src/routes/debug_harness.rs) | `/voice/*`、`/creation/*`、`/files/*`、`ops.rs`（`/media/*`、`/backup/*`、`/tools/catalog`、`/tools/descriptions`、`/web-search/*`）、`observability.rs`（`/network-logs`、`/session-logs/*`、`/flow/*`）、`debug_harness.rs`（`/debug/tools*`） |

---

## 5. Sidecar 握手与桌面托管契约

桌面端拉起本地 `mio-server-rs` Sidecar 时使用：
`mio-server-rs --host 127.0.0.1 --port 0 --token <32B-rand> --data-dir <dir> --ready-json`

- 携带 `--ready-json` 后全部日志输出至 `stderr`，端口绑定就绪后向 `stdout` 刷出单行 `MIO_READY { baseUrl, host, port, nodeId, name, protocolVersion, stateFile }`（严禁输出 `token`）。
- 独立部署可通过 `--web-dir <dist>` 同端口托管静态 Web UI。
