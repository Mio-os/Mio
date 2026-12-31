use crate::entities::now_ms;
use crate::DbError;
use mio_model::{ChatSession, SelectionDto, SessionType, SetSelectionDto};
use rusqlite::{params, Connection, OptionalExtension};
use uuid::Uuid;

const SELECTION_NS: &str = "selection";
const KEY_MODEL_ID: &str = "model_id";
const KEY_ASSISTANT_ID: &str = "assistant_id";
const KEY_SESSION_ID: &str = "session_id";

// ---- Sessions & Config & Selection ----

pub fn list_sessions(
    conn: &Connection,
    assistant_id: Option<&str>,
    parent_session_id: Option<&str>,
) -> Result<Vec<ChatSession>, DbError> {
    let (sql, param_val): (&str, Option<&str>) = if let Some(pid) = parent_session_id {
        (
            "SELECT id, COALESCE(assistant_id, ''), title, created_at, updated_at, pinned,
                    parent_session_id, origin_message_id, session_type, depth,
                    COALESCE(workspace_cwd, ''), COALESCE(workspace_binding_id, '')
             FROM session WHERE parent_session_id = ?1
             ORDER BY pinned DESC, updated_at DESC, created_at DESC",
            Some(pid),
        )
    } else if let Some(aid) = assistant_id {
        (
            "SELECT id, COALESCE(assistant_id, ''), title, created_at, updated_at, pinned,
                    parent_session_id, origin_message_id, session_type, depth,
                    COALESCE(workspace_cwd, ''), COALESCE(workspace_binding_id, '')
             FROM session WHERE assistant_id = ?1 AND session_type = 'MAIN'
             ORDER BY pinned DESC, updated_at DESC, created_at DESC",
            Some(aid),
        )
    } else {
        (
            "SELECT id, COALESCE(assistant_id, ''), title, created_at, updated_at, pinned,
                    parent_session_id, origin_message_id, session_type, depth,
                    COALESCE(workspace_cwd, ''), COALESCE(workspace_binding_id, '')
             FROM session WHERE session_type = 'MAIN'
             ORDER BY pinned DESC, updated_at DESC, created_at DESC",
            None,
        )
    };
    let mut stmt = conn.prepare(sql)?;
    let raw_rows: Vec<(ChatSession, String, String)> = if let Some(v) = param_val {
        stmt.query_map(params![v], map_session_row_with_ws)?
            .collect::<Result<Vec<_>, _>>()?
    } else {
        stmt.query_map([], map_session_row_with_ws)?
            .collect::<Result<Vec<_>, _>>()?
    };
    let mut rows = Vec::with_capacity(raw_rows.len());
    if !raw_rows.is_empty() {
        let mut cfg_stmt = conn.prepare(
            "SELECT owner_id, COALESCE(baseline_json, '{}'), overrides_json FROM agent_config WHERE scope = 'SESSION'",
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
            merge_agent_config_json(&mut base, &overrides, false);
            cfg_map.insert(oid, base);
        }
        for (mut s, ws_cwd, ws_bid) in raw_rows {
            let cfg_opt = backfill_session_workspace_cols(cfg_map.remove(&s.id), &ws_cwd, &ws_bid);
            if let Some(cfg) = cfg_opt {
                s.model_id = cfg
                    .get("chatModelId")
                    .and_then(|v| v.as_str())
                    .filter(|v| !v.is_empty())
                    .map(ToOwned::to_owned);
                s.config = Some(cfg);
            }
            rows.push(s);
        }
    }
    Ok(rows)
}

pub fn get_session(conn: &Connection, id: &str) -> Result<Option<ChatSession>, DbError> {
    let loaded = conn
        .query_row(
            "SELECT id, COALESCE(assistant_id, ''), title, created_at, updated_at, pinned,
                    parent_session_id, origin_message_id, session_type, depth,
                    COALESCE(workspace_cwd, ''), COALESCE(workspace_binding_id, '')
             FROM session WHERE id = ?1",
            params![id],
            map_session_row_with_ws,
        )
        .optional()?;
    let Some((mut s, ws_cwd, ws_bid)) = loaded else {
        return Ok(None);
    };
    s.config = backfill_session_workspace_cols(get_agent_config(conn, "SESSION", &s.id)?, &ws_cwd, &ws_bid);
    s.model_id = s
        .config
        .as_ref()
        .and_then(|c| c.get("chatModelId"))
        .and_then(|v| v.as_str())
        .filter(|v| !v.is_empty())
        .map(ToOwned::to_owned);
    Ok(Some(s))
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
    let tx = conn.unchecked_transaction()?;
    tx.execute(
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
        put_agent_config(&tx, "SESSION", &s.id, cfg)?;
    }
    tx.commit()?;
    Ok(())
}

/// 递归收集种子会话及其全部子代理后代会话 ID（按拓扑广度优先去重）。
pub fn collect_descendant_sessions(
    conn: &Connection,
    seed_ids: &[String],
) -> Result<Vec<String>, DbError> {
    let mut visited = std::collections::HashSet::new();
    let mut queue = std::collections::VecDeque::new();
    let mut ordered = Vec::new();
    for id in seed_ids {
        if visited.insert(id.clone()) {
            queue.push_back(id.clone());
            ordered.push(id.clone());
        }
    }
    let mut stmt = conn.prepare("SELECT id FROM session WHERE parent_session_id = ?1")?;
    while let Some(parent) = queue.pop_front() {
        let children: Vec<String> = stmt
            .query_map(params![parent], |r| r.get(0))?
            .collect::<Result<Vec<_>, _>>()?;
        for child in children {
            if visited.insert(child.clone()) {
                queue.push_back(child.clone());
                ordered.push(child);
            }
        }
    }
    Ok(ordered)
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
        // 清理锚定在该会话的非系统自动化任务及其独立配置覆盖
        let anchored_auto_ids: Vec<String> = {
            let mut stmt = tx.prepare(
                "SELECT id FROM automation_tasks WHERE anchor_type = 'SESSION' AND anchor_id = ?1 AND kind != 'SYSTEM'",
            )?;
            let rows = stmt.query_map(params![id], |r| r.get(0))?;
            rows.collect::<Result<Vec<_>, _>>()?
        };
        for auto_id in anchored_auto_ids {
            tx.execute(
                "DELETE FROM automation_tasks WHERE id = ?1 AND kind != 'SYSTEM'",
                params![auto_id],
            )?;
            tx.execute(
                "DELETE FROM agent_config WHERE scope = 'AUTOMATION' AND owner_id = ?1",
                params![auto_id],
            )?;
        }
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
        Option<String>, Option<String>, Option<String>, i64, Option<i64>, Option<String>,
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

    // 先为全部消息分配新 ID，确保摘要分片里的 folded_from_id / folded_to_id 精确重映射到分支新消息 ID
    let mut msg_id_map: std::collections::HashMap<String, String> =
        std::collections::HashMap::with_capacity(msg_rows.len());
    for row in &msg_rows {
        msg_id_map.insert(row.0.clone(), Uuid::new_v4().to_string());
    }

    for (old_msg_id, role, old_slot_id, slot_order, version_index, is_selected, preview, source, receipt_placement, model_id, created_at, finished_at, stats_json) in msg_rows {
        let new_msg_id = msg_id_map
            .get(&old_msg_id)
            .cloned()
            .unwrap_or_else(|| Uuid::new_v4().to_string());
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
            let (remapped_from, remapped_to) = if ptype == "summary" {
                (
                    folded_from
                        .as_ref()
                        .and_then(|id| msg_id_map.get(id).cloned())
                        .or(folded_from),
                    folded_to
                        .as_ref()
                        .and_then(|id| msg_id_map.get(id).cloned())
                        .or(folded_to),
                )
            } else {
                (folded_from, folded_to)
            };
            tx.execute(
                "INSERT INTO message_part (id, message_id, type, part_index, content, name, created_at, finished_at, arguments, folded_from_id, folded_to_id, tool_call_id, signature)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13)",
                params![
                    Uuid::new_v4().to_string(), new_msg_id, ptype, part_index, content, name,
                    p_created, p_finished, arguments, remapped_from, remapped_to, tool_call_id, signature
                ],
            )?;
        }
    }
    tx.commit()?;
    Ok(Some(new_id))
}

fn map_session_row_with_ws(row: &rusqlite::Row<'_>) -> rusqlite::Result<(ChatSession, String, String)> {
    let st_raw: String = row.get(8)?;
    let session_type = if st_raw.eq_ignore_ascii_case("SUBAGENT") {
        SessionType::Subagent
    } else {
        SessionType::Main
    };
    let s = ChatSession {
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
    };
    let ws_cwd: String = row.get(10)?;
    let ws_bid: String = row.get(11)?;
    Ok((s, ws_cwd, ws_bid))
}

fn backfill_session_workspace_cols(
    cfg: Option<serde_json::Value>,
    ws_cwd: &str,
    ws_bid: &str,
) -> Option<serde_json::Value> {
    let cwd = ws_cwd.trim();
    let bid = ws_bid.trim();
    let has_cwd = !cwd.is_empty() && cwd != "/workspace";
    let has_bid = !bid.is_empty();
    if !has_cwd && !has_bid {
        return cfg;
    }
    let mut val = cfg.unwrap_or_else(|| serde_json::json!({}));
    if let Some(obj) = val.as_object_mut() {
        if has_cwd && obj.get("workspaceCwd").and_then(|v| v.as_str()).map(str::trim).unwrap_or("").is_empty() {
            obj.insert("workspaceCwd".into(), serde_json::Value::String(cwd.to_string()));
        }
        if has_bid && obj.get("workspaceBindingId").and_then(|v| v.as_str()).map(str::trim).unwrap_or("").is_empty() {
            obj.insert("workspaceBindingId".into(), serde_json::Value::String(bid.to_string()));
        }
    }
    Some(val)
}

pub fn get_agent_config(
    conn: &Connection,
    scope: &str,
    owner_id: &str,
) -> Result<Option<serde_json::Value>, DbError> {
    let row: Option<(String, String)> = conn
        .query_row(
            "SELECT COALESCE(baseline_json, '{}'), overrides_json FROM agent_config WHERE scope = ?1 AND owner_id = ?2",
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
    merge_agent_config_json(&mut base, &overrides, false);
    Ok(Some(base))
}

pub fn put_agent_config(
    conn: &Connection,
    scope: &str,
    owner_id: &str,
    value: &serde_json::Value,
) -> Result<(), DbError> {
    let json = serde_json::to_string(value).unwrap_or_else(|_| "{}".to_string());
    // 严格对齐 JVM AgentConfigRows：普通 GLOBAL/SESSION 配置的 baseline_json 与 baseline_source_json 必须为 NULL；
    // 更新已有行时保留原有冻结基线列，绝不用 '{}' 覆盖导致 JVM 反序列化 BaselineSource 崩溃。
    conn.execute(
        "INSERT INTO agent_config (scope, owner_id, overrides_json, baseline_json, baseline_source_json, updated_at)
         VALUES (?1, ?2, ?3, NULL, NULL, ?4)
         ON CONFLICT(scope, owner_id) DO UPDATE SET
           overrides_json=excluded.overrides_json,
           updated_at=excluded.updated_at",
        params![scope, owner_id, json, now_ms()],
    )?;
    Ok(())
}

// 保留 27 字段字面量作为 `tools/schema_contract_gate.py` 静态锚点，
// 并由文末 `get_global_config_defaults_match_mio_model_single_source` 单测锁死与 `mio_model::builtin_session_config_defaults()` 100% 等价。
pub fn get_global_config(conn: &Connection) -> Result<serde_json::Value, DbError> {
    let mut defaults = serde_json::json!({
        "localTools": [],
        "presetId": mio_model::BUILTIN_PRESET_ID,
        "regexEnabled": true,
        "regexGroupIds": [],
        "compressModelId": "",
        "compressPrecompactPercent": 50,
        "compressTriggerPercent": 75,
        "compressKeepPercent": 30,
        "compressRatio": 4,
        "knowledgeBaseId": "",
        "containerId": "",
        "workspaceId": "",
        "defaultAssistantId": "",
        "imageModelId": "",
        "advancedImageProfileId": "",
        "chatModelId": "",
        "workspaceContext": false,
        "workspaceBindingId": "",
        "workspaceCwd": "",
        "memoryAutoExtract": false,
        "memoryExtractModelId": "",
        "memoryExtractPresetId": mio_model::MEMORY_PRESET_ID,
        "videoProfileId": "",
        "enabledHooks": [],
        "sandboxMode": "off",
        "sandboxNetwork": "inherit",
        "autoCheckpoints": false
    });
    if let Some(saved) = get_agent_config(conn, "GLOBAL", "")? {
        merge_agent_config_json(&mut defaults, &saved, true);
    }
    Ok(defaults)
}

/// 合并 `agent_config` 覆盖项并彻底剥离 `Value::Null`（JVM 清空绑定会写 `{"presetId": null}`，
/// 若原样透出会导致 Kotlin 非空 `SessionConfig` 字段 `JsonDecodingException` 锁死远端流）。
fn merge_agent_config_json(
    target: &mut serde_json::Value,
    patch: &serde_json::Value,
    preserve_defaults: bool,
) {
    let Some(t) = target.as_object_mut() else {
        return;
    };
    t.retain(|_, v| !v.is_null());
    if let Some(p) = patch.as_object() {
        for (k, v) in p {
            if v.is_null() {
                if !preserve_defaults {
                    t.remove(k);
                }
            } else {
                t.insert(k.clone(), v.clone());
            }
        }
    }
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

pub fn get_server_setting(
    conn: &Connection,
    namespace: &str,
    key: &str,
) -> Result<Option<String>, DbError> {
    conn.query_row(
        "SELECT value FROM server_setting WHERE namespace = ?1 AND key = ?2 LIMIT 1",
        params![namespace, key],
        |r| r.get::<_, String>(0),
    )
    .optional()
    .map_err(Into::into)
}

pub fn list_server_settings(
    conn: &Connection,
    namespace: &str,
) -> Result<Vec<(String, String)>, DbError> {
    let mut stmt = conn.prepare(
        "SELECT key, value FROM server_setting WHERE namespace = ?1 ORDER BY key ASC",
    )?;
    let rows = stmt
        .query_map(params![namespace], |r| {
            Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?))
        })?
        .collect::<Result<Vec<_>, _>>()?;
    Ok(rows)
}

pub fn upsert_server_setting(
    conn: &Connection,
    namespace: &str,
    key: &str,
    value: &str,
) -> Result<(), DbError> {
    conn.execute(
        "INSERT INTO server_setting (namespace, key, value, updated_at)
         VALUES (?1, ?2, ?3, ?4)
         ON CONFLICT(namespace, key) DO UPDATE SET value=excluded.value, updated_at=excluded.updated_at",
        params![namespace, key, value, now_ms()],
    )?;
    Ok(())
}

pub fn delete_server_setting(
    conn: &Connection,
    namespace: &str,
    key: &str,
) -> Result<(), DbError> {
    conn.execute(
        "DELETE FROM server_setting WHERE namespace = ?1 AND key = ?2",
        params![namespace, key],
    )?;
    Ok(())
}

#[cfg(test)]
mod global_defaults_parity_tests {
    use crate::MioDb;

    #[test]
    fn get_global_config_defaults_match_mio_model_single_source() {
        let db = MioDb::open_in_memory().expect("open in-memory db");
        let actual = db.get_global_config().expect("read global config");
        assert_eq!(actual, mio_model::builtin_session_config_defaults());
    }
}
