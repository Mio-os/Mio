//! MCP Legacy SSE (`2024-11-05`) 常驻长连接池：
//! - 长连接 GET 不设总时长超时（仅约束握手与首个 endpoint 超时），防止 60s 自杀；
//! - 服务端下发 `endpoint` 强制校验 `http`/`https` 与同源（scheme + host + port），阻断跨源 SSRF 与凭据外泄；
//! - 增量 UTF-8 解码与 16 MiB 缓冲封顶，配合 RAII `PendingRequestGuard` 在超时/取消/Drop 时自动回收 `pending`。

use crate::mcp::{McpCallOptions, McpRpcError};
use crate::mcp_http::{read_bounded_http_text, send_cancellable_http};
use crate::mcp_transport::{
    build_http_headers, client_capabilities_json, extract_rpc_result, extract_www_authenticate,
    http_status_error, MAX_MCP_MESSAGE_BYTES, PROTOCOL_LEGACY_SSE,
};
use crate::process_os::Utf8StreamDecoder;
use mio_model::McpServer;
use reqwest::header::HeaderValue;
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, AtomicI64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::sync::{oneshot, Mutex as AsyncMutex};
use tokio_util::sync::CancellationToken;

/// 严格校验服务端下发的 SSE `endpoint` URL：必须是合法 `http`/`https` 且与配置的 MCP 服务 URL 完全同源（scheme + host + port）。
pub(crate) fn resolve_and_validate_sse_endpoint(
    base_url: &str,
    endpoint_raw: &str,
) -> Result<String, String> {
    let base = reqwest::Url::parse(base_url.trim())
        .map_err(|e| format!("MCP SSE 服务 URL 无效：{e}"))?;
    if !matches!(base.scheme(), "http" | "https") {
        return Err(format!("MCP SSE 服务 URL 仅支持 http/https：{}", base.scheme()));
    }
    let trimmed = endpoint_raw.trim();
    if trimmed.is_empty() || trimmed.chars().any(char::is_control) {
        return Err("MCP SSE 服务端返回的 endpoint 为空或包含非法控制字符。".to_string());
    }
    let resolved = base
        .join(trimmed)
        .map_err(|e| format!("MCP SSE 服务端返回的 endpoint 无法解析：{e}"))?;
    if !matches!(resolved.scheme(), "http" | "https") {
        return Err(format!(
            "MCP SSE endpoint 协议不合法（仅允许 http/https）：{resolved}"
        ));
    }
    let same_scheme = base.scheme().eq_ignore_ascii_case(resolved.scheme());
    let same_host = base.host() == resolved.host();
    let same_port = base.port_or_known_default() == resolved.port_or_known_default();
    let same_userinfo =
        base.username() == resolved.username() && base.password() == resolved.password();
    if !(same_scheme && same_host && same_port && same_userinfo) {
        return Err(format!(
            "MCP SSE endpoint 必须与服务地址同源（已拒绝跨源重定向：{resolved}）"
        ));
    }
    mio_llm::validate_http_url(resolved.as_str(), "MCP SSE endpoint URL")
}

struct PendingRequestGuard {
    pending: Arc<Mutex<HashMap<i64, oneshot::Sender<Value>>>>,
    req_id: i64,
    armed: bool,
}

impl PendingRequestGuard {
    fn new(pending: Arc<Mutex<HashMap<i64, oneshot::Sender<Value>>>>, req_id: i64) -> Self {
        Self {
            pending,
            req_id,
            armed: true,
        }
    }

    fn disarm(&mut self) {
        self.armed = false;
    }
}

impl Drop for PendingRequestGuard {
    fn drop(&mut self) {
        if self.armed {
            if let Ok(mut g) = self.pending.lock() {
                g.remove(&self.req_id);
            }
            self.armed = false;
        }
    }
}

/// 握手阶段后台读取任务 RAII 守卫：一旦 `connect_and_init_sse` 提前出错、取消或被外层 Future Drop，
/// 立即 `abort()` 已派生的 SSE 读取任务，绝不泄漏孤儿长连接。
struct AbortOnDropGuard {
    handle: Option<tokio::task::JoinHandle<()>>,
}

impl AbortOnDropGuard {
    fn new(handle: tokio::task::JoinHandle<()>) -> Self {
        Self {
            handle: Some(handle),
        }
    }

    fn into_inner(mut self) -> tokio::task::JoinHandle<()> {
        self.handle
            .take()
            .expect("AbortOnDropGuard already consumed")
    }
}

impl Drop for AbortOnDropGuard {
    fn drop(&mut self) {
        if let Some(h) = self.handle.take() {
            h.abort();
        }
    }
}

struct SseConn {
    url: String,
    post_url: String,
    next_id: AtomicI64,
    pending: Arc<Mutex<HashMap<i64, oneshot::Sender<Value>>>>,
    alive: Arc<AtomicBool>,
    reader_task: tokio::task::JoinHandle<()>,
}

impl Drop for SseConn {
    fn drop(&mut self) {
        self.alive.store(false, Ordering::Relaxed);
        self.reader_task.abort();
        if let Ok(mut g) = self.pending.lock() {
            g.clear();
        }
    }
}

type SseConnSlot = Arc<AsyncMutex<Option<SseConn>>>;

#[derive(Default, Clone)]
pub(crate) struct SsePool {
    conns: Arc<Mutex<HashMap<String, SseConnSlot>>>,
}

impl std::fmt::Debug for SsePool {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("SsePool").finish()
    }
}

impl SsePool {
    fn slot(&self, server_id: &str) -> SseConnSlot {
        let mut g = self.conns.lock().expect("sse pool lock poisoned");
        g.entry(server_id.to_string())
            .or_insert_with(|| Arc::new(AsyncMutex::new(None)))
            .clone()
    }

    pub fn invalidate(&self, server_id: &str) {
        let removed = self
            .conns
            .lock()
            .ok()
            .and_then(|mut g| g.remove(server_id));
        if let Some(slot) = removed {
            if let Ok(handle) = tokio::runtime::Handle::try_current() {
                handle.spawn(async move {
                    let _ = slot.lock().await.take();
                });
            } else if let Ok(mut guard) = slot.try_lock() {
                let _ = guard.take();
            }
        }
    }

    pub async fn shutdown(&self) {
        let slots: Vec<SseConnSlot> = self
            .conns
            .lock()
            .ok()
            .map(|mut g| g.drain().map(|(_, s)| s).collect())
            .unwrap_or_default();
        for slot in slots {
            let _ = slot.lock().await.take();
        }
    }

    pub async fn rpc(
        &self,
        http: &mio_llm::TracedHttpClient,
        server: &McpServer,
        method: &str,
        params: Value,
        opts: &McpCallOptions,
    ) -> Result<Value, McpRpcError> {
        if opts.cancel.as_ref().is_some_and(CancellationToken::is_cancelled) {
            return Err(McpRpcError::plain("MCP SSE 请求已取消。"));
        }
        let validated_url =
            mio_llm::validate_http_url(&server.url, "MCP 服务 URL").map_err(McpRpcError::plain)?;
        let base_url = validated_url.as_str();
        let slot = self.slot(&server.id);
        let timeout = opts.timeout.unwrap_or(Duration::from_secs(60));
        let (post_url, req_id, rx, mut pending_guard) = {
            let mut guard = match opts.cancel.as_ref() {
                Some(tok) => tokio::select! {
                    biased;
                    _ = tok.cancelled() => return Err(McpRpcError::plain("MCP SSE 请求已取消。")),
                    g = slot.lock() => g,
                },
                None => slot.lock().await,
            };
            let stale = guard.as_ref().is_some_and(|c| {
                c.url != base_url || !c.alive.load(Ordering::Relaxed) || c.reader_task.is_finished()
            });
            if stale {
                guard.take();
            }
            if guard.is_none() {
                *guard = Some(connect_and_init_sse(http, server, opts).await?);
            }
            let conn = guard.as_ref().expect("sse conn ready");
            let id = conn.next_id.fetch_add(1, Ordering::Relaxed);
            let (tx, rx) = oneshot::channel();
            conn.pending.lock().unwrap().insert(id, tx);
            let pg = PendingRequestGuard::new(Arc::clone(&conn.pending), id);
            (conn.post_url.clone(), id, rx, pg)
        };

        let post_headers = build_http_headers(
            server,
            opts,
            None,
            Some(PROTOCOL_LEGACY_SSE),
            Some(method),
            None,
        );
        let call_resp = send_cancellable_http(
            http.post(&post_url)
                .headers(post_headers)
                .timeout(timeout)
                .json(&json!({
                    "jsonrpc": "2.0",
                    "id": req_id,
                    "method": method,
                    "params": params,
                })),
            opts.cancel.as_ref(),
            "MCP SSE POST 请求",
        )
        .await?;
        if !call_resp.status().is_success() {
            let status = call_resp.status();
            let www_auth = extract_www_authenticate(call_resp.headers());
            let detail = call_resp.read_error_body().await;
            return Err(http_status_error(status, www_auth, &detail));
        }
        if let Ok(direct_text) = read_bounded_http_text(
            call_resp,
            MAX_MCP_MESSAGE_BYTES,
            timeout,
            opts.cancel.as_ref(),
        )
        .await
        {
            if let Ok(v) = serde_json::from_str::<Value>(direct_text.trim()) {
                if v.get("result").is_some() || v.get("error").is_some() {
                    return extract_rpc_result(v).map_err(McpRpcError::plain);
                }
            }
        }
        let parsed = wait_sse_response(rx, timeout, opts.cancel.as_ref()).await?;
        pending_guard.disarm();
        extract_rpc_result(parsed).map_err(McpRpcError::plain)
    }
}

async fn wait_sse_response(
    rx: oneshot::Receiver<Value>,
    timeout: Duration,
    cancel: Option<&CancellationToken>,
) -> Result<Value, McpRpcError> {
    let sleep = tokio::time::sleep(timeout);
    tokio::pin!(sleep);
    let recv_res = match cancel {
        Some(tok) => tokio::select! {
            biased;
            _ = tok.cancelled() => return Err(McpRpcError::plain("等待 MCP SSE 响应已取消。")),
            r = rx => r,
            _ = &mut sleep => return Err(McpRpcError::plain("等待 MCP SSE 响应超时。")),
        },
        None => tokio::select! {
            r = rx => r,
            _ = &mut sleep => return Err(McpRpcError::plain("等待 MCP SSE 响应超时。")),
        },
    };
    recv_res.map_err(|_| McpRpcError::plain("MCP SSE 流提前关闭，未收到目标响应。"))
}

async fn connect_and_init_sse(
    http: &mio_llm::TracedHttpClient,
    server: &McpServer,
    opts: &McpCallOptions,
) -> Result<SseConn, McpRpcError> {
    let base_url = server.url.trim().to_string();
    let connect_timeout = opts.timeout.unwrap_or(Duration::from_secs(60)).min(Duration::from_secs(30));
    let mut get_headers = build_http_headers(server, opts, None, Some(PROTOCOL_LEGACY_SSE), None, None);
    get_headers.insert(
        reqwest::header::ACCEPT,
        HeaderValue::from_static("text/event-stream"),
    );
    // 长连接 SSE GET 绝不调用 RequestBuilder::timeout(...)（避免 60s 整连接自杀）；仅对初始建连握手施加超时。
    let mut sse_resp = tokio::time::timeout(
        connect_timeout,
        send_cancellable_http(
            http.get(&base_url).headers(get_headers),
            opts.cancel.as_ref(),
            "MCP SSE 连接",
        ),
    )
    .await
    .map_err(|_| McpRpcError::plain("MCP SSE 建连超时。"))??;
    if !sse_resp.status().is_success() {
        let status = sse_resp.status();
        let www_auth = extract_www_authenticate(sse_resp.headers());
        let detail = sse_resp.read_error_body().await;
        return Err(http_status_error(status, www_auth, &detail));
    }

    let mut sse_buf = String::new();
    let mut decoder = Utf8StreamDecoder::default();
    let mut current_event = String::new();
    let endpoint_fut = async {
        loop {
            if let Some(ep) = take_sse_endpoint(&mut sse_buf, &mut current_event) {
                return Ok(ep);
            }
            let next_chunk = match opts.cancel.as_ref() {
                Some(tok) => tokio::select! {
                    biased;
                    _ = tok.cancelled() => return Err("等待 MCP SSE endpoint 已取消。".to_string()),
                    r = sse_resp.chunk() => r,
                },
                None => sse_resp.chunk().await,
            };
            match next_chunk {
                Ok(Some(chunk)) => {
                    sse_buf.push_str(&decoder.push(&chunk));
                    if sse_buf.len() > MAX_MCP_MESSAGE_BYTES {
                        return Err("MCP SSE 握手缓冲超过 16 MiB 上限。".to_string());
                    }
                }
                Ok(None) => return Err("MCP SSE 流在返回 endpoint 前已关闭。".to_string()),
                Err(e) => return Err(format!("读取 MCP SSE endpoint 失败：{e}")),
            }
        }
    };
    let endpoint_raw = tokio::time::timeout(Duration::from_secs(15), endpoint_fut)
        .await
        .map_err(|_| McpRpcError::plain("等待 MCP SSE endpoint 超时。"))?
        .map_err(McpRpcError::plain)?;

    let post_url = resolve_and_validate_sse_endpoint(&base_url, &endpoint_raw)
        .map_err(McpRpcError::plain)?;

    let pending: Arc<Mutex<HashMap<i64, oneshot::Sender<Value>>>> = Arc::new(Mutex::new(HashMap::new()));
    let alive = Arc::new(AtomicBool::new(true));
    let pending_bg = Arc::clone(&pending);
    let alive_bg = Arc::clone(&alive);
    let reader_task = AbortOnDropGuard::new(tokio::spawn(async move {
        let mut buf = sse_buf;
        drain_sse_messages(&mut buf, &pending_bg);
        loop {
            match sse_resp.chunk().await {
                Ok(Some(chunk)) => {
                    let text = decoder.push(&chunk);
                    if !text.is_empty() {
                        buf.push_str(&text);
                        if buf.len() > MAX_MCP_MESSAGE_BYTES {
                            tracing::warn!("MCP SSE 响应缓冲区超过上限，主动断开连接");
                            break;
                        }
                        drain_sse_messages(&mut buf, &pending_bg);
                    }
                }
                Ok(None) => break,
                Err(err) => {
                    tracing::warn!(error = %err, "MCP SSE 长连接读取中断");
                    break;
                }
            }
        }
        let tail = decoder.finish();
        if !tail.is_empty() && buf.len().saturating_add(tail.len()) <= MAX_MCP_MESSAGE_BYTES {
            buf.push_str(&tail);
            drain_sse_messages(&mut buf, &pending_bg);
        }
        alive_bg.store(false, Ordering::Relaxed);
        if let Ok(mut g) = pending_bg.lock() {
            g.clear();
        }
    }));

    let post_headers = build_http_headers(
        server,
        opts,
        None,
        Some(PROTOCOL_LEGACY_SSE),
        Some("initialize"),
        None,
    );
    let init_req = json!({
        "jsonrpc": "2.0",
        "id": 1,
        "method": "initialize",
        "params": {
            "protocolVersion": PROTOCOL_LEGACY_SSE,
            "capabilities": client_capabilities_json(),
            "clientInfo": { "name": "mio-rs", "version": "0.1.0" }
        }
    });
    let init_resp = send_cancellable_http(
        http.post(&post_url)
            .headers(post_headers.clone())
            .timeout(Duration::from_secs(15))
            .json(&init_req),
        opts.cancel.as_ref(),
        "MCP SSE initialize 请求",
    )
    .await?;
    if !init_resp.status().is_success() {
        let status = init_resp.status();
        let www_auth = extract_www_authenticate(init_resp.headers());
        let detail = init_resp.read_error_body().await;
        return Err(http_status_error(status, www_auth, &detail));
    }
    let _ = send_cancellable_http(
        http.post(&post_url)
            .headers(post_headers)
            .timeout(Duration::from_secs(10))
            .json(&json!({ "jsonrpc": "2.0", "method": "notifications/initialized" })),
        opts.cancel.as_ref(),
        "MCP SSE initialized 通知",
    )
    .await;
    if opts.cancel.as_ref().is_some_and(CancellationToken::is_cancelled) {
        return Err(McpRpcError::plain("MCP SSE 请求已取消。"));
    }

    Ok(SseConn {
        url: base_url,
        post_url,
        next_id: AtomicI64::new(2),
        pending,
        alive,
        reader_task: reader_task.into_inner(),
    })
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

fn drain_sse_messages(buf: &mut String, pending: &Mutex<HashMap<i64, oneshot::Sender<Value>>>) {
    while let Some(pos) = buf.find('\n') {
        let line = buf.drain(..=pos).collect::<String>();
        let trimmed = line.trim();
        if let Some(data) = trimmed.strip_prefix("data:") {
            let payload = data.trim();
            if let Ok(val) = serde_json::from_str::<Value>(payload) {
                if let Some(id) = val.get("id").and_then(Value::as_i64) {
                    if let Some(tx) = pending.lock().unwrap().remove(&id) {
                        let _ = tx.send(val);
                    }
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sse_endpoint_validator_enforces_http_and_strict_same_origin() {
        // 正例：同源相对路径、同源完整地址、显式默认端口
        assert_eq!(
            resolve_and_validate_sse_endpoint("http://127.0.0.1:8080/sse", "/messages?sid=1")
                .unwrap(),
            "http://127.0.0.1:8080/messages?sid=1"
        );
        assert_eq!(
            resolve_and_validate_sse_endpoint("https://mcp.example.com/v1/sse", "https://mcp.example.com:443/v1/msg")
                .unwrap(),
            "https://mcp.example.com/v1/msg"
        );

        // 反例：跨主机、跨端口、跨协议、协议相对 URL、非 http(s)、userinfo 伪造与空串全部拦截
        for bad in [
            "http://169.254.169.254/latest/meta-data",
            "http://127.0.0.1:9090/messages",
            "https://127.0.0.1:8080/messages",
            "//evil.example.com/steal",
            "file:///etc/passwd",
            "javascript:alert(1)",
            "http://attacker@127.0.0.1:8080/messages",
            "",
            "   ",
        ] {
            assert!(
                resolve_and_validate_sse_endpoint("http://127.0.0.1:8080/sse", bad).is_err(),
                "must reject cross-origin or invalid SSE endpoint: {bad:?}"
            );
        }
    }

    #[tokio::test]
    async fn dropping_connect_and_init_sse_mid_handshake_aborts_reader_task() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::net::TcpListener;
        use tokio::sync::Notify;

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let init_arrived = Arc::new(Notify::new());
        let sse_disconnected = Arc::new(Notify::new());
        let init_bg = Arc::clone(&init_arrived);
        let disc_bg = Arc::clone(&sse_disconnected);

        tokio::spawn(async move {
            while let Ok((mut sock, _)) = listener.accept().await {
                let init_c = Arc::clone(&init_bg);
                let disc_c = Arc::clone(&disc_bg);
                tokio::spawn(async move {
                    let mut buf = vec![0u8; 4096];
                    let n = sock.read(&mut buf).await.unwrap_or(0);
                    let req = String::from_utf8_lossy(&buf[..n]);
                    if req.starts_with("GET ") {
                        let head = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\n\r\nevent: endpoint\ndata: /messages\n\n";
                        let _ = sock.write_all(head.as_bytes()).await;
                        let _ = sock.flush().await;
                        // 周期性写心跳注释帧；一旦客户端 reader_task 被 AbortOnDropGuard 取消并关闭套接字，立即感知断连。
                        let mut read_buf = [0u8; 64];
                        loop {
                            tokio::select! {
                                r = sock.read(&mut read_buf) => {
                                    if matches!(r, Ok(0) | Err(_)) {
                                        disc_c.notify_waiters();
                                        break;
                                    }
                                }
                                _ = tokio::time::sleep(Duration::from_millis(25)) => {
                                    if sock.write_all(b": ping\n\n").await.is_err() {
                                        disc_c.notify_waiters();
                                        break;
                                    }
                                }
                            }
                        }
                    } else {
                        // 收到 initialize POST 后挂起，制造握手期外层 Future Drop 窗口
                        init_c.notify_waiters();
                        tokio::time::sleep(Duration::from_secs(30)).await;
                    }
                });
            }
        });

        let http = mio_llm::TracedHttpClient::from_client(
            reqwest::Client::builder()
                .connect_timeout(Duration::from_secs(5))
                .build()
                .unwrap(),
        );
        let server = McpServer {
            id: "sse-drop-mid".into(),
            name: "DropMid".into(),
            transport: mio_model::McpTransport::Sse,
            url: format!("http://{addr}/sse"),
            command: String::new(),
            args: Vec::new(),
            headers_json: String::new(),
            enabled: true,
        };
        let opts = McpCallOptions::default();

        let disc_wait = sse_disconnected.notified();
        tokio::pin!(disc_wait);
        disc_wait.as_mut().enable();

        // 在 initialize POST 已发出后强行 drop connect_and_init_sse Future（模拟外层 timeout / select!）
        let init_wait = init_arrived.notified();
        tokio::pin!(init_wait);
        init_wait.as_mut().enable();
        tokio::select! {
            _ = connect_and_init_sse(&http, &server, &opts) => {
                panic!("handshake should remain pending until dropped");
            }
            _ = &mut init_wait => {}
        }

        // AbortOnDropGuard::drop 必须立刻 abort reader_task 并断开 SSE TCP 连接
        tokio::time::timeout(Duration::from_secs(2), &mut disc_wait)
            .await
            .expect("dropping connect_and_init_sse mid-handshake MUST abort SSE reader_task and close stream");
    }
}
