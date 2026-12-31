//! 三层认证与安全中心 HTTP 路由（`/api/v1/auth/*`）：
//! - 公开：`/auth/status`、`/auth/lock-avatar`、`/auth/lock-wallpaper/{slot}`、`/auth/setup`、`/auth/login`、`/auth/admin-session`、`/auth/logout`；
//! - 管理员独占（`RequestPrincipal::AdminSession`，API Token 一律 403 `FORBIDDEN` + Cookie 写操作同源 CSRF 校验）：
//!   `/auth/password`、`/auth/sessions`、`/auth/sessions/{id}`、`/auth/tokens`、`/auth/tokens/{id}`。

use crate::auth::RequestPrincipal;
use crate::auth_store::AuthStoreError;
use crate::routes::node_background::deserialize_opt_bool;
use crate::web_auth::{
    build_clear_cookie, build_set_cookie, extract_session_cookie, is_direct_loopback_client,
    is_secure_request, resolve_rate_limit_key, verify_same_origin_csrf, AuthRouterState,
    EPHEMERAL_SESSION_TTL_SECS, REMEMBER_SESSION_TTL_SECS, SCOPED_ADMIN_SESSION_TTL_SECS,
};
use crate::{attach_protocol_header, internal_error, not_found};
use axum::extract::{Path as AxumPath, Query, State};
use axum::http::header::{CACHE_CONTROL, SET_COOKIE, USER_AGENT};
use axum::http::{HeaderMap, HeaderValue, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, post};
use axum::{Json, Router};
use mio_model::{
    error_codes, ApiError, AuthChangePasswordRequestDto, AuthLoginRequestDto, AuthLoginResponseDto,
    AuthSetupRequestDto, AuthStatusDto, CreateApiTokenRequestDto,
};
use serde::{Deserialize, Serialize};

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
struct AuthErrorResponse {
    error: ApiError,
    #[serde(skip_serializing_if = "Option::is_none")]
    retry_after_seconds: Option<u64>,
}

#[derive(Debug, Deserialize, Default)]
struct LogoutQuery {
    #[serde(default, deserialize_with = "deserialize_opt_bool")]
    all: bool,
}

#[derive(Debug, Serialize)]
pub(crate) struct OkResponse {
    pub(crate) ok: bool,
}

pub(crate) fn auth_routes(state: AuthRouterState) -> Router {
    Router::new()
        .route("/auth/status", get(auth_status_handler))
        .route("/auth/setup", post(auth_setup_handler))
        .route("/auth/login", post(auth_login_handler))
        .route("/auth/admin-session", post(auth_admin_session_handler))
        .route("/auth/logout", post(auth_logout_handler))
        .route("/auth/password", post(auth_change_password_handler))
        .route("/auth/sessions", get(auth_list_sessions_handler))
        .route("/auth/sessions/{id}", delete(auth_revoke_session_handler))
        .route(
            "/auth/tokens",
            get(auth_list_tokens_handler).post(auth_create_token_handler),
        )
        .route("/auth/tokens/{id}", delete(auth_revoke_token_handler))
        .merge(crate::auth_totp_routes::totp_routes())
        .with_state(state)
}

pub(crate) fn json_no_store<T: Serialize>(status: StatusCode, body: T) -> Response {
    let mut resp = (status, Json(body)).into_response();
    resp.headers_mut()
        .insert(CACHE_CONTROL, HeaderValue::from_static("no-store"));
    attach_protocol_header(&mut resp);
    resp
}

pub(crate) fn auth_error_response(
    status: StatusCode,
    code: &str,
    msg: impl Into<String>,
    retry_after: Option<u64>,
) -> Response {
    json_no_store(
        status,
        AuthErrorResponse {
            error: ApiError::new(code, msg),
            retry_after_seconds: retry_after,
        },
    )
}

pub(crate) fn map_store_error(err: AuthStoreError) -> Response {
    match err {
        AuthStoreError::BadRequest(m) => {
            auth_error_response(StatusCode::BAD_REQUEST, error_codes::BAD_REQUEST, m, None)
        }
        AuthStoreError::Unauthorized(m) => {
            auth_error_response(StatusCode::UNAUTHORIZED, error_codes::UNAUTHORIZED, m, None)
        }
        AuthStoreError::Forbidden(m) => {
            auth_error_response(StatusCode::FORBIDDEN, error_codes::FORBIDDEN, m, None)
        }
        AuthStoreError::Conflict(m) => {
            auth_error_response(StatusCode::CONFLICT, error_codes::CONFLICT, m, None)
        }
        AuthStoreError::Internal(m) => auth_error_response(
            StatusCode::INTERNAL_SERVER_ERROR,
            error_codes::INTERNAL_ERROR,
            m,
            None,
        ),
    }
}

pub(crate) fn peer_ip_from_extensions(extensions: &axum::http::Extensions) -> Option<String> {
    extensions
        .get::<axum::extract::ConnectInfo<std::net::SocketAddr>>()
        .map(|ci| ci.0.ip().to_string())
}

fn user_agent_from_headers(headers: &HeaderMap) -> String {
    headers
        .get(USER_AGENT)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("")
        .to_string()
}

/// 要求调用方必须为 `AdminSession`（严禁 API Token 越权修改安全设置；Cookie 写操作强制同源 CSRF 校验）。
pub(crate) async fn require_admin_session(
    st: &AuthRouterState,
    headers: &HeaderMap,
    is_mutation: bool,
) -> Result<(String, String), Response> {
    let Some(principal) = st
        .web_auth
        .resolve_principal_async(&st.app.auth, headers.clone())
        .await
    else {
        return Err(auth_error_response(
            StatusCode::UNAUTHORIZED,
            error_codes::UNAUTHORIZED,
            "请先使用管理员账号登录",
            None,
        ));
    };
    match principal {
        RequestPrincipal::AdminSession {
            session_id,
            username,
            via_cookie,
        } => {
            if is_mutation && via_cookie && !verify_same_origin_csrf(headers) {
                return Err(auth_error_response(
                    StatusCode::FORBIDDEN,
                    error_codes::FORBIDDEN,
                    "跨源安全请求被拦截（CSRF 校验失败）",
                    None,
                ));
            }
            Ok((session_id, username))
        }
        RequestPrincipal::ApiToken { .. } => Err(auth_error_response(
            StatusCode::FORBIDDEN,
            error_codes::FORBIDDEN,
            "API 设备令牌无权访问管理员安全设置，请使用管理员账号密码登录安全中心",
            None,
        )),
        RequestPrincipal::SidecarToken | RequestPrincipal::OpenLocal => Err(auth_error_response(
            StatusCode::FORBIDDEN,
            error_codes::FORBIDDEN,
            "当前运行模式未启用管理员会话，请在安全中心先完成账号初始化并登录",
            None,
        )),
    }
}

async fn auth_status_handler(
    State(st): State<AuthRouterState>,
    headers: HeaderMap,
    extensions: axum::http::Extensions,
) -> Response {
    let peer_ip = peer_ip_from_extensions(&extensions);
    let st_bg = st.clone();
    let dto = match tokio::task::spawn_blocking(move || {
        let principal = st_bg.web_auth.resolve_principal(&st_bg.app.auth, &headers);
        let authenticated = principal.is_some();
        let setup_required = st_bg.web_auth.setup_required();
        // 非直连回环（公网/反代）一律要求一次性引导码（Fail-Closed，绝不因缺码而放开注册）
        let requires_setup_code =
            setup_required && !is_direct_loopback_client(&headers, peer_ip.as_deref());
        let admin_summary = st_bg.web_auth.store().admin_summary();
        let mask_profile = st_bg.web_auth.hide_lock_profile()
            || (st_bg.web_auth.is_sidecar_mode() && !authenticated);

        let (display_name, has_avatar, avatar_url) = if mask_profile {
            ("Mio".to_string(), false, None)
        } else {
            let profile = st_bg.app.kernel.user_profile().get();
            let name = if profile.name.trim().is_empty() {
                "Mio".to_string()
            } else {
                profile.name.trim().to_string()
            };
            let has_av = profile.has_avatar && st_bg.app.kernel.user_profile().has_valid_avatar();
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

        let lock_wallpaper = if mask_profile {
            None
        } else {
            st_bg.app.kernel.node_background().lock_wallpaper_meta()
        };

        AuthStatusDto {
            auth_required: st_bg.web_auth.is_auth_required(&st_bg.app.auth),
            authenticated,
            setup_required,
            requires_setup_code,
            totp_enabled: admin_summary.as_ref().is_some_and(|a| a.totp_enabled),
            admin_username: if authenticated {
                admin_summary.map(|a| a.username)
            } else {
                None
            },
            principal_kind: principal.as_ref().map(|p| p.kind_str().to_string()),
            node_id: st_bg.app.node_id.clone(),
            node_name: st_bg.app.node_name.clone(),
            display_name,
            has_avatar,
            avatar_url,
            lock_wallpaper,
            web_mode: st_bg.web_auth.is_web_ui_enabled(),
        }
    })
    .await
    {
        Ok(dto) => dto,
        Err(e) => return internal_error(e.to_string()),
    };

    json_no_store(StatusCode::OK, dto)
}

async fn auth_setup_handler(
    State(st): State<AuthRouterState>,
    headers: HeaderMap,
    extensions: axum::http::Extensions,
    Json(body): Json<AuthSetupRequestDto>,
) -> Response {
    if st.web_auth.is_sidecar_mode() {
        return auth_error_response(
            StatusCode::FORBIDDEN,
            error_codes::FORBIDDEN,
            "Sidecar 本地托管模式无需初始化管理员账号",
            None,
        );
    }
    // 已完成初始化时在入口即短路 409，杜绝未认证请求反复消耗 Argon2id CPU/RAM
    if !st.web_auth.setup_required_async().await {
        return auth_error_response(
            StatusCode::CONFLICT,
            error_codes::CONFLICT,
            "管理员账号已初始化，请直接登录",
            None,
        );
    }
    let peer_ip = peer_ip_from_extensions(&extensions);
    let client_key = resolve_rate_limit_key(&headers, peer_ip.as_deref());
    if let Err(retry_secs) = st.web_auth.check_rate_limit(&client_key) {
        return auth_error_response(
            StatusCode::TOO_MANY_REQUESTS,
            error_codes::TOO_MANY_REQUESTS,
            format!("尝试次数过多，请 {retry_secs} 秒后再试"),
            Some(retry_secs),
        );
    }

    let require_code = !is_direct_loopback_client(&headers, peer_ip.as_deref());
    let store = st.web_auth.store().clone();
    let username = body.username.clone();
    let password = body.password.clone();
    let setup_code = body.setup_code.clone();

    let res = tokio::task::spawn_blocking(move || {
        store.setup_admin(&username, &password, &setup_code, require_code)
    })
    .await;

    let created_user = match res {
        Ok(Ok(u)) => u,
        Ok(Err(err)) => {
            if matches!(err, AuthStoreError::Forbidden(_)) {
                if let Some(secs) = st.web_auth.record_failure(&client_key) {
                    return auth_error_response(
                        StatusCode::TOO_MANY_REQUESTS,
                        error_codes::TOO_MANY_REQUESTS,
                        format!("引导码连续错误，请 {secs} 秒后再试"),
                        Some(secs),
                    );
                }
            }
            return map_store_error(err);
        }
        Err(e) => return internal_error(e.to_string()),
    };

    st.web_auth.clear_failures(&client_key);
    let ttl = if body.remember {
        REMEMBER_SESSION_TTL_SECS
    } else {
        EPHEMERAL_SESSION_TTL_SECS
    };
    let ua = user_agent_from_headers(&headers);
    let store = st.web_auth.store().clone();
    let ip_for_db = client_key.clone();
    let sess = tokio::task::spawn_blocking(move || store.create_session("", &ua, &ip_for_db, ttl))
        .await;
    let (_, raw_token, _) = match sess {
        Ok(Ok(s)) => s,
        Ok(Err(e)) => return map_store_error(e),
        Err(e) => return internal_error(e.to_string()),
    };

    let secure = is_secure_request(&headers);
    let max_age = if body.remember { Some(ttl) } else { None };
    let cookie_val = build_set_cookie(&raw_token, max_age, secure);
    let mut resp = json_no_store(
        StatusCode::OK,
        AuthLoginResponseDto {
            authenticated: true,
            requires_totp: false,
            challenge_token: None,
            admin_session_token: None,
            used_recovery_code: false,
            node_id: st.app.node_id.clone(),
            node_name: st.app.node_name.clone(),
            username: created_user,
            remember: body.remember,
        },
    );
    if let Ok(val) = HeaderValue::from_str(&cookie_val) {
        resp.headers_mut().append(SET_COOKIE, val);
    }
    resp
}

async fn auth_login_handler(
    State(st): State<AuthRouterState>,
    headers: HeaderMap,
    extensions: axum::http::Extensions,
    Json(body): Json<AuthLoginRequestDto>,
) -> Response {
    handle_password_login(&st, &headers, &extensions, body, false).await
}

/// 跨端原生客户端（Tauri 桌面壳 / Android App）安全中心专用管理员二次认证入口：
/// 校验管理员用户名 + Argon2id 密码后签发 15 分钟短期 `adminSessionToken`（仅放内存，严禁落盘）。
async fn auth_admin_session_handler(
    State(st): State<AuthRouterState>,
    headers: HeaderMap,
    extensions: axum::http::Extensions,
    Json(body): Json<AuthLoginRequestDto>,
) -> Response {
    handle_password_login(&st, &headers, &extensions, body, true).await
}

async fn handle_password_login(
    st: &AuthRouterState,
    headers: &HeaderMap,
    extensions: &axum::http::Extensions,
    body: AuthLoginRequestDto,
    scoped_native_admin: bool,
) -> Response {
    if st.web_auth.is_sidecar_mode() {
        return auth_error_response(
            StatusCode::FORBIDDEN,
            error_codes::FORBIDDEN,
            "Sidecar 本地托管模式不支持管理员密码登录",
            None,
        );
    }
    if st.web_auth.setup_required_async().await {
        return auth_error_response(
            StatusCode::CONFLICT,
            error_codes::CONFLICT,
            "尚未初始化管理员账号，请先完成首次设置",
            None,
        );
    }
    let peer_ip = peer_ip_from_extensions(extensions);
    let client_key = resolve_rate_limit_key(headers, peer_ip.as_deref());
    if let Err(retry_secs) = st.web_auth.check_rate_limit(&client_key) {
        return auth_error_response(
            StatusCode::TOO_MANY_REQUESTS,
            error_codes::TOO_MANY_REQUESTS,
            format!("尝试次数过多，请 {retry_secs} 秒后再试"),
            Some(retry_secs),
        );
    }

    let store = st.web_auth.store().clone();
    let username = body.username.clone();
    let password = body.password.clone();
    let verified = tokio::task::spawn_blocking(move || {
        store.verify_admin_credentials(&username, &password)
    })
    .await;

    let admin = match verified {
        Ok(Ok(a)) => a,
        Ok(Err(_)) => {
            if let Some(secs) = st.web_auth.record_failure(&client_key) {
                return auth_error_response(
                    StatusCode::TOO_MANY_REQUESTS,
                    error_codes::TOO_MANY_REQUESTS,
                    format!("账号或密码连续错误，请 {secs} 秒后再试"),
                    Some(secs),
                );
            }
            return auth_error_response(
                StatusCode::UNAUTHORIZED,
                error_codes::UNAUTHORIZED,
                "用户名或密码不正确（API 连接令牌不可用于网页登录）",
                None,
            );
        }
        Err(e) => return internal_error(e.to_string()),
    };

    let ua = user_agent_from_headers(headers);

    // 阶段三两步验证：若已启用 TOTP，此处绝不清空限流失败计数（防止攻击者反复用正确密码重置二步验证暴破计数），
    // 且不下发正式会话 Cookie / Admin Token，而是签发 5 分钟短命挑战令牌。
    if admin.totp_enabled {
        let store = st.web_auth.store().clone();
        let ip_for_chal = client_key.clone();
        let ua_for_chal = ua.clone();
        let remember_flag = !scoped_native_admin && body.remember;
        let chal = tokio::task::spawn_blocking(move || {
            store.create_totp_challenge(&ip_for_chal, &ua_for_chal, remember_flag, scoped_native_admin)
        })
        .await;
        let challenge_token = match chal {
            Ok(Ok(t)) => t,
            Ok(Err(e)) => return map_store_error(e),
            Err(e) => return internal_error(e.to_string()),
        };
        return json_no_store(
            StatusCode::OK,
            AuthLoginResponseDto {
                authenticated: false,
                requires_totp: true,
                challenge_token: Some(challenge_token),
                admin_session_token: None,
                used_recovery_code: false,
                node_id: st.app.node_id.clone(),
                node_name: st.app.node_name.clone(),
                username: admin.username,
                remember: remember_flag,
            },
        );
    }

    st.web_auth.clear_failures(&client_key);

    let ttl = if scoped_native_admin {
        SCOPED_ADMIN_SESSION_TTL_SECS
    } else if body.remember {
        REMEMBER_SESSION_TTL_SECS
    } else {
        EPHEMERAL_SESSION_TTL_SECS
    };
    let label = if scoped_native_admin {
        "安全中心短期会话"
    } else {
        ""
    };
    let store = st.web_auth.store().clone();
    let ip_for_db = client_key.clone();
    let sess =
        tokio::task::spawn_blocking(move || store.create_session(label, &ua, &ip_for_db, ttl))
            .await;
    let (_, raw_token, _) = match sess {
        Ok(Ok(s)) => s,
        Ok(Err(e)) => return map_store_error(e),
        Err(e) => return internal_error(e.to_string()),
    };

    let mut resp = json_no_store(
        StatusCode::OK,
        AuthLoginResponseDto {
            authenticated: true,
            requires_totp: false,
            challenge_token: None,
            admin_session_token: if scoped_native_admin {
                Some(raw_token.clone())
            } else {
                None
            },
            used_recovery_code: false,
            node_id: st.app.node_id.clone(),
            node_name: st.app.node_name.clone(),
            username: admin.username,
            remember: !scoped_native_admin && body.remember,
        },
    );
    if !scoped_native_admin {
        let secure = is_secure_request(headers);
        let max_age = if body.remember { Some(ttl) } else { None };
        let cookie_val = build_set_cookie(&raw_token, max_age, secure);
        if let Ok(val) = HeaderValue::from_str(&cookie_val) {
            resp.headers_mut().append(SET_COOKIE, val);
        }
    }
    resp
}

async fn auth_logout_handler(
    State(st): State<AuthRouterState>,
    headers: HeaderMap,
    Query(query): Query<LogoutQuery>,
) -> Response {
    let admin_hdr = headers
        .get(crate::web_auth::ADMIN_SESSION_HEADER)
        .and_then(|v| v.to_str().ok())
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string);
    let cookie_sid = extract_session_cookie(&headers);

    if query.all {
        if let Err(resp) = require_admin_session(&st, &headers, true).await {
            return resp;
        }
        let store = st.web_auth.store().clone();
        match tokio::task::spawn_blocking(move || store.revoke_all_sessions(None)).await {
            Ok(Ok(())) => {}
            Ok(Err(e)) => return map_store_error(e),
            Err(e) => return internal_error(e.to_string()),
        }
    } else {
        // 携带 Cookie 或缺少 X-Mio-Admin-Session 头时一律强制校验同源 CSRF，防跨站强制登出或假头绕过
        if (cookie_sid.is_some() || admin_hdr.is_none()) && !verify_same_origin_csrf(&headers) {
            return auth_error_response(
                StatusCode::FORBIDDEN,
                error_codes::FORBIDDEN,
                "跨源登出请求被拦截",
                None,
            );
        }
        if cookie_sid.is_some() || admin_hdr.is_some() {
            let store = st.web_auth.store().clone();
            let revoke_res = tokio::task::spawn_blocking(move || {
                if let Some(sid) = cookie_sid {
                    store.revoke_session_by_token(&sid)?;
                }
                if let Some(admin_tok) = admin_hdr {
                    store.revoke_session_by_token(&admin_tok)?;
                }
                Ok::<(), AuthStoreError>(())
            })
            .await;
            match revoke_res {
                Ok(Ok(())) => {}
                Ok(Err(e)) => return map_store_error(e),
                Err(e) => return internal_error(e.to_string()),
            }
        }
    }
    let secure = is_secure_request(&headers);
    let clear_val = build_clear_cookie(secure);
    let mut resp = json_no_store(StatusCode::OK, OkResponse { ok: true });
    if let Ok(val) = HeaderValue::from_str(&clear_val) {
        resp.headers_mut().append(SET_COOKIE, val);
    }
    resp
}

async fn auth_change_password_handler(
    State(st): State<AuthRouterState>,
    headers: HeaderMap,
    extensions: axum::http::Extensions,
    Json(body): Json<AuthChangePasswordRequestDto>,
) -> Response {
    let (session_id, _) = match require_admin_session(&st, &headers, true).await {
        Ok(v) => v,
        Err(resp) => return resp,
    };
    let peer_ip = peer_ip_from_extensions(&extensions);
    let rate_key = format!("sens:{}", resolve_rate_limit_key(&headers, peer_ip.as_deref()));
    if let Err(retry_secs) = st.web_auth.check_rate_limit(&rate_key) {
        return auth_error_response(
            StatusCode::TOO_MANY_REQUESTS,
            error_codes::TOO_MANY_REQUESTS,
            format!("密码校验尝试过于频繁，请 {retry_secs} 秒后再试"),
            Some(retry_secs),
        );
    }
    let store = st.web_auth.store().clone();
    let res = tokio::task::spawn_blocking(move || {
        store.change_password(
            &body.current_password,
            &body.new_password,
            Some(&session_id),
            body.revoke_other_sessions,
        )
    })
    .await;
    match res {
        Ok(Ok(())) => {
            st.web_auth.clear_failures(&rate_key);
            json_no_store(StatusCode::OK, OkResponse { ok: true })
        }
        Ok(Err(e)) => {
            if matches!(e, AuthStoreError::Unauthorized(_)) {
                if let Some(secs) = st.web_auth.record_failure(&rate_key) {
                    return auth_error_response(
                        StatusCode::TOO_MANY_REQUESTS,
                        error_codes::TOO_MANY_REQUESTS,
                        format!("密码校验连续失败，请 {secs} 秒后再试"),
                        Some(secs),
                    );
                }
            }
            map_store_error(e)
        }
        Err(e) => internal_error(e.to_string()),
    }
}

async fn auth_list_sessions_handler(
    State(st): State<AuthRouterState>,
    headers: HeaderMap,
) -> Response {
    let (session_id, _) = match require_admin_session(&st, &headers, false).await {
        Ok(v) => v,
        Err(resp) => return resp,
    };
    let store = st.web_auth.store().clone();
    match tokio::task::spawn_blocking(move || store.list_sessions(Some(&session_id))).await {
        Ok(items) => json_no_store(StatusCode::OK, items),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn auth_revoke_session_handler(
    State(st): State<AuthRouterState>,
    headers: HeaderMap,
    AxumPath(id): AxumPath<String>,
) -> Response {
    if let Err(resp) = require_admin_session(&st, &headers, true).await {
        return resp;
    }
    let store = st.web_auth.store().clone();
    match tokio::task::spawn_blocking(move || store.revoke_session_by_id(&id)).await {
        Ok(Ok(true)) => json_no_store(StatusCode::OK, OkResponse { ok: true }),
        Ok(Ok(false)) => not_found("会话不存在或已失效"),
        Ok(Err(e)) => map_store_error(e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn auth_list_tokens_handler(
    State(st): State<AuthRouterState>,
    headers: HeaderMap,
) -> Response {
    if let Err(resp) = require_admin_session(&st, &headers, false).await {
        return resp;
    }
    let store = st.web_auth.store().clone();
    match tokio::task::spawn_blocking(move || store.list_api_tokens()).await {
        Ok(items) => json_no_store(StatusCode::OK, items),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn auth_create_token_handler(
    State(st): State<AuthRouterState>,
    headers: HeaderMap,
    extensions: axum::http::Extensions,
    Json(body): Json<CreateApiTokenRequestDto>,
) -> Response {
    if let Err(resp) = require_admin_session(&st, &headers, true).await {
        return resp;
    }
    let peer_ip = peer_ip_from_extensions(&extensions);
    let rate_key = format!("sens:{}", resolve_rate_limit_key(&headers, peer_ip.as_deref()));
    if let Err(retry_secs) = st.web_auth.check_rate_limit(&rate_key) {
        return auth_error_response(
            StatusCode::TOO_MANY_REQUESTS,
            error_codes::TOO_MANY_REQUESTS,
            format!("密码校验尝试过于频繁，请 {retry_secs} 秒后再试"),
            Some(retry_secs),
        );
    }
    let store = st.web_auth.store().clone();
    let res = tokio::task::spawn_blocking(move || {
        if !store.verify_current_password(&body.current_password)? {
            return Err(AuthStoreError::Unauthorized(
                "当前管理员密码不正确，拒绝签发新设备令牌".to_string(),
            ));
        }
        store.create_api_token(&body.name, body.expires_in_days)
    })
    .await;
    match res {
        Ok(Ok(created)) => {
            st.web_auth.clear_failures(&rate_key);
            json_no_store(StatusCode::CREATED, created)
        }
        Ok(Err(e)) => {
            if matches!(e, AuthStoreError::Unauthorized(_)) {
                if let Some(secs) = st.web_auth.record_failure(&rate_key) {
                    return auth_error_response(
                        StatusCode::TOO_MANY_REQUESTS,
                        error_codes::TOO_MANY_REQUESTS,
                        format!("密码校验连续失败，请 {secs} 秒后再试"),
                        Some(secs),
                    );
                }
            }
            map_store_error(e)
        }
        Err(e) => internal_error(e.to_string()),
    }
}

async fn auth_revoke_token_handler(
    State(st): State<AuthRouterState>,
    headers: HeaderMap,
    AxumPath(id): AxumPath<String>,
) -> Response {
    if let Err(resp) = require_admin_session(&st, &headers, true).await {
        return resp;
    }
    let store = st.web_auth.store().clone();
    match tokio::task::spawn_blocking(move || store.revoke_api_token(&id)).await {
        Ok(Ok(true)) => json_no_store(StatusCode::OK, OkResponse { ok: true }),
        Ok(Ok(false)) => not_found("令牌不存在或已吊销"),
        Ok(Err(e)) => map_store_error(e),
        Err(e) => internal_error(e.to_string()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn logout_query_accepts_numeric_and_boolean_all_flags() {
        let q1 = Query::<LogoutQuery>::try_from_uri(&"/auth/logout?all=1".parse().unwrap())
            .unwrap()
            .0;
        assert!(q1.all);
        let q2 = Query::<LogoutQuery>::try_from_uri(&"/auth/logout?all=true".parse().unwrap())
            .unwrap()
            .0;
        assert!(q2.all);
        let q3 = Query::<LogoutQuery>::try_from_uri(&"/auth/logout?all=0".parse().unwrap())
            .unwrap()
            .0;
        assert!(!q3.all);
        let q4 = Query::<LogoutQuery>::try_from_uri(&"/auth/logout".parse().unwrap())
            .unwrap()
            .0;
        assert!(!q4.all);
    }
}
