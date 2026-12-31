use mio_platform_desktop::CdpBrowserBackend;
use mio_tools::{register_browser_tools, ToolCallContext, ToolRegistry};
use serde_json::{json, Value};
use std::sync::{Arc, Mutex};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;

/// 轻量本地 Mock CDP HTTP 服务端：验证 `CdpBrowserBackend::new_tab` 与 `browser_tabs(action="new")`
/// 空白页（省略/null/空串/about:blank）创建成功、激活并递增标签数量，且不发多余无效导航。
#[tokio::test]
async fn cdp_browser_tabs_new_blank_increments_tab_count_and_activates() {
    let listener = TcpListener::bind("127.0.0.1:0").await.expect("bind loopback");
    let addr = listener.local_addr().unwrap();
    let tabs_state: Arc<Mutex<Vec<Value>>> = Arc::new(Mutex::new(vec![json!({
        "id": "cdp-tab-1",
        "type": "page",
        "title": "Initial",
        "url": "https://example.test/",
        "webSocketDebuggerUrl": format!("ws://{addr}/devtools/page/cdp-tab-1")
    })]));
    let state_bg = Arc::clone(&tabs_state);

    let server = tokio::spawn(async move {
        loop {
            let Ok((mut stream, _)) = listener.accept().await else {
                break;
            };
            let state = Arc::clone(&state_bg);
            tokio::spawn(async move {
                let mut buf = [0u8; 4096];
                let n = stream.read(&mut buf).await.unwrap_or(0);
                if n == 0 {
                    return;
                }
                let req = String::from_utf8_lossy(&buf[..n]);
                let first_line = req.lines().next().unwrap_or("");
                let path = first_line.split_whitespace().nth(1).unwrap_or("/");
                let body = if path.starts_with("/json/list") {
                    serde_json::to_string(&*state.lock().unwrap()).unwrap()
                } else if path.starts_with("/json/new") {
                    let mut list = state.lock().unwrap();
                    let next_id = format!("cdp-tab-{}", list.len() + 1);
                    let entry = json!({
                        "id": next_id,
                        "type": "page",
                        "title": "",
                        "url": "about:blank",
                        "webSocketDebuggerUrl": format!("ws://{addr}/devtools/page/{next_id}")
                    });
                    list.push(entry.clone());
                    serde_json::to_string(&entry).unwrap()
                } else {
                    "[]".to_string()
                };
                let resp = format!(
                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                    body.len(),
                    body
                );
                let _ = stream.write_all(resp.as_bytes()).await;
            });
        }
    });

    let backend = Arc::new(CdpBrowserBackend::with_debug_url(format!("http://{addr}")));
    let mut reg = ToolRegistry::new();
    register_browser_tools(&mut reg, backend);
    let tabs_tool = reg.get("browser_tabs").unwrap();
    let ctx = ToolCallContext::default();

    for (idx, payload) in [
        json!({ "action": "new" }),
        json!({ "action": "new", "url": null }),
        json!({ "action": "new", "url": "" }),
        json!({ "action": "new", "url": "   " }),
        json!({ "action": "new", "url": "ABOUT:BLANK" }),
    ]
    .into_iter()
    .enumerate()
    {
        let res = tabs_tool.invoke(payload.as_object().unwrap(), &ctx).await;
        assert!(!res.is_error, "CDP blank tab failed for {payload}: {}", res.text);
        let tab: Value = serde_json::from_str(&res.text).expect("tab json");
        let expected_id = format!("cdp-tab-{}", idx + 2);
        assert_eq!(tab["tabId"].as_str(), Some(expected_id.as_str()));
        assert_eq!(tab["active"].as_bool(), Some(true));
        assert_eq!(tab["url"].as_str(), Some("about:blank"));
    }

    let listed = tabs_tool
        .invoke(json!({ "action": "list" }).as_object().unwrap(), &ctx)
        .await;
    assert!(!listed.is_error, "{}", listed.text);
    let arr: Vec<Value> = serde_json::from_str(&listed.text).expect("tabs list");
    assert_eq!(arr.len(), 6, "expected 1 initial + 5 new blank tabs");
    assert_eq!(
        arr.iter().find(|t| t["active"].as_bool() == Some(true)).and_then(|t| t["tabId"].as_str()),
        Some("cdp-tab-6")
    );

    // 反例：直调 CdpBrowserBackend::open / open_with_options / navigate 遇到危险协议必在发请求前失败关闭，且绝不泄露空白标签
    use mio_tools::BrowserBackend;
    let direct_backend = CdpBrowserBackend::with_debug_url(format!("http://{addr}"));
    for bad in [
        "javascript:alert(1)",
        "file:///etc/passwd",
        "data:text/html,<script>alert(1)</script>",
        "vbscript:msgbox(1)",
        "chrome://settings",
        "https://example.com/\0evil",
    ] {
        assert!(direct_backend.open(bad).await.is_err(), "open must reject {bad:?}");
        assert!(
            direct_backend.open_with_options(bad, Some(false)).await.is_err(),
            "open_with_options must reject {bad:?}"
        );
        assert!(
            direct_backend.navigate(Some("cdp-tab-1"), bad).await.is_err(),
            "navigate must reject {bad:?}"
        );
    }
    assert_eq!(
        tabs_state.lock().unwrap().len(),
        6,
        "rejected dangerous URLs must never create or leak blank CDP tabs"
    );

    server.abort();
}
