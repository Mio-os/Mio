//! T9 & T10 契约测试（先红后绿）：
//! - T9：非容器节点 `GET /api/v1/info` 含 `"workspace"` 不含 `"linux_container"`、`POST /api/v1/containers` 返 501、
//!   旧路由全部返 404；容器节点 `/api/v1/containers*` 全生命周期跑通并广播 `"containers"`。
//! - T10：`/api/v1/host-fs/*` 与 `/api/v1/workspaces/sources`、`/api/v1/workspaces/{id}/export-zip` 正向及 `..`/NUL 穿越 Fail-Closed。

mod common;

use axum::http::{Method, StatusCode};
use base64::Engine;
use common::{url_encode, FreshServer};
use mio_model::ServerEvent;
use serde_json::json;

#[tokio::test]
async fn t9_non_container_node_capabilities_501_and_404_on_legacy_routes() {
    let srv = FreshServer::open("t9_non_ctr");

    // 1. /info 含 "workspace"，不含 "linux_container" 且不含旧名
    let (st, info) = srv.get("/api/v1/info").await;
    assert_eq!(st, StatusCode::OK);
    let caps: Vec<String> = info["capabilities"]
        .as_array()
        .unwrap()
        .iter()
        .filter_map(|v| v.as_str().map(ToOwned::to_owned))
        .collect();
    assert!(caps.contains(&"workspace".to_string()), "caps={caps:?}");
    assert!(!caps.contains(&"linux_container".to_string()), "caps={caps:?}");
    let retired_we = format!("work{}", "env");
    let retired_le = format!("linux_{}", "env");
    assert!(!caps.contains(&retired_we), "caps={caps:?}");
    assert!(!caps.contains(&retired_le), "caps={caps:?}");

    // 2. POST /api/v1/containers 与 GET /api/v1/containers/runtime 返回 501 且含 "linux_container"
    let (st, err) = srv
        .post("/api/v1/containers", json!({ "name": "Denied" }))
        .await;
    assert_eq!(st, StatusCode::NOT_IMPLEMENTED);
    assert_eq!(err["code"], "NOT_IMPLEMENTED");
    assert!(
        err["message"].as_str().unwrap_or("").contains("linux_container"),
        "expected linux_container in error message, got: {err}"
    );

    let (st, rt_err) = srv.get("/api/v1/containers/runtime").await;
    assert_eq!(st, StatusCode::NOT_IMPLEMENTED);
    assert!(
        rt_err["message"].as_str().unwrap_or("").contains("linux_container"),
        "expected linux_container in runtime error, got: {rt_err}"
    );

    // 3. 旧路径彻底返回 404
    let legacy_we = format!("/api/v1/work{}s", "env");
    let legacy_le = format!("/api/v1/linux-{}", "env");
    for (method, path) in [
        (Method::GET, legacy_we.clone()),
        (Method::POST, legacy_we.clone()),
        (Method::POST, format!("{legacy_we}/host")),
        (Method::GET, format!("{legacy_we}/fs/roots")),
        (Method::GET, legacy_le),
    ] {
        let (st, _) = srv.send(method.clone(), &path, None).await;
        assert_eq!(
            st,
            StatusCode::NOT_FOUND,
            "legacy route {method} {path} must return 404"
        );
    }
}

#[tokio::test]
async fn t9_container_node_full_lifecycle_and_sse_containers_invalidation() {
    let srv = FreshServer::open_with_linux_container("t9_ctr");
    let mut rx = srv.state.event_bus.subscribe(None).2;

    // 1. /info 宣告 "workspace" 与 "linux_container"
    let (st, info) = srv.get("/api/v1/info").await;
    assert_eq!(st, StatusCode::OK);
    let caps: Vec<String> = info["capabilities"]
        .as_array()
        .unwrap()
        .iter()
        .filter_map(|v| v.as_str().map(ToOwned::to_owned))
        .collect();
    assert!(caps.contains(&"workspace".to_string()));
    assert!(caps.contains(&"linux_container".to_string()));

    // 2. 创建容器，验证精确 4 字段（id, name, createdAt, updatedAt）
    let (st, created) = srv
        .post("/api/v1/containers", json!({ "name": "Alpine Lab" }))
        .await;
    assert_eq!(st, StatusCode::CREATED, "resp={created}");
    let obj = created.as_object().expect("container JSON object");
    assert_eq!(obj.len(), 4, "Container must have exactly 4 fields: {obj:?}");
    assert!(obj.contains_key("id"));
    assert_eq!(obj["name"], "Alpine Lab");
    assert!(obj.contains_key("createdAt"));
    assert!(obj.contains_key("updatedAt"));
    let cid = obj["id"].as_str().unwrap().to_string();

    // 3. 列表、详情、改名、扩展、能力、运行态快照
    let (st, list) = srv.get("/api/v1/containers").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(list.as_array().unwrap().len(), 1);

    let (st, got) = srv.get(&format!("/api/v1/containers/{cid}")).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(got["id"], cid);

    let (st, _) = srv
        .patch(
            &format!("/api/v1/containers/{cid}/name"),
            json!({ "name": "Ubuntu Lab" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = srv
        .put(
            &format!("/api/v1/containers/{cid}/extension"),
            json!({ "global": true, "nativeShell": false }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, ext) = srv.get(&format!("/api/v1/containers/{cid}/extension")).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(ext["global"], true);

    let (st, cap) = srv.get("/api/v1/containers/capabilities").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(cap["supportsContainer"], true);

    let (st, rt) = srv.get("/api/v1/containers/runtime").await;
    assert_eq!(st, StatusCode::OK);
    assert!(rt.is_object());

    // 4. 容器文件读写、导入、统计、导出、安装操作
    let (st, _) = srv
        .put(
            &format!("/api/v1/containers/{cid}/files/text"),
            json!({ "relPath": "hello.txt", "content": "from container", "encodingName": "UTF-8" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, text) = srv
        .get(&format!("/api/v1/containers/{cid}/files/text?path=hello.txt"))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(text["text"], "from container");

    let (st, _) = srv
        .post(
            &format!("/api/v1/containers/{cid}/files/entry"),
            json!({ "relDir": "", "name": "sub", "isDirectory": true }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let imp_b64 = base64::engine::general_purpose::STANDARD.encode(b"imported");
    let (st, imp) = srv
        .post(
            &format!("/api/v1/containers/{cid}/files/import"),
            json!({ "relDir": "sub", "name": "a.txt", "base64": imp_b64 }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(imp["value"], "sub/a.txt");

    let (st, stats) = srv.get(&format!("/api/v1/containers/{cid}/stats")).await;
    assert_eq!(st, StatusCode::OK);
    assert!(stats["fileCount"].as_i64().unwrap() >= 2);

    let (st, zip_bytes) = srv
        .send_raw(
            Method::GET,
            &format!("/api/v1/containers/{cid}/export-zip"),
            None,
            &[],
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(zip_bytes.starts_with(b"PK"));

    let (st, _) = srv
        .post(&format!("/api/v1/containers/{cid}/install"), json!({ "url": "" }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .post(&format!("/api/v1/containers/{cid}/reinstall"), json!({ "url": "" }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv.get(&format!("/api/v1/containers/{cid}/image")).await;
    assert_eq!(st, StatusCode::OK);
    let (st, path_res) = srv.get(&format!("/api/v1/containers/{cid}/path")).await;
    assert_eq!(st, StatusCode::OK);
    assert!(!path_res["path"].as_str().unwrap_or("").is_empty());
    let (st, _) = srv.delete(&format!("/api/v1/containers/{cid}/failure")).await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv.delete(&format!("/api/v1/containers/{cid}/rootfs")).await;
    assert_eq!(st, StatusCode::OK);

    // 5. 删除容器
    let (st, del) = srv.delete(&format!("/api/v1/containers/{cid}")).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(del["ok"], true);

    // 6. 校验 SSE 失效广播全部使用 "containers" 单域
    let mut scopes = Vec::new();
    while let Ok(env) = rx.try_recv() {
        if let ServerEvent::Invalidate { scope, .. } = env.event {
            scopes.push(scope);
        }
    }
    assert!(
        scopes.iter().any(|s| s == "containers"),
        "expected 'containers' invalidation scope, got: {scopes:?}"
    );
    let retired_we = format!("work{}", "env");
    let retired_le = format!("linux_{}", "env");
    assert!(
        !scopes.iter().any(|s| s == &retired_we || s == &retired_le),
        "legacy invalidation scopes must never be emitted: {scopes:?}"
    );
}

#[tokio::test]
async fn t10_host_fs_workspace_sources_and_export_zip_with_fail_closed_traversal() {
    let srv = FreshServer::open("t10_hostfs");
    let proj_dir = std::env::temp_dir().join(format!("mio_t10_ws_{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(proj_dir.join(".mio/skills/demo-skill")).unwrap();
    std::fs::write(proj_dir.join("AGENTS.md"), "# rules").unwrap();
    std::fs::write(
        proj_dir.join(".mio/skills/demo-skill/SKILL.md"),
        "---\nname: demo-skill\ndescription: demo\n---\nbody\n",
    )
    .unwrap();
    std::fs::write(proj_dir.join("note.txt"), "hello workspace").unwrap();

    // 注册工作区
    let (st, ws) = srv
        .post(
            "/api/v1/workspaces",
            json!({ "name": "T10 Project", "path": proj_dir.to_string_lossy() }),
        )
        .await;
    assert_eq!(st, StatusCode::CREATED, "ws={ws}");
    let ws_id = ws["id"].as_str().unwrap().to_string();

    // 1. /api/v1/host-fs/roots?workspaceId=...
    let (st, roots) = srv
        .get(&format!("/api/v1/host-fs/roots?workspaceId={ws_id}"))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(!roots["defaultPath"].as_str().unwrap_or("").is_empty());

    // 2. /api/v1/host-fs/dirs?workspaceId=...&path=...&includeFiles=true
    let enc_dir = url_encode(&proj_dir.to_string_lossy());
    let (st, listing) = srv
        .get(&format!(
            "/api/v1/host-fs/dirs?workspaceId={ws_id}&path={enc_dir}&includeFiles=true"
        ))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(listing["error"].is_null());
    assert!(listing["entries"]
        .as_array()
        .unwrap()
        .iter()
        .any(|e| e["name"] == "note.txt"));

    // 3. /api/v1/host-fs/mkdir 正向 + 穿越 Fail-Closed
    let (st, mk_ok) = srv
        .post(
            "/api/v1/host-fs/mkdir",
            json!({
                "workspaceId": ws_id,
                "parentPath": proj_dir.to_string_lossy(),
                "name": "created_sub"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(mk_ok["value"].as_str().is_some());

    for bad_name in ["..", "../escape", "bad\0name", "a/b"] {
        let (st, mk_bad) = srv
            .post(
                "/api/v1/host-fs/mkdir",
                json!({
                    "workspaceId": ws_id,
                    "parentPath": proj_dir.to_string_lossy(),
                    "name": bad_name
                }),
            )
            .await;
        assert_eq!(st, StatusCode::OK);
        assert!(
            mk_bad["value"].is_null(),
            "mkdir must Fail-Closed on hostile name {bad_name:?}, got: {mk_bad}"
        );
    }

    // 4. /api/v1/host-fs/resolve-dir 正向 + NUL 穿越 Fail-Closed
    let (st, res_ok) = srv.get("/api/v1/host-fs/resolve-dir?path=").await;
    assert_eq!(st, StatusCode::OK);
    assert!(res_ok["value"].as_str().is_some());

    let (st, res_nul) = srv
        .get("/api/v1/host-fs/resolve-dir?path=foo%00bar")
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(res_nul["value"].is_null(), "NUL path must Fail-Closed");

    let (st, res_dotdot) = srv
        .get("/api/v1/host-fs/resolve-dir?path=..%2Fescape")
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(res_dotdot["value"].is_null(), ".. path must Fail-Closed");

    let (st, dirs_nul) = srv
        .get(&format!(
            "/api/v1/host-fs/dirs?workspaceId={ws_id}&path=foo%00bar"
        ))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(dirs_nul["error"].is_string(), "NUL dirs path must Fail-Closed");

    let (st, dirs_dotdot) = srv
        .get(&format!(
            "/api/v1/host-fs/dirs?workspaceId={ws_id}&path=..%2Fescape"
        ))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(dirs_dotdot["error"].is_string(), ".. dirs path must Fail-Closed");

    // 5. POST /api/v1/workspaces/sources 正向 + 优先级 + 负向（敌对穿越/缺失 ID/容器解耦）
    let (st, sources) = srv
        .post(
            "/api/v1/workspaces/sources",
            json!({ "config": { "workspaceId": ws_id } }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(sources["available"], true);
    assert!(sources["instructions"]
        .as_array()
        .unwrap()
        .iter()
        .any(|i| i["path"] == "AGENTS.md"));
    assert!(sources["skills"]
        .as_array()
        .unwrap()
        .iter()
        .any(|s| s == "demo-skill"));

    // 5a. 优先级：合法且存在的 workspaceCwd 优先于 workspaceId（与 EffectiveSessionConfig 同源）
    let cwd_override = std::env::temp_dir().join(format!("mio_t10_cwd_{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&cwd_override).unwrap();
    std::fs::write(cwd_override.join("CLAUDE.md"), "# cwd override").unwrap();
    let (st, cwd_sources) = srv
        .post(
            "/api/v1/workspaces/sources",
            json!({
                "config": {
                    "workspaceId": ws_id,
                    "workspaceCwd": cwd_override.to_string_lossy()
                }
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(cwd_sources["available"], true);
    assert!(
        cwd_sources["instructions"]
            .as_array()
            .unwrap()
            .iter()
            .any(|i| i["path"] == "CLAUDE.md"),
        "workspaceCwd must take precedence over workspaceId, got: {cwd_sources}"
    );
    assert!(
        !cwd_sources["instructions"]
            .as_array()
            .unwrap()
            .iter()
            .any(|i| i["path"] == "AGENTS.md"),
        "must not mix workspaceId instructions when workspaceCwd overrides, got: {cwd_sources}"
    );
    let _ = std::fs::remove_dir_all(&cwd_override);

    // 5b. 负向：敌对 workspaceCwd（含 .. / NUL）必须返回 available: false（绝不静默回落 default_dir）
    for bad_cwd in ["../escape", "foo\0bar", "sub/../../outside"] {
        let (st, bad_src) = srv
            .post(
                "/api/v1/workspaces/sources",
                json!({ "config": { "workspaceCwd": bad_cwd } }),
            )
            .await;
        assert_eq!(st, StatusCode::OK);
        assert_eq!(
            bad_src["available"], false,
            "hostile workspaceCwd {bad_cwd:?} must return available: false, got: {bad_src}"
        );
    }

    // 5c. 负向：不存在的 workspaceId 必须返回 available: false（绝不静默回落 default_dir）
    let (st, missing_ws_src) = srv
        .post(
            "/api/v1/workspaces/sources",
            json!({ "config": { "workspaceId": "ws-nonexistent-id" } }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(missing_ws_src["available"], false);

    // 5d. 负向（工作区与容器彻底解耦）：仅传 containerId 绝不回落容器 rootfs/（即便容器内放有 AGENTS.md）
    let ctr_srv = FreshServer::open_with_linux_container("t10_ctr_decouple");
    let (st, ctr) = ctr_srv
        .post("/api/v1/containers", json!({ "name": "IsolatedCtr" }))
        .await;
    assert_eq!(st, StatusCode::CREATED);
    let cid = ctr["id"].as_str().unwrap().to_string();
    let (st, _) = ctr_srv
        .put(
            &format!("/api/v1/containers/{cid}/files/text"),
            json!({ "relPath": "AGENTS.md", "content": "# container secret rules" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, ctr_only_src) = ctr_srv
        .post(
            "/api/v1/workspaces/sources",
            json!({ "config": { "containerId": cid } }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(
        !ctr_only_src["instructions"]
            .as_array()
            .unwrap()
            .iter()
            .any(|i| i["path"] == "AGENTS.md"),
        "workspaces/sources must never fall back to container rootfs: {ctr_only_src}"
    );

    // 6. GET /api/v1/workspaces/{id}/export-zip 正向 + 404 + 符号链接外部秘密防泄露
    let (st, missing_zip) = srv
        .send_raw(
            Method::GET,
            "/api/v1/workspaces/ws-missing-id/export-zip",
            None,
            &[],
        )
        .await;
    assert_eq!(st, StatusCode::NOT_FOUND, "body={:?}", String::from_utf8_lossy(&missing_zip));

    // 若环境允许创建符号链接，校验指向工作区外秘密文件的软链绝不被打包进 ZIP
    let secret_outside =
        std::env::temp_dir().join(format!("mio_t10_outside_secret_{}.txt", uuid::Uuid::new_v4()));
    let secret_marker = "TOP_SECRET_OUTSIDE_WORKSPACE_T10";
    std::fs::write(&secret_outside, secret_marker).unwrap();
    let link_path = proj_dir.join("escape_link.txt");
    #[cfg(unix)]
    let link_created = std::os::unix::fs::symlink(&secret_outside, &link_path).is_ok();
    #[cfg(windows)]
    let link_created = std::os::windows::fs::symlink_file(&secret_outside, &link_path).is_ok();
    #[cfg(not(any(unix, windows)))]
    let link_created = false;

    let (st, zip_bytes) = srv
        .send_raw(
            Method::GET,
            &format!("/api/v1/workspaces/{ws_id}/export-zip"),
            None,
            &[],
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(zip_bytes.starts_with(b"PK"));

    let mut archive = zip::ZipArchive::new(std::io::Cursor::new(&zip_bytes))
        .expect("exported workspace zip must be valid archive");
    let mut found_note = false;
    for i in 0..archive.len() {
        let mut entry = archive.by_index(i).unwrap();
        let name = entry.name().unwrap().into_owned();
        if name == "note.txt" {
            found_note = true;
        }
        if link_created {
            assert_ne!(
                name, "escape_link.txt",
                "symlink pointing outside workspace must not be exported into zip"
            );
        }
        let mut content = String::new();
        let _ = std::io::Read::read_to_string(&mut entry, &mut content);
        assert!(
            !content.contains(secret_marker),
            "workspace export-zip leaked external secret via symlink in entry {name}"
        );
    }
    assert!(found_note, "workspace export-zip should include regular workspace files");

    let _ = std::fs::remove_file(&secret_outside);
    let _ = std::fs::remove_dir_all(&proj_dir);
}
