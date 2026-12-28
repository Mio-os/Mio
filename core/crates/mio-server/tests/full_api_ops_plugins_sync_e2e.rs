//! 全量新库 E2E 套件 5（72 个端点）：
//! `ops.rs` (23) + `plugins.rs` (13) + `sync.rs` (36)
//! 覆盖媒体/R2、纯标准 ZIP v3 备份、联网搜索、插件三档安装与原型链防护、统计与孤儿清理（含轮转日志保护）、
//! 附件留存/清扫、外联测速、后台任务与 PRoot 501 契约。

mod common;

use axum::http::{Method, StatusCode};
use axum::routing::{get, head, post};
use axum::{Json, Router};
use common::{tiny_png_b64, tiny_png_bytes, FreshServer};
use serde_json::json;
use std::io::Write;
use tokio::net::TcpListener;

async fn spawn_mock_ops_server() -> String {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let app = Router::new()
        .route(
            "/search",
            get(|| async {
                Json(json!({
                    "results": [{ "title": "Mio Rust", "url": "https://example.com/mio", "content": "Fast harness" }]
                }))
            }),
        )
        .route(
            "/v1/models",
            get(|| async { Json(json!({ "data": [{ "id": "mock-m1" }] })) }),
        )
        .route(
            "/v1/chat/completions",
            post(|| async {
                let sse = concat!(
                    "data: {\"id\":\"t1\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"pong\"},\"finish_reason\":\"stop\"}]}\n\n",
                    "data: [DONE]\n\n"
                );
                ([(axum::http::header::CONTENT_TYPE, "text/event-stream")], sse)
            }),
        )
        .route("/test-bucket", head(|| async { StatusCode::OK }).get(|| async { StatusCode::OK }))
        .route(
            "/test-bucket/{*key}",
            axum::routing::put(|| async { StatusCode::OK })
                .get(|| async { tiny_png_bytes() })
                .delete(|| async { StatusCode::NO_CONTENT }),
        );
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    format!("http://{addr}")
}

fn build_plugin_zip(plugin_id: &str) -> Vec<u8> {
    let mut buf = std::io::Cursor::new(Vec::new());
    {
        let mut zip = zip::ZipWriter::new(&mut buf);
        let opts = zip::write::SimpleFileOptions::default();
        zip.start_file("plugin.json", opts).unwrap();
        let plugin_json = json!({
            "$schema": mio_model::AGENT_PLUGINS_SCHEMA_V1,
            "name": "Demo Plugin",
            "version": "1.0.0",
            "description": "Demo Agent Plugin 1.0.0"
        });
        zip.write_all(plugin_json.to_string().as_bytes()).unwrap();
        zip.start_file("com.mine.mio/extension.json", opts).unwrap();
        let ext = json!({
            "id": plugin_id,
            "entry": "main.js",
            "ui": { "entry": "ui/index.html" },
            "settings": [{ "key": "greeting", "label": "Greeting", "type": "string", "default": "hi" }]
        });
        zip.write_all(ext.to_string().as_bytes()).unwrap();
        zip.start_file("com.mine.mio/main.js", opts).unwrap();
        zip.write_all(b"exports.ping = function(args, cfg) { return { ok: true, cfg: cfg }; };")
            .unwrap();
        zip.start_file("com.mine.mio/ui/index.html", opts).unwrap();
        zip.write_all(b"<html><body>Plugin UI</body></html>").unwrap();
        zip.finish().unwrap();
    }
    buf.into_inner()
}

#[tokio::test]
async fn full_api_ops_plugins_and_sync_on_fresh_db() {
    let srv = FreshServer::open("ops_sync");
    let mock_url = spawn_mock_ops_server().await;

    // ── 1. ops.rs (23): Media (10) + Backup (5) + Tools (3) + WebSearch (5) ──
    let (st, up) = srv
        .post(
            "/api/v1/media/upload",
            json!({ "name": "test.png", "mime": "image/png", "base64": tiny_png_b64() }),
        )
        .await;
    assert_eq!(st, StatusCode::CREATED);
    let mref = up["reference"].as_str().unwrap().to_string();

    // 回归校验：publish_creation 按 MIME 生成正确扩展名（.jpg 而非硬编码 .png），且重复 upload 不抹掉 creation 元数据
    let (st, cr) = srv
        .post(
            "/api/v1/media/creations",
            json!({
                "mime": "image/jpeg",
                "base64": tiny_png_b64(),
                "source": {
                    "mode": "SIMPLE",
                    "bindingId": "b1",
                    "origin": "LIBRARY",
                    "prompt": "sunset"
                }
            }),
        )
        .await;
    assert_eq!(st, StatusCode::CREATED);
    let cref = cr["reference"].as_str().unwrap().to_string();
    assert!(cref.ends_with(".jpg"), "creation ref should respect MIME ext: {cref}");

    let (st, _) = srv
        .post(
            "/api/v1/media/upload",
            json!({ "name": "dup.jpg", "mime": "image/jpeg", "base64": tiny_png_b64() }),
        )
        .await;
    assert_eq!(st, StatusCode::CREATED);
    let (st, mlist) = srv.get("/api/v1/media/images").await;
    assert_eq!(st, StatusCode::OK);
    let found_c = mlist.as_array().unwrap().iter().find(|x| x["reference"] == cref).unwrap();
    assert_eq!(found_c["creation"]["prompt"], "sunset");

    let (st, signed) = srv
        .get(&format!("/api/v1/media/sign?ref={mref}"))
        .await;
    assert_eq!(st, StatusCode::OK);
    let signed_path = signed["path"].as_str().unwrap().to_string();
    assert!(signed_path.starts_with("/api/v1/media/content?ref="));
    let (st, content_b) = srv.send_raw(Method::GET, &signed_path, None, &[]).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(content_b, tiny_png_bytes());

    let (st, _) = srv
        .send_raw(Method::GET, &signed_path, None, &[("Range", "bytes=0-3")])
        .await;
    assert_eq!(st, StatusCode::PARTIAL_CONTENT);

    // 回归校验：非合法魔数上传必返 400；历史异常含换行 MIME 不能导致 /media/content panic
    let (st, _) = srv
        .post(
            "/api/v1/media/upload",
            json!({ "name": "weird.bin", "mime": "bad\r\nmime", "base64": "YWJj" }),
        )
        .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);
    let bad_entry = srv
        .state
        .kernel
        .media()
        .upload("weird.bin", "bad\r\nmime", b"abc")
        .unwrap();
    let (st, bad_signed_dto) = srv
        .get(&format!("/api/v1/media/sign?ref={}", bad_entry.reference))
        .await;
    assert_eq!(st, StatusCode::OK);
    let bad_signed = bad_signed_dto["path"].as_str().unwrap().to_string();
    let (st, _) = srv.send_raw(Method::GET, &bad_signed, None, &[]).await;
    assert_eq!(st, StatusCode::OK);

    // R2 media settings (非真实 Cloudflare R2 域名返回 400 校验拒绝；未配置时 test / cloud-output 亦返回 400)
    let (st, _) = srv.get("/api/v1/media/settings").await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .put(
            "/api/v1/media/settings/r2",
            json!({ "endpoint": mock_url, "bucket": "test-bucket", "accessKey": "ak", "secret": "sk" }),
        )
        .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);
    let (st, _) = srv.post_empty("/api/v1/media/settings/test").await;
    assert_eq!(st, StatusCode::BAD_REQUEST);
    let (st, _) = srv
        .patch("/api/v1/media/settings/cloud-output", json!({ "enabled": true }))
        .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    let (st, mstor) = srv.get("/api/v1/media/images/storage").await;
    assert_eq!(st, StatusCode::OK);
    assert!(mstor["count"].as_i64().unwrap() >= 2);
    let (st, minfo) = srv.get(&format!("/api/v1/media/images/info?ref={cref}")).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(minfo["deleted"], false);

    let (st, del_m) = srv
        .post("/api/v1/media/images/delete", json!({ "ids": [mref] }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(del_m["value"], 1);

    // Backup (5 endpoints)
    let (st, est) = srv.get("/api/v1/backup/estimate").await;
    assert_eq!(st, StatusCode::OK);
    assert!(est["totalBytes"].is_number());
    let (st, zip_bytes) = srv.send_raw(Method::POST, "/api/v1/backup/export", None, &[]).await;
    assert_eq!(st, StatusCode::OK);
    assert!(zip_bytes.starts_with(b"PK"));
    let (st, insp_b) = srv
        .send_bytes(Method::POST, "/api/v1/backup/inspect", "application/zip", zip_bytes.clone())
        .await;
    assert_eq!(st, StatusCode::OK);
    let insp: serde_json::Value = serde_json::from_slice(&insp_b).unwrap();
    assert_eq!(insp["manifest"]["formatVersion"], 3);
    let (st, _) = srv
        .send_bytes(Method::POST, "/api/v1/backup/import", "application/zip", zip_bytes)
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv.post_empty("/api/v1/backup/cancel").await;
    assert_eq!(st, StatusCode::OK);

    // Tools catalog & descriptions (3 endpoints)
    let (st, cat) = srv.get("/api/v1/tools/catalog").await;
    assert_eq!(st, StatusCode::OK);
    assert!(!cat.as_array().unwrap().is_empty());
    let (st, _) = srv
        .put(
            "/api/v1/tools/descriptions",
            json!({ "toolName": "web_search", "description": "Custom desc" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, descs) = srv.get("/api/v1/tools/descriptions").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(descs["web_search"], "Custom desc");

    // WebSearch (5 endpoints) + regression: blank service 400 + `/search` not double-appended
    let (st, _) = srv
        .put(
            "/api/v1/web-search/services",
            json!({ "service": { "id": "bad", "displayName": "", "toolName": "", "enabled": true, "connection": { "engine": "SEARXNG" } } }),
        )
        .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    let (st, _) = srv
        .put(
            "/api/v1/web-search/services",
            json!({
                "service": {
                    "id": "ws-searx",
                    "displayName": "Local SearXNG",
                    "toolName": "searx_local",
                    "enabled": true,
                    "connection": { "engine": "SEARXNG", "instanceUrl": format!("{mock_url}/search") }
                }
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, wss) = srv.get("/api/v1/web-search/settings").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(wss["services"].as_array().unwrap().len(), 1);
    let (st, cat_after_add) = srv.get("/api/v1/tools/catalog").await;
    assert_eq!(st, StatusCode::OK);
    assert!(
        cat_after_add
            .as_array()
            .unwrap()
            .iter()
            .any(|t| t["name"] == "searx_local" && t["group"] == "web_search_api"),
        "adding configured SearXNG service must dynamically register searx_local in tool catalog"
    );
    let (st, _) = srv
        .patch("/api/v1/web-search/services/ws-searx/enabled", json!({ "enabled": false }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, cat_after_disable) = srv.get("/api/v1/tools/catalog").await;
    assert_eq!(st, StatusCode::OK);
    assert!(
        !cat_after_disable
            .as_array()
            .unwrap()
            .iter()
            .any(|t| t["name"] == "searx_local"),
        "disabling SearXNG service must immediately remove searx_local from tool catalog"
    );
    let (st, qres) = srv
        .post(
            "/api/v1/web-search/query",
            json!({
                "connection": { "engine": "SEARXNG", "instanceUrl": format!("{mock_url}/search") },
                "query": "mio",
                "limit": 3
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(qres["results"].as_array().unwrap()[0]["title"], "Mio Rust");
    let (st, _) = srv.delete("/api/v1/web-search/services/ws-searx").await;
    assert_eq!(st, StatusCode::OK);

    // ── 2. plugins.rs (13 endpoints) ─────────────────────────────────────────
    // 回归校验：点前缀非法插件 ID（如 `.data`）在 stage-zip 阶段被直接拒绝
    let bad_zip = build_plugin_zip(".data");
    let (st, _) = srv
        .send_bytes(Method::POST, "/api/v1/plugins/stage-zip", "application/zip", bad_zip)
        .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    // Stage -> Cancel path
    let good_zip = build_plugin_zip("demo-plugin");
    let (st, stg1_b) = srv
        .send_bytes(Method::POST, "/api/v1/plugins/stage-zip", "application/zip", good_zip.clone())
        .await;
    assert_eq!(st, StatusCode::OK);
    let stg1: serde_json::Value = serde_json::from_slice(&stg1_b).unwrap();
    let (st, _) = srv
        .post(
            "/api/v1/plugins/stage/cancel",
            json!({ "stagingPath": stg1["stagingPath"] }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    // Stage -> Install -> Config -> UI Asset -> UI Action -> Enabled/UI-Enabled -> Runtime Status -> Uninstall
    let (st, stg2_b) = srv
        .send_bytes(Method::POST, "/api/v1/plugins/stage-zip", "application/zip", good_zip)
        .await;
    assert_eq!(st, StatusCode::OK);
    let stg2: serde_json::Value = serde_json::from_slice(&stg2_b).unwrap();
    let (st, _) = srv
        .post(
            "/api/v1/plugins/install",
            json!({ "stagingPath": stg2["stagingPath"], "confirmHighRisk": true, "removeSource": true }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, plist) = srv.get("/api/v1/plugins").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(plist["plugins"].as_array().unwrap().len(), 1);
    let (st, _) = srv.get("/api/v1/plugins/dev").await;
    assert_eq!(st, StatusCode::OK);

    // 回归校验：不存在插件写配置返回 404
    let (st, _) = srv
        .put("/api/v1/plugins/ghost-plugin/config/k", json!({ "value": "v" }))
        .await;
    assert_eq!(st, StatusCode::NOT_FOUND);

    let (st, _) = srv
        .put("/api/v1/plugins/demo-plugin/config/greeting", json!({ "value": "bonjour" }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, pcfg) = srv.get("/api/v1/plugins/demo-plugin/config").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(pcfg["greeting"], "bonjour");

    let (st, asset_b) = srv
        .send_raw(Method::GET, "/api/v1/plugins/demo-plugin/ui-asset?path=ui/index.html", None, &[])
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(String::from_utf8_lossy(&asset_b).contains("Plugin UI"));

    // 回归校验：原型链属性 `toString` 不得被当成可调用 UI action
    let (st, _) = srv
        .post("/api/v1/plugins/demo-plugin/ui-action/toString", json!({ "args": {} }))
        .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    let (st, _) = srv
        .patch("/api/v1/plugins/demo-plugin/ui-enabled", json!({ "enabled": false }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .patch("/api/v1/plugins/demo-plugin/enabled", json!({ "enabled": false }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, rstat) = srv.get("/api/v1/plugins/runtime-status").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(rstat["demo-plugin"]["state"], "DISABLED");
    let (st, _) = srv.delete("/api/v1/plugins/demo-plugin").await;
    assert_eq!(st, StatusCode::OK);

    // ── 3. sync.rs (36 endpoints) ────────────────────────────────────────────
    let mock_prov = json!({
        "id": "p-sync",
        "name": "SyncProv",
        "type": "OpenAI",
        "baseUrl": format!("{mock_url}/v1"),
        "apiKey": "sk-sync",
        "enabled": true
    });
    let (st, rmodels) = srv
        .post("/api/v1/providers/remote-models", json!({ "provider": mock_prov }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(rmodels.as_array().unwrap()[0]["wireId"], "mock-m1");

    let (st, tconn) = srv
        .post(
            "/api/v1/providers/test-connection",
            json!({ "provider": mock_prov, "modelId": "mock-m1", "prompt": "hi", "maxTokens": 8 }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(tconn["ok"], true);

    // Background jobs & active automations
    let (st, _) = srv.get("/api/v1/background-jobs").await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv.get("/api/v1/background-jobs/nonexistent/output").await;
    assert_eq!(st, StatusCode::OK);
    let (st, cjob) = srv.post_empty("/api/v1/background-jobs/nonexistent/cancel").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(cjob["ok"], false);
    let (st, _) = srv.get("/api/v1/runs/active-automations").await;
    assert_eq!(st, StatusCode::OK);

    // User profile & avatar
    let (st, _) = srv
        .put("/api/v1/user-profile", json!({ "name": "MineUser" }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, prof) = srv.get("/api/v1/user-profile").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(prof["name"], "MineUser");
    let (st, _) = srv
        .send_bytes(Method::POST, "/api/v1/user-profile/avatar?ext=png", "image/png", tiny_png_bytes())
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, uav) = srv.send_raw(Method::GET, "/api/v1/user-profile/avatar", None, &[]).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(uav, tiny_png_bytes());

    // Stats usage & storage
    let (st, _) = srv.get("/api/v1/stats/usage").await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv.get("/api/v1/stats/storage").await;
    assert_eq!(st, StatusCode::OK);

    // 关键回归校验：存储清理器不得误删活跃会话的轮转日志 `{sid}.1.jsonl`，同时能清掉死会话孤儿日志
    let (st, s_alive) = srv.post("/api/v1/sessions/new", json!({})).await;
    assert_eq!(st, StatusCode::CREATED);
    let alive_sid = s_alive["id"].as_str().unwrap().to_string();
    let logs_dir = srv.dir.join("session_logs");
    std::fs::create_dir_all(&logs_dir).unwrap();
    let active_rot = logs_dir.join(format!("{alive_sid}.1.jsonl"));
    let dead_log = logs_dir.join("dead-session-999.jsonl");
    std::fs::write(&active_rot, "{\"seq\":1}\n").unwrap();
    std::fs::write(&dead_log, "{\"seq\":1}\n").unwrap();

    let (st, scan) = srv.get("/api/v1/storage/cleaner/scan").await;
    assert_eq!(st, StatusCode::OK);
    let log_cat = scan["categories"]
        .as_array()
        .unwrap()
        .iter()
        .find(|c| c["category"] == "SESSION_LOGS")
        .unwrap();
    assert_eq!(log_cat["itemCount"], 1, "active rotated log must NOT be flagged as orphan");

    // 同时验证空 body + Content-Type: application/json 可正常触发 clean
    let (st, _) = srv
        .send_raw(
            Method::POST,
            "/api/v1/storage/cleaner/clean",
            None,
            &[("Content-Type", "application/json")],
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(active_rot.exists(), "active rotated session log MUST survive storage clean!");
    assert!(!dead_log.exists(), "dead session orphan log should be removed");

    // Tool settings & Vercel endpoints
    let (st, _) = srv.get("/api/v1/tools/settings").await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .put("/api/v1/tools/settings/vercel-key", json!({ "value": "" }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .put("/api/v1/tools/settings/hanime-cookie", json!({ "value": "c=1" }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .put(
            "/api/v1/tools/settings/mcp-long-task",
            json!({ "serverId": "s1", "enabled": true }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .put(
            "/api/v1/tools/settings/mcp-oauth",
            json!({ "serverId": "s1", "tokenJson": "{\"accessToken\":\"t\"}" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, vs) = srv
        .post("/api/v1/tools/vercel/search", json!({ "query": "rust" }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(vs["ok"], false);
    let (st, vf) = srv
        .post("/api/v1/tools/vercel/fetch", json!({ "url": "https://example.com" }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(vf["ok"], false);

    // Permission env (verify managed sandbox resolves real non-empty path!)
    let (st, we_sb) = srv.post("/api/v1/workenvs", json!({ "name": "PermEnv" })).await;
    assert_eq!(st, StatusCode::CREATED);
    let sb_id = we_sb["id"].as_str().unwrap().to_string();
    let _ = srv
        .put(&format!("/api/v1/sessions/{alive_sid}/config"), json!({ "workenvId": sb_id }))
        .await;
    let (st, penv) = srv
        .get(&format!("/api/v1/sessions/{alive_sid}/permission-env"))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(!penv["workspacePath"].as_str().unwrap().is_empty());

    // Attachments upload / list / retain / sweep (verify keepYoungerThanMs=0 sweeps unretained doc!)
    let (st, doc1_b) = srv
        .send_bytes(
            Method::POST,
            "/api/v1/attachments/documents/upload?name=keep.txt",
            "text/plain",
            b"keep me".to_vec(),
        )
        .await;
    assert_eq!(st, StatusCode::CREATED);
    let doc1: serde_json::Value = serde_json::from_slice(&doc1_b).unwrap();
    let (st, _) = srv
        .send_bytes(
            Method::POST,
            "/api/v1/attachments/documents/upload?name=drop.txt",
            "text/plain",
            b"drop me".to_vec(),
        )
        .await;
    assert_eq!(st, StatusCode::CREATED);
    let (st, docs_list) = srv.get("/api/v1/attachments/documents").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(docs_list.as_array().unwrap().len(), 2);

    let (st, _) = srv
        .post("/api/v1/attachments/retain", json!({ "urls": [doc1["url"]] }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, swept) = srv
        .post("/api/v1/attachments/sweep", json!({ "keepYoungerThanMs": 0 }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(swept["deleted"], 1, "unretained doc must be swept when keepYoungerThanMs=0");

    // PRoot Linux Env (all 8 endpoints return 501 NOT_IMPLEMENTED on non-PRoot nodes)
    for (m, uri) in [
        (Method::GET, "/api/v1/linux-env"),
        (Method::POST, "/api/v1/linux-env/e1/install"),
        (Method::POST, "/api/v1/linux-env/e1/start-install"),
        (Method::POST, "/api/v1/linux-env/e1/reinstall"),
        (Method::DELETE, "/api/v1/linux-env/e1"),
        (Method::GET, "/api/v1/linux-env/e1/image"),
        (Method::GET, "/api/v1/linux-env/e1/path"),
        (Method::DELETE, "/api/v1/linux-env/e1/failure"),
    ] {
        let (st, body) = srv.send(m, uri, None).await;
        assert_eq!(st, StatusCode::NOT_IMPLEMENTED, "expected 501 on {uri}");
        assert_eq!(body["code"], "NOT_IMPLEMENTED");
    }
}
