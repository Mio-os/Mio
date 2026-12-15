pub use crate::automation_schedule::CronExpr;
use crate::automation_schedule::{
    compute_next_fire, normalize_binding_overrides, sync_overrides_to_task_fields,
    sync_task_fields_with_overrides,
};
use mio_db::MioDb;
use mio_model::{AutomationTask, AutomationTrigger};
use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};
use uuid::Uuid;

/// 全局同时运行自动化任务上限（防调度雪崩，对齐 `docs/specs/agent-limits.md`）。
pub const MAX_CONCURRENT_AUTOMATIONS: usize = 4;
/// 每任务/运行错误历史留存上限。
pub const MAX_AUTOMATION_HISTORY_RECORDS: usize = 200;

/// RAII 自动化并发占位守卫：提交对话前中途出错或提前返回时由 `Drop` 自动归还活跃槽位，
/// 仅在成功移交至会话运行后调用 `disarm()`。
pub struct AutomationRunGuard {
    store: AutomationStore,
    session_id: Option<String>,
}

impl AutomationRunGuard {
    pub fn disarm(&mut self) {
        self.session_id = None;
    }
}

impl Drop for AutomationRunGuard {
    fn drop(&mut self) {
        if let Some(sid) = self.session_id.take() {
            self.store.clear_active_run(&sid);
        }
    }
}

/// 自动化任务持久化仓库（直写 `mio.db` `automation_tasks` + `agent_config`，1:1 对齐 JVM Room）。
#[derive(Clone)]
pub struct AutomationStore {
    db: MioDb,
    tasks: Arc<Mutex<Vec<AutomationTask>>>,
    execution_errors: Arc<Mutex<HashMap<String, String>>>,
    /// `session_id -> (task_id, title)`，支撑同任务单飞互斥与全局最大并发上限。
    active_runs: Arc<Mutex<HashMap<String, (String, String)>>>,
    events_tx: Option<tokio::sync::broadcast::Sender<mio_model::ServerEvent>>,
    wakeup_scheduler: Option<Arc<dyn mio_tools::WakeupSchedulerBackend>>,
}

impl AutomationStore {
    pub fn open(db: MioDb) -> Self {
        let list = db.list_automation_tasks().unwrap_or_default();
        Self {
            db,
            tasks: Arc::new(Mutex::new(list)),
            execution_errors: Arc::new(Mutex::new(HashMap::new())),
            active_runs: Arc::new(Mutex::new(HashMap::new())),
            events_tx: None,
            wakeup_scheduler: None,
        }
    }

    pub fn with_events(
        mut self,
        events_tx: tokio::sync::broadcast::Sender<mio_model::ServerEvent>,
    ) -> Self {
        self.events_tx = Some(events_tx);
        self
    }

    pub fn with_wakeup_scheduler(
        mut self,
        scheduler: Option<Arc<dyn mio_tools::WakeupSchedulerBackend>>,
    ) -> Self {
        self.wakeup_scheduler = scheduler;
        self.sync_next_wakeup();
        self
    }

    pub fn sync_next_wakeup(&self) {
        let Some(ref sched) = self.wakeup_scheduler else {
            return;
        };
        let earliest = self
            .tasks
            .lock()
            .ok()
            .and_then(|g| g.iter().filter(|t| t.enabled).filter_map(|t| t.next_fire_at).min());
        sched.schedule_wakeup(earliest);
    }

    fn emit_invalidate(&self, scope: &str, id: Option<String>) {
        if let Some(tx) = &self.events_tx {
            let _ = tx.send(mio_model::ServerEvent::Invalidate {
                scope: scope.to_string(),
                id,
                reply_id: None,
                message: None,
                versions: None,
            });
        }
    }

    pub fn check_dispatch_slot(&self, task_id: &str) -> Result<(), String> {
        let g = self.active_runs.lock().expect("active runs lock poisoned");
        if g.values().any(|(tid, _)| tid == task_id) {
            return Err(format!("自动化任务 '{task_id}' 正在运行中（单飞互斥），已跳过重叠触发。"));
        }
        if g.len() >= MAX_CONCURRENT_AUTOMATIONS {
            return Err(format!(
                "自动化任务全局并发已达上限（{}/{MAX_CONCURRENT_AUTOMATIONS}），请等待空闲后顺延执行。",
                g.len()
            ));
        }
        Ok(())
    }

    pub fn register_active_run(&self, session_id: &str, title: &str) {
        self.register_active_task_run("", session_id, title);
    }

    pub fn register_active_task_run_guarded(
        &self,
        task_id: &str,
        session_id: &str,
        title: &str,
    ) -> AutomationRunGuard {
        self.register_active_task_run(task_id, session_id, title);
        AutomationRunGuard {
            store: self.clone(),
            session_id: Some(session_id.to_string()),
        }
    }

    pub fn register_active_task_run(&self, task_id: &str, session_id: &str, title: &str) {
        if let Ok(mut g) = self.active_runs.lock() {
            g.insert(session_id.to_string(), (task_id.to_string(), title.to_string()));
        }
        self.emit_invalidate(mio_model::invalidate_scopes::ACTIVE_AUTOMATIONS, Some(session_id.to_string()));
    }

    pub fn clear_active_run(&self, session_id: &str) {
        let removed = self.active_runs.lock().ok().and_then(|mut g| g.remove(session_id)).is_some();
        if removed {
            self.emit_invalidate(mio_model::invalidate_scopes::ACTIVE_AUTOMATIONS, Some(session_id.to_string()));
        }
    }

    pub fn active_title_for(&self, session_id: &str) -> Option<String> {
        self.active_runs.lock().ok().and_then(|g| g.get(session_id).map(|(_, t)| t.clone()))
    }

    /// 会话完成一轮对话后推进所有匹配的 `Rounds` 触发器游标，返回本轮到期应触发的任务列表。
    pub fn on_session_turn_completed(
        &self,
        session_id: &str,
        turn_marker: &str,
    ) -> Vec<AutomationTask> {
        let now = now_epoch_ms();
        let mut guard = self.tasks.lock().expect("automation lock poisoned");
        let mut due = Vec::new();
        for task in guard.iter_mut() {
            if !task.enabled {
                continue;
            }
            if let Some(max) = task.max_runs {
                if max > 0 && task.run_count >= max {
                    task.enabled = false;
                    let _ = self.db.upsert_automation_task(task);
                    continue;
                }
            }
            let scope_matches = if task.anchor_type.eq_ignore_ascii_case("SESSION") {
                task.anchor_id == session_id
            } else {
                true
            };
            if !scope_matches {
                continue;
            }
            let min_every = task
                .triggers
                .iter()
                .filter_map(|tr| match tr {
                    AutomationTrigger::Rounds { every_n_turns } => Some((*every_n_turns).max(1)),
                    _ => None,
                })
                .min();
            let Some(every) = min_every else {
                continue;
            };
            if self
                .db
                .advance_automation_round_cursor(&task.id, session_id, turn_marker, every)
                .unwrap_or(false)
            {
                task.last_run_at = Some(now);
                task.run_count += 1;
                if !task.recurring
                    || task.max_runs.is_some_and(|m| m > 0 && task.run_count >= m)
                {
                    task.enabled = false;
                }
                let _ = self.db.upsert_automation_task(task);
                due.push(task.clone());
            }
        }
        due
    }

    pub fn list(&self) -> Vec<AutomationTask> {
        self.tasks.lock().expect("automation lock poisoned").clone()
    }

    pub fn get(&self, id: &str) -> Option<AutomationTask> {
        self.tasks
            .lock()
            .expect("automation lock poisoned")
            .iter()
            .find(|t| t.id == id)
            .cloned()
    }

    pub fn create_with_bindings(
        &self,
        mut task: AutomationTask,
        overrides: serde_json::Value,
    ) -> Result<(&'static str, String), String> {
        if task.id.trim().is_empty() {
            task.id = Uuid::new_v4().to_string();
        }
        let normalized_ov = normalize_binding_overrides(&overrides);
        let ov_non_empty = normalized_ov
            .get("fields")
            .and_then(|v| v.as_object())
            .is_some_and(|m| !m.is_empty());
        if ov_non_empty {
            task.binding_overrides = normalized_ov;
        } else {
            task.binding_overrides = normalize_binding_overrides(&task.binding_overrides);
        }
        let saved = self.upsert(task)?;
        Ok(("CREATED", saved.id))
    }

    pub fn upsert(&self, mut task: AutomationTask) -> Result<AutomationTask, String> {
        let now = now_epoch_ms();
        if task.created_at == 0 {
            task.created_at = now;
        }
        if !task.anchor_type.eq_ignore_ascii_case("SESSION") {
            task.anchor_id.clear();
        }
        task.binding_overrides = normalize_binding_overrides(&task.binding_overrides);
        sync_task_fields_with_overrides(&mut task);
        task.updated_at = now;
        task.next_fire_at = compute_next_fire(&task, now)?;

        self.db
            .upsert_automation_task(&task)
            .map_err(|e| e.to_string())?;
        let mut guard = self.tasks.lock().expect("automation lock poisoned");
        if let Some(existing) = guard.iter_mut().find(|t| t.id == task.id) {
            *existing = task.clone();
        } else {
            guard.push(task.clone());
        }
        drop(guard);
        self.sync_next_wakeup();
        self.emit_invalidate(mio_model::invalidate_scopes::AUTOMATIONS, Some(task.id.clone()));
        Ok(task)
    }

    pub fn copy_task(&self, id: &str, new_title: &str) -> Result<bool, String> {
        let Some(mut task) = self.get(id) else {
            return Ok(false);
        };
        let now = now_epoch_ms();
        task.id = Uuid::new_v4().to_string();
        task.kind = mio_model::AutomationKind::User;
        task.title = if new_title.trim().is_empty() {
            format!("{}（副本）", task.title)
        } else {
            new_title.trim().to_string()
        };
        task.created_at = now;
        task.updated_at = now;
        task.enabled = false;
        task.next_fire_at = None;
        task.last_run_at = None;
        task.run_count = 0;
        task.consecutive_misses = 0;
        self.upsert(task)?;
        Ok(true)
    }

    pub fn set_scope(&self, id: &str, anchor_type: &str, anchor_id: &str) -> Result<&'static str, String> {
        let mut guard = self.tasks.lock().expect("automation lock poisoned");
        let Some(pos) = guard.iter().position(|t| t.id == id) else {
            return Ok("MISSING_TASK");
        };
        let mut updated = guard[pos].clone();
        updated.anchor_type = anchor_type.to_string();
        updated.anchor_id = if anchor_type.eq_ignore_ascii_case("SESSION") {
            anchor_id.to_string()
        } else {
            String::new()
        };
        updated.updated_at = now_epoch_ms();
        self.db
            .upsert_automation_task(&updated)
            .map_err(|e| e.to_string())?;
        guard[pos] = updated;
        Ok("APPLIED")
    }

    pub fn patch_binding_field(
        &self,
        id: &str,
        field_name: &str,
        values: Option<serde_json::Value>,
    ) -> Result<bool, String> {
        let key = field_name.trim();
        if key.is_empty() {
            return Err("INVALID_BINDING: fieldName 不能为空".to_string());
        }
        let mut guard = self.tasks.lock().expect("automation lock poisoned");
        let Some(pos) = guard.iter().position(|t| t.id == id) else {
            return Ok(false);
        };
        let mut updated = guard[pos].clone();
        updated.binding_overrides = normalize_binding_overrides(&updated.binding_overrides);
        let fields = updated
            .binding_overrides
            .as_object_mut()
            .and_then(|root| root.get_mut("fields"))
            .and_then(serde_json::Value::as_object_mut)
            .unwrap();
        match values {
            Some(v) => {
                // JVM 传 `values: SessionConfig?` 对象（含 fieldName 键）或直接传标量值；
                // 若传入 JSON 对象但缺少对应 `fieldName` 键则拒绝，防止整包误写进单字段。
                let extracted = if let Some(map) = v.as_object() {
                    map.get(key).cloned().ok_or_else(|| {
                        format!("INVALID_BINDING: values 对象缺少字段 '{key}'")
                    })?
                } else {
                    v
                };
                fields.insert(key.to_string(), extracted);
            }
            None => {
                fields.remove(key);
            }
        }
        sync_overrides_to_task_fields(&mut updated, key);
        updated.updated_at = now_epoch_ms();
        self.db
            .upsert_automation_task(&updated)
            .map_err(|e| e.to_string())?;
        guard[pos] = updated;
        Ok(true)
    }

    pub fn increment_manual_run(&self, id: &str) {
        let now = now_epoch_ms();
        let mut guard = self.tasks.lock().expect("automation lock poisoned");
        if let Some(task) = guard.iter_mut().find(|t| t.id == id) {
            task.last_run_at = Some(now);
            task.run_count += 1;
            if task.max_runs.is_some_and(|m| m > 0 && task.run_count >= m) {
                task.enabled = false;
                task.next_fire_at = None;
            }
            let _ = self.db.upsert_automation_task(task);
        }
    }

    pub fn record_session_error(&self, session_id: &str, error: String) {
        if let Ok(mut errs) = self.execution_errors.lock() {
            if errs.len() >= MAX_AUTOMATION_HISTORY_RECORDS && !errs.contains_key(session_id) {
                if let Some(old_k) = errs.keys().next().cloned() {
                    errs.remove(&old_k);
                }
            }
            errs.insert(session_id.to_string(), error);
        }
    }

    pub fn delete(&self, id: &str) -> Result<bool, String> {
        let mut guard = self.tasks.lock().expect("automation lock poisoned");
        let before = guard.len();
        guard.retain(|t| t.id != id);
        if guard.len() != before {
            self.db
                .delete_automation_task(id)
                .map_err(|e| e.to_string())?;
            drop(guard);
            self.sync_next_wakeup();
            self.emit_invalidate(mio_model::invalidate_scopes::AUTOMATIONS, Some(id.to_string()));
            return Ok(true);
        }
        Ok(false)
    }

    pub fn claim_due(&self, now_ms: i64) -> Vec<AutomationTask> {
        let mut guard = self.tasks.lock().expect("automation lock poisoned");
        let mut due = Vec::new();
        let mut dirty = false;

        let active_snapshot: Vec<String> = self
            .active_runs
            .lock()
            .map(|g| g.values().map(|(tid, _)| tid.clone()).collect())
            .unwrap_or_default();
        let active_total = active_snapshot.len();
        for task in guard.iter_mut() {
            if !task.enabled {
                continue;
            }
            if let Some(max) = task.max_runs {
                if max > 0 && task.run_count >= max {
                    task.enabled = false;
                    task.next_fire_at = None;
                    dirty = true;
                    continue;
                }
            }
            let Some(next) = task.next_fire_at else {
                continue;
            };
            if next <= now_ms {
                if active_snapshot.iter().any(|tid| tid == &task.id)
                    || active_total + due.len() >= MAX_CONCURRENT_AUTOMATIONS
                {
                    continue;
                }
                task.last_run_at = Some(now_ms);
                task.run_count += 1;
                let reached_limit = !task.recurring
                    || task.max_runs.is_some_and(|m| m > 0 && task.run_count >= m);
                if reached_limit {
                    task.enabled = false;
                    task.next_fire_at = None;
                } else {
                    task.next_fire_at = compute_next_fire(task, now_ms).ok().flatten();
                }
                due.push(task.clone());
                dirty = true;
            }
        }
        if dirty {
            for t in guard.iter() {
                let _ = self.db.upsert_automation_task(t);
            }
            drop(guard);
            self.sync_next_wakeup();
        }
        due
    }

    pub fn record_outcome(&self, id: &str, session_id: Option<&str>, error: Option<String>) {
        let mut guard = self.tasks.lock().expect("automation lock poisoned");
        if let Some(task) = guard.iter_mut().find(|t| t.id == id) {
            task.last_run_at = Some(now_epoch_ms());
            if error.is_some() {
                task.consecutive_misses += 1;
            } else {
                task.consecutive_misses = 0;
            }
            let _ = self.db.upsert_automation_task(task);
        }
        if let Some(sid) = session_id {
            let mut errs = self.execution_errors.lock().expect("auto err lock poisoned");
            match error {
                Some(e) => {
                    errs.insert(sid.to_string(), e);
                }
                None => {
                    errs.remove(sid);
                }
            }
        }
        drop(guard);
        self.emit_invalidate(
            mio_model::invalidate_scopes::AUTOMATION_DELIVERIES,
            Some(id.to_string()),
        );
        self.emit_invalidate(
            mio_model::invalidate_scopes::AUTOMATIONS,
            Some(id.to_string()),
        );
    }

    pub fn execution_error(&self, session_id: &str) -> Option<String> {
        self.execution_errors
            .lock()
            .expect("auto err lock poisoned")
            .get(session_id)
            .cloned()
    }
}

fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

#[cfg(test)]
mod tests {
    use super::*;
    use chrono::TimeZone;
    use mio_model::{AutomationAction, AutomationKind, AutomationPosition, ExecutionKind};

    #[test]
    fn cron_respects_timezone_offset() {
        // 2026-06-01 00:00:00 UTC -> 08:00 Asia/Shanghai
        let base_ms = chrono::Utc
            .with_ymd_and_hms(2026, 6, 1, 0, 0, 0)
            .unwrap()
            .timestamp_millis();
        let expr = CronExpr::parse("0 9 * * *").unwrap();
        let utc_next = expr.next_match_ms_in_zone(base_ms, "UTC").unwrap();
        let sh_next = expr
            .next_match_ms_in_zone(base_ms, "Asia/Shanghai")
            .unwrap();
        // 09:00 Asia/Shanghai is 01:00 UTC (8 hours earlier than 09:00 UTC)
        assert_eq!(utc_next - sh_next, 8 * 3600 * 1000);
    }

    #[test]
    fn rounds_trigger_advances_cursor_and_fires_every_n_turns() {
        let db = MioDb::open_in_memory().unwrap();
        db.upsert_session(&mio_model::ChatSession {
            id: "sess-r1".into(),
            title: "t".into(),
            assistant_id: String::new(),
            model_id: None,
            created_at: 1,
            updated_at: 1,
            pinned: false,
            parent_session_id: None,
            origin_message_id: None,
            config: None,
            session_type: mio_model::SessionType::Main,
            depth: 0,
            dispatched_by_automation: false,
        })
        .unwrap();
        let store = AutomationStore::open(db);
        store
            .upsert(AutomationTask {
                id: "auto-r1".into(),
                title: "每2轮总结".into(),
                kind: AutomationKind::User,
                enabled: true,
                triggers: vec![AutomationTrigger::Rounds { every_n_turns: 2 }],
                anchor_type: "SESSION".into(),
                anchor_id: "sess-r1".into(),
                execution: ExecutionKind::Child,
                model_id: String::new(),
                preset_id: String::new(),
                tool_groups: Vec::new(),
                recurring: true,
                max_runs: None,
                created_at: 1,
                updated_at: 1,
                next_fire_at: None,
                last_run_at: None,
                run_count: 0,
                consecutive_misses: 0,
                action: AutomationAction::Prompt,
                position: AutomationPosition::AfterReply,
                return_result: false,
                preset_binding_required: false,
                binding_overrides: serde_json::json!({"fields": {}}),
                resolved_config: None,
                scope_available: true,
                recipe: None,
                prompt: "总结一下".into(),
                cancel_on_job_id: None,
            })
            .unwrap();

        assert!(store.on_session_turn_completed("sess-r1", "run-1").is_empty());
        let due = store.on_session_turn_completed("sess-r1", "run-2");
        assert_eq!(due.len(), 1);
        assert_eq!(due[0].id, "auto-r1");
        assert!(store.on_session_turn_completed("sess-r1", "run-3").is_empty());
    }

    #[test]
    fn enforces_single_flight_and_global_max_4_concurrent_automations() {
        let db = MioDb::open_in_memory().unwrap();
        let store = AutomationStore::open(db);
        assert!(store.check_dispatch_slot("t1").is_ok());
        store.register_active_task_run("t1", "s1", "Task 1");
        // 同任务单飞互斥
        assert!(store.check_dispatch_slot("t1").is_err());
        // 占满全局 4 个并发槽
        store.register_active_task_run("t2", "s2", "Task 2");
        store.register_active_task_run("t3", "s3", "Task 3");
        store.register_active_task_run("t4", "s4", "Task 4");
        assert!(store.check_dispatch_slot("t5").is_err());
        store.clear_active_run("s1");
        assert!(store.check_dispatch_slot("t1").is_ok());
        assert!(store.check_dispatch_slot("t5").is_ok());
    }

    #[test]
    fn run_guard_auto_clears_on_early_drop_and_persists_after_disarm() {
        let db = MioDb::open_in_memory().unwrap();
        let store = AutomationStore::open(db);

        {
            let _guard = store.register_active_task_run_guarded("t1", "s-early", "auto 1");
            assert!(store.check_dispatch_slot("t1").is_err());
        }
        assert!(store.check_dispatch_slot("t1").is_ok(), "early drop must free active slot");

        {
            let mut guard = store.register_active_task_run_guarded("t2", "s-ok", "auto 2");
            guard.disarm();
        }
        assert!(store.check_dispatch_slot("t2").is_err(), "disarmed guard must keep slot active");
        store.clear_active_run("s-ok");
        assert!(store.check_dispatch_slot("t2").is_ok());
    }
}
