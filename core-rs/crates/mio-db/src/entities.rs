use crate::{ApiKeyCipher, DbError};
use mio_model::{
    Assistant, ChatSession, Modality, ModelInfo, ModelType, Provider, ProviderKind, ProviderType,
    SelectionDto, SessionType, SetSelectionDto,
};
use rusqlite::{params, Connection, OptionalExtension};
use std::collections::HashMap;
use std::time::{SystemTime, UNIX_EPOCH};
use uuid::Uuid;

const SELECTION_NS: &str = "selection";
const KEY_MODEL_ID: &str = "model_id";
const KEY_ASSISTANT_ID: &str = "assistant_id";
const KEY_SESSION_ID: &str = "session_id";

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
                enabled, provider_kind, thinking_passback
         FROM provider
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
                enabled, provider_kind, thinking_passback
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
    let encrypted_key = cipher.encrypt(&p.api_key);
    conn.execute(
        "INSERT INTO provider (id, name, provider_type, base_url, api_key, path, enabled, sort_order, provider_kind, thinking_passback)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)
         ON CONFLICT(id) DO UPDATE SET
           name=excluded.name,
           provider_type=excluded.provider_type,
           base_url=excluded.base_url,
           api_key=excluded.api_key,
           path=excluded.path,
           enabled=excluded.enabled,
           provider_kind=excluded.provider_kind,
           thinking_passback=excluded.thinking_passback",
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
        ],
    )?;
    Ok(())
}

pub fn delete_provider(conn: &Connection, id: &str) -> Result<(), DbError> {
    conn.execute("DELETE FROM model WHERE provider_id = ?1", params![id])?;
    conn.execute("DELETE FROM provider WHERE id = ?1", params![id])?;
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
        return Ok(());
    }
    conn.execute("UPDATE session SET assistant_id = NULL WHERE assistant_id = ?1", params![id])?;
    conn.execute("DELETE FROM assistant WHERE id = ?1", params![id])?;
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

// ---- Sessions & Config & Selection ----

pub fn list_sessions(
    conn: &Connection,
    assistant_id: Option<&str>,
    parent_session_id: Option<&str>,
) -> Result<Vec<ChatSession>, DbError> {
    let (sql, param_val): (&str, Option<&str>) = if let Some(pid) = parent_session_id {
        (
            "SELECT id, COALESCE(assistant_id, ''), title, created_at, updated_at, pinned,
                    parent_session_id, origin_message_id, session_type, depth
             FROM session WHERE parent_session_id = ?1
             ORDER BY pinned DESC, updated_at DESC, created_at DESC",
            Some(pid),
        )
    } else if let Some(aid) = assistant_id {
        (
            "SELECT id, COALESCE(assistant_id, ''), title, created_at, updated_at, pinned,
                    parent_session_id, origin_message_id, session_type, depth
             FROM session WHERE assistant_id = ?1 AND session_type = 'MAIN'
             ORDER BY pinned DESC, updated_at DESC, created_at DESC",
            Some(aid),
        )
    } else {
        (
            "SELECT id, COALESCE(assistant_id, ''), title, created_at, updated_at, pinned,
                    parent_session_id, origin_message_id, session_type, depth
             FROM session WHERE session_type = 'MAIN'
             ORDER BY pinned DESC, updated_at DESC, created_at DESC",
            None,
        )
    };
    let mut stmt = conn.prepare(sql)?;
    let mut rows = if let Some(v) = param_val {
        stmt.query_map(params![v], map_session_row)?
            .collect::<Result<Vec<_>, _>>()?
    } else {
        stmt.query_map([], map_session_row)?
            .collect::<Result<Vec<_>, _>>()?
    };
    if !rows.is_empty() {
        let mut cfg_stmt = conn.prepare(
            "SELECT owner_id, baseline_json, overrides_json FROM agent_config WHERE scope = 'SESSION'",
        )?;
        let mut cfg_map: std::collections::HashMap<String, serde_json::Value> =
            std::collections::HashMap::new();
        let cfg_rows = cfg_stmt.query_map([], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, String>(2)?,
            ))
        })?;
        for item in cfg_rows.flatten() {
            let (oid, base_raw, ov_raw) = item;
            let mut base = serde_json::from_str::<serde_json::Value>(&base_raw)
                .unwrap_or_else(|_| serde_json::json!({}));
            let overrides = serde_json::from_str::<serde_json::Value>(&ov_raw)
                .unwrap_or_else(|_| serde_json::json!({}));
            if let (Some(b), Some(o)) = (base.as_object_mut(), overrides.as_object()) {
                for (k, v) in o {
                    b.insert(k.clone(), v.clone());
                }
            }
            cfg_map.insert(oid, base);
        }
        for s in &mut rows {
            if let Some(cfg) = cfg_map.remove(&s.id) {
                s.model_id = cfg
                    .get("chatModelId")
                    .and_then(|v| v.as_str())
                    .filter(|v| !v.is_empty())
                    .map(ToOwned::to_owned);
                s.config = Some(cfg);
            }
        }
    }
    Ok(rows)
}

pub fn get_session(conn: &Connection, id: &str) -> Result<Option<ChatSession>, DbError> {
    let mut session = conn
        .query_row(
            "SELECT id, COALESCE(assistant_id, ''), title, created_at, updated_at, pinned,
                    parent_session_id, origin_message_id, session_type, depth
             FROM session WHERE id = ?1",
            params![id],
            map_session_row,
        )
        .optional()?;
    if let Some(ref mut s) = session {
        s.config = get_agent_config(conn, "SESSION", &s.id)?;
        s.model_id = s
            .config
            .as_ref()
            .and_then(|c| c.get("chatModelId"))
            .and_then(|v| v.as_str())
            .filter(|v| !v.is_empty())
            .map(ToOwned::to_owned);
    }
    Ok(session)
}

pub fn upsert_session(conn: &Connection, s: &ChatSession) -> Result<(), DbError> {
    let now = now_ms();
    let created_at = if s.created_at > 0 { s.created_at } else { now };
    let updated_at = if s.updated_at > 0 { s.updated_at } else { now };
    let aid: Option<&str> = if s.assistant_id.trim().is_empty() {
        None
    } else {
        Some(s.assistant_id.as_str())
    };
    let cwd = s
        .config
        .as_ref()
        .and_then(|c| c.get("workspaceCwd"))
        .and_then(|v| v.as_str())
        .unwrap_or("/workspace");
    let binding_id = s
        .config
        .as_ref()
        .and_then(|c| c.get("workspaceBindingId"))
        .and_then(|v| v.as_str())
        .unwrap_or("");
    conn.execute(
        "INSERT INTO session (id, assistant_id, title, created_at, updated_at, pinned,
                              parent_session_id, origin_message_id, session_type, depth,
                              workspace_cwd, workspace_binding_id)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)
         ON CONFLICT(id) DO UPDATE SET
           assistant_id=excluded.assistant_id,
           title=excluded.title,
           updated_at=excluded.updated_at,
           pinned=excluded.pinned,
           workspace_cwd=excluded.workspace_cwd,
           workspace_binding_id=excluded.workspace_binding_id",
        params![
            s.id,
            aid,
            s.title,
            created_at,
            updated_at,
            i64::from(s.pinned),
            s.parent_session_id,
            s.origin_message_id,
            s.session_type.as_db_str(),
            s.depth.max(0),
            cwd,
            binding_id,
        ],
    )?;
    if let Some(cfg) = &s.config {
        put_agent_config(conn, "SESSION", &s.id, cfg)?;
    }
    Ok(())
}

pub fn delete_sessions(conn: &Connection, ids: &[String]) -> Result<(), DbError> {
    let tx = conn.unchecked_transaction()?;
    for id in ids {
        tx.execute("DELETE FROM message WHERE session_id = ?1", params![id])?;
        tx.execute(
            "DELETE FROM agent_config WHERE scope = 'SESSION' AND owner_id = ?1",
            params![id],
        )?;
        tx.execute("DELETE FROM session_permission WHERE session_id = ?1", params![id])?;
        tx.execute("DELETE FROM session WHERE id = ?1", params![id])?;
    }
    tx.commit()?;
    Ok(())
}

pub fn rename_session(conn: &Connection, id: &str, title: &str) -> Result<(), DbError> {
    conn.execute(
        "UPDATE session SET title = ?1, updated_at = ?2 WHERE id = ?3",
        params![title, now_ms(), id],
    )?;
    Ok(())
}

pub fn set_session_assistant(conn: &Connection, id: &str, assistant_id: Option<&str>) -> Result<(), DbError> {
    conn.execute(
        "UPDATE session SET assistant_id = ?1, updated_at = ?2 WHERE id = ?3",
        params![assistant_id, now_ms(), id],
    )?;
    Ok(())
}

pub fn set_sessions_pinned(conn: &Connection, ids: &[String], pinned: bool) -> Result<(), DbError> {
    let tx = conn.unchecked_transaction()?;
    for id in ids {
        tx.execute(
            "UPDATE session SET pinned = ?1 WHERE id = ?2",
            params![i64::from(pinned), id],
        )?;
    }
    tx.commit()?;
    Ok(())
}

pub fn touch_session(conn: &Connection, id: &str) -> Result<(), DbError> {
    conn.execute(
        "UPDATE session SET updated_at = ?1 WHERE id = ?2",
        params![now_ms(), id],
    )?;
    Ok(())
}

pub fn reset_session_config(conn: &Connection, session_id: &str) -> Result<(), DbError> {
    let existing = get_agent_config(conn, "SESSION", session_id)?;
    let preserved_ws = existing
        .as_ref()
        .and_then(|c| c.get("workspaceId"))
        .and_then(|v| v.as_str())
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned);
    if let Some(ws_id) = preserved_ws {
        put_agent_config(
            conn,
            "SESSION",
            session_id,
            &serde_json::json!({ "workspaceId": ws_id }),
        )?;
    } else {
        conn.execute(
            "DELETE FROM agent_config WHERE scope = 'SESSION' AND owner_id = ?1",
            params![session_id],
        )?;
    }
    Ok(())
}

/// 分支会话：复制源会话元数据、配置与全部选中消息树，返回新会话 ID。
pub fn branch_session(conn: &Connection, source_id: &str) -> Result<Option<String>, DbError> {
    let Some(src) = get_session(conn, source_id)? else {
        return Ok(None);
    };
    let new_id = Uuid::new_v4().to_string();
    let now = now_ms();
    let new_title = if src.title.trim().is_empty() {
        "分支对话".to_string()
    } else {
        format!("{}（分支）", src.title)
    };
    let tx = conn.unchecked_transaction()?;
    tx.execute(
        "INSERT INTO session (id, assistant_id, title, created_at, updated_at, pinned, parent_session_id, origin_message_id, session_type, depth, workspace_cwd, workspace_binding_id)
         SELECT ?1, assistant_id, ?2, ?3, ?3, 0, parent_session_id, origin_message_id, session_type, depth, workspace_cwd, workspace_binding_id
         FROM session WHERE id = ?4",
        params![new_id, new_title, now, source_id],
    )?;
    tx.execute(
        "INSERT OR REPLACE INTO agent_config (scope, owner_id, overrides_json, baseline_json, baseline_source_json, updated_at)
         SELECT 'SESSION', ?1, overrides_json, baseline_json, baseline_source_json, ?2
         FROM agent_config WHERE scope = 'SESSION' AND owner_id = ?3",
        params![new_id, now, source_id],
    )?;

    // 复制消息及分片（为每条消息及 slot 分配新 ID 避免主键冲突）
    type RawMessageRow = (
        String, String, String, i64, i32, i64, String,
        Option<String>, Option<String>, Option<String>, i64, Option<i64>, String,
    );
    type RawPartRow = (
        String, i32, String, Option<String>, Option<i64>, Option<i64>,
        Option<String>, Option<String>, Option<String>, Option<String>, Option<String>,
    );
    let mut slot_map: std::collections::HashMap<String, String> = std::collections::HashMap::new();
    let mut msg_rows: Vec<RawMessageRow> = Vec::new();
    {
        let mut stmt = tx.prepare(
            "SELECT id, role, slot_id, slot_order, version_index, is_selected, preview, source, receipt_placement, model_id, created_at, finished_at, stats_json
             FROM message WHERE session_id = ?1 ORDER BY slot_order ASC, version_index ASC",
        )?;
        let rows = stmt.query_map(params![source_id], |r| {
            Ok((
                r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?, r.get(5)?,
                r.get(6)?, r.get(7)?, r.get(8)?, r.get(9)?, r.get(10)?, r.get(11)?, r.get(12)?,
            ))
        })?;
        for row in rows {
            msg_rows.push(row?);
        }
    }

    for (old_msg_id, role, old_slot_id, slot_order, version_index, is_selected, preview, source, receipt_placement, model_id, created_at, finished_at, stats_json) in msg_rows {
        let new_msg_id = Uuid::new_v4().to_string();
        let new_slot_id = slot_map
            .entry(old_slot_id)
            .or_insert_with(|| Uuid::new_v4().to_string())
            .clone();
        tx.execute(
            "INSERT INTO message (id, session_id, role, slot_id, slot_order, version_index, is_selected, preview, source, receipt_placement, model_id, created_at, finished_at, stats_json)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14)",
            params![
                new_msg_id, new_id, role, new_slot_id, slot_order, version_index, is_selected,
                preview, source, receipt_placement, model_id, created_at, finished_at, stats_json
            ],
        )?;

        let mut parts: Vec<RawPartRow> = Vec::new();
        {
            let mut pstmt = tx.prepare(
                "SELECT type, part_index, content, name, created_at, finished_at, arguments, folded_from_id, folded_to_id, tool_call_id, signature
                 FROM message_part WHERE message_id = ?1 ORDER BY part_index ASC",
            )?;
            let prows = pstmt.query_map(params![old_msg_id], |r| {
                Ok((
                    r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?, r.get(5)?,
                    r.get(6)?, r.get(7)?, r.get(8)?, r.get(9)?, r.get(10)?,
                ))
            })?;
            for pr in prows {
                parts.push(pr?);
            }
        }
        for (ptype, part_index, content, name, p_created, p_finished, arguments, folded_from, folded_to, tool_call_id, signature) in parts {
            tx.execute(
                "INSERT INTO message_part (id, message_id, type, part_index, content, name, created_at, finished_at, arguments, folded_from_id, folded_to_id, tool_call_id, signature)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13)",
                params![
                    Uuid::new_v4().to_string(), new_msg_id, ptype, part_index, content, name,
                    p_created, p_finished, arguments, folded_from, folded_to, tool_call_id, signature
                ],
            )?;
        }
    }
    tx.commit()?;
    Ok(Some(new_id))
}

fn map_session_row(row: &rusqlite::Row<'_>) -> rusqlite::Result<ChatSession> {
    let st_raw: String = row.get(8)?;
    let session_type = if st_raw.eq_ignore_ascii_case("SUBAGENT") {
        SessionType::Subagent
    } else {
        SessionType::Main
    };
    Ok(ChatSession {
        id: row.get(0)?,
        assistant_id: row.get(1)?,
        title: row.get(2)?,
        model_id: None,
        created_at: row.get(3)?,
        updated_at: row.get(4)?,
        pinned: row.get::<_, i64>(5)? != 0,
        parent_session_id: row.get(6)?,
        origin_message_id: row.get(7)?,
        config: None,
        session_type,
        depth: row.get(9)?,
        dispatched_by_automation: false,
    })
}

pub fn get_agent_config(
    conn: &Connection,
    scope: &str,
    owner_id: &str,
) -> Result<Option<serde_json::Value>, DbError> {
    let row: Option<(String, String)> = conn
        .query_row(
            "SELECT baseline_json, overrides_json FROM agent_config WHERE scope = ?1 AND owner_id = ?2",
            params![scope, owner_id],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .optional()?;
    let Some((baseline_raw, overrides_raw)) = row else {
        return Ok(None);
    };
    let mut base = serde_json::from_str::<serde_json::Value>(&baseline_raw)
        .unwrap_or_else(|_| serde_json::json!({}));
    let overrides = serde_json::from_str::<serde_json::Value>(&overrides_raw)
        .unwrap_or_else(|_| serde_json::json!({}));
    if let (Some(b), Some(o)) = (base.as_object_mut(), overrides.as_object()) {
        for (k, v) in o {
            b.insert(k.clone(), v.clone());
        }
    }
    Ok(Some(base))
}

pub fn put_agent_config(
    conn: &Connection,
    scope: &str,
    owner_id: &str,
    value: &serde_json::Value,
) -> Result<(), DbError> {
    let json = serde_json::to_string(value).unwrap_or_else(|_| "{}".to_string());
    conn.execute(
        "INSERT INTO agent_config (scope, owner_id, overrides_json, baseline_json, baseline_source_json, updated_at)
         VALUES (?1, ?2, ?3, '{}', '{}', ?4)
         ON CONFLICT(scope, owner_id) DO UPDATE SET
           overrides_json=excluded.overrides_json,
           updated_at=excluded.updated_at",
        params![scope, owner_id, json, now_ms()],
    )?;
    Ok(())
}

pub fn get_global_config(conn: &Connection) -> Result<serde_json::Value, DbError> {
    let mut defaults = serde_json::json!({
        "chatModelId": "",
        "utilityModelId": "",
        "presetId": "",
        "temperature": null,
        "topP": null,
        "maxTokens": null,
        "thinking": null,
        "workspaceId": "",
        "memoryAutoExtract": false,
        "memoryModelId": "",
        "compressEnabled": true,
        "compressModelId": "",
        "compressRatio": 0.75,
        "compressKeepPercent": 0.3
    });
    if let Some(saved) = get_agent_config(conn, "GLOBAL", "")? {
        if let (Some(d), Some(s)) = (defaults.as_object_mut(), saved.as_object()) {
            for (k, v) in s {
                d.insert(k.clone(), v.clone());
            }
        }
    }
    Ok(defaults)
}

pub fn get_selection(conn: &Connection) -> Result<SelectionDto, DbError> {
    let mut out = SelectionDto::default();
    let mut stmt = conn.prepare(
        "SELECT key, value FROM server_setting WHERE namespace = ?1",
    )?;
    let rows = stmt.query_map(params![SELECTION_NS], |r| {
        Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?))
    })?;
    for row in rows {
        let (k, v) = row?;
        match k.as_str() {
            KEY_MODEL_ID => out.model_id = v,
            KEY_ASSISTANT_ID => out.assistant_id = v,
            KEY_SESSION_ID => out.session_id = v,
            _ => {}
        }
    }
    Ok(out)
}

pub fn update_selection(conn: &Connection, req: &SetSelectionDto) -> Result<(), DbError> {
    let now = now_ms();
    let tx = conn.unchecked_transaction()?;
    for (key, val) in [
        (KEY_MODEL_ID, req.model_id.as_deref()),
        (KEY_ASSISTANT_ID, req.assistant_id.as_deref()),
        (KEY_SESSION_ID, req.session_id.as_deref()),
    ] {
        if let Some(v) = val {
            tx.execute(
                "INSERT INTO server_setting (namespace, key, value, updated_at)
                 VALUES (?1, ?2, ?3, ?4)
                 ON CONFLICT(namespace, key) DO UPDATE SET value=excluded.value, updated_at=excluded.updated_at",
                params![SELECTION_NS, key, v, now],
            )?;
        }
    }
    tx.commit()?;
    Ok(())
}
