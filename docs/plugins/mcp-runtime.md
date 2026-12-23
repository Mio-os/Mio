> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：MCP 协议版本协商、Stdio/HTTP/SSE 传输状态机、OAuth 2.1 鉴权及 Tasks/UI/Skills 扩展与权限控制

# MCP 运行时与传输状态机

核心源码：[mcp.rs](../../core-rs/crates/mio-tools/src/mcp.rs) · [mcp_transport.rs](../../core-rs/crates/mio-tools/src/mcp_transport.rs) · [mcp_runtime.rs](../../core-rs/crates/mio-kernel/src/mcp_runtime.rs) · [mcp_oauth.rs](../../core-rs/crates/mio-kernel/src/mcp_oauth.rs)

---

## 一、协议版本、宣告能力与配额限制

`McpClient` 兼容三代 MCP 协议版本，并在初始化握手时通过 `client_capabilities_json()` 向服务端宣告支持的扩展能力：

- **协议版本常量**
  - `PROTOCOL_STATELESS = "2026-07-28"`
  - `PROTOCOL_STREAMABLE = "2025-11-25"`
  - `PROTOCOL_LEGACY_SSE = "2024-11-05"`
- **客户端宣告扩展**
  - `resources: {}`
  - `io.modelcontextprotocol/tasks`：异步长任务轮询与 `tasks/cancel` 取消
  - `io.modelcontextprotocol/ui`：声明 `mimeTypes: ["text/html;profile=mcp-app"]`，支持交互式 MCP Apps
  - `MCP_SKILLS_EXTENSION_ID`：远端技能发现与读取
- **消息与资源配额**
  - 单条消息体积上限：`MAX_MCP_MESSAGE_BYTES = 16 MiB`
  - 工具列表分页上限：`MAX_LIST_PAGES = 50`
  - MCP App HTML 资源载荷上限：`128 KiB`

---

## 二、传输连接与 OAuth 2.1 鉴权

### 2.1 Stdio（本地子进程池 `StdioPool`）

- **常驻复用**：`StdioPool` 按 `server.id` 维护常驻复用的 `Child` 进程与 `stdin` / `BufReader<stdout>` 连接槽，并保留 `stderr_tail` 缓冲用于排障（不丢弃子进程 `stderr`）。
- **重建与取消**：当命令或参数签名变化、或子进程已退出时，自动销毁旧槽位并重新执行 `initialize` + `initialized` 握手。任意调用出错、超时或收到 `CancellationToken` 时，立即从池中移除并 `kill()` 失步子进程；核心停机时统一执行 `shutdown()`。

### 2.2 Streamable HTTP

- **请求头与响应解析**：`POST` 请求携带 `Content-Type: application/json`、`Accept: application/json, text/event-stream` 以及 `mcp-session-id`、`mcp-protocol-version`、`mcp-method`、`mcp-name`；`extract_json_from_response` 同时兼容纯 JSON 响应与单次 SSE 流响应。
- **会话过期重连**：服务端返回 `HTTP 404`（会话过期）时，客户端自动清空 `mcp-session-id` 并重新执行 `initialize` 后透明重试。所有出站请求均受 `TracedHttpClient` 与 SSRF 校验保护。

### 2.3 Legacy SSE（`2024-11-05`）

- 订阅 SSE 端点获取 `endpoint` 回调地址后，通过 `POST` 发送 JSON-RPC 请求，并从 SSE 流按 `id` 回收对应响应；连接断开时自动重连并清理挂起请求。

### 2.4 OAuth 2.1 鉴权流

- **元数据发现与换票**：[mcp_oauth.rs](../../core-rs/crates/mio-kernel/src/mcp_oauth.rs) 自动解析 `WWW-Authenticate` 响应头，探测 `.well-known/oauth-protected-resource` 与 Authorization Server 元数据，执行 PKCE 授权码交换并将刷新令牌加密落盘。
- **请求头注入**：`build_http_headers` 自动附加 `Authorization: Bearer <tok>`；若服务器配置的手工 `headers` 已指定 `Authorization`，则优先保留手工配置。

---

## 三、工具同步、权限升级与 MCP Apps 调用链

### 3.1 工具缓存聚合与失效广播

- `McpRuntimeManager` 合并 SQLite `mcp_server` 表中的启用项与已启用插件 `mcp.json` 中的服务器条目。
- 调用 `POST /api/v1/mcp-runtime/refresh` 或 `POST /api/v1/tools/catalog/refresh-mcp` 刷新缓存后，统一广播 `MCP_RUNTIME` 与 `TOOL_CATALOG` 失效域。

### 3.2 `GUARDED` 模式权限升级（`Read` → `Unknown`）

- 远端 MCP 工具即使在 `annotations` 中声明 `readOnlyHint = true`（映射为 `ToolAccess::Read`），在 [ext_tools.rs:298-302](../../core-rs/crates/mio-kernel/src/runner/ext_tools.rs#L298-L302) 与 `code_mode_tool.rs:346-350` 中均会被统一提升为 `ToolAccess::Unknown`。
- 因此在 `GUARDED` 模式下，每次远端 MCP 工具调用均需经过用户审批，不凭远端自行声明的只读标注直接放行。

### 3.3 MCP Apps 交互式卡片

- **资源拉取**：当工具返回结果包含 `_meta.ui`（`resourceUri`）时，`call_tool_with_ui` 自动拉取对应 `text/html;profile=mcp-app` 资源，并生成 `ChatMessagePart::McpApp`。
- **交互代理**：用户在沙盒卡片内触发操作时，客户端经 `POST /api/v1/mcp-runtime/call-app-tool` 交由后端代理执行 MCP `tools/call`，不向卡片 `iframe` 或 WebView 暴露凭据与直连网络权限。
