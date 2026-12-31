//! Linux 容器统一路由（`/api/v1/containers*`）：
//! 收口容器 CRUD、能力、文件管理、ZIP 导出与 PRoot 运行态生命周期（安装/重装/卸载/镜像/路径/清除失败）。

use crate::{bad_request, internal_error, not_found, not_implemented, AppState};
use axum::body::Bytes;
use axum::extract::{Path, Query, State};
use axum::http::header::{
    CONTENT_DISPOSITION, CONTENT_LENGTH, CONTENT_SECURITY_POLICY, CONTENT_TYPE,
    X_CONTENT_TYPE_OPTIONS,
};
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, patch, post};
use axum::{Json, Router};
use mio_model::{
    capabilities, invalidate_scopes, BoolResponseDto, ContainerActionRequestDto,
    ContainerActionResponseDto, ContainerCreateEntryDto, ContainerExtension, ContainerImportDto,
    ContainerWriteTextDto, NameDto, StringValueDto, CONTAINER_READ_MAX_BYTES,
};
use serde::Deserialize;
use std::sync::Arc;

pub fn container_routes() -> Router<Arc<AppState>> {
    Router::new()
        .route("/containers", get(list_containers).post(create_container))
        .route("/containers/capabilities", get(container_capabilities))
        .route("/containers/runtime", get(get_container_runtime_snapshot))
        .route("/containers/{id}", get(get_container).delete(delete_container))
        .route("/containers/{id}/name", patch(rename_container))
        .route(
            "/containers/{id}/extension",
            get(get_container_extension).put(put_container_extension),
        )
        .route("/containers/{id}/resolve-dir", get(resolve_container_dir))
        .route("/containers/{id}/stats", get(container_stats))
        .route(
            "/containers/{id}/files",
            get(list_container_files).delete(delete_container_file),
        )
        .route(
            "/containers/{id}/files/text",
            get(read_container_file_text).put(write_container_file_text),
        )
        .route("/containers/{id}/files/raw", get(read_container_file_raw))
        .route("/containers/{id}/files/entry", post(create_container_entry))
        .route("/containers/{id}/files/import", post(import_container_file))
        .route("/containers/{id}/export-zip", get(export_container_zip))
        // PRoot Linux 容器运行态生命周期
        .route("/containers/{id}/install", post(install_container))
        .route("/containers/{id}/start-install", post(start_install_container))
        .route("/containers/{id}/reinstall", post(reinstall_container))
        .route("/containers/{id}/rootfs", delete(uninstall_container_rootfs))
        .route("/containers/{id}/image", get(get_container_image))
        .route("/containers/{id}/path", get(get_container_path))
        .route("/containers/{id}/failure", delete(clear_container_failure))
}

fn parse_optional_json<T: serde::de::DeserializeOwned + Default>(
    bytes: &Bytes,
) -> Result<T, String> {
    if bytes.iter().all(|b| b.is_ascii_whitespace()) {
        return Ok(T::default());
    }
    serde_json::from_slice(bytes).map_err(|e| format!("Invalid JSON body: {e}"))
}

// ── 容器元数据 CRUD 与能力 ────────────────────────────────────────────────────

async fn list_containers(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.containers().list()).into_response()
}

async fn container_capabilities(State(state): State<Arc<AppState>>) -> Response {
    let store = state.kernel.containers().clone();
    let backend = state.kernel.platform().linux_container.clone();
    let caps = tokio::task::spawn_blocking(move || {
        backend
            .as_ref()
            .and_then(|b| b.container_capability())
            .unwrap_or_else(|| store.capabilities())
    })
    .await
    .unwrap_or_else(|_| state.kernel.containers().capabilities());
    Json(caps).into_response()
}

async fn create_container(
    State(state): State<Arc<AppState>>,
    Json(body): Json<NameDto>,
) -> Response {
    if state.kernel.platform().linux_container.is_none() {
        return not_implemented(capabilities::LINUX_CONTAINER);
    }
    let store = state.kernel.containers().clone();
    let name = body.name;
    match tokio::task::spawn_blocking(move || store.create(&name)).await {
        Ok(Ok(container)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::CONTAINERS, Some(container.id.clone()));
            (StatusCode::CREATED, Json(container)).into_response()
        }
        Ok(Err(e)) => bad_request(e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn get_container(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    match state.kernel.containers().get(&id) {
        Some(container) => Json(container).into_response(),
        None => not_found(format!("Container '{id}' not found")),
    }
}

async fn rename_container(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<NameDto>,
) -> Response {
    if body.name.trim().is_empty() {
        return bad_request("容器名称不能为空");
    }
    let store = state.kernel.containers().clone();
    let target = id.clone();
    let name = body.name;
    match tokio::task::spawn_blocking(move || store.rename(&target, &name)).await {
        Ok(Ok(ok)) => {
            if ok {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::CONTAINERS, Some(id));
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Ok(Err(e)) => internal_error(e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn delete_container(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    let store = state.kernel.containers().clone();
    let target = id.clone();
    match tokio::task::spawn_blocking(move || store.delete(&target)).await {
        Ok(Ok(ok)) => {
            if ok {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::CONTAINERS, Some(id));
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Ok(Err(e)) => internal_error(e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn get_container_extension(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state.kernel.containers().extension(&id) {
        Some(ext) => Json(ext).into_response(),
        None => not_found(format!("Container '{id}' not found")),
    }
}

async fn put_container_extension(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(ext): Json<ContainerExtension>,
) -> Response {
    let store = state.kernel.containers().clone();
    let target = id.clone();
    match tokio::task::spawn_blocking(move || store.set_extension(&target, ext)).await {
        Ok(Ok(true)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::CONTAINERS, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Ok(Ok(false)) => not_found(format!("Container '{id}' not found")),
        Ok(Err(e)) => internal_error(e),
        Err(e) => internal_error(e.to_string()),
    }
}

// ── 容器文件视图与导出 ────────────────────────────────────────────────────────

#[derive(Debug, Deserialize)]
struct RelPathQuery {
    #[serde(default)]
    path: String,
    #[serde(rename = "maxBytes")]
    max_bytes: Option<usize>,
}

async fn resolve_container_dir(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Query(q): Query<RelPathQuery>,
) -> Response {
    let store = state.kernel.containers().clone();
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

async fn container_stats(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    let store = state.kernel.containers().clone();
    let stats = tokio::task::spawn_blocking(move || store.stats(&id))
        .await
        .unwrap_or_default();
    Json(stats).into_response()
}

async fn list_container_files(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Query(q): Query<RelPathQuery>,
) -> Response {
    let store = state.kernel.containers().clone();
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

async fn read_container_file_text(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Query(q): Query<RelPathQuery>,
) -> Response {
    let cap = q
        .max_bytes
        .filter(|&v| v > 0)
        .unwrap_or(CONTAINER_READ_MAX_BYTES)
        .min(CONTAINER_READ_MAX_BYTES);
    let store = state.kernel.containers().clone();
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

async fn read_container_file_raw(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Query(q): Query<RelPathQuery>,
) -> Response {
    if q.path.trim().is_empty() {
        return bad_request("Missing query param 'path'");
    }
    let store = state.kernel.containers().clone();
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

async fn write_container_file_text(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<ContainerWriteTextDto>,
) -> Response {
    let store = state.kernel.containers().clone();
    let id_c = id.clone();
    let ok = tokio::task::spawn_blocking(move || {
        store.write_text_with_encoding(&id_c, &body.rel_path, &body.content, &body.encoding_name)
    })
    .await
    .unwrap_or(false);
    if ok {
        state
            .event_bus
            .invalidate(invalidate_scopes::CONTAINERS, Some(id));
    }
    Json(BoolResponseDto { ok }).into_response()
}

async fn create_container_entry(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<ContainerCreateEntryDto>,
) -> Response {
    let clean_dir = match mio_tools::validate_container_rel_dir(&body.rel_dir) {
        Ok(dir) => dir,
        Err(msg) => return bad_request(msg),
    };
    let clean_name = match mio_tools::validate_container_entry_name(&body.name, body.is_directory) {
        Ok(name) => name.to_string(),
        Err(msg) => return bad_request(msg),
    };
    let store = state.kernel.containers().clone();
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
            .invalidate(invalidate_scopes::CONTAINERS, Some(id));
    }
    Json(BoolResponseDto { ok }).into_response()
}

const MAX_CONTAINER_IMPORT_BYTES: usize = 20 * 1024 * 1024;

async fn import_container_file(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<ContainerImportDto>,
) -> Response {
    let bytes = match super::decode_base64_bounded(
        body.base64,
        MAX_CONTAINER_IMPORT_BYTES,
        "Invalid base64 payload",
    )
    .await
    {
        Ok(b) => b,
        Err((StatusCode::BAD_REQUEST, msg)) => return bad_request(msg),
        Err((_, msg)) => return internal_error(msg),
    };
    let store = state.kernel.containers().clone();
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
            .invalidate(invalidate_scopes::CONTAINERS, Some(id));
    }
    Json(StringValueDto { value: saved }).into_response()
}

async fn delete_container_file(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Query(q): Query<RelPathQuery>,
) -> Response {
    let store = state.kernel.containers().clone();
    let id_c = id.clone();
    let rel = q.path;
    let ok = tokio::task::spawn_blocking(move || store.delete_file(&id_c, &rel))
        .await
        .unwrap_or(false);
    if ok {
        state
            .event_bus
            .invalidate(invalidate_scopes::CONTAINERS, Some(id));
    }
    Json(BoolResponseDto { ok }).into_response()
}

async fn export_container_zip(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let store = state.kernel.containers().clone();
    let id_clone = id.clone();
    let bytes = tokio::task::spawn_blocking(move || store.export_zip(&id_clone))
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
        None => not_found(format!("Export unavailable for Container '{id}'")),
    }
}

// ── PRoot Linux 容器运行态管理（Android 注入真实插头；非容器节点返回 501）───────

async fn get_container_runtime_snapshot(State(state): State<Arc<AppState>>) -> Response {
    let Some(backend) = state.kernel.platform().linux_container.as_ref() else {
        return not_implemented(capabilities::LINUX_CONTAINER);
    };
    let ids: Vec<String> = state
        .kernel
        .containers()
        .list()
        .into_iter()
        .map(|c| c.id)
        .collect();
    match backend.snapshot(&ids).await {
        Ok(snap) => Json(snap).into_response(),
        Err(e) => internal_error(e),
    }
}

async fn install_container(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    body: Bytes,
) -> Response {
    let Some(backend) = state.kernel.platform().linux_container.as_ref() else {
        return not_implemented(capabilities::LINUX_CONTAINER);
    };
    let req: ContainerActionRequestDto = match parse_optional_json(&body) {
        Ok(v) => v,
        Err(e) => return bad_request(e),
    };
    match backend.install(&id, &req.url).await {
        Ok(err) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::CONTAINERS, Some(id));
            Json(ContainerActionResponseDto {
                error: err,
                ..Default::default()
            })
            .into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn start_install_container(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    body: Bytes,
) -> Response {
    let Some(backend) = state.kernel.platform().linux_container.clone() else {
        return not_implemented(capabilities::LINUX_CONTAINER);
    };
    let req: ContainerActionRequestDto = match parse_optional_json(&body) {
        Ok(v) => v,
        Err(e) => return bad_request(e),
    };
    match backend.start_install(&id, &req.url).await {
        Ok(accepted) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::CONTAINERS, Some(id.clone()));
            if accepted {
                spawn_container_install_watcher(state.clone(), backend, id);
            }
            Json(ContainerActionResponseDto {
                accepted,
                ..Default::default()
            })
            .into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn reinstall_container(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    body: Bytes,
) -> Response {
    let Some(backend) = state.kernel.platform().linux_container.as_ref() else {
        return not_implemented(capabilities::LINUX_CONTAINER);
    };
    let req: ContainerActionRequestDto = match parse_optional_json(&body) {
        Ok(v) => v,
        Err(e) => return bad_request(e),
    };
    match backend.reinstall(&id, &req.url).await {
        Ok(err) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::CONTAINERS, Some(id));
            Json(ContainerActionResponseDto {
                error: err,
                ..Default::default()
            })
            .into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn uninstall_container_rootfs(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let Some(backend) = state.kernel.platform().linux_container.as_ref() else {
        return not_implemented(capabilities::LINUX_CONTAINER);
    };
    match backend.uninstall(&id).await {
        Ok(err) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::CONTAINERS, Some(id));
            Json(ContainerActionResponseDto {
                error: err,
                ..Default::default()
            })
            .into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn get_container_image(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let Some(backend) = state.kernel.platform().linux_container.as_ref() else {
        return not_implemented(capabilities::LINUX_CONTAINER);
    };
    match backend.image_info(&id).await {
        Ok(image_info) => Json(ContainerActionResponseDto {
            image_info,
            ..Default::default()
        })
        .into_response(),
        Err(e) => internal_error(e),
    }
}

async fn get_container_path(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let Some(backend) = state.kernel.platform().linux_container.as_ref() else {
        return not_implemented(capabilities::LINUX_CONTAINER);
    };
    match backend.container_path(&id).await {
        Ok(path) => Json(ContainerActionResponseDto {
            path,
            ..Default::default()
        })
        .into_response(),
        Err(e) => internal_error(e),
    }
}

async fn clear_container_failure(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let Some(backend) = state.kernel.platform().linux_container.as_ref() else {
        return not_implemented(capabilities::LINUX_CONTAINER);
    };
    match backend.clear_install_failure(&id).await {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::CONTAINERS, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e),
    }
}

/// 异步安装容器期间轮询宿主机状态机，每当进度或终态变化时推送 `invalidate(containers)`，
/// 最长看护 10 分钟或终态自动退出。
fn spawn_container_install_watcher(
    state: Arc<AppState>,
    backend: Arc<dyn mio_tools::LinuxContainerBackend>,
    container_id: String,
) {
    tokio::spawn(async move {
        let ids = vec![container_id.clone()];
        let mut last_sig = String::new();
        let mut seen_in_progress = false;
        for tick in 0..1_200u32 {
            tokio::time::sleep(std::time::Duration::from_millis(500)).await;
            let snap = match backend.snapshot(&ids).await {
                Ok(s) => s,
                Err(err) => {
                    tracing::warn!(
                        container_id = %container_id,
                        error = %err,
                        "Linux 容器安装看护轮询失败，发送最终失效通知后退出"
                    );
                    state
                        .event_bus
                        .invalidate(invalidate_scopes::CONTAINERS, Some(container_id.clone()));
                    break;
                }
            };
            let st_val = snap.statuses.get(&container_id);
            let fail_val = snap.install_failures.get(&container_id);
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
                    .invalidate(invalidate_scopes::CONTAINERS, Some(container_id.clone()));
            }
            if !in_progress
                && (seen_in_progress || fail_val.is_some() || st_type == "installed" || tick >= 6)
            {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::CONTAINERS, Some(container_id.clone()));
                break;
            }
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::auth::ServerAuth;
    use crate::event_bus::ServerEventBus;
    use async_trait::async_trait;
    use mio_db::MioDb;
    use mio_kernel::AgentKernel;
    use mio_model::{ContainerRuntimeSnapshotDto, ServerEvent};

    struct FailingContainerBackend;

    #[async_trait]
    impl mio_tools::LinuxContainerBackend for FailingContainerBackend {
        async fn snapshot(
            &self,
            _container_ids: &[String],
        ) -> Result<ContainerRuntimeSnapshotDto, String> {
            Err("simulated bridge failure".to_string())
        }
        async fn install(&self, _id: &str, _url: &str) -> Result<Option<String>, String> {
            Err("unsupported".to_string())
        }
        async fn start_install(&self, _id: &str, _url: &str) -> Result<bool, String> {
            Err("unsupported".to_string())
        }
        async fn reinstall(&self, _id: &str, _url: &str) -> Result<Option<String>, String> {
            Err("unsupported".to_string())
        }
        async fn uninstall(&self, _id: &str) -> Result<Option<String>, String> {
            Err("unsupported".to_string())
        }
        async fn image_info(&self, _id: &str) -> Result<Option<serde_json::Value>, String> {
            Err("unsupported".to_string())
        }
        async fn container_path(&self, _id: &str) -> Result<String, String> {
            Err("unsupported".to_string())
        }
        async fn clear_install_failure(&self, _id: &str) -> Result<(), String> {
            Err("unsupported".to_string())
        }
    }

    #[tokio::test]
    async fn container_install_watcher_emits_final_invalidation_on_snapshot_error() {
        let bus = ServerEventBus::new();
        let mut rx = bus.subscribe(None).2;
        let state = Arc::new(AppState {
            node_id: "node-ctr-test".to_string(),
            node_name: "Container Test".to_string(),
            auth: ServerAuth::new("tok"),
            kernel: AgentKernel::new(MioDb::open_in_memory().unwrap()),
            event_bus: bus,
        });
        let backend: Arc<dyn mio_tools::LinuxContainerBackend> = Arc::new(FailingContainerBackend);
        spawn_container_install_watcher(state, backend, "ctr-fail-1".to_string());

        let first = tokio::time::timeout(std::time::Duration::from_secs(3), rx.recv())
            .await
            .expect("watcher should emit CONTAINERS invalidation")
            .unwrap();
        assert!(matches!(
            first.event,
            ServerEvent::Invalidate { ref scope, ref id, .. }
                if scope == invalidate_scopes::CONTAINERS && id.as_deref() == Some("ctr-fail-1")
        ));
    }
}
