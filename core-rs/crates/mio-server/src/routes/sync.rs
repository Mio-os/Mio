//! 运行时同步、节点级配置、统计、清理、附件与平台探测路由（严格对齐 JVM `RuntimeSyncRoutes` & `PlatformRoutes`）。

use crate::{bad_request, internal_error, not_found, not_implemented, AppState};
use axum::body::Bytes;
use axum::extract::{Path, Query, State};
use axum::http::header::CONTENT_TYPE;
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, post, put};
use axum::{Json, Router};
use mio_model::{
    invalidate_scopes, ApiError, BoolResponseDto, McpLongTaskToggleDto, McpOAuthTokenDto,
    OrphanCleanRequestDto, ProviderTestRequestDto, RemoteModelsRequestDto, StringValueDto,
    SweepOrphansRequestDto, SweepOrphansResponseDto, UserProfilePatchDto, VercelGatewayRequestDto,
};
use serde::Deserialize;
use std::sync::Arc;

pub fn sync_routes() -> Router<Arc<AppState>> {
    Router::new()
        // Provider network helpers
        .route("/providers/remote-models", post(fetch_remote_models))
        .route("/providers/test-connection", post(test_provider_connection))
        // Background Jobs & Active Automations
        .route("/background-jobs", get(list_background_jobs))
        .route("/background-jobs/{id}/output", get(read_background_job_output))
        .route("/background-jobs/{id}/cancel", post(cancel_background_job))
        .route("/runs/active-automations", get(list_active_automations))
        // User Profile
        .route("/user-profile", get(get_user_profile).put(update_user_profile))
        .route(
            "/user-profile/avatar",
            get(get_user_avatar).post(upload_user_avatar),
        )
        // Stats
        .route("/stats/usage", get(get_usage_stats))
        .route("/stats/storage", get(get_storage_stats))
        // Storage Cleaner
        .route("/storage/cleaner/scan", get(scan_storage_orphans))
        .route("/storage/cleaner/clean", post(clean_storage_orphans))
        // Media Info & Storage Summary
        .route("/media/images/storage", get(get_media_storage))
        .route("/media/images/info", get(get_media_info))
        // Tool Settings & Vercel Gateway
        .route("/tools/settings", get(get_tool_settings))
        .route("/tools/settings/vercel-key", put(set_vercel_key))
        .route("/tools/settings/hanime-cookie", put(set_hanime_cookie))
        .route("/tools/settings/mcp-long-task", put(set_mcp_long_task))
        .route("/tools/settings/mcp-oauth", put(set_mcp_oauth))
        .route("/tools/vercel/search", post(vercel_search))
        .route("/tools/vercel/fetch", post(vercel_fetch))
        // Session Permission Env
        .route("/sessions/{id}/permission-env", get(get_permission_env))
        // Attachments
        .route("/attachments/retain", post(retain_attachments))
        .route("/attachments/sweep", post(sweep_attachments))
        .route("/attachments/documents/upload", post(upload_attachment_document))
        .route("/attachments/documents", get(list_attachment_documents))
        // PRoot Linux Env (Android-only capability: 501 NOT_IMPLEMENTED on desktop/server nodes, 1:1 with JVM HeadlessMioServer)
        .route("/linux-env", get(linux_env_not_implemented))
        .route("/linux-env/{envId}/install", post(linux_env_not_implemented))
        .route("/linux-env/{envId}/start-install", post(linux_env_not_implemented))
        .route("/linux-env/{envId}/reinstall", post(linux_env_not_implemented))
        .route("/linux-env/{envId}", delete(linux_env_not_implemented))
        .route("/linux-env/{envId}/image", get(linux_env_not_implemented))
        .route("/linux-env/{envId}/path", get(linux_env_not_implemented))
        .route("/linux-env/{envId}/failure", delete(linux_env_not_implemented))
}

// ── Provider Network Helpers ──────────────────────────────────────────────────

async fn fetch_remote_models(
    State(state): State<Arc<AppState>>,
    Json(body): Json<RemoteModelsRequestDto>,
) -> Response {
    match state.kernel.fetch_remote_models(&body.provider).await {
        Ok(models) => Json(models).into_response(),
        Err(msg) => (
            StatusCode::BAD_GATEWAY,
            Json(ApiError::new("REMOTE_MODELS_FAILED", msg)),
        )
            .into_response(),
    }
}

async fn test_provider_connection(
    State(state): State<Arc<AppState>>,
    Json(body): Json<ProviderTestRequestDto>,
) -> Response {
    let res = state
        .kernel
        .test_provider_connection(&body.provider, &body.model_id, &body.prompt, body.max_tokens)
        .await;
    Json(res).into_response()
}

// ── Background Jobs & Active Automations ──────────────────────────────────────

async fn list_background_jobs(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.processes().snapshot_jobs()).into_response()
}

async fn read_background_job_output(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let output = state.kernel.processes().read_job_output(&id);
    Json(mio_model::JobOutputResponseDto { output }).into_response()
}

async fn cancel_background_job(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let ok = state.kernel.processes().cancel_job(&id);
    if ok {
        state
            .event_bus
            .invalidate(invalidate_scopes::BACKGROUND_JOBS, Some(id));
    }
    Json(BoolResponseDto { ok }).into_response()
}

async fn list_active_automations(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.active_automation_runs()).into_response()
}

// ── User Profile ──────────────────────────────────────────────────────────────

async fn get_user_profile(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.user_profile().get()).into_response()
}

async fn update_user_profile(
    State(state): State<Arc<AppState>>,
    Json(body): Json<UserProfilePatchDto>,
) -> Response {
    match state.kernel.user_profile().patch(&body) {
        Ok(profile) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::USER_PROFILE, None);
            Json(profile).into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn get_user_avatar(State(state): State<Arc<AppState>>) -> Response {
    match state.kernel.user_profile().read_avatar_bytes() {
        Some(bytes) => {
            let mime = if bytes.starts_with(&[0x89, 0x50, 0x4E, 0x47]) {
                "image/png"
            } else if bytes.starts_with(b"RIFF") && bytes.get(8..12) == Some(b"WEBP") {
                "image/webp"
            } else if bytes.starts_with(b"GIF8") {
                "image/gif"
            } else {
                "image/jpeg"
            };
            axum::response::Response::builder()
                .status(StatusCode::OK)
                .header(CONTENT_TYPE, mime)
                .body(axum::body::Body::from(bytes))
                .unwrap()
                .into_response()
        }
        None => not_found("User avatar not set"),
    }
}

async fn upload_user_avatar(State(state): State<Arc<AppState>>, body: Bytes) -> Response {
    if body.is_empty() {
        return bad_request("Empty avatar bytes");
    }
    match state.kernel.user_profile().save_avatar_bytes(&body) {
        Ok(profile) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::USER_PROFILE, None);
            Json(profile).into_response()
        }
        Err(e) => bad_request(e),
    }
}

// ── Stats ─────────────────────────────────────────────────────────────────────

async fn get_usage_stats(State(state): State<Arc<AppState>>) -> Response {
    match state.kernel.compute_usage_stats().await {
        Ok(stats) => Json(stats).into_response(),
        Err(e) => internal_error(e),
    }
}

async fn get_storage_stats(State(state): State<Arc<AppState>>) -> Response {
    match state.kernel.compute_storage_stats().await {
        Ok(stats) => Json(stats).into_response(),
        Err(e) => internal_error(e),
    }
}

// ── Storage Cleaner ───────────────────────────────────────────────────────────

async fn scan_storage_orphans(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.scan_storage_orphans().await).into_response()
}

fn parse_optional_json<T: serde::de::DeserializeOwned + Default>(
    bytes: &Bytes,
) -> Result<T, String> {
    if bytes.iter().all(|b| b.is_ascii_whitespace()) {
        return Ok(T::default());
    }
    serde_json::from_slice(bytes).map_err(|e| format!("Invalid JSON body: {e}"))
}

async fn clean_storage_orphans(
    State(state): State<Arc<AppState>>,
    body: Bytes,
) -> Response {
    let payload: OrphanCleanRequestDto = match parse_optional_json(&body) {
        Ok(v) => v,
        Err(e) => return bad_request(e),
    };
    let res = state.kernel.clean_storage_orphans(payload.categories).await;
    state.event_bus.invalidate(invalidate_scopes::MEDIA, None);
    Json(res).into_response()
}

// ── Media Info & Storage ──────────────────────────────────────────────────────

async fn get_media_storage(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.media().storage_summary()).into_response()
}

#[derive(Debug, Deserialize)]
struct RefQuery {
    #[serde(rename = "ref", default)]
    reference: String,
}

async fn get_media_info(
    State(state): State<Arc<AppState>>,
    Query(q): Query<RefQuery>,
) -> Response {
    let r = q.reference.trim();
    if r.is_empty() {
        return bad_request("Missing required query parameter 'ref'");
    }
    match state.kernel.media().info(r) {
        Some(info) => Json(info).into_response(),
        None => Json(mio_model::MediaImageInfoDto {
            title: String::new(),
            sha256: None,
            mime: None,
            size_bytes: None,
            width: None,
            height: None,
            time: None,
            description: None,
            has_cloud_object: false,
            source_url: None,
            deleted: true,
            original_file_name: None,
        })
        .into_response(),
    }
}

// ── Tool Settings & Vercel Gateway ────────────────────────────────────────────

async fn get_tool_settings(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.tool_settings().get()).into_response()
}

async fn set_vercel_key(
    State(state): State<Arc<AppState>>,
    Json(body): Json<StringValueDto>,
) -> Response {
    match state
        .kernel
        .tool_settings()
        .set_vercel_key(body.value.as_deref().unwrap_or(""))
    {
        Ok(()) => {
            state.event_bus.invalidate(invalidate_scopes::TOOLS, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn set_hanime_cookie(
    State(state): State<Arc<AppState>>,
    Json(body): Json<StringValueDto>,
) -> Response {
    match state
        .kernel
        .tool_settings()
        .set_hanime_cookie(body.value.as_deref().unwrap_or(""))
    {
        Ok(()) => {
            state.event_bus.invalidate(invalidate_scopes::TOOLS, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn set_mcp_long_task(
    State(state): State<Arc<AppState>>,
    Json(body): Json<McpLongTaskToggleDto>,
) -> Response {
    match state
        .kernel
        .tool_settings()
        .set_mcp_long_task(&body.server_id, body.enabled)
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::TOOLS, Some(body.server_id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn set_mcp_oauth(
    State(state): State<Arc<AppState>>,
    Json(body): Json<McpOAuthTokenDto>,
) -> Response {
    match state
        .kernel
        .tool_settings()
        .set_mcp_oauth_token(&body.server_id, body.token_json.as_deref())
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::TOOLS, Some(body.server_id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn vercel_search(
    State(state): State<Arc<AppState>>,
    Json(body): Json<VercelGatewayRequestDto>,
) -> Response {
    let res = state
        .kernel
        .vercel_gateway_query(body.query.as_deref(), None)
        .await;
    Json(res).into_response()
}

async fn vercel_fetch(
    State(state): State<Arc<AppState>>,
    Json(body): Json<VercelGatewayRequestDto>,
) -> Response {
    let res = state
        .kernel
        .vercel_gateway_query(None, body.url.as_deref())
        .await;
    Json(res).into_response()
}

// ── Permission Environment ────────────────────────────────────────────────────

async fn get_permission_env(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    Json(state.kernel.permission_env(&id).await).into_response()
}

// ── Attachments ───────────────────────────────────────────────────────────────

#[derive(Debug, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
struct RetainAttachmentsBody {
    #[serde(default)]
    urls: Vec<String>,
    #[serde(default)]
    paths: Vec<String>,
    #[serde(default)]
    ids: Vec<String>,
}

async fn retain_attachments(
    State(state): State<Arc<AppState>>,
    body: Bytes,
) -> Response {
    let payload: RetainAttachmentsBody = match parse_optional_json(&body) {
        Ok(v) => v,
        Err(e) => return bad_request(e),
    };
    let mut all = payload.urls;
    all.extend(payload.paths);
    all.extend(payload.ids);
    if !all.is_empty() {
        state.kernel.attachments().retain(&all);
    }
    Json(BoolResponseDto { ok: true }).into_response()
}

async fn sweep_attachments(
    State(state): State<Arc<AppState>>,
    body: Bytes,
) -> Response {
    let keep_ms = if body.iter().all(|b| b.is_ascii_whitespace()) {
        5 * 60 * 1000
    } else {
        match serde_json::from_slice::<SweepOrphansRequestDto>(&body) {
            Ok(v) => v.keep_younger_than_ms,
            Err(e) => return bad_request(format!("Invalid JSON body: {e}")),
        }
    };
    let deleted = state.kernel.sweep_attachment_orphans(keep_ms).await;
    Json(SweepOrphansResponseDto { deleted }).into_response()
}

#[derive(Debug, Deserialize)]
struct UploadDocQuery {
    #[serde(default)]
    name: String,
}

async fn upload_attachment_document(
    State(state): State<Arc<AppState>>,
    Query(q): Query<UploadDocQuery>,
    body: Bytes,
) -> Response {
    let name = if q.name.trim().is_empty() {
        "file.bin"
    } else {
        q.name.trim()
    };
    match state.kernel.attachments().store_document(name, &body) {
        Ok(stored) => (StatusCode::CREATED, Json(stored)).into_response(),
        Err(e) => bad_request(format!("Failed to store document '{name}': {e}")),
    }
}

async fn list_attachment_documents(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.attachments().list_documents()).into_response()
}

// ── PRoot Linux Env (501 on non-PRoot nodes) ──────────────────────────────────

async fn linux_env_not_implemented() -> Response {
    not_implemented("linuxEnv")
}
