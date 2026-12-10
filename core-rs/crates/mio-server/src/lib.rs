pub mod auth;
pub mod config;
pub mod event_bus;
pub mod routes;

use crate::auth::ServerAuth;
use crate::event_bus::{now_epoch_ms, ServerEventBus};
use axum::extract::{Query, Request, State};
use axum::http::header::{HeaderName, AUTHORIZATION};
use axum::http::{HeaderMap, HeaderValue, StatusCode};
use axum::middleware::{self, Next};
use axum::response::sse::{Event, KeepAlive, Sse};
use axum::response::{IntoResponse, Response};
use axum::routing::get;
use axum::{Json, Router};
use futures_util::stream::{self, Stream};
use mio_kernel::AgentKernel;
use mio_model::{
    capabilities, error_codes, ApiError, HealthResponse, ServerEvent, ServerEventEnvelope,
    ServerInfoResponse, API_PREFIX, HEADER_PROTOCOL, PROTOCOL_VERSION,
};
use serde::Deserialize;
use std::collections::BTreeSet;
use std::convert::Infallible;
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::broadcast::error::RecvError;
use tower_http::cors::{Any, CorsLayer};
use tower_http::trace::TraceLayer;

#[derive(Clone)]
pub struct AppState {
    pub node_id: String,
    pub node_name: String,
    pub auth: ServerAuth,
    pub kernel: AgentKernel,
    pub event_bus: ServerEventBus,
}

impl AppState {
    pub fn capabilities(&self) -> BTreeSet<String> {
        let mut set = BTreeSet::new();
        set.insert(capabilities::CORE_CHAT.to_string());
        set
    }
}

pub fn build_router(state: Arc<AppState>) -> Router {
    let api = Router::new()
        .route("/health", get(health_handler))
        .route("/info", get(info_handler))
        .route("/events", get(events_handler))
        .merge(routes::core::core_routes())
        .layer(middleware::from_fn_with_state(
            state.clone(),
            bearer_auth_middleware,
        ));

    Router::new()
        .nest(API_PREFIX, api)
        .with_state(state)
        .layer(
            CorsLayer::new()
                .allow_origin(Any)
                .allow_methods(Any)
                .allow_headers(Any),
        )
        .layer(TraceLayer::new_for_http())
}

async fn bearer_auth_middleware(
    State(state): State<Arc<AppState>>,
    req: Request,
    next: Next,
) -> Response {
    let path = req.uri().path().to_string();
    let is_health = path == format!("{API_PREFIX}/health") || path == "/health";

    if !is_health {
        let header_val = req
            .headers()
            .get(AUTHORIZATION)
            .and_then(|v| v.to_str().ok());
        if !state.auth.verify_bearer_header(header_val) {
            let mut resp = (
                StatusCode::UNAUTHORIZED,
                Json(ApiError::new(
                    error_codes::UNAUTHORIZED,
                    "Missing or invalid Bearer token",
                )),
            )
                .into_response();
            attach_protocol_header(&mut resp);
            return resp;
        }
    }

    let mut resp = next.run(req).await;
    attach_protocol_header(&mut resp);
    resp
}

fn attach_protocol_header(resp: &mut Response) {
    let name = HeaderName::from_static("x-mio-protocol");
    debug_assert_eq!(name.as_str(), HEADER_PROTOCOL.to_ascii_lowercase());
    if let Ok(val) = HeaderValue::from_str(&PROTOCOL_VERSION.to_string()) {
        resp.headers_mut().insert(name, val);
    }
}

async fn health_handler() -> Json<HealthResponse> {
    Json(HealthResponse::default())
}

async fn info_handler(State(state): State<Arc<AppState>>) -> Json<ServerInfoResponse> {
    let platform = match std::env::consts::OS {
        "windows" => "windows",
        "linux" => "linux",
        "macos" => "macos",
        other => other,
    };
    Json(ServerInfoResponse {
        node_id: state.node_id.clone(),
        name: state.node_name.clone(),
        os_name: std::env::consts::OS.to_string(),
        arch: std::env::consts::ARCH.to_string(),
        protocol_version: PROTOCOL_VERSION,
        capabilities: state.capabilities(),
        platform: platform.to_string(),
        runtime_mode: "server-rs".to_string(),
    })
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct EventsQuery {
    after_seq: Option<i64>,
}

async fn events_handler(
    State(state): State<Arc<AppState>>,
    headers: HeaderMap,
    Query(query): Query<EventsQuery>,
) -> Sse<impl Stream<Item = Result<Event, Infallible>>> {
    let after_seq = headers
        .get("Last-Event-ID")
        .and_then(|v| v.to_str().ok())
        .and_then(|s| s.trim().parse::<i64>().ok())
        .or(query.after_seq);

    let (resumed, replay, rx) = state.event_bus.subscribe(after_seq);
    let mut initial_frames: Vec<Result<Event, Infallible>> = Vec::with_capacity(1 + replay.len());
    initial_frames.push(Ok(make_heartbeat_event(resumed)));
    for env in replay {
        initial_frames.push(Ok(make_envelope_event(&env)));
    }

    let initial = stream::iter(initial_frames);
    let live = stream::unfold((rx, tokio::time::interval(Duration::from_secs(15))), |(mut rx, mut ticker)| async move {
        // 首次 tick 立即就绪，避开首帧重复心跳
        ticker.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
        loop {
            tokio::select! {
                res = rx.recv() => match res {
                    Ok(env) => return Some((Ok::<_, Infallible>(make_envelope_event(&env)), (rx, ticker))),
                    Err(RecvError::Lagged(_)) => continue,
                    Err(RecvError::Closed) => return None,
                },
                _ = ticker.tick() => {
                    return Some((Ok::<_, Infallible>(make_heartbeat_event(false)), (rx, ticker)));
                }
            }
        }
    });

    Sse::new(futures_util::StreamExt::chain(initial, live))
        .keep_alive(KeepAlive::new().interval(Duration::from_secs(30)))
}

fn make_heartbeat_event(resumed: bool) -> Event {
    let now = now_epoch_ms();
    let envelope = ServerEventEnvelope {
        seq: 0,
        timestamp_ms: now,
        event: ServerEvent::Heartbeat {
            server_time_ms: now,
            resumed,
        },
    };
    let payload = serde_json::to_string(&envelope).unwrap_or_else(|_| "{}".to_string());
    Event::default().event("heartbeat").data(payload)
}

fn make_envelope_event(env: &ServerEventEnvelope) -> Event {
    let payload = serde_json::to_string(env).unwrap_or_else(|_| "{}".to_string());
    Event::default()
        .event("event")
        .id(env.seq.to_string())
        .data(payload)
}

pub(crate) fn not_found(msg: impl Into<String>) -> Response {
    (
        StatusCode::NOT_FOUND,
        Json(ApiError::new(error_codes::NOT_FOUND, msg)),
    )
        .into_response()
}

pub(crate) fn internal_error(msg: String) -> Response {
    (
        StatusCode::INTERNAL_SERVER_ERROR,
        Json(ApiError::new(error_codes::INTERNAL_ERROR, msg)),
    )
        .into_response()
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::body::Body;
    use axum::http::header::CONTENT_TYPE;
    use http_body_util::BodyExt;
    use mio_db::MioDb;
    use tower::ServiceExt;

    fn test_app() -> (Router, ServerEventBus) {
        let bus = ServerEventBus::new();
        let state = Arc::new(AppState {
            node_id: "node-rs-test".to_string(),
            node_name: "Test Rust Node".to_string(),
            auth: ServerAuth::new("tok-123"),
            kernel: AgentKernel::new(MioDb::open_in_memory().unwrap()),
            event_bus: bus.clone(),
        });
        (build_router(state), bus)
    }

    #[tokio::test]
    async fn health_is_open_and_sets_protocol_header() {
        let (app, _) = test_app();
        let resp = app
            .oneshot(
                Request::builder()
                    .uri("/api/v1/health")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(resp.status(), StatusCode::OK);
        assert_eq!(resp.headers().get("x-mio-protocol").unwrap(), "1");
        let bytes = resp.into_body().collect().await.unwrap().to_bytes();
        let json: serde_json::Value = serde_json::from_slice(&bytes).unwrap();
        assert_eq!(json["ok"], true);
        assert_eq!(json["protocolVersion"], 1);
    }

    #[tokio::test]
    async fn info_requires_bearer_token() {
        let (app, _) = test_app();
        let unauth = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/api/v1/info")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(unauth.status(), StatusCode::UNAUTHORIZED);

        let ok = app
            .oneshot(
                Request::builder()
                    .uri("/api/v1/info")
                    .header(AUTHORIZATION, "Bearer tok-123")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(ok.status(), StatusCode::OK);
        let bytes = ok.into_body().collect().await.unwrap().to_bytes();
        let json: serde_json::Value = serde_json::from_slice(&bytes).unwrap();
        assert_eq!(json["nodeId"], "node-rs-test");
        assert_eq!(json["protocolVersion"], 1);
    }

    #[tokio::test]
    async fn session_and_message_crud_emits_invalidate_events() {
        let (app, bus) = test_app();
        let mut rx = bus.subscribe(None).2;

        // 1. 创建会话
        let create_session = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("PUT")
                    .uri("/api/v1/sessions/s-100")
                    .header(AUTHORIZATION, "Bearer tok-123")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(
                        r#"{"id":"s-100","title":"First Rust Chat","assistantId":"a1"}"#,
                    ))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(create_session.status(), StatusCode::OK);

        // 2. 追加用户消息
        let append = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri("/api/v1/sessions/s-100/messages/user")
                    .header(AUTHORIZATION, "Bearer tok-123")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(
                        r#"{"id":"m-1","parts":[{"type":"text","content":"你好世界"}],"source":"user"}"#,
                    ))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(append.status(), StatusCode::CREATED);

        // 3. 读回时间线
        let timeline = app
            .oneshot(
                Request::builder()
                    .uri("/api/v1/sessions/s-100/messages")
                    .header(AUTHORIZATION, "Bearer tok-123")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(timeline.status(), StatusCode::OK);
        let bytes = timeline.into_body().collect().await.unwrap().to_bytes();
        let json: serde_json::Value = serde_json::from_slice(&bytes).unwrap();
        assert_eq!(json["messages"].as_array().unwrap().len(), 1);
        assert_eq!(json["messages"][0]["parts"][0]["content"], "你好世界");

        // 4. 校验 SSE 事件总线收到 sessions + messages 两次 invalidate
        let ev1 = rx.try_recv().unwrap();
        let ev2 = rx.try_recv().unwrap();
        assert_eq!(ev1.seq, 1);
        assert_eq!(ev2.seq, 2);
    }
}
