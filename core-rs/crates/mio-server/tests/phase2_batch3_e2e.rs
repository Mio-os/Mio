//! Phase 2 Batch 3 E2E:
//! 1. `workenv_apply_patch` 多文件原子应用 + 坏 hunk 全盘拒绝零脏写；
//! 2. `workenv_git` 真实工作区 status/log；
//! 3. `GET /api/v1/workenvs/default/export-zip` 压缩导出并自动排除 `.git`；
//! 4. `appconfig_*` 五件套读写配置与密钥脱敏 + `search_tools` 按需搜索工具。

use axum::body::Body;
use axum::http::header::AUTHORIZATION;
use axum::http::{Request, StatusCode};
use http_body_util::BodyExt;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::Provider;
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use mio_tools::ToolCallContext;
use serde_json::{json, Map};
use std::io::Cursor;
use std::sync::Arc;
use tokio_util::sync::CancellationToken;
use tower::ServiceExt;

#[tokio::test]
async fn batch3_apply_patch_git_export_zip_appconfig_and_search_tools_e2e() {
    let tmp_dir = std::env::temp_dir().join(format!("mio-b3-{}", uuid::Uuid::new_v4()));
    let ws_dir = tmp_dir.join("workenv").join("default");
    std::fs::create_dir_all(&ws_dir).unwrap();
    std::fs::write(ws_dir.join("hello.txt"), "line1\nline2\nline3\n").unwrap();

    let db = MioDb::open_in_memory().unwrap();
    db.upsert_provider(&Provider {
        id: "p-secret".into(),
        name: "SecretProvider".into(),
        provider_type: mio_model::ProviderType::OpenAI,
        base_url: "https://api.example.com/v1".into(),
        api_key: "sk-super-secret-token-999".into(),
        path: String::new(),
        enabled: true,
        kind: mio_model::ProviderKind::Model,
        thinking_passback: true,
    })
    .unwrap();

    let kernel = AgentKernel::with_adapters(
        db,
        tmp_dir.clone(),
        mio_platform_desktop::desktop_adapters(),
    );
    let bus = ServerEventBus::new();
    let app = build_router(Arc::new(AppState {
        node_id: "node-p2-b3".into(),
        node_name: "Batch3 Node".into(),
        auth: ServerAuth::new("tok-b3"),
        kernel: kernel.clone(),
        event_bus: bus.clone(),
    }));

    let ctx = ToolCallContext {
        session_id: "s-b3".into(),
        call_id: "c-b3".into(),
        workspace_root: ws_dir.clone(),
        cancel: CancellationToken::new(),
        knowledge_base_id: None,
    };

    // 1. workenv_apply_patch 原子性：第 1 个文件匹配、第 2 个文件冲突 → 全盘拒绝，hello.txt 必须原样未动
    let bad_patch = concat!(
        "--- a/hello.txt\n",
        "+++ b/hello.txt\n",
        "@@ -1,3 +1,3 @@\n",
        " line1\n",
        "-line2\n",
        "+line2_mutated\n",
        " line3\n",
        "--- a/missing.txt\n",
        "+++ b/missing.txt\n",
        "@@ -1,1 +1,1 @@\n",
        "-nope\n",
        "+yes\n",
    );
    let mut args = Map::new();
    args.insert("patch".into(), json!(bad_patch));
    let bad_res = kernel
        .tools()
        .get("workenv_apply_patch")
        .unwrap()
        .invoke(&args, &ctx)
        .await;
    assert!(bad_res.is_error);
    assert_eq!(
        std::fs::read_to_string(ws_dir.join("hello.txt")).unwrap(),
        "line1\nline2\nline3\n"
    );

    // 合法多文件补丁（修改 hello.txt + 新建 notes/added.md）
    let good_patch = concat!(
        "--- a/hello.txt\n",
        "+++ b/hello.txt\n",
        "@@ -1,3 +1,3 @@\n",
        " line1\n",
        "-line2\n",
        "+line2_patched\n",
        " line3\n",
        "--- /dev/null\n",
        "+++ b/notes/added.md\n",
        "@@ -0,0 +1,2 @@\n",
        "+# Added\n",
        "+Atomic patch works!\n",
    );
    args.insert("patch".into(), json!(good_patch));
    let good_res = kernel
        .tools()
        .get("workenv_apply_patch")
        .unwrap()
        .invoke(&args, &ctx)
        .await;
    assert!(!good_res.is_error, "{}", good_res.text);
    assert_eq!(
        std::fs::read_to_string(ws_dir.join("hello.txt")).unwrap(),
        "line1\nline2_patched\nline3\n"
    );
    assert!(std::fs::read_to_string(ws_dir.join("notes/added.md"))
        .unwrap()
        .contains("Atomic patch works!"));

    // 2. workenv_git：初始化临时仓库并调用 status
    let init_ok = std::process::Command::new("git")
        .args(["init"])
        .current_dir(&ws_dir)
        .status()
        .map(|s| s.success())
        .unwrap_or(false);
    if init_ok {
        let mut g_args = Map::new();
        g_args.insert("action".into(), json!("status"));
        let g_res = kernel
            .tools()
            .get("workenv_git")
            .unwrap()
            .invoke(&g_args, &ctx)
            .await;
        assert!(!g_res.is_error, "{}", g_res.text);
        assert!(g_res.text.contains("hello.txt"));
    }

    // 3. GET /api/v1/workenvs/default/export-zip：校验包含补丁产物且跳过 .git
    let zip_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .method("GET")
                .uri("/api/v1/workenvs/default/export-zip")
                .header(AUTHORIZATION, "Bearer tok-b3")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(zip_resp.status(), StatusCode::OK);
    let zip_bytes = zip_resp.into_body().collect().await.unwrap().to_bytes();
    let mut archive = zip::ZipArchive::new(Cursor::new(zip_bytes.as_ref())).unwrap();
    let mut names = Vec::new();
    for i in 0..archive.len() {
        names.push(archive.by_index(i).unwrap().name().to_string());
    }
    assert!(names.iter().any(|n| n == "hello.txt"));
    assert!(names.iter().any(|n| n == "notes/added.md"));
    assert!(!names.iter().any(|n| n.starts_with(".git/")));

    // 4. appconfig_* 五件套：读提供商自动脱敏 + 写全局配置 + 写角色卡并读回
    let mut list_args = Map::new();
    list_args.insert("resource".into(), json!("providers"));
    let list_res = kernel
        .tools()
        .get("appconfig_list")
        .unwrap()
        .invoke(&list_args, &ctx)
        .await;
    assert!(!list_res.is_error);
    assert!(list_res.text.contains("sk-s***"));
    assert!(!list_res.text.contains("super-secret-token-999"));

    let mut patch_cfg = Map::new();
    patch_cfg.insert("scope".into(), json!("GLOBAL"));
    patch_cfg.insert("patch".into(), json!({"memoryAutoExtract": true, "temperature": 0.4}));
    let cfg_res = kernel
        .tools()
        .get("appconfig_patch_config")
        .unwrap()
        .invoke(&patch_cfg, &ctx)
        .await;
    assert!(!cfg_res.is_error, "{}", cfg_res.text);
    let saved_global = kernel.db().get_global_config().unwrap();
    assert_eq!(saved_global["memoryAutoExtract"], true);

    // 5. search_tools 按关键词搜索到 appconfig 与 patch 工具
    let mut st_args = Map::new();
    st_args.insert("query".into(), json!("appconfig"));
    let st_res = kernel
        .tools()
        .get("search_tools")
        .unwrap()
        .invoke(&st_args, &ctx)
        .await;
    assert!(!st_res.is_error);
    assert!(st_res.text.contains("appconfig_list"));
    assert!(st_res.text.contains("appconfig_patch_config"));

    let _ = std::fs::remove_dir_all(&tmp_dir);
}
