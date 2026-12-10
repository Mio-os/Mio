use crate::{internal_error, not_found, AppState};
use axum::extract::{Path, Query, State};
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, patch, post};
use axum::{Json, Router};
use base64::Engine;
use mio_model::{
    invalidate_scopes, BoolResponseDto, IntValueDto, KnowledgeBase, KnowledgeSearchQueryDto,
    KnowledgeUploadDto, MemoryAppendDto, MemoryCategory, MemoryDeleteDto, MemoryFieldsDto,
    MemoryPinDto, MemoryReorderDto, MemoryReplaceDto, MemoryScope, MemoryScopeType, MemoryWriteDto,
    NameDto, StringValueDto,
};
use serde::Deserialize;
use std::sync::Arc;

pub fn knowledge_memory_routes() -> Router<Arc<AppState>> {
    Router::new()
        // Knowledge Bases & RAG
        .route("/knowledge/bases", get(list_knowledge_bases))
        .route(
            "/knowledge/bases/{id}",
            get(get_knowledge_base)
                .put(put_knowledge_base)
                .delete(delete_knowledge_base),
        )
        .route(
            "/knowledge/bases/{id}/documents",
            get(list_documents).post(upload_document),
        )
        .route("/knowledge/bases/{id}/search", post(search_knowledge_base))
        .route("/knowledge/bases/{id}/rebuild", post(rebuild_knowledge_base))
        .route("/knowledge/bases/{id}/stale-count", get(stale_count))
        .route("/knowledge/documents/{docId}/source", get(read_document_source))
        .route("/knowledge/documents/{docId}/name", patch(rename_document))
        .route("/knowledge/documents/{docId}/retry", post(retry_document))
        .route("/knowledge/documents/{docId}", delete(delete_document))
        // Two-tier Memory (GLOBAL + WORKSPACE)
        .route("/memory/files", get(list_memory_files))
        .route("/memory/file", get(get_memory_file))
        .route("/memory/non-global-scopes", get(list_non_global_scopes))
        .route("/memory/write", post(write_memory_file))
        .route("/memory/replace", post(replace_memory_file))
        .route("/memory/append", post(append_memory_file))
        .route("/memory/fields", post(update_memory_fields))
        .route("/memory/delete", post(delete_memory_file))
        .route("/memory/delete-scope", post(delete_memory_scope))
        .route("/memory/pin", post(pin_memory_file))
        .route("/memory/reorder", post(reorder_memory_files))
        // Session Trace & Prompt Snapshots
        .route("/sessions/{id}/trace", get(read_session_trace))
        .route("/sessions/snapshots/{hash}", get(read_prompt_snapshot))
}

// ── Knowledge Handlers ────────────────────────────────────────────────────────

async fn list_knowledge_bases(State(state): State<Arc<AppState>>) -> Response {
    match state
        .kernel
        .knowledge()
        .run_blocking(|k| k.list_bases())
        .await
    {
        Ok(list) => Json(list).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn get_knowledge_base(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let key = id.clone();
    match state
        .kernel
        .knowledge()
        .run_blocking(move |k| k.get_base(&key))
        .await
    {
        Ok(Some(kb)) => Json(kb).into_response(),
        Ok(None) => not_found(format!("KnowledgeBase '{id}' not found")),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn put_knowledge_base(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(mut kb): Json<KnowledgeBase>,
) -> Response {
    kb.id = id.clone();
    let to_save = kb.clone();
    match state
        .kernel
        .knowledge()
        .run_blocking(move |k| k.upsert_base(&to_save))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::KNOWLEDGE, Some(id));
            Json(kb).into_response()
        }
        Err(e) => internal_error(e.to_string()),
    }
}

async fn delete_knowledge_base(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let key = id.clone();
    match state
        .kernel
        .knowledge()
        .run_blocking(move |k| k.delete_base(&key))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::KNOWLEDGE, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e.to_string()),
    }
}

async fn list_documents(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state
        .kernel
        .knowledge()
        .run_blocking(move |k| k.list_documents(&id))
        .await
    {
        Ok(docs) => Json(docs).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn upload_document(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<KnowledgeUploadDto>,
) -> Response {
    let Ok(bytes) = base64::engine::general_purpose::STANDARD.decode(body.base64.trim()) else {
        return (StatusCode::BAD_REQUEST, "Invalid base64 payload").into_response();
    };
    let kb_id = id.clone();
    match state
        .kernel
        .knowledge()
        .run_blocking(move |k| k.import_document(&kb_id, &body.file_name, &body.mime, &bytes))
        .await
    {
        Ok(_) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::KNOWLEDGE, Some(id));
            (StatusCode::CREATED, Json(BoolResponseDto { ok: true })).into_response()
        }
        Err(e) => internal_error(e.to_string()),
    }
}

async fn search_knowledge_base(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(body): Json<KnowledgeSearchQueryDto>,
) -> Response {
    match state
        .kernel
        .knowledge()
        .run_blocking(move |k| k.search(&id, &body.query, None))
        .await
    {
        Ok(result) => Json(result).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn rebuild_knowledge_base(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    let key = id.clone();
    match state
        .kernel
        .knowledge()
        .run_blocking(move |k| k.rebuild_base(&key))
        .await
    {
        Ok(_) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::KNOWLEDGE, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e.to_string()),
    }
}

async fn stale_count(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state
        .kernel
        .knowledge()
        .run_blocking(move |k| k.stale_count(&id))
        .await
    {
        Ok(count) => Json(IntValueDto { value: count }).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn read_document_source(
    State(state): State<Arc<AppState>>,
    Path(doc_id): Path<String>,
) -> Response {
    let key = doc_id.clone();
    match state
        .kernel
        .knowledge()
        .run_blocking(move |k| k.read_document_source(&key))
        .await
    {
        Ok(Some(src)) => Json(src).into_response(),
        Ok(None) => not_found(format!("Document '{doc_id}' not found")),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn rename_document(
    State(state): State<Arc<AppState>>,
    Path(doc_id): Path<String>,
    Json(body): Json<NameDto>,
) -> Response {
    match state
        .kernel
        .knowledge()
        .run_blocking(move |k| k.rename_document(&doc_id, &body.name))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::KNOWLEDGE, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e.to_string()),
    }
}

async fn retry_document(
    State(state): State<Arc<AppState>>,
    Path(doc_id): Path<String>,
) -> Response {
    match state
        .kernel
        .knowledge()
        .run_blocking(move |k| k.retry_document(&doc_id))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::KNOWLEDGE, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e.to_string()),
    }
}

async fn delete_document(
    State(state): State<Arc<AppState>>,
    Path(doc_id): Path<String>,
) -> Response {
    match state
        .kernel
        .knowledge()
        .run_blocking(move |k| k.delete_document(&doc_id))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::KNOWLEDGE, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e.to_string()),
    }
}

// ── Memory Handlers ───────────────────────────────────────────────────────────

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct MemoryScopeQuery {
    scope_type: Option<String>,
    scope_id: Option<String>,
    category: Option<String>,
    name: Option<String>,
}

fn scope_from_query(q: &MemoryScopeQuery) -> MemoryScope {
    let st = q
        .scope_type
        .as_deref()
        .map(MemoryScopeType::parse_db)
        .unwrap_or(MemoryScopeType::Global);
    MemoryScope {
        scope_type: st,
        id: q.scope_id.clone().unwrap_or_default(),
    }
    .normalized()
}

async fn list_memory_files(
    State(state): State<Arc<AppState>>,
    Query(q): Query<MemoryScopeQuery>,
) -> Response {
    let scope = scope_from_query(&q);
    match state
        .kernel
        .memory()
        .run_blocking(move |m| m.get_files(&scope))
        .await
    {
        Ok(files) => Json(files).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn get_memory_file(
    State(state): State<Arc<AppState>>,
    Query(q): Query<MemoryScopeQuery>,
) -> Response {
    let scope = scope_from_query(&q);
    let cat = q
        .category
        .as_deref()
        .map(MemoryCategory::parse_db)
        .unwrap_or(MemoryCategory::Comprehensive);
    let name = q.name.unwrap_or_default();
    let key_name = name.clone();
    match state
        .kernel
        .memory()
        .run_blocking(move |m| m.get_file(&scope, cat, &key_name))
        .await
    {
        Ok(Some(file)) => Json(file).into_response(),
        Ok(None) => not_found(format!("Memory file '{name}' not found")),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn list_non_global_scopes(State(state): State<Arc<AppState>>) -> Response {
    match state
        .kernel
        .memory()
        .run_blocking(|m| m.list_non_global_scopes())
        .await
    {
        Ok(scopes) => Json(scopes).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn write_memory_file(
    State(state): State<Arc<AppState>>,
    Json(body): Json<MemoryWriteDto>,
) -> Response {
    let scope_id = body.scope.id.clone();
    match state
        .kernel
        .memory()
        .run_blocking(move |m| {
            m.write_file(
                &body.scope,
                body.category,
                &body.name,
                &body.content,
                body.if_version.as_deref(),
            )
        })
        .await
    {
        Ok(res) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MEMORY, Some(scope_id));
            Json(res).into_response()
        }
        Err(e) => internal_error(e.to_string()),
    }
}

async fn replace_memory_file(
    State(state): State<Arc<AppState>>,
    Json(body): Json<MemoryReplaceDto>,
) -> Response {
    let scope_id = body.scope.id.clone();
    match state
        .kernel
        .memory()
        .run_blocking(move |m| {
            m.replace_in_file(
                &body.scope,
                body.category,
                &body.name,
                &body.old_str,
                &body.new_str,
                body.if_version.as_deref(),
            )
        })
        .await
    {
        Ok(res) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MEMORY, Some(scope_id));
            Json(res).into_response()
        }
        Err(e) => internal_error(e.to_string()),
    }
}

async fn append_memory_file(
    State(state): State<Arc<AppState>>,
    Json(body): Json<MemoryAppendDto>,
) -> Response {
    let scope_id = body.scope.id.clone();
    match state
        .kernel
        .memory()
        .run_blocking(move |m| {
            m.append_to_file(
                &body.scope,
                body.category,
                &body.name,
                &body.line,
                body.if_version.as_deref(),
            )
        })
        .await
    {
        Ok(res) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MEMORY, Some(scope_id));
            Json(res).into_response()
        }
        Err(e) => internal_error(e.to_string()),
    }
}

async fn update_memory_fields(
    State(state): State<Arc<AppState>>,
    Json(body): Json<MemoryFieldsDto>,
) -> Response {
    let scope_id = body.scope.id.clone();
    match state
        .kernel
        .memory()
        .run_blocking(move |m| {
            m.update_file_fields(
                &body.scope,
                body.category,
                &body.name,
                &body.new_name,
                &body.description,
                &body.aliases,
                &body.body,
            )
        })
        .await
    {
        Ok(res) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MEMORY, Some(scope_id));
            Json(res).into_response()
        }
        Err(e) => internal_error(e.to_string()),
    }
}

async fn delete_memory_file(
    State(state): State<Arc<AppState>>,
    Json(body): Json<MemoryDeleteDto>,
) -> Response {
    let scope_id = body.scope.id.clone();
    match state
        .kernel
        .memory()
        .run_blocking(move |m| {
            m.delete_file(
                &body.scope,
                body.category,
                &body.name,
                body.if_version.as_deref(),
            )
        })
        .await
    {
        Ok(res) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MEMORY, Some(scope_id));
            Json(res).into_response()
        }
        Err(e) => internal_error(e.to_string()),
    }
}

async fn delete_memory_scope(
    State(state): State<Arc<AppState>>,
    Json(scope): Json<MemoryScope>,
) -> Response {
    let scope_id = scope.id.clone();
    match state
        .kernel
        .memory()
        .run_blocking(move |m| m.delete_scope_files(&scope))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MEMORY, Some(scope_id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e.to_string()),
    }
}

async fn pin_memory_file(
    State(state): State<Arc<AppState>>,
    Json(body): Json<MemoryPinDto>,
) -> Response {
    let scope_id = body.scope.id.clone();
    match state
        .kernel
        .memory()
        .run_blocking(move |m| m.set_pinned(&body.scope, body.category, &body.name, body.pinned))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MEMORY, Some(scope_id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e.to_string()),
    }
}

async fn reorder_memory_files(
    State(state): State<Arc<AppState>>,
    Json(body): Json<MemoryReorderDto>,
) -> Response {
    let scope_id = body.scope.id.clone();
    match state
        .kernel
        .memory()
        .run_blocking(move |m| m.reorder(&body.scope, body.category, &body.ordered_names))
        .await
    {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MEMORY, Some(scope_id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => internal_error(e.to_string()),
    }
}

// ── Session Trace & Prompt Snapshots ──────────────────────────────────────────

#[derive(Debug, Deserialize)]
struct TraceQuery {
    #[serde(default = "default_trace_limit")]
    limit: usize,
}

fn default_trace_limit() -> usize {
    100
}

async fn read_session_trace(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Query(q): Query<TraceQuery>,
) -> Response {
    let trace = state.kernel.trace().clone();
    let events = tokio::task::spawn_blocking(move || trace.read_tail(&id, q.limit))
        .await
        .unwrap_or_default();
    Json(events).into_response()
}

async fn read_prompt_snapshot(
    State(state): State<Arc<AppState>>,
    Path(hash): Path<String>,
) -> Response {
    let trace = state.kernel.trace().clone();
    let key = hash.clone();
    let snap = tokio::task::spawn_blocking(move || trace.read_snapshot(&key))
        .await
        .ok()
        .flatten();
    match snap {
        Some(text) => Json(StringValueDto { value: text }).into_response(),
        None => not_found(format!("Prompt snapshot '{hash}' not found")),
    }
}
