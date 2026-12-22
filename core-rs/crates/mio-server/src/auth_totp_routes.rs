//! 阶段三 TOTP 二步验证、恢复码与锁屏公开资产 HTTP 路由（`/api/v1/auth/login/totp`、`/api/v1/auth/totp/*`、`/api/v1/auth/lock-*`）。

use crate::auth_routes::{
    auth_error_response, json_no_store, map_store_error, peer_ip_from_extensions,
    require_admin_session, OkResponse,
};
use crate::auth_store::AuthStoreError;
use crate::routes::node_background::build_wallpaper_image_response;
use crate::web_auth::{
    build_set_cookie, is_secure_request, resolve_rate_limit_key, AuthRouterState,
    EPHEMERAL_SESSION_TTL_SECS, REMEMBER_SESSION_TTL_SECS, SCOPED_ADMIN_SESSION_TTL_SECS,
};
use crate::{attach_protocol_header, bad_request, internal_error, not_found};
use axum::extract::{Path as AxumPath, State};
use axum::http::header::{
    CACHE_CONTROL, CONTENT_DISPOSITION, CONTENT_SECURITY_POLICY, CONTENT_TYPE, SET_COOKIE,
    X_CONTENT_TYPE_OPTIONS,
};
use axum::http::{HeaderMap, HeaderValue, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use mio_model::{
    error_codes, AuthLoginResponseDto, AuthTotpDisableRequestDto, AuthTotpEnableRequestDto,
    AuthTotpSetupRequestDto, AuthTotpVerifyLoginDto,
};

pub(crate) fn totp_routes() -> Router<AuthRouterState> {
    Router::new()
        .route("/auth/login/totp", post(auth_login_totp_handler))
        .route("/auth/totp/status", get(auth_totp_status_handler))
        .route("/auth/totp/setup", post(auth_totp_setup_handler))
        .route("/auth/totp/enable", post(auth_totp_enable_handler))
        .route("/auth/totp/disable", post(auth_totp_disable_handler))
        .route(
            "/auth/totp/recovery-codes/regenerate",
            post(auth_totp_regenerate_recovery_handler),
        )
        .route("/auth/lock-avatar", get(auth_lock_avatar_handler))
        .route(
            "/auth/lock-wallpaper/{slot}",
            get(auth_lock_wallpaper_handler),
        )
}

fn check_sensitive_rate(
    st: &AuthRouterState,
    headers: &HeaderMap,
    extensions: &axum::http::Extensions,
    bucket: &str,
) -> Result<String, Response> {
    let peer_ip = peer_ip_from_extensions(extensions);
    let key = format!("{bucket}:{}", resolve_rate_limit_key(headers, peer_ip.as_deref()));
    if let Err(retry_secs) = st.web_auth.check_rate_limit(&key) {
        return Err(auth_error_response(
            StatusCode::TOO_MANY_REQUESTS,
            error_codes::TOO_MANY_REQUESTS,
            format!("尝试次数过多，请 {retry_secs} 秒后再试"),
            Some(retry_secs),
        ));
    }
    Ok(key)
}

fn handle_sensitive_err(st: &AuthRouterState, rate_key: &str, err: AuthStoreError) -> Response {
    if matches!(err, AuthStoreError::Unauthorized(_)) {
        if let Some(secs) = st.web_auth.record_failure(rate_key) {
            return auth_error_response(
                StatusCode::TOO_MANY_REQUESTS,
                error_codes::TOO_MANY_REQUESTS,
                format!("连续验证失败，请 {secs} 秒后再试"),
                Some(secs),
            );
        }
    }
    map_store_error(err)
}

async fn auth_login_totp_handler(
    State(st): State<AuthRouterState>,
    headers: HeaderMap,
    extensions: axum::http::Extensions,
    Json(body): Json<AuthTotpVerifyLoginDto>,
) -> Response {
    if st.web_auth.is_sidecar_mode() {
        return auth_error_response(
            StatusCode::FORBIDDEN,
            error_codes::FORBIDDEN,
            "Sidecar 本地托管模式不支持二步验证登录",
            None,
        );
    }
    let peer_ip = peer_ip_from_extensions(&extensions);
    let base_key = resolve_rate_limit_key(&headers, peer_ip.as_deref());
    // 独立 TOTP 限流桶：防止攻击者用正确密码反复触发第一步登录清空二步验证失败计数
    let totp_key = format!("totp:{base_key}");
    if let Err(retry_secs) = st.web_auth.check_rate_limit(&totp_key) {
        return auth_error_response(
            StatusCode::TOO_MANY_REQUESTS,
            error_codes::TOO_MANY_REQUESTS,
            format!("二步验证尝试过多，请 {retry_secs} 秒后再试"),
            Some(retry_secs),
        );
    }

    let store = st.web_auth.store().clone();
    let challenge = body.challenge_token.clone();
    let code = body.code.clone();
    let res =
        tokio::task::spawn_blocking(move || store.consume_totp_challenge(&challenge, &code)).await;

    let completed = match res {
        Ok(Ok(c)) => c,
        Ok(Err(err)) => return handle_sensitive_err(&st, &totp_key, err),
        Err(e) => return internal_error(e.to_string()),
    };

    st.web_auth.clear_failures(&totp_key);
    st.web_auth.clear_failures(&base_key);
    let ttl = if completed.is_scoped_admin {
        SCOPED_ADMIN_SESSION_TTL_SECS
    } else if completed.remember {
        REMEMBER_SESSION_TTL_SECS
    } else {
        EPHEMERAL_SESSION_TTL_SECS
    };
    let label = if completed.is_scoped_admin {
        "安全中心短期会话"
    } else {
        ""
    };
    let store = st.web_auth.store().clone();
    let ua = completed.user_agent.clone();
    let ip = completed.ip_addr.clone();
    let sess =
        tokio::task::spawn_blocking(move || store.create_session(label, &ua, &ip, ttl)).await;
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
            admin_session_token: if completed.is_scoped_admin {
                Some(raw_token.clone())
            } else {
                None
            },
            used_recovery_code: completed.used_recovery_code,
            node_id: st.app.node_id.clone(),
            node_name: st.app.node_name.clone(),
            username: completed.username,
            remember: !completed.is_scoped_admin && completed.remember,
        },
    );
    if !completed.is_scoped_admin {
        let secure = is_secure_request(&headers);
        let max_age = if completed.remember { Some(ttl) } else { None };
        let cookie_val = build_set_cookie(&raw_token, max_age, secure);
        if let Ok(val) = HeaderValue::from_str(&cookie_val) {
            resp.headers_mut().append(SET_COOKIE, val);
        }
    }
    resp
}

async fn auth_totp_status_handler(
    State(st): State<AuthRouterState>,
    headers: HeaderMap,
) -> Response {
    if let Err(resp) = require_admin_session(&st, &headers, false).await {
        return resp;
    }
    let store = st.web_auth.store().clone();
    match tokio::task::spawn_blocking(move || store.totp_status()).await {
        Ok(dto) => json_no_store(StatusCode::OK, dto),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn auth_totp_setup_handler(
    State(st): State<AuthRouterState>,
    headers: HeaderMap,
    extensions: axum::http::Extensions,
    Json(body): Json<AuthTotpSetupRequestDto>,
) -> Response {
    if let Err(resp) = require_admin_session(&st, &headers, true).await {
        return resp;
    }
    let rate_key = match check_sensitive_rate(&st, &headers, &extensions, "sens") {
        Ok(k) => k,
        Err(resp) => return resp,
    };
    let store = st.web_auth.store().clone();
    match tokio::task::spawn_blocking(move || store.begin_totp_setup(&body.current_password)).await
    {
        Ok(Ok(dto)) => {
            st.web_auth.clear_failures(&rate_key);
            json_no_store(StatusCode::OK, dto)
        }
        Ok(Err(e)) => handle_sensitive_err(&st, &rate_key, e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn auth_totp_enable_handler(
    State(st): State<AuthRouterState>,
    headers: HeaderMap,
    extensions: axum::http::Extensions,
    Json(body): Json<AuthTotpEnableRequestDto>,
) -> Response {
    if let Err(resp) = require_admin_session(&st, &headers, true).await {
        return resp;
    }
    let rate_key = match check_sensitive_rate(&st, &headers, &extensions, "totp") {
        Ok(k) => k,
        Err(resp) => return resp,
    };
    let store = st.web_auth.store().clone();
    match tokio::task::spawn_blocking(move || store.enable_totp(&body.code)).await {
        Ok(Ok(dto)) => {
            st.web_auth.clear_failures(&rate_key);
            json_no_store(StatusCode::OK, dto)
        }
        Ok(Err(e)) => handle_sensitive_err(&st, &rate_key, e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn auth_totp_disable_handler(
    State(st): State<AuthRouterState>,
    headers: HeaderMap,
    extensions: axum::http::Extensions,
    Json(body): Json<AuthTotpDisableRequestDto>,
) -> Response {
    if let Err(resp) = require_admin_session(&st, &headers, true).await {
        return resp;
    }
    // 使用独立 totp:<ip> 桶，防止攻击者借纯密码接口成功清零 2FA 失败计数
    let rate_key = match check_sensitive_rate(&st, &headers, &extensions, "totp") {
        Ok(k) => k,
        Err(resp) => return resp,
    };
    let store = st.web_auth.store().clone();
    match tokio::task::spawn_blocking(move || store.disable_totp(&body.current_password, &body.code))
        .await
    {
        Ok(Ok(())) => {
            st.web_auth.clear_failures(&rate_key);
            json_no_store(StatusCode::OK, OkResponse { ok: true })
        }
        Ok(Err(e)) => handle_sensitive_err(&st, &rate_key, e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn auth_totp_regenerate_recovery_handler(
    State(st): State<AuthRouterState>,
    headers: HeaderMap,
    extensions: axum::http::Extensions,
    Json(body): Json<AuthTotpDisableRequestDto>,
) -> Response {
    if let Err(resp) = require_admin_session(&st, &headers, true).await {
        return resp;
    }
    // 使用独立 totp:<ip> 桶，防止攻击者借纯密码接口成功清零 2FA 失败计数
    let rate_key = match check_sensitive_rate(&st, &headers, &extensions, "totp") {
        Ok(k) => k,
        Err(resp) => return resp,
    };
    let store = st.web_auth.store().clone();
    match tokio::task::spawn_blocking(move || {
        store.regenerate_recovery_codes(&body.current_password, &body.code)
    })
    .await
    {
        Ok(Ok(dto)) => {
            st.web_auth.clear_failures(&rate_key);
            json_no_store(StatusCode::OK, dto)
        }
        Ok(Err(e)) => handle_sensitive_err(&st, &rate_key, e),
        Err(e) => internal_error(e.to_string()),
    }
}

async fn auth_lock_avatar_handler(State(st): State<AuthRouterState>) -> Response {
    if st.web_auth.hide_lock_profile() || st.web_auth.is_sidecar_mode() {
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

async fn auth_lock_wallpaper_handler(
    State(st): State<AuthRouterState>,
    AxumPath(raw_slot): AxumPath<String>,
    headers: HeaderMap,
) -> Response {
    if st.web_auth.hide_lock_profile() || st.web_auth.is_sidecar_mode() {
        return not_found("Lock wallpaper is hidden");
    }
    let Some(slot) = mio_kernel::NodeBackgroundSlot::parse(&raw_slot) else {
        return bad_request("Invalid wallpaper slot (expected 'landscape' or 'portrait')");
    };
    let store = st.app.kernel.node_background().clone();
    match tokio::task::spawn_blocking(move || store.resolve_lock_wallpaper_image(slot)).await {
        Ok(Some(resolved)) => {
            let mut resp = build_wallpaper_image_response(resolved, &headers).await;
            attach_protocol_header(&mut resp);
            resp
        }
        Ok(None) => not_found("Lock wallpaper not enabled or not set"),
        Err(e) => internal_error(e.to_string()),
    }
}
