//! OpenAI Responses 扩展端点与离线 WebSocket 帧构造（`/v1/responses/compact` 与 WS `response.create`）。

use crate::format::{ChatStreamFormat, HttpRequestSpec};
use crate::headers::auth_headers_for_profile;
use crate::types::ChatStreamRequest;
use mio_model::{DialectProfile, Provider};
use serde_json::{json, Map, Value};
use std::collections::BTreeMap;

/// 构造独立压缩端点 `POST {base}/responses/compact` 请求。
pub fn build_compact_request(
    provider: &Provider,
    model_id: &str,
    input_items: Vec<Value>,
    instructions: Option<&str>,
    extra_headers: &BTreeMap<String, String>,
) -> HttpRequestSpec {
    let profile = DialectProfile::resolve(provider, "");
    let mut headers = auth_headers_for_profile(provider, &profile);
    for (k, v) in extra_headers {
        if !k.trim().is_empty() {
            headers.push((k.clone(), v.clone()));
        }
    }
    headers.push(("Content-Type".to_string(), "application/json".to_string()));

    let base_raw = provider.request_base_url();
    let path_raw = provider.request_path();
    let base = base_raw.trim_end_matches('/');
    let path = path_raw.trim_end_matches('/');
    let url = format!("{base}{path}/compact");

    let mut body = Map::new();
    body.insert("model".into(), Value::String(model_id.to_string()));
    body.insert("input".into(), Value::Array(input_items));
    if let Some(inst) = instructions.map(str::trim).filter(|s| !s.is_empty()) {
        body.insert("instructions".into(), Value::String(inst.to_string()));
    }
    HttpRequestSpec {
        url,
        headers,
        body: Value::Object(body),
    }
}

/// 构造离线 WebSocket `response.create` 帧：严格剥离 `stream` 与 `background` 字段（OpenAI WS 规范明令禁传）。
pub fn build_ws_response_create_frame(request: &ChatStreamRequest) -> Value {
    let spec = super::responses::OpenAiResponsesFormat.build_request(request);
    let mut payload = match spec.body {
        Value::Object(map) => map,
        _ => Map::new(),
    };
    payload.remove("stream");
    payload.remove("background");
    payload.insert("type".into(), Value::String("response.create".to_string()));
    Value::Object(payload)
}

/// 内联上下文压缩规则构造（`context_management: [{ type: "compaction", compact_threshold }]`）。
pub(crate) fn build_inline_compaction_entry(compact_threshold: u32) -> Value {
    json!({
        "type": "compaction",
        "compact_threshold": compact_threshold
    })
}
