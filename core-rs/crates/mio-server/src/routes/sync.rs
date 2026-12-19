//! 运行时同步、节点级配置、统计、清理、附件与平台探测路由（严格对齐 JVM `RuntimeSyncRoutes` & `PlatformRoutes`）。

use crate::{bad_request, internal_error, not_found, not_implemented, AppState};
use axum::body::Bytes;
use axum::extract::{DefaultBodyLimit, Path, Query, State};
use axum::http::header::{
    CONTENT_DISPOSITION, CONTENT_SECURITY_POLICY, CONTENT_TYPE, X_CONTENT_TYPE_OPTIONS,
};
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, post, put};
use axum::{Json, Router};
use mio_model::{
    invalidate_scopes, ApiError, BoolResponseDto, LinuxEnvActionRequestDto,
    LinuxEnvActionResponseDto, McpLongTaskToggleDto, McpOAuthTokenDto, OrphanCleanRequestDto,
    ProviderTestRequestDto, RemoteModelsRequestDto, StringValueDto, SweepOrphansRequestDto,
    SweepOrphansResponseDto, UserProfilePatchDto, VercelGatewayRequestDto,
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
            get(get_user_avatar).merge(
                post(upload_user_avatar)
                    .layer(DefaultBodyLimit::max(mio_kernel::MAX_AVATAR_BYTES)),
            ),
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
        // PRoot Linux Env (delegated to platform plug when attached, e.g. Android PRoot; 501 on desktop/headless nodes)
        .route("/linux-env", get(get_linux_env_snapshot))
        .route("/linux-env/{envId}/install", post(install_linux_env))
        .route("/linux-env/{envId}/start-install", post(start_install_linux_env))
        .route("/linux-env/{envId}/reinstall", post(reinstall_linux_env))
        .route("/linux-env/{envId}", delete(uninstall_linux_env))
        .route("/linux-env/{envId}/image", get(get_linux_env_image))
        .route("/linux-env/{envId}/path", get(get_linux_env_path))
        .route("/linux-env/{envId}/failure", delete(clear_linux_env_failure))
}

// ── Provider Network Helpers ──────────────────────────────────────────────────

async fn fetch_remote_models(
    State(state): State<Arc<AppState>>,
    Json(body): Json<RemoteModelsRequestDto>,
) -> Response {
    if let Err(msg) = mio_kernel::validate_optional_http_url(&body.provider.base_url, "Base URL") {
        return bad_request(msg);
    }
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
    Json(state.kernel.snapshot_all_background_jobs()).into_response()
}

async fn read_background_job_output(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let output = state.kernel.read_any_background_job_output(&id);
    Json(mio_model::JobOutputResponseDto { output }).into_response()
}

async fn cancel_background_job(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let ok = state.kernel.cancel_any_background_job(&id);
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
    let store = state.kernel.user_profile().clone();
    match tokio::task::spawn_blocking(move || store.patch(&body)).await {
        Ok(Ok(profile)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::USER_PROFILE, None);
            Json(profile).into_response()
        }
        Ok(Err(e)) => internal_error(e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn get_user_avatar(State(state): State<Arc<AppState>>) -> Response {
    let store = state.kernel.user_profile().clone();
    match tokio::task::spawn_blocking(move || store.read_avatar_bytes()).await {
        Ok(Some(bytes)) => {
            let (mime, force_attachment) =
                crate::routes::files::detect_safe_image_headers(&bytes);
            let mut builder = axum::response::Response::builder()
                .status(StatusCode::OK)
                .header(CONTENT_TYPE, mime)
                .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
                .header(
                    CONTENT_SECURITY_POLICY,
                    crate::routes::files::FILE_RAW_CSP_HEADER,
                );
            if force_attachment {
                builder = builder.header(CONTENT_DISPOSITION, "attachment");
            }
            builder
                .body(axum::body::Body::from(bytes))
                .map(IntoResponse::into_response)
                .unwrap_or_else(|e| internal_error(e.to_string()))
        }
        Ok(None) => not_found("User avatar not set"),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn upload_user_avatar(State(state): State<Arc<AppState>>, body: Bytes) -> Response {
    if body.is_empty() {
        return bad_request("Empty avatar bytes");
    }
    if body.len() > mio_kernel::MAX_AVATAR_BYTES {
        return (
            StatusCode::PAYLOAD_TOO_LARGE,
            Json(ApiError::new(
                "PAYLOAD_TOO_LARGE",
                "Avatar payload exceeds 10 MiB limit",
            )),
        )
            .into_response();
    }
    let store = state.kernel.user_profile().clone();
    match tokio::task::spawn_blocking(move || store.save_avatar_bytes(&body)).await {
        Ok(Ok(profile)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::USER_PROFILE, None);
            Json(profile).into_response()
        }
        Ok(Err(e)) => bad_request(e),
        Err(e) => internal_error(e.to_string()),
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
    let media = state.kernel.media().clone();
    match tokio::task::spawn_blocking(move || media.storage_summary()).await {
        Ok(summary) => Json(summary).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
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
    let r = q.reference.trim().to_string();
    if r.is_empty() {
        return bad_request("Missing required query parameter 'ref'");
    }
    let media = state.kernel.media().clone();
    match tokio::task::spawn_blocking(move || media.info(&r)).await {
        Ok(Some(info)) => Json(info).into_response(),
        Ok(None) => Json(mio_model::MediaImageInfoDto {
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
        Err(e) => internal_error(e.to_string()),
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
        "file.bin".to_string()
    } else {
        q.name.trim().to_string()
    };
    let attachments = state.kernel.attachments().clone();
    let name_for_err = name.clone();
    match tokio::task::spawn_blocking(move || attachments.store_document(&name, &body)).await {
        Ok(Ok(stored)) => (StatusCode::CREATED, Json(stored)).into_response(),
        Ok(Err(e)) => bad_request(format!("Failed to store document '{name_for_err}': {e}")),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn list_attachment_documents(State(state): State<Arc<AppState>>) -> Response {
    let attachments = state.kernel.attachments().clone();
    match tokio::task::spawn_blocking(move || attachments.list_documents()).await {
        Ok(docs) => Json(docs).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

// ── PRoot Linux Env (platform plug on Android; 501 on non-PRoot nodes) ────────

async fn get_linux_env_snapshot(State(state): State<Arc<AppState>>) -> Response {
    let Some(backend) = state.kernel.platform().linux_env.as_ref() else {
        return not_implemented("linuxEnv");
    };
    let env_ids: Vec<String> = state
        .kernel
        .workenvs()
        .list()
        .into_iter()
        .map(|e| e.id)
        .collect();
    match backend.snapshot(&env_ids).await {
        Ok(snap) => Json(snap).into_response(),
        Err(e) => internal_error(e),
    }
}

async fn install_linux_env(
    State(state): State<Arc<AppState>>,
    Path(env_id): Path<String>,
    body: Bytes,
) -> Response {
    let Some(backend) = state.kernel.platform().linux_env.as_ref() else {
        return not_implemented("linuxEnv");
    };
    let req: LinuxEnvActionRequestDto = match parse_optional_json(&body) {
        Ok(v) => v,
        Err(e) => return bad_request(e),
    };
    match backend.install(&env_id, &req.url).await {
        Ok(err) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::LINUX_ENV, Some(env_id.clone()));
            state
                .event_bus
                .invalidate(invalidate_scopes::WORKENV, Some(env_id));
            Json(LinuxEnvActionResponseDto {
                error: err,
                ..Default::default()
            })
            .into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn start_install_linux_env(
    State(state): State<Arc<AppState>>,
    Path(env_id): Path<String>,
    body: Bytes,
) -> Response {
    let Some(backend) = state.kernel.platform().linux_env.clone() else {
        return not_implemented("linuxEnv");
    };
    let req: LinuxEnvActionRequestDto = match parse_optional_json(&body) {
        Ok(v) => v,
        Err(e) => return bad_request(e),
    };
    match backend.start_install(&env_id, &req.url).await {
        Ok(accepted) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::LINUX_ENV, Some(env_id.clone()));
            if accepted {
                spawn_linux_env_install_watcher(state.clone(), backend, env_id);
            }
            Json(LinuxEnvActionResponseDto {
                accepted,
                ..Default::default()
            })
            .into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn reinstall_linux_env(
    State(state): State<Arc<AppState>>,
    Path(env_id): Path<String>,
    body: Bytes,
) -> Response {
    let Some(backend) = state.kernel.platform().linux_env.as_ref() else {
        return not_implemented("linuxEnv");
    };
    let req: LinuxEnvActionRequestDto = match parse_optional_json(&body) {
        Ok(v) => v,
        Err(e) => return bad_request(e),
    };
    match backend.reinstall(&env_id, &req.url).await {
        Ok(err) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::LINUX_ENV, Some(env_id.clone()));
            state
                .event_bus
                .invalidate(invalidate_scopes::WORKENV, Some(env_id));
            Json(LinuxEnvActionResponseDto {
                error: err,
                ..Default::default()
            })
            .into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn uninstall_linux_env(
    State(state): State<Arc<AppState>>,
    Path(env_id): Path<String>,
) -> Response {
    let Some(backend) = state.kernel.platform().linux_env.as_ref() else {
        return not_implemented("linuxEnv");
    };
    match backend.uninstall(&env_id).await {
        Ok(err) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::LINUX_ENV, Some(env_id.clone()));
            state
                .event_bus
                .invalidate(invalidate_scopes::WORKENV, Some(env_id));
            Json(LinuxEnvActionResponseDto {
                error: err,
                ..Default::default()
            })
            .into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn get_linux_env_image(
    State(state): State<Arc<AppState>>,
    Path(env_id): Path<String>,
) -> Response {
    let Some(backend) = state.kernel.platform().linux_env.as_ref() else {
        return not_implemented("linuxEnv");
    };
    match backend.image_info(&env_id).await {
        Ok(image_info) => Json(LinuxEnvActionResponseDto {
            image_info,
            ..Default::default()
        })
        .into_response(),
        Err(e) => internal_error(e),
    }
}

async fn get_linux_env_path(
    State(state): State<Arc<AppState>>,
    Path(env_id): Path<String>,
) -> Response {
    let Some(backend) = state.kernel.platform().linux_env.as_ref() else {
        return not_implemented("linuxEnv");
    };
    match backend.container_path(&env_id).await {
        Ok(path) => Json(LinuxEnvActionResponseDto {
            path,
            ..Default::default()
        })
        .into_response(),
        Err(e) => internal_error(e),
    }
}

async fn clear_linux_env_failure(
    State(state): State<Arc<AppState>>,
    Path(env_id): Path<String>,
) -> Response {
    let Some(backend) = state.kernel.platform().linux_env.as_ref() else {
        return not_implemented("linuxEnv");
    };
    match backend.clear_install_failure(&env_id).await {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::LINUX_ENV, Some(env_id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e),
    }
}

/// 异步安装容器期间轮询宿主机状态机，每当下载百分比/解压条目/终态变化时通过 SSE 推送 `invalidate(linux_env)`，
/// 避免客户端进度条卡死；最长看护 10 分钟或终态自动退出。
fn spawn_linux_env_install_watcher(
    state: Arc<AppState>,
    backend: Arc<dyn mio_tools::LinuxEnvBackend>,
    env_id: String,
) {
    tokio::spawn(async move {
        let ids = vec![env_id.clone()];
        let mut last_sig = String::new();
        let mut seen_in_progress = false;
        for tick in 0..1_200u32 {
            tokio::time::sleep(std::time::Duration::from_millis(500)).await;
            let snap = match backend.snapshot(&ids).await {
                Ok(s) => s,
                Err(err) => {
                    tracing::warn!(
                        env_id = %env_id,
                        error = %err,
                        "Linux 环境安装看护轮询失败，发送最终失效通知后退出"
                    );
                    state
                        .event_bus
                        .invalidate(invalidate_scopes::LINUX_ENV, Some(env_id.clone()));
                    state
                        .event_bus
                        .invalidate(invalidate_scopes::WORKENV, Some(env_id.clone()));
                    break;
                }
            };
            let st_val = snap.statuses.get(&env_id);
            let fail_val = snap.install_failures.get(&env_id);
            let sig = format!("{:?}|{:?}", st_val, fail_val);
            let st_type = st_val
                .and_then(|v| v.get("type"))
                .and_then(|v| v.as_str())
                .unwrap_or("");
            let in_progress = st_type == "downloading" || st_type == "extracting";
            if in_progress {
                seen_in_progress = true;
            }
            if sig != last_sig {
                last_sig = sig;
                state
                    .event_bus
                    .invalidate(invalidate_scopes::LINUX_ENV, Some(env_id.clone()));
            }
            if !in_progress && (seen_in_progress || fail_val.is_some() || st_type == "installed" || tick >= 6) {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::WORKENV, Some(env_id.clone()));
                break;
            }
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{ServerAuth, ServerEventBus};
    use async_trait::async_trait;
    use mio_db::MioDb;
    use mio_kernel::AgentKernel;
    use mio_model::{LinuxEnvSnapshotDto, ServerEvent};

    struct FailingLinuxEnvBackend;

    #[async_trait]
    impl mio_tools::LinuxEnvBackend for FailingLinuxEnvBackend {
        async fn snapshot(&self, _env_ids: &[String]) -> Result<LinuxEnvSnapshotDto, String> {
            Err("simulated bridge failure".to_string())
        }
        async fn install(&self, _env_id: &str, _url: &str) -> Result<Option<String>, String> {
            Err("unsupported".to_string())
        }
        async fn start_install(&self, _env_id: &str, _url: &str) -> Result<bool, String> {
            Err("unsupported".to_string())
        }
        async fn reinstall(&self, _env_id: &str, _url: &str) -> Result<Option<String>, String> {
            Err("unsupported".to_string())
        }
        async fn uninstall(&self, _env_id: &str) -> Result<Option<String>, String> {
            Err("unsupported".to_string())
        }
        async fn image_info(&self, _env_id: &str) -> Result<Option<serde_json::Value>, String> {
            Err("unsupported".to_string())
        }
        async fn container_path(&self, _env_id: &str) -> Result<String, String> {
            Err("unsupported".to_string())
        }
        async fn clear_install_failure(&self, _env_id: &str) -> Result<(), String> {
            Err("unsupported".to_string())
        }
    }

    #[tokio::test]
    async fn linux_env_install_watcher_emits_final_invalidations_on_snapshot_error() {
        let bus = ServerEventBus::new();
        let mut rx = bus.subscribe(None).2;
        let state = Arc::new(AppState {
            node_id: "node-sync-test".to_string(),
            node_name: "Sync Test".to_string(),
            auth: ServerAuth::new("tok"),
            kernel: AgentKernel::new(MioDb::open_in_memory().unwrap()),
            event_bus: bus,
        });
        let backend: Arc<dyn mio_tools::LinuxEnvBackend> = Arc::new(FailingLinuxEnvBackend);
        spawn_linux_env_install_watcher(state, backend, "env-fail-1".to_string());

        let first = tokio::time::timeout(std::time::Duration::from_secs(3), rx.recv())
            .await
            .expect("watcher should emit LINUX_ENV invalidation")
            .unwrap();
        let second = tokio::time::timeout(std::time::Duration::from_secs(3), rx.recv())
            .await
            .expect("watcher should emit WORKENV invalidation")
            .unwrap();
        assert!(matches!(
            first.event,
            ServerEvent::Invalidate { ref scope, ref id, .. }
                if scope == invalidate_scopes::LINUX_ENV && id.as_deref() == Some("env-fail-1")
        ));
        assert!(matches!(
            second.event,
            ServerEvent::Invalidate { ref scope, ref id, .. }
                if scope == invalidate_scopes::WORKENV && id.as_deref() == Some("env-fail-1")
        ));
    }
}
