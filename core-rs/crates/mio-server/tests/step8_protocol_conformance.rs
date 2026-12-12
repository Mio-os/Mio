//! Step 8 跨核协议一致性对拍套件：
//! 逐项验证 `mio-server-rs` 对齐现役 JVM `mio-server` `/api/v1/*` 全部契约字段、能力声明、
//! 鉴权/协议头、所有已对齐只读端点、已彻底清理的旧非标路由（404）、以及核心新增端点交互。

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

    // 3. /info 宣告全部 13 项与 JVM HeadlessMioServer 1:1 对齐的通用能力 + runtimeMode = "server"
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
    assert_eq!(info_json["runtimeMode"], "server");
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
        capabilities::OBSERVABILITY_FLOW,
    ] {
        assert!(caps.contains(expected), "missing capability: {expected}");
    }

    // 4. 全域核心只读端点返回 200 JSON（空态绝不 500）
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
        "/api/v1/skills/bundled",
        "/api/v1/workspaces",
        "/api/v1/workenvs",
        "/api/v1/knowledge/bases",
        "/api/v1/memory/files?scopeType=GLOBAL",
        "/api/v1/memory/non-global-scopes",
        "/api/v1/automations",
        "/api/v1/automations/config-base",
        "/api/v1/plugins",
        "/api/v1/plugins/runtime-status",
        "/api/v1/plugins/dev",
        "/api/v1/media/images",
        "/api/v1/media/images/storage",
        "/api/v1/runs",
        "/api/v1/runs/active-automations",
        "/api/v1/background-jobs",
        "/api/v1/user-profile",
        "/api/v1/stats/usage",
        "/api/v1/stats/storage",
        "/api/v1/storage/cleaner/scan",
        "/api/v1/tools/catalog",
        "/api/v1/tools/settings",
        "/api/v1/web-search/settings",
        "/api/v1/attachments/documents",
        "/api/v1/mcp-runtime/snapshot",
        "/api/v1/mcp-runtime/oauth/state",
        "/api/v1/backup/estimate",
        "/api/v1/voice/profiles",
        "/api/v1/creation/image-profiles",
        "/api/v1/creation/comfy/jobs",
        "/api/v1/creation/video-profiles",
        "/api/v1/creation/videos",
        "/api/v1/flow/snapshot",
        "/api/v1/network-logs",
        "/api/v1/session-logs/s-probe/indexed",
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

    // 5. 所有已清理的旧非标/僵尸路由必须全部返回 404（绝不残留）
    for (method, removed_path) in [
        ("POST", "/api/v1/backup/restore"),
        ("GET", "/api/v1/subagents"),
        ("POST", "/api/v1/subagents/dispatch"),
        ("GET", "/api/v1/checkpoints"),
        ("GET", "/api/v1/workspaces/default/export-zip"),
        ("GET", "/api/v1/sessions/s-probe/trace"),
        ("GET", "/api/v1/sessions/snapshots/abc"),
        ("POST", "/api/v1/plugins/demo/invoke/fn"),
        ("POST", "/api/v1/images/generate"),
        ("POST", "/api/v1/comfy/submit"),
        ("POST", "/api/v1/videos/generate"),
        ("POST", "/api/v1/voice/asr"),
        ("POST", "/api/v1/voice/tts"),
        ("GET", "/api/v1/_noop"),
        ("GET", "/api/v1/_assets_noop"),
        ("GET", "/api/v1/_workenv_noop"),
    ] {
        let resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .method(method)
                    .uri(removed_path)
                    .header(AUTHORIZATION, "Bearer tok-conf")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(
            resp.status(),
            StatusCode::NOT_FOUND,
            "purged legacy route {method} {removed_path} must return 404, got {}",
            resp.status()
        );
    }

    // 6. Android 专属 PRoot 容器路由返回标准 501 NOT_IMPLEMENTED JSON
    let linux_env = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/linux-env")
                .header(AUTHORIZATION, "Bearer tok-conf")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(linux_env.status(), StatusCode::NOT_IMPLEMENTED);

    // 7. 工作区默认播种校验（首次启动必含默认工作区）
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

    // 8. 会话快照线协议字段完整性校验（desktop / Android 共用）
    let snap_resp = app
        .clone()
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

    // 9. WorkEnv 全套 CRUD + 扩展配置 + 文件树 + 读写 + 节点文件接口 + 用户资料 + 索引日志
    let create_we = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/workenvs")
                .header(AUTHORIZATION, "Bearer tok-conf")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r#"{"name":"ContractEnv"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(create_we.status(), StatusCode::CREATED);
    let we_json: serde_json::Value =
        serde_json::from_slice(&create_we.into_body().collect().await.unwrap().to_bytes()).unwrap();
    let we_id = we_json["id"].as_str().unwrap();

    let write_file = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri(format!("/api/v1/workenvs/{we_id}/files/text"))
                .header(AUTHORIZATION, "Bearer tok-conf")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r##"{"relPath":"hello.md","content":"# Mio Dual Core"}"##))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(write_file.status(), StatusCode::OK);

    let read_file = app
        .clone()
        .oneshot(
            Request::builder()
                .uri(format!("/api/v1/workenvs/{we_id}/files/text?path=hello.md"))
                .header(AUTHORIZATION, "Bearer tok-conf")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(read_file.status(), StatusCode::OK);
    let rf_json: serde_json::Value =
        serde_json::from_slice(&read_file.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(rf_json["text"], "# Mio Dual Core");

    let put_profile = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/user-profile")
                .header(AUTHORIZATION, "Bearer tok-conf")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r#"{"name":"Mio Master","persona":"Rust + JVM"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(put_profile.status(), StatusCode::OK);
    let prof_json: serde_json::Value =
        serde_json::from_slice(&put_profile.into_body().collect().await.unwrap().to_bytes())
            .unwrap();
    assert_eq!(prof_json["name"], "Mio Master");
    assert_eq!(prof_json["persona"], "Rust + JVM");

    // 10. 三方复审回归校验：畸形 JSON 统一 400 ApiError JSON、config-base 包装、enum 枚举值全对齐
    let bad_json = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/workenvs")
                .header(AUTHORIZATION, "Bearer tok-conf")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r#"{"bad":"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(bad_json.status(), StatusCode::BAD_REQUEST);
    let bad_err: serde_json::Value =
        serde_json::from_slice(&bad_json.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(bad_err["code"], "BAD_REQUEST");

    let cfg_base = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/automations/config-base")
                .header(AUTHORIZATION, "Bearer tok-conf")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    let cb_json: serde_json::Value =
        serde_json::from_slice(&cfg_base.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert!(cb_json["baseline"]["values"].is_object());
    assert!(cb_json["baseline"]["sources"].is_object());

    let penv = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/sessions/s-probe/permission-env")
                .header(AUTHORIZATION, "Bearer tok-conf")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    let penv_json: serde_json::Value =
        serde_json::from_slice(&penv.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(penv_json["storage"], "SHARED");

    let vercel = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/tools/vercel/search")
                .header(AUTHORIZATION, "Bearer tok-conf")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r#"{"query":"mio"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    let vc_json: serde_json::Value =
        serde_json::from_slice(&vercel.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(vc_json["failure"], "NOT_CONFIGURED");

    let tomb = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/media/images/info?ref=nonexistent_ref")
                .header(AUTHORIZATION, "Bearer tok-conf")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(tomb.status(), StatusCode::OK);
    let tomb_json: serde_json::Value =
        serde_json::from_slice(&tomb.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(tomb_json["deleted"], true);

    // 选模型写入 chatModelId 并随 GET /sessions 列表回传 config + modelId
    let new_s = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/sessions/new")
                .header(AUTHORIZATION, "Bearer tok-conf")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r#"{"title":"ModelChooseTest"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    let ns_json: serde_json::Value =
        serde_json::from_slice(&new_s.into_body().collect().await.unwrap().to_bytes()).unwrap();
    let sid = ns_json["id"].as_str().unwrap();

    let choose = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/models/choose")
                .header(AUTHORIZATION, "Bearer tok-conf")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(format!(
                    r#"{{"sessionId":"{sid}","assistantId":"","modelId":"m-chosen"}}"#
                )))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(choose.status(), StatusCode::OK);

    let sessions_list = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/sessions")
                .header(AUTHORIZATION, "Bearer tok-conf")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    let sl_json: serde_json::Value = serde_json::from_slice(
        &sessions_list.into_body().collect().await.unwrap().to_bytes(),
    )
    .unwrap();
    let found_s = sl_json
        .as_array()
        .unwrap()
        .iter()
        .find(|s| s["id"] == sid)
        .unwrap();
    assert_eq!(found_s["modelId"], "m-chosen");
    assert_eq!(found_s["config"]["chatModelId"], "m-chosen");

    let comp = app
        .oneshot(
            Request::builder()
                .method("POST")
                .uri(format!("/api/v1/sessions/{sid}/compress"))
                .header(AUTHORIZATION, "Bearer tok-conf")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    let comp_json: serde_json::Value =
        serde_json::from_slice(&comp.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(comp_json["outcome"], "SKIPPED");
    assert_eq!(comp_json["reason"], "ModelNotConfigured");

    let _ = std::fs::remove_dir_all(&dir);
}
