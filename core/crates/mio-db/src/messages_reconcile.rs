//! 助手消息步级写库后台回填防倒退与冷启动未收口消息自愈（拆离自 `messages_write.rs` 以严守单文件 800 行上限）。

use crate::blob_store::MessagePartBlobStore;
use crate::message_parts_write::replace_parts;
use crate::messages::load_parts_for_message_ids;
use crate::DbError;
use mio_model::{ChatMessagePart, GenerationStats, ToolCallStatus};
use rusqlite::{params, Connection};
use std::collections::{HashMap, HashSet};

/// 在 `save_assistant_reply` 重写已有消息的 `message_part` 前，保留已被 `update_tool_part_by_job_id`
/// 原地回填为终态（`SUCCEEDED` / `FAILED` / `CANCELLED`）的同 `job_id` 后台工具状态与摘要，防止步级快照回退。
pub(crate) fn preserve_backfilled_terminal_jobs(
    conn: &Connection,
    message_id: &str,
    parts: &mut [ChatMessagePart],
    blob_store: Option<&MessagePartBlobStore>,
) -> Result<(), DbError> {
    let mut terminal_jobs: HashMap<String, (ToolCallStatus, String)> = HashMap::new();
    {
        let mut stmt = conn.prepare(
            "SELECT folded_to_id, folded_from_id, content
             FROM message_part
             WHERE message_id = ?1 AND type = 'tool' AND folded_to_id IS NOT NULL",
        )?;
        let rows = stmt.query_map(params![message_id], |r| {
            Ok((
                r.get::<_, Option<String>>(0)?,
                r.get::<_, Option<String>>(1)?,
                r.get::<_, String>(2)?,
            ))
        })?;
        for item in rows {
            let (job_opt, status_opt, raw_content) = item?;
            let Some(jid) = job_opt.map(|s| s.trim().to_string()).filter(|s| !s.is_empty()) else {
                continue;
            };
            let Some(st) = status_opt.as_deref().and_then(ToolCallStatus::parse_db) else {
                continue;
            };
            if matches!(
                st,
                ToolCallStatus::Succeeded | ToolCallStatus::Failed | ToolCallStatus::Cancelled
            ) {
                let decoded = match blob_store {
                    Some(store) => store.decode_if_sentinel(&raw_content),
                    None => raw_content,
                };
                terminal_jobs.insert(jid, (st, decoded));
            }
        }
    }
    if terminal_jobs.is_empty() {
        return Ok(());
    }
    for part in parts.iter_mut() {
        if let ChatMessagePart::Tool {
            content,
            running,
            status,
            job_id: Some(jid),
            ..
        } = part
        {
            let clean = jid.trim();
            if (*status == Some(ToolCallStatus::Backgrounded) || *running) && !clean.is_empty() {
                if let Some((old_st, old_content)) = terminal_jobs.get(clean) {
                    *status = Some(*old_st);
                    *running = false;
                    *content = old_content.clone();
                }
            }
        }
    }
    Ok(())
}

/// 冷启动崩溃自愈：对账并收口所有上次进程强杀遗留的 `finished_at IS NULL` 助手消息。
pub fn reconcile_unfinished_assistant_messages(
    conn: &Connection,
    now_ms: i64,
    blob_store: Option<&MessagePartBlobStore>,
) -> Result<usize, DbError> {
    let empty = HashSet::new();
    reconcile_unfinished_assistant_messages_with_resumable(conn, now_ms, &empty, blob_store)
}

/// 冷启动崩溃自愈（带外部可恢复作业 ID 白名单，如 `comfy_jobs.json` 中待续跑的 ComfyUI 任务）：
/// 1. 收口所有 `finished_at IS NULL` 的未完结助手消息；
/// 2. 扫描已完结消息（`finished_at IS NOT NULL`）中遗留的孤儿 `BACKGROUNDED` 工具分片，
///    将不在 `video_task(queued/running) ∪ extra_resumable_job_ids` 内的死亡后台任务收口为 `INTERRUPTED`。
pub fn reconcile_unfinished_assistant_messages_with_resumable(
    conn: &Connection,
    now_ms: i64,
    extra_resumable_job_ids: &HashSet<String>,
    blob_store: Option<&MessagePartBlobStore>,
) -> Result<usize, DbError> {
    const KILLED_TOOL_NOTE: &str = "应用进程在后台被系统终止，该工具执行已中断（未确认完成）。";
    const KILLED_BG_NOTE: &str = "应用进程在后台被系统终止，后台进程已中断。";

    let tx = conn.unchecked_transaction()?;
    let unfinished: Vec<(String, String, String)> = {
        let mut stmt = tx.prepare(
            "SELECT id, session_id, COALESCE(stats_json, '')
             FROM message
             WHERE LOWER(TRIM(role)) = 'assistant' AND finished_at IS NULL",
        )?;
        let rows = stmt.query_map([], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))?;
        rows.collect::<Result<Vec<_>, _>>()?
    };
    let finished_bg_parts: Vec<(String, Option<String>, String)> = {
        let mut stmt = tx.prepare(
            "SELECT p.id, p.folded_to_id, p.content
             FROM message_part p
             JOIN message m ON m.id = p.message_id
             WHERE m.finished_at IS NOT NULL
                 AND p.type = 'tool'
                 AND UPPER(TRIM(COALESCE(p.folded_from_id, ''))) = 'BACKGROUNDED'",
        )?;
        let rows = stmt.query_map([], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))?;
        rows.collect::<Result<Vec<_>, _>>()?
    };
    if unfinished.is_empty() && finished_bg_parts.is_empty() {
        return Ok(0);
    }
    let mut resumable_all: HashSet<String> = {
        let mut stmt = tx.prepare(
            "SELECT id FROM video_task WHERE LOWER(TRIM(phase)) IN ('queued', 'running')",
        )?;
        let rows = stmt.query_map([], |r| r.get::<_, String>(0))?;
        rows.collect::<Result<HashSet<_>, _>>()?
    };
    for extra in extra_resumable_job_ids {
        let trimmed = extra.trim();
        if !trimmed.is_empty() {
            resumable_all.insert(trimmed.to_string());
        }
    }

    let mut reconciled_count = 0usize;
    if !unfinished.is_empty() {
        let id_refs: Vec<&str> = unfinished.iter().map(|(id, _, _)| id.as_str()).collect();
        let mut parts_map = load_parts_for_message_ids(&tx, &id_refs, blob_store)?;

        for (id, _session_id, raw_stats_json) in &unfinished {
            let mut parts = parts_map.remove(id).unwrap_or_default();
            parts.retain(|p| {
                !matches!(
                    p,
                    ChatMessagePart::NativeState { payload, .. }
                        if payload.get("kind").and_then(|v| v.as_str()) == Some("server_state_anchor")
                )
            });
            for part in &mut parts {
                match part {
                    ChatMessagePart::Thinking { finished_at, .. } if finished_at.is_none() => {
                        *finished_at = Some(now_ms);
                    }
                    ChatMessagePart::Hook {
                        running, status, ..
                    } if *running => {
                        *running = false;
                        let st = status.trim();
                        if st.is_empty()
                            || st.eq_ignore_ascii_case("running")
                            || st.eq_ignore_ascii_case("in_progress")
                        {
                            *status = "interrupted".to_string();
                        }
                    }
                    ChatMessagePart::Tool {
                        content,
                        running,
                        status,
                        job_id,
                        ..
                    } => match ToolCallStatus::effective(*status, *running) {
                        ToolCallStatus::StreamingArgs => {
                            *status = Some(ToolCallStatus::Interrupted);
                            *running = false;
                        }
                        ToolCallStatus::AwaitingApproval | ToolCallStatus::Running => {
                            *status = Some(ToolCallStatus::Cancelled);
                            *running = false;
                            if content.trim().is_empty() {
                                *content = KILLED_TOOL_NOTE.to_string();
                            }
                        }
                        ToolCallStatus::Backgrounded => {
                            let keep_resumable = job_id
                                .as_deref()
                                .map(str::trim)
                                .filter(|s| !s.is_empty())
                                .is_some_and(|jid| resumable_all.contains(jid));
                            if keep_resumable {
                                *status = Some(ToolCallStatus::Backgrounded);
                                *running = true;
                            } else {
                                *status = Some(ToolCallStatus::Interrupted);
                                *running = false;
                                if content.trim().is_empty() {
                                    *content = KILLED_BG_NOTE.to_string();
                                } else if !content.contains(KILLED_BG_NOTE) {
                                    *content = format!("{}\n\n{KILLED_BG_NOTE}", content.trim_end());
                                }
                            }
                        }
                        terminal => {
                            *status = Some(terminal);
                            *running = false;
                        }
                    },
                    _ => {}
                }
            }
            let preview = ChatMessagePart::preview_text(&parts);
            let patched_stats = patch_interrupted_stats_json(raw_stats_json);
            tx.execute(
                "UPDATE message SET preview = ?1, finished_at = ?2, stats_json = ?3 WHERE id = ?4",
                params![preview, now_ms, patched_stats, id],
            )?;
            replace_parts(&tx, id, &parts, blob_store)?;
            reconciled_count += 1;
        }
    }

    for (part_id, job_id_opt, raw_content) in finished_bg_parts {
        let keep_resumable = job_id_opt
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .is_some_and(|jid| resumable_all.contains(jid));
        if keep_resumable {
            continue;
        }
        let decoded = match blob_store {
            Some(store) => store.decode_if_sentinel(&raw_content),
            None => raw_content,
        };
        let merged = if decoded.trim().is_empty() {
            KILLED_BG_NOTE.to_string()
        } else if decoded.contains(KILLED_BG_NOTE) {
            decoded
        } else {
            format!("{}\n\n{KILLED_BG_NOTE}", decoded.trim_end())
        };
        let encoded = match blob_store {
            Some(store) => store.encode_if_overflow(&merged)?,
            None => merged,
        };
        tx.execute(
            "UPDATE message_part SET folded_from_id = ?1, content = ?2 WHERE id = ?3",
            params![ToolCallStatus::Interrupted.as_db_str(), encoded, part_id],
        )?;
        reconciled_count += 1;
    }

    if reconciled_count > 0 {
        tx.commit()?;
    }
    Ok(reconciled_count)
}

fn patch_interrupted_stats_json(raw: &str) -> String {
    let mut root = serde_json::from_str::<serde_json::Value>(raw)
        .ok()
        .and_then(|v| v.as_object().cloned())
        .unwrap_or_default();
    let mut st: GenerationStats = root
        .get("stats")
        .cloned()
        .and_then(|v| serde_json::from_value(v).ok())
        .unwrap_or_default();
    st.interrupted = true;
    if st.request_count <= 0 {
        st.request_count = 1;
    }
    root.insert(
        "stats".to_string(),
        serde_json::to_value(st).unwrap_or_default(),
    );
    serde_json::to_string(&serde_json::Value::Object(root)).unwrap_or_default()
}
