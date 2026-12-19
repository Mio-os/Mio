//! 节点级持久化存储：用户资料、工具设置、附件文档与内置技能目录。

pub use crate::node_helpers::{
    clean_storage_orphans, fetch_remote_models, scan_storage_orphans, test_provider_connection,
    vercel_gateway_query,
};

use mio_db::{ApiKeyCipher, MioDb};
use mio_model::{
    BundledSkillDto, StoredDocumentDto, ToolSettingsDto, UserProfileDto, UserProfilePatchDto,
    WebSearchService, WebSearchSettings,
};
use mio_tools::{ToolDescriptionStore, WebSearchStore};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};
use uuid::Uuid;

const NS_USER_PROFILE: &str = "user_profile";
const NS_TOOL_SETTINGS: &str = "tool_settings";
const NS_TOOL_DESCRIPTION: &str = "tool_description";
const KEY_VERCEL_GATEWAY: &str = "vercel_gateway_api_key";
const KEY_HANIME_COOKIE: &str = "hanime_cookie";
const KEY_MCP_LONG_TASK: &str = "mcp_long_task_servers";
const KEY_MCP_OAUTH_TOKENS: &str = "mcp_oauth_tokens";
const KEY_WEB_SEARCH: &str = "web_search_config";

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
    db: Option<MioDb>,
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
            db: None,
            file_path,
            avatar_dir,
            state: Arc::new(Mutex::new(loaded)),
        }
    }

    /// 优先读写 `mio.db` `server_setting`（`namespace = "user_profile"`，与 JVM `ServerUserProfileRepositoryImpl` 1:1 互通）；
    /// 首次从旧版 Rust 升级时若库中无记录且存在历史 `user_profile.json`，自动迁移写入 `server_setting`。
    pub fn open_with_db(data_dir: &Path, db: MioDb) -> Self {
        let file_path = data_dir.join("user_profile.json");
        let avatar_dir = data_dir.join("avatars");
        let rows = db.list_server_settings(NS_USER_PROFILE).unwrap_or_default();
        let (loaded, migrated_legacy) = if !rows.is_empty() {
            let map: HashMap<String, String> = rows.into_iter().collect();
            let avatar_path = map.get("avatar").cloned().unwrap_or_default();
            let avatar_version = avatar_version_for(&avatar_path);
            (
                PersistedUserProfile {
                    name: map
                        .get("name")
                        .cloned()
                        .unwrap_or_else(|| PersistedUserProfile::default().name),
                    persona: map.get("persona").cloned().unwrap_or_default(),
                    avatar_path,
                    avatar_version,
                },
                false,
            )
        } else if let Some(legacy) = fs::read_to_string(&file_path)
            .ok()
            .and_then(|s| serde_json::from_str::<PersistedUserProfile>(&s).ok())
        {
            (legacy, true)
        } else {
            (PersistedUserProfile::default(), false)
        };
        let store = Self {
            db: Some(db),
            file_path,
            avatar_dir,
            state: Arc::new(Mutex::new(loaded.clone())),
        };
        if migrated_legacy {
            let _ = store.persist_locked(&loaded);
        }
        store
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
        if let Some(ref db) = self.db {
            db.upsert_server_setting(NS_USER_PROFILE, "name", &state.name)
                .map_err(|e| e.to_string())?;
            db.upsert_server_setting(NS_USER_PROFILE, "avatar", &state.avatar_path)
                .map_err(|e| e.to_string())?;
            db.upsert_server_setting(NS_USER_PROFILE, "persona", &state.persona)
                .map_err(|e| e.to_string())?;
            return Ok(());
        }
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
                if p.avatar_version.is_empty() {
                    avatar_version_for(&p.avatar_path)
                } else {
                    p.avatar_version.clone()
                }
            } else {
                String::new()
            },
            has_avatar,
        }
    }
}

fn avatar_version_for(path: &str) -> String {
    if path.trim().is_empty() {
        return String::new();
    }
    fs::metadata(path)
        .ok()
        .and_then(|m| m.modified().ok())
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_millis().to_string())
        .unwrap_or_default()
}

// ── Tool Settings Store ───────────────────────────────────────────────────────

#[derive(Clone)]
pub struct ToolSettingsStore {
    db: Option<MioDb>,
    file_path: PathBuf,
    cipher: Option<ApiKeyCipher>,
    state: Arc<Mutex<ToolSettingsDto>>,
}

impl ToolSettingsStore {
    pub fn open(data_dir: &Path) -> Self {
        Self::open_inner(data_dir, None, None)
    }

    pub fn open_with_cipher(data_dir: &Path, cipher: ApiKeyCipher) -> Self {
        Self::open_inner(data_dir, None, Some(cipher))
    }

    /// 优先读写 `mio.db` `server_setting`（`namespace = "tool_settings"`，与 JVM `ToolSettingsRepositoryImpl` 1:1 互通）。
    pub fn open_with_db(data_dir: &Path, db: MioDb) -> Self {
        let cipher = db.cipher().clone();
        Self::open_inner(data_dir, Some(db), Some(cipher))
    }

    fn open_inner(data_dir: &Path, db: Option<MioDb>, cipher: Option<ApiKeyCipher>) -> Self {
        let file_path = data_dir.join("tool_settings.json");
        let (loaded, migrated_legacy) = if let Some(ref db_ref) = db {
            let rows = db_ref
                .list_server_settings(NS_TOOL_SETTINGS)
                .unwrap_or_default();
            let map: HashMap<String, String> = rows.into_iter().collect();
            let has_db_entries = map.contains_key(KEY_VERCEL_GATEWAY)
                || map.contains_key(KEY_HANIME_COOKIE)
                || map.contains_key(KEY_MCP_LONG_TASK)
                || map.contains_key(KEY_MCP_OAUTH_TOKENS);
            if has_db_entries {
                let mut dto = ToolSettingsDto::default();
                if let Some(v) = map.get(KEY_VERCEL_GATEWAY) {
                    dto.vercel_gateway_api_key = decrypt_opt(cipher.as_ref(), v);
                }
                if let Some(v) = map.get(KEY_HANIME_COOKIE) {
                    dto.hanime_cookie = decrypt_opt(cipher.as_ref(), v);
                }
                if let Some(v) = map.get(KEY_MCP_LONG_TASK) {
                    dto.mcp_long_task_server_ids =
                        serde_json::from_str::<BTreeSet<String>>(v).unwrap_or_default();
                }
                if let Some(v) = map.get(KEY_MCP_OAUTH_TOKENS) {
                    let enc_map: BTreeMap<String, String> =
                        serde_json::from_str(v).unwrap_or_default();
                    for (sid, enc) in enc_map {
                        let dec = decrypt_opt(cipher.as_ref(), &enc);
                        if !dec.is_empty() {
                            dto.mcp_o_auth_tokens.insert(sid, dec);
                        }
                    }
                }
                (dto, false)
            } else if let Some(legacy) = read_legacy_tool_settings(&file_path, cipher.as_ref()) {
                (legacy, true)
            } else {
                (ToolSettingsDto::default(), false)
            }
        } else {
            let dto = read_legacy_tool_settings(&file_path, cipher.as_ref()).unwrap_or_default();
            (dto, false)
        };
        let store = Self {
            db,
            file_path,
            cipher,
            state: Arc::new(Mutex::new(loaded.clone())),
        };
        if migrated_legacy {
            let _ = store.persist_locked(&loaded);
        }
        store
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
        if let Some(ref db) = self.db {
            if state.vercel_gateway_api_key.trim().is_empty() {
                db.delete_server_setting(NS_TOOL_SETTINGS, KEY_VERCEL_GATEWAY)
                    .map_err(|e| e.to_string())?;
            } else {
                let stored = match self.cipher {
                    Some(ref c) => c.try_encrypt(state.vercel_gateway_api_key.trim())?,
                    None => state.vercel_gateway_api_key.trim().to_string(),
                };
                db.upsert_server_setting(NS_TOOL_SETTINGS, KEY_VERCEL_GATEWAY, &stored)
                    .map_err(|e| e.to_string())?;
            }
            if state.hanime_cookie.is_empty() {
                db.delete_server_setting(NS_TOOL_SETTINGS, KEY_HANIME_COOKIE)
                    .map_err(|e| e.to_string())?;
            } else {
                let stored = match self.cipher {
                    Some(ref c) => c.try_encrypt(&state.hanime_cookie)?,
                    None => state.hanime_cookie.clone(),
                };
                db.upsert_server_setting(NS_TOOL_SETTINGS, KEY_HANIME_COOKIE, &stored)
                    .map_err(|e| e.to_string())?;
            }
            if state.mcp_long_task_server_ids.is_empty() {
                db.delete_server_setting(NS_TOOL_SETTINGS, KEY_MCP_LONG_TASK)
                    .map_err(|e| e.to_string())?;
            } else {
                let encoded = serde_json::to_string(&state.mcp_long_task_server_ids)
                    .map_err(|e| e.to_string())?;
                db.upsert_server_setting(NS_TOOL_SETTINGS, KEY_MCP_LONG_TASK, &encoded)
                    .map_err(|e| e.to_string())?;
            }
            if state.mcp_o_auth_tokens.is_empty() {
                db.delete_server_setting(NS_TOOL_SETTINGS, KEY_MCP_OAUTH_TOKENS)
                    .map_err(|e| e.to_string())?;
            } else {
                let mut enc_map = BTreeMap::new();
                for (sid, plain) in &state.mcp_o_auth_tokens {
                    let stored = match self.cipher {
                        Some(ref c) => c.try_encrypt(plain)?,
                        None => plain.clone(),
                    };
                    enc_map.insert(sid.clone(), stored);
                }
                let encoded = serde_json::to_string(&enc_map).map_err(|e| e.to_string())?;
                db.upsert_server_setting(NS_TOOL_SETTINGS, KEY_MCP_OAUTH_TOKENS, &encoded)
                    .map_err(|e| e.to_string())?;
            }
            return Ok(());
        }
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

fn decrypt_opt(cipher: Option<&ApiKeyCipher>, raw: &str) -> String {
    match cipher {
        Some(c) => c.decrypt(raw),
        None => raw.to_string(),
    }
}

fn read_legacy_tool_settings(path: &Path, cipher: Option<&ApiKeyCipher>) -> Option<ToolSettingsDto> {
    let mut loaded: ToolSettingsDto = fs::read_to_string(path)
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())?;
    if let Some(c) = cipher {
        loaded.vercel_gateway_api_key = c.decrypt(&loaded.vercel_gateway_api_key);
        loaded.hanime_cookie = c.decrypt(&loaded.hanime_cookie);
        for val in loaded.mcp_o_auth_tokens.values_mut() {
            *val = c.decrypt(val);
        }
    }
    Some(loaded)
}

/// 打开对齐 JVM `ToolDescriptionRepositoryImpl`（`mio.db` `server_setting` `namespace = "tool_description"`）的工具描述仓库。
pub fn open_tool_descriptions_with_db(data_dir: &Path, db: MioDb) -> ToolDescriptionStore {
    let legacy_path = data_dir.join("tool_descriptions.json");
    let rows = db
        .list_server_settings(NS_TOOL_DESCRIPTION)
        .unwrap_or_default();
    let initial: HashMap<String, String> = if !rows.is_empty() {
        rows.into_iter().collect()
    } else if let Some(legacy) = fs::read_to_string(&legacy_path)
        .ok()
        .and_then(|s| serde_json::from_str::<HashMap<String, String>>(&s).ok())
    {
        for (k, v) in &legacy {
            let _ = db.upsert_server_setting(NS_TOOL_DESCRIPTION, k, v);
        }
        legacy
    } else {
        HashMap::new()
    };
    let db_writer = db;
    ToolDescriptionStore::open_with_backend(
        initial,
        Arc::new(move |tool_name, desc| {
            if desc.trim().is_empty() {
                db_writer
                    .delete_server_setting(NS_TOOL_DESCRIPTION, tool_name)
                    .map_err(|e| e.to_string())
            } else {
                db_writer
                    .upsert_server_setting(NS_TOOL_DESCRIPTION, tool_name, desc)
                    .map_err(|e| e.to_string())
            }
        }),
    )
}

/// 打开对齐 JVM `WebSearchSettingsRepositoryImpl`（`mio.db` `server_setting` `tool_settings/web_search_config`）的搜索仓库。
pub fn open_web_search_with_db(data_dir: &Path, db: MioDb) -> WebSearchStore {
    let legacy_path = data_dir.join("web_search.json");
    let initial: Vec<WebSearchService> = match db
        .get_server_setting(NS_TOOL_SETTINGS, KEY_WEB_SEARCH)
        .ok()
        .flatten()
    {
        Some(raw) => serde_json::from_str::<WebSearchSettings>(&raw)
            .map(|s| s.services)
            .unwrap_or_default(),
        None => {
            let legacy: Vec<WebSearchService> = fs::read_to_string(&legacy_path)
                .ok()
                .and_then(|s| serde_json::from_str(&s).ok())
                .unwrap_or_default();
            if !legacy.is_empty() {
                if let Ok(encoded) = serde_json::to_string(&WebSearchSettings {
                    services: legacy.clone(),
                }) {
                    let _ = db.upsert_server_setting(NS_TOOL_SETTINGS, KEY_WEB_SEARCH, &encoded);
                }
            }
            legacy
        }
    };
    let db_writer = db;
    WebSearchStore::open_with_backend(
        initial,
        Arc::new(move |list| {
            let encoded = serde_json::to_string(&WebSearchSettings {
                services: list.to_vec(),
            })
            .map_err(|e| e.to_string())?;
            db_writer
                .upsert_server_setting(NS_TOOL_SETTINGS, KEY_WEB_SEARCH, &encoded)
                .map_err(|e| e.to_string())
        }),
    )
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
            if keep_younger_than_ms > 0 && doc.last_modified >= cutoff {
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

#[cfg(test)]
mod tests {
    use super::*;
    use mio_model::{WebSearchConnection, WebSearchEngine};

    #[test]
    fn shared_server_setting_stores_roundtrip_with_jvm_schema() {
        let dir = std::env::temp_dir().join(format!("mio_shared_settings_{}", Uuid::new_v4()));
        let db = MioDb::open_in_memory().unwrap();

        // 1. 模拟 JVM 先往 server_setting 写入用户资料、工具设置、工具描述、联网搜索
        db.upsert_server_setting(NS_USER_PROFILE, "name", "安卓用户").unwrap();
        db.upsert_server_setting(NS_USER_PROFILE, "persona", "喜欢简洁大白话").unwrap();
        db.upsert_server_setting(NS_TOOL_SETTINGS, KEY_VERCEL_GATEWAY, "vck_jvm_123").unwrap();
        db.upsert_server_setting(NS_TOOL_SETTINGS, KEY_MCP_LONG_TASK, r#"["srv-1"]"#).unwrap();
        let enc_oauth = db
            .cipher()
            .try_encrypt(r#"{"access_token":"tok_abc"}"#)
            .unwrap();
        let oauth_json = serde_json::json!({ "srv-1": enc_oauth }).to_string();
        db.upsert_server_setting(NS_TOOL_SETTINGS, KEY_MCP_OAUTH_TOKENS, &oauth_json)
            .unwrap();
        db.upsert_server_setting(NS_TOOL_DESCRIPTION, "web_search", "自定义搜索说明")
            .unwrap();

        // 2. Rust 打开同一份 mio.db，直接读出全部 JVM 写入的数据
        let profile = UserProfileStore::open_with_db(&dir, db.clone());
        assert_eq!(profile.get().name, "安卓用户");
        assert_eq!(profile.get().persona, "喜欢简洁大白话");

        let tools = ToolSettingsStore::open_with_db(&dir, db.clone());
        let ts = tools.get();
        assert_eq!(ts.vercel_gateway_api_key, "vck_jvm_123");
        assert!(ts.mcp_long_task_server_ids.contains("srv-1"));
        assert_eq!(
            ts.mcp_o_auth_tokens.get("srv-1").map(String::as_str),
            Some(r#"{"access_token":"tok_abc"}"#)
        );

        let descs = open_tool_descriptions_with_db(&dir, db.clone());
        assert_eq!(
            descs.all().get("web_search").map(String::as_str),
            Some("自定义搜索说明")
        );

        // 3. Rust 修改并落库，验证底层 server_setting 表直接同步（JVM 切回立即可见）
        profile
            .patch(&UserProfilePatchDto {
                name: Some("Rust 修改名".into()),
                persona: None,
                clear_avatar: false,
            })
            .unwrap();
        assert_eq!(
            db.get_server_setting(NS_USER_PROFILE, "name").unwrap().as_deref(),
            Some("Rust 修改名")
        );

        let ws = open_web_search_with_db(&dir, db.clone());
        ws.save(WebSearchService {
            id: "ws-1".into(),
            display_name: "Brave".into(),
            tool_name: "brave_search".into(),
            description: "Brave Search".into(),
            enabled: true,
            connection: WebSearchConnection {
                engine: WebSearchEngine::Brave,
                api_key: "bsa-key".into(),
                instance_url: String::new(),
                zhipu_engine: String::new(),
            },
        })
        .unwrap();
        let raw_ws = db
            .get_server_setting(NS_TOOL_SETTINGS, KEY_WEB_SEARCH)
            .unwrap()
            .expect("web_search_config must persist into server_setting");
        let parsed: WebSearchSettings = serde_json::from_str(&raw_ws).unwrap();
        assert_eq!(parsed.services.len(), 1);
        assert_eq!(parsed.services[0].tool_name, "brave_search");

        let _ = fs::remove_dir_all(&dir);
    }
}
