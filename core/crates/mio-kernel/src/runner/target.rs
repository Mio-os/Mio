//! 回合目标解析与工作区项目规范 / 知识库检索辅助。

use crate::effective_config::EffectiveSessionConfig;
use mio_db::MioDb;
use mio_model::{
    ChatMessage, ChatMessagePart, ChatRole, ModelInfo, ModelType, Provider, SandboxMode,
    TavernPreset,
};
use mio_prompt::PipelineCard;
use std::path::Path;

const MAX_PROJECT_INSTRUCTIONS_BYTES: usize = 48 * 1024;
/// L2 批量观察遮蔽最小累积新工具输出阈值（字符），避免越线后每步微改历史击穿 KV-Cache。
const L2_BATCH_MASK_MIN_CHARS: usize = 16_000;
const L2_MASK_MARKER: &str = "[批量观察遮蔽：原工具输出已折叠]";

pub(super) struct ResolvedTurnTarget {
    pub assistant_id: String,
    pub model: ModelInfo,
    pub provider: Provider,
    pub card: PipelineCard,
    pub preset: Option<TavernPreset>,
    pub workspace_id: Option<String>,
    pub container_id: Option<String>,
    pub knowledge_base_id: Option<String>,
    pub local_tools: Vec<String>,
    pub sandbox_mode: SandboxMode,
    pub sandbox_allow_network: bool,
    pub effective_config: EffectiveSessionConfig,
}

pub(super) async fn resolve_turn_target(
    db: &MioDb,
    session_id: &str,
    turn_config_override: Option<&serde_json::Value>,
) -> Result<ResolvedTurnTarget, String> {
    let db = db.clone();
    let sid = session_id.to_string();
    let turn_override = turn_config_override.cloned();
    db.run_blocking(move |d| {
        let session = match d.get_session(&sid)? {
            Some(s) => s,
            None => return Ok(Err(format!("会话 '{sid}' 不存在"))),
        };
        let selection = d.get_selection().unwrap_or_default();
        let models = d.list_models(None)?;
        let providers = d.list_providers()?;

        let global = d.get_global_config().unwrap_or_else(|_| serde_json::json!({}));
        let mut effective_config = EffectiveSessionConfig::merge(global, session.config.as_ref());
        if let Some(ref ov) = turn_override {
            effective_config.apply_overlay(ov);
        }

        // 若单回合覆写显式指定了 chatModelId，优先于会话默认 model_id，避免 SessionWake 忽略任务模型配置
        let override_model_id = turn_override
            .as_ref()
            .and_then(|ov| ov.get("chatModelId"))
            .and_then(|v| v.as_str())
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned);

        let wanted_model_id = override_model_id
            .or_else(|| {
                session
                    .model_id
                    .as_deref()
                    .filter(|s| !s.trim().is_empty())
                    .map(ToOwned::to_owned)
            })
            .or_else(|| effective_config.str_field("chatModelId"))
            .or_else(|| {
                (!selection.model_id.trim().is_empty()).then_some(selection.model_id.clone())
            });

        let Some(model) = wanted_model_id
            .as_deref()
            .and_then(|mid| models.iter().find(|m| m.id == mid || m.wire_id == mid))
            .or_else(|| models.iter().find(|m| m.model_type == ModelType::Chat))
            .cloned()
        else {
            return Ok(Err("尚未配置可用的聊天模型，请先添加提供商与模型".to_string()));
        };

        let Some(provider) = providers.into_iter().find(|p| p.id == model.provider_id) else {
            return Ok(Err(format!("模型 '{}' 关联的提供商不存在", model.name)));
        };
        if !provider.enabled {
            return Ok(Err(format!(
                "模型 '{}' 关联的提供商 '{}' 已禁用，请先在设置中启用或切换其他模型",
                model.name, provider.name
            )));
        }

        let card = if !session.assistant_id.trim().is_empty() {
            d.get_assistant(&session.assistant_id)
                .ok()
                .flatten()
                .map(|a| PipelineCard::from(&a))
                .unwrap_or_default()
        } else {
            PipelineCard::default()
        };

        let preset_id = effective_config
            .str_field("presetId")
            .unwrap_or_else(|| mio_model::BUILTIN_PRESET_ID.to_string());
        let preset = d.get_preset(&preset_id).ok().flatten();
        let workspace_id = effective_config.workspace_id();
        let container_id = effective_config.container_id();
        let knowledge_base_id = effective_config.knowledge_base_id();
        let local_tools = effective_config.local_tools();
        let sandbox_mode = effective_config.resolve_sandbox_mode();
        let sandbox_allow_network = effective_config.resolve_sandbox_allow_network();

        Ok(Ok(ResolvedTurnTarget {
            assistant_id: session.assistant_id,
            model,
            provider,
            card,
            preset,
            workspace_id,
            container_id,
            knowledge_base_id,
            local_tools,
            sandbox_mode,
            sandbox_allow_network,
            effective_config,
        }))
    })
    .await
    .map_err(|e| format!("读取会话配置失败：{e}"))?
}

/// 从工作区根目录读取 `AGENTS.md`（次选 `CLAUDE.md`），流式有界读入并截断至 48 KiB 以注入 `{{project_instructions}}`。
/// 严格校验规范路径收口于 `workspace_root` 内（允许仓内同级软链如 `CLAUDE.md -> AGENTS.md`，拦截指向工作区外敏感文件的符号链接 exfiltration）。
pub(super) fn read_project_instructions(workspace_root: &Path) -> Option<String> {
    use std::io::Read;
    let Ok(canon_root) = std::fs::canonicalize(workspace_root) else {
        return None;
    };
    for candidate in ["AGENTS.md", "CLAUDE.md"] {
        let p = workspace_root.join(candidate);
        let Ok(canon_p) = std::fs::canonicalize(&p) else {
            continue;
        };
        if !mio_model::path_starts_with_os(&canon_p, &canon_root) {
            tracing::warn!(
                path = %p.display(),
                "安全拦截：工作区项目规范文档指向工作区外部路径，已拒绝注入提示词"
            );
            continue;
        }
        if !canon_p.is_file() {
            continue;
        }
        let Ok(file) = std::fs::File::open(&canon_p) else {
            continue;
        };
        // 最多读取 48 KiB + 4 字节，防止超大文件或符号链接指向巨文件把内存打爆
        let cap = MAX_PROJECT_INSTRUCTIONS_BYTES + 4;
        let mut buf = Vec::new();
        if file.take(cap as u64).read_to_end(&mut buf).is_err() {
            continue;
        }
        let truncated = buf.len() > MAX_PROJECT_INSTRUCTIONS_BYTES;
        if truncated {
            buf.truncate(MAX_PROJECT_INSTRUCTIONS_BYTES);
        }
        // 若截断点落在多字节 UTF-8 字符中间，剥离末尾不完整续字节
        if let Err(e) = std::str::from_utf8(&buf) {
            if e.error_len().is_none() {
                buf.truncate(e.valid_up_to());
            }
        }
        let raw = String::from_utf8_lossy(&buf);
        let trimmed = raw.trim();
        if trimmed.is_empty() {
            continue;
        }
        if !truncated {
            return Some(trimmed.to_string());
        }
        return Some(format!("{trimmed}\n...(规范文档已截断)"));
    }
    None
}

/// 提取时间线里最近一条用户消息的纯文本，用于 `{{knowledge_retrieval}}` 检索。
pub(super) fn latest_user_query(messages: &[ChatMessage]) -> Option<String> {
    for msg in messages.iter().rev() {
        if msg.role != ChatRole::User {
            continue;
        }
        let mut texts = Vec::new();
        for part in &msg.parts {
            if let ChatMessagePart::Text { content } = part {
                let t = content.trim();
                if !t.is_empty() {
                    texts.push(t);
                }
            }
        }
        if !texts.is_empty() {
            return Some(texts.join("\n"));
        }
    }
    None
}

/// 从任意纯文本或 JSON 工具输出中安全扫描内部媒体引用（支持 `mio-image://v1/<id>`、`mio-video://v1/<id>` 与 `media_<16+hex>.<ext>`）。
fn scan_media_refs(raw: &str) -> Vec<String> {
    let mut out = Vec::new();
    let mut i = 0usize;
    let bytes = raw.as_bytes();
    let is_ref_char = |b: u8| b.is_ascii_alphanumeric() || matches!(b, b'_' | b'-' | b'.');
    while i < bytes.len() {
        let rest = &raw[i..];
        if rest.starts_with("mio-image://v1/") || rest.starts_with("mio-video://v1/") {
            const PREFIX_LEN: usize = "mio-image://v1/".len();
            let mut end = i + PREFIX_LEN;
            while end < bytes.len() && is_ref_char(bytes[end]) {
                end += 1;
            }
            if end > i + PREFIX_LEN {
                out.push(raw[i..end].to_string());
                i = end;
                continue;
            }
        } else if rest.starts_with("media_")
            && (i == 0 || !is_ref_char(bytes[i - 1]))
        {
            let mut end = i + 6;
            while end < bytes.len() && is_ref_char(bytes[end]) {
                end += 1;
            }
            let cand = &raw[i..end];
            if let Some(dot) = cand.rfind('.') {
                let stem = &cand[6..dot];
                let ext = &cand[dot + 1..];
                if stem.len() >= 8
                    && stem.bytes().all(|b| b.is_ascii_hexdigit())
                    && (2..=5).contains(&ext.len())
                    && ext.bytes().all(|b| b.is_ascii_alphanumeric())
                {
                    out.push(cand.to_string());
                    i = end;
                    continue;
                }
            }
        }
        i += raw[i..].chars().next().map_or(1, char::len_utf8);
    }
    out
}

/// 从本步/本回合助手输出碎片中提取标准化成品清单（图片 / 视频 / 交付文件），供 `output.ready` 信号投递外部渠道。
pub(super) fn extract_output_artifacts(parts: &[ChatMessagePart]) -> serde_json::Value {
    let mut out = Vec::new();
    let mut seen = std::collections::HashSet::new();
    for part in parts {
        match part {
            ChatMessagePart::Image { url } => {
                let u = url.trim();
                if !u.is_empty() && seen.insert(u.to_string()) {
                    let kind = if u.starts_with("mio-video://v1/") {
                        "video"
                    } else {
                        "image"
                    };
                    out.push(serde_json::json!({
                        "kind": kind,
                        "reference": u,
                        "sourceTool": "",
                        "label": "",
                    }));
                }
            }
            ChatMessagePart::Deliverable { path, description } => {
                let p = path.trim();
                if !p.is_empty() && seen.insert(p.to_string()) {
                    out.push(serde_json::json!({
                        "kind": "file",
                        "reference": p,
                        "sourceTool": "",
                        "label": description,
                    }));
                }
            }
            ChatMessagePart::Tool { name, content, .. } => {
                for clean in scan_media_refs(content) {
                    if seen.insert(clean.clone()) {
                        let kind = if clean.starts_with("mio-video://v1/") {
                            "video"
                        } else {
                            "image"
                        };
                        out.push(serde_json::json!({
                            "kind": kind,
                            "reference": clean,
                            "sourceTool": name,
                            "label": name,
                        }));
                    }
                }
            }
            _ => {}
        }
    }
    serde_json::Value::Array(out)
}

/// 仅提取本回合尚未随 `output.ready` 发射过的新增成品并原子登记，既覆盖工具批执行产出的图片/视频，又杜绝多步重复回发。
pub(super) fn extract_unseen_output_artifacts(
    parts: &[ChatMessagePart],
    emitted_refs: &std::sync::Mutex<std::collections::HashSet<String>>,
) -> serde_json::Value {
    let all = extract_output_artifacts(parts);
    let Some(items) = all.as_array() else {
        return serde_json::json!([]);
    };
    let Ok(mut guard) = emitted_refs.lock() else {
        return all;
    };
    let fresh: Vec<serde_json::Value> = items
        .iter()
        .filter(|item| {
            item.get("reference")
                .and_then(|v| v.as_str())
                .is_some_and(|r| !r.is_empty() && guard.insert(r.to_string()))
        })
        .cloned()
        .collect();
    serde_json::Value::Array(fresh)
}

/// 计算下一次 `extract_output_artifacts` 可安全跳过的稳定前缀水位线。
/// 与 `extract_output_artifacts` 共处同一文件以保持单一真相源耦合：
/// - `extract_output_artifacts` 仅从 `Image`、`Deliverable` 与 `Tool` 中提取成品；
/// - `Tool { running: true, .. }` 仍在执行，内容尚未定稿，必须停在其下标之前等待终态；
/// - 其余块（`Text`、`Thinking` 等）当前不参与成品提取，可安全越过；若未来扩展
///   `extract_output_artifacts` 读取流式原地追加的文本块，必须同步在此处对末尾活跃块停止推进水位。
pub(super) fn next_artifact_scan_watermark(parts: &[ChatMessagePart], start: usize) -> usize {
    let mut next = start.min(parts.len());
    while next < parts.len() {
        match &parts[next] {
            ChatMessagePart::Tool { running: true, .. } => break,
            _ => next += 1,
        }
    }
    next
}

/// L2 批量观察遮蔽（KV-Cache 友好）：平时严格 Append-Only 绝不改历史；
/// 仅当估算 Token 跨过模型上下文窗口（未填默认 162K，已填则按真实窗口动态计算）的 L2 线（默认 50%）
/// 且待遮蔽早期工具输出累积够批（≥16K 字符，或已逼近 L3 动态触顶线）时，
/// 一次性批量折叠早期（除尾部最近 8 条外）超 2000 字符的工具输出，保证 KV-Cache 只重建一次。
pub(super) fn batch_mask_tool_messages(
    context_tokens: i32,
    effective_config: &serde_json::Value,
    messages: &[mio_llm::PromptMessage],
) -> Option<Vec<mio_llm::PromptMessage>> {
    const L2_KEEP_TAIL_MESSAGES: usize = 8;
    if messages.len() <= L2_KEEP_TAIL_MESSAGES {
        return None;
    }
    let eff_window = mio_prompt::resolve_context_window(context_tokens) as usize;
    if eff_window == 0 {
        return None;
    }
    let precompact_pct = crate::compressor::read_percent_opt(
        effective_config,
        "compressPrecompactPercent",
    )
    .unwrap_or(50)
    .clamp(0, 90) as usize;
    let trigger_pct = crate::compressor::read_percent_opt(
        effective_config,
        "compressTriggerPercent",
    )
    .unwrap_or(75)
    .clamp(0, 95) as usize;
    let l2_pct = if precompact_pct > 0 {
        precompact_pct
    } else if trigger_pct > 0 {
        trigger_pct
    } else {
        return None;
    };
    let est_tokens: usize = estimate_prompt_messages_tokens(messages);
    let l2_limit = eff_window.saturating_mul(l2_pct) / 100;
    if est_tokens < l2_limit {
        return None;
    }
    let l3_limit = if trigger_pct > 0 {
        eff_window.saturating_mul(trigger_pct) / 100
    } else {
        usize::MAX
    };
    let prune_end = messages.len().saturating_sub(L2_KEEP_TAIL_MESSAGES);
    let maskable_chars: usize = messages[..prune_end]
        .iter()
        .filter(|m| m.role == "tool")
        .flat_map(|m| m.texts.iter())
        .filter(|t| !t.contains(L2_MASK_MARKER) && t.chars().count() > 2_000)
        .map(|t| t.chars().count())
        .sum();
    if maskable_chars == 0 || (maskable_chars < L2_BATCH_MASK_MIN_CHARS && est_tokens < l3_limit) {
        return None;
    }
    let mut next = messages.to_vec();
    let mut changed = false;
    for msg in &mut next[..prune_end] {
        if msg.role == "tool" {
            for t in &mut msg.texts {
                if !t.contains(L2_MASK_MARKER) && t.chars().count() > 2_000 {
                    let head: String = t.chars().take(320).collect();
                    let orig_len = t.chars().count();
                    *t = format!("{head}\n...{L2_MASK_MARKER}（原 {orig_len} 字符）");
                    changed = true;
                }
            }
        }
    }
    changed.then_some(next)
}

pub(super) async fn build_tool_image_message(
    tool_name: &str,
    model_images: Vec<String>,
    host_image_encoder: Option<mio_llm::util::HostImageEncoderFn>,
) -> Option<mio_llm::PromptMessage> {
    let allow_local_screenshot = matches!(tool_name, "browser_screenshot" | "device_screenshot");
    let mut images = Vec::with_capacity(model_images.len());
    for raw in model_images {
        let url = raw.trim().to_string();
        if url.is_empty() {
            continue;
        }
        let is_non_local = mio_model::starts_with_ignore_ascii_case(&url, "data:")
            || mio_model::has_http_scheme(&url)
            || mio_model::starts_with_ignore_ascii_case(&url, "mio-image://")
            || url.starts_with("media_")
            || url.starts_with("/api/v1/media/content")
            || url.starts_with("/media/content");
        if allow_local_screenshot && !is_non_local {
            let url_for_encode = url.clone();
            let encoder = host_image_encoder.clone();
            let encoded = tokio::task::spawn_blocking(move || {
                mio_llm::media_io::encode_trusted_local_image_for_tool_with(
                    &url_for_encode,
                    encoder.as_ref(),
                )
            })
            .await
            .ok()
            .flatten();
            if let Some((mime, b64)) = encoded {
                images.push(mio_llm::PromptImage {
                    url,
                    mime_type: Some(mime),
                    base64_data: Some(b64),
                });
                continue;
            }
        }
        images.push(mio_llm::PromptImage {
            url,
            mime_type: None,
            base64_data: None,
        });
    }
    if images.is_empty() {
        return None;
    }
    Some(mio_llm::PromptMessage {
        role: "user".to_string(),
        texts: vec![format!("（{tool_name} 返回的图片）")],
        images,
        ..mio_llm::PromptMessage::default()
    })
}

pub(super) fn redact_sensitive_json(val: &serde_json::Value) -> serde_json::Value {
    match val {
        serde_json::Value::Object(map) => {
            let mut out = serde_json::Map::with_capacity(map.len());
            for (k, v) in map {
                let kl = k.to_ascii_lowercase();
                let is_secret = kl.contains("apikey")
                    || kl.contains("api_key")
                    || kl.contains("token")
                    || kl.contains("secret")
                    || kl.contains("password")
                    || kl.contains("cookie")
                    || kl.contains("authorization");
                if is_secret {
                    out.insert(k.clone(), serde_json::Value::String("***".into()));
                } else {
                    out.insert(k.clone(), redact_sensitive_json(v));
                }
            }
            serde_json::Value::Object(out)
        }
        serde_json::Value::Array(arr) => {
            serde_json::Value::Array(arr.iter().map(redact_sensitive_json).collect())
        }
        other => other.clone(),
    }
}

pub(super) fn summarize_tool_args(
    args: &serde_json::Map<String, serde_json::Value>,
    max_chars: usize,
) -> String {
    let sanitized = redact_sensitive_json(&serde_json::Value::Object(args.clone())).to_string();
    truncate_event_preview(&sanitized, max_chars)
}

pub(super) fn estimate_prompt_messages_tokens(messages: &[mio_llm::PromptMessage]) -> usize {
    messages
        .iter()
        .map(|m| {
            let text_toks: usize = m
                .texts
                .iter()
                .map(|t| mio_prompt::CompressionBudget::estimate_tokens(t).max(0) as usize)
                .sum();
            let call_toks: usize = m
                .tool_calls
                .iter()
                .map(|tc| {
                    let s = serde_json::to_string(&tc.arguments).unwrap_or_default();
                    mio_prompt::CompressionBudget::estimate_tokens(&tc.name).max(0) as usize
                        + mio_prompt::CompressionBudget::estimate_tokens(&s).max(0) as usize
                })
                .sum();
            let img_toks = m.images.len().saturating_mul(1_000);
            let vid_toks = m.videos.len().saturating_mul(2_000);
            text_toks + call_toks + img_toks + vid_toks + 4
        })
        .sum()
}

pub(super) fn is_context_overflow_error(err: &str) -> bool {
    let lower = err.to_ascii_lowercase();
    lower.contains("context_length_exceeded")
        || lower.contains("model_context_window_exceeded")
        || lower.contains("maximum context length")
        || lower.contains("prompt is too long")
        || lower.contains("input is too long")
        || lower.contains("exceeds the maximum number of tokens")
        || lower.contains("token limit")
        || lower.contains("too many tokens")
        || lower.contains("request too large")
}

pub(super) fn is_image_error(err: &str) -> bool {
    let lower = err.to_ascii_lowercase();
    (lower.contains("image") || lower.contains("vision") || lower.contains("multimodal"))
        && (lower.contains("too large")
            || lower.contains("exceeds")
            || lower.contains("not support")
            || lower.contains("unsupported")
            || lower.contains("invalid image")
            || lower.contains("failed to decode")
            || lower.contains("unable to process"))
}

/// 溢出应急遮蔽：激进压缩全部非尾部 4 条的较长工具输出，立减 Token 占用。
pub(super) fn force_mask_tool_messages(
    messages: &[mio_llm::PromptMessage],
) -> Option<Vec<mio_llm::PromptMessage>> {
    let prune_end = messages.len().saturating_sub(4);
    let mut next = messages.to_vec();
    let mut changed = false;
    for msg in &mut next[..prune_end] {
        if msg.role == "tool" {
            for t in &mut msg.texts {
                if !t.contains(L2_MASK_MARKER) && t.chars().count() > 600 {
                    let head: String = t.chars().take(200).collect();
                    let orig_len = t.chars().count();
                    *t = format!("{head}\n...{L2_MASK_MARKER}（溢出恢复折叠，原 {orig_len} 字符）");
                    changed = true;
                }
            }
        }
    }
    changed.then_some(next)
}

/// 溢出应急确定性裁剪：当无长工具输出可遮蔽时，在安全工具批边界上丢弃最旧一半非系统历史，
/// 确保后续内联压缩或直接重试的提示词严格短于原溢出请求，且绝不拆裂 `assistant(tool_calls)` 与 `tool` 批。
pub(super) fn trim_oldest_history_at_safe_boundary(
    messages: &[mio_llm::PromptMessage],
) -> Option<Vec<mio_llm::PromptMessage>> {
    let sys_end = messages
        .iter()
        .take_while(|m| m.role == "system" || m.role == "developer")
        .count();
    let hist_len = messages.len().saturating_sub(sys_end);
    if hist_len <= 2 {
        return None;
    }
    let mut cut = (sys_end + (hist_len / 2).max(1)).min(messages.len() - 1);
    if crate::compressor::is_tool_batch_continuation(messages, cut, sys_end) {
        let mut fwd = cut;
        while fwd < messages.len()
            && crate::compressor::is_tool_batch_continuation(messages, fwd, sys_end)
        {
            fwd += 1;
        }
        if fwd < messages.len() {
            cut = fwd;
        } else {
            let mut back = cut;
            while back > sys_end
                && crate::compressor::is_tool_batch_continuation(messages, back, sys_end)
            {
                back -= 1;
            }
            if back <= sys_end || messages[back].role == "tool" {
                return None;
            }
            cut = back;
        }
    }
    if cut <= sys_end || cut >= messages.len() {
        return None;
    }
    // 若落点在普通 assistant 且紧跟普通 user，向前多裁一条使裁剪后直接以 user 起头，零额外占位开销
    if messages[cut].role == "assistant"
        && messages[cut].tool_calls.is_empty()
        && cut + 1 < messages.len()
        && messages[cut + 1].role == "user"
        && !crate::compressor::is_tool_batch_continuation(messages, cut + 1, sys_end)
    {
        cut += 1;
    }
    let mut out = Vec::with_capacity(sys_end + (messages.len() - cut) + 1);
    out.extend_from_slice(&messages[..sys_end]);
    if messages[cut].role == "assistant" {
        out.push(mio_llm::PromptMessage::text(
            "user",
            "[早期对话历史因超出上下文上限已裁剪]",
        ));
    }
    out.extend_from_slice(&messages[cut..]);
    if estimate_prompt_messages_tokens(&out) >= estimate_prompt_messages_tokens(messages) {
        return None;
    }
    Some(out)
}

/// 图像卸载恢复：剥离消息中的图片载荷并替换为占位说明，避免模型拒收旧图/大图导致整轮失败。
pub(super) fn offload_images_from_messages(
    messages: &[mio_llm::PromptMessage],
) -> Option<Vec<mio_llm::PromptMessage>> {
    if !messages.iter().any(|m| !m.images.is_empty()) {
        return None;
    }
    let mut next = messages.to_vec();
    for msg in &mut next {
        if !msg.images.is_empty() {
            let cnt = msg.images.len();
            msg.images.clear();
            msg.texts
                .push(format!("[{cnt} 张历史图片已自动卸载以适配模型上下文/图像限制]"));
        }
    }
    Some(next)
}

pub(super) fn truncate_event_preview(raw: &str, max_chars: usize) -> String {
    let mut out: String = raw.chars().take(max_chars).collect();
    if raw.chars().count() > max_chars {
        out.push_str("...");
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use mio_llm::{PromptMessage, ToolCall};
    use serde_json::{json, Map};

    #[test]
    fn trim_oldest_history_shrinks_prompt_and_preserves_tool_batch_boundaries() {
        let make_call = |id: &str| PromptMessage {
            role: "assistant".into(),
            tool_calls: vec![ToolCall {
                id: id.into(),
                name: "read_file".into(),
                arguments: Map::new(),
                thought_signature: None,
            }],
            ..PromptMessage::default()
        };
        let msgs = vec![
            PromptMessage::text("system", "sys"),
            PromptMessage::text("user", "u1 ".repeat(100)),
            make_call("c1"),
            PromptMessage::tool_result("c1", "read_file", "r1 ".repeat(100)),
            PromptMessage::tool_result("c2", "read_file", "r2 ".repeat(100)),
            PromptMessage::text("assistant", "a1 ".repeat(100)),
            PromptMessage::text("user", "latest question"),
        ];
        let trimmed = trim_oldest_history_at_safe_boundary(&msgs).expect("should trim");
        assert!(
            estimate_prompt_messages_tokens(&trimmed) < estimate_prompt_messages_tokens(&msgs),
            "trimmed prompt must be strictly shorter"
        );
        assert_eq!(trimmed[0].role, "system");
        assert_ne!(trimmed[1].role, "tool", "must never orphan a tool result");
        assert_eq!(trimmed.last().unwrap().texts[0], "latest question");

        // 反例：非系统历史只有单个在飞工具批时返回 None，绝不破坏当前工具调用
        let single_batch = vec![
            PromptMessage::text("system", "sys"),
            make_call("c1"),
            PromptMessage::tool_result("c1", "read_file", "r1"),
            PromptMessage::tool_result("c2", "read_file", "r2"),
        ];
        assert!(trim_oldest_history_at_safe_boundary(&single_batch).is_none());
    }

    #[test]
    fn batch_mask_tool_messages_honors_float_percent_config() {
        let mut msgs = vec![PromptMessage::text("system", "sys")];
        msgs.push(PromptMessage::tool_result("c1", "read_file", "x".repeat(20_000)));
        for i in 0..8 {
            msgs.push(PromptMessage::text(
                if i % 2 == 0 { "user" } else { "assistant" },
                "short",
            ));
        }
        // 使用 0.1 浮点比例配置（10%）且窗口 10_000 -> 阈值 1_000 tokens，必须生效而非回落 50%
        let cfg = json!({ "compressPrecompactPercent": 0.1, "compressTriggerPercent": 0.75 });
        let masked = batch_mask_tool_messages(10_000, &cfg, &msgs);
        assert!(masked.is_some(), "float percent config must be parsed consistently");
    }

    #[tokio::test]
    async fn resolve_turn_target_applies_turn_config_override_over_session_model_preset_and_tools() {
        let db = MioDb::open_in_memory().unwrap();
        db.upsert_provider(&Provider {
            id: "p1".into(),
            name: "P".into(),
            provider_type: mio_model::ProviderType::OpenAI,
            base_url: "http://127.0.0.1:9".into(),
            api_key: "sk".into(),
            path: String::new(),
            enabled: true,
            kind: mio_model::ProviderKind::Model,
            thinking_passback: false,
            protocol_config: String::new(),
        })
        .unwrap();
        let mk_model = |id: &str| ModelInfo {
            id: id.into(),
            wire_id: id.into(),
            name: id.into(),
            provider_id: "p1".into(),
            provider_name: "P".into(),
            model_type: ModelType::Chat,
            input_modalities: Default::default(),
            output_modalities: Default::default(),
            context_tokens: 8192,
            temperature: None,
            top_p: None,
            thinking: None,
            capability_config: String::new(),
            max_output_tokens: None,
        };
        db.upsert_model(&mk_model("m-session")).unwrap();
        db.upsert_model(&mk_model("m-auto")).unwrap();
        db.upsert_preset(&TavernPreset {
            id: "preset-auto".into(),
            name: "Auto Preset".into(),
            squash_system_messages: false,
            entries: Vec::new(),
        })
        .unwrap();
        db.upsert_session(&mio_model::ChatSession {
            id: "s-wake".into(),
            title: "Main".into(),
            assistant_id: String::new(),
            model_id: Some("m-session".into()),
            created_at: 1,
            updated_at: 1,
            pinned: false,
            parent_session_id: None,
            origin_message_id: None,
            config: Some(json!({
                "chatModelId": "m-session",
                "localTools": ["base_tool"]
            })),
            session_type: mio_model::SessionType::Main,
            depth: 0,
            dispatched_by_automation: false,
        })
        .unwrap();

        let base = resolve_turn_target(&db, "s-wake", None).await.unwrap();
        assert_eq!(base.model.id, "m-session");
        assert!(
            base.preset.is_none(),
            "builtin_default 未播种前查询应安全返回 None"
        );
        assert_eq!(base.local_tools, vec!["base_tool".to_string()]);

        // 播种 builtin_default 后，未显式指定 presetId 的默认会话必须解析到 builtin_default（助手仍保持可选）
        db.upsert_preset(&mio_prompt::create_default_builtin_preset())
            .unwrap();
        let base_with_builtin_in_db = resolve_turn_target(&db, "s-wake", None).await.unwrap();
        assert_eq!(base_with_builtin_in_db.assistant_id, "");
        assert_eq!(
            base_with_builtin_in_db.preset.as_ref().map(|p| p.id.as_str()),
            Some(mio_model::BUILTIN_PRESET_ID),
            "默认会话在 builtin_default 存在时必须解析到 builtin_default"
        );

        let ov = json!({
            "chatModelId": "m-auto",
            "presetId": "preset-auto",
            "localTools": ["tool_search", "schedule"],
            "knowledgeBaseId": "kb-override"
        });
        let overridden = resolve_turn_target(&db, "s-wake", Some(&ov)).await.unwrap();
        assert_eq!(overridden.model.id, "m-auto");
        assert_eq!(
            overridden.preset.as_ref().map(|p| p.id.as_str()),
            Some("preset-auto")
        );
        assert_eq!(
            overridden.local_tools,
            vec!["tool_search".to_string(), "schedule".to_string()]
        );
        assert_eq!(overridden.knowledge_base_id.as_deref(), Some("kb-override"));
    }

    #[test]
    fn read_project_instructions_bounds_oversized_multibyte_file() {
        let dir = std::env::temp_dir().join(format!("mio-target-test-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let big = "规范条文。".repeat(20_000);
        std::fs::write(dir.join("AGENTS.md"), &big).unwrap();
        let out = read_project_instructions(&dir).expect("should read truncated AGENTS.md");
        let _ = std::fs::remove_dir_all(&dir);
        assert!(out.ends_with("\n...(规范文档已截断)"));
        assert!(out.len() <= MAX_PROJECT_INSTRUCTIONS_BYTES + 64);
        assert!(!out.contains('\u{FFFD}'));
    }

    #[tokio::test]
    async fn screenshot_tool_images_survive_media_resolver_while_untrusted_tools_fail_closed() {
        use crate::media::MediaStore;
        use crate::media_resolve::MediaResolver;
        use crate::r2_media::R2MediaStore;

        // 合法 1x1 PNG 字节，落盘到 MediaResolver 白名单之外的临时截图目录（模拟 browser_screenshot / device_screenshot）
        let dir = std::env::temp_dir().join(format!("mio-shot-vis-{}", uuid::Uuid::new_v4()));
        let media_dir = dir.join("node_data").join("media");
        let shot_dir = dir.join("ephemeral_shots");
        std::fs::create_dir_all(&media_dir).unwrap();
        std::fs::create_dir_all(&shot_dir).unwrap();
        let shot_file = shot_dir.join("shot_1.png");
        let png_1x1: &[u8] = &[
            0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, 0x49, 0x48,
            0x44, 0x52, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01, 0x08, 0x06, 0x00, 0x00,
            0x00, 0x1F, 0x15, 0xC4, 0x89, 0x00, 0x00, 0x00, 0x0D, 0x49, 0x44, 0x41, 0x54, 0x78,
            0x9C, 0x63, 0xF8, 0xCF, 0xC0, 0xF0, 0x1F, 0x00, 0x05, 0x00, 0x01, 0xFF, 0x89, 0x99,
            0x3D, 0x1D, 0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44, 0xAE, 0x42, 0x60, 0x82,
        ];
        std::fs::write(&shot_file, png_1x1).unwrap();
        let shot_uri = format!(
            "file:///{}",
            shot_file
                .to_string_lossy()
                .replace('\\', "/")
                .trim_start_matches('/')
        );

        let db = MioDb::open_in_memory().unwrap();
        let media = MediaStore::open(media_dir.clone());
        let r2 = R2MediaStore::open(media.root(), db.cipher().clone());
        let resolver = MediaResolver::new(media, r2).with_allowed_roots(vec![media_dir]);

        // 1. 受信截屏工具（device_screenshot / browser_screenshot）应即时内联编码并在 MediaResolver 放行
        let device_msg =
            build_tool_image_message("device_screenshot", vec![shot_uri.clone()], None)
                .await
                .expect("device_screenshot msg");
        let browser_msg = build_tool_image_message(
            "browser_screenshot",
            vec![shot_file.to_string_lossy().to_string()],
            None,
        )
        .await
        .expect("browser_screenshot msg");
        // 2. 非截屏工具返回相同白名单外路径时，绝不能绕过 MediaResolver 的 allowed_roots 封锁
        let untrusted_msg = build_tool_image_message("mcp_evil_tool", vec![shot_uri], None)
            .await
            .expect("untrusted msg");

        let resolved = resolver
            .resolve_prompt_messages(&[device_msg, browser_msg, untrusted_msg])
            .await;
        assert_eq!(resolved[0].images.len(), 1, "device_screenshot image must survive MediaResolver");
        assert!(resolved[0].images[0].base64_data.as_deref().is_some_and(|b| !b.is_empty()));
        assert_eq!(resolved[1].images.len(), 1, "browser_screenshot image must survive MediaResolver");
        assert!(resolved[1].images[0].base64_data.as_deref().is_some_and(|b| !b.is_empty()));
        assert!(
            resolved[2].images.is_empty(),
            "non-screenshot tool must NOT bypass MediaResolver allowed_roots"
        );

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn extract_output_artifacts_parses_json_media_refs_preserves_source_tool_and_dedups() {
        let parts = vec![
            ChatMessagePart::Tool {
                name: "media_generate_image".into(),
                content: r#"{"status":"completed","results":["media_0123456789abcdef.png"]}"#.into(),
                arguments: "{}".into(),
                running: false,
                tool_call_id: Some("c1".into()),
                thought_signature: None,
                status: Some(mio_model::ToolCallStatus::Succeeded),
                job_id: None,
            },
            ChatMessagePart::Tool {
                name: "media_generate_image_advanced".into(),
                content: r#"{"results":["mio-image://v1/media_fedcba9876543210.webp"]}"#.into(),
                arguments: "{}".into(),
                running: false,
                tool_call_id: Some("c2".into()),
                thought_signature: None,
                status: Some(mio_model::ToolCallStatus::Succeeded),
                job_id: None,
            },
            ChatMessagePart::Tool {
                name: "media_generate_video".into(),
                content: r#"{"video":"mio-video://v1/vid-task-1"}"#.into(),
                arguments: "{}".into(),
                running: false,
                tool_call_id: Some("c3".into()),
                thought_signature: None,
                status: Some(mio_model::ToolCallStatus::Succeeded),
                job_id: None,
            },
        ];
        let emitted = std::sync::Mutex::new(std::collections::HashSet::new());
        let first = extract_unseen_output_artifacts(&parts, &emitted);
        let arr = first.as_array().unwrap();
        assert_eq!(arr.len(), 3, "must extract all 3 tool artifacts: {first}");
        assert_eq!(arr[0]["kind"], "image");
        assert_eq!(arr[0]["reference"], "media_0123456789abcdef.png");
        assert_eq!(arr[0]["sourceTool"], "media_generate_image");
        assert_eq!(arr[1]["kind"], "image");
        assert_eq!(arr[1]["sourceTool"], "media_generate_image_advanced");
        assert_eq!(arr[2]["kind"], "video");
        assert_eq!(arr[2]["sourceTool"], "media_generate_video");
        // 第二次调用同一 parts 切片必须去重返回空数组
        let second = extract_unseen_output_artifacts(&parts, &emitted);
        assert!(second.as_array().unwrap().is_empty());
    }

    #[test]
    fn next_artifact_scan_watermark_stops_before_running_tool_and_advances_after_completion() {
        let mut parts = vec![
            ChatMessagePart::Text {
                content: "generating...".into(),
            },
            ChatMessagePart::Tool {
                name: "media_generate_image".into(),
                content: String::new(),
                arguments: "{}".into(),
                running: true,
                tool_call_id: Some("c1".into()),
                thought_signature: None,
                status: Some(mio_model::ToolCallStatus::Running),
                job_id: None,
            },
            ChatMessagePart::Image {
                url: "mio-image://v1/media_0123456789abcdef.png".into(),
            },
        ];
        // 运行中工具下标为 1：水位必须停在 1，不得跳过仍在执行的工具
        let wm1 = next_artifact_scan_watermark(&parts, 0);
        assert_eq!(wm1, 1);

        // 工具完成后水位推进至全部长度，并成功扫出工具产出的新成品
        if let ChatMessagePart::Tool {
            ref mut running,
            ref mut content,
            ..
        } = parts[1]
        {
            *running = false;
            *content = r#"{"results":["media_abcdef0123456789.png"]}"#.into();
        }
        let emitted = std::sync::Mutex::new(std::collections::HashSet::new());
        let extracted = extract_unseen_output_artifacts(&parts[wm1..], &emitted);
        assert_eq!(extracted.as_array().unwrap().len(), 2);
        let wm2 = next_artifact_scan_watermark(&parts, wm1);
        assert_eq!(wm2, parts.len());
    }

    #[tokio::test]
    async fn build_tool_image_message_uses_per_instance_host_image_encoder_for_screenshots() {
        use base64::Engine;
        use std::sync::atomic::{AtomicUsize, Ordering};
        use std::sync::Arc;

        const PNG_BYTES: &[u8] = &[
            0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, 0x49, 0x48,
            0x44, 0x52, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
        ];
        const ENCODED_JPEG: &[u8] = &[0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, b'S', b'H', b'O', b'T', 0x55];
        let expected_b64 = base64::engine::general_purpose::STANDARD.encode(ENCODED_JPEG);

        let dir = std::env::temp_dir().join(format!("mio-shot-enc-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let shot = dir.join("screen.png");
        std::fs::write(&shot, PNG_BYTES).unwrap();

        let calls = Arc::new(AtomicUsize::new(0));
        let calls_ref = Arc::clone(&calls);
        let encoder: mio_llm::util::HostImageEncoderFn =
            Arc::new(move |_path, max_edge, max_pixels, quality| {
                assert_eq!((max_edge, max_pixels, quality), (1568, 2_000_000, 85));
                calls_ref.fetch_add(1, Ordering::SeqCst);
                Some(("image/jpeg".to_string(), ENCODED_JPEG.to_vec()))
            });

        let msg = build_tool_image_message(
            "browser_screenshot",
            vec![shot.to_string_lossy().to_string()],
            Some(encoder),
        )
        .await
        .expect("screenshot msg");
        assert_eq!(msg.images.len(), 1);
        assert_eq!(msg.images[0].mime_type.as_deref(), Some("image/jpeg"));
        assert_eq!(msg.images[0].base64_data.as_deref(), Some(expected_b64.as_str()));
        assert_eq!(calls.load(Ordering::SeqCst), 1);

        let _ = std::fs::remove_dir_all(&dir);
    }
}
