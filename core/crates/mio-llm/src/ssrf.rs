//! 多模态/语音远端媒体下载 SSRF 防护与手动逐跳无自动重定向下载引擎：
//! - 拒绝携带 userinfo (`user:pass@`) 的 URL；
//! - 任何场景（包括与已配置 `provider.base_url` 同源）均无条件阻断云元数据与链路本地/保留网段
//!   （`169.254.0.0/16`、`0.0.0.0/8`、`240.0.0.0/4`、`fe80::/10`、`metadata.google.internal`、`metadata.goog`、`instance-data`）；
//! - 拦截 IPv4/IPv6 回环/私网/CGNAT/IPv4-mapped (`::ffff:...`) 与 IPv4-compatible (`::127.0.0.1`)，
//!   同时显式保留 `198.18.0.0/15`（TUN Fake-IP）；
//! - 对非 IP 字面量主机名执行异步 DNS 解析复核，逐一校验全部解析结果；
//! - 使用 `Policy::none()` 禁用自动重定向，手动逐跳（最多 5 跳）在建连前校验初始 URL 与每跳 `Location`，
//!   禁止 HTTPS→HTTP 降级并在跨源跳转时剥离 `Authorization`。

use crate::client::classify_reqwest_error;
use crate::traced_http::{TracedHttpClient, TracedResponse};
use crate::types::LlmError;
use crate::wire_trace::WireLogObserver;
use std::future::Future;
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr};
use std::sync::OnceLock;
use std::time::Duration;

const MAX_REDIRECT_HOPS: usize = 5;

pub(crate) struct SafeFetchOutcome {
    pub response: TracedResponse,
    #[allow(dead_code)]
    pub final_url: reqwest::Url,
}

fn no_redirect_client() -> Result<&'static reqwest::Client, LlmError> {
    static CLIENT: OnceLock<Result<reqwest::Client, String>> = OnceLock::new();
    let res = CLIENT.get_or_init(|| {
        reqwest::Client::builder()
            .connect_timeout(Duration::from_secs(30))
            .pool_idle_timeout(Duration::from_secs(90))
            .redirect(reqwest::redirect::Policy::none())
            .build()
            .map_err(|e| crate::traced_http::format_reqwest_error(&e))
    });
    match res {
        Ok(c) => Ok(c),
        Err(e) => Err(LlmError::Network(e.clone())),
    }
}

fn normalize_host(host: &str) -> String {
    host.trim()
        .trim_start_matches('[')
        .trim_end_matches(']')
        .trim_end_matches('.')
        .to_ascii_lowercase()
}

fn strip_zone_id(normalized: &str) -> &str {
    normalized.split('%').next().unwrap_or(normalized)
}

fn unwrap_ipv6_embedded_ipv4(v6: Ipv6Addr) -> Option<Ipv4Addr> {
    if let Some(v4) = v6.to_ipv4_mapped() {
        return Some(v4);
    }
    let s = v6.segments();
    // IPv4-compatible IPv6（如 `::127.0.0.1`、`::169.254.169.254`）；排除 `::` 与 `::1` 由 IPv6 自身语义处理
    if s[0] == 0 && s[1] == 0 && s[2] == 0 && s[3] == 0 && s[4] == 0 && s[5] == 0 {
        let [a, b] = s[6].to_be_bytes();
        let [c, d] = s[7].to_be_bytes();
        if !(a == 0 && b == 0 && c == 0 && d <= 1) {
            return Some(Ipv4Addr::new(a, b, c, d));
        }
    }
    // RFC 6052 Well-Known NAT64 (`64:ff9b::/96`) 与 RFC 8215 本地 NAT64 (`64:ff9b:1::/48` 末尾 32 位嵌 IPv4)
    if s[0] == 0x0064
        && s[1] == 0xff9b
        && (s[2] == 0 || s[2] == 0x0001)
        && s[3] == 0
        && s[4] == 0
        && s[5] == 0
    {
        let [a, b] = s[6].to_be_bytes();
        let [c, d] = s[7].to_be_bytes();
        return Some(Ipv4Addr::new(a, b, c, d));
    }
    None
}

/// 任何场景（即使与已配置 `provider.base_url` 同源）也无条件禁止的 IPv4 地址：
/// 云元数据/链路本地 `169.254.0.0/16`、`0.0.0.0/8`、保留段 `240.0.0.0/4`、广播、组播。
/// 显式放行 `198.18.0.0/15`（TUN Fake-IP）。
pub(crate) fn is_always_blocked_ssrf_ipv4(v4: Ipv4Addr) -> bool {
    let o = v4.octets();
    v4.is_link_local()
        || v4.is_unspecified()
        || v4.is_broadcast()
        || v4.is_multicast()
        || o[0] == 0
        || o[0] >= 240
}

pub(crate) fn is_always_blocked_ssrf_ip(ip: IpAddr) -> bool {
    match ip {
        IpAddr::V4(v4) => is_always_blocked_ssrf_ipv4(v4),
        IpAddr::V6(v6) => {
            if let Some(v4) = unwrap_ipv6_embedded_ipv4(v6) {
                return is_always_blocked_ssrf_ipv4(v4);
            }
            v6.is_unspecified() || v6.is_multicast() || (v6.segments()[0] & 0xffc0) == 0xfe80
        }
    }
}

/// 完整 IPv4 SSRF 阻断集（含回环、私网、CGNAT `100.64.0.0/10` 及全部永久阻断段；显式保留 `198.18.0.0/15`）。
pub(crate) fn is_blocked_ssrf_ipv4(v4: Ipv4Addr) -> bool {
    let o = v4.octets();
    is_always_blocked_ssrf_ipv4(v4)
        || v4.is_loopback()
        || v4.is_private()
        || (o[0] == 100 && (64..=127).contains(&o[1]))
}

pub(crate) fn is_blocked_ssrf_ip(ip: IpAddr) -> bool {
    match ip {
        IpAddr::V4(v4) => is_blocked_ssrf_ipv4(v4),
        IpAddr::V6(v6) => {
            if let Some(v4) = unwrap_ipv6_embedded_ipv4(v6) {
                if is_blocked_ssrf_ipv4(v4) {
                    return true;
                }
            }
            let s = v6.segments();
            v6.is_loopback()
                || v6.is_unspecified()
                || v6.is_multicast()
                || (s[0] & 0xfe00) == 0xfc00
                || (s[0] & 0xffc0) == 0xfe80
                || (s[0] == 0x0064 && s[1] == 0xff9b && s[2] == 0x0001) // RFC 8215 local-use NAT64
        }
    }
}

pub(crate) fn is_always_blocked_ssrf_host(host: &str) -> bool {
    let h = normalize_host(host);
    if h == "metadata.google.internal"
        || h.ends_with(".metadata.google.internal")
        || h == "metadata.goog"
        || h.ends_with(".metadata.goog")
        || h == "instance-data"
    {
        return true;
    }
    let bare = strip_zone_id(&h);
    bare.parse::<IpAddr>().is_ok_and(is_always_blocked_ssrf_ip)
}

pub(crate) fn is_blocked_ssrf_host(host: &str) -> bool {
    if is_always_blocked_ssrf_host(host) {
        return true;
    }
    let h = normalize_host(host);
    if h.is_empty()
        || h == "localhost"
        || h == "localhost.localdomain"
        || h.ends_with(".localhost")
        || h.ends_with(".local")
    {
        return true;
    }
    let bare = strip_zone_id(&h);
    bare.parse::<IpAddr>().is_ok_and(is_blocked_ssrf_ip)
}

pub(crate) fn is_same_origin(a: &reqwest::Url, b: &reqwest::Url) -> bool {
    a.scheme() == b.scheme()
        && a.host_str()
            .zip(b.host_str())
            .is_some_and(|(ha, hb)| ha.eq_ignore_ascii_case(hb))
        && a.port_or_known_default() == b.port_or_known_default()
}

fn validate_media_download_url_parsed(
    media_url: &str,
    allowed_provider_base_url: Option<&str>,
    label: &str,
) -> Result<(reqwest::Url, bool), LlmError> {
    let parsed = reqwest::Url::parse(media_url.trim())
        .map_err(|e| LlmError::Protocol(format!("非法{label} URL：{e}")))?;
    let scheme = parsed.scheme();
    if scheme != "https" && scheme != "http" {
        return Err(LlmError::Protocol(format!("{label} URL 协议受限：{scheme}")));
    }
    if !parsed.username().is_empty() || parsed.password().is_some() {
        return Err(LlmError::Protocol(format!(
            "安全策略拦截{label} URL 携带用户信息凭据"
        )));
    }
    let Some(host) = parsed.host_str().filter(|h| !h.trim().is_empty()) else {
        return Err(LlmError::Protocol(format!("{label} URL 缺少主机名")));
    };
    // 云元数据 / 链路本地 / 保留网段无条件阻断，绝不受同源 provider baseUrl 豁免
    if is_always_blocked_ssrf_host(host) {
        return Err(LlmError::Protocol(format!(
            "安全策略拦截{label}指向云元数据或受限保留地址：{host}"
        )));
    }
    let same_origin_with_provider = allowed_provider_base_url
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .and_then(|raw| reqwest::Url::parse(raw).ok())
        .is_some_and(|base| is_same_origin(&base, &parsed));
    if !same_origin_with_provider && is_blocked_ssrf_host(host) {
        return Err(LlmError::Protocol(format!(
            "安全策略拦截{label}指向内网或回环地址：{host}"
        )));
    }
    Ok((parsed, same_origin_with_provider))
}

#[allow(dead_code)]
pub(crate) fn validate_media_download_url(
    media_url: &str,
    allowed_provider_base_url: Option<&str>,
    label: &str,
) -> Result<(), LlmError> {
    validate_media_download_url_parsed(media_url, allowed_provider_base_url, label).map(|_| ())
}

fn check_resolved_ips_ssrf(
    host: &str,
    ips: &[IpAddr],
    same_origin_with_provider: bool,
    label: &str,
) -> Result<(), LlmError> {
    for &ip in ips {
        if is_always_blocked_ssrf_ip(ip) {
            return Err(LlmError::Protocol(format!(
                "安全策略拦截{label}：域名「{host}」解析到云元数据或受限保留地址 {ip}"
            )));
        }
        if !same_origin_with_provider && is_blocked_ssrf_ip(ip) {
            return Err(LlmError::Protocol(format!(
                "安全策略拦截{label}：域名「{host}」解析到内网或回环地址 {ip}"
            )));
        }
    }
    Ok(())
}

async fn validate_media_download_url_with_lookup<F, Fut>(
    media_url: &str,
    allowed_provider_base_url: Option<&str>,
    label: &str,
    lookup: F,
) -> Result<reqwest::Url, LlmError>
where
    F: FnOnce(String, u16) -> Fut,
    Fut: Future<Output = Option<Vec<IpAddr>>>,
{
    let (parsed, same_origin_with_provider) =
        validate_media_download_url_parsed(media_url, allowed_provider_base_url, label)?;
    let host = parsed.host_str().unwrap_or("");
    let bare = strip_zone_id(&normalize_host(host)).to_string();
    if bare.parse::<IpAddr>().is_ok() {
        return Ok(parsed);
    }
    let port = parsed.port_or_known_default().unwrap_or(80);
    if let Some(ips) = lookup(bare, port).await {
        check_resolved_ips_ssrf(host, &ips, same_origin_with_provider, label)?;
    }
    Ok(parsed)
}

/// 同步校验外部/回调 URL 的协议与 SSRF 边界（无条件阻断非 `http(s)`、userinfo、云元数据与链路本地，
/// 仅在同源于 `allowed_origin_base_url` 时放行本机/内网开发地址）。
pub fn validate_outbound_url_sync(
    url: &str,
    allowed_origin_base_url: Option<&str>,
    label: &str,
) -> Result<reqwest::Url, LlmError> {
    validate_media_download_url_parsed(url, allowed_origin_base_url, label).map(|(parsed, _)| parsed)
}

/// 异步校验外部 URL 的协议、字面量地址与 DNS 解析 IP（防 DNS 重绑定与 IMDS/内网 SSRF）。
pub async fn validate_outbound_url_async(
    url: &str,
    allowed_origin_base_url: Option<&str>,
    label: &str,
) -> Result<reqwest::Url, LlmError> {
    validate_media_download_url_async(url, allowed_origin_base_url, label).await
}

pub(crate) async fn validate_media_download_url_async(
    media_url: &str,
    allowed_provider_base_url: Option<&str>,
    label: &str,
) -> Result<reqwest::Url, LlmError> {
    validate_media_download_url_with_lookup(
        media_url,
        allowed_provider_base_url,
        label,
        |bare, port| async move {
            tokio::net::lookup_host((bare.as_str(), port))
                .await
                .ok()
                .map(|addrs| addrs.map(|sa| sa.ip()).collect())
        },
    )
    .await
}

fn resolve_redirect_url(
    current_url: &reqwest::Url,
    location: &str,
    label: &str,
) -> Result<reqwest::Url, LlmError> {
    let next_url = current_url
        .join(location)
        .map_err(|e| LlmError::Protocol(format!("非法{label}重定向目标：{e}")))?;
    if current_url.scheme() == "https" && next_url.scheme() != "https" {
        return Err(LlmError::Protocol(format!(
            "安全策略拦截{label}重定向从 HTTPS 降级至 {}",
            next_url.scheme()
        )));
    }
    Ok(next_url)
}

/// 手动逐跳安全下载：使用 `Policy::none()` 客户端，在每次建连前对初始 URL 及所有 `3xx Location`
/// 执行同步+异步 DNS SSRF 校验；禁止 HTTPS→HTTP 降级，并在跨源跳转时剥离 `Authorization`。
pub(crate) async fn fetch_url_with_safe_redirects(
    observer: Option<WireLogObserver>,
    initial_url: &str,
    bearer_token: Option<&str>,
    allowed_provider_base_url: Option<&str>,
    timeout: Duration,
    label: &str,
) -> Result<SafeFetchOutcome, LlmError> {
    let mut current_url =
        validate_media_download_url_async(initial_url, allowed_provider_base_url, label).await?;
    let initial_url_origin = current_url.clone();
    let mut current_bearer = bearer_token
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned);
    let client = TracedHttpClient::new(no_redirect_client()?.clone(), observer);

    for hop in 0..=MAX_REDIRECT_HOPS {
        let mut req = client.get(current_url.as_str()).timeout(timeout);
        if let Some(tok) = current_bearer.as_deref() {
            req = req.bearer_auth(tok);
        }
        let resp = req.send().await.map_err(classify_reqwest_error)?;
        if resp.status().is_redirection() {
            if hop == MAX_REDIRECT_HOPS {
                return Err(LlmError::Protocol(format!(
                    "{label}重定向次数超过上限（{MAX_REDIRECT_HOPS}）"
                )));
            }
            let loc = resp
                .headers()
                .get(reqwest::header::LOCATION)
                .and_then(|v| v.to_str().ok())
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .ok_or_else(|| {
                    LlmError::Protocol(format!(
                        "{label}收到重定向（HTTP {}）但缺少有效 Location 头",
                        resp.status().as_u16()
                    ))
                })?;
            let next_url = resolve_redirect_url(&current_url, loc, label)?;
            let validated = validate_media_download_url_async(
                next_url.as_str(),
                allowed_provider_base_url,
                label,
            )
            .await?;
            if !is_same_origin(&initial_url_origin, &validated) {
                current_bearer = None;
            }
            current_url = validated;
            continue;
        }
        return Ok(SafeFetchOutcome {
            response: resp,
            final_url: current_url,
        });
    }
    Err(LlmError::Protocol(format!(
        "{label}重定向次数超过上限（{MAX_REDIRECT_HOPS}）"
    )))
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::http::{header, HeaderMap, StatusCode};
    use axum::response::IntoResponse;
    use axum::routing::get;
    use axum::Router;
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::sync::{Arc, Mutex};
    use tokio::net::TcpListener;

    #[test]
    fn ssrf_blocks_expanded_ips_hosts_userinfo_and_imds_even_on_same_origin() {
        for blocked in [
            "0.0.0.0",
            "0.1.2.3",
            "127.0.0.1",
            "169.254.169.254",
            "240.0.0.1",
            "255.255.255.255",
            "10.0.0.1",
            "172.16.0.1",
            "192.168.1.1",
            "100.64.0.1",
            "localhost",
            "localhost.",
            "localhost.localdomain",
            "sub.localhost",
            "printer.local",
            "metadata.google.internal",
            "metadata.goog",
            "instance-data",
            "[::1]",
            "[::127.0.0.1]",
            "::127.0.0.1",
            "[::169.254.169.254]",
            "[::ffff:127.0.0.1]",
            "[::ffff:169.254.169.254]",
            "[::ffff:0.1.2.3]",
            "[::ffff:240.0.0.1]",
            "[fe80::1]",
            "[fc00::1]",
        ] {
            assert!(
                is_blocked_ssrf_host(blocked),
                "expected SSRF block for host {blocked}"
            );
        }

        // 正例：公网 IP 与 198.18.0.0/15 TUN Fake-IP 均放行
        for allowed in ["api.openai.com", "1.1.1.1", "8.8.8.8", "198.18.0.1", "198.19.255.254"] {
            assert!(
                !is_blocked_ssrf_host(allowed),
                "expected host to be allowed: {allowed}"
            );
        }

        // 反例：URL userinfo 凭据一律拒绝
        let userinfo_err = validate_media_download_url(
            "https://user:pass@api.openai.com/img.png",
            Some("https://api.openai.com"),
            "测试",
        )
        .expect_err("userinfo URL must be rejected");
        assert!(userinfo_err.to_string().contains("用户信息"));

        // 反例：即使 allowed_provider_base_url 与 IMDS/link-local 完全同源，也必须无条件阻断
        for imds_origin in [
            "http://169.254.169.254",
            "http://metadata.google.internal",
            "http://metadata.goog",
            "http://instance-data",
            "http://[fe80::1]",
            "http://[::ffff:169.254.169.254]",
            "http://0.1.2.3:8080",
            "http://240.0.0.1:8080",
        ] {
            let url = format!("{imds_origin}/latest/meta-data/");
            let err = validate_media_download_url(&url, Some(imds_origin), "测试")
                .expect_err(&format!("IMDS/reserved must fail even on same-origin: {url}"));
            assert!(
                err.to_string().contains("云元数据或受限保留地址"),
                "unexpected error for {url}: {err}"
            );
        }
    }

    #[tokio::test]
    async fn dns_resolution_blocks_loopback_and_imds_and_allows_public_and_fake_ip() {
        // 反例：公网外观域名解析到 loopback / IMDS / IPv4-mapped IMDS 必须拒收
        for bad_ip in [
            IpAddr::V4(Ipv4Addr::new(127, 0, 0, 1)),
            IpAddr::V4(Ipv4Addr::new(169, 254, 169, 254)),
            IpAddr::V4(Ipv4Addr::new(0, 1, 2, 3)),
            IpAddr::V4(Ipv4Addr::new(240, 0, 0, 1)),
            IpAddr::V6("::ffff:169.254.169.254".parse().unwrap()),
            IpAddr::V6("::127.0.0.1".parse().unwrap()),
        ] {
            let err = validate_media_download_url_with_lookup(
                "https://rebind.example.test/a.png",
                None,
                "媒体下载",
                move |_, _| async move { Some(vec![bad_ip]) },
            )
            .await
            .expect_err(&format!("DNS resolving to {bad_ip} must be blocked"));
            assert!(
                err.to_string().contains("安全策略拦截"),
                "unexpected DNS error for {bad_ip}: {err}"
            );
        }

        // 反例：即使与 provider baseUrl 同源，域名解析到 IMDS 仍必须无条件阻断
        let imds_same_origin = validate_media_download_url_with_lookup(
            "https://evil-provider.example.test/a.png",
            Some("https://evil-provider.example.test"),
            "媒体下载",
            |_, _| async { Some(vec![IpAddr::V4(Ipv4Addr::new(169, 254, 169, 254))]) },
        )
        .await
        .expect_err("IMDS DNS resolution must be blocked even on same-origin");
        assert!(imds_same_origin.to_string().contains("云元数据"));

        // 正例：解析到公网 IP 或 TUN Fake-IP (198.18.0.1) 均放行
        assert!(validate_media_download_url_with_lookup(
            "https://cdn.example.test/a.png",
            None,
            "媒体下载",
            |_, _| async { Some(vec![IpAddr::V4(Ipv4Addr::new(198, 18, 0, 1))]) },
        )
        .await
        .is_ok());
        assert!(validate_media_download_url_with_lookup(
            "https://cdn.example.test/a.png",
            None,
            "媒体下载",
            |_, _| async { Some(vec![IpAddr::V4(Ipv4Addr::new(93, 184, 216, 34))]) },
        )
        .await
        .is_ok());
    }

    #[tokio::test]
    async fn manual_redirect_blocks_cross_port_hop_before_connecting_and_follows_relative_same_origin() {
        // 目标敏感服务端口 B：若发生跨端口 SSRF 连接，计数器会递增
        let secret_hits = Arc::new(AtomicUsize::new(0));
        let secret_hits_clone = secret_hits.clone();
        let secret_app = Router::new().route(
            "/api/v1/config",
            get(move || {
                let hits = secret_hits_clone.clone();
                async move {
                    hits.fetch_add(1, Ordering::SeqCst);
                    (StatusCode::OK, "LEAKED_CONFIG")
                }
            }),
        );
        let secret_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let secret_addr = secret_listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(secret_listener, secret_app).await;
        });

        // 允许同源的本地服务端口 A：/cross-port 重定向到端口 B，/rel 重定向到同源 /ok
        let seen_auth = Arc::new(Mutex::new(Vec::<Option<String>>::new()));
        let seen_auth_clone = seen_auth.clone();
        let cross_target = format!("http://{secret_addr}/api/v1/config");
        let origin_app = Router::new()
            .route(
                "/cross-port",
                get(move || {
                    let loc = cross_target.clone();
                    async move {
                        (StatusCode::FOUND, [(header::LOCATION, loc)]).into_response()
                    }
                }),
            )
            .route(
                "/rel",
                get(|| async {
                    (StatusCode::FOUND, [(header::LOCATION, "/ok")]).into_response()
                }),
            )
            .route(
                "/ok",
                get(move |headers: HeaderMap| {
                    let auths = seen_auth_clone.clone();
                    async move {
                        let auth = headers
                            .get(header::AUTHORIZATION)
                            .and_then(|v| v.to_str().ok())
                            .map(ToOwned::to_owned);
                        auths.lock().unwrap().push(auth);
                        (StatusCode::OK, "OK_PAYLOAD")
                    }
                }),
            );
        let origin_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let origin_addr = origin_listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(origin_listener, origin_app).await;
        });

        let origin = format!("http://{origin_addr}");

        // 1. 反例：端口 A -> 端口 B 跨端口重定向必须在建连前被拦截，端口 B 命中数必须严格为 0
        let err = fetch_url_with_safe_redirects(
            None,
            &format!("{origin}/cross-port"),
            Some("secret-token"),
            Some(&origin),
            Duration::from_secs(10),
            "媒体下载",
        )
        .await
        .err()
        .expect("cross-port redirect to another loopback port must be blocked");
        assert!(err.to_string().contains("安全策略拦截"), "got: {err}");
        assert_eq!(
            secret_hits.load(Ordering::SeqCst),
            0,
            "target port must NEVER receive a TCP request on blocked redirect"
        );

        // 2. 反例：LlmClient::new() 自身重定向策略也不得跟随跨端口跳转
        let llm = crate::client::LlmClient::new().unwrap();
        let llm_resp = llm
            .http_client()
            .get(format!("{origin}/cross-port"))
            .send()
            .await
            .unwrap();
        assert_eq!(llm_resp.status(), StatusCode::FOUND);
        assert_eq!(
            secret_hits.load(Ordering::SeqCst),
            0,
            "LlmClient redirect policy must stop before cross-port target"
        );

        // 3. 正例：同源相对路径重定向正常跟随并保留 Authorization
        let ok = fetch_url_with_safe_redirects(
            None,
            &format!("{origin}/rel"),
            Some("same-origin-tok"),
            Some(&origin),
            Duration::from_secs(10),
            "媒体下载",
        )
        .await
        .expect("same-origin relative redirect must succeed");
        assert_eq!(ok.response.status(), StatusCode::OK);
        assert_eq!(ok.response.text().await.unwrap(), "OK_PAYLOAD");
        assert_eq!(
            *seen_auth.lock().unwrap(),
            vec![Some("Bearer same-origin-tok".to_string())]
        );
    }

    #[test]
    fn strip_zone_id_normalize_host_and_unwrap_ipv6_embedded_ipv4_exact_boundaries() {
        assert_eq!(normalize_host("  [FE80::1%ETH0] "), "fe80::1%eth0");
        assert_eq!(normalize_host("Example.COM."), "example.com");

        assert_eq!(strip_zone_id("fe80::1%eth0"), "fe80::1");
        assert_eq!(strip_zone_id("fe80::1%lo0"), "fe80::1");
        assert_eq!(strip_zone_id("2606:4700::1"), "2606:4700::1");
        assert_eq!(strip_zone_id(""), "");

        // IPv4-mapped
        assert_eq!(
            unwrap_ipv6_embedded_ipv4("::ffff:169.254.169.254".parse().unwrap()),
            Some(Ipv4Addr::new(169, 254, 169, 254))
        );
        assert_eq!(
            unwrap_ipv6_embedded_ipv4("::ffff:8.8.8.8".parse().unwrap()),
            Some(Ipv4Addr::new(8, 8, 8, 8))
        );

        // IPv4-compatible boundary cases (every byte a/b/c/d exercised; :: and ::1 excluded)
        assert_eq!(unwrap_ipv6_embedded_ipv4("::".parse().unwrap()), None);
        assert_eq!(unwrap_ipv6_embedded_ipv4("::1".parse().unwrap()), None);
        assert_eq!(
            unwrap_ipv6_embedded_ipv4("::0.0.0.2".parse().unwrap()),
            Some(Ipv4Addr::new(0, 0, 0, 2))
        );
        assert_eq!(
            unwrap_ipv6_embedded_ipv4("::0.0.1.0".parse().unwrap()),
            Some(Ipv4Addr::new(0, 0, 1, 0))
        );
        assert_eq!(
            unwrap_ipv6_embedded_ipv4("::0.1.0.0".parse().unwrap()),
            Some(Ipv4Addr::new(0, 1, 0, 0))
        );
        assert_eq!(
            unwrap_ipv6_embedded_ipv4("::1.0.0.0".parse().unwrap()),
            Some(Ipv4Addr::new(1, 0, 0, 0))
        );
        assert_eq!(
            unwrap_ipv6_embedded_ipv4("::169.254.169.254".parse().unwrap()),
            Some(Ipv4Addr::new(169, 254, 169, 254))
        );

        // Single non-zero segment in each of s[0]..s[5] must NOT unwrap as IPv4-compatible
        for non_compat in [
            "1:0:0:0:0:0:7f00:1",
            "0:1:0:0:0:0:7f00:1",
            "0:0:1:0:0:0:7f00:1",
            "0:0:0:1:0:0:7f00:1",
            "0:0:0:0:1:0:7f00:1",
            "0:0:0:0:0:1:7f00:1",
            "2606:4700::1",
        ] {
            let v6: Ipv6Addr = non_compat.parse().unwrap();
            assert_eq!(
                unwrap_ipv6_embedded_ipv4(v6),
                None,
                "{non_compat} must not unwrap as embedded IPv4"
            );
        }
    }

    #[test]
    fn always_blocked_and_full_ssrf_ip_host_classification_matrix() {
        for v4 in [
            "169.254.169.254",
            "0.0.0.0",
            "0.1.2.3",
            "224.0.0.1",
            "239.255.255.255",
            "240.0.0.0",
            "240.0.0.1",
            "255.255.255.255",
        ] {
            let addr: Ipv4Addr = v4.parse().unwrap();
            assert!(is_always_blocked_ssrf_ipv4(addr), "always blocked v4: {v4}");
            assert!(is_always_blocked_ssrf_ip(IpAddr::V4(addr)));
            assert!(is_blocked_ssrf_ipv4(addr));
            assert!(is_blocked_ssrf_ip(IpAddr::V4(addr)));
        }

        for private_only_v4 in [
            "127.0.0.1",
            "10.0.0.1",
            "172.16.0.1",
            "192.168.1.1",
            "100.64.0.1",
            "100.100.100.200",
            "100.127.255.254",
        ] {
            let addr: Ipv4Addr = private_only_v4.parse().unwrap();
            assert!(
                !is_always_blocked_ssrf_ipv4(addr),
                "private-only must not be always-blocked: {private_only_v4}"
            );
            assert!(is_blocked_ssrf_ipv4(addr), "blocked v4: {private_only_v4}");
            assert!(is_blocked_ssrf_ip(IpAddr::V4(addr)));
        }

        for public_v4 in [
            "8.8.8.8",
            "1.1.1.1",
            "99.64.0.1",
            "100.63.255.255",
            "100.128.0.1",
            "198.18.0.1",
            "223.255.255.255",
        ] {
            let addr: Ipv4Addr = public_v4.parse().unwrap();
            assert!(!is_always_blocked_ssrf_ipv4(addr), "public v4: {public_v4}");
            assert!(!is_blocked_ssrf_ipv4(addr), "public v4 allowed: {public_v4}");
            assert!(!is_blocked_ssrf_ip(IpAddr::V4(addr)));
        }

        for always_v6 in [
            "::",
            "ff02::1",
            "fe80::1",
            "febf::1",
            "::ffff:169.254.169.254",
            "::ffff:224.0.0.1",
            "::169.254.169.254",
            "64:ff9b::169.254.169.254",
            "64:ff9b:1::169.254.169.254",
        ] {
            let ip: IpAddr = IpAddr::V6(always_v6.parse().unwrap());
            assert!(is_always_blocked_ssrf_ip(ip), "always blocked v6: {always_v6}");
            assert!(is_blocked_ssrf_ip(ip), "blocked v6: {always_v6}");
        }

        for private_only_v6 in [
            "::1",
            "fc00::1",
            "fd12::1",
            "::ffff:127.0.0.1",
            "::127.0.0.1",
            "64:ff9b::127.0.0.1",
            "64:ff9b::10.0.0.1",
            "64:ff9b:1::8.8.8.8",
            "64:ff9b:1:2::1",
        ] {
            let ip: IpAddr = IpAddr::V6(private_only_v6.parse().unwrap());
            assert!(
                !is_always_blocked_ssrf_ip(ip),
                "private-only v6 must not be always-blocked: {private_only_v6}"
            );
            assert!(is_blocked_ssrf_ip(ip), "blocked v6: {private_only_v6}");
        }

        for public_v6 in [
            "2606:4700::1",
            "fbff::1",
            "fe00::1",
            "fec0::1",
            "140::1",
            "::ffff:8.8.8.8",
        ] {
            let ip: IpAddr = IpAddr::V6(public_v6.parse().unwrap());
            assert!(!is_always_blocked_ssrf_ip(ip), "public v6 not always: {public_v6}");
            assert!(!is_blocked_ssrf_ip(ip), "public v6 allowed: {public_v6}");
        }

        for always_host in [
            "metadata.google.internal",
            "sub.metadata.google.internal",
            "metadata.goog",
            "sub.metadata.goog",
            "instance-data",
            "[fe80::1%eth0]",
            "fe80::1%lo0",
        ] {
            assert!(
                is_always_blocked_ssrf_host(always_host),
                "always blocked host: {always_host}"
            );
            assert!(is_blocked_ssrf_host(always_host));
        }
        assert!(!is_always_blocked_ssrf_host("127.0.0.1"));
        assert!(!is_always_blocked_ssrf_host("localhost"));
        assert!(!is_always_blocked_ssrf_host("api.openai.com"));
        assert!(is_blocked_ssrf_host(""));
        assert!(is_blocked_ssrf_host("   "));
    }

    #[test]
    fn same_origin_url_validation_and_redirect_downgrade_boundaries() {
        let u_https = reqwest::Url::parse("https://Example.COM/a").unwrap();
        let u_https_443 = reqwest::Url::parse("https://example.com:443/b").unwrap();
        let u_http_443 = reqwest::Url::parse("http://example.com:443/b").unwrap();
        let u_other_host = reqwest::Url::parse("https://other.example.com/a").unwrap();
        let u_other_port = reqwest::Url::parse("https://example.com:8443/a").unwrap();
        assert!(is_same_origin(&u_https, &u_https_443));
        assert!(!is_same_origin(&u_https, &u_http_443));
        assert!(!is_same_origin(&u_https, &u_other_host));
        assert!(!is_same_origin(&u_https, &u_other_port));

        // Scheme & userinfo variants
        assert!(validate_media_download_url("https://8.8.8.8/a.png", None, "测试").is_ok());
        assert!(validate_media_download_url("http://8.8.8.8/a.png", None, "测试").is_ok());
        assert!(validate_media_download_url("ftp://8.8.8.8/a.png", None, "测试").is_err());
        assert!(validate_media_download_url("https://onlyuser@8.8.8.8/a.png", None, "测试").is_err());
        assert!(validate_media_download_url("https://:onlypass@8.8.8.8/a.png", None, "测试").is_err());

        // Same-origin local provider allowed; blank/unrelated provider rejected
        let (parsed, same) = validate_media_download_url_parsed(
            "http://127.0.0.1:8080/img.png",
            Some("http://127.0.0.1:8080/v1"),
            "测试",
        )
        .expect("same-origin loopback provider allowed");
        assert!(same);
        assert_eq!(parsed.as_str(), "http://127.0.0.1:8080/img.png");

        assert!(validate_media_download_url(
            "http://127.0.0.1:8080/img.png",
            Some("   "),
            "测试"
        )
        .is_err());
        assert!(validate_media_download_url(
            "http://127.0.0.1:8080/img.png",
            Some("http://127.0.0.1:9090"),
            "测试"
        )
        .is_err());

        // HTTPS->HTTP downgrade blocked; HTTPS->HTTPS, HTTP->HTTP, HTTP->HTTPS allowed
        let cur_https = reqwest::Url::parse("https://cdn.example.com/start").unwrap();
        let cur_http = reqwest::Url::parse("http://cdn.example.com/start").unwrap();
        assert!(resolve_redirect_url(&cur_https, "http://cdn.example.com/down", "测试").is_err());
        assert_eq!(
            resolve_redirect_url(&cur_https, "https://cdn.example.com/next", "测试")
                .unwrap()
                .as_str(),
            "https://cdn.example.com/next"
        );
        assert_eq!(
            resolve_redirect_url(&cur_http, "http://cdn.example.com/next", "测试")
                .unwrap()
                .as_str(),
            "http://cdn.example.com/next"
        );
        assert_eq!(
            resolve_redirect_url(&cur_http, "https://cdn.example.com/up", "测试")
                .unwrap()
                .as_str(),
            "https://cdn.example.com/up"
        );
    }

    #[tokio::test]
    async fn async_lookup_same_origin_and_redirect_edge_errors() {
        // Same-origin domain resolving to loopback is permitted; non-same-origin is rejected
        let ok_url = validate_media_download_url_with_lookup(
            "https://local-ai.example.test/out.png",
            Some("https://local-ai.example.test/v1"),
            "媒体下载",
            |_, _| async { Some(vec![IpAddr::V4(Ipv4Addr::new(127, 0, 0, 1))]) },
        )
        .await
        .expect("same-origin provider resolving to loopback should pass");
        assert_eq!(ok_url.as_str(), "https://local-ai.example.test/out.png");

        // Literal IP skips DNS lookup directly
        let ip_url = validate_media_download_url_async("https://8.8.8.8/img.png", None, "测试")
            .await
            .expect("public IP literal passes async check");
        assert_eq!(ip_url.as_str(), "https://8.8.8.8/img.png");
        assert!(validate_media_download_url_async("http://169.254.169.254/", None, "测试")
            .await
            .is_err());

        // Local server for redirect loop (>5 hops), empty Location, and whitespace bearer token
        let seen_auth = Arc::new(Mutex::new(Vec::<Option<String>>::new()));
        let seen_auth_c = seen_auth.clone();
        let app = Router::new()
            .route(
                "/loop",
                get(|| async {
                    (StatusCode::FOUND, [(header::LOCATION, "/loop")]).into_response()
                }),
            )
            .route(
                "/empty-loc",
                get(|| async { (StatusCode::FOUND, [(header::LOCATION, "   ")]).into_response() }),
            )
            .route(
                "/no-loc",
                get(|| async { StatusCode::FOUND.into_response() }),
            )
            .route(
                "/echo-auth",
                get(move |headers: HeaderMap| {
                    let auths = seen_auth_c.clone();
                    async move {
                        let auth = headers
                            .get(header::AUTHORIZATION)
                            .and_then(|v| v.to_str().ok())
                            .map(ToOwned::to_owned);
                        auths.lock().unwrap().push(auth);
                        (StatusCode::OK, "DONE")
                    }
                }),
            );
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });
        let origin = format!("http://{addr}");

        let loop_err = fetch_url_with_safe_redirects(
            None,
            &format!("{origin}/loop"),
            None,
            Some(&origin),
            Duration::from_secs(5),
            "媒体下载",
        )
        .await
        .err()
        .expect("redirect loop > 5 hops must fail");
        assert!(loop_err.to_string().contains("重定向次数超过上限"), "got: {loop_err}");

        let empty_loc_err = fetch_url_with_safe_redirects(
            None,
            &format!("{origin}/empty-loc"),
            None,
            Some(&origin),
            Duration::from_secs(5),
            "媒体下载",
        )
        .await
        .err()
        .expect("whitespace Location must fail");
        assert!(empty_loc_err.to_string().contains("Location"), "got: {empty_loc_err}");

        let no_loc_err = fetch_url_with_safe_redirects(
            None,
            &format!("{origin}/no-loc"),
            None,
            Some(&origin),
            Duration::from_secs(5),
            "媒体下载",
        )
        .await
        .err()
        .expect("missing Location must fail");
        assert!(no_loc_err.to_string().contains("Location"), "got: {no_loc_err}");

        let ok = fetch_url_with_safe_redirects(
            None,
            &format!("{origin}/echo-auth"),
            Some("   "),
            Some(&origin),
            Duration::from_secs(5),
            "媒体下载",
        )
        .await
        .expect("blank bearer should still succeed without sending Authorization");
        assert_eq!(ok.final_url.as_str(), format!("{origin}/echo-auth"));
        assert_eq!(*seen_auth.lock().unwrap(), vec![None]);
    }
}
