//! Telegram Bot 官方真实插件（`examples/plugins/telegram_bot`）Rust QuickJS 全链路实跑集成测试。
//! 零宿主 Mock：100% 跑真实 `PluginStore` + `QuickJsPluginRuntime` + `PluginDaemonRunner` +
//! `UnifiedSignalBridge` + `AgentKernel` + `MioDb` + 真实生产 `main.js`，仅将外部 Telegram Bot API
//! 与上游 OpenAI Chat/Image/ASR/TTS 端点指向本机回环模拟服务器。

mod common;

use axum::body::Bytes;
use axum::extract::{Path, State};
use axum::http::{HeaderMap, StatusCode};
use axum::routing::{get, post};
use axum::{Json, Router};
use common::{
    clone_sample_zip_for_loopback, install_plugin_zip, sample_plugin_zip, tiny_png_b64, wait_until,
    FreshServer,
};
use serde_json::{json, Value};
use std::collections::VecDeque;
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::net::TcpListener;

const BOT_TOKEN: &str = "123456:TEST_TG_TOKEN";

#[derive(Default)]
struct MockTgState {
    updates: VecDeque<Value>,
    get_me_hits: usize,
    set_commands: Vec<Value>,
    set_menu_hits: usize,
    sent_messages: Vec<Value>,
    chat_actions: Vec<Value>,
    sent_photos: Vec<(String, Vec<u8>)>,
    sent_voices: Vec<(String, Vec<u8>)>,
    files: std::collections::HashMap<String, (String, Vec<u8>)>,
}

async fn spawn_mock_telegram() -> (String, Arc<Mutex<MockTgState>>) {
    let st = Arc::new(Mutex::new(MockTgState::default()));
    {
        let mut g = st.lock().unwrap();
        g.files.insert(
            "voice_file_1".into(),
            (
                "voice/msg1.ogg".into(),
                b"OggS\x00\x02mock-inbound-voice".to_vec(),
            ),
        );
        g.files.insert(
            "doc_file_1".into(),
            (
                "docs/notes.txt".into(),
                "项目排期：本周完成插件全链路测试。".as_bytes().to_vec(),
            ),
        );
    }

    async fn tg_method(
        State(st): State<Arc<Mutex<MockTgState>>>,
        Path((token, method)): Path<(String, String)>,
        headers: HeaderMap,
        body: Bytes,
    ) -> (StatusCode, Json<Value>) {
        if token != BOT_TOKEN {
            return (
                StatusCode::UNAUTHORIZED,
                Json(json!({ "ok": false, "description": "bad token" })),
            );
        }
        let ct = headers
            .get(axum::http::header::CONTENT_TYPE)
            .and_then(|v| v.to_str().ok())
            .unwrap_or("")
            .to_string();
        let json_body: Value = serde_json::from_slice(&body).unwrap_or_else(|_| json!({}));
        let mut g = st.lock().unwrap();
        match method.as_str() {
            "getMe" => {
                g.get_me_hits += 1;
                (
                    StatusCode::OK,
                    Json(json!({
                        "ok": true,
                        "result": { "id": 999001, "is_bot": true, "username": "mio_test_bot", "first_name": "Mio" }
                    })),
                )
            }
            "setMyCommands" => {
                g.set_commands.push(json_body);
                (StatusCode::OK, Json(json!({ "ok": true, "result": true })))
            }
            "setChatMenuButton" => {
                g.set_menu_hits += 1;
                (StatusCode::OK, Json(json!({ "ok": true, "result": true })))
            }
            "getUpdates" => {
                let offset = json_body.get("offset").and_then(Value::as_i64).unwrap_or(0);
                while let Some(front) = g.updates.front() {
                    if front.get("update_id").and_then(Value::as_i64).unwrap_or(0) < offset {
                        g.updates.pop_front();
                    } else {
                        break;
                    }
                }
                let batch: Vec<Value> = g.updates.iter().cloned().collect();
                (StatusCode::OK, Json(json!({ "ok": true, "result": batch })))
            }
            "sendMessage" => {
                g.sent_messages.push(json_body);
                let mid = 1000 + g.sent_messages.len();
                (
                    StatusCode::OK,
                    Json(json!({ "ok": true, "result": { "message_id": mid } })),
                )
            }
            "sendChatAction" => {
                g.chat_actions.push(json_body);
                (StatusCode::OK, Json(json!({ "ok": true, "result": true })))
            }
            "sendPhoto" => {
                g.sent_photos.push((ct, body.to_vec()));
                (
                    StatusCode::OK,
                    Json(json!({ "ok": true, "result": { "message_id": 2001 } })),
                )
            }
            "sendVoice" => {
                g.sent_voices.push((ct, body.to_vec()));
                (
                    StatusCode::OK,
                    Json(json!({ "ok": true, "result": { "message_id": 2002 } })),
                )
            }
            "getFile" => {
                let fid = json_body
                    .get("file_id")
                    .and_then(Value::as_str)
                    .unwrap_or("");
                if let Some((path, data)) = g.files.get(fid) {
                    (
                        StatusCode::OK,
                        Json(json!({
                            "ok": true,
                            "result": { "file_id": fid, "file_size": data.len(), "file_path": path }
                        })),
                    )
                } else {
                    (
                        StatusCode::BAD_REQUEST,
                        Json(json!({ "ok": false, "description": "file not found" })),
                    )
                }
            }
            other => (
                StatusCode::BAD_REQUEST,
                Json(json!({ "ok": false, "description": format!("unsupported method {other}") })),
            ),
        }
    }

    async fn tg_file(
        State(st): State<Arc<Mutex<MockTgState>>>,
        Path((token, file_path)): Path<(String, String)>,
    ) -> (StatusCode, Bytes) {
        if token != BOT_TOKEN {
            return (StatusCode::UNAUTHORIZED, Bytes::new());
        }
        let g = st.lock().unwrap();
        for (p, data) in g.files.values() {
            if p == &file_path {
                return (StatusCode::OK, Bytes::from(data.clone()));
            }
        }
        (StatusCode::NOT_FOUND, Bytes::new())
    }

    let app = Router::new()
        .route("/bot{token}/{method}", post(tg_method))
        .route("/file/bot{token}/{*file_path}", get(tg_file))
        .with_state(Arc::clone(&st));
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    (format!("http://{addr}"), st)
}

#[derive(Default)]
struct MockAiState {
    chat_requests: Vec<(String, String)>,
    image_hits: usize,
    asr_hits: usize,
    tts_hits: usize,
}

async fn spawn_mock_ai() -> (String, Arc<Mutex<MockAiState>>) {
    let st = Arc::new(Mutex::new(MockAiState::default()));

    async fn chat_completions(
        State(st): State<Arc<Mutex<MockAiState>>>,
        body: String,
    ) -> (StatusCode, [(&'static str, &'static str); 1], String) {
        let req: Value = serde_json::from_str(&body).unwrap_or_else(|_| json!({}));
        let model = req
            .get("model")
            .and_then(Value::as_str)
            .unwrap_or("unknown")
            .to_string();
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
            .map(|m| {
                if let Some(s) = m.get("content").and_then(Value::as_str) {
                    s.to_string()
                } else {
                    m.get("content").map(ToString::to_string).unwrap_or_default()
                }
            })
            .unwrap_or_default();

        {
            let mut g = st.lock().unwrap();
            g.chat_requests.push((model.clone(), last_user.clone()));
        }

        if last_user.contains("触发上游报错") {
            return (
                StatusCode::BAD_REQUEST,
                [("content-type", "application/json")],
                json!({ "error": { "message": "simulated upstream 400 failure" } }).to_string(),
            );
        }

        if last_user.contains("画一只猫") && !has_tool_result {
            let chunk = json!({
                "id": "chatcmpl-tool",
                "choices": [{
                    "index": 0,
                    "delta": {
                        "tool_calls": [{
                            "index": 0,
                            "id": "call_gen_cat_1",
                            "type": "function",
                            "function": {
                                "name": "media_generate_image",
                                "arguments": "{\"prompt\":\"a cute orange cat\"}"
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
            "猫咪画好啦！请查收。".to_string()
        } else {
            format!("收到[model={model}]: {last_user}")
        };
        let chunk = json!({
            "id": "chatcmpl-ok",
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

    async fn images_gen(State(st): State<Arc<Mutex<MockAiState>>>) -> Json<Value> {
        st.lock().unwrap().image_hits += 1;
        Json(json!({ "data": [{ "b64_json": tiny_png_b64() }] }))
    }

    async fn audio_asr(State(st): State<Arc<Mutex<MockAiState>>>) -> Json<Value> {
        st.lock().unwrap().asr_hits += 1;
        Json(json!({ "text": "语音转写成功：今天天气如何" }))
    }

    async fn audio_tts(
        State(st): State<Arc<Mutex<MockAiState>>>,
    ) -> ([(&'static str, &'static str); 1], Bytes) {
        st.lock().unwrap().tts_hits += 1;
        (
            [("content-type", "audio/ogg")],
            Bytes::from_static(b"OggS\x00\x02mock-tts-opus-payload"),
        )
    }

    let app = Router::new()
        .route("/v1/chat/completions", post(chat_completions))
        .route("/v1/images/generations", post(images_gen))
        .route("/v1/audio/transcriptions", post(audio_asr))
        .route("/v1/audio/speech", post(audio_tts))
        .with_state(Arc::clone(&st));
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    (format!("http://{addr}"), st)
}

#[tokio::test]
async fn telegram_bot_unedited_zip_blocks_loopback_ssrf() {
    let srv = FreshServer::open("tg_ssrf");
    let (tg_base, _) = spawn_mock_telegram().await;
    let raw_zip = std::fs::read(sample_plugin_zip("telegram_bot.zip")).unwrap();
    install_plugin_zip(&srv, raw_zip).await;

    let _ = srv
        .put(
            "/api/v1/plugins/telegram_bot/config/bot_token",
            json!({ "value": BOT_TOKEN }),
        )
        .await;
    let _ = srv
        .put(
            "/api/v1/plugins/telegram_bot/config/api_base",
            json!({ "value": tg_base }),
        )
        .await;

    // 主动调用 telegram_send_message 指向本机 127.0.0.1 必须被 SSRF 拦截（泛化 "http" 不可访问回环）
    let plugins = srv.state.kernel.plugins().list();
    let tg = plugins
        .iter()
        .find(|p| p.manifest.as_ref().map(|m| m.id.as_str()) == Some("telegram_bot"))
        .unwrap();
    let mut args = serde_json::Map::new();
    args.insert("chat_id".into(), json!("777"));
    args.insert("text".into(), json!("ssrf probe"));
    let cfg = serde_json::to_value(srv.state.kernel.plugins().config_values("telegram_bot")).unwrap();
    let err = srv
        .state
        .kernel
        .invoke_plugin_handler(
            std::path::Path::new(&tg.dir_path),
            "com.mine.mio/main.js",
            "telegram_send_message",
            &args,
            &cfg,
        )
        .await
        .expect_err("unedited wildcard http plugin must be blocked from loopback SSRF");
    assert!(
        err.contains("SSRF") || err.contains("回环") || err.contains("内网") || err.contains("127.0.0.1"),
        "unexpected error: {err}"
    );
    srv.state.kernel.stop_plugin("telegram_bot");
}

#[tokio::test]
async fn telegram_bot_full_lifecycle_real_quickjs_e2e() {
    let srv = FreshServer::open("tg_full_e2e");
    let (tg_base, tg_state) = spawn_mock_telegram().await;
    let (ai_root, ai_state) = spawn_mock_ai().await;
    let ai_v1 = format!("{ai_root}/v1");

    // 1. 准备真实 Provider、2 个聊天模型、1 个生图模型、默认助手、ASR/TTS 语音配置与全局工具组
    let db = srv.state.kernel.db().clone();
    let (st, prov_resp) = srv
        .put(
            "/api/v1/providers/p-mock",
            json!({
                "id": "p-mock",
                "name": "Mock OpenAI",
                "type": "OpenAI",
                "baseUrl": ai_v1,
                "apiKey": "sk-mock",
                "enabled": true,
                "kind": "MODEL"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK, "put provider failed: {prov_resp}");

    for (mid, mtype) in [
        ("m-one", "CHAT"),
        ("m-two", "CHAT"),
        ("m-img", "IMAGE"),
    ] {
        let (mst, mresp) = srv
            .post(
                "/api/v1/models",
                json!({
                    "id": mid,
                    "wireId": mid,
                    "name": mid,
                    "providerId": "p-mock",
                    "providerName": "Mock OpenAI",
                    "modelType": mtype,
                    "contextTokens": 32768
                }),
            )
            .await;
        assert_eq!(mst, StatusCode::OK, "create model {mid} failed: {mresp}");
    }

    let (ast, aresp) = srv
        .put(
            "/api/v1/assistants/asst-tg",
            json!({ "id": "asst-tg", "name": "TG 助手" }),
        )
        .await;
    assert_eq!(ast, StatusCode::OK, "put assistant failed: {aresp}");
    let (sst, _) = srv
        .put(
            "/api/v1/selection",
            json!({ "assistantId": "asst-tg", "modelId": "m-one" }),
        )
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

    db.replace_voice_profiles(&[
        json!({
            "id": "asr-mock",
            "name": "Mock ASR",
            "kind": "ASR",
            "protocol": "OPENAI_COMPAT",
            "baseUrl": ai_root,
            "path": "/v1/audio/transcriptions",
            "apiKey": "sk-asr",
            "model": "whisper-1",
            "enabled": true
        }),
        json!({
            "id": "tts-mock",
            "name": "Mock TTS",
            "kind": "TTS",
            "protocol": "OPENAI_COMPAT",
            "baseUrl": ai_root,
            "path": "/v1/audio/speech",
            "apiKey": "sk-tts",
            "model": "tts-1",
            "voice": "alloy",
            "enabled": true
        }),
    ])
    .unwrap();

    // 2. 安装官方真实 telegram_bot（含显式 127.0.0.1 回环白名单）并写入配置触发 on_start
    install_plugin_zip(&srv, clone_sample_zip_for_loopback("telegram_bot.zip", 500)).await;
    for (k, v) in [
        ("bot_token", BOT_TOKEN),
        ("api_base", tg_base.as_str()),
        ("assistant_id", "asst-tg"),
        ("send_voice_replies", "true"),
    ] {
        let (cst, _) = srv
            .put(
                &format!("/api/v1/plugins/telegram_bot/config/{k}"),
                json!({ "value": v }),
            )
            .await;
        assert_eq!(cst, StatusCode::OK);
    }

    wait_until("on_start getMe + setMyCommands + setChatMenuButton", Duration::from_secs(8), || {
        let g = tg_state.lock().unwrap();
        g.get_me_hits >= 1 && !g.set_commands.is_empty() && g.set_menu_hits >= 1
    })
    .await;

    let push_private = |uid: i64, mid: i64, text: &str| {
        tg_state.lock().unwrap().updates.push_back(json!({
            "update_id": uid,
            "message": {
                "message_id": mid,
                "chat": { "id": 10001, "type": "private", "first_name": "Alice" },
                "from": { "id": 10001, "first_name": "Alice" },
                "text": text
            }
        }));
    };

    // 3. 斜杠命令：/start -> /id -> /model m-two -> /status -> /help
    push_private(1, 10, "/start");
    push_private(2, 11, "/id");
    push_private(3, 12, "/model m-two");
    push_private(4, 13, "/status");
    push_private(5, 14, "/help");

    wait_until("commands replied", Duration::from_secs(10), || {
        let g = tg_state.lock().unwrap();
        g.sent_messages.iter().any(|m| m["text"].as_str().unwrap_or("").contains("已切换当前会话模型"))
            && g.sent_messages.iter().any(|m| m["text"].as_str().unwrap_or("").contains("10001"))
            && g.sent_messages.iter().any(|m| m["text"].as_str().unwrap_or("").contains("指令"))
    })
    .await;

    // 4. 普通文本入站 -> 真实 AgentLoop(使用已切换的 m-two) -> turn.before typing + output.ready 文本 + TTS 语音条
    push_private(6, 15, "你好小猫");
    wait_until("text reply + typing + TTS voice", Duration::from_secs(12), || {
        let g = tg_state.lock().unwrap();
        let got_reply = g.sent_messages.iter().any(|m| {
            let txt = m["text"].as_str().unwrap_or("");
            txt.contains("收到[model=m-two]") && txt.contains("你好小猫")
                && m["reply_parameters"]["message_id"].as_i64() == Some(15)
        });
        let got_typing = g
            .chat_actions
            .iter()
            .any(|a| a["action"].as_str() == Some("typing"));
        let got_voice = g
            .sent_voices
            .iter()
            .any(|(ct, bytes)| ct.contains("multipart/form-data") && bytes.windows(4).any(|w| w == b"OggS"));
        got_reply && got_typing && got_voice
    })
    .await;
    assert!(ai_state.lock().unwrap().tts_hits >= 1, "TTS profile must be called");

    // 5. 入站语音条 ASR 转写 + 入站文本文档摘录
    tg_state.lock().unwrap().updates.push_back(json!({
        "update_id": 7,
        "message": {
            "message_id": 16,
            "chat": { "id": 10001, "type": "private", "first_name": "Alice" },
            "from": { "id": 10001, "first_name": "Alice" },
            "voice": { "file_id": "voice_file_1", "file_size": 25, "duration": 2, "mime_type": "audio/ogg" }
        }
    }));
    wait_until("voice ASR transcribed & replied", Duration::from_secs(12), || {
        let g = tg_state.lock().unwrap();
        g.sent_messages.iter().any(|m| {
            m["text"]
                .as_str()
                .unwrap_or("")
                .contains("语音转写成功：今天天气如何")
        })
    })
    .await;
    assert!(ai_state.lock().unwrap().asr_hits >= 1, "ASR profile must be called");

    tg_state.lock().unwrap().updates.push_back(json!({
        "update_id": 8,
        "message": {
            "message_id": 17,
            "chat": { "id": 10001, "type": "private", "first_name": "Alice" },
            "from": { "id": 10001, "first_name": "Alice" },
            "caption": "帮我看看这份文档",
            "document": { "file_id": "doc_file_1", "file_name": "notes.txt", "file_size": 60, "mime_type": "text/plain" }
        }
    }));
    wait_until("text document excerpt sent to LLM", Duration::from_secs(12), || {
        let g = tg_state.lock().unwrap();
        g.sent_messages.iter().any(|m| {
            m["text"]
                .as_str()
                .unwrap_or("")
                .contains("本周完成插件全链路测试")
        })
    })
    .await;

    // 6. 群聊未 @ 先入上下文缓冲，随后 @机器人 时带出前序缓冲上下文
    tg_state.lock().unwrap().updates.push_back(json!({
        "update_id": 9,
        "message": {
            "message_id": 30,
            "chat": { "id": -20001, "type": "supergroup", "title": "开发群" },
            "from": { "id": 2001, "first_name": "Bob" },
            "text": "刚才决定了周三上线"
        }
    }));
    tg_state.lock().unwrap().updates.push_back(json!({
        "update_id": 10,
        "message": {
            "message_id": 31,
            "chat": { "id": -20001, "type": "supergroup", "title": "开发群" },
            "from": { "id": 2002, "first_name": "Carol" },
            "text": "@mio_test_bot 总结一下决定",
            "entities": [{ "type": "mention", "offset": 0, "length": 13 }]
        }
    }));
    wait_until("group @mention drains buffered context", Duration::from_secs(12), || {
        let g = tg_state.lock().unwrap();
        g.sent_messages.iter().any(|m| {
            m["chat_id"].as_str() == Some("-20001")
                && m["text"].as_str().unwrap_or("").contains("刚才决定了周三上线")
        })
    })
    .await;

    // 7. 真实 AI 生图工具调用 -> output.ready 成品(image + sourceTool=generate_image) -> multipart sendPhoto 上传真实 PNG
    // 将私聊会话切至 Full 权限并揭示延迟生图工具 generate_image，验证完整工具生图->成品信号->Telegram multipart 发图链路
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
    push_private(11, 18, "请帮我画一只猫");
    wait_until("AI generate_image artifact delivered via multipart sendPhoto", Duration::from_secs(15), || {
        let g = tg_state.lock().unwrap();
        let got_text = g
            .sent_messages
            .iter()
            .any(|m| m["text"].as_str().unwrap_or("").contains("猫咪画好啦"));
        let got_photo = g.sent_photos.iter().any(|(ct, bytes)| {
            ct.contains("multipart/form-data") && bytes.windows(4).any(|w| w == b"\x89PNG")
        });
        got_text && got_photo
    })
    .await;
    assert!(ai_state.lock().unwrap().image_hits >= 1, "mock /v1/images/generations must be hit");

    // 8. 回合失败 -> turn.error 推送错误提示
    push_private(12, 19, "触发上游报错");
    wait_until("turn.error delivered to Telegram", Duration::from_secs(12), || {
        let g = tg_state.lock().unwrap();
        g.sent_messages
            .iter()
            .any(|m| m["text"].as_str().unwrap_or("").contains("回复失败"))
    })
    .await;

    // 9. 主动插件工具（telegram_list_chats / send_message / send_voice）+ session.deleted 自动清路由
    let plugins = srv.state.kernel.plugins().list();
    let tg_plugin = plugins
        .iter()
        .find(|p| p.manifest.as_ref().map(|m| m.id.as_str()) == Some("telegram_bot"))
        .unwrap();
    let cfg = serde_json::to_value(srv.state.kernel.plugins().config_values("telegram_bot")).unwrap();
    let listed_raw = srv
        .state
        .kernel
        .invoke_plugin_handler(
            std::path::Path::new(&tg_plugin.dir_path),
            "com.mine.mio/main.js",
            "telegram_list_chats",
            &serde_json::Map::new(),
            &cfg,
        )
        .await
        .unwrap();
    let listed: Value = serde_json::from_str(&listed_raw).unwrap();
    assert_eq!(listed["count"], 2, "private + group chat must both be bound: {listed}");

    let private_sid = listed["chats"]
        .as_array()
        .unwrap()
        .iter()
        .find(|c| c["chatId"].as_str() == Some("10001"))
        .unwrap()["sessionId"]
        .as_str()
        .unwrap()
        .to_string();

    let mut send_args = serde_json::Map::new();
    send_args.insert("chat_id".into(), json!("10001"));
    send_args.insert("text".into(), json!("主动提醒：会议即将开始"));
    let send_out = srv
        .state
        .kernel
        .invoke_plugin_handler(
            std::path::Path::new(&tg_plugin.dir_path),
            "com.mine.mio/main.js",
            "telegram_send_message",
            &send_args,
            &cfg,
        )
        .await
        .unwrap();
    assert!(send_out.contains("\"ok\":true"), "proactive send failed: {send_out}");
    assert!(tg_state
        .lock()
        .unwrap()
        .sent_messages
        .iter()
        .any(|m| m["text"].as_str() == Some("主动提醒：会议即将开始")));

    // 删除私聊会话 -> session.deleted 清理私聊路由
    let (dst, _) = srv
        .delete(&format!("/api/v1/sessions/{private_sid}"))
        .await;
    assert_eq!(dst, StatusCode::OK);
    wait_until("session.deleted clears private chat route", Duration::from_secs(8), || {
        let kv_raw = srv
            .state
            .kernel
            .plugin_runtime()
            .kv
            .get("telegram_bot", "tg_routes_v1")
            .unwrap_or_default();
        !kv_raw.contains(&private_sid)
    })
    .await;

    srv.state.kernel.stop_plugin("telegram_bot");
}
