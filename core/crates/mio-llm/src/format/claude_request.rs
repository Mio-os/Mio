//! Anthropic Claude Messages 请求构造（从 `claude.rs` 抽离，覆盖 `2026-10-21` 严格模式、400 思考矩阵、5m/1h 缓存与压缩 Beta）。

use crate::format::HttpRequestSpec;
use crate::headers::{auth_headers_for_profile, upsert_header_ci};
use crate::types::{BlockKind, ChatStreamRequest, NativeBlock, PromptMessage};
use crate::util::{
    deep_merge_json, encode_image_inline_with, json_str, partition_leading_system,
    without_reserved_keys, HostImageEncoderFn,
};
use mio_model::{
    DialectProfile, NativeWebSearch, PromptCacheTtl, ProviderType, ThinkingDisplayMode,
    ThinkingWireMode,
};
use serde_json::{json, Map, Value};

const BETA_BLOCK_BINDING: &str = "thinking-binding-controls-2026-08-01";
const BETA_DISPLAY_UPDATES: &str = "thinking-display-updates-2026-08-18";
const BETA_COMPACT_2026_01: &str = "compact-2026-01-12";
const BETA_COMPACT_2026_09: &str = "compact-2026-09-04";
const BETA_CONTEXT_MANAGEMENT: &str = "context-management-2025-06-27";

pub(crate) fn build_claude_request_with_encoder(
    request: &ChatStreamRequest,
    fallback_max_tokens: i32,
    host_image_encoder: Option<&HostImageEncoderFn>,
) -> HttpRequestSpec {
    let profile = request.effective_profile();
    let mut headers = auth_headers_for_profile(&request.provider, &profile);
    let mut beta_tokens: Vec<String> = Vec::new();
    let mut push_beta = |tok: &str| {
        let t = tok.trim();
        if !t.is_empty() && !beta_tokens.iter().any(|e| e == t) {
            beta_tokens.push(t.to_string());
        }
    };
    for (k, v) in &request.extra_headers {
        if k.trim().is_empty() {
            continue;
        }
        if k.eq_ignore_ascii_case("anthropic-beta") {
            for tok in v.split(',') {
                push_beta(tok);
            }
        } else {
            upsert_header_ci(&mut headers, k, v.clone());
        }
    }
    if let Some(beta) = claude_beta_header(request.extra_body.as_ref()) {
        for tok in beta.split(',') {
            push_beta(tok);
        }
    }

    let mut body = Map::new();
    let effective_fallback = profile
        .fallback_max_tokens
        .map(|v| v as i32)
        .unwrap_or(fallback_max_tokens);
    body.insert("model".into(), Value::String(request.model_id.clone()));
    body.insert(
        "max_tokens".into(),
        json!(request.max_tokens.unwrap_or(effective_fallback)),
    );
    body.insert("stream".into(), Value::Bool(request.stream));

    let cache_ctrl = cache_control_value(profile.prompt_cache_ttl);
    if let Some(ref cc) = cache_ctrl {
        if !profile.prompt_cache_block_fallback {
            body.insert("cache_control".into(), cc.clone());
        }
    }
    if !profile.strict_claude_2026_10 {
        if let Some(temperature) = request.temperature {
            body.insert("temperature".into(), json!(temperature));
        }
        if let Some(top_p) = request.top_p {
            body.insert("top_p".into(), json!(top_p));
        }
    }

    let partitioned = partition_leading_system(&request.messages);
    if !partitioned.leading_system.is_empty() {
        if profile.prompt_cache_block_fallback {
            let mut sys_blk = Map::new();
            sys_blk.insert("type".into(), Value::String("text".into()));
            sys_blk.insert("text".into(), Value::String(partitioned.leading_system));
            if let Some(ref cc) = cache_ctrl {
                sys_blk.insert("cache_control".into(), cc.clone());
            }
            body.insert("system".into(), Value::Array(vec![Value::Object(sys_blk)]));
        } else {
            body.insert("system".into(), Value::String(partitioned.leading_system));
        }
    }

    let use_search = request.native_web_search == Some(NativeWebSearch::Claude);
    if !request.tools.is_empty() || use_search {
        let mut tools = Vec::new();
        if use_search {
            tools.push(json!({
                "type": profile.claude_web_search_version.wire_tool_type(),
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
        if profile.prompt_cache_block_fallback {
            if let (Some(ref cc), Some(last_tool)) =
                (&cache_ctrl, tools.last_mut().and_then(Value::as_object_mut))
            {
                last_tool.insert("cache_control".into(), cc.clone());
            }
        }
        body.insert("tools".into(), Value::Array(tools));
        if request.disable_tool_calls {
            body.insert("tool_choice".into(), json!({ "type": "none" }));
        }
    }

    let mut msgs = build_claude_messages(
        &partitioned.conversation,
        profile.strict_claude_2026_10,
        host_image_encoder,
    );
    if profile.prompt_cache_block_fallback {
        if let Some(ref cc) = cache_ctrl {
            attach_block_cache_to_last_user(&mut msgs, cc);
        }
    }
    body.insert("messages".into(), Value::Array(msgs));

    if profile.enable_server_compaction {
        body.insert(
            "context_management".into(),
            json!({ "edits": [{ "type": "compact_20260112" }] }),
        );
    }

    apply_profile_thinking_base(&mut body, &profile);

    let filtered = request.extra_body.as_ref().map(without_reserved_keys);
    let mut merged = deep_merge_json(body, filtered.as_ref());

    // 收集 context_management / compaction beta 标头
    if let Some(edits) = merged
        .get("context_management")
        .and_then(|cm| cm.get("edits"))
        .and_then(Value::as_array)
    {
        for ed in edits {
            match ed.get("type").and_then(Value::as_str) {
                Some("compact_20260112") => push_beta(BETA_COMPACT_2026_01),
                Some("compact_20260904") => push_beta(BETA_COMPACT_2026_09),
                Some("clear_tool_uses_20250919" | "clear_thinking_20251015") => {
                    push_beta(BETA_CONTEXT_MANAGEMENT)
                }
                _ => {}
            }
        }
    }

    // 2026-10-21 严格模式：无论是否开思考，无条件剥离 temperature / top_p / top_k（带即 400）
    if profile.strict_claude_2026_10 {
        merged.remove("temperature");
        merged.remove("top_p");
        merged.remove("top_k");
    }

    // 400 思考矩阵护栏（Claude <=4.5 禁 adaptive、4.7+/5.x 禁 enabled、5+ disabled 禁 effort）
    enforce_claude_thinking_matrix(&mut merged, &request.model_id, &profile, effective_fallback);

    if !beta_tokens.is_empty() {
        headers.push(("anthropic-beta".to_string(), beta_tokens.join(",")));
    }
    headers.push(("Content-Type".to_string(), "application/json".to_string()));

    HttpRequestSpec {
        url: request.provider.request_endpoint(),
        headers,
        body: Value::Object(merged),
    }
}

fn cache_control_value(ttl: PromptCacheTtl) -> Option<Value> {
    match ttl {
        PromptCacheTtl::Disabled => None,
        PromptCacheTtl::Ephemeral5m => Some(json!({ "type": "ephemeral", "ttl": "5m" })),
        PromptCacheTtl::Ephemeral1h => Some(json!({ "type": "ephemeral", "ttl": "1h" })),
    }
}

fn apply_profile_thinking_base(body: &mut Map<String, Value>, profile: &DialectProfile) {
    match profile.thinking_wire_mode {
        ThinkingWireMode::Omit => {}
        ThinkingWireMode::ExplicitDisabled => {
            body.insert("thinking".into(), json!({ "type": "disabled" }));
        }
        ThinkingWireMode::Adaptive { display } => {
            let disp = match display {
                ThinkingDisplayMode::Summarized => "summarized",
                ThinkingDisplayMode::Omitted => "omitted",
            };
            body.insert(
                "thinking".into(),
                json!({ "type": "adaptive", "display": disp }),
            );
        }
        ThinkingWireMode::LegacyBudget => {
            let budget = profile.thinking_budget_tokens.unwrap_or(10_240);
            body.insert(
                "thinking".into(),
                json!({ "type": "enabled", "budget_tokens": budget }),
            );
        }
        _ => {}
    }
}

fn claude_generation(model_id: &str) -> Option<(u32, u32)> {
    let low = model_id.to_ascii_lowercase();
    for minor in (0..=9).rev() {
        let pat_dash = format!("4-{minor}");
        let pat_dot = format!("4.{minor}");
        if low.contains(&pat_dash) || low.contains(&pat_dot) {
            return Some((4, minor));
        }
    }
    if low.contains("claude-5")
        || low.contains("opus-5")
        || low.contains("sonnet-5")
        || low.contains("haiku-5")
    {
        return Some((5, 0));
    }
    if low.contains("claude-3") {
        return Some((3, 7));
    }
    None
}

fn enforce_claude_thinking_matrix(
    merged: &mut Map<String, Value>,
    model_id: &str,
    profile: &DialectProfile,
    fallback_max_tokens: i32,
) {
    if profile.thinking_wire_mode == ThinkingWireMode::Omit && profile.preset_id.is_some() {
        merged.remove("thinking");
        return;
    }
    let gen = claude_generation(model_id);
    if let Some(th_val) = merged.get_mut("thinking") {
        if let Some(th) = th_val.as_object_mut() {
            let mode = th
                .get("type")
                .and_then(Value::as_str)
                .unwrap_or("enabled")
                .to_ascii_lowercase();
            // Claude <= 4.5 拒收 adaptive → 自动降级 enabled + budget_tokens
            if mode == "adaptive" && matches!(gen, Some((3, _) | (4, 0..=5))) {
                let budget = profile.thinking_budget_tokens.unwrap_or(10_240);
                th.clear();
                th.insert("type".into(), Value::String("enabled".into()));
                th.insert("budget_tokens".into(), json!(budget));
            }
            // Claude 4.7+ / 5.x 拒收 enabled → 自动升级 adaptive（清理 budget_tokens）
            else if mode == "enabled" && matches!(gen, Some((4, 7..=9) | (5.., _))) {
                let disp = match profile.thinking_wire_mode {
                    ThinkingWireMode::Adaptive {
                        display: ThinkingDisplayMode::Omitted,
                    } => "omitted",
                    _ => "summarized",
                };
                th.clear();
                th.insert("type".into(), Value::String("adaptive".into()));
                th.insert("display".into(), Value::String(disp.into()));
            }
        }
    }

    let thinking_obj = merged.get("thinking").and_then(Value::as_object).cloned();
    if let Some(ref th) = thinking_obj {
        let mode = th.get("type").and_then(Value::as_str).unwrap_or("enabled");
        if mode.eq_ignore_ascii_case("disabled") {
            // Claude 5+ 拒收 thinking.disabled + output_config.effort ("xhigh"/"max") → 禁用思考时剥离 effort
            if let Some(oc) = merged.get_mut("output_config").and_then(Value::as_object_mut) {
                oc.remove("effort");
                if oc.is_empty() {
                    merged.remove("output_config");
                }
            }
        } else {
            merged.remove("temperature");
            merged.remove("top_p");
            merged.remove("top_k");
            if let Some(budget) = th.get("budget_tokens").and_then(Value::as_i64) {
                let cur_max = merged
                    .get("max_tokens")
                    .and_then(Value::as_i64)
                    .unwrap_or(fallback_max_tokens as i64);
                if cur_max <= budget {
                    merged.insert("max_tokens".into(), json!(budget.saturating_add(4096)));
                }
            }
        }
    }
}

fn attach_block_cache_to_last_user(msgs: &mut [Value], cache_ctrl: &Value) {
    let Some(last_user) = msgs
        .iter_mut()
        .rev()
        .find(|m| m.get("role").and_then(Value::as_str) == Some("user"))
        .and_then(Value::as_object_mut)
    else {
        return;
    };
    match last_user.get_mut("content") {
        Some(Value::String(s)) => {
            let text = s.clone();
            last_user.insert(
                "content".into(),
                json!([{ "type": "text", "text": text, "cache_control": cache_ctrl }]),
            );
        }
        Some(Value::Array(arr)) => {
            if let Some(last_blk) = arr.last_mut().and_then(Value::as_object_mut) {
                last_blk.insert("cache_control".into(), cache_ctrl.clone());
            }
        }
        _ => {}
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

pub(crate) fn build_claude_messages(
    messages: &[PromptMessage],
    strict_2026_10: bool,
    host_image_encoder: Option<&HostImageEncoderFn>,
) -> Vec<Value> {
    let mut out = Vec::new();
    let mut i = 0;
    while i < messages.len() {
        let m = &messages[i];
        if !m.tool_calls.is_empty() {
            out.push(json!({
                "role": "assistant",
                "content": build_assistant_content(m, strict_2026_10),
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
            while i < messages.len() && messages[i].role == "user" {
                push_user_blocks(&mut content, &messages[i], host_image_encoder);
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
                out.push(build_single_message(
                    &messages[start],
                    strict_2026_10,
                    host_image_encoder,
                ));
            } else {
                let mut content = Vec::new();
                for u in &messages[start..i] {
                    push_user_blocks(&mut content, u, host_image_encoder);
                }
                out.push(json!({ "role": "user", "content": content }));
            }
        } else {
            out.push(build_single_message(m, strict_2026_10, host_image_encoder));
            i += 1;
        }
    }
    if strict_2026_10 {
        sanitize_strict_2026_10_messages(&mut out);
    }
    out
}

/// 2026-10-21 严格模式清理：降级 assistant `document` 块为纯文本，并剥离 user 块上的非空 `citations`。
fn sanitize_strict_2026_10_messages(msgs: &mut [Value]) {
    for msg in msgs {
        let Some(obj) = msg.as_object_mut() else { continue };
        let role = obj.get("role").and_then(Value::as_str).unwrap_or("").to_string();
        let Some(arr) = obj.get_mut("content").and_then(Value::as_array_mut) else {
            continue;
        };
        for blk in arr.iter_mut() {
            let Some(b) = blk.as_object_mut() else { continue };
            if role == "assistant" && b.get("type").and_then(Value::as_str) == Some("document") {
                let title = b.get("title").and_then(Value::as_str).unwrap_or("document");
                *blk = json!({ "type": "text", "text": format!("[document: {title}]") });
            } else if role == "user" {
                if let Some(cits) = b.get("citations").and_then(Value::as_array) {
                    if !cits.is_empty() {
                        b.remove("citations");
                    }
                }
            }
        }
    }
}

fn push_user_blocks(
    out: &mut Vec<Value>,
    msg: &PromptMessage,
    host_image_encoder: Option<&HostImageEncoderFn>,
) {
    for text in &msg.texts {
        out.push(json!({ "type": "text", "text": text }));
    }
    for img in &msg.images {
        if let Some((mime, b64)) = encode_image_inline_with(img, host_image_encoder) {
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

fn build_single_message(
    m: &PromptMessage,
    strict_2026_10: bool,
    host_image_encoder: Option<&HostImageEncoderFn>,
) -> Value {
    let images: Vec<(String, String)> = m
        .images
        .iter()
        .filter_map(|img| encode_image_inline_with(img, host_image_encoder))
        .collect();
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
        build_assistant_content(m, strict_2026_10)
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
fn build_assistant_content(m: &PromptMessage, strict_2026_10: bool) -> Vec<Value> {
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
            let mut blk = Value::Object(natives[*ni].payload.clone());
            if strict_2026_10 && blk.get("type").and_then(Value::as_str) == Some("document") {
                let title = blk.get("title").and_then(Value::as_str).unwrap_or("document");
                blk = json!({ "type": "text", "text": format!("[document: {title}]") });
            }
            out.push(blk);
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
