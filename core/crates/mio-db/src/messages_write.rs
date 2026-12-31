use crate::blob_store::MessagePartBlobStore;
use crate::entities::now_ms;
use crate::message_parts_write::replace_parts;
use crate::messages::{has_user_message, load_row_by_id, row_to_domain, MessageRow};
use crate::messages_reconcile::preserve_backfilled_terminal_jobs;
pub use crate::messages_reconcile::{
    reconcile_unfinished_assistant_messages,
    reconcile_unfinished_assistant_messages_with_resumable,
};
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
    // 发出用户消息即正式进入对话：自动清理所有未选中的开场白草稿及历史未选中遗留版本，锁死单轨时间线。
    tx.execute(
        "DELETE FROM message WHERE session_id = ?1 AND is_selected = 0",
        params![session_id],
    )?;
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
    let src = message_source::normalize(Some(source));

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
    replace_parts(&tx, id, parts, blob_store)?;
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
    // 发出用户消息即正式进入对话：自动清理所有未选中的开场白草稿及历史未选中遗留版本，锁死单轨时间线。
    tx.execute(
        "DELETE FROM message WHERE session_id = ?1 AND is_selected = 0",
        params![session_id],
    )?;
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
    replace_parts(&tx, id, parts, blob_store)?;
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
    // 发出用户消息即正式进入对话：自动清理所有未选中的开场白草稿及历史未选中遗留版本，锁死单轨时间线。
    tx.execute(
        "DELETE FROM message WHERE session_id = ?1 AND is_selected = 0",
        params![session_id],
    )?;
    let existing = load_row_by_id(&tx, id)?;

    let (slot_id, slot_order, version_index) = if let Some(ref ex) = existing {
        (ex.slot_id.clone(), ex.slot_order, ex.version_index)
    } else if let Some(target_slot) = target_slot_id {
        // 单轨 Agent 语义：复用目标槽位时直接覆盖清旧版，绝不再制造多版本分支残骸。
        let min_order: Option<i64> = tx.query_row(
            "SELECT MIN(slot_order) FROM message WHERE slot_id = ?1",
            params![target_slot],
            |r| r.get(0),
        )?;
        tx.execute(
            "DELETE FROM message WHERE slot_id = ?1 AND id != ?2",
            params![target_slot, id],
        )?;
        let order = match min_order {
            Some(o) => o,
            None => next_slot_order(&tx, session_id)?,
        };
        (target_slot.to_string(), order, 0)
    } else {
        (id.to_string(), next_slot_order(&tx, session_id)?, 0)
    };

    let mut effective_parts = parts.to_vec();
    if existing.is_some() {
        preserve_backfilled_terminal_jobs(&tx, id, &mut effective_parts, blob_store)?;
    }
    let preview = ChatMessagePart::preview_text(&effective_parts);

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
    replace_parts(&tx, id, &effective_parts, blob_store)?;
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
    parts_map.insert(id.to_string(), effective_parts);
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
    // 仅允许在发出首条用户消息前切换开场白；一旦会话存在用户消息，立即拒绝切分支。
    if has_user_message(conn, &row.session_id)? {
        return Ok(false);
    }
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

/// 原地更新消息内容（不创建多版本分支，清除旧统计并回收同槽历史未选中版本）。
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
    let now = now_ms();
    let preview = ChatMessagePart::preview_text(parts);
    if has_user_message(&tx, &row.session_id)? {
        tx.execute(
            "DELETE FROM message WHERE slot_id = ?1 AND id != ?2",
            params![row.slot_id, row.id],
        )?;
    }
    tx.execute(
        "UPDATE message
         SET preview = ?1, is_selected = 1, receipt_placement = NULL, stats_json = ''
         WHERE id = ?2",
        params![preview, row.id],
    )?;
    replace_parts(&tx, &row.id, parts, blob_store)?;
    tx.execute(
        "UPDATE session SET updated_at = ?1 WHERE id = ?2",
        params![now, row.session_id],
    )?;
    tx.commit()?;
    let updated = MessageRow {
        id: row.id.clone(),
        session_id: row.session_id,
        role: row.role,
        slot_id: row.slot_id,
        slot_order: row.slot_order,
        version_index: row.version_index,
        is_selected: true,
        preview,
        source: row.source,
        receipt_placement: None,
        model_id: row.model_id,
        created_at: row.created_at,
        finished_at: row.finished_at,
        stats_json: String::new(),
    };
    let mut map = HashMap::new();
    map.insert(row.id, parts.to_vec());
    Ok(Some(row_to_domain(updated, &map)))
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

/// 截断包含 `message_id` 本身及之后全部槽位（用于单轨重生成助手回复，避免残留旧回复或孤儿下文）。
pub fn reset_from(conn: &Connection, message_id: &str) -> Result<(), DbError> {
    let Some(row) = load_row_by_id(conn, message_id)? else {
        return Ok(());
    };
    let tx = conn.unchecked_transaction()?;
    tx.execute(
        "DELETE FROM message WHERE session_id = ?1 AND slot_order >= ?2",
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
    let Some(row) = load_row_by_id(conn, summary_id)? else {
        return Err(DbError::Rejected(format!(
            "摘要消息 '{summary_id}' 不存在，无法展开"
        )));
    };
    let has_summary_part: bool = conn.query_row(
        "SELECT EXISTS(SELECT 1 FROM message_part WHERE message_id = ?1 AND type = 'summary')",
        params![row.id],
        |r| r.get(0),
    )?;
    if !has_summary_part {
        return Err(DbError::Rejected(format!(
            "消息 '{summary_id}' 不是摘要消息，拒绝通过展开摘要接口删除普通消息"
        )));
    }
    delete_message(conn, summary_id)
}

/// 首发开场白落库（仅空会话有效，多候选版本共用同一 `slot_id`，与 JVM `MessageRepository.seedGreeting` 1:1 对齐）。
pub fn seed_greeting(
    conn: &Connection,
    session_id: &str,
    texts: &[String],
    selected_index: usize,
    created_at: i64,
    blob_store: Option<&MessagePartBlobStore>,
) -> Result<Option<ChatMessage>, DbError> {
    if texts.is_empty() || crate::messages::has_any_message(conn, session_id)? {
        return Ok(None);
    }
    let chosen = selected_index.min(texts.len() - 1);
    let slot_id = uuid::Uuid::new_v4().to_string();
    let tx = conn.unchecked_transaction()?;
    let slot_order = next_slot_order(&tx, session_id)?;
    let mut selected_msg = None;

    for (idx, text) in texts.iter().enumerate() {
        let id = uuid::Uuid::new_v4().to_string();
        let is_selected = idx == chosen;
        let parts = vec![ChatMessagePart::Text {
            content: text.clone(),
        }];
        let preview = ChatMessagePart::preview_text(&parts);
        tx.execute(
            "INSERT INTO message (id, session_id, role, slot_id, slot_order, version_index, is_selected,
                                  preview, source, receipt_placement, model_id, created_at, finished_at, stats_json)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, NULL, NULL, NULL, ?9, ?9, '')",
            params![
                id,
                session_id,
                ChatRole::Assistant.as_db_str(),
                slot_id,
                slot_order,
                idx as i32,
                i64::from(is_selected),
                preview,
                created_at,
            ],
        )?;
        replace_parts(&tx, &id, &parts, blob_store)?;
        if is_selected {
            let mut parts_map = HashMap::new();
            parts_map.insert(id.clone(), parts);
            let row = MessageRow {
                id,
                session_id: session_id.to_string(),
                role: ChatRole::Assistant.as_db_str().to_string(),
                slot_id: slot_id.clone(),
                slot_order,
                version_index: idx as i32,
                is_selected: true,
                preview,
                source: None,
                receipt_placement: None,
                model_id: None,
                created_at,
                finished_at: Some(created_at),
                stats_json: String::new(),
            };
            selected_msg = Some(row_to_domain(row, &parts_map));
        }
    }
    tx.execute(
        "UPDATE session SET updated_at = ?1 WHERE id = ?2",
        params![created_at, session_id],
    )?;
    tx.commit()?;
    Ok(selected_msg)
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
    let Some(a) = load_row_by_id(&tx, after_message_id)? else {
        return Err(DbError::Rejected(format!(
            "折叠锚点消息 '{after_message_id}' 已不存在，拒绝写入过期摘要"
        )));
    };
    if a.session_id != session_id {
        return Err(DbError::Rejected(format!(
            "折叠锚点消息 '{after_message_id}' 不属于会话 '{session_id}'，拒绝写入摘要"
        )));
    }
    let next_order: Option<i64> = tx
        .query_row(
            "SELECT MIN(slot_order) FROM message WHERE session_id = ?1 AND slot_order > ?2",
            params![session_id, a.slot_order],
            |r| r.get(0),
        )
        .optional()?
        .flatten();
    let slot_order = match next_order {
        Some(next) if next - a.slot_order > 1 => a.slot_order + (next - a.slot_order) / 2,
        Some(next) => {
            tx.execute(
                "UPDATE message SET slot_order = slot_order + ?1 WHERE session_id = ?2 AND slot_order >= ?3",
                params![SLOT_STEP, session_id, next],
            )?;
            a.slot_order + SLOT_STEP / 2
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
    replace_parts(&tx, id, &parts, blob_store)?;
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

/// 按 `(session_id, job_id)` 原地回填处于后台托管态（`BACKGROUNDED`）的历史工具卡状态与终态摘要，
/// 返回被更新的消息 ID（若找不到匹配项返回 `None`）。
pub fn update_tool_part_by_job_id(
    conn: &Connection,
    session_id: &str,
    job_id: &str,
    next_status: mio_model::ToolCallStatus,
    append_summary: Option<&str>,
    blob_store: Option<&MessagePartBlobStore>,
) -> Result<Option<String>, DbError> {
    let clean_job = job_id.trim();
    if session_id.trim().is_empty() || clean_job.is_empty() {
        return Ok(None);
    }
    let tx = conn.unchecked_transaction()?;
    let target: Option<(String, String, String)> = tx
        .query_row(
            "SELECT p.id, p.message_id, p.content
             FROM message_part p
             JOIN message m ON m.id = p.message_id
             WHERE m.session_id = ?1 AND p.type = 'tool' AND p.folded_to_id = ?2
             ORDER BY m.slot_order DESC, p.part_index DESC
             LIMIT 1",
            params![session_id, clean_job],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
        )
        .optional()?;
    let Some((part_id, message_id, raw_content)) = target else {
        return Ok(None);
    };
    let next_content = match append_summary.map(str::trim).filter(|s| !s.is_empty()) {
        Some(extra) => {
            let decoded = match blob_store {
                Some(store) => store.decode_if_sentinel(&raw_content),
                None => raw_content,
            };
            let merged = if decoded.trim().is_empty() {
                extra.to_string()
            } else {
                format!("{decoded}\n\n{extra}")
            };
            match blob_store {
                Some(store) => store.encode_if_overflow(&merged)?,
                None => merged,
            }
        }
        None => raw_content,
    };
    tx.execute(
        "UPDATE message_part SET folded_from_id = ?1, content = ?2 WHERE id = ?3",
        params![next_status.as_db_str(), next_content, part_id],
    )?;
    tx.execute(
        "UPDATE session SET updated_at = ?1 WHERE id = ?2",
        params![now_ms(), session_id],
    )?;
    tx.commit()?;
    Ok(Some(message_id))
}

fn next_slot_order(conn: &Connection, session_id: &str) -> Result<i64, DbError> {
    let max_order: Option<i64> = conn.query_row(
        "SELECT MAX(slot_order) FROM message WHERE session_id = ?1",
        params![session_id],
        |r| r.get(0),
    )?;
    Ok(max_order.unwrap_or(0) + SLOT_STEP)
}
