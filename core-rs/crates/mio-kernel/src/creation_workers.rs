//! 视频生成与 ComfyUI 后台异步轮询执行器 + 媒体配置静态密钥加解密辅助。

use crate::media::MediaStore;
use crate::r2_media::R2MediaStore;
use crate::runner::now_epoch_ms;
use mio_db::{ApiKeyCipher, MioDb};
use mio_llm::multimodal::{
    comfy_poll_history_auth, download_media_bytes, poll_video_task, submit_video_task,
};
use mio_llm::LlmClient;
use mio_model::{
    invalidate_scopes, ComfyImageJobDto, ImageCreationMode, ImageCreationOrigin,
    ImageCreationSource, Provider, ProviderKind, ProviderType, ServerEvent, VideoAccessDto,
    VideoTaskDto,
};
use serde_json::Value;
use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::sync::broadcast;
use tokio_util::sync::CancellationToken;

/// 递归加密 JSON 载荷中的敏感凭据字段（`apiKey` / `secret` / `token`）。
pub fn encrypt_profile_value(cipher: &ApiKeyCipher, val: &mut Value) {
    transform_secret_fields(val, &|s| cipher.encrypt(s));
}

/// 递归解密 JSON 载荷中的敏感凭据字段（兼容老明文，绝不破坏读取）。
pub fn decrypt_profile_value(cipher: &ApiKeyCipher, val: &mut Value) {
    transform_secret_fields(val, &|s| cipher.decrypt(s));
}

fn transform_secret_fields(val: &mut Value, f: &dyn Fn(&str) -> String) {
    match val {
        Value::Object(map) => {
            for (k, v) in map.iter_mut() {
                if matches!(k.as_str(), "apiKey" | "api_key" | "secret" | "token") {
                    if let Some(s) = v.as_str() {
                        if !s.trim().is_empty() {
                            *v = Value::String(f(s));
                        }
                    }
                } else {
                    transform_secret_fields(v, f);
                }
            }
        }
        Value::Array(arr) => {
            for item in arr.iter_mut() {
                transform_secret_fields(item, f);
            }
        }
        _ => {}
    }
}

/// 从 `VideoAccessDto` 提取用于调用多模态视频接口的 `(Provider, model_wire_id)`。
pub fn build_video_provider(access: &VideoAccessDto) -> Result<(Provider, String), String> {
    let p = &access.profile;
    let base_url = ["baseUrl", "endpoint"]
        .iter()
        .find_map(|k| p.get(*k).and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty()))
        .unwrap_or("")
        .to_string();
    if base_url.is_empty() {
        return Err("视频配置缺少有效的 baseUrl / endpoint".to_string());
    }
    let model_wire_id = ["wireId", "model", "modelId"]
        .iter()
        .find_map(|k| p.get(*k).and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty()))
        .unwrap_or("sora-2")
        .to_string();
    let api_key = if !access.api_key.trim().is_empty() {
        access.api_key.trim().to_string()
    } else {
        p.get("apiKey")
            .and_then(Value::as_str)
            .unwrap_or("")
            .trim()
            .to_string()
    };
    let path = p
        .get("path")
        .and_then(Value::as_str)
        .unwrap_or("")
        .to_string();
    let ptype_raw = p
        .get("protocol")
        .or_else(|| p.get("type"))
        .and_then(Value::as_str)
        .unwrap_or("OpenAI");
    let provider_type = if ptype_raw.to_ascii_lowercase().contains("google")
        || ptype_raw.to_ascii_lowercase().contains("gemini")
    {
        ProviderType::Google
    } else {
        ProviderType::OpenAI
    };
    let provider = Provider {
        id: p
            .get("id")
            .and_then(Value::as_str)
            .unwrap_or("video-profile")
            .to_string(),
        name: p
            .get("name")
            .and_then(Value::as_str)
            .unwrap_or("VideoProfile")
            .to_string(),
        provider_type,
        base_url,
        api_key,
        path,
        enabled: true,
        kind: ProviderKind::Model,
        thinking_passback: false,
    };
    Ok((provider, model_wire_id))
}

#[derive(Clone)]
pub struct VideoWorkerDeps {
    pub db: MioDb,
    pub llm: LlmClient,
    pub videos_dir: PathBuf,
    pub video_tasks: Arc<Mutex<Vec<VideoTaskDto>>>,
    pub cancels: Arc<Mutex<HashMap<String, Arc<CancellationToken>>>>,
    pub events_tx: broadcast::Sender<ServerEvent>,
    pub media_codec: Option<Arc<dyn mio_tools::HostMediaCodecBackend>>,
}

/// 在后台真正执行视频任务提交、指数退避轮询与 MP4 落盘（支持中途取消/暂停/续跑）。
#[allow(clippy::too_many_arguments)]
pub fn spawn_video_worker(
    deps: VideoWorkerDeps,
    task_id: String,
    prompt: String,
    access: VideoAccessDto,
    existing_remote_id: Option<String>,
    duration_sec: Option<u32>,
    image_url: Option<String>,
    cancel: Arc<CancellationToken>,
) {
    tokio::spawn(async move {
        let (provider, model_wire_id) = match build_video_provider(&access) {
            Ok(v) => v,
            Err(e) => {
                if is_current_cancel(&deps.cancels, &task_id, &cancel) {
                    update_video_state(&deps, &task_id, None, "FAILED", &e, 0, 0, 0, 1);
                }
                remove_cancel_if_current(&deps.cancels, &task_id, &cancel);
                return;
            }
        };

        let http = deps.llm.traced_http();
        let mut remote_id = existing_remote_id.unwrap_or_default();
        if remote_id.trim().is_empty() {
            update_video_state(&deps, &task_id, None, "RUNNING", "正在提交视频生成任务...", 0, 0, 0, 0);
            let submitted = tokio::select! {
                biased;
                _ = cancel.cancelled() => {
                    if is_current_cancel(&deps.cancels, &task_id, &cancel) {
                        update_video_state(&deps, &task_id, None, "PAUSED", "已暂停", 0, 0, 0, 0);
                    }
                    remove_cancel_if_current(&deps.cancels, &task_id, &cancel);
                    return;
                }
                res = submit_video_task(
                    &http,
                    &provider,
                    &model_wire_id,
                    &prompt,
                    image_url.as_deref(),
                    duration_sec,
                ) => res,
            };
            match submitted {
                Ok(poll) => {
                    remote_id = poll.remote_task_id.clone();
                    if let Some(url) = poll.video_url {
                        finish_video_download(
                            &deps,
                            &task_id,
                            &remote_id,
                            &url,
                            &provider.api_key,
                            &provider.base_url,
                            &cancel,
                        )
                        .await;
                        remove_cancel_if_current(&deps.cancels, &task_id, &cancel);
                        return;
                    }
                    if is_terminal_failure(&poll.status) {
                        let msg = poll.error.unwrap_or_else(|| format!("上游任务失败（{}）", poll.status));
                        if is_current_cancel(&deps.cancels, &task_id, &cancel) {
                            update_video_state(&deps, &task_id, Some(&remote_id), "FAILED", &msg, 0, 0, 0, 1);
                        }
                        remove_cancel_if_current(&deps.cancels, &task_id, &cancel);
                        return;
                    }
                    update_video_state(
                        &deps,
                        &task_id,
                        Some(&remote_id),
                        "RUNNING",
                        &format!("远端任务 {remote_id} 生成中..."),
                        0,
                        0,
                        0,
                        1,
                    );
                }
                Err(e) => {
                    if is_current_cancel(&deps.cancels, &task_id, &cancel) {
                        update_video_state(&deps, &task_id, None, "FAILED", &e.to_string(), 0, 0, 0, 1);
                    }
                    remove_cancel_if_current(&deps.cancels, &task_id, &cancel);
                    return;
                }
            }
        } else {
            update_video_state(
                &deps,
                &task_id,
                Some(&remote_id),
                "RUNNING",
                &format!("恢复轮询远端任务 {remote_id}..."),
                0,
                0,
                0,
                1,
            );
        }

        // 轮询直到终态、取消或超时（最长约 12 分钟）
        let max_attempts = 120i32;
        for attempt in 1..=max_attempts {
            let sleep_ms = match attempt {
                1..=3 => 1500,
                4..=12 => 3000,
                _ => 6000,
            };
            tokio::select! {
                biased;
                _ = cancel.cancelled() => {
                    if is_current_cancel(&deps.cancels, &task_id, &cancel) {
                        update_video_state(&deps, &task_id, Some(&remote_id), "PAUSED", "已暂停", 0, 0, 0, attempt);
                    }
                    remove_cancel_if_current(&deps.cancels, &task_id, &cancel);
                    return;
                }
                _ = tokio::time::sleep(Duration::from_millis(sleep_ms)) => {}
            }

            let polled = tokio::select! {
                biased;
                _ = cancel.cancelled() => {
                    if is_current_cancel(&deps.cancels, &task_id, &cancel) {
                        update_video_state(&deps, &task_id, Some(&remote_id), "PAUSED", "已暂停", 0, 0, 0, attempt);
                    }
                    remove_cancel_if_current(&deps.cancels, &task_id, &cancel);
                    return;
                }
                res = poll_video_task(&http, &provider, &remote_id) => res,
            };
            match polled {
                Ok(p) => {
                    if let Some(url) = p.video_url.filter(|u| !u.trim().is_empty()) {
                        finish_video_download(&deps, &task_id, &remote_id, &url, &provider.base_url, &provider.api_key, &cancel).await;
                        remove_cancel_if_current(&deps.cancels, &task_id, &cancel);
                        return;
                    }
                    if is_terminal_failure(&p.status) {
                        let msg = p.error.unwrap_or_else(|| format!("视频生成失败（{}）", p.status));
                        if is_current_cancel(&deps.cancels, &task_id, &cancel) {
                            update_video_state(&deps, &task_id, Some(&remote_id), "FAILED", &msg, 0, 0, 0, attempt);
                        }
                        remove_cancel_if_current(&deps.cancels, &task_id, &cancel);
                        return;
                    }
                    if is_terminal_success(&p.status) {
                        if is_current_cancel(&deps.cancels, &task_id, &cancel) {
                            update_video_state(
                                &deps,
                                &task_id,
                                Some(&remote_id),
                                "FAILED",
                                "远端任务已完成但未返回视频下载地址",
                                0,
                                0,
                                0,
                                attempt,
                            );
                        }
                        remove_cancel_if_current(&deps.cancels, &task_id, &cancel);
                        return;
                    }
                    update_video_state(
                        &deps,
                        &task_id,
                        Some(&remote_id),
                        "RUNNING",
                        &format!("远端状态：{}（第 {attempt} 次轮询）", p.status),
                        0,
                        0,
                        0,
                        attempt,
                    );
                }
                Err(e) if attempt >= 6 => {
                    if is_current_cancel(&deps.cancels, &task_id, &cancel) {
                        update_video_state(
                            &deps,
                            &task_id,
                            Some(&remote_id),
                            "FAILED",
                            &format!("视频轮询失败：{e}"),
                            0,
                            0,
                            0,
                            attempt,
                        );
                    }
                    remove_cancel_if_current(&deps.cancels, &task_id, &cancel);
                    return;
                }
                Err(_) => {}
            }
        }
        if is_current_cancel(&deps.cancels, &task_id, &cancel) {
            update_video_state(
                &deps,
                &task_id,
                Some(&remote_id),
                "FAILED",
                "视频任务轮询超时",
                0,
                0,
                0,
                max_attempts,
            );
        }
        remove_cancel_if_current(&deps.cancels, &task_id, &cancel);
    });
}

async fn finish_video_download(
    deps: &VideoWorkerDeps,
    task_id: &str,
    remote_id: &str,
    url: &str,
    provider_base_url: &str,
    api_key: &str,
    cancel: &Arc<CancellationToken>,
) {
    // 严禁把 LLM Provider API Key 泄漏给外部第三方 CDN/S3/OSS 预签名地址：仅当下载 URL 与 provider baseUrl 同源时才附带 Bearer。
    let bearer = (!api_key.trim().is_empty() && same_origin(url, provider_base_url))
        .then_some(api_key.trim());
    let http = deps.llm.traced_http();
    let downloaded = tokio::select! {
        biased;
        _ = cancel.cancelled() => {
            if is_current_cancel(&deps.cancels, task_id, cancel) {
                update_video_state(deps, task_id, Some(remote_id), "PAUSED", "已暂停", 0, 0, 0, 1);
            }
            return;
        }
        res = download_media_bytes(&http, url, bearer) => res,
    };
    if !is_current_cancel(&deps.cancels, task_id, cancel) {
        return;
    }
    match downloaded {
        Ok(bytes) if !bytes.is_empty() => {
            let _ = fs::create_dir_all(&deps.videos_dir);
            let out_path = deps.videos_dir.join(format!("{task_id}.mp4"));
            if let Err(e) = fs::write(&out_path, &bytes) {
                update_video_state(
                    deps,
                    task_id,
                    Some(remote_id),
                    "FAILED",
                    &format!("保存视频文件失败：{e}"),
                    0,
                    0,
                    0,
                    1,
                );
                return;
            }
            let (duration_ms, width, height) = if let Some(ref codec) = deps.media_codec {
                match codec.inspect_video(&out_path) {
                    Some(info) if !info.readable => {
                        let _ = fs::remove_file(&out_path);
                        update_video_state(
                            deps,
                            task_id,
                            Some(remote_id),
                            "FAILED",
                            "下载的视频文件不可解码或已损坏",
                            0,
                            0,
                            0,
                            1,
                        );
                        return;
                    }
                    Some(info) => (info.duration_ms, info.width, info.height),
                    None => (0, 0, 0),
                }
            } else {
                // 无宿主机探测插件时校验基础 MP4 ISO BMFF `ftyp` 头，拦下误落的 HTML 错误页
                let looks_mp4 = bytes.len() >= 12 && &bytes[4..8] == b"ftyp";
                if !looks_mp4 && bytes.starts_with(b"<") {
                    let _ = fs::remove_file(&out_path);
                    update_video_state(
                        deps,
                        task_id,
                        Some(remote_id),
                        "FAILED",
                        "下载的内容不是有效 MP4 视频（收到非媒体响应）",
                        0,
                        0,
                        0,
                        1,
                    );
                    return;
                }
                (0, 0, 0)
            };
            update_video_state(
                deps,
                task_id,
                Some(remote_id),
                "DONE",
                &format!("已完成（{} KB）", (bytes.len() / 1024).max(1)),
                duration_ms,
                width,
                height,
                1,
            );
        }
        Ok(_) => update_video_state(
            deps,
            task_id,
            Some(remote_id),
            "FAILED",
            "下载的视频文件为空",
            0,
            0,
            0,
            1,
        ),
        Err(e) => update_video_state(
            deps,
            task_id,
            Some(remote_id),
            "FAILED",
            &format!("下载视频失败：{e}"),
            0,
            0,
            0,
            1,
        ),
    }
}

#[allow(clippy::too_many_arguments)]
fn update_video_state(
    deps: &VideoWorkerDeps,
    task_id: &str,
    remote_id: Option<&str>,
    phase: &str,
    detail: &str,
    duration_ms: i64,
    width: i32,
    height: i32,
    attempts: i32,
) {
    let now = now_epoch_ms();
    {
        let mut g = deps.video_tasks.lock().unwrap();
        if let Some(t) = g.iter_mut().find(|x| x.id == task_id) {
            t.phase = phase.to_string();
            t.detail = detail.to_string();
            t.updated = now;
            if duration_ms > 0 {
                t.duration_ms = duration_ms;
            }
            if width > 0 {
                t.width = width;
            }
            if height > 0 {
                t.height = height;
            }
        }
        prune_video_history(&mut g, MAX_TERMINAL_CREATION_HISTORY);
    }
    let _ = deps.db.update_video_task_progress(
        task_id,
        remote_id,
        phase,
        detail,
        now,
        duration_ms,
        width,
        height,
        attempts,
        None,
    );
    let _ = deps.events_tx.send(ServerEvent::Invalidate {
        scope: invalidate_scopes::VIDEO_GEN.to_string(),
        id: Some(task_id.to_string()),
        reply_id: None,
        message: None,
        versions: None,
    });
}

#[derive(Clone)]
pub struct ComfyWorkerDeps {
    pub root: PathBuf,
    pub llm: LlmClient,
    pub media: MediaStore,
    pub r2_media: R2MediaStore,
    pub comfy_jobs: Arc<Mutex<Vec<ComfyImageJobDto>>>,
    pub cancels: Arc<Mutex<HashMap<String, Arc<CancellationToken>>>>,
    pub events_tx: broadcast::Sender<ServerEvent>,
}

/// 后台轮询 ComfyUI `/history/{prompt_id}` 并将产出图片发布进 `MediaStore`（含 R2 云存储联动）。
pub fn spawn_comfy_job_worker(
    deps: ComfyWorkerDeps,
    job_id: String,
    base_url: String,
    api_key: Option<String>,
    binding_id: String,
    prompt_text: String,
    cancel: Arc<CancellationToken>,
) {
    tokio::spawn(async move {
        let max_attempts = 180usize;
        for attempt in 1..=max_attempts {
            let sleep_ms = if attempt <= 5 { 1200 } else { 3000 };
            tokio::select! {
                biased;
                _ = cancel.cancelled() => {
                    if is_current_cancel(&deps.cancels, &job_id, &cancel) {
                        update_comfy_job(&deps, &job_id, "已暂停", None, None);
                    }
                    remove_cancel_if_current(&deps.cancels, &job_id, &cancel);
                    return;
                }
                _ = tokio::time::sleep(Duration::from_millis(sleep_ms)) => {}
            }

            let http = deps.llm.traced_http();
            let polled = tokio::select! {
                biased;
                _ = cancel.cancelled() => {
                    if is_current_cancel(&deps.cancels, &job_id, &cancel) {
                        update_comfy_job(&deps, &job_id, "已暂停", None, None);
                    }
                    remove_cancel_if_current(&deps.cancels, &job_id, &cancel);
                    return;
                }
                res = comfy_poll_history_auth(
                    &http,
                    &base_url,
                    api_key.as_deref(),
                    &job_id,
                ) => res,
            };
            match polled {
                Ok(p) if p.failed => {
                    let msg = p.error.unwrap_or_else(|| "ComfyUI 工作流执行失败".to_string());
                    if is_current_cancel(&deps.cancels, &job_id, &cancel) {
                        update_comfy_job(&deps, &job_id, "失败", Some(msg), None);
                    }
                    remove_cancel_if_current(&deps.cancels, &job_id, &cancel);
                    return;
                }
                Ok(p) if p.done => {
                    if !is_current_cancel(&deps.cancels, &job_id, &cancel) {
                        return;
                    }
                    let mut saved_ref = None;
                    for img in p.images {
                        let r2_key = format!("creations/{}", uuid::Uuid::new_v4());
                        let uploaded = deps
                            .r2_media
                            .put_if_absent_when_enabled(&r2_key, &img.bytes, &img.mime)
                            .await
                            .unwrap_or(false);
                        let source = ImageCreationSource {
                            mode: ImageCreationMode::Advanced,
                            binding_id: binding_id.clone(),
                            origin: ImageCreationOrigin::Library,
                            prompt: prompt_text.clone(),
                            session_id: None,
                            operation_id: Some(job_id.clone()),
                        };
                        if let Ok(entry) = deps.media.publish_creation_with_r2_key(
                            &img.mime,
                            &img.bytes,
                            source,
                            uploaded.then_some(r2_key),
                        ) {
                            if saved_ref.is_none() {
                                saved_ref = Some(entry.reference);
                            }
                        }
                    }
                    if let Some(img_ref) = saved_ref {
                        update_comfy_job(&deps, &job_id, "完成", None, Some(img_ref));
                    } else {
                        update_comfy_job(
                            &deps,
                            &job_id,
                            "失败",
                            Some("ComfyUI 已完成但未产出图片".to_string()),
                            None,
                        );
                    }
                    remove_cancel_if_current(&deps.cancels, &job_id, &cancel);
                    return;
                }
                Ok(_) => {}
                Err(e) if attempt >= 6 => {
                    if is_current_cancel(&deps.cancels, &job_id, &cancel) {
                        update_comfy_job(&deps, &job_id, "失败", Some(e.to_string()), None);
                    }
                    remove_cancel_if_current(&deps.cancels, &job_id, &cancel);
                    return;
                }
                Err(_) => {}
            }
        }
        if is_current_cancel(&deps.cancels, &job_id, &cancel) {
            update_comfy_job(&deps, &job_id, "失败", Some("ComfyUI 轮询超时".to_string()), None);
        }
        remove_cancel_if_current(&deps.cancels, &job_id, &cancel);
    });
}

fn update_comfy_job(
    deps: &ComfyWorkerDeps,
    job_id: &str,
    state: &str,
    detail: Option<String>,
    image: Option<String>,
) {
    let snapshot = {
        let mut g = deps.comfy_jobs.lock().unwrap();
        if let Some(j) = g.iter_mut().find(|x| x.id == job_id) {
            j.state = state.to_string();
            if let Some(d) = detail {
                j.detail = d;
            }
            if let Some(img) = image.clone() {
                j.image = Some(img);
            }
        }
        prune_comfy_jobs_only(&mut g, MAX_TERMINAL_CREATION_HISTORY);
        g.clone()
    };
    let path = deps.root.join("comfy_jobs.json");
    if let Ok(text) = serde_json::to_string_pretty(&snapshot) {
        let _ = fs::write(path, text);
    }
    let _ = deps.events_tx.send(ServerEvent::Invalidate {
        scope: invalidate_scopes::IMAGE_GEN.to_string(),
        id: Some(job_id.to_string()),
        reply_id: None,
        message: None,
        versions: None,
    });
    if let Some(img_ref) = image {
        let _ = deps.events_tx.send(ServerEvent::Invalidate {
            scope: invalidate_scopes::MEDIA.to_string(),
            id: Some(img_ref),
            reply_id: None,
            message: None,
            versions: None,
        });
    }
}

fn is_current_cancel(
    map: &Arc<Mutex<HashMap<String, Arc<CancellationToken>>>>,
    id: &str,
    mine: &Arc<CancellationToken>,
) -> bool {
    map.lock()
        .ok()
        .and_then(|g| g.get(id).map(|cur| Arc::ptr_eq(cur, mine)))
        .unwrap_or(false)
}

fn remove_cancel_if_current(
    map: &Arc<Mutex<HashMap<String, Arc<CancellationToken>>>>,
    id: &str,
    mine: &Arc<CancellationToken>,
) {
    if let Ok(mut g) = map.lock() {
        if g.get(id).is_some_and(|cur| Arc::ptr_eq(cur, mine)) {
            g.remove(id);
        }
    }
}

fn is_terminal_success(status: &str) -> bool {
    matches!(
        status.trim().to_ascii_lowercase().as_str(),
        "succeeded" | "completed" | "done" | "success"
    )
}

fn is_terminal_failure(status: &str) -> bool {
    matches!(
        status.trim().to_ascii_lowercase().as_str(),
        "failed" | "error" | "cancelled" | "canceled" | "expired"
    )
}

pub fn save_comfy_meta(path: &Path, map: &HashMap<String, (String, String, String, String)>) {
    if let Some(p) = path.parent() {
        let _ = fs::create_dir_all(p);
    }
    if let Ok(text) = serde_json::to_string_pretty(map) {
        let _ = fs::write(path, text);
    }
}

/// ComfyUI / 视频生成历史记录在内存中的终态上限（活跃任务永不裁剪）。
pub(crate) const MAX_TERMINAL_CREATION_HISTORY: usize = 200;

fn is_active_comfy_state(state: &str) -> bool {
    let s = state.trim();
    s == "生成中" || s.eq_ignore_ascii_case("RUNNING") || s.eq_ignore_ascii_case("QUEUED")
}

fn is_active_video_phase(phase: &str) -> bool {
    matches!(
        phase.trim().to_ascii_uppercase().as_str(),
        "QUEUED" | "RUNNING" | "PAUSED"
    )
}

pub(crate) fn prune_comfy_jobs_only(jobs: &mut Vec<ComfyImageJobDto>, max_terminal: usize) {
    let mut terminal_seen = 0usize;
    jobs.retain(|j| {
        if is_active_comfy_state(&j.state) {
            true
        } else {
            terminal_seen += 1;
            terminal_seen <= max_terminal
        }
    });
}

pub(crate) fn prune_comfy_history(
    jobs: &mut Vec<ComfyImageJobDto>,
    meta: &mut HashMap<String, (String, String, String, String)>,
    max_terminal: usize,
) {
    prune_comfy_jobs_only(jobs, max_terminal);
    let live_ids: std::collections::HashSet<&str> = jobs.iter().map(|j| j.id.as_str()).collect();
    meta.retain(|id, _| live_ids.contains(id.as_str()));
}

pub(crate) fn same_origin(url_a: &str, url_b: &str) -> bool {
    let (Ok(a), Ok(b)) = (reqwest::Url::parse(url_a.trim()), reqwest::Url::parse(url_b.trim())) else {
        return false;
    };
    a.scheme().eq_ignore_ascii_case(b.scheme())
        && a.host_str().map(|h| h.to_ascii_lowercase()) == b.host_str().map(|h| h.to_ascii_lowercase())
        && a.port_or_known_default() == b.port_or_known_default()
}

pub(crate) fn prune_video_history(tasks: &mut Vec<VideoTaskDto>, max_terminal: usize) {
    let mut terminal_seen = 0usize;
    tasks.retain(|t| {
        if is_active_video_phase(&t.phase) {
            true
        } else {
            terminal_seen += 1;
            terminal_seen <= max_terminal
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn prune_comfy_and_video_history_preserve_active_and_drop_orphaned_meta() {
        let mut jobs = vec![
            ComfyImageJobDto { id: "c-live".into(), owner: "o".into(), state: "生成中".into(), detail: "".into(), image: None },
            ComfyImageJobDto { id: "c-new".into(), owner: "o".into(), state: "完成".into(), detail: "".into(), image: None },
            ComfyImageJobDto { id: "c-old1".into(), owner: "o".into(), state: "失败".into(), detail: "".into(), image: None },
            ComfyImageJobDto { id: "c-old2".into(), owner: "o".into(), state: "完成".into(), detail: "".into(), image: None },
        ];
        let mut meta = HashMap::new();
        for j in &jobs {
            meta.insert(j.id.clone(), ("http://x".into(), "".into(), "".into(), "".into()));
        }
        prune_comfy_history(&mut jobs, &mut meta, 1);
        let ids: Vec<&str> = jobs.iter().map(|j| j.id.as_str()).collect();
        assert_eq!(ids, vec!["c-live", "c-new"]);
        assert!(meta.contains_key("c-live") && meta.contains_key("c-new"));
        assert!(!meta.contains_key("c-old1") && !meta.contains_key("c-old2"));

        let mut vtasks = vec![
            VideoTaskDto { id: "v-run".into(), owner: "o".into(), prompt: "p".into(), profile_name: "p".into(), phase: "RUNNING".into(), detail: "".into(), updated: 10, duration_ms: 0, width: 0, height: 0 },
            VideoTaskDto { id: "v-done1".into(), owner: "o".into(), prompt: "p".into(), profile_name: "p".into(), phase: "DONE".into(), detail: "".into(), updated: 9, duration_ms: 0, width: 0, height: 0 },
            VideoTaskDto { id: "v-done2".into(), owner: "o".into(), prompt: "p".into(), profile_name: "p".into(), phase: "FAILED".into(), detail: "".into(), updated: 8, duration_ms: 0, width: 0, height: 0 },
        ];
        prune_video_history(&mut vtasks, 1);
        let vids: Vec<&str> = vtasks.iter().map(|t| t.id.as_str()).collect();
        assert_eq!(vids, vec!["v-run", "v-done1"]);

        assert!(same_origin("https://api.openai.com/v1/videos/1/content", "https://api.openai.com/v1"));
        assert!(!same_origin("https://cdn.s3.amazonaws.com/video.mp4?sig=1", "https://api.openai.com/v1"));
        assert!(!same_origin("http://api.openai.com/v1/videos/1", "https://api.openai.com/v1"));
    }
}
