use base64::Engine;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::{
    message_source, ChatMessagePart, ImageCreationMode, ImageCreationOrigin, ImageCreationSource,
    ModelInfo, NewChatDto, Provider, ProviderType, ServerEvent,
};
use serde_json::Value;
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio::sync::Notify;

/// Minimal valid 1x1 transparent PNG bytes.
const TINY_PNG: &[u8] = &[
    0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
    0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
    0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, 0xC4, 0x89,
    0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41, 0x54,
    0x78, 0x9C, 0x63, 0x00, 0x01, 0x00, 0x00, 0x05, 0x00, 0x01,
    0x0D, 0x0A, 0x2D, 0xB4,
    0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44,
    0xAE, 0x42, 0x60, 0x82,
];

#[derive(Debug, Clone)]
struct CapturedRequest {
    request_line: String,
    raw_body: String,
    body: Value,
}

async fn read_http_request(stream: &mut tokio::net::TcpStream) -> Option<CapturedRequest> {
    let mut buf = Vec::with_capacity(8192);
    let mut tmp = [0u8; 4096];
    let header_end = loop {
        let n = tokio::time::timeout(Duration::from_secs(3), stream.read(&mut tmp))
            .await
            .ok()?
            .ok()?;
        if n == 0 {
            return None;
        }
        buf.extend_from_slice(&tmp[..n]);
        if let Some(pos) = buf.windows(4).position(|w| w == b"\r\n\r\n") {
            break pos + 4;
        }
    };
    let head_str = String::from_utf8_lossy(&buf[..header_end]).to_string();
    let request_line = head_str.lines().next().unwrap_or("").trim().to_string();
    let content_len = head_str
        .lines()
        .find_map(|line| {
            let (k, v) = line.split_once(':')?;
            if k.trim().eq_ignore_ascii_case("content-length") {
                v.trim().parse::<usize>().ok()
            } else {
                None
            }
        })
        .unwrap_or(0);

    while buf.len() < header_end + content_len {
        let n = tokio::time::timeout(Duration::from_secs(3), stream.read(&mut tmp))
            .await
            .ok()?
            .ok()?;
        if n == 0 {
            break;
        }
        buf.extend_from_slice(&tmp[..n]);
    }
    let body_end = (header_end + content_len).min(buf.len());
    let raw_body = String::from_utf8_lossy(&buf[header_end..body_end]).to_string();
    let body = serde_json::from_str(&raw_body).unwrap_or(Value::Null);
    Some(CapturedRequest {
        request_line,
        raw_body,
        body,
    })
}

fn sse_payload_for(provider_type: ProviderType) -> &'static str {
    match provider_type {
        ProviderType::OpenAI => {
            "data: {\"id\":\"c1\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"已收到图片\"},\"finish_reason\":null}]}\n\n\
             data: {\"id\":\"c1\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n\
             data: [DONE]\n\n"
        }
        ProviderType::OpenAIResponses => {
            "data: {\"type\":\"response.output_text.delta\",\"delta\":\"已收到图片\"}\n\n\
             data: {\"type\":\"response.completed\",\"response\":{}}\n\n"
        }
        ProviderType::Claude => {
            "data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}\n\n\
             data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"已收到图片\"}}\n\n\
             data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"}}\n\n\
             data: {\"type\":\"message_stop\"}\n\n"
        }
        ProviderType::Google => {
            "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"已收到图片\"}]},\"finishReason\":\"STOP\"}]}\n\n"
        }
        ProviderType::GeminiInteractions => {
            "event: step.delta\nid: gi_1\ndata: {\"type\":\"step.delta\",\"delta\":{\"type\":\"text\",\"text\":\"已收到图片\"}}\n\n\
             event: interaction.completed\nid: gi_2\ndata: {\"type\":\"interaction.completed\"}\n\n"
        }
    }
}

async fn spawn_capture_llm(
    provider_type: ProviderType,
    hold_first_step: Option<(Arc<Notify>, Arc<Notify>)>,
) -> (String, Arc<Mutex<Vec<CapturedRequest>>>) {
    let listener = TcpListener::bind("127.0.0.1:0").await.expect("bind capture llm");
    let addr = listener.local_addr().expect("local addr");
    let captured = Arc::new(Mutex::new(Vec::<CapturedRequest>::new()));
    let cap_clone = captured.clone();
    let req_counter = Arc::new(std::sync::atomic::AtomicUsize::new(0));

    tokio::spawn(async move {
        while let Ok((mut stream, _)) = listener.accept().await {
            let cap = cap_clone.clone();
            let hold = hold_first_step.clone();
            let idx = req_counter.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
            tokio::spawn(async move {
                if let Some(req) = read_http_request(&mut stream).await {
                    cap.lock().expect("capture lock").push(req);
                }
                let head = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n";
                if stream.write_all(head.as_bytes()).await.is_err() {
                    return;
                }
                if idx == 0 {
                    if let Some((entered, release)) = hold {
                        let first = "data: {\"id\":\"c0\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"第一段\"},\"finish_reason\":null}]}\n\n";
                        let _ = stream.write_all(first.as_bytes()).await;
                        let _ = stream.flush().await;
                        entered.notify_waiters();
                        let _ = tokio::time::timeout(Duration::from_secs(5), release.notified()).await;
                        let tail = "data: {\"id\":\"c0\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n";
                        let _ = stream.write_all(tail.as_bytes()).await;
                        let _ = stream.flush().await;
                        return;
                    }
                }
                let _ = stream.write_all(sse_payload_for(provider_type).as_bytes()).await;
                let _ = stream.flush().await;
            });
        }
    });

    let base_url = match provider_type {
        ProviderType::Google => format!("http://{addr}/v1beta"),
        _ => format!("http://{addr}/v1"),
    };
    (base_url, captured)
}

fn seed_model(
    kernel: &AgentKernel,
    provider_id: &str,
    model_id: &str,
    provider_type: ProviderType,
    base_url: &str,
) {
    let provider = Provider {
        id: provider_id.to_string(),
        name: format!("Mock-{provider_id}"),
        provider_type,
        base_url: base_url.to_string(),
        api_key: "sk-test".to_string(),
        path: String::new(),
        enabled: true,
        kind: Default::default(),
        thinking_passback: true,
        protocol_config: String::new(),
    };
    let model: ModelInfo = serde_json::from_value(serde_json::json!({
        "id": model_id,
        "wireId": format!("wire-{model_id}"),
        "name": format!("Model-{model_id}"),
        "providerId": provider_id,
        "type": "CHAT",
        "inputModalities": ["TEXT", "IMAGE"]
    }))
    .expect("valid model json");
    kernel.db().upsert_provider(&provider).expect("upsert provider");
    kernel.db().upsert_model(&model).expect("upsert model");
}

async fn wait_for_completed(
    rx: &mut tokio::sync::broadcast::Receiver<ServerEvent>,
    session_id: &str,
    run_id: &str,
) {
    tokio::time::timeout(Duration::from_secs(10), async {
        loop {
            match rx.recv().await {
                Ok(ServerEvent::Terminal {
                    session_id: sid,
                    run_id: rid,
                    kind,
                    message,
                    ..
                }) if sid == session_id && rid == run_id => {
                    assert_eq!(kind, "COMPLETED", "turn failed: {message:?}");
                    break;
                }
                Ok(_) => {}
                Err(e) => panic!("event bus error: {e}"),
            }
        }
    })
    .await
    .expect("timed out waiting for Terminal(COMPLETED)");
}

fn publish_test_png(kernel: &AgentKernel, r2_key: Option<String>) -> String {
    let source = ImageCreationSource {
        mode: ImageCreationMode::Simple,
        binding_id: "img-model".into(),
        origin: ImageCreationOrigin::Library,
        prompt: "test png".into(),
        session_id: None,
        operation_id: None,
    };
    kernel
        .media()
        .publish_creation_with_r2_key("image/png", TINY_PNG, source, r2_key)
        .expect("publish png")
        .reference
}

fn decode_data_png(uri: &str) -> Vec<u8> {
    let b64 = uri
        .strip_prefix("data:image/png;base64,")
        .unwrap_or_else(|| panic!("expected data:image/png;base64,... got {uri}"));
    base64::engine::general_purpose::STANDARD
        .decode(b64)
        .expect("valid base64 png")
}

#[tokio::test]
async fn openai_chat_inapp_media_refs_send_exact_png_bytes_over_the_wire() {
    let dir = std::env::temp_dir().join(format!("mio-wire-oai-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
    let kernel = AgentKernel::with_data_dir(db, dir.clone());

    let (base_url, captured) = spawn_capture_llm(ProviderType::OpenAI, None).await;
    seed_model(&kernel, "p-oai", "m-oai", ProviderType::OpenAI, &base_url);

    let media_ref = publish_test_png(&kernel, None);
    assert!(media_ref.starts_with("media_") && media_ref.ends_with(".png"));

    let mut rx = kernel.subscribe_events();
    let variants = [
        media_ref.clone(),
        format!("mio-image://v1/{media_ref}"),
        format!("/api/v1/media/content?ref={media_ref}&sig=open"),
    ];

    for (idx, variant) in variants.iter().enumerate() {
        let prompt = format!("请描述这张附带的测试图片 #{idx}");
        let (sid, reply) = kernel
            .send_chat(
                None,
                &NewChatDto {
                    assistant_id: String::new(),
                    model_id: "m-oai".to_string(),
                    ..NewChatDto::default()
                },
                vec![
                    ChatMessagePart::Image {
                        url: variant.clone(),
                    },
                    ChatMessagePart::Text {
                        content: prompt.clone(),
                    },
                ],
                message_source::USER,
            )
            .await
            .expect("send_chat");
        wait_for_completed(&mut rx, &sid, &reply.run_id).await;

        let req = captured
            .lock()
            .unwrap()
            .last()
            .cloned()
            .expect("captured outgoing HTTP request");
        assert!(
            req.request_line.starts_with("POST /v1/chat/completions "),
            "unexpected request line: {}",
            req.request_line
        );
        let msgs = req.body["messages"].as_array().expect("messages array");
        let user_msg = msgs
            .iter()
            .rev()
            .find(|m| m["role"] == "user")
            .expect("user message");
        let parts = user_msg["content"]
            .as_array()
            .unwrap_or_else(|| panic!("expected multipart content array for {variant}, got {}", user_msg));
        assert!(
            parts
                .iter()
                .any(|p| p["type"] == "text" && p["text"].as_str() == Some(prompt.as_str())),
            "missing text part for {variant}"
        );
        let img_url = parts
            .iter()
            .find(|p| p["type"] == "image_url")
            .and_then(|p| p["image_url"]["url"].as_str())
            .unwrap_or_else(|| panic!("missing image_url part for {variant}: {user_msg}"));
        assert_eq!(
            decode_data_png(img_url),
            TINY_PNG,
            "decoded PNG bytes must exactly match stored media for {variant}"
        );
    }

    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn responses_claude_and_gemini_emit_resolved_media_ref_images_over_the_wire() {
    let dir = std::env::temp_dir().join(format!("mio-wire-4proto-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
    let kernel = AgentKernel::with_data_dir(db, dir.clone());
    let media_ref = publish_test_png(&kernel, None);
    let expected_b64 = base64::engine::general_purpose::STANDARD.encode(TINY_PNG);
    let expected_uri = format!("data:image/png;base64,{expected_b64}");

    let mut rx = kernel.subscribe_events();

    // 1. OpenAI Responses
    let (resp_url, resp_cap) = spawn_capture_llm(ProviderType::OpenAIResponses, None).await;
    seed_model(
        &kernel,
        "p-resp",
        "m-resp",
        ProviderType::OpenAIResponses,
        &resp_url,
    );
    let (sid1, r1) = kernel
        .send_chat(
            None,
            &NewChatDto {
                model_id: "m-resp".into(),
                ..NewChatDto::default()
            },
            vec![
                ChatMessagePart::Image {
                    url: media_ref.clone(),
                },
                ChatMessagePart::Text {
                    content: "Responses 图测".into(),
                },
            ],
            message_source::USER,
        )
        .await
        .unwrap();
    wait_for_completed(&mut rx, &sid1, &r1.run_id).await;
    let req1 = resp_cap.lock().unwrap().last().cloned().unwrap();
    let resp_user = req1.body["input"]
        .as_array()
        .unwrap()
        .iter()
        .rev()
        .find(|m| m["role"] == "user")
        .unwrap();
    assert!(
        resp_user["content"]
            .as_array()
            .unwrap()
            .iter()
            .any(|p| p["type"] == "input_image" && p["image_url"].as_str() == Some(expected_uri.as_str())),
        "Responses missing input_image: {resp_user}"
    );

    // 2. Claude
    let (claude_url, claude_cap) = spawn_capture_llm(ProviderType::Claude, None).await;
    seed_model(
        &kernel,
        "p-claude",
        "m-claude",
        ProviderType::Claude,
        &claude_url,
    );
    let (sid2, r2) = kernel
        .send_chat(
            None,
            &NewChatDto {
                model_id: "m-claude".into(),
                ..NewChatDto::default()
            },
            vec![
                ChatMessagePart::Image {
                    url: media_ref.clone(),
                },
                ChatMessagePart::Text {
                    content: "Claude 图测".into(),
                },
            ],
            message_source::USER,
        )
        .await
        .unwrap();
    wait_for_completed(&mut rx, &sid2, &r2.run_id).await;
    let req2 = claude_cap.lock().unwrap().last().cloned().unwrap();
    let claude_user = req2.body["messages"]
        .as_array()
        .unwrap()
        .iter()
        .rev()
        .find(|m| m["role"] == "user")
        .unwrap();
    assert!(
        claude_user["content"].as_array().unwrap().iter().any(|p| {
            p["type"] == "image"
                && p["source"]["type"] == "base64"
                && p["source"]["media_type"] == "image/png"
                && p["source"]["data"].as_str() == Some(expected_b64.as_str())
        }),
        "Claude missing image block: {claude_user}"
    );

    // 3. Gemini
    let (gem_url, gem_cap) = spawn_capture_llm(ProviderType::Google, None).await;
    seed_model(&kernel, "p-gem", "m-gem", ProviderType::Google, &gem_url);
    let (sid3, r3) = kernel
        .send_chat(
            None,
            &NewChatDto {
                model_id: "m-gem".into(),
                ..NewChatDto::default()
            },
            vec![
                ChatMessagePart::Image { url: media_ref },
                ChatMessagePart::Text {
                    content: "Gemini 图测".into(),
                },
            ],
            message_source::USER,
        )
        .await
        .unwrap();
    wait_for_completed(&mut rx, &sid3, &r3.run_id).await;
    let req3 = gem_cap.lock().unwrap().last().cloned().unwrap();
    let gem_user = req3.body["contents"]
        .as_array()
        .unwrap()
        .iter()
        .rev()
        .find(|m| m["role"] == "user")
        .unwrap();
    assert!(
        gem_user["parts"].as_array().unwrap().iter().any(|p| {
            p["inlineData"]["mimeType"] == "image/png"
                && p["inlineData"]["data"].as_str() == Some(expected_b64.as_str())
        }),
        "Gemini missing inlineData image: {gem_user}"
    );

    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn r2_cloud_fallback_resolves_media_ref_when_local_cache_file_is_deleted() {
    let dir = std::env::temp_dir().join(format!("mio-wire-r2-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
    let kernel = AgentKernel::with_data_dir(db, dir.clone());

    // 启动本机 Mock R2：LIST 桶探活返回 200 XML，GET 对象返回 TINY_PNG 字节
    let r2_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let r2_addr = r2_listener.local_addr().unwrap();
    tokio::spawn(async move {
        while let Ok((mut stream, _)) = r2_listener.accept().await {
            tokio::spawn(async move {
                let req = read_http_request(&mut stream).await;
                let line = req.map(|r| r.request_line).unwrap_or_default();
                if line.contains("list-type=2") {
                    let body = "<ListBucketResult/>";
                    let resp = format!(
                        "HTTP/1.1 200 OK\r\nContent-Type: application/xml\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}",
                        body.len()
                    );
                    let _ = stream.write_all(resp.as_bytes()).await;
                } else {
                    let head = format!(
                        "HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                        TINY_PNG.len()
                    );
                    let _ = stream.write_all(head.as_bytes()).await;
                    let _ = stream.write_all(TINY_PNG).await;
                }
                let _ = stream.flush().await;
            });
        }
    });
    kernel
        .r2_media()
        .set_test_override_origin(Some(format!("http://{r2_addr}")));
    kernel
        .r2_media()
        .connect_r2(
            "0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com",
            "mio-test",
            "AKIAEXAMPLE",
            "SECRETEXAMPLE",
        )
        .await
        .expect("connect mock r2");

    let media_ref = publish_test_png(&kernel, Some("creations/r2-only.png".into()));
    let local_file = kernel.media().root().join(&media_ref);
    assert!(local_file.is_file());
    std::fs::remove_file(&local_file).expect("delete local cached media");
    assert!(!local_file.exists());

    let (base_url, captured) = spawn_capture_llm(ProviderType::OpenAI, None).await;
    seed_model(&kernel, "p-r2", "m-r2", ProviderType::OpenAI, &base_url);

    let mut rx = kernel.subscribe_events();
    let (sid, reply) = kernel
        .send_chat(
            None,
            &NewChatDto {
                model_id: "m-r2".into(),
                ..NewChatDto::default()
            },
            vec![
                ChatMessagePart::Image {
                    url: media_ref.clone(),
                },
                ChatMessagePart::Text {
                    content: "R2 回源测试".into(),
                },
            ],
            message_source::USER,
        )
        .await
        .unwrap();
    wait_for_completed(&mut rx, &sid, &reply.run_id).await;

    let req = captured.lock().unwrap().last().cloned().unwrap();
    let user_msg = req.body["messages"]
        .as_array()
        .unwrap()
        .iter()
        .rev()
        .find(|m| m["role"] == "user")
        .unwrap();
    let img_url = user_msg["content"]
        .as_array()
        .unwrap()
        .iter()
        .find(|p| p["type"] == "image_url")
        .and_then(|p| p["image_url"]["url"].as_str())
        .expect("R2 fallback must populate image_url");
    assert_eq!(decode_data_png(img_url), TINY_PNG);
    assert!(
        local_file.is_file(),
        "R2 fallback should restore local cached media file"
    );

    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn missing_and_traversal_media_refs_never_leak_disk_files_and_preserve_user_text() {
    let root = std::env::temp_dir().join(format!("mio-wire-sec-{}", uuid::Uuid::new_v4()));
    let data_dir = root.join("nested").join("data");
    std::fs::create_dir_all(&data_dir).unwrap();
    let secret_payload = b"SUPER_SECRET_DISK_PAYLOAD_DO_NOT_LEAK";
    let secret_b64 = base64::engine::general_purpose::STANDARD.encode(secret_payload);
    std::fs::write(root.join("secret.txt"), secret_payload).unwrap();
    std::fs::write(data_dir.join("secret.txt"), secret_payload).unwrap();

    let db = MioDb::open_with_paths(data_dir.join("mio.db"), &data_dir, &data_dir, None).unwrap();
    let kernel = AgentKernel::with_data_dir(db, data_dir.clone());
    let (base_url, captured) = spawn_capture_llm(ProviderType::OpenAI, None).await;
    seed_model(&kernel, "p-sec", "m-sec", ProviderType::OpenAI, &base_url);

    let mut rx = kernel.subscribe_events();
    let (sid, reply) = kernel
        .send_chat(
            None,
            &NewChatDto {
                model_id: "m-sec".into(),
                ..NewChatDto::default()
            },
            vec![
                ChatMessagePart::Image {
                    url: "media_nonexistent.png".into(),
                },
                ChatMessagePart::Image {
                    url: "media_../../secret.txt".into(),
                },
                ChatMessagePart::Image {
                    url: "mio-image://v1/../../secret.txt".into(),
                },
                ChatMessagePart::Image {
                    url: "/api/v1/media/content?ref=..%2F..%2Fsecret.txt&sig=open".into(),
                },
                ChatMessagePart::Text {
                    content: "安全降级纯文本".into(),
                },
            ],
            message_source::USER,
        )
        .await
        .expect("send_chat");
    wait_for_completed(&mut rx, &sid, &reply.run_id).await;

    let req = captured.lock().unwrap().last().cloned().unwrap();
    assert!(
        !req.raw_body.contains("SUPER_SECRET_DISK_PAYLOAD")
            && !req.raw_body.contains(&secret_b64),
        "traversal media refs must NEVER leak arbitrary disk files!"
    );
    let user_msg = req.body["messages"]
        .as_array()
        .unwrap()
        .iter()
        .rev()
        .find(|m| m["role"] == "user")
        .unwrap();
    assert_eq!(
        user_msg["content"],
        Value::String("安全降级纯文本".to_string()),
        "invalid/missing images must degrade cleanly while preserving user text"
    );

    // 边界反例：仅带缺失图片、无文字时，须回落非空占位文本，绝不发空 content: []
    let (sid2, reply2) = kernel
        .send_chat(
            None,
            &NewChatDto {
                model_id: "m-sec".into(),
                ..NewChatDto::default()
            },
            vec![ChatMessagePart::Image {
                url: "media_nonexistent.png".into(),
            }],
            message_source::USER,
        )
        .await
        .expect("send_chat image-only");
    wait_for_completed(&mut rx, &sid2, &reply2.run_id).await;

    let req2 = captured.lock().unwrap().last().cloned().unwrap();
    let user_msg2 = req2.body["messages"]
        .as_array()
        .unwrap()
        .iter()
        .rev()
        .find(|m| m["role"] == "user")
        .unwrap();
    assert_eq!(
        user_msg2["content"],
        Value::String("[图片附件不可用或已删除]".to_string()),
        "image-only message with missing ref must fall back to non-empty placeholder"
    );

    let _ = std::fs::remove_dir_all(&root);
}

#[tokio::test]
async fn mid_turn_steer_with_media_ref_resolves_image_for_next_step() {
    let dir = std::env::temp_dir().join(format!("mio-wire-steer-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
    let kernel = AgentKernel::with_data_dir(db, dir.clone());
    let media_ref = publish_test_png(&kernel, None);

    let entered = Arc::new(Notify::new());
    let release = Arc::new(Notify::new());
    let (base_url, captured) =
        spawn_capture_llm(ProviderType::OpenAI, Some((entered.clone(), release.clone()))).await;
    seed_model(&kernel, "p-st", "m-st", ProviderType::OpenAI, &base_url);

    let mut rx = kernel.subscribe_events();
    let (sid, reply) = kernel
        .send_chat(
            None,
            &NewChatDto {
                model_id: "m-st".into(),
                ..NewChatDto::default()
            },
            vec![ChatMessagePart::Text {
                content: "先随便说一句".into(),
            }],
            message_source::USER,
        )
        .await
        .unwrap();

    tokio::time::timeout(Duration::from_secs(5), entered.notified())
        .await
        .expect("step 1 should enter streaming");

    // 回合中途插话携带内部媒体引用（绕过 assemble()，直入 SessionInbox -> AgentLoop -> stream）
    let steered = kernel
        .enqueue_steer(
            &sid,
            vec![
                ChatMessagePart::Image {
                    url: media_ref.clone(),
                },
                ChatMessagePart::Text {
                    content: "补充看这张图".into(),
                },
            ],
            message_source::USER,
        )
        .await;
    assert!(steered, "mid-turn steer must be accepted while step 1 runs");
    release.notify_waiters();

    wait_for_completed(&mut rx, &sid, &reply.run_id).await;

    let reqs = captured.lock().unwrap().clone();
    assert!(
        reqs.len() >= 2,
        "expected at least 2 LLM requests (initial + steer), got {}",
        reqs.len()
    );
    let step2 = reqs.last().unwrap();
    let steer_msg = step2.body["messages"]
        .as_array()
        .unwrap()
        .iter()
        .rev()
        .find(|m| m["role"] == "user")
        .expect("steer user message in step 2");
    let parts = steer_msg["content"]
        .as_array()
        .expect("steer message content must be multipart array");
    let img_url = parts
        .iter()
        .find(|p| p["type"] == "image_url")
        .and_then(|p| p["image_url"]["url"].as_str())
        .expect("steer message must carry resolved image_url");
    assert_eq!(decode_data_png(img_url), TINY_PNG);

    let _ = std::fs::remove_dir_all(&dir);
}
