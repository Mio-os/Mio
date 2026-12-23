//! 节点级云端背景配置与横/竖双槽壁纸 HTTP 路由（`/api/v1/node-background*`）。

use crate::routes::files::{stream_file_range, FILE_RAW_CSP_HEADER};
use crate::{bad_request, internal_error, not_found, AppState};
use axum::body::Bytes;
use axum::extract::{DefaultBodyLimit, Path, Query, State};
use axum::http::header::{
    CACHE_CONTROL, CONTENT_DISPOSITION, CONTENT_LENGTH, CONTENT_SECURITY_POLICY, CONTENT_TYPE,
    ETAG, IF_NONE_MATCH, X_CONTENT_TYPE_OPTIONS,
};
use axum::http::{HeaderMap, HeaderName, HeaderValue, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::get;
use axum::{Json, Router};
use mio_kernel::{NodeBackgroundSlot, ResolvedWallpaperImage, MAX_BACKGROUND_IMAGE_BYTES};
use mio_model::{invalidate_scopes, NodeBackgroundPatchDto};
use serde::Deserialize;
use std::sync::Arc;

pub(crate) const HEADER_RESOLVED_SLOT: HeaderName =
    HeaderName::from_static("x-mio-wallpaper-resolved-slot");

pub fn node_background_routes() -> Router<Arc<AppState>> {
    Router::new()
        .route(
            "/node-background",
            get(get_node_background).put(update_node_background),
        )
        .route(
            "/node-background/image/{slot}",
            get(get_node_background_image)
                .delete(delete_node_background_image)
                .merge(
                    axum::routing::post(upload_node_background_image)
                        .layer(DefaultBodyLimit::max(MAX_BACKGROUND_IMAGE_BYTES)),
                ),
        )
}

#[derive(Debug, Deserialize, Default)]
struct ImageFetchQuery {
    #[serde(default = "default_fallback_true", deserialize_with = "deserialize_opt_bool")]
    fallback: bool,
    #[serde(default)]
    v: Option<String>,
}

fn default_fallback_true() -> bool {
    true
}

pub(crate) fn deserialize_opt_bool<'de, D>(deserializer: D) -> Result<bool, D::Error>
where
    D: serde::Deserializer<'de>,
{
    #[derive(Deserialize)]
    #[serde(untagged)]
    enum BoolOrStr {
        Bool(bool),
        Str(String),
        Num(i64),
    }
    match Option::<BoolOrStr>::deserialize(deserializer)? {
        None => Ok(false),
        Some(BoolOrStr::Bool(b)) => Ok(b),
        Some(BoolOrStr::Num(n)) => Ok(n != 0),
        Some(BoolOrStr::Str(s)) => match s.trim().to_ascii_lowercase().as_str() {
            "1" | "true" | "yes" | "on" => Ok(true),
            "0" | "false" | "no" | "off" | "" => Ok(false),
            other => Err(serde::de::Error::custom(format!(
                "Invalid boolean query value: {other}"
            ))),
        },
    }
}

async fn get_node_background(State(state): State<Arc<AppState>>) -> Response {
    let store = state.kernel.node_background().clone();
    match tokio::task::spawn_blocking(move || store.get()).await {
        Ok(dto) => Json(dto).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn update_node_background(
    State(state): State<Arc<AppState>>,
    Json(body): Json<NodeBackgroundPatchDto>,
) -> Response {
    let store = state.kernel.node_background().clone();
    match tokio::task::spawn_blocking(move || store.patch(&body)).await {
        Ok(Ok(dto)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::NODE_BACKGROUND, None);
            Json(dto).into_response()
        }
        Ok(Err(msg)) => bad_request(msg),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn get_node_background_image(
    State(state): State<Arc<AppState>>,
    Path(raw_slot): Path<String>,
    Query(query): Query<ImageFetchQuery>,
    headers: HeaderMap,
) -> Response {
    let Some(slot) = NodeBackgroundSlot::parse(&raw_slot) else {
        return bad_request("Invalid wallpaper slot (expected 'landscape' or 'portrait')");
    };
    let store = state.kernel.node_background().clone();
    let allow_fallback = query.fallback;
    match tokio::task::spawn_blocking(move || store.resolve_slot_image(slot, allow_fallback)).await
    {
        Ok(Some(resolved)) => {
            build_wallpaper_image_response(resolved, &headers, query.v.as_deref()).await
        }
        Ok(None) => not_found("Node background image not set"),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn upload_node_background_image(
    State(state): State<Arc<AppState>>,
    Path(raw_slot): Path<String>,
    body: Bytes,
) -> Response {
    let Some(slot) = NodeBackgroundSlot::parse(&raw_slot) else {
        return bad_request("Invalid wallpaper slot (expected 'landscape' or 'portrait')");
    };
    let store = state.kernel.node_background().clone();
    match tokio::task::spawn_blocking(move || store.save_slot_bytes(slot, &body)).await {
        Ok(Ok(dto)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::NODE_BACKGROUND, None);
            Json(dto).into_response()
        }
        Ok(Err(msg)) => bad_request(msg),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn delete_node_background_image(
    State(state): State<Arc<AppState>>,
    Path(raw_slot): Path<String>,
) -> Response {
    let Some(slot) = NodeBackgroundSlot::parse(&raw_slot) else {
        return bad_request("Invalid wallpaper slot (expected 'landscape' or 'portrait')");
    };
    let store = state.kernel.node_background().clone();
    match tokio::task::spawn_blocking(move || store.delete_slot(slot)).await {
        Ok(Ok(dto)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::NODE_BACKGROUND, None);
            Json(dto).into_response()
        }
        Ok(Err(msg)) => bad_request(msg),
        Err(e) => internal_error(e.to_string()),
    }
}

pub(crate) async fn build_wallpaper_image_response(
    resolved: ResolvedWallpaperImage,
    headers: &HeaderMap,
    requested_version: Option<&str>,
) -> Response {
    let clean_ver: String = resolved
        .version
        .chars()
        .filter(|c| c.is_ascii_alphanumeric() || matches!(c, '_' | '-' | '.'))
        .collect();
    let etag = if clean_ver.is_empty() {
        None
    } else {
        Some(format!("\"{clean_ver}\""))
    };
    let cache_control = if !clean_ver.is_empty()
        && requested_version
            .map(str::trim)
            .is_some_and(|v| v == clean_ver)
    {
        "private, max-age=31536000, immutable"
    } else {
        "private, no-cache"
    };
    if let Some(ref tag) = etag {
        if headers
            .get_all(IF_NONE_MATCH)
            .iter()
            .filter_map(|v| v.to_str().ok())
            .any(|inm| etag_matches(inm, tag))
        {
            return axum::response::Response::builder()
                .status(StatusCode::NOT_MODIFIED)
                .header(ETAG, tag)
                .header(CACHE_CONTROL, cache_control)
                .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
                .header(CONTENT_SECURITY_POLICY, FILE_RAW_CSP_HEADER)
                .header(HEADER_RESOLVED_SLOT, HeaderValue::from_static(resolved.slot.as_str()))
                .body(axum::body::Body::empty())
                .map(IntoResponse::into_response)
                .unwrap_or_else(|e| internal_error(e.to_string()));
        }
    }

    match stream_file_range(resolved.path, 0, resolved.size_bytes).await {
        Ok(body) => {
            let mut builder = axum::response::Response::builder()
                .status(StatusCode::OK)
                .header(CONTENT_TYPE, resolved.mime)
                .header(CONTENT_LENGTH, resolved.size_bytes.to_string())
                .header(CACHE_CONTROL, cache_control)
                .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
                .header(CONTENT_SECURITY_POLICY, FILE_RAW_CSP_HEADER)
                .header(
                    HEADER_RESOLVED_SLOT,
                    HeaderValue::from_static(resolved.slot.as_str()),
                );
            if let Some(ref tag) = etag {
                builder = builder.header(ETAG, tag);
            }
            builder
                .body(body)
                .map(IntoResponse::into_response)
                .unwrap_or_else(|e| internal_error(e.to_string()))
        }
        Err(e) => internal_error(e.to_string()),
    }
}

pub(crate) fn build_avatar_image_response(
    bytes: Vec<u8>,
    version: &str,
    headers: &HeaderMap,
    requested_version: Option<&str>,
) -> Response {
    let clean_ver: String = version
        .chars()
        .filter(|c| c.is_ascii_alphanumeric() || matches!(c, '_' | '-' | '.'))
        .collect();
    let etag = if clean_ver.is_empty() {
        None
    } else {
        Some(format!("\"{clean_ver}\""))
    };
    let cache_control = if !clean_ver.is_empty()
        && requested_version
            .map(str::trim)
            .is_some_and(|v| v == clean_ver)
    {
        "private, max-age=31536000, immutable"
    } else {
        "private, no-cache"
    };
    if let Some(ref tag) = etag {
        if headers
            .get_all(IF_NONE_MATCH)
            .iter()
            .filter_map(|v| v.to_str().ok())
            .any(|inm| etag_matches(inm, tag))
        {
            return axum::response::Response::builder()
                .status(StatusCode::NOT_MODIFIED)
                .header(ETAG, tag)
                .header(CACHE_CONTROL, cache_control)
                .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
                .header(CONTENT_SECURITY_POLICY, FILE_RAW_CSP_HEADER)
                .body(axum::body::Body::empty())
                .map(IntoResponse::into_response)
                .unwrap_or_else(|e| internal_error(e.to_string()));
        }
    }
    let (mime, force_attachment) = crate::routes::files::detect_safe_image_headers(&bytes);
    let mut builder = axum::response::Response::builder()
        .status(StatusCode::OK)
        .header(CONTENT_TYPE, mime)
        .header(CONTENT_LENGTH, bytes.len().to_string())
        .header(CACHE_CONTROL, cache_control)
        .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
        .header(CONTENT_SECURITY_POLICY, FILE_RAW_CSP_HEADER);
    if let Some(ref tag) = etag {
        builder = builder.header(ETAG, tag);
    }
    if force_attachment {
        builder = builder.header(CONTENT_DISPOSITION, "attachment");
    }
    builder
        .body(axum::body::Body::from(bytes))
        .map(IntoResponse::into_response)
        .unwrap_or_else(|e| internal_error(e.to_string()))
}

pub(crate) fn etag_matches(header_value: &str, expected: &str) -> bool {
    header_value.split(',').any(|item| {
        let token = item.trim();
        token == "*" || token == expected || token.strip_prefix("W/") == Some(expected)
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::auth::ServerAuth;
    use crate::build_router_with_web;
    use crate::event_bus::ServerEventBus;
    use crate::web_auth::WebRuntimeConfig;
    use axum::body::Body;
    use axum::http::{Method, Request};
    use mio_db::MioDb;
    use mio_kernel::AgentKernel;
    use mio_model::NodeBackgroundDto;
    use tower::ServiceExt;

    const PNG_1X1: &[u8] = &[
        0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, b'I', b'H', b'D',
        b'R', 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01, 0x08, 0x02, 0x00, 0x00, 0x00,
    ];

    fn make_app(hide_lock_profile: bool) -> Router {
        let dir = std::env::temp_dir().join(format!("mio-bg-http-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_in_memory().unwrap();
        let kernel = AgentKernel::with_data_dir(db, dir);
        let state = Arc::new(AppState {
            node_id: "node-bg-test".to_string(),
            node_name: "BG Test".to_string(),
            auth: ServerAuth::new("tok-bg-secret".to_string()),
            kernel,
            event_bus: ServerEventBus::new(),
        });
        build_router_with_web(
            state,
            WebRuntimeConfig {
                web_dir: None,
                web_password: None,
                hide_lock_profile,
                sidecar_mode: false,
                auth_store: None,
            },
        )
    }

    #[tokio::test]
    async fn node_background_crud_etag_fallback_and_lock_wallpaper_gate() {
        let app = make_app(false);
        let auth = "Bearer tok-bg-secret";

        // 初始默认纯色，未开启锁屏壁纸
        let resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/api/v1/node-background")
                    .header("Authorization", auth)
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(resp.status(), StatusCode::OK);
        let bytes = axum::body::to_bytes(resp.into_body(), 64 * 1024).await.unwrap();
        let dto: NodeBackgroundDto = serde_json::from_slice(&bytes).unwrap();
        assert_eq!(dto.mode, "solid");
        assert!(!dto.has_landscape);

        // 拒绝 SVG 上传
        let svg_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .method(Method::POST)
                    .uri("/api/v1/node-background/image/landscape")
                    .header("Authorization", auth)
                    .body(Body::from("<svg><script>alert(1)</script></svg>"))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(svg_resp.status(), StatusCode::BAD_REQUEST);

        // 上传横屏 PNG
        let up_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .method(Method::POST)
                    .uri("/api/v1/node-background/image/landscape")
                    .header("Authorization", auth)
                    .body(Body::from(PNG_1X1))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(up_resp.status(), StatusCode::OK);
        let up_dto: NodeBackgroundDto =
            serde_json::from_slice(&axum::body::to_bytes(up_resp.into_body(), 64 * 1024).await.unwrap())
                .unwrap();
        assert_eq!(up_dto.mode, "image");
        assert!(up_dto.has_landscape);

        // 竖屏槽默认回退横屏图并携带 ETag + Resolved-Slot
        let img_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/api/v1/node-background/image/portrait")
                    .header("Authorization", auth)
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(img_resp.status(), StatusCode::OK);
        assert_eq!(
            img_resp.headers().get(HEADER_RESOLVED_SLOT).unwrap(),
            "landscape"
        );
        let etag = img_resp
            .headers()
            .get(ETAG)
            .unwrap()
            .to_str()
            .unwrap()
            .to_string();

        // If-None-Match 命中 304
        let not_mod = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/api/v1/node-background/image/portrait")
                    .header("Authorization", auth)
                    .header(IF_NONE_MATCH, &etag)
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(not_mod.status(), StatusCode::NOT_MODIFIED);

        // fallback=false 时空竖屏槽返回 404
        let strict_miss = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/api/v1/node-background/image/portrait?fallback=false")
                    .header("Authorization", auth)
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(strict_miss.status(), StatusCode::NOT_FOUND);

        // 未开启 showOnLockScreen 时，未鉴权锁屏端点返回 404
        let lock_denied = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/api/v1/auth/lock-wallpaper/landscape")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(lock_denied.status(), StatusCode::NOT_FOUND);

        // 开启 showOnLockScreen 后，/auth/status 与 /auth/lock-wallpaper 生效
        let put_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .method(Method::PUT)
                    .uri("/api/v1/node-background")
                    .header("Authorization", auth)
                    .header("Content-Type", "application/json")
                    .body(Body::from(r#"{"showOnLockScreen":true}"#))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(put_resp.status(), StatusCode::OK);

        let status_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/api/v1/auth/status")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        let status_json: serde_json::Value = serde_json::from_slice(
            &axum::body::to_bytes(status_resp.into_body(), 64 * 1024).await.unwrap(),
        )
        .unwrap();
        assert_eq!(status_json["lockWallpaper"]["hasLandscape"], true);

        let lock_ok = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/api/v1/auth/lock-wallpaper/portrait")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(lock_ok.status(), StatusCode::OK);
        assert_eq!(
            lock_ok.headers().get(HEADER_RESOLVED_SLOT).unwrap(),
            "landscape"
        );
        assert_eq!(
            lock_ok.headers().get(CACHE_CONTROL).unwrap(),
            "private, no-cache"
        );

        // 带精确匹配 ?v=<version> 返回不可变强缓存；版本过期回落 no-cache
        let lock_imm = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri(format!(
                        "/api/v1/auth/lock-wallpaper/portrait?v={}",
                        up_dto.landscape_version
                    ))
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(lock_imm.status(), StatusCode::OK);
        assert_eq!(
            lock_imm.headers().get(CACHE_CONTROL).unwrap(),
            "private, max-age=31536000, immutable"
        );

        let lock_stale = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/api/v1/auth/lock-wallpaper/portrait?v=stale_old_ver")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(lock_stale.status(), StatusCode::OK);
        assert_eq!(
            lock_stale.headers().get(CACHE_CONTROL).unwrap(),
            "private, no-cache"
        );

        // hide_lock_profile=true 时即使 showOnLockScreen=true 也严禁暴露锁屏壁纸
        let hidden_app = make_app(true);
        let _ = hidden_app
            .clone()
            .oneshot(
                Request::builder()
                    .method(Method::POST)
                    .uri("/api/v1/node-background/image/landscape")
                    .header("Authorization", auth)
                    .body(Body::from(PNG_1X1))
                    .unwrap(),
            )
            .await
            .unwrap();
        let _ = hidden_app
            .clone()
            .oneshot(
                Request::builder()
                    .method(Method::PUT)
                    .uri("/api/v1/node-background")
                    .header("Authorization", auth)
                    .header("Content-Type", "application/json")
                    .body(Body::from(r#"{"showOnLockScreen":true}"#))
                    .unwrap(),
            )
            .await
            .unwrap();
        let hidden_lock = hidden_app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/api/v1/auth/lock-wallpaper/landscape")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(hidden_lock.status(), StatusCode::NOT_FOUND);
    }
}
