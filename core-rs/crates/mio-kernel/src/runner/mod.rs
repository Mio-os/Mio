//! 聊天回合执行器入口：管理回合生命周期、取消非中断半成品落盘与实时 LiveState。

mod dialect_prep;
mod ext_tools;
mod flow_probes;
mod ports;
mod stream;
mod target;
mod tool_exec;

pub(crate) use ext_tools::{
    enabled_mcp_server_allowlist, filter_enabled_mcp_dtos, resolve_enabled_mcp_server,
};
pub(crate) use tool_exec::check_headless_schedule_approval_block;

use crate::context_view_tools::{ContextViewStore, ToolOutputSpillStore};
use crate::job_goal_tools::GoalStore;
use crate::knowledge_ops::KnowledgePipeline;
use crate::mcp_runtime::McpRuntimeManager;
use crate::memory_extractor::MemoryAutoExtractor;
use crate::node_stores::UserProfileStore;
use mio_agent::{
    AgentHookBus, AgentLoop, AgentLoopError, AgentSessionInfo, HookEvent, RoundStreamApplier,
    SessionInbox,
};
use mio_db::MioDb;
use mio_knowledge::MemoryStore;
use mio_llm::{LlmClient, LlmRetryConfig};
use mio_model::{
    flow_modules, flow_phase, flow_ports, invalidate_scopes, message_source, ChatMessagePart,
    GenerationStats, LiveViewDto, ServerEvent, WireTokenUsage,
};
use crate::plugin_host::PluginRuntimeBundle;
use mio_plugin::PluginStore;
use mio_session::{FlowMeta, SessionTraceStore};
use mio_tools::{
    InteractionHub, SkillStore, ToolDescriptionStore, ToolRegistry, ToolRevealRegistry,
    WorkEnvStore, WorkspaceStore,
};
use ports::DbChatPorts;
use target::resolve_turn_target;
use serde_json::json;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};
use tokio::sync::broadcast;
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

impl ActiveReplyState {
    /// 同步登记新回合开始时的在飞态，确保 `send_chat` 返回后的瞬时 `Snapshot` 不会早退，
    /// 且在 `clear()` 后立刻归零（不再被滞留的后置钩子窗口拉回 `running=true`）。
    pub fn begin_turn(&mut self, run_id: &str, reply_id: &str) {
        self.running = true;
        self.reply_id = Some(reply_id.to_string());
        self.parts.clear();
        self.rev = 0;
        self.live = Some(LiveViewDto {
            reply_id: Some(reply_id.to_string()),
            phase: "ASSEMBLING".to_string(),
            flow_node: None,
            retry: None,
            run_id: Some(run_id.to_string()),
            output: None,
            awaiting_confirmation: false,
            activity: None,
        });
    }

    pub fn clear(&mut self) {
        self.running = false;
        self.live = None;
        self.reply_id = None;
        self.parts.clear();
        self.rev = 0;
    }
}

/// 单次聊天回合执行规格。
#[derive(Debug, Clone)]
pub struct TurnSpec {
    pub session_id: String,
    pub run_id: String,
    pub reply_id: String,
    /// 可选客户端确定性用户消息 ID（协议约定 `user_{requestId}`），用于 0ms 原位合并乐观气泡。
    pub user_message_id: Option<String>,
    pub user_parts: Option<Vec<ChatMessagePart>>,
    pub user_source: String,
    /// 重新生成时指向目标回复槽位 ID（同槽新增版本并切换选中）。
    pub target_slot_id: Option<String>,
    /// 若重新生成指定了截止用户消息 ID，则构建上下文时截断至该消息。
    pub truncate_after_message_id: Option<String>,
    /// 可选步数上限（默认 `None` 无硬上限；达限禁用工具执行软着陆总结）。
    pub max_steps: Option<u32>,
    /// 可选单回合配置覆写（供自动化 `SessionWake` / `Inject` 临时套用 `presetId`/`chatModelId`/`localTools`/`binding_overrides`，不污染持久化会话配置）。
    pub turn_config_override: Option<serde_json::Value>,
    /// 若本回合由特定自动化任务派发，记录精确 `task_id` 以便结束/异常/取消时仅释放该任务自身槽位。
    pub automation_task_id: Option<String>,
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
    pub tool_reveal: ToolRevealRegistry,
    pub context_views: ContextViewStore,
    pub tool_spills: ToolOutputSpillStore,
    pub goals: GoalStore,
    pub tool_descriptions: ToolDescriptionStore,
    pub interactions: Arc<InteractionHub>,
    pub workspaces: Arc<WorkspaceStore>,
    pub workenvs: Arc<WorkEnvStore>,
    pub skills: Arc<SkillStore>,
    pub knowledge_pipeline: KnowledgePipeline,
    pub memory: MemoryStore,
    pub memory_extractor: MemoryAutoExtractor,
    pub trace: SessionTraceStore,
    pub hooks: AgentHookBus,
    pub mcp_runtime: McpRuntimeManager,
    pub plugins: Arc<PluginStore>,
    pub plugin_runtime: PluginRuntimeBundle,
    pub user_profile: UserProfileStore,
    pub media_resolver: crate::media_resolve::MediaResolver,
}

impl ChatTurnRunner {
    pub async fn execute(
        &self,
        spec: TurnSpec,
        cancel: CancellationToken,
        discard_on_cancel: Arc<AtomicBool>,
    ) -> TurnOutcome {
        let should_discard = || discard_on_cancel.load(Ordering::SeqCst);
        let session_id = spec.session_id.clone();
        let run_id = spec.run_id.clone();
        let reply_id = spec.reply_id.clone();
        let turn_started_ms = now_epoch_ms();

        let parent_session_id: Option<String> = {
            let db = self.db.clone();
            let sid = session_id.clone();
            db.run_blocking(move |d| Ok(d.get_session(&sid)?.and_then(|s| s.parent_session_id)))
                .await
                .ok()
                .flatten()
        };

        let is_subagent_wake =
            spec.user_source == message_source::EXTERNAL || parent_session_id.is_some();
        let entry_from = if is_subagent_wake {
            flow_modules::SUBAGENT
        } else {
            flow_modules::CLIENT
        };
        let entry_from_port = if is_subagent_wake {
            format!("subagent.{session_id}")
        } else {
            flow_ports::CLIENT_SEND.to_string()
        };
        self.trace.flow.emit_meta(
            entry_from,
            flow_modules::INBOX,
            if is_subagent_wake {
                "后台唤醒入队"
            } else {
                "收到用户消息"
            },
            flow_phase::OK,
            FlowMeta {
                session_id: Some(&session_id),
                parent_session_id: parent_session_id.as_deref(),
                run_id: Some(&run_id),
                from_port: Some(&entry_from_port),
                to_port: Some(flow_ports::INBOX_INGRESS),
                sub_target: Some(if spec.user_source.is_empty() {
                    message_source::USER
                } else {
                    spec.user_source.as_str()
                }),
                duration_ms: Some(0),
                ..FlowMeta::default()
            },
        );

        let input_text = spec
            .user_parts
            .as_ref()
            .map(|parts| {
                parts
                    .iter()
                    .filter_map(|p| match p {
                        ChatMessagePart::Text { content } => Some(content.trim()),
                        _ => None,
                    })
                    .filter(|s| !s.is_empty())
                    .collect::<Vec<_>>()
                    .join("\n")
            })
            .unwrap_or_default();
        let turn_before_verdict = self
            .hooks
            .dispatch_intercept(HookEvent::TurnBefore {
                session_id: session_id.clone(),
                run_id: run_id.clone(),
                input_text,
            })
            .await;
        let mut hook_prompt_additions = Vec::new();
        if let mio_agent::HookVerdict::Block(reason) = turn_before_verdict {
            return self
                .finish_with_error(&spec, format!("插件钩子拦截了本次回合：{reason}"))
                .await;
        } else if let mio_agent::HookVerdict::Modify(val) = turn_before_verdict {
            if let Some(arr) = val.get("promptAdditions").and_then(|v| v.as_array()) {
                for item in arr {
                    if let Some(s) = item.as_str().map(str::trim).filter(|s| !s.is_empty()) {
                        hook_prompt_additions.push(s.to_string());
                    }
                }
            }
        }

        if cancel.is_cancelled() && should_discard() {
            return self.discard_cancelled_turn(&session_id);
        }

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
            let store_flow = self.trace.flow.begin_meta(
                flow_modules::INBOX,
                flow_modules::STORAGE,
                "用户消息落库",
                FlowMeta {
                    session_id: Some(&session_id),
                    parent_session_id: parent_session_id.as_deref(),
                    run_id: Some(&run_id),
                    from_port: Some(flow_ports::INBOX_INGRESS),
                    to_port: Some(flow_ports::STORAGE_MESSAGES),
                    sub_target: Some("mio.db"),
                    ..FlowMeta::default()
                },
            );
            let db = self.db.clone();
            let sid = session_id.clone();
            let msg_id = spec
                .user_message_id
                .clone()
                .filter(|s| !s.trim().is_empty())
                .unwrap_or_else(|| Uuid::new_v4().to_string());
            let parts_cloned = parts.clone();
            let src = if spec.user_source.is_empty() {
                message_source::USER.to_string()
            } else {
                spec.user_source.clone()
            };
            match db
                .run_blocking(move |d| {
                    let had_user_before = d.has_user_message(&sid)?;
                    let saved = d.append_user(&sid, &msg_id, &parts_cloned, &src)?;
                    Ok((had_user_before, saved))
                })
                .await
            {
                Ok((had_user_before, saved_user)) => {
                    store_flow.finish_ok(Some("用户消息已落库"), None, None);
                    let _ = self.events_tx.send(ServerEvent::Invalidate {
                        scope: invalidate_scopes::MESSAGES.to_string(),
                        id: Some(session_id.clone()),
                        reply_id: None,
                        message: Some(saved_user),
                        versions: None,
                    });
                    if !had_user_before {
                        // 首条用户消息已锁定并裁剪未选中开场白，推送一次全量 MESSAGES 刷新以即时隐藏前端开场白版本切换器。
                        let _ = self.events_tx.send(ServerEvent::Invalidate {
                            scope: invalidate_scopes::MESSAGES.to_string(),
                            id: Some(session_id.clone()),
                            reply_id: None,
                            message: None,
                            versions: None,
                        });
                    }
                }
                Err(e) => {
                    let err_msg = format!("保存用户消息失败：{e}");
                    store_flow.finish_err(Some("落库失败"), &err_msg);
                    if should_discard() {
                        return self.discard_cancelled_turn(&session_id);
                    }
                    return self.finish_with_error(&spec, err_msg).await;
                }
            }
        }

        // 2. 解析会话、模型、提供商与可选角色卡（合并可选单回合自动化配置覆写）
        let resolved = match resolve_turn_target(
            &self.db,
            &session_id,
            spec.turn_config_override.as_ref(),
        )
        .await
        {
            Ok(v) => v,
            Err(msg) => {
                if should_discard() {
                    return self.discard_cancelled_turn(&session_id);
                }
                return self.finish_with_error(&spec, msg).await;
            }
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
        if cancel.is_cancelled() && should_discard() {
            return self.discard_cancelled_turn(&session_id);
        }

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

        let mut initial_applier = RoundStreamApplier::new(Vec::new());
        initial_applier.set_origin(
            resolved.provider.provider_type,
            mio_model::canonical_provider_origin(
                &resolved.provider.id,
                &resolved.provider.base_url,
            ),
            resolved.model.wire_id.clone(),
        );
        let shared_applier = Arc::new(Mutex::new(initial_applier));
        let committed_message_id = Arc::new(Mutex::new(None::<String>));
        let assembled_chain = Arc::new(Mutex::new(Vec::new()));

        // 严格对齐 ADR-0003：统一经 EffectiveSessionConfig::resolve_workspace_root 解析工作区目录
        let workspace_root = resolved.effective_config.resolve_workspace_root(
            &self.workspaces,
            Some(&self.workenvs),
            self.workspaces.default_dir(),
        );

        let current_reply_id = Arc::new(Mutex::new(reply_id.clone()));
        let ports = DbChatPorts {
            db: self.db.clone(),
            llm: self.llm.clone(),
            retry_config: self.retry_config.clone(),
            events_tx: self.events_tx.clone(),
            live_state: self.live_state.clone(),
            spec: spec.clone(),
            parent_session_id: parent_session_id.clone(),
            model: resolved.model.clone(),
            provider: resolved.provider.clone(),
            card: resolved.card.clone(),
            preset: resolved.preset.clone(),
            tools: self.tools.clone(),
            tool_reveal: self.tool_reveal.clone(),
            context_views: self.context_views.clone(),
            tool_spills: self.tool_spills.clone(),
            goals: self.goals.clone(),
            tool_descriptions: self.tool_descriptions.clone(),
            interactions: self.interactions.clone(),
            skills: self.skills.clone(),
            knowledge_pipeline: self.knowledge_pipeline.clone(),
            memory: self.memory.clone(),
            trace: self.trace.clone(),
            hooks: self.hooks.clone(),
            mcp_runtime: self.mcp_runtime.clone(),
            plugins: self.plugins.clone(),
            plugin_runtime: self.plugin_runtime.clone(),
            turn_checkpoint_taken: std::sync::atomic::AtomicBool::new(false),
            user_profile: self.user_profile.clone(),
            media_resolver: self.media_resolver.clone(),
            local_tools: resolved.local_tools.clone(),
            knowledge_base_id: resolved.knowledge_base_id.clone(),
            effective_config: resolved.effective_config.as_value().clone(),
            workspace_id: resolved.workspace_id.clone(),
            workenv_id: resolved.workenv_id.clone(),
            workspace_root,
            sandbox_mode: resolved.sandbox_mode,
            sandbox_allow_network: resolved.sandbox_allow_network,
            applier: shared_applier.clone(),
            committed_message_id: committed_message_id.clone(),
            turn_cancel: cancel.clone(),
            hook_prompt_additions,
            current_reply_id: current_reply_id.clone(),
            assembled_chain,
        };

        let info = AgentSessionInfo {
            session_id: session_id.clone(),
            run_id: run_id.clone(),
            assistant_id: resolved.assistant_id.clone(),
            model_wire_id: resolved.model.wire_id.clone(),
        };
        let agent_loop =
            AgentLoop::new(ports, info, self.inbox.clone()).with_optional_max_steps(spec.max_steps);
        let result = agent_loop.run(cancel).await;
        let final_reply_id = current_reply_id
            .lock()
            .map(|g| g.clone())
            .unwrap_or_else(|_| reply_id.clone());
        let segment_switched = final_reply_id != reply_id;

        match result {
            Ok(run_result) => {
                if should_discard() {
                    return self.discard_cancelled_turn(&session_id);
                }
                let msg_id = committed_message_id.lock().unwrap().clone();
                let dur_ms = (now_epoch_ms() - turn_started_ms).max(0);
                let doom_tripped = run_result.status == mio_agent::AgentStatus::DoomLoopTripped;
                let (reason, cp_status, run_state) = if doom_tripped {
                    ("doom_loop_tripped", "DOOM_LOOP_TRIPPED", "FAILED")
                } else {
                    ("completed", "COMPLETED", "COMPLETED")
                };
                let candidate_text = shared_applier
                    .lock()
                    .map(|a| a.text())
                    .unwrap_or_default();
                if !doom_tripped {
                    let after_verdict = self
                        .hooks
                        .dispatch_intercept(HookEvent::TurnAfter {
                            session_id: session_id.clone(),
                            run_id: run_id.clone(),
                            state: cp_status.to_string(),
                            candidate_text: candidate_text.clone(),
                        })
                        .await;
                    if let (Some(ref mid), mio_agent::HookVerdict::Modify(val)) =
                        (&msg_id, after_verdict)
                    {
                        let action = val.get("action").and_then(|v| v.as_str()).unwrap_or("");
                        let extra = val.get("text").and_then(|v| v.as_str()).unwrap_or("");
                        if !extra.is_empty() && (action == "append" || action == "replace") {
                            let db = self.db.clone();
                            let sid_c = session_id.clone();
                            let mid_c = mid.clone();
                            let extra_c = extra.to_string();
                            let is_replace = action == "replace";
                            if let Ok(Some(updated_msg)) = db
                                .run_blocking(move |d| {
                                    let tl = d.get_timeline(&sid_c)?;
                                    let Some(mut msg) =
                                        tl.messages.into_iter().find(|m| m.id == mid_c)
                                    else {
                                        return Ok(None);
                                    };
                                    if is_replace {
                                        msg.parts = vec![ChatMessagePart::Text { content: extra_c }];
                                    } else {
                                        msg.parts.push(ChatMessagePart::Text { content: extra_c });
                                    }
                                    d.edit_message(&mid_c, &msg.parts)
                                })
                                .await
                            {
                                let _ = self.events_tx.send(ServerEvent::Invalidate {
                                    scope: invalidate_scopes::MESSAGES.to_string(),
                                    id: Some(session_id.clone()),
                                    reply_id: Some(final_reply_id.clone()),
                                    message: Some(updated_msg),
                                    versions: None,
                                });
                            }
                        }
                    }
                } else {
                    self.hooks
                        .emit(HookEvent::TurnAfter {
                            session_id: session_id.clone(),
                            run_id: run_id.clone(),
                            state: cp_status.to_string(),
                            candidate_text,
                        })
                        .await;
                }
                self.trace.record_event_async(
                    session_id.clone(),
                    "turn/end",
                    json!({
                        "runId": run_id,
                        "reason": reason,
                        "steps": run_result.steps,
                        "durationMs": dur_ms,
                        "messageId": msg_id,
                    }),
                );
                self.trace
                    .checkpoints
                    .mark_terminal(&run_id, cp_status, now_epoch_ms());
                if let Some(ref mid) = msg_id {
                    self.hooks
                        .emit(HookEvent::TurnCommitted {
                            session_id: session_id.clone(),
                            run_id: run_id.clone(),
                            message_id: mid.clone(),
                        })
                        .await;
                    if !doom_tripped {
                        self.memory_extractor.spawn_after_turn(
                            session_id.clone(),
                            mid.clone(),
                            spec.user_source.clone(),
                            resolved.workspace_id.clone(),
                            resolved.provider.clone(),
                            resolved.model.clone(),
                        );
                    }
                }
                self.clear_live_reply(&session_id);
                let _ = self.events_tx.send(ServerEvent::DisplayEnded {
                    session_id: session_id.clone(),
                    reply_id: Some(final_reply_id.clone()),
                });
                let term_kind = if doom_tripped {
                    mio_model::terminal_kind::FAILED.to_string()
                } else {
                    mio_model::terminal_kind::COMPLETED.to_string()
                };
                let _ = self.events_tx.send(ServerEvent::Terminal {
                    session_id,
                    run_id,
                    kind: term_kind,
                    reply_id: Some(final_reply_id),
                    message: doom_tripped.then(|| "检测到重复失败循环，已安全熔断".to_string()),
                });
                TurnOutcome {
                    state: run_state,
                    result_message_id: msg_id,
                    failure_code: doom_tripped.then(|| "doom_loop_tripped".to_string()),
                }
            }
            Err(AgentLoopError::Cancelled) => {
                if should_discard() {
                    // 删除会话触发的强制退场：跳过半成品落库、turn/end 轨迹、检查点更新与记忆提炼，杜绝 SQLite FK 报错与孤儿 Sidecar
                    return self.discard_cancelled_turn(&session_id);
                }
                // 非取消落盘路径（对齐 Kotlin NonCancellable）：只要已吐出内容，必须安全落库至当前活动分段 ID
                let msg_id = self
                    .persist_partial_if_any(
                        &spec,
                        &final_reply_id,
                        segment_switched,
                        &resolved.model.id,
                        &shared_applier,
                    )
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
                    reply_id: Some(final_reply_id.clone()),
                });
                let _ = self.events_tx.send(ServerEvent::Terminal {
                    session_id: session_id.clone(),
                    run_id: run_id.clone(),
                    kind: mio_model::terminal_kind::CANCELLED.to_string(),
                    reply_id: Some(final_reply_id),
                    message: None,
                });
                self.hooks
                    .emit(HookEvent::TurnAfter {
                        session_id,
                        run_id,
                        state: "CANCELLED".to_string(),
                        candidate_text: String::new(),
                    })
                    .await;
                TurnOutcome {
                    state: "CANCELLED",
                    result_message_id: msg_id,
                    failure_code: Some("cancelled".to_string()),
                }
            }
            Err(err) => {
                if should_discard() {
                    return self.discard_cancelled_turn(&session_id);
                }
                let msg = err.to_string();
                let msg_id = self
                    .persist_partial_if_any(
                        &spec,
                        &final_reply_id,
                        segment_switched,
                        &resolved.model.id,
                        &shared_applier,
                    )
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
                    reply_id: Some(final_reply_id.clone()),
                });
                let _ = self.events_tx.send(ServerEvent::Terminal {
                    session_id: session_id.clone(),
                    run_id: run_id.clone(),
                    kind: mio_model::terminal_kind::FAILED.to_string(),
                    reply_id: Some(final_reply_id),
                    message: Some(msg.clone()),
                });
                self.hooks
                    .emit(HookEvent::TurnError {
                        session_id: session_id.clone(),
                        run_id: run_id.clone(),
                        error: msg.clone(),
                    })
                    .await;
                self.hooks
                    .emit(HookEvent::TurnAfter {
                        session_id,
                        run_id,
                        state: "FAILED".to_string(),
                        candidate_text: String::new(),
                    })
                    .await;
                TurnOutcome {
                    state: "FAILED",
                    result_message_id: msg_id,
                    failure_code: Some(msg),
                }
            }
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
        self.goals.update_live_view(session_id, live.clone());
        let _ = self.events_tx.send(ServerEvent::LiveState {
            session_id: session_id.to_string(),
            running,
            live,
            goal: self.goals.get(session_id).map(|g| g.to_json()),
        });
    }

    fn discard_cancelled_turn(&self, session_id: &str) -> TurnOutcome {
        self.clear_live_reply(session_id);
        TurnOutcome {
            state: "CANCELLED",
            result_message_id: None,
            failure_code: Some("cancelled".to_string()),
        }
    }

    fn clear_live_reply(&self, session_id: &str) {
        {
            let mut guard = self.live_state.lock().expect("live_state lock poisoned");
            guard.clear();
        }
        self.goals.update_live_view(session_id, None);
        let _ = self.events_tx.send(ServerEvent::LiveState {
            session_id: session_id.to_string(),
            running: false,
            live: None,
            goal: self.goals.get(session_id).map(|g| g.to_json()),
        });
    }
}

pub(super) fn encode_stats_json(
    usage: WireTokenUsage,
    last_usage: WireTokenUsage,
    stats: GenerationStats,
) -> String {
    serde_json::to_string(&json!({
        "usage": usage,
        "lastUsage": last_usage,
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
