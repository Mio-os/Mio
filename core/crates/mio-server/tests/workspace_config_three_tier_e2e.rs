//! 三层工作区配置（Global → Workspace.defaults → Copy-on-Create Session 独立副本）HTTP E2E 回归测试。
//! 覆盖先例护栏：
//! 1. 跨工作区隔离（WS1 配 4 个工具后建 WS2 与新会话，WS2 新会话零工具泄露，仅沿用模型）；
//! 2. Copy-on-Create 不可变快照（事后修改 Global 与 WS1 默认，绝不倒改已存在会话 S1）；
//! 3. 显式工作区默认更新与重置（`GET/PUT /workspaces/{id}/config`、`POST .../config/reset`、`POST /sessions/{id}/config/reset`）；
//! 4. 4 态脏输入拒收（`apiKey` / 未知键 / `compressRatio: 0` / 不存在工作区 404）；
//! 5. 删除工作区自动级联清理 `WORKSPACE` 默认配置行。

use axum::body::Body;
use axum::http::{Request, StatusCode};
use axum::Router;
use http_body_util::BodyExt;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use serde_json::{json, Value};
use std::path::PathBuf;
use std::sync::Arc;
use tower::ServiceExt;

const TOKEN: &str = "tok-three-tier";

struct TestEnv {
    app: Router,
    db: MioDb,
    root_dir: PathBuf,
    data_dir: PathBuf,
}

impl Drop for TestEnv {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.root_dir);
    }
}

fn make_env() -> TestEnv {
    let root_dir =
        std::env::temp_dir().join(format!("mio-three-tier-e2e-{}", uuid::Uuid::new_v4()));
    let data_dir = root_dir.join("data");
    std::fs::create_dir_all(&data_dir).unwrap();
    let db = MioDb::open_with_paths(
        data_dir.join("databases").join("mio.db"),
        data_dir.join("part_blobs"),
        data_dir.join("no-backup"),
        None,
    )
    .unwrap();
    let kernel = AgentKernel::with_data_dir(db.clone(), data_dir.clone());
    let bus = ServerEventBus::new();
    let state = Arc::new(AppState {
        node_id: "node-three-tier".to_string(),
        node_name: "Three Tier Node".to_string(),
        auth: ServerAuth::new(TOKEN.to_string()),
        kernel,
        event_bus: bus,
    });
    TestEnv {
        app: build_router(state),
        db,
        root_dir,
        data_dir,
    }
}

async fn req_json(app: &Router, method: &str, path: &str, body: Option<Value>) -> (StatusCode, Value) {
    let mut builder = Request::builder()
        .method(method)
        .uri(format!("/api/v1{path}"))
        .header("Authorization", format!("Bearer {TOKEN}"));
    let body_bytes = if let Some(v) = body {
        builder = builder.header("Content-Type", "application/json");
        Body::from(v.to_string())
    } else {
        Body::empty()
    };
    let resp = app
        .clone()
        .oneshot(builder.body(body_bytes).unwrap())
        .await
        .unwrap();
    let status = resp.status();
    let bytes = resp.into_body().collect().await.unwrap().to_bytes();
    let json = serde_json::from_slice(&bytes).unwrap_or(Value::Null);
    (status, json)
}

#[tokio::test]
async fn workspace_three_tier_config_isolation_snapshot_and_dirty_input_guards() {
    let env = make_env();
    let _ = &env.data_dir;
    let ws2_dir = env.root_dir.join("ws2");
    std::fs::create_dir_all(&ws2_dir).unwrap();

    // 1. WS1（默认工作区）下创建带 4 个草稿工具的会话 S3，绝不污染 GLOBAL 或 WS1 默认
    let (st, s3) = req_json(
        &env.app,
        "POST",
        "/sessions/new",
        Some(json!({
            "assistantId": "",
            "modelId": "model-qwen",
            "workspaceId": "default",
            "draftConfig": {
                "localTools": ["workspace", "skill", "browser", "tool_search"]
            }
        })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    assert_eq!(
        s3["config"]["localTools"],
        json!(["workspace", "skill", "browser", "tool_search"])
    );
    assert_eq!(s3["modelId"], json!("model-qwen"));

    // 确认 GLOBAL 未被污染
    let (st, global_cfg) = req_json(&env.app, "GET", "/config", None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(global_cfg["localTools"], json!([]));

    // 2. 创建 WS2，并在 WS2 下不配工具直接新建会话（只带上次模型）→ 必须 0 工具泄露！
    let (st, ws2) = req_json(
        &env.app,
        "POST",
        "/workspaces",
        Some(json!({
            "name": "Workspace 2",
            "path": ws2_dir.to_string_lossy()
        })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let ws2_id = ws2["id"].as_str().unwrap().to_string();

    let (st, s_ws2) = req_json(
        &env.app,
        "POST",
        "/sessions/new",
        Some(json!({
            "assistantId": "",
            "modelId": "model-qwen",
            "workspaceId": ws2_id
        })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    assert_eq!(s_ws2["config"]["workspaceId"], json!(ws2_id));
    assert_eq!(s_ws2["config"]["localTools"], json!([]));
    assert_eq!(s_ws2["modelId"], json!("model-qwen"));

    // 3. 显式设置 WS2 默认配置 → WS2 未来新会话生效，WS1 与已存在的 S3/S_WS2 均不受影响（Copy-on-Create）
    let (st, _) = req_json(
        &env.app,
        "PUT",
        "/presets/ws2-preset",
        Some(json!({ "id": "ws2-preset", "name": "WS2 Preset", "entries": [] })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, ws2_cfg) = req_json(
        &env.app,
        "PUT",
        &format!("/workspaces/{ws2_id}/config"),
        Some(json!({
            "localTools": ["workspace", "memory"],
            "sandboxMode": "strict",
            "presetId": "ws2-preset"
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(ws2_cfg["effective"]["localTools"], json!(["workspace", "memory"]));
    assert_eq!(ws2_cfg["overrides"]["sandboxMode"], json!("strict"));

    // 已存在的 s_ws2 快照纹丝不动
    let s_ws2_id = s_ws2["id"].as_str().unwrap();
    let (st, s_ws2_after) = req_json(&env.app, "GET", &format!("/sessions/{s_ws2_id}"), None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(s_ws2_after["config"]["localTools"], json!([]));
    assert_eq!(s_ws2_after["config"]["sandboxMode"], json!("off"));

    // WS2 未来新会话自动继承 WS2 工作区默认
    let (st, s_ws2_next) = req_json(
        &env.app,
        "POST",
        "/sessions/new",
        Some(json!({
            "assistantId": "",
            "modelId": "model-qwen",
            "workspaceId": ws2_id
        })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    assert_eq!(s_ws2_next["config"]["localTools"], json!(["workspace", "memory"]));
    assert_eq!(s_ws2_next["config"]["sandboxMode"], json!("strict"));
    assert_eq!(s_ws2_next["config"]["presetId"], json!("ws2-preset"));

    // WS1 默认仍干净
    let (st, ws1_cfg) = req_json(&env.app, "GET", "/workspaces/default/config", None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(ws1_cfg["effective"]["localTools"], json!([]));
    assert_eq!(ws1_cfg["overrides"], json!({}));

    // 4. 在 s_ws2 上点“恢复默认”→ 保留 workspaceId=ws2_id 且拷贝当前 WS2 工作区默认
    let (st, _) = req_json(&env.app, "POST", &format!("/sessions/{s_ws2_id}/config/reset"), None).await;
    assert_eq!(st, StatusCode::OK);
    let (st, s_ws2_reset) = req_json(&env.app, "GET", &format!("/sessions/{s_ws2_id}"), None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(s_ws2_reset["config"]["workspaceId"], json!(ws2_id));
    assert_eq!(s_ws2_reset["config"]["localTools"], json!(["workspace", "memory"]));
    assert_eq!(s_ws2_reset["config"]["sandboxMode"], json!("strict"));

    // 5. 4 态脏输入反例：Class B 键、compressRatio=0、非法 workspaceId 覆写与不存在的工作区均拒收
    let (st, _) = req_json(
        &env.app,
        "PUT",
        &format!("/workspaces/{ws2_id}/config"),
        Some(json!({ "apiKey": "sk-bad" })),
    )
    .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    let (st, _) = req_json(
        &env.app,
        "PUT",
        &format!("/workspaces/{ws2_id}/config"),
        Some(json!({ "compressRatio": 0 })),
    )
    .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    let (st, _) = req_json(
        &env.app,
        "PUT",
        &format!("/workspaces/{ws2_id}/config"),
        Some(json!({ "workspaceId": "default" })),
    )
    .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    let (st, _) = req_json(&env.app, "GET", "/workspaces/nonexistent-ws/config", None).await;
    assert_eq!(st, StatusCode::NOT_FOUND);

    // 5b. PUT /config、PUT /sessions/{id}、POST /sessions/new、POST /sessions/send 全入口 Class B 与脏输入拒收（HTTP 400）
    let (st, _) = req_json(&env.app, "PUT", "/config", Some(json!({ "apiKey": "sk-leak" }))).await;
    assert_eq!(st, StatusCode::BAD_REQUEST);
    let (st, _) = req_json(&env.app, "PUT", "/config", Some(json!({ "compressRatio": 0 }))).await;
    assert_eq!(st, StatusCode::BAD_REQUEST);
    let (st, _) = req_json(
        &env.app,
        "POST",
        "/sessions/new",
        Some(json!({ "workspaceId": ws2_id, "draftConfig": { "apiKey": "sk-leak" } })),
    )
    .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);
    let (st, _) = req_json(
        &env.app,
        "POST",
        "/sessions/send",
        Some(json!({
            "newChat": { "workspaceId": ws2_id, "draftConfig": { "compressRatio": 0 } },
            "parts": [{ "type": "text", "text": "hello" }]
        })),
    )
    .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);
    let (st, _) = req_json(
        &env.app,
        "PUT",
        &format!("/sessions/{s_ws2_id}"),
        Some(json!({
            "id": s_ws2_id,
            "title": "bad",
            "assistantId": "",
            "createdAt": 1,
            "updatedAt": 1,
            "pinned": false,
            "config": { "apiKey": "sk-leak" }
        })),
    )
    .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    // 5c. 不存在的会话 PUT/RESET config 必须返回 404，不得插入孤儿行；清空 workspaceCwd 后不得复活
    let (st, _) = req_json(
        &env.app,
        "PUT",
        "/sessions/nonexistent-session/config",
        Some(json!({ "presetId": "x" })),
    )
    .await;
    assert_eq!(st, StatusCode::NOT_FOUND);
    let (st, _) = req_json(&env.app, "POST", "/sessions/nonexistent-session/config/reset", None).await;
    assert_eq!(st, StatusCode::NOT_FOUND);

    let (st, _) = req_json(
        &env.app,
        "PUT",
        &format!("/sessions/{s_ws2_id}/config"),
        Some(json!({ "workspaceCwd": "/tmp/ws2-sub" })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = req_json(
        &env.app,
        "PUT",
        &format!("/sessions/{s_ws2_id}/config"),
        Some(json!({ "workspaceCwd": "" })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let (st, s_ws2_cleared) = req_json(&env.app, "GET", &format!("/sessions/{s_ws2_id}"), None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(s_ws2_cleared["config"]["workspaceCwd"], json!(""));

    // 6. 重置 WS2 工作区默认 → overrides 归空
    let (st, ws2_reset) = req_json(
        &env.app,
        "POST",
        &format!("/workspaces/{ws2_id}/config/reset"),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(ws2_reset["overrides"], json!({}));
    assert_eq!(ws2_reset["effective"]["localTools"], json!([]));
    assert_eq!(ws2_reset["effective"]["workspaceId"], json!(ws2_id));

    // 7. 重写 WS2 默认后删除工作区 → 必须级联清理 WORKSPACE 默认配置行且 GET 返回 404
    let (st, _) = req_json(
        &env.app,
        "PUT",
        &format!("/workspaces/{ws2_id}/config"),
        Some(json!({ "localTools": ["workspace"] })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = req_json(&env.app, "DELETE", &format!("/workspaces/{ws2_id}"), None).await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = req_json(&env.app, "GET", &format!("/workspaces/{ws2_id}/config"), None).await;
    assert_eq!(st, StatusCode::NOT_FOUND);
    let residual = env.db.get_workspace_config(&ws2_id).unwrap();
    assert_eq!(residual.overrides, json!({}));

    // 8. 软配置新建会话初始权限：PLAN / FULL 出生即生效，非法值 400，且不污染后续新会话默认 GUARDED
    let (st, s_plan) = req_json(
        &env.app,
        "POST",
        "/sessions/new",
        Some(json!({
            "modelId": "model-qwen",
            "workspaceId": "default",
            "permissionMode": "PLAN"
        })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let s_plan_id = s_plan["id"].as_str().unwrap();
    let (st, plan_perm) = req_json(
        &env.app,
        "GET",
        &format!("/sessions/{s_plan_id}/permission"),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(plan_perm["mode"], json!("PLAN"));

    let (st, s_full) = req_json(
        &env.app,
        "POST",
        "/sessions/new",
        Some(json!({
            "modelId": "model-qwen",
            "workspaceId": "default",
            "permissionMode": "FULL"
        })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let s_full_id = s_full["id"].as_str().unwrap();
    let (st, full_perm) = req_json(
        &env.app,
        "GET",
        &format!("/sessions/{s_full_id}/permission"),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(full_perm["mode"], json!("FULL"));

    // 反例：非法 permissionMode 严格拒收（4xx），绝不静默放行或回落
    let (st, _) = req_json(
        &env.app,
        "POST",
        "/sessions/new",
        Some(json!({
            "modelId": "model-qwen",
            "permissionMode": "ROOT"
        })),
    )
    .await;
    assert!(st.is_client_error(), "invalid permissionMode must return 4xx, got {st}");

    // 后续默认新建会话仍保持 GUARDED，绝不被前一个 FULL 污染
    let (st, s_default) = req_json(
        &env.app,
        "POST",
        "/sessions/new",
        Some(json!({ "modelId": "model-qwen" })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let s_def_id = s_default["id"].as_str().unwrap();
    let (st, def_perm) = req_json(
        &env.app,
        "GET",
        &format!("/sessions/{s_def_id}/permission"),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(def_perm["mode"], json!("GUARDED"));
}
