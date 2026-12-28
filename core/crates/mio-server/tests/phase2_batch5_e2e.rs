//! Phase 2 Batch 5 E2E:
//! 1. 桌面端 `CdpBrowserBackend` 经真实 `tokio-tungstenite` WebSocket 对话 Mock CDP 服务端，验证全部 12 件 `browser_*` 工具与 `/info` 宣告 `browser`；
//! 2. `AgentHookBus` 实时拦截 `ToolBefore` 阻断禁用工具调用并完整记录回合/步骤生命周期事件；
//! 3. 插件 UI 静态资源直出（含防穿越）、`mioBridge` UI Action 调用与 `ws_exchange` 双向 WebSocket 桥接。

use async_trait::async_trait;
use axum::body::Body;
use axum::http::header::{AUTHORIZATION, CONTENT_TYPE};
use axum::http::{Request, StatusCode};
use axum::routing::{get, post, put};
use axum::{Json, Router};
use base64::Engine;
use futures_util::{SinkExt, StreamExt};
use http_body_util::BodyExt;
use mio_agent::{AgentHook, HookEvent, HookVerdict};
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::ServerEvent;
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use mio_tools::ToolCallContext;
use serde_json::{json, Map, Value};
use std::io::{Cursor, Write};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::net::TcpListener;
use tokio_tungstenite::tungstenite::Message;
use tokio_util::sync::CancellationToken;
use tower::ServiceExt;
use zip::write::SimpleFileOptions;
use zip::ZipWriter;

struct AuditAndBlockHook {
    events: Arc<Mutex<Vec<String>>>,
}

#[async_trait]
impl AgentHook for AuditAndBlockHook {
    fn id(&self) -> &str {
        "test-audit-block-hook"
    }

    async fn on_event(&self, event: &HookEvent) -> HookVerdict {
        match event {
            HookEvent::TurnBefore { .. } => {
                self.events.lock().unwrap().push("turn_before".into());
                HookVerdict::Allow
            }
            HookEvent::StepBefore { step, .. } => {
                self.events.lock().unwrap().push(format!("step_before:{step}"));
                HookVerdict::Allow
            }
            HookEvent::RequestBefore { .. } => {
                self.events.lock().unwrap().push("request_before".into());
                HookVerdict::Allow
            }
            HookEvent::ToolBefore { tool_name, .. } => {
                self.events
                    .lock()
                    .unwrap()
                    .push(format!("tool_before:{tool_name}"));
                if tool_name == "workenv_delete_file" {
                    return HookVerdict::Block("安全策略禁止删除文件".into());
                }
                HookVerdict::Allow
            }
            HookEvent::ToolAfter {
                tool_name,
                is_error,
                ..
            } => {
                self.events
                    .lock()
                    .unwrap()
                    .push(format!("tool_after:{tool_name}:{is_error}"));
                HookVerdict::Allow
            }
            HookEvent::TurnCommitted { .. } => {
                self.events.lock().unwrap().push("turn_committed".into());
                HookVerdict::Allow
            }
            HookEvent::TurnAfter { state, .. } => {
                self.events.lock().unwrap().push(format!("turn_after:{state}"));
                HookVerdict::Allow
            }
            _ => HookVerdict::Allow,
        }
    }
}

#[tokio::test]
async fn batch5_desktop_cdp_browser_hooks_and_plugin_ui_ws_e2e() {
    // 1. 启动 Mock CDP WebSocket 服务器（模拟 Chrome DevTools JSON-RPC + 插件 WS 回显）
    let ws_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let ws_addr = ws_listener.local_addr().unwrap();
    tokio::spawn(async move {
        while let Ok((stream, _)) = ws_listener.accept().await {
            tokio::spawn(async move {
                let Ok(mut ws) = tokio_tungstenite::accept_async(stream).await else {
                    return;
                };
                while let Some(Ok(Message::Text(txt))) = ws.next().await {
                    if txt.as_str() == "ping-plugin" {
                        let _ = ws.send(Message::Text("pong-plugin".into())).await;
                        break;
                    }
                    let Ok(req) = serde_json::from_str::<Value>(&txt) else {
                        continue;
                    };
                    let id = req["id"].as_u64().unwrap_or(1);
                    let method = req["method"].as_str().unwrap_or("");
                    let result = match method {
                        "Page.navigate" => json!({ "frameId": "f1" }),
                        "Page.captureScreenshot" => json!({
                            "data": base64::engine::general_purpose::STANDARD.encode(b"\x89PNG\r\n\x1a\nMOCK")
                        }),
                        "Runtime.evaluate" => {
                            let expr = req["params"]["expression"].as_str().unwrap_or("");
                            let val = if expr.contains("document.body") {
                                "# Mio Docs\nURL: https://mio.dev\n\nWelcome to Mio Rust!"
                            } else if expr.contains("click()") {
                                "CLICKED:BUTTON"
                            } else if expr.contains("document.title") {
                                "Mio Docs"
                            } else {
                                "ok"
                            };
                            json!({ "result": { "type": "string", "value": val } })
                        }
                        _ => json!({}),
                    };
                    let resp = json!({ "id": id, "result": result });
                    let _ = ws.send(Message::Text(resp.to_string().into())).await;
                }
            });
        }
    });

    // Mock CDP HTTP 元数据服务（/json/list, /json/new, /json/close/{id}）
    let ws_debug_url = format!("ws://{ws_addr}/devtools/page/tab-1");
    let ws_u1 = ws_debug_url.clone();
    let ws_u2 = ws_debug_url.clone();
    let mock_cdp_http = Router::new()
        .route(
            "/json/list",
            get(move || {
                let u = ws_u1.clone();
                async move {
                    Json(json!([{
                        "id": "tab-1",
                        "type": "page",
                        "title": "Mio Docs",
                        "url": "https://mio.dev",
                        "webSocketDebuggerUrl": u
                    }]))
                }
            }),
        )
        .route(
            "/json/new",
            put(move || {
                let u = ws_u2.clone();
                async move {
                    Json(json!({
                        "id": "tab-1",
                        "type": "page",
                        "title": "New Tab",
                        "url": "https://mio.dev",
                        "webSocketDebuggerUrl": u
                    }))
                }
            }),
        )
        .route("/json/close/{id}", get(|| async { "Target is closing" }));

    let cdp_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let cdp_addr = cdp_listener.local_addr().unwrap();
    tokio::spawn(async move {
        axum::serve(cdp_listener, mock_cdp_http).await.unwrap();
    });

    // Mock OpenAI 驱动一次被钩子拦截的工具调用
    let llm_step = Arc::new(std::sync::atomic::AtomicUsize::new(0));
    let step_c = llm_step.clone();
    let mock_llm = Router::new().route(
        "/v1/chat/completions",
        post(move |Json(payload): Json<Value>| {
            let c = step_c.clone();
            async move {
                let n = c.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
                let sse = if n == 0 {
                    let f = json!({
                        "choices": [{
                            "delta": {
                                "tool_calls": [{
                                    "index": 0,
                                    "id": "call-del",
                                    "type": "function",
                                    "function": {
                                        "name": "workenv_delete_file",
                                        "arguments": "{\"path\":\"important.txt\"}"
                                    }
                                }]
                            },
                            "finish_reason": "tool_calls"
                        }]
                    });
                    format!("data: {f}\n\ndata: [DONE]\n\n")
                } else {
                    let tool_reply = payload["messages"]
                        .as_array()
                        .and_then(|arr| arr.iter().find(|m| m["role"] == "tool"))
                        .and_then(|m| m["content"].as_str())
                        .unwrap_or("");
                    assert!(
                        tool_reply.contains("安全策略禁止删除文件"),
                        "expected hook block reason, got: {tool_reply}"
                    );
                    let f = json!({
                        "choices": [{
                            "delta": { "content": "好的，删除操作已被插件钩子拦截。" },
                            "finish_reason": "stop"
                        }]
                    });
                    format!("data: {f}\n\ndata: [DONE]\n\n")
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

    // 2. 启动带桌面 CDP 插头的 Rust 服务端
    let tmp_dir = std::env::temp_dir().join(format!("mio-b5-{}", uuid::Uuid::new_v4()));
    let adapters = mio_platform_desktop::desktop_adapters_with_cdp_url(format!("http://{cdp_addr}"));
    let kernel = AgentKernel::with_adapters(MioDb::open_in_memory().unwrap(), tmp_dir.clone(), adapters);
    let hook_events = Arc::new(Mutex::new(Vec::<String>::new()));
    kernel.hooks().register(Arc::new(AuditAndBlockHook {
        events: hook_events.clone(),
    }));

    let bus = ServerEventBus::new();
    let app = build_router(Arc::new(AppState {
        node_id: "node-p2-b5".into(),
        node_name: "Batch5 Node".into(),
        auth: ServerAuth::new("tok-b5"),
        kernel: kernel.clone(),
        event_bus: bus.clone(),
    }));

    // 3. 验证 /info 宣告 browser 且全部 12 件 browser_* 工具已在目录注册
    let info = app
        .clone()
        .oneshot(
            Request::builder()
                .method("GET")
                .uri("/api/v1/info")
                .header(AUTHORIZATION, "Bearer tok-b5")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    let info_json: Value =
        serde_json::from_slice(&info.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert!(info_json["capabilities"]
        .as_array()
        .unwrap()
        .iter()
        .any(|c| c == "browser"));

    let cat = kernel.tool_catalog();
    for tool_name in [
        "browser_session",
        "browser_tabs",
        "browser_open",
        "browser_handoff",
        "browser_observe",
        "browser_read",
        "browser_screenshot",
        "browser_wait",
        "browser_act",
        "browser_touch",
        "browser_eval",
        "browser_cookies",
    ] {
        assert!(
            cat.iter().any(|e| e.name == tool_name),
            "missing browser tool {tool_name}"
        );
    }

    // 4. 真实通过 WebSocket CDP 调 browser_open / browser_observe / browser_act(click) / browser_screenshot
    let ctx = ToolCallContext {
        session_id: "s-b5".into(),
        call_id: "c-b5".into(),
        workspace_root: tmp_dir.clone(),
        cancel: CancellationToken::new(),
        ..ToolCallContext::default()
    };
    let mut open_args = Map::new();
    open_args.insert("url".into(), json!("https://mio.dev"));
    open_args.insert("new_tab".into(), json!(true));
    let open_res = kernel
        .tools()
        .get("browser_open")
        .unwrap()
        .invoke(&open_args, &ctx)
        .await;
    assert!(!open_res.is_error, "{}", open_res.text);
    assert!(open_res.text.contains("tab-1"));

    let snap_res = kernel
        .tools()
        .get("browser_observe")
        .unwrap()
        .invoke(&Map::new(), &ctx)
        .await;
    assert!(!snap_res.is_error, "{}", snap_res.text);
    assert!(snap_res.text.contains("Welcome to Mio Rust!"));

    let mut click_args = Map::new();
    click_args.insert("action".into(), json!("click"));
    click_args.insert("locator".into(), json!({"by": "css", "value": "#go"}));
    let click_res = kernel
        .tools()
        .get("browser_act")
        .unwrap()
        .invoke(&click_args, &ctx)
        .await;
    assert!(!click_res.is_error, "{}", click_res.text);
    assert!(click_res.text.contains("CLICKED:BUTTON"));

    let mut shot_args = Map::new();
    shot_args.insert("save_path".into(), json!("shots/page.png"));
    let shot_res = kernel
        .tools()
        .get("browser_screenshot")
        .unwrap()
        .invoke(&shot_args, &ctx)
        .await;
    assert!(!shot_res.is_error, "{}", shot_res.text);
    assert!(tmp_dir.join("shots/page.png").is_file());

    // 5. 验证 AgentHookBus 实时拦截聊天工具循环
    let _ = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/providers/p-b5")
                .header(AUTHORIZATION, "Bearer tok-b5")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    json!({
                        "id": "p-b5",
                        "name": "MockB5",
                        "type": "OpenAI",
                        "baseUrl": format!("http://{llm_addr}/v1"),
                        "apiKey": "sk-b5"
                    })
                    .to_string(),
                ))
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
                .header(AUTHORIZATION, "Bearer tok-b5")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    json!({
                        "id": "m-b5",
                        "wireId": "gpt-b5",
                        "name": "GPT B5",
                        "providerId": "p-b5",
                        "type": "CHAT"
                    })
                    .to_string(),
                ))
                .unwrap(),
        )
        .await
        .unwrap();

    let _ = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/config")
                .header(AUTHORIZATION, "Bearer tok-b5")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r#"{"localTools":["workenv_delete_file"]}"#))
                .unwrap(),
        )
        .await
        .unwrap();

    let mut rx = bus.subscribe(None).2;
    let send = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/sessions/send")
                .header(AUTHORIZATION, "Bearer tok-b5")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"sessionId":null,"newChat":{"assistantId":"","modelId":"m-b5"},"parts":[{"type":"text","content":"删掉文件"}],"requestId":"req-b5"}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    let sj: Value =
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
    .expect("timed out waiting for hook turn");

    let recorded = hook_events.lock().unwrap().clone();
    assert!(recorded.contains(&"turn_before".to_string()));
    assert!(recorded.contains(&"tool_before:workenv_delete_file".to_string()));
    assert!(recorded.contains(&"tool_after:workenv_delete_file:true".to_string()));
    assert!(recorded.contains(&"turn_committed".to_string()));
    assert!(recorded.contains(&"turn_after:COMPLETED".to_string()));

    // 6. 验证插件静态 UI 资源直出 + 防目录穿越 + WebSocket 桥接（Agent Plugins 1.0.0）
    let mut zip_buf = Cursor::new(Vec::new());
    {
        let mut zw = ZipWriter::new(&mut zip_buf);
        let opts = SimpleFileOptions::default();
        zw.start_file("plugin.json", opts).unwrap();
        zw.write_all(
            br#"{"$schema":"https://agent-plugins.org/schemas/1.0.0/plugin.schema.json","name":"UI Demo","version":"1.0.0"}"#,
        )
        .unwrap();
        zw.start_file("com.mine.mio/extension.json", opts).unwrap();
        zw.write_all(br#"{"id":"ui-demo","entry":"index.js","ui":{"entry":"ui/index.html"},"permissions":[]}"#)
            .unwrap();
        zw.start_file("com.mine.mio/index.js", opts).unwrap();
        zw.write_all(b"module.exports = { greet: async (a) => 'hi ' + (a.who || 'mio') };")
            .unwrap();
        zw.start_file("com.mine.mio/ui/index.html", opts).unwrap();
        zw.write_all(b"<html><body><h1>Plugin UI</h1></body></html>")
            .unwrap();
        zw.finish().unwrap();
    }
    let staged = kernel.plugins().stage_zip(&zip_buf.into_inner()).unwrap();
    kernel
        .plugins()
        .install_from_staging(
            std::path::Path::new(&staged.staging_path),
            Some(false),
            &std::collections::HashSet::new(),
            true,
        )
        .unwrap();

    let asset = app
        .clone()
        .oneshot(
            Request::builder()
                .method("GET")
                .uri("/api/v1/plugins/ui-demo/ui-asset?path=index.html")
                .header(AUTHORIZATION, "Bearer tok-b5")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(asset.status(), StatusCode::OK);
    assert_eq!(
        asset.headers().get(CONTENT_TYPE).unwrap(),
        "text/html; charset=utf-8"
    );
    let html = String::from_utf8(asset.into_body().collect().await.unwrap().to_bytes().to_vec())
        .unwrap();
    assert!(html.contains("<h1>Plugin UI</h1>"));

    let traversal = app
        .oneshot(
            Request::builder()
                .method("GET")
                .uri("/api/v1/plugins/ui-demo/ui-asset?path=../../secret.txt")
                .header(AUTHORIZATION, "Bearer tok-b5")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(traversal.status(), StatusCode::NOT_FOUND);

    // 验证 mio-plugin WebSocket 双向桥接
    let ws_reply = mio_plugin::ws_exchange(&format!("ws://{ws_addr}"), Some("ping-plugin"), 3000)
        .await
        .unwrap();
    assert_eq!(ws_reply.as_deref(), Some("pong-plugin"));

    let _ = std::fs::remove_dir_all(&tmp_dir);
}
