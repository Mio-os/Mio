//! Google Gemini Interactions API GA 辅助端点构造：断线续传（`GET /interactions/{id}?stream=true&last_event_id=...`）与主动取消（`POST /interactions/{id}/cancel`）。

use crate::format::HttpRequestSpec;
use crate::headers::auth_headers_for_profile;
use mio_model::{DialectProfile, Provider};
use serde_json::Value;
use std::collections::BTreeMap;

/// 构造 Interactions GA 断线续传请求：`GET {base}{path}/{interaction_id}?stream=true&last_event_id={last_event_id}`。
pub fn build_resume_stream_request(
    provider: &Provider,
    profile: &DialectProfile,
    interaction_id: &str,
    last_event_id: &str,
    extra_headers: &BTreeMap<String, String>,
) -> HttpRequestSpec {
    let mut headers = auth_headers_for_profile(provider, profile);
    for (k, v) in extra_headers {
        if !k.trim().is_empty() {
            headers.push((k.clone(), v.clone()));
        }
    }
    headers.push(("Accept".to_string(), "text/event-stream".to_string()));

    let endpoint = provider.request_endpoint();
    let trimmed = endpoint.trim_end_matches('/');
    let encoded_id = encode_query_component(interaction_id.trim());
    let encoded_ev = encode_query_component(last_event_id.trim());
    let url = if encoded_ev.is_empty() {
        format!("{trimmed}/{encoded_id}?stream=true")
    } else {
        format!("{trimmed}/{encoded_id}?stream=true&last_event_id={encoded_ev}")
    };
    HttpRequestSpec {
        url,
        headers,
        body: Value::Null,
    }
}

/// 构造 Interactions GA 主动取消请求：`POST {base}{path}/{interaction_id}/cancel`。
pub fn build_cancel_request(
    provider: &Provider,
    profile: &DialectProfile,
    interaction_id: &str,
    extra_headers: &BTreeMap<String, String>,
) -> HttpRequestSpec {
    let mut headers = auth_headers_for_profile(provider, profile);
    for (k, v) in extra_headers {
        if !k.trim().is_empty() {
            headers.push((k.clone(), v.clone()));
        }
    }
    headers.push(("Content-Type".to_string(), "application/json".to_string()));

    let endpoint = provider.request_endpoint();
    let trimmed = endpoint.trim_end_matches('/');
    let encoded_id = encode_query_component(interaction_id.trim());
    HttpRequestSpec {
        url: format!("{trimmed}/{encoded_id}/cancel"),
        headers,
        body: Value::Object(Default::default()),
    }
}

fn encode_query_component(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    for b in raw.bytes() {
        if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~') {
            out.push(b as char);
        } else {
            use std::fmt::Write;
            let _ = write!(&mut out, "%{b:02X}");
        }
    }
    out
}
