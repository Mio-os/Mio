use crate::format::claude_request::build_claude_request_with_encoder;
use crate::format::{ChatStreamFormat, HttpRequestSpec};
use crate::types::{
    BlockKind, ChatStreamEvent, ChatStreamRequest, NativeBlock, ReportedTokens, TokenUsage,
};
use crate::util::{
    json_i32, json_i64, json_str, stream_end, HostImageEncoderFn, NativeBlockAcc, ToolCallAcc,
};
use mio_model::ProviderType;
use serde_json::{json, Map, Value};
use std::collections::BTreeMap;

const FALLBACK_MAX_TOKENS: i32 = 16_384;
const SUCCESSFUL_STOP_REASONS: &[&str] = &[
    "end_turn",
    "stop_sequence",
    "tool_use",
    "pause_turn",
    "compaction",
];

/// Anthropic Messages 原生格式（自动提示词缓存、思考签名块与内容块序原样回传）。
pub struct ClaudeFormat;

impl ChatStreamFormat for ClaudeFormat {
    fn build_request(&self, request: &ChatStreamRequest) -> HttpRequestSpec {
        build_claude_request_with_encoder(request, FALLBACK_MAX_TOKENS, None)
    }

    fn build_request_with_encoder(
        &self,
        request: &ChatStreamRequest,
        host_image_encoder: Option<&HostImageEncoderFn>,
    ) -> HttpRequestSpec {
        build_claude_request_with_encoder(request, FALLBACK_MAX_TOKENS, host_image_encoder)
    }

    fn accumulate_block_order(
        &self,
        frame: &Map<String, Value>,
        order: &mut BTreeMap<i32, BlockKind>,
    ) {
        if json_str(frame, "type") != Some("content_block_start") {
            return;
        }
        let Some(index) = json_i32(frame, "index") else {
            return;
        };
        let Some(block) = frame.get("content_block").and_then(Value::as_object) else {
            return;
        };
        match json_str(block, "type") {
            Some("thinking" | "redacted_thinking" | "server_tool_use" | "web_search_tool_result") => {
                order.insert(index, BlockKind::Native);
            }
            Some(t) if t.ends_with("_tool_result") => {
                order.insert(index, BlockKind::Native);
            }
            Some("tool_use") => {
                order.insert(index, BlockKind::Tool);
            }
            Some("text") => {
                order.insert(index, BlockKind::Text);
            }
            _ => {}
        }
    }

    fn accumulate_tool_calls(
        &self,
        frame: &Map<String, Value>,
        acc: &mut BTreeMap<i32, ToolCallAcc>,
    ) {
        let Some(index) = json_i32(frame, "index") else {
            return;
        };
        match json_str(frame, "type") {
            Some("content_block_start") => {
                let Some(block) = frame.get("content_block").and_then(Value::as_object) else {
                    return;
                };
                if json_str(block, "type") != Some("tool_use") {
                    return;
                }
                let slot = acc.entry(index).or_default();
                if let Some(id) = json_str(block, "id") {
                    slot.id = Some(id.to_string());
                }
                if let Some(name) = json_str(block, "name").filter(|s| !s.is_empty()) {
                    slot.name = Some(name.to_string());
                }
            }
            Some("content_block_delta") => {
                let Some(delta) = frame.get("delta").and_then(Value::as_object) else {
                    return;
                };
                if json_str(delta, "type") != Some("input_json_delta") {
                    return;
                }
                let slot = acc.entry(index).or_default();
                if let Some(partial) = json_str(delta, "partial_json") {
                    slot.arguments.push_str(partial);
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
        let Some(index) = json_i32(frame, "index") else {
            return;
        };
        match json_str(frame, "type") {
            Some("content_block_start") => {
                let Some(block) = frame.get("content_block").and_then(Value::as_object) else {
                    return;
                };
                let Some(block_type) = json_str(block, "type") else {
                    return;
                };
                if block_type == "server_tool_use"
                    || block_type == "web_search_tool_result"
                    || block_type.ends_with("_tool_result")
                {
                    let slot = acc.entry(index).or_default();
                    slot.block_type = Some(block_type.to_string());
                    slot.raw_block = Some(block.clone());
                    return;
                }
                if block_type != "thinking" && block_type != "redacted_thinking" {
                    return;
                }
                let slot = acc.entry(index).or_default();
                slot.block_type = Some(block_type.to_string());
                if let Some(data) = json_str(block, "data") {
                    slot.signature = Some(data.to_string());
                }
                if let Some(thinking) = json_str(block, "thinking") {
                    slot.text.push_str(thinking);
                }
                if let Some(sig) = json_str(block, "signature") {
                    slot.signature = Some(sig.to_string());
                }
            }
            Some("content_block_delta") => {
                let Some(delta) = frame.get("delta").and_then(Value::as_object) else {
                    return;
                };
                match json_str(delta, "type") {
                    Some("thinking_delta") => {
                        let slot = acc.entry(index).or_default();
                        if let Some(t) = json_str(delta, "thinking") {
                            slot.text.push_str(t);
                        }
                    }
                    Some("signature_delta") => {
                        let slot = acc.entry(index).or_default();
                        if let Some(s) = json_str(delta, "signature") {
                            slot.signature.get_or_insert_with(String::new).push_str(s);
                        }
                    }
                    Some("input_json_delta") => {
                        if let Some(slot) = acc.get_mut(&index) {
                            if slot.raw_block.is_some() {
                                if let Some(partial) = json_str(delta, "partial_json") {
                                    slot.input_json.push_str(partial);
                                }
                            }
                        }
                    }
                    _ => {}
                }
            }
            _ => {}
        }
    }

    fn build_native_block(&self, acc: &NativeBlockAcc) -> Option<NativeBlock> {
        if let Some(mut payload) = acc.raw_block.clone() {
            if !acc.input_json.trim().is_empty() {
                if let Ok(parsed) = serde_json::from_str::<Value>(acc.input_json.trim()) {
                    payload.insert("input".into(), parsed);
                }
            }
            return Some(NativeBlock {
                protocol: ProviderType::Claude,
                payload,
            });
        }
        let block_type = acc.block_type.as_deref()?;
        let signature = acc.signature.as_deref().filter(|s| !s.is_empty())?;
        let mut payload = Map::new();
        payload.insert("type".into(), Value::String(block_type.to_string()));
        if block_type == "redacted_thinking" {
            payload.insert("data".into(), Value::String(signature.to_string()));
        } else {
            payload.insert("thinking".into(), Value::String(acc.text.clone()));
            payload.insert("signature".into(), Value::String(signature.to_string()));
        }
        Some(NativeBlock {
            protocol: ProviderType::Claude,
            payload,
        })
    }

    fn parse_delta(&self, frame: &Map<String, Value>) -> Vec<ChatStreamEvent> {
        match json_str(frame, "type") {
            Some("content_block_start") => {
                let Some(block) = frame.get("content_block").and_then(Value::as_object) else {
                    return Vec::new();
                };
                match json_str(block, "type") {
                    Some("server_tool_use")
                        if json_str(block, "name")
                            .is_some_and(|n| n.contains("web_search") || n.contains("search")) =>
                    {
                        let mut queries = Vec::new();
                        if let Some(q) = block
                            .get("input")
                            .and_then(|i| i.get("query"))
                            .and_then(Value::as_str)
                            .map(str::trim)
                            .filter(|s| !s.is_empty())
                        {
                            queries.push(Value::String(q.to_string()));
                        }
                        vec![ChatStreamEvent::SearchUpdate(json!({
                            "provider": "claude",
                            "status": "searching",
                            "queries": queries,
                            "sources": []
                        }))]
                    }
                    Some("web_search_tool_result") => {
                        let mut sources = Vec::new();
                        if let Some(arr) = block.get("content").and_then(Value::as_array) {
                            for item in arr {
                                let Some(obj) = item.as_object() else { continue };
                                if let Some(url) = json_str(obj, "url").filter(|u| !u.is_empty()) {
                                    let title = json_str(obj, "title").unwrap_or(url);
                                    sources.push(json!({ "title": title, "url": url }));
                                }
                            }
                        }
                        if sources.is_empty() {
                            Vec::new()
                        } else {
                            vec![ChatStreamEvent::SearchUpdate(json!({
                                "provider": "claude",
                                "status": "completed",
                                "queries": [],
                                "sources": sources
                            }))]
                        }
                    }
                    _ => Vec::new(),
                }
            }
            Some("content_block_delta") => {
                let Some(delta) = frame.get("delta").and_then(Value::as_object) else {
                    return Vec::new();
                };
                match json_str(delta, "type") {
                    Some("text_delta") => match json_str(delta, "text") {
                        Some(t) => vec![ChatStreamEvent::TextDelta(t.to_string())],
                        None => Vec::new(),
                    },
                    Some("thinking_delta") => {
                        match json_str(delta, "thinking").filter(|s| !s.is_empty()) {
                            Some(t) => vec![ChatStreamEvent::ThinkingDelta(t.to_string())],
                            None => Vec::new(),
                        }
                    }
                    _ => Vec::new(),
                }
            }
            Some("message_delta") => {
                let stop_reason = frame
                    .get("delta")
                    .and_then(Value::as_object)
                    .and_then(|d| json_str(d, "stop_reason"));
                match stop_reason {
                    Some("pause_turn" | "compaction") => {
                        return vec![ChatStreamEvent::Done {
                            usage: None,
                            paused: true,
                        }];
                    }
                    Some("refusal") => {
                        return vec![ChatStreamEvent::failed("模型拒绝回答 (refusal)")];
                    }
                    Some("model_context_window_exceeded") => {
                        return vec![ChatStreamEvent::failed("model_context_window_exceeded")];
                    }
                    _ => {}
                }
                match stream_end(stop_reason, SUCCESSFUL_STOP_REASONS) {
                    Some(err @ ChatStreamEvent::Failed { .. }) => vec![err],
                    _ => Vec::new(),
                }
            }
            Some("message_stop") => vec![ChatStreamEvent::done()],
            Some("error") => {
                let msg = frame
                    .get("error")
                    .and_then(Value::as_object)
                    .and_then(|e| json_str(e, "message"))
                    .unwrap_or("Claude 流式错误");
                vec![ChatStreamEvent::failed(msg)]
            }
            _ => Vec::new(),
        }
    }

    fn parse_usage(&self, frame: &Map<String, Value>) -> Option<TokenUsage> {
        let u = match json_str(frame, "type") {
            Some("message_start") => frame
                .get("message")
                .and_then(Value::as_object)
                .and_then(|m| m.get("usage"))
                .and_then(Value::as_object),
            Some("message_delta") => frame.get("usage").and_then(Value::as_object),
            _ => None,
        }?;
        Some(
            ReportedTokens {
                input: json_i64(u, "input_tokens"),
                output: json_i64(u, "output_tokens"),
                read: json_i64(u, "cache_read_input_tokens"),
                write: json_i64(u, "cache_creation_input_tokens"),
                exclusive_input: true,
            }
            .to_usage(),
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::format::StreamDriver;
    use crate::types::PromptMessage;
    use std::sync::Arc;

    #[test]
    fn claude_pause_turn_preserves_server_tool_use_and_web_search_result_blocks() {
        let mut driver = StreamDriver::new(Arc::new(ClaudeFormat));
        let frames = [
            r#"{"type":"content_block_start","index":0,"content_block":{"type":"server_tool_use","id":"srvtoolu_1","name":"web_search","input":{}}}"#,
            r#"{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\"query\":\"rust 1.90\"}"}}"#,
            r#"{"type":"content_block_stop","index":0}"#,
            r#"{"type":"content_block_start","index":1,"content_block":{"type":"web_search_tool_result","tool_use_id":"srvtoolu_1","content":[{"type":"web_search_result","url":"https://rust-lang.org","title":"Rust"}]}}"#,
            r#"{"type":"content_block_stop","index":1}"#,
            r#"{"type":"content_block_start","index":2,"content_block":{"type":"text","text":""}}"#,
            r#"{"type":"content_block_delta","index":2,"delta":{"type":"text_delta","text":"正在整理结果"}}"#,
            r#"{"type":"message_delta","delta":{"stop_reason":"pause_turn"}}"#,
            r#"{"type":"message_stop"}"#,
        ];
        let mut emitted = Vec::new();
        for f in frames {
            let (evs, _) = driver.feed_data(f);
            emitted.extend(evs);
        }
        emitted.extend(driver.finish());

        let mut natives = Vec::new();
        let mut block_order = Vec::new();
        let mut saw_paused = false;
        for ev in emitted {
            match ev {
                ChatStreamEvent::NativeBlockReceived(nb) => natives.push(nb),
                ChatStreamEvent::ContentOrder(ord) => block_order = ord,
                ChatStreamEvent::Done { paused: true, .. } => saw_paused = true,
                _ => {}
            }
        }
        assert!(saw_paused, "pause_turn must emit Done {{ paused: true }}");
        assert_eq!(natives.len(), 2, "must retain both server_tool_use and web_search_tool_result");
        assert_eq!(natives[0].payload.get("type").and_then(Value::as_str), Some("server_tool_use"));
        assert_eq!(
            natives[0].payload.get("input").and_then(|v| v.get("query")).and_then(Value::as_str),
            Some("rust 1.90")
        );
        assert_eq!(
            natives[1].payload.get("type").and_then(Value::as_str),
            Some("web_search_tool_result")
        );
        assert_eq!(block_order, vec![BlockKind::Native, BlockKind::Native, BlockKind::Text]);

        let mut assistant_msg = PromptMessage::text("assistant", "正在整理结果");
        assistant_msg.native_blocks = natives;
        assistant_msg.block_order = block_order;
        let replayed = crate::format::claude_request::build_claude_messages(
            &[PromptMessage::text("user", "查一下"), assistant_msg],
            false,
            None,
        );
        let content = replayed[1].get("content").and_then(Value::as_array).unwrap();
        assert_eq!(content.len(), 3);
        assert_eq!(content[0].get("type").and_then(Value::as_str), Some("server_tool_use"));
        assert_eq!(content[1].get("type").and_then(Value::as_str), Some("web_search_tool_result"));
        assert_eq!(content[2].get("type").and_then(Value::as_str), Some("text"));
    }

    #[test]
    fn claude_thinking_budget_boosts_max_tokens_by_4096_and_preserves_higher_or_disabled() {
        use mio_model::{Provider, ProviderKind};

        let make_req = |max_tokens: Option<i32>, thinking: Value| ChatStreamRequest {
            messages: vec![PromptMessage::text("user", "hi")],
            model_id: "claude-sonnet-4-5".into(),
            provider: Provider {
                id: "p1".into(),
                name: "Claude".into(),
                provider_type: ProviderType::Claude,
                base_url: "https://api.anthropic.com/v1".into(),
                api_key: "sk-ant-test".into(),
                path: String::new(),
                enabled: true,
                kind: ProviderKind::Model,
                thinking_passback: true,
                protocol_config: String::new(),
            },
            max_tokens,
            tools: Vec::new(),
            temperature: Some(0.5),
            top_p: Some(0.9),
            extra_body: Some(Map::from_iter([("thinking".to_string(), thinking)])),
            extra_headers: BTreeMap::new(),
            video_input_format: None,
            native_web_search: None,
            disable_tool_calls: false,
            stream: true,
            resolved_profile: None,
            server_state_resume: None,
        };

        // 正例 1：max_tokens < budget_tokens 时自动抬升为 budget + 4096（对齐 JVM ClaudeStreamFormat）
        let boosted_lt = ClaudeFormat.build_request(&make_req(
            Some(1024),
            json!({ "type": "enabled", "budget_tokens": 4096 }),
        ));
        assert_eq!(boosted_lt.body["max_tokens"], json!(4096 + 4096));
        assert!(boosted_lt.body.get("temperature").is_none());
        assert!(boosted_lt.body.get("top_p").is_none());

        // 正例 2：边界 max_tokens == budget_tokens 也必须抬升为 budget + 4096
        let boosted_eq = ClaudeFormat.build_request(&make_req(
            Some(2048),
            json!({ "type": "enabled", "budget_tokens": 2048 }),
        ));
        assert_eq!(boosted_eq.body["max_tokens"], json!(2048 + 4096));

        // 反例 1：已有 max_tokens > budget_tokens 时保留原值不回降
        let preserved = ClaudeFormat.build_request(&make_req(
            Some(10_000),
            json!({ "type": "enabled", "budget_tokens": 4096 }),
        ));
        assert_eq!(preserved.body["max_tokens"], json!(10_000));

        // 反例 2：thinking.type = disabled 时不抬升 max_tokens 且不剥离采样参数
        let disabled = ClaudeFormat.build_request(&make_req(
            Some(1024),
            json!({ "type": "disabled", "budget_tokens": 4096 }),
        ));
        assert_eq!(disabled.body["max_tokens"], json!(1024));
        assert!(disabled.body.get("temperature").is_some());
    }
}
