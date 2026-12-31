//! 对齐 Room `MioDatabase` v1 其余核心表：`automation_tasks`、`media_profile`、`video_task`。

use crate::entities::now_ms;
use crate::DbError;
use mio_model::{
    AutomationAction, AutomationKind, AutomationPosition, AutomationTask, AutomationTrigger,
    ExecutionKind, VideoTaskDto,
};
use rusqlite::{params, Connection, OptionalExtension};
use serde_json::Value;

// ── Automation Tasks (automation_tasks + agent_config scope = 'AUTOMATION') ──

pub fn list_automation_tasks(conn: &Connection) -> Result<Vec<AutomationTask>, DbError> {
    let mut stmt = conn.prepare(
        "SELECT t.id, t.title, t.kind, t.enabled, t.triggers_json, t.anchor_type, t.anchor_id,
                t.execution, t.recurring, t.max_runs, t.created_at, t.updated_at,
                t.next_fire_at, t.last_run_at, t.run_count, t.consecutive_misses,
                COALESCE(c.overrides_json, '{}'), COALESCE(c.baseline_json, '{}')
         FROM automation_tasks t
         LEFT JOIN agent_config c ON c.scope = 'AUTOMATION' AND c.owner_id = t.id
         ORDER BY t.created_at ASC, t.id ASC",
    )?;
    let rows = stmt.query_map([], map_automation_row)?;
    rows.collect::<Result<Vec<_>, _>>().map_err(Into::into)
}

pub fn upsert_automation_task(conn: &Connection, task: &AutomationTask) -> Result<(), DbError> {
    // 严格对齐 JVM AutomationTaskSettings.kt：triggers_json 存完整 TaskSettings 对象，
    // agent_config (scope='AUTOMATION') 只存扁平 overrides_json，baseline_json / baseline_source_json 恒 NULL。
    let mut settings_obj = serde_json::Map::new();
    settings_obj.insert(
        "triggers".into(),
        serde_json::to_value(&task.triggers).unwrap_or_else(|_| Value::Array(Vec::new())),
    );
    settings_obj.insert(
        "action".into(),
        serde_json::to_value(task.action).unwrap_or_else(|_| Value::String("PROMPT".into())),
    );
    settings_obj.insert(
        "position".into(),
        serde_json::to_value(task.position)
            .unwrap_or_else(|_| Value::String("AFTER_REPLY".into())),
    );
    settings_obj.insert("returnResult".into(), Value::Bool(task.return_result));
    if let Some(ref recipe) = task.recipe {
        settings_obj.insert("recipe".into(), recipe.clone());
        settings_obj.insert("version".into(), Value::Number(3.into()));
    } else {
        settings_obj.insert("version".into(), Value::Number(1.into()));
    }
    settings_obj.insert("prompt".into(), Value::String(task.prompt.clone()));
    if let Some(ref cancel_id) = task.cancel_on_job_id {
        settings_obj.insert("cancelOnJobId".into(), Value::String(cancel_id.clone()));
    }
    let triggers_json = serde_json::to_string(&Value::Object(settings_obj))
        .unwrap_or_else(|_| r#"{"triggers":[]}"#.into());
    let kind_str = match task.kind {
        AutomationKind::System => "SYSTEM",
        AutomationKind::User => "USER",
    };
    let exec_str = match task.execution {
        ExecutionKind::SessionWake => "SESSION_WAKE",
        ExecutionKind::Child => "CHILD",
        ExecutionKind::Inject => "INJECT",
    };
    let mut flat_overrides = unwrap_override_fields(&task.binding_overrides);
    if let Some(obj) = flat_overrides.as_object_mut() {
        if !task.model_id.trim().is_empty() && !obj.contains_key("chatModelId") {
            obj.insert(
                "chatModelId".into(),
                Value::String(task.model_id.trim().to_string()),
            );
        }
        if !task.preset_id.trim().is_empty() && !obj.contains_key("presetId") {
            obj.insert(
                "presetId".into(),
                Value::String(task.preset_id.trim().to_string()),
            );
        }
        if !task.tool_groups.is_empty() && !obj.contains_key("localTools") {
            obj.insert(
                "localTools".into(),
                serde_json::to_value(&task.tool_groups).unwrap_or(Value::Array(Vec::new())),
            );
        }
    }
    let overrides_json = serde_json::to_string(&flat_overrides).unwrap_or_else(|_| "{}".into());

    let config_base_scope = if task.anchor_type.eq_ignore_ascii_case("SESSION") {
        "SESSION"
    } else {
        "GLOBAL"
    };
    let config_base_owner_id = if config_base_scope == "SESSION" {
        task.anchor_id.as_str()
    } else {
        ""
    };
    let tx = conn.unchecked_transaction()?;
    tx.execute(
        "INSERT INTO automation_tasks (
            id, title, kind, enabled, triggers_json, anchor_type, anchor_id, execution,
            config_base_scope, config_base_owner_id, recurring, max_runs,
            created_at, updated_at, next_fire_at, last_run_at, run_count, consecutive_misses
         ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18)
         ON CONFLICT(id) DO UPDATE SET
            title=excluded.title,
            kind=excluded.kind,
            enabled=excluded.enabled,
            triggers_json=excluded.triggers_json,
            anchor_type=excluded.anchor_type,
            anchor_id=excluded.anchor_id,
            execution=excluded.execution,
            config_base_scope=excluded.config_base_scope,
            config_base_owner_id=excluded.config_base_owner_id,
            recurring=excluded.recurring,
            max_runs=excluded.max_runs,
            updated_at=excluded.updated_at,
            next_fire_at=excluded.next_fire_at,
            last_run_at=excluded.last_run_at,
            run_count=excluded.run_count,
            consecutive_misses=excluded.consecutive_misses",
        params![
            task.id,
            task.title,
            kind_str,
            i64::from(task.enabled),
            triggers_json,
            task.anchor_type,
            task.anchor_id,
            exec_str,
            config_base_scope,
            config_base_owner_id,
            i64::from(task.recurring),
            task.max_runs,
            task.created_at,
            task.updated_at,
            task.next_fire_at,
            task.last_run_at,
            task.run_count,
            task.consecutive_misses,
        ],
    )?;
    if flat_overrides
        .as_object()
        .is_some_and(|m| !m.is_empty())
    {
        tx.execute(
            "INSERT INTO agent_config (scope, owner_id, overrides_json, baseline_json, baseline_source_json, updated_at)
             VALUES ('AUTOMATION', ?1, ?2, NULL, NULL, ?3)
             ON CONFLICT(scope, owner_id) DO UPDATE SET
                overrides_json=excluded.overrides_json,
                baseline_json=NULL,
                baseline_source_json=NULL,
                updated_at=excluded.updated_at",
            params![task.id, overrides_json, task.updated_at],
        )?;
    } else {
        tx.execute(
            "DELETE FROM agent_config WHERE scope = 'AUTOMATION' AND owner_id = ?1",
            params![task.id],
        )?;
    }
    tx.commit()?;
    Ok(())
}

pub fn delete_automation_task(conn: &Connection, id: &str) -> Result<bool, DbError> {
    let tx = conn.unchecked_transaction()?;
    let n = tx.execute(
        "DELETE FROM automation_tasks WHERE id = ?1 AND kind != 'SYSTEM'",
        params![id],
    )?;
    if n > 0 {
        tx.execute(
            "DELETE FROM agent_config WHERE scope = 'AUTOMATION' AND owner_id = ?1",
            params![id],
        )?;
    }
    tx.commit()?;
    Ok(n > 0)
}

fn unwrap_override_fields(raw: &Value) -> Value {
    if let Some(obj) = raw.as_object() {
        if obj.len() == 1 {
            if let Some(inner) = obj.get("fields").filter(|v| v.is_object()) {
                return inner.clone();
            }
        }
        return Value::Object(obj.clone());
    }
    serde_json::json!({})
}

fn wrap_override_fields(raw: &Value) -> Value {
    let flat = unwrap_override_fields(raw);
    serde_json::json!({ "fields": flat })
}

fn map_automation_row(r: &rusqlite::Row<'_>) -> rusqlite::Result<AutomationTask> {
    let kind_raw: String = r.get(2)?;
    let triggers_raw: String = r.get(4)?;
    let exec_raw: String = r.get(7)?;
    let overrides_raw: String = r.get(16)?;
    let meta_raw: String = r.get(17)?;

    let parsed_triggers = serde_json::from_str::<Value>(&triggers_raw).unwrap_or(Value::Null);
    let legacy_meta: Value =
        serde_json::from_str(&meta_raw).unwrap_or_else(|_| serde_json::json!({}));
    // 同时兼容 JVM/新 Rust 的 TaskSettings 对象格式与旧版 Rust 裸数组格式
    let (triggers, settings_src) = if parsed_triggers.is_object() {
        let list = parsed_triggers
            .get("triggers")
            .and_then(|v| serde_json::from_value::<Vec<AutomationTrigger>>(v.clone()).ok())
            .unwrap_or_default();
        (list, &parsed_triggers)
    } else {
        let list = serde_json::from_value::<Vec<AutomationTrigger>>(parsed_triggers)
            .unwrap_or_default();
        (list, &legacy_meta)
    };

    let raw_overrides: Value =
        serde_json::from_str(&overrides_raw).unwrap_or_else(|_| serde_json::json!({}));
    let flat_overrides = unwrap_override_fields(&raw_overrides);
    let binding_overrides = wrap_override_fields(&flat_overrides);

    let kind = if kind_raw.eq_ignore_ascii_case("SYSTEM") {
        AutomationKind::System
    } else {
        AutomationKind::User
    };
    let execution = match exec_raw.to_ascii_uppercase().as_str() {
        "SESSION_WAKE" => ExecutionKind::SessionWake,
        "INJECT" => ExecutionKind::Inject,
        _ => ExecutionKind::Child,
    };
    let action = settings_src
        .get("action")
        .or_else(|| legacy_meta.get("action"))
        .and_then(|v| serde_json::from_value::<AutomationAction>(v.clone()).ok())
        .unwrap_or_default();
    let position = settings_src
        .get("position")
        .or_else(|| legacy_meta.get("position"))
        .and_then(|v| serde_json::from_value::<AutomationPosition>(v.clone()).ok())
        .unwrap_or_default();
    let tool_groups = flat_overrides
        .get("localTools")
        .or_else(|| legacy_meta.get("toolGroups"))
        .and_then(|v| serde_json::from_value::<Vec<String>>(v.clone()).ok())
        .unwrap_or_default();
    let model_id = flat_overrides
        .get("chatModelId")
        .and_then(Value::as_str)
        .or_else(|| legacy_meta.get("modelId").and_then(Value::as_str))
        .unwrap_or("")
        .to_string();
    let preset_id = flat_overrides
        .get("presetId")
        .and_then(Value::as_str)
        .or_else(|| legacy_meta.get("presetId").and_then(Value::as_str))
        .unwrap_or("")
        .to_string();

    Ok(AutomationTask {
        id: r.get(0)?,
        title: r.get(1)?,
        kind,
        enabled: r.get::<_, i64>(3)? != 0,
        triggers,
        anchor_type: r.get(5)?,
        anchor_id: r.get(6)?,
        execution,
        model_id,
        preset_id,
        tool_groups,
        recurring: r.get::<_, i64>(8)? != 0,
        max_runs: r.get(9)?,
        created_at: r.get(10)?,
        updated_at: r.get(11)?,
        next_fire_at: r.get(12)?,
        last_run_at: r.get(13)?,
        run_count: r.get(14)?,
        consecutive_misses: r.get(15)?,
        action,
        position,
        return_result: settings_src
            .get("returnResult")
            .or_else(|| legacy_meta.get("returnResult"))
            .and_then(Value::as_bool)
            .unwrap_or(false),
        preset_binding_required: legacy_meta
            .get("presetBindingRequired")
            .and_then(Value::as_bool)
            .unwrap_or(false),
        binding_overrides,
        resolved_config: legacy_meta
            .get("resolvedConfig")
            .filter(|v| !v.is_null())
            .cloned(),
        scope_available: legacy_meta
            .get("scopeAvailable")
            .and_then(Value::as_bool)
            .unwrap_or(true),
        recipe: settings_src
            .get("recipe")
            .or_else(|| legacy_meta.get("recipe"))
            .filter(|v| !v.is_null())
            .cloned(),
        prompt: settings_src
            .get("prompt")
            .or_else(|| legacy_meta.get("prompt"))
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string(),
        cancel_on_job_id: settings_src
            .get("cancelOnJobId")
            .or_else(|| legacy_meta.get("cancelOnJobId"))
            .and_then(Value::as_str)
            .map(ToString::to_string),
    })
}

// ── Media Profiles (media_profile: kind = IMAGE | VIDEO | VOICE) ─────────────

pub fn list_media_profiles(conn: &Connection, kind: &str) -> Result<Vec<(String, String)>, DbError> {
    let mut stmt = conn.prepare(
        "SELECT id, payload_json FROM media_profile WHERE kind = ?1 ORDER BY updated_at ASC, id ASC",
    )?;
    let rows = stmt.query_map(params![kind], |r| {
        Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?))
    })?;
    rows.collect::<Result<Vec<_>, _>>().map_err(Into::into)
}

pub fn upsert_media_profile(
    conn: &Connection,
    id: &str,
    kind: &str,
    payload_json: &str,
) -> Result<(), DbError> {
    conn.execute(
        "INSERT INTO media_profile (id, kind, payload_json, updated_at)
         VALUES (?1, ?2, ?3, ?4)
         ON CONFLICT(id) DO UPDATE SET
            kind=excluded.kind,
            payload_json=excluded.payload_json,
            updated_at=excluded.updated_at",
        params![id, kind, payload_json, now_ms()],
    )?;
    Ok(())
}

pub fn delete_media_profile(conn: &Connection, id: &str) -> Result<(), DbError> {
    conn.execute("DELETE FROM media_profile WHERE id = ?1", params![id])?;
    Ok(())
}

pub fn delete_media_profile_of_kind(
    conn: &Connection,
    id: &str,
    kind: &str,
) -> Result<bool, DbError> {
    let n = conn.execute(
        "DELETE FROM media_profile WHERE id = ?1 AND kind = ?2",
        params![id, kind],
    )?;
    Ok(n > 0)
}

pub fn replace_media_profiles_of_kind(
    conn: &Connection,
    kind: &str,
    items: &[(String, String)],
) -> Result<(), DbError> {
    let now = now_ms();
    let tx = conn.unchecked_transaction()?;
    tx.execute("DELETE FROM media_profile WHERE kind = ?1", params![kind])?;
    for (id, payload) in items {
        tx.execute(
            "INSERT INTO media_profile (id, kind, payload_json, updated_at) VALUES (?1, ?2, ?3, ?4)",
            params![id, kind, payload, now],
        )?;
    }
    tx.commit()?;
    Ok(())
}

// ── Video Tasks (video_task) ─────────────────────────────────────────────────

pub fn list_video_tasks(conn: &Connection) -> Result<Vec<VideoTaskDto>, DbError> {
    let mut stmt = conn.prepare(
        "SELECT id, owner, prompt, profile_name, phase, detail, updated, duration_ms, width, height
         FROM video_task ORDER BY updated DESC, id ASC",
    )?;
    let rows = stmt.query_map([], |r| {
        Ok(VideoTaskDto {
            id: r.get(0)?,
            owner: r.get(1)?,
            prompt: r.get(2)?,
            profile_name: r.get(3)?,
            phase: r.get(4)?,
            detail: r.get(5)?,
            updated: r.get(6)?,
            duration_ms: r.get(7)?,
            width: r.get(8)?,
            height: r.get(9)?,
        })
    })?;
    rows.collect::<Result<Vec<_>, _>>().map_err(Into::into)
}

pub fn upsert_video_task(
    conn: &Connection,
    task: &VideoTaskDto,
    profile_id: &str,
) -> Result<(), DbError> {
    let existing_op: Option<String> = conn
        .query_row(
            "SELECT operation FROM video_task WHERE id = ?1",
            params![task.id],
            |r| r.get(0),
        )
        .optional()?;
    let operation = existing_op.unwrap_or_else(|| {
        if task.detail.trim().is_empty() {
            task.id.clone()
        } else {
            format!("{}:{}", task.detail, task.id)
        }
    });
    conn.execute(
        "INSERT INTO video_task (
            id, owner, operation, prompt, profile, profile_name, phase, updated,
            remote_id, detail, duration_ms, next_at, attempts, width, height
         ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, '', ?9, ?10, NULL, 0, ?11, ?12)
         ON CONFLICT(id) DO UPDATE SET
            phase=excluded.phase,
            detail=excluded.detail,
            updated=excluded.updated,
            duration_ms=excluded.duration_ms,
            width=excluded.width,
            height=excluded.height",
        params![
            task.id,
            task.owner,
            operation,
            task.prompt,
            profile_id,
            task.profile_name,
            task.phase,
            task.updated,
            task.detail,
            task.duration_ms,
            task.width,
            task.height,
        ],
    )?;
    Ok(())
}

pub fn delete_video_task(conn: &Connection, id: &str) -> Result<(), DbError> {
    conn.execute("DELETE FROM video_task WHERE id = ?1", params![id])?;
    Ok(())
}

/// 读取视频任务持久化的 `(profile_id, remote_id)`，供重启后恢复轮询或重试提交。
pub fn get_video_task_meta(conn: &Connection, id: &str) -> Result<Option<(String, String)>, DbError> {
    conn.query_row(
        "SELECT profile, remote_id FROM video_task WHERE id = ?1",
        params![id],
        |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)),
    )
    .optional()
    .map_err(Into::into)
}

/// 更新视频任务远端句柄、阶段、尺寸与重试进度。
#[allow(clippy::too_many_arguments)]
pub fn update_video_task_progress(
    conn: &Connection,
    id: &str,
    remote_id: Option<&str>,
    phase: &str,
    detail: &str,
    updated: i64,
    duration_ms: i64,
    width: i32,
    height: i32,
    attempts: i32,
    next_at: Option<i64>,
) -> Result<(), DbError> {
    conn.execute(
        "UPDATE video_task
         SET remote_id = COALESCE(?2, remote_id),
             phase = ?3,
             detail = ?4,
             updated = ?5,
             duration_ms = ?6,
             width = ?7,
             height = ?8,
             attempts = ?9,
             next_at = ?10
         WHERE id = ?1",
        params![
            id,
            remote_id,
            phase,
            detail,
            updated,
            duration_ms,
            width,
            height,
            attempts,
            next_at,
        ],
    )?;
    Ok(())
}

// ── Automation Round Cursors (`automation_round_cursors`) ───────────────────

/// 推进某自动化任务在指定会话的轮次游标；达到 `every` 轮时重置游标并返回 `true`。
pub fn advance_automation_round_cursor(
    conn: &Connection,
    task_id: &str,
    session_id: &str,
    turn_marker: &str,
    every: i32,
) -> Result<bool, DbError> {
    let threshold = every.max(1) as usize;
    let existing: Option<String> = conn
        .query_row(
            "SELECT claimed_users FROM automation_round_cursors WHERE task_id = ?1 AND session_id = ?2",
            params![task_id, session_id],
            |r| r.get(0),
        )
        .optional()?;
    let mut markers: Vec<String> = existing
        .as_deref()
        .and_then(|s| serde_json::from_str::<Vec<String>>(s).ok())
        .unwrap_or_default();
    if !turn_marker.is_empty() && !markers.iter().any(|m| m == turn_marker) {
        markers.push(turn_marker.to_string());
    }
    let now = now_ms();
    let triggered = markers.len() >= threshold;
    let next_json = if triggered {
        "[]".to_string()
    } else {
        serde_json::to_string(&markers).unwrap_or_else(|_| "[]".into())
    };
    conn.execute(
        "INSERT INTO automation_round_cursors (task_id, session_id, last_claimed_turn_at, claimed_users)
         VALUES (?1, ?2, ?3, ?4)
         ON CONFLICT(task_id, session_id) DO UPDATE SET
            last_claimed_turn_at=excluded.last_claimed_turn_at,
            claimed_users=excluded.claimed_users",
        params![task_id, session_id, now, next_json],
    )?;
    Ok(triggered)
}

// ── Run Terminal Persistence (`run_terminal`) ────────────────────────────────

pub fn save_run_terminal(
    conn: &Connection,
    run: &mio_model::RunViewDto,
) -> Result<(), DbError> {
    // 严格对齐 JVM KernelRunRecordWire：payload 必须携带 turn / step，确保切回 JVM 时 FileKernelStore 零崩溃。
    let mut obj = serde_json::to_value(run)
        .ok()
        .and_then(|v| v.as_object().cloned())
        .unwrap_or_default();
    obj.entry("turn".to_string())
        .or_insert_with(|| Value::Number(0.into()));
    obj.entry("step".to_string())
        .or_insert_with(|| Value::Number(0.into()));
    let payload = serde_json::to_string(&Value::Object(obj)).unwrap_or_else(|_| "{}".into());
    conn.execute(
        "INSERT INTO run_terminal (run_id, session_id, state, payload)
         VALUES (?1, ?2, ?3, ?4)
         ON CONFLICT(run_id) DO UPDATE SET
            state=excluded.state,
            payload=excluded.payload",
        params![run.run_id, run.session_id, run.state, payload],
    )?;
    Ok(())
}

pub fn get_run_terminal(
    conn: &Connection,
    run_id: &str,
) -> Result<Option<mio_model::RunViewDto>, DbError> {
    let raw: Option<String> = conn
        .query_row(
            "SELECT payload FROM run_terminal WHERE run_id = ?1",
            params![run_id],
            |r| r.get(0),
        )
        .optional()?;
    Ok(raw.and_then(|s| serde_json::from_str(&s).ok()))
}
