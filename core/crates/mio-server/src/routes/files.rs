//! 统一节点受控文件访问（`/api/v1/files/*`）与助手二进制资产（`/api/v1/assistants/{id}/asset/{kind}`）。

use crate::{bad_request, internal_error, not_found, AppState};
use axum::body::Bytes;
use axum::extract::{DefaultBodyLimit, Path, Query, State};
use axum::http::header::{
    ACCEPT_RANGES, CONTENT_DISPOSITION, CONTENT_LENGTH, CONTENT_RANGE, CONTENT_SECURITY_POLICY,
    CONTENT_TYPE, ETAG, IF_NONE_MATCH, RANGE, X_CONTENT_TYPE_OPTIONS,
};
use axum::http::{HeaderMap, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use futures_util::stream;
use mio_kernel::parse_single_byte_range;
use mio_model::{ApiError, NameDto, NodeFileStat, NodeFileText, NODE_FILE_READ_MAX_BYTES};
use serde::Deserialize;
use std::fs;
use std::io::{Read, SeekFrom};
use std::path::{Path as FsPath, PathBuf};
use std::sync::Arc;
use std::time::{SystemTime, UNIX_EPOCH};
use tokio::io::{AsyncReadExt, AsyncSeekExt};

const STREAM_CHUNK_BYTES: usize = 64 * 1024;

/// 恒定 64 KiB 内存占用的异步流式文件区间读取（供 `/files/raw`、`/media/content`、`/videos/{id}/file`、`/containers/{id}/files/raw` 复用），
/// 避免大文件 / 视频 200 或 206 `bytes=0-` 请求一次性整包读入内存触发 Android LMK / 服务端 OOM。
pub(crate) async fn stream_file_range(
    path: PathBuf,
    start: u64,
    len: u64,
) -> std::io::Result<axum::body::Body> {
    if len == 0 {
        return Ok(axum::body::Body::empty());
    }
    let mut file = tokio::fs::File::open(path).await?;
    if start > 0 {
        file.seek(SeekFrom::Start(start)).await?;
    }
    let s = stream::try_unfold((file, len), |(mut file, remaining)| async move {
        if remaining == 0 {
            return Ok::<Option<(Bytes, (tokio::fs::File, u64))>, std::io::Error>(None);
        }
        let to_read = (remaining as usize).min(STREAM_CHUNK_BYTES);
        let mut buf = vec![0u8; to_read];
        let n = file.read(&mut buf).await?;
        if n == 0 {
            return Ok(None);
        }
        buf.truncate(n);
        Ok(Some((Bytes::from(buf), (file, remaining - n as u64))))
    });
    Ok(axum::body::Body::from_stream(s))
}

/// 读取文件前 32 字节用于安全魔数嗅探（零整包读入内存）。
pub(crate) async fn read_file_magic_head(path: &FsPath) -> std::io::Result<Vec<u8>> {
    let mut file = tokio::fs::File::open(path).await?;
    let mut head = vec![0u8; 32];
    let n = file.read(&mut head).await?;
    head.truncate(n);
    Ok(head)
}

pub fn file_and_asset_routes() -> Router<Arc<AppState>> {
    Router::new()
        .route("/files/stat", get(file_stat))
        .route("/files/text", get(file_text))
        .route("/files/raw", get(file_raw))
        .route(
            "/assistants/{id}/asset/{kind}",
            get(get_assistant_asset).merge(
                post(upload_assistant_asset)
                    .layer(DefaultBodyLimit::max(mio_kernel::MAX_AVATAR_BYTES)),
            ),
        )
}

#[derive(Debug, Deserialize)]
struct FileQuery {
    #[serde(default)]
    path: String,
    #[serde(rename = "maxBytes")]
    max_bytes: Option<usize>,
}

async fn file_stat(State(state): State<Arc<AppState>>, Query(q): Query<FileQuery>) -> Response {
    if q.path.trim().is_empty() {
        return bad_request("Missing query param 'path'");
    }
    let state_bg = state.clone();
    let path_bg = q.path.clone();
    let resolved = tokio::task::spawn_blocking(move || {
        let file = resolve_authorized_file(&state_bg, &path_bg)?;
        build_stat(&file)
    })
    .await
    .ok()
    .flatten();
    match resolved {
        Some(stat) => Json(stat).into_response(),
        None => not_found(format!("File not accessible: {}", q.path)),
    }
}

async fn file_text(State(state): State<Arc<AppState>>, Query(q): Query<FileQuery>) -> Response {
    use std::io::Read;
    if q.path.trim().is_empty() {
        return bad_request("Missing query param 'path'");
    }
    let max_bytes = q
        .max_bytes
        .filter(|&v| v > 0)
        .unwrap_or(NODE_FILE_READ_MAX_BYTES)
        .min(NODE_FILE_READ_MAX_BYTES);
    let state_bg = state.clone();
    let path_bg = q.path.clone();
    let Ok(Some((file, stat, buf, truncated))) =
        tokio::task::spawn_blocking(move || -> Option<(PathBuf, NodeFileStat, Vec<u8>, bool)> {
            let file = resolve_authorized_file(&state_bg, &path_bg)?;
            let stat = build_stat(&file)?;
            let f = fs::File::open(&file).ok()?;
            let mut raw = Vec::new();
            f.take((max_bytes as u64).saturating_add(1))
                .read_to_end(&mut raw)
                .ok()?;
            let trunc = raw.len() > max_bytes;
            if trunc {
                raw.truncate(max_bytes);
            }
            Some((file, stat, raw, trunc))
        })
        .await
    else {
        return not_found(format!("Text file not accessible: {}", q.path));
    };
    let check_len = buf.len().min(8192);
    if buf[..check_len].contains(&0)
        || (stat.mime_type.starts_with("image/") && stat.mime_type != "image/svg+xml")
        || stat.mime_type.starts_with("audio/")
        || stat.mime_type.starts_with("video/")
        || matches!(stat.mime_type.as_str(), "application/pdf" | "application/zip")
    {
        return not_found(format!("Text file not accessible: {}", q.path));
    }
    let aligned = trim_utf8_tail(&buf);
    let text = String::from_utf8_lossy(aligned).to_string();
    Json(NodeFileText {
        path: clean_display_path(&file),
        name: stat.name,
        text,
        encoding: "UTF-8".to_string(),
        total_bytes: stat.size_bytes,
        truncated,
    })
    .into_response()
}

async fn file_raw(
    State(state): State<Arc<AppState>>,
    Query(q): Query<FileQuery>,
    headers: HeaderMap,
) -> Response {
    if q.path.trim().is_empty() {
        return bad_request("Missing query param 'path'");
    }
    let state_bg = state.clone();
    let path_bg = q.path.clone();
    let Some((file, stat)) = tokio::task::spawn_blocking(move || {
        let file = resolve_authorized_file(&state_bg, &path_bg)?;
        let stat = build_stat(&file)?;
        Some((file, stat))
    })
    .await
    .ok()
    .flatten()
    else {
        return not_found(format!("File not accessible: {}", q.path));
    };
    let total_len = stat.size_bytes.max(0) as u64;
    let etag = stat.etag.clone();
    if headers
        .get(IF_NONE_MATCH)
        .and_then(|v| v.to_str().ok())
        .map(|s| s.trim() == etag)
        .unwrap_or(false)
    {
        return axum::response::Response::builder()
            .status(StatusCode::NOT_MODIFIED)
            .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
            .header(CONTENT_SECURITY_POLICY, FILE_RAW_CSP_HEADER)
            .header(ACCEPT_RANGES, "bytes")
            .header(ETAG, &etag)
            .body(axum::body::Body::empty())
            .map(IntoResponse::into_response)
            .unwrap_or_else(|e| internal_error(e.to_string()));
    }

    let (served_mime, force_attachment) = resolve_safe_raw_file_headers(&stat.mime_type);

    if let Some(range_header) = headers
        .get(RANGE)
        .and_then(|v| v.to_str().ok())
        .filter(|s| mio_model::starts_with_ignore_ascii_case(s.trim(), "bytes="))
    {
        let Some((start, end)) = parse_single_byte_range(range_header, total_len) else {
            return axum::response::Response::builder()
                .status(StatusCode::RANGE_NOT_SATISFIABLE)
                .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
                .header(CONTENT_SECURITY_POLICY, FILE_RAW_CSP_HEADER)
                .header(CONTENT_RANGE, format!("bytes */{total_len}"))
                .body(axum::body::Body::empty())
                .map(IntoResponse::into_response)
                .unwrap_or_else(|e| internal_error(e.to_string()));
        };
        let len = end - start + 1;
        match stream_file_range(file, start, len).await {
            Ok(body) => {
                let mut builder = axum::response::Response::builder()
                    .status(StatusCode::PARTIAL_CONTENT)
                    .header(CONTENT_TYPE, served_mime)
                    .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
                    .header(CONTENT_SECURITY_POLICY, FILE_RAW_CSP_HEADER)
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
        match stream_file_range(file, 0, total_len).await {
            Ok(body) => {
                let mut builder = axum::response::Response::builder()
                    .status(StatusCode::OK)
                    .header(CONTENT_TYPE, served_mime)
                    .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
                    .header(CONTENT_SECURITY_POLICY, FILE_RAW_CSP_HEADER)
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

pub(crate) const FILE_RAW_CSP_HEADER: &str = "default-src 'none'; sandbox";

/// 严格基于魔数识别安全位图格式（完整 8 字节 PNG / JPEG / GIF87a / GIF89a / WEBP）；
/// 其余任意非位图载荷（如 HTML / SVG / 截断魔数）一律降级为 `application/octet-stream` + `attachment`。
pub(crate) fn detect_safe_image_headers(bytes: &[u8]) -> (&'static str, bool) {
    if bytes.starts_with(&[0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]) {
        ("image/png", false)
    } else if bytes.starts_with(&[0xFF, 0xD8, 0xFF]) {
        ("image/jpeg", false)
    } else if bytes.starts_with(b"GIF87a") || bytes.starts_with(b"GIF89a") {
        ("image/gif", false)
    } else if bytes.len() >= 12 && bytes.starts_with(b"RIFF") && &bytes[8..12] == b"WEBP" {
        ("image/webp", false)
    } else {
        ("application/octet-stream", true)
    }
}

/// 防止 `/api/v1/files/raw` 与 `/api/v1/containers/{id}/files/raw` 在 Web Cookie 同源鉴权下成为 Stored XSS 载体：
/// 对 HTML/SVG/XML/JS/PDF 及兜底二进制流（`application/octet-stream`）强制降级为 `application/octet-stream` + `attachment`。
pub(crate) fn resolve_safe_raw_file_headers(raw_mime: &str) -> (&str, bool) {
    let base = raw_mime.split(';').next().unwrap_or("").trim();
    let lc = base.to_ascii_lowercase();
    let force_download = base.is_empty()
        || lc == "application/pdf"
        || lc == "application/octet-stream"
        || lc.contains("html")
        || lc.contains("svg")
        || lc.contains("xml")
        || lc.contains("script");
    if force_download {
        ("application/octet-stream", true)
    } else {
        (base, false)
    }
}

// ── Assistant Binary Assets ───────────────────────────────────────────────────

#[derive(Debug, Deserialize)]
struct AssetUploadQuery {
    #[serde(default)]
    ext: String,
}

async fn upload_assistant_asset(
    State(state): State<Arc<AppState>>,
    Path((id, kind)): Path<(String, String)>,
    Query(q): Query<AssetUploadQuery>,
    body: Bytes,
) -> Response {
    if kind != "avatar" {
        return bad_request(format!("Unsupported asset kind: {kind}"));
    }
    if body.is_empty() {
        return bad_request("Empty asset bytes");
    }
    if body.len() > mio_kernel::MAX_AVATAR_BYTES {
        return (
            StatusCode::PAYLOAD_TOO_LARGE,
            Json(ApiError::new(
                "PAYLOAD_TOO_LARGE",
                "Assistant asset payload exceeds 10 MiB limit",
            )),
        )
            .into_response();
    }
    let ext = match q.ext.trim().to_ascii_lowercase().as_str() {
        "png" => "png",
        "webp" => "webp",
        "gif" => "gif",
        "jpeg" => "jpeg",
        _ => "jpg",
    };
    let safe_id: String = id
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-') {
                c
            } else {
                '_'
            }
        })
        .collect();
    let safe_id = if safe_id.is_empty() {
        "assistant".to_string()
    } else {
        safe_id
    };
    let base_dir = state.kernel.data_dir().join("assistant_assets");
    let ts = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis())
        .unwrap_or(0);
    let suffix = &uuid::Uuid::new_v4().simple().to_string()[..6];
    let out = base_dir.join(format!("{safe_id}_{kind}_{ts}_{suffix}.{ext}"));
    let tmp = base_dir.join(format!("{safe_id}_{kind}_{ts}_{suffix}.{ext}.tmp"));
    if let Err(e) = tokio::fs::create_dir_all(&base_dir).await {
        return internal_error(e.to_string());
    }
    if let Err(e) = tokio::fs::write(&tmp, &body).await {
        let _ = tokio::fs::remove_file(&tmp).await;
        return internal_error(e.to_string());
    }
    if let Err(e) = tokio::fs::rename(&tmp, &out).await {
        let _ = tokio::fs::remove_file(&tmp).await;
        return internal_error(e.to_string());
    }
    Json(NameDto {
        name: out.to_string_lossy().to_string(),
    })
    .into_response()
}

async fn get_assistant_asset(
    State(state): State<Arc<AppState>>,
    Path((id, kind)): Path<(String, String)>,
) -> Response {
    if kind != "avatar" {
        return bad_request(format!("Unsupported asset kind: {kind}"));
    }
    let key = id.clone();
    let assistant = match state
        .kernel
        .db()
        .run_blocking(move |db| db.get_assistant(&key))
        .await
    {
        Ok(Some(a)) => a,
        Ok(None) => return not_found(format!("Assistant '{id}' not found")),
        Err(e) => return internal_error(e.to_string()),
    };
    if assistant.avatar.trim().is_empty() {
        return not_found(format!("Assistant {kind} not set"));
    }
    let Some(raw_avatar) = mio_kernel::parse_safe_local_file_path(&assistant.avatar) else {
        return (
            StatusCode::FORBIDDEN,
            Json(ApiError::new(
                "FORBIDDEN",
                "Avatar path outside allowed asset directories",
            )),
        )
            .into_response();
    };
    let data_dir = state.kernel.data_dir().to_path_buf();
    let kind_for_err = kind.clone();
    enum AvatarReadOutcome {
        Missing,
        Forbidden,
        TooLarge,
        Ok(PathBuf, Vec<u8>),
        Err(String),
    }
    let outcome = tokio::task::spawn_blocking(move || {
        let Ok(resolved) = fs::canonicalize(raw_avatar) else {
            return AvatarReadOutcome::Missing;
        };
        let allowed_avatar_roots = [
            data_dir.join("assistant_assets"),
            data_dir.join("avatars"),
            data_dir.join("media"),
        ];
        let allowed = allowed_avatar_roots.iter().any(|root| {
            fs::canonicalize(root)
                .map(|cr| resolved.starts_with(&cr))
                .unwrap_or(false)
        });
        if !allowed {
            return AvatarReadOutcome::Forbidden;
        }
        if !resolved.is_file() || mio_kernel::is_denied_internal_file(&resolved) {
            return AvatarReadOutcome::Missing;
        }
        let file = match fs::File::open(&resolved) {
            Ok(f) => f,
            Err(e) => return AvatarReadOutcome::Err(e.to_string()),
        };
        let mut buf = Vec::new();
        if let Err(e) = file
            .take((mio_kernel::MAX_AVATAR_BYTES as u64) + 1)
            .read_to_end(&mut buf)
        {
            return AvatarReadOutcome::Err(e.to_string());
        }
        if buf.len() > mio_kernel::MAX_AVATAR_BYTES {
            return AvatarReadOutcome::TooLarge;
        }
        AvatarReadOutcome::Ok(resolved, buf)
    })
    .await;
    let (resolved, bytes) = match outcome {
        Ok(AvatarReadOutcome::Ok(r, b)) => (r, b),
        Ok(AvatarReadOutcome::Missing) => {
            return not_found(format!("Assistant {kind_for_err} file missing"))
        }
        Ok(AvatarReadOutcome::Forbidden) => {
            return (
                StatusCode::FORBIDDEN,
                Json(ApiError::new(
                    "FORBIDDEN",
                    "Avatar path outside allowed asset directories",
                )),
            )
                .into_response()
        }
        Ok(AvatarReadOutcome::TooLarge) => {
            return (
                StatusCode::PAYLOAD_TOO_LARGE,
                Json(ApiError::new(
                    "PAYLOAD_TOO_LARGE",
                    "Assistant asset exceeds 10 MiB limit",
                )),
            )
                .into_response()
        }
        Ok(AvatarReadOutcome::Err(e)) => return internal_error(e),
        Err(e) => return internal_error(e.to_string()),
    };
    let (_, ext_attachment) = resolve_safe_raw_file_headers(guess_mime(&resolved));
    let (magic_mime, magic_attachment) = detect_safe_image_headers(&bytes);
    let (served_mime, force_attachment) = if ext_attachment || magic_attachment {
        ("application/octet-stream", true)
    } else {
        (magic_mime, false)
    };
    let mut builder = axum::response::Response::builder()
        .status(StatusCode::OK)
        .header(CONTENT_TYPE, served_mime)
        .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
        .header(CONTENT_SECURITY_POLICY, FILE_RAW_CSP_HEADER);
    if force_attachment {
        builder = builder.header(CONTENT_DISPOSITION, "attachment");
    }
    builder
        .body(axum::body::Body::from(bytes))
        .map(IntoResponse::into_response)
        .unwrap_or_else(|e| internal_error(e.to_string()))
}

// ── Helpers ───────────────────────────────────────────────────────────────────

fn resolve_authorized_file(state: &AppState, raw: &str) -> Option<PathBuf> {
    let candidate = mio_kernel::parse_safe_local_file_path(raw)?;
    let resolved = if candidate.is_absolute() {
        fs::canonicalize(&candidate).ok()?
    } else {
        let base = state.kernel.workspaces().default_dir();
        fs::canonicalize(base.join(&candidate)).ok()?
    };
    if !resolved.is_file() || mio_kernel::is_denied_internal_file(&resolved) {
        return None;
    }
    let data_dir = state.kernel.data_dir();
    // 严格仅放行用户资产与工作区子目录，绝不放行整个 data_dir（防止读取 server.json/api_key.key/mio.db）
    let mut allowed_roots = vec![
        data_dir.join("media"),
        data_dir.join("attachments"),
        data_dir.join("avatars"),
        data_dir.join("assistant_assets"),
        data_dir.join("creation"),
        data_dir.join("skills"),
        data_dir.join("workspaces"),
        data_dir.join("containers"),
        state.kernel.workspaces().default_dir().to_path_buf(),
    ];
    for ws in state.kernel.workspaces().list() {
        allowed_roots.push(PathBuf::from(ws.path));
    }
    allowed_roots.extend(state.kernel.containers().all_root_dirs());
    allowed_roots.extend(state.kernel.allowed_host_roots());
    let in_allowed = allowed_roots.iter().any(|root| {
        fs::canonicalize(root)
            .map(|cr| resolved.starts_with(&cr))
            .unwrap_or(false)
    });
    in_allowed.then_some(resolved)
}

fn build_stat(file: &FsPath) -> Option<NodeFileStat> {
    let meta = fs::metadata(file).ok()?;
    if !meta.is_file() {
        return None;
    }
    let size_bytes = meta.len() as i64;
    let last_modified = meta
        .modified()
        .ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0);
    let mime_type = guess_mime(file).to_string();
    let is_text = mime_type.starts_with("text/")
        || matches!(
            mime_type.as_str(),
            "application/json" | "application/xml" | "application/javascript" | "application/toml"
        );
    let name = file
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("")
        .to_string();
    Some(NodeFileStat {
        path: clean_display_path(file),
        name,
        size_bytes,
        mime_type,
        is_text,
        last_modified,
        etag: format!("\"{last_modified}-{size_bytes}\""),
    })
}

fn clean_display_path(path: &FsPath) -> String {
    let raw = path.to_string_lossy();
    if let Some(unc) = raw.strip_prefix(r"\\?\UNC\") {
        format!(r"\\{unc}")
    } else if let Some(stripped) = raw.strip_prefix(r"\\?\") {
        stripped.to_string()
    } else {
        raw.into_owned()
    }
}

fn trim_utf8_tail(bytes: &[u8]) -> &[u8] {
    match std::str::from_utf8(bytes) {
        Ok(_) => bytes,
        Err(e) if e.error_len().is_none() => &bytes[..e.valid_up_to()],
        Err(_) => bytes,
    }
}

pub(crate) fn guess_mime(path: &FsPath) -> &'static str {
    match path
        .extension()
        .and_then(|s| s.to_str())
        .map(str::to_ascii_lowercase)
        .as_deref()
    {
        Some("txt" | "log" | "rs" | "kt" | "java" | "py" | "ts" | "tsx" | "jsx" | "c" | "cpp" | "h" | "go" | "sh" | "ps1" | "yaml" | "yml" | "ini" | "env") => "text/plain; charset=utf-8",
        Some("md" | "markdown") => "text/markdown; charset=utf-8",
        Some("html" | "htm") => "text/html; charset=utf-8",
        Some("css") => "text/css; charset=utf-8",
        Some("js" | "mjs") => "application/javascript",
        Some("json") => "application/json",
        Some("xml") => "application/xml",
        Some("svg") => "image/svg+xml",
        Some("toml") => "application/toml",
        Some("png") => "image/png",
        Some("jpg" | "jpeg") => "image/jpeg",
        Some("webp") => "image/webp",
        Some("gif") => "image/gif",
        Some("mp4") => "video/mp4",
        Some("mp3") => "audio/mpeg",
        Some("wav") => "audio/wav",
        Some("pdf") => "application/pdf",
        Some("zip") => "application/zip",
        _ => "application/octet-stream",
    }
}
