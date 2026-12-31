//! 全量新库 E2E 套件 4（44 个端点）：
//! `creation.rs` (33) + `mcp_runtime.rs` (11)
//! 挂载真实本地 Mock 多模态（ASR/TTS/Gemini/Image/ComfyUI/Video）与 Mock MCP + OAuth 2.1 服务，
//! 在 100% 空白新库上全量验证语音、生图、ComfyUI、视频任务、MCP Streamable HTTP、OAuth 2.1 PKCE 与网络抓包。

mod common;

use axum::extract::Path as AxPath;
use axum::http::{Method, StatusCode};
use axum::routing::{get, post};
use axum::{Json, Router};
use common::{tiny_png_b64, tiny_png_bytes, FreshServer};
use serde_json::{json, Value};
use std::time::Duration;
use tokio::net::TcpListener;

const SAMPLE_MP4_BYTES: &[u8] = b"\x00\x00\x00\x14ftypisom\x00\x00\x02\x00isom";

async fn spawn_mock_creation_server() -> String {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let base = format!("http://{addr}");
    let base_for_video = base.clone();

    let app = Router::new()
        .route(
            "/v1/audio/transcriptions",
            post(|| async { Json(json!({ "text": "transcribed hello" })) }),
        )
        .route(
            "/v1/audio/speech",
            post(|| async { ([(axum::http::header::CONTENT_TYPE, "audio/mpeg")], b"FAKE_AUDIO_BYTES".to_vec()) }),
        )
        .route(
            "/v1beta/voices",
            get(|| async {
                Json(json!({
                    "voices": [{ "name": "voices/v1", "displayName": "Mio Voice", "type": "replicated" }]
                }))
            })
            .post(|| async {
                Json(json!({ "name": "voices/v-cloned", "displayName": "Cloned" }))
            }),
        )
        .route(
            "/v1/images/generations",
            post(|| async { Json(json!({ "data": [{ "b64_json": tiny_png_b64() }] })) }),
        )
        .route(
            "/object_info",
            get(|| async { Json(json!({ "KSampler": {}, "SaveImage": {} })) }),
        )
        .route(
            "/prompt",
            post(|| async { Json(json!({ "prompt_id": "comfy-job-1" })) }),
        )
        .route(
            "/history/{pid}",
            get(|AxPath(pid): AxPath<String>| async move {
                Json(json!({
                    pid: {
                        "status": { "status_str": "success" },
                        "outputs": {
                            "9": { "images": [{ "filename": "out 1.png", "subfolder": "", "type": "output" }] }
                        }
                    }
                }))
            }),
        )
        .route(
            "/view",
            get(|| async { ([(axum::http::header::CONTENT_TYPE, "image/png")], tiny_png_bytes()) }),
        )
        .route(
            "/v1/videos/generations",
            post(move || {
                let b = base_for_video.clone();
                async move {
                    Json(json!({
                        "id": "vid-remote-1",
                        "status": "completed",
                        "video_url": format!("{b}/dl/sample.mp4")
                    }))
                }
            }),
        )
        .route(
            "/dl/sample.mp4",
            get(|| async {
                (
                    [(axum::http::header::CONTENT_TYPE, "video/mp4")],
                    SAMPLE_MP4_BYTES.to_vec(),
                )
            }),
        );

    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    base
}

async fn spawn_mock_mcp_oauth_server() -> String {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let base = format!("http://{addr}");
    let b1 = base.clone();
    let b2 = base.clone();

    let app = Router::new()
        .route(
            "/.well-known/oauth-protected-resource",
            get(move || {
                let origin = b1.clone();
                async move {
                    Json(json!({
                        "resource": format!("{origin}/mcp"),
                        "authorization_servers": [origin],
                        "scopes_supported": ["mcp:read"]
                    }))
                }
            }),
        )
        .route(
            "/.well-known/oauth-authorization-server",
            get(move || {
                let origin = b2.clone();
                async move {
                    Json(json!({
                        "authorization_endpoint": format!("{origin}/oauth/authorize"),
                        "token_endpoint": format!("{origin}/oauth/token"),
                        "registration_endpoint": format!("{origin}/oauth/register")
                    }))
                }
            }),
        )
        .route(
            "/oauth/register",
            post(|| async { Json(json!({ "client_id": "dyn-client-1" })) }),
        )
        .route(
            "/oauth/token",
            post(|| async {
                Json(json!({
                    "access_token": "tok-mcp-fresh",
                    "token_type": "Bearer",
                    "expires_in": 3600,
                    "refresh_token": "rt-mcp-1"
                }))
            }),
        )
        .route(
            "/mcp",
            post(|Json(req): Json<Value>| async move {
                let id = req.get("id").cloned().unwrap_or(json!(1));
                let method = req.get("method").and_then(Value::as_str).unwrap_or("");
                let result = match method {
                    "initialize" => json!({
                        "protocolVersion": "2025-03-26",
                        "capabilities": {},
                        "serverInfo": { "name": "mock-mcp", "version": "1.0" }
                    }),
                    "tools/list" => json!({
                        "tools": [{
                            "name": "mock_ping",
                            "description": "Ping mock MCP",
                            "inputSchema": { "type": "object", "properties": {} }
                        }]
                    }),
                    "resources/read" => json!({
                        "contents": [{ "uri": "ui://demo/index.html", "mimeType": "text/html", "text": "<h1>Hi</h1>" }]
                    }),
                    "tools/call" => json!({
                        "content": [{ "type": "text", "text": "pong!" }],
                        "isError": false
                    }),
                    _ => json!({}),
                };
                // 回归测试：前置一条无 id 的 SSE 通知，验证客户端能跳过通知并精准读取带 id 的 JSON-RPC 响应
                let sse = format!(
                    "data: {{\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\",\"params\":{{}}}}\n\ndata: {}\n\n",
                    json!({ "jsonrpc": "2.0", "id": id, "result": result })
                );
                ([(axum::http::header::CONTENT_TYPE, "text/event-stream")], sse)
            }),
        );

    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    base
}

#[tokio::test]
async fn full_api_creation_voice_and_mcp_runtime_on_fresh_db() {
    let srv = FreshServer::open("cr_mcp");
    let mock_cr = spawn_mock_creation_server().await;
    let mock_mcp = spawn_mock_mcp_oauth_server().await;

    // ── 1. Voice (7 endpoints) ────────────────────────────────────────────────
    let (st, _) = srv
        .put(
            "/api/v1/voice/profiles",
            json!([{ "id": "vp-1", "name": "Voice1", "apiKey": "sk-v1" }]),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, vps) = srv.get("/api/v1/voice/profiles").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(vps.as_array().unwrap().len(), 1);

    let mock_provider = json!({
        "id": "p-voice",
        "name": "MockVoice",
        "type": "OpenAI",
        "baseUrl": format!("{mock_cr}/v1"),
        "apiKey": "sk-voice",
        "enabled": true
    });
    let wav_b64 = base64::Engine::encode(&base64::engine::general_purpose::STANDARD, b"RIFFDATA");
    let (st, asr) = srv
        .post(
            "/api/v1/voice/asr/transcribe",
            json!({
                "provider": mock_provider,
                "modelName": "whisper-1",
                "audioBase64": wav_b64,
                "fileName": "clip.wav"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(asr["value"], "transcribed hello");

    let (st, tts_b) = srv
        .send_raw(
            Method::POST,
            "/api/v1/voice/tts/synthesize",
            Some(json!({
                "provider": mock_provider,
                "modelName": "tts-1",
                "voice": "alloy",
                "text": "hello",
                "responseFormat": "mp3"
            })),
            &[],
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(tts_b, b"FAKE_AUDIO_BYTES");

    let (st, pcm_b) = srv
        .send_raw(
            Method::POST,
            "/api/v1/voice/tts/stream-pcm",
            Some(json!({
                "provider": mock_provider,
                "modelName": "tts-1",
                "voice": "alloy",
                "text": "hello"
            })),
            &[],
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(pcm_b, b"FAKE_AUDIO_BYTES");

    let (st, gv) = srv
        .post(
            "/api/v1/voice/gemini/list",
            json!({ "profile": { "baseUrl": mock_cr, "apiKey": "gm-key" } }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(gv.as_array().unwrap()[0]["id"], "voices/v1");

    let (st, gcl) = srv
        .post(
            "/api/v1/voice/gemini/replicate",
            json!({
                "profile": { "baseUrl": mock_cr, "apiKey": "gm-key", "model": "" },
                "name": "Cloned",
                "sampleBase64": wav_b64,
                "consentBase64": wav_b64
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(gcl["id"], "voices/v-cloned");

    // ── 2. Image Profiles + Simple/Advanced Gen (6 endpoints) ────────────────
    let (st, _) = srv
        .put(
            "/api/v1/creation/image-profiles",
            json!({
                "profile": {
                    "id": "shared-id-1",
                    "name": "ImgProf",
                    "baseUrl": format!("{mock_cr}/v1"),
                    "wireId": "gpt-image-1"
                },
                "apiKey": "sk-img"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, ips) = srv.get("/api/v1/creation/image-profiles").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(ips.as_array().unwrap().len(), 1);
    let (st, ipa) = srv.get("/api/v1/creation/image-profiles/shared-id-1/access").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(ipa["apiKey"], "sk-img");

    let (st, simg) = srv
        .send_raw(
            Method::POST,
            "/api/v1/creation/image/simple",
            Some(json!({
                "provider": mock_provider,
                "modelName": "gpt-image-1",
                "prompt": "cute cat"
            })),
            &[],
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(simg, tiny_png_bytes());

    let (st, aimg) = srv
        .send_raw(
            Method::POST,
            "/api/v1/creation/image/advanced",
            Some(json!({
                "profile": { "baseUrl": "", "endpoint": format!("{mock_cr}/v1"), "wireId": "", "model": "gpt-image-1" },
                "apiKey": "sk-img",
                "prompt": "starry night",
                "aspectRatio": "16:9"
            })),
            &[],
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(aimg, tiny_png_bytes());

    // ── 3. ComfyUI Definitions / Verify / Jobs (6 endpoints) ─────────────────
    let (st, defs) = srv
        .post("/api/v1/creation/comfy/definitions", json!({ "base": mock_cr, "key": "" }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(defs.get("KSampler").is_some());

    // 回归校验：空工作流必须校验失败
    let (st, _) = srv
        .post("/api/v1/creation/comfy/verify", json!({ "base": mock_cr, "key": "", "graph": {} }))
        .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    let ok_graph = json!({ "1": { "class_type": "KSampler" }, "2": { "class_type": "SaveImage" } });
    let (st, ver_ok) = srv
        .post("/api/v1/creation/comfy/verify", json!({ "base": mock_cr, "key": "", "graph": ok_graph }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(ver_ok["value"].as_str().unwrap().contains("校验通过"));

    let (st, cjob) = srv
        .post(
            "/api/v1/creation/comfy/jobs/submit",
            json!({
                "owner": "user-1",
                "source": { "baseUrl": mock_cr, "workflow": ok_graph },
                "operation": "txt2img",
                "args": { "prompt": "forest" }
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let cid = cjob["id"].as_str().unwrap().to_string();
    let (st, _) = srv
        .post_empty(&format!("/api/v1/creation/comfy/jobs/{cid}/resume?owner=user-1"))
        .await;
    assert_eq!(st, StatusCode::OK);
    // 等待 ComfyUI worker 拉取含空格文件名 `out 1.png`（验证 URL 编码修复！）并完成
    for _ in 0..40 {
        let (_, cur) = srv.get(&format!("/api/v1/creation/comfy/jobs/{cid}?owner=user-1")).await;
        if cur["state"] == "完成" {
            assert!(cur["image"].is_string());
            break;
        }
        tokio::time::sleep(Duration::from_millis(80)).await;
    }
    let (st, cjobs) = srv.get("/api/v1/creation/comfy/jobs").await;
    assert_eq!(st, StatusCode::OK);
    assert!(!cjobs.as_array().unwrap().is_empty());

    // ── 4. Video Profiles (4) + Video Tasks (10) ─────────────────────────────
    let (st, _) = srv
        .put(
            "/api/v1/creation/video-profiles",
            json!({
                "profile": {
                    "id": "vid-prof-1",
                    "name": "SoraMock",
                    "baseUrl": format!("{mock_cr}/v1"),
                    "wireId": "sora-2",
                    "workflow": { "1": { "class_type": "KSampler" } }
                },
                "apiKey": "sk-vid"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    // 验证 delete_image_profile 只删 kind='IMAGE' 不误删 VIDEO 配置
    let (st, _) = srv.delete("/api/v1/creation/image-profiles/shared-id-1").await;
    assert_eq!(st, StatusCode::OK);
    let (st, vlist) = srv.get("/api/v1/creation/video-profiles").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(vlist.as_array().unwrap().len(), 1);
    let (st, vaccess) = srv.get("/api/v1/creation/video-profiles/vid-prof-1/access").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(vaccess["apiKey"], "sk-vid");

    let (st, voffer) = srv.get("/api/v1/creation/videos/profiles/vid-prof-1/offer").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(voffer["profileId"], "vid-prof-1");
    let (st, vwf) = srv.get("/api/v1/creation/videos/profiles/vid-prof-1/workflow").await;
    assert_eq!(st, StatusCode::OK);
    assert!(vwf.is_object());

    let (st, vtask) = srv
        .post(
            "/api/v1/creation/videos/submit",
            json!({ "owner": "u1", "profileId": "vid-prof-1", "prompt": "ocean waves" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let vid = vtask["id"].as_str().unwrap().to_string();

    for _ in 0..40 {
        let (_, cur) = srv.get(&format!("/api/v1/creation/videos/{vid}")).await;
        if cur["phase"] == "DONE" {
            break;
        }
        tokio::time::sleep(Duration::from_millis(40)).await;
    }
    let (st, vtasks) = srv.get("/api/v1/creation/videos").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(vtasks.as_array().unwrap().len(), 1);
    let (st, vfound) = srv.get(&format!("/api/v1/creation/videos/{vid}/find?owner=u1")).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(vfound["id"], vid);
    let (st, vbytes) = srv
        .send_raw(Method::GET, &format!("/api/v1/creation/videos/{vid}/file"), None, &[])
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(vbytes, SAMPLE_MP4_BYTES);

    // 验证视频文件直链 200 OK 与 206 Partial Content 均输出 nosniff + sandbox CSP
    let v_ok_resp = tower::ServiceExt::oneshot(
        srv.app.clone(),
        axum::http::Request::builder()
            .method(Method::GET)
            .uri(format!("/api/v1/creation/videos/{vid}/file"))
            .header(axum::http::header::AUTHORIZATION, format!("Bearer {}", srv.token))
            .body(axum::body::Body::empty())
            .unwrap(),
    )
    .await
    .unwrap();
    assert_eq!(v_ok_resp.status(), StatusCode::OK);
    assert_eq!(
        v_ok_resp
            .headers()
            .get(axum::http::header::X_CONTENT_TYPE_OPTIONS)
            .and_then(|v| v.to_str().ok()),
        Some("nosniff")
    );
    assert_eq!(
        v_ok_resp
            .headers()
            .get(axum::http::header::CONTENT_SECURITY_POLICY)
            .and_then(|v| v.to_str().ok()),
        Some("default-src 'none'; sandbox")
    );

    let v_206_resp = tower::ServiceExt::oneshot(
        srv.app.clone(),
        axum::http::Request::builder()
            .method(Method::GET)
            .uri(format!("/api/v1/creation/videos/{vid}/file"))
            .header(axum::http::header::AUTHORIZATION, format!("Bearer {}", srv.token))
            .header(axum::http::header::RANGE, "bytes=0-3")
            .body(axum::body::Body::empty())
            .unwrap(),
    )
    .await
    .unwrap();
    assert_eq!(v_206_resp.status(), StatusCode::PARTIAL_CONTENT);
    assert_eq!(
        v_206_resp
            .headers()
            .get(axum::http::header::X_CONTENT_TYPE_OPTIONS)
            .and_then(|v| v.to_str().ok()),
        Some("nosniff")
    );
    assert_eq!(
        v_206_resp
            .headers()
            .get(axum::http::header::CONTENT_SECURITY_POLICY)
            .and_then(|v| v.to_str().ok()),
        Some("default-src 'none'; sandbox")
    );
    let (st, _) = srv.post_empty(&format!("/api/v1/creation/videos/{vid}/stop")).await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv.post_empty(&format!("/api/v1/creation/videos/{vid}/resume")).await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv.delete(&format!("/api/v1/creation/videos/{vid}")).await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv.delete("/api/v1/creation/video-profiles/vid-prof-1").await;
    assert_eq!(st, StatusCode::OK);

    // ── 5. mcp_runtime.rs (11 endpoints) ─────────────────────────────────────
    let mcp_srv = json!({
        "id": "mcp-live",
        "name": "MockMCP",
        "transport": "HTTP",
        "url": format!("{mock_mcp}/mcp"),
        "enabled": true
    });
    let (st, _) = srv.put("/api/v1/mcp-servers/mcp-live", mcp_srv.clone()).await;
    assert_eq!(st, StatusCode::OK);

    let (st, mtools) = srv
        .post("/api/v1/mcp-runtime/list-tools", json!({ "server": mcp_srv }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(mtools.as_array().unwrap()[0]["name"], "mock_ping");

    let (st, mchk) = srv
        .post("/api/v1/mcp-runtime/check", json!({ "server": mcp_srv }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(mchk["connectionStates"]["mcp-live"], "Connected");

    let (st, msnap) = srv.get("/api/v1/mcp-runtime/snapshot").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(msnap["cachedToolCounts"]["mcp-live"], 1);

    let (st, mres) = srv
        .post(
            "/api/v1/mcp-runtime/read-resource",
            json!({ "server": mcp_srv, "uri": "ui://demo/index.html" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(mres["html"].as_str().unwrap().contains("Hi"));

    let (st, mcall) = srv
        .post(
            "/api/v1/mcp-runtime/call-app-tool",
            json!({ "server": mcp_srv, "name": "mock_ping", "arguments": {} }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(mcall["result"].to_string().contains("pong!"));

    // refresh-mcp 刷新，随后停用并再次 refresh-mcp 验证已缓存工具被剔除
    let (st, cat1) = srv
        .post("/api/v1/tools/catalog/refresh-mcp", json!({ "ids": [] }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(cat1.as_array().unwrap().iter().any(|t| t["name"] == "mock_ping"));

    let mut disabled_srv = mcp_srv.clone();
    disabled_srv["enabled"] = json!(false);
    let _ = srv.put("/api/v1/mcp-servers/mcp-live", disabled_srv).await;
    let (st, cat2) = srv
        .post("/api/v1/tools/catalog/refresh-mcp", json!({ "ids": [] }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(!cat2.as_array().unwrap().iter().any(|t| t["name"] == "mock_ping"));

    // OAuth 2.1 start + non-oauth URI rejection + real callback + state + clear + invalidate
    let (st, ostart) = srv
        .post("/api/v1/mcp-runtime/oauth/start", json!({ "server": mcp_srv }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let auth_url = ostart["authorizeUrl"].as_str().unwrap().to_string();
    let parsed_auth = reqwest::Url::parse(&auth_url).unwrap();
    let state_param = parsed_auth
        .query_pairs()
        .find(|(k, _)| k == "state")
        .unwrap()
        .1
        .into_owned();

    // 回归校验：非 mio://mcp-oauth URI 必须返回 handled=false
    let (st, not_ours) = srv
        .post(
            "/api/v1/mcp-runtime/oauth/callback",
            json!({ "uri": "https://other.example/cb?code=1" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(not_ours["handled"], false);

    let (st, ocb) = srv
        .post(
            "/api/v1/mcp-runtime/oauth/callback",
            json!({ "uri": format!("mio://mcp-oauth/callback?code=authcode-1&state={state_param}") }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(ocb["handled"], true);
    assert_eq!(ocb["success"], true);

    let (st, ost) = srv.get("/api/v1/mcp-runtime/oauth/state").await;
    assert_eq!(st, StatusCode::OK);
    assert!(ost["authorizedServerIds"]
        .as_array()
        .unwrap()
        .iter()
        .any(|id| id == "mcp-live"));

    let (st, _) = srv.delete("/api/v1/mcp-runtime/oauth/mcp-live").await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv.post_empty("/api/v1/mcp-runtime/invalidate/mcp-live").await;
    assert_eq!(st, StatusCode::OK);

    // 验证多模态与 MCP 外出请求均被 TracedHttpClient 抓包记录
    let (st, nlogs) = srv.get("/api/v1/network-logs").await;
    assert_eq!(st, StatusCode::OK);
    assert!(nlogs.as_array().unwrap().len() >= 8);
}
