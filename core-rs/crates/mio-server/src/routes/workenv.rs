use crate::{internal_error, not_found, AppState};
use axum::extract::{Path, Query, State};
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, patch, put};
use axum::{Json, Router};
use mio_model::{
    invalidate_scopes, BoolResponseDto, CreateWorkspaceDto, McpServer, NameDto, SkillListDto,
    SkillTextWriteDto, StringValueDto,
};
use serde::Deserialize;
use std::sync::Arc;

pub fn workenv_routes() -> Router<Arc<AppState>> {
    Router::new()
        // MCP Servers
        .route("/mcp-servers", get(list_mcp_servers))
        .route(
            "/mcp-servers/{id}",
            get(get_mcp_server)
                .put(put_mcp_server)
                .delete(delete_mcp_server),
        )
        // Skills
        .route("/skills", get(list_skills).post(create_skill))
        .route("/skills/{name}", delete(delete_skill))
        .route(
            "/skills/{name}/text",
            get(read_skill_text).put(write_skill_text),
        )
        // Workspaces
        .route("/workspaces", get(list_workspaces).post(create_workspace))
        .route(
            "/workspaces/{id}",
            get(get_workspace).delete(delete_workspace),
        )
        .route("/workspaces/{id}/name", patch(rename_workspace))
        .route("/workspaces/{id}/avatar", patch(update_workspace_avatar))
        .route("/workspaces/{id}/export-zip", get(export_workspace_zip))
        // Keep put import used cleanly
        .route("/_workenv_noop", put(|| async { StatusCode::NOT_FOUND }))
}

// ── MCP Servers ───────────────────────────────────────────────────────────────

async fn list_mcp_servers(State(state): State<Arc<AppState>>) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(|db| db.list_mcp_servers())
        .await
    {
        Ok(list) => Json(list).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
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
        Ok(None) => not_found(format!("MCP server '{id}' not found")),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn put_mcp_server(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(mut server): Json<McpServer>,
) -> Response {
    server.id = id.clone();
    let to_save = server.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.upsert_mcp_server(&to_save))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MCP, Some(id));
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
            state
                .event_bus
                .invalidate(invalidate_scopes::MCP, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e.to_string()),
    }
}

// ── Skills ────────────────────────────────────────────────────────────────────

async fn list_skills(State(state): State<Arc<AppState>>) -> Response {
    let summaries = state.kernel.skills().list();
    Json(SkillListDto {
        summaries,
        error_message: None,
    })
    .into_response()
}

async fn create_skill(
    State(state): State<Arc<AppState>>,
    Json(body): Json<NameDto>,
) -> Response {
    match state.kernel.skills().create(&body.name) {
        Ok(ok) => {
            if ok {
                state.event_bus.invalidate(invalidate_scopes::SKILLS, None);
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Err(e) => (StatusCode::BAD_REQUEST, e).into_response(),
    }
}

async fn delete_skill(
    State(state): State<Arc<AppState>>,
    Path(name): Path<String>,
) -> Response {
    match state.kernel.skills().delete(&name) {
        Ok(ok) => {
            if ok {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::SKILLS, Some(name));
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Err(e) => (StatusCode::BAD_REQUEST, e).into_response(),
    }
}

#[derive(Debug, Deserialize)]
struct PathQuery {
    #[serde(default)]
    path: String,
}

async fn read_skill_text(
    State(state): State<Arc<AppState>>,
    Path(name): Path<String>,
    Query(q): Query<PathQuery>,
) -> Response {
    match state.kernel.skills().read_text(&name, &q.path) {
        Some(text) => Json(StringValueDto { value: text }).into_response(),
        None => not_found(format!("Skill file '{name}/{}' not found", q.path)),
    }
}

async fn write_skill_text(
    State(state): State<Arc<AppState>>,
    Path(name): Path<String>,
    Json(body): Json<SkillTextWriteDto>,
) -> Response {
    match state
        .kernel
        .skills()
        .write_text(&name, &body.rel_path, &body.content)
    {
        Ok(ok) => {
            if ok {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::SKILLS, Some(name));
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Err(e) => (StatusCode::BAD_REQUEST, e).into_response(),
    }
}

// ── Workspaces ────────────────────────────────────────────────────────────────

async fn list_workspaces(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.workspaces().list()).into_response()
}

async fn create_workspace(
    State(state): State<Arc<AppState>>,
    Json(body): Json<CreateWorkspaceDto>,
) -> Response {
    match state.kernel.workspaces().create(&body.name, &body.path) {
        Ok(ws) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::WORKSPACE, Some(ws.id.clone()));
            (StatusCode::CREATED, Json(ws)).into_response()
        }
        Err(e) => (StatusCode::BAD_REQUEST, e).into_response(),
    }
}

async fn get_workspace(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state.kernel.workspaces().get(&id) {
        Some(ws) => Json(ws).into_response(),
        None => not_found(format!("Workspace '{id}' not found")),
    }
}

async fn rename_workspace(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<NameDto>,
) -> Response {
    match state.kernel.workspaces().rename(&id, &body.name) {
        Ok(ok) => {
            if ok {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::WORKSPACE, Some(id));
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn update_workspace_avatar(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<StringValueDto>,
) -> Response {
    match state.kernel.workspaces().update_avatar(&id, &body.value) {
        Ok(ok) => {
            if ok {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::WORKSPACE, Some(id));
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn delete_workspace(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state.kernel.workspaces().delete(&id) {
        Ok(ok) => {
            if ok {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::WORKSPACE, Some(id));
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn export_workspace_zip(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let Some(ws) = state.kernel.workspaces().get(&id) else {
        return not_found(format!("Workspace '{id}' not found"));
    };
    let root = std::path::PathBuf::from(&ws.path);
    match tokio::task::spawn_blocking(move || mio_tools::export_workspace_zip(&root)).await {
        Ok(Ok(bytes)) => axum::response::Response::builder()
            .status(StatusCode::OK)
            .header(axum::http::header::CONTENT_TYPE, "application/zip")
            .header(
                axum::http::header::CONTENT_DISPOSITION,
                format!("attachment; filename=\"workspace-{id}.zip\""),
            )
            .body(axum::body::Body::from(bytes))
            .unwrap()
            .into_response(),
        Ok(Err(msg)) => (StatusCode::BAD_REQUEST, msg).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}
