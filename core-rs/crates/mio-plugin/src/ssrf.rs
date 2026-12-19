//! 插件出站网络 SSRF 防护（字面量 IP / 域名、IPv4-mapped/compatible/NAT64 IPv6、DNS 解析复核与云元数据硬拦）。

use std::net::{IpAddr, Ipv4Addr, Ipv6Addr};

pub(crate) fn normalize_ssrf_host(host: &str) -> String {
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

/// 任何场景（即使插件显式声明主机白名单）也永久禁止访问的地址：未指定/本网段 `0.0.0.0/8`、保留段 `240.0.0.0/4`、链路本地/云元数据、广播、组播。
pub(crate) fn is_always_blocked_ip(ip: IpAddr) -> bool {
    match ip {
        IpAddr::V4(v4) => {
            let o = v4.octets();
            v4.is_unspecified()
                || v4.is_link_local()
                || v4.is_broadcast()
                || v4.is_multicast()
                || o[0] == 0
                || o[0] >= 240
        }
        IpAddr::V6(v6) => {
            if let Some(v4) = unwrap_ipv6_embedded_ipv4(v6) {
                return is_always_blocked_ip(IpAddr::V4(v4));
            }
            v6.is_unspecified() || v6.is_multicast() || (v6.segments()[0] & 0xffc0) == 0xfe80
        }
    }
}

/// 回环与私网地址（127/8、10/8、172.16/12、192.168/16、CGNAT 100.64/10、::1、ULA fc00::/7、RFC 8215 64:ff9b:1::/48）。
/// 仅当插件清单显式声明该精确主机白名单（如 `http:127.0.0.1`，安装围栏可见）时允许；泛通配 `"http"` 一律拦截。
pub(crate) fn is_private_or_loopback_ip(ip: IpAddr) -> bool {
    match ip {
        IpAddr::V4(v4) => {
            let o = v4.octets();
            v4.is_loopback()
                || v4.is_private()
                || v4.is_link_local()
                || (o[0] == 100 && (o[1] & 0xc0) == 64)
        }
        IpAddr::V6(v6) => {
            if let Some(v4) = unwrap_ipv6_embedded_ipv4(v6) {
                if is_private_or_loopback_ip(IpAddr::V4(v4)) {
                    return true;
                }
            }
            let s = v6.segments();
            v6.is_loopback()
                || (s[0] & 0xfe00) == 0xfc00
                || (s[0] == 0x0064 && s[1] == 0xff9b && s[2] == 0x0001)
        }
    }
}

pub(crate) fn check_literal_host_ssrf(host: &str, explicitly_named_host: bool) -> Result<(), String> {
    let bare = normalize_ssrf_host(host);
    if bare.is_empty() {
        return Err("SSRF 防护已拦截空主机名".to_string());
    }
    let bare_ip = strip_zone_id(&bare);
    if let Ok(ip) = bare_ip.parse::<IpAddr>() {
        if is_always_blocked_ip(ip) {
            return Err(format!("SSRF 防护已拦截链路本地/云元数据地址：{bare}"));
        }
        if is_private_or_loopback_ip(ip) && !explicitly_named_host {
            return Err(format!(
                "SSRF 防护已拦截内网/回环地址「{bare}」（如需连接本机服务，插件清单必须显式声明精确主机白名单）"
            ));
        }
        return Ok(());
    }
    let is_always_blocked_name = bare == "metadata.google.internal"
        || bare.ends_with(".metadata.google.internal")
        || bare == "metadata.goog"
        || bare.ends_with(".metadata.goog")
        || bare == "instance-data";
    if is_always_blocked_name {
        return Err(format!("SSRF 防护已拦截云元数据域名：{bare}"));
    }
    let is_local_name = bare == "localhost"
        || bare == "localhost.localdomain"
        || bare.ends_with(".localhost")
        || bare.ends_with(".local");
    if is_local_name && !explicitly_named_host {
        return Err(format!("SSRF 防护已拦截本机/局域网域名：{bare}"));
    }
    Ok(())
}

pub(crate) fn validate_lookup_result(
    bare: &str,
    explicitly_named: bool,
    lookup: std::io::Result<Vec<IpAddr>>,
) -> Result<(), String> {
    let ips = lookup.map_err(|e| {
        format!("SSRF 防护：域名「{bare}」DNS 解析失败，已拒绝连接（{e}）")
    })?;
    if ips.is_empty() {
        return Err(format!(
            "SSRF 防护：域名「{bare}」未解析到任何有效地址，已拒绝连接"
        ));
    }
    for ip in ips {
        if is_always_blocked_ip(ip) || (is_private_or_loopback_ip(ip) && !explicitly_named) {
            return Err(format!(
                "SSRF 防护：域名「{bare}」解析到受限地址 {ip}，已拒绝连接"
            ));
        }
    }
    Ok(())
}

pub(crate) async fn validate_resolved_dns_ssrf(
    url: &reqwest::Url,
    permissions: &[String],
    perm_key: &str,
) -> Result<(), String> {
    let host = url.host_str().unwrap_or("");
    let bare = normalize_ssrf_host(host);
    if bare.is_empty() {
        return Err("SSRF 防护已拦截空主机名".to_string());
    }
    let key_prefix = format!("{}:", perm_key.trim().to_ascii_lowercase());
    let explicitly_named = permissions.iter().any(|p| {
        p.trim()
            .to_ascii_lowercase()
            .strip_prefix(&key_prefix)
            .is_some_and(|d| normalize_ssrf_host(d) == bare)
    });
    if strip_zone_id(&bare).parse::<IpAddr>().is_ok() {
        return check_literal_host_ssrf(host, explicitly_named);
    }
    check_literal_host_ssrf(host, explicitly_named)?;
    let port = url.port_or_known_default().unwrap_or(80);
    let lookup = tokio::net::lookup_host((bare.as_str(), port))
        .await
        .map(|addrs| addrs.map(|a| a.ip()).collect::<Vec<_>>());
    validate_lookup_result(&bare, explicitly_named, lookup)
}

#[cfg(test)]
mod tests {
    use crate::host_bridge::{validate_url_permission, PluginHttpClient};
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    use tokio::net::TcpListener;

    #[test]
    fn wildcard_http_blocks_loopback_private_and_imds_targets() {
        let wildcard = vec!["http".to_string()];
        for blocked in [
            "http://127.0.0.1:8765/api/v1/config",
            "http://localhost:8765/api/v1/config",
            "http://localhost.:8765/api/v1/config",
            "http://sub.localhost:8765/",
            "http://sub.localhost.:8765/",
            "http://169.254.169.254/latest/meta-data/",
            "http://metadata.google.internal/computeMetadata/v1/",
            "http://metadata.google.internal./computeMetadata/v1/",
            "http://10.0.0.1/admin",
            "http://172.16.0.5/",
            "http://192.168.1.1/",
            "http://100.64.0.1/",
            "http://[::1]:8765/",
            "http://[::ffff:127.0.0.1]:8765/",
            "http://[::127.0.0.1]:8765/",
            "http://[64:ff9b::127.0.0.1]:8765/",
            "http://[64:ff9b::169.254.169.254]/latest/meta-data/",
            "http://[64:ff9b:1::1.2.3.4]/",
            "http://0.0.0.0:8765/",
            "http://0.1.2.3:8765/",
            "http://240.0.0.1:8765/",
            "http://metadata.goog/computeMetadata/v1/",
            "http://sub.metadata.goog/",
            "http://sub.metadata.google.internal/",
            "http://instance-data/latest/meta-data/",
            "http://localhost.localdomain:8765/",
            "http://printer.local:8765/",
            "http://user:pass@api.example.com/v1",
        ] {
            let err = validate_url_permission(&wildcard, "http", blocked, &["http", "https"])
                .expect_err(&format!("expected SSRF block for {blocked}"));
            assert!(err.contains("SSRF"), "unexpected error for {blocked}: {err}");
        }
        assert!(
            validate_url_permission(&wildcard, "http", "https://api.example.com/v1", &["http", "https"])
                .is_ok()
        );
    }

    #[test]
    fn explicit_loopback_allowlist_allows_local_bot_but_still_blocks_imds() {
        let local_bot = vec![
            "http:127.0.0.1".to_string(),
            "http:::1".to_string(),
            "http:169.254.169.254".to_string(),
            "http:64:ff9b::169.254.169.254".to_string(),
            "http:metadata.goog".to_string(),
        ];
        assert!(validate_url_permission(
            &local_bot,
            "http",
            "http://127.0.0.1:3000/send_msg",
            &["http", "https"]
        )
        .is_ok());
        assert!(validate_url_permission(
            &local_bot,
            "http",
            "http://[::1]:3000/send_msg",
            &["http", "https"]
        )
        .is_ok());
        for blocked in [
            "http://169.254.169.254/latest/meta-data/",
            "http://[64:ff9b::169.254.169.254]/latest/meta-data/",
            "http://metadata.goog/computeMetadata/v1/",
        ] {
            assert!(
                validate_url_permission(&local_bot, "http", blocked, &["http", "https"]).is_err(),
                "must block even if explicitly allowlisted: {blocked}"
            );
        }
    }

    #[tokio::test]
    async fn manual_redirect_blocks_302_jump_to_imds_or_disallowed_domain() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server = tokio::spawn(async move {
            if let Ok((mut sock, _)) = listener.accept().await {
                let mut buf = [0u8; 1024];
                let _ = sock.read(&mut buf).await;
                let resp = "HTTP/1.1 302 Found\r\nLocation: http://169.254.169.254/latest/meta-data/\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
                let _ = sock.write_all(resp.as_bytes()).await;
            }
        });

        let client = PluginHttpClient::new();
        let perms = vec!["http:127.0.0.1".to_string()];
        let req = serde_json::json!({
            "url": format!("http://127.0.0.1:{}/start", addr.port()),
            "method": "GET"
        })
        .to_string();
        let err = client
            .execute_json(&perms, &req, None)
            .await
            .expect_err("302 redirect to IMDS must be rejected");
        assert!(
            err.contains("白名单") || err.contains("SSRF"),
            "unexpected redirect error: {err}"
        );
        let _ = server.await;
    }

    #[tokio::test]
    async fn dns_resolution_failure_fails_closed() {
        // 确定性验证 DNS 错误与空解析结果均严格失败关闭（不受本机代理 Fake-IP DNS 影响）
        let err_io = super::validate_lookup_result(
            "dns-fail.example",
            false,
            Err(std::io::Error::other("nxdomain")),
        )
        .expect_err("DNS lookup Err must fail closed");
        assert!(err_io.contains("SSRF"), "got: {err_io}");

        let err_empty = super::validate_lookup_result("empty.example", false, Ok(Vec::new()))
            .expect_err("empty DNS answer must fail closed");
        assert!(err_empty.contains("SSRF"), "got: {err_empty}");

        let err_rebind = super::validate_lookup_result(
            "rebind.example",
            false,
            Ok(vec![std::net::IpAddr::from([127, 0, 0, 1])]),
        )
        .expect_err("DNS rebinding to loopback must fail closed");
        assert!(err_rebind.contains("SSRF"), "got: {err_rebind}");

        let err_imds = super::validate_lookup_result(
            "imds.example",
            true,
            Ok(vec![std::net::IpAddr::from([169, 254, 169, 254])]),
        )
        .expect_err("DNS resolving to IMDS must fail closed even if explicitly allowlisted");
        assert!(err_imds.contains("SSRF"), "got: {err_imds}");

        assert!(super::validate_lookup_result(
            "public.example",
            false,
            Ok(vec![std::net::IpAddr::from([93, 184, 216, 34])]),
        )
        .is_ok());

        // 尾随点本机/元数据域名在 async DNS 校验入口同样直接阻断
        let perms = vec!["http".to_string()];
        for dotted in ["http://localhost.:8765/", "http://metadata.google.internal./"] {
            let url = reqwest::Url::parse(dotted).unwrap();
            let err = super::validate_resolved_dns_ssrf(&url, &perms, "http")
                .await
                .expect_err(&format!("dotted local/IMDS host must fail: {dotted}"));
            assert!(err.contains("SSRF"), "got: {err}");
        }
    }
}
