use crate::{internal_error, not_found, AppState};
use axum::extract::{Path, Query, State};
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{get, patch, post, put};
use axum::{Json, Router};
use mio_model::{
    invalidate_scopes, AppendUserDto, Assistant, AttachmentRefQueryDto, BatchPinnedDto,
    BoolResponseDto, ChatSession, EditPartsDto, IdListDto, ModelInfo, NameDto, Provider,
    RenameDto, SessionBranchResponseDto, SetPinnedDto, SetSelectionDto, TimelineWindowRequest,
    UnfoldSummaryDto,
};
use serde::Deserialize;
use std::sync::Arc;

pub fn core_routes() -> Router<Arc<AppState>> {
    Router::new()
        // Providers
        .route("/providers", get(list_providers))
        .route("/providers/reorder", post(reorder_providers))
        .route(
            "/providers/{id}",
            get(get_provider).put(put_provider).delete(delete_provider),
        )
        // Models
        .route("/models", get(list_models).post(post_model))
        .route(
            "/models/{id}",
            get(get_model).put(put_model).delete(delete_model),
        )
        // Assistants
        .route("/assistants", get(list_assistants))
        .route(
            "/assistants/{id}",
            get(get_assistant)
                .put(put_assistant)
                .delete(delete_assistant),
        )
        .route("/assistants/{id}/copy", post(copy_assistant))
        .route("/assistants/{id}/session-ids", get(assistant_session_ids))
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
        // Global Config & Selection
        .route("/config", get(get_global_config).put(put_global_config))
        .route("/selection", get(get_selection).put(put_selection))
}

// ---- Providers ----

async fn list_providers(State(state): State<Arc<AppState>>) -> Response {
    match state.kernel.db().run_blocking(|db| db.list_providers()).await {
        Ok(list) => Json(list).into_response(),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn get_provider(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.get_provider(&id))
        .await
    {
        Ok(Some(item)) => Json(item).into_response(),
        Ok(None) => not_found("Provider not found"),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn put_provider(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(mut body): Json<Provider>,
) -> Response {
    body.id = id.clone();
    let saved = body.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.upsert_provider(&body))
        .await
    {
        Ok(()) => {
            state.event_bus.invalidate(invalidate_scopes::PROVIDERS, Some(id));
            Json(saved).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}

async fn delete_provider(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    let target = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.delete_provider(&target))
        .await
    {
        Ok(()) => {
            state.event_bus.invalidate(invalidate_scopes::PROVIDERS, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}

async fn reorder_providers(
    State(state): State<Arc<AppState>>,
    Json(body): Json<IdListDto>,
) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.reorder_providers(&body.ids))
        .await
    {
        Ok(()) => {
            state.event_bus.invalidate(invalidate_scopes::PROVIDERS, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}

// ---- Models ----

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ModelsQuery {
    provider_id: Option<String>,
}

async fn list_models(
    State(state): State<Arc<AppState>>,
    Query(q): Query<ModelsQuery>,
) -> Response {
    let pid = q.provider_id.filter(|s| !s.trim().is_empty());
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.list_models(pid.as_deref()))
        .await
    {
        Ok(list) => Json(list).into_response(),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn get_model(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.get_model(&id))
        .await
    {
        Ok(Some(item)) => Json(item).into_response(),
        Ok(None) => not_found("Model not found"),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn put_model(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(mut body): Json<ModelInfo>,
) -> Response {
    body.id = id;
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.upsert_model(&body))
        .await
    {
        Ok(saved) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MODELS, Some(saved.id.clone()));
            Json(saved).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}

async fn post_model(State(state): State<Arc<AppState>>, Json(body): Json<ModelInfo>) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.upsert_model(&body))
        .await
    {
        Ok(saved) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MODELS, Some(saved.id.clone()));
            Json(saved).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}

async fn delete_model(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    let target = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.delete_model(&target))
        .await
    {
        Ok(()) => {
            state.event_bus.invalidate(invalidate_scopes::MODELS, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}

// ---- Assistants ----

async fn list_assistants(State(state): State<Arc<AppState>>) -> Response {
    match state.kernel.db().run_blocking(|db| db.list_assistants()).await {
        Ok(list) => Json(list).into_response(),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn get_assistant(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.get_assistant(&id))
        .await
    {
        Ok(Some(item)) => Json(item).into_response(),
        Ok(None) => not_found("Assistant not found"),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn put_assistant(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(mut body): Json<Assistant>,
) -> Response {
    body.id = id.clone();
    let saved = body.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.upsert_assistant(&body))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::ASSISTANTS, Some(id));
            Json(saved).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}

async fn delete_assistant(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    let target = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.delete_assistant(&target))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::ASSISTANTS, Some(id));
            state.event_bus.invalidate(invalidate_scopes::SESSIONS, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}

async fn copy_assistant(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.copy_assistant(&id))
        .await
    {
        Ok(Some(copied)) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::ASSISTANTS, Some(copied.id.clone()));
            Json(copied).into_response()
        }
        Ok(None) => not_found("Assistant not found"),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn assistant_session_ids(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.session_ids_of_assistant(&id))
        .await
    {
        Ok(ids) => Json(IdListDto { ids }).into_response(),
        Err(err) => internal_error(err.to_string()),
    }
}

// ---- Sessions & Messages ----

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
    let saved = body.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.upsert_session(&body))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::SESSIONS, Some(id));
            Json(saved).into_response()
        }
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
    let target = id.clone();
    let ret = body.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.put_session_config(&target, &body))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::SESSIONS, Some(id));
            Json(ret).into_response()
        }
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
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::SESSIONS, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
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

async fn select_version(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.select_version(&id))
        .await
    {
        Ok(ok) => {
            state.event_bus.invalidate(invalidate_scopes::MESSAGES, None);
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
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.edit_message(&id, &body.parts))
        .await
    {
        Ok(Some(updated)) => {
            state.event_bus.invalidate(invalidate_scopes::MESSAGES, None);
            Json(updated).into_response()
        }
        Ok(None) => not_found("Message not found"),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn delete_message(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.delete_message(&id))
        .await
    {
        Ok(()) => {
            state.event_bus.invalidate(invalidate_scopes::MESSAGES, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}

async fn reset_after(State(state): State<Arc<AppState>>, Path(id): Path<String>) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.reset_after(&id))
        .await
    {
        Ok(()) => {
            state.event_bus.invalidate(invalidate_scopes::MESSAGES, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}

async fn unfold_summary(
    State(state): State<Arc<AppState>>,
    Json(body): Json<UnfoldSummaryDto>,
) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.unfold_summary(&body.summary_id))
        .await
    {
        Ok(()) => {
            state.event_bus.invalidate(invalidate_scopes::MESSAGES, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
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

// ---- Global Config & Selection ----

async fn get_global_config(State(state): State<Arc<AppState>>) -> Response {
    match state.kernel.db().run_blocking(|db| db.get_global_config()).await {
        Ok(cfg) => Json(cfg).into_response(),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn put_global_config(
    State(state): State<Arc<AppState>>,
    Json(body): Json<serde_json::Value>,
) -> Response {
    let saved = body.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.put_global_config(&body))
        .await
    {
        Ok(()) => {
            state.event_bus.invalidate(invalidate_scopes::CONFIG, None);
            state.event_bus.invalidate(invalidate_scopes::SESSIONS, None);
            Json(saved).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}

async fn get_selection(State(state): State<Arc<AppState>>) -> Response {
    match state.kernel.db().run_blocking(|db| db.get_selection()).await {
        Ok(sel) => Json(sel).into_response(),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn put_selection(
    State(state): State<Arc<AppState>>,
    Json(body): Json<SetSelectionDto>,
) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.update_selection(&body))
        .await
    {
        Ok(()) => {
            state.event_bus.invalidate(invalidate_scopes::SELECTION, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(err) => internal_error(err.to_string()),
    }
}
