use crate::{internal_error, not_found, AppState};
use axum::body::Bytes;
use axum::extract::{Path, Query, State};
use axum::http::header::{ACCEPT_RANGES, CONTENT_LENGTH, CONTENT_RANGE, CONTENT_TYPE, RANGE};
use axum::http::{HeaderMap, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, patch, post, put};
use axum::{Json, Router};
use base64::Engine;
use mio_kernel::{parse_single_byte_range, MediaStore};
use mio_model::{
    error_codes, invalidate_scopes, ApiError, AutomationManualRunDto, AutomationTask,
    BackupExportDto, BackupRestoreDto, BackupRestoreResultDto, BoolResponseDto, IdListDto,
    IntValueDto, MediaUploadDto, MediaUploadResponseDto, PluginConfigValueDto,
    PluginInstallRequestDto, PluginToggleDto, SignedMediaUrlDto, StringValueDto,
    SubagentDispatchDto, ToolDescriptionOverrideDto, WebSearchExecuteDto, WebSearchSaveDto,
    WebSearchToggleDto, API_PREFIX,
};
use mio_session::BackupEngine;
use serde::Deserialize;
use serde_json::{Map, Value};
use std::collections::HashSet;
use std::io::{Read, Seek, SeekFrom};
use std::sync::Arc;
use std::time::{SystemTime, UNIX_EPOCH};

const MEDIA_SIGN_TTL_SEC: i64 = 300;

pub fn ops_routes() -> Router<Arc<AppState>> {
    Router::new()
        // Automations
        .route("/automations", get(list_automations).post(create_automation))
        .route(
            "/automations/{id}",
            get(get_automation)
                .put(put_automation)
                .delete(delete_automation),
        )
        .route("/automations/{id}/run", post(run_automation_now))
        // Plugins (3-tier fence + Node --permission JS sandbox)
        .route("/plugins", get(list_plugins))
        .route("/plugins/stage-zip", post(stage_plugin_zip))
        .route("/plugins/install", post(install_plugin))
        .route("/plugins/{id}/enabled", patch(toggle_plugin_enabled))
        .route("/plugins/{id}", delete(uninstall_plugin))
        .route("/plugins/{id}/config", get(get_plugin_config))
        .route("/plugins/{id}/config/{key}", put(set_plugin_config))
        .route("/plugins/{id}/invoke/{handler}", post(invoke_plugin_handler))
        .route("/plugins/{id}/ui-asset", get(get_plugin_ui_asset))
        .route("/plugins/{id}/ui-action/{handler}", post(invoke_plugin_handler))
        // Media (signed URL + HTTP byte-Range streaming)
        .route("/media/images", get(list_media))
        .route("/media/upload", post(upload_media))
        .route("/media/sign", get(sign_media))
        .route("/media/content", get(serve_media_content))
        .route("/media/images/delete", post(delete_media))
        // Encrypted .mcb Backup & Restore
        .route("/backup/export", post(export_backup))
        .route("/backup/restore", post(restore_backup))
        // Subagents & Durable Checkpoints
        .route("/subagents", get(list_subagents))
        .route("/subagents/dispatch", post(dispatch_subagent))
        .route("/subagents/{id}/cancel", post(cancel_subagent))
        .route("/checkpoints", get(list_checkpoints))
        // Dynamic Tool Catalog & Description Overrides
        .route("/tools/catalog", get(get_tool_catalog))
        .route(
            "/tools/descriptions",
            get(get_tool_descriptions).put(set_tool_description),
        )
        // Web Search Settings & Query
        .route("/web-search/settings", get(get_web_search_settings))
        .route("/web-search/services", put(save_web_search_service))
        .route(
            "/web-search/services/{id}/enabled",
            patch(toggle_web_search_service),
        )
        .route("/web-search/services/{id}", delete(delete_web_search_service))
        .route("/web-search/query", post(query_web_search))
}

// ── Automations ───────────────────────────────────────────────────────────────

async fn list_automations(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.automations().list()).into_response()
}

async fn get_automation(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state.kernel.automations().get(&id) {
        Some(task) => Json(task).into_response(),
        None => not_found(format!("Automation '{id}' not found")),
    }
}

async fn create_automation(
    State(state): State<Arc<AppState>>,
    Json(mut task): Json<AutomationTask>,
) -> Response {
    if task.id.trim().is_empty() {
        task.id = uuid::Uuid::new_v4().to_string();
    }
    match state.kernel.automations().upsert(task) {
        Ok(saved) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::AUTOMATIONS, Some(saved.id.clone()));
            (StatusCode::CREATED, Json(saved)).into_response()
        }
        Err(e) => (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new(error_codes::BAD_REQUEST, e)),
        )
            .into_response(),
    }
}

async fn put_automation(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(mut task): Json<AutomationTask>,
) -> Response {
    task.id = id.clone();
    match state.kernel.automations().upsert(task) {
        Ok(saved) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::AUTOMATIONS, Some(id));
            Json(saved).into_response()
        }
        Err(e) => (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new(error_codes::BAD_REQUEST, e)),
        )
            .into_response(),
    }
}

async fn delete_automation(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state.kernel.automations().delete(&id) {
        Ok(ok) => {
            if ok {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::AUTOMATIONS, Some(id));
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn run_automation_now(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<AutomationManualRunDto>,
) -> Response {
    let sid = (!body.session_id.trim().is_empty()).then_some(body.session_id);
    match state.kernel.trigger_automation(&id, sid).await {
        Ok(child_session_id) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::AUTOMATIONS, Some(id));
            state
                .event_bus
                .invalidate(invalidate_scopes::SESSIONS, Some(child_session_id.clone()));
            Json(StringValueDto {
                value: child_session_id,
            })
            .into_response()
        }
        Err(e) => (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new(error_codes::BAD_REQUEST, e)),
        )
            .into_response(),
    }
}

// ── Plugins ───────────────────────────────────────────────────────────────────

async fn list_plugins(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.plugins().list()).into_response()
}

async fn stage_plugin_zip(State(state): State<Arc<AppState>>, body: Bytes) -> Response {
    let store = state.kernel.plugins().clone();
    match tokio::task::spawn_blocking(move || store.stage_zip(&body)).await {
        Ok(Ok(staged)) => Json(staged).into_response(),
        Ok(Err(e)) => (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new("PLUGIN_ERROR", e)),
        )
            .into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn install_plugin(
    State(state): State<Arc<AppState>>,
    Json(body): Json<PluginInstallRequestDto>,
) -> Response {
    let store = state.kernel.plugins().clone();
    let existing_tools: HashSet<String> = state.kernel.tools().names().into_iter().collect();
    match tokio::task::spawn_blocking(move || {
        store.install_from_staging(
            std::path::Path::new(&body.staging_path),
            body.confirm_high_risk,
            &existing_tools,
            body.remove_source,
        )
    })
    .await
    {
        Ok(Ok(installed)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::PLUGINS, Some(installed.manifest.id.clone()));
            Json(installed).into_response()
        }
        Ok(Err(e)) => (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new("PLUGIN_ERROR", e)),
        )
            .into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn toggle_plugin_enabled(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<PluginToggleDto>,
) -> Response {
    let ok = state.kernel.plugins().set_enabled(&id, body.enabled);
    if ok {
        state
            .event_bus
            .invalidate(invalidate_scopes::PLUGINS, Some(id));
    }
    Json(BoolResponseDto { ok }).into_response()
}

async fn uninstall_plugin(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state.kernel.plugins().uninstall(&id) {
        Ok(ok) => {
            if ok {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::PLUGINS, Some(id));
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Err(e) => (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new("PLUGIN_ERROR", e)),
        )
            .into_response(),
    }
}

async fn get_plugin_config(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    Json(state.kernel.plugins().config_values(&id)).into_response()
}

async fn set_plugin_config(
    State(state): State<Arc<AppState>>,
    Path((id, key)): Path<(String, String)>,
    Json(body): Json<PluginConfigValueDto>,
) -> Response {
    match state
        .kernel
        .plugins()
        .set_config_value(&id, &key, body.value)
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::PLUGINS, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e),
    }
}

#[derive(Debug, Deserialize)]
struct PluginUiAssetQuery {
    #[serde(default)]
    path: String,
}

async fn get_plugin_ui_asset(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Query(q): Query<PluginUiAssetQuery>,
) -> Response {
    match state.kernel.plugins().read_ui_asset(&id, &q.path) {
        Ok((bytes, mime)) => axum::response::Response::builder()
            .status(StatusCode::OK)
            .header(CONTENT_TYPE, mime)
            .body(axum::body::Body::from(bytes))
            .unwrap()
            .into_response(),
        Err(msg) => not_found(msg),
    }
}

async fn invoke_plugin_handler(
    State(state): State<Arc<AppState>>,
    Path((id, handler)): Path<(String, String)>,
    Json(args): Json<Map<String, Value>>,
) -> Response {
    let Some(plugin) = state
        .kernel
        .plugins()
        .list()
        .into_iter()
        .find(|p| p.manifest.id == id && p.enabled)
    else {
        return not_found(format!("Enabled plugin '{id}' not found"));
    };
    let config = serde_json::to_value(state.kernel.plugins().config_values(&id))
        .unwrap_or(Value::Object(Map::new()));
    match state
        .kernel
        .invoke_plugin_handler(
            std::path::Path::new(&plugin.dir_path),
            &plugin.manifest.entry,
            &handler,
            &args,
            &config,
        )
        .await
    {
        Ok(result) => Json(StringValueDto { value: result }).into_response(),
        Err(e) => (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new("PLUGIN_SANDBOX_ERROR", e)),
        )
            .into_response(),
    }
}

// ── Media ─────────────────────────────────────────────────────────────────────

async fn list_media(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.media().list()).into_response()
}

async fn upload_media(
    State(state): State<Arc<AppState>>,
    Json(body): Json<MediaUploadDto>,
) -> Response {
    let Ok(bytes) = base64::engine::general_purpose::STANDARD.decode(body.base64.trim()) else {
        return (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new(error_codes::BAD_REQUEST, "Invalid base64")),
        )
            .into_response();
    };
    match state.kernel.media().upload(&body.name, &body.mime, &bytes) {
        Ok(entry) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MEDIA, Some(entry.reference.clone()));
            let signed = build_signed_media_url(state.auth.secret_token(), &entry.reference);
            (
                StatusCode::CREATED,
                Json(MediaUploadResponseDto {
                    reference: entry.reference,
                    signed_path: signed.path,
                }),
            )
                .into_response()
        }
        Err(e) => internal_error(e),
    }
}

#[derive(Debug, Deserialize)]
struct RefQuery {
    #[serde(rename = "ref")]
    reference: String,
}

async fn sign_media(
    State(state): State<Arc<AppState>>,
    Query(q): Query<RefQuery>,
) -> Response {
    if q.reference.trim().is_empty() {
        return (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new(error_codes::BAD_REQUEST, "Missing ref")),
        )
            .into_response();
    }
    Json(build_signed_media_url(
        state.auth.secret_token(),
        q.reference.trim(),
    ))
    .into_response()
}

async fn serve_media_content(
    State(state): State<Arc<AppState>>,
    headers: HeaderMap,
    Query(q): Query<RefQuery>,
) -> Response {
    let Some((meta, path)) = state.kernel.media().get(q.reference.trim()) else {
        return not_found(format!("Media '{}' not found", q.reference));
    };
    let total_len = meta.size_bytes;
    let range_hdr = headers
        .get(RANGE)
        .and_then(|v| v.to_str().ok())
        .map(str::to_string);

    if let Some(rh) = range_hdr.filter(|s| s.starts_with("bytes=")) {
        let Some((start, end)) = parse_single_byte_range(&rh, total_len) else {
            return axum::response::Response::builder()
                .status(StatusCode::RANGE_NOT_SATISFIABLE)
                .header(CONTENT_RANGE, format!("bytes */{total_len}"))
                .body(axum::body::Body::empty())
                .unwrap();
        };
        let len = (end - start + 1) as usize;
        let read_res = tokio::task::spawn_blocking(move || -> std::io::Result<Vec<u8>> {
            let mut file = std::fs::File::open(path)?;
            file.seek(SeekFrom::Start(start))?;
            let mut buf = vec![0u8; len];
            file.read_exact(&mut buf)?;
            Ok(buf)
        })
        .await;
        match read_res {
            Ok(Ok(bytes)) => axum::response::Response::builder()
                .status(StatusCode::PARTIAL_CONTENT)
                .header(CONTENT_TYPE, meta.mime)
                .header(ACCEPT_RANGES, "bytes")
                .header(CONTENT_RANGE, format!("bytes {start}-{end}/{total_len}"))
                .header(CONTENT_LENGTH, bytes.len().to_string())
                .body(axum::body::Body::from(bytes))
                .unwrap(),
            _ => internal_error("Failed to read media range".to_string()),
        }
    } else {
        match tokio::fs::read(&path).await {
            Ok(bytes) => axum::response::Response::builder()
                .status(StatusCode::OK)
                .header(CONTENT_TYPE, meta.mime)
                .header(ACCEPT_RANGES, "bytes")
                .header(CONTENT_LENGTH, bytes.len().to_string())
                .body(axum::body::Body::from(bytes))
                .unwrap(),
            Err(e) => internal_error(e.to_string()),
        }
    }
}

async fn delete_media(
    State(state): State<Arc<AppState>>,
    Json(body): Json<IdListDto>,
) -> Response {
    let deleted = state.kernel.media().delete(&body.ids);
    if deleted > 0 {
        state.event_bus.invalidate(invalidate_scopes::MEDIA, None);
    }
    Json(IntValueDto {
        value: deleted as i32,
    })
    .into_response()
}

fn build_signed_media_url(secret: &str, reference: &str) -> SignedMediaUrlDto {
    let now_sec = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0);
    let exp = now_sec + MEDIA_SIGN_TTL_SEC;
    let sig = MediaStore::sign_token(secret, reference, exp);
    SignedMediaUrlDto {
        path: format!("{API_PREFIX}/media/content?ref={reference}&exp={exp}&sig={sig}"),
        expires_at_epoch_sec: exp,
    }
}

// ── Backup (.mcb AES-256-GCM) ─────────────────────────────────────────────────

async fn export_backup(
    State(state): State<Arc<AppState>>,
    Json(body): Json<BackupExportDto>,
) -> Response {
    let data_dir = state.kernel.data_dir().to_path_buf();
    let node_id = state.node_id.clone();
    match tokio::task::spawn_blocking(move || {
        BackupEngine::export(&data_dir, &node_id, body.password.as_deref())
    })
    .await
    {
        Ok(Ok((bytes, _manifest))) => axum::response::Response::builder()
            .status(StatusCode::OK)
            .header(CONTENT_TYPE, "application/octet-stream")
            .header(CONTENT_LENGTH, bytes.len().to_string())
            .body(axum::body::Body::from(bytes))
            .unwrap(),
        Ok(Err(e)) => internal_error(e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn restore_backup(
    State(state): State<Arc<AppState>>,
    Json(body): Json<BackupRestoreDto>,
) -> Response {
    let Ok(bytes) = base64::engine::general_purpose::STANDARD.decode(body.base64.trim()) else {
        return (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new(error_codes::BAD_REQUEST, "Invalid base64")),
        )
            .into_response();
    };
    let target_dir = state.kernel.data_dir().to_path_buf();
    match tokio::task::spawn_blocking(move || {
        BackupEngine::restore(&bytes, &target_dir, body.password.as_deref())
    })
    .await
    {
        Ok(Ok((restored_files, manifest))) => Json(BackupRestoreResultDto {
            ok: true,
            restored_files,
            manifest,
        })
        .into_response(),
        Ok(Err(e)) => (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new(error_codes::BAD_REQUEST, e)),
        )
            .into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

// ── Subagents & Checkpoints ───────────────────────────────────────────────────

async fn list_subagents(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.subagents().list()).into_response()
}

async fn dispatch_subagent(
    State(state): State<Arc<AppState>>,
    Json(body): Json<SubagentDispatchDto>,
) -> Response {
    match state.kernel.dispatch_subagent(body).await {
        Ok(snap) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::SESSIONS, Some(snap.child_session_id.clone()));
            Json(snap).into_response()
        }
        Err(e) => (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new(error_codes::BAD_REQUEST, e)),
        )
            .into_response(),
    }
}

async fn cancel_subagent(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let child_sid = state.kernel.subagents().cancel_one(&id);
    if let Some(sid) = child_sid {
        let _ = state.kernel.stop_session(&sid).await;
        return Json(BoolResponseDto { ok: true }).into_response();
    }
    Json(BoolResponseDto { ok: false }).into_response()
}

async fn list_checkpoints(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.trace().checkpoints.list_all()).into_response()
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
        Err(e) => (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new(error_codes::BAD_REQUEST, e)),
        )
            .into_response(),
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
        Err(e) => internal_error(e),
    }
}

async fn toggle_web_search_service(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<WebSearchToggleDto>,
) -> Response {
    match state.kernel.web_search().set_enabled(&id, body.enabled) {
        Ok(ok) => {
            if ok {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::WEB_SEARCH, Some(id));
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn delete_web_search_service(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state.kernel.web_search().remove(&id) {
        Ok(ok) => {
            if ok {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::WEB_SEARCH, Some(id));
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn query_web_search(
    State(state): State<Arc<AppState>>,
    Json(body): Json<WebSearchExecuteDto>,
) -> Response {
    match state
        .kernel
        .web_search()
        .search(body.service_id.as_deref(), &body.query, body.limit)
        .await
    {
        Ok(res) => Json(res).into_response(),
        Err(e) => (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new(error_codes::BAD_REQUEST, e)),
        )
            .into_response(),
    }
}
