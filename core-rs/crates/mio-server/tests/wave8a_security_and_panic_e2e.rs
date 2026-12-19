//! Wave 8A 安全与防 XSS 端到端回归测试：
//! 1. `/api/v1/workenvs/{id}/files/raw` 对 HTML/SVG/XML/JS 强制输出 `nosniff` + `default-src 'none'; sandbox` + `application/octet-stream` + `attachment`，同时正常图片可内联；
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
async fn workenv_raw_neutralizes_html_svg_xml_js_xss_while_preserving_safe_inline_media() {
    let srv = FreshServer::open("workenv_raw_xss");
    let (st, created) = srv
        .post("/api/v1/workenvs", json!({ "name": "xss-check-env" }))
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
                &format!("/api/v1/workenvs/{we_id}/files/text"),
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
                    .uri(format!("/api/v1/workenvs/{we_id}/files/raw?path={rel}"))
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
            &format!("/api/v1/workenvs/{we_id}/files/import"),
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
                .uri(format!("/api/v1/workenvs/{we_id}/files/raw?path={png_rel}"))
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
