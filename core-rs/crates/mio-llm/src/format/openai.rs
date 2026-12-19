use crate::format::{ChatStreamFormat, HttpRequestSpec};
use crate::headers::auth_headers_for_profile;
use crate::types::{ChatStreamEvent, ChatStreamRequest, ReportedTokens, TokenUsage};
use crate::util::{
    deep_merge_json, encode_videos_for_format, image_url_for_openai, json_i32, json_i64, json_str,
    stream_end, without_reserved_keys, ToolCallAcc,
};
use mio_model::{MaxTokensField, SystemRoleMode, ThinkingWireMode, VideoInputFormat};
use serde_json::{json, Map, Value};
use std::collections::BTreeMap;

const SUCCESSFUL_FINISH_REASONS: &[&str] = &["stop", "tool_calls", "function_call"];

/// OpenAI Chat Completions 及所有 OpenAI 兼容网关（DeepSeek / OpenRouter / Mistral 等）。
pub struct OpenAiFormat;

impl ChatStreamFormat for OpenAiFormat {
    fn reads_past_completion(&self) -> bool {
        true
    }

    fn build_request(&self, request: &ChatStreamRequest) -> HttpRequestSpec {
        let profile = request.effective_profile();
        let mut headers = auth_headers_for_profile(&request.provider, &profile);
        for (k, v) in &request.extra_headers {
            if !k.trim().is_empty() {
                headers.push((k.clone(), v.clone()));
            }
        }
        headers.push(("Content-Type".to_string(), "application/json".to_string()));

        let mut body = Map::new();
        body.insert("model".into(), Value::String(request.model_id.clone()));
        body.insert("stream".into(), Value::Bool(request.stream));
        if request.stream && profile.send_stream_options {
            body.insert("stream_options".into(), json!({ "include_usage": true }));
        }
        if let Some(max_tokens) = request.max_tokens {
            let max_key = match profile.max_tokens_field {
                MaxTokensField::MaxCompletionTokens => "max_completion_tokens",
                MaxTokensField::MaxTokens | MaxTokensField::MaxOutputTokens => "max_tokens",
            };
            body.insert(max_key.into(), json!(max_tokens));
        }
        if let Some(temperature) = request.temperature {
            body.insert("temperature".into(), json!(temperature));
        }
        if let Some(top_p) = request.top_p {
            body.insert("top_p".into(), json!(top_p));
        }
        if let Some(key) = profile
            .prompt_cache_key
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            body.insert("prompt_cache_key".into(), Value::String(key.to_string()));
        }
        if profile.thinking_wire_mode == ThinkingWireMode::ExplicitDisabled {
            body.insert("reasoning_effort".into(), Value::String("none".to_string()));
        }

        if !request.tools.is_empty() {
            let tools = request
                .tools
                .iter()
                .map(|tool| {
                    json!({
                        "type": "function",
                        "function": {
                            "name": tool.name,
                            "description": tool.description,
                            "parameters": tool.input_schema,
                        }
                    })
                })
                .collect();
            body.insert("tools".into(), Value::Array(tools));
            if request.disable_tool_calls {
                body.insert("tool_choice".into(), Value::String("none".into()));
            }
        }

        let videos = encode_videos_for_format(
            &request.messages,
            VideoInputFormat::ChatVideoUrl,
            request.video_input_format,
        );
        let messages = request
            .messages
            .iter()
            .enumerate()
            .map(|(idx, msg)| {
                let mut m = Map::new();
                let wire_role = if msg.role == "system"
                    && profile.system_role_mode == SystemRoleMode::Developer
                {
                    "developer"
                } else {
                    msg.role.as_str()
                };
                m.insert("role".into(), Value::String(wire_role.to_string()));
                if msg.role == "tool" {
                    if let Some(id) = &msg.tool_call_id {
                        m.insert("tool_call_id".into(), Value::String(id.clone()));
                    }
                    m.insert("content".into(), Value::String(msg.texts.join("\n")));
                } else if !msg.tool_calls.is_empty() {
                    if !msg.reasoning.is_empty() {
                        m.insert("reasoning_content".into(), Value::String(msg.reasoning.clone()));
                    }
                    if !msg.texts.is_empty() {
                        m.insert("content".into(), Value::String(msg.texts.join("\n")));
                    }
                    let tool_calls = msg
                        .tool_calls
                        .iter()
                        .map(|tc| {
                            let args_str = serde_json::to_string(&Value::Object(tc.arguments.clone()))
                                .unwrap_or_else(|_| "{}".to_string());
                            json!({
                                "id": tc.id,
                                "type": "function",
                                "function": {
                                    "name": tc.name,
                                    "arguments": args_str,
                                }
                            })
                        })
                        .collect();
                    m.insert("tool_calls".into(), Value::Array(tool_calls));
                } else {
                    if !msg.reasoning.is_empty() {
                        m.insert("reasoning_content".into(), Value::String(msg.reasoning.clone()));
                    }
                    let images: Vec<String> = msg
                        .images
                        .iter()
                        .filter_map(image_url_for_openai)
                        .collect();
                    let clips = videos.get(&idx).map(Vec::as_slice).unwrap_or(&[]);
                    if images.is_empty() && clips.is_empty() && msg.texts.len() == 1 {
                        m.insert("content".into(), Value::String(msg.texts[0].clone()));
                    } else {
                        let mut parts = Vec::new();
                        for text in &msg.texts {
                            parts.push(json!({ "type": "text", "text": text }));
                        }
                        for data in clips {
                            parts.push(json!({
                                "type": "video_url",
                                "video_url": { "url": format!("data:video/mp4;base64,{data}") }
                            }));
                        }
                        for img in images {
                            parts.push(json!({
                                "type": "image_url",
                                "image_url": { "url": img }
                            }));
                        }
                        m.insert("content".into(), Value::Array(parts));
                    }
                }
                Value::Object(m)
            })
            .collect();
        body.insert("messages".into(), Value::Array(messages));

        let filtered = request.extra_body.as_ref().map(without_reserved_keys);
        let mut merged = deep_merge_json(body, filtered.as_ref());
        if !request.stream {
            merged.remove("stream_options");
        }
        if profile.thinking_wire_mode == ThinkingWireMode::Omit && profile.preset_id.is_some() {
            merged.remove("reasoning_effort");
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
        let Some(calls) = frame
            .get("choices")
            .and_then(Value::as_array)
            .and_then(|c| c.first())
            .and_then(Value::as_object)
            .and_then(|c| c.get("delta"))
            .and_then(Value::as_object)
            .and_then(|d| d.get("tool_calls"))
            .and_then(Value::as_array)
        else {
            return;
        };

        for (fallback_idx, elem) in calls.iter().enumerate() {
            let Some(obj) = elem.as_object() else {
                continue;
            };
            let index = json_i32(obj, "index").unwrap_or_else(|| {
                if calls.len() == 1 && acc.len() == 1 {
                    *acc.keys().next().unwrap_or(&0)
                } else {
                    fallback_idx as i32
                }
            });
            let slot = acc.entry(index).or_default();
            if let Some(id) = json_str(obj, "id") {
                slot.id = Some(id.to_string());
            }
            let fn_obj = obj.get("function").and_then(Value::as_object);
            let name = fn_obj
                .and_then(|f| json_str(f, "name"))
                .or_else(|| json_str(obj, "name"));
            if let Some(name) = name.filter(|s| !s.is_empty()) {
                match &mut slot.name {
                    // 部分兼容网关会在每个增量分片重复携带完整 function.name；相同名去重，分段碎片仍正常拼接
                    Some(existing) if existing == name => {}
                    Some(existing) if !existing.is_empty() => existing.push_str(name),
                    _ => slot.name = Some(name.to_string()),
                }
            }
            if let Some(args) = fn_obj.and_then(|f| json_str(f, "arguments")) {
                slot.arguments.push_str(args);
            }
            if let Some(args) = json_str(obj, "arguments") {
                slot.arguments.push_str(args);
            }
        }
    }

    fn parse_delta(&self, frame: &Map<String, Value>) -> Vec<ChatStreamEvent> {
        if let Some(err) = frame.get("error").and_then(Value::as_object) {
            let msg = json_str(err, "message").unwrap_or("生成失败");
            return vec![ChatStreamEvent::failed(msg)];
        }
        let Some(choice) = frame
            .get("choices")
            .and_then(Value::as_array)
            .and_then(|c| c.first())
            .and_then(Value::as_object)
        else {
            return Vec::new();
        };

        let mut events = choice
            .get("delta")
            .and_then(Value::as_object)
            .map(parse_openai_delta)
            .unwrap_or_default();

        if let Some(end) = stream_end(json_str(choice, "finish_reason"), SUCCESSFUL_FINISH_REASONS)
        {
            events.push(end);
        }
        events
    }

    fn parse_usage(&self, frame: &Map<String, Value>) -> Option<TokenUsage> {
        let u = frame.get("usage")?.as_object()?;
        let cached = u
            .get("prompt_tokens_details")
            .and_then(Value::as_object)
            .and_then(|d| json_i64(d, "cached_tokens"));
        let reasoning_tokens = u
            .get("completion_tokens_details")
            .and_then(Value::as_object)
            .and_then(|d| json_i64(d, "reasoning_tokens"));
        let completion = json_i64(u, "completion_tokens").or(reasoning_tokens);
        Some(
            ReportedTokens {
                input: json_i64(u, "prompt_tokens"),
                output: completion,
                read: cached,
                write: None,
                exclusive_input: false,
            }
            .to_usage(),
        )
    }
}

/// OpenAI Chat Completions delta 路由：
/// 1. 思考字段：`reasoning_content`（DeepSeek）→ `reasoning`（OpenRouter 等网关）
/// 2. `content`：数组（Mistral 思考/正文块）或字符串（标准正文）
fn parse_openai_delta(delta: &Map<String, Value>) -> Vec<ChatStreamEvent> {
    let mut out = Vec::new();
    let reasoning = json_str(delta, "reasoning_content").or_else(|| json_str(delta, "reasoning"));
    if let Some(r) = reasoning.filter(|s| !s.is_empty()) {
        out.push(ChatStreamEvent::ThinkingDelta(r.to_string()));
    }
    match delta.get("content") {
        Some(Value::String(s)) if !s.is_empty() => {
            out.push(ChatStreamEvent::TextDelta(s.clone()));
        }
        Some(Value::Array(arr)) => {
            for item in arr {
                let Some(obj) = item.as_object() else {
                    continue;
                };
                match json_str(obj, "type") {
                    Some("thinking") => {
                        if let Some(inner_arr) = obj.get("thinking").and_then(Value::as_array) {
                            for inner in inner_arr {
                                if let Some(t) = inner
                                    .as_object()
                                    .and_then(|m| json_str(m, "text"))
                                    .filter(|s| !s.trim().is_empty())
                                {
                                    out.push(ChatStreamEvent::ThinkingDelta(t.to_string()));
                                }
                            }
                        }
                    }
                    Some("text") => {
                        if let Some(t) = json_str(obj, "text").filter(|s| !s.is_empty()) {
                            out.push(ChatStreamEvent::TextDelta(t.to_string()));
                        }
                    }
                    _ => {}
                }
            }
        }
        _ => {}
    }
    out
}
