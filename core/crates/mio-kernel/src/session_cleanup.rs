//! 会话级联删除与全套 6 类磁盘 Sidecar 清理：
//! 1. `session_logs/{sid}*.jsonl`（含历史目录 `session-log/`）
//! 2. `session_logs/checkpoints/` 中归属该会话的运行检查点
//! 3. `tool_spills/{sid}/` 工具超长输出外置文件
//! 4. `subagents/{agent_id}.json` 子代理快照与取消树
//! 5. `checkpoints/index.db` 中归属该会话的工作区代码快照记录
//! 6. 无引用孤儿 `part_blobs/*.utf8` 消息分片文件
//!
//! 同时递归收集全部后代子代理会话并清理锚定在被删会话的非系统自动化任务。

use crate::actor::SessionCommand;
use crate::AgentKernel;
use futures_util::future::join_all;
use mio_model::{ChatMessagePart, PendingMessageDto, SessionSnapshotDto};
use std::collections::HashSet;
use std::fs;
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::sync::oneshot;

const SHUTDOWN_DRAIN_TIMEOUT: Duration = Duration::from_secs(3);
const SHUTDOWN_ABORT_WAIT_TIMEOUT: Duration = Duration::from_secs(1);

/// RAII 删除中会话集合守卫：确保删除任意早退或 panic 都自动回收占位，阻断删库窗口内子代理回执复活父 Actor。
struct DeletingSessionsGuard {
    deleting: Arc<Mutex<HashSet<String>>>,
    owned: Vec<String>,
}

impl DeletingSessionsGuard {
    fn acquire(deleting: Arc<Mutex<HashSet<String>>>, ids: &[String]) -> Self {
        let mut owned = Vec::with_capacity(ids.len());
        if let Ok(mut guard) = deleting.lock() {
            for id in ids {
                if guard.insert(id.clone()) {
                    owned.push(id.clone());
                }
            }
        }
        Self { deleting, owned }
    }

    fn insert(&mut self, id: &str) {
        if let Ok(mut guard) = self.deleting.lock() {
            if guard.insert(id.to_string()) {
                self.owned.push(id.to_string());
            }
        }
    }
}

impl Drop for DeletingSessionsGuard {
    fn drop(&mut self) {
        if let Ok(mut guard) = self.deleting.lock() {
            for id in &self.owned {
                guard.remove(id);
            }
        }
    }
}

async fn drain_turn_handle(mut handle: tokio::task::JoinHandle<()>, session_id: &str) {
    match tokio::time::timeout(SHUTDOWN_DRAIN_TIMEOUT, &mut handle).await {
        Ok(Ok(())) => {}
        Ok(Err(join_err)) if !join_err.is_cancelled() => {
            tracing::warn!(session_id = %session_id, error = %join_err, "删除会话等待回合任务退出时任务异常结束");
        }
        Ok(Err(_)) => {}
        Err(_) => {
            tracing::warn!(session_id = %session_id, "删除会话等待回合任务协作退出超时，强制中止任务");
            handle.abort();
            let _ = tokio::time::timeout(SHUTDOWN_ABORT_WAIT_TIMEOUT, handle).await;
        }
    }
}

impl AgentKernel {
    pub(crate) fn is_session_deleting(&self, session_id: &str) -> bool {
        self.deleting_sessions
            .lock()
            .ok()
            .is_some_and(|g| g.contains(session_id))
    }

    /// 停止并回收会话（及全部后代子代理会话）Actor 后彻底删除数据库行与全部 6 类磁盘 Sidecar。
    pub async fn delete_session_clean(&self, session_id: &str) -> Result<(), String> {
        self.delete_sessions_clean(&[session_id.to_string()]).await
    }

    pub async fn delete_sessions_clean(&self, ids: &[String]) -> Result<(), String> {
        if ids.is_empty() {
            return Ok(());
        }
        // 1. 递归收集数据库父子会话树中的全部后代会话（防止删除父会话后遗留孤儿子代理会话与在飞任务）
        let seed_ids = ids.to_vec();
        let mut all_ids = self
            .db
            .run_blocking(move |db| db.collect_descendant_sessions(&seed_ids))
            .await
            .map_err(|e| e.to_string())?;
        let mut deleted_set: HashSet<String> = all_ids.iter().cloned().collect();

        // 2. RAII 登记删除中集合，阻断子代理回执在删库空窗内通过 ensure_session_actor 复活父 Actor
        let mut deleting_guard =
            DeletingSessionsGuard::acquire(self.deleting_sessions.clone(), &all_ids);

        // 3. 递归取消全部活跃子代理树，把并发派生的子会话一并纳入同步排空清单
        let mut idx = 0;
        while idx < all_ids.len() {
            let sid = all_ids[idx].clone();
            idx += 1;
            let _ = self.subagents.cancel_one(&sid);
            for child_sid in self.subagents.cancel_subtree(&sid) {
                if deleted_set.insert(child_sid.clone()) {
                    deleting_guard.insert(&child_sid);
                    all_ids.push(child_sid);
                }
            }
        }

        // 4. 并发同步关停全部父/子会话 Actor（discard_partial=true）、有界排空所有在飞回合任务并清理进程内存态
        join_all(all_ids.iter().map(|id| self.teardown_session_runtime(id))).await;

        // 5. 删除数据库行（含 `message` / `agent_config` / `session_permission` / 会话锚定自动化任务）
        let owned = all_ids.clone();
        self.db
            .run_blocking(move |db| db.delete_sessions(&owned))
            .await
            .map_err(|e| e.to_string())?;
        // 同步回收内存中锚定于被删会话的自动化任务与执行错误，防止幽灵任务滞留调度器
        self.automations.purge_for_deleted_sessions(&deleted_set);

        // 6. 清理全部 6 类磁盘 Sidecar（放在阻塞线程池避免拖慢异步调度器）
        let trace = self.trace.clone();
        let tool_spills = self.tool_spills.clone();
        let subagents = self.subagents.clone();
        let shadow_checkpoints = self.plugin_runtime.shadow_checkpoints.clone();
        let data_dir = self.data_dir.clone();
        let db = self.db.clone();
        let all_ids_bg = all_ids.clone();
        let _ = tokio::task::spawn_blocking(move || {
            for sid in &all_ids_bg {
                // (1) session_logs/{sid}*.jsonl + legacy session-log/{sid}*.jsonl
                trace.log.delete_session(sid);
                delete_legacy_session_logs(&data_dir, sid);
                // (2) session_logs/checkpoints/
                let _ = trace.checkpoints.delete_for_session(sid);
                // (3) tool_spills/{sid}/
                tool_spills.delete_session(sid);
            }
            // (4) subagents/{agent_id}.json
            let _ = subagents.delete_for_sessions(&deleted_set);
            // (5) checkpoints/index.db
            if let Some(cp) = shadow_checkpoints {
                let _ = cp.delete_for_sessions(&all_ids_bg);
            }
            // (6) unreferenced part_blobs/
            if let Err(err) = db.prune_unreferenced_blobs() {
                tracing::warn!(error = %err, "删除会话后回收孤儿 part_blobs 失败");
            }
        })
        .await;

        for id in &all_ids {
            self.hooks
                .emit(mio_agent::HookEvent::SessionDeleted {
                    session_id: id.clone(),
                })
                .await;
        }
        Ok(())
    }

    async fn shutdown_session_actor(
        &self,
        session_id: &str,
        discard_partial: bool,
    ) -> Option<tokio::task::JoinHandle<()>> {
        let actor = self.sessions.lock().await.remove(session_id)?;
        let (reply_tx, reply_rx) = oneshot::channel();
        if actor
            .send(SessionCommand::Shutdown {
                discard_partial,
                reply: Some(reply_tx),
            })
            .await
            .is_err()
        {
            return None;
        }
        tokio::time::timeout(SHUTDOWN_DRAIN_TIMEOUT, reply_rx)
            .await
            .ok()
            .and_then(Result::ok)
            .flatten()
    }

    fn clear_session_memory_state(&self, session_id: &str) {
        self.interactions.clear_session(session_id);
        self.tool_reveal.clear_session(session_id);
        self.context_views.clear_session(session_id);
        self.goals.clear_session(session_id);
        self.subagent_stalls.unregister(session_id);
        crate::actor::remove_runs_for_session(&self.runs, session_id);
    }

    pub(crate) async fn teardown_session_runtime(&self, session_id: &str) {
        let _ = self.subagents.cancel_one(session_id);
        let mut targets = vec![session_id.to_string()];
        targets.extend(self.subagents.cancel_subtree(session_id));
        let mut handles = Vec::new();
        for sid in &targets {
            if let Some(handle) = self.shutdown_session_actor(sid, true).await {
                handles.push((sid.clone(), handle));
            }
        }
        join_all(
            handles
                .into_iter()
                .map(|(sid, handle)| async move { drain_turn_handle(handle, &sid).await }),
        )
        .await;
        // 清理归属被删会话（及级联子代理会话）的全部遗留后台受管 Shell 进程，绝不误伤其他会话。
        join_all(
            targets
                .iter()
                .map(|sid| self.processes.stop_all_for_session(sid)),
        )
        .await;
        for sid in &targets {
            self.clear_session_memory_state(sid);
        }
    }

    pub async fn stop_session(&self, session_id: &str) -> Option<String> {
        for child_sid in self.subagents.cancel_subtree(session_id) {
            if let Some(actor) = self.existing_session_actor(&child_sid).await {
                let (tx, _rx) = oneshot::channel();
                let _ = actor.send(SessionCommand::Stop { reply: tx }).await;
            }
        }
        let actor = self.existing_session_actor(session_id).await?;
        let (tx, rx) = oneshot::channel();
        let _ = actor.send(SessionCommand::Stop { reply: tx }).await;
        rx.await.ok().flatten()
    }

    pub async fn cancel_session(&self, session_id: &str) -> bool {
        for child_sid in self.subagents.cancel_subtree(session_id) {
            if let Some(actor) = self.existing_session_actor(&child_sid).await {
                let (tx, _rx) = oneshot::channel();
                let _ = actor.send(SessionCommand::Cancel { reply: tx }).await;
            }
        }
        let Some(actor) = self.existing_session_actor(session_id).await else {
            return false;
        };
        let (tx, rx) = oneshot::channel();
        let _ = actor.send(SessionCommand::Cancel { reply: tx }).await;
        rx.await.unwrap_or(false)
    }

    pub async fn cancel_run(&self, run_id: &str) -> bool {
        let session_id = self.runs.lock().ok().and_then(|r| {
            r.get(run_id)
                .filter(|v| v.state == "RUNNING")
                .map(|v| v.session_id.clone())
        });
        let Some(sid) = session_id else {
            return false;
        };
        self.cancel_session(&sid).await
    }

    pub async fn enqueue_steer(
        &self,
        session_id: &str,
        parts: Vec<ChatMessagePart>,
        source: &str,
    ) -> bool {
        let Some(actor) = self.existing_session_actor(session_id).await else {
            return false;
        };
        let (tx, rx) = oneshot::channel();
        let _ = actor
            .send(SessionCommand::EnqueueSteer {
                parts,
                source: source.to_string(),
                reply: tx,
            })
            .await;
        rx.await.unwrap_or(false)
    }

    pub async fn pending(&self, session_id: &str) -> Vec<PendingMessageDto> {
        let Some(actor) = self.existing_session_actor(session_id).await else {
            return Vec::new();
        };
        let (tx, rx) = oneshot::channel();
        let _ = actor.send(SessionCommand::PendingList { reply: tx }).await;
        rx.await.unwrap_or_default()
    }

    pub async fn promote_pending(&self, session_id: &str, pending_id: &str) -> bool {
        let Some(actor) = self.existing_session_actor(session_id).await else {
            return false;
        };
        let (tx, rx) = oneshot::channel();
        let _ = actor
            .send(SessionCommand::PromotePending {
                pending_id: pending_id.to_string(),
                reply: tx,
            })
            .await;
        rx.await.unwrap_or(false)
    }

    pub async fn remove_pending(&self, session_id: &str, pending_id: &str) -> bool {
        let Some(actor) = self.existing_session_actor(session_id).await else {
            return false;
        };
        let (tx, rx) = oneshot::channel();
        let _ = actor
            .send(SessionCommand::RemovePending {
                pending_id: pending_id.to_string(),
                reply: tx,
            })
            .await;
        rx.await.unwrap_or(false)
    }

    pub async fn take_pending(&self, session_id: &str, pending_id: &str) -> Option<Vec<ChatMessagePart>> {
        let actor = self.existing_session_actor(session_id).await?;
        let (tx, rx) = oneshot::channel();
        let _ = actor
            .send(SessionCommand::TakePending {
                pending_id: pending_id.to_string(),
                reply: tx,
            })
            .await;
        rx.await.ok().flatten()
    }

    pub(crate) async fn take_pending_item(
        &self,
        session_id: &str,
        pending_id: &str,
    ) -> Option<(Vec<ChatMessagePart>, String)> {
        let actor = self.existing_session_actor(session_id).await?;
        let (tx, rx) = oneshot::channel();
        let _ = actor
            .send(SessionCommand::TakePendingItem {
                pending_id: pending_id.to_string(),
                reply: tx,
            })
            .await;
        rx.await.ok().flatten()
    }

    pub async fn snapshot(&self, session_id: &str) -> SessionSnapshotDto {
        if let Some(actor) = self.existing_session_actor(session_id).await {
            let (tx, rx) = oneshot::channel();
            let _ = actor.send(SessionCommand::Snapshot { reply: tx }).await;
            if let Ok(snap) = rx.await {
                return snap;
            }
        }
        let permission = self.permission_state(session_id).await;
        let (approvals, questions) = self.interactions.snapshot_interactions(session_id);
        let todos = self.interactions.todos(session_id);
        SessionSnapshotDto {
            session_id: session_id.to_string(),
            running: false,
            live: None,
            goal: self.goals.get(session_id).map(|g| g.to_json()),
            approvals,
            questions,
            permission,
            pending: Vec::new(),
            todos,
            live_reply_id: None,
            live_reply_parts: None,
            live_reply_rev: 0,
        }
    }
}

fn delete_legacy_session_logs(data_dir: &std::path::Path, session_id: &str) {
    let legacy_dir = data_dir.join("session-log");
    let Ok(rd) = fs::read_dir(&legacy_dir) else {
        return;
    };
    let exact = format!("{session_id}.jsonl");
    let prefix = format!("{session_id}.");
    for entry in rd.flatten() {
        let name = entry.file_name().to_string_lossy().to_string();
        if name == exact || (name.starts_with(&prefix) && name.ends_with(".jsonl")) {
            let _ = fs::remove_file(entry.path());
        }
    }
}

#[cfg(test)]
mod tests {
    use crate::AgentKernel;
    use mio_db::MioDb;
    use mio_model::{
        AutomationAction, AutomationKind, AutomationPosition, AutomationTask, ChatSession,
        ExecutionKind, ServerEvent, SessionType,
    };

    fn test_session(id: &str) -> ChatSession {
        ChatSession {
            id: id.to_string(),
            title: id.to_string(),
            assistant_id: "a1".to_string(),
            model_id: None,
            created_at: 1,
            updated_at: 1,
            pinned: false,
            parent_session_id: None,
            origin_message_id: None,
            config: None,
            session_type: SessionType::Main,
            depth: 0,
            dispatched_by_automation: false,
        }
    }

    fn test_automation(id: &str, anchor_type: &str, anchor_id: &str) -> AutomationTask {
        AutomationTask {
            id: id.to_string(),
            title: id.to_string(),
            kind: AutomationKind::User,
            enabled: true,
            triggers: Vec::new(),
            anchor_type: anchor_type.to_string(),
            anchor_id: anchor_id.to_string(),
            execution: ExecutionKind::Child,
            model_id: String::new(),
            preset_id: String::new(),
            tool_groups: Vec::new(),
            recurring: false,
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
            prompt: "ping".to_string(),
            cancel_on_job_id: None,
        }
    }

    #[tokio::test]
    async fn delete_session_clean_purges_session_anchored_automations_from_memory_and_emits_invalidate() {
        let dir = std::env::temp_dir().join(format!(
            "mio_sess_cleanup_auto_{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        std::fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_in_memory().unwrap();
        let kernel = AgentKernel::with_data_dir(db.clone(), dir.clone());
        let mut rx = kernel.subscribe_events();

        db.upsert_session(&test_session("sess-del")).unwrap();
        db.upsert_session(&test_session("sess-keep")).unwrap();

        kernel
            .automations()
            .upsert(test_automation("auto-sess-del", "SESSION", "sess-del"))
            .unwrap();
        kernel
            .automations()
            .upsert(test_automation("auto-sess-keep", "SESSION", "sess-keep"))
            .unwrap();
        kernel
            .automations()
            .upsert(test_automation("auto-global", "GLOBAL", ""))
            .unwrap();
        kernel
            .automations()
            .record_session_error("sess-del", "boom".to_string());
        // 清空 upsert 产生的历史事件
        while rx.try_recv().is_ok() {}

        kernel.delete_session_clean("sess-del").await.unwrap();

        // 内存自动化列表与错误表均已同步剔除，无幽灵任务残留
        assert!(kernel.automations().get("auto-sess-del").is_none());
        assert!(kernel.automations().execution_error("sess-del").is_none());
        // 其他会话与全局自动化完好保留
        assert!(kernel.automations().get("auto-sess-keep").is_some());
        assert!(kernel.automations().get("auto-global").is_some());

        // 验证已发出 invalidate(automations) 通知前端刷新
        let mut saw_auto_invalidate = false;
        while let Ok(ev) = rx.try_recv() {
            if let ServerEvent::Invalidate { scope, .. } = ev {
                if scope == mio_model::invalidate_scopes::AUTOMATIONS {
                    saw_auto_invalidate = true;
                }
            }
        }
        assert!(saw_auto_invalidate, "expected invalidate(automations) after deleting anchored session");

        let _ = std::fs::remove_dir_all(&dir);
    }
}
