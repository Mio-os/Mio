//! 语音（Gemini 音色管理/复刻）、高级生图 HTTP 与 ComfyUI 工作流节点校验辅助。

use mio_llm::TracedHttpClient;
use mio_model::{GeminiVoiceDto, Provider, ProviderKind, ProviderType};
use serde_json::{Map, Value};
use std::collections::BTreeSet;
use std::time::Duration;

/// 校验 ComfyUI 工作流里每一个节点的 `class_type` 是否都存在于 `/object_info` 定义表中。
pub fn verify_comfy_node_classes(
    defs: &Map<String, Value>,
    graph: &Value,
) -> Result<usize, String> {
    let nodes = graph
        .get("nodes")
        .and_then(Value::as_object)
        .or_else(|| graph.as_object());
    let Some(map) = nodes else {
        return Err("ComfyUI 工作流必须是有效的 JSON 对象".to_string());
    };
    let mut missing = BTreeSet::new();
    let mut node_count = 0usize;
    for node in map.values() {
        let Some(obj) = node.as_object() else {
            continue;
        };
        if let Some(ct) = obj
            .get("class_type")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            node_count += 1;
            if !defs.contains_key(ct) {
                missing.insert(ct.to_string());
            }
        }
    }
    if node_count == 0 {
        return Err("ComfyUI 工作流不包含任何有效节点（缺少 class_type）".to_string());
    }
    if !missing.is_empty() {
        let list: Vec<String> = missing.into_iter().collect();
        return Err(format!(
            "工作流包含服务端缺失的节点类型（{} 个）：{}",
            list.len(),
            list.join(", ")
        ));
    }
    Ok(node_count)
}

fn non_empty_str<'a>(val: &'a Value, keys: &[&str]) -> Option<&'a str> {
    for k in keys {
        if let Some(s) = val.get(*k).and_then(Value::as_str).map(str::trim) {
            if !s.is_empty() {
                return Some(s);
            }
        }
    }
    None
}

pub fn gemini_effective_base(profile: &Value) -> String {
    let raw = non_empty_str(profile, &["baseUrl", "endpoint"])
        .unwrap_or("https://generativelanguage.googleapis.com")
        .trim_end_matches('/');
    raw.strip_suffix("/v1beta")
        .or_else(|| raw.strip_suffix("/v1"))
        .unwrap_or(raw)
        .to_string()
}

#[derive(Debug, Clone)]
pub enum GeminiReplicateError {
    Unconfirmed,
    Failed(String),
}

fn parse_gemini_voice_obj(obj: &Map<String, Value>) -> Result<GeminiVoiceDto, String> {
    let id = obj
        .get("id")
        .or_else(|| obj.get("name"))
        .and_then(Value::as_str)
        .unwrap_or("");
    if !id.starts_with("voice_") && !id.starts_with("voices/") {
        return Err("Gemini 缺少云端音色 ID".to_string());
    }
    let display = obj
        .get("display_name")
        .or_else(|| obj.get("displayName"))
        .and_then(Value::as_str)
        .filter(|s| !s.trim().is_empty())
        .unwrap_or(id);
    let vtype = obj
        .get("type")
        .and_then(Value::as_str)
        .unwrap_or("replicated");
    Ok(GeminiVoiceDto {
        id: id.to_string(),
        display_name: display.to_string(),
        voice_type: vtype.to_string(),
    })
}

fn gemini_voice_failure_message(code: u16, body: &str, creating: bool) -> String {
    let reason = body.to_ascii_lowercase();
    let detail = match code {
        400 | 422 => {
            if reason.contains("consent") {
                "授权录音校验未通过，请由本人重新朗读声明"
            } else if reason.contains("audio") || reason.contains("sample") {
                "声音样本校验未通过"
            } else {
                "请检查请求参数"
            }
        }
        401 => "请检查 API Key",
        402 | 403 => {
            if creating {
                "请检查项目权限及 Paid Tier 1 资格"
            } else {
                "当前项目无权读取音色"
            }
        }
        429 => "项目配额已用尽或请求过于频繁",
        _ => "音色服务拒绝请求",
    };
    format!("Gemini HTTP {code}，{detail}")
}

pub async fn fetch_gemini_voices(
    http: &TracedHttpClient,
    profile: &Value,
) -> Result<Vec<GeminiVoiceDto>, String> {
    let base = gemini_effective_base(profile);
    let key = profile.get("apiKey").and_then(Value::as_str).unwrap_or("").trim();
    if key.is_empty() {
        return Err("请填写 API Key".to_string());
    }
    let mut ordered_ids: Vec<String> = Vec::new();
    let mut by_id: std::collections::HashMap<String, GeminiVoiceDto> =
        std::collections::HashMap::new();
    let mut seen_tokens: BTreeSet<String> = BTreeSet::new();
    let mut page_token = String::new();

    loop {
        let mut parsed = reqwest::Url::parse(&format!("{base}/v1beta/voices"))
            .map_err(|e| format!("无效的 Gemini 音色地址：{e}"))?;
        {
            let mut pairs = parsed.query_pairs_mut();
            pairs.append_pair("type", "replicated");
            pairs.append_pair("type", "prompted");
            if !page_token.is_empty() {
                pairs.append_pair("page_token", &page_token);
            }
        }
        let resp = http
            .inner()
            .get(parsed)
            .header("x-goog-api-key", key)
            .timeout(Duration::from_secs(120))
            .send()
            .await
            .map_err(|_| "无法连接 Gemini 音色服务".to_string())?;
        if !resp.status().is_success() {
            let code = resp.status().as_u16();
            let body = resp.text().await.unwrap_or_default();
            return Err(gemini_voice_failure_message(code, &body, false));
        }
        let page: Value = resp
            .json()
            .await
            .map_err(|_| "Gemini 音色响应不完整".to_string())?;
        if let Some(arr) = page.get("voices").and_then(Value::as_array) {
            for entry in arr {
                let Some(obj) = entry.as_object() else {
                    continue;
                };
                let vtype = obj.get("type").and_then(Value::as_str).unwrap_or("");
                if !matches!(vtype, "replicated" | "prompted") {
                    continue;
                }
                let voice = parse_gemini_voice_obj(obj)?;
                if !by_id.contains_key(&voice.id) {
                    ordered_ids.push(voice.id.clone());
                }
                by_id.insert(voice.id.clone(), voice);
            }
        }
        page_token = page
            .get("next_page_token")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string();
        if page_token.is_empty() {
            break;
        }
        if !seen_tokens.insert(page_token.clone()) {
            return Err("Gemini 音色列表返回重复分页".to_string());
        }
    }

    Ok(ordered_ids
        .into_iter()
        .filter_map(|id| by_id.remove(&id))
        .collect())
}

pub async fn replicate_gemini_voice_http(
    http: &TracedHttpClient,
    profile: &Value,
    name: &str,
    sample_bytes: &[u8],
    consent_bytes: &[u8],
) -> Result<GeminiVoiceDto, GeminiReplicateError> {
    let trimmed_name = name.trim();
    if trimmed_name.is_empty() || sample_bytes.is_empty() || consent_bytes.is_empty() {
        return Err(GeminiReplicateError::Failed(
            "请填写名称并提供两段录音".to_string(),
        ));
    }
    let base = gemini_effective_base(profile);
    let key = profile.get("apiKey").and_then(Value::as_str).unwrap_or("").trim();
    if key.is_empty() {
        return Err(GeminiReplicateError::Failed("请填写 API Key".to_string()));
    }
    use base64::Engine;
    let payload = serde_json::json!({
        "store": true,
        "voice": {
            "model": "gemini-3.8-flash-tts",
            "type": "replicated",
            "display_name": trimmed_name,
            "replicated": {
                "source_audio": {
                    "mime_type": "audio/wav",
                    "data": base64::engine::general_purpose::STANDARD.encode(sample_bytes),
                },
                "consent_audio": {
                    "mime_type": "audio/wav",
                    "data": base64::engine::general_purpose::STANDARD.encode(consent_bytes),
                },
            }
        }
    });
    let url = format!("{base}/v1beta/voices");
    let resp = http
        .inner()
        .post(&url)
        .header("x-goog-api-key", key)
        .timeout(Duration::from_secs(120))
        .json(&payload)
        .send()
        .await
        .map_err(|_| GeminiReplicateError::Unconfirmed)?;
    let status = resp.status();
    let code = status.as_u16();
    if code >= 500 || code == 408 {
        return Err(GeminiReplicateError::Unconfirmed);
    }
    let body = resp.text().await.unwrap_or_default();
    if !status.is_success() {
        return Err(GeminiReplicateError::Failed(gemini_voice_failure_message(
            code, &body, true,
        )));
    }
    let val: Value = serde_json::from_str(&body).map_err(|_| GeminiReplicateError::Unconfirmed)?;
    let obj = val.as_object().ok_or(GeminiReplicateError::Unconfirmed)?;
    let mut voice = parse_gemini_voice_obj(obj).map_err(|_| GeminiReplicateError::Unconfirmed)?;
    if obj
        .get("display_name")
        .and_then(Value::as_str)
        .map(str::trim)
        .is_none_or(str::is_empty)
    {
        voice.display_name = trimmed_name.to_string();
    }
    Ok(voice)
}

pub async fn generate_advanced_image_http(
    http: &TracedHttpClient,
    profile: &Value,
    api_key: &str,
    prompt: &str,
    aspect_ratio: &str,
) -> Result<Vec<u8>, String> {
    let base_url = non_empty_str(profile, &["baseUrl", "endpoint"])
        .unwrap_or("https://api.openai.com/v1")
        .to_string();
    let model_name = non_empty_str(profile, &["wireId", "model", "modelId"])
        .unwrap_or("gpt-image-1")
        .to_string();
    let path = profile
        .get("path")
        .and_then(Value::as_str)
        .unwrap_or("")
        .to_string();
    let ptype_str = non_empty_str(profile, &["protocol", "type"]).unwrap_or("OpenAI");
    let provider_type = if ptype_str.to_ascii_lowercase().contains("google")
        || ptype_str.to_ascii_lowercase().contains("gemini")
    {
        ProviderType::Google
    } else {
        ProviderType::OpenAI
    };
    let provider = Provider {
        id: profile
            .get("id")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string(),
        name: profile
            .get("name")
            .and_then(Value::as_str)
            .unwrap_or("AdvancedImage")
            .to_string(),
        provider_type,
        base_url,
        api_key: api_key.to_string(),
        path,
        enabled: true,
        kind: ProviderKind::Model,
        thinking_passback: false,
    };
    let size = match aspect_ratio.trim() {
        "16:9" => Some("1792x1024"),
        "9:16" => Some("1024x1792"),
        "4:3" => Some("1024x768"),
        "3:4" => Some("768x1024"),
        _ => Some("1024x1024"),
    };
    let imgs = mio_llm::multimodal::generate_image(http, &provider, &model_name, prompt, size, 1)
        .await
        .map_err(|e| e.to_string())?;
    imgs.into_iter()
        .next()
        .map(|i| i.bytes)
        .ok_or_else(|| "上游未返回高级生图结果".to_string())
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn verify_comfy_node_classes_detects_missing_nodes() {
        let mut defs = Map::new();
        defs.insert("KSampler".to_string(), json!({}));
        defs.insert("SaveImage".to_string(), json!({}));

        let ok_graph = json!({
            "1": { "class_type": "KSampler" },
            "2": { "class_type": "SaveImage" }
        });
        assert_eq!(verify_comfy_node_classes(&defs, &ok_graph).unwrap(), 2);

        let bad_graph = json!({
            "1": { "class_type": "KSampler" },
            "2": { "class_type": "NonExistentCustomNode" }
        });
        let err = verify_comfy_node_classes(&defs, &bad_graph).unwrap_err();
        assert!(err.contains("NonExistentCustomNode"), "unexpected err: {err}");
    }
}
