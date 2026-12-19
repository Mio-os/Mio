//! 语音配置持久化（严格对齐 JVM `VoiceProfilesRepositoryImpl.kt`）：
//! 语音配置落盘在 `provider (provider_kind = 'VOICE') + model (model_type IN ('TTS', 'ASR'))`，
//! 密钥存于 `provider.api_key`（经 `ApiKeyCipher` 加密），语音专有字段落 `model.capability_config` JSON。

use crate::{ApiKeyCipher, DbError};
use mio_model::VoiceProtocol;
use rusqlite::{params, Connection, OptionalExtension};
use serde_json::{Map, Value};
use std::collections::{HashMap, HashSet};
use uuid::Uuid;

pub fn list_voice_profiles(
    conn: &Connection,
    cipher: &ApiKeyCipher,
) -> Result<Vec<Value>, DbError> {
    let mut rows = query_voice_profiles(conn, cipher)?;
    if rows.is_empty() {
        // 兼容旧版 Rust 存在 `media_profile (kind = 'VOICE')` 的数据：自动一次性迁移至 provider+model
        let legacy: Vec<String> = {
            let mut stmt = conn.prepare(
                "SELECT payload_json FROM media_profile WHERE kind = 'VOICE' ORDER BY updated_at ASC, id ASC",
            )?;
            let mapped = stmt.query_map([], |r| r.get::<_, String>(0))?;
            mapped.collect::<Result<Vec<_>, _>>()?
        };
        if !legacy.is_empty() {
            let mut migrated = Vec::new();
            for raw in legacy {
                if let Ok(mut val) = serde_json::from_str::<Value>(&raw) {
                    if let Some(obj) = val.as_object_mut() {
                        if let Some(k) = obj.get("apiKey").and_then(Value::as_str) {
                            let plain = cipher.decrypt(k);
                            obj.insert("apiKey".into(), Value::String(plain));
                        }
                    }
                    migrated.push(val);
                }
            }
            if !migrated.is_empty() {
                replace_voice_profiles(conn, cipher, &migrated)?;
                let _ = conn.execute("DELETE FROM media_profile WHERE kind = 'VOICE'", []);
                rows = query_voice_profiles(conn, cipher)?;
            }
        }
    }
    Ok(rows)
}

fn query_voice_profiles(
    conn: &Connection,
    cipher: &ApiKeyCipher,
) -> Result<Vec<Value>, DbError> {
    let mut stmt = conn.prepare(
        "SELECT m.id, m.wire_id, m.display_name, m.model_type, m.capability_config, m.enabled,
                p.base_url, p.api_key
         FROM model m
         INNER JOIN provider p ON p.id = m.provider_id
         WHERE p.provider_kind = 'VOICE' AND m.model_type IN ('TTS', 'ASR')
         ORDER BY p.sort_order ASC, m.display_name ASC, m.id ASC",
    )?;
    let iter = stmt.query_map([], |r| {
        let id: String = r.get(0)?;
        let wire_id: String = r.get(1)?;
        let display_name: String = r.get(2)?;
        let model_type: String = r.get(3)?;
        let cap_raw: String = r.get(4)?;
        let enabled: bool = r.get::<_, i64>(5)? != 0;
        let base_url: String = r.get(6)?;
        let api_key_enc: String = r.get(7)?;
        let api_key = cipher.decrypt(&api_key_enc);
        let cap: Map<String, Value> = serde_json::from_str::<Value>(&cap_raw)
            .ok()
            .and_then(|v| v.as_object().cloned())
            .unwrap_or_default();

        let protocol = cap
            .get("protocol")
            .and_then(Value::as_str)
            .filter(|s| !s.is_empty())
            .unwrap_or("OpenAICompat")
            .to_string();
        let format_raw = cap
            .get("format")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string();
        let format = if format_raw.is_empty() {
            VoiceProtocol::parse(&protocol)
                .default_tts_format()
                .to_string()
        } else {
            format_raw
        };
        let max_chars = cap
            .get("maxCharsPerSegment")
            .and_then(Value::as_i64)
            .filter(|&n| n > 0)
            .unwrap_or(3000);
        let kind = if model_type.eq_ignore_ascii_case("ASR") {
            "ASR"
        } else {
            "TTS"
        };

        let mut obj = Map::new();
        obj.insert("id".into(), Value::String(id));
        obj.insert("name".into(), Value::String(display_name));
        obj.insert("kind".into(), Value::String(kind.into()));
        obj.insert("protocol".into(), Value::String(protocol));
        obj.insert("baseUrl".into(), Value::String(base_url));
        obj.insert("apiKey".into(), Value::String(api_key));
        obj.insert(
            "path".into(),
            Value::String(
                cap.get("path")
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string(),
            ),
        );
        obj.insert("model".into(), Value::String(wire_id));
        obj.insert(
            "voice".into(),
            Value::String(
                cap.get("voice")
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string(),
            ),
        );
        obj.insert(
            "voiceDisplayName".into(),
            Value::String(
                cap.get("voiceDisplayName")
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string(),
            ),
        );
        obj.insert(
            "instruction".into(),
            Value::String(
                cap.get("instruction")
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string(),
            ),
        );
        obj.insert("format".into(), Value::String(format));
        obj.insert("maxCharsPerSegment".into(), Value::Number(max_chars.into()));
        obj.insert("enabled".into(), Value::Bool(enabled));
        obj.insert(
            "ttsPlaybackMode".into(),
            Value::String(
                cap.get("ttsPlaybackMode")
                    .and_then(Value::as_str)
                    .unwrap_or("Batch")
                    .to_string(),
            ),
        );
        Ok(Value::Object(obj))
    })?;
    iter.collect::<Result<Vec<_>, _>>().map_err(Into::into)
}

pub fn replace_voice_profiles(
    conn: &Connection,
    cipher: &ApiKeyCipher,
    profiles: &[Value],
) -> Result<(), DbError> {
    let tx = conn.unchecked_transaction()?;

    // 读取现有 VOICE 渠道（解密后用于按 baseUrl + 明文 key 复用，对齐 JVM VoiceProfilesRepositoryImpl）
    let mut voice_providers: Vec<(String, String, String)> = {
        let mut stmt = tx.prepare(
            "SELECT id, base_url, api_key FROM provider WHERE provider_kind = 'VOICE' ORDER BY sort_order ASC, id ASC",
        )?;
        let rows = stmt.query_map([], |r| {
            let id: String = r.get(0)?;
            let url: String = r.get(1)?;
            let enc: String = r.get(2)?;
            Ok((id, url, cipher.decrypt(&enc)))
        })?;
        rows.collect::<Result<Vec<_>, _>>()?
    };
    let voice_provider_ids: HashSet<String> = voice_providers.iter().map(|p| p.0.clone()).collect();

    let existing_models: Vec<(String, String)> = {
        let mut stmt = tx.prepare(
            "SELECT id, provider_id FROM model WHERE model_type IN ('TTS', 'ASR')",
        )?;
        let rows = stmt.query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)))?;
        rows.collect::<Result<Vec<_>, _>>()?
            .into_iter()
            .filter(|(_, pid)| voice_provider_ids.contains(pid))
            .collect()
    };
    let old_provider_ids: HashSet<String> = existing_models.iter().map(|(_, p)| p.clone()).collect();
    let mut next_sort: i64 = tx
        .query_row("SELECT COALESCE(MAX(sort_order) + 1, 0) FROM provider", [], |r| r.get(0))
        .unwrap_or(0);

    let mut written_model_ids: HashSet<String> = HashSet::new();
    let mut key_cache: HashMap<(String, String), String> = HashMap::new();
    for (pid, url, key) in &voice_providers {
        key_cache.entry((url.clone(), key.clone())).or_insert_with(|| pid.clone());
    }

    for p in profiles {
        let raw_id = p.get("id").and_then(Value::as_str).unwrap_or("").trim();
        let model_id = if raw_id.is_empty() {
            Uuid::new_v4().to_string()
        } else {
            raw_id.to_string()
        };
        written_model_ids.insert(model_id.clone());

        let name = p.get("name").and_then(Value::as_str).unwrap_or("").trim();
        let model_wire = p.get("model").and_then(Value::as_str).unwrap_or("").trim();
        let display_name = if name.is_empty() { model_wire } else { name };
        let base_url = p.get("baseUrl").and_then(Value::as_str).unwrap_or("").to_string();
        let api_key = p.get("apiKey").and_then(Value::as_str).unwrap_or("").to_string();
        let kind_str = if p
            .get("kind")
            .and_then(Value::as_str)
            .is_some_and(|s| s.eq_ignore_ascii_case("ASR"))
        {
            "ASR"
        } else {
            "TTS"
        };
        let enabled = p.get("enabled").and_then(Value::as_bool).unwrap_or(true);

        let provider_id = if let Some(pid) = key_cache.get(&(base_url.clone(), api_key.clone())) {
            pid.clone()
        } else {
            let pid = Uuid::new_v4().to_string();
            let enc = cipher.try_encrypt(&api_key).map_err(DbError::Rejected)?;
            tx.execute(
                "INSERT INTO provider (id, name, provider_type, base_url, api_key, path, enabled, sort_order, provider_kind, thinking_passback, protocol_config)
                 VALUES (?1, ?2, 'OpenAI', ?3, ?4, '', 1, ?5, 'VOICE', 0, '')",
                params![pid, display_name, base_url, enc, next_sort],
            )?;
            next_sort += 1;
            voice_providers.push((pid.clone(), base_url.clone(), api_key.clone()));
            key_cache.insert((base_url, api_key), pid.clone());
            pid
        };

        let mut cap = Map::new();
        let protocol = p
            .get("protocol")
            .and_then(Value::as_str)
            .filter(|s| !s.is_empty())
            .unwrap_or("OpenAICompat");
        cap.insert("protocol".into(), Value::String(protocol.into()));
        cap.insert(
            "path".into(),
            Value::String(p.get("path").and_then(Value::as_str).unwrap_or("").into()),
        );
        cap.insert(
            "voice".into(),
            Value::String(p.get("voice").and_then(Value::as_str).unwrap_or("").into()),
        );
        if let Some(vdn) = p.get("voiceDisplayName").and_then(Value::as_str).filter(|s| !s.is_empty()) {
            cap.insert("voiceDisplayName".into(), Value::String(vdn.into()));
        }
        cap.insert(
            "instruction".into(),
            Value::String(p.get("instruction").and_then(Value::as_str).unwrap_or("").into()),
        );
        cap.insert(
            "format".into(),
            Value::String(p.get("format").and_then(Value::as_str).unwrap_or("").into()),
        );
        let max_chars = p
            .get("maxCharsPerSegment")
            .and_then(Value::as_i64)
            .filter(|&n| n > 0)
            .unwrap_or(3000);
        cap.insert("maxCharsPerSegment".into(), Value::Number(max_chars.into()));
        if kind_str == "TTS" {
            let mode = p
                .get("ttsPlaybackMode")
                .and_then(Value::as_str)
                .unwrap_or("Batch");
            cap.insert("ttsPlaybackMode".into(), Value::String(mode.into()));
        }
        let cap_json = serde_json::to_string(&Value::Object(cap)).unwrap_or_else(|_| "{}".into());
        let (in_mod, out_mod) = if kind_str == "TTS" {
            ("TEXT", "AUDIO")
        } else {
            ("AUDIO", "TEXT")
        };

        tx.execute(
            "INSERT INTO model (id, wire_id, display_name, provider_id, model_type, input_modalities, output_modalities,
                                context_tokens, temperature, top_p, max_output_tokens, thinking_config, capability_config, enabled)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, 0, NULL, NULL, NULL, '', ?8, ?9)
             ON CONFLICT(id) DO UPDATE SET
               wire_id=excluded.wire_id,
               display_name=excluded.display_name,
               provider_id=excluded.provider_id,
               model_type=excluded.model_type,
               input_modalities=excluded.input_modalities,
               output_modalities=excluded.output_modalities,
               capability_config=excluded.capability_config,
               enabled=excluded.enabled",
            params![
                model_id,
                model_wire,
                display_name,
                provider_id,
                kind_str,
                in_mod,
                out_mod,
                cap_json,
                i64::from(enabled),
            ],
        )?;
    }

    for (old_id, _) in &existing_models {
        if !written_model_ids.contains(old_id) {
            tx.execute("DELETE FROM model WHERE id = ?1", params![old_id])?;
        }
    }
    for pid in old_provider_ids {
        let count: i64 = tx
            .query_row(
                "SELECT COUNT(*) FROM model WHERE provider_id = ?1",
                params![pid],
                |r| r.get(0),
            )
            .optional()?
            .unwrap_or(0);
        if count == 0 {
            tx.execute(
                "DELETE FROM provider WHERE id = ?1 AND provider_kind = 'VOICE'",
                params![pid],
            )?;
        }
    }
    tx.commit()?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::schema::ensure_core_schema;
    use serde_json::json;

    #[test]
    fn voice_profiles_resolve_default_format_via_canonical_case_insensitive_protocol() {
        let conn = Connection::open_in_memory().unwrap();
        ensure_core_schema(&conn).unwrap();
        let cipher = ApiKeyCipher::in_memory();

        replace_voice_profiles(
            &conn,
            &cipher,
            &[
                json!({
                    "id": "vp-gemini-alias",
                    "name": "Gemini Alias",
                    "kind": "TTS",
                    "protocol": "geminitts",
                    "baseUrl": "https://generativelanguage.googleapis.com",
                    "apiKey": "k1",
                    "model": "gemini-3.8-flash-lite-tts",
                    "format": ""
                }),
                json!({
                    "id": "vp-dashscope-alias",
                    "name": "DashScope Alias",
                    "kind": "TTS",
                    "protocol": "dashscope",
                    "baseUrl": "https://dashscope.aliyuncs.com/api/v1",
                    "apiKey": "k2",
                    "model": "qwen3-tts-flash",
                    "format": ""
                }),
                json!({
                    "id": "vp-mimo-alias",
                    "name": "MiMo Alias",
                    "kind": "TTS",
                    "protocol": "xiaomimimo",
                    "baseUrl": "https://api.xiaomimimo.com/v1",
                    "apiKey": "k3",
                    "model": "mimo-tts",
                    "format": ""
                }),
                json!({
                    "id": "vp-eleven",
                    "name": "ElevenLabs",
                    "kind": "TTS",
                    "protocol": "elevenlabs",
                    "baseUrl": "https://api.elevenlabs.io/v1",
                    "apiKey": "k4",
                    "model": "eleven_v2",
                    "format": ""
                }),
                json!({
                    "id": "vp-explicit",
                    "name": "Explicit Ogg",
                    "kind": "TTS",
                    "protocol": "geminitts",
                    "baseUrl": "https://generativelanguage.googleapis.com",
                    "apiKey": "k5",
                    "model": "gemini-3.8-flash-lite-tts",
                    "format": "ogg"
                }),
            ],
        )
        .unwrap();

        let rows = list_voice_profiles(&conn, &cipher).unwrap();
        let format_of = |id: &str| {
            rows.iter()
                .find(|v| v["id"] == id)
                .and_then(|v| v["format"].as_str())
                .unwrap()
                .to_string()
        };
        assert_eq!(format_of("vp-gemini-alias"), "wav");
        assert_eq!(format_of("vp-dashscope-alias"), "wav");
        assert_eq!(format_of("vp-mimo-alias"), "wav");
        assert_eq!(format_of("vp-eleven"), "mp3");
        // 显式指定格式不得被协议默认值覆写
        assert_eq!(format_of("vp-explicit"), "ogg");
    }

    #[test]
    fn replace_voice_profiles_returns_err_instead_of_panicking_when_cipher_fails() {
        let conn = Connection::open_in_memory().unwrap();
        ensure_core_schema(&conn).unwrap();
        let blocker = std::env::temp_dir().join(format!("mio-vp-cipher-block-{}", Uuid::new_v4()));
        std::fs::write(&blocker, b"file-blocks-key-dir").unwrap();
        let broken_cipher = ApiKeyCipher::open(blocker.clone(), None);

        let err = replace_voice_profiles(
            &conn,
            &broken_cipher,
            &[json!({
                "id": "vp-err",
                "name": "Broken",
                "kind": "TTS",
                "protocol": "OpenAICompat",
                "baseUrl": "https://api.example.com/v1",
                "apiKey": "sk-secret",
                "model": "tts-1"
            })],
        )
        .expect_err("must propagate cipher error without panicking");
        assert!(
            matches!(err, DbError::Rejected(_)),
            "expected DbError::Rejected, got {err:?}"
        );
        let _ = std::fs::remove_file(&blocker);
    }
}
