use crate::{bad_request, internal_error, not_found, AppState};
use axum::extract::{Path, State};
use axum::http::StatusCode;
use axum::response::sse::{Event, KeepAlive, Sse};
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, post};
use axum::{Json, Router};
use futures_util::stream::{self, Stream};
use mio_model::{
    error_codes, invalidate_scopes, message_source, ApiError, ApprovalResolveDto, BoolResponseDto,
    ChatMessagePart, ChooseModelDto, DeleteMessageDto, EditMessageDto, NewChatDto,
    PermissionChallengeDto, PermissionChangeRequestDto, QuestionAnswerDto, RegenerateDto,
    RegenerateResponseDto, RunIdResponseDto, SelectVersionDto, SendChatDto, SendChatResponseDto,
    ServerEvent, ServerEventEnvelope, StopAndSendPendingDto, SubmitCardDto, SubmitExternalDto,
    TakePendingResponseDto,
};
use std::convert::Infallible;
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::broadcast::error::RecvError;

pub fn runtime_routes() -> Router<Arc<AppState>> {
    Router::new()
        .route("/sessions/new", post(new_chat))
        .route("/sessions/send", post(send_chat))
        .route("/sessions/{id}/watch", post(watch_session))
        .route("/sessions/{id}/unwatch", post(unwatch_session))
        .route("/sessions/{id}/snapshot", get(session_snapshot))
        .route(
            "/sessions/{id}/permission",
            get(get_session_permission).post(request_session_permission),
        )
        .route(
            "/sessions/{id}/permission/confirm",
            post(confirm_session_permission),
        )
        .route(
            "/sessions/{id}/permission/cancel",
            post(cancel_session_permission),
        )
        .route("/sessions/{id}/todos", get(list_todos))
        .route("/sessions/{id}/stop", post(stop_session))
        .route("/sessions/{id}/cancel", post(cancel_session))
        .route("/sessions/{id}/regenerate", post(regenerate))
        .route("/sessions/{id}/submit", post(submit_external))
        .route("/sessions/{id}/submit-card", post(submit_card))
        .route("/sessions/{id}/enqueue", post(enqueue_steer))
        .route("/sessions/{id}/edit", post(edit_session_message))
        .route("/sessions/{id}/delete-message", post(delete_session_message))
        .route("/sessions/{id}/select-version", post(select_session_version))
        .route("/sessions/{id}/compress", post(compress_session))
        .route("/sessions/{id}/pending", get(list_pending))
        .route("/sessions/{id}/pending/stop-and-send", post(stop_and_send_pending))
        .route("/sessions/{id}/pending/{pendingId}/promote", post(promote_pending))
        .route("/sessions/{id}/pending/{pendingId}", delete(remove_pending))
        .route("/sessions/{id}/pending/{pendingId}/take", post(take_pending))
        .route("/sessions/{id}/stream", get(session_stream))
        .route("/models/choose", post(choose_model))
        .route("/approvals/{requestId}", post(resolve_approval))
        .route("/questions/{questionId}", post(answer_question))
        .route("/runs", get(list_runs))
        .route("/runs/{runId}", get(get_run))
        .route("/runs/{runId}/cancel", post(cancel_run))
}

async fn new_chat(
    State(state): State<Arc<AppState>>,
    Json(body): Json<NewChatDto>,
) -> Response {
    match state.kernel.create_session(&body).await {
        Ok(created) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::SESSIONS, Some(created.id.clone()));
            (StatusCode::CREATED, Json(created)).into_response()
        }
        Err(e) => {
            if let Some(msg) = mio_kernel::session_birth::strip_validation_error(&e) {
                return bad_request(msg);
            }
            internal_error(e)
        }
    }
}

async fn send_chat(
    State(state): State<Arc<AppState>>,
    Json(body): Json<SendChatDto>,
) -> Response {
    let request_id = (!body.request_id.trim().is_empty()).then_some(body.request_id);
    match state
        .kernel
        .send_chat_with_greeting(
            body.session_id,
            &body.new_chat,
            body.parts,
            message_source::USER,
            request_id,
            body.greeting,
        )
        .await
    {
        Ok((session_id, reply)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::SESSIONS, Some(session_id.clone()));
            Json(SendChatResponseDto {
                accepted: true,
                session_id,
                run_id: reply.run_id,
                queued: reply.queued,
                message: None,
            })
            .into_response()
        }
        Err(msg) => {
            if let Some(clean) = mio_kernel::session_birth::strip_validation_error(&msg) {
                return bad_request(clean);
            }
            (
                StatusCode::CONFLICT,
                Json(SendChatResponseDto {
                    accepted: false,
                    session_id: String::new(),
                    run_id: String::new(),
                    queued: false,
                    message: Some(msg),
                }),
            )
                .into_response()
        }
    }
}

async fn watch_session(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let snap = state.kernel.snapshot(&id).await;
    Json(snap).into_response()
}

async fn unwatch_session(Path(_id): Path<String>) -> Response {
    Json(BoolResponseDto { ok: true }).into_response()
}

async fn session_snapshot(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let snap = state.kernel.snapshot(&id).await;
    Json(snap).into_response()
}

async fn stop_session(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let ok = state.kernel.stop_session(&id).await.is_some();
    Json(BoolResponseDto { ok }).into_response()
}

async fn cancel_session(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let ok = state.kernel.cancel_session(&id).await;
    Json(BoolResponseDto { ok }).into_response()
}

async fn regenerate(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<RegenerateDto>,
) -> Response {
    match state
        .kernel
        .regenerate(&id, &body.message_id, &body.reply_id)
        .await
    {
        Ok(run_id) => Json(RegenerateResponseDto { run_id }).into_response(),
        Err(e) => internal_error(e),
    }
}

async fn submit_external(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<SubmitExternalDto>,
) -> Response {
    if body.parts.is_empty() {
        return bad_request("消息内容不能为空");
    }
    match state
        .kernel
        .send_chat(Some(id), &NewChatDto::default(), body.parts, message_source::EXTERNAL)
        .await
    {
        Ok((sid, reply)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::SESSIONS, Some(sid));
            Json(RunIdResponseDto {
                run_id: reply.run_id,
            })
            .into_response()
        }
        Err(e) if e.starts_with("SESSION_NOT_FOUND:") => not_found("Session not found"),
        Err(e) => internal_error(e),
    }
}

async fn enqueue_steer(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<SubmitExternalDto>,
) -> Response {
    let ok = state
        .kernel
        .enqueue_steer(&id, body.parts, message_source::USER)
        .await;
    Json(BoolResponseDto { ok }).into_response()
}

async fn edit_session_message(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<EditMessageDto>,
) -> Response {
    if state.kernel.is_session_running(&id).await {
        return (
            StatusCode::CONFLICT,
            Json(ApiError::new(error_codes::CONFLICT, "会话正在运行中，无法编辑消息")),
        )
            .into_response();
    }
    let mid = body.message_id;
    let new_text = body.text;
    let expected_sid = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| {
            let Some(owner) = db.get_message_session_id(&mid)? else {
                return Ok(None);
            };
            if owner != expected_sid {
                return Ok(None);
            }
            let Some(existing) = db.get_message(&mid)? else {
                return Ok(None);
            };
            let mut next_parts = Vec::new();
            let mut replaced_text = false;
            for p in existing.parts {
                if matches!(p, ChatMessagePart::NativeState { .. }) {
                    continue;
                }
                if matches!(p, ChatMessagePart::Text { .. }) {
                    if !replaced_text {
                        next_parts.push(ChatMessagePart::Text {
                            content: new_text.clone(),
                        });
                        replaced_text = true;
                    }
                } else {
                    next_parts.push(p);
                }
            }
            if !replaced_text {
                next_parts.insert(0, ChatMessagePart::Text { content: new_text });
            }
            db.edit_message(&mid, &next_parts)
        })
        .await
    {
        Ok(Some(_)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MESSAGES, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Ok(None) => not_found("Message not found"),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn delete_session_message(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<DeleteMessageDto>,
) -> Response {
    if state.kernel.is_session_running(&id).await {
        return (
            StatusCode::CONFLICT,
            Json(ApiError::new(error_codes::CONFLICT, "会话正在运行中，无法删除消息")),
        )
            .into_response();
    }
    let mid = body.message_id;
    let expected_sid = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| {
            let Some(owner) = db.get_message_session_id(&mid)? else {
                return Ok(false);
            };
            if owner != expected_sid {
                return Ok(false);
            }
            db.delete_message(&mid)?;
            Ok(true)
        })
        .await
    {
        Ok(true) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MESSAGES, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Ok(false) => not_found("Message not found"),
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn select_session_version(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<SelectVersionDto>,
) -> Response {
    if state.kernel.is_session_running(&id).await {
        return (
            StatusCode::CONFLICT,
            Json(ApiError::new(error_codes::CONFLICT, "会话正在运行中，无法切换版本")),
        )
            .into_response();
    }
    let vid = body.version_id;
    let expected_sid = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| {
            let Some(owner) = db.get_message_session_id(&vid)? else {
                return Ok(None);
            };
            if owner != expected_sid {
                return Ok(None);
            }
            Ok(Some(db.select_version(&vid)?))
        })
        .await
    {
        Ok(Some(true)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MESSAGES, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Ok(Some(false)) => Json(BoolResponseDto { ok: false }).into_response(),
        Ok(None) => not_found("Message version not found"),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn list_pending(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    Json(state.kernel.pending(&id).await).into_response()
}

async fn promote_pending(
    State(state): State<Arc<AppState>>,
    Path((id, pending_id)): Path<(String, String)>,
) -> Response {
    let ok = state.kernel.promote_pending(&id, &pending_id).await;
    Json(BoolResponseDto { ok }).into_response()
}

async fn remove_pending(
    State(state): State<Arc<AppState>>,
    Path((id, pending_id)): Path<(String, String)>,
) -> Response {
    let ok = state.kernel.remove_pending(&id, &pending_id).await;
    Json(BoolResponseDto { ok }).into_response()
}

async fn take_pending(
    State(state): State<Arc<AppState>>,
    Path((id, pending_id)): Path<(String, String)>,
) -> Response {
    let parts = state.kernel.take_pending(&id, &pending_id).await;
    Json(TakePendingResponseDto { parts }).into_response()
}

async fn stop_and_send_pending(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<StopAndSendPendingDto>,
) -> Response {
    let ok = state
        .kernel
        .stop_and_send_pending(&id, &body.expected_run_id, &body.pending_id)
        .await;
    Json(BoolResponseDto { ok }).into_response()
}

async fn submit_card(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<SubmitCardDto>,
) -> Response {
    match state.kernel.submit_card(&id, &body.text).await {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MESSAGES, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) if e.starts_with("SESSION_NOT_FOUND:") => not_found("Session not found"),
        Err(e) => internal_error(e),
    }
}

async fn compress_session(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state.kernel.compress_session(&id).await {
        Ok(res) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MESSAGES, Some(id));
            Json(res).into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn choose_model(
    State(state): State<Arc<AppState>>,
    Json(body): Json<ChooseModelDto>,
) -> Response {
    match state
        .kernel
        .choose_model(body.session_id.as_deref(), &body.assistant_id, &body.model_id)
        .await
    {
        Ok(()) => {
            if !body.assistant_id.is_empty() {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::ASSISTANTS, Some(body.assistant_id));
            }
            if let Some(sid) = body.session_id.filter(|s| !s.trim().is_empty()) {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::SESSIONS, Some(sid));
            } else {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::CONFIG, None);
            }
            state
                .event_bus
                .invalidate(invalidate_scopes::SELECTION, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) if e.starts_with("SESSION_NOT_FOUND:") => not_found("Session not found"),
        Err(e) => internal_error(e),
    }
}

async fn session_stream(
    State(state): State<Arc<AppState>>,
    Path(session_id): Path<String>,
) -> Sse<impl Stream<Item = Result<Event, Infallible>>> {
    // 先订阅事件总线再拍快照，防止订阅前瞬间产生的新增量事件丢失
    let (_, _, rx) = state.event_bus.subscribe(None);
    let initial_snap = state.kernel.snapshot(&session_id).await;

    let snap_env = ServerEventEnvelope {
        seq: 0,
        timestamp_ms: crate::event_bus::now_epoch_ms(),
        event: ServerEvent::SessionSnapshot {
            snapshot: initial_snap,
        },
    };
    let first = stream::iter(vec![Ok::<_, Infallible>(
        Event::default()
            .event("session")
            .id("0")
            .data(serde_json::to_string(&snap_env).unwrap_or_else(|_| "{}".to_string())),
    )]);

    let first_tick = tokio::time::Instant::now() + Duration::from_secs(15);
    let mut ticker = tokio::time::interval_at(first_tick, Duration::from_secs(15));
    ticker.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
    let kernel_for_lag = state.kernel.clone();
    let bus_for_lag = state.event_bus.clone();
    let live = stream::unfold(
        (rx, session_id, ticker, kernel_for_lag, bus_for_lag, 0_i64),
        |(mut rx, sid, mut ticker, kernel, bus, mut last_seq)| async move {
            loop {
                tokio::select! {
                    res = rx.recv() => match res {
                        Ok(env) => {
                            if env.seq <= last_seq {
                                continue;
                            }
                            if env.event.session_id() == Some(sid.as_str()) {
                                last_seq = env.seq;
                                let payload = serde_json::to_string(&env).unwrap_or_else(|_| "{}".to_string());
                                let ev = Event::default().event("session").id(env.seq.to_string()).data(payload);
                                return Some((Ok::<_, Infallible>(ev), (rx, sid, ticker, kernel, bus, last_seq)));
                            }
                        }
                        Err(RecvError::Lagged(_)) => {
                            let resync = bus.subscribe_resync(None);
                            rx = resync.rx;
                            let snap = kernel.snapshot(&sid).await;
                            last_seq = last_seq.max(resync.latest_seq);
                            let snap_env = ServerEventEnvelope {
                                seq: last_seq,
                                timestamp_ms: crate::event_bus::now_epoch_ms(),
                                event: ServerEvent::SessionSnapshot { snapshot: snap },
                            };
                            let payload = serde_json::to_string(&snap_env).unwrap_or_else(|_| "{}".to_string());
                            let ev = Event::default().event("session").id(snap_env.seq.to_string()).data(payload);
                            return Some((Ok::<_, Infallible>(ev), (rx, sid, ticker, kernel, bus, last_seq)));
                        }
                        Err(RecvError::Closed) => return None,
                    },
                    _ = ticker.tick() => {
                        let now = crate::event_bus::now_epoch_ms();
                        let hb = ServerEventEnvelope {
                            seq: 0,
                            timestamp_ms: now,
                            event: ServerEvent::Heartbeat { server_time_ms: now, resumed: false },
                        };
                        let payload = serde_json::to_string(&hb).unwrap_or_else(|_| "{}".to_string());
                        // 心跳帧严禁携带 `.id("0")`，避免覆盖客户端 SSE `Last-Event-ID` 断点导致断线重连回退丢失增量事件。
                        let ev = Event::default().event("heartbeat").data(payload);
                        return Some((Ok::<_, Infallible>(ev), (rx, sid, ticker, kernel, bus, last_seq)));
                    }
                }
            }
        },
    );

    Sse::new(futures_util::StreamExt::chain(first, live))
        .keep_alive(KeepAlive::new().interval(Duration::from_secs(30)))
}

async fn list_runs(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.runs()).into_response()
}

async fn get_run(
    State(state): State<Arc<AppState>>,
    Path(run_id): Path<String>,
) -> Response {
    match state.kernel.get_run(&run_id) {
        Some(run) => Json(run).into_response(),
        None => not_found(format!("Run '{run_id}' not found")),
    }
}

async fn cancel_run(
    State(state): State<Arc<AppState>>,
    Path(run_id): Path<String>,
) -> Response {
    let ok = state.kernel.cancel_run(&run_id).await;
    Json(BoolResponseDto { ok }).into_response()
}

async fn get_session_permission(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let perm = state.kernel.permission_state(&id).await;
    Json(perm).into_response()
}

async fn request_session_permission(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<PermissionChangeRequestDto>,
) -> Response {
    let perm = state.kernel.request_permission_change(&id, body.mode).await;
    Json(perm).into_response()
}

async fn confirm_session_permission(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<PermissionChallengeDto>,
) -> Response {
    let perm = state
        .kernel
        .confirm_permission_change(&id, &body.challenge_id)
        .await;
    Json(perm).into_response()
}

async fn cancel_session_permission(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<PermissionChallengeDto>,
) -> Response {
    let perm = state
        .kernel
        .cancel_permission_change(&id, &body.challenge_id);
    Json(perm).into_response()
}

async fn list_todos(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    Json(state.kernel.todos(&id)).into_response()
}

async fn resolve_approval(
    State(state): State<Arc<AppState>>,
    Path(request_id): Path<String>,
    Json(body): Json<ApprovalResolveDto>,
) -> Response {
    let ok = state.kernel.resolve_approval(
        &body.session_id,
        &request_id,
        body.allow,
        body.remember_pattern,
    );
    Json(BoolResponseDto { ok }).into_response()
}

async fn answer_question(
    State(state): State<Arc<AppState>>,
    Path(question_id): Path<String>,
    Json(body): Json<QuestionAnswerDto>,
) -> Response {
    let ok = state
        .kernel
        .answer_question(&body.session_id, &question_id, body.answer);
    Json(BoolResponseDto { ok }).into_response()
}
