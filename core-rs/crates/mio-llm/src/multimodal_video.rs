//! 异步视频生成任务多协议纯 HTTP 适配（火山 Seedance / 阿里云通义视频 HappyHorse / OpenAI 兼容）。
//! 1:1 对齐 JVM `SeedanceAdapter.kt` 与 `HappyHorseAdapter.kt`，从 `multimodal.rs` 拆出以严守单文件 800 行硬门。

use crate::client::classify_reqwest_error;
use crate::retry::parse_should_retry_header;
use crate::traced_http::TracedHttpClient;
use crate::types::LlmError;
use crate::util::{
    auth_headers, has_version_path_segment, is_default_chat_path, resolve_service_api_url,
};
use crate::wire_trace::format_http_error;
use mio_model::{Provider, ProviderType};
use reqwest::header::{HeaderName, HeaderValue};
use serde::{Deserialize, Serialize};
use serde_json::{json, Map, Value};
use std::time::Duration;

const VIDEO_HTTP_TIMEOUT: Duration = Duration::from_secs(120);
const SEEDANCE_DEFAULT_BASE: &str = "https://ark.cn-beijing.volces.com/api/v3";
const SEEDANCE_DEFAULT_PATH: &str = "contents/generations/tasks";
const HAPPYHORSE_DEFAULT_BASE: &str = "https://dashscope.aliyuncs.com";
const HAPPYHORSE_DEFAULT_PATH: &str = "services/aigc/video-generation/video-synthesis";
const OPENAI_VIDEO_DEFAULT_BASE: &str = "https://api.openai.com/v1";
const OPENAI_VIDEO_DEFAULT_PATH: &str = "videos/generations";

/// 视频生成渠道协议类型。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum VideoProtocolKind {
    Seedance,
    HappyHorse,
    OpenAiCompat,
}

impl VideoProtocolKind {
    pub fn parse(raw: &str) -> Self {
        let key = raw
            .trim()
            .to_ascii_lowercase()
            .replace(['-', '_', ' '], "");
        match key.as_str() {
            "seedance" | "ark" | "volcengine" | "doubao" => Self::Seedance,
            "happyhorse" | "wanx" | "wan" | "dashscope" | "aliyun" | "qwen" => Self::HappyHorse,
            _ => Self::OpenAiCompat,
        }
    }

    pub const fn provider_type(self) -> ProviderType {
        match self {
            Self::Seedance | Self::HappyHorse | Self::OpenAiCompat => ProviderType::OpenAI,
        }
    }
}

/// 视频异步任务提交具名入参（避免多个 `&str` 位置参数写反）。
#[derive(Debug, Clone)]
pub struct VideoTaskSubmitRequest<'a> {
    pub protocol: VideoProtocolKind,
    pub model_wire_id: &'a str,
    pub prompt: &'a str,
    pub aspect_ratio: Option<&'a str>,
    pub resolution: Option<&'a str>,
    pub duration_sec: Option<u32>,
    pub image_url: Option<&'a str>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct VideoTaskPoll {
    pub remote_task_id: String,
    pub status: String,
    pub video_url: Option<String>,
    pub error: Option<String>,
}

/// 按视频协议解析任务提交 URL（严禁在 `/api/v3` 等版本路径段后重复拼 `/v1`）。
pub fn resolve_video_submit_url(provider: &Provider, protocol: VideoProtocolKind) -> String {
    match protocol {
        VideoProtocolKind::Seedance => resolve_seedance_submit_url(provider),
        VideoProtocolKind::HappyHorse => resolve_happyhorse_submit_url(provider),
        VideoProtocolKind::OpenAiCompat => resolve_service_api_url(
            provider,
            OPENAI_VIDEO_DEFAULT_BASE,
            OPENAI_VIDEO_DEFAULT_PATH,
        ),
    }
}

fn encode_url_path_segment(seg: &str) -> String {
    seg.bytes()
        .flat_map(|b| {
            if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~') {
                vec![b as char]
            } else {
                format!("%{b:02X}").chars().collect()
            }
        })
        .collect()
}

/// 按视频协议解析异步任务状态轮询 URL（对 `remote_task_id` 做单段百分号编码防路径穿越与参数注入）。
pub fn resolve_video_poll_url(
    provider: &Provider,
    protocol: VideoProtocolKind,
    remote_task_id: &str,
) -> String {
    let id = encode_url_path_segment(remote_task_id.trim().trim_start_matches('/'));
    match protocol {
        VideoProtocolKind::Seedance => {
            let submit = resolve_seedance_submit_url(provider);
            format!("{}/{id}", submit.trim_end_matches('/'))
        }
        VideoProtocolKind::HappyHorse => {
            let base = resolve_happyhorse_api_v1_base(provider);
            format!("{}/tasks/{id}", base.trim_end_matches('/'))
        }
        VideoProtocolKind::OpenAiCompat => {
            let submit = resolve_service_api_url(
                provider,
                OPENAI_VIDEO_DEFAULT_BASE,
                OPENAI_VIDEO_DEFAULT_PATH,
            );
            format!("{}/{id}", submit.trim_end_matches('/'))
        }
    }
}

fn resolve_seedance_submit_url(provider: &Provider) -> String {
    let base = provider.base_url.trim().trim_end_matches('/');
    let base = if base.is_empty() {
        SEEDANCE_DEFAULT_BASE
    } else {
        base
    };
    let custom = provider.path.trim();
    let suffix = if !is_default_chat_path(custom) {
        custom.trim_start_matches('/')
    } else {
        SEEDANCE_DEFAULT_PATH
    };
    if base.ends_with(&format!("/{suffix}")) {
        base.to_string()
    } else {
        format!("{base}/{suffix}")
    }
}

fn resolve_happyhorse_api_v1_base(provider: &Provider) -> String {
    let raw = provider.base_url.trim().trim_end_matches('/');
    let base = if raw.is_empty() {
        HAPPYHORSE_DEFAULT_BASE
    } else {
        raw
    };
    if base.ends_with("/api/v1") || has_version_path_segment(base) {
        base.to_string()
    } else {
        format!("{base}/api/v1")
    }
}

fn resolve_happyhorse_submit_url(provider: &Provider) -> String {
    let api_base = resolve_happyhorse_api_v1_base(provider);
    let custom = provider.path.trim();
    let raw_suffix = if !is_default_chat_path(custom) {
        custom.trim_start_matches('/')
    } else {
        HAPPYHORSE_DEFAULT_PATH
    };
    let suffix = if api_base.ends_with("/api/v1") {
        raw_suffix.strip_prefix("api/v1/").unwrap_or(raw_suffix)
    } else {
        raw_suffix
    };
    if api_base.ends_with(&format!("/{suffix}")) {
        api_base
    } else {
        format!("{api_base}/{suffix}")
    }
}

/// 构建各协议的视频任务提交 JSON 请求体与额外协议头。
pub fn build_video_submit_payload(
    req: &VideoTaskSubmitRequest<'_>,
) -> (Value, Vec<(&'static str, &'static str)>) {
    match req.protocol {
        VideoProtocolKind::Seedance => {
            let mut content = vec![json!({ "type": "text", "text": req.prompt })];
            if let Some(img) = req.image_url.map(str::trim).filter(|s| !s.is_empty()) {
                content.push(json!({
                    "type": "image_url",
                    "image_url": { "url": img }
                }));
            }
            let mut body = json!({
                "model": req.model_wire_id,
                "content": content,
            });
            if let Some(ratio) = req.aspect_ratio.map(str::trim).filter(|s| !s.is_empty()) {
                body["ratio"] = json!(ratio);
            }
            if let Some(dur) = req.duration_sec.filter(|d| *d > 0) {
                body["duration"] = json!(dur);
            }
            if let Some(res) = req.resolution.map(str::trim).filter(|s| !s.is_empty()) {
                body["resolution"] = json!(res);
            }
            (body, Vec::new())
        }
        VideoProtocolKind::HappyHorse => {
            let mut input = json!({ "prompt": req.prompt });
            if let Some(img) = req.image_url.map(str::trim).filter(|s| !s.is_empty()) {
                input["img_url"] = json!(img);
            }
            let mut parameters = Map::new();
            if let Some(ratio) = req.aspect_ratio.map(str::trim).filter(|s| !s.is_empty()) {
                parameters.insert("ratio".into(), json!(ratio));
            }
            if let Some(dur) = req.duration_sec.filter(|d| *d > 0) {
                parameters.insert("duration".into(), json!(dur));
            }
            if let Some(res) = req.resolution.map(str::trim).filter(|s| !s.is_empty()) {
                parameters.insert("resolution".into(), json!(res));
            }
            let body = json!({
                "model": req.model_wire_id,
                "input": input,
                "parameters": parameters,
            });
            (body, vec![("X-DashScope-Async", "enable")])
        }
        VideoProtocolKind::OpenAiCompat => {
            let mut body = json!({
                "model": req.model_wire_id,
                "prompt": req.prompt,
            });
            if let Some(img) = req.image_url.map(str::trim).filter(|s| !s.is_empty()) {
                body["image_url"] = json!(img);
            }
            if let Some(dur) = req.duration_sec.filter(|d| *d > 0) {
                body["duration"] = json!(dur);
            }
            (body, Vec::new())
        }
    }
}

/// 按协议提交异步视频生成任务。
pub async fn submit_video_task_with_protocol(
    http: &TracedHttpClient,
    provider: &Provider,
    req: &VideoTaskSubmitRequest<'_>,
) -> Result<VideoTaskPoll, LlmError> {
    let url = resolve_video_submit_url(provider, req.protocol);
    let (body, extra_headers) = build_video_submit_payload(req);
    let resp = send_video_json_post(http, provider, &url, &body, &extra_headers).await?;
    parse_video_submit_response(req.protocol, &resp)
}

/// 按协议轮询异步视频任务状态。
pub async fn poll_video_task_with_protocol(
    http: &TracedHttpClient,
    provider: &Provider,
    protocol: VideoProtocolKind,
    remote_task_id: &str,
) -> Result<VideoTaskPoll, LlmError> {
    let trimmed_id = remote_task_id.trim();
    if trimmed_id.is_empty() || trimmed_id == "." || trimmed_id == ".." {
        return Err(LlmError::Protocol("视频任务 ID 无效".into()));
    }
    let url = resolve_video_poll_url(provider, protocol, trimmed_id);
    let mut req = http.get(&url).timeout(VIDEO_HTTP_TIMEOUT);
    for (k, v) in auth_headers(provider) {
        if let (Ok(name), Ok(val)) = (
            HeaderName::from_bytes(k.as_bytes()),
            HeaderValue::from_str(&v),
        ) {
            req = req.header(name, val);
        }
    }
    let resp = req
        .send()
        .await
        .map_err(classify_reqwest_error)?;
    if !resp.status().is_success() {
        let code = resp.status().as_u16();
        let should_retry = parse_should_retry_header(resp.headers());
        let detail = resp.read_error_body().await;
        let message = format_http_error(code, &detail);
        return Err(LlmError::HttpStatus {
            status_code: code,
            message,
            retry_after_ms: None,
            should_retry,
            body: (!detail.is_empty()).then_some(detail),
        });
    }
    let val: Value = resp
        .json_capped(8 * 1024 * 1024)
        .await
        .map_err(LlmError::Protocol)?;
    Ok(parse_video_poll_response(protocol, remote_task_id, &val))
}

/// 向后兼容入口：OpenAI 兼容渠道提交视频任务。
pub async fn submit_video_task(
    http: &TracedHttpClient,
    provider: &Provider,
    model_wire_id: &str,
    prompt: &str,
    image_url: Option<&str>,
    duration_sec: Option<u32>,
) -> Result<VideoTaskPoll, LlmError> {
    let req = VideoTaskSubmitRequest {
        protocol: VideoProtocolKind::OpenAiCompat,
        model_wire_id,
        prompt,
        aspect_ratio: None,
        resolution: None,
        duration_sec,
        image_url,
    };
    submit_video_task_with_protocol(http, provider, &req).await
}

/// 向后兼容入口：OpenAI 兼容渠道轮询视频任务。
pub async fn poll_video_task(
    http: &TracedHttpClient,
    provider: &Provider,
    remote_task_id: &str,
) -> Result<VideoTaskPoll, LlmError> {
    poll_video_task_with_protocol(http, provider, VideoProtocolKind::OpenAiCompat, remote_task_id)
        .await
}

pub fn parse_video_submit_response(
    protocol: VideoProtocolKind,
    resp: &Value,
) -> Result<VideoTaskPoll, LlmError> {
    let remote_id = match protocol {
        VideoProtocolKind::HappyHorse => resp
            .pointer("/output/task_id")
            .or_else(|| resp.get("task_id"))
            .or_else(|| resp.get("id")),
        VideoProtocolKind::Seedance | VideoProtocolKind::OpenAiCompat => resp
            .get("id")
            .or_else(|| resp.get("task_id"))
            .or_else(|| resp.pointer("/data/id"))
            .or_else(|| resp.pointer("/data/task_id"))
            .or_else(|| resp.pointer("/output/task_id")),
    }
    .and_then(Value::as_str)
    .map(str::trim)
    .filter(|s| !s.is_empty())
    .map(ToOwned::to_owned)
    .ok_or_else(|| LlmError::Protocol("视频生成接口未返回有效任务 ID（id/task_id）".into()))?;

    let mut poll = parse_video_poll_response(protocol, &remote_id, resp);
    if poll.status.eq_ignore_ascii_case("running")
        && resp.get("status").is_none()
        && resp.pointer("/data/status").is_none()
        && resp.pointer("/output/task_status").is_none()
    {
        poll.status = "queued".to_string();
    }
    Ok(poll)
}

pub fn parse_video_poll_response(
    protocol: VideoProtocolKind,
    remote_task_id: &str,
    val: &Value,
) -> VideoTaskPoll {
    match protocol {
        VideoProtocolKind::HappyHorse => {
            let output = val.get("output");
            let raw_status = output
                .and_then(|o| o.get("task_status"))
                .or_else(|| val.get("status"))
                .and_then(Value::as_str)
                .unwrap_or("RUNNING")
                .trim();
            let (status, default_err) = if raw_status.eq_ignore_ascii_case("UNKNOWN") {
                ("expired".to_string(), Some("远端任务不存在或已过期".to_string()))
            } else {
                (raw_status.to_string(), None)
            };
            let video_url = output
                .and_then(|o| o.get("video_url"))
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(ToOwned::to_owned)
                .or_else(|| extract_video_url(val));
            let error = output
                .and_then(extract_dashscope_error)
                .or_else(|| extract_json_error(val))
                .or(default_err);
            VideoTaskPoll {
                remote_task_id: remote_task_id.to_string(),
                status,
                video_url,
                error,
            }
        }
        VideoProtocolKind::Seedance | VideoProtocolKind::OpenAiCompat => {
            let status = val
                .get("status")
                .or_else(|| val.pointer("/data/status"))
                .and_then(Value::as_str)
                .unwrap_or("running")
                .to_string();
            VideoTaskPoll {
                remote_task_id: remote_task_id.to_string(),
                status,
                video_url: extract_video_url(val),
                error: extract_json_error(val),
            }
        }
    }
}

fn extract_video_url(val: &Value) -> Option<String> {
    val.pointer("/content/video_url")
        .or_else(|| val.pointer("/output/video_url"))
        .or_else(|| val.get("video_url"))
        .or_else(|| val.get("url"))
        .or_else(|| val.pointer("/data/0/url"))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned)
}

fn extract_dashscope_error(obj: &Value) -> Option<String> {
    let msg = obj
        .get("message")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty());
    let code = obj
        .get("code")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty());
    match (code, msg) {
        (Some(c), Some(m)) => Some(format!("{c}: {m}")),
        (None, Some(m)) => Some(m.to_string()),
        (Some(c), None) => Some(c.to_string()),
        (None, None) => None,
    }
}

fn extract_json_error(val: &Value) -> Option<String> {
    let err = val.get("error")?;
    if err.is_null() {
        return None;
    }
    if let Some(s) = err.as_str() {
        return (!s.trim().is_empty()).then(|| s.trim().to_string());
    }
    for key in ["message", "detail", "msg", "error_description", "code"] {
        if let Some(s) = err
            .get(key)
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            return Some(s.to_string());
        }
    }
    Some("远端视频任务返回错误".to_string())
}

async fn send_video_json_post(
    http: &TracedHttpClient,
    provider: &Provider,
    url: &str,
    body: &Value,
    extra_headers: &[(&str, &str)],
) -> Result<Value, LlmError> {
    let mut req = http.post(url).timeout(VIDEO_HTTP_TIMEOUT).json(body);
    for (k, v) in auth_headers(provider) {
        if let (Ok(name), Ok(val)) = (
            HeaderName::from_bytes(k.as_bytes()),
            HeaderValue::from_str(&v),
        ) {
            req = req.header(name, val);
        }
    }
    for (k, v) in extra_headers {
        if let (Ok(name), Ok(val)) = (
            HeaderName::from_bytes(k.as_bytes()),
            HeaderValue::from_str(v),
        ) {
            req = req.header(name, val);
        }
    }
    let resp = req
        .send()
        .await
        .map_err(classify_reqwest_error)?;
    if !resp.status().is_success() {
        let code = resp.status().as_u16();
        let should_retry = parse_should_retry_header(resp.headers());
        let detail = resp.read_error_body().await;
        let message = format_http_error(code, &detail);
        return Err(LlmError::HttpStatus {
            status_code: code,
            message,
            retry_after_ms: None,
            should_retry,
            body: (!detail.is_empty()).then_some(detail),
        });
    }
    resp.json_capped::<Value>(16 * 1024 * 1024)
        .await
        .map_err(|e| LlmError::Protocol(format!("解析视频生成 JSON 响应失败：{e}")))
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::extract::Path as AxumPath;
    use axum::http::{HeaderMap, StatusCode};
    use axum::routing::{get, post};
    use axum::{Json, Router};
    use mio_model::{ProviderKind, ProviderType};
    use std::sync::{Arc, Mutex};
    use tokio::net::TcpListener;

    fn test_provider(base_url: &str, path: &str) -> Provider {
        Provider {
            id: "vid-1".into(),
            name: "Video".into(),
            provider_type: ProviderType::OpenAI,
            base_url: base_url.into(),
            api_key: "sk-video-test".into(),
            path: path.into(),
            enabled: true,
            kind: ProviderKind::Model,
            thinking_passback: false,
            protocol_config: String::new(),
        }
    }

    #[test]
    fn resolves_seedance_happyhorse_and_openai_urls_without_duplicate_v1() {
        // Seedance 默认 /api/v3 禁止重复拼接 /v1
        let ark = test_provider("https://ark.cn-beijing.volces.com/api/v3", "");
        let ark_submit = resolve_video_submit_url(&ark, VideoProtocolKind::Seedance);
        assert_eq!(
            ark_submit,
            "https://ark.cn-beijing.volces.com/api/v3/contents/generations/tasks"
        );
        assert!(!ark_submit.contains("/api/v3/v1/"));
        assert_eq!(
            resolve_video_poll_url(&ark, VideoProtocolKind::Seedance, "cgt-123"),
            "https://ark.cn-beijing.volces.com/api/v3/contents/generations/tasks/cgt-123"
        );

        // 反例：即使误带通用聊天路径 /chat/completions 也不得劫持视频提交地址
        let ark_with_chat_path =
            test_provider("http://127.0.0.1:9000/v1", "/chat/completions");
        assert_eq!(
            resolve_video_submit_url(&ark_with_chat_path, VideoProtocolKind::Seedance),
            "http://127.0.0.1:9000/v1/contents/generations/tasks"
        );

        // HappyHorse / 阿里云通义视频：无版本段补 /api/v1，已有 /api/v1 不重复拼
        let dash_root = test_provider("https://dashscope.aliyuncs.com", "");
        assert_eq!(
            resolve_video_submit_url(&dash_root, VideoProtocolKind::HappyHorse),
            "https://dashscope.aliyuncs.com/api/v1/services/aigc/video-generation/video-synthesis"
        );
        assert_eq!(
            resolve_video_poll_url(&dash_root, VideoProtocolKind::HappyHorse, "task-9"),
            "https://dashscope.aliyuncs.com/api/v1/tasks/task-9"
        );

        let dash_v1 = test_provider("https://dashscope.aliyuncs.com/api/v1", "");
        assert_eq!(
            resolve_video_submit_url(&dash_v1, VideoProtocolKind::HappyHorse),
            "https://dashscope.aliyuncs.com/api/v1/services/aigc/video-generation/video-synthesis"
        );
        assert_eq!(
            resolve_video_poll_url(&dash_v1, VideoProtocolKind::HappyHorse, "task-9"),
            "https://dashscope.aliyuncs.com/api/v1/tasks/task-9"
        );

        // OpenAI 兼容保持 videos/generations，并识别 /v3 版本段不重复拼 /v1
        let compat_v3 = test_provider("https://proxy.example.com/api/v3", "/responses");
        assert_eq!(
            resolve_video_submit_url(&compat_v3, VideoProtocolKind::OpenAiCompat),
            "https://proxy.example.com/api/v3/videos/generations"
        );
        assert_eq!(
            resolve_video_poll_url(&compat_v3, VideoProtocolKind::OpenAiCompat, "vid-7"),
            "https://proxy.example.com/api/v3/videos/generations/vid-7"
        );
        assert_eq!(
            resolve_video_poll_url(&compat_v3, VideoProtocolKind::OpenAiCompat, "../billing?all=1"),
            "https://proxy.example.com/api/v3/videos/generations/..%2Fbilling%3Fall%3D1"
        );
    }

    #[test]
    fn happyhorse_unknown_status_maps_to_terminal_expired_failure() {
        let val = json!({
            "output": {
                "task_id": "t-404",
                "task_status": "UNKNOWN"
            }
        });
        let poll = parse_video_poll_response(VideoProtocolKind::HappyHorse, "t-404", &val);
        assert_eq!(poll.status, "expired");
        assert!(poll.error.as_deref().unwrap_or("").contains("过期"));
    }

    #[tokio::test]
    async fn live_mock_verifies_seedance_and_happyhorse_wire_contracts() {
        let captured = Arc::new(Mutex::new(Vec::<(String, Value, Option<String>)>::new()));
        let cap1 = captured.clone();
        let cap2 = captured.clone();

        let app = Router::new()
            .route(
                "/api/v3/contents/generations/tasks",
                post(move |Json(body): Json<Value>| {
                    let cap = cap1.clone();
                    async move {
                        cap.lock()
                            .unwrap()
                            .push(("seedance_submit".into(), body, None));
                        (StatusCode::OK, Json(json!({ "id": "ark-task-1", "status": "queued" })))
                    }
                }),
            )
            .route(
                "/api/v3/contents/generations/tasks/{id}",
                get(|AxumPath(id): AxumPath<String>| async move {
                    Json(json!({
                        "id": id,
                        "status": "succeeded",
                        "content": { "video_url": "https://cdn.example.com/seedance.mp4" }
                    }))
                }),
            )
            .route(
                "/api/v1/services/aigc/video-generation/video-synthesis",
                post(move |headers: HeaderMap, Json(body): Json<Value>| {
                    let cap = cap2.clone();
                    async move {
                        let async_hdr = headers
                            .get("X-DashScope-Async")
                            .and_then(|v| v.to_str().ok())
                            .map(ToOwned::to_owned);
                        cap.lock()
                            .unwrap()
                            .push(("happyhorse_submit".into(), body, async_hdr));
                        (
                            StatusCode::OK,
                            Json(json!({
                                "output": { "task_id": "dash-task-2", "task_status": "PENDING" }
                            })),
                        )
                    }
                }),
            )
            .route(
                "/api/v1/tasks/{id}",
                get(|AxumPath(id): AxumPath<String>| async move {
                    Json(json!({
                        "output": {
                            "task_id": id,
                            "task_status": "SUCCEEDED",
                            "video_url": "https://cdn.example.com/wanx.mp4"
                        }
                    }))
                }),
            );

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            axum::serve(listener, app).await.unwrap();
        });

        let http = TracedHttpClient::from_client(
            reqwest::Client::builder().no_proxy().build().unwrap(),
        );

        // 1. Seedance 实测提交 + 轮询
        let ark_prov = test_provider(&format!("http://{addr}/api/v3"), "");
        let ark_submit = submit_video_task_with_protocol(
            &http,
            &ark_prov,
            &VideoTaskSubmitRequest {
                protocol: VideoProtocolKind::Seedance,
                model_wire_id: "doubao-seedance-1-0",
                prompt: "海浪拍打礁石",
                aspect_ratio: Some("16:9"),
                resolution: Some("720p"),
                duration_sec: Some(5),
                image_url: None,
            },
        )
        .await
        .unwrap();
        assert_eq!(ark_submit.remote_task_id, "ark-task-1");

        let ark_poll = poll_video_task_with_protocol(
            &http,
            &ark_prov,
            VideoProtocolKind::Seedance,
            "ark-task-1",
        )
        .await
        .unwrap();
        assert_eq!(ark_poll.status, "succeeded");
        assert_eq!(
            ark_poll.video_url.as_deref(),
            Some("https://cdn.example.com/seedance.mp4")
        );

        // 2. HappyHorse / Wanx 实测提交（含 X-DashScope-Async: enable）+ 轮询
        let dash_prov = test_provider(&format!("http://{addr}"), "");
        let dash_submit = submit_video_task_with_protocol(
            &http,
            &dash_prov,
            &VideoTaskSubmitRequest {
                protocol: VideoProtocolKind::HappyHorse,
                model_wire_id: "wan2.1-t2v-turbo",
                prompt: "星空下的灯塔",
                aspect_ratio: Some("9:16"),
                resolution: Some("1080P"),
                duration_sec: Some(8),
                image_url: None,
            },
        )
        .await
        .unwrap();
        assert_eq!(dash_submit.remote_task_id, "dash-task-2");

        let dash_poll = poll_video_task_with_protocol(
            &http,
            &dash_prov,
            VideoProtocolKind::HappyHorse,
            "dash-task-2",
        )
        .await
        .unwrap();
        assert_eq!(dash_poll.status, "SUCCEEDED");
        assert_eq!(
            dash_poll.video_url.as_deref(),
            Some("https://cdn.example.com/wanx.mp4")
        );

        let log = captured.lock().unwrap();
        assert_eq!(log[0].0, "seedance_submit");
        assert_eq!(log[0].1["content"][0]["type"], "text");
        assert_eq!(log[0].1["content"][0]["text"], "海浪拍打礁石");
        assert_eq!(log[0].1["ratio"], "16:9");
        assert_eq!(log[0].1["resolution"], "720p");
        assert_eq!(log[0].1["duration"], 5);

        assert_eq!(log[1].0, "happyhorse_submit");
        assert_eq!(log[1].2.as_deref(), Some("enable"));
        assert_eq!(log[1].1["input"]["prompt"], "星空下的灯塔");
        assert_eq!(log[1].1["parameters"]["ratio"], "9:16");
        assert_eq!(log[1].1["parameters"]["resolution"], "1080P");
        assert_eq!(log[1].1["parameters"]["duration"], 8);
    }
}
