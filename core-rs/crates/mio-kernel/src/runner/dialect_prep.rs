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
    if profile.server_state_mode != mio_model::ServerStateMode::ChainedIfEligible {
        return None;
    }
    let origin = canonical_provider_origin(&provider.id, &provider.base_url);
    let system_hint = messages
        .iter()
        .filter(|m| m.role == "system" || m.role == "developer")
        .flat_map(|m| m.texts.iter().map(String::as_str))
        .collect::<Vec<_>>()
        .join("\n");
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
}
