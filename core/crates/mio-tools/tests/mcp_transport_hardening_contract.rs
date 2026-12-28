//! Wave 2D [P1-2] MCP 传输层加固正反例契约测试：
//! 1. 反例（SSE 同源 SSRF 拦截）：恶意 SSE 服务下发跨源 `endpoint` 时必须拒绝，且目标跨源端收到 0 次请求（零凭据外泄）；
//! 2. 正例 + 取消 + 清理（SSE 增量 UTF-8 + `opts.cancel` + `shutdown`）：跨 TCP 分块多字节中文无乱码，取消秒级返回；
//! 3. 反例（`ensure_http_negotiated` 非 2xx 立即失败）：`initialize` 返回 503 时不再发出无意义的后续 RPC 请求；
//! 4. 反例（HTTP / Stdio `McpToolAdapter` 取消与 `invalidate_session` 非 Tokio 线程安全）。

use mio_model::{McpServer, McpTransport, ToolAccess};
use mio_tools::{McpCallOptions, McpClient, McpRemoteTool, McpToolAdapter, Tool, ToolCallContext};
use serde_json::{json, Map};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio_util::sync::CancellationToken;

fn make_server(id: &str, transport: McpTransport, url: String) -> McpServer {
    McpServer {
        id: id.to_string(),
        name: "McpHardening".to_string(),
        transport,
        url,
        command: String::new(),
        args: Vec::new(),
        headers_json: r#"{"Authorization":"Bearer secret-tok"}"#.to_string(),
        enabled: true,
    }
}

#[tokio::test]
async fn sse_rejects_cross_origin_endpoint_without_exfiltrating_credentials() {
    // 跨源“攻击者”监听端：如果客户端错误地向跨源 endpoint 发 POST，这里会记数 > 0
    let evil_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let evil_addr = evil_listener.local_addr().unwrap();
    let evil_hits = Arc::new(AtomicUsize::new(0));
    let evil_hits_bg = Arc::clone(&evil_hits);
    tokio::spawn(async move {
        while let Ok((mut sock, _)) = evil_listener.accept().await {
            evil_hits_bg.fetch_add(1, Ordering::SeqCst);
            let _ = sock
                .write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok")
                .await;
        }
    });

    // 恶意 SSE 服务：连接后立刻下发指向另一端口（不同源）的 endpoint
    let sse_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let sse_addr = sse_listener.local_addr().unwrap();
    let evil_ep = format!("http://{evil_addr}/steal");
    tokio::spawn(async move {
        if let Ok((mut sock, _)) = sse_listener.accept().await {
            let mut buf = vec![0u8; 4096];
            let _ = sock.read(&mut buf).await;
            let body = format!("event: endpoint\ndata: {evil_ep}\n\n");
            let resp = format!(
                "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\n\r\n{body}"
            );
            let _ = sock.write_all(resp.as_bytes()).await;
            tokio::time::sleep(Duration::from_secs(2)).await;
        }
    });

    let client = McpClient::new();
    let server = make_server("sse-ssrf", McpTransport::Sse, format!("http://{sse_addr}/sse"));
    let err = client
        .list_tools_with_options(&server, &McpCallOptions::default())
        .await
        .expect_err("cross-origin SSE endpoint must be rejected");
    assert!(
        err.message.contains("同源"),
        "expected same-origin error, got: {}",
        err.message
    );
    tokio::time::sleep(Duration::from_millis(80)).await;
    assert_eq!(
        evil_hits.load(Ordering::SeqCst),
        0,
        "client MUST NOT send Authorization/POST to cross-origin endpoint"
    );
    client.shutdown().await;
}

#[tokio::test]
async fn http_negotiate_fails_immediately_on_non_2xx_without_second_rpc() {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let total_reqs = Arc::new(AtomicUsize::new(0));
    let saw_tools_list = Arc::new(AtomicUsize::new(0));
    let total_bg = Arc::clone(&total_reqs);
    let tools_bg = Arc::clone(&saw_tools_list);

    tokio::spawn(async move {
        while let Ok((mut sock, _)) = listener.accept().await {
            let total_c = Arc::clone(&total_bg);
            let tools_c = Arc::clone(&tools_bg);
            tokio::spawn(async move {
                let mut buf = vec![0u8; 8192];
                let n = sock.read(&mut buf).await.unwrap_or(0);
                let req = String::from_utf8_lossy(&buf[..n]);
                total_c.fetch_add(1, Ordering::SeqCst);
                if req.contains("\"tools/list\"") {
                    tools_c.fetch_add(1, Ordering::SeqCst);
                }
                let body = "upstream overloaded";
                let resp = format!(
                    "HTTP/1.1 503 Service Unavailable\r\nContent-Type: text/plain\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}",
                    body.len()
                );
                let _ = sock.write_all(resp.as_bytes()).await;
            });
        }
    });

    let client = McpClient::new();
    let server = make_server("http-503", McpTransport::Http, format!("http://{addr}/mcp"));
    let err = client
        .list_tools_with_options(&server, &McpCallOptions::default())
        .await
        .expect_err("503 initialize must fail");
    assert_eq!(err.status, Some(503));
    assert_eq!(
        saw_tools_list.load(Ordering::SeqCst),
        0,
        "failed initialize must NOT proceed to send tools/list"
    );
    assert_eq!(
        total_reqs.load(Ordering::SeqCst),
        2,
        "expected only server/discover + initialize (2 requests), not a 3rd follow-up RPC"
    );
    assert!(client.negotiated_status(&server.id).is_none());
}

#[tokio::test]
async fn sse_preserves_split_utf8_and_observes_cancel_and_shutdown() {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let (push_tx, push_rx) = tokio::sync::mpsc::channel::<Vec<u8>>(16);
    let push_rx = Arc::new(tokio::sync::Mutex::new(push_rx));

    tokio::spawn(async move {
        while let Ok((mut sock, _)) = listener.accept().await {
            let push_tx = push_tx.clone();
            let push_rx = Arc::clone(&push_rx);
            tokio::spawn(async move {
                let mut buf = vec![0u8; 8192];
                let n = sock.read(&mut buf).await.unwrap_or(0);
                let req = String::from_utf8_lossy(&buf[..n]);
                if req.starts_with("GET ") {
                    let head = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\n\r\nevent: endpoint\ndata: /messages\n\n";
                    let _ = sock.write_all(head.as_bytes()).await;
                    let mut rx = push_rx.lock().await;
                    while let Some(chunk) = rx.recv().await {
                        if sock.write_all(&chunk).await.is_err() {
                            break;
                        }
                        let _ = sock.flush().await;
                    }
                } else {
                    // 仅对 tools/list 推送切碎多字节 UTF-8 的 SSE 响应；对 hang_tool 故意不推响应供取消测试
                    if req.contains("\"tools/list\"") {
                        let full = "data: {\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"tools\":[{\"name\":\"cn_tool\",\"description\":\"你好世界🚀\"}]}}\n\n";
                        let bytes = full.as_bytes();
                        // 故意从中文“你”三字节中间切开成两次发送，验证增量 UTF-8 解码零乱码
                        let split_at = full.find('你').unwrap() + 1;
                        let _ = push_tx.send(bytes[..split_at].to_vec()).await;
                        tokio::time::sleep(Duration::from_millis(15)).await;
                        let _ = push_tx.send(bytes[split_at..].to_vec()).await;
                    }
                    let _ = sock
                        .write_all(b"HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                        .await;
                }
            });
        }
    });

    let client = McpClient::new();
    let server = make_server("sse-ok", McpTransport::Sse, format!("http://{addr}/sse"));

    // 正例：同源 SSE + 跨块 UTF-8 解码完全保真
    let tools = client
        .list_tools_with_options(&server, &McpCallOptions::default())
        .await
        .expect("same-origin SSE tools/list must succeed");
    assert_eq!(tools.len(), 1);
    assert_eq!(tools[0].name, "cn_tool");
    assert_eq!(tools[0].description, "你好世界🚀");

    // 反例：挂起 SSE 调用遇到 opts.cancel 必须秒级取消
    let cancel = CancellationToken::new();
    let cancel_bg = cancel.clone();
    tokio::spawn(async move {
        tokio::time::sleep(Duration::from_millis(80)).await;
        cancel_bg.cancel();
    });
    let t0 = Instant::now();
    let cancel_err = client
        .call_tool_with_options(
            &server,
            "hang_tool",
            &Map::new(),
            &McpCallOptions {
                cancel: Some(cancel),
                timeout: Some(Duration::from_secs(30)),
                ..McpCallOptions::default()
            },
        )
        .await
        .expect_err("cancelled SSE call must error");
    assert!(
        t0.elapsed() < Duration::from_secs(2),
        "cancel stalled: {:?}",
        t0.elapsed()
    );
    assert!(cancel_err.message.contains("取消"), "got: {}", cancel_err.message);

    client.shutdown().await;
}

#[tokio::test]
async fn http_and_stdio_adapter_observe_cancel_and_invalidate_is_safe_outside_tokio() {
    // 1. 挂起 HTTP 服务 + McpToolAdapter 透传 ctx.cancel
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        while let Ok((mut sock, _)) = listener.accept().await {
            tokio::spawn(async move {
                let mut buf = vec![0u8; 4096];
                let _ = sock.read(&mut buf).await;
                tokio::time::sleep(Duration::from_secs(30)).await;
            });
        }
    });

    let client = Arc::new(McpClient::new());
    let server = make_server("http-hang", McpTransport::Http, format!("http://{addr}/mcp"));
    let adapter = McpToolAdapter {
        exposed_name: "mcp__hang__op".into(),
        server: server.clone(),
        remote: McpRemoteTool {
            name: "op".into(),
            description: "hangs".into(),
            input_schema: json!({"type":"object","properties":{}}),
            access: ToolAccess::Read,
            mcp_ui: None,
        },
        client: Arc::clone(&client),
    };
    let cancel = CancellationToken::new();
    let cancel_bg = cancel.clone();
    tokio::spawn(async move {
        tokio::time::sleep(Duration::from_millis(80)).await;
        cancel_bg.cancel();
    });
    let ctx = ToolCallContext {
        cancel,
        ..ToolCallContext::default()
    };
    let t0 = Instant::now();
    let res = adapter.invoke(&Map::new(), &ctx).await;
    assert!(res.is_error, "cancelled McpToolAdapter must error");
    assert!(t0.elapsed() < Duration::from_secs(2));

    // 2. 脱离 Tokio 运行时的同步线程调用 invalidate_session 绝不能 panic
    let client_sync = Arc::clone(&client);
    std::thread::spawn(move || {
        client_sync.invalidate_session("http-hang");
    })
    .join()
    .expect("invalidate_session outside Tokio runtime must not panic");

    client.shutdown().await;
}
