//! 真实 LLM 上下文压缩引擎（1:1 对齐 JVM `ContextCompressor.kt` + `TaskDefinitions.kt`）。
//!
//! - 复用 `mio_prompt::CompressionPlanner` 四道门禁与二分分块；
//! - 调用用户配置的压缩模型（缺省回落当前聊天模型）执行分块摘要与多块融合；
//! - 60 秒整体墙钟超时；流式轨迹走 `prompt -> compaction`；失败/跳过透明降级绝不阻断主聊天流。

use crate::context_view_tools::ContextViewStore;
use crate::runner::now_epoch_ms;
use mio_agent::{AgentHookBus, HookEvent};
use mio_db::MioDb;
use mio_llm::{ChatStreamRequest, LlmClient, LlmRetryConfig, PromptMessage};
use mio_model::{
    flow_modules, flow_ports, invalidate_scopes, ChatMessage, ChatMessagePart, ChatRole,
    CompressResponseDto, ModelInfo, ModelType, ServerEvent,
};
use mio_prompt::{
    effective_context_window, CompressConfig, CompressDecision, CompressTrigger, CompressionBudget,
    CompressionPlanner, FoldPlan, SkipReason, COMPRESS_CHUNK_MAX_MESSAGES,
};
use mio_session::{FlowMeta, FlowTelemetryHub};
use std::collections::{BTreeMap, HashSet};
use std::time::Duration;
use tokio::sync::broadcast;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

const COMPRESS_TIMEOUT: Duration = Duration::from_secs(120);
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
    pub context_views: &'a ContextViewStore,
    pub hooks: &'a AgentHookBus,
    pub cancel: CancellationToken,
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
                .and_then(|m| {
                    providers
                        .iter()
                        .find(|p| p.id == m.provider_id && p.enabled)
                        .cloned()
                });

            let window_tokens = chat_model
                .as_ref()
                .map(|m| mio_prompt::resolve_context_window(m.context_tokens))
                .unwrap_or(0);
            let precompact_percent = read_percent(&eff, "compressPrecompactPercent", 50).clamp(0, 90);
            let cfg = CompressConfig {
                model_id: compress_model
                    .as_ref()
                    .map(|m| m.id.clone())
                    .unwrap_or_default(),
                window_tokens,
                trigger_percent: read_percent(&eff, "compressTriggerPercent", 75).clamp(0, 95),
                keep_percent: read_percent(&eff, "compressKeepPercent", 30).clamp(5, 90),
                ratio: read_ratio(&eff, "compressRatio", 4).clamp(2, 100),
            };
            Ok((
                timeline.messages,
                cfg,
                precompact_percent,
                compress_model,
                compress_provider,
                char_name,
            ))
        })
        .await
        .map_err(|e| e.to_string())?;

    let (messages, cfg, precompact_percent, compress_model_opt, compress_provider_opt, char_name) =
        prep;
    let view_state = deps.context_views.get(session_id);
    let pinned_ids: HashSet<String> = view_state.pinned_ids.iter().cloned().collect();
    let projected = deps.context_views.project(session_id, &messages);

    // L2 批量观察遮蔽（对应「预压缩」）：按模型真实上下文窗口（未填默认 162K）× 动态预压缩比例判定，零 LLM 成本
    let mut pruned_calls: i32 = 0;
    let mut precompact_freed: i32 = 0;
    let mut effective_messages = projected;
    let initial_tokens = CompressionBudget::history_tokens(&effective_messages, "");
    let effective_window = effective_context_window(cfg.window_tokens);
    if effective_window > 0
        && precompact_percent > 0
        && (trigger == CompressTrigger::Manual
            || initial_tokens as i64 * 100 >= effective_window as i64 * precompact_percent as i64)
    {
        let (calls, freed) = precompact_prune_tool_outputs(
            deps.context_views,
            session_id,
            &effective_messages,
            &pinned_ids,
        );
        if calls > 0 {
            pruned_calls = calls;
            precompact_freed = freed;
            effective_messages = deps.context_views.project(session_id, &messages);
        }
    }

    let budget_tokens =
        compute_post_precompact_budget(&effective_messages, initial_tokens, precompact_freed);
    let decision = CompressionPlanner::decide(
        &effective_messages,
        &cfg,
        trigger,
        budget_tokens,
        &pinned_ids,
    );

    let plan = match decision {
        CompressDecision::Skip(reason) => {
            return Ok(CompressResponseDto {
                outcome: if pruned_calls > 0 {
                    "PRUNED".to_string()
                } else {
                    "SKIPPED".to_string()
                },
                folded_count: 0,
                reason: Some(skip_reason_name(reason).to_string()),
                chain: messages,
                pruned_calls,
                freed_tokens: precompact_freed,
            });
        }
        CompressDecision::Compress(p) => p,
    };

    if trigger == CompressTrigger::Auto && deps.context_views.is_compaction_breaker_open(session_id) {
        return Ok(CompressResponseDto {
            outcome: if pruned_calls > 0 {
                "PRUNED".to_string()
            } else {
                "SKIPPED".to_string()
            },
            folded_count: 0,
            reason: Some("CircuitOpen".to_string()),
            chain: messages,
            pruned_calls,
            freed_tokens: precompact_freed,
        });
    }

    let (Some(model), Some(provider)) = (compress_model_opt, compress_provider_opt) else {
        return Ok(CompressResponseDto {
            outcome: if pruned_calls > 0 {
                "PRUNED".to_string()
            } else {
                "SKIPPED".to_string()
            },
            folded_count: 0,
            reason: Some("ModelNotConfigured".to_string()),
            chain: messages,
            pruned_calls,
            freed_tokens: precompact_freed,
        });
    };

    deps.hooks
        .emit(HookEvent::CompactBefore {
            session_id: session_id.to_string(),
            estimated_tokens: budget_tokens.max(0) as usize,
        })
        .await;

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
    let llm_cancel = deps.cancel.child_token();
    let summary_text = match tokio::time::timeout(
        COMPRESS_TIMEOUT,
        execute_llm_compression(
            deps.llm,
            deps.retry,
            &provider,
            &model,
            &plan,
            deps.user_name,
            &char_name,
            llm_cancel.clone(),
        ),
    )
    .await
    {
        Ok(Ok(text)) if !text.trim().is_empty() => {
            deps.context_views.record_compaction_success(session_id);
            text.trim().to_string()
        }
        Ok(Ok(_)) => {
            if trigger == CompressTrigger::Auto {
                deps.context_views.record_compaction_failure(session_id);
            }
            flow_guard.finish_err(Some("压缩返回空"), "压缩模型没有返回内容");
            return Err("压缩模型没有返回内容".to_string());
        }
        Ok(Err(err)) => {
            if trigger == CompressTrigger::Auto {
                deps.context_views.record_compaction_failure(session_id);
            }
            flow_guard.finish_err(Some("压缩失败"), &err);
            return Err(err);
        }
        Err(_) => {
            llm_cancel.cancel();
            if trigger == CompressTrigger::Auto {
                deps.context_views.record_compaction_failure(session_id);
            }
            let msg = format!("压缩超时（超过 {} 秒）", COMPRESS_TIMEOUT.as_secs());
            flow_guard.finish_err(Some("压缩超时"), &msg);
            return Err(msg);
        }
    };

    let after_tokens = CompressionBudget::estimate_tokens(&summary_text);
    let freed_tokens = (before_tokens - after_tokens).max(0) + precompact_freed;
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
        pruned_calls,
        freed_tokens,
    })
}

/// L2 遮蔽后扣减真实释放量：防止 `history_tokens` 继续沿用遮蔽前旧锚点 `usage.prompt_tokens`，
/// 导致 L2 刚释放完空间却仍被误判跨过 L3 触顶线。
fn compute_post_precompact_budget(
    effective_messages: &[ChatMessage],
    initial_tokens: i32,
    precompact_freed: i32,
) -> i32 {
    let raw_budget = CompressionBudget::history_tokens(effective_messages, "");
    if precompact_freed <= 0 {
        return raw_budget;
    }
    let window_est = CompressionBudget::window_estimate_tokens(effective_messages, "");
    raw_budget
        .min(initial_tokens.saturating_sub(precompact_freed))
        .max(window_est)
}

/// 预压缩裁剪早期消息里超长（>2000 字符）的工具输出，保护最近 8 条与 pinned 消息。
fn precompact_prune_tool_outputs(
    context_views: &ContextViewStore,
    session_id: &str,
    messages: &[ChatMessage],
    pinned_ids: &HashSet<String>,
) -> (i32, i32) {
    const KEEP_TAIL_MESSAGES: usize = 8;
    const MIN_PRUNE_CHARS: usize = 2_000;
    const HEAD_KEEP_CHARS: usize = 320;
    if messages.len() <= KEEP_TAIL_MESSAGES {
        return (0, 0);
    }
    let prune_end = messages.len() - KEEP_TAIL_MESSAGES;
    let mut updates: Vec<(String, String)> = Vec::new();
    let mut freed_tokens: i32 = 0;

    for msg in &messages[..prune_end] {
        if pinned_ids.contains(&msg.id) {
            continue;
        }
        for (pidx, part) in msg.parts.iter().enumerate() {
            if let ChatMessagePart::Tool { name, content, .. } = part {
                let char_len = content.chars().count();
                if char_len <= MIN_PRUNE_CHARS {
                    continue;
                }
                let head: String = content.chars().take(HEAD_KEEP_CHARS).collect();
                let pruned = format!(
                    "{head}\n...[预压缩已裁剪工具 `{name}` 原输出 {char_len} 字符]"
                );
                let before_tok = CompressionBudget::estimate_tokens(content);
                let after_tok = CompressionBudget::estimate_tokens(&pruned);
                freed_tokens += (before_tok - after_tok).max(0);
                updates.push((format!("{}:{pidx}", msg.id), pruned));
            }
        }
    }
    if updates.is_empty() {
        return (0, 0);
    }
    let count = updates.len() as i32;
    context_views.update(session_id, |state| {
        for (k, v) in updates {
            state.pruned_tool_outputs.insert(k, v);
        }
    });
    (count, freed_tokens)
}

#[allow(clippy::too_many_arguments)]
async fn execute_llm_compression(
    llm: &LlmClient,
    retry: &LlmRetryConfig,
    provider: &mio_model::Provider,
    model: &ModelInfo,
    plan: &FoldPlan,
    user_name: &str,
    char_name: &str,
    cancel: CancellationToken,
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
            .collect_text(&req, cancel.clone(), retry)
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
    llm.collect_text(&req, cancel, retry)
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
        temperature: model.temperature,
        top_p: model.top_p,
        extra_body: None,
        extra_headers: BTreeMap::new(),
        video_input_format: None,
        native_web_search: None,
        disable_tool_calls: false,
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

/// 同模型 KV-Cache 复用步内压缩：保留原前缀消息与完整 `tools` 定义不变，仅在末尾追加摘要指令并设 `disable_tool_calls: true`
/// （命中上游 Prompt Cache），返回 `[system前缀..., 摘要消息, 最近尾部消息...]`。
#[allow(clippy::too_many_arguments)]
pub async fn compress_inline_with_prefix(
    llm: &LlmClient,
    retry: &LlmRetryConfig,
    provider: &mio_model::Provider,
    model: &ModelInfo,
    tools: &[mio_llm::ToolDefinition],
    messages: &[PromptMessage],
    media_resolver: Option<&crate::media_resolve::MediaResolver>,
    cancel: CancellationToken,
) -> Result<Option<Vec<PromptMessage>>, String> {
    let sys_end = messages
        .iter()
        .take_while(|m| m.role == "system" || m.role == "developer")
        .count();
    let keep_tail = 4usize;
    if messages.len() <= sys_end + keep_tail + 2 {
        return Ok(None);
    }
    let tail_start = messages.len().saturating_sub(keep_tail);
    let mut prompt = if let Some(resolver) = media_resolver {
        resolver
            .prepare_outgoing_messages(messages, &model.input_modalities)
            .await
    } else {
        messages.to_vec()
    };
    prompt.push(PromptMessage::text(
        "user",
        "上下文已接近上限。请立刻将本轮到目前为止的早期进展、关键决策、约束、已完成修改、文件路径、未解问题与下一步计划压缩为一份精炼摘要（保留所有精确路径/标识符/报错，不调用任何工具，直接输出正文）。",
    ));
    let req = ChatStreamRequest {
        messages: prompt,
        model_id: model.wire_id.clone(),
        provider: provider.clone(),
        max_tokens: Some(1536),
        tools: tools.to_vec(),
        temperature: Some(0.1),
        top_p: None,
        extra_body: None,
        extra_headers: BTreeMap::new(),
        video_input_format: None,
        native_web_search: None,
        disable_tool_calls: true,
    };
    let summary = tokio::time::timeout(
        Duration::from_secs(60),
        llm.collect_text(&req, cancel, retry),
    )
    .await
    .map_err(|_| "步内 KV 复用压缩超时".to_string())?
    .map_err(|e| e.to_string())?;
    let clean = summary.trim();
    if clean.is_empty() {
        return Ok(None);
    }
    let mut compacted = Vec::with_capacity(sys_end + 1 + keep_tail);
    compacted.extend_from_slice(&messages[..sys_end]);
    compacted.push(PromptMessage::text(
        "user",
        format!("[先前轮次上下文压缩摘要]\n{clean}"),
    ));
    compacted.extend_from_slice(&messages[tail_start..]);
    Ok(Some(compacted))
}

#[cfg(test)]
mod tests {
    use super::*;
    use mio_model::{ChatMessage, ChatMessagePart, ChatRole};

    fn make_msg(id: &str, role: ChatRole, parts: Vec<ChatMessagePart>, prompt_tokens: Option<i64>) -> ChatMessage {
        ChatMessage {
            id: id.into(),
            role,
            parts,
            created_at: 1,
            finished_at: Some(2),
            usage: prompt_tokens.map(|pt| serde_json::json!({ "promptTokens": pt })),
            last_usage: None,
            stats: None,
            model_id: None,
            source: "user".into(),
            receipt_placement: None,
            slot_id: Some(id.into()),
            slot_order: 0,
            version_index: 0,
            is_selected: true,
        }
    }

    #[test]
    fn post_precompact_budget_deducts_l2_freed_tokens_from_stale_usage_anchor() {
        let views = ContextViewStore::default();
        let big_out = "x".repeat(40_000); // ~10,000 tokens
        let mut msgs = Vec::new();
        msgs.push(make_msg("m0", ChatRole::User, vec![ChatMessagePart::Text { content: "run".into() }], None));
        msgs.push(make_msg(
            "m1",
            ChatRole::Assistant,
            vec![ChatMessagePart::Tool {
                tool_call_id: Some("c1".into()),
                name: "workenv_read".into(),
                arguments: "{}".into(),
                content: big_out,
                running: false,
            }],
            None,
        ));
        // 后续 9 条普通短消息，最后一条带遮蔽前旧 usage 锚点 80_000 tokens（超过 100k 窗口 75% 线）
        for i in 2..=10 {
            let role = if i % 2 == 0 { ChatRole::User } else { ChatRole::Assistant };
            let anchor = (i == 10).then_some(80_000);
            msgs.push(make_msg(
                &format!("m{i}"),
                role,
                vec![ChatMessagePart::Text { content: "ok".into() }],
                anchor,
            ));
        }
        let initial = CompressionBudget::history_tokens(&msgs, "");
        assert!(initial >= 80_000);

        let (calls, freed) = precompact_prune_tool_outputs(&views, "s1", &msgs, &HashSet::new());
        assert_eq!(calls, 1);
        assert!(freed > 9_000, "freed={freed}");

        let projected = views.project("s1", &msgs);
        // 修正前直接调 history_tokens 仍停留在旧锚点 80_000；修正后必须扣减 L2 释放量降到 75_000 线以下
        let budget = compute_post_precompact_budget(&projected, initial, freed);
        assert!(budget < 75_000, "expected budget < 75000 after L2 masking, got {budget}");

        let cfg = CompressConfig {
            model_id: "m".into(),
            window_tokens: 100_000,
            trigger_percent: 75,
            keep_percent: 30,
            ratio: 4,
        };
        assert!(matches!(
            CompressionPlanner::decide(&projected, &cfg, CompressTrigger::Auto, budget, &HashSet::new()),
            CompressDecision::Skip(SkipReason::BelowThreshold)
        ));
    }

    #[test]
    fn precompact_protects_recent_8_messages_from_masking() {
        let views = ContextViewStore::default();
        let big = "a".repeat(5_000);
        let msgs: Vec<ChatMessage> = (0..8)
            .map(|i| {
                make_msg(
                    &format!("m{i}"),
                    ChatRole::Assistant,
                    vec![ChatMessagePart::Tool {
                        tool_call_id: Some(format!("c{i}")),
                        name: "workenv_read".into(),
                        arguments: "{}".into(),
                        content: big.clone(),
                        running: false,
                    }],
                    None,
                )
            })
            .collect();
        let (calls, freed) = precompact_prune_tool_outputs(&views, "s2", &msgs, &HashSet::new());
        assert_eq!(calls, 0);
        assert_eq!(freed, 0);
    }
}
