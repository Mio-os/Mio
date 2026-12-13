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
    AutomationScopeDto, AutomationTask, BoolResponseDto, NameDto, StringValueDto,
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
    let anchor_type = q.anchor_type;
    let anchor_id = q.anchor_id;
    let baseline = state
        .kernel
        .db()
        .run_blocking(move |db| {
            let mut merged = db.get_global_config()?;
            let mut sources = serde_json::Map::new();
            if let Some(obj) = merged.as_object() {
                for k in obj.keys() {
                    sources.insert(k.clone(), serde_json::json!("GLOBAL"));
                }
            }
            if anchor_type.eq_ignore_ascii_case("SESSION") && !anchor_id.trim().is_empty() {
                if let Some(sess_cfg) = db.get_session_config(&anchor_id)? {
                    if let (Some(base), Some(ov)) = (merged.as_object_mut(), sess_cfg.as_object()) {
                        for (k, v) in ov {
                            base.insert(k.clone(), v.clone());
                            sources.insert(k.clone(), serde_json::json!("SESSION"));
                        }
                    }
                }
            }
            Ok(serde_json::json!({
                "values": merged,
                "sources": serde_json::Value::Object(sources),
            }))
        })
        .await
        .ok();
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
