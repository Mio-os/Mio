use mio_model::Workspace;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::{SystemTime, UNIX_EPOCH};
use uuid::Uuid;

pub const DEFAULT_WORKSPACE_ID: &str = "default";

/// 工作区元数据仓库（`workspaces.json`，首次启动自动播种「默认工作区」，删记录绝不删磁盘目录）。
pub struct WorkspaceStore {
    meta_file: PathBuf,
    default_dir: PathBuf,
    data_dir: Option<PathBuf>,
    lock: Mutex<Vec<Workspace>>,
}

impl WorkspaceStore {
    pub fn open(meta_file: impl Into<PathBuf>, default_dir: impl Into<PathBuf>) -> Self {
        let meta_file = meta_file.into();
        let default_dir = default_dir.into();
        let _ = fs::create_dir_all(&default_dir);

        let meta_existed = meta_file.exists();
        let mut list: Vec<Workspace> = read_json_bounded(&meta_file).unwrap_or_default();

        if !meta_existed && list.is_empty() {
            let now = now_ms();
            list.push(Workspace {
                id: DEFAULT_WORKSPACE_ID.to_string(),
                name: "默认工作区".to_string(),
                path: default_dir.to_string_lossy().to_string(),
                avatar: String::new(),
                created_at: now,
                updated_at: now,
            });
            let _ = persist_list(&meta_file, &list);
        }

        Self {
            meta_file,
            default_dir,
            data_dir: None,
            lock: Mutex::new(list),
        }
    }

    pub fn with_data_dir(mut self, data_dir: impl Into<PathBuf>) -> Self {
        self.data_dir = Some(data_dir.into());
        self
    }

    pub fn default_dir(&self) -> &Path {
        &self.default_dir
    }

    pub fn list(&self) -> Vec<Workspace> {
        self.lock.lock().expect("workspace lock poisoned").clone()
    }

    pub fn get(&self, id: &str) -> Option<Workspace> {
        self.lock
            .lock()
            .expect("workspace lock poisoned")
            .iter()
            .find(|w| w.id == id)
            .cloned()
    }

    pub fn resolve_dir(&self, workspace_id: Option<&str>) -> PathBuf {
        if let Some(id) = workspace_id.filter(|s| !s.trim().is_empty()) {
            if let Some(ws) = self.get(id) {
                let p = PathBuf::from(&ws.path);
                if p.exists() {
                    return p;
                }
            }
        }
        self.default_dir.clone()
    }

    pub fn create(&self, name: &str, path: &str) -> Result<Workspace, String> {
        let trimmed_name = name.trim();
        let trimmed_path = path.trim();
        if trimmed_name.is_empty() {
            return Err("工作区名称不能为空".to_string());
        }
        if trimmed_path.is_empty() {
            return Err("工作区路径不能为空".to_string());
        }
        let mut protected: Vec<&Path> = Vec::new();
        if let Some(ref dd) = self.data_dir {
            protected.push(dd.as_path());
        }
        if let Some(parent) = self.meta_file.parent() {
            protected.push(parent);
        }
        crate::workenv_validate::validate_host_root_registration(trimmed_path, &protected, "工作区")?;
        let now = now_ms();
        let ws = Workspace {
            id: Uuid::new_v4().to_string(),
            name: trimmed_name.to_string(),
            path: trimmed_path.to_string(),
            avatar: String::new(),
            created_at: now,
            updated_at: now,
        };
        let mut guard = self.lock.lock().expect("workspace lock poisoned");
        guard.push(ws.clone());
        persist_list(&self.meta_file, &guard)?;
        Ok(ws)
    }

    pub fn rename(&self, id: &str, name: &str) -> Result<bool, String> {
        let trimmed = name.trim();
        if trimmed.is_empty() {
            return Err("工作区名称不能为空".to_string());
        }
        let mut guard = self.lock.lock().expect("workspace lock poisoned");
        let Some(idx) = guard.iter().position(|w| w.id == id) else {
            return Ok(false);
        };
        let mut next = guard.clone();
        next[idx].name = trimmed.to_string();
        next[idx].updated_at = now_ms();
        persist_list(&self.meta_file, &next)?;
        *guard = next;
        Ok(true)
    }

    pub fn update_avatar(&self, id: &str, avatar: &str) -> Result<bool, String> {
        let mut guard = self.lock.lock().expect("workspace lock poisoned");
        let Some(idx) = guard.iter().position(|w| w.id == id) else {
            return Ok(false);
        };
        let mut next = guard.clone();
        next[idx].avatar = avatar.to_string();
        next[idx].updated_at = now_ms();
        persist_list(&self.meta_file, &next)?;
        *guard = next;
        Ok(true)
    }

    /// 仅移除工作区元数据记录，绝不删除宿主机磁盘目录。
    pub fn delete(&self, id: &str) -> Result<bool, String> {
        let mut guard = self.lock.lock().expect("workspace lock poisoned");
        let mut next = guard.clone();
        let before = next.len();
        next.retain(|w| w.id != id);
        if next.len() != before {
            persist_list(&self.meta_file, &next)?;
            *guard = next;
            return Ok(true);
        }
        Ok(false)
    }
}

const MAX_SMALL_JSON_BYTES: u64 = 2 * 1024 * 1024;

pub(crate) fn read_json_bounded<T: serde::de::DeserializeOwned>(path: &Path) -> Option<T> {
    let meta = fs::metadata(path).ok()?;
    if !meta.is_file() || meta.len() > MAX_SMALL_JSON_BYTES {
        return None;
    }
    let raw = fs::read_to_string(path).ok()?;
    serde_json::from_str(&raw).ok()
}

pub(crate) fn atomic_write_bytes(path: &Path, bytes: &[u8]) -> Result<(), String> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    let file_name = path
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("data.json");
    let tmp = path.with_file_name(format!(".{file_name}.{}.tmp", uuid::Uuid::new_v4().simple()));
    if let Err(e) = fs::write(&tmp, bytes) {
        let _ = fs::remove_file(&tmp);
        return Err(e.to_string());
    }
    if let Err(e) = fs::rename(&tmp, path) {
        let _ = fs::remove_file(&tmp);
        return Err(e.to_string());
    }
    Ok(())
}

fn persist_list(meta_file: &Path, list: &[Workspace]) -> Result<(), String> {
    let json = serde_json::to_string_pretty(list).map_err(|e| e.to_string())?;
    atomic_write_bytes(meta_file, json.as_bytes())
}

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}
