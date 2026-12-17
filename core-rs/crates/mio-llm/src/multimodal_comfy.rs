//! ComfyUI 工作流占位符注入、任务提交（支持可选 Bearer 鉴权）与历史结果拉取。

use crate::client::classify_reqwest_error;
use crate::multimodal::sniff_valid_image_mime;
use crate::traced_http::TracedHttpClient;
use crate::types::LlmError;
use crate::wire_trace::extract_error_detail;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::time::Duration;

const COMFY_HTTP_TIMEOUT: Duration = Duration::from_secs(120);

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

/// ComfyUI 工作流占位符递归注入（支持 `{{prompt}}` / `{{seed}}` / `{{width}}` 等）。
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

/// 提交 ComfyUI 工作流到 `POST {base_url}/prompt`，返回 `prompt_id`（无鉴权便捷包装）。
pub async fn comfy_submit_prompt(
    http: &TracedHttpClient,
    base_url: &str,
    workflow: &Value,
    client_id: &str,
) -> Result<String, LlmError> {
    comfy_submit_prompt_auth(http, base_url, None, workflow, client_id).await
}

/// 提交 ComfyUI 工作流（可选 Bearer API Key）。
pub async fn comfy_submit_prompt_auth(
    http: &TracedHttpClient,
    base_url: &str,
    api_key: Option<&str>,
    workflow: &Value,
    client_id: &str,
) -> Result<String, LlmError> {
    let base = base_url.trim().trim_end_matches('/');
    let url = format!("{base}/prompt");
    let body = json!({
        "prompt": workflow,
        "client_id": client_id,
    });
    let mut req = http.post(&url).timeout(COMFY_HTTP_TIMEOUT).json(&body);
    if let Some(key) = api_key.map(str::trim).filter(|s| !s.is_empty()) {
        req = req.bearer_auth(key);
    }
    let resp = req
        .send()
        .await
        .map_err(classify_reqwest_error)?;
    if !resp.status().is_success() {
        let code = resp.status().as_u16();
        let detail = resp.read_error_body().await;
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

/// 轮询 ComfyUI `/history/{prompt_id}` 并拉回生成图片字节（无鉴权便捷包装）。
pub async fn comfy_poll_history(
    http: &TracedHttpClient,
    base_url: &str,
    prompt_id: &str,
) -> Result<ComfyPollResult, LlmError> {
    comfy_poll_history_auth(http, base_url, None, prompt_id).await
}

/// 轮询 ComfyUI `/history/{prompt_id}` 并拉回生成图片字节（可选 Bearer API Key）。
pub async fn comfy_poll_history_auth(
    http: &TracedHttpClient,
    base_url: &str,
    api_key: Option<&str>,
    prompt_id: &str,
) -> Result<ComfyPollResult, LlmError> {
    let base = base_url.trim().trim_end_matches('/');
    let key_clean = api_key.map(str::trim).filter(|s| !s.is_empty());
    let url = format!("{base}/history/{prompt_id}");
    let mut req = http.get(&url).timeout(COMFY_HTTP_TIMEOUT);
    if let Some(k) = key_clean {
        req = req.bearer_auth(k);
    }
    let resp = req
        .send()
        .await
        .map_err(classify_reqwest_error)?;
    if !resp.status().is_success() {
        let code = resp.status().as_u16();
        let detail = resp.read_error_body().await;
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

    let completed = entry
        .pointer("/status/completed")
        .and_then(Value::as_bool);
    let status_str = entry
        .pointer("/status/status_str")
        .and_then(Value::as_str)
        .unwrap_or("success");
    if completed == Some(false) && !status_str.eq_ignore_ascii_case("error") {
        return Ok(ComfyPollResult {
            done: false,
            failed: false,
            error: None,
            images: Vec::new(),
        });
    }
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
    let mut last_protocol_error: Option<String> = None;
    if let Some(outputs) = entry.get("outputs").and_then(Value::as_object) {
        for node_out in outputs.values() {
            for media_key in ["images", "gifs", "videos"] {
                let Some(arr) = node_out.get(media_key).and_then(Value::as_array) else {
                    continue;
                };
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
                    let view_url = match reqwest::Url::parse(&format!("{base}/view")) {
                        Ok(mut u) => {
                            u.query_pairs_mut()
                                .append_pair("filename", filename)
                                .append_pair("subfolder", subfolder)
                                .append_pair("type", kind);
                            u.to_string()
                        }
                        Err(_) => format!(
                            "{base}/view?filename={filename}&subfolder={subfolder}&type={kind}"
                        ),
                    };
                    let mut dl_req = http.get(&view_url).timeout(COMFY_HTTP_TIMEOUT);
                    if let Some(k) = key_clean {
                        dl_req = dl_req.bearer_auth(k);
                    }
                    match dl_req.send().await {
                        Ok(dl) if dl.status().is_success() => match dl.bytes().await {
                            Ok(bytes) => {
                                if let Some(mime) = detect_comfy_media_mime(&bytes) {
                                    images.push(ComfyOutputImage {
                                        filename: filename.to_string(),
                                        subfolder: subfolder.to_string(),
                                        kind: kind.to_string(),
                                        bytes,
                                        mime: mime.to_string(),
                                    });
                                } else {
                                    last_protocol_error = Some(format!(
                                        "上游返回的图片数据损坏或格式不受支持（{filename}）"
                                    ));
                                }
                            }
                            Err(e) => last_dl_error = Some(format!("读取 {filename} 字节失败：{e}")),
                        },
                        Ok(dl) => {
                            last_dl_error =
                                Some(format!("下载 {filename} 返回 HTTP {}", dl.status().as_u16()));
                        }
                        Err(e) => last_dl_error = Some(format!("下载 {filename} 网络失败：{e}")),
                    }
                }
            }
        }
    }
    if expected_images > 0 && images.is_empty() {
        if let Some(proto_err) = last_protocol_error {
            return Err(LlmError::Protocol(proto_err));
        }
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

fn detect_comfy_media_mime(bytes: &[u8]) -> Option<&'static str> {
    if let Some(img_mime) = sniff_valid_image_mime(bytes) {
        return Some(img_mime);
    }
    if bytes.len() >= 12 && &bytes[4..8] == b"ftyp" {
        return Some("video/mp4");
    }
    if bytes.starts_with(&[0x1A, 0x45, 0xDF, 0xA3]) {
        return Some("video/webm");
    }
    None
}
