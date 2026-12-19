use crate::types::LlmError;
use rand::Rng;
use reqwest::header::HeaderMap;
use serde_json::Value;
use std::time::Duration;

/// 默认停滞看门狗阈值：首字节与流空闲统一 180s（仅测真实活性，对齐 `docs/specs/agent-limits.md`）。
pub const DEFAULT_FIRST_BYTE_TIMEOUT: Duration = Duration::from_secs(180);
pub const DEFAULT_STREAM_IDLE_TIMEOUT: Duration = Duration::from_secs(180);

const SPEND_LIMIT_ERROR_CODE: &str = "enforced_spend_limit_reached";

/// LLM 瞬态重试策略配置。
#[derive(Debug, Clone)]
pub struct LlmRetryConfig {
    /// 最大重试次数（总尝试 = 1 次首发 + `max_retries` 次重试）。
    pub max_retries: u32,
    pub backoff_base_ms: u64,
    pub backoff_cap_ms: u64,
    pub transient_keywords: Vec<String>,
}

impl Default for LlmRetryConfig {
    fn default() -> Self {
        Self {
            max_retries: 5,
            backoff_base_ms: 1_000,
            backoff_cap_ms: 30_000,
            transient_keywords: vec![
                "connection".into(),
                "timeout".into(),
                "timed out".into(),
                "reset".into(),
                "unavailable".into(),
                "overloaded".into(),
                "eof".into(),
                "提前断开".into(),
            ],
        }
    }
}

/// 单次重试判定结果。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RetryDecision {
    Stop,
    Retry(Duration),
}

/// 解析上游响应头 `x-should-retry`（大小写不敏感，支持 RFC 9110 逗号折叠值：
/// `"true"` → `Some(true)`，`"false"` → `Some(false)`，其余/缺失 → `None`）。
/// 若存在多个同名头或逗号折叠令牌，任意显式 `"false"` 均优先否决重试。
pub fn parse_should_retry_header(headers: &HeaderMap) -> Option<bool> {
    let mut saw_true = false;
    for val in headers.get_all("x-should-retry") {
        let Ok(raw) = val.to_str() else {
            continue;
        };
        for token in raw.split(',') {
            let trimmed = token.trim();
            if trimmed.eq_ignore_ascii_case("false") {
                return Some(false);
            }
            if trimmed.eq_ignore_ascii_case("true") {
                saw_true = true;
            }
        }
    }
    saw_true.then_some(true)
}

/// 识别 Anthropic `429 enforced_spend_limit_reached` 消费上限硬拒绝（大小写不敏感；
/// 同时覆盖 JSON `error.code`/`error.type`/`error.message`、顶层字段与原始响应文本）。
pub fn is_spend_limit_error(body: &str) -> bool {
    let trimmed = body.trim();
    if trimmed.is_empty() {
        return false;
    }
    if contains_ascii_ignore_case(trimmed, SPEND_LIMIT_ERROR_CODE) {
        return true;
    }
    let Ok(val) = serde_json::from_str::<Value>(trimmed) else {
        return false;
    };
    const POINTERS: &[&str] = &[
        "/error/code",
        "/error/type",
        "/error/message",
        "/code",
        "/type",
        "/message",
        "/detail",
    ];
    POINTERS.iter().any(|ptr| {
        val.pointer(ptr)
            .and_then(Value::as_str)
            .is_some_and(|s| contains_ascii_ignore_case(s, SPEND_LIMIT_ERROR_CODE))
    })
}

fn contains_ascii_ignore_case(haystack: &str, needle_lower: &str) -> bool {
    let n = needle_lower.len();
    if n == 0 {
        return true;
    }
    if haystack.len() < n {
        return false;
    }
    haystack
        .as_bytes()
        .windows(n)
        .any(|w| w.eq_ignore_ascii_case(needle_lower.as_bytes()))
}

/// 对齐 JVM `LlmRetryPolicy.classify`：
/// - 已发出任何正文/思考/工具片段或达最大重试次数 → 一律不重试；
/// - 429 + `enforced_spend_limit_reached` → 硬短路停（即使携带 `x-should-retry: true`）；
/// - `x-should-retry: false` → 硬短路停（优先于 529/429/500 状态码）；
/// - `x-should-retry: true` → 退避重试；
/// - 400/401/402/403/404/422 → 直接停；
/// - 408/429/500/502/503/504/529 / 网络瞬断 / 超时 / 无状态码瞬态关键词 → 指数退避 + 抖动重试。
pub fn classify_retry(
    err: &LlmError,
    emitted_content: bool,
    retries_so_far: u32,
    config: &LlmRetryConfig,
) -> RetryDecision {
    if emitted_content || retries_so_far >= config.max_retries {
        return RetryDecision::Stop;
    }

    match err {
        LlmError::Cancelled | LlmError::InvalidUrl(_) | LlmError::UnsupportedTransport(_) => {
            RetryDecision::Stop
        }
        LlmError::Timeout(_) | LlmError::Connect(_) | LlmError::Network(_) => {
            RetryDecision::Retry(compute_backoff(retries_so_far, None, config))
        }
        LlmError::HttpStatus {
            status_code,
            message,
            retry_after_ms,
            should_retry,
            body,
        } => {
            if *status_code == 429
                && (body.as_deref().is_some_and(is_spend_limit_error)
                    || is_spend_limit_error(message))
            {
                return RetryDecision::Stop;
            }
            match *should_retry {
                Some(false) => RetryDecision::Stop,
                Some(true) => {
                    RetryDecision::Retry(compute_backoff(retries_so_far, *retry_after_ms, config))
                }
                None => match *status_code {
                    400 | 401 | 402 | 403 | 404 | 422 => RetryDecision::Stop,
                    408 | 429 | 500 | 502 | 503 | 504 | 529 => RetryDecision::Retry(
                        compute_backoff(retries_so_far, *retry_after_ms, config),
                    ),
                    _ => RetryDecision::Stop,
                },
            }
        }
        LlmError::Protocol(msg) => {
            let lower = msg.to_ascii_lowercase();
            if config
                .transient_keywords
                .iter()
                .any(|kw| lower.contains(&kw.to_ascii_lowercase()))
            {
                RetryDecision::Retry(compute_backoff(retries_so_far, None, config))
            } else {
                RetryDecision::Stop
            }
        }
    }
}

/// 面向 UI 展示的中文重试原因（与 JVM `LlmRetryPolicy.reasonOf` 对齐）。
pub fn retry_reason(err: &LlmError) -> String {
    match err {
        LlmError::HttpStatus { status_code, .. } => match *status_code {
            429 => "429 请求过频".to_string(),
            408 => "408 请求超时".to_string(),
            529 => "529 服务过载".to_string(),
            code => format!("服务端错误 {code}"),
        },
        LlmError::InvalidUrl(_) => "Base URL 格式无效".to_string(),
        LlmError::UnsupportedTransport(_) => "传输模式不受支持".to_string(),
        LlmError::Timeout(_) => "请求超时".to_string(),
        LlmError::Connect(_) => "无法连接服务器".to_string(),
        LlmError::Network(_) => "网络断开".to_string(),
        LlmError::Protocol(_) => "网络瞬断".to_string(),
        LlmError::Cancelled => "请求已取消".to_string(),
    }
}

/// 指数退避：`base * 2^n` + `70%~130%` 随机抖动；`Retry-After` 在场时取较大值。
fn compute_backoff(retries_so_far: u32, retry_after_ms: Option<u64>, config: &LlmRetryConfig) -> Duration {
    let shift = retries_so_far.min(20);
    let exp = config
        .backoff_base_ms
        .saturating_mul(1u64 << shift)
        .min(config.backoff_cap_ms);
    let ra = retry_after_ms.unwrap_or(0);
    let raw = exp.max(ra);
    let jitter_pct: u64 = rand::rng().random_range(70..=130);
    let jittered = raw.saturating_mul(jitter_pct) / 100;
    let cap = config.backoff_cap_ms.max(ra);
    Duration::from_millis(jittered.min(cap))
}

#[cfg(test)]
mod tests {
    use super::*;
    use reqwest::header::HeaderValue;

    fn http_err(
        status_code: u16,
        message: &str,
        retry_after_ms: Option<u64>,
        should_retry: Option<bool>,
        body: Option<&str>,
    ) -> LlmError {
        LlmError::HttpStatus {
            status_code,
            message: message.into(),
            retry_after_ms,
            should_retry,
            body: body.map(ToOwned::to_owned),
        }
    }

    #[test]
    fn parse_should_retry_header_handles_case_whitespace_invalid_and_conflict() {
        let empty = HeaderMap::new();
        assert_eq!(parse_should_retry_header(&empty), None);

        for raw in ["true", "TRUE", " True "] {
            let mut h = HeaderMap::new();
            h.insert("x-should-retry", HeaderValue::from_str(raw).unwrap());
            assert_eq!(parse_should_retry_header(&h), Some(true), "raw={raw:?}");
        }

        for raw in ["false", "FALSE", " False "] {
            let mut h = HeaderMap::new();
            h.insert("x-should-retry", HeaderValue::from_str(raw).unwrap());
            assert_eq!(parse_should_retry_header(&h), Some(false), "raw={raw:?}");
        }

        for raw in ["", "1", "0", "yes", "no", "maybe"] {
            let mut h = HeaderMap::new();
            h.insert("x-should-retry", HeaderValue::from_str(raw).unwrap());
            assert_eq!(parse_should_retry_header(&h), None, "raw={raw:?}");
        }

        // 反例防护：同名多头含 true 与 false 时，false 必须优先否决
        let mut mixed = HeaderMap::new();
        mixed.append("x-should-retry", HeaderValue::from_static("true"));
        mixed.append("x-should-retry", HeaderValue::from_static("false"));
        assert_eq!(parse_should_retry_header(&mixed), Some(false));

        // RFC 9110 逗号折叠头：任意 false 优先否决，杂项令牌不影响有效布尔令牌
        for (raw, expected) in [
            ("true, false", Some(false)),
            ("false, true", Some(false)),
            ("maybe, true", Some(true)),
            ("maybe, false", Some(false)),
        ] {
            let mut h = HeaderMap::new();
            h.insert("x-should-retry", HeaderValue::from_str(raw).unwrap());
            assert_eq!(parse_should_retry_header(&h), expected, "raw={raw:?}");
        }
    }

    #[test]
    fn is_spend_limit_error_detects_json_fields_and_raw_body_case_insensitively() {
        assert!(is_spend_limit_error(
            r#"{"type":"error","error":{"type":"rate_limit_error","code":"enforced_spend_limit_reached","message":"spend limit"}}"#
        ));
        assert!(is_spend_limit_error(
            r#"{"type":"error","error":{"type":"ENFORCED_SPEND_LIMIT_REACHED","message":"limit"}}"#
        ));
        assert!(is_spend_limit_error(
            r#"{"error":{"message":"Account hit Enforced_Spend_Limit_Reached"}}"#
        ));
        assert!(is_spend_limit_error(
            r#"{"error":{"code":"\u0065nforced_spend_limit_reached"}}"#
        ));
        assert!(is_spend_limit_error("upstream: enforced_spend_limit_reached"));

        // 反例：普通限流与空文本不得误判为消费上限硬拒绝
        assert!(!is_spend_limit_error(""));
        assert!(!is_spend_limit_error("   "));
        assert!(!is_spend_limit_error(
            r#"{"type":"error","error":{"type":"rate_limit_error","message":"Number of request tokens exceeded"}}"#
        ));
    }

    #[test]
    fn classify_retry_529_retries_with_backoff_and_respects_retry_after() {
        let cfg = LlmRetryConfig::default();

        let err_529 = http_err(529, "overloaded", None, None, None);
        match classify_retry(&err_529, false, 0, &cfg) {
            RetryDecision::Retry(d) => {
                assert!(
                    d >= Duration::from_millis(700) && d <= Duration::from_millis(1300),
                    "expected jittered 1s backoff for 529, got {d:?}"
                );
            }
            RetryDecision::Stop => panic!("529 without x-should-retry must retry"),
        }
        assert_eq!(retry_reason(&err_529), "529 服务过载");

        let err_529_ra = http_err(529, "overloaded", Some(5000), None, None);
        match classify_retry(&err_529_ra, false, 0, &cfg) {
            RetryDecision::Retry(d) => {
                assert!(
                    d >= Duration::from_millis(3500) && d <= Duration::from_millis(6500),
                    "529 must respect Retry-After=5000ms, got {d:?}"
                );
            }
            RetryDecision::Stop => panic!("529 with Retry-After must retry"),
        }
    }

    #[test]
    fn classify_retry_should_retry_false_vetoes_retryable_status_codes() {
        let cfg = LlmRetryConfig::default();
        for code in [408, 429, 500, 502, 503, 504, 529] {
            let err = http_err(code, "transient", Some(1000), Some(false), None);
            assert_eq!(
                classify_retry(&err, false, 0, &cfg),
                RetryDecision::Stop,
                "x-should-retry: false must hard-veto HTTP {code}"
            );
        }
    }

    #[test]
    fn classify_retry_429_spend_limit_vetoes_even_with_should_retry_true() {
        let cfg = LlmRetryConfig::default();
        let spend_json = r#"{"type":"error","error":{"type":"rate_limit_error","code":"enforced_spend_limit_reached","message":"spend limit"}}"#;

        // 原始响应体含 enforced_spend_limit_reached，即便 message 已被 format_http_error 剥离 code 且带 x-should-retry: true，仍硬短路
        let err_in_body = http_err(
            429,
            "触发限流（429）：请求过频或余额不足，请稍后重试：spend limit",
            Some(1000),
            Some(true),
            Some(spend_json),
        );
        assert_eq!(
            classify_retry(&err_in_body, false, 0, &cfg),
            RetryDecision::Stop
        );

        // message 本身含 enforced_spend_limit_reached（即使 body 为 None）也必须硬短路
        let err_in_msg = http_err(
            429,
            "429 enforced_spend_limit_reached",
            None,
            Some(true),
            None,
        );
        assert_eq!(
            classify_retry(&err_in_msg, false, 0, &cfg),
            RetryDecision::Stop
        );

        // 正例对照：普通 429 + x-should-retry: true 正常重试，非默认重试码（如 409）带 x-should-retry: true 也允许重试
        let normal_429 = http_err(
            429,
            "触发限流（429）",
            None,
            Some(true),
            Some(r#"{"type":"error","error":{"type":"rate_limit_error","message":"rpm"}}"#),
        );
        assert!(matches!(
            classify_retry(&normal_429, false, 0, &cfg),
            RetryDecision::Retry(_)
        ));
        let err_409_retry = http_err(409, "conflict", None, Some(true), None);
        assert!(matches!(
            classify_retry(&err_409_retry, false, 0, &cfg),
            RetryDecision::Retry(_)
        ));

        // 边界守卫：已发出内容或耗尽次数时，x-should-retry: true 也不得突破停止门禁
        assert_eq!(
            classify_retry(&normal_429, true, 0, &cfg),
            RetryDecision::Stop
        );
        assert_eq!(
            classify_retry(&normal_429, false, cfg.max_retries, &cfg),
            RetryDecision::Stop
        );

        let unsupported = LlmError::UnsupportedTransport("ws disabled".into());
        assert_eq!(
            classify_retry(&unsupported, false, 0, &cfg),
            RetryDecision::Stop
        );
        assert_eq!(retry_reason(&unsupported), "传输模式不受支持");
    }
}
