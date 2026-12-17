//! 单步 LLM 流式推理驱动、LiveState 推送、PartPatch 增量广播与网络/步级轨迹记录。

use super::now_epoch_ms;
use super::ports::DbChatPorts;
use mio_agent::{AgentLoopError, AgentStepResult, HookEvent};
use mio_llm::{ChatStreamRequest, HttpWireTrace, PromptMessage, SharedWireTrace};
use mio_model::{
    flow_modules, flow_phase, flow_ports, resolve_model_thinking_extra_body,
    resolve_native_web_search, resolve_video_input, LiveViewDto, Modality, NetworkLogEntry,
    PartPatch, RetryDto, ServerEvent,
};
use mio_session::{FlowGuard, FlowMeta};
use serde_json::json;
use std::collections::{BTreeMap, BTreeSet};
use std::sync::{Arc, Mutex};
use tokio::sync::mpsc;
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
        let initial = self
            .run_llm_request_once(step, messages, cancel.clone(), allow_tools)
            .await;
        let Err(AgentLoopError::Failed(err_str)) = initial else {
            return initial;
        };
        if cancel.is_cancelled() {
            return Err(AgentLoopError::Cancelled);
        }

        // 1. 图像不支持 / 过大响应式恢复：自动卸载历史图片后重试一次并冻结前缀
        if super::target::is_image_error(&err_str) {
            if let Some(rewritten) = super::target::offload_images_from_messages(messages) {
                tracing::warn!(session_id = %self.spec.session_id, error = %err_str, "检测到模型拒绝图像载荷，自动卸载历史图片并重试");
                let mut retried = self
                    .run_llm_request_once(step, &rewritten, cancel.clone(), allow_tools)
                    .await?;
                retried.rewritten_messages = Some(rewritten);
                return Ok(retried);
            }
        }

        // 2. 上下文溢出响应式恢复：激进遮蔽工具输出 + 同模型 KV 复用内联压缩后重试一次
        if super::target::is_context_overflow_error(&err_str) {
            let masked = super::target::force_mask_tool_messages(messages);
            let candidate = masked.as_deref().unwrap_or(messages);
            let compacted = if !self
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
                    cancel.clone(),
                )
                .await
                {
                    Ok(Some(c)) => {
                        self.context_views
                            .record_compaction_success(&self.spec.session_id);
                        Some(c)
                    }
                    Ok(None) => None,
                    Err(_) => {
                        self.context_views
                            .record_compaction_failure(&self.spec.session_id);
                        None
                    }
                }
            } else {
                None
            };
            if let Some(rewritten) = compacted.or(masked) {
                tracing::warn!(session_id = %self.spec.session_id, error = %err_str, "检测到上下文溢出，已完成应急压缩/遮蔽并重试");
                let mut retried = self
                    .run_llm_request_once(step, &rewritten, cancel.clone(), allow_tools)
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
        let modality_filtered =
            filter_images_for_modalities(messages, &self.model.input_modalities);
        let outgoing_messages = mio_llm::evict_historical_images_hysteresis(
            &modality_filtered,
            mio_llm::HISTORICAL_IMAGE_HIGH_WATER,
            mio_llm::HISTORICAL_IMAGE_LOW_WATER,
        );
        let has_videos = outgoing_messages.iter().any(|m| !m.videos.is_empty());
        let video_input_format = if has_videos {
            resolve_video_input(&self.provider, &self.model)
        } else {
            None
        };
        let native_web_search = resolve_native_web_search(&self.model, &self.provider);
        let req = ChatStreamRequest {
            messages: outgoing_messages,
            model_id: self.model.wire_id.clone(),
            provider: self.provider.clone(),
            max_tokens: self.model.max_output_tokens,
            tools: self.active_tool_definitions(),
            temperature: self.model.temperature,
            top_p: self.model.top_p,
            extra_body: resolve_model_thinking_extra_body(&self.model, &self.provider),
            extra_headers: BTreeMap::new(),
            video_input_format,
            native_web_search,
            disable_tool_calls: !allow_tools,
        };

        let prev_tool_count = self.applier.lock().unwrap().tool_calls().len();
        let prev_text_len = self.applier.lock().unwrap().text().len();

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
        let wire_trace: SharedWireTrace = Arc::new(Mutex::new(HttpWireTrace::default()));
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
                    if let Ok(mut guard) = live_state.lock() {
                        guard.live = Some(live.clone());
                    }
                    goals.update_live_view(&session_id, Some(live.clone()));
                    let _ = events_tx.send(ServerEvent::LiveState {
                        session_id: session_id.clone(),
                        running: true,
                        live: Some(live),
                        goal: goals.get(&session_id).map(|g| g.to_json()),
                    });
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
                drop(thinking_stream_flow);
                drop(reply_stream_flow);
                drop(llm_flow);
                self.record_request_end(
                    &req_id,
                    step,
                    req_started_ms,
                    first_token_ms,
                    streamed_bytes,
                    &wire_trace,
                    "CANCELLED",
                    Some("cancelled"),
                );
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
                    if let Some(tf) = thinking_stream_flow.take() {
                        tf.finish_err(Some("思考流中断"), &msg);
                    }
                    if let Some(rf) = reply_stream_flow.take() {
                        rf.finish_err(Some("推流中断"), &msg);
                    }
                    llm_flow.finish_err(Some("推理失败"), &msg);
                    self.record_request_end(
                        &req_id,
                        step,
                        req_started_ms,
                        first_token_ms,
                        streamed_bytes,
                        &wire_trace,
                        "FAILED",
                        Some(&msg),
                    );
                    return Err(AgentLoopError::Failed(msg));
                }
            }
        }

        match stream_task.await {
            Ok(Ok(())) => {
                stream_guard.disarm();
            }
            Ok(Err(mio_llm::LlmError::Cancelled)) => {
                drop(thinking_stream_flow);
                drop(reply_stream_flow);
                drop(llm_flow);
                self.record_request_end(
                    &req_id,
                    step,
                    req_started_ms,
                    first_token_ms,
                    streamed_bytes,
                    &wire_trace,
                    "CANCELLED",
                    Some("cancelled"),
                );
                return Err(AgentLoopError::Cancelled);
            }
            Ok(Err(e)) => {
                let err_str = e.to_string();
                if let Some(tf) = thinking_stream_flow.take() {
                    tf.finish_err(Some("思考流中断"), &err_str);
                }
                if let Some(rf) = reply_stream_flow.take() {
                    rf.finish_err(Some("推流中断"), &err_str);
                }
                llm_flow.finish_err(Some("推理失败"), &err_str);
                self.record_request_end(
                    &req_id,
                    step,
                    req_started_ms,
                    first_token_ms,
                    streamed_bytes,
                    &wire_trace,
                    "FAILED",
                    Some(&err_str),
                );
                return Err(AgentLoopError::Failed(err_str));
            }
            Err(join_err) => {
                let err_str = join_err.to_string();
                if let Some(tf) = thinking_stream_flow.take() {
                    tf.finish_err(Some("思考流异常"), &err_str);
                }
                if let Some(rf) = reply_stream_flow.take() {
                    rf.finish_err(Some("推流异常"), &err_str);
                }
                llm_flow.finish_err(Some("推理异常"), &err_str);
                self.record_request_end(
                    &req_id,
                    step,
                    req_started_ms,
                    first_token_ms,
                    streamed_bytes,
                    &wire_trace,
                    "FAILED",
                    Some(&err_str),
                );
                return Err(AgentLoopError::Failed(err_str));
            }
        }

        let (step_text, step_calls, step_usage_opt, assistant_msg, paused) = {
            let guard = self.applier.lock().expect("applier lock poisoned");
            let full_text = guard.text();
            let step_text = if prev_text_len <= full_text.len() {
                full_text[prev_text_len..].to_string()
            } else {
                full_text
            };
            let step_calls = guard.tool_calls()[prev_tool_count..].to_vec();
            let assistant_msg = guard
                .build_step_assistant_message(step_calls.clone(), self.provider.thinking_passback);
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
                .map(|a| super::target::extract_output_artifacts(a.parts()))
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
        if let Ok(mut guard) = self.live_state.lock() {
            guard.live = Some(live.clone());
        }
        self.goals
            .update_live_view(&self.spec.session_id, Some(live.clone()));
        let _ = self.events_tx.send(ServerEvent::LiveState {
            session_id: self.spec.session_id.clone(),
            running: true,
            live: Some(live),
            goal: self.goals.get(&self.spec.session_id).map(|g| g.to_json()),
        });
    }

    #[allow(clippy::too_many_arguments)]
    fn record_request_end(
        &self,
        req_id: &str,
        step: u32,
        started_ms: i64,
        first_ms: Option<i64>,
        streamed_bytes: i64,
        wire_trace: &SharedWireTrace,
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
            .and_then(|g| g.step_usage());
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
        let wire = wire_trace.lock().map(|g| g.clone()).unwrap_or_default();
        let url = if wire.url.is_empty() {
            self.provider.request_endpoint()
        } else {
            wire.url
        };
        let method = if wire.method.is_empty() {
            "POST".to_string()
        } else {
            wire.method
        };
        let resp_bytes = if wire.response_body_bytes > 0 {
            wire.response_body_bytes
        } else {
            streamed_bytes
        };
        let resp_code = wire
            .response_code
            .or(if error.is_none() { Some(200) } else { None });
        let last_byte_at = wire
            .last_byte_at
            .or(if resp_bytes > 0 { Some(now) } else { None });
        self.trace.network_logs.record(
            NetworkLogEntry {
                id: req_id.to_string(),
                timestamp: started_ms,
                method,
                url,
                request_headers: wire.request_headers,
                request_body_bytes: wire.request_body_bytes,
                request_body_capture_failed: false,
                response_code: resp_code,
                response_headers: wire.response_headers,
                response_body: wire.response_body,
                response_body_truncated: wire.response_body_truncated,
                response_body_bytes: resp_bytes,
                response_body_done: error.is_none() && body_status == "EOF",
                response_body_status: body_status.to_string(),
                response_body_error: error.map(ToString::to_string),
                last_byte_at,
                cancel_source: if body_status == "CANCELLED" {
                    Some("cancel_token".to_string())
                } else {
                    None
                },
                run_id: Some(self.spec.run_id.clone()),
                session_id: Some(self.spec.session_id.clone()),
                duration_ms: Some(dur_ms),
                error: error.map(ToString::to_string),
            },
            wire.request_body,
        );
        let _ = self.events_tx.send(ServerEvent::Invalidate {
            scope: mio_model::invalidate_scopes::NET_LOG.to_string(),
            id: None,
            reply_id: None,
            message: None,
            versions: None,
        });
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

/// RAII 作用域守卫：任意早退（`Err`/`Cancelled`/panic）自动取消子流任务，不污染父回合令牌。
struct ChildCancelGuard(Option<CancellationToken>);
impl ChildCancelGuard {
    fn new(token: CancellationToken) -> Self { Self(Some(token)) }
    fn disarm(&mut self) { self.0 = None; }
}
impl Drop for ChildCancelGuard {
    fn drop(&mut self) { if let Some(t) = self.0.take() { t.cancel(); } }
}

/// 当模型未开启 `IMAGE` 输入模态时，剥离原始图片载荷并替换为中文文本占位，防止纯文本模型 400 报错。
fn filter_images_for_modalities(
    messages: &[PromptMessage],
    input_modalities: &BTreeSet<Modality>,
) -> Vec<PromptMessage> {
    if input_modalities.is_empty() || input_modalities.contains(&Modality::Image) {
        return messages.to_vec();
    }
    messages
        .iter()
        .map(|msg| {
            if msg.images.is_empty() {
                msg.clone()
            } else {
                let mut next = msg.clone();
                let count = next.images.len();
                next.images.clear();
                for _ in 0..count {
                    next.texts
                        .push("[图片附件: 当前模型未启用图片输入]".to_string());
                }
                next
            }
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::ChildCancelGuard;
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
}
