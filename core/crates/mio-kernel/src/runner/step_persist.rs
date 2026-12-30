//! 回合步级 SQLite 在飞落盘与取消/失败非中断收口落盘（拆离自 `tool_exec.rs` 以严守单文件 800 行上限）。

use super::ports::DbChatPorts;
use super::{encode_stats_json, now_epoch_ms, ChatTurnRunner, TurnOutcome, TurnSpec};
use mio_agent::HookEvent;
use mio_model::ChatMessagePart;
use serde_json::json;
use std::sync::atomic::Ordering;
use std::sync::Arc;

impl DbChatPorts {
    /// 步级在飞增量落库唯一咽喉（`finished_at = None`，严禁发射 `Invalidate(MESSAGES)` 以防双端提前结算活跃流）。
    pub(super) async fn persist_in_flight_step(&self) {
        if self.discard_on_cancel.load(Ordering::SeqCst) {
            return;
        }
        let (mut parts, created_at, stats_json) = {
            let guard = self.applier.lock().expect("applier lock poisoned");
            if guard.parts().is_empty() {
                return;
            }
            let now = now_epoch_ms();
            let (usage, mut stats) = guard.current_stats(now);
            if stats.request_count < 1 {
                stats.request_count = 1;
            }
            let last_usage = guard.last_wire_usage();
            (
                guard.snapshot_parts_for_persist(),
                guard.started_at_ms(),
                encode_stats_json(usage, last_usage, stats),
            )
        };
        crate::bg_receipts::reconcile_background_tool_parts(&self.processes, &mut parts);
        let rid = self.active_reply_id();
        let slot = (rid == self.spec.reply_id)
            .then(|| self.spec.target_slot_id.clone())
            .flatten();
        let db = self.db.clone();
        let sid = self.spec.session_id.clone();
        let mid = self.model.id.clone();
        let discard = Arc::clone(&self.discard_on_cancel);
        if let Err(err) = db
            .run_blocking(move |d| {
                if discard.load(Ordering::SeqCst) || d.get_session(&sid)?.is_none() {
                    return Ok(None);
                }
                d.save_assistant_reply_if_session_exists(
                    &sid,
                    &rid,
                    &parts,
                    Some(&mid),
                    created_at,
                    None,
                    slot.as_deref(),
                    &stats_json,
                )
            })
            .await
        {
            tracing::warn!(
                session_id = %self.spec.session_id,
                run_id = %self.spec.run_id,
                error = %err,
                "步级在飞增量落库失败"
            );
        }
    }
}

impl ChatTurnRunner {
    pub(super) async fn persist_partial_if_any(
        &self,
        spec: &TurnSpec,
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
            // 取消/异常中断时按状态机精准收口未完成工具卡与运行中 Hook，绝不把断流/取消洗白成空白成功态，也不误杀已转后台的健康作业
            for p in &mut done_parts {
                match p {
                    ChatMessagePart::Hook {
                        running, status, ..
                    } if *running => {
                        *running = false;
                        let st = status.trim();
                        if st.is_empty()
                            || st.eq_ignore_ascii_case("running")
                            || st.eq_ignore_ascii_case("in_progress")
                        {
                            *status = "interrupted".to_string();
                        }
                    }
                    ChatMessagePart::Tool {
                        content,
                        running,
                        status,
                        ..
                    } => {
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
                    _ => {}
                }
            }
            (
                done_parts,
                guard.started_at_ms(),
                encode_stats_json(usage, last_usage, stats),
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
                d.save_assistant_reply_if_session_exists(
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
        spec: &TurnSpec,
        message: String,
    ) -> TurnOutcome {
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
        TurnOutcome {
            state: "FAILED",
            result_message_id: None,
            failure_code: Some(message),
        }
    }
}
