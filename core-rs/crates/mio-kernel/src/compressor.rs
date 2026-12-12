//! 真实 LLM 上下文压缩引擎（1:1 对齐 JVM `ContextCompressor.kt` + `TaskDefinitions.kt`）。
//!
//! - 复用 `mio_prompt::CompressionPlanner` 四道门禁与二分分块；
//! - 调用用户配置的压缩模型（缺省回落当前聊天模型）执行分块摘要与多块融合；
//! - 60 秒整体墙钟超时；流式轨迹走 `prompt -> compaction`；失败/跳过透明降级绝不阻断主聊天流。

use crate::runner::now_epoch_ms;
use mio_db::MioDb;
use mio_llm::{ChatStreamRequest, LlmClient, LlmRetryConfig, PromptMessage};
use mio_model::{
    flow_modules, flow_ports, invalidate_scopes, ChatMessage, ChatMessagePart, ChatRole,
    CompressResponseDto, ModelInfo, ModelType, ServerEvent,
};
use mio_prompt::{
    CompressConfig, CompressDecision, CompressTrigger, CompressionBudget, CompressionPlanner,
    FoldPlan, SkipReason,
};
use mio_session::{FlowMeta, FlowTelemetryHub};
use std::collections::{BTreeMap, HashSet};
use std::time::Duration;
use tokio::sync::broadcast;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

const COMPRESS_TIMEOUT: Duration = Duration::from_secs(60);
const COMPRESS_CHUNK_MAX_MESSAGES: usize = 256;
const DEFAULT_LOCALE: &str = "zh-CN";

const COMPRESS_PROMPT_TEMPLATE: &str = r#"你是一个对话历史压缩器。把接下来提供的「待压缩对话历史」写成一份简洁的摘要，它将取代这段历史，作为已经发生过的事实供后续对话继续使用。
历史中的两位主要参与者：用户 = {{user}}，角色 = {{char}}。

要求：
1. 必须保留：出场人物及其当前处境与状态、已经发生的关键事件与先后顺序、人物关系与态度的变化、尚未兑现的约定与未解决的悬念、以及后续剧情依赖的既定设定。
2. 可以丢弃：寒暄与重复表述、已被推翻或作废的内容、纯氛围性的细节描写。
3. 按时间顺序叙述，使用第三人称，与原文的主要语言保持一致。
4. 只输出摘要正文：不要标题、不要前后缀、不要复述这些要求、不要出现「历史」「摘要」「以上」之类的元话语。
5. 如实转述，不要新增原文中没有的情节或对白，也不要做剧情推进式的续写。
6. 若历史中出现工具调用的结果，只在结论仍然有用时把它作为事实并入，不要保留调用过程本身。
7. 篇幅控制在 {{target_tokens}} 个 token 以内（中文约 {{target_tokens}} 字）。

输出语言：{{locale}}"#;

const FUSION_PROMPT_TEMPLATE: &str = r#"你是一个对话摘要融合器。下面是一段长对话被分块压缩后得到的多段分块摘要（可能互相重复、顺序交错）。
请把它们融合成一份统一的最终摘要，它将取代整段历史，作为已经发生过的事实供后续对话继续使用。

融合要求：
1. 去重合并：同一事件、同一事实只保留一次，保留最完整的表述；先后顺序按时间串起来。
2. 必须保留六要素：进展与已经做出的关键决策；上下文、约束与偏好；待办与明确的下一步；关键数据与引用（数字、名字、条件——原样保留，不要改写）。
3. 分块之间若有冲突，以更晚发生的为准；被推翻的内容丢弃。
4. 按时间顺序叙述，使用第三人称，与原文的主要语言保持一致。
5. 只输出摘要正文：不要标题、不要前后缀、不要复述这些要求、不要出现「分块」「摘要」「以上」之类的元话语。
6. 如实转述，不要新增原文中没有的情节或对白，也不要做剧情推进式的续写。
7. 篇幅控制在 {{target_tokens}} 个 token 以内（中文约 {{target_tokens}} 字）。

输出语言：{{locale}}"#;

pub struct CompressDeps<'a> {
    pub db: &'a MioDb,
    pub llm: &'a LlmClient,
    pub retry: &'a LlmRetryConfig,
    pub events_tx: &'a broadcast::Sender<ServerEvent>,
    pub flow: &'a FlowTelemetryHub,
    pub user_name: &'a str,
}

/// 手动或自动执行一次会话上下文压缩（返回完整 `CompressResponseDto`）。
pub async fn compress_session(
    deps: &CompressDeps<'_>,
    session_id: &str,
    run_id: Option<&str>,
    trigger: CompressTrigger,
) -> Result<CompressResponseDto, String> {
    let sid = session_id.to_string();
    let prep = deps
        .db
        .run_blocking(move |d| {
            let timeline = d.get_timeline(&sid)?;
            let session = d.get_session(&sid)?;
            let global = d.get_global_config().unwrap_or_else(|_| serde_json::json!({}));
            let selection = d.get_selection().unwrap_or_default();
            let models = d.list_models(None)?;
            let providers = d.list_providers()?;
            let char_name = session
                .as_ref()
                .filter(|s| !s.assistant_id.trim().is_empty())
                .and_then(|s| d.get_assistant(&s.assistant_id).ok().flatten())
                .map(|a| a.name)
                .filter(|n| !n.trim().is_empty())
                .unwrap_or_else(|| "助手".to_string());

            let mut eff = global;
            if let (Some(base), Some(ov)) = (
                eff.as_object_mut(),
                session
                    .as_ref()
                    .and_then(|s| s.config.as_ref())
                    .and_then(|c| c.as_object()),
            ) {
                for (k, v) in ov {
                    base.insert(k.clone(), v.clone());
                }
            }

            let chat_model_id = session
                .as_ref()
                .and_then(|s| s.model_id.as_deref())
                .filter(|s| !s.trim().is_empty())
                .or_else(|| {
                    eff.get("chatModelId")
                        .and_then(|v| v.as_str())
                        .filter(|s| !s.trim().is_empty())
                })
                .or_else(|| {
                    (!selection.model_id.trim().is_empty()).then_some(selection.model_id.as_str())
                })
                .map(ToOwned::to_owned);

            let chat_model = chat_model_id
                .as_deref()
                .and_then(|mid| models.iter().find(|m| m.id == mid || m.wire_id == mid))
                .or_else(|| models.iter().find(|m| m.model_type == ModelType::Chat))
                .cloned();

            let compress_model_id = eff
                .get("compressModelId")
                .and_then(|v| v.as_str())
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(ToOwned::to_owned)
                .or_else(|| chat_model.as_ref().map(|m| m.id.clone()))
                .unwrap_or_default();

            let compress_model = models
                .iter()
                .find(|m| m.id == compress_model_id || m.wire_id == compress_model_id)
                .cloned();
            let compress_provider = compress_model
                .as_ref()
                .and_then(|m| providers.iter().find(|p| p.id == m.provider_id).cloned());

            let window_tokens = chat_model
                .as_ref()
                .map(|m| if m.context_tokens > 0 { m.context_tokens } else { 128_000 })
                .unwrap_or(0);
            let cfg = CompressConfig {
                model_id: compress_model
                    .as_ref()
                    .map(|m| m.id.clone())
                    .unwrap_or_default(),
                window_tokens,
                trigger_percent: read_percent(&eff, "compressTriggerPercent", 75),
                keep_percent: read_percent(&eff, "compressKeepPercent", 30),
                ratio: read_ratio(&eff, "compressRatio", 4),
            };
            Ok((
                timeline.messages,
                cfg,
                compress_model,
                compress_provider,
                char_name,
            ))
        })
        .await
        .map_err(|e| e.to_string())?;

    let (messages, cfg, compress_model_opt, compress_provider_opt, char_name) = prep;
    let budget_tokens = CompressionBudget::history_tokens(&messages, "");
    let decision =
        CompressionPlanner::decide(&messages, &cfg, trigger, budget_tokens, &HashSet::new());

    let plan = match decision {
        CompressDecision::Skip(reason) => {
            return Ok(CompressResponseDto {
                outcome: "SKIPPED".to_string(),
                folded_count: 0,
                reason: Some(skip_reason_name(reason).to_string()),
                chain: messages,
                pruned_calls: 0,
                freed_tokens: 0,
            });
        }
        CompressDecision::Compress(p) => p,
    };

    let (Some(model), Some(provider)) = (compress_model_opt, compress_provider_opt) else {
        return Ok(CompressResponseDto {
            outcome: "SKIPPED".to_string(),
            folded_count: 0,
            reason: Some("ModelNotConfigured".to_string()),
            chain: messages,
            pruned_calls: 0,
            freed_tokens: 0,
        });
    };

    let flow_guard = deps.flow.begin_meta(
        flow_modules::PROMPT,
        flow_modules::COMPACTION,
        format!("压缩 {} 条历史消息", plan.folded_messages.len()),
        FlowMeta {
            session_id: Some(session_id),
            run_id,
            from_port: Some(flow_ports::BUS_OUT),
            to_port: Some(flow_ports::COMPACTION_FOLD),
            sub_target: Some(if trigger == CompressTrigger::Auto {
                "auto_compress"
            } else {
                "manual_compress"
            }),
            count: Some(plan.folded_messages.len() as i64),
            ..FlowMeta::default()
        },
    );

    let before_tokens = CompressionBudget::estimate_messages_tokens(&plan.folded_messages);
    let summary_text = match tokio::time::timeout(
        COMPRESS_TIMEOUT,
        execute_llm_compression(deps.llm, deps.retry, &provider, &model, &plan, deps.user_name, &char_name),
    )
    .await
    {
        Ok(Ok(text)) if !text.trim().is_empty() => text.trim().to_string(),
        Ok(Ok(_)) => {
            flow_guard.finish_err(Some("压缩返回空"), "压缩模型没有返回内容");
            return Err("压缩模型没有返回内容".to_string());
        }
        Ok(Err(err)) => {
            flow_guard.finish_err(Some("压缩失败"), &err);
            return Err(err);
        }
        Err(_) => {
            let msg = format!("压缩超时（超过 {} 秒）", COMPRESS_TIMEOUT.as_secs());
            flow_guard.finish_err(Some("压缩超时"), &msg);
            return Err(msg);
        }
    };

    let after_tokens = CompressionBudget::estimate_tokens(&summary_text);
    let freed_tokens = (before_tokens - after_tokens).max(0);
    let folded_count = plan.folded_messages.len() as i32;
    let now = now_epoch_ms();
    let folded_to_anchor = plan.folded_to_id.clone();
    let summary_part = ChatMessagePart::Summary {
        content: summary_text,
        folded_from_id: plan.folded_from_id,
        folded_to_id: plan.folded_to_id,
        created_at: now,
    };

    let sid_save = session_id.to_string();
    let summary_id = Uuid::new_v4().to_string();
    let model_id_used = model.id.clone();
    let saved_msg = deps
        .db
        .run_blocking(move |d| {
            d.insert_summary_after(
                &sid_save,
                &summary_id,
                &summary_part,
                Some(&model_id_used),
                now,
                &folded_to_anchor,
            )
        })
        .await
        .map_err(|e| e.to_string())?;

    let _ = deps.events_tx.send(ServerEvent::Invalidate {
        scope: invalidate_scopes::MESSAGES.to_string(),
        id: Some(session_id.to_string()),
        reply_id: None,
        message: Some(saved_msg),
        versions: None,
    });
    flow_guard.finish_ok(
        Some(&format!("已折叠 {folded_count} 条，释放 ~{freed_tokens} tok")),
        None,
        Some(folded_count as i64),
    );

    let sid_after = session_id.to_string();
    let next_tl = deps
        .db
        .run_blocking(move |d| d.get_timeline(&sid_after))
        .await
        .map_err(|e| e.to_string())?;

    Ok(CompressResponseDto {
        outcome: "COMPRESSED".to_string(),
        folded_count,
        reason: None,
        chain: next_tl.messages,
        pruned_calls: 0,
        freed_tokens,
    })
}

async fn execute_llm_compression(
    llm: &LlmClient,
    retry: &LlmRetryConfig,
    provider: &mio_model::Provider,
    model: &ModelInfo,
    plan: &FoldPlan,
    user_name: &str,
    char_name: &str,
) -> Result<String, String> {
    let chunks = CompressionPlanner::chunks(&plan.folded_messages, COMPRESS_CHUNK_MAX_MESSAGES);
    if chunks.is_empty() {
        return Err("待压缩区间为空".to_string());
    }
    let chunk_target = CompressionPlanner::chunk_target_tokens(chunks.len(), plan.target_tokens);
    let system_prompt = COMPRESS_PROMPT_TEMPLATE
        .replace("{{target_tokens}}", &chunk_target.to_string())
        .replace("{{locale}}", DEFAULT_LOCALE)
        .replace("{{user}}", if user_name.trim().is_empty() { "用户" } else { user_name })
        .replace("{{char}}", char_name);

    let mut chunk_summaries = Vec::with_capacity(chunks.len());
    for chunk in &chunks {
        let transcript = format_chunk_transcript(chunk, user_name, char_name);
        let req = build_summary_request(provider, model, &system_prompt, &transcript);
        let summary = llm
            .collect_text(&req, CancellationToken::new(), retry)
            .await
            .map_err(|e| format!("压缩模型调用失败：{e}"))?;
        let trimmed = summary.trim().to_string();
        if trimmed.is_empty() {
            return Err("压缩分块返回空内容".to_string());
        }
        chunk_summaries.push(trimmed);
    }

    if chunk_summaries.len() == 1 {
        return Ok(chunk_summaries.remove(0));
    }

    let fusion_system = FUSION_PROMPT_TEMPLATE
        .replace("{{target_tokens}}", &plan.target_tokens.max(256).to_string())
        .replace("{{locale}}", DEFAULT_LOCALE);
    let merged_input = chunk_summaries
        .iter()
        .enumerate()
        .map(|(i, s)| format!("【分块 {}】\n{s}", i + 1))
        .collect::<Vec<_>>()
        .join("\n\n");
    let req = build_summary_request(provider, model, &fusion_system, &merged_input);
    llm.collect_text(&req, CancellationToken::new(), retry)
        .await
        .map_err(|e| format!("摘要融合调用失败：{e}"))
}

fn build_summary_request(
    provider: &mio_model::Provider,
    model: &ModelInfo,
    system_prompt: &str,
    user_content: &str,
) -> ChatStreamRequest {
    ChatStreamRequest {
        messages: vec![
            PromptMessage::text("system", system_prompt),
            PromptMessage::text("user", user_content),
        ],
        model_id: model.wire_id.clone(),
        provider: provider.clone(),
        max_tokens: model.max_output_tokens.or(Some(2048)),
        tools: Vec::new(),
        temperature: Some(0.2),
        top_p: None,
        extra_body: None,
        extra_headers: BTreeMap::new(),
        video_input_format: None,
        native_web_search: None,
    }
}

fn format_chunk_transcript(messages: &[ChatMessage], user_name: &str, char_name: &str) -> String {
    let u = if user_name.trim().is_empty() { "用户" } else { user_name };
    let mut lines = Vec::with_capacity(messages.len());
    for msg in messages {
        let speaker = match msg.role {
            ChatRole::User => u,
            ChatRole::Assistant => char_name,
        };
        let mut pieces = Vec::new();
        for part in &msg.parts {
            match part {
                ChatMessagePart::Text { content } | ChatMessagePart::Summary { content, .. } => {
                    if !content.trim().is_empty() {
                        pieces.push(content.trim().to_string());
                    }
                }
                ChatMessagePart::Tool { name, content, .. } if !content.trim().is_empty() => {
                    let snippet: String = content.chars().take(400).collect();
                    pieces.push(format!("[工具 {name}]: {snippet}"));
                }
                _ => {}
            }
        }
        if !pieces.is_empty() {
            lines.push(format!("{speaker}: {}", pieces.join("\n")));
        }
    }
    lines.join("\n\n")
}

fn read_percent(cfg: &serde_json::Value, key: &str, default_val: i32) -> i32 {
    match cfg.get(key) {
        Some(v) if v.is_i64() => v.as_i64().unwrap() as i32,
        Some(v) if v.is_f64() => {
            let f = v.as_f64().unwrap();
            if f > 0.0 && f <= 1.0 {
                (f * 100.0).round() as i32
            } else {
                f.round() as i32
            }
        }
        _ => default_val,
    }
}

fn read_ratio(cfg: &serde_json::Value, key: &str, default_val: i32) -> i32 {
    match cfg.get(key) {
        Some(v) if v.is_i64() => v.as_i64().unwrap() as i32,
        Some(v) if v.is_f64() => {
            let f = v.as_f64().unwrap();
            if f < 2.0 {
                default_val
            } else {
                f.round() as i32
            }
        }
        _ => default_val,
    }
}

fn skip_reason_name(reason: SkipReason) -> &'static str {
    match reason {
        SkipReason::ModelNotConfigured => "ModelNotConfigured",
        SkipReason::WindowNotConfigured => "WindowNotConfigured",
        SkipReason::AutoOff => "AutoOff",
        SkipReason::BelowThreshold => "BelowThreshold",
        SkipReason::NothingToFold => "NothingToFold",
        SkipReason::FoldNotWorthIt => "FoldNotWorthIt",
    }
}
