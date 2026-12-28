//! 全异步 MCP 客户端（支持 `2026-07-28` 无状态 HTTP、`2025-11-25` Streamable HTTP + 404 自动重连、
//! Legacy SSE 长连接复用、Stdio 子进程池、`tools/list` 游标分页、MCP Apps `_meta.ui`/CSP 与 MCP Tasks 轮询）。

use crate::mcp_apps::{
    parse_mcp_app_ui_meta, parse_resource_with_csp, parse_tool_access_from_annotations,
    poll_mcp_task_if_needed,
};
use crate::mcp_http::rpc_http;
use crate::mcp_sse::SsePool;
use crate::mcp_transport::StdioPool;
use crate::registry::ToolResult;
use mio_llm::{TracedHttpClient, WireLogObserver};
use mio_model::{McpAppUiMeta, McpServer, McpTransport, ToolAccess};
use serde_json::{json, Map, Value};
use std::collections::{HashMap, HashSet};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio_util::sync::CancellationToken;

pub use crate::mcp_apps::{build_mcp_app_part, parse_tool_call_result};
pub use crate::mcp_transport::McpToolAdapter;

const MAX_LIST_PAGES: usize = 50;

/// 单次 MCP 调用附加选项（OAuth Bearer 令牌、长时任务超时覆盖与取消令牌）。
#[derive(Debug, Clone, Default)]
pub struct McpCallOptions {
    pub bearer_token: Option<String>,
    pub timeout: Option<Duration>,
    pub cancel: Option<CancellationToken>,
}

/// 带 HTTP 状态码与 `WWW-Authenticate` 挑战头的 MCP 错误。
#[derive(Debug, Clone)]
pub struct McpRpcError {
    pub message: String,
    pub status: Option<u16>,
    pub www_authenticate: Option<String>,
}

impl McpRpcError {
    pub fn plain(msg: impl Into<String>) -> Self {
        Self {
            message: msg.into(),
            status: None,
            www_authenticate: None,
        }
    }
}

impl std::fmt::Display for McpRpcError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.message)
    }
}

impl From<McpRpcError> for String {
    fn from(e: McpRpcError) -> Self {
        e.message
    }
}

/// MCP 工具描述（来自 `tools/list` 分页响应，含注解权限与 MCP Apps `_meta.ui`）。
#[derive(Debug, Clone)]
pub struct McpRemoteTool {
    pub name: String,
    pub description: String,
    pub input_schema: Value,
    pub access: ToolAccess,
    pub mcp_ui: Option<McpAppUiMeta>,
}

/// 已协商的远端 MCP HTTP 会话状态（对齐 JVM `McpSession`）。
#[derive(Debug, Clone)]
pub struct NegotiatedHttpSession {
    pub mode: String,
    pub protocol_version: String,
    pub session_id: Option<String>,
    pub server_name: Option<String>,
    pub supports_tasks: bool,
    pub url: String,
}

#[derive(Debug, Clone)]
pub struct McpClient {
    http: TracedHttpClient,
    sessions: Arc<Mutex<HashMap<String, NegotiatedHttpSession>>>,
    stdio_pool: StdioPool,
    sse_pool: SsePool,
}

impl Default for McpClient {
    fn default() -> Self {
        Self::new()
    }
}

impl McpClient {
    pub fn new() -> Self {
        // 不设客户端全局总超时（避免 Legacy SSE 长连接在 300s 被强制切断），所有普通 HTTP/POST 请求均显式附带单次超时。
        let http = TracedHttpClient::from_client(
            reqwest::Client::builder()
                .connect_timeout(Duration::from_secs(15))
                .build()
                .expect("failed to build MCP HTTP client"),
        );
        Self {
            http,
            sessions: Arc::new(Mutex::new(HashMap::new())),
            stdio_pool: StdioPool::default(),
            sse_pool: SsePool::default(),
        }
    }

    pub fn with_wire_observer(mut self, observer: Option<WireLogObserver>) -> Self {
        self.http = self.http.with_observer(observer);
        self
    }

    pub fn negotiated_status(&self, server_id: &str) -> Option<NegotiatedHttpSession> {
        self.sessions
            .lock()
            .ok()
            .and_then(|g| g.get(server_id).cloned())
    }

    pub fn invalidate_session(&self, server_id: &str) {
        let old = self
            .sessions
            .lock()
            .ok()
            .and_then(|mut g| g.remove(server_id));
        self.stdio_pool.invalidate(server_id);
        self.sse_pool.invalidate(server_id);
        if let Some(sess) = old {
            if let Some(sid) = sess.session_id.filter(|s| !s.trim().is_empty()) {
                if let Ok(handle) = tokio::runtime::Handle::try_current() {
                    let http = self.http.clone();
                    let url = sess.url;
                    let ver = sess.protocol_version;
                    handle.spawn(async move {
                        let mut headers = reqwest::header::HeaderMap::new();
                        if let Ok(hv) = reqwest::header::HeaderValue::from_str(&sid) {
                            headers.insert(reqwest::header::HeaderName::from_static("mcp-session-id"), hv);
                        }
                        if let Ok(hv) = reqwest::header::HeaderValue::from_str(&ver) {
                            headers.insert(reqwest::header::HeaderName::from_static("mcp-protocol-version"), hv);
                        }
                        let _ = http
                            .delete(&url)
                            .headers(headers)
                            .timeout(Duration::from_secs(5))
                            .send()
                            .await;
                    });
                }
            }
        }
    }

    /// 优雅关闭 MCP 客户端：终止全部常驻 Stdio 子进程与 Legacy SSE 后台读任务，并清空会话缓存。
    pub async fn shutdown(&self) {
        if let Ok(mut g) = self.sessions.lock() {
            g.clear();
        }
        self.stdio_pool.shutdown().await;
        self.sse_pool.shutdown().await;
    }

    pub async fn list_tools(&self, server: &McpServer) -> Result<Vec<McpRemoteTool>, String> {
        self.list_tools_with_options(server, &McpCallOptions::default())
            .await
            .map_err(Into::into)
    }

    pub async fn list_tools_with_options(
        &self,
        server: &McpServer,
        opts: &McpCallOptions,
    ) -> Result<Vec<McpRemoteTool>, McpRpcError> {
        let mut out = Vec::new();
        let mut cursor: Option<String> = None;
        let mut seen_cursors: HashSet<String> = HashSet::new();

        for _ in 0..MAX_LIST_PAGES {
            let params = match &cursor {
                Some(c) => json!({ "cursor": c }),
                None => json!({}),
            };
            let resp = self.rpc(server, "tools/list", params, opts).await?;
            let arr = resp
                .get("tools")
                .and_then(Value::as_array)
                .cloned()
                .unwrap_or_default();
            for item in arr {
                let Some(obj) = item.as_object() else {
                    continue;
                };
                let Some(name) = obj.get("name").and_then(Value::as_str) else {
                    continue;
                };
                let description = obj
                    .get("description")
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string();
                let input_schema = obj
                    .get("inputSchema")
                    .cloned()
                    .unwrap_or_else(|| json!({ "type": "object", "properties": {} }));
                let access = parse_tool_access_from_annotations(obj);
                let mcp_ui = parse_mcp_app_ui_meta(obj);
                out.push(McpRemoteTool {
                    name: name.to_string(),
                    description,
                    input_schema,
                    access,
                    mcp_ui,
                });
            }
            let next = resp
                .get("nextCursor")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(ToOwned::to_owned);
            match next {
                Some(nc) if seen_cursors.insert(nc.clone()) => cursor = Some(nc),
                _ => break,
            }
        }
        Ok(out)
    }

    pub async fn call_tool(
        &self,
        server: &McpServer,
        tool_name: &str,
        arguments: &Map<String, Value>,
    ) -> Result<ToolResult, String> {
        self.call_tool_with_options(server, tool_name, arguments, &McpCallOptions::default())
            .await
            .map_err(Into::into)
    }

    pub async fn call_tool_with_options(
        &self,
        server: &McpServer,
        tool_name: &str,
        arguments: &Map<String, Value>,
        opts: &McpCallOptions,
    ) -> Result<ToolResult, McpRpcError> {
        let raw = self
            .call_tool_raw_with_options(server, tool_name, arguments, opts)
            .await?;
        Ok(parse_tool_call_result(&raw))
    }

    pub async fn call_tool_raw_with_options(
        &self,
        server: &McpServer,
        tool_name: &str,
        arguments: &Map<String, Value>,
        opts: &McpCallOptions,
    ) -> Result<Value, McpRpcError> {
        let initial = self
            .rpc_named(
                server,
                "tools/call",
                Some(tool_name),
                json!({ "name": tool_name, "arguments": Value::Object(arguments.clone()) }),
                opts,
            )
            .await?;
        poll_mcp_task_if_needed(self, server, initial, opts).await
    }

    pub async fn read_resource(
        &self,
        server: &McpServer,
        uri: &str,
    ) -> Result<mio_model::McpAppResourceDto, String> {
        self.read_resource_with_options(server, uri, &McpCallOptions::default())
            .await
            .map_err(Into::into)
    }

    pub async fn read_resource_with_options(
        &self,
        server: &McpServer,
        uri: &str,
        opts: &McpCallOptions,
    ) -> Result<mio_model::McpAppResourceDto, McpRpcError> {
        let resp = self
            .rpc(server, "resources/read", json!({ "uri": uri }), opts)
            .await?;
        Ok(parse_resource_with_csp(uri, &resp))
    }

    pub async fn call_app_tool(
        &self,
        server: &McpServer,
        name: &str,
        arguments: &Map<String, Value>,
    ) -> Result<Value, String> {
        self.call_app_tool_with_options(server, name, arguments, &McpCallOptions::default())
            .await
            .map_err(Into::into)
    }

    pub async fn call_app_tool_with_options(
        &self,
        server: &McpServer,
        name: &str,
        arguments: &Map<String, Value>,
        opts: &McpCallOptions,
    ) -> Result<Value, McpRpcError> {
        self.call_tool_raw_with_options(server, name, arguments, opts)
            .await
    }

    pub async fn list_prompts(
        &self,
        server: &McpServer,
    ) -> Result<Vec<mio_model::McpPromptDto>, String> {
        self.list_prompts_with_options(server, &McpCallOptions::default())
            .await
            .map_err(Into::into)
    }

    pub async fn list_prompts_with_options(
        &self,
        server: &McpServer,
        opts: &McpCallOptions,
    ) -> Result<Vec<mio_model::McpPromptDto>, McpRpcError> {
        let resp = self.rpc(server, "prompts/list", json!({}), opts).await?;
        let arr = resp
            .get("prompts")
            .and_then(Value::as_array)
            .cloned()
            .unwrap_or_default();
        let mut out = Vec::with_capacity(arr.len());
        for item in arr {
            let Some(obj) = item.as_object() else { continue };
            let Some(name) = obj.get("name").and_then(Value::as_str) else { continue };
            let description = obj.get("description").and_then(Value::as_str).map(ToOwned::to_owned);
            let arguments = obj
                .get("arguments")
                .and_then(Value::as_array)
                .map(|list| {
                    list.iter()
                        .filter_map(|a| {
                            let ao = a.as_object()?;
                            let aname = ao.get("name").and_then(Value::as_str)?;
                            Some(mio_model::McpPromptArgumentDto {
                                name: aname.to_string(),
                                description: ao.get("description").and_then(Value::as_str).map(ToOwned::to_owned),
                                required: ao.get("required").and_then(Value::as_bool).unwrap_or(false),
                            })
                        })
                        .collect()
                })
                .unwrap_or_default();
            out.push(mio_model::McpPromptDto {
                name: name.to_string(),
                description,
                arguments,
            });
        }
        Ok(out)
    }

    pub async fn get_prompt_with_options(
        &self,
        server: &McpServer,
        name: &str,
        arguments: &std::collections::BTreeMap<String, String>,
        opts: &McpCallOptions,
    ) -> Result<mio_model::McpGetPromptResultDto, McpRpcError> {
        let resp = self
            .rpc(
                server,
                "prompts/get",
                json!({ "name": name, "arguments": arguments }),
                opts,
            )
            .await?;
        let description = resp.get("description").and_then(Value::as_str).map(ToOwned::to_owned);
        let messages = resp
            .get("messages")
            .and_then(Value::as_array)
            .map(|arr| {
                arr.iter()
                    .filter_map(|m| {
                        let mo = m.as_object()?;
                        Some(mio_model::McpPromptMessageDto {
                            role: mo.get("role").and_then(Value::as_str).unwrap_or("user").to_string(),
                            content: mo.get("content").cloned().unwrap_or(Value::Null),
                        })
                    })
                    .collect()
            })
            .unwrap_or_default();
        Ok(mio_model::McpGetPromptResultDto {
            description,
            messages,
        })
    }

    pub async fn list_resources_with_options(
        &self,
        server: &McpServer,
        opts: &McpCallOptions,
    ) -> Result<Vec<mio_model::McpResourceEntryDto>, McpRpcError> {
        let resp = self.rpc(server, "resources/list", json!({}), opts).await?;
        let arr = resp
            .get("resources")
            .and_then(Value::as_array)
            .cloned()
            .unwrap_or_default();
        let mut out = Vec::with_capacity(arr.len());
        for item in arr {
            let Some(obj) = item.as_object() else { continue };
            let Some(uri) = obj.get("uri").and_then(Value::as_str) else { continue };
            let name = obj.get("name").and_then(Value::as_str).unwrap_or(uri).to_string();
            out.push(mio_model::McpResourceEntryDto {
                uri: uri.to_string(),
                name,
                description: obj.get("description").and_then(Value::as_str).map(ToOwned::to_owned),
                mime_type: obj.get("mimeType").and_then(Value::as_str).map(ToOwned::to_owned),
            });
        }
        Ok(out)
    }

    pub(crate) async fn rpc(
        &self,
        server: &McpServer,
        method: &str,
        params: Value,
        opts: &McpCallOptions,
    ) -> Result<Value, McpRpcError> {
        self.rpc_named(server, method, None, params, opts).await
    }

    async fn rpc_named(
        &self,
        server: &McpServer,
        method: &str,
        tool_name: Option<&str>,
        params: Value,
        opts: &McpCallOptions,
    ) -> Result<Value, McpRpcError> {
        match server.transport {
            McpTransport::Http => {
                rpc_http(&self.http, &self.sessions, server, method, tool_name, params, opts).await
            }
            McpTransport::Sse => self.sse_pool.rpc(&self.http, server, method, params, opts).await,
            McpTransport::Stdio => self
                .stdio_pool
                .rpc(server, method, params, opts)
                .await
                .map_err(McpRpcError::plain),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn stdio_failure_preserves_subprocess_stderr_diagnostics() {
        let client = McpClient::new();
        let (cmd, args) = if cfg!(windows) {
            (
                "cmd".to_string(),
                vec![
                    "/C".to_string(),
                    "echo MIO_STDIO_BOOM_DIAG 1>&2 & exit /B 1".to_string(),
                ],
            )
        } else {
            (
                "sh".to_string(),
                vec![
                    "-c".to_string(),
                    "echo MIO_STDIO_BOOM_DIAG >&2; exit 1".to_string(),
                ],
            )
        };
        let server = McpServer {
            id: "s1".to_string(),
            name: "BrokenStdio".to_string(),
            transport: McpTransport::Stdio,
            url: String::new(),
            command: cmd,
            args,
            headers_json: String::new(),
            enabled: true,
        };
        let err = client
            .rpc(&server, "tools/list", json!({}), &McpCallOptions::default())
            .await
            .expect_err("broken stdio server must error");
        assert!(
            err.message.contains("MIO_STDIO_BOOM_DIAG"),
            "expected stderr diagnostics in error, got: {}",
            err.message
        );
    }

    #[test]
    fn mcp_apps_ui_meta_and_csp_and_annotations_parse_correctly() {
        let tool_json = json!({
            "name": "chart_view",
            "title": "交互图表",
            "annotations": { "readOnlyHint": true },
            "_meta": {
                "ui": {
                    "resourceUri": "ui://charts/main.html",
                    "visibility": ["MODEL", "APP"]
                }
            }
        });
        let obj = tool_json.as_object().unwrap();
        assert_eq!(parse_tool_access_from_annotations(obj), ToolAccess::Read);
        let ui = parse_mcp_app_ui_meta(obj).expect("should parse _meta.ui");
        assert_eq!(ui.resource_uri, "ui://charts/main.html");
        assert_eq!(ui.visibility, vec!["model", "app"]);
        assert_eq!(ui.title, "交互图表");

        let res = parse_resource_with_csp(
            "ui://charts/main.html",
            &json!({
                "contents": [{
                    "mimeType": "text/html;profile=mcp-app",
                    "text": "<h1>Hi</h1>",
                    "_meta": {
                        "ui": {
                            "csp": {
                                "connectDomains": ["https://api.example.com/v1", "*.wildcard.bad"],
                                "resourceDomains": ["cdn.example.org"]
                            }
                        }
                    }
                }]
            }),
        );
        assert!(res.connect_domains.contains("api.example.com"));
        assert!(!res.connect_domains.iter().any(|d| d.contains("wildcard")));
        assert!(res.resource_domains.contains("cdn.example.org"));
    }
}
