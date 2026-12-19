//! `mio-plugin::host_bridge` 安全边界与变异击杀集成测试：
//! - `has_permission` 裸键 / 作用域键 / 大小写 / 误前缀负例；
//! - `PluginKvStore` CRUD、跨插件隔离与 > 512 KiB / > 1 MiB 体积上限拦截；
//! - `safe_plugin_entry` 空串、绝对路径、`.data/secret.js`、目录项、符号链接/Junction 逃逸；
//! - `PluginHttpClient::execute_json` 跨源 302 剥离 `Authorization`/`Cookie`、同源保留、响应体积封顶与非白名单阻断。

use mio_plugin::host_bridge::{
    has_permission, safe_plugin_entry, validate_url_permission, PluginHttpClient, PluginKvStore,
    MAX_HTTP_BODY_BYTES, MAX_KV_TOTAL_BYTES,
};
use serde_json::json;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use uuid::Uuid;

enum TestLinkGuard {
    File(PathBuf),
    Dir(PathBuf),
}

impl Drop for TestLinkGuard {
    fn drop(&mut self) {
        match self {
            TestLinkGuard::File(p) => {
                let _ = fs::remove_file(p);
            }
            TestLinkGuard::Dir(p) => {
                let _ = fs::remove_dir(p);
            }
        }
    }
}

fn create_escape_link(
    plugin_dir: &Path,
    link_name: &str,
    target_dir: &Path,
    target_file: &Path,
) -> (TestLinkGuard, String) {
    #[cfg(unix)]
    {
        let link = plugin_dir.join(link_name);
        std::os::unix::fs::symlink(target_file, &link).expect("create unix symlink");
        (TestLinkGuard::File(link), link_name.to_string())
    }
    #[cfg(windows)]
    {
        let link = plugin_dir.join(link_name);
        if std::os::windows::fs::symlink_file(target_file, &link).is_ok() {
            return (TestLinkGuard::File(link), link_name.to_string());
        }
        let junc_name = format!("{link_name}_dir");
        let junc = plugin_dir.join(&junc_name);
        let out = std::process::Command::new("cmd")
            .args(["/C", "mklink", "/J"])
            .arg(&junc)
            .arg(target_dir)
            .output()
            .expect("spawn mklink /J");
        assert!(out.status.success(), "mklink /J must succeed on Windows");
        let fname = target_file.file_name().unwrap().to_string_lossy();
        (TestLinkGuard::Dir(junc), format!("{junc_name}/{fname}"))
    }
}

#[test]
fn has_permission_handles_exact_scoped_case_and_rejects_prefix_confusion() {
    let perms = vec![
        " HTTP:api.telegram.org ".to_string(),
        "sessions.read".to_string(),
        "https:example.com".to_string(),
    ];
    assert!(has_permission(&perms, "http"));
    assert!(has_permission(&perms, " HTTP "));
    assert!(has_permission(&perms, "sessions.read"));
    assert!(!has_permission(&perms, "sessions"));
    assert!(!has_permission(&perms, "sessions.write"));
    assert!(!has_permission(&perms, "ws"));
    assert!(!has_permission(&[], "http"));

    let only_https = vec!["https".to_string()];
    assert!(!has_permission(&only_https, "http"));
}

#[test]
fn plugin_kv_store_crud_isolation_and_size_cap_enforcement() {
    let dir = std::env::temp_dir().join(format!("mio_kv_sec_{}", Uuid::new_v4()));
    let kv = PluginKvStore::open(&dir);

    assert!(kv.keys("plugin-a").is_empty());
    assert_eq!(kv.get("plugin-a", "token"), None);

    kv.set("plugin-a", "k1", "v1").unwrap();
    kv.set("plugin-a", "k2", "v2").unwrap();
    kv.set("plugin-b", "k1", "other").unwrap();

    assert_eq!(kv.get("plugin-a", "k1").as_deref(), Some("v1"));
    assert_eq!(kv.get("plugin-b", "k1").as_deref(), Some("other"));
    assert_eq!(kv.keys("plugin-a"), vec!["k1".to_string(), "k2".to_string()]);
    assert_eq!(kv.keys("plugin-b"), vec!["k1".to_string()]);

    // Exceeding MAX_KV_TOTAL_BYTES (512 KiB) and > 1 MiB must be rejected without clobbering existing data
    let over_cap = "x".repeat(MAX_KV_TOTAL_BYTES + 1);
    let err_512k = kv
        .set("plugin-a", "huge", &over_cap)
        .expect_err("KV > MAX_KV_TOTAL_BYTES must fail");
    assert!(err_512k.contains("超出上限"), "got: {err_512k}");

    let over_1mib = "y".repeat(1024 * 1024 + 64);
    let err_1m = kv
        .set("plugin-a", "mega", &over_1mib)
        .expect_err("KV > 1 MiB must fail");
    assert!(err_1m.contains("超出上限"), "got: {err_1m}");

    assert_eq!(kv.get("plugin-a", "k1").as_deref(), Some("v1"));
    assert_eq!(kv.get("plugin-a", "huge"), None);

    kv.remove("plugin-a", "k1").unwrap();
    assert_eq!(kv.get("plugin-a", "k1"), None);
    assert_eq!(kv.keys("plugin-a"), vec!["k2".to_string()]);
    assert_eq!(kv.get("plugin-b", "k1").as_deref(), Some("other"));

    // Path traversal / reserved metadata & Windows device plugin_id must be rejected cleanly
    for bad_id in [
        "",
        "../escape",
        "..\\escape",
        "a/b",
        ".hidden",
        "foo:ads",
        "id.",
        "state.json",
        "enabled.json",
        "ui_enabled.json",
        "pkg.installing",
        "CON",
        "NUL",
    ] {
        assert!(
            kv.set(bad_id, "k", "v").is_err(),
            "kv.set must reject invalid plugin_id {bad_id:?}"
        );
        assert!(
            kv.remove(bad_id, "k").is_err(),
            "kv.remove must reject invalid plugin_id {bad_id:?}"
        );
        assert_eq!(kv.get(bad_id, "k"), None);
        assert!(kv.keys(bad_id).is_empty());
    }

    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn safe_plugin_entry_blocks_empty_absolute_dot_data_dir_and_symlink_escape() {
    let base = std::env::temp_dir().join(format!("mio_entry_sec_{}", Uuid::new_v4()));
    let plugin_dir = base.join("plugin");
    let dot_data = plugin_dir.join(".data");
    let sub_dir = plugin_dir.join("subdir");
    let outside_dir = base.join("outside");
    fs::create_dir_all(&dot_data).unwrap();
    fs::create_dir_all(&sub_dir).unwrap();
    fs::create_dir_all(&outside_dir).unwrap();

    let ok_js = plugin_dir.join("main.js");
    let secret_js = dot_data.join("secret.js");
    let outside_js = outside_dir.join("evil.js");
    fs::write(&ok_js, "module.exports = {};").unwrap();
    fs::write(&secret_js, "module.exports = { leak: true };").unwrap();
    fs::write(&outside_js, "module.exports = { escaped: true };").unwrap();

    // Positive: normal script inside plugin_dir succeeds
    let resolved = safe_plugin_entry(&plugin_dir, "main.js").expect("valid entry");
    assert_eq!(resolved, fs::canonicalize(&ok_js).unwrap());

    // Negative: empty, whitespace, absolute paths, .data (and NTFS dot/space variants), ADS, dir, traversal, NUL, backslash
    for bad in [
        "",
        "   ",
        "/etc/passwd",
        "C:/Windows/win.ini",
        r"C:\Windows\win.ini",
        ".data/secret.js",
        "./.data/secret.js",
        ".DATA/secret.js",
        ".data./secret.js",
        ".data /secret.js",
        "sub/.data. /secret.js",
        "main.js.",
        "main.js:stream",
        ".",
        "subdir",
        "../outside/evil.js",
        "main.js\0.js",
        r"subdir\main.js",
    ] {
        assert!(
            safe_plugin_entry(&plugin_dir, bad).is_err(),
            "entry '{bad:?}' must be rejected"
        );
    }

    // Negative: symlink/junction escaping plugin_dir
    let (outside_guard, outside_rel) =
        create_escape_link(&plugin_dir, "escape_out.js", &outside_dir, &outside_js);
    let err_out = safe_plugin_entry(&plugin_dir, &outside_rel)
        .expect_err("symlink/junction outside plugin_dir must fail");
    assert!(err_out.contains("安全拦截"), "got: {err_out}");
    drop(outside_guard);

    // Negative: symlink/junction pointing into .data inside plugin_dir
    let (data_guard, data_rel) =
        create_escape_link(&plugin_dir, "sneaky_data.js", &dot_data, &secret_js);
    let err_data = safe_plugin_entry(&plugin_dir, &data_rel)
        .expect_err("symlink/junction pointing to .data must fail");
    assert!(err_data.contains("安全拦截"), "got: {err_data}");
    drop(data_guard);

    let _ = fs::remove_dir_all(&base);
}

#[tokio::test]
async fn plugin_http_client_strips_auth_on_cross_origin_302_and_blocks_disallowed_hosts() {
    let client = PluginHttpClient::new();

    // Wildcard domain matching boundaries
    let wild_perms = vec!["http:*.example.com".to_string()];
    assert!(validate_url_permission(&wild_perms, "http", "https://example.com/a", &["http", "https"]).is_ok());
    assert!(validate_url_permission(&wild_perms, "http", "https://sub.example.com/a", &["http", "https"]).is_ok());
    assert!(validate_url_permission(&wild_perms, "http", "https://notexample.com/a", &["http", "https"]).is_err());
    assert!(validate_url_permission(&wild_perms, "http", "ftp://example.com/a", &["http", "https"]).is_err());

    // Target server B (different port => cross-origin relative to server A)
    let b_seen_raw = Arc::new(Mutex::new(Vec::<String>::new()));
    let b_seen_c = b_seen_raw.clone();
    let listener_b = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let port_b = listener_b.local_addr().unwrap().port();
    let srv_b = tokio::spawn(async move {
        if let Ok((mut sock, _)) = listener_b.accept().await {
            let mut buf = vec![0u8; 4096];
            let n = sock.read(&mut buf).await.unwrap_or(0);
            b_seen_c
                .lock()
                .unwrap()
                .push(String::from_utf8_lossy(&buf[..n]).to_string());
            let body = "reached-b";
            let resp = format!(
                "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                body.len(),
                body
            );
            let _ = sock.write_all(resp.as_bytes()).await;
        }
    });

    // Server A: /cross -> 302 to port_b; /same -> 302 to /final; /final -> 200 echoing auth presence
    let a_final_raw = Arc::new(Mutex::new(Vec::<String>::new()));
    let a_final_c = a_final_raw.clone();
    let listener_a = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let port_a = listener_a.local_addr().unwrap().port();
    let srv_a = tokio::spawn(async move {
        for _ in 0..3 {
            let Ok((mut sock, _)) = listener_a.accept().await else {
                break;
            };
            let mut buf = vec![0u8; 4096];
            let n = sock.read(&mut buf).await.unwrap_or(0);
            let raw = String::from_utf8_lossy(&buf[..n]).to_string();
            let first_line = raw.lines().next().unwrap_or("");
            let resp = if first_line.contains(" /cross ") {
                format!(
                    "HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:{port_b}/target\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                )
            } else if first_line.contains(" /same ") {
                "HTTP/1.1 302 Found\r\nLocation: /final\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    .to_string()
            } else {
                a_final_c.lock().unwrap().push(raw);
                "HTTP/1.1 200 OK\r\nContent-Length: 7\r\nConnection: close\r\n\r\nsame-ok"
                    .to_string()
            };
            let _ = sock.write_all(resp.as_bytes()).await;
        }
    });

    let perms = vec!["http:127.0.0.1".to_string()];

    // 1. Cross-origin 302: strips Authorization & Cookie, converts POST -> GET, preserves X-Custom
    let cross_req = json!({
        "url": format!("http://127.0.0.1:{port_a}/cross"),
        "method": "POST",
        "body": "secret-post-body",
        "headers": {
            "Authorization": "Bearer super-secret",
            "Cookie": "mio_session=leakme",
            "X-Custom": "safe-hdr"
        }
    })
    .to_string();
    let cross_resp = client.execute_json(&perms, &cross_req, None).await.unwrap();
    assert!(cross_resp.ok);
    assert_eq!(cross_resp.status, 200);
    assert_eq!(cross_resp.body, "reached-b");

    let captured_b = b_seen_raw.lock().unwrap().clone();
    assert_eq!(captured_b.len(), 1);
    let b_low = captured_b[0].to_ascii_lowercase();
    assert!(captured_b[0].starts_with("GET /target "), "302 must switch POST to GET: {}", captured_b[0]);
    assert!(b_low.contains("x-custom: safe-hdr"));
    assert!(
        !b_low.contains("authorization:") && !b_low.contains("super-secret"),
        "cross-origin 302 MUST strip Authorization: {}",
        captured_b[0]
    );
    assert!(
        !b_low.contains("cookie:") && !b_low.contains("leakme"),
        "cross-origin 302 MUST strip Cookie: {}",
        captured_b[0]
    );

    // 2. Same-origin 302: preserves Authorization
    let same_req = json!({
        "url": format!("http://127.0.0.1:{port_a}/same"),
        "method": "GET",
        "headers": { "Authorization": "Bearer stay-same-origin" }
    })
    .to_string();
    let same_resp = client.execute_json(&perms, &same_req, None).await.unwrap();
    assert_eq!(same_resp.body, "same-ok");
    let captured_a = a_final_raw.lock().unwrap().clone();
    assert_eq!(captured_a.len(), 1);
    assert!(
        captured_a[0].to_ascii_lowercase().contains("authorization: bearer stay-same-origin"),
        "same-origin 302 must keep Authorization: {}",
        captured_a[0]
    );

    // 3. Non-allowlisted host blocked BEFORE any TCP connection
    let blocked_hits = Arc::new(AtomicUsize::new(0));
    let blocked_hits_c = blocked_hits.clone();
    let listener_c = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let port_c = listener_c.local_addr().unwrap().port();
    let srv_c = tokio::spawn(async move {
        if let Ok((_sock, _)) = listener_c.accept().await {
            blocked_hits_c.fetch_add(1, Ordering::SeqCst);
        }
    });
    let restricted_perms = vec!["http:api.allowed.example".to_string()];
    let blocked_req = json!({
        "url": format!("http://127.0.0.1:{port_c}/secret"),
        "method": "GET"
    })
    .to_string();
    let blocked_err = client
        .execute_json(&restricted_perms, &blocked_req, None)
        .await
        .expect_err("non-allowlisted host must be blocked");
    assert!(blocked_err.contains("白名单"), "got: {blocked_err}");
    assert_eq!(blocked_hits.load(Ordering::SeqCst), 0);

    srv_c.abort();
    let _ = srv_a.await;
    let _ = srv_b.await;
}

#[tokio::test]
async fn plugin_http_client_enforces_text_and_binary_response_caps() {
    let client = PluginHttpClient::new();
    let perms = vec!["http:127.0.0.1".to_string()];

    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let port = listener.local_addr().unwrap().port();
    let srv = tokio::spawn(async move {
        for _ in 0..3 {
            let Ok((mut sock, _)) = listener.accept().await else {
                break;
            };
            let mut buf = vec![0u8; 2048];
            let n = sock.read(&mut buf).await.unwrap_or(0);
            let raw = String::from_utf8_lossy(&buf[..n]);
            let first = raw.lines().next().unwrap_or("");
            if first.contains(" /big-text ") {
                let total = MAX_HTTP_BODY_BYTES + 4096;
                let hdr = format!(
                    "HTTP/1.1 200 OK\r\nContent-Length: {total}\r\nConnection: close\r\n\r\n"
                );
                let _ = sock.write_all(hdr.as_bytes()).await;
                let chunk = vec![b'A'; 64 * 1024];
                let mut sent = 0;
                while sent < total {
                    let take = (total - sent).min(chunk.len());
                    if sock.write_all(&chunk[..take]).await.is_err() {
                        break;
                    }
                    sent += take;
                }
            } else if first.contains(" /big-bin-hdr ") {
                let huge = 10 * 1024 * 1024 + 1;
                let hdr = format!(
                    "HTTP/1.1 200 OK\r\nContent-Length: {huge}\r\nConnection: close\r\n\r\n"
                );
                let _ = sock.write_all(hdr.as_bytes()).await;
            } else if first.contains(" /small-bin ") {
                let payload = b"\x01\x02\x03\x04";
                let hdr = format!(
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    payload.len()
                );
                let _ = sock.write_all(hdr.as_bytes()).await;
                let _ = sock.write_all(payload).await;
            }
        }
    });

    // 1. Text response exceeding MAX_HTTP_BODY_BYTES (2 MiB) is truncated safely at cap
    let big_text_req = json!({
        "url": format!("http://127.0.0.1:{port}/big-text"),
        "method": "GET"
    })
    .to_string();
    let text_resp = client.execute_json(&perms, &big_text_req, None).await.unwrap();
    assert_eq!(text_resp.body.len(), MAX_HTTP_BODY_BYTES);

    // 2. Binary base64 response exceeding 10 MiB Content-Length is rejected
    let big_bin_req = json!({
        "url": format!("http://127.0.0.1:{port}/big-bin-hdr"),
        "method": "GET",
        "responseType": "base64"
    })
    .to_string();
    let bin_err = client
        .execute_json(&perms, &big_bin_req, None)
        .await
        .expect_err("binary > 10 MiB must be rejected");
    assert!(bin_err.contains("10 MiB") || bin_err.contains("过大"), "got: {bin_err}");

    // 3. Valid small binary response returns exact base64
    let small_bin_req = json!({
        "url": format!("http://127.0.0.1:{port}/small-bin"),
        "method": "GET",
        "responseType": "base64"
    })
    .to_string();
    let small_resp = client.execute_json(&perms, &small_bin_req, None).await.unwrap();
    assert_eq!(small_resp.body, "AQIDBA==");

    let _ = srv.await;
}

#[tokio::test]
async fn plugin_http_client_preserves_body_on_307_308_and_clears_on_302() {
    let client = PluginHttpClient::new();
    let perms = vec!["http:127.0.0.1".to_string()];
    let captured = Arc::new(Mutex::new(Vec::<String>::new()));
    let cap_c = captured.clone();

    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let port = listener.local_addr().unwrap().port();
    let srv = tokio::spawn(async move {
        for _ in 0..8 {
            let Ok((mut sock, _)) = listener.accept().await else {
                break;
            };
            let mut buf = vec![0u8; 4096];
            let n = sock.read(&mut buf).await.unwrap_or(0);
            let raw = String::from_utf8_lossy(&buf[..n]).to_string();
            let first = raw.lines().next().unwrap_or("");
            let resp = if first.contains(" /r307 ") {
                "HTTP/1.1 307 Temporary Redirect\r\nLocation: /dest307\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
            } else if first.contains(" /r308 ") {
                "HTTP/1.1 308 Permanent Redirect\r\nLocation: /dest308\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
            } else if first.contains(" /r302 ") {
                "HTTP/1.1 302 Found\r\nLocation: /dest302\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
            } else if first.contains(" /r303 ") {
                "HTTP/1.1 303 See Other\r\nLocation: /dest303\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
            } else {
                cap_c.lock().unwrap().push(raw);
                "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok"
            };
            let _ = sock.write_all(resp.as_bytes()).await;
        }
    });

    for (path, expected_dest) in [("/r307", "POST /dest307 "), ("/r308", "POST /dest308 ")] {
        let req = json!({
            "url": format!("http://127.0.0.1:{port}{path}"),
            "method": "POST",
            "body": "preserve-me-body"
        })
        .to_string();
        let resp = client.execute_json(&perms, &req, None).await.unwrap();
        assert_eq!(resp.status, 200);
        assert_eq!(resp.body, "ok");
        let last = captured.lock().unwrap().last().cloned().unwrap_or_default();
        assert!(
            last.starts_with(expected_dest) && last.ends_with("preserve-me-body"),
            "307/308 redirect must keep POST and body, got: {last:?}"
        );
    }

    for (path, expected_dest) in [("/r302", "GET /dest302 "), ("/r303", "GET /dest303 ")] {
        let req = json!({
            "url": format!("http://127.0.0.1:{port}{path}"),
            "method": "POST",
            "headers": {
                "Content-Type": "application/json"
            },
            "body": "secret-body"
        })
        .to_string();
        let resp = client.execute_json(&perms, &req, None).await.unwrap();
        assert_eq!(resp.status, 200);
        assert_eq!(resp.body, "ok");
        let last = captured.lock().unwrap().last().cloned().unwrap_or_default();
        let (head, body_part) = last.split_once("\r\n\r\n").unwrap_or((&last, ""));
        let head_lc = head.to_ascii_lowercase();
        assert!(
            last.starts_with(expected_dest),
            "302/303 redirect must switch POST to GET, got: {last:?}"
        );
        assert!(
            !head_lc.contains("content-type:"),
            "302/303 redirect must drop Content-Type, got: {head:?}"
        );
        assert!(
            !head_lc.contains("content-length:"),
            "302/303 redirect must drop Content-Length, got: {head:?}"
        );
        assert!(
            body_part.is_empty() && !last.contains("secret-body"),
            "302/303 redirect must drop request body, got: {last:?}"
        );
    }

    let _ = srv.await;
}
