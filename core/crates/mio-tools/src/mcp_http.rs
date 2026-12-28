//! MCP HTTP 传输层（`2026-07-28` 无状态 HTTP 探测 + `2025-11-25` Streamable HTTP 握手、有界响应读取与协作取消）。

use crate::mcp::{McpCallOptions, McpRpcError, NegotiatedHttpSession};
use crate::mcp_transport::{
    build_http_headers, client_capabilities_json, extract_json_from_response, extract_rpc_result,
    extract_www_authenticate, http_status_error, EXT_TASKS, MAX_MCP_MESSAGE_BYTES,
    PROTOCOL_STATELESS, PROTOCOL_STREAMABLE,
};
use mio_llm::{TracedHttpClient, TracedRequestBuilder, TracedResponse};
use mio_model::McpServer;
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::Mutex;
use std::time::Duration;
use tokio_util::sync::CancellationToken;

/// 在协作取消令牌下发送 HTTP 请求，避免取消后仍阻塞等待底层网络超时。
pub(crate) async fn send_cancellable_http(
    builder: TracedRequestBuilder,
    cancel: Option<&CancellationToken>,
    err_prefix: &str,
) -> Result<TracedResponse, McpRpcError> {
    if cancel.is_some_and(CancellationToken::is_cancelled) {
        return Err(McpRpcError::plain(format!("{err_prefix}已取消。")));
    }
    let fut = builder.send();
    let res = match cancel {
        Some(tok) => tokio::select! {
            biased;
            _ = tok.cancelled() => {
                return Err(McpRpcError::plain(format!("{err_prefix}已取消。")));
            }
            r = fut => r,
        },
        None => fut.await,
    };
    res.map_err(|e| McpRpcError::plain(format!("{err_prefix}失败：{e}")))
}

/// 分块读取 HTTP 文本响应体，强制封顶 `max_bytes`（默认 16 MiB）并响应总超时与协作取消，防止超大响应 OOM。
pub(crate) async fn read_bounded_http_text(
    mut resp: TracedResponse,
    max_bytes: usize,
    timeout: Duration,
    cancel: Option<&CancellationToken>,
) -> Result<String, McpRpcError> {
    if let Some(cl) = resp
        .headers()
        .get(reqwest::header::CONTENT_LENGTH)
        .and_then(|v| v.to_str().ok())
        .and_then(|s| s.trim().parse::<u64>().ok())
    {
        if cl > max_bytes as u64 {
            return Err(McpRpcError::plain(format!(
                "MCP HTTP 响应体超过上限（{cl} > {max_bytes} 字节），已拒绝读取。"
            )));
        }
    }
    let deadline = tokio::time::Instant::now() + timeout;
    let mut buf = Vec::new();
    loop {
        if cancel.is_some_and(CancellationToken::is_cancelled) {
            return Err(McpRpcError::plain("MCP HTTP 响应读取已取消。"));
        }
        let remain = deadline.saturating_duration_since(tokio::time::Instant::now());
        if remain.is_zero() {
            return Err(McpRpcError::plain("读取 MCP HTTP 响应体超时。"));
        }
        let chunk_res = match cancel {
            Some(tok) => tokio::select! {
                biased;
                _ = tok.cancelled() => {
                    return Err(McpRpcError::plain("MCP HTTP 响应读取已取消。"));
                }
                r = tokio::time::timeout(remain, resp.chunk()) => r,
            },
            None => tokio::time::timeout(remain, resp.chunk()).await,
        };
        let chunk_opt = chunk_res
            .map_err(|_| McpRpcError::plain("读取 MCP HTTP 响应体超时。"))?
            .map_err(|e| McpRpcError::plain(format!("读取 MCP HTTP 响应体失败：{e}")))?;
        let Some(chunk) = chunk_opt else {
            break;
        };
        if buf.len().saturating_add(chunk.len()) > max_bytes {
            return Err(McpRpcError::plain(format!(
                "MCP HTTP 响应体超过上限（{max_bytes} 字节），已拒绝读取。"
            )));
        }
        buf.extend_from_slice(&chunk);
    }
    Ok(String::from_utf8_lossy(&buf).into_owned())
}

fn parse_supports_tasks(res: &Value) -> bool {
    let caps = res.get("capabilities");
    caps.and_then(|c| c.get("tasks")).is_some_and(|v| !v.is_null())
        || caps
            .and_then(|c| c.get("extensions"))
            .and_then(|e| e.get(EXT_TASKS))
            .is_some()
}

async fn try_discover_stateless(
    http: &TracedHttpClient,
    server: &McpServer,
    url: &str,
    timeout: Duration,
    opts: &McpCallOptions,
) -> Result<Option<NegotiatedHttpSession>, McpRpcError> {
    let discover_body = json!({
        "jsonrpc": "2.0",
        "id": 0,
        "method": "server/discover",
        "params": {
            "_meta": {
                "io.modelcontextprotocol/protocolVersion": PROTOCOL_STATELESS,
                "io.modelcontextprotocol/clientInfo": { "name": "mio-rs", "version": "0.1.0" },
                "io.modelcontextprotocol/clientCapabilities": client_capabilities_json()
            }
        }
    });
    let discover_headers = build_http_headers(
        server,
        opts,
        None,
        Some(PROTOCOL_STATELESS),
        Some("server/discover"),
        None,
    );
    let discover_timeout = timeout.min(Duration::from_secs(20));
    let builder = http
        .post(url)
        .headers(discover_headers)
        .timeout(discover_timeout)
        .json(&discover_body);
    let resp = match send_cancellable_http(builder, opts.cancel.as_ref(), "MCP HTTP 请求").await {
        Ok(r) => r,
        Err(e) if opts.cancel.as_ref().is_some_and(CancellationToken::is_cancelled) => {
            return Err(e);
        }
        Err(_) => return Ok(None),
    };
    let status = resp.status();
    if status.as_u16() == 401 || status.as_u16() == 403 {
        let www_auth = extract_www_authenticate(resp.headers());
        let detail = resp.read_error_body().await;
        return Err(http_status_error(status, www_auth, &detail));
    }
    if !status.is_success() {
        return Ok(None);
    }
    let text = match read_bounded_http_text(
        resp,
        MAX_MCP_MESSAGE_BYTES,
        discover_timeout,
        opts.cancel.as_ref(),
    )
    .await
    {
        Ok(t) => t,
        Err(e) if opts.cancel.as_ref().is_some_and(CancellationToken::is_cancelled) => {
            return Err(e);
        }
        Err(_) => return Ok(None),
    };
    let payload = extract_json_from_response(&text);
    let Ok(parsed) = serde_json::from_str::<Value>(payload) else {
        return Ok(None);
    };
    let Ok(res) = extract_rpc_result(parsed) else {
        return Ok(None);
    };
    let valid_discover = res.is_object()
        && (res.get("protocolVersion").and_then(Value::as_str).is_some()
            || res
                .get("protocolVersions")
                .and_then(Value::as_array)
                .is_some_and(|a| !a.is_empty())
            || (res.get("serverInfo").is_some() && res.get("capabilities").is_some()));
    if !valid_discover {
        return Ok(None);
    }
    let negotiated_ver = res
        .get("protocolVersion")
        .and_then(Value::as_str)
        .or_else(|| {
            res.get("protocolVersions")
                .and_then(Value::as_array)
                .and_then(|a| a.first())
                .and_then(Value::as_str)
        })
        .unwrap_or(PROTOCOL_STATELESS)
        .to_string();
    let server_name = res
        .get("serverInfo")
        .and_then(|i| i.get("name"))
        .and_then(Value::as_str)
        .map(ToOwned::to_owned);
    Ok(Some(NegotiatedHttpSession {
        mode: "STATELESS_HTTP".to_string(),
        protocol_version: negotiated_ver,
        session_id: None,
        server_name,
        supports_tasks: parse_supports_tasks(&res),
        url: url.to_string(),
    }))
}

pub(crate) async fn ensure_http_negotiated(
    http: &TracedHttpClient,
    sessions: &Mutex<HashMap<String, NegotiatedHttpSession>>,
    server: &McpServer,
    opts: &McpCallOptions,
) -> Result<NegotiatedHttpSession, McpRpcError> {
    if opts.cancel.as_ref().is_some_and(CancellationToken::is_cancelled) {
        return Err(McpRpcError::plain("MCP HTTP 请求已取消。"));
    }
    let url = server.url.trim().to_string();
    if let Some(existing) = sessions.lock().ok().and_then(|g| g.get(&server.id).cloned()) {
        if existing.url == url {
            return Ok(existing);
        }
    }
    let timeout = opts.timeout.unwrap_or(Duration::from_secs(60));

    // 1. 探测 `2026-07-28` 无状态 HTTP（`server/discover`）；不支持则平滑回落到 Streamable HTTP `2025-11-25`
    if let Some(sess) = try_discover_stateless(http, server, &url, timeout, opts).await? {
        if let Ok(mut g) = sessions.lock() {
            g.insert(server.id.clone(), sess.clone());
        }
        return Ok(sess);
    }

    // 2. 回落至 Streamable HTTP `2025-11-25` (`initialize` + `notifications/initialized`)
    let init_body = json!({
        "jsonrpc": "2.0",
        "id": 0,
        "method": "initialize",
        "params": {
            "protocolVersion": PROTOCOL_STREAMABLE,
            "capabilities": client_capabilities_json(),
            "clientInfo": { "name": "mio-rs", "version": "0.1.0" }
        }
    });
    let headers = build_http_headers(
        server,
        opts,
        None,
        Some(PROTOCOL_STREAMABLE),
        Some("initialize"),
        None,
    );
    let resp = send_cancellable_http(
        http.post(&url).headers(headers).timeout(timeout).json(&init_body),
        opts.cancel.as_ref(),
        "MCP HTTP 请求",
    )
    .await?;
    let status = resp.status();
    if !status.is_success() {
        let www_auth = extract_www_authenticate(resp.headers());
        let detail = resp.read_error_body().await;
        return Err(http_status_error(status, www_auth, &detail));
    }
    let sid = resp
        .headers()
        .get("mcp-session-id")
        .and_then(|v| v.to_str().ok())
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned);
    let resp_text = read_bounded_http_text(resp, MAX_MCP_MESSAGE_BYTES, timeout, opts.cancel.as_ref()).await?;
    let parsed_res = serde_json::from_str::<Value>(extract_json_from_response(&resp_text))
        .ok()
        .and_then(|v| extract_rpc_result(v).ok());
    let protocol_version = parsed_res
        .as_ref()
        .and_then(|r| r.get("protocolVersion"))
        .and_then(Value::as_str)
        .unwrap_or(PROTOCOL_STREAMABLE)
        .to_string();
    let server_name = parsed_res
        .as_ref()
        .and_then(|r| r.get("serverInfo"))
        .and_then(|i| i.get("name"))
        .and_then(Value::as_str)
        .map(ToOwned::to_owned);
    let supports_tasks = parsed_res.as_ref().is_some_and(parse_supports_tasks);

    if let Some(ref s) = sid {
        let notif_headers = build_http_headers(
            server,
            opts,
            Some(s.as_str()),
            Some(&protocol_version),
            Some("notifications/initialized"),
            None,
        );
        let _ = send_cancellable_http(
            http.post(&url)
                .headers(notif_headers)
                .timeout(Duration::from_secs(10))
                .json(&json!({ "jsonrpc": "2.0", "method": "notifications/initialized" })),
            opts.cancel.as_ref(),
            "MCP HTTP initialized 通知",
        )
        .await;
        if opts.cancel.as_ref().is_some_and(CancellationToken::is_cancelled) {
            return Err(McpRpcError::plain("MCP HTTP 请求已取消。"));
        }
    }
    let sess = NegotiatedHttpSession {
        mode: "STREAMABLE_HTTP".to_string(),
        protocol_version,
        session_id: sid,
        server_name,
        supports_tasks,
        url,
    };
    if let Ok(mut g) = sessions.lock() {
        g.insert(server.id.clone(), sess.clone());
    }
    Ok(sess)
}

pub(crate) async fn rpc_http(
    http: &TracedHttpClient,
    sessions: &Mutex<HashMap<String, NegotiatedHttpSession>>,
    server: &McpServer,
    method: &str,
    tool_name: Option<&str>,
    params: Value,
    opts: &McpCallOptions,
) -> Result<Value, McpRpcError> {
    mio_llm::validate_http_url(&server.url, "MCP 服务 URL").map_err(McpRpcError::plain)?;
    let mut retried_404 = false;
    loop {
        if opts.cancel.as_ref().is_some_and(CancellationToken::is_cancelled) {
            return Err(McpRpcError::plain("MCP HTTP 请求已取消。"));
        }
        let sess = if method != "initialize" {
            Some(ensure_http_negotiated(http, sessions, server, opts).await?)
        } else {
            None
        };
        let session_id = sess.as_ref().and_then(|s| s.session_id.as_deref());
        let proto_ver = sess
            .as_ref()
            .map(|s| s.protocol_version.as_str())
            .unwrap_or(PROTOCOL_STREAMABLE);

        let mut eff_params = params.clone();
        if sess.as_ref().is_some_and(|s| s.mode == "STATELESS_HTTP") {
            if let Some(obj) = eff_params.as_object_mut() {
                obj.entry("_meta".to_string()).or_insert_with(|| {
                    json!({
                        "io.modelcontextprotocol/protocolVersion": proto_ver,
                        "io.modelcontextprotocol/clientInfo": { "name": "mio-rs", "version": "0.1.0" }
                    })
                });
            }
        }

        let body = json!({
            "jsonrpc": "2.0",
            "id": 1,
            "method": method,
            "params": eff_params,
        });
        let body_bytes = serde_json::to_vec(&body)
            .map_err(|e| McpRpcError::plain(format!("MCP 请求序列化失败：{e}")))?;
        let headers = build_http_headers(
            server,
            opts,
            session_id,
            Some(proto_ver),
            Some(method),
            tool_name,
        );
        let timeout = opts.timeout.unwrap_or(Duration::from_secs(60));
        let resp = send_cancellable_http(
            http.post(server.url.trim())
                .headers(headers)
                .timeout(timeout)
                .body(body_bytes),
            opts.cancel.as_ref(),
            "MCP HTTP 请求",
        )
        .await?;

        // Streamable HTTP 404 会话过期自动重建握手并重试一次
        if resp.status().as_u16() == 404 && session_id.is_some() && !retried_404 {
            retried_404 = true;
            if let Ok(mut g) = sessions.lock() {
                g.remove(&server.id);
            }
            continue;
        }

        if let Some(sid) = resp
            .headers()
            .get("mcp-session-id")
            .and_then(|v| v.to_str().ok())
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            if let Ok(mut g) = sessions.lock() {
                if let Some(entry) = g.get_mut(&server.id) {
                    entry.session_id = Some(sid.to_string());
                }
            }
        }
        if !resp.status().is_success() {
            let status = resp.status();
            let www_auth = extract_www_authenticate(resp.headers());
            let detail = resp.read_error_body().await;
            return Err(http_status_error(status, www_auth, &detail));
        }
        let text = read_bounded_http_text(resp, MAX_MCP_MESSAGE_BYTES, timeout, opts.cancel.as_ref()).await?;
        let json_payload = extract_json_from_response(&text);
        let parsed: Value = serde_json::from_str(json_payload)
            .map_err(|e| McpRpcError::plain(format!("MCP 响应 JSON 解析失败：{e}")))?;
        return extract_rpc_result(parsed).map_err(McpRpcError::plain);
    }
}
