//! 服务商、模型、助手角色卡与全局配置/选中态路由（1:1 对齐 JVM `CoreRoutes.kt`）。

use crate::{bad_request, internal_error, not_found, AppState};
use axum::extract::{Path, Query, State};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use mio_model::{
    invalidate_scopes, Assistant, BoolResponseDto, IdListDto, ModelInfo, Provider, SetSelectionDto,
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
        // Global Config & Selection
        .route("/config", get(get_global_config).put(put_global_config))
        .route("/selection", get(get_selection).put(put_selection))
}

// ---- Providers ----

async fn list_providers(State(state): State<Arc<AppState>>) -> Response {
    match state.kernel.db().run_blocking(|db| db.list_providers()).await {
        Ok(list) => Json(list).into_response(),
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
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
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn put_provider(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(mut body): Json<Provider>,
) -> Response {
    let trimmed_name = body.name.trim();
    if trimmed_name.is_empty() {
        return bad_request("请填写提供商名称");
    }
    let validated_url = if body.kind == mio_model::ProviderKind::Voice {
        mio_kernel::validate_optional_http_url(&body.base_url, "Base URL")
    } else {
        mio_kernel::validate_http_url(&body.base_url, "Base URL")
    };
    match validated_url {
        Ok(url) => body.base_url = url,
        Err(msg) => return bad_request(msg),
    }
    if let Err(msg) = mio_model::validate_strict_dialect_patch_json(&body.protocol_config) {
        return bad_request(msg);
    }
    body.id = id.clone();
    body.name = trimmed_name.to_string();
    let saved = body.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.upsert_provider(&body))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::PROVIDERS, Some(id));
            Json(saved).into_response()
        }
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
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
            state
                .event_bus
                .invalidate(invalidate_scopes::PROVIDERS, Some(id));
            state.event_bus.invalidate(invalidate_scopes::MODELS, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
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
            state
                .event_bus
                .invalidate(invalidate_scopes::PROVIDERS, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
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
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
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
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn put_model(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(mut body): Json<ModelInfo>,
) -> Response {
    body.id = id;
    if let Err(msg) = mio_model::validate_strict_model_capability_dialect(&body.capability_config) {
        return bad_request(msg);
    }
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
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn post_model(State(state): State<Arc<AppState>>, Json(body): Json<ModelInfo>) -> Response {
    if let Err(msg) = mio_model::validate_strict_model_capability_dialect(&body.capability_config) {
        return bad_request(msg);
    }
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
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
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
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(err) => internal_error(err.to_string()),
    }
}

// ---- Assistants ----

async fn list_assistants(State(state): State<Arc<AppState>>) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(|db| db.list_assistants())
        .await
    {
        Ok(list) => Json(list).into_response(),
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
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
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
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
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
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
            state.event_bus.invalidate(invalidate_scopes::REGEX, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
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
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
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
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(err) => internal_error(err.to_string()),
    }
}

// ---- Global Config & Selection ----

async fn get_global_config(State(state): State<Arc<AppState>>) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(|db| db.get_global_config())
        .await
    {
        Ok(cfg) => Json(cfg).into_response(),
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn put_global_config(
    State(state): State<Arc<AppState>>,
    Json(body): Json<serde_json::Value>,
) -> Response {
    let sanitized_map = match mio_model::sanitize_session_config_update(&body) {
        Ok(map) => map,
        Err(msg) => return bad_request(msg),
    };
    let sanitized = serde_json::Value::Object(sanitized_map.clone());
    let saved = sanitized.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| {
            if let Err(msg) = db.validate_config_preset_ref(&sanitized_map)? {
                return Err(mio_db::DbError::Rejected(msg));
            }
            db.put_global_config(&sanitized)
        })
        .await
    {
        Ok(()) => {
            state.event_bus.invalidate(invalidate_scopes::CONFIG, None);
            state.event_bus.invalidate(invalidate_scopes::SESSIONS, None);
            Json(saved).into_response()
        }
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(err) => internal_error(err.to_string()),
    }
}

async fn get_selection(State(state): State<Arc<AppState>>) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(|db| db.get_selection())
        .await
    {
        Ok(sel) => Json(sel).into_response(),
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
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
            state
                .event_bus
                .invalidate(invalidate_scopes::SELECTION, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(err) => internal_error(err.to_string()),
    }
}
