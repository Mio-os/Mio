//! 单步 LLM 流式推理驱动、LiveState 推送、PartPatch 增量广播与网络/步级轨迹记录。

use super::now_epoch_ms;
use super::ports::DbChatPorts;
use mio_agent::{AgentLoopError, AgentStepResult, HookEvent};
use mio_llm::{ChatStreamRequest, HttpWireTrace, PromptMessage, SharedWireTrace, ToolDefinition};
use mio_model::{
    classify_tool_port, flow_modules, flow_phase, flow_ports, resolve_model_thinking_extra_body,
    resolve_native_web_search, resolve_video_input, LiveViewDto, Modality, NetworkLogEntry,
    PartPatch, RetryDto, ServerEvent, ToolAccess,
};
use mio_session::{FlowGuard, FlowMeta};
use serde_json::{json, Map, Value};
use std::collections::{BTreeMap, BTreeSet, HashSet};
use std::sync::{Arc, Mutex};
use tokio::sync::mpsc;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

impl DbChatPorts {
    pub(super) async fn run_llm_request(
        &self,
        step: u32,
        messages: &[PromptMessage],
        cancel: CancellationToken,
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
        let outgoing_messages =
            filter_images_for_modalities(messages, &self.model.input_modalities);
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
        let parent_session_id_retry = self.parent_session_id.clone();
        let reply_id = self.spec.reply_id.clone();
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
                            reply_id: Some(self.spec.reply_id.clone()),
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
            Ok(Ok(())) => {}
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
                duration_ms: Some(dur_ms),
                error: error.map(ToString::to_string),
            },
            wire.request_body,
        );
    }

    pub(super) fn active_tool_definitions(&self) -> Vec<ToolDefinition> {
        let overrides = self.tool_descriptions.all();
        let revealed = self.tool_reveal.revealed(&self.spec.session_id);
        let mut defs = self.tools.definitions_filtered_with_revealed(
            Some(&self.local_tools),
            &revealed,
            &overrides,
        );
        let mut seen: HashSet<String> = defs.iter().map(|d| d.name.clone()).collect();
        for dto in self.mcp_runtime.snapshot().cached_tools {
            let allowed = self
                .local_tools
                .iter()
                .any(|g| g == &dto.group || g == &dto.name)
                || revealed.iter().any(|r| r == &dto.name);
            if !allowed {
                continue;
            }
            if !seen.insert(dto.name.clone()) {
                continue;
            }
            let description = overrides
                .get(&dto.name)
                .filter(|s| !s.trim().is_empty())
                .cloned()
                .unwrap_or(dto.description);
            defs.push(ToolDefinition {
                name: dto.name,
                description,
                input_schema: Value::Object(dto.input_schema),
            });
        }
        defs
    }

    pub(super) async fn invoke_mcp_tool_if_present(
        &self,
        tool_name: &str,
        args: &Map<String, Value>,
        cancel: CancellationToken,
    ) -> mio_tools::ToolResult {
        let Some(dto) = self
            .mcp_runtime
            .snapshot()
            .cached_tools
            .into_iter()
            .find(|t| t.name == tool_name)
        else {
            return mio_tools::ToolResult::err(format!("未找到工具：{tool_name}"));
        };
        let server_id = dto.group.clone();
        let mcp_port = classify_tool_port(&format!("mcp__{server_id}__{tool_name}"));
        let mcp_sub = format!("mcp.{server_id}");
        let display = format!(
            "MCP({server_id}) {tool_name} {}",
            serde_json::to_string(args).unwrap_or_default()
        );
        let mut guard_flow = self.trace.flow.begin_meta(
            flow_modules::TOOLS,
            flow_modules::GUARD,
            format!("权限校验 · {tool_name}"),
            FlowMeta {
                session_id: Some(&self.spec.session_id),
                parent_session_id: self.parent_session_id.as_deref(),
                run_id: Some(&self.spec.run_id),
                from_port: Some(&mcp_port),
                to_port: Some(flow_ports::GUARD_APPROVAL),
                sub_target: Some("approval"),
                ..FlowMeta::default()
            },
        );
        guard_flow.mark_waiting(&format!("等待权限裁决 · {tool_name}"), None);
        if let Err(denied) = self
            .interactions
            .check_and_approve(
                &self.spec.session_id,
                tool_name,
                ToolAccess::Unknown,
                display,
                None,
                cancel,
            )
            .await
        {
            guard_flow.finish_deny(Some(&format!("拒绝 · {tool_name}")), &denied);
            return mio_tools::ToolResult::err(denied);
        }
        guard_flow.finish_ok(Some(&format!("放行 · {tool_name}")), None, None);
        let sid_lookup = server_id.clone();
        let server_opt = self
            .db
            .run_blocking(move |d| d.get_mcp_server(&sid_lookup))
            .await
            .ok()
            .flatten();
        let Some(server) = server_opt else {
            return mio_tools::ToolResult::err(format!("MCP 服务 '{server_id}' 不存在。"));
        };
        let exec_flow = self.trace.flow.begin_meta(
            flow_modules::TOOLS,
            flow_modules::RUNTIME,
            format!("执行 MCP · {tool_name}"),
            FlowMeta {
                session_id: Some(&self.spec.session_id),
                parent_session_id: self.parent_session_id.as_deref(),
                run_id: Some(&self.spec.run_id),
                from_port: Some(flow_ports::TOOLS_EXEC),
                to_port: Some(&mcp_port),
                sub_target: Some(&mcp_sub),
                ..FlowMeta::default()
            },
        );
        match self.mcp_runtime.call_app_tool(&server, tool_name, args).await {
            Ok(val) => {
                let text = match val {
                    Value::String(s) => s,
                    other => serde_json::to_string(&other).unwrap_or_default(),
                };
                exec_flow.finish_ok(
                    Some(&format!("{tool_name} 完成")),
                    Some(text.len() as i64),
                    None,
                );
                mio_tools::ToolResult::ok(text)
            }
            Err(err) => {
                let msg = format!("MCP 工具调用失败：{err}");
                exec_flow.finish_err(Some(&format!("{tool_name} 异常")), &msg);
                mio_tools::ToolResult::err(msg)
            }
        }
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
            reply_id: Some(self.spec.reply_id.clone()),
            base_rev,
            rev,
            ops: patches,
        });
    }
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
