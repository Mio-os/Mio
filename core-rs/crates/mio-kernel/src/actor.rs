use crate::automation::AutomationStore;
use crate::context_view_tools::{ContextViewStore, ToolOutputSpillStore};
use crate::job_goal_tools::GoalStore;
use crate::knowledge_ops::KnowledgePipeline;
use crate::mcp_runtime::McpRuntimeManager;
use crate::media_resolve::MediaResolver;
use crate::memory_extractor::MemoryAutoExtractor;
use crate::node_stores::UserProfileStore;
use crate::runner::{now_epoch_ms, ActiveReplyState, ChatTurnRunner, TurnOutcome, TurnSpec};
use mio_agent::{AgentHookBus, SessionInbox};
use mio_db::MioDb;
use mio_knowledge::MemoryStore;
use mio_llm::{LlmClient, LlmRetryConfig};
use mio_model::{
    message_source, ChatMessagePart, PendingMessageDto, RunSource, RunViewDto, ServerEvent,
    SessionSnapshotDto,
};
use crate::plugin_host::PluginRuntimeBundle;
use mio_plugin::PluginStore;
use mio_session::SessionTraceStore;
use mio_tools::{
    InteractionHub, SkillStore, ToolDescriptionStore, ToolRegistry, ToolRevealRegistry,
    WorkEnvStore, WorkspaceStore,
};
use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, Weak};
use std::time::Duration;
use tokio::sync::{broadcast, mpsc, oneshot, Mutex as AsyncMutex};
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

/// 内存中保留的终态 Run 记录上限（活跃 `RUNNING` 永不淘汰；更早终态已落盘 SQLite，`get_run` 会自动回查）。
pub const MAX_TERMINAL_RUNS_IN_MEMORY: usize = 256;

/// 会话 Actor 无活跃任务且收件箱为空时的空闲卸载超时（超时自动安全注销，下次请求透明懒重建）。
pub const SESSION_ACTOR_IDLE_TTL: Duration = Duration::from_secs(600);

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

/// 重生成前的数据库截断策略（在 Actor 确认空闲后原子执行，防并发误删）。
#[derive(Debug, Clone)]
pub enum RegenerateTruncate {
    None,
    After(String),
    From(String),
}

/// 单个会话 Actor 受理的全部异步指令（严格串行处理本会话状态机，零全局锁）。
#[derive(Debug)]
pub enum SessionCommand {
    Ping {
        reply: oneshot::Sender<String>,
    },
    Send {
        parts: Vec<ChatMessagePart>,
        source: String,
        request_id: Option<String>,
        max_steps: Option<u32>,
        reply: oneshot::Sender<Result<SubmitReply, String>>,
    },
    Regenerate {
        truncate: RegenerateTruncate,
        truncate_after_message_id: Option<String>,
        reply_id: String,
        reply: oneshot::Sender<Option<String>>,
    },
    Stop {
        reply: oneshot::Sender<Option<String>>,
    },
    Cancel {
        reply: oneshot::Sender<bool>,
    },
    EnqueueSteer {
        parts: Vec<ChatMessagePart>,
        source: String,
        reply: oneshot::Sender<bool>,
    },
    DeliverReceipt {
        receipt_id: String,
        parts: Vec<ChatMessagePart>,
        source: String,
    },
    PendingList {
        reply: oneshot::Sender<Vec<PendingMessageDto>>,
    },
    PromotePending {
        pending_id: String,
        reply: oneshot::Sender<bool>,
    },
    RemovePending {
        pending_id: String,
        reply: oneshot::Sender<bool>,
    },
    TakePending {
        pending_id: String,
        reply: oneshot::Sender<Option<Vec<ChatMessagePart>>>,
    },
    TakePendingItem {
        pending_id: String,
        reply: oneshot::Sender<Option<(Vec<ChatMessagePart>, String)>>,
    },
    Snapshot {
        reply: oneshot::Sender<SessionSnapshotDto>,
    },
    RunFinished {
        run_id: String,
        outcome: TurnOutcome,
    },
    Shutdown {
        discard_partial: bool,
        reply: Option<oneshot::Sender<Option<tokio::task::JoinHandle<()>>>>,
    },
}

#[derive(Debug, Clone)]
pub struct SubmitReply {
    pub run_id: String,
    pub queued: bool,
}

struct ActiveRun {
    run_id: String,
    cancel: CancellationToken,
    discard_on_cancel: Arc<AtomicBool>,
    task: Option<tokio::task::JoinHandle<()>>,
}

/// 每会话独立 Tokio Actor：持有本会话的 `SessionInbox`、活跃运行句柄与在飞展示态。
pub struct SessionActor {
    session_id: String,
    rx: mpsc::Receiver<SessionCommand>,
    self_tx: mpsc::Sender<SessionCommand>,
    db: MioDb,
    llm: LlmClient,
    retry_config: LlmRetryConfig,
    events_tx: broadcast::Sender<ServerEvent>,
    runs: Arc<Mutex<HashMap<String, RunViewDto>>>,
    tools: Arc<ToolRegistry>,
    tool_reveal: ToolRevealRegistry,
    context_views: ContextViewStore,
    tool_spills: ToolOutputSpillStore,
    goals: GoalStore,
    tool_descriptions: ToolDescriptionStore,
    interactions: Arc<InteractionHub>,
    workspaces: Arc<WorkspaceStore>,
    workenvs: Arc<WorkEnvStore>,
    skills: Arc<SkillStore>,
    knowledge_pipeline: KnowledgePipeline,
    memory: MemoryStore,
    memory_extractor: MemoryAutoExtractor,
    trace: SessionTraceStore,
    hooks: AgentHookBus,
    mcp_runtime: McpRuntimeManager,
    plugins: Arc<PluginStore>,
    plugin_runtime: PluginRuntimeBundle,
    automations: AutomationStore,
    round_auto_tx: mpsc::UnboundedSender<(String, String)>,
    user_profile: UserProfileStore,
    media_resolver: MediaResolver,
    inbox: SessionInbox,
    live_state: Arc<Mutex<ActiveReplyState>>,
    active_run: Option<ActiveRun>,
    hard_stopped: bool,
    sessions: Weak<AsyncMutex<HashMap<String, mpsc::Sender<SessionCommand>>>>,
    idle_ttl: Duration,
}

impl SessionActor {
    #[allow(clippy::too_many_arguments)]
    pub fn spawn(
        session_id: String, db: MioDb, llm: LlmClient, retry_config: LlmRetryConfig,
        events_tx: broadcast::Sender<ServerEvent>, runs: Arc<Mutex<HashMap<String, RunViewDto>>>,
        sessions: Weak<AsyncMutex<HashMap<String, mpsc::Sender<SessionCommand>>>>,
        tools: Arc<ToolRegistry>, tool_reveal: ToolRevealRegistry, context_views: ContextViewStore,
        tool_spills: ToolOutputSpillStore, goals: GoalStore, tool_descriptions: ToolDescriptionStore,
        interactions: Arc<InteractionHub>, workspaces: Arc<WorkspaceStore>, workenvs: Arc<WorkEnvStore>,
        skills: Arc<SkillStore>, knowledge_pipeline: KnowledgePipeline, memory: MemoryStore,
        memory_extractor: MemoryAutoExtractor, trace: SessionTraceStore, hooks: AgentHookBus,
        mcp_runtime: McpRuntimeManager, plugins: Arc<PluginStore>, plugin_runtime: PluginRuntimeBundle,
        automations: AutomationStore, round_auto_tx: mpsc::UnboundedSender<(String, String)>,
        user_profile: UserProfileStore, media_resolver: MediaResolver,
    ) -> mpsc::Sender<SessionCommand> {
        Self::spawn_with_idle_ttl(
            session_id, db, llm, retry_config, events_tx, runs, sessions, SESSION_ACTOR_IDLE_TTL,
            tools, tool_reveal, context_views, tool_spills, goals, tool_descriptions, interactions,
            workspaces, workenvs, skills, knowledge_pipeline, memory, memory_extractor, trace,
            hooks, mcp_runtime, plugins, plugin_runtime, automations, round_auto_tx, user_profile,
            media_resolver,
        )
    }

    #[allow(clippy::too_many_arguments)]
    pub(crate) fn spawn_with_idle_ttl(
        session_id: String,
        db: MioDb,
        llm: LlmClient,
        retry_config: LlmRetryConfig,
        events_tx: broadcast::Sender<ServerEvent>,
        runs: Arc<Mutex<HashMap<String, RunViewDto>>>,
        sessions: Weak<AsyncMutex<HashMap<String, mpsc::Sender<SessionCommand>>>>,
        idle_ttl: Duration,
        tools: Arc<ToolRegistry>,
        tool_reveal: ToolRevealRegistry,
        context_views: ContextViewStore,
        tool_spills: ToolOutputSpillStore,
        goals: GoalStore,
        tool_descriptions: ToolDescriptionStore,
        interactions: Arc<InteractionHub>,
        workspaces: Arc<WorkspaceStore>,
        workenvs: Arc<WorkEnvStore>,
        skills: Arc<SkillStore>,
        knowledge_pipeline: KnowledgePipeline,
        memory: MemoryStore,
        memory_extractor: MemoryAutoExtractor,
        trace: SessionTraceStore,
        hooks: AgentHookBus,
        mcp_runtime: McpRuntimeManager,
        plugins: Arc<PluginStore>,
        plugin_runtime: PluginRuntimeBundle,
        automations: AutomationStore,
        round_auto_tx: mpsc::UnboundedSender<(String, String)>,
        user_profile: UserProfileStore,
        media_resolver: MediaResolver,
    ) -> mpsc::Sender<SessionCommand> {
        let (tx, rx) = mpsc::channel(64);
        let inbox = {
            let sid = session_id.clone();
            let tx_ev = events_tx.clone();
            SessionInbox::with_on_change(move |items| {
                let _ = tx_ev.send(ServerEvent::PendingQueueState {
                    session_id: sid.clone(),
                    items,
                });
            })
        };
        let actor = Self {
            session_id,
            rx,
            self_tx: tx.clone(),
            db,
            llm,
            retry_config,
            events_tx,
            runs,
            tools,
            tool_reveal,
            context_views,
            tool_spills,
            goals,
            tool_descriptions,
            interactions,
            workspaces,
            workenvs,
            skills,
            knowledge_pipeline,
            memory,
            memory_extractor,
            trace,
            hooks,
            mcp_runtime,
            plugins,
            plugin_runtime,
            automations,
            round_auto_tx,
            user_profile,
            media_resolver,
            inbox,
            live_state: Arc::new(Mutex::new(ActiveReplyState::default())),
            active_run: None,
            hard_stopped: false,
            sessions,
            idle_ttl: idle_ttl.max(Duration::from_millis(10)),
        };
        tokio::spawn(actor.run_loop());
        tx
    }

    async fn try_idle_evict(&mut self) -> bool {
        let Some(sessions) = self.sessions.upgrade() else {
            return false;
        };
        let mut map = sessions.lock().await;
        if self.active_run.is_some()
            || !self.inbox.snapshot_dtos().is_empty()
            || !self.rx.is_empty()
        {
            return false;
        }
        // strong_count() <= 2 表示仅剩 self.self_tx 与 sessions 表内句柄，无任何在途外部调用者，摘除绝对零竞态。
        if self.self_tx.strong_count() > 2 {
            return false;
        }
        if map
            .get(&self.session_id)
            .is_some_and(|tx| tx.same_channel(&self.self_tx))
        {
            map.remove(&self.session_id);
            self.rx.close();
            return true;
        }
        false
    }

    async fn run_loop(mut self) {
        loop {
            let next_cmd = if self.active_run.is_none() && self.inbox.snapshot_dtos().is_empty() {
                match tokio::time::timeout(self.idle_ttl, self.rx.recv()).await {
                    Ok(cmd) => cmd,
                    Err(_) => {
                        if self.try_idle_evict().await {
                            break;
                        }
                        continue;
                    }
                }
            } else {
                self.rx.recv().await
            };
            let Some(cmd) = next_cmd else {
                break;
            };
            match cmd {
                SessionCommand::Ping { reply } => {
                    let _ = reply.send(format!("actor:{}:alive", self.session_id));
                }
                SessionCommand::Send {
                    parts,
                    source,
                    request_id,
                    max_steps,
                    reply,
                } => {
                    self.hard_stopped = false;
                    if self.active_run.is_some() {
                        match self.inbox.try_offer_turn(parts, source) {
                            Ok(item) => {
                                let _ = reply.send(Ok(SubmitReply {
                                    run_id: item.id,
                                    queued: true,
                                }));
                            }
                            Err(err) => {
                                let _ = reply.send(Err(err));
                            }
                        }
                    } else {
                        let run_id = Uuid::new_v4().to_string();
                        let clean_req = request_id
                            .map(|s| s.trim().to_string())
                            .filter(|s| !s.is_empty());
                        let reply_id = clean_req
                            .clone()
                            .unwrap_or_else(|| Uuid::new_v4().to_string());
                        let user_message_id = clean_req.map(|r| format!("user_{r}"));
                        let run_source = RunSource::parse_wire(&source);
                        self.start_turn(
                            TurnSpec {
                                session_id: self.session_id.clone(),
                                run_id: run_id.clone(),
                                reply_id,
                                user_message_id,
                                user_parts: Some(parts),
                                user_source: source,
                                target_slot_id: None,
                                truncate_after_message_id: None,
                                max_steps,
                            },
                            run_source,
                        );
                        let _ = reply.send(Ok(SubmitReply {
                            run_id,
                            queued: false,
                        }));
                    }
                }
                SessionCommand::Regenerate {
                    truncate,
                    truncate_after_message_id,
                    reply_id,
                    reply,
                } => {
                    if self.active_run.is_some() {
                        let _ = reply.send(None);
                        continue;
                    }
                    // 单轨 Agent 语义：确认会话空闲后再截断目标之后的旧消息并立刻广播刷新，杜绝多出第 3 条或孤儿下文。
                    if !matches!(truncate, RegenerateTruncate::None) {
                        let db = self.db.clone();
                        let res = db
                            .run_blocking(move |d| {
                                match &truncate {
                                    RegenerateTruncate::After(mid) => d.reset_after(mid)?,
                                    RegenerateTruncate::From(mid) => d.reset_from(mid)?,
                                    RegenerateTruncate::None => {}
                                }
                                let _ = d.prune_unreferenced_blobs();
                                Ok(())
                            })
                            .await;
                        if res.is_err() {
                            let _ = reply.send(None);
                            continue;
                        }
                        let _ = self.events_tx.send(ServerEvent::Invalidate {
                            scope: mio_model::invalidate_scopes::MESSAGES.to_string(),
                            id: Some(self.session_id.clone()),
                            reply_id: None,
                            message: None,
                            versions: None,
                        });
                    }
                    self.hard_stopped = false;
                    let run_id = Uuid::new_v4().to_string();
                    let rid = if reply_id.trim().is_empty() {
                        Uuid::new_v4().to_string()
                    } else {
                        reply_id
                    };
                    self.start_turn(
                        TurnSpec {
                            session_id: self.session_id.clone(),
                            run_id: run_id.clone(),
                            reply_id: rid,
                            user_message_id: None,
                            user_parts: None,
                            user_source: "user".to_string(),
                            target_slot_id: None,
                            truncate_after_message_id,
                            max_steps: None,
                        },
                        RunSource::User,
                    );
                    let _ = reply.send(Some(run_id));
                }
                SessionCommand::Stop { reply } => {
                    self.hard_stopped = true;
                    self.goals.stop(&self.session_id);
                    let stopped = self.cancel_active();
                    let _ = reply.send(stopped);
                }
                SessionCommand::Cancel { reply } => {
                    self.goals.stop(&self.session_id);
                    let cancelled = self.cancel_active().is_some();
                    let _ = reply.send(cancelled);
                }
                SessionCommand::EnqueueSteer {
                    parts,
                    source,
                    reply,
                } => {
                    if parts.is_empty() || self.active_run.is_none() {
                        let _ = reply.send(false);
                        continue;
                    }
                    if self.inbox.try_offer_steer(parts, source).is_ok() {
                        let _ = reply.send(true);
                    } else {
                        let _ = reply.send(false);
                    }
                }
                SessionCommand::DeliverReceipt {
                    receipt_id,
                    parts,
                    source,
                } => {
                    if parts.is_empty() {
                        continue;
                    }
                    self.inbox.offer_receipt(receipt_id, parts, source);
                    // 若父会话当前已空闲且未被用户硬停止，立即拉起后续回合消费该回执
                    if !self.hard_stopped && self.active_run.is_none() {
                        if let Some(next) = self.inbox.take_next_turn() {
                            let next_run_id = Uuid::new_v4().to_string();
                            let next_reply_id = Uuid::new_v4().to_string();
                            let next_source = RunSource::parse_wire(&next.source);
                            self.start_turn(
                                TurnSpec {
                                    session_id: self.session_id.clone(),
                                    run_id: next_run_id,
                                    reply_id: next_reply_id,
                                    user_message_id: None,
                                    user_parts: Some(next.parts),
                                    user_source: next.source,
                                    target_slot_id: None,
                                    truncate_after_message_id: None,
                                    max_steps: None,
                                },
                                next_source,
                            );
                        }
                    }
                }
                SessionCommand::PendingList { reply } => {
                    let _ = reply.send(self.inbox.snapshot_dtos());
                }
                SessionCommand::PromotePending { pending_id, reply } => {
                    let ok = self.inbox.promote(&pending_id);
                    let _ = reply.send(ok);
                }
                SessionCommand::RemovePending { pending_id, reply } => {
                    let ok = self.inbox.remove(&pending_id);
                    let _ = reply.send(ok);
                }
                SessionCommand::TakePending { pending_id, reply } => {
                    let taken = self.inbox.take_by_id(&pending_id).map(|i| i.parts);
                    let _ = reply.send(taken);
                }
                SessionCommand::TakePendingItem { pending_id, reply } => {
                    let taken = self
                        .inbox
                        .take_by_id(&pending_id)
                        .map(|i| (i.parts, i.source));
                    let _ = reply.send(taken);
                }
                SessionCommand::Snapshot { reply } => {
                    let live = self.live_state.lock().expect("live_state lock poisoned").clone();
                    let (approvals, questions) =
                        self.interactions.snapshot_interactions(&self.session_id);
                    let permission = self.interactions.permission_state(&self.session_id);
                    let todos = self.interactions.todos(&self.session_id);
                    let snap = SessionSnapshotDto {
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
                    };
                    let _ = reply.send(snap);
                }
                SessionCommand::RunFinished { run_id, outcome } => {
                    let mut finished_source = RunSource::User;
                    let mut terminal_rec: Option<RunViewDto> = None;
                    if let Ok(mut runs) = self.runs.lock() {
                        if let Some(rec) = runs.get_mut(&run_id) {
                            rec.state = outcome.state.to_string();
                            rec.result_message_id = outcome.result_message_id.clone();
                            rec.failure_code = outcome.failure_code.clone();
                            finished_source = rec.source;
                            terminal_rec = Some(rec.clone());
                        }
                        prune_terminal_runs(&mut runs, MAX_TERMINAL_RUNS_IN_MEMORY);
                    }
                    if let Some(rec) = terminal_rec {
                        let _ = self.db.save_run_terminal(&rec);
                    }
                    if finished_source == RunSource::Schedule {
                        if outcome.state == "FAILED" {
                            let reason = outcome
                                .failure_code
                                .clone()
                                .unwrap_or_else(|| "自动化执行失败".to_string());
                            self.automations.record_session_error(&self.session_id, reason);
                        }
                        self.automations.clear_active_run(&self.session_id);
                    }
                    if self
                        .active_run
                        .as_ref()
                        .map(|r| r.run_id == run_id)
                        .unwrap_or(false)
                    {
                        self.active_run = None;
                        if let Ok(mut live) = self.live_state.lock() {
                            if live.live.as_ref().and_then(|v| v.run_id.as_deref())
                                == Some(run_id.as_str())
                            {
                                live.clear();
                            }
                        }
                    }
                    // 非定时触发回合完成时，推进所有匹配的 ROUNDS 自动化游标并派发到期任务
                    if outcome.state == "COMPLETED" && finished_source != RunSource::Schedule {
                        let due = self
                            .automations
                            .on_session_turn_completed(&self.session_id, &run_id);
                        for task in due {
                            let _ = self
                                .round_auto_tx
                                .send((task.id, self.session_id.clone()));
                        }
                    }

                    // 未被用户硬停止时，优先拉起排队回合；若无排队且存在活跃长期目标则自动续跑下一轮
                    if !self.hard_stopped && self.active_run.is_none() {
                        if let Some(next) = self.inbox.take_next_turn() {
                            let next_run_id = Uuid::new_v4().to_string();
                            let next_reply_id = Uuid::new_v4().to_string();
                            let next_source = RunSource::parse_wire(&next.source);
                            self.start_turn(
                                TurnSpec {
                                    session_id: self.session_id.clone(),
                                    run_id: next_run_id,
                                    reply_id: next_reply_id,
                                    user_message_id: None,
                                    user_parts: Some(next.parts),
                                    user_source: next.source,
                                    target_slot_id: None,
                                    truncate_after_message_id: None,
                                    max_steps: None,
                                },
                                next_source,
                            );
                        } else if outcome.state == "COMPLETED" {
                            if let Some(next_goal) = self.goals.advance_for_next_turn(&self.session_id) {
                                let next_run_id = Uuid::new_v4().to_string();
                                let next_reply_id = Uuid::new_v4().to_string();
                                let turn_label = if next_goal.max_turns > 0 {
                                    format!("第 {}/{} 轮", next_goal.turn_count + 1, next_goal.max_turns)
                                } else {
                                    format!("第 {} 轮", next_goal.turn_count + 1)
                                };
                                let prompt = format!(
                                    "继续推进当前目标（{turn_label}）：{}\n若已完成全部验证与交付，请调用 `goal_complete` 收尾。",
                                    next_goal.text
                                );
                                self.start_turn(
                                    TurnSpec {
                                        session_id: self.session_id.clone(),
                                        run_id: next_run_id,
                                        reply_id: next_reply_id,
                                        user_message_id: None,
                                        user_parts: Some(vec![ChatMessagePart::Text { content: prompt }]),
                                        user_source: message_source::GOAL.to_string(),
                                        target_slot_id: None,
                                        truncate_after_message_id: None,
                                        max_steps: None,
                                    },
                                    RunSource::Goal,
                                );
                            }
                        }
                    }
                }
                SessionCommand::Shutdown {
                    discard_partial,
                    reply,
                } => {
                    self.hard_stopped = true;
                    self.goals.stop(&self.session_id);
                    let handle = self.active_run.take().and_then(|mut active| {
                        if discard_partial {
                            active.discard_on_cancel.store(true, Ordering::SeqCst);
                        }
                        active.cancel.cancel();
                        active.task.take()
                    });
                    if let Ok(mut live) = self.live_state.lock() {
                        live.clear();
                    }
                    self.rx.close();
                    if let Some(tx) = reply {
                        let _ = tx.send(handle);
                    }
                    break;
                }
            }
        }
    }

    fn start_turn(&mut self, spec: TurnSpec, source: RunSource) {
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
            tools: self.tools.clone(),
            tool_reveal: self.tool_reveal.clone(),
            context_views: self.context_views.clone(),
            tool_spills: self.tool_spills.clone(),
            goals: self.goals.clone(),
            tool_descriptions: self.tool_descriptions.clone(),
            interactions: self.interactions.clone(),
            workspaces: self.workspaces.clone(),
            workenvs: self.workenvs.clone(),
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
        let handle = tokio::spawn(async move {
            let outcome = runner
                .execute(spec, cancel_for_task, discard_for_task)
                .await;
            let _ = self_tx
                .send(SessionCommand::RunFinished {
                    run_id: run_id_for_task,
                    outcome,
                })
                .await;
        });
        self.active_run = Some(ActiveRun {
            run_id,
            cancel,
            discard_on_cancel,
            task: Some(handle),
        });
    }

    fn cancel_active(&self) -> Option<String> {
        let active = self.active_run.as_ref()?;
        active.cancel.cancel();
        Some(active.run_id.clone())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use mio_model::RunSource;

    fn make_run(id: &str, session_id: &str, state: &str, started_at: i64) -> RunViewDto {
        RunViewDto {
            run_id: id.into(),
            session_id: session_id.into(),
            source: RunSource::User,
            state: state.into(),
            result_message_id: None,
            failure_code: None,
            started_at,
        }
    }

    #[test]
    fn prune_terminal_runs_caps_terminal_and_preserves_running() {
        let mut runs = HashMap::new();
        runs.insert("r-live".into(), make_run("r-live", "s1", "RUNNING", 1));
        for i in 0..6 {
            let id = format!("r-done-{i}");
            runs.insert(id.clone(), make_run(&id, "s1", "COMPLETED", 100 + i));
        }
        prune_terminal_runs(&mut runs, 3);
        assert!(runs.contains_key("r-live"), "RUNNING 状态不可被淘汰");
        assert_eq!(runs.len(), 4);
        assert!(runs.contains_key("r-done-3") && runs.contains_key("r-done-4") && runs.contains_key("r-done-5"));
        assert!(!runs.contains_key("r-done-0"));

        let shared = Arc::new(Mutex::new(runs));
        remove_runs_for_session(&shared, "s1");
        assert!(shared.lock().unwrap().is_empty(), "删会话必须清掉该会话全部 run 记录");
    }

    #[tokio::test]
    async fn idle_session_actor_evicts_itself_without_leaking_map_entry() {
        let kernel = crate::AgentKernel::new(MioDb::open_in_memory().unwrap());
        let tx = kernel
            .spawn_actor_with_idle_ttl("s-idle", Duration::from_millis(30))
            .await;

        // 1. 外部持有 tx 时（strong_count == 3），即使超 TTL 也不得驱逐（零竞态反例）
        tokio::time::sleep(Duration::from_millis(60)).await;
        assert!(kernel.has_session_actor("s-idle").await);
        let (ptx, prx) = oneshot::channel();
        tx.send(SessionCommand::Ping { reply: ptx }).await.unwrap();
        assert_eq!(prx.await.unwrap(), "actor:s-idle:alive");

        // 2. 释放外部句柄后，空闲超过 TTL 自动安全卸载并移除 map 条目
        drop(tx);
        for _ in 0..20 {
            tokio::time::sleep(Duration::from_millis(20)).await;
            if !kernel.has_session_actor("s-idle").await {
                break;
            }
        }
        assert!(
            !kernel.has_session_actor("s-idle").await,
            "空闲 SessionActor 应在超时后自动注销释放内存"
        );
    }
}
