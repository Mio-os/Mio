//! 媒体签名直链、纯标准 ZIP 备份、工具目录与联网搜索路由（1:1 对齐 JVM 契约）。

use crate::routes::ops_backup::backup_routes;
use crate::web_auth::WebAuthManager;
use crate::{bad_request, internal_error, not_found, percent_encode_query, AppState};
use axum::extract::{Extension, Path, Query, State};
use axum::http::header::{
    ACCEPT_RANGES, CONTENT_DISPOSITION, CONTENT_LENGTH, CONTENT_RANGE, CONTENT_SECURITY_POLICY,
    CONTENT_TYPE, ETAG, IF_NONE_MATCH, RANGE, X_CONTENT_TYPE_OPTIONS,
};
use axum::http::{HeaderMap, HeaderValue, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, patch, post, put};
use axum::{Json, Router};
use mio_kernel::{parse_single_byte_range, MediaStore};
use mio_model::{
    invalidate_scopes, BoolResponseDto, CloudOutputDto, ConnectR2Dto, IdListDto, IntValueDto,
    MediaPublishCreationDto, MediaUploadDto, MediaUploadResponseDto, SignedMediaUrlDto,
    ToolDescriptionOverrideDto, WebSearchExecuteDto, WebSearchSaveDto, WebSearchToggleDto,
    API_PREFIX,
};
use serde::Deserialize;
use std::sync::Arc;
use std::time::{SystemTime, UNIX_EPOCH};

const MEDIA_SIGN_TTL_SEC: i64 = 300;
const MEDIA_CSP_HEADER: &str = "default-src 'none'; sandbox";

pub fn ops_routes() -> Router<Arc<AppState>> {
    Router::new()
        // Media (JVM-aligned 2-param signed URL + ETag/304 + HTTP Range + Creations + R2 Settings)
        .route("/media/images", get(list_media))
        .route("/media/upload", post(upload_media))
        .route("/media/creations", post(publish_creation_media))
        .route("/media/settings", get(get_media_settings))
        .route("/media/settings/r2", put(connect_r2_settings))
        .route("/media/settings/test", post(test_r2_settings))
        .route("/media/settings/cloud-output", patch(set_media_cloud_output))
        .route("/media/sign", get(sign_media))
        .route("/media/content", get(serve_media_content))
        .route("/media/images/delete", post(delete_media))
        // Pure Standard Unencrypted ZIP v3 Backup (all 5 JVM routes; 流式收发并放宽至 1 GiB)
        .merge(backup_routes())
        // Dynamic Tool Catalog & Description Overrides
        .route("/tools/catalog", get(get_tool_catalog))
        .route(
            "/tools/descriptions",
            get(get_tool_descriptions).put(set_tool_description),
        )
        // Web Search Settings & Query (all 5 JVM routes)
        .route("/web-search/settings", get(get_web_search_settings))
        .route("/web-search/services", put(save_web_search_service))
        .route(
            "/web-search/services/{id}/enabled",
            patch(toggle_web_search_service),
        )
        .route("/web-search/services/{id}", delete(delete_web_search_service))
        .route("/web-search/query", post(query_web_search))
}

// ── Media ─────────────────────────────────────────────────────────────────────

async fn list_media(State(state): State<Arc<AppState>>) -> Response {
    let media = state.kernel.media().clone();
    match tokio::task::spawn_blocking(move || media.list()).await {
        Ok(list) => Json(list).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

const MAX_MEDIA_UPLOAD_BYTES: usize = 32 * 1024 * 1024;

async fn upload_media(
    State(state): State<Arc<AppState>>,
    Extension(web_auth): Extension<Arc<WebAuthManager>>,
    Json(body): Json<MediaUploadDto>,
) -> Response {
    let bytes = match super::decode_base64_bounded(
        body.base64,
        MAX_MEDIA_UPLOAD_BYTES,
        "Invalid base64 payload",
    )
    .await
    {
        Ok(b) => b,
        Err((StatusCode::BAD_REQUEST, msg)) => return bad_request(msg),
        Err((_, msg)) => return internal_error(msg),
    };
    if bytes.is_empty() {
        return bad_request("Empty media payload");
    }
    let Some(detected_mime) = detect_safe_media_mime(&bytes) else {
        return bad_request("Unsupported or invalid media payload");
    };
    let store = state.kernel.media().clone();
    let name = body.name;
    let mime = sanitize_uploaded_media_mime(&body.mime, detected_mime);
    match tokio::task::spawn_blocking(move || store.upload(&name, &mime, &bytes)).await {
        Ok(Ok(entry)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MEDIA, Some(entry.reference.clone()));
            let secret = web_auth.effective_media_secret_async(&state.auth).await;
            let signed = build_signed_media(&secret, &entry.reference);
            (
                StatusCode::CREATED,
                Json(MediaUploadResponseDto {
                    reference: entry.reference,
                    signed_path: signed.path,
                }),
            )
                .into_response()
        }
        Ok(Err(e)) => internal_error(e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn publish_creation_media(
    State(state): State<Arc<AppState>>,
    Extension(web_auth): Extension<Arc<WebAuthManager>>,
    Json(body): Json<MediaPublishCreationDto>,
) -> Response {
    let bytes = match super::decode_base64_bounded(
        body.base64,
        MAX_MEDIA_UPLOAD_BYTES,
        "Invalid base64 payload",
    )
    .await
    {
        Ok(b) => b,
        Err((StatusCode::BAD_REQUEST, msg)) => return bad_request(msg),
        Err((_, msg)) => return internal_error(msg),
    };
    if bytes.is_empty() {
        return bad_request("Empty media payload");
    }
    let Some(detected_mime) = detect_safe_media_mime(&bytes) else {
        return bad_request("Unsupported or invalid media payload");
    };
    let mime = sanitize_uploaded_media_mime(&body.mime, detected_mime);
    let source = body.source;
    let store = state.kernel.media().clone();
    let r2 = state.kernel.r2_media().clone();
    let bytes_for_r2 = bytes.clone();
    let r2_key = format!("creations/{}", uuid::Uuid::new_v4());
    let uploaded = match r2
        .put_if_absent_when_enabled(&r2_key, &bytes_for_r2, &mime)
        .await
    {
        Ok(v) => v,
        Err(err) => {
            tracing::warn!(r2_key = %r2_key, error = %err, "发布创作媒体同步上传 R2 失败，已回退仅本地存储");
            false
        }
    };
    let stored_r2_key = uploaded.then_some(r2_key);
    match tokio::task::spawn_blocking(move || {
        store.publish_creation_with_r2_key(&mime, &bytes, source, stored_r2_key)
    })
    .await
    {
        Ok(Ok(entry)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MEDIA, Some(entry.reference.clone()));
            let secret = web_auth.effective_media_secret_async(&state.auth).await;
            let signed = build_signed_media(&secret, &entry.reference);
            (
                StatusCode::CREATED,
                Json(MediaUploadResponseDto {
                    reference: entry.reference,
                    signed_path: signed.path,
                }),
            )
                .into_response()
        }
        Ok(Err(e)) => internal_error(e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn get_media_settings(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.r2_media().settings()).into_response()
}

async fn connect_r2_settings(
    State(state): State<Arc<AppState>>,
    Json(body): Json<ConnectR2Dto>,
) -> Response {
    match state
        .kernel
        .r2_media()
        .connect_r2(&body.endpoint, &body.bucket, &body.access_key, &body.secret)
        .await
    {
        Ok(dto) => {
            state.event_bus.invalidate(invalidate_scopes::MEDIA, None);
            Json(dto).into_response()
        }
        Err(e) => bad_request(e),
    }
}

async fn test_r2_settings(State(state): State<Arc<AppState>>) -> Response {
    match state.kernel.r2_media().test_connection().await {
        Ok(()) => Json(BoolResponseDto { ok: true }).into_response(),
        Err(e) => bad_request(e),
    }
}

async fn set_media_cloud_output(
    State(state): State<Arc<AppState>>,
    Json(body): Json<CloudOutputDto>,
) -> Response {
    match state.kernel.r2_media().set_cloud_output(body.enabled) {
        Ok(dto) => {
            state.event_bus.invalidate(invalidate_scopes::MEDIA, None);
            Json(dto).into_response()
        }
        Err(e) => bad_request(e),
    }
}

#[derive(Debug, Deserialize)]
struct MediaRefQuery {
    #[serde(rename = "ref")]
    reference: String,
}

async fn sign_media(
    State(state): State<Arc<AppState>>,
    Extension(web_auth): Extension<Arc<WebAuthManager>>,
    Query(q): Query<MediaRefQuery>,
) -> Response {
    let reference = q.reference.trim();
    if reference.is_empty() {
        return bad_request("Missing query param 'ref'");
    }
    let secret = web_auth.effective_media_secret_async(&state.auth).await;
    Json(build_signed_media(&secret, reference)).into_response()
}

async fn serve_media_content(
    State(state): State<Arc<AppState>>,
    Query(q): Query<MediaRefQuery>,
    headers: HeaderMap,
) -> Response {
    let reference = q.reference.trim();
    if reference.is_empty() {
        return bad_request("Missing query param 'ref'");
    }
    let (meta, path) = match state.kernel.media().get(reference) {
        Some(hit) => hit,
        None => {
            // 若本地缓存丢失但存在 R2 云端对象键，自动回源拉回并恢复本地文件
            let Some(rec) = state.kernel.media().get_record(reference) else {
                return not_found(format!("Media '{reference}' not found"));
            };
            let Some(key) = rec.r2_key.as_deref().filter(|s| !s.trim().is_empty()) else {
                return not_found(format!("Media '{reference}' file missing"));
            };
            match state.kernel.r2_media().get_object(key).await {
                Ok(bytes) => {
                    let media = state.kernel.media().clone();
                    let ref_owned = reference.to_string();
                    match tokio::task::spawn_blocking(move || {
                        media.restore_local_bytes(&ref_owned, &bytes)
                    })
                    .await
                    {
                        Ok(Ok(restored)) => (rec, restored),
                        Ok(Err(err)) => {
                            tracing::warn!(media_ref = %reference, error = %err, "从 R2 拉回媒体后写入本地缓存失败");
                            return not_found(format!("Media '{reference}' restore failed"));
                        }
                        Err(err) => {
                            tracing::warn!(media_ref = %reference, error = %err, "从 R2 恢复本地媒体阻塞任务异常");
                            return not_found(format!("Media '{reference}' restore failed"));
                        }
                    }
                }
                Err(err) => {
                    tracing::warn!(media_ref = %reference, r2_key = %key, error = %err, "从 R2 回源读取媒体失败");
                    return not_found(format!("Media '{reference}' not found in R2"));
                }
            }
        }
    };
    let Ok(file_meta) = tokio::fs::metadata(&path).await else {
        return not_found(format!("Media '{reference}' file missing"));
    };
    let total_len = file_meta.len();
    let mtime_ms = file_meta
        .modified()
        .ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_millis())
        .unwrap_or(0);
    let etag = format!("\"{mtime_ms}-{total_len}\"");

    if headers
        .get(IF_NONE_MATCH)
        .and_then(|v| v.to_str().ok())
        .map(|s| s.trim() == etag)
        .unwrap_or(false)
    {
        return axum::response::Response::builder()
            .status(StatusCode::NOT_MODIFIED)
            .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
            .header(CONTENT_SECURITY_POLICY, MEDIA_CSP_HEADER)
            .header(ACCEPT_RANGES, "bytes")
            .header(ETAG, &etag)
            .body(axum::body::Body::empty())
            .map(IntoResponse::into_response)
            .unwrap_or_else(|e| internal_error(e.to_string()));
    }

    let head = match crate::routes::files::read_file_magic_head(&path).await {
        Ok(h) => h,
        Err(e) => return internal_error(e.to_string()),
    };
    let (content_type_val, force_attachment) =
        resolve_safe_media_headers_with_magic(&meta.mime, &head);

    if let Some(range_header) = headers
        .get(RANGE)
        .and_then(|v| v.to_str().ok())
        .filter(|s| mio_model::starts_with_ignore_ascii_case(s.trim(), "bytes="))
    {
        let Some((start, end)) = parse_single_byte_range(range_header, total_len) else {
            return axum::response::Response::builder()
                .status(StatusCode::RANGE_NOT_SATISFIABLE)
                .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
                .header(CONTENT_SECURITY_POLICY, MEDIA_CSP_HEADER)
                .header(ACCEPT_RANGES, "bytes")
                .header(ETAG, &etag)
                .header(CONTENT_RANGE, format!("bytes */{total_len}"))
                .body(axum::body::Body::empty())
                .map(IntoResponse::into_response)
                .unwrap_or_else(|e| internal_error(e.to_string()));
        };
        let len = end - start + 1;
        match crate::routes::files::stream_file_range(path, start, len).await {
            Ok(body) => {
                let mut builder = axum::response::Response::builder()
                    .status(StatusCode::PARTIAL_CONTENT)
                    .header(CONTENT_TYPE, content_type_val)
                    .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
                    .header(CONTENT_SECURITY_POLICY, MEDIA_CSP_HEADER)
                    .header(ACCEPT_RANGES, "bytes")
                    .header(ETAG, &etag)
                    .header(CONTENT_RANGE, format!("bytes {start}-{end}/{total_len}"))
                    .header(CONTENT_LENGTH, len.to_string());
                if force_attachment {
                    builder = builder.header(CONTENT_DISPOSITION, "attachment");
                }
                builder
                    .body(body)
                    .map(IntoResponse::into_response)
                    .unwrap_or_else(|e| internal_error(e.to_string()))
            }
            Err(e) => internal_error(e.to_string()),
        }
    } else {
        match crate::routes::files::stream_file_range(path, 0, total_len).await {
            Ok(body) => {
                let mut builder = axum::response::Response::builder()
                    .status(StatusCode::OK)
                    .header(CONTENT_TYPE, content_type_val)
                    .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
                    .header(CONTENT_SECURITY_POLICY, MEDIA_CSP_HEADER)
                    .header(ACCEPT_RANGES, "bytes")
                    .header(ETAG, &etag)
                    .header(CONTENT_LENGTH, total_len.to_string());
                if force_attachment {
                    builder = builder.header(CONTENT_DISPOSITION, "attachment");
                }
                builder
                    .body(body)
                    .map(IntoResponse::into_response)
                    .unwrap_or_else(|e| internal_error(e.to_string()))
            }
            Err(e) => internal_error(e.to_string()),
        }
    }
}

/// 基于文件头魔数嗅探安全图像/音视频格式（复用位图魔数检测，并覆盖 BMP/AVIF/HEIC/MP4/MOV/WebM/WAV/Ogg/FLAC/MP3）；
/// 任何 HTML / SVG / 脚本 / 截断魔数 / 未知字节均返回 `None`。
fn detect_safe_media_mime(bytes: &[u8]) -> Option<&'static str> {
    let (img_mime, img_attachment) = crate::routes::files::detect_safe_image_headers(bytes);
    if !img_attachment {
        return Some(img_mime);
    }
    if bytes.len() >= 26 && &bytes[0..2] == b"BM" {
        let declared_size = u32::from_le_bytes([bytes[2], bytes[3], bytes[4], bytes[5]]);
        let pixel_offset = u32::from_le_bytes([bytes[10], bytes[11], bytes[12], bytes[13]]);
        let dib_size = u32::from_le_bytes([bytes[14], bytes[15], bytes[16], bytes[17]]);
        if declared_size >= 26
            && pixel_offset >= 26
            && matches!(dib_size, 12 | 40 | 52 | 56 | 108 | 124)
        {
            return Some("image/bmp");
        }
    }
    if bytes.len() >= 12 && &bytes[4..8] == b"ftyp" {
        let box_size = u32::from_be_bytes([bytes[0], bytes[1], bytes[2], bytes[3]]);
        if box_size >= 12 {
            return match &bytes[8..12] {
                b"avif" | b"avis" => Some("image/avif"),
                b"heic" | b"heix" | b"heim" | b"heis" | b"hevc" | b"hevx" | b"hevm" | b"hevs"
                | b"mif1" | b"msf1" => Some("image/heic"),
                b"qt  " => Some("video/quicktime"),
                b"M4A " | b"m4a " => Some("audio/mp4"),
                b"isom" | b"iso2" | b"iso3" | b"iso4" | b"iso5" | b"iso6" | b"mp41" | b"mp42"
                | b"M4V " | b"m4v " | b"avc1" | b"av01" | b"hev1" | b"hvc1" | b"mp71" | b"dash"
                | b"msdh" | b"msix" | b"f4v " | b"MSNV" | b"3gp4" | b"3gp5" | b"3gp6" | b"3gp7"
                | b"3g2a" => Some("video/mp4"),
                _ => None,
            };
        }
    }
    if bytes.starts_with(&[0x1A, 0x45, 0xDF, 0xA3]) {
        return Some("video/webm");
    }
    if bytes.len() >= 12 && bytes.starts_with(b"RIFF") && &bytes[8..12] == b"WAVE" {
        return Some("audio/wav");
    }
    if bytes.starts_with(b"OggS") {
        return Some("audio/ogg");
    }
    if bytes.starts_with(b"fLaC") {
        return Some("audio/flac");
    }
    if bytes.starts_with(b"ID3")
        || (bytes.len() >= 2 && bytes[0] == 0xFF && (bytes[1] & 0xE0) == 0xE0 && (bytes[1] & 0x06) != 0)
    {
        return Some("audio/mpeg");
    }
    None
}

fn sanitize_uploaded_media_mime(claimed: &str, detected: &'static str) -> String {
    let (val, force_attachment) = resolve_safe_media_headers(claimed);
    if force_attachment {
        return detected.to_string();
    }
    let claimed_str = val.to_str().unwrap_or("");
    let claimed_family = claimed_str.split('/').next().unwrap_or("");
    let detected_family = detected.split('/').next().unwrap_or("");
    if !claimed_family.is_empty() && claimed_family == detected_family {
        claimed_str.to_string()
    } else {
        detected.to_string()
    }
}

/// 出站提供媒体内容前对 `meta.mime` 与文件魔数头做双重校验：
/// 即使历史元数据伪造了 `mime: "image/png"` 但磁盘实为 `<html><script>`，也一律降级为 `application/octet-stream` + `attachment`。
fn resolve_safe_media_headers_with_magic(raw_mime: &str, head: &[u8]) -> (HeaderValue, bool) {
    let (claimed_val, claimed_attachment) = resolve_safe_media_headers(raw_mime);
    if claimed_attachment {
        return (HeaderValue::from_static("application/octet-stream"), true);
    }
    let Some(sniffed) = detect_safe_media_mime(head) else {
        return (HeaderValue::from_static("application/octet-stream"), true);
    };
    let claimed = claimed_val.to_str().unwrap_or("");
    if claimed.starts_with("image/") {
        if sniffed.starts_with("image/") {
            return (HeaderValue::from_static(sniffed), false);
        }
        return (HeaderValue::from_static("application/octet-stream"), true);
    }
    if (claimed.starts_with("video/") || claimed.starts_with("audio/"))
        && (sniffed.starts_with("video/") || sniffed.starts_with("audio/"))
    {
        return (claimed_val, false);
    }
    (HeaderValue::from_static("application/octet-stream"), true)
}

/// 仅对不可执行脚本的静态图像/音视频 MIME 允许内联渲染；其余全部降级为 `application/octet-stream` + `attachment`。
fn resolve_safe_media_headers(raw_mime: &str) -> (HeaderValue, bool) {
    let base = raw_mime
        .split(';')
        .next()
        .unwrap_or("")
        .trim()
        .to_ascii_lowercase();
    let safe_inline = matches!(
        base.as_str(),
        "image/png" | "image/jpeg" | "image/webp" | "image/gif" | "image/avif" | "image/bmp"
    ) || is_safe_av_mime(&base);
    if safe_inline {
        if let Ok(val) = HeaderValue::from_str(&base) {
            return (val, false);
        }
    }
    (HeaderValue::from_static("application/octet-stream"), true)
}

fn is_safe_av_mime(base: &str) -> bool {
    let Some(sub) = base
        .strip_prefix("video/")
        .or_else(|| base.strip_prefix("audio/"))
    else {
        return false;
    };
    !sub.is_empty()
        && !sub.contains("xml")
        && !sub.contains("html")
        && !sub.contains("script")
        && sub
            .bytes()
            .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || matches!(b, b'-' | b'.' | b'+'))
}

async fn delete_media(
    State(state): State<Arc<AppState>>,
    Json(body): Json<IdListDto>,
) -> Response {
    let media = state.kernel.media().clone();
    let ids = body.ids;
    let (deleted, r2_keys) =
        match tokio::task::spawn_blocking(move || media.delete_returning_r2_keys(&ids)).await {
            Ok(v) => v,
            Err(e) => return internal_error(e.to_string()),
        };
    for key in r2_keys {
        if let Err(err) = state.kernel.r2_media().delete_object(&key).await {
            tracing::warn!(r2_key = %key, error = %err, "删除 R2 云端媒体对象失败");
        }
    }
    state.event_bus.invalidate(invalidate_scopes::MEDIA, None);
    Json(IntValueDto {
        value: deleted as i32,
    })
    .into_response()
}

fn build_signed_media(secret: &str, reference: &str) -> SignedMediaUrlDto {
    let now_sec = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0);
    let exp = now_sec + MEDIA_SIGN_TTL_SEC;
    let sig = MediaStore::sign_token(secret, reference, exp);
    let enc_ref = percent_encode_query(reference);
    let enc_sig = percent_encode_query(&sig);
    SignedMediaUrlDto {
        path: format!("{API_PREFIX}/media/content?ref={enc_ref}&sig={enc_sig}"),
        expires_at_epoch_sec: exp,
    }
}

// ── Dynamic Tool Catalog & Descriptions ───────────────────────────────────────

async fn get_tool_catalog(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.tool_catalog()).into_response()
}

async fn get_tool_descriptions(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.tool_descriptions().all()).into_response()
}

async fn set_tool_description(
    State(state): State<Arc<AppState>>,
    Json(body): Json<ToolDescriptionOverrideDto>,
) -> Response {
    match state
        .kernel
        .tool_descriptions()
        .set(&body.tool_name, &body.description)
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::TOOLS, Some(body.tool_name));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => bad_request(e),
    }
}

// ── Web Search ────────────────────────────────────────────────────────────────

async fn get_web_search_settings(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.web_search().settings()).into_response()
}

async fn save_web_search_service(
    State(state): State<Arc<AppState>>,
    Json(body): Json<WebSearchSaveDto>,
) -> Response {
    match state.kernel.web_search().save(body.service) {
        Ok(saved) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::WEB_SEARCH, Some(saved.id));
            state
                .event_bus
                .invalidate(invalidate_scopes::TOOL_CATALOG, None);
            state.event_bus.invalidate(invalidate_scopes::TOOLS, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => {
            if let Some(msg) = e.strip_prefix("INVALID_WEB_SEARCH:") {
                bad_request(msg.trim())
            } else {
                internal_error(e)
            }
        }
    }
}

async fn toggle_web_search_service(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<WebSearchToggleDto>,
) -> Response {
    match state.kernel.web_search().set_enabled(&id, body.enabled) {
        Ok(_) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::WEB_SEARCH, Some(id));
            state
                .event_bus
                .invalidate(invalidate_scopes::TOOL_CATALOG, None);
            state.event_bus.invalidate(invalidate_scopes::TOOLS, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn delete_web_search_service(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state.kernel.web_search().remove(&id) {
        Ok(_) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::WEB_SEARCH, Some(id));
            state
                .event_bus
                .invalidate(invalidate_scopes::TOOL_CATALOG, None);
            state.event_bus.invalidate(invalidate_scopes::TOOLS, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn query_web_search(
    State(state): State<Arc<AppState>>,
    Json(body): Json<WebSearchExecuteDto>,
) -> Response {
    let result = state
        .kernel
        .web_search()
        .search_with_connection(&body.connection, &body.query, body.limit)
        .await;
    Json(result).into_response()
}
