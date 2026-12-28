use base64::Engine;
use mio_llm::util::{encode_image_inline, image_url_for_openai};
use mio_llm::{format_for, ChatStreamRequest, PromptImage, PromptMessage};
use mio_model::{Provider, ProviderKind, ProviderType};
use serde_json::Value;
use std::collections::BTreeMap;

/// Minimal valid 1x1 transparent PNG bytes.
const TINY_PNG: &[u8] = &[
    0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, // PNG signature
    0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52, // IHDR chunk
    0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01, // 1x1
    0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, 0xC4, 0x89, // RGBA + CRC
    0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41, 0x54, // IDAT
    0x78, 0x9C, 0x63, 0x00, 0x01, 0x00, 0x00, 0x05, 0x00, 0x01,
    0x0D, 0x0A, 0x2D, 0xB4, // IDAT CRC
    0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44, // IEND
    0xAE, 0x42, 0x60, 0x82,
];

fn make_request(provider_type: ProviderType, model_id: &str, img: PromptImage) -> ChatStreamRequest {
    let mut user_msg = PromptMessage::text("user", "请描述这张图片");
    user_msg.images.push(img);
    ChatStreamRequest {
        messages: vec![PromptMessage::text("system", "You are Mio."), user_msg],
        model_id: model_id.to_string(),
        provider: Provider {
            id: "p-test".into(),
            name: "Test".into(),
            provider_type,
            base_url: String::new(),
            api_key: "sk-test".into(),
            path: String::new(),
            enabled: true,
            kind: ProviderKind::Model,
            thinking_passback: true,
            protocol_config: String::new(),
        },
        max_tokens: Some(1024),
        tools: Vec::new(),
        temperature: None,
        top_p: None,
        extra_body: None,
        extra_headers: BTreeMap::new(),
        video_input_format: None,
        native_web_search: None,
        disable_tool_calls: false,
        stream: true,
        resolved_profile: None,
        server_state_resume: None,
    }
}

#[test]
fn all_four_formatters_emit_image_blocks_when_base64_and_mime_are_populated() {
    let expected_b64 = base64::engine::general_purpose::STANDARD.encode(TINY_PNG);
    let expected_data_uri = format!("data:image/png;base64,{expected_b64}");

    for raw_ref in [
        "media_0123456789abcdef.png",
        "mio-image://v1/media_0123456789abcdef.png",
        "/api/v1/media/content?ref=media_0123456789abcdef.png&sig=open",
    ] {
        let img = PromptImage {
            url: raw_ref.to_string(),
            mime_type: Some("image/png".to_string()),
            base64_data: Some(expected_b64.clone()),
        };

        // 1. OpenAI Chat Completions
        let openai = format_for(ProviderType::OpenAI)
            .build_request(&make_request(ProviderType::OpenAI, "gpt-4o", img.clone()));
        let oai_parts = openai.body["messages"][1]["content"]
            .as_array()
            .expect("OpenAI content must be multipart array");
        assert!(
            oai_parts.iter().any(|p| p["type"] == "image_url"
                && p["image_url"]["url"].as_str() == Some(expected_data_uri.as_str())),
            "OpenAI formatter missing image_url for {raw_ref}: {}",
            openai.body
        );

        // 2. OpenAI Responses API
        let resp = format_for(ProviderType::OpenAIResponses).build_request(&make_request(
            ProviderType::OpenAIResponses,
            "gpt-5",
            img.clone(),
        ));
        let resp_parts = resp.body["input"][1]["content"]
            .as_array()
            .expect("Responses content must be multipart array");
        assert!(
            resp_parts.iter().any(|p| p["type"] == "input_image"
                && p["image_url"].as_str() == Some(expected_data_uri.as_str())),
            "Responses formatter missing input_image for {raw_ref}: {}",
            resp.body
        );

        // 3. Claude Messages API
        let claude = format_for(ProviderType::Claude).build_request(&make_request(
            ProviderType::Claude,
            "claude-sonnet-4-5",
            img.clone(),
        ));
        let claude_parts = claude.body["messages"][0]["content"]
            .as_array()
            .expect("Claude content must be multipart array");
        assert!(
            claude_parts.iter().any(|p| p["type"] == "image"
                && p["source"]["type"] == "base64"
                && p["source"]["media_type"] == "image/png"
                && p["source"]["data"].as_str() == Some(expected_b64.as_str())),
            "Claude formatter missing image block for {raw_ref}: {}",
            claude.body
        );

        // 4. Google Gemini API
        let gemini = format_for(ProviderType::Google).build_request(&make_request(
            ProviderType::Google,
            "gemini-2.5-pro",
            img,
        ));
        let gem_parts = gemini.body["contents"][0]["parts"]
            .as_array()
            .expect("Gemini parts must be array");
        assert!(
            gem_parts.iter().any(|p| p["inlineData"]["mimeType"] == "image/png"
                && p["inlineData"]["data"].as_str() == Some(expected_b64.as_str())),
            "Gemini formatter missing inlineData for {raw_ref}: {}",
            gemini.body
        );
    }
}

#[test]
fn encode_image_inline_rejects_relative_and_parent_traversal_paths_even_if_file_exists() {
    // 准备一个真实存在的文件，构造含 `..` 穿越与相对路径样本，确保绝不读盘泄露
    let dir = std::env::temp_dir().join(format!("mio-llm-sec-{}", uuid::Uuid::new_v4()));
    let sub = dir.join("sub");
    std::fs::create_dir_all(&sub).unwrap();
    let secret_file = dir.join("secret.txt");
    std::fs::write(&secret_file, b"TOP_SECRET_VALUE").unwrap();
    let valid_png = dir.join("valid.png");
    std::fs::write(&valid_png, TINY_PNG).unwrap();

    // 反例 1：绝对路径但含 `..` 父目录穿越，必须拒收
    let abs_traversal = sub.join("..").join("secret.txt");
    let img_abs_trav = PromptImage {
        url: abs_traversal.to_string_lossy().to_string(),
        mime_type: None,
        base64_data: None,
    };
    assert!(
        encode_image_inline(&img_abs_trav).is_none(),
        "absolute path containing ParentDir '..' must be rejected"
    );
    assert!(image_url_for_openai(&img_abs_trav).is_none());

    // 反例 2：相对路径（Cargo.toml 在当前 crate 根目录真实存在），必须拒收
    let img_rel = PromptImage {
        url: "Cargo.toml".to_string(),
        mime_type: None,
        base64_data: None,
    };
    assert!(
        encode_image_inline(&img_rel).is_none(),
        "relative path 'Cargo.toml' must never be read as an image"
    );
    assert!(image_url_for_openai(&img_rel).is_none());

    // 反例 3：媒体引用形态的路径穿越
    for bad in [
        "media_../../secret.txt",
        "mio-image://v1/../../secret.txt",
        "/api/v1/media/content?ref=../../secret.txt",
        "data:image/png;base64,",
    ] {
        let img = PromptImage {
            url: bad.to_string(),
            mime_type: None,
            base64_data: None,
        };
        assert!(
            encode_image_inline(&img).is_none(),
            "bad ref '{bad}' must return None"
        );
    }

    // 正例边界：规范绝对 PNG 路径可正常读取并按魔数嗅探为 image/png
    let img_ok = PromptImage {
        url: valid_png.to_string_lossy().to_string(),
        mime_type: None,
        base64_data: None,
    };
    let (mime, b64) = encode_image_inline(&img_ok).expect("valid absolute png must encode");
    assert_eq!(mime, "image/png");
    let decoded = base64::engine::general_purpose::STANDARD
        .decode(b64)
        .unwrap();
    assert_eq!(decoded, TINY_PNG);

    let oai = format_for(ProviderType::OpenAI)
        .build_request(&make_request(ProviderType::OpenAI, "gpt-4o", img_abs_trav));
    let content = &oai.body["messages"][1]["content"];
    assert_eq!(
        content,
        &Value::String("请描述这张图片".to_string()),
        "rejected traversal image must cleanly degrade to plain text without leaking bytes"
    );

    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn all_five_formatters_invoke_per_instance_host_image_encoder_including_interactions() {
    use mio_llm::util::HostImageEncoderFn;
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::sync::Arc;

    const JPEG_OUT: &[u8] = &[0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, b'M', b'I', b'O', 0x01];
    let expected_b64 = base64::engine::general_purpose::STANDARD.encode(JPEG_OUT);
    let expected_data_uri = format!("data:image/jpeg;base64,{expected_b64}");

    let dir = std::env::temp_dir().join(format!("mio-llm-5fmt-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let valid_png = dir.join("pic.png");
    std::fs::write(&valid_png, TINY_PNG).unwrap();

    let calls = Arc::new(AtomicUsize::new(0));
    let calls_ref = Arc::clone(&calls);
    let encoder: HostImageEncoderFn = Arc::new(move |_path, max_edge, max_pixels, quality| {
        assert_eq!((max_edge, max_pixels, quality), (1568, 2_000_000, 85));
        calls_ref.fetch_add(1, Ordering::SeqCst);
        Some(("image/jpeg".to_string(), JPEG_OUT.to_vec()))
    });

    let img = PromptImage {
        url: valid_png.to_string_lossy().to_string(),
        mime_type: None,
        base64_data: None,
    };

    // 1. OpenAI Chat
    let openai = format_for(ProviderType::OpenAI).build_request_with_encoder(
        &make_request(ProviderType::OpenAI, "gpt-4o", img.clone()),
        Some(&encoder),
    );
    assert!(openai.body["messages"][1]["content"]
        .as_array()
        .unwrap()
        .iter()
        .any(|p| p["image_url"]["url"].as_str() == Some(expected_data_uri.as_str())));

    // 2. OpenAI Responses
    let resp = format_for(ProviderType::OpenAIResponses).build_request_with_encoder(
        &make_request(ProviderType::OpenAIResponses, "gpt-5", img.clone()),
        Some(&encoder),
    );
    assert!(resp.body["input"][1]["content"]
        .as_array()
        .unwrap()
        .iter()
        .any(|p| p["image_url"].as_str() == Some(expected_data_uri.as_str())));

    // 3. Claude Messages
    let claude = format_for(ProviderType::Claude).build_request_with_encoder(
        &make_request(ProviderType::Claude, "claude-sonnet-4-5", img.clone()),
        Some(&encoder),
    );
    assert!(claude.body["messages"][0]["content"]
        .as_array()
        .unwrap()
        .iter()
        .any(|p| p["source"]["media_type"] == "image/jpeg"
            && p["source"]["data"].as_str() == Some(expected_b64.as_str())));

    // 4. Google Gemini generateContent
    let gemini = format_for(ProviderType::Google).build_request_with_encoder(
        &make_request(ProviderType::Google, "gemini-2.5-pro", img.clone()),
        Some(&encoder),
    );
    assert!(gemini.body["contents"][0]["parts"]
        .as_array()
        .unwrap()
        .iter()
        .any(|p| p["inlineData"]["mimeType"] == "image/jpeg"
            && p["inlineData"]["data"].as_str() == Some(expected_b64.as_str())));

    // 5. Google Gemini Interactions
    let inter = format_for(ProviderType::GeminiInteractions).build_request_with_encoder(
        &make_request(ProviderType::GeminiInteractions, "gemini-2.5-pro", img),
        Some(&encoder),
    );
    let inter_turns = inter.body["input"]
        .as_array()
        .expect("Interactions input must be array");
    let inter_parts = inter_turns[0]["content"]
        .as_array()
        .expect("Interactions turn content must be multipart array");
    assert!(
        inter_parts
            .iter()
            .any(|p| p["type"] == "image"
                && p["mime_type"] == "image/jpeg"
                && p["data"].as_str() == Some(expected_b64.as_str())),
        "GeminiInteractions missing encoded image: {}",
        inter.body
    );

    assert_eq!(calls.load(Ordering::SeqCst), 5);
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn concurrent_llm_clients_with_distinct_host_image_encoders_never_cross_talk() {
    use mio_llm::util::HostImageEncoderFn;
    use mio_llm::LlmClient;
    use std::sync::{Arc, Barrier};

    const JPEG_A: &[u8] = &[0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, b'A', b'A', b'A', 0xAA];
    const JPEG_C: &[u8] = &[0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, b'C', b'C', b'C', 0xCC];
    let b64_a = base64::engine::general_purpose::STANDARD.encode(JPEG_A);
    let b64_png = base64::engine::general_purpose::STANDARD.encode(TINY_PNG);
    let b64_c = base64::engine::general_purpose::STANDARD.encode(JPEG_C);

    let dir = std::env::temp_dir().join(format!("mio-llm-conc-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let valid_png = dir.join("shared.png");
    std::fs::write(&valid_png, TINY_PNG).unwrap();

    let enc_a: HostImageEncoderFn =
        Arc::new(|_p, _e, _px, _q| Some(("image/jpeg".to_string(), JPEG_A.to_vec())));
    let enc_c: HostImageEncoderFn =
        Arc::new(|_p, _e, _px, _q| Some(("image/jpeg".to_string(), JPEG_C.to_vec())));

    let client_a = LlmClient::new().unwrap().with_host_image_encoder(Some(enc_a));
    let client_b = LlmClient::new().unwrap().with_host_image_encoder(None);
    let client_c = LlmClient::new().unwrap().with_host_image_encoder(Some(enc_c));

    let barrier = Arc::new(Barrier::new(3));
    let specs: Vec<(LlmClient, String, String)> = vec![
        (client_a, "image/jpeg".to_string(), b64_a),
        (client_b, "image/png".to_string(), b64_png),
        (client_c, "image/jpeg".to_string(), b64_c),
    ];

    let handles: Vec<_> = specs
        .into_iter()
        .map(|(client, exp_mime, exp_b64)| {
            let png_url = valid_png.to_string_lossy().to_string();
            let bar = Arc::clone(&barrier);
            std::thread::spawn(move || {
                bar.wait();
                for _ in 0..50 {
                    let req = make_request(
                        ProviderType::Claude,
                        "claude-sonnet-4-5",
                        PromptImage {
                            url: png_url.clone(),
                            mime_type: None,
                            base64_data: None,
                        },
                    );
                    let fmt = client.registry().resolve(&req).unwrap();
                    let spec = fmt.build_request_with_encoder(&req, client.host_image_encoder());
                    let parts = spec.body["messages"][0]["content"].as_array().unwrap();
                    let img_blk = parts.iter().find(|p| p["type"] == "image").unwrap();
                    assert_eq!(img_blk["source"]["media_type"].as_str(), Some(exp_mime.as_str()));
                    assert_eq!(img_blk["source"]["data"].as_str(), Some(exp_b64.as_str()));
                }
            })
        })
        .collect();

    for h in handles {
        h.join().expect("worker thread must succeed without cross-talk");
    }

    let _ = std::fs::remove_dir_all(&dir);
}
