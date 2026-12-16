//! ComfyUI 后台异步轮询执行器、媒体配置静态密钥加解密与历史裁剪辅助（视频执行器已拆分至 `creation_video_worker.rs`）。

pub use crate::creation_video_worker::{spawn_video_worker, VideoWorkerDeps};
use crate::media::MediaStore;
use crate::r2_media::R2MediaStore;
use mio_db::ApiKeyCipher;
use mio_llm::multimodal::comfy_poll_history_auth;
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

pub(crate) fn is_current_cancel(
    map: &Arc<Mutex<HashMap<String, Arc<CancellationToken>>>>,
    id: &str,
    mine: &Arc<CancellationToken>,
) -> bool {
    map.lock()
        .ok()
        .and_then(|g| g.get(id).map(|cur| Arc::ptr_eq(cur, mine)))
        .unwrap_or(false)
}

pub(crate) fn remove_cancel_if_current(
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

pub(crate) fn is_terminal_success(status: &str) -> bool {
    matches!(
        status.trim().to_ascii_lowercase().as_str(),
        "succeeded" | "completed" | "done" | "success"
    )
}

pub(crate) fn is_terminal_failure(status: &str) -> bool {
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

/// ComfyUI / 视频生成历史记录在内存中的终态上限（活跃及已暂停可恢复任务永不裁剪）。
pub(crate) const MAX_TERMINAL_CREATION_HISTORY: usize = 200;

fn is_active_comfy_state(state: &str) -> bool {
    let s = state.trim();
    s == "生成中"
        || s == "已暂停"
        || s.eq_ignore_ascii_case("RUNNING")
        || s.eq_ignore_ascii_case("QUEUED")
        || s.eq_ignore_ascii_case("PAUSED")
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
            ComfyImageJobDto { id: "c-paused".into(), owner: "o".into(), state: "已暂停".into(), detail: "".into(), image: None },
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
        assert_eq!(ids, vec!["c-live", "c-paused", "c-new"]);
        assert!(meta.contains_key("c-live") && meta.contains_key("c-paused") && meta.contains_key("c-new"));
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
