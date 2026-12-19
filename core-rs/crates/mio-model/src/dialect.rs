//! 零泛型声明式协议方言（DialectProfile / ProtocolDialectPatch）与 4 级配置合并真源。
//!
//! 关键工程约束：
//! 1. 所有公开 Wire DTO 严禁泛型参数（`generate_ts_contracts.py` 会剥离 `<T>`）；
//! 2. `ProtocolDialectPatch` 全部字段为 `Option<...>`，且绝不加 `deny_unknown_fields`（SQLite 前向容错）；
//! 3. `DialectProfile` 非 `Option` 字段不标注 `#[serde(default)]`，避免代码生成器生成 `<Name>Input`；
//! 4. Preset、前向容错解析与 HTTP 严格边界校验见同级私有子模块 `dialect_codec.rs` 并由本模块统一重导出。

pub use crate::dialect_codec::{
    builtin_dialect_preset, parse_stored_dialect_patch, parse_stored_dialect_patch_with_unknowns,
    validate_strict_dialect_patch_json, validate_strict_model_capability_dialect,
    BUILTIN_DIALECT_PRESET_IDS,
};

use crate::dialect_codec::parse_model_dialect_override;
use crate::{Provider, ProviderType};
use serde::{Deserialize, Serialize};

/// 全协议默认可重试 HTTP 状态码集合（含 Anthropic / 上游过载 `529`）。
pub const DEFAULT_RETRYABLE_HTTP_STATUSES: &[u16] = &[408, 429, 500, 502, 503, 504, 529];

/// `ProtocolDialectPatch` 全部合法 camelCase 线缆键集合（由键集一致单测机械锁死）。
pub const KNOWN_DIALECT_PATCH_KEYS: &[&str] = &[
    "schemaVersion",
    "presetId",
    "maxTokensField",
    "systemRoleMode",
    "authStyle",
    "thinkingWireMode",
    "includeEncryptedReasoning",
    "thinkingSummaries",
    "thinkingBudgetTokens",
    "fallbackMaxTokens",
    "sendStreamOptions",
    "promptCacheTtl",
    "promptCacheBlockFallback",
    "promptCacheRetention",
    "promptCacheKey",
    "truncationMode",
    "serverStateMode",
    "supportsServerState",
    "serverStateMaxAgeDays",
    "reasoningSummary",
    "anthropicVersion",
    "strictClaude202610",
    "claudeWebSearchVersion",
    "enableServerCompaction",
    "enableUrlContext",
    "enableCodeExecution",
    "transport",
    "retryableHttpStatuses",
];

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum MaxTokensField {
    MaxTokens,
    MaxCompletionTokens,
    MaxOutputTokens,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum SystemRoleMode {
    System,
    Developer,
    TopLevelSystem,
    SystemInstruction,
    InteractionsSystemInput,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum AuthStyle {
    Bearer,
    XApiKey,
    GoogApiKey,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum ThinkingDisplayMode {
    Summarized,
    Omitted,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum ThinkingSummariesMode {
    Auto,
    None,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum PromptCacheTtl {
    Disabled,
    Ephemeral5m,
    Ephemeral1h,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum PromptCacheRetention {
    Default,
    Disabled,
    #[serde(rename = "in_memory")]
    InMemory,
    #[serde(rename = "24h")]
    Extended24h,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum TruncationMode {
    Disabled,
    Auto,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum ServerStateMode {
    Stateless,
    ChainedIfEligible,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum ReasoningSummaryMode {
    Omit,
    Auto,
    Concise,
    Detailed,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum ClaudeWebSearchVersion {
    WebSearch20250305,
    WebSearch20260209,
    WebSearch20260318,
}

impl ClaudeWebSearchVersion {
    /// 返回 Anthropic 官方原生联网搜索工具 `type` 字符串。
    pub fn wire_tool_type(self) -> &'static str {
        match self {
            Self::WebSearch20250305 => "web_search_20250305",
            Self::WebSearch20260209 => "web_search_20260209",
            Self::WebSearch20260318 => "web_search_20260318",
        }
    }
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum StreamTransportKind {
    HttpSse,
    HttpSseResumable,
    WebSocket,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(tag = "mode", rename_all = "snake_case")]
pub enum ThinkingWireMode {
    Omit,
    ExplicitDisabled,
    LegacyBudget,
    Adaptive { display: ThinkingDisplayMode },
    Level,
    OpenAiEffort,
    DeepSeekReasoningContent,
}

/// 稀疏协议方言补丁（SQLite 落库与 Preset/Model 覆写共享，故意不加 `deny_unknown_fields` 以前向容错）。
#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ProtocolDialectPatch {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub schema_version: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub preset_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub max_tokens_field: Option<MaxTokensField>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub system_role_mode: Option<SystemRoleMode>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub auth_style: Option<AuthStyle>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub thinking_wire_mode: Option<ThinkingWireMode>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub include_encrypted_reasoning: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub thinking_summaries: Option<ThinkingSummariesMode>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub thinking_budget_tokens: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub fallback_max_tokens: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub send_stream_options: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub prompt_cache_ttl: Option<PromptCacheTtl>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub prompt_cache_block_fallback: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub prompt_cache_retention: Option<PromptCacheRetention>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub prompt_cache_key: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub truncation_mode: Option<TruncationMode>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub server_state_mode: Option<ServerStateMode>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub supports_server_state: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub server_state_max_age_days: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub reasoning_summary: Option<ReasoningSummaryMode>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub anthropic_version: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub strict_claude_2026_10: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub claude_web_search_version: Option<ClaudeWebSearchVersion>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub enable_server_compaction: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub enable_url_context: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub enable_code_execution: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub transport: Option<StreamTransportKind>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub retryable_http_statuses: Option<Vec<u16>>,
}

/// 解析完成后的具体协议方言配置（4 级合并最终产物）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DialectProfile {
    pub schema_version: u32,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub preset_id: Option<String>,
    pub max_tokens_field: MaxTokensField,
    pub system_role_mode: SystemRoleMode,
    pub auth_style: AuthStyle,
    pub thinking_wire_mode: ThinkingWireMode,
    pub include_encrypted_reasoning: bool,
    pub thinking_summaries: ThinkingSummariesMode,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub thinking_budget_tokens: Option<u32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub fallback_max_tokens: Option<u32>,
    pub send_stream_options: bool,
    pub prompt_cache_ttl: PromptCacheTtl,
    pub prompt_cache_block_fallback: bool,
    pub prompt_cache_retention: PromptCacheRetention,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub prompt_cache_key: Option<String>,
    pub truncation_mode: TruncationMode,
    pub server_state_mode: ServerStateMode,
    pub supports_server_state: bool,
    pub server_state_max_age_days: u32,
    pub reasoning_summary: ReasoningSummaryMode,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub anthropic_version: Option<String>,
    pub strict_claude_2026_10: bool,
    pub claude_web_search_version: ClaudeWebSearchVersion,
    pub enable_server_compaction: bool,
    pub enable_url_context: bool,
    pub enable_code_execution: bool,
    pub transport: StreamTransportKind,
    pub retryable_http_statuses: Vec<u16>,
}

impl DialectProfile {
    fn base_profile() -> Self {
        Self {
            schema_version: 1,
            preset_id: None,
            max_tokens_field: MaxTokensField::MaxTokens,
            system_role_mode: SystemRoleMode::System,
            auth_style: AuthStyle::Bearer,
            thinking_wire_mode: ThinkingWireMode::Omit,
            include_encrypted_reasoning: false,
            thinking_summaries: ThinkingSummariesMode::None,
            thinking_budget_tokens: None,
            fallback_max_tokens: None,
            send_stream_options: false,
            prompt_cache_ttl: PromptCacheTtl::Disabled,
            prompt_cache_block_fallback: false,
            prompt_cache_retention: PromptCacheRetention::Default,
            prompt_cache_key: None,
            truncation_mode: TruncationMode::Disabled,
            server_state_mode: ServerStateMode::Stateless,
            supports_server_state: false,
            server_state_max_age_days: 0,
            reasoning_summary: ReasoningSummaryMode::Omit,
            anthropic_version: None,
            strict_claude_2026_10: false,
            claude_web_search_version: ClaudeWebSearchVersion::WebSearch20250305,
            enable_server_compaction: false,
            enable_url_context: false,
            enable_code_execution: false,
            transport: StreamTransportKind::HttpSse,
            retryable_http_statuses: DEFAULT_RETRYABLE_HTTP_STATUSES.to_vec(),
        }
    }

    /// 返回指定原生协议的默认方言配置（4 级合并第 1 级基底）。
    pub fn default_for(provider_type: ProviderType) -> Self {
        let mut base = Self::base_profile();
        match provider_type {
            ProviderType::OpenAI => {
                base.max_tokens_field = MaxTokensField::MaxCompletionTokens;
                base.send_stream_options = true;
            }
            ProviderType::OpenAIResponses => {
                base.max_tokens_field = MaxTokensField::MaxOutputTokens;
                base.system_role_mode = SystemRoleMode::Developer;
                base.thinking_wire_mode = ThinkingWireMode::OpenAiEffort;
                base.include_encrypted_reasoning = true;
                base.supports_server_state = true;
                base.server_state_max_age_days = 29;
            }
            ProviderType::Google => {
                base.max_tokens_field = MaxTokensField::MaxOutputTokens;
                base.system_role_mode = SystemRoleMode::SystemInstruction;
                base.auth_style = AuthStyle::GoogApiKey;
                base.thinking_summaries = ThinkingSummariesMode::Auto;
            }
            ProviderType::GeminiInteractions => {
                base.max_tokens_field = MaxTokensField::MaxOutputTokens;
                base.system_role_mode = SystemRoleMode::InteractionsSystemInput;
                base.auth_style = AuthStyle::GoogApiKey;
                base.thinking_summaries = ThinkingSummariesMode::Auto;
                base.supports_server_state = true;
                base.server_state_max_age_days = 6;
                base.transport = StreamTransportKind::HttpSseResumable;
            }
            ProviderType::Claude => {
                base.system_role_mode = SystemRoleMode::TopLevelSystem;
                base.auth_style = AuthStyle::XApiKey;
                base.prompt_cache_ttl = PromptCacheTtl::Ephemeral5m;
                base.anthropic_version = Some("2023-06-01".to_string());
            }
        }
        base
    }

    /// 将稀疏补丁叠加到当前方言配置；若 `patch.preset_id` 命中内置 Preset，
    /// 先展开 Preset 基底再叠加 `patch` 显式字段，确保显式覆写恒胜出。
    pub fn apply_patch(&mut self, patch: &ProtocolDialectPatch) {
        if let Some(preset) = patch
            .preset_id
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .and_then(builtin_dialect_preset)
        {
            self.apply_patch_fields(&preset);
        }
        self.apply_patch_fields(patch);
    }

    /// 4 级方言合并：`default_for(provider.provider_type) <- preset <- provider.protocol_config <- model.capability_config.dialect`。
    pub fn resolve(provider: &Provider, model_capability_config: &str) -> Self {
        let mut profile = Self::default_for(provider.provider_type);
        let provider_patch = parse_stored_dialect_patch(&provider.protocol_config);
        profile.apply_patch(&provider_patch);

        if let Some(model_patch) = parse_model_dialect_override(model_capability_config) {
            profile.apply_patch(&model_patch);
        }
        profile
    }

    fn apply_patch_fields(&mut self, patch: &ProtocolDialectPatch) {
        self.apply_core_fields(patch);
        self.apply_cache_and_state_fields(patch);
        self.apply_vendor_and_transport_fields(patch);
    }

    fn apply_core_fields(&mut self, patch: &ProtocolDialectPatch) {
        if let Some(v) = patch.schema_version.filter(|&v| v > 0) {
            self.schema_version = v;
        }
        if let Some(v) = patch.preset_id.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
            self.preset_id = Some(v.to_string());
        }
        if let Some(v) = patch.max_tokens_field {
            self.max_tokens_field = v;
        }
        if let Some(v) = patch.system_role_mode {
            self.system_role_mode = v;
        }
        if let Some(v) = patch.auth_style {
            self.auth_style = v;
        }
        if let Some(v) = patch.thinking_wire_mode {
            self.thinking_wire_mode = v;
        }
        if let Some(v) = patch.include_encrypted_reasoning {
            self.include_encrypted_reasoning = v;
        }
        if let Some(v) = patch.thinking_summaries {
            self.thinking_summaries = v;
        }
        if let Some(v) = patch.thinking_budget_tokens.filter(|&v| v > 0) {
            self.thinking_budget_tokens = Some(v);
        }
        if let Some(v) = patch.fallback_max_tokens.filter(|&v| v > 0) {
            self.fallback_max_tokens = Some(v);
        }
        if let Some(v) = patch.send_stream_options {
            self.send_stream_options = v;
        }
    }

    fn apply_cache_and_state_fields(&mut self, patch: &ProtocolDialectPatch) {
        if let Some(v) = patch.prompt_cache_ttl {
            self.prompt_cache_ttl = v;
        }
        if let Some(v) = patch.prompt_cache_block_fallback {
            self.prompt_cache_block_fallback = v;
        }
        if let Some(v) = patch.prompt_cache_retention {
            self.prompt_cache_retention = v;
        }
        if let Some(v) = patch.prompt_cache_key.as_deref() {
            let trimmed = v.trim();
            self.prompt_cache_key = (!trimmed.is_empty()).then(|| trimmed.to_string());
        }
        if let Some(v) = patch.truncation_mode {
            self.truncation_mode = v;
        }
        if let Some(v) = patch.server_state_mode {
            self.server_state_mode = v;
        }
        if let Some(v) = patch.supports_server_state {
            self.supports_server_state = v;
        }
        if let Some(v) = patch.server_state_max_age_days.filter(|&v| v > 0) {
            self.server_state_max_age_days = v;
        }
        if let Some(v) = patch.reasoning_summary {
            self.reasoning_summary = v;
        }
    }

    fn apply_vendor_and_transport_fields(&mut self, patch: &ProtocolDialectPatch) {
        if let Some(v) = patch.anthropic_version.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
            self.anthropic_version = Some(v.to_string());
        }
        if let Some(v) = patch.strict_claude_2026_10 {
            self.strict_claude_2026_10 = v;
        }
        if let Some(v) = patch.claude_web_search_version {
            self.claude_web_search_version = v;
        }
        if let Some(v) = patch.enable_server_compaction {
            self.enable_server_compaction = v;
        }
        if let Some(v) = patch.enable_url_context {
            self.enable_url_context = v;
        }
        if let Some(v) = patch.enable_code_execution {
            self.enable_code_execution = v;
        }
        if let Some(v) = patch.transport {
            self.transport = v;
        }
        if let Some(statuses) = &patch.retryable_http_statuses {
            let valid: Vec<u16> = statuses
                .iter()
                .copied()
                .filter(|code| (100..=599).contains(code))
                .collect();
            if !valid.is_empty() {
                self.retryable_http_statuses = valid;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn wire_serialization_matches_exact_vendor_strings() {
        assert_eq!(
            serde_json::to_string(&PromptCacheRetention::InMemory).unwrap(),
            "\"in_memory\""
        );
        assert_eq!(
            serde_json::to_string(&PromptCacheRetention::Extended24h).unwrap(),
            "\"24h\""
        );
        assert_eq!(
            serde_json::to_string(&PromptCacheRetention::Default).unwrap(),
            "\"default\""
        );
        assert_eq!(
            serde_json::to_string(&ThinkingWireMode::Adaptive {
                display: ThinkingDisplayMode::Omitted,
            })
            .unwrap(),
            r#"{"mode":"adaptive","display":"omitted"}"#
        );
        assert_eq!(
            serde_json::to_string(&ThinkingWireMode::OpenAiEffort).unwrap(),
            r#"{"mode":"open_ai_effort"}"#
        );
        assert_eq!(
            ClaudeWebSearchVersion::WebSearch20250305.wire_tool_type(),
            "web_search_20250305"
        );
        assert_eq!(
            ClaudeWebSearchVersion::WebSearch20260209.wire_tool_type(),
            "web_search_20260209"
        );
        assert_eq!(
            ClaudeWebSearchVersion::WebSearch20260318.wire_tool_type(),
            "web_search_20260318"
        );
    }

    #[test]
    fn four_level_merge_precedence_default_preset_provider_model() {
        // L1 default(OpenAI): MaxTokens, System, send_stream_options=true, fallback=None
        // L2 preset(openai_chat_modern): MaxCompletionTokens, Developer, OpenAiEffort, send_stream_options=true
        // L3 provider explicit: send_stream_options=false, fallback_max_tokens=12000
        // L4 model capability_config.dialect: fallback_max_tokens=4096, prompt_cache_key="model-k"
        let provider = Provider {
            id: "p1".into(),
            name: "OpenAI".into(),
            provider_type: ProviderType::OpenAI,
            protocol_config: r#"{
                "presetId": "openai_chat_modern",
                "sendStreamOptions": false,
                "fallbackMaxTokens": 12000
            }"#
            .to_string(),
            ..Default::default()
        };
        let model_cap = r#"{
            "nativeWebSearch": true,
            "dialect": {
                "fallbackMaxTokens": 4096,
                "promptCacheKey": "model-k"
            }
        }"#;

        let resolved = DialectProfile::resolve(&provider, model_cap);
        assert_eq!(resolved.preset_id.as_deref(), Some("openai_chat_modern"));
        // L2 胜过 L1
        assert_eq!(resolved.max_tokens_field, MaxTokensField::MaxCompletionTokens);
        assert_eq!(resolved.system_role_mode, SystemRoleMode::Developer);
        assert_eq!(resolved.thinking_wire_mode, ThinkingWireMode::OpenAiEffort);
        // L3 胜过 L2
        assert!(!resolved.send_stream_options);
        // L4 胜过 L3
        assert_eq!(resolved.fallback_max_tokens, Some(4096));
        assert_eq!(resolved.prompt_cache_key.as_deref(), Some("model-k"));
        // L1 未覆写项保持默认
        assert_eq!(
            resolved.retryable_http_statuses,
            DEFAULT_RETRYABLE_HTTP_STATUSES.to_vec()
        );
    }

    #[test]
    fn protocol_defaults_and_all_builtin_presets_resolve_cleanly() {
        let openai = DialectProfile::default_for(ProviderType::OpenAI);
        assert_eq!(openai.max_tokens_field, MaxTokensField::MaxCompletionTokens);
        assert_eq!(openai.system_role_mode, SystemRoleMode::System);
        assert_eq!(openai.auth_style, AuthStyle::Bearer);
        assert_eq!(openai.thinking_wire_mode, ThinkingWireMode::Omit);
        assert!(!openai.include_encrypted_reasoning);
        assert!(openai.send_stream_options);
        assert_eq!(openai.transport, StreamTransportKind::HttpSse);

        let resp = DialectProfile::default_for(ProviderType::OpenAIResponses);
        assert_eq!(resp.max_tokens_field, MaxTokensField::MaxOutputTokens);
        assert_eq!(resp.system_role_mode, SystemRoleMode::Developer);
        assert_eq!(resp.thinking_wire_mode, ThinkingWireMode::OpenAiEffort);
        assert!(resp.include_encrypted_reasoning);
        assert!(resp.supports_server_state);
        assert_eq!(resp.server_state_max_age_days, 29);
        assert_eq!(resp.prompt_cache_retention, PromptCacheRetention::Default);

        let google = DialectProfile::default_for(ProviderType::Google);
        assert_eq!(google.max_tokens_field, MaxTokensField::MaxOutputTokens);
        assert_eq!(google.system_role_mode, SystemRoleMode::SystemInstruction);
        assert_eq!(google.auth_style, AuthStyle::GoogApiKey);
        assert_eq!(google.thinking_summaries, ThinkingSummariesMode::Auto);

        let gi = DialectProfile::default_for(ProviderType::GeminiInteractions);
        assert_eq!(gi.system_role_mode, SystemRoleMode::InteractionsSystemInput);
        assert_eq!(gi.auth_style, AuthStyle::GoogApiKey);
        assert_eq!(gi.thinking_summaries, ThinkingSummariesMode::Auto);
        assert!(gi.supports_server_state);
        assert_eq!(gi.server_state_max_age_days, 6);
        assert_eq!(gi.transport, StreamTransportKind::HttpSseResumable);

        let claude = DialectProfile::default_for(ProviderType::Claude);
        assert_eq!(claude.system_role_mode, SystemRoleMode::TopLevelSystem);
        assert_eq!(claude.auth_style, AuthStyle::XApiKey);
        assert_eq!(claude.anthropic_version.as_deref(), Some("2023-06-01"));
        assert!(!claude.strict_claude_2026_10);
        assert_eq!(claude.prompt_cache_ttl, PromptCacheTtl::Ephemeral5m);
        assert_eq!(
            claude.claude_web_search_version,
            ClaudeWebSearchVersion::WebSearch20250305
        );

        for id in BUILTIN_DIALECT_PRESET_IDS {
            let preset = builtin_dialect_preset(id)
                .unwrap_or_else(|| panic!("missing builtin preset: {id}"));
            assert_eq!(preset.preset_id.as_deref(), Some(*id));
            let json = serde_json::to_string(&preset).unwrap();
            let validated = validate_strict_dialect_patch_json(&json)
                .unwrap_or_else(|e| panic!("preset {id} failed strict validation: {e}"));
            assert_eq!(validated, preset);
        }
        assert!(builtin_dialect_preset("nonexistent_preset").is_none());
    }
}
