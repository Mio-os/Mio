use mio_model::{
    Workspace, WorkspaceInstructionEntryDto, WorkspaceNoticeDto, WorkspaceSourcesResponseDto,
};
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
        let mut list: Vec<Workspace> =
            read_json_with_cap(&meta_file, MAX_WORKSPACES_JSON_BYTES).unwrap_or_default();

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
        crate::container_validate::validate_host_root_registration(trimmed_path, &protected, "工作区")?;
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
        let mut next = guard.clone();
        next.push(ws.clone());
        persist_list(&self.meta_file, &next)?;
        *guard = next;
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
        if avatar.len() > MAX_WORKSPACE_AVATAR_BYTES {
            return Err(format!(
                "INVALID_AVATAR:工作区头像体积超过 {} MiB 上限",
                MAX_WORKSPACE_AVATAR_BYTES / (1024 * 1024)
            ));
        }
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

/// 扫描指定根目录内的项目指令文件（`AGENTS.md`/`CLAUDE.md`/`GEMINI.md`）与项目技能目录。
pub fn inspect_workspace_sources(root_dir: &Path) -> WorkspaceSourcesResponseDto {
    if !root_dir.is_dir() {
        return WorkspaceSourcesResponseDto {
            available: false,
            instructions: Vec::new(),
            skills: Vec::new(),
            notices: Vec::new(),
        };
    }
    let canon_root = fs::canonicalize(root_dir).ok();
    let mut instructions = Vec::new();
    for name in ["AGENTS.md", "CLAUDE.md", "GEMINI.md"] {
        let p = root_dir.join(name);
        let contained = match (&canon_root, fs::canonicalize(&p)) {
            (Some(cr), Ok(cp)) => mio_model::path_starts_with_os(&cp, cr) && cp.is_file(),
            _ => false,
        };
        if contained {
            instructions.push(WorkspaceInstructionEntryDto {
                path: name.to_string(),
                enabled: true,
            });
        }
    }
    let mut skill_set = std::collections::BTreeSet::new();
    for subdir in crate::skills::PROJECT_SKILL_SUBDIRS {
        let skills_dir = root_dir.join(subdir);
        let contained = canon_root
            .as_ref()
            .zip(fs::canonicalize(&skills_dir).ok())
            .is_some_and(|(cr, cp)| mio_model::path_starts_with_os(&cp, cr) && cp.is_dir());
        if !contained {
            continue;
        }
        if let Ok(rd) = fs::read_dir(&skills_dir) {
            for e in rd.flatten() {
                if !e
                    .file_type()
                    .map(|t| t.is_dir() && !t.is_symlink())
                    .unwrap_or(false)
                {
                    continue;
                }
                let reg_md = fs::symlink_metadata(e.path().join("SKILL.md"))
                    .is_ok_and(|m| m.file_type().is_file() && !m.file_type().is_symlink());
                if reg_md || *subdir == ".mio/skills" {
                    skill_set.insert(e.file_name().to_string_lossy().to_string());
                }
            }
        }
    }
    let skills: Vec<String> = skill_set.into_iter().collect();
    WorkspaceSourcesResponseDto {
        available: true,
        instructions,
        skills,
        notices: Vec::<WorkspaceNoticeDto>::new(),
    }
}

const MAX_SMALL_JSON_BYTES: u64 = 2 * 1024 * 1024;
const MAX_WORKSPACES_JSON_BYTES: u64 = 32 * 1024 * 1024;
const MAX_WORKSPACE_AVATAR_BYTES: usize = 4 * 1024 * 1024;

pub(crate) fn read_json_with_cap<T: serde::de::DeserializeOwned>(
    path: &Path,
    max_bytes: u64,
) -> Option<T> {
    use std::io::Read;
    let file = fs::File::open(path).ok()?;
    let meta = file.metadata().ok()?;
    if !meta.is_file() || meta.len() > max_bytes {
        return None;
    }
    let mut bytes = Vec::with_capacity((meta.len() as usize).min(max_bytes as usize));
    file.take(max_bytes.saturating_add(1))
        .read_to_end(&mut bytes)
        .ok()?;
    if (bytes.len() as u64) > max_bytes {
        return None;
    }
    serde_json::from_slice(&bytes).ok()
}

pub(crate) fn read_json_bounded<T: serde::de::DeserializeOwned>(path: &Path) -> Option<T> {
    read_json_with_cap(path, MAX_SMALL_JSON_BYTES)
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn workspaces_store_loads_multi_megabyte_avatar_json_and_caps_oversized_avatar() {
        let root = std::env::temp_dir().join(format!("mio-ws-avatar-cap-{}", Uuid::new_v4()));
        let meta = root.join("workspaces.json");
        let default_dir = root.join("default");
        let store = WorkspaceStore::open(&meta, &default_dir);

        // 3 MiB data URL (>2 MiB old small cap, <=4 MiB single avatar cap) must persist & reload cleanly
        let big_ok = format!("data:image/png;base64,{}", "A".repeat(3 * 1024 * 1024));
        assert!(store.update_avatar(DEFAULT_WORKSPACE_ID, &big_ok).unwrap());
        let reopened = WorkspaceStore::open(&meta, &default_dir);
        let ws = reopened.get(DEFAULT_WORKSPACE_ID).expect("default workspace survives reload");
        assert_eq!(ws.avatar.len(), big_ok.len());

        // >4 MiB avatar must be rejected with INVALID_AVATAR without corrupting state
        let too_big = "B".repeat(MAX_WORKSPACE_AVATAR_BYTES + 1);
        let err = reopened
            .update_avatar(DEFAULT_WORKSPACE_ID, &too_big)
            .expect_err("oversized avatar must be rejected");
        assert!(err.starts_with("INVALID_AVATAR:"));
        assert_eq!(
            reopened.get(DEFAULT_WORKSPACE_ID).unwrap().avatar.len(),
            big_ok.len()
        );

        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn create_does_not_mutate_memory_when_persist_fails() {
        let root = std::env::temp_dir().join(format!("mio-ws-create-fail-{}", Uuid::new_v4()));
        let default_dir = root.join("default");
        let meta_as_dir = root.join("workspaces.json");
        let new_ws_dir = root.join("project-a");
        fs::create_dir_all(&new_ws_dir).unwrap();
        // Pre-seed valid default store, then replace meta_file with a directory so rename fails.
        let store = WorkspaceStore::open(&meta_as_dir, &default_dir);
        let before = store.list().len();
        let _ = fs::remove_file(&meta_as_dir);
        fs::create_dir_all(&meta_as_dir).unwrap();

        let err = store
            .create("Project A", &new_ws_dir.to_string_lossy())
            .expect_err("persist failure must propagate");
        assert!(!err.is_empty());
        assert_eq!(
            store.list().len(),
            before,
            "failed create must not leak phantom workspace into memory"
        );

        let _ = fs::remove_dir_all(&root);
    }
}
