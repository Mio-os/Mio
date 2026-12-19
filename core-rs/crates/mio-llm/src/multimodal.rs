//! 多模态纯 HTTP 管线：生图（OpenAI / Gemini Imagen / Seedream / Wanx）、ComfyUI 工作流提交与轮询、
//! 异步视频生成任务，以及语音识别（ASR `multipart/form-data`）与语音合成（TTS）。

use crate::client::classify_reqwest_error;
use crate::retry::parse_should_retry_header;
use crate::traced_http::TracedHttpClient;
use crate::types::LlmError;
use crate::util::{auth_headers, resolve_service_api_url};
use crate::wire_trace::{extract_error_detail, format_http_error};
use base64::Engine;
use mio_model::{Provider, ProviderType};
use reqwest::header::{HeaderName, HeaderValue, CONTENT_TYPE};
use serde_json::{json, Value};
use std::time::Duration;
use uuid::Uuid;

pub use crate::multimodal_comfy::{
    comfy_poll_history, comfy_poll_history_auth, comfy_submit_prompt, comfy_submit_prompt_auth,
    inject_comfy_placeholders, ComfyOutputImage, ComfyPollResult,
};
pub use crate::multimodal_video::{
    poll_video_task, poll_video_task_with_protocol, resolve_video_poll_url,
    resolve_video_submit_url, submit_video_task, submit_video_task_with_protocol,
    VideoProtocolKind, VideoTaskPoll, VideoTaskSubmitRequest,
};

const MEDIA_HTTP_TIMEOUT: Duration = Duration::from_secs(120);
/// 远端生图 URL 下载字节上限（20 MiB，防超大响应或恶意重定向耗尽内存）。
pub const MAX_GENERATED_IMAGE_BYTES: usize = 20 * 1024 * 1024;
/// 远端视频下载字节上限（128 MiB，防超大响应耗尽内存）。
pub const MAX_GENERATED_VIDEO_BYTES: usize = 128 * 1024 * 1024;
/// TTS 语音下载字节上限（20 MiB）。
const MAX_TTS_AUDIO_BYTES: usize = 20 * 1024 * 1024;

/// 高级图像生成渠道协议类型（对齐桌面/Android `AdvancedImageProtocol`）。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ImageProtocolKind {
    Gemini,
    OpenAiImages,
    ArkSeedream,
    DashScopeQwenImage,
    ComfyUi,
}

impl ImageProtocolKind {
    pub fn parse(raw: &str) -> Self {
        let key = raw
            .trim()
            .to_ascii_lowercase()
            .replace(['-', '_', ' '], "");
        match key.as_str() {
            "gemini" | "google" | "imagen" | "geminiimage" => Self::Gemini,
            "arkseedream" | "seedream" | "ark" | "volcengine" => Self::ArkSeedream,
            "dashscopeqwenimage" | "dashscope" | "qwenimage" | "wanx" | "aliyun" => {
                Self::DashScopeQwenImage
            }
            "comfyui" | "comfy" => Self::ComfyUi,
            _ => Self::OpenAiImages,
        }
    }

    pub const fn provider_type(self) -> ProviderType {
        match self {
            Self::Gemini => ProviderType::Google,
            Self::OpenAiImages
            | Self::ArkSeedream
            | Self::DashScopeQwenImage
            | Self::ComfyUi => ProviderType::OpenAI,
        }
    }

    pub const fn default_base_url(self) -> &'static str {
        match self {
            Self::Gemini => "https://generativelanguage.googleapis.com",
            Self::OpenAiImages => "https://api.openai.com/v1",
            Self::ArkSeedream => "https://ark.cn-beijing.volces.com/api/v3",
            Self::DashScopeQwenImage => "https://dashscope.aliyuncs.com/api/v1",
            Self::ComfyUi => "http://127.0.0.1:8188",
        }
    }
}

#[derive(Debug, Clone)]
pub struct GeneratedMedia {
    pub bytes: Vec<u8>,
    pub mime: String,
    pub revised_prompt: Option<String>,
    pub remote_url: Option<String>,
}

/// 1. 通用生图（OpenAI `/images/generations` 兼容 Seedream/Wanx + Gemini `:predict`）。
pub async fn generate_image(
    http: &TracedHttpClient,
    provider: &Provider,
    model_wire_id: &str,
    prompt: &str,
    size: Option<&str>,
    n: u32,
) -> Result<Vec<GeneratedMedia>, LlmError> {
    if matches!(
        provider.provider_type,
        ProviderType::Google | ProviderType::GeminiInteractions
    ) {
        return generate_image_gemini(http, provider, model_wire_id, prompt, size, n).await;
    }

    let url = resolve_service_api_url(provider, "https://api.openai.com/v1", "images/generations");
    let mut body = json!({
        "model": model_wire_id,
        "prompt": prompt,
        "n": n.clamp(1, 4),
    });
    // OpenAI gpt-image-* 系列默认返回 b64_json 且传 response_format 会报 400
    if !model_wire_id.trim().to_ascii_lowercase().starts_with("gpt-image-") {
        body["response_format"] = json!("b64_json");
    }
    if let Some(s) = size.filter(|v| !v.trim().is_empty()) {
        body["size"] = json!(s.trim());
    }

    let resp = send_json_post(http, provider, &url, &body).await?;
    let data = resp
        .get("data")
        .and_then(Value::as_array)
        .ok_or_else(|| LlmError::Protocol("生图接口响应缺少 data 数组".into()))?;

    let mut out = Vec::with_capacity(data.len());
    for item in data {
        let revised = item
            .get("revised_prompt")
            .and_then(Value::as_str)
            .map(ToOwned::to_owned);
        if let Some(b64) = item.get("b64_json").and_then(Value::as_str) {
            let bytes = base64::engine::general_purpose::STANDARD
                .decode(b64.trim())
                .map_err(|e| LlmError::Protocol(format!("解码生图 base64 失败：{e}")))?;
            let mime = validate_generated_image_bytes(&bytes)?.to_string();
            out.push(GeneratedMedia {
                bytes,
                mime,
                revised_prompt: revised,
                remote_url: None,
            });
        } else if let Some(img_url) = item.get("url").and_then(Value::as_str) {
            let mut dl = crate::ssrf::fetch_url_with_safe_redirects(
                http.observer().cloned(),
                img_url,
                None,
                Some(&provider.base_url),
                MEDIA_HTTP_TIMEOUT,
                "生图下载",
            )
            .await?
            .response;
            if !dl.status().is_success() {
                let code = dl.status().as_u16();
                let should_retry = parse_should_retry_header(dl.headers());
                let detail = dl.read_error_body().await;
                let msg = match extract_error_detail(&detail) {
                    Some(d) => format!("下载生图结果失败（HTTP {code}）：{d}"),
                    None => format!("下载生图结果失败（HTTP {code}）"),
                };
                return Err(LlmError::HttpStatus {
                    status_code: code,
                    message: msg,
                    retry_after_ms: None,
                    should_retry,
                    body: (!detail.is_empty()).then_some(detail),
                });
            }
            let bytes =
                read_traced_response_bounded(&mut dl, MAX_GENERATED_IMAGE_BYTES, "下载生图结果")
                    .await?;
            let mime = validate_generated_image_bytes(&bytes)?.to_string();
            out.push(GeneratedMedia {
                bytes,
                mime,
                revised_prompt: revised,
                remote_url: Some(img_url.to_string()),
            });
        }
    }
    if out.is_empty() {
        return Err(LlmError::Protocol("生图接口未返回有效图片数据".into()));
    }
    Ok(out)
}

async fn generate_image_gemini(
    http: &TracedHttpClient,
    provider: &Provider,
    model_wire_id: &str,
    prompt: &str,
    size: Option<&str>,
    n: u32,
) -> Result<Vec<GeneratedMedia>, LlmError> {
    let model_path = if model_wire_id.starts_with("models/") {
        model_wire_id.to_string()
    } else {
        format!("models/{model_wire_id}")
    };
    let url = resolve_service_api_url(
        provider,
        "https://generativelanguage.googleapis.com/v1beta",
        &format!("{model_path}:predict"),
    );
    let mut params = json!({ "sampleCount": n.clamp(1, 4) });
    if let Some(aspect) = size.and_then(size_to_aspect_ratio) {
        params["aspectRatio"] = json!(aspect);
    }
    let body = json!({
        "instances": [{ "prompt": prompt }],
        "parameters": params
    });
    let resp = send_json_post(http, provider, &url, &body).await?;
    let preds = resp
        .get("predictions")
        .and_then(Value::as_array)
        .ok_or_else(|| LlmError::Protocol("Gemini Imagen 响应缺少 predictions".into()))?;
    let mut out = Vec::new();
    for p in preds {
        if let Some(b64) = p.get("bytesBase64Encoded").and_then(Value::as_str) {
            let bytes = base64::engine::general_purpose::STANDARD
                .decode(b64.trim())
                .map_err(|e| LlmError::Protocol(e.to_string()))?;
            let mime = validate_generated_image_bytes(&bytes)?.to_string();
            out.push(GeneratedMedia {
                bytes,
                mime,
                revised_prompt: None,
                remote_url: None,
            });
        }
    }
    if out.is_empty() {
        return Err(LlmError::Protocol("Gemini Imagen 未返回图片".into()));
    }
    Ok(out)
}

/// 2. 远端媒体结果下载（强校验 SSRF + 按 Content-Type 实施图片 20 MiB / 视频 128 MiB 有界分块读取）。
pub async fn download_media_bytes(
    http: &TracedHttpClient,
    url: &str,
    bearer_token: Option<&str>,
) -> Result<Vec<u8>, LlmError> {
    download_media_bytes_scoped(http, url, bearer_token, None, None).await
}

/// 带可选同源 Provider 白名单与自定义字节上限的媒体下载原语（逐跳无自动重定向 SSRF 校验 + 有界分块读取）。
pub async fn download_media_bytes_scoped(
    http: &TracedHttpClient,
    url: &str,
    bearer_token: Option<&str>,
    allowed_provider_base_url: Option<&str>,
    max_bytes_override: Option<usize>,
) -> Result<Vec<u8>, LlmError> {
    let mut resp = crate::ssrf::fetch_url_with_safe_redirects(
        http.observer().cloned(),
        url,
        bearer_token,
        allowed_provider_base_url,
        MEDIA_HTTP_TIMEOUT,
        "下载媒体结果",
    )
    .await?
    .response;
    if !resp.status().is_success() {
        let code = resp.status().as_u16();
        let should_retry = parse_should_retry_header(resp.headers());
        let detail = resp.read_error_body().await;
        let msg = match extract_error_detail(&detail) {
            Some(d) => format!("下载媒体结果失败（HTTP {code}）：{d}"),
            None => format!("下载媒体结果失败（HTTP {code}）"),
        };
        return Err(LlmError::HttpStatus {
            status_code: code,
            message: msg,
            retry_after_ms: None,
            should_retry,
            body: (!detail.is_empty()).then_some(detail),
        });
    }
    let is_image = resp
        .headers()
        .get(CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .is_some_and(|ct| ct.trim().to_ascii_lowercase().starts_with("image/"));
    let cap = max_bytes_override.unwrap_or(if is_image {
        MAX_GENERATED_IMAGE_BYTES
    } else {
        MAX_GENERATED_VIDEO_BYTES
    });
    read_traced_response_bounded(&mut resp, cap, "下载媒体结果").await
}

/// 分块有界读取 `TracedResponse` 响应体（同时前置校验 `Content-Length`，杜绝超大响应 OOM）。
pub(crate) async fn read_traced_response_bounded(
    resp: &mut crate::traced_http::TracedResponse,
    max_bytes: usize,
    label: &str,
) -> Result<Vec<u8>, LlmError> {
    let limit_msg = || {
        if max_bytes >= 1024 * 1024 {
            format!("{label}超过 {} MiB 安全上限", max_bytes / (1024 * 1024))
        } else {
            format!("{label}超过 {max_bytes} 字节安全上限")
        }
    };
    if let Some(cl) = resp
        .headers()
        .get(reqwest::header::CONTENT_LENGTH)
        .and_then(|v| v.to_str().ok())
        .and_then(|s| s.trim().parse::<u64>().ok())
    {
        if cl > max_bytes as u64 {
            return Err(LlmError::Protocol(limit_msg()));
        }
    }
    let mut bytes = Vec::new();
    while let Some(chunk) = resp
        .chunk()
        .await
        .map_err(|e| LlmError::Network(e.to_string()))?
    {
        if bytes.len().saturating_add(chunk.len()) > max_bytes {
            return Err(LlmError::Protocol(limit_msg()));
        }
        bytes.extend_from_slice(&chunk);
    }
    Ok(bytes)
}

/// 4. 语音识别 ASR（纯 Rust 手拼 RFC 7578 `multipart/form-data`，零额外 crate 膨胀，兼容 OpenAI Whisper / FunASR）。
#[allow(clippy::too_many_arguments)]
pub async fn transcribe_audio(
    http: &TracedHttpClient,
    provider: &Provider,
    model_wire_id: &str,
    audio_bytes: &[u8],
    file_name: &str,
    mime: &str,
    language: Option<&str>,
    prompt: Option<&str>,
) -> Result<String, LlmError> {
    let url = resolve_service_api_url(provider, "https://api.openai.com/v1", "audio/transcriptions");
    let boundary = format!("----MioBoundary{}", Uuid::new_v4().simple());
    let mut body = Vec::with_capacity(audio_bytes.len() + 512);

    let safe_name = sanitize_multipart_header_token(file_name, "audio.wav");
    let safe_mime = sanitize_multipart_header_token(mime, "audio/wav");

    append_multipart_field(&mut body, &boundary, "model", model_wire_id);
    if let Some(lang) = language.filter(|s| !s.trim().is_empty()) {
        append_multipart_field(&mut body, &boundary, "language", lang.trim());
    }
    if let Some(p) = prompt.filter(|s| !s.trim().is_empty()) {
        append_multipart_field(&mut body, &boundary, "prompt", p.trim());
    }
    body.extend_from_slice(
        format!(
            "--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"{safe_name}\"\r\nContent-Type: {safe_mime}\r\n\r\n"
        )
        .as_bytes(),
    );
    body.extend_from_slice(audio_bytes);
    body.extend_from_slice(format!("\r\n--{boundary}--\r\n").as_bytes());

    let mut req = http
        .post(&url)
        .timeout(MEDIA_HTTP_TIMEOUT)
        .header(
            CONTENT_TYPE,
            format!("multipart/form-data; boundary={boundary}"),
        )
        .body(body);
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
    let text_raw = resp
        .text_capped(8 * 1024 * 1024)
        .await
        .map_err(LlmError::Network)?;
    if let Ok(json_val) = serde_json::from_str::<Value>(&text_raw) {
        if let Some(t) = json_val.get("text").and_then(Value::as_str) {
            return Ok(t.to_string());
        }
    }
    Ok(text_raw)
}

/// 5. 语音合成 TTS（兼容 OpenAI `/audio/speech` / CosyVoice / FishAudio HTTP 代理）。
pub async fn synthesize_speech(
    http: &TracedHttpClient,
    provider: &Provider,
    model_wire_id: &str,
    text: &str,
    voice: &str,
    format: &str,
) -> Result<(Vec<u8>, String), LlmError> {
    let url = resolve_service_api_url(provider, "https://api.openai.com/v1", "audio/speech");
    let fmt = if format.trim().is_empty() {
        "mp3"
    } else {
        format.trim()
    };
    let voice_name = if voice.trim().is_empty() {
        "alloy"
    } else {
        voice.trim()
    };
    let body = json!({
        "model": model_wire_id,
        "input": text,
        "voice": voice_name,
        "response_format": fmt,
    });
    let mut req = http.post(&url).timeout(MEDIA_HTTP_TIMEOUT).json(&body);
    for (k, v) in auth_headers(provider) {
        if let (Ok(name), Ok(val)) = (
            HeaderName::from_bytes(k.as_bytes()),
            HeaderValue::from_str(&v),
        ) {
            req = req.header(name, val);
        }
    }
    let mut resp = req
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
    let mime = resp
        .headers()
        .get(CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .map(ToOwned::to_owned)
        .unwrap_or_else(|| match fmt {
            "wav" => "audio/wav".into(),
            "opus" => "audio/opus".into(),
            "flac" => "audio/flac".into(),
            _ => "audio/mpeg".into(),
        });
    let bytes = read_traced_response_bounded(&mut resp, MAX_TTS_AUDIO_BYTES, "语音合成响应").await?;
    Ok((bytes, mime))
}

fn append_multipart_field(buf: &mut Vec<u8>, boundary: &str, name: &str, value: &str) {
    buf.extend_from_slice(
        format!("--{boundary}\r\nContent-Disposition: form-data; name=\"{name}\"\r\n\r\n{value}\r\n")
            .as_bytes(),
    );
}

async fn send_json_post(
    http: &TracedHttpClient,
    provider: &Provider,
    url: &str,
    body: &Value,
) -> Result<Value, LlmError> {
    let mut req = http.post(url).timeout(MEDIA_HTTP_TIMEOUT).json(body);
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
    resp.json_capped::<Value>(64 * 1024 * 1024)
        .await
        .map_err(|e| LlmError::Protocol(format!("解析多模态 JSON 响应失败：{e}")))
}

fn size_to_aspect_ratio(size: &str) -> Option<&'static str> {
    match size.trim() {
        "1:1" | "1024x1024" => Some("1:1"),
        "16:9" | "1792x1024" | "1920x1080" => Some("16:9"),
        "9:16" | "1024x1792" | "1080x1920" => Some("9:16"),
        "4:3" | "1024x768" => Some("4:3"),
        "3:4" | "768x1024" => Some("3:4"),
        _ => None,
    }
}

pub(crate) fn sanitize_multipart_header_token(raw: &str, fallback: &str) -> String {
    let cleaned: String = raw
        .trim()
        .chars()
        .filter(|&c| !matches!(c, '\r' | '\n' | '"' | '\\' | '\0' | ';'))
        .collect();
    if cleaned.is_empty() {
        fallback.to_string()
    } else {
        cleaned
    }
}

pub(crate) fn is_blocked_ssrf_host(host: &str) -> bool {
    crate::ssrf::is_blocked_ssrf_host(host)
}

/// 严格按图片文件魔数校验字节头并返回权威 MIME；空字节或损坏/非图片字节（如 HTML 错误页、纯文本）返回 `None`。
/// 支持 PNG、JPEG、GIF (`GIF87a`/`GIF89a`)、WebP (`RIFF....WEBP`)、BMP (`BM` + 合法 BMP 头)、AVIF / HEIF (`....ftyp`)。
pub fn sniff_valid_image_mime(bytes: &[u8]) -> Option<&'static str> {
    if bytes.len() >= 8 && &bytes[0..8] == b"\x89PNG\r\n\x1a\n" {
        return Some("image/png");
    }
    if bytes.len() >= 3 && bytes[0] == 0xFF && bytes[1] == 0xD8 && bytes[2] == 0xFF {
        return Some("image/jpeg");
    }
    if bytes.len() >= 6 && (&bytes[0..6] == b"GIF87a" || &bytes[0..6] == b"GIF89a") {
        return Some("image/gif");
    }
    if bytes.len() >= 12 && &bytes[0..4] == b"RIFF" && &bytes[8..12] == b"WEBP" {
        return Some("image/webp");
    }
    if bytes.len() >= 26 && &bytes[0..2] == b"BM" {
        let declared_size = u32::from_le_bytes([bytes[2], bytes[3], bytes[4], bytes[5]]);
        let pixel_offset = u32::from_le_bytes([bytes[10], bytes[11], bytes[12], bytes[13]]);
        let dib_size = u32::from_le_bytes([bytes[14], bytes[15], bytes[16], bytes[17]]);
        if declared_size >= 26
            && pixel_offset >= 26
            && matches!(dib_size, 12 | 40 | 52 | 56 | 108 | 124)
        {
            return Some("image/bmp");
        }
    }
    if bytes.len() >= 12 && &bytes[4..8] == b"ftyp" {
        match &bytes[8..12] {
            b"avif" | b"avis" => return Some("image/avif"),
            b"heic" | b"heix" | b"heim" | b"heis" | b"hevc" | b"hevx" | b"hevm" | b"hevs"
            | b"mif1" | b"msf1" => return Some("image/heic"),
            _ => {}
        }
    }
    None
}

/// 校验上游生图返回的二进制字节必须携带合法图片魔数，损坏或非图片负载一律失败关闭拒收。
pub fn validate_generated_image_bytes(bytes: &[u8]) -> Result<&'static str, LlmError> {
    sniff_valid_image_mime(bytes)
        .ok_or_else(|| LlmError::Protocol("上游返回的图片数据损坏或格式不受支持".into()))
}

/// 兼容展示层的兜底 MIME 推断；生图持久化与入库校验严禁调用本函数，须改用 `sniff_valid_image_mime` / `validate_generated_image_bytes`。
pub fn detect_image_mime(bytes: &[u8]) -> &'static str {
    sniff_valid_image_mime(bytes).unwrap_or("image/png")
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::http::StatusCode;
    use axum::routing::post;
    use axum::{Json, Router};
    use mio_model::ProviderKind;
    use std::sync::{Arc, Mutex};
    use tokio::net::TcpListener;

    const ONE_PIXEL_PNG_B64: &str =
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==";

    fn make_provider(provider_type: ProviderType, base_url: &str, path: &str) -> Provider {
        Provider {
            id: "p1".into(),
            name: "Universal".into(),
            provider_type,
            base_url: base_url.into(),
            api_key: "sk-test".into(),
            path: path.into(),
            enabled: true,
            kind: ProviderKind::Model,
            thinking_passback: false,
            protocol_config: String::new(),
        }
    }

    #[test]
    fn image_protocol_kind_parses_aliases_and_maps_provider_type() {
        assert_eq!(ImageProtocolKind::parse("GEMINI"), ImageProtocolKind::Gemini);
        assert_eq!(ImageProtocolKind::parse("google"), ImageProtocolKind::Gemini);
        assert_eq!(ImageProtocolKind::Gemini.provider_type(), ProviderType::Google);
        assert_eq!(
            ImageProtocolKind::parse("ARK_SEEDREAM"),
            ImageProtocolKind::ArkSeedream
        );
        assert_eq!(
            ImageProtocolKind::parse("DASHSCOPE_QWEN_IMAGE"),
            ImageProtocolKind::DashScopeQwenImage
        );
        assert_eq!(ImageProtocolKind::parse("comfy_ui"), ImageProtocolKind::ComfyUi);
        assert_eq!(
            ImageProtocolKind::parse("unknown_proto"),
            ImageProtocolKind::OpenAiImages
        );
        assert_eq!(
            ImageProtocolKind::OpenAiImages.provider_type(),
            ProviderType::OpenAI
        );
        // 反例：带 gemini 字样的任意未知串不得靠子串猜测误判为 Google
        assert_eq!(
            ImageProtocolKind::parse("my_custom_gemini_proxy_v2"),
            ImageProtocolKind::OpenAiImages
        );
        assert_eq!(
            ImageProtocolKind::parse("my_custom_gemini_proxy_v2").provider_type(),
            ProviderType::OpenAI
        );
    }

    #[test]
    fn resolve_service_api_url_ignores_universal_chat_paths_and_respects_version_segments() {
        // 反例防护：通用提供商携带聊天默认路径不得劫持非聊天端点
        let openai_chat = make_provider(ProviderType::OpenAI, "https://api.openai.com/v1", "/chat/completions");
        assert_eq!(
            resolve_service_api_url(&openai_chat, "https://api.openai.com/v1", "images/generations"),
            "https://api.openai.com/v1/images/generations"
        );
        assert_eq!(
            resolve_service_api_url(&openai_chat, "https://api.openai.com/v1", "embeddings"),
            "https://api.openai.com/v1/embeddings"
        );
        assert_eq!(
            resolve_service_api_url(&openai_chat, "https://api.openai.com/v1", "rerank"),
            "https://api.openai.com/v1/rerank"
        );

        let openai_resp = make_provider(ProviderType::OpenAIResponses, "https://api.openai.com", "/responses");
        assert_eq!(
            resolve_service_api_url(&openai_resp, "https://api.openai.com/v1", "images/generations"),
            "https://api.openai.com/v1/images/generations"
        );

        let claude_msg = make_provider(ProviderType::Claude, "https://proxy.example.com/v2", "/messages");
        assert_eq!(
            resolve_service_api_url(&claude_msg, "https://api.openai.com/v1", "audio/speech"),
            "https://proxy.example.com/v2/audio/speech"
        );

        let google_models = make_provider(
            ProviderType::Google,
            "https://generativelanguage.googleapis.com/v1beta",
            "/models",
        );
        assert_eq!(
            resolve_service_api_url(
                &google_models,
                "https://generativelanguage.googleapis.com/v1beta",
                "models/imagen-3:predict",
            ),
            "https://generativelanguage.googleapis.com/v1beta/models/imagen-3:predict"
        );

        // 版本段识别：/api/v3、/compatible-mode/v1、/v4 等禁止重复拼接 /v1
        let ark_v3 = make_provider(ProviderType::OpenAI, "https://ark.cn-beijing.volces.com/api/v3", "");
        assert_eq!(
            resolve_service_api_url(&ark_v3, "https://api.openai.com/v1", "images/generations"),
            "https://ark.cn-beijing.volces.com/api/v3/images/generations"
        );
        let dash_compat = make_provider(
            ProviderType::OpenAI,
            "https://dashscope.aliyuncs.com/compatible-mode/v1",
            "/chat/completions",
        );
        assert_eq!(
            resolve_service_api_url(&dash_compat, "https://api.openai.com/v1", "embeddings"),
            "https://dashscope.aliyuncs.com/compatible-mode/v1/embeddings"
        );

        // 边界正例：主机名含 v3 但路径无版本段时仍应补 /v1；显式非聊天自定义路径应保留
        let host_v3 = make_provider(ProviderType::OpenAI, "https://v3.myproxy.example.com", "/chat/completions");
        assert_eq!(
            resolve_service_api_url(&host_v3, "https://api.openai.com/v1", "images/generations"),
            "https://v3.myproxy.example.com/v1/images/generations"
        );
        let custom_non_chat = make_provider(
            ProviderType::OpenAI,
            "https://proxy.example.com/api",
            "/custom/image-gen",
        );
        assert_eq!(
            resolve_service_api_url(&custom_non_chat, "https://api.openai.com/v1", "images/generations"),
            "https://proxy.example.com/api/custom/image-gen"
        );
    }

    #[tokio::test]
    async fn live_mock_universal_openai_provider_with_chat_path_hits_images_generations() {
        let hit_paths = Arc::new(Mutex::new(Vec::<String>::new()));
        let hits_ok = hit_paths.clone();
        let hits_bad = hit_paths.clone();

        let app = Router::new()
            .route(
                "/v1/images/generations",
                post(move |Json(body): Json<Value>| {
                    let hits = hits_ok.clone();
                    async move {
                        hits.lock().unwrap().push("/v1/images/generations".into());
                        assert_eq!(body["model"], "mio-mock-image");
                        (
                            StatusCode::OK,
                            Json(json!({
                                "data": [{ "b64_json": ONE_PIXEL_PNG_B64, "revised_prompt": "ok" }]
                            })),
                        )
                    }
                }),
            )
            .route(
                "/v1/chat/completions",
                post(move || {
                    let hits = hits_bad.clone();
                    async move {
                        hits.lock().unwrap().push("/v1/chat/completions".into());
                        (StatusCode::BAD_REQUEST, "must not hit chat path for image generation")
                    }
                }),
            );

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            axum::serve(listener, app).await.unwrap();
        });

        let provider = make_provider(
            ProviderType::OpenAI,
            &format!("http://{addr}/v1"),
            "/chat/completions",
        );
        let http = TracedHttpClient::from_client(
            reqwest::Client::builder().no_proxy().build().unwrap(),
        );
        let images = generate_image(&http, &provider, "mio-mock-image", "a blue cat", Some("1024x1024"), 1)
            .await
            .expect("universal provider with /chat/completions must generate image via /images/generations");
        assert_eq!(images.len(), 1);
        assert_eq!(images[0].mime, "image/png");
        assert!(!images[0].bytes.is_empty());
        assert_eq!(*hit_paths.lock().unwrap(), vec!["/v1/images/generations"]);
    }

    #[test]
    fn ssrf_host_check_blocks_ipv4_mapped_ipv6_and_preserves_public_and_fake_ip() {
        for blocked in [
            "127.0.0.1",
            "localhost",
            "localhost.",
            "sub.localhost",
            "printer.local",
            "169.254.169.254",
            "metadata.google.internal",
            "10.0.0.1",
            "172.16.0.1",
            "192.168.1.1",
            "100.64.0.1",
            "0.0.0.0",
            "[::1]",
            "[fe80::1]",
            "[fc00::1]",
            "::ffff:127.0.0.1",
            "[::ffff:127.0.0.1]",
            "::ffff:169.254.169.254",
            "[::ffff:169.254.169.254]",
            "::ffff:10.0.0.1",
            "::ffff:100.64.0.1",
        ] {
            assert!(
                is_blocked_ssrf_host(blocked),
                "expected SSRF block for {blocked}"
            );
        }

        for allowed in ["api.openai.com", "1.1.1.1", "8.8.8.8", "198.18.0.1", "198.19.255.254"] {
            assert!(
                !is_blocked_ssrf_host(allowed),
                "expected public / TUN Fake-IP host to be allowed: {allowed}"
            );
        }
    }

    #[tokio::test]
    async fn download_media_bytes_enforces_ssrf_and_bounded_stream_cap() {
        use axum::routing::get;

        let http = TracedHttpClient::from_client(
            reqwest::Client::builder().no_proxy().build().unwrap(),
        );
        // 反例：无同源白名单时阻断 loopback / IMDS / IPv4-mapped IPv6
        for blocked in [
            "http://127.0.0.1:8765/secret",
            "https://169.254.169.254/latest/meta-data/",
            "http://[::ffff:127.0.0.1]:8765/secret",
            "https://[::ffff:169.254.169.254]/meta",
        ] {
            let err = download_media_bytes(&http, blocked, None)
                .await
                .expect_err(&format!("expected SSRF rejection for {blocked}"));
            assert!(
                err.to_string().contains("安全策略拦截"),
                "unexpected error for {blocked}: {err}"
            );
        }

        // 本地 Axum 实测：同源白名单放行正常下载，超出字节上限时中途拦截
        let app = Router::new()
            .route(
                "/small.bin",
                get(|| async { ([(CONTENT_TYPE, "application/octet-stream")], vec![7u8; 64]) }),
            )
            .route(
                "/oversized.png",
                get(|| async { ([(CONTENT_TYPE, "image/png")], vec![0x89u8; 4096]) }),
            );
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });

        let origin = format!("http://{addr}");
        let ok = download_media_bytes_scoped(
            &http,
            &format!("{origin}/small.bin"),
            None,
            Some(&origin),
            Some(1024),
        )
        .await
        .expect("same-origin within cap must succeed");
        assert_eq!(ok.len(), 64);

        let too_big = download_media_bytes_scoped(
            &http,
            &format!("{origin}/oversized.png"),
            None,
            Some(&origin),
            Some(1024),
        )
        .await
        .expect_err("oversized media response must be rejected");
        assert!(
            too_big.to_string().contains("安全上限"),
            "unexpected cap error: {too_big}"
        );
    }
}
