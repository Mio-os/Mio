use crate::actor_guards::prune_terminal_runs;
pub(crate) use crate::actor_guards::{remove_runs_for_session, MAX_TERMINAL_RUNS_IN_MEMORY};
use crate::automation::AutomationStore;
use crate::context_view_tools::{ContextViewStore, ToolOutputSpillStore};
use crate::job_goal_tools::GoalStore;
use crate::knowledge_ops::KnowledgePipeline;
use crate::mcp_runtime::McpRuntimeManager;
use crate::media_resolve::MediaResolver;
use crate::memory_extractor::MemoryAutoExtractor;
use crate::node_stores::UserProfileStore;
use crate::runner::{ActiveReplyState, TurnOutcome, TurnSpec};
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
    ContainerStore, WorkspaceStore,
};
use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, Weak};
use std::time::Duration;
use tokio::sync::{broadcast, mpsc, oneshot, Mutex as AsyncMutex};
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

/// 会话 Actor 无活跃任务且收件箱为空时的空闲卸载超时（超时自动安全注销，下次请求透明懒重建）。
pub const SESSION_ACTOR_IDLE_TTL: Duration = Duration::from_secs(600);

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
        turn_config_override: Option<serde_json::Value>,
        automation_task_id: Option<String>,
        initiated_by_plugin_id: Option<String>,
        reply: oneshot::Sender<Result<SubmitReply, String>>,
    },
    Regenerate {
        truncate: RegenerateTruncate,
        truncate_after_message_id: Option<String>,
        reply_id: String,
        initiated_by_plugin_id: Option<String>,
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
        keepalive_lease: Option<crate::keepalive_tracker::BackgroundJobKeepAliveLease>,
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
        automation_task_id: Option<String>,
        turn_lease: Option<crate::keepalive_tracker::TurnKeepAliveLease>,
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

pub(crate) struct ActiveRun {
    pub(crate) run_id: String,
    pub(crate) cancel: CancellationToken,
    pub(crate) discard_on_cancel: Arc<AtomicBool>,
    pub(crate) task: Option<tokio::task::JoinHandle<()>>,
    pub(crate) automation_task_id: Option<String>,
}

#[derive(Debug, Default)]
pub(crate) struct PendingTurnMeta {
    pub(crate) turn_config_override: Option<serde_json::Value>,
    pub(crate) automation_task_id: Option<String>,
    pub(crate) initiated_by_plugin_id: Option<String>,
}

/// 每会话独立 Tokio Actor：持有本会话的 `SessionInbox`、活跃运行句柄与在飞展示态。
pub struct SessionActor {
    pub(crate) session_id: String,
    rx: mpsc::Receiver<SessionCommand>,
    pub(crate) self_tx: mpsc::Sender<SessionCommand>,
    pub(crate) db: MioDb,
    pub(crate) llm: LlmClient,
    pub(crate) retry_config: LlmRetryConfig,
    pub(crate) events_tx: broadcast::Sender<ServerEvent>,
    pub(crate) runs: Arc<Mutex<HashMap<String, RunViewDto>>>,
    pub(crate) processes: Arc<mio_tools::ProcessManager>,
    pub(crate) tools: Arc<ToolRegistry>,
    pub(crate) tool_reveal: ToolRevealRegistry,
    pub(crate) context_views: ContextViewStore,
    pub(crate) tool_spills: ToolOutputSpillStore,
    pub(crate) goals: GoalStore,
    pub(crate) tool_descriptions: ToolDescriptionStore,
    pub(crate) interactions: Arc<InteractionHub>,
    pub(crate) workspaces: Arc<WorkspaceStore>,
    pub(crate) containers: Arc<ContainerStore>,
    pub(crate) skills: Arc<SkillStore>,
    pub(crate) knowledge_pipeline: KnowledgePipeline,
    pub(crate) memory: MemoryStore,
    pub(crate) memory_extractor: MemoryAutoExtractor,
    pub(crate) trace: SessionTraceStore,
    pub(crate) hooks: AgentHookBus,
    pub(crate) mcp_runtime: McpRuntimeManager,
    pub(crate) plugins: Arc<PluginStore>,
    pub(crate) plugin_runtime: PluginRuntimeBundle,
    pub(crate) automations: AutomationStore,
    pub(crate) round_auto_tx: mpsc::Sender<(String, String)>,
    pub(crate) user_profile: UserProfileStore,
    pub(crate) media_resolver: MediaResolver,
    pub(crate) keepalive: crate::keepalive_tracker::WeakKeepAliveTracker,
    pub(crate) inbox: SessionInbox,
    pub(crate) pending_turn_meta: HashMap<String, PendingTurnMeta>,
    pub(crate) live_state: Arc<Mutex<ActiveReplyState>>,
    pub(crate) active_run: Option<ActiveRun>,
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
        processes: Arc<mio_tools::ProcessManager>,
        tools: Arc<ToolRegistry>, tool_reveal: ToolRevealRegistry, context_views: ContextViewStore,
        tool_spills: ToolOutputSpillStore, goals: GoalStore, tool_descriptions: ToolDescriptionStore,
        interactions: Arc<InteractionHub>, workspaces: Arc<WorkspaceStore>, containers: Arc<ContainerStore>,
        skills: Arc<SkillStore>, knowledge_pipeline: KnowledgePipeline, memory: MemoryStore,
        memory_extractor: MemoryAutoExtractor, trace: SessionTraceStore, hooks: AgentHookBus,
        mcp_runtime: McpRuntimeManager, plugins: Arc<PluginStore>, plugin_runtime: PluginRuntimeBundle,
        automations: AutomationStore, round_auto_tx: mpsc::Sender<(String, String)>,
        user_profile: UserProfileStore, media_resolver: MediaResolver,
        keepalive: crate::keepalive_tracker::WeakKeepAliveTracker,
    ) -> mpsc::Sender<SessionCommand> {
        Self::spawn_with_idle_ttl(
            session_id, db, llm, retry_config, events_tx, runs, sessions, SESSION_ACTOR_IDLE_TTL,
            processes, tools, tool_reveal, context_views, tool_spills, goals, tool_descriptions, interactions,
            workspaces, containers, skills, knowledge_pipeline, memory, memory_extractor, trace,
            hooks, mcp_runtime, plugins, plugin_runtime, automations, round_auto_tx, user_profile,
            media_resolver, keepalive,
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
        processes: Arc<mio_tools::ProcessManager>,
        tools: Arc<ToolRegistry>,
        tool_reveal: ToolRevealRegistry,
        context_views: ContextViewStore,
        tool_spills: ToolOutputSpillStore,
        goals: GoalStore,
        tool_descriptions: ToolDescriptionStore,
        interactions: Arc<InteractionHub>,
        workspaces: Arc<WorkspaceStore>,
        containers: Arc<ContainerStore>,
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
        round_auto_tx: mpsc::Sender<(String, String)>,
        user_profile: UserProfileStore,
        media_resolver: MediaResolver,
        keepalive: crate::keepalive_tracker::WeakKeepAliveTracker,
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
            .with_allowed_attachment_roots(media_resolver.allowed_roots().to_vec())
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
            processes,
            tools,
            tool_reveal,
            context_views,
            tool_spills,
            goals,
            tool_descriptions,
            interactions,
            workspaces,
            containers,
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
            keepalive,
            inbox,
            pending_turn_meta: HashMap::new(),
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
                    turn_config_override,
                    automation_task_id,
                    initiated_by_plugin_id,
                    reply,
                } => {
                    self.hard_stopped = false;
                    if self.active_run.is_some() {
                        match self.inbox.try_offer_turn(parts, source) {
                            Ok(item) => {
                                if turn_config_override.is_some()
                                    || automation_task_id.is_some()
                                    || initiated_by_plugin_id.is_some()
                                {
                                    self.pending_turn_meta.insert(
                                        item.id.clone(),
                                        PendingTurnMeta {
                                            turn_config_override,
                                            automation_task_id,
                                            initiated_by_plugin_id,
                                        },
                                    );
                                }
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
                        if let Some(ref pid) = initiated_by_plugin_id {
                            crate::plugin_host_domain::record_plugin_run_owner(&run_id, pid);
                        }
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
                                turn_config_override,
                                automation_task_id,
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
                    initiated_by_plugin_id,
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
                    if let Some(ref pid) = initiated_by_plugin_id {
                        crate::plugin_host_domain::record_plugin_run_owner(&run_id, pid);
                    }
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
                            turn_config_override: None,
                            automation_task_id: None,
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
                    keepalive_lease,
                } => {
                    if parts.is_empty() {
                        drop(keepalive_lease);
                        continue;
                    }
                    self.inbox.offer_receipt(receipt_id, parts, source);
                    // 若父会话当前已空闲且未被用户硬停止，立即拉起后续回合消费该回执，在 start_turn 新租约生效后再释放回执租约
                    if !self.hard_stopped && self.active_run.is_none() {
                        if let Some(next) = self.inbox.take_next_turn() {
                            let next_run_id = Uuid::new_v4().to_string();
                            let next_reply_id = Uuid::new_v4().to_string();
                            let next_source = RunSource::parse_wire(&next.source);
                            let next_meta = self.pending_turn_meta.remove(&next.id).unwrap_or_default();
                            if let Some(ref pid) = next_meta.initiated_by_plugin_id {
                                crate::plugin_host_domain::record_plugin_run_owner(&next_run_id, pid);
                            }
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
                                    turn_config_override: next_meta.turn_config_override,
                                    automation_task_id: next_meta.automation_task_id,
                                },
                                next_source,
                            );
                        }
                    }
                    drop(keepalive_lease);
                }
                SessionCommand::PendingList { reply } => {
                    let _ = reply.send(self.inbox.snapshot_dtos());
                }
                SessionCommand::PromotePending { pending_id, reply } => {
                    let ok = self.inbox.promote(&pending_id);
                    if ok {
                        if let Some(tid) = self
                            .pending_turn_meta
                            .remove(&pending_id)
                            .and_then(|m| m.automation_task_id)
                        {
                            self.automations.clear_active_run_by_task(&tid);
                        }
                    }
                    let _ = reply.send(ok);
                }
                SessionCommand::RemovePending { pending_id, reply } => {
                    let removed = self.remove_or_take_pending(&pending_id);
                    let _ = reply.send(removed.is_some());
                }
                SessionCommand::TakePending { pending_id, reply } => {
                    let taken = self.remove_or_take_pending(&pending_id).map(|i| i.parts);
                    let _ = reply.send(taken);
                }
                SessionCommand::TakePendingItem { pending_id, reply } => {
                    let taken = self
                        .remove_or_take_pending(&pending_id)
                        .map(|i| (i.parts, i.source));
                    let _ = reply.send(taken);
                }
                SessionCommand::Snapshot { reply } => {
                    let _ = reply.send(self.build_snapshot());
                }
                SessionCommand::RunFinished {
                    run_id,
                    outcome,
                    automation_task_id,
                    turn_lease,
                } => {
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
                        let db = self.db.clone();
                        if let Err(err) = db.run_blocking(move |d| d.save_run_terminal(&rec)).await {
                            tracing::warn!(
                                run_id = %run_id,
                                session_id = %self.session_id,
                                error = %err,
                                "持久化运行终态失败"
                            );
                        }
                    }
                    let effective_task_id = automation_task_id.or_else(|| {
                        self.active_run
                            .as_ref()
                            .filter(|r| r.run_id == run_id)
                            .and_then(|r| r.automation_task_id.clone())
                    });
                    if finished_source == RunSource::Schedule {
                        if outcome.state == "FAILED" {
                            let reason = outcome
                                .failure_code
                                .clone()
                                .unwrap_or_else(|| "自动化执行失败".to_string());
                            self.automations.record_session_error(&self.session_id, reason);
                        }
                        if let Some(ref tid) = effective_task_id {
                            self.automations.clear_active_run_by_task(tid);
                        } else {
                            self.automations
                                .clear_active_run_by_task(&format!("session:{}", self.session_id));
                        }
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
                            if self
                                .round_auto_tx
                                .try_send((task.id.clone(), self.session_id.clone()))
                                .is_err()
                            {
                                tracing::warn!(
                                    task_id = %task.id,
                                    session_id = %self.session_id,
                                    "round automation queue full or closed; dropping trigger"
                                );
                            }
                        }
                    }

                    // 未被用户硬停止时，优先拉起排队回合；若无排队且存在活跃长期目标则自动续跑下一轮
                    if !self.hard_stopped && self.active_run.is_none() {
                        if let Some(next) = self.inbox.take_next_turn() {
                            let next_run_id = Uuid::new_v4().to_string();
                            let next_reply_id = Uuid::new_v4().to_string();
                            let next_source = RunSource::parse_wire(&next.source);
                            let next_meta = self.pending_turn_meta.remove(&next.id).unwrap_or_default();
                            if let Some(ref pid) = next_meta.initiated_by_plugin_id {
                                crate::plugin_host_domain::record_plugin_run_owner(&next_run_id, pid);
                            }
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
                                    turn_config_override: next_meta.turn_config_override,
                                    automation_task_id: next_meta.automation_task_id,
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
                                        turn_config_override: None,
                                        automation_task_id: None,
                                    },
                                    RunSource::Goal,
                                );
                            }
                        }
                    }
                    drop(turn_lease);
                }
                SessionCommand::Shutdown {
                    discard_partial,
                    reply,
                } => {
                    self.hard_stopped = true;
                    self.goals.stop(&self.session_id);
                    self.pending_turn_meta.clear();
                    self.automations
                        .clear_active_runs_for_session(&self.session_id);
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
