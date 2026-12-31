//! MCP 服务器配置 CRUD 路由（由 `workspace_assets.rs` 聚合挂载）。

use crate::{bad_request, internal_error, not_found, AppState};
use axum::extract::{Path, State};
use axum::response::{IntoResponse, Response};
use axum::routing::get;
use axum::{Json, Router};
use mio_model::{invalidate_scopes, BoolResponseDto, McpServer};
use std::sync::Arc;

pub(crate) fn mcp_server_routes() -> Router<Arc<AppState>> {
    Router::new()
        .route("/mcp-servers", get(list_mcp_servers))
        .route(
            "/mcp-servers/{id}",
            get(get_mcp_server)
                .put(put_mcp_server)
                .delete(delete_mcp_server),
        )
}

async fn list_mcp_servers(State(state): State<Arc<AppState>>) -> Response {
    let mut list = match state
        .kernel
        .db()
        .run_blocking(|db| db.list_mcp_servers())
        .await
    {
        Ok(list) => list,
        Err(e) => return internal_error(e.to_string()),
    };
    let plugins = state.kernel.plugins().clone();
    let plugin_servers =
        match tokio::task::spawn_blocking(move || plugins.enabled_plugin_mcp_servers()).await {
            Ok(s) => s,
            Err(e) => return internal_error(e.to_string()),
        };
    let mut seen: std::collections::HashSet<String> = list.iter().map(|s| s.id.clone()).collect();
    for ps in plugin_servers {
        if seen.insert(ps.id.clone()) {
            list.push(ps);
        }
    }
    Json(list).into_response()
}

async fn get_mcp_server(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let key = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.get_mcp_server(&key))
        .await
    {
        Ok(Some(item)) => Json(item).into_response(),
        Ok(None) => {
            let plugins = state.kernel.plugins().clone();
            let lookup_id = id.clone();
            match tokio::task::spawn_blocking(move || {
                plugins
                    .enabled_plugin_mcp_servers()
                    .into_iter()
                    .find(|s| s.id == lookup_id)
            })
            .await
            {
                Ok(Some(plugin_srv)) => Json(plugin_srv).into_response(),
                Ok(None) => not_found(format!("MCP server '{id}' not found")),
                Err(e) => internal_error(e.to_string()),
            }
        }
        Err(e) => internal_error(e.to_string()),
    }
}

async fn put_mcp_server(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(mut server): Json<McpServer>,
) -> Response {
    let trimmed_name = server.name.trim();
    if trimmed_name.is_empty() {
        return bad_request("请填写 MCP 服务名称");
    }
    server.name = trimmed_name.to_string();
    match server.transport {
        mio_model::McpTransport::Http | mio_model::McpTransport::Sse => {
            match mio_kernel::validate_http_url(&server.url, "MCP 服务 URL") {
                Ok(u) => server.url = u,
                Err(msg) => return bad_request(msg),
            }
            if !server.headers_json.trim().is_empty() {
                match serde_json::from_str::<serde_json::Value>(server.headers_json.trim()) {
                    Ok(serde_json::Value::Object(_)) => {}
                    _ => return bad_request("自定义请求头必须是合法 JSON 对象"),
                }
            }
        }
        mio_model::McpTransport::Stdio => {
            let cmd = server.command.trim();
            if cmd.is_empty() {
                return bad_request("请填写 STDIO 启动命令");
            }
            server.command = cmd.to_string();
        }
    }
    server.id = id.clone();
    let to_save = server.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.upsert_mcp_server(&to_save))
        .await
    {
        Ok(()) => {
            state.kernel.mcp_runtime().invalidate(&id);
            state
                .event_bus
                .invalidate(invalidate_scopes::MCP, Some(id.clone()));
            state
                .event_bus
                .invalidate(invalidate_scopes::MCP_RUNTIME, Some(id));
            state
                .event_bus
                .invalidate(invalidate_scopes::TOOL_CATALOG, None);
            state
                .event_bus
                .invalidate(invalidate_scopes::SKILLS, None);
            Json(server).into_response()
        }
        Err(e) => internal_error(e.to_string()),
    }
}

async fn delete_mcp_server(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let key = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.delete_mcp_server(&key))
        .await
    {
        Ok(()) => {
            state.kernel.mcp_runtime().invalidate(&id);
            state.kernel.mcp_runtime().clear_oauth(&id);
            state
                .event_bus
                .invalidate(invalidate_scopes::MCP, Some(id.clone()));
            state
                .event_bus
                .invalidate(invalidate_scopes::MCP_RUNTIME, Some(id));
            state
                .event_bus
                .invalidate(invalidate_scopes::TOOL_CATALOG, None);
            state
                .event_bus
                .invalidate(invalidate_scopes::SKILLS, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e.to_string()),
    }
}
