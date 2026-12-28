//! 工具批执行引擎：
//! - 强准入闸门：仅放行本轮已提供给模型（或经 `search_tools` / `skill` 揭示）的工具，拒绝模型凭猜名越权直调；
//! - 外层超时保护：默认 120s、显式长等待工具 330s、`agent_run` 豁免，杜绝单个工具卡死整轮；
//! - 并发只读批 + 写操作串行屏障：连续 2+ 个无副作用只读工具按 `Semaphore(6)` 并发执行，结果严格按原序回灌；
//! - 后台定时任务无在线宿主时对需审批写操作快速失败，避免无人值守永久死等。

use super::ports::DbChatPorts;
use super::target::{build_tool_image_message, summarize_tool_args, truncate_event_preview};
use super::now_epoch_ms;
use futures_util::future::join_all;
use mio_agent::{AgentLoopError, HookEvent, HookVerdict, ToolBatchOutput, ToolOutcome};
use mio_llm::{PromptMessage, ToolCall};
use mio_model::{
    classify_tool_port, classify_tool_sub_target, flow_modules, flow_phase, flow_ports,
    message_source, ChatMessagePart, ToolAccess, ToolExecutionMode,
};
use mio_session::FlowMeta;
use mio_tools::{ToolCallContext, ToolResult};
use serde_json::json;
use std::collections::HashSet;
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::Semaphore;
use tokio_util::sync::CancellationToken;

pub(crate) const MAX_CONCURRENT_READ_TOOLS: usize = 6;
pub(crate) const DEFAULT_TOOL_TIMEOUT_SECS: u64 = 120;
pub(crate) const LONG_WAIT_TOOL_TIMEOUT_SECS: u64 = 330;
/// 取消触发后给予观察 `CancellationToken` 的工具（如 `workenv_shell` 杀子进程树/收口后台作业、MCP `tasks/cancel`）的有界协作收尾窗口。
pub(crate) const COOPERATIVE_CANCEL_GRACE: Duration = Duration::from_secs(3);

/// 为工具分发提供外层兜底超时（单源委托 `mio_tools::tool_timeout_class`；`agent_run` 豁免，已移除历史幽灵 `"job_wait"`）。
pub(crate) fn outer_tool_timeout(tool_name: &str) -> Option<Duration> {
    match mio_tools::tool_timeout_class(tool_name) {
        mio_tools::ToolTimeoutClass::Exempt => None,
        mio_tools::ToolTimeoutClass::LongWait => {
            Some(Duration::from_secs(LONG_WAIT_TOOL_TIMEOUT_SECS))
        }
        mio_tools::ToolTimeoutClass::Default => Some(Duration::from_secs(DEFAULT_TOOL_TIMEOUT_SECS)),
    }
}

/// 判定单个工具调用是否可纳入无副作用并发只读批：
/// 仅当工具已注册且 `access() == ToolAccess::Read && effective_execution_mode() == ToolExecutionMode::Parallel` 时并发；
/// 所有写/改/终端工具、`Exclusive` 只读工具与外部/未知工具一律作为串行屏障。
pub(crate) fn is_parallel_safe_read_tool(ports: &DbChatPorts, name: &str) -> bool {
    ports.tools.get(name).is_some_and(|t| {
        t.access() == ToolAccess::Read
            && t.effective_execution_mode() == ToolExecutionMode::Parallel
            && mio_tools::descriptor_for_tool(name).is_none_or(|_| {
                mio_tools::tool_occupancy(name) == mio_tools::ToolOccupancy::ForegroundParallel
                    && mio_tools::tool_resource_lock(name) == mio_tools::ToolResourceLock::None
            })
    })
}

struct ExecutedCall {
    call: ToolCall,
    tool_result: ToolResult,
    duration_ms: i64,
    final_status: mio_model::ToolCallStatus,
    saved_screenshot: bool,
}

/// 后台无人值守定时任务无在线客户端时，对需交互审批的工具快速失败，避免永久死等。
pub(crate) fn check_headless_schedule_approval_block(
    interactions: &mio_tools::InteractionHub,
    events_tx: &tokio::sync::broadcast::Sender<mio_model::ServerEvent>,
    session_id: &str,
    tool_name: &str,
    access: ToolAccess,
    remember: Option<&(String, String)>,
    is_schedule_run: bool,
) -> Result<(), String> {
    if is_schedule_run
        && events_tx.receiver_count() == 0
        && interactions.would_wait_for_approval(session_id, access, remember)
    {
        return Err(format!(
            "后台无人值守任务无在线客户端响应审批，已自动拒绝执行 {tool_name}。"
        ));
    }
    Ok(())
}

impl DbChatPorts {
    pub(super) fn check_headless_approval_block(
        &self,
        tool_name: &str,
        access: ToolAccess,
        remember: Option<&(String, String)>,
    ) -> Result<(), String> {
        check_headless_schedule_approval_block(
            &self.interactions,
            &self.events_tx,
            &self.spec.session_id,
            tool_name,
            access,
            remember,
            self.spec.user_source == message_source::SCHEDULE,
        )
    }

    fn is_tool_offered_now(&self, base_offered: &HashSet<String>, name: &str) -> bool {
        base_offered.contains(name)
    }

    pub(super) async fn execute_tools_batch(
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

        let mut offered: HashSet<String> = self
            .active_tool_definitions()
            .await
            .into_iter()
            .map(|d| d.name)
            .collect();
        let mut offered_reveal_rev = self.tool_reveal.revision(&self.spec.session_id);

        let mut outcomes = Vec::with_capacity(calls.len());
        let mut messages = Vec::with_capacity(calls.len());
        let mut pending_image_messages: Vec<PromptMessage> = Vec::new();
        let supports_image_input = self.model.input_modalities.is_empty()
            || self
                .model
                .input_modalities
                .contains(&mio_model::Modality::Image);
        let mut total_result_bytes: i64 = 0;

        let sem = Arc::new(Semaphore::new(MAX_CONCURRENT_READ_TOOLS));
        let mut idx = 0usize;
        while idx < calls.len() {
            if cancel.is_cancelled() {
                return Err(AgentLoopError::Cancelled);
            }
            // 同批中若前序串行工具（如 Exclusive 的 search_tools / skill）推进了揭示版本号，
            // 立刻按 resolve_tool_visibility 单源重算 offered，既支持同批揭示即调，又杜绝绕过禁用组。
            let cur_reveal_rev = self.tool_reveal.revision(&self.spec.session_id);
            if cur_reveal_rev != offered_reveal_rev {
                offered = self
                    .active_tool_definitions()
                    .await
                    .into_iter()
                    .map(|d| d.name)
                    .collect();
                offered_reveal_rev = cur_reveal_rev;
            }
            // 收集连续可并发只读段（>= 2 个时并发执行；单个或写/外部工具作串行屏障）
            let run_start = idx;
            while idx < calls.len() && is_parallel_safe_read_tool(self, &calls[idx].name) {
                idx += 1;
            }
            let executed_slice: Vec<ExecutedCall> = if idx - run_start >= 2 {
                let futs = calls[run_start..idx].iter().map(|call| {
                    let sem_c = Arc::clone(&sem);
                    let cancel_c = cancel.clone();
                    let call_c = call.clone();
                    let offered_ref = &offered;
                    async move {
                        let _permit = tokio::select! {
                            biased;
                            _ = cancel_c.cancelled() => return Err(AgentLoopError::Cancelled),
                            p = sem_c.acquire_owned() => p.ok(),
                        };
                        self.execute_single_tool(step, call_c, offered_ref, cancel_c)
                            .await
                    }
                });
                let results = join_all(futs).await;
                if cancel.is_cancelled() {
                    return Err(AgentLoopError::Cancelled);
                }
                let mut out = Vec::with_capacity(results.len());
                for r in results {
                    out.push(r?);
                }
                out
            } else {
                if idx == run_start {
                    idx += 1;
                }
                let mut out = Vec::with_capacity(idx - run_start);
                for call in &calls[run_start..idx] {
                    out.push(
                        self.execute_single_tool(step, call.clone(), &offered, cancel.clone())
                            .await?,
                    );
                }
                out
            };

            if cancel.is_cancelled() {
                return Err(AgentLoopError::Cancelled);
            }
            for exec in executed_slice {
                let ExecutedCall {
                    call,
                    tool_result,
                    duration_ms: tool_dur_ms,
                    final_status,
                    saved_screenshot,
                } = exec;
                total_result_bytes += tool_result.text.len() as i64;
                let mut patches = Vec::new();
                {
                    let mut guard = self.applier.lock().expect("applier lock poisoned");
                    guard.record_tool_duration(tool_dur_ms);
                    if let Some(p) = guard.apply_tool_result_with_status(
                        &call.id,
                        &call.name,
                        &tool_result.text,
                        final_status,
                        tool_result.background_job_id.as_deref(),
                    ) {
                        patches.push(p);
                    }
                    for (path, description) in &tool_result.deliverables {
                        patches.push(guard.append_part(ChatMessagePart::Deliverable {
                            path: path.clone(),
                            description: description.clone(),
                        }));
                    }
                    if let Some(mcp_part) = tool_result.mcp_app.clone() {
                        patches.push(guard.append_part(mcp_part));
                    }
                }
                if !patches.is_empty() {
                    self.emit_patches(patches);
                }

                self.emit_tool_mutation_invalidate(&call.name, saved_screenshot, tool_result.is_error);
                outcomes.push(ToolOutcome {
                    call_id: call.id.clone(),
                    tool_name: call.name.clone(),
                    text: tool_result.text.clone(),
                    is_error: tool_result.is_error,
                    required_receipt_id: tool_result.required_receipt_id.clone(),
                });
                messages.push(PromptMessage::tool_result(
                    call.id.clone(),
                    call.name.clone(),
                    tool_result.text,
                ));
                if supports_image_input && !tool_result.model_images.is_empty() {
                    if let Some(img_msg) = build_tool_image_message(
                        &call.name,
                        tool_result.model_images,
                        self.media_resolver.host_image_encoder(),
                    )
                    .await
                    {
                        pending_image_messages.push(img_msg);
                    }
                }
            }
        }
        messages.extend(pending_image_messages);
        // 工具批落盘后立即检查并广播新增生图/生视频成品信号，确保 TG/QQ 等外部渠道绝不漏收工具产物
        self.emit_unseen_output_ready(String::new()).await;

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

    async fn execute_single_tool(
        &self,
        step: u32,
        call: ToolCall,
        offered: &HashSet<String>,
        cancel: CancellationToken,
    ) -> Result<ExecutedCall, AgentLoopError> {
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

        let mut explicit_status: Option<mio_model::ToolCallStatus> = None;
        let mut saved_screenshot = false;
        let mut tool_result = if !self.is_tool_offered_now(offered, &call.name) {
            explicit_status = Some(mio_model::ToolCallStatus::Denied);
            ToolResult::err(format!(
                "工具 '{}' 未在本会话当前工具集中开放；如需使用请先调用 search_tools 检索或在会话设置中开启对应工具组。",
                call.name
            ))
        } else {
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
            if cancel.is_cancelled() {
                return Err(AgentLoopError::Cancelled);
            }

            if let HookVerdict::Block(reason) = verdict {
                explicit_status = Some(mio_model::ToolCallStatus::Denied);
                ToolResult::err(format!("插件钩子已拦截工具调用：{reason}"))
            } else {
                let effective_args = match verdict {
                    HookVerdict::Modify(serde_json::Value::Object(m)) => m,
                    _ => call.arguments.clone(),
                };
                match self.tools.get(&call.name) {
                    None => {
                        let (ext_res, ext_status) = self
                            .invoke_external_tool(&call.id, &call.name, &effective_args, cancel.clone())
                            .await?;
                        explicit_status = ext_status;
                        ext_res
                    }
                    Some(tool) => {
                        if let Err(arg_err) =
                            mio_tools::validate_known_args(tool.as_ref(), &effective_args)
                        {
                            ToolResult::err(arg_err)
                        } else {
                        let access = tool.effective_access(&effective_args);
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
                        let approval = match self.check_headless_approval_block(
                            &call.name,
                            access,
                            remember.as_ref(),
                        ) {
                            Err(denied) => Err(denied),
                            Ok(()) => {
                                let needs_wait = self.interactions.would_wait_for_approval(
                                    &self.spec.session_id,
                                    access,
                                    remember.as_ref(),
                                );
                                if needs_wait {
                                    guard_flow.mark_waiting(&format!("等待权限裁决 · {}", call.name), None);
                                    if let Some(p) = self
                                        .applier
                                        .lock()
                                        .expect("applier lock poisoned")
                                        .set_tool_status(
                                            &call.id,
                                            &call.name,
                                            mio_model::ToolCallStatus::AwaitingApproval,
                                        )
                                    {
                                        self.emit_patches(vec![p]);
                                    }
                                }
                                self.interactions
                                    .check_and_approve(
                                        &self.spec.session_id,
                                        &call.name,
                                        access,
                                        display,
                                        remember,
                                        cancel.clone(),
                                    )
                                    .await
                            }
                        };
                        if cancel.is_cancelled() {
                            return Err(AgentLoopError::Cancelled);
                        }
                        match approval {
                            Err(denied) => {
                                guard_flow.finish_deny(Some(&format!("拒绝 · {}", call.name)), &denied);
                                explicit_status = Some(mio_model::ToolCallStatus::Denied);
                                ToolResult::err(denied)
                            }
                            Ok(()) => {
                                if let Some(p) = self
                                    .applier
                                    .lock()
                                    .expect("applier lock poisoned")
                                    .set_tool_status(
                                        &call.id,
                                        &call.name,
                                        mio_model::ToolCallStatus::Running,
                                    )
                                {
                                    self.emit_patches(vec![p]);
                                }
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
                                    privileged_files: self.tools.privileged_files(),
                                };
                                saved_screenshot = super::is_saved_screenshot_call(&call.name, &effective_args);
                                self.maybe_capture_turn_checkpoint(step, &call.name).await;
                                if cancel.is_cancelled() {
                                    return Err(AgentLoopError::Cancelled);
                                }
                                let res = run_with_outer_timeout(
                                    &call.name,
                                    tool.invoke(&effective_args, &ctx),
                                    &cancel,
                                )
                                .await?;
                                if cancel.is_cancelled() {
                                    return Err(AgentLoopError::Cancelled);
                                }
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
            }
        };

        if call.name != "read_tool_output" {
            if let Some((spill_id, notice)) =
                self.tool_spills
                    .maybe_spill(&self.spec.session_id, &call.name, &tool_result.text)
            {
                tool_result.text = notice;
                if spill_id.is_some() {
                    self.tool_reveal
                        .reveal(&self.spec.session_id, &["read_tool_output".to_string()]);
                }
            }
        }

        let duration_ms = (now_epoch_ms() - tool_started_ms).max(0);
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
                "durationMs": duration_ms,
                "resultChars": tool_result.text.len(),
                "preview": result_preview,
            }),
        );

        self.emit_tool_after_hooks(&call, &tool_result).await;

        let final_status = if let Some(st) = explicit_status {
            st
        } else if tool_result.background_job_id.is_some() {
            mio_model::ToolCallStatus::Backgrounded
        } else if tool_result.is_error {
            if tool_result.text.contains("执行超过外层兜底超时") {
                mio_model::ToolCallStatus::TimedOut
            } else {
                mio_model::ToolCallStatus::Failed
            }
        } else {
            mio_model::ToolCallStatus::Succeeded
        };

        Ok(ExecutedCall {
            call,
            tool_result,
            duration_ms,
            final_status,
            saved_screenshot,
        })
    }
}

pub(super) async fn run_with_outer_timeout<F>(
    tool_name: &str,
    fut: F,
    cancel: &CancellationToken,
) -> Result<ToolResult, AgentLoopError>
where
    F: std::future::Future<Output = ToolResult>,
{
    if cancel.is_cancelled() {
        return Err(AgentLoopError::Cancelled);
    }
    let run_fut = async move {
        match outer_tool_timeout(tool_name) {
            None => fut.await,
            Some(limit) => match tokio::time::timeout(limit, fut).await {
                Ok(res) => res,
                Err(_) => ToolResult::err(format!(
                    "工具 '{}' 执行超过外层兜底超时（{}s），已中止以防拖死回合。",
                    tool_name,
                    limit.as_secs()
                )),
            },
        }
    };
    tokio::pin!(run_fut);
    tokio::select! {
        biased;
        _ = cancel.cancelled() => {
            // 有界协作收尾：让工具完成子进程树强杀、后台作业状态落定与事件广播，再统一返回 Cancelled。
            let _ = tokio::time::timeout(COOPERATIVE_CANCEL_GRACE, &mut run_fut).await;
            Err(AgentLoopError::Cancelled)
        }
        res = &mut run_fut => {
            if cancel.is_cancelled() {
                Err(AgentLoopError::Cancelled)
            } else {
                Ok(res)
            }
        }
    }
}

impl super::ChatTurnRunner {
    pub(super) async fn persist_partial_if_any(
        &self,
        spec: &super::TurnSpec,
        active_reply_id: &str,
        segment_switched: bool,
        model_id: &str,
        applier: &Arc<std::sync::Mutex<mio_agent::RoundStreamApplier>>,
    ) -> Option<String> {
        let (parts, created_at, stats_json) = {
            let mut guard = applier.lock().expect("applier lock poisoned");
            if guard.parts().is_empty() {
                return None;
            }
            guard.mark_interrupted();
            let now = now_epoch_ms();
            let (usage, stats) = guard.current_stats(now);
            let last_usage = guard.last_wire_usage();
            let mut done_parts = guard.snapshot_parts_for_persist();
            crate::bg_receipts::reconcile_background_tool_parts(&self.processes, &mut done_parts);
            // 取消/异常中断时按状态机精准收口未完成工具卡，绝不把断流/取消洗白成空白成功态，也不误杀已转后台的健康作业
            for p in &mut done_parts {
                if let ChatMessagePart::Tool {
                    content,
                    running,
                    status,
                    ..
                } = p
                {
                    let eff = mio_model::ToolCallStatus::effective(*status, *running);
                    match eff {
                        mio_model::ToolCallStatus::StreamingArgs => {
                            *status = Some(mio_model::ToolCallStatus::Interrupted);
                            *running = false;
                            if content.trim().is_empty() {
                                *content = "流式生成中断，未执行".to_string();
                            }
                        }
                        mio_model::ToolCallStatus::AwaitingApproval
                        | mio_model::ToolCallStatus::Running => {
                            *status = Some(mio_model::ToolCallStatus::Cancelled);
                            *running = false;
                            if content.trim().is_empty() {
                                *content = "执行已取消".to_string();
                            }
                        }
                        mio_model::ToolCallStatus::Backgrounded => {
                            *status = Some(mio_model::ToolCallStatus::Backgrounded);
                            *running = true;
                        }
                        terminal => {
                            *status = Some(terminal);
                            *running = false;
                        }
                    }
                }
            }
            (
                done_parts,
                guard.started_at_ms(),
                super::encode_stats_json(usage, last_usage, stats),
            )
        };
        let finished_at = Some(now_epoch_ms());
        let db = self.db.clone();
        let sid = spec.session_id.clone();
        let rid = active_reply_id.to_string();
        let mid = model_id.to_string();
        let slot = (!segment_switched).then(|| spec.target_slot_id.clone()).flatten();

        match db
            .run_blocking(move |d| {
                // 纵深防线：若会话行已先被删除则静默放弃落盘，杜绝 SQLite FOREIGN KEY 报错
                if d.get_session(&sid)?.is_none() {
                    return Ok(None);
                }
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
                .map(Some)
            })
            .await
        {
            Ok(Some((saved, versions))) => {
                let _ = self.events_tx.send(mio_model::ServerEvent::Invalidate {
                    scope: mio_model::invalidate_scopes::MESSAGES.to_string(),
                    id: Some(spec.session_id.clone()),
                    reply_id: Some(active_reply_id.to_string()),
                    message: Some(saved.clone()),
                    versions: Some(versions),
                });
                Some(saved.id)
            }
            Ok(None) => None,
            Err(e) => {
                tracing::error!(error = %e, "取消/异常中断后保存半成品回复失败");
                None
            }
        }
    }

    pub(super) async fn finish_with_error(
        &self,
        spec: &super::TurnSpec,
        message: String,
    ) -> super::TurnOutcome {
        let trace_reason = if message.contains("拦截") {
            "blocked"
        } else {
            "failed"
        };
        self.trace.record_event_async(
            spec.session_id.clone(),
            "turn/end",
            json!({
                "runId": spec.run_id,
                "reason": trace_reason,
                "error": message,
            }),
        );
        self.clear_live_reply(&spec.session_id);
        let _ = self.events_tx.send(mio_model::ServerEvent::DisplayFailed {
            session_id: spec.session_id.clone(),
            message: message.clone(),
            run_id: Some(spec.run_id.clone()),
        });
        let _ = self.events_tx.send(mio_model::ServerEvent::DisplayEnded {
            session_id: spec.session_id.clone(),
            reply_id: Some(spec.reply_id.clone()),
        });
        let _ = self.events_tx.send(mio_model::ServerEvent::Terminal {
            session_id: spec.session_id.clone(),
            run_id: spec.run_id.clone(),
            kind: mio_model::terminal_kind::FAILED.to_string(),
            reply_id: Some(spec.reply_id.clone()),
            message: Some(message.clone()),
        });
        self.hooks
            .emit(HookEvent::TurnError {
                session_id: spec.session_id.clone(),
                run_id: spec.run_id.clone(),
                error: message.clone(),
            })
            .await;
        self.hooks
            .emit(HookEvent::TurnAfter {
                session_id: spec.session_id.clone(),
                run_id: spec.run_id.clone(),
                state: "FAILED".to_string(),
                candidate_text: String::new(),
            })
            .await;
        super::TurnOutcome {
            state: "FAILED",
            result_message_id: None,
            failure_code: Some(message),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn outer_tool_timeout_exempts_subagent_and_gives_long_wait_tools_330s() {
        assert!(outer_tool_timeout("agent_run").is_none());
        assert_eq!(outer_tool_timeout("workenv_shell"), Some(Duration::from_secs(330)));
        assert_eq!(outer_tool_timeout("workenv_process"), Some(Duration::from_secs(330)));
        assert_eq!(outer_tool_timeout("browser_wait"), Some(Duration::from_secs(330)));
        assert_eq!(outer_tool_timeout("generate_video"), Some(Duration::from_secs(330)));
        // 反例：历史幽灵工具 job_wait 已移除，回落 120s 默认超时
        assert_eq!(outer_tool_timeout("job_wait"), Some(Duration::from_secs(120)));
        assert_eq!(outer_tool_timeout("workenv_read_file"), Some(Duration::from_secs(120)));
        assert_eq!(outer_tool_timeout("url_content"), Some(Duration::from_secs(120)));
    }

    #[tokio::test]
    async fn run_with_outer_timeout_grants_cooperative_teardown_grace_and_bounds_stuck_tools() {
        use std::sync::atomic::{AtomicBool, Ordering};

        // 1. 正例边界：观察 CancellationToken 的协作工具可在 3s 窗口内完成清理（如杀进程树）后返回 Cancelled
        let cancel = CancellationToken::new();
        let cleanup_done = Arc::new(AtomicBool::new(false));
        let cleanup_c = Arc::clone(&cleanup_done);
        let tok_c = cancel.clone();
        let trigger = cancel.clone();
        tokio::spawn(async move {
            tokio::time::sleep(Duration::from_millis(40)).await;
            trigger.cancel();
        });
        let res = run_with_outer_timeout(
            "workenv_shell",
            async move {
                tok_c.cancelled().await;
                tokio::time::sleep(Duration::from_millis(120)).await;
                cleanup_c.store(true, Ordering::SeqCst);
                ToolResult::err("cleaned")
            },
            &cancel,
        )
        .await;
        assert!(matches!(res, Err(AgentLoopError::Cancelled)));
        assert!(
            cleanup_done.load(Ordering::SeqCst),
            "cooperative tool must be allowed to finish cleanup before Cancelled returns"
        );

        // 2. 反例：预取消令牌绝不轮询工具 Future
        let pre = CancellationToken::new();
        pre.cancel();
        let polled = Arc::new(AtomicBool::new(false));
        let polled_c = Arc::clone(&polled);
        let pre_res = run_with_outer_timeout(
            "workenv_shell",
            async move {
                polled_c.store(true, Ordering::SeqCst);
                ToolResult::ok("should-not-run")
            },
            &pre,
        )
        .await;
        assert!(matches!(pre_res, Err(AgentLoopError::Cancelled)));
        assert!(!polled.load(Ordering::SeqCst));

        // 3. 反例：不响应取消的卡死工具在 3s 有界协作窗口到期后必被强行 drop（触发 RAII Drop 守卫）并返回 Cancelled
        struct DropFlag(Arc<AtomicBool>);
        impl Drop for DropFlag {
            fn drop(&mut self) {
                self.0.store(true, Ordering::SeqCst);
            }
        }
        let stuck_cancel = CancellationToken::new();
        let stuck_trigger = stuck_cancel.clone();
        tokio::spawn(async move {
            tokio::time::sleep(Duration::from_millis(30)).await;
            stuck_trigger.cancel();
        });
        let dropped = Arc::new(AtomicBool::new(false));
        let guard = DropFlag(Arc::clone(&dropped));
        let t_stuck = std::time::Instant::now();
        let stuck_res = run_with_outer_timeout(
            "workenv_shell",
            async move {
                let _hold = guard;
                std::future::pending::<ToolResult>().await
            },
            &stuck_cancel,
        )
        .await;
        assert!(matches!(stuck_res, Err(AgentLoopError::Cancelled)));
        assert!(dropped.load(Ordering::SeqCst), "stuck future must be dropped after grace cutoff");
        assert!(
            t_stuck.elapsed() < Duration::from_secs(5),
            "grace cutoff must stay bounded: {:?}",
            t_stuck.elapsed()
        );
    }

    #[tokio::test]
    async fn persist_partial_if_any_skips_deleted_session_without_fk_error_and_saves_live_session() {
        let dir = std::env::temp_dir().join(format!(
            "mio-persist-partial-{}",
            uuid::Uuid::new_v4()
        ));
        std::fs::create_dir_all(&dir).unwrap();
        let db = mio_db::MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let kernel = crate::AgentKernel::with_data_dir(db.clone(), dir.clone());
        let runner = crate::ChatTurnRunner {
            db: kernel.db().clone(),
            llm: mio_llm::LlmClient::default(),
            retry_config: mio_llm::LlmRetryConfig::default(),
            events_tx: kernel.events_sender().clone(),
            live_state: Arc::new(std::sync::Mutex::new(crate::ActiveReplyState::default())),
            inbox: mio_agent::SessionInbox::new(),
            processes: kernel.processes.clone(),
            tools: kernel.tools().clone(),
            tool_reveal: kernel.tool_reveal.clone(),
            context_views: kernel.context_views.clone(),
            tool_spills: kernel.tool_spills.clone(),
            goals: kernel.goals.clone(),
            tool_descriptions: kernel.tool_descriptions.clone(),
            interactions: kernel.interactions.clone(),
            workspaces: kernel.workspaces.clone(),
            workenvs: kernel.workenvs.clone(),
            skills: kernel.skills.clone(),
            knowledge_pipeline: kernel.knowledge_pipeline.clone(),
            memory: kernel.memory.clone(),
            memory_extractor: kernel.memory_extractor.clone(),
            trace: kernel.trace.clone(),
            hooks: kernel.hooks.clone(),
            mcp_runtime: kernel.mcp_runtime.clone(),
            plugins: kernel.plugins.clone(),
            plugin_runtime: kernel.plugin_runtime.clone(),
            user_profile: kernel.user_profile.clone(),
            media_resolver: kernel.media_resolver(),
        };

        let make_applier = || {
            Arc::new(std::sync::Mutex::new(mio_agent::RoundStreamApplier::new(vec![
                ChatMessagePart::Text {
                    content: "半成品内容".into(),
                },
                ChatMessagePart::Tool {
                    name: "workenv_shell".into(),
                    arguments: r#"{"command":"echo hi"}"#.into(),
                    content: String::new(),
                    running: true,
                    tool_call_id: Some("tc-1".into()),
                    thought_signature: None,
                    status: Some(mio_model::ToolCallStatus::Running),
                    job_id: None,
                },
            ])))
        };

        // 反例：会话行已删除时 persist_partial_if_any 必须直接返回 None 且绝不触发 SQLite FK 报错
        let deleted_spec = crate::TurnSpec {
            session_id: "session-already-deleted".into(),
            run_id: "run-del".into(),
            reply_id: "rep-del".into(),
            user_message_id: None,
            user_parts: None,
            user_source: "user".into(),
            target_slot_id: None,
            truncate_after_message_id: None,
            max_steps: None,
            turn_config_override: None,
            automation_task_id: None,
        };
        assert!(runner
            .persist_partial_if_any(&deleted_spec, "rep-del", false, "m-1", &make_applier())
            .await
            .is_none());

        // 正例边界：存活会话必须落盘半成品且把未完成工具的 running 置为 false
        let live_session = kernel
            .create_session(&mio_model::NewChatDto::default())
            .await
            .unwrap();
        let live_spec = crate::TurnSpec {
            session_id: live_session.id.clone(),
            run_id: "run-live".into(),
            reply_id: "rep-live".into(),
            user_message_id: None,
            user_parts: None,
            user_source: "user".into(),
            target_slot_id: None,
            truncate_after_message_id: None,
            max_steps: None,
            turn_config_override: None,
            automation_task_id: None,
        };
        let saved_id = runner
            .persist_partial_if_any(&live_spec, "rep-live", false, "m-1", &make_applier())
            .await
            .expect("live session partial reply must persist");
        let tl = db.get_timeline(&live_session.id).unwrap();
        let msg = tl.messages.iter().find(|m| m.id == saved_id).unwrap();
        assert!(msg.parts.iter().any(|p| matches!(
            p,
            ChatMessagePart::Tool { name, running: false, .. } if name == "workenv_shell"
        )));
        let _ = std::fs::remove_dir_all(&dir);
    }
}
