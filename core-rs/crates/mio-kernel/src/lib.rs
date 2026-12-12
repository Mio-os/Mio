//! 无头运行内核门面：每会话独立 Tokio Actor 调度、`CancellationToken` 协作取消与非中断半成品落盘。

pub mod actor;
pub mod appconfig_tools;
pub mod automation;
pub mod creation;
pub mod creation_profiles;
pub mod knowledge_ops;
pub mod mcp_runtime;
pub mod media;
pub mod memory_extractor;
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

use mio_agent::{AgentHookBus, HookEvent};
use mio_db::MioDb;
use mio_knowledge::{
    register_knowledge_and_memory_tools_with_searcher, KnowledgeStore, MemoryStore,
};
use mio_llm::{LlmClient, LlmRetryConfig};
use mio_model::{
    message_source, ChatMessagePart, ChatRole, ChatSession, NewChatDto, PendingMessageDto,
    RunViewDto, ServerEvent, SessionPermission, SessionPermissionState, SessionSnapshotDto,
    SessionType, SubagentDispatchDto, SubagentSnapshot, SubagentStatus, TodoItem,
};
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
use tokio::sync::{broadcast, mpsc, oneshot, Mutex as AsyncMutex};
use tokio_util::sync::CancellationToken;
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
                hook_trace.flow.emit_instant(
                    from_mod,
                    mio_model::flow_modules::GUARD,
                    format!("钩子 {hook_id} · {outcome}"),
                    flow_phase,
                    Some(&sid),
                    rid.as_deref(),
                    Some("hook"),
                    None,
                    None,
                    Some(duration_ms),
                    detail.as_deref(),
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

    pub async fn refresh_mcp_catalog(&self, server_ids: &[String]) -> Vec<mio_model::ToolDefinitionDto> {
        if let Ok(servers) = self.db.run_blocking(|db| db.list_mcp_servers()).await {
            let filter_all = server_ids.is_empty();
            for s in servers {
                if s.enabled && (filter_all || server_ids.iter().any(|id| id == &s.id)) {
                    let _ = self.mcp_runtime.list_tools(&s).await;
                }
            }
        }
        let overrides = self.tool_descriptions.all();
        let mut catalog = self.tools.catalog(&overrides);
        catalog.extend(self.mcp_runtime.snapshot().cached_tools);
        catalog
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

    pub async fn fetch_remote_models(
        &self,
        provider: &mio_model::Provider,
    ) -> Result<Vec<mio_model::ModelInfo>, String> {
        node_stores::fetch_remote_models(self.llm.http_client(), provider).await
    }

    pub async fn test_provider_connection(
        &self,
        provider: &mio_model::Provider,
        model_id: &str,
        prompt: &str,
        max_tokens: i32,
    ) -> mio_model::ProviderTestResponseDto {
        node_stores::test_provider_connection(&self.llm, provider, model_id, prompt, max_tokens)
            .await
    }

    pub async fn vercel_gateway_query(
        &self,
        query: Option<&str>,
        url: Option<&str>,
    ) -> mio_model::VercelGatewayResponseDto {
        let key = self.tool_settings.get().vercel_gateway_api_key;
        node_stores::vercel_gateway_query(self.llm.http_client(), &key, query, url).await
    }

    pub async fn compute_usage_stats(&self) -> Result<mio_model::UsageStats, String> {
        self.db
            .run_blocking(|db| db.compute_usage_stats())
            .await
            .map_err(|e| e.to_string())
    }

    pub async fn compute_storage_stats(&self) -> Result<mio_model::StorageStats, String> {
        let media = self.media.storage_summary();
        let (doc_count, doc_bytes) = self.attachments.storage_totals();
        self.db
            .run_blocking(move |db| {
                db.compute_storage_stats(media.count, media.local_bytes, doc_count, doc_bytes)
            })
            .await
            .map_err(|e| e.to_string())
    }

    pub async fn scan_storage_orphans(&self) -> mio_model::OrphanScanReportDto {
        let data_dir = self.data_dir.clone();
        let db = self.db.clone();
        tokio::task::spawn_blocking(move || {
            node_stores::scan_storage_orphans(&data_dir, |p| {
                db.is_attachment_referenced(p).unwrap_or(false)
            })
        })
        .await
        .unwrap_or_default()
    }

    pub async fn clean_storage_orphans(
        &self,
        categories: Vec<String>,
    ) -> mio_model::OrphanCleanResultDto {
        let data_dir = self.data_dir.clone();
        let db = self.db.clone();
        tokio::task::spawn_blocking(move || {
            node_stores::clean_storage_orphans(&data_dir, &categories, |p| {
                db.is_attachment_referenced(p).unwrap_or(false)
            })
        })
        .await
        .unwrap_or_default()
    }

    pub async fn sweep_attachment_orphans(&self, keep_younger_than_ms: i64) -> i32 {
        let attachments = self.attachments.clone();
        let db = self.db.clone();
        tokio::task::spawn_blocking(move || {
            attachments.sweep_orphans(keep_younger_than_ms, |p| {
                db.is_attachment_referenced(p).unwrap_or(false)
            })
        })
        .await
        .unwrap_or(0)
    }

    pub async fn choose_model(
        &self,
        session_id: Option<&str>,
        _assistant_id: &str,
        model_id: &str,
    ) -> Result<(), String> {
        let mid = model_id.to_string();
        if let Some(sid) = session_id.filter(|s| !s.trim().is_empty()) {
            let sid_owned = sid.to_string();
            let mid_clone = mid.clone();
            self.db
                .run_blocking(move |db| {
                    let mut cfg = db
                        .get_session_config(&sid_owned)?
                        .unwrap_or_else(|| serde_json::json!({}));
                    if let Some(obj) = cfg.as_object_mut() {
                        obj.insert("chatModelId".to_string(), serde_json::json!(mid_clone));
                    }
                    db.put_session_config(&sid_owned, &cfg)
                })
                .await
                .map_err(|e| e.to_string())?;
        }
        self.db
            .run_blocking(move |db| {
                db.update_selection(&mio_model::SetSelectionDto {
                    model_id: Some(mid),
                    assistant_id: None,
                    session_id: None,
                })
            })
            .await
            .map_err(|e| e.to_string())
    }

    pub async fn stop_and_send_pending(
        &self,
        session_id: &str,
        expected_run_id: &str,
        pending_id: &str,
    ) -> bool {
        if !expected_run_id.trim().is_empty() {
            let current_matches = self
                .runs
                .lock()
                .expect("runs lock poisoned")
                .values()
                .any(|r| {
                    r.session_id == session_id
                        && r.state == "RUNNING"
                        && r.run_id == expected_run_id
                });
            if !current_matches {
                return false;
            }
        }
        let Some(parts) = self.take_pending(session_id, pending_id).await else {
            return false;
        };
        let _ = self.stop_session(session_id).await;
        tokio::time::sleep(std::time::Duration::from_millis(30)).await;
        let _ = self
            .send_chat(
                Some(session_id.to_string()),
                &NewChatDto::default(),
                parts,
                message_source::USER,
            )
            .await;
        true
    }

    /// 停止并回收会话 Actor 后删除会话，避免在飞流式任务继续写回已删除会话。
    pub async fn delete_session_clean(&self, session_id: &str) -> Result<(), String> {
        let _ = self.stop_session(session_id).await;
        self.sessions.lock().await.remove(session_id);
        let ids = vec![session_id.to_string()];
        self.db
            .run_blocking(move |db| db.delete_sessions(&ids))
            .await
            .map_err(|e| e.to_string())
    }

    pub async fn delete_sessions_clean(&self, ids: &[String]) -> Result<(), String> {
        for id in ids {
            let _ = self.stop_session(id).await;
            self.sessions.lock().await.remove(id);
        }
        let owned = ids.to_vec();
        self.db
            .run_blocking(move |db| db.delete_sessions(&owned))
            .await
            .map_err(|e| e.to_string())
    }

    pub async fn submit_card(&self, session_id: &str, text: &str) -> Result<(), String> {
        let parts = vec![ChatMessagePart::Text {
            content: text.to_string(),
        }];
        let _ = self
            .send_chat(
                Some(session_id.to_string()),
                &NewChatDto::default(),
                parts,
                message_source::USER,
            )
            .await?;
        Ok(())
    }

    pub async fn compress_session(
        &self,
        session_id: &str,
    ) -> Result<mio_model::CompressResponseDto, String> {
        let sid = session_id.to_string();
        let timeline = self
            .db
            .run_blocking(move |db| db.get_timeline(&sid))
            .await
            .map_err(|e| e.to_string())?;
        if timeline.messages.len() < 4 {
            return Ok(mio_model::CompressResponseDto {
                outcome: "SKIPPED".to_string(),
                folded_count: 0,
                reason: Some("BelowThreshold".to_string()),
                chain: timeline.messages,
                pruned_calls: 0,
                freed_tokens: 0,
            });
        }
        let keep_tail = 2usize.min(timeline.messages.len());
        let fold_end = timeline.messages.len().saturating_sub(keep_tail);
        let folded = &timeline.messages[..fold_end];
        let folded_from = folded.first().map(|m| m.id.clone()).unwrap_or_default();
        let folded_to = folded.last().map(|m| m.id.clone()).unwrap_or_default();
        let summary_lines: Vec<String> = folded
            .iter()
            .filter_map(|m| {
                let preview = ChatMessagePart::preview_text(&m.parts);
                if preview.is_empty() {
                    None
                } else {
                    let who = if m.role == ChatRole::User { "用户" } else { "助手" };
                    Some(format!("- {who}: {preview}"))
                }
            })
            .take(12)
            .collect();
        let summary_text = format!(
            "已归档前 {} 条历史消息摘要：\n{}",
            folded.len(),
            summary_lines.join("\n")
        );
        let summary_part = ChatMessagePart::Summary {
            content: summary_text,
            folded_from_id: folded_from,
            folded_to_id: folded_to,
            created_at: now_epoch_ms(),
        };
        let sid_save = session_id.to_string();
        let summary_id = Uuid::new_v4().to_string();
        let folded_count = folded.len() as i32;
        let _ = self
            .db
            .run_blocking(move |db| {
                db.append_assistant(
                    &sid_save,
                    &summary_id,
                    &[summary_part],
                    None,
                    now_epoch_ms(),
                    Some(now_epoch_ms()),
                )
            })
            .await
            .map_err(|e| e.to_string())?;
        let sid_after = session_id.to_string();
        let next_tl = self
            .db
            .run_blocking(move |db| db.get_timeline(&sid_after))
            .await
            .map_err(|e| e.to_string())?;
        Ok(mio_model::CompressResponseDto {
            outcome: "COMPRESSED".to_string(),
            folded_count,
            reason: None,
            chain: next_tl.messages,
            pruned_calls: 0,
            freed_tokens: 0,
        })
    }

    pub async fn permission_env(&self, session_id: &str) -> mio_model::PermissionEnvironmentDto {
        let sid = session_id.to_string();
        let cfg = self
            .db
            .run_blocking(move |db| db.get_session_config(&sid))
            .await
            .ok()
            .flatten()
            .unwrap_or_else(|| serde_json::json!({}));
        let ws_id = cfg
            .get("workspaceId")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string();
        let ws = if ws_id.is_empty() {
            None
        } else {
            self.workspaces.get(&ws_id)
        };
        let (storage, ws_path) = match ws {
            Some(w) => ("SHARED".to_string(), w.path),
            None => (
                "SHARED".to_string(),
                self.workspaces.default_dir().to_string_lossy().to_string(),
            ),
        };
        mio_model::PermissionEnvironmentDto {
            workspace_id: ws_id.clone(),
            storage,
            external_path: ws_path.clone(),
            native_shell: true,
            binding_id: ws_id,
            workspace_path: ws_path,
        }
    }

    pub fn active_automation_runs(&self) -> Vec<mio_model::ActiveBackgroundRunDto> {
        let runs = self.runs();
        let tasks = self.automations.list();
        runs.into_iter()
            .filter(|r| r.state == "RUNNING" && r.source == mio_model::RunSource::Schedule)
            .map(|r| {
                let title = tasks
                    .iter()
                    .find(|t| t.anchor_id == r.session_id)
                    .map(|t| t.title.clone())
                    .filter(|s| !s.trim().is_empty())
                    .unwrap_or_else(|| "自动化任务".to_string());
                mio_model::ActiveBackgroundRunDto {
                    run_id: r.run_id,
                    session_id: r.session_id,
                    title,
                    started_at: r.started_at,
                }
            })
            .collect()
    }

    pub fn tool_catalog(&self) -> Vec<mio_model::ToolDefinitionDto> {
        let overrides = self.tool_descriptions.all();
        let mut catalog = self.tools.catalog(&overrides);
        catalog.extend(self.mcp_runtime.snapshot().cached_tools);
        catalog
    }

    pub async fn invoke_plugin_handler(
        &self,
        plugin_dir: &Path,
        entry_rel: &str,
        handler: &str,
        args: &serde_json::Map<String, serde_json::Value>,
        config: &serde_json::Value,
    ) -> Result<String, String> {
        if let Some(backend) = &self.platform.js_sandbox {
            backend
                .invoke_handler(plugin_dir, entry_rel, handler, args, config)
                .await
        } else {
            self.sandbox
                .invoke_handler(plugin_dir, entry_rel, handler, args, config)
                .await
        }
    }

    /// 派发隔离子代理会话：支持 `require_result` 同步等待回执与父会话停止级联取消。
    pub async fn dispatch_subagent(
        &self,
        req: SubagentDispatchDto,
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

        let model_id = req
            .model_id
            .clone()
            .filter(|s| !s.trim().is_empty())
            .or_else(|| parent_opt.as_ref().and_then(|s| s.model_id.clone()));
        let assistant_id = parent_opt
            .as_ref()
            .map(|s| s.assistant_id.clone())
            .unwrap_or_default();
        let config = parent_opt.as_ref().and_then(|s| s.config.clone());

        let now = now_epoch_ms();
        let child_id = Uuid::new_v4().to_string();
        let agent_id = Uuid::new_v4().to_string();
        let child_session = ChatSession {
            id: child_id.clone(),
            title: if req.title.trim().is_empty() {
                "子代理任务".to_string()
            } else {
                req.title.trim().to_string()
            },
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
        self.db
            .run_blocking(move |d| d.upsert_session(&to_save))
            .await
            .map_err(|e| e.to_string())?;

        let cancel = CancellationToken::new();
        let snap = self.subagents.register_running(
            agent_id.clone(),
            req.parent_session_id.clone(),
            child_id.clone(),
            child_session.title.clone(),
            req.require_result,
            cancel.clone(),
        );
        self.trace.flow.emit_instant(
            mio_model::flow_modules::TOOLS,
            mio_model::flow_modules::SUBAGENT,
            format!("委派子代理 · {}", child_session.title),
            mio_model::flow_phase::OK,
            Some(&req.parent_session_id),
            Some(&agent_id),
            Some("subagent"),
            None,
            None,
            Some(0),
            None,
        );

        let mut events_rx = self.events_tx.subscribe();
        let _ = self
            .send_chat(
                Some(child_id.clone()),
                &NewChatDto::default(),
                vec![ChatMessagePart::Text {
                    content: req.prompt,
                }],
                "subagent",
            )
            .await?;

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
                            Err(broadcast::error::RecvError::Lagged(_)) => {}
                            Err(broadcast::error::RecvError::Closed) => break mio_model::terminal_kind::FAILED.to_string(),
                        }
                    }
                } => kind,
            };

            kernel_bg
                .hooks
                .emit(HookEvent::SubagentEnd {
                    parent_session_id: parent_bg,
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

            let status = match terminal_kind.to_ascii_uppercase().as_str() {
                "COMPLETED" => SubagentStatus::Completed,
                "CANCELLED" | "INTERRUPTED" => SubagentStatus::Aborted,
                _ => SubagentStatus::Failed,
            };
            kernel_bg.subagents.mark_terminal(&agent_bg, status, summary);
        };

        if req.require_result {
            monitor.await;
            Ok(self.subagents.get(&agent_id).unwrap_or(snap))
        } else {
            tokio::spawn(monitor);
            Ok(snap)
        }
    }

    /// 触发指定自动化任务，创建独立自动化执行会话并返回其 `session_id`。
    pub async fn trigger_automation(
        &self,
        task_id: &str,
        override_session_id: Option<String>,
    ) -> Result<String, String> {
        let task = self
            .automations
            .get(task_id)
            .ok_or_else(|| format!("自动化任务 '{task_id}' 不存在。"))?;
        let prompt_text = if !task.prompt.trim().is_empty() {
            task.prompt.clone()
        } else {
            task.title.clone()
        };
        if prompt_text.trim().is_empty() {
            return Err("自动化任务提示词不能为空。".to_string());
        }

        let target_sid = override_session_id
            .filter(|s| !s.trim().is_empty())
            .or_else(|| {
                (task.anchor_type == "SESSION" && !task.anchor_id.trim().is_empty())
                    .then_some(task.anchor_id.clone())
            });

        let session_id = match target_sid {
            Some(sid) => sid,
            None => {
                let now = now_epoch_ms();
                let s = ChatSession {
                    id: Uuid::new_v4().to_string(),
                    title: format!("自动任务 · {}", task.title),
                    assistant_id: String::new(),
                    model_id: (!task.model_id.trim().is_empty()).then_some(task.model_id.clone()),
                    created_at: now,
                    updated_at: now,
                    pinned: false,
                    parent_session_id: None,
                    origin_message_id: None,
                    config: None,
                    session_type: SessionType::Subagent,
                    depth: 0,
                    dispatched_by_automation: true,
                };
                let to_save = s.clone();
                self.db
                    .run_blocking(move |d| d.upsert_session(&to_save))
                    .await
                    .map_err(|e| e.to_string())?;
                s.id
            }
        };

        self.trace.flow.emit_instant(
            mio_model::flow_modules::SUBAGENT,
            mio_model::flow_modules::INBOX,
            format!("自动化唤醒 · {}", task.title),
            mio_model::flow_phase::OK,
            Some(&session_id),
            None,
            Some("automation"),
            None,
            None,
            Some(0),
            None,
        );

        match self
            .send_chat(
                Some(session_id.clone()),
                &NewChatDto::default(),
                vec![ChatMessagePart::Text {
                    content: prompt_text,
                }],
                message_source::SCHEDULE,
            )
            .await
        {
            Ok((sid, _)) => {
                self.automations.record_outcome(task_id, Some(&sid), None);
                Ok(sid)
            }
            Err(e) => {
                self.automations
                    .record_outcome(task_id, Some(&session_id), Some(e.clone()));
                Err(e)
            }
        }
    }

    /// 启动后台 Cron / 定时自动化调度协程（每 5 秒检查一次到期任务）。
    pub fn spawn_automation_scheduler(&self) {
        let kernel = self.clone();
        tokio::spawn(async move {
            let mut ticker = tokio::time::interval(std::time::Duration::from_secs(5));
            loop {
                ticker.tick().await;
                let due = kernel.automations.claim_due(now_epoch_ms());
                for task in due {
                    let k = kernel.clone();
                    tokio::spawn(async move {
                        let _ = k.trigger_automation(&task.id, None).await;
                    });
                }
            }
        });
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
            self.tool_descriptions.clone(),
            self.interactions.clone(),
            self.workspaces.clone(),
            self.skills.clone(),
            self.memory.clone(),
            self.memory_extractor.clone(),
            self.trace.clone(),
            self.hooks.clone(),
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
        // 父停级联取消所有存活子代理
        for child_sid in self.subagents.cancel_children(session_id) {
            let actor = self.ensure_session_actor(&child_sid).await;
            let (tx, _rx) = oneshot::channel();
            let _ = actor.send(SessionCommand::Stop { reply: tx }).await;
        }
        let actor = self.ensure_session_actor(session_id).await;
        let (tx, rx) = oneshot::channel();
        let _ = actor.send(SessionCommand::Stop { reply: tx }).await;
        rx.await.ok().flatten()
    }

    pub async fn cancel_session(&self, session_id: &str) -> bool {
        for child_sid in self.subagents.cancel_children(session_id) {
            let actor = self.ensure_session_actor(&child_sid).await;
            let (tx, _rx) = oneshot::channel();
            let _ = actor.send(SessionCommand::Cancel { reply: tx }).await;
        }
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
