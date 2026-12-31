//! 模型扩展能力解析（1:1 对齐 JVM `ChatVideoInput.kt` 与 `NativeWebSearch.kt`）：
//! 1. `chatVideoInput`（视频输入自动/开启/关闭及协议格式判定）；
//! 2. `nativeWebSearch`（OpenAI Responses / Gemini / Claude 官方原生联网搜索判定）。

use crate::{provider_catalog, ModelInfo, ModelType, Provider, ProviderType};
use serde::{Deserialize, Serialize};
use serde_json::{Map, Value};

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
pub enum VideoInputMode {
    Auto,
    Disabled,
    Enabled,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
pub enum VideoInputFormat {
    ChatVideoUrl,
    GeminiInline,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum NativeWebSearch {
    OpenAi,
    Gemini,
    Claude,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum OfficialVideoChannel {
    DashScope,
    Ark,
}

fn parse_https_host_and_path(endpoint: &str) -> Option<(String, String)> {
    let rest = crate::strip_prefix_ignore_ascii_case(endpoint.trim(), "https://")?;
    if rest.contains('@') {
        return None;
    }
    let (authority, path) = match rest.find('/') {
        Some(idx) => (&rest[..idx], &rest[idx..]),
        None => (rest, ""),
    };
    let host = match authority.split_once(':') {
        Some((h, port)) => {
            if port != "443" {
                return None;
            }
            h
        }
        None => authority,
    };
    if host.is_empty() {
        return None;
    }
    Some((host.to_ascii_lowercase(), path.to_string()))
}

fn official_video_channel(provider: &Provider) -> Option<OfficialVideoChannel> {
    if provider.provider_type != ProviderType::OpenAI {
        return None;
    }
    let endpoint = provider.request_endpoint();
    let (host, path) = parse_https_host_and_path(&endpoint)?;
    if provider_catalog::official_video_channel_path("dashscope") == Some(path.as_str())
        && (provider_catalog::is_dashscope_host(&host)
            || provider_catalog::is_dashscope_workspace_host(&host))
    {
        return Some(OfficialVideoChannel::DashScope);
    }
    if provider_catalog::is_ark_host(&host)
        && provider_catalog::official_video_channel_path("ark") == Some(path.as_str())
    {
        return Some(OfficialVideoChannel::Ark);
    }
    None
}

pub fn available_video_input_format(provider: &Provider) -> Option<VideoInputFormat> {
    match provider.provider_type {
        ProviderType::OpenAI => {
            let endpoint = provider.request_endpoint();
            let is_excluded_openai = parse_https_host_and_path(&endpoint)
                .map(|(h, _)| provider_catalog::is_openai_video_excluded_host(&h))
                .unwrap_or(false);
            (!is_excluded_openai).then_some(VideoInputFormat::ChatVideoUrl)
        }
        ProviderType::Google | ProviderType::GeminiInteractions => {
            Some(VideoInputFormat::GeminiInline)
        }
        ProviderType::OpenAIResponses | ProviderType::Claude => None,
    }
}

fn parse_capabilities(model: &ModelInfo) -> Map<String, Value> {
    if model.capability_config.trim().is_empty() {
        return Map::new();
    }
    serde_json::from_str::<Value>(&model.capability_config)
        .ok()
        .and_then(|v| v.as_object().cloned())
        .unwrap_or_default()
}

pub fn model_video_input_mode(model: &ModelInfo, provider: &Provider) -> VideoInputMode {
    let caps = parse_capabilities(model);
    let Some(setting) = caps.get("chatVideoInput").and_then(Value::as_object) else {
        return VideoInputMode::Auto;
    };
    if setting.get("endpoint").and_then(Value::as_str) != Some(provider.request_endpoint().as_str())
    {
        return VideoInputMode::Auto;
    }
    match setting
        .get("mode")
        .and_then(Value::as_str)
        .map(|s| s.trim().to_ascii_lowercase())
        .as_deref()
    {
        Some("enabled") => VideoInputMode::Enabled,
        Some("disabled") => VideoInputMode::Disabled,
        _ => VideoInputMode::Auto,
    }
}

pub fn resolve_video_input(provider: &Provider, model: &ModelInfo) -> Option<VideoInputFormat> {
    let format = available_video_input_format(provider)?;
    match model_video_input_mode(model, provider) {
        VideoInputMode::Disabled => None,
        VideoInputMode::Enabled => Some(format),
        VideoInputMode::Auto => {
            let matched = match official_video_channel(provider) {
                Some(OfficialVideoChannel::DashScope) => {
                    provider_catalog::matches_video_model("dashscope", &model.wire_id)
                }
                Some(OfficialVideoChannel::Ark) => {
                    provider_catalog::matches_video_model("ark", &model.wire_id)
                }
                None => {
                    matches!(
                        provider.provider_type,
                        ProviderType::Google | ProviderType::GeminiInteractions
                    ) && provider.request_endpoint()
                        == format!(
                            "{}{}",
                            provider.provider_type.default_base_url(),
                            provider.provider_type.default_path()
                        )
                        && provider_catalog::matches_video_model("gemini", &model.wire_id)
                }
            };
            matched.then_some(format)
        }
    }
}

// ── Native Web Search ─────────────────────────────────────────────────────────

pub fn model_native_web_search_enabled(model: &ModelInfo) -> bool {
    parse_capabilities(model)
        .get("nativeWebSearch")
        .and_then(Value::as_bool)
        .unwrap_or(false)
}

pub fn provider_native_web_search(provider: &Provider, model_id: &str) -> Option<NativeWebSearch> {
    let default_ep = format!(
        "{}{}",
        provider.provider_type.default_base_url(),
        provider.provider_type.default_path()
    );
    if provider.request_endpoint() != default_ep {
        return None;
    }
    if !provider_catalog::matches_native_search_model(provider.provider_type, model_id) {
        return None;
    }
    match provider.provider_type {
        ProviderType::OpenAIResponses => Some(NativeWebSearch::OpenAi),
        ProviderType::Google | ProviderType::GeminiInteractions => Some(NativeWebSearch::Gemini),
        ProviderType::Claude => Some(NativeWebSearch::Claude),
        ProviderType::OpenAI => None,
    }
}

/// Gemini 仅 3/4 系列支持内置搜索与自定义函数混用（2.5 及之前需维持搜索独占）。
pub fn provider_native_web_search_allows_tools(provider: &Provider, model_id: &str) -> bool {
    match provider_native_web_search(provider, model_id) {
        None | Some(NativeWebSearch::OpenAi) | Some(NativeWebSearch::Claude) => true,
        Some(NativeWebSearch::Gemini) => provider_catalog::gemini_search_allows_tools(model_id),
    }
}

pub fn resolve_native_web_search(model: &ModelInfo, provider: &Provider) -> Option<NativeWebSearch> {
    if model.model_type == ModelType::Chat && model_native_web_search_enabled(model) {
        provider_native_web_search(provider, &model.wire_id)
    } else {
        None
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ProviderKind;
    use std::collections::BTreeSet;

    fn mk_provider(ptype: ProviderType, base: &str) -> Provider {
        Provider {
            id: "p".into(),
            name: "P".into(),
            provider_type: ptype,
            base_url: base.into(),
            api_key: String::new(),
            path: String::new(),
            enabled: true,
            kind: ProviderKind::Model,
            thinking_passback: true,
            protocol_config: String::new(),
        }
    }

    fn mk_model(wire_id: &str, cap: &str) -> ModelInfo {
        ModelInfo {
            id: "m".into(),
            wire_id: wire_id.into(),
            name: wire_id.into(),
            provider_id: "p".into(),
            provider_name: String::new(),
            model_type: ModelType::Chat,
            input_modalities: BTreeSet::new(),
            output_modalities: BTreeSet::new(),
            context_tokens: 128_000,
            temperature: None,
            top_p: None,
            thinking: None,
            capability_config: cap.into(),
            max_output_tokens: None,
        }
    }

    #[test]
    fn resolves_video_input_auto_and_explicit_override() {
        let dash = mk_provider(
            ProviderType::OpenAI,
            provider_catalog::official_video_channel_base_url("dashscope").unwrap(),
        );
        assert_eq!(
            resolve_video_input(&dash, &mk_model("qwen3-vl-plus", "")),
            Some(VideoInputFormat::ChatVideoUrl)
        );
        let disabled_cap = format!(
            r#"{{"chatVideoInput":{{"endpoint":"{}","mode":"Disabled"}}}}"#,
            dash.request_endpoint()
        );
        assert_eq!(
            resolve_video_input(&dash, &mk_model("qwen3-vl-plus", &disabled_cap)),
            None
        );

        let ark = mk_provider(
            ProviderType::OpenAI,
            provider_catalog::official_video_channel_base_url("ark").unwrap(),
        );
        assert_eq!(
            resolve_video_input(&ark, &mk_model("doubao-seed-2-1-pro-260915", "")),
            Some(VideoInputFormat::ChatVideoUrl)
        );
        assert_eq!(resolve_video_input(&ark, &mk_model("ep-custom", "")), None);

        let openai_default = mk_provider(ProviderType::OpenAI, "");
        assert_eq!(available_video_input_format(&openai_default), None);

        let google = mk_provider(ProviderType::Google, "");
        assert_eq!(
            resolve_video_input(&google, &mk_model("gemini-2.5-flash", "")),
            Some(VideoInputFormat::GeminiInline)
        );
    }

    #[test]
    fn resolves_native_web_search_and_gemini_tool_mixing_rule() {
        let google = mk_provider(ProviderType::Google, "");
        let m25 = mk_model("gemini-2.5-flash", r#"{"nativeWebSearch":true}"#);
        let m30 = mk_model("gemini-3.0-pro", r#"{"nativeWebSearch":true}"#);
        assert_eq!(resolve_native_web_search(&m25, &google), Some(NativeWebSearch::Gemini));
        assert!(!provider_native_web_search_allows_tools(&google, &m25.wire_id));
        assert!(provider_native_web_search_allows_tools(&google, &m30.wire_id));

        let claude = mk_provider(ProviderType::Claude, "");
        let mc = mk_model("claude-sonnet-4-5-20260101", r#"{"nativeWebSearch":true}"#);
        assert_eq!(resolve_native_web_search(&mc, &claude), Some(NativeWebSearch::Claude));

        let resp = mk_provider(ProviderType::OpenAIResponses, "");
        let mo = mk_model("gpt-5", r#"{"nativeWebSearch":true}"#);
        let nano = mk_model("gpt-5-nano", r#"{"nativeWebSearch":true}"#);
        assert_eq!(resolve_native_web_search(&mo, &resp), Some(NativeWebSearch::OpenAi));
        assert_eq!(resolve_native_web_search(&nano, &resp), None);
    }

    #[test]
    fn search_model_matchers_align_strictly_with_kotlin_and_reject_false_positives() {
        let google = mk_provider(ProviderType::Google, "");
        // 正例：含 -preview-MM-DD 日期后缀与 3/4 系列合法名称
        for ok in [
            "gemini-2.5-flash-preview-04-17",
            "gemini-2.5-pro-preview-05-06",
            "gemini-2.5-flash-lite-preview-06-17",
            "gemini-3-flash-preview",
            "gemini-3.8-flash-preview-09-01",
            "gemini-4-carbon",
            "models/gemini-2.5-flash-preview-04-17",
        ] {
            assert_eq!(
                provider_native_web_search(&google, ok),
                Some(NativeWebSearch::Gemini),
                "expected Gemini search match for {ok}"
            );
        }
        // 反例：防前缀误伤（gemini-30、未知子型号、非法日期）
        for bad in [
            "gemini-30-pro",
            "gemini-30",
            "gemini-3.-pro",
            "gemini-2.5-ultra",
            "gemini-4-unknown",
            "gemini-2.5-flash-preview-xx-yy",
        ] {
            assert_eq!(
                provider_native_web_search(&google, bad),
                None,
                "expected Gemini search rejection for {bad}"
            );
        }

        let resp = mk_provider(ProviderType::OpenAIResponses, "");
        for ok in [
            "gpt-4.1",
            "gpt-4.1-mini-2025-04-14",
            "gpt-5.2-pro-2026-01-15",
            "gpt-5.6-astra",
            "gpt-6.1-luna-2026-06-01",
            "o3-pro-2025-06-10",
        ] {
            assert_eq!(
                provider_native_web_search(&resp, ok),
                Some(NativeWebSearch::OpenAi),
                "expected OpenAI search match for {ok}"
            );
        }
        for bad in ["gpt-500", "gpt-5-turbo", "gpt-4.10", "gpt-60", "gpt-5-nano", "gpt-5-latest"] {
            assert_eq!(
                provider_native_web_search(&resp, bad),
                None,
                "expected OpenAI search rejection for {bad}"
            );
        }

        let claude = mk_provider(ProviderType::Claude, "");
        for ok in ["claude-opus-4-latest", "claude-sonnet-4-5-20260101", "claude-3-7-sonnet-20250219"] {
            assert_eq!(provider_native_web_search(&claude, ok), Some(NativeWebSearch::Claude));
        }
        for bad in ["claude-sonnet-40", "claude-opus-4-5-2026-01-01", "claude-3-5-sonnet"] {
            assert_eq!(provider_native_web_search(&claude, bad), None);
        }
    }

    #[test]
    fn non_ascii_model_ids_never_panic_and_valid_suffixes_strip_cleanly() {
        let google = mk_provider(ProviderType::Google, "");
        let resp = mk_provider(ProviderType::OpenAIResponses, "");
        let claude = mk_provider(ProviderType::Claude, "");

        // 反例：多字节非 ASCII 模型 ID 绝不能触发 UTF-8 切片边界 panic
        for non_ascii in [
            "深度思考模型",
            "xx-a你-12-34",
            "xx-a你b123",
            "自定义模型-preview-03-25",
            "模型-2025-04-14",
            "模型-20241022",
        ] {
            assert_eq!(provider_native_web_search(&google, non_ascii), None);
            assert_eq!(provider_native_web_search(&resp, non_ascii), None);
            assert_eq!(provider_native_web_search(&claude, non_ascii), None);
        }

        // 正例：合法 ASCII 日期/预览后缀精准剥离
        assert_eq!(
            provider_catalog::strip_gemini_preview_date_suffix("gemini-2.5-pro-preview-03-25"),
            "gemini-2.5-pro"
        );
        assert_eq!(
            provider_native_web_search(&google, "gemini-2.5-pro-preview-03-25"),
            Some(NativeWebSearch::Gemini)
        );
        assert_eq!(
            provider_catalog::strip_claude_version_suffix("claude-3-5-sonnet-20241022"),
            "claude-3-5-sonnet"
        );
        assert_eq!(
            provider_native_web_search(&claude, "claude-3-7-sonnet-20250219"),
            Some(NativeWebSearch::Claude)
        );
        assert_eq!(
            provider_catalog::strip_iso_date_suffix("gpt-4.1-mini-2025-04-14"),
            "gpt-4.1-mini"
        );
        assert_eq!(
            provider_native_web_search(&resp, "gpt-4.1-mini-2025-04-14"),
            Some(NativeWebSearch::OpenAi)
        );
    }

    #[test]
    fn gemini_interactions_mirrors_google_video_and_native_web_search() {
        let gi = mk_provider(ProviderType::GeminiInteractions, "");
        assert_eq!(
            available_video_input_format(&gi),
            Some(VideoInputFormat::GeminiInline)
        );
        assert_eq!(
            resolve_video_input(&gi, &mk_model("gemini-2.5-flash", "")),
            Some(VideoInputFormat::GeminiInline)
        );
        assert_eq!(
            provider_native_web_search(&gi, "gemini-4-carbon"),
            Some(NativeWebSearch::Gemini)
        );
        assert!(provider_native_web_search_allows_tools(&gi, "gemini-4-carbon"));

        // 反例：自定义非官方基址不触发官方原生联网搜索
        let custom_gi = mk_provider(
            ProviderType::GeminiInteractions,
            "https://proxy.example.com/v1",
        );
        assert_eq!(provider_native_web_search(&custom_gi, "gemini-4-carbon"), None);
    }

    #[test]
    fn day0_unknown_models_degrade_safely_and_capability_config_overrides_win() {
        use crate::{DialectProfile, MaxTokensField, SystemRoleMode};

        let claude = mk_provider(ProviderType::Claude, "");
        let resp = mk_provider(ProviderType::OpenAIResponses, "");
        let google = mk_provider(ProviderType::Google, "");
        let dash = mk_provider(
            ProviderType::OpenAI,
            provider_catalog::official_video_channel_base_url("dashscope").unwrap(),
        );

        // Day-0 未知未来模型安全降级：不 panic、不误触自动视频/原生搜索/工具互斥
        for (prov, wire_id) in [
            (&claude, "claude-6-opus"),
            (&resp, "gpt-7-turbo"),
            (&google, "gemini-5-pro"),
            (&dash, "gpt-7-turbo"),
        ] {
            let model = mk_model(wire_id, r#"{"nativeWebSearch":true}"#);
            assert_eq!(resolve_video_input(prov, &model), None);
            assert_eq!(provider_native_web_search(prov, wire_id), None);
            assert_eq!(resolve_native_web_search(&model, prov), None);
            assert!(provider_native_web_search_allows_tools(prov, wire_id));
        }

        // 正例：model.capability_config 显式视频覆盖仍拥有最高优先级（压过目录 Auto 降级）
        let enable_google = format!(
            r#"{{"chatVideoInput":{{"endpoint":"{}","mode":"Enabled"}}}}"#,
            google.request_endpoint()
        );
        assert_eq!(
            resolve_video_input(&google, &mk_model("gemini-5-pro", &enable_google)),
            Some(VideoInputFormat::GeminiInline)
        );
        let enable_dash = format!(
            r#"{{"chatVideoInput":{{"endpoint":"{}","mode":"Enabled"}}}}"#,
            dash.request_endpoint()
        );
        assert_eq!(
            resolve_video_input(&dash, &mk_model("gpt-7-turbo", &enable_dash)),
            Some(VideoInputFormat::ChatVideoUrl)
        );

        // 反例：endpoint 不匹配的旧显式覆盖回落至 Auto；被排除的官方 OpenAI 端点不可强开 ChatVideoUrl
        let stale_ep = r#"{"chatVideoInput":{"endpoint":"https://stale.example.com/v1/models","mode":"Enabled"}}"#;
        assert_eq!(
            resolve_video_input(&google, &mk_model("gemini-5-pro", stale_ep)),
            None
        );
        let openai_default = mk_provider(ProviderType::OpenAI, "");
        let force_openai = format!(
            r#"{{"chatVideoInput":{{"endpoint":"{}","mode":"Enabled"}}}}"#,
            openai_default.request_endpoint()
        );
        assert_eq!(
            resolve_video_input(&openai_default, &mk_model("gpt-7-turbo", &force_openai)),
            None
        );

        // 正例：model.capability_config.dialect 对 Day-0 未知模型依然压过协议与提供商默认配置
        let claude_cap = r#"{"dialect":{"presetId":"claude_2026_10","fallbackMaxTokens":8192}}"#;
        let resolved_claude = DialectProfile::resolve(&claude, claude_cap);
        assert_eq!(resolved_claude.anthropic_version.as_deref(), Some("2026-10-21"));
        assert_eq!(resolved_claude.fallback_max_tokens, Some(8192));

        let openai_cap = r#"{"dialect":{"maxTokensField":"max_completion_tokens","systemRoleMode":"developer"}}"#;
        let resolved_openai = DialectProfile::resolve(&openai_default, openai_cap);
        assert_eq!(resolved_openai.max_tokens_field, MaxTokensField::MaxCompletionTokens);
        assert_eq!(resolved_openai.system_role_mode, SystemRoleMode::Developer);
    }
}
