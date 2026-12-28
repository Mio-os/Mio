//! 统一出站 HTTP 线协议抓包、脱敏与根因错误链展开原语（零业务领域依赖，零平台分支）。

pub mod traced_http;
pub mod wire_trace;

pub use traced_http::{
    format_reqwest_error, format_std_error, sanitize_reqwest_error, scrub_url, IntoHeaderKey,
    IntoHeaderVal, TracedHttpClient, TracedHttpError, TracedRequestBuilder, TracedResponse,
};
pub use wire_trace::{
    build_dedup_json_headers, extract_error_detail, format_http_error,
    format_http_error_for_domain, http_failure_message_for_domain, is_textual_content_type,
    mask_header_map, mask_sensitive_url, HttpErrorDomain, HttpWireTrace, SharedWireTrace,
    WireLogObserver, MAX_ERROR_BODY_BYTES, MAX_WIRE_RESPONSE_BYTES,
};
