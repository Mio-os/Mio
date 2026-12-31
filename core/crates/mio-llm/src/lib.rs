//! 五家大模型协议流式适配与瞬态重试引擎（OpenAI Chat / OpenAI Responses / Claude / Gemini / Gemini Interactions）。

pub mod client;
pub mod comfy_graph;
pub mod embeddings;
pub mod format;
pub mod headers;
pub mod media_io;
pub mod multimodal;
pub mod multimodal_comfy;
pub mod multimodal_video;
pub mod retry;
pub mod sse;
pub(crate) mod ssrf;
pub mod types;
pub mod url_validate;
pub mod util;
pub mod voice_asr;
pub mod voice_tts;
pub mod voice_tts_parse;

pub use mio_http::traced_http;
pub use mio_http::wire_trace;

pub use client::{classify_reqwest_error, LlmClient};
pub use embeddings::{EmbeddingInputType, RerankItem};
pub use format::{
    format_for, replay_sse_lines, ChatStreamFormat, HttpRequestSpec, ProtocolRegistry,
    StreamDriver, TransportRequest,
};
pub use headers::{auth_headers, auth_headers_for_profile, ANTHROPIC_VERSION};
pub use retry::{
    classify_retry, is_spend_limit_error, parse_should_retry_header, retry_reason, LlmRetryConfig,
    RetryDecision, DEFAULT_FIRST_BYTE_TIMEOUT, DEFAULT_STREAM_IDLE_TIMEOUT,
};
pub use sse::{assemble_sse_events, SseEvent, SseFrame, SseLineAssembler};
pub use ssrf::{validate_outbound_url_async, validate_outbound_url_sync};
pub use traced_http::{
    format_reqwest_error, TracedHttpClient, TracedHttpError, TracedRequestBuilder, TracedResponse,
};
pub use types::{
    BlockKind, ChatStreamEvent, ChatStreamRequest, LlmError, NativeBlock, PromptImage,
    PromptMessage, PromptVideo, ReportedTokens, ServerStateResume, TokenUsage, ToolCall,
    ToolDefinition,
};
pub use url_validate::{validate_http_url, validate_optional_http_url};
pub use util::{
    evict_historical_images, evict_historical_images_hysteresis, HISTORICAL_IMAGE_HIGH_WATER,
    HISTORICAL_IMAGE_LOW_WATER, MAX_HISTORICAL_IMAGES,
};
pub use wire_trace::{
    extract_error_detail, format_http_error, format_http_error_for_domain,
    http_failure_message_for_domain, is_textual_content_type, mask_sensitive_url, HttpErrorDomain,
    HttpWireTrace, SharedWireTrace, WireLogObserver, MAX_ERROR_BODY_BYTES,
};

pub const CRATE_NAME: &str = "mio-llm";

#[cfg(test)]
mod tests {
    use super::*;
    use axum::body::Body;
    use axum::http::{header, StatusCode};
    use axum::response::{IntoResponse, Response};
    use axum::routing::post;
    use axum::Router;
    use mio_model::{Provider, ProviderKind, ProviderType};
    use serde_json::{json, Map};
    use std::collections::BTreeMap;
    use std::sync::atomic::{AtomicU32, Ordering};
    use std::sync::Arc;
    use std::time::Duration;
    use tokio::net::TcpListener;
    use tokio_util::sync::CancellationToken;

    fn sample_provider(provider_type: ProviderType, base_url: &str) -> Provider {
        Provider {
            id: "prov-1".into(),
            name: "Test".into(),
            provider_type,
            base_url: base_url.into(),
            api_key: "  sk-test-key  ".into(),
            path: String::new(),
            enabled: true,
            kind: ProviderKind::Model,
            thinking_passback: true,
            protocol_config: String::new(),
        }
    }

    fn sample_request(provider_type: ProviderType, model_id: &str) -> ChatStreamRequest {
        ChatStreamRequest {
            messages: vec![
                PromptMessage::text("system", "You are Mio."),
                PromptMessage::text("user", "Hello"),
            ],
            model_id: model_id.into(),
            provider: sample_provider(provider_type, ""),
            max_tokens: Some(1024),
            tools: vec![ToolDefinition {
                name: "get_weather".into(),
                description: "Get weather".into(),
                input_schema: json!({
                    "type": "object",
                    "properties": { "city": { "type": "string" } },
                    "required": ["city"]
                }),
            }],
            temperature: Some(0.5),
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
    fn openai_request_and_sse_replay_with_thinking_and_tools() {
        let mut req = sample_request(ProviderType::OpenAI, "deepseek-reasoner");
        let mut extra = Map::new();
        extra.insert("model".into(), json!("hacked-model"));
        extra.insert("presence_penalty".into(), json!(0.2));
        req.extra_body = Some(extra);

        let spec = format_for(ProviderType::OpenAI).build_request(&req);
        assert_eq!(spec.url, "https://api.openai.com/v1/chat/completions");
        assert!(spec
            .headers
            .iter()
            .any(|(k, v)| k == "Authorization" && v == "Bearer sk-test-key"));
        assert_eq!(spec.body["model"], "deepseek-reasoner");
        assert_eq!(spec.body["max_completion_tokens"], 1024);
        assert!(spec.body.get("max_tokens").is_none());
        assert_eq!(spec.body["presence_penalty"], 0.2);

        let sse = concat!(
            r#"data: {"choices":[{"delta":{"reasoning_content":"先分析问题"},"finish_reason":null}]}"#, "\n\n",
            r#"data: {"choices":[{"delta":{"content":"好的，我来查天气。","tool_calls":[{"index":0,"id":"call_1","function":{"name":"get_","arguments":"{\"ci"}}]},"finish_reason":null}]}"#, "\n\n",
            r#"data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"name":"weather","arguments":"ty\":\"Beijing\"}"}}]},"finish_reason":"tool_calls"}]}"#, "\n\n",
            r#"data: {"choices":[],"usage":{"prompt_tokens":120,"completion_tokens":45,"prompt_tokens_details":{"cached_tokens":64}}}"#, "\n\n",
            "data: [DONE]\n\n",
        );
        let events = replay_sse_lines(ProviderType::OpenAI, sse);
        assert_eq!(
            events[0],
            ChatStreamEvent::ThinkingDelta("先分析问题".into())
        );
        // 文本尾巴必须在 ToolCallStart 之前到达
        assert_eq!(
            events[1],
            ChatStreamEvent::TextDelta("好的，我来查天气。".into())
        );
        assert_eq!(
            events[2],
            ChatStreamEvent::ToolCallStart {
                index: 0,
                id: Some("call_1".into()),
                name: "get_".into(),
            }
        );
        let streamed_args: String = events
            .iter()
            .filter_map(|e| match e {
                ChatStreamEvent::ToolCallArgsDelta { index: 0, delta, .. } => Some(delta.as_str()),
                _ => None,
            })
            .collect();
        assert_eq!(streamed_args, r#"{"city":"Beijing"}"#);
        let calls = events.iter().find_map(|e| match e {
            ChatStreamEvent::ToolCalls(c) => Some(c.clone()),
            _ => None,
        });
        let calls = calls.expect("expected ToolCalls");
        assert_eq!(calls.len(), 1);
        assert_eq!(calls[0].id, "call_1");
        assert_eq!(calls[0].name, "get_weather");
        assert_eq!(calls[0].arguments["city"], "Beijing");

        let done = events.last().unwrap();
        match done {
            ChatStreamEvent::Done { usage: Some(u), .. } => {
                assert_eq!(u.prompt_tokens, 120);
                assert_eq!(u.cached_tokens, 64);
                assert_eq!(u.completion_tokens, 45);
            }
            other => panic!("expected Done with usage, got {other:?}"),
        }
    }

    #[test]
    fn openai_responses_sse_replay_encrypted_reasoning_and_tool_call() {
        let req = sample_request(ProviderType::OpenAIResponses, "gpt-5");
        let spec = format_for(ProviderType::OpenAIResponses).build_request(&req);
        assert_eq!(spec.url, "https://api.openai.com/v1/responses");
        assert_eq!(spec.body["store"], false);
        assert_eq!(spec.body["max_output_tokens"], 1024);

        let sse = concat!(
            r#"data: {"type":"response.reasoning_summary_text.delta","delta":"推理摘要"}"#, "\n\n",
            r#"data: {"type":"response.output_item.done","output_index":0,"item":{"type":"reasoning","id":"rs_1","summary":[],"encrypted_content":"enc_abc123"}}"#, "\n\n",
            r#"data: {"type":"response.output_text.delta","delta":"正在查询"}"#, "\n\n",
            r#"data: {"type":"response.output_item.added","output_index":1,"item":{"type":"function_call","call_id":"fc_9","name":"get_weather","arguments":""}}"#, "\n\n",
            r#"data: {"type":"response.function_call_arguments.delta","output_index":1,"delta":"{\"city\":\"Shanghai\"}"}"#, "\n\n",
            r#"data: {"type":"response.completed","response":{"usage":{"input_tokens":80,"output_tokens":30,"input_tokens_details":{"cached_tokens":20}}}}"#, "\n\n",
        );
        let events = replay_sse_lines(ProviderType::OpenAIResponses, sse);
        assert!(events
            .iter()
            .any(|e| matches!(e, ChatStreamEvent::ThinkingDelta(t) if t == "推理摘要")));
        assert!(events
            .iter()
            .any(|e| matches!(e, ChatStreamEvent::TextDelta(t) if t == "正在查询")));
        assert!(events.iter().any(|e| matches!(
            e,
            ChatStreamEvent::ToolCallStart { name, .. } if name == "get_weather"
        )));
        assert!(events.iter().any(|e| matches!(
            e,
            ChatStreamEvent::ToolCallArgsDelta { delta, .. } if delta.contains("Shanghai")
        )));
        let nb = events.iter().find_map(|e| match e {
            ChatStreamEvent::NativeBlockReceived(b) => Some(b.clone()),
            _ => None,
        });
        let nb = nb.expect("expected encrypted reasoning native block");
        assert_eq!(nb.protocol, ProviderType::OpenAIResponses);
        assert_eq!(nb.payload["encrypted_content"], "enc_abc123");
    }

    #[test]
    fn claude_request_merges_trailing_system_and_preserves_thinking_signature_and_usage() {
        let mut req = sample_request(ProviderType::Claude, "claude-sonnet-4-5");
        req.messages.push(PromptMessage::text("assistant", "Hi!"));
        req.messages
            .push(PromptMessage::text("system", "Dynamic reminder"));
        req.messages.push(PromptMessage::text("user", "Follow up"));
        let mut extra = Map::new();
        extra.insert(
            "thinking".into(),
            json!({ "type": "enabled", "budget_tokens": 2048, "display": "updates" }),
        );
        req.extra_body = Some(extra);

        let spec = format_for(ProviderType::Claude).build_request(&req);
        assert_eq!(spec.url, "https://api.anthropic.com/v1/messages");
        assert!(spec
            .headers
            .iter()
            .any(|(k, v)| k == "anthropic-beta" && v == "thinking-display-updates-2026-08-18"));
        assert_eq!(spec.body["system"], "You are Mio.");
        // 动态尾部 system + 后续 user 被合并为同一条 role=user，避免 Claude 400
        let msgs = spec.body["messages"].as_array().unwrap();
        assert_eq!(msgs.len(), 3);
        assert_eq!(msgs[2]["role"], "user");
        assert_eq!(msgs[2]["content"].as_array().unwrap().len(), 2);

        let sse = concat!(
            r#"data: {"type":"message_start","message":{"usage":{"input_tokens":10,"cache_read_input_tokens":90,"cache_creation_input_tokens":50}}}"#, "\n\n",
            r#"data: {"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}"#, "\n\n",
            r#"data: {"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"深度思考中"}}"#, "\n\n",
            r#"data: {"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"sig_xyz"}}"#, "\n\n",
            r#"data: {"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}"#, "\n\n",
            r#"data: {"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"最终答案"}}"#, "\n\n",
            r#"data: {"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":25}}"#, "\n\n",
            r#"data: {"type":"message_stop"}"#, "\n\n",
        );
        let events = replay_sse_lines(ProviderType::Claude, sse);
        assert!(events
            .iter()
            .any(|e| matches!(e, ChatStreamEvent::ThinkingDelta(t) if t == "深度思考中")));
        assert!(events
            .iter()
            .any(|e| matches!(e, ChatStreamEvent::TextDelta(t) if t == "最终答案")));
        assert!(events.iter().any(|e| matches!(
            e,
            ChatStreamEvent::ContentOrder(o) if o == &vec![BlockKind::Native, BlockKind::Text]
        )));
        let nb = events
            .iter()
            .find_map(|e| match e {
                ChatStreamEvent::NativeBlockReceived(b) => Some(b),
                _ => None,
            })
            .expect("expected Claude thinking block");
        assert_eq!(nb.payload["signature"], "sig_xyz");
        assert_eq!(nb.payload["thinking"], "深度思考中");

        match events.last().unwrap() {
            ChatStreamEvent::Done { usage: Some(u), .. } => {
                // exclusive_input = true => 10 + 90 + 50 = 150
                assert_eq!(u.prompt_tokens, 150);
                assert_eq!(u.cached_tokens, 90);
                assert_eq!(u.completion_tokens, 25);
            }
            other => panic!("expected Done with merged usage, got {other:?}"),
        }
    }

    #[test]
    fn gemini_request_and_sse_replay_with_thought_signature() {
        let req = sample_request(ProviderType::Google, "gemini-3-pro");
        let spec = format_for(ProviderType::Google).build_request(&req);
        assert_eq!(
            spec.url,
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-3-pro:streamGenerateContent?alt=sse"
        );
        assert!(spec
            .headers
            .iter()
            .any(|(k, v)| k == "x-goog-api-key" && v == "sk-test-key"));

        let sse = concat!(
            r#"data: {"candidates":[{"content":{"parts":[{"text":"思考步骤","thought":true}]}}]}"#, "\n\n",
            r#"data: {"candidates":[{"content":{"parts":[{"text":"准备查天气"},{"functionCall":{"id":"g_call_1","name":"get_weather","args":{"city":"Shenzhen"}},"thoughtSignature":"ts_999"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":40,"candidatesTokenCount":12,"cachedContentTokenCount":8}}"#, "\n\n",
        );
        let events = replay_sse_lines(ProviderType::Google, sse);
        assert_eq!(events[0], ChatStreamEvent::ThinkingDelta("思考步骤".into()));
        assert_eq!(events[1], ChatStreamEvent::TextDelta("准备查天气".into()));
        assert_eq!(
            events[2],
            ChatStreamEvent::ToolCallStart {
                index: 0,
                id: Some("g_call_1".into()),
                name: "get_weather".into(),
            }
        );
        let calls = events
            .iter()
            .find_map(|e| match e {
                ChatStreamEvent::ToolCalls(c) => Some(c),
                _ => None,
            })
            .expect("expected ToolCalls");
        assert_eq!(calls[0].id, "g_call_1");
        assert_eq!(calls[0].thought_signature.as_deref(), Some("ts_999"));
        assert_eq!(calls[0].arguments["city"], "Shenzhen");
    }

    #[test]
    fn truncated_finish_reason_rejects_tool_calls() {
        let sse = concat!(
            r#"data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"rm","arguments":"{\"a\":1}"}}]},"finish_reason":"length"}]}"#, "\n\n",
            "data: [DONE]\n\n",
        );
        let events = replay_sse_lines(ProviderType::OpenAI, sse);
        assert!(!events
            .iter()
            .any(|e| matches!(e, ChatStreamEvent::ToolCalls(_))));
        assert!(matches!(
            events.last(),
            Some(ChatStreamEvent::Failed { message, .. }) if message.contains("length")
        ));
    }

    #[test]
    fn retry_policy_rules_match_jvm() {
        let cfg = LlmRetryConfig::default();
        let err_401 = LlmError::HttpStatus {
            status_code: 401,
            message: "auth".into(),
            retry_after_ms: None,
            should_retry: None,
            body: None,
        };
        assert_eq!(classify_retry(&err_401, false, 0, &cfg), RetryDecision::Stop);

        let err_429 = LlmError::HttpStatus {
            status_code: 429,
            message: "rate limit".into(),
            retry_after_ms: Some(5000),
            should_retry: None,
            body: None,
        };
        match classify_retry(&err_429, false, 0, &cfg) {
            RetryDecision::Retry(d) => assert!(d >= Duration::from_millis(3500)),
            RetryDecision::Stop => panic!("429 before content must retry"),
        }
        // 已发出内容后禁止重试
        assert_eq!(classify_retry(&err_429, true, 0, &cfg), RetryDecision::Stop);
        // 超过重试次数停止（默认 max_retries = 5）
        assert_eq!(classify_retry(&err_429, false, cfg.max_retries, &cfg), RetryDecision::Stop);

        // 非法 Base URL 永不重试
        let err_url = LlmError::InvalidUrl("relative URL without a base".into());
        assert_eq!(classify_retry(&err_url, false, 0, &cfg), RetryDecision::Stop);
        assert_eq!(retry_reason(&err_url), "Base URL 格式无效");
    }

    #[tokio::test]
    async fn classify_reqwest_error_distinguishes_invalid_url_builder_error_from_network() {
        let client = reqwest::Client::builder().no_proxy().build().unwrap();
        let raw_err = client
            .post("not-a-url-at-all/chat/completions")
            .send()
            .await
            .expect_err("malformed URL must fail reqwest builder");
        assert!(raw_err.is_builder(), "expected builder error, got {raw_err:?}");
        let classified = classify_reqwest_error(raw_err);
        assert!(
            matches!(classified, LlmError::InvalidUrl(_)),
            "builder error must map to LlmError::InvalidUrl, got {classified:?}"
        );
        let msg = classified.to_string();
        assert!(msg.contains("Base URL 格式无效"), "unexpected display: {msg}");
        assert!(!msg.contains("网络断开"), "must never disguise invalid URL as network error: {msg}");
    }

    #[tokio::test]
    async fn live_mock_server_retries_429_and_streams_sse() {
        let attempts = Arc::new(AtomicU32::new(0));
        let counter = attempts.clone();

        let app = Router::new().route(
            "/chat/completions",
            post(move || {
                let counter = counter.clone();
                async move {
                    let n = counter.fetch_add(1, Ordering::SeqCst);
                    if n == 0 {
                        return Response::builder()
                            .status(StatusCode::TOO_MANY_REQUESTS)
                            .header("Retry-After", "0")
                            .body(Body::from("rate limited"))
                            .unwrap();
                    }
                    let sse = concat!(
                        "data: {\"choices\":[{\"delta\":{\"content\":\"你好\"},\"finish_reason\":null}]}\n\n",
                        "data: {\"choices\":[{\"delta\":{\"content\":\"，世界\"},\"finish_reason\":\"stop\"}]}\n\n",
                        "data: [DONE]\n\n"
                    );
                    Response::builder()
                        .status(StatusCode::OK)
                        .header(header::CONTENT_TYPE, "text/event-stream")
                        .body(Body::from(sse))
                        .unwrap()
                        .into_response()
                }
            }),
        );

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            axum::serve(listener, app).await.unwrap();
        });

        let mut req = sample_request(ProviderType::OpenAI, "gpt-4o-mini");
        req.provider.base_url = format!("http://{addr}");

        let client = LlmClient::new()
            .unwrap()
            .with_timeouts(Duration::from_secs(5), Duration::from_secs(5));
        let retry_cfg = LlmRetryConfig {
            backoff_base_ms: 20,
            backoff_cap_ms: 50,
            ..LlmRetryConfig::default()
        };

        let mut rx = client.stream(req, CancellationToken::new(), retry_cfg);
        let mut texts = String::new();
        let mut saw_done = false;
        while let Some(ev) = rx.recv().await {
            match ev {
                ChatStreamEvent::TextDelta(t) => texts.push_str(&t),
                ChatStreamEvent::Done { .. } => saw_done = true,
                ChatStreamEvent::Failed { message, .. } => panic!("unexpected failure: {message}"),
                _ => {}
            }
        }
        assert_eq!(attempts.load(Ordering::SeqCst), 2);
        assert_eq!(texts, "你好，世界");
        assert!(saw_done);
    }

    #[tokio::test]
    async fn live_mock_server_cancellation_aborts_immediately() {
        let app = Router::new().route(
            "/chat/completions",
            post(|| async {
                tokio::time::sleep(Duration::from_secs(10)).await;
                StatusCode::OK
            }),
        );

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            axum::serve(listener, app).await.unwrap();
        });

        let mut req = sample_request(ProviderType::OpenAI, "gpt-4o-mini");
        req.provider.base_url = format!("http://{addr}");

        let client = LlmClient::new()
            .unwrap()
            .with_timeouts(Duration::from_secs(10), Duration::from_secs(10));
        let cancel = CancellationToken::new();
        let cancel_clone = cancel.clone();
        tokio::spawn(async move {
            tokio::time::sleep(Duration::from_millis(50)).await;
            cancel_clone.cancel();
        });

        let (tx, _rx) = tokio::sync::mpsc::channel(8);
        let mut emitted = false;
        let res = client
            .stream_once(&req, cancel, &tx, &mut emitted)
            .await;
        assert!(matches!(res, Err(LlmError::Cancelled)));
    }

    #[test]
    fn native_web_search_and_gemini_inline_video_wire_formats() {
        use crate::format::claude::ClaudeFormat;
        use crate::format::gemini::GeminiFormat;
        use crate::format::responses::OpenAiResponsesFormat;
        use crate::format::ChatStreamFormat;
        use mio_model::{NativeWebSearch, VideoInputFormat};

        let tmp_mp4 = std::env::temp_dir().join("mio-llm-test-clip.mp4");
        std::fs::write(&tmp_mp4, b"\x00\x00\x00\x18ftypmp42").unwrap();

        let mut req_g25 = sample_request(ProviderType::Google, "gemini-2.5-flash");
        req_g25.messages[1].videos.push(PromptVideo {
            url: tmp_mp4.to_string_lossy().to_string(),
            mime: "video/mp4".into(),
        });
        req_g25.video_input_format = Some(VideoInputFormat::GeminiInline);
        req_g25.native_web_search = Some(NativeWebSearch::Gemini);

        let spec25 = GeminiFormat.build_request(&req_g25);
        let _ = std::fs::remove_file(&tmp_mp4);
        let tools25 = spec25.body["tools"].as_array().unwrap();
        assert_eq!(tools25.len(), 1);
        assert!(tools25[0].get("google_search").is_some());
        assert!(spec25.body.get("toolConfig").is_none());
        let parts25 = spec25.body["contents"][0]["parts"].as_array().unwrap();
        assert!(parts25
            .iter()
            .any(|p| p["inlineData"]["mimeType"] == "video/mp4"));

        let mut req_g30 = req_g25;
        req_g30.model_id = "gemini-3.0-pro".into();
        req_g30.video_input_format = None;
        let spec30 = GeminiFormat.build_request(&req_g30);
        let tools30 = spec30.body["tools"].as_array().unwrap();
        assert_eq!(tools30.len(), 2);
        assert!(tools30[0].get("google_search").is_some());
        assert!(tools30[1].get("functionDeclarations").is_some());
        assert_eq!(
            spec30.body["toolConfig"]["includeServerSideToolInvocations"],
            json!(true)
        );

        let mut req_resp = sample_request(ProviderType::OpenAIResponses, "gpt-5");
        req_resp.native_web_search = Some(NativeWebSearch::OpenAi);
        let spec_resp = OpenAiResponsesFormat.build_request(&req_resp);
        assert_eq!(spec_resp.body["tools"][0]["type"], "web_search");

        let mut req_claude = sample_request(ProviderType::Claude, "claude-sonnet-4-5");
        req_claude.native_web_search = Some(NativeWebSearch::Claude);
        let spec_claude = ClaudeFormat.build_request(&req_claude);
        assert_eq!(spec_claude.body["tools"][0]["type"], "web_search_20250305");
        assert_eq!(spec_claude.body["tools"][0]["name"], "web_search");
        assert_eq!(spec_claude.body["tools"][0]["max_uses"], 3);
    }

    #[tokio::test]
    async fn single_content_type_header_and_real_wire_trace_capture() {
        use axum::http::HeaderMap;
        use std::sync::Mutex;

        let app = Router::new().route(
            "/chat/completions",
            post(|headers: HeaderMap| async move {
                let ct_count = headers.get_all(header::CONTENT_TYPE).iter().count();
                if ct_count != 1 {
                    return (
                        StatusCode::BAD_REQUEST,
                        format!("Duplicate 'Content-Type' header found (count={ct_count})."),
                    )
                        .into_response();
                }
                let sse = "data: {\"choices\":[{\"delta\":{\"content\":\"OK\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n";
                Response::builder()
                    .status(StatusCode::OK)
                    .header(header::CONTENT_TYPE, "text/event-stream")
                    .body(Body::from(sse))
                    .unwrap()
            }),
        );

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            axum::serve(listener, app).await.unwrap();
        });

        let mut req = sample_request(ProviderType::OpenAI, "minimax-m3.1-flash");
        req.provider.base_url = format!("http://{addr}");
        req.provider.api_key = "nvapi-secret-token-9999".into();

        let client = LlmClient::new().unwrap();
        let trace = Arc::new(Mutex::new(HttpWireTrace::default()));
        let (tx, mut rx) = tokio::sync::mpsc::channel(16);
        let res = client
            .stream_with_retry_traced(
                &req,
                CancellationToken::new(),
                &LlmRetryConfig::default(),
                &tx,
                Some(trace.clone()),
                |_, _, _| {},
            )
            .await;
        assert!(res.is_ok(), "expected 200 OK, got {res:?}");
        drop(tx);
        let mut text = String::new();
        while let Some(ev) = rx.recv().await {
            if let ChatStreamEvent::TextDelta(t) = ev {
                text.push_str(&t);
            }
        }
        assert_eq!(text, "OK");

        let snap = trace.lock().unwrap().clone();
        assert_eq!(snap.url, format!("http://{addr}/chat/completions"));
        assert_eq!(
            snap.request_headers.get("authorization").map(String::as_str),
            Some("Bearer ••••9999")
        );
        assert_eq!(
            snap.request_headers.get("content-type").map(String::as_str),
            Some("application/json")
        );
        let raw_body = snap.request_body.expect("wire request_body");
        let parsed: serde_json::Value = serde_json::from_str(&raw_body).unwrap();
        assert_eq!(parsed["model"], "minimax-m3.1-flash");
        assert_eq!(parsed["messages"][0]["role"], "system");
        assert_eq!(parsed["messages"][0]["content"], "You are Mio.");
        assert!(!raw_body.contains("nativeBlocks"));
        assert!(!raw_body.contains("blockOrder"));
        assert_eq!(snap.response_code, Some(200));
        assert!(snap
            .response_body
            .as_deref()
            .unwrap_or_default()
            .contains("\"content\":\"OK\""));
    }

    #[tokio::test]
    async fn http_400_surfaces_upstream_error_detail_and_records_wire_body() {
        use std::sync::Mutex;

        let app = Router::new().route(
            "/chat/completions",
            post(|| async move {
                (
                    StatusCode::BAD_REQUEST,
                    [(header::CONTENT_TYPE, "application/json")],
                    r#"{"message":"Unknown parameter foo","type":"Bad Request","code":400}"#,
                )
                    .into_response()
            }),
        );

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            axum::serve(listener, app).await.unwrap();
        });

        let mut req = sample_request(ProviderType::OpenAI, "minimax-m3.1-flash");
        req.provider.base_url = format!("http://{addr}");

        let client = LlmClient::new().unwrap();
        let trace = Arc::new(Mutex::new(HttpWireTrace::default()));
        let (tx, _rx) = tokio::sync::mpsc::channel(16);
        let err = client
            .stream_with_retry_traced(
                &req,
                CancellationToken::new(),
                &LlmRetryConfig::default(),
                &tx,
                Some(trace.clone()),
                |_, _, _| {},
            )
            .await
            .unwrap_err();
        let msg = err.to_string();
        assert!(msg.contains("400"), "missing 400 in {msg}");
        assert!(msg.contains("Unknown parameter foo"), "missing detail in {msg}");

        let snap = trace.lock().unwrap().clone();
        assert_eq!(snap.response_code, Some(400));
        assert!(snap
            .response_body
            .as_deref()
            .unwrap_or_default()
            .contains("Unknown parameter foo"));
    }

    #[test]
    fn claude_thinking_strips_temp_merges_beta_and_preserves_signature_and_pause_turn() {
        let mut req = sample_request(ProviderType::Claude, "claude-sonnet-4-5");
        req.temperature = Some(0.7);
        req.top_p = Some(0.9);
        req.extra_headers
            .insert("anthropic-beta".into(), "prompt-caching-2024-07-31".into());
        let mut extra = Map::new();
        extra.insert(
            "thinking".into(),
            json!({ "type": "enabled", "budget_tokens": 2048, "display": "updates" }),
        );
        req.extra_body = Some(extra);

        let spec = format_for(ProviderType::Claude).build_request(&req);
        assert!(spec.body.get("temperature").is_none());
        assert!(spec.body.get("top_p").is_none());
        let beta_headers: Vec<&str> = spec
            .headers
            .iter()
            .filter(|(k, _)| k.eq_ignore_ascii_case("anthropic-beta"))
            .map(|(_, v)| v.as_str())
            .collect();
        assert_eq!(beta_headers.len(), 1);
        assert!(beta_headers[0].contains("prompt-caching-2024-07-31"));
        assert!(beta_headers[0].contains("thinking-display-updates-2026-08-18"));

        let sse = concat!(
            r#"data: {"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":"","signature":""}}"#, "\n\n",
            r#"data: {"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"step "}}"#, "\n\n",
            r#"data: {"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"\n"}}"#, "\n\n",
            r#"data: {"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"sig_part_1"}}"#, "\n\n",
            r#"data: {"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"_part_2"}}"#, "\n\n",
            r#"data: {"type":"content_block_stop","index":0}"#, "\n\n",
            r#"data: {"type":"message_delta","delta":{"stop_reason":"pause_turn"},"usage":{"output_tokens":12}}"#, "\n\n",
            r#"data: {"type":"message_stop"}"#, "\n\n",
        );
        let events = replay_sse_lines(ProviderType::Claude, sse);
        assert!(events
            .iter()
            .any(|e| matches!(e, ChatStreamEvent::ThinkingDelta(s) if s == "\n")));
        assert!(events.iter().any(|e| matches!(
            e,
            ChatStreamEvent::NativeBlockReceived(nb)
            if nb.protocol == ProviderType::Claude
                && nb.payload.get("thinking").and_then(|v| v.as_str()) == Some("step \n")
                && nb.payload.get("signature").and_then(|v| v.as_str()) == Some("sig_part_1_part_2")
        )));
        assert!(matches!(
            events.last(),
            Some(ChatStreamEvent::Done { paused: true, .. })
        ));
    }

    #[test]
    fn evict_historical_images_keeps_current_turn_and_latest_6_historical() {
        let mut msgs = Vec::new();
        for i in 0..10 {
            let mut m = PromptMessage::text("user", format!("turn {i}"));
            m.images.push(PromptImage {
                url: format!("file:///shot_{i}.png"),
                mime_type: Some("image/png".into()),
                base64_data: None,
            });
            msgs.push(m);
            msgs.push(PromptMessage::text("assistant", format!("ack {i}")));
        }
        // 最新一条 user 消息含 2 张当前轮图片（应无条件全保留）
        let mut cur = PromptMessage::text("user", "current");
        cur.images.push(PromptImage { url: "file:///cur_1.png".into(), mime_type: None, base64_data: None });
        cur.images.push(PromptImage { url: "file:///cur_2.png".into(), mime_type: None, base64_data: None });
        msgs.push(cur);

        let out = evict_historical_images(&msgs, MAX_HISTORICAL_IMAGES);
        assert_eq!(out.last().unwrap().images.len(), 2, "current turn images preserved");
        let hist_kept: Vec<&str> = out[..out.len() - 1]
            .iter()
            .flat_map(|m| m.images.iter().map(|i| i.url.as_str()))
            .collect();
        assert_eq!(hist_kept.len(), MAX_HISTORICAL_IMAGES);
        assert_eq!(hist_kept[0], "file:///shot_4.png");
        assert_eq!(hist_kept[5], "file:///shot_9.png");
        assert!(out[0].texts.iter().any(|t| t.contains("历史图片已卸载")));
    }

    #[test]
    fn hysteresis_image_eviction_preserves_prefix_until_high_water_then_batches_to_low_water() {
        let make_hist = |n: usize| -> Vec<PromptMessage> {
            let mut msgs = Vec::new();
            for i in 0..n {
                let mut m = PromptMessage::text("user", format!("turn {i}"));
                m.images.push(PromptImage {
                    url: format!("file:///h_{i}.png"),
                    mime_type: Some("image/png".into()),
                    base64_data: None,
                });
                msgs.push(m);
                msgs.push(PromptMessage::text("assistant", "ok"));
            }
            let mut cur = PromptMessage::text("user", "now");
            cur.images.push(PromptImage { url: "file:///cur.png".into(), mime_type: None, base64_data: None });
            msgs.push(cur);
            msgs
        };

        // 正例：10 张历史图（<= HIGH_WATER 10）零变更，保护 KV-Cache 前缀
        let at_high = make_hist(HISTORICAL_IMAGE_HIGH_WATER);
        let out_at_high = evict_historical_images_hysteresis(
            &at_high,
            HISTORICAL_IMAGE_HIGH_WATER,
            HISTORICAL_IMAGE_LOW_WATER,
        );
        assert_eq!(out_at_high, at_high, "must not mutate prefix at or below high water");

        // 边界反例：11 张历史图（> 10）一次性批量回落至 LOW_WATER=4 张，且当前轮图片 100% 保留
        let over_high = make_hist(HISTORICAL_IMAGE_HIGH_WATER + 1);
        let out_over = evict_historical_images_hysteresis(
            &over_high,
            HISTORICAL_IMAGE_HIGH_WATER,
            HISTORICAL_IMAGE_LOW_WATER,
        );
        assert_eq!(out_over.last().unwrap().images.len(), 1);
        let kept_hist: Vec<&str> = out_over[..out_over.len() - 1]
            .iter()
            .flat_map(|m| m.images.iter().map(|i| i.url.as_str()))
            .collect();
        assert_eq!(kept_hist.len(), HISTORICAL_IMAGE_LOW_WATER);
        assert_eq!(kept_hist[0], "file:///h_7.png");
        assert_eq!(kept_hist[3], "file:///h_10.png");
    }

    #[test]
    fn disable_tool_calls_preserves_tools_and_sets_protocol_tool_choice_none() {
        let mut claude_req = sample_request(ProviderType::Claude, "claude-sonnet-4-5");
        claude_req.disable_tool_calls = true;
        let claude_spec = format_for(ProviderType::Claude).build_request(&claude_req);
        assert!(claude_spec.body["tools"].as_array().is_some_and(|a| !a.is_empty()));
        assert_eq!(claude_spec.body["tool_choice"], json!({ "type": "none" }));

        let mut openai_req = sample_request(ProviderType::OpenAI, "gpt-4o");
        openai_req.disable_tool_calls = true;
        let openai_spec = format_for(ProviderType::OpenAI).build_request(&openai_req);
        assert!(openai_spec.body["tools"].as_array().is_some_and(|a| !a.is_empty()));
        assert_eq!(openai_spec.body["tool_choice"], json!("none"));

        let mut resp_req = sample_request(ProviderType::OpenAIResponses, "gpt-5");
        resp_req.disable_tool_calls = true;
        let resp_spec = format_for(ProviderType::OpenAIResponses).build_request(&resp_req);
        assert!(resp_spec.body["tools"].as_array().is_some_and(|a| !a.is_empty()));
        assert_eq!(resp_spec.body["tool_choice"], json!("none"));

        let mut gem_req = sample_request(ProviderType::Google, "gemini-2.5-pro");
        gem_req.disable_tool_calls = true;
        let gem_spec = format_for(ProviderType::Google).build_request(&gem_req);
        assert!(gem_spec.body["tools"].as_array().is_some_and(|a| !a.is_empty()));
        assert_eq!(
            gem_spec.body["toolConfig"]["functionCallingConfig"]["mode"],
            json!("NONE")
        );
    }
}
