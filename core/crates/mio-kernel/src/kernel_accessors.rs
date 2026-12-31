//! `AgentKernel` 只读门面与轻量访问器（自 `lib.rs` 拆出，保持主装配入口简洁）。

use crate::{
    automation::AutomationStore,
    context_view_tools::{ContextViewStore, ToolOutputSpillStore},
    creation::CreationService,
    creation_profiles::CreationProfileStore,
    job_goal_tools::GoalStore,
    knowledge_ops::KnowledgePipeline,
    mcp_runtime::McpRuntimeManager,
    media::MediaStore,
    node_background_store::NodeBackgroundStore,
    node_stores::{AttachmentDocumentStore, ToolSettingsStore, UserProfileStore},
    plugin_host,
    r2_media::R2MediaStore,
    subagent::SubagentManager,
    unified_skills, workspace_hooks, AgentKernel,
};
use mio_agent::AgentHookBus;
use mio_db::MioDb;
use mio_knowledge::{KnowledgeStore, MemoryStore};
use mio_llm::LlmClient;
use mio_model::{RunViewDto, ServerEvent, TodoItem};
use mio_plugin::PluginStore;
use mio_session::SessionTraceStore;
use mio_tools::{
    InteractionHub, McpClient, PlatformAdapters, ProcessManager, SkillStore, ToolDescriptionStore,
    ContainerStore, ToolRegistry, WebSearchStore, WorkspaceStore,
};
use std::path::Path;
use std::sync::Arc;
use tokio::sync::broadcast;
use uuid::Uuid;

impl AgentKernel {
    pub fn backup_cancel_flag(&self) -> Arc<std::sync::atomic::AtomicBool> {
        self.backup_cancel.clone()
    }

    pub fn backup_lock(&self) -> &Arc<tokio::sync::Mutex<()>> {
        &self.backup_lock
    }

    pub fn reset_backup_cancel(&self) {
        self.backup_cancel
            .store(false, std::sync::atomic::Ordering::SeqCst);
    }

    pub fn cancel_backup(&self) {
        self.backup_cancel
            .store(true, std::sync::atomic::Ordering::SeqCst);
    }

    pub fn data_dir(&self) -> &Path {
        &self.data_dir
    }

    pub fn databases_dir(&self) -> &Path {
        &self.databases_dir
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

    pub fn tool_reveal(&self) -> &mio_tools::ToolRevealRegistry {
        &self.tool_reveal
    }

    pub fn context_views(&self) -> &ContextViewStore {
        &self.context_views
    }

    pub fn tool_spills(&self) -> &ToolOutputSpillStore {
        &self.tool_spills
    }

    pub fn goals(&self) -> &GoalStore {
        &self.goals
    }

    pub fn workspaces(&self) -> &Arc<WorkspaceStore> {
        &self.workspaces
    }

    pub fn containers(&self) -> &Arc<ContainerStore> {
        &self.containers
    }

    pub fn allowed_host_roots(&self) -> Vec<std::path::PathBuf> {
        self.platform
            .privileged_files
            .as_deref()
            .map(mio_tools::platform::PrivilegedFileBackend::allowed_host_roots)
            .unwrap_or_default()
    }

    pub fn skills(&self) -> &Arc<SkillStore> {
        &self.skills
    }

    /// 导出 6 合 1 统一渐进式技能目录（`local` + `project` + `bundled` + `plugin` + `mcp` + `builtin`）。
    pub fn unified_skill_catalog(&self) -> Vec<mio_model::UnifiedSkillItemDto> {
        self.unified_skill_catalog_for_workspace(None)
    }

    /// 按可选工作区上下文导出 6 合 1 统一渐进式技能目录。
    pub fn unified_skill_catalog_for_workspace(
        &self,
        workspace_id: Option<&str>,
    ) -> Vec<mio_model::UnifiedSkillItemDto> {
        let ws_pair = workspace_id
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .and_then(|wid| self.workspaces.get(wid))
            .and_then(|ws| {
                let root = std::path::PathBuf::from(ws.path.trim());
                root.is_dir().then_some((ws.id, root))
            });
        let enabled_mcp_ids = crate::runner::enabled_mcp_server_allowlist(
            self.db.list_mcp_servers(),
            self.plugins.enabled_plugin_mcp_servers(),
        );
        unified_skills::build_unified_skill_catalog(
            &self.skills,
            &self.plugins,
            &self.mcp_runtime,
            Some(&self.tools),
            ws_pair.as_ref().map(|(id, p)| (id.as_str(), p.as_path())),
            Some(&self.plugin_runtime.workspace_hooks),
            &enabled_mcp_ids,
        )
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

    pub fn r2_media(&self) -> &R2MediaStore {
        &self.r2_media
    }

    pub fn media_resolver(&self) -> crate::media_resolve::MediaResolver {
        crate::media_resolve::MediaResolver::new(self.media.clone(), self.r2_media.clone())
            .with_allowed_roots(vec![
                self.data_dir.join("media"),
                self.data_dir.join("attachments"),
                self.data_dir.join("creation").join("videos"),
            ])
            .with_host_image_encoder(self.llm.host_image_encoder().cloned())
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

    pub fn plugin_runtime(&self) -> &plugin_host::PluginRuntimeBundle {
        &self.plugin_runtime
    }

    pub fn workspace_hooks(&self) -> &workspace_hooks::WorkspaceHooksManager {
        &self.plugin_runtime.workspace_hooks
    }

    pub fn shadow_checkpoints(&self) -> Option<&mio_tools::ShadowGitCheckpointManager> {
        self.plugin_runtime.shadow_checkpoints.as_ref()
    }

    pub fn reconcile_plugins(&self) {
        self.plugin_runtime.daemon.reconcile();
    }

    pub fn stop_plugin(&self, plugin_id: &str) {
        self.invalidate_plugin_mcp_servers(plugin_id, false);
        self.plugin_runtime.daemon.stop_plugin(plugin_id);
    }

    pub fn stop_plugin_for_uninstall(&self, plugin_id: &str) {
        self.invalidate_plugin_mcp_servers(plugin_id, true);
        self.plugin_runtime.daemon.stop_plugin(plugin_id);
    }

    pub fn restart_plugin(&self, plugin_id: &str) {
        self.invalidate_plugin_mcp_servers(plugin_id, false);
        self.plugin_runtime.daemon.restart_plugin(plugin_id);
    }

    pub fn stop_all_plugins(&self) {
        for p in self.plugins.list() {
            if let Some(m) = p.manifest {
                for srv in m.mcp_servers {
                    self.mcp_runtime.invalidate(&srv.id);
                }
            }
        }
        self.plugin_runtime.daemon.stop_all();
    }

    fn invalidate_plugin_mcp_servers(&self, plugin_id: &str, clear_oauth: bool) {
        for p in self.plugins.list() {
            let Some(m) = p.manifest else {
                continue;
            };
            if m.id != plugin_id {
                continue;
            }
            for srv in m.mcp_servers {
                self.mcp_runtime.invalidate(&srv.id);
                if clear_oauth {
                    self.mcp_runtime.clear_oauth(&srv.id);
                }
            }
        }
    }

    /// 响应宿主机低内存压力（如 Android `onTrimMemory`）：
    /// 1. 收缩 `mio.db` / `knowledge.db` / `memory.db` SQLite 页缓存；
    /// 2. 驱逐空闲 QuickJS 插件 Isolate（`aggressive=true` 时立即驱逐全部未在执行的 Isolate）；
    /// 3. 收紧内存中终态 Run 缓存。
    pub fn shrink_memory(&self, aggressive: bool) {
        self.db.shrink_memory();
        self.knowledge.shrink_memory();
        self.memory.shrink_memory();
        if aggressive {
            let _ = self.plugin_runtime.quickjs.evict_all_idle();
        } else {
            let _ = self.plugin_runtime.quickjs.evict_idle();
        }
        if let Ok(mut runs) = self.runs.lock() {
            let cap = if aggressive { 32 } else { crate::actor::MAX_TERMINAL_RUNS_IN_MEMORY };
            crate::actor_guards::prune_terminal_runs(&mut runs, cap);
        }
    }

    /// 立即扫描并派发已到期的定时自动化任务（供 Android Doze/Alarm 唤醒后立即触发，免等 5s 轮询周期）。
    pub fn tick_due_automations_now(&self) -> usize {
        let now = crate::runner::now_epoch_ms();
        let due = self.automations.claim_due_with_guards(now);
        let count = due.len();
        for (task, guard) in due {
            let _ = self.events_tx.send(ServerEvent::Invalidate {
                scope: mio_model::invalidate_scopes::AUTOMATIONS.to_string(),
                id: Some(task.id.clone()),
                reply_id: None,
                message: None,
                versions: None,
            });
            let k = self.clone();
            tokio::spawn(async move {
                if let Err(err) = k
                    .trigger_automation_with_guard(&task.id, None, Some(guard))
                    .await
                {
                    tracing::warn!(
                        task_id = %task.id,
                        error = %err,
                        "立即派发到期自动化任务失败"
                    );
                }
            });
        }
        self.automations.sync_next_wakeup();
        count
    }

    /// 冷启动后台自维护（非阻塞，1:1 对齐 JVM `MioApp` 首帧后收尾任务）：
    /// 1. 清扫超过 10 分钟且未被任何消息引用的孤儿上传附件；
    /// 2. 自动续跑上次进程退出时仍停留在 `QUEUED`/`RUNNING` 的视频生成任务与未完成 ComfyUI 队列作业。
    pub fn spawn_startup_housekeeping(&self) {
        let kernel = self.clone();
        tokio::spawn(async move {
            let _ = kernel.sweep_attachment_orphans(10 * 60 * 1000).await;
            for task in kernel.creation_profiles.list_video_tasks() {
                if matches!(task.phase.as_str(), "QUEUED" | "RUNNING") {
                    kernel.creation_profiles.resume_video_task(&task.id);
                }
            }
            for job in kernel.creation_profiles.list_comfy_jobs() {
                if crate::CreationProfileStore::is_resumable_comfy_job_state(&job.state) {
                    kernel.creation_profiles.resume_comfy_job(&job.id, &job.owner);
                }
            }
        });
    }

    pub fn events_sender(&self) -> &broadcast::Sender<ServerEvent> {
        &self.events_tx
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

    pub fn node_background(&self) -> &NodeBackgroundStore {
        &self.node_background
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
        self.runs
            .lock()
            .ok()
            .and_then(|m| m.get(run_id).cloned())
            .or_else(|| self.db.get_run_terminal(run_id).ok().flatten())
    }

    pub fn next_run_id() -> String {
        Uuid::new_v4().to_string()
    }

    #[cfg(test)]
    pub(crate) async fn spawn_actor_with_idle_ttl(
        &self,
        session_id: &str,
        idle_ttl: std::time::Duration,
    ) -> tokio::sync::mpsc::Sender<crate::actor::SessionCommand> {
        let tx = crate::actor::SessionActor::spawn_with_idle_ttl(
            session_id.to_string(),
            self.db.clone(),
            self.llm.clone(),
            self.retry_config.clone(),
            self.events_tx.clone(),
            self.runs.clone(),
            std::sync::Arc::downgrade(&self.sessions),
            idle_ttl,
            self.processes.clone(),
            self.tools.clone(),
            self.tool_reveal.clone(),
            self.context_views.clone(),
            self.tool_spills.clone(),
            self.goals.clone(),
            self.tool_descriptions.clone(),
            self.interactions.clone(),
            self.workspaces.clone(),
            self.containers.clone(),
            self.skills.clone(),
            self.knowledge_pipeline.clone(),
            self.memory.clone(),
            self.memory_extractor.clone(),
            self.trace.clone(),
            self.hooks.clone(),
            self.mcp_runtime.clone(),
            self.plugins.clone(),
            self.plugin_runtime.clone(),
            self.automations.clone(),
            self.round_auto_tx.clone(),
            self.user_profile.clone(),
            self.media_resolver(),
            self.keepalive_tracker.downgrade(),
        );
        self.sessions
            .lock()
            .await
            .insert(session_id.to_string(), tx.clone());
        tx
    }

    #[cfg(test)]
    pub(crate) async fn has_session_actor(&self, session_id: &str) -> bool {
        self.sessions.lock().await.contains_key(session_id)
    }
}

pub(crate) fn build_kernel_wire_observer(
    trace: &mio_session::SessionTraceStore,
    events_tx: &broadcast::Sender<ServerEvent>,
) -> mio_llm::WireLogObserver {
    let net_logs = trace.network_logs.clone();
    let ev_tx = events_tx.clone();
    std::sync::Arc::new(move |wire, dur_ms, err| {
        let now = crate::runner::now_epoch_ms();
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
            scope: mio_model::invalidate_scopes::NET_LOG.to_string(),
            id: None,
            reply_id: None,
            message: None,
            versions: None,
        });
    })
}
