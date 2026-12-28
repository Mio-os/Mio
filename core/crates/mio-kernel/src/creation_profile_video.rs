//! `CreationProfileStore` 的视频配置管理、任务提交、暂停/恢复/删除与参数严格校验实现（自 `creation_profiles.rs` 拆出）。

use crate::creation_profile_io::{
    encode_flat_media_profile, validate_and_extract_media_profile_id,
};
use crate::creation_profiles::{profile_id, CreationProfileStore};
use crate::creation_workers::{
    prune_video_history, spawn_video_worker, MAX_TERMINAL_CREATION_HISTORY,
};
use crate::runner::now_epoch_ms;
use mio_model::{invalidate_scopes, ServerEvent, VideoAccessDto, VideoSubmitDto, VideoTaskDto};
use serde_json::Value;
use std::fs;
use std::path::PathBuf;
use std::sync::Arc;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

impl CreationProfileStore {
    pub fn list_video_profiles(&self) -> Vec<Value> {
        self.video_profiles
            .lock()
            .unwrap()
            .iter()
            .map(|a| a.profile.clone())
            .collect()
    }

    pub fn get_video_profile_access(&self, id: &str) -> Option<VideoAccessDto> {
        self.video_profiles
            .lock()
            .unwrap()
            .iter()
            .find(|a| profile_id(&a.profile) == id)
            .cloned()
    }

    pub fn save_video_profile(&self, access: VideoAccessDto) -> Result<(), String> {
        let id = validate_and_extract_media_profile_id(&access.profile, "视频渠道")?;
        let payload = encode_flat_media_profile(&self.db, &access.profile, &access.api_key)?;
        self.db
            .upsert_media_profile(&id, "VIDEO", &payload)
            .map_err(|e| e.to_string())?;
        let mut g = self.video_profiles.lock().unwrap();
        if let Some(existing) = g.iter_mut().find(|a| profile_id(&a.profile) == id) {
            *existing = access;
        } else {
            g.push(access);
        }
        Ok(())
    }

    pub fn delete_video_profile(&self, id: &str) -> Result<(), String> {
        self.db
            .delete_media_profile_of_kind(id, "VIDEO")
            .map_err(|e| e.to_string())?;
        let mut g = self.video_profiles.lock().unwrap();
        g.retain(|a| profile_id(&a.profile) != id);
        Ok(())
    }

    pub fn video_profile_workflow(&self, profile_id_str: &str) -> Option<Value> {
        let access = self.get_video_profile_access(profile_id_str)?;
        access
            .profile
            .get("workflow")
            .or_else(|| access.profile.get("graph"))
            .cloned()
    }

    pub fn video_profile_offer(&self, profile_id_str: &str) -> Option<Value> {
        let access = self.get_video_profile_access(profile_id_str)?;
        if let Some(existing) = access.profile.get("offer") {
            return Some(existing.clone());
        }
        let graph = access
            .profile
            .get("workflow")
            .or_else(|| access.profile.get("graph"))?
            .clone();
        let base_url = access
            .profile
            .get("baseUrl")
            .and_then(Value::as_str)
            .unwrap_or("");
        Some(serde_json::json!({
            "profileId": profile_id_str,
            "baseUrl": base_url,
            "graph": graph,
        }))
    }

    pub fn list_video_tasks(&self) -> Vec<VideoTaskDto> {
        self.video_tasks.lock().unwrap().clone()
    }

    pub fn get_video_task(&self, id: &str) -> Option<VideoTaskDto> {
        self.video_tasks
            .lock()
            .unwrap()
            .iter()
            .find(|t| t.id == id)
            .cloned()
    }

    pub fn find_video_task(&self, id: &str, owner: &str) -> Option<VideoTaskDto> {
        self.video_tasks
            .lock()
            .unwrap()
            .iter()
            .find(|t| t.id == id && (owner.trim().is_empty() || t.owner == owner))
            .cloned()
    }

    pub fn submit_video_task(&self, req: VideoSubmitDto) -> Result<VideoTaskDto, String> {
        let Some(access) = self.get_video_profile_access(&req.profile_id) else {
            return Err(format!("视频配置 '{}' 不存在", req.profile_id));
        };
        let profile_name = access
            .profile
            .get("name")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
            .map(ToString::to_string)
            .unwrap_or_else(|| req.profile_id.clone());

        let arg_duration_val = req
            .arguments
            .as_ref()
            .and_then(|a| a.get("duration").or_else(|| a.get("durationSec")));
        let duration_sec = match parse_optional_positive_u32(arg_duration_val, "duration")? {
            Some(d) => Some(d),
            None => {
                let prof_val = access
                    .profile
                    .get("duration")
                    .or_else(|| access.profile.get("durationSec"));
                parse_optional_positive_u32(prof_val, "duration")?
            }
        };

        let image_url = req
            .arguments
            .as_ref()
            .and_then(|a| a.get("imageUrl").or_else(|| a.get("image_url")))
            .and_then(Value::as_str)
            .map(ToOwned::to_owned);
        let task = VideoTaskDto {
            id: Uuid::new_v4().to_string(),
            owner: req.owner,
            prompt: req.prompt.clone(),
            profile_name,
            phase: "QUEUED".to_string(),
            detail: req.operation,
            updated: now_epoch_ms(),
            duration_ms: 0,
            width: 0,
            height: 0,
        };
        self.db
            .upsert_video_task(&task, &req.profile_id)
            .map_err(|e| e.to_string())?;
        let cancel = Arc::new(CancellationToken::new());
        {
            // 统一锁序：video_cancels -> video_tasks
            let mut cancels = self.video_cancels.lock().unwrap();
            let mut g = self.video_tasks.lock().unwrap();
            cancels.insert(task.id.clone(), cancel.clone());
            g.insert(0, task.clone());
            prune_video_history(&mut g, MAX_TERMINAL_CREATION_HISTORY);
        }
        spawn_video_worker(
            self.video_worker_deps(),
            task.id.clone(),
            req.prompt,
            access,
            None,
            duration_sec,
            image_url,
            cancel,
        );
        Ok(task)
    }

    pub fn stop_video_task(&self, id: &str) -> bool {
        let updated = {
            // 统一锁序：video_cancels -> video_tasks，原子撤销当前令牌并置 PAUSED，杜绝在飞 worker 把已暂停任务复活回 RUNNING。
            let mut cancels = self.video_cancels.lock().unwrap();
            let mut g = self.video_tasks.lock().unwrap();
            let Some(t) = g.iter_mut().find(|x| x.id == id) else {
                return false;
            };
            if !matches!(
                t.phase.trim().to_ascii_uppercase().as_str(),
                "QUEUED" | "RUNNING"
            ) {
                return false;
            }
            if let Some(tok) = cancels.remove(id) {
                tok.cancel();
            }
            t.phase = "PAUSED".to_string();
            t.updated = now_epoch_ms();
            t.clone()
        };
        if let Err(err) = self.db.upsert_video_task(&updated, "") {
            tracing::warn!(task_id = %id, error = %err, "持久化暂停视频任务状态失败");
        }
        true
    }

    pub fn resume_video_task(&self, id: &str) {
        let meta = match self.db.get_video_task_meta(id) {
            Ok(Some(m)) => m,
            Ok(None) => {
                self.fail_unresumable_video_task(id, "无法恢复视频任务：缺少数据库任务元数据");
                return;
            }
            Err(err) => {
                self.fail_unresumable_video_task(
                    id,
                    &format!("无法恢复视频任务：读取任务元数据失败（{err}）"),
                );
                return;
            }
        };
        let (profile_id, remote_id) = meta;
        let Some(access) = self.get_video_profile_access(&profile_id) else {
            self.fail_unresumable_video_task(
                id,
                &format!("无法恢复视频任务：关联的视频配置 '{}' 不存在或已删除", profile_id),
            );
            return;
        };
        let cancel = Arc::new(CancellationToken::new());
        let prompt = {
            let mut cancels = self.video_cancels.lock().unwrap();
            let mut g = self.video_tasks.lock().unwrap();
            let Some(t) = g.iter_mut().find(|x| x.id == id) else {
                return;
            };
            if t.phase == "DONE" {
                return;
            }
            t.phase = "RUNNING".to_string();
            t.updated = now_epoch_ms();
            if let Some(prev) = cancels.insert(id.to_string(), cancel.clone()) {
                prev.cancel();
            }
            if let Err(err) = self.db.upsert_video_task(t, "") {
                tracing::warn!(task_id = %id, error = %err, "恢复视频任务写入数据库失败");
            }
            t.prompt.clone()
        };
        spawn_video_worker(
            self.video_worker_deps(),
            id.to_string(),
            prompt,
            access,
            (!remote_id.trim().is_empty()).then_some(remote_id),
            None,
            None,
            cancel,
        );
    }

    fn fail_unresumable_video_task(&self, id: &str, reason: &str) {
        let updated = {
            let mut cancels = self.video_cancels.lock().unwrap();
            if let Some(prev) = cancels.remove(id) {
                prev.cancel();
            }
            let mut g = self.video_tasks.lock().unwrap();
            let Some(t) = g.iter_mut().find(|x| x.id == id) else {
                return;
            };
            if matches!(
                t.phase.trim().to_ascii_uppercase().as_str(),
                "DONE" | "FAILED"
            ) {
                return;
            }
            t.phase = "FAILED".to_string();
            t.detail = reason.to_string();
            t.updated = now_epoch_ms();
            t.clone()
        };
        if let Err(err) = self.db.upsert_video_task(&updated, "") {
            tracing::warn!(task_id = %id, error = %err, "回写不可恢复视频任务 FAILED 失败");
        }
        let _ = self.events_tx.send(ServerEvent::Invalidate {
            scope: invalidate_scopes::VIDEO_GEN.to_string(),
            id: Some(id.to_string()),
            reply_id: None,
            message: None,
            versions: None,
        });
    }

    pub fn delete_video_task(&self, id: &str) {
        {
            let mut cancels = self.video_cancels.lock().unwrap();
            if let Some(tok) = cancels.remove(id) {
                tok.cancel();
            }
            let mut g = self.video_tasks.lock().unwrap();
            g.retain(|x| x.id != id);
        }
        let _ = self.db.delete_video_task(id);
        if is_safe_video_id(id) {
            let _ = fs::remove_file(self.videos_dir.join(format!("{id}.mp4")));
        }
    }

    pub fn video_file_path(&self, id: &str) -> Option<PathBuf> {
        if !is_safe_video_id(id) {
            return None;
        }
        let p = self.videos_dir.join(format!("{id}.mp4"));
        p.is_file().then_some(p)
    }
}

/// 严格解析可选正整数 `u32`：省略或 `null` 返回 `Ok(None)`；`0`、空串、负数、小数或超出 `u32::MAX` 一律显式拒收（禁止 `as u32` 静默截断）。
pub(crate) fn parse_optional_positive_u32(
    val: Option<&Value>,
    label: &str,
) -> Result<Option<u32>, String> {
    match val {
        None | Some(Value::Null) => Ok(None),
        Some(v) => {
            let parsed = v
                .as_u64()
                .and_then(|n| u32::try_from(n).ok())
                .filter(|&n| n > 0);
            match parsed {
                Some(n) => Ok(Some(n)),
                None => Err(format!("参数 {label} 必须是 ≥ 1 且不超过 {} 的正整数", u32::MAX)),
            }
        }
    }
}

fn is_safe_video_id(id: &str) -> bool {
    let t = id.trim();
    !t.is_empty()
        && t == id
        && !t.contains('/')
        && !t.contains('\\')
        && !t.contains("..")
        && !t.contains('\0')
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::media::MediaStore;
    use crate::r2_media::R2MediaStore;
    use mio_db::MioDb;
    use mio_llm::LlmClient;
    use serde_json::json;
    use tokio::sync::broadcast;

    #[test]
    fn parse_optional_positive_u32_enforces_dirty_input_boundaries() {
        assert_eq!(parse_optional_positive_u32(None, "duration").unwrap(), None);
        assert_eq!(
            parse_optional_positive_u32(Some(&Value::Null), "duration").unwrap(),
            None
        );
        assert_eq!(
            parse_optional_positive_u32(Some(&json!(5)), "duration").unwrap(),
            Some(5)
        );
        for bad in [
            json!(0),
            json!(-3),
            json!(""),
            json!("5"),
            json!(4_294_967_296u64), // u32::MAX + 1，旧代码 `as u32` 会静默截断成 0！
            json!(1.5),
        ] {
            assert!(
                parse_optional_positive_u32(Some(&bad), "duration").is_err(),
                "dirty duration {bad} must be rejected"
            );
        }
    }

    #[tokio::test]
    async fn submit_video_rejects_zero_duration_and_resume_marks_missing_profile_failed() {
        let dir = std::env::temp_dir().join(format!("mio-vid-prof-{}", Uuid::new_v4()));
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let (tx, _) = broadcast::channel(64);
        let media = MediaStore::open(dir.join("media"));
        let r2 = R2MediaStore::open(media.root(), db.cipher().clone());
        let store = CreationProfileStore::open(&dir, db.clone(), LlmClient::default(), media, r2, tx);

        store
            .save_video_profile(VideoAccessDto {
                profile: json!({
                    "id": "vp-1",
                    "name": "Test Video",
                    "baseUrl": "http://127.0.0.1:9",
                    "protocol": "OpenAI",
                    "wireId": "sora-2"
                }),
                api_key: "sk-vid".into(),
            })
            .unwrap();

        let mut bad_args = serde_json::Map::new();
        bad_args.insert("duration".into(), json!(0));
        let err = store
            .submit_video_task(VideoSubmitDto {
                profile_id: "vp-1".into(),
                prompt: "cat".into(),
                owner: "s1".into(),
                operation: "op".into(),
                arguments: Some(bad_args),
                offer: None,
            })
            .expect_err("duration=0 must be rejected");
        assert!(err.contains("duration"), "unexpected err: {err}");

        // 模拟进程重启后视频配置被删除、任务停在 RUNNING：调用 resume_video_task 必须置为 FAILED
        let stuck = VideoTaskDto {
            id: "vid-stuck-1".into(),
            owner: "s1".into(),
            prompt: "p".into(),
            profile_name: "Deleted Profile".into(),
            phase: "RUNNING".into(),
            detail: "running".into(),
            updated: 1,
            duration_ms: 0,
            width: 0,
            height: 0,
        };
        db.upsert_video_task(&stuck, "vp-deleted").unwrap();
        store.video_tasks.lock().unwrap().push(stuck);

        store.resume_video_task("vid-stuck-1");
        let after = store.get_video_task("vid-stuck-1").unwrap();
        assert_eq!(
            after.phase, "FAILED",
            "unresumable video task must transition to FAILED instead of staying RUNNING"
        );
        let _ = std::fs::remove_dir_all(&dir);
    }
}
