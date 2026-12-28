//! 第一批端到端验证：
//! 1. 冷启动幂等播种（默认助手 `a1` + 3 套内置预设 + 4 个默认提供商骨架）及删除保护；
//! 2. `GET /api/v1/config/global` 1:1 对齐 JVM `SessionConfig` 全部字段与整数压缩默认；
//! 3. 模型 `thinking` 模板渲染（`medium` 注入、`关闭/null` 摘除）；
//! 4. 模型 `inputModalities` 纯文本图片挡板；
//! 5. `session.config.localTools` 空数组只放常驻工具、勾选 `web` 才直入 `web_search`/`web_grab`；
//! 6. `session.config.knowledgeBaseId` 作为 `search_knowledge` 默认目标知识库。

use axum::body::Body;
use axum::http::{Method, Request, StatusCode};
use axum::routing::post;
use axum::{Json, Router};
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::{
    BUILTIN_PRESET_ID, DEFAULT_ASSISTANT_ID, MEMORY_PRESET_ID, ZCODE_PRESET_ID,
};
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use mio_tools::ToolCallContext;
use serde_json::{json, Map, Value};
use std::sync::{Arc, Mutex};
use tokio::net::TcpListener;
use tokio_util::sync::CancellationToken;
use tower::ServiceExt;

async fn spawn_capturing_mock_llm() -> (String, Arc<Mutex<Vec<Value>>>) {
    let captured = Arc::new(Mutex::new(Vec::<Value>::new()));
    let cap_clone = captured.clone();
    let app = Router::new().route(
        "/v1/chat/completions",
        post(move |Json(body): Json<Value>| {
            let cap = cap_clone.clone();
            async move {
                cap.lock().unwrap().push(body);
                let sse = concat!(
                    "data: {\"choices\":[{\"delta\":{\"content\":\"收到验证\"},\"finish_reason\":null}]}\n\n",
                    "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":4}}\n\n",
                    "data: [DONE]\n\n",
                );
                axum::response::Response::builder()
                    .status(200)
                    .header("content-type", "text/event-stream")
                    .body(Body::from(sse))
                    .unwrap()
            }
        }),
    );
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    (format!("http://{addr}/v1"), captured)
}

async fn api_json(
    app: &Router,
    method: Method,
    uri: &str,
    body: Option<Value>,
) -> (StatusCode, Value) {
    let req_body = match body {
        Some(v) => Body::from(v.to_string()),
        None => Body::empty(),
    };
    let req = Request::builder()
        .method(method)
        .uri(uri)
        .header("authorization", "Bearer tok")
        .header("content-type", "application/json")
        .body(req_body)
        .unwrap();
    let resp = app.clone().oneshot(req).await.unwrap();
    let status = resp.status();
    let bytes = axum::body::to_bytes(resp.into_body(), 2 * 1024 * 1024)
        .await
        .unwrap();
    let parsed = serde_json::from_slice(&bytes).unwrap_or(Value::Null);
    (status, parsed)
}

#[tokio::test]
async fn batch1_seeding_global_config_thinking_modalities_and_tool_filter_e2e() {
    let (mock_base, captured) = spawn_capturing_mock_llm().await;
    let db = MioDb::open_in_memory().unwrap();
    let kernel = AgentKernel::new(db);
    let state = Arc::new(AppState {
        node_id: "node-b1".into(),
        node_name: "Batch1".into(),
        auth: ServerAuth::new("tok"),
        kernel: kernel.clone(),
        event_bus: ServerEventBus::new(),
    });
    let app = build_router(state);

    // 1. 验证冷启动播种：4 提供商 + 默认助手 a1 + 3 套内置预设
    let (st, providers) = api_json(&app, Method::GET, "/api/v1/providers", None).await;
    assert_eq!(st, StatusCode::OK);
    let pids: Vec<&str> = providers
        .as_array()
        .unwrap()
        .iter()
        .filter_map(|p| p["id"].as_str())
        .collect();
    assert!(pids.contains(&"p1") && pids.contains(&"p2") && pids.contains(&"p3") && pids.contains(&"p4"));

    let (st, assistants) = api_json(&app, Method::GET, "/api/v1/assistants", None).await;
    assert_eq!(st, StatusCode::OK);
    assert!(assistants
        .as_array()
        .unwrap()
        .iter()
        .any(|a| a["id"] == DEFAULT_ASSISTANT_ID && a["name"] == "默认助手"));

    let (st, presets) = api_json(&app, Method::GET, "/api/v1/presets", None).await;
    assert_eq!(st, StatusCode::OK);
    let preset_ids: Vec<&str> = presets
        .as_array()
        .unwrap()
        .iter()
        .filter_map(|p| p["id"].as_str())
        .collect();
    assert!(preset_ids.contains(&BUILTIN_PRESET_ID));
    assert!(preset_ids.contains(&ZCODE_PRESET_ID));
    assert!(preset_ids.contains(&MEMORY_PRESET_ID));

    // 删除内置预设被静默保护
    let _ = api_json(
        &app,
        Method::DELETE,
        &format!("/api/v1/presets/{BUILTIN_PRESET_ID}"),
        None,
    )
    .await;
    let (st, still_there) = api_json(
        &app,
        Method::GET,
        &format!("/api/v1/presets/{BUILTIN_PRESET_ID}"),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(still_there["id"], BUILTIN_PRESET_ID);

    // 2. 验证全局默认配置 1:1 对齐 JVM SessionConfig
    let (st, gcfg) = api_json(&app, Method::GET, "/api/v1/config", None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(gcfg["presetId"], BUILTIN_PRESET_ID);
    assert_eq!(gcfg["compressPrecompactPercent"], 50);
    assert_eq!(gcfg["compressTriggerPercent"], 75);
    assert_eq!(gcfg["compressKeepPercent"], 30);
    assert_eq!(gcfg["compressRatio"], 4);
    assert_eq!(gcfg["memoryExtractPresetId"], MEMORY_PRESET_ID);
    assert_eq!(gcfg["regexEnabled"], true);
    assert!(gcfg["localTools"].as_array().unwrap().is_empty());

    // 3. 创建测试提供商与模型（开启思考 medium，关闭 IMAGE 输入模态）
    let (st, _) = api_json(
        &app,
        Method::PUT,
        "/api/v1/providers/p-mock",
        Some(json!({
            "id": "p-mock",
            "name": "Mock",
            "type": "OpenAI",
            "baseUrl": mock_base,
            "apiKey": "sk-mock",
            "path": "/chat/completions",
            "enabled": true
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = api_json(
        &app,
        Method::PUT,
        "/api/v1/models/m-think",
        Some(json!({
            "id": "m-think",
            "wireId": "mock-reasoner",
            "name": "Mock Reasoner",
            "providerId": "p-mock",
            "type": "CHAT",
            "inputModalities": ["TEXT"],
            "outputModalities": ["TEXT"],
            "contextTokens": 64000,
            "thinking": {
                "template": "{\n  \"reasoning_effort\": $think\n}",
                "levels": [
                    { "label": "关闭", "value": "" },
                    { "label": "低", "value": "low" },
                    { "label": "中", "value": "medium" }
                ],
                "selectedIndex": 2
            }
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    // 4. 新建会话（不传 assistantId 且未配默认助手 → 保持空白不偷塞 a1），localTools 默认为空，发送带图片的消息
    let (st, sess) = api_json(
        &app,
        Method::POST,
        "/api/v1/sessions/new",
        Some(json!({ "modelId": "m-think" })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    assert_eq!(sess["assistantId"], "");
    let sid = sess["id"].as_str().unwrap().to_string();

    let mut ev_rx = kernel.subscribe_events();
    let (st, _) = api_json(
        &app,
        Method::POST,
        "/api/v1/sessions/send",
        Some(json!({
            "sessionId": sid,
            "parts": [
                { "type": "text", "content": "你好" },
                { "type": "image", "url": "https://example.com/cat.png" }
            ]
        })),
    )
    .await;
    assert!(st.is_success(), "send turn 1 failed: {st}");
    let wait_done = tokio::time::timeout(std::time::Duration::from_secs(5), async {
        while let Ok(ev) = ev_rx.recv().await {
            if matches!(ev, mio_model::ServerEvent::Terminal { ref session_id, .. } if session_id == &sid) {
                break;
            }
        }
    })
    .await;
    assert!(wait_done.is_ok(), "turn 1 timed out");

    // 核验首轮抓包：reasoning_effort == "medium"，图片已被挡板替换，web_search 未直入 tools
    {
        let caps = captured.lock().unwrap();
        assert_eq!(caps.len(), 1);
        let req1 = &caps[0];
        assert_eq!(req1["reasoning_effort"], "medium");
        let req1_str = req1.to_string();
        assert!(
            req1_str.contains("[图片附件: 当前模型未启用图片输入]"),
            "text-only model must replace image with placeholder"
        );
        assert!(
            !req1_str.contains("https://example.com/cat.png"),
            "text-only model must not receive image_url"
        );
        let tool_names: Vec<&str> = req1
            .get("tools")
            .and_then(|v| v.as_array())
            .map(|a| {
                a.iter()
                    .filter_map(|t| t["function"]["name"].as_str())
                    .collect()
            })
            .unwrap_or_default();
        assert!(
            tool_names.is_empty(),
            "empty localTools must declare 0 tools (1:1 JVM ToolExposure), got: {tool_names:?}"
        );
    }

    // 5. 先配置一条联网搜索服务（动态注册为独立工具 zhipu_search），再勾选 web_search_api + webgrab + search 工具组 + 切换思考为关闭（index=0 → null 摘除键），发第二轮验证
    let (st, _) = api_json(
        &app,
        Method::PUT,
        "/api/v1/web-search/services",
        Some(json!({
            "service": {
                "id": "ws-zhipu",
                "displayName": "智谱搜索",
                "toolName": "zhipu_search",
                "enabled": true,
                "connection": { "engine": "ZHIPU", "apiKey": "sk-zhipu-test", "zhipuEngine": "search_pro" }
            },
            "creating": true
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = api_json(
        &app,
        Method::PUT,
        &format!("/api/v1/sessions/{sid}/config"),
        Some(json!({ "chatModelId": "m-think", "localTools": ["web_search_api", "webgrab", "search"] })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = api_json(
        &app,
        Method::PUT,
        "/api/v1/models/m-think",
        Some(json!({
            "id": "m-think",
            "wireId": "mock-reasoner",
            "name": "Mock Reasoner",
            "providerId": "p-mock",
            "type": "CHAT",
            "inputModalities": ["TEXT", "IMAGE"],
            "outputModalities": ["TEXT"],
            "contextTokens": 64000,
            "thinking": {
                "template": "{\n  \"reasoning_effort\": $think\n}",
                "levels": [
                    { "label": "关闭", "value": "" },
                    { "label": "低", "value": "low" },
                    { "label": "中", "value": "medium" }
                ],
                "selectedIndex": 0
            }
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = api_json(
        &app,
        Method::POST,
        "/api/v1/sessions/send",
        Some(json!({
            "sessionId": sid,
            "parts": [{ "type": "text", "content": "第二轮" }]
        })),
    )
    .await;
    assert!(st.is_success(), "send turn 2 failed: {st}");

    let wait_done2 = tokio::time::timeout(std::time::Duration::from_secs(5), async {
        while let Ok(ev) = ev_rx.recv().await {
            if matches!(ev, mio_model::ServerEvent::Terminal { ref session_id, .. } if session_id == &sid) {
                break;
            }
        }
    })
    .await;
    assert!(wait_done2.is_ok(), "turn 2 timed out");

    {
        let caps = captured.lock().unwrap();
        assert_eq!(caps.len(), 2);
        let req2 = &caps[1];
        assert!(
            req2.get("reasoning_effort").is_none(),
            "level 0 (empty -> null) must strip reasoning_effort key"
        );
        let tool_names: Vec<&str> = req2["tools"]
            .as_array()
            .unwrap()
            .iter()
            .filter_map(|t| t["function"]["name"].as_str())
            .collect();
        assert!(tool_names.contains(&"search_tools"), "checked search group must include search_tools");
        assert!(tool_names.contains(&"zhipu_search"), "checked web_search_api group must include dynamically registered zhipu_search");
        assert!(!tool_names.contains(&"web_search"), "hardcoded static web_search must no longer exist");
        assert!(tool_names.contains(&"url_content"), "checked webgrab group must include url_content");
        assert!(!tool_names.contains(&"memory_read"), "unchecked memory group stays out");
    }

    // 6. 验证 ToolCallContext.knowledge_base_id 定向命中第二个知识库
    let kb1 = mio_model::KnowledgeBase {
        id: "kb-1".into(),
        name: "一号库".into(),
        embedding_model_id: String::new(),
        rerank_model_id: String::new(),
        top_k: 5,
        threshold: 0.0,
        dimensions: None,
        created_at: 1,
    };
    let kb2 = mio_model::KnowledgeBase {
        id: "kb-2".into(),
        name: "二号库".into(),
        embedding_model_id: String::new(),
        rerank_model_id: String::new(),
        top_k: 5,
        threshold: 0.0,
        dimensions: None,
        created_at: 2,
    };
    kernel.knowledge().upsert_base(&kb1).unwrap();
    kernel.knowledge().upsert_base(&kb2).unwrap();
    kernel
        .knowledge()
        .import_document(&kb1.id, "a.md", "text/markdown", "苹果与橘子水果清单".as_bytes())
        .unwrap();
    kernel
        .knowledge()
        .import_document(
            &kb2.id,
            "b.md",
            "text/markdown",
            "量子暗号 ALPHA-9981 专属秘钥".as_bytes(),
        )
        .unwrap();
    let mut args = Map::new();
    args.insert("query".into(), json!("ALPHA-9981"));
    let ctx = ToolCallContext {
        session_id: sid,
        call_id: "c-kb".into(),
        workspace_root: std::env::temp_dir(),
        cancel: CancellationToken::new(),
        knowledge_base_id: Some(kb2.id.clone()),
        ..ToolCallContext::default()
    };
    let res = kernel
        .tools()
        .get("search_knowledge")
        .unwrap()
        .invoke(&args, &ctx)
        .await;
    assert!(!res.is_error);
    assert!(
        res.text.contains("ALPHA-9981"),
        "expected bound kb2 hit, got: {}",
        res.text
    );
}
