use crate::mcp_runtime::McpRuntimeManager;
use crate::memory_extractor::MemoryAutoExtractor;
use crate::node_stores::UserProfileStore;
use crate::runner::{now_epoch_ms, ActiveReplyState, ChatTurnRunner, TurnOutcome, TurnSpec};
use mio_agent::{AgentHookBus, SessionInbox};
use mio_db::MioDb;
use mio_knowledge::MemoryStore;
use mio_llm::{LlmClient, LlmRetryConfig};
use mio_model::{
    ChatMessagePart, PendingMessageDto, RunSource, RunViewDto, ServerEvent, SessionSnapshotDto,
};
use mio_session::SessionTraceStore;
use mio_tools::{InteractionHub, SkillStore, ToolDescriptionStore, ToolRegistry, WorkspaceStore};
use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use tokio::sync::{broadcast, mpsc, oneshot};
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

/// 单个会话 Actor 受理的全部异步指令（严格串行处理本会话状态机，零全局锁）。
#[derive(Debug)]
pub enum SessionCommand {
    Ping {
        reply: oneshot::Sender<String>,
    },
    Send {
        parts: Vec<ChatMessagePart>,
        source: String,
        reply: oneshot::Sender<SubmitReply>,
    },
    Regenerate {
        target_slot_id: Option<String>,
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
    Snapshot {
        reply: oneshot::Sender<SessionSnapshotDto>,
    },
    RunFinished {
        run_id: String,
        outcome: TurnOutcome,
    },
    Shutdown,
}

#[derive(Debug, Clone)]
pub struct SubmitReply {
    pub run_id: String,
    pub queued: bool,
}

struct ActiveRun {
    run_id: String,
    cancel: CancellationToken,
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
    tool_descriptions: ToolDescriptionStore,
    interactions: Arc<InteractionHub>,
    workspaces: Arc<WorkspaceStore>,
    skills: Arc<SkillStore>,
    memory: MemoryStore,
    memory_extractor: MemoryAutoExtractor,
    trace: SessionTraceStore,
    hooks: AgentHookBus,
    mcp_runtime: McpRuntimeManager,
    user_profile: UserProfileStore,
    inbox: SessionInbox,
    live_state: Arc<Mutex<ActiveReplyState>>,
    active_run: Option<ActiveRun>,
    hard_stopped: bool,
}

impl SessionActor {
    #[allow(clippy::too_many_arguments)]
    pub fn spawn(
        session_id: String,
        db: MioDb,
        llm: LlmClient,
        retry_config: LlmRetryConfig,
        events_tx: broadcast::Sender<ServerEvent>,
        runs: Arc<Mutex<HashMap<String, RunViewDto>>>,
        tools: Arc<ToolRegistry>,
        tool_descriptions: ToolDescriptionStore,
        interactions: Arc<InteractionHub>,
        workspaces: Arc<WorkspaceStore>,
        skills: Arc<SkillStore>,
        memory: MemoryStore,
        memory_extractor: MemoryAutoExtractor,
        trace: SessionTraceStore,
        hooks: AgentHookBus,
        mcp_runtime: McpRuntimeManager,
        user_profile: UserProfileStore,
    ) -> mpsc::Sender<SessionCommand> {
        let (tx, rx) = mpsc::channel(64);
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
            tool_descriptions,
            interactions,
            workspaces,
            skills,
            memory,
            memory_extractor,
            trace,
            hooks,
            mcp_runtime,
            user_profile,
            inbox: SessionInbox::new(),
            live_state: Arc::new(Mutex::new(ActiveReplyState::default())),
            active_run: None,
            hard_stopped: false,
        };
        tokio::spawn(actor.run_loop());
        tx
    }

    async fn run_loop(mut self) {
        while let Some(cmd) = self.rx.recv().await {
            match cmd {
                SessionCommand::Ping { reply } => {
                    let _ = reply.send(format!("actor:{}:alive", self.session_id));
                }
                SessionCommand::Send {
                    parts,
                    source,
                    reply,
                } => {
                    self.hard_stopped = false;
                    if self.active_run.is_some() {
                        let item = self.inbox.offer_turn(parts, source);
                        self.publish_pending_queue();
                        let _ = reply.send(SubmitReply {
                            run_id: item.id,
                            queued: true,
                        });
                    } else {
                        let run_id = Uuid::new_v4().to_string();
                        let reply_id = Uuid::new_v4().to_string();
                        let run_source = RunSource::parse_wire(&source);
                        self.start_turn(
                            TurnSpec {
                                session_id: self.session_id.clone(),
                                run_id: run_id.clone(),
                                reply_id,
                                user_parts: Some(parts),
                                user_source: source,
                                target_slot_id: None,
                                truncate_after_message_id: None,
                            },
                            run_source,
                        );
                        let _ = reply.send(SubmitReply {
                            run_id,
                            queued: false,
                        });
                    }
                }
                SessionCommand::Regenerate {
                    target_slot_id,
                    truncate_after_message_id,
                    reply_id,
                    reply,
                } => {
                    if self.active_run.is_some() {
                        let _ = reply.send(None);
                        continue;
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
                            user_parts: None,
                            user_source: "user".to_string(),
                            target_slot_id,
                            truncate_after_message_id,
                        },
                        RunSource::User,
                    );
                    let _ = reply.send(Some(run_id));
                }
                SessionCommand::Stop { reply } => {
                    self.hard_stopped = true;
                    let stopped = self.cancel_active();
                    let _ = reply.send(stopped);
                }
                SessionCommand::Cancel { reply } => {
                    let cancelled = self.cancel_active().is_some();
                    let _ = reply.send(cancelled);
                }
                SessionCommand::EnqueueSteer {
                    parts,
                    source,
                    reply,
                } => {
                    if parts.is_empty() {
                        let _ = reply.send(false);
                        continue;
                    }
                    self.inbox.offer_steer(parts, source);
                    self.publish_pending_queue();
                    let _ = reply.send(true);
                }
                SessionCommand::PendingList { reply } => {
                    let _ = reply.send(self.inbox.snapshot_dtos());
                }
                SessionCommand::PromotePending { pending_id, reply } => {
                    let ok = self.inbox.promote(&pending_id);
                    if ok {
                        self.publish_pending_queue();
                    }
                    let _ = reply.send(ok);
                }
                SessionCommand::RemovePending { pending_id, reply } => {
                    let ok = self.inbox.remove(&pending_id);
                    if ok {
                        self.publish_pending_queue();
                    }
                    let _ = reply.send(ok);
                }
                SessionCommand::TakePending { pending_id, reply } => {
                    let taken = self.inbox.take_by_id(&pending_id).map(|i| i.parts);
                    if taken.is_some() {
                        self.publish_pending_queue();
                    }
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
                        running: self.active_run.is_some() || live.running,
                        live: live.live,
                        goal: None,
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
                    if let Ok(mut runs) = self.runs.lock() {
                        if let Some(rec) = runs.get_mut(&run_id) {
                            rec.state = outcome.state.to_string();
                            rec.result_message_id = outcome.result_message_id;
                            rec.failure_code = outcome.failure_code;
                        }
                    }
                    if self
                        .active_run
                        .as_ref()
                        .map(|r| r.run_id == run_id)
                        .unwrap_or(false)
                    {
                        self.active_run = None;
                    }

                    // 未被用户硬停止时，自动拉起收件箱中的下一条排队回合
                    if !self.hard_stopped && self.active_run.is_none() {
                        if let Some(next) = self.inbox.take_next_turn() {
                            self.publish_pending_queue();
                            let next_run_id = Uuid::new_v4().to_string();
                            let next_reply_id = Uuid::new_v4().to_string();
                            let next_source = RunSource::parse_wire(&next.source);
                            self.start_turn(
                                TurnSpec {
                                    session_id: self.session_id.clone(),
                                    run_id: next_run_id,
                                    reply_id: next_reply_id,
                                    user_parts: Some(next.parts),
                                    user_source: next.source,
                                    target_slot_id: None,
                                    truncate_after_message_id: None,
                                },
                                next_source,
                            );
                        }
                    }
                }
                SessionCommand::Shutdown => {
                    self.cancel_active();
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

        self.active_run = Some(ActiveRun {
            run_id: run_id.clone(),
            cancel: cancel.clone(),
        });

        let runner = ChatTurnRunner {
            db: self.db.clone(),
            llm: self.llm.clone(),
            retry_config: self.retry_config.clone(),
            events_tx: self.events_tx.clone(),
            live_state: self.live_state.clone(),
            inbox: self.inbox.clone(),
            tools: self.tools.clone(),
            tool_descriptions: self.tool_descriptions.clone(),
            interactions: self.interactions.clone(),
            workspaces: self.workspaces.clone(),
            skills: self.skills.clone(),
            memory: self.memory.clone(),
            memory_extractor: self.memory_extractor.clone(),
            trace: self.trace.clone(),
            hooks: self.hooks.clone(),
            mcp_runtime: self.mcp_runtime.clone(),
            user_profile: self.user_profile.clone(),
        };
        let self_tx = self.self_tx.clone();
        tokio::spawn(async move {
            let outcome = runner.execute(spec, cancel).await;
            let _ = self_tx
                .send(SessionCommand::RunFinished { run_id, outcome })
                .await;
        });
    }

    fn cancel_active(&self) -> Option<String> {
        let active = self.active_run.as_ref()?;
        active.cancel.cancel();
        Some(active.run_id.clone())
    }

    fn publish_pending_queue(&self) {
        let _ = self.events_tx.send(ServerEvent::PendingQueueState {
            session_id: self.session_id.clone(),
            items: self.inbox.snapshot_dtos(),
        });
    }
}
