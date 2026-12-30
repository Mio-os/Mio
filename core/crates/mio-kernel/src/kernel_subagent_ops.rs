//! `AgentKernel` 子代理派发、权限收窄、失败回滚与后台结算监视器。

use crate::runner::now_epoch_ms;
use crate::subagent::MAX_SUBAGENT_DEPTH;
use crate::AgentKernel;
use mio_agent::HookEvent;
use mio_model::{
    flow_modules, flow_phase, flow_ports, invalidate_scopes, ChatMessagePart, ChatRole,
    ChatSession, ServerEvent, SessionPermission, SessionType, SubagentDispatchDto,
    SubagentSnapshot, SubagentStatus,
};
use mio_session::FlowMeta;
use tokio::sync::{broadcast, oneshot};
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

/// RAII 子代理卡顿巡检登记守卫：保证任意取消/早退/Panic 均自动 `unregister`。
struct StallRegistrationGuard {
    stalls: crate::subagent_stall::SubagentStallMonitor,
    child_session_id: Option<String>,
}

impl StallRegistrationGuard {
    fn register(
        stalls: crate::subagent_stall::SubagentStallMonitor,
        child_session_id: String,
        parent_session_id: String,
        agent_id: String,
        title: String,
        now_ms: i64,
    ) -> Self {
        stalls.register(
            child_session_id.clone(),
            parent_session_id,
            agent_id,
            title,
            now_ms,
        );
        Self {
            stalls,
            child_session_id: Some(child_session_id),
        }
    }

    fn unregister_now(&mut self) {
        if let Some(cid) = self.child_session_id.take() {
            self.stalls.unregister(&cid);
        }
    }
}

impl Drop for StallRegistrationGuard {
    fn drop(&mut self) {
        self.unregister_now();
    }
}

/// 同步等待子代理回执时的取消守卫：若父工具 Future 被取消/超时丢弃，立即取消子代理触发后台监视器收尾。
struct CancelTokenOnDrop(Option<CancellationToken>);

impl CancelTokenOnDrop {
    fn disarm(&mut self) {
        self.0 = None;
    }
}

impl Drop for CancelTokenOnDrop {
    fn drop(&mut self) {
        if let Some(tok) = self.0.take() {
            tok.cancel();
        }
    }
}

impl AgentKernel {
    /// 派发隔离子代理会话（支持 `require_result` 同步等待回执，供 REST 与直接调用方使用）。
    pub async fn dispatch_subagent(
        &self,
        req: SubagentDispatchDto,
    ) -> Result<SubagentSnapshot, String> {
        self.dispatch_subagent_inner(req, false).await
    }

    /// 异步扇出派发隔离子代理（供 `agent_run` 工具调用，立即返回子代理快照并在完成时向父会话投递回执）。
    pub async fn dispatch_subagent_async(
        &self,
        req: SubagentDispatchDto,
    ) -> Result<SubagentSnapshot, String> {
        self.dispatch_subagent_inner(req, true).await
    }

    /// 向父会话投递子代理结算回执（同时唤醒 `AgentLoop` 扇出屏障或在父空闲时拉起续跑）；
    /// 投递前核验父会话仍在数据库存活且未处于删除流程，杜绝已删父会话复活幽灵 `SessionActor`。
    pub async fn deliver_subagent_receipt(
        &self,
        parent_session_id: &str,
        receipt_id: String,
        content: String,
    ) {
        self.deliver_subagent_receipt_with_lease(parent_session_id, receipt_id, content, None)
            .await;
    }

    pub(crate) async fn deliver_subagent_receipt_with_lease(
        &self,
        parent_session_id: &str,
        receipt_id: String,
        content: String,
        keepalive_lease: Option<crate::keepalive_tracker::BackgroundJobKeepAliveLease>,
    ) {
        if self.is_session_deleting(parent_session_id) {
            return;
        }
        let pid = parent_session_id.to_string();
        let exists = self
            .db
            .run_blocking(move |d| Ok(d.get_session(&pid)?.is_some()))
            .await
            .unwrap_or(false);
        if !exists {
            return;
        }
        let Some(actor) = self.ensure_live_session_actor(parent_session_id).await else {
            return;
        };
        let _ = actor
            .send(crate::actor::SessionCommand::DeliverReceipt {
                receipt_id,
                parts: vec![ChatMessagePart::Text { content }],
                source: mio_model::message_source::SUBAGENT.to_string(),
                keepalive_lease,
            })
            .await;
    }

    async fn resolve_root_session_id(&self, start_session_id: &str) -> String {
        let start = start_session_id.to_string();
        self.db
            .run_blocking(move |d| {
                let mut cur = start;
                for _ in 0..8 {
                    match d.get_session(&cur)? {
                        Some(s) => match s.parent_session_id {
                            Some(p) if !p.trim().is_empty() && p != cur => cur = p,
                            _ => break,
                        },
                        None => break,
                    }
                }
                Ok(cur)
            })
            .await
            .unwrap_or_else(|_| start_session_id.to_string())
    }

    async fn dispatch_subagent_inner(
        &self,
        req: SubagentDispatchDto,
        async_receipt_fanout: bool,
    ) -> Result<SubagentSnapshot, String> {
        let requested_perm =
            crate::agent_tools::parse_permission_mode_strict(req.permission_mode.as_deref())?;
        let validated_isolation =
            crate::agent_tools::parse_isolation_strict(req.isolation.as_deref())?;

        let parent_id = req.parent_session_id.clone();
        let parent_opt = self
            .db
            .run_blocking(move |d| d.get_session(&parent_id))
            .await
            .map_err(|e| e.to_string())?;
        let parent_depth = parent_opt.as_ref().map(|s| s.depth).unwrap_or(0);
        if parent_depth >= MAX_SUBAGENT_DEPTH {
            return Err(format!("子代理嵌套深度超过上限（{MAX_SUBAGENT_DEPTH}）。"));
        }
        let root_session_id = self.resolve_root_session_id(&req.parent_session_id).await;

        let model_id = req
            .model_id
            .clone()
            .filter(|s| !s.trim().is_empty())
            .or_else(|| parent_opt.as_ref().and_then(|s| s.model_id.clone()));
        let assistant_id = parent_opt
            .as_ref()
            .map(|s| s.assistant_id.clone())
            .unwrap_or_default();
        let now = now_epoch_ms();
        let child_id = Uuid::new_v4().to_string();
        let agent_id = Uuid::new_v4().to_string();
        let clean_title = if req.title.trim().is_empty() {
            "子代理任务".to_string()
        } else {
            req.title.trim().to_string()
        };

        // 严格单锁原子占位（在建 Worktree 与写库之前执行，同时守住单父 12 与整树 24 并发上限，消除 TOCTOU）
        let cancel = CancellationToken::new();
        let (snap, mut slot_guard) = self.subagents.try_register_running_guarded(
            agent_id.clone(),
            req.parent_session_id.clone(),
            root_session_id,
            child_id.clone(),
            clean_title.clone(),
            req.require_result,
            cancel.clone(),
        )?;

        let (worktree_lease, config) = match crate::agent_tools::prepare_subagent_worktree(
            self,
            validated_isolation,
            parent_opt.as_ref().and_then(|s| s.config.as_ref()),
            &agent_id,
        )
        .await
        {
            Ok(v) => v,
            Err(e) => {
                slot_guard.set_failure_reason(e.clone());
                return Err(e);
            }
        };
        let mut worktree_guard =
            worktree_lease.map(|lease| mio_tools::WorktreeGuard::new(lease, true));

        let child_session = ChatSession {
            id: child_id.clone(),
            title: clean_title,
            assistant_id,
            model_id,
            created_at: now,
            updated_at: now,
            pinned: false,
            parent_session_id: Some(req.parent_session_id.clone()),
            origin_message_id: None,
            config,
            session_type: SessionType::Subagent,
            depth: parent_depth + 1,
            dispatched_by_automation: false,
        };
        let to_save = child_session.clone();
        if let Err(e) = self
            .db
            .run_blocking(move |d| d.upsert_session(&to_save))
            .await
        {
            let raw_lease = worktree_guard
                .as_mut()
                .and_then(mio_tools::WorktreeGuard::disarm);
            let _ = crate::agent_tools::finalize_subagent_worktree(raw_lease, None).await;
            slot_guard.set_failure_reason(e.to_string());
            return Err(e.to_string());
        }

        // 严格继承父会话权限并支持 permission_mode 只收不放，避免父 FULL 派子代理落回 GUARDED 导致审批死锁
        let parent_perm = self.permission_state(&req.parent_session_id).await.mode;
        let child_perm = narrow_permission(parent_perm, requested_perm);
        self.interactions
            .set_permission_direct(&child_id, child_perm);
        let cid_perm = child_id.clone();
        let _ = self
            .db
            .run_blocking(move |d| d.set_session_permission(&cid_perm, child_perm, None))
            .await;

        let _ = self.events_tx.send(ServerEvent::Invalidate {
            scope: invalidate_scopes::SESSIONS.to_string(),
            id: Some(child_id.clone()),
            reply_id: None,
            message: None,
            versions: None,
        });
        let _ = self.events_tx.send(ServerEvent::Invalidate {
            scope: invalidate_scopes::BACKGROUND_JOBS.to_string(),
            id: Some(req.parent_session_id.clone()),
            reply_id: None,
            message: None,
            versions: None,
        });

        let subagent_port = format!("subagent.{agent_id}");
        let subagent_title = child_session.title.clone();
        let subagent_flow = self.trace.flow.begin_meta(
            flow_modules::TOOLS,
            flow_modules::SUBAGENT,
            format!("委派子代理 · {subagent_title}"),
            FlowMeta {
                session_id: Some(&req.parent_session_id),
                run_id: Some(&agent_id),
                from_port: Some(flow_ports::TOOLS_EXEC),
                to_port: Some(&subagent_port),
                sub_target: Some(&subagent_port),
                detail: Some(&subagent_title),
                ..FlowMeta::default()
            },
        );

        let mut events_rx = self.events_tx.subscribe();
        let actor = self.ensure_session_actor(&child_id).await;
        let (reply_tx, reply_rx) = tokio::sync::oneshot::channel();
        let send_res = actor
            .send(crate::actor::SessionCommand::Send {
                parts: vec![ChatMessagePart::Text {
                    content: req.prompt,
                }],
                source: "subagent".to_string(),
                request_id: None,
                max_steps: req.max_steps,
                turn_config_override: None,
                automation_task_id: None,
                initiated_by_plugin_id: None,
                reply: reply_tx,
            })
            .await
            .map_err(|_| "子代理会话 Actor 不可用".to_string());
        let submit_res = match send_res {
            Ok(()) => match reply_rx.await {
                Ok(Ok(_)) => Ok(()),
                Ok(Err(e)) => Err(e),
                Err(_) => Err("子代理会话调度通道已关闭".to_string()),
            },
            Err(e) => Err(e),
        };
        if let Err(err) = submit_res {
            slot_guard.set_failure_reason(err.clone());
            drop(slot_guard);
            self.rollback_failed_subagent_dispatch(
                &agent_id,
                &req.parent_session_id,
                &child_id,
                &subagent_title,
                subagent_flow,
                worktree_guard,
                &err,
            )
            .await;
            return Err(err);
        }

        // 零 await 间隙：保持 slot_guard / worktree_guard / stall_guard 全程武装，
        // 统一移交给独立 tokio::spawn 后台监视器，杜绝任意取消/超时路径泄漏槽位、Worktree 或卡顿记录。
        let mut stall_guard = StallRegistrationGuard::register(
            self.subagent_stalls.clone(),
            child_id.clone(),
            req.parent_session_id.clone(),
            agent_id.clone(),
            subagent_title.clone(),
            now_epoch_ms(),
        );
        let (done_tx, done_rx) = oneshot::channel::<()>();

        let kernel_bg = self.clone();
        let parent_bg = req.parent_session_id.clone();
        let agent_bg = agent_id.clone();
        let child_bg = child_id.clone();
        let cancel_bg = cancel.clone();
        let port_bg = subagent_port.clone();
        let title_bg = subagent_title.clone();

        let monitor = async move {
            let mut slot_guard = slot_guard;
            let mut worktree_guard = worktree_guard;
            if !cancel_bg.is_cancelled() {
                kernel_bg
                    .hooks
                    .emit(HookEvent::SubagentStart {
                        parent_session_id: parent_bg.clone(),
                        child_session_id: child_bg.clone(),
                        agent_id: agent_bg.clone(),
                    })
                    .await;
            }
            let terminal_kind = tokio::select! {
                biased;
                _ = cancel_bg.cancelled() => {
                    let _ = kernel_bg.stop_session(&child_bg).await;
                    mio_model::terminal_kind::CANCELLED.to_string()
                }
                kind = async {
                    loop {
                        match events_rx.recv().await {
                            Ok(ServerEvent::Terminal { session_id, kind, .. }) if session_id == child_bg => {
                                break kind;
                            }
                            Ok(_) => {}
                            Err(broadcast::error::RecvError::Lagged(_)) => {
                                if !kernel_bg.is_session_running(&child_bg).await {
                                    break resolve_lagged_terminal_kind(&kernel_bg, &child_bg);
                                }
                            }
                            Err(broadcast::error::RecvError::Closed) => break mio_model::terminal_kind::FAILED.to_string(),
                        }
                    }
                } => kind,
            };

            let parent_alive = !kernel_bg.is_session_deleting(&parent_bg)
                && kernel_bg
                    .db
                    .run_blocking({
                        let pid = parent_bg.clone();
                        move |d| Ok(d.get_session(&pid)?.is_some())
                    })
                    .await
                    .unwrap_or(false);
            if !parent_alive {
                let raw_lease = worktree_guard
                    .as_mut()
                    .and_then(mio_tools::WorktreeGuard::disarm);
                let _ = crate::agent_tools::finalize_subagent_worktree(raw_lease, None).await;
                stall_guard.unregister_now();
                kernel_bg
                    .subagents
                    .mark_terminal(&agent_bg, SubagentStatus::Aborted, None);
                slot_guard.disarm();
                let _ = done_tx.send(());
                return;
            }

            kernel_bg
                .hooks
                .emit(HookEvent::SubagentEnd {
                    parent_session_id: parent_bg.clone(),
                    child_session_id: child_bg.clone(),
                    agent_id: agent_bg.clone(),
                    status: terminal_kind.clone(),
                })
                .await;
            let summary = {
                let cid = child_bg.clone();
                kernel_bg
                    .db
                    .run_blocking(move |d| d.get_timeline(&cid))
                    .await
                    .ok()
                    .and_then(|tl| {
                        tl.messages
                            .into_iter()
                            .rev()
                            .find(|m| m.role == ChatRole::Assistant)
                            .map(|m| {
                                m.parts
                                    .into_iter()
                                    .filter_map(|p| match p {
                                        ChatMessagePart::Text { content } => Some(content),
                                        _ => None,
                                    })
                                    .collect::<Vec<_>>()
                                    .join("\n")
                            })
                    })
            };
            let raw_lease = worktree_guard
                .as_mut()
                .and_then(mio_tools::WorktreeGuard::disarm);
            let summary =
                crate::agent_tools::finalize_subagent_worktree(raw_lease, summary).await;
            let summary_bytes = summary.as_ref().map(|s| s.len() as i64);

            let status = match terminal_kind.to_ascii_uppercase().as_str() {
                "COMPLETED" => {
                    subagent_flow.finish_ok(
                        Some(&format!("子代理完成 · {title_bg}")),
                        summary_bytes,
                        None,
                    );
                    SubagentStatus::Completed
                }
                "CANCELLED" | "INTERRUPTED" => {
                    subagent_flow.finish(
                        flow_phase::CANCELLED,
                        Some(&format!("子代理取消 · {title_bg}")),
                        summary_bytes,
                        None,
                        None,
                    );
                    SubagentStatus::Aborted
                }
                _ => {
                    subagent_flow.finish_err(
                        Some(&format!("子代理失败 · {title_bg}")),
                        &terminal_kind,
                    );
                    SubagentStatus::Failed
                }
            };
            kernel_bg.trace.flow.emit_meta(
                flow_modules::SUBAGENT,
                flow_modules::TOOLS,
                format!("子代理回执 · {title_bg}"),
                match status {
                    SubagentStatus::Completed => flow_phase::OK,
                    SubagentStatus::Aborted => flow_phase::CANCELLED,
                    _ => flow_phase::ERROR,
                },
                FlowMeta {
                    session_id: Some(&parent_bg),
                    run_id: Some(&agent_bg),
                    from_port: Some(&port_bg),
                    to_port: Some(flow_ports::TOOLS_SUBAGENT_RESULT),
                    sub_target: Some(&port_bg),
                    bytes: summary_bytes,
                    duration_ms: Some(0),
                    detail: summary.as_deref(),
                    ..FlowMeta::default()
                },
            );
            stall_guard.unregister_now();
            let receipt_lease = (async_receipt_fanout && req.require_result)
                .then(|| kernel_bg.keepalive_tracker.downgrade().acquire_background_job_lease());
            kernel_bg
                .subagents
                .mark_terminal(&agent_bg, status, summary.clone());
            slot_guard.disarm();
            if async_receipt_fanout && req.require_result {
                let text = summary
                    .as_deref()
                    .filter(|s| !s.trim().is_empty())
                    .unwrap_or("（子代理未返回文本摘要）");
                let receipt_body = format!(
                    "[子代理回执] 「{title_bg}」（agent_id={agent_bg}，child_session_id={child_bg}，status={status:?}）：\n{text}"
                );
                kernel_bg
                    .deliver_subagent_receipt_with_lease(
                        &parent_bg,
                        format!("subagent:{agent_bg}"),
                        receipt_body,
                        receipt_lease,
                    )
                    .await;
            }
            let _ = kernel_bg.events_tx.send(ServerEvent::Invalidate {
                scope: invalidate_scopes::SESSIONS.to_string(),
                id: Some(child_bg.clone()),
                reply_id: None,
                message: None,
                versions: None,
            });
            let _ = kernel_bg.events_tx.send(ServerEvent::Invalidate {
                scope: invalidate_scopes::BACKGROUND_JOBS.to_string(),
                id: Some(parent_bg.clone()),
                reply_id: None,
                message: None,
                versions: None,
            });
            let _ = done_tx.send(());
        };

        tokio::spawn(monitor);

        if req.require_result && !async_receipt_fanout {
            let mut cancel_on_drop = CancelTokenOnDrop(Some(cancel));
            let _ = done_rx.await;
            cancel_on_drop.disarm();
            Ok(self.subagents.get(&agent_id).unwrap_or(snap))
        } else {
            Ok(snap)
        }
    }

    #[allow(clippy::too_many_arguments)]
    pub(crate) async fn rollback_failed_subagent_dispatch(
        &self,
        agent_id: &str,
        parent_session_id: &str,
        child_session_id: &str,
        title: &str,
        subagent_flow: mio_session::FlowGuard,
        mut worktree_guard: Option<mio_tools::WorktreeGuard>,
        err: &str,
    ) {
        let raw_lease = worktree_guard
            .as_mut()
            .and_then(mio_tools::WorktreeGuard::disarm);
        let _ = crate::agent_tools::finalize_subagent_worktree(raw_lease, None).await;
        self.subagent_stalls.unregister(child_session_id);
        let orphan_cid = child_session_id.to_string();
        let _ = self
            .db
            .run_blocking(move |d| d.delete_sessions(&[orphan_cid]))
            .await;
        subagent_flow.finish_err(Some(&format!("子代理派发失败 · {title}")), err);
        self.subagents
            .mark_terminal(agent_id, SubagentStatus::Failed, Some(err.to_string()));
        let _ = self.events_tx.send(ServerEvent::Invalidate {
            scope: invalidate_scopes::SESSIONS.to_string(),
            id: Some(child_session_id.to_string()),
            reply_id: None,
            message: None,
            versions: None,
        });
        let _ = self.events_tx.send(ServerEvent::Invalidate {
            scope: invalidate_scopes::BACKGROUND_JOBS.to_string(),
            id: Some(parent_session_id.to_string()),
            reply_id: None,
            message: None,
            versions: None,
        });
    }
}

fn resolve_lagged_terminal_kind(kernel: &AgentKernel, child_session_id: &str) -> String {
    match kernel
        .trace
        .checkpoints
        .latest_for_session(child_session_id)
        .map(|cp| cp.status)
        .as_deref()
    {
        Some("COMPLETED") => mio_model::terminal_kind::COMPLETED.to_string(),
        Some("CANCELLED") => mio_model::terminal_kind::CANCELLED.to_string(),
        _ => mio_model::terminal_kind::FAILED.to_string(),
    }
}

fn narrow_permission(
    parent: SessionPermission,
    requested: Option<SessionPermission>,
) -> SessionPermission {
    let rank = |p: SessionPermission| -> u8 {
        match p {
            SessionPermission::Plan => 0,
            SessionPermission::Guarded => 1,
            SessionPermission::Full => 2,
        }
    };
    match requested {
        Some(r) if rank(r) < rank(parent) => r,
        _ => parent,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::subagent::MAX_CONCURRENT_SUBAGENTS_PER_PARENT;
    use mio_db::MioDb;

    #[tokio::test]
    async fn rollback_failed_subagent_dispatch_releases_concurrency_slot_and_marks_failed() {
        let dir = std::env::temp_dir().join(format!("mio-subagent-rollback-{}", Uuid::new_v4()));
        std::fs::create_dir_all(&dir).expect("mkdir");
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).expect("db");
        let kernel = AgentKernel::with_data_dir(db, dir.clone());

        for i in 0..MAX_CONCURRENT_SUBAGENTS_PER_PARENT {
            kernel.subagents.register_running(
                format!("ag-{i}"),
                "parent-1".into(),
                format!("child-{i}"),
                format!("t-{i}"),
                false,
                CancellationToken::new(),
            );
        }
        assert!(kernel.subagents.check_dispatch_capacity("parent-1").is_err());

        let span = kernel.trace.flow.begin_meta(
            flow_modules::TOOLS,
            flow_modules::SUBAGENT,
            "委派子代理 · t-0",
            FlowMeta::default(),
        );
        kernel
            .rollback_failed_subagent_dispatch(
                "ag-0",
                "parent-1",
                "child-0",
                "t-0",
                span,
                None,
                "子代理会话 Actor 不可用",
            )
            .await;

        assert_eq!(
            kernel.subagents.active_count_for_parent("parent-1"),
            MAX_CONCURRENT_SUBAGENTS_PER_PARENT - 1
        );
        assert!(kernel.subagents.check_dispatch_capacity("parent-1").is_ok());
        let snap = kernel.subagents.get("ag-0").expect("snapshot exists");
        assert_eq!(snap.status, SubagentStatus::Failed);
        assert_eq!(
            snap.result_summary.as_deref(),
            Some("子代理会话 Actor 不可用")
        );
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn lagged_terminal_kind_queries_checkpoint_instead_of_faking_completed() {
        let dir = std::env::temp_dir().join(format!("mio-subagent-lagged-{}", Uuid::new_v4()));
        std::fs::create_dir_all(&dir).expect("mkdir");
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).expect("db");
        let kernel = AgentKernel::with_data_dir(db, dir.clone());

        // 反例 1：无检查点时按失败兜底，绝不假报 COMPLETED
        assert_eq!(
            resolve_lagged_terminal_kind(&kernel, "child-missing"),
            mio_model::terminal_kind::FAILED
        );

        let save_cp = |run_id: &str, sid: &str, status: &str, updated_at: i64| {
            kernel
                .trace
                .checkpoints
                .save(&mio_model::RunCheckpoint {
                    run_id: run_id.into(),
                    session_id: sid.into(),
                    step: 1,
                    status: status.into(),
                    updated_at,
                    pending_tool_calls: Vec::new(),
                    partial_text: String::new(),
                    metadata: std::collections::BTreeMap::new(),
                })
                .unwrap();
        };

        // 反例 2：子代理失败或被取消后 Lagged，必须还原真实 FAILED / CANCELLED
        save_cp("r-fail", "child-fail", "FAILED", 10);
        assert_eq!(
            resolve_lagged_terminal_kind(&kernel, "child-fail"),
            mio_model::terminal_kind::FAILED
        );
        save_cp("r-doom", "child-doom", "DOOM_LOOP_TRIPPED", 10);
        assert_eq!(
            resolve_lagged_terminal_kind(&kernel, "child-doom"),
            mio_model::terminal_kind::FAILED
        );
        save_cp("r-cancel", "child-cancel", "CANCELLED", 10);
        assert_eq!(
            resolve_lagged_terminal_kind(&kernel, "child-cancel"),
            mio_model::terminal_kind::CANCELLED
        );

        // 正例：仅当最新检查点确实为 COMPLETED 才返回 COMPLETED
        save_cp("r-ok", "child-ok", "COMPLETED", 20);
        assert_eq!(
            resolve_lagged_terminal_kind(&kernel, "child-ok"),
            mio_model::terminal_kind::COMPLETED
        );

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn deliver_subagent_receipt_skips_deleted_parent_without_spawning_ghost_actor() {
        let dir = std::env::temp_dir().join(format!("mio-subagent-ghost-{}", Uuid::new_v4()));
        std::fs::create_dir_all(&dir).expect("mkdir");
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).expect("db");
        let kernel = AgentKernel::with_data_dir(db, dir.clone());

        // 反例：父会话已删除（DB 不存在），deliver_subagent_receipt 必须直接跳过且绝不创建幽灵 SessionActor
        kernel
            .deliver_subagent_receipt("parent-deleted", "rcpt-1".into(), "子代理回执".into())
            .await;
        assert!(
            kernel.existing_session_actor("parent-deleted").await.is_none(),
            "已删父会话收到子代理回执绝不能复活幽灵 SessionActor"
        );

        // 正例边界：存活父会话可正常投递回执
        let live_parent = kernel
            .create_session(&mio_model::NewChatDto::default())
            .await
            .unwrap();
        let _actor = kernel.ensure_session_actor(&live_parent.id).await;
        kernel
            .deliver_subagent_receipt(&live_parent.id, "rcpt-2".into(), "正常回执".into())
            .await;
        assert!(kernel.existing_session_actor(&live_parent.id).await.is_some());

        kernel.delete_session_clean(&live_parent.id).await.unwrap();
        assert!(kernel.existing_session_actor(&live_parent.id).await.is_none());
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn dispatch_subagent_rejects_invalid_enum_and_cleans_up_slot_stall_and_worktree_on_drop() {
        use mio_model::{ModelInfo, Provider, ProviderKind, ProviderType};
        use std::time::Duration;

        let dir = std::env::temp_dir().join(format!("mio-subagent-raii-drop-{}", Uuid::new_v4()));
        let repo = dir.join("repo");
        std::fs::create_dir_all(&repo).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();

        // 挂起式本地假 TCP/HTTP 服务，接受连接并保持静默，确保子代理进入在飞等待态以便测试父 Future 丢弃时的 RAII 回收
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server_task = tokio::spawn(async move {
            let mut conns = Vec::new();
            while let Ok((stream, _)) = listener.accept().await {
                conns.push(stream);
            }
        });

        db.upsert_provider(&Provider {
            id: "p-slow".into(),
            name: "Slow Mock".into(),
            provider_type: ProviderType::OpenAI,
            base_url: format!("http://127.0.0.1:{}", addr.port()),
            api_key: "sk-test".into(),
            path: String::new(),
            enabled: true,
            kind: ProviderKind::Model,
            thinking_passback: false,
            protocol_config: String::new(),
        })
        .unwrap();
        db.upsert_model(&ModelInfo {
            id: "m-slow".into(),
            provider_id: "p-slow".into(),
            provider_name: "Slow Mock".into(),
            name: "Slow Model".into(),
            wire_id: "slow-model".into(),
            model_type: mio_model::ModelType::Chat,
            input_modalities: std::collections::BTreeSet::new(),
            output_modalities: std::collections::BTreeSet::new(),
            context_tokens: 8192,
            temperature: None,
            top_p: None,
            thinking: None,
            capability_config: String::new(),
            max_output_tokens: Some(256),
        })
        .unwrap();

        let has_git = mio_tools::ShadowGitCheckpointManager::is_git_available();
        if has_git {
            let run_git = |args: &[&str]| {
                let out = std::process::Command::new("git")
                    .current_dir(&repo)
                    .args(args)
                    .env("GIT_AUTHOR_NAME", "Tester")
                    .env("GIT_AUTHOR_EMAIL", "t@example.com")
                    .env("GIT_COMMITTER_NAME", "Tester")
                    .env("GIT_COMMITTER_EMAIL", "t@example.com")
                    .output()
                    .unwrap();
                assert!(out.status.success(), "git {args:?} failed");
            };
            run_git(&["init"]);
            std::fs::write(repo.join("README.md"), "init\n").unwrap();
            run_git(&["add", "."]);
            run_git(&["commit", "-m", "init"]);
        }

        let kernel = AgentKernel::with_data_dir(db.clone(), dir.clone());
        let parent = kernel
            .create_session(&mio_model::NewChatDto {
                model_id: "m-slow".into(),
                draft_config: Some(serde_json::json!({
                    "workspaceCwd": repo.to_string_lossy()
                })),
                ..mio_model::NewChatDto::default()
            })
            .await
            .unwrap();

        // 1. 反例：非法 permission_mode / isolation 必须在占位前直接拒绝
        assert!(kernel
            .dispatch_subagent(SubagentDispatchDto {
                parent_session_id: parent.id.clone(),
                title: "bad-perm".into(),
                prompt: "hi".into(),
                model_id: Some("m-slow".into()),
                require_result: false,
                permission_mode: Some("admin".into()),
                isolation: None,
                max_steps: None,
            })
            .await
            .is_err());
        assert!(kernel
            .dispatch_subagent(SubagentDispatchDto {
                parent_session_id: parent.id.clone(),
                title: "bad-iso".into(),
                prompt: "hi".into(),
                model_id: Some("m-slow".into()),
                require_result: false,
                permission_mode: None,
                isolation: Some("work_tree".into()),
                max_steps: None,
            })
            .await
            .is_err());
        assert_eq!(kernel.subagents().active_count_for_parent(&parent.id), 0);

        // 2. RAII 丢弃/超时取消回归：同步等待 require_result=true 时，驱动至子代理真正在飞（Worktree 已创建、
        // stall_monitor 已登记）后立即丢弃父 Future；后台独立 monitor 必须自动取消子代理、回收并发槽位、反注册 stall 并清理干净 worktree
        let req = SubagentDispatchDto {
            parent_session_id: parent.id.clone(),
            title: "raii-drop-task".into(),
            prompt: "wait forever".into(),
            model_id: Some("m-slow".into()),
            require_result: true,
            permission_mode: Some("plan".into()),
            isolation: if has_git {
                Some("worktree".into())
            } else {
                Some("inherit".into())
            },
            max_steps: Some(1),
        };
        let mut ev_rx = kernel.subscribe_events();
        let child_sid = {
            let dispatch_fut = kernel.dispatch_subagent(req);
            tokio::pin!(dispatch_fut);
            let started_cid = tokio::select! {
                res = &mut dispatch_fut => panic!("child should stay blocked on slow mock LLM, got: {res:?}"),
                cid = async {
                    loop {
                        if let Ok(ServerEvent::DisplayStarted { session_id, .. }) = ev_rx.recv().await {
                            if session_id != parent.id {
                                return session_id;
                            }
                        }
                    }
                } => cid,
                _ = tokio::time::sleep(Duration::from_secs(10)) => {
                    panic!("timed out waiting for child subagent to enter running state")
                }
            };
            assert_eq!(kernel.subagents().active_count_for_parent(&parent.id), 1);
            assert!(
                kernel.subagent_stalls.is_registered(&started_cid),
                "child must be registered in stall monitor before parent future drop"
            );
            started_cid
            // 离开作用域：dispatch_fut 被取消丢弃，触发 CancelTokenOnDrop
        };

        // 等待独立 monitor 完成取消收尾
        let deadline = tokio::time::Instant::now() + Duration::from_secs(5);
        while kernel.subagents().active_count_for_parent(&parent.id) > 0
            && tokio::time::Instant::now() < deadline
        {
            tokio::time::sleep(Duration::from_millis(40)).await;
        }
        assert_eq!(
            kernel.subagents().active_count_for_parent(&parent.id),
            0,
            "concurrency slot must be released automatically after parent future drop"
        );
        let snaps: Vec<_> = kernel
            .subagents()
            .list()
            .into_iter()
            .filter(|s| s.parent_session_id == parent.id)
            .collect();
        assert_eq!(snaps.len(), 1);
        assert_eq!(snaps[0].child_session_id, child_sid);
        assert_eq!(snaps[0].status, SubagentStatus::Aborted);
        assert!(
            !kernel.subagent_stalls.is_registered(&child_sid),
            "stall monitor entry must be cleaned up automatically"
        );
        if has_git {
            let wt_root = dir.join("worktrees");
            let leftover: Vec<_> = std::fs::read_dir(&wt_root)
                .map(|rd| rd.flatten().collect())
                .unwrap_or_default();
            assert!(
                leftover.is_empty(),
                "clean worktree must be reclaimed on cancellation, found: {leftover:?}"
            );
        }

        // 3. 递归取消：stop_session / cancel_session 对深度 2 孙代同样生效
        let tok_c = CancellationToken::new();
        let tok_gc = CancellationToken::new();
        kernel.subagents().register_running(
            "ag-c1".into(),
            parent.id.clone(),
            "child-depth-1".into(),
            "c1".into(),
            false,
            tok_c.clone(),
        );
        kernel.subagents().register_running(
            "ag-gc2".into(),
            "child-depth-1".into(),
            "grandchild-depth-2".into(),
            "gc2".into(),
            false,
            tok_gc.clone(),
        );
        let _ = kernel.stop_session(&parent.id).await;
        assert!(tok_c.is_cancelled());
        assert!(tok_gc.is_cancelled(), "depth-2 grandchild must be cancelled via stop_session");

        server_task.abort();
        let _ = kernel.delete_session_clean(&parent.id).await;
        let _ = std::fs::remove_dir_all(&dir);
    }
}
