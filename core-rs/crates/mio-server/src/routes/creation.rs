//! 多模态创作（生图 / ComfyUI / 视频任务）与语音（ASR / TTS）HTTP 路由。

use crate::AppState;
use axum::body::Body;
use axum::extract::{Path, State};
use axum::http::header::CONTENT_TYPE;
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use base64::Engine;
use mio_model::invalidate_scopes;
use serde::Deserialize;
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::Arc;

pub fn creation_voice_routes() -> Router<Arc<AppState>> {
    Router::new()
        .route("/images/generate", post(generate_image_route))
        .route("/comfy/submit", post(comfy_submit_route))
        .route("/comfy/tasks/{taskId}", get(comfy_poll_route))
        .route("/videos/tasks", get(list_video_tasks_route))
        .route("/videos/generate", post(generate_video_route))
        .route("/videos/tasks/{taskId}", get(poll_video_route))
        .route("/voice/asr", post(voice_asr_route))
        .route("/voice/tts", post(voice_tts_route))
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ImageGenerateReq {
    prompt: String,
    #[serde(default)]
    model_id: Option<String>,
    #[serde(default)]
    size: Option<String>,
    #[serde(default = "default_one")]
    n: u32,
}

fn default_one() -> u32 {
    1
}

async fn generate_image_route(
    State(state): State<Arc<AppState>>,
    Json(req): Json<ImageGenerateReq>,
) -> Response {
    match state
        .kernel
        .creation()
        .run_generate_image(
            req.model_id.as_deref(),
            &req.prompt,
            req.size.as_deref(),
            req.n,
        )
        .await
    {
        Ok(task) => {
            state.event_bus.invalidate(invalidate_scopes::MEDIA, None);
            (StatusCode::CREATED, Json(task)).into_response()
        }
        Err(e) => (StatusCode::BAD_REQUEST, e).into_response(),
    }
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ComfySubmitReq {
    base_url: String,
    workflow: Value,
    #[serde(default)]
    variables: HashMap<String, String>,
}

async fn comfy_submit_route(
    State(state): State<Arc<AppState>>,
    Json(req): Json<ComfySubmitReq>,
) -> Response {
    match state
        .kernel
        .creation()
        .submit_comfy(&req.base_url, req.workflow, &req.variables)
        .await
    {
        Ok(task) => (StatusCode::ACCEPTED, Json(task)).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, e).into_response(),
    }
}

async fn comfy_poll_route(
    State(state): State<Arc<AppState>>,
    Path(task_id): Path<String>,
) -> Response {
    match state.kernel.creation().poll_comfy_task(&task_id).await {
        Ok(task) => {
            if task.status == "completed" {
                state.event_bus.invalidate(invalidate_scopes::MEDIA, None);
            }
            Json(task).into_response()
        }
        Err(e) => (StatusCode::BAD_REQUEST, e).into_response(),
    }
}

async fn list_video_tasks_route(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.creation().list_tasks(Some("video"))).into_response()
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct VideoGenerateReq {
    prompt: String,
    #[serde(default)]
    model_id: Option<String>,
    #[serde(default)]
    image_url: Option<String>,
    #[serde(default)]
    duration_sec: Option<u32>,
}

async fn generate_video_route(
    State(state): State<Arc<AppState>>,
    Json(req): Json<VideoGenerateReq>,
) -> Response {
    match state
        .kernel
        .creation()
        .submit_video(
            req.model_id.as_deref(),
            &req.prompt,
            req.image_url.as_deref(),
            req.duration_sec,
        )
        .await
    {
        Ok(task) => (StatusCode::ACCEPTED, Json(task)).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, e).into_response(),
    }
}

async fn poll_video_route(
    State(state): State<Arc<AppState>>,
    Path(task_id): Path<String>,
) -> Response {
    match state.kernel.creation().poll_video(&task_id).await {
        Ok(task) => Json(task).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, e).into_response(),
    }
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct VoiceAsrReq {
    #[serde(default)]
    provider_id: Option<String>,
    #[serde(default)]
    model_id: Option<String>,
    base64: String,
    #[serde(default)]
    file_name: String,
    #[serde(default)]
    mime: String,
    #[serde(default)]
    language: Option<String>,
    #[serde(default)]
    prompt: Option<String>,
}

async fn voice_asr_route(
    State(state): State<Arc<AppState>>,
    Json(req): Json<VoiceAsrReq>,
) -> Response {
    let Ok(bytes) = base64::engine::general_purpose::STANDARD.decode(req.base64.trim()) else {
        return (StatusCode::BAD_REQUEST, "Invalid base64 audio payload").into_response();
    };
    match state
        .kernel
        .creation()
        .voice_asr(
            req.provider_id.as_deref(),
            req.model_id.as_deref(),
            &bytes,
            &req.file_name,
            &req.mime,
            req.language.as_deref(),
            req.prompt.as_deref(),
        )
        .await
    {
        Ok(text) => Json(json!({ "text": text })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, e).into_response(),
    }
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct VoiceTtsReq {
    #[serde(default)]
    provider_id: Option<String>,
    #[serde(default)]
    model_id: Option<String>,
    text: String,
    #[serde(default)]
    voice: String,
    #[serde(default)]
    format: String,
}

async fn voice_tts_route(
    State(state): State<Arc<AppState>>,
    Json(req): Json<VoiceTtsReq>,
) -> Response {
    match state
        .kernel
        .creation()
        .voice_tts(
            req.provider_id.as_deref(),
            req.model_id.as_deref(),
            &req.text,
            &req.voice,
            &req.format,
        )
        .await
    {
        Ok((bytes, mime)) => Response::builder()
            .status(StatusCode::OK)
            .header(CONTENT_TYPE, mime)
            .body(Body::from(bytes))
            .unwrap()
            .into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, e).into_response(),
    }
}
