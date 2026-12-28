//! 流式传输模式能力谓词与通用传输请求描述符（HTTP SSE / 可续传 SSE / 离线 WebSocket 帧）。

use crate::format::HttpRequestSpec;
use mio_model::StreamTransportKind;
use serde_json::Value;

/// 判断该传输模式是否允许在请求体中发送 `stream` 字段（WebSocket `response.create` 帧必须剥离 `stream`）。
pub const fn allows_stream_field(kind: StreamTransportKind) -> bool {
    matches!(
        kind,
        StreamTransportKind::HttpSse | StreamTransportKind::HttpSseResumable
    )
}

/// 判断该传输模式是否允许在请求体中发送 `background` 字段（WebSocket 帧必须剥离 `background`）。
pub const fn allows_background_field(kind: StreamTransportKind) -> bool {
    matches!(
        kind,
        StreamTransportKind::HttpSse | StreamTransportKind::HttpSseResumable
    )
}

/// 判断该传输模式是否支持基于 `last_event_id` 的断线续传（如 Gemini Interactions GA）。
pub const fn supports_resume(kind: StreamTransportKind) -> bool {
    matches!(kind, StreamTransportKind::HttpSseResumable)
}

/// 统一传输层请求描述：在纯 HTTP 请求骨架之上携带 HTTP 方法与 `StreamTransportKind`。
#[derive(Debug, Clone, PartialEq)]
pub struct TransportRequest {
    pub method: String,
    pub url: String,
    pub headers: Vec<(String, String)>,
    pub body: Value,
    pub transport: StreamTransportKind,
}

impl TransportRequest {
    /// 将协议驱动生成的 `HttpRequestSpec` 封装为默认 `POST` 传输请求。
    pub fn from_http_spec(spec: HttpRequestSpec, transport: StreamTransportKind) -> Self {
        Self {
            method: "POST".to_string(),
            url: spec.url,
            headers: spec.headers,
            body: spec.body,
            transport,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn transport_kind_helpers_match_protocol_invariants() {
        // 正例：HTTP SSE 与可续传 SSE 允许 stream/background 字段
        assert!(allows_stream_field(StreamTransportKind::HttpSse));
        assert!(allows_background_field(StreamTransportKind::HttpSse));
        assert!(!supports_resume(StreamTransportKind::HttpSse));

        assert!(allows_stream_field(StreamTransportKind::HttpSseResumable));
        assert!(allows_background_field(StreamTransportKind::HttpSseResumable));
        assert!(supports_resume(StreamTransportKind::HttpSseResumable));

        // 反例：WebSocket 帧严禁携带 stream / background 且不走 HTTP SSE 续传
        assert!(!allows_stream_field(StreamTransportKind::WebSocket));
        assert!(!allows_background_field(StreamTransportKind::WebSocket));
        assert!(!supports_resume(StreamTransportKind::WebSocket));
    }

    #[test]
    fn transport_request_wraps_http_spec_with_post_method() {
        let spec = HttpRequestSpec {
            url: "https://generativelanguage.googleapis.com/v1/interactions".into(),
            headers: vec![("x-goog-api-key".into(), "AIza-test".into())],
            body: json!({ "model": "gemini-2.5-pro", "stream": true }),
        };
        let req = TransportRequest::from_http_spec(spec, StreamTransportKind::HttpSseResumable);
        assert_eq!(req.method, "POST");
        assert_eq!(req.transport, StreamTransportKind::HttpSseResumable);
        assert_eq!(req.body["model"], "gemini-2.5-pro");
    }
}
