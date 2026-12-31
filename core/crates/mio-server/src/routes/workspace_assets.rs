//! 工作区资产路由：MCP、技能（全局/内置/统一目录）与工作区全生命周期（含 `/workspaces/sources` 与 `/workspaces/{id}/export-zip`）。

use crate::{bad_request, internal_error, not_found, AppState};
use axum::extract::{Path, Query, State};
use axum::http::header::{CONTENT_DISPOSITION, CONTENT_TYPE, X_CONTENT_TYPE_OPTIONS};
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, patch, post};
use axum::{Json, Router};
use mio_model::{
    invalidate_scopes, BoolResponseDto, CreateWorkspaceDto, NameDto, SkillListDto, SkillPathDto,
    SkillTextWriteDto, StringValueDto, WorkspaceSourcesRequestDto, WorkspaceSourcesResponseDto,
};
use serde::Deserialize;
use std::path::PathBuf;
use std::sync::Arc;

pub fn workspace_asset_routes() -> Router<Arc<AppState>> {
    Router::new()
        .merge(super::mcp_servers::mcp_server_routes())
        // Skills
        .route("/skills", get(list_skills).post(create_skill))
        .route("/skills/catalog", get(list_unified_skill_catalog))
        .route("/skills/bundled", get(list_bundled_skills))
        .route("/skills/bundled/{id}", get(read_bundled_skill))
        .route("/skills/{name}", delete(delete_skill))
        .route("/skills/{name}/tree", get(list_skill_tree))
        .route(
            "/skills/{name}/text",
            get(read_skill_text).put(write_skill_text),
        )
        .route("/skills/{name}/folder", post(create_skill_folder))
        .route("/skills/{name}/entry", delete(delete_skill_entry))
        // Workspaces
        .route("/workspaces", get(list_workspaces).post(create_workspace))
        .route("/workspaces/sources", post(inspect_workspace_sources_route))
        .route(
            "/workspaces/{id}",
            get(get_workspace).delete(delete_workspace),
        )
        .route("/workspaces/{id}/name", patch(rename_workspace))
        .route("/workspaces/{id}/avatar", patch(update_workspace_avatar))
        .route("/workspaces/{id}/export-zip", get(export_workspace_zip_route))
        .route(
            "/workspaces/{id}/config",
            get(get_workspace_config).put(put_workspace_config),
        )
        .route("/workspaces/{id}/config/reset", post(reset_workspace_config))
        .route("/workspaces/{id}/hooks", get(get_workspace_hooks))
        .route(
            "/workspaces/{id}/hooks/trust",
            post(trust_workspace_hooks).delete(revoke_workspace_hooks),
        )
        .route("/workspaces/{id}/skills", get(inspect_workspace_project_skills))
        .route(
            "/workspaces/{id}/skills/file",
            get(read_workspace_project_skill_file),
        )
        .route(
            "/workspaces/{id}/skills/trust",
            post(trust_workspace_project_skill),
        )
        .route(
            "/workspaces/{id}/skills/revoke",
            post(revoke_workspace_project_skill),
        )
}

// ── Skills ────────────────────────────────────────────────────────────────────

async fn list_skills(State(state): State<Arc<AppState>>) -> Response {
    let skills = state.kernel.skills().clone();
    match tokio::task::spawn_blocking(move || skills.list()).await {
        Ok(summaries) => Json(SkillListDto {
            summaries,
            error_message: None,
        })
        .into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn list_bundled_skills() -> Response {
    Json(mio_kernel::list_bundled_skills()).into_response()
}

async fn read_bundled_skill(Path(id): Path<String>) -> Response {
    match mio_kernel::read_bundled_skill(&id) {
        Some(text) => Json(StringValueDto::some(text)).into_response(),
        None => not_found(format!("Bundled skill '{id}' not found")),
    }
}

async fn create_skill(
    State(state): State<Arc<AppState>>,
    Json(body): Json<NameDto>,
) -> Response {
    let skills = state.kernel.skills().clone();
    let name = body.name;
    match tokio::task::spawn_blocking(move || skills.create(&name)).await {
        Ok(Ok(ok)) => {
            if ok {
                state.event_bus.invalidate(invalidate_scopes::SKILLS, None);
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Ok(Err(e)) => bad_request(e),
        Err(e) => internal_error(e.to_string()),
    }
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct SkillCatalogQuery {
    #[serde(default)]
    workspace_id: Option<String>,
}

async fn list_unified_skill_catalog(
    State(state): State<Arc<AppState>>,
    Query(q): Query<SkillCatalogQuery>,
) -> Response {
    let kernel = state.kernel.clone();
    match tokio::task::spawn_blocking(move || {
        kernel.unified_skill_catalog_for_workspace(q.workspace_id.as_deref())
    })
    .await
    {
        Ok(catalog) => Json(catalog).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn delete_skill(
    State(state): State<Arc<AppState>>,
    Path(name): Path<String>,
) -> Response {
    let skills = state.kernel.skills().clone();
    let target = name.clone();
    match tokio::task::spawn_blocking(move || skills.delete(&target)).await {
        Ok(Ok(ok)) => {
            if ok {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::SKILLS, Some(name));
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Ok(Err(e)) => bad_request(e),
        Err(e) => internal_error(e.to_string()),
    }
}

#[derive(Debug, Deserialize)]
struct PathQuery {
    #[serde(default)]
    path: String,
}

async fn list_skill_tree(
    State(state): State<Arc<AppState>>,
    Path(name): Path<String>,
    Query(q): Query<PathQuery>,
) -> Response {
    let skills = state.kernel.skills().clone();
    let target = name.clone();
    let rel = q.path.clone();
    match tokio::task::spawn_blocking(move || skills.list_tree(&target, &rel)).await {
        Ok(Some(entries)) => Json(entries).into_response(),
        Ok(None) => not_found(format!("Skill directory '{name}/{}' not found", q.path)),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn read_skill_text(
    State(state): State<Arc<AppState>>,
    Path(name): Path<String>,
    Query(q): Query<PathQuery>,
) -> Response {
    let skills = state.kernel.skills().clone();
    let target = name.clone();
    let rel = q.path.clone();
    match tokio::task::spawn_blocking(move || skills.read_text(&target, &rel)).await {
        Ok(Some(text)) => Json(StringValueDto::some(text)).into_response(),
        Ok(None) => not_found(format!("Skill file '{name}/{}' not found", q.path)),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn write_skill_text(
    State(state): State<Arc<AppState>>,
    Path(name): Path<String>,
    Json(body): Json<SkillTextWriteDto>,
) -> Response {
    let skills = state.kernel.skills().clone();
    let target = name.clone();
    match tokio::task::spawn_blocking(move || {
        skills.write_text(&target, &body.rel_path, &body.content)
    })
    .await
    {
        Ok(Ok(ok)) => {
            if ok {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::SKILLS, Some(name));
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Ok(Err(e)) => bad_request(e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn create_skill_folder(
    State(state): State<Arc<AppState>>,
    Path(name): Path<String>,
    Json(body): Json<SkillPathDto>,
) -> Response {
    let skills = state.kernel.skills().clone();
    let target = name.clone();
    match tokio::task::spawn_blocking(move || skills.create_folder(&target, &body.rel_path)).await {
        Ok(Ok(ok)) => {
            if ok {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::SKILLS, Some(name));
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Ok(Err(e)) => bad_request(e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn delete_skill_entry(
    State(state): State<Arc<AppState>>,
    Path(name): Path<String>,
    Query(q): Query<PathQuery>,
) -> Response {
    let skills = state.kernel.skills().clone();
    let target = name.clone();
    let rel = q.path;
    match tokio::task::spawn_blocking(move || skills.delete_entry(&target, &rel)).await {
        Ok(Ok(ok)) => {
            if ok {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::SKILLS, Some(name));
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Ok(Err(e)) => bad_request(e),
        Err(e) => internal_error(e.to_string()),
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
        Err(e) => bad_request(e),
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
    if body.name.trim().is_empty() {
        return bad_request("工作区名称不能为空");
    }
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
    match state
        .kernel
        .workspaces()
        .update_avatar(&id, body.value.as_deref().unwrap_or(""))
    {
        Ok(ok) => {
            if ok {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::WORKSPACE, Some(id));
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Err(e) if e.starts_with("INVALID_AVATAR:") => {
            bad_request(e.strip_prefix("INVALID_AVATAR:").unwrap_or(&e).trim())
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
                let _ = state.kernel.workspace_hooks().revoke(&id);
                let ws_key = id.clone();
                if let Err(err) = state
                    .kernel
                    .db()
                    .run_blocking(move |db| db.delete_workspace_config(&ws_key))
                    .await
                {
                    tracing::warn!(workspace_id = %id, error = %err, "删除工作区默认配置行失败");
                }
                state
                    .event_bus
                    .invalidate(invalidate_scopes::WORKSPACE, Some(id));
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Err(e) => internal_error(e),
    }
}

async fn export_workspace_zip_route(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let ws_store = state.kernel.workspaces().clone();
    let id_clone = id.clone();
    let bytes = tokio::task::spawn_blocking(move || {
        let ws = ws_store.get(&id_clone)?;
        let safe = mio_kernel::parse_safe_local_file_path(&ws.path)?;
        mio_tools::export_workspace_zip(&safe).ok()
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
        None => not_found(format!("Export unavailable for Workspace '{id}'")),
    }
}

async fn inspect_workspace_sources_route(
    State(state): State<Arc<AppState>>,
    Json(body): Json<WorkspaceSourcesRequestDto>,
) -> Response {
    let empty = || WorkspaceSourcesResponseDto {
        available: false,
        instructions: Vec::new(),
        skills: Vec::new(),
        notices: Vec::new(),
    };
    let cfg_cwd = body
        .config
        .get("workspaceCwd")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .unwrap_or("");
    let ws_id = body
        .config
        .get("workspaceId")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .unwrap_or("");
    let session_id = body.session_id.trim();

    let safe_local_dir = |raw: &str| {
        mio_kernel::parse_safe_local_file_path(raw)
            .filter(|p| !p.components().any(|c| matches!(c, std::path::Component::ParentDir)))
    };

    // 显式传入非法/穿越 workspaceCwd 直接 Fail-Closed（严禁静默回落 default_dir）
    let explicit_cwd: Option<PathBuf> = if !cfg_cwd.is_empty() && cfg_cwd != "/workspace" {
        match safe_local_dir(cfg_cwd) {
            Some(p) => Some(p),
            None => return Json(empty()).into_response(),
        }
    } else {
        None
    };

    // 显式传入 workspaceId 时预解析宿主机路径；不存在或非法则标记缺失（不静默回落 default_dir）
    let explicit_ws: Option<Option<PathBuf>> = if !ws_id.is_empty() {
        Some(
            state
                .kernel
                .workspaces()
                .get(ws_id)
                .and_then(|w| safe_local_dir(&w.path)),
        )
    } else {
        None
    };

    // 未显式指定 workspaceCwd / workspaceId 且传入 sessionId 时，按会话真源配置解析
    let session_eff = if explicit_cwd.is_none() && explicit_ws.is_none() && !session_id.is_empty() {
        mio_kernel::EffectiveSessionConfig::load(state.kernel.db(), session_id)
            .await
            .ok()
    } else {
        None
    };

    // 磁盘存在性探测与工作区资产扫描全部在阻塞线程池执行（严格对齐 EffectiveSessionConfig 优先级：
    // workspaceCwd(!="/workspace" 且存在) > workspaceId > sessionId > default_dir；绝不回落容器）
    let workspaces = state.kernel.workspaces().clone();
    let res = tokio::task::spawn_blocking(move || {
        let root: Option<PathBuf> = if let Some(cwd) = explicit_cwd {
            if cwd.is_dir() {
                Some(cwd)
            } else {
                explicit_ws.flatten()
            }
        } else if let Some(ws_opt) = explicit_ws {
            ws_opt
        } else if let Some(eff) = session_eff {
            Some(eff.resolve_workspace_root(&workspaces, workspaces.default_dir()))
        } else {
            Some(workspaces.default_dir().to_path_buf())
        };
        match root {
            Some(r) => mio_tools::inspect_workspace_sources(&r),
            None => empty(),
        }
    })
    .await
    .unwrap_or_else(|_| empty());
    Json(res).into_response()
}

async fn get_workspace_config(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    if state.kernel.workspaces().get(&id).is_none() {
        return not_found(format!("Workspace '{id}' not found"));
    }
    let key = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.get_workspace_config(&key))
        .await
    {
        Ok(cfg) => Json(cfg).into_response(),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn put_workspace_config(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<serde_json::Value>,
) -> Response {
    if state.kernel.workspaces().get(&id).is_none() {
        return not_found(format!("Workspace '{id}' not found"));
    }
    let sanitized = match mio_model::sanitize_session_config_patch(&body, false) {
        Ok(map) => map,
        Err(msg) => return bad_request(msg),
    };
    let key = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| {
            if let Err(msg) = db.validate_config_preset_ref(&sanitized)? {
                return Ok(Err(msg));
            }
            db.put_workspace_config(&key, &serde_json::Value::Object(sanitized))
        })
        .await
    {
        Ok(Ok(saved)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::WORKSPACE, Some(id));
            Json(saved).into_response()
        }
        Ok(Err(msg)) => bad_request(msg),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn reset_workspace_config(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    if state.kernel.workspaces().get(&id).is_none() {
        return not_found(format!("Workspace '{id}' not found"));
    }
    let key = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.reset_workspace_config(&key))
        .await
    {
        Ok(reset) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::WORKSPACE, Some(id));
            Json(reset).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}

#[derive(Debug, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
struct TrustHooksReq {
    #[serde(default)]
    sha256: Option<String>,
}

async fn get_workspace_hooks(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let Some(ws) = state.kernel.workspaces().get(&id) else {
        return not_found(format!("Workspace '{id}' not found"));
    };
    let root = PathBuf::from(&ws.path);
    let hooks = state.kernel.workspace_hooks().clone();
    match tokio::task::spawn_blocking(move || hooks.inspect(&id, &root)).await {
        Ok(status) => Json(status).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn trust_workspace_hooks(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    body: Option<Json<TrustHooksReq>>,
) -> Response {
    let Some(ws) = state.kernel.workspaces().get(&id) else {
        return not_found(format!("Workspace '{id}' not found"));
    };
    let root = PathBuf::from(&ws.path);
    let expected = body.and_then(|Json(b)| b.sha256);
    let hooks = state.kernel.workspace_hooks().clone();
    let target = id.clone();
    match tokio::task::spawn_blocking(move || hooks.trust(&target, &root, expected.as_deref()))
        .await
    {
        Ok(Ok(status)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::WORKSPACE, Some(id));
            Json(status).into_response()
        }
        Ok(Err(e)) => bad_request(e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn revoke_workspace_hooks(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state.kernel.workspace_hooks().revoke(&id) {
        Ok(ok) => {
            if ok {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::WORKSPACE, Some(id));
                state.event_bus.invalidate(invalidate_scopes::SKILLS, None);
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Err(e) => internal_error(e),
    }
}

fn resolve_workspace_root(state: &AppState, id: &str) -> Option<PathBuf> {
    state
        .kernel
        .workspaces()
        .get(id)
        .map(|ws| PathBuf::from(ws.path))
}

async fn inspect_workspace_project_skills(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let Some(root) = resolve_workspace_root(&state, &id) else {
        return not_found(format!("Workspace '{id}' not found"));
    };
    let hooks = state.kernel.workspace_hooks().clone();
    match tokio::task::spawn_blocking(move || hooks.inspect_project_skills(&id, &root)).await {
        Ok(items) => Json(items).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

#[derive(Debug, Deserialize)]
struct ReadProjectSkillFileQuery {
    path: String,
    #[serde(default)]
    file: String,
}

async fn read_workspace_project_skill_file(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Query(q): Query<ReadProjectSkillFileQuery>,
) -> Response {
    let Some(root) = resolve_workspace_root(&state, &id) else {
        return not_found(format!("Workspace '{id}' not found"));
    };
    let hooks = state.kernel.workspace_hooks().clone();
    match tokio::task::spawn_blocking(move || hooks.read_project_skill_file(&root, &q.path, &q.file))
        .await
    {
        Ok(Ok((file, content, size_bytes, sha256))) => Json(serde_json::json!({
            "file": file,
            "content": content,
            "sizeBytes": size_bytes,
            "sha256": sha256,
        }))
        .into_response(),
        Ok(Err(e)) => bad_request(e),
        Err(e) => internal_error(e.to_string()),
    }
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct TrustProjectSkillReq {
    path: String,
    #[serde(default)]
    sha256: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct RevokeProjectSkillReq {
    path: String,
}

async fn trust_workspace_project_skill(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(req): Json<TrustProjectSkillReq>,
) -> Response {
    let Some(root) = resolve_workspace_root(&state, &id) else {
        return not_found(format!("Workspace '{id}' not found"));
    };
    if req.sha256.as_deref().map(str::trim).unwrap_or("").is_empty() {
        return bad_request("缺少必填的 SHA-256 指纹参数，拒绝无校验信任项目技能。");
    }
    let hooks = state.kernel.workspace_hooks().clone();
    let target = id.clone();
    match tokio::task::spawn_blocking(move || {
        let (path, sha256) =
            hooks.trust_project_skill_file(&target, &root, &req.path, req.sha256.as_deref())?;
        let status = hooks
            .inspect_project_skills(&target, &root)
            .into_iter()
            .find(|item| item.rel_path == path);
        Ok::<_, String>((path, sha256, status))
    })
    .await
    {
        Ok(Ok((path, sha256, status))) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::WORKSPACE, Some(id));
            state.event_bus.invalidate(invalidate_scopes::SKILLS, None);
            Json(serde_json::json!({
                "ok": true,
                "path": path,
                "sha256": sha256,
                "status": status,
            }))
            .into_response()
        }
        Ok(Err(e)) => bad_request(e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn revoke_workspace_project_skill(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(req): Json<RevokeProjectSkillReq>,
) -> Response {
    if resolve_workspace_root(&state, &id).is_none() {
        return not_found(format!("Workspace '{id}' not found"));
    }
    let hooks = state.kernel.workspace_hooks().clone();
    let target = id.clone();
    match tokio::task::spawn_blocking(move || hooks.revoke_project_skill(&target, &req.path)).await {
        Ok(Ok(ok)) => {
            if ok {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::WORKSPACE, Some(id));
                state.event_bus.invalidate(invalidate_scopes::SKILLS, None);
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Ok(Err(e)) => bad_request(e),
        Err(e) => internal_error(e.to_string()),
    }
}
