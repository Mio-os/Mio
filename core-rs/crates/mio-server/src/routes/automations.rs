//! 自动化任务 CRUD、配置基线、作用域与手动触发路由（1:1 对齐 JVM `AutomationRoutes.kt`）。

use crate::{bad_request, internal_error, not_found, AppState};
use axum::extract::{Path, Query, State};
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{get, patch, post};
use axum::{Json, Router};
use mio_model::{
    error_codes, invalidate_scopes, ApiError, AutomationBindingPatchDto,
    AutomationConfigBaseResponseDto, AutomationCreateDto, AutomationManualRunDto,
    AutomationScopeDto, AutomationTask, BoolResponseDto, IntValueDto, NameDto, StringValueDto,
};
use serde::Deserialize;
use std::sync::Arc;

pub fn automation_routes() -> Router<Arc<AppState>> {
    Router::new()
        .route("/automations", get(list_automations))
        .route("/automations/config-base", get(automation_config_base))
        .route(
            "/automations/execution-error/{sessionId}",
            get(automation_execution_error),
        )
        .route("/automations/create", post(create_automation))
        .route("/automations/tick", post(tick_automations_now))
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
}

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
    let anchor_type = q.anchor_type.trim().to_string();
    let anchor_id = q.anchor_id.trim().to_string();
    if !anchor_type.is_empty()
        && !anchor_type.eq_ignore_ascii_case("GLOBAL")
        && !anchor_type.eq_ignore_ascii_case("SESSION")
    {
        return Json(AutomationConfigBaseResponseDto { baseline: None }).into_response();
    }
    let baseline = state
        .kernel
        .db()
        .run_blocking(move |db| {
            let mut merged = db.get_global_config()?;
            let mut sources = serde_json::Map::new();
            if let Some(obj) = merged.as_object() {
                for k in obj.keys() {
                    sources.insert(
                        k.clone(),
                        serde_json::json!({ "scope": "GLOBAL", "ownerId": "" }),
                    );
                }
            }
            if anchor_type.eq_ignore_ascii_case("SESSION") {
                if anchor_id.is_empty() || db.get_session(&anchor_id)?.is_none() {
                    return Ok(None);
                }
                if let Some(sess_cfg) = db.get_session_config(&anchor_id)? {
                    if let (Some(base), Some(ov)) = (merged.as_object_mut(), sess_cfg.as_object()) {
                        for (k, v) in ov {
                            base.insert(k.clone(), v.clone());
                            sources.insert(
                                k.clone(),
                                serde_json::json!({ "scope": "SESSION", "ownerId": anchor_id }),
                            );
                        }
                    }
                }
            }
            Ok(Some(serde_json::json!({
                "values": merged,
                "sources": serde_json::Value::Object(sources),
            })))
        })
        .await
        .ok()
        .flatten();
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
    match state
        .kernel
        .automations()
        .create_with_bindings(body.task, body.overrides)
    {
        Ok((result_name, created_id)) => {
            if result_name == "CREATED" {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::AUTOMATIONS, Some(created_id));
            }
            Json(StringValueDto::some(result_name)).into_response()
        }
        Err(e) if e.starts_with("SYSTEM_PROTECTED:") => (
            StatusCode::FORBIDDEN,
            Json(ApiError::new("FORBIDDEN", e)),
        )
            .into_response(),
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
        Err(e) if e.starts_with("SYSTEM_PROTECTED:") => (
            StatusCode::FORBIDDEN,
            Json(ApiError::new("FORBIDDEN", e)),
        )
            .into_response(),
        Err(e) => bad_request(e),
    }
}

async fn copy_automation(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<NameDto>,
) -> Response {
    match state.kernel.automations().copy_task(&id, &body.name) {
        Ok(true) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::AUTOMATIONS, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Ok(false) => not_found(format!("Automation '{id}' not found")),
        Err(e) if e.starts_with("SYSTEM_PROTECTED:") => (
            StatusCode::FORBIDDEN,
            Json(ApiError::new("FORBIDDEN", e)),
        )
            .into_response(),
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
    if state.kernel.automations().get(&id).is_none() {
        return Json(StringValueDto::some("MISSING_TASK")).into_response();
    }
    if body.anchor_type == "SESSION" {
        let sid = body.anchor_id.clone();
        let sess = state
            .kernel
            .db()
            .run_blocking(move |db| db.get_session(&sid))
            .await
            .ok()
            .flatten();
        match sess {
            None => return Json(StringValueDto::some("MISSING_SESSION")).into_response(),
            Some(s) if s.session_type == mio_model::SessionType::Subagent => {
                return bad_request("不能将自动化任务锚定到子代理会话");
            }
            Some(_) => {}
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
        Err(e) if e.starts_with("SYSTEM_PROTECTED:") => (
            StatusCode::FORBIDDEN,
            Json(ApiError::new("FORBIDDEN", e)),
        )
            .into_response(),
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
        Ok(true) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::AUTOMATIONS, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Ok(false) => not_found(format!("Automation '{id}' not found")),
        Err(e) if e.starts_with("INVALID_BINDING:") => bad_request(e),
        Err(e) if e.starts_with("SYSTEM_PROTECTED:") => (
            StatusCode::FORBIDDEN,
            Json(ApiError::new("FORBIDDEN", e)),
        )
            .into_response(),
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
        Err(e) if e.starts_with("SYSTEM_PROTECTED:") => (
            StatusCode::FORBIDDEN,
            Json(ApiError::new("FORBIDDEN", e)),
        )
            .into_response(),
        Err(e) => internal_error(e),
    }
}

async fn tick_automations_now(State(state): State<Arc<AppState>>) -> Response {
    let triggered = state.kernel.tick_due_automations_now() as i32;
    Json(IntValueDto { value: triggered }).into_response()
}

async fn run_automation_now(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<AutomationManualRunDto>,
) -> Response {
    let sid = (!body.session_id.trim().is_empty()).then_some(body.session_id);
    match state.kernel.trigger_automation(&id, sid).await {
        Ok(child_session_id) => {
            state.kernel.automations().increment_manual_run(&id);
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
