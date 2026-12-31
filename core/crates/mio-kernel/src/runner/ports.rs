//! `AgentPorts` 适配器实现：回合目标解析、提示词组装、工具批执行、插话落盘与终态定稿。

use super::flow_probes::{emit_context_source_probes, ContextProbeInput};
use super::target::{batch_mask_tool_messages, latest_user_query, read_project_instructions};
use super::{encode_stats_json, now_epoch_ms, ActiveReplyState, TurnSpec};
use crate::context_view_tools::{ContextViewStore, ToolOutputSpillStore};
use crate::job_goal_tools::GoalStore;
use crate::knowledge_ops::KnowledgePipeline;
use crate::mcp_runtime::McpRuntimeManager;
use crate::node_stores::UserProfileStore;
use async_trait::async_trait;
use mio_agent::{
    AgentHookBus, AgentLoopError, AgentPorts, AgentRunResult, AgentStepResult, PendingInput,
    RoundStreamApplier, ToolBatchOutput,
};
use mio_db::MioDb;
use mio_knowledge::MemoryStore;
use mio_llm::{LlmClient, LlmRetryConfig, PromptMessage, ToolCall};
use mio_model::{
    flow_modules, flow_ports, invalidate_scopes, ModelInfo, Provider, ServerEvent, TavernPreset,
};
use mio_prompt::{PipelineCard, PipelineConfig, PromptBuilder};
use mio_session::{FlowMeta, SessionTraceStore};
use mio_tools::{
    InteractionHub, SkillStore, ToolDescriptionStore, ToolRegistry, ToolRevealRegistry,
    WorkspaceStore,
};
use std::collections::BTreeMap;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use tokio::sync::broadcast;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

pub(super) struct DbChatPorts {
    pub db: MioDb,
    pub llm: LlmClient,
    pub retry_config: LlmRetryConfig,
    pub events_tx: broadcast::Sender<ServerEvent>,
    pub live_state: Arc<Mutex<ActiveReplyState>>,
    pub spec: TurnSpec,
    pub parent_session_id: Option<String>,
    pub model: ModelInfo,
    pub provider: Provider,
    pub card: PipelineCard,
    pub preset: Option<TavernPreset>,
    pub processes: Arc<mio_tools::ProcessManager>,
    pub tools: Arc<ToolRegistry>,
    pub tool_reveal: ToolRevealRegistry,
    pub context_views: ContextViewStore,
    pub tool_spills: ToolOutputSpillStore,
    pub goals: GoalStore,
    pub tool_descriptions: ToolDescriptionStore,
    pub interactions: Arc<InteractionHub>,
    pub skills: Arc<SkillStore>,
    pub knowledge_pipeline: KnowledgePipeline,
    pub memory: MemoryStore,
    pub trace: SessionTraceStore,
    pub hooks: AgentHookBus,
    pub mcp_runtime: McpRuntimeManager,
    pub plugins: Arc<mio_plugin::PluginStore>,
    pub plugin_runtime: crate::plugin_host::PluginRuntimeBundle,
    pub turn_checkpoint_taken: std::sync::atomic::AtomicBool,
    pub user_profile: UserProfileStore,
    pub media_resolver: crate::media_resolve::MediaResolver,
    pub local_tools: Vec<String>,
    pub knowledge_base_id: Option<String>,
    #[allow(dead_code)]
    pub effective_config: serde_json::Value,
    pub workspace_id: Option<String>,
    pub container_id: Option<String>,
    pub workspaces: Arc<WorkspaceStore>,
    pub workspace_root: PathBuf,
    pub sandbox_mode: mio_model::SandboxMode,
    pub sandbox_allow_network: bool,
    pub applier: Arc<Mutex<RoundStreamApplier>>,
    pub committed_message_id: Arc<Mutex<Option<String>>>,
    pub turn_cancel: CancellationToken,
    pub(super) discard_on_cancel: Arc<std::sync::atomic::AtomicBool>,
    pub hook_prompt_additions: Vec<String>,
    pub current_reply_id: Arc<Mutex<String>>,
    pub assembled_chain: Arc<Mutex<Vec<mio_model::ChatMessage>>>,
    pub emitted_artifact_refs: Arc<Mutex<std::collections::HashSet<String>>>,
    pub scanned_parts_watermark: Arc<std::sync::atomic::AtomicUsize>,
}

impl DbChatPorts {
    pub(super) fn active_reply_id(&self) -> String {
        self.current_reply_id
            .lock()
            .map(|g| g.clone())
            .unwrap_or_else(|_| self.spec.reply_id.clone())
    }
}

#[async_trait]
impl AgentPorts for DbChatPorts {
    async fn assemble(&self, step: u32) -> Result<Vec<PromptMessage>, AgentLoopError> {
        // 首步组装前检查自动压缩门禁（触顶压缩比例由会话/全局配置驱动，失败透明降级不阻断主流程）
        if step == 0
            && self.spec.target_slot_id.is_none()
            && self.spec.truncate_after_message_id.is_none()
        {
            let profile = self.user_profile.get();
            let deps = crate::compressor::CompressDeps {
                db: &self.db,
                llm: &self.llm,
                retry: &self.retry_config,
                events_tx: &self.events_tx,
                flow: &self.trace.flow,
                context_views: &self.context_views,
                hooks: &self.hooks,
                cancel: self.turn_cancel.clone(),
                user_name: &profile.name,
            };
            if let Err(err) = crate::compressor::compress_session(
                &deps,
                &self.spec.session_id,
                Some(&self.spec.run_id),
                mio_prompt::CompressTrigger::Auto,
            )
            .await
            {
                if self.turn_cancel.is_cancelled() {
                    return Err(AgentLoopError::Cancelled);
                }
                tracing::warn!(session_id = %self.spec.session_id, error = %err, "自动上下文压缩跳过/失败，按原历史继续");
            }
            if self.turn_cancel.is_cancelled() {
                return Err(AgentLoopError::Cancelled);
            }
        }

        let assemble_flow = self.trace.flow.begin_meta(
            flow_modules::INBOX,
            flow_modules::PROMPT,
            if step == 0 {
                "组装提示词与上下文".to_string()
            } else {
                format!("刷新第 {step} 步上下文")
            },
            FlowMeta {
                session_id: Some(&self.spec.session_id),
                parent_session_id: self.parent_session_id.as_deref(),
                run_id: Some(&self.spec.run_id),
                from_port: Some(flow_ports::INBOX_TURN),
                to_port: Some(flow_ports::BUS_ASSEMBLE),
                sub_target: Some("assemble"),
                ..FlowMeta::default()
            },
        );
        let db = self.db.clone();
        let sid = self.spec.session_id.clone();
        let timeline = db
            .run_blocking(move |d| d.get_timeline(&sid))
            .await
            .map_err(|e| AgentLoopError::Failed(format!("读取历史消息失败：{e}")))?;

        let active_rid = self.active_reply_id();
        let segment_switched = active_rid != self.spec.reply_id;
        let mut filtered = Vec::with_capacity(timeline.messages.len());
        for msg in &timeline.messages {
            if msg.id == active_rid {
                continue;
            }
            if !segment_switched {
                if let Some(target_slot) = &self.spec.target_slot_id {
                    if msg.slot_id.as_deref() == Some(target_slot.as_str()) {
                        // 重新生成某条历史助手消息时，上下文必须停在该槽位之前，严禁把后续回合泄露进本轮提示词
                        break;
                    }
                }
            }
            filtered.push(msg.clone());
            if !segment_switched {
                if let Some(cutoff) = &self.spec.truncate_after_message_id {
                    if msg.id == *cutoff {
                        break;
                    }
                }
            }
        }

        let projected = self.context_views.project(&self.spec.session_id, &filtered);
        if let Ok(mut g) = self.assembled_chain.lock() {
            *g = projected.clone();
        }
        let (active_tools, visibility_plan) = self.resolve_active_tools_and_plan().await;
        let replay_ctx = super::dialect_prep::build_replay_context(
            &self.provider,
            &self.model,
            !active_tools.is_empty(),
        )
        .with_allowed_attachment_roots(self.media_resolver.allowed_roots().to_vec());
        let history_lines =
            PromptBuilder::history_from_timeline_for_target(&projected, &replay_ctx);
        let mut extra_macros = BTreeMap::new();
        let mut memory_bytes: i64 = 0;
        let mut memory_count: i64 = 0;
        let mem_ws = self.workspace_id.clone();
        let revealed = self.tool_reveal.revealed(&self.spec.session_id);
        let policy = mio_tools::ToolAccessPolicy::for_session(self.local_tools.clone(), revealed);
        let allow_memory_read_hint =
            compute_allow_memory_read_hint(&policy, &active_tools, &visibility_plan);
        match self
            .memory
            .run_blocking(move |m| {
                Ok(m.build_prompt_macros_with_options(mem_ws.as_deref(), allow_memory_read_hint))
            })
            .await
        {
            Ok(mem_macros) => {
                for (k, v) in mem_macros {
                    if !v.is_empty() {
                        memory_bytes += v.len() as i64;
                        memory_count += 1;
                        extra_macros.insert(k, v);
                    }
                }
            }
            Err(err) => {
                tracing::warn!(
                    session_id = %self.spec.session_id,
                    error = %err,
                    "读取长期记忆提示词宏失败，本步将跳过记忆注入"
                );
            }
        }
        let allow_skills_catalog = policy.is_authorized(
            mio_tools::ToolSourceKind::Local,
            "skill",
            "skill_read",
        ) || policy.is_authorized(
            mio_tools::ToolSourceKind::Local,
            "skill",
            "skill_list",
        ) || !visibility_plan.deferred.is_empty();
        let db_for_blocking = self.db.clone();
        let skills_for_blocking = Arc::clone(&self.skills);
        let plugins_for_blocking = Arc::clone(&self.plugins);
        let mcp_for_blocking = self.mcp_runtime.clone();
        let ws_hooks_for_blocking = self.plugin_runtime.workspace_hooks.clone();
        let deferred_for_blocking = visibility_plan.deferred.clone();
        let ws_key_for_blocking = crate::project_skill_trust::resolve_workspace_trust_key(
            Some(&self.workspaces),
            self.workspace_id.as_deref(),
            self.container_id.as_deref(),
            &self.workspace_root,
        );
        let ws_root_for_blocking = self.workspace_root.clone();
        let processes_for_blocking = Arc::clone(&self.processes);
        let sandbox_strict = self.sandbox_mode.is_strict();
        let (skill_catalog, project_instructions, platform_env_hint) =
            tokio::task::spawn_blocking(move || {
                let catalog = if allow_skills_catalog {
                    let enabled_mcp_ids = crate::runner::enabled_mcp_server_allowlist(
                        db_for_blocking.list_mcp_servers(),
                        plugins_for_blocking.enabled_plugin_mcp_servers(),
                    );
                    crate::unified_skills::build_prompt_available_skills_catalog(
                        &skills_for_blocking,
                        &plugins_for_blocking,
                        &mcp_for_blocking,
                        &deferred_for_blocking,
                        Some((&ws_key_for_blocking, &ws_root_for_blocking)),
                        Some(&ws_hooks_for_blocking),
                        &enabled_mcp_ids,
                    )
                } else {
                    String::new()
                };
                let proj = read_project_instructions(&ws_root_for_blocking);
                let hint = processes_for_blocking
                    .sandbox_executor()
                    .and_then(|s| s.environment_hint(sandbox_strict))
                    .filter(|s| !s.trim().is_empty());
                (catalog, proj, hint)
            })
            .await
            .unwrap_or_default();
        let skill_catalog_bytes = skill_catalog.len() as i64;
        if !skill_catalog.is_empty() {
            extra_macros.insert("skill".to_string(), skill_catalog.clone());
            extra_macros.insert("skills".to_string(), skill_catalog);
        }
        let mut exec_env = format!(
            "Host OS: {} ({}) | Workspace: {} | Sandbox: {}",
            std::env::consts::OS,
            std::env::consts::ARCH,
            self.workspace_root.display(),
            if self.sandbox_mode.is_strict() {
                if self.sandbox_allow_network {
                    "strict (isolated to workspace)"
                } else {
                    "strict (isolated to workspace, offline)"
                }
            } else {
                "off (host)"
            },
        );
        if let Some(hint) = platform_env_hint {
            exec_env.push_str(" | ");
            exec_env.push_str(hint.trim());
        }
        extra_macros.insert("executionEnvironment".to_string(), exec_env);
        if let Some(proj) = project_instructions {
            extra_macros.insert("project_instructions".to_string(), proj);
        }
        if step == 0 && preset_uses_knowledge_retrieval(&self.card, self.preset.as_ref()) {
            if let Some(kb_id) = self.knowledge_base_id.as_deref().filter(|s| !s.trim().is_empty()) {
                if let Some(query) = latest_user_query(&filtered) {
                    match self.knowledge_pipeline.search_base(kb_id, &query).await {
                        Ok(res) => {
                            if !res.hits.is_empty() {
                                let rendered = res
                                    .hits
                                    .iter()
                                    .take(5)
                                    .enumerate()
                                    .map(|(i, h)| format!("[知识片段 {} | {}]\n{}", i + 1, h.doc_name, h.text))
                                    .collect::<Vec<_>>()
                                    .join("\n\n");
                                extra_macros.insert("knowledge_retrieval".to_string(), rendered);
                            }
                        }
                        Err(err) => {
                            tracing::warn!(
                                session_id = %self.spec.session_id,
                                knowledge_base_id = %kb_id,
                                error = %err,
                                "检索会话绑定知识库失败，本步将跳过知识注入"
                            );
                        }
                    }
                }
            }
        }

        let profile = self.user_profile.get();
        emit_context_source_probes(
            &self.trace.flow,
            &ContextProbeInput {
                session_id: &self.spec.session_id,
                parent_session_id: self.parent_session_id.as_deref(),
                run_id: &self.spec.run_id,
                card: &self.card,
                preset: self.preset.as_ref(),
                history: &history_lines,
                memory_bytes,
                memory_count,
                skill_catalog_bytes,
                active_tools: &active_tools,
            },
        );
        let active_tool_names = active_tools.into_iter().map(|t| t.name).collect();
        let cfg = PipelineConfig {
            model: self.model.wire_id.clone(),
            user_name: if profile.name.trim().is_empty() {
                "User".to_string()
            } else {
                profile.name
            },
            persona: profile.persona,
            chat_id: self.spec.session_id.clone(),
            max_context: mio_prompt::resolve_context_window(self.model.context_tokens),
            max_response: self.model.max_output_tokens.unwrap_or(4096),
            tool_names: active_tool_names,
            extra_macros,
            ..PipelineConfig::default()
        };
        let built = PromptBuilder::build(&self.card, self.preset.as_ref(), &history_lines, &cfg);
        let mut prompt_msgs = built.to_prompt_messages();
        if !self.hook_prompt_additions.is_empty() {
            // 追加至动态尾部（绝不 insert(0) 破坏静态系统提示前缀），保障 Prompt KV-Cache 命中率
            prompt_msgs.push(PromptMessage::text(
                "system",
                self.hook_prompt_additions.join("\n\n"),
            ));
        }
        assemble_flow.finish_ok(
            Some("上下文组装完成"),
            None,
            Some(prompt_msgs.len() as i64),
        );
        Ok(prompt_msgs)
    }

    fn prefix_revision(&self) -> Option<u64> {
        let cv = self.context_views.get(&self.spec.session_id).revision;
        let rv = self.tool_reveal.revision(&self.spec.session_id);
        Some(compose_prefix_revision(cv, rv))
    }

    async fn request(
        &self,
        step: u32,
        messages: &[PromptMessage],
        cancel: CancellationToken,
    ) -> Result<AgentStepResult, AgentLoopError> {
        self.run_llm_request_with_tools(step, messages, cancel, true)
            .await
    }

    async fn request_final_summary(
        &self,
        step: u32,
        messages: &[PromptMessage],
        cancel: CancellationToken,
    ) -> Result<AgentStepResult, AgentLoopError> {
        self.run_llm_request_with_tools(step, messages, cancel, false)
            .await
    }

    async fn execute_tools(
        &self,
        step: u32,
        calls: &[ToolCall],
        cancel: CancellationToken,
    ) -> Result<ToolBatchOutput, AgentLoopError> {
        self.execute_tools_batch(step, calls, cancel).await
    }

    async fn finish_segment(
        &self,
        _result: &AgentRunResult,
    ) -> Result<(), AgentLoopError> {
        let (parts, created_at, stats_json) = {
            let guard = self.applier.lock().expect("applier lock poisoned");
            if guard.parts().is_empty() {
                return Ok(());
            }
            let now = now_epoch_ms();
            let seg_started_at = guard.started_at_ms();
            let (usage, stats) = guard.current_stats(now);
            let last_usage = guard.last_wire_usage();
            (
                guard.snapshot_parts_for_persist(),
                seg_started_at,
                encode_stats_json(usage, last_usage, stats),
            )
        };
        let finished_at = Some(now_epoch_ms());
        let mut parts = parts;
        crate::bg_receipts::reconcile_background_tool_parts(&self.processes, &mut parts);
        let seg_id = self.active_reply_id();
        let next_reply_id = Uuid::new_v4().to_string();
        let db = self.db.clone();
        let sid = self.spec.session_id.clone();
        let mid = self.model.id.clone();
        let seg_id_db = seg_id.clone();
        let (saved, versions) = db
            .run_blocking(move |d| {
                d.save_assistant_reply(
                    &sid,
                    &seg_id_db,
                    &parts,
                    Some(&mid),
                    created_at,
                    finished_at,
                    None,
                    &stats_json,
                )
            })
            .await
            .map_err(|e| AgentLoopError::Failed(format!("插话前分段落库失败：{e}")))?;
        // 仅在落库成功后才清空当前分段缓冲并同锁归零成品扫描水位，杜绝落库失败丢内容或并发扫到旧水位
        {
            let mut guard = self.applier.lock().expect("applier lock poisoned");
            let _ = guard.take_segment_parts();
            self.scanned_parts_watermark
                .store(0, std::sync::atomic::Ordering::Release);
        }
        if let Ok(mut rid_guard) = self.current_reply_id.lock() {
            *rid_guard = next_reply_id.clone();
        }
        if let Ok(mut live) = self.live_state.lock() {
            live.parts.clear();
            live.reply_id = Some(next_reply_id.clone());
            if let Some(ref mut view) = live.live {
                view.reply_id = Some(next_reply_id.clone());
            }
            live.rev = 0;
        }
        let _ = self.events_tx.send(ServerEvent::DisplayEnded {
            session_id: self.spec.session_id.clone(),
            reply_id: Some(seg_id.clone()),
        });
        let _ = self.events_tx.send(ServerEvent::Invalidate {
            scope: invalidate_scopes::MESSAGES.to_string(),
            id: Some(self.spec.session_id.clone()),
            reply_id: Some(seg_id),
            message: Some(saved),
            versions: Some(versions),
        });
        let _ = self.events_tx.send(ServerEvent::DisplayStarted {
            session_id: self.spec.session_id.clone(),
            reply_id: Some(next_reply_id),
        });
        Ok(())
    }

    async fn on_step_inputs(&self, inputs: &[PendingInput]) -> Result<bool, AgentLoopError> {
        let db = self.db.clone();
        let sid = self.spec.session_id.clone();
        for item in inputs {
            let db_c = db.clone();
            let sid_c = sid.clone();
            let id = Uuid::new_v4().to_string();
            let parts = item.parts.clone();
            let src = item.source.clone();
            let saved = db_c
                .run_blocking(move |d| d.append_user(&sid_c, &id, &parts, &src))
                .await
                .map_err(|e| AgentLoopError::Failed(format!("落盘插话失败：{e}")))?;
            let _ = self.events_tx.send(ServerEvent::Invalidate {
                scope: invalidate_scopes::MESSAGES.to_string(),
                id: Some(self.spec.session_id.clone()),
                reply_id: None,
                message: Some(saved),
                versions: None,
            });
        }
        Ok(true)
    }

    async fn before_next_step(
        &self,
        _step: u32,
        messages: &[PromptMessage],
    ) -> Result<Option<Vec<PromptMessage>>, AgentLoopError> {
        let masked = batch_mask_tool_messages(
            self.model.context_tokens,
            &self.effective_config,
            messages,
        );
        let candidate = masked.as_deref().unwrap_or(messages);
        let eff_window = mio_prompt::resolve_context_window(self.model.context_tokens) as usize;
        let trigger_pct = crate::compressor::read_percent_opt(
            &self.effective_config,
            "compressTriggerPercent",
        )
        .unwrap_or(75)
        .clamp(0, 95) as usize;
        let est = super::target::estimate_prompt_messages_tokens(candidate);
        if eff_window > 0
            && trigger_pct > 0
            && est >= eff_window.saturating_mul(trigger_pct) / 100
            && !self
                .context_views
                .is_compaction_breaker_open(&self.spec.session_id)
        {
            match crate::compressor::compress_inline_with_prefix(
                &self.llm,
                &self.retry_config,
                &self.provider,
                &self.model,
                &self.active_tool_definitions().await,
                candidate,
                Some(&self.media_resolver),
                self.turn_cancel.clone(),
            )
            .await
            {
                Ok(Some(compacted)) => {
                    if self.turn_cancel.is_cancelled() {
                        return Err(AgentLoopError::Cancelled);
                    }
                    self.context_views
                        .record_compaction_success(&self.spec.session_id);
                    return Ok(Some(compacted));
                }
                Ok(None) => {
                    if self.turn_cancel.is_cancelled() {
                        return Err(AgentLoopError::Cancelled);
                    }
                }
                Err(e) => {
                    if self.turn_cancel.is_cancelled() {
                        return Err(AgentLoopError::Cancelled);
                    }
                    self.context_views
                        .record_compaction_failure(&self.spec.session_id);
                    tracing::warn!(session_id = %self.spec.session_id, error = %e, "步内同模型 KV 复用压缩失败，保留现有消息继续");
                }
            }
        }
        Ok(masked)
    }

    async fn finish(&self, _result: &AgentRunResult) -> Result<(), AgentLoopError> {
        let (parts, created_at, stats_json) = {
            let guard = self.applier.lock().expect("applier lock poisoned");
            let now = now_epoch_ms();
            let (usage, stats) = guard.current_stats(now);
            let last_usage = guard.last_wire_usage();
            (
                guard.snapshot_parts_for_persist(),
                guard.started_at_ms(),
                encode_stats_json(usage, last_usage, stats),
            )
        };
        let finished_at = Some(now_epoch_ms());
        let mut parts = parts;
        crate::bg_receipts::reconcile_background_tool_parts(&self.processes, &mut parts);
        let parts_post_check = parts.clone();
        let db = self.db.clone();
        let sid = self.spec.session_id.clone();
        let rid = self.active_reply_id();
        let mid = self.model.id.clone();
        // 插话切换过分段后，后续段必须落为新气泡而非覆盖第一段的目标槽位
        let slot = (rid == self.spec.reply_id)
            .then(|| self.spec.target_slot_id.clone())
            .flatten();
        let rid_event = rid.clone();

        let store_flow = self.trace.flow.begin_meta(
            flow_modules::LLM,
            flow_modules::STORAGE,
            "回复定稿落库",
            FlowMeta {
                session_id: Some(&self.spec.session_id),
                parent_session_id: self.parent_session_id.as_deref(),
                run_id: Some(&self.spec.run_id),
                from_port: Some(flow_ports::LLM_COMMIT),
                to_port: Some(flow_ports::STORAGE_MESSAGES),
                sub_target: Some("mio.db"),
                ..FlowMeta::default()
            },
        );
        let (saved, versions) = match db
            .run_blocking(move |d| {
                d.save_assistant_reply(
                    &sid,
                    &rid,
                    &parts,
                    Some(&mid),
                    created_at,
                    finished_at,
                    slot.as_deref(),
                    &stats_json,
                )
            })
            .await
        {
            Ok(v) => {
                store_flow.finish_ok(Some("回复已落库"), None, None);
                v
            }
            Err(e) => {
                let msg = format!("保存回复失败：{e}");
                store_flow.finish_err(Some("落库失败"), &msg);
                return Err(AgentLoopError::Failed(msg));
            }
        };

        *self.committed_message_id.lock().unwrap() = Some(saved.id.clone());

        // 0ms 原位升格：Invalidate 随带完整权威 ChatMessage + versions 列表
        let _ = self.events_tx.send(ServerEvent::Invalidate {
            scope: invalidate_scopes::MESSAGES.to_string(),
            id: Some(self.spec.session_id.clone()),
            reply_id: Some(rid_event),
            message: Some(saved),
            versions: Some(versions),
        });
        crate::bg_receipts::reconcile_persisted_background_tools(
            &self.db,
            &self.processes,
            &self.events_tx,
            &self.spec.session_id,
            &parts_post_check,
        )
        .await;
        Ok(())
    }
    async fn on_doom_loop(
        &self,
        step: u32,
        nudged_only: bool,
        reason: &str,
    ) -> Result<(), AgentLoopError> {
        self.record_doom_loop(step, nudged_only, reason);
        Ok(())
    }
}

fn preset_uses_knowledge_retrieval(card: &PipelineCard, preset: Option<&TavernPreset>) -> bool {
    const NEEDLE: &str = "{{knowledge_retrieval}}";
    let Some(p) = preset else {
        return false;
    };
    if card.description.contains(NEEDLE)
        || card.personality.contains(NEEDLE)
        || card.scenario.contains(NEEDLE)
    {
        return true;
    }
    p.entries
        .iter()
        .any(|e| e.mounted && e.enabled && !e.marker && e.content.contains(NEEDLE))
}

fn compute_allow_memory_read_hint(
    _policy: &mio_tools::ToolAccessPolicy,
    active_tools: &[mio_llm::ToolDefinition],
    _visibility_plan: &mio_tools::ToolVisibilityPlan,
) -> bool {
    // 仅当 memory_read 实际已暴露在当前 tools[] 中时才提示直接调用，避免延迟未揭示时诱导模型触发非法调用
    active_tools
        .iter()
        .any(|t| t.name.eq_ignore_ascii_case("memory_read"))
}

fn compose_prefix_revision(context_view_rev: u64, tool_reveal_rev: u64) -> u64 {
    (context_view_rev << 32) ^ tool_reveal_rev
}

#[cfg(test)]
mod tests {
    use super::compose_prefix_revision;
    use crate::context_view_tools::ContextViewStore;
    use mio_tools::ToolRevealRegistry;

    #[test]
    fn prefix_revision_changes_on_first_context_view_update_from_0_to_1() {
        let views = ContextViewStore::new();
        let reveal = ToolRevealRegistry::new();
        let sid = "s-rev";

        let rev0 = compose_prefix_revision(views.get(sid).revision, reveal.revision(sid));
        assert_eq!(views.get(sid).revision, 0);

        views.update(sid, |st| {
            st.hidden_ids.insert("m1".into());
        });
        assert_eq!(views.get(sid).revision, 1);
        let rev1 = compose_prefix_revision(views.get(sid).revision, reveal.revision(sid));
        assert_ne!(
            rev0, rev1,
            "first context_manage update (revision 0 -> 1) must invalidate prefix_revision"
        );

        views.update(sid, |st| {
            st.pinned_ids.insert("m2".into());
        });
        let rev2 = compose_prefix_revision(views.get(sid).revision, reveal.revision(sid));
        assert_ne!(rev1, rev2);
    }

    #[tokio::test]
    async fn finish_segment_preserves_applier_on_db_error_and_drains_only_after_commit() {
        use super::DbChatPorts;
        use mio_agent::{AgentPorts, AgentRunResult, AgentStatus, RoundStreamApplier};
        use mio_model::ChatMessagePart;
        use std::sync::{Arc, Mutex};
        use tokio_util::sync::CancellationToken;

        let dir = std::env::temp_dir().join(format!("mio-fin-seg-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = mio_db::MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let kernel = crate::AgentKernel::with_data_dir(db.clone(), dir.clone());

        let make_ports = |session_id: String, applier: Arc<Mutex<RoundStreamApplier>>| DbChatPorts {
            db: db.clone(),
            llm: kernel.llm().clone(),
            retry_config: mio_llm::LlmRetryConfig::default(),
            events_tx: kernel.events_sender().clone(),
            live_state: Arc::new(Mutex::new(crate::ActiveReplyState::default())),
            spec: crate::TurnSpec {
                session_id,
                run_id: "run-seg".into(),
                reply_id: "rep-seg-1".into(),
                user_message_id: None,
                user_parts: None,
                user_source: "user".into(),
                target_slot_id: None,
                truncate_after_message_id: None,
                max_steps: None,
                turn_config_override: None,
                automation_task_id: None,
            },
            parent_session_id: None,
            model: mio_model::ModelInfo {
                id: "m-seg".into(),
                wire_id: "m-seg".into(),
                name: "Seg".into(),
                provider_id: "p-seg".into(),
                provider_name: "Seg".into(),
                model_type: mio_model::ModelType::Chat,
                input_modalities: std::collections::BTreeSet::new(),
                output_modalities: std::collections::BTreeSet::new(),
                context_tokens: 8192,
                temperature: None,
                top_p: None,
                thinking: None,
                capability_config: String::new(),
                max_output_tokens: None,
            },
            provider: mio_model::Provider {
                id: "p-seg".into(),
                name: "Seg".into(),
                provider_type: mio_model::ProviderType::OpenAI,
                base_url: "http://127.0.0.1:9".into(),
                api_key: String::new(),
                path: String::new(),
                enabled: true,
                kind: mio_model::ProviderKind::Model,
                thinking_passback: false,
                protocol_config: String::new(),
            },
            card: mio_prompt::PipelineCard::default(),
            preset: None,
            processes: kernel.processes.clone(),
            tools: kernel.tools().clone(),
            tool_reveal: kernel.tool_reveal().clone(),
            context_views: kernel.context_views().clone(),
            tool_spills: kernel.tool_spills().clone(),
            goals: kernel.goals().clone(),
            tool_descriptions: kernel.tool_descriptions().clone(),
            interactions: kernel.interactions().clone(),
            skills: kernel.skills().clone(),
            knowledge_pipeline: kernel.knowledge_pipeline().clone(),
            memory: kernel.memory().clone(),
            trace: kernel.trace().clone(),
            hooks: kernel.hooks().clone(),
            mcp_runtime: kernel.mcp_runtime().clone(),
            plugins: kernel.plugins().clone(),
            plugin_runtime: kernel.plugin_runtime().clone(),
            turn_checkpoint_taken: std::sync::atomic::AtomicBool::new(false),
            user_profile: kernel.user_profile().clone(),
            media_resolver: kernel.media_resolver(),
            local_tools: Vec::new(),
            knowledge_base_id: None,
            effective_config: serde_json::json!({}),
            workspace_id: None,
            container_id: None,
            workspaces: kernel.workspaces().clone(),
            workspace_root: dir.clone(),
            sandbox_mode: mio_model::SandboxMode::Off,
            sandbox_allow_network: true,
            applier,
            committed_message_id: Arc::new(Mutex::new(None)),
            turn_cancel: CancellationToken::new(),
            discard_on_cancel: Arc::new(std::sync::atomic::AtomicBool::new(false)),
            hook_prompt_additions: Vec::new(),
            current_reply_id: Arc::new(Mutex::new("rep-seg-1".into())),
            assembled_chain: Arc::new(Mutex::new(Vec::new())),
            emitted_artifact_refs: Arc::new(Mutex::new(std::collections::HashSet::new())),
            scanned_parts_watermark: Arc::new(std::sync::atomic::AtomicUsize::new(0)),
        };

        let dummy_res = AgentRunResult {
            status: AgentStatus::Completed,
            steps: 1,
        };

        // 反例：落库失败（会话不存在触发外键失败）时，applier 中的插话前半段必须原样保留，绝不丢失
        let applier_fail = Arc::new(Mutex::new(RoundStreamApplier::new(vec![
            ChatMessagePart::Text {
                content: "pre-steer important content".into(),
            },
        ])));
        let ports_fail = make_ports("nonexistent-session".into(), Arc::clone(&applier_fail));
        assert!(ports_fail.finish_segment(&dummy_res).await.is_err());
        assert_eq!(
            applier_fail.lock().unwrap().parts().len(),
            1,
            "applier must NOT be drained when save_assistant_reply fails"
        );

        // 正例：落库成功后才清空 applier 并轮换 current_reply_id
        let live_sess = kernel
            .create_session(&mio_model::NewChatDto::default())
            .await
            .unwrap();
        let applier_ok = Arc::new(Mutex::new(RoundStreamApplier::new(vec![
            ChatMessagePart::Text {
                content: "segment one committed".into(),
            },
        ])));
        let ports_ok = make_ports(live_sess.id.clone(), Arc::clone(&applier_ok));
        ports_ok.finish_segment(&dummy_res).await.unwrap();
        assert!(applier_ok.lock().unwrap().parts().is_empty());
        assert_ne!(ports_ok.active_reply_id(), "rep-seg-1");
        let tl = db.get_timeline(&live_sess.id).unwrap();
        assert!(tl.messages.iter().any(|m| m.id == "rep-seg-1"));

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn runner_ports_gates_available_skills_macro_and_populates_skill_and_skills_aliases() {
        use super::DbChatPorts;
        use mio_agent::{AgentPorts, RoundStreamApplier};
        use mio_model::{ChatMessagePart, NewChatDto};
        use serde_json::json;
        use std::sync::{Arc, Mutex};
        use tokio_util::sync::CancellationToken;

        let dir = std::env::temp_dir().join(format!("mio-ports-skill-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = mio_db::MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let kernel = crate::AgentKernel::with_data_dir(db.clone(), dir.clone());
        let preset: mio_model::TavernPreset = serde_json::from_value(json!({
            "id": "p-skill-macro",
            "name": "Skill Macro",
            "entries": [{
                "entryIndex": 0,
                "identifier": "e1",
                "name": "main",
                "role": "system",
                "content": "ONE={{skill}}\nTWO={{skills}}",
                "enabled": true,
                "mounted": true,
                "marker": false
            }]
        }))
        .unwrap();
        db.upsert_preset(&preset).unwrap();

        let make_ports = |sid: &str, local_tools: Vec<String>| DbChatPorts {
            db: db.clone(),
            llm: kernel.llm().clone(),
            retry_config: mio_llm::LlmRetryConfig::default(),
            events_tx: kernel.events_sender().clone(),
            live_state: Arc::new(Mutex::new(crate::ActiveReplyState::default())),
            spec: crate::TurnSpec {
                session_id: sid.into(),
                run_id: "r1".into(),
                reply_id: "rep1".into(),
                user_message_id: None,
                user_parts: Some(vec![ChatMessagePart::Text { content: "hi".into() }]),
                user_source: "user".into(),
                target_slot_id: None,
                truncate_after_message_id: None,
                max_steps: None,
                turn_config_override: None,
                automation_task_id: None,
            },
            parent_session_id: None,
            model: serde_json::from_value(json!({
                "id": "m1", "wireId": "m1", "name": "m1", "providerId": "p1", "type": "CHAT"
            }))
            .unwrap(),
            provider: mio_model::Provider {
                id: "p1".into(),
                name: "p1".into(),
                provider_type: mio_model::ProviderType::OpenAI,
                base_url: "http://127.0.0.1:9".into(),
                api_key: String::new(),
                path: String::new(),
                enabled: true,
                kind: mio_model::ProviderKind::Model,
                thinking_passback: false,
                protocol_config: String::new(),
            },
            card: mio_prompt::PipelineCard::default(),
            preset: Some(preset.clone()),
            processes: kernel.processes.clone(),
            tools: kernel.tools().clone(),
            tool_reveal: kernel.tool_reveal().clone(),
            context_views: kernel.context_views().clone(),
            tool_spills: kernel.tool_spills().clone(),
            goals: kernel.goals().clone(),
            tool_descriptions: kernel.tool_descriptions().clone(),
            interactions: kernel.interactions().clone(),
            skills: kernel.skills().clone(),
            knowledge_pipeline: kernel.knowledge_pipeline().clone(),
            memory: kernel.memory().clone(),
            trace: kernel.trace().clone(),
            hooks: kernel.hooks().clone(),
            mcp_runtime: kernel.mcp_runtime().clone(),
            plugins: kernel.plugins().clone(),
            plugin_runtime: kernel.plugin_runtime().clone(),
            turn_checkpoint_taken: std::sync::atomic::AtomicBool::new(false),
            user_profile: kernel.user_profile().clone(),
            media_resolver: kernel.media_resolver(),
            local_tools,
            knowledge_base_id: None,
            effective_config: json!({}),
            workspace_id: None,
            container_id: None,
            workspaces: kernel.workspaces().clone(),
            workspace_root: dir.clone(),
            sandbox_mode: mio_model::SandboxMode::Off,
            sandbox_allow_network: true,
            applier: Arc::new(Mutex::new(RoundStreamApplier::new(Vec::new()))),
            committed_message_id: Arc::new(Mutex::new(None)),
            turn_cancel: CancellationToken::new(),
            discard_on_cancel: Arc::new(std::sync::atomic::AtomicBool::new(false)),
            hook_prompt_additions: Vec::new(),
            current_reply_id: Arc::new(Mutex::new("rep1".into())),
            assembled_chain: Arc::new(Mutex::new(Vec::new())),
            emitted_artifact_refs: Arc::new(Mutex::new(std::collections::HashSet::new())),
            scanned_parts_watermark: Arc::new(std::sync::atomic::AtomicUsize::new(0)),
        };

        let s1 = kernel.create_session(&NewChatDto::default()).await.unwrap();
        let msgs_empty = make_ports(&s1.id, vec![]).assemble(0).await.unwrap();
        let text_empty: String = msgs_empty
            .iter()
            .map(|m| m.texts.join("\n"))
            .collect::<Vec<_>>()
            .join("\n");
        assert!(
            !text_empty.contains("<available_skills>"),
            "must NOT inject <available_skills> when localTools is empty: {text_empty}"
        );

        let msgs_on = make_ports(&s1.id, vec!["skill".into()])
            .assemble(0)
            .await
            .unwrap();
        let text_on: String = msgs_on
            .iter()
            .map(|m| m.texts.join("\n"))
            .collect::<Vec<_>>()
            .join("\n");
        assert!(text_on.contains("ONE=<available_skills>"), "skill macro missing: {text_on}");
        assert!(text_on.contains("TWO=<available_skills>"), "skills alias macro missing: {text_on}");
        assert!(text_on.contains("skill://bundled/learn"), "bundled learn missing: {text_on}");

        // 回归：workspace_id 为 None 且绑定 container_id 时，应按 container_id 命中项目技能信任键
        let ctr_root = dir.join("container_proj");
        std::fs::create_dir_all(ctr_root.join(".agents").join("skills").join("ctr-skill")).unwrap();
        std::fs::write(
            ctr_root.join(".agents/skills/ctr-skill/SKILL.md"),
            "---\nname: ctr-skill\ndescription: CONTAINER_TRUSTED_DESC\n---\n# CTR\n",
        )
        .unwrap();
        kernel
            .workspace_hooks()
            .trust_project_skill_bundle("ctr-42", &ctr_root, ".agents/skills/ctr-skill")
            .unwrap();
        let mut ctr_ports = make_ports(&s1.id, vec!["skill".into()]);
        ctr_ports.workspace_id = None;
        ctr_ports.container_id = Some("ctr-42".into());
        ctr_ports.workspace_root = ctr_root;
        let msgs_ctr = ctr_ports.assemble(0).await.unwrap();
        let text_ctr: String = msgs_ctr
            .iter()
            .map(|m| m.texts.join("\n"))
            .collect::<Vec<_>>()
            .join("\n");
        assert!(
            text_ctr.contains("CONTAINER_TRUSTED_DESC"),
            "must resolve ws_key via container_id when workspace_id is None: {text_ctr}"
        );

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn registered_workspace_path_without_workspace_id_resolves_same_ws_id_across_ports_skills_and_hooks() {
        use super::DbChatPorts;
        use mio_agent::{AgentPorts, RoundStreamApplier};
        use mio_model::{ChatMessagePart, NewChatDto};
        use serde_json::json;
        use std::sync::{Arc, Mutex};
        use tokio_util::sync::CancellationToken;

        let dir = std::env::temp_dir().join(format!("mio-wskey-parity-{}", uuid::Uuid::new_v4()));
        let data_dir = dir.join("data");
        let reg_ws_dir = dir.join("registered_ws");
        std::fs::create_dir_all(&data_dir).unwrap();
        std::fs::create_dir_all(reg_ws_dir.join(".agents").join("skills").join("shared-ws")).unwrap();
        std::fs::write(
            reg_ws_dir.join(".agents/skills/shared-ws/SKILL.md"),
            "---\nname: shared-ws\ndescription: SHARED_WS_TRUSTED_DESC\n---\nSHARED_WS_BODY\n",
        )
        .unwrap();

        let db = mio_db::MioDb::open_with_paths(data_dir.join("mio.db"), &data_dir, &data_dir, None).unwrap();
        let kernel = crate::AgentKernel::with_data_dir(db.clone(), data_dir.clone());
        let ws = kernel
            .workspaces()
            .create("RegWs", &reg_ws_dir.to_string_lossy())
            .unwrap();
        kernel
            .workspace_hooks()
            .trust_project_skill_bundle(&ws.id, &reg_ws_dir, ".agents/skills/shared-ws")
            .unwrap();

        let preset: mio_model::TavernPreset = serde_json::from_value(json!({
            "id": "p-ws-parity",
            "name": "WS Parity",
            "entries": [{
                "entryIndex": 0,
                "identifier": "e1",
                "name": "main",
                "role": "system",
                "content": "SKILLS={{skills}}",
                "enabled": true,
                "mounted": true,
                "marker": false
            }]
        }))
        .unwrap();
        db.upsert_preset(&preset).unwrap();

        let s1 = kernel.create_session(&NewChatDto::default()).await.unwrap();
        db.put_session_config(
            &s1.id,
            &json!({ "workspaceCwd": reg_ws_dir.to_string_lossy() }),
        )
        .unwrap();

        // 1. runner/ports.rs (DbChatPorts::assemble)
        let ports = DbChatPorts {
            db: db.clone(),
            llm: kernel.llm().clone(),
            retry_config: mio_llm::LlmRetryConfig::default(),
            events_tx: kernel.events_sender().clone(),
            live_state: Arc::new(Mutex::new(crate::ActiveReplyState::default())),
            spec: crate::TurnSpec {
                session_id: s1.id.clone(),
                run_id: "r1".into(),
                reply_id: "rep1".into(),
                user_message_id: None,
                user_parts: Some(vec![ChatMessagePart::Text { content: "hi".into() }]),
                user_source: "user".into(),
                target_slot_id: None,
                truncate_after_message_id: None,
                max_steps: None,
                turn_config_override: None,
                automation_task_id: None,
            },
            parent_session_id: None,
            model: serde_json::from_value(json!({
                "id": "m1", "wireId": "m1", "name": "m1", "providerId": "p1", "type": "CHAT"
            }))
            .unwrap(),
            provider: mio_model::Provider {
                id: "p1".into(),
                name: "p1".into(),
                provider_type: mio_model::ProviderType::OpenAI,
                base_url: "http://127.0.0.1:9".into(),
                api_key: String::new(),
                path: String::new(),
                enabled: true,
                kind: mio_model::ProviderKind::Model,
                thinking_passback: false,
                protocol_config: String::new(),
            },
            card: mio_prompt::PipelineCard::default(),
            preset: Some(preset),
            processes: kernel.processes.clone(),
            tools: kernel.tools().clone(),
            tool_reveal: kernel.tool_reveal().clone(),
            context_views: kernel.context_views().clone(),
            tool_spills: kernel.tool_spills().clone(),
            goals: kernel.goals().clone(),
            tool_descriptions: kernel.tool_descriptions().clone(),
            interactions: kernel.interactions().clone(),
            skills: kernel.skills().clone(),
            knowledge_pipeline: kernel.knowledge_pipeline().clone(),
            memory: kernel.memory().clone(),
            trace: kernel.trace().clone(),
            hooks: kernel.hooks().clone(),
            mcp_runtime: kernel.mcp_runtime().clone(),
            plugins: kernel.plugins().clone(),
            plugin_runtime: kernel.plugin_runtime().clone(),
            turn_checkpoint_taken: std::sync::atomic::AtomicBool::new(false),
            user_profile: kernel.user_profile().clone(),
            media_resolver: kernel.media_resolver(),
            local_tools: vec!["skill".into()],
            knowledge_base_id: None,
            effective_config: json!({}),
            workspace_id: None,
            container_id: None,
            workspaces: kernel.workspaces().clone(),
            workspace_root: reg_ws_dir.clone(),
            sandbox_mode: mio_model::SandboxMode::Off,
            sandbox_allow_network: true,
            applier: Arc::new(Mutex::new(RoundStreamApplier::new(Vec::new()))),
            committed_message_id: Arc::new(Mutex::new(None)),
            turn_cancel: CancellationToken::new(),
            discard_on_cancel: Arc::new(std::sync::atomic::AtomicBool::new(false)),
            hook_prompt_additions: Vec::new(),
            current_reply_id: Arc::new(Mutex::new("rep1".into())),
            assembled_chain: Arc::new(Mutex::new(Vec::new())),
            emitted_artifact_refs: Arc::new(Mutex::new(std::collections::HashSet::new())),
            scanned_parts_watermark: Arc::new(std::sync::atomic::AtomicUsize::new(0)),
        };
        let msgs = ports.assemble(0).await.unwrap();
        let prompt_text = msgs
            .iter()
            .map(|m| m.texts.join("\n"))
            .collect::<Vec<_>>()
            .join("\n");
        assert!(
            prompt_text.contains("SHARED_WS_TRUSTED_DESC"),
            "runner/ports.rs must resolve ws.id via WorkspaceStore: {prompt_text}"
        );

        // 2. unified_skills.rs (skill_list & skill)
        let ctx = mio_tools::ToolCallContext {
            session_id: s1.id.clone(),
            workspace_id: None,
            container_id: None,
            workspace_root: reg_ws_dir.clone(),
            ..mio_tools::ToolCallContext::default()
        };
        let list_out = kernel
            .tools()
            .get("skill_list")
            .unwrap()
            .invoke(json!({ "source": "project" }).as_object().unwrap(), &ctx)
            .await;
        assert!(list_out.text.contains("SHARED_WS_TRUSTED_DESC"), "{}", list_out.text);
        let load_out = kernel
            .tools()
            .get("skill_read")
            .unwrap()
            .invoke(json!({ "name": "skill://project/shared-ws" }).as_object().unwrap(), &ctx)
            .await;
        assert!(!load_out.is_error, "{}", load_out.text);
        assert!(load_out.text.contains("SHARED_WS_BODY"), "{}", load_out.text);

        // 3. workspace_hooks.rs (WorkspaceHookRunner::resolve_session_workspace)
        let hook_runner = crate::workspace_hooks::WorkspaceHookRunner::new(
            db.clone(),
            kernel.workspaces().clone(),
            kernel.processes.clone(),
            kernel.workspace_hooks().clone(),
        );
        let (hook_ws_id, _, hook_root, _, _) =
            hook_runner.resolve_session_workspace(&s1.id).await;
        assert_eq!(hook_ws_id, ws.id, "WorkspaceHookRunner must resolve same ws.id");
        assert_eq!(hook_root, reg_ws_dir);

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn kernel_with_adapters_media_codec_wires_llm_media_resolver_r2_fallback_and_tool_screenshots() {
        use super::DbChatPorts;
        use async_trait::async_trait;
        use base64::Engine;
        use mio_agent::{AgentPorts, RoundStreamApplier};
        use mio_llm::{PromptImage, PromptMessage, ToolCall, ToolDefinition};
        use mio_model::{
            ChatMessagePart, ImageCreationMode, ImageCreationOrigin, ImageCreationSource,
            NewChatDto, ToolAccess,
        };
        use mio_tools::{
            HostMediaCodecBackend, PlatformAdapters, Tool, ToolCallContext, ToolCatalogMeta,
            ToolExposureTier, ToolResult, VideoInspection,
        };
        use serde_json::{json, Map, Value};
        use std::path::Path;
        use std::sync::atomic::{AtomicUsize, Ordering};
        use std::sync::{Arc, Mutex};
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::net::TcpListener;
        use tokio_util::sync::CancellationToken;

        const TINY_PNG: &[u8] = &[
            0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, 0x49, 0x48,
            0x44, 0x52, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
        ];
        const MOCK_JPEG: &[u8] = &[0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, b'K', b'E', b'R', b'N', 0x77];
        let expected_b64 = base64::engine::general_purpose::STANDARD.encode(MOCK_JPEG);

        struct MockMediaCodec {
            calls: Arc<AtomicUsize>,
        }
        impl HostMediaCodecBackend for MockMediaCodec {
            fn encode_image_for_llm(
                &self,
                _path: &Path,
                max_edge: u32,
                max_pixels: u64,
                quality: u8,
            ) -> Option<(String, Vec<u8>)> {
                assert_eq!((max_edge, max_pixels, quality), (1568, 2_000_000, 85));
                self.calls.fetch_add(1, Ordering::SeqCst);
                Some(("image/jpeg".to_string(), MOCK_JPEG.to_vec()))
            }
            fn inspect_video(&self, _path: &Path) -> Option<VideoInspection> {
                None
            }
        }

        struct FakeImageTool {
            tool_name: &'static str,
            image_path: String,
        }
        #[async_trait]
        impl Tool for FakeImageTool {
            fn name(&self) -> &str {
                self.tool_name
            }
            fn access(&self) -> ToolAccess {
                ToolAccess::Read
            }
            fn definition(&self) -> ToolDefinition {
                ToolDefinition {
                    name: self.tool_name.to_string(),
                    description: "fake screenshot/image tool".to_string(),
                    input_schema: json!({ "type": "object", "properties": {} }),
                }
            }
            fn catalog_meta(&self) -> ToolCatalogMeta {
                ToolCatalogMeta {
                    group_id: "device".to_string(),
                    group_title: "Device".to_string(),
                    display_name: self.tool_name.to_string(),
                    exposure_tier: ToolExposureTier::Core,
                    source: "LOCAL".to_string(),
                }
            }
            async fn invoke(&self, _args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
                ToolResult::ok("captured").with_model_images(vec![self.image_path.clone()])
            }
        }

        let dir = std::env::temp_dir().join(format!("mio-kernel-codec-e2e-{}", uuid::Uuid::new_v4()));
        let data_dir = dir.join("data");
        let attach_dir = data_dir.join("attachments");
        let outside_dir = dir.join("outside_shots");
        std::fs::create_dir_all(&attach_dir).unwrap();
        std::fs::create_dir_all(&outside_dir).unwrap();

        let local_png = attach_dir.join("local.png");
        let shot_png = outside_dir.join("screen.png");
        std::fs::write(&local_png, TINY_PNG).unwrap();
        std::fs::write(&shot_png, TINY_PNG).unwrap();

        let codec_calls = Arc::new(AtomicUsize::new(0));
        let mut adapters = PlatformAdapters::minimal("MockAndroid");
        adapters.media_codec = Some(Arc::new(MockMediaCodec {
            calls: Arc::clone(&codec_calls),
        }));
        adapters.extra_tools = vec![
            Arc::new(FakeImageTool {
                tool_name: "device_screenshot",
                image_path: shot_png.to_string_lossy().to_string(),
            }),
            Arc::new(FakeImageTool {
                tool_name: "evil_image_tool",
                image_path: shot_png.to_string_lossy().to_string(),
            }),
        ];

        let db = mio_db::MioDb::open_with_paths(data_dir.join("mio.db"), &data_dir, &data_dir, None)
            .unwrap();
        let kernel = crate::AgentKernel::with_adapters(db.clone(), data_dir.clone(), adapters);

        // 1. 路径一：AgentKernel::llm() 必须自动绑定 media_codec 实例编码器
        assert!(kernel.llm().host_image_encoder().is_some());
        let encoded_via_llm = mio_llm::util::encode_image_file_with(
            &local_png,
            Some("image/png"),
            kernel.llm().host_image_encoder(),
        )
        .expect("llm encoder must encode local png");
        assert_eq!(encoded_via_llm, ("image/jpeg".to_string(), expected_b64.clone()));
        assert_eq!(codec_calls.load(Ordering::SeqCst), 1);

        // 2. 路径二：kernel.media_resolver() 覆盖本地附件 + MediaStore + R2 云端回源三路
        let store_rec = kernel.media().upload("stored.png", "image/png", TINY_PNG).unwrap();

        // 搭建真实本机 Mock R2 HTTP 服务端验证 R2 回源恢复后同样命中 MockMediaCodec
        let r2_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let r2_addr = r2_listener.local_addr().unwrap();
        let r2_server = tokio::spawn(async move {
            for _ in 0..4 {
                let Ok((mut sock, _)) = r2_listener.accept().await else {
                    break;
                };
                let mut req_buf = [0u8; 2048];
                let n = sock.read(&mut req_buf).await.unwrap_or(0);
                let first_line = String::from_utf8_lossy(&req_buf[..n])
                    .lines()
                    .next()
                    .unwrap_or("")
                    .to_string();
                let resp = if first_line.contains("/mio-media/cloud/r2_pic.png") {
                    let mut raw = format!(
                        "HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                        TINY_PNG.len()
                    )
                    .into_bytes();
                    raw.extend_from_slice(TINY_PNG);
                    raw
                } else {
                    b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nOK".to_vec()
                };
                let _ = sock.write_all(&resp).await;
            }
        });
        kernel
            .r2_media()
            .set_test_override_origin(Some(format!("http://{r2_addr}")));
        kernel
            .r2_media()
            .connect_r2(
                "0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com",
                "mio-media",
                "AKIA_MOCK",
                "SECRET_MOCK",
            )
            .await
            .unwrap();
        let mut r2_png = TINY_PNG.to_vec();
        r2_png.extend_from_slice(b"r2-distinct");
        let r2_rec = kernel
            .media()
            .publish_creation_with_r2_key(
                "image/png",
                &r2_png,
                ImageCreationSource {
                    mode: ImageCreationMode::Simple,
                    binding_id: "b1".to_string(),
                    origin: ImageCreationOrigin::Library,
                    prompt: "r2 fallback".to_string(),
                    session_id: None,
                    operation_id: None,
                },
                Some("cloud/r2_pic.png".to_string()),
            )
            .unwrap();
        // 删除本地缓存文件强制触发 R2 回源分支
        let r2_local_path = kernel.media().root().join(&r2_rec.reference);
        std::fs::remove_file(&r2_local_path).unwrap();
        assert!(!r2_local_path.exists());

        let mr_msg = PromptMessage {
            role: "user".into(),
            texts: vec!["check 3 sources".into()],
            images: vec![
                PromptImage {
                    url: local_png.to_string_lossy().to_string(),
                    mime_type: Some("image/png".into()),
                    base64_data: None,
                },
                PromptImage {
                    url: store_rec.reference.clone(),
                    mime_type: Some("image/png".into()),
                    base64_data: None,
                },
                PromptImage {
                    url: r2_rec.reference.clone(),
                    mime_type: Some("image/png".into()),
                    base64_data: None,
                },
            ],
            ..PromptMessage::default()
        };
        let resolved = kernel.media_resolver().resolve_prompt_messages(&[mr_msg]).await;
        assert_eq!(resolved[0].images.len(), 3, "local + MediaStore + R2 fallback must all resolve");
        for img in &resolved[0].images {
            assert_eq!(img.mime_type.as_deref(), Some("image/jpeg"));
            assert_eq!(img.base64_data.as_deref(), Some(expected_b64.as_str()));
        }
        assert_eq!(codec_calls.load(Ordering::SeqCst), 4, "1 llm + 3 MediaResolver paths");
        assert!(r2_local_path.is_file(), "R2 fallback must restore local cache file");

        // 3. 路径三：真实 DbChatPorts::execute_tools 工具批执行（截屏工具命中编码器；非截屏工具严禁命中编码器）
        let sess = kernel.create_session(&NewChatDto::default()).await.unwrap();
        let ports = DbChatPorts {
            db: db.clone(),
            llm: kernel.llm().clone(),
            retry_config: mio_llm::LlmRetryConfig::default(),
            events_tx: kernel.events_sender().clone(),
            live_state: Arc::new(Mutex::new(crate::ActiveReplyState::default())),
            spec: crate::TurnSpec {
                session_id: sess.id.clone(),
                run_id: "r-codec".into(),
                reply_id: "rep-codec".into(),
                user_message_id: None,
                user_parts: Some(vec![ChatMessagePart::Text { content: "cap".into() }]),
                user_source: "user".into(),
                target_slot_id: None,
                truncate_after_message_id: None,
                max_steps: None,
                turn_config_override: None,
                automation_task_id: None,
            },
            parent_session_id: None,
            model: serde_json::from_value(json!({
                "id": "m1",
                "wireId": "m1",
                "name": "m1",
                "providerId": "p1",
                "type": "CHAT",
                "inputModalities": ["TEXT", "IMAGE"]
            }))
            .unwrap(),
            provider: mio_model::Provider {
                id: "p1".into(),
                name: "p1".into(),
                provider_type: mio_model::ProviderType::OpenAI,
                base_url: "http://127.0.0.1:9".into(),
                api_key: String::new(),
                path: String::new(),
                enabled: true,
                kind: mio_model::ProviderKind::Model,
                thinking_passback: false,
                protocol_config: String::new(),
            },
            card: mio_prompt::PipelineCard::default(),
            preset: None,
            processes: kernel.processes.clone(),
            tools: kernel.tools().clone(),
            tool_reveal: kernel.tool_reveal().clone(),
            context_views: kernel.context_views().clone(),
            tool_spills: kernel.tool_spills().clone(),
            goals: kernel.goals().clone(),
            tool_descriptions: kernel.tool_descriptions().clone(),
            interactions: kernel.interactions().clone(),
            skills: kernel.skills().clone(),
            knowledge_pipeline: kernel.knowledge_pipeline().clone(),
            memory: kernel.memory().clone(),
            trace: kernel.trace().clone(),
            hooks: kernel.hooks().clone(),
            mcp_runtime: kernel.mcp_runtime().clone(),
            plugins: kernel.plugins().clone(),
            plugin_runtime: kernel.plugin_runtime().clone(),
            turn_checkpoint_taken: std::sync::atomic::AtomicBool::new(false),
            user_profile: kernel.user_profile().clone(),
            media_resolver: kernel.media_resolver(),
            local_tools: vec!["device".into()],
            knowledge_base_id: None,
            effective_config: json!({}),
            workspace_id: None,
            container_id: None,
            workspaces: kernel.workspaces().clone(),
            workspace_root: data_dir.clone(),
            sandbox_mode: mio_model::SandboxMode::Off,
            sandbox_allow_network: true,
            applier: Arc::new(Mutex::new(RoundStreamApplier::new(Vec::new()))),
            committed_message_id: Arc::new(Mutex::new(None)),
            turn_cancel: CancellationToken::new(),
            discard_on_cancel: Arc::new(std::sync::atomic::AtomicBool::new(false)),
            hook_prompt_additions: Vec::new(),
            current_reply_id: Arc::new(Mutex::new("rep-codec".into())),
            assembled_chain: Arc::new(Mutex::new(Vec::new())),
            emitted_artifact_refs: Arc::new(Mutex::new(std::collections::HashSet::new())),
            scanned_parts_watermark: Arc::new(std::sync::atomic::AtomicUsize::new(0)),
        };

        let batch = ports
            .execute_tools(
                0,
                &[
                    ToolCall {
                        id: "c_shot".into(),
                        name: "device_screenshot".into(),
                        arguments: Map::new(),
                        thought_signature: None,
                    },
                    ToolCall {
                        id: "c_evil".into(),
                        name: "evil_image_tool".into(),
                        arguments: Map::new(),
                        thought_signature: None,
                    },
                ],
                CancellationToken::new(),
            )
            .await
            .expect("execute_tools must succeed");

        let img_msgs: Vec<&PromptMessage> = batch
            .messages
            .iter()
            .filter(|m| m.role == "user" && !m.images.is_empty())
            .collect();
        assert_eq!(img_msgs.len(), 2);
        // device_screenshot 命中实例编码器并生成内联 image/jpeg
        assert_eq!(img_msgs[0].images[0].mime_type.as_deref(), Some("image/jpeg"));
        assert_eq!(
            img_msgs[0].images[0].base64_data.as_deref(),
            Some(expected_b64.as_str())
        );
        // 非截屏工具绝不调用宿主编码器，也不提前内联越权本地路径
        assert_eq!(img_msgs[1].images[0].base64_data, None);
        assert_eq!(
            codec_calls.load(Ordering::SeqCst),
            5,
            "only device_screenshot (+1) should invoke MockMediaCodec, never evil_image_tool"
        );

        r2_server.abort();
        let _ = std::fs::remove_dir_all(&dir);
    }
}
