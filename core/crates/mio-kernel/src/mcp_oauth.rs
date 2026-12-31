//! MCP OAuth 2.1 网络原语（1:1 对齐 JVM `McpOAuthFlow.kt`）：
//! RFC 9728 受保护资源发现 → RFC 8414 / OIDC 授权服务器发现 → RFC 7591 动态注册 → PKCE S256 换票/刷新。

use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use mio_llm::{TracedHttpClient, TracedResponse};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use uuid::Uuid;

pub const OAUTH_REDIRECT_URI: &str = "mio://mcp-oauth/callback";
pub const PENDING_OAUTH_TTL_MS: i64 = 10 * 60_000;
const OAUTH_TIMEOUT: Duration = Duration::from_secs(20);
const TOKEN_REFRESH_MARGIN_MS: i64 = 60_000;

#[derive(Debug, Clone)]
pub struct McpAuthMetadata {
    pub authorization_endpoint: String,
    pub token_endpoint: String,
    pub registration_endpoint: Option<String>,
    pub resource: String,
    pub scopes: Vec<String>,
}

#[derive(Debug, Clone)]
pub struct PkcePair {
    pub verifier: String,
    pub challenge: String,
    pub state: String,
}

#[derive(Debug, Clone)]
pub struct PendingOAuthSession {
    pub server_id: String,
    pub token_endpoint: String,
    pub client_id: String,
    pub code_verifier: String,
    pub resource: String,
    pub created_at_ms: i64,
}

/// 生成 PKCE S256 对与随机 `state`。
pub fn generate_pkce() -> PkcePair {
    let mut verifier_bytes = Vec::with_capacity(32);
    verifier_bytes.extend_from_slice(Uuid::new_v4().as_bytes());
    verifier_bytes.extend_from_slice(Uuid::new_v4().as_bytes());
    let verifier = URL_SAFE_NO_PAD.encode(&verifier_bytes);
    let digest = Sha256::digest(verifier.as_bytes());
    let challenge = URL_SAFE_NO_PAD.encode(digest);
    let mut state_bytes = Vec::with_capacity(24);
    state_bytes.extend_from_slice(Uuid::new_v4().as_bytes());
    state_bytes.extend_from_slice(&Uuid::new_v4().as_bytes()[..8]);
    let state = URL_SAFE_NO_PAD.encode(&state_bytes);
    PkcePair {
        verifier,
        challenge,
        state,
    }
}

/// 解析 `WWW-Authenticate` 中的 `resource_metadata` 与 `scope` 字段（RFC 9110 参数名大小写不敏感，兼容带引号与无引号值）。
pub fn parse_www_authenticate(header: Option<&str>) -> (Option<String>, Option<String>) {
    let Some(h) = header.map(str::trim).filter(|s| !s.is_empty()) else {
        return (None, None);
    };
    let extract = |key: &str| -> Option<String> {
        let needle = format!("{key}=");
        let mut cursor = h;
        while let Some((before, after)) = mio_model::split_once_ignore_ascii_case(cursor, &needle) {
            let boundary_ok = before
                .chars()
                .next_back()
                .is_none_or(|c| c.is_ascii_whitespace() || c == ',');
            if boundary_ok {
                let after = after.trim_start();
                let val = if let Some(quoted) = after.strip_prefix('"') {
                    quoted.split('"').next()?.trim()
                } else {
                    after
                        .split(|c: char| c == ',' || c.is_ascii_whitespace())
                        .next()?
                        .trim()
                };
                return (!val.is_empty()).then(|| val.to_string());
            }
            cursor = after;
        }
        None
    };
    (extract("resource_metadata"), extract("scope"))
}

/// 发现授权端点与 token 端点（RFC 9728 → RFC 8414 / OIDC）。
pub async fn discover_metadata(
    http: &TracedHttpClient,
    server_url: &str,
    www_authenticate: Option<&str>,
) -> Result<McpAuthMetadata, String> {
    let parsed = reqwest::Url::parse(server_url.trim())
        .map_err(|_| format!("无效的 MCP 服务器地址：{server_url}"))?;
    let origin = url_origin(&parsed);
    let (hint_meta_url, hint_scope) = parse_www_authenticate(www_authenticate);

    let mut prm_candidates = Vec::new();
    if let Some(hint) = hint_meta_url {
        prm_candidates.push(hint);
    }
    let path = parsed.path().trim_end_matches('/');
    if !path.is_empty() && path != "/" {
        prm_candidates.push(format!("{origin}/.well-known/oauth-protected-resource{path}"));
    }
    prm_candidates.push(format!("{origin}/.well-known/oauth-protected-resource"));

    let mut prm: Option<Value> = None;
    for url in dedup_vec(prm_candidates) {
        if mio_llm::validate_outbound_url_async(&url, Some(server_url), "OAuth 元数据")
            .await
            .is_err()
        {
            continue;
        }
        if let Some(v) = fetch_json_or_none(http, &url).await {
            prm = Some(v);
            break;
        }
    }

    let auth_server = prm
        .as_ref()
        .and_then(|v| v.get("authorization_servers"))
        .and_then(Value::as_array)
        .and_then(|a| a.first())
        .and_then(Value::as_str)
        .map(ToOwned::to_owned)
        .unwrap_or_else(|| origin.clone());
    let resource = prm
        .as_ref()
        .and_then(|v| v.get("resource"))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned)
        .unwrap_or_else(|| canonicalize_rfc8707_resource(&parsed));
    let scopes: Vec<String> = if let Some(hs) = hint_scope {
        hs.split_whitespace().map(ToOwned::to_owned).collect()
    } else {
        prm.as_ref()
            .and_then(|v| v.get("scopes_supported"))
            .and_then(Value::as_array)
            .map(|a| {
                a.iter()
                    .filter_map(|x| x.as_str().map(ToOwned::to_owned))
                    .collect()
            })
            .unwrap_or_default()
    };

    mio_llm::validate_outbound_url_async(&auth_server, Some(server_url), "OAuth 授权服务器")
        .await
        .map_err(|e| e.to_string())?;
    let as_meta = discover_auth_server(http, &auth_server, server_url)
        .await
        .ok_or_else(|| format!("未能发现该 MCP 服务器的 OAuth 授权配置（{auth_server}）"))?;
    let authorization_endpoint = as_meta
        .get("authorization_endpoint")
        .and_then(Value::as_str)
        .filter(|s| !s.trim().is_empty())
        .ok_or_else(|| "授权服务器元数据缺少 authorization_endpoint".to_string())?
        .to_string();
    mio_llm::validate_outbound_url_sync(
        &authorization_endpoint,
        Some(server_url),
        "authorization_endpoint",
    )
    .map_err(|e| e.to_string())?;
    let token_endpoint = as_meta
        .get("token_endpoint")
        .and_then(Value::as_str)
        .filter(|s| !s.trim().is_empty())
        .ok_or_else(|| "授权服务器元数据缺少 token_endpoint".to_string())?
        .to_string();
    mio_llm::validate_outbound_url_async(&token_endpoint, Some(server_url), "token_endpoint")
        .await
        .map_err(|e| e.to_string())?;
    let registration_endpoint = match as_meta
        .get("registration_endpoint")
        .and_then(Value::as_str)
        .filter(|s| !s.trim().is_empty())
    {
        Some(raw) => {
            mio_llm::validate_outbound_url_async(raw, Some(server_url), "registration_endpoint")
                .await
                .map_err(|e| e.to_string())?;
            Some(raw.to_string())
        }
        None => None,
    };

    Ok(McpAuthMetadata {
        authorization_endpoint,
        token_endpoint,
        registration_endpoint,
        resource,
        scopes,
    })
}

/// 动态客户端注册（RFC 7591 公共客户端，PKCE 无 client_secret）。
pub async fn register_client(
    http: &TracedHttpClient,
    registration_endpoint: &str,
    allowed_origin: Option<&str>,
) -> Result<String, String> {
    mio_llm::validate_outbound_url_async(
        registration_endpoint,
        allowed_origin,
        "registration_endpoint",
    )
    .await
    .map_err(|e| e.to_string())?;
    let payload = json!({
        "client_name": "mio-rs",
        "redirect_uris": [OAUTH_REDIRECT_URI],
        "grant_types": ["authorization_code", "refresh_token"],
        "response_types": ["code"],
        "token_endpoint_auth_method": "none"
    });
    let resp = http
        .post(registration_endpoint)
        .header("Accept", "application/json")
        .timeout(OAUTH_TIMEOUT)
        .json(&payload)
        .send()
        .await
        .map_err(|e| format!("动态客户端注册请求失败：{e}"))?;
    let val = parse_oauth_response(resp).await?;
    val.get("client_id")
        .and_then(Value::as_str)
        .filter(|s| !s.trim().is_empty())
        .map(ToOwned::to_owned)
        .ok_or_else(|| "动态客户端注册未返回 client_id".to_string())
}

pub fn build_authorize_url(
    meta: &McpAuthMetadata,
    client_id: &str,
    pkce: &PkcePair,
) -> Result<String, String> {
    let mut url = mio_llm::validate_outbound_url_sync(
        &meta.authorization_endpoint,
        Some(&meta.resource),
        "authorization_endpoint",
    )
    .map_err(|e| e.to_string())?;
    {
        let mut q = url.query_pairs_mut();
        q.append_pair("response_type", "code");
        q.append_pair("client_id", client_id);
        q.append_pair("redirect_uri", OAUTH_REDIRECT_URI);
        q.append_pair("code_challenge", &pkce.challenge);
        q.append_pair("code_challenge_method", "S256");
        q.append_pair("state", &pkce.state);
        q.append_pair("resource", &meta.resource);
        if !meta.scopes.is_empty() {
            q.append_pair("scope", &meta.scopes.join(" "));
        }
    }
    Ok(url.to_string())
}

/// 用授权码 + PKCE `code_verifier` 向 `token_endpoint` 换取真实 `access_token`。
pub async fn exchange_code(
    http: &TracedHttpClient,
    session: &PendingOAuthSession,
    code: &str,
) -> Result<Value, String> {
    mio_llm::validate_outbound_url_async(
        &session.token_endpoint,
        Some(&session.resource),
        "token_endpoint",
    )
    .await
    .map_err(|e| e.to_string())?;
    let form = [
        ("grant_type", "authorization_code"),
        ("client_id", session.client_id.as_str()),
        ("code", code),
        ("redirect_uri", OAUTH_REDIRECT_URI),
        ("code_verifier", session.code_verifier.as_str()),
        ("resource", session.resource.as_str()),
    ];
    let resp = http
        .post(&session.token_endpoint)
        .header("Accept", "application/json")
        .timeout(OAUTH_TIMEOUT)
        .form(&form)
        .send()
        .await
        .map_err(|e| format!("OAuth 换取令牌请求失败：{e}"))?;
    let val = parse_oauth_response(resp).await?;
    build_stored_token(
        &val,
        &session.token_endpoint,
        &session.client_id,
        &session.resource,
    )
}

/// 按 RFC 8707 规范化资源标识符：剥离 `#fragment`，保留精确 scheme/host/port/path。
pub fn canonicalize_rfc8707_resource(parsed: &reqwest::Url) -> String {
    let mut clean = parsed.clone();
    clean.set_fragment(None);
    clean.to_string()
}

/// 从已存储的 token JSON 中提取有效 `access_token`（若即将过期或 `force_refresh=true` 且含 `refresh_token` 则自动刷新）。
pub async fn resolve_fresh_access_token(
    http: &TracedHttpClient,
    raw_token_json: &str,
) -> Option<(String, Option<String>)> {
    resolve_access_token_inner(http, raw_token_json, false).await
}

pub async fn force_refresh_access_token(
    http: &TracedHttpClient,
    raw_token_json: &str,
) -> Option<(String, Option<String>)> {
    resolve_access_token_inner(http, raw_token_json, true).await
}

async fn resolve_access_token_inner(
    http: &TracedHttpClient,
    raw_token_json: &str,
    force_refresh: bool,
) -> Option<(String, Option<String>)> {
    let val: Value = serde_json::from_str(raw_token_json).ok()?;
    let access = val
        .get("accessToken")
        .or_else(|| val.get("access_token"))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned)?;
    let now_ms = now_epoch_ms();
    let expires_at = val.get("expiresAtMs").and_then(Value::as_i64);
    let is_expiring = force_refresh || expires_at.is_some_and(|exp| exp <= now_ms + TOKEN_REFRESH_MARGIN_MS);
    if !is_expiring {
        return Some((access, None));
    }
    let Some(rt) = val
        .get("refreshToken")
        .or_else(|| val.get("refresh_token"))
        .and_then(Value::as_str)
        .filter(|s| !s.trim().is_empty())
    else {
        return (!force_refresh).then_some((access, None));
    };
    let Some(endpoint) = val
        .get("tokenEndpoint")
        .and_then(Value::as_str)
        .filter(|s| !s.trim().is_empty())
    else {
        return (!force_refresh).then_some((access, None));
    };
    let client_id = val
        .get("clientId")
        .and_then(Value::as_str)
        .unwrap_or("mio");
    let resource = val.get("resource").and_then(Value::as_str).unwrap_or("");
    let allowed_origin = (!resource.trim().is_empty()).then_some(resource);
    if mio_llm::validate_outbound_url_async(endpoint, allowed_origin, "tokenEndpoint")
        .await
        .is_err()
    {
        return (!force_refresh).then_some((access, None));
    }
    let mut form = vec![
        ("grant_type", "refresh_token"),
        ("client_id", client_id),
        ("refresh_token", rt),
    ];
    if !resource.is_empty() {
        form.push(("resource", resource));
    }
    let Ok(resp) = http
        .post(endpoint)
        .header("Accept", "application/json")
        .timeout(OAUTH_TIMEOUT)
        .form(&form)
        .send()
        .await
    else {
        return (!force_refresh).then_some((access, None));
    };
    let Ok(parsed) = parse_oauth_response(resp).await else {
        return (!force_refresh).then_some((access, None));
    };
    let Ok(mut refreshed) = build_stored_token(&parsed, endpoint, client_id, resource) else {
        return (!force_refresh).then_some((access, None));
    };
    if refreshed.get("refreshToken").and_then(Value::as_str).is_none() {
        if let Some(obj) = refreshed.as_object_mut() {
            obj.insert("refreshToken".to_string(), json!(rt));
        }
    }
    let new_access = refreshed
        .get("accessToken")
        .and_then(Value::as_str)
        .unwrap_or(&access)
        .to_string();
    let updated_json = serde_json::to_string(&refreshed).ok();
    Some((new_access, updated_json))
}

fn build_stored_token(
    obj: &Value,
    token_endpoint: &str,
    client_id: &str,
    resource: &str,
) -> Result<Value, String> {
    let access = obj
        .get("access_token")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .ok_or_else(|| "OAuth 响应缺少 access_token".to_string())?;
    let expires_at = obj
        .get("expires_in")
        .and_then(Value::as_i64)
        .filter(|&sec| sec > 0)
        .map(|sec| now_epoch_ms().saturating_add(sec.saturating_mul(1000)));
    Ok(json!({
        "accessToken": access,
        "access_token": access,
        "refreshToken": obj.get("refresh_token").and_then(Value::as_str),
        "expiresAtMs": expires_at,
        "tokenEndpoint": token_endpoint,
        "clientId": client_id,
        "scope": obj.get("scope").and_then(Value::as_str),
        "resource": resource,
    }))
}

async fn discover_auth_server(
    http: &TracedHttpClient,
    issuer_url: &str,
    allowed_origin: &str,
) -> Option<Value> {
    let parsed = reqwest::Url::parse(issuer_url).ok()?;
    let origin = url_origin(&parsed);
    let path = parsed.path().trim_end_matches('/');
    let mut candidates = Vec::new();
    if !path.is_empty() && path != "/" {
        candidates.push(format!("{origin}/.well-known/oauth-authorization-server{path}"));
        candidates.push(format!("{origin}/.well-known/openid-configuration{path}"));
        candidates.push(format!("{origin}{path}/.well-known/openid-configuration"));
    }
    candidates.push(format!("{origin}/.well-known/oauth-authorization-server"));
    candidates.push(format!("{origin}/.well-known/openid-configuration"));
    for url in dedup_vec(candidates) {
        if mio_llm::validate_outbound_url_async(&url, Some(allowed_origin), "OAuth 授权元数据")
            .await
            .is_err()
        {
            continue;
        }
        if let Some(v) = fetch_json_or_none(http, &url).await {
            return Some(v);
        }
    }
    None
}

async fn fetch_json_or_none(http: &TracedHttpClient, url: &str) -> Option<Value> {
    let resp = http
        .get(url)
        .header("Accept", "application/json")
        .timeout(OAUTH_TIMEOUT)
        .send()
        .await
        .ok()?;
    parse_oauth_response(resp).await.ok()
}

async fn parse_oauth_response(resp: TracedResponse) -> Result<Value, String> {
    let status = resp.status();
    if !status.is_success() {
        let body = resp.read_error_body().await;
        return Err(mio_llm::format_http_error_for_domain(
            mio_llm::HttpErrorDomain::OAuth,
            status.as_u16(),
            &body,
        ));
    }
    resp.json_capped::<Value>(2 * 1024 * 1024)
        .await
        .map_err(|_| "OAuth 响应不是有效的 JSON 对象或超过大小限制".to_string())
}

fn url_origin(url: &reqwest::Url) -> String {
    let scheme = url.scheme();
    let host = url.host_str().unwrap_or("");
    let default_port = if scheme == "https" { 443 } else { 80 };
    match url.port() {
        Some(p) if p != default_port => format!("{scheme}://{host}:{p}"),
        _ => format!("{scheme}://{host}"),
    }
}

fn dedup_vec(items: Vec<String>) -> Vec<String> {
    let mut out = Vec::with_capacity(items.len());
    for item in items {
        if !out.contains(&item) {
            out.push(item);
        }
    }
    out
}

fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pkce_www_authenticate_and_authorize_url_match_rfc() {
        let pkce = generate_pkce();
        assert!(pkce.verifier.len() >= 43);
        assert_eq!(
            pkce.challenge,
            URL_SAFE_NO_PAD.encode(Sha256::digest(pkce.verifier.as_bytes()))
        );
        let (prm, scope) = parse_www_authenticate(Some(
            r#"Bearer resource_metadata="https://mcp.example.com/.well-known/prm", scope="tools:read tools:write""#,
        ));
        assert_eq!(
            prm.as_deref(),
            Some("https://mcp.example.com/.well-known/prm")
        );
        assert_eq!(scope.as_deref(), Some("tools:read tools:write"));

        let meta = McpAuthMetadata {
            authorization_endpoint: "https://auth.example.com/authorize".into(),
            token_endpoint: "https://auth.example.com/token".into(),
            registration_endpoint: None,
            resource: "https://mcp.example.com".into(),
            scopes: vec!["tools:read".into()],
        };
        let url = build_authorize_url(&meta, "cid-1", &pkce).unwrap();
        assert!(url.contains("code_challenge_method=S256"));
        assert!(url.contains("client_id=cid-1"));
        assert!(url.contains(&format!("state={}", pkce.state)));

        // 反例：极大 expires_in 不得发生乘法溢出 panic 或回绕为负数
        let huge = build_stored_token(
            &json!({ "access_token": "tok", "expires_in": i64::MAX }),
            "https://auth.example.com/token",
            "cid-1",
            "https://mcp.example.com",
        )
        .expect("huge expires_in must saturate cleanly");
        assert!(huge["expiresAtMs"].as_i64().unwrap() > 0);
        let neg = build_stored_token(
            &json!({ "access_token": "tok", "expires_in": -10 }),
            "https://auth.example.com/token",
            "cid-1",
            "https://mcp.example.com",
        )
        .expect("negative expires_in must be ignored cleanly");
        assert!(neg["expiresAtMs"].is_null());
    }

    async fn spawn_one_shot_http(status: u16, content_type: &'static str, body: &'static str) -> String {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::net::TcpListener;

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            if let Ok((mut sock, _)) = listener.accept().await {
                let mut buf = [0u8; 4096];
                let _ = sock.read(&mut buf).await;
                let resp = format!(
                    "HTTP/1.1 {status} ERR\r\nContent-Type: {content_type}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}",
                    body.len()
                );
                let _ = sock.write_all(resp.as_bytes()).await;
                let _ = sock.shutdown().await;
            }
        });
        format!("http://{addr}/oauth")
    }

    #[tokio::test]
    async fn oauth_http_errors_use_oauth_domain_without_llm_terms_or_raw_markup() {
        const FORBIDDEN_LLM_TERMS: &[&str] = &[
            "模型 ID",
            "API 密钥",
            "提供商设置",
            "该模型",
            "余额不足",
        ];

        let http = TracedHttpClient::from_client(
            reqwest::Client::builder().no_proxy().build().unwrap(),
        );

        let cases: &[(u16, &'static str, &'static str, &'static str)] = &[
            (
                404,
                "text/plain",
                "Unknown POST path: /register",
                "OAuth 接口不存在（404）：请检查 MCP 服务 URL 或授权端点地址：Unknown POST path: /register",
            ),
            (
                401,
                "application/json",
                r#"{"error":"invalid_client","error_description":"Bad client credentials"}"#,
                "OAuth 认证失败（401）：授权凭据无效或已过期，请重新发起 OAuth 授权：Bad client credentials",
            ),
            (
                403,
                "application/json",
                r#"{"error":{"type":"forbidden_scope"}}"#,
                "OAuth 无访问权限（403）：当前请求被授权服务拒绝，请检查 OAuth 授权配置",
            ),
            (
                429,
                "text/plain",
                "Too Many Requests",
                "OAuth 触发限流（429）：请求过于频繁，请稍后重试：Too Many Requests",
            ),
            (
                400,
                "application/json",
                r#"{"error":"invalid_request"}"#,
                "OAuth 请求被拒绝（400）：请求参数不符合授权服务端要求：invalid_request",
            ),
            (
                500,
                "application/json",
                r#"{"error":{"type":"mock_fault","code":500}}"#,
                "OAuth 服务端错误（500）：授权服务暂时不可用，请稍后重试",
            ),
            (
                502,
                "text/html",
                "<!DOCTYPE html><html><body>502 Bad Gateway</body></html>",
                "OAuth 服务端错误（502）：授权服务暂时不可用，请稍后重试",
            ),
            (
                500,
                "application/json",
                r#"{"error":{"type":"truncated""#,
                "OAuth 服务端错误（500）：授权服务暂时不可用，请稍后重试",
            ),
        ];

        for &(status, ct, body, expected) in cases {
            let url = spawn_one_shot_http(status, ct, body).await;
            let err = register_client(&http, &url, Some(&url))
                .await
                .expect_err("non-2xx register_client must fail");
            assert_eq!(err, expected, "status={status} body={body}");
            for term in FORBIDDEN_LLM_TERMS {
                assert!(!err.contains(term), "leaked LLM term {term:?}: {err}");
            }
            assert!(
                !err.contains('{') && !err.contains('<'),
                "leaked raw markup/json: {err}"
            );
        }

        // exchange_code 同样走 parse_oauth_response（反例 404 + 正例 200）
        let url_404 = spawn_one_shot_http(404, "text/plain", "Unknown token path").await;
        let session = PendingOAuthSession {
            server_id: "s1".into(),
            token_endpoint: url_404.clone(),
            client_id: "cid".into(),
            code_verifier: "ver".into(),
            resource: url_404,
            created_at_ms: 1,
        };
        let err = exchange_code(&http, &session, "code-1")
            .await
            .expect_err("404 token endpoint must fail");
        assert_eq!(
            err,
            "OAuth 接口不存在（404）：请检查 MCP 服务 URL 或授权端点地址：Unknown token path"
        );

        let url_ok = spawn_one_shot_http(
            200,
            "application/json",
            r#"{"access_token":"tok-live","expires_in":3600}"#,
        )
        .await;
        let ok_session = PendingOAuthSession {
            token_endpoint: url_ok.clone(),
            resource: url_ok,
            ..session
        };
        let tok = exchange_code(&http, &ok_session, "code-1")
            .await
            .expect("200 token endpoint must succeed");
        assert_eq!(tok["accessToken"], "tok-live");
    }

    #[tokio::test]
    async fn oauth_blocks_scheme_injection_ssrf_and_dead_401_retry() {
        let http = TracedHttpClient::from_client(
            reqwest::Client::builder()
                .redirect(reqwest::redirect::Policy::none())
                .build()
                .unwrap(),
        );
        let pkce = generate_pkce();

        // 1. authorization_endpoint 严禁放行 javascript: 或云元数据地址
        for bad in [
            "javascript:alert(1)",
            "file:///etc/passwd",
            "http://169.254.169.254/latest/meta-data/",
        ] {
            let meta = McpAuthMetadata {
                authorization_endpoint: bad.to_string(),
                token_endpoint: "https://auth.example.com/token".to_string(),
                registration_endpoint: None,
                resource: "https://mcp.example.com/rpc".to_string(),
                scopes: vec![],
            };
            assert!(
                build_authorize_url(&meta, "cid", &pkce).is_err(),
                "must reject dangerous authorization_endpoint: {bad}"
            );
        }

        // 2. register_client / exchange_code 拦截云元数据 SSRF
        assert!(
            register_client(
                &http,
                "http://169.254.169.254/register",
                Some("https://mcp.example.com")
            )
            .await
            .is_err()
        );
        let bad_session = PendingOAuthSession {
            server_id: "s-imds".into(),
            token_endpoint: "http://169.254.169.254/token".into(),
            client_id: "cid".into(),
            code_verifier: "ver".into(),
            resource: "https://mcp.example.com".into(),
            created_at_ms: 1,
        };
        assert!(exchange_code(&http, &bad_session, "c1").await.is_err());

        // 3. 401 强制刷新在缺失 refreshToken 时必须返回 None，绝不回传已失效旧 token 死循环重试
        let no_rt_json = r#"{"accessToken":"expired-tok","expiresAtMs":1}"#;
        assert!(
            force_refresh_access_token(&http, no_rt_json)
                .await
                .is_none(),
            "force_refresh without refreshToken must return None"
        );
        // 非强制读取仍可返回现存 token（留待服务端 401 时触发显式重授权）
        let (tok, updated) = resolve_fresh_access_token(&http, no_rt_json)
            .await
            .expect("normal resolve returns stored token");
        assert_eq!(tok, "expired-tok");
        assert!(updated.is_none());
    }

    #[test]
    fn parse_www_authenticate_handles_uppercase_and_unquoted_params() {
        let (meta, scope) = parse_www_authenticate(Some(
            r#"Bearer RESOURCE_METADATA="https://mcp.example.com/.well-known/oauth", Scope=read"#,
        ));
        assert_eq!(
            meta.as_deref(),
            Some("https://mcp.example.com/.well-known/oauth")
        );
        assert_eq!(scope.as_deref(), Some("read"));
    }
}
