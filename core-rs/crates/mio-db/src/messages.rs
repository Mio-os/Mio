use crate::blob_store::MessagePartBlobStore;
use crate::entities::now_ms;
use crate::DbError;
use mio_model::{
    message_source, ChatMessage, ChatMessagePart, ChatRole, ReceiptPlacement, SessionTimeline,
    TimelineWindow, TimelineWindowMode, TimelineWindowRequest,
};
use rusqlite::{params, Connection, OptionalExtension};
use std::collections::{BTreeMap, HashMap};

const SLOT_STEP: i64 = 10_000;
const WINDOW_PAGE_SIZE: usize = 30;

#[derive(Debug, Clone)]
struct MessageRow {
    id: String,
    session_id: String,
    role: String,
    slot_id: String,
    slot_order: i64,
    version_index: i32,
    is_selected: bool,
    preview: String,
    source: Option<String>,
    receipt_placement: Option<String>,
    model_id: Option<String>,
    created_at: i64,
    finished_at: Option<i64>,
    stats_json: String,
}

#[derive(Debug, Clone)]
struct PartRow {
    message_id: String,
    part_type: String,
    content: String,
    name: Option<String>,
    created_at: Option<i64>,
    finished_at: Option<i64>,
    arguments: Option<String>,
    folded_from_id: Option<String>,
    folded_to_id: Option<String>,
    tool_call_id: Option<String>,
    signature: Option<String>,
}

pub fn has_any_message(conn: &Connection, session_id: &str) -> Result<bool, DbError> {
    let exists: i64 = conn.query_row(
        "SELECT EXISTS(SELECT 1 FROM message WHERE session_id = ?1 LIMIT 1)",
        params![session_id],
        |r| r.get(0),
    )?;
    Ok(exists != 0)
}

pub fn get_timeline(
    conn: &Connection,
    session_id: &str,
    blob_store: Option<&MessagePartBlobStore>,
) -> Result<SessionTimeline, DbError> {
    let rows = load_session_rows(conn, session_id)?;
    if rows.is_empty() {
        return Ok(SessionTimeline::default());
    }
    let selected = flatten_timeline(&rows);
    let versions = build_versions(&rows);
    let parts_map = load_parts_for_session(conn, session_id, blob_store)?;
    let messages = selected
        .into_iter()
        .map(|row| row_to_domain(row, &parts_map))
        .collect();
    Ok(SessionTimeline { messages, versions })
}

pub fn get_window(
    conn: &Connection,
    session_id: &str,
    req: &TimelineWindowRequest,
    blob_store: Option<&MessagePartBlobStore>,
) -> Result<TimelineWindow, DbError> {
    let full = get_timeline(conn, session_id, blob_store)?;
    let total = full.messages.len();
    if total == 0 {
        return Ok(TimelineWindow {
            timeline: full,
            has_older: false,
            newer_count: 0,
            restored_anchor_id: None,
        });
    }

    let anchor_idx = req
        .anchor_id
        .as_deref()
        .and_then(|id| full.messages.iter().position(|m| m.id == id))
        .or_else(|| {
            req.fallback_id
                .as_deref()
                .and_then(|id| full.messages.iter().position(|m| m.id == id))
        });

    let (start, end, restored_anchor) = match req.mode {
        TimelineWindowMode::Before => {
            let pivot = anchor_idx.unwrap_or(total);
            let start = pivot.saturating_sub(WINDOW_PAGE_SIZE);
            (start, pivot, None)
        }
        TimelineWindowMode::After => {
            let pivot = anchor_idx.map(|i| (i + 1).min(total)).unwrap_or(total);
            let end = (pivot + WINDOW_PAGE_SIZE).min(total);
            (pivot, end, None)
        }
        TimelineWindowMode::Refresh => {
            let start = anchor_idx.unwrap_or_else(|| total.saturating_sub(WINDOW_PAGE_SIZE));
            let end = req
                .last_id
                .as_deref()
                .and_then(|id| full.messages.iter().position(|m| m.id == id))
                .map(|i| (i + 1).max(start + 1).min(total))
                .unwrap_or(total);
            (start, end, anchor_idx.map(|i| full.messages[i].id.clone()))
        }
        TimelineWindowMode::Around => {
            if let Some(idx) = anchor_idx {
                let half = WINDOW_PAGE_SIZE / 2;
                let start = idx.saturating_sub(half);
                let end = (start + WINDOW_PAGE_SIZE).min(total);
                let start = end.saturating_sub(WINDOW_PAGE_SIZE);
                (start, end, Some(full.messages[idx].id.clone()))
            } else {
                let start = total.saturating_sub(WINDOW_PAGE_SIZE);
                (start, total, None)
            }
        }
    };

    let slice = full.messages[start..end].to_vec();
    let mut versions = BTreeMap::new();
    for msg in &slice {
        if let Some(v) = full.versions.get(&msg.id) {
            versions.insert(msg.id.clone(), v.clone());
        }
    }

    Ok(TimelineWindow {
        timeline: SessionTimeline {
            messages: slice,
            versions,
        },
        has_older: start > 0,
        newer_count: (total - end) as i32,
        restored_anchor_id: restored_anchor,
    })
}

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

pub fn get_message(
    conn: &Connection,
    message_id: &str,
    blob_store: Option<&MessagePartBlobStore>,
) -> Result<Option<ChatMessage>, DbError> {
    let Some(row) = load_row_by_id(conn, message_id)? else {
        return Ok(None);
    };
    let parts_map = load_parts_for_session(conn, &row.session_id, blob_store)?;
    Ok(Some(row_to_domain(row, &parts_map)))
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
        let slot_meta: Option<(i64, i32)> = tx
            .query_row(
                "SELECT MIN(slot_order), MAX(version_index) FROM message WHERE slot_id = ?1",
                params![target_slot],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .optional()?;
        match slot_meta {
            Some((order, max_ver)) => {
                tx.execute(
                    "UPDATE message SET is_selected = 0 WHERE slot_id = ?1",
                    params![target_slot],
                )?;
                (target_slot.to_string(), order, max_ver + 1)
            }
            None => (target_slot.to_string(), next_slot_order(&tx, session_id)?, 0),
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

pub fn versions_of(conn: &Connection, message_id: &str) -> Result<Vec<String>, DbError> {
    let Some(row) = load_row_by_id(conn, message_id)? else {
        return Ok(Vec::new());
    };
    let mut stmt = conn.prepare(
        "SELECT id FROM message WHERE slot_id = ?1 ORDER BY version_index ASC, created_at ASC",
    )?;
    let rows = stmt.query_map(params![row.slot_id], |r| r.get(0))?;
    rows.collect::<Result<Vec<_>, _>>().map_err(Into::into)
}

/// 读取某消息所属槽位（`slot_id`）下的全部完整 `ChatMessage` 版本（1:1 对齐 JVM `GET /messages/{id}/versions`）。
pub fn list_message_versions(
    conn: &Connection,
    message_id: &str,
    blob_store: Option<&MessagePartBlobStore>,
) -> Result<Vec<ChatMessage>, DbError> {
    let Some(row) = load_row_by_id(conn, message_id)? else {
        return Ok(Vec::new());
    };
    let mut stmt = conn.prepare(
        "SELECT id, session_id, role, slot_id, slot_order, version_index, is_selected,
                preview, source, receipt_placement, model_id, created_at, finished_at, stats_json
         FROM message WHERE slot_id = ?1 ORDER BY version_index ASC, created_at ASC",
    )?;
    let rows: Vec<MessageRow> = stmt
        .query_map(params![row.slot_id], map_message_row)?
        .collect::<Result<Vec<_>, _>>()?;
    if rows.is_empty() {
        return Ok(Vec::new());
    }
    let parts_map = load_parts_for_session(conn, &row.session_id, blob_store)?;
    Ok(rows
        .into_iter()
        .map(|r| row_to_domain(r, &parts_map))
        .collect())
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
    let preview = ChatMessagePart::preview_text(parts);
    tx.execute(
        "UPDATE message SET preview = ?1 WHERE id = ?2",
        params![preview, message_id],
    )?;
    persist_parts(&tx, message_id, parts, blob_store)?;
    tx.execute(
        "UPDATE session SET updated_at = ?1 WHERE id = ?2",
        params![now_ms(), row.session_id],
    )?;
    tx.commit()?;
    let mut map = HashMap::new();
    map.insert(message_id.to_string(), parts.to_vec());
    Ok(Some(row_to_domain(row, &map)))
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
    tx.commit()?;
    Ok(())
}

pub fn reset_after(conn: &Connection, message_id: &str) -> Result<(), DbError> {
    let Some(row) = load_row_by_id(conn, message_id)? else {
        return Ok(());
    };
    conn.execute(
        "DELETE FROM message WHERE session_id = ?1 AND slot_order > ?2",
        params![row.session_id, row.slot_order],
    )?;
    Ok(())
}

pub fn unfold_summary(conn: &Connection, summary_id: &str) -> Result<(), DbError> {
    delete_message(conn, summary_id)
}

pub fn is_attachment_referenced(conn: &Connection, path: &str) -> Result<bool, DbError> {
    let exists: i64 = conn.query_row(
        "SELECT EXISTS(SELECT 1 FROM message_part WHERE type IN ('image','document','deliverable') AND content = ?1 LIMIT 1)",
        params![path],
        |r| r.get(0),
    )?;
    Ok(exists != 0)
}

// ---- 内部辅助：线性槽位与 11 种分片编解码 ----

fn next_slot_order(conn: &Connection, session_id: &str) -> Result<i64, DbError> {
    let max_order: Option<i64> = conn.query_row(
        "SELECT MAX(slot_order) FROM message WHERE session_id = ?1",
        params![session_id],
        |r| r.get(0),
    )?;
    Ok(max_order.unwrap_or(0) + SLOT_STEP)
}

fn load_row_by_id(conn: &Connection, id: &str) -> Result<Option<MessageRow>, DbError> {
    conn.query_row(
        "SELECT id, session_id, role, slot_id, slot_order, version_index, is_selected,
                preview, source, receipt_placement, model_id, created_at, finished_at, stats_json
         FROM message WHERE id = ?1",
        params![id],
        map_message_row,
    )
    .optional()
    .map_err(Into::into)
}

fn load_session_rows(conn: &Connection, session_id: &str) -> Result<Vec<MessageRow>, DbError> {
    let mut stmt = conn.prepare(
        "SELECT id, session_id, role, slot_id, slot_order, version_index, is_selected,
                preview, source, receipt_placement, model_id, created_at, finished_at, stats_json
         FROM message WHERE session_id = ?1
         ORDER BY slot_order ASC, version_index ASC, created_at ASC",
    )?;
    let rows = stmt.query_map(params![session_id], map_message_row)?;
    rows.collect::<Result<Vec<_>, _>>().map_err(Into::into)
}

fn map_message_row(row: &rusqlite::Row<'_>) -> rusqlite::Result<MessageRow> {
    Ok(MessageRow {
        id: row.get(0)?,
        session_id: row.get(1)?,
        role: row.get(2)?,
        slot_id: row.get(3)?,
        slot_order: row.get(4)?,
        version_index: row.get(5)?,
        is_selected: row.get::<_, i64>(6)? != 0,
        preview: row.get(7)?,
        source: row.get(8)?,
        receipt_placement: row.get(9)?,
        model_id: row.get(10)?,
        created_at: row.get(11)?,
        finished_at: row.get(12)?,
        stats_json: row.get(13)?,
    })
}

fn flatten_timeline(rows: &[MessageRow]) -> Vec<MessageRow> {
    let mut by_slot: HashMap<&str, Vec<&MessageRow>> = HashMap::new();
    for r in rows {
        by_slot.entry(r.slot_id.as_str()).or_default().push(r);
    }
    let mut reps: Vec<((i64, i64, String), MessageRow)> = by_slot
        .into_iter()
        .map(|(sid, group)| {
            let rep = group
                .iter()
                .copied()
                .find(|r| r.is_selected)
                .or_else(|| group.iter().copied().min_by_key(|r| r.version_index))
                .unwrap_or(group[0]);
            let min_order = group.iter().map(|r| r.slot_order).min().unwrap_or(0);
            ((min_order, rep.created_at, sid.to_string()), rep.clone())
        })
        .collect();
    reps.sort_by(|a, b| a.0.cmp(&b.0));
    reps.into_iter().map(|(_, r)| r).collect()
}

fn build_versions(rows: &[MessageRow]) -> BTreeMap<String, Vec<String>> {
    let mut by_slot: HashMap<&str, Vec<&MessageRow>> = HashMap::new();
    for r in rows {
        by_slot.entry(r.slot_id.as_str()).or_default().push(r);
    }
    let mut out = BTreeMap::new();
    for (_, mut group) in by_slot {
        group.sort_by_key(|r| (r.version_index, r.created_at));
        let ids: Vec<String> = group.into_iter().map(|r| r.id.clone()).collect();
        for id in &ids {
            out.insert(id.clone(), ids.clone());
        }
    }
    out
}

fn load_parts_for_session(
    conn: &Connection,
    session_id: &str,
    blob_store: Option<&MessagePartBlobStore>,
) -> Result<HashMap<String, Vec<ChatMessagePart>>, DbError> {
    let mut stmt = conn.prepare(
        "SELECT p.message_id, p.type, p.content, p.name, p.created_at, p.finished_at,
                p.arguments, p.folded_from_id, p.folded_to_id, p.tool_call_id, p.signature
         FROM message_part p
         INNER JOIN message m ON p.message_id = m.id
         WHERE m.session_id = ?1
         ORDER BY p.message_id ASC, p.part_index ASC",
    )?;
    let rows = stmt.query_map(params![session_id], |r| {
        Ok(PartRow {
            message_id: r.get(0)?,
            part_type: r.get(1)?,
            content: r.get(2)?,
            name: r.get(3)?,
            created_at: r.get(4)?,
            finished_at: r.get(5)?,
            arguments: r.get(6)?,
            folded_from_id: r.get(7)?,
            folded_to_id: r.get(8)?,
            tool_call_id: r.get(9)?,
            signature: r.get(10)?,
        })
    })?;
    let mut map: HashMap<String, Vec<ChatMessagePart>> = HashMap::new();
    for item in rows {
        let p = item?;
        if let Some(decoded) = decode_part(&p, blob_store) {
            map.entry(p.message_id).or_default().push(decoded);
        }
    }
    Ok(map)
}

fn decode_part(
    row: &PartRow,
    blob_store: Option<&MessagePartBlobStore>,
) -> Option<ChatMessagePart> {
    let raw = || match blob_store {
        Some(store) => store.decode_if_sentinel(&row.content),
        None => row.content.clone(),
    };
    match row.part_type.as_str() {
        "thinking" => Some(ChatMessagePart::Thinking {
            content: raw(),
            created_at: row.created_at.unwrap_or(0),
            finished_at: row.finished_at,
            signature: row.signature.clone(),
        }),
        "text" => Some(ChatMessagePart::Text { content: raw() }),
        "tool" => Some(ChatMessagePart::Tool {
            name: row.name.clone().unwrap_or_default(),
            content: raw(),
            arguments: row.arguments.clone().unwrap_or_default(),
            running: false,
            tool_call_id: row.tool_call_id.clone(),
        }),
        "image" => Some(ChatMessagePart::Image {
            url: row.content.clone(),
        }),
        "document" => Some(ChatMessagePart::Document {
            url: row.content.clone(),
            file_name: row.name.clone().unwrap_or_default(),
        }),
        "deliverable" => Some(ChatMessagePart::Deliverable {
            path: row.content.clone(),
            description: row.name.clone().unwrap_or_default(),
        }),
        "summary" => Some(ChatMessagePart::Summary {
            content: raw(),
            folded_from_id: row.folded_from_id.clone().unwrap_or_default(),
            folded_to_id: row.folded_to_id.clone().unwrap_or_default(),
            created_at: row.created_at.unwrap_or(0),
        }),
        "web_search" => serde_json::from_str(&raw())
            .ok()
            .map(|report| ChatMessagePart::WebSearch { report }),
        "a2ui" => Some(ChatMessagePart::A2ui { raw: raw() }),
        "mcp_app" => serde_json::from_str::<ChatMessagePart>(&raw()).ok(),
        "hook" => serde_json::from_str::<ChatMessagePart>(&raw()).ok(),
        _ => None,
    }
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
                let raw = serde_json::to_string(part).unwrap_or_else(|_| "{}".to_string());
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
                let raw = serde_json::to_string(part).unwrap_or_else(|_| "{}".to_string());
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

fn row_to_domain(
    row: MessageRow,
    parts_map: &HashMap<String, Vec<ChatMessagePart>>,
) -> ChatMessage {
    let parts = parts_map.get(&row.id).cloned().unwrap_or_else(|| {
        if row.preview.trim().is_empty() {
            Vec::new()
        } else {
            vec![ChatMessagePart::Text {
                content: row.preview.clone(),
            }]
        }
    });
    let stats_obj = if row.stats_json.trim().is_empty() {
        None
    } else {
        serde_json::from_str::<serde_json::Value>(&row.stats_json).ok()
    };
    let usage = stats_obj.as_ref().and_then(|v| v.get("usage")).cloned();
    let last_usage = stats_obj.as_ref().and_then(|v| v.get("lastUsage")).cloned();
    let stats = stats_obj.as_ref().and_then(|v| v.get("stats")).cloned();

    ChatMessage {
        id: row.id,
        role: ChatRole::parse_db(&row.role),
        parts,
        slot_id: Some(row.slot_id),
        slot_order: row.slot_order,
        version_index: row.version_index,
        is_selected: row.is_selected,
        model_id: row.model_id,
        source: row
            .source
            .unwrap_or_else(|| message_source::USER.to_string()),
        created_at: row.created_at,
        finished_at: row.finished_at,
        usage,
        last_usage,
        stats,
        receipt_placement: row
            .receipt_placement
            .as_deref()
            .and_then(ReceiptPlacement::parse_db),
    }
}
