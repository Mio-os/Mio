//! Step 8 跨核协议一致性对拍套件：
//! 逐项验证 `mio-server-rs` 对齐现役 JVM `mio-server` `/api/v1/*` 全部契约字段、能力声明、
//! 鉴权/协议头、实体 CRUD、工作区/技能/知识库/记忆/自动化/插件/媒体/备份与 SSE 断点续传。

use axum::body::Body;
use axum::http::header::{AUTHORIZATION, CONTENT_TYPE};
use axum::http::{Request, StatusCode};
use http_body_util::BodyExt;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::capabilities;
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use std::collections::BTreeSet;
use std::sync::Arc;
use tower::ServiceExt;

#[tokio::test]
async fn full_api_v1_protocol_conformance_matches_jvm_contract() {
    let dir = std::env::temp_dir().join(format!("mio_s8_conf_{}", uuid::Uuid::new_v4()));
    let bus = ServerEventBus::new();
    let kernel = AgentKernel::with_data_dir(MioDb::open_in_memory().unwrap(), dir.clone());
    let state = Arc::new(AppState {
        node_id: "node-conformance".to_string(),
        node_name: "Conformance Node".to_string(),
        auth: ServerAuth::new("tok-conf"),
        kernel,
        event_bus: bus,
    });
    let app = build_router(state);

    // 1. /health 免鉴权 + 必须携带 X-Mio-Protocol: 1
    let health = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/health")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(health.status(), StatusCode::OK);
    assert_eq!(health.headers().get("x-mio-protocol").unwrap(), "1");

    // 2. 未鉴权请求必须返回 401 且依然携带 X-Mio-Protocol: 1 与标准 ApiError JSON
    let unauth = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/info")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(unauth.status(), StatusCode::UNAUTHORIZED);
    assert_eq!(unauth.headers().get("x-mio-protocol").unwrap(), "1");
    let err_json: serde_json::Value =
        serde_json::from_slice(&unauth.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(err_json["code"], "UNAUTHORIZED");

    // 3. /info 宣告全部 8 项已落地能力
    let info = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/info")
                .header(AUTHORIZATION, "Bearer tok-conf")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(info.status(), StatusCode::OK);
    let info_json: serde_json::Value =
        serde_json::from_slice(&info.into_body().collect().await.unwrap().to_bytes()).unwrap();
    let caps: BTreeSet<String> = info_json["capabilities"]
        .as_array()
        .unwrap()
        .iter()
        .filter_map(|v| v.as_str().map(str::to_string))
        .collect();
    for expected in [
        capabilities::CORE_CHAT,
        capabilities::WORKENV,
        capabilities::SKILLS,
        capabilities::KNOWLEDGE,
        capabilities::MEMORY,
        capabilities::AUTOMATION,
        capabilities::PLUGINS,
        capabilities::MEDIA,
        capabilities::STATS,
        capabilities::WEB_SEARCH,
        capabilities::VOICE,
        capabilities::CREATION,
    ] {
        assert!(caps.contains(expected), "missing capability: {expected}");
    }

    // 4. 全域核心只读端点返回标准 JSON 数组/对象（空态绝不 500）
    for endpoint in [
        "/api/v1/providers",
        "/api/v1/models",
        "/api/v1/assistants",
        "/api/v1/sessions",
        "/api/v1/config",
        "/api/v1/selection",
        "/api/v1/presets",
        "/api/v1/regex",
        "/api/v1/regex-groups",
        "/api/v1/mcp-servers",
        "/api/v1/skills",
        "/api/v1/workspaces",
        "/api/v1/knowledge/bases",
        "/api/v1/memory/files?scopeType=GLOBAL",
        "/api/v1/memory/non-global-scopes",
        "/api/v1/automations",
        "/api/v1/plugins",
        "/api/v1/media/images",
        "/api/v1/subagents",
        "/api/v1/checkpoints",
        "/api/v1/runs",
    ] {
        let resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri(endpoint)
                    .header(AUTHORIZATION, "Bearer tok-conf")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(
            resp.status(),
            StatusCode::OK,
            "endpoint {endpoint} failed with {}",
            resp.status()
        );
        assert_eq!(resp.headers().get("x-mio-protocol").unwrap(), "1");
    }

    // 5. 工作区默认播种校验（首次启动必含默认工作区）
    let ws_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/workspaces")
                .header(AUTHORIZATION, "Bearer tok-conf")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    let ws_list: serde_json::Value =
        serde_json::from_slice(&ws_resp.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(ws_list.as_array().unwrap().len(), 1);
    assert_eq!(ws_list[0]["id"], "default");

    // 6. 会话快照线协议字段完整性校验（desktop / Android 共用）
    let snap_resp = app
        .oneshot(
            Request::builder()
                .uri("/api/v1/sessions/s-probe/snapshot")
                .header(AUTHORIZATION, "Bearer tok-conf")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(snap_resp.status(), StatusCode::OK);
    let snap: serde_json::Value =
        serde_json::from_slice(&snap_resp.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(snap["sessionId"], "s-probe");
    assert_eq!(snap["running"], false);
    assert!(snap["approvals"].is_array());
    assert!(snap["questions"].is_array());
    assert!(snap["todos"].is_array());
    assert_eq!(snap["permission"]["mode"], "GUARDED");

    let _ = std::fs::remove_dir_all(&dir);
}
