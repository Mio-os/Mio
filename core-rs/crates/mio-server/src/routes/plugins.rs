//! 插件管理、三档安装围栏、配置与 UI 资产/动作桥路由（1:1 对齐 JVM `OpsAndPluginRoutes.kt`）。

use crate::{bad_request, internal_error, not_found, AppState};
use axum::body::Bytes;
use axum::extract::{Path, Query, State};
use axum::http::header::{
    CONTENT_LENGTH, CONTENT_SECURITY_POLICY, CONTENT_TYPE, X_CONTENT_TYPE_OPTIONS,
};
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, patch, post, put};
use axum::{Json, Router};
use mio_model::{
    invalidate_scopes, ApiError, BoolResponseDto, PluginConfigValueDto, PluginInstallRequestDto,
    PluginStageCleanupDto, PluginToggleDto, PluginUiInvokeRequestDto, PluginUiInvokeResponseDto,
    StringValueDto,
};
use serde::Deserialize;
use serde_json::{Map, Value};
use std::collections::HashSet;
use std::sync::Arc;

pub fn plugin_routes() -> Router<Arc<AppState>> {
    Router::new()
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
}

async fn list_plugins(State(state): State<Arc<AppState>>) -> Response {
    let store = state.kernel.plugins().clone();
    match tokio::task::spawn_blocking(move || store.list_response()).await {
        Ok(resp) => Json(resp).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn plugin_runtime_status(State(state): State<Arc<AppState>>) -> Response {
    let store = state.kernel.plugins().clone();
    match tokio::task::spawn_blocking(move || store.runtime_statuses()).await {
        Ok(statuses) => Json(statuses).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn list_dev_plugins(State(state): State<Arc<AppState>>) -> Response {
    let mut roots = vec![(
        "默认工作区".to_string(),
        state.kernel.workspaces().default_dir().to_path_buf(),
    )];
    for ws in state.kernel.workspaces().list() {
        if !ws.path.trim().is_empty() {
            roots.push((ws.name, std::path::PathBuf::from(ws.path)));
        }
    }
    for env in state.kernel.workenvs().list() {
        if !env.host_path.trim().is_empty() {
            roots.push((env.name, std::path::PathBuf::from(env.host_path)));
        }
    }
    let store = state.kernel.plugins().clone();
    match tokio::task::spawn_blocking(move || store.scan_dev_plugins_in(&roots)).await {
        Ok(list) => Json(list).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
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
    for t in state.kernel.mcp_runtime().snapshot().cached_tools {
        existing.insert(t.name);
    }
    for name in body.existing_tool_names {
        existing.insert(name);
    }
    match tokio::task::spawn_blocking(move || {
        for p in store.list() {
            if let Some(m) = p.manifest {
                for t in m.tools {
                    existing.insert(t.name);
                }
            }
        }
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
            if pid.is_empty() {
                state.kernel.reconcile_plugins();
            } else {
                state.kernel.restart_plugin(&pid);
            }
            state
                .event_bus
                .invalidate(invalidate_scopes::PLUGINS, Some(pid));
            state
                .event_bus
                .invalidate(invalidate_scopes::TOOLS, None);
            state
                .event_bus
                .invalidate(invalidate_scopes::TOOL_CATALOG, None);
            state
                .event_bus
                .invalidate(invalidate_scopes::SKILLS, None);
            state
                .event_bus
                .invalidate(invalidate_scopes::MCP, None);
            state
                .event_bus
                .invalidate(invalidate_scopes::MCP_RUNTIME, None);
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
    let store = state.kernel.plugins().clone();
    let target = id.clone();
    let enabled = body.enabled;
    let ok = match tokio::task::spawn_blocking(move || store.set_enabled(&target, enabled)).await {
        Ok(v) => v,
        Err(e) => return internal_error(e.to_string()),
    };
    if !ok {
        return not_found(format!("Plugin '{id}' not found"));
    }
    if enabled {
        state.kernel.reconcile_plugins();
    } else {
        state.kernel.stop_plugin(&id);
    }
    state
        .event_bus
        .invalidate(invalidate_scopes::PLUGINS, Some(id));
    state
        .event_bus
        .invalidate(invalidate_scopes::TOOLS, None);
    state
        .event_bus
        .invalidate(invalidate_scopes::TOOL_CATALOG, None);
    state
        .event_bus
        .invalidate(invalidate_scopes::SKILLS, None);
    state
        .event_bus
        .invalidate(invalidate_scopes::MCP, None);
    state
        .event_bus
        .invalidate(invalidate_scopes::MCP_RUNTIME, None);
    Json(BoolResponseDto { ok: true }).into_response()
}

async fn toggle_plugin_ui_enabled(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<PluginToggleDto>,
) -> Response {
    let store = state.kernel.plugins().clone();
    let target = id.clone();
    let enabled = body.enabled;
    let ok = match tokio::task::spawn_blocking(move || store.set_ui_enabled(&target, enabled)).await
    {
        Ok(v) => v,
        Err(e) => return internal_error(e.to_string()),
    };
    if !ok {
        return not_found(format!("Plugin '{id}' not found"));
    }
    state
        .event_bus
        .invalidate(invalidate_scopes::PLUGINS, Some(id));
    Json(BoolResponseDto { ok: true }).into_response()
}

async fn uninstall_plugin(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    state.kernel.stop_plugin_for_uninstall(&id);
    let store = state.kernel.plugins().clone();
    let target = id.clone();
    match tokio::task::spawn_blocking(move || store.uninstall(&target)).await {
        Ok(Ok(_)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::PLUGINS, Some(id));
            state
                .event_bus
                .invalidate(invalidate_scopes::TOOLS, None);
            state
                .event_bus
                .invalidate(invalidate_scopes::TOOL_CATALOG, None);
            state
                .event_bus
                .invalidate(invalidate_scopes::SKILLS, None);
            state
                .event_bus
                .invalidate(invalidate_scopes::MCP, None);
            state
                .event_bus
                .invalidate(invalidate_scopes::MCP_RUNTIME, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Ok(Err(e)) => (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new("PLUGIN_ERROR", e)),
        )
            .into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn get_plugin_config(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let store = state.kernel.plugins().clone();
    match tokio::task::spawn_blocking(move || store.config_values(&id)).await {
        Ok(values) => Json(values).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn set_plugin_config(
    State(state): State<Arc<AppState>>,
    Path((id, key)): Path<(String, String)>,
    Json(body): Json<PluginConfigValueDto>,
) -> Response {
    let store = state.kernel.plugins().clone();
    let target = id.clone();
    let val = body.value;
    match tokio::task::spawn_blocking(move || store.set_config_value(&target, &key, val)).await {
        Ok(Ok(())) => {
            state.kernel.restart_plugin(&id);
            state
                .event_bus
                .invalidate(invalidate_scopes::PLUGINS, Some(id));
            state
                .event_bus
                .invalidate(invalidate_scopes::TOOLS, None);
            state
                .event_bus
                .invalidate(invalidate_scopes::TOOL_CATALOG, None);
            state
                .event_bus
                .invalidate(invalidate_scopes::SKILLS, None);
            state
                .event_bus
                .invalidate(invalidate_scopes::MCP, None);
            state
                .event_bus
                .invalidate(invalidate_scopes::MCP_RUNTIME, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Ok(Err(e)) if e.contains("不存在") => not_found(e),
        Ok(Err(e)) if e.contains("非法插件 ID") => bad_request(e),
        Ok(Err(e)) => internal_error(e),
        Err(e) => internal_error(e.to_string()),
    }
}

#[derive(Debug, Deserialize)]
struct PluginAssetQuery {
    #[serde(default)]
    path: String,
}

const PLUGIN_UI_ASSET_CSP_HEADER: &str = "sandbox allow-scripts allow-forms";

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
            .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
            .header(CONTENT_SECURITY_POLICY, PLUGIN_UI_ASSET_CSP_HEADER)
            .header(CONTENT_LENGTH, bytes.len().to_string())
            .body(axum::body::Body::from(bytes))
            .map(IntoResponse::into_response)
            .unwrap_or_else(|e| internal_error(e.to_string())),
        Ok(Err(e)) => {
            if let Some(msg) = e.strip_prefix(mio_kernel::PLUGIN_UI_DISABLED_PREFIX) {
                (
                    StatusCode::FORBIDDEN,
                    Json(ApiError::new("PLUGIN_UI_DISABLED", msg)),
                )
                    .into_response()
            } else {
                not_found(e)
            }
        }
        Err(e) => internal_error(e.to_string()),
    }
}

async fn invoke_plugin_ui_action(
    State(state): State<Arc<AppState>>,
    Path((id, fn_name)): Path<(String, String)>,
    Json(body): Json<PluginUiInvokeRequestDto>,
) -> Response {
    let store = state.kernel.plugins().clone();
    let target_id = id.clone();
    let resolved = match tokio::task::spawn_blocking(move || {
        let plugin = store.list().into_iter().find(|p| {
            p.enabled
                && p.ui_enabled
                && p.manifest
                    .as_ref()
                    .map(|m| m.id == target_id)
                    .unwrap_or(false)
        })?;
        let entry = plugin
            .manifest
            .as_ref()
            .map(|m| m.entry.clone())
            .filter(|e| !e.trim().is_empty())
            .unwrap_or_else(|| "com.mine.mio/main.js".to_string());
        let config = serde_json::to_value(store.config_values(&target_id))
            .unwrap_or(Value::Object(Map::new()));
        Some((plugin.dir_path, entry, config))
    })
    .await
    {
        Ok(Some(v)) => v,
        Ok(None) => {
            return (
                StatusCode::BAD_REQUEST,
                Json(ApiError::new(
                    "PLUGIN_UI_ERROR",
                    format!("Enabled plugin '{id}' not found"),
                )),
            )
                .into_response();
        }
        Err(e) => return internal_error(e.to_string()),
    };
    let (dir_path, entry, config) = resolved;
    match state
        .kernel
        .invoke_plugin_handler(
            std::path::Path::new(&dir_path),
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
