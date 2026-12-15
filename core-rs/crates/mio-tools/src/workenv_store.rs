//! WorkEnv 工作环境仓库（严格对齐 JVM `WorkEnvRoutes.kt` 全 23 路由）。

use crate::patch_git::export_workspace_zip;
use crate::platform::LinuxEnvBackend;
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
struct LegacyPersistedWorkEnvs {
    #[serde(default)]
    envs: Vec<WorkEnv>,
    #[serde(default)]
    extensions: HashMap<String, WorkEnvExtension>,
}

fn default_meta_format_version() -> i32 {
    1
}

/// 严格对齐 JVM `WorkEnvMeta.kt`（`<filesDir>/workenv/envs/<id>/meta.json`）。
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct WorkEnvMetaFile {
    #[serde(default = "default_meta_format_version")]
    format_version: i32,
    id: String,
    name: String,
    #[serde(default)]
    created_at: i64,
    #[serde(default)]
    updated_at: i64,
    #[serde(default)]
    ext_global: bool,
    #[serde(default)]
    ext_native_shell: bool,
    #[serde(default)]
    kind: WorkEnvKind,
    #[serde(default)]
    host_path: String,
}

impl WorkEnvMetaFile {
    fn to_domain(&self) -> WorkEnv {
        WorkEnv {
            id: self.id.clone(),
            name: self.name.clone(),
            created_at: self.created_at,
            updated_at: self.updated_at,
            kind: self.kind,
            host_path: self.host_path.clone(),
        }
    }

    fn extension(&self) -> WorkEnvExtension {
        WorkEnvExtension {
            global: self.ext_global,
            native_shell: self.ext_native_shell,
        }
    }
}

/// 节点级 WorkEnv 元数据与文件引擎（容器节点文件视野严格限定为已安装容器的 `envs/<id>/rootfs/`）。
#[derive(Clone)]
pub struct WorkEnvStore {
    root: PathBuf,
    default_dir: PathBuf,
    state: Arc<Mutex<HashMap<String, WorkEnvMetaFile>>>,
    linux_env: Option<Arc<dyn LinuxEnvBackend>>,
}

impl WorkEnvStore {
    pub fn open(data_dir: &Path, default_dir: PathBuf) -> Self {
        let root = data_dir.join("workenv").join("envs");
        let _ = fs::create_dir_all(&root);
        let mut loaded = scan_envs_dir(&root);
        // 兼容旧版 Rust `<data_dir>/workenvs/index.json`，一次性迁入标准 `workenv/envs/<id>/meta.json`
        let legacy_index = data_dir.join("workenvs").join("index.json");
        if let Ok(raw) = fs::read_to_string(&legacy_index) {
            if let Ok(legacy) = serde_json::from_str::<LegacyPersistedWorkEnvs>(&raw) {
                for env in legacy.envs {
                    if loaded.contains_key(&env.id) {
                        continue;
                    }
                    let ext = legacy.extensions.get(&env.id).cloned().unwrap_or_default();
                    let meta = WorkEnvMetaFile {
                        format_version: 1,
                        id: env.id.clone(),
                        name: env.name,
                        created_at: env.created_at,
                        updated_at: env.updated_at,
                        ext_global: ext.global,
                        ext_native_shell: ext.native_shell,
                        kind: env.kind,
                        host_path: env.host_path,
                    };
                    let env_dir = root.join(&meta.id);
                    let _ = fs::create_dir_all(env_dir.join("files"));
                    let _ = write_meta_atomic(&env_dir.join("meta.json"), &meta);
                    loaded.insert(meta.id.clone(), meta);
                }
            }
        }
        Self {
            root,
            default_dir,
            state: Arc::new(Mutex::new(loaded)),
            linux_env: None,
        }
    }

    pub fn with_linux_env(mut self, linux_env: Option<Arc<dyn LinuxEnvBackend>>) -> Self {
        self.linux_env = linux_env;
        self
    }

    pub fn list(&self) -> Vec<WorkEnv> {
        let mut envs: Vec<WorkEnv> = self
            .state
            .lock()
            .expect("workenv lock poisoned")
            .values()
            .map(WorkEnvMetaFile::to_domain)
            .collect();
        envs.sort_by_key(|e| e.created_at);
        envs
    }

    pub fn get(&self, id: &str) -> Option<WorkEnv> {
        self.state
            .lock()
            .expect("workenv lock poisoned")
            .get(id)
            .map(WorkEnvMetaFile::to_domain)
    }

    pub fn create(&self, name: &str) -> Result<WorkEnv, String> {
        self.create_with_kind(name, WorkEnvKind::HostSandbox)
    }

    pub fn create_with_kind(&self, name: &str, kind: WorkEnvKind) -> Result<WorkEnv, String> {
        let clean = name.trim();
        let display = if clean.is_empty() { "新工作环境" } else { clean };
        let id = Uuid::new_v4().to_string();
        let env_dir = self.root.join(&id);
        if matches!(kind, WorkEnvKind::AndroidProot) {
            fs::create_dir_all(&env_dir).map_err(|e| e.to_string())?;
        } else {
            fs::create_dir_all(env_dir.join("files")).map_err(|e| e.to_string())?;
        }
        let now = now_ms();
        let meta = WorkEnvMetaFile {
            format_version: 1,
            id: id.clone(),
            name: display.to_string(),
            created_at: now,
            updated_at: now,
            ext_global: true,
            ext_native_shell: true,
            kind,
            host_path: String::new(),
        };
        write_meta_atomic(&env_dir.join("meta.json"), &meta)?;
        let env = meta.to_domain();
        self.state
            .lock()
            .expect("workenv lock poisoned")
            .insert(id, meta);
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
        let env_dir = self.root.join(&id);
        fs::create_dir_all(env_dir.join("files")).map_err(|e| e.to_string())?;
        let now = now_ms();
        let meta = WorkEnvMetaFile {
            format_version: 1,
            id: id.clone(),
            name: display,
            created_at: now,
            updated_at: now,
            ext_global: direct_access,
            ext_native_shell: direct_access,
            kind: if direct_access {
                WorkEnvKind::HostDirect
            } else {
                WorkEnvKind::HostSandbox
            },
            host_path: path_buf.to_string_lossy().to_string(),
        };
        write_meta_atomic(&env_dir.join("meta.json"), &meta)?;
        let env = meta.to_domain();
        self.state
            .lock()
            .expect("workenv lock poisoned")
            .insert(id, meta);
        Ok(env)
    }

    pub fn rename(&self, id: &str, name: &str) -> Result<bool, String> {
        let trimmed = name.trim();
        if trimmed.is_empty() {
            return Err("工作环境名称不能为空".to_string());
        }
        let mut g = self.state.lock().expect("workenv lock poisoned");
        let Some(existing) = g.get(id) else {
            return Ok(false);
        };
        let mut next = existing.clone();
        next.name = trimmed.to_string();
        next.updated_at = now_ms();
        write_meta_atomic(&self.root.join(id).join("meta.json"), &next)?;
        g.insert(id.to_string(), next);
        Ok(true)
    }

    pub fn delete(&self, id: &str) -> Result<bool, String> {
        let mut g = self.state.lock().expect("workenv lock poisoned");
        let removed = g.remove(id).is_some();
        if removed {
            // 仅删除受控环境目录 workenv/envs/<id>/，绝不删除用户绑定宿主机真实目录
            let managed = self.root.join(id);
            if managed.is_dir() {
                let _ = fs::remove_dir_all(&managed);
            }
        }
        Ok(removed)
    }

    pub fn extension(&self, id: &str) -> Option<WorkEnvExtension> {
        self.state
            .lock()
            .expect("workenv lock poisoned")
            .get(id)
            .map(WorkEnvMetaFile::extension)
    }

    pub fn set_extension(&self, id: &str, ext: WorkEnvExtension) -> Result<bool, String> {
        let mut g = self.state.lock().expect("workenv lock poisoned");
        let Some(existing) = g.get(id) else {
            return Ok(false);
        };
        let mut next = existing.clone();
        next.ext_global = ext.global;
        next.ext_native_shell = ext.native_shell;
        next.updated_at = now_ms();
        write_meta_atomic(&self.root.join(id).join("meta.json"), &next)?;
        g.insert(id.to_string(), next);
        Ok(true)
    }

    pub fn root_dir(&self, id: &str) -> Option<PathBuf> {
        if id.trim().is_empty() || id == "default" {
            return Some(self.default_dir.clone());
        }
        let env = self.get(id)?;
        if !env.host_path.trim().is_empty() {
            return Some(PathBuf::from(&env.host_path));
        }
        // 容器节点（Android PRoot）严格只展示已安装容器的 envs/<id>/rootfs/，未安装返 None（绝不落去空 files/）
        if let Some(backend) = &self.linux_env {
            return backend.container_rootfs_dir(&env.id).filter(|p| p.is_dir());
        }
        if matches!(env.kind, WorkEnvKind::AndroidProot) {
            let rootfs = self.root.join(&env.id).join("rootfs");
            return rootfs.is_dir().then_some(rootfs);
        }
        let files_dir = self.root.join(&env.id).join("files");
        let _ = fs::create_dir_all(&files_dir);
        Some(files_dir)
    }

    pub fn resolve_work_directory(&self, id: &str, raw_path: &str) -> Option<String> {
        let base = self.root_dir(id)?;
        let trimmed = raw_path.trim();
        if trimmed.is_empty() {
            return Some(base.to_string_lossy().to_string());
        }
        let is_direct = self
            .get(id)
            .map(|e| matches!(e.kind, WorkEnvKind::HostDirect))
            .unwrap_or(false);
        let cand = Path::new(trimmed);
        let resolved = if cand.is_absolute() {
            if !is_direct {
                let canon_base = fs::canonicalize(&base).unwrap_or_else(|_| base.clone());
                let canon_cand = fs::canonicalize(cand).ok()?;
                if !canon_cand.starts_with(&canon_base) {
                    return None;
                }
                canon_cand
            } else {
                cand.to_path_buf()
            }
        } else {
            resolve_safe_path(&base, trimmed).ok()?
        };
        Some(resolved.to_string_lossy().to_string())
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
                if let Ok(m) = fs::symlink_metadata(&p) {
                    let ft = m.file_type();
                    if !ft.is_symlink() && ft.is_dir() {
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
        let canon_root = fs::canonicalize(&root).unwrap_or_else(|_| root.clone());
        let mut out = Vec::new();
        for item in rd.flatten() {
            let path = item.path();
            let Ok(meta) = fs::symlink_metadata(&path) else {
                continue;
            };
            let ft = meta.file_type();
            let (is_directory, size_bytes) = if ft.is_symlink() {
                // 容器内软链不越界追踪：仅当规范化后仍在 root 内且为目录才标目录，悬空/绝对软链按只读条目展示
                match fs::canonicalize(&path) {
                    Ok(real) if real.starts_with(&canon_root) => {
                        let real_is_dir = real.is_dir();
                        let sz = if real_is_dir {
                            0
                        } else {
                            fs::metadata(&real).map(|m| m.len() as i64).unwrap_or(0)
                        };
                        (real_is_dir, sz)
                    }
                    _ => (false, meta.len() as i64),
                }
            } else {
                let is_dir = ft.is_dir();
                (is_dir, if is_dir { 0 } else { meta.len() as i64 })
            };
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
                size_bytes,
                last_modified,
            });
        }
        out.sort_by(|a, b| b.is_directory.cmp(&a.is_directory).then_with(|| a.name.cmp(&b.name)));
        Some(out)
    }

    pub fn read_text(&self, id: &str, rel_path: &str, max_bytes: usize) -> Option<WorkEnvFileText> {
        use std::io::Read;
        let root = self.root_dir(id)?;
        let target = resolve_safe_path(&root, rel_path).ok()?;
        let meta = fs::metadata(&target).ok()?;
        if !meta.is_file() {
            return None;
        }
        let total_bytes = meta.len() as i64;
        let cap = max_bytes.max(1);
        let file = fs::File::open(&target).ok()?;
        let mut buf = Vec::new();
        file.take((cap as u64).saturating_add(1))
            .read_to_end(&mut buf)
            .ok()?;
        let truncated = buf.len() > cap;
        let raw_slice = if truncated { &buf[..cap] } else { &buf[..] };
        if looks_binary(raw_slice) {
            return Some(WorkEnvFileText {
                text: String::new(),
                truncated: false,
                total_bytes,
                binary: true,
                encoding: "BINARY".to_string(),
            });
        }
        let aligned = trim_incomplete_utf8_tail(raw_slice);
        let text = String::from_utf8_lossy(aligned).to_string();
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
        self.write_text_with_encoding(id, rel_path, content, "UTF-8")
    }

    pub fn write_text_with_encoding(
        &self,
        id: &str,
        rel_path: &str,
        content: &str,
        encoding_name: &str,
    ) -> bool {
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
        let encoded = encode_text_bytes(content, encoding_name);
        fs::write(target, encoded).is_ok()
    }

    pub fn create_entry(&self, id: &str, rel_dir: &str, name: &str, is_directory: bool) -> bool {
        let Some(root) = self.root_dir(id) else {
            return false;
        };
        let clean = name.trim();
        if clean.is_empty()
            || clean == "."
            || clean == ".."
            || clean.contains('/')
            || clean.contains('\\')
            || clean.contains(':')
            || clean.contains('\0')
        {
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
        if target == root || fs::symlink_metadata(&target).is_ok() {
            return false;
        }
        if is_directory {
            fs::create_dir_all(target).is_ok()
        } else {
            if let Some(p) = target.parent() {
                if fs::create_dir_all(p).is_err() {
                    return false;
                }
            }
            fs::OpenOptions::new()
                .write(true)
                .create_new(true)
                .open(target)
                .is_ok()
        }
    }

    pub fn import_file(&self, id: &str, rel_dir: &str, name: &str, bytes: &[u8]) -> Option<String> {
        let root = self.root_dir(id)?;
        let raw_name = name.trim();
        if raw_name.is_empty()
            || raw_name == "."
            || raw_name == ".."
            || raw_name.contains('/')
            || raw_name.contains('\\')
            || raw_name.contains(':')
            || raw_name.contains('\0')
        {
            return None;
        }
        let dir_prefix = rel_dir.trim().trim_matches('/');
        let parent_dir = if dir_prefix.is_empty() {
            root.clone()
        } else {
            resolve_safe_path(&root, dir_prefix).ok()?
        };
        fs::create_dir_all(&parent_dir).ok()?;

        // 若目标已存在则自动去重命名（foo.txt -> foo (1).txt），避免静默覆盖已有文件
        let (stem, ext) = match raw_name.rsplit_once('.') {
            Some((s, e)) if !s.is_empty() => (s, Some(e)),
            _ => (raw_name, None),
        };
        let mut final_name = raw_name.to_string();
        let mut idx = 1u32;
        loop {
            let candidate_rel = if dir_prefix.is_empty() {
                final_name.clone()
            } else {
                format!("{dir_prefix}/{final_name}")
            };
            let target = resolve_safe_path(&root, &candidate_rel).ok()?;
            if fs::symlink_metadata(&target).is_err() {
                fs::write(&target, bytes).ok()?;
                return Some(candidate_rel);
            }
            final_name = match ext {
                Some(e) => format!("{stem} ({idx}).{e}"),
                None => format!("{stem} ({idx})"),
            };
            idx = idx.saturating_add(1);
            if idx > 9999 {
                return None;
            }
        }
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
        let Ok(meta) = fs::symlink_metadata(&target) else {
            return false;
        };
        if target == root {
            return false;
        }
        if meta.file_type().is_dir() {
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
        for e in g.values() {
            if !e.host_path.trim().is_empty() {
                roots.push(PathBuf::from(&e.host_path));
            }
        }
        roots
    }
}

fn scan_envs_dir(root: &Path) -> HashMap<String, WorkEnvMetaFile> {
    let mut out = HashMap::new();
    let Ok(rd) = fs::read_dir(root) else {
        return out;
    };
    for entry in rd.flatten() {
        let dir = entry.path();
        if !dir.is_dir() {
            continue;
        }
        let meta_path = dir.join("meta.json");
        let Ok(raw) = fs::read_to_string(&meta_path) else {
            continue;
        };
        if let Ok(meta) = serde_json::from_str::<WorkEnvMetaFile>(&raw) {
            if !meta.id.trim().is_empty() {
                out.insert(meta.id.clone(), meta);
            }
        }
    }
    out
}

fn write_meta_atomic(path: &Path, meta: &WorkEnvMetaFile) -> Result<(), String> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    let text = serde_json::to_string_pretty(meta).map_err(|e| e.to_string())?;
    let tmp = path.with_extension("json.tmp");
    fs::write(&tmp, text).map_err(|e| e.to_string())?;
    fs::rename(&tmp, path).or_else(|_| {
        let _ = fs::remove_file(path);
        fs::rename(&tmp, path)
    }).map_err(|e| e.to_string())
}

fn looks_binary(bytes: &[u8]) -> bool {
    let sample = &bytes[..bytes.len().min(4096)];
    sample.contains(&0)
}

fn trim_incomplete_utf8_tail(bytes: &[u8]) -> &[u8] {
    match std::str::from_utf8(bytes) {
        Ok(_) => bytes,
        Err(e) if e.error_len().is_none() => &bytes[..e.valid_up_to()],
        Err(_) => bytes,
    }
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

fn encode_text_bytes(content: &str, encoding_name: &str) -> Vec<u8> {
    let norm = encoding_name.trim().to_ascii_uppercase().replace('_', "-");
    match norm.as_str() {
        "UTF-8-BOM" | "UTF8-BOM" => {
            let mut out = Vec::with_capacity(3 + content.len());
            out.extend_from_slice(&[0xEF, 0xBB, 0xBF]);
            out.extend_from_slice(content.as_bytes());
            out
        }
        "UTF-16LE" | "UTF-16" => {
            let mut out = Vec::with_capacity(2 + content.len() * 2);
            out.extend_from_slice(&[0xFF, 0xFE]);
            for u in content.encode_utf16() {
                out.extend_from_slice(&u.to_le_bytes());
            }
            out
        }
        "UTF-16BE" => {
            let mut out = Vec::with_capacity(2 + content.len() * 2);
            out.extend_from_slice(&[0xFE, 0xFF]);
            for u in content.encode_utf16() {
                out.extend_from_slice(&u.to_be_bytes());
            }
            out
        }
        "ISO-8859-1" | "LATIN1" | "LATIN-1" => content
            .chars()
            .map(|c| if (c as u32) <= 0xFF { c as u8 } else { b'?' })
            .collect(),
        _ => content.as_bytes().to_vec(),
    }
}

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}
