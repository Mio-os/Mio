//! 自动化、插件、媒体签名、纯标准 ZIP 备份、工具目录与联网搜索路由（1:1 对齐 JVM 契约）。

use crate::{bad_request, internal_error, not_found, percent_encode_query, AppState};
use axum::body::Bytes;
use axum::extract::{Path, Query, State};
use axum::http::header::{
    ACCEPT_RANGES, CONTENT_LENGTH, CONTENT_RANGE, CONTENT_TYPE, ETAG, IF_NONE_MATCH, RANGE,
};
use axum::http::{HeaderMap, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, patch, post, put};
use axum::{Json, Router};
use base64::Engine;
use mio_kernel::{parse_single_byte_range, MediaStore};
use mio_model::{
    error_codes, invalidate_scopes, ApiError, AutomationBindingPatchDto,
    AutomationConfigBaseResponseDto, AutomationCreateDto, AutomationManualRunDto,
    AutomationScopeDto, AutomationTask, BoolResponseDto, IdListDto, IntValueDto, MediaUploadDto,
    MediaUploadResponseDto, NameDto, PluginConfigValueDto, PluginInstallRequestDto,
    PluginStageCleanupDto, PluginToggleDto, PluginUiInvokeRequestDto, PluginUiInvokeResponseDto,
    SignedMediaUrlDto, StringValueDto, ToolDescriptionOverrideDto, WebSearchExecuteDto,
    WebSearchSaveDto, WebSearchToggleDto, API_PREFIX,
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
        // Automations (all 11 JVM routes)
        .route("/automations", get(list_automations))
        .route("/automations/config-base", get(automation_config_base))
        .route(
            "/automations/execution-error/{sessionId}",
            get(automation_execution_error),
        )
        .route("/automations/create", post(create_automation))
        .route(
            "/automations/{id}",
            get(get_automation)
                .put(put_automation)
                .delete(delete_automation),
        )
        .route("/automations/{id}/copy", post(copy_automation))
        .route("/automations/{id}/scope", patch(set_automation_scope))
        .route("/automations/{id}/binding", patch(patch_automation_binding))
        .route("/automations/{id}/run", post(run_automation_now))
        // Plugins (all 13 JVM routes)
        .route("/plugins", get(list_plugins))
        .route("/plugins/runtime-status", get(plugin_runtime_status))
        .route("/plugins/dev", get(list_dev_plugins))
        .route("/plugins/stage-zip", post(stage_plugin_zip))
        .route("/plugins/install", post(install_plugin))
        .route("/plugins/stage/cancel", post(cancel_plugin_stage))
        .route("/plugins/{id}/enabled", patch(toggle_plugin_enabled))
        .route("/plugins/{id}/ui-enabled", patch(toggle_plugin_ui_enabled))
        .route("/plugins/{id}", delete(uninstall_plugin))
        .route("/plugins/{id}/config", get(get_plugin_config))
        .route("/plugins/{id}/config/{key}", put(set_plugin_config))
        .route("/plugins/{id}/ui-asset", get(get_plugin_ui_asset))
        .route("/plugins/{id}/ui-action/{fn}", post(invoke_plugin_ui_action))
        // Media (JVM-aligned 2-param signed URL + ETag/304 + HTTP Range streaming)
        .route("/media/images", get(list_media))
        .route("/media/upload", post(upload_media))
        .route("/media/sign", get(sign_media))
        .route("/media/content", get(serve_media_content))
        .route("/media/images/delete", post(delete_media))
        // Pure Standard Unencrypted ZIP v3 Backup (all 5 JVM routes)
        .route("/backup/estimate", get(estimate_backup))
        .route("/backup/inspect", post(inspect_backup))
        .route("/backup/export", post(export_backup))
        .route("/backup/import", post(import_backup))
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

// ── Automations ───────────────────────────────────────────────────────────────

async fn list_automations(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.automations().list()).into_response()
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ConfigBaseQuery {
    #[serde(default)]
    anchor_type: String,
    #[serde(default)]
    anchor_id: String,
}

async fn automation_config_base(
    State(state): State<Arc<AppState>>,
    Query(q): Query<ConfigBaseQuery>,
) -> Response {
    let raw = if q.anchor_type == "SESSION" && !q.anchor_id.is_empty() {
        let sid = q.anchor_id;
        state
            .kernel
            .db()
            .run_blocking(move |db| db.get_session_config(&sid))
            .await
            .ok()
            .flatten()
    } else {
        state
            .kernel
            .db()
            .run_blocking(|db| db.get_global_config())
            .await
            .ok()
    };
    let baseline = raw.map(|values| {
        serde_json::json!({
            "values": values,
            "sources": {}
        })
    });
    Json(AutomationConfigBaseResponseDto { baseline }).into_response()
}

async fn automation_execution_error(
    State(state): State<Arc<AppState>>,
    Path(session_id): Path<String>,
) -> Response {
    let err = state.kernel.automations().execution_error(&session_id);
    Json(StringValueDto { value: err }).into_response()
}

async fn create_automation(
    State(state): State<Arc<AppState>>,
    Json(body): Json<AutomationCreateDto>,
) -> Response {
    let task_id = body.task.id.clone();
    match state
        .kernel
        .automations()
        .create_with_bindings(body.task, body.overrides)
    {
        Ok(result_name) => {
            if result_name == "CREATED" {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::AUTOMATIONS, Some(task_id));
            }
            Json(StringValueDto::some(result_name)).into_response()
        }
        Err(e) => bad_request(e),
    }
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
        Err(e) => bad_request(e),
    }
}

async fn copy_automation(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<NameDto>,
) -> Response {
    match state.kernel.automations().copy_task(&id, &body.name) {
        Ok(_) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::AUTOMATIONS, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn set_automation_scope(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<AutomationScopeDto>,
) -> Response {
    if body.anchor_type != "GLOBAL" && body.anchor_type != "SESSION" {
        return bad_request(format!("Unknown anchorType '{}'", body.anchor_type));
    }
    if body.anchor_type == "SESSION" {
        let sid = body.anchor_id.clone();
        let exists = state
            .kernel
            .db()
            .run_blocking(move |db| db.get_session(&sid))
            .await
            .ok()
            .flatten()
            .is_some();
        if !exists {
            return Json(StringValueDto::some("MISSING_SESSION")).into_response();
        }
    }
    match state
        .kernel
        .automations()
        .set_scope(&id, &body.anchor_type, &body.anchor_id)
    {
        Ok(res) => {
            if res == "APPLIED" {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::AUTOMATIONS, Some(id));
            }
            Json(StringValueDto::some(res)).into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn patch_automation_binding(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<AutomationBindingPatchDto>,
) -> Response {
    match state
        .kernel
        .automations()
        .patch_binding_field(&id, &body.field_name, body.values)
    {
        Ok(_) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::AUTOMATIONS, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn delete_automation(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state.kernel.automations().delete(&id) {
        Ok(_) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::AUTOMATIONS, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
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
            Json(StringValueDto::some(child_session_id)).into_response()
        }
        Err(e) => {
            let status = if e.contains("不存在") || e.contains("不能为空") {
                StatusCode::BAD_REQUEST
            } else {
                StatusCode::CONFLICT
            };
            let code = if status == StatusCode::CONFLICT {
                error_codes::CONFLICT
            } else {
                error_codes::BAD_REQUEST
            };
            (status, Json(ApiError::new(code, e))).into_response()
        }
    }
}

// ── Plugins ───────────────────────────────────────────────────────────────────

async fn list_plugins(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.plugins().list_response()).into_response()
}

async fn plugin_runtime_status(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.plugins().runtime_statuses()).into_response()
}

async fn list_dev_plugins(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.plugins().scan_dev_plugins()).into_response()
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
    let mut existing: HashSet<String> = state.kernel.tools().names().into_iter().collect();
    for name in body.existing_tool_names {
        existing.insert(name);
    }
    match tokio::task::spawn_blocking(move || {
        store.install_from_staging(
            std::path::Path::new(&body.staging_path),
            body.confirm_high_risk,
            &existing,
            body.remove_source,
        )
    })
    .await
    {
        Ok(Ok(installed)) => {
            let pid = installed
                .manifest
                .as_ref()
                .map(|m| m.id.clone())
                .unwrap_or_default();
            state
                .event_bus
                .invalidate(invalidate_scopes::PLUGINS, Some(pid));
            Json(StringValueDto::some(installed.manifest_json)).into_response()
        }
        Ok(Err(e)) => (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new("PLUGIN_ERROR", e)),
        )
            .into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn cancel_plugin_stage(
    State(state): State<Arc<AppState>>,
    Json(body): Json<PluginStageCleanupDto>,
) -> Response {
    let store = state.kernel.plugins().clone();
    let _ = tokio::task::spawn_blocking(move || {
        store.cancel_staged(std::path::Path::new(&body.staging_path));
    })
    .await;
    Json(BoolResponseDto { ok: true }).into_response()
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
    Json(BoolResponseDto { ok: true }).into_response()
}

async fn toggle_plugin_ui_enabled(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<PluginToggleDto>,
) -> Response {
    let ok = state.kernel.plugins().set_ui_enabled(&id, body.enabled);
    if ok {
        state
            .event_bus
            .invalidate(invalidate_scopes::PLUGINS, Some(id));
    }
    Json(BoolResponseDto { ok: true }).into_response()
}

async fn uninstall_plugin(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state.kernel.plugins().uninstall(&id) {
        Ok(_) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::PLUGINS, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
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
    match state.kernel.plugins().set_config_value(&id, &key, body.value) {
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
struct PluginAssetQuery {
    #[serde(default)]
    path: String,
}

async fn get_plugin_ui_asset(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Query(q): Query<PluginAssetQuery>,
) -> Response {
    let store = state.kernel.plugins().clone();
    let rel = q.path;
    match tokio::task::spawn_blocking(move || store.read_ui_asset(&id, &rel)).await {
        Ok(Ok((bytes, mime))) => axum::response::Response::builder()
            .status(StatusCode::OK)
            .header(CONTENT_TYPE, mime)
            .header(CONTENT_LENGTH, bytes.len().to_string())
            .body(axum::body::Body::from(bytes))
            .unwrap()
            .into_response(),
        Ok(Err(e)) => not_found(e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn invoke_plugin_ui_action(
    State(state): State<Arc<AppState>>,
    Path((id, fn_name)): Path<(String, String)>,
    Json(body): Json<PluginUiInvokeRequestDto>,
) -> Response {
    let Some(plugin) = state.kernel.plugins().list().into_iter().find(|p| {
        p.enabled
            && p.ui_enabled
            && p.manifest
                .as_ref()
                .map(|m| m.id == id)
                .unwrap_or(false)
    }) else {
        return (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new(
                "PLUGIN_UI_ERROR",
                format!("Enabled plugin '{id}' not found"),
            )),
        )
            .into_response();
    };
    let entry = plugin
        .manifest
        .as_ref()
        .map(|m| m.entry.clone())
        .unwrap_or_else(|| "main.js".to_string());
    let config = serde_json::to_value(state.kernel.plugins().config_values(&id))
        .unwrap_or(Value::Object(Map::new()));
    match state
        .kernel
        .invoke_plugin_handler(
            std::path::Path::new(&plugin.dir_path),
            &entry,
            &fn_name,
            &body.args,
            &config,
        )
        .await
    {
        Ok(raw) => {
            let result = serde_json::from_str::<Value>(&raw).unwrap_or(Value::String(raw));
            Json(PluginUiInvokeResponseDto { result }).into_response()
        }
        Err(e) => (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new("PLUGIN_UI_ERROR", e)),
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
            let signed = build_signed_media(&state, &entry.reference);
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

#[derive(Debug, Deserialize)]
struct MediaRefQuery {
    #[serde(rename = "ref")]
    reference: String,
}

async fn sign_media(
    State(state): State<Arc<AppState>>,
    Query(q): Query<MediaRefQuery>,
) -> Response {
    let reference = q.reference.trim();
    if reference.is_empty() {
        return bad_request("Missing query param 'ref'");
    }
    Json(build_signed_media(&state, reference)).into_response()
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
    let Some((meta, path)) = state.kernel.media().get(reference) else {
        return not_found(format!("Media '{reference}' not found"));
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
                .header(CONTENT_TYPE, meta.mime)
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
                .header(CONTENT_TYPE, meta.mime)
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
    let deleted = state.kernel.media().delete(&body.ids) as i32;
    state.event_bus.invalidate(invalidate_scopes::MEDIA, None);
    Json(IntValueDto { value: deleted }).into_response()
}

fn build_signed_media(state: &AppState, reference: &str) -> SignedMediaUrlDto {
    let now_sec = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0);
    let exp = now_sec + MEDIA_SIGN_TTL_SEC;
    let sig = MediaStore::sign_token(state.auth.secret_token(), reference, exp);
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
    let est = tokio::task::spawn_blocking(move || BackupEngine::estimate(&data_dir))
        .await
        .unwrap_or_default();
    Json(est).into_response()
}

async fn inspect_backup(body: Bytes) -> Response {
    match tokio::task::spawn_blocking(move || BackupEngine::inspect(&body)).await {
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
    let data_dir = state.kernel.data_dir().to_path_buf();
    let device = state.node_name.clone();
    match tokio::task::spawn_blocking(move || BackupEngine::export(&data_dir, &device)).await {
        Ok(Ok((bytes, _manifest))) => axum::response::Response::builder()
            .status(StatusCode::OK)
            .header(CONTENT_TYPE, "application/zip")
            .header(CONTENT_LENGTH, bytes.len().to_string())
            .body(axum::body::Body::from(bytes))
            .unwrap()
            .into_response(),
        Ok(Err(e)) => internal_error(e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn import_backup(State(state): State<Arc<AppState>>, body: Bytes) -> Response {
    let target_dir = state.kernel.data_dir().to_path_buf();
    match tokio::task::spawn_blocking(move || BackupEngine::import(&body, &target_dir)).await {
        Ok(Ok(result)) => {
            state.event_bus.invalidate(invalidate_scopes::ALL, None);
            Json(result).into_response()
        }
        Ok(Err(e)) => (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new("BACKUP_ERROR", e)),
        )
            .into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn cancel_backup() -> Response {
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
        Err(e) => internal_error(e),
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
