//! 模型扩展能力解析（1:1 对齐 JVM `ChatVideoInput.kt` 与 `NativeWebSearch.kt`）：
//! 1. `chatVideoInput`（视频输入自动/开启/关闭及协议格式判定）；
//! 2. `nativeWebSearch`（OpenAI Responses / Gemini / Claude 官方原生联网搜索判定）。

use crate::{ModelInfo, ModelType, Provider, ProviderType};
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

const DASH_SCOPE_HOSTS: &[&str] = &[
    "dashscope.aliyuncs.com",
    "dashscope-intl.aliyuncs.com",
    "dashscope-us.aliyuncs.com",
    "cn-hongkong.dashscope.aliyuncs.com",
];
const DASH_SCOPE_VIDEO_MODELS: &[&str] = &["qwen3.8-max", "qwen3-vl-plus"];
const ARK_VIDEO_MODELS: &[&str] = &["doubao-seed-2-1-pro-260915"];
const GEMINI_VIDEO_MODELS: &[&str] = &["gemini-3.8-flash", "gemini-2.5-flash", "gemini-2.5-pro"];

fn parse_https_host_and_path(endpoint: &str) -> Option<(String, String)> {
    let rest = endpoint.strip_prefix("https://")?;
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

fn is_dashscope_workspace_host(host: &str) -> bool {
    const REGIONS: &[&str] = &[
        ".cn-beijing.maas.aliyuncs.com",
        ".cn-hongkong.maas.aliyuncs.com",
        ".ap-southeast-1.maas.aliyuncs.com",
        ".us-east-1.maas.aliyuncs.com",
        ".ap-northeast-1.maas.aliyuncs.com",
    ];
    for suffix in REGIONS {
        if let Some(prefix) = host.strip_suffix(suffix) {
            if !prefix.is_empty()
                && prefix
                    .bytes()
                    .next()
                    .is_some_and(|b| b.is_ascii_lowercase() || b.is_ascii_digit())
                && prefix
                    .bytes()
                    .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-')
            {
                return true;
            }
        }
    }
    false
}

fn official_video_channel(provider: &Provider) -> Option<OfficialVideoChannel> {
    if provider.provider_type != ProviderType::OpenAI {
        return None;
    }
    let endpoint = provider.request_endpoint();
    let (host, path) = parse_https_host_and_path(&endpoint)?;
    if path == "/compatible-mode/v1/chat/completions"
        && (DASH_SCOPE_HOSTS.contains(&host.as_str()) || is_dashscope_workspace_host(&host))
    {
        return Some(OfficialVideoChannel::DashScope);
    }
    if host == "ark.cn-beijing.volces.com" && path == "/api/v3/chat/completions" {
        return Some(OfficialVideoChannel::Ark);
    }
    None
}

pub fn available_video_input_format(provider: &Provider) -> Option<VideoInputFormat> {
    match provider.provider_type {
        ProviderType::OpenAI => {
            let endpoint = provider.request_endpoint();
            let is_official_openai = parse_https_host_and_path(&endpoint)
                .map(|(h, _)| h == "api.openai.com")
                .unwrap_or(false);
            (!is_official_openai).then_some(VideoInputFormat::ChatVideoUrl)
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
    match setting.get("mode").and_then(Value::as_str) {
        Some("Enabled") => VideoInputMode::Enabled,
        Some("Disabled") => VideoInputMode::Disabled,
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
                    DASH_SCOPE_VIDEO_MODELS.contains(&model.wire_id.as_str())
                }
                Some(OfficialVideoChannel::Ark) => {
                    ARK_VIDEO_MODELS.contains(&model.wire_id.as_str())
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
                        && GEMINI_VIDEO_MODELS.contains(&model.wire_id.as_str())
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
    let clean_id = model_id.strip_prefix("models/").unwrap_or(model_id);
    match provider.provider_type {
        ProviderType::OpenAIResponses => {
            (is_openai_search_model(clean_id) && clean_id != "gpt-5-nano")
                .then_some(NativeWebSearch::OpenAi)
        }
        ProviderType::Google | ProviderType::GeminiInteractions => {
            is_gemini_search_model(clean_id).then_some(NativeWebSearch::Gemini)
        }
        ProviderType::Claude => is_claude_search_model(clean_id).then_some(NativeWebSearch::Claude),
        ProviderType::OpenAI => None,
    }
}

/// Gemini 仅 3/4 系列支持内置搜索与自定义函数混用（2.5 及之前需维持搜索独占）。
pub fn provider_native_web_search_allows_tools(provider: &Provider, model_id: &str) -> bool {
    match provider_native_web_search(provider, model_id) {
        None | Some(NativeWebSearch::OpenAi) | Some(NativeWebSearch::Claude) => true,
        Some(NativeWebSearch::Gemini) => {
            let lower = model_id
                .strip_prefix("models/")
                .unwrap_or(model_id)
                .to_ascii_lowercase();
            lower.starts_with("gemini-3.")
                || lower.starts_with("gemini-3-")
                || lower.starts_with("gemini-4.")
                || lower.starts_with("gemini-4-")
        }
    }
}

pub fn resolve_native_web_search(model: &ModelInfo, provider: &Provider) -> Option<NativeWebSearch> {
    if model.model_type == ModelType::Chat && model_native_web_search_enabled(model) {
        provider_native_web_search(provider, &model.wire_id)
    } else {
        None
    }
}

fn is_ascii_digits(s: &str) -> bool {
    !s.is_empty() && s.bytes().all(|c| c.is_ascii_digit())
}

fn is_ascii_digit_bytes(b: &[u8]) -> bool {
    !b.is_empty() && b.iter().all(u8::is_ascii_digit)
}

fn strip_iso_date_suffix(s: &str) -> &str {
    // 严格匹配 `-20YY-MM-DD`（11 字节，对齐 Kotlin `(?:-20\d\d-\d\d-\d\d)?`）
    let b = s.as_bytes();
    if b.len() > 11
        && b[b.len() - 11] == b'-'
        && &b[b.len() - 10..b.len() - 8] == b"20"
        && is_ascii_digit_bytes(&b[b.len() - 8..b.len() - 6])
        && b[b.len() - 6] == b'-'
        && is_ascii_digit_bytes(&b[b.len() - 5..b.len() - 3])
        && b[b.len() - 3] == b'-'
        && is_ascii_digit_bytes(&b[b.len() - 2..])
    {
        return &s[..b.len() - 11];
    }
    s
}

fn strip_claude_version_suffix(s: &str) -> &str {
    // 严格匹配 `(?:-20\d{6}|-latest)?`
    if let Some(base) = s.strip_suffix("-latest") {
        return base;
    }
    let b = s.as_bytes();
    if b.len() > 9
        && b[b.len() - 9] == b'-'
        && &b[b.len() - 8..b.len() - 6] == b"20"
        && is_ascii_digit_bytes(&b[b.len() - 6..])
    {
        return &s[..b.len() - 9];
    }
    s
}

fn strip_gemini_preview_date_suffix(s: &str) -> &str {
    // 严格匹配 `(?:-preview-\d{2}-\d{2})?`（14 字节，对齐 Kotlin `NativeWebSearch.kt`）
    let b = s.as_bytes();
    if b.len() > 14
        && &b[b.len() - 14..b.len() - 5] == b"-preview-"
        && is_ascii_digit_bytes(&b[b.len() - 5..b.len() - 3])
        && b[b.len() - 3] == b'-'
        && is_ascii_digit_bytes(&b[b.len() - 2..])
    {
        return &s[..b.len() - 14];
    }
    s
}

fn is_openai_search_model(id: &str) -> bool {
    let base = strip_iso_date_suffix(id);
    if base == "o3" || base == "o3-pro" {
        return true;
    }
    let Some(rest) = base.strip_prefix("gpt-") else {
        return false;
    };
    if let Some(codename) = rest
        .strip_prefix("5.6-")
        .or_else(|| rest.strip_prefix("6-"))
        .or_else(|| rest.strip_prefix("6.1-"))
    {
        if matches!(codename, "astra" | "sol" | "terra" | "luna") {
            return true;
        }
    }
    let ver = rest
        .strip_suffix("-mini")
        .or_else(|| rest.strip_suffix("-nano"))
        .or_else(|| rest.strip_suffix("-pro"))
        .unwrap_or(rest);
    if ver == "4.1" || ver == "5" {
        return true;
    }
    ver.strip_prefix("5.").is_some_and(is_ascii_digits)
}

fn is_gemini_search_model(id: &str) -> bool {
    let base = strip_gemini_preview_date_suffix(id);
    let Some(rest) = base.strip_prefix("gemini-") else {
        return false;
    };
    if let Some(tail) = rest.strip_prefix("2.5-") {
        return matches!(tail, "pro" | "flash" | "flash-lite");
    }
    if let Some(tail) = rest.strip_prefix("4-") {
        return matches!(tail, "carbon" | "argon" | "hydrogen");
    }
    if let Some(after3) = rest.strip_prefix('3') {
        let tail = if let Some(t) = after3.strip_prefix('-') {
            Some(t)
        } else if let Some(after_dot) = after3.strip_prefix('.') {
            after_dot
                .split_once('-')
                .filter(|(minor, _)| is_ascii_digits(minor))
                .map(|(_, t)| t)
        } else {
            None
        };
        if let Some(t) = tail {
            let variant = t.strip_suffix("-preview").unwrap_or(t);
            return matches!(variant, "pro" | "flash" | "flash-lite");
        }
    }
    false
}

fn is_claude_search_model(id: &str) -> bool {
    let base = strip_claude_version_suffix(id);
    if base == "claude-3-7-sonnet" || base == "claude-3-5-haiku" {
        return true;
    }
    let Some(rest) = base.strip_prefix("claude-") else {
        return false;
    };
    for family in ["opus-", "sonnet-", "haiku-"] {
        if let Some(ver) = rest.strip_prefix(family) {
            if ver == "4" || ver == "5" {
                return true;
            }
            if let Some(minor) = ver.strip_prefix("4-").or_else(|| ver.strip_prefix("5-")) {
                if is_ascii_digits(minor) {
                    return true;
                }
            }
        }
    }
    false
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
            "https://dashscope.aliyuncs.com/compatible-mode/v1",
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
            strip_gemini_preview_date_suffix("gemini-2.5-pro-preview-03-25"),
            "gemini-2.5-pro"
        );
        assert_eq!(
            provider_native_web_search(&google, "gemini-2.5-pro-preview-03-25"),
            Some(NativeWebSearch::Gemini)
        );
        assert_eq!(
            strip_claude_version_suffix("claude-3-5-sonnet-20241022"),
            "claude-3-5-sonnet"
        );
        assert_eq!(
            provider_native_web_search(&claude, "claude-3-7-sonnet-20250219"),
            Some(NativeWebSearch::Claude)
        );
        assert_eq!(
            strip_iso_date_suffix("gpt-4.1-mini-2025-04-14"),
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
}
