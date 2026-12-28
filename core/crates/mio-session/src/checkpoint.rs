use mio_model::RunCheckpoint;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};

static NEXT_CHECKPOINT_TMP_SEQ: AtomicU64 = AtomicU64::new(1);

const MAX_CHECKPOINT_JSON_BYTES: u64 = 2 * 1024 * 1024;

fn read_checkpoint_bounded(path: &Path) -> Option<RunCheckpoint> {
    use std::io::Read;
    let file = fs::File::open(path).ok()?;
    let meta = file.metadata().ok()?;
    if !meta.is_file() || meta.len() > MAX_CHECKPOINT_JSON_BYTES {
        return None;
    }
    let mut bytes = Vec::with_capacity((meta.len() as usize).min(MAX_CHECKPOINT_JSON_BYTES as usize));
    file.take(MAX_CHECKPOINT_JSON_BYTES + 1)
        .read_to_end(&mut bytes)
        .ok()?;
    if (bytes.len() as u64) > MAX_CHECKPOINT_JSON_BYTES {
        return None;
    }
    serde_json::from_slice(&bytes).ok()
}

/// 步级持久化检查点仓库（`<root>/checkpoints/<run_id>.json`），支持进程意外重启后的中断识别与续跑。
#[derive(Debug, Clone)]
pub struct CheckpointStore {
    dir: PathBuf,
}

impl CheckpointStore {
    pub fn open(root: impl AsRef<Path>) -> Self {
        let dir = root.as_ref().join("checkpoints");
        let _ = fs::create_dir_all(&dir);
        Self { dir }
    }

    pub fn save(&self, cp: &RunCheckpoint) -> Result<(), String> {
        let safe = sanitize_id(&cp.run_id)?;
        fs::create_dir_all(&self.dir).map_err(|e| e.to_string())?;
        let target = self.dir.join(format!("{safe}.json"));
        let seq = NEXT_CHECKPOINT_TMP_SEQ.fetch_add(1, Ordering::Relaxed);
        let tmp = self
            .dir
            .join(format!("{safe}.{}.{seq}.tmp", std::process::id()));
        let data = serde_json::to_string_pretty(cp).map_err(|e| e.to_string())?;
        fs::write(&tmp, data).map_err(|e| {
            let _ = fs::remove_file(&tmp);
            e.to_string()
        })?;
        fs::rename(&tmp, &target).map_err(|e| {
            let _ = fs::remove_file(&tmp);
            e.to_string()
        })
    }

    pub fn load(&self, run_id: &str) -> Option<RunCheckpoint> {
        let safe = sanitize_id(run_id).ok()?;
        read_checkpoint_bounded(&self.dir.join(format!("{safe}.json")))
    }

    pub fn list_all(&self) -> Vec<RunCheckpoint> {
        let Ok(rd) = fs::read_dir(&self.dir) else {
            return Vec::new();
        };
        let mut out = Vec::new();
        for entry in rd.flatten() {
            let path = entry.path();
            if !mio_model::path_has_ext_ignore_ascii_case(&path, "json") {
                continue;
            }
            if let Some(cp) = read_checkpoint_bounded(&path) {
                out.push(cp);
            }
        }
        out.sort_by_key(|a| std::cmp::Reverse(a.updated_at));
        out
    }

    pub fn list_incomplete(&self) -> Vec<RunCheckpoint> {
        self.list_all()
            .into_iter()
            .filter(|c| c.status == "RUNNING")
            .collect()
    }

    /// 返回指定会话最近更新的运行检查点（用于事件广播 Lagged 后核实真实终态，绝不误报 COMPLETED）。
    pub fn latest_for_session(&self, session_id: &str) -> Option<RunCheckpoint> {
        self.list_all()
            .into_iter()
            .find(|c| c.session_id == session_id)
    }

    pub fn mark_terminal(&self, run_id: &str, status: &str, updated_at: i64) {
        if let Some(mut cp) = self.load(run_id) {
            cp.status = status.to_string();
            cp.updated_at = updated_at;
            if let Err(err) = self.save(&cp) {
                tracing::warn!(run_id = %run_id, error = %err, "更新检查点终态失败");
            }
        }
    }

    /// 进程重启启动时执行：将残留 `RUNNING` 检查点收口为 `INTERRUPTED` 并按上限裁剪历史终态检查点（防磁盘无限增长）。
    pub fn reconcile_and_prune_on_startup(&self, now_ms: i64, keep_recent: usize) -> usize {
        let mut recovered = 0usize;
        let all = self.list_all();
        for mut cp in all.iter().cloned() {
            if cp.status == "RUNNING" {
                cp.status = "INTERRUPTED".to_string();
                cp.updated_at = now_ms;
                let _ = self.save(&cp);
                recovered += 1;
            }
        }
        let terminal: Vec<RunCheckpoint> = self
            .list_all()
            .into_iter()
            .filter(|c| c.status != "RUNNING")
            .collect();
        if terminal.len() > keep_recent {
            for old in &terminal[keep_recent..] {
                self.delete(&old.run_id);
            }
        }
        recovered
    }

    pub fn delete(&self, run_id: &str) {
        if let Ok(safe) = sanitize_id(run_id) {
            let _ = fs::remove_file(self.dir.join(format!("{safe}.json")));
        }
    }

    pub fn delete_for_session(&self, session_id: &str) -> usize {
        let mut removed = 0usize;
        for cp in self.list_all() {
            if cp.session_id == session_id {
                self.delete(&cp.run_id);
                removed += 1;
            }
        }
        removed
    }
}

fn sanitize_id(raw: &str) -> Result<String, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty()
        || trimmed.len() > 128
        || trimmed == "."
        || trimmed.contains('/')
        || trimmed.contains('\\')
        || trimmed.contains("..")
        || trimmed.contains(':')
        || trimmed.contains('\0')
        || trimmed.ends_with('.')
        || trimmed.chars().any(char::is_control)
    {
        return Err(format!("非法检查点 ID：{raw}"));
    }
    Ok(trimmed.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sanitize_id_blocks_ads_nul_control_and_dot_ids() {
        for bad in ["", ".", "..", "a/b", "a\\b", "run:ads", "run\0id", "run.", "a\nb"] {
            assert!(sanitize_id(bad).is_err(), "must reject {bad:?}");
        }
        assert_eq!(sanitize_id("run-123_abc").unwrap(), "run-123_abc");
    }
}
