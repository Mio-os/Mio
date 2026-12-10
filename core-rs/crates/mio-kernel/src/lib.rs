//! 无头运行内核门面：每会话独立 Tokio Actor 调度、`CancellationToken` 协作取消与非中断半成品落盘。

pub mod actor;
pub mod runner;

pub use actor::{SessionActor, SessionCommand, SubmitReply};
pub use runner::{now_epoch_ms, ActiveReplyState, ChatTurnRunner, TurnOutcome, TurnSpec};

use mio_db::MioDb;
use mio_knowledge::{register_knowledge_and_memory_tools, KnowledgeStore, MemoryStore};
use mio_llm::{LlmClient, LlmRetryConfig};
use mio_model::{
    message_source, ChatMessagePart, ChatRole, ChatSession, NewChatDto, PendingMessageDto,
    RunViewDto, ServerEvent, SessionPermission, SessionPermissionState, SessionSnapshotDto,
    SessionType, TodoItem,
};
use mio_session::SessionTraceStore;
use mio_tools::{
    build_default_registry, InteractionHub, McpClient, ProcessManager, SkillStore, ToolRegistry,
    WorkspaceStore,
};
use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use tokio::sync::{broadcast, mpsc, oneshot, Mutex as AsyncMutex};
use uuid::Uuid;

/// 无头运行内核总控门面（零全局运行锁，所有会话各自在独立 Tokio Actor 中运行）。
#[derive(Clone)]
pub struct AgentKernel {
    db: MioDb,
    llm: LlmClient,
    retry_config: LlmRetryConfig,
    events_tx: broadcast::Sender<ServerEvent>,
    runs: Arc<Mutex<HashMap<String, RunViewDto>>>,
    sessions: Arc<AsyncMutex<HashMap<String, mpsc::Sender<SessionCommand>>>>,
    processes: Arc<ProcessManager>,
    interactions: Arc<InteractionHub>,
    tools: Arc<ToolRegistry>,
    workspaces: Arc<WorkspaceStore>,
    skills: Arc<SkillStore>,
    mcp: Arc<McpClient>,
    knowledge: KnowledgeStore,
    memory: MemoryStore,
    trace: SessionTraceStore,
}

impl AgentKernel {
    pub fn new(db: MioDb) -> Self {
        let temp_root = std::env::temp_dir().join(format!("mio-kernel-{}", Uuid::new_v4()));
        Self::with_client_and_data_dir(db, LlmClient::default(), LlmRetryConfig::default(), temp_root)
    }

    pub fn with_data_dir(db: MioDb, data_dir: PathBuf) -> Self {
        Self::with_client_and_data_dir(db, LlmClient::default(), LlmRetryConfig::default(), data_dir)
    }

    pub fn with_client(db: MioDb, llm: LlmClient, retry_config: LlmRetryConfig) -> Self {
        let temp_root = std::env::temp_dir().join(format!("mio-kernel-{}", Uuid::new_v4()));
        Self::with_client_and_data_dir(db, llm, retry_config, temp_root)
    }

    pub fn with_client_and_data_dir(
        db: MioDb,
        llm: LlmClient,
        retry_config: LlmRetryConfig,
        data_dir: PathBuf,
    ) -> Self {
        let (events_tx, _) = broadcast::channel(1024);
        let processes = Arc::new(ProcessManager::new());
        let interactions = Arc::new(InteractionHub::new(events_tx.clone()));
        let knowledge = KnowledgeStore::open(data_dir.join("databases").join("knowledge.db"))
            .unwrap_or_else(|_| {
                KnowledgeStore::open_in_memory().expect("in-memory knowledge db failed")
            });
        let memory = MemoryStore::open(data_dir.join("databases").join("memory.db"))
            .unwrap_or_else(|_| MemoryStore::open_in_memory().expect("in-memory memory db failed"));
        let trace = SessionTraceStore::open(data_dir.join("session_logs"));

        let mut registry = build_default_registry(processes.clone(), interactions.clone());
        register_knowledge_and_memory_tools(&mut registry, knowledge.clone(), memory.clone());
        let tools = Arc::new(registry);
        let workspaces = Arc::new(WorkspaceStore::open(
            data_dir.join("workenv").join("workspaces").join("workspaces.json"),
            data_dir.join("workenv").join("default"),
        ));
        let skills = Arc::new(SkillStore::new(data_dir.join("skills")));
        let mcp = Arc::new(McpClient::new());

        Self {
            db,
            llm,
            retry_config,
            events_tx,
            runs: Arc::new(Mutex::new(HashMap::new())),
            sessions: Arc::new(AsyncMutex::new(HashMap::new())),
            processes,
            interactions,
            tools,
            workspaces,
            skills,
            mcp,
            knowledge,
            memory,
            trace,
        }
    }

    pub fn db(&self) -> &MioDb {
        &self.db
    }

    pub fn processes(&self) -> &Arc<ProcessManager> {
        &self.processes
    }

    pub fn interactions(&self) -> &Arc<InteractionHub> {
        &self.interactions
    }

    pub fn tools(&self) -> &Arc<ToolRegistry> {
        &self.tools
    }

    pub fn workspaces(&self) -> &Arc<WorkspaceStore> {
        &self.workspaces
    }

    pub fn skills(&self) -> &Arc<SkillStore> {
        &self.skills
    }

    pub fn mcp(&self) -> &Arc<McpClient> {
        &self.mcp
    }

    pub fn knowledge(&self) -> &KnowledgeStore {
        &self.knowledge
    }

    pub fn memory(&self) -> &MemoryStore {
        &self.memory
    }

    pub fn trace(&self) -> &SessionTraceStore {
        &self.trace
    }

    pub fn subscribe_events(&self) -> broadcast::Receiver<ServerEvent> {
        self.events_tx.subscribe()
    }

    /// 获取会话权限状态（若内存尚未加载则自动从 SQLite 恢复持久化档位）。
    pub async fn permission_state(&self, session_id: &str) -> SessionPermissionState {
        let current = self.interactions.permission_state(session_id);
        if current.challenge_id.is_some() || current.mode != SessionPermission::Guarded {
            return current;
        }
        let sid = session_id.to_string();
        if let Ok(persisted) = self
            .db
            .run_blocking(move |d| d.get_session_permission(&sid))
            .await
        {
            if persisted != current.mode {
                self.interactions.set_permission_direct(session_id, persisted);
                return self.interactions.permission_state(session_id);
            }
        }
        current
    }

    pub async fn request_permission_change(
        &self,
        session_id: &str,
        target: SessionPermission,
    ) -> SessionPermissionState {
        let state = self
            .interactions
            .request_permission_change(session_id, target);
        if state.challenge_id.is_none() {
            let sid = session_id.to_string();
            let mode = state.mode;
            let _ = self
                .db
                .run_blocking(move |d| d.set_session_permission(&sid, mode, None))
                .await;
        }
        state
    }

    pub async fn confirm_permission_change(
        &self,
        session_id: &str,
        challenge_id: &str,
    ) -> SessionPermissionState {
        let state = self
            .interactions
            .confirm_permission_change(session_id, challenge_id);
        let sid = session_id.to_string();
        let mode = state.mode;
        let _ = self
            .db
            .run_blocking(move |d| d.set_session_permission(&sid, mode, None))
            .await;
        state
    }

    pub fn cancel_permission_change(
        &self,
        session_id: &str,
        challenge_id: &str,
    ) -> SessionPermissionState {
        self.interactions
            .cancel_permission_change(session_id, challenge_id)
    }

    pub fn resolve_approval(
        &self,
        session_id: &str,
        request_id: &str,
        allow: bool,
        remember_pattern: Option<String>,
    ) -> bool {
        self.interactions
            .resolve_approval(session_id, request_id, allow, remember_pattern)
    }

    pub fn answer_question(&self, session_id: &str, question_id: &str, answer: String) -> bool {
        self.interactions
            .answer_question(session_id, question_id, answer)
    }

    pub fn todos(&self, session_id: &str) -> Vec<TodoItem> {
        self.interactions.todos(session_id)
    }

    /// 为指定会话获取或懒创建独立 Actor 通道。
    pub async fn ensure_session_actor(&self, session_id: &str) -> mpsc::Sender<SessionCommand> {
        let _ = self.permission_state(session_id).await;
        let mut map = self.sessions.lock().await;
        if let Some(tx) = map.get(session_id) {
            if !tx.is_closed() {
                return tx.clone();
            }
        }
        let tx = SessionActor::spawn(
            session_id.to_string(),
            self.db.clone(),
            self.llm.clone(),
            self.retry_config.clone(),
            self.events_tx.clone(),
            self.runs.clone(),
            self.tools.clone(),
            self.interactions.clone(),
            self.workspaces.clone(),
            self.skills.clone(),
            self.memory.clone(),
            self.trace.clone(),
        );
        map.insert(session_id.to_string(), tx.clone());
        tx
    }

    /// 懒创建新会话并持久化。
    pub async fn create_session(&self, req: &NewChatDto) -> Result<ChatSession, String> {
        let now = now_epoch_ms();
        let session = ChatSession {
            id: Uuid::new_v4().to_string(),
            title: "新对话".to_string(),
            assistant_id: req.assistant_id.clone(),
            model_id: (!req.model_id.trim().is_empty()).then_some(req.model_id.clone()),
            created_at: now,
            updated_at: now,
            pinned: false,
            parent_session_id: None,
            origin_message_id: None,
            config: req.workspace.clone(),
            session_type: SessionType::Main,
            depth: 0,
            dispatched_by_automation: false,
        };
        let to_save = session.clone();
        let db = self.db.clone();
        db.run_blocking(move |d| d.upsert_session(&to_save))
            .await
            .map_err(|e| e.to_string())?;
        Ok(session)
    }

    /// 统一发送入口：若 `session_id` 为空则按 `new_chat` 懒建会话；空闲即刻起流，忙碌自动入排队。
    pub async fn send_chat(
        &self,
        session_id: Option<String>,
        new_chat: &NewChatDto,
        parts: Vec<ChatMessagePart>,
        source: &str,
    ) -> Result<(String, SubmitReply), String> {
        if parts.is_empty() {
            return Err("消息内容不能为空".to_string());
        }
        let sid = match session_id.filter(|s| !s.trim().is_empty()) {
            Some(existing) => existing,
            None => self.create_session(new_chat).await?.id,
        };
        let actor = self.ensure_session_actor(&sid).await;
        let (reply_tx, reply_rx) = oneshot::channel();
        actor
            .send(SessionCommand::Send {
                parts,
                source: if source.is_empty() {
                    message_source::USER.to_string()
                } else {
                    source.to_string()
                },
                reply: reply_tx,
            })
            .await
            .map_err(|_| "会话 Actor 不可用".to_string())?;
        let res = reply_rx
            .await
            .map_err(|_| "会话 Actor 未响应".to_string())?;
        Ok((sid, res))
    }

    /// 重新生成指定消息（支持传助手消息 ID 同槽新建版本，或传用户消息 ID 重答）。
    pub async fn regenerate(
        &self,
        session_id: &str,
        message_id: &str,
        reply_id: &str,
    ) -> Result<Option<String>, String> {
        let db = self.db.clone();
        let mid = message_id.to_string();
        let msg = db
            .run_blocking(move |d| d.get_message(&mid))
            .await
            .map_err(|e| e.to_string())?;

        let (target_slot_id, truncate_after) = match msg {
            Some(m) if m.role == ChatRole::Assistant => (m.slot_id.or(Some(m.id)), None),
            Some(m) => (None, Some(m.id)),
            None => (None, None),
        };

        let actor = self.ensure_session_actor(session_id).await;
        let (reply_tx, reply_rx) = oneshot::channel();
        actor
            .send(SessionCommand::Regenerate {
                target_slot_id,
                truncate_after_message_id: truncate_after,
                reply_id: reply_id.to_string(),
                reply: reply_tx,
            })
            .await
            .map_err(|_| "会话 Actor 不可用".to_string())?;
        reply_rx.await.map_err(|_| "会话 Actor 未响应".to_string())
    }

    pub async fn stop_session(&self, session_id: &str) -> Option<String> {
        let actor = self.ensure_session_actor(session_id).await;
        let (tx, rx) = oneshot::channel();
        let _ = actor.send(SessionCommand::Stop { reply: tx }).await;
        rx.await.ok().flatten()
    }

    pub async fn cancel_session(&self, session_id: &str) -> bool {
        let actor = self.ensure_session_actor(session_id).await;
        let (tx, rx) = oneshot::channel();
        let _ = actor.send(SessionCommand::Cancel { reply: tx }).await;
        rx.await.unwrap_or(false)
    }

    pub async fn cancel_run(&self, run_id: &str) -> bool {
        let session_id = self
            .runs
            .lock()
            .ok()
            .and_then(|r| r.get(run_id).map(|v| v.session_id.clone()));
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
        let actor = self.ensure_session_actor(session_id).await;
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
        let actor = self.ensure_session_actor(session_id).await;
        let (tx, rx) = oneshot::channel();
        let _ = actor.send(SessionCommand::PendingList { reply: tx }).await;
        rx.await.unwrap_or_default()
    }

    pub async fn promote_pending(&self, session_id: &str, pending_id: &str) -> bool {
        let actor = self.ensure_session_actor(session_id).await;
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
        let actor = self.ensure_session_actor(session_id).await;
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
        let actor = self.ensure_session_actor(session_id).await;
        let (tx, rx) = oneshot::channel();
        let _ = actor
            .send(SessionCommand::TakePending {
                pending_id: pending_id.to_string(),
                reply: tx,
            })
            .await;
        rx.await.ok().flatten()
    }

    pub async fn snapshot(&self, session_id: &str) -> SessionSnapshotDto {
        let actor = self.ensure_session_actor(session_id).await;
        let (tx, rx) = oneshot::channel();
        let _ = actor.send(SessionCommand::Snapshot { reply: tx }).await;
        rx.await.unwrap_or_else(|_| SessionSnapshotDto {
            session_id: session_id.to_string(),
            ..SessionSnapshotDto::default()
        })
    }

    pub fn runs(&self) -> Vec<RunViewDto> {
        self.runs
            .lock()
            .map(|m| m.values().cloned().collect())
            .unwrap_or_default()
    }

    pub fn get_run(&self, run_id: &str) -> Option<RunViewDto> {
        self.runs.lock().ok().and_then(|m| m.get(run_id).cloned())
    }

    pub fn next_run_id() -> String {
        Uuid::new_v4().to_string()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn session_actor_isolates_and_responds() {
        let kernel = AgentKernel::new(MioDb::open_in_memory().unwrap());
        let tx = kernel.ensure_session_actor("s-1").await;
        let (reply_tx, reply_rx) = oneshot::channel();
        tx.send(SessionCommand::Ping { reply: reply_tx })
            .await
            .unwrap();
        assert_eq!(reply_rx.await.unwrap(), "actor:s-1:alive");
        let _ = tx.send(SessionCommand::Shutdown).await;
    }
}
