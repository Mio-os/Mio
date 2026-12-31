//! 视频生成后台异步轮询与 MP4 落盘执行器（从 `creation_workers.rs` 拆出以严守单文件 800 行硬门）。

use crate::creation_workers::{
    is_current_cancel, is_terminal_failure, is_terminal_success, prune_video_history,
    remove_cancel_if_current, resolve_video_profile, same_origin, MAX_TERMINAL_CREATION_HISTORY,
};
use crate::runner::now_epoch_ms;
use mio_db::MioDb;
use mio_llm::multimodal::{
    download_media_bytes_scoped, poll_video_task_with_protocol, submit_video_task_with_protocol,
    VideoTaskSubmitRequest,
};
use mio_llm::LlmClient;
use mio_model::{invalidate_scopes, ServerEvent, VideoAccessDto, VideoTaskDto};
use std::collections::HashMap;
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
    pub keepalive: crate::keepalive_tracker::WeakKeepAliveTracker,
}

/// RAII 后台视频轮询守卫：保证任意提前返回、abort 或 panic 均回收取消令牌并把异常退出标记为 `FAILED`。
struct VideoWorkerGuard {
    deps: VideoWorkerDeps,
    task_id: String,
    cancel: Arc<CancellationToken>,
    remote_id: Option<String>,
    finished: bool,
}

impl VideoWorkerGuard {
    fn mark_finished(&mut self) {
        self.finished = true;
    }

    fn set_remote_id(&mut self, rid: &str) {
        if !rid.trim().is_empty() {
            self.remote_id = Some(rid.to_string());
        }
    }
}

impl Drop for VideoWorkerGuard {
    fn drop(&mut self) {
        if !self.finished && is_current_cancel(&self.deps.cancels, &self.task_id, &self.cancel) {
            let reason = if std::thread::panicking() {
                "视频生成后台任务异常崩溃（panic）"
            } else {
                "视频生成后台任务意外中断"
            };
            update_video_state_if_current(
                &self.deps,
                &self.task_id,
                &self.cancel,
                self.remote_id.as_deref(),
                "FAILED",
                reason,
                0,
                0,
                0,
                1,
            );
        }
        remove_cancel_if_current(&self.deps.cancels, &self.task_id, &self.cancel);
    }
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
    let worker_lease = deps.keepalive.acquire_background_job_lease();
    tokio::spawn(async move {
        let _worker_lease = worker_lease;
        let mut guard = VideoWorkerGuard {
            deps: deps.clone(),
            task_id: task_id.clone(),
            cancel: cancel.clone(),
            remote_id: existing_remote_id.clone(),
            finished: false,
        };
        let resolved = match resolve_video_profile(&access) {
            Ok(v) => v,
            Err(e) => {
                update_video_state_if_current(&deps, &task_id, &cancel, None, "FAILED", &e, 0, 0, 0, 1);
                guard.mark_finished();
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
            if !update_video_state_if_current(
                &deps,
                &task_id,
                &cancel,
                None,
                "RUNNING",
                "正在提交视频生成任务...",
                0,
                0,
                0,
                0,
            ) {
                guard.mark_finished();
                return;
            }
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
                    update_video_state_if_current(&deps, &task_id, &cancel, None, "PAUSED", "已暂停", 0, 0, 0, 0);
                    guard.mark_finished();
                    return;
                }
                res = submit_video_task_with_protocol(&http, &provider, &submit_req) => res,
            };
            match submitted {
                Ok(poll) => {
                    remote_id = poll.remote_task_id.clone();
                    guard.set_remote_id(&remote_id);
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
                        guard.mark_finished();
                        return;
                    }
                    if is_terminal_failure(&poll.status) {
                        let msg = poll.error.unwrap_or_else(|| format!("上游任务失败（{}）", poll.status));
                        update_video_state_if_current(
                            &deps,
                            &task_id,
                            &cancel,
                            Some(&remote_id),
                            "FAILED",
                            &msg,
                            0,
                            0,
                            0,
                            1,
                        );
                        guard.mark_finished();
                        return;
                    }
                    if !update_video_state_if_current(
                        &deps,
                        &task_id,
                        &cancel,
                        Some(&remote_id),
                        "RUNNING",
                        &format!("远端任务 {remote_id} 生成中..."),
                        0,
                        0,
                        0,
                        1,
                    ) {
                        guard.mark_finished();
                        return;
                    }
                }
                Err(e) => {
                    update_video_state_if_current(
                        &deps,
                        &task_id,
                        &cancel,
                        None,
                        "FAILED",
                        &e.to_string(),
                        0,
                        0,
                        0,
                        1,
                    );
                    guard.mark_finished();
                    return;
                }
            }
        } else {
            guard.set_remote_id(&remote_id);
            if !update_video_state_if_current(
                &deps,
                &task_id,
                &cancel,
                Some(&remote_id),
                "RUNNING",
                &format!("恢复轮询远端任务 {remote_id}..."),
                0,
                0,
                0,
                1,
            ) {
                guard.mark_finished();
                return;
            }
        }

        let max_attempts = 120i32;
        let mut consecutive_errors = 0u32;
        for attempt in 1..=max_attempts {
            let sleep_ms = match attempt {
                1..=3 => 1500,
                4..=12 => 3000,
                _ => 6000,
            };
            tokio::select! {
                biased;
                _ = cancel.cancelled() => {
                    update_video_state_if_current(
                        &deps,
                        &task_id,
                        &cancel,
                        Some(&remote_id),
                        "PAUSED",
                        "已暂停",
                        0,
                        0,
                        0,
                        attempt,
                    );
                    guard.mark_finished();
                    return;
                }
                _ = tokio::time::sleep(Duration::from_millis(sleep_ms)) => {}
            }

            let polled = tokio::select! {
                biased;
                _ = cancel.cancelled() => {
                    update_video_state_if_current(
                        &deps,
                        &task_id,
                        &cancel,
                        Some(&remote_id),
                        "PAUSED",
                        "已暂停",
                        0,
                        0,
                        0,
                        attempt,
                    );
                    guard.mark_finished();
                    return;
                }
                res = poll_video_task_with_protocol(&http, &provider, protocol, &remote_id) => res,
            };
            match polled {
                Ok(p) => {
                    consecutive_errors = 0;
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
                        guard.mark_finished();
                        return;
                    }
                    if is_terminal_failure(&p.status) {
                        let msg = p.error.unwrap_or_else(|| format!("视频生成失败（{}）", p.status));
                        update_video_state_if_current(
                            &deps,
                            &task_id,
                            &cancel,
                            Some(&remote_id),
                            "FAILED",
                            &msg,
                            0,
                            0,
                            0,
                            attempt,
                        );
                        guard.mark_finished();
                        return;
                    }
                    if is_terminal_success(&p.status) {
                        update_video_state_if_current(
                            &deps,
                            &task_id,
                            &cancel,
                            Some(&remote_id),
                            "FAILED",
                            "远端任务已完成但未返回视频下载地址",
                            0,
                            0,
                            0,
                            attempt,
                        );
                        guard.mark_finished();
                        return;
                    }
                    if !update_video_state_if_current(
                        &deps,
                        &task_id,
                        &cancel,
                        Some(&remote_id),
                        "RUNNING",
                        &format!("远端状态：{}（第 {attempt} 次轮询）", p.status),
                        0,
                        0,
                        0,
                        attempt,
                    ) {
                        guard.mark_finished();
                        return;
                    }
                }
                Err(e) => {
                    consecutive_errors += 1;
                    if consecutive_errors >= 6 {
                        update_video_state_if_current(
                            &deps,
                            &task_id,
                            &cancel,
                            Some(&remote_id),
                            "FAILED",
                            &format!("视频轮询失败：{e}"),
                            0,
                            0,
                            0,
                            attempt,
                        );
                        guard.mark_finished();
                        return;
                    }
                }
            }
        }
        update_video_state_if_current(
            &deps,
            &task_id,
            &cancel,
            Some(&remote_id),
            "FAILED",
            "视频任务轮询超时",
            0,
            0,
            0,
            max_attempts,
        );
        guard.mark_finished();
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
            update_video_state_if_current(deps, task_id, cancel, Some(remote_id), "PAUSED", "已暂停", 0, 0, 0, 1);
            return;
        }
        res = download_media_bytes_scoped(&http, url, bearer, Some(provider_base_url), None) => res,
    };
    if !is_current_cancel(&deps.cancels, task_id, cancel) {
        return;
    }
    match downloaded {
        Ok(bytes) if !bytes.is_empty() => {
            if deps.media_codec.is_none()
                && mio_llm::media_io::sniff_valid_video_mime(&bytes).is_none()
            {
                update_video_state_if_current(
                    deps,
                    task_id,
                    cancel,
                    Some(remote_id),
                    "FAILED",
                    "下载的内容不是有效 MP4/MOV/WebM 视频（魔数头校验未通过）",
                    0,
                    0,
                    0,
                    1,
                );
                return;
            }
            if let Err(e) = tokio::fs::create_dir_all(&deps.videos_dir).await {
                update_video_state_if_current(
                    deps,
                    task_id,
                    cancel,
                    Some(remote_id),
                    "FAILED",
                    &format!("创建视频目录失败：{e}"),
                    0,
                    0,
                    0,
                    1,
                );
                return;
            }
            let out_path = deps.videos_dir.join(format!("{task_id}.mp4"));
            if let Err(e) = atomic_write_video_bytes(&out_path, &bytes).await {
                update_video_state_if_current(
                    deps,
                    task_id,
                    cancel,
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
                let codec_bg = codec.clone();
                let path_bg = out_path.clone();
                let inspected = tokio::task::spawn_blocking(move || codec_bg.inspect_video(&path_bg))
                    .await
                    .ok()
                    .flatten();
                match inspected {
                    Some(info) if !info.readable => {
                        let _ = tokio::fs::remove_file(&out_path).await;
                        update_video_state_if_current(
                            deps,
                            task_id,
                            cancel,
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
                (0, 0, 0)
            };
            update_video_state_if_current(
                deps,
                task_id,
                cancel,
                Some(remote_id),
                "DONE",
                &format!("已完成（{} KB）", (bytes.len() / 1024).max(1)),
                duration_ms,
                width,
                height,
                1,
            );
        }
        Ok(_) => {
            update_video_state_if_current(
                deps,
                task_id,
                cancel,
                Some(remote_id),
                "FAILED",
                "下载的视频文件为空",
                0,
                0,
                0,
                1,
            );
        }
        Err(e) => {
            update_video_state_if_current(
                deps,
                task_id,
                cancel,
                Some(remote_id),
                "FAILED",
                &format!("下载视频失败：{e}"),
                0,
                0,
                0,
                1,
            );
        }
    }
}

async fn atomic_write_video_bytes(path: &std::path::Path, bytes: &[u8]) -> std::io::Result<()> {
    let fname = path
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("video.mp4");
    let tmp = path.with_file_name(format!(".{fname}.{}.tmp", uuid::Uuid::new_v4()));
    if let Err(e) = tokio::fs::write(&tmp, bytes).await {
        let _ = tokio::fs::remove_file(&tmp).await;
        return Err(e);
    }
    if let Err(e) = tokio::fs::rename(&tmp, path).await {
        let _ = tokio::fs::remove_file(&tmp).await;
        return Err(e);
    }
    Ok(())
}

#[allow(clippy::too_many_arguments)]
fn update_video_state_if_current(
    deps: &VideoWorkerDeps,
    task_id: &str,
    cancel: &Arc<CancellationToken>,
    remote_id: Option<&str>,
    phase: &str,
    detail: &str,
    duration_ms: i64,
    width: i32,
    height: i32,
    attempts: i32,
) -> bool {
    // 严格锁序：cancels -> video_tasks，确保暂停/取消/删除后的旧 worker 绝不把任务复活回 RUNNING。
    let cancels = match deps.cancels.lock() {
        Ok(g) => g,
        Err(_) => return false,
    };
    if !cancels
        .get(task_id)
        .is_some_and(|cur| Arc::ptr_eq(cur, cancel))
    {
        return false;
    }
    let now = now_epoch_ms();
    let mut updated = false;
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
            updated = true;
        }
        prune_video_history(&mut g, MAX_TERMINAL_CREATION_HISTORY);
    }
    drop(cancels);
    if !updated {
        return false;
    }
    if let Err(err) = deps.db.update_video_task_progress(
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
    ) {
        tracing::warn!(task_id = %task_id, phase = %phase, error = %err, "更新视频任务数据库进度失败");
    }
    let _ = deps.events_tx.send(ServerEvent::Invalidate {
        scope: invalidate_scopes::VIDEO_GEN.to_string(),
        id: Some(task_id.to_string()),
        reply_id: None,
        message: None,
        versions: None,
    });
    true
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;

    fn mk_deps(task_id: &str, phase: &str) -> (VideoWorkerDeps, Arc<CancellationToken>, PathBuf) {
        let dir = std::env::temp_dir().join(format!("mio-vid-wrk-{}", uuid::Uuid::new_v4()));
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let task = VideoTaskDto {
            id: task_id.into(),
            owner: "s1".into(),
            prompt: "p".into(),
            profile_name: "vp".into(),
            phase: phase.into(),
            detail: "init".into(),
            updated: 1,
            duration_ms: 0,
            width: 0,
            height: 0,
        };
        db.upsert_video_task(&task, "vp-1").unwrap();
        let cancel = Arc::new(CancellationToken::new());
        let mut cancels_map = HashMap::new();
        cancels_map.insert(task_id.to_string(), cancel.clone());
        let (tx, _) = broadcast::channel(16);
        let deps = VideoWorkerDeps {
            db,
            llm: LlmClient::default(),
            videos_dir: dir.join("videos"),
            video_tasks: Arc::new(Mutex::new(vec![task])),
            cancels: Arc::new(Mutex::new(cancels_map)),
            events_tx: tx,
            media_codec: None,
            keepalive: crate::keepalive_tracker::WeakKeepAliveTracker::default(),
        };
        (deps, cancel, dir)
    }

    #[test]
    fn video_worker_guard_marks_abrupt_drop_failed_and_clears_cancel_token() {
        let (deps, cancel, dir) = mk_deps("vt-drop", "RUNNING");
        {
            let _guard = VideoWorkerGuard {
                deps: deps.clone(),
                task_id: "vt-drop".into(),
                cancel: cancel.clone(),
                remote_id: Some("rem-1".into()),
                finished: false,
            };
        }
        assert!(deps.cancels.lock().unwrap().get("vt-drop").is_none());
        let tasks = deps.video_tasks.lock().unwrap();
        assert_eq!(tasks[0].phase, "FAILED");
        assert!(tasks[0].detail.contains("中断"));
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn stale_worker_cannot_resurrect_paused_video_task_back_to_running() {
        let (deps, old_cancel, dir) = mk_deps("vt-pause", "RUNNING");
        // 模拟 stop_video_task：撤销并移除旧令牌、置为 PAUSED
        deps.cancels.lock().unwrap().remove("vt-pause");
        old_cancel.cancel();
        deps.video_tasks.lock().unwrap()[0].phase = "PAUSED".into();

        // 在飞旧 worker 尝试把任务改回 RUNNING，必须被拒绝
        let ok = update_video_state_if_current(
            &deps,
            "vt-pause",
            &old_cancel,
            Some("rem-1"),
            "RUNNING",
            "should not resurrect",
            0,
            0,
            0,
            2,
        );
        assert!(!ok, "stale worker transition must be rejected");
        assert_eq!(deps.video_tasks.lock().unwrap()[0].phase, "PAUSED");
        let _ = fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn finish_video_download_rejects_json_error_payload_without_writing_corrupt_mp4() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::net::TcpListener;

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            for _ in 0..2 {
                let Ok((mut stream, _)) = listener.accept().await else {
                    break;
                };
                let mut req_buf = [0u8; 1024];
                let n = stream.read(&mut req_buf).await.unwrap_or(0);
                let req = String::from_utf8_lossy(&req_buf[..n]);
                let body: Vec<u8> = if req.contains("GET /good.mp4") {
                    b"\x00\x00\x00\x18ftypisom\x00\x00\x02\x00isomiso2".to_vec()
                } else {
                    br#"{"error":"url expired"}"#.to_vec()
                };
                let header = format!(
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    body.len()
                );
                let _ = stream.write_all(header.as_bytes()).await;
                let _ = stream.write_all(&body).await;
            }
        });

        let base = format!("http://{addr}");
        let (deps, cancel, dir) = mk_deps("vt-json", "RUNNING");
        finish_video_download(
            &deps,
            "vt-json",
            "rem-json",
            &format!("{base}/bad.mp4"),
            &base,
            "",
            &cancel,
        )
        .await;
        assert_eq!(deps.video_tasks.lock().unwrap()[0].phase, "FAILED");
        assert!(
            !deps.videos_dir.join("vt-json.mp4").exists(),
            "corrupt JSON response must never be written to disk"
        );
        let _ = fs::remove_dir_all(&dir);

        let (deps2, cancel2, dir2) = mk_deps("vt-ok", "RUNNING");
        finish_video_download(
            &deps2,
            "vt-ok",
            "rem-ok",
            &format!("{base}/good.mp4"),
            &base,
            "",
            &cancel2,
        )
        .await;
        assert_eq!(deps2.video_tasks.lock().unwrap()[0].phase, "DONE");
        assert!(deps2.videos_dir.join("vt-ok.mp4").exists());
        let _ = fs::remove_dir_all(&dir2);
    }
}
