use axum::body::Body;
use axum::http::header::{AUTHORIZATION, CONTENT_TYPE, RANGE};
use axum::http::{Request, StatusCode};
use axum::routing::post;
use axum::Router;
use base64::Engine;
use http_body_util::BodyExt;
use mio_db::MioDb;
use mio_kernel::{AgentKernel, CronExpr};
use mio_model::{PluginManifest, PluginToolSpec};
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use std::io::{Cursor, Write};
use std::sync::Arc;
use tokio::net::TcpListener;
use tower::ServiceExt;
use zip::write::SimpleFileOptions;
use zip::ZipWriter;

fn build_test_app(data_dir: std::path::PathBuf) -> Router {
    let bus = ServerEventBus::new();
    let kernel = AgentKernel::with_data_dir(MioDb::open_in_memory().unwrap(), data_dir);
    let state = Arc::new(AppState {
        node_id: "node-s7".to_string(),
        node_name: "Step7 Node".to_string(),
        auth: ServerAuth::new("tok-s7"),
        kernel,
        event_bus: bus,
    });
    build_router(state)
}

#[tokio::test]
async fn step7_subagent_automation_plugin_media_range_and_encrypted_backup_e2e() {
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
    let app = build_test_app(tmp_dir.clone());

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

    // 2. 子代理派发（requireResult = true）+ 检查点落盘校验
    let dispatch = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/subagents/dispatch")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(format!(
                    r#"{{"parentSessionId":"{parent_id}","title":"巡检子代理","prompt":"巡检状态","requireResult":true}}"#
                )))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(dispatch.status(), StatusCode::OK);
    let sub_json: serde_json::Value =
        serde_json::from_slice(&dispatch.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(sub_json["status"], "COMPLETED");
    assert_eq!(sub_json["resultSummary"], "子代理完成汇报：全部正常");

    let cps = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/checkpoints")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    let cp_list: serde_json::Value =
        serde_json::from_slice(&cps.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert!(!cp_list.as_array().unwrap().is_empty());

    // 3. Cron 解析 + 自动化任务创建与手动触发
    let expr = CronExpr::parse("*/15 * * * *").unwrap();
    assert!(expr.next_match_ms(1_700_000_000_000).unwrap() > 1_700_000_000_000);

    let create_auto = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/automations")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"id":"auto-1","name":"每15分钟巡检","enabled":true,"triggerKind":"CRON","cronExpr":"*/15 * * * *","prompt":"汇报系统健康","modelId":"m-s7"}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(create_auto.status(), StatusCode::CREATED);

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

    // 4. 插件三档围栏 + Node --permission 沙箱真执行
    let manifest = PluginManifest {
        id: "e2e.hello".into(),
        name: "E2E Hello".into(),
        version: "1.0.0".into(),
        description: "Says hello".into(),
        entry: "main.js".into(),
        permissions: vec!["shell".into()],
        tools: vec![PluginToolSpec {
            name: "e2e_greet".into(),
            description: "Greet user".into(),
            input_schema: serde_json::json!({"type": "object"}),
            handler: "greet".into(),
        }],
        hooks: vec![],
    };
    let mut zip_buf = Cursor::new(Vec::new());
    {
        let mut zw = ZipWriter::new(&mut zip_buf);
        let opts = SimpleFileOptions::default();
        zw.start_file("manifest.json", opts).unwrap();
        zw.write_all(&serde_json::to_vec(&manifest).unwrap())
            .unwrap();
        zw.start_file("main.js", opts).unwrap();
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

    // 确认后安装并通过 Node 沙箱执行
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

    let invoke = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/plugins/e2e.hello/invoke/greet")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r#"{"who":"Mio-Rust"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(invoke.status(), StatusCode::OK);
    let inv_json: serde_json::Value =
        serde_json::from_slice(&invoke.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(inv_json["value"], "Hello, Mio-Rust");

    // 5. 媒体上传 + 签名直链免 Bearer + HTTP 206 Partial Content Range
    let media_b64 = base64::engine::general_purpose::STANDARD.encode(b"0123456789ABCDEF");
    let up = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/media/upload")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(format!(
                    r#"{{"name":"clip.bin","mime":"application/octet-stream","base64":"{media_b64}"}}"#
                )))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(up.status(), StatusCode::CREATED);
    let up_json: serde_json::Value =
        serde_json::from_slice(&up.into_body().collect().await.unwrap().to_bytes()).unwrap();
    let signed_path = up_json["signedPath"].as_str().unwrap();

    // 不带 Authorization 头，仅凭 HMAC 签名 URL 请求 Range: bytes=2-6
    let partial = app
        .clone()
        .oneshot(
            Request::builder()
                .uri(signed_path)
                .header(RANGE, "bytes=2-6")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(partial.status(), StatusCode::PARTIAL_CONTENT);
    let range_bytes = partial.into_body().collect().await.unwrap().to_bytes();
    assert_eq!(&range_bytes[..], b"23456");

    // 6. AES-256-GCM 加密 .mcb 导出 → 错密码被拒 → 正确密码还原
    let exported = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/backup/export")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r#"{"password":"my-vault-password"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(exported.status(), StatusCode::OK);
    let mcb_bytes = exported.into_body().collect().await.unwrap().to_bytes();
    assert!(mcb_bytes.starts_with(b"MCB1"));

    let mcb_b64 = base64::engine::general_purpose::STANDARD.encode(&mcb_bytes);
    let bad_restore = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/backup/restore")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(format!(
                    r#"{{"base64":"{mcb_b64}","password":"wrong"}}"#
                )))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(bad_restore.status(), StatusCode::BAD_REQUEST);

    let ok_restore = app
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/backup/restore")
                .header(AUTHORIZATION, "Bearer tok-s7")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(format!(
                    r#"{{"base64":"{mcb_b64}","password":"my-vault-password"}}"#
                )))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(ok_restore.status(), StatusCode::OK);
    let res_json: serde_json::Value =
        serde_json::from_slice(&ok_restore.into_body().collect().await.unwrap().to_bytes())
            .unwrap();
    assert_eq!(res_json["ok"], true);
    assert!(res_json["restoredFiles"].as_u64().unwrap() >= 2);

    let _ = std::fs::remove_dir_all(&tmp_dir);
}
