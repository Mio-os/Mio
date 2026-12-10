use crate::{internal_error, not_found, AppState};
use axum::extract::{Path, State};
use axum::http::StatusCode;
use axum::response::sse::{Event, KeepAlive, Sse};
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, post};
use axum::{Json, Router};
use futures_util::stream::{self, Stream};
use mio_model::{
    invalidate_scopes, message_source, ApprovalResolveDto, BoolResponseDto, ChatMessagePart,
    DeleteMessageDto, EditMessageDto, NewChatDto, PermissionChallengeDto,
    PermissionChangeRequestDto, QuestionAnswerDto, RegenerateDto, RegenerateResponseDto,
    RunIdResponseDto, SelectVersionDto, SendChatDto, SendChatResponseDto, ServerEvent,
    ServerEventEnvelope, SubmitExternalDto,
};
use serde_json::json;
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
        .route("/sessions/{id}/enqueue", post(enqueue_steer))
        .route("/sessions/{id}/edit", post(edit_session_message))
        .route("/sessions/{id}/delete-message", post(delete_session_message))
        .route("/sessions/{id}/select-version", post(select_session_version))
        .route("/sessions/{id}/pending", get(list_pending))
        .route("/sessions/{id}/pending/{pendingId}/promote", post(promote_pending))
        .route("/sessions/{id}/pending/{pendingId}", delete(remove_pending))
        .route("/sessions/{id}/pending/{pendingId}/take", post(take_pending))
        .route("/sessions/{id}/stream", get(session_stream))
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
        Err(e) => internal_error(e),
    }
}

async fn send_chat(
    State(state): State<Arc<AppState>>,
    Json(body): Json<SendChatDto>,
) -> Response {
    let created_new = body
        .session_id
        .as_deref()
        .map(|s| s.trim().is_empty())
        .unwrap_or(true);
    match state
        .kernel
        .send_chat(body.session_id, &body.new_chat, body.parts, message_source::USER)
        .await
    {
        Ok((session_id, reply)) => {
            if created_new {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::SESSIONS, Some(session_id.clone()));
            }
            Json(SendChatResponseDto {
                accepted: true,
                session_id,
                run_id: reply.run_id,
                queued: reply.queued,
                message: None,
            })
            .into_response()
        }
        Err(msg) => (
            StatusCode::CONFLICT,
            Json(SendChatResponseDto {
                accepted: false,
                session_id: String::new(),
                run_id: String::new(),
                queued: false,
                message: Some(msg),
            }),
        )
            .into_response(),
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
    let _ = state.kernel.stop_session(&id).await;
    Json(BoolResponseDto { ok: true }).into_response()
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
    match state
        .kernel
        .send_chat(Some(id), &NewChatDto::default(), body.parts, message_source::EXTERNAL)
        .await
    {
        Ok((_sid, reply)) => Json(RunIdResponseDto {
            run_id: reply.run_id,
        })
        .into_response(),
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
    let parts = vec![ChatMessagePart::Text { content: body.text }];
    let mid = body.message_id;
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.edit_message(&mid, &parts))
        .await
    {
        Ok(_) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MESSAGES, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e.to_string()),
    }
}

async fn delete_session_message(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<DeleteMessageDto>,
) -> Response {
    let mid = body.message_id;
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.delete_message(&mid))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MESSAGES, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e.to_string()),
    }
}

async fn select_session_version(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<SelectVersionDto>,
) -> Response {
    let vid = body.version_id;
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.select_version(&vid))
        .await
    {
        Ok(_) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MESSAGES, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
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
    Json(json!({ "parts": parts })).into_response()
}

async fn session_stream(
    State(state): State<Arc<AppState>>,
    Path(session_id): Path<String>,
) -> Sse<impl Stream<Item = Result<Event, Infallible>>> {
    let initial_snap = state.kernel.snapshot(&session_id).await;
    let (_, _, rx) = state.event_bus.subscribe(None);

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

    let live = stream::unfold(
        (rx, session_id, tokio::time::interval(Duration::from_secs(15))),
        |(mut rx, sid, mut ticker)| async move {
            ticker.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
            loop {
                tokio::select! {
                    res = rx.recv() => match res {
                        Ok(env) => {
                            if env.event.session_id() == Some(sid.as_str()) {
                                let payload = serde_json::to_string(&env).unwrap_or_else(|_| "{}".to_string());
                                let ev = Event::default().event("session").id(env.seq.to_string()).data(payload);
                                return Some((Ok::<_, Infallible>(ev), (rx, sid, ticker)));
                            }
                        }
                        Err(RecvError::Lagged(_)) => continue,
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
                        let ev = Event::default().event("session").id("0").data(payload);
                        return Some((Ok::<_, Infallible>(ev), (rx, sid, ticker)));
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
