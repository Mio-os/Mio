//! Phase 2 Batch 2 E2E:
//! 1. 远端 `/embeddings` 自动向量化入库 + `stale-count == 0` + 远端 `/rerank` 精排改写命中顺序；
//! 2. 完整 6 件套记忆工具在工具目录就绪；
//! 3. 对话结束后 `MemoryAutoExtractor` 后台静默抽取用户长期偏好并落盘 + 广播 `memory` 失效事件。

use axum::body::Body;
use axum::http::header::{AUTHORIZATION, CONTENT_TYPE};
use axum::http::{Request, StatusCode};
use axum::routing::post;
use axum::{Json, Router};
use base64::Engine;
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
async fn batch2_remote_embeddings_rerank_and_auto_memory_e2e() {
    let embed_calls = Arc::new(AtomicUsize::new(0));
    let rerank_calls = Arc::new(AtomicUsize::new(0));
    let embed_c = embed_calls.clone();
    let rerank_c = rerank_calls.clone();

    let mock_ai = Router::new()
        .route(
            "/v1/embeddings",
            post(move |Json(req): Json<serde_json::Value>| {
                let c = embed_c.clone();
                async move {
                    c.fetch_add(1, Ordering::SeqCst);
                    let inputs = req["input"].as_array().cloned().unwrap_or_default();
                    let data: Vec<serde_json::Value> = inputs
                        .iter()
                        .enumerate()
                        .map(|(i, v)| {
                            let s = v.as_str().unwrap_or("");
                            let vec = if s.contains("Tokio") || s.contains("异步") {
                                vec![0.95, 0.05, 0.0]
                            } else {
                                vec![0.1, 0.9, 0.0]
                            };
                            serde_json::json!({ "index": i, "embedding": vec })
                        })
                        .collect();
                    Json(serde_json::json!({ "data": data }))
                }
            }),
        )
        .route(
            "/v1/rerank",
            post(move |Json(req): Json<serde_json::Value>| {
                let c = rerank_c.clone();
                async move {
                    c.fetch_add(1, Ordering::SeqCst);
                    let docs = req["documents"].as_array().cloned().unwrap_or_default();
                    // 故意给包含 "RerankWinner" 的文档最高分 0.99
                    let mut results: Vec<serde_json::Value> = docs
                        .iter()
                        .enumerate()
                        .map(|(i, d)| {
                            let score = if d.as_str().unwrap_or("").contains("RerankWinner") {
                                0.99
                            } else {
                                0.25
                            };
                            serde_json::json!({ "index": i, "relevance_score": score })
                        })
                        .collect();
                    results.sort_by(|a, b| {
                        b["relevance_score"]
                            .as_f64()
                            .unwrap()
                            .total_cmp(&a["relevance_score"].as_f64().unwrap())
                    });
                    Json(serde_json::json!({ "results": results }))
                }
            }),
        )
        .route(
            "/v1/chat/completions",
            post(|Json(payload): Json<serde_json::Value>| async move {
                let is_extractor = payload["messages"]
                    .as_array()
                    .and_then(|arr| arr.first())
                    .and_then(|m| m["content"].as_str())
                    .map(|s| s.contains("长期记忆整理器"))
                    .unwrap_or(false);

                let content = if is_extractor {
                    r#"{"ops":[{"action":"write","category":"PROFILE","name":"user-pref","content":"用户喜欢 Rust 极简全异步架构。","summary":"记录架构偏好"}]}"#
                } else {
                    "收到！我会按 Rust 极简架构帮你落地。"
                };
                let frame = serde_json::json!({
                    "choices": [{
                        "delta": { "content": content },
                        "finish_reason": "stop"
                    }]
                });
                let sse = format!("data: {frame}\n\ndata: [DONE]\n\n");
                axum::response::Response::builder()
                    .status(StatusCode::OK)
                    .header(CONTENT_TYPE, "text/event-stream")
                    .body(Body::from(sse))
                    .unwrap()
            }),
        );

    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        axum::serve(listener, mock_ai).await.unwrap();
    });

    let tmp_dir = std::env::temp_dir().join(format!("mio-b2-{}", uuid::Uuid::new_v4()));
    let db = MioDb::open_in_memory().unwrap();
    let kernel = AgentKernel::with_adapters(
        db,
        tmp_dir.clone(),
        mio_platform_desktop::desktop_adapters(),
    );
    let bus = ServerEventBus::new();
    let app = build_router(Arc::new(AppState {
        node_id: "node-p2-b2".to_string(),
        node_name: "Batch2 Node".to_string(),
        auth: ServerAuth::new("tok-b2"),
        kernel,
        event_bus: bus.clone(),
    }));

    // 1. 检查 6 件套记忆工具均已在目录注册
    let cat_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .method("GET")
                .uri("/api/v1/tools/catalog")
                .header(AUTHORIZATION, "Bearer tok-b2")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    let catalog: Vec<serde_json::Value> = serde_json::from_slice(
        &cat_resp.into_body().collect().await.unwrap().to_bytes(),
    )
    .unwrap();
    for expected in [
        "memory_list",
        "memory_read",
        "memory_write",
        "memory_replace",
        "memory_append",
        "memory_delete",
    ] {
        assert!(
            catalog.iter().any(|e| e["name"] == expected),
            "missing memory tool {expected}"
        );
    }

    // 2. 注册 Mock Provider 与 Chat/Embedding/Rerank 三类模型
    let p_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/providers/p-b2")
                .header(AUTHORIZATION, "Bearer tok-b2")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    serde_json::json!({
                        "id": "p-b2",
                        "name": "MockAI",
                        "type": "OpenAI",
                        "baseUrl": format!("http://{addr}/v1"),
                        "apiKey": "sk-b2"
                    })
                    .to_string(),
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(p_resp.status(), StatusCode::OK);

    for (id, wire, mtype) in [
        ("m-chat", "gpt-b2", "CHAT"),
        ("m-emb", "text-embedding-3-small", "EMBEDDING"),
        ("m-rerank", "bge-reranker-v2", "RERANK"),
    ] {
        let m_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri("/api/v1/models")
                    .header(AUTHORIZATION, "Bearer tok-b2")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(
                        serde_json::json!({
                            "id": id,
                            "wireId": wire,
                            "name": wire,
                            "providerId": "p-b2",
                            "type": mtype
                        })
                        .to_string(),
                    ))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert!(m_resp.status().is_success(), "model {id} failed: {}", m_resp.status());
    }

    // 3. 创建绑定了 embedding + rerank 模型的知识库，上传两份文档
    let _ = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/knowledge/bases/kb-b2")
                .header(AUTHORIZATION, "Bearer tok-b2")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    serde_json::json!({
                        "id": "kb-b2",
                        "name": "Vector KB",
                        "embeddingModelId": "m-emb",
                        "rerankModelId": "m-rerank",
                        "topK": 2,
                        "threshold": 0.0,
                        "dimensions": 3
                    })
                    .to_string(),
                ))
                .unwrap(),
        )
        .await
        .unwrap();

    for (fname, content) in [
        ("a.md", "Tokio 异步架构是 Rust 并发核心引擎。"),
        ("b.md", "Tokio 异步补充文档 RerankWinner 专门用于验证精排置顶。"),
    ] {
        let b64 = base64::engine::general_purpose::STANDARD.encode(content.as_bytes());
        let up = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri("/api/v1/knowledge/bases/kb-b2/documents")
                    .header(AUTHORIZATION, "Bearer tok-b2")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(
                        serde_json::json!({
                            "fileName": fname,
                            "mime": "text/markdown",
                            "base64": b64
                        })
                        .to_string(),
                    ))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(up.status(), StatusCode::CREATED);
    }

    // 检查陈旧向量数为 0（说明入库即完成向量化）
    let stale_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .method("GET")
                .uri("/api/v1/knowledge/bases/kb-b2/stale-count")
                .header(AUTHORIZATION, "Bearer tok-b2")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    let stale: serde_json::Value = serde_json::from_slice(
        &stale_resp.into_body().collect().await.unwrap().to_bytes(),
    )
    .unwrap();
    assert_eq!(stale["value"], 0);

    // 执行检索：应调用远端 /embeddings + /rerank，并把 RerankWinner 排在第一位
    let search_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/knowledge/bases/kb-b2/search")
                .header(AUTHORIZATION, "Bearer tok-b2")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r#"{"query":"Tokio 异步"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    let sr: serde_json::Value = serde_json::from_slice(
        &search_resp.into_body().collect().await.unwrap().to_bytes(),
    )
    .unwrap();
    assert!(embed_calls.load(Ordering::SeqCst) >= 3);
    assert_eq!(rerank_calls.load(Ordering::SeqCst), 1);
    assert_eq!(sr["hits"][0]["docName"], "b.md");
    assert!((sr["hits"][0]["score"].as_f64().unwrap() - 0.99).abs() < 0.01);

    // 4. 开启全局 memoryAutoExtract，发一轮对话验证后台自动记忆提取
    let cfg_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/config")
                .header(AUTHORIZATION, "Bearer tok-b2")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r#"{"memoryAutoExtract":true}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(cfg_resp.status(), StatusCode::OK);

    let mut rx = bus.subscribe(None).2;
    let send = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/sessions/send")
                .header(AUTHORIZATION, "Bearer tok-b2")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"sessionId":null,"newChat":{"assistantId":"","modelId":"m-chat"},"parts":[{"type":"text","content":"我偏爱 Rust 极简全异步架构"}],"requestId":"req-b2"}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(send.status(), StatusCode::OK);

    // 等待后台自动记忆提取广播 memory invalidate
    tokio::time::timeout(Duration::from_secs(6), async {
        loop {
            let env = rx.recv().await.unwrap();
            if let ServerEvent::Invalidate { scope, .. } = env.event {
                if scope == "memory" {
                    break;
                }
            }
        }
    })
    .await
    .expect("timed out waiting for auto memory extraction invalidate");

    let mem_resp = app
        .oneshot(
            Request::builder()
                .method("GET")
                .uri("/api/v1/memory/files?scopeType=GLOBAL")
                .header(AUTHORIZATION, "Bearer tok-b2")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    let files: Vec<serde_json::Value> = serde_json::from_slice(
        &mem_resp.into_body().collect().await.unwrap().to_bytes(),
    )
    .unwrap();
    assert!(files
        .iter()
        .any(|f| f["name"] == "user-pref" && f["content"].as_str().unwrap().contains("Rust 极简")));

    let _ = std::fs::remove_dir_all(&tmp_dir);
}
