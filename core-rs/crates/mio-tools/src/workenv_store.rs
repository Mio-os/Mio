//! WorkEnv 工作环境仓库（严格对齐 JVM `WorkEnvRoutes.kt` 全 23 路由）。

use crate::patch_git::export_workspace_zip;
use crate::registry::resolve_safe_path;
use mio_model::{
    WorkEnv, WorkEnvCapability, WorkEnvExtension, WorkEnvFileEntry, WorkEnvFileText, WorkEnvKind,
    WorkEnvStats, WorkspaceInstructionEntryDto, WorkspaceNoticeDto, WorkspaceSourcesResponseDto,
};
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};
use uuid::Uuid;

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
struct PersistedWorkEnvs {
    #[serde(default)]
    envs: Vec<WorkEnv>,
    #[serde(default)]
    extensions: HashMap<String, WorkEnvExtension>,
}

/// 节点级 WorkEnv 元数据与文件引擎（`<data_dir>/workenvs/`）。
#[derive(Clone)]
pub struct WorkEnvStore {
    root: PathBuf,
    default_dir: PathBuf,
    index_file: PathBuf,
    state: Arc<Mutex<PersistedWorkEnvs>>,
}

impl WorkEnvStore {
    pub fn open(data_dir: &Path, default_dir: PathBuf) -> Self {
        let root = data_dir.join("workenvs");
        let _ = fs::create_dir_all(&root);
        let index_file = root.join("index.json");
        let loaded: PersistedWorkEnvs = fs::read_to_string(&index_file)
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default();
        Self {
            root,
            default_dir,
            index_file,
            state: Arc::new(Mutex::new(loaded)),
        }
    }

    pub fn list(&self) -> Vec<WorkEnv> {
        let mut envs = self.state.lock().expect("workenv lock poisoned").envs.clone();
        envs.sort_by_key(|e| std::cmp::Reverse(e.updated_at));
        envs
    }

    pub fn get(&self, id: &str) -> Option<WorkEnv> {
        self.state
            .lock()
            .expect("workenv lock poisoned")
            .envs
            .iter()
            .find(|e| e.id == id)
            .cloned()
    }

    pub fn create(&self, name: &str) -> Result<WorkEnv, String> {
        let clean = name.trim();
        let display = if clean.is_empty() { "新工作环境" } else { clean };
        let id = Uuid::new_v4().to_string();
        let dir = self.root.join(&id);
        fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
        let now = now_ms();
        let env = WorkEnv {
            id: id.clone(),
            name: display.to_string(),
            created_at: now,
            updated_at: now,
            kind: WorkEnvKind::HostSandbox,
            host_path: dir.to_string_lossy().to_string(),
        };
        let mut g = self.state.lock().expect("workenv lock poisoned");
        g.envs.push(env.clone());
        g.extensions.entry(id).or_default();
        self.persist_locked(&g)?;
        Ok(env)
    }

    pub fn create_host(
        &self,
        name: &str,
        host_path: &str,
        direct_access: bool,
    ) -> Result<WorkEnv, String> {
        let trimmed_path = host_path.trim();
        if trimmed_path.is_empty() {
            return Err("宿主机目录路径不能为空".to_string());
        }
        let path_buf = PathBuf::from(trimmed_path);
        if !path_buf.is_dir() {
            return Err(format!("宿主机目录不存在：{trimmed_path}"));
        }
        let clean_name = name.trim();
        let display = if clean_name.is_empty() {
            path_buf
                .file_name()
                .and_then(|s| s.to_str())
                .unwrap_or("宿主机环境")
                .to_string()
        } else {
            clean_name.to_string()
        };
        let id = Uuid::new_v4().to_string();
        let now = now_ms();
        let env = WorkEnv {
            id: id.clone(),
            name: display,
            created_at: now,
            updated_at: now,
            kind: if direct_access {
                WorkEnvKind::HostDirect
            } else {
                WorkEnvKind::HostSandbox
            },
            host_path: path_buf.to_string_lossy().to_string(),
        };
        let mut g = self.state.lock().expect("workenv lock poisoned");
        g.envs.push(env.clone());
        g.extensions.insert(
            id,
            WorkEnvExtension {
                global: direct_access,
                native_shell: direct_access,
            },
        );
        self.persist_locked(&g)?;
        Ok(env)
    }

    pub fn rename(&self, id: &str, name: &str) -> Result<bool, String> {
        let mut g = self.state.lock().expect("workenv lock poisoned");
        let Some(env) = g.envs.iter_mut().find(|e| e.id == id) else {
            return Ok(false);
        };
        env.name = name.trim().to_string();
        env.updated_at = now_ms();
        self.persist_locked(&g)?;
        Ok(true)
    }

    pub fn delete(&self, id: &str) -> Result<bool, String> {
        let mut g = self.state.lock().expect("workenv lock poisoned");
        let before = g.envs.len();
        g.envs.retain(|e| e.id != id);
        g.extensions.remove(id);
        let removed = g.envs.len() < before;
        if removed {
            // 仅删除受控沙箱目录，绝不删除用户绑定宿主机目录
            let managed = self.root.join(id);
            if managed.is_dir() {
                let _ = fs::remove_dir_all(&managed);
            }
            self.persist_locked(&g)?;
        }
        Ok(removed)
    }

    pub fn extension(&self, id: &str) -> Option<WorkEnvExtension> {
        let g = self.state.lock().expect("workenv lock poisoned");
        if !g.envs.iter().any(|e| e.id == id) {
            return None;
        }
        Some(g.extensions.get(id).cloned().unwrap_or_default())
    }

    pub fn set_extension(&self, id: &str, ext: WorkEnvExtension) -> Result<bool, String> {
        let mut g = self.state.lock().expect("workenv lock poisoned");
        if !g.envs.iter().any(|e| e.id == id) {
            return Ok(false);
        }
        g.extensions.insert(id.to_string(), ext);
        self.persist_locked(&g)?;
        Ok(true)
    }

    pub fn root_dir(&self, id: &str) -> Option<PathBuf> {
        if id.trim().is_empty() || id == "default" {
            return Some(self.default_dir.clone());
        }
        let env = self.get(id)?;
        let p = if env.host_path.trim().is_empty() {
            self.root.join(&env.id)
        } else {
            PathBuf::from(&env.host_path)
        };
        Some(p)
    }

    pub fn resolve_work_directory(&self, id: &str, raw_path: &str) -> String {
        let base = self
            .root_dir(id)
            .unwrap_or_else(|| self.default_dir.clone());
        let trimmed = raw_path.trim();
        if trimmed.is_empty() {
            return base.to_string_lossy().to_string();
        }
        let cand = Path::new(trimmed);
        let resolved = if cand.is_absolute() {
            cand.to_path_buf()
        } else {
            resolve_safe_path(&base, trimmed).unwrap_or_else(|_| base.clone())
        };
        resolved.to_string_lossy().to_string()
    }

    pub fn capabilities(&self) -> WorkEnvCapability {
        let has_rg = which_exists("rg");
        let shell_name = if cfg!(target_os = "windows") {
            "powershell".to_string()
        } else {
            std::env::var("SHELL").unwrap_or_else(|_| "/bin/sh".to_string())
        };
        WorkEnvCapability {
            abi: std::env::consts::ARCH.to_string(),
            ripgrep: has_rg,
            toybox: false,
            detail: format!("native host ({})", std::env::consts::OS),
            proot: false,
            rootfs_status: "HOST_NATIVE".to_string(),
            os_name: std::env::consts::OS.to_string(),
            shell_name,
            supports_container: false,
        }
    }

    pub fn stats(&self, id: &str) -> WorkEnvStats {
        let Some(root) = self.root_dir(id) else {
            return WorkEnvStats::default();
        };
        if !root.is_dir() {
            return WorkEnvStats::default();
        }
        let mut file_count = 0i32;
        let mut total_bytes = 0i64;
        let mut stack = vec![root];
        while let Some(dir) = stack.pop() {
            let Ok(rd) = fs::read_dir(&dir) else { continue };
            for item in rd.flatten() {
                let p = item.path();
                if let Ok(m) = item.metadata() {
                    if m.is_dir() {
                        if item.file_name() != ".git" && item.file_name() != "node_modules" {
                            stack.push(p);
                        }
                    } else {
                        file_count += 1;
                        total_bytes += m.len() as i64;
                    }
                }
            }
        }
        WorkEnvStats {
            file_count,
            total_bytes,
        }
    }

    pub fn list_files(&self, id: &str, rel_path: &str) -> Option<Vec<WorkEnvFileEntry>> {
        let root = self.root_dir(id)?;
        let target = resolve_safe_path(&root, rel_path).ok()?;
        if !target.is_dir() {
            return None;
        }
        let Ok(rd) = fs::read_dir(&target) else {
            return Some(Vec::new());
        };
        let mut out = Vec::new();
        for item in rd.flatten() {
            let path = item.path();
            let Ok(meta) = item.metadata() else { continue };
            let is_directory = meta.is_dir();
            let rel = path
                .strip_prefix(&root)
                .map(|p| p.to_string_lossy().replace('\\', "/"))
                .unwrap_or_default();
            let last_modified = meta
                .modified()
                .ok()
                .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
                .map(|d| d.as_millis() as i64)
                .unwrap_or(0);
            out.push(WorkEnvFileEntry {
                name: item.file_name().to_string_lossy().to_string(),
                rel_path: rel,
                is_directory,
                size_bytes: if is_directory { 0 } else { meta.len() as i64 },
                last_modified,
            });
        }
        out.sort_by(|a, b| b.is_directory.cmp(&a.is_directory).then_with(|| a.name.cmp(&b.name)));
        Some(out)
    }

    pub fn read_text(&self, id: &str, rel_path: &str, max_bytes: usize) -> Option<WorkEnvFileText> {
        let root = self.root_dir(id)?;
        let target = resolve_safe_path(&root, rel_path).ok()?;
        if !target.is_file() {
            return None;
        }
        let raw = fs::read(&target).ok()?;
        let total_bytes = raw.len() as i64;
        let cap = max_bytes.max(1024);
        let truncated = raw.len() > cap;
        let slice = if truncated { &raw[..cap] } else { &raw[..] };
        let is_binary = looks_binary(slice);
        if is_binary {
            return Some(WorkEnvFileText {
                text: String::new(),
                truncated,
                total_bytes,
                binary: true,
                encoding: "BINARY".to_string(),
            });
        }
        let text = String::from_utf8_lossy(slice).to_string();
        Some(WorkEnvFileText {
            text,
            truncated,
            total_bytes,
            binary: false,
            encoding: "UTF-8".to_string(),
        })
    }

    pub fn resolve_file(&self, id: &str, rel_path: &str) -> Option<PathBuf> {
        let root = self.root_dir(id)?;
        let target = resolve_safe_path(&root, rel_path).ok()?;
        target.is_file().then_some(target)
    }

    pub fn write_text(&self, id: &str, rel_path: &str, content: &str) -> bool {
        let Some(root) = self.root_dir(id) else {
            return false;
        };
        let Ok(target) = resolve_safe_path(&root, rel_path) else {
            return false;
        };
        if let Some(p) = target.parent() {
            if fs::create_dir_all(p).is_err() {
                return false;
            }
        }
        fs::write(target, content.as_bytes()).is_ok()
    }

    pub fn create_entry(&self, id: &str, rel_dir: &str, name: &str, is_directory: bool) -> bool {
        let Some(root) = self.root_dir(id) else {
            return false;
        };
        let clean = name.trim();
        if clean.is_empty() || clean.contains('/') || clean.contains('\\') || clean == ".." {
            return false;
        }
        let joined = if rel_dir.trim().is_empty() {
            clean.to_string()
        } else {
            format!("{}/{}", rel_dir.trim_end_matches('/'), clean)
        };
        let Ok(target) = resolve_safe_path(&root, &joined) else {
            return false;
        };
        if is_directory {
            fs::create_dir_all(target).is_ok()
        } else {
            if let Some(p) = target.parent() {
                let _ = fs::create_dir_all(p);
            }
            fs::write(target, b"").is_ok()
        }
    }

    pub fn import_file(&self, id: &str, rel_dir: &str, name: &str, bytes: &[u8]) -> Option<String> {
        let root = self.root_dir(id)?;
        let clean = Path::new(name)
            .file_name()
            .and_then(|s| s.to_str())?
            .trim();
        if clean.is_empty() {
            return None;
        }
        let joined = if rel_dir.trim().is_empty() {
            clean.to_string()
        } else {
            format!("{}/{}", rel_dir.trim_end_matches('/'), clean)
        };
        let target = resolve_safe_path(&root, &joined).ok()?;
        if let Some(p) = target.parent() {
            fs::create_dir_all(p).ok()?;
        }
        fs::write(&target, bytes).ok()?;
        Some(target.to_string_lossy().to_string())
    }

    pub fn delete_file(&self, id: &str, rel_path: &str) -> bool {
        let Some(root) = self.root_dir(id) else {
            return false;
        };
        if rel_path.trim().is_empty() {
            return false;
        }
        let Ok(target) = resolve_safe_path(&root, rel_path) else {
            return false;
        };
        if target == root || !target.exists() {
            return false;
        }
        if target.is_dir() {
            fs::remove_dir_all(target).is_ok()
        } else {
            fs::remove_file(target).is_ok()
        }
    }

    pub fn export_zip(&self, id: &str) -> Option<Vec<u8>> {
        let root = self.root_dir(id)?;
        if !root.is_dir() {
            return None;
        }
        export_workspace_zip(&root).ok()
    }

    pub fn inspect_workspace_sources(&self, root_dir: &Path) -> WorkspaceSourcesResponseDto {
        if !root_dir.is_dir() {
            return WorkspaceSourcesResponseDto {
                available: false,
                instructions: Vec::new(),
                skills: Vec::new(),
                notices: Vec::new(),
            };
        }
        let mut instructions = Vec::new();
        for name in ["AGENTS.md", "CLAUDE.md", "GEMINI.md"] {
            let p = root_dir.join(name);
            if p.is_file() {
                instructions.push(WorkspaceInstructionEntryDto {
                    path: name.to_string(),
                    enabled: true,
                });
            }
        }
        let mut skills = Vec::new();
        let skills_dir = root_dir.join(".mio").join("skills");
        if let Ok(rd) = fs::read_dir(&skills_dir) {
            for e in rd.flatten() {
                if e.file_type().map(|t| t.is_dir()).unwrap_or(false) {
                    skills.push(e.file_name().to_string_lossy().to_string());
                }
            }
        }
        skills.sort();
        WorkspaceSourcesResponseDto {
            available: true,
            instructions,
            skills,
            notices: Vec::<WorkspaceNoticeDto>::new(),
        }
    }

    pub fn all_root_dirs(&self) -> Vec<PathBuf> {
        let mut roots = vec![self.default_dir.clone(), self.root.clone()];
        let g = self.state.lock().expect("workenv lock poisoned");
        for e in &g.envs {
            if !e.host_path.trim().is_empty() {
                roots.push(PathBuf::from(&e.host_path));
            }
        }
        roots
    }

    fn persist_locked(&self, state: &PersistedWorkEnvs) -> Result<(), String> {
        fs::create_dir_all(&self.root).map_err(|e| e.to_string())?;
        let text = serde_json::to_string_pretty(state).map_err(|e| e.to_string())?;
        fs::write(&self.index_file, text).map_err(|e| e.to_string())
    }
}

fn looks_binary(bytes: &[u8]) -> bool {
    let sample = &bytes[..bytes.len().min(4096)];
    sample.contains(&0)
}

fn which_exists(cmd: &str) -> bool {
    let Some(paths) = std::env::var_os("PATH") else {
        return false;
    };
    for dir in std::env::split_paths(&paths) {
        if dir.join(cmd).is_file() {
            return true;
        }
        #[cfg(target_os = "windows")]
        if dir.join(format!("{cmd}.exe")).is_file() {
            return true;
        }
    }
    false
}

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}
