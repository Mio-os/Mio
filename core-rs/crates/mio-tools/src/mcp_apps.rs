//! MCP Apps (`ext-apps` `_meta.ui` + CSP)、工具注解权限映射、多模态结果解析与 MCP Tasks (`2026-07-28`) 轮询器。

use crate::mcp::{McpCallOptions, McpClient, McpRpcError};
use crate::registry::ToolResult;
use base64::Engine;
use mio_model::{ChatMessagePart, McpAppResourceDto, McpAppUiMeta, McpServer, ToolAccess};
use serde_json::{json, Map, Value};
use std::collections::BTreeSet;
use std::time::{Duration, Instant};

pub const MAX_MCP_APP_PAYLOAD_CHARS: usize = 128 * 1024;

/// 按 MCP `ToolAnnotations` 推断工具权限级别（`destructiveHint` → Change，`readOnlyHint` → Read，其余 Unknown）。
pub fn parse_tool_access_from_annotations(obj: &Map<String, Value>) -> ToolAccess {
    let Some(ann) = obj.get("annotations").and_then(Value::as_object) else {
        return ToolAccess::Unknown;
    };
    if ann.get("destructiveHint").and_then(Value::as_bool) == Some(true) {
        return ToolAccess::Change;
    }
    if ann.get("readOnlyHint").and_then(Value::as_bool) == Some(true) {
        return ToolAccess::Read;
    }
    ToolAccess::Unknown
}

/// 解析工具定义中的 `_meta.ui`（兼容 `_meta["ui/resourceUri"]`），1:1 对齐 JVM `McpResultParser.kt`。
pub fn parse_mcp_app_ui_meta(obj: &Map<String, Value>) -> Option<McpAppUiMeta> {
    let meta = obj.get("_meta").and_then(Value::as_object)?;
    let ui = meta.get("ui").and_then(Value::as_object);
    let uri = ui
        .and_then(|u| u.get("resourceUri").and_then(Value::as_str))
        .or_else(|| meta.get("ui/resourceUri").and_then(Value::as_str))
        .map(str::trim)
        .unwrap_or("")
        .to_string();
    let visibility: Vec<String> = ui
        .and_then(|u| u.get("visibility").and_then(Value::as_array))
        .map(|arr| {
            arr.iter()
                .filter_map(Value::as_str)
                .map(|s| s.trim().to_ascii_lowercase())
                .filter(|s| !s.is_empty())
                .collect()
        })
        .unwrap_or_default();
    if uri.is_empty() && visibility.is_empty() {
        return None;
    }
    let title = obj
        .get("title")
        .and_then(Value::as_str)
        .or_else(|| {
            obj.get("annotations")
                .and_then(|a| a.get("title"))
                .and_then(Value::as_str)
        })
        .map(str::trim)
        .unwrap_or("")
        .to_string();
    Some(McpAppUiMeta {
        resource_uri: uri,
        visibility,
        title,
    })
}

/// 解析 `resources/read` 响应（支持 `text` 或 `blob` base64 解码 + `_meta.ui.csp` 域名白名单解析）。
pub fn parse_resource_with_csp(uri: &str, resp: &Value) -> McpAppResourceDto {
    let first = resp
        .get("contents")
        .and_then(Value::as_array)
        .and_then(|a| a.first())
        .cloned()
        .unwrap_or_else(|| json!({}));
    let html = first
        .get("text")
        .and_then(Value::as_str)
        .map(ToOwned::to_owned)
        .or_else(|| {
            first
                .get("blob")
                .and_then(Value::as_str)
                .and_then(|b64| base64::engine::general_purpose::STANDARD.decode(b64.trim()).ok())
                .map(|bytes| String::from_utf8_lossy(&bytes).into_owned())
        })
        .unwrap_or_default();
    let mime_type = first
        .get("mimeType")
        .and_then(Value::as_str)
        .unwrap_or("text/html;profile=mcp-app")
        .to_string();

    let csp = first
        .get("_meta")
        .and_then(|m| m.get("ui"))
        .and_then(|u| u.get("csp"))
        .or_else(|| {
            resp.get("_meta")
                .and_then(|m| m.get("ui"))
                .and_then(|u| u.get("csp"))
        })
        .and_then(Value::as_object);

    let connect_domains = parse_csp_domains(csp.and_then(|c| c.get("connectDomains")));
    let resource_domains = parse_csp_domains(csp.and_then(|c| c.get("resourceDomains")));

    McpAppResourceDto {
        uri: uri.to_string(),
        html,
        mime_type,
        connect_domains,
        resource_domains,
    }
}

fn parse_csp_domains(val: Option<&Value>) -> BTreeSet<String> {
    let mut out = BTreeSet::new();
    let Some(arr) = val.and_then(Value::as_array) else {
        return out;
    };
    for item in arr {
        let Some(raw) = item.as_str().map(str::trim).filter(|s| !s.is_empty()) else {
            continue;
        };
        if raw.contains('*') {
            continue;
        }
        let candidate = if raw.contains("://") {
            raw.to_string()
        } else {
            format!("https://{raw}")
        };
        if let Ok(parsed) = reqwest::Url::parse(&candidate) {
            if let Some(host) = parsed.host_str().filter(|h| !h.is_empty()) {
                out.insert(host.to_ascii_lowercase());
            }
        }
    }
    out
}

/// 构造截断到 128 KiB 字符以内的 `ChatMessagePart::McpApp` 卡片部件。
pub fn build_mcp_app_part(
    server_id: &str,
    tool_name: &str,
    ui: &McpAppUiMeta,
    arguments: &Map<String, Value>,
    raw_result: &Value,
) -> Option<ChatMessagePart> {
    if ui.resource_uri.trim().is_empty() {
        return None;
    }
    let args_str = cap_chars(
        &serde_json::to_string(arguments).unwrap_or_else(|_| "{}".to_string()),
        MAX_MCP_APP_PAYLOAD_CHARS,
    );
    let res_str = cap_chars(
        &serde_json::to_string(raw_result).unwrap_or_else(|_| "{}".to_string()),
        MAX_MCP_APP_PAYLOAD_CHARS,
    );
    Some(ChatMessagePart::McpApp {
        server_id: server_id.to_string(),
        tool_name: tool_name.to_string(),
        resource_uri: ui.resource_uri.clone(),
        title: if ui.title.trim().is_empty() {
            tool_name.to_string()
        } else {
            ui.title.clone()
        },
        arguments: args_str,
        result_json: res_str,
    })
}

fn cap_chars(s: &str, max_chars: usize) -> String {
    if s.len() <= max_chars || s.chars().count() <= max_chars {
        return s.to_string();
    }
    s.chars().take(max_chars).collect()
}

/// 全量解析 `tools/call` 响应（text / image / audio / resource_link / resource / structuredContent）。
pub fn parse_tool_call_result(resp: &Value) -> ToolResult {
    let is_error = resp
        .get("isError")
        .and_then(Value::as_bool)
        .unwrap_or(false);
    let mut texts = Vec::new();
    let mut model_images = Vec::new();
    if let Some(content) = resp.get("content").and_then(Value::as_array) {
        for part in content {
            let kind = part.get("type").and_then(Value::as_str).unwrap_or("");
            match kind {
                "image" => {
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
                "audio" => {
                    let mime = part
                        .get("mimeType")
                        .and_then(Value::as_str)
                        .unwrap_or("audio/mpeg");
                    let b64_len = part.get("data").and_then(Value::as_str).map(str::len).unwrap_or(0);
                    let approx_bytes = b64_len * 3 / 4;
                    texts.push(format!("[audio: {mime}, {approx_bytes} bytes]"));
                    continue;
                }
                "resource_link" => {
                    let name = part.get("name").and_then(Value::as_str).unwrap_or("resource");
                    let uri = part.get("uri").and_then(Value::as_str).unwrap_or("");
                    let mime = part.get("mimeType").and_then(Value::as_str).unwrap_or("application/octet-stream");
                    let desc = part.get("description").and_then(Value::as_str).unwrap_or("");
                    if desc.is_empty() {
                        texts.push(format!("[resource: {name} <{uri}> ({mime})]"));
                    } else {
                        texts.push(format!("[resource: {name} <{uri}> ({mime}) — {desc}]"));
                    }
                    continue;
                }
                "resource" => {
                    if let Some(res) = part.get("resource").and_then(Value::as_object) {
                        if let Some(t) = res.get("text").and_then(Value::as_str) {
                            texts.push(t.to_string());
                        } else {
                            let uri = res.get("uri").and_then(Value::as_str).unwrap_or("");
                            let mime = res.get("mimeType").and_then(Value::as_str).unwrap_or("application/octet-stream");
                            texts.push(format!("[binary resource: {uri} ({mime})]"));
                        }
                        continue;
                    }
                }
                _ => {}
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
    if let Some(sc) = resp.get("structuredContent").filter(|v| !v.is_null()) {
        let sc_str = serde_json::to_string(sc).unwrap_or_default();
        if !sc_str.is_empty() && !texts.iter().any(|t| t.contains(&sc_str)) {
            texts.push(sc_str);
        }
    }
    ToolResult {
        text: texts.join("\n"),
        is_error,
        deliverables: Vec::new(),
        model_images,
        mcp_app: None,
        required_receipt_id: None,
        background_job_id: None,
    }
}

/// MCP Tasks (`2026-07-28` `io.modelcontextprotocol/tasks`) 轮询器：
/// 当 `tools/call` 返回 `{ resultType: "task", taskId: "..." }` 时自动按 `pollIntervalMs` 轮询 `tasks/get`，
/// 取消时尽力发 `tasks/cancel`，1:1 对齐 JVM `McpTaskPoller.kt`。
pub(crate) async fn poll_mcp_task_if_needed(
    client: &McpClient,
    server: &McpServer,
    initial: Value,
    opts: &McpCallOptions,
) -> Result<Value, McpRpcError> {
    let is_task = initial
        .get("resultType")
        .and_then(Value::as_str)
        .is_some_and(|s| s.eq_ignore_ascii_case("task"));
    let Some(task_id) = is_task
        .then(|| {
            initial
                .get("taskId")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(ToOwned::to_owned)
        })
        .flatten()
    else {
        return Ok(initial);
    };

    let total_timeout = opts.timeout.unwrap_or(Duration::from_secs(120));
    let deadline = Instant::now() + total_timeout;
    let mut current = initial;

    loop {
        let status = current
            .get("status")
            .and_then(Value::as_str)
            .map(str::trim)
            .map(str::to_ascii_lowercase)
            .unwrap_or_else(|| "working".to_string());
        match status.as_str() {
            "completed" => {
                return Ok(current.get("result").cloned().unwrap_or(current));
            }
            "failed" | "cancelled" | "canceled" => {
                let msg = current
                    .get("statusMessage")
                    .or_else(|| current.get("error"))
                    .and_then(Value::as_str)
                    .filter(|s| !s.trim().is_empty())
                    .unwrap_or("远端 MCP 任务执行失败或已取消");
                return Ok(json!({
                    "isError": true,
                    "content": [{ "type": "text", "text": msg }]
                }));
            }
            "input_required" => {
                return Ok(json!({
                    "isError": true,
                    "content": [{
                        "type": "text",
                        "text": "远端任务需要额外用户输入，当前暂不支持交互式任务续接"
                    }]
                }));
            }
            _ => {}
        }

        if Instant::now() >= deadline {
            send_best_effort_task_cancel(client, server, &task_id, opts).await;
            return Err(McpRpcError::plain(format!(
                "MCP 远端任务 '{task_id}' 轮询超时（超过 {}s）",
                total_timeout.as_secs()
            )));
        }

        let interval_ms = current
            .get("pollIntervalMs")
            .and_then(Value::as_u64)
            .unwrap_or(2_000)
            .clamp(500, 15_000);
        let sleep_dur = Duration::from_millis(interval_ms).min(deadline.saturating_duration_since(Instant::now()));

        if let Some(ref cancel) = opts.cancel {
            tokio::select! {
                biased;
                _ = cancel.cancelled() => {
                    send_best_effort_task_cancel(client, server, &task_id, opts).await;
                    return Err(McpRpcError::plain(format!("MCP 远端任务 '{task_id}' 已取消")));
                }
                _ = tokio::time::sleep(sleep_dur) => {}
            }
        } else {
            tokio::time::sleep(sleep_dur).await;
        }

        let mut poll_opts = opts.clone();
        poll_opts.timeout = Some(total_timeout.min(Duration::from_secs(30)));
        current = client
            .rpc(server, "tasks/get", json!({ "taskId": task_id }), &poll_opts)
            .await?;
    }
}

async fn send_best_effort_task_cancel(
    client: &McpClient,
    server: &McpServer,
    task_id: &str,
    opts: &McpCallOptions,
) {
    let mut cancel_opts = opts.clone();
    // 必须清除已触发的 cancel token，否则 client.rpc 会在发包前立即短路，导致远端永远收不到 tasks/cancel。
    cancel_opts.cancel = None;
    cancel_opts.timeout = Some(Duration::from_secs(3));
    let _ = client
        .rpc(server, "tasks/cancel", json!({ "taskId": task_id }), &cancel_opts)
        .await;
}

#[cfg(test)]
mod tests {
    use super::*;
    use mio_model::McpTransport;
    use std::sync::atomic::{AtomicBool, Ordering};
    use std::sync::Arc;
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    use tokio::net::TcpListener;
    use tokio::sync::Notify;
    use tokio_util::sync::CancellationToken;

    #[tokio::test]
    async fn cancelling_polled_mcp_task_delivers_tasks_cancel_to_remote_server() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let cancel_seen = Arc::new(AtomicBool::new(false));
        let cancel_notify = Arc::new(Notify::new());
        let cancel_seen_bg = Arc::clone(&cancel_seen);
        let cancel_notify_bg = Arc::clone(&cancel_notify);

        tokio::spawn(async move {
            while let Ok((mut sock, _)) = listener.accept().await {
                let seen = Arc::clone(&cancel_seen_bg);
                let notify = Arc::clone(&cancel_notify_bg);
                tokio::spawn(async move {
                    let mut buf = vec![0u8; 8192];
                    let n = sock.read(&mut buf).await.unwrap_or(0);
                    let req = String::from_utf8_lossy(&buf[..n]);
                    let body = req.split("\r\n\r\n").nth(1).unwrap_or("");
                    let json_req: Value = serde_json::from_str(body).unwrap_or(Value::Null);
                    let method = json_req["method"].as_str().unwrap_or("");
                    let id = json_req["id"].clone();
                    let resp_body = match method {
                        "server/discover" => json!({
                            "jsonrpc": "2.0",
                            "id": id,
                            "result": {
                                "protocolVersion": "2026-07-28",
                                "serverInfo": { "name": "mock-task" },
                                "capabilities": { "tasks": {} }
                            }
                        }),
                        "tools/call" => json!({
                            "jsonrpc": "2.0",
                            "id": id,
                            "result": {
                                "resultType": "task",
                                "taskId": "task-42",
                                "status": "working",
                                "pollIntervalMs": 5000
                            }
                        }),
                        "tasks/cancel" => {
                            if json_req["params"]["taskId"].as_str() == Some("task-42") {
                                seen.store(true, Ordering::SeqCst);
                                notify.notify_waiters();
                            }
                            json!({ "jsonrpc": "2.0", "id": id, "result": { "cancelled": true } })
                        }
                        _ => json!({ "jsonrpc": "2.0", "id": id, "result": {} }),
                    };
                    let body_str = resp_body.to_string();
                    let http_resp = format!(
                        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                        body_str.len(),
                        body_str
                    );
                    let _ = sock.write_all(http_resp.as_bytes()).await;
                });
            }
        });

        let client = McpClient::new();
        let server = McpServer {
            id: "mcp-task-cancel".into(),
            name: "TaskMock".into(),
            transport: McpTransport::Http,
            url: format!("http://{addr}/mcp"),
            command: String::new(),
            args: Vec::new(),
            headers_json: String::new(),
            enabled: true,
        };
        let cancel = CancellationToken::new();
        let cancel_bg = cancel.clone();
        tokio::spawn(async move {
            tokio::time::sleep(Duration::from_millis(120)).await;
            cancel_bg.cancel();
        });
        let opts = McpCallOptions {
            cancel: Some(cancel),
            ..McpCallOptions::default()
        };
        let err = client
            .call_tool_raw_with_options(&server, "slow_job", &Map::new(), &opts)
            .await
            .expect_err("cancelled MCP task must return error");
        assert!(err.message.contains("已取消"), "unexpected err: {}", err.message);
        if !cancel_seen.load(Ordering::SeqCst) {
            let _ = tokio::time::timeout(Duration::from_secs(2), cancel_notify.notified()).await;
        }
        assert!(
            cancel_seen.load(Ordering::SeqCst),
            "tasks/cancel must still be delivered to remote MCP server after CancellationToken fires"
        );
    }
}
