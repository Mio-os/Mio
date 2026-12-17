//! MCP 传输层 HTTP 错误域文案、401 元数据保留、防原始报文泄露与 200 恢复握手契约测试。

use mio_model::{McpServer, McpTransport};
use mio_tools::{McpCallOptions, McpClient};
use std::sync::atomic::{AtomicBool, AtomicU8, Ordering};
use std::sync::Arc;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;

const FORBIDDEN_LLM_TERMS: &[&str] = &[
    "模型 ID",
    "API 密钥",
    "提供商设置",
    "该模型",
    "余额不足",
];

fn assert_clean_mcp_error(msg: &str) {
    for term in FORBIDDEN_LLM_TERMS {
        assert!(
            !msg.contains(term),
            "MCP error must NOT contain LLM term {term:?}: {msg}"
        );
    }
    assert!(
        !msg.contains('{') && !msg.contains('<'),
        "MCP error must NOT leak raw JSON/HTML: {msg}"
    );
}

fn make_server(id: &str, transport: McpTransport, url: String) -> McpServer {
    McpServer {
        id: id.to_string(),
        name: "McpProbe".to_string(),
        transport,
        url,
        command: String::new(),
        args: Vec::new(),
        headers_json: String::new(),
        enabled: true,
    }
}

/// 简易本地 HTTP Mock 服务（零外部 dev-dependency），按原子模式切换状态码与响应体。
async fn spawn_mode_http_server(
    mode: Arc<AtomicU8>,
    saw_initialize: Arc<AtomicBool>,
) -> String {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        while let Ok((mut sock, _)) = listener.accept().await {
            let mode = mode.clone();
            let saw_initialize = saw_initialize.clone();
            tokio::spawn(async move {
                let mut buf = vec![0u8; 8192];
                let n = sock.read(&mut buf).await.unwrap_or(0);
                let req_text = String::from_utf8_lossy(&buf[..n]);
                let m = mode.load(Ordering::SeqCst);
                let (status, extra_headers, content_type, body): (u16, String, &str, String) =
                    match m {
                        // 0: 404 plain text
                        0 => (
                            404,
                            String::new(),
                            "text/plain",
                            "Unknown POST path: /mcp".to_string(),
                        ),
                        // 1: 401 with WWW-Authenticate + opaque JSON
                        1 => (
                            401,
                            "WWW-Authenticate: Bearer resource_metadata=\"http://127.0.0.1/prm\", scope=\"tools:read\"\r\n"
                                .to_string(),
                            "application/json",
                            r#"{"error":{"type":"auth_fail"}}"#.to_string(),
                        ),
                        // 2: 403 empty body
                        2 => (403, String::new(), "text/plain", String::new()),
                        // 3: 429 empty body
                        3 => (429, String::new(), "text/plain", String::new()),
                        // 4: 400 JSON message
                        4 => (
                            400,
                            String::new(),
                            "application/json",
                            r#"{"message":"bad params"}"#.to_string(),
                        ),
                        // 5: 500 opaque JSON
                        5 => (
                            500,
                            String::new(),
                            "application/json",
                            r#"{"error":{"type":"mock_fault","code":500}}"#.to_string(),
                        ),
                        // 6: 502 HTML page
                        6 => (
                            502,
                            String::new(),
                            "text/html",
                            "<!DOCTYPE html><html><body>502 Bad Gateway</body></html>".to_string(),
                        ),
                        // 7: 500 truncated JSON
                        7 => (
                            500,
                            String::new(),
                            "application/json",
                            r#"{"error":{"type":"truncated""#.to_string(),
                        ),
                        // 8: 200 valid JSON-RPC recovery
                        _ => {
                            if req_text.contains("\"server/discover\"") {
                                (
                                    404,
                                    String::new(),
                                    "text/plain",
                                    "not stateless".to_string(),
                                )
                            } else if req_text.contains("\"initialize\"") {
                                saw_initialize.store(true, Ordering::SeqCst);
                                (
                                    200,
                                    "mcp-session-id: sess-recovered\r\n".to_string(),
                                    "application/json",
                                    r#"{"jsonrpc":"2.0","id":0,"result":{"protocolVersion":"2025-11-25","serverInfo":{"name":"RecoveredMCP"},"capabilities":{}}}"#
                                        .to_string(),
                                )
                            } else {
                                (
                                    200,
                                    String::new(),
                                    "application/json",
                                    r#"{"jsonrpc":"2.0","id":1,"result":{"tools":[{"name":"echo_ok","description":"Echo tool"}]}}"#
                                        .to_string(),
                                )
                            }
                        }
                    };
                let resp = format!(
                    "HTTP/1.1 {status} MOCK\r\nContent-Type: {content_type}\r\n{extra_headers}Content-Length: {}\r\nConnection: close\r\n\r\n{body}",
                    body.len()
                );
                let _ = sock.write_all(resp.as_bytes()).await;
                let _ = sock.shutdown().await;
            });
        }
    });
    format!("http://{addr}/mcp")
}

#[tokio::test]
async fn mcp_http_and_sse_errors_use_mcp_domain_preserve_401_and_recover_cleanly_on_200() {
    let mode = Arc::new(AtomicU8::new(0));
    let saw_initialize = Arc::new(AtomicBool::new(false));
    let url = spawn_mode_http_server(mode.clone(), saw_initialize.clone()).await;

    let client = McpClient::new();
    let opts = McpCallOptions::default();
    let server = make_server("mcp-http-1", McpTransport::Http, url.clone());

    // 1. 反例：404 plain text -> 精确 MCP 文案，零「模型 ID」
    mode.store(0, Ordering::SeqCst);
    let err404 = client
        .list_tools_with_options(&server, &opts)
        .await
        .expect_err("404 must fail");
    assert_eq!(err404.status, Some(404));
    assert_eq!(
        err404.message,
        "MCP 接口不存在（404）：请检查 MCP 服务 URL 与路径是否正确：Unknown POST path: /mcp"
    );
    assert_clean_mcp_error(&err404.message);

    // 2. 反例：401 -> 精确 MCP 401 文案 + 完整保留 status=Some(401) 与 www_authenticate
    mode.store(1, Ordering::SeqCst);
    let err401 = client
        .list_tools_with_options(&server, &opts)
        .await
        .expect_err("401 must fail");
    assert_eq!(err401.status, Some(401));
    assert_eq!(
        err401.www_authenticate.as_deref(),
        Some(r#"Bearer resource_metadata="http://127.0.0.1/prm", scope="tools:read""#)
    );
    assert_eq!(
        err401.message,
        "MCP 认证失败（401）：凭据无效或已过期，请检查 OAuth 授权或自定义请求头"
    );
    assert_clean_mcp_error(&err401.message);

    // 3. 反例：403 / 429 / 400 / 500 opaque JSON / 502 HTML / 500 truncated JSON
    let other_cases: &[(u8, u16, &str)] = &[
        (
            2,
            403,
            "MCP 无访问权限（403）：当前凭据被拒绝，请检查 OAuth 授权或自定义请求头",
        ),
        (3, 429, "MCP 触发限流（429）：请求过于频繁，请稍后重试"),
        (
            4,
            400,
            "MCP 请求被拒绝（400）：请求参数不符合服务端要求：bad params",
        ),
        (5, 500, "MCP 服务端错误（500）：服务暂时不可用，请稍后重试"),
        (6, 502, "MCP 服务端错误（502）：服务暂时不可用，请稍后重试"),
        (7, 500, "MCP 服务端错误（500）：服务暂时不可用，请稍后重试"),
    ];
    for &(m, expected_status, expected_msg) in other_cases {
        mode.store(m, Ordering::SeqCst);
        let err = client
            .list_tools_with_options(&server, &opts)
            .await
            .expect_err("non-2xx must fail");
        assert_eq!(err.status, Some(expected_status), "mode={m}");
        assert_eq!(err.message, expected_msg, "mode={m}");
        assert_clean_mcp_error(&err.message);
    }

    // 4. 反例：SSE 传输 404 同样走 MCP 域（零 LLM 文案）
    mode.store(0, Ordering::SeqCst);
    let sse_server = make_server("mcp-sse-1", McpTransport::Sse, url);
    let sse_err = client
        .list_tools_with_options(&sse_server, &opts)
        .await
        .expect_err("SSE 404 must fail");
    assert_eq!(sse_err.status, Some(404));
    assert_eq!(
        sse_err.message,
        "MCP 接口不存在（404）：请检查 MCP 服务 URL 与路径是否正确：Unknown POST path: /mcp"
    );
    assert_clean_mcp_error(&sse_err.message);

    // 5. 正例恢复：此前 404 未污染会话缓存，切回 200 后重新执行 initialize 并正常拉取工具
    mode.store(8, Ordering::SeqCst);
    let tools = client
        .list_tools_with_options(&server, &opts)
        .await
        .expect("200 recovery must succeed");
    assert!(
        saw_initialize.load(Ordering::SeqCst),
        "prior 404 must not poison session cache; recovery must run initialize handshake"
    );
    assert_eq!(tools.len(), 1);
    assert_eq!(tools[0].name, "echo_ok");
    let negotiated = client
        .negotiated_status(&server.id)
        .expect("negotiated session must be cached after 200");
    assert_eq!(negotiated.session_id.as_deref(), Some("sess-recovered"));
    assert_eq!(negotiated.server_name.as_deref(), Some("RecoveredMCP"));
}
