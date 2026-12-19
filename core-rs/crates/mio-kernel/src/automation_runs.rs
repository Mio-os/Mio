//! 自动化任务并发槽位跟踪、RAII 运行守卫与到期任务原子领取（自 `automation.rs` 拆出以严守单文件行数门禁）。

use crate::automation::{AutomationStore, MAX_CONCURRENT_AUTOMATIONS};
use crate::automation_schedule::compute_next_fire;
use mio_model::AutomationTask;
use uuid::Uuid;

/// 单个活跃自动化任务的占位元数据（按 `task_id` 索引，杜绝同会话多任务相互覆盖或误清）。
#[derive(Debug, Clone)]
pub(crate) struct ActiveAutomationRun {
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

impl AutomationStore {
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
        self.emit_invalidate(
            mio_model::invalidate_scopes::ACTIVE_AUTOMATIONS,
            Some(session_id.to_string()),
        );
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
            self.emit_invalidate(
                mio_model::invalidate_scopes::ACTIVE_AUTOMATIONS,
                Some(session_id.to_string()),
            );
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
}

fn normalize_active_task_key(task_id: &str, session_id: &str) -> String {
    let trimmed = task_id.trim();
    if trimmed.is_empty() {
        format!("session:{session_id}")
    } else {
        trimmed.to_string()
    }
}
