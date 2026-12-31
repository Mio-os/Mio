use crate::{bad_request, internal_error, not_found, AppState};
use axum::extract::{Path, Query, State};
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, patch};
use axum::{Json, Router};
use mio_model::{
    invalidate_scopes, BoolResponseDto, NameDto, RegexScript, StringValueDto, TavernPreset,
};
use serde::Deserialize;
use std::sync::Arc;

pub fn asset_routes() -> Router<Arc<AppState>> {
    Router::new()
        // Presets
        .route("/presets", get(list_presets))
        .route(
            "/presets/{id}",
            get(get_preset).put(put_preset).delete(delete_preset),
        )
        // Regex scripts
        .route("/regex", get(list_regex_scripts))
        .route(
            "/regex/{id}",
            get(get_regex_script)
                .put(put_regex_script)
                .delete(delete_regex_script),
        )
        // Regex groups
        .route("/regex-groups", get(list_regex_groups).post(create_regex_group))
        .route("/regex-groups/{id}/name", patch(rename_regex_group))
        .route("/regex-groups/{id}", delete(delete_regex_group))
}

async fn list_presets(State(state): State<Arc<AppState>>) -> Response {
    match state.kernel.db().run_blocking(|db| db.list_presets()).await {
        Ok(list) => Json(list).into_response(),
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn get_preset(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let key = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.get_preset(&key))
        .await
    {
        Ok(Some(item)) => Json(item).into_response(),
        Ok(None) => not_found(format!("Preset '{id}' not found")),
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn put_preset(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(mut preset): Json<TavernPreset>,
) -> Response {
    preset.id = id.clone();
    let to_save = preset.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.upsert_preset(&to_save))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::PRESETS, Some(id));
            Json(preset).into_response()
        }
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn delete_preset(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let key = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.delete_preset(&key))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::PRESETS, Some(id));
            state
                .event_bus
                .invalidate(invalidate_scopes::CONFIG, None);
            state
                .event_bus
                .invalidate(invalidate_scopes::SESSIONS, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(e) => internal_error(e.to_string()),
    }
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct RegexListQuery {
    assistant_id: Option<String>,
    group_id: Option<String>,
}

async fn list_regex_scripts(
    State(state): State<Arc<AppState>>,
    Query(q): Query<RegexListQuery>,
) -> Response {
    let res = state
        .kernel
        .db()
        .run_blocking(move |db| {
            if let Some(aid) = q.assistant_id.filter(|s| !s.trim().is_empty()) {
                db.list_private_regex_scripts(&aid)
            } else if let Some(gid) = q.group_id.filter(|s| !s.trim().is_empty()) {
                db.list_regex_scripts_by_group(&gid)
            } else {
                db.list_global_regex_scripts()
            }
        })
        .await;
    match res {
        Ok(list) => Json(list).into_response(),
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn get_regex_script(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let key = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.get_regex_script(&key))
        .await
    {
        Ok(Some(item)) => Json(item).into_response(),
        Ok(None) => not_found(format!("Regex '{id}' not found")),
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn put_regex_script(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(mut script): Json<RegexScript>,
) -> Response {
    let trimmed_name = script.name.trim();
    if trimmed_name.is_empty() {
        return bad_request("请填写显示正则名称");
    }
    if let Err(msg) = mio_kernel::validate_regex_pattern(&script.find_regex) {
        return bad_request(msg);
    }
    script.id = id.clone();
    script.name = trimmed_name.to_string();
    script.group_id = script
        .group_id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned);
    let to_save = script.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.upsert_regex_script(&to_save))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::REGEX, Some(id));
            Json(script).into_response()
        }
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn delete_regex_script(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let key = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.delete_regex_script(&key))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::REGEX, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn list_regex_groups(State(state): State<Arc<AppState>>) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(|db| db.list_regex_groups())
        .await
    {
        Ok(list) => Json(list).into_response(),
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(e) => internal_error(e.to_string()),
    }
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct CreateRegexGroupDto {
    name: String,
    #[serde(default)]
    owner_assistant_id: Option<String>,
}

async fn create_regex_group(
    State(state): State<Arc<AppState>>,
    Json(body): Json<CreateRegexGroupDto>,
) -> Response {
    match state
        .kernel
        .db()
        .run_blocking(move |db| {
            let owner = body
                .owner_assistant_id
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty());
            db.create_regex_group(&body.name, owner)
        })
        .await
    {
        Ok(id) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::REGEX, Some(id.clone()));
            (StatusCode::CREATED, Json(StringValueDto::some(id))).into_response()
        }
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn rename_regex_group(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<NameDto>,
) -> Response {
    let key = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.rename_regex_group(&key, &body.name))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::REGEX, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn delete_regex_group(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let key = id.clone();
    match state
        .kernel
        .db()
        .run_blocking(move |db| db.delete_regex_group(&key))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::REGEX, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(mio_db::DbError::Rejected(msg)) => bad_request(msg),
        Err(e) => internal_error(e.to_string()),
    }
}
