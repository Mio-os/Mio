use crate::format::{ChatStreamFormat, HttpRequestSpec};
use crate::types::{
    BlockKind, ChatStreamEvent, ChatStreamRequest, NativeBlock, PromptMessage, ReportedTokens,
    TokenUsage,
};
use crate::util::{
    auth_headers, deep_merge_json, encode_image_inline, json_i32, json_i64, json_str,
    partition_leading_system, stream_end, without_reserved_keys, NativeBlockAcc, ToolCallAcc,
};
use mio_model::{NativeWebSearch, ProviderType};
use serde_json::{json, Map, Value};
use std::collections::BTreeMap;

const FALLBACK_MAX_TOKENS: i32 = 16_384;
const SUCCESSFUL_STOP_REASONS: &[&str] = &["end_turn", "stop_sequence", "tool_use", "pause_turn"];
const BETA_BLOCK_BINDING: &str = "thinking-binding-controls-2026-08-01";
const BETA_DISPLAY_UPDATES: &str = "thinking-display-updates-2026-08-18";

/// Anthropic Messages 原生格式（自动提示词缓存、思考签名块与内容块序原样回传）。
pub struct ClaudeFormat;

impl ChatStreamFormat for ClaudeFormat {
    fn build_request(&self, request: &ChatStreamRequest) -> HttpRequestSpec {
        let mut headers = auth_headers(&request.provider);
        let mut beta_tokens: Vec<String> = Vec::new();
        for (k, v) in &request.extra_headers {
            if k.trim().is_empty() {
                continue;
            }
            if k.eq_ignore_ascii_case("anthropic-beta") {
                for tok in v.split(',').map(str::trim).filter(|s| !s.is_empty()) {
                    if !beta_tokens.iter().any(|e| e == tok) {
                        beta_tokens.push(tok.to_string());
                    }
                }
            } else {
                headers.push((k.clone(), v.clone()));
            }
        }
        if let Some(beta) = claude_beta_header(request.extra_body.as_ref()) {
            for tok in beta.split(',').map(str::trim).filter(|s| !s.is_empty()) {
                if !beta_tokens.iter().any(|e| e == tok) {
                    beta_tokens.push(tok.to_string());
                }
            }
        }
        if !beta_tokens.is_empty() {
            headers.push(("anthropic-beta".to_string(), beta_tokens.join(",")));
        }
        headers.push(("Content-Type".to_string(), "application/json".to_string()));

        let mut body = Map::new();
        body.insert("model".into(), Value::String(request.model_id.clone()));
        body.insert(
            "max_tokens".into(),
            json!(request.max_tokens.unwrap_or(FALLBACK_MAX_TOKENS)),
        );
        body.insert("stream".into(), Value::Bool(true));
        body.insert(
            "cache_control".into(),
            json!({ "type": "ephemeral" }),
        );
        if let Some(temperature) = request.temperature {
            body.insert("temperature".into(), json!(temperature));
        }
        if let Some(top_p) = request.top_p {
            body.insert("top_p".into(), json!(top_p));
        }

        let partitioned = partition_leading_system(&request.messages);
        if !partitioned.leading_system.is_empty() {
            body.insert("system".into(), Value::String(partitioned.leading_system));
        }

        let use_search = request.native_web_search == Some(NativeWebSearch::Claude);
        if !request.tools.is_empty() || use_search {
            let mut tools = Vec::new();
            if use_search {
                tools.push(json!({
                    "type": "web_search_20250305",
                    "name": "web_search",
                    "max_uses": 3,
                }));
            }
            tools.extend(request.tools.iter().map(|tool| {
                json!({
                    "name": tool.name,
                    "description": tool.description,
                    "input_schema": tool.input_schema,
                })
            }));
            body.insert("tools".into(), Value::Array(tools));
            if request.disable_tool_calls {
                body.insert("tool_choice".into(), json!({ "type": "none" }));
            }
        }

        body.insert(
            "messages".into(),
            Value::Array(build_claude_messages(&partitioned.conversation)),
        );

        let filtered = request.extra_body.as_ref().map(without_reserved_keys);
        let mut merged = deep_merge_json(body, filtered.as_ref());
        // Anthropic 规定仅在 thinking.type 为 enabled / adaptive 时不得携带 temperature/top_p，且 max_tokens 须大于 budget_tokens
        let thinking_obj = merged.get("thinking").and_then(Value::as_object).cloned();
        if let Some(ref th) = thinking_obj {
            let mode = th.get("type").and_then(Value::as_str).unwrap_or("enabled");
            if !mode.eq_ignore_ascii_case("disabled") {
                merged.remove("temperature");
                merged.remove("top_p");
                if let Some(budget) = th.get("budget_tokens").and_then(Value::as_i64) {
                    let cur_max = merged
                        .get("max_tokens")
                        .and_then(Value::as_i64)
                        .unwrap_or(FALLBACK_MAX_TOKENS as i64);
                    if cur_max <= budget {
                        merged.insert("max_tokens".into(), json!(budget.saturating_add(4096)));
                    }
                }
            }
        }

        HttpRequestSpec {
            url: request.provider.request_endpoint(),
            headers,
            body: Value::Object(merged),
        }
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
                if stop_reason == Some("pause_turn") {
                    return vec![ChatStreamEvent::Done {
                        usage: None,
                        paused: true,
                    }];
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

fn claude_beta_header(extra_body: Option<&Map<String, Value>>) -> Option<String> {
    let thinking = extra_body?.get("thinking")?.as_object()?;
    let mut tokens = Vec::new();
    if thinking.get("block_binding").and_then(Value::as_object).is_some() {
        tokens.push(BETA_BLOCK_BINDING);
    }
    if json_str(thinking, "display") == Some("updates") {
        tokens.push(BETA_DISPLAY_UPDATES);
    }
    if tokens.is_empty() {
        None
    } else {
        Some(tokens.join(","))
    }
}

fn build_claude_messages(messages: &[PromptMessage]) -> Vec<Value> {
    let mut out = Vec::new();
    let mut i = 0;
    while i < messages.len() {
        let m = &messages[i];
        if !m.tool_calls.is_empty() {
            out.push(json!({
                "role": "assistant",
                "content": build_assistant_content(m),
            }));
            i += 1;
        } else if m.role == "tool" {
            let mut content = Vec::new();
            while i < messages.len() && messages[i].role == "tool" {
                let t = &messages[i];
                content.push(json!({
                    "type": "tool_result",
                    "tool_use_id": t.tool_call_id.as_deref().unwrap_or(""),
                    "content": t.texts.join("\n"),
                }));
                i += 1;
            }
            // 紧随 tool 之后的 user（如图片回填 / 尾部 reminder）并入同一条 user，避免连续两条 role=user 触发 Claude 400。
            while i < messages.len() && messages[i].role == "user" {
                push_user_blocks(&mut content, &messages[i]);
                i += 1;
            }
            out.push(json!({ "role": "user", "content": content }));
        } else if m.role == "user" {
            let start = i;
            while i < messages.len()
                && messages[i].role == "user"
                && messages[i].tool_calls.is_empty()
            {
                i += 1;
            }
            if i - start == 1 {
                out.push(build_single_message(&messages[start]));
            } else {
                let mut content = Vec::new();
                for u in &messages[start..i] {
                    push_user_blocks(&mut content, u);
                }
                out.push(json!({ "role": "user", "content": content }));
            }
        } else {
            out.push(build_single_message(m));
            i += 1;
        }
    }
    out
}

fn push_user_blocks(out: &mut Vec<Value>, msg: &PromptMessage) {
    for text in &msg.texts {
        out.push(json!({ "type": "text", "text": text }));
    }
    for img in &msg.images {
        if let Some((mime, b64)) = encode_image_inline(img) {
            out.push(json!({
                "type": "image",
                "source": {
                    "type": "base64",
                    "media_type": mime,
                    "data": b64,
                }
            }));
        }
    }
}

fn build_single_message(m: &PromptMessage) -> Value {
    let images: Vec<(String, String)> = m.images.iter().filter_map(encode_image_inline).collect();
    let has_native = m
        .native_blocks
        .iter()
        .any(|nb| nb.protocol == ProviderType::Claude);
    if images.is_empty() && !has_native && m.texts.len() == 1 {
        return json!({
            "role": m.role,
            "content": m.texts[0],
        });
    }
    let mut content = if has_native {
        build_assistant_content(m)
    } else {
        m.texts
            .iter()
            .map(|t| json!({ "type": "text", "text": t }))
            .collect()
    };
    for (mime, b64) in images {
        content.push(json!({
            "type": "image",
            "source": {
                "type": "base64",
                "media_type": mime,
                "data": b64,
            }
        }));
    }
    json!({
        "role": m.role,
        "content": content,
    })
}

/// 按 `block_order` 原样回放 assistant 内容块；若 `block_order` 为空则按 `native -> text -> tool` 回放。
fn build_assistant_content(m: &PromptMessage) -> Vec<Value> {
    let natives: Vec<&NativeBlock> = m
        .native_blocks
        .iter()
        .filter(|nb| nb.protocol == ProviderType::Claude)
        .collect();
    let mut out = Vec::new();
    let (mut ti, mut ci, mut ni) = (0usize, 0usize, 0usize);

    let emit_text = |out: &mut Vec<Value>, ti: &mut usize| {
        if *ti < m.texts.len() {
            out.push(json!({ "type": "text", "text": m.texts[*ti] }));
            *ti += 1;
        }
    };
    let emit_tool = |out: &mut Vec<Value>, ci: &mut usize| {
        if *ci < m.tool_calls.len() {
            let tc = &m.tool_calls[*ci];
            out.push(json!({
                "type": "tool_use",
                "id": tc.id,
                "name": tc.name,
                "input": Value::Object(tc.arguments.clone()),
            }));
            *ci += 1;
        }
    };
    let emit_native = |out: &mut Vec<Value>, ni: &mut usize| {
        if *ni < natives.len() {
            out.push(Value::Object(natives[*ni].payload.clone()));
            *ni += 1;
        }
    };

    if m.block_order.is_empty() {
        while ni < natives.len() {
            emit_native(&mut out, &mut ni);
        }
        while ti < m.texts.len() {
            emit_text(&mut out, &mut ti);
        }
        while ci < m.tool_calls.len() {
            emit_tool(&mut out, &mut ci);
        }
    } else {
        for kind in &m.block_order {
            match kind {
                BlockKind::Native => emit_native(&mut out, &mut ni),
                BlockKind::Text => emit_text(&mut out, &mut ti),
                BlockKind::Tool => emit_tool(&mut out, &mut ci),
            }
        }
        while ni < natives.len() {
            emit_native(&mut out, &mut ni);
        }
        while ti < m.texts.len() {
            emit_text(&mut out, &mut ti);
        }
        while ci < m.tool_calls.len() {
            emit_tool(&mut out, &mut ci);
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::format::StreamDriver;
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
        let replayed = build_claude_messages(&[PromptMessage::text("user", "查一下"), assistant_msg]);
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
