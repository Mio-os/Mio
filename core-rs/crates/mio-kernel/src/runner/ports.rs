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
    pub workenv_id: Option<String>,
    pub workspace_root: PathBuf,
    pub sandbox_mode: mio_model::SandboxMode,
    pub sandbox_allow_network: bool,
    pub applier: Arc<Mutex<RoundStreamApplier>>,
    pub committed_message_id: Arc<Mutex<Option<String>>>,
    pub turn_cancel: CancellationToken,
    pub hook_prompt_additions: Vec<String>,
    pub current_reply_id: Arc<Mutex<String>>,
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

        let mut filtered = Vec::with_capacity(timeline.messages.len());
        for msg in &timeline.messages {
            if let Some(target_slot) = &self.spec.target_slot_id {
                if msg.slot_id.as_deref() == Some(target_slot.as_str()) {
                    // 重新生成某条历史助手消息时，上下文必须停在该槽位之前，严禁把后续回合泄露进本轮提示词
                    break;
                }
            }
            filtered.push(msg.clone());
            if let Some(cutoff) = &self.spec.truncate_after_message_id {
                if msg.id == *cutoff {
                    break;
                }
            }
        }

        let projected = self.context_views.project(&self.spec.session_id, &filtered);
        let history_lines =
            PromptBuilder::history_from_timeline(&projected, self.provider.thinking_passback);
        let mut extra_macros = BTreeMap::new();
        let mut memory_bytes: i64 = 0;
        let mut memory_count: i64 = 0;
        let mem_ws = self.workspace_id.clone();
        if let Ok(mem_macros) = self
            .memory
            .run_blocking(move |m| Ok(m.build_prompt_macros(mem_ws.as_deref())))
            .await
        {
            for (k, v) in mem_macros {
                if !v.is_empty() {
                    memory_bytes += v.len() as i64;
                    memory_count += 1;
                    extra_macros.insert(k, v);
                }
            }
        }
        let (active_tools, visibility_plan) = self.resolve_active_tools_and_plan();
        let skill_catalog = crate::unified_skills::build_prompt_available_skills_catalog(
            &self.skills,
            &self.plugins,
            &self.mcp_runtime,
            &visibility_plan.deferred,
        );
        let skill_catalog_bytes = skill_catalog.len() as i64;
        if !skill_catalog.is_empty() {
            extra_macros.insert("skill".to_string(), skill_catalog);
        }
        extra_macros.insert(
            "executionEnvironment".to_string(),
            format!(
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
            ),
        );
        if let Some(proj) = read_project_instructions(&self.workspace_root) {
            extra_macros.insert("project_instructions".to_string(), proj);
        }
        if step == 0 && preset_uses_knowledge_retrieval(&self.card, self.preset.as_ref()) {
            if let Some(kb_id) = self.knowledge_base_id.as_deref().filter(|s| !s.trim().is_empty()) {
                if let Some(query) = latest_user_query(&filtered) {
                    if let Ok(res) = self.knowledge_pipeline.search_base(kb_id, &query).await {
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
            let mut guard = self.applier.lock().expect("applier lock poisoned");
            if guard.parts().is_empty() {
                return Ok(());
            }
            let now = now_epoch_ms();
            let seg_started_at = guard.started_at_ms();
            let (usage, stats) = guard.current_stats(now);
            let last_usage = guard.last_wire_usage();
            let seg_parts = guard.take_segment_parts();
            (
                seg_parts,
                seg_started_at,
                encode_stats_json(usage, last_usage, stats),
            )
        };
        let finished_at = Some(now_epoch_ms());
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
                &self.active_tool_definitions(),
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
            let mut copy = RoundStreamApplier::new(guard.parts().to_vec());
            let _ = copy.apply(mio_llm::ChatStreamEvent::done());
            (
                copy.into_parts(),
                guard.started_at_ms(),
                encode_stats_json(usage, last_usage, stats),
            )
        };
        let finished_at = Some(now_epoch_ms());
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
    if card.description.contains(NEEDLE)
        || card.personality.contains(NEEDLE)
        || card.scenario.contains(NEEDLE)
    {
        return true;
    }
    if let Some(p) = preset {
        return p
            .entries
            .iter()
            .any(|e| e.enabled && !e.marker && e.content.contains(NEEDLE));
    }
    false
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
}
