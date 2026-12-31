//! `SessionActor` 的 RAII 运行清理守卫、回合拉起辅助与内存终态 Run 裁剪（自 `actor.rs` 拆出以严守单文件 800 行硬门）。

use crate::actor::{ActiveRun, SessionActor, SessionCommand};
use crate::automation::AutomationStore;
use crate::runner::{now_epoch_ms, ActiveReplyState, ChatTurnRunner, TurnSpec};
use mio_agent::PendingInput;
use mio_model::{RunSource, RunViewDto, SessionSnapshotDto};
use std::collections::HashMap;
use std::sync::atomic::AtomicBool;
use std::sync::{Arc, Mutex};
use tokio_util::sync::CancellationToken;

/// 内存中保留的终态 Run 记录上限（活跃 `RUNNING` 永不淘汰；更早终态已落盘 SQLite，`get_run` 会自动回查）。
pub const MAX_TERMINAL_RUNS_IN_MEMORY: usize = 256;

/// 裁剪内存中超限的终态 Run（严格保留全部 `RUNNING` 状态，按 `started_at` 淘汰最旧终态）。
pub(crate) fn prune_terminal_runs(runs: &mut HashMap<String, RunViewDto>, max_terminal: usize) {
    let mut terminal: Vec<(String, i64)> = runs
        .iter()
        .filter(|(_, v)| v.state != "RUNNING")
        .map(|(k, v)| (k.clone(), v.started_at))
        .collect();
    if terminal.len() <= max_terminal {
        return;
    }
    terminal.sort_by_key(|(_, ts)| *ts);
    let excess = terminal.len() - max_terminal;
    for (id, _) in terminal.into_iter().take(excess) {
        runs.remove(&id);
    }
}

/// 删除会话时同步移除该会话在内存 `runs` 表中的记录，防止孤儿条目常驻。
pub(crate) fn remove_runs_for_session(
    runs: &Arc<Mutex<HashMap<String, RunViewDto>>>,
    session_id: &str,
) {
    if let Ok(mut guard) = runs.lock() {
        guard.retain(|_, v| v.session_id != session_id);
    }
}

/// RAII 后台回合执行守卫：若 `ChatTurnRunner::execute` 发生 panic、Task 被取消或 `SessionActor` 通道已关闭，
/// 保证在 `Drop` 时释放自动化并发槽、回收内存 `RUNNING` 记录并清空在飞 `live_state`。
pub(crate) struct ActiveRunCleanupGuard {
    automations: AutomationStore,
    session_id: String,
    is_schedule: bool,
    automation_task_id: Option<String>,
    runs: Arc<Mutex<HashMap<String, RunViewDto>>>,
    run_id: String,
    live_state: Arc<Mutex<ActiveReplyState>>,
    armed: bool,
}

impl ActiveRunCleanupGuard {
    pub(crate) fn new(
        automations: AutomationStore,
        session_id: String,
        is_schedule: bool,
        automation_task_id: Option<String>,
        runs: Arc<Mutex<HashMap<String, RunViewDto>>>,
        run_id: String,
        live_state: Arc<Mutex<ActiveReplyState>>,
    ) -> Self {
        Self {
            automations,
            session_id,
            is_schedule,
            automation_task_id,
            runs,
            run_id,
            live_state,
            armed: true,
        }
    }

    pub(crate) fn disarm(&mut self) {
        self.armed = false;
    }
}

impl Drop for ActiveRunCleanupGuard {
    fn drop(&mut self) {
        if !self.armed {
            return;
        }
        if self.is_schedule {
            let reason = if std::thread::panicking() {
                "自动化回合执行异常崩溃（panic）"
            } else {
                "自动化回合执行通道异常中止"
            };
            self.automations
                .record_session_error(&self.session_id, reason.to_string());
            if let Some(ref tid) = self.automation_task_id {
                self.automations.clear_active_run_by_task(tid);
            } else {
                self.automations
                    .clear_active_run_by_task(&format!("session:{}", self.session_id));
            }
        }
        if let Ok(mut runs) = self.runs.lock() {
            if let Some(rec) = runs.get_mut(&self.run_id) {
                if rec.state == "RUNNING" {
                    rec.state = "FAILED".to_string();
                    rec.failure_code = Some("runner_aborted".to_string());
                }
            }
        }
        if let Ok(mut live) = self.live_state.lock() {
            if live.live.as_ref().and_then(|v| v.run_id.as_deref()) == Some(self.run_id.as_str()) {
                live.clear();
            }
        }
    }
}

impl SessionActor {
    pub(crate) fn remove_or_take_pending(&mut self, pending_id: &str) -> Option<PendingInput> {
        let meta = self.pending_turn_meta.remove(pending_id);
        let item = self.inbox.take_by_id(pending_id);
        if item.is_some() {
            if let Some(tid) = meta.and_then(|m| m.automation_task_id) {
                self.automations.clear_active_run_by_task(&tid);
            }
        }
        item
    }

    pub(crate) fn build_snapshot(&self) -> SessionSnapshotDto {
        let live = self
            .live_state
            .lock()
            .expect("live_state lock poisoned")
            .clone();
        let (approvals, questions) = self.interactions.snapshot_interactions(&self.session_id);
        let permission = self.interactions.permission_state(&self.session_id);
        let todos = self.interactions.todos(&self.session_id);
        SessionSnapshotDto {
            session_id: self.session_id.clone(),
            running: live.running,
            live: live.live,
            goal: self.goals.get(&self.session_id).map(|g| g.to_json()),
            approvals,
            questions,
            permission,
            pending: self.inbox.snapshot_dtos(),
            todos,
            live_reply_id: live.reply_id,
            live_reply_parts: (!live.parts.is_empty()).then_some(live.parts),
            live_reply_rev: live.rev,
        }
    }

    pub(crate) fn start_turn(&mut self, spec: TurnSpec, source: RunSource) {
        let cancel = CancellationToken::new();
        let run_id = spec.run_id.clone();

        if let Ok(mut runs) = self.runs.lock() {
            runs.insert(
                run_id.clone(),
                RunViewDto {
                    run_id: run_id.clone(),
                    session_id: self.session_id.clone(),
                    source,
                    state: "RUNNING".to_string(),
                    result_message_id: None,
                    failure_code: None,
                    started_at: now_epoch_ms(),
                },
            );
        }

        let discard_on_cancel = Arc::new(AtomicBool::new(false));
        if let Ok(mut live) = self.live_state.lock() {
            live.begin_turn(&run_id, &spec.reply_id);
        }

        let runner = ChatTurnRunner {
            db: self.db.clone(),
            llm: self.llm.clone(),
            retry_config: self.retry_config.clone(),
            events_tx: self.events_tx.clone(),
            live_state: self.live_state.clone(),
            inbox: self.inbox.clone(),
            processes: self.processes.clone(),
            tools: self.tools.clone(),
            tool_reveal: self.tool_reveal.clone(),
            context_views: self.context_views.clone(),
            tool_spills: self.tool_spills.clone(),
            goals: self.goals.clone(),
            tool_descriptions: self.tool_descriptions.clone(),
            interactions: self.interactions.clone(),
            workspaces: self.workspaces.clone(),
            containers: self.containers.clone(),
            skills: self.skills.clone(),
            knowledge_pipeline: self.knowledge_pipeline.clone(),
            memory: self.memory.clone(),
            memory_extractor: self.memory_extractor.clone(),
            trace: self.trace.clone(),
            hooks: self.hooks.clone(),
            mcp_runtime: self.mcp_runtime.clone(),
            plugins: self.plugins.clone(),
            plugin_runtime: self.plugin_runtime.clone(),
            user_profile: self.user_profile.clone(),
            media_resolver: self.media_resolver.clone(),
        };
        let self_tx = self.self_tx.clone();
        let run_id_for_task = run_id.clone();
        let cancel_for_task = cancel.clone();
        let discard_for_task = discard_on_cancel.clone();
        let automation_task_id = spec.automation_task_id.clone();
        let automation_task_id_for_task = automation_task_id.clone();
        let turn_lease = self.keepalive.acquire_turn_lease();
        let mut cleanup_guard = ActiveRunCleanupGuard::new(
            self.automations.clone(),
            self.session_id.clone(),
            source == RunSource::Schedule,
            automation_task_id.clone(),
            self.runs.clone(),
            run_id.clone(),
            self.live_state.clone(),
        );
        let handle = tokio::spawn(async move {
            let outcome = runner
                .execute(spec, cancel_for_task, discard_for_task)
                .await;
            if self_tx
                .send(SessionCommand::RunFinished {
                    run_id: run_id_for_task,
                    outcome,
                    automation_task_id: automation_task_id_for_task,
                    turn_lease: Some(turn_lease),
                })
                .await
                .is_ok()
            {
                cleanup_guard.disarm();
            }
        });
        self.active_run = Some(ActiveRun {
            run_id,
            cancel,
            discard_on_cancel,
            task: Some(handle),
            automation_task_id,
        });
    }

    pub(crate) fn cancel_active(&self) -> Option<String> {
        let active = self.active_run.as_ref()?;
        active.cancel.cancel();
        Some(active.run_id.clone())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use mio_db::MioDb;
    use mio_model::ChatMessagePart;
    use tokio::sync::oneshot;

    #[test]
    fn active_run_cleanup_guard_releases_schedule_slot_on_drop_or_panic() {
        let db = MioDb::open_in_memory().unwrap();
        let store = AutomationStore::open(db);
        store.register_active_task_run("auto-panic", "s-panic", "Panic Auto");
        assert!(store.check_dispatch_slot("auto-panic").is_err());

        let runs = Arc::new(Mutex::new(HashMap::new()));
        runs.lock().unwrap().insert(
            "run-p".into(),
            RunViewDto {
                run_id: "run-p".into(),
                session_id: "s-panic".into(),
                source: RunSource::Schedule,
                state: "RUNNING".into(),
                result_message_id: None,
                failure_code: None,
                started_at: 1,
            },
        );
        let live = Arc::new(Mutex::new(ActiveReplyState::default()));
        live.lock().unwrap().begin_turn("run-p", "rep-p");

        {
            let _guard = ActiveRunCleanupGuard::new(
                store.clone(),
                "s-panic".into(),
                true,
                Some("auto-panic".into()),
                runs.clone(),
                "run-p".into(),
                live.clone(),
            );
        }

        assert!(
            store.check_dispatch_slot("auto-panic").is_ok(),
            "Drop of ActiveRunCleanupGuard must release automation slot"
        );
        assert_eq!(runs.lock().unwrap().get("run-p").unwrap().state, "FAILED");
        assert!(!live.lock().unwrap().running);
    }

    #[tokio::test]
    async fn actor_shutdown_clears_active_automation_slot() {
        let kernel = crate::AgentKernel::new(MioDb::open_in_memory().unwrap());
        kernel
            .automations()
            .register_active_task_run("auto-sd", "s-sd", "Shutdown Auto");
        assert!(kernel.automations().check_dispatch_slot("auto-sd").is_err());

        let tx = kernel.ensure_session_actor("s-sd").await;
        let (done_tx, done_rx) = oneshot::channel();
        tx.send(SessionCommand::Shutdown {
            discard_partial: true,
            reply: Some(done_tx),
        })
        .await
        .unwrap();
        let _ = done_rx.await;

        assert!(
            kernel.automations().check_dispatch_slot("auto-sd").is_ok(),
            "SessionCommand::Shutdown must clear automation slot for session"
        );
    }

    #[tokio::test]
    async fn removing_queued_schedule_item_clears_automation_slot() {
        let kernel = crate::AgentKernel::new(MioDb::open_in_memory().unwrap());
        let sess = kernel
            .create_session(&mio_model::NewChatDto::default())
            .await
            .unwrap();
        // 注册一个挂起 TCP 假 LLM，保证会话首轮保持在飞态以便第二条 Schedule 进队列
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let srv = tokio::spawn(async move {
            let mut conns = Vec::new();
            while let Ok((s, _)) = listener.accept().await {
                conns.push(s);
            }
        });
        kernel
            .db()
            .upsert_provider(&mio_model::Provider {
                id: "p-hold".into(),
                name: "Hold".into(),
                provider_type: mio_model::ProviderType::OpenAI,
                base_url: format!("http://{addr}"),
                api_key: "sk".into(),
                path: String::new(),
                enabled: true,
                kind: mio_model::ProviderKind::Model,
                thinking_passback: false,
                protocol_config: String::new(),
            })
            .unwrap();
        kernel
            .db()
            .upsert_model(&mio_model::ModelInfo {
                id: "m-hold".into(),
                wire_id: "m-hold".into(),
                name: "Hold".into(),
                provider_id: "p-hold".into(),
                provider_name: "Hold".into(),
                model_type: mio_model::ModelType::Chat,
                input_modalities: Default::default(),
                output_modalities: Default::default(),
                context_tokens: 8192,
                temperature: None,
                top_p: None,
                thinking: None,
                capability_config: String::new(),
                max_output_tokens: None,
            })
            .unwrap();
        kernel.choose_model(Some(&sess.id), "", "m-hold").await.unwrap();

        let _ = kernel
            .send_chat(
                Some(sess.id.clone()),
                &mio_model::NewChatDto::default(),
                vec![ChatMessagePart::Text { content: "user turn".into() }],
                "user",
            )
            .await
            .unwrap();

        // 模拟自动化任务在会话忙碌时排队并占用了自动化槽位
        kernel
            .automations()
            .register_active_task_run("auto-q", &sess.id, "Queued Auto");
        let (_, queued) = kernel
            .send_chat_with_config_override(
                Some(sess.id.clone()),
                &mio_model::NewChatDto::default(),
                vec![ChatMessagePart::Text { content: "auto turn".into() }],
                mio_model::message_source::SCHEDULE,
                None,
                Some("auto-q".into()),
            )
            .await
            .unwrap();
        assert!(queued.queued);
        assert!(kernel.automations().check_dispatch_slot("auto-q").is_err());

        // 撤回该排队自动化条目后，必须立即释放自动化并发槽
        assert!(kernel.remove_pending(&sess.id, &queued.run_id).await);
        assert!(
            kernel.automations().check_dispatch_slot("auto-q").is_ok(),
            "removing queued Schedule item must release automation slot"
        );

        let _ = kernel.stop_session(&sess.id).await;
        srv.abort();
    }

    #[tokio::test]
    async fn same_session_multi_automation_inject_and_queued_wake_never_clobber_active_task() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::sync::Notify;

        let kernel = crate::AgentKernel::new(MioDb::open_in_memory().unwrap());
        let sess = kernel
            .create_session(&mio_model::NewChatDto::default())
            .await
            .unwrap();

        // 受控假 LLM：
        // - 第 1 次请求为 Task A 第 1 步（受 gate1 控制）
        // - 第 2 次请求为 Task A 消费 task-inject 插话（steer）后的第 2 步，立即返回以结束 Task A
        // - 第 3 次请求为排队中的 Task B 首步（受 gate2 控制），此时 Task A 必定已收口释放而 Task B 仍保持占位
        let gate1 = Arc::new(Notify::new());
        let gate2 = Arc::new(Notify::new());
        let req1_seen = Arc::new(Notify::new());
        let req_b_seen = Arc::new(Notify::new());
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let g1 = gate1.clone();
        let g2 = gate2.clone();
        let r1 = req1_seen.clone();
        let rb = req_b_seen.clone();
        let srv = tokio::spawn(async move {
            let mut idx = 0usize;
            while let Ok((mut sock, _)) = listener.accept().await {
                idx += 1;
                let cur = idx;
                let g1 = g1.clone();
                let g2 = g2.clone();
                let r1 = r1.clone();
                let rb = rb.clone();
                tokio::spawn(async move {
                    let mut buf = [0u8; 8192];
                    let _ = sock.read(&mut buf).await;
                    if cur == 1 {
                        r1.notify_one();
                        g1.notified().await;
                    } else if cur == 3 {
                        rb.notify_one();
                        g2.notified().await;
                    }
                    let sse = concat!(
                        "data: {\"id\":\"c1\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"ok\"}}]}\n\n",
                        "data: {\"id\":\"c1\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n",
                        "data: [DONE]\n\n"
                    );
                    let resp = format!(
                        "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                        sse.len(),
                        sse
                    );
                    let _ = sock.write_all(resp.as_bytes()).await;
                });
            }
        });

        kernel
            .db()
            .upsert_provider(&mio_model::Provider {
                id: "p-multi".into(),
                name: "Multi".into(),
                provider_type: mio_model::ProviderType::OpenAI,
                base_url: format!("http://{addr}"),
                api_key: "sk".into(),
                path: String::new(),
                enabled: true,
                kind: mio_model::ProviderKind::Model,
                thinking_passback: false,
                protocol_config: String::new(),
            })
            .unwrap();
        kernel
            .db()
            .upsert_model(&mio_model::ModelInfo {
                id: "m-multi".into(),
                wire_id: "m-multi".into(),
                name: "Multi".into(),
                provider_id: "p-multi".into(),
                provider_name: "Multi".into(),
                model_type: mio_model::ModelType::Chat,
                input_modalities: Default::default(),
                output_modalities: Default::default(),
                context_tokens: 8192,
                temperature: None,
                top_p: None,
                thinking: None,
                capability_config: String::new(),
                max_output_tokens: None,
            })
            .unwrap();
        kernel.choose_model(Some(&sess.id), "", "m-multi").await.unwrap();

        let mk_task = |id: &str, exec: mio_model::ExecutionKind| mio_model::AutomationTask {
            id: id.into(),
            title: id.into(),
            kind: mio_model::AutomationKind::User,
            enabled: true,
            triggers: vec![mio_model::AutomationTrigger::After { delay_seconds: 60 }],
            anchor_type: "SESSION".into(),
            anchor_id: sess.id.clone(),
            execution: exec,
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
            action: mio_model::AutomationAction::Prompt,
            position: mio_model::AutomationPosition::AfterReply,
            return_result: false,
            preset_binding_required: false,
            binding_overrides: serde_json::json!({ "fields": {} }),
            resolved_config: None,
            scope_available: true,
            recipe: None,
            prompt: format!("run {id}"),
            cancel_on_job_id: None,
        };
        kernel
            .automations()
            .upsert(mk_task("task-a", mio_model::ExecutionKind::SessionWake))
            .unwrap();
        kernel
            .automations()
            .upsert(mk_task("task-inject", mio_model::ExecutionKind::Inject))
            .unwrap();
        kernel
            .automations()
            .upsert(mk_task("task-b", mio_model::ExecutionKind::SessionWake))
            .unwrap();

        // 1. Task A（SessionWake）启动并停留在第 1 轮在飞 LLM 请求
        kernel.trigger_automation("task-a", None).await.unwrap();
        tokio::time::timeout(std::time::Duration::from_secs(3), req1_seen.notified())
            .await
            .expect("task-a should reach mock LLM");
        assert!(kernel.automations().is_task_active("task-a"));
        assert_eq!(kernel.automations().active_run_count(), 1);

        // 2. 反例 (a)：Task Inject 命中同一 session_1 并通过 steer 完成释放自身槽位，严禁覆盖或误清 Task A！
        kernel.trigger_automation("task-inject", None).await.unwrap();
        assert!(
            kernel.automations().is_task_active("task-a"),
            "Task A must remain active after Task Inject completes on the same session"
        );
        assert!(!kernel.automations().is_task_active("task-inject"));
        assert_eq!(kernel.automations().active_run_count(), 1);

        // 3. 反例 (b)：Task B（SessionWake）排队进入同一 session_1，两任务同时占位；放行 Task A 完成后，Task B 仍保留在 active_runs！
        kernel.trigger_automation("task-b", None).await.unwrap();
        assert!(kernel.automations().is_task_active("task-a"));
        assert!(kernel.automations().is_task_active("task-b"));
        assert_eq!(kernel.automations().active_run_count(), 2);

        gate1.notify_one();
        tokio::time::timeout(std::time::Duration::from_secs(3), req_b_seen.notified())
            .await
            .expect("task-b should dequeue and start after task-a finishes");
        assert!(
            !kernel.automations().is_task_active("task-a"),
            "finished Task A must be cleared"
        );
        assert!(
            kernel.automations().is_task_active("task-b"),
            "queued/running Task B must remain tracked after Task A finishes on the same session"
        );
        assert_eq!(kernel.automations().active_run_count(), 1);

        // 放行 Task B 完成后，全部槽位归零
        gate2.notify_one();
        for _ in 0..40 {
            if kernel.automations().active_run_count() == 0 {
                break;
            }
            tokio::time::sleep(std::time::Duration::from_millis(25)).await;
        }
        assert_eq!(kernel.automations().active_run_count(), 0);
        srv.abort();
    }
}
