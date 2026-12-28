//! Google Gemini Interactions API（GA `/v1/interactions`）完整流式协议驱动。
//!
//! 严格遵循 2026-06 GA 规范：
//! - 响应结构用 `steps` 与 `interaction.created` / `interaction.status_update` / `step.start` / `step.delta` / `step.stop` / `interaction.completed`（绝不混用已废弃 `outputs` / `content.*`）；
//! - 内置工具严格使用 `{"type": "google_search"}` / `{"type": "url_context"}` / `{"type": "code_execution"}`（绝不混用 `generateContent` 的 `{"google_search": {}}`）；
//! - 支持 `system_instruction` 与 `system_input`、`thinking_level`（含 `"xhigh"`）+ `thinking_summaries`、服务端状态链 `previous_interaction_id` 与默认 `store: false`。

use crate::format::transport::allows_stream_field;
use crate::format::{ChatStreamFormat, HttpRequestSpec};
use crate::headers::{auth_headers_for_profile, merge_extra_headers_ci, upsert_header_ci};
use crate::sse::{incomplete_stream, NativeBlockAcc, ToolCallAcc};
use crate::types::{
    ChatStreamEvent, ChatStreamRequest, NativeBlock, PromptMessage, ReportedTokens, TokenUsage,
};
use crate::util::{
    deep_merge_json, encode_image_inline_with, json_i32, json_i64, json_str,
    partition_leading_system, without_reserved_keys, HostImageEncoderFn,
};
use mio_model::{
    NativeWebSearch, ProviderType, ServerStateMode, SystemRoleMode, ThinkingSummariesMode,
    ThinkingWireMode,
};
use serde_json::{json, Map, Value};
use std::collections::BTreeMap;

const ANCHOR_BLOCK_INDEX: i32 = i32::MAX;

/// Google Gemini Interactions GA 协议驱动（默认 `POST {base}/interactions` + `x-goog-api-key`）。
pub struct GeminiInteractionsFormat;

impl ChatStreamFormat for GeminiInteractionsFormat {
    fn build_request(&self, request: &ChatStreamRequest) -> HttpRequestSpec {
        self.build_request_with_encoder(request, None)
    }

    fn build_request_with_encoder(
        &self,
        request: &ChatStreamRequest,
        host_image_encoder: Option<&HostImageEncoderFn>,
    ) -> HttpRequestSpec {
        let profile = request.effective_profile();
        let mut headers = auth_headers_for_profile(&request.provider, &profile);
        merge_extra_headers_ci(&mut headers, &request.extra_headers);
        upsert_header_ci(&mut headers, "Content-Type", "application/json".to_string());

        let partitioned = partition_leading_system(&request.messages);
        let mut body = Map::new();
        let wire_model = request
            .model_id
            .strip_prefix("models/")
            .unwrap_or(&request.model_id);
        body.insert("model".into(), Value::String(wire_model.to_string()));
        if allows_stream_field(profile.transport) {
            body.insert("stream".into(), Value::Bool(request.stream));
        }
        let use_server_state = profile.supports_server_state
            && profile.server_state_mode == ServerStateMode::ChainedIfEligible;
        body.insert("store".into(), Value::Bool(use_server_state));

        if !partitioned.leading_system.is_empty() {
            let sys_key = if profile.system_role_mode == SystemRoleMode::InteractionsSystemInput {
                "system_input"
            } else {
                "system_instruction"
            };
            body.insert(sys_key.into(), Value::String(partitioned.leading_system));
        }

        let conv_slice = if let Some(resume) = request
            .server_state_resume
            .as_ref()
            .filter(|_| use_server_state)
        {
            body.insert(
                "previous_interaction_id".into(),
                Value::String(resume.previous_id.clone()),
            );
            let delta_start = partitioned
                .conversation
                .iter()
                .rposition(|m| m.role == "assistant")
                .map(|i| i + 1)
                .unwrap_or(0);
            &partitioned.conversation[delta_start..]
        } else {
            &partitioned.conversation[..]
        };

        let input: Vec<Value> = conv_slice
            .iter()
            .map(|msg| encode_interaction_turn(msg, host_image_encoder))
            .collect();
        body.insert("input".into(), Value::Array(input));

        let mut gen_cfg = Map::new();
        if let Some(v) = request.max_tokens {
            gen_cfg.insert("max_output_tokens".into(), json!(v));
        }
        if let Some(v) = request.temperature {
            gen_cfg.insert("temperature".into(), json!(v));
        }
        if let Some(v) = request.top_p {
            gen_cfg.insert("top_p".into(), json!(v));
        }
        if !matches!(
            profile.thinking_wire_mode,
            ThinkingWireMode::Omit | ThinkingWireMode::ExplicitDisabled
        ) {
            gen_cfg.insert(
                "thinking_summaries".into(),
                Value::String(match profile.thinking_summaries {
                    ThinkingSummariesMode::Auto => "auto".to_string(),
                    ThinkingSummariesMode::None => "none".to_string(),
                }),
            );
        } else if profile.thinking_wire_mode == ThinkingWireMode::ExplicitDisabled {
            gen_cfg.insert("thinking_level".into(), Value::String("minimal".into()));
            gen_cfg.insert("thinking_summaries".into(), Value::String("none".into()));
        }
        let use_search = request.native_web_search == Some(NativeWebSearch::Gemini);
        let use_url_ctx = profile.enable_url_context;
        let use_code_exec = profile.enable_code_execution;
        let has_any_tools =
            use_search || use_url_ctx || use_code_exec || !request.tools.is_empty();
        if request.disable_tool_calls && has_any_tools {
            gen_cfg.insert("tool_choice".into(), Value::String("none".into()));
        }
        if !gen_cfg.is_empty() {
            body.insert("generation_config".into(), Value::Object(gen_cfg));
        }

        if has_any_tools {
            let mut tools = Vec::new();
            if use_search {
                tools.push(json!({ "type": "google_search" }));
            }
            if use_url_ctx {
                tools.push(json!({ "type": "url_context" }));
            }
            if use_code_exec {
                tools.push(json!({ "type": "code_execution" }));
            }
            tools.extend(request.tools.iter().map(|t| {
                json!({
                    "type": "function",
                    "name": t.name,
                    "description": t.description,
                    "parameters": t.input_schema
                })
            }));
            body.insert("tools".into(), Value::Array(tools));
        }

        let filtered = request.extra_body.as_ref().map(without_reserved_keys);
        let mut merged = deep_merge_json(body, filtered.as_ref());
        // 清理 extra_body 若误传的 generateContent camelCase 思考键，统一落 GA snake_case
        if let Some(gc) = merged.get_mut("generation_config").and_then(Value::as_object_mut) {
            if profile.thinking_wire_mode == ThinkingWireMode::Omit {
                gc.remove("thinking_level");
                gc.remove("thinking_summaries");
            }
        }
        HttpRequestSpec {
            url: request.provider.request_endpoint(),
            headers,
            body: Value::Object(merged),
        }
    }

    fn accumulate_tool_calls(
        &self,
        frame: &Map<String, Value>,
        acc: &mut BTreeMap<i32, ToolCallAcc>,
    ) {
        let Some(item) = frame
            .get("delta")
            .or_else(|| frame.get("step"))
            .and_then(Value::as_object)
        else {
            return;
        };
        if json_str(item, "type") != Some("function_call") {
            return;
        }
        let index = json_i32(frame, "index")
            .or_else(|| json_i32(frame, "step_index"))
            .unwrap_or(acc.len() as i32);
        let slot = acc.entry(index).or_default();
        if let Some(id) = json_str(item, "id")
            .or_else(|| json_str(item, "call_id"))
            .filter(|s| !s.is_empty())
        {
            slot.id = Some(id.to_string());
        } else if slot.id.is_none() {
            slot.id = Some(format!("gi_call_{index}"));
        }
        if let Some(name) = json_str(item, "name").filter(|s| !s.is_empty()) {
            slot.name = Some(name.to_string());
        }
        if let Some(sig) = json_str(item, "thought_signature")
            .or_else(|| json_str(item, "signature"))
            .filter(|s| !s.trim().is_empty())
        {
            slot.thought_signature = Some(sig.to_string());
        }
        if let Some(obj) = item.get("arguments").and_then(Value::as_object) {
            if !obj.is_empty() {
                if let Ok(serialized) = serde_json::to_string(&Value::Object(obj.clone())) {
                    slot.arguments = serialized;
                }
            }
        } else if let Some(chunk) = json_str(item, "arguments_delta")
            .or_else(|| json_str(item, "arguments"))
            .filter(|s| !s.is_empty())
        {
            if slot.arguments == "{}" {
                slot.arguments.clear();
            }
            slot.arguments.push_str(chunk);
        }
    }

    fn accumulate_native_blocks(
        &self,
        frame: &Map<String, Value>,
        acc: &mut BTreeMap<i32, NativeBlockAcc>,
    ) {
        if let Some(interaction_id) = frame
            .get("interaction")
            .and_then(Value::as_object)
            .and_then(|i| json_str(i, "id"))
            .or_else(|| json_str(frame, "interaction_id"))
            .filter(|s| !s.trim().is_empty())
        {
            let mut payload = Map::new();
            payload.insert("kind".into(), Value::String("server_state_anchor".into()));
            payload.insert(
                "remoteId".into(),
                Value::String(interaction_id.to_string()),
            );
            let slot = acc.entry(ANCHOR_BLOCK_INDEX).or_default();
            slot.block_type = Some("server_state_anchor".to_string());
            slot.raw_block = Some(payload);
        }
        if let Some(delta) = frame
            .get("delta")
            .or_else(|| frame.get("step"))
            .and_then(Value::as_object)
        {
            if json_str(delta, "type") == Some("thought") {
                if let Some(sig) = json_str(delta, "signature").filter(|s| !s.trim().is_empty()) {
                    let index = json_i32(frame, "index")
                        .or_else(|| json_i32(frame, "step_index"))
                        .unwrap_or(0);
                    let mut payload = Map::new();
                    payload.insert("type".into(), Value::String("thought".into()));
                    payload.insert("signature".into(), Value::String(sig.to_string()));
                    let slot = acc.entry(index).or_default();
                    slot.block_type = Some("thought".to_string());
                    slot.raw_block = Some(payload);
                }
            }
        }
    }

    fn build_native_block(&self, acc: &NativeBlockAcc) -> Option<NativeBlock> {
        let payload = acc.raw_block.clone()?;
        Some(NativeBlock {
            protocol: ProviderType::GeminiInteractions,
            payload,
        })
    }

    fn parse_sse_frame(
        &self,
        event: Option<&str>,
        _id: Option<&str>,
        frame: &Map<String, Value>,
    ) -> Vec<ChatStreamEvent> {
        let ev_type = event
            .map(str::trim)
            .filter(|s| !s.is_empty() && *s != "message")
            .or_else(|| json_str(frame, "event_type"))
            .or_else(|| json_str(frame, "type"));
        match ev_type {
            Some("interaction.created" | "interaction.start" | "interaction.status_update") => {
                parse_status_events(frame, false)
            }
            Some("step.start" | "step.stop") => Vec::new(),
            Some("step.delta") => parse_step_delta(frame),
            Some("interaction.completed" | "interaction.complete") => {
                parse_status_events(frame, true)
            }
            Some("interaction.incomplete" | "interaction.cancelled") => {
                let reason = json_str(frame, "reason")
                    .or(ev_type)
                    .unwrap_or("interaction.incomplete");
                vec![incomplete_stream(reason)]
            }
            Some("interaction.failed" | "error") => vec![ChatStreamEvent::failed(
                extract_error_message(frame).unwrap_or("Gemini Interactions 流式错误"),
            )],
            _ => Vec::new(),
        }
    }

    fn parse_delta(&self, frame: &Map<String, Value>) -> Vec<ChatStreamEvent> {
        self.parse_sse_frame(None, None, frame)
    }

    fn parse_usage(&self, frame: &Map<String, Value>) -> Option<TokenUsage> {
        let u = frame
            .get("interaction")
            .and_then(|i| i.get("usage"))
            .or_else(|| frame.get("usage"))
            .and_then(Value::as_object)?;
        let out_base = json_i64(u, "total_output_tokens").or_else(|| json_i64(u, "output_tokens"));
        let thought_toks = json_i64(u, "total_thought_tokens");
        let output = match (out_base, thought_toks) {
            (Some(o), Some(t)) => Some(o.saturating_add(t)),
            (Some(o), None) => Some(o),
            (None, Some(t)) => Some(t),
            (None, None) => None,
        };
        Some(
            ReportedTokens {
                input: json_i64(u, "total_input_tokens").or_else(|| json_i64(u, "input_tokens")),
                output,
                read: json_i64(u, "total_cached_tokens").or_else(|| json_i64(u, "cached_tokens")),
                write: None,
                exclusive_input: false,
            }
            .to_usage(),
        )
    }
}

fn encode_interaction_turn(
    msg: &PromptMessage,
    host_image_encoder: Option<&HostImageEncoderFn>,
) -> Value {
    if msg.role == "tool" {
        return json!({
            "role": "user",
            "content": [{
                "type": "function_result",
                "call_id": msg.tool_call_id.as_deref().unwrap_or(""),
                "name": msg.tool_name.as_deref().unwrap_or(""),
                "result": msg.texts.join("\n"),
            }]
        });
    }
    if msg.role == "assistant" {
        let mut content: Vec<Value> = Vec::new();
        for nb in &msg.native_blocks {
            if nb.protocol == ProviderType::GeminiInteractions
                && json_str(&nb.payload, "kind") != Some("server_state_anchor")
            {
                content.push(Value::Object(nb.payload.clone()));
            }
        }
        for text in &msg.texts {
            if !text.is_empty() {
                content.push(json!({ "type": "text", "text": text }));
            }
        }
        for tc in &msg.tool_calls {
            let mut fc = Map::new();
            fc.insert("type".into(), Value::String("function_call".into()));
            fc.insert("id".into(), Value::String(tc.id.clone()));
            fc.insert("name".into(), Value::String(tc.name.clone()));
            fc.insert("arguments".into(), Value::Object(tc.arguments.clone()));
            if let Some(sig) = &tc.thought_signature {
                fc.insert("thought_signature".into(), Value::String(sig.clone()));
            }
            content.push(Value::Object(fc));
        }
        if content.len() == 1 && msg.tool_calls.is_empty() && msg.native_blocks.is_empty() {
            return json!({ "role": "model", "content": msg.texts.join("\n") });
        }
        return json!({ "role": "model", "content": content });
    }
    if msg.images.is_empty() {
        return json!({ "role": "user", "content": msg.texts.join("\n") });
    }
    let mut parts = Vec::new();
    for text in &msg.texts {
        parts.push(json!({ "type": "text", "text": text }));
    }
    for img in &msg.images {
        if let Some((mime, b64)) = encode_image_inline_with(img, host_image_encoder) {
            parts.push(json!({ "type": "image", "mime_type": mime, "data": b64 }));
        }
    }
    json!({ "role": "user", "content": parts })
}

fn parse_status_events(frame: &Map<String, Value>, terminal: bool) -> Vec<ChatStreamEvent> {
    let interaction = frame.get("interaction").and_then(Value::as_object);
    let status = interaction
        .and_then(|i| json_str(i, "status"))
        .or_else(|| json_str(frame, "status"));
    match status {
        Some("failed") => vec![ChatStreamEvent::failed(
            extract_error_message(frame).unwrap_or("Gemini Interactions 生成失败"),
        )],
        Some("cancelled") => vec![incomplete_stream("cancelled")],
        Some("incomplete") => {
            let reason = interaction
                .and_then(|i| json_str(i, "incomplete_reason"))
                .unwrap_or("incomplete");
            vec![incomplete_stream(reason)]
        }
        _ if terminal => {
            let errs = parse_completed_step_errors(frame);
            if errs.is_empty() {
                vec![ChatStreamEvent::done()]
            } else {
                errs
            }
        }
        _ => Vec::new(),
    }
}

fn extract_error_message(frame: &Map<String, Value>) -> Option<&str> {
    frame
        .get("error")
        .and_then(Value::as_object)
        .and_then(|e| json_str(e, "message"))
        .or_else(|| {
            frame
                .get("interaction")
                .and_then(Value::as_object)
                .and_then(|i| i.get("error"))
                .and_then(Value::as_object)
                .and_then(|e| json_str(e, "message"))
        })
        .or_else(|| json_str(frame, "message"))
}

fn parse_step_delta(frame: &Map<String, Value>) -> Vec<ChatStreamEvent> {
    let Some(delta) = frame
        .get("delta")
        .or_else(|| frame.get("step"))
        .and_then(Value::as_object)
    else {
        return Vec::new();
    };
    match json_str(delta, "type") {
        Some("thought" | "thought_summary") => json_str(delta, "thought")
            .or_else(|| json_str(delta, "text"))
            .filter(|s| !s.is_empty())
            .map(|t| vec![ChatStreamEvent::ThinkingDelta(t.to_string())])
            .unwrap_or_default(),
        Some("google_search_result") => {
            let mut sources = Vec::new();
            if let Some(arr) = delta.get("result").and_then(Value::as_array) {
                for item in arr {
                    if let Some(url) = item.get("url").and_then(Value::as_str).filter(|u| !u.is_empty()) {
                        let title = item.get("title").and_then(Value::as_str).unwrap_or(url);
                        sources.push(json!({ "title": title, "url": url }));
                    }
                }
            }
            if sources.is_empty() {
                Vec::new()
            } else {
                vec![ChatStreamEvent::SearchUpdate(json!({
                    "provider": "gemini",
                    "status": "completed",
                    "queries": [],
                    "sources": sources
                }))]
            }
        }
        Some("text") | None => json_str(delta, "text")
            .filter(|s| !s.is_empty())
            .map(|t| vec![ChatStreamEvent::TextDelta(t.to_string())])
            .or_else(|| {
                json_str(delta, "thought")
                    .filter(|s| !s.is_empty())
                    .map(|th| vec![ChatStreamEvent::ThinkingDelta(th.to_string())])
            })
            .unwrap_or_default(),
        _ => Vec::new(),
    }
}

fn parse_completed_step_errors(frame: &Map<String, Value>) -> Vec<ChatStreamEvent> {
    let Some(steps) = frame
        .get("interaction")
        .and_then(|i| i.get("steps"))
        .or_else(|| frame.get("steps"))
        .and_then(Value::as_array)
    else {
        return Vec::new();
    };
    steps
        .iter()
        .filter_map(Value::as_object)
        .filter(|obj| json_str(obj, "type") == Some("error"))
        .map(|obj| {
            ChatStreamEvent::failed(
                json_str(obj, "message").unwrap_or("Gemini Interactions 步骤失败"),
            )
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::format::gemini_interactions_ops::{
        build_cancel_request, build_resume_stream_request,
    };
    use crate::format::{format_for, StreamDriver};
    use crate::types::ServerStateResume;
    use mio_model::{DialectProfile, Provider, ProviderType};

    fn gi_request(model_id: &str) -> ChatStreamRequest {
        ChatStreamRequest {
            messages: vec![
                PromptMessage::text("system", "You are Mio."),
                PromptMessage::text("user", "Hello GA"),
            ],
            model_id: model_id.into(),
            provider: Provider {
                id: "p-gi".into(),
                name: "Gemini GA".into(),
                provider_type: ProviderType::GeminiInteractions,
                api_key: "AIza-ga-key".into(),
                ..Default::default()
            },
            native_web_search: Some(NativeWebSearch::Gemini),
            ..ChatStreamRequest::default()
        }
    }

    #[test]
    fn builds_ga_request_with_interactions_tools_store_false_and_resume_cancel_ops() {
        let mut req = gi_request("models/gemini-3-flash");
        let mut profile = DialectProfile::default_for(ProviderType::GeminiInteractions);
        profile.enable_url_context = true;
        profile.enable_code_execution = true;
        req.resolved_profile = Some(profile.clone());

        let spec = GeminiInteractionsFormat.build_request(&req);
        assert_eq!(spec.url, "https://generativelanguage.googleapis.com/v1/interactions");
        assert_eq!(spec.body["model"], "gemini-3-flash");
        assert_eq!(spec.body["store"], false);
        assert_eq!(spec.body["system_input"], "You are Mio.");
        assert!(spec.body["generation_config"].get("tool_choice").is_none());
        let tools = spec.body["tools"].as_array().unwrap();
        assert_eq!(tools[0], json!({ "type": "google_search" }));
        assert_eq!(tools[1], json!({ "type": "url_context" }));
        assert_eq!(tools[2], json!({ "type": "code_execution" }));

        let mut soft_landing_req = req.clone();
        soft_landing_req.disable_tool_calls = true;
        let soft_spec = GeminiInteractionsFormat.build_request(&soft_landing_req);
        assert_eq!(soft_spec.body["generation_config"]["tool_choice"], "none");

        let resume = build_resume_stream_request(&req.provider, &profile, "int_1", "evt_42", &BTreeMap::new());
        assert_eq!(
            resume.url,
            "https://generativelanguage.googleapis.com/v1/interactions/int_1?stream=true&last_event_id=evt_42"
        );
        let cancel = build_cancel_request(&req.provider, &profile, "int_1", &BTreeMap::new());
        assert_eq!(
            cancel.url,
            "https://generativelanguage.googleapis.com/v1/interactions/int_1/cancel"
        );
    }

    #[test]
    fn previous_interaction_id_sends_delta_and_resends_system() {
        let mut req = gi_request("gemini-3-pro");
        req.messages = vec![
            PromptMessage::text("system", "Rule A"),
            PromptMessage::text("user", "Turn 1"),
            PromptMessage::text("assistant", "Reply 1"),
            PromptMessage::text("user", "Turn 2"),
        ];
        let mut profile = DialectProfile::default_for(ProviderType::GeminiInteractions);
        profile.server_state_mode = ServerStateMode::ChainedIfEligible;
        profile.system_role_mode = SystemRoleMode::SystemInstruction;
        req.resolved_profile = Some(profile);
        req.server_state_resume = Some(ServerStateResume {
            previous_id: "int_prev_9".into(),
            ancestor_hash: "h".into(),
        });

        let spec = GeminiInteractionsFormat.build_request(&req);
        assert_eq!(spec.body["store"], true);
        assert_eq!(spec.body["previous_interaction_id"], "int_prev_9");
        assert_eq!(spec.body["system_instruction"], "Rule A");
        let input = spec.body["input"].as_array().unwrap();
        assert_eq!(input.len(), 1);
        assert_eq!(input[0]["content"], "Turn 2");
    }

    #[test]
    fn parses_ga_steps_sse_and_captures_server_state_anchor() {
        let mut driver = StreamDriver::new(format_for(ProviderType::GeminiInteractions));
        let (evs1, _) = driver.feed_sse_event(
            Some("interaction.created"),
            Some("ev_1"),
            r#"{"interaction":{"id":"int_live_7","status":"in_progress"}}"#,
        );
        assert!(evs1.is_empty());
        assert_eq!(driver.last_event_id.as_deref(), Some("ev_1"));

        let (evs2, _) = driver.feed_sse_event(
            Some("step.delta"),
            Some("ev_2"),
            r#"{"index":0,"delta":{"type":"thought","thought":"plan"}}"#,
        );
        assert_eq!(evs2, vec![ChatStreamEvent::ThinkingDelta("plan".into())]);

        let (evs3, _) = driver.feed_sse_event(
            Some("step.delta"),
            Some("ev_3"),
            r#"{"index":1,"delta":{"type":"text","text":"Hi GA"}}"#,
        );
        assert_eq!(evs3, vec![ChatStreamEvent::TextDelta("Hi GA".into())]);

        let (mut evs4, _) = driver.feed_sse_event(
            Some("interaction.completed"),
            Some("ev_4"),
            r#"{"interaction":{"id":"int_live_7","status":"completed","steps":[],"usage":{"total_input_tokens":10,"total_output_tokens":20,"total_thought_tokens":5}}}"#,
        );
        evs4.extend(driver.finish());
        assert!(evs4.iter().any(|e| matches!(e, ChatStreamEvent::NativeBlockReceived(nb) if nb.payload["kind"] == "server_state_anchor" && nb.payload["remoteId"] == "int_live_7")));
        assert!(evs4.iter().any(|e| matches!(e, ChatStreamEvent::Done { usage: Some(u), .. } if u.completion_tokens == 25)));
    }

    #[test]
    fn step_start_empty_arguments_object_does_not_corrupt_streaming_arguments_delta() {
        let mut driver = StreamDriver::new(format_for(ProviderType::GeminiInteractions));
        driver.feed_sse_event(
            Some("step.start"),
            None,
            r#"{"index":0,"step":{"type":"function_call","id":"call_1","name":"search","arguments":{}}}"#,
        );
        driver.feed_sse_event(
            Some("step.delta"),
            None,
            r#"{"index":0,"delta":{"type":"function_call","arguments_delta":"{\"query\":"}}"#,
        );
        driver.feed_sse_event(
            Some("step.delta"),
            None,
            r#"{"index":0,"delta":{"type":"function_call","arguments_delta":"\"rust\"}"}}"#,
        );
        let (mut evs, _) = driver.feed_sse_event(
            Some("interaction.completed"),
            None,
            r#"{"interaction":{"id":"int_fc_1","status":"completed"}}"#,
        );
        evs.extend(driver.finish());
        let calls = evs.iter().find_map(|e| match e {
            ChatStreamEvent::ToolCalls(c) => Some(c),
            _ => None,
        });
        let calls = calls.expect("expected valid ToolCalls event");
        assert_eq!(calls.len(), 1);
        assert_eq!(calls[0].name, "search");
        assert_eq!(calls[0].arguments.get("query").and_then(Value::as_str), Some("rust"));
    }
}
