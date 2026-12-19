use crate::auth::ServerAuth;
use crate::event_bus::now_epoch_ms;
use crate::{attach_protocol_header, internal_error, not_found, AppState};
use axum::extract::{Query, State};
use axum::http::header::{
    AUTHORIZATION, CACHE_CONTROL, CONTENT_DISPOSITION, CONTENT_SECURITY_POLICY, CONTENT_TYPE,
    COOKIE, SET_COOKIE, X_CONTENT_TYPE_OPTIONS,
};
use axum::http::{HeaderMap, HeaderValue, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use mio_model::{error_codes, ApiError};
use rand::RngCore;
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};

/// 浏览器 Web 会话 Cookie 名称（HttpOnly + SameSite=Lax）。
pub const SESSION_COOKIE_NAME: &str = "mio_session";

/// 勾选「保持登录」后的会话有效期（7 天）。
pub const REMEMBER_SESSION_TTL_SECS: u64 = 7 * 24 * 60 * 60;

/// 未勾选「保持登录」时的服务端兜底有效期（12 小时；浏览器关闭同时清理会话 Cookie）。
pub const EPHEMERAL_SESSION_TTL_SECS: u64 = 12 * 60 * 60;

/// 防爆破阈值：同一来源连续失败 5 次后触发锁定，初始 60 秒并逐级加倍封顶 900 秒。
const MAX_FAILED_ATTEMPTS: u32 = 5;
const BASE_LOCKOUT_SECS: u64 = 60;
const MAX_LOCKOUT_SECS: u64 = 900;
const MAX_SESSIONS: usize = 256;
const MAX_SESSIONS_PER_CLIENT: usize = 16;

/// 服务端外置 Web UI 与锁屏会话运行时配置。
#[derive(Debug, Clone, Default)]
pub struct WebRuntimeConfig {
    /// 外置静态 Web UI 目录（含 `index.html`），为空时纯无头 API 模式。
    pub web_dir: Option<PathBuf>,
    /// 可选 Web 专用登录密码；为空时直接复用服务端 `--token` 解锁。
    pub web_password: Option<String>,
    /// 是否在未登录锁屏界面隐藏用户头像与昵称（公网隐身部署开关）。
    pub hide_lock_profile: bool,
}

#[derive(Debug, Clone)]
struct SessionRecord {
    expires_at_ms: i64,
    created_at_ms: i64,
    client_key: String,
}

#[derive(Debug, Clone, Default)]
struct RateLimitRecord {
    failures: u32,
    lockout_level: u32,
    locked_until_ms: i64,
}

/// 统一管理 Web Cookie 会话表、口令校验与防爆破限流。
pub struct WebAuthManager {
    web_password: Option<String>,
    hide_lock_profile: bool,
    web_ui_enabled: bool,
    media_ephemeral_secret: String,
    sessions: Mutex<HashMap<String, SessionRecord>>,
    rate_limits: Mutex<HashMap<String, RateLimitRecord>>,
}

impl WebAuthManager {
    pub fn from_config(cfg: &WebRuntimeConfig) -> Self {
        let web_password = cfg
            .web_password
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned);
        let mut raw = [0u8; 32];
        rand::rng().fill_bytes(&mut raw);
        let media_ephemeral_secret = URL_SAFE_NO_PAD.encode(raw);
        Self {
            web_password,
            hide_lock_profile: cfg.hide_lock_profile,
            web_ui_enabled: cfg.web_dir.is_some(),
            media_ephemeral_secret,
            sessions: Mutex::new(HashMap::new()),
            rate_limits: Mutex::new(HashMap::new()),
        }
    }

    /// 媒体直链 HMAC 签发/验签密钥：优先用 `--token`；当仅配 `--web-password` 而 `--token` 为空时
    /// 绝不退回空串放空门，改用进程级 CSPRNG 密钥签名；完全无鉴权模式才允许返回空串。
    pub fn effective_media_secret(&self, auth: &ServerAuth) -> String {
        let tok = auth.secret_token().trim();
        if !tok.is_empty() {
            return tok.to_string();
        }
        if self.is_auth_required(auth) {
            return self.media_ephemeral_secret.clone();
        }
        String::new()
    }

    pub fn is_web_ui_enabled(&self) -> bool {
        self.web_ui_enabled
    }

    pub fn hide_lock_profile(&self) -> bool {
        self.hide_lock_profile
    }

    pub fn is_auth_required(&self, auth: &ServerAuth) -> bool {
        auth.is_token_required() || self.web_password.is_some()
    }

    /// 恒定时间校验口令：若配置了 `--web-password`，同时接受该密码与服务端 `--token`；否则校验 `--token`。
    pub fn verify_passphrase(&self, auth: &ServerAuth, provided: &str) -> bool {
        let candidate = provided.trim();
        if !self.is_auth_required(auth) {
            return true;
        }
        if candidate.is_empty() {
            return false;
        }
        if let Some(pwd) = &self.web_password {
            if crate::auth::constant_time_digest_eq(pwd, candidate) {
                return true;
            }
        }
        auth.is_token_required() && auth.constant_time_equals(candidate)
    }

    pub fn create_session(&self, remember: bool) -> (String, Option<u64>) {
        self.create_session_for_client("local", remember)
    }

    pub fn create_session_for_client(
        &self,
        client_key: &str,
        remember: bool,
    ) -> (String, Option<u64>) {
        let mut bytes = [0u8; 32];
        rand::rng().fill_bytes(&mut bytes);
        let session_id = URL_SAFE_NO_PAD.encode(bytes);
        let ttl_secs = if remember {
            REMEMBER_SESSION_TTL_SECS
        } else {
            EPHEMERAL_SESSION_TTL_SECS
        };
        let now_ms = now_epoch_ms();
        let expires_at_ms = now_ms + (ttl_secs as i64) * 1000;
        let owner = if client_key.trim().is_empty() {
            "local"
        } else {
            client_key.trim()
        };

        if let Ok(mut map) = self.sessions.lock() {
            map.retain(|_, rec| rec.expires_at_ms > now_ms);
            // 单客户端 IP 封顶 MAX_SESSIONS_PER_CLIENT（16），防止单一来源刷爆全局 256 会话池踢掉其他合法用户
            while map.values().filter(|rec| rec.client_key == owner).count()
                >= MAX_SESSIONS_PER_CLIENT
            {
                let Some(oldest_own) = map
                    .iter()
                    .filter(|(_, rec)| rec.client_key == owner)
                    .min_by_key(|(_, rec)| (rec.created_at_ms, rec.expires_at_ms))
                    .map(|(k, _)| k.clone())
                else {
                    break;
                };
                map.remove(&oldest_own);
            }
            if map.len() >= MAX_SESSIONS {
                let mut counts: HashMap<&str, usize> = HashMap::new();
                for rec in map.values() {
                    *counts.entry(rec.client_key.as_str()).or_insert(0) += 1;
                }
                let max_count = counts.values().copied().max().unwrap_or(0);
                let victim = map
                    .iter()
                    .filter(|(_, rec)| counts.get(rec.client_key.as_str()).copied() == Some(max_count))
                    .min_by_key(|(_, rec)| (rec.created_at_ms, rec.expires_at_ms))
                    .map(|(k, _)| k.clone());
                if let Some(oldest_key) = victim {
                    map.remove(&oldest_key);
                }
            }
            map.insert(
                session_id.clone(),
                SessionRecord {
                    expires_at_ms,
                    created_at_ms: now_ms,
                    client_key: owner.to_string(),
                },
            );
        }

        let cookie_max_age = if remember { Some(ttl_secs) } else { None };
        (session_id, cookie_max_age)
    }

    pub fn validate_session(&self, session_id: &str) -> bool {
        let trimmed = session_id.trim();
        if trimmed.is_empty() {
            return false;
        }
        let now_ms = now_epoch_ms();
        let Ok(mut map) = self.sessions.lock() else {
            return false;
        };
        let Some(rec) = map.get(trimmed) else {
            return false;
        };
        if rec.expires_at_ms <= now_ms {
            map.remove(trimmed);
            return false;
        }
        true
    }

    pub fn revoke_session(&self, session_id: &str) {
        if let Ok(mut map) = self.sessions.lock() {
            map.remove(session_id.trim());
        }
    }

    pub fn revoke_all_sessions(&self) {
        if let Ok(mut map) = self.sessions.lock() {
            map.clear();
        }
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
                // 优先淘汰未锁定条目，绝不整表清空活跃 IP 锁定记录（防攻击者用 1024 假 IP 冲刷解锁）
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

    pub fn is_request_authenticated(&self, auth: &ServerAuth, headers: &HeaderMap) -> bool {
        if !self.is_auth_required(auth) {
            return true;
        }
        let bearer = headers.get(AUTHORIZATION).and_then(|v| v.to_str().ok());
        if auth.is_token_required() && auth.verify_bearer_header(bearer) {
            return true;
        }
        if let Some(sid) = extract_session_cookie(headers) {
            if self.validate_session(&sid) {
                return true;
            }
        }
        false
    }
}

#[derive(Clone)]
pub(crate) struct AuthRouterState {
    pub app: Arc<AppState>,
    pub web_auth: Arc<WebAuthManager>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct WebAuthStatusResponse {
    pub auth_required: bool,
    pub authenticated: bool,
    pub node_id: String,
    pub node_name: String,
    pub display_name: String,
    pub has_avatar: bool,
    pub avatar_url: Option<String>,
    pub web_mode: bool,
    pub has_custom_password: bool,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct UnlockRequest {
    passphrase: String,
    #[serde(default)]
    remember: bool,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
struct UnlockSuccessResponse {
    authenticated: bool,
    node_id: String,
    node_name: String,
    remember: bool,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
struct UnlockErrorResponse {
    error: ApiError,
    #[serde(skip_serializing_if = "Option::is_none")]
    retry_after_seconds: Option<u64>,
}

#[derive(Debug, Deserialize, Default)]
struct LogoutQuery {
    #[serde(default)]
    all: bool,
}

#[derive(Debug, Serialize)]
struct LogoutResponse {
    ok: bool,
}

pub(crate) fn auth_routes(state: AuthRouterState) -> Router {
    Router::new()
        .route("/auth/status", get(auth_status_handler))
        .route("/auth/unlock", post(auth_unlock_handler))
        .route("/auth/logout", post(auth_logout_handler))
        .route("/auth/lock-avatar", get(auth_lock_avatar_handler))
        .with_state(state)
}

async fn auth_status_handler(
    State(st): State<AuthRouterState>,
    headers: HeaderMap,
) -> Response {
    let authenticated = st
        .web_auth
        .is_request_authenticated(&st.app.auth, &headers);
    let (display_name, has_avatar, avatar_url) = if st.web_auth.hide_lock_profile() {
        ("Mio".to_string(), false, None)
    } else {
        let profile = st.app.kernel.user_profile().get();
        let name = if profile.name.trim().is_empty() {
            "Mio".to_string()
        } else {
            profile.name.trim().to_string()
        };
        let has_av = profile.has_avatar && st.app.kernel.user_profile().has_valid_avatar();
        let av_url = if has_av {
            Some(format!(
                "/api/v1/auth/lock-avatar?v={}",
                if profile.avatar_version.is_empty() {
                    "1"
                } else {
                    profile.avatar_version.as_str()
                }
            ))
        } else {
            None
        };
        (name, has_av, av_url)
    };

    let mut resp = Json(WebAuthStatusResponse {
        auth_required: st.web_auth.is_auth_required(&st.app.auth),
        authenticated,
        node_id: st.app.node_id.clone(),
        node_name: st.app.node_name.clone(),
        display_name,
        has_avatar,
        avatar_url,
        web_mode: st.web_auth.is_web_ui_enabled(),
        has_custom_password: st.web_auth.web_password.is_some(),
    })
    .into_response();
    resp.headers_mut()
        .insert(CACHE_CONTROL, HeaderValue::from_static("no-store"));
    attach_protocol_header(&mut resp);
    resp
}

async fn auth_lock_avatar_handler(State(st): State<AuthRouterState>) -> Response {
    if st.web_auth.hide_lock_profile() {
        return not_found("Lock profile avatar is hidden");
    }
    let store = st.app.kernel.user_profile().clone();
    match tokio::task::spawn_blocking(move || store.read_avatar_bytes()).await {
        Ok(Some(bytes)) => {
            let (mime, force_attachment) =
                crate::routes::files::detect_safe_image_headers(&bytes);
            let mut builder = axum::response::Response::builder()
                .status(StatusCode::OK)
                .header(CONTENT_TYPE, mime)
                .header(X_CONTENT_TYPE_OPTIONS, "nosniff")
                .header(
                    CONTENT_SECURITY_POLICY,
                    crate::routes::files::FILE_RAW_CSP_HEADER,
                )
                .header(CACHE_CONTROL, "no-cache");
            if force_attachment {
                builder = builder.header(CONTENT_DISPOSITION, "attachment");
            }
            let mut resp = builder
                .body(axum::body::Body::from(bytes))
                .map(IntoResponse::into_response)
                .unwrap_or_else(|e| internal_error(e.to_string()));
            attach_protocol_header(&mut resp);
            resp
        }
        Ok(None) => not_found("User avatar not set"),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn auth_unlock_handler(
    State(st): State<AuthRouterState>,
    headers: HeaderMap,
    extensions: axum::http::Extensions,
    Json(body): Json<UnlockRequest>,
) -> Response {
    let peer_ip = extensions
        .get::<axum::extract::ConnectInfo<std::net::SocketAddr>>()
        .map(|ci| ci.0.ip().to_string());
    let client_key = resolve_rate_limit_key(&headers, peer_ip.as_deref());
    if let Err(retry_secs) = st.web_auth.check_rate_limit(&client_key) {
        let mut resp = (
            StatusCode::TOO_MANY_REQUESTS,
            Json(UnlockErrorResponse {
                error: ApiError::new(
                    "RATE_LIMITED",
                    format!("尝试次数过多，请 {retry_secs} 秒后再试"),
                ),
                retry_after_seconds: Some(retry_secs),
            }),
        )
            .into_response();
        attach_protocol_header(&mut resp);
        return resp;
    }

    if !st
        .web_auth
        .verify_passphrase(&st.app.auth, &body.passphrase)
    {
        let retry_secs = st.web_auth.record_failure(&client_key);
        let (status, code, msg) = match retry_secs {
            Some(secs) => (
                StatusCode::TOO_MANY_REQUESTS,
                "RATE_LIMITED",
                format!("口令连续错误，请 {secs} 秒后再试"),
            ),
            None => (
                StatusCode::UNAUTHORIZED,
                error_codes::UNAUTHORIZED,
                "口令不正确，请重试".to_string(),
            ),
        };
        let mut resp = (
            status,
            Json(UnlockErrorResponse {
                error: ApiError::new(code, msg),
                retry_after_seconds: retry_secs,
            }),
        )
            .into_response();
        attach_protocol_header(&mut resp);
        return resp;
    }

    st.web_auth.clear_failures(&client_key);
    let (session_id, max_age) = st
        .web_auth
        .create_session_for_client(&client_key, body.remember);
    let secure = is_secure_request(&headers);
    let cookie_val = build_set_cookie(&session_id, max_age, secure);

    let mut resp = Json(UnlockSuccessResponse {
        authenticated: true,
        node_id: st.app.node_id.clone(),
        node_name: st.app.node_name.clone(),
        remember: body.remember,
    })
    .into_response();
    if let Ok(val) = HeaderValue::from_str(&cookie_val) {
        resp.headers_mut().append(SET_COOKIE, val);
    }
    resp.headers_mut()
        .insert(CACHE_CONTROL, HeaderValue::from_static("no-store"));
    attach_protocol_header(&mut resp);
    resp
}

async fn auth_logout_handler(
    State(st): State<AuthRouterState>,
    headers: HeaderMap,
    Query(query): Query<LogoutQuery>,
) -> Response {
    if query.all {
        if !st.web_auth.is_request_authenticated(&st.app.auth, &headers) {
            let mut resp = (
                StatusCode::UNAUTHORIZED,
                Json(ApiError::new(
                    error_codes::UNAUTHORIZED,
                    "Authentication required to revoke all sessions",
                )),
            )
                .into_response();
            attach_protocol_header(&mut resp);
            return resp;
        }
        st.web_auth.revoke_all_sessions();
    } else if let Some(sid) = extract_session_cookie(&headers) {
        st.web_auth.revoke_session(&sid);
    }
    let secure = is_secure_request(&headers);
    let clear_val = build_clear_cookie(secure);
    let mut resp = Json(LogoutResponse { ok: true }).into_response();
    if let Ok(val) = HeaderValue::from_str(&clear_val) {
        resp.headers_mut().append(SET_COOKIE, val);
    }
    resp.headers_mut()
        .insert(CACHE_CONTROL, HeaderValue::from_static("no-store"));
    attach_protocol_header(&mut resp);
    resp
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
    std::env::var("MIO_TRUST_PROXY")
        .map(|v| matches!(v.trim(), "1" | "true" | "TRUE" | "yes"))
        .unwrap_or(false)
}

pub fn is_secure_request(headers: &HeaderMap) -> bool {
    is_secure_request_with_trust(headers, is_trust_proxy_enabled())
}

pub fn is_secure_request_with_trust(headers: &HeaderMap, trust_proxy: bool) -> bool {
    if !trust_proxy {
        return false;
    }
    // 与 `resolve_rate_limit_key_with_trust` 一致：逆序取最后一个头中最右侧（最靠近本机受信任反代）的非空跳
    for proto in headers.get_all("x-forwarded-proto").iter().rev() {
        if let Ok(raw) = proto.to_str() {
            if let Some(rightmost) = raw.rsplit(',').map(str::trim).find(|s| !s.is_empty()) {
                return rightmost.eq_ignore_ascii_case("https");
            }
        }
    }
    for fwd in headers.get_all("forwarded").iter().rev() {
        if let Ok(raw) = fwd.to_str() {
            if let Some(rightmost_hop) = raw.rsplit(',').map(str::trim).find(|s| !s.is_empty()) {
                for directive in rightmost_hop.split(';') {
                    if let Some((k, v)) = directive.trim().split_once('=') {
                        if k.trim().eq_ignore_ascii_case("proto") {
                            let val = v.trim().trim_matches('"');
                            return val.eq_ignore_ascii_case("https");
                        }
                    }
                }
                return false;
            }
        }
    }
    false
}

pub fn build_set_cookie(session_id: &str, max_age_secs: Option<u64>, secure: bool) -> String {
    let mut parts = vec![
        format!("{SESSION_COOKIE_NAME}={session_id}"),
        "Path=/".to_string(),
        "HttpOnly".to_string(),
        "SameSite=Lax".to_string(),
    ];
    if let Some(secs) = max_age_secs {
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
        "Path=/".to_string(),
        "HttpOnly".to_string(),
        "SameSite=Lax".to_string(),
        "Max-Age=0".to_string(),
    ];
    if secure {
        parts.push("Secure".to_string());
    }
    parts.join("; ")
}

fn resolve_rate_limit_key(headers: &HeaderMap, peer_ip: Option<&str>) -> String {
    resolve_rate_limit_key_with_trust(headers, peer_ip, is_trust_proxy_enabled())
}

/// 反向代理限流键解析：当开启 `trust_proxy` 时，优先逆序遍历全部 `X-Forwarded-For` 头并取最右侧（最靠近本机反代追加）的非空跳；
/// 仅当不存在有效 `X-Forwarded-For` 项时回落到最后一个非空 `X-Real-IP` 头；其余情况回退底层 TCP `peer_ip`。
pub(crate) fn resolve_rate_limit_key_with_trust(
    headers: &HeaderMap,
    peer_ip: Option<&str>,
    trust_proxy: bool,
) -> String {
    if trust_proxy {
        for xff in headers.get_all("x-forwarded-for").iter().rev() {
            if let Ok(raw) = xff.to_str() {
                if let Some(rightmost) = raw.rsplit(',').map(str::trim).find(|s| !s.is_empty()) {
                    return rightmost.to_string();
                }
            }
        }
        if let Some(real_ip) = headers
            .get_all("x-real-ip")
            .iter()
            .rev()
            .filter_map(|v| v.to_str().ok())
            .map(str::trim)
            .find(|s| !s.is_empty())
        {
            return real_ip.to_string();
        }
    }
    peer_ip.unwrap_or("local").to_string()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cookie_flags_respect_lan_http_and_https_proxy() {
        let http_cookie = build_set_cookie("abc", Some(3600), false);
        assert!(http_cookie.contains("mio_session=abc"));
        assert!(http_cookie.contains("HttpOnly"));
        assert!(http_cookie.contains("SameSite=Lax"));
        assert!(http_cookie.contains("Max-Age=3600"));
        assert!(!http_cookie.contains("Secure"));

        let https_cookie = build_set_cookie("abc", None, true);
        assert!(https_cookie.contains("Secure"));
        assert!(!https_cookie.contains("Max-Age="));
    }

    #[test]
    fn passphrase_accepts_web_password_or_bearer_token() {
        let auth = ServerAuth::new("server-token-xyz");
        let mgr = WebAuthManager::from_config(&WebRuntimeConfig {
            web_dir: None,
            web_password: Some("my-pin-888".to_string()),
            hide_lock_profile: false,
        });
        assert!(mgr.verify_passphrase(&auth, "my-pin-888"));
        assert!(mgr.verify_passphrase(&auth, "server-token-xyz"));
        assert!(!mgr.verify_passphrase(&auth, "wrong"));
    }

    #[test]
    fn session_lifecycle_and_rate_limiter_work() {
        let mgr = WebAuthManager::from_config(&WebRuntimeConfig::default());
        let (sid, max_age) = mgr.create_session(true);
        assert_eq!(max_age, Some(REMEMBER_SESSION_TTL_SECS));
        assert!(mgr.validate_session(&sid));
        mgr.revoke_session(&sid);
        assert!(!mgr.validate_session(&sid));

        for _ in 0..4 {
            assert!(mgr.record_failure("10.0.0.9").is_none());
        }
        let locked = mgr.record_failure("10.0.0.9");
        assert_eq!(locked, Some(BASE_LOCKOUT_SECS));
        assert!(mgr.check_rate_limit("10.0.0.9").is_err());
        mgr.clear_failures("10.0.0.9");
        assert!(mgr.check_rate_limit("10.0.0.9").is_ok());
    }

    #[test]
    fn rate_limiter_eviction_at_capacity_preserves_active_lockouts() {
        let mgr = WebAuthManager::from_config(&WebRuntimeConfig::default());
        // 先将攻击源锁定
        for _ in 0..MAX_FAILED_ATTEMPTS {
            mgr.record_failure("203.0.113.50");
        }
        assert!(mgr.check_rate_limit("203.0.113.50").is_err());

        // 灌入 1200 个不同 IP 触发容量淘汰（绝不能 clear() 洗白已锁定攻击源）
        for i in 0..1200 {
            mgr.record_failure(&format!("198.51.100.{i}"));
        }
        assert!(
            mgr.check_rate_limit("203.0.113.50").is_err(),
            "active lockout must survive high-cardinality flood"
        );
    }

    #[test]
    fn rate_limit_key_uses_real_ip_or_rightmost_xff_and_blocks_spoofed_leftmost_bypass() {
        let mut headers = HeaderMap::new();
        headers.insert(
            "x-forwarded-for",
            HeaderValue::from_static("spoofed-1.2.3.4, 203.0.113.5"),
        );
        // 负例：受信任代理下不能使用最左侧可伪造跳
        assert_eq!(
            resolve_rate_limit_key_with_trust(&headers, Some("127.0.0.1"), true),
            "203.0.113.5"
        );
        // 未开启 trust_proxy 时必须忽略代理头，回退 peer_ip
        assert_eq!(
            resolve_rate_limit_key_with_trust(&headers, Some("10.1.2.3"), false),
            "10.1.2.3"
        );

        // 轮换最左侧伪造 IP 连续失败，必须命中真实右端 IP 锁定
        let mgr = WebAuthManager::from_config(&WebRuntimeConfig::default());
        for i in 0..MAX_FAILED_ATTEMPTS {
            let mut h = HeaderMap::new();
            h.insert(
                "x-forwarded-for",
                HeaderValue::from_str(&format!("spoof-{i}, 203.0.113.5")).unwrap(),
            );
            let key = resolve_rate_limit_key_with_trust(&h, Some("127.0.0.1"), true);
            assert_eq!(key, "203.0.113.5");
            mgr.record_failure(&key);
        }
        assert!(mgr.check_rate_limit("203.0.113.5").is_err());

        // 反例 A：多个独立 X-Forwarded-For 头（先客户端伪造头、后反代追加头）必须取最后一个头的最右端 IP
        let mut multi_xff = HeaderMap::new();
        multi_xff.append("x-forwarded-for", HeaderValue::from_static("198.51.100.1"));
        multi_xff.append("x-forwarded-for", HeaderValue::from_static("203.0.113.9"));
        assert_eq!(
            resolve_rate_limit_key_with_trust(&multi_xff, Some("127.0.0.1"), true),
            "203.0.113.9"
        );

        // 反例 B：客户端伪造 X-Real-IP + 反代追加 X-Forwarded-For 时，必须优先 X-Forwarded-For 最右端而非伪造 X-Real-IP
        let mut spoofed_real_ip = HeaderMap::new();
        spoofed_real_ip.insert("x-real-ip", HeaderValue::from_static("10.0.0.99"));
        spoofed_real_ip.insert(
            "x-forwarded-for",
            HeaderValue::from_static("198.51.100.1, 203.0.113.9"),
        );
        assert_eq!(
            resolve_rate_limit_key_with_trust(&spoofed_real_ip, Some("127.0.0.1"), true),
            "203.0.113.9"
        );

        // 正例：仅存在 X-Real-IP（无 X-Forwarded-For）时回落到最后一个 X-Real-IP
        let mut only_real_ip = HeaderMap::new();
        only_real_ip.append("x-real-ip", HeaderValue::from_static("198.51.100.1"));
        only_real_ip.append("x-real-ip", HeaderValue::from_static("198.51.100.77"));
        assert_eq!(
            resolve_rate_limit_key_with_trust(&only_real_ip, Some("127.0.0.1"), true),
            "198.51.100.77"
        );
    }

    #[test]
    fn secure_request_uses_rightmost_proxy_hop_and_per_ip_cap_prevents_session_eviction() {
        // 1. 反例：客户端伪造左侧 https，受信任反代在最右端追加 http -> 必须判为非安全
        let mut spoofed_xfp = HeaderMap::new();
        spoofed_xfp.insert("x-forwarded-proto", HeaderValue::from_static("https, http"));
        assert!(!is_secure_request_with_trust(&spoofed_xfp, true));

        let mut multi_xfp = HeaderMap::new();
        multi_xfp.append("x-forwarded-proto", HeaderValue::from_static("https"));
        multi_xfp.append("x-forwarded-proto", HeaderValue::from_static("http"));
        assert!(!is_secure_request_with_trust(&multi_xfp, true));

        let mut spoofed_fwd = HeaderMap::new();
        spoofed_fwd.insert(
            "forwarded",
            HeaderValue::from_static("for=1.2.3.4;proto=https, for=5.6.7.8;proto=http"),
        );
        assert!(!is_secure_request_with_trust(&spoofed_fwd, true));

        // 正例：最右端受信任跳为 https
        let mut ok_xfp = HeaderMap::new();
        ok_xfp.insert("x-forwarded-proto", HeaderValue::from_static("http, https"));
        assert!(is_secure_request_with_trust(&ok_xfp, true));
        assert!(!is_secure_request_with_trust(&ok_xfp, false));

        let mut ok_fwd = HeaderMap::new();
        ok_fwd.insert(
            "forwarded",
            HeaderValue::from_static("for=1.2.3.4;proto=http, for=5.6.7.8;proto=\"https\""),
        );
        assert!(is_secure_request_with_trust(&ok_fwd, true));

        // 2. 单一客户端疯狂创建 300 个会话不得逐出其他合法 IP 的会话，且自身最多保有 MAX_SESSIONS_PER_CLIENT
        let mgr = WebAuthManager::from_config(&WebRuntimeConfig::default());
        let (victim_sid, _) = mgr.create_session_for_client("198.51.100.10", true);
        let mut flood_sids = Vec::new();
        for _ in 0..300 {
            let (sid, _) = mgr.create_session_for_client("203.0.113.99", false);
            flood_sids.push(sid);
        }
        assert!(
            mgr.validate_session(&victim_sid),
            "single-IP session flood must never evict another client's session"
        );
        let active_flood = flood_sids
            .iter()
            .filter(|sid| mgr.validate_session(sid))
            .count();
        assert_eq!(active_flood, MAX_SESSIONS_PER_CLIENT);
    }
}
