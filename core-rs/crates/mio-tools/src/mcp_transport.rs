//! MCP 传输层：协议常量、HTTP Header 拼装、常驻复用的 Stdio 子进程池与 Legacy SSE 长连接池。

use crate::mcp::{McpCallOptions, McpClient, McpRemoteTool, McpRpcError};
use crate::registry::{Tool, ToolCallContext, ToolResult};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{McpServer, ToolAccess};
use reqwest::header::{HeaderMap, HeaderName, HeaderValue};
use serde_json::{json, Map, Value};
use std::collections::HashMap;
use std::process::Stdio;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::io::{AsyncBufReadExt, AsyncReadExt, AsyncWriteExt, BufReader};
use tokio::process::{Child, ChildStdin, ChildStdout, Command};
use tokio::sync::{oneshot, Mutex as AsyncMutex};

pub const PROTOCOL_STATELESS: &str = "2026-07-28";
pub const PROTOCOL_STREAMABLE: &str = "2025-11-25";
pub const PROTOCOL_LEGACY_SSE: &str = "2024-11-05";
pub const EXT_TASKS: &str = "io.modelcontextprotocol/tasks";
pub const EXT_UI: &str = "io.modelcontextprotocol/ui";

pub(crate) fn client_capabilities_json() -> Value {
    json!({
        "resources": {},
        "extensions": {
            mio_model::MCP_SKILLS_EXTENSION_ID: {},
            EXT_UI: { "mimeTypes": ["text/html;profile=mcp-app"] },
            EXT_TASKS: {}
        }
    })
}

pub(crate) fn build_http_headers(
    server: &McpServer,
    opts: &McpCallOptions,
    session_id: Option<&str>,
    protocol_version: Option<&str>,
    method: Option<&str>,
    tool_name: Option<&str>,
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
    if let Some(ver) = protocol_version.filter(|s| !s.trim().is_empty()) {
        if let (Ok(hn), Ok(hv)) = (
            HeaderName::from_bytes(b"mcp-protocol-version"),
            HeaderValue::from_str(ver),
        ) {
            headers.insert(hn, hv);
        }
    }
    if let Some(m) = method.filter(|s| !s.trim().is_empty()) {
        if let (Ok(hn), Ok(hv)) = (
            HeaderName::from_bytes(b"mcp-method"),
            HeaderValue::from_str(m),
        ) {
            headers.insert(hn, hv);
        }
    }
    if let Some(name) = tool_name.filter(|s| !s.trim().is_empty()) {
        if let (Ok(hn), Ok(hv)) = (
            HeaderName::from_bytes(b"mcp-name"),
            HeaderValue::from_str(name),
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

// ── 常驻复用 Stdio 子进程连接池 ──────────────────────────────────────────────

struct StdioConn {
    command_sig: (String, Vec<String>),
    child: Child,
    stdin: ChildStdin,
    reader: tokio::io::Lines<BufReader<ChildStdout>>,
    stderr_tail: Arc<Mutex<String>>,
    next_id: i64,
}

type StdioConnSlot = Arc<AsyncMutex<Option<StdioConn>>>;

#[derive(Default, Clone)]
pub(crate) struct StdioPool {
    conns: Arc<Mutex<HashMap<String, StdioConnSlot>>>,
}

impl std::fmt::Debug for StdioPool {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("StdioPool").finish()
    }
}

impl StdioPool {
    fn slot(&self, server_id: &str) -> Arc<AsyncMutex<Option<StdioConn>>> {
        let mut g = self.conns.lock().expect("stdio pool lock poisoned");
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
            tokio::spawn(async move {
                if let Some(mut c) = slot.lock().await.take() {
                    let _ = c.child.kill().await;
                }
            });
        }
    }

    pub async fn rpc(
        &self,
        server: &McpServer,
        method: &str,
        params: Value,
        opts: &McpCallOptions,
    ) -> Result<Value, String> {
        if server.command.trim().is_empty() {
            return Err(format!("MCP Stdio 服务器「{}」未配置命令。", server.name));
        }
        let slot = self.slot(&server.id);
        let mut guard = slot.lock().await;
        let sig = (server.command.trim().to_string(), server.args.clone());

        // 若复用连接已存在但命令变更或已退出，则销毁重建
        if let Some(conn) = guard.as_mut() {
            let dead = conn.command_sig != sig || conn.child.try_wait().ok().flatten().is_some();
            if dead {
                if let Some(mut old) = guard.take() {
                    let _ = old.child.kill().await;
                }
            }
        }

        // 首次连接或断线重连时执行 initialize + initialized 握手；出错时携带 stderr 诊断
        let mut attempt = 0u8;
        loop {
            attempt += 1;
            if guard.is_none() {
                *guard = Some(spawn_and_init_stdio(server, sig.clone()).await?);
            }
            let conn = guard.as_mut().expect("stdio conn initialized");
            let req_id = conn.next_id;
            conn.next_id += 1;
            let call_req = json!({
                "jsonrpc": "2.0",
                "id": req_id,
                "method": method,
                "params": params,
            });
            let write_res = async {
                conn.stdin
                    .write_all(format!("{call_req}\n").as_bytes())
                    .await
                    .map_err(|e| e.to_string())?;
                conn.stdin.flush().await.map_err(|e| e.to_string())?;
                read_jsonrpc_id(
                    &mut conn.reader,
                    req_id,
                    opts.timeout.unwrap_or(Duration::from_secs(30)),
                )
                .await
            }
            .await;

            match write_res {
                Ok(resp) => {
                    let tail = Arc::clone(&conn.stderr_tail);
                    return extract_rpc_result(resp).map_err(|e| attach_stderr(e, &tail));
                }
                Err(err) => {
                    let tail = Arc::clone(&conn.stderr_tail);
                    if let Some(mut broken) = guard.take() {
                        let _ = broken.child.kill().await;
                    }
                    // 仅对复用旧连接首次遇到断管重试一次；新起进程失败直接返回带 stderr 错误
                    if attempt == 1 && req_id > 2 {
                        continue;
                    }
                    return Err(attach_stderr(err, &tail));
                }
            }
        }
    }
}

async fn spawn_and_init_stdio(
    _server: &McpServer,
    sig: (String, Vec<String>),
) -> Result<StdioConn, String> {
    let mut child = Command::new(&sig.0)
        .args(&sig.1)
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

    let mut stdin = child
        .stdin
        .take()
        .ok_or_else(|| "无法获取 MCP Stdio stdin".to_string())?;
    let stdout = child
        .stdout
        .take()
        .ok_or_else(|| "无法获取 MCP Stdio stdout".to_string())?;
    let mut reader = BufReader::new(stdout).lines();

    let init_res: Result<(), String> = async {
        let init_req = json!({
            "jsonrpc": "2.0",
            "id": 1,
            "method": "initialize",
            "params": {
                "protocolVersion": PROTOCOL_STREAMABLE,
                "capabilities": client_capabilities_json(),
                "clientInfo": { "name": "mio-rs", "version": "0.1.0" }
            }
        });
        stdin
            .write_all(format!("{init_req}\n").as_bytes())
            .await
            .map_err(|e| e.to_string())?;
        stdin.flush().await.map_err(|e| e.to_string())?;
        let _ = read_jsonrpc_id(&mut reader, 1, Duration::from_secs(30)).await?;
        let notif = json!({ "jsonrpc": "2.0", "method": "notifications/initialized" });
        stdin
            .write_all(format!("{notif}\n").as_bytes())
            .await
            .map_err(|e| e.to_string())?;
        stdin.flush().await.map_err(|e| e.to_string())?;
        Ok(())
    }
    .await;

    if let Err(err) = init_res {
        let _ = child.kill().await;
        if let Some(handle) = stderr_task {
            let _ = tokio::time::timeout(Duration::from_millis(120), handle).await;
        }
        return Err(attach_stderr(err, &stderr_tail));
    }

    Ok(StdioConn {
        command_sig: sig,
        child,
        stdin,
        reader,
        stderr_tail,
        next_id: 2,
    })
}

fn attach_stderr(msg: String, tail: &Arc<Mutex<String>>) -> String {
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
}

async fn read_jsonrpc_id(
    reader: &mut tokio::io::Lines<BufReader<ChildStdout>>,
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

// ── 常驻复用 Legacy SSE 长连接池 ──────────────────────────────────────────────

struct SseConn {
    url: String,
    post_url: String,
    next_id: AtomicI64,
    pending: Arc<Mutex<HashMap<i64, oneshot::Sender<Value>>>>,
    alive: Arc<std::sync::atomic::AtomicBool>,
    reader_task: tokio::task::JoinHandle<()>,
}

impl Drop for SseConn {
    fn drop(&mut self) {
        self.reader_task.abort();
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
    fn slot(&self, server_id: &str) -> Arc<AsyncMutex<Option<SseConn>>> {
        let mut g = self.conns.lock().expect("sse pool lock poisoned");
        g.entry(server_id.to_string())
            .or_insert_with(|| Arc::new(AsyncMutex::new(None)))
            .clone()
    }

    pub fn invalidate(&self, server_id: &str) {
        if let Ok(mut g) = self.conns.lock() {
            g.remove(server_id);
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
        let base_url = server.url.trim();
        if base_url.is_empty() {
            return Err(McpRpcError::plain(format!(
                "MCP SSE 服务器「{}」未配置 URL。",
                server.name
            )));
        }
        let slot = self.slot(&server.id);
        let timeout = opts.timeout.unwrap_or(Duration::from_secs(60));
        let (post_url, req_id, rx, pending_ref) = {
            let mut guard = slot.lock().await;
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
            (conn.post_url.clone(), id, rx, Arc::clone(&conn.pending))
        };

        let post_headers = build_http_headers(
            server,
            opts,
            None,
            Some(PROTOCOL_LEGACY_SSE),
            Some(method),
            None,
        );
        let call_resp = http
            .post(&post_url)
            .headers(post_headers)
            .timeout(timeout)
            .json(&json!({
                "jsonrpc": "2.0",
                "id": req_id,
                "method": method,
                "params": params,
            }))
            .send()
            .await
            .map_err(|e| {
                pending_ref.lock().unwrap().remove(&req_id);
                McpRpcError::plain(format!("MCP SSE POST 请求失败：{e}"))
            })?;
        if !call_resp.status().is_success() {
            pending_ref.lock().unwrap().remove(&req_id);
            let status = call_resp.status();
            let www_auth = extract_www_authenticate(call_resp.headers());
            let detail = call_resp.text().await.unwrap_or_default();
            return Err(http_status_error(status, www_auth, &detail));
        }
        if let Ok(direct_text) = call_resp.text().await {
            if let Ok(v) = serde_json::from_str::<Value>(direct_text.trim()) {
                if v.get("result").is_some() || v.get("error").is_some() {
                    pending_ref.lock().unwrap().remove(&req_id);
                    return extract_rpc_result(v).map_err(McpRpcError::plain);
                }
            }
        }
        let parsed = tokio::time::timeout(timeout, rx)
            .await
            .map_err(|_| {
                pending_ref.lock().unwrap().remove(&req_id);
                McpRpcError::plain("等待 MCP SSE 响应超时。")
            })?
            .map_err(|_| McpRpcError::plain("MCP SSE 流提前关闭，未收到目标响应。"))?;
        extract_rpc_result(parsed).map_err(McpRpcError::plain)
    }
}

async fn connect_and_init_sse(
    http: &mio_llm::TracedHttpClient,
    server: &McpServer,
    opts: &McpCallOptions,
) -> Result<SseConn, McpRpcError> {
    let base_url = server.url.trim().to_string();
    let timeout = opts.timeout.unwrap_or(Duration::from_secs(60));
    let mut get_headers = build_http_headers(server, opts, None, Some(PROTOCOL_LEGACY_SSE), None, None);
    get_headers.insert(
        reqwest::header::ACCEPT,
        HeaderValue::from_static("text/event-stream"),
    );
    let mut sse_resp = http
        .get(&base_url)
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

    let post_url = reqwest::Url::parse(&base_url)
        .and_then(|u| u.join(endpoint_raw.trim()))
        .map(|u| u.to_string())
        .unwrap_or(endpoint_raw);

    let pending: Arc<Mutex<HashMap<i64, oneshot::Sender<Value>>>> = Arc::new(Mutex::new(HashMap::new()));
    let alive = Arc::new(std::sync::atomic::AtomicBool::new(true));
    let pending_bg = Arc::clone(&pending);
    let alive_bg = Arc::clone(&alive);
    let reader_task = tokio::spawn(async move {
        let mut buf = sse_buf;
        drain_sse_messages(&mut buf, &pending_bg);
        while let Ok(Some(chunk)) = sse_resp.chunk().await {
            buf.push_str(&String::from_utf8_lossy(&chunk));
            drain_sse_messages(&mut buf, &pending_bg);
        }
        alive_bg.store(false, Ordering::Relaxed);
        pending_bg.lock().unwrap().clear();
    });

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
    let _ = http
        .post(&post_url)
        .headers(post_headers.clone())
        .timeout(Duration::from_secs(15))
        .json(&init_req)
        .send()
        .await;
    let _ = http
        .post(&post_url)
        .headers(post_headers)
        .timeout(Duration::from_secs(10))
        .json(&json!({ "jsonrpc": "2.0", "method": "notifications/initialized" }))
        .send()
        .await;

    Ok(SseConn {
        url: base_url,
        post_url,
        next_id: AtomicI64::new(2),
        pending,
        alive,
        reader_task,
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
        self.remote.access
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
