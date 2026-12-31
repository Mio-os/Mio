//! 协议方言预处理、精确来源上下文构造与服务端状态链窄错误回退守卫（从 `runner/{mod,stream}.rs` 抽离）。

use mio_llm::{PromptMessage, ServerStateResume, ToolDefinition};
use mio_model::{
    canonical_provider_origin, ChatMessage, DialectProfile, ModelInfo, Provider, ProviderType,
    ThinkingWireMode,
};
use mio_prompt::{
    compute_ancestor_hash, has_unsigned_claude_tool_history, resolve_server_state_resume,
    HistoryReplayContext,
};

/// 构造当前目标模型/提供商的精确来源回放上下文。
pub(super) fn build_replay_context(
    provider: &Provider,
    model: &ModelInfo,
    has_tools: bool,
) -> HistoryReplayContext {
    let origin = canonical_provider_origin(&provider.id, &provider.base_url);
    HistoryReplayContext::for_target(
        provider.provider_type,
        origin,
        model.wire_id.clone(),
        has_tools,
        provider.thinking_passback,
    )
}

/// 解析本步最终生效的 `DialectProfile` 并应用跨历史安全护栏：
/// - Claude 历史中存在未签名 `tool_use` 段时，自动把本步思考模式降级为 `Omit`（防 400）。
pub(super) fn resolve_guarded_profile(
    provider: &Provider,
    model: &ModelInfo,
    messages: &[PromptMessage],
) -> DialectProfile {
    let mut profile = DialectProfile::resolve(provider, &model.capability_config);
    if provider.provider_type == ProviderType::Claude
        && !matches!(
            profile.thinking_wire_mode,
            ThinkingWireMode::Omit | ThinkingWireMode::ExplicitDisabled
        )
        && has_unsigned_claude_tool_history(messages)
    {
        tracing::warn!(
            model_id = %model.wire_id,
            "检测到历史存在未签名 Claude tool_use 段，自动为本步降级省略 thinking 以防 400"
        );
        profile.thinking_wire_mode = ThinkingWireMode::Omit;
    }
    profile
}

/// 仅在回合首步（`AgentLoop` 1-indexed `step == 1`）且未显式禁用无状态回退时才尝试衔接持久化服务端状态链；
/// 步间工具循环（`step >= 2`）的中间助手段尚未持久化锚点，一律发全量上下文。
pub(super) fn should_attempt_server_state_resume(disable_server_state: bool, step: u32) -> bool {
    !disable_server_state && step <= 1
}

fn collect_system_hint(messages: &[PromptMessage]) -> String {
    messages
        .iter()
        .filter(|m| m.role == "system" || m.role == "developer")
        .flat_map(|m| m.texts.iter().map(String::as_str))
        .collect::<Vec<_>>()
        .join("\n")
}

/// 在单步流式推理完成后计算截至本条助手回复（`[outgoing..., assistant_msg]`）的确定性前缀指纹，
/// 供落盘 `server_state_anchor` 写入 `ancestorHash` 并与下一回合 `try_resolve_server_state` 精确对齐。
pub(super) fn compute_completed_prefix_hash(
    outgoing_messages: &[PromptMessage],
    assistant_msg: &PromptMessage,
    tools: &[ToolDefinition],
) -> String {
    let mut completed = Vec::with_capacity(outgoing_messages.len() + 1);
    completed.extend_from_slice(outgoing_messages);
    completed.push(assistant_msg.clone());
    let system_hint = collect_system_hint(&completed);
    compute_ancestor_hash(&completed, tools, &system_hint)
}

/// 尝试为支持服务端状态链且显式开启 `server_state_mode` 的协议解析 `ServerStateResume` 锚点。
pub(super) fn try_resolve_server_state(
    profile: &DialectProfile,
    provider: &Provider,
    model: &ModelInfo,
    chain: &[ChatMessage],
    messages: &[PromptMessage],
    tools: &[ToolDefinition],
    now_ms: i64,
) -> Option<ServerStateResume> {
    if !profile.supports_server_state
        || profile.server_state_mode != mio_model::ServerStateMode::ChainedIfEligible
    {
        return None;
    }
    let origin = canonical_provider_origin(&provider.id, &provider.base_url);
    let system_hint = collect_system_hint(messages);
    let prefix_end = messages
        .iter()
        .rposition(|m| m.role == "assistant")
        .map(|i| i + 1)
        .unwrap_or(0);
    let ancestor_hash = compute_ancestor_hash(&messages[..prefix_end], tools, &system_hint);
    resolve_server_state_resume(
        chain,
        provider.provider_type,
        &origin,
        &model.wire_id,
        now_ms,
        &ancestor_hash,
    )
}

/// 窄错误判定：仅当错误明确指向 `previous_response_id` / `previous_interaction_id` 已失效/被逐出/不存在（400/404）
/// 时才允许 1-shot 无状态全量回退；任意其他 400（参数错误、鉴权、风控、schema 错）严禁回退！
pub(super) fn is_server_state_eviction_error(err: &str) -> bool {
    let low = err.to_ascii_lowercase();
    let mentions_prev_id = low.contains("previous_response_id")
        || low.contains("previous_interaction_id")
        || low.contains("previous response")
        || low.contains("previous interaction");
    let mentions_eviction = low.contains("not found")
        || low.contains("expired")
        || low.contains("evicted")
        || low.contains("does not exist")
        || low.contains("no such")
        || low.contains("invalid_previous_response_id");
    mentions_prev_id && mentions_eviction
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn server_state_eviction_matcher_is_strictly_narrow() {
        assert!(is_server_state_eviction_error(
            "HTTP 404: previous_response_id 'resp_123' not found"
        ));
        assert!(is_server_state_eviction_error(
            "HTTP 400: previous_interaction_id expired or does not exist"
        ));
        // 反例：普通 400 / schema 错 / 429 严禁触发无状态回退
        assert!(!is_server_state_eviction_error(
            "HTTP 400: invalid parameter temperature"
        ));
        assert!(!is_server_state_eviction_error(
            "HTTP 404: model gpt-99 not found"
        ));
        assert!(!is_server_state_eviction_error(
            "HTTP 429: rate limit exceeded"
        ));
    }

    #[test]
    fn server_state_resume_gate_allows_first_step_1_and_roundtrips_stamped_anchor() {
        use mio_agent::RoundStreamApplier;
        use mio_llm::{ChatStreamEvent, NativeBlock};
        use mio_model::{ChatMessagePart, ChatRole, ServerStateMode};

        // 1. AgentLoop 传入的 step 是 1-indexed：首步 step == 1 必须允许尝试续传，step >= 2 或禁用标志必须跳过
        assert!(should_attempt_server_state_resume(false, 1));
        assert!(!should_attempt_server_state_resume(true, 1));
        assert!(!should_attempt_server_state_resume(false, 2));

        // 2. 端到端两轮闭环：Turn 1 收到未带 hash/ts 的原始 server_state_anchor 后经 stamp_latest_server_state_anchor 补齐，
        //    Turn 2（step == 1）精确命中 previous_id；若 Turn 1 回复正文被用户编辑，则自动失配回落 None。
        let provider = Provider {
            id: "p_resp".into(),
            name: "Responses".into(),
            provider_type: ProviderType::OpenAIResponses,
            base_url: "https://api.openai.com/v1".into(),
            ..Default::default()
        };
        let model = ModelInfo {
            id: "m_resp".into(),
            wire_id: "gpt-5".into(),
            name: "GPT-5".into(),
            provider_id: "p_resp".into(),
            provider_name: "Responses".into(),
            model_type: mio_model::ModelType::Chat,
            input_modalities: Default::default(),
            output_modalities: Default::default(),
            context_tokens: 128_000,
            temperature: None,
            top_p: None,
            thinking: None,
            capability_config: String::new(),
            max_output_tokens: None,
        };
        let mut profile = DialectProfile::default_for(ProviderType::OpenAIResponses);
        profile.server_state_mode = ServerStateMode::ChainedIfEligible;
        let origin = canonical_provider_origin(&provider.id, &provider.base_url);

        let turn1_outgoing = vec![
            PromptMessage::text("system", "You are Mio."),
            PromptMessage::text("user", "hello"),
        ];
        let mut applier = RoundStreamApplier::new(Vec::new());
        applier.set_origin(ProviderType::OpenAIResponses, origin, &model.wire_id);
        applier.begin_step();
        applier.apply(ChatStreamEvent::TextDelta("Hi there!".into())).unwrap();
        let mut raw_anchor = serde_json::Map::new();
        raw_anchor.insert("kind".into(), serde_json::json!("server_state_anchor"));
        raw_anchor.insert("remoteId".into(), serde_json::json!("resp_turn1_live"));
        applier
            .apply(ChatStreamEvent::NativeBlockReceived(NativeBlock {
                protocol: ProviderType::OpenAIResponses,
                payload: raw_anchor,
            }))
            .unwrap();
        applier.apply(ChatStreamEvent::done()).unwrap();

        let assistant_msg = applier.build_step_assistant_message(Vec::new(), true);
        let t1_ms = 1_700_000_000_000i64;
        let hash = compute_completed_prefix_hash(&turn1_outgoing, &assistant_msg, &[]);
        assert!(applier.stamp_latest_server_state_anchor(t1_ms, &hash));

        let make_msg = |id: &str, role: ChatRole, parts: Vec<ChatMessagePart>| ChatMessage {
            id: id.into(),
            role,
            parts,
            slot_id: Some(id.into()),
            slot_order: 0,
            version_index: 0,
            is_selected: true,
            model_id: None,
            source: "user".into(),
            created_at: t1_ms,
            finished_at: Some(t1_ms),
            usage: None,
            last_usage: None,
            stats: None,
            receipt_placement: None,
        };
        let persisted_parts = applier.snapshot_parts_for_persist();
        let persisted_chain = vec![
            make_msg(
                "u1",
                ChatRole::User,
                vec![ChatMessagePart::Text { content: "hello".into() }],
            ),
            make_msg("a1", ChatRole::Assistant, persisted_parts),
        ];

        let turn2_outgoing = vec![
            PromptMessage::text("system", "You are Mio."),
            PromptMessage::text("user", "hello"),
            PromptMessage::text("assistant", "Hi there!"),
            PromptMessage::text("user", "follow up"),
        ];
        let resumed = try_resolve_server_state(
            &profile,
            &provider,
            &model,
            &persisted_chain,
            &turn2_outgoing,
            &[],
            t1_ms + 5_000,
        )
        .expect("Turn 2 must resume Turn 1 server_state_anchor");
        assert_eq!(resumed.previous_id, "resp_turn1_live");

        // 反例：若 Turn 1 助手回复被用户编辑改写，ancestorHash 必须失效（返回 None，自动回落全量无状态）
        let edited_turn2 = vec![
            PromptMessage::text("system", "You are Mio."),
            PromptMessage::text("user", "hello"),
            PromptMessage::text("assistant", "Edited reply!"),
            PromptMessage::text("user", "follow up"),
        ];
        assert!(try_resolve_server_state(
            &profile,
            &provider,
            &model,
            &persisted_chain,
            &edited_turn2,
            &[],
            t1_ms + 5_000,
        )
        .is_none());
    }
}
