//! HTTP 鉴权头、版本头与重试响应头解析原语（支持声明式 `DialectProfile` 方言）。

use mio_model::{AuthStyle, DialectProfile, Provider, ProviderType};
use std::collections::BTreeMap;

/// Anthropic API 版本号：唯一权威常量。
pub const ANTHROPIC_VERSION: &str = "2023-06-01";

/// 按已解析的协议方言配置生成鉴权 HTTP 头（密钥自动 trim）：
/// - `AuthStyle::Bearer` → `Authorization: Bearer <key>`
/// - `AuthStyle::XApiKey` → `x-api-key: <key>`
/// - `AuthStyle::GoogApiKey` → `x-goog-api-key: <key>`（含 `Google` 与 `GeminiInteractions`）
/// - 若 `profile.anthropic_version` 非空则附加 `anthropic-version` 头；
///   对于 `ProviderType::Claude` 且方言未显式指定版本号时兜底 `ANTHROPIC_VERSION`。
pub fn auth_headers_for_profile(
    provider: &Provider,
    profile: &DialectProfile,
) -> Vec<(String, String)> {
    let key = provider.api_key.trim();
    let mut headers = match profile.auth_style {
        AuthStyle::Bearer => vec![("Authorization".to_string(), format!("Bearer {key}"))],
        AuthStyle::XApiKey => vec![("x-api-key".to_string(), key.to_string())],
        AuthStyle::GoogApiKey => vec![("x-goog-api-key".to_string(), key.to_string())],
    };
    if let Some(version) = profile
        .anthropic_version
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        headers.push(("anthropic-version".to_string(), version.to_string()));
    } else if provider.provider_type == ProviderType::Claude {
        headers.push(("anthropic-version".to_string(), ANTHROPIC_VERSION.to_string()));
    }
    headers
}

/// 按大小写不敏感规则插入或覆盖 HTTP 头（RFC 9110 头名大小写不敏感，防止 `Authorization`/`authorization` 或 `Content-Type`/`content-type` 重复发送）。
pub fn upsert_header_ci(headers: &mut Vec<(String, String)>, name: &str, value: String) {
    let trimmed = name.trim();
    if trimmed.is_empty() {
        return;
    }
    if let Some(existing) = headers.iter_mut().find(|(k, _)| k.eq_ignore_ascii_case(trimmed)) {
        existing.1 = value;
    } else {
        headers.push((trimmed.to_string(), value));
    }
}

/// 将用户/方言自定义 `extra_headers` 按大小写不敏感规则合并进请求头列表（后写覆盖先写，保留原顺序）。
pub fn merge_extra_headers_ci(
    headers: &mut Vec<(String, String)>,
    extra_headers: &BTreeMap<String, String>,
) {
    for (k, v) in extra_headers {
        upsert_header_ci(headers, k, v.clone());
    }
}

/// 按协议族默认方言生成鉴权 HTTP 头（密钥自动 trim；向后兼容既有全部调用点）。
pub fn auth_headers(provider: &Provider) -> Vec<(String, String)> {
    let profile = DialectProfile::default_for(provider.provider_type);
    auth_headers_for_profile(provider, &profile)
}

/// HTTP 非 2xx 状态码 → 面向用户的中文可读提示（默认 LLM 服务商语义）。
pub fn http_failure_message(code: u16) -> String {
    crate::wire_trace::http_failure_message_for_domain(
        crate::wire_trace::HttpErrorDomain::LlmProvider,
        code,
    )
}

/// 解析 HTTP `Retry-After` 头（目前支持标准秒数形式，转为毫秒）。
pub fn parse_retry_after_ms(raw: Option<&str>) -> Option<u64> {
    raw?.trim()
        .parse::<u64>()
        .ok()
        .map(|sec| sec.saturating_mul(1000))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn provider_of(provider_type: ProviderType, api_key: &str) -> Provider {
        Provider {
            id: "p-hdr".into(),
            name: "HdrTest".into(),
            provider_type,
            api_key: api_key.into(),
            ..Default::default()
        }
    }

    #[test]
    fn auth_headers_covers_all_five_protocols_and_trims_api_key() {
        assert_eq!(
            auth_headers(&provider_of(ProviderType::OpenAI, "  sk-oai  ")),
            vec![("Authorization".to_string(), "Bearer sk-oai".to_string())]
        );
        assert_eq!(
            auth_headers(&provider_of(ProviderType::OpenAIResponses, "sk-resp")),
            vec![("Authorization".to_string(), "Bearer sk-resp".to_string())]
        );
        assert_eq!(
            auth_headers(&provider_of(ProviderType::Google, "AIza-gen")),
            vec![("x-goog-api-key".to_string(), "AIza-gen".to_string())]
        );
        assert_eq!(
            auth_headers(&provider_of(ProviderType::GeminiInteractions, "  AIza-gi ")),
            vec![("x-goog-api-key".to_string(), "AIza-gi".to_string())]
        );
        assert_eq!(
            auth_headers(&provider_of(ProviderType::Claude, "sk-ant")),
            vec![
                ("x-api-key".to_string(), "sk-ant".to_string()),
                ("anthropic-version".to_string(), ANTHROPIC_VERSION.to_string()),
            ]
        );
    }

    #[test]
    fn auth_headers_for_profile_respects_custom_auth_style_and_anthropic_version() {
        let claude = provider_of(ProviderType::Claude, "sk-ant-proxy");
        let mut profile = DialectProfile::default_for(ProviderType::Claude);
        profile.auth_style = AuthStyle::Bearer;
        profile.anthropic_version = Some("2026-10-21".to_string());

        assert_eq!(
            auth_headers_for_profile(&claude, &profile),
            vec![
                ("Authorization".to_string(), "Bearer sk-ant-proxy".to_string()),
                ("anthropic-version".to_string(), "2026-10-21".to_string()),
            ]
        );

        // 反例：Claude 方言 anthropic_version 为空白时，仍回落 ANTHROPIC_VERSION 不漏发
        profile.anthropic_version = Some("   ".to_string());
        assert_eq!(
            auth_headers_for_profile(&claude, &profile),
            vec![
                ("Authorization".to_string(), "Bearer sk-ant-proxy".to_string()),
                ("anthropic-version".to_string(), ANTHROPIC_VERSION.to_string()),
            ]
        );

        // 反例：非 Claude 协议无 anthropic_version 时不得误附 anthropic-version
        let openai = provider_of(ProviderType::OpenAI, "sk-1");
        let mut oai_prof = DialectProfile::default_for(ProviderType::OpenAI);
        oai_prof.auth_style = AuthStyle::XApiKey;
        oai_prof.anthropic_version = Some("   ".to_string());
        assert_eq!(
            auth_headers_for_profile(&openai, &oai_prof),
            vec![("x-api-key".to_string(), "sk-1".to_string())]
        );
    }

    #[test]
    fn parse_retry_after_ms_parses_seconds_and_rejects_invalid_values() {
        assert_eq!(parse_retry_after_ms(Some("5")), Some(5000));
        assert_eq!(parse_retry_after_ms(Some(" 0 ")), Some(0));
        assert_eq!(parse_retry_after_ms(None), None);
        assert_eq!(parse_retry_after_ms(Some("-1")), None);
        assert_eq!(parse_retry_after_ms(Some("invalid")), None);
    }

    #[test]
    fn merge_extra_headers_ci_deduplicates_across_casing() {
        let mut headers = vec![("Authorization".to_string(), "Bearer default".to_string())];
        let mut extra = BTreeMap::new();
        extra.insert("authorization".to_string(), "Bearer override".to_string());
        extra.insert("content-type".to_string(), "application/json; charset=utf-8".to_string());
        merge_extra_headers_ci(&mut headers, &extra);
        upsert_header_ci(&mut headers, "Content-Type", "application/json".to_string());
        assert_eq!(headers.len(), 2);
        assert_eq!(headers[0].1, "Bearer override");
        assert_eq!(headers[1].1, "application/json");
    }
}
