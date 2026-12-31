use axum::body::Body;
use axum::http::header::{AUTHORIZATION, CONTENT_TYPE, ETAG, IF_NONE_MATCH, RANGE};
use axum::http::{Request, StatusCode};
use axum::routing::{get, post};
use axum::Router;
use base64::Engine;
use http_body_util::BodyExt;
use mio_db::MioDb;
use mio_kernel::{AgentKernel, CronExpr};
use mio_model::{
    invalidate_scopes, PluginManifest, PluginToolSpec, ServerEvent, SubagentDispatchDto,
};
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use std::io::{Cursor, Write};
use std::sync::Arc;
use tokio::net::TcpListener;
use tower::ServiceExt;
use zip::write::SimpleFileOptions;
use zip::ZipWriter;

fn build_test_app(data_dir: std::path::PathBuf) -> (Router, AgentKernel) {
    let bus = ServerEventBus::new();
    let kernel = AgentKernel::with_data_dir(MioDb::open_in_memory().unwrap(), data_dir);
    let state = Arc::new(AppState {
        node_id: "node-s7".to_string(),
        node_name: "Step7 Node".to_string(),
        auth: ServerAuth::new("tok-s7"),
        kernel: kernel.clone(),
        event_bus: bus,
    });
    (build_router(state), kernel)
}

#[tokio::test]
async fn step7_subagent_automation_plugin_media_range_and_standard_zip_backup_e2e() {
    // 1. Mock OpenAI 供子代理和自动化任务执行
    let mock_llm = Router::new().route(
        "/chat/completions",
        post(|| async {
            let sse = concat!(
                "data: {\"choices\":[{\"delta\":{\"content\":\"子代理完成汇报：全部正常\"},\"finish_reason\":\"stop\"}]}\n\n",
                "data: [DONE]\n\n"
            );
            axum::response::Response::builder()
                .status(StatusCode::OK)
                .header(CONTENT_TYPE, "text/event-stream")
                .body(Body::from(sse))
                .unwrap()
        }),
    );
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let llm_addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        axum::serve(listener, mock_llm).await.unwrap();
    });

    let tmp_dir = std::env::temp_dir().join(format!("mio_s7_e2e_{}", uuid::Uuid::new_v4()));
    let (app, kernel) = build_test_app(tmp_dir.clone());

    // 注册 Provider + Model + 主会话
    let _ = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/providers/p-s7")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(format!(
                    r#"{{"id":"p-s7","name":"MockS7","type":"OpenAI","baseUrl":"http://{llm_addr}","apiKey":"sk-s7"}}"#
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
                .header(AUTHORIZATION, "Bearer tok-s7")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"id":"m-s7","wireId":"gpt-s7","name":"GPT S7","providerId":"p-s7","type":"CHAT"}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    let new_parent = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/sessions/new")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r#"{"assistantId":"","modelId":"m-s7"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    let parent_json: serde_json::Value =
        serde_json::from_slice(&new_parent.into_body().collect().await.unwrap().to_bytes())
            .unwrap();
    let parent_id = parent_json["id"].as_str().unwrap().to_string();

    // 2. 子代理内核派发（内部能力，非 HTTP 端点）+ 检查点落盘校验
    let sub_snap = kernel
        .dispatch_subagent(SubagentDispatchDto {
            parent_session_id: parent_id,
            title: "巡检子代理".into(),
            prompt: "巡检状态".into(),
            model_id: None,
            require_result: true,
            permission_mode: None,
            isolation: None,
            max_steps: None,
        })
        .await
        .unwrap();
    assert_eq!(sub_snap.status, mio_model::SubagentStatus::Completed);
    assert_eq!(
        sub_snap.result_summary.as_deref(),
        Some("子代理完成汇报：全部正常")
    );
    assert!(!kernel.trace().checkpoints.list_all().is_empty());

    // 3. Cron 解析 + JVM 标准自动化任务创建与手动触发
    let expr = CronExpr::parse("*/15 * * * *").unwrap();
    assert!(expr.next_match_ms(1_700_000_000_000).unwrap() > 1_700_000_000_000);

    let create_auto = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/automations/create")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"task":{"id":"auto-1","title":"每15分钟巡检","enabled":true,"prompt":"汇报系统健康","modelId":"m-s7","triggers":[{"type":"cron","expression":"*/15 * * * *","zone":"UTC"}]}}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(create_auto.status(), StatusCode::OK);
    let create_auto_json: serde_json::Value =
        serde_json::from_slice(&create_auto.into_body().collect().await.unwrap().to_bytes())
            .unwrap();
    assert_eq!(create_auto_json["value"], "CREATED");

    let trigger_auto = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/automations/auto-1/run")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r#"{"sessionId":""}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(trigger_auto.status(), StatusCode::OK);

    // 4. 插件三档围栏 + Agent Plugins 1.0.0 + QuickJS 沙箱真执行（ui-action）
    let manifest = PluginManifest {
        id: "e2e.hello".into(),
        name: "E2E Hello".into(),
        version: "1.0.0".into(),
        description: "Says hello".into(),
        entry: "com.mine.mio/main.js".into(),
        permissions: vec!["agent.hooks".into()],
        tools: vec![PluginToolSpec {
            name: "e2e_greet".into(),
            description: "Greet user".into(),
            input_schema: serde_json::json!({"type": "object"}),
            handler: "greet".into(),
            ..Default::default()
        }],
        ..Default::default()
    };
    let mut zip_buf = Cursor::new(Vec::new());
    {
        let mut zw = ZipWriter::new(&mut zip_buf);
        let opts = SimpleFileOptions::default();
        zw.start_file("plugin.json", opts).unwrap();
        zw.write_all(
            serde_json::to_vec(&serde_json::json!({
                "$schema": mio_model::AGENT_PLUGINS_SCHEMA_V1,
                "name": manifest.name,
                "version": manifest.version,
                "description": manifest.description
            }))
            .unwrap()
            .as_slice(),
        )
        .unwrap();
        zw.start_file("com.mine.mio/extension.json", opts).unwrap();
        zw.write_all(
            serde_json::to_vec(&serde_json::json!({
                "id": manifest.id,
                "entry": "main.js",
                "permissions": manifest.permissions,
                "tools": manifest.tools
            }))
            .unwrap()
            .as_slice(),
        )
        .unwrap();
        zw.start_file("com.mine.mio/main.js", opts).unwrap();
        zw.write_all(br#"module.exports = { greet: (a) => "Hello, " + a.who };"#)
            .unwrap();
        zw.finish().unwrap();
    }
    let stage = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/plugins/stage-zip")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .body(Body::from(zip_buf.into_inner()))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(stage.status(), StatusCode::OK);
    let staged: serde_json::Value =
        serde_json::from_slice(&stage.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(staged["risk"]["requiresSecondConfirm"], true);
    assert!(staged["manifestJson"].is_string());
    let staging_path = staged["stagingPath"].as_str().unwrap();

    // 未二次确认必被三档围栏拦截
    let blocked = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/plugins/install")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    serde_json::json!({
                        "stagingPath": staging_path,
                        "confirmHighRisk": false,
                        "removeSource": false
                    })
                    .to_string(),
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(blocked.status(), StatusCode::BAD_REQUEST);

    // 确认后安装（返回 JVM 标准 StringValueDto）并通过 ui-action 在 Node 沙箱执行
    let installed = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/plugins/install")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    serde_json::json!({
                        "stagingPath": staging_path,
                        "confirmHighRisk": true,
                        "removeSource": true
                    })
                    .to_string(),
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(installed.status(), StatusCode::OK);
    let inst_json: serde_json::Value =
        serde_json::from_slice(&installed.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert!(inst_json["value"].as_str().unwrap().contains("e2e.hello"));

    let invoke = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/plugins/e2e.hello/ui-action/greet")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r#"{"args":{"who":"Mio-Rust"}}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(invoke.status(), StatusCode::OK);
    let inv_json: serde_json::Value =
        serde_json::from_slice(&invoke.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(inv_json["result"], "Hello, Mio-Rust");

    // 5. 媒体上传 + JVM 两参签名直链免 Bearer + HTTP 206 Partial Content Range + ETag/304
    let media_b64 = base64::engine::general_purpose::STANDARD
        .encode(b"\x89PNG\r\n\x1a\n0123456789ABCDEF");
    let up = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/media/upload")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(format!(
                    r#"{{"name":"clip.png","mime":"image/png","base64":"{media_b64}"}}"#
                )))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(up.status(), StatusCode::CREATED);
    let up_json: serde_json::Value =
        serde_json::from_slice(&up.into_body().collect().await.unwrap().to_bytes()).unwrap();
    let signed_path = up_json["signedPath"].as_str().unwrap();
    assert!(signed_path.contains("ref=") && signed_path.contains("sig=") && !signed_path.contains("exp="));

    // 不带 Authorization 头，仅凭两参 HMAC 签名 URL 请求 Range: bytes=10-14
    let partial = app
        .clone()
        .oneshot(
            Request::builder()
                .uri(signed_path)
                .header(RANGE, "bytes=10-14")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(partial.status(), StatusCode::PARTIAL_CONTENT);
    let etag = partial
        .headers()
        .get(ETAG)
        .unwrap()
        .to_str()
        .unwrap()
        .to_string();
    let range_bytes = partial.into_body().collect().await.unwrap().to_bytes();
    assert_eq!(&range_bytes[..], b"23456");

    // If-None-Match 命中 ETag 返回 304
    let not_mod = app
        .clone()
        .oneshot(
            Request::builder()
                .uri(signed_path)
                .header(IF_NONE_MATCH, &etag)
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(not_mod.status(), StatusCode::NOT_MODIFIED);

    // 6. 纯标准无加密 ZIP v3 备份：estimate → export → inspect → import（彻底告别 .mcb / 密码 / /restore）
    let est = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/backup/estimate")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(est.status(), StatusCode::OK);

    let exported = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/backup/export")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(exported.status(), StatusCode::OK);
    let zip_bytes = exported.into_body().collect().await.unwrap().to_bytes();
    assert!(
        zip_bytes.starts_with(b"PK\x03\x04"),
        "backup export must be pure standard ZIP"
    );

    let inspect = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/backup/inspect")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .body(Body::from(zip_bytes.clone()))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(inspect.status(), StatusCode::OK);
    let inspect_json: serde_json::Value =
        serde_json::from_slice(&inspect.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(inspect_json["formatVersion"], 3);

    // 损坏 ZIP 被 inspect / import 拒绝并返回标准 ApiError JSON
    let bad_inspect = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/backup/inspect")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .body(Body::from(b"not-a-zip".to_vec()))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(bad_inspect.status(), StatusCode::BAD_REQUEST);

    let ok_import = app
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/backup/import")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .body(Body::from(zip_bytes))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(ok_import.status(), StatusCode::OK);
    let res_json: serde_json::Value =
        serde_json::from_slice(&ok_import.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(res_json["type"], "needs_restart");

    let _ = std::fs::remove_dir_all(&tmp_dir);
}

#[tokio::test]
async fn network_capture_records_get_models_and_emits_net_log_invalidate() {
    let mock_upstream = Router::new()
        .route(
            "/v1/models",
            get(|| async {
                (
                    [(CONTENT_TYPE, "application/json")],
                    r#"{"data":[{"id":"gpt-4o-mini"},{"id":"deepseek-chat"}]}"#,
                )
            }),
        )
        .route(
            "/v1beta/models",
            get(|| async {
                (
                    [(CONTENT_TYPE, "application/json")],
                    r#"{"models":[{"name":"models/gemini-2.5-flash","displayName":"Gemini 2.5 Flash","inputTokenLimit":1048576}]}"#,
                )
            }),
        );
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let up_addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        axum::serve(listener, mock_upstream).await.unwrap();
    });

    let tmp_dir = std::env::temp_dir().join(format!("mio_netlog_e2e_{}", uuid::Uuid::new_v4()));
    let (app, kernel) = build_test_app(tmp_dir.clone());
    let mut ev_rx = kernel.subscribe_events();

    // 1. 拉取 OpenAI 兼容远端模型（底层发出 GET /v1/models + Authorization 头）
    let openai_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/providers/remote-models")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    serde_json::json!({
                        "provider": {
                            "id": "p-oa",
                            "name": "MockOpenAI",
                            "type": "OpenAI",
                            "baseUrl": format!("http://{up_addr}/v1"),
                            "apiKey": "sk-secret-key-9876",
                            "enabled": true
                        }
                    })
                    .to_string(),
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(openai_resp.status(), StatusCode::OK);
    let models_json: serde_json::Value = serde_json::from_slice(
        &openai_resp.into_body().collect().await.unwrap().to_bytes(),
    )
    .unwrap();
    assert_eq!(models_json.as_array().unwrap().len(), 2);

    // 2. 拉取 Google 远端模型（底层发出 GET /v1beta/models?key=...）
    let google_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/providers/remote-models")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    serde_json::json!({
                        "provider": {
                            "id": "p-gg",
                            "name": "MockGoogle",
                            "type": "Google",
                            "baseUrl": format!("http://{up_addr}/v1beta"),
                            "apiKey": "AIzaSyMockSecret5678",
                            "enabled": true
                        }
                    })
                    .to_string(),
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(google_resp.status(), StatusCode::OK);

    // 3. 查询 /api/v1/network-logs，验证两条 GET 请求全部入账且凭据脱敏
    let logs_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/network-logs")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(logs_resp.status(), StatusCode::OK);
    let logs: Vec<serde_json::Value> = serde_json::from_slice(
        &logs_resp.into_body().collect().await.unwrap().to_bytes(),
    )
    .unwrap();
    assert_eq!(logs.len(), 2, "both GET /models calls must be captured: {logs:?}");

    // NetworkLogRing push_front：最新在前（Google），次新在后（OpenAI）
    let gg = &logs[0];
    assert_eq!(gg["method"], "GET");
    let gg_url = gg["url"].as_str().unwrap();
    assert!(
        gg_url.ends_with("/v1beta/models")
            && !gg_url.contains("AIzaSyMockSecret")
            && !gg_url.contains("key="),
        "Google API key must be sent in header instead of URL query string: {gg_url}"
    );
    assert_eq!(gg["requestHeaders"]["x-goog-api-key"], "••••5678");
    assert_eq!(gg["responseCode"], 200);
    assert!(gg["requestBodyBytes"].is_null());
    assert!(gg["responseBody"].as_str().unwrap().contains("gemini-2.5-flash"));

    let oa = &logs[1];
    assert_eq!(oa["method"], "GET");
    assert!(oa["url"].as_str().unwrap().ends_with("/v1/models"));
    assert_eq!(oa["requestHeaders"]["authorization"], "Bearer ••••9876");
    assert!(oa["requestBodyBytes"].is_null());
    assert_eq!(oa["responseCode"], 200);
    assert_eq!(oa["responseBodyStatus"], "EOF");
    assert!(oa["responseBody"].as_str().unwrap().contains("gpt-4o-mini"));

    // 4. 验证发出了 SSE net_log 失效通知（让移动端/桌面端抓包页实时刷新）
    let mut saw_net_log_invalidate = false;
    while let Ok(ev) = ev_rx.try_recv() {
        if let ServerEvent::Invalidate { scope, .. } = ev {
            if scope == invalidate_scopes::NET_LOG {
                saw_net_log_invalidate = true;
            }
        }
    }
    assert!(
        saw_net_log_invalidate,
        "recording network logs must emit Invalidate(net_log) so UI refreshes live"
    );

    let _ = std::fs::remove_dir_all(&tmp_dir);
}
