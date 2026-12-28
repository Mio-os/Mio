//! 无头运行内核门面：每会话独立 Tokio Actor 调度、`CancellationToken` 协作取消与非中断半成品落盘。

pub mod actor;
mod actor_guards;
pub mod agent_tools;
mod appconfig_ops;
pub mod appconfig_tools;
mod appconfig_validate;
pub mod automation;
mod automation_runs;
mod automation_schedule;
pub mod bg_receipts;
pub mod bootstrap;
pub mod code_mode_tool;
pub mod compressor;
mod compressor_helpers;
pub mod context_view_tools;
pub mod creation;
pub mod creation_http;
mod creation_profile_comfy;
mod creation_profile_io;
mod creation_profile_video;
pub mod creation_profiles;
mod creation_tools;
mod creation_video_worker;
pub mod creation_workers;
pub mod debug_tool_harness;
pub mod effective_config;
pub mod job_goal_tools;
mod kernel_accessors;
mod kernel_ops;
mod kernel_sessions;
mod kernel_subagent_ops;
pub mod knowledge_ops;
pub mod mcp_oauth;
pub mod mcp_runtime;
pub mod media;
pub mod media_resolve;
pub mod memory_extractor;
mod node_background_store;
pub mod node_helpers;
pub mod node_stores;
mod user_profile_store;
pub mod plugin_bridge;
pub mod plugin_host;
mod plugin_host_domain;
mod plugin_host_extra;
pub mod plugin_host_helpers;
mod plugin_host_messages;
mod plugin_host_tools;
mod project_skill_trust;
pub mod r2_media;
pub mod runner;
pub mod schedule_tools;
pub mod skill_write_tools;
pub mod session_birth;
mod session_cleanup;
pub mod subagent;
pub mod subagent_stall;
pub mod tool_spills;
pub mod unified_skills;
mod unified_skills_catalog;
pub mod video_vercel_tools;
pub mod workspace_hooks;

pub use actor::{SessionActor, SessionCommand, SubmitReply};
pub use automation::{AutomationStore, CronExpr};
pub use context_view_tools::{ContextViewStore, ToolOutputSpillStore};
pub use creation::{CreationService, CreationTaskDto};
pub use creation_profiles::CreationProfileStore;
pub use debug_tool_harness::{
    DebugToolCallItem, DebugToolCallOutcome, DebugToolExecRequest, DebugToolExecResponse,
    DebugToolSchemaDto,
};
pub use effective_config::EffectiveSessionConfig;
pub use job_goal_tools::{GoalStore, SessionGoal};
pub use kernel_sessions::{derive_session_title_from_parts, is_default_session_title};
pub use knowledge_ops::{KnowledgeImportError, KnowledgePipeline};
pub use mcp_runtime::McpRuntimeManager;
pub use media::{parse_single_byte_range, MediaStore};
pub use media_resolve::{is_denied_internal_file, MediaResolver};
pub use r2_media::{parse_r2_endpoint_host, R2MediaStore, R2Signer};
pub use memory_extractor::MemoryAutoExtractor;
pub use node_stores::{
    list_bundled_skills, read_bundled_skill, AttachmentDocumentStore, ToolSettingsStore,
    UserProfileStore, MAX_AVATAR_BYTES,
};
pub use node_background_store::{
    detect_safe_wallpaper_image, NodeBackgroundSlot, NodeBackgroundStore, ResolvedWallpaperImage,
    MAX_BACKGROUND_IMAGE_BYTES,
};
pub use user_profile_store::parse_safe_local_file_path;
pub use mio_knowledge::{validate_knowledge_base, validate_memory_file_name, KnowledgeError};
pub use mio_llm::{validate_http_url, validate_optional_http_url};
pub use mio_plugin::PLUGIN_UI_DISABLED_PREFIX;
pub use mio_prompt::validate_regex_pattern;
pub use runner::{now_epoch_ms, ActiveReplyState, ChatTurnRunner, TurnOutcome, TurnSpec};
pub use subagent::{SubagentManager, MAX_SUBAGENT_DEPTH};

use mio_agent::AgentHookBus;
use mio_db::MioDb;
use mio_knowledge::{
    register_knowledge_and_memory_tools_with_searcher, KnowledgeStore, MemoryStore,
};
use mio_llm::{LlmClient, LlmRetryConfig, WireLogObserver};
use mio_model::{invalidate_scopes, RunViewDto, ServerEvent};
use mio_plugin::PluginStore;
use mio_session::SessionTraceStore;
use mio_tools::{
    register_browser_tools, register_device_tools, register_vertical_search_tools_with_observer,
    InteractionHub, McpClient, PlatformAdapters, ProcessManager, SearchToolsTool, SkillStore,
    ToolDescriptionStore, ToolRegistry, ToolRevealRegistry, WebSearchStore,
    WebSearchToolProvider, WorkEnvStore, WorkspaceStore,
};
use std::collections::{HashMap, HashSet};
use std::path::PathBuf;
use std::sync::{Arc, Mutex, OnceLock, Weak};
use tokio::sync::{broadcast, mpsc, Mutex as AsyncMutex};
use uuid::Uuid;

type RoundAutoRx = Arc<Mutex<Option<mpsc::Receiver<(String, String)>>>>;
const ROUND_AUTO_QUEUE_CAPACITY: usize = 256;

/// 无头运行内核总控门面（零全局运行锁，所有会话各自在独立 Tokio Actor 中运行）。
#[derive(Clone)]
pub struct AgentKernel {
    data_dir: PathBuf,
    databases_dir: PathBuf,
    db: MioDb,
    llm: LlmClient,
    retry_config: LlmRetryConfig,
    events_tx: broadcast::Sender<ServerEvent>,
    runs: Arc<Mutex<HashMap<String, RunViewDto>>>,
    sessions: Arc<AsyncMutex<HashMap<String, mpsc::Sender<SessionCommand>>>>,
    deleting_sessions: Arc<Mutex<HashSet<String>>>,
    processes: Arc<ProcessManager>,
    interactions: Arc<InteractionHub>,
    tools: Arc<ToolRegistry>,
    tool_reveal: ToolRevealRegistry,
    context_views: ContextViewStore,
    tool_spills: ToolOutputSpillStore,
    goals: GoalStore,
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
    subagent_stalls: subagent_stall::SubagentStallMonitor,
    automations: AutomationStore,
    media: MediaStore,
    r2_media: R2MediaStore,
    creation: CreationService,
    creation_profiles: CreationProfileStore,
    mcp_runtime: McpRuntimeManager,
    plugins: Arc<PluginStore>,
    plugin_runtime: plugin_host::PluginRuntimeBundle,
    tool_descriptions: ToolDescriptionStore,
    web_search: WebSearchStore,
    platform: PlatformAdapters,
    hooks: AgentHookBus,
    user_profile: UserProfileStore,
    node_background: NodeBackgroundStore,
    tool_settings: ToolSettingsStore,
    attachments: AttachmentDocumentStore,
    backup_cancel: Arc<std::sync::atomic::AtomicBool>,
    backup_lock: Arc<AsyncMutex<()>>,
    round_auto_tx: mpsc::Sender<(String, String)>,
    round_auto_rx: RoundAutoRx,
}

impl AgentKernel {
    pub fn new(db: MioDb) -> Self {
        let temp_root = std::env::temp_dir().join(format!("mio-kernel-{}", Uuid::new_v4())); // temp-dir-ok: 测试/内存构造器专用
        Self::with_client_and_data_dir(db, LlmClient::default(), LlmRetryConfig::default(), temp_root)
    }

    pub fn with_data_dir(db: MioDb, data_dir: PathBuf) -> Self {
        Self::with_client_and_data_dir(db, LlmClient::default(), LlmRetryConfig::default(), data_dir)
    }

    pub fn with_adapters(db: MioDb, data_dir: PathBuf, platform: PlatformAdapters) -> Self {
        let db_dir = data_dir.join("databases");
        Self::with_adapters_and_db_dir(db, data_dir, db_dir, platform)
    }

    pub fn with_adapters_and_db_dir(
        db: MioDb,
        data_dir: PathBuf,
        databases_dir: PathBuf,
        platform: PlatformAdapters,
    ) -> Self {
        Self::try_with_adapters_and_db_dir(db, data_dir, databases_dir, platform)
            .expect("failed to initialize AgentKernel databases")
    }

    pub fn try_with_adapters_and_db_dir(
        db: MioDb,
        data_dir: PathBuf,
        databases_dir: PathBuf,
        platform: PlatformAdapters,
    ) -> Result<Self, String> {
        Self::try_with_full_paths(
            db,
            LlmClient::default(),
            LlmRetryConfig::default(),
            data_dir,
            databases_dir,
            platform,
        )
    }

    pub fn with_client(db: MioDb, llm: LlmClient, retry_config: LlmRetryConfig) -> Self {
        let temp_root = std::env::temp_dir().join(format!("mio-kernel-{}", Uuid::new_v4())); // temp-dir-ok: 测试/内存构造器专用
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
        let db_dir = data_dir.join("databases");
        Self::with_full_paths(db, llm, retry_config, data_dir, db_dir, platform)
    }

    pub fn with_full_paths(
        db: MioDb,
        llm: LlmClient,
        retry_config: LlmRetryConfig,
        data_dir: PathBuf,
        databases_dir: PathBuf,
        platform: PlatformAdapters,
    ) -> Self {
        Self::try_with_full_paths(db, llm, retry_config, data_dir, databases_dir, platform)
            .expect("failed to initialize AgentKernel databases")
    }

    /// 严格打开所有内核持久化库（禁止静默降级为内存库造成重启数据丢失）。
    pub fn try_with_full_paths(
        db: MioDb,
        llm: LlmClient,
        retry_config: LlmRetryConfig,
        data_dir: PathBuf,
        databases_dir: PathBuf,
        platform: PlatformAdapters,
    ) -> Result<Self, String> {
        bootstrap::seed_builtin_defaults(&db);
        let (events_tx, _) = broadcast::channel(1024);
        let processes = Arc::new(
            ProcessManager::with_sandbox_executor(platform.sandbox_executor.clone())
                .with_on_change(plugin_bridge::make_bg_job_hook(events_tx.clone())),
        );
        let interactions = Arc::new(InteractionHub::with_data_dir(
            events_tx.clone(),
            data_dir.clone(),
        ));
        let knowledge = KnowledgeStore::open(databases_dir.join("knowledge.db"))
            .map_err(|e| format!("打开 knowledge.db 失败（拒绝静默降级内存库）：{e}"))?;
        let memory = MemoryStore::open(databases_dir.join("memory.db"))
            .map_err(|e| format!("打开 memory.db 失败（拒绝静默降级内存库）：{e}"))?;
        let trace = SessionTraceStore::open(data_dir.join("session_logs"));
        trace
            .checkpoints
            .reconcile_and_prune_on_startup(now_epoch_ms(), 64);
        let wire_observer: WireLogObserver = {
            let net_logs = trace.network_logs.clone();
            let ev_tx = events_tx.clone();
            Arc::new(move |wire, dur_ms, err| {
                let now = now_epoch_ms();
                let status = if err.is_some() { "FAILED" } else { "EOF" };
                net_logs.record(
                    mio_model::NetworkLogEntry {
                        id: Uuid::new_v4().to_string(),
                        timestamp: (now - dur_ms).max(0),
                        method: if wire.method.is_empty() {
                            "POST".to_string()
                        } else {
                            wire.method
                        },
                        url: wire.url,
                        request_headers: wire.request_headers,
                        request_body_bytes: wire.request_body_bytes,
                        request_body_capture_failed: false,
                        response_code: wire.response_code,
                        response_headers: wire.response_headers,
                        response_body: wire.response_body,
                        response_body_truncated: wire.response_body_truncated,
                        response_body_bytes: wire.response_body_bytes,
                        response_body_done: err.is_none(),
                        response_body_status: status.to_string(),
                        response_body_error: err.map(ToString::to_string),
                        last_byte_at: wire.last_byte_at,
                        cancel_source: None,
                        run_id: None,
                        session_id: None,
                        duration_ms: Some(dur_ms),
                        error: err.map(ToString::to_string),
                    },
                    wire.request_body,
                );
                let _ = ev_tx.send(ServerEvent::Invalidate {
                    scope: invalidate_scopes::NET_LOG.to_string(),
                    id: None,
                    reply_id: None,
                    message: None,
                    versions: None,
                });
            })
        };
        let host_image_encoder: Option<mio_llm::util::HostImageEncoderFn> =
            platform.media_codec.as_ref().map(|codec| {
                let codec_ref = Arc::clone(codec);
                Arc::new(
                    move |path: &std::path::Path, max_edge: u32, max_pixels: u64, quality: u8| {
                        codec_ref.encode_image_for_llm(path, max_edge, max_pixels, quality)
                    },
                ) as mio_llm::util::HostImageEncoderFn
            });
        let effective_encoder =
            host_image_encoder.or_else(|| llm.host_image_encoder().cloned());
        let llm = llm
            .with_wire_observer(wire_observer.clone())
            .with_host_image_encoder(effective_encoder);
        let tool_descriptions = node_stores::open_tool_descriptions_with_db(&data_dir, db.clone());
        let web_search = node_stores::open_web_search_with_db(&data_dir, db.clone())
            .with_wire_observer(Some(wire_observer.clone()));

        let media = MediaStore::open(data_dir.join("media"));
        let r2_media = R2MediaStore::open(media.root(), db.cipher().clone())
            .with_wire_observer(Some(wire_observer.clone()));
        let creation = CreationService::open(
            db.clone(),
            llm.clone(),
            media.clone(),
            r2_media.clone(),
            data_dir.join("creation_tasks.json"),
        )
        .with_events(events_tx.clone());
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
        let default_ws_dir = platform
            .host_fs
            .as_ref()
            .and_then(|h| h.default_workspace_dir())
            .unwrap_or_else(|| data_dir.join("workenv").join("default"));
        let workspaces = Arc::new(
            WorkspaceStore::open(
                data_dir.join("workenv").join("workspaces").join("workspaces.json"),
                default_ws_dir,
            )
            .with_data_dir(&data_dir),
        );
        let skills = Arc::new(SkillStore::new(data_dir.join("skills")));
        let mcp = Arc::new(McpClient::new().with_wire_observer(Some(wire_observer.clone())));
        let subagents = SubagentManager::open(&data_dir);
        let _ = subagents.reconcile_lost_on_startup();
        let automations = AutomationStore::open(db.clone())
            .with_events(events_tx.clone())
            .with_wakeup_scheduler(platform.wakeup_scheduler.clone());
        let plugins = Arc::new(PluginStore::open(data_dir.join("plugins")));
        plugin_bridge::attach_plugin_runtime_hook(&plugins, events_tx.clone());
        let plugin_runtime = plugin_host::PluginRuntimeBundle::open(&data_dir, plugins.clone());
        let user_profile = UserProfileStore::open_with_db(&data_dir, db.clone());
        let node_background = NodeBackgroundStore::open_with_db(&data_dir, db.clone());
        let tool_settings = ToolSettingsStore::open_with_db(&data_dir, db.clone());
        let attachments = AttachmentDocumentStore::open(&data_dir);
        let backup_cancel = Arc::new(std::sync::atomic::AtomicBool::new(false));
        let backup_lock = Arc::new(AsyncMutex::new(()));
        let (round_auto_tx, round_auto_rx_raw) = mpsc::channel(ROUND_AUTO_QUEUE_CAPACITY);
        let round_auto_rx = Arc::new(Mutex::new(Some(round_auto_rx_raw)));
        let creation_profiles = CreationProfileStore::open(
            &data_dir,
            db.clone(),
            llm.clone(),
            media.clone(),
            r2_media.clone(),
            events_tx.clone(),
        )
        .with_media_codec(platform.media_codec.clone());
        let mcp_runtime = McpRuntimeManager::new(mcp.clone(), tool_settings.clone())
            .with_wire_observer(Some(wire_observer.clone()));
        let workenvs = Arc::new(
            WorkEnvStore::open(&data_dir, workspaces.default_dir().to_path_buf())
                .with_linux_env(platform.linux_env.clone()),
        );
        let runs = Arc::new(Mutex::new(HashMap::new()));
        let sessions = Arc::new(AsyncMutex::new(HashMap::new()));
        let deleting_sessions = Arc::new(Mutex::new(HashSet::new()));
        let tool_reveal = ToolRevealRegistry::new();
        let context_views = ContextViewStore::new();
        let tool_spills = ToolOutputSpillStore::open(&data_dir);
        let goals = GoalStore::new(events_tx.clone());
        let subagent_stalls = subagent_stall::SubagentStallMonitor::new();

        let hooks = AgentHookBus::new();
        hooks.register(Arc::new(subagent_stall::StallActivityHook::new(
            subagent_stalls.clone(),
        )));
        hooks.register(Arc::new(plugin_bridge::UnifiedSignalBridge::new(
            plugin_runtime.daemon.clone(),
        )));
        hooks.register(Arc::new(plugin_bridge::PluginHookDispatcher::new(
            db.clone(),
            plugins.clone(),
            plugin_runtime.quickjs.clone(),
        )));
        hooks.register(Arc::new(workspace_hooks::WorkspaceHookRunner::new(
            db.clone(),
            workspaces.clone(),
            workenvs.clone(),
            processes.clone(),
            plugin_runtime.workspace_hooks.clone(),
        )));
        plugin_bridge::attach_hook_observer(
            &hooks,
            events_tx.clone(),
            trace.clone(),
            deleting_sessions.clone(),
        );

        let mut registry = mio_tools::build_default_registry_with_platform(
            processes.clone(),
            interactions.clone(),
            Some(wire_observer.clone()),
            platform.web_grab.clone(),
        );
        registry.set_privileged_files(platform.privileged_files.clone());
        register_knowledge_and_memory_tools_with_searcher(
            &mut registry,
            knowledge.clone(),
            memory.clone(),
            Some(Arc::new(knowledge_pipeline.clone())),
        );
        registry.register_dynamic_provider(Arc::new(WebSearchToolProvider::new(
            web_search.clone(),
        )));
        appconfig_tools::register_appconfig_tools(
            &mut registry,
            db.clone(),
            workspaces.clone(),
            events_tx.clone(),
        );
        creation::register_creation_tools(
            &mut registry,
            creation.clone(),
            creation_profiles.clone(),
        );
        video_vercel_tools::register_video_and_vercel_tools(
            &mut registry,
            db.clone(),
            creation_profiles.clone(),
            tool_settings.clone(),
            llm.clone(),
        );
        let settings_for_hanime = tool_settings.clone();
        register_vertical_search_tools_with_observer(
            &mut registry,
            Arc::new(move || settings_for_hanime.get().hanime_cookie),
            Some(wire_observer.clone()),
        );
        let lens_resolver = media_resolve::build_lens_image_resolver(
            db.clone(),
            media.clone(),
            vec![data_dir.join("media"), data_dir.join("attachments")],
        );
        mio_tools::register_google_tools_with_backends(
            &mut registry,
            platform.browser.clone(),
            platform.web_grab.clone(),
            Some(lens_resolver),
            Some(wire_observer.clone()),
        );
        context_view_tools::register_context_view_and_spill_tools(
            &mut registry,
            db.clone(),
            context_views.clone(),
            tool_spills.clone(),
        );
        job_goal_tools::register_job_and_goal_tools(
            &mut registry,
            processes.clone(),
            creation_profiles.clone(),
            goals.clone(),
        );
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
        let mcp_for_search = mcp_runtime.clone();
        let plug_for_search = plugins.clone();
        let db_for_search = db.clone();
        registry.register(Arc::new(SearchToolsTool::new(
            Arc::new(move || {
                let Some(strong) = reg_weak_for_search.get().and_then(Weak::upgrade) else {
                    return Vec::new();
                };
                let overrides = desc_for_search.all();
                // 单次快照生成 (dto, def) 对，避免 catalog() 与 definitions_filtered() 两次快照之间动态工具切换造成 .zip() 错配
                let mut pairs: Vec<_> = strong
                    .catalog(&overrides)
                    .into_iter()
                    .map(|dto| {
                        let def = mio_llm::ToolDefinition {
                            name: dto.name.clone(),
                            description: dto.description.clone(),
                            input_schema: serde_json::Value::Object(dto.input_schema.clone()),
                        };
                        (dto, def)
                    })
                    .collect();
                for dto in plugin_bridge::plugin_tool_catalog(&plug_for_search) {
                    let def = mio_llm::ToolDefinition {
                        name: dto.name.clone(),
                        description: dto.description.clone(),
                        input_schema: serde_json::Value::Object(dto.input_schema.clone()),
                    };
                    pairs.push((dto, def));
                }
                let allowed_mcp = runner::enabled_mcp_server_allowlist(
                    db_for_search.list_mcp_servers(),
                    plug_for_search.enabled_plugin_mcp_servers(),
                );
                for dto in runner::filter_enabled_mcp_dtos(
                    mcp_for_search.snapshot().cached_tools,
                    &allowed_mcp,
                ) {
                    let def = mio_llm::ToolDefinition {
                        name: dto.name.clone(),
                        description: dto.description.clone(),
                        input_schema: serde_json::Value::Object(dto.input_schema.clone()),
                    };
                    pairs.push((dto, def));
                }
                pairs
            }),
            tool_reveal.clone(),
        )));

        unified_skills::register_unified_skill_tools(
            &mut registry,
            db.clone(),
            workspaces.clone(),
            skills.clone(),
            plugins.clone(),
            mcp_runtime.clone(),
            tool_reveal.clone(),
            plugin_runtime.workspace_hooks.clone(),
            reg_weak.clone(),
        );
        skill_write_tools::register_skill_write_tools(
            &mut registry, skills.clone(), workspaces.clone(), plugin_runtime.workspace_hooks.clone(), events_tx.clone(),
        );
        code_mode_tool::register_code_mode_tool(
            &mut registry,
            db.clone(),
            interactions.clone(),
            events_tx.clone(),
            runs.clone(),
            plugins.clone(),
            plugin_runtime.quickjs.clone(),
            mcp_runtime.clone(),
            tool_reveal.clone(),
            reg_weak.clone(),
            hooks.clone(),
            plugin_runtime.shadow_checkpoints.clone(),
        );

        // 零引用环内核升级器：仅持 Weak<ToolRegistry>，供 agent_run / agent_send / agent_interrupt 安全复原 AgentKernel
        let kernel_upgrader: agent_tools::KernelUpgrader = {
            let reg_w = reg_weak.clone();
            let u_data_dir = data_dir.clone();
            let u_databases_dir = databases_dir.clone();
            let u_db = db.clone();
            let u_llm = llm.clone();
            let u_retry = retry_config.clone();
            let u_events = events_tx.clone();
            let u_runs = runs.clone();
            let u_sessions = sessions.clone();
            let u_deleting = deleting_sessions.clone();
            let u_procs = processes.clone();
            let u_inter = interactions.clone();
            let u_reveal = tool_reveal.clone();
            let u_cviews = context_views.clone();
            let u_spills = tool_spills.clone();
            let u_goals = goals.clone();
            let u_ws = workspaces.clone();
            let u_we = workenvs.clone();
            let u_skills = skills.clone();
            let u_mcp = mcp.clone();
            let u_kb = knowledge.clone();
            let u_kbp = knowledge_pipeline.clone();
            let u_mem = memory.clone();
            let u_mem_ext = memory_extractor.clone();
            let u_trace = trace.clone();
            let u_sub = subagents.clone();
            let u_stalls = subagent_stalls.clone();
            let u_auto = automations.clone();
            let u_media = media.clone();
            let u_r2 = r2_media.clone();
            let u_cre = creation.clone();
            let u_crep = creation_profiles.clone();
            let u_mcpr = mcp_runtime.clone();
            let u_plug = plugins.clone();
            let u_prt = plugin_runtime.clone();
            let u_tdesc = tool_descriptions.clone();
            let u_wsearch = web_search.clone();
            let u_plat = platform.clone();
            let u_hooks = hooks.clone();
            let u_uprof = user_profile.clone();
            let u_nbg = node_background.clone();
            let u_tset = tool_settings.clone();
            let u_att = attachments.clone();
            let u_bcancel = backup_cancel.clone();
            let u_block = backup_lock.clone();
            let u_rtx = round_auto_tx.clone();
            let u_rrx = round_auto_rx.clone();
            Arc::new(move || {
                let tools = reg_w.get().and_then(Weak::upgrade)?;
                Some(AgentKernel {
                    data_dir: u_data_dir.clone(),
                    databases_dir: u_databases_dir.clone(),
                    db: u_db.clone(),
                    llm: u_llm.clone(),
                    retry_config: u_retry.clone(),
                    events_tx: u_events.clone(),
                    runs: u_runs.clone(),
                    sessions: u_sessions.clone(),
                    deleting_sessions: u_deleting.clone(),
                    processes: u_procs.clone(),
                    interactions: u_inter.clone(),
                    tools,
                    tool_reveal: u_reveal.clone(),
                    context_views: u_cviews.clone(),
                    tool_spills: u_spills.clone(),
                    goals: u_goals.clone(),
                    workspaces: u_ws.clone(),
                    workenvs: u_we.clone(),
                    skills: u_skills.clone(),
                    mcp: u_mcp.clone(),
                    knowledge: u_kb.clone(),
                    knowledge_pipeline: u_kbp.clone(),
                    memory: u_mem.clone(),
                    memory_extractor: u_mem_ext.clone(),
                    trace: u_trace.clone(),
                    subagents: u_sub.clone(),
                    subagent_stalls: u_stalls.clone(),
                    automations: u_auto.clone(),
                    media: u_media.clone(),
                    r2_media: u_r2.clone(),
                    creation: u_cre.clone(),
                    creation_profiles: u_crep.clone(),
                    mcp_runtime: u_mcpr.clone(),
                    plugins: u_plug.clone(),
                    plugin_runtime: u_prt.clone(),
                    tool_descriptions: u_tdesc.clone(),
                    web_search: u_wsearch.clone(),
                    platform: u_plat.clone(),
                    hooks: u_hooks.clone(),
                    user_profile: u_uprof.clone(),
                    node_background: u_nbg.clone(),
                    tool_settings: u_tset.clone(),
                    attachments: u_att.clone(),
                    backup_cancel: u_bcancel.clone(),
                    backup_lock: u_block.clone(),
                    round_auto_tx: u_rtx.clone(),
                    round_auto_rx: u_rrx.clone(),
                })
            })
        };
        plugin_runtime.bind_upgrader(kernel_upgrader.clone());
        bg_receipts::bind_process_terminal_callback(&processes, kernel_upgrader.clone());
        agent_tools::register_agent_and_session_tools(
            &mut registry,
            db.clone(),
            subagents.clone(),
            trace.clone(),
            kernel_upgrader,
        );
        schedule_tools::register_schedule_tools(&mut registry, db.clone(), automations.clone());

        let tools = Arc::new(registry);
        let _ = reg_weak.set(Arc::downgrade(&tools));

        Ok(Self {
            data_dir,
            databases_dir,
            db,
            llm,
            retry_config,
            events_tx,
            runs,
            sessions,
            deleting_sessions,
            processes,
            interactions,
            tools,
            tool_reveal,
            context_views,
            tool_spills,
            goals,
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
            subagent_stalls,
            automations,
            media,
            r2_media,
            creation,
            creation_profiles,
            mcp_runtime,
            plugins,
            plugin_runtime,
            tool_descriptions,
            web_search,
            platform,
            hooks,
            user_profile,
            node_background,
            tool_settings,
            attachments,
            backup_cancel,
            backup_lock,
            round_auto_tx,
            round_auto_rx,
        })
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
        let _ = tx
            .send(SessionCommand::Shutdown {
                discard_partial: false,
                reply: None,
            })
            .await;
    }

    #[tokio::test]
    async fn search_tools_hides_disabled_and_deleted_mcp_servers_while_showing_enabled() {
        let dir = std::env::temp_dir().join(format!("mio-search-mcp-{}", Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db.clone(), dir.clone());

        let mk_srv = |id: &str, enabled: bool| mio_model::McpServer {
            id: id.into(),
            name: id.into(),
            transport: mio_model::McpTransport::Http,
            url: "http://127.0.0.1:9".into(),
            command: String::new(),
            args: Vec::new(),
            headers_json: String::new(),
            enabled,
        };
        let mk_dto = |name: &str, group: &str| mio_model::ToolDefinitionDto {
            name: name.into(),
            group: group.into(),
            description: "alpha_needle tool".into(),
            input_schema: serde_json::Map::new(),
            source: "MCP".into(),
            approval: "ASK".into(),
            access: mio_model::ToolAccess::Read,
            execution_mode: "AUTO".into(),
            timeout_ms: None,
            mcp_ui: None,
            requires_interaction_host: false,
            hidden_from_model_catalog: false,
        };

        let srv_on = mk_srv("srv-on", true);
        let srv_off = mk_srv("srv-off", false);
        db.upsert_mcp_server(&srv_on).unwrap();
        db.upsert_mcp_server(&srv_off).unwrap();
        kernel
            .mcp_runtime()
            .insert_cached_for_test(srv_on, vec![mk_dto("mcp_alpha_on", "mcp:srv-on")]);
        kernel
            .mcp_runtime()
            .insert_cached_for_test(srv_off, vec![mk_dto("mcp_alpha_off", "mcp:srv-off")]);
        kernel.mcp_runtime().insert_cached_for_test(
            mk_srv("srv-del", true),
            vec![mk_dto("mcp_alpha_deleted", "srv-del")],
        );

        let search_tool = kernel.tools().get("search_tools").expect("search_tools registered");
        let args = serde_json::json!({ "query": "alpha_needle" });
        let ctx = mio_tools::ToolCallContext {
            session_id: "sess-search-mcp".into(),
            ..mio_tools::ToolCallContext::default()
        };
        let out = search_tool.invoke(args.as_object().unwrap(), &ctx).await;
        assert!(!out.is_error, "got: {}", out.text);
        assert!(out.text.contains("mcp_alpha_on"), "enabled MCP tool must appear: {}", out.text);
        assert!(!out.text.contains("mcp_alpha_off"), "disabled MCP tool must be hidden: {}", out.text);
        assert!(!out.text.contains("mcp_alpha_deleted"), "deleted MCP tool must be hidden: {}", out.text);

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn kernel_preserves_external_llm_host_image_encoder_when_platform_media_codec_is_none() {
        let dir = std::env::temp_dir().join(format!("mio-kernel-enc-keep-{}", Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let ext_enc: mio_llm::util::HostImageEncoderFn =
            Arc::new(|_p, _e, _px, _q| Some(("image/jpeg".into(), vec![0xFF, 0xD8, 0xFF, 0xE0])));
        let llm = LlmClient::new()
            .unwrap()
            .with_host_image_encoder(Some(ext_enc));
        let kernel = AgentKernel::with_full_paths(
            db,
            llm,
            LlmRetryConfig::default(),
            dir.clone(),
            dir.join("databases"),
            PlatformAdapters::minimal("Headless"),
        );
        assert!(
            kernel.llm().host_image_encoder().is_some(),
            "AgentKernel must preserve pre-configured LlmClient host_image_encoder when platform.media_codec is None"
        );
        assert!(kernel.media_resolver().host_image_encoder().is_some());
        let _ = std::fs::remove_dir_all(&dir);
    }
}
