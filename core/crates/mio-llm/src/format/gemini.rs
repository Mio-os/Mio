use crate::format::{ChatStreamFormat, HttpRequestSpec};
use crate::headers::{auth_headers_for_profile, merge_extra_headers_ci, upsert_header_ci};
use crate::types::{ChatStreamEvent, ChatStreamRequest, PromptMessage, ReportedTokens, TokenUsage};
use crate::util::{
    deep_merge_json, encode_image_inline_with, encode_videos_for_format, json_i64, json_str,
    partition_leading_system, stream_end, without_reserved_keys, HostImageEncoderFn, ToolCallAcc,
};
use mio_model::{
    provider_catalog, provider_native_web_search_allows_tools, DialectProfile, NativeWebSearch,
    ThinkingWireMode, VideoInputFormat,
};
use serde_json::{json, Map, Value};
use std::collections::{BTreeMap, HashMap};

const SUCCESSFUL_FINISH_REASONS: &[&str] = &["STOP"];
const SKIP_SIGNATURE_VALIDATOR: &str = "skip_thought_signature_validator";

/// Google Gemini 原生流式格式（`POST {base}{path}/{model}:streamGenerateContent?alt=sse`）。
pub struct GeminiFormat;

impl ChatStreamFormat for GeminiFormat {
    fn reads_past_completion(&self) -> bool {
        true
    }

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

        let model_seg = request
            .model_id
            .strip_prefix("models/")
            .unwrap_or(&request.model_id);
        let url = format!(
            "{}{}/{model_seg}:streamGenerateContent?alt=sse",
            request.provider.request_base_url(),
            request.provider.request_path(),
        );

        let partitioned = partition_leading_system(&request.messages);
        let mut body = Map::new();
        if !partitioned.leading_system.is_empty() {
            body.insert(
                "systemInstruction".into(),
                json!({
                    "parts": [{ "text": partitioned.leading_system }]
                }),
            );
        }
        let use_search = request.native_web_search == Some(NativeWebSearch::Gemini);
        let allow_tools = !use_search
            || provider_native_web_search_allows_tools(&request.provider, &request.model_id);
        let has_tools = allow_tools && !request.tools.is_empty();
        let use_url_ctx = profile.enable_url_context;
        let use_code_exec = profile.enable_code_execution;
        if use_search || has_tools || use_url_ctx || use_code_exec {
            let mut tools_arr = Vec::new();
            if use_search {
                tools_arr.push(json!({ "google_search": {} }));
            }
            if use_url_ctx {
                tools_arr.push(json!({ "url_context": {} }));
            }
            if use_code_exec {
                tools_arr.push(json!({ "code_execution": {} }));
            }
            if has_tools {
                let decls: Vec<Value> = request
                    .tools
                    .iter()
                    .map(|tool| {
                        json!({
                            "name": tool.name,
                            "description": tool.description,
                            "parameters": tool.input_schema,
                        })
                    })
                    .collect();
                tools_arr.push(json!({ "functionDeclarations": decls }));
            }
            body.insert("tools".into(), Value::Array(tools_arr));
        }
        let mut tool_cfg = Map::new();
        if use_search && has_tools {
            tool_cfg.insert("includeServerSideToolInvocations".into(), json!(true));
        }
        if request.disable_tool_calls && (use_search || has_tools) {
            tool_cfg.insert(
                "functionCallingConfig".into(),
                json!({ "mode": "NONE" }),
            );
        }
        if !tool_cfg.is_empty() {
            body.insert("toolConfig".into(), Value::Object(tool_cfg));
        }

        let is_gemini3_plus = provider_catalog::advisory_is_gemini_3_or_newer(&request.model_id);
        let videos = encode_videos_for_format(
            &partitioned.conversation,
            VideoInputFormat::GeminiInline,
            request.video_input_format,
        );
        body.insert(
            "contents".into(),
            Value::Array(build_gemini_contents(
                &partitioned.conversation,
                is_gemini3_plus,
                &videos,
                host_image_encoder,
            )),
        );

        let mut gen_cfg = Map::new();
        if let Some(max_tokens) = request.max_tokens {
            gen_cfg.insert("maxOutputTokens".into(), json!(max_tokens));
        }
        if let Some(temperature) = request.temperature {
            gen_cfg.insert("temperature".into(), json!(temperature));
        }
        if let Some(top_p) = request.top_p {
            gen_cfg.insert("topP".into(), json!(top_p));
        }
        body.insert("generationConfig".into(), Value::Object(gen_cfg));

        let filtered = request.extra_body.as_ref().map(without_reserved_keys);
        let mut merged = deep_merge_json(body, filtered.as_ref());
        enforce_gemini_thinking_xor(&mut merged, &profile, is_gemini3_plus);

        HttpRequestSpec {
            url,
            headers,
            body: Value::Object(merged),
        }
    }

    fn accumulate_tool_calls(
        &self,
        frame: &Map<String, Value>,
        acc: &mut BTreeMap<i32, ToolCallAcc>,
    ) {
        let Some(parts) = frame
            .get("candidates")
            .and_then(Value::as_array)
            .and_then(|c| c.first())
            .and_then(Value::as_object)
            .and_then(|c| c.get("content"))
            .and_then(Value::as_object)
            .and_then(|c| c.get("parts"))
            .and_then(Value::as_array)
        else {
            return;
        };

        // 两遍扫描：先收集落在非函数调用 part 上的孤立 thoughtSignature，再绑定到 functionCall。
        let mut orphan_signature: Option<String> = None;
        for part in parts {
            let Some(p) = part.as_object() else {
                continue;
            };
            if p.get("functionCall").and_then(Value::as_object).is_some()
                || p.get("toolCall").and_then(Value::as_object).is_some()
                || p.get("toolResponse").and_then(Value::as_object).is_some()
            {
                continue;
            }
            if let Some(sig) = json_str(p, "thoughtSignature") {
                orphan_signature = Some(sig.to_string());
            }
        }

        let mut inline_sig_seen = false;
        for part in parts {
            let Some(p) = part.as_object() else {
                continue;
            };
            let Some(fc) = p.get("functionCall").and_then(Value::as_object) else {
                continue;
            };
            let Some(name) = json_str(fc, "name") else {
                continue;
            };
            let next_idx = acc.len() as i32;
            let slot = acc.entry(next_idx).or_default();
            let call_id = json_str(fc, "id")
                .filter(|s| !s.trim().is_empty())
                .unwrap_or(name);
            slot.id = Some(call_id.to_string());
            slot.name = Some(name.to_string());
            let args = fc
                .get("args")
                .and_then(Value::as_object)
                .and_then(|m| serde_json::to_string(&Value::Object(m.clone())).ok())
                .unwrap_or_else(|| "{}".to_string());
            slot.arguments.push_str(&args);
            if let Some(sig) = json_str(p, "thoughtSignature") {
                slot.thought_signature = Some(sig.to_string());
                inline_sig_seen = true;
            }
        }

        if let (Some(sig), false) = (orphan_signature, inline_sig_seen) {
            if let Some(slot) = acc
                .values_mut()
                .find(|s| s.name.is_some() && s.thought_signature.is_none())
            {
                slot.thought_signature = Some(sig);
            }
        }
    }

    fn parse_delta(&self, frame: &Map<String, Value>) -> Vec<ChatStreamEvent> {
        if let Some(reason) = frame
            .get("promptFeedback")
            .and_then(Value::as_object)
            .and_then(|pf| json_str(pf, "blockReason"))
        {
            return vec![ChatStreamEvent::failed(format!("内容被拦截：{reason}"))];
        }
        if let Some(err) = frame.get("error").and_then(Value::as_object) {
            let msg = json_str(err, "message").unwrap_or("生成失败");
            return vec![ChatStreamEvent::failed(msg)];
        }
        let Some(candidate) = frame
            .get("candidates")
            .and_then(Value::as_array)
            .and_then(|c| c.first())
            .and_then(Value::as_object)
        else {
            return Vec::new();
        };

        let mut events = Vec::new();
        if let Some(parts) = candidate
            .get("content")
            .and_then(Value::as_object)
            .and_then(|c| c.get("parts"))
            .and_then(Value::as_array)
        {
            for part in parts {
                if let Some(p) = part.as_object() {
                    events.extend(parse_gemini_part(p));
                }
            }
        }

        if let Some(gm) = candidate.get("groundingMetadata").and_then(Value::as_object) {
            let queries: Vec<Value> = gm
                .get("webSearchQueries")
                .and_then(Value::as_array)
                .map(|arr| {
                    arr.iter()
                        .filter_map(|v| v.as_str().map(str::trim).filter(|s| !s.is_empty()))
                        .map(|s| Value::String(s.to_string()))
                        .collect()
                })
                .unwrap_or_default();
            let sources: Vec<Value> = gm
                .get("groundingChunks")
                .and_then(Value::as_array)
                .map(|arr| {
                    arr.iter()
                        .filter_map(|v| v.get("web").and_then(Value::as_object))
                        .filter_map(|w| {
                            let url = json_str(w, "uri").filter(|u| !u.is_empty())?;
                            let title = json_str(w, "title").unwrap_or(url);
                            Some(json!({ "title": title, "url": url }))
                        })
                        .collect()
                })
                .unwrap_or_default();
            if !queries.is_empty() || !sources.is_empty() {
                events.push(ChatStreamEvent::SearchUpdate(json!({
                    "provider": "gemini",
                    "status": "completed",
                    "queries": queries,
                    "sources": sources
                })));
            }
        }

        if let Some(end) = stream_end(json_str(candidate, "finishReason"), SUCCESSFUL_FINISH_REASONS)
        {
            events.push(end);
        }
        events
    }

    fn parse_usage(&self, frame: &Map<String, Value>) -> Option<TokenUsage> {
        let u = frame.get("usageMetadata")?.as_object()?;
        let candidates = json_i64(u, "candidatesTokenCount");
        let thoughts = json_i64(u, "thoughtsTokenCount");
        let output = match (candidates, thoughts) {
            (Some(c), Some(t)) => Some(c.saturating_add(t)),
            (Some(c), None) => Some(c),
            (None, Some(t)) => Some(t),
            (None, None) => None,
        };
        Some(
            ReportedTokens {
                input: json_i64(u, "promptTokenCount"),
                output,
                read: json_i64(u, "cachedContentTokenCount"),
                write: None,
                exclusive_input: false,
            }
            .to_usage(),
        )
    }
}

/// 强制 Gemini `thinkingBudget`（2.5 系）与 `thinkingLevel`（3+/4 系，含 `"xhigh"`）严格 XOR，
/// 且 `ThinkingWireMode::Omit` 绝不误发 `includeThoughts: true`。
fn enforce_gemini_thinking_xor(
    body: &mut Map<String, Value>,
    profile: &DialectProfile,
    is_gemini3_plus: bool,
) {
    let Some(gen_cfg) = body.get_mut("generationConfig").and_then(Value::as_object_mut) else {
        return;
    };
    let explicit_mode = profile.preset_id.is_some()
        || !matches!(profile.thinking_wire_mode, ThinkingWireMode::Omit);
    match profile.thinking_wire_mode {
        ThinkingWireMode::Omit if explicit_mode => {
            gen_cfg.remove("thinkingConfig");
            return;
        }
        ThinkingWireMode::ExplicitDisabled => {
            if is_gemini3_plus {
                gen_cfg.insert(
                    "thinkingConfig".into(),
                    json!({ "thinkingLevel": "minimal", "includeThoughts": false }),
                );
            } else {
                gen_cfg.insert(
                    "thinkingConfig".into(),
                    json!({ "thinkingBudget": 0, "includeThoughts": false }),
                );
            }
            return;
        }
        _ => {}
    }

    let Some(tc) = gen_cfg.get_mut("thinkingConfig").and_then(Value::as_object_mut) else {
        if let (ThinkingWireMode::LegacyBudget, Some(budget)) =
            (profile.thinking_wire_mode, profile.thinking_budget_tokens)
        {
            gen_cfg.insert(
                "thinkingConfig".into(),
                json!({ "thinkingBudget": budget, "includeThoughts": true }),
            );
        }
        return;
    };

    let has_level = tc.contains_key("thinkingLevel");
    let has_budget = tc.contains_key("thinkingBudget");
    match profile.thinking_wire_mode {
        ThinkingWireMode::LegacyBudget => {
            tc.remove("thinkingLevel");
            if !tc.contains_key("thinkingBudget") {
                if let Some(budget) = profile.thinking_budget_tokens {
                    tc.insert("thinkingBudget".into(), json!(budget));
                }
            }
        }
        ThinkingWireMode::Level => {
            tc.remove("thinkingBudget");
        }
        _ if has_level && has_budget => {
            if is_gemini3_plus {
                tc.remove("thinkingBudget");
            } else {
                tc.remove("thinkingLevel");
            }
        }
        _ => {}
    }
    // 若 thinkingConfig 已空，或显式方言剥离后仅余裸 includeThoughts，则整块移除防部分模型 400
    let only_bare_include_thoughts =
        tc.len() == 1 && tc.contains_key("includeThoughts") && profile.preset_id.is_some();
    if tc.is_empty() || only_bare_include_thoughts {
        gen_cfg.remove("thinkingConfig");
    }
}

/// Gemini part 路由：`thought` 为字符串（3 系）直接作思考；`thought: true`（2.5 系）时 `text` 作思考。
fn parse_gemini_part(part: &Map<String, Value>) -> Vec<ChatStreamEvent> {
    let text = json_str(part, "text");
    let thought = part.get("thought");
    if let Some(Value::String(thought_text)) = thought {
        if !thought_text.is_empty() {
            return vec![ChatStreamEvent::ThinkingDelta(thought_text.clone())];
        }
    }
    let Some(text) = text else {
        return Vec::new();
    };
    let thought_flag = matches!(thought, Some(Value::Bool(true)));
    if thought_flag {
        if text.is_empty() {
            Vec::new()
        } else {
            vec![ChatStreamEvent::ThinkingDelta(text.to_string())]
        }
    } else {
        vec![ChatStreamEvent::TextDelta(text.to_string())]
    }
}

fn build_gemini_contents(
    messages: &[PromptMessage],
    is_gemini3_plus: bool,
    videos: &HashMap<usize, Vec<String>>,
    host_image_encoder: Option<&HostImageEncoderFn>,
) -> Vec<Value> {
    let mut out = Vec::new();
    let mut i = 0;
    while i < messages.len() {
        let msg = &messages[i];
        if !msg.tool_calls.is_empty() {
            let needs_fallback = is_gemini3_plus
                && msg
                    .tool_calls
                    .first()
                    .and_then(|tc| tc.thought_signature.as_ref())
                    .is_none();
            let mut parts = Vec::new();
            for text in &msg.texts {
                parts.push(json!({ "text": text }));
            }
            for (call_idx, tc) in msg.tool_calls.iter().enumerate() {
                let mut fc = Map::new();
                if is_gemini3_plus && !tc.id.trim().is_empty() && tc.id != tc.name {
                    fc.insert("id".into(), Value::String(tc.id.clone()));
                }
                fc.insert("name".into(), Value::String(tc.name.clone()));
                fc.insert("args".into(), Value::Object(tc.arguments.clone()));

                let mut part = Map::new();
                part.insert("functionCall".into(), Value::Object(fc));
                if let Some(sig) = &tc.thought_signature {
                    part.insert("thoughtSignature".into(), Value::String(sig.clone()));
                } else if needs_fallback && call_idx == 0 {
                    part.insert(
                        "thoughtSignature".into(),
                        Value::String(SKIP_SIGNATURE_VALIDATOR.to_string()),
                    );
                }
                parts.push(Value::Object(part));
            }
            out.push(json!({ "role": "model", "parts": parts }));
            i += 1;
        } else if msg.role == "tool" {
            let mut parts = Vec::new();
            while i < messages.len() && messages[i].role == "tool" {
                let t = &messages[i];
                let name = t.tool_name.as_deref().unwrap_or("");
                let mut fr = Map::new();
                if is_gemini3_plus {
                    if let Some(call_id) = t
                        .tool_call_id
                        .as_deref()
                        .filter(|id| !id.trim().is_empty() && *id != name)
                    {
                        fr.insert("id".into(), Value::String(call_id.to_string()));
                    }
                }
                fr.insert("name".into(), Value::String(name.to_string()));
                fr.insert("response".into(), json!({ "result": t.texts.join("\n") }));
                parts.push(json!({ "functionResponse": Value::Object(fr) }));
                i += 1;
            }
            while i < messages.len()
                && messages[i].role == "user"
                && messages[i].tool_calls.is_empty()
            {
                let clips = videos.get(&i).map(Vec::as_slice).unwrap_or(&[]);
                push_gemini_user_parts(&mut parts, &messages[i], clips, host_image_encoder);
                i += 1;
            }
            out.push(json!({ "role": "user", "parts": parts }));
        } else if msg.role == "user" {
            let mut parts = Vec::new();
            while i < messages.len()
                && messages[i].role == "user"
                && messages[i].tool_calls.is_empty()
            {
                let clips = videos.get(&i).map(Vec::as_slice).unwrap_or(&[]);
                push_gemini_user_parts(&mut parts, &messages[i], clips, host_image_encoder);
                i += 1;
            }
            out.push(json!({ "role": "user", "parts": parts }));
        } else {
            let mut parts = Vec::new();
            push_gemini_user_parts(&mut parts, msg, &[], host_image_encoder);
            out.push(json!({ "role": "model", "parts": parts }));
            i += 1;
        }
    }
    out
}

fn push_gemini_user_parts(
    parts: &mut Vec<Value>,
    msg: &PromptMessage,
    video_clips: &[String],
    host_image_encoder: Option<&HostImageEncoderFn>,
) {
    for text in &msg.texts {
        parts.push(json!({ "text": text }));
    }
    for data in video_clips {
        parts.push(json!({
            "inlineData": {
                "mimeType": "video/mp4",
                "data": data,
            }
        }));
    }
    for img in &msg.images {
        if let Some((mime, b64)) = encode_image_inline_with(img, host_image_encoder) {
            parts.push(json!({
                "inlineData": {
                    "mimeType": mime,
                    "data": b64,
                }
            }));
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::types::ToolCall;
    use mio_model::{Provider, ProviderType};

    fn request_with_unsigned_tool_round(model_id: &str) -> ChatStreamRequest {
        let assistant_call = PromptMessage {
            role: "assistant".into(),
            tool_calls: vec![ToolCall {
                id: "call_42".into(),
                name: "lookup".into(),
                arguments: Map::new(),
                thought_signature: None,
            }],
            ..Default::default()
        };
        let tool_result = PromptMessage::tool_result("call_42", "lookup", "ok");
        ChatStreamRequest {
            messages: vec![
                PromptMessage::text("user", "hi"),
                assistant_call,
                tool_result,
            ],
            model_id: model_id.into(),
            provider: Provider {
                id: "p_g".into(),
                name: "Gemini".into(),
                provider_type: ProviderType::Google,
                ..Default::default()
            },
            max_tokens: None,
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
    fn gemini_3_plus_tool_signature_and_call_id_follow_advisory_catalog() {
        // 正例：Gemini 3/4 系列按单源目录启用 thoughtSignature 兜底与 functionCall/Response id
        for model_id in ["gemini-3-pro", "models/gemini-4-carbon"] {
            let spec = GeminiFormat.build_request(&request_with_unsigned_tool_round(model_id));
            let call_part = &spec.body["contents"][1]["parts"][0];
            assert_eq!(call_part["thoughtSignature"], SKIP_SIGNATURE_VALIDATOR, "{model_id}");
            assert_eq!(call_part["functionCall"]["id"], "call_42", "{model_id}");
            let resp_part = &spec.body["contents"][2]["parts"][0];
            assert_eq!(resp_part["functionResponse"]["id"], "call_42", "{model_id}");
        }

        // 反例：Gemini 2.5、边界防误伤 gemini-30-pro 与未知 Day-0 gemini-5-pro 不强行注入 3+ 兼容字段
        for model_id in ["gemini-2.5-flash", "gemini-30-pro", "gemini-5-pro"] {
            let spec = GeminiFormat.build_request(&request_with_unsigned_tool_round(model_id));
            let call_part = &spec.body["contents"][1]["parts"][0];
            assert!(call_part.get("thoughtSignature").is_none(), "{model_id}");
            assert!(call_part["functionCall"].get("id").is_none(), "{model_id}");
            let resp_part = &spec.body["contents"][2]["parts"][0];
            assert!(resp_part["functionResponse"].get("id").is_none(), "{model_id}");
        }
    }
}
