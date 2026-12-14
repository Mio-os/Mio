//! 媒体配置（`IMAGE` / `VIDEO`）与 JVM `media_profile` 扁平格式双向编解码：
//! - 严格对齐 JVM `AdvancedImageProfiles.kt` 与 `VideoProfiles.kt`：
//!   `payload_json` 直接存扁平的 profile JSON 字段 + 可选 `"sealedKey"`（经 `ApiKeyCipher` 加密）；
//! - 读时同时兼容旧版 Rust 嵌套 `{"profile": {...}, "apiKey": "..."}` 形态，零数据丢失。

use mio_db::MioDb;
use mio_model::{AdvancedImageAccessDto, VideoAccessDto};
use serde_json::{Map, Value};

pub(crate) fn encode_flat_media_profile(
    db: &MioDb,
    profile: &Value,
    api_key: &str,
) -> Result<String, String> {
    let mut obj = profile.as_object().cloned().unwrap_or_else(Map::new);
    obj.remove("sealedKey");
    if !api_key.is_empty() {
        obj.insert("sealedKey".into(), Value::String(db.cipher().encrypt(api_key)));
    }
    serde_json::to_string(&Value::Object(obj)).map_err(|e| e.to_string())
}

pub(crate) fn load_image_profiles_from_db(db: &MioDb) -> Vec<AdvancedImageAccessDto> {
    load_flat_or_legacy(db, "IMAGE")
        .into_iter()
        .map(|(profile, api_key)| AdvancedImageAccessDto { profile, api_key })
        .collect()
}

pub(crate) fn load_video_profiles_from_db(db: &MioDb) -> Vec<VideoAccessDto> {
    load_flat_or_legacy(db, "VIDEO")
        .into_iter()
        .map(|(profile, api_key)| VideoAccessDto { profile, api_key })
        .collect()
}

fn load_flat_or_legacy(db: &MioDb, kind: &str) -> Vec<(Value, String)> {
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
                let api_key = cipher.decrypt(raw_key);
                return Some((inner.clone(), api_key));
            }
            // 标准 JVM 扁平格式：{"id": ..., "name": ..., ..., "sealedKey": "..."}
            let mut clean = obj.clone();
            let sealed = clean
                .remove("sealedKey")
                .and_then(|v| v.as_str().map(ToString::to_string))
                .unwrap_or_default();
            let api_key = if sealed.is_empty() {
                String::new()
            } else {
                cipher.decrypt(&sealed)
            };
            Some((Value::Object(clean), api_key))
        })
        .collect()
}
