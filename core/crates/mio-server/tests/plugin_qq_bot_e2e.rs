//! QQ 官方 Bot 插件（`examples/plugins/qq_bot`）Rust QuickJS + `PluginWebSocketHub` 全链路实跑集成测试。
//! 零宿主 Mock：100% 跑真实 `PluginStore` + `QuickJsPluginRuntime` + `PluginWebSocketHub` +
//! `PluginDaemonRunner` + `UnifiedSignalBridge` + `AgentKernel` + `MioDb` + 真实生产 `main.js`，
//! 仅将 QQ 开放平台 OAuth/REST/Gateway WebSocket/COS 与上游 OpenAI 端点指向本机回环模拟服务器。

mod common;

use axum::body::Bytes;
use axum::extract::{Path, State};
use axum::http::{HeaderMap, StatusCode};
use axum::routing::{get, post, put};
use axum::{Json, Router};
use common::{
    clone_sample_zip_for_loopback, install_plugin_zip, sample_plugin_zip, tiny_png_b64, wait_until,
    FreshServer,
};
use futures_util::{SinkExt, StreamExt};
use serde_json::{json, Value};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::net::TcpListener;
use tokio::sync::mpsc;
use tokio_tungstenite::tungstenite::Message as WsMsg;

#[derive(Default)]
struct MockQqState {
    ws_url: String,
    http_base: String,
    token_hits: usize,
    fail_next_auth_once: bool,
    identifies: Vec<Value>,
    resumes: Vec<Value>,
    heartbeats: usize,
    sent_messages: Vec<(String, String, Value)>,
    upload_prepares: Vec<Value>,
    cos_puts: Vec<(Vec<String>, Vec<u8>)>,
    upload_part_finishes: Vec<Value>,
    file_commits: Vec<Value>,
    active_ws_tx: Option<mpsc::UnboundedSender<String>>,
}

async fn spawn_mock_qq() -> (String, Arc<Mutex<MockQqState>>) {
    let st = Arc::new(Mutex::new(MockQqState::default()));

    // 1. Mock QQ Gateway WebSocket
    let ws_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let ws_addr = ws_listener.local_addr().unwrap();
    let ws_url = format!("ws://{ws_addr}/gateway");
    st.lock().unwrap().ws_url = ws_url.clone();
    let st_ws = Arc::clone(&st);
    tokio::spawn(async move {
        while let Ok((stream, _)) = ws_listener.accept().await {
            let st_conn = Arc::clone(&st_ws);
            tokio::spawn(async move {
                let Ok(mut ws) = tokio_tungstenite::accept_async(stream).await else {
                    return;
                };
                let (out_tx, mut out_rx) = mpsc::unbounded_channel::<String>();
                st_conn.lock().unwrap().active_ws_tx = Some(out_tx);
                let hello = json!({ "op": 10, "d": { "heartbeat_interval": 700 } }).to_string();
                let _ = ws.send(WsMsg::Text(hello.into())).await;

                loop {
                    tokio::select! {
                        maybe_out = out_rx.recv() => {
                            match maybe_out {
                                Some(frame) => {
                                    if ws.send(WsMsg::Text(frame.into())).await.is_err() {
                                        break;
                                    }
                                }
                                None => break,
                            }
                        }
                        maybe_in = ws.next() => {
                            let Some(Ok(msg)) = maybe_in else { break; };
                            let WsMsg::Text(txt) = msg else { continue; };
                            let pkt: Value = serde_json::from_str(&txt).unwrap_or_else(|_| json!({}));
                            match pkt.get("op").and_then(Value::as_i64) {
                                Some(2) => {
                                    st_conn.lock().unwrap().identifies.push(pkt);
                                    let ready = json!({
                                        "op": 0,
                                        "s": 1,
                                        "t": "READY",
                                        "d": { "session_id": "qq-sess-live-1", "user": { "id": "bot-1" } }
                                    })
                                    .to_string();
                                    let _ = ws.send(WsMsg::Text(ready.into())).await;
                                }
                                Some(6) => {
                                    st_conn.lock().unwrap().resumes.push(pkt);
                                    let resumed = json!({
                                        "op": 0,
                                        "s": 20,
                                        "t": "RESUMED",
                                        "d": {}
                                    })
                                    .to_string();
                                    let _ = ws.send(WsMsg::Text(resumed.into())).await;
                                }
                                Some(1) => {
                                    st_conn.lock().unwrap().heartbeats += 1;
                                    let ack = json!({ "op": 11 }).to_string();
                                    let _ = ws.send(WsMsg::Text(ack.into())).await;
                                }
                                _ => {}
                            }
                        }
                    }
                }
            });
        }
    });

    // 2. Mock QQ HTTP OAuth + REST + COS PUT
    async fn token_ep(
        State(st): State<Arc<Mutex<MockQqState>>>,
        Json(body): Json<Value>,
    ) -> (StatusCode, Json<Value>) {
        if body["appId"].as_str() != Some("qq-app-1")
            || body["clientSecret"].as_str() != Some("qq-sec-1")
        {
            return (
                StatusCode::UNAUTHORIZED,
                Json(json!({ "message": "bad credentials" })),
            );
        }
        let mut g = st.lock().unwrap();
        g.token_hits += 1;
        let tok = format!("qq-tok-v{}", g.token_hits);
        (
            StatusCode::OK,
            Json(json!({ "access_token": tok, "expires_in": 7200 })),
        )
    }

    async fn gateway_ep(State(st): State<Arc<Mutex<MockQqState>>>) -> Json<Value> {
        let url = st.lock().unwrap().ws_url.clone();
        Json(json!({ "url": url }))
    }

    async fn send_c2c(
        State(st): State<Arc<Mutex<MockQqState>>>,
        Path(openid): Path<String>,
        Json(body): Json<Value>,
    ) -> (StatusCode, Json<Value>) {
        let mut g = st.lock().unwrap();
        if g.fail_next_auth_once {
            g.fail_next_auth_once = false;
            return (
                StatusCode::UNAUTHORIZED,
                Json(json!({ "code": 11244, "message": "token expired" })),
            );
        }
        g.sent_messages.push(("c2c".into(), openid, body));
        let id = format!("qq-out-{}", g.sent_messages.len());
        (StatusCode::OK, Json(json!({ "id": id })))
    }

    async fn send_group(
        State(st): State<Arc<Mutex<MockQqState>>>,
        Path(openid): Path<String>,
        Json(body): Json<Value>,
    ) -> (StatusCode, Json<Value>) {
        let mut g = st.lock().unwrap();
        g.sent_messages.push(("group".into(), openid, body));
        let id = format!("qq-out-{}", g.sent_messages.len());
        (StatusCode::OK, Json(json!({ "id": id })))
    }

    async fn upload_prepare(
        State(st): State<Arc<Mutex<MockQqState>>>,
        Json(body): Json<Value>,
    ) -> Json<Value> {
        let mut g = st.lock().unwrap();
        g.upload_prepares.push(body);
        let presigned = format!("{}/cos-part/1", g.http_base);
        Json(json!({
            "upload_id": "qq-up-1",
            "parts": [{ "index": 1, "block_size": 4096, "presigned_url": presigned }]
        }))
    }

    async fn cos_put(
        State(st): State<Arc<Mutex<MockQqState>>>,
        headers: HeaderMap,
        body: Bytes,
    ) -> StatusCode {
        let cts: Vec<String> = headers
            .get_all(axum::http::header::CONTENT_TYPE)
            .iter()
            .filter_map(|v| v.to_str().ok().map(ToOwned::to_owned))
            .collect();
        st.lock().unwrap().cos_puts.push((cts, body.to_vec()));
        StatusCode::OK
    }

    async fn upload_part_finish(
        State(st): State<Arc<Mutex<MockQqState>>>,
        Json(body): Json<Value>,
    ) -> Json<Value> {
        st.lock().unwrap().upload_part_finishes.push(body);
        Json(json!({ "ok": true }))
    }

    async fn upload_files(
        State(st): State<Arc<Mutex<MockQqState>>>,
        Json(body): Json<Value>,
    ) -> Json<Value> {
        st.lock().unwrap().file_commits.push(body);
        Json(json!({ "file_info": "QQ_FILE_INFO_CAT_PNG" }))
    }

    async fn attachment_ep(Path(name): Path<String>) -> (StatusCode, Bytes) {
        match name.as_str() {
            "voice.ogg" => (StatusCode::OK, Bytes::from_static(b"OggS\x00\x02qq-voice")),
            "notes.txt" => (
                StatusCode::OK,
                Bytes::from("QQ文档摘录：周四下午两点评审。".as_bytes().to_vec()),
            ),
            _ => (StatusCode::NOT_FOUND, Bytes::new()),
        }
    }

    let app = Router::new()
        .route("/app/getAppAccessToken", post(token_ep))
        .route("/gateway", get(gateway_ep))
        .route("/v2/users/{openid}/messages", post(send_c2c))
        .route("/v2/groups/{openid}/messages", post(send_group))
        .route("/v2/users/{openid}/upload_prepare", post(upload_prepare))
        .route("/v2/groups/{openid}/upload_prepare", post(upload_prepare))
        .route("/v2/users/{openid}/upload_part_finish", post(upload_part_finish))
        .route("/v2/groups/{openid}/upload_part_finish", post(upload_part_finish))
        .route("/v2/users/{openid}/files", post(upload_files))
        .route("/v2/groups/{openid}/files", post(upload_files))
        .route("/cos-part/{idx}", put(cos_put))
        .route("/qq-attachments/{name}", get(attachment_ep))
        .with_state(Arc::clone(&st));

    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let http_base = format!("http://{addr}");
    st.lock().unwrap().http_base = http_base.clone();
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    (http_base, st)
}

async fn spawn_mock_ai() -> String {
    async fn chat_completions(body: String) -> (StatusCode, [(&'static str, &'static str); 1], String) {
        let req: Value = serde_json::from_str(&body).unwrap_or_else(|_| json!({}));
        let model = req.get("model").and_then(Value::as_str).unwrap_or("unknown");
        let msgs = req
            .get("messages")
            .and_then(Value::as_array)
            .cloned()
            .unwrap_or_default();
        let last_user_idx = msgs
            .iter()
            .rposition(|m| m.get("role").and_then(Value::as_str) == Some("user"))
            .unwrap_or(0);
        let has_tool_result = msgs[last_user_idx..]
            .iter()
            .any(|m| m.get("role").and_then(Value::as_str) == Some("tool"));
        let last_user = msgs
            .iter()
            .rev()
            .find(|m| m.get("role").and_then(Value::as_str) == Some("user"))
            .and_then(|m| m.get("content").and_then(Value::as_str))
            .unwrap_or("");

        if last_user.contains("触发QQ报错") {
            return (
                StatusCode::BAD_REQUEST,
                [("content-type", "application/json")],
                json!({ "error": { "message": "mock qq llm 400 failure" } }).to_string(),
            );
        }
        if last_user.contains("画一只猫") && !has_tool_result {
            let chunk = json!({
                "id": "chatcmpl-qq-tool",
                "choices": [{
                    "index": 0,
                    "delta": {
                        "tool_calls": [{
                            "index": 0,
                            "id": "call_qq_cat_1",
                            "type": "function",
                            "function": {
                                "name": "media_generate_image",
                                "arguments": "{\"prompt\":\"orange cat\"}"
                            }
                        }]
                    },
                    "finish_reason": "tool_calls"
                }]
            });
            return (
                StatusCode::OK,
                [("content-type", "text/event-stream")],
                format!("data: {chunk}\n\ndata: [DONE]\n\n"),
            );
        }
        let reply = if has_tool_result && last_user.contains("画一只猫") {
            "QQ猫咪图画好啦！".to_string()
        } else {
            format!("QQ回复[model={model}]: {last_user}")
        };
        let chunk = json!({
            "id": "chatcmpl-qq-ok",
            "choices": [{
                "index": 0,
                "delta": { "content": reply },
                "finish_reason": "stop"
            }]
        });
        (
            StatusCode::OK,
            [("content-type", "text/event-stream")],
            format!("data: {chunk}\n\ndata: [DONE]\n\n"),
        )
    }

    async fn images_gen() -> Json<Value> {
        Json(json!({ "data": [{ "b64_json": tiny_png_b64() }] }))
    }

    async fn audio_asr() -> Json<Value> {
        Json(json!({ "text": "QQ语音转写：明早九点开会" }))
    }

    let app = Router::new()
        .route("/v1/chat/completions", post(chat_completions))
        .route("/v1/images/generations", post(images_gen))
        .route("/v1/audio/transcriptions", post(audio_asr));
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    format!("http://{addr}")
}

#[tokio::test]
async fn qq_bot_unedited_zip_blocks_loopback_ssrf() {
    let srv = FreshServer::open("qq_ssrf");
    let (qq_base, _) = spawn_mock_qq().await;
    let raw_zip = std::fs::read(sample_plugin_zip("qq_bot.zip")).unwrap();
    install_plugin_zip(&srv, raw_zip).await;

    for (k, v) in [
        ("app_id", "qq-app-1"),
        ("app_secret", "qq-sec-1"),
        ("api_base", qq_base.as_str()),
        ("token_url", &format!("{qq_base}/app/getAppAccessToken")),
    ] {
        let _ = srv
            .put(&format!("/api/v1/plugins/qq_bot/config/{k}"), json!({ "value": v }))
            .await;
    }

    let plugins = srv.state.kernel.plugins().list();
    let qq = plugins
        .iter()
        .find(|p| p.manifest.as_ref().map(|m| m.id.as_str()) == Some("qq_bot"))
        .unwrap();
    let mut args = serde_json::Map::new();
    args.insert("target_id".into(), json!("u-1"));
    args.insert("kind".into(), json!("c2c"));
    args.insert("text".into(), json!("ssrf probe"));
    let cfg = serde_json::to_value(srv.state.kernel.plugins().config_values("qq_bot")).unwrap();
    let err = srv
        .state
        .kernel
        .invoke_plugin_handler(
            std::path::Path::new(&qq.dir_path),
            "com.mine.mio/main.js",
            "qq_send_message",
            &args,
            &cfg,
        )
        .await
        .expect_err("unedited wildcard http/ws qq_bot must block loopback SSRF");
    assert!(
        err.contains("SSRF") || err.contains("回环") || err.contains("内网") || err.contains("127.0.0.1"),
        "unexpected error: {err}"
    );
    srv.state.kernel.stop_plugin("qq_bot");
}

#[tokio::test]
async fn qq_bot_full_lifecycle_real_quickjs_e2e() {
    let _ = tracing_subscriber::fmt().with_test_writer().try_init();
    let srv = FreshServer::open("qq_full_e2e");
    let (qq_base, qq_state) = spawn_mock_qq().await;
    let ai_root = spawn_mock_ai().await;
    let ai_v1 = format!("{ai_root}/v1");

    // 1. 配置真实模型、生图模型、助手与 ASR 语音配置
    let db = srv.state.kernel.db().clone();
    let (st, prov_resp) = srv
        .put(
            "/api/v1/providers/p-qq",
            json!({
                "id": "p-qq",
                "name": "Mock QQ OpenAI",
                "type": "OpenAI",
                "baseUrl": ai_v1,
                "apiKey": "sk-mock",
                "enabled": true,
                "kind": "MODEL"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK, "put provider failed: {prov_resp}");
    for (mid, mtype) in [("m-one", "CHAT"), ("m-two", "CHAT"), ("m-img", "IMAGE")] {
        let (mst, mresp) = srv
            .post(
                "/api/v1/models",
                json!({
                    "id": mid,
                    "wireId": mid,
                    "name": mid,
                    "providerId": "p-qq",
                    "providerName": "Mock QQ OpenAI",
                    "modelType": mtype,
                    "contextTokens": 32768
                }),
            )
            .await;
        assert_eq!(mst, StatusCode::OK, "create model {mid} failed: {mresp}");
    }
    let (ast, aresp) = srv
        .put("/api/v1/assistants/asst-qq", json!({ "id": "asst-qq", "name": "QQ 助手" }))
        .await;
    assert_eq!(ast, StatusCode::OK, "put assistant failed: {aresp}");
    let (sst, _) = srv
        .put("/api/v1/selection", json!({ "assistantId": "asst-qq", "modelId": "m-one" }))
        .await;
    assert_eq!(sst, StatusCode::OK);
    let (gst, gresp) = srv
        .put(
            "/api/v1/config",
            json!({
                "chatModelId": "m-one",
                "imageModelId": "m-img",
                "localTools": ["media"],
                "permissionMode": "FULL"
            }),
        )
        .await;
    assert_eq!(gst, StatusCode::OK, "put global config failed: {gresp}");
    db.replace_voice_profiles(&[json!({
        "id": "asr-qq",
        "name": "Mock QQ ASR",
        "kind": "ASR",
        "protocol": "OPENAI_COMPAT",
        "baseUrl": ai_root,
        "path": "/v1/audio/transcriptions",
        "apiKey": "sk-asr",
        "model": "whisper-1",
        "enabled": true
    })])
    .unwrap();

    // 2. 安装官方真实 qq_bot（显式回环白名单）并写入配置，验证 on_start 鉴权 + Gateway Identify + READY
    install_plugin_zip(&srv, clone_sample_zip_for_loopback("qq_bot.zip", 500)).await;
    let token_url = format!("{qq_base}/app/getAppAccessToken");
    for (k, v) in [
        ("app_id", "qq-app-1"),
        ("app_secret", "qq-sec-1"),
        ("assistant_id", "asst-qq"),
        ("api_base", qq_base.as_str()),
        ("token_url", token_url.as_str()),
    ] {
        let (cst, _) = srv
            .put(&format!("/api/v1/plugins/qq_bot/config/{k}"), json!({ "value": v }))
            .await;
        assert_eq!(cst, StatusCode::OK);
    }

    wait_until("QQ WS Hello -> Identify -> READY", Duration::from_secs(10), || {
        let g = qq_state.lock().unwrap();
        let ready_saved = srv
            .state
            .kernel
            .plugin_runtime()
            .kv
            .get("qq_bot", "qq_ws_state_v1")
            .unwrap_or_default()
            .contains("qq-sess-live-1");
        g.token_hits >= 1 && !g.identifies.is_empty() && g.active_ws_tx.is_some() && ready_saved
    })
    .await;

    let push_ws = |frame: Value| {
        let tx = qq_state.lock().unwrap().active_ws_tx.clone().unwrap();
        tx.send(frame.to_string()).unwrap();
    };

    // 3. FRIEND_ADD 与 GROUP_ADD_ROBOT 欢迎语（带 event_id）
    push_ws(json!({
        "op": 0, "s": 2, "id": "evt-friend-1", "t": "FRIEND_ADD",
        "d": { "openid": "user_openid_1" }
    }));
    push_ws(json!({
        "op": 0, "s": 3, "id": "evt-group-1", "t": "GROUP_ADD_ROBOT",
        "d": { "group_openid": "group_openid_1" }
    }));
    wait_until("FRIEND_ADD & GROUP_ADD_ROBOT welcomes sent", Duration::from_secs(8), || {
        let g = qq_state.lock().unwrap();
        g.sent_messages.iter().any(|(k, id, b)| k == "c2c" && id == "user_openid_1" && b["event_id"] == "evt-friend-1")
            && g.sent_messages.iter().any(|(k, id, b)| k == "group" && id == "group_openid_1" && b["event_id"] == "evt-group-1")
    })
    .await;

    // 4. 命令 /id -> /model m-two -> /help
    push_ws(json!({
        "op": 0, "s": 4, "t": "C2C_MESSAGE_CREATE",
        "d": { "id": "msg-cmd-1", "content": "/id", "author": { "user_openid": "user_openid_1" } }
    }));
    push_ws(json!({
        "op": 0, "s": 5, "t": "C2C_MESSAGE_CREATE",
        "d": { "id": "msg-cmd-2", "content": "/model m-two", "author": { "user_openid": "user_openid_1" } }
    }));
    wait_until("QQ commands /id and /model m-two replied", Duration::from_secs(10), || {
        let g = qq_state.lock().unwrap();
        g.sent_messages.iter().any(|(_, _, b)| b["content"].as_str().unwrap_or("").contains("user_openid_1"))
            && g.sent_messages.iter().any(|(_, _, b)| b["content"].as_str().unwrap_or("").contains("已切换当前会话模型"))
    })
    .await;

    // 5. 私聊入站 + 401 AccessToken 自动刷新重试 + msg_id 去重
    qq_state.lock().unwrap().fail_next_auth_once = true;
    let tok_before = qq_state.lock().unwrap().token_hits;
    let c2c_msg = json!({
        "op": 0, "s": 6, "t": "C2C_MESSAGE_CREATE",
        "d": { "id": "msg-chat-1", "content": "你好QQ机器人", "author": { "user_openid": "user_openid_1" } }
    });
    push_ws(c2c_msg.clone());
    push_ws(c2c_msg); // 重复 msg_id 必须去重
    wait_until("C2C reply with 401 token auto-refresh & model m-two", Duration::from_secs(12), || {
        let g = qq_state.lock().unwrap();
        g.token_hits > tok_before
            && g.sent_messages.iter().any(|(k, id, b)| {
                k == "c2c"
                    && id == "user_openid_1"
                    && b["msg_id"].as_str() == Some("msg-chat-1")
                    && b["content"].as_str().unwrap_or("").contains("QQ回复[model=m-two]: 你好QQ机器人")
            })
    })
    .await;
    let dup_count = qq_state
        .lock()
        .unwrap()
        .sent_messages
        .iter()
        .filter(|(_, _, b)| b["msg_id"].as_str() == Some("msg-chat-1"))
        .count();
    assert_eq!(dup_count, 1, "duplicate msg_id must be deduplicated");

    // 6. 语音附件 ASR + 文本附件 + 群 @ 消息
    push_ws(json!({
        "op": 0, "s": 7, "t": "C2C_MESSAGE_CREATE",
        "d": {
            "id": "msg-att-1",
            "content": "听一下并看附件",
            "author": { "user_openid": "user_openid_1" },
            "attachments": [
                { "content_type": "audio/ogg", "filename": "voice.ogg", "url": format!("{qq_base}/qq-attachments/voice.ogg"), "size": 16 },
                { "content_type": "text/plain", "filename": "notes.txt", "url": format!("{qq_base}/qq-attachments/notes.txt"), "size": 45 }
            ]
        }
    }));
    push_ws(json!({
        "op": 0, "s": 8, "t": "GROUP_AT_MESSAGE_CREATE",
        "d": {
            "id": "msg-grp-1",
            "group_openid": "group_openid_1",
            "content": "  群里大家好",
            "author": { "member_openid": "member_1" }
        }
    }));
    wait_until("attachments ASR+text and group @ replied", Duration::from_secs(12), || {
        let g = qq_state.lock().unwrap();
        let got_att = g.sent_messages.iter().any(|(_, _, b)| {
            let txt = b["content"].as_str().unwrap_or("");
            txt.contains("QQ语音转写：明早九点开会") && txt.contains("周四下午两点评审")
        });
        let got_grp = g.sent_messages.iter().any(|(k, id, b)| {
            k == "group"
                && id == "group_openid_1"
                && b["content"].as_str().unwrap_or("").contains("群里大家好")
        });
        got_att && got_grp
    })
    .await;

    // 7. 真实 AI 生图工具 -> output.ready 成品 -> QQ 官方三段分片上传 (upload_prepare -> bodyMedia PUT -> upload_part_finish -> /files -> msg_type=7)
    for s in srv.state.kernel.db().list_sessions(None, None).unwrap() {
        srv.state
            .kernel
            .interactions()
            .set_permission_direct(&s.id, mio_model::SessionPermission::Full);
        srv.state
            .kernel
            .tool_reveal()
            .reveal(&s.id, &["media_generate_image".to_string()]);
    }
    push_ws(json!({
        "op": 0, "s": 9, "t": "C2C_MESSAGE_CREATE",
        "d": { "id": "msg-img-1", "content": "请帮我画一只猫", "author": { "user_openid": "user_openid_1" } }
    }));
    wait_until("QQ chunked media upload + msg_type=7 + text reply", Duration::from_secs(15), || {
        let g = qq_state.lock().unwrap();
        let got_text = g.sent_messages.iter().any(|(_, _, b)| {
            b["content"].as_str().unwrap_or("").contains("QQ猫咪图画好啦")
        });
        let got_media = g.sent_messages.iter().any(|(_, _, b)| {
            b["msg_type"].as_i64() == Some(7)
                && b["media"]["file_info"].as_str() == Some("QQ_FILE_INFO_CAT_PNG")
        });
        got_text && got_media
    })
    .await;
    {
        let g = qq_state.lock().unwrap();
        assert!(!g.upload_prepares.is_empty(), "upload_prepare must be called");
        assert!(!g.upload_part_finishes.is_empty(), "upload_part_finish must be called");
        assert!(!g.file_commits.is_empty(), "/files commit must be called");
        let (cts, bytes) = &g.cos_puts[0];
        assert!(bytes.starts_with(b"\x89PNG"), "COS PUT bodyMedia must upload real PNG bytes");
        assert_eq!(
            cts,
            &vec!["application/octet-stream".to_string()],
            "bodyMedia PUT must preserve exact caller Content-Type without duplicating or overriding it"
        );
    }

    // 8. op=7 重连 -> 自动关闭旧 WS 并发送 op=6 Resume，且 on_poll 定时心跳 op=1 正常发出
    push_ws(json!({ "op": 7 }));
    wait_until("op=7 reconnect sends op=6 Resume & heartbeat op=1", Duration::from_secs(10), || {
        let g = qq_state.lock().unwrap();
        let resumed = g.resumes.iter().any(|r| r["d"]["session_id"].as_str() == Some("qq-sess-live-1"));
        resumed && g.heartbeats >= 1
    })
    .await;

    // 9. 上游失败 -> turn.error 推送错误提示
    push_ws(json!({
        "op": 0, "s": 21, "t": "C2C_MESSAGE_CREATE",
        "d": { "id": "msg-err-1", "content": "触发QQ报错", "author": { "user_openid": "user_openid_1" } }
    }));
    wait_until("turn.error delivered to QQ", Duration::from_secs(12), || {
        let g = qq_state.lock().unwrap();
        g.sent_messages
            .iter()
            .any(|(_, _, b)| b["content"].as_str().unwrap_or("").contains("回复失败"))
    })
    .await;

    // 10. 主动插件工具 qq_list_targets / qq_send_message + FRIEND_DEL / session.deleted 路由清理
    let plugins = srv.state.kernel.plugins().list();
    let qq_plugin = plugins
        .iter()
        .find(|p| p.manifest.as_ref().map(|m| m.id.as_str()) == Some("qq_bot"))
        .unwrap();
    let cfg = serde_json::to_value(srv.state.kernel.plugins().config_values("qq_bot")).unwrap();
    let listed_raw = srv
        .state
        .kernel
        .invoke_plugin_handler(
            std::path::Path::new(&qq_plugin.dir_path),
            "com.mine.mio/main.js",
            "qq_list_targets",
            &serde_json::Map::new(),
            &cfg,
        )
        .await
        .unwrap();
    let listed: Value = serde_json::from_str(&listed_raw).unwrap();
    assert_eq!(listed["count"], 2, "c2c + group target must both be bound: {listed}");

    let mut send_args = serde_json::Map::new();
    send_args.insert("target_id".into(), json!("user_openid_1"));
    send_args.insert("kind".into(), json!("c2c"));
    send_args.insert("text".into(), json!("QQ主动推送消息"));
    let sent_out = srv
        .state
        .kernel
        .invoke_plugin_handler(
            std::path::Path::new(&qq_plugin.dir_path),
            "com.mine.mio/main.js",
            "qq_send_message",
            &send_args,
            &cfg,
        )
        .await
        .unwrap();
    assert!(sent_out.contains("\"ok\":true"), "qq_send_message failed: {sent_out}");
    assert!(qq_state
        .lock()
        .unwrap()
        .sent_messages
        .iter()
        .any(|(k, id, b)| k == "c2c" && id == "user_openid_1" && b["content"] == "QQ主动推送消息"));

    let group_sid = listed["targets"]
        .as_array()
        .unwrap()
        .iter()
        .find(|t| t["targetId"].as_str() == Some("group_openid_1"))
        .unwrap()["sessionId"]
        .as_str()
        .unwrap()
        .to_string();

    // FRIEND_DEL 清理私聊路由 + DELETE session 清理群聊路由
    push_ws(json!({
        "op": 0, "s": 22, "t": "FRIEND_DEL",
        "d": { "openid": "user_openid_1" }
    }));
    let (dst, _) = srv.delete(&format!("/api/v1/sessions/{group_sid}")).await;
    assert_eq!(dst, StatusCode::OK);
    wait_until("FRIEND_DEL & session.deleted clear both routes", Duration::from_secs(8), || {
        let kv_raw = srv
            .state
            .kernel
            .plugin_runtime()
            .kv
            .get("qq_bot", "qq_routes_v1")
            .unwrap_or_default();
        !kv_raw.contains("user_openid_1") && !kv_raw.contains(&group_sid)
    })
    .await;

    srv.state.kernel.stop_plugin("qq_bot");
}
