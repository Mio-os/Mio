//! 协议方言内置 Preset、存储态前向容错解析与 HTTP 写入边界严格校验。
//!
//! 本模块为 crate 私有子模块，所有对外 API 均经 `crate::dialect` 统一重导出；
//! 私有 `StrictProtocolDialectPatch` 绝不标记 `pub`，确保对 TS 单源代码生成器完全不可见。

use crate::dialect::{
    AuthStyle, ClaudeWebSearchVersion, MaxTokensField, PromptCacheRetention, PromptCacheTtl,
    ProtocolDialectPatch, ReasoningSummaryMode, ServerStateMode, StreamTransportKind,
    SystemRoleMode, ThinkingDisplayMode, ThinkingSummariesMode, ThinkingWireMode, TruncationMode,
    KNOWN_DIALECT_PATCH_KEYS,
};
use serde::{Deserialize, Serialize};
use serde_json::Value;

/// 内置声明式方言 Preset 标识表（与 `builtin_dialect_preset` 1:1 对齐）。
pub const BUILTIN_DIALECT_PRESET_IDS: &[&str] = &[
    "openai_chat_default",
    "openai_chat_legacy_compat",
    "openai_chat_modern",
    "deepseek_chat",
    "openai_responses_default",
    "gemini_generate_default",
    "gemini_interactions_ga",
    "gemini_interactions_beta",
    "claude_2023_06",
    "claude_2026_10",
    "claude_bedrock_proxy",
];

/// `ThinkingWireMode` 的严格校验镜像（模块私有，不进入 TS 代码生成）。
/// 无字段变体均使用空结构体变体 `{}`，规避 serde internally-tagged unit variant 忽略 `deny_unknown_fields`
/// 的特性，确保 `{"mode":"omit","bogus":true}` 等嵌套幻觉字段被 100% 拒绝。
#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(deny_unknown_fields, tag = "mode", rename_all = "snake_case")]
enum StrictThinkingWireMode {
    Omit {},
    ExplicitDisabled {},
    LegacyBudget {},
    Adaptive { display: ThinkingDisplayMode },
    Level {},
    OpenAiEffort {},
    DeepSeekReasoningContent {},
}

impl From<StrictThinkingWireMode> for ThinkingWireMode {
    fn from(mode: StrictThinkingWireMode) -> Self {
        match mode {
            StrictThinkingWireMode::Omit {} => Self::Omit,
            StrictThinkingWireMode::ExplicitDisabled {} => Self::ExplicitDisabled,
            StrictThinkingWireMode::LegacyBudget {} => Self::LegacyBudget,
            StrictThinkingWireMode::Adaptive { display } => Self::Adaptive { display },
            StrictThinkingWireMode::Level {} => Self::Level,
            StrictThinkingWireMode::OpenAiEffort {} => Self::OpenAiEffort,
            StrictThinkingWireMode::DeepSeekReasoningContent {} => Self::DeepSeekReasoningContent,
        }
    }
}

/// HTTP 写入边界专用严格校验 DTO（模块私有，不进入 TS 代码生成）。
#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq, Eq)]
#[serde(deny_unknown_fields, rename_all = "camelCase")]
struct StrictProtocolDialectPatch {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    schema_version: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    preset_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    max_tokens_field: Option<MaxTokensField>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    system_role_mode: Option<SystemRoleMode>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    auth_style: Option<AuthStyle>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    thinking_wire_mode: Option<StrictThinkingWireMode>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    include_encrypted_reasoning: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    thinking_summaries: Option<ThinkingSummariesMode>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    thinking_budget_tokens: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    fallback_max_tokens: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    send_stream_options: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    prompt_cache_ttl: Option<PromptCacheTtl>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    prompt_cache_block_fallback: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    prompt_cache_retention: Option<PromptCacheRetention>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    prompt_cache_key: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    truncation_mode: Option<TruncationMode>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    server_state_mode: Option<ServerStateMode>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    supports_server_state: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    server_state_max_age_days: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    reasoning_summary: Option<ReasoningSummaryMode>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    anthropic_version: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    strict_claude_2026_10: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    claude_web_search_version: Option<ClaudeWebSearchVersion>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    enable_server_compaction: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    enable_url_context: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    enable_code_execution: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    transport: Option<StreamTransportKind>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    retryable_http_statuses: Option<Vec<u16>>,
}

impl From<StrictProtocolDialectPatch> for ProtocolDialectPatch {
    fn from(s: StrictProtocolDialectPatch) -> Self {
        Self {
            schema_version: s.schema_version,
            preset_id: s.preset_id,
            max_tokens_field: s.max_tokens_field,
            system_role_mode: s.system_role_mode,
            auth_style: s.auth_style,
            thinking_wire_mode: s.thinking_wire_mode.map(Into::into),
            include_encrypted_reasoning: s.include_encrypted_reasoning,
            thinking_summaries: s.thinking_summaries,
            thinking_budget_tokens: s.thinking_budget_tokens,
            fallback_max_tokens: s.fallback_max_tokens,
            send_stream_options: s.send_stream_options,
            prompt_cache_ttl: s.prompt_cache_ttl,
            prompt_cache_block_fallback: s.prompt_cache_block_fallback,
            prompt_cache_retention: s.prompt_cache_retention,
            prompt_cache_key: s.prompt_cache_key,
            truncation_mode: s.truncation_mode,
            server_state_mode: s.server_state_mode,
            supports_server_state: s.supports_server_state,
            server_state_max_age_days: s.server_state_max_age_days,
            reasoning_summary: s.reasoning_summary,
            anthropic_version: s.anthropic_version,
            strict_claude_2026_10: s.strict_claude_2026_10,
            claude_web_search_version: s.claude_web_search_version,
            enable_server_compaction: s.enable_server_compaction,
            enable_url_context: s.enable_url_context,
            enable_code_execution: s.enable_code_execution,
            transport: s.transport,
            retryable_http_statuses: s.retryable_http_statuses,
        }
    }
}

/// 按标识返回内置方言 Preset；未知标识返回 `None`。
pub fn builtin_dialect_preset(preset_id: &str) -> Option<ProtocolDialectPatch> {
    let p = match preset_id {
        "openai_chat_default" => ProtocolDialectPatch {
            preset_id: Some("openai_chat_default".to_string()),
            max_tokens_field: Some(MaxTokensField::MaxTokens),
            system_role_mode: Some(SystemRoleMode::System),
            auth_style: Some(AuthStyle::Bearer),
            send_stream_options: Some(true),
            transport: Some(StreamTransportKind::HttpSse),
            ..Default::default()
        },
        "openai_chat_legacy_compat" => ProtocolDialectPatch {
            preset_id: Some("openai_chat_legacy_compat".to_string()),
            max_tokens_field: Some(MaxTokensField::MaxTokens),
            system_role_mode: Some(SystemRoleMode::System),
            auth_style: Some(AuthStyle::Bearer),
            thinking_wire_mode: Some(ThinkingWireMode::Omit),
            send_stream_options: Some(false),
            transport: Some(StreamTransportKind::HttpSse),
            ..Default::default()
        },
        "openai_chat_modern" => ProtocolDialectPatch {
            preset_id: Some("openai_chat_modern".to_string()),
            max_tokens_field: Some(MaxTokensField::MaxCompletionTokens),
            system_role_mode: Some(SystemRoleMode::Developer),
            auth_style: Some(AuthStyle::Bearer),
            thinking_wire_mode: Some(ThinkingWireMode::OpenAiEffort),
            send_stream_options: Some(true),
            transport: Some(StreamTransportKind::HttpSse),
            ..Default::default()
        },
        "deepseek_chat" => ProtocolDialectPatch {
            preset_id: Some("deepseek_chat".to_string()),
            max_tokens_field: Some(MaxTokensField::MaxTokens),
            system_role_mode: Some(SystemRoleMode::System),
            auth_style: Some(AuthStyle::Bearer),
            thinking_wire_mode: Some(ThinkingWireMode::DeepSeekReasoningContent),
            send_stream_options: Some(true),
            transport: Some(StreamTransportKind::HttpSse),
            ..Default::default()
        },
        "openai_responses_default" => ProtocolDialectPatch {
            preset_id: Some("openai_responses_default".to_string()),
            max_tokens_field: Some(MaxTokensField::MaxOutputTokens),
            system_role_mode: Some(SystemRoleMode::Developer),
            auth_style: Some(AuthStyle::Bearer),
            thinking_wire_mode: Some(ThinkingWireMode::OpenAiEffort),
            include_encrypted_reasoning: Some(true),
            prompt_cache_retention: Some(PromptCacheRetention::Default),
            truncation_mode: Some(TruncationMode::Disabled),
            server_state_mode: Some(ServerStateMode::Stateless),
            supports_server_state: Some(true),
            server_state_max_age_days: Some(29),
            transport: Some(StreamTransportKind::HttpSse),
            ..Default::default()
        },
        "gemini_generate_default" => ProtocolDialectPatch {
            preset_id: Some("gemini_generate_default".to_string()),
            max_tokens_field: Some(MaxTokensField::MaxOutputTokens),
            system_role_mode: Some(SystemRoleMode::SystemInstruction),
            auth_style: Some(AuthStyle::GoogApiKey),
            thinking_wire_mode: Some(ThinkingWireMode::Omit),
            thinking_summaries: Some(ThinkingSummariesMode::Auto),
            transport: Some(StreamTransportKind::HttpSse),
            ..Default::default()
        },
        "gemini_interactions_ga" => ProtocolDialectPatch {
            preset_id: Some("gemini_interactions_ga".to_string()),
            max_tokens_field: Some(MaxTokensField::MaxOutputTokens),
            system_role_mode: Some(SystemRoleMode::InteractionsSystemInput),
            auth_style: Some(AuthStyle::GoogApiKey),
            thinking_wire_mode: Some(ThinkingWireMode::Omit),
            thinking_summaries: Some(ThinkingSummariesMode::Auto),
            server_state_mode: Some(ServerStateMode::Stateless),
            supports_server_state: Some(true),
            server_state_max_age_days: Some(6),
            transport: Some(StreamTransportKind::HttpSseResumable),
            ..Default::default()
        },
        "gemini_interactions_beta" => ProtocolDialectPatch {
            preset_id: Some("gemini_interactions_beta".to_string()),
            max_tokens_field: Some(MaxTokensField::MaxOutputTokens),
            system_role_mode: Some(SystemRoleMode::SystemInstruction),
            auth_style: Some(AuthStyle::GoogApiKey),
            thinking_wire_mode: Some(ThinkingWireMode::Omit),
            thinking_summaries: Some(ThinkingSummariesMode::Auto),
            server_state_mode: Some(ServerStateMode::Stateless),
            supports_server_state: Some(true),
            server_state_max_age_days: Some(6),
            transport: Some(StreamTransportKind::HttpSseResumable),
            ..Default::default()
        },
        "claude_2023_06" => ProtocolDialectPatch {
            preset_id: Some("claude_2023_06".to_string()),
            max_tokens_field: Some(MaxTokensField::MaxTokens),
            system_role_mode: Some(SystemRoleMode::TopLevelSystem),
            auth_style: Some(AuthStyle::XApiKey),
            prompt_cache_ttl: Some(PromptCacheTtl::Ephemeral5m),
            prompt_cache_block_fallback: Some(false),
            anthropic_version: Some("2023-06-01".to_string()),
            strict_claude_2026_10: Some(false),
            claude_web_search_version: Some(ClaudeWebSearchVersion::WebSearch20250305),
            transport: Some(StreamTransportKind::HttpSse),
            ..Default::default()
        },
        "claude_2026_10" => ProtocolDialectPatch {
            preset_id: Some("claude_2026_10".to_string()),
            max_tokens_field: Some(MaxTokensField::MaxTokens),
            system_role_mode: Some(SystemRoleMode::TopLevelSystem),
            auth_style: Some(AuthStyle::XApiKey),
            thinking_wire_mode: Some(ThinkingWireMode::Adaptive {
                display: ThinkingDisplayMode::Summarized,
            }),
            prompt_cache_ttl: Some(PromptCacheTtl::Ephemeral5m),
            prompt_cache_block_fallback: Some(false),
            anthropic_version: Some("2026-10-21".to_string()),
            strict_claude_2026_10: Some(true),
            claude_web_search_version: Some(ClaudeWebSearchVersion::WebSearch20260318),
            transport: Some(StreamTransportKind::HttpSse),
            ..Default::default()
        },
        "claude_bedrock_proxy" => ProtocolDialectPatch {
            preset_id: Some("claude_bedrock_proxy".to_string()),
            max_tokens_field: Some(MaxTokensField::MaxTokens),
            system_role_mode: Some(SystemRoleMode::TopLevelSystem),
            auth_style: Some(AuthStyle::XApiKey),
            prompt_cache_ttl: Some(PromptCacheTtl::Ephemeral5m),
            prompt_cache_block_fallback: Some(true),
            anthropic_version: Some("2023-06-01".to_string()),
            strict_claude_2026_10: Some(false),
            claude_web_search_version: Some(ClaudeWebSearchVersion::WebSearch20250305),
            transport: Some(StreamTransportKind::HttpSse),
            ..Default::default()
        },
        _ => return None,
    };
    Some(p)
}

fn sanitize_stored_patch(patch: &mut ProtocolDialectPatch) {
    patch.schema_version = patch.schema_version.filter(|&v| v > 0);
    patch.thinking_budget_tokens = patch.thinking_budget_tokens.filter(|&v| v > 0);
    patch.fallback_max_tokens = patch.fallback_max_tokens.filter(|&v| v > 0);
    patch.server_state_max_age_days = patch.server_state_max_age_days.filter(|&v| v > 0);
    if let Some(statuses) = &mut patch.retryable_http_statuses {
        statuses.retain(|code| (100..=599).contains(code));
        if statuses.is_empty() {
            patch.retryable_http_statuses = None;
        }
    }
}

struct StoredPatchParseOutcome {
    patch: ProtocolDialectPatch,
    unknown_keys: Vec<String>,
    invalid_known_keys: Vec<String>,
}

fn log_stored_patch_warnings(outcome: &StoredPatchParseOutcome) {
    for key in &outcome.unknown_keys {
        tracing::warn!("protocol_config 存在未识别的未来字段，前向容错跳过: {key}");
    }
    for key in &outcome.invalid_known_keys {
        tracing::warn!(
            "protocol_config 已知字段 {key} 值无法解析（可能来自更高版本枚举），已前向容错跳过"
        );
    }
}

fn parse_stored_dialect_patch_value(val: &Value) -> StoredPatchParseOutcome {
    let Some(obj) = val.as_object() else {
        return StoredPatchParseOutcome {
            patch: ProtocolDialectPatch::default(),
            unknown_keys: Vec::new(),
            invalid_known_keys: Vec::new(),
        };
    };
    let mut unknown_keys: Vec<String> = obj
        .keys()
        .filter(|k| !KNOWN_DIALECT_PATCH_KEYS.contains(&k.as_str()))
        .cloned()
        .collect();
    unknown_keys.sort();

    let mut invalid_known_keys = Vec::new();
    let mut patch = match serde_json::from_value::<ProtocolDialectPatch>(val.clone()) {
        Ok(p) => p,
        Err(_) => {
            let mut filtered = serde_json::Map::new();
            for (k, v) in obj {
                if !KNOWN_DIALECT_PATCH_KEYS.contains(&k.as_str()) {
                    continue;
                }
                let mut single = serde_json::Map::new();
                single.insert(k.clone(), v.clone());
                if serde_json::from_value::<ProtocolDialectPatch>(Value::Object(single)).is_ok() {
                    filtered.insert(k.clone(), v.clone());
                } else {
                    invalid_known_keys.push(k.clone());
                }
            }
            invalid_known_keys.sort();
            serde_json::from_value::<ProtocolDialectPatch>(Value::Object(filtered))
                .unwrap_or_default()
        }
    };
    sanitize_stored_patch(&mut patch);
    StoredPatchParseOutcome {
        patch,
        unknown_keys,
        invalid_known_keys,
    }
}

/// 纯函数解析存储态 `protocol_config` JSON 并返回未识别的未来字段键列表（便于单测断言与调用方观测）。
pub fn parse_stored_dialect_patch_with_unknowns(raw: &str) -> (ProtocolDialectPatch, Vec<String>) {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed == "{}" {
        return (ProtocolDialectPatch::default(), Vec::new());
    }
    let Ok(val) = serde_json::from_str::<Value>(trimmed) else {
        return (ProtocolDialectPatch::default(), Vec::new());
    };
    let outcome = parse_stored_dialect_patch_value(&val);
    (outcome.patch, outcome.unknown_keys)
}

/// 前向容错解析存储态 `protocol_config` JSON：
/// - 空白 / `{}` → 默认空补丁；
/// - 未知未来字段 → `tracing::warn!` 记录并跳过；
/// - 已知字段值无法解析（如更高版本枚举变体）→ `tracing::warn!` 记录并前向容错跳过；
/// - 正整数字段出现 `0` → 清洗为 `None`（绝不 `.clamp(1, N)` 伪造为 `1`）。
pub fn parse_stored_dialect_patch(raw: &str) -> ProtocolDialectPatch {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed == "{}" {
        return ProtocolDialectPatch::default();
    }
    let val = match serde_json::from_str::<Value>(trimmed) {
        Ok(v) if v.is_object() => v,
        Ok(_) => {
            tracing::warn!("protocol_config 不是合法 JSON 对象，已前向容错回落为空补丁");
            return ProtocolDialectPatch::default();
        }
        Err(err) => {
            tracing::warn!("protocol_config JSON 解析失败，已前向容错回落为空补丁: {err}");
            return ProtocolDialectPatch::default();
        }
    };
    let outcome = parse_stored_dialect_patch_value(&val);
    log_stored_patch_warnings(&outcome);
    outcome.patch
}

pub(crate) fn parse_model_dialect_override(
    model_capability_config: &str,
) -> Option<ProtocolDialectPatch> {
    let trimmed = model_capability_config.trim();
    if trimmed.is_empty() || trimmed == "{}" {
        return None;
    }
    let val = match serde_json::from_str::<Value>(trimmed) {
        Ok(v) if v.is_object() => v,
        Ok(_) => {
            tracing::warn!("capabilityConfig 不是合法 JSON 对象，已忽略模型级 dialect 覆盖");
            return None;
        }
        Err(err) => {
            tracing::warn!("capabilityConfig JSON 解析失败，已忽略模型级 dialect 覆盖: {err}");
            return None;
        }
    };
    let dialect_val = val.as_object()?.get("dialect")?;
    if dialect_val.is_null() {
        return None;
    }
    if !dialect_val.is_object() {
        tracing::warn!("capabilityConfig.dialect 不是 JSON 对象，已忽略模型级 dialect 覆盖");
        return None;
    }
    let outcome = parse_stored_dialect_patch_value(dialect_val);
    log_stored_patch_warnings(&outcome);
    Some(outcome.patch)
}

/// HTTP 写入边界严格校验（4 件套脏入参全防线）：
/// 1. 省略字段或空串 → `Ok`；
/// 2. 显式 `null` → `Ok`（解析为 `None`）；
/// 3. 正整数字段传 `0` / `""`、空白 `anthropicVersion`、未知 `presetId`、空或越界 `retryableHttpStatuses` → `Err`；
/// 4. 任意未定义字段 → `Err`（`deny_unknown_fields`）。
pub fn validate_strict_dialect_patch_json(raw: &str) -> Result<ProtocolDialectPatch, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Ok(ProtocolDialectPatch::default());
    }
    let val: Value = serde_json::from_str(trimmed)
        .map_err(|err| format!("protocolConfig JSON 非法: {err}"))?;
    if !val.is_object() {
        return Err("protocolConfig 必须是 JSON 对象".to_string());
    }
    let strict: StrictProtocolDialectPatch = serde_json::from_value(val)
        .map_err(|err| format!("protocolConfig JSON 非法: {err}"))?;

    for (name, val) in [
        ("schemaVersion", strict.schema_version),
        ("thinkingBudgetTokens", strict.thinking_budget_tokens),
        ("fallbackMaxTokens", strict.fallback_max_tokens),
        ("serverStateMaxAgeDays", strict.server_state_max_age_days),
    ] {
        if val == Some(0) {
            return Err(format!("protocolConfig 字段 {name} 必须为正整数（不能为 0）"));
        }
    }

    if let Some(ref pid) = strict.preset_id {
        if pid.trim().is_empty() || builtin_dialect_preset(pid).is_none() {
            return Err(format!("protocolConfig 包含未知的 presetId: {pid}"));
        }
    }

    if let Some(ref ver) = strict.anthropic_version {
        if ver.trim().is_empty() {
            return Err("protocolConfig 字段 anthropicVersion 不能为空白字符串".to_string());
        }
    }

    if let Some(ref statuses) = strict.retryable_http_statuses {
        if statuses.is_empty() {
            return Err("protocolConfig 字段 retryableHttpStatuses 不能为空数组".to_string());
        }
        if let Some(&bad) = statuses.iter().find(|&&code| !(100..=599).contains(&code)) {
            return Err(format!(
                "protocolConfig 字段 retryableHttpStatuses 包含非法 HTTP 状态码: {bad}"
            ));
        }
    }

    Ok(strict.into())
}

/// 严格校验模型 `capabilityConfig` JSON 中的可选 `dialect` 子对象（供 HTTP 写入边界共享调用）。
pub fn validate_strict_model_capability_dialect(raw: &str) -> Result<(), String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed == "{}" {
        return Ok(());
    }
    let val = serde_json::from_str::<Value>(trimmed)
        .map_err(|err| format!("capabilityConfig JSON 非法: {err}"))?;
    let Value::Object(obj) = val else {
        return Err("capabilityConfig 必须为 JSON 对象".to_string());
    };
    let Some(dialect) = obj.get("dialect") else {
        return Ok(());
    };
    if dialect.is_null() {
        return Ok(());
    }
    if !dialect.is_object() {
        return Err("capabilityConfig.dialect 必须是 JSON 对象".to_string());
    }
    let serialized = serde_json::to_string(dialect)
        .map_err(|err| format!("capabilityConfig.dialect 序列化失败: {err}"))?;
    validate_strict_dialect_patch_json(&serialized).map(|_| ())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{DialectProfile, ProviderType};
    use std::collections::BTreeSet;

    fn full_patch() -> ProtocolDialectPatch {
        ProtocolDialectPatch {
            schema_version: Some(1),
            preset_id: Some("claude_2026_10".to_string()),
            max_tokens_field: Some(MaxTokensField::MaxCompletionTokens),
            system_role_mode: Some(SystemRoleMode::Developer),
            auth_style: Some(AuthStyle::Bearer),
            thinking_wire_mode: Some(ThinkingWireMode::Adaptive {
                display: ThinkingDisplayMode::Summarized,
            }),
            include_encrypted_reasoning: Some(true),
            thinking_summaries: Some(ThinkingSummariesMode::Auto),
            thinking_budget_tokens: Some(4096),
            fallback_max_tokens: Some(16384),
            send_stream_options: Some(true),
            prompt_cache_ttl: Some(PromptCacheTtl::Ephemeral1h),
            prompt_cache_block_fallback: Some(true),
            prompt_cache_retention: Some(PromptCacheRetention::InMemory),
            prompt_cache_key: Some("cache-key-1".to_string()),
            truncation_mode: Some(TruncationMode::Auto),
            server_state_mode: Some(ServerStateMode::ChainedIfEligible),
            supports_server_state: Some(true),
            server_state_max_age_days: Some(29),
            reasoning_summary: Some(ReasoningSummaryMode::Concise),
            anthropic_version: Some("2026-10-21".to_string()),
            strict_claude_2026_10: Some(true),
            claude_web_search_version: Some(ClaudeWebSearchVersion::WebSearch20260318),
            enable_server_compaction: Some(true),
            enable_url_context: Some(true),
            enable_code_execution: Some(true),
            transport: Some(StreamTransportKind::HttpSseResumable),
            retryable_http_statuses: Some(vec![408, 429, 529]),
        }
    }

    fn full_strict_patch() -> StrictProtocolDialectPatch {
        StrictProtocolDialectPatch {
            schema_version: Some(1),
            preset_id: Some("claude_2026_10".to_string()),
            max_tokens_field: Some(MaxTokensField::MaxCompletionTokens),
            system_role_mode: Some(SystemRoleMode::Developer),
            auth_style: Some(AuthStyle::Bearer),
            thinking_wire_mode: Some(StrictThinkingWireMode::Adaptive {
                display: ThinkingDisplayMode::Summarized,
            }),
            include_encrypted_reasoning: Some(true),
            thinking_summaries: Some(ThinkingSummariesMode::Auto),
            thinking_budget_tokens: Some(4096),
            fallback_max_tokens: Some(16384),
            send_stream_options: Some(true),
            prompt_cache_ttl: Some(PromptCacheTtl::Ephemeral1h),
            prompt_cache_block_fallback: Some(true),
            prompt_cache_retention: Some(PromptCacheRetention::InMemory),
            prompt_cache_key: Some("cache-key-1".to_string()),
            truncation_mode: Some(TruncationMode::Auto),
            server_state_mode: Some(ServerStateMode::ChainedIfEligible),
            supports_server_state: Some(true),
            server_state_max_age_days: Some(29),
            reasoning_summary: Some(ReasoningSummaryMode::Concise),
            anthropic_version: Some("2026-10-21".to_string()),
            strict_claude_2026_10: Some(true),
            claude_web_search_version: Some(ClaudeWebSearchVersion::WebSearch20260318),
            enable_server_compaction: Some(true),
            enable_url_context: Some(true),
            enable_code_execution: Some(true),
            transport: Some(StreamTransportKind::HttpSseResumable),
            retryable_http_statuses: Some(vec![408, 429, 529]),
        }
    }

    #[test]
    fn key_parity_between_patch_strict_profile_and_known_keys() {
        let patch_val = serde_json::to_value(full_patch()).unwrap();
        let strict_val = serde_json::to_value(full_strict_patch()).unwrap();
        let mut profile = DialectProfile::default_for(ProviderType::OpenAI);
        profile.apply_patch(&full_patch());
        let profile_val = serde_json::to_value(&profile).unwrap();

        let patch_keys: BTreeSet<String> = patch_val.as_object().unwrap().keys().cloned().collect();
        let strict_keys: BTreeSet<String> =
            strict_val.as_object().unwrap().keys().cloned().collect();
        let profile_keys: BTreeSet<String> =
            profile_val.as_object().unwrap().keys().cloned().collect();
        let known_keys: BTreeSet<String> = KNOWN_DIALECT_PATCH_KEYS
            .iter()
            .map(|s| (*s).to_string())
            .collect();

        assert_eq!(patch_keys, strict_keys, "ProtocolDialectPatch 与 StrictProtocolDialectPatch 键集漂移");
        assert_eq!(patch_keys, known_keys, "ProtocolDialectPatch 与 KNOWN_DIALECT_PATCH_KEYS 键集漂移");
        assert_eq!(patch_keys, profile_keys, "ProtocolDialectPatch 与 DialectProfile 键集漂移");
        assert_eq!(known_keys.len(), KNOWN_DIALECT_PATCH_KEYS.len(), "KNOWN_DIALECT_PATCH_KEYS 不得重复");
    }

    #[test]
    fn strict_http_validation_enforces_four_case_dirty_input_rules() {
        // Case 1: 空白与省略字段 -> Ok
        assert_eq!(validate_strict_dialect_patch_json("").unwrap(), ProtocolDialectPatch::default());
        assert_eq!(validate_strict_dialect_patch_json("   ").unwrap(), ProtocolDialectPatch::default());
        assert_eq!(validate_strict_dialect_patch_json("{}").unwrap(), ProtocolDialectPatch::default());
        let ok_patch = validate_strict_dialect_patch_json(
            r#"{"presetId":"claude_2026_10","fallbackMaxTokens":8192,"retryableHttpStatuses":[408,429,529]}"#,
        )
        .unwrap();
        assert_eq!(ok_patch.preset_id.as_deref(), Some("claude_2026_10"));
        assert_eq!(ok_patch.fallback_max_tokens, Some(8192));
        assert_eq!(ok_patch.retryable_http_statuses, Some(vec![408, 429, 529]));

        // Case 2: 显式 null -> Ok (None)
        let null_patch = validate_strict_dialect_patch_json(
            r#"{"schemaVersion":null,"presetId":null,"thinkingBudgetTokens":null,"fallbackMaxTokens":null,"serverStateMaxAgeDays":null,"anthropicVersion":null,"retryableHttpStatuses":null}"#,
        )
        .unwrap();
        assert_eq!(null_patch, ProtocolDialectPatch::default());

        // Case 3: 正整数字段传 0 或 "" -> Err（绝不静默 clamp 为 1）
        for bad_int in [
            r#"{"schemaVersion":0}"#,
            r#"{"schemaVersion":""}"#,
            r#"{"thinkingBudgetTokens":0}"#,
            r#"{"thinkingBudgetTokens":""}"#,
            r#"{"fallbackMaxTokens":0}"#,
            r#"{"fallbackMaxTokens":""}"#,
            r#"{"serverStateMaxAgeDays":0}"#,
            r#"{"serverStateMaxAgeDays":""}"#,
        ] {
            assert!(
                validate_strict_dialect_patch_json(bad_int).is_err(),
                "expected strict rejection for {bad_int}"
            );
        }

        // Case 3b: 空白 anthropicVersion、未知 presetId、空或越界 retryableHttpStatuses -> Err
        for bad_val in [
            r#"{"anthropicVersion":""}"#,
            r#"{"anthropicVersion":"   "}"#,
            r#"{"presetId":""}"#,
            r#"{"presetId":"unknown_preset_2099"}"#,
            r#"{"presetId":" openai_chat_default "}"#,
            r#"{"retryableHttpStatuses":[]}"#,
            r#"{"retryableHttpStatuses":[99]}"#,
            r#"{"retryableHttpStatuses":[429,600]}"#,
            "null",
            "[]",
        ] {
            assert!(
                validate_strict_dialect_patch_json(bad_val).is_err(),
                "expected strict rejection for {bad_val}"
            );
        }

        // Case 4: 未知幻觉字段 -> Err（含 thinkingWireMode 内部嵌套未知字段）
        assert!(validate_strict_dialect_patch_json(r#"{"hallucinatedFlag":true}"#).is_err());
        assert!(
            validate_strict_dialect_patch_json(r#"{"sendStreamOptions":false,"futureFlag2027":1}"#)
                .is_err()
        );
        assert!(
            validate_strict_dialect_patch_json(
                r#"{"thinkingWireMode":{"mode":"adaptive","display":"omitted","bogus":1}}"#
            )
            .is_err()
        );
        assert!(
            validate_strict_dialect_patch_json(
                r#"{"thinkingWireMode":{"mode":"omit","bogus":true}}"#
            )
            .is_err()
        );

        // 全 7 个 ThinkingWireMode 变体正反例：合法对象通过并精确还原，注入未知嵌套键一律拒收
        let all_modes = [
            ThinkingWireMode::Omit,
            ThinkingWireMode::ExplicitDisabled,
            ThinkingWireMode::LegacyBudget,
            ThinkingWireMode::Adaptive {
                display: ThinkingDisplayMode::Summarized,
            },
            ThinkingWireMode::Adaptive {
                display: ThinkingDisplayMode::Omitted,
            },
            ThinkingWireMode::Level,
            ThinkingWireMode::OpenAiEffort,
            ThinkingWireMode::DeepSeekReasoningContent,
        ];
        for mode in all_modes {
            let mut mode_val = serde_json::to_value(mode).unwrap();
            let ok_json = serde_json::json!({ "thinkingWireMode": &mode_val }).to_string();
            let parsed = validate_strict_dialect_patch_json(&ok_json)
                .unwrap_or_else(|e| panic!("expected valid thinkingWireMode {ok_json}: {e}"));
            assert_eq!(parsed.thinking_wire_mode, Some(mode));

            mode_val
                .as_object_mut()
                .unwrap()
                .insert("bogus".to_string(), Value::Bool(true));
            let bad_json = serde_json::json!({ "thinkingWireMode": &mode_val }).to_string();
            assert!(
                validate_strict_dialect_patch_json(&bad_json).is_err(),
                "expected strict rejection for nested bogus field in {bad_json}"
            );
        }
    }

    #[test]
    fn forward_compatible_sqlite_read_skips_unknown_keys_and_drops_zero_positive_ints() {
        let raw = r#"{"futureFlag2027":true,"sendStreamOptions":false,"fallbackMaxTokens":0,"thinkingBudgetTokens":0}"#;
        let (patch, unknowns) = parse_stored_dialect_patch_with_unknowns(raw);
        assert_eq!(unknowns, vec!["futureFlag2027".to_string()]);
        assert_eq!(patch.send_stream_options, Some(false));
        assert_eq!(patch.fallback_max_tokens, None);
        assert_eq!(patch.thinking_budget_tokens, None);

        let clean_outcome =
            parse_stored_dialect_patch_value(&serde_json::from_str::<Value>(raw).unwrap());
        assert_eq!(clean_outcome.unknown_keys, vec!["futureFlag2027".to_string()]);
        assert!(clean_outcome.invalid_known_keys.is_empty());

        // 同步验证带 tracing::warn 的主入口行为一致
        let via_main = parse_stored_dialect_patch(raw);
        assert_eq!(via_main, patch);

        // 反例：未来版本新增未知枚举变体时，记录 invalid_known_keys 告警且不影响同对象内其他有效已知键的前向读取
        let future_enum = r#"{"transport":"quic_v9","sendStreamOptions":false,"futureKey":123}"#;
        let outcome =
            parse_stored_dialect_patch_value(&serde_json::from_str::<Value>(future_enum).unwrap());
        assert_eq!(outcome.unknown_keys, vec!["futureKey".to_string()]);
        assert_eq!(outcome.invalid_known_keys, vec!["transport".to_string()]);
        assert_eq!(outcome.patch.send_stream_options, Some(false));
        assert_eq!(outcome.patch.transport, None);

        let (p2, u2) = parse_stored_dialect_patch_with_unknowns(future_enum);
        assert_eq!(u2, vec!["futureKey".to_string()]);
        assert_eq!(p2, outcome.patch);
        assert_eq!(parse_stored_dialect_patch(future_enum), outcome.patch);

        // 损坏 JSON 与空白兜底为空补丁，不 panic
        assert_eq!(parse_stored_dialect_patch(""), ProtocolDialectPatch::default());
        assert_eq!(parse_stored_dialect_patch("{}"), ProtocolDialectPatch::default());
        assert_eq!(parse_stored_dialect_patch("{broken"), ProtocolDialectPatch::default());
    }

    #[test]
    fn strict_model_capability_dialect_validation_accepts_valid_and_rejects_dirty_dialect() {
        // 正例：空白 / {} / 无 dialect / dialect: null / 合法 dialect 子对象
        for ok in [
            "",
            "   ",
            "{}",
            r#"{"nativeWebSearch":true}"#,
            r#"{"nativeWebSearch":true,"dialect":null}"#,
            r#"{"nativeWebSearch":true,"dialect":{}}"#,
            r#"{"nativeWebSearch":true,"dialect":{"presetId":"claude_2026_10","fallbackMaxTokens":4096}}"#,
        ] {
            assert!(
                validate_strict_model_capability_dialect(ok).is_ok(),
                "expected Ok for capabilityConfig: {ok}"
            );
        }

        // 反例：非法 JSON / 非对象根 / dialect 非对象 / 含 0 正整数 / 含未知字段 / 含 thinkingWireMode 嵌套未知键
        for bad in [
            "{broken",
            "[1,2]",
            "null",
            r#"{"dialect":"invalid"}"#,
            r#"{"dialect":123}"#,
            r#"{"dialect":[]}"#,
            r#"{"dialect":true}"#,
            r#"{"dialect":{"fallbackMaxTokens":0}}"#,
            r#"{"dialect":{"unknownKey":true}}"#,
            r#"{"dialect":{"thinkingWireMode":{"mode":"omit","bogus":true}}}"#,
            r#"{"dialect":{"thinkingWireMode":{"mode":"adaptive","display":"omitted","bogus":1}}}"#,
        ] {
            assert!(
                validate_strict_model_capability_dialect(bad).is_err(),
                "expected Err for capabilityConfig: {bad}"
            );
        }
    }
}
