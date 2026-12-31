//! 纯标准 ZIP v3 备份流式收发路由（RAII Windows 安全临时文件清删 + 并发导入/导出互斥锁）。

use crate::{internal_error, AppState};
use axum::body::Body;
use axum::extract::{DefaultBodyLimit, State};
use axum::http::header::{
    CONTENT_DISPOSITION, CONTENT_LENGTH, CONTENT_TYPE, X_CONTENT_TYPE_OPTIONS,
};
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use futures_util::StreamExt;
use mio_model::{error_codes, ApiError, BoolResponseDto};
use mio_session::BackupEngine;
use std::io::{Read, Write};
use std::sync::Arc;

const MAX_BACKUP_UPLOAD_BYTES: usize = 1024 * 1024 * 1024;

pub(crate) fn backup_routes() -> Router<Arc<AppState>> {
    Router::new()
        .route("/backup/estimate", get(estimate_backup))
        .route(
            "/backup/inspect",
            post(inspect_backup).layer(DefaultBodyLimit::max(MAX_BACKUP_UPLOAD_BYTES)),
        )
        .route("/backup/export", post(export_backup))
        .route(
            "/backup/import",
            post(import_backup).layer(DefaultBodyLimit::max(MAX_BACKUP_UPLOAD_BYTES)),
        )
        .route("/backup/cancel", post(cancel_backup))
}

async fn estimate_backup(State(state): State<Arc<AppState>>) -> Response {
    let data_dir = state.kernel.data_dir().to_path_buf();
    let databases_dir = state.kernel.databases_dir().to_path_buf();
    match tokio::task::spawn_blocking(move || {
        BackupEngine::estimate_with_db_dir(&data_dir, &databases_dir)
    })
    .await
    {
        Ok(est) => Json(est).into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

struct TempBackupFileGuard(std::path::PathBuf);
impl Drop for TempBackupFileGuard {
    fn drop(&mut self) {
        let _ = std::fs::remove_file(&self.0);
    }
}

/// Rust 按字段声明顺序 drop：`file` 必定先同步关闭 Windows 文件句柄，`guard` 删除临时文件，最后 `_lock` 释放并发备份锁。
struct GuardedBackupFile {
    file: std::sync::Mutex<Option<std::fs::File>>,
    guard: std::sync::Mutex<Option<TempBackupFileGuard>>,
    _lock: Option<tokio::sync::OwnedMutexGuard<()>>,
}

#[derive(Debug)]
enum BackupUploadError {
    TooLarge(String),
    Other(String),
}

impl BackupUploadError {
    fn into_response(self) -> Response {
        match self {
            Self::TooLarge(msg) => (
                StatusCode::PAYLOAD_TOO_LARGE,
                Json(ApiError::new("PAYLOAD_TOO_LARGE", msg)),
            )
                .into_response(),
            Self::Other(msg) => (
                StatusCode::BAD_REQUEST,
                Json(ApiError::new("BACKUP_ERROR", msg)),
            )
                .into_response(),
        }
    }
}

fn backup_conflict_response() -> Response {
    (
        StatusCode::CONFLICT,
        Json(ApiError::new(
            error_codes::CONFLICT,
            "已有备份导出或导入任务正在执行，请等待完成后再试",
        )),
    )
        .into_response()
}

async fn stream_body_to_temp_file(
    data_dir: &std::path::Path,
    prefix: &str,
    body: Body,
    max_bytes: usize,
) -> Result<(std::path::PathBuf, TempBackupFileGuard), BackupUploadError> {
    let dir = data_dir.to_path_buf();
    let tmp_path = dir.join(format!("{prefix}-{}.zip", uuid::Uuid::new_v4()));
    let path_for_create = tmp_path.clone();
    let writer = tokio::task::spawn_blocking(move || -> Result<Arc<GuardedBackupFile>, String> {
        let _ = std::fs::create_dir_all(&dir);
        let guard = TempBackupFileGuard(path_for_create.clone());
        let file = std::fs::File::create(&path_for_create)
            .map_err(|e| format!("创建临时备份上传文件失败：{e}"))?;
        Ok(Arc::new(GuardedBackupFile {
            file: std::sync::Mutex::new(Some(file)),
            guard: std::sync::Mutex::new(Some(guard)),
            _lock: None,
        }))
    })
    .await
    .map_err(|e| BackupUploadError::Other(format!("创建临时备份上传文件任务异常：{e}")))?
    .map_err(BackupUploadError::Other)?;

    let mut stream = body.into_data_stream();
    let mut total: usize = 0;
    while let Some(chunk) = stream.next().await {
        let bytes = chunk.map_err(|e| BackupUploadError::Other(format!("读取上传备份流失败：{e}")))?;
        total = total.saturating_add(bytes.len());
        if total > max_bytes {
            let msg = if max_bytes >= 1024 * 1024 {
                format!(
                    "上传备份文件超出安全上限（最大 {} MiB）",
                    max_bytes / (1024 * 1024)
                )
            } else {
                format!("上传备份文件超出安全上限（最大 {max_bytes} 字节）")
            };
            return Err(BackupUploadError::TooLarge(msg));
        }
        let writer_ref = writer.clone();
        tokio::task::spawn_blocking(move || -> Result<(), String> {
            let mut slot = writer_ref
                .file
                .lock()
                .map_err(|_| "临时备份文件写入锁损坏".to_string())?;
            let file = slot
                .as_mut()
                .ok_or_else(|| "临时备份文件句柄已关闭".to_string())?;
            file.write_all(&bytes)
                .map_err(|e| format!("写入临时备份文件失败：{e}"))
        })
        .await
        .map_err(|e| BackupUploadError::Other(format!("写入临时备份文件任务异常：{e}")))?
        .map_err(BackupUploadError::Other)?;
    }

    let writer_close = writer.clone();
    let guard = tokio::task::spawn_blocking(move || -> Result<TempBackupFileGuard, String> {
        if let Some(mut file) = writer_close
            .file
            .lock()
            .map_err(|_| "临时备份文件写入锁损坏".to_string())?
            .take()
        {
            file.flush()
                .map_err(|e| format!("刷盘临时备份文件失败：{e}"))?;
            drop(file);
        }
        writer_close
            .guard
            .lock()
            .map_err(|_| "临时备份守卫锁损坏".to_string())?
            .take()
            .ok_or_else(|| "临时备份文件守卫缺失".to_string())
    })
    .await
    .map_err(|e| BackupUploadError::Other(format!("关闭临时备份文件任务异常：{e}")))?
    .map_err(BackupUploadError::Other)?;
    Ok((tmp_path, guard))
}

async fn inspect_backup(State(state): State<Arc<AppState>>, body: Body) -> Response {
    let data_dir = state.kernel.data_dir().to_path_buf();
    let (tmp_path, guard) = match stream_body_to_temp_file(
        &data_dir,
        ".mio-backup-inspect",
        body,
        MAX_BACKUP_UPLOAD_BYTES,
    )
    .await
    {
        Ok(v) => v,
        Err(err) => return err.into_response(),
    };
    match tokio::task::spawn_blocking(move || {
        let _guard = guard;
        BackupEngine::inspect_file(&tmp_path)
    })
    .await
    {
        Ok(Ok(inspection)) => Json(inspection).into_response(),
        Ok(Err(e)) => (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new("BACKUP_ERROR", e)),
        )
            .into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn export_backup(State(state): State<Arc<AppState>>) -> Response {
    let Ok(lock_guard) = state.kernel.backup_lock().clone().try_lock_owned() else {
        return backup_conflict_response();
    };
    state.kernel.reset_backup_cancel();
    let cancel = state.kernel.backup_cancel_flag();
    let data_dir = state.kernel.data_dir().to_path_buf();
    let databases_dir = state.kernel.databases_dir().to_path_buf();
    let device = state.node_name.clone();
    let out_path = data_dir.join(format!(".mio-backup-export-{}.zip", uuid::Uuid::new_v4()));
    let out_for_task = out_path.clone();
    let export_guard = TempBackupFileGuard(out_path.clone());
    match tokio::task::spawn_blocking(move || {
        match BackupEngine::export_to_file_with_db_dir(
            &data_dir,
            &databases_dir,
            &device,
            &cancel,
            &out_for_task,
        ) {
            Ok(manifest) => Ok((manifest, export_guard, lock_guard)),
            Err(e) => {
                drop(export_guard);
                drop(lock_guard);
                Err(e)
            }
        }
    })
    .await
    {
        Ok(Ok((_manifest, guard, lock_guard))) => {
            let open_path = out_path.clone();
            let opened =
                tokio::task::spawn_blocking(move || -> std::io::Result<(u64, Arc<GuardedBackupFile>)> {
                    let file = std::fs::File::open(&open_path)?;
                    let len = file.metadata().map(|m| m.len()).unwrap_or(0);
                    Ok((
                        len,
                        Arc::new(GuardedBackupFile {
                            file: std::sync::Mutex::new(Some(file)),
                            guard: std::sync::Mutex::new(Some(guard)),
                            _lock: Some(lock_guard),
                        }),
                    ))
                })
                .await;
            match opened {
                Ok(Ok((file_len, guarded))) => {
                    let stream = futures_util::stream::unfold(Some(guarded), |state| async move {
                        let guarded = state?;
                        let reader = guarded.clone();
                        let read_res =
                            tokio::task::spawn_blocking(move || -> std::io::Result<Vec<u8>> {
                                let mut slot = reader.file.lock().map_err(|_| {
                                    std::io::Error::other("backup stream lock poisoned")
                                })?;
                                let Some(f) = slot.as_mut() else {
                                    return Ok(Vec::new());
                                };
                                let mut buf = vec![0u8; 64 * 1024];
                                let n = f.read(&mut buf)?;
                                buf.truncate(n);
                                Ok(buf)
                            })
                            .await;
                        match read_res {
                            Ok(Ok(buf)) if buf.is_empty() => None,
                            Ok(Ok(buf)) => Some((
                                Ok::<_, std::io::Error>(axum::body::Bytes::from(buf)),
                                Some(guarded),
                            )),
                            Ok(Err(err)) => Some((Err(err), None)),
                            Err(err) => Some((Err(std::io::Error::other(err.to_string())), None)),
                        }
                    });
                    axum::response::Response::builder()
                        .status(StatusCode::OK)
                        .header(CONTENT_TYPE, "application/zip")
                        .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
                        .header(CONTENT_DISPOSITION, "attachment")
                        .header(CONTENT_LENGTH, file_len.to_string())
                        .body(Body::from_stream(stream))
                        .map(IntoResponse::into_response)
                        .unwrap_or_else(|e| internal_error(format!("构造备份流响应失败：{e}")))
                }
                Ok(Err(e)) => internal_error(format!("打开导出备份文件失败：{e}")),
                Err(e) => internal_error(format!("打开导出备份文件任务异常：{e}")),
            }
        }
        Ok(Err(e)) if e.contains("已取消") => (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new("BACKUP_ERROR", e)),
        )
            .into_response(),
        Ok(Err(e)) => internal_error(e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn import_backup(State(state): State<Arc<AppState>>, body: Body) -> Response {
    let Ok(lock_guard) = state.kernel.backup_lock().clone().try_lock_owned() else {
        return backup_conflict_response();
    };
    state.kernel.reset_backup_cancel();
    let cancel = state.kernel.backup_cancel_flag();
    let target_dir = state.kernel.data_dir().to_path_buf();
    let databases_dir = state.kernel.databases_dir().to_path_buf();
    let (tmp_path, guard) = match stream_body_to_temp_file(
        &target_dir,
        ".mio-backup-import",
        body,
        MAX_BACKUP_UPLOAD_BYTES,
    )
    .await
    {
        Ok(v) => v,
        Err(err) => return err.into_response(),
    };
    match tokio::task::spawn_blocking(move || {
        let _lock = lock_guard;
        let _guard = guard;
        BackupEngine::stage_pending_import_file_with_db_dir(
            &tmp_path,
            &target_dir,
            &databases_dir,
            &cancel,
        )
    })
    .await
    {
        Ok(Ok(result)) => Json(result).into_response(),
        Ok(Err(e)) => (
            StatusCode::BAD_REQUEST,
            Json(ApiError::new("BACKUP_ERROR", e)),
        )
            .into_response(),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn cancel_backup(State(state): State<Arc<AppState>>) -> Response {
    state.kernel.cancel_backup();
    Json(BoolResponseDto { ok: true }).into_response()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn backup_upload_exceeding_max_bytes_returns_413_and_cleans_temp_file() {
        let dir = std::env::temp_dir().join(format!("mio-backup-413-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();

        let err = stream_body_to_temp_file(&dir, ".mio-backup-cap", Body::from(vec![b'Z'; 64]), 16)
            .await
            .err()
            .expect("upload > max_bytes must fail");
        let resp = err.into_response();
        assert_eq!(resp.status(), StatusCode::PAYLOAD_TOO_LARGE);

        let leftover: Vec<_> = std::fs::read_dir(&dir)
            .unwrap()
            .flatten()
            .map(|e| e.file_name().to_string_lossy().to_string())
            .collect();
        assert!(
            leftover.is_empty(),
            "oversized upload must not leak temp zip: {leftover:?}"
        );
        let _ = std::fs::remove_dir_all(&dir);
    }
}
