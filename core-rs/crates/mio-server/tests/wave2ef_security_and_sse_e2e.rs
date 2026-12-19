//! Wave 2E / 2F 安全与 SSE 端到端回归测试：
//! 1. `/api/v1/files/*` 严禁读取 `media/`、`creation/` 等资产目录内的凭据与内部索引文件（404）
//! 2. `/api/v1/media/content` 防同源 Stored XSS（`nosniff` + `CSP sandbox` + 非白名单降级 `attachment`）
//! 3. `/api/v1/backup/*` 并发导出/导入返回 409 Conflict 且中途断开响应流不泄漏临时 ZIP 文件
//! 4. `/api/v1/events` 与 `/api/v1/sessions/{id}/stream` 在环形缓冲滞后 `Lagged` 后永不发送倒退 `seq`

mod common;

use axum::body::Body;
use axum::http::header::{
    AUTHORIZATION, CONTENT_DISPOSITION, CONTENT_SECURITY_POLICY, CONTENT_TYPE,
    X_CONTENT_TYPE_OPTIONS,
};
use axum::http::{Method, Request, StatusCode};
use base64::Engine;
use common::FreshServer;
use futures_util::StreamExt;
use mio_model::{ServerEvent, ServerEventEnvelope};
use serde_json::json;
use std::time::Duration;
use tower::ServiceExt;

fn encode_query_val(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len() * 2);
    for b in raw.bytes() {
        if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~') {
            out.push(b as char);
        } else {
            out.push_str(&format!("%{b:02X}"));
        }
    }
    out
}

async fn read_sse_events_until<F>(
    mut stream: impl futures_util::Stream<Item = Result<axum::body::Bytes, axum::Error>> + Unpin,
    mut done: F,
) -> Vec<(String, Option<String>, serde_json::Value)>
where
    F: FnMut(&[(String, Option<String>, serde_json::Value)]) -> bool,
{
    let mut buf = String::new();
    let mut collected: Vec<(String, Option<String>, serde_json::Value)> = Vec::new();
    let deadline = tokio::time::Instant::now() + Duration::from_secs(5);
    while !done(&collected) {
        let remain = deadline.saturating_duration_since(tokio::time::Instant::now());
        if remain.is_zero() {
            break;
        }
        let next = tokio::time::timeout(remain, stream.next()).await;
        let Ok(Some(Ok(chunk))) = next else {
            break;
        };
        buf.push_str(&String::from_utf8_lossy(&chunk));
        while let Some(idx) = buf.find("\n\n") {
            let block = buf[..idx].to_string();
            buf = buf[idx + 2..].to_string();
            let mut ev_name = String::new();
            let mut ev_id: Option<String> = None;
            let mut data_lines = Vec::new();
            for line in block.lines() {
                if let Some(v) = line.strip_prefix("event:") {
                    ev_name = v.trim().to_string();
                } else if let Some(v) = line.strip_prefix("id:") {
                    ev_id = Some(v.trim().to_string());
                } else if let Some(v) = line.strip_prefix("data:") {
                    data_lines.push(v.trim().to_string());
                }
            }
            if !data_lines.is_empty() {
                let joined = data_lines.join("\n");
                if let Ok(json) = serde_json::from_str::<serde_json::Value>(&joined) {
                    collected.push((ev_name, ev_id, json));
                    if done(&collected) {
                        break;
                    }
                }
            }
        }
    }
    collected
}

#[tokio::test]
async fn files_routes_block_internal_credential_and_metadata_files() {
    let srv = FreshServer::open("files_deny_meta");
    let media_dir = srv.dir.join("media");
    let creation_dir = srv.dir.join("creation");
    let attach_dir = srv.dir.join("attachments");
    std::fs::create_dir_all(&media_dir).unwrap();
    std::fs::create_dir_all(&creation_dir).unwrap();
    std::fs::create_dir_all(&attach_dir).unwrap();

    let r2_settings = media_dir.join("r2_settings.json");
    let media_index = media_dir.join("index.json");
    let comfy_meta = creation_dir.join("comfy_jobs_meta.json");
    let comfy_jobs = creation_dir.join("comfy_jobs.json");
    let key_file = attach_dir.join("secret.key");
    let dpapi_file = attach_dir.join("vault.dpapi");
    let db_file = attach_dir.join("leak.db");
    let db_wal = attach_dir.join("leak.db-wal");
    let db_shm = attach_dir.join("leak.db-shm");
    let tmp_file = attach_dir.join("atomic.tmp");
    let ok_note = attach_dir.join("allowed_note.txt");

    std::fs::write(&r2_settings, r#"{"secret":"enc:v1:top-secret"}"#).unwrap();
    std::fs::write(&media_index, r#"[{"id":"1"}]"#).unwrap();
    std::fs::write(&comfy_meta, r#"{"job1":{"encApiKey":"enc:v1:abc"}}"#).unwrap();
    std::fs::write(&comfy_jobs, r#"[]"#).unwrap();
    std::fs::write(&key_file, "raw-key-material").unwrap();
    std::fs::write(&dpapi_file, "dpapi-blob").unwrap();
    std::fs::write(&db_file, "sqlite").unwrap();
    std::fs::write(&db_wal, "wal").unwrap();
    std::fs::write(&db_shm, "shm").unwrap();
    std::fs::write(&tmp_file, "temp").unwrap();
    std::fs::write(&ok_note, "safe user note").unwrap();

    for denied in [
        &r2_settings,
        &media_index,
        &comfy_meta,
        &comfy_jobs,
        &key_file,
        &dpapi_file,
        &db_file,
        &db_wal,
        &db_shm,
        &tmp_file,
    ] {
        let enc = encode_query_val(&denied.to_string_lossy());
        for ep in ["/api/v1/files/text", "/api/v1/files/raw", "/api/v1/files/stat"] {
            let (st, _) = srv.get(&format!("{ep}?path={enc}")).await;
            assert!(
                st == StatusCode::NOT_FOUND || st == StatusCode::FORBIDDEN,
                "expected 403/404 for {ep} on {:?}, got {st}",
                denied.file_name()
            );
        }
    }

    // 1:1 对齐 JVM RawAssetHeaders.kt：补齐密钥证书 / .env / 内部配置 JSON 与数据库后缀拒绝列表
    for extra_name in [
        "web_auth.json",
        "media-credentials.json",
        "state.json",
        "enabled.json",
        "ui_enabled.json",
        "server_settings.json",
        "mio.db-journal",
        "legacy.sqlite",
        "legacy.sqlite3",
        "server.pem",
        "cert.p12",
        "trust.jks",
        "app.keystore",
        ".env",
        ".env.production",
    ] {
        let p = attach_dir.join(extra_name);
        std::fs::write(&p, "sensitive-secret").unwrap();
        let enc = encode_query_val(&p.to_string_lossy());
        let (st, _) = srv.get(&format!("/api/v1/files/raw?path={enc}")).await;
        assert_eq!(
            st,
            StatusCode::NOT_FOUND,
            "denied internal file {extra_name} must be blocked"
        );
    }

    // 反例：禁止将 data_dir、其上级目录、内部敏感子目录（databases/、plugins/、plugins/.data/）或 UNC 路径注册为 Workspace / Host WorkEnv
    let parent_dir = srv.dir.parent().unwrap();
    let db_dir = srv.dir.join("databases");
    let plugins_dir = srv.dir.join("plugins");
    let plugins_data = plugins_dir.join(".data");
    std::fs::create_dir_all(&plugins_data).unwrap();
    for bad_reg in [
        srv.dir.to_string_lossy().to_string(),
        parent_dir.to_string_lossy().to_string(),
        db_dir.to_string_lossy().to_string(),
        plugins_dir.to_string_lossy().to_string(),
        plugins_data.to_string_lossy().to_string(),
        r"\\attacker\share\ws".to_string(),
    ] {
        let (ws_st, _) = srv
            .post("/api/v1/workspaces", json!({ "name": "EvilWS", "path": bad_reg }))
            .await;
        assert_eq!(ws_st, StatusCode::BAD_REQUEST, "workspace must reject {bad_reg}");
        let (we_st, _) = srv
            .post(
                "/api/v1/workenvs/host",
                json!({ "name": "EvilWE", "hostPath": bad_reg, "directAccess": true }),
            )
            .await;
        assert_eq!(we_st, StatusCode::BAD_REQUEST, "host workenv must reject {bad_reg}");
    }

    // 反例：NTFS Alternate Data Stream (`:`) 必须拒收
    let ads_path = format!("{}:Zone.Identifier", ok_note.to_string_lossy());
    let enc_ads = encode_query_val(&ads_path);
    let (st_ads, _) = srv.get(&format!("/api/v1/files/raw?path={enc_ads}")).await;
    assert_eq!(st_ads, StatusCode::NOT_FOUND);

    // 反例：/api/v1/files/raw 对 .html 与 .svg 必须输出 nosniff + sandbox CSP 并强制降级 attachment（防 Web Cookie 同源 XSS）
    let raw_html = attach_dir.join("xss.html");
    let raw_svg = attach_dir.join("xss.svg");
    std::fs::write(&raw_html, "<html><script>alert(1)</script></html>").unwrap();
    std::fs::write(&raw_svg, "<svg xmlns='http://www.w3.org/2000/svg' onload='alert(1)'/>").unwrap();
    for xss_file in [&raw_html, &raw_svg] {
        let enc = encode_query_val(&xss_file.to_string_lossy());
        for range_hdr in [None, Some("bytes=0-10")] {
            let mut req_b = Request::builder()
                .method(Method::GET)
                .uri(format!("/api/v1/files/raw?path={enc}"))
                .header(AUTHORIZATION, format!("Bearer {}", srv.token));
            if let Some(rh) = range_hdr {
                req_b = req_b.header("Range", rh);
            }
            let resp = srv.app.clone().oneshot(req_b.body(Body::empty()).unwrap()).await.unwrap();
            assert!(
                resp.status() == StatusCode::OK || resp.status() == StatusCode::PARTIAL_CONTENT,
                "unexpected status {:?}",
                resp.status()
            );
            assert_eq!(
                resp.headers().get(CONTENT_TYPE).and_then(|v| v.to_str().ok()),
                Some("application/octet-stream")
            );
            assert_eq!(
                resp.headers().get(CONTENT_DISPOSITION).and_then(|v| v.to_str().ok()),
                Some("attachment")
            );
            assert_eq!(
                resp.headers().get(X_CONTENT_TYPE_OPTIONS).and_then(|v| v.to_str().ok()),
                Some("nosniff")
            );
            assert_eq!(
                resp.headers().get(CONTENT_SECURITY_POLICY).and_then(|v| v.to_str().ok()),
                Some("default-src 'none'; sandbox")
            );
        }
    }

    // 正例：同一目录下的普通文本文件可正常读取
    let enc_ok = encode_query_val(&ok_note.to_string_lossy());
    let (st, body) = srv.get(&format!("/api/v1/files/text?path={enc_ok}")).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(body["text"], "safe user note");
}

#[tokio::test]
async fn media_content_neutralizes_html_and_svg_xss_while_serving_safe_png_inline() {
    let srv = FreshServer::open("media_xss");
    let html_bytes = b"<html><body><script>alert(1)</script></body></html>";
    let svg_bytes = b"<svg xmlns='http://www.w3.org/2000/svg' onload='alert(1)'/>";
    let html_b64 = base64::engine::general_purpose::STANDARD.encode(html_bytes);
    let svg_b64 = base64::engine::general_purpose::STANDARD.encode(svg_bytes);
    let png_b64 = base64::engine::general_purpose::STANDARD
        .encode(b"\x89PNG\r\n\x1a\n0123456789");

    // 1. 上传入口拒绝空载荷与 HTML/SVG/伪装 image/png 载荷
    for (name, mime, b64) in [
        ("empty.png", "image/png", String::new()),
        ("evil.html", "text/html; charset=utf-8", html_b64.clone()),
        ("spoof.png", "image/png", html_b64.clone()),
        ("evil.svg", "image/svg+xml", svg_b64.clone()),
    ] {
        let (st, _) = srv
            .post(
                "/api/v1/media/upload",
                json!({ "name": name, "mime": mime, "base64": b64 }),
            )
            .await;
        assert_eq!(
            st,
            StatusCode::BAD_REQUEST,
            "/media/upload must reject {name} ({mime})"
        );
        let (cst, _) = srv
            .post(
                "/api/v1/media/creations",
                json!({
                    "mime": mime,
                    "base64": b64,
                    "source": { "mode": "SIMPLE", "bindingId": "b1", "origin": "LIBRARY", "prompt": "x" }
                }),
            )
            .await;
        assert_eq!(
            cst,
            StatusCode::BAD_REQUEST,
            "/media/creations must reject {name} ({mime})"
        );
    }

    // 2. 即使磁盘已有历史/伪造 mime: "image/png" 的 HTML/SVG 记录，/media/content 在 200 与 206 下均须嗅探魔数强制降级
    for (name, mime, raw_bytes) in [
        ("evil.html", "text/html; charset=utf-8", html_bytes.as_slice()),
        ("spoof.png", "image/png", html_bytes.as_slice()),
        ("evil.svg", "image/svg+xml", svg_bytes.as_slice()),
        ("evil_vid.svg", "video/svg+xml", svg_bytes.as_slice()),
    ] {
        let entry = srv.state.kernel.media().upload(name, mime, raw_bytes).unwrap();
        let (sst, signed_dto) = srv
            .get(&format!("/api/v1/media/sign?ref={}", entry.reference))
            .await;
        assert_eq!(sst, StatusCode::OK);
        let signed = signed_dto["path"].as_str().unwrap().to_string();

        // 200 OK
        let req = Request::builder()
            .method(Method::GET)
            .uri(&signed)
            .body(Body::empty())
            .unwrap();
        let resp = srv.app.clone().oneshot(req).await.unwrap();
        assert_eq!(resp.status(), StatusCode::OK);
        assert_eq!(
            resp.headers().get(CONTENT_TYPE).and_then(|v| v.to_str().ok()),
            Some("application/octet-stream"),
            "{mime} must be forced to application/octet-stream"
        );
        assert_eq!(
            resp.headers()
                .get(CONTENT_DISPOSITION)
                .and_then(|v| v.to_str().ok()),
            Some("attachment"),
            "{mime} must force Content-Disposition: attachment"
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

        // 206 Partial Content 同样必须强制降级与安全头
        let range_req = Request::builder()
            .method(Method::GET)
            .uri(&signed)
            .header("Range", "bytes=0-5")
            .body(Body::empty())
            .unwrap();
        let range_resp = srv.app.clone().oneshot(range_req).await.unwrap();
        assert_eq!(range_resp.status(), StatusCode::PARTIAL_CONTENT);
        assert_eq!(
            range_resp
                .headers()
                .get(CONTENT_TYPE)
                .and_then(|v| v.to_str().ok()),
            Some("application/octet-stream")
        );
        assert_eq!(
            range_resp
                .headers()
                .get(CONTENT_DISPOSITION)
                .and_then(|v| v.to_str().ok()),
            Some("attachment")
        );
        assert_eq!(
            range_resp
                .headers()
                .get(X_CONTENT_TYPE_OPTIONS)
                .and_then(|v| v.to_str().ok()),
            Some("nosniff")
        );
        assert_eq!(
            range_resp
                .headers()
                .get(CONTENT_SECURITY_POLICY)
                .and_then(|v| v.to_str().ok()),
            Some("default-src 'none'; sandbox")
        );
    }

    // 正例：image/png 可内联展示且仍带 nosniff + sandbox CSP，无 attachment
    let (st, up_png) = srv
        .post(
            "/api/v1/media/upload",
            json!({ "name": "ok.png", "mime": "image/png", "base64": png_b64 }),
        )
        .await;
    assert_eq!(st, StatusCode::CREATED);

    // 跨族 MIME 纠偏：上传合法 PNG 却伪报 video/mp4 时，落盘 MIME 必须回落为实测 image/png
    let (st_x, up_cross) = srv
        .post(
            "/api/v1/media/upload",
            json!({ "name": "cross.png", "mime": "video/mp4", "base64": png_b64 }),
        )
        .await;
    assert_eq!(st_x, StatusCode::CREATED);
    let cross_ref = up_cross["reference"].as_str().unwrap();
    let (st_info, cross_info) = srv
        .get(&format!("/api/v1/media/images/info?ref={cross_ref}"))
        .await;
    assert_eq!(st_info, StatusCode::OK);
    assert_eq!(cross_info["mime"], "image/png");
    let png_signed = up_png["signedPath"].as_str().unwrap().to_string();
    let resp = srv
        .app
        .clone()
        .oneshot(
            Request::builder()
                .method(Method::GET)
                .uri(&png_signed)
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(resp.status(), StatusCode::OK);
    assert_eq!(
        resp.headers().get(CONTENT_TYPE).and_then(|v| v.to_str().ok()),
        Some("image/png")
    );
    assert!(resp.headers().get(CONTENT_DISPOSITION).is_none());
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

#[tokio::test]
async fn backup_returns_409_on_concurrency_and_cleans_temp_zip_on_client_abort() {
    let srv = FreshServer::open("backup_lock_and_raii");

    // 1. 持有 backup_lock 时，并发 export 与 import 必须立即返回 409 Conflict
    let held = srv.state.kernel.backup_lock().clone().lock_owned().await;
    let (st_exp, exp_json) = srv.post_empty("/api/v1/backup/export").await;
    assert_eq!(st_exp, StatusCode::CONFLICT);
    assert_eq!(exp_json["code"], "CONFLICT");

    let (st_imp, imp_bytes) = srv
        .send_bytes(
            Method::POST,
            "/api/v1/backup/import",
            "application/zip",
            b"not-even-read".to_vec(),
        )
        .await;
    assert_eq!(st_imp, StatusCode::CONFLICT);
    let imp_json: serde_json::Value = serde_json::from_slice(&imp_bytes).unwrap();
    assert_eq!(imp_json["code"], "CONFLICT");
    drop(held);

    // 2. 启动导出后只读一帧即主动丢弃响应体（模拟客户端断流），验证 Windows 下不残留 .mio-backup-export-*.zip
    let req = Request::builder()
        .method(Method::POST)
        .uri("/api/v1/backup/export")
        .header(AUTHORIZATION, format!("Bearer {}", srv.token))
        .body(Body::empty())
        .unwrap();
    let resp = srv.app.clone().oneshot(req).await.unwrap();
    assert_eq!(resp.status(), StatusCode::OK);
    let mut stream = resp.into_body().into_data_stream();
    let _first_chunk = stream.next().await;

    // 导出流未结束期间，GuardedBackupFile 必须继续持有 backup_lock（并发导出/导入返回 409 Conflict）
    let (st_busy_exp, _) = srv.post_empty("/api/v1/backup/export").await;
    assert_eq!(
        st_busy_exp,
        StatusCode::CONFLICT,
        "backup lock must stay held while export response stream is open"
    );
    let (st_busy_imp, _) = srv
        .send_bytes(
            Method::POST,
            "/api/v1/backup/import",
            "application/zip",
            b"ignored".to_vec(),
        )
        .await;
    assert_eq!(st_busy_imp, StatusCode::CONFLICT);

    drop(stream);

    // 留出极短窗口等待任何在途 spawn_blocking 读线程完成并触发 GuardedBackupFile drop
    let mut leaked = Vec::new();
    for _ in 0..20 {
        leaked = std::fs::read_dir(&srv.dir)
            .unwrap()
            .filter_map(|e| e.ok())
            .map(|e| e.file_name().to_string_lossy().to_string())
            .filter(|name| name.starts_with(".mio-backup-"))
            .collect();
        if leaked.is_empty() {
            break;
        }
        tokio::time::sleep(Duration::from_millis(25)).await;
    }
    assert!(
        leaked.is_empty(),
        "aborted backup export leaked temp files on disk: {leaked:?}"
    );
    // 流关闭且临时文件清理后，backup_lock 立即释放
    let (st_after, _) = srv.post_empty("/api/v1/backup/export").await;
    assert_eq!(st_after, StatusCode::OK);
}

#[tokio::test]
async fn sse_events_and_session_stream_never_emit_backwards_seq_after_lag() {
    let srv = FreshServer::open("sse_lag_seq");

    // 1. 测试 /api/v1/events 滞后恢复：先打开 SSE，再溢出 1024 槽，再发布新事件
    let req = Request::builder()
        .method(Method::GET)
        .uri("/api/v1/events")
        .header(AUTHORIZATION, format!("Bearer {}", srv.token))
        .body(Body::empty())
        .unwrap();
    let resp = srv.app.clone().oneshot(req).await.unwrap();
    assert_eq!(resp.status(), StatusCode::OK);
    let mut stream = resp.into_body().into_data_stream();

    // 读取初始 heartbeat 帧，确保 rx 已建立
    let init = read_sse_events_until(&mut stream, |ev| !ev.is_empty()).await;
    assert_eq!(init.len(), 1);
    assert_eq!(init[0].0, "heartbeat");

    // 发布 1100 条事件触发 RecvError::Lagged
    for i in 0..1100 {
        srv.state
            .event_bus
            .invalidate("sessions", Some(format!("s-{i}")));
    }

    // 读取滞后触发后的 Invalidate(ALL) 帧
    let after_lag = read_sse_events_until(&mut stream, |ev| {
        ev.iter().any(|(name, _, _)| name == "event")
    })
    .await;
    let inv_frame = after_lag
        .iter()
        .find(|(name, _, _)| name == "event")
        .expect("should emit Invalidate(ALL) on lag");
    let inv_env: ServerEventEnvelope = serde_json::from_value(inv_frame.2.clone()).unwrap();
    assert!(
        inv_env.seq >= 1100,
        "invalidate seq should be >= 1100, got {}",
        inv_env.seq
    );
    assert!(matches!(
        inv_env.event,
        ServerEvent::Invalidate { ref scope, .. } if scope == "all"
    ));

    // 再发布两条新事件，校验后续所有 seq 严格递增（绝不倒退到旧缓冲 seq）
    let e_next1 = srv.state.event_bus.invalidate("sessions", Some("fresh-1".into()));
    let e_next2 = srv.state.event_bus.invalidate("sessions", Some("fresh-2".into()));
    let next_frames = read_sse_events_until(&mut stream, |ev| {
        ev.iter().filter(|(name, _, _)| name == "event").count() >= 2
    })
    .await;
    let seqs: Vec<i64> = next_frames
        .iter()
        .filter(|(name, _, _)| name == "event")
        .map(|(_, _, v)| v["seq"].as_i64().unwrap())
        .collect();
    assert_eq!(seqs, vec![e_next1.seq, e_next2.seq]);
    assert!(seqs[0] > inv_env.seq);
    assert!(seqs[1] > seqs[0]);

    // 2. 测试 /api/v1/sessions/{id}/stream 滞后恢复
    let sid = "sess-lag-1";
    let s_req = Request::builder()
        .method(Method::GET)
        .uri(format!("/api/v1/sessions/{sid}/stream"))
        .header(AUTHORIZATION, format!("Bearer {}", srv.token))
        .body(Body::empty())
        .unwrap();
    let s_resp = srv.app.clone().oneshot(s_req).await.unwrap();
    assert_eq!(s_resp.status(), StatusCode::OK);
    let mut s_stream = s_resp.into_body().into_data_stream();

    let s_init = read_sse_events_until(&mut s_stream, |ev| !ev.is_empty()).await;
    assert_eq!(s_init[0].0, "session");

    // 灌入 1100 条混合事件触发 Lagged（含目标 session 事件，确保旧队列内含旧 seq 的目标事件不会被倒退回放）
    for _ in 0..1100 {
        srv.state
            .event_bus
            .invalidate("messages", Some(sid.to_string()));
    }

    let s_lag = read_sse_events_until(&mut s_stream, |ev| {
        ev.iter().any(|(name, _, _)| name == "session")
    })
    .await;
    let snap_env: ServerEventEnvelope = serde_json::from_value(s_lag[0].2.clone()).unwrap();
    assert!(
        matches!(snap_env.event, ServerEvent::SessionSnapshot { .. }),
        "expected SessionSnapshot after lag, got {:?}",
        snap_env.event
    );
    assert!(snap_env.seq >= 2200);

    let fresh_sess = srv
        .state
        .event_bus
        .invalidate("messages", Some(sid.to_string()));
    let s_after = read_sse_events_until(&mut s_stream, |ev| {
        ev.iter().any(|(name, _, _)| name == "session")
    })
    .await;
    let after_env: ServerEventEnvelope = serde_json::from_value(s_after[0].2.clone()).unwrap();
    assert_eq!(after_env.seq, fresh_sess.seq);
    assert!(after_env.seq > snap_env.seq);
}
