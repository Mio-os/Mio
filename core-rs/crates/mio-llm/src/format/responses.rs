use crate::format::{ChatStreamFormat, HttpRequestSpec};
use crate::types::{
    ChatStreamEvent, ChatStreamRequest, NativeBlock, PromptMessage, ReportedTokens, TokenUsage,
};
use crate::util::{
    auth_headers, deep_merge_json, image_url_for_openai, incomplete_stream, json_i32, json_i64,
    json_str, without_reserved_keys, NativeBlockAcc, ToolCallAcc,
};
use mio_model::{NativeWebSearch, ProviderType};
use serde_json::{json, Map, Value};
use std::collections::BTreeMap;

/// OpenAI Responses API（`POST {base}/responses`，无状态 `store: false`，加密推理块原样回传）。
pub struct OpenAiResponsesFormat;

impl ChatStreamFormat for OpenAiResponsesFormat {
    fn build_request(&self, request: &ChatStreamRequest) -> HttpRequestSpec {
        let mut headers = auth_headers(&request.provider);
        for (k, v) in &request.extra_headers {
            if !k.trim().is_empty() {
                headers.push((k.clone(), v.clone()));
            }
        }
        headers.push(("Content-Type".to_string(), "application/json".to_string()));

        let mut body = Map::new();
        body.insert("model".into(), Value::String(request.model_id.clone()));
        body.insert("stream".into(), Value::Bool(true));
        body.insert("store".into(), Value::Bool(false));
        body.insert(
            "include".into(),
            json!(["reasoning.encrypted_content"]),
        );
        if let Some(max_tokens) = request.max_tokens {
            body.insert("max_output_tokens".into(), json!(max_tokens));
        }
        if let Some(temperature) = request.temperature {
            body.insert("temperature".into(), json!(temperature));
        }
        if let Some(top_p) = request.top_p {
            body.insert("top_p".into(), json!(top_p));
        }
        let use_search = request.native_web_search == Some(NativeWebSearch::OpenAi);
        if !request.tools.is_empty() || use_search {
            let mut tools = Vec::new();
            if use_search {
                tools.push(json!({ "type": "web_search" }));
            }
            tools.extend(request.tools.iter().map(|tool| {
                json!({
                    "type": "function",
                    "name": tool.name,
                    "description": tool.description,
                    "parameters": tool.input_schema,
                })
            }));
            body.insert("tools".into(), Value::Array(tools));
            if request.disable_tool_calls {
                body.insert("tool_choice".into(), Value::String("none".into()));
            }
        }

        let videos_map = crate::util::encode_videos_for_format(
            &request.messages,
            mio_model::VideoInputFormat::ChatVideoUrl,
            request.video_input_format,
        );
        let mut input = Vec::new();
        for (idx, msg) in request.messages.iter().enumerate() {
            let clips = videos_map.get(&idx).map(Vec::as_slice).unwrap_or(&[]);
            push_input_items(&mut input, msg, clips);
        }
        body.insert("input".into(), Value::Array(input));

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
        let Some(event_type) = json_str(frame, "type") else {
            return;
        };
        let Some(index) = json_i32(frame, "output_index") else {
            return;
        };
        match event_type {
            "response.output_item.added" => {
                let Some(item) = frame.get("item").and_then(Value::as_object) else {
                    return;
                };
                if json_str(item, "type") != Some("function_call") {
                    return;
                }
                let slot = acc.entry(index).or_default();
                if let Some(id) = json_str(item, "call_id") {
                    slot.id = Some(id.to_string());
                }
                if let Some(name) = json_str(item, "name") {
                    slot.name = Some(name.to_string());
                }
                if let Some(args) = json_str(item, "arguments").filter(|s| !s.is_empty()) {
                    slot.arguments.push_str(args);
                }
            }
            "response.output_item.done" => {
                let Some(item) = frame.get("item").and_then(Value::as_object) else {
                    return;
                };
                if json_str(item, "type") != Some("function_call") {
                    return;
                }
                let slot = acc.entry(index).or_default();
                if let Some(id) = json_str(item, "call_id") {
                    slot.id = Some(id.to_string());
                }
                if let Some(name) = json_str(item, "name") {
                    slot.name = Some(name.to_string());
                }
                if let Some(args) = json_str(item, "arguments").filter(|s| !s.is_empty()) {
                    slot.arguments.clear();
                    slot.arguments.push_str(args);
                }
            }
            "response.function_call_arguments.delta" => {
                let slot = acc.entry(index).or_default();
                if let Some(delta) = json_str(frame, "delta") {
                    slot.arguments.push_str(delta);
                }
            }
            "response.function_call_arguments.done" => {
                let slot = acc.entry(index).or_default();
                if let Some(args) = json_str(frame, "arguments").filter(|s| !s.is_empty()) {
                    slot.arguments.clear();
                    slot.arguments.push_str(args);
                }
            }
            _ => {}
        }
    }

    fn accumulate_native_blocks(
        &self,
        frame: &Map<String, Value>,
        acc: &mut BTreeMap<i32, NativeBlockAcc>,
    ) {
        if json_str(frame, "type") != Some("response.output_item.done") {
            return;
        }
        let Some(index) = json_i32(frame, "output_index") else {
            return;
        };
        let Some(item) = frame.get("item").and_then(Value::as_object) else {
            return;
        };
        if json_str(item, "type") != Some("reasoning") {
            return;
        }
        let Some(encrypted) = json_str(item, "encrypted_content").filter(|s| !s.trim().is_empty())
        else {
            return;
        };

        let mut payload = Map::new();
        payload.insert("type".into(), Value::String("reasoning".to_string()));
        if let Some(id) = json_str(item, "id") {
            payload.insert("id".into(), Value::String(id.to_string()));
        }
        let summary = item
            .get("summary")
            .and_then(Value::as_array)
            .cloned()
            .unwrap_or_default();
        payload.insert("summary".into(), Value::Array(summary));
        payload.insert(
            "encrypted_content".into(),
            Value::String(encrypted.to_string()),
        );

        let slot = acc.entry(index).or_default();
        slot.block_type = Some("reasoning".to_string());
        slot.signature = serde_json::to_string(&Value::Object(payload)).ok();
    }

    fn build_native_block(&self, acc: &NativeBlockAcc) -> Option<NativeBlock> {
        if acc.block_type.as_deref() != Some("reasoning") {
            return None;
        }
        let raw = acc.signature.as_deref().filter(|s| !s.trim().is_empty())?;
        let Value::Object(payload) = serde_json::from_str::<Value>(raw).ok()? else {
            return None;
        };
        Some(NativeBlock {
            protocol: ProviderType::OpenAIResponses,
            payload,
        })
    }

    fn parse_delta(&self, frame: &Map<String, Value>) -> Vec<ChatStreamEvent> {
        match json_str(frame, "type") {
            Some("response.reasoning_summary_text.delta" | "response.reasoning_text.delta") => {
                match json_str(frame, "delta").filter(|s| !s.is_empty()) {
                    Some(d) => vec![ChatStreamEvent::ThinkingDelta(d.to_string())],
                    None => Vec::new(),
                }
            }
            Some("response.output_text.delta") => {
                match json_str(frame, "delta").filter(|s| !s.is_empty()) {
                    Some(d) => vec![ChatStreamEvent::TextDelta(d.to_string())],
                    None => Vec::new(),
                }
            }
            Some("response.output_item.done") => {
                let Some(item) = frame.get("item").and_then(Value::as_object) else {
                    return Vec::new();
                };
                if json_str(item, "type") != Some("web_search_call") {
                    return Vec::new();
                }
                let mut queries = Vec::new();
                if let Some(q) = item
                    .get("action")
                    .and_then(|a| a.get("query"))
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                {
                    queries.push(Value::String(q.to_string()));
                }
                let mut sources = Vec::new();
                if let Some(arr) = item
                    .get("action")
                    .and_then(|a| a.get("sources"))
                    .and_then(Value::as_array)
                {
                    for s in arr {
                        if let Some(url) = s.get("url").and_then(Value::as_str).filter(|u| !u.is_empty()) {
                            let title = s.get("title").and_then(Value::as_str).unwrap_or(url);
                            sources.push(json!({ "title": title, "url": url }));
                        }
                    }
                }
                vec![ChatStreamEvent::SearchUpdate(json!({
                    "provider": "openai_responses",
                    "status": json_str(item, "status").unwrap_or("completed"),
                    "queries": queries,
                    "sources": sources
                }))]
            }
            Some("response.output_text.annotation.added") => {
                let Some(ann) = frame.get("annotation").and_then(Value::as_object) else {
                    return Vec::new();
                };
                if json_str(ann, "type") != Some("url_citation") {
                    return Vec::new();
                }
                let Some(url) = json_str(ann, "url").filter(|u| !u.is_empty()) else {
                    return Vec::new();
                };
                let title = json_str(ann, "title").unwrap_or(url);
                vec![ChatStreamEvent::SearchUpdate(json!({
                    "provider": "openai_responses",
                    "status": "completed",
                    "queries": [],
                    "sources": [{ "title": title, "url": url }]
                }))]
            }
            Some("response.completed") => vec![ChatStreamEvent::done()],
            Some("response.incomplete") => {
                let reason = frame
                    .get("response")
                    .and_then(Value::as_object)
                    .and_then(|r| r.get("incomplete_details"))
                    .and_then(Value::as_object)
                    .and_then(|d| json_str(d, "reason"))
                    .unwrap_or("response.incomplete");
                vec![incomplete_stream(reason)]
            }
            Some("response.failed" | "error") => {
                let msg = failure_message(frame).unwrap_or("生成失败");
                vec![ChatStreamEvent::failed(msg)]
            }
            _ => Vec::new(),
        }
    }

    fn parse_usage(&self, frame: &Map<String, Value>) -> Option<TokenUsage> {
        let usage = frame
            .get("response")
            .and_then(Value::as_object)
            .and_then(|r| r.get("usage"))
            .and_then(Value::as_object)
            .or_else(|| frame.get("usage").and_then(Value::as_object))?;
        let cached = usage
            .get("input_tokens_details")
            .and_then(Value::as_object)
            .and_then(|d| json_i64(d, "cached_tokens"));
        Some(
            ReportedTokens {
                input: json_i64(usage, "input_tokens"),
                output: json_i64(usage, "output_tokens"),
                read: cached,
                write: None,
                exclusive_input: false,
            }
            .to_usage(),
        )
    }
}

fn push_input_items(out: &mut Vec<Value>, msg: &PromptMessage, video_clips: &[String]) {
    match msg.role.as_str() {
        "tool" => {
            out.push(json!({
                "type": "function_call_output",
                "call_id": msg.tool_call_id.as_deref().unwrap_or(""),
                "output": msg.texts.join("\n"),
            }));
        }
        "assistant" => {
            for nb in &msg.native_blocks {
                if nb.protocol == ProviderType::OpenAIResponses {
                    out.push(Value::Object(nb.payload.clone()));
                }
            }
            if !msg.texts.is_empty() {
                out.push(json!({
                    "role": "assistant",
                    "content": msg.texts.join("\n"),
                }));
            }
            for call in &msg.tool_calls {
                let args = serde_json::to_string(&Value::Object(call.arguments.clone()))
                    .unwrap_or_else(|_| "{}".to_string());
                out.push(json!({
                    "type": "function_call",
                    "call_id": call.id,
                    "name": call.name,
                    "arguments": args,
                }));
            }
        }
        _ => {
            let images: Vec<String> = msg
                .images
                .iter()
                .filter_map(image_url_for_openai)
                .collect();
            if images.is_empty() && video_clips.is_empty() && msg.texts.len() <= 1 {
                out.push(json!({
                    "role": msg.role,
                    "content": msg.texts.first().map(String::as_str).unwrap_or(""),
                }));
            } else {
                let mut content = Vec::new();
                for text in &msg.texts {
                    content.push(json!({ "type": "input_text", "text": text }));
                }
                for img in images {
                    content.push(json!({ "type": "input_image", "image_url": img }));
                }
                for clip in video_clips {
                    content.push(json!({
                        "type": "input_video",
                        "video_url": format!("data:video/mp4;base64,{clip}"),
                    }));
                }
                out.push(json!({
                    "role": msg.role,
                    "content": content,
                }));
            }
        }
    }
}

fn failure_message(frame: &Map<String, Value>) -> Option<&str> {
    json_str(frame, "message")
        .or_else(|| {
            frame
                .get("response")
                .and_then(Value::as_object)
                .and_then(|r| r.get("error"))
                .and_then(Value::as_object)
                .and_then(|e| json_str(e, "message"))
        })
        .or_else(|| {
            frame
                .get("error")
                .and_then(Value::as_object)
                .and_then(|e| json_str(e, "message"))
        })
}
