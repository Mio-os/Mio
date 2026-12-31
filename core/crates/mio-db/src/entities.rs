use crate::{ApiKeyCipher, DbError};
use mio_model::{
    Assistant, Modality, ModelInfo, ModelType, Provider, ProviderKind, ProviderType,
};
use rusqlite::{params, Connection, OptionalExtension};
use std::collections::HashMap;
use std::time::{SystemTime, UNIX_EPOCH};
use uuid::Uuid;

pub fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

// ---- Providers ----

pub fn list_providers(conn: &Connection, cipher: &ApiKeyCipher) -> Result<Vec<Provider>, DbError> {
    let mut stmt = conn.prepare(
        "SELECT id, name, provider_type, base_url, api_key, path,
                enabled, provider_kind, thinking_passback, protocol_config
         FROM provider
         WHERE provider_kind = 'MODEL'
         ORDER BY sort_order ASC, id ASC",
    )?;
    let rows = stmt.query_map([], |row| map_provider_row(row, cipher))?;
    rows.collect::<Result<Vec<_>, _>>().map_err(Into::into)
}

pub fn get_provider(
    conn: &Connection,
    id: &str,
    cipher: &ApiKeyCipher,
) -> Result<Option<Provider>, DbError> {
    conn.query_row(
        "SELECT id, name, provider_type, base_url, api_key, path,
                enabled, provider_kind, thinking_passback, protocol_config
         FROM provider WHERE id = ?1",
        params![id],
        |row| map_provider_row(row, cipher),
    )
    .optional()
    .map_err(Into::into)
}

pub fn upsert_provider(
    conn: &Connection,
    p: &Provider,
    cipher: &ApiKeyCipher,
) -> Result<(), DbError> {
    let sort_order: i64 = conn
        .query_row(
            "SELECT sort_order FROM provider WHERE id = ?1",
            params![p.id],
            |r| r.get(0),
        )
        .optional()?
        .unwrap_or_else(|| {
            conn.query_row("SELECT COALESCE(MAX(sort_order) + 1, 0) FROM provider", [], |r| r.get(0))
                .unwrap_or(0)
        });
    let encrypted_key = cipher.try_encrypt(&p.api_key).map_err(DbError::Rejected)?;
    conn.execute(
        "INSERT INTO provider (id, name, provider_type, base_url, api_key, path, enabled, sort_order, provider_kind, thinking_passback, protocol_config)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)
         ON CONFLICT(id) DO UPDATE SET
           name=excluded.name,
           provider_type=excluded.provider_type,
           base_url=excluded.base_url,
           api_key=excluded.api_key,
           path=excluded.path,
           enabled=excluded.enabled,
           provider_kind=excluded.provider_kind,
           thinking_passback=excluded.thinking_passback,
           protocol_config=excluded.protocol_config",
        params![
            p.id,
            p.name,
            p.provider_type.as_db_str(),
            p.base_url,
            encrypted_key,
            p.path,
            i64::from(p.enabled),
            sort_order,
            p.kind.as_db_str(),
            i64::from(p.thinking_passback),
            p.protocol_config,
        ],
    )?;
    Ok(())
}

pub fn delete_provider(conn: &Connection, id: &str) -> Result<(), DbError> {
    let tx = conn.unchecked_transaction()?;
    tx.execute("DELETE FROM model WHERE provider_id = ?1", params![id])?;
    tx.execute("DELETE FROM provider WHERE id = ?1", params![id])?;
    tx.commit()?;
    Ok(())
}

pub fn reorder_providers(conn: &Connection, ids: &[String]) -> Result<(), DbError> {
    let tx = conn.unchecked_transaction()?;
    for (idx, id) in ids.iter().enumerate() {
        tx.execute(
            "UPDATE provider SET sort_order = ?1 WHERE id = ?2",
            params![idx as i64, id],
        )?;
    }
    tx.commit()?;
    Ok(())
}

fn map_provider_row(
    row: &rusqlite::Row<'_>,
    cipher: &ApiKeyCipher,
) -> rusqlite::Result<Provider> {
    let ptype: String = row.get(2)?;
    let kind: String = row.get(7)?;
    let raw_key: String = row.get(4)?;
    Ok(Provider {
        id: row.get(0)?,
        name: row.get(1)?,
        provider_type: ProviderType::parse_db(&ptype),
        base_url: row.get(3)?,
        api_key: cipher.decrypt(&raw_key),
        path: row.get(5)?,
        enabled: row.get::<_, i64>(6)? != 0,
        kind: ProviderKind::parse_db(&kind),
        thinking_passback: row.get::<_, i64>(8)? != 0,
        protocol_config: row.get(9)?,
    })
}

// ---- Models ----

fn provider_name_map(conn: &Connection) -> Result<HashMap<String, String>, DbError> {
    let mut stmt = conn.prepare("SELECT id, name FROM provider")?;
    let map = stmt
        .query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)))?
        .collect::<Result<HashMap<_, _>, _>>()?;
    Ok(map)
}

pub fn list_models(conn: &Connection, provider_id: Option<&str>) -> Result<Vec<ModelInfo>, DbError> {
    let provider_names = provider_name_map(conn)?;
    let (sql, filter): (&str, Option<&str>) = if let Some(pid) = provider_id {
        (
            "SELECT id, wire_id, display_name, provider_id, model_type,
                    input_modalities, output_modalities, context_tokens,
                    temperature, top_p, thinking_config, capability_config, max_output_tokens
             FROM model WHERE provider_id = ?1
             ORDER BY display_name ASC, id ASC",
            Some(pid),
        )
    } else {
        (
            "SELECT id, wire_id, display_name, provider_id, model_type,
                    input_modalities, output_modalities, context_tokens,
                    temperature, top_p, thinking_config, capability_config, max_output_tokens
             FROM model
             ORDER BY provider_id ASC, display_name ASC, id ASC",
            None,
        )
    };
    let mut stmt = conn.prepare(sql)?;
    let map_row = |row: &rusqlite::Row<'_>| map_model_row(row, &provider_names);
    let rows = if let Some(pid) = filter {
        stmt.query_map(params![pid], map_row)?
            .collect::<Result<Vec<_>, _>>()?
    } else {
        stmt.query_map([], map_row)?
            .collect::<Result<Vec<_>, _>>()?
    };
    Ok(rows)
}

pub fn get_model(conn: &Connection, id: &str) -> Result<Option<ModelInfo>, DbError> {
    let provider_names = provider_name_map(conn)?;
    conn.query_row(
        "SELECT id, wire_id, display_name, provider_id, model_type,
                input_modalities, output_modalities, context_tokens,
                temperature, top_p, thinking_config, capability_config, max_output_tokens
         FROM model WHERE id = ?1",
        params![id],
        |row| map_model_row(row, &provider_names),
    )
    .optional()
    .map_err(Into::into)
}

pub fn upsert_model(conn: &Connection, m: &ModelInfo) -> Result<ModelInfo, DbError> {
    let id = if m.id.trim().is_empty() {
        Uuid::new_v4().to_string()
    } else {
        m.id.clone()
    };
    let thinking_json = m
        .thinking
        .as_ref()
        .and_then(|v| serde_json::to_string(v).ok())
        .unwrap_or_default();
    conn.execute(
        "INSERT INTO model (id, wire_id, display_name, provider_id, model_type, input_modalities, output_modalities,
                            context_tokens, temperature, top_p, max_output_tokens, thinking_config, capability_config, enabled)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, 1)
         ON CONFLICT(id) DO UPDATE SET
           wire_id=excluded.wire_id,
           display_name=excluded.display_name,
           provider_id=excluded.provider_id,
           model_type=excluded.model_type,
           input_modalities=excluded.input_modalities,
           output_modalities=excluded.output_modalities,
           context_tokens=excluded.context_tokens,
           temperature=excluded.temperature,
           top_p=excluded.top_p,
           max_output_tokens=excluded.max_output_tokens,
           thinking_config=excluded.thinking_config,
           capability_config=excluded.capability_config",
        params![
            id,
            m.wire_id,
            m.name,
            m.provider_id,
            m.model_type.as_db_str(),
            Modality::encode_list(&m.input_modalities),
            Modality::encode_list(&m.output_modalities),
            m.context_tokens,
            m.temperature.map(f64::from),
            m.top_p.map(f64::from),
            m.max_output_tokens,
            thinking_json,
            m.capability_config,
        ],
    )?;
    let mut out = m.clone();
    out.id = id;
    Ok(out)
}

pub fn delete_model(conn: &Connection, id: &str) -> Result<(), DbError> {
    conn.execute("DELETE FROM model WHERE id = ?1", params![id])?;
    Ok(())
}

fn map_model_row(
    row: &rusqlite::Row<'_>,
    provider_names: &HashMap<String, String>,
) -> rusqlite::Result<ModelInfo> {
    let pid: String = row.get(3)?;
    let mtype: String = row.get(4)?;
    let in_mod: String = row.get(5)?;
    let out_mod: String = row.get(6)?;
    let thinking_raw: Option<String> = row.get(10)?;
    let thinking = thinking_raw
        .as_deref()
        .filter(|s| !s.trim().is_empty())
        .and_then(|s| serde_json::from_str::<serde_json::Value>(s).ok());
    Ok(ModelInfo {
        id: row.get(0)?,
        wire_id: row.get(1)?,
        name: row.get(2)?,
        provider_name: provider_names.get(&pid).cloned().unwrap_or_default(),
        provider_id: pid,
        model_type: ModelType::parse_db(&mtype),
        input_modalities: Modality::parse_list(&in_mod),
        output_modalities: Modality::parse_list(&out_mod),
        context_tokens: row.get(7)?,
        temperature: row.get::<_, Option<f64>>(8)?.map(|v| v as f32),
        top_p: row.get::<_, Option<f64>>(9)?.map(|v| v as f32),
        thinking,
        capability_config: row.get(11)?,
        max_output_tokens: row.get(12)?,
    })
}

// ---- Assistants ----

pub fn list_assistants(conn: &Connection) -> Result<Vec<Assistant>, DbError> {
    let mut stmt = conn.prepare(
        "SELECT id, name, avatar, description, personality, scenario,
                first_message, mes_examples, alternate_greetings
         FROM assistant
         ORDER BY sort_order ASC, created_at ASC, id ASC",
    )?;
    let rows = stmt.query_map([], map_assistant_row)?;
    rows.collect::<Result<Vec<_>, _>>().map_err(Into::into)
}

pub fn get_assistant(conn: &Connection, id: &str) -> Result<Option<Assistant>, DbError> {
    conn.query_row(
        "SELECT id, name, avatar, description, personality, scenario,
                first_message, mes_examples, alternate_greetings
         FROM assistant WHERE id = ?1",
        params![id],
        map_assistant_row,
    )
    .optional()
    .map_err(Into::into)
}

pub fn upsert_assistant(conn: &Connection, a: &Assistant) -> Result<(), DbError> {
    let now = now_ms();
    let alt_json = serde_json::to_string(&a.alternate_greetings).unwrap_or_else(|_| "[]".to_string());
    let existing: Option<(i64, i64)> = conn
        .query_row(
            "SELECT sort_order, created_at FROM assistant WHERE id = ?1",
            params![a.id],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .optional()?;
    let (sort_order, created_at) = existing.unwrap_or_else(|| {
        let next = conn
            .query_row("SELECT COALESCE(MAX(sort_order) + 1, 0) FROM assistant", [], |r| r.get(0))
            .unwrap_or(0);
        (next, now)
    });
    conn.execute(
        "INSERT INTO assistant (id, name, avatar, description, personality, scenario,
                                first_message, mes_examples, alternate_greetings, sort_order, created_at, updated_at)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)
         ON CONFLICT(id) DO UPDATE SET
           name=excluded.name,
           avatar=excluded.avatar,
           description=excluded.description,
           personality=excluded.personality,
           scenario=excluded.scenario,
           first_message=excluded.first_message,
           mes_examples=excluded.mes_examples,
           alternate_greetings=excluded.alternate_greetings,
           updated_at=excluded.updated_at",
        params![
            a.id,
            a.name,
            a.avatar,
            a.description,
            a.personality,
            a.scenario,
            a.first_message,
            a.mes_examples,
            alt_json,
            sort_order,
            created_at,
            now,
        ],
    )?;
    Ok(())
}

pub fn delete_assistant(conn: &Connection, id: &str) -> Result<(), DbError> {
    if id == "a1" {
        return Err(DbError::Rejected("内置默认助手（a1）不可删除。".to_string()));
    }
    let tx = conn.unchecked_transaction()?;
    tx.execute("UPDATE session SET assistant_id = NULL WHERE assistant_id = ?1", params![id])?;
    tx.execute("DELETE FROM assistant WHERE id = ?1", params![id])?;
    tx.commit()?;
    Ok(())
}

pub fn copy_assistant(conn: &Connection, id: &str) -> Result<Option<Assistant>, DbError> {
    let Some(mut src) = get_assistant(conn, id)? else {
        return Ok(None);
    };
    src.id = Uuid::new_v4().to_string();
    src.name = format!("{} (副本)", src.name);
    upsert_assistant(conn, &src)?;
    Ok(Some(src))
}

pub fn session_ids_of_assistant(conn: &Connection, assistant_id: &str) -> Result<Vec<String>, DbError> {
    let mut stmt = conn.prepare(
        "SELECT id FROM session WHERE assistant_id = ?1 ORDER BY updated_at DESC, created_at DESC",
    )?;
    let rows = stmt.query_map(params![assistant_id], |r| r.get(0))?;
    rows.collect::<Result<Vec<_>, _>>().map_err(Into::into)
}

fn map_assistant_row(row: &rusqlite::Row<'_>) -> rusqlite::Result<Assistant> {
    let alt_raw: String = row.get(8)?;
    let alternate_greetings: Vec<String> = serde_json::from_str(&alt_raw).unwrap_or_default();
    Ok(Assistant {
        id: row.get(0)?,
        name: row.get(1)?,
        avatar: row.get(2)?,
        description: row.get(3)?,
        personality: row.get(4)?,
        scenario: row.get(5)?,
        first_message: row.get(6)?,
        mes_examples: row.get(7)?,
        alternate_greetings,
    })
}
