use mio_model::RunCheckpoint;
use std::fs;
use std::path::{Path, PathBuf};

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
        let tmp = self.dir.join(format!("{safe}.tmp"));
        let data = serde_json::to_string_pretty(cp).map_err(|e| e.to_string())?;
        fs::write(&tmp, data).map_err(|e| e.to_string())?;
        fs::rename(&tmp, &target).map_err(|e| {
            let _ = fs::remove_file(&tmp);
            e.to_string()
        })
    }

    pub fn load(&self, run_id: &str) -> Option<RunCheckpoint> {
        let safe = sanitize_id(run_id).ok()?;
        let raw = fs::read_to_string(self.dir.join(format!("{safe}.json"))).ok()?;
        serde_json::from_str(&raw).ok()
    }

    pub fn list_all(&self) -> Vec<RunCheckpoint> {
        let Ok(rd) = fs::read_dir(&self.dir) else {
            return Vec::new();
        };
        let mut out = Vec::new();
        for entry in rd.flatten() {
            let path = entry.path();
            if path.extension().and_then(|s| s.to_str()) != Some("json") {
                continue;
            }
            if let Ok(raw) = fs::read_to_string(&path) {
                if let Ok(cp) = serde_json::from_str::<RunCheckpoint>(&raw) {
                    out.push(cp);
                }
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

    pub fn mark_terminal(&self, run_id: &str, status: &str, updated_at: i64) {
        if let Some(mut cp) = self.load(run_id) {
            cp.status = status.to_string();
            cp.updated_at = updated_at;
            let _ = self.save(&cp);
        }
    }

    pub fn delete(&self, run_id: &str) {
        if let Ok(safe) = sanitize_id(run_id) {
            let _ = fs::remove_file(self.dir.join(format!("{safe}.json")));
        }
    }
}

fn sanitize_id(raw: &str) -> Result<String, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty()
        || trimmed.contains('/')
        || trimmed.contains('\\')
        || trimmed.contains("..")
    {
        return Err(format!("非法检查点 ID：{raw}"));
    }
    Ok(trimmed.to_string())
}
