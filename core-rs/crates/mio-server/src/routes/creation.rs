//! 语音（ASR / TTS / Gemini）与多模态创作（生图 / ComfyUI / 视频）HTTP 路由。
//! 严格对齐 JVM `VoiceAndCreationRoutes.kt` 全部 33 个路由与 JSON `ApiError` 口径。

use crate::{bad_request, not_found, AppState};
use axum::extract::{Path, Query, State};
use axum::http::header::{CONTENT_SECURITY_POLICY, CONTENT_TYPE, X_CONTENT_TYPE_OPTIONS};
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, post};
use axum::{Json, Router};
use base64::Engine;
use mio_model::{
    invalidate_scopes, AdvancedImageAccessDto, AdvancedImageGenRequestDto, ApiError,
    AsrTranscribeRequestDto, BoolResponseDto, ComfyDefinitionsRequestDto, ComfyImageJobSubmitDto,
    ComfyProfileTestRequestDto, GeminiVoiceReplicateRequestDto, GeminiVoicesListRequestDto,
    SimpleImageGenRequestDto, StringValueDto, TtsSynthesizeRequestDto, VideoAccessDto,
    VideoSubmitDto,
};
use serde::Deserialize;
use serde_json::Value;
use std::sync::Arc;

pub fn creation_voice_routes() -> Router<Arc<AppState>> {
    Router::new()
        // ── Voice (7 routes) ──────────────────────────────────────────────────
        .route(
            "/voice/profiles",
            get(list_voice_profiles).put(save_voice_profiles),
        )
        .route("/voice/asr/transcribe", post(asr_transcribe))
        .route("/voice/tts/synthesize", post(tts_synthesize))
        .route("/voice/tts/stream-pcm", post(tts_stream_pcm))
        .route("/voice/gemini/list", post(gemini_list_voices))
        .route("/voice/gemini/replicate", post(gemini_replicate_voice))
        // ── Image Profiles & Simple/Advanced Image Gen (6 routes) ─────────────
        .route(
            "/creation/image-profiles",
            get(list_image_profiles).put(save_image_profile),
        )
        .route(
            "/creation/image-profiles/{id}/access",
            get(get_image_profile_access),
        )
        .route("/creation/image-profiles/{id}", delete(delete_image_profile))
        .route("/creation/image/simple", post(generate_simple_image))
        .route("/creation/image/advanced", post(generate_advanced_image))
        // ── ComfyUI Definitions / Verify / Jobs (6 routes) ────────────────────
        .route("/creation/comfy/definitions", post(comfy_definitions))
        .route("/creation/comfy/verify", post(comfy_verify))
        .route("/creation/comfy/jobs", get(list_comfy_jobs))
        .route("/creation/comfy/jobs/submit", post(submit_comfy_job))
        .route("/creation/comfy/jobs/{id}", get(get_comfy_job))
        .route("/creation/comfy/jobs/{id}/resume", post(resume_comfy_job))
        // ── Video Profiles (4 routes) ─────────────────────────────────────────
        .route(
            "/creation/video-profiles",
            get(list_video_profiles).put(save_video_profile),
        )
        .route(
            "/creation/video-profiles/{id}/access",
            get(get_video_profile_access),
        )
        .route("/creation/video-profiles/{id}", delete(delete_video_profile))
        // ── Video Tasks (10 routes) ───────────────────────────────────────────
        .route("/creation/videos", get(list_video_tasks))
        .route(
            "/creation/videos/profiles/{profileId}/offer",
            get(get_video_profile_offer),
        )
        .route(
            "/creation/videos/profiles/{profileId}/workflow",
            get(get_video_profile_workflow),
        )
        .route("/creation/videos/submit", post(submit_video_task))
        .route(
            "/creation/videos/{id}",
            get(get_video_task).delete(delete_video_task),
        )
        .route("/creation/videos/{id}/find", get(find_video_task))
        .route("/creation/videos/{id}/stop", post(stop_video_task))
        .route("/creation/videos/{id}/resume", post(resume_video_task))
        .route("/creation/videos/{id}/file", get(get_video_task_file))
}

fn bad_gateway(code: &str, msg: impl Into<String>) -> Response {
    (StatusCode::BAD_GATEWAY, Json(ApiError::new(code, msg))).into_response()
}

fn bad_request_code(code: &str, msg: impl Into<String>) -> Response {
    (StatusCode::BAD_REQUEST, Json(ApiError::new(code, msg))).into_response()
}

#[derive(Debug, Deserialize)]
struct OwnerQuery {
    #[serde(default)]
    owner: String,
}

// ── Voice Handlers ────────────────────────────────────────────────────────────

async fn list_voice_profiles(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.creation_profiles().list_voice_profiles()).into_response()
}

async fn save_voice_profiles(
    State(state): State<Arc<AppState>>,
    Json(list): Json<Vec<Value>>,
) -> Response {
    match state.kernel.creation_profiles().save_voice_profiles(list) {
        Ok(()) => {
            state.event_bus.invalidate(invalidate_scopes::VOICE, None);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => bad_request(e),
    }
}

async fn asr_transcribe(
    State(state): State<Arc<AppState>>,
    Json(body): Json<AsrTranscribeRequestDto>,
) -> Response {
    let Ok(audio) = base64::engine::general_purpose::STANDARD.decode(body.audio_base64.trim())
    else {
        return bad_request("Invalid audioBase64 payload");
    };
    match state
        .kernel
        .creation_profiles()
        .transcribe_asr(
            &body.provider,
            &body.model_name,
            &audio,
            &body.file_name,
            &body.language,
            &body.prompt,
            &body.protocol,
        )
        .await
    {
        Ok(text) => Json(StringValueDto::some(text)).into_response(),
        Err(e) => bad_gateway("ASR_FAILED", e),
    }
}

async fn tts_synthesize(
    State(state): State<Arc<AppState>>,
    Json(body): Json<TtsSynthesizeRequestDto>,
) -> Response {
    match state
        .kernel
        .creation_profiles()
        .synthesize_tts(
            &body.provider,
            &body.model_name,
            &body.voice,
            &body.text,
            &body.response_format,
            &body.protocol,
            &body.instruction,
        )
        .await
    {
        Ok(bytes) => ([(CONTENT_TYPE, "application/octet-stream")], bytes).into_response(),
        Err(e) => bad_gateway("TTS_FAILED", e),
    }
}

async fn tts_stream_pcm(
    State(state): State<Arc<AppState>>,
    Json(body): Json<TtsSynthesizeRequestDto>,
) -> Response {
    match state
        .kernel
        .creation_profiles()
        .stream_tts_pcm(
            &body.provider,
            &body.model_name,
            &body.voice,
            &body.text,
            &body.protocol,
            &body.instruction,
        )
        .await
    {
        Ok(rx) => {
            let stream = futures_util::stream::unfold(rx, |mut r| async move {
                r.recv().await.map(|item| {
                    let mapped = item.map_err(std::io::Error::other);
                    (mapped, r)
                })
            });
            (
                [(CONTENT_TYPE, "application/octet-stream")],
                axum::body::Body::from_stream(stream),
            )
                .into_response()
        }
        Err(e) => bad_gateway("TTS_FAILED", e),
    }
}

async fn gemini_list_voices(
    State(state): State<Arc<AppState>>,
    Json(body): Json<GeminiVoicesListRequestDto>,
) -> Response {
    match state
        .kernel
        .creation_profiles()
        .list_gemini_voices(&body.profile)
        .await
    {
        Ok(list) => Json(list).into_response(),
        Err(e) => bad_gateway("GEMINI_VOICES_FAILED", e),
    }
}

async fn gemini_replicate_voice(
    State(state): State<Arc<AppState>>,
    Json(body): Json<GeminiVoiceReplicateRequestDto>,
) -> Response {
    let dec = base64::engine::general_purpose::STANDARD;
    let Ok(sample) = dec.decode(body.sample_base64.trim()) else {
        return bad_request("Invalid sampleBase64 payload");
    };
    let Ok(consent) = dec.decode(body.consent_base64.trim()) else {
        return bad_request("Invalid consentBase64 payload");
    };
    match state
        .kernel
        .creation_profiles()
        .replicate_gemini_voice(&body.profile, &body.name, &sample, &consent)
        .await
    {
        Ok(created) => Json(created).into_response(),
        Err(mio_kernel::creation_http::GeminiReplicateError::Unconfirmed) => (
            StatusCode::ACCEPTED,
            Json(ApiError::new(
                "VOICE_UNCONFIRMED",
                "复刻结果未知，请先获取云端音色并核对",
            )),
        )
            .into_response(),
        Err(mio_kernel::creation_http::GeminiReplicateError::Failed(e)) => {
            bad_gateway("GEMINI_REPLICATE_FAILED", e)
        }
    }
}

// ── Image Profile & Gen Handlers ──────────────────────────────────────────────

async fn list_image_profiles(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.creation_profiles().list_image_profiles()).into_response()
}

async fn get_image_profile_access(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state.kernel.creation_profiles().get_image_profile_access(&id) {
        Some(access) => Json(access).into_response(),
        None => not_found(format!("Image profile '{id}' not found")),
    }
}

async fn save_image_profile(
    State(state): State<Arc<AppState>>,
    Json(body): Json<AdvancedImageAccessDto>,
) -> Response {
    let pid = body
        .profile
        .get("id")
        .and_then(Value::as_str)
        .map(ToString::to_string);
    match state.kernel.creation_profiles().save_image_profile(body) {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::IMAGE_GEN, pid);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => bad_request(e),
    }
}

async fn delete_image_profile(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state.kernel.creation_profiles().delete_image_profile(&id) {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::IMAGE_GEN, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => bad_request(e),
    }
}

async fn generate_simple_image(
    State(state): State<Arc<AppState>>,
    Json(body): Json<SimpleImageGenRequestDto>,
) -> Response {
    match state
        .kernel
        .creation_profiles()
        .generate_simple_image_bytes(&body.provider, &body.model_name, &body.prompt)
        .await
    {
        Ok(bytes) => {
            state.event_bus.invalidate(invalidate_scopes::MEDIA, None);
            ([(CONTENT_TYPE, "application/octet-stream")], bytes).into_response()
        }
        Err(e) => bad_gateway("IMAGE_GEN_FAILED", e),
    }
}

async fn generate_advanced_image(
    State(state): State<Arc<AppState>>,
    Json(body): Json<AdvancedImageGenRequestDto>,
) -> Response {
    match state
        .kernel
        .creation_profiles()
        .generate_advanced_image_bytes(&body.profile, &body.api_key, &body.prompt, &body.aspect_ratio)
        .await
    {
        Ok(bytes) => {
            state.event_bus.invalidate(invalidate_scopes::MEDIA, None);
            ([(CONTENT_TYPE, "application/octet-stream")], bytes).into_response()
        }
        Err(e) => bad_gateway("ADV_IMAGE_GEN_FAILED", e),
    }
}

// ── ComfyUI Handlers ──────────────────────────────────────────────────────────

async fn comfy_definitions(
    State(state): State<Arc<AppState>>,
    Json(body): Json<ComfyDefinitionsRequestDto>,
) -> Response {
    match state
        .kernel
        .creation_profiles()
        .fetch_comfy_definitions(&body.base, &body.key)
        .await
    {
        Ok(map) => Json(map).into_response(),
        Err(e) => bad_gateway("COMFY_DEFS_FAILED", e),
    }
}

async fn comfy_verify(
    State(state): State<Arc<AppState>>,
    Json(body): Json<ComfyProfileTestRequestDto>,
) -> Response {
    match state
        .kernel
        .creation_profiles()
        .verify_comfy_workflow(&body.base, &body.key, &body.graph)
        .await
    {
        Ok(msg) => Json(StringValueDto::some(msg)).into_response(),
        Err(e) => bad_request_code("COMFY_VERIFY_FAILED", e),
    }
}

async fn list_comfy_jobs(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.creation_profiles().list_comfy_jobs()).into_response()
}

async fn submit_comfy_job(
    State(state): State<Arc<AppState>>,
    Json(body): Json<ComfyImageJobSubmitDto>,
) -> Response {
    match state.kernel.creation_profiles().submit_comfy_job(body).await {
        Ok(created) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::IMAGE_GEN, Some(created.id.clone()));
            Json(created).into_response()
        }
        Err(e) => bad_request_code("COMFY_JOB_FAILED", e),
    }
}

async fn get_comfy_job(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Query(query): Query<OwnerQuery>,
) -> Response {
    match state
        .kernel
        .creation_profiles()
        .get_comfy_job(&id, &query.owner)
    {
        Some(job) => Json(job).into_response(),
        None => not_found(format!("Image job '{id}' not found")),
    }
}

async fn resume_comfy_job(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Query(query): Query<OwnerQuery>,
) -> Response {
    state
        .kernel
        .creation_profiles()
        .resume_comfy_job(&id, &query.owner);
    state
        .event_bus
        .invalidate(invalidate_scopes::IMAGE_GEN, Some(id));
    Json(BoolResponseDto { ok: true }).into_response()
}

// ── Video Profile & Task Handlers ─────────────────────────────────────────────

async fn list_video_profiles(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.creation_profiles().list_video_profiles()).into_response()
}

async fn get_video_profile_access(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state.kernel.creation_profiles().get_video_profile_access(&id) {
        Some(access) => Json(access).into_response(),
        None => not_found(format!("Video profile '{id}' not found")),
    }
}

async fn save_video_profile(
    State(state): State<Arc<AppState>>,
    Json(body): Json<VideoAccessDto>,
) -> Response {
    let pid = body
        .profile
        .get("id")
        .and_then(Value::as_str)
        .map(ToString::to_string);
    match state.kernel.creation_profiles().save_video_profile(body) {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::VIDEO_GEN, pid);
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => bad_request(e),
    }
}

async fn delete_video_profile(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state.kernel.creation_profiles().delete_video_profile(&id) {
        Ok(()) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::VIDEO_GEN, Some(id));
            Json(BoolResponseDto { ok: true }).into_response()
        }
        Err(e) => bad_request(e),
    }
}

async fn list_video_tasks(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.creation_profiles().list_video_tasks()).into_response()
}

async fn get_video_profile_offer(
    State(state): State<Arc<AppState>>,
    Path(profile_id): Path<String>,
) -> Response {
    match state
        .kernel
        .creation_profiles()
        .video_profile_offer(&profile_id)
    {
        Some(offer) => Json(offer).into_response(),
        None => not_found("Offer not found"),
    }
}

async fn get_video_profile_workflow(
    State(state): State<Arc<AppState>>,
    Path(profile_id): Path<String>,
) -> Response {
    match state
        .kernel
        .creation_profiles()
        .video_profile_workflow(&profile_id)
    {
        Some(wf) => Json(wf).into_response(),
        None => not_found("Workflow not found"),
    }
}

async fn submit_video_task(
    State(state): State<Arc<AppState>>,
    Json(body): Json<VideoSubmitDto>,
) -> Response {
    match state.kernel.creation_profiles().submit_video_task(body) {
        Ok(created) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::VIDEO_GEN, Some(created.id.clone()));
            Json(created).into_response()
        }
        Err(e) => bad_request_code("VIDEO_SUBMIT_FAILED", e),
    }
}

async fn get_video_task(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state.kernel.creation_profiles().get_video_task(&id) {
        Some(task) => Json(task).into_response(),
        None => not_found(format!("Video task '{id}' not found")),
    }
}

async fn find_video_task(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Query(query): Query<OwnerQuery>,
) -> Response {
    match state
        .kernel
        .creation_profiles()
        .find_video_task(&id, &query.owner)
    {
        Some(task) => Json(task).into_response(),
        None => not_found(format!("Video task '{id}' not found")),
    }
}

async fn stop_video_task(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    if state.kernel.creation_profiles().stop_video_task(&id) {
        state
            .event_bus
            .invalidate(invalidate_scopes::VIDEO_GEN, Some(id));
    }
    Json(BoolResponseDto { ok: true }).into_response()
}

async fn resume_video_task(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    state.kernel.creation_profiles().resume_video_task(&id);
    state
        .event_bus
        .invalidate(invalidate_scopes::VIDEO_GEN, Some(id));
    Json(BoolResponseDto { ok: true }).into_response()
}

async fn delete_video_task(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    state.kernel.creation_profiles().delete_video_task(&id);
    state
        .event_bus
        .invalidate(invalidate_scopes::VIDEO_GEN, Some(id));
    Json(BoolResponseDto { ok: true }).into_response()
}

async fn get_video_task_file(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    headers: axum::http::HeaderMap,
) -> Response {
    if state.kernel.creation_profiles().get_video_task(&id).is_none() {
        return not_found(format!("Video task '{id}' not found"));
    }
    let Some(path) = state.kernel.creation_profiles().video_file_path(&id) else {
        return not_found("Video file not ready");
    };
    let Ok(meta) = tokio::fs::metadata(&path).await else {
        return not_found("Video file not ready");
    };
    let total_len = meta.len();
    if let Some(range_raw) = headers
        .get(axum::http::header::RANGE)
        .and_then(|v| v.to_str().ok())
        .and_then(|s| s.strip_prefix("bytes="))
    {
        let first = range_raw.split(',').next().unwrap_or("").trim();
        let parsed = if let Some((s, e)) = first.split_once('-') {
            if s.is_empty() {
                e.parse::<u64>()
                    .ok()
                    .filter(|&n| n > 0 && total_len > 0)
                    .map(|n| (total_len.saturating_sub(n), total_len - 1))
            } else if let Ok(start) = s.parse::<u64>() {
                if start >= total_len {
                    None
                } else if e.is_empty() {
                    Some((start, total_len - 1))
                } else {
                    e.parse::<u64>()
                        .ok()
                        .filter(|&end| end >= start)
                        .map(|end| (start, end.min(total_len - 1)))
                }
            } else {
                None
            }
        } else {
            None
        };
        let Some((start, end)) = parsed else {
            return axum::response::Response::builder()
                .status(StatusCode::RANGE_NOT_SATISFIABLE)
                .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
                .header(
                    CONTENT_SECURITY_POLICY,
                    crate::routes::files::FILE_RAW_CSP_HEADER,
                )
                .header(axum::http::header::ACCEPT_RANGES, "bytes")
                .header(
                    axum::http::header::CONTENT_RANGE,
                    format!("bytes */{total_len}"),
                )
                .body(axum::body::Body::empty())
                .unwrap()
                .into_response();
        };
        let len = (end - start + 1) as usize;
        let path_c = path.clone();
        return match tokio::task::spawn_blocking(move || -> std::io::Result<Vec<u8>> {
            use std::io::{Read, Seek, SeekFrom};
            let mut f = std::fs::File::open(path_c)?;
            f.seek(SeekFrom::Start(start))?;
            let mut buf = vec![0u8; len];
            f.read_exact(&mut buf)?;
            Ok(buf)
        })
        .await
        {
            Ok(Ok(buf)) => axum::response::Response::builder()
                .status(StatusCode::PARTIAL_CONTENT)
                .header(CONTENT_TYPE, "video/mp4")
                .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
                .header(
                    CONTENT_SECURITY_POLICY,
                    crate::routes::files::FILE_RAW_CSP_HEADER,
                )
                .header(axum::http::header::ACCEPT_RANGES, "bytes")
                .header(
                    axum::http::header::CONTENT_RANGE,
                    format!("bytes {start}-{end}/{total_len}"),
                )
                .header(axum::http::header::CONTENT_LENGTH, buf.len().to_string())
                .body(axum::body::Body::from(buf))
                .unwrap()
                .into_response(),
            _ => not_found("Video file not ready"),
        };
    }
    match tokio::fs::read(&path).await {
        Ok(bytes) => axum::response::Response::builder()
            .status(StatusCode::OK)
            .header(CONTENT_TYPE, "video/mp4")
            .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
            .header(
                CONTENT_SECURITY_POLICY,
                crate::routes::files::FILE_RAW_CSP_HEADER,
            )
            .header(axum::http::header::ACCEPT_RANGES, "bytes")
            .header(axum::http::header::CONTENT_LENGTH, bytes.len().to_string())
            .body(axum::body::Body::from(bytes))
            .unwrap()
            .into_response(),
        Err(_) => not_found("Video file not ready"),
    }
}
