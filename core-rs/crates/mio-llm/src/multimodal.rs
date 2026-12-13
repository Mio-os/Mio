//! 多模态纯 HTTP 管线：生图（OpenAI / Gemini Imagen / Seedream / Wanx）、ComfyUI 工作流提交与轮询、
//! 异步视频生成任务，以及语音识别（ASR `multipart/form-data`）与语音合成（TTS）。

use crate::types::LlmError;
use crate::util::{auth_headers, http_failure_message};
use crate::wire_trace::extract_error_detail;
use base64::Engine;
use mio_model::{Provider, ProviderType};
use reqwest::header::{HeaderName, HeaderValue, CONTENT_TYPE};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::time::Duration;
use uuid::Uuid;

const MEDIA_HTTP_TIMEOUT: Duration = Duration::from_secs(120);

#[derive(Debug, Clone)]
pub struct GeneratedMedia {
    pub bytes: Vec<u8>,
    pub mime: String,
    pub revised_prompt: Option<String>,
    pub remote_url: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComfyPollResult {
    pub done: bool,
    pub failed: bool,
    pub error: Option<String>,
    pub images: Vec<ComfyOutputImage>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComfyOutputImage {
    pub filename: String,
    pub subfolder: String,
    pub kind: String,
    pub bytes: Vec<u8>,
    pub mime: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct VideoTaskPoll {
    pub remote_task_id: String,
    pub status: String,
    pub video_url: Option<String>,
    pub error: Option<String>,
}

/// 1. 通用生图（OpenAI `/images/generations` 兼容 Seedream/Wanx + Gemini `:predict`）。
pub async fn generate_image(
    http: &reqwest::Client,
    provider: &Provider,
    model_wire_id: &str,
    prompt: &str,
    size: Option<&str>,
    n: u32,
) -> Result<Vec<GeneratedMedia>, LlmError> {
    if provider.provider_type == ProviderType::Google {
        return generate_image_gemini(http, provider, model_wire_id, prompt, size, n).await;
    }

    let url = resolve_api_url(provider, "https://api.openai.com/v1", "images/generations");
    let mut body = json!({
        "model": model_wire_id,
        "prompt": prompt,
        "n": n.clamp(1, 4),
        "response_format": "b64_json",
    });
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
            let mime = detect_image_mime(&bytes).to_string();
            out.push(GeneratedMedia {
                bytes,
                mime,
                revised_prompt: revised,
                remote_url: None,
            });
        } else if let Some(img_url) = item.get("url").and_then(Value::as_str) {
            let dl = http
                .get(img_url)
                .timeout(MEDIA_HTTP_TIMEOUT)
                .send()
                .await
                .map_err(|e| LlmError::Network(e.to_string()))?;
            if !dl.status().is_success() {
                let code = dl.status().as_u16();
                let detail = dl.text().await.unwrap_or_default();
                let msg = match extract_error_detail(&detail) {
                    Some(d) => format!("下载生图结果失败（HTTP {code}）：{d}"),
                    None => format!("下载生图结果失败（HTTP {code}）"),
                };
                return Err(LlmError::HttpStatus {
                    status_code: code,
                    message: msg,
                    retry_after_ms: None,
                });
            }
            let mime = dl
                .headers()
                .get(CONTENT_TYPE)
                .and_then(|v| v.to_str().ok())
                .map(|s| s.split(';').next().unwrap_or("image/png").trim().to_string())
                .unwrap_or_else(|| "image/png".to_string());
            let bytes = dl
                .bytes()
                .await
                .map_err(|e| LlmError::Network(e.to_string()))?
                .to_vec();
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
    http: &reqwest::Client,
    provider: &Provider,
    model_wire_id: &str,
    prompt: &str,
    size: Option<&str>,
    n: u32,
) -> Result<Vec<GeneratedMedia>, LlmError> {
    let base = provider.base_url.trim().trim_end_matches('/');
    let base = if base.is_empty() {
        "https://generativelanguage.googleapis.com/v1beta"
    } else {
        base
    };
    let model_path = if model_wire_id.starts_with("models/") {
        model_wire_id.to_string()
    } else {
        format!("models/{model_wire_id}")
    };
    let url = if !provider.path.trim().is_empty() {
        format!("{base}/{}", provider.path.trim().trim_start_matches('/'))
    } else {
        format!("{base}/{model_path}:predict")
    };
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
            let mime = p
                .get("mimeType")
                .and_then(Value::as_str)
                .unwrap_or_else(|| detect_image_mime(&bytes))
                .to_string();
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

/// 2. ComfyUI 工作流占位符递归注入（支持 `{{prompt}}` / `{{seed}}` / `{{width}}` 等）。
pub fn inject_comfy_placeholders(workflow: &mut Value, vars: &HashMap<String, String>) {
    match workflow {
        Value::Object(map) => {
            for val in map.values_mut() {
                inject_comfy_placeholders(val, vars);
            }
        }
        Value::Array(arr) => {
            for item in arr.iter_mut() {
                inject_comfy_placeholders(item, vars);
            }
        }
        Value::String(s) => {
            // 若整个字符串就是一个纯数值占位符（如 "{{seed}}"），允许直接转数字
            for (k, v) in vars {
                let exact = format!("{{{{{k}}}}}");
                if *s == exact {
                    if let Ok(n) = v.trim().parse::<i64>() {
                        *workflow = Value::Number(n.into());
                        return;
                    }
                    if let Ok(f) = v.trim().parse::<f64>() {
                        if let Some(num) = serde_json::Number::from_f64(f) {
                            *workflow = Value::Number(num);
                            return;
                        }
                    }
                    *s = v.clone();
                    return;
                }
            }
            let mut next = s.clone();
            for (k, v) in vars {
                let token = format!("{{{{{k}}}}}");
                if next.contains(&token) {
                    next = next.replace(&token, v);
                }
            }
            *s = next;
        }
        _ => {}
    }
}

/// 提交 ComfyUI 工作流到 `POST {base_url}/prompt`，返回 `prompt_id`。
pub async fn comfy_submit_prompt(
    http: &reqwest::Client,
    base_url: &str,
    workflow: &Value,
    client_id: &str,
) -> Result<String, LlmError> {
    let base = base_url.trim().trim_end_matches('/');
    let url = format!("{base}/prompt");
    let body = json!({
        "prompt": workflow,
        "client_id": client_id,
    });
    let resp = http
        .post(&url)
        .timeout(MEDIA_HTTP_TIMEOUT)
        .json(&body)
        .send()
        .await
        .map_err(|e| LlmError::Network(e.to_string()))?;
    if !resp.status().is_success() {
        let code = resp.status().as_u16();
        let detail = resp.text().await.unwrap_or_default();
        let message = match extract_error_detail(&detail) {
            Some(d) => format!("ComfyUI 提交失败（{code}）：{d}"),
            None => format!("ComfyUI 提交失败（{code}）"),
        };
        return Err(LlmError::HttpStatus {
            status_code: code,
            message,
            retry_after_ms: None,
        });
    }
    let val: Value = resp
        .json()
        .await
        .map_err(|e| LlmError::Protocol(e.to_string()))?;
    val.get("prompt_id")
        .and_then(Value::as_str)
        .map(ToOwned::to_owned)
        .ok_or_else(|| LlmError::Protocol("ComfyUI 响应缺少 prompt_id".into()))
}

/// 轮询 ComfyUI `/history/{prompt_id}` 并拉回生成图片字节。
pub async fn comfy_poll_history(
    http: &reqwest::Client,
    base_url: &str,
    prompt_id: &str,
) -> Result<ComfyPollResult, LlmError> {
    let base = base_url.trim().trim_end_matches('/');
    let url = format!("{base}/history/{prompt_id}");
    let resp = http
        .get(&url)
        .timeout(MEDIA_HTTP_TIMEOUT)
        .send()
        .await
        .map_err(|e| LlmError::Network(e.to_string()))?;
    if !resp.status().is_success() {
        let code = resp.status().as_u16();
        let detail = resp.text().await.unwrap_or_default();
        let message = match extract_error_detail(&detail) {
            Some(d) => format!("ComfyUI 历史查询失败（{code}）：{d}"),
            None => format!("ComfyUI 历史查询失败（{code}）"),
        };
        return Err(LlmError::HttpStatus {
            status_code: code,
            message,
            retry_after_ms: None,
        });
    }
    let val: Value = resp
        .json()
        .await
        .map_err(|e| LlmError::Protocol(e.to_string()))?;
    let Some(entry) = val.get(prompt_id) else {
        return Ok(ComfyPollResult {
            done: false,
            failed: false,
            error: None,
            images: Vec::new(),
        });
    };

    let status_str = entry
        .pointer("/status/status_str")
        .and_then(Value::as_str)
        .unwrap_or("success");
    if status_str.eq_ignore_ascii_case("error") {
        let err_detail = entry
            .pointer("/status/messages")
            .and_then(Value::as_array)
            .and_then(|arr| {
                arr.iter().rev().find_map(|item| {
                    let parts = item.as_array()?;
                    if parts.first().and_then(Value::as_str) == Some("execution_error") {
                        parts.get(1).and_then(|v| {
                            v.get("exception_message")
                                .and_then(Value::as_str)
                                .map(str::trim)
                                .filter(|s| !s.is_empty())
                                .map(ToOwned::to_owned)
                        })
                    } else {
                        None
                    }
                })
            })
            .unwrap_or_else(|| "ComfyUI 执行节点报错".to_string());
        return Ok(ComfyPollResult {
            done: true,
            failed: true,
            error: Some(err_detail),
            images: Vec::new(),
        });
    }

    let mut images = Vec::new();
    let mut expected_images = 0usize;
    let mut last_dl_error: Option<String> = None;
    if let Some(outputs) = entry.get("outputs").and_then(Value::as_object) {
        for node_out in outputs.values() {
            if let Some(arr) = node_out.get("images").and_then(Value::as_array) {
                for img in arr {
                    let Some(filename) = img.get("filename").and_then(Value::as_str) else {
                        continue;
                    };
                    expected_images += 1;
                    let subfolder = img
                        .get("subfolder")
                        .and_then(Value::as_str)
                        .unwrap_or("");
                    let kind = img.get("type").and_then(Value::as_str).unwrap_or("output");
                    let view_url = format!(
                        "{base}/view?filename={filename}&subfolder={subfolder}&type={kind}"
                    );
                    match http.get(&view_url).timeout(MEDIA_HTTP_TIMEOUT).send().await {
                        Ok(dl) if dl.status().is_success() => match dl.bytes().await {
                            Ok(raw) => {
                                let bytes = raw.to_vec();
                                let mime = detect_image_mime(&bytes).to_string();
                                images.push(ComfyOutputImage {
                                    filename: filename.to_string(),
                                    subfolder: subfolder.to_string(),
                                    kind: kind.to_string(),
                                    bytes,
                                    mime,
                                });
                            }
                            Err(e) => last_dl_error = Some(format!("读取 {filename} 字节失败：{e}")),
                        },
                        Ok(dl) => {
                            last_dl_error = Some(format!("下载 {filename} 返回 HTTP {}", dl.status().as_u16()));
                        }
                        Err(e) => last_dl_error = Some(format!("下载 {filename} 网络失败：{e}")),
                    }
                }
            }
        }
    }
    if expected_images > 0 && images.is_empty() {
        return Err(LlmError::Network(
            last_dl_error.unwrap_or_else(|| "ComfyUI 输出图片全部下载失败".into()),
        ));
    }
    Ok(ComfyPollResult {
        done: true,
        failed: false,
        error: None,
        images,
    })
}

/// 3. 视频生成异步任务提交与轮询（兼容 OpenAI / Seedance / Wanx 异步任务接口）。
pub async fn submit_video_task(
    http: &reqwest::Client,
    provider: &Provider,
    model_wire_id: &str,
    prompt: &str,
    image_url: Option<&str>,
    duration_sec: Option<u32>,
) -> Result<VideoTaskPoll, LlmError> {
    let url = resolve_api_url(provider, "https://api.openai.com/v1", "videos/generations");
    let mut body = json!({
        "model": model_wire_id,
        "prompt": prompt,
    });
    if let Some(img) = image_url.filter(|s| !s.trim().is_empty()) {
        body["image_url"] = json!(img.trim());
    }
    if let Some(dur) = duration_sec.filter(|d| *d > 0) {
        body["duration"] = json!(dur);
    }
    let resp = send_json_post(http, provider, &url, &body).await?;
    let remote_id = resp
        .get("id")
        .or_else(|| resp.get("task_id"))
        .or_else(|| resp.pointer("/data/id"))
        .or_else(|| resp.pointer("/data/task_id"))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned)
        .ok_or_else(|| LlmError::Protocol("视频生成接口未返回有效任务 ID（id/task_id）".into()))?;
    let status = resp
        .get("status")
        .or_else(|| resp.pointer("/data/status"))
        .and_then(Value::as_str)
        .unwrap_or("queued")
        .to_string();
    let video_url = extract_video_url(&resp);
    Ok(VideoTaskPoll {
        remote_task_id: remote_id,
        status,
        video_url,
        error: extract_json_error(&resp),
    })
}

pub async fn poll_video_task(
    http: &reqwest::Client,
    provider: &Provider,
    remote_task_id: &str,
) -> Result<VideoTaskPoll, LlmError> {
    let url = resolve_api_url(
        provider,
        "https://api.openai.com/v1",
        &format!("videos/generations/{remote_task_id}"),
    );
    let mut req = http.get(&url).timeout(MEDIA_HTTP_TIMEOUT);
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
        .map_err(|e| LlmError::Network(e.to_string()))?;
    if !resp.status().is_success() {
        let code = resp.status().as_u16();
        let detail = resp.text().await.unwrap_or_default();
        let message = match extract_error_detail(&detail) {
            Some(d) => format!("{}：{}", http_failure_message(code), d),
            None => http_failure_message(code),
        };
        return Err(LlmError::HttpStatus {
            status_code: code,
            message,
            retry_after_ms: None,
        });
    }
    let val: Value = resp
        .json()
        .await
        .map_err(|e| LlmError::Protocol(e.to_string()))?;
    let status = val
        .get("status")
        .or_else(|| val.pointer("/data/status"))
        .and_then(Value::as_str)
        .unwrap_or("running")
        .to_string();
    Ok(VideoTaskPoll {
        remote_task_id: remote_task_id.to_string(),
        status,
        video_url: extract_video_url(&val),
        error: extract_json_error(&val),
    })
}

/// 4. 语音识别 ASR（纯 Rust 手拼 RFC 7578 `multipart/form-data`，零额外 crate 膨胀，兼容 OpenAI Whisper / FunASR）。
#[allow(clippy::too_many_arguments)]
pub async fn transcribe_audio(
    http: &reqwest::Client,
    provider: &Provider,
    model_wire_id: &str,
    audio_bytes: &[u8],
    file_name: &str,
    mime: &str,
    language: Option<&str>,
    prompt: Option<&str>,
) -> Result<String, LlmError> {
    let url = resolve_api_url(provider, "https://api.openai.com/v1", "audio/transcriptions");
    let boundary = format!("----MioBoundary{}", Uuid::new_v4().simple());
    let mut body = Vec::with_capacity(audio_bytes.len() + 512);

    let safe_name = if file_name.trim().is_empty() {
        "audio.wav"
    } else {
        file_name.trim()
    };
    let safe_mime = if mime.trim().is_empty() {
        "audio/wav"
    } else {
        mime.trim()
    };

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
        .map_err(|e| LlmError::Network(e.to_string()))?;
    if !resp.status().is_success() {
        let code = resp.status().as_u16();
        let detail = resp.text().await.unwrap_or_default();
        let message = match extract_error_detail(&detail) {
            Some(d) => format!("{}：{}", http_failure_message(code), d),
            None => http_failure_message(code),
        };
        return Err(LlmError::HttpStatus {
            status_code: code,
            message,
            retry_after_ms: None,
        });
    }
    let text_raw = resp
        .text()
        .await
        .map_err(|e| LlmError::Network(e.to_string()))?;
    if let Ok(json_val) = serde_json::from_str::<Value>(&text_raw) {
        if let Some(t) = json_val.get("text").and_then(Value::as_str) {
            return Ok(t.to_string());
        }
    }
    Ok(text_raw)
}

/// 5. 语音合成 TTS（兼容 OpenAI `/audio/speech` / CosyVoice / FishAudio HTTP 代理）。
pub async fn synthesize_speech(
    http: &reqwest::Client,
    provider: &Provider,
    model_wire_id: &str,
    text: &str,
    voice: &str,
    format: &str,
) -> Result<(Vec<u8>, String), LlmError> {
    let url = resolve_api_url(provider, "https://api.openai.com/v1", "audio/speech");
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
    let resp = req
        .send()
        .await
        .map_err(|e| LlmError::Network(e.to_string()))?;
    if !resp.status().is_success() {
        let code = resp.status().as_u16();
        let detail = resp.text().await.unwrap_or_default();
        let message = match extract_error_detail(&detail) {
            Some(d) => format!("{}：{}", http_failure_message(code), d),
            None => http_failure_message(code),
        };
        return Err(LlmError::HttpStatus {
            status_code: code,
            message,
            retry_after_ms: None,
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
    let bytes = resp
        .bytes()
        .await
        .map_err(|e| LlmError::Network(e.to_string()))?
        .to_vec();
    Ok((bytes, mime))
}

fn append_multipart_field(buf: &mut Vec<u8>, boundary: &str, name: &str, value: &str) {
    buf.extend_from_slice(
        format!("--{boundary}\r\nContent-Disposition: form-data; name=\"{name}\"\r\n\r\n{value}\r\n")
            .as_bytes(),
    );
}

fn extract_video_url(val: &Value) -> Option<String> {
    val.get("video_url")
        .or_else(|| val.get("url"))
        .or_else(|| val.pointer("/content/video_url"))
        .or_else(|| val.pointer("/data/0/url"))
        .and_then(Value::as_str)
        .map(ToOwned::to_owned)
}

async fn send_json_post(
    http: &reqwest::Client,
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
        .map_err(|e| LlmError::Network(e.to_string()))?;
    if !resp.status().is_success() {
        let code = resp.status().as_u16();
        let detail = resp.text().await.unwrap_or_default();
        return Err(LlmError::HttpStatus {
            status_code: code,
            message: if detail.trim().is_empty() {
                http_failure_message(code)
            } else {
                format!(
                    "{} ({})",
                    http_failure_message(code),
                    detail.chars().take(180).collect::<String>()
                )
            },
            retry_after_ms: None,
        });
    }
    resp.json::<Value>()
        .await
        .map_err(|e| LlmError::Protocol(format!("解析多模态 JSON 响应失败：{e}")))
}

fn resolve_api_url(provider: &Provider, default_base: &str, suffix: &str) -> String {
    let base = provider.base_url.trim().trim_end_matches('/');
    let base = if base.is_empty() { default_base } else { base };
    if !provider.path.trim().is_empty() {
        let p = provider.path.trim().trim_start_matches('/');
        return format!("{base}/{p}");
    }
    if base.ends_with(&format!("/{suffix}")) {
        return base.to_string();
    }
    if base.ends_with("/v1") || base.contains("/v1/") || base.ends_with("/v2") {
        format!("{base}/{suffix}")
    } else {
        format!("{base}/v1/{suffix}")
    }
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

fn extract_json_error(val: &Value) -> Option<String> {
    let err = val.get("error")?;
    if err.is_null() {
        return None;
    }
    if let Some(s) = err.as_str() {
        return (!s.trim().is_empty()).then(|| s.trim().to_string());
    }
    err.get("message")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned)
        .or_else(|| Some(err.to_string()))
}

pub fn detect_image_mime(bytes: &[u8]) -> &'static str {
    if bytes.starts_with(&[0x89, 0x50, 0x4E, 0x47]) {
        "image/png"
    } else if bytes.starts_with(&[0xFF, 0xD8, 0xFF]) {
        "image/jpeg"
    } else if bytes.starts_with(b"RIFF") && bytes.len() >= 12 && &bytes[8..12] == b"WEBP" {
        "image/webp"
    } else if bytes.starts_with(b"GIF8") {
        "image/gif"
    } else {
        "image/png"
    }
}
