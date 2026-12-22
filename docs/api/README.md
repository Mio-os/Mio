> **状态**：CANONICAL · **最后核对**：2026-12-22 · **覆盖范围**：`docs/api/` 全量 295 路径 / 344 HTTP+SSE 端点总览、单接口跨多逻辑设计哲学与分模块目录导航

# HTTP / SSE API 模块总览（344 端点）

本目录是 Mio Rust 真核（`mio-server`）对外暴露的 **295 条唯一路径 / 344 个 HTTP+SSE 端点**（0 条 WebSocket，3 条 SSE 流）的唯一权威说明书。

> **为什么按「模块 + 跨逻辑调用链」来写，而不只是贴一张 URL 表？**  
> 在 Mio 架构里，一条表面简单的 HTTP 接口往往横跨 4～10 个内部子系统：例如 `POST /api/v1/sessions/send` 会依次穿越会话出生、Actor 队列、Hook 拦截、Prompt 宏与上下文漏斗、LLM 流式自愈、工具批并发/审批/Spill/Shadow-Git、回执对账与自动续跑；`POST /api/v1/plugins/install` 会联动 ZIP 安全解包、三档风险围栏、工具名防冲突、QuickJS/Daemon 重启与 MCP `mcp.json` 同步并广播 6 路失效域。**因此下面每一篇模块文档都明确解析每条 API 覆盖的全部内部逻辑、数据库表与 SSE 副作用。**

---

## 一、API 模块文档目录

| 文档 | 覆盖端点与范围 | 核心解析内容 |
|---|---|---|
| [protocol-and-events.md](protocol-and-events.md) | **线协议、3 条 SSE 流、事件载荷与启动参数** | 三层分离鉴权（独立 PAT / OOBE + Cookie + TOTP / 短命 `X-Mio-Admin-Session` / HMAC 媒体直链）、8 种错误码、**16 种 `ServerEvent`**、**6 种 `PartPatch`**、**12 种 `ChatMessagePart`**、`SessionSnapshotDto` 补水、Sidecar `MIO_SERVER_TOKEN` 握手与 16 个 `mio-server` CLI 参数 |
| [core-and-config.md](core-and-config.md) | **核心配置、三层鉴权、TOTP、节点背景、服务商与资产（65 端点）** | `/health`、`/info`、`/events`、`/auth/*`（19 端点含 OOBE/会话/PAT/TOTP/锁屏资产）、`/node-background*`（5 端点双槽壁纸）、`/providers*`、`/models*`、`/assistants*`、`/config`、`/selection`、`/presets*`、`/regex*`、`/user-profile*` |
| [sessions-and-runtime.md](sessions-and-runtime.md) | **会话、对话运行态、审批、队列与后台作业（66 端点）** | `POST /sessions/send` **10 阶段全链路**、7 层级联删会话与 6 类磁盘 Sidecar 清理、单轨重生成/编辑剥 `NativeState`、`/stream` Lag 自愈、两步 `FULL` 权限提权、防伪造审批、CAS `stop-and-send`、后台作业与附件管理 |
| [workenv-and-extensions.md](workenv-and-extensions.md) | **工作区、环境、PRoot、MCP、插件、自动化与调试（119 端点）** | `/workspaces/*`（三层配置 + 零信任 `.mio/hooks.json`）、`/workenvs/*` + `/workenvs/fs/*`、`/linux-env*`（PRoot + 500ms 安装监听）、`/skills/*`（含缺 `trust_project_skill` 路由提示）、`/mcp-servers*` + `/mcp-runtime/*`（4 传输 + OAuth 2.1）、`/plugins/*`（1.0.0 + UI 桥）、`/tools/*` + `/web-search/*`、`/automations/*`（单飞 + 4 并发）与 `/debug/tools*` |
| [knowledge-media-and-ops.md](knowledge-media-and-ops.md) | **知识库、记忆、创作、媒体文件、备份与可观测（93+1 端点）** | `/knowledge/*`（DOCX/分块/嵌入/FTS5+余弦+RRF/Rerank）、`/memory/*`（CAS 乐观锁）、`/voice/*`（6 ASR + 11 TTS + 3 PCM 流）、`/creation/*`（ComfyUI 双存储 + 3 协议视频 Worker）、`/media/*`（R2 SigV4 回源 + Range）、`/files/*`（4 层白名单防 NTLM/XSS）、`/backup/*`（ZIP v3 + 冷启回滚）、`/stats/*`、`/storage/cleaner/*`、`/flow/*`、`/session-logs/*`、`/network-logs*` |

*(另：`GET /api/v1/runs/active-automations` 位于 `routes/sync.rs:31`，聚合当前 `RUNNING + RunSource::Schedule` 的活跃自动化运行列表；与上表合计 65 + 66 + 119 + 93 + 1 = **344 端点**，覆盖全仓 100% 路由。)*

---

## 二、统一 REST/SSE 通用架构契约

1. **挂载前缀与请求体限制**：全部业务接口统一挂载于 `/api/v1`；受保护子路由默认 `DefaultBodyLimit(64 MiB)`（用户/助手头像覆写为 `10 MiB`，备份导入/检查覆写为 `1 GiB` 流式落盘）。
2. **协议头与错误归一化**：所有响应统一注入 `X-Mio-Protocol: 1`；Axum 提取器纯文本错（400/413/415/422）经 `normalize_extractor_error_middleware` 转为标准 JSON `ApiError`。
3. **写操作 → 33 项 `InvalidateScope` 响应式刷新**：客户端不轮询全表，所有状态变更由服务端按 [contracts.json](../specs/contracts.json) 中锁定的 **33 个 `InvalidateScope`** 经 `/api/v1/events` 与 `/api/v1/sessions/{id}/stream` 精准推送局部失效或完整 `ChatMessage` 尾部合入。
4. **单接口多域联动示例（快速索引）**：
   - `DELETE /api/v1/assistants/{id}` → 解绑会话 + 外键级联删私有 `regex_groups`/`regex_scripts` → 广播 `assistants` + `sessions` + `regex`；
   - `POST /api/v1/plugins/install` → ZIP 校验 + 三档风险门禁 + 工具重名检查 + 原子替换 + 重启 Daemon + 同步 `mcp.json` → 广播 **6 联失效**（`plugins`/`tools`/`tool_catalog`/`skills`/`mcp`/`mcp_runtime`）；
   - `POST /api/v1/backup/import` → 不碰运行中 SQLite，解压校验 + 暂停恢复态媒体任务 → 写 `.pending_restore/ready.json` → 下次冷启开库前带回滚日志原子切换。
