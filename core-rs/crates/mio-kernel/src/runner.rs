use crate::memory_extractor::MemoryAutoExtractor;
use async_trait::async_trait;
use mio_agent::{
    AgentHookBus, AgentLoop, AgentLoopError, AgentPorts, AgentRunResult, AgentSessionInfo,
    AgentStepResult, HookEvent, HookVerdict, PendingInput, RoundStreamApplier, SessionInbox,
    ToolBatchOutput, ToolOutcome,
};
use mio_db::MioDb;
use mio_knowledge::MemoryStore;
use mio_llm::{ChatStreamRequest, LlmClient, LlmRetryConfig, PromptMessage, ToolCall};
use mio_model::{
    classify_tool_sub_target, flow_modules, flow_phase, invalidate_scopes, message_source,
    ChatMessagePart, GenerationStats, LiveViewDto, ModelInfo, ModelType, NetworkLogEntry,
    PartPatch, Provider, RetryDto, ServerEvent, TavernPreset, WireTokenUsage, BUILTIN_PRESET_ID,
};
use mio_prompt::{PipelineCard, PipelineConfig, PromptBuilder};
use mio_session::{FlowGuard, SessionTraceStore};
use mio_tools::{
    InteractionHub, SkillStore, ToolCallContext, ToolDescriptionStore, ToolRegistry, WorkspaceStore,
};
use serde_json::json;
use std::collections::BTreeMap;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};
use tokio::sync::{broadcast, mpsc};
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

/// 在飞回复实时缓存（供 `SessionSnapshotDto` 中途接入与断线重连 0ms 对账）。
#[derive(Debug, Default, Clone)]
pub struct ActiveReplyState {
    pub running: bool,
    pub live: Option<LiveViewDto>,
    pub reply_id: Option<String>,
    pub parts: Vec<ChatMessagePart>,
    pub rev: i64,
}

/// 单次聊天回合执行规格。
#[derive(Debug, Clone)]
pub struct TurnSpec {
    pub session_id: String,
    pub run_id: String,
    pub reply_id: String,
    pub user_parts: Option<Vec<ChatMessagePart>>,
    pub user_source: String,
    /// 重新生成时指向目标回复槽位 ID（同槽新增版本并切换选中）。
    pub target_slot_id: Option<String>,
    /// 若重新生成指定了截止用户消息 ID，则构建上下文时截断至该消息。
    pub truncate_after_message_id: Option<String>,
}

/// 单个回合执行完后的收口结果。
#[derive(Debug, Clone)]
pub struct TurnOutcome {
    pub state: &'static str,
    pub result_message_id: Option<String>,
    pub failure_code: Option<String>,
}

/// 负责一次完整聊天回合的执行器：拼装上下文 → `AgentLoop` → `LlmClient` 流式拉取 →
/// 实时 `PartPatch` SSE 广播 → 终态/取消非中断落盘 → 0ms `Invalidate` 原位升格。
pub struct ChatTurnRunner {
    pub db: MioDb,
    pub llm: LlmClient,
    pub retry_config: LlmRetryConfig,
    pub events_tx: broadcast::Sender<ServerEvent>,
    pub live_state: Arc<Mutex<ActiveReplyState>>,
    pub inbox: SessionInbox,
    pub tools: Arc<ToolRegistry>,
    pub tool_descriptions: ToolDescriptionStore,
    pub interactions: Arc<InteractionHub>,
    pub workspaces: Arc<WorkspaceStore>,
    pub skills: Arc<SkillStore>,
    pub memory: MemoryStore,
    pub memory_extractor: MemoryAutoExtractor,
    pub trace: SessionTraceStore,
    pub hooks: AgentHookBus,
}

impl ChatTurnRunner {
    pub async fn execute(&self, spec: TurnSpec, cancel: CancellationToken) -> TurnOutcome {
        let session_id = spec.session_id.clone();
        let run_id = spec.run_id.clone();
        let reply_id = spec.reply_id.clone();
        let turn_started_ms = now_epoch_ms();

        let entry_from = if spec.user_source == message_source::EXTERNAL {
            flow_modules::SUBAGENT
        } else {
            flow_modules::CLIENT
        };
        self.trace.flow.emit_instant(
            entry_from,
            flow_modules::INBOX,
            if entry_from == flow_modules::SUBAGENT {
                "后台唤醒入队"
            } else {
                "收到用户消息"
            },
            flow_phase::OK,
            Some(&session_id),
            Some(&run_id),
            Some(if spec.user_source.is_empty() {
                message_source::USER
            } else {
                spec.user_source.as_str()
            }),
            None,
            None,
            Some(0),
            None,
        );

        self.hooks
            .emit(HookEvent::TurnBefore {
                session_id: session_id.clone(),
                run_id: run_id.clone(),
            })
            .await;

        self.set_live_phase(
            &session_id,
            true,
            Some(LiveViewDto {
                reply_id: Some(reply_id.clone()),
                phase: "ASSEMBLING".to_string(),
                flow_node: None,
                retry: None,
                run_id: Some(run_id.clone()),
                output: None,
                awaiting_confirmation: false,
                activity: None,
            }),
            Some(reply_id.clone()),
        );

        // 1. 若带新用户输入，先落盘用户消息并广播 messages invalidate
        if let Some(parts) = &spec.user_parts {
            let store_flow = self.trace.flow.begin(
                flow_modules::INBOX,
                flow_modules::STORAGE,
                "用户消息落库",
                Some(&session_id),
                Some(&run_id),
                Some("mio.db"),
            );
            let db = self.db.clone();
            let sid = session_id.clone();
            let msg_id = Uuid::new_v4().to_string();
            let parts_cloned = parts.clone();
            let src = if spec.user_source.is_empty() {
                message_source::USER.to_string()
            } else {
                spec.user_source.clone()
            };
            match db
                .run_blocking(move |d| d.append_user(&sid, &msg_id, &parts_cloned, &src))
                .await
            {
                Ok(saved_user) => {
                    store_flow.finish_ok(Some("用户消息已落库"), None, None);
                    let _ = self.events_tx.send(ServerEvent::Invalidate {
                        scope: invalidate_scopes::MESSAGES.to_string(),
                        id: Some(session_id.clone()),
                        reply_id: None,
                        message: Some(saved_user),
                        versions: None,
                    });
                }
                Err(e) => {
                    let err_msg = format!("保存用户消息失败：{e}");
                    store_flow.finish_err(Some("落库失败"), &err_msg);
                    return self.finish_with_error(&spec, err_msg);
                }
            }
        }

        // 2. 解析会话、模型、提供商与可选角色卡
        let resolved = match self.resolve_turn_target(&session_id).await {
            Ok(v) => v,
            Err(msg) => return self.finish_with_error(&spec, msg),
        };

        self.trace.record_event_async(
            session_id.clone(),
            "turn/start",
            json!({
                "runId": run_id,
                "replyId": reply_id,
                "model": resolved.model.name,
                "modelWireId": resolved.model.wire_id,
                "provider": resolved.provider.name,
            }),
        );

        // 3. 启动流式展示：发 DisplayStarted + LiveState(ASSEMBLING)
        let _ = self.events_tx.send(ServerEvent::DisplayStarted {
            session_id: session_id.clone(),
            reply_id: Some(reply_id.clone()),
        });
        self.set_live_phase(
            &session_id,
            true,
            Some(LiveViewDto {
                reply_id: Some(reply_id.clone()),
                phase: "ASSEMBLING".to_string(),
                flow_node: None,
                retry: None,
                run_id: Some(run_id.clone()),
                output: None,
                awaiting_confirmation: false,
                activity: None,
            }),
            Some(reply_id.clone()),
        );

        let shared_applier = Arc::new(Mutex::new(RoundStreamApplier::new(Vec::new())));
        let committed_message_id = Arc::new(Mutex::new(None::<String>));

        let workspace_root = self
            .workspaces
            .resolve_dir(resolved.workspace_id.as_deref());

        let ports = DbChatPorts {
            db: self.db.clone(),
            llm: self.llm.clone(),
            retry_config: self.retry_config.clone(),
            events_tx: self.events_tx.clone(),
            live_state: self.live_state.clone(),
            spec: spec.clone(),
            model: resolved.model.clone(),
            provider: resolved.provider.clone(),
            card: resolved.card.clone(),
            preset: resolved.preset.clone(),
            tools: self.tools.clone(),
            tool_descriptions: self.tool_descriptions.clone(),
            interactions: self.interactions.clone(),
            skills: self.skills.clone(),
            memory: self.memory.clone(),
            trace: self.trace.clone(),
            hooks: self.hooks.clone(),
            workspace_id: resolved.workspace_id.clone(),
            workspace_root,
            applier: shared_applier.clone(),
            committed_message_id: committed_message_id.clone(),
        };

        let info = AgentSessionInfo {
            session_id: session_id.clone(),
            run_id: run_id.clone(),
            assistant_id: resolved.assistant_id.clone(),
            model_wire_id: resolved.model.wire_id.clone(),
        };
        let agent_loop = AgentLoop::new(ports, info, self.inbox.clone());
        let result = agent_loop.run(cancel).await;

        match result {
            Ok(run_result) => {
                let msg_id = committed_message_id.lock().unwrap().clone();
                let dur_ms = (now_epoch_ms() - turn_started_ms).max(0);
                self.trace.record_event_async(
                    session_id.clone(),
                    "turn/end",
                    json!({
                        "runId": run_id,
                        "reason": "completed",
                        "steps": run_result.steps,
                        "durationMs": dur_ms,
                        "messageId": msg_id,
                    }),
                );
                self.trace
                    .checkpoints
                    .mark_terminal(&run_id, "COMPLETED", now_epoch_ms());
                self.clear_live_reply(&session_id);
                let _ = self.events_tx.send(ServerEvent::DisplayEnded {
                    session_id: session_id.clone(),
                    reply_id: Some(reply_id.clone()),
                });
                let _ = self.events_tx.send(ServerEvent::Terminal {
                    session_id: session_id.clone(),
                    run_id: run_id.clone(),
                    kind: mio_model::terminal_kind::COMPLETED.to_string(),
                    reply_id: Some(reply_id),
                    message: None,
                });
                if let Some(ref mid) = msg_id {
                    self.hooks
                        .emit(HookEvent::TurnCommitted {
                            session_id: session_id.clone(),
                            run_id: run_id.clone(),
                            message_id: mid.clone(),
                        })
                        .await;
                    self.memory_extractor.spawn_after_turn(
                        session_id.clone(),
                        mid.clone(),
                        resolved.workspace_id.clone(),
                        resolved.provider.clone(),
                        resolved.model.clone(),
                    );
                }
                self.hooks
                    .emit(HookEvent::TurnAfter {
                        session_id,
                        run_id,
                        state: "COMPLETED".to_string(),
                    })
                    .await;
                TurnOutcome {
                    state: "COMPLETED",
                    result_message_id: msg_id,
                    failure_code: None,
                }
            }
            Err(AgentLoopError::Cancelled) => {
                // 非取消落盘路径（对齐 Kotlin NonCancellable）：只要已吐出内容，必须安全落库
                let msg_id = self
                    .persist_partial_if_any(&spec, &resolved.model.id, &shared_applier)
                    .await;
                let dur_ms = (now_epoch_ms() - turn_started_ms).max(0);
                self.trace.record_event_async(
                    session_id.clone(),
                    "turn/end",
                    json!({
                        "runId": run_id,
                        "reason": "aborted",
                        "durationMs": dur_ms,
                        "messageId": msg_id,
                    }),
                );
                self.trace
                    .checkpoints
                    .mark_terminal(&run_id, "CANCELLED", now_epoch_ms());
                self.clear_live_reply(&session_id);
                let _ = self.events_tx.send(ServerEvent::DisplayEnded {
                    session_id: session_id.clone(),
                    reply_id: Some(reply_id.clone()),
                });
                let _ = self.events_tx.send(ServerEvent::Terminal {
                    session_id,
                    run_id,
                    kind: mio_model::terminal_kind::CANCELLED.to_string(),
                    reply_id: Some(reply_id),
                    message: None,
                });
                TurnOutcome {
                    state: "CANCELLED",
                    result_message_id: msg_id,
                    failure_code: Some("cancelled".to_string()),
                }
            }
            Err(err) => {
                let msg = err.to_string();
                let msg_id = self
                    .persist_partial_if_any(&spec, &resolved.model.id, &shared_applier)
                    .await;
                let dur_ms = (now_epoch_ms() - turn_started_ms).max(0);
                self.trace.record_event_async(
                    session_id.clone(),
                    "turn/end",
                    json!({
                        "runId": run_id,
                        "reason": "failed",
                        "durationMs": dur_ms,
                        "error": msg,
                        "messageId": msg_id,
                    }),
                );
                self.trace
                    .checkpoints
                    .mark_terminal(&run_id, "FAILED", now_epoch_ms());
                self.clear_live_reply(&session_id);
                let _ = self.events_tx.send(ServerEvent::DisplayFailed {
                    session_id: session_id.clone(),
                    message: msg.clone(),
                    run_id: Some(run_id.clone()),
                });
                let _ = self.events_tx.send(ServerEvent::DisplayEnded {
                    session_id: session_id.clone(),
                    reply_id: Some(reply_id.clone()),
                });
                let _ = self.events_tx.send(ServerEvent::Terminal {
                    session_id,
                    run_id,
                    kind: mio_model::terminal_kind::FAILED.to_string(),
                    reply_id: Some(reply_id),
                    message: Some(msg.clone()),
                });
                TurnOutcome {
                    state: "FAILED",
                    result_message_id: msg_id,
                    failure_code: Some(msg),
                }
            }
        }
    }

    async fn persist_partial_if_any(
        &self,
        spec: &TurnSpec,
        model_id: &str,
        applier: &Arc<Mutex<RoundStreamApplier>>,
    ) -> Option<String> {
        let (parts, created_at, stats_json) = {
            let guard = applier.lock().expect("applier lock poisoned");
            let current_parts = guard.parts().to_vec();
            if current_parts.is_empty() {
                return None;
            }
            let now = now_epoch_ms();
            let (usage, stats) = guard.current_stats(now);
            let mut finalized = RoundStreamApplier::new(current_parts);
            let _ = finalized.apply(mio_llm::ChatStreamEvent::done());
            let sj = encode_stats_json(usage, stats);
            (finalized.into_parts(), guard.started_at_ms(), sj)
        };
        let finished_at = Some(now_epoch_ms());
        let db = self.db.clone();
        let sid = spec.session_id.clone();
        let rid = spec.reply_id.clone();
        let mid = model_id.to_string();
        let slot = spec.target_slot_id.clone();

        match db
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
            Ok((saved, versions)) => {
                let _ = self.events_tx.send(ServerEvent::Invalidate {
                    scope: invalidate_scopes::MESSAGES.to_string(),
                    id: Some(spec.session_id.clone()),
                    reply_id: Some(spec.reply_id.clone()),
                    message: Some(saved.clone()),
                    versions: Some(versions),
                });
                Some(saved.id)
            }
            Err(e) => {
                tracing::error!(error = %e, "取消/异常中断后保存半成品回复失败");
                None
            }
        }
    }

    fn finish_with_error(&self, spec: &TurnSpec, message: String) -> TurnOutcome {
        self.clear_live_reply(&spec.session_id);
        let _ = self.events_tx.send(ServerEvent::DisplayFailed {
            session_id: spec.session_id.clone(),
            message: message.clone(),
            run_id: Some(spec.run_id.clone()),
        });
        let _ = self.events_tx.send(ServerEvent::Terminal {
            session_id: spec.session_id.clone(),
            run_id: spec.run_id.clone(),
            kind: mio_model::terminal_kind::FAILED.to_string(),
            reply_id: Some(spec.reply_id.clone()),
            message: Some(message.clone()),
        });
        TurnOutcome {
            state: "FAILED",
            result_message_id: None,
            failure_code: Some(message),
        }
    }

    fn set_live_phase(
        &self,
        session_id: &str,
        running: bool,
        live: Option<LiveViewDto>,
        reply_id: Option<String>,
    ) {
        {
            let mut guard = self.live_state.lock().expect("live_state lock poisoned");
            guard.running = running;
            guard.live = live.clone();
            if let Some(rid) = reply_id {
                if guard.reply_id.as_deref() != Some(rid.as_str()) {
                    guard.reply_id = Some(rid);
                    guard.parts.clear();
                    guard.rev = 0;
                }
            }
        }
        let _ = self.events_tx.send(ServerEvent::LiveState {
            session_id: session_id.to_string(),
            running,
            live,
            goal: None,
        });
    }

    fn clear_live_reply(&self, session_id: &str) {
        {
            let mut guard = self.live_state.lock().expect("live_state lock poisoned");
            guard.running = false;
            guard.live = None;
            guard.reply_id = None;
            guard.parts.clear();
            guard.rev = 0;
        }
        let _ = self.events_tx.send(ServerEvent::LiveState {
            session_id: session_id.to_string(),
            running: false,
            live: None,
            goal: None,
        });
    }

    async fn resolve_turn_target(&self, session_id: &str) -> Result<ResolvedTurnTarget, String> {
        let db = self.db.clone();
        let sid = session_id.to_string();
        db.run_blocking(move |d| {
            let session = match d.get_session(&sid)? {
                Some(s) => s,
                None => return Ok(Err(format!("会话 '{sid}' 不存在"))),
            };
            let selection = d.get_selection().unwrap_or_default();
            let models = d.list_models(None)?;
            let providers = d.list_providers()?;

            let wanted_model_id = session
                .model_id
                .as_deref()
                .filter(|s| !s.trim().is_empty())
                .or_else(|| {
                    (!selection.model_id.trim().is_empty()).then_some(selection.model_id.as_str())
                });

            let Some(model) = wanted_model_id
                .and_then(|mid| models.iter().find(|m| m.id == mid || m.wire_id == mid))
                .or_else(|| models.iter().find(|m| m.model_type == ModelType::Chat))
                .cloned()
            else {
                return Ok(Err("尚未配置可用的聊天模型，请先添加提供商与模型".to_string()));
            };

            let Some(provider) = providers.into_iter().find(|p| p.id == model.provider_id) else {
                return Ok(Err(format!("模型 '{}' 关联的提供商不存在", model.name)));
            };

            let card = if !session.assistant_id.trim().is_empty() {
                d.get_assistant(&session.assistant_id)
                    .ok()
                    .flatten()
                    .map(|a| PipelineCard::from(&a))
                    .unwrap_or_default()
            } else {
                PipelineCard::default()
            };

            let global_cfg = d.get_global_config().ok();
            let preset_id = session
                .config
                .as_ref()
                .and_then(|c| c.get("presetId"))
                .and_then(|v| v.as_str())
                .filter(|s| !s.trim().is_empty())
                .or_else(|| {
                    global_cfg
                        .as_ref()
                        .and_then(|c| c.get("presetId"))
                        .and_then(|v| v.as_str())
                        .filter(|s| !s.trim().is_empty())
                })
                .unwrap_or(BUILTIN_PRESET_ID);
            let preset = d.get_preset(preset_id).ok().flatten();

            let workspace_id = session
                .config
                .as_ref()
                .and_then(|c| c.get("workspaceId"))
                .and_then(|v| v.as_str())
                .filter(|s| !s.trim().is_empty())
                .map(ToOwned::to_owned);

            Ok(Ok(ResolvedTurnTarget {
                assistant_id: session.assistant_id,
                model,
                provider,
                card,
                preset,
                workspace_id,
            }))
        })
        .await
        .map_err(|e| format!("读取会话配置失败：{e}"))?
    }
}

struct ResolvedTurnTarget {
    assistant_id: String,
    model: ModelInfo,
    provider: Provider,
    card: PipelineCard,
    preset: Option<TavernPreset>,
    workspace_id: Option<String>,
}

struct DbChatPorts {
    db: MioDb,
    llm: LlmClient,
    retry_config: LlmRetryConfig,
    events_tx: broadcast::Sender<ServerEvent>,
    live_state: Arc<Mutex<ActiveReplyState>>,
    spec: TurnSpec,
    model: ModelInfo,
    provider: Provider,
    card: PipelineCard,
    preset: Option<TavernPreset>,
    tools: Arc<ToolRegistry>,
    tool_descriptions: ToolDescriptionStore,
    interactions: Arc<InteractionHub>,
    skills: Arc<SkillStore>,
    memory: MemoryStore,
    trace: SessionTraceStore,
    hooks: AgentHookBus,
    workspace_id: Option<String>,
    workspace_root: PathBuf,
    applier: Arc<Mutex<RoundStreamApplier>>,
    committed_message_id: Arc<Mutex<Option<String>>>,
}

#[async_trait]
impl AgentPorts for DbChatPorts {
    async fn assemble(&self, step: u32) -> Result<Vec<PromptMessage>, AgentLoopError> {
        let assemble_flow = self.trace.flow.begin(
            flow_modules::INBOX,
            flow_modules::PROMPT,
            if step == 0 {
                "组装提示词与上下文".to_string()
            } else {
                format!("刷新第 {step} 步上下文")
            },
            Some(&self.spec.session_id),
            Some(&self.spec.run_id),
            Some("assemble"),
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
                    continue;
                }
            }
            filtered.push(msg.clone());
            if let Some(cutoff) = &self.spec.truncate_after_message_id {
                if msg.id == *cutoff {
                    break;
                }
            }
        }

        let history_lines =
            PromptBuilder::history_from_timeline(&filtered, self.provider.thinking_passback);
        let mut extra_macros = BTreeMap::new();
        let mem_ws = self.workspace_id.clone();
        if let Ok(mem_macros) = self
            .memory
            .run_blocking(move |m| Ok(m.build_prompt_macros(mem_ws.as_deref())))
            .await
        {
            let mut mem_bytes = 0i64;
            for (k, v) in mem_macros {
                if !v.is_empty() {
                    mem_bytes += v.len() as i64;
                    extra_macros.insert(k, v);
                }
            }
            if mem_bytes > 0 {
                self.trace.flow.emit_instant(
                    flow_modules::MEMORY,
                    flow_modules::PROMPT,
                    "长期记忆召回注入",
                    flow_phase::OK,
                    Some(&self.spec.session_id),
                    Some(&self.spec.run_id),
                    Some("recall"),
                    Some(mem_bytes),
                    None,
                    Some(0),
                    None,
                );
            }
        }
        let skill_catalog = self.skills.prompt_catalog();
        if !skill_catalog.is_empty() {
            extra_macros.insert("skill".to_string(), skill_catalog);
        }
        extra_macros.insert(
            "executionEnvironment".to_string(),
            format!(
                "Host OS: {} ({}) | Workspace: {}",
                std::env::consts::OS,
                std::env::consts::ARCH,
                self.workspace_root.display()
            ),
        );

        let cfg = PipelineConfig {
            model: self.model.wire_id.clone(),
            chat_id: self.spec.session_id.clone(),
            max_context: if self.model.context_tokens > 0 {
                self.model.context_tokens
            } else {
                128_000
            },
            max_response: self.model.max_output_tokens.unwrap_or(4096),
            tool_names: self.tools.names(),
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
        Some(1)
    }

    async fn request(
        &self,
        step: u32,
        messages: &[PromptMessage],
        cancel: CancellationToken,
    ) -> Result<AgentStepResult, AgentLoopError> {
        self.hooks
            .emit(HookEvent::StepBefore {
                session_id: self.spec.session_id.clone(),
                run_id: self.spec.run_id.clone(),
                step,
            })
            .await;
        self.hooks
            .emit(HookEvent::RequestBefore {
                session_id: self.spec.session_id.clone(),
                run_id: self.spec.run_id.clone(),
                step,
                model_id: self.model.wire_id.clone(),
                message_count: messages.len(),
            })
            .await;
        // 每步持久落盘步级检查点（支持长程任务崩溃识别与续跑）
        let _ = self.trace.checkpoints.save(&mio_model::RunCheckpoint {
            run_id: self.spec.run_id.clone(),
            session_id: self.spec.session_id.clone(),
            step,
            status: "RUNNING".to_string(),
            updated_at: now_epoch_ms(),
            pending_tool_calls: Vec::new(),
            partial_text: self
                .applier
                .lock()
                .map(|a| a.text().to_string())
                .unwrap_or_default(),
            metadata: BTreeMap::new(),
        });
        let req_id = Uuid::new_v4().to_string();
        let req_started_ms = now_epoch_ms();
        self.trace.record_event_async(
            self.spec.session_id.clone(),
            "step/start",
            json!({
                "runId": self.spec.run_id,
                "step": step,
            }),
        );
        self.trace.record_event_async(
            self.spec.session_id.clone(),
            "request/start",
            json!({
                "runId": self.spec.run_id,
                "step": step,
                "requestId": req_id,
                "model": self.model.wire_id,
                "provider": self.provider.name,
            }),
        );
        self.push_live_phase("AWAITING_FIRST", None);

        let prompt_json_opt = serde_json::to_string(messages).ok();
        let request_body_bytes = prompt_json_opt.as_ref().map(|s| s.len() as i64);
        if let Some(prompt_json) = prompt_json_opt.clone() {
            self.trace.record_prompt_snapshot_async(
                self.spec.session_id.clone(),
                self.spec.run_id.clone(),
                step,
                self.model.wire_id.clone(),
                messages.len(),
                prompt_json,
            );
        }

        let llm_flow = self.trace.flow.begin(
            flow_modules::PROMPT,
            flow_modules::LLM,
            format!(
                "请求 {}",
                if self.model.name.is_empty() {
                    &self.model.wire_id
                } else {
                    &self.model.name
                }
            ),
            Some(&self.spec.session_id),
            Some(&self.spec.run_id),
            Some(self.provider.provider_type.as_db_str()),
        );
        let req = ChatStreamRequest {
            messages: messages.to_vec(),
            model_id: self.model.wire_id.clone(),
            provider: self.provider.clone(),
            max_tokens: self.model.max_output_tokens,
            tools: self
                .tools
                .definitions_filtered(None, &self.tool_descriptions.all()),
            temperature: self.model.temperature,
            top_p: self.model.top_p,
            extra_body: None,
            extra_headers: BTreeMap::new(),
        };

        let prev_tool_count = self.applier.lock().unwrap().tool_calls().len();
        let prev_text_len = self.applier.lock().unwrap().text().len();

        let (tx, mut rx) = mpsc::channel(128);
        let llm = self.llm.clone();
        let retry_cfg = self.retry_config.clone();
        let max_attempts = retry_cfg.max_retries + 1;
        let cancel_req = cancel.clone();
        let events_tx = self.events_tx.clone();
        let live_state = self.live_state.clone();
        let session_id = self.spec.session_id.clone();
        let reply_id = self.spec.reply_id.clone();
        let run_id = self.spec.run_id.clone();
        let retry_flow_hub = self.trace.flow.clone();

        let stream_task = tokio::spawn(async move {
            llm.stream_with_retry(
                &req,
                cancel_req,
                &retry_cfg,
                &tx,
                |attempt, reason, delay| {
                    retry_flow_hub.emit_instant(
                        flow_modules::PROMPT,
                        flow_modules::LLM,
                        format!("第 {attempt}/{max_attempts} 次退避重试 · {reason}"),
                        flow_phase::WAIT,
                        Some(&session_id),
                        Some(&run_id),
                        Some("retry"),
                        None,
                        None,
                        Some(delay.as_millis() as i64),
                        Some(&reason),
                    );
                    let live = LiveViewDto {
                        reply_id: Some(reply_id.clone()),
                        phase: "AWAITING_FIRST".to_string(),
                        flow_node: None,
                        retry: Some(RetryDto {
                            attempt,
                            max_attempts,
                            reason,
                            delay_ms: delay.as_millis() as u64,
                        }),
                        run_id: Some(run_id.clone()),
                        output: None,
                        awaiting_confirmation: false,
                        activity: None,
                    };
                    if let Ok(mut guard) = live_state.lock() {
                        guard.live = Some(live.clone());
                    }
                    let _ = events_tx.send(ServerEvent::LiveState {
                        session_id: session_id.clone(),
                        running: true,
                        live: Some(live),
                        goal: None,
                    });
                },
            )
            .await
        });

        let mut first_token_ms: Option<i64> = None;
        let mut streamed_bytes: i64 = 0;
        let mut client_stream_flow: Option<FlowGuard> = None;
        let mut last_output_kind: Option<&'static str> = None;

        while let Some(ev) = rx.recv().await {
            if cancel.is_cancelled() {
                drop(client_stream_flow);
                drop(llm_flow);
                self.record_request_end(
                    &req_id,
                    step,
                    req_started_ms,
                    first_token_ms,
                    request_body_bytes,
                    streamed_bytes,
                    prompt_json_opt.clone(),
                    "CANCELLED",
                    Some("cancelled"),
                );
                return Err(AgentLoopError::Cancelled);
            }
            let out_kind = match &ev {
                mio_llm::ChatStreamEvent::ThinkingDelta(s) => {
                    streamed_bytes += s.len() as i64;
                    Some("THINKING")
                }
                mio_llm::ChatStreamEvent::TextDelta(s) => {
                    streamed_bytes += s.len() as i64;
                    Some("REPLY")
                }
                mio_llm::ChatStreamEvent::ToolCallStart(_)
                | mio_llm::ChatStreamEvent::ToolCalls(_) => Some("TOOL"),
                _ => None,
            };
            if let Some(kind) = out_kind {
                if first_token_ms.is_none() {
                    let fms = (now_epoch_ms() - req_started_ms).max(0);
                    first_token_ms = Some(fms);
                    self.trace.record_event_async(
                        self.spec.session_id.clone(),
                        "request/first",
                        json!({
                            "runId": self.spec.run_id,
                            "step": step,
                            "requestId": req_id,
                            "firstMs": fms,
                        }),
                    );
                }
                if last_output_kind != Some(kind) {
                    last_output_kind = Some(kind);
                    self.push_live_phase("STREAMING", Some(kind));
                }
                if kind == "TEXT" || kind == "THINKING" {
                    let guard = client_stream_flow.get_or_insert_with(|| {
                        self.trace.flow.begin(
                            flow_modules::LLM,
                            flow_modules::CLIENT,
                            if kind == "THINKING" {
                                "正在推送思考流"
                            } else {
                                "正在推送回复"
                            },
                            Some(&self.spec.session_id),
                            Some(&self.spec.run_id),
                            Some(if kind == "THINKING" {
                                "thinking_stream"
                            } else {
                                "text_stream"
                            }),
                        )
                    });
                    let elapsed_sec = ((now_epoch_ms() - req_started_ms).max(1) as f64) / 1000.0;
                    let approx_tok = (streamed_bytes / 3).max(1);
                    let tps = (approx_tok as f64) / elapsed_sec;
                    let pulse_label = if tps > 0.1 {
                        format!("推送回复 · {tps:.1} tok/s")
                    } else {
                        "正在推送回复".to_string()
                    };
                    guard.pulse(Some(&pulse_label), Some(streamed_bytes), Some(approx_tok));
                }
            }
            let applied = {
                let mut guard = self.applier.lock().expect("applier lock poisoned");
                guard.apply(ev)
            };
            match applied {
                Ok(delta) => {
                    if !delta.patches.is_empty() {
                        self.emit_patches(delta.patches);
                    }
                    if let Some((usage, stats)) = delta.stats_update {
                        let _ = self.events_tx.send(ServerEvent::DisplayStats {
                            session_id: self.spec.session_id.clone(),
                            reply_id: Some(self.spec.reply_id.clone()),
                            usage,
                            stats,
                        });
                    }
                }
                Err(msg) => {
                    if let Some(cf) = client_stream_flow.take() {
                        cf.finish_err(Some("推流中断"), &msg);
                    }
                    llm_flow.finish_err(Some("推理失败"), &msg);
                    self.record_request_end(
                        &req_id,
                        step,
                        req_started_ms,
                        first_token_ms,
                        request_body_bytes,
                        streamed_bytes,
                        prompt_json_opt.clone(),
                        "FAILED",
                        Some(&msg),
                    );
                    return Err(AgentLoopError::Failed(msg));
                }
            }
        }

        match stream_task.await {
            Ok(Ok(())) => {}
            Ok(Err(mio_llm::LlmError::Cancelled)) => {
                drop(client_stream_flow);
                drop(llm_flow);
                self.record_request_end(
                    &req_id,
                    step,
                    req_started_ms,
                    first_token_ms,
                    request_body_bytes,
                    streamed_bytes,
                    prompt_json_opt,
                    "CANCELLED",
                    Some("cancelled"),
                );
                return Err(AgentLoopError::Cancelled);
            }
            Ok(Err(e)) => {
                let err_str = e.to_string();
                if let Some(cf) = client_stream_flow.take() {
                    cf.finish_err(Some("推流中断"), &err_str);
                }
                llm_flow.finish_err(Some("推理失败"), &err_str);
                self.record_request_end(
                    &req_id,
                    step,
                    req_started_ms,
                    first_token_ms,
                    request_body_bytes,
                    streamed_bytes,
                    prompt_json_opt,
                    "FAILED",
                    Some(&err_str),
                );
                return Err(AgentLoopError::Failed(err_str));
            }
            Err(join_err) => {
                let err_str = join_err.to_string();
                if let Some(cf) = client_stream_flow.take() {
                    cf.finish_err(Some("推流异常"), &err_str);
                }
                llm_flow.finish_err(Some("推理异常"), &err_str);
                self.record_request_end(
                    &req_id,
                    step,
                    req_started_ms,
                    first_token_ms,
                    request_body_bytes,
                    streamed_bytes,
                    prompt_json_opt,
                    "FAILED",
                    Some(&err_str),
                );
                return Err(AgentLoopError::Failed(err_str));
            }
        }

        let (step_text, step_calls, usage_opt) = {
            let guard = self.applier.lock().expect("applier lock poisoned");
            let full_text = guard.text();
            let step_text = if prev_text_len <= full_text.len() {
                full_text[prev_text_len..].to_string()
            } else {
                full_text
            };
            let step_calls = guard.tool_calls()[prev_tool_count..].to_vec();
            (step_text, step_calls, guard.usage())
        };

        if let Some(cf) = client_stream_flow.take() {
            cf.finish_ok(Some("本步流式推送完成"), Some(streamed_bytes), None);
        }
        let total_tokens = usage_opt
            .as_ref()
            .map(|u| u.prompt_tokens + u.completion_tokens)
            .filter(|&v| v > 0);
        llm_flow.finish_ok(Some("模型推理完成"), Some(streamed_bytes), total_tokens);
        self.record_request_end(
            &req_id,
            step,
            req_started_ms,
            first_token_ms,
            request_body_bytes,
            streamed_bytes,
            prompt_json_opt,
            "EOF",
            None,
        );

        Ok(AgentStepResult {
            text: step_text,
            tool_calls: step_calls,
            usage: usage_opt,
            assistant_message: None,
            rewritten_messages: None,
            concludes_turn: false,
        })
    }

    async fn execute_tools(
        &self,
        step: u32,
        calls: &[ToolCall],
        cancel: CancellationToken,
    ) -> Result<ToolBatchOutput, AgentLoopError> {
        self.push_live_phase("TOOL_EXECUTING", None);
        let batch_flow = self.trace.flow.begin(
            flow_modules::LLM,
            flow_modules::TOOLS,
            if calls.len() == 1 {
                format!("调度工具 · {}", calls[0].name)
            } else {
                format!("调度 {} 个工具", calls.len())
            },
            Some(&self.spec.session_id),
            Some(&self.spec.run_id),
            calls.first().map(|c| c.name.as_str()),
        );
        let mut outcomes = Vec::with_capacity(calls.len());
        let mut messages = Vec::with_capacity(calls.len());
        let mut total_result_bytes: i64 = 0;

        for call in calls {
            if cancel.is_cancelled() {
                return Err(AgentLoopError::Cancelled);
            }
            let tool_started_ms = now_epoch_ms();
            self.trace.record_event_async(
                self.spec.session_id.clone(),
                "tool/call",
                json!({
                    "runId": self.spec.run_id,
                    "step": step,
                    "callId": call.id,
                    "name": call.name,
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

            let tool_result = if let HookVerdict::Block(reason) = verdict {
                mio_tools::ToolResult::err(format!("插件钩子已拦截工具调用：{reason}"))
            } else {
                let effective_args = match verdict {
                    HookVerdict::Modify(serde_json::Value::Object(m)) => m,
                    _ => call.arguments.clone(),
                };
                match self.tools.get(&call.name) {
                    None => mio_tools::ToolResult::err(format!("未找到工具：{}", call.name)),
                    Some(tool) => {
                        let display = tool.approval_display(&effective_args);
                        let remember = tool.remember_pattern(&effective_args);
                        let mut guard_flow = self.trace.flow.begin(
                            flow_modules::TOOLS,
                            flow_modules::GUARD,
                            format!("权限校验 · {}", call.name),
                            Some(&self.spec.session_id),
                            Some(&self.spec.run_id),
                            Some("approval"),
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
                                let exec_flow = self.trace.flow.begin(
                                    flow_modules::TOOLS,
                                    target_mod,
                                    format!("执行 {}", call.name),
                                    Some(&self.spec.session_id),
                                    Some(&self.spec.run_id),
                                    Some(&sub_target),
                                );
                                let ctx = ToolCallContext {
                                    session_id: self.spec.session_id.clone(),
                                    call_id: call.id.clone(),
                                    workspace_root: self.workspace_root.clone(),
                                    cancel: cancel.clone(),
                                };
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
            };

            let tool_dur_ms = (now_epoch_ms() - tool_started_ms).max(0);
            total_result_bytes += tool_result.text.len() as i64;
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

            let patch = {
                let mut guard = self.applier.lock().expect("applier lock poisoned");
                guard.apply_tool_result(&call.id, &call.name, &tool_result.text)
            };
            if let Some(p) = patch {
                self.emit_patches(vec![p]);
            }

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
        self.trace.flow.emit_instant(
            flow_modules::TOOLS,
            flow_modules::PROMPT,
            format!("回灌 {} 项工具结果", calls.len()),
            flow_phase::OK,
            Some(&self.spec.session_id),
            Some(&self.spec.run_id),
            None,
            Some(total_result_bytes),
            Some(calls.len() as i64),
            Some(0),
            None,
        );
        self.push_live_phase("AWAITING_ROUND", None);

        Ok(ToolBatchOutput { outcomes, messages })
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

    async fn finish(&self, _result: &AgentRunResult) -> Result<(), AgentLoopError> {
        let (parts, created_at, stats_json) = {
            let guard = self.applier.lock().expect("applier lock poisoned");
            let now = now_epoch_ms();
            let (usage, stats) = guard.current_stats(now);
            let mut copy = RoundStreamApplier::new(guard.parts().to_vec());
            let _ = copy.apply(mio_llm::ChatStreamEvent::done());
            (copy.into_parts(), guard.started_at_ms(), encode_stats_json(usage, stats))
        };
        let finished_at = Some(now_epoch_ms());
        let db = self.db.clone();
        let sid = self.spec.session_id.clone();
        let rid = self.spec.reply_id.clone();
        let mid = self.model.id.clone();
        let slot = self.spec.target_slot_id.clone();

        let store_flow = self.trace.flow.begin(
            flow_modules::LLM,
            flow_modules::STORAGE,
            "回复定稿落库",
            Some(&self.spec.session_id),
            Some(&self.spec.run_id),
            Some("mio.db"),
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
}

impl DbChatPorts {
    fn push_live_phase(&self, phase: &str, output: Option<&str>) {
        let live = LiveViewDto {
            reply_id: Some(self.spec.reply_id.clone()),
            phase: phase.to_string(),
            flow_node: None,
            retry: None,
            run_id: Some(self.spec.run_id.clone()),
            output: output.map(ToString::to_string),
            awaiting_confirmation: false,
            activity: None,
        };
        if let Ok(mut guard) = self.live_state.lock() {
            guard.live = Some(live.clone());
        }
        let _ = self.events_tx.send(ServerEvent::LiveState {
            session_id: self.spec.session_id.clone(),
            running: true,
            live: Some(live),
            goal: None,
        });
    }

    #[allow(clippy::too_many_arguments)]
    fn record_request_end(
        &self,
        req_id: &str,
        step: u32,
        started_ms: i64,
        first_ms: Option<i64>,
        request_body_bytes: Option<i64>,
        response_body_bytes: i64,
        request_body: Option<String>,
        body_status: &str,
        error: Option<&str>,
    ) {
        let now = now_epoch_ms();
        let dur_ms = (now - started_ms).max(0);
        let decode_ms = first_ms.map(|f| (dur_ms - f).max(0)).unwrap_or(0);
        let usage = self
            .applier
            .lock()
            .ok()
            .and_then(|g| g.usage());
        let input_tok = usage.as_ref().map(|u| u.prompt_tokens).unwrap_or(0);
        let output_tok = usage.as_ref().map(|u| u.completion_tokens).unwrap_or(0);

        self.trace.record_event_async(
            self.spec.session_id.clone(),
            "request/end",
            json!({
                "runId": self.spec.run_id,
                "step": step,
                "requestId": req_id,
                "model": self.model.wire_id,
                "input": input_tok,
                "output": output_tok,
                "firstMs": first_ms.unwrap_or(0),
                "decodeMs": decode_ms,
                "durationMs": dur_ms,
                "error": error,
            }),
        );
        self.trace.record_event_async(
            self.spec.session_id.clone(),
            "step/end",
            json!({
                "runId": self.spec.run_id,
                "step": step,
                "durationMs": dur_ms,
                "status": if error.is_some() { "failed" } else { "completed" },
            }),
        );
        self.trace.network_logs.record(
            NetworkLogEntry {
                id: req_id.to_string(),
                timestamp: started_ms,
                method: "POST".to_string(),
                url: self.provider.base_url.clone(),
                request_headers: BTreeMap::new(),
                request_body_bytes,
                request_body_capture_failed: false,
                response_code: if error.is_none() { Some(200) } else { None },
                response_headers: BTreeMap::new(),
                response_body: None,
                response_body_truncated: false,
                response_body_bytes,
                response_body_done: true,
                response_body_status: body_status.to_string(),
                response_body_error: error.map(ToString::to_string),
                last_byte_at: if response_body_bytes > 0 { Some(now) } else { None },
                cancel_source: if body_status == "CANCELLED" {
                    Some("cancel_token".to_string())
                } else {
                    None
                },
                run_id: Some(self.spec.run_id.clone()),
                duration_ms: Some(dur_ms),
                error: error.map(ToString::to_string),
            },
            request_body,
        );
    }

    fn emit_patches(&self, patches: Vec<PartPatch>) {
        let (base_rev, rev) = {
            let mut guard = self.live_state.lock().expect("live_state lock poisoned");
            let base = guard.rev;
            mio_model::PartPatchCodec::apply(&mut guard.parts, &patches);
            guard.rev += 1;
            (base, guard.rev)
        };
        let _ = self.events_tx.send(ServerEvent::DisplayPartsDelta {
            session_id: self.spec.session_id.clone(),
            reply_id: Some(self.spec.reply_id.clone()),
            base_rev,
            rev,
            ops: patches,
        });
    }
}

fn encode_stats_json(usage: WireTokenUsage, stats: GenerationStats) -> String {
    serde_json::to_string(&json!({
        "usage": usage,
        "lastUsage": usage,
        "stats": stats,
    }))
    .unwrap_or_default()
}

pub fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}
