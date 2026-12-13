use crate::registry::{Tool, ToolCallContext, ToolResult};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{McpServer, McpTransport, ToolAccess};
use reqwest::header::{HeaderName, HeaderValue};
use serde_json::{json, Map, Value};
use std::process::Stdio;
use std::sync::Arc;
use std::time::Duration;
use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};
use tokio::process::Command;

/// MCP 工具描述（来自 `tools/list` JSON-RPC 2.0 响应）。
#[derive(Debug, Clone)]
pub struct McpRemoteTool {
    pub name: String,
    pub description: String,
    pub input_schema: Value,
}

/// 轻量全异步 MCP 客户端（支持 HTTP JSON-RPC 2.0 与 Stdio 子进程 JSON-RPC 2.0）。
#[derive(Debug, Clone)]
pub struct McpClient {
    http: reqwest::Client,
}

impl Default for McpClient {
    fn default() -> Self {
        Self::new()
    }
}

impl McpClient {
    pub fn new() -> Self {
        let http = reqwest::Client::builder()
            .connect_timeout(Duration::from_secs(15))
            .timeout(Duration::from_secs(60))
            .build()
            .expect("failed to build MCP HTTP client");
        Self { http }
    }

    pub async fn list_tools(&self, server: &McpServer) -> Result<Vec<McpRemoteTool>, String> {
        let resp = self.rpc(server, "tools/list", json!({})).await?;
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
        let resp = self
            .rpc(
                server,
                "tools/call",
                json!({ "name": tool_name, "arguments": Value::Object(arguments.clone()) }),
            )
            .await?;
        let is_error = resp
            .get("isError")
            .and_then(Value::as_bool)
            .unwrap_or(false);
        let mut texts = Vec::new();
        if let Some(content) = resp.get("content").and_then(Value::as_array) {
            for part in content {
                if let Some(t) = part.get("text").and_then(Value::as_str) {
                    texts.push(t.to_string());
                } else {
                    texts.push(part.to_string());
                }
            }
        } else {
            texts.push(resp.to_string());
        }
        Ok(ToolResult {
            text: texts.join("\n"),
            is_error,
            deliverables: Vec::new(),
        })
    }

    pub async fn read_resource(
        &self,
        server: &McpServer,
        uri: &str,
    ) -> Result<mio_model::McpAppResourceDto, String> {
        let resp = self
            .rpc(server, "resources/read", json!({ "uri": uri }))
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
        self.rpc(
            server,
            "tools/call",
            json!({ "name": name, "arguments": Value::Object(arguments.clone()) }),
        )
        .await
    }

    async fn rpc(&self, server: &McpServer, method: &str, params: Value) -> Result<Value, String> {
        match server.transport {
            McpTransport::Http | McpTransport::Sse => self.rpc_http(server, method, params).await,
            McpTransport::Stdio => self.rpc_stdio(server, method, params).await,
        }
    }

    async fn rpc_http(
        &self,
        server: &McpServer,
        method: &str,
        params: Value,
    ) -> Result<Value, String> {
        if server.url.trim().is_empty() {
            return Err(format!("MCP 服务器「{}」未配置 URL。", server.name));
        }
        let body = json!({
            "jsonrpc": "2.0",
            "id": 1,
            "method": method,
            "params": params,
        });
        let body_bytes = serde_json::to_vec(&body).map_err(|e| format!("MCP 请求序列化失败：{e}"))?;
        let mut headers = reqwest::header::HeaderMap::new();
        headers.insert(
            reqwest::header::CONTENT_TYPE,
            HeaderValue::from_static("application/json"),
        );
        headers.insert(
            reqwest::header::ACCEPT,
            HeaderValue::from_static("application/json, text/event-stream"),
        );

        if let Ok(Value::Object(map)) = serde_json::from_str::<Value>(&server.headers_json) {
            for (k, v) in map {
                if let Some(val_str) = v.as_str() {
                    if let (Ok(hn), Ok(hv)) = (
                        HeaderName::from_bytes(k.as_bytes()),
                        HeaderValue::from_str(val_str),
                    ) {
                        headers.insert(hn, hv);
                    }
                }
            }
        }

        let resp = self
            .http
            .post(server.url.trim())
            .headers(headers)
            .body(body_bytes)
            .send()
            .await
            .map_err(|e| format!("MCP HTTP 请求失败：{e}"))?;
        if !resp.status().is_success() {
            let status = resp.status();
            let detail = resp.text().await.unwrap_or_default();
            let snippet: String = detail.trim().chars().take(200).collect();
            return if snippet.is_empty() {
                Err(format!("MCP HTTP 状态异常：{status}"))
            } else {
                Err(format!("MCP HTTP 状态异常：{status}（{snippet}）"))
            };
        }
        let text = resp.text().await.map_err(|e| e.to_string())?;
        let json_payload = extract_json_from_response(&text);
        let parsed: Value = serde_json::from_str(json_payload)
            .map_err(|e| format!("MCP 响应 JSON 解析失败：{e}"))?;
        extract_rpc_result(parsed)
    }

    async fn rpc_stdio(
        &self,
        server: &McpServer,
        method: &str,
        params: Value,
    ) -> Result<Value, String> {
        if server.command.trim().is_empty() {
            return Err(format!("MCP Stdio 服务器「{}」未配置命令。", server.name));
        }
        let mut child = Command::new(server.command.trim())
            .args(&server.args)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::null())
            .kill_on_drop(true)
            .spawn()
            .map_err(|e| format!("启动 MCP Stdio 进程失败：{e}"))?;

        let mut stdin = child
            .stdin
            .take()
            .ok_or_else(|| "无法获取 MCP Stdio stdin".to_string())?;
        let stdout = child
            .stdout
            .take()
            .ok_or_else(|| "无法获取 MCP Stdio stdout".to_string())?;
        let mut reader = BufReader::new(stdout).lines();

        // 1. MCP initialize 握手
        let init_req = json!({
            "jsonrpc": "2.0",
            "id": 1,
            "method": "initialize",
            "params": {
                "protocolVersion": "2024-11-05",
                "capabilities": {},
                "clientInfo": { "name": "mio-rs", "version": "0.1.0" }
            }
        });
        stdin
            .write_all(format!("{init_req}\n").as_bytes())
            .await
            .map_err(|e| e.to_string())?;
        stdin.flush().await.map_err(|e| e.to_string())?;
        let _ = read_jsonrpc_id(&mut reader, 1).await?;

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

        let resp = read_jsonrpc_id(&mut reader, 2).await?;
        let _ = child.kill().await;
        extract_rpc_result(resp)
    }
}

async fn read_jsonrpc_id(
    reader: &mut tokio::io::Lines<BufReader<tokio::process::ChildStdout>>,
    expected_id: i64,
) -> Result<Value, String> {
    tokio::time::timeout(Duration::from_secs(30), async {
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

fn extract_json_from_response(raw: &str) -> &str {
    for line in raw.lines() {
        let trimmed = line.trim();
        if let Some(data) = trimmed.strip_prefix("data:") {
            let payload = data.trim();
            if payload.starts_with('{') {
                return payload;
            }
        }
    }
    raw.trim()
}

fn extract_rpc_result(parsed: Value) -> Result<Value, String> {
    if let Some(err) = parsed.get("error") {
        let msg = err
            .get("message")
            .and_then(Value::as_str)
            .unwrap_or("MCP 调用失败");
        return Err(msg.to_string());
    }
    Ok(parsed.get("result").cloned().unwrap_or(Value::Null))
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
