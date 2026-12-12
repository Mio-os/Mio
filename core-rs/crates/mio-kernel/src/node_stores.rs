//! 节点级配置/资料/附件/提供商探测/清理存储（严格对齐 JVM `RuntimeSyncRoutes` & `PlatformRoutes`）。

use mio_llm::{ChatStreamEvent, ChatStreamRequest, LlmClient, LlmRetryConfig, PromptMessage};
use mio_model::{
    BundledSkillDto, Modality, ModelInfo, ModelType, OrphanCategoryReportDto, OrphanCleanResultDto,
    OrphanScanReportDto, Provider, ProviderTestResponseDto, ProviderType, StoredDocumentDto,
    ToolSettingsDto, UserProfileDto, UserProfilePatchDto, VercelGatewayResponseDto,
};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use tokio::sync::mpsc;
use tokio_util::sync::CancellationToken;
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
    state: Arc<Mutex<ToolSettingsDto>>,
}

impl ToolSettingsStore {
    pub fn open(data_dir: &Path) -> Self {
        let file_path = data_dir.join("tool_settings.json");
        let loaded: ToolSettingsDto = fs::read_to_string(&file_path)
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default();
        Self {
            file_path,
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
        let json = serde_json::to_string_pretty(state).map_err(|e| e.to_string())?;
        fs::write(&self.file_path, json).map_err(|e| e.to_string())
    }
}

// ── Attachment Document Store ─────────────────────────────────────────────────

#[derive(Clone)]
pub struct AttachmentDocumentStore {
    root: PathBuf,
}

impl AttachmentDocumentStore {
    pub fn open(data_dir: &Path) -> Self {
        let root = data_dir.join("attachments").join("documents");
        let _ = fs::create_dir_all(&root);
        Self { root }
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
            if !is_referenced(&doc.url) && fs::remove_file(&doc.url).is_ok() {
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

// ── Provider Remote Models & Connection Test ──────────────────────────────────

pub async fn fetch_remote_models(
    http: &reqwest::Client,
    provider: &Provider,
) -> Result<Vec<ModelInfo>, String> {
    let base = provider.request_base_url();
    let key = provider.api_key.trim();

    let (url, req_builder) = match provider.provider_type {
        ProviderType::Google => {
            let sep = if base.contains('?') { "&" } else { "?" };
            let url = if key.is_empty() {
                format!("{base}/models")
            } else {
                format!("{base}/models{sep}key={key}")
            };
            (url.clone(), http.get(&url))
        }
        ProviderType::Claude => {
            let url = format!("{base}/models");
            let mut b = http.get(&url).header("anthropic-version", "2023-06-01");
            if !key.is_empty() {
                b = b.header("x-api-key", key);
            }
            (url, b)
        }
        ProviderType::OpenAI | ProviderType::OpenAIResponses => {
            let url = format!("{base}/models");
            let mut b = http.get(&url);
            if !key.is_empty() {
                b = b.bearer_auth(key);
            }
            (url, b)
        }
    };

    let resp = req_builder
        .timeout(Duration::from_secs(20))
        .send()
        .await
        .map_err(|e| format!("请求 {url} 失败：{e}"))?;
    let status = resp.status();
    let body_text = resp.text().await.unwrap_or_default();
    if !status.is_success() {
        return Err(format!("HTTP {}: {}", status.as_u16(), truncate(&body_text, 240)));
    }
    let json: serde_json::Value =
        serde_json::from_str(&body_text).map_err(|e| format!("解析模型目录 JSON 失败：{e}"))?;

    let mut out = Vec::new();
    match provider.provider_type {
        ProviderType::Google => {
            if let Some(arr) = json.get("models").and_then(|v| v.as_array()) {
                for item in arr {
                    let raw_name = item.get("name").and_then(|v| v.as_str()).unwrap_or("");
                    let wire_id = raw_name.strip_prefix("models/").unwrap_or(raw_name).trim();
                    if wire_id.is_empty() {
                        continue;
                    }
                    let display = item
                        .get("displayName")
                        .and_then(|v| v.as_str())
                        .filter(|s| !s.trim().is_empty())
                        .unwrap_or(wire_id);
                    let context_tokens = item
                        .get("inputTokenLimit")
                        .and_then(|v| v.as_i64())
                        .unwrap_or(0) as i32;
                    out.push(build_discovered_model(provider, wire_id, display, context_tokens));
                }
            }
        }
        ProviderType::Claude | ProviderType::OpenAI | ProviderType::OpenAIResponses => {
            let arr = json
                .get("data")
                .and_then(|v| v.as_array())
                .or_else(|| json.as_array());
            if let Some(items) = arr {
                for item in items {
                    let wire_id = item
                        .get("id")
                        .and_then(|v| v.as_str())
                        .map(str::trim)
                        .unwrap_or("");
                    if wire_id.is_empty() {
                        continue;
                    }
                    let display = item
                        .get("display_name")
                        .or_else(|| item.get("name"))
                        .and_then(|v| v.as_str())
                        .filter(|s| !s.trim().is_empty())
                        .unwrap_or(wire_id);
                    let ctx = item
                        .get("context_length")
                        .or_else(|| item.get("context_window"))
                        .and_then(|v| v.as_i64())
                        .unwrap_or(0) as i32;
                    out.push(build_discovered_model(provider, wire_id, display, ctx));
                }
            }
        }
    }
    out.sort_by(|a, b| a.wire_id.cmp(&b.wire_id));
    Ok(out)
}

fn build_discovered_model(
    provider: &Provider,
    wire_id: &str,
    display_name: &str,
    context_tokens: i32,
) -> ModelInfo {
    let lower = wire_id.to_ascii_lowercase();
    let model_type = if lower.contains("embed") {
        ModelType::Embedding
    } else if lower.contains("rerank") {
        ModelType::Rerank
    } else if lower.contains("tts") {
        ModelType::Tts
    } else if lower.contains("whisper") || lower.contains("transcribe") || lower.contains("asr") {
        ModelType::Asr
    } else if lower.contains("dall-e") || lower.contains("imagen") || lower.contains("flux") {
        ModelType::Image
    } else {
        ModelType::Chat
    };
    let mut input_modalities = BTreeSet::new();
    input_modalities.insert(Modality::Text);
    let mut output_modalities = BTreeSet::new();
    output_modalities.insert(Modality::Text);
    ModelInfo {
        id: format!("{}::{}", provider.id, wire_id),
        wire_id: wire_id.to_string(),
        name: display_name.to_string(),
        provider_id: provider.id.clone(),
        provider_name: provider.name.clone(),
        model_type,
        input_modalities,
        output_modalities,
        context_tokens,
        temperature: None,
        top_p: None,
        thinking: None,
        capability_config: String::new(),
        max_output_tokens: None,
    }
}

pub async fn test_provider_connection(
    llm: &LlmClient,
    provider: &Provider,
    model_id: &str,
    prompt: &str,
    max_tokens: i32,
) -> ProviderTestResponseDto {
    let req = ChatStreamRequest {
        messages: vec![PromptMessage::text("user", prompt)],
        model_id: model_id.to_string(),
        provider: provider.clone(),
        max_tokens: Some(max_tokens.max(1)),
        tools: Vec::new(),
        temperature: None,
        top_p: None,
        extra_body: None,
        extra_headers: BTreeMap::new(),
    };
    let cancel = CancellationToken::new();
    let cancel_child = cancel.clone();
    let (tx, mut rx) = mpsc::channel(32);
    let client = llm.clone();
    let retry = LlmRetryConfig {
        max_retries: 0,
        ..LlmRetryConfig::default()
    };
    let driver = tokio::spawn(async move {
        client
            .stream_with_retry(&req, cancel_child, &retry, &tx, |_, _, _| {})
            .await
    });

    let wait = tokio::time::timeout(Duration::from_secs(15), async {
        while let Some(ev) = rx.recv().await {
            match ev {
                ChatStreamEvent::TextDelta(t) if !t.is_empty() => {
                    cancel.cancel();
                    return ProviderTestResponseDto {
                        ok: true,
                        text: t,
                        error: None,
                    };
                }
                ChatStreamEvent::ThinkingDelta(_) => {}
                ChatStreamEvent::Done { .. } => {
                    return ProviderTestResponseDto {
                        ok: true,
                        text: String::new(),
                        error: None,
                    };
                }
                ChatStreamEvent::Failed { message: msg, .. } => {
                    return ProviderTestResponseDto {
                        ok: false,
                        text: String::new(),
                        error: Some(msg),
                    };
                }
                _ => {}
            }
        }
        match driver.await {
            Ok(Ok(())) => ProviderTestResponseDto {
                ok: true,
                text: String::new(),
                error: None,
            },
            Ok(Err(err)) => ProviderTestResponseDto {
                ok: false,
                text: String::new(),
                error: Some(err.to_string()),
            },
            Err(err) => ProviderTestResponseDto {
                ok: false,
                text: String::new(),
                error: Some(err.to_string()),
            },
        }
    })
    .await;

    match wait {
        Ok(res) => res,
        Err(_) => {
            cancel.cancel();
            ProviderTestResponseDto {
                ok: false,
                text: String::new(),
                error: Some("连接超时（15s）".to_string()),
            }
        }
    }
}

// ── Vercel Gateway Helper ─────────────────────────────────────────────────────

pub async fn vercel_gateway_query(
    http: &reqwest::Client,
    api_key: &str,
    query: Option<&str>,
    url: Option<&str>,
) -> VercelGatewayResponseDto {
    if api_key.trim().is_empty() {
        return VercelGatewayResponseDto {
            ok: false,
            text: String::new(),
            source_urls: Vec::new(),
            failure: Some("NOT_CONFIGURED".to_string()),
        };
    }
    let prompt = if let Some(u) = url.filter(|s| !s.trim().is_empty()) {
        format!("Fetch and summarize the main content of: {}", u.trim())
    } else if let Some(q) = query.filter(|s| !s.trim().is_empty()) {
        format!("Search the web and concisely summarize findings for: {}", q.trim())
    } else {
        return VercelGatewayResponseDto {
            ok: false,
            text: String::new(),
            source_urls: Vec::new(),
            failure: Some("INVALID_RESPONSE".to_string()),
        };
    };

    let body = serde_json::json!({
        "model": "perplexity/sonar",
        "messages": [{ "role": "user", "content": prompt }]
    });
    match http
        .post("https://ai-gateway.vercel.sh/v1/chat/completions")
        .bearer_auth(api_key.trim())
        .json(&body)
        .timeout(Duration::from_secs(20))
        .send()
        .await
    {
        Ok(resp) if resp.status().is_success() => {
            let v: serde_json::Value = resp.json().await.unwrap_or_default();
            let text = v["choices"][0]["message"]["content"]
                .as_str()
                .unwrap_or("")
                .to_string();
            let urls = v["citations"]
                .as_array()
                .map(|a| {
                    a.iter()
                        .filter_map(|x| x.as_str().map(ToString::to_string))
                        .collect()
                })
                .unwrap_or_default();
            VercelGatewayResponseDto {
                ok: true,
                text,
                source_urls: urls,
                failure: None,
            }
        }
        Ok(resp) => {
            let failure_code = match resp.status().as_u16() {
                401 => "AUTHENTICATION",
                402 => "BUDGET",
                403 => "ACCESS",
                429 => "RATE_LIMIT",
                _ => "UPSTREAM",
            };
            VercelGatewayResponseDto {
                ok: false,
                text: String::new(),
                source_urls: Vec::new(),
                failure: Some(failure_code.to_string()),
            }
        }
        Err(_) => VercelGatewayResponseDto {
            ok: false,
            text: String::new(),
            source_urls: Vec::new(),
            failure: Some("NETWORK".to_string()),
        },
    }
}

// ── Storage Orphan Scanner & Cleaner (1:1 aligned with JVM OrphanCategory) ───

fn path_to_file_uri(path: &Path) -> String {
    let norm = path.to_string_lossy().replace('\\', "/");
    if norm.starts_with('/') {
        format!("file://{norm}")
    } else {
        format!("file:///{norm}")
    }
}

pub fn scan_storage_orphans<F>(data_dir: &Path, is_referenced: F) -> OrphanScanReportDto
where
    F: Fn(&str) -> bool,
{
    let mut categories = Vec::new();

    // 1. PLUGIN_RESIDUES（对齐 PluginStore 真实暂存路径 `plugins/.staging` 及孤儿 `plugins/.data`）
    let plugins_dir = data_dir.join("plugins");
    let (mut plug_n, mut plug_b) = count_dir_files(&plugins_dir.join(".staging"));
    let data_sub = plugins_dir.join(".data");
    if let Ok(rd) = fs::read_dir(&data_sub) {
        for e in rd.flatten() {
            let pid = e.file_name().to_string_lossy().to_string();
            if e.path().is_dir() && !plugins_dir.join(&pid).is_dir() {
                let (n, b) = count_dir_files(&e.path());
                plug_n += n.max(1);
                plug_b += b;
            }
        }
    }
    if plug_n > 0 {
        categories.push(OrphanCategoryReportDto {
            category: "PLUGIN_RESIDUES".to_string(),
            item_count: plug_n,
            bytes: plug_b,
        });
    }

    // 2. UPLOAD_ATTACHMENTS（未被引用的文档附件）
    let docs_dir = data_dir.join("attachments").join("documents");
    let mut doc_n = 0i32;
    let mut doc_b = 0i64;
    if let Ok(rd) = fs::read_dir(&docs_dir) {
        for e in rd.flatten() {
            let p = e.path();
            if let Ok(m) = e.metadata() {
                let uri = path_to_file_uri(&p);
                if m.is_file() && !is_referenced(&p.to_string_lossy()) && !is_referenced(&uri) {
                    doc_n += 1;
                    doc_b += m.len() as i64;
                }
            }
        }
    }
    if doc_n > 0 {
        categories.push(OrphanCategoryReportDto {
            category: "UPLOAD_ATTACHMENTS".to_string(),
            item_count: doc_n,
            bytes: doc_b,
        });
    }

    // 3. TEMP_DOWNLOADS（临时下载与缓存目录）
    let (tmp_n, tmp_b) = count_dir_files(&data_dir.join("tmp"));
    if tmp_n > 0 {
        categories.push(OrphanCategoryReportDto {
            category: "TEMP_DOWNLOADS".to_string(),
            item_count: tmp_n,
            bytes: tmp_b,
        });
    }

    // 4. SESSION_LOGS（已删除会话遗留的 JSONL 轨迹文件）
    let logs_dir = data_dir.join("session_logs");
    let mut log_n = 0i32;
    let mut log_b = 0i64;
    if let Ok(rd) = fs::read_dir(&logs_dir) {
        for e in rd.flatten() {
            let p = e.path();
            let name = e.file_name().to_string_lossy().to_string();
            if p.is_file() && name.ends_with(".jsonl") {
                let sid = name.split('.').next().unwrap_or("");
                if !sid.is_empty() && !is_referenced(sid) {
                    log_n += 1;
                    log_b += e.metadata().map(|m| m.len() as i64).unwrap_or(0);
                }
            }
        }
    }
    if log_n > 0 {
        categories.push(OrphanCategoryReportDto {
            category: "SESSION_LOGS".to_string(),
            item_count: log_n,
            bytes: log_b,
        });
    }

    OrphanScanReportDto {
        categories,
        scanned_at: now_ms(),
    }
}

pub fn clean_storage_orphans<F>(
    data_dir: &Path,
    selected: &[String],
    is_referenced: F,
) -> OrphanCleanResultDto
where
    F: Fn(&str) -> bool,
{
    let clean_all = selected.is_empty();
    let wants = |cat: &str| clean_all || selected.iter().any(|s| s.eq_ignore_ascii_case(cat));
    let mut deleted_items = 0i32;
    let mut freed_bytes = 0i64;

    if wants("PLUGIN_RESIDUES") {
        let plugins_dir = data_dir.join("plugins");
        let staging = plugins_dir.join(".staging");
        let (n, b) = count_dir_files(&staging);
        if n > 0 && fs::remove_dir_all(&staging).is_ok() {
            let _ = fs::create_dir_all(&staging);
            deleted_items += n;
            freed_bytes += b;
        }
        let data_sub = plugins_dir.join(".data");
        if let Ok(rd) = fs::read_dir(&data_sub) {
            for e in rd.flatten() {
                let pid = e.file_name().to_string_lossy().to_string();
                if e.path().is_dir() && !plugins_dir.join(&pid).is_dir() {
                    let (dn, db) = count_dir_files(&e.path());
                    if fs::remove_dir_all(e.path()).is_ok() {
                        deleted_items += dn.max(1);
                        freed_bytes += db;
                    }
                }
            }
        }
    }

    if wants("UPLOAD_ATTACHMENTS") {
        let docs_dir = data_dir.join("attachments").join("documents");
        if let Ok(rd) = fs::read_dir(&docs_dir) {
            for e in rd.flatten() {
                let p = e.path();
                if let Ok(m) = e.metadata() {
                    let uri = path_to_file_uri(&p);
                    if m.is_file()
                        && !is_referenced(&p.to_string_lossy())
                        && !is_referenced(&uri)
                        && fs::remove_file(&p).is_ok()
                    {
                        deleted_items += 1;
                        freed_bytes += m.len() as i64;
                    }
                }
            }
        }
    }

    if wants("TEMP_DOWNLOADS") {
        let tmp = data_dir.join("tmp");
        let (n, b) = count_dir_files(&tmp);
        if n > 0 && fs::remove_dir_all(&tmp).is_ok() {
            deleted_items += n;
            freed_bytes += b;
        }
    }

    if wants("SESSION_LOGS") {
        let logs_dir = data_dir.join("session_logs");
        if let Ok(rd) = fs::read_dir(&logs_dir) {
            for e in rd.flatten() {
                let p = e.path();
                let name = e.file_name().to_string_lossy().to_string();
                if p.is_file() && name.ends_with(".jsonl") {
                    let sid = name.split('.').next().unwrap_or("");
                    if !sid.is_empty() && !is_referenced(sid) {
                        let len = e.metadata().map(|m| m.len() as i64).unwrap_or(0);
                        if fs::remove_file(&p).is_ok() {
                            deleted_items += 1;
                            freed_bytes += len;
                        }
                    }
                }
            }
        }
    }

    OrphanCleanResultDto {
        deleted_items,
        freed_bytes,
    }
}

fn count_dir_files(dir: &Path) -> (i32, i64) {
    if !dir.is_dir() {
        return (0, 0);
    }
    let mut count = 0i32;
    let mut bytes = 0i64;
    let mut stack = vec![dir.to_path_buf()];
    while let Some(cur) = stack.pop() {
        let Ok(rd) = fs::read_dir(&cur) else { continue };
        for item in rd.flatten() {
            let p = item.path();
            if let Ok(m) = item.metadata() {
                if m.is_dir() {
                    stack.push(p);
                } else {
                    count += 1;
                    bytes += m.len() as i64;
                }
            }
        }
    }
    (count, bytes)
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

fn truncate(s: &str, max: usize) -> String {
    s.chars().take(max).collect()
}

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}
