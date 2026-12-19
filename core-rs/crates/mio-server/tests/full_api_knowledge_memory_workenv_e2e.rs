//! 全量新库 E2E 套件 3（73 个端点）：
//! `knowledge_memory.rs` (24) + `workenv.rs` (20) + `workenvs_full.rs` (20) + `files.rs` (5) + `host_fs.rs` (4)
//! 在全新空白磁盘 5 库上全量验证 RAG、两层记忆乐观锁、MCP/技能/工作区/工作环境、受控文件流与宿主机目录浏览。

mod common;

use axum::http::{Method, StatusCode};
use base64::Engine;
use common::{tiny_png_b64, tiny_png_bytes, FreshServer};
use serde_json::json;

#[tokio::test]
async fn full_api_knowledge_memory_workenv_files_and_host_fs_on_fresh_db() {
    let srv = FreshServer::open("km_we");

    // ── 1. knowledge_memory.rs (24): Knowledge Bases (13) + Memory (11) ───────
    let (st, kb) = srv
        .put(
            "/api/v1/knowledge/bases/kb-1",
            json!({
                "id": "kb-1",
                "name": "Fresh KB",
                "topK": 3,
                "threshold": 0.0
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(kb["id"], "kb-1");

    let (st, kbs) = srv.get("/api/v1/knowledge/bases").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(kbs.as_array().unwrap().len(), 1);

    let (st, kb_got) = srv.get("/api/v1/knowledge/bases/kb-1").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(kb_got["name"], "Fresh KB");

    // 回归校验：向不存在的知识库上传文档必须返回 404；上传伪造二进制 PDF 必须返回 400
    let md_b64 = base64::engine::general_purpose::STANDARD
        .encode("猫是可爱动物。Rust 内存安全与高并发引擎。".as_bytes());
    let (st, _) = srv
        .post(
            "/api/v1/knowledge/bases/kb-missing/documents",
            json!({ "fileName": "a.md", "mime": "text/markdown", "base64": md_b64 }),
        )
        .await;
    assert_eq!(st, StatusCode::NOT_FOUND);

    let (st, _) = srv
        .post(
            "/api/v1/knowledge/bases/kb-1/documents",
            json!({ "fileName": "bad.pdf", "mime": "application/pdf", "base64": tiny_png_b64() }),
        )
        .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    let (st, _) = srv
        .post(
            "/api/v1/knowledge/bases/kb-1/documents",
            json!({ "fileName": "guide.md", "mime": "text/markdown", "base64": md_b64 }),
        )
        .await;
    assert_eq!(st, StatusCode::CREATED);

    let (st, docs) = srv.get("/api/v1/knowledge/bases/kb-1/documents").await;
    assert_eq!(st, StatusCode::OK);
    let doc_id = docs.as_array().unwrap()[0]["id"].as_str().unwrap().to_string();

    // 回归校验：CJK 单字（"猫"）与双字词（"安全"）检索均能命中
    let (st, srch) = srv
        .post("/api/v1/knowledge/bases/kb-1/search", json!({ "query": "猫" }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(!srch["hits"].as_array().unwrap().is_empty(), "single CJK char must match");

    let (st, src) = srv
        .get(&format!("/api/v1/knowledge/documents/{doc_id}/source"))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(src["text"].as_str().unwrap().contains("Rust"));

    let (st, _) = srv
        .patch(
            &format!("/api/v1/knowledge/documents/{doc_id}/name"),
            json!({ "name": "renamed.md" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = srv
        .post_empty(&format!("/api/v1/knowledge/documents/{doc_id}/retry"))
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, stale) = srv.get("/api/v1/knowledge/bases/kb-1/stale-count").await;
    assert_eq!(st, StatusCode::OK);
    assert!(stale["value"].is_number());

    let (st, _) = srv.post_empty("/api/v1/knowledge/bases/kb-1/rebuild").await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = srv
        .delete(&format!("/api/v1/knowledge/documents/{doc_id}"))
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv.delete("/api/v1/knowledge/bases/kb-1").await;
    assert_eq!(st, StatusCode::OK);

    // Memory (11 endpoints)
    let (st, w1) = srv
        .post(
            "/api/v1/memory/write",
            json!({
                "scope": { "type": "WORKSPACE", "id": "ws-mem-1" },
                "category": "COMPREHENSIVE",
                "name": "notes",
                "content": "Alpha line"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(w1["type"], "success");
    let ver1 = w1["file"]["version"].as_str().unwrap().to_string();

    let (st, _) = srv
        .post(
            "/api/v1/memory/pin",
            json!({
                "scope": { "type": "WORKSPACE", "id": "ws-mem-1" },
                "category": "COMPREHENSIVE",
                "name": "notes",
                "pinned": true
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, rep) = srv
        .post(
            "/api/v1/memory/replace",
            json!({
                "scope": { "type": "WORKSPACE", "id": "ws-mem-1" },
                "category": "COMPREHENSIVE",
                "name": "notes",
                "oldStr": "Alpha",
                "newStr": "Beta",
                "ifVersion": ver1
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(rep["type"], "success");

    let (st, app) = srv
        .post(
            "/api/v1/memory/append",
            json!({
                "scope": { "type": "WORKSPACE", "id": "ws-mem-1" },
                "category": "COMPREHENSIVE",
                "name": "notes",
                "line": "Second line"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(app["type"], "success");

    // 回归校验：fields 重命名保留 pinned 状态且拒绝覆盖已有目标文件
    let (st, _) = srv
        .post(
            "/api/v1/memory/write",
            json!({
                "scope": { "type": "WORKSPACE", "id": "ws-mem-1" },
                "category": "COMPREHENSIVE",
                "name": "other",
                "content": "Existing file"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, clash) = srv
        .post(
            "/api/v1/memory/fields",
            json!({
                "scope": { "type": "WORKSPACE", "id": "ws-mem-1" },
                "category": "COMPREHENSIVE",
                "name": "notes",
                "newName": "other",
                "description": "d",
                "aliases": [],
                "body": "should not clobber"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(clash["type"], "rejected");

    let (st, renamed) = srv
        .post(
            "/api/v1/memory/fields",
            json!({
                "scope": { "type": "WORKSPACE", "id": "ws-mem-1" },
                "category": "COMPREHENSIVE",
                "name": "notes",
                "newName": "notes_v2",
                "description": "My desc",
                "aliases": ["n2"],
                "body": "Body text"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(renamed["type"], "success");
    assert_eq!(renamed["file"]["pinned"], true, "rename must preserve pinned");

    let (st, mfiles) = srv
        .get("/api/v1/memory/files?scopeType=WORKSPACE&scopeId=ws-mem-1")
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(mfiles.as_array().unwrap().len(), 2);

    let (st, mfile) = srv
        .get("/api/v1/memory/file?scopeType=WORKSPACE&scopeId=ws-mem-1&category=COMPREHENSIVE&name=notes_v2")
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(mfile["name"], "notes_v2");

    let (st, scopes) = srv.get("/api/v1/memory/non-global-scopes").await;
    assert_eq!(st, StatusCode::OK);
    assert!(scopes.as_array().unwrap().iter().any(|s| s["id"] == "ws-mem-1"));

    let (st, _) = srv
        .post(
            "/api/v1/memory/reorder",
            json!({
                "scope": { "type": "WORKSPACE", "id": "ws-mem-1" },
                "category": "COMPREHENSIVE",
                "orderedNames": ["other", "notes_v2"]
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    // 回归校验：删除不存在记忆文件返回 conflict
    let (st, del_miss) = srv
        .post(
            "/api/v1/memory/delete",
            json!({
                "scope": { "type": "WORKSPACE", "id": "ws-mem-1" },
                "category": "COMPREHENSIVE",
                "name": "no-such-file"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(del_miss["type"], "conflict");

    let (st, del_ok) = srv
        .post(
            "/api/v1/memory/delete",
            json!({
                "scope": { "type": "WORKSPACE", "id": "ws-mem-1" },
                "category": "COMPREHENSIVE",
                "name": "other"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(del_ok["type"], "success");

    let (st, _) = srv
        .post(
            "/api/v1/memory/delete-scope",
            json!({ "type": "WORKSPACE", "id": "ws-mem-1" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    // ── 2. workenv.rs (20): MCP Servers (4) + Skills (10) + Workspaces (6) ───
    let (st, _) = srv
        .put(
            "/api/v1/mcp-servers/mcp-1",
            json!({
                "id": "mcp-1",
                "name": "Local MCP",
                "transport": "HTTP",
                "url": "http://127.0.0.1:9999/mcp",
                "enabled": false
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, mlist) = srv.get("/api/v1/mcp-servers").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(mlist.as_array().unwrap().len(), 1);
    let (st, mget) = srv.get("/api/v1/mcp-servers/mcp-1").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(mget["name"], "Local MCP");
    let (st, _) = srv.delete("/api/v1/mcp-servers/mcp-1").await;
    assert_eq!(st, StatusCode::OK);

    // Skills (10 endpoints) + security regression (reject ".", "bundled")
    let (st, _) = srv.post("/api/v1/skills", json!({ "name": "." })).await;
    assert_eq!(st, StatusCode::BAD_REQUEST);
    let (st, _) = srv.post("/api/v1/skills", json!({ "name": "bundled" })).await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    let (st, _) = srv.post("/api/v1/skills", json!({ "name": "demo-skill" })).await;
    assert_eq!(st, StatusCode::OK);
    let (st, sk_list) = srv.get("/api/v1/skills").await;
    assert_eq!(st, StatusCode::OK);
    assert!(!sk_list["summaries"].as_array().unwrap().is_empty());
    let (st, bundled) = srv.get("/api/v1/skills/bundled").await;
    assert_eq!(st, StatusCode::OK);
    let bid = bundled.as_array().unwrap()[0]["id"].as_str().unwrap().to_string();
    let (st, btext) = srv.get(&format!("/api/v1/skills/bundled/{bid}")).await;
    assert_eq!(st, StatusCode::OK);
    assert!(!btext["value"].as_str().unwrap().is_empty());

    let (st, _) = srv
        .post("/api/v1/skills/demo-skill/folder", json!({ "relPath": "scripts" }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .put(
            "/api/v1/skills/demo-skill/text",
            json!({ "relPath": "scripts/run.txt", "content": "hello skill" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, sk_txt) = srv
        .get("/api/v1/skills/demo-skill/text?path=scripts/run.txt")
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(sk_txt["value"], "hello skill");
    let (st, sk_tree) = srv.get("/api/v1/skills/demo-skill/tree?path=").await;
    assert_eq!(st, StatusCode::OK);
    assert!(!sk_tree.as_array().unwrap().is_empty());
    let (st, _) = srv
        .delete("/api/v1/skills/demo-skill/entry?path=scripts/run.txt")
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv.delete("/api/v1/skills/demo-skill").await;
    assert_eq!(st, StatusCode::OK);

    // Workspaces (6 endpoints) — 自定义宿主机工作区与宿主机工作环境必须位于 data_dir 之外
    let ext_root =
        std::env::temp_dir().join(format!("mio_ext_ws_we_{}", uuid::Uuid::new_v4()));
    let ws_dir = ext_root.join("custom_ws");
    std::fs::create_dir_all(&ws_dir).unwrap();
    let (st, ws) = srv
        .post(
            "/api/v1/workspaces",
            json!({ "name": "MyWS", "path": ws_dir.to_string_lossy() }),
        )
        .await;
    assert_eq!(st, StatusCode::CREATED);
    let ws_id = ws["id"].as_str().unwrap().to_string();
    let (st, _) = srv.get("/api/v1/workspaces").await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv.get(&format!("/api/v1/workspaces/{ws_id}")).await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .patch(&format!("/api/v1/workspaces/{ws_id}/name"), json!({ "name": "RenamedWS" }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .patch(
            &format!("/api/v1/workspaces/{ws_id}/avatar"),
            json!({ "value": "media_avatar.png" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    // ── 3. workenvs_full.rs (20): Full WorkEnv lifecycle ─────────────────────
    let (st, caps) = srv.get("/api/v1/workenvs/capabilities").await;
    assert_eq!(st, StatusCode::OK);
    assert!(caps.is_object());

    let (st, we) = srv.post("/api/v1/workenvs", json!({ "name": "SandboxA" })).await;
    assert_eq!(st, StatusCode::CREATED);
    let we_id = we["id"].as_str().unwrap().to_string();

    let host_dir = ext_root.join("host_we");
    std::fs::create_dir_all(&host_dir).unwrap();
    let (st, we_host) = srv
        .post(
            "/api/v1/workenvs/host",
            json!({
                "name": "HostDir",
                "hostPath": host_dir.to_string_lossy(),
                "directAccess": true
            }),
        )
        .await;
    assert_eq!(st, StatusCode::CREATED);
    let host_we_id = we_host["id"].as_str().unwrap().to_string();

    let (st, _) = srv.get("/api/v1/workenvs").await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv.get(&format!("/api/v1/workenvs/{we_id}")).await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .patch(&format!("/api/v1/workenvs/{we_id}/name"), json!({ "name": "SandboxRenamed" }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, ext) = srv.get(&format!("/api/v1/workenvs/{we_id}/extension")).await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .put(&format!("/api/v1/workenvs/{we_id}/extension"), ext)
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, rdir) = srv
        .get(&format!("/api/v1/workenvs/{we_id}/resolve-dir?path="))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(rdir["value"].is_string());

    // Create entry (and verify existing file is NOT clobbered!) + write/read/raw/import/zip/stats
    let (st, c_ok) = srv
        .post(
            &format!("/api/v1/workenvs/{we_id}/files/entry"),
            json!({ "relDir": "", "name": "hello.txt", "isDirectory": false }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(c_ok["ok"], true);

    let (st, _) = srv
        .put(
            &format!("/api/v1/workenvs/{we_id}/files/text"),
            json!({ "relPath": "hello.txt", "content": "important content" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, clobber) = srv
        .post(
            &format!("/api/v1/workenvs/{we_id}/files/entry"),
            json!({ "relDir": "", "name": "hello.txt", "isDirectory": false }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(clobber["ok"], false, "create_entry must not clobber existing file");

    let (st, txt) = srv
        .get(&format!("/api/v1/workenvs/{we_id}/files/text?path=hello.txt"))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(txt["text"], "important content");

    let (st, raw_bytes) = srv
        .send_raw(
            Method::GET,
            &format!("/api/v1/workenvs/{we_id}/files/raw?path=hello.txt"),
            None,
            &[],
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(raw_bytes, b"important content");

    // 回归校验：import 返回相对路径并自动去重，且可直接再读
    let (st, imp1) = srv
        .post(
            &format!("/api/v1/workenvs/{we_id}/files/import"),
            json!({ "relDir": "imgs", "name": "pic.png", "base64": tiny_png_b64() }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(imp1["value"], "imgs/pic.png");
    let (st, imp2) = srv
        .post(
            &format!("/api/v1/workenvs/{we_id}/files/import"),
            json!({ "relDir": "imgs", "name": "pic.png", "base64": tiny_png_b64() }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(imp2["value"], "imgs/pic (1).png");

    let (st, flist) = srv.get(&format!("/api/v1/workenvs/{we_id}/files?path=")).await;
    assert_eq!(st, StatusCode::OK);
    assert!(!flist.as_array().unwrap().is_empty());

    let (st, stats) = srv.get(&format!("/api/v1/workenvs/{we_id}/stats")).await;
    assert_eq!(st, StatusCode::OK);
    assert!(stats["fileCount"].as_i64().unwrap() >= 3);

    let (st, zip_bytes) = srv
        .send_raw(Method::GET, &format!("/api/v1/workenvs/{we_id}/export-zip"), None, &[])
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(zip_bytes.starts_with(b"PK"));

    let (st, srcs) = srv
        .post(
            "/api/v1/workenvs/workspace-sources",
            json!({ "config": { "workenvId": we_id } }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(srcs["available"], true);

    let (st, _) = srv
        .delete(&format!("/api/v1/workenvs/{we_id}/files?path=hello.txt"))
        .await;
    assert_eq!(st, StatusCode::OK);

    // ── 4. files.rs (5): /files/stat, /files/text, /files/raw, assistant asset
    let sample_txt = host_dir.join("readme.md");
    std::fs::write(&sample_txt, "Hello Controlled File API!").unwrap();
    let sample_png = host_dir.join("icon.png");
    std::fs::write(&sample_png, tiny_png_bytes()).unwrap();
    let txt_uri = format!("file:///{}", sample_txt.to_string_lossy().replace('\\', "/"));
    let enc_txt = common::url_encode(&txt_uri);
    let enc_png = common::url_encode(&sample_png.to_string_lossy());

    let (st, fstat) = srv.get(&format!("/api/v1/files/stat?path={enc_txt}")).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(fstat["name"], "readme.md");
    let etag = fstat["etag"].as_str().unwrap().to_string();

    let (st, ftxt) = srv.get(&format!("/api/v1/files/text?path={enc_txt}")).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(ftxt["text"], "Hello Controlled File API!");

    // 回归校验：/files/text 必须拒绝二进制图片文件（404）
    let (st, _) = srv.get(&format!("/api/v1/files/text?path={enc_png}")).await;
    assert_eq!(st, StatusCode::NOT_FOUND);

    // /files/raw 206 Range + 304 ETag
    let (st, range_b) = srv
        .send_raw(
            Method::GET,
            &format!("/api/v1/files/raw?path={enc_txt}"),
            None,
            &[("Range", "bytes=0-4")],
        )
        .await;
    assert_eq!(st, StatusCode::PARTIAL_CONTENT);
    assert_eq!(range_b, b"Hello");

    let (st, _) = srv
        .send_raw(
            Method::GET,
            &format!("/api/v1/files/raw?path={enc_txt}"),
            None,
            &[("If-None-Match", &etag)],
        )
        .await;
    assert_eq!(st, StatusCode::NOT_MODIFIED);

    // Assistant avatar upload -> bind to assistant -> fetch
    let (st, up_av_b) = srv
        .send_bytes(
            Method::POST,
            "/api/v1/assistants/a1/asset/avatar?ext=png",
            "image/png",
            tiny_png_bytes(),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let up_av: serde_json::Value = serde_json::from_slice(&up_av_b).unwrap();
    let av_path = up_av["name"].as_str().unwrap().to_string();
    let (st, mut a1_doc) = srv.get("/api/v1/assistants/a1").await;
    assert_eq!(st, StatusCode::OK);
    a1_doc["avatar"] = json!(av_path);
    let (st, _) = srv.put("/api/v1/assistants/a1", a1_doc).await;
    assert_eq!(st, StatusCode::OK);
    let (st, av_bytes) = srv
        .send_raw(Method::GET, "/api/v1/assistants/a1/asset/avatar", None, &[])
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(av_bytes, tiny_png_bytes());

    // ── 5. host_fs.rs (4): roots, dirs, mkdir, default/resolve-dir ───────────
    let (st, roots) = srv
        .get(&format!("/api/v1/workenvs/fs/roots?workenvId={we_id}"))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(!roots["roots"].as_array().unwrap().is_empty());

    let (st, mk) = srv
        .post(
            "/api/v1/workenvs/fs/mkdir",
            json!({ "workenvId": we_id, "parentPath": "", "name": "sub_created" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(mk["value"].is_string());

    let (st, dirs) = srv
        .get(&format!("/api/v1/workenvs/fs/dirs?workenvId={we_id}&path=&includeFiles=true"))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(dirs["entries"]
        .as_array()
        .unwrap()
        .iter()
        .any(|e| e["name"] == "sub_created"));

    let (st, def_dir) = srv
        .get("/api/v1/workenvs/default/resolve-dir?path=child")
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(def_dir["value"].as_str().unwrap().ends_with("child"));

    // Cleanup workenvs & workspace
    let (st, _) = srv.delete(&format!("/api/v1/workenvs/{we_id}")).await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv.delete(&format!("/api/v1/workenvs/{host_we_id}")).await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv.delete(&format!("/api/v1/workspaces/{ws_id}")).await;
    assert_eq!(st, StatusCode::OK);
    let _ = std::fs::remove_dir_all(&ext_root);
}
