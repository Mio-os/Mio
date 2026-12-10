pub mod auth;
pub mod config;

use crate::auth::ServerAuth;
use axum::extract::{Query, Request, State};
use axum::http::header::{AUTHORIZATION, HeaderName};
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
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use tower_http::cors::{Any, CorsLayer};
use tower_http::trace::TraceLayer;

#[derive(Clone)]
pub struct AppState {
    pub node_id: String,
    pub node_name: String,
    pub auth: ServerAuth,
    pub kernel: AgentKernel,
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
        .route("/assistants", get(assistants_handler))
        .route("/sessions", get(sessions_handler))
        .route("/providers", get(providers_handler))
        .route("/models", get(models_handler))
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
    headers: HeaderMap,
    Query(query): Query<EventsQuery>,
) -> Sse<impl Stream<Item = Result<Event, Infallible>>> {
    let after_seq = headers
        .get("Last-Event-ID")
        .and_then(|v| v.to_str().ok())
        .and_then(|s| s.trim().parse::<i64>().ok())
        .or(query.after_seq);
    let resumed = after_seq.map(|v| v > 0).unwrap_or(false);

    let first = make_heartbeat_event(resumed);
    let initial = stream::once(async move { Ok::<_, Infallible>(first) });
    let periodic = stream::unfold((), |_| async {
        tokio::time::sleep(Duration::from_secs(15)).await;
        Some((Ok::<_, Infallible>(make_heartbeat_event(false)), ()))
    });

    Sse::new(futures_util::StreamExt::chain(initial, periodic))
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

async fn assistants_handler(State(state): State<Arc<AppState>>) -> Response {
    match state.kernel.db().list_assistants() {
        Ok(list) => Json(list).into_response(),
        Err(err) => internal_error(err.to_string()),
    }
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct SessionsQuery {
    assistant_id: Option<String>,
    parent_session_id: Option<String>,
}

async fn sessions_handler(
    State(state): State<Arc<AppState>>,
    Query(q): Query<SessionsQuery>,
) -> Response {
    let aid = q.assistant_id.as_deref().filter(|s| !s.trim().is_empty());
    let pid = q
        .parent_session_id
        .as_deref()
        .filter(|s| !s.trim().is_empty());
    match state.kernel.db().list_sessions(aid, pid) {
        Ok(list) => Json(list).into_response(),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn providers_handler(State(state): State<Arc<AppState>>) -> Response {
    match state.kernel.db().list_providers() {
        Ok(list) => Json(list).into_response(),
        Err(err) => internal_error(err.to_string()),
    }
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ModelsQuery {
    provider_id: Option<String>,
}

async fn models_handler(
    State(state): State<Arc<AppState>>,
    Query(q): Query<ModelsQuery>,
) -> Response {
    let pid = q.provider_id.as_deref().filter(|s| !s.trim().is_empty());
    match state.kernel.db().list_models(pid) {
        Ok(list) => Json(list).into_response(),
        Err(err) => internal_error(err.to_string()),
    }
}

fn internal_error(msg: String) -> Response {
    (
        StatusCode::INTERNAL_SERVER_ERROR,
        Json(ApiError::new(error_codes::INTERNAL_ERROR, msg)),
    )
        .into_response()
}

fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::body::Body;
    use http_body_util::BodyExt;
    use mio_db::MioDb;
    use tower::ServiceExt;

    fn test_app() -> Router {
        let state = Arc::new(AppState {
            node_id: "node-rs-test".to_string(),
            node_name: "Test Rust Node".to_string(),
            auth: ServerAuth::new("tok-123"),
            kernel: AgentKernel::new(MioDb::open_in_memory().unwrap()),
        });
        build_router(state)
    }

    #[tokio::test]
    async fn health_is_open_and_sets_protocol_header() {
        let app = test_app();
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
        let app = test_app();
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
}
