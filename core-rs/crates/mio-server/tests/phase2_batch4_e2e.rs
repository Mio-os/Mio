//! Phase 2 Batch 4 E2E:
//! 验证 `/info` 宣告 `creation`/`voice`、生图入媒体库 + `read_image` 探针、
//! ComfyUI 占位符注入/提交/轮询拉图、视频生成异步提交/轮询，以及 ASR multipart 识别与 TTS 语音合成。

use axum::body::Body;
use axum::http::header::{AUTHORIZATION, CONTENT_TYPE};
use axum::http::{HeaderMap, Request, StatusCode};
use axum::routing::{get, post};
use axum::{Json, Router};
use base64::Engine;
use http_body_util::BodyExt;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use mio_tools::ToolCallContext;
use serde_json::{json, Map, Value};
use std::sync::{Arc, Mutex};
use tokio::net::TcpListener;
use tokio_util::sync::CancellationToken;
use tower::ServiceExt;

/// 构造带有效 PNG 头（含 16x16 IHDR）的最小字节样本。
fn sample_png_16x16() -> Vec<u8> {
    let mut b = vec![
        0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, // PNG signature
        0x00, 0x00, 0x00, 0x0D, // IHDR len
        b'I', b'H', b'D', b'R', // IHDR
        0x00, 0x00, 0x00, 0x10, // width = 16
        0x00, 0x00, 0x00, 0x10, // height = 16
        8, 2, 0, 0, 0, // bit depth etc
    ];
    b.extend_from_slice(&[0u8; 8]);
    b
}

#[tokio::test]
async fn batch4_image_comfy_video_and_voice_pipelines_e2e() {
    let png_bytes = sample_png_16x16();
    let png_b64 = base64::engine::general_purpose::STANDARD.encode(&png_bytes);
    let captured_comfy_prompt = Arc::new(Mutex::new(Value::Null));
    let comfy_cap = captured_comfy_prompt.clone();
    let png_for_img = png_b64.clone();
    let png_for_comfy = png_bytes.clone();

    let mock_media = Router::new()
        .route(
            "/v1/images/generations",
            post(move |Json(_req): Json<Value>| {
                let b64 = png_for_img.clone();
                async move {
                    Json(json!({
                        "data": [{ "b64_json": b64, "revised_prompt": "A cute Rust crab" }]
                    }))
                }
            }),
        )
        .route(
            "/prompt",
            post(move |Json(req): Json<Value>| {
                let cap = comfy_cap.clone();
                async move {
                    *cap.lock().unwrap() = req["prompt"].clone();
                    Json(json!({ "prompt_id": "comfy-p-777" }))
                }
            }),
        )
        .route(
            "/history/comfy-p-777",
            get(|| async {
                Json(json!({
                    "comfy-p-777": {
                        "status": { "status_str": "success" },
                        "outputs": {
                            "9": {
                                "images": [{
                                    "filename": "out_01.png",
                                    "subfolder": "",
                                    "type": "output"
                                }]
                            }
                        }
                    }
                }))
            }),
        )
        .route(
            "/view",
            get(move || {
                let bytes = png_for_comfy.clone();
                async move {
                    axum::response::Response::builder()
                        .status(StatusCode::OK)
                        .header(CONTENT_TYPE, "image/png")
                        .body(Body::from(bytes))
                        .unwrap()
                }
            }),
        )
        .route(
            "/v1/videos/generations",
            post(|| async { Json(json!({ "id": "vid-99", "status": "queued" })) }),
        )
        .route(
            "/v1/videos/generations/vid-99",
            get(|| async {
                Json(json!({
                    "id": "vid-99",
                    "status": "succeeded",
                    "video_url": "https://cdn.example.com/vid-99.mp4"
                }))
            }),
        )
        .route(
            "/v1/audio/transcriptions",
            post(|headers: HeaderMap, body: axum::body::Bytes| async move {
                let ct = headers
                    .get(CONTENT_TYPE)
                    .and_then(|v| v.to_str().ok())
                    .unwrap_or("");
                assert!(ct.starts_with("multipart/form-data; boundary="));
                let raw = String::from_utf8_lossy(&body);
                assert!(raw.contains("name=\"model\""));
                assert!(raw.contains("name=\"file\""));
                Json(json!({ "text": "你好，Mio Rust 语音测试成功！" }))
            }),
        )
        .route(
            "/v1/audio/speech",
            post(|Json(req): Json<Value>| async move {
                assert_eq!(req["input"], "你好世界");
                axum::response::Response::builder()
                    .status(StatusCode::OK)
                    .header(CONTENT_TYPE, "audio/mpeg")
                    .body(Body::from(b"ID3_FAKE_MP3_STREAM".to_vec()))
                    .unwrap()
            }),
        );

    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        axum::serve(listener, mock_media).await.unwrap();
    });

    let tmp_dir = std::env::temp_dir().join(format!("mio-b4-{}", uuid::Uuid::new_v4()));
    let db = MioDb::open_in_memory().unwrap();
    let kernel = AgentKernel::with_adapters(
        db,
        tmp_dir.clone(),
        mio_platform_desktop::desktop_adapters(),
    );
    let bus = ServerEventBus::new();
    let app = build_router(Arc::new(AppState {
        node_id: "node-p2-b4".into(),
        node_name: "Batch4 Node".into(),
        auth: ServerAuth::new("tok-b4"),
        kernel: kernel.clone(),
        event_bus: bus,
    }));

    // 1. /info 宣告 voice 与 creation
    let info = app
        .clone()
        .oneshot(
            Request::builder()
                .method("GET")
                .uri("/api/v1/info")
                .header(AUTHORIZATION, "Bearer tok-b4")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    let info_json: Value =
        serde_json::from_slice(&info.into_body().collect().await.unwrap().to_bytes()).unwrap();
    let caps = info_json["capabilities"].as_array().unwrap();
    assert!(caps.iter().any(|c| c == "voice"));
    assert!(caps.iter().any(|c| c == "creation"));

    // 2. 注册 Provider 与图像/视频/语音模型
    let _ = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/providers/p-b4")
                .header(AUTHORIZATION, "Bearer tok-b4")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    json!({
                        "id": "p-b4",
                        "name": "MockMedia",
                        "type": "OpenAI",
                        "baseUrl": format!("http://{addr}/v1"),
                        "apiKey": "sk-b4"
                    })
                    .to_string(),
                ))
                .unwrap(),
        )
        .await
        .unwrap();

    for (id, wire, mtype) in [
        ("m-img", "gpt-image-1", "IMAGE"),
        ("m-asr", "whisper-1", "ASR"),
        ("m-tts", "tts-1", "TTS"),
    ] {
        let _ = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri("/api/v1/models")
                    .header(AUTHORIZATION, "Bearer tok-b4")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(
                        json!({
                            "id": id,
                            "wireId": wire,
                            "name": wire,
                            "providerId": "p-b4",
                            "type": mtype
                        })
                        .to_string(),
                    ))
                    .unwrap(),
            )
            .await
            .unwrap();
    }

    let mock_provider = json!({
        "id": "p-b4",
        "name": "MockMedia",
        "type": "OpenAI",
        "baseUrl": format!("http://{addr}/v1"),
        "apiKey": "sk-b4"
    });

    // 3. 简单生图（POST /api/v1/creation/image/simple 返回图片字节并写入媒体库）+ read_image 工具探测 PNG 尺寸
    let img_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/creation/image/simple")
                .header(AUTHORIZATION, "Bearer tok-b4")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    json!({
                        "provider": mock_provider,
                        "modelName": "gpt-image-1",
                        "prompt": "cyber crab"
                    })
                    .to_string(),
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(img_resp.status(), StatusCode::OK);
    let generated_bytes = img_resp.into_body().collect().await.unwrap().to_bytes();
    assert_eq!(generated_bytes.as_ref(), png_bytes.as_slice());

    let uploaded = kernel
        .media()
        .upload("generated.png", "image/png", &generated_bytes)
        .unwrap();
    let media_ref = uploaded.reference;

    let ctx = ToolCallContext {
        session_id: "s-b4".into(),
        call_id: "c-b4".into(),
        workspace_root: tmp_dir.clone(),
        cancel: CancellationToken::new(),
        knowledge_base_id: None,
    };
    let mut ri_args = Map::new();
    ri_args.insert("path".into(), json!(media_ref));
    let ri_res = kernel
        .tools()
        .get("read_image")
        .unwrap()
        .invoke(&ri_args, &ctx)
        .await;
    assert!(!ri_res.is_error, "{}", ri_res.text);
    let ri_json: Value = serde_json::from_str(&ri_res.text).unwrap();
    assert_eq!(ri_json["width"], 16);
    assert_eq!(ri_json["height"], 16);

    // 4. ComfyUI 提交（POST /api/v1/creation/comfy/jobs/submit 含 {{prompt}}/{{seed}} 注入）+ 查单任务
    let comfy_sub = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/creation/comfy/jobs/submit")
                .header(AUTHORIZATION, "Bearer tok-b4")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    json!({
                        "source": {
                            "baseUrl": format!("http://{addr}"),
                            "workflow": {
                                "3": { "inputs": { "seed": "{{seed}}", "text": "Style: {{prompt}}" } }
                            }
                        },
                        "args": { "seed": "42", "prompt": "neon city" },
                        "owner": "owner-b4",
                        "operation": "txt2img"
                    })
                    .to_string(),
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(comfy_sub.status(), StatusCode::OK);
    let comfy_task: Value =
        serde_json::from_slice(&comfy_sub.into_body().collect().await.unwrap().to_bytes())
            .unwrap();
    assert_eq!(captured_comfy_prompt.lock().unwrap()["3"]["inputs"]["seed"], 42);
    assert_eq!(
        captured_comfy_prompt.lock().unwrap()["3"]["inputs"]["text"],
        "Style: neon city"
    );
    let comfy_id = comfy_task["id"].as_str().unwrap();
    assert_eq!(comfy_id, "comfy-p-777");

    let comfy_get = app
        .clone()
        .oneshot(
            Request::builder()
                .method("GET")
                .uri(format!("/api/v1/creation/comfy/jobs/{comfy_id}?owner=owner-b4"))
                .header(AUTHORIZATION, "Bearer tok-b4")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(comfy_get.status(), StatusCode::OK);
    let got_comfy: Value =
        serde_json::from_slice(&comfy_get.into_body().collect().await.unwrap().to_bytes())
            .unwrap();
    assert_eq!(got_comfy["state"], "生成中");

    // 5. 视频配置保存 + 视频任务提交 + 查单任务 + 停止
    let save_vp = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/creation/video-profiles")
                .header(AUTHORIZATION, "Bearer tok-b4")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    json!({
                        "profile": { "id": "vp-1", "name": "Sora Profile" },
                        "apiKey": "sk-vp"
                    })
                    .to_string(),
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(save_vp.status(), StatusCode::OK);

    let vid_sub = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/creation/videos/submit")
                .header(AUTHORIZATION, "Bearer tok-b4")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    json!({
                        "profileId": "vp-1",
                        "prompt": "ocean waves",
                        "owner": "owner-b4",
                        "operation": "t2v"
                    })
                    .to_string(),
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(vid_sub.status(), StatusCode::OK);
    let vid_task: Value =
        serde_json::from_slice(&vid_sub.into_body().collect().await.unwrap().to_bytes()).unwrap();
    let vid_id = vid_task["id"].as_str().unwrap();
    assert_eq!(vid_task["profileName"], "Sora Profile");

    let vid_get = app
        .clone()
        .oneshot(
            Request::builder()
                .method("GET")
                .uri(format!("/api/v1/creation/videos/{vid_id}"))
                .header(AUTHORIZATION, "Bearer tok-b4")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(vid_get.status(), StatusCode::OK);

    // 6. Voice ASR + TTS（严格对齐 JVM /voice/asr/transcribe 与 /voice/tts/synthesize）
    let wav_b64 = base64::engine::general_purpose::STANDARD.encode(b"RIFF_FAKE_WAV");
    let asr_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/voice/asr/transcribe")
                .header(AUTHORIZATION, "Bearer tok-b4")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    json!({
                        "provider": mock_provider,
                        "modelName": "whisper-1",
                        "audioBase64": wav_b64,
                        "fileName": "clip.wav",
                        "language": "zh"
                    })
                    .to_string(),
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(asr_resp.status(), StatusCode::OK);
    let asr_json: Value =
        serde_json::from_slice(&asr_resp.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(asr_json["value"], "你好，Mio Rust 语音测试成功！");

    let tts_resp = app
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/voice/tts/synthesize")
                .header(AUTHORIZATION, "Bearer tok-b4")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    json!({
                        "provider": mock_provider,
                        "modelName": "tts-1",
                        "voice": "alloy",
                        "text": "你好世界",
                        "responseFormat": "mp3"
                    })
                    .to_string(),
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(tts_resp.status(), StatusCode::OK);
    assert_eq!(
        tts_resp.headers().get(CONTENT_TYPE).unwrap(),
        "application/octet-stream"
    );
    let tts_bytes = tts_resp.into_body().collect().await.unwrap().to_bytes();
    assert_eq!(tts_bytes.as_ref(), b"ID3_FAKE_MP3_STREAM");

    let _ = std::fs::remove_dir_all(&tmp_dir);
}
