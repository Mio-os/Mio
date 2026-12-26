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

/// 单次 LLM / 出站 HTTP 请求的真实线协议快照（URL、脱敏请求头、真实请求体、响应状态码/头/体）。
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
    /// 开始一次新的 HTTP 尝试：重置响应字段并记录本次真实发出的线请求（带请求体）。
    pub fn record_request(
        &mut self,
        method: &str,
        url: &str,
        headers: &HeaderMap,
        body_bytes: &[u8],
    ) {
        self.record_request_opt_body(method, url, headers, Some(body_bytes));
    }

    /// 开始一次新的 HTTP 尝试：支持无请求体（如 `GET` / `HEAD` / `DELETE`）及二进制载荷摘要。
    pub fn record_request_opt_body(
        &mut self,
        method: &str,
        url: &str,
        headers: &HeaderMap,
        body_bytes: Option<&[u8]>,
    ) {
        self.method = method.to_string();
        self.url = mask_sensitive_url(url);
        self.request_headers = mask_header_map(headers);
        let content_type = headers.get(CONTENT_TYPE).and_then(|v| v.to_str().ok());
        match body_bytes {
            Some(bytes) => {
                self.request_body_bytes = Some(bytes.len() as i64);
                self.request_body = Some(summarize_wire_body(bytes, content_type));
            }
            None => {
                self.request_body_bytes = None;
                self.request_body = None;
            }
        }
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

    /// 记录非文本二进制响应体元数据（对齐 JVM `NetworkDebugInterceptor`：不往正文栏灌乱码，保留真实字节数与到达时刻）。
    pub fn record_binary_response_bytes(&mut self, len: usize) {
        if len > 0 {
            self.response_body_bytes += len as i64;
            self.last_byte_at = Some(now_epoch_ms());
        }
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

/// 上游非 2xx JSON 响应体中按优先级探测的可读错误文本路径（覆盖 OpenAI / Claude / Gemini 数组 / FastAPI / OAuth / 国内大模型常见格式）。
const JSON_ERROR_POINTERS: &[&str] = &[
    "/error/message",
    "/0/error/message",
    "/error/detail",
    "/error/msg",
    "/error/error_description",
    "/message",
    "/detail",
    "/detail/0/msg",
    "/error_description",
    "/error_msg",
    "/msg",
    "/error",
];

/// 判断文本是否以常见 HTML/XML 错误页标记开头（防网关 502/504 整页 HTML 透传至用户横幅）。
fn looks_like_markup(trimmed: &str) -> bool {
    if !trimmed.starts_with('<') {
        return false;
    }
    let lower: String = trimmed.chars().take(32).flat_map(char::to_lowercase).collect();
    if lower.starts_with("<?xml") {
        return true;
    }
    if let Some(rest) = lower.strip_prefix("<!doctype") {
        if rest.starts_with(char::is_whitespace) && rest.trim_start().starts_with("html") {
            return true;
        }
    }
    for tag in ["<html", "<head", "<body", "<div", "<p", "<h1", "<title"] {
        if let Some(rest) = lower.strip_prefix(tag) {
            if rest.is_empty()
                || rest.starts_with('>')
                || rest.starts_with('/')
                || rest.starts_with(char::is_whitespace)
            {
                return true;
            }
        }
    }
    false
}

/// 判断非法/被截断的响应体是否形似截断 JSON 对象或数组（如 64 KiB 封顶截断后的 `{"error":...` / `[{"error":...`）。
fn looks_like_truncated_json(trimmed: &str) -> bool {
    if let Some(rest) = trimmed.strip_prefix('{') {
        let inner = rest.trim_start();
        return inner.is_empty() || inner.starts_with('"') || inner.starts_with('}');
    }
    if let Some(rest) = trimmed.strip_prefix('[') {
        let inner = rest.trim_start();
        if let Some(obj) = inner.strip_prefix('{') {
            let obj_inner = obj.trim_start();
            return obj_inner.is_empty()
                || obj_inner.starts_with('"')
                || obj_inner.starts_with('}');
        }
        return inner.is_empty() || inner.starts_with(']');
    }
    false
}

fn sanitize_single_line(text: &str) -> Option<String> {
    let single_line: String = text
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

/// 从上游非 2xx 响应体中提取可读的一行错误摘要（≤ 240 字符，超长带 `…`）。
///
/// 严格守卫：
/// - 优先解析 JSON 错误字段（`/error/message`、`/0/error/message`、`/error/detail`、`/error/msg`、
///   `/error/error_description`、`/message`、`/detail`、`/detail/0/msg`、`/error_description`、`/error_msg`、`/msg`、字符串 `/error`）；
/// - HTML/XML 页面、缺少可读字符串字段的 JSON 对象/数组、以及截断 JSON（`{"...` / `[{"...`）一律返回 `None`，绝不裸露原始报文。
pub fn extract_error_detail(body: &str) -> Option<String> {
    let trimmed = body.trim();
    if trimmed.is_empty() || looks_like_markup(trimmed) {
        return None;
    }
    if let Ok(val) = serde_json::from_str::<Value>(trimmed) {
        return match val {
            Value::Object(_) | Value::Array(_) => {
                for ptr in JSON_ERROR_POINTERS {
                    if let Some(s) = val
                        .pointer(ptr)
                        .and_then(Value::as_str)
                        .map(str::trim)
                        .filter(|s| !s.is_empty())
                    {
                        if !looks_like_markup(s) && !looks_like_truncated_json(s) {
                            return sanitize_single_line(s);
                        }
                    }
                }
                None
            }
            Value::String(s) => {
                let s = s.trim();
                if s.is_empty() || looks_like_markup(s) || looks_like_truncated_json(s) {
                    None
                } else {
                    sanitize_single_line(s)
                }
            }
            Value::Null | Value::Bool(_) | Value::Number(_) => None,
        };
    }
    if looks_like_truncated_json(trimmed) {
        return None;
    }
    sanitize_single_line(trimmed)
}

/// 上游 HTTP 非 2xx 错误提示的业务域（防止 MCP / OAuth 等非大模型出站调用误套
/// 「模型 ID / API 密钥 / 提供商设置 / 余额不足」等 LLM 专属文案）。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum HttpErrorDomain {
    /// 大模型 / 嵌入 / 精排 / 语音 / 多模态服务商。
    LlmProvider,
    /// MCP 服务（Streamable HTTP / Legacy SSE）。
    McpServer,
    /// MCP OAuth 2.1 发现、动态客户端注册与令牌交换/刷新。
    OAuth,
}

/// 按业务域将上游 HTTP 非 2xx 状态码映射为面向用户的中文可读基础提示。
pub fn http_failure_message_for_domain(domain: HttpErrorDomain, code: u16) -> String {
    match domain {
        HttpErrorDomain::LlmProvider => match code {
            400 => "请求被拒绝（400）：请求参数不符合服务端要求".to_string(),
            401 => "认证失败（401）：API 密钥无效或已过期，请检查提供商设置".to_string(),
            403 => "无访问权限（403）：密钥被拒绝或无权访问该模型".to_string(),
            404 => "接口不存在（404）：请检查基础地址与模型 ID".to_string(),
            429 => "触发限流（429）：请求过频或余额不足，请稍后重试".to_string(),
            500..=599 => format!("服务端错误（{code}）：服务暂时不可用，请稍后重试"),
            _ => format!("请求失败（{code}）"),
        },
        HttpErrorDomain::McpServer => match code {
            400 => "MCP 请求被拒绝（400）：请求参数不符合服务端要求".to_string(),
            401 => "MCP 认证失败（401）：凭据无效或已过期，请检查 OAuth 授权或自定义请求头"
                .to_string(),
            403 => {
                "MCP 无访问权限（403）：当前凭据被拒绝，请检查 OAuth 授权或自定义请求头".to_string()
            }
            404 => "MCP 接口不存在（404）：请检查 MCP 服务 URL 与路径是否正确".to_string(),
            429 => "MCP 触发限流（429）：请求过于频繁，请稍后重试".to_string(),
            500..=599 => format!("MCP 服务端错误（{code}）：服务暂时不可用，请稍后重试"),
            _ => format!("MCP 请求失败（{code}）"),
        },
        HttpErrorDomain::OAuth => match code {
            400 => "OAuth 请求被拒绝（400）：请求参数不符合授权服务端要求".to_string(),
            401 => "OAuth 认证失败（401）：授权凭据无效或已过期，请重新发起 OAuth 授权".to_string(),
            403 => "OAuth 无访问权限（403）：当前请求被授权服务拒绝，请检查 OAuth 授权配置"
                .to_string(),
            404 => "OAuth 接口不存在（404）：请检查 MCP 服务 URL 或授权端点地址".to_string(),
            429 => "OAuth 触发限流（429）：请求过于频繁，请稍后重试".to_string(),
            500..=599 => format!("OAuth 服务端错误（{code}）：授权服务暂时不可用，请稍后重试"),
            _ => format!("OAuth 请求失败（{code}）"),
        },
    }
}

/// 按业务域将上游非 2xx HTTP 状态码与原始响应体格式化为面向用户的中文可读错误文案（全仓唯一收口原语）。
pub fn format_http_error_for_domain(domain: HttpErrorDomain, code: u16, body: &str) -> String {
    let base = http_failure_message_for_domain(domain, code);
    match extract_error_detail(body) {
        Some(detail) => format!("{base}：{detail}"),
        None => base,
    }
}

/// 将 LLM 服务商非 2xx HTTP 状态码与原始响应体格式化为面向用户的中文可读错误文案
/// （等价于 `format_http_error_for_domain(HttpErrorDomain::LlmProvider, code, body)`）。
pub fn format_http_error(code: u16, body: &str) -> String {
    format_http_error_for_domain(HttpErrorDomain::LlmProvider, code, body)
}

const EXACT_SENSITIVE_QUERY_KEYS: &[&str] = &[
    "key",
    "apikey",
    "api_key",
    "api-key",
    "x-api-key",
    "x-goog-api-key",
    "token",
    "access_token",
    "refresh_token",
    "id_token",
    "auth_token",
    "private_token",
    "session_token",
    "auth",
    "secret",
    "client_secret",
    "password",
    "passwd",
    "pwd",
    "sig",
    "signature",
    "x-amz-signature",
    "x-amz-security-token",
    "x-amz-credential",
];

fn is_sensitive_query_key(decoded_key: &str) -> bool {
    let key = decoded_key.trim().to_ascii_lowercase();
    if key.is_empty() {
        return false;
    }
    if EXACT_SENSITIVE_QUERY_KEYS.contains(&key.as_str()) {
        return true;
    }
    key.ends_with("_key")
        || key.ends_with("-key")
        || key.ends_with("apikey")
        || key.contains("secret")
        || key.contains("token")
        || key.contains("password")
        || key.contains("passwd")
        || key.contains("signature")
        || key.contains("credential")
}

/// 供抓包面板展示的 URL 脱敏：基于 `reqwest::Url::parse` 结构化清除 `userinfo` 与 `fragment`，
/// 并对（含 percent-encoding 的）敏感查询参数打码，保留非敏感参数便于开发者排障。
/// 当 URL 无法被解析（例如非法端口）时，仍兜底剥离查询串、fragment 与 authority 中的 `userinfo@`。
pub fn mask_sensitive_url(raw: &str) -> String {
    let Ok(mut url) = reqwest::Url::parse(raw) else {
        return redact_unparsed_url(raw);
    };
    let had_userinfo = !url.username().is_empty() || url.password().is_some();
    if had_userinfo
        && (url.path().contains('@')
            || url.query().is_some_and(|q| q.contains('@'))
            || url.fragment().is_some_and(|f| f.contains('@')))
    {
        return "<redacted-url>".to_string();
    }
    if url.set_username("").is_err() || url.set_password(None).is_err() {
        return "<redacted-url>".to_string();
    }
    let pairs: Vec<String> = url
        .query_pairs()
        .map(|(k, v)| {
            if is_sensitive_query_key(&k) {
                format!("{k}={}", mask_token(&v))
            } else {
                format!("{k}={v}")
            }
        })
        .collect();
    url.set_query(None);
    url.set_fragment(None);
    if pairs.is_empty() {
        url.into()
    } else {
        format!("{}?{}", url.as_str(), pairs.join("&"))
    }
}

fn redact_unparsed_url(raw: &str) -> String {
    let base = raw.split(['?', '#']).next().unwrap_or("");
    let suffix = &raw[base.len()..];
    if let Some(scheme_end) = base.find("://") {
        let scheme = &base[..scheme_end];
        let rest = &base[scheme_end + 3..];
        let (authority, path) = match rest.find(['/', '\\']) {
            Some(idx) => (&rest[..idx], &rest[idx..]),
            None => (rest, ""),
        };
        if let Some((_, host_port)) = authority.rsplit_once('@') {
            if host_port.is_empty()
                || scheme.contains('@')
                || path.contains('@')
                || suffix.contains('@')
            {
                return "<redacted-url>".to_string();
            }
            return format!("{scheme}://{host_port}{path}");
        }
        if raw.contains('@') {
            return "<redacted-url>".to_string();
        }
        base.to_string()
    } else if raw.contains('@') {
        "<redacted-url>".to_string()
    } else {
        base.to_string()
    }
}

/// 判断 Content-Type 是否适合直接作为文本抓包展示（对齐 JVM `NetworkDebugInterceptor.isTextualContentType`）。
pub fn is_textual_content_type(content_type: Option<&str>) -> bool {
    let Some(raw) = content_type else {
        return true;
    };
    let media = raw
        .split(';')
        .next()
        .unwrap_or("")
        .trim()
        .to_ascii_lowercase();
    if media.is_empty() {
        return true;
    }
    media.starts_with("text/")
        || media.contains("json")
        || media.contains("xml")
        || media.contains("javascript")
        || media.contains("ecmascript")
        || media.contains("x-www-form-urlencoded")
        || media.contains("event-stream")
}

fn summarize_wire_body(bytes: &[u8], content_type: Option<&str>) -> String {
    if bytes.is_empty() {
        return String::new();
    }
    if !is_textual_content_type(content_type) {
        let media = content_type
            .and_then(|ct| ct.split(';').next())
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .unwrap_or("application/octet-stream");
        return format!("<binary {media}, {} bytes>", bytes.len());
    }
    if bytes.len() <= MAX_WIRE_RESPONSE_BYTES {
        return String::from_utf8_lossy(bytes).into_owned();
    }
    let lossy = String::from_utf8_lossy(&bytes[..MAX_WIRE_RESPONSE_BYTES]);
    format!("{lossy}… ({} bytes total)", bytes.len())
}

fn mask_secret(value: &str) -> String {
    if let Some((prefix, secret)) = value.split_once(' ') {
        format!("{prefix} {}", mask_token(secret))
    } else {
        mask_token(value)
    }
}

fn mask_token(token: &str) -> String {
    mio_model::mask_secret_token(token)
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn extract_error_detail_parses_all_canonical_json_fields_and_plain_text() {
        let cases = [
            (
                r#"{"error":{"message":"Injected Mock HTTP 500 on /v1/models","type":"mock_fault"}}"#,
                "Injected Mock HTTP 500 on /v1/models",
            ),
            (
                r#"[{"error":{"code":429,"message":"Gemini array quota exceeded"}}]"#,
                "Gemini array quota exceeded",
            ),
            (r#"{"error":{"detail":"nested detail err"}}"#, "nested detail err"),
            (r#"{"error":{"msg":"nested msg err"}}"#, "nested msg err"),
            (
                r#"{"error":{"error_description":"nested oauth err"}}"#,
                "nested oauth err",
            ),
            (r#"{"message":"top message err"}"#, "top message err"),
            (r#"{"detail":"fastapi detail err"}"#, "fastapi detail err"),
            (
                r#"{"detail":[{"loc":["body","model"],"msg":"field required","type":"value_error.missing"}]}"#,
                "field required",
            ),
            (
                r#"{"error":"invalid_client","error_description":"Client auth failed"}"#,
                "Client auth failed",
            ),
            (r#"{"error_msg":"vendor error_msg"}"#, "vendor error_msg"),
            (r#"{"msg":"vendor msg"}"#, "vendor msg"),
            (r#"{"error":"rate_limit_exceeded"}"#, "rate_limit_exceeded"),
            (
                "  Upstream overloaded \n\n  please retry  ",
                "Upstream overloaded please retry",
            ),
            ("Unauthorized", "Unauthorized"),
            ("[ERROR] upstream overloaded", "[ERROR] upstream overloaded"),
        ];
        for (raw, expected) in cases {
            assert_eq!(
                extract_error_detail(raw).as_deref(),
                Some(expected),
                "raw={raw}"
            );
        }

        // 超长纯文本按 240 字符截断并附省略号
        let long_plain = "a".repeat(260);
        let detail = extract_error_detail(&long_plain).expect("plain text must extract");
        assert_eq!(detail.chars().count(), 241);
        assert!(detail.ends_with('…'));
    }

    #[test]
    fn extract_error_detail_rejects_html_xml_opaque_and_truncated_json() {
        let forbidden = [
            "",
            "   \n\t  ",
            "<!DOCTYPE html><html><body>502 Bad Gateway</body></html>",
            "<!doctype   html><title>Error</title>",
            "<html><head><title>500</title></head><body>Oops</body></html>",
            "<head><title>Bad Gateway</title></head>",
            "<body>Service Unavailable</body>",
            "<div class=\"err\">500</div>",
            "<p>Server Error</p>",
            "<h1>502 Bad Gateway</h1>",
            "<title>504 Gateway Time-out</title>",
            r#"<?xml version="1.0" encoding="UTF-8"?><Error><Code>AccessDenied</Code></Error>"#,
            r#"{"error":{"type":"mock_fault","code":500}}"#,
            r#"{"code":500,"retryable":false}"#,
            r#"{"detail":[{"type":"value_error.missing"}]}"#,
            r#"[{"code":500}]"#,
            r#"{}"#,
            r#"[]"#,
            r#"{"error":{"message":500}}"#,
            r#"{"error":{"message":"   "}}"#,
            r#"null"#,
            r#"500"#,
            r#"true"#,
            r#"{"error":{"type":"big""#,
            "{\n  \"error\": {\"code\": 500",
            r#"[{"error":"#,
            "[\n  {\"error\": {\"message\": \"cut",
            r#"{"error":{"message":"<!DOCTYPE html><html>502</html>"}}"#,
        ];
        for raw in forbidden {
            assert_eq!(
                extract_error_detail(raw),
                None,
                "must NOT leak raw payload for input: {raw:?}"
            );
        }
    }

    #[test]
    fn format_http_error_formats_chinese_status_without_raw_json_or_html() {
        let body_500 =
            r#"{"error":{"message":"Injected Mock HTTP 500 on /v1/models","type":"mock_fault"}}"#;
        assert_eq!(
            format_http_error(500, body_500),
            "服务端错误（500）：服务暂时不可用，请稍后重试：Injected Mock HTTP 500 on /v1/models"
        );

        let body_429 = r#"{"error":{"message":"Injected Mock Rate Limit 429 on /v1/models","type":"rate_limit_error"}}"#;
        assert_eq!(
            format_http_error(429, body_429),
            "触发限流（429）：请求过频或余额不足，请稍后重试：Injected Mock Rate Limit 429 on /v1/models"
        );

        let opaque = r#"{"error":{"type":"mock_fault","code":500}}"#;
        let msg_opaque = format_http_error(500, opaque);
        assert_eq!(msg_opaque, "服务端错误（500）：服务暂时不可用，请稍后重试");
        assert!(!msg_opaque.contains('{') && !msg_opaque.contains("mock_fault"));

        let html = "<!DOCTYPE html><html><body>502 Bad Gateway</body></html>";
        let msg_html = format_http_error(502, html);
        assert_eq!(msg_html, "服务端错误（502）：服务暂时不可用，请稍后重试");
        assert!(!msg_html.contains('<'));

        assert_eq!(
            format_http_error(401, r#"{"error":{"type":"auth_fail"}}"#),
            "认证失败（401）：API 密钥无效或已过期，请检查提供商设置"
        );
        assert_eq!(
            format_http_error(404, ""),
            "接口不存在（404）：请检查基础地址与模型 ID"
        );
    }

    #[test]
    fn format_http_error_for_domain_isolates_mcp_and_oauth_copy_from_llm_terms() {
        const FORBIDDEN_LLM_TERMS: &[&str] = &[
            "模型 ID",
            "API 密钥",
            "提供商设置",
            "该模型",
            "余额不足",
        ];

        // MCP 域精确文案覆盖（400/401/403/404/429/500/502/418）
        assert_eq!(
            format_http_error_for_domain(
                HttpErrorDomain::McpServer,
                404,
                "Unknown POST path: /mcp"
            ),
            "MCP 接口不存在（404）：请检查 MCP 服务 URL 与路径是否正确：Unknown POST path: /mcp"
        );
        assert_eq!(
            format_http_error_for_domain(HttpErrorDomain::McpServer, 401, ""),
            "MCP 认证失败（401）：凭据无效或已过期，请检查 OAuth 授权或自定义请求头"
        );
        assert_eq!(
            format_http_error_for_domain(HttpErrorDomain::McpServer, 403, ""),
            "MCP 无访问权限（403）：当前凭据被拒绝，请检查 OAuth 授权或自定义请求头"
        );
        assert_eq!(
            format_http_error_for_domain(HttpErrorDomain::McpServer, 429, ""),
            "MCP 触发限流（429）：请求过于频繁，请稍后重试"
        );
        assert_eq!(
            format_http_error_for_domain(HttpErrorDomain::McpServer, 400, ""),
            "MCP 请求被拒绝（400）：请求参数不符合服务端要求"
        );
        assert_eq!(
            format_http_error_for_domain(
                HttpErrorDomain::McpServer,
                500,
                r#"{"error":{"type":"mock_fault","code":500}}"#
            ),
            "MCP 服务端错误（500）：服务暂时不可用，请稍后重试"
        );
        assert_eq!(
            format_http_error_for_domain(
                HttpErrorDomain::McpServer,
                502,
                "<!DOCTYPE html><html><body>502 Bad Gateway</body></html>"
            ),
            "MCP 服务端错误（502）：服务暂时不可用，请稍后重试"
        );
        assert_eq!(
            format_http_error_for_domain(
                HttpErrorDomain::McpServer,
                500,
                r#"{"error":{"type":"truncated""#
            ),
            "MCP 服务端错误（500）：服务暂时不可用，请稍后重试"
        );
        assert_eq!(
            format_http_error_for_domain(HttpErrorDomain::McpServer, 418, ""),
            "MCP 请求失败（418）"
        );

        // OAuth 域精确文案覆盖（400/401/403/404/429/500/502/418）
        assert_eq!(
            format_http_error_for_domain(HttpErrorDomain::OAuth, 404, ""),
            "OAuth 接口不存在（404）：请检查 MCP 服务 URL 或授权端点地址"
        );
        assert_eq!(
            format_http_error_for_domain(
                HttpErrorDomain::OAuth,
                401,
                r#"{"error":"invalid_token","error_description":"Token expired"}"#
            ),
            "OAuth 认证失败（401）：授权凭据无效或已过期，请重新发起 OAuth 授权：Token expired"
        );
        assert_eq!(
            format_http_error_for_domain(HttpErrorDomain::OAuth, 403, ""),
            "OAuth 无访问权限（403）：当前请求被授权服务拒绝，请检查 OAuth 授权配置"
        );
        assert_eq!(
            format_http_error_for_domain(HttpErrorDomain::OAuth, 429, ""),
            "OAuth 触发限流（429）：请求过于频繁，请稍后重试"
        );
        assert_eq!(
            format_http_error_for_domain(HttpErrorDomain::OAuth, 400, ""),
            "OAuth 请求被拒绝（400）：请求参数不符合授权服务端要求"
        );
        assert_eq!(
            format_http_error_for_domain(
                HttpErrorDomain::OAuth,
                502,
                "<html><body>Bad Gateway</body></html>"
            ),
            "OAuth 服务端错误（502）：授权服务暂时不可用，请稍后重试"
        );

        // 反例全量扫测：MCP 与 OAuth 任意状态码绝不混入 LLM 术语，且绝不泄露原始 JSON/HTML
        for domain in [HttpErrorDomain::McpServer, HttpErrorDomain::OAuth] {
            for code in [400, 401, 403, 404, 429, 500, 502, 503, 418] {
                for body in [
                    "",
                    r#"{"error":{"type":"mock_fault","code":500}}"#,
                    "<!DOCTYPE html><html><body>502</body></html>",
                    r#"{"error":{"type":"cut""#,
                ] {
                    let msg = format_http_error_for_domain(domain, code, body);
                    for term in FORBIDDEN_LLM_TERMS {
                        assert!(
                            !msg.contains(term),
                            "domain={domain:?} code={code} leaked LLM term {term:?}: {msg}"
                        );
                    }
                    assert!(
                        !msg.contains('{') && !msg.contains('<'),
                        "domain={domain:?} code={code} leaked raw markup/json: {msg}"
                    );
                }
            }
        }
    }

    #[test]
    fn mask_sensitive_url_scrubs_userinfo_fragment_and_encoded_secret_params() {
        assert_eq!(
            mask_sensitive_url("http://alice:SuperSecretPass@proxy.local:8080/api"),
            "http://proxy.local:8080/api"
        );
        let masked = mask_sensitive_url(
            "https://api.example.com/v1?api%5Fkey=sk-1234567890abcd&%6bey=short&client_secret=cs_abcdefghij&max-keys=100&q=hello#access_token=frag_secret",
        );
        assert!(!masked.contains("sk-1234567890abcd"), "encoded api_key leaked: {masked}");
        assert!(!masked.contains("=short"), "encoded key leaked: {masked}");
        assert!(!masked.contains("cs_abcdefghij"), "client_secret leaked: {masked}");
        assert!(!masked.contains("frag_secret"), "fragment leaked: {masked}");
        assert!(masked.contains("api_key=••••abcd"), "expected tail-4 mask: {masked}");
        assert!(masked.contains("max-keys=100"), "non-sensitive max-keys must stay: {masked}");
        assert!(masked.contains("q=hello"), "non-sensitive query must stay: {masked}");
    }

    #[test]
    fn mask_sensitive_url_redacts_userinfo_even_when_url_parse_fails() {
        let masked =
            mask_sensitive_url("http://alice:SuperSecret@proxy.local:99999/api?key=1#frag");
        assert!(!masked.contains("SuperSecret"), "password leaked: {masked}");
        assert!(!masked.contains("alice"), "username leaked: {masked}");
        assert!(!masked.contains("key=1"), "query leaked: {masked}");
        assert!(!masked.contains("frag"), "fragment leaked: {masked}");
        assert_eq!(masked, "http://proxy.local:99999/api");

        let at_in_pass =
            mask_sensitive_url("http://alice:p@ss@proxy.local:99999/api?token=abc#frag");
        assert!(!at_in_pass.contains("alice") && !at_in_pass.contains("p@ss"), "{at_in_pass}");
        assert_eq!(at_in_pass, "http://proxy.local:99999/api");

        assert_eq!(
            mask_sensitive_url("http://alice:secret@/api"),
            "<redacted-url>"
        );
        assert_eq!(
            mask_sensitive_url("alice:secret@proxy.local:99999/api?key=1"),
            "<redacted-url>"
        );

        for tricky in [
            "http://alice:p/ss@proxy.local/api",
            "http://alice:p\\ss@proxy.local/api",
            "http://alice:p?ss@proxy.local/api",
            "http://alice:p#ss@proxy.local/api",
            "http://alice:p@s/s@proxy.local/api",
            "http://alice:p@s?s@proxy.local/api",
            "http://alice:p@s#s@proxy.local/api",
            "alice:p?ss@proxy.local/api",
        ] {
            let out = mask_sensitive_url(tricky);
            assert_eq!(out, "<redacted-url>", "must fail closed for {tricky:?}, got {out:?}");
            assert!(!out.contains("alice"), "username leaked for {tricky:?}: {out}");
        }

        // 无 userinfo 的合法 URL 路径中的 `@` 不受影响
        assert_eq!(
            mask_sensitive_url("https://api.example.com/@handle/feed?q=hello"),
            "https://api.example.com/@handle/feed?q=hello"
        );
    }
}
