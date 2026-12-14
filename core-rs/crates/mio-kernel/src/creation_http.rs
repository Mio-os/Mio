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

pub async fn fetch_gemini_voices(
    http: &TracedHttpClient,
    profile: &Value,
) -> Result<Vec<GeminiVoiceDto>, String> {
    let base = gemini_effective_base(profile);
    let key = profile.get("apiKey").and_then(Value::as_str).unwrap_or("").trim();
    if key.is_empty() {
        return Err("未配置 Gemini API Key".to_string());
    }
    let url = format!("{base}/v1beta/voices?type=replicated&type=prompted");
    let resp = http
        .get(&url)
        .header("x-goog-api-key", key)
        .timeout(Duration::from_secs(15))
        .send()
        .await
        .map_err(|e| format!("拉取 Gemini 音色列表失败：{e}"))?;
    if !resp.status().is_success() {
        return Err(format!("Gemini 音色接口返回 HTTP {}", resp.status().as_u16()));
    }
    let v: Value = resp.json().await.unwrap_or_default();
    Ok(v.get("voices")
        .and_then(Value::as_array)
        .map(|arr| {
            arr.iter()
                .filter_map(|item| {
                    let id = item.get("name").or_else(|| item.get("id")).and_then(Value::as_str)?;
                    let display = item
                        .get("displayName")
                        .or_else(|| item.get("display_name"))
                        .and_then(Value::as_str)
                        .unwrap_or(id);
                    let vtype = item
                        .get("type")
                        .and_then(Value::as_str)
                        .unwrap_or("replicated");
                    Some(GeminiVoiceDto {
                        id: id.to_string(),
                        display_name: display.to_string(),
                        voice_type: vtype.to_string(),
                    })
                })
                .collect()
        })
        .unwrap_or_default())
}

pub async fn replicate_gemini_voice_http(
    http: &TracedHttpClient,
    profile: &Value,
    name: &str,
    sample_bytes: &[u8],
    consent_bytes: &[u8],
) -> Result<GeminiVoiceDto, String> {
    if name.trim().is_empty() || sample_bytes.is_empty() || consent_bytes.is_empty() {
        return Err("音色名称、样本音频与授权音频均不能为空".to_string());
    }
    let base = gemini_effective_base(profile);
    let key = profile.get("apiKey").and_then(Value::as_str).unwrap_or("").trim();
    if key.is_empty() {
        return Err("未配置 Gemini API Key".to_string());
    }
    let model = non_empty_str(profile, &["model", "wireId"])
        .unwrap_or("gemini-2.5-flash-preview-tts");
    use base64::Engine;
    let payload = serde_json::json!({
        "store": true,
        "voice": {
            "model": model,
            "type": "replicated",
            "display_name": name,
            "replicated": {
                "source_audio": base64::engine::general_purpose::STANDARD.encode(sample_bytes),
                "consent_audio": base64::engine::general_purpose::STANDARD.encode(consent_bytes),
            }
        }
    });
    let url = format!("{base}/v1beta/voices");
    let resp = http
        .post(&url)
        .header("x-goog-api-key", key)
        .timeout(Duration::from_secs(60))
        .json(&payload)
        .send()
        .await
        .map_err(|e| format!("Gemini 音色复刻请求失败：{e}"))?;
    if !resp.status().is_success() {
        let status = resp.status().as_u16();
        let body = resp.text().await.unwrap_or_default();
        return Err(format!("Gemini 音色复刻返回 HTTP {status}: {body}"));
    }
    let val: Value = resp.json().await.unwrap_or_default();
    let id = val
        .get("name")
        .or_else(|| val.get("id"))
        .and_then(Value::as_str)
        .unwrap_or(name)
        .to_string();
    Ok(GeminiVoiceDto {
        id,
        display_name: name.to_string(),
        voice_type: "replicated".to_string(),
    })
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
