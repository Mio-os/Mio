//! 媒体配置（`IMAGE` / `VIDEO`）与 JVM `media_profile` 扁平格式双向编解码：
//! - 严格对齐 JVM `AdvancedImageProfiles.kt` 与 `VideoProfiles.kt`：
//!   `payload_json` 直接存扁平的 profile JSON 字段 + 可选 `"sealedKey"`（经共享 `ApiKeyCipher` `enc:v1:` 加密）；
//! - 读时自动回填 JVM `ComfyWorkflowStore` 外置的 `workflowVersion` → `workflow`（`comfy-workflows/{image|video}/<sha256>.json`）；
//! - 同时兼容旧版 Rust 嵌套 `{"profile": {...}, "apiKey": "..."}` 形态，并拦截旧版 Android 私有 AAD 密文防止当作明文密钥外发。

use base64::Engine;
use mio_db::MioDb;
use mio_llm::{validate_http_url, validate_optional_http_url};
use mio_model::{AdvancedImageAccessDto, VideoAccessDto};
use serde_json::{Map, Value};
use std::path::Path;

pub(crate) fn validate_and_extract_media_profile_id(
    profile: &Value,
    kind_label: &str,
) -> Result<String, String> {
    let id = profile
        .get("id")
        .and_then(Value::as_str)
        .map(str::trim)
        .unwrap_or("");
    if id.is_empty() {
        return Err(format!("{kind_label}缺少有效的 id"));
    }
    let name = profile
        .get("name")
        .and_then(Value::as_str)
        .map(str::trim)
        .unwrap_or("");
    if name.is_empty() {
        return Err(format!("请填写{kind_label}名称"));
    }
    let base_url = profile
        .get("baseUrl")
        .and_then(Value::as_str)
        .unwrap_or("");
    validate_http_url(base_url, "Base URL")?;
    Ok(id.to_string())
}

pub(crate) fn validate_voice_profiles(profiles: &[Value]) -> Result<(), String> {
    for profile in profiles {
        let name = profile
            .get("name")
            .and_then(Value::as_str)
            .map(str::trim)
            .unwrap_or("");
        if name.is_empty() {
            return Err("请填写语音渠道名称".to_string());
        }
        let base_url = profile
            .get("baseUrl")
            .and_then(Value::as_str)
            .unwrap_or("");
        validate_optional_http_url(base_url, "Base URL")?;
    }
    Ok(())
}

pub(crate) fn encode_flat_media_profile(
    db: &MioDb,
    profile: &Value,
    api_key: &str,
) -> Result<String, String> {
    let mut obj = profile.as_object().cloned().unwrap_or_else(Map::new);
    obj.remove("sealedKey");
    if !api_key.is_empty() {
        let sealed = db.cipher().try_encrypt(api_key)?;
        obj.insert("sealedKey".into(), Value::String(sealed));
    }
    serde_json::to_string(&Value::Object(obj)).map_err(|e| e.to_string())
}

pub(crate) fn load_image_profiles_from_db(
    db: &MioDb,
    data_dir: &Path,
) -> Vec<AdvancedImageAccessDto> {
    load_flat_or_legacy(db, "IMAGE", &data_dir.join("comfy-workflows").join("image"))
        .into_iter()
        .map(|(profile, api_key)| AdvancedImageAccessDto { profile, api_key })
        .collect()
}

pub(crate) fn load_video_profiles_from_db(db: &MioDb, data_dir: &Path) -> Vec<VideoAccessDto> {
    load_flat_or_legacy(db, "VIDEO", &data_dir.join("comfy-workflows").join("video"))
        .into_iter()
        .map(|(profile, api_key)| VideoAccessDto { profile, api_key })
        .collect()
}

fn load_flat_or_legacy(db: &MioDb, kind: &str, workflow_dir: &Path) -> Vec<(Value, String)> {
    let cipher = db.cipher();
    db.list_media_profiles(kind)
        .unwrap_or_default()
        .into_iter()
        .filter_map(|(_, payload)| {
            let val: Value = serde_json::from_str(&payload).ok()?;
            let obj = val.as_object()?;
            // 旧版 Rust 嵌套格式：{"profile": {...}, "apiKey": "..."}
            if let Some(inner) = obj.get("profile").filter(|v| v.is_object()) {
                let raw_key = obj.get("apiKey").and_then(Value::as_str).unwrap_or("");
                let api_key = decode_media_api_key(cipher, raw_key);
                let mut clean = inner.as_object().cloned().unwrap_or_default();
                hydrate_workflow_version(&mut clean, workflow_dir);
                return Some((Value::Object(clean), api_key));
            }
            // 标准 JVM 扁平格式：{"id": ..., "name": ..., ..., "sealedKey": "..."}
            let mut clean = obj.clone();
            let sealed = clean
                .remove("sealedKey")
                .and_then(|v| v.as_str().map(ToString::to_string))
                .unwrap_or_default();
            hydrate_workflow_version(&mut clean, workflow_dir);
            let api_key = decode_media_api_key(cipher, &sealed);
            Some((Value::Object(clean), api_key))
        })
        .collect()
}

fn decode_media_api_key(cipher: &mio_db::ApiKeyCipher, sealed: &str) -> String {
    if sealed.is_empty() {
        return String::new();
    }
    if sealed.starts_with("enc:v1:") {
        return cipher.decrypt(sealed);
    }
    // 拦截旧版 Android 独立 AAD AES-GCM 原始 Base64 密文（解码为 >=29 字节非 UTF-8 二进制），避免误当明文密钥发给上游。
    if sealed.len() >= 40 && !sealed.contains(char::is_whitespace) {
        if let Ok(raw) = base64::engine::general_purpose::STANDARD.decode(sealed) {
            if raw.len() >= 29 && std::str::from_utf8(&raw).is_err() {
                return String::new();
            }
        }
    }
    cipher.decrypt(sealed)
}

fn hydrate_workflow_version(obj: &mut Map<String, Value>, workflow_dir: &Path) {
    if obj.get("workflow").is_some_and(|v| v.is_object()) {
        return;
    }
    let Some(hash) = obj
        .get("workflowVersion")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|h| h.len() == 64 && h.chars().all(|c| c.is_ascii_hexdigit()))
        .map(str::to_string)
    else {
        return;
    };
    let path = workflow_dir.join(format!("{hash}.json"));
    if let Ok(raw) = std::fs::read_to_string(&path) {
        if let Ok(graph) = serde_json::from_str::<Value>(&raw) {
            if graph.is_object() {
                obj.remove("workflowVersion");
                obj.insert("workflow".to_string(), graph);
            }
        }
    }
}
