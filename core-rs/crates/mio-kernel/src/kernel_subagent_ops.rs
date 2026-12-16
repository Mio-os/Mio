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
use tokio::sync::broadcast;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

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
            req.isolation.as_deref(),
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
            let _ = crate::agent_tools::finalize_subagent_worktree(worktree_lease, None).await;
            slot_guard.set_failure_reason(e.to_string());
            return Err(e.to_string());
        }

        // 严格继承父会话权限并支持 permission_mode 只收不放，避免父 FULL 派子代理落回 GUARDED 导致审批死锁
        let parent_perm = self.permission_state(&req.parent_session_id).await.mode;
        let child_perm = narrow_permission(parent_perm, req.permission_mode.as_deref());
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
                worktree_lease,
                &err,
            )
            .await;
            return Err(err);
        }

        // 提交已受理，将并发槽位生命周期正式移交给下方后台监视器并纳入卡顿巡检
        slot_guard.disarm();
        self.subagent_stalls.register(
            child_id.clone(),
            req.parent_session_id.clone(),
            agent_id.clone(),
            subagent_title.clone(),
            now_epoch_ms(),
        );

        self.hooks
            .emit(HookEvent::SubagentStart {
                parent_session_id: req.parent_session_id.clone(),
                child_session_id: child_id.clone(),
                agent_id: agent_id.clone(),
            })
            .await;

        let kernel_bg = self.clone();
        let parent_bg = req.parent_session_id.clone();
        let agent_bg = agent_id.clone();
        let child_bg = child_id.clone();
        let cancel_bg = cancel.clone();
        let port_bg = subagent_port.clone();
        let title_bg = subagent_title.clone();

        let monitor = async move {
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
                let _ = crate::agent_tools::finalize_subagent_worktree(worktree_lease, None).await;
                kernel_bg.subagent_stalls.unregister(&child_bg);
                kernel_bg
                    .subagents
                    .mark_terminal(&agent_bg, SubagentStatus::Aborted, None);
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
            let summary =
                crate::agent_tools::finalize_subagent_worktree(worktree_lease, summary).await;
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
            kernel_bg.subagent_stalls.unregister(&child_bg);
            kernel_bg
                .subagents
                .mark_terminal(&agent_bg, status, summary.clone());
            if async_receipt_fanout && req.require_result {
                let text = summary
                    .as_deref()
                    .filter(|s| !s.trim().is_empty())
                    .unwrap_or("（子代理未返回文本摘要）");
                let receipt_body = format!(
                    "[子代理回执] 「{title_bg}」（agent_id={agent_bg}，child_session_id={child_bg}，status={status:?}）：\n{text}"
                );
                kernel_bg
                    .deliver_subagent_receipt(
                        &parent_bg,
                        format!("subagent:{agent_bg}"),
                        receipt_body,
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
        };

        if req.require_result && !async_receipt_fanout {
            monitor.await;
            Ok(self.subagents.get(&agent_id).unwrap_or(snap))
        } else {
            tokio::spawn(monitor);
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
        worktree_lease: Option<mio_tools::WorktreeLease>,
        err: &str,
    ) {
        let _ = crate::agent_tools::finalize_subagent_worktree(worktree_lease, None).await;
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
    requested: Option<&str>,
) -> SessionPermission {
    let rank = |p: SessionPermission| -> u8 {
        match p {
            SessionPermission::Plan => 0,
            SessionPermission::Guarded => 1,
            SessionPermission::Full => 2,
        }
    };
    let req_perm = match requested
        .map(str::trim)
        .map(str::to_ascii_lowercase)
        .as_deref()
    {
        Some("plan") => Some(SessionPermission::Plan),
        Some("guarded") => Some(SessionPermission::Guarded),
        Some("full") => Some(SessionPermission::Full),
        _ => None,
    };
    match req_perm {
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
}
