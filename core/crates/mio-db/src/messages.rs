use crate::blob_store::MessagePartBlobStore;
use crate::DbError;
use mio_model::{
    message_source, ChatMessage, ChatMessagePart, ChatRole, ReceiptPlacement, SessionTimeline,
    TimelineWindow, TimelineWindowMode, TimelineWindowRequest,
};
use rusqlite::{params, Connection, OptionalExtension};
use std::collections::{BTreeMap, HashMap};

const WINDOW_PAGE_SIZE: usize = 30;

#[derive(Debug, Clone)]
pub(super) struct MessageRow {
    pub id: String,
    pub session_id: String,
    pub role: String,
    pub slot_id: String,
    pub slot_order: i64,
    pub version_index: i32,
    pub is_selected: bool,
    pub preview: String,
    pub source: Option<String>,
    pub receipt_placement: Option<String>,
    pub model_id: Option<String>,
    pub created_at: i64,
    pub finished_at: Option<i64>,
    pub stats_json: String,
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

/// 会话是否已经发出过用户消息（一旦存在用户消息，开场白与全部历史消息锁死单轨单版本，禁止切分支）。
pub fn has_user_message(conn: &Connection, session_id: &str) -> Result<bool, DbError> {
    let exists: i64 = conn.query_row(
        "SELECT EXISTS(SELECT 1 FROM message WHERE session_id = ?1 AND LOWER(TRIM(role)) = 'user' LIMIT 1)",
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
    let rows = load_session_rows(conn, session_id)?;
    if rows.is_empty() {
        return Ok(TimelineWindow {
            timeline: SessionTimeline::default(),
            has_older: false,
            newer_count: 0,
            restored_anchor_id: None,
        });
    }
    let selected = flatten_timeline(&rows);
    let all_versions = build_versions(&rows);
    let total = selected.len();

    let anchor_idx = req
        .anchor_id
        .as_deref()
        .and_then(|id| selected.iter().position(|m| m.id == id))
        .or_else(|| {
            req.fallback_id
                .as_deref()
                .and_then(|id| selected.iter().position(|m| m.id == id))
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
                .and_then(|id| selected.iter().position(|m| m.id == id))
                .map(|i| (i + 1).max(start + 1).min(total))
                .unwrap_or(total);
            (start, end, anchor_idx.map(|i| selected[i].id.clone()))
        }
        TimelineWindowMode::Around => {
            if let Some(idx) = anchor_idx {
                let half = WINDOW_PAGE_SIZE / 2;
                let start = idx.saturating_sub(half);
                let end = (start + WINDOW_PAGE_SIZE).min(total);
                let start = end.saturating_sub(WINDOW_PAGE_SIZE);
                (start, end, Some(selected[idx].id.clone()))
            } else {
                let start = total.saturating_sub(WINDOW_PAGE_SIZE);
                (start, total, None)
            }
        }
    };

    // 仅水合窗口切片内的 message_part（避免长会话窗口分页时把几百条历史消息与大 Blob 全拉进内存）
    let slice_rows = &selected[start..end];
    let slice_ids: Vec<&str> = slice_rows.iter().map(|r| r.id.as_str()).collect();
    let parts_map = load_parts_for_message_ids(conn, &slice_ids, blob_store)?;
    let slice: Vec<ChatMessage> = slice_rows
        .iter()
        .cloned()
        .map(|row| row_to_domain(row, &parts_map))
        .collect();
    let mut versions = BTreeMap::new();
    for msg in &slice {
        if let Some(v) = all_versions.get(&msg.id) {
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

pub fn get_message(
    conn: &Connection,
    message_id: &str,
    blob_store: Option<&MessagePartBlobStore>,
) -> Result<Option<ChatMessage>, DbError> {
    let Some(row) = load_row_by_id(conn, message_id)? else {
        return Ok(None);
    };
    let parts_map = load_parts_for_message_ids(conn, &[row.id.as_str()], blob_store)?;
    Ok(Some(row_to_domain(row, &parts_map)))
}

pub fn versions_of(conn: &Connection, message_id: &str) -> Result<Vec<String>, DbError> {
    let Some(row) = load_row_by_id(conn, message_id)? else {
        return Ok(Vec::new());
    };
    if has_user_message(conn, &row.session_id)? {
        let selected: Option<String> = conn
            .query_row(
                "SELECT id FROM message WHERE slot_id = ?1 ORDER BY is_selected DESC, version_index ASC LIMIT 1",
                params![row.slot_id],
                |r| r.get(0),
            )
            .optional()?;
        return Ok(selected.into_iter().collect());
    }
    let mut stmt = conn.prepare(
        "SELECT id FROM message WHERE slot_id = ?1 ORDER BY version_index ASC, created_at ASC",
    )?;
    let rows = stmt.query_map(params![row.slot_id], |r| r.get(0))?;
    rows.collect::<Result<Vec<_>, _>>().map_err(Into::into)
}

/// 读取某消息所属槽位（`slot_id`）下的版本列表（仅首条用户消息前的开场白开放多版本，其余一律锁死单版本）。
pub fn list_message_versions(
    conn: &Connection,
    message_id: &str,
    blob_store: Option<&MessagePartBlobStore>,
) -> Result<Vec<ChatMessage>, DbError> {
    let Some(row) = load_row_by_id(conn, message_id)? else {
        return Ok(Vec::new());
    };
    let locked = has_user_message(conn, &row.session_id)?;
    let sql = if locked {
        "SELECT id, session_id, role, slot_id, slot_order, version_index, is_selected,
                preview, source, receipt_placement, model_id, created_at, finished_at, COALESCE(stats_json, '')
         FROM message WHERE slot_id = ?1 ORDER BY is_selected DESC, version_index ASC LIMIT 1"
    } else {
        "SELECT id, session_id, role, slot_id, slot_order, version_index, is_selected,
                preview, source, receipt_placement, model_id, created_at, finished_at, COALESCE(stats_json, '')
         FROM message WHERE slot_id = ?1 ORDER BY version_index ASC, created_at ASC"
    };
    let mut stmt = conn.prepare(sql)?;
    let rows: Vec<MessageRow> = stmt
        .query_map(params![row.slot_id], map_message_row)?
        .collect::<Result<Vec<_>, _>>()?;
    if rows.is_empty() {
        return Ok(Vec::new());
    }
    let row_ids: Vec<&str> = rows.iter().map(|r| r.id.as_str()).collect();
    let parts_map = load_parts_for_message_ids(conn, &row_ids, blob_store)?;
    Ok(rows
        .into_iter()
        .map(|r| row_to_domain(r, &parts_map))
        .collect())
}

pub fn is_attachment_referenced(conn: &Connection, path: &str) -> Result<bool, DbError> {
    let exists: i64 = conn.query_row(
        "SELECT EXISTS(SELECT 1 FROM message_part WHERE type IN ('image','document','deliverable') AND content = ?1 LIMIT 1)",
        params![path],
        |r| r.get(0),
    )?;
    Ok(exists != 0)
}

pub fn get_message_session_id(conn: &Connection, message_id: &str) -> Result<Option<String>, DbError> {
    conn.query_row(
        "SELECT session_id FROM message WHERE id = ?1",
        params![message_id],
        |r| r.get(0),
    )
    .optional()
    .map_err(Into::into)
}

// ---- 内部辅助：线性槽位读取与 12 种分片解码 ----

pub(super) fn load_row_by_id(conn: &Connection, id: &str) -> Result<Option<MessageRow>, DbError> {
    conn.query_row(
        "SELECT id, session_id, role, slot_id, slot_order, version_index, is_selected,
                preview, source, receipt_placement, model_id, created_at, finished_at, COALESCE(stats_json, '')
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
                preview, source, receipt_placement, model_id, created_at, finished_at, COALESCE(stats_json, '')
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
    // 单轨 Agent 语义：一旦会话发出过用户消息，全部开场白与消息锁定单版本（前端自动隐藏版本切换器）；
    // 仅在尚未发送首条用户消息前，允许角色卡开场白（Greeting）多版本左右切换。
    let locked = rows
        .iter()
        .any(|r| ChatRole::try_parse_db(&r.role) == Some(ChatRole::User));
    let mut by_slot: HashMap<&str, Vec<&MessageRow>> = HashMap::new();
    for r in rows {
        by_slot.entry(r.slot_id.as_str()).or_default().push(r);
    }
    let mut out = BTreeMap::new();
    for (_, mut group) in by_slot {
        group.sort_by_key(|r| (r.version_index, r.created_at));
        if locked {
            let rep = group
                .iter()
                .copied()
                .find(|r| r.is_selected)
                .unwrap_or(group[0]);
            out.insert(rep.id.clone(), vec![rep.id.clone()]);
        } else {
            let ids: Vec<String> = group.into_iter().map(|r| r.id.clone()).collect();
            for id in &ids {
                out.insert(id.clone(), ids.clone());
            }
        }
    }
    out
}

pub(super) fn load_parts_for_message_ids(
    conn: &Connection,
    message_ids: &[&str],
    blob_store: Option<&MessagePartBlobStore>,
) -> Result<HashMap<String, Vec<ChatMessagePart>>, DbError> {
    let mut map: HashMap<String, Vec<ChatMessagePart>> = HashMap::new();
    if message_ids.is_empty() {
        return Ok(map);
    }
    let mut stmt = conn.prepare(
        "SELECT message_id, type, content, name, created_at, finished_at,
                arguments, folded_from_id, folded_to_id, tool_call_id, signature
         FROM message_part
         WHERE message_id = ?1
         ORDER BY part_index ASC",
    )?;
    for &mid in message_ids {
        let rows = stmt.query_map(params![mid], map_part_row)?;
        for item in rows {
            let p = item?;
            if let Some(decoded) = decode_part(&p, blob_store) {
                map.entry(p.message_id).or_default().push(decoded);
            }
        }
    }
    Ok(map)
}

fn map_part_row(r: &rusqlite::Row<'_>) -> rusqlite::Result<PartRow> {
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
    let rows = stmt.query_map(params![session_id], map_part_row)?;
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
        "tool" => {
            let status = row
                .folded_from_id
                .as_deref()
                .and_then(mio_model::ToolCallStatus::parse_db);
            let job_id = row
                .folded_to_id
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(ToOwned::to_owned);
            let running = status.is_some_and(mio_model::ToolCallStatus::is_active);
            Some(ChatMessagePart::Tool {
                name: row.name.clone().unwrap_or_default(),
                content: raw(),
                arguments: row.arguments.clone().unwrap_or_default(),
                running,
                tool_call_id: row.tool_call_id.clone(),
                thought_signature: row
                    .signature
                    .as_deref()
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .map(ToOwned::to_owned),
                status,
                job_id,
            })
        }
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
        "mcp_app" => decode_tagged_json_part("mcp_app", &raw()),
        "hook" => decode_tagged_json_part("hook", &raw()),
        "native_state" => {
            let content = raw();
            match decode_tagged_json_part("native_state", &content) {
                Some(part) => Some(part),
                None => {
                    tracing::warn!(
                        message_id = %row.message_id,
                        content_len = content.len(),
                        "failed to decode native_state message_part; skipping corrupt or missing-blob entry"
                    );
                    None
                }
            }
        }
        _ => None,
    }
}

/// 兼容双核存储格式：JVM `MessagePartMapping.kt` 存无 `"type"` 标签的扁平 JSON，旧版 Rust 存带 `"type"` 标签 JSON；
/// 读取时自动补齐缺失的 `"type"` 字段，保证双向 100% 互通不丢片。
fn decode_tagged_json_part(tag: &str, raw: &str) -> Option<ChatMessagePart> {
    let mut val: serde_json::Value = serde_json::from_str(raw).ok()?;
    if let Some(obj) = val.as_object_mut() {
        obj.insert("type".to_string(), serde_json::Value::String(tag.to_string()));
    }
    serde_json::from_value::<ChatMessagePart>(val).ok()
}

pub(super) fn row_to_domain(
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

    let role = ChatRole::try_parse_db(&row.role).unwrap_or_else(|| {
        tracing::warn!(
            message_id = %row.id,
            raw_role = %row.role,
            "unknown message role in sqlite, falling back to Assistant"
        );
        ChatRole::Assistant
    });
    ChatMessage {
        id: row.id,
        role,
        parts,
        slot_id: Some(row.slot_id),
        slot_order: row.slot_order,
        version_index: row.version_index,
        is_selected: row.is_selected,
        model_id: row.model_id,
        source: message_source::normalize(row.source.as_deref()),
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
