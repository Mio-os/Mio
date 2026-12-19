//! MCP 传输层：协议常量、HTTP Header 拼装、常驻复用的 Stdio 子进程池（有界读取 + 取消回收）与 `McpToolAdapter`。

use crate::mcp::{McpCallOptions, McpClient, McpRemoteTool, McpRpcError};
use crate::process_os::Utf8StreamDecoder;
use crate::registry::{Tool, ToolCallContext, ToolResult};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{McpServer, ToolAccess};
use reqwest::header::{HeaderMap, HeaderName, HeaderValue};
use serde_json::{json, Map, Value};
use std::collections::HashMap;
use std::process::Stdio;
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::io::{AsyncBufReadExt, AsyncReadExt, AsyncWriteExt, BufReader};
use tokio::process::{Child, ChildStdin, ChildStdout, Command};
use tokio::sync::Mutex as AsyncMutex;
use tokio_util::sync::CancellationToken;

pub const PROTOCOL_STATELESS: &str = "2026-07-28";
pub const PROTOCOL_STREAMABLE: &str = "2025-11-25";
pub const PROTOCOL_LEGACY_SSE: &str = "2024-11-05";
pub const EXT_TASKS: &str = "io.modelcontextprotocol/tasks";
pub const EXT_UI: &str = "io.modelcontextprotocol/ui";
pub const MAX_MCP_MESSAGE_BYTES: usize = 16 * 1024 * 1024;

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
    let message = mio_llm::format_http_error_for_domain(
        mio_llm::HttpErrorDomain::McpServer,
        status.as_u16(),
        detail,
    );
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
    reader: BufReader<ChildStdout>,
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
    fn slot(&self, server_id: &str) -> StdioConnSlot {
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
            if let Ok(handle) = tokio::runtime::Handle::try_current() {
                handle.spawn(async move {
                    if let Some(mut c) = slot.lock().await.take() {
                        let _ = c.child.kill().await;
                    }
                });
            } else if let Ok(mut guard) = slot.try_lock() {
                if let Some(mut c) = guard.take() {
                    let _ = c.child.start_kill();
                }
            }
        }
    }

    pub async fn shutdown(&self) {
        let slots: Vec<StdioConnSlot> = self
            .conns
            .lock()
            .ok()
            .map(|mut g| g.drain().map(|(_, s)| s).collect())
            .unwrap_or_default();
        for slot in slots {
            if let Some(mut conn) = slot.lock().await.take() {
                let _ = conn.child.kill().await;
            }
        }
    }

    pub async fn rpc(
        &self,
        server: &McpServer,
        method: &str,
        params: Value,
        opts: &McpCallOptions,
    ) -> Result<Value, String> {
        if opts.cancel.as_ref().is_some_and(CancellationToken::is_cancelled) {
            return Err("MCP Stdio 请求已取消。".to_string());
        }
        if server.command.trim().is_empty() {
            return Err(format!("MCP Stdio 服务器「{}」未配置命令。", server.name));
        }
        let slot = self.slot(&server.id);
        let mut guard = match opts.cancel.as_ref() {
            Some(tok) => tokio::select! {
                biased;
                _ = tok.cancelled() => return Err("MCP Stdio 请求已取消。".to_string()),
                g = slot.lock() => g,
            },
            None => slot.lock().await,
        };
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

        // 首次连接或断线重连时执行 initialize + initialized 握手；出错/取消/超时立即摘除并强杀失步连接
        let mut attempt = 0u8;
        loop {
            attempt += 1;
            if opts.cancel.as_ref().is_some_and(CancellationToken::is_cancelled) {
                return Err("MCP Stdio 请求已取消。".to_string());
            }
            // 先取出连接所有权，确保 Future 被外层 Drop 或取消时绝不把失步连接留回连接池
            let mut conn = match guard.take() {
                Some(existing) => existing,
                None => spawn_and_init_stdio(server, sig.clone(), opts.cancel.as_ref()).await?,
            };
            let req_id = conn.next_id;
            conn.next_id += 1;
            let call_req = json!({
                "jsonrpc": "2.0",
                "id": req_id,
                "method": method,
                "params": params,
            });
            let timeout = opts.timeout.unwrap_or(Duration::from_secs(30));
            let io_fut = async {
                conn.stdin
                    .write_all(format!("{call_req}\n").as_bytes())
                    .await
                    .map_err(|e| e.to_string())?;
                conn.stdin.flush().await.map_err(|e| e.to_string())?;
                read_jsonrpc_id(&mut conn.reader, req_id, timeout, opts.cancel.as_ref()).await
            };
            let write_res = match opts.cancel.as_ref() {
                Some(tok) => tokio::select! {
                    biased;
                    _ = tok.cancelled() => Err("MCP Stdio 请求已取消。".to_string()),
                    r = io_fut => r,
                },
                None => io_fut.await,
            };

            match write_res {
                Ok(resp) => {
                    let tail = Arc::clone(&conn.stderr_tail);
                    *guard = Some(conn);
                    return extract_rpc_result(resp).map_err(|e| attach_stderr(e, &tail));
                }
                Err(err) => {
                    let tail = Arc::clone(&conn.stderr_tail);
                    let _ = conn.child.kill().await;
                    let was_cancelled =
                        opts.cancel.as_ref().is_some_and(CancellationToken::is_cancelled);
                    // 取消或超时不盲目重试；仅对复用旧连接首次遇到断管重试一次
                    if !was_cancelled && attempt == 1 && req_id > 2 && !err.contains("超时") {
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
    cancel: Option<&CancellationToken>,
) -> Result<StdioConn, String> {
    if cancel.is_some_and(CancellationToken::is_cancelled) {
        return Err("MCP Stdio 请求已取消。".to_string());
    }
    let mut cmd = Command::new(&sig.0);
    cmd.args(&sig.1)
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .kill_on_drop(true);
    // 绝不把 Mio 自身本地鉴权令牌暴露给第三方 MCP Stdio 子进程
    for secret_key in ["MIO_SERVER_TOKEN", "MIO_ADMIN_TOKEN", "MIO_AUTH_TOKEN"] {
        cmd.env_remove(secret_key);
    }
    #[cfg(target_os = "windows")]
    {
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        cmd.creation_flags(CREATE_NO_WINDOW);
    }
    let mut child = cmd
        .spawn()
        .map_err(|e| format!("启动 MCP Stdio 进程失败：{e}"))?;

    let stderr_tail = Arc::new(Mutex::new(String::new()));
    let stderr_task = child.stderr.take().map(|mut err_pipe| {
        let tail = Arc::clone(&stderr_tail);
        tokio::spawn(async move {
            let mut buf = [0u8; 1024];
            let mut decoder = Utf8StreamDecoder::default();
            while let Ok(n) = err_pipe.read(&mut buf).await {
                if n == 0 {
                    break;
                }
                let chunk = decoder.push(&buf[..n]);
                if !chunk.is_empty() {
                    append_bounded_tail(&tail, &chunk, 4096);
                }
            }
            let rem = decoder.finish();
            if !rem.is_empty() {
                append_bounded_tail(&tail, &rem, 4096);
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
    let mut reader = BufReader::new(stdout);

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
        let _ = read_jsonrpc_id(&mut reader, 1, Duration::from_secs(30), cancel).await?;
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

fn append_bounded_tail(tail: &Arc<Mutex<String>>, chunk: &str, max_bytes: usize) {
    if let Ok(mut guard) = tail.lock() {
        guard.push_str(chunk);
        if guard.len() > max_bytes {
            let cut = guard.len() - max_bytes;
            let safe = guard
                .char_indices()
                .find(|(i, _)| *i >= cut)
                .map(|(i, _)| i)
                .unwrap_or(guard.len());
            guard.drain(..safe);
        }
    }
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

/// 读取单行 Stdio 输出，严格封顶 `max_bytes`（16 MiB），防止恶意无换行长输出 OOM。
async fn read_bounded_line(
    reader: &mut BufReader<ChildStdout>,
    max_bytes: usize,
) -> Result<Option<String>, String> {
    let mut buf = Vec::new();
    loop {
        let available = reader
            .fill_buf()
            .await
            .map_err(|e| format!("读取 MCP Stdio 输出失败：{e}"))?;
        if available.is_empty() {
            if buf.is_empty() {
                return Ok(None);
            }
            return Ok(Some(String::from_utf8_lossy(&buf).into_owned()));
        }
        if let Some(nl) = available.iter().position(|&b| b == b'\n') {
            let take = nl + 1;
            if buf.len().saturating_add(take) > max_bytes {
                return Err(format!(
                    "MCP Stdio 单行响应超过上限（{max_bytes} 字节），已拒绝读取。"
                ));
            }
            buf.extend_from_slice(&available[..take]);
            reader.consume(take);
            return Ok(Some(String::from_utf8_lossy(&buf).into_owned()));
        }
        let len = available.len();
        if buf.len().saturating_add(len) > max_bytes {
            return Err(format!(
                "MCP Stdio 单行响应超过上限（{max_bytes} 字节），已拒绝读取。"
            ));
        }
        buf.extend_from_slice(available);
        reader.consume(len);
    }
}

async fn read_jsonrpc_id(
    reader: &mut BufReader<ChildStdout>,
    expected_id: i64,
    timeout: Duration,
    cancel: Option<&CancellationToken>,
) -> Result<Value, String> {
    let read_loop = async {
        while let Some(line) = read_bounded_line(reader, MAX_MCP_MESSAGE_BYTES).await? {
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
    };
    let sleep = tokio::time::sleep(timeout);
    tokio::pin!(sleep);
    match cancel {
        Some(tok) => tokio::select! {
            biased;
            _ = tok.cancelled() => Err("MCP Stdio 请求已取消。".to_string()),
            r = read_loop => r,
            _ = &mut sleep => Err("MCP Stdio 响应超时。".to_string()),
        },
        None => tokio::select! {
            r = read_loop => r,
            _ = &mut sleep => Err("MCP Stdio 响应超时。".to_string()),
        },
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

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let opts = McpCallOptions {
            cancel: Some(ctx.cancel.clone()),
            ..McpCallOptions::default()
        };
        match self
            .client
            .call_tool_with_options(&self.server, &self.remote.name, args, &opts)
            .await
        {
            Ok(res) => res,
            Err(e) => ToolResult::err(e.message),
        }
    }
}
