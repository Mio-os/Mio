//! 会话 CRUD、分支/配置与消息树/时间线/版本路由（1:1 对齐 JVM `CoreRoutes.kt`）。

use crate::{bad_request, internal_error, not_found, AppState};
use axum::extract::{Path, Query, State};
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{get, patch, post, put};
use axum::{Json, Router};
use mio_model::{
    error_codes, invalidate_scopes, ApiError, AppendUserDto, AttachmentRefQueryDto,
    BatchPinnedDto, BoolResponseDto, ChatSession, EditPartsDto, IdListDto, NameDto, RenameDto,
    SessionBranchResponseDto, SetPinnedDto, TimelineWindowRequest, UnfoldSummaryDto,
};
use serde::Deserialize;
use std::sync::Arc;

pub fn session_message_routes() -> Router<Arc<AppState>> {
    Router::new()
        // Sessions
        .route("/sessions", get(list_sessions))
        .route("/sessions/batch-delete", post(batch_delete_sessions))
        .route("/sessions/batch-pin", post(batch_pin_sessions))
        .route(
            "/sessions/{id}",
            get(get_session).put(put_session).delete(delete_session),
        )
        .route("/sessions/{id}/title", patch(rename_session))
        .route("/sessions/{id}/assistant", patch(set_session_assistant))
        .route("/sessions/{id}/pinned", patch(set_session_pinned))
        .route("/sessions/{id}/config", put(put_session_config))
        .route("/sessions/{id}/config/reset", post(reset_session_config))
        .route("/sessions/{id}/touch", post(touch_session))
        .route("/sessions/{id}/branch", post(branch_session))
        .route("/sessions/{id}/checkpoints", get(list_session_checkpoints))
        .route(
            "/sessions/{id}/checkpoints/{checkpointId}/restore",
            post(restore_session_checkpoint),
        )
        .route("/sessions/{id}/messages", get(get_timeline))
        .route("/sessions/{id}/messages/window", post(get_window))
        .route("/sessions/{id}/messages/exists", get(has_any_message))
        .route("/sessions/{id}/messages/user", post(append_user))
        // Messages
        .route("/messages/{id}/versions", get(versions_of))
        .route("/messages/{id}/select", post(select_version))
        .route(
            "/messages/{id}",
            put(edit_message).delete(delete_message),
        )
        .route("/messages/{id}/reset-after", post(reset_after))
        .route("/messages/unfold-summary", post(unfold_summary))
        .route(
            "/messages/attachment-referenced",
            post(is_attachment_referenced),
        )
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct SessionsQuery {
    assistant_id: Option<String>,
    parent_session_id: Option<String>,
}

async fn list_sessions(
    State(state): State<Arc<AppState>>,
    Query(q): Query<SessionsQuery>,
) -> Response {
    let aid = q.assistant_id.filter(|s| !s.trim().is_empty());
    let pid = q.parent_session_id.filter(|s| !s.trim().is_empty());
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.list_sessions(aid.as_deref(), pid.as_deref()))
        .await
    {
        Ok(list) => Json(list).into_response(),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn get_session(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.get_session(&id))
        .await
    {
        Ok(Some(item)) => Json(item).into_response(),
        Ok(None) => not_found("Session not found"),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn put_session(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(mut body): Json<ChatSession>,
) -> Response {
    body.id = id.clone();
    if let Some(ref raw_cfg) = body.config {
        match mio_model::sanitize_session_config_update(raw_cfg) {
            Ok(cleaned) => body.config = Some(serde_json::Value::Object(cleaned)),
            Err(msg) => return bad_request(msg),
        }
    }
    let saved = body.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| {
            if let Some(serde_json::Value::Object(ref map)) = body.config {
                if let Err(msg) = db.validate_config_preset_ref(map)? {
                    return Err(mio_db::DbError::Rejected(msg));
                }
            }
            db.upsert_session(&body)
        })
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::SESSIONS, Some(id));
            Json(saved).into_response()
        }
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn delete_session(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    match state.kernel.delete_session_clean(&id).await {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::SESSIONS, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(err) => internal_error(err),
    }
}

async fn batch_delete_sessions(
    State(state): State<Arc<AppState>>,
    Json(body): Json<IdListDto>,
) -> Response {
    match state.kernel.delete_sessions_clean(&body.ids).await {
        Ok(()) => {
            state.event_bus.invalidate(invalidate_scopes::SESSIONS, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(err) => internal_error(err),
    }
}

async fn batch_pin_sessions(
    State(state): State<Arc<AppState>>,
    Json(body): Json<BatchPinnedDto>,
) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.set_sessions_pinned(&body.ids, body.pinned))
        .await
    {
        Ok(()) => {
            state.event_bus.invalidate(invalidate_scopes::SESSIONS, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}

async fn rename_session(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<RenameDto>,
) -> Response {
    let target = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.rename_session(&target, &body.title))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::SESSIONS, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}

async fn set_session_assistant(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<NameDto>,
) -> Response {
    let target = id.clone();
    let aid = if body.name.trim().is_empty() {
        None
    } else {
        Some(body.name)
    };
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.set_session_assistant(&target, aid.as_deref()))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::SESSIONS, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}

async fn set_session_pinned(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<SetPinnedDto>,
) -> Response {
    let ids = vec![id.clone()];
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.set_sessions_pinned(&ids, body.pinned))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::SESSIONS, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}

async fn put_session_config(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<serde_json::Value>,
) -> Response {
    let sanitized = match mio_model::sanitize_session_config_update(&body) {
        Ok(map) => map,
        Err(msg) => return bad_request(msg),
    };
    let target = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| {
            if db.get_session(&target)?.is_none() {
                return Ok(Err(mio_db::SessionConfigOpError::NotFound));
            }
            if let Err(msg) = db.validate_config_preset_ref(&sanitized)? {
                return Ok(Err(mio_db::SessionConfigOpError::Invalid(msg)));
            }
            db.put_session_config_materialized(&target, &serde_json::Value::Object(sanitized))
        })
        .await
    {
        Ok(Ok(saved)) => {
            state.kernel.tool_reveal().clear_session(&id);
            state
                .event_bus
                .invalidate(invalidate_scopes::SESSIONS, Some(id));
            Json(saved).into_response()
        }
        Ok(Err(mio_db::SessionConfigOpError::NotFound)) => not_found("Session not found"),
        Ok(Err(mio_db::SessionConfigOpError::Invalid(msg))) => bad_request(msg),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn touch_session(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    let target = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.touch_session(&target))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::SESSIONS, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}

async fn reset_session_config(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let target = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.reset_session_config(&target))
        .await
    {
        Ok(true) => {
            state.kernel.tool_reveal().clear_session(&id);
            state
                .event_bus
                .invalidate(invalidate_scopes::SESSIONS, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Ok(false) => not_found("Session not found"),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn branch_session(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.branch_session(&id))
        .await
    {
        Ok(new_id) => {
            if let Some(ref sid) = new_id {
                state
                    .event_bus
                    .invalidate(invalidate_scopes::SESSIONS, Some(sid.clone()));
            }
            Json(SessionBranchResponseDto { session_id: new_id }).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}

async fn get_timeline(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.get_timeline(&id))
        .await
    {
        Ok(tl) => Json(tl).into_response(),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn get_window(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(req): Json<TimelineWindowRequest>,
) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.get_window(&id, &req))
        .await
    {
        Ok(win) => Json(win).into_response(),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn has_any_message(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.has_any_message(&id))
        .await
    {
        Ok(ok) => Json(BoolResponseDto { ok }).into_response(),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn append_user(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<AppendUserDto>,
) -> Response {
    let sid = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.append_user(&sid, &body.id, &body.parts, &body.source))
        .await
    {
        Ok(msg) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MESSAGES, Some(id));
            (StatusCode::CREATED, Json(msg)).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}

async fn versions_of(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.list_message_versions(&id))
        .await
    {
        Ok(list) => Json(list).into_response(),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn reject_if_message_session_running(
    state: &AppState,
    msg_id: &str,
    action: &str,
) -> Option<Response> {
    let mid = msg_id.to_string();
    let sid = state
        .kernel
        .db()
        .run_blocking(move |db| db.get_message_session_id(&mid))
        .await
        .ok()
        .flatten()?;
    if state.kernel.is_session_running(&sid).await {
        Some(
            (
                StatusCode::CONFLICT,
                Json(ApiError::new(
                    error_codes::CONFLICT,
                    format!("会话正在运行中，无法{action}"),
                )),
            )
                .into_response(),
        )
    } else {
        None
    }
}

async fn select_version(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    if let Some(resp) = reject_if_message_session_running(&state, &id, "切换版本").await {
        return resp;
    }
    match state
        .kernel
        .db()
        .run_blocking(move |db| {
            let sid = db.get_message_session_id(&id).ok().flatten();
            let ok = db.select_version(&id)?;
            Ok((ok, sid))
        })
        .await
    {
        Ok((ok, sid)) => {
            if ok {
                state.event_bus.invalidate(invalidate_scopes::MESSAGES, sid);
            }
            Json(BoolResponseDto { ok }).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}

async fn edit_message(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<EditPartsDto>,
) -> Response {
    if let Some(resp) = reject_if_message_session_running(&state, &id, "编辑消息").await {
        return resp;
    }
    match state
        .kernel
        .db()
        .run_blocking(move |db| {
            let sid = db.get_message_session_id(&id).ok().flatten();
            let updated = db.edit_message(&id, &body.parts)?;
            Ok((updated, sid))
        })
        .await
    {
        Ok((Some(updated), sid)) => {
            state.event_bus.invalidate(invalidate_scopes::MESSAGES, sid);
            Json(updated).into_response()
        }
        Ok((None, _)) => not_found("Message not found"),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn delete_message(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    if let Some(resp) = reject_if_message_session_running(&state, &id, "删除消息").await {
        return resp;
    }
    match state
        .kernel
        .db()
        .run_blocking(move |db| {
            let sid = db.get_message_session_id(&id).ok().flatten();
            db.delete_message(&id)?;
            Ok(sid)
        })
        .await
    {
        Ok(sid) => {
            state.event_bus.invalidate(invalidate_scopes::MESSAGES, sid);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn reset_after(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    if let Some(resp) = reject_if_message_session_running(&state, &id, "重置后续消息").await {
        return resp;
    }
    match state
        .kernel
        .db()
        .run_blocking(move |db| {
            let sid = db.get_message_session_id(&id).ok().flatten();
            db.reset_after(&id)?;
            Ok(sid)
        })
        .await
    {
        Ok(sid) => {
            state.event_bus.invalidate(invalidate_scopes::MESSAGES, sid);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn unfold_summary(
    State(state): State<Arc<AppState>>,
    Json(body): Json<UnfoldSummaryDto>,
) -> Response {
    if let Some(resp) =
        reject_if_message_session_running(&state, &body.summary_id, "展开摘要").await
    {
        return resp;
    }
    match state
        .kernel
        .db()
        .run_blocking(move |db| {
            let sid = db.get_message_session_id(&body.summary_id).ok().flatten();
            db.unfold_summary(&body.summary_id)?;
            Ok(sid)
        })
        .await
    {
        Ok(sid) => {
            state.event_bus.invalidate(invalidate_scopes::MESSAGES, sid);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn is_attachment_referenced(
    State(state): State<Arc<AppState>>,
    Json(body): Json<AttachmentRefQueryDto>,
) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.is_attachment_referenced(&body.path))
        .await
    {
        Ok(ok) => Json(BoolResponseDto { ok }).into_response(),
        Err(err) => internal_error(err.to_string()),
    }
}

#[derive(Debug, Deserialize)]
struct CheckpointsQuery {
    #[serde(default = "default_checkpoints_limit")]
    limit: usize,
}

fn default_checkpoints_limit() -> usize {
    50
}

async fn list_session_checkpoints(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Query(q): Query<CheckpointsQuery>,
) -> Response {
    let Some(mgr) = state.kernel.shadow_checkpoints().cloned() else {
        return Json(Vec::<mio_model::WorkspaceCheckpointDto>::new()).into_response();
    };
    let limit = q.limit.clamp(1, 500);
    match tokio::task::spawn_blocking(move || mgr.list_for_session(&id, limit)).await {
        Ok(Ok(list)) => Json(list).into_response(),
        Ok(Err(e)) => internal_error(e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn restore_session_checkpoint(
    State(state): State<Arc<AppState>>,
    Path((id, checkpoint_id)): Path<(String, String)>,
) -> Response {
    if state.kernel.is_session_running(&id).await {
        return (
            StatusCode::CONFLICT,
            Json(ApiError::new(
                error_codes::CONFLICT,
                "会话正在运行中，无法恢复工作区快照",
            )),
        )
            .into_response();
    }
    let Some(mgr) = state.kernel.shadow_checkpoints().cloned() else {
        return not_found("当前节点未启用 Shadow-Git 工作区快照".to_string());
    };
    match tokio::task::spawn_blocking(move || mgr.restore(&id, &checkpoint_id)).await {
        Ok(Ok(res)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::WORKENV, None);
            state
                .event_bus
                .invalidate(invalidate_scopes::WORKSPACE, None);
            Json(res).into_response()
        }
        Ok(Err(e)) if e.contains("不存在") => not_found(e),
        Ok(Err(e)) => internal_error(e),
        Err(e) => internal_error(e.to_string()),
    }
}
