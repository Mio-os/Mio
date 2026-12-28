//! 三层认证运行时管理器（会话解析、主体隔离、反代感知安全 Cookie、同源 CSRF 校验与指数退避限流）。

use crate::auth::{extract_bearer_token, RequestPrincipal, ServerAuth};
use crate::auth_store::AuthStore;
use crate::event_bus::now_epoch_ms;
use crate::AppState;
use axum::http::header::{AUTHORIZATION, COOKIE, HOST, ORIGIN};
use axum::http::{HeaderMap, Uri};
use std::collections::HashMap;
use std::net::IpAddr;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};

/// 浏览器 Web 会话 Cookie 名称（HttpOnly + SameSite=Lax）。
pub const SESSION_COOKIE_NAME: &str = "mio_session";

/// 跨端原生客户端（Tauri / Android）安全中心短期管理员会话头（15 分钟内存态，绝不落盘）。
pub const ADMIN_SESSION_HEADER: &str = "x-mio-admin-session";

/// 勾选「保持登录」后的持久化会话有效期（30 天）。
pub const REMEMBER_SESSION_TTL_SECS: u64 = 30 * 24 * 60 * 60;

/// 未勾选「保持登录」时的服务端兜底有效期（12 小时；浏览器关闭同时清理会话 Cookie）。
pub const EPHEMERAL_SESSION_TTL_SECS: u64 = 12 * 60 * 60;

/// 原生端跨源安全中心短期管理员会话有效期（15 分钟）。
pub const SCOPED_ADMIN_SESSION_TTL_SECS: u64 = 15 * 60;

/// 防爆破阈值：同一来源连续失败 5 次后触发锁定，初始 60 秒并逐级加倍封顶 900 秒。
const MAX_FAILED_ATTEMPTS: u32 = 5;
const BASE_LOCKOUT_SECS: u64 = 60;
const MAX_LOCKOUT_SECS: u64 = 900;

/// 服务端外置 Web UI 与认证运行时配置。
#[derive(Clone, Default)]
pub struct WebRuntimeConfig {
    /// 外置静态 Web UI 目录（含 `index.html`），为空时纯无头 API 模式。
    pub web_dir: Option<PathBuf>,
    /// 兼容旧版 `--web-password`：若 `auth.db` 尚无管理员，则一次性初始化为 `admin`。
    pub web_password: Option<String>,
    /// 是否在未登录锁屏界面隐藏用户头像、昵称与锁屏壁纸（公网隐身部署开关）。
    pub hide_lock_profile: bool,
    /// Tauri Sidecar / 本机托管模式：跳过 OOBE 与 Web 锁屏，仅验进程级临时 Bearer Token。
    pub sidecar_mode: bool,
    /// 可选持久化认证库；为 `None` 时自动使用内存 SQLite（供单测与嵌入式测试路由使用）。
    pub auth_store: Option<Arc<AuthStore>>,
}

#[derive(Debug, Clone, Default)]
struct RateLimitRecord {
    failures: u32,
    lockout_level: u32,
    locked_until_ms: i64,
}

/// 统一管理三层主体解析、持久化认证库引用与防爆破限流。
pub struct WebAuthManager {
    store: Arc<AuthStore>,
    hide_lock_profile: bool,
    web_ui_enabled: bool,
    sidecar_mode: bool,
    persistent_auth: bool,
    rate_limits: Mutex<HashMap<String, RateLimitRecord>>,
}

impl WebAuthManager {
    pub fn from_config(cfg: &WebRuntimeConfig) -> Self {
        let persistent_auth = !cfg.sidecar_mode && cfg.auth_store.is_some();
        let store = if cfg.sidecar_mode {
            Arc::new(AuthStore::open_in_memory().expect("in-memory auth store must open"))
        } else {
            cfg.auth_store.clone().unwrap_or_else(|| {
                Arc::new(AuthStore::open_in_memory().expect("in-memory auth store must open"))
            })
        };
        if !cfg.sidecar_mode {
            if let Some(pwd) = cfg
                .web_password
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty())
            {
                if let Err(err) = store.seed_admin_if_missing("admin", pwd) {
                    tracing::warn!(error = %err, "Failed to seed legacy --web-password admin account");
                }
            }
            // 启动阶段预热媒体签名主密钥至内存缓存，避免请求线程首次冷启动时同步锁 SQLite / 落盘主密钥
            if persistent_auth {
                let _ = store.media_signing_secret();
            }
        }
        Self {
            store,
            hide_lock_profile: cfg.hide_lock_profile,
            web_ui_enabled: !cfg.sidecar_mode && cfg.web_dir.is_some(),
            sidecar_mode: cfg.sidecar_mode,
            persistent_auth,
            rate_limits: Mutex::new(HashMap::new()),
        }
    }

    pub fn store(&self) -> &Arc<AuthStore> {
        &self.store
    }

    pub fn is_web_ui_enabled(&self) -> bool {
        self.web_ui_enabled
    }

    pub fn hide_lock_profile(&self) -> bool {
        self.hide_lock_profile
    }

    pub fn is_sidecar_mode(&self) -> bool {
        self.sidecar_mode
    }

    /// 媒体直链 HMAC 签发/验签密钥：优先使用 `auth.db` 持久化 `enc:v1:` 主密钥（独立于明文 API Token）；
    /// Sidecar 或显式 `--token` 场景可回退 `ServerAuth`；完全无鉴权模式才允许返回空串。
    pub fn effective_media_secret(&self, auth: &ServerAuth) -> String {
        if !self.is_auth_required(auth) {
            return String::new();
        }
        if self.sidecar_mode {
            let tok = auth.secret_token().trim();
            if !tok.is_empty() {
                return tok.to_string();
            }
        }
        self.store.media_signing_secret()
    }

    pub fn is_auth_required(&self, auth: &ServerAuth) -> bool {
        if self.sidecar_mode {
            return auth.is_token_required();
        }
        self.persistent_auth
            || auth.is_token_required()
            || self.web_ui_enabled
            || self.store.has_admin()
            || self.store.has_any_active_token()
            || self.store.has_setup_code()
    }

    pub fn setup_required(&self) -> bool {
        !self.sidecar_mode && !self.store.has_admin()
    }

    /// 统一解析请求主体（三层严格分层，API Token 绝不可伪造为 `AdminSession`）：
    /// 1. 开放本地无鉴权模式 → `OpenLocal`
    /// 2. 跨端原生短期安全中心头 `X-Mio-Admin-Session` → `AdminSession { via_cookie: false }`
    /// 3. 同源浏览器 `HttpOnly` Cookie `mio_session` → `AdminSession { via_cookie: true }`
    /// 4. `Authorization: Bearer <token>` → `SidecarToken`（Sidecar 模式）或 `ApiToken`（PAT 库 / 显式 `--token`）
    pub fn resolve_principal(
        &self,
        auth: &ServerAuth,
        headers: &HeaderMap,
    ) -> Option<RequestPrincipal> {
        if !self.is_auth_required(auth) {
            return Some(RequestPrincipal::OpenLocal);
        }

        // Sidecar / 嵌入模式严格隔离：仅接受与进程随机令牌匹配的 Bearer，绝不采信 Cookie/AdminSession/PAT
        if self.sidecar_mode {
            let bearer_header = headers.get(AUTHORIZATION).and_then(|v| v.to_str().ok());
            if let Some(token) = extract_bearer_token(bearer_header) {
                if auth.is_token_required() && auth.constant_time_equals(token) {
                    return Some(RequestPrincipal::SidecarToken);
                }
            }
            return None;
        }

        if let Some(admin_tok) = headers
            .get(ADMIN_SESSION_HEADER)
            .and_then(|v| v.to_str().ok())
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            if let Some(sess) = self.store.validate_session(admin_tok) {
                return Some(RequestPrincipal::AdminSession {
                    session_id: sess.session_id,
                    username: sess.username,
                    via_cookie: false,
                });
            }
        }

        if let Some(sid) = extract_session_cookie(headers) {
            if let Some(sess) = self.store.validate_session(&sid) {
                return Some(RequestPrincipal::AdminSession {
                    session_id: sess.session_id,
                    username: sess.username,
                    via_cookie: true,
                });
            }
        }

        let bearer_header = headers.get(AUTHORIZATION).and_then(|v| v.to_str().ok());
        if let Some(token) = extract_bearer_token(bearer_header) {
            if let Some((token_id, name)) = self.store.verify_api_token(token) {
                return Some(RequestPrincipal::ApiToken { token_id, name });
            }
            if auth.is_token_required() && auth.constant_time_equals(token) {
                return Some(RequestPrincipal::ApiToken {
                    token_id: "cli_token".to_string(),
                    name: "启动参数令牌".to_string(),
                });
            }
        }

        None
    }

    /// 异步版本主体解析：Sidecar 模式走零锁纯内存快路径，独立模式自动下放 `spawn_blocking` 避免在 Tokio 工作线程阻塞 SQLite。
    pub async fn resolve_principal_async(
        self: &Arc<Self>,
        auth: &ServerAuth,
        headers: HeaderMap,
    ) -> Option<RequestPrincipal> {
        if self.sidecar_mode {
            return self.resolve_principal(auth, &headers);
        }
        let this = Arc::clone(self);
        let auth_cloned = auth.clone();
        tokio::task::spawn_blocking(move || this.resolve_principal(&auth_cloned, &headers))
            .await
            .ok()
            .flatten()
    }

    /// 异步版本 OOBE 初始化态探测：Sidecar 零锁直返，独立模式走 `spawn_blocking`。
    pub async fn setup_required_async(self: &Arc<Self>) -> bool {
        if self.sidecar_mode {
            return false;
        }
        let this = Arc::clone(self);
        tokio::task::spawn_blocking(move || this.setup_required())
            .await
            .unwrap_or(false)
    }

    /// 异步版本媒体签名主密钥读取：Sidecar 与已预热持久化模式走零阻塞快路径，冷态回退 `spawn_blocking`。
    pub async fn effective_media_secret_async(self: &Arc<Self>, auth: &ServerAuth) -> String {
        if self.sidecar_mode {
            return self.effective_media_secret(auth);
        }
        if self.persistent_auth {
            if let Ok(cache) = self.store.cached_media_secret.lock() {
                if let Some(ref secret) = *cache {
                    return secret.clone();
                }
            }
        }
        let this = Arc::clone(self);
        let auth_cloned = auth.clone();
        tokio::task::spawn_blocking(move || this.effective_media_secret(&auth_cloned))
            .await
            .unwrap_or_default()
    }

    /// 异步版本媒体签名校验（供中间件避免在 Tokio 工作线程同步锁 SQLite）。
    pub async fn verify_signed_media_async(
        self: &Arc<Self>,
        auth: &ServerAuth,
        query: Option<String>,
    ) -> bool {
        let this = Arc::clone(self);
        let auth_cloned = auth.clone();
        tokio::task::spawn_blocking(move || {
            let media_secret = this.effective_media_secret(&auth_cloned);
            !(this.is_auth_required(&auth_cloned) && media_secret.trim().is_empty())
                && crate::verify_signed_media_query(&media_secret, query.as_deref())
        })
        .await
        .unwrap_or(false)
    }

    pub fn is_request_authenticated(&self, auth: &ServerAuth, headers: &HeaderMap) -> bool {
        self.resolve_principal(auth, headers).is_some()
    }

    pub fn check_rate_limit(&self, client_key: &str) -> Result<(), u64> {
        let now_ms = now_epoch_ms();
        let Ok(map) = self.rate_limits.lock() else {
            return Ok(());
        };
        if let Some(rec) = map.get(client_key) {
            if rec.locked_until_ms > now_ms {
                let remaining_ms = rec.locked_until_ms - now_ms;
                let secs = ((remaining_ms + 999) / 1000).max(1) as u64;
                return Err(secs);
            }
        }
        Ok(())
    }

    pub fn record_failure(&self, client_key: &str) -> Option<u64> {
        let now_ms = now_epoch_ms();
        let Ok(mut map) = self.rate_limits.lock() else {
            return None;
        };
        if map.len() >= 1024 {
            map.retain(|_, rec| rec.locked_until_ms > now_ms || rec.failures > 0);
            if map.len() >= 1024 {
                let unlocked: Vec<String> = map
                    .iter()
                    .filter(|(k, rec)| k.as_str() != client_key && rec.locked_until_ms <= now_ms)
                    .map(|(k, _)| k.clone())
                    .collect();
                for k in unlocked {
                    map.remove(&k);
                    if map.len() < 1024 {
                        break;
                    }
                }
            }
            if map.len() >= 1024 {
                if let Some(oldest_key) = map
                    .iter()
                    .filter(|(k, _)| k.as_str() != client_key)
                    .min_by_key(|(_, rec)| rec.locked_until_ms)
                    .map(|(k, _)| k.clone())
                {
                    map.remove(&oldest_key);
                }
            }
        }
        let entry = map.entry(client_key.to_string()).or_default();
        if entry.locked_until_ms > now_ms {
            let secs = (((entry.locked_until_ms - now_ms) + 999) / 1000).max(1) as u64;
            return Some(secs);
        }
        entry.failures += 1;
        if entry.failures >= MAX_FAILED_ATTEMPTS {
            let shift = entry.lockout_level.min(4);
            let lockout_secs = (BASE_LOCKOUT_SECS << shift).min(MAX_LOCKOUT_SECS);
            entry.lockout_level = entry.lockout_level.saturating_add(1);
            entry.failures = 0;
            entry.locked_until_ms = now_ms + (lockout_secs as i64) * 1000;
            return Some(lockout_secs);
        }
        None
    }

    pub fn clear_failures(&self, client_key: &str) {
        if let Ok(mut map) = self.rate_limits.lock() {
            map.remove(client_key);
        }
    }
}

#[derive(Clone)]
pub(crate) struct AuthRouterState {
    pub app: Arc<AppState>,
    pub web_auth: Arc<WebAuthManager>,
}

pub fn extract_session_cookie(headers: &HeaderMap) -> Option<String> {
    for raw in headers.get_all(COOKIE) {
        let Ok(text) = raw.to_str() else { continue };
        for pair in text.split(';') {
            let Some((name, value)) = pair.trim().split_once('=') else {
                continue;
            };
            if name.trim() == SESSION_COOKIE_NAME {
                let v = value.trim();
                if !v.is_empty() {
                    return Some(v.to_string());
                }
            }
        }
    }
    None
}

pub fn is_trust_proxy_enabled() -> bool {
    mio_model::parse_env_bool("MIO_TRUST_PROXY")
}

pub fn is_secure_request(headers: &HeaderMap) -> bool {
    is_secure_request_with_trust(headers, is_trust_proxy_enabled())
}

/// 从原始字节流提取最右侧逗号分隔的代理跳（仅对最右非空段做 UTF-8 解码）。
/// 防止攻击者在前半段塞入合法 HTTP `obs-text`（`0x80..=0xFF`）字节导致整行 `HeaderValue::to_str()` 失败，
/// 从而跳过可信反代追加的真实客户端 IP 或 `https` 协议标记。
fn rightmost_header_hop(val: &axum::http::HeaderValue) -> Option<&str> {
    let hop = val
        .as_bytes()
        .rsplit(|&b| b == b',')
        .map(|s| s.trim_ascii())
        .find(|s| !s.is_empty())?;
    std::str::from_utf8(hop).ok()
}

pub fn is_secure_request_with_trust(headers: &HeaderMap, trust_proxy: bool) -> bool {
    if !trust_proxy {
        return false;
    }
    for proto in headers.get_all("x-forwarded-proto").iter().rev() {
        if let Some(rightmost) = rightmost_header_hop(proto) {
            return rightmost.eq_ignore_ascii_case("https");
        }
    }
    for fwd in headers.get_all("forwarded").iter().rev() {
        if let Some(rightmost) = rightmost_header_hop(fwd) {
            for part in rightmost.split(';') {
                if let Some((k, v)) = part.trim().split_once('=') {
                    if k.trim().eq_ignore_ascii_case("proto") {
                        return v.trim().trim_matches('"').eq_ignore_ascii_case("https");
                    }
                }
            }
        }
    }
    false
}

/// 判定是否为直连本机回环请求（非反代且 peer 为 `127.0.0.1` / `::1`）。
/// 非回环或经反代访问 OOBE `/auth/setup` 时强制校验一次性 Setup Code，防公网抢先注册管理员。
pub fn is_direct_loopback_client(headers: &HeaderMap, peer_ip: Option<&str>) -> bool {
    if is_trust_proxy_enabled() {
        return false;
    }
    for proxy_hdr in [
        "x-forwarded-for",
        "forwarded",
        "x-real-ip",
        "x-forwarded-proto",
        "x-forwarded-host",
        "via",
    ] {
        if headers.contains_key(proxy_hdr) {
            return false;
        }
    }
    let Some(raw_ip) = peer_ip.map(str::trim).filter(|s| !s.is_empty()) else {
        return false;
    };
    raw_ip
        .parse::<IpAddr>()
        .map(|ip| ip.is_loopback())
        .unwrap_or(false)
}

/// Cookie 鉴权的写接口同源 CSRF 防护（严格 Fail-Closed）：
/// 1. `Sec-Fetch-Site` 若存在则必须为合法 UTF-8 且严格等于 `same-origin`（拒绝 `cross-site` / `same-site` / `none`）；
/// 2. `Origin` 若存在必须为合法 UTF-8 且与 `Host` 精确同源（拒绝 HTTPS 降级 `http://`、`@` 及路径）；
/// 3. `Origin` 缺省但 `Referer` 存在时，从 `Referer` 提取 `<scheme>://<authority>` 校对与 `Host` 同源；
/// 4. 三者全部缺失时拒绝（Fail-Closed，绝不因缺头放行跨站 Cookie 写请求）。
pub fn verify_same_origin_csrf(headers: &HeaderMap) -> bool {
    let mut verified_sfs = false;
    if let Some(raw_sfs) = headers.get("sec-fetch-site") {
        let Ok(sfs) = raw_sfs.to_str() else {
            return false;
        };
        if !sfs.trim().eq_ignore_ascii_case("same-origin") {
            return false;
        }
        verified_sfs = true;
    }
    let req_host = headers
        .get(HOST)
        .and_then(|v| v.to_str().ok())
        .map(str::trim)
        .filter(|s| !s.is_empty());
    let req_secure = is_secure_request(headers);
    if let Some(raw_origin) = headers.get(ORIGIN) {
        let Ok(origin) = raw_origin.to_str() else {
            return false;
        };
        let Some(host_str) = req_host else {
            return false;
        };
        return is_origin_matching_host(origin, host_str, req_secure);
    }
    if let Some(raw_ref) = headers.get(axum::http::header::REFERER) {
        let Ok(referer) = raw_ref.to_str() else {
            return false;
        };
        let Some(host_str) = req_host else {
            return false;
        };
        let Some(ref_origin) = extract_origin_from_referer(referer) else {
            return false;
        };
        return is_origin_matching_host(&ref_origin, host_str, req_secure);
    }
    verified_sfs
}

fn extract_origin_from_referer(referer: &str) -> Option<String> {
    let uri = referer.trim().parse::<Uri>().ok()?;
    let scheme = uri.scheme_str()?;
    let authority = uri.authority()?.as_str();
    if authority.contains('@') {
        return None;
    }
    Some(format!("{scheme}://{authority}"))
}

fn is_origin_matching_host(origin: &str, request_host: &str, req_is_secure: bool) -> bool {
    let trimmed = origin.trim();
    if trimmed.is_empty() || trimmed.eq_ignore_ascii_case("null") {
        return false;
    }
    let Ok(uri) = trimmed.parse::<Uri>() else {
        return false;
    };
    if uri.query().is_some() || !matches!(uri.path(), "" | "/") {
        return false;
    }
    let Some(scheme) = uri.scheme_str().map(str::to_ascii_lowercase) else {
        return false;
    };
    if scheme != "http" && scheme != "https" {
        return false;
    }
    if req_is_secure && scheme == "http" {
        return false;
    }
    let Some(host) = uri.host().map(str::to_ascii_lowercase) else {
        return false;
    };
    let Some(authority) = uri.authority().map(|a| a.as_str().to_ascii_lowercase()) else {
        return false;
    };
    if authority.contains('@') {
        return false;
    }
    let req_host = request_host.to_ascii_lowercase();
    if authority == req_host {
        return true;
    }
    let default_port = if scheme == "https" { 443 } else { 80 };
    (uri.port_u16() == Some(default_port) && host == req_host)
        || (uri.port_u16().is_none() && req_host == format!("{host}:{default_port}"))
}

pub fn build_set_cookie(session_id: &str, max_age: Option<u64>, secure: bool) -> String {
    let mut parts = vec![
        format!("{SESSION_COOKIE_NAME}={session_id}"),
        "Path=/api/v1".to_string(),
        "HttpOnly".to_string(),
        "SameSite=Lax".to_string(),
    ];
    if let Some(secs) = max_age {
        parts.push(format!("Max-Age={secs}"));
    }
    if secure {
        parts.push("Secure".to_string());
    }
    parts.join("; ")
}

pub fn build_clear_cookie(secure: bool) -> String {
    let mut parts = vec![
        format!("{SESSION_COOKIE_NAME}="),
        "Path=/api/v1".to_string(),
        "HttpOnly".to_string(),
        "SameSite=Lax".to_string(),
        "Max-Age=0".to_string(),
    ];
    if secure {
        parts.push("Secure".to_string());
    }
    parts.join("; ")
}

pub fn resolve_rate_limit_key(headers: &HeaderMap, peer_ip: Option<&str>) -> String {
    resolve_rate_limit_key_with_trust(headers, peer_ip, is_trust_proxy_enabled())
}

pub fn resolve_rate_limit_key_with_trust(
    headers: &HeaderMap,
    peer_ip: Option<&str>,
    trust_proxy: bool,
) -> String {
    if trust_proxy {
        let mut saw_xff = false;
        for xff in headers.get_all("x-forwarded-for").iter().rev() {
            saw_xff = true;
            if let Some(rightmost) = rightmost_header_hop(xff) {
                return rightmost.to_string();
            }
        }
        // 仅当完全不存在 X-Forwarded-For 时才回退 X-Real-IP；若 XFF 存在但最右段非法，直接回退 peer_ip 防伪造绕过
        if !saw_xff {
            if let Some(real_ip) = headers
                .get("x-real-ip")
                .and_then(|v| v.to_str().ok())
                .map(str::trim)
                .filter(|s| !s.is_empty())
            {
                return real_ip.to_string();
            }
        }
    }
    peer_ip
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or("unknown")
        .to_string()
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::http::HeaderValue;

    #[test]
    fn csrf_rejects_cross_site_and_mismatched_origin() {
        // 缺少所有同源证明头（Sec-Fetch-Site / Origin / Referer）必须 Fail-Closed 拒绝
        assert!(!verify_same_origin_csrf(&HeaderMap::new()));

        let mut h = HeaderMap::new();
        h.insert(HOST, HeaderValue::from_static("mio.example.com"));
        h.insert(ORIGIN, HeaderValue::from_static("https://evil.attacker.com"));
        assert!(!verify_same_origin_csrf(&h));

        let mut h_sfs = HeaderMap::new();
        h_sfs.insert("sec-fetch-site", HeaderValue::from_static("cross-site"));
        assert!(!verify_same_origin_csrf(&h_sfs));

        let mut ok = HeaderMap::new();
        ok.insert(HOST, HeaderValue::from_static("mio.example.com:8765"));
        ok.insert(
            ORIGIN,
            HeaderValue::from_static("http://mio.example.com:8765"),
        );
        ok.insert("sec-fetch-site", HeaderValue::from_static("same-origin"));
        assert!(verify_same_origin_csrf(&ok));
    }

    #[test]
    fn secure_request_uses_rightmost_proxy_hop_and_rate_limit_ignores_spoofed_xff() {
        let mut spoofed = HeaderMap::new();
        spoofed.insert("x-forwarded-proto", HeaderValue::from_static("https, http"));
        assert!(!is_secure_request_with_trust(&spoofed, true));

        let mut ok_xfp = HeaderMap::new();
        ok_xfp.insert("x-forwarded-proto", HeaderValue::from_static("http, https"));
        assert!(is_secure_request_with_trust(&ok_xfp, true));
        assert!(!is_secure_request_with_trust(&ok_xfp, false));

        let mut xff = HeaderMap::new();
        xff.insert("x-forwarded-for", HeaderValue::from_static("1.1.1.1, 2.2.2.2"));
        assert_eq!(
            resolve_rate_limit_key_with_trust(&xff, Some("192.168.1.9"), false),
            "192.168.1.9"
        );
        assert_eq!(
            resolve_rate_limit_key_with_trust(&xff, Some("192.168.1.9"), true),
            "2.2.2.2"
        );

        // 安全回归：前缀含合法 HTTP obs-text (0x80) 字节的 XFF/XFP 绝不可导致解析失败而降级或回退伪造 X-Real-IP
        let mut obs_xff = HeaderMap::new();
        obs_xff.insert(
            "x-forwarded-for",
            HeaderValue::from_bytes(b"\x80, 203.0.113.5").unwrap(),
        );
        obs_xff.insert("x-real-ip", HeaderValue::from_static("spoof-attacker-1"));
        assert_eq!(
            resolve_rate_limit_key_with_trust(&obs_xff, Some("127.0.0.1"), true),
            "203.0.113.5"
        );

        let mut bad_xff = HeaderMap::new();
        bad_xff.insert("x-forwarded-for", HeaderValue::from_bytes(b"\x80").unwrap());
        bad_xff.insert("x-real-ip", HeaderValue::from_static("spoof-attacker-2"));
        assert_eq!(
            resolve_rate_limit_key_with_trust(&bad_xff, Some("127.0.0.1"), true),
            "127.0.0.1"
        );

        let mut obs_xfp = HeaderMap::new();
        obs_xfp.insert(
            "x-forwarded-proto",
            HeaderValue::from_bytes(b"\x80, https").unwrap(),
        );
        assert!(is_secure_request_with_trust(&obs_xfp, true));
    }

    #[test]
    fn api_token_never_resolves_as_admin_session() {
        let mgr = WebAuthManager::from_config(&WebRuntimeConfig {
            web_dir: None,
            web_password: Some("StrongPass!2026".to_string()),
            hide_lock_profile: false,
            sidecar_mode: false,
            auth_store: None,
        });
        let pat = mgr.store().create_api_token("phone", None).unwrap();
        let auth = ServerAuth::new("");
        let mut headers = HeaderMap::new();
        headers.insert(
            AUTHORIZATION,
            HeaderValue::from_str(&format!("Bearer {}", pat.token)).unwrap(),
        );
        let principal = mgr.resolve_principal(&auth, &headers).expect("PAT accepted");
        assert!(matches!(principal, RequestPrincipal::ApiToken { .. }));
        assert!(!principal.is_admin_session());
    }

    #[test]
    fn sidecar_mode_ignores_web_password_and_rejects_admin_session_headers() {
        let mgr = WebAuthManager::from_config(&WebRuntimeConfig {
            web_dir: None,
            web_password: Some("InheritedEnvPass!2026".to_string()),
            hide_lock_profile: false,
            sidecar_mode: true,
            auth_store: None,
        });
        assert!(!mgr.store().has_admin(), "sidecar mode must never seed admin from web_password");
        let auth = ServerAuth::new("  sidecar-random-secret  ");
        let mut ok_headers = HeaderMap::new();
        ok_headers.insert(AUTHORIZATION, HeaderValue::from_static("Bearer sidecar-random-secret"));
        assert!(matches!(
            mgr.resolve_principal(&auth, &ok_headers),
            Some(RequestPrincipal::SidecarToken)
        ));
        let mut fake_admin = HeaderMap::new();
        fake_admin.insert(ADMIN_SESSION_HEADER, HeaderValue::from_static("forged-session"));
        assert!(mgr.resolve_principal(&auth, &fake_admin).is_none());
    }
}
