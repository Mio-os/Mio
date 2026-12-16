use crate::types::LlmError;
use rand::Rng;
use std::time::Duration;

/// 默认停滞看门狗阈值：首字节与流空闲统一 180s（仅测真实活性，对齐 `docs/specs/agent-limits.md`）。
pub const DEFAULT_FIRST_BYTE_TIMEOUT: Duration = Duration::from_secs(180);
pub const DEFAULT_STREAM_IDLE_TIMEOUT: Duration = Duration::from_secs(180);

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

/// 对齐 JVM `LlmRetryPolicy.classify`：
/// - 已发出任何正文/思考/工具片段 → 一律不重试；
/// - 400/401/402/403/404/422 → 直接停；
/// - 408/429/500/502/503/504 / 网络瞬断 / 超时 / 无状态码瞬态关键词 → 指数退避 + 抖动重试。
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
        LlmError::Cancelled | LlmError::InvalidUrl(_) => RetryDecision::Stop,
        LlmError::Timeout(_) | LlmError::Connect(_) | LlmError::Network(_) => {
            RetryDecision::Retry(compute_backoff(retries_so_far, None, config))
        }
        LlmError::HttpStatus {
            status_code,
            retry_after_ms,
            ..
        } => match *status_code {
            400 | 401 | 402 | 403 | 404 | 422 => RetryDecision::Stop,
            408 | 429 | 500 | 502 | 503 | 504 => {
                RetryDecision::Retry(compute_backoff(retries_so_far, *retry_after_ms, config))
            }
            _ => RetryDecision::Stop,
        },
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
            code => format!("服务端错误 {code}"),
        },
        LlmError::InvalidUrl(_) => "Base URL 格式无效".to_string(),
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
