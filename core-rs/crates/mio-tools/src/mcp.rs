use crate::mcp_transport::{
    build_http_headers, extract_json_from_response, extract_rpc_result, extract_www_authenticate,
    http_status_error, rpc_sse,
};
use crate::registry::{Tool, ToolCallContext, ToolResult};
use async_trait::async_trait;
use mio_llm::{ToolDefinition, TracedHttpClient, WireLogObserver};
use mio_model::{McpServer, McpTransport, ToolAccess};
use serde_json::{json, Map, Value};
use std::collections::HashMap;
use std::process::Stdio;
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::io::{AsyncBufReadExt, AsyncReadExt, AsyncWriteExt, BufReader};
use tokio::process::Command;

/// 单次 MCP 调用附加选项（OAuth Bearer 令牌与长时任务超时覆盖）。
#[derive(Debug, Clone, Default)]
pub struct McpCallOptions {
    pub bearer_token: Option<String>,
    pub timeout: Option<Duration>,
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

/// MCP 工具描述（来自 `tools/list` JSON-RPC 2.0 响应）。
#[derive(Debug, Clone)]
pub struct McpRemoteTool {
    pub name: String,
    pub description: String,
    pub input_schema: Value,
}

/// 轻量全异步 MCP 客户端（支持 Streamable HTTP、Legacy SSE 与 Stdio 子进程 JSON-RPC 2.0）。
#[derive(Debug, Clone)]
pub struct McpClient {
    http: TracedHttpClient,
    session_ids: Arc<Mutex<HashMap<String, String>>>,
}

impl Default for McpClient {
    fn default() -> Self {
        Self::new()
    }
}

impl McpClient {
    pub fn new() -> Self {
        let http = TracedHttpClient::from_client(
            reqwest::Client::builder()
                .connect_timeout(Duration::from_secs(15))
                .timeout(Duration::from_secs(300))
                .build()
                .expect("failed to build MCP HTTP client"),
        );
        Self {
            http,
            session_ids: Arc::new(Mutex::new(HashMap::new())),
        }
    }

    pub fn with_wire_observer(mut self, observer: Option<WireLogObserver>) -> Self {
        self.http = self.http.with_observer(observer);
        self
    }

    pub fn invalidate_session(&self, server_id: &str) {
        if let Ok(mut g) = self.session_ids.lock() {
            g.remove(server_id);
        }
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
        let resp = self.rpc(server, "tools/list", json!({}), opts).await?;
        let arr = resp
            .get("tools")
            .and_then(Value::as_array)
            .cloned()
            .unwrap_or_default();
        let mut out = Vec::with_capacity(arr.len());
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
            out.push(McpRemoteTool {
                name: name.to_string(),
                description,
                input_schema,
            });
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
        let resp = self
            .rpc(
                server,
                "tools/call",
                json!({ "name": tool_name, "arguments": Value::Object(arguments.clone()) }),
                opts,
            )
            .await?;
        Ok(parse_tool_call_result(&resp))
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
        let first = resp
            .get("contents")
            .and_then(Value::as_array)
            .and_then(|a| a.first())
            .cloned()
            .unwrap_or_else(|| json!({}));
        let html = first
            .get("text")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string();
        let mime_type = first
            .get("mimeType")
            .and_then(Value::as_str)
            .unwrap_or("text/html;profile=mcp-app")
            .to_string();
        Ok(mio_model::McpAppResourceDto {
            uri: uri.to_string(),
            html,
            mime_type,
            connect_domains: std::collections::BTreeSet::new(),
            resource_domains: std::collections::BTreeSet::new(),
        })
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
        self.rpc(
            server,
            "tools/call",
            json!({ "name": name, "arguments": Value::Object(arguments.clone()) }),
            opts,
        )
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
            let description = obj
                .get("description")
                .and_then(Value::as_str)
                .map(ToOwned::to_owned);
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
                                description: ao
                                    .get("description")
                                    .and_then(Value::as_str)
                                    .map(ToOwned::to_owned),
                                required: ao
                                    .get("required")
                                    .and_then(Value::as_bool)
                                    .unwrap_or(false),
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
        let description = resp
            .get("description")
            .and_then(Value::as_str)
            .map(ToOwned::to_owned);
        let messages = resp
            .get("messages")
            .and_then(Value::as_array)
            .map(|arr| {
                arr.iter()
                    .filter_map(|m| {
                        let mo = m.as_object()?;
                        Some(mio_model::McpPromptMessageDto {
                            role: mo
                                .get("role")
                                .and_then(Value::as_str)
                                .unwrap_or("user")
                                .to_string(),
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
            let name = obj
                .get("name")
                .and_then(Value::as_str)
                .unwrap_or(uri)
                .to_string();
            out.push(mio_model::McpResourceEntryDto {
                uri: uri.to_string(),
                name,
                description: obj
                    .get("description")
                    .and_then(Value::as_str)
                    .map(ToOwned::to_owned),
                mime_type: obj
                    .get("mimeType")
                    .and_then(Value::as_str)
                    .map(ToOwned::to_owned),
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
        match server.transport {
            McpTransport::Http => self.rpc_http(server, method, params, opts).await,
            McpTransport::Sse => rpc_sse(&self.http, server, method, params, opts).await,
            McpTransport::Stdio => self
                .rpc_stdio(server, method, params, opts)
                .await
                .map_err(McpRpcError::plain),
        }
    }

    async fn ensure_http_initialized(
        &self,
        server: &McpServer,
        opts: &McpCallOptions,
    ) -> Result<(), McpRpcError> {
        let has_sid = self
            .session_ids
            .lock()
            .ok()
            .map(|g| g.contains_key(&server.id))
            .unwrap_or(false);
        if has_sid {
            return Ok(());
        }
        let init_body = json!({
            "jsonrpc": "2.0",
            "id": 0,
            "method": "initialize",
            "params": {
                "protocolVersion": "2025-03-26",
                "capabilities": {
                    "resources": {},
                    "extensions": {
                        mio_model::MCP_SKILLS_EXTENSION_ID: {}
                    }
                },
                "clientInfo": { "name": "mio-rs", "version": "0.1.0" }
            }
        });
        let headers = build_http_headers(server, opts, None);
        let timeout = opts.timeout.unwrap_or(Duration::from_secs(60));
        let resp = self
            .http
            .post(server.url.trim())
            .headers(headers)
            .timeout(timeout)
            .json(&init_body)
            .send()
            .await
            .map_err(|e| McpRpcError::plain(format!("MCP HTTP 请求失败：{e}")))?;
        let status = resp.status();
        if status.as_u16() == 401 || status.as_u16() == 403 {
            let www_auth = extract_www_authenticate(resp.headers());
            let detail = resp.text().await.unwrap_or_default();
            return Err(http_status_error(status, www_auth, &detail));
        }
        if status.is_success() {
            let sid = resp
                .headers()
                .get("mcp-session-id")
                .and_then(|v| v.to_str().ok())
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(ToOwned::to_owned);
            if let Some(ref s) = sid {
                if let Ok(mut g) = self.session_ids.lock() {
                    g.insert(server.id.clone(), s.clone());
                }
                let notif_headers = build_http_headers(server, opts, Some(s.as_str()));
                let _ = self
                    .http
                    .post(server.url.trim())
                    .headers(notif_headers)
                    .timeout(Duration::from_secs(10))
                    .json(&json!({ "jsonrpc": "2.0", "method": "notifications/initialized" }))
                    .send()
                    .await;
            }
        }
        Ok(())
    }

    async fn rpc_http(
        &self,
        server: &McpServer,
        method: &str,
        params: Value,
        opts: &McpCallOptions,
    ) -> Result<Value, McpRpcError> {
        if server.url.trim().is_empty() {
            return Err(McpRpcError::plain(format!(
                "MCP 服务器「{}」未配置 URL。",
                server.name
            )));
        }
        if method != "initialize" {
            self.ensure_http_initialized(server, opts).await?;
        }
        let session_id = self
            .session_ids
            .lock()
            .ok()
            .and_then(|g| g.get(&server.id).cloned());
        let body = json!({
            "jsonrpc": "2.0",
            "id": 1,
            "method": method,
            "params": params,
        });
        let body_bytes = serde_json::to_vec(&body)
            .map_err(|e| McpRpcError::plain(format!("MCP 请求序列化失败：{e}")))?;
        let headers = build_http_headers(server, opts, session_id.as_deref());
        let timeout = opts.timeout.unwrap_or(Duration::from_secs(60));

        let resp = self
            .http
            .post(server.url.trim())
            .headers(headers)
            .timeout(timeout)
            .body(body_bytes)
            .send()
            .await
            .map_err(|e| McpRpcError::plain(format!("MCP HTTP 请求失败：{e}")))?;
        if let Some(sid) = resp
            .headers()
            .get("mcp-session-id")
            .and_then(|v| v.to_str().ok())
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            if let Ok(mut g) = self.session_ids.lock() {
                g.insert(server.id.clone(), sid.to_string());
            }
        }
        if !resp.status().is_success() {
            let status = resp.status();
            let www_auth = extract_www_authenticate(resp.headers());
            let detail = resp.text().await.unwrap_or_default();
            return Err(http_status_error(status, www_auth, &detail));
        }
        let text = resp
            .text()
            .await
            .map_err(|e| McpRpcError::plain(e.to_string()))?;
        let json_payload = extract_json_from_response(&text);
        let parsed: Value = serde_json::from_str(json_payload)
            .map_err(|e| McpRpcError::plain(format!("MCP 响应 JSON 解析失败：{e}")))?;
        extract_rpc_result(parsed).map_err(McpRpcError::plain)
    }

    async fn rpc_stdio(
        &self,
        server: &McpServer,
        method: &str,
        params: Value,
        opts: &McpCallOptions,
    ) -> Result<Value, String> {
        if server.command.trim().is_empty() {
            return Err(format!("MCP Stdio 服务器「{}」未配置命令。", server.name));
        }
        let mut child = Command::new(server.command.trim())
            .args(&server.args)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .kill_on_drop(true)
            .spawn()
            .map_err(|e| format!("启动 MCP Stdio 进程失败：{e}"))?;

        let stderr_tail = Arc::new(Mutex::new(String::new()));
        let stderr_task = child.stderr.take().map(|mut err_pipe| {
            let tail = Arc::clone(&stderr_tail);
            tokio::spawn(async move {
                let mut buf = [0u8; 1024];
                while let Ok(n) = err_pipe.read(&mut buf).await {
                    if n == 0 {
                        break;
                    }
                    let chunk = String::from_utf8_lossy(&buf[..n]);
                    if let Ok(mut guard) = tail.lock() {
                        guard.push_str(&chunk);
                        if guard.len() > 4096 {
                            let cut = guard.len() - 4096;
                            let safe = guard
                                .char_indices()
                                .find(|(i, _)| *i >= cut)
                                .map(|(i, _)| i)
                                .unwrap_or(guard.len());
                            guard.drain(..safe);
                        }
                    }
                }
            })
        });

        let attach_stderr = |msg: String, tail: &Arc<Mutex<String>>| -> String {
            let diag = tail
                .lock()
                .ok()
                .map(|g| g.trim().to_string())
                .unwrap_or_default();
            if diag.is_empty() {
                msg
            } else {
                format!("{msg}（stderr: {diag}）")
            }
        };

        let mut stdin = child
            .stdin
            .take()
            .ok_or_else(|| "无法获取 MCP Stdio stdin".to_string())?;
        let stdout = child
            .stdout
            .take()
            .ok_or_else(|| "无法获取 MCP Stdio stdout".to_string())?;
        let mut reader = BufReader::new(stdout).lines();

        let step_res: Result<Value, String> = async {
            // 1. MCP initialize 握手（声明 SEP-2640 io.modelcontextprotocol/skills 能力）
            let init_req = json!({
                "jsonrpc": "2.0",
                "id": 1,
                "method": "initialize",
                "params": {
                    "protocolVersion": "2025-03-26",
                    "capabilities": {
                        "resources": {},
                        "extensions": {
                            mio_model::MCP_SKILLS_EXTENSION_ID: {}
                        }
                    },
                    "clientInfo": { "name": "mio-rs", "version": "0.1.0" }
                }
            });
            stdin
                .write_all(format!("{init_req}\n").as_bytes())
                .await
                .map_err(|e| e.to_string())?;
            stdin.flush().await.map_err(|e| e.to_string())?;
            let _ = read_jsonrpc_id(&mut reader, 1, Duration::from_secs(30)).await?;

            // 2. 发送 initialized 通知
            let notif = json!({ "jsonrpc": "2.0", "method": "notifications/initialized" });
            stdin
                .write_all(format!("{notif}\n").as_bytes())
                .await
                .map_err(|e| e.to_string())?;

            // 3. 发送目标 RPC
            let call_req = json!({
                "jsonrpc": "2.0",
                "id": 2,
                "method": method,
                "params": params,
            });
            stdin
                .write_all(format!("{call_req}\n").as_bytes())
                .await
                .map_err(|e| e.to_string())?;
            stdin.flush().await.map_err(|e| e.to_string())?;

            read_jsonrpc_id(&mut reader, 2, opts.timeout.unwrap_or(Duration::from_secs(30))).await
        }
        .await;

        let _ = child.kill().await;
        if let Some(handle) = stderr_task {
            let _ = tokio::time::timeout(Duration::from_millis(120), handle).await;
        }
        let resp = step_res.map_err(|e| attach_stderr(e, &stderr_tail))?;
        extract_rpc_result(resp).map_err(|e| attach_stderr(e, &stderr_tail))
    }
}

pub fn parse_tool_call_result(resp: &Value) -> ToolResult {
    let is_error = resp
        .get("isError")
        .and_then(Value::as_bool)
        .unwrap_or(false);
    let mut texts = Vec::new();
    let mut model_images = Vec::new();
    if let Some(content) = resp.get("content").and_then(Value::as_array) {
        for part in content {
            if part.get("type").and_then(Value::as_str) == Some("image") {
                if let Some(b64) = part.get("data").and_then(Value::as_str).filter(|s| !s.is_empty()) {
                    let mime = part
                        .get("mimeType")
                        .and_then(Value::as_str)
                        .filter(|s| !s.is_empty())
                        .unwrap_or("image/png");
                    model_images.push(format!("data:{mime};base64,{b64}"));
                    texts.push(format!("[image: {mime}]"));
                    continue;
                }
            }
            if let Some(t) = part.get("text").and_then(Value::as_str) {
                texts.push(t.to_string());
            } else {
                texts.push(part.to_string());
            }
        }
    } else if let Some(s) = resp.as_str() {
        texts.push(s.to_string());
    } else {
        texts.push(resp.to_string());
    }
    ToolResult {
        text: texts.join("\n"),
        is_error,
        deliverables: Vec::new(),
        model_images,
    }
}

async fn read_jsonrpc_id(
    reader: &mut tokio::io::Lines<BufReader<tokio::process::ChildStdout>>,
    expected_id: i64,
    timeout: Duration,
) -> Result<Value, String> {
    tokio::time::timeout(timeout, async {
        while let Ok(Some(line)) = reader.next_line().await {
            let trimmed = line.trim();
            if trimmed.is_empty() {
                continue;
            }
            if let Ok(val) = serde_json::from_str::<Value>(trimmed) {
                if val.get("id").and_then(Value::as_i64) == Some(expected_id) {
                    return Ok(val);
                }
            }
        }
        Err("MCP Stdio 连接提前结束，未收到响应。".to_string())
    })
    .await
    .map_err(|_| "MCP Stdio 响应超时。".to_string())?
}

/// 把单个 MCP 远端工具桥接为通用 `Tool` 接口，接入 `ToolRegistry` 与审批门禁。
pub struct McpToolAdapter {
    pub exposed_name: String,
    pub server: McpServer,
    pub remote: McpRemoteTool,
    pub client: Arc<McpClient>,
}

#[async_trait]
impl Tool for McpToolAdapter {
    fn name(&self) -> &str {
        &self.exposed_name
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.exposed_name.clone(),
            description: format!("[MCP:{}] {}", self.server.name, self.remote.description),
            input_schema: self.remote.input_schema.clone(),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        match self
            .client
            .call_tool(&self.server, &self.remote.name, args)
            .await
        {
            Ok(res) => res,
            Err(e) => ToolResult::err(e),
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
            .rpc_stdio(&server, "tools/list", json!({}), &McpCallOptions::default())
            .await
            .expect_err("broken stdio server must error");
        assert!(
            err.contains("MIO_STDIO_BOOM_DIAG"),
            "expected stderr diagnostics in error, got: {err}"
        );
    }
}
