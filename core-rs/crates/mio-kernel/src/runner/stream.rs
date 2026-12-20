//! 单步 LLM 流式推理驱动、LiveState 推送、PartPatch 增量广播与网络/步级轨迹记录。

use super::flow_probes::finish_flows_err;
use super::now_epoch_ms;
use super::ports::DbChatPorts;
use crate::compressor::ChildCancelGuard;
use crate::job_goal_tools::GoalStore;
use crate::runner::ActiveReplyState;
use mio_agent::{AgentLoopError, AgentStepResult, HookEvent};
use mio_llm::{ChatStreamRequest, HttpWireTrace, PromptMessage, SharedWireTrace};
use mio_model::{
    flow_modules, flow_phase, flow_ports, resolve_model_thinking_extra_body,
    resolve_native_web_search, resolve_video_input, LiveViewDto, PartPatch, RetryDto, ServerEvent,
};
use mio_session::{FlowGuard, FlowMeta};
use serde_json::json;
use std::collections::BTreeMap;
use std::sync::{Arc, Mutex};
use tokio::sync::{broadcast, mpsc};
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

impl DbChatPorts {
    pub(super) async fn run_llm_request_with_tools(
        &self,
        step: u32,
        messages: &[PromptMessage],
        cancel: CancellationToken,
        allow_tools: bool,
    ) -> Result<AgentStepResult, AgentLoopError> {
        let (before_text_len, before_tool_count) = {
            let g = self.applier.lock().expect("applier lock poisoned");
            (g.text().len(), g.tool_calls().len())
        };
        let initial = self
            .run_llm_request_once(step, messages, cancel.clone(), allow_tools, false)
            .await;
        let Err(AgentLoopError::Failed(err_str)) = initial else {
            return initial;
        };
        if cancel.is_cancelled() {
            return Err(AgentLoopError::Cancelled);
        }

        // 0. 服务端状态链窄错误 1-shot 无状态全量回退（仅限锚点失效 400/404 且未吐出任何可见增量）
        let saw_visible_delta = {
            let g = self.applier.lock().expect("applier lock poisoned");
            g.text().len() > before_text_len || g.tool_calls().len() > before_tool_count
        };
        if !saw_visible_delta && super::dialect_prep::is_server_state_eviction_error(&err_str) {
            tracing::warn!(
                session_id = %self.spec.session_id,
                error = %err_str,
                "检测到服务端状态链锚点失效，执行 1-shot 无状态全量回退"
            );
            return self
                .run_llm_request_once(step, messages, cancel.clone(), allow_tools, true)
                .await;
        }

        // 1. 图像不支持 / 过大响应式恢复：自动卸载历史图片后重试一次并冻结前缀
        if super::target::is_image_error(&err_str) {
            if let Some(rewritten) = super::target::offload_images_from_messages(messages) {
                tracing::warn!(session_id = %self.spec.session_id, error = %err_str, "检测到模型拒绝图像载荷，自动卸载历史图片并重试");
                let mut retried = self
                    .run_llm_request_once(step, &rewritten, cancel.clone(), allow_tools, true)
                    .await?;
                retried.rewritten_messages = Some(rewritten);
                return Ok(retried);
            }
        }

        // 2. 上下文溢出响应式恢复：激进遮蔽工具输出（无可遮蔽时先按安全工具边界裁剪最旧历史）+ 同模型 KV 复用内联压缩后重试一次
        if super::target::is_context_overflow_error(&err_str) {
            let masked = super::target::force_mask_tool_messages(messages);
            let fallback = masked
                .or_else(|| super::target::trim_oldest_history_at_safe_boundary(messages));
            let compacted = if let Some(candidate) = fallback.as_deref() {
                if !self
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
                        cancel.clone(),
                    )
                    .await
                    {
                        Ok(Some(c)) => {
                            if cancel.is_cancelled() {
                                return Err(AgentLoopError::Cancelled);
                            }
                            self.context_views
                                .record_compaction_success(&self.spec.session_id);
                            Some(c)
                        }
                        Ok(None) => {
                            if cancel.is_cancelled() {
                                return Err(AgentLoopError::Cancelled);
                            }
                            None
                        }
                        Err(comp_err) => {
                            if cancel.is_cancelled() {
                                return Err(AgentLoopError::Cancelled);
                            }
                            tracing::warn!(
                                session_id = %self.spec.session_id,
                                error = %comp_err,
                                "溢出恢复步内压缩失败，回退至遮蔽/裁剪结果重试"
                            );
                            self.context_views
                                .record_compaction_failure(&self.spec.session_id);
                            None
                        }
                    }
                } else {
                    None
                }
            } else {
                None
            };
            if cancel.is_cancelled() {
                return Err(AgentLoopError::Cancelled);
            }
            if let Some(rewritten) = compacted.or(fallback) {
                tracing::warn!(session_id = %self.spec.session_id, error = %err_str, "检测到上下文溢出，已完成应急压缩/遮蔽并重试");
                let mut retried = self
                    .run_llm_request_once(step, &rewritten, cancel.clone(), allow_tools, true)
                    .await?;
                retried.rewritten_messages = Some(rewritten);
                return Ok(retried);
            }
        }

        Err(AgentLoopError::Failed(err_str))
    }

    async fn run_llm_request_once(
        &self,
        step: u32,
        messages: &[PromptMessage],
        cancel: CancellationToken,
        allow_tools: bool,
        disable_server_state: bool,
    ) -> Result<AgentStepResult, AgentLoopError> {
        {
            let mut guard = self.applier.lock().expect("applier lock poisoned");
            guard.begin_step();
        }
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
        if let Err(err) = self.trace.checkpoints.save(&mio_model::RunCheckpoint {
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
        }) {
            tracing::warn!(
                session_id = %self.spec.session_id,
                run_id = %self.spec.run_id,
                step,
                error = %err,
                "保存步级检查点失败"
            );
        }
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
        if let Some(prompt_json) = prompt_json_opt {
            self.trace.record_prompt_snapshot_async(
                self.spec.session_id.clone(),
                self.spec.run_id.clone(),
                step,
                self.model.wire_id.clone(),
                messages.len(),
                prompt_json,
            );
        }

        let llm_flow = self.trace.flow.begin_meta(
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
            FlowMeta {
                session_id: Some(&self.spec.session_id),
                parent_session_id: self.parent_session_id.as_deref(),
                run_id: Some(&self.spec.run_id),
                from_port: Some(flow_ports::BUS_OUT),
                to_port: Some(flow_ports::LLM_REQUEST),
                sub_target: Some(self.provider.provider_type.as_db_str()),
                bytes: request_body_bytes,
                count: Some(messages.len() as i64),
                ..FlowMeta::default()
            },
        );
        let outgoing_messages = self
            .media_resolver
            .prepare_outgoing_messages(messages, &self.model.input_modalities)
            .await;
        let wire_trace: SharedWireTrace = Arc::new(Mutex::new(HttpWireTrace::default()));
        if cancel.is_cancelled() {
            drop(llm_flow);
            self.record_request_end(&req_id, step, req_started_ms, None, 0, &wire_trace, "CANCELLED", Some("cancelled"));
            return Err(AgentLoopError::Cancelled);
        }
        let has_videos = outgoing_messages.iter().any(|m| !m.videos.is_empty());
        let video_input_format = if has_videos {
            resolve_video_input(&self.provider, &self.model)
        } else {
            None
        };
        let native_web_search = resolve_native_web_search(&self.model, &self.provider);
        let tools = self.active_tool_definitions().await;
        let guarded_profile = super::dialect_prep::resolve_guarded_profile(
            &self.provider,
            &self.model,
            &outgoing_messages,
        );
        let server_state_resume =
            if !super::dialect_prep::should_attempt_server_state_resume(disable_server_state, step) {
                None
            } else {
                let chain_snapshot = self
                    .assembled_chain
                    .lock()
                    .map(|g| g.clone())
                    .unwrap_or_default();
                super::dialect_prep::try_resolve_server_state(
                    &guarded_profile,
                    &self.provider,
                    &self.model,
                    &chain_snapshot,
                    &outgoing_messages,
                    &tools,
                    req_started_ms,
                )
            };
        let anchor_prefix_ctx = if guarded_profile.supports_server_state
            && guarded_profile.server_state_mode == mio_model::ServerStateMode::ChainedIfEligible
        {
            Some((outgoing_messages.clone(), tools.clone()))
        } else {
            None
        };
        let req = ChatStreamRequest {
            messages: outgoing_messages,
            model_id: self.model.wire_id.clone(),
            provider: self.provider.clone(),
            max_tokens: self.model.max_output_tokens,
            tools,
            temperature: self.model.temperature,
            top_p: self.model.top_p,
            extra_body: resolve_model_thinking_extra_body(&self.model, &self.provider),
            extra_headers: BTreeMap::new(),
            video_input_format,
            native_web_search,
            disable_tool_calls: !allow_tools,
            stream: true,
            resolved_profile: Some(guarded_profile),
            server_state_resume,
        };

        let (prev_tool_count, prev_text_len, prev_parts_len) = {
            let guard = self.applier.lock().expect("applier lock poisoned");
            (guard.tool_calls().len(), guard.text().len(), guard.parts().len())
        };

        let (tx, mut rx) = mpsc::channel(128);
        let llm = self.llm.clone();
        let retry_cfg = self.retry_config.clone();
        let max_attempts = retry_cfg.max_retries + 1;
        let stream_cancel = cancel.child_token();
        let mut stream_guard = ChildCancelGuard::new(stream_cancel.clone());
        let (cancel_req, cancel_retry_check) = (stream_cancel.clone(), stream_cancel.clone());
        let (events_tx, live_state, goals) =
            (self.events_tx.clone(), self.live_state.clone(), self.goals.clone());
        let session_id = self.spec.session_id.clone();
        let parent_session_id_retry = self.parent_session_id.clone();
        let reply_id = self.active_reply_id();
        let run_id = self.spec.run_id.clone();
        let retry_flow_hub = self.trace.flow.clone();
        let wire_trace_for_task = wire_trace.clone();

        let stream_task = tokio::spawn(async move {
            llm.stream_with_retry_traced(
                &req,
                cancel_req,
                &retry_cfg,
                &tx,
                Some(wire_trace_for_task),
                |attempt, reason, delay| {
                    if cancel_retry_check.is_cancelled() {
                        return;
                    }
                    retry_flow_hub.emit_meta(
                        flow_modules::PROMPT,
                        flow_modules::LLM,
                        format!("第 {attempt}/{max_attempts} 次退避重试 · {reason}"),
                        flow_phase::WAIT,
                        FlowMeta {
                            session_id: Some(&session_id),
                            parent_session_id: parent_session_id_retry.as_deref(),
                            run_id: Some(&run_id),
                            from_port: Some(flow_ports::BUS_OUT),
                            to_port: Some(flow_ports::LLM_REQUEST),
                            sub_target: Some("retry"),
                            duration_ms: Some(delay.as_millis() as i64),
                            detail: Some(&reason),
                            ..FlowMeta::default()
                        },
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
                    publish_live_view_if_running(
                        &live_state,
                        &goals,
                        &events_tx,
                        &session_id,
                        &cancel_retry_check,
                        live,
                    );
                },
            )
            .await
        });

        let mut first_token_ms: Option<i64> = None;
        let mut streamed_bytes: i64 = 0;
        let mut thinking_bytes: i64 = 0;
        let mut reply_bytes: i64 = 0;
        let mut thinking_stream_flow: Option<FlowGuard> = None;
        let mut reply_stream_flow: Option<FlowGuard> = None;
        let mut last_output_kind: Option<&'static str> = None;

        while let Some(ev) = rx.recv().await {
            if cancel.is_cancelled() {
                drop(rx);
                shutdown_stream_task(&stream_cancel, stream_task).await;
                stream_guard.disarm();
                drop(thinking_stream_flow);
                drop(reply_stream_flow);
                drop(llm_flow);
                self.record_request_end(&req_id, step, req_started_ms, first_token_ms, streamed_bytes, &wire_trace, "CANCELLED", Some("cancelled"));
                return Err(AgentLoopError::Cancelled);
            }
            let out_kind = match &ev {
                mio_llm::ChatStreamEvent::ThinkingDelta(s) => {
                    let n = s.len() as i64;
                    streamed_bytes += n;
                    thinking_bytes += n;
                    Some("THINKING")
                }
                mio_llm::ChatStreamEvent::TextDelta(s) => {
                    let n = s.len() as i64;
                    streamed_bytes += n;
                    reply_bytes += n;
                    Some("REPLY")
                }
                mio_llm::ChatStreamEvent::ToolCallStart { .. }
                | mio_llm::ChatStreamEvent::ToolCallArgsDelta { .. }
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
                let elapsed_sec = ((now_epoch_ms() - req_started_ms).max(1) as f64) / 1000.0;
                if kind == "THINKING" {
                    let guard = thinking_stream_flow.get_or_insert_with(|| {
                        self.trace.flow.begin_meta(
                            flow_modules::LLM,
                            flow_modules::CLIENT,
                            "正在推送思考流",
                            FlowMeta {
                                session_id: Some(&self.spec.session_id),
                                parent_session_id: self.parent_session_id.as_deref(),
                                run_id: Some(&self.spec.run_id),
                                from_port: Some(flow_ports::LLM_THINKING),
                                to_port: Some(flow_ports::CLIENT_THINKING),
                                sub_target: Some("thinking_stream"),
                                ..FlowMeta::default()
                            },
                        )
                    });
                    let approx_tok = (thinking_bytes / 3).max(1);
                    let tps = (approx_tok as f64) / elapsed_sec;
                    let pulse_label = if tps > 0.1 {
                        format!("推送思考 · {tps:.1} tok/s")
                    } else {
                        "正在推送思考流".to_string()
                    };
                    guard.pulse(Some(&pulse_label), Some(thinking_bytes), Some(approx_tok));
                } else if kind == "REPLY" {
                    if let Some(tf) = thinking_stream_flow.take() {
                        tf.finish_ok(Some("思考流完成"), Some(thinking_bytes), None);
                    }
                    let guard = reply_stream_flow.get_or_insert_with(|| {
                        self.trace.flow.begin_meta(
                            flow_modules::LLM,
                            flow_modules::CLIENT,
                            "正在推送回复",
                            FlowMeta {
                                session_id: Some(&self.spec.session_id),
                                parent_session_id: self.parent_session_id.as_deref(),
                                run_id: Some(&self.spec.run_id),
                                from_port: Some(flow_ports::LLM_REPLY),
                                to_port: Some(flow_ports::CLIENT_REPLY),
                                sub_target: Some("text_stream"),
                                ..FlowMeta::default()
                            },
                        )
                    });
                    let approx_tok = (reply_bytes / 3).max(1);
                    let tps = (approx_tok as f64) / elapsed_sec;
                    let pulse_label = if tps > 0.1 {
                        format!("推送回复 · {tps:.1} tok/s")
                    } else {
                        "正在推送回复".to_string()
                    };
                    guard.pulse(Some(&pulse_label), Some(reply_bytes), Some(approx_tok));
                } else if kind == "TOOL" {
                    if let Some(tf) = thinking_stream_flow.take() {
                        tf.finish_ok(Some("思考流完成"), Some(thinking_bytes), None);
                    }
                    if let Some(rf) = reply_stream_flow.take() {
                        rf.finish_ok(Some("回复片段完成"), Some(reply_bytes), None);
                    }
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
                            reply_id: Some(self.active_reply_id()),
                            usage,
                            stats,
                        });
                    }
                }
                Err(msg) => {
                    drop(rx);
                    shutdown_stream_task(&stream_cancel, stream_task).await;
                    stream_guard.disarm();
                    let interrupt_patches = {
                        let mut guard = self.applier.lock().expect("applier lock poisoned");
                        guard.finalize_interrupted_streaming_tools(&format!("流式生成中断，未执行：{msg}"))
                    };
                    if !interrupt_patches.is_empty() {
                        self.emit_patches(interrupt_patches);
                    }
                    finish_flows_err(thinking_stream_flow, reply_stream_flow, llm_flow, "思考流中断", "推流中断", "推理失败", &msg);
                    self.record_request_end(&req_id, step, req_started_ms, first_token_ms, streamed_bytes, &wire_trace, "FAILED", Some(&msg));
                    return Err(AgentLoopError::Failed(msg));
                }
            }
        }

        match stream_task.await {
            Ok(Ok(())) => {
                stream_guard.disarm();
            }
            Ok(Err(mio_llm::LlmError::Cancelled)) => {
                stream_guard.disarm();
                let interrupt_patches = {
                    let mut guard = self.applier.lock().expect("applier lock poisoned");
                    guard.finalize_interrupted_streaming_tools("流式生成已取消，未执行")
                };
                if !interrupt_patches.is_empty() {
                    self.emit_patches(interrupt_patches);
                }
                drop(thinking_stream_flow);
                drop(reply_stream_flow);
                drop(llm_flow);
                self.record_request_end(&req_id, step, req_started_ms, first_token_ms, streamed_bytes, &wire_trace, "CANCELLED", Some("cancelled"));
                return Err(AgentLoopError::Cancelled);
            }
            Ok(Err(e)) => {
                stream_guard.disarm();
                let err_str = e.to_string();
                let interrupt_patches = {
                    let mut guard = self.applier.lock().expect("applier lock poisoned");
                    guard.finalize_interrupted_streaming_tools(&format!("流式生成中断，未执行：{err_str}"))
                };
                if !interrupt_patches.is_empty() {
                    self.emit_patches(interrupt_patches);
                }
                finish_flows_err(thinking_stream_flow, reply_stream_flow, llm_flow, "思考流中断", "推流中断", "推理失败", &err_str);
                self.record_request_end(&req_id, step, req_started_ms, first_token_ms, streamed_bytes, &wire_trace, "FAILED", Some(&err_str));
                return Err(AgentLoopError::Failed(err_str));
            }
            Err(join_err) => {
                stream_guard.disarm();
                let err_str = join_err.to_string();
                finish_flows_err(thinking_stream_flow, reply_stream_flow, llm_flow, "思考流异常", "推流异常", "推理异常", &err_str);
                self.record_request_end(&req_id, step, req_started_ms, first_token_ms, streamed_bytes, &wire_trace, "FAILED", Some(&err_str));
                return Err(AgentLoopError::Failed(err_str));
            }
        }

        let (step_text, step_calls, step_usage_opt, assistant_msg, paused) = {
            let mut guard = self.applier.lock().expect("applier lock poisoned");
            let full_text = guard.text();
            let step_text = full_text
                .get(prev_text_len..)
                .map(str::to_string)
                .unwrap_or(full_text);
            let step_calls = guard
                .tool_calls()
                .get(prev_tool_count..)
                .map(|s| s.to_vec())
                .unwrap_or_default();
            let assistant_msg = guard
                .build_step_assistant_message(step_calls.clone(), self.provider.thinking_passback);
            if let Some((ref base_msgs, ref base_tools)) = anchor_prefix_ctx {
                let hash = super::dialect_prep::compute_completed_prefix_hash(
                    base_msgs,
                    &assistant_msg,
                    base_tools,
                );
                guard.stamp_latest_server_state_anchor(now_epoch_ms(), &hash);
            }
            (step_text, step_calls, guard.step_usage(), assistant_msg, guard.paused())
        };

        if let Some(tf) = thinking_stream_flow.take() {
            tf.finish_ok(Some("思考流完成"), Some(thinking_bytes), None);
        }
        if let Some(rf) = reply_stream_flow.take() {
            rf.finish_ok(Some("本步流式推送完成"), Some(reply_bytes), None);
        }
        let total_tokens = step_usage_opt
            .as_ref()
            .map(|u| u.prompt_tokens + u.completion_tokens)
            .filter(|&v| v > 0);
        llm_flow.finish_ok(Some("模型推理完成"), Some(streamed_bytes), total_tokens);
        self.record_request_end(
            &req_id,
            step,
            req_started_ms,
            first_token_ms,
            streamed_bytes,
            &wire_trace,
            "EOF",
            None,
        );
        self.hooks
            .emit(HookEvent::RequestAfter {
                session_id: self.spec.session_id.clone(),
                run_id: self.spec.run_id.clone(),
                step,
                model_id: self.model.wire_id.clone(),
                text_chars: step_text.len(),
                tool_calls: step_calls.len(),
            })
            .await;
        if self.parent_session_id.is_none() {
            let artifacts = self
                .applier
                .lock()
                .map(|a| {
                    let parts = a.parts();
                    let start = prev_parts_len.min(parts.len());
                    super::target::extract_output_artifacts(&parts[start..])
                })
                .unwrap_or_else(|_| json!([]));
            let has_artifacts = artifacts.as_array().is_some_and(|a| !a.is_empty());
            if !step_text.trim().is_empty() || has_artifacts {
                self.hooks
                    .emit(HookEvent::OutputReady {
                        session_id: self.spec.session_id.clone(),
                        run_id: self.spec.run_id.clone(),
                        origin_run_id: Some(self.spec.run_id.clone()),
                        output_id: Uuid::new_v4().to_string(),
                        text: step_text.clone(),
                        artifacts,
                    })
                    .await;
            }
        }

        Ok(AgentStepResult {
            text: step_text,
            tool_calls: step_calls,
            usage: step_usage_opt,
            assistant_message: Some(assistant_msg),
            rewritten_messages: None,
            concludes_turn: false,
            paused,
        })
    }

    pub(super) fn push_live_phase(&self, phase: &str, output: Option<&str>) {
        let live = LiveViewDto {
            reply_id: Some(self.active_reply_id()),
            phase: phase.to_string(),
            flow_node: None,
            retry: None,
            run_id: Some(self.spec.run_id.clone()),
            output: output.map(ToString::to_string),
            awaiting_confirmation: false,
            activity: None,
        };
        publish_live_view_if_running(
            &self.live_state,
            &self.goals,
            &self.events_tx,
            &self.spec.session_id,
            &self.turn_cancel,
            live,
        );
    }

    pub(super) fn emit_patches(&self, patches: Vec<PartPatch>) {
        let (base_rev, rev) = {
            let mut guard = self.live_state.lock().expect("live_state lock poisoned");
            let base = guard.rev;
            mio_model::PartPatchCodec::apply(&mut guard.parts, &patches);
            guard.rev += 1;
            (base, guard.rev)
        };
        let _ = self.events_tx.send(ServerEvent::DisplayPartsDelta {
            session_id: self.spec.session_id.clone(),
            reply_id: Some(self.active_reply_id()),
            base_rev,
            rev,
            ops: patches,
        });
    }
}

async fn shutdown_stream_task(
    stream_cancel: &CancellationToken,
    stream_task: tokio::task::JoinHandle<Result<(), mio_llm::LlmError>>,
) {
    stream_cancel.cancel();
    stream_task.abort();
    let _ = stream_task.await;
}

fn publish_live_view_if_running(
    live_state: &Arc<Mutex<ActiveReplyState>>,
    goals: &GoalStore,
    events_tx: &broadcast::Sender<ServerEvent>,
    session_id: &str,
    cancel: &CancellationToken,
    live: LiveViewDto,
) -> bool {
    let Ok(mut guard) = live_state.lock() else {
        return false;
    };
    if !guard.running || cancel.is_cancelled() {
        return false;
    }
    guard.live = Some(live.clone());
    goals.update_live_view(session_id, Some(live.clone()));
    let _ = events_tx.send(ServerEvent::LiveState {
        session_id: session_id.to_string(),
        running: true,
        live: Some(live),
        goal: goals.get(session_id).map(|g| g.to_json()),
    });
    true
}

#[cfg(test)]
mod tests {
    use super::super::flow_probes::step_end_status;
    use super::{publish_live_view_if_running, ActiveReplyState};
    use crate::compressor::ChildCancelGuard;
    use crate::job_goal_tools::GoalStore;
    use mio_model::{ChatMessagePart, LiveViewDto, ServerEvent};
    use std::sync::{Arc, Mutex};
    use tokio::sync::broadcast;
    use tokio_util::sync::CancellationToken;

    #[test]
    fn child_cancel_guard_cancels_child_on_early_drop_without_cancelling_parent() {
        let parent = CancellationToken::new();
        let child = parent.child_token();
        {
            let _guard = ChildCancelGuard::new(child.clone());
            assert!(!child.is_cancelled());
        }
        assert!(child.is_cancelled(), "早退 Drop 必须取消子流令牌，杜绝滞留重试回调");
        assert!(!parent.is_cancelled(), "取消子流令牌不得污染父回合取消令牌");
    }

    #[test]
    fn child_cancel_guard_disarm_preserves_child_and_parent_cancel_propagates() {
        let parent = CancellationToken::new();
        let child = parent.child_token();
        {
            let mut guard = ChildCancelGuard::new(child.clone());
            guard.disarm();
        }
        assert!(!child.is_cancelled(), "正常完成 disarm 后不应误取消子令牌");
        parent.cancel();
        assert!(child.is_cancelled(), "父回合取消时仍须级联取消子令牌");
    }

    #[test]
    fn publish_live_view_blocks_post_terminal_and_cancelled_resurrection() {
        let (tx, mut rx) = broadcast::channel(16);
        let goals = GoalStore::new(tx.clone());
        let live_state = Arc::new(Mutex::new(ActiveReplyState::default()));
        let cancel = CancellationToken::new();
        let make_live = |phase: &str| LiveViewDto {
            reply_id: Some("r1".into()),
            phase: phase.into(),
            flow_node: None,
            retry: None,
            run_id: Some("run1".into()),
            output: None,
            awaiting_confirmation: false,
            activity: None,
        };

        // 反例 1：终态已清零（running == false）时绝不可复活 running: true
        assert!(!publish_live_view_if_running(
            &live_state,
            &goals,
            &tx,
            "s1",
            &cancel,
            make_live("STREAMING")
        ));
        assert!(rx.try_recv().is_err());

        // 正例：running == true 且未取消时正常更新并广播 LiveState
        live_state.lock().unwrap().begin_turn("run1", "r1");
        assert!(publish_live_view_if_running(
            &live_state,
            &goals,
            &tx,
            "s1",
            &cancel,
            make_live("STREAMING")
        ));
        assert!(matches!(
            rx.try_recv(),
            Ok(ServerEvent::LiveState { running: true, .. })
        ));

        // 反例 2：令牌已取消时即使锁内 running 尚未清零也不得继续广播
        cancel.cancel();
        assert!(!publish_live_view_if_running(
            &live_state,
            &goals,
            &tx,
            "s1",
            &cancel,
            make_live("AWAITING_FIRST")
        ));
        assert!(rx.try_recv().is_err());
    }

    #[test]
    fn step_end_status_distinguishes_cancelled_failed_and_completed() {
        assert_eq!(step_end_status("CANCELLED", Some("cancelled")), "cancelled");
        assert_eq!(step_end_status("CANCELLED", None), "cancelled");
        assert_eq!(step_end_status("FAILED", Some("boom")), "failed");
        assert_eq!(step_end_status("EOF", None), "completed");
    }

    #[test]
    fn output_ready_slicing_never_duplicates_prior_step_artifacts() {
        let all_parts = [
            ChatMessagePart::Image {
                url: "mio-image://v1/step0".into(),
            },
            ChatMessagePart::Text {
                content: "step 0".into(),
            },
            ChatMessagePart::Text {
                content: "step 1 text only".into(),
            },
        ];
        let prev_parts_len = 2usize;
        let step1_artifacts =
            super::super::target::extract_output_artifacts(&all_parts[prev_parts_len..]);
        assert_eq!(step1_artifacts.as_array().unwrap().len(), 0);
        let step0_artifacts =
            super::super::target::extract_output_artifacts(&all_parts[..prev_parts_len]);
        assert_eq!(step0_artifacts.as_array().unwrap().len(), 1);
    }
}
