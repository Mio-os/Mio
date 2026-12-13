//! 真实发往上游模型服务商的 HTTP 线协议抓包与脱敏工具（1:1 对齐 JVM `NetworkDebugInterceptor.kt`）。

use reqwest::header::{HeaderMap, HeaderName, HeaderValue, CONTENT_TYPE};
use serde_json::Value;
use std::collections::BTreeMap;
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};

/// 抓包响应体内存上限（256 KB，避免长流式响应撑爆内存）。
pub const MAX_WIRE_RESPONSE_BYTES: usize = 256 * 1024;
/// 非 2xx 错误响应体读取上限（64 KB，对齐 JVM `ErrorBodyPeekMaxBytes`）。
pub const MAX_ERROR_BODY_BYTES: usize = 64 * 1024;

const SENSITIVE_HEADERS: &[&str] = &[
    "authorization",
    "x-subscription-token",
    "x-api-key",
    "xi-api-key",
    "x-goog-api-key",
    "api-key",
    "proxy-authorization",
    "cookie",
];

/// 单次 LLM HTTP 请求的真实线协议快照（URL、脱敏请求头、真实 JSON 请求体、响应状态码/头/体）。
#[derive(Debug, Clone, Default)]
pub struct HttpWireTrace {
    pub method: String,
    pub url: String,
    pub request_headers: BTreeMap<String, String>,
    pub request_body: Option<String>,
    pub request_body_bytes: Option<i64>,
    pub response_code: Option<i32>,
    pub response_headers: BTreeMap<String, String>,
    pub response_body: Option<String>,
    pub response_body_truncated: bool,
    pub response_body_bytes: i64,
    pub last_byte_at: Option<i64>,
}

pub type SharedWireTrace = Arc<Mutex<HttpWireTrace>>;

/// 进程级出站 HTTP 线协议观察回调：`(完整线抓包快照, 耗时 ms, 可选错误摘要)`。
pub type WireLogObserver = Arc<dyn Fn(HttpWireTrace, i64, Option<&str>) + Send + Sync>;

impl HttpWireTrace {
    /// 开始一次新的 HTTP 尝试：重置响应字段并记录本次真实发出的线请求。
    pub fn record_request(
        &mut self,
        method: &str,
        url: &str,
        headers: &HeaderMap,
        body_bytes: &[u8],
    ) {
        self.method = method.to_string();
        self.url = url.to_string();
        self.request_headers = mask_header_map(headers);
        self.request_body_bytes = Some(body_bytes.len() as i64);
        self.request_body = Some(String::from_utf8_lossy(body_bytes).into_owned());
        self.response_code = None;
        self.response_headers.clear();
        self.response_body = None;
        self.response_body_truncated = false;
        self.response_body_bytes = 0;
        self.last_byte_at = None;
    }

    pub fn record_response_head(&mut self, status_code: u16, headers: &HeaderMap) {
        self.response_code = Some(i32::from(status_code));
        self.response_headers = mask_header_map(headers);
    }

    /// 追加原始响应体片段（带 256 KB 上限与 UTF-8 字符边界保护）。
    pub fn append_response_chunk(&mut self, chunk: &str) {
        if chunk.is_empty() {
            return;
        }
        self.response_body_bytes += chunk.len() as i64;
        self.last_byte_at = Some(now_epoch_ms());
        let buf = self.response_body.get_or_insert_with(String::new);
        if buf.len() >= MAX_WIRE_RESPONSE_BYTES {
            self.response_body_truncated = true;
            return;
        }
        let remain = MAX_WIRE_RESPONSE_BYTES - buf.len();
        if chunk.len() <= remain {
            buf.push_str(chunk);
        } else {
            let mut end = remain;
            while end > 0 && !chunk.is_char_boundary(end) {
                end -= 1;
            }
            buf.push_str(&chunk[..end]);
            self.response_body_truncated = true;
        }
    }
}

/// 构造去重后的 HTTP `HeaderMap`：
/// 使用 `HeaderMap::insert`（覆盖而非追加），彻底杜绝 `reqwest::RequestBuilder::json`
/// 与显式 `Content-Type` 叠加导致的 `Duplicate 'Content-Type' header found`（HTTP 400）。
pub fn build_dedup_json_headers(spec_headers: &[(String, String)]) -> HeaderMap {
    let mut map = HeaderMap::new();
    map.insert(CONTENT_TYPE, HeaderValue::from_static("application/json"));
    for (k, v) in spec_headers {
        if let (Ok(name), Ok(val)) = (
            HeaderName::from_bytes(k.as_bytes()),
            HeaderValue::from_str(v),
        ) {
            map.insert(name, val);
        }
    }
    map
}

/// 将 `HeaderMap` 转为按名有序且敏感头已打码的映射（1:1 对齐 JVM `NetworkDebugInterceptor`）。
pub fn mask_header_map(headers: &HeaderMap) -> BTreeMap<String, String> {
    let mut grouped: BTreeMap<String, Vec<String>> = BTreeMap::new();
    for (name, val) in headers {
        let key = name.as_str().to_string();
        let text = val.to_str().unwrap_or("<binary>").to_string();
        grouped.entry(key).or_default().push(text);
    }
    grouped
        .into_iter()
        .map(|(name, values)| {
            let joined = values.join(", ");
            let lower = name.to_ascii_lowercase();
            let final_val = if SENSITIVE_HEADERS.contains(&lower.as_str()) {
                mask_secret(&joined)
            } else {
                joined
            };
            (name, final_val)
        })
        .collect()
}

/// 从上游非 2xx 响应体中提取可读的一行错误摘要（优先解析 JSON `error.message` / `message` / `detail`）。
pub fn extract_error_detail(body: &str) -> Option<String> {
    let trimmed = body.trim();
    if trimmed.is_empty() {
        return None;
    }
    if let Ok(val) = serde_json::from_str::<Value>(trimmed) {
        let candidate = val
            .pointer("/error/message")
            .or_else(|| val.get("message"))
            .or_else(|| val.get("detail"))
            .or_else(|| val.get("error"))
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty());
        if let Some(msg) = candidate {
            return Some(truncate_chars(msg, 240));
        }
    }
    let single_line: String = trimmed
        .lines()
        .map(str::trim)
        .filter(|l| !l.is_empty())
        .collect::<Vec<_>>()
        .join(" ");
    if single_line.is_empty() {
        None
    } else {
        Some(truncate_chars(&single_line, 240))
    }
}

fn mask_secret(value: &str) -> String {
    if let Some((prefix, secret)) = value.split_once(' ') {
        format!("{prefix} {}", mask_token(secret))
    } else {
        mask_token(value)
    }
}

fn mask_token(token: &str) -> String {
    let chars: Vec<char> = token.chars().collect();
    if chars.len() <= 8 {
        "••••".to_string()
    } else {
        let tail: String = chars[chars.len() - 4..].iter().collect();
        format!("••••{tail}")
    }
}

fn truncate_chars(s: &str, max_chars: usize) -> String {
    let count = s.chars().count();
    if count <= max_chars {
        s.to_string()
    } else {
        let prefix: String = s.chars().take(max_chars).collect();
        format!("{prefix}…")
    }
}

fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}
