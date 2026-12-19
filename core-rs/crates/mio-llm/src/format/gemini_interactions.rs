//! Google Gemini Interactions API（GA `/v1/interactions`）基线流式协议驱动。
//!
//! 完整 GA 特性（工具回传、`last_event_id` 断线续传与取消端点）将于 Wave 5 展开；
//! 本模块提供编译完备的 GA 请求构造、`x-goog-api-key` 鉴权与 `steps`/`step.delta`/`interaction.*` 最小 SSE 解析。

use crate::format::transport::allows_stream_field;
use crate::format::{ChatStreamFormat, HttpRequestSpec};
use crate::headers::auth_headers_for_profile;
use crate::sse::{incomplete_stream, ToolCallAcc};
use crate::types::{ChatStreamEvent, ChatStreamRequest, ReportedTokens, TokenUsage};
use crate::util::{
    deep_merge_json, json_i32, json_i64, json_str, partition_leading_system, without_reserved_keys,
};
use mio_model::{NativeWebSearch, SystemRoleMode};
use serde_json::{json, Map, Value};
use std::collections::BTreeMap;

/// Google Gemini Interactions GA 协议驱动（默认 `POST {base}/interactions` + `x-goog-api-key`）。
pub struct GeminiInteractionsFormat;

impl ChatStreamFormat for GeminiInteractionsFormat {
    fn build_request(&self, request: &ChatStreamRequest) -> HttpRequestSpec {
        let profile = request.effective_profile();
        let mut headers = auth_headers_for_profile(&request.provider, &profile);
        for (k, v) in &request.extra_headers {
            if !k.trim().is_empty() {
                headers.push((k.clone(), v.clone()));
            }
        }
        headers.push(("Content-Type".to_string(), "application/json".to_string()));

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
        if !partitioned.leading_system.is_empty() {
            let sys_key = if profile.system_role_mode == SystemRoleMode::InteractionsSystemInput {
                "system_input"
            } else {
                "system_instruction"
            };
            body.insert(sys_key.into(), Value::String(partitioned.leading_system));
        }

        let input: Vec<Value> = partitioned
            .conversation
            .iter()
            .map(|msg| {
                let role = match msg.role.as_str() {
                    "assistant" => "model",
                    "tool" => "user",
                    other => other,
                };
                json!({ "role": role, "content": msg.texts.join("\n") })
            })
            .collect();
        body.insert("input".into(), Value::Array(input));

        let mut gen_cfg = Map::new();
        if let Some(v) = request.max_tokens { gen_cfg.insert("max_output_tokens".into(), json!(v)); }
        if let Some(v) = request.temperature { gen_cfg.insert("temperature".into(), json!(v)); }
        if let Some(v) = request.top_p { gen_cfg.insert("top_p".into(), json!(v)); }
        if !gen_cfg.is_empty() {
            body.insert("generation_config".into(), Value::Object(gen_cfg));
        }

        let use_search = request.native_web_search == Some(NativeWebSearch::Gemini);
        if use_search || !request.tools.is_empty() {
            let mut tools = Vec::new();
            if use_search {
                tools.push(json!({ "type": "google_search" }));
            }
            tools.extend(request.tools.iter().map(|t| {
                json!({ "type": "function", "name": t.name, "description": t.description, "parameters": t.input_schema })
            }));
            body.insert("tools".into(), Value::Array(tools));
        }

        let filtered = request.extra_body.as_ref().map(without_reserved_keys);
        let merged = deep_merge_json(body, filtered.as_ref());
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
        if let Some(obj) = item.get("arguments").and_then(Value::as_object) {
            if let Ok(serialized) = serde_json::to_string(&Value::Object(obj.clone())) {
                slot.arguments = serialized;
            }
        } else if let Some(chunk) = json_str(item, "arguments_delta")
            .or_else(|| json_str(item, "arguments"))
            .filter(|s| !s.is_empty())
        {
            slot.arguments.push_str(chunk);
        }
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
            Some("interaction.completed" | "interaction.complete") => parse_status_events(frame, true),
            Some("interaction.incomplete" | "interaction.cancelled") => {
                let reason = json_str(frame, "reason").or(ev_type).unwrap_or("interaction.incomplete");
                vec![incomplete_stream(reason)]
            }
            Some("interaction.failed" | "error") => {
                vec![ChatStreamEvent::failed(
                    extract_error_message(frame).unwrap_or("Gemini Interactions 流式错误"),
                )]
            }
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
        Some(
            ReportedTokens {
                input: json_i64(u, "total_input_tokens").or_else(|| json_i64(u, "input_tokens")),
                output: json_i64(u, "total_output_tokens").or_else(|| json_i64(u, "output_tokens")),
                read: json_i64(u, "total_cached_tokens").or_else(|| json_i64(u, "cached_tokens")),
                write: None,
                exclusive_input: false,
            }
            .to_usage(),
        )
    }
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
    let Some(delta) = frame.get("delta").or_else(|| frame.get("step")).and_then(Value::as_object) else {
        return Vec::new();
    };
    match json_str(delta, "type") {
        Some("thought" | "thought_summary") => json_str(delta, "thought")
            .or_else(|| json_str(delta, "text"))
            .filter(|s| !s.is_empty())
            .map(|t| vec![ChatStreamEvent::ThinkingDelta(t.to_string())])
            .unwrap_or_default(),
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
        .map(|obj| ChatStreamEvent::failed(json_str(obj, "message").unwrap_or("Gemini Interactions 步骤失败")))
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::format::{format_for, StreamDriver};
    use crate::types::PromptMessage;
    use mio_model::{Provider, ProviderType};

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
    fn builds_ga_request_strips_models_prefix_blocks_system_extra_body_and_merges_tool_chunks() {
        let mut req = gi_request("models/gemini-2.5-pro");
        let mut extra = Map::new();
        extra.insert("system_input".into(), json!("evil-override"));
        extra.insert("system_instruction".into(), json!("evil-inst"));
        extra.insert("system".into(), json!("evil-claude"));
        extra.insert("custom_flag".into(), json!(true));
        req.extra_body = Some(extra);

        let spec = format_for(ProviderType::GeminiInteractions).build_request(&req);
        assert_eq!(spec.url, "https://generativelanguage.googleapis.com/v1/interactions");
        assert!(spec.headers.iter().any(|(k, v)| k == "x-goog-api-key" && v == "AIza-ga-key"));
        assert_eq!(spec.body["model"], "gemini-2.5-pro");
        assert_eq!(spec.body["stream"], true);
        assert_eq!(spec.body["system_input"], "You are Mio.");
        assert!(spec.body.get("system_instruction").is_none());
        assert!(spec.body.get("system").is_none());
        assert_eq!(spec.body["custom_flag"], true);
        assert_eq!(spec.body["tools"][0]["type"], "google_search");

        // 反例：extra_body 传 null 也绝不可删掉系统提示词
        let mut req_null = gi_request("gemini-2.5-pro");
        let mut extra_null = Map::new();
        extra_null.insert("system_input".into(), Value::Null);
        extra_null.insert("system_instruction".into(), Value::Null);
        req_null.extra_body = Some(extra_null);
        let spec_null = format_for(ProviderType::GeminiInteractions).build_request(&req_null);
        assert_eq!(spec_null.body["system_input"], "You are Mio.");

        // 正例：同一 index 的多片 function_call 参数增量必须合并为单次工具调用
        let mut driver = StreamDriver::new(format_for(ProviderType::GeminiInteractions));
        let mut events = Vec::new();
        for (ev, id, data) in [
            (Some("interaction.created"), Some("evt_001"), r#"{"interaction":{"id":"int_1","status":"in_progress"}}"#),
            (Some("step.delta"), Some("evt_002"), r#"{"delta":{"type":"thought","thought":"分析中"}}"#),
            (Some("step.delta"), Some("evt_003"), r#"{"delta":{"type":"text","text":"你好 GA"}}"#),
            (Some("step.delta"), Some("evt_004"), r#"{"index":0,"delta":{"type":"function_call","id":"fc_1","name":"get_weather","arguments_delta":"{\"city\":"}}"#),
            (Some("step.delta"), Some("evt_005"), r#"{"index":0,"delta":{"type":"function_call","arguments_delta":"\"Beijing\"}"}}"#),
            (Some("interaction.completed"), Some("evt_006"), r#"{"interaction":{"id":"int_1","status":"completed","steps":[],"usage":{"total_input_tokens":50,"total_output_tokens":12,"total_cached_tokens":10}}}"#),
        ] {
            let (chunk, stop) = driver.feed_sse_event(ev, id, data);
            events.extend(chunk);
            if stop {
                break;
            }
        }
        assert_eq!(driver.last_event_id.as_deref(), Some("evt_006"));
        events.extend(driver.finish());

        assert!(events.iter().any(|e| matches!(e, ChatStreamEvent::ThinkingDelta(t) if t == "分析中")));
        assert!(events.iter().any(|e| matches!(e, ChatStreamEvent::TextDelta(t) if t == "你好 GA")));
        let calls = events.iter().find_map(|e| match e {
            ChatStreamEvent::ToolCalls(c) => Some(c),
            _ => None,
        }).expect("expected merged ToolCalls");
        assert_eq!(calls.len(), 1);
        assert_eq!(calls[0].id, "fc_1");
        assert_eq!(calls[0].name, "get_weather");
        assert_eq!(calls[0].arguments["city"], "Beijing");
        assert!(matches!(
            events.last(),
            Some(ChatStreamEvent::Done { usage: Some(u), paused: false })
                if u.prompt_tokens == 50 && u.completion_tokens == 12 && u.cached_tokens == 10
        ));
    }

    #[test]
    fn interaction_completed_and_status_update_non_success_statuses_never_emit_done() {
        for (ev, payload, expected_substr) in [
            (
                "interaction.completed",
                r#"{"interaction":{"status":"failed","error":{"message":"backend boom"}}}"#,
                "backend boom",
            ),
            (
                "interaction.completed",
                r#"{"interaction":{"status":"cancelled"}}"#,
                "cancelled",
            ),
            (
                "interaction.completed",
                r#"{"interaction":{"status":"incomplete","incomplete_reason":"max_output_tokens"}}"#,
                "max_output_tokens",
            ),
            (
                "interaction.status_update",
                r#"{"interaction":{"status":"failed","error":{"message":"mid-stream fail"}}}"#,
                "mid-stream fail",
            ),
        ] {
            let mut driver = StreamDriver::new(format_for(ProviderType::GeminiInteractions));
            let (evs, stop) = driver.feed_sse_event(Some(ev), Some("evt_err"), payload);
            assert!(stop, "non-success status must stop stream: {payload}");
            let mut all = evs;
            all.extend(driver.finish());
            assert!(
                !all.iter().any(|e| matches!(e, ChatStreamEvent::Done { .. })),
                "must NEVER emit Done on {payload}, got {all:?}"
            );
            assert!(
                matches!(all.last(), Some(ChatStreamEvent::Failed { message, .. }) if message.contains(expected_substr)),
                "expected Failed containing {expected_substr:?}, got {all:?}"
            );
        }
    }
}
