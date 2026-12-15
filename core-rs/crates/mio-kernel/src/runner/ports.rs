//! `AgentPorts` 适配器实现：回合目标解析、提示词组装、工具批执行、插话落盘与终态定稿。

use super::flow_probes::{emit_context_source_probes, ContextProbeInput};
use super::target::{latest_user_query, read_project_instructions};
use super::{encode_stats_json, now_epoch_ms, ActiveReplyState, TurnSpec};
use crate::context_view_tools::{ContextViewStore, ToolOutputSpillStore};
use crate::job_goal_tools::GoalStore;
use crate::knowledge_ops::KnowledgePipeline;
use crate::mcp_runtime::McpRuntimeManager;
use crate::node_stores::UserProfileStore;
use async_trait::async_trait;
use mio_agent::{
    AgentHookBus, AgentLoopError, AgentPorts, AgentRunResult, AgentStepResult, HookEvent,
    HookVerdict, PendingInput, RoundStreamApplier, ToolBatchOutput, ToolOutcome,
};
use mio_db::MioDb;
use mio_knowledge::MemoryStore;
use mio_llm::{LlmClient, LlmRetryConfig, PromptMessage, ToolCall};
use mio_model::{
    classify_tool_port, classify_tool_sub_target, flow_modules, flow_phase, flow_ports,
    invalidate_scopes, ChatMessagePart, ModelInfo, Provider, ServerEvent, TavernPreset,
};
use mio_prompt::{PipelineCard, PipelineConfig, PromptBuilder};
use mio_session::{FlowMeta, SessionTraceStore};
use mio_tools::{
    InteractionHub, SkillStore, ToolCallContext, ToolDescriptionStore, ToolRegistry,
    ToolRevealRegistry,
};
use serde_json::json;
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
    pub local_tools: Vec<String>,
    pub knowledge_base_id: Option<String>,
    #[allow(dead_code)]
    pub effective_config: serde_json::Value,
    pub workspace_id: Option<String>,
    pub workenv_id: Option<String>,
    pub workspace_root: PathBuf,
    pub sandbox_mode: mio_model::SandboxMode,
    pub sandbox_allow_network: bool,
    pub native_shell_allowed: bool,
    pub applier: Arc<Mutex<RoundStreamApplier>>,
    pub committed_message_id: Arc<Mutex<Option<String>>>,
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
                cancel: CancellationToken::new(),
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
                tracing::warn!(session_id = %self.spec.session_id, error = %err, "自动上下文压缩跳过/失败，按原历史继续");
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
        let skill_catalog = self.skills.prompt_catalog();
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

        let profile = self.user_profile.get();
        let active_tools = self.active_tool_definitions();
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
            max_context: if self.model.context_tokens > 0 {
                self.model.context_tokens
            } else {
                128_000
            },
            max_response: self.model.max_output_tokens.unwrap_or(4096),
            tool_names: active_tool_names,
            extra_macros,
            ..PipelineConfig::default()
        };
        let built = PromptBuilder::build(&self.card, self.preset.as_ref(), &history_lines, &cfg);
        let prompt_msgs = built.to_prompt_messages();
        assemble_flow.finish_ok(
            Some("上下文组装完成"),
            None,
            Some(prompt_msgs.len() as i64),
        );
        Ok(prompt_msgs)
    }

    fn prefix_revision(&self) -> Option<u64> {
        Some(self.context_views.get(&self.spec.session_id).revision.max(1))
    }

    async fn request(
        &self,
        step: u32,
        messages: &[PromptMessage],
        cancel: CancellationToken,
    ) -> Result<AgentStepResult, AgentLoopError> {
        self.run_llm_request(step, messages, cancel).await
    }

    async fn execute_tools(
        &self,
        step: u32,
        calls: &[ToolCall],
        cancel: CancellationToken,
    ) -> Result<ToolBatchOutput, AgentLoopError> {
        self.push_live_phase("TOOL_EXECUTING", None);
        let batch_flow = self.trace.flow.begin_meta(
            flow_modules::LLM,
            flow_modules::TOOLS,
            if calls.len() == 1 {
                format!("调度工具 · {}", calls[0].name)
            } else {
                format!("调度 {} 个工具", calls.len())
            },
            FlowMeta {
                session_id: Some(&self.spec.session_id),
                parent_session_id: self.parent_session_id.as_deref(),
                run_id: Some(&self.spec.run_id),
                from_port: Some(flow_ports::LLM_TOOL_CALL),
                to_port: Some(flow_ports::TOOLS_DISPATCH),
                sub_target: calls.first().map(|c| c.name.as_str()),
                count: Some(calls.len() as i64),
                ..FlowMeta::default()
            },
        );
        let mut outcomes = Vec::with_capacity(calls.len());
        let mut messages = Vec::with_capacity(calls.len());
        let mut total_result_bytes: i64 = 0;

        for call in calls {
            if cancel.is_cancelled() {
                return Err(AgentLoopError::Cancelled);
            }
            let tool_started_ms = now_epoch_ms();
            let args_preview = summarize_tool_args(&call.arguments, 320);
            self.trace.record_event_async(
                self.spec.session_id.clone(),
                "tool/call",
                json!({
                    "runId": self.spec.run_id,
                    "step": step,
                    "callId": call.id,
                    "name": call.name,
                    "args": args_preview,
                }),
            );
            let verdict = self
                .hooks
                .dispatch_intercept(HookEvent::ToolBefore {
                    session_id: self.spec.session_id.clone(),
                    run_id: self.spec.run_id.clone(),
                    call_id: call.id.clone(),
                    tool_name: call.name.clone(),
                    arguments: serde_json::Value::Object(call.arguments.clone()),
                })
                .await;

            let mut tool_result = if let HookVerdict::Block(reason) = verdict {
                mio_tools::ToolResult::err(format!("插件钩子已拦截工具调用：{reason}"))
            } else {
                let effective_args = match verdict {
                    HookVerdict::Modify(serde_json::Value::Object(m)) => m,
                    _ => call.arguments.clone(),
                };
                if call.name == "workenv_shell"
                    && !self.sandbox_mode.is_strict()
                    && !self.native_shell_allowed
                {
                    mio_tools::ToolResult::err(
                        "当前绑定的工作环境已禁用宿主机原生 Shell（nativeShell=false）。",
                    )
                } else {
                    match self.tools.get(&call.name) {
                        None => {
                            self.invoke_external_tool(&call.name, &effective_args, cancel.clone())
                                .await
                        }
                        Some(tool) => {
                        let display = tool.approval_display(&effective_args);
                        let remember = tool.remember_pattern(&effective_args);
                        let tool_port = classify_tool_port(&call.name);
                        let mut guard_flow = self.trace.flow.begin_meta(
                            flow_modules::TOOLS,
                            flow_modules::GUARD,
                            format!("权限校验 · {}", call.name),
                            FlowMeta {
                                session_id: Some(&self.spec.session_id),
                                parent_session_id: self.parent_session_id.as_deref(),
                                run_id: Some(&self.spec.run_id),
                                from_port: Some(&tool_port),
                                to_port: Some(flow_ports::GUARD_APPROVAL),
                                sub_target: Some("approval"),
                                ..FlowMeta::default()
                            },
                        );
                        if !matches!(tool.access(), mio_model::ToolAccess::Read) {
                            guard_flow.mark_waiting(&format!("等待权限裁决 · {}", call.name), None);
                        }
                        match self
                            .interactions
                            .check_and_approve(
                                &self.spec.session_id,
                                &call.name,
                                tool.access(),
                                display,
                                remember,
                                cancel.clone(),
                            )
                            .await
                        {
                            Err(denied) => {
                                guard_flow.finish_deny(Some(&format!("拒绝 · {}", call.name)), &denied);
                                mio_tools::ToolResult::err(denied)
                            }
                            Ok(()) => {
                                guard_flow.finish_ok(Some(&format!("放行 · {}", call.name)), None, None);
                                let sub_target = classify_tool_sub_target(&call.name);
                                let target_mod = match sub_target.as_str() {
                                    "memory" => flow_modules::MEMORY,
                                    "knowledge" => flow_modules::KNOWLEDGE,
                                    "subagent" => flow_modules::SUBAGENT,
                                    _ => flow_modules::RUNTIME,
                                };
                                let exec_flow = self.trace.flow.begin_meta(
                                    flow_modules::TOOLS,
                                    target_mod,
                                    format!("执行 {}", call.name),
                                    FlowMeta {
                                        session_id: Some(&self.spec.session_id),
                                        parent_session_id: self.parent_session_id.as_deref(),
                                        run_id: Some(&self.spec.run_id),
                                        from_port: Some(flow_ports::TOOLS_EXEC),
                                        to_port: Some(&tool_port),
                                        sub_target: Some(&sub_target),
                                        ..FlowMeta::default()
                                    },
                                );
                                let ctx = ToolCallContext {
                                    session_id: self.spec.session_id.clone(),
                                    call_id: call.id.clone(),
                                    workspace_root: self.workspace_root.clone(),
                                    workspace_id: self.workspace_id.clone(),
                                    workenv_id: self.workenv_id.clone(),
                                    sandbox_mode: self.sandbox_mode,
                                    sandbox_allow_network: self.sandbox_allow_network,
                                    cancel: cancel.clone(),
                                    knowledge_base_id: self.knowledge_base_id.clone(),
                                };
                                self.maybe_capture_turn_checkpoint(step, &call.name).await;
                                let res = tool.invoke(&effective_args, &ctx).await;
                                if res.is_error {
                                    exec_flow.finish_err(
                                        Some(&format!("{} 异常", call.name)),
                                        &res.text,
                                    );
                                } else {
                                    exec_flow.finish_ok(
                                        Some(&format!("{} 完成", call.name)),
                                        Some(res.text.len() as i64),
                                        None,
                                    );
                                }
                                res
                            }
                        }
                    }
                }
                }
            };

            if !tool_result.is_error && call.name != "read_tool_output" {
                if let Some((_spill_id, notice)) =
                    self.tool_spills
                        .maybe_spill(&self.spec.session_id, &call.name, &tool_result.text)
                {
                    tool_result.text = notice;
                    self.tool_reveal
                        .reveal(&self.spec.session_id, &["read_tool_output".to_string()]);
                }
            }

            let tool_dur_ms = (now_epoch_ms() - tool_started_ms).max(0);
            total_result_bytes += tool_result.text.len() as i64;
            let result_preview = truncate_event_preview(&tool_result.text, 320);
            self.trace.record_event_async(
                self.spec.session_id.clone(),
                "tool/result",
                json!({
                    "runId": self.spec.run_id,
                    "step": step,
                    "callId": call.id,
                    "name": call.name,
                    "isError": tool_result.is_error,
                    "durationMs": tool_dur_ms,
                    "resultChars": tool_result.text.len(),
                    "preview": result_preview,
                }),
            );

            self.hooks
                .emit(HookEvent::ToolAfter {
                    session_id: self.spec.session_id.clone(),
                    run_id: self.spec.run_id.clone(),
                    call_id: call.id.clone(),
                    tool_name: call.name.clone(),
                    is_error: tool_result.is_error,
                    output_preview: tool_result.text.chars().take(240).collect(),
                })
                .await;

            let mut patches = Vec::new();
            {
                let mut guard = self.applier.lock().expect("applier lock poisoned");
                guard.record_tool_duration(tool_dur_ms);
                if let Some(p) = guard.apply_tool_result(&call.id, &call.name, &tool_result.text) {
                    patches.push(p);
                }
                for (path, description) in &tool_result.deliverables {
                    patches.push(guard.append_part(ChatMessagePart::Deliverable {
                        path: path.clone(),
                        description: description.clone(),
                    }));
                }
            }
            if !patches.is_empty() {
                self.emit_patches(patches);
            }

            self.emit_tool_mutation_invalidate(&call.name, tool_result.is_error);
            outcomes.push(ToolOutcome {
                call_id: call.id.clone(),
                tool_name: call.name.clone(),
                text: tool_result.text.clone(),
                is_error: tool_result.is_error,
            });
            messages.push(PromptMessage::tool_result(
                call.id.clone(),
                call.name.clone(),
                tool_result.text,
            ));
        }

        batch_flow.finish_ok(
            Some("工具批执行完成"),
            Some(total_result_bytes),
            Some(calls.len() as i64),
        );
        self.trace.flow.emit_meta(
            flow_modules::TOOLS,
            flow_modules::PROMPT,
            format!("回灌 {} 项工具结果", calls.len()),
            flow_phase::OK,
            FlowMeta {
                session_id: Some(&self.spec.session_id),
                parent_session_id: self.parent_session_id.as_deref(),
                run_id: Some(&self.spec.run_id),
                from_port: Some(flow_ports::TOOLS_RESULT),
                to_port: Some(flow_ports::BUS_TOOL_RESULT),
                sub_target: Some("context.tool_result"),
                bytes: Some(total_result_bytes),
                count: Some(calls.len() as i64),
                duration_ms: Some(0),
                detail: None,
            },
        );
        self.push_live_phase("AWAITING_ROUND", None);

        Ok(ToolBatchOutput { outcomes, messages })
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
            let (usage, stats) = guard.current_stats(now);
            let last_usage = guard.last_wire_usage();
            let seg_parts = guard.take_segment_parts();
            (
                seg_parts,
                guard.started_at_ms(),
                encode_stats_json(usage, last_usage, stats),
            )
        };
        let finished_at = Some(now_epoch_ms());
        let seg_id = Uuid::new_v4().to_string();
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
        if let Ok(mut live) = self.live_state.lock() {
            live.parts.clear();
            live.rev += 1;
        }
        let _ = self.events_tx.send(ServerEvent::Invalidate {
            scope: invalidate_scopes::MESSAGES.to_string(),
            id: Some(self.spec.session_id.clone()),
            reply_id: Some(seg_id),
            message: Some(saved),
            versions: Some(versions),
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
        if self.model.context_tokens <= 0 || messages.len() <= 6 {
            return Ok(None);
        }
        let trigger_pct = self
            .effective_config
            .get("compressTriggerPercent")
            .and_then(|v| v.as_i64())
            .unwrap_or(75)
            .clamp(30, 95) as usize;
        let est_tokens: usize = messages
            .iter()
            .map(|m| m.texts.iter().map(|t| t.len() / 3 + 4).sum::<usize>())
            .sum();
        let budget_limit = (self.model.context_tokens as usize).saturating_mul(trigger_pct) / 100;
        if est_tokens < budget_limit {
            return Ok(None);
        }
        let keep_tail = 4usize;
        let prune_end = messages.len().saturating_sub(keep_tail);
        let mut next = messages.to_vec();
        let mut changed = false;
        for msg in &mut next[..prune_end] {
            if msg.role == "tool" {
                for t in &mut msg.texts {
                    if t.chars().count() > 2_000 {
                        let head: String = t.chars().take(320).collect();
                        *t = format!("{head}\n...[步间上下文瘦身：原工具输出已裁剪]");
                        changed = true;
                    }
                }
            }
        }
        Ok(changed.then_some(next))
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
        let rid = self.spec.reply_id.clone();
        let mid = self.model.id.clone();
        let slot = self.spec.target_slot_id.clone();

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
            reply_id: Some(self.spec.reply_id.clone()),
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

fn redact_sensitive_json(val: &serde_json::Value) -> serde_json::Value {
    match val {
        serde_json::Value::Object(map) => {
            let mut out = serde_json::Map::with_capacity(map.len());
            for (k, v) in map {
                let kl = k.to_ascii_lowercase();
                let is_secret = kl.contains("apikey")
                    || kl.contains("api_key")
                    || kl.contains("token")
                    || kl.contains("secret")
                    || kl.contains("password")
                    || kl.contains("cookie")
                    || kl.contains("authorization");
                if is_secret {
                    out.insert(k.clone(), serde_json::Value::String("***".into()));
                } else {
                    out.insert(k.clone(), redact_sensitive_json(v));
                }
            }
            serde_json::Value::Object(out)
        }
        serde_json::Value::Array(arr) => {
            serde_json::Value::Array(arr.iter().map(redact_sensitive_json).collect())
        }
        other => other.clone(),
    }
}

fn summarize_tool_args(args: &serde_json::Map<String, serde_json::Value>, max_chars: usize) -> String {
    let sanitized = redact_sensitive_json(&serde_json::Value::Object(args.clone())).to_string();
    truncate_event_preview(&sanitized, max_chars)
}

fn truncate_event_preview(raw: &str, max_chars: usize) -> String {
    let mut out: String = raw.chars().take(max_chars).collect();
    if raw.chars().count() > max_chars {
        out.push_str("...");
    }
    out
}
