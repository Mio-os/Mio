//! 媒体画廊创作隔离（`creation` + `POST /api/v1/media/creations`）与 Cloudflare R2 配置（`/api/v1/media/settings*`）端到端测试。

use axum::body::Body;
use axum::extract::Query;
use axum::http::{Method, Request, StatusCode};
use axum::routing::{get, put};
use axum::Router;
use base64::Engine;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use tokio::net::TcpListener;
use tower::ServiceExt;

const SAMPLE_PNG: &[u8] = &[
    0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, b'I', b'H', b'D',
    b'R', 0x00, 0x00, 0x00, 0x10, 0x00, 0x00, 0x00, 0x10,
];

async fn api_json(app: &Router, method: Method, uri: &str, body: Option<Value>) -> (StatusCode, Value) {
    let req_body = body.map(|v| Body::from(v.to_string())).unwrap_or_else(Body::empty);
    let req = Request::builder()
        .method(method)
        .uri(uri)
        .header("authorization", "Bearer tok-r2")
        .header("content-type", "application/json")
        .body(req_body)
        .unwrap();
    let resp = app.clone().oneshot(req).await.unwrap();
    let status = resp.status();
    let bytes = axum::body::to_bytes(resp.into_body(), 2 * 1024 * 1024).await.unwrap();
    let parsed = serde_json::from_slice(&bytes).unwrap_or(Value::Null);
    (status, parsed)
}

async fn spawn_mock_r2() -> (String, Arc<Mutex<Vec<(String, String)>>>) {
    let log = Arc::new(Mutex::new(Vec::<(String, String)>::new()));
    let log_get = log.clone();
    let log_put = log.clone();
    let app = Router::new()
        .route(
            "/mio-media",
            get(move |Query(q): Query<HashMap<String, String>>| {
                let lg = log_get.clone();
                async move {
                    let alg = q.get("X-Amz-Algorithm").cloned().unwrap_or_default();
                    let sig = q.get("X-Amz-Signature").cloned().unwrap_or_default();
                    lg.lock().unwrap().push(("GET".into(), format!("{alg}:{sig}")));
                    if alg == "AWS4-HMAC-SHA256" && sig.len() == 64 {
                        StatusCode::OK
                    } else {
                        StatusCode::FORBIDDEN
                    }
                }
            }),
        )
        .route(
            "/mio-media/{*key}",
            put(move |Query(q): Query<HashMap<String, String>>| {
                let lp = log_put.clone();
                async move {
                    let sig = q.get("X-Amz-Signature").cloned().unwrap_or_default();
                    lp.lock().unwrap().push(("PUT".into(), sig.clone()));
                    if sig.len() == 64 {
                        StatusCode::OK
                    } else {
                        StatusCode::FORBIDDEN
                    }
                }
            }),
        );
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    (format!("http://{addr}"), log)
}

#[tokio::test]
async fn media_creation_isolation_and_r2_settings_e2e() {
    let (mock_r2_origin, r2_log) = spawn_mock_r2().await;
    let tmp_dir = std::env::temp_dir().join(format!("mio_media_r2_{}", uuid::Uuid::new_v4()));
    let db = MioDb::open(tmp_dir.join("databases").join("mio.db")).unwrap();
    let kernel = AgentKernel::with_data_dir(db, tmp_dir.clone());
    kernel.r2_media().set_test_override_origin(Some(mock_r2_origin));

    let state = Arc::new(AppState {
        node_id: "node-m".into(),
        node_name: "MediaR2".into(),
        auth: ServerAuth::new("tok-r2"),
        kernel: kernel.clone(),
        event_bus: ServerEventBus::new(),
    });
    let app = build_router(state);

    // 1. 聊天附件上传（无 creation）vs 创作发布（带 creation）严格隔离
    let chat_b64 = base64::engine::general_purpose::STANDARD.encode(SAMPLE_PNG);
    let (st, chat_up) = api_json(
        &app,
        Method::POST,
        "/api/v1/media/upload",
        Some(json!({"name":"chat.png","mime":"image/png","base64":chat_b64})),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let chat_ref = chat_up["reference"].as_str().unwrap().to_string();

    let mut creation_bytes = SAMPLE_PNG.to_vec();
    creation_bytes.extend_from_slice(b"CREATION_ARTWORK_1");
    let creation_b64 = base64::engine::general_purpose::STANDARD.encode(&creation_bytes);
    let (st, cre_up) = api_json(
        &app,
        Method::POST,
        "/api/v1/media/creations",
        Some(json!({
            "base64": creation_b64,
            "mime": "image/png",
            "source": {
                "mode": "SIMPLE",
                "bindingId": "img-model-1",
                "origin": "LIBRARY",
                "prompt": "星空下的机械猫"
            }
        })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let cre_ref = cre_up["reference"].as_str().unwrap().to_string();

    let (st, images) = api_json(&app, Method::GET, "/api/v1/media/images", None).await;
    assert_eq!(st, StatusCode::OK);
    let arr = images.as_array().unwrap();
    let chat_item = arr.iter().find(|i| i["reference"] == chat_ref).unwrap();
    let cre_item = arr.iter().find(|i| i["reference"] == cre_ref).unwrap();
    assert!(chat_item.get("creation").is_none() || chat_item["creation"].is_null());
    assert_eq!(cre_item["creation"]["mode"], "SIMPLE");
    assert_eq!(cre_item["creation"]["origin"], "LIBRARY");
    assert_eq!(cre_item["creation"]["prompt"], "星空下的机械猫");

    // 2. R2 初始未连接：开启云端输出必须被拒
    let (st, init_cfg) = api_json(&app, Method::GET, "/api/v1/media/settings", None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(init_cfg["connected"], false);
    assert_eq!(init_cfg["cloudOutput"], false);

    let (st, _) = api_json(
        &app,
        Method::PATCH,
        "/api/v1/media/settings/cloud-output",
        Some(json!({"enabled": true})),
    )
    .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    // 3. 连接 R2（自动去末尾 /<桶名> + S3v4 实时校验 + 密文落盘 + 响应无明文 Secret）
    let (st, connected) = api_json(
        &app,
        Method::PUT,
        "/api/v1/media/settings/r2",
        Some(json!({
            "endpoint": "0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com/mio-media",
            "bucket": "mio-media",
            "accessKey": "AKIA_TEST_KEY",
            "secret": "SUPER_SECRET_R2_VALUE"
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK, "connect failed: {connected}");
    assert_eq!(connected["connected"], true);
    assert_eq!(connected["r2Bucket"], "mio-media");
    assert_eq!(
        connected["r2Endpoint"],
        "https://0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com"
    );
    let raw_file = std::fs::read_to_string(tmp_dir.join("media").join("r2_settings.json")).unwrap();
    assert!(!raw_file.contains("SUPER_SECRET_R2_VALUE"), "secret leaked in plaintext!");
    assert!(raw_file.contains("enc:v1:"), "secret must be encrypted with enc:v1:");

    // 4. 测试连接 & 开启云端输出 & 再次发布创作自动上云
    let (st, test_res) = api_json(&app, Method::POST, "/api/v1/media/settings/test", None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(test_res["ok"], true);

    let (st, cloud_on) = api_json(
        &app,
        Method::PATCH,
        "/api/v1/media/settings/cloud-output",
        Some(json!({"enabled": true})),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(cloud_on["cloudOutput"], true);

    let mut cloud_art = SAMPLE_PNG.to_vec();
    cloud_art.extend_from_slice(b"CLOUD_ARTWORK_2");
    let (st, cloud_up) = api_json(
        &app,
        Method::POST,
        "/api/v1/media/creations",
        Some(json!({
            "base64": base64::engine::general_purpose::STANDARD.encode(&cloud_art),
            "mime": "image/png",
            "source": {
                "mode": "ADVANCED",
                "bindingId": "comfy-1",
                "origin": "TOOLCALL",
                "prompt": "赛博云端作品"
            }
        })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let cloud_ref = cloud_up["reference"].as_str().unwrap();
    let (st, info) = api_json(
        &app,
        Method::GET,
        &format!("/api/v1/media/images/info?ref={cloud_ref}"),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(info["hasCloudObject"], true);
    assert_eq!(info["description"], "赛博云端作品");

    let calls = r2_log.lock().unwrap();
    assert!(calls.iter().any(|(m, _)| m == "GET"));
    assert!(calls.iter().any(|(m, _)| m == "PUT"));

    let _ = std::fs::remove_dir_all(&tmp_dir);
}
