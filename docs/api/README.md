> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：mio-server HTTP 与 SSE 接口模块索引及通用请求响应约定

# HTTP / SSE 接口总览

本目录记录 Rust 核心服务（`mio-server`）对外暴露的全部 `/api/v1/*` HTTP 接口与 3 条 SSE 事件流（无 WebSocket 端点）。

在 Mio 中，单个 HTTP 请求通常会跨多个内部模块完成状态流转。各分篇除列出请求路径与参数约束外，还会说明接口涉及的底层存储表、核心调用链以及触发的 SSE 事件或 `InvalidateScope` 副作用。

---

## 一、模块文档索引

| 文档 | 覆盖模块 | 主要内容 |
|---|---|---|
| [protocol-and-events.md](protocol-and-events.md) | 线协议、SSE 事件与启动参数 | 三层鉴权模型、8 类通用错误码、16 种 `ServerEvent`、6 种 `PartPatch`、12 种 `ChatMessagePart`、`SessionSnapshotDto` 补水机制、Sidecar `MIO_SERVER_TOKEN` 握手及 `mio-server` CLI 参数 |
| [core-and-config.md](core-and-config.md) | 核心配置、鉴权、服务商、助手与资产 | `/health`、`/info`、`/events`、`/auth/*`（OOBE、网页会话、PAT、TOTP、锁屏资产）、`/node-background*`、`/providers*`、`/models*`、`/assistants*`、`/config`、`/selection`、`/presets*`、`/regex*`、`/user-profile*` |
| [sessions-and-runtime.md](sessions-and-runtime.md) | 会话、对话运行态、审批与后台作业 | `POST /sessions/send` 10 阶段执行链路、会话级联删除与磁盘 Sidecar 清理、单轨编辑与重生成、`/stream` 追帧、两步 `FULL` 提权、审批与追问、CAS `stop-and-send`、后台作业与附件管理 |
| [workenv-and-extensions.md](workenv-and-extensions.md) | 工作区、环境、技能、MCP、插件与自动化 | `/workspaces/*`（三层配置与 `.mio/hooks.json`）、`/workenvs/*`、`/workenvs/fs/*`、`/linux-env*`、`/skills/*`、`/mcp-servers*` 与 `/mcp-runtime/*`（4 种传输与 OAuth 2.1）、`/plugins/*`、`/tools/*`、`/web-search/*`、`/automations/*`、`/debug/tools*` |
| [knowledge-media-and-ops.md](knowledge-media-and-ops.md) | 知识库、记忆、多模态创作、媒体与运维 | `/knowledge/*`、`/memory/*`（CAS 乐观锁）、`/voice/*`、`/creation/*`（图像、ComfyUI、视频）、`/media/*`（R2 SigV4 回源与 Range 流）、`/files/*`、`/backup/*`（ZIP v3 与冷启恢复）、`/stats/*`、`/storage/cleaner/*`、`/flow/*`、`/session-logs/*`、`/network-logs*` |

补充说明：`GET /api/v1/runs/active-automations` 定义于 `routes/sync.rs:31`，用于返回当前处于 `RUNNING` 且来源为 `RunSource::Schedule` 的活跃自动化运行列表。

---

## 二、通用请求与响应约定

1. **挂载前缀与请求体上限**：业务接口统一挂载于 `/api/v1`。受保护子路由默认限制 `DefaultBodyLimit(64 MiB)`；用户与助手头像上传覆写为 `10 MiB`，节点壁纸上传覆写为 `16 MiB`，备份导入与检查覆写为 `1 GiB` 流式落盘。
2. **协议头与错误归一化**：所有响应统一返回 `X-Mio-Protocol: 1`。Axum 提取器产生的纯文本错误（400 / 413 / 415 / 422）经 `normalize_extractor_error_middleware` 转换为 JSON 格式的 `ApiError`。
3. **响应式失效广播 (`InvalidateScope`)**：客户端不轮询全表。写操作落库后，服务端按 [contracts.json](../specs/contracts.json) 定义的 33 个 `InvalidateScope`，通过 `/api/v1/events` 与 `/api/v1/sessions/{id}/stream` 推送局部失效通知；`MESSAGES` 域可附带已提交的完整 `ChatMessage`，供客户端在时间线尾部直接合入。
4. **跨模块副作用示例**：
   - `DELETE /api/v1/assistants/{id}`：解绑关联会话的 `assistant_id`，通过外键级联删除该助手的私有 `regex_groups` 与 `regex_scripts`，随后广播 `assistants`、`sessions`、`regex` 三个失效域。
   - `POST /api/v1/plugins/install`：执行归档安全校验、风险分级确认与全局工具重名检查，原子替换目录后重启插件 Daemon / QuickJS 实例并同步 `mcp.json`，随后广播 `plugins`、`tools`、`tool_catalog`、`skills`、`mcp`、`mcp_runtime` 六个失效域。
   - `POST /api/v1/backup/import`：不直接写入运行中的 SQLite，先在暂存目录完成解压校验并暂停恢复态媒体任务，写入 `.pending_restore/ready.json`，待下次冷启动开库前带回滚目录原子切换。
