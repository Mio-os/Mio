use crate::event_bus::now_epoch_ms;
use crate::{not_found, AppState};
use axum::extract::{Path, Query, State};
use axum::http::header::CONTENT_TYPE;
use axum::response::sse::{Event, KeepAlive, Sse};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use futures_util::stream::{self, Stream};
use mio_model::{
    invalidate_scopes, BoolResponseDto, ServerEvent, ServerEventEnvelope,
    SessionLogDetailRequestDto, SessionLogPageRequestDto, StringValueDto,
};
use serde::Deserialize;
use std::convert::Infallible;
use std::sync::Arc;
use std::time::Duration;

const DEFAULT_LOG_LIMIT: usize = 2000;
const MAX_LOG_LIMIT: usize = 5000;

/// 活体数据流探针（Flow Tap）、会话轨迹日志与网络抓包路由：
/// - `GET /api/v1/flow/snapshot?sessionId=...`
/// - `GET /api/v1/flow/stream?sessionId=...`（独立外挂 SSE，无人订阅零高频开销）
/// - `GET /api/v1/session-logs/{sessionId}`
/// - `GET /api/v1/session-logs/snapshots/{hash}`
/// - `GET /api/v1/network-logs`、`GET /api/v1/network-logs/{id}/request-body`、`DELETE /api/v1/network-logs`
pub fn observability_routes() -> Router<Arc<AppState>> {
    Router::new()
        .route("/flow/snapshot", get(flow_snapshot))
        .route("/flow/stream", get(flow_stream))
        .route("/session-logs/snapshots/{hash}", get(get_prompt_snapshot))
        .route("/session-logs/{sessionId}", get(read_session_logs))
        .route(
            "/session-logs/{sessionId}/indexed",
            get(read_session_logs_indexed),
        )
        .route(
            "/session-logs/{sessionId}/page-before",
            post(page_session_logs_before),
        )
        .route(
            "/session-logs/{sessionId}/detail",
            post(read_session_log_detail),
        )
        .route(
            "/network-logs",
            get(list_network_logs).delete(clear_network_logs),
        )
        .route(
            "/network-logs/{id}/request-body",
            get(get_network_request_body),
        )
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct FlowQuery {
    session_id: Option<String>,
}

async fn flow_snapshot(
    State(state): State<Arc<AppState>>,
    Query(query): Query<FlowQuery>,
) -> Response {
    let snap = state
        .kernel
        .trace()
        .flow
        .snapshot(query.session_id.as_deref());
    Json(snap).into_response()
}

async fn flow_stream(
    State(state): State<Arc<AppState>>,
    Query(query): Query<FlowQuery>,
) -> Sse<impl Stream<Item = Result<Event, Infallible>>> {
    let (snapshot, sub) = state.kernel.trace().flow.subscribe(query.session_id);
    let snap_payload = serde_json::to_string(&snapshot).unwrap_or_else(|_| "{}".to_string());
    let first = stream::once(async move {
        Ok::<_, Infallible>(Event::default().event("flow_snapshot").data(snap_payload))
    });

    let first_tick = tokio::time::Instant::now() + Duration::from_secs(15);
    let live = stream::unfold(
        (sub, tokio::time::interval_at(first_tick, Duration::from_secs(15))),
        |(mut sub, mut ticker)| async move {
            ticker.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
            tokio::select! {
                maybe_sig = sub.recv() => {
                    let sig = maybe_sig?;
                    let payload = serde_json::to_string(&sig).unwrap_or_else(|_| "{}".to_string());
                    let ev = Event::default()
                        .event("flow_signal")
                        .id(sig.seq.to_string())
                        .data(payload);
                    Some((Ok::<_, Infallible>(ev), (sub, ticker)))
                }
                _ = ticker.tick() => {
                    let now = now_epoch_ms();
                    let hb = ServerEventEnvelope {
                        seq: 0,
                        timestamp_ms: now,
                        event: ServerEvent::Heartbeat {
                            server_time_ms: now,
                            resumed: false,
                        },
                    };
                    let payload = serde_json::to_string(&hb).unwrap_or_else(|_| "{}".to_string());
                    Some((Ok::<_, Infallible>(Event::default().event("heartbeat").data(payload)), (sub, ticker)))
                }
            }
        },
    );

    Sse::new(futures_util::StreamExt::chain(first, live))
        .keep_alive(KeepAlive::new().interval(Duration::from_secs(30)))
}

#[derive(Debug, Deserialize)]
struct SessionLogQuery {
    limit: Option<usize>,
}

async fn read_session_logs(
    State(state): State<Arc<AppState>>,
    Path(session_id): Path<String>,
    Query(query): Query<SessionLogQuery>,
) -> Response {
    let limit = query.limit.unwrap_or(DEFAULT_LOG_LIMIT).min(MAX_LOG_LIMIT);
    let trace = state.kernel.trace().clone();
    match tokio::task::spawn_blocking(move || trace.read_tail(&session_id, limit)).await {
        Ok(events) => Json(events).into_response(),
        Err(e) => crate::internal_error(e.to_string()),
    }
}

async fn read_session_logs_indexed(
    State(state): State<Arc<AppState>>,
    Path(session_id): Path<String>,
) -> Response {
    let trace = state.kernel.trace().clone();
    match tokio::task::spawn_blocking(move || trace.read_indexed(&session_id)).await {
        Ok(indexed) => Json(indexed).into_response(),
        Err(e) => crate::internal_error(e.to_string()),
    }
}

async fn page_session_logs_before(
    State(state): State<Arc<AppState>>,
    Path(session_id): Path<String>,
    Json(body): Json<SessionLogPageRequestDto>,
) -> Response {
    let trace = state.kernel.trace().clone();
    let limit = body.limit.min(MAX_LOG_LIMIT);
    match tokio::task::spawn_blocking(move || {
        trace.page_before(&session_id, body.before.as_ref(), limit)
    })
    .await
    {
        Ok(page) => Json(page).into_response(),
        Err(e) => crate::internal_error(e.to_string()),
    }
}

async fn read_session_log_detail(
    State(state): State<Arc<AppState>>,
    Path(session_id): Path<String>,
    Json(body): Json<SessionLogDetailRequestDto>,
) -> Response {
    let trace = state.kernel.trace().clone();
    match tokio::task::spawn_blocking(move || trace.read_detail(&session_id, &body.entry)).await {
        Ok(Some(detail)) => Json(detail).into_response(),
        Ok(None) => not_found("Session event detail not found"),
        Err(e) => crate::internal_error(e.to_string()),
    }
}

async fn get_prompt_snapshot(
    State(state): State<Arc<AppState>>,
    Path(hash): Path<String>,
) -> Response {
    let trace = state.kernel.trace().clone();
    let hash_for_err = hash.clone();
    match tokio::task::spawn_blocking(move || trace.read_snapshot(&hash)).await {
        Ok(Some(text)) => Json(StringValueDto::some(text)).into_response(),
        Ok(None) => not_found(format!("Snapshot '{hash_for_err}' not found")),
        Err(e) => crate::internal_error(e.to_string()),
    }
}

async fn list_network_logs(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.trace().network_logs.list()).into_response()
}

async fn get_network_request_body(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let logs = state.kernel.trace().network_logs.clone();
    let id_for_err = id.clone();
    match tokio::task::spawn_blocking(move || logs.request_body(&id)).await {
        Ok(Some(body)) => ([(CONTENT_TYPE, "application/octet-stream")], body).into_response(),
        Ok(None) => not_found(format!("Request body '{id_for_err}' not found")),
        Err(e) => crate::internal_error(e.to_string()),
    }
}

async fn clear_network_logs(State(state): State<Arc<AppState>>) -> Response {
    state.kernel.trace().network_logs.clear();
    state.event_bus.invalidate(invalidate_scopes::NET_LOG, None);
    Json(BoolResponseDto { ok: true }).into_response()
}
