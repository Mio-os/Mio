//! 回合目标解析与工作区项目规范 / 知识库检索辅助。

use mio_db::MioDb;
use mio_model::{
    ChatMessage, ChatMessagePart, ChatRole, ModelInfo, ModelType, Provider, SandboxMode,
    SandboxNetworkPolicy, TavernPreset, BUILTIN_PRESET_ID,
};
use mio_prompt::PipelineCard;
use serde_json::json;
use std::path::Path;

const MAX_PROJECT_INSTRUCTIONS_BYTES: usize = 16 * 1024;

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

/// 步间工具输出超预算瘦身（保留尾部最近 4 条消息，裁剪更早 >2000 字符的工具结果）。
pub(super) fn prune_step_tool_messages(
    context_tokens: i32,
    effective_config: &serde_json::Value,
    messages: &[mio_llm::PromptMessage],
) -> Option<Vec<mio_llm::PromptMessage>> {
    if context_tokens <= 0 || messages.len() <= 6 {
        return None;
    }
    let trigger_pct = effective_config
        .get("compressTriggerPercent")
        .and_then(|v| v.as_i64())
        .unwrap_or(75)
        .clamp(30, 95) as usize;
    let est_tokens: usize = messages
        .iter()
        .map(|m| m.texts.iter().map(|t| t.len() / 3 + 4).sum::<usize>())
        .sum();
    let budget_limit = (context_tokens as usize).saturating_mul(trigger_pct) / 100;
    if est_tokens < budget_limit {
        return None;
    }
    let prune_end = messages.len().saturating_sub(4);
    let mut next = messages.to_vec();
    let mut changed = false;
    for msg in &mut next[..prune_end] {
        if msg.role == "tool" {
            for t in &mut msg.texts {
                if t.chars().count() > 2_000 {
                    let head: String = t.chars().take(320).collect();
                    *t = format!("{head}\n...[步间上下文瘦身：原工具输出已裁剪]");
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

pub(super) fn truncate_event_preview(raw: &str, max_chars: usize) -> String {
    let mut out: String = raw.chars().take(max_chars).collect();
    if raw.chars().count() > max_chars {
        out.push_str("...");
    }
    out
}
