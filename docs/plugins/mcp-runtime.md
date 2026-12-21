> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：MCP 协议版本协商、Stdio/HTTP/SSE 传输状态机、OAuth 2.1、Tasks/UI/Skills 扩展与安全边界

# MCP 运行时与传输状态机

核心源码：[mcp.rs](../../core-rs/crates/mio-tools/src/mcp.rs) · [mcp_transport.rs](../../core-rs/crates/mio-tools/src/mcp_transport.rs) · [mcp_runtime.rs](../../core-rs/crates/mio-kernel/src/mcp_runtime.rs) · [mcp_oauth.rs](../../core-rs/crates/mio-kernel/src/mcp_oauth.rs)

---

## 一、协议版本与客户端宣告能力

`McpClient` 兼容三代 MCP 规范，并通过 `client_capabilities_json()` 向服务端宣告全部受支持扩展：

- **协议版本常量**：
  - `PROTOCOL_STATELESS = "2026-07-28"`
  - `PROTOCOL_STREAMABLE = "2025-11-25"`
  - `PROTOCOL_LEGACY_SSE = "2024-11-05"`
- **客户端宣告扩展**：
  - `resources: {}`
  - `io.modelcontextprotocol/tasks`（异步长任务轮询与取消 `tasks/cancel`）
  - `io.modelcontextprotocol/ui`（`mimeTypes: ["text/html;profile=mcp-app"]`，支持交互式 MCP Apps）
  - `MCP_SKILLS_EXTENSION_ID`（远端技能发现与读取）
- **单消息硬上限**：`MAX_MCP_MESSAGE_BYTES = 16 MiB`；工具列表分页硬上限 `MAX_LIST_PAGES = 50`；MCP App HTML 载荷上限 **`128 KiB`**。

---

## 二、4 种传输与连接状态机

| 传输类型 | 实现机制 | 异常恢复与取消保障 |
|---|---|---|
| **Stdio（本地子进程）** | `StdioPool` 按 `server.id` 维护常驻复用的 `Child` + `stdin`/`BufReader<stdout>` 连接槽，并保留 `stderr_tail` 排障缓冲（严禁丢弃 stderr） | 若命令/参数签名变化或子进程已退出，自动销毁重建并重跑 `initialize` + `initialized` 握手；任意调用出错、超时或收到 `CancellationToken` 时，立即从池中摘除并 `kill()` 失步子进程；服务停机时统一 `shutdown()` |
| **Streamable HTTP** | `POST` 携带 `Content-Type: application/json`、`Accept: application/json, text/event-stream`、`mcp-session-id`、`mcp-protocol-version`、`mcp-method`、`mcp-name`；同时支持纯 JSON 响应与单次 SSE 流响应 (`extract_json_from_response`) | 当服务端返回 `HTTP 404`（会话过期）时自动清空 `mcp-session-id` 并透明重新 `initialize` 重试；受 `TracedHttpClient` + SSRF 校验保护 |
| **Legacy SSE (`2024-11-05`)** | 监听 SSE 端点获取 `endpoint` 回调地址后通过 `POST` 发送 JSON-RPC 并从 SSE 流回收对应 `id` 的响应 | 断线重连并清理挂起请求 |
| **OAuth 2.1 鉴权流** | [mcp_oauth.rs](../../core-rs/crates/mio-kernel/src/mcp_oauth.rs) 自动解析 `WWW-Authenticate` 头、发现 `.well-known/oauth-protected-resource` 与 Authorization Server 元数据、PKCE 授权码交换与刷新令牌加密落盘 | Token 通过 `build_http_headers` 自动注入 `Authorization: Bearer <tok>`（若服务器手工 headers 已设 `Authorization` 则手工优先） |

---

## 三、工具同步、审批升级与 MCP Apps 调用链

1. **工具缓存聚合**：
   - `McpRuntimeManager` 汇总「SQLite `mcp_server` 启用项」与「已启用插件 `mcp.json` 条目」；
   - 缓存刷新（`POST /api/v1/mcp-runtime/refresh` 或 `POST /api/v1/tools/catalog/refresh-mcp`）后广播 `MCP_RUNTIME` + `TOOL_CATALOG` 失效域。
2. **安全权限升级（零盲信远端标注）**：
   - 远端 MCP 工具即使在 `annotations` 里自称 `readOnlyHint = true`（映射为 `ToolAccess::Read`），在 [ext_tools.rs:298-302](../../core-rs/crates/mio-kernel/src/runner/ext_tools.rs#L298-L302) 与 `code_mode_tool.rs:346-350` 中均会被**强制提升为 `ToolAccess::Unknown`**；
   - 因此在 `GUARDED` 模式下，**每一次 MCP 工具调用都必须经过用户审批**，防止不可信远端服务伪装只读偷偷外泄数据或改写状态。
3. **MCP Apps 交互式回传**：
   - 当工具返回携带 `_meta.ui`（`resourceUri`）时，`call_tool_with_ui` 自动拉取对应 `text/html;profile=mcp-app` 资源并产出 `ChatMessagePart::McpApp`；
   - 用户在沙盒卡片内触发交互时，客户端经 `POST /api/v1/mcp-runtime/call-app-tool` 代理到后端再执行真实 MCP `tools/call`，凭证与网络永远不暴露给卡片 `iframe`/WebView。
