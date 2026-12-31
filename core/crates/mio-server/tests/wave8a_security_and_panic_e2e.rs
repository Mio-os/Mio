//! Wave 8A 安全与防 XSS 端到端回归测试：
//! 1. `/api/v1/containers/{id}/files/raw` 对 HTML/SVG/XML/JS 强制输出 `nosniff` + `default-src 'none'; sandbox` + `application/octet-stream` + `attachment`，同时正常图片可内联；
//! 2. `/api/v1/plugins/{id}/ui-asset` 输出 `nosniff` + `sandbox allow-scripts allow-forms`（严禁 `allow-same-origin`），并在插件/UI 禁用或请求 `.data` 时拒绝访问。

mod common;

use axum::body::Body;
use axum::http::header::{
    AUTHORIZATION, CONTENT_DISPOSITION, CONTENT_SECURITY_POLICY, CONTENT_TYPE,
    X_CONTENT_TYPE_OPTIONS,
};
use axum::http::{Method, Request, StatusCode};
use base64::Engine;
use common::FreshServer;
use serde_json::json;
use std::io::{Cursor, Write};
use tower::ServiceExt;
use zip::write::SimpleFileOptions;
use zip::ZipWriter;

fn build_test_plugin_zip(id: &str) -> Vec<u8> {
    let mut buf = Cursor::new(Vec::new());
    {
        let mut zw = ZipWriter::new(&mut buf);
        let opts = SimpleFileOptions::default();
        zw.start_file("plugin.json", opts).unwrap();
        zw.write_all(
            serde_json::to_vec_pretty(&json!({
                "$schema": mio_model::AGENT_PLUGINS_SCHEMA_V1,
                "name": "XSS Guard Demo",
                "version": "1.0.0",
                "description": "Plugin UI asset security test"
            }))
            .unwrap()
            .as_slice(),
        )
        .unwrap();
        zw.start_file("com.mine.mio/extension.json", opts).unwrap();
        zw.write_all(
            serde_json::to_vec_pretty(&json!({
                "id": id,
                "entry": "main.js",
                "ui": { "entry": "ui/index.html" },
                "permissions": []
            }))
            .unwrap()
            .as_slice(),
        )
        .unwrap();
        zw.start_file("com.mine.mio/main.js", opts).unwrap();
        zw.write_all(b"module.exports = { ping: () => 'pong' };")
            .unwrap();
        zw.start_file("com.mine.mio/ui/index.html", opts).unwrap();
        zw.write_all(b"<html><body><h1>Sandboxed Plugin UI</h1></body></html>")
            .unwrap();
        zw.finish().unwrap();
    }
    buf.into_inner()
}

#[tokio::test]
async fn container_raw_neutralizes_html_svg_xml_js_xss_while_preserving_safe_inline_media() {
    let srv = FreshServer::open_with_linux_container("container_raw_xss");
    let (st, created) = srv
        .post("/api/v1/containers", json!({ "name": "xss-check-env" }))
        .await;
    assert_eq!(st, StatusCode::CREATED);
    let we_id = created["id"].as_str().unwrap().to_string();

    // 写入可执行脚本/PDF/未知二进制载体 + 一张安全 PNG 图片
    for (rel, content) in [
        ("evil.html", "<html><script>alert(document.cookie)</script></html>"),
        ("evil.svg", "<svg xmlns='http://www.w3.org/2000/svg' onload='alert(1)'/>"),
        ("evil.xml", "<?xml version='1.0'?><x/>"),
        ("evil.js", "fetch('/api/v1/providers')"),
        ("evil.pdf", "%PDF-1.7\n1 0 obj<<>>endobj"),
        ("payload.bin", "raw-binary-fallback"),
    ] {
        let (wst, _) = srv
            .put(
                &format!("/api/v1/containers/{we_id}/files/text"),
                json!({ "relPath": rel, "content": content, "encodingName": "UTF-8" }),
            )
            .await;
        assert_eq!(wst, StatusCode::OK);

        let resp = srv
            .app
            .clone()
            .oneshot(
                Request::builder()
                    .method(Method::GET)
                    .uri(format!("/api/v1/containers/{we_id}/files/raw?path={rel}"))
                    .header(AUTHORIZATION, format!("Bearer {}", srv.token))
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(resp.status(), StatusCode::OK);
        assert_eq!(
            resp.headers().get(CONTENT_TYPE).and_then(|v| v.to_str().ok()),
            Some("application/octet-stream"),
            "{rel} must downgrade Content-Type"
        );
        assert_eq!(
            resp.headers()
                .get(CONTENT_DISPOSITION)
                .and_then(|v| v.to_str().ok()),
            Some("attachment"),
            "{rel} must force Content-Disposition: attachment"
        );
        assert_eq!(
            resp.headers()
                .get(X_CONTENT_TYPE_OPTIONS)
                .and_then(|v| v.to_str().ok()),
            Some("nosniff")
        );
        assert_eq!(
            resp.headers()
                .get(CONTENT_SECURITY_POLICY)
                .and_then(|v| v.to_str().ok()),
            Some("default-src 'none'; sandbox")
        );
    }

    // 正例：PNG 图片保留 image/png 内联展示，同时仍强制 nosniff + sandbox CSP
    let png_b64 = base64::engine::general_purpose::STANDARD.encode(b"\x89PNG\r\n\x1a\n123456");
    let (ist, imp) = srv
        .post(
            &format!("/api/v1/containers/{we_id}/files/import"),
            json!({ "relDir": "", "name": "ok.png", "base64": png_b64 }),
        )
        .await;
    assert_eq!(ist, StatusCode::OK);
    let png_rel = imp["value"].as_str().unwrap();

    let png_resp = srv
        .app
        .clone()
        .oneshot(
            Request::builder()
                .method(Method::GET)
                .uri(format!("/api/v1/containers/{we_id}/files/raw?path={png_rel}"))
                .header(AUTHORIZATION, format!("Bearer {}", srv.token))
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(png_resp.status(), StatusCode::OK);
    assert_eq!(
        png_resp
            .headers()
            .get(CONTENT_TYPE)
            .and_then(|v| v.to_str().ok()),
        Some("image/png")
    );
    assert!(png_resp.headers().get(CONTENT_DISPOSITION).is_none());
    assert_eq!(
        png_resp
            .headers()
            .get(X_CONTENT_TYPE_OPTIONS)
            .and_then(|v| v.to_str().ok()),
        Some("nosniff")
    );
    assert_eq!(
        png_resp
            .headers()
            .get(CONTENT_SECURITY_POLICY)
            .and_then(|v| v.to_str().ok()),
        Some("default-src 'none'; sandbox")
    );
}

#[tokio::test]
async fn plugin_ui_asset_emits_opaque_sandbox_csp_blocks_disabled_plugins_and_dot_data() {
    let srv = FreshServer::open("plugin_ui_csp");
    let pid = "csp-demo";
    let zip_bytes = build_test_plugin_zip(pid);

    let (st, stg_bytes) = srv
        .send_bytes(
            Method::POST,
            "/api/v1/plugins/stage-zip",
            "application/zip",
            zip_bytes,
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let staged: serde_json::Value = serde_json::from_slice(&stg_bytes).unwrap();
    let (st, _) = srv
        .post(
            "/api/v1/plugins/install",
            json!({
                "stagingPath": staged["stagingPath"],
                "confirmHighRisk": false,
                "removeSource": true
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    // 在插件目录内放入私有 .data 文件用于反例测试
    let plugin_data = srv.dir.join("plugins").join(pid).join(".data");
    std::fs::create_dir_all(&plugin_data).unwrap();
    std::fs::write(plugin_data.join("secret.json"), r#"{"secret":true}"#).unwrap();

    // 正例：启用态读取 UI 资产必须带 nosniff + sandbox CSP（严禁 allow-same-origin）
    let ok_resp = srv
        .app
        .clone()
        .oneshot(
            Request::builder()
                .method(Method::GET)
                .uri(format!("/api/v1/plugins/{pid}/ui-asset?path=ui/index.html"))
                .header(AUTHORIZATION, format!("Bearer {}", srv.token))
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(ok_resp.status(), StatusCode::OK);
    assert_eq!(
        ok_resp
            .headers()
            .get(CONTENT_TYPE)
            .and_then(|v| v.to_str().ok()),
        Some("text/html; charset=utf-8")
    );
    assert_eq!(
        ok_resp
            .headers()
            .get(X_CONTENT_TYPE_OPTIONS)
            .and_then(|v| v.to_str().ok()),
        Some("nosniff")
    );
    let csp = ok_resp
        .headers()
        .get(CONTENT_SECURITY_POLICY)
        .and_then(|v| v.to_str().ok())
        .expect("CSP header must be present");
    assert_eq!(csp, "sandbox allow-scripts allow-forms");
    assert!(!csp.contains("allow-same-origin"));

    // 反例 1：拒绝 .data 私有目录
    let dot_data_resp = srv
        .app
        .clone()
        .oneshot(
            Request::builder()
                .method(Method::GET)
                .uri(format!("/api/v1/plugins/{pid}/ui-asset?path=.data/secret.json"))
                .header(AUTHORIZATION, format!("Bearer {}", srv.token))
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert!(
        dot_data_resp.status() == StatusCode::NOT_FOUND
            || dot_data_resp.status() == StatusCode::FORBIDDEN,
        "unexpected status for .data access: {:?}",
        dot_data_resp.status()
    );

    // 反例 1b：启用态请求不存在且文件名包含“已禁用”的资源，必须准确返回 404 而非误判 403
    let missing_zh_resp = srv
        .app
        .clone()
        .oneshot(
            Request::builder()
                .method(Method::GET)
                .uri(format!(
                    "/api/v1/plugins/{pid}/ui-asset?path=%E5%B7%B2%E7%A6%81%E7%94%A8.html"
                ))
                .header(AUTHORIZATION, format!("Bearer {}", srv.token))
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(missing_zh_resp.status(), StatusCode::NOT_FOUND);

    // 反例 2：禁用插件 UI 后必须返回 403 Forbidden
    let (st, _) = srv
        .patch(
            &format!("/api/v1/plugins/{pid}/ui-enabled"),
            json!({ "enabled": false }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let ui_off_resp = srv
        .app
        .clone()
        .oneshot(
            Request::builder()
                .method(Method::GET)
                .uri(format!("/api/v1/plugins/{pid}/ui-asset?path=ui/index.html"))
                .header(AUTHORIZATION, format!("Bearer {}", srv.token))
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(ui_off_resp.status(), StatusCode::FORBIDDEN);

    // 反例 3：重新开启 UI 但禁用插件整体后仍返回 403 Forbidden，且大小写/尾部点/空格变体绝不能返回 200 OK
    let (st, _) = srv
        .patch(
            &format!("/api/v1/plugins/{pid}/ui-enabled"),
            json!({ "enabled": true }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .patch(
            &format!("/api/v1/plugins/{pid}/enabled"),
            json!({ "enabled": false }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let disabled_resp = srv
        .app
        .clone()
        .oneshot(
            Request::builder()
                .method(Method::GET)
                .uri(format!("/api/v1/plugins/{pid}/ui-asset?path=ui/index.html"))
                .header(AUTHORIZATION, format!("Bearer {}", srv.token))
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(disabled_resp.status(), StatusCode::FORBIDDEN);

    for bypass_id in ["CSP-DEMO", "csp-demo.", "csp-demo%20"] {
        let bypass_resp = srv
            .app
            .clone()
            .oneshot(
                Request::builder()
                    .method(Method::GET)
                    .uri(format!(
                        "/api/v1/plugins/{bypass_id}/ui-asset?path=ui/index.html"
                    ))
                    .header(AUTHORIZATION, format!("Bearer {}", srv.token))
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_ne!(
            bypass_resp.status(),
            StatusCode::OK,
            "disabled plugin bypass via '{bypass_id}' must never return 200 OK"
        );
        assert!(
            bypass_resp.status() == StatusCode::NOT_FOUND
                || bypass_resp.status() == StatusCode::FORBIDDEN,
            "unexpected status for '{bypass_id}': {:?}",
            bypass_resp.status()
        );
    }
}

#[tokio::test]
async fn avatar_and_export_endpoints_emit_strict_security_headers_and_neutralize_html_payload() {
    // 覆盖独立非 Sidecar 模式，确保公开锁屏端点 `/api/v1/auth/lock-avatar` 正常启用并受安全头校验
    let mut srv = FreshServer::open_with_linux_container("raw_asset_headers");
    srv.app = mio_server::build_router_with_web(
        srv.state.clone(),
        mio_server::web_auth::WebRuntimeConfig::default(),
    );

    // 1. 正例：PNG / JPEG / GIF87a / GIF89a / WEBP 魔数精准识别并附带 nosniff + sandbox CSP，不加 attachment
    let valid_cases: &[(&str, &[u8], &str)] = &[
        ("png", b"\x89PNG\r\n\x1a\n1234", "image/png"),
        ("jpeg", b"\xFF\xD8\xFF\xE0\x00\x10JFIF", "image/jpeg"),
        ("gif87a", b"GIF87a\x01\x00\x01\x00", "image/gif"),
        ("gif89a", b"GIF89a\x01\x00\x01\x00", "image/gif"),
        ("webp", b"RIFF\x10\x00\x00\x00WEBPVP8 ", "image/webp"),
    ];
    for (label, payload, expected_mime) in valid_cases {
        let (ust, _) = srv
            .send_bytes(
                Method::POST,
                "/api/v1/user-profile/avatar",
                "application/octet-stream",
                payload.to_vec(),
            )
            .await;
        assert_eq!(ust, StatusCode::OK, "upload {label} must succeed");

        for (uri, with_auth) in [
            ("/api/v1/user-profile/avatar", true),
            ("/api/v1/auth/lock-avatar", false),
        ] {
            let mut req_builder = Request::builder().method(Method::GET).uri(uri);
            if with_auth {
                req_builder = req_builder.header(AUTHORIZATION, format!("Bearer {}", srv.token));
            }
            let resp = srv
                .app
                .clone()
                .oneshot(req_builder.body(Body::empty()).unwrap())
                .await
                .unwrap();
            assert_eq!(resp.status(), StatusCode::OK, "{uri} ({label})");
            assert_eq!(
                resp.headers().get(CONTENT_TYPE).and_then(|v| v.to_str().ok()),
                Some(*expected_mime),
                "{uri} ({label}) must serve exact image MIME"
            );
            assert!(
                resp.headers().get(CONTENT_DISPOSITION).is_none(),
                "{uri} ({label}) valid image must stay inline"
            );
            assert_eq!(
                resp.headers()
                    .get(X_CONTENT_TYPE_OPTIONS)
                    .and_then(|v| v.to_str().ok()),
                Some("nosniff")
            );
            assert_eq!(
                resp.headers()
                    .get(CONTENT_SECURITY_POLICY)
                    .and_then(|v| v.to_str().ok()),
                Some("default-src 'none'; sandbox")
            );
        }
    }

    // 2. 反例：HTML / SVG / 截断 4 字节 PNG / 伪造前缀载荷一律中和为 application/octet-stream + attachment + nosniff + sandbox CSP
    let hostile_cases: &[(&str, &[u8])] = &[
        ("html", b"<!doctype html><html><script>alert(1)</script></html>"),
        ("svg", b"<svg xmlns='http://www.w3.org/2000/svg' onload='alert(1)'/>"),
        ("truncated_png_4b", b"\x89PNG<html><script>alert(1)</script></html>"),
        ("fake_gif", b"GIF8xx<html>not-a-gif</html>"),
        ("riff_non_webp", b"RIFF\x10\x00\x00\x00WAVEfmt "),
    ];
    for (label, payload) in hostile_cases {
        let (ust, _) = srv
            .send_bytes(
                Method::POST,
                "/api/v1/user-profile/avatar",
                "application/octet-stream",
                payload.to_vec(),
            )
            .await;
        assert_eq!(ust, StatusCode::OK, "upload {label} payload");

        for (uri, with_auth) in [
            ("/api/v1/user-profile/avatar", true),
            ("/api/v1/auth/lock-avatar", false),
        ] {
            let mut req_builder = Request::builder().method(Method::GET).uri(uri);
            if with_auth {
                req_builder = req_builder.header(AUTHORIZATION, format!("Bearer {}", srv.token));
            }
            let resp = srv
                .app
                .clone()
                .oneshot(req_builder.body(Body::empty()).unwrap())
                .await
                .unwrap();
            assert_eq!(resp.status(), StatusCode::OK, "{uri} ({label})");
            assert_eq!(
                resp.headers().get(CONTENT_TYPE).and_then(|v| v.to_str().ok()),
                Some("application/octet-stream"),
                "{uri} ({label}) must downgrade non-image payload"
            );
            assert_eq!(
                resp.headers()
                    .get(CONTENT_DISPOSITION)
                    .and_then(|v| v.to_str().ok()),
                Some("attachment"),
                "{uri} ({label}) must force Content-Disposition: attachment"
            );
            assert_eq!(
                resp.headers()
                    .get(X_CONTENT_TYPE_OPTIONS)
                    .and_then(|v| v.to_str().ok()),
                Some("nosniff")
            );
            assert_eq!(
                resp.headers()
                    .get(CONTENT_SECURITY_POLICY)
                    .and_then(|v| v.to_str().ok()),
                Some("default-src 'none'; sandbox")
            );
        }
    }

    // 3. Container ZIP 导出与 Backup 导出必须带 nosniff + Content-Disposition: attachment
    let (st, created) = srv
        .post("/api/v1/containers", json!({ "name": "export-hdr-env" }))
        .await;
    assert_eq!(st, StatusCode::CREATED);
    let we_id = created["id"].as_str().unwrap();
    let zip_resp = srv
        .app
        .clone()
        .oneshot(
            Request::builder()
                .method(Method::GET)
                .uri(format!("/api/v1/containers/{we_id}/export-zip"))
                .header(AUTHORIZATION, format!("Bearer {}", srv.token))
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(zip_resp.status(), StatusCode::OK);
    assert_eq!(
        zip_resp
            .headers()
            .get(X_CONTENT_TYPE_OPTIONS)
            .and_then(|v| v.to_str().ok()),
        Some("nosniff")
    );
    assert_eq!(
        zip_resp
            .headers()
            .get(CONTENT_DISPOSITION)
            .and_then(|v| v.to_str().ok()),
        Some("attachment")
    );

    let backup_resp = srv
        .app
        .clone()
        .oneshot(
            Request::builder()
                .method(Method::POST)
                .uri("/api/v1/backup/export")
                .header(AUTHORIZATION, format!("Bearer {}", srv.token))
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(backup_resp.status(), StatusCode::OK);
    assert_eq!(
        backup_resp
            .headers()
            .get(X_CONTENT_TYPE_OPTIONS)
            .and_then(|v| v.to_str().ok()),
        Some("nosniff")
    );
    assert_eq!(
        backup_resp
            .headers()
            .get(CONTENT_DISPOSITION)
            .and_then(|v| v.to_str().ok()),
        Some("attachment")
    );
}

#[tokio::test]
async fn avatar_and_assistant_asset_enforce_10mib_413_magic_check_and_unc_403() {
    let srv = FreshServer::open("avatar_assistant_hardening");
    let oversized = vec![0x89u8; mio_kernel::MAX_AVATAR_BYTES + 1];

    // 1. >10 MiB 上传在用户头像与助手资产两端均返回 413 PAYLOAD_TOO_LARGE
    for uri in [
        "/api/v1/user-profile/avatar",
        "/api/v1/assistants/a-hard/asset/avatar?ext=png",
    ] {
        let resp = srv
            .app
            .clone()
            .oneshot(
                Request::builder()
                    .method(Method::POST)
                    .uri(uri)
                    .header(AUTHORIZATION, format!("Bearer {}", srv.token))
                    .header(CONTENT_TYPE, "application/octet-stream")
                    .body(Body::from(oversized.clone()))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(
            resp.status(),
            StatusCode::PAYLOAD_TOO_LARGE,
            "{uri} must reject >10 MiB with 413"
        );
    }

    // 2. 助手头像上传 HTML/?ext=jpg 与截断 4 字节 PNG/?ext=png 均被魔数检测降级为 attachment
    let (st, _) = srv
        .put(
            "/api/v1/assistants/a-hard",
            json!({ "id": "a-hard", "name": "Hardened", "avatar": "" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    for (ext, payload) in [
        ("jpg", b"<html><script>alert(1)</script></html>".as_slice()),
        ("png", b"\x89PNG<html><script>alert(1)</script></html>".as_slice()),
    ] {
        let (ust, up_bytes) = srv
            .send_bytes(
                Method::POST,
                &format!("/api/v1/assistants/a-hard/asset/avatar?ext={ext}"),
                "application/octet-stream",
                payload.to_vec(),
            )
            .await;
        assert_eq!(ust, StatusCode::OK);
        let up_json: serde_json::Value = serde_json::from_slice(&up_bytes).unwrap();
        let path = up_json["name"].as_str().unwrap();
        let (pst, _) = srv
            .put(
                "/api/v1/assistants/a-hard",
                json!({ "id": "a-hard", "name": "Hardened", "avatar": path }),
            )
            .await;
        assert_eq!(pst, StatusCode::OK);

        let resp = srv
            .app
            .clone()
            .oneshot(
                Request::builder()
                    .method(Method::GET)
                    .uri("/api/v1/assistants/a-hard/asset/avatar")
                    .header(AUTHORIZATION, format!("Bearer {}", srv.token))
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(resp.status(), StatusCode::OK);
        assert_eq!(
            resp.headers().get(CONTENT_TYPE).and_then(|v| v.to_str().ok()),
            Some("application/octet-stream")
        );
        assert_eq!(
            resp.headers()
                .get(CONTENT_DISPOSITION)
                .and_then(|v| v.to_str().ok()),
            Some("attachment")
        );
        assert_eq!(
            resp.headers()
                .get(X_CONTENT_TYPE_OPTIONS)
                .and_then(|v| v.to_str().ok()),
            Some("nosniff")
        );
        assert_eq!(
            resp.headers()
                .get(CONTENT_SECURITY_POLICY)
                .and_then(|v| v.to_str().ok()),
            Some("default-src 'none'; sandbox")
        );
    }

    // 3. 正例：完整 8 字节 PNG 助手头像内联放行并带 nosniff + sandbox CSP
    let (ust, up_bytes) = srv
        .send_bytes(
            Method::POST,
            "/api/v1/assistants/a-hard/asset/avatar?ext=png",
            "image/png",
            b"\x89PNG\r\n\x1a\nvalid-png-body".to_vec(),
        )
        .await;
    assert_eq!(ust, StatusCode::OK);
    let ok_path = serde_json::from_slice::<serde_json::Value>(&up_bytes).unwrap()["name"]
        .as_str()
        .unwrap()
        .to_string();
    let (pst, _) = srv
        .put(
            "/api/v1/assistants/a-hard",
            json!({ "id": "a-hard", "name": "Hardened", "avatar": ok_path }),
        )
        .await;
    assert_eq!(pst, StatusCode::OK);
    let ok_resp = srv
        .app
        .clone()
        .oneshot(
            Request::builder()
                .method(Method::GET)
                .uri("/api/v1/assistants/a-hard/asset/avatar")
                .header(AUTHORIZATION, format!("Bearer {}", srv.token))
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(ok_resp.status(), StatusCode::OK);
    assert_eq!(
        ok_resp.headers().get(CONTENT_TYPE).and_then(|v| v.to_str().ok()),
        Some("image/png")
    );
    assert!(ok_resp.headers().get(CONTENT_DISPOSITION).is_none());

    // 4. 磁盘直接植入 >10 MiB 助手头像文件 -> GET 有界读取返回 413
    let giant = srv.dir.join("assistant_assets").join("a-hard_giant.png");
    std::fs::create_dir_all(giant.parent().unwrap()).unwrap();
    std::fs::write(&giant, &oversized).unwrap();
    let (pst, _) = srv
        .put(
            "/api/v1/assistants/a-hard",
            json!({ "id": "a-hard", "name": "Hardened", "avatar": giant.to_string_lossy() }),
        )
        .await;
    assert_eq!(pst, StatusCode::OK);
    let giant_resp = srv
        .app
        .clone()
        .oneshot(
            Request::builder()
                .method(Method::GET)
                .uri("/api/v1/assistants/a-hard/asset/avatar")
                .header(AUTHORIZATION, format!("Bearer {}", srv.token))
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(giant_resp.status(), StatusCode::PAYLOAD_TOO_LARGE);

    // 5. Windows UNC / file://// 路径在 canonicalize 前直接返回 403 FORBIDDEN（零 SMB 出站）
    for unc in [
        r"\\attacker\share\a.png",
        "//attacker/share/a.png",
        "file:////attacker/share/a.png",
    ] {
        let (pst, _) = srv
            .put(
                "/api/v1/assistants/a-hard",
                json!({ "id": "a-hard", "name": "Hardened", "avatar": unc }),
            )
            .await;
        assert_eq!(pst, StatusCode::OK);
        let unc_resp = srv
            .app
            .clone()
            .oneshot(
                Request::builder()
                    .method(Method::GET)
                    .uri("/api/v1/assistants/a-hard/asset/avatar")
                    .header(AUTHORIZATION, format!("Bearer {}", srv.token))
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(
            unc_resp.status(),
            StatusCode::FORBIDDEN,
            "UNC path '{unc}' must return 403 immediately"
        );
    }
}
