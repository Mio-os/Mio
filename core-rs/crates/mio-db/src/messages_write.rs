use crate::blob_store::MessagePartBlobStore;
use crate::entities::now_ms;
use crate::messages::{load_row_by_id, row_to_domain, MessageRow};
use crate::DbError;
use mio_model::{message_source, ChatMessage, ChatMessagePart, ChatRole};
use rusqlite::{params, Connection, OptionalExtension};
use std::collections::HashMap;

const SLOT_STEP: i64 = 10_000;

pub fn append_user(
    conn: &Connection,
    session_id: &str,
    id: &str,
    parts: &[ChatMessagePart],
    source: &str,
    blob_store: Option<&MessagePartBlobStore>,
) -> Result<ChatMessage, DbError> {
    let tx = conn.unchecked_transaction()?;
    let existing = load_row_by_id(&tx, id)?;
    let slot_id = existing
        .as_ref()
        .map(|r| r.slot_id.clone())
        .unwrap_or_else(|| id.to_string());
    let slot_order = match existing.as_ref() {
        Some(r) => r.slot_order,
        None => next_slot_order(&tx, session_id)?,
    };
    let version_index = existing.as_ref().map(|r| r.version_index).unwrap_or(0);
    let is_selected = existing.as_ref().map(|r| r.is_selected).unwrap_or(true);
    let created_at = existing.as_ref().map(|r| r.created_at).unwrap_or_else(now_ms);
    let preview = ChatMessagePart::preview_text(parts);
    let src = if source.trim().is_empty() {
        message_source::USER
    } else {
        source
    };

    tx.execute(
        "INSERT INTO message (id, session_id, role, slot_id, slot_order, version_index, is_selected,
                              preview, source, receipt_placement, model_id, created_at, finished_at, stats_json)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, NULL, NULL, ?10, NULL, '')
         ON CONFLICT(id) DO UPDATE SET
           preview=excluded.preview,
           source=excluded.source",
        params![
            id,
            session_id,
            ChatRole::User.as_db_str(),
            slot_id,
            slot_order,
            version_index,
            i64::from(is_selected),
            preview,
            src,
            created_at,
        ],
    )?;
    persist_parts(&tx, id, parts, blob_store)?;
    tx.execute(
        "UPDATE session SET updated_at = ?1 WHERE id = ?2",
        params![now_ms(), session_id],
    )?;
    tx.commit()?;

    Ok(ChatMessage {
        id: id.to_string(),
        role: ChatRole::User,
        parts: parts.to_vec(),
        slot_id: Some(slot_id),
        slot_order,
        version_index,
        is_selected,
        model_id: None,
        source: src.to_string(),
        created_at,
        finished_at: None,
        usage: None,
        last_usage: None,
        stats: None,
        receipt_placement: None,
    })
}

#[allow(clippy::too_many_arguments)]
pub fn append_assistant(
    conn: &Connection,
    session_id: &str,
    id: &str,
    parts: &[ChatMessagePart],
    model_id: Option<&str>,
    created_at: i64,
    finished_at: Option<i64>,
    blob_store: Option<&MessagePartBlobStore>,
) -> Result<ChatMessage, DbError> {
    let tx = conn.unchecked_transaction()?;
    let existing = load_row_by_id(&tx, id)?;
    let slot_id = existing
        .as_ref()
        .map(|r| r.slot_id.clone())
        .unwrap_or_else(|| id.to_string());
    let slot_order = match existing.as_ref() {
        Some(r) => r.slot_order,
        None => next_slot_order(&tx, session_id)?,
    };
    let version_index = existing.as_ref().map(|r| r.version_index).unwrap_or(0);
    let preview = ChatMessagePart::preview_text(parts);

    tx.execute(
        "INSERT INTO message (id, session_id, role, slot_id, slot_order, version_index, is_selected,
                              preview, source, receipt_placement, model_id, created_at, finished_at, stats_json)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, 1, ?7, 'user', NULL, ?8, ?9, ?10, '')
         ON CONFLICT(id) DO UPDATE SET
           preview=excluded.preview,
           model_id=excluded.model_id,
           finished_at=excluded.finished_at,
           is_selected=1",
        params![
            id,
            session_id,
            ChatRole::Assistant.as_db_str(),
            slot_id,
            slot_order,
            version_index,
            preview,
            model_id,
            created_at,
            finished_at,
        ],
    )?;
    persist_parts(&tx, id, parts, blob_store)?;
    tx.execute(
        "UPDATE session SET updated_at = ?1 WHERE id = ?2",
        params![now_ms(), session_id],
    )?;
    tx.commit()?;

    Ok(ChatMessage {
        id: id.to_string(),
        role: ChatRole::Assistant,
        parts: parts.to_vec(),
        slot_id: Some(slot_id),
        slot_order,
        version_index,
        is_selected: true,
        model_id: model_id.map(ToOwned::to_owned),
        source: message_source::USER.to_string(),
        created_at,
        finished_at,
        usage: None,
        last_usage: None,
        stats: None,
        receipt_placement: None,
    })
}

#[allow(clippy::too_many_arguments)]
pub fn save_assistant_reply(
    conn: &Connection,
    session_id: &str,
    id: &str,
    parts: &[ChatMessagePart],
    model_id: Option<&str>,
    created_at: i64,
    finished_at: Option<i64>,
    target_slot_id: Option<&str>,
    stats_json: &str,
    blob_store: Option<&MessagePartBlobStore>,
) -> Result<(ChatMessage, Vec<String>), DbError> {
    let tx = conn.unchecked_transaction()?;
    let existing = load_row_by_id(&tx, id)?;

    let (slot_id, slot_order, version_index) = if let Some(ref ex) = existing {
        (ex.slot_id.clone(), ex.slot_order, ex.version_index)
    } else if let Some(target_slot) = target_slot_id {
        // SQLite 对空结果集执行 SELECT MIN(...), MAX(...) 恒返回 1 行 (NULL, NULL)，必须用 Option 解包防 InvalidColumnType 崩溃
        let (min_order, max_ver): (Option<i64>, Option<i32>) = tx.query_row(
            "SELECT MIN(slot_order), MAX(version_index) FROM message WHERE slot_id = ?1",
            params![target_slot],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )?;
        match (min_order, max_ver) {
            (Some(order), Some(max_ver)) => {
                tx.execute(
                    "UPDATE message SET is_selected = 0 WHERE slot_id = ?1",
                    params![target_slot],
                )?;
                (target_slot.to_string(), order, max_ver + 1)
            }
            _ => (target_slot.to_string(), next_slot_order(&tx, session_id)?, 0),
        }
    } else {
        (id.to_string(), next_slot_order(&tx, session_id)?, 0)
    };

    let preview = ChatMessagePart::preview_text(parts);

    tx.execute(
        "INSERT INTO message (id, session_id, role, slot_id, slot_order, version_index, is_selected,
                              preview, source, receipt_placement, model_id, created_at, finished_at, stats_json)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, 1, ?7, 'user', NULL, ?8, ?9, ?10, ?11)
         ON CONFLICT(id) DO UPDATE SET
           preview=excluded.preview,
           model_id=excluded.model_id,
           finished_at=excluded.finished_at,
           stats_json=excluded.stats_json,
           is_selected=1",
        params![
            id,
            session_id,
            ChatRole::Assistant.as_db_str(),
            slot_id,
            slot_order,
            version_index,
            preview,
            model_id,
            created_at,
            finished_at,
            stats_json,
        ],
    )?;
    persist_parts(&tx, id, parts, blob_store)?;
    tx.execute(
        "UPDATE session SET updated_at = ?1 WHERE id = ?2",
        params![now_ms(), session_id],
    )?;
    let versions: Vec<String> = {
        let mut stmt = tx.prepare(
            "SELECT id FROM message WHERE slot_id = ?1 ORDER BY version_index ASC, created_at ASC",
        )?;
        let rows = stmt.query_map(params![slot_id], |r| r.get(0))?;
        rows.collect::<Result<Vec<_>, _>>()?
    };
    tx.commit()?;

    let mut parts_map = HashMap::new();
    parts_map.insert(id.to_string(), parts.to_vec());
    let row = MessageRow {
        id: id.to_string(),
        session_id: session_id.to_string(),
        role: ChatRole::Assistant.as_db_str().to_string(),
        slot_id,
        slot_order,
        version_index,
        is_selected: true,
        preview,
        source: Some(message_source::USER.to_string()),
        receipt_placement: None,
        model_id: model_id.map(ToOwned::to_owned),
        created_at,
        finished_at,
        stats_json: stats_json.to_string(),
    };
    Ok((row_to_domain(row, &parts_map), versions))
}

pub fn select_version(conn: &Connection, message_id: &str) -> Result<bool, DbError> {
    let Some(row) = load_row_by_id(conn, message_id)? else {
        return Ok(false);
    };
    let tx = conn.unchecked_transaction()?;
    tx.execute(
        "UPDATE message SET is_selected = 0 WHERE slot_id = ?1",
        params![row.slot_id],
    )?;
    tx.execute(
        "UPDATE message SET is_selected = 1 WHERE id = ?1",
        params![message_id],
    )?;
    tx.execute(
        "UPDATE session SET updated_at = ?1 WHERE id = ?2",
        params![now_ms(), row.session_id],
    )?;
    tx.commit()?;
    Ok(true)
}

pub fn edit_message(
    conn: &Connection,
    message_id: &str,
    parts: &[ChatMessagePart],
    blob_store: Option<&MessagePartBlobStore>,
) -> Result<Option<ChatMessage>, DbError> {
    let Some(row) = load_row_by_id(conn, message_id)? else {
        return Ok(None);
    };
    let tx = conn.unchecked_transaction()?;
    let max_version: i32 = tx
        .query_row(
            "SELECT COALESCE(MAX(version_index), -1) FROM message WHERE slot_id = ?1",
            params![row.slot_id],
            |r| r.get(0),
        )?;
    let next_version = max_version + 1;
    let new_id = uuid::Uuid::new_v4().to_string();
    let now = now_ms();
    let preview = ChatMessagePart::preview_text(parts);
    tx.execute(
        "UPDATE message SET is_selected = 0 WHERE slot_id = ?1",
        params![row.slot_id],
    )?;
    tx.execute(
        "INSERT INTO message (id, session_id, role, slot_id, slot_order, version_index, is_selected,
                              preview, source, receipt_placement, model_id, created_at, finished_at, stats_json)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, 1, ?7, ?8, NULL, ?9, ?10, NULL, '')",
        params![
            new_id,
            row.session_id,
            row.role,
            row.slot_id,
            row.slot_order,
            next_version,
            preview,
            row.source,
            row.model_id,
            now,
        ],
    )?;
    persist_parts(&tx, &new_id, parts, blob_store)?;
    tx.execute(
        "UPDATE session SET updated_at = ?1 WHERE id = ?2",
        params![now, row.session_id],
    )?;
    tx.commit()?;
    let created = MessageRow {
        id: new_id.clone(),
        session_id: row.session_id,
        role: row.role,
        slot_id: row.slot_id,
        slot_order: row.slot_order,
        version_index: next_version,
        is_selected: true,
        preview,
        source: row.source,
        receipt_placement: None,
        model_id: row.model_id,
        created_at: now,
        finished_at: None,
        stats_json: String::new(),
    };
    let mut map = HashMap::new();
    map.insert(new_id, parts.to_vec());
    Ok(Some(row_to_domain(created, &map)))
}

pub fn delete_message(conn: &Connection, message_id: &str) -> Result<(), DbError> {
    let Some(row) = load_row_by_id(conn, message_id)? else {
        return Ok(());
    };
    let tx = conn.unchecked_transaction()?;
    tx.execute("DELETE FROM message WHERE id = ?1", params![message_id])?;
    if row.is_selected {
        let replacement: Option<String> = tx
            .query_row(
                "SELECT id FROM message WHERE slot_id = ?1 ORDER BY version_index DESC LIMIT 1",
                params![row.slot_id],
                |r| r.get(0),
            )
            .optional()?;
        if let Some(next_id) = replacement {
            tx.execute(
                "UPDATE message SET is_selected = 1 WHERE id = ?1",
                params![next_id],
            )?;
        }
    }
    tx.execute(
        "UPDATE session SET updated_at = ?1 WHERE id = ?2",
        params![now_ms(), row.session_id],
    )?;
    tx.commit()?;
    Ok(())
}

pub fn reset_after(conn: &Connection, message_id: &str) -> Result<(), DbError> {
    let Some(row) = load_row_by_id(conn, message_id)? else {
        return Ok(());
    };
    let tx = conn.unchecked_transaction()?;
    tx.execute(
        "DELETE FROM message WHERE session_id = ?1 AND slot_order > ?2",
        params![row.session_id, row.slot_order],
    )?;
    tx.execute(
        "UPDATE session SET updated_at = ?1 WHERE id = ?2",
        params![now_ms(), row.session_id],
    )?;
    tx.commit()?;
    Ok(())
}

pub fn unfold_summary(conn: &Connection, summary_id: &str) -> Result<(), DbError> {
    delete_message(conn, summary_id)
}

/// 在 `after_message_id` 与下一条保留消息之间精确插入摘要行，确保 `ChainWindow::prompt_window`
/// 从摘要行起保留尾部未折叠消息，且展开删除摘要后历史顺序完全无损。
#[allow(clippy::too_many_arguments)]
pub fn insert_summary_after(
    conn: &Connection,
    session_id: &str,
    id: &str,
    part: &ChatMessagePart,
    model_id: Option<&str>,
    created_at: i64,
    after_message_id: &str,
    blob_store: Option<&MessagePartBlobStore>,
) -> Result<ChatMessage, DbError> {
    let tx = conn.unchecked_transaction()?;
    let anchor = load_row_by_id(&tx, after_message_id)?;
    let slot_order = match anchor {
        Some(a) => {
            let next_order: Option<i64> = tx
                .query_row(
                    "SELECT MIN(slot_order) FROM message WHERE session_id = ?1 AND slot_order > ?2",
                    params![session_id, a.slot_order],
                    |r| r.get(0),
                )
                .optional()?
                .flatten();
            match next_order {
                Some(next) if next - a.slot_order > 1 => a.slot_order + (next - a.slot_order) / 2,
                Some(next) => {
                    tx.execute(
                        "UPDATE message SET slot_order = slot_order + ?1 WHERE session_id = ?2 AND slot_order >= ?3",
                        params![SLOT_STEP, session_id, next],
                    )?;
                    a.slot_order + SLOT_STEP / 2
                }
                None => next_slot_order(&tx, session_id)?,
            }
        }
        None => next_slot_order(&tx, session_id)?,
    };

    let parts = [part.clone()];
    let preview = ChatMessagePart::preview_text(&parts);
    tx.execute(
        "INSERT INTO message (id, session_id, role, slot_id, slot_order, version_index, is_selected,
                              preview, source, receipt_placement, model_id, created_at, finished_at, stats_json)
         VALUES (?1, ?2, ?3, ?4, ?5, 0, 1, ?6, 'user', NULL, ?7, ?8, ?8, '')",
        params![
            id,
            session_id,
            ChatRole::Assistant.as_db_str(),
            id,
            slot_order,
            preview,
            model_id,
            created_at,
        ],
    )?;
    persist_parts(&tx, id, &parts, blob_store)?;
    tx.execute(
        "UPDATE session SET updated_at = ?1 WHERE id = ?2",
        params![now_ms(), session_id],
    )?;
    tx.commit()?;

    Ok(ChatMessage {
        id: id.to_string(),
        role: ChatRole::Assistant,
        parts: parts.to_vec(),
        slot_id: Some(id.to_string()),
        slot_order,
        version_index: 0,
        is_selected: true,
        model_id: model_id.map(ToOwned::to_owned),
        source: message_source::USER.to_string(),
        created_at,
        finished_at: Some(created_at),
        usage: None,
        last_usage: None,
        stats: None,
        receipt_placement: None,
    })
}

fn next_slot_order(conn: &Connection, session_id: &str) -> Result<i64, DbError> {
    let max_order: Option<i64> = conn.query_row(
        "SELECT MAX(slot_order) FROM message WHERE session_id = ?1",
        params![session_id],
        |r| r.get(0),
    )?;
    Ok(max_order.unwrap_or(0) + SLOT_STEP)
}

fn persist_parts(
    conn: &Connection,
    message_id: &str,
    parts: &[ChatMessagePart],
    blob_store: Option<&MessagePartBlobStore>,
) -> Result<(), DbError> {
    conn.execute(
        "DELETE FROM message_part WHERE message_id = ?1",
        params![message_id],
    )?;
    let store_text = |s: &str| -> Result<String, DbError> {
        match blob_store {
            Some(store) => Ok(store.encode_if_overflow(s)?),
            None => Ok(s.to_string()),
        }
    };
    let mut stmt = conn.prepare(
        "INSERT INTO message_part (id, message_id, type, part_index, content, name, created_at,
                                   finished_at, arguments, folded_from_id, folded_to_id, tool_call_id, signature)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13)",
    )?;
    for (idx, part) in parts.iter().enumerate() {
        let part_id = format!("{message_id}_p{idx}");
        let idx_i64 = idx as i64;
        match part {
            ChatMessagePart::Thinking {
                content,
                created_at,
                finished_at,
                signature,
            } => {
                stmt.execute(params![
                    part_id,
                    message_id,
                    "thinking",
                    idx_i64,
                    store_text(content)?,
                    Option::<&str>::None,
                    (*created_at > 0).then_some(*created_at),
                    *finished_at,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    signature.as_deref().filter(|s| !s.trim().is_empty()),
                ])?;
            }
            ChatMessagePart::Text { content } => {
                stmt.execute(params![
                    part_id,
                    message_id,
                    "text",
                    idx_i64,
                    store_text(content)?,
                    Option::<&str>::None,
                    Option::<i64>::None,
                    Option::<i64>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                ])?;
            }
            ChatMessagePart::Tool {
                name,
                content,
                arguments,
                tool_call_id,
                ..
            } => {
                stmt.execute(params![
                    part_id,
                    message_id,
                    "tool",
                    idx_i64,
                    store_text(content)?,
                    name,
                    Option::<i64>::None,
                    Option::<i64>::None,
                    (!arguments.trim().is_empty()).then_some(arguments.as_str()),
                    Option::<&str>::None,
                    Option::<&str>::None,
                    tool_call_id.as_deref().filter(|s| !s.trim().is_empty()),
                    Option::<&str>::None,
                ])?;
            }
            ChatMessagePart::Image { url } => {
                stmt.execute(params![
                    part_id,
                    message_id,
                    "image",
                    idx_i64,
                    url,
                    Option::<&str>::None,
                    Option::<i64>::None,
                    Option::<i64>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                ])?;
            }
            ChatMessagePart::Document { url, file_name } => {
                stmt.execute(params![
                    part_id,
                    message_id,
                    "document",
                    idx_i64,
                    url,
                    file_name,
                    Option::<i64>::None,
                    Option::<i64>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                ])?;
            }
            ChatMessagePart::Deliverable { path, description } => {
                stmt.execute(params![
                    part_id,
                    message_id,
                    "deliverable",
                    idx_i64,
                    path,
                    description,
                    Option::<i64>::None,
                    Option::<i64>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                ])?;
            }
            ChatMessagePart::Summary {
                content,
                folded_from_id,
                folded_to_id,
                created_at,
            } => {
                stmt.execute(params![
                    part_id,
                    message_id,
                    "summary",
                    idx_i64,
                    store_text(content)?,
                    Option::<&str>::None,
                    (*created_at > 0).then_some(*created_at),
                    Option::<i64>::None,
                    Option::<&str>::None,
                    folded_from_id,
                    folded_to_id,
                    Option::<&str>::None,
                    Option::<&str>::None,
                ])?;
            }
            ChatMessagePart::WebSearch { report } => {
                let raw = serde_json::to_string(report).unwrap_or_else(|_| "{}".to_string());
                stmt.execute(params![
                    part_id,
                    message_id,
                    "web_search",
                    idx_i64,
                    store_text(&raw)?,
                    Option::<&str>::None,
                    Option::<i64>::None,
                    Option::<i64>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                ])?;
            }
            ChatMessagePart::A2ui { raw } => {
                stmt.execute(params![
                    part_id,
                    message_id,
                    "a2ui",
                    idx_i64,
                    store_text(raw)?,
                    Option::<&str>::None,
                    Option::<i64>::None,
                    Option::<i64>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                ])?;
            }
            ChatMessagePart::McpApp { .. } => {
                // 对齐 JVM MessagePartMapping.kt：去掉多余的 "type" 标签（由 message_part.type 列承载），防止老版本 Kotlin 严格 JSON 崩溃
                let raw = encode_untagged_part_json(part);
                stmt.execute(params![
                    part_id,
                    message_id,
                    "mcp_app",
                    idx_i64,
                    store_text(&raw)?,
                    Option::<&str>::None,
                    Option::<i64>::None,
                    Option::<i64>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                ])?;
            }
            ChatMessagePart::Hook { .. } => {
                let raw = encode_untagged_part_json(part);
                stmt.execute(params![
                    part_id,
                    message_id,
                    "hook",
                    idx_i64,
                    store_text(&raw)?,
                    Option::<&str>::None,
                    Option::<i64>::None,
                    Option::<i64>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                    Option::<&str>::None,
                ])?;
            }
        }
    }
    Ok(())
}

fn encode_untagged_part_json(part: &ChatMessagePart) -> String {
    match serde_json::to_value(part) {
        Ok(serde_json::Value::Object(mut obj)) => {
            obj.remove("type");
            serde_json::to_string(&obj).unwrap_or_else(|_| "{}".to_string())
        }
        _ => "{}".to_string(),
    }
}
