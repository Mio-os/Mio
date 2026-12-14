//! MCP HTTP Header 拼装、Legacy SSE 传输与 JSON-RPC 2.0 响应解析辅助。

use crate::mcp::{McpCallOptions, McpRpcError};
use mio_model::McpServer;
use reqwest::header::{HeaderMap, HeaderName, HeaderValue};
use serde_json::{json, Value};
use std::time::Duration;

pub(crate) fn build_http_headers(
    server: &McpServer,
    opts: &McpCallOptions,
    session_id: Option<&str>,
) -> HeaderMap {
    let mut headers = HeaderMap::new();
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
    if !headers.contains_key(reqwest::header::AUTHORIZATION) {
        if let Some(tok) = opts
            .bearer_token
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            if let Ok(hv) = HeaderValue::from_str(&format!("Bearer {tok}")) {
                headers.insert(reqwest::header::AUTHORIZATION, hv);
            }
        }
    }
    if let Some(sid) = session_id {
        if let (Ok(hn), Ok(hv)) = (
            HeaderName::from_bytes(b"mcp-session-id"),
            HeaderValue::from_str(sid),
        ) {
            headers.insert(hn, hv);
        }
    }
    headers
}

pub(crate) fn extract_www_authenticate(headers: &HeaderMap) -> Option<String> {
    headers
        .get(reqwest::header::WWW_AUTHENTICATE)
        .and_then(|v| v.to_str().ok())
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned)
}

pub(crate) fn http_status_error(
    status: reqwest::StatusCode,
    www_authenticate: Option<String>,
    detail: &str,
) -> McpRpcError {
    let snippet: String = detail.trim().chars().take(200).collect();
    let message = if snippet.is_empty() {
        format!("MCP HTTP 状态异常：{status}")
    } else {
        format!("MCP HTTP 状态异常：{status}（{snippet}）")
    };
    McpRpcError {
        message,
        status: Some(status.as_u16()),
        www_authenticate,
    }
}

pub(crate) fn extract_json_from_response(raw: &str) -> &str {
    let mut fallback: Option<&str> = None;
    for line in raw.lines() {
        let trimmed = line.trim();
        if let Some(data) = trimmed.strip_prefix("data:") {
            let payload = data.trim();
            if payload.starts_with('{') {
                if let Ok(val) = serde_json::from_str::<Value>(payload) {
                    if val.get("id").is_some()
                        && (val.get("result").is_some() || val.get("error").is_some())
                    {
                        return payload;
                    }
                }
                if fallback.is_none() {
                    fallback = Some(payload);
                }
            }
        }
    }
    fallback.unwrap_or_else(|| raw.trim())
}

pub(crate) fn extract_rpc_result(parsed: Value) -> Result<Value, String> {
    if let Some(err) = parsed.get("error") {
        let msg = err
            .get("message")
            .and_then(Value::as_str)
            .unwrap_or("MCP 调用失败");
        return Err(msg.to_string());
    }
    Ok(parsed.get("result").cloned().unwrap_or(Value::Null))
}

/// Legacy SSE 传输（2024-11-05 协议）：GET SSE 建立流 → 读取 `endpoint` 事件 → POST JSON-RPC → 从 SSE 流读取匹配 `id` 响应。
pub(crate) async fn rpc_sse(
    http: &mio_llm::TracedHttpClient,
    server: &McpServer,
    method: &str,
    params: Value,
    opts: &McpCallOptions,
) -> Result<Value, McpRpcError> {
    let base_url = server.url.trim();
    if base_url.is_empty() {
        return Err(McpRpcError::plain(format!(
            "MCP SSE 服务器「{}」未配置 URL。",
            server.name
        )));
    }
    let timeout = opts.timeout.unwrap_or(Duration::from_secs(60));
    let mut get_headers = build_http_headers(server, opts, None);
    get_headers.insert(
        reqwest::header::ACCEPT,
        HeaderValue::from_static("text/event-stream"),
    );
    let mut sse_resp = http
        .get(base_url)
        .headers(get_headers)
        .timeout(timeout)
        .send()
        .await
        .map_err(|e| McpRpcError::plain(format!("MCP SSE 连接失败：{e}")))?;
    if !sse_resp.status().is_success() {
        let status = sse_resp.status();
        let www_auth = extract_www_authenticate(sse_resp.headers());
        let detail = sse_resp.text().await.unwrap_or_default();
        return Err(http_status_error(status, www_auth, &detail));
    }

    let mut sse_buf = String::new();
    let mut current_event = String::new();
    let endpoint_raw = tokio::time::timeout(Duration::from_secs(15), async {
        loop {
            if let Some(ep) = take_sse_endpoint(&mut sse_buf, &mut current_event) {
                return Ok(ep);
            }
            match sse_resp.chunk().await {
                Ok(Some(chunk)) => sse_buf.push_str(&String::from_utf8_lossy(&chunk)),
                Ok(None) => return Err("MCP SSE 流在返回 endpoint 前已关闭。".to_string()),
                Err(e) => return Err(format!("读取 MCP SSE endpoint 失败：{e}")),
            }
        }
    })
    .await
    .map_err(|_| McpRpcError::plain("等待 MCP SSE endpoint 超时。"))?
    .map_err(McpRpcError::plain)?;

    let post_url = reqwest::Url::parse(base_url)
        .and_then(|u| u.join(endpoint_raw.trim()))
        .map(|u| u.to_string())
        .unwrap_or(endpoint_raw);

    let post_headers = build_http_headers(server, opts, None);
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
    let _ = http
        .post(&post_url)
        .headers(post_headers.clone())
        .timeout(Duration::from_secs(15))
        .json(&init_req)
        .send()
        .await;
    let _ = http
        .post(&post_url)
        .headers(post_headers.clone())
        .timeout(Duration::from_secs(10))
        .json(&json!({ "jsonrpc": "2.0", "method": "notifications/initialized" }))
        .send()
        .await;

    let target_id = 2i64;
    let call_resp = http
        .post(&post_url)
        .headers(post_headers)
        .timeout(timeout)
        .json(&json!({
            "jsonrpc": "2.0",
            "id": target_id,
            "method": method,
            "params": params,
        }))
        .send()
        .await
        .map_err(|e| McpRpcError::plain(format!("MCP SSE POST 请求失败：{e}")))?;
    if !call_resp.status().is_success() {
        let status = call_resp.status();
        let www_auth = extract_www_authenticate(call_resp.headers());
        let detail = call_resp.text().await.unwrap_or_default();
        return Err(http_status_error(status, www_auth, &detail));
    }
    if let Ok(direct_text) = call_resp.text().await {
        if let Ok(v) = serde_json::from_str::<Value>(direct_text.trim()) {
            if v.get("result").is_some() || v.get("error").is_some() {
                return extract_rpc_result(v).map_err(McpRpcError::plain);
            }
        }
    }

    let parsed = tokio::time::timeout(timeout, async {
        loop {
            if let Some(val) = take_sse_jsonrpc_id(&mut sse_buf, target_id) {
                return Ok(val);
            }
            match sse_resp.chunk().await {
                Ok(Some(chunk)) => sse_buf.push_str(&String::from_utf8_lossy(&chunk)),
                Ok(None) => return Err("MCP SSE 流提前关闭，未收到目标响应。".to_string()),
                Err(e) => return Err(format!("读取 MCP SSE 响应失败：{e}")),
            }
        }
    })
    .await
    .map_err(|_| McpRpcError::plain("等待 MCP SSE 响应超时。"))?
    .map_err(McpRpcError::plain)?;
    extract_rpc_result(parsed).map_err(McpRpcError::plain)
}

fn take_sse_endpoint(buf: &mut String, current_event: &mut String) -> Option<String> {
    while let Some(pos) = buf.find('\n') {
        let line = buf.drain(..=pos).collect::<String>();
        let trimmed = line.trim();
        if trimmed.is_empty() {
            current_event.clear();
            continue;
        }
        if let Some(ev) = trimmed.strip_prefix("event:") {
            *current_event = ev.trim().to_string();
        } else if let Some(data) = trimmed.strip_prefix("data:") {
            let payload = data.trim();
            if current_event.eq_ignore_ascii_case("endpoint") && !payload.is_empty() {
                return Some(payload.to_string());
            }
        }
    }
    None
}

fn take_sse_jsonrpc_id(buf: &mut String, expected_id: i64) -> Option<Value> {
    while let Some(pos) = buf.find('\n') {
        let line = buf.drain(..=pos).collect::<String>();
        let trimmed = line.trim();
        if let Some(data) = trimmed.strip_prefix("data:") {
            let payload = data.trim();
            if let Ok(val) = serde_json::from_str::<Value>(payload) {
                if val.get("id").and_then(Value::as_i64) == Some(expected_id) {
                    return Some(val);
                }
            }
        }
    }
    None
}
