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
                        merged.insert("max_tokens".into(), json!(budget.saturating_add(1024)));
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
            Some("thinking" | "redacted_thinking") => {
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
                    _ => {}
                }
            }
            _ => {}
        }
    }

    fn build_native_block(&self, acc: &NativeBlockAcc) -> Option<NativeBlock> {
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
