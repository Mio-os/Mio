//! 插件出站网络 SSRF 防护（字面量 IP / 域名、IPv4-mapped IPv6、DNS 解析复核与云元数据硬拦）。

use std::net::IpAddr;

/// 任何场景（即使插件显式声明主机白名单）也永久禁止访问的地址：未指定、链路本地/云元数据、广播、组播。
pub(crate) fn is_always_blocked_ip(ip: IpAddr) -> bool {
    match ip {
        IpAddr::V4(v4) => {
            v4.is_unspecified() || v4.is_link_local() || v4.is_broadcast() || v4.is_multicast()
        }
        IpAddr::V6(v6) => {
            if let Some(v4) = v6.to_ipv4_mapped() {
                return is_always_blocked_ip(IpAddr::V4(v4));
            }
            v6.is_unspecified() || v6.is_multicast() || (v6.segments()[0] & 0xffc0) == 0xfe80
        }
    }
}

/// 回环与私网地址（127/8、10/8、172.16/12、192.168/16、CGNAT 100.64/10、::1、ULA fc00::/7）。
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
            if let Some(v4) = v6.to_ipv4_mapped() {
                return is_private_or_loopback_ip(IpAddr::V4(v4));
            }
            v6.is_loopback() || (v6.segments()[0] & 0xfe00) == 0xfc00
        }
    }
}

pub(crate) fn check_literal_host_ssrf(host: &str, explicitly_named_host: bool) -> Result<(), String> {
    let bare = host
        .trim_start_matches('[')
        .trim_end_matches(']')
        .trim_end_matches('.');
    if bare.is_empty() {
        return Err("SSRF 防护已拦截空主机名".to_string());
    }
    if let Ok(ip) = bare.parse::<IpAddr>() {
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
    let is_local_name = bare == "localhost"
        || bare.ends_with(".localhost")
        || bare == "metadata.google.internal";
    if is_local_name && (!explicitly_named_host || bare == "metadata.google.internal") {
        return Err(format!("SSRF 防护已拦截本机/云元数据域名：{bare}"));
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
    let host = url.host_str().unwrap_or("").to_ascii_lowercase();
    let bare = host
        .trim_start_matches('[')
        .trim_end_matches(']')
        .trim_end_matches('.');
    if bare.is_empty() {
        return Err("SSRF 防护已拦截空主机名".to_string());
    }
    let key_prefix = format!("{}:", perm_key.trim().to_ascii_lowercase());
    let explicitly_named = permissions.iter().any(|p| {
        p.trim()
            .to_ascii_lowercase()
            .strip_prefix(&key_prefix)
            .is_some_and(|d| d.trim().trim_end_matches('.') == bare)
    });
    if bare.parse::<IpAddr>().is_ok() {
        return check_literal_host_ssrf(&host, explicitly_named);
    }
    check_literal_host_ssrf(&host, explicitly_named)?;
    let port = url.port_or_known_default().unwrap_or(80);
    let lookup = tokio::net::lookup_host((bare, port))
        .await
        .map(|addrs| addrs.map(|a| a.ip()).collect::<Vec<_>>());
    validate_lookup_result(bare, explicitly_named, lookup)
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
            "http://0.0.0.0:8765/",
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
        let local_bot = vec!["http:127.0.0.1".to_string(), "http:169.254.169.254".to_string()];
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
            "http://169.254.169.254/latest/meta-data/",
            &["http", "https"]
        )
        .is_err());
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
