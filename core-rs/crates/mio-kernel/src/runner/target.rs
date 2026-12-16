//! 回合目标解析与工作区项目规范 / 知识库检索辅助。

use mio_db::MioDb;
use mio_model::{
    ChatMessage, ChatMessagePart, ChatRole, ModelInfo, ModelType, Provider, SandboxMode,
    SandboxNetworkPolicy, TavernPreset, BUILTIN_PRESET_ID,
};
use mio_prompt::PipelineCard;
use serde_json::json;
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
    pub workenv_id: Option<String>,
    pub workspace_cwd: Option<String>,
    pub knowledge_base_id: Option<String>,
    pub local_tools: Vec<String>,
    pub sandbox_mode: SandboxMode,
    pub sandbox_allow_network: bool,
    pub effective_config: serde_json::Value,
}

pub(super) async fn resolve_turn_target(
    db: &MioDb,
    session_id: &str,
) -> Result<ResolvedTurnTarget, String> {
    let db = db.clone();
    let sid = session_id.to_string();
    db.run_blocking(move |d| {
        let session = match d.get_session(&sid)? {
            Some(s) => s,
            None => return Ok(Err(format!("会话 '{sid}' 不存在"))),
        };
        let selection = d.get_selection().unwrap_or_default();
        let models = d.list_models(None)?;
        let providers = d.list_providers()?;

        let mut effective_config = d.get_global_config().unwrap_or_else(|_| json!({}));
        if let (Some(base), Some(ov)) = (
            effective_config.as_object_mut(),
            session.config.as_ref().and_then(|c| c.as_object()),
        ) {
            for (k, v) in ov {
                base.insert(k.clone(), v.clone());
            }
        }

        let cfg_str = |key: &str| -> Option<String> {
            effective_config
                .get(key)
                .and_then(|v| v.as_str())
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(ToOwned::to_owned)
        };

        let wanted_model_id = session
            .model_id
            .as_deref()
            .filter(|s| !s.trim().is_empty())
            .map(ToOwned::to_owned)
            .or_else(|| cfg_str("chatModelId"))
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

        let preset_id = cfg_str("presetId").unwrap_or_else(|| BUILTIN_PRESET_ID.to_string());
        let preset = d.get_preset(&preset_id).ok().flatten();
        let workspace_id = cfg_str("workspaceId");
        let workenv_id = cfg_str("workenvId");
        let workspace_cwd = cfg_str("workspaceCwd");
        let knowledge_base_id = cfg_str("knowledgeBaseId");
        let local_tools: Vec<String> = effective_config
            .get("localTools")
            .and_then(|v| v.as_array())
            .map(|arr| {
                arr.iter()
                    .filter_map(|v| v.as_str().map(str::trim).filter(|s| !s.is_empty()))
                    .map(ToOwned::to_owned)
                    .collect()
            })
            .unwrap_or_default();

        let sandbox_mode = cfg_str("sandboxMode")
            .map(|raw| SandboxMode::parse_wire(&raw))
            .or_else(|| {
                effective_config
                    .get("sandboxMode")
                    .and_then(|v| v.as_bool())
                    .map(|b| if b { SandboxMode::Strict } else { SandboxMode::Off })
            })
            .unwrap_or(SandboxMode::Off);
        let sandbox_allow_network = cfg_str("sandboxNetwork")
            .map(|raw| SandboxNetworkPolicy::parse_wire(&raw).allows_network())
            .unwrap_or(true);

        Ok(Ok(ResolvedTurnTarget {
            assistant_id: session.assistant_id,
            model,
            provider,
            card,
            preset,
            workspace_id,
            workenv_id,
            workspace_cwd,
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

/// 从工作区根目录读取 `AGENTS.md`（次选 `CLAUDE.md`），截断至 16 KB 以注入 `{{project_instructions}}`。
pub(super) fn read_project_instructions(workspace_root: &Path) -> Option<String> {
    for candidate in ["AGENTS.md", "CLAUDE.md"] {
        let p = workspace_root.join(candidate);
        if let Ok(raw) = std::fs::read_to_string(&p) {
            let trimmed = raw.trim();
            if trimmed.is_empty() {
                continue;
            }
            if trimmed.len() <= MAX_PROJECT_INSTRUCTIONS_BYTES {
                return Some(trimmed.to_string());
            }
            let mut end = MAX_PROJECT_INSTRUCTIONS_BYTES;
            while end > 0 && !trimmed.is_char_boundary(end) {
                end -= 1;
            }
            return Some(format!("{}\n...(规范文档已截断)", &trimmed[..end]));
        }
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
                        "label": description,
                    }));
                }
            }
            ChatMessagePart::Tool { name, content, .. } => {
                for token in content.split_whitespace() {
                    let clean = token.trim_matches(|c: char| {
                        matches!(c, '"' | '\'' | ',' | ')' | ']' | '`' | '>' | '<')
                    });
                    if (clean.starts_with("mio-image://v1/")
                        || clean.starts_with("mio-video://v1/"))
                        && seen.insert(clean.to_string())
                    {
                        let kind = if clean.starts_with("mio-video://v1/") {
                            "video"
                        } else if name.contains("advanced") {
                            "advanced_image"
                        } else {
                            "image"
                        };
                        out.push(serde_json::json!({
                            "kind": kind,
                            "reference": clean,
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

/// L2 批量观察遮蔽（KV-Cache 友好）：平时严格 Append-Only 绝不改历史；
/// 仅当估算 Token 跨过有效窗口 `min(context_tokens, 162K)` 的 L2 线（默认 55%）且待遮蔽早期工具输出累积够批（≥16K 字符，或已逼近 L3 75% 线）时，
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
    let raw_window = if context_tokens > 0 {
        context_tokens
    } else {
        mio_prompt::FALLBACK_CONTEXT_WINDOW_TOKENS
    };
    let eff_window = mio_prompt::effective_context_window(raw_window) as usize;
    if eff_window == 0 {
        return None;
    }
    let precompact_pct = effective_config
        .get("compressPrecompactPercent")
        .and_then(|v| v.as_i64())
        .unwrap_or(55)
        .clamp(0, 90) as usize;
    let trigger_pct = effective_config
        .get("compressTriggerPercent")
        .and_then(|v| v.as_i64())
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

pub(super) fn build_tool_image_message(
    tool_name: &str,
    model_images: Vec<String>,
) -> Option<mio_llm::PromptMessage> {
    let images: Vec<mio_llm::PromptImage> = model_images
        .into_iter()
        .filter(|u| !u.trim().is_empty())
        .map(|url| mio_llm::PromptImage {
            url,
            mime_type: None,
            base64_data: None,
        })
        .collect();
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
