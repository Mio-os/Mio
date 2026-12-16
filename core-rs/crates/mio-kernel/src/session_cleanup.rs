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
use mio_model::{ChatMessagePart, PendingMessageDto, SessionSnapshotDto};
use std::collections::HashSet;
use std::fs;
use tokio::sync::oneshot;

impl AgentKernel {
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
        let all_ids = self
            .db
            .run_blocking(move |db| db.collect_descendant_sessions(&seed_ids))
            .await
            .map_err(|e| e.to_string())?;
        let deleted_set: HashSet<String> = all_ids.iter().cloned().collect();

        // 2. 先停止在飞运行、拆 Actor、清内存态与进程级子代理取消树
        for id in &all_ids {
            self.teardown_session_runtime(id).await;
        }

        // 3. 删除数据库行（含 `message` / `agent_config` / `session_permission` / 会话锚定自动化任务）
        let owned = all_ids.clone();
        self.db
            .run_blocking(move |db| db.delete_sessions(&owned))
            .await
            .map_err(|e| e.to_string())?;

        // 4. 清理全部 6 类磁盘 Sidecar（放在阻塞线程池避免拖慢异步调度器）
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

    pub(crate) async fn teardown_session_runtime(&self, session_id: &str) {
        let _ = self.stop_session(session_id).await;
        if let Some(actor) = self.sessions.lock().await.remove(session_id) {
            let _ = actor.send(SessionCommand::Shutdown).await;
        }
        self.interactions.clear_session(session_id);
        self.tool_reveal.clear_session(session_id);
        self.context_views.clear_session(session_id);
        self.goals.clear_session(session_id);
        crate::actor::remove_runs_for_session(&self.runs, session_id);
    }

    pub async fn stop_session(&self, session_id: &str) -> Option<String> {
        for child_sid in self.subagents.cancel_children(session_id) {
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
        for child_sid in self.subagents.cancel_children(session_id) {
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
