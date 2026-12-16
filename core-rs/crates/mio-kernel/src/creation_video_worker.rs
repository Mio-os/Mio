//! 视频生成后台异步轮询与 MP4 落盘执行器（从 `creation_workers.rs` 拆出以严守单文件 800 行硬门）。

use crate::creation_workers::{
    is_current_cancel, is_terminal_failure, is_terminal_success, prune_video_history,
    remove_cancel_if_current, resolve_video_profile, same_origin, MAX_TERMINAL_CREATION_HISTORY,
};
use crate::runner::now_epoch_ms;
use mio_db::MioDb;
use mio_llm::multimodal::{
    download_media_bytes, poll_video_task_with_protocol, submit_video_task_with_protocol,
    VideoTaskSubmitRequest,
};
use mio_llm::LlmClient;
use mio_model::{invalidate_scopes, ServerEvent, VideoAccessDto, VideoTaskDto};
use std::collections::HashMap;
use std::fs;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::sync::broadcast;
use tokio_util::sync::CancellationToken;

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
        let resolved = match resolve_video_profile(&access) {
            Ok(v) => v,
            Err(e) => {
                if is_current_cancel(&deps.cancels, &task_id, &cancel) {
                    update_video_state(&deps, &task_id, None, "FAILED", &e, 0, 0, 0, 1);
                }
                remove_cancel_if_current(&deps.cancels, &task_id, &cancel);
                return;
            }
        };
        let provider = resolved.provider;
        let model_wire_id = resolved.model_wire_id;
        let protocol = resolved.protocol;
        let effective_duration = duration_sec.or(resolved.default_duration_sec);

        let http = deps.llm.traced_http();
        let mut remote_id = existing_remote_id.unwrap_or_default();
        if remote_id.trim().is_empty() {
            update_video_state(&deps, &task_id, None, "RUNNING", "正在提交视频生成任务...", 0, 0, 0, 0);
            let submit_req = VideoTaskSubmitRequest {
                protocol,
                model_wire_id: &model_wire_id,
                prompt: &prompt,
                aspect_ratio: resolved.aspect_ratio.as_deref(),
                resolution: resolved.resolution.as_deref(),
                duration_sec: effective_duration,
                image_url: image_url.as_deref(),
            };
            let submitted = tokio::select! {
                biased;
                _ = cancel.cancelled() => {
                    if is_current_cancel(&deps.cancels, &task_id, &cancel) {
                        update_video_state(&deps, &task_id, None, "PAUSED", "已暂停", 0, 0, 0, 0);
                    }
                    remove_cancel_if_current(&deps.cancels, &task_id, &cancel);
                    return;
                }
                res = submit_video_task_with_protocol(&http, &provider, &submit_req) => res,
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
                            &provider.base_url,
                            &provider.api_key,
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
                res = poll_video_task_with_protocol(&http, &provider, protocol, &remote_id) => res,
            };
            match polled {
                Ok(p) => {
                    if let Some(url) = p.video_url.filter(|u| !u.trim().is_empty()) {
                        finish_video_download(
                            &deps,
                            &task_id,
                            &remote_id,
                            &url,
                            &provider.base_url,
                            &provider.api_key,
                            &cancel,
                        )
                        .await;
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
