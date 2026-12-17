//! 媒体签名直链、纯标准 ZIP 备份、工具目录与联网搜索路由（1:1 对齐 JVM 契约）。

use crate::web_auth::WebAuthManager;
use crate::{bad_request, internal_error, not_found, percent_encode_query, AppState};
use axum::body::Body;
use axum::extract::{DefaultBodyLimit, Extension, Path, Query, State};
use axum::http::header::{
    ACCEPT_RANGES, CONTENT_LENGTH, CONTENT_RANGE, CONTENT_TYPE, ETAG, IF_NONE_MATCH, RANGE,
};
use axum::http::{HeaderMap, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, patch, post, put};
use axum::{Json, Router};
use base64::Engine;
use futures_util::StreamExt;
use mio_kernel::{parse_single_byte_range, MediaStore};
use mio_model::{
    invalidate_scopes, ApiError, BoolResponseDto, CloudOutputDto, ConnectR2Dto, IdListDto,
    IntValueDto, MediaPublishCreationDto, MediaUploadDto, MediaUploadResponseDto,
    SignedMediaUrlDto, ToolDescriptionOverrideDto, WebSearchExecuteDto, WebSearchSaveDto,
    WebSearchToggleDto, API_PREFIX,
};
use mio_session::BackupEngine;
use serde::Deserialize;
use std::io::{Read, Seek, SeekFrom};
use std::sync::Arc;
use std::time::{SystemTime, UNIX_EPOCH};

const MEDIA_SIGN_TTL_SEC: i64 = 300;
const MAX_BACKUP_UPLOAD_BYTES: usize = 1024 * 1024 * 1024;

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
        .route("/backup/estimate", get(estimate_backup))
        .route(
            "/backup/inspect",
            post(inspect_backup).layer(DefaultBodyLimit::max(MAX_BACKUP_UPLOAD_BYTES)),
        )
        .route("/backup/export", post(export_backup))
        .route(
            "/backup/import",
            post(import_backup).layer(DefaultBodyLimit::max(MAX_BACKUP_UPLOAD_BYTES)),
        )
        .route("/backup/cancel", post(cancel_backup))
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
    Json(state.kernel.media().list()).into_response()
}

async fn upload_media(
    State(state): State<Arc<AppState>>,
    Extension(web_auth): Extension<Arc<WebAuthManager>>,
    Json(body): Json<MediaUploadDto>,
) -> Response {
    let Ok(bytes) = base64::engine::general_purpose::STANDARD.decode(body.base64.trim()) else {
        return bad_request("Invalid base64 payload");
    };
    let store = state.kernel.media().clone();
    let name = body.name;
    let mime = body.mime;
    match tokio::task::spawn_blocking(move || store.upload(&name, &mime, &bytes)).await {
        Ok(Ok(entry)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MEDIA, Some(entry.reference.clone()));
            let secret = web_auth.effective_media_secret(&state.auth);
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
    let Ok(bytes) = base64::engine::general_purpose::STANDARD.decode(body.base64.trim()) else {
        return bad_request("Invalid base64 payload");
    };
    let mime = body.mime.clone();
    let source = body.source;
    let store = state.kernel.media().clone();
    let r2 = state.kernel.r2_media().clone();
    let bytes_for_r2 = bytes.clone();
    let r2_key = format!("creations/{}", uuid::Uuid::new_v4());
    let uploaded = r2
        .put_if_absent_when_enabled(&r2_key, &bytes_for_r2, &mime)
        .await
        .unwrap_or(false);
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
            let secret = web_auth.effective_media_secret(&state.auth);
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
    let secret = web_auth.effective_media_secret(&state.auth);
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
                Ok(bytes) => match state.kernel.media().restore_local_bytes(reference, &bytes) {
                    Ok(restored) => (rec, restored),
                    Err(_) => return not_found(format!("Media '{reference}' restore failed")),
                },
                Err(_) => return not_found(format!("Media '{reference}' not found in R2")),
            }
        }
    };
    let Ok(file_meta) = std::fs::metadata(&path) else {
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
            .header(ACCEPT_RANGES, "bytes")
            .header(ETAG, &etag)
            .body(axum::body::Body::empty())
            .unwrap()
            .into_response();
    }

    let content_type_val = axum::http::HeaderValue::from_str(&meta.mime)
        .unwrap_or_else(|_| axum::http::HeaderValue::from_static("application/octet-stream"));

    if let Some(range_header) = headers
        .get(RANGE)
        .and_then(|v| v.to_str().ok())
        .filter(|s| s.starts_with("bytes="))
    {
        let Some((start, end)) = parse_single_byte_range(range_header, total_len) else {
            return axum::response::Response::builder()
                .status(StatusCode::RANGE_NOT_SATISFIABLE)
                .header(ACCEPT_RANGES, "bytes")
                .header(ETAG, &etag)
                .header(CONTENT_RANGE, format!("bytes */{total_len}"))
                .body(axum::body::Body::empty())
                .unwrap()
                .into_response();
        };
        let len = (end - start + 1) as usize;
        let path_clone = path.clone();
        match tokio::task::spawn_blocking(move || -> std::io::Result<Vec<u8>> {
            let mut f = std::fs::File::open(path_clone)?;
            f.seek(SeekFrom::Start(start))?;
            let mut buf = vec![0u8; len];
            f.read_exact(&mut buf)?;
            Ok(buf)
        })
        .await
        {
            Ok(Ok(buf)) => axum::response::Response::builder()
                .status(StatusCode::PARTIAL_CONTENT)
                .header(CONTENT_TYPE, content_type_val)
                .header(ACCEPT_RANGES, "bytes")
                .header(ETAG, &etag)
                .header(CONTENT_RANGE, format!("bytes {start}-{end}/{total_len}"))
                .header(CONTENT_LENGTH, buf.len().to_string())
                .body(axum::body::Body::from(buf))
                .unwrap()
                .into_response(),
            Ok(Err(e)) => internal_error(e.to_string()),
            Err(e) => internal_error(e.to_string()),
        }
    } else {
        match tokio::fs::read(&path).await {
            Ok(bytes) => axum::response::Response::builder()
                .status(StatusCode::OK)
                .header(CONTENT_TYPE, content_type_val)
                .header(ACCEPT_RANGES, "bytes")
                .header(ETAG, &etag)
                .header(CONTENT_LENGTH, bytes.len().to_string())
                .body(axum::body::Body::from(bytes))
                .unwrap()
                .into_response(),
            Err(e) => internal_error(e.to_string()),
        }
    }
}

async fn delete_media(
    State(state): State<Arc<AppState>>,
    Json(body): Json<IdListDto>,
) -> Response {
    let (deleted, r2_keys) = state.kernel.media().delete_returning_r2_keys(&body.ids);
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

// ── Pure Standard Unencrypted ZIP v3 Backup ───────────────────────────────────

async fn estimate_backup(State(state): State<Arc<AppState>>) -> Response {
    let data_dir = state.kernel.data_dir().to_path_buf();
    let databases_dir = state.kernel.databases_dir().to_path_buf();
    match tokio::task::spawn_blocking(move || {
        BackupEngine::estimate_with_db_dir(&data_dir, &databases_dir)
    })
    .await
    {
        Ok(est) => Json(est).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

struct TempBackupFileGuard(std::path::PathBuf);
impl Drop for TempBackupFileGuard {
    fn drop(&mut self) {
        let _ = std::fs::remove_file(&self.0);
    }
}

async fn stream_body_to_temp_file(
    data_dir: &std::path::Path,
    prefix: &str,
    body: Body,
    max_bytes: usize,
) -> Result<(std::path::PathBuf, TempBackupFileGuard), String> {
    let _ = tokio::fs::create_dir_all(data_dir).await;
    let tmp_path = data_dir.join(format!("{prefix}-{}.zip", uuid::Uuid::new_v4()));
    let guard = TempBackupFileGuard(tmp_path.clone());
    let mut file = tokio::fs::File::create(&tmp_path)
        .await
        .map_err(|e| format!("创建临时备份上传文件失败：{e}"))?;
    let mut stream = body.into_data_stream();
    let mut total: usize = 0;
    while let Some(chunk) = stream.next().await {
        let bytes = chunk.map_err(|e| format!("读取上传备份流失败：{e}"))?;
        total = total.saturating_add(bytes.len());
        if total > max_bytes {
            return Err(format!(
                "上传备份文件超出安全上限（最大 {} MiB）",
                max_bytes / (1024 * 1024)
            ));
        }
        tokio::io::AsyncWriteExt::write_all(&mut file, &bytes)
            .await
            .map_err(|e| format!("写入临时备份文件失败：{e}"))?;
    }
    tokio::io::AsyncWriteExt::flush(&mut file)
        .await
        .map_err(|e| format!("刷盘临时备份文件失败：{e}"))?;
    Ok((tmp_path, guard))
}

async fn inspect_backup(State(state): State<Arc<AppState>>, body: Body) -> Response {
    let data_dir = state.kernel.data_dir().to_path_buf();
    let (tmp_path, _guard) =
        match stream_body_to_temp_file(&data_dir, ".mio-backup-inspect", body, MAX_BACKUP_UPLOAD_BYTES).await {
            Ok(v) => v,
            Err(e) => {
                return (
                    StatusCode::BAD_REQUEST,
                    Json(ApiError::new("BACKUP_ERROR", e)),
                )
                    .into_response();
            }
        };
    match tokio::task::spawn_blocking(move || BackupEngine::inspect_file(&tmp_path)).await {
        Ok(Ok(inspection)) => Json(inspection).into_response(),
        Ok(Err(e)) => (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new("BACKUP_ERROR", e)),
        )
            .into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn export_backup(State(state): State<Arc<AppState>>) -> Response {
    state.kernel.reset_backup_cancel();
    let cancel = state.kernel.backup_cancel_flag();
    let data_dir = state.kernel.data_dir().to_path_buf();
    let databases_dir = state.kernel.databases_dir().to_path_buf();
    let device = state.node_name.clone();
    let out_path = data_dir.join(format!(".mio-backup-export-{}.zip", uuid::Uuid::new_v4()));
    let out_for_task = out_path.clone();
    match tokio::task::spawn_blocking(move || {
        BackupEngine::export_to_file_with_db_dir(
            &data_dir,
            &databases_dir,
            &device,
            &cancel,
            &out_for_task,
        )
    })
    .await
    {
        Ok(Ok(_manifest)) => {
            let guard = TempBackupFileGuard(out_path.clone());
            let file_len = tokio::fs::metadata(&out_path)
                .await
                .map(|m| m.len())
                .unwrap_or(0);
            match tokio::fs::File::open(&out_path).await {
                Ok(file) => {
                    let stream = futures_util::stream::unfold(
                        (file, guard),
                        |(mut file, guard)| async move {
                            let mut buf = vec![0u8; 64 * 1024];
                            match tokio::io::AsyncReadExt::read(&mut file, &mut buf).await {
                                Ok(0) => None,
                                Ok(n) => {
                                    buf.truncate(n);
                                    Some((Ok::<_, std::io::Error>(axum::body::Bytes::from(buf)), (file, guard)))
                                }
                                Err(err) => Some((Err(err), (file, guard))),
                            }
                        },
                    );
                    axum::response::Response::builder()
                        .status(StatusCode::OK)
                        .header(CONTENT_TYPE, "application/zip")
                        .header(CONTENT_LENGTH, file_len.to_string())
                        .body(Body::from_stream(stream))
                        .unwrap()
                        .into_response()
                }
                Err(e) => internal_error(format!("打开导出备份文件失败：{e}")),
            }
        }
        Ok(Err(e)) if e.contains("已取消") => {
            let _ = std::fs::remove_file(&out_path);
            (
                StatusCode::BAD_REQUEST,
                Json(ApiError::new("BACKUP_ERROR", e)),
            )
                .into_response()
        }
        Ok(Err(e)) => {
            let _ = std::fs::remove_file(&out_path);
            internal_error(e)
        }
        Err(e) => {
            let _ = std::fs::remove_file(&out_path);
            internal_error(e.to_string())
        }
    }
}

async fn import_backup(State(state): State<Arc<AppState>>, body: Body) -> Response {
    state.kernel.reset_backup_cancel();
    let cancel = state.kernel.backup_cancel_flag();
    let target_dir = state.kernel.data_dir().to_path_buf();
    let databases_dir = state.kernel.databases_dir().to_path_buf();
    let (tmp_path, _guard) =
        match stream_body_to_temp_file(&target_dir, ".mio-backup-import", body, MAX_BACKUP_UPLOAD_BYTES).await {
            Ok(v) => v,
            Err(e) => {
                return (
                    StatusCode::BAD_REQUEST,
                    Json(ApiError::new("BACKUP_ERROR", e)),
                )
                    .into_response();
            }
        };
    match tokio::task::spawn_blocking(move || {
        BackupEngine::stage_pending_import_file_with_db_dir(
            &tmp_path,
            &target_dir,
            &databases_dir,
            &cancel,
        )
    })
    .await
    {
        Ok(Ok(result)) => Json(result).into_response(),
        Ok(Err(e)) => (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new("BACKUP_ERROR", e)),
        )
            .into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn cancel_backup(State(state): State<Arc<AppState>>) -> Response {
    state.kernel.cancel_backup();
    Json(BoolResponseDto { ok: true }).into_response()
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
