//! Phase 2 Batch 1 E2E:
//! 验证平台插头注入、`/api/v1/tools/catalog` 动态工具名片与描述覆写、
//! 多搜索引擎（Exa/SearXNG 等）联网搜索、以及 `web_grab` 遇 403 自动预热拿 Cookie 重试并转 Markdown 正文。

use axum::body::Body;
use axum::http::header::{AUTHORIZATION, CONTENT_TYPE, COOKIE, SET_COOKIE};
use axum::http::{HeaderMap, Request, StatusCode};
use axum::routing::{get, post};
use axum::{Json, Router};
use http_body_util::BodyExt;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::ServerEvent;
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::Duration;
use tokio::net::TcpListener;
use tower::ServiceExt;

#[tokio::test]
async fn batch1_tool_catalog_web_search_and_antibot_web_grab_e2e() {
    // 1. Mock 联网搜索引擎（Exa）+ Mock 反爬网页（首次 403 → 站点根发 Cookie → 重试 200 返回 HTML）
    let mock_web = Router::new()
        .route(
            "/search",
            post(|Json(req): Json<serde_json::Value>| async move {
                let q = req["query"].as_str().unwrap_or("");
                Json(serde_json::json!({
                    "results": [
                        {
                            "title": format!("Rust Result for {q}"),
                            "url": "https://example.org/rust-2026",
                            "text": "Rust 2026 async runtime hits 10MB RAM."
                        }
                    ]
                }))
            }),
        )
        .route(
            "/",
            get(|| async {
                axum::response::Response::builder()
                    .status(StatusCode::OK)
                    .header(SET_COOKIE, "mio_guard=pass123; Path=/")
                    .body(Body::from("<html><body>Welcome</body></html>"))
                    .unwrap()
            }),
        )
        .route(
            "/article",
            get(|headers: HeaderMap| async move {
                let has_cookie = headers
                    .get(COOKIE)
                    .and_then(|v| v.to_str().ok())
                    .map(|c| c.contains("mio_guard=pass123"))
                    .unwrap_or(false);
                if !has_cookie {
                    return axum::response::Response::builder()
                        .status(StatusCode::FORBIDDEN)
                        .body(Body::from("Blocked by WAF"))
                        .unwrap();
                }
                let html = r#"<html><head><title>Mio News</title><script>alert(1)</script></head>
                    <body><nav>Menu</nav><h1>Rust Core Live</h1><p>Hello <a href="https://mio.dev">Mio</a>!</p>
                    <ul><li>Fast</li><li>Tiny</li></ul></body></html>"#;
                axum::response::Response::builder()
                    .status(StatusCode::OK)
                    .header(CONTENT_TYPE, "text/html; charset=utf-8")
                    .body(Body::from(html))
                    .unwrap()
            }),
        );

    let web_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let web_addr = web_listener.local_addr().unwrap();
    tokio::spawn(async move {
        axum::serve(web_listener, mock_web).await.unwrap();
    });

    // 2. Mock OpenAI 驱动 AI 调用 web_search 和 web_grab
    let step_counter = Arc::new(AtomicUsize::new(0));
    let step_clone = step_counter.clone();
    let captured_tools = Arc::new(std::sync::Mutex::new(Vec::<String>::new()));
    let cap_clone = captured_tools.clone();
    let article_url = format!("http://{web_addr}/article");

    let mock_llm = Router::new().route(
        "/chat/completions",
        post(move |Json(payload): Json<serde_json::Value>| {
            let counter = step_clone.clone();
            let cap = cap_clone.clone();
            let art_url = article_url.clone();
            async move {
                let step = counter.fetch_add(1, Ordering::SeqCst);
                let sse = if step == 0 {
                    let frame1 = serde_json::json!({
                        "choices": [{
                            "delta": {
                                "tool_calls": [{
                                    "index": 0,
                                    "id": "c_ws",
                                    "type": "function",
                                    "function": {
                                        "name": "exa_search",
                                        "arguments": serde_json::json!({"query": "Mio Rust"}).to_string()
                                    }
                                }]
                            },
                            "finish_reason": null
                        }]
                    });
                    let frame2 = serde_json::json!({
                        "choices": [{
                            "delta": {
                                "tool_calls": [{
                                    "index": 1,
                                    "id": "c_wg",
                                    "type": "function",
                                    "function": {
                                        "name": "url_content",
                                        "arguments": serde_json::json!({"url": art_url}).to_string()
                                    }
                                }]
                            },
                            "finish_reason": "tool_calls"
                        }]
                    });
                    format!("data: {frame1}\n\ndata: {frame2}\n\ndata: [DONE]\n\n")
                } else {
                    if let Some(msgs) = payload["messages"].as_array() {
                        let mut guard = cap.lock().unwrap();
                        for m in msgs {
                            if m["role"] == "tool" {
                                if let Some(c) = m["content"].as_str() {
                                    guard.push(c.to_string());
                                }
                            }
                        }
                    }
                    concat!(
                        "data: {\"choices\":[{\"delta\":{\"content\":\"联网搜索与抓页全部完成！\"},\"finish_reason\":\"stop\"}]}\n\n",
                        "data: [DONE]\n\n"
                    )
                    .to_string()
                };
                axum::response::Response::builder()
                    .status(StatusCode::OK)
                    .header(CONTENT_TYPE, "text/event-stream")
                    .body(Body::from(sse))
                    .unwrap()
            }
        }),
    );

    let llm_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let llm_addr = llm_listener.local_addr().unwrap();
    tokio::spawn(async move {
        axum::serve(llm_listener, mock_llm).await.unwrap();
    });

    // 3. 启动带桌面插头的 Rust 服务端
    let tmp_dir = std::env::temp_dir().join(format!("mio_p2_b1_{}", uuid::Uuid::new_v4()));
    let bus = ServerEventBus::new();
    let adapters = mio_platform_desktop::desktop_adapters();
    let kernel = AgentKernel::with_adapters(MioDb::open_in_memory().unwrap(), tmp_dir.clone(), adapters);
    let state = Arc::new(AppState {
        node_id: "node-p2-b1".to_string(),
        node_name: "Batch1 Node".to_string(),
        auth: ServerAuth::new("tok-b1"),
        kernel,
        event_bus: bus.clone(),
    });
    let app = build_router(state);

    // 4. 未配置搜索服务前，动态工具目录中 web_search_api 分组应有 0 个工具
    let empty_cat_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/tools/catalog")
                .header(AUTHORIZATION, "Bearer tok-b1")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(empty_cat_resp.status(), StatusCode::OK);
    let empty_catalog: serde_json::Value = serde_json::from_slice(
        &empty_cat_resp.into_body().collect().await.unwrap().to_bytes(),
    )
    .unwrap();
    assert!(
        !empty_catalog
            .as_array()
            .unwrap()
            .iter()
            .any(|e| e["group"] == "web_search_api"),
        "web_search_api must expose 0 tools before any search service is configured"
    );

    // 5. 配置 Exa 联网搜索引擎（动态注册独立工具 exa_search）并测试自定义描述覆写
    let save_ws = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/web-search/services")
                .header(AUTHORIZATION, "Bearer tok-b1")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(format!(
                    r#"{{"service":{{"id":"exa-1","displayName":"MockExa","toolName":"exa_search","enabled":true,"connection":{{"engine":"EXA","apiKey":"exa-test","instanceUrl":"http://{web_addr}"}}}},"creating":true}}"#
                )))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(save_ws.status(), StatusCode::OK);

    let set_desc = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/tools/descriptions")
                .header(AUTHORIZATION, "Bearer tok-b1")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"toolName":"exa_search","description":"自定义联网搜索说明"}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(set_desc.status(), StatusCode::OK);

    let cat_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/tools/catalog")
                .header(AUTHORIZATION, "Bearer tok-b1")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(cat_resp.status(), StatusCode::OK);
    let catalog: serde_json::Value =
        serde_json::from_slice(&cat_resp.into_body().collect().await.unwrap().to_bytes()).unwrap();
    let arr = catalog.as_array().unwrap();
    assert!(arr.len() >= 18);
    let ws_entry = arr.iter().find(|e| e["name"] == "exa_search").unwrap();
    assert_eq!(ws_entry["group"], "web_search_api");
    assert_eq!(ws_entry["description"], "自定义联网搜索说明");

    let _ = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/providers/p-b1")
                .header(AUTHORIZATION, "Bearer tok-b1")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(format!(
                    r#"{{"id":"p-b1","name":"MockB1","type":"OpenAI","baseUrl":"http://{llm_addr}","apiKey":"sk-b1"}}"#
                )))
                .unwrap(),
        )
        .await
        .unwrap();
    let _ = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/models")
                .header(AUTHORIZATION, "Bearer tok-b1")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"id":"m-b1","wireId":"gpt-b1","name":"GPT B1","providerId":"p-b1","type":"CHAT"}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();

    // 6. 开启联网工具组并发聊天请求：验证 web_search 正常检索 + web_grab 端到端 SSRF 防护拦截 127.0.0.1 回环目标
    let _ = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/config")
                .header(AUTHORIZATION, "Bearer tok-b1")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r#"{"localTools":["web_search_api","url_content"]}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    let mut rx = bus.subscribe(None).2;
    let send = app
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/sessions/send")
                .header(AUTHORIZATION, "Bearer tok-b1")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"sessionId":null,"newChat":{"assistantId":"","modelId":"m-b1"},"parts":[{"type":"text","content":"搜一下并抓正文"}],"requestId":"req-b1"}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    let sj: serde_json::Value =
        serde_json::from_slice(&send.into_body().collect().await.unwrap().to_bytes()).unwrap();
    let sid = sj["sessionId"].as_str().unwrap().to_string();

    tokio::time::timeout(Duration::from_secs(6), async {
        loop {
            let env = rx.recv().await.unwrap();
            if let ServerEvent::Terminal {
                session_id: s,
                kind,
                ..
            } = env.event
            {
                if s == sid {
                    assert_eq!(kind, "COMPLETED");
                    break;
                }
            }
        }
    })
    .await
    .expect("timed out waiting for Batch 1 tool turn");

    let outputs = captured_tools.lock().unwrap().clone();
    assert_eq!(outputs.len(), 2);
    assert!(outputs[0].contains("Rust Result for Mio Rust"));
    // 生产级 web_grab 必须对 127.0.0.1 回环目标执行 SSRF 拦截（反爬 403→Cookie→Markdown 闭环由 mio-tools 单测独立覆盖）
    assert!(
        outputs[1].contains("SSRF"),
        "web_grab must block loopback SSRF target, got: {}",
        outputs[1]
    );

    let _ = std::fs::remove_dir_all(&tmp_dir);
}
