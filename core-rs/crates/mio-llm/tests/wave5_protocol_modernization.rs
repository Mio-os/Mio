//! Wave 5 全五协议 2026 线缆规格正反例回归测试（OpenAI Chat/Responses、Gemini generateContent/Interactions GA、Claude 2026-10-21）。

use mio_llm::format::claude::ClaudeFormat;
use mio_llm::format::gemini::GeminiFormat;
use mio_llm::format::openai::OpenAiFormat;
use mio_llm::format::responses::OpenAiResponsesFormat;
use mio_llm::format::responses_ext::{build_compact_request, build_ws_response_create_frame};
use mio_llm::format::{format_for, ChatStreamFormat, StreamDriver};
use mio_llm::{ChatStreamEvent, ChatStreamRequest, NativeBlock, PromptMessage, ServerStateResume};
use mio_model::{
    ClaudeWebSearchVersion, DialectProfile, MaxTokensField, NativeWebSearch, PromptCacheRetention,
    PromptCacheTtl, Provider, ProviderType, ReasoningSummaryMode, ServerStateMode, SystemRoleMode,
    ThinkingDisplayMode, ThinkingWireMode, TruncationMode,
};
use serde_json::{json, Map};
use std::collections::BTreeMap;

fn make_provider(ptype: ProviderType, protocol_config: &str) -> Provider {
    Provider {
        id: format!("p-{ptype:?}"),
        name: format!("{ptype:?}"),
        provider_type: ptype,
        api_key: "test-key".into(),
        protocol_config: protocol_config.into(),
        ..Default::default()
    }
}

#[test]
fn openai_chat_respects_stream_false_max_completion_tokens_developer_and_reasoning_usage() {
    let mut profile = DialectProfile::default_for(ProviderType::OpenAI);
    profile.max_tokens_field = MaxTokensField::MaxCompletionTokens;
    profile.system_role_mode = SystemRoleMode::Developer;
    profile.send_stream_options = true;

    let req = ChatStreamRequest {
        messages: vec![
            PromptMessage::text("system", "sys rule"),
            PromptMessage::text("user", "hi"),
        ],
        model_id: "gpt-5.4".into(),
        provider: make_provider(ProviderType::OpenAI, ""),
        max_tokens: Some(4096),
        stream: false,
        resolved_profile: Some(profile),
        ..Default::default()
    };
    let spec = OpenAiFormat.build_request(&req);
    assert_eq!(spec.body["stream"], false);
    assert!(spec.body.get("stream_options").is_none(), "stream=false 必须省略 stream_options");
    assert_eq!(spec.body["max_completion_tokens"], 4096);
    assert!(spec.body.get("max_tokens").is_none());
    assert_eq!(spec.body["messages"][0]["role"], "developer");

    let frame: Map<String, serde_json::Value> = serde_json::from_value(json!({
        "usage": {
            "prompt_tokens": 100,
            "completion_tokens_details": { "reasoning_tokens": 42 },
            "prompt_tokens_details": { "cached_tokens": 50 }
        }
    }))
    .unwrap();
    let usage = OpenAiFormat.parse_usage(&frame).unwrap();
    assert_eq!(usage.prompt_tokens, 100);
    assert_eq!(usage.cached_tokens, 50);
    assert_eq!(usage.completion_tokens, 42);
}

#[test]
fn openai_responses_supports_orthogonal_reasoning_in_memory_compact_ws_frame_refusal_cancelled_and_chain() {
    let mut profile = DialectProfile::default_for(ProviderType::OpenAIResponses);
    profile.include_encrypted_reasoning = true;
    profile.reasoning_summary = ReasoningSummaryMode::Detailed;
    profile.truncation_mode = TruncationMode::Disabled;
    profile.prompt_cache_retention = PromptCacheRetention::Default;
    profile.enable_server_compaction = true;

    let mut extra = Map::new();
    extra.insert("reasoning".into(), json!({ "effort": "high" }));

    let req = ChatStreamRequest {
        messages: vec![
            PromptMessage::text("system", "Stay concise"),
            PromptMessage::text("user", "hello"),
        ],
        model_id: "gpt-5.5".into(),
        provider: make_provider(ProviderType::OpenAIResponses, ""),
        extra_body: Some(extra),
        resolved_profile: Some(profile.clone()),
        ..Default::default()
    };
    let spec = OpenAiResponsesFormat.build_request(&req);
    assert_eq!(spec.body["store"], false);
    assert_eq!(spec.body["include"], json!(["reasoning.encrypted_content"]));
    assert_eq!(spec.body["reasoning"]["effort"], "high");
    assert_eq!(spec.body["reasoning"]["summary"], "detailed");
    assert_eq!(spec.body["truncation"], "disabled");
    assert!(spec.body.get("prompt_cache_retention").is_none(), "默认省略 prompt_cache_retention 防 gpt-5.5+ 400");
    assert_eq!(spec.body["context_management"][0]["type"], "compaction");

    // 下划线 "in_memory" 显式启用时精确输出
    let mut mem_profile = profile.clone();
    mem_profile.prompt_cache_retention = PromptCacheRetention::InMemory;
    let mem_req = ChatStreamRequest {
        resolved_profile: Some(mem_profile),
        ..req.clone()
    };
    assert_eq!(
        OpenAiResponsesFormat.build_request(&mem_req).body["prompt_cache_retention"],
        "in_memory"
    );

    // 离线 WS response.create 帧必须剥离 stream 与 background
    let mut ws_extra = Map::new();
    ws_extra.insert("background".into(), json!(true));
    let ws_req = ChatStreamRequest {
        extra_body: Some(ws_extra),
        ..req.clone()
    };
    let ws_frame = build_ws_response_create_frame(&ws_req);
    assert_eq!(ws_frame["type"], "response.create");
    assert!(ws_frame.get("stream").is_none());
    assert!(ws_frame.get("background").is_none());

    // 独立 /v1/responses/compact 端点
    let compact = build_compact_request(
        &req.provider,
        "gpt-5.4",
        vec![json!({"role": "user", "content": "old"})],
        Some("sys"),
        &BTreeMap::new(),
    );
    assert_eq!(compact.url, "https://api.openai.com/v1/responses/compact");
    assert_eq!(compact.body["instructions"], "sys");

    // previous_response_id 必须每轮重发 instructions + 只发增量 input
    let mut chain_profile = profile;
    chain_profile.server_state_mode = ServerStateMode::ChainedIfEligible;
    let chain_req = ChatStreamRequest {
        messages: vec![
            PromptMessage::text("system", "Must resend"),
            PromptMessage::text("user", "turn 1"),
            PromptMessage::text("assistant", "ans 1"),
            PromptMessage::text("user", "turn 2"),
        ],
        resolved_profile: Some(chain_profile),
        server_state_resume: Some(ServerStateResume {
            previous_id: "resp_prev".into(),
            ancestor_hash: "abc".into(),
        }),
        ..req
    };
    let chain_spec = OpenAiResponsesFormat.build_request(&chain_req);
    assert_eq!(chain_spec.body["store"], true);
    assert_eq!(chain_spec.body["previous_response_id"], "resp_prev");
    assert_eq!(chain_spec.body["instructions"], "Must resend");
    assert_eq!(chain_spec.body["input"].as_array().unwrap().len(), 1);
    assert_eq!(chain_spec.body["input"][0]["content"], "turn 2");

    // SSE: response.refusal.delta + response.cancelled（双 l）+ output_tokens_details.reasoning_tokens
    let mut driver = StreamDriver::new(format_for(ProviderType::OpenAIResponses));
    let (refusal_evs, _) =
        driver.feed_data(r#"{"type":"response.refusal.delta","delta":"Cannot comply"}"#);
    assert_eq!(
        refusal_evs,
        vec![ChatStreamEvent::TextDelta("Cannot comply".into())]
    );
    let (mut cancel_evs, _) = driver.feed_data(r#"{"type":"response.cancelled"}"#);
    cancel_evs.extend(driver.finish());
    assert!(cancel_evs.iter().any(|e| matches!(e, ChatStreamEvent::Failed { .. })));

    let usage_frame: Map<String, serde_json::Value> = serde_json::from_value(json!({
        "response": {
            "usage": {
                "input_tokens": 50,
                "output_tokens_details": { "reasoning_tokens": 17 }
            }
        }
    }))
    .unwrap();
    let u = OpenAiResponsesFormat.parse_usage(&usage_frame).unwrap();
    assert_eq!(u.completion_tokens, 17);
}

#[test]
fn gemini_generate_content_enforces_thinking_xor_xhigh_omit_and_tools() {
    let mut extra_both = Map::new();
    extra_both.insert(
        "generationConfig".into(),
        json!({ "thinkingConfig": { "thinkingBudget": 4096, "thinkingLevel": "xhigh", "includeThoughts": true } }),
    );
    let mut profile_level = DialectProfile::default_for(ProviderType::Google);
    profile_level.thinking_wire_mode = ThinkingWireMode::Level;
    profile_level.enable_url_context = true;
    profile_level.enable_code_execution = true;

    let req3 = ChatStreamRequest {
        messages: vec![PromptMessage::text("user", "hi")],
        model_id: "gemini-3-pro".into(),
        provider: make_provider(ProviderType::Google, ""),
        extra_body: Some(extra_both.clone()),
        native_web_search: Some(NativeWebSearch::Gemini),
        resolved_profile: Some(profile_level),
        ..Default::default()
    };
    let spec3 = GeminiFormat.build_request(&req3);
    let tc3 = &spec3.body["generationConfig"]["thinkingConfig"];
    assert_eq!(tc3["thinkingLevel"], "xhigh");
    assert!(tc3.get("thinkingBudget").is_none(), "thinkingBudget 与 thinkingLevel 必须严格 XOR");
    let tools = spec3.body["tools"].as_array().unwrap();
    assert_eq!(tools[0], json!({ "google_search": {} }));
    assert_eq!(tools[1], json!({ "url_context": {} }));
    assert_eq!(tools[2], json!({ "code_execution": {} }));

    // Omit 模式绝不发 includeThoughts
    let mut profile_omit = DialectProfile::default_for(ProviderType::Google);
    profile_omit.preset_id = Some("gemini_generate_content_v1beta".into());
    profile_omit.thinking_wire_mode = ThinkingWireMode::Omit;
    let req_omit = ChatStreamRequest {
        extra_body: Some(extra_both),
        resolved_profile: Some(profile_omit),
        ..req3
    };
    let spec_omit = GeminiFormat.build_request(&req_omit);
    assert!(spec_omit.body["generationConfig"].get("thinkingConfig").is_none());
}

#[test]
fn claude_2026_10_strict_matrix_cache_ttl_web_search_compaction_and_all_stop_reasons() {
    let mut p_strict = DialectProfile::default_for(ProviderType::Claude);
    p_strict.strict_claude_2026_10 = true;
    p_strict.anthropic_version = Some("2026-10-21".into());
    p_strict.prompt_cache_ttl = PromptCacheTtl::Ephemeral1h;
    p_strict.claude_web_search_version = ClaudeWebSearchVersion::WebSearch20260318;
    p_strict.enable_server_compaction = true;
    p_strict.thinking_wire_mode = ThinkingWireMode::Adaptive {
        display: ThinkingDisplayMode::Omitted,
    };

    let mut asst_doc_msg = PromptMessage::text("assistant", "here");
    let mut doc_payload = Map::new();
    doc_payload.insert("type".into(), json!("document"));
    doc_payload.insert("title".into(), json!("report.pdf"));
    asst_doc_msg.native_blocks.push(NativeBlock {
        protocol: ProviderType::Claude,
        payload: doc_payload,
    });

    let req = ChatStreamRequest {
        messages: vec![
            PromptMessage::text("system", "Sys"),
            PromptMessage::text("user", "Hi"),
            asst_doc_msg,
            PromptMessage::text("user", "Next"),
        ],
        model_id: "claude-opus-4-7".into(),
        provider: make_provider(ProviderType::Claude, ""),
        temperature: Some(0.7),
        top_p: Some(0.9),
        native_web_search: Some(NativeWebSearch::Claude),
        resolved_profile: Some(p_strict.clone()),
        ..Default::default()
    };
    let spec = ClaudeFormat.build_request(&req);
    assert!(spec.body.get("temperature").is_none(), "2026-10-21 必须无条件剥离 temperature");
    assert!(spec.body.get("top_p").is_none(), "2026-10-21 必须无条件剥离 top_p");
    assert_eq!(spec.body["cache_control"], json!({ "type": "ephemeral", "ttl": "1h" }));
    assert_eq!(spec.body["tools"][0]["type"], "web_search_20260318");
    assert_eq!(spec.body["thinking"], json!({ "type": "adaptive", "display": "omitted" }));
    assert_eq!(spec.body["context_management"]["edits"][0]["type"], "compact_20260112");
    assert!(spec.headers.iter().any(|(k, v)| k == "anthropic-beta" && v.contains("compact-2026-01-12")));
    assert_eq!(spec.body["messages"][1]["content"][0]["type"], "text");

    // Claude <= 4.5 拒收 adaptive → 自动降级为 enabled + budget_tokens
    let req_45 = ChatStreamRequest {
        model_id: "claude-sonnet-4-5".into(),
        ..req.clone()
    };
    let spec_45 = ClaudeFormat.build_request(&req_45);
    assert_eq!(spec_45.body["thinking"]["type"], "enabled");
    assert!(spec_45.body["thinking"]["budget_tokens"].as_i64().unwrap() > 0);

    // Claude 5+ thinking=disabled + output_config.effort="max" → 必须剥离 effort
    let mut p_dis = p_strict;
    p_dis.thinking_wire_mode = ThinkingWireMode::ExplicitDisabled;
    let mut extra_effort = Map::new();
    extra_effort.insert("output_config".into(), json!({ "effort": "max", "format": { "type": "json_schema" } }));
    let req_5 = ChatStreamRequest {
        model_id: "claude-sonnet-5-0".into(),
        extra_body: Some(extra_effort),
        resolved_profile: Some(p_dis),
        ..req
    };
    let spec_5 = ClaudeFormat.build_request(&req_5);
    assert_eq!(spec_5.body["thinking"]["type"], "disabled");
    assert!(spec_5.body["output_config"].get("effort").is_none());
    assert_eq!(spec_5.body["output_config"]["format"]["type"], "json_schema");

    // stop_reason: compaction -> paused: true; model_context_window_exceeded -> Failed
    let mut d = StreamDriver::new(format_for(ProviderType::Claude));
    let (mut comp_evs, _) =
        d.feed_data(r#"{"type":"message_delta","delta":{"stop_reason":"compaction"}}"#);
    comp_evs.extend(d.finish());
    assert!(comp_evs.iter().any(|e| matches!(e, ChatStreamEvent::Done { paused: true, .. })));
    let mut d2 = StreamDriver::new(format_for(ProviderType::Claude));
    let (mut ctx_evs, _) = d2.feed_data(
        r#"{"type":"message_delta","delta":{"stop_reason":"model_context_window_exceeded"}}"#,
    );
    ctx_evs.extend(d2.finish());
    assert!(ctx_evs.iter().any(|e| matches!(e, ChatStreamEvent::Failed { message, .. } if message.contains("model_context_window_exceeded"))));
}
