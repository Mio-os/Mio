//! ComfyUI 后台异步轮询执行器、媒体配置静态密钥加解密与历史裁剪辅助（视频执行器已拆分至 `creation_video_worker.rs`）。

pub use crate::creation_video_worker::{spawn_video_worker, VideoWorkerDeps};
use crate::media::MediaStore;
use crate::r2_media::R2MediaStore;
use mio_db::ApiKeyCipher;
use mio_llm::multimodal::{comfy_poll_history_auth, VideoProtocolKind};
use mio_llm::LlmClient;
use mio_model::{
    invalidate_scopes, ComfyImageJobDto, ImageCreationMode, ImageCreationOrigin,
    ImageCreationSource, Provider, ProviderKind, ServerEvent, VideoAccessDto, VideoTaskDto,
};
use serde_json::Value;
use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::sync::broadcast;
use tokio_util::sync::CancellationToken;

/// 递归加密 JSON 载荷中的敏感凭据字段（`apiKey` / `secret` / `token`），失败时返回错误绝不 panic。
pub fn encrypt_profile_value(cipher: &ApiKeyCipher, val: &mut Value) -> Result<(), String> {
    try_transform_secret_fields(val, &|s| cipher.try_encrypt(s))
}

/// 递归解密 JSON 载荷中的敏感凭据字段（兼容老明文，绝不破坏读取）。
pub fn decrypt_profile_value(cipher: &ApiKeyCipher, val: &mut Value) {
    let _ = try_transform_secret_fields(val, &|s| Ok(cipher.decrypt(s)));
}

fn try_transform_secret_fields(
    val: &mut Value,
    f: &dyn Fn(&str) -> Result<String, String>,
) -> Result<(), String> {
    match val {
        Value::Object(map) => {
            for (k, v) in map.iter_mut() {
                if matches!(k.as_str(), "apiKey" | "api_key" | "secret" | "token") {
                    if let Some(s) = v.as_str() {
                        if !s.trim().is_empty() {
                            *v = Value::String(f(s)?);
                        }
                    }
                } else {
                    try_transform_secret_fields(v, f)?;
                }
            }
        }
        Value::Array(arr) => {
            for item in arr.iter_mut() {
                try_transform_secret_fields(item, f)?;
            }
        }
        _ => {}
    }
    Ok(())
}

/// 原子写 JSON 文件（先写同目录临时文件再 `rename` 覆盖，异常时自动清理残余临时文件）。
pub(crate) fn atomic_write_json<T: serde::Serialize + ?Sized>(
    path: &Path,
    val: &T,
) -> Result<(), String> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("创建目录失败：{e}"))?;
    }
    let text = serde_json::to_string_pretty(val).map_err(|e| format!("序列化 JSON 失败：{e}"))?;
    let file_name = path
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("data.json");
    let tmp_path = path.with_file_name(format!(".{file_name}.{}.tmp", uuid::Uuid::new_v4()));
    if let Err(e) = fs::write(&tmp_path, text) {
        let _ = fs::remove_file(&tmp_path);
        return Err(format!("写入临时文件失败：{e}"));
    }
    if let Err(e) = fs::rename(&tmp_path, path) {
        let _ = fs::remove_file(&tmp_path);
        return Err(format!("原子替换目标文件失败：{e}"));
    }
    Ok(())
}

/// 从 `VideoAccessDto` 解析出的完整视频渠道配置（含协议、宽高比、分辨率与默认时长）。
#[derive(Debug, Clone)]
pub struct ResolvedVideoProfile {
    pub provider: Provider,
    pub model_wire_id: String,
    pub protocol: VideoProtocolKind,
    pub aspect_ratio: Option<String>,
    pub resolution: Option<String>,
    pub default_duration_sec: Option<u32>,
}

/// 从 `VideoAccessDto` 提取用于调用多模态视频接口的完整协议配置。
pub fn resolve_video_profile(access: &VideoAccessDto) -> Result<ResolvedVideoProfile, String> {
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
    let protocol = VideoProtocolKind::parse(ptype_raw);
    let aspect_ratio = ["aspectRatio", "aspect_ratio", "ratio"]
        .iter()
        .find_map(|k| p.get(*k).and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty()))
        .map(ToOwned::to_owned);
    let resolution = p
        .get("resolution")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned);
    let default_duration_sec = p
        .get("duration")
        .or_else(|| p.get("durationSec"))
        .and_then(Value::as_u64)
        .and_then(|n| u32::try_from(n).ok())
        .filter(|d| *d > 0);
    let provider_type = protocol.provider_type();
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
        protocol_config: String::new(),
    };
    Ok(ResolvedVideoProfile {
        provider,
        model_wire_id,
        protocol,
        aspect_ratio,
        resolution,
        default_duration_sec,
    })
}

/// 从 `VideoAccessDto` 提取用于调用多模态视频接口的 `(Provider, model_wire_id)`。
pub fn build_video_provider(access: &VideoAccessDto) -> Result<(Provider, String), String> {
    resolve_video_profile(access).map(|r| (r.provider, r.model_wire_id))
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
    pub keepalive: crate::keepalive_tracker::WeakKeepAliveTracker,
}

/// RAII 后台 ComfyUI 轮询守卫：保证任意提前返回、abort 或 panic 均回收取消令牌并把异常退出标记为「失败」。
struct ComfyWorkerGuard {
    deps: ComfyWorkerDeps,
    job_id: String,
    cancel: Arc<CancellationToken>,
    finished: bool,
}

impl ComfyWorkerGuard {
    fn mark_finished(&mut self) {
        self.finished = true;
    }
}

impl Drop for ComfyWorkerGuard {
    fn drop(&mut self) {
        if !self.finished && is_current_cancel(&self.deps.cancels, &self.job_id, &self.cancel) {
            let reason = if std::thread::panicking() {
                "ComfyUI 后台轮询异常崩溃（panic）"
            } else {
                "ComfyUI 后台轮询意外中断"
            };
            update_comfy_job_if_current(
                &self.deps,
                &self.job_id,
                &self.cancel,
                "失败",
                Some(reason.to_string()),
                None,
            );
        }
        remove_cancel_if_current(&self.deps.cancels, &self.job_id, &self.cancel);
    }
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
    let worker_lease = deps.keepalive.acquire_background_job_lease();
    tokio::spawn(async move {
        let _worker_lease = worker_lease;
        let mut guard = ComfyWorkerGuard {
            deps: deps.clone(),
            job_id: job_id.clone(),
            cancel: cancel.clone(),
            finished: false,
        };
        let max_attempts = 180usize;
        let mut consecutive_errors = 0u32;
        for attempt in 1..=max_attempts {
            let sleep_ms = if attempt <= 5 { 1200 } else { 3000 };
            tokio::select! {
                biased;
                _ = cancel.cancelled() => {
                    update_comfy_job_if_current(&deps, &job_id, &cancel, "已暂停", None, None);
                    guard.mark_finished();
                    return;
                }
                _ = tokio::time::sleep(Duration::from_millis(sleep_ms)) => {}
            }

            let http = deps.llm.traced_http();
            let polled = tokio::select! {
                biased;
                _ = cancel.cancelled() => {
                    update_comfy_job_if_current(&deps, &job_id, &cancel, "已暂停", None, None);
                    guard.mark_finished();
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
                    update_comfy_job_if_current(&deps, &job_id, &cancel, "失败", Some(msg), None);
                    guard.mark_finished();
                    return;
                }
                Ok(p) if p.done => {
                    if !is_current_cancel(&deps.cancels, &job_id, &cancel) {
                        guard.mark_finished();
                        return;
                    }
                    let mut saved_ref = None;
                    for img in p.images {
                        let r2_key = format!("creations/{}", uuid::Uuid::new_v4());
                        let uploaded = match deps
                            .r2_media
                            .put_if_absent_when_enabled(&r2_key, &img.bytes, &img.mime)
                            .await
                        {
                            Ok(ok) => ok,
                            Err(err) => {
                                tracing::warn!(
                                    job_id = %job_id,
                                    r2_key = %r2_key,
                                    error = %err,
                                    "ComfyUI 产出上传 R2 失败，已回落本地媒体存储"
                                );
                                false
                            }
                        };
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
                        update_comfy_job_if_current(&deps, &job_id, &cancel, "完成", None, Some(img_ref));
                    } else {
                        update_comfy_job_if_current(
                            &deps,
                            &job_id,
                            &cancel,
                            "失败",
                            Some("ComfyUI 已完成但未产出图片".to_string()),
                            None,
                        );
                    }
                    guard.mark_finished();
                    return;
                }
                Ok(_) => {
                    consecutive_errors = 0;
                }
                Err(mio_llm::LlmError::Protocol(msg)) => {
                    update_comfy_job_if_current(&deps, &job_id, &cancel, "失败", Some(msg), None);
                    guard.mark_finished();
                    return;
                }
                Err(e) => {
                    consecutive_errors += 1;
                    if consecutive_errors >= 6 {
                        update_comfy_job_if_current(
                            &deps,
                            &job_id,
                            &cancel,
                            "失败",
                            Some(e.to_string()),
                            None,
                        );
                        guard.mark_finished();
                        return;
                    }
                }
            }
        }
        update_comfy_job_if_current(
            &deps,
            &job_id,
            &cancel,
            "失败",
            Some("ComfyUI 轮询超时".to_string()),
            None,
        );
        guard.mark_finished();
    });
}

fn update_comfy_job_if_current(
    deps: &ComfyWorkerDeps,
    job_id: &str,
    cancel: &Arc<CancellationToken>,
    state: &str,
    detail: Option<String>,
    image: Option<String>,
) -> bool {
    // 严格锁序：cancels -> comfy_jobs，保证检查当前权威取消令牌与落盘写入原子串行，杜绝复活已取消/覆盖任务或乱序写盘。
    let cancels = match deps.cancels.lock() {
        Ok(g) => g,
        Err(_) => return false,
    };
    if !cancels
        .get(job_id)
        .is_some_and(|cur| Arc::ptr_eq(cur, cancel))
    {
        return false;
    }
    let path = deps.root.join("comfy_jobs.json");
    let mut updated = false;
    {
        let mut g = deps.comfy_jobs.lock().unwrap();
        if let Some(j) = g.iter_mut().find(|x| x.id == job_id) {
            j.state = state.to_string();
            if let Some(d) = detail {
                j.detail = d;
            }
            if let Some(img) = image.clone() {
                j.image = Some(img);
            }
            updated = true;
        }
        if updated {
            prune_comfy_jobs_only(&mut g, MAX_TERMINAL_CREATION_HISTORY);
            if let Err(err) = atomic_write_json(&path, &*g) {
                tracing::warn!(
                    job_id = %job_id,
                    path = %path.display(),
                    error = %err,
                    "持久化 comfy_jobs.json 失败"
                );
            }
        }
    }
    drop(cancels);
    if !updated {
        return false;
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
    true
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
        "failed" | "error" | "cancelled" | "canceled" | "expired" | "unknown"
    )
}

pub fn save_comfy_meta(path: &Path, map: &HashMap<String, (String, String, String, String)>) {
    if let Err(err) = atomic_write_json(path, map) {
        tracing::warn!(
            path = %path.display(),
            error = %err,
            "持久化 comfy_jobs_meta.json 失败"
        );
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

    #[test]
    fn resolve_video_profile_extracts_protocol_ratio_resolution_and_duration() {
        let seedance = VideoAccessDto {
            profile: serde_json::json!({
                "id": "v-ark",
                "name": "火山 Seedance",
                "protocol": "SEEDANCE",
                "baseUrl": "https://ark.cn-beijing.volces.com/api/v3",
                "wireId": "doubao-seedance",
                "aspectRatio": "16:9",
                "resolution": "720p",
                "duration": 5,
                "path": ""
            }),
            api_key: "sk-ark".into(),
        };
        let resolved = resolve_video_profile(&seedance).unwrap();
        assert_eq!(resolved.protocol, VideoProtocolKind::Seedance);
        assert_eq!(resolved.model_wire_id, "doubao-seedance");
        assert_eq!(resolved.aspect_ratio.as_deref(), Some("16:9"));
        assert_eq!(resolved.resolution.as_deref(), Some("720p"));
        assert_eq!(resolved.default_duration_sec, Some(5));

        let wanx = VideoAccessDto {
            profile: serde_json::json!({
                "id": "v-wanx",
                "name": "阿里云通义视频",
                "protocol": "HAPPYHORSE",
                "baseUrl": "https://dashscope.aliyuncs.com",
                "wireId": "wan2.1-t2v",
                "aspectRatio": "9:16",
                "resolution": "1080P",
                "duration": 8
            }),
            api_key: "sk-dash".into(),
        };
        let resolved_wanx = resolve_video_profile(&wanx).unwrap();
        assert_eq!(resolved_wanx.protocol, VideoProtocolKind::HappyHorse);
        assert_eq!(resolved_wanx.aspect_ratio.as_deref(), Some("9:16"));
        assert_eq!(resolved_wanx.resolution.as_deref(), Some("1080P"));
        assert!(is_terminal_failure("UNKNOWN"));
    }
}
