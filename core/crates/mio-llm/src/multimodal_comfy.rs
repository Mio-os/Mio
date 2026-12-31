//! ComfyUI 工作流占位符注入、任务提交（支持可选 Bearer 鉴权）与历史结果拉取。

use crate::client::classify_reqwest_error;
use crate::multimodal::{read_traced_response_bounded, sniff_valid_image_mime};
use crate::retry::parse_should_retry_header;
use crate::traced_http::TracedHttpClient;
use crate::types::LlmError;
use crate::wire_trace::extract_error_detail;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::time::Duration;

const COMFY_HTTP_TIMEOUT: Duration = Duration::from_secs(120);
/// 单张 ComfyUI `/view` 输出媒体下载上限（20 MiB，防超大响应 OOM）。
pub const MAX_COMFY_IMAGE_BYTES: usize = 20 * 1024 * 1024;
/// 单次 ComfyUI 历史任务最多拉取的输出媒体张数上限（防输出数组爆炸 DoS）。
pub const MAX_COMFY_OUTPUT_IMAGES: usize = 16;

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
            *s = substitute_placeholders_single_pass(s, vars);
        }
        _ => {}
    }
}

/// 单遍扫描 `{{key}}` 占位符替换，避免 `HashMap` 迭代顺序非确定性以及用户 `prompt` 内含 `{{seed}}` 等被二次注入。
fn substitute_placeholders_single_pass(input: &str, vars: &HashMap<String, String>) -> String {
    if !input.contains("{{") || vars.is_empty() {
        return input.to_string();
    }
    let mut out = String::with_capacity(input.len());
    let mut rest = input;
    while let Some(open) = rest.find("{{") {
        out.push_str(&rest[..open]);
        let after_open = &rest[open + 2..];
        if let Some(close) = after_open.find("}}") {
            let key = &after_open[..close];
            if let Some(val) = vars.get(key) {
                out.push_str(val);
                rest = &after_open[close + 2..];
                continue;
            }
        }
        out.push_str("{{");
        rest = after_open;
    }
    out.push_str(rest);
    out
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
        let should_retry = parse_should_retry_header(resp.headers());
        let detail = resp.read_error_body().await;
        let message = match extract_error_detail(&detail) {
            Some(d) => format!("ComfyUI 提交失败（{code}）：{d}"),
            None => format!("ComfyUI 提交失败（{code}）"),
        };
        return Err(LlmError::HttpStatus {
            status_code: code,
            message,
            retry_after_ms: None,
            should_retry,
            body: (!detail.is_empty()).then_some(detail),
        });
    }
    let val: Value = resp
        .json_capped(16 * 1024 * 1024)
        .await
        .map_err(LlmError::Protocol)?;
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
    comfy_poll_history_with_limits(
        http,
        base_url,
        api_key,
        prompt_id,
        MAX_COMFY_IMAGE_BYTES,
        MAX_COMFY_OUTPUT_IMAGES,
    )
    .await
}

async fn comfy_poll_history_with_limits(
    http: &TracedHttpClient,
    base_url: &str,
    api_key: Option<&str>,
    prompt_id: &str,
    max_image_bytes: usize,
    max_output_images: usize,
) -> Result<ComfyPollResult, LlmError> {
    let base = base_url.trim().trim_end_matches('/');
    let trimmed_id = prompt_id.trim();
    if trimmed_id.is_empty() || trimmed_id == "." || trimmed_id == ".." {
        return Err(LlmError::Protocol("ComfyUI prompt_id 无效".into()));
    }
    let encoded_id = encode_url_path_segment(trimmed_id);
    let key_clean = api_key.map(str::trim).filter(|s| !s.is_empty());
    let url = format!("{base}/history/{encoded_id}");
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
        let should_retry = parse_should_retry_header(resp.headers());
        let detail = resp.read_error_body().await;
        let message = match extract_error_detail(&detail) {
            Some(d) => format!("ComfyUI 历史查询失败（{code}）：{d}"),
            None => format!("ComfyUI 历史查询失败（{code}）"),
        };
        return Err(LlmError::HttpStatus {
            status_code: code,
            message,
            retry_after_ms: None,
            should_retry,
            body: (!detail.is_empty()).then_some(detail),
        });
    }
    let val: Value = resp
        .json_capped(16 * 1024 * 1024)
        .await
        .map_err(LlmError::Protocol)?;
    let Some(entry) = val.get(trimmed_id) else {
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
        'outputs: for node_out in outputs.values() {
            for media_key in ["images", "gifs", "videos"] {
                let Some(arr) = node_out.get(media_key).and_then(Value::as_array) else {
                    continue;
                };
                for img in arr {
                    if expected_images >= max_output_images {
                        break 'outputs;
                    }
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
                        Ok(mut dl) if dl.status().is_success() => {
                            match read_traced_response_bounded(
                                &mut dl,
                                max_image_bytes,
                                &format!("下载 {filename}"),
                            )
                            .await
                            {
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
                                Err(LlmError::Protocol(msg)) => last_protocol_error = Some(msg),
                                Err(e) => {
                                    last_dl_error = Some(format!("读取 {filename} 字节失败：{e}"))
                                }
                            }
                        }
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

#[cfg(test)]
mod tests {
    use super::*;
    use axum::extract::Query;
    use axum::routing::get;
    use axum::{Json, Router};
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::sync::Arc;
    use tokio::net::TcpListener;

    const MINIMAL_PNG: &[u8] = b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR";

    #[tokio::test]
    async fn comfy_poll_caps_output_image_count_and_rejects_oversized_view_payload() {
        let view_hits = Arc::new(AtomicUsize::new(0));
        let hits_clone = view_hits.clone();

        let app = Router::new()
            .route(
                "/history/many",
                get(|| async {
                    let imgs: Vec<Value> = (0..24)
                        .map(|i| json!({ "filename": format!("img_{i}.png"), "subfolder": "", "type": "output" }))
                        .collect();
                    Json(json!({
                        "many": {
                            "status": { "completed": true, "status_str": "success" },
                            "outputs": { "9": { "images": imgs } }
                        }
                    }))
                }),
            )
            .route(
                "/history/huge",
                get(|| async {
                    Json(json!({
                        "huge": {
                            "status": { "completed": true, "status_str": "success" },
                            "outputs": { "9": { "images": [{ "filename": "bomb.png", "subfolder": "", "type": "output" }] } }
                        }
                    }))
                }),
            )
            .route(
                "/view",
                get(move |Query(params): Query<HashMap<String, String>>| {
                    let hits = hits_clone.clone();
                    async move {
                        hits.fetch_add(1, Ordering::SeqCst);
                        if params.get("filename").map(String::as_str) == Some("bomb.png") {
                            let mut big = vec![0u8; 4096];
                            big[..MINIMAL_PNG.len()].copy_from_slice(MINIMAL_PNG);
                            big
                        } else {
                            MINIMAL_PNG.to_vec()
                        }
                    }
                }),
            );

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });

        let http = TracedHttpClient::from_client(
            reqwest::Client::builder().no_proxy().build().unwrap(),
        );
        let base = format!("http://{addr}");

        // 正例 + 数量封顶：24 张输出图最多只拉取 MAX_COMFY_OUTPUT_IMAGES (16) 张
        let many = comfy_poll_history(&http, &base, "many").await.unwrap();
        assert!(many.done && !many.failed);
        assert_eq!(many.images.len(), MAX_COMFY_OUTPUT_IMAGES);
        assert_eq!(view_hits.load(Ordering::SeqCst), MAX_COMFY_OUTPUT_IMAGES);

        // 反例：单张 `/view` 超出字节上限时返回协议错误
        let err = comfy_poll_history_with_limits(&http, &base, None, "huge", 512, 16)
            .await
            .expect_err("oversized ComfyUI /view image must be rejected");
        assert!(
            err.to_string().contains("安全上限"),
            "unexpected ComfyUI cap error: {err}"
        );

        // 反例：非法 prompt_id（空或路径穿越）必须被拒绝且不会发往任意路径
        let dot_err = comfy_poll_history(&http, &base, "..")
            .await
            .expect_err(".. prompt_id must be rejected");
        assert!(dot_err.to_string().contains("无效"));
        assert_eq!(encode_url_path_segment("../secret?k=1"), "..%2Fsecret%3Fk%3D1");

        // 正例：带首尾空白的 prompt_id 与 URL 编码口路径一致，能查回对应条目
        let trimmed_res = comfy_poll_history(&http, &base, "  many  ").await.unwrap();
        assert!(trimmed_res.done && !trimmed_res.failed);
        assert_eq!(trimmed_res.images.len(), MAX_COMFY_OUTPUT_IMAGES);
    }

    #[test]
    fn inject_comfy_placeholders_is_single_pass_and_does_not_reinterpolate_values() {
        let mut wf = json!({
            "1": { "inputs": { "text": "prefix {{prompt}} suffix", "seed": "{{seed}}" } }
        });
        let mut vars = HashMap::new();
        vars.insert("prompt".to_string(), "literal {{seed}} text".to_string());
        vars.insert("seed".to_string(), "42".to_string());
        inject_comfy_placeholders(&mut wf, &vars);
        assert_eq!(wf["1"]["inputs"]["text"], "prefix literal {{seed}} text suffix");
        assert_eq!(wf["1"]["inputs"]["seed"], 42);
    }
}
