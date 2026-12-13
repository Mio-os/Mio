//! 节点级持久化存储：用户资料、工具设置、附件文档与内置技能目录。

pub use crate::node_helpers::{
    clean_storage_orphans, fetch_remote_models, scan_storage_orphans, test_provider_connection,
    vercel_gateway_query,
};

use mio_db::ApiKeyCipher;
use mio_model::{
    BundledSkillDto, StoredDocumentDto, ToolSettingsDto, UserProfileDto, UserProfilePatchDto,
};
use serde::{Deserialize, Serialize};
use std::collections::BTreeSet;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};
use uuid::Uuid;

// ── User Profile Store ────────────────────────────────────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize)]
struct PersistedUserProfile {
    name: String,
    #[serde(default)]
    persona: String,
    #[serde(default)]
    avatar_path: String,
    #[serde(default)]
    avatar_version: String,
}

impl Default for PersistedUserProfile {
    fn default() -> Self {
        Self {
            name: "Mio 用户".to_string(),
            persona: String::new(),
            avatar_path: String::new(),
            avatar_version: String::new(),
        }
    }
}

#[derive(Clone)]
pub struct UserProfileStore {
    file_path: PathBuf,
    avatar_dir: PathBuf,
    state: Arc<Mutex<PersistedUserProfile>>,
}

impl UserProfileStore {
    pub fn open(data_dir: &Path) -> Self {
        let file_path = data_dir.join("user_profile.json");
        let avatar_dir = data_dir.join("avatars");
        let loaded: PersistedUserProfile = fs::read_to_string(&file_path)
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default();
        Self {
            file_path,
            avatar_dir,
            state: Arc::new(Mutex::new(loaded)),
        }
    }

    pub fn get(&self) -> UserProfileDto {
        let guard = self.state.lock().expect("user profile lock poisoned");
        Self::to_dto(&guard)
    }

    pub fn patch(&self, req: &UserProfilePatchDto) -> Result<UserProfileDto, String> {
        let mut guard = self.state.lock().expect("user profile lock poisoned");
        if let Some(name) = &req.name {
            guard.name = name.clone();
        }
        if let Some(persona) = &req.persona {
            guard.persona = persona.clone();
        }
        if req.clear_avatar {
            if !guard.avatar_path.is_empty() {
                let _ = fs::remove_file(&guard.avatar_path);
            }
            guard.avatar_path.clear();
            guard.avatar_version.clear();
        }
        self.persist_locked(&guard)?;
        Ok(Self::to_dto(&guard))
    }

    pub fn read_avatar_bytes(&self) -> Option<Vec<u8>> {
        let path = self.state.lock().expect("user profile lock poisoned").avatar_path.clone();
        if path.trim().is_empty() {
            return None;
        }
        fs::read(path).ok()
    }

    pub fn save_avatar_bytes(&self, bytes: &[u8]) -> Result<UserProfileDto, String> {
        if bytes.is_empty() {
            return Err("Empty avatar bytes".to_string());
        }
        fs::create_dir_all(&self.avatar_dir).map_err(|e| e.to_string())?;
        let now = now_ms();
        let out = self.avatar_dir.join(format!("user_{now}.jpg"));
        fs::write(&out, bytes).map_err(|e| e.to_string())?;

        let mut guard = self.state.lock().expect("user profile lock poisoned");
        let old = std::mem::replace(&mut guard.avatar_path, out.to_string_lossy().to_string());
        if !old.is_empty() && old != guard.avatar_path {
            let _ = fs::remove_file(old);
        }
        guard.avatar_version = format!("{now}");
        self.persist_locked(&guard)?;
        Ok(Self::to_dto(&guard))
    }

    fn persist_locked(&self, state: &PersistedUserProfile) -> Result<(), String> {
        if let Some(p) = self.file_path.parent() {
            fs::create_dir_all(p).map_err(|e| e.to_string())?;
        }
        let json = serde_json::to_string_pretty(state).map_err(|e| e.to_string())?;
        fs::write(&self.file_path, json).map_err(|e| e.to_string())
    }

    fn to_dto(p: &PersistedUserProfile) -> UserProfileDto {
        let has_avatar = !p.avatar_path.trim().is_empty() && Path::new(&p.avatar_path).is_file();
        UserProfileDto {
            name: p.name.clone(),
            persona: p.persona.clone(),
            avatar_version: if has_avatar {
                p.avatar_version.clone()
            } else {
                String::new()
            },
            has_avatar,
        }
    }
}

// ── Tool Settings Store ───────────────────────────────────────────────────────

#[derive(Clone)]
pub struct ToolSettingsStore {
    file_path: PathBuf,
    cipher: Option<ApiKeyCipher>,
    state: Arc<Mutex<ToolSettingsDto>>,
}

impl ToolSettingsStore {
    pub fn open(data_dir: &Path) -> Self {
        Self::open_inner(data_dir, None)
    }

    pub fn open_with_cipher(data_dir: &Path, cipher: ApiKeyCipher) -> Self {
        Self::open_inner(data_dir, Some(cipher))
    }

    fn open_inner(data_dir: &Path, cipher: Option<ApiKeyCipher>) -> Self {
        let file_path = data_dir.join("tool_settings.json");
        let mut loaded: ToolSettingsDto = fs::read_to_string(&file_path)
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default();
        if let Some(ref c) = cipher {
            loaded.vercel_gateway_api_key = c.decrypt(&loaded.vercel_gateway_api_key);
            loaded.hanime_cookie = c.decrypt(&loaded.hanime_cookie);
            for val in loaded.mcp_o_auth_tokens.values_mut() {
                *val = c.decrypt(val);
            }
        }
        Self {
            file_path,
            cipher,
            state: Arc::new(Mutex::new(loaded)),
        }
    }

    pub fn get(&self) -> ToolSettingsDto {
        self.state.lock().expect("tool settings lock poisoned").clone()
    }

    pub fn set_vercel_key(&self, key: &str) -> Result<(), String> {
        let mut g = self.state.lock().expect("tool settings lock poisoned");
        g.vercel_gateway_api_key = key.trim().to_string();
        self.persist_locked(&g)
    }

    pub fn set_hanime_cookie(&self, cookie: &str) -> Result<(), String> {
        let mut g = self.state.lock().expect("tool settings lock poisoned");
        g.hanime_cookie = cookie.trim().to_string();
        self.persist_locked(&g)
    }

    pub fn set_mcp_long_task(&self, server_id: &str, enabled: bool) -> Result<(), String> {
        let mut g = self.state.lock().expect("tool settings lock poisoned");
        if enabled {
            g.mcp_long_task_server_ids.insert(server_id.to_string());
        } else {
            g.mcp_long_task_server_ids.remove(server_id);
        }
        self.persist_locked(&g)
    }

    pub fn set_mcp_oauth_token(&self, server_id: &str, token_json: Option<&str>) -> Result<(), String> {
        let mut g = self.state.lock().expect("tool settings lock poisoned");
        match token_json.map(str::trim).filter(|s| !s.is_empty()) {
            Some(tok) => {
                g.mcp_o_auth_tokens
                    .insert(server_id.to_string(), tok.to_string());
            }
            None => {
                g.mcp_o_auth_tokens.remove(server_id);
            }
        }
        self.persist_locked(&g)
    }

    pub fn authorized_oauth_servers(&self) -> BTreeSet<String> {
        self.state
            .lock()
            .expect("tool settings lock poisoned")
            .mcp_o_auth_tokens
            .keys()
            .cloned()
            .collect()
    }

    fn persist_locked(&self, state: &ToolSettingsDto) -> Result<(), String> {
        if let Some(p) = self.file_path.parent() {
            fs::create_dir_all(p).map_err(|e| e.to_string())?;
        }
        let mut to_save = state.clone();
        if let Some(ref c) = self.cipher {
            to_save.vercel_gateway_api_key = c.try_encrypt(&to_save.vercel_gateway_api_key)?;
            to_save.hanime_cookie = c.try_encrypt(&to_save.hanime_cookie)?;
            for val in to_save.mcp_o_auth_tokens.values_mut() {
                *val = c.try_encrypt(val)?;
            }
        }
        let json = serde_json::to_string_pretty(&to_save).map_err(|e| e.to_string())?;
        fs::write(&self.file_path, json).map_err(|e| e.to_string())
    }
}

// ── Attachment Document Store ─────────────────────────────────────────────────

#[derive(Clone)]
pub struct AttachmentDocumentStore {
    root: PathBuf,
    retained: Arc<Mutex<BTreeSet<String>>>,
}

impl AttachmentDocumentStore {
    pub fn open(data_dir: &Path) -> Self {
        let root = data_dir.join("attachments").join("documents");
        let _ = fs::create_dir_all(&root);
        Self {
            root,
            retained: Arc::new(Mutex::new(BTreeSet::new())),
        }
    }

    pub fn retain(&self, urls: &[String]) {
        if let Ok(mut g) = self.retained.lock() {
            for u in urls {
                let trimmed = u.trim();
                if !trimmed.is_empty() {
                    g.insert(trimmed.to_string());
                    let p = file_uri_to_path(trimmed);
                    g.insert(p.to_string_lossy().to_string());
                    g.insert(path_to_file_uri(&p));
                }
            }
        }
    }

    pub fn is_retained(&self, path_or_uri: &str) -> bool {
        self.retained
            .lock()
            .map(|g| g.contains(path_or_uri))
            .unwrap_or(false)
    }

    pub fn root(&self) -> &Path {
        &self.root
    }

    pub fn store_document(&self, raw_name: &str, bytes: &[u8]) -> Result<StoredDocumentDto, String> {
        if bytes.is_empty() {
            return Err("Empty document bytes".to_string());
        }
        fs::create_dir_all(&self.root).map_err(|e| e.to_string())?;
        let clean_name = sanitize_filename(raw_name);
        let id_prefix = &Uuid::new_v4().to_string()[..8];
        let file_name = format!("{id_prefix}_{clean_name}");
        let target = self.root.join(&file_name);
        fs::write(&target, bytes).map_err(|e| e.to_string())?;
        let last_modified = now_ms();
        Ok(StoredDocumentDto {
            url: path_to_file_uri(&target),
            name: clean_name,
            size_bytes: bytes.len() as i64,
            last_modified,
        })
    }

    pub fn list_documents(&self) -> Vec<StoredDocumentDto> {
        let Ok(rd) = fs::read_dir(&self.root) else {
            return Vec::new();
        };
        let mut out = Vec::new();
        for entry in rd.flatten() {
            let path = entry.path();
            let Ok(meta) = entry.metadata() else { continue };
            if !meta.is_file() {
                continue;
            }
            let raw = entry.file_name().to_string_lossy().to_string();
            let display_name = raw
                .split_once('_')
                .map(|(_, rest)| rest.to_string())
                .unwrap_or(raw);
            let last_modified = meta
                .modified()
                .ok()
                .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
                .map(|d| d.as_millis() as i64)
                .unwrap_or(0);
            out.push(StoredDocumentDto {
                url: path_to_file_uri(&path),
                name: display_name,
                size_bytes: meta.len() as i64,
                last_modified,
            });
        }
        out.sort_by_key(|d| std::cmp::Reverse(d.last_modified));
        out
    }

    pub fn storage_totals(&self) -> (i32, i64) {
        let docs = self.list_documents();
        let count = docs.len() as i32;
        let bytes: i64 = docs.iter().map(|d| d.size_bytes).sum();
        (count, bytes)
    }

    pub fn sweep_orphans<F>(&self, keep_younger_than_ms: i64, is_referenced: F) -> i32
    where
        F: Fn(&str) -> bool,
    {
        let cutoff = now_ms().saturating_sub(keep_younger_than_ms.max(0));
        let mut deleted = 0i32;
        for doc in self.list_documents() {
            if doc.last_modified >= cutoff {
                continue;
            }
            let local_path = file_uri_to_path(&doc.url);
            let path_str = local_path.to_string_lossy();
            if self.is_retained(&doc.url)
                || self.is_retained(&path_str)
                || is_referenced(&doc.url)
                || is_referenced(&path_str)
            {
                continue;
            }
            if fs::remove_file(&local_path).is_ok() {
                deleted += 1;
            }
        }
        deleted
    }
}

// ── Bundled Skills ────────────────────────────────────────────────────────────

pub fn list_bundled_skills() -> Vec<BundledSkillDto> {
    vec![
        BundledSkillDto {
            id: "workspace-guide".to_string(),
            name: "工作区协作指南".to_string(),
            description: "指导 Agent 安全读写工作区、使用终端与交付成果文件的标准范式。".to_string(),
            source_label: "内置".to_string(),
        },
        BundledSkillDto {
            id: "research-synthesis".to_string(),
            name: "深度调研与综合".to_string(),
            description: "联网检索、交叉验证信息来源并输出结构化结论。".to_string(),
            source_label: "内置".to_string(),
        },
    ]
}

pub fn read_bundled_skill(id: &str) -> Option<String> {
    match id.trim() {
        "workspace-guide" => Some(
            "---\nname: workspace-guide\ndescription: 指导 Agent 安全读写工作区、使用终端与交付成果文件的标准范式。\n---\n\n# 工作区协作指南\n\n1. 修改文件前先阅读相关源码与目录结构。\n2. 优先使用局部编辑与 diff 补丁，避免整文件覆写。\n3. 完成后运行项目编译或测试验证改动。\n"
                .to_string(),
        ),
        "research-synthesis" => Some(
            "---\nname: research-synthesis\ndescription: 联网检索、交叉验证信息来源并输出结构化结论。\n---\n\n# 深度调研与综合\n\n1. 拆解核心问题并检索一手文档。\n2. 交叉核对关键事实与版本信息。\n3. 给出简洁清晰的结论与来源引用。\n"
                .to_string(),
        ),
        _ => None,
    }
}

pub(crate) fn path_to_file_uri(path: &Path) -> String {
    let norm = path.to_string_lossy().replace('\\', "/");
    if norm.starts_with('/') {
        format!("file://{norm}")
    } else {
        format!("file:///{norm}")
    }
}

pub(crate) fn file_uri_to_path(raw: &str) -> PathBuf {
    let trimmed = raw.trim();
    if let Some(rest) = trimmed.strip_prefix("file:///") {
        // Windows 盘符路径 file:///D:/... -> D:/...；POSIX file:///tmp/... -> /tmp/...
        let bytes = rest.as_bytes();
        if bytes.len() >= 2 && bytes[0].is_ascii_alphabetic() && bytes[1] == b':' {
            return PathBuf::from(rest);
        }
        return PathBuf::from(format!("/{rest}"));
    }
    if let Some(rest) = trimmed.strip_prefix("file://") {
        return PathBuf::from(rest);
    }
    PathBuf::from(trimmed)
}

fn sanitize_filename(raw: &str) -> String {
    let base = Path::new(raw)
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("file.bin")
        .trim();
    let cleaned: String = base
        .chars()
        .map(|c| match c {
            '/' | '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|' => '_',
            _ => c,
        })
        .collect();
    if cleaned.is_empty() {
        "file.bin".to_string()
    } else {
        cleaned
    }
}

pub(crate) fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}
