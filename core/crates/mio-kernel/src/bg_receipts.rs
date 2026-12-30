//! 统一后台作业异步完成回执总线（`Shell` / `Video` / `ComfyUI`）与原工具卡片原地回填：
//! - 任何已转入 `BACKGROUNDED` 态的后台作业进入终态后，自动将原 `ChatMessagePart::Tool` 从
//!   `BACKGROUNDED` 原地回填为 `SUCCEEDED` / `FAILED` / `CANCELLED` 并广播 `MESSAGES` 失效；
//! - 常规异步作业额外向 `SessionActor` 投递 `PendingKind::Receipt`（运行中回合在步边界立即感知，
//!   空闲会话自动唤醒一次汇报结果；用户已硬停止或已删会话绝不唤醒）；
//! - 显式 `daemon = true` 静默常驻服务与被取消任务仅做原地回填，绝不打断空闲会话。

use crate::actor::SessionCommand;
use crate::AgentKernel;
use mio_db::MioDb;
use mio_model::{invalidate_scopes, message_source, ChatMessagePart, ServerEvent, ToolCallStatus};
use mio_tools::{ProcessManager, ProcessStatus, ProcessTerminalEvent};
use std::collections::HashSet;
use std::sync::{Arc, Mutex};
use tokio::sync::broadcast;

const MAX_SEEN_TERMINAL_JOBS: usize = 2048;

fn terminal_tool_status_for_job_state(state: &str) -> Option<ToolCallStatus> {
    match state.trim().to_ascii_lowercase().as_str() {
        "finished" | "completed" | "succeeded" => Some(ToolCallStatus::Succeeded),
        "failed" => Some(ToolCallStatus::Failed),
        "cancelled" | "canceled" => Some(ToolCallStatus::Cancelled),
        _ => None,
    }
}

/// 在回合落库前将同一回合内已结束的后台工具卡（`BACKGROUNDED`）同步对账为终态，
/// 彻底消除“后台任务在落库前就已退出导致 DB 仍残留 `running=true`”的竞态窗口。
pub(crate) fn reconcile_background_tool_parts(
    processes: &ProcessManager,
    parts: &mut [ChatMessagePart],
) {
    let needs_check = parts.iter().any(|p| {
        matches!(
            p,
            ChatMessagePart::Tool {
                running: true,
                status: Some(ToolCallStatus::Backgrounded),
                job_id: Some(_),
                ..
            }
        )
    });
    if !needs_check {
        return;
    }
    let jobs = processes.snapshot_jobs();
    for p in parts.iter_mut() {
        if let ChatMessagePart::Tool {
            running,
            status,
            job_id: Some(jid),
            ..
        } = p
        {
            if !*running && *status != Some(ToolCallStatus::Backgrounded) {
                continue;
            }
            if let Some(job) = jobs.iter().find(|j| j.id == *jid) {
                if let Some(st) = terminal_tool_status_for_job_state(&job.state) {
                    *running = false;
                    *status = Some(st);
                }
            }
        }
    }
}

/// 落库后复核：若某后台作业恰好在 `save_assistant_reply` 写盘期间进入终态，立即补刷 SQLite。
pub(crate) async fn reconcile_persisted_background_tools(
    db: &MioDb,
    processes: &ProcessManager,
    events_tx: &broadcast::Sender<ServerEvent>,
    session_id: &str,
    parts: &[ChatMessagePart],
) {
    let pending_ids: Vec<String> = parts
        .iter()
        .filter_map(|p| match p {
            ChatMessagePart::Tool {
                running: true,
                status: Some(ToolCallStatus::Backgrounded),
                job_id: Some(jid),
                ..
            } => Some(jid.clone()),
            _ => None,
        })
        .collect();
    if pending_ids.is_empty() {
        return;
    }
    let jobs = processes.snapshot_jobs();
    let mut changed = false;
    for jid in pending_ids {
        let Some(job) = jobs.iter().find(|j| j.id == jid) else {
            continue;
        };
        let Some(st) = terminal_tool_status_for_job_state(&job.state) else {
            continue;
        };
        let sid = session_id.to_string();
        let jid_db = jid.clone();
        if db
            .run_blocking(move |d| d.update_tool_part_by_job_id(&sid, &jid_db, st, None))
            .await
            .ok()
            .flatten()
            .is_some()
        {
            changed = true;
        }
    }
    if changed {
        let _ = events_tx.send(ServerEvent::Invalidate {
            scope: invalidate_scopes::MESSAGES.to_string(),
            id: Some(session_id.to_string()),
            reply_id: None,
            message: None,
            versions: None,
        });
    }
}

/// 在 `AgentKernel` 构造期直接挂载后台 Shell 终态回调（无需等待 `spawn_automation_scheduler`，同步构造安全）。
pub(crate) fn bind_process_terminal_callback(
    processes: &Arc<ProcessManager>,
    upgrader: Arc<dyn Fn() -> Option<AgentKernel> + Send + Sync>,
) {
    let seen = Arc::new(Mutex::new(HashSet::<String>::new()));
    processes.set_on_terminal(Arc::new(move |evt| {
        if !record_terminal_once(&seen, &evt.id) {
            return;
        }
        let Some(kernel) = upgrader() else { return };
        let completion = shell_event_to_completion(evt);
        // 在 ProcessManager.on_change 采样 running_job_count 归零前同步接管回执保活租约，闭合 1 -> 0 -> 1 空窗
        let keepalive_lease = (!completion.silent && completion.status != ToolCallStatus::Cancelled)
            .then(|| kernel.keepalive_tracker.downgrade().acquire_background_job_lease());
        if let Ok(handle) = tokio::runtime::Handle::try_current() {
            handle.spawn(async move {
                kernel
                    .handle_background_job_completion_with_lease(completion, keepalive_lease)
                    .await;
            });
        }
    }));
}

/// 统一后台作业终态描述（Shell / Video / ComfyUI 归一到此结构）。
#[derive(Debug, Clone)]
pub struct BackgroundJobCompletion {
    pub job_id: String,
    pub session_id: String,
    pub kind_label: String,
    pub title: String,
    pub status: ToolCallStatus,
    pub card_summary: String,
    pub receipt_body: String,
    pub silent: bool,
}

impl AgentKernel {
    /// 启动视频 / ComfyUI 终态事件监听协程（Shell 后台终态回调已在 `AgentKernel` 构造期自动绑定）。
    pub fn spawn_background_receipt_dispatcher(&self) {
        let seen_media = Arc::new(Mutex::new(HashSet::<String>::new()));

        // 视频 / ComfyUI 终态监听协程
        let kernel_media = self.clone();
        let mut rx = self.events_tx.subscribe();
        tokio::spawn(async move {
            loop {
                match rx.recv().await {
                    Ok(ServerEvent::Invalidate {
                        scope,
                        id: Some(job_id),
                        ..
                    }) => {
                        if scope == invalidate_scopes::VIDEO_GEN {
                            if let Some(comp) = kernel_media.resolve_terminal_video_job(&job_id) {
                                if record_terminal_once(&seen_media, &comp.job_id) {
                                    let lease = (!comp.silent && comp.status != ToolCallStatus::Cancelled)
                                        .then(|| kernel_media.keepalive_tracker.downgrade().acquire_background_job_lease());
                                    let k = kernel_media.clone();
                                    tokio::spawn(async move {
                                        k.handle_background_job_completion_with_lease(comp, lease).await;
                                    });
                                }
                            }
                        } else if scope == invalidate_scopes::IMAGE_GEN {
                            if let Some(comp) = kernel_media.resolve_terminal_comfy_job(&job_id) {
                                if record_terminal_once(&seen_media, &comp.job_id) {
                                    let lease = (!comp.silent && comp.status != ToolCallStatus::Cancelled)
                                        .then(|| kernel_media.keepalive_tracker.downgrade().acquire_background_job_lease());
                                    let k = kernel_media.clone();
                                    tokio::spawn(async move {
                                        k.handle_background_job_completion_with_lease(comp, lease).await;
                                    });
                                }
                            }
                        }
                    }
                    Ok(_) => {}
                    Err(tokio::sync::broadcast::error::RecvError::Lagged(_)) => {}
                    Err(tokio::sync::broadcast::error::RecvError::Closed) => break,
                }
            }
        });
    }

    /// 处理一条后台作业终态：先原地回填数据库工具卡并广播 `MESSAGES` 失效，
    /// 若为非静默且非取消任务再向所属会话投递 `Receipt` 回执。
    pub async fn handle_background_job_completion(&self, req: BackgroundJobCompletion) {
        let lease = (!req.silent && req.status != ToolCallStatus::Cancelled)
            .then(|| self.keepalive_tracker.downgrade().acquire_background_job_lease());
        self.handle_background_job_completion_with_lease(req, lease)
            .await;
    }

    pub(crate) async fn handle_background_job_completion_with_lease(
        &self,
        req: BackgroundJobCompletion,
        keepalive_lease: Option<crate::keepalive_tracker::BackgroundJobKeepAliveLease>,
    ) {
        let sid = req.session_id.trim().to_string();
        if sid.is_empty() || req.job_id.trim().is_empty() {
            return;
        }

        // 1. 原地回填原工具卡片（BACKGROUNDED -> 终态）
        let db_sid = sid.clone();
        let db_job_id = req.job_id.clone();
        let db_status = req.status;
        let db_summary = req.card_summary.clone();
        let updated = self
            .db
            .run_blocking(move |d| {
                d.update_tool_part_by_job_id(&db_sid, &db_job_id, db_status, Some(&db_summary))
            })
            .await
            .ok()
            .flatten();
        if updated.is_some() {
            let _ = self.events_tx.send(ServerEvent::Invalidate {
                scope: invalidate_scopes::MESSAGES.to_string(),
                id: Some(sid.clone()),
                reply_id: None,
                message: None,
                versions: None,
            });
        }

        // 2. 静默常驻服务（daemon=true）或被取消作业仅原地回填，不打断/唤醒会话
        if req.silent || req.status == ToolCallStatus::Cancelled {
            return;
        }
        if self.is_session_deleting(&sid) {
            return;
        }
        let check_sid = sid.clone();
        let exists = self
            .db
            .run_blocking(move |d| Ok(d.get_session(&check_sid)?.is_some()))
            .await
            .unwrap_or(false);
        if !exists {
            return;
        }
        let Some(actor) = self.ensure_live_session_actor(&sid).await else {
            return;
        };
        let status_cn = match req.status {
            ToolCallStatus::Succeeded => "已完成",
            ToolCallStatus::Failed => "失败",
            ToolCallStatus::TimedOut => "超时",
            _ => "已结束",
        };
        let content = format!(
            "[后台任务回执] {}「{}」（job_id={}）{}。\n{}",
            req.kind_label, req.title, req.job_id, status_cn, req.receipt_body
        );
        let _ = actor
            .send(SessionCommand::DeliverReceipt {
                receipt_id: format!("bgjob:{}", req.job_id),
                parts: vec![ChatMessagePart::Text { content }],
                source: message_source::JOB.to_string(),
                keepalive_lease,
            })
            .await;
    }

    fn resolve_terminal_video_job(&self, job_id: &str) -> Option<BackgroundJobCompletion> {
        let task = self.creation_profiles.get_video_task(job_id)?;
        let status = match task.phase.trim().to_ascii_uppercase().as_str() {
            "COMPLETED" | "DONE" | "FINISHED" | "完成" | "已完成" => ToolCallStatus::Succeeded,
            "FAILED" | "ERROR" | "失败" => ToolCallStatus::Failed,
            "CANCELLED" | "CANCELED" | "PAUSED" | "STOPPED" | "已取消" | "已停止" | "已暂停" => {
                ToolCallStatus::Cancelled
            }
            _ => return None,
        };
        let sid = extract_session_id_from_owner(&task.owner)?;
        let title = compact_one_line(&task.prompt, 64);
        let card_summary = format!(
            "[后台视频终态: {}] {}",
            status.as_db_str(),
            task.detail.trim()
        );
        let receipt_body = format!(
            "profile: {}\ndetail: {}\n提示：可使用 get_video_task(task_id=\"{}\") 查看完整产出信息。",
            task.profile_name, task.detail, task.id
        );
        Some(BackgroundJobCompletion {
            job_id: task.id,
            session_id: sid,
            kind_label: "视频生成".to_string(),
            title,
            status,
            card_summary,
            receipt_body,
            silent: false,
        })
    }

    fn resolve_terminal_comfy_job(&self, job_id: &str) -> Option<BackgroundJobCompletion> {
        if let Some(task) = self.creation.get_task(job_id) {
            if task.kind == "comfy" {
                let status = match task.status.trim().to_ascii_uppercase().as_str() {
                    "COMPLETED" | "DONE" => ToolCallStatus::Succeeded,
                    "FAILED" | "ERROR" => ToolCallStatus::Failed,
                    "CANCELLED" | "CANCELED" => ToolCallStatus::Cancelled,
                    _ => return None,
                };
                let sid = task
                    .session_id
                    .as_deref()
                    .and_then(extract_session_id_from_owner)?;
                let title = compact_one_line(&task.prompt, 64);
                let detail = if status == ToolCallStatus::Succeeded {
                    if task.media_refs.is_empty() {
                        "工作流已完成".to_string()
                    } else {
                        format!("产出图片：{}", task.media_refs.join(", "))
                    }
                } else {
                    task.error
                        .clone()
                        .unwrap_or_else(|| "ComfyUI 工作流执行失败".to_string())
                };
                return Some(BackgroundJobCompletion {
                    job_id: task.task_id,
                    session_id: sid,
                    kind_label: "ComfyUI 绘图".to_string(),
                    title,
                    status,
                    card_summary: format!("[后台绘图终态: {}] {detail}", status.as_db_str()),
                    receipt_body: detail,
                    silent: false,
                });
            }
        }
        let job = self
            .creation_profiles
            .list_comfy_jobs()
            .into_iter()
            .find(|j| j.id == job_id)?;
        let status = match job.state.trim() {
            "完成" | "已完成" | "COMPLETED" | "DONE" => ToolCallStatus::Succeeded,
            "失败" | "FAILED" | "ERROR" => ToolCallStatus::Failed,
            "已暂停" | "已停止" | "已取消" | "CANCELLED" => ToolCallStatus::Cancelled,
            _ => return None,
        };
        let sid = extract_session_id_from_owner(&job.owner)?;
        let detail = if let Some(img) = job.image.as_deref().filter(|s| !s.is_empty()) {
            format!("{}（产出：{img}）", job.detail)
        } else {
            job.detail.clone()
        };
        Some(BackgroundJobCompletion {
            job_id: job.id,
            session_id: sid,
            kind_label: "ComfyUI 绘图".to_string(),
            title: compact_one_line(&job.detail, 64),
            status,
            card_summary: format!("[后台绘图终态: {}] {detail}", status.as_db_str()),
            receipt_body: detail,
            silent: false,
        })
    }
}

fn shell_event_to_completion(evt: ProcessTerminalEvent) -> BackgroundJobCompletion {
    let (status, exit_summary) = match evt.status {
        ProcessStatus::Exited(0) => (ToolCallStatus::Succeeded, "exit_code=0".to_string()),
        ProcessStatus::Exited(code) => (ToolCallStatus::Failed, format!("exit_code={code}")),
        ProcessStatus::Killed => (ToolCallStatus::Cancelled, "进程已终止".to_string()),
        ProcessStatus::Running => (ToolCallStatus::Backgrounded, "运行中".to_string()),
    };
    let tail_trim = evt.output_tail.trim();
    let card_summary = if tail_trim.is_empty() {
        format!("[后台进程终态: {}] {exit_summary}", status.as_db_str())
    } else {
        format!(
            "[后台进程终态: {}] {exit_summary}\n{}",
            status.as_db_str(),
            tail_trim
        )
    };
    let receipt_body = if tail_trim.is_empty() {
        exit_summary
    } else {
        format!("{exit_summary}\n输出尾部：\n{tail_trim}")
    };
    BackgroundJobCompletion {
        job_id: evt.id,
        session_id: evt.session_id,
        kind_label: "后台终端".to_string(),
        title: compact_one_line(&evt.command, 64),
        status,
        card_summary,
        receipt_body,
        silent: evt.silent,
    }
}

fn extract_session_id_from_owner(owner: &str) -> Option<String> {
    let trimmed = owner.trim();
    if trimmed.is_empty() || trimmed.eq_ignore_ascii_case("global") {
        return None;
    }
    let sid = trimmed.strip_prefix("session:").unwrap_or(trimmed).trim();
    (!sid.is_empty()).then(|| sid.to_string())
}

fn compact_one_line(raw: &str, max_chars: usize) -> String {
    let clean: String = raw
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ");
    let count = clean.chars().count();
    if count <= max_chars {
        clean
    } else {
        let head: String = clean.chars().take(max_chars).collect();
        format!("{head}…")
    }
}

fn record_terminal_once(seen: &Arc<Mutex<HashSet<String>>>, job_id: &str) -> bool {
    let mut g = seen.lock().expect("seen terminal jobs lock poisoned");
    if g.contains(job_id) {
        return false;
    }
    if g.len() >= MAX_SEEN_TERMINAL_JOBS {
        g.clear();
    }
    g.insert(job_id.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;
    use mio_db::MioDb;
    use mio_model::{ChatSession, SessionType};
    use std::sync::atomic::{AtomicUsize, Ordering};
    use uuid::Uuid;

    fn seed_session_with_bg_tool(db: &MioDb, sid: &str, job_id: &str) {
        db.upsert_session(&ChatSession {
            id: sid.into(),
            title: "bg-test".into(),
            assistant_id: String::new(),
            model_id: None,
            created_at: 1,
            updated_at: 1,
            pinned: false,
            parent_session_id: None,
            origin_message_id: None,
            config: None,
            session_type: SessionType::default(),
            depth: 0,
            dispatched_by_automation: false,
        })
        .unwrap();
        db.append_assistant(
            sid,
            &format!("m-{job_id}"),
            &[ChatMessagePart::Tool {
                name: "workenv_shell".into(),
                arguments: r#"{"command":"sleep 1"}"#.into(),
                content: format!("命令已转后台运行：process_id={job_id}"),
                running: true,
                status: Some(ToolCallStatus::Backgrounded),
                job_id: Some(job_id.into()),
                tool_call_id: Some(format!("c-{job_id}")),
                thought_signature: None,
            }],
            None,
            2,
            Some(2),
        )
        .unwrap();
    }

    #[tokio::test]
    async fn background_completion_backfills_tool_card_and_respects_silent_flag() {
        let dir = std::env::temp_dir().join(format!("mio-bg-receipt-{}", Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db.clone(), dir.clone());

        // 1. 常规后台作业终态：原地回填 SUCCEEDED 且发射 MESSAGES 失效事件
        let sid_normal = "s-bg-normal";
        seed_session_with_bg_tool(&db, sid_normal, "proc_norm1");
        let mut rx = kernel.events_tx.subscribe();
        // 先硬停止该会话避免无真实 LLM 配置时拉起真实请求，验证卡片回填 + 失效广播 + 队列投递无崩溃
        let actor = kernel.ensure_session_actor(sid_normal).await;
        let (stop_tx, stop_rx) = tokio::sync::oneshot::channel();
        let _ = actor.send(SessionCommand::Stop { reply: stop_tx }).await;
        let _ = stop_rx.await;

        kernel
            .handle_background_job_completion(BackgroundJobCompletion {
                job_id: "proc_norm1".into(),
                session_id: sid_normal.into(),
                kind_label: "后台终端".into(),
                title: "cargo test".into(),
                status: ToolCallStatus::Succeeded,
                card_summary: "[后台进程终态: SUCCEEDED] exit_code=0".into(),
                receipt_body: "exit_code=0\nall passed".into(),
                silent: false,
            })
            .await;

        let timeline = db.get_timeline(sid_normal).unwrap();
        match &timeline.messages[0].parts[0] {
            ChatMessagePart::Tool {
                running,
                status,
                content,
                ..
            } => {
                assert!(!*running, "后台完成回填后 running 必须变为 false");
                assert_eq!(*status, Some(ToolCallStatus::Succeeded));
                assert!(content.contains("exit_code=0"));
            }
            other => panic!("expected Tool part, got {other:?}"),
        }
        let mut saw_messages_inv = false;
        while let Ok(evt) = rx.try_recv() {
            if let ServerEvent::Invalidate { scope, id, .. } = evt {
                if scope == invalidate_scopes::MESSAGES && id.as_deref() == Some(sid_normal) {
                    saw_messages_inv = true;
                }
            }
        }
        assert!(saw_messages_inv, "原地回填后必须广播 MESSAGES 失效通知前端刷新");

        // 因为会话已被硬停止，回执应安全停留在 inbox 待消费而不强行起新回合
        let (pend_tx, pend_rx) = tokio::sync::oneshot::channel();
        let _ = actor.send(SessionCommand::PendingList { reply: pend_tx }).await;
        let pending = pend_rx.await.unwrap();
        assert!(
            pending.iter().any(|p| p.id == "bgjob:proc_norm1"),
            "非静默后台作业必须投递 bgjob 回执，实得：{pending:?}"
        );

        // 2. daemon=true 静默常驻服务：仅回填工具卡，绝不投递回执/唤醒空闲会话
        let sid_daemon = "s-bg-daemon";
        seed_session_with_bg_tool(&db, sid_daemon, "proc_daemon1");
        let daemon_actor = kernel.ensure_session_actor(sid_daemon).await;
        kernel
            .handle_background_job_completion(BackgroundJobCompletion {
                job_id: "proc_daemon1".into(),
                session_id: sid_daemon.into(),
                kind_label: "后台终端".into(),
                title: "vite dev".into(),
                status: ToolCallStatus::Succeeded,
                card_summary: "[后台进程终态: SUCCEEDED] exit_code=0".into(),
                receipt_body: "exit_code=0".into(),
                silent: true,
            })
            .await;
        let timeline_d = db.get_timeline(sid_daemon).unwrap();
        match &timeline_d.messages[0].parts[0] {
            ChatMessagePart::Tool { status, running, .. } => {
                assert!(!*running);
                assert_eq!(*status, Some(ToolCallStatus::Succeeded));
            }
            other => panic!("expected Tool part, got {other:?}"),
        }
        let (d_tx, d_rx) = tokio::sync::oneshot::channel();
        let _ = daemon_actor.send(SessionCommand::PendingList { reply: d_tx }).await;
        assert!(
            d_rx.await.unwrap().is_empty(),
            "daemon=true 静默任务绝不得向会话收件箱投递唤醒回执"
        );

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn foreground_shell_finishing_synchronously_does_not_fire_terminal_callback() {
        let pm = mio_tools::ProcessManager::new();
        let fired = Arc::new(AtomicUsize::new(0));
        let fired_cb = Arc::clone(&fired);
        pm.set_on_terminal(Arc::new(move |_| {
            fired_cb.fetch_add(1, Ordering::SeqCst);
        }));
        let dir = std::env::temp_dir().join(format!("mio-fg-shell-{}", Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();

        let (_, status, out) = pm
            .spawn_shell("s-fg", "echo sync_ok", dir.clone(), 10, false)
            .await
            .unwrap();
        assert_eq!(status, ProcessStatus::Exited(0));
        assert!(out.contains("sync_ok"));
        tokio::time::sleep(std::time::Duration::from_millis(80)).await;
        assert_eq!(
            fired.load(Ordering::SeqCst),
            0,
            "前台同步完成的命令绝不得重复触发后台终态回执"
        );
        let _ = std::fs::remove_dir_all(&dir);
    }
}
