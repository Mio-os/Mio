pub mod auth;
pub mod auth_routes;
pub mod auth_store;
pub mod auth_store_tokens;
pub mod auth_store_totp;
pub mod auth_totp_routes;
pub mod config;
pub mod event_bus;
pub mod routes;
pub mod totp;
pub mod web_auth;
pub mod web_static;

use crate::auth::ServerAuth;
use crate::event_bus::{now_epoch_ms, ServerEventBus};
use crate::web_auth::{AuthRouterState, WebAuthManager, WebRuntimeConfig};
use crate::web_static::{serve_web_fallback, StaticWebDir};
use axum::extract::{Query, Request, State};
use axum::http::header::{HeaderName, HOST};
use axum::http::{HeaderMap, HeaderValue, StatusCode, Uri};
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
use tower_http::cors::{AllowOrigin, Any, CorsLayer};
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
        set.insert(capabilities::WORKSPACE.to_string());
        set.insert(capabilities::SKILLS.to_string());
        set.insert(capabilities::KNOWLEDGE.to_string());
        set.insert(capabilities::MEMORY.to_string());
        set.insert(capabilities::AUTOMATION.to_string());
        set.insert(capabilities::PLUGINS.to_string());
        set.insert(capabilities::MEDIA.to_string());
        set.insert(capabilities::STATS.to_string());
        set.insert(capabilities::WEB_SEARCH.to_string());
        set.insert(capabilities::VOICE.to_string());
        set.insert(capabilities::CREATION.to_string());
        set.insert(capabilities::OBSERVABILITY_FLOW.to_string());
        for cap in self.kernel.platform().resolved_capabilities() {
            set.insert(cap);
        }
        set
    }
}

pub fn build_router(state: Arc<AppState>) -> Router {
    let sidecar_mode = state.auth.is_token_required();
    build_router_with_web(
        state,
        WebRuntimeConfig {
            sidecar_mode,
            ..Default::default()
        },
    )
}

pub fn build_router_with_web(state: Arc<AppState>, web_cfg: WebRuntimeConfig) -> Router {
    spawn_kernel_event_bridge(&state.kernel, &state.event_bus);

    let static_web = web_cfg
        .web_dir
        .as_deref()
        .and_then(StaticWebDir::new);
    let effective_cfg = WebRuntimeConfig {
        web_dir: static_web.as_ref().map(|w| w.root().to_path_buf()),
        web_password: web_cfg.web_password,
        hide_lock_profile: web_cfg.hide_lock_profile,
        sidecar_mode: web_cfg.sidecar_mode,
        auth_store: web_cfg.auth_store,
    };
    let web_auth = Arc::new(WebAuthManager::from_config(&effective_cfg));
    let auth_state = AuthRouterState {
        app: state.clone(),
        web_auth,
    };

    let protected_api = Router::new()
        .route("/health", get(health_handler))
        .route("/info", get(info_handler))
        .route("/events", get(events_handler))
        .merge(routes::core::core_routes())
        .merge(routes::sessions::session_message_routes())
        .merge(routes::assets::asset_routes())
        .merge(routes::workspace_assets::workspace_asset_routes())
        .merge(routes::containers::container_routes())
        .merge(routes::host_fs::host_fs_routes())
        .merge(routes::files::file_and_asset_routes())
        .merge(routes::knowledge_memory::knowledge_memory_routes())
        .merge(routes::automations::automation_routes())
        .merge(routes::plugins::plugin_routes())
        .merge(routes::ops::ops_routes())
        .merge(routes::observability::observability_routes())
        .merge(routes::creation::creation_voice_routes())
        .merge(routes::mcp_runtime::mcp_runtime_routes())
        .merge(routes::runtime::runtime_routes())
        .merge(routes::debug_harness::debug_harness_routes())
        .merge(routes::node_background::node_background_routes())
        .merge(routes::sync::sync_routes())
        .with_state(state)
        .layer(axum::Extension(auth_state.web_auth.clone()))
        .layer(axum::extract::DefaultBodyLimit::max(64 * 1024 * 1024))
        .layer(middleware::from_fn_with_state(
            auth_state.clone(),
            bearer_auth_middleware,
        ));

    let api = Router::new()
        .merge(
            auth_routes::auth_routes(auth_state)
                .layer(middleware::from_fn(normalize_extractor_error_middleware)),
        )
        .merge(protected_api);

    let mut root = Router::new().nest(API_PREFIX, api);
    if let Some(web_dir) = static_web {
        let static_router = Router::new().fallback(serve_web_fallback).with_state(web_dir);
        root = root.fallback_service(static_router);
    }

    root.layer(build_cors_layer())
        .layer(TraceLayer::new_for_http())
}

/// 构造收窄的本机/Tauri/同 Host/白名单 CORS 策略：
/// - 放行本机回环（`localhost` / `127.0.0.1` / `[::1]`）与 Tauri 桌面壳（`tauri://localhost` / `http(s)://tauri.localhost`）；
/// - 放行与请求 `Host` 头精确同源的局域网或反代 Web UI；
/// - 放行 `MIO_CORS_ALLOWED_ORIGINS`（逗号分隔）显式配置的额外来源；
/// - 拒绝未知第三方网页来源（如 `https://evil.attacker.com`），防止开放模式下被陌生网页跨域探测。
fn build_cors_layer() -> CorsLayer {
    let extra_allowed: Arc<Vec<String>> = Arc::new(parse_cors_allowed_origins_env());
    CorsLayer::new()
        .allow_origin(AllowOrigin::predicate(move |origin, req_parts| {
            let Ok(origin_str) = origin.to_str() else {
                return false;
            };
            let req_host = req_parts.headers.get(HOST).and_then(|v| v.to_str().ok());
            let req_is_secure = web_auth::is_secure_request(&req_parts.headers);
            is_cors_origin_allowed(origin_str, req_host, req_is_secure, &extra_allowed)
        }))
        .allow_methods(Any)
        .allow_headers(Any)
}

pub fn parse_cors_allowed_origins(raw: &str) -> Vec<String> {
    raw.split(',')
        .map(|s| s.trim().trim_end_matches('/').to_ascii_lowercase())
        .filter(|s| !s.is_empty() && s != "*")
        .collect()
}

fn parse_cors_allowed_origins_env() -> Vec<String> {
    std::env::var("MIO_CORS_ALLOWED_ORIGINS")
        .ok()
        .map(|raw| parse_cors_allowed_origins(&raw))
        .unwrap_or_default()
}

pub fn is_cors_origin_allowed(
    origin: &str,
    request_host: Option<&str>,
    req_is_secure: bool,
    extra_allowed: &[String],
) -> bool {
    let trimmed = origin.trim();
    if trimmed.is_empty()
        || trimmed.eq_ignore_ascii_case("null")
        || trimmed.chars().any(char::is_whitespace)
        || trimmed.contains('@')
        || trimmed.contains('?')
        || trimmed.contains('#')
    {
        return false;
    }
    let Some(scheme_end) = trimmed.find("://") else {
        return false;
    };
    let after_scheme = &trimmed[scheme_end + 3..];
    if after_scheme.is_empty() || after_scheme.contains('/') {
        return false;
    }
    let Ok(uri) = trimmed.parse::<Uri>() else {
        return false;
    };
    let Some(scheme) = uri.scheme_str().map(str::to_ascii_lowercase) else {
        return false;
    };
    let Some(host) = uri.host().map(str::to_ascii_lowercase) else {
        return false;
    };
    let Some(authority) = uri.authority().map(|a| a.as_str().to_ascii_lowercase()) else {
        return false;
    };
    if scheme == "tauri" && host == "localhost" && uri.port_u16().is_none() {
        return true;
    }
    if scheme != "http" && scheme != "https" {
        return false;
    }
    if matches!(
        host.as_str(),
        "localhost" | "127.0.0.1" | "[::1]" | "tauri.localhost"
    ) {
        return true;
    }
    if let Some(req_host_raw) = request_host.map(str::trim).filter(|s| !s.is_empty()) {
        if !(req_is_secure && scheme == "http") {
            let req_host = req_host_raw.to_ascii_lowercase();
            if authority == req_host {
                return true;
            }
            let default_port = if scheme == "https" { 443 } else { 80 };
            if (uri.port_u16() == Some(default_port) && host == req_host)
                || (uri.port_u16().is_none() && req_host == format!("{host}:{default_port}"))
            {
                return true;
            }
        }
    }
    let normalized = trimmed.to_ascii_lowercase();
    extra_allowed.iter().any(|allowed| allowed == &normalized)
}

/// 将 `AgentKernel` 发出的所有实时流式事件桥接到统一的 `ServerEventBus`（`/api/v1/events`）。
fn spawn_kernel_event_bridge(kernel: &AgentKernel, event_bus: &ServerEventBus) {
    let mut rx = kernel.subscribe_events();
    let bus = event_bus.clone();
    tokio::spawn(async move {
        loop {
            match rx.recv().await {
                Ok(event) => {
                    bus.publish(event);
                }
                Err(RecvError::Lagged(n)) => {
                    tracing::warn!(skipped = n, "kernel event bridge lagged; broadcasting Invalidate(ALL)");
                    bus.invalidate(mio_model::invalidate_scopes::ALL, None);
                }
                Err(RecvError::Closed) => break,
            }
        }
    });
}

async fn bearer_auth_middleware(
    State(auth_state): State<AuthRouterState>,
    mut req: Request,
    next: Next,
) -> Response {
    let path = req.uri().path().to_string();
    let is_health = path == format!("{API_PREFIX}/health") || path == "/health";
    let is_media_content =
        path == format!("{API_PREFIX}/media/content") || path == "/media/content";
    let is_signed_media = if is_media_content {
        auth_state
            .web_auth
            .verify_signed_media_async(
                &auth_state.app.auth,
                req.uri().query().map(str::to_string),
            )
            .await
    } else {
        false
    };

    if !is_health && !is_signed_media {
        let Some(principal) = auth_state
            .web_auth
            .resolve_principal_async(&auth_state.app.auth, req.headers().clone())
            .await
        else {
            let mut resp = (
                StatusCode::UNAUTHORIZED,
                Json(ApiError::new(
                    error_codes::UNAUTHORIZED,
                    "Missing or invalid credentials",
                )),
            )
                .into_response();
            attach_protocol_header(&mut resp);
            return resp;
        };
        // 全局业务写接口同源 CSRF 防护：Cookie 鉴权下的非只读请求（POST/PUT/PATCH/DELETE）必须严格通过同源校验。
        let is_safe_method = matches!(
            *req.method(),
            axum::http::Method::GET | axum::http::Method::HEAD | axum::http::Method::OPTIONS
        );
        if !is_safe_method
            && matches!(
                principal,
                crate::auth::RequestPrincipal::AdminSession {
                    via_cookie: true,
                    ..
                }
            )
            && !crate::web_auth::verify_same_origin_csrf(req.headers())
        {
            let mut resp = (
                StatusCode::FORBIDDEN,
                Json(ApiError::new(
                    error_codes::FORBIDDEN,
                    "跨源安全请求被拦截（CSRF 校验失败）",
                )),
            )
                .into_response();
            attach_protocol_header(&mut resp);
            return resp;
        }
        req.extensions_mut().insert(principal);
    }

    let resp = next.run(req).await;
    let mut resp = normalize_extractor_error(resp).await;
    attach_protocol_header(&mut resp);
    resp
}

async fn normalize_extractor_error_middleware(req: Request, next: Next) -> Response {
    let resp = next.run(req).await;
    let mut resp = normalize_extractor_error(resp).await;
    attach_protocol_header(&mut resp);
    resp
}

/// 将 Axum 内置 `Json`/`Query`/`Path`/`DefaultBodyLimit` 提取器产生的 `text/plain` 拒绝统一转为标准 `ApiError JSON`。
async fn normalize_extractor_error(resp: Response) -> Response {
    let status = resp.status();
    if !matches!(
        status,
        StatusCode::BAD_REQUEST
            | StatusCode::UNPROCESSABLE_ENTITY
            | StatusCode::UNSUPPORTED_MEDIA_TYPE
            | StatusCode::PAYLOAD_TOO_LARGE
    ) {
        return resp;
    }
    let is_plain_text = resp
        .headers()
        .get(axum::http::header::CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .map(|ct| mio_model::starts_with_ignore_ascii_case(ct.trim(), "text/plain"))
        .unwrap_or(false);
    if !is_plain_text {
        return resp;
    }
    let bytes = axum::body::to_bytes(resp.into_body(), 16 * 1024)
        .await
        .unwrap_or_default();
    let msg = String::from_utf8_lossy(&bytes).trim().to_string();
    let message = if msg.is_empty() {
        "Invalid request payload".to_string()
    } else {
        msg
    };
    if status == StatusCode::PAYLOAD_TOO_LARGE {
        return (
            StatusCode::PAYLOAD_TOO_LARGE,
            Json(ApiError::new("PAYLOAD_TOO_LARGE", message)),
        )
            .into_response();
    }
    (
        StatusCode::BAD_REQUEST,
        Json(ApiError::new(error_codes::BAD_REQUEST, message)),
    )
        .into_response()
}

pub(crate) fn attach_protocol_header(resp: &mut Response) {
    let name = HeaderName::from_static("x-mio-protocol");
    debug_assert_eq!(name.as_str(), HEADER_PROTOCOL.to_ascii_lowercase());
    if let Ok(val) = HeaderValue::from_str(&PROTOCOL_VERSION.to_string()) {
        resp.headers_mut().insert(name, val);
    }
}

pub(crate) fn verify_signed_media_query(secret: &str, query: Option<&str>) -> bool {
    let Some(q) = query else {
        return false;
    };
    let mut reference = None;
    let mut sig = None;
    for pair in q.split('&') {
        if let Some((k, v)) = pair.split_once('=') {
            match k {
                "ref" => reference = Some(percent_decode_query(v)),
                "sig" => sig = Some(percent_decode_query(v)),
                _ => {}
            }
        }
    }
    match (reference, sig) {
        (Some(r), Some(s)) => mio_kernel::MediaStore::verify_token(secret, &r, &s),
        _ => false,
    }
}

pub(crate) fn percent_encode_query(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    for b in raw.bytes() {
        if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~') {
            out.push(b as char);
        } else {
            use std::fmt::Write;
            let _ = write!(&mut out, "%{b:02X}");
        }
    }
    out
}

fn percent_decode_query(raw: &str) -> String {
    let bytes = raw.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'+' {
            out.push(b' ');
            i += 1;
        } else if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let Ok(hex) = std::str::from_utf8(&bytes[i + 1..i + 3]) {
                if let Ok(v) = u8::from_str_radix(hex, 16) {
                    out.push(v);
                    i += 3;
                    continue;
                }
            }
            out.push(bytes[i]);
            i += 1;
        } else {
            out.push(bytes[i]);
            i += 1;
        }
    }
    String::from_utf8_lossy(&out).to_string()
}

async fn health_handler() -> Json<HealthResponse> {
    Json(HealthResponse::default())
}

async fn info_handler(State(state): State<Arc<AppState>>) -> Json<ServerInfoResponse> {
    let platform_adapters = state.kernel.platform();
    let p = &platform_adapters.platform_name;
    let platform = if p.trim().is_empty() {
        std::env::consts::OS.to_string()
    } else {
        p.clone()
    };
    let sandbox_backend = platform_adapters
        .sandbox_executor
        .as_ref()
        .map(|s| s.backend_name().to_string());
    let sandbox_ready = platform_adapters
        .sandbox_executor
        .as_ref()
        .map(|s| s.is_ready())
        .unwrap_or(false);
    Json(ServerInfoResponse {
        node_id: state.node_id.clone(),
        name: state.node_name.clone(),
        os_name: std::env::consts::OS.to_string(),
        arch: std::env::consts::ARCH.to_string(),
        protocol_version: PROTOCOL_VERSION,
        capabilities: state.capabilities(),
        platform,
        runtime_mode: "server".to_string(),
        sandbox_backend,
        sandbox_ready,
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

    let sub = state.event_bus.subscribe_resync(after_seq);
    let mut initial_frames: Vec<Result<Event, Infallible>> =
        Vec::with_capacity(2 + sub.replay.len());
    initial_frames.push(Ok(make_heartbeat_event(sub.resumed)));
    if sub.need_full_invalidate {
        let now = now_epoch_ms();
        let inv = ServerEventEnvelope {
            seq: sub.latest_seq,
            timestamp_ms: now,
            event: ServerEvent::Invalidate {
                scope: mio_model::invalidate_scopes::ALL.to_string(),
                id: None,
                reply_id: None,
                message: None,
                versions: None,
            },
        };
        initial_frames.push(Ok(make_envelope_event(&inv)));
    }
    for env in sub.replay {
        initial_frames.push(Ok(make_envelope_event(&env)));
    }

    let initial = stream::iter(initial_frames);
    let first_tick = tokio::time::Instant::now() + Duration::from_secs(15);
    let mut ticker = tokio::time::interval_at(first_tick, Duration::from_secs(15));
    ticker.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
    let bus_for_lag = state.event_bus.clone();
    let initial_last_seq = sub.latest_seq;
    let live = stream::unfold(
        (sub.rx, ticker, bus_for_lag, initial_last_seq),
        |(mut rx, mut ticker, bus, mut last_seq)| async move {
            loop {
                tokio::select! {
                    res = rx.recv() => match res {
                        Ok(env) => {
                            if env.seq <= last_seq {
                                continue;
                            }
                            last_seq = env.seq;
                            return Some((Ok::<_, Infallible>(make_envelope_event(&env)), (rx, ticker, bus, last_seq)));
                        }
                        Err(RecvError::Lagged(_)) => {
                            let resync = bus.subscribe_resync(None);
                            rx = resync.rx;
                            last_seq = last_seq.max(resync.latest_seq);
                            let inv = ServerEventEnvelope {
                                seq: last_seq,
                                timestamp_ms: now_epoch_ms(),
                                event: ServerEvent::Invalidate {
                                    scope: mio_model::invalidate_scopes::ALL.to_string(),
                                    id: None,
                                    reply_id: None,
                                    message: None,
                                    versions: None,
                                },
                            };
                            return Some((Ok::<_, Infallible>(make_envelope_event(&inv)), (rx, ticker, bus, last_seq)));
                        }
                        Err(RecvError::Closed) => return None,
                    },
                    _ = ticker.tick() => {
                        return Some((Ok::<_, Infallible>(make_heartbeat_event(false)), (rx, ticker, bus, last_seq)));
                    }
                }
            }
        },
    );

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

pub(crate) fn bad_request(msg: impl Into<String>) -> Response {
    (
        StatusCode::BAD_REQUEST,
        Json(ApiError::new(error_codes::BAD_REQUEST, msg)),
    )
        .into_response()
}

pub(crate) fn not_implemented(feature: impl Into<String>) -> Response {
    (
        StatusCode::NOT_IMPLEMENTED,
        Json(ApiError::new(
            error_codes::NOT_IMPLEMENTED,
            format!("Capability '{}' is not available on this node", feature.into()),
        )),
    )
        .into_response()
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
    use axum::http::header::{AUTHORIZATION, CONTENT_TYPE};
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

    #[tokio::test]
    async fn end_to_end_chat_send_streams_part_patches_and_persists_with_0ms_promotion() {
        use axum::routing::post;
        use mio_model::{ChatMessagePart, PartPatchCodec};
        use tokio::net::TcpListener;

        // 1. 本地 mock OpenAI SSE 服务
        let mock_llm = Router::new().route(
            "/chat/completions",
            post(|| async {
                let sse = concat!(
                    "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"先思考一下\"},\"finish_reason\":null}]}\n\n",
                    "data: {\"choices\":[{\"delta\":{\"content\":\"你好，\"},\"finish_reason\":null}]}\n\n",
                    "data: {\"choices\":[{\"delta\":{\"content\":\"我是 Rust 版 Mio！\"},\"finish_reason\":\"stop\"}]}\n\n",
                    "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":30,\"completion_tokens\":12}}\n\n",
                    "data: [DONE]\n\n"
                );
                axum::response::Response::builder()
                    .status(StatusCode::OK)
                    .header(CONTENT_TYPE, "text/event-stream")
                    .body(Body::from(sse))
                    .unwrap()
            }),
        );
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let llm_addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            axum::serve(listener, mock_llm).await.unwrap();
        });

        let (app, bus) = test_app();
        let mut rx = bus.subscribe(None).2;

        // 2. 通过 REST 注册 Provider 和 Chat Model
        let put_prov = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("PUT")
                    .uri("/api/v1/providers/p-mock")
                    .header(AUTHORIZATION, "Bearer tok-123")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(format!(
                        r#"{{"id":"p-mock","name":"Mock","type":"OpenAI","baseUrl":"http://{llm_addr}","apiKey":"sk-mock"}}"#
                    )))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(put_prov.status(), StatusCode::OK);

        let add_model = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri("/api/v1/models")
                    .header(AUTHORIZATION, "Bearer tok-123")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(
                        r#"{"id":"m-mock","wireId":"gpt-mock","name":"GPT Mock","providerId":"p-mock","type":"CHAT"}"#,
                    ))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(add_model.status(), StatusCode::OK);

        // 3. 懒创建发送首条消息
        let send_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri("/api/v1/sessions/send")
                    .header(AUTHORIZATION, "Bearer tok-123")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(
                        r#"{"sessionId":null,"newChat":{"assistantId":"","modelId":"m-mock"},"parts":[{"type":"text","content":"你好 Mio"}],"requestId":"req-1"}"#,
                    ))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(send_resp.status(), StatusCode::OK);
        let send_bytes = send_resp.into_body().collect().await.unwrap().to_bytes();
        let send_json: serde_json::Value = serde_json::from_slice(&send_bytes).unwrap();
        assert_eq!(send_json["accepted"], true);
        let session_id = send_json["sessionId"].as_str().unwrap().to_string();

        // 4. 从统一 SSE 总线收集事件直到 Terminal(completed)
        let mut saw_started = false;
        let mut saw_stats = false;
        let mut saw_0ms_invalidate = false;
        let mut saw_ended = false;
        let mut reconstructed: Vec<ChatMessagePart> = Vec::new();
        let mut expected_rev: i64 = 0;

        tokio::time::timeout(Duration::from_secs(5), async {
            loop {
                let env = rx.recv().await.unwrap();
                match env.event {
                    ServerEvent::DisplayStarted { session_id: s, .. } if s == session_id => {
                        saw_started = true;
                    }
                    ServerEvent::DisplayPartsDelta {
                        session_id: s,
                        base_rev,
                        rev,
                        ops,
                        ..
                    } if s == session_id => {
                        assert_eq!(base_rev, expected_rev);
                        assert_eq!(rev, expected_rev + 1);
                        expected_rev = rev;
                        PartPatchCodec::apply(&mut reconstructed, &ops);
                    }
                    ServerEvent::DisplayStats { session_id: s, .. } if s == session_id => {
                        saw_stats = true;
                    }
                    ServerEvent::Invalidate {
                        scope,
                        id: Some(s),
                        reply_id: Some(_),
                        message: Some(msg),
                        versions: Some(vers),
                    } if scope == "messages" && s == session_id => {
                        assert!(!vers.is_empty());
                        assert!(msg.parts.iter().any(|p| matches!(
                            p,
                            ChatMessagePart::Text { content } if content == "你好，我是 Rust 版 Mio！"
                        )));
                        saw_0ms_invalidate = true;
                    }
                    ServerEvent::DisplayEnded { session_id: s, .. } if s == session_id => {
                        saw_ended = true;
                    }
                    ServerEvent::Terminal {
                        session_id: s,
                        kind,
                        ..
                    } if s == session_id => {
                        assert_eq!(kind, "COMPLETED");
                        break;
                    }
                    _ => {}
                }
            }
        })
        .await
        .expect("timed out waiting for streaming completion");

        assert!(saw_started);
        assert!(saw_stats);
        assert!(saw_0ms_invalidate);
        assert!(saw_ended);
        assert_eq!(reconstructed.len(), 2);
        assert_eq!(
            reconstructed[1],
            ChatMessagePart::Text {
                content: "你好，我是 Rust 版 Mio！".into()
            }
        );

        // 5. 校验 SQLite 持久化的完整时间线（用户 + 助手共 2 条）
        let timeline = app
            .oneshot(
                Request::builder()
                    .uri(format!("/api/v1/sessions/{session_id}/messages"))
                    .header(AUTHORIZATION, "Bearer tok-123")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(timeline.status(), StatusCode::OK);
        let tl_bytes = timeline.into_body().collect().await.unwrap().to_bytes();
        let tl_json: serde_json::Value = serde_json::from_slice(&tl_bytes).unwrap();
        assert_eq!(tl_json["messages"].as_array().unwrap().len(), 2);
    }

    #[tokio::test]
    async fn end_to_end_stop_mid_stream_persists_partial_reply() {
        use axum::routing::post;
        use tokio::net::TcpListener;

        // 模拟流式吐出一句后卡住 5 秒
        let mock_llm = Router::new().route(
            "/chat/completions",
            post(|| async {
                let s = stream::unfold(0u8, |state| async move {
                    match state {
                        0 => Some((
                            Ok::<_, Infallible>(axum::body::Bytes::from(
                                "data: {\"choices\":[{\"delta\":{\"content\":\"半截回答\"},\"finish_reason\":null}]}\n\n",
                            )),
                            1,
                        )),
                        1 => {
                            tokio::time::sleep(Duration::from_secs(5)).await;
                            None
                        }
                        _ => None,
                    }
                });
                axum::response::Response::builder()
                    .status(StatusCode::OK)
                    .header(CONTENT_TYPE, "text/event-stream")
                    .body(Body::from_stream(s))
                    .unwrap()
            }),
        );
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let llm_addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            axum::serve(listener, mock_llm).await.unwrap();
        });

        let (app, bus) = test_app();
        let mut rx = bus.subscribe(None).2;

        let _ = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("PUT")
                    .uri("/api/v1/providers/p-slow")
                    .header(AUTHORIZATION, "Bearer tok-123")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(format!(
                        r#"{{"id":"p-slow","name":"Slow","type":"OpenAI","baseUrl":"http://{llm_addr}","apiKey":"sk-slow"}}"#
                    )))
                    .unwrap(),
            )
            .await
            .unwrap();
        let _ = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri("/api/v1/models")
                    .header(AUTHORIZATION, "Bearer tok-123")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(
                        r#"{"id":"m-slow","wireId":"gpt-slow","name":"GPT Slow","providerId":"p-slow","type":"CHAT"}"#,
                    ))
                    .unwrap(),
            )
            .await
            .unwrap();

        let send_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri("/api/v1/sessions/send")
                    .header(AUTHORIZATION, "Bearer tok-123")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(
                        r#"{"sessionId":null,"newChat":{"assistantId":"","modelId":"m-slow"},"parts":[{"type":"text","content":"长回答"}],"requestId":"req-2"}"#,
                    ))
                    .unwrap(),
            )
            .await
            .unwrap();
        let send_bytes = send_resp.into_body().collect().await.unwrap().to_bytes();
        let send_json: serde_json::Value = serde_json::from_slice(&send_bytes).unwrap();
        let session_id = send_json["sessionId"].as_str().unwrap().to_string();

        // 等到第一段 delta 到达后立即发出 /stop
        tokio::time::timeout(Duration::from_secs(3), async {
            loop {
                let env = rx.recv().await.unwrap();
                if matches!(
                    env.event,
                    ServerEvent::DisplayPartsDelta {
                        session_id: ref s,
                        ..
                    } if *s == session_id
                ) {
                    break;
                }
            }
        })
        .await
        .expect("expected first delta");

        let stop_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri(format!("/api/v1/sessions/{session_id}/stop"))
                    .header(AUTHORIZATION, "Bearer tok-123")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(stop_resp.status(), StatusCode::OK);

        // 等待 Terminal(cancelled)
        tokio::time::timeout(Duration::from_secs(3), async {
            loop {
                let env = rx.recv().await.unwrap();
                if let ServerEvent::Terminal {
                    session_id: s,
                    kind,
                    ..
                } = env.event
                {
                    if s == session_id {
                        assert_eq!(kind, "CANCELLED");
                        break;
                    }
                }
            }
        })
        .await
        .expect("expected cancelled terminal");

        // 验证半成品“半截回答”已通过非取消落盘路径存入 SQLite
        let timeline = app
            .oneshot(
                Request::builder()
                    .uri(format!("/api/v1/sessions/{session_id}/messages"))
                    .header(AUTHORIZATION, "Bearer tok-123")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        let tl_bytes = timeline.into_body().collect().await.unwrap().to_bytes();
        let tl_json: serde_json::Value = serde_json::from_slice(&tl_bytes).unwrap();
        let msgs = tl_json["messages"].as_array().unwrap();
        assert_eq!(msgs.len(), 2);
        assert_eq!(msgs[1]["parts"][0]["content"], "半截回答");
    }

    #[tokio::test]
    async fn custom_preset_and_macros_flow_into_outgoing_llm_request() {
        use axum::routing::post;
        use tokio::net::TcpListener;

        let captured_body = Arc::new(std::sync::Mutex::new(Option::<serde_json::Value>::None));
        let cap_clone = captured_body.clone();

        let mock_llm = Router::new().route(
            "/chat/completions",
            post(move |Json(payload): Json<serde_json::Value>| {
                let cap = cap_clone.clone();
                async move {
                    *cap.lock().unwrap() = Some(payload);
                    let sse = concat!(
                        "data: {\"choices\":[{\"delta\":{\"content\":\"OK\"},\"finish_reason\":\"stop\"}]}\n\n",
                        "data: [DONE]\n\n"
                    );
                    axum::response::Response::builder()
                        .status(StatusCode::OK)
                        .header(CONTENT_TYPE, "text/event-stream")
                        .body(Body::from(sse))
                        .unwrap()
                }
            }),
        );
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let llm_addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            axum::serve(listener, mock_llm).await.unwrap();
        });

        let (app, bus) = test_app();
        let mut rx = bus.subscribe(None).2;

        // 注册 Provider、Model、Assistant、Preset 与全局 Config
        let _ = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("PUT")
                    .uri("/api/v1/providers/p-pre")
                    .header(AUTHORIZATION, "Bearer tok-123")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(format!(
                        r#"{{"id":"p-pre","name":"Pre","type":"OpenAI","baseUrl":"http://{llm_addr}","apiKey":"sk-1"}}"#
                    )))
                    .unwrap(),
            )
            .await
            .unwrap();
        let _ = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri("/api/v1/models")
                    .header(AUTHORIZATION, "Bearer tok-123")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(
                        r#"{"id":"m-pre","wireId":"gpt-pre","name":"GPT Pre","providerId":"p-pre","type":"CHAT"}"#,
                    ))
                    .unwrap(),
            )
            .await
            .unwrap();
        let _ = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("PUT")
                    .uri("/api/v1/assistants/a-mio")
                    .header(AUTHORIZATION, "Bearer tok-123")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(
                        r#"{"id":"a-mio","name":"Mio","description":"Rust native assistant"}"#,
                    ))
                    .unwrap(),
            )
            .await
            .unwrap();
        let put_preset = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("PUT")
                    .uri("/api/v1/presets/preset-1")
                    .header(AUTHORIZATION, "Bearer tok-123")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(
                        r#"{"id":"preset-1","name":"My Preset","squashSystemMessages":true,"entries":[{"entryIndex":0,"identifier":"main","name":"Main","enabled":true,"role":"system","content":"Identity={{char}}|Desc={{description}}","systemPrompt":true,"marker":false,"mounted":true},{"entryIndex":1,"identifier":"chatHistory","name":"History","enabled":true,"role":"system","content":"","systemPrompt":true,"marker":true,"mounted":true}]}"#,
                    ))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(put_preset.status(), StatusCode::OK);

        let _ = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("PUT")
                    .uri("/api/v1/config")
                    .header(AUTHORIZATION, "Bearer tok-123")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(r#"{"presetId":"preset-1"}"#))
                    .unwrap(),
            )
            .await
            .unwrap();

        let send_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri("/api/v1/sessions/send")
                    .header(AUTHORIZATION, "Bearer tok-123")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(
                        r#"{"sessionId":null,"newChat":{"assistantId":"a-mio","modelId":"m-pre"},"parts":[{"type":"text","content":"测试预设"}],"requestId":"req-pre"}"#,
                    ))
                    .unwrap(),
            )
            .await
            .unwrap();
        let send_bytes = send_resp.into_body().collect().await.unwrap().to_bytes();
        let send_json: serde_json::Value = serde_json::from_slice(&send_bytes).unwrap();
        let session_id = send_json["sessionId"].as_str().unwrap().to_string();

        tokio::time::timeout(Duration::from_secs(5), async {
            loop {
                let env = rx.recv().await.unwrap();
                if let ServerEvent::Terminal {
                    session_id: s,
                    kind,
                    ..
                } = env.event
                {
                    if s == session_id {
                        assert_eq!(kind, "COMPLETED");
                        break;
                    }
                }
            }
        })
        .await
        .expect("expected completion");

        let body = captured_body
            .lock()
            .unwrap()
            .clone()
            .expect("expected outgoing LLM payload");
        let msgs = body["messages"].as_array().unwrap();
        assert_eq!(msgs[0]["role"], "system");
        assert_eq!(
            msgs[0]["content"],
            "Identity=Mio|Desc=Rust native assistant"
        );
        assert_eq!(msgs[1]["role"], "user");
        assert_eq!(msgs[1]["content"], "测试预设");
    }
}
