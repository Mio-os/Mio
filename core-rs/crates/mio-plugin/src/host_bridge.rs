//! 插件宿主桥公共协议、细粒度域名白名单、私有 KV 仓库、HTTP 执行器与单源 `mio.*` JS 异步代理代码。

pub use crate::kv_store::{PluginKvStore, MAX_KV_TOTAL_BYTES};
use crate::ssrf::{check_literal_host_ssrf, normalize_ssrf_host, validate_resolved_dns_ssrf};
use async_trait::async_trait;
use base64::Engine;
use reqwest::header::{HeaderMap, HeaderName, HeaderValue};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::fs;
use std::path::{Component, Path, PathBuf};
use std::sync::Mutex;
use std::time::Duration;

pub const MAX_HTTP_BODY_BYTES: usize = 2 * 1024 * 1024;
pub const MAX_MULTIPART_PAYLOAD_BYTES: usize = 10 * 1024 * 1024;
pub const DEFAULT_HTTP_TIMEOUT_MS: u64 = 20_000;
pub const MIN_HTTP_TIMEOUT_MS: u64 = 1_000;
pub const MAX_HTTP_TIMEOUT_MS: u64 = 60_000;

/// 判断权限集合是否授予某项能力（兼容裸键如 `"http"` 与细粒度作用域键如 `"http:api.telegram.org"`）。
pub fn has_permission(permissions: &[String], key: &str) -> bool {
    let target = key.trim().to_ascii_lowercase();
    let prefix = format!("{target}:");
    permissions.iter().any(|p| {
        let norm = p.trim().to_ascii_lowercase();
        norm == target || norm.starts_with(&prefix)
    })
}

/// 校验 HTTP/WS 目标 URL 是否满足权限声明与可选域名白名单：
/// - 声明 `"http"`（无冒号）→ 放行任意合法 `http://` / `https://`；
/// - 仅声明 `"http:api.telegram.org"` 或 `"http:*.qq.com"` → 仅放行匹配主机名，其余域名硬拦截。
pub fn validate_url_permission(
    permissions: &[String],
    perm_key: &str,
    raw_url: &str,
    allowed_schemes: &[&str],
) -> Result<reqwest::Url, String> {
    let parsed = reqwest::Url::parse(raw_url.trim())
        .map_err(|e| format!("URL 格式非法（{raw_url}）：{e}"))?;
    let scheme = parsed.scheme().to_ascii_lowercase();
    if !allowed_schemes.iter().any(|s| *s == scheme) {
        return Err(format!("不允许的协议：{scheme}"));
    }
    if !parsed.username().is_empty() || parsed.password().is_some() {
        return Err("SSRF 防护已拦截携带 userinfo 凭据的 URL".to_string());
    }
    let host_raw = parsed
        .host_str()
        .ok_or_else(|| format!("URL 缺少主机名：{raw_url}"))?;
    let host = normalize_ssrf_host(host_raw);

    let key_low = perm_key.trim().to_ascii_lowercase();
    let prefix = format!("{key_low}:");
    let mut wildcard_all = false;
    let mut allowlist = Vec::new();
    for p in permissions {
        let norm = p.trim().to_ascii_lowercase();
        if norm == key_low {
            wildcard_all = true;
            break;
        }
        if let Some(domain) = norm.strip_prefix(&prefix) {
            let d = normalize_ssrf_host(domain);
            if !d.is_empty() {
                allowlist.push(d);
            }
        }
    }
    if wildcard_all {
        check_literal_host_ssrf(&host, false)?;
        return Ok(parsed);
    }
    if allowlist.is_empty() {
        return Err(format!("插件未声明 {perm_key} 权限"));
    }
    let mut explicitly_named_host = false;
    let matched = allowlist.iter().any(|pattern| {
        if let Some(suffix) = pattern.strip_prefix("*.") {
            host == suffix || host.ends_with(&format!(".{suffix}"))
        } else if host == *pattern {
            explicitly_named_host = true;
            true
        } else {
            false
        }
    });
    if !matched {
        return Err(format!(
            "域名「{host}」不在插件 {perm_key} 白名单中（允许：{}）",
            allowlist.join(", ")
        ));
    }
    check_literal_host_ssrf(&host, explicitly_named_host)?;
    Ok(parsed)
}

/// 根据插件声明权限，单源生成允许访问的底层桥名白名单（未声明权限在 JS 中一律 `undefined`）。
pub fn granted_bridge_names(permissions: &[String]) -> BTreeSet<String> {
    let mut set = BTreeSet::new();
    // 私有内置（始终可用，按 pluginId 隔离）
    for name in [
        "__mio_config_get",
        "__mio_config_all",
        "__mio_kv_get",
        "__mio_kv_set",
        "__mio_kv_remove",
        "__mio_kv_keys",
        "__mio_log",
    ] {
        set.insert(name.to_string());
    }

    let table: &[(&[&str], &[&str])] = &[
        (&["http"], &["__mio_http_request"]),
        (
            &["ws"],
            &[
                "__mio_ws_connect",
                "__mio_ws_send",
                "__mio_ws_close",
                "__mio_ws_status",
                "__mio_ws_list",
            ],
        ),
        (&["runtime", "agent.hooks"], &["__mio_events_emit"]),
        (&["agent.hooks"], &["__mio_turn_report_activity"]),
        (
            &["agent.send"],
            &[
                "__mio_agent_send",
                "__mio_agent_stop",
                "__mio_agent_status",
                "__mio_agent_steer",
                "__mio_agent_regenerate",
                "__mio_agent_compact",
            ],
        ),
        (&["agent.run_task"], &["__mio_agent_run_task"]),
        (&["llm.complete"], &["__mio_llm_complete"]),
        (
            &["sessions.read"],
            &[
                "__mio_sessions_list",
                "__mio_sessions_get",
                "__mio_sessions_get_config",
            ],
        ),
        (
            &["sessions.write"],
            &[
                "__mio_sessions_create",
                "__mio_sessions_update",
                "__mio_sessions_update_config",
                "__mio_sessions_delete",
            ],
        ),
        (&["sessions.fork"], &["__mio_sessions_fork"]),
        (
            &["messages.read"],
            &["__mio_messages_list", "__mio_messages_get"],
        ),
        (
            &["messages.write"],
            &["__mio_messages_append", "__mio_messages_delete"],
        ),
        (
            &["assistants.read"],
            &[
                "__mio_assistants_list",
                "__mio_assistants_get",
                "__mio_assistants_default",
                "__mio_assistants_config",
            ],
        ),
        (
            &["assistants.write"],
            &[
                "__mio_assistants_create",
                "__mio_assistants_update",
                "__mio_assistants_delete",
            ],
        ),
        (
            &["models.read"],
            &["__mio_models_list", "__mio_models_default"],
        ),
        (
            &["media.read"],
            &[
                "__mio_media_info",
                "__mio_media_outbound_url",
                "__mio_media_to_base64",
            ],
        ),
        (
            &["media.read", "media.write"],
            &[
                "__mio_media_file_info",
                "__mio_media_file_digest",
                "__mio_media_video_info",
                "__mio_media_video_to_base64",
            ],
        ),
        (
            &["media.write"],
            &["__mio_media_import_image", "__mio_media_delete"],
        ),
        (
            &["voice"],
            &["__mio_voice_profiles", "__mio_voice_tts", "__mio_voice_asr"],
        ),
        (&["tools.invoke"], &["__mio_tools_list", "__mio_tools_call"]),
        (
            &["memory.read"],
            &["__mio_memory_list", "__mio_memory_read"],
        ),
        (
            &["memory.write"],
            &["__mio_memory_write", "__mio_memory_delete"],
        ),
        (
            &["knowledge.read"],
            &[
                "__mio_knowledge_list",
                "__mio_knowledge_search",
                "__mio_knowledge_list_docs",
            ],
        ),
        (
            &["knowledge.write"],
            &[
                "__mio_knowledge_create_base",
                "__mio_knowledge_delete_base",
                "__mio_knowledge_import_text",
                "__mio_knowledge_delete_doc",
            ],
        ),
        (
            &["presets.read"],
            &["__mio_presets_list", "__mio_presets_get"],
        ),
        (
            &["presets.write"],
            &["__mio_presets_upsert", "__mio_presets_delete"],
        ),
        (&["workenv.read"], &["__mio_workenv_list", "__mio_workenv_read"]),
        (&["workenv.write"], &["__mio_workenv_write", "__mio_workenv_delete"]),
        (&["automation.read"], &["__mio_automation_list"]),
        (&["automation.write"], &["__mio_automation_upsert", "__mio_automation_delete"]),
        (&["skills.read"], &["__mio_skills_list", "__mio_skills_read"]),
        (&["settings.read"], &["__mio_settings_get"]),
        (&["settings.write"], &["__mio_settings_update"]),
        (&["stats.read"], &["__mio_stats_summary", "__mio_stats_storage"]),
        (&["providers.read"], &["__mio_providers_list"]),
        (&["mcp.read"], &["__mio_mcp_list"]),
        (
            &["backup.manage"],
            &["__mio_backup_summary", "__mio_backup_export"],
        ),
        (
            &["storage.clean"],
            &["__mio_storage_scan", "__mio_storage_clean"],
        ),
        (
            &["debug.read"],
            &[
                "__mio_debug_netlogs",
                "__mio_debug_clear_netlogs",
                "__mio_debug_logcat",
            ],
        ),
        (
            &["device.control"],
            &[
                "__mio_device_permissions",
                "__mio_device_mobile",
                "__mio_device_pet",
                "__mio_device_update_pet",
            ],
        ),
    ];

    for (any_perms, bridges) in table {
        if any_perms.iter().any(|p| has_permission(permissions, p)) {
            for b in *bridges {
                set.insert((*b).to_string());
            }
        }
    }
    set
}

/// 宿主异步 RPC 分发器（由 `mio-kernel` 实现并注入 `QuickJsPluginRuntime`）。
#[async_trait]
pub trait PluginHostDispatcher: Send + Sync {
    async fn call_bridge(
        &self,
        plugin_id: &str,
        permissions: &[String],
        bridge_name: &str,
        args: Vec<String>,
    ) -> Result<Option<String>, String>;
}

/// 仅含私有 KV / Config / Log / HTTP 的轻量内置分发器（适合单测与无内核最小运行态）。
pub struct StandalonePluginDispatcher {
    kv: PluginKvStore,
    http: PluginHttpClient,
    configs: Mutex<HashMap<String, BTreeMap<String, String>>>,
}

impl StandalonePluginDispatcher {
    pub fn open(data_root: impl Into<PathBuf>) -> Self {
        Self {
            kv: PluginKvStore::open(data_root),
            http: PluginHttpClient::new(),
            configs: Mutex::new(HashMap::new()),
        }
    }

    pub fn set_config(&self, plugin_id: &str, values: BTreeMap<String, String>) {
        if let Ok(mut g) = self.configs.lock() {
            g.insert(plugin_id.to_string(), values);
        }
    }

    pub fn kv(&self) -> &PluginKvStore {
        &self.kv
    }
}

#[async_trait]
impl PluginHostDispatcher for StandalonePluginDispatcher {
    async fn call_bridge(
        &self,
        plugin_id: &str,
        permissions: &[String],
        bridge_name: &str,
        args: Vec<String>,
    ) -> Result<Option<String>, String> {
        match bridge_name {
            "__mio_config_get" => {
                let k = args.first().map(String::as_str).unwrap_or("");
                let val = self
                    .configs
                    .lock()
                    .ok()
                    .and_then(|g| g.get(plugin_id).and_then(|m| m.get(k)).cloned())
                    .unwrap_or_default();
                Ok(Some(val))
            }
            "__mio_config_all" => {
                let map = self
                    .configs
                    .lock()
                    .ok()
                    .and_then(|g| g.get(plugin_id).cloned())
                    .unwrap_or_default();
                Ok(Some(serde_json::to_string(&map).unwrap_or_else(|_| "{}".into())))
            }
            "__mio_kv_get" => {
                let k = args.first().map(String::as_str).unwrap_or("");
                Ok(self.kv.get(plugin_id, k))
            }
            "__mio_kv_set" => {
                let k = args.first().map(String::as_str).unwrap_or("");
                let v = args.get(1).map(String::as_str).unwrap_or("");
                self.kv.set(plugin_id, k, v)?;
                Ok(Some("ok".to_string()))
            }
            "__mio_kv_remove" => {
                let k = args.first().map(String::as_str).unwrap_or("");
                self.kv.remove(plugin_id, k)?;
                Ok(Some("ok".to_string()))
            }
            "__mio_kv_keys" => {
                let keys = self.kv.keys(plugin_id);
                Ok(Some(serde_json::to_string(&keys).unwrap_or_else(|_| "[]".into())))
            }
            "__mio_log" => {
                let level = args.first().map(String::as_str).unwrap_or("info");
                let msg = args.get(1).map(String::as_str).unwrap_or("");
                tracing::info!(plugin = %plugin_id, level = %level, "{msg}");
                Ok(Some("ok".to_string()))
            }
            "__mio_http_request" => {
                let raw = args.first().map(String::as_str).unwrap_or("{}");
                let resp = self.http.execute_json(permissions, raw, None).await?;
                Ok(Some(serde_json::to_string(&resp).map_err(|e| e.to_string())?))
            }
            "__mio_turn_report_activity" => Ok(Some("ok".to_string())),
            other => Err(format!("桥接方法不可用或未注册：{other}")),
        }
    }
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginHttpBodyMedia {
    pub reference: String,
    #[serde(default)]
    pub offset: u64,
    pub length: Option<u64>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginHttpMultipartPart {
    pub name: String,
    #[serde(default)]
    pub value: Option<String>,
    #[serde(default)]
    pub base64: Option<String>,
    #[serde(default, alias = "filename")]
    pub file_name: Option<String>,
    #[serde(default)]
    pub content_type: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginHttpRequest {
    pub url: String,
    #[serde(default = "default_get")]
    pub method: String,
    #[serde(default)]
    pub headers: BTreeMap<String, String>,
    #[serde(default)]
    pub body: Option<String>,
    #[serde(default)]
    pub response_type: Option<String>,
    #[serde(default)]
    pub multipart: Option<Vec<PluginHttpMultipartPart>>,
    #[serde(default)]
    pub body_media: Option<PluginHttpBodyMedia>,
    #[serde(default)]
    pub timeout_ms: Option<u64>,
}

fn default_get() -> String {
    "GET".to_string()
}

#[derive(Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginHttpResponse {
    pub ok: bool,
    pub status: u16,
    pub headers: BTreeMap<String, String>,
    pub body: String,
}

/// 插件安全 HTTP 执行器（强制校验 `http` 权限与域名白名单、60s 硬超时、支持 `base64`/`multipart`/`bodyMedia`）。
#[derive(Clone)]
pub struct PluginHttpClient {
    client: reqwest::Client,
}

impl Default for PluginHttpClient {
    fn default() -> Self {
        Self::new()
    }
}

impl PluginHttpClient {
    pub fn new() -> Self {
        // 禁用 reqwest 自动重定向：由执行器手动逐跳校验域名白名单与 SSRF IP，堵死 302 跳转绕过。
        let client = reqwest::Client::builder()
            .user_agent("Mio-Plugin-Host/1.0")
            .redirect(reqwest::redirect::Policy::none())
            .build()
            .expect("reqwest client build");
        Self { client }
    }

    pub async fn execute_json(
        &self,
        permissions: &[String],
        raw_json: &str,
        resolved_media_body: Option<(Vec<u8>, Option<String>)>,
    ) -> Result<PluginHttpResponse, String> {
        let req: PluginHttpRequest =
            serde_json::from_str(raw_json).map_err(|e| format!("mio.http.request 参数非法：{e}"))?;
        let mut current_url =
            validate_url_permission(permissions, "http", &req.url, &["http", "https"])?;
        validate_resolved_dns_ssrf(&current_url, permissions, "http").await?;
        let mut method = reqwest::Method::from_bytes(req.method.trim().to_ascii_uppercase().as_bytes())
            .map_err(|_| format!("不支持的 HTTP 方法：{}", req.method))?;
        let timeout = Duration::from_millis(
            req.timeout_ms
                .filter(|&v| v > 0)
                .unwrap_or(DEFAULT_HTTP_TIMEOUT_MS)
                .clamp(MIN_HTTP_TIMEOUT_MS, MAX_HTTP_TIMEOUT_MS),
        );

        let mut hmap = HeaderMap::new();
        for (k, v) in &req.headers {
            if let (Ok(hn), Ok(hv)) = (
                HeaderName::from_bytes(k.as_bytes()),
                HeaderValue::from_str(v),
            ) {
                hmap.insert(hn, hv);
            }
        }

        const MAX_REDIRECTS: usize = 5;
        let mut pending_media = resolved_media_body;
        let mut pending_multipart = req.multipart;
        let mut pending_body = req.body;
        let mut resp = None;
        for hop in 0..=MAX_REDIRECTS {
            let mut builder = self
                .client
                .request(method.clone(), current_url.clone())
                .headers(hmap.clone())
                .timeout(timeout);
            if let Some((bytes, mime)) = pending_media.as_ref() {
                if !hmap.contains_key(reqwest::header::CONTENT_TYPE) {
                    if let Some(ct) = mime {
                        builder = builder.header(reqwest::header::CONTENT_TYPE, ct.clone());
                    }
                }
                builder = builder.body(bytes.clone());
            } else if let Some(parts) = pending_multipart.as_ref() {
                let form = build_bounded_multipart_form(parts)?;
                builder = builder.multipart(form);
            } else if let Some(body) = pending_body.as_ref() {
                builder = builder.body(body.clone());
            }

            let r = builder
                .send()
                .await
                .map_err(|e| format!("HTTP 请求失败：{}", format_plugin_reqwest_error(e)))?;
            if r.status().is_redirection() {
                if hop == MAX_REDIRECTS {
                    return Err("HTTP 重定向次数过多（>5 次）".to_string());
                }
                let loc = r
                    .headers()
                    .get(reqwest::header::LOCATION)
                    .and_then(|v| v.to_str().ok())
                    .ok_or_else(|| "HTTP 重定向缺少 Location 头".to_string())?;
                let next_url = current_url
                    .join(loc.trim())
                    .map_err(|e| format!("重定向目标 URL 非法（{loc}）：{e}"))?;
                let validated =
                    validate_url_permission(permissions, "http", next_url.as_str(), &["http", "https"])?;
                validate_resolved_dns_ssrf(&validated, permissions, "http").await?;
                if matches!(r.status().as_u16(), 301..=303) {
                    if method != reqwest::Method::HEAD {
                        method = reqwest::Method::GET;
                    }
                    pending_media = None;
                    pending_multipart = None;
                    pending_body = None;
                    hmap.remove(reqwest::header::CONTENT_LENGTH);
                    hmap.remove(reqwest::header::CONTENT_TYPE);
                }
                // 跨源重定向自动剥离 Authorization / Proxy-Authorization / Cookie / Host 防凭据泄漏与 Host 伪造
                if validated.origin() != current_url.origin() {
                    hmap.remove(reqwest::header::AUTHORIZATION);
                    hmap.remove(reqwest::header::PROXY_AUTHORIZATION);
                    hmap.remove(reqwest::header::COOKIE);
                    hmap.remove(reqwest::header::HOST);
                }
                current_url = validated;
                continue;
            }
            resp = Some(r);
            break;
        }
        let mut resp = resp.ok_or_else(|| "HTTP 请求未获得响应".to_string())?;
        let status = resp.status().as_u16();
        let ok = resp.status().is_success();
        let mut resp_headers = BTreeMap::new();
        for (k, v) in resp.headers() {
            if let Ok(s) = v.to_str() {
                resp_headers.insert(k.as_str().to_string(), s.to_string());
            }
        }
        const MAX_BINARY_HTTP_BODY_BYTES: usize = 10 * 1024 * 1024;
        let want_base64 = req
            .response_type
            .as_deref()
            .is_some_and(|t| t.eq_ignore_ascii_case("base64"));
        let max_bytes = if want_base64 {
            MAX_BINARY_HTTP_BODY_BYTES
        } else {
            MAX_HTTP_BODY_BYTES
        };
        if let Some(cl) = resp
            .headers()
            .get(reqwest::header::CONTENT_LENGTH)
            .and_then(|v| v.to_str().ok())
            .and_then(|s| s.trim().parse::<usize>().ok())
        {
            if want_base64 && cl > MAX_BINARY_HTTP_BODY_BYTES {
                return Err(format!(
                    "插件 HTTP 二进制响应过大（{cl} 字节，超过 10 MiB 上限）"
                ));
            }
        }
        // 流式封顶读取响应体，杜绝超大流把整进程 OOM
        let mut raw_bytes = Vec::new();
        while let Some(chunk) = resp
            .chunk()
            .await
            .map_err(|e| format!("读取 HTTP 响应体失败：{}", format_plugin_reqwest_error(e)))?
        {
            if want_base64 && raw_bytes.len() + chunk.len() > max_bytes {
                return Err(format!(
                    "插件 HTTP 二进制响应过大（超过 {} 字节上限）",
                    MAX_BINARY_HTTP_BODY_BYTES
                ));
            }
            let remaining = max_bytes.saturating_sub(raw_bytes.len());
            if remaining == 0 {
                break;
            }
            if chunk.len() <= remaining {
                raw_bytes.extend_from_slice(&chunk);
            } else {
                raw_bytes.extend_from_slice(&chunk[..remaining]);
                break;
            }
        }
        let body = if want_base64 {
            base64::engine::general_purpose::STANDARD.encode(&raw_bytes)
        } else {
            String::from_utf8_lossy(&raw_bytes).to_string()
        };
        Ok(PluginHttpResponse {
            ok,
            status,
            headers: resp_headers,
            body,
        })
    }
}

/// 原地清除 `reqwest::Error` 中的 URL 凭据/查询串/fragment 后展开完整根因链，避免引入 LLM 领域依赖。
fn format_plugin_reqwest_error(mut err: reqwest::Error) -> String {
    let failed = err.url_mut().is_some_and(|url| {
        let ok_u = url.set_username("").is_ok();
        let ok_p = url.set_password(None).is_ok();
        url.set_query(None);
        url.set_fragment(None);
        !(ok_u && ok_p)
    });
    if failed {
        err = err.without_url();
    }
    mio_model::format_error_chain(&err)
}

pub fn safe_plugin_entry(plugin_dir: &Path, entry_rel: &str) -> Result<PathBuf, String> {
    let trimmed = entry_rel.trim();
    if trimmed.is_empty()
        || trimmed.contains('\0')
        || trimmed.starts_with('/')
        || trimmed.contains('\\')
        || trimmed.contains("..")
        || trimmed.contains(':')
    {
        return Err(format!("非法的插件入口路径：{entry_rel}"));
    }
    let rel_path = Path::new(trimmed);
    if rel_path.is_absolute()
        || !rel_path
            .components()
            .all(|c| matches!(c, Component::Normal(_) | Component::CurDir))
        || has_forbidden_entry_segment(rel_path, true)
    {
        return Err(format!("非法的插件入口路径：{entry_rel}"));
    }
    let canon_dir = fs::canonicalize(plugin_dir)
        .map_err(|e| format!("插件目录不可访问（{}）：{e}", plugin_dir.display()))?;
    if !canon_dir.is_dir() {
        return Err(format!("插件目录无效：{}", plugin_dir.display()));
    }
    let candidate = canon_dir.join(rel_path);
    let canon_entry = fs::canonicalize(&candidate).map_err(|_| {
        if fs::symlink_metadata(&candidate).is_ok() {
            format!("安全拦截：插件入口包含失效或不可访问的符号链接：{entry_rel}")
        } else {
            format!("插件入口脚本不存在：{}", candidate.display())
        }
    })?;
    if !mio_model::path_starts_with_os(&canon_entry, &canon_dir)
        || mio_model::path_eq_os(&canon_entry, &canon_dir)
    {
        return Err(format!("安全拦截：插件入口脚本越界逃逸：{entry_rel}"));
    }
    if canon_entry
        .strip_prefix(&canon_dir)
        .map(|rel| has_forbidden_entry_segment(rel, false))
        .unwrap_or(true)
    {
        return Err(format!("安全拦截：禁止加载插件私有数据目录入口：{entry_rel}"));
    }
    if !canon_entry.is_file() {
        return Err(format!("插件入口脚本不存在：{}", canon_entry.display()));
    }
    Ok(canon_entry)
}

fn has_forbidden_entry_segment(path: &Path, reject_trailing: bool) -> bool {
    path.components().any(|c| match c {
        Component::Normal(seg) => {
            let s = seg.to_string_lossy();
            (reject_trailing && (s.ends_with('.') || s.ends_with(' ')))
                || s.trim_end_matches(['.', ' ']).eq_ignore_ascii_case(".data")
        }
        _ => false,
    })
}

#[allow(dead_code)]
pub fn error_json(msg: &str) -> Value {
    json!({ "error": msg })
}

fn build_bounded_multipart_form(
    parts: &[PluginHttpMultipartPart],
) -> Result<reqwest::multipart::Form, String> {
    const MAX_MULTIPART_PARTS: usize = 64;
    if parts.len() > MAX_MULTIPART_PARTS {
        return Err(format!(
            "multipart 分段数过多（{} > {}）",
            parts.len(),
            MAX_MULTIPART_PARTS
        ));
    }
    let mut total_bytes: usize = 0;
    let mut form = reqwest::multipart::Form::new();
    for p in parts {
        if let Some(b64) = &p.base64 {
            let trimmed = b64.trim();
            // base64 解码上限近似为 len * 3 / 4，先按编码长度粗检防超大字符串分配 OOM
            let estimated = (trimmed.len() / 4).saturating_mul(3);
            if total_bytes.saturating_add(estimated) > MAX_MULTIPART_PAYLOAD_BYTES {
                return Err(format!(
                    "multipart 上传总大小超过上限（{} 字节）",
                    MAX_MULTIPART_PAYLOAD_BYTES
                ));
            }
            let data = base64::engine::general_purpose::STANDARD
                .decode(trimmed)
                .map_err(|e| format!("multipart base64 解码失败：{e}"))?;
            total_bytes = total_bytes.saturating_add(data.len());
            if total_bytes > MAX_MULTIPART_PAYLOAD_BYTES {
                return Err(format!(
                    "multipart 上传总大小超过上限（{} 字节）",
                    MAX_MULTIPART_PAYLOAD_BYTES
                ));
            }
            let mut part = reqwest::multipart::Part::bytes(data)
                .file_name(p.file_name.clone().unwrap_or_else(|| "file.bin".to_string()));
            if let Some(ct) = &p.content_type {
                part = part
                    .mime_str(ct)
                    .map_err(|e| format!("multipart MIME 非法：{e}"))?;
            }
            form = form.part(p.name.clone(), part);
        } else {
            let text = p.value.clone().unwrap_or_default();
            total_bytes = total_bytes.saturating_add(text.len());
            if total_bytes > MAX_MULTIPART_PAYLOAD_BYTES {
                return Err(format!(
                    "multipart 上传总大小超过上限（{} 字节）",
                    MAX_MULTIPART_PAYLOAD_BYTES
                ));
            }
            form = form.text(p.name.clone(), text);
        }
    }
    Ok(form)
}

#[cfg(test)]
mod tests {
    use super::*;

    enum TestEntryLink {
        File(PathBuf),
        Dir(PathBuf),
    }

    impl Drop for TestEntryLink {
        fn drop(&mut self) {
            match self {
                TestEntryLink::File(p) => {
                    let _ = fs::remove_file(p);
                }
                TestEntryLink::Dir(p) => {
                    let _ = fs::remove_dir(p);
                }
            }
        }
    }

    fn create_escape_entry_link(
        plugin_dir: &Path,
        outside_dir: &Path,
        outside_file: &Path,
    ) -> (TestEntryLink, String) {
        #[cfg(unix)]
        {
            let link = plugin_dir.join("escape.js");
            std::os::unix::fs::symlink(outside_file, &link).expect("create unix symlink");
            (TestEntryLink::File(link), "escape.js".to_string())
        }
        #[cfg(windows)]
        {
            let link = plugin_dir.join("escape.js");
            if std::os::windows::fs::symlink_file(outside_file, &link).is_ok() {
                return (TestEntryLink::File(link), "escape.js".to_string());
            }
            let junc = plugin_dir.join("escape_dir");
            let out = std::process::Command::new("cmd")
                .args(["/C", "mklink", "/J"])
                .arg(&junc)
                .arg(outside_dir)
                .output()
                .expect("spawn mklink /J");
            assert!(out.status.success(), "mklink /J must succeed on Windows");
            (TestEntryLink::Dir(junc), "escape_dir/evil.js".to_string())
        }
    }

    #[test]
    fn safe_plugin_entry_accepts_valid_in_dir_script_and_blocks_symlink_or_traversal_escape() {
        let base =
            std::env::temp_dir().join(format!("mio_safe_entry_{}", uuid::Uuid::new_v4()));
        let plugin_dir = base.join("plugin");
        let outside_dir = base.join("outside");
        fs::create_dir_all(plugin_dir.join("com.mine.mio")).unwrap();
        fs::create_dir_all(&outside_dir).unwrap();

        let main_js = plugin_dir.join("main.js");
        let ns_main_js = plugin_dir.join("com.mine.mio").join("main.js");
        let evil_js = outside_dir.join("evil.js");
        fs::write(&main_js, "module.exports = { ok: () => 'in-dir' };").unwrap();
        fs::write(&ns_main_js, "module.exports = { ok: () => 'ns-dir' };").unwrap();
        fs::write(&evil_js, "module.exports = { ok: () => 'escaped' };").unwrap();

        // 正例：合法的目录内 main.js 与子目录入口必须放行并返回规范化路径
        let ok_root = safe_plugin_entry(&plugin_dir, "main.js").expect("valid main.js must pass");
        assert_eq!(ok_root, fs::canonicalize(&main_js).unwrap());
        let ok_ns = safe_plugin_entry(&plugin_dir, "com.mine.mio/main.js")
            .expect("valid nested main.js must pass");
        assert_eq!(ok_ns, fs::canonicalize(&ns_main_js).unwrap());

        // 反例 1：符号链接 / NTFS Junction 越界逃逸必须被拦截
        let (link_guard, escape_rel) =
            create_escape_entry_link(&plugin_dir, &outside_dir, &evil_js);
        let escape_err = safe_plugin_entry(&plugin_dir, &escape_rel)
            .expect_err("symlink/junction escaping plugin_dir must be rejected");
        assert!(
            escape_err.contains("越界") || escape_err.contains("安全拦截"),
            "got: {escape_err}"
        );
        drop(link_guard);

        // 反例 2：路径穿越、绝对路径、反斜杠、空串、NUL 字节与目录本身必须拒绝
        for bad in [
            "",
            "   ",
            "../outside/evil.js",
            "/etc/passwd",
            r"com.mine.mio\main.js",
            "main.js\0.txt",
            ".",
            "missing.js",
        ] {
            assert!(
                safe_plugin_entry(&plugin_dir, bad).is_err(),
                "invalid entry '{bad:?}' must be rejected"
            );
        }

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn build_bounded_multipart_form_rejects_oversized_base64_and_too_many_parts() {
        let huge_b64 = "AAAA".repeat((MAX_MULTIPART_PAYLOAD_BYTES / 3) + 16);
        let err = build_bounded_multipart_form(&[PluginHttpMultipartPart {
            name: "file".into(),
            value: None,
            base64: Some(huge_b64),
            file_name: Some("huge.bin".into()),
            content_type: None,
        }])
        .expect_err("oversized base64 multipart must fail closed");
        assert!(err.contains("上限"), "got: {err}");

        let many: Vec<PluginHttpMultipartPart> = (0..65)
            .map(|i| PluginHttpMultipartPart {
                name: format!("k{i}"),
                value: Some("v".into()),
                base64: None,
                file_name: None,
                content_type: None,
            })
            .collect();
        let many_err = build_bounded_multipart_form(&many)
            .expect_err("over 64 multipart parts must fail closed");
        assert!(many_err.contains("过多"), "got: {many_err}");
    }

    #[tokio::test]
    async fn plugin_http_error_chain_redacts_url_credentials_and_exposes_root_cause() {
        let closed = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = closed.local_addr().unwrap();
        drop(closed);

        let client = reqwest::Client::builder().no_proxy().build().unwrap();
        let raw_err = client
            .get(format!(
                "http://bot:SecretPass123@{addr}/hook?api_key=sk-plugin-secret-9999&token=tok_secret_8888&ok=1#frag=secret"
            ))
            .send()
            .await
            .expect_err("closed port must fail");
        let msg = format!("HTTP 请求失败：{}", format_plugin_reqwest_error(raw_err));
        assert!(msg.matches(": ").count() >= 2, "must expand source chain: {msg}");
        assert!(msg.contains(&format!("http://{addr}/hook")), "must preserve clean path: {msg}");
        assert!(!msg.contains("SecretPass123"), "userinfo password leaked: {msg}");
        assert!(!msg.contains("sk-plugin-secret-9999"), "api_key leaked: {msg}");
        assert!(!msg.contains("tok_secret_8888"), "token leaked: {msg}");
        assert!(!msg.contains("frag=secret"), "fragment leaked: {msg}");
    }
}
