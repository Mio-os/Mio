//! 无头运行内核门面：每会话独立 Tokio Actor 调度、`CancellationToken` 协作取消与非中断半成品落盘。

pub mod actor;
pub mod appconfig_tools;
pub mod automation;
pub mod bootstrap;
pub mod compressor;
pub mod creation;
pub mod creation_profiles;
mod kernel_ops;
mod kernel_sessions;
pub mod knowledge_ops;
pub mod mcp_runtime;
pub mod media;
pub mod memory_extractor;
pub mod node_helpers;
pub mod node_stores;
pub mod runner;
pub mod subagent;

pub use actor::{SessionActor, SessionCommand, SubmitReply};
pub use automation::{AutomationStore, CronExpr};
pub use creation::{CreationService, CreationTaskDto};
pub use creation_profiles::CreationProfileStore;
pub use knowledge_ops::KnowledgePipeline;
pub use mcp_runtime::McpRuntimeManager;
pub use media::{parse_single_byte_range, MediaStore};
pub use memory_extractor::MemoryAutoExtractor;
pub use node_stores::{
    list_bundled_skills, read_bundled_skill, AttachmentDocumentStore, ToolSettingsStore,
    UserProfileStore,
};
pub use runner::{now_epoch_ms, ActiveReplyState, ChatTurnRunner, TurnOutcome, TurnSpec};
pub use subagent::{SubagentManager, MAX_SUBAGENT_DEPTH};

use mio_agent::AgentHookBus;
use mio_db::MioDb;
use mio_knowledge::{
    register_knowledge_and_memory_tools_with_searcher, KnowledgeStore, MemoryStore,
};
use mio_llm::{LlmClient, LlmRetryConfig};
use mio_model::{RunViewDto, ServerEvent, TodoItem};
use mio_plugin::{NodeJsSandbox, PluginStore};
use mio_session::SessionTraceStore;
use mio_tools::{
    build_default_registry, register_browser_tools, register_device_tools, InteractionHub,
    McpClient, PlatformAdapters, ProcessManager, SearchToolsTool, SkillStore, ToolDescriptionStore,
    ToolRegistry, WebSearchStore, WebSearchTool, WorkEnvStore, WorkspaceStore,
};
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, OnceLock, Weak};
use tokio::sync::{broadcast, mpsc, Mutex as AsyncMutex};
use uuid::Uuid;

/// 无头运行内核总控门面（零全局运行锁，所有会话各自在独立 Tokio Actor 中运行）。
#[derive(Clone)]
pub struct AgentKernel {
    data_dir: PathBuf,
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
    workenvs: Arc<WorkEnvStore>,
    skills: Arc<SkillStore>,
    mcp: Arc<McpClient>,
    knowledge: KnowledgeStore,
    knowledge_pipeline: KnowledgePipeline,
    memory: MemoryStore,
    memory_extractor: MemoryAutoExtractor,
    trace: SessionTraceStore,
    subagents: SubagentManager,
    automations: AutomationStore,
    media: MediaStore,
    creation: CreationService,
    creation_profiles: CreationProfileStore,
    mcp_runtime: McpRuntimeManager,
    plugins: Arc<PluginStore>,
    sandbox: NodeJsSandbox,
    tool_descriptions: ToolDescriptionStore,
    web_search: WebSearchStore,
    platform: PlatformAdapters,
    hooks: AgentHookBus,
    user_profile: UserProfileStore,
    tool_settings: ToolSettingsStore,
    attachments: AttachmentDocumentStore,
}

impl AgentKernel {
    pub fn new(db: MioDb) -> Self {
        let temp_root = std::env::temp_dir().join(format!("mio-kernel-{}", Uuid::new_v4()));
        Self::with_client_and_data_dir(db, LlmClient::default(), LlmRetryConfig::default(), temp_root)
    }

    pub fn with_data_dir(db: MioDb, data_dir: PathBuf) -> Self {
        Self::with_client_and_data_dir(db, LlmClient::default(), LlmRetryConfig::default(), data_dir)
    }

    pub fn with_adapters(db: MioDb, data_dir: PathBuf, platform: PlatformAdapters) -> Self {
        Self::with_full(
            db,
            LlmClient::default(),
            LlmRetryConfig::default(),
            data_dir,
            platform,
        )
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
        Self::with_full(
            db,
            llm,
            retry_config,
            data_dir,
            PlatformAdapters::minimal(std::env::consts::OS),
        )
    }

    pub fn with_full(
        db: MioDb,
        llm: LlmClient,
        retry_config: LlmRetryConfig,
        data_dir: PathBuf,
        platform: PlatformAdapters,
    ) -> Self {
        bootstrap::seed_builtin_defaults(&db);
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
        let tool_descriptions = ToolDescriptionStore::open(data_dir.join("tool_descriptions.json"));
        let web_search = WebSearchStore::open(data_dir.join("web_search.json"));

        let media = MediaStore::open(data_dir.join("media"));
        let creation = CreationService::open(
            db.clone(),
            llm.clone(),
            media.clone(),
            data_dir.join("creation_tasks.json"),
        );
        let knowledge_pipeline =
            KnowledgePipeline::new(db.clone(), llm.clone(), knowledge.clone(), trace.flow.clone());
        let memory_extractor = MemoryAutoExtractor::new(
            db.clone(),
            llm.clone(),
            retry_config.clone(),
            memory.clone(),
            events_tx.clone(),
            trace.flow.clone(),
        );
        let mut registry = build_default_registry(processes.clone(), interactions.clone());
        register_knowledge_and_memory_tools_with_searcher(
            &mut registry,
            knowledge.clone(),
            memory.clone(),
            Some(Arc::new(knowledge_pipeline.clone())),
        );
        registry.register(Arc::new(WebSearchTool {
            store: web_search.clone(),
        }));
        appconfig_tools::register_appconfig_tools(&mut registry, db.clone(), events_tx.clone());
        creation::register_creation_tools(&mut registry, creation.clone(), media.clone());
        if let Some(ref browser) = platform.browser {
            if browser.is_available() {
                register_browser_tools(&mut registry, browser.clone());
            }
        }
        if let Some(ref device) = platform.device {
            if !device.capabilities().headless {
                register_device_tools(&mut registry, device.clone());
            }
        }
        registry.register_all(platform.extra_tools.clone());

        let reg_weak: Arc<OnceLock<Weak<ToolRegistry>>> = Arc::new(OnceLock::new());
        let reg_weak_for_search = reg_weak.clone();
        let desc_for_search = tool_descriptions.clone();
        registry.register(Arc::new(SearchToolsTool::new(Arc::new(move || {
            let Some(strong) = reg_weak_for_search.get().and_then(Weak::upgrade) else {
                return Vec::new();
            };
            let overrides = desc_for_search.all();
            let catalog = strong.catalog(&overrides);
            let defs = strong.definitions_filtered(None, &overrides);
            catalog.into_iter().zip(defs).collect()
        }))));

        let tools = Arc::new(registry);
        let _ = reg_weak.set(Arc::downgrade(&tools));
        let workspaces = Arc::new(WorkspaceStore::open(
            data_dir.join("workenv").join("workspaces").join("workspaces.json"),
            data_dir.join("workenv").join("default"),
        ));
        let skills = Arc::new(SkillStore::new(data_dir.join("skills")));
        let mcp = Arc::new(McpClient::new());
        let subagents = SubagentManager::open(&data_dir);
        let _ = subagents.reconcile_lost_on_startup();
        let automations = AutomationStore::open(data_dir.join("automations.json"));
        let plugins = Arc::new(PluginStore::open(data_dir.join("plugins")));
        let sandbox = NodeJsSandbox::default();

        let hooks = AgentHookBus::new();
        {
            let hook_events_tx = events_tx.clone();
            let hook_trace = trace.clone();
            hooks.set_observer(Arc::new(move |hook_id, event, verdict, duration_ms| {
                let (outcome, detail) = match verdict {
                    mio_agent::HookVerdict::Allow => ("ALLOW".to_string(), None),
                    mio_agent::HookVerdict::Modify(_) => ("MODIFY".to_string(), None),
                    mio_agent::HookVerdict::Block(reason) => {
                        ("BLOCK".to_string(), Some(reason.clone()))
                    }
                };
                let sid = event.session_id().to_string();
                let rid = event.run_id().map(ToString::to_string);
                let ev_name = event.event_name().to_string();
                let _ = hook_events_tx.send(ServerEvent::HookExecuted {
                    session_id: sid.clone(),
                    hook_id: hook_id.to_string(),
                    event: ev_name.clone(),
                    outcome: outcome.clone(),
                    duration_ms,
                    detail: detail.clone(),
                    run_id: rid.clone(),
                });
                hook_trace.record_event_async(
                    sid.clone(),
                    "hook/run",
                    serde_json::json!({
                        "hookId": hook_id,
                        "event": ev_name,
                        "outcome": outcome,
                        "durationMs": duration_ms,
                        "detail": detail,
                        "runId": rid,
                    }),
                );
                let from_mod = if ev_name.starts_with("tool_") {
                    mio_model::flow_modules::TOOLS
                } else {
                    mio_model::flow_modules::PROMPT
                };
                let flow_phase = if outcome == "BLOCK" {
                    mio_model::flow_phase::DENY
                } else {
                    mio_model::flow_phase::OK
                };
                let from_port = if ev_name.starts_with("tool_") {
                    mio_model::flow_ports::TOOLS_EXEC
                } else {
                    mio_model::flow_ports::BUS_OUT
                };
                hook_trace.flow.emit_meta(
                    from_mod,
                    mio_model::flow_modules::GUARD,
                    format!("钩子 {hook_id} · {outcome}"),
                    flow_phase,
                    mio_session::FlowMeta {
                        session_id: Some(&sid),
                        run_id: rid.as_deref(),
                        from_port: Some(from_port),
                        to_port: Some(mio_model::flow_ports::GUARD_HOOK),
                        sub_target: Some("hook"),
                        duration_ms: Some(duration_ms),
                        detail: detail.as_deref(),
                        ..mio_session::FlowMeta::default()
                    },
                );
            }));
        }

        let user_profile = UserProfileStore::open(&data_dir);
        let tool_settings = ToolSettingsStore::open(&data_dir);
        let attachments = AttachmentDocumentStore::open(&data_dir);
        let creation_profiles = CreationProfileStore::open(&data_dir, llm.clone());
        let mcp_runtime = McpRuntimeManager::new(mcp.clone(), tool_settings.clone());
        let workenvs = Arc::new(WorkEnvStore::open(
            &data_dir,
            workspaces.default_dir().to_path_buf(),
        ));

        Self {
            data_dir,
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
            workenvs,
            skills,
            mcp,
            knowledge,
            knowledge_pipeline,
            memory,
            memory_extractor,
            trace,
            subagents,
            automations,
            media,
            creation,
            creation_profiles,
            mcp_runtime,
            plugins,
            sandbox,
            tool_descriptions,
            web_search,
            platform,
            hooks,
            user_profile,
            tool_settings,
            attachments,
        }
    }

    pub fn data_dir(&self) -> &Path {
        &self.data_dir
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

    pub fn workenvs(&self) -> &Arc<WorkEnvStore> {
        &self.workenvs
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

    pub fn knowledge_pipeline(&self) -> &KnowledgePipeline {
        &self.knowledge_pipeline
    }

    pub fn memory(&self) -> &MemoryStore {
        &self.memory
    }

    pub fn trace(&self) -> &SessionTraceStore {
        &self.trace
    }

    pub fn subagents(&self) -> &SubagentManager {
        &self.subagents
    }

    pub fn automations(&self) -> &AutomationStore {
        &self.automations
    }

    pub fn media(&self) -> &MediaStore {
        &self.media
    }

    pub fn creation(&self) -> &CreationService {
        &self.creation
    }

    pub fn creation_profiles(&self) -> &CreationProfileStore {
        &self.creation_profiles
    }

    pub fn mcp_runtime(&self) -> &McpRuntimeManager {
        &self.mcp_runtime
    }

    pub fn plugins(&self) -> &Arc<PluginStore> {
        &self.plugins
    }

    pub fn sandbox(&self) -> &NodeJsSandbox {
        &self.sandbox
    }

    pub fn tool_descriptions(&self) -> &ToolDescriptionStore {
        &self.tool_descriptions
    }

    pub fn web_search(&self) -> &WebSearchStore {
        &self.web_search
    }

    pub fn platform(&self) -> &PlatformAdapters {
        &self.platform
    }

    pub fn hooks(&self) -> &AgentHookBus {
        &self.hooks
    }

    pub fn user_profile(&self) -> &UserProfileStore {
        &self.user_profile
    }

    pub fn tool_settings(&self) -> &ToolSettingsStore {
        &self.tool_settings
    }

    pub fn attachments(&self) -> &AttachmentDocumentStore {
        &self.attachments
    }

    pub fn llm(&self) -> &LlmClient {
        &self.llm
    }

    pub fn subscribe_events(&self) -> broadcast::Receiver<ServerEvent> {
        self.events_tx.subscribe()
    }

    pub fn todos(&self, session_id: &str) -> Vec<TodoItem> {
        self.interactions.todos(session_id)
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
    use tokio::sync::oneshot;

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
