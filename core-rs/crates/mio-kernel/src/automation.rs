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

/// 单个活跃自动化任务的占位元数据（按 `task_id` 索引，杜绝同会话多任务相互覆盖或误清）。
#[derive(Debug, Clone)]
struct ActiveAutomationRun {
    session_id: String,
    title: String,
}

/// RAII 自动化并发占位守卫：提交对话前中途出错或提前返回时由 `Drop` 自动按 `task_id` 归还活跃槽位，
/// 仅在成功移交至会话运行后调用 `disarm()`。
pub struct AutomationRunGuard {
    store: AutomationStore,
    task_id: Option<String>,
}

impl AutomationRunGuard {
    pub fn task_id(&self) -> Option<&str> {
        self.task_id.as_deref()
    }

    pub fn rebind_session(&mut self, new_session_id: &str) {
        let Some(tid) = self.task_id.as_deref() else {
            return;
        };
        let mut changed = false;
        if let Ok(mut g) = self.store.active_runs.lock() {
            if let Some(entry) = g.get_mut(tid) {
                if entry.session_id != new_session_id {
                    entry.session_id = new_session_id.to_string();
                    changed = true;
                }
            }
        }
        if changed {
            self.store.emit_invalidate(
                mio_model::invalidate_scopes::ACTIVE_AUTOMATIONS,
                Some(new_session_id.to_string()),
            );
        }
    }

    pub fn disarm(&mut self) {
        self.task_id = None;
    }
}

impl Drop for AutomationRunGuard {
    fn drop(&mut self) {
        if let Some(tid) = self.task_id.take() {
            self.store.clear_active_run_by_task(&tid);
        }
    }
}

/// 自动化任务持久化仓库（直写 `mio.db` `automation_tasks` + `agent_config`，1:1 对齐 JVM Room）。
#[derive(Clone)]
pub struct AutomationStore {
    db: MioDb,
    tasks: Arc<Mutex<Vec<AutomationTask>>>,
    execution_errors: Arc<Mutex<HashMap<String, (String, i64)>>>,
    /// `task_id -> ActiveAutomationRun`，支撑同任务单飞互斥与全局最大并发上限，不因共享目标会话互相覆盖。
    active_runs: Arc<Mutex<HashMap<String, ActiveAutomationRun>>>,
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

    pub fn active_run_count(&self) -> usize {
        self.active_runs
            .lock()
            .expect("active runs lock poisoned")
            .len()
    }

    pub fn is_task_active(&self, task_id: &str) -> bool {
        self.active_runs
            .lock()
            .expect("active runs lock poisoned")
            .contains_key(task_id)
    }

    pub fn check_dispatch_slot(&self, task_id: &str) -> Result<(), String> {
        let g = self.active_runs.lock().expect("active runs lock poisoned");
        if g.contains_key(task_id) {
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

    /// 单锁原子占位（检查单飞互斥 + 全局并发上限 + 按 `task_id` 立即插入活跃表），彻底消除并发触发 TOCTOU 与同会话覆盖竞态。
    pub fn try_claim_slot(
        &self,
        task_id: &str,
        session_key: &str,
        title: &str,
    ) -> Result<AutomationRunGuard, String> {
        let slot_key = normalize_active_task_key(task_id, session_key);
        {
            let mut g = self.active_runs.lock().expect("active runs lock poisoned");
            if g.contains_key(&slot_key) {
                return Err(format!("自动化任务 '{task_id}' 正在运行中（单飞互斥），已跳过重叠触发。"));
            }
            if g.len() >= MAX_CONCURRENT_AUTOMATIONS {
                return Err(format!(
                    "自动化任务全局并发已达上限（{}/{MAX_CONCURRENT_AUTOMATIONS}），请等待空闲后顺延执行。",
                    g.len()
                ));
            }
            g.insert(
                slot_key.clone(),
                ActiveAutomationRun {
                    session_id: session_key.to_string(),
                    title: title.to_string(),
                },
            );
        }
        self.emit_invalidate(
            mio_model::invalidate_scopes::ACTIVE_AUTOMATIONS,
            Some(session_key.to_string()),
        );
        Ok(AutomationRunGuard {
            store: self.clone(),
            task_id: Some(slot_key),
        })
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
        let key = normalize_active_task_key(task_id, session_id);
        self.register_active_task_run(&key, session_id, title);
        AutomationRunGuard {
            store: self.clone(),
            task_id: Some(key),
        }
    }

    pub fn register_active_task_run(&self, task_id: &str, session_id: &str, title: &str) {
        let key = normalize_active_task_key(task_id, session_id);
        if let Ok(mut g) = self.active_runs.lock() {
            g.insert(
                key,
                ActiveAutomationRun {
                    session_id: session_id.to_string(),
                    title: title.to_string(),
                },
            );
        }
        self.emit_invalidate(mio_model::invalidate_scopes::ACTIVE_AUTOMATIONS, Some(session_id.to_string()));
    }

    /// 精确按 `task_id` 释放单个自动化任务槽位，绝不误伤共享同一目标会话的其他运行中/排队任务。
    pub fn clear_active_run_by_task(&self, task_id: &str) {
        let removed_sid = self
            .active_runs
            .lock()
            .ok()
            .and_then(|mut g| g.remove(task_id))
            .map(|e| e.session_id);
        if let Some(sid) = removed_sid {
            self.emit_invalidate(mio_model::invalidate_scopes::ACTIVE_AUTOMATIONS, Some(sid));
        }
    }

    /// 仅在整条会话 Actor 彻底销毁（`Shutdown`）时释放绑定在该 `session_id` 上的全部活跃自动化槽位。
    pub fn clear_active_runs_for_session(&self, session_id: &str) {
        let removed = self
            .active_runs
            .lock()
            .ok()
            .map(|mut g| {
                let before = g.len();
                g.retain(|_, v| v.session_id != session_id);
                g.len() != before
            })
            .unwrap_or(false);
        if removed {
            self.emit_invalidate(mio_model::invalidate_scopes::ACTIVE_AUTOMATIONS, Some(session_id.to_string()));
        }
    }

    pub fn clear_active_run(&self, session_id: &str) {
        self.clear_active_runs_for_session(session_id);
    }

    pub fn active_title_for(&self, session_id: &str) -> Option<String> {
        self.active_runs.lock().ok().and_then(|g| {
            g.values()
                .find(|e| e.session_id == session_id)
                .map(|e| e.title.clone())
        })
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
                    if let Err(err) = self.db.upsert_automation_task(task) {
                        tracing::warn!(task_id = %task.id, error = %err, "持久化已达上限轮次任务失败");
                    }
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
                if let Err(err) = self.db.upsert_automation_task(task) {
                    tracing::warn!(task_id = %task.id, error = %err, "持久化轮次自动化任务失败");
                }
                due.push(task.clone());
            }
        }
        due
    }

    /// 对外列出所有非系统内置（`kind != SYSTEM`）的自动化任务。
    pub fn list(&self) -> Vec<AutomationTask> {
        self.tasks
            .lock()
            .expect("automation lock poisoned")
            .iter()
            .filter(|t| t.kind != mio_model::AutomationKind::System)
            .cloned()
            .collect()
    }

    /// 内核调度专用全量列表（含系统内置任务）。
    pub(crate) fn list_all(&self) -> Vec<AutomationTask> {
        self.tasks.lock().expect("automation lock poisoned").clone()
    }

    /// 对外读取单个非系统内置任务（系统内置任务不可外部读取或修改）。
    pub fn get(&self, id: &str) -> Option<AutomationTask> {
        self.tasks
            .lock()
            .expect("automation lock poisoned")
            .iter()
            .find(|t| t.id == id && t.kind != mio_model::AutomationKind::System)
            .cloned()
    }

    pub(crate) fn get_internal(&self, id: &str) -> Option<AutomationTask> {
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

    pub fn upsert(&self, task: AutomationTask) -> Result<AutomationTask, String> {
        if task.kind == mio_model::AutomationKind::System {
            return Err("SYSTEM_PROTECTED: 系统内置自动化任务不可由外部创建或修改。".to_string());
        }
        if let Some(existing) = self.get_internal(&task.id) {
            if existing.kind == mio_model::AutomationKind::System {
                return Err("SYSTEM_PROTECTED: 系统内置自动化任务不可由外部修改。".to_string());
            }
        }
        self.upsert_internal(task)
    }

    pub(crate) fn upsert_internal(&self, mut task: AutomationTask) -> Result<AutomationTask, String> {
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
        let Some(existing) = self.get_internal(id) else {
            return Ok(false);
        };
        if existing.kind == mio_model::AutomationKind::System {
            return Err("SYSTEM_PROTECTED: 系统内置自动化任务不可复制。".to_string());
        }
        let mut task = existing;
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
        if guard[pos].kind == mio_model::AutomationKind::System {
            return Err("SYSTEM_PROTECTED: 系统内置自动化任务不可修改作用域。".to_string());
        }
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
        if guard[pos].kind == mio_model::AutomationKind::System {
            return Err("SYSTEM_PROTECTED: 系统内置自动化任务不可修改绑定覆盖。".to_string());
        }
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
            if let Err(err) = self.db.upsert_automation_task(task) {
                tracing::warn!(task_id = %id, error = %err, "持久化自动化执行结果失败");
            }
        }
    }

    pub fn record_session_error(&self, session_id: &str, error: String) {
        if let Ok(mut errs) = self.execution_errors.lock() {
            insert_bounded_error(&mut errs, session_id, error);
        }
    }

    pub fn delete(&self, id: &str) -> Result<bool, String> {
        let mut guard = self.tasks.lock().expect("automation lock poisoned");
        if guard
            .iter()
            .any(|t| t.id == id && t.kind == mio_model::AutomationKind::System)
        {
            return Err("SYSTEM_PROTECTED: 系统内置自动化任务不可删除。".to_string());
        }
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

        let active = self.active_runs.lock().expect("active runs lock poisoned");
        let mut modified_ids = Vec::new();
        for task in guard.iter_mut() {
            if !task.enabled {
                continue;
            }
            if let Some(max) = task.max_runs {
                if max > 0 && task.run_count >= max {
                    task.enabled = false;
                    task.next_fire_at = None;
                    if let Err(err) = self.db.upsert_automation_task(task) {
                        tracing::warn!(task_id = %task.id, error = %err, "持久化已达上限自动化任务失败");
                    }
                    modified_ids.push(task.id.clone());
                    continue;
                }
            }
            let Some(next) = task.next_fire_at else {
                continue;
            };
            if next <= now_ms {
                if active.contains_key(&task.id)
                    || active.len() + due.len() >= MAX_CONCURRENT_AUTOMATIONS
                {
                    continue;
                }
                let mut updated = task.clone();
                updated.last_run_at = Some(now_ms);
                updated.run_count += 1;
                let reached_limit = !updated.recurring
                    || updated.max_runs.is_some_and(|m| m > 0 && updated.run_count >= m);
                if reached_limit {
                    updated.enabled = false;
                    updated.next_fire_at = None;
                } else {
                    updated.next_fire_at = compute_next_fire(&updated, now_ms).ok().flatten();
                }
                if let Err(err) = self.db.upsert_automation_task(&updated) {
                    tracing::warn!(task_id = %updated.id, error = %err, "持久化到期自动化任务失败，跳过本次派发");
                    continue;
                }
                *task = updated.clone();
                due.push(updated);
                dirty = true;
            }
        }
        drop(active);
        if dirty || !modified_ids.is_empty() {
            drop(guard);
            self.sync_next_wakeup();
        }
        due
    }

    /// 原子领取到期自动化任务并同时预占并发运行槽（严格锁序 `tasks -> active_runs`），
    /// 彻底消除 `claim_due` 与 `trigger_automation` 之间的 TOCTOU（杜绝一次性任务被提前停用却因满槽未执行）。
    pub fn claim_due_with_guards(&self, now_ms: i64) -> Vec<(AutomationTask, AutomationRunGuard)> {
        let mut guard = self.tasks.lock().expect("automation lock poisoned");
        let mut active = self.active_runs.lock().expect("active runs lock poisoned");
        let mut claimed = Vec::new();
        let mut reserved_keys = Vec::new();
        let mut any_changed = false;

        for task in guard.iter_mut() {
            if !task.enabled {
                continue;
            }
            if let Some(max) = task.max_runs {
                if max > 0 && task.run_count >= max {
                    task.enabled = false;
                    task.next_fire_at = None;
                    if let Err(err) = self.db.upsert_automation_task(task) {
                        tracing::warn!(task_id = %task.id, error = %err, "持久化已达上限自动化任务失败");
                    }
                    any_changed = true;
                    continue;
                }
            }
            let Some(next) = task.next_fire_at else {
                continue;
            };
            if next > now_ms {
                continue;
            }
            if active.contains_key(&task.id) || active.len() >= MAX_CONCURRENT_AUTOMATIONS {
                continue;
            }
            let mut updated = task.clone();
            updated.last_run_at = Some(now_ms);
            updated.run_count += 1;
            let reached_limit = !updated.recurring
                || updated.max_runs.is_some_and(|m| m > 0 && updated.run_count >= m);
            if reached_limit {
                updated.enabled = false;
                updated.next_fire_at = None;
            } else {
                updated.next_fire_at = compute_next_fire(&updated, now_ms).ok().flatten();
            }
            if let Err(err) = self.db.upsert_automation_task(&updated) {
                tracing::warn!(task_id = %updated.id, error = %err, "持久化到期自动化任务失败，放弃占位");
                continue;
            }
            let pending_sid = format!("pending:{}:{}", updated.id, Uuid::new_v4());
            active.insert(
                updated.id.clone(),
                ActiveAutomationRun {
                    session_id: pending_sid.clone(),
                    title: updated.title.clone(),
                },
            );
            reserved_keys.push(pending_sid);
            *task = updated.clone();
            claimed.push((
                updated.clone(),
                AutomationRunGuard {
                    store: self.clone(),
                    task_id: Some(updated.id),
                },
            ));
            any_changed = true;
        }
        drop(active);
        drop(guard);
        for key in reserved_keys {
            self.emit_invalidate(
                mio_model::invalidate_scopes::ACTIVE_AUTOMATIONS,
                Some(key),
            );
        }
        if any_changed {
            self.sync_next_wakeup();
        }
        claimed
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
            if let Err(err) = self.db.upsert_automation_task(task) {
                tracing::warn!(task_id = %id, error = %err, "持久化自动化执行结果失败");
            }
        }
        if let Some(sid) = session_id {
            let mut errs = self.execution_errors.lock().expect("auto err lock poisoned");
            match error {
                Some(e) => {
                    insert_bounded_error(&mut errs, sid, e);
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
            .map(|(e, _)| e.clone())
    }
}

fn normalize_active_task_key(task_id: &str, session_id: &str) -> String {
    let trimmed = task_id.trim();
    if trimmed.is_empty() {
        format!("session:{session_id}")
    } else {
        trimmed.to_string()
    }
}

fn insert_bounded_error(
    errs: &mut HashMap<String, (String, i64)>,
    session_id: &str,
    error: String,
) {
    let now = now_epoch_ms();
    if errs.len() >= MAX_AUTOMATION_HISTORY_RECORDS && !errs.contains_key(session_id) {
        if let Some(oldest_k) = errs
            .iter()
            .min_by_key(|(_, (_, ts))| *ts)
            .map(|(k, _)| k.clone())
        {
            errs.remove(&oldest_k);
        }
    }
    errs.insert(session_id.to_string(), (error, now));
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

    #[test]
    fn cron_handles_iana_dst_spring_forward_gap_and_fall_back_ambiguity() {
        // 2026-03-08 02:00 America/New_York springs forward to 03:00 (02:30 does not exist)
        let pre_gap_utc = chrono::Utc
            .with_ymd_and_hms(2026, 3, 8, 6, 30, 0) // 01:30 EST (-05:00)
            .unwrap()
            .timestamp_millis();
        let expr_0230 = CronExpr::parse("30 2 * * *").unwrap();
        let next_after_gap = expr_0230
            .next_match_ms_in_zone(pre_gap_utc, "America/New_York")
            .expect("must skip DST gap to next day rather than returning None");
        // Next valid 02:30 is 2026-03-09 02:30 EDT (-04:00) = 2026-03-09 06:30 UTC
        let expected_next = chrono::Utc
            .with_ymd_and_hms(2026, 3, 9, 6, 30, 0)
            .unwrap()
            .timestamp_millis();
        assert_eq!(next_after_gap, expected_next);

        // 2026-11-01 01:30 America/New_York occurs twice (EDT -04:00 = 05:30 UTC, EST -05:00 = 06:30 UTC)
        let pre_fallback_utc = chrono::Utc
            .with_ymd_and_hms(2026, 11, 1, 5, 0, 0) // 01:00 EDT
            .unwrap()
            .timestamp_millis();
        let expr_0130 = CronExpr::parse("30 1 * * *").unwrap();
        let first_hit = expr_0130
            .next_match_ms_in_zone(pre_fallback_utc, "America/New_York")
            .expect("must resolve ambiguous fall-back hour");
        assert_eq!(
            first_hit,
            chrono::Utc
                .with_ymd_and_hms(2026, 11, 1, 5, 30, 0)
                .unwrap()
                .timestamp_millis()
        );
    }

    #[test]
    fn system_automations_are_hidden_and_protected_from_external_mutation() {
        let db = MioDb::open_in_memory().unwrap();
        let store = AutomationStore::open(db);
        let sys_task = AutomationTask {
            id: "sys-1".into(),
            title: "系统维护".into(),
            kind: AutomationKind::System,
            enabled: true,
            triggers: vec![AutomationTrigger::Every {
                interval_seconds: 3600,
            }],
            anchor_type: "GLOBAL".into(),
            anchor_id: String::new(),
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
            prompt: "sys".into(),
            cancel_on_job_id: None,
        };
        assert!(store.upsert(sys_task.clone()).is_err());
        store.upsert_internal(sys_task).unwrap();
        assert!(store.list().is_empty());
        assert!(store.get("sys-1").is_none());
        assert!(store.delete("sys-1").is_err());
        assert!(store.copy_task("sys-1", "clone").is_err());
    }

    #[test]
    fn claim_due_with_guards_reserves_slots_atomically_and_never_disables_one_shot_when_full() {
        let db = MioDb::open_in_memory().unwrap();
        let store = AutomationStore::open(db);
        let now = now_epoch_ms();
        let mk_oneshot = |id: &str| AutomationTask {
            id: id.into(),
            title: id.into(),
            kind: AutomationKind::User,
            enabled: true,
            triggers: vec![AutomationTrigger::After { delay_seconds: 1 }],
            anchor_type: "GLOBAL".into(),
            anchor_id: String::new(),
            execution: ExecutionKind::Child,
            model_id: String::new(),
            preset_id: String::new(),
            tool_groups: Vec::new(),
            recurring: false,
            max_runs: None,
            created_at: now - 10_000,
            updated_at: now - 10_000,
            next_fire_at: None,
            last_run_at: None,
            run_count: 0,
            consecutive_misses: 0,
            action: AutomationAction::Prompt,
            position: AutomationPosition::AfterReply,
            return_result: false,
            preset_binding_required: false,
            binding_overrides: serde_json::json!({ "fields": {} }),
            resolved_config: None,
            scope_available: true,
            recipe: None,
            prompt: "ping".into(),
            cancel_on_job_id: None,
        };
        for i in 0..5 {
            store.upsert(mk_oneshot(&format!("one-{i}"))).unwrap();
        }
        // 在未来时间一次性领取：最多只能领走 MAX_CONCURRENT_AUTOMATIONS (4) 个，第 5 个一次性任务绝不能被提前停用
        let due_at = now + 60_000;
        let guards = store.claim_due_with_guards(due_at);
        assert_eq!(guards.len(), MAX_CONCURRENT_AUTOMATIONS);
        // 已被原子预占槽位，此时立刻尝试再领或外部 try_claim_slot 必须全部受控
        assert!(store.claim_due_with_guards(due_at).is_empty());
        assert!(store.check_dispatch_slot("one-4").is_err());
        let fifth = store.get("one-4").unwrap();
        assert!(
            fifth.enabled && fifth.run_count == 0,
            "one-shot task skipped due to full slots must stay enabled with run_count=0"
        );

        // 释放全部守卫后，第 5 个一次性任务立即可被领取
        drop(guards);
        let next = store.claim_due_with_guards(due_at);
        assert_eq!(next.len(), 1);
        assert_eq!(next[0].0.id, "one-4");
    }
}
