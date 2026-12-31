//! Linux 容器仓库（`<data_dir>/containers/<id>/meta.json`）。

use crate::container_validate::{
    encode_text_bytes, is_safe_local_host_path, looks_binary, trim_incomplete_utf8_tail,
    validate_container_entry_name, validate_container_rel_dir,
};
use crate::patch_git::export_workspace_zip;
use crate::platform::LinuxContainerBackend;
use crate::registry::resolve_safe_path;
use mio_model::{
    Container, ContainerCapability, ContainerExtension, ContainerFileEntry, ContainerFileText,
    ContainerStats, CONTAINER_READ_MAX_BYTES,
};
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};
use uuid::Uuid;

fn default_meta_format_version() -> i32 {
    1
}

/// 容器持久化元数据（`<data_dir>/containers/<id>/meta.json`）。
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ContainerMetaFile {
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
}

impl ContainerMetaFile {
    fn to_domain(&self) -> Container {
        Container {
            id: self.id.clone(),
            name: self.name.clone(),
            created_at: self.created_at,
            updated_at: self.updated_at,
        }
    }

    fn extension(&self) -> ContainerExtension {
        ContainerExtension {
            global: self.ext_global,
            native_shell: self.ext_native_shell,
        }
    }
}

/// 节点级 Linux 容器元数据与文件引擎（容器文件视野严格限定为已安装容器的 `rootfs/`）。
#[derive(Clone)]
pub struct ContainerStore {
    root: PathBuf,
    state: Arc<Mutex<HashMap<String, ContainerMetaFile>>>,
    linux_container: Option<Arc<dyn LinuxContainerBackend>>,
}

impl ContainerStore {
    pub fn open(data_dir: &Path) -> Self {
        let root = data_dir.join("containers");
        let _ = fs::create_dir_all(&root);
        let loaded = scan_containers_dir(&root);
        Self {
            root,
            state: Arc::new(Mutex::new(loaded)),
            linux_container: None,
        }
    }

    pub fn with_linux_container(
        mut self,
        linux_container: Option<Arc<dyn LinuxContainerBackend>>,
    ) -> Self {
        self.linux_container = linux_container;
        self
    }

    pub fn list(&self) -> Vec<Container> {
        let mut items: Vec<Container> = self
            .state
            .lock()
            .expect("container lock poisoned")
            .values()
            .map(ContainerMetaFile::to_domain)
            .collect();
        items.sort_by_key(|c| c.created_at);
        items
    }

    pub fn get(&self, id: &str) -> Option<Container> {
        self.state
            .lock()
            .expect("container lock poisoned")
            .get(id)
            .map(ContainerMetaFile::to_domain)
    }

    pub fn create(&self, name: &str) -> Result<Container, String> {
        let clean = name.trim();
        let display = if clean.is_empty() { "新建容器" } else { clean };
        let id = Uuid::new_v4().to_string();
        let container_dir = self.root.join(&id);
        fs::create_dir_all(&container_dir).map_err(|e| e.to_string())?;
        let now = now_ms();
        let meta = ContainerMetaFile {
            format_version: 1,
            id: id.clone(),
            name: display.to_string(),
            created_at: now,
            updated_at: now,
            ext_global: true,
            ext_native_shell: true,
        };
        write_meta_atomic(&container_dir.join("meta.json"), &meta)?;
        let container = meta.to_domain();
        self.state
            .lock()
            .expect("container lock poisoned")
            .insert(id, meta);
        Ok(container)
    }

    pub fn rename(&self, id: &str, name: &str) -> Result<bool, String> {
        let trimmed = name.trim();
        if trimmed.is_empty() {
            return Err("容器名称不能为空".to_string());
        }
        let mut g = self.state.lock().expect("container lock poisoned");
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
        let mut g = self.state.lock().expect("container lock poisoned");
        let removed = g.remove(id).is_some();
        if removed {
            let managed = self.root.join(id);
            if managed.is_dir() {
                let _ = fs::remove_dir_all(&managed);
            }
        }
        Ok(removed)
    }

    pub fn extension(&self, id: &str) -> Option<ContainerExtension> {
        self.state
            .lock()
            .expect("container lock poisoned")
            .get(id)
            .map(ContainerMetaFile::extension)
    }

    pub fn set_extension(&self, id: &str, ext: ContainerExtension) -> Result<bool, String> {
        let mut g = self.state.lock().expect("container lock poisoned");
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
        let trimmed = id.trim();
        if trimmed.is_empty() {
            return None;
        }
        let container = self.get(trimmed)?;
        // 容器节点（Android PRoot）严格只展示已安装容器的 rootfs/，未安装返 None
        if let Some(backend) = &self.linux_container {
            return backend
                .container_rootfs_dir(&container.id)
                .filter(|p| p.is_dir());
        }
        let rootfs = self.root.join(&container.id).join("rootfs");
        rootfs.is_dir().then_some(rootfs)
    }

    pub fn resolve_work_directory(&self, id: &str, raw_path: &str) -> Option<String> {
        let base = self.root_dir(id)?;
        let trimmed = raw_path.trim();
        if trimmed.is_empty() {
            return Some(base.to_string_lossy().to_string());
        }
        if !is_safe_local_host_path(trimmed) {
            return None;
        }
        let cand = Path::new(trimmed);
        let resolved = if cand.is_absolute() {
            let canon_base = fs::canonicalize(&base).unwrap_or_else(|_| base.clone());
            let canon_cand = fs::canonicalize(cand).ok()?;
            if !mio_model::path_starts_with_os(&canon_cand, &canon_base) {
                return None;
            }
            canon_cand
        } else {
            resolve_safe_path(&base, trimmed).ok()?
        };
        Some(resolved.to_string_lossy().to_string())
    }

    pub fn capabilities(&self) -> ContainerCapability {
        let has_rg = which_exists("rg");
        let shell_name = if cfg!(target_os = "windows") {
            "powershell".to_string()
        } else {
            std::env::var("SHELL").unwrap_or_else(|_| "/bin/sh".to_string())
        };
        ContainerCapability {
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

    pub fn stats(&self, id: &str) -> ContainerStats {
        let Some(root) = self.root_dir(id) else {
            return ContainerStats::default();
        };
        if !root.is_dir() {
            return ContainerStats::default();
        }
        const MAX_CONTAINER_STATS_ENTRIES: usize = 50_000;
        let mut file_count = 0i32;
        let mut total_bytes = 0i64;
        let mut visited = 0usize;
        let mut stack = vec![root];
        while let Some(dir) = stack.pop() {
            let Ok(rd) = fs::read_dir(&dir) else { continue };
            for item in rd.flatten() {
                visited += 1;
                if visited > MAX_CONTAINER_STATS_ENTRIES {
                    return ContainerStats {
                        file_count,
                        total_bytes,
                    };
                }
                let p = item.path();
                if let Ok(m) = fs::symlink_metadata(&p) {
                    let ft = m.file_type();
                    if !ft.is_symlink() && ft.is_dir() {
                        let fname = item.file_name();
                        let skip = fname.to_str().is_some_and(|n| {
                            mio_model::is_git_dir_name(n) || n.eq_ignore_ascii_case("node_modules")
                        });
                        if !skip {
                            stack.push(p);
                        }
                    } else {
                        file_count += 1;
                        total_bytes += m.len() as i64;
                    }
                }
            }
        }
        ContainerStats {
            file_count,
            total_bytes,
        }
    }

    pub fn list_files(&self, id: &str, rel_path: &str) -> Option<Vec<ContainerFileEntry>> {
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
                match fs::canonicalize(&path) {
                    Ok(real) if mio_model::path_starts_with_os(&real, &canon_root) => {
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
            out.push(ContainerFileEntry {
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

    pub fn read_text(&self, id: &str, rel_path: &str, max_bytes: usize) -> Option<ContainerFileText> {
        use std::io::Read;
        let root = self.root_dir(id)?;
        let target = resolve_safe_path(&root, rel_path).ok()?;
        let meta = fs::metadata(&target).ok()?;
        if !meta.is_file() {
            return None;
        }
        let total_bytes = meta.len() as i64;
        let cap = if max_bytes == 0 {
            CONTAINER_READ_MAX_BYTES
        } else {
            max_bytes.min(CONTAINER_READ_MAX_BYTES)
        };
        let file = fs::File::open(&target).ok()?;
        let mut buf = Vec::new();
        file.take((cap as u64).saturating_add(1))
            .read_to_end(&mut buf)
            .ok()?;
        let truncated = buf.len() > cap;
        let raw_slice = if truncated { &buf[..cap] } else { &buf[..] };
        if looks_binary(raw_slice) {
            return Some(ContainerFileText {
                text: String::new(),
                truncated: false,
                total_bytes,
                binary: true,
                encoding: "BINARY".to_string(),
            });
        }
        let aligned = trim_incomplete_utf8_tail(raw_slice);
        let text = String::from_utf8_lossy(aligned).to_string();
        Some(ContainerFileText {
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
        let Ok(clean) = validate_container_entry_name(name, is_directory) else {
            return false;
        };
        let Ok(clean_dir) = validate_container_rel_dir(rel_dir) else {
            return false;
        };
        let joined = if clean_dir.is_empty() {
            clean.to_string()
        } else {
            format!("{clean_dir}/{clean}")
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
        let raw_name = validate_container_entry_name(name, false).ok()?;
        let dir_prefix = validate_container_rel_dir(rel_dir).ok()?;
        let parent_dir = if dir_prefix.is_empty() {
            root.clone()
        } else {
            resolve_safe_path(&root, &dir_prefix).ok()?
        };
        fs::create_dir_all(&parent_dir).ok()?;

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
            match fs::OpenOptions::new()
                .write(true)
                .create_new(true)
                .open(&target)
            {
                Ok(mut f) => {
                    use std::io::Write;
                    if f.write_all(bytes).is_err() {
                        let _ = fs::remove_file(&target);
                        return None;
                    }
                    return Some(candidate_rel);
                }
                Err(e) if e.kind() == std::io::ErrorKind::AlreadyExists => {}
                Err(_) => return None,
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
        if meta.file_type().is_symlink() {
            fs::remove_file(&target)
                .or_else(|_| fs::remove_dir(&target))
                .is_ok()
        } else if meta.file_type().is_dir() {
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

    pub fn all_root_dirs(&self) -> Vec<PathBuf> {
        let mut roots = vec![self.root.clone()];
        if let Some(backend) = &self.linux_container {
            let ids: Vec<String> = self
                .state
                .lock()
                .expect("container lock poisoned")
                .keys()
                .cloned()
                .collect();
            for id in ids {
                if let Some(dir) = backend.container_rootfs_dir(&id) {
                    if dir.is_dir() {
                        roots.push(dir);
                    }
                }
            }
        }
        roots
    }
}

fn scan_containers_dir(root: &Path) -> HashMap<String, ContainerMetaFile> {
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
        if let Some(meta) =
            crate::workspace::read_json_with_cap::<ContainerMetaFile>(&meta_path, 1024 * 1024)
        {
            if !meta.id.trim().is_empty() {
                out.insert(meta.id.clone(), meta);
            }
        }
    }
    out
}

fn write_meta_atomic(path: &Path, meta: &ContainerMetaFile) -> Result<(), String> {
    let text = serde_json::to_string_pretty(meta).map_err(|e| e.to_string())?;
    crate::workspace::atomic_write_bytes(path, text.as_bytes())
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
