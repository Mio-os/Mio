//! WorkEnv 工作环境全量路由（严格对齐 JVM `WorkEnvRoutes.kt` 其余 19 路由 + `workspace-sources`）。

use crate::{bad_request, internal_error, not_found, AppState};
use axum::extract::{Path, Query, State};
use axum::http::header::{
    CONTENT_DISPOSITION, CONTENT_LENGTH, CONTENT_SECURITY_POLICY, CONTENT_TYPE,
    X_CONTENT_TYPE_OPTIONS,
};
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{get, patch, post};
use axum::{Json, Router};
use mio_model::{
    invalidate_scopes, BoolResponseDto, CreateHostWorkEnvDto, NameDto, StringValueDto,
    WorkEnvCreateEntryDto, WorkEnvExtension, WorkEnvImportDto, WorkEnvKind, WorkEnvWriteTextDto,
    WorkspaceSourcesRequestDto, WORKENV_READ_MAX_BYTES,
};
use serde::Deserialize;
use std::path::PathBuf;
use std::sync::Arc;

pub fn workenv_full_routes() -> Router<Arc<AppState>> {
    Router::new()
        .route("/workenvs", get(list_workenvs).post(create_workenv))
        .route("/workenvs/capabilities", get(workenv_capabilities))
        .route("/workenvs/host", post(create_host_workenv))
        .route("/workenvs/workspace-sources", post(inspect_workspace_sources))
        .route("/workenvs/{id}", get(get_workenv).delete(delete_workenv))
        .route("/workenvs/{id}/name", patch(rename_workenv))
        .route(
            "/workenvs/{id}/extension",
            get(get_workenv_extension).put(put_workenv_extension),
        )
        .route("/workenvs/{id}/resolve-dir", get(resolve_workenv_dir))
        .route("/workenvs/{id}/stats", get(workenv_stats))
        .route(
            "/workenvs/{id}/files",
            get(list_workenv_files).delete(delete_workenv_file),
        )
        .route(
            "/workenvs/{id}/files/text",
            get(read_workenv_file_text).put(write_workenv_file_text),
        )
        .route("/workenvs/{id}/files/raw", get(read_workenv_file_raw))
        .route("/workenvs/{id}/files/entry", post(create_workenv_entry))
        .route("/workenvs/{id}/files/import", post(import_workenv_file))
        .route("/workenvs/{id}/export-zip", get(export_workenv_zip))
}

async fn list_workenvs(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.workenvs().list()).into_response()
}

async fn workenv_capabilities(State(state): State<Arc<AppState>>) -> Response {
    let store = state.kernel.workenvs().clone();
    let linux_env = state.kernel.platform().linux_env.clone();
    let caps = tokio::task::spawn_blocking(move || {
        linux_env
            .as_ref()
            .and_then(|backend| backend.workenv_capability())
            .unwrap_or_else(|| store.capabilities())
    })
    .await
    .unwrap_or_else(|_| state.kernel.workenvs().capabilities());
    Json(caps).into_response()
}

async fn create_workenv(
    State(state): State<Arc<AppState>>,
    Json(body): Json<NameDto>,
) -> Response {
    let has_linux_env = state.kernel.platform().linux_env.is_some();
    let default_kind = if has_linux_env {
        WorkEnvKind::AndroidProot
    } else {
        WorkEnvKind::HostSandbox
    };
    let store = state.kernel.workenvs().clone();
    let name = body.name;
    match tokio::task::spawn_blocking(move || store.create_with_kind(&name, default_kind)).await {
        Ok(Ok(env)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::WORKENV, Some(env.id.clone()));
            if has_linux_env {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::LINUX_ENV, Some(env.id.clone()));
            }
            (StatusCode::CREATED, Json(env)).into_response()
        }
        Ok(Err(e)) => bad_request(e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn create_host_workenv(
    State(state): State<Arc<AppState>>,
    Json(body): Json<CreateHostWorkEnvDto>,
) -> Response {
    let store = state.kernel.workenvs().clone();
    match tokio::task::spawn_blocking(move || {
        store.create_host(&body.name, &body.host_path, body.direct_access)
    })
    .await
    {
        Ok(Ok(env)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::WORKENV, Some(env.id.clone()));
            (StatusCode::CREATED, Json(env)).into_response()
        }
        Ok(Err(e)) => bad_request(e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn get_workenv(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    match state.kernel.workenvs().get(&id) {
        Some(env) => Json(env).into_response(),
        None => not_found(format!("WorkEnv '{id}' not found")),
    }
}

async fn rename_workenv(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<NameDto>,
) -> Response {
    if body.name.trim().is_empty() {
        return bad_request("工作环境名称不能为空");
    }
    let store = state.kernel.workenvs().clone();
    let target = id.clone();
    let name = body.name;
    match tokio::task::spawn_blocking(move || store.rename(&target, &name)).await {
        Ok(Ok(ok)) => {
            if ok {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::WORKENV, Some(id));
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Ok(Err(e)) => internal_error(e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn delete_workenv(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    let store = state.kernel.workenvs().clone();
    let target = id.clone();
    match tokio::task::spawn_blocking(move || store.delete(&target)).await {
        Ok(Ok(ok)) => {
            if ok {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::WORKENV, Some(id.clone()));
                state
                    .event_bus
                    .invalidate(invalidate_scopes::LINUX_ENV, Some(id));
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Ok(Err(e)) => internal_error(e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn get_workenv_extension(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state.kernel.workenvs().extension(&id) {
        Some(ext) => Json(ext).into_response(),
        None => not_found(format!("WorkEnv '{id}' not found")),
    }
}

async fn put_workenv_extension(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(ext): Json<WorkEnvExtension>,
) -> Response {
    let store = state.kernel.workenvs().clone();
    let target = id.clone();
    match tokio::task::spawn_blocking(move || store.set_extension(&target, ext)).await {
        Ok(Ok(true)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::WORKENV, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Ok(Ok(false)) => not_found(format!("WorkEnv '{id}' not found")),
        Ok(Err(e)) => internal_error(e),
        Err(e) => internal_error(e.to_string()),
    }
}

#[derive(Debug, Deserialize)]
struct RelPathQuery {
    #[serde(default)]
    path: String,
    #[serde(rename = "maxBytes")]
    max_bytes: Option<usize>,
}

async fn resolve_workenv_dir(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Query(q): Query<RelPathQuery>,
) -> Response {
    let store = state.kernel.workenvs().clone();
    let path = q.path;
    let resolved = tokio::task::spawn_blocking(move || store.resolve_work_directory(&id, &path))
        .await
        .ok()
        .flatten();
    match resolved {
        Some(dir) => Json(StringValueDto::some(dir.replace('\\', "/"))).into_response(),
        None => Json(StringValueDto::none()).into_response(),
    }
}

async fn workenv_stats(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    let store = state.kernel.workenvs().clone();
    let stats = tokio::task::spawn_blocking(move || store.stats(&id))
        .await
        .unwrap_or_default();
    Json(stats).into_response()
}

async fn list_workenv_files(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Query(q): Query<RelPathQuery>,
) -> Response {
    let store = state.kernel.workenvs().clone();
    let path_disp = q.path.clone();
    let path = q.path;
    let list = tokio::task::spawn_blocking(move || store.list_files(&id, &path))
        .await
        .ok()
        .flatten();
    match list {
        Some(list) => Json(list).into_response(),
        None => not_found(format!("Directory not found: {path_disp}")),
    }
}

async fn read_workenv_file_text(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Query(q): Query<RelPathQuery>,
) -> Response {
    let cap = q
        .max_bytes
        .filter(|&v| v > 0)
        .unwrap_or(WORKENV_READ_MAX_BYTES)
        .min(WORKENV_READ_MAX_BYTES);
    let store = state.kernel.workenvs().clone();
    let path_disp = q.path.clone();
    let path = q.path;
    let text = tokio::task::spawn_blocking(move || store.read_text(&id, &path, cap))
        .await
        .ok()
        .flatten();
    match text {
        Some(text) => Json(text).into_response(),
        None => not_found(format!("File not found: {path_disp}")),
    }
}

async fn read_workenv_file_raw(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Query(q): Query<RelPathQuery>,
) -> Response {
    if q.path.trim().is_empty() {
        return bad_request("Missing query param 'path'");
    }
    let store = state.kernel.workenvs().clone();
    let path_disp = q.path.clone();
    let rel = q.path;
    let Some(file) = tokio::task::spawn_blocking(move || store.resolve_file(&id, &rel))
        .await
        .ok()
        .flatten()
    else {
        return not_found(format!("File not found: {path_disp}"));
    };
    let Ok(meta) = tokio::fs::metadata(&file).await else {
        return not_found(format!("File not found: {path_disp}"));
    };
    let total_len = meta.len();
    let raw_mime = crate::routes::files::guess_mime(&file);
    let (served_mime, force_attachment) =
        crate::routes::files::resolve_safe_raw_file_headers(raw_mime);
    match crate::routes::files::stream_file_range(file, 0, total_len).await {
        Ok(body) => {
            let mut builder = axum::response::Response::builder()
                .status(StatusCode::OK)
                .header(CONTENT_TYPE, served_mime)
                .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
                .header(
                    CONTENT_SECURITY_POLICY,
                    crate::routes::files::FILE_RAW_CSP_HEADER,
                )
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

async fn write_workenv_file_text(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<WorkEnvWriteTextDto>,
) -> Response {
    let store = state.kernel.workenvs().clone();
    let id_c = id.clone();
    let ok = tokio::task::spawn_blocking(move || {
        store.write_text_with_encoding(&id_c, &body.rel_path, &body.content, &body.encoding_name)
    })
    .await
    .unwrap_or(false);
    if ok {
        state
            .event_bus
            .invalidate(invalidate_scopes::WORKENV, Some(id));
    }
    Json(BoolResponseDto { ok }).into_response()
}

async fn create_workenv_entry(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<WorkEnvCreateEntryDto>,
) -> Response {
    let clean_dir = match mio_tools::validate_workenv_rel_dir(&body.rel_dir) {
        Ok(dir) => dir,
        Err(msg) => return bad_request(msg),
    };
    let clean_name = match mio_tools::validate_workenv_entry_name(&body.name, body.is_directory) {
        Ok(name) => name.to_string(),
        Err(msg) => return bad_request(msg),
    };
    let store = state.kernel.workenvs().clone();
    let id_c = id.clone();
    let is_dir = body.is_directory;
    let ok = tokio::task::spawn_blocking(move || {
        store.create_entry(&id_c, &clean_dir, &clean_name, is_dir)
    })
    .await
    .unwrap_or(false);
    if ok {
        state
            .event_bus
            .invalidate(invalidate_scopes::WORKENV, Some(id));
    }
    Json(BoolResponseDto { ok }).into_response()
}

const MAX_WORKENV_IMPORT_BYTES: usize = 20 * 1024 * 1024;

async fn import_workenv_file(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<WorkEnvImportDto>,
) -> Response {
    let bytes = match super::decode_base64_bounded(
        body.base64,
        MAX_WORKENV_IMPORT_BYTES,
        "Invalid base64 payload",
    )
    .await
    {
        Ok(b) => b,
        Err((StatusCode::BAD_REQUEST, msg)) => return bad_request(msg),
        Err((_, msg)) => return internal_error(msg),
    };
    let store = state.kernel.workenvs().clone();
    let id_c = id.clone();
    let saved = tokio::task::spawn_blocking(move || {
        store.import_file(&id_c, &body.rel_dir, &body.name, &bytes)
    })
    .await
    .ok()
    .flatten();
    if saved.is_some() {
        state
            .event_bus
            .invalidate(invalidate_scopes::WORKENV, Some(id));
    }
    Json(StringValueDto { value: saved }).into_response()
}

async fn delete_workenv_file(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Query(q): Query<RelPathQuery>,
) -> Response {
    let store = state.kernel.workenvs().clone();
    let id_c = id.clone();
    let rel = q.path;
    let ok = tokio::task::spawn_blocking(move || store.delete_file(&id_c, &rel))
        .await
        .unwrap_or(false);
    if ok {
        state
            .event_bus
            .invalidate(invalidate_scopes::WORKENV, Some(id));
    }
    Json(BoolResponseDto { ok }).into_response()
}

async fn export_workenv_zip(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let store = state.kernel.workenvs().clone();
    let ws_store = state.kernel.workspaces().clone();
    let id_clone = id.clone();
    let bytes = tokio::task::spawn_blocking(move || {
        store.export_zip(&id_clone).or_else(|| {
            let ws = ws_store.get(&id_clone)?;
            mio_tools::export_workspace_zip(std::path::Path::new(&ws.path)).ok()
        })
    })
    .await
    .ok()
    .flatten();
    match bytes {
        Some(zip) => axum::response::Response::builder()
            .status(StatusCode::OK)
            .header(CONTENT_TYPE, "application/zip")
            .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
            .header(CONTENT_DISPOSITION, "attachment")
            .body(axum::body::Body::from(zip))
            .map(IntoResponse::into_response)
            .unwrap_or_else(|e| internal_error(e.to_string())),
        None => not_found(format!("Export unavailable for WorkEnv '{id}'")),
    }
}

async fn inspect_workspace_sources(
    State(state): State<Arc<AppState>>,
    Json(body): Json<WorkspaceSourcesRequestDto>,
) -> Response {
    let ws_id = body
        .config
        .get("workspaceId")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .unwrap_or("");
    let we_id = body
        .config
        .get("workenvId")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .unwrap_or("");
    let cfg_cwd = body
        .config
        .get("workspaceCwd")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .unwrap_or("");
    let root: Option<PathBuf> = if !ws_id.is_empty() {
        state
            .kernel
            .workspaces()
            .get(ws_id)
            .and_then(|w| mio_kernel::parse_safe_local_file_path(&w.path))
            .or_else(|| state.kernel.workenvs().root_dir(ws_id))
    } else if !we_id.is_empty() {
        state.kernel.workenvs().root_dir(we_id)
    } else if !cfg_cwd.is_empty() {
        mio_kernel::parse_safe_local_file_path(cfg_cwd)
    } else if !body.session_id.trim().is_empty() {
        let env = state.kernel.permission_env(&body.session_id).await;
        mio_kernel::parse_safe_local_file_path(&env.workspace_path)
    } else {
        Some(state.kernel.workspaces().default_dir().to_path_buf())
    };
    let res = match root {
        Some(r) => {
            let store = state.kernel.workenvs().clone();
            tokio::task::spawn_blocking(move || store.inspect_workspace_sources(&r))
                .await
                .unwrap_or(mio_model::WorkspaceSourcesResponseDto {
                    available: false,
                    instructions: Vec::new(),
                    skills: Vec::new(),
                    notices: Vec::new(),
                })
        }
        None => mio_model::WorkspaceSourcesResponseDto {
            available: false,
            instructions: Vec::new(),
            skills: Vec::new(),
            notices: Vec::new(),
        },
    };
    Json(res).into_response()
}
