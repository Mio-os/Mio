//! Mandatory-preset contract E2E tests:
//! 1. Fresh global config defaults to `builtin_default`;
//! 2. `PUT /config`, `PUT /workspaces/{id}/config`, `PUT /sessions/{id}/config` reject blank
//!    and nonexistent `presetId` with HTTP 400;
//! 3. `PUT /workspaces/{id}/config` with `"presetId": null` clears the override and inherits global;
//! 4. `DELETE /presets/{id}` transactionally rewrites bound global/workspace/session configs
//!    to `builtin_default` and emits `PRESETS`, `CONFIG`, and `SESSIONS` invalidations.

mod common;

use axum::http::StatusCode;
use common::FreshServer;
use mio_model::{invalidate_scopes, ServerEvent, BUILTIN_PRESET_ID};
use serde_json::json;

fn drain_invalidates(
    rx: &mut tokio::sync::broadcast::Receiver<mio_model::ServerEventEnvelope>,
) -> Vec<(String, Option<String>)> {
    let mut out = Vec::new();
    while let Ok(env) = rx.try_recv() {
        if let ServerEvent::Invalidate { scope, id, .. } = env.event {
            out.push((scope, id));
        }
    }
    out
}

#[tokio::test]
async fn mandatory_preset_validation_null_inherit_and_delete_rewrite_e2e() {
    let srv = FreshServer::open("mandatory_preset");
    let ws2_dir = std::env::temp_dir().join(format!("mio_ws2_{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&ws2_dir).unwrap();

    // 1. Fresh global config defaults to builtin_default
    let (st, gcfg) = srv.get("/api/v1/config").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(gcfg["presetId"], BUILTIN_PRESET_ID);

    // Create a workspace and a session
    let (st, ws) = srv
        .post(
            "/api/v1/workspaces",
            json!({ "name": "WS2", "path": ws2_dir.to_string_lossy() }),
        )
        .await;
    assert_eq!(st, StatusCode::CREATED);
    let ws_id = ws["id"].as_str().unwrap().to_string();

    let (st, sess) = srv
        .post("/api/v1/sessions/new", json!({ "workspaceId": ws_id }))
        .await;
    assert_eq!(st, StatusCode::CREATED);
    let sid = sess["id"].as_str().unwrap().to_string();
    assert_eq!(sess["config"]["presetId"], BUILTIN_PRESET_ID);

    // 2. Reject blank & nonexistent presetId across all 3 config PUT routes (HTTP 400)
    for bad_preset in ["", "   ", "nonexistent_preset_id"] {
        let (st, _) = srv
            .put("/api/v1/config", json!({ "presetId": bad_preset }))
            .await;
        assert_eq!(
            st,
            StatusCode::BAD_REQUEST,
            "PUT /config must reject presetId={bad_preset:?}"
        );

        let (st, _) = srv
            .put(
                &format!("/api/v1/workspaces/{ws_id}/config"),
                json!({ "presetId": bad_preset }),
            )
            .await;
        assert_eq!(
            st,
            StatusCode::BAD_REQUEST,
            "PUT /workspaces/{ws_id}/config must reject presetId={bad_preset:?}"
        );

        let (st, _) = srv
            .put(
                &format!("/api/v1/sessions/{sid}/config"),
                json!({ "presetId": bad_preset }),
            )
            .await;
        assert_eq!(
            st,
            StatusCode::BAD_REQUEST,
            "PUT /sessions/{sid}/config must reject presetId={bad_preset:?}"
        );
    }

    // 3. Create custom presets, test workspace override + null clear back to global
    let (st, _) = srv
        .put(
            "/api/v1/presets/p-global",
            json!({ "id": "p-global", "name": "Global Custom", "entries": [] }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .put(
            "/api/v1/presets/p-ws",
            json!({ "id": "p-ws", "name": "Workspace Custom", "entries": [] }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = srv
        .put("/api/v1/config", json!({ "presetId": "p-global" }))
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, ws_ov) = srv
        .put(
            &format!("/api/v1/workspaces/{ws_id}/config"),
            json!({ "presetId": "p-ws" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(ws_ov["effective"]["presetId"], "p-ws");
    assert_eq!(ws_ov["overrides"]["presetId"], "p-ws");

    // null clears workspace override and inherits global (p-global)
    let (st, ws_cleared) = srv
        .put(
            &format!("/api/v1/workspaces/{ws_id}/config"),
            json!({ "presetId": null }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(ws_cleared["effective"]["presetId"], "p-global");
    assert!(ws_cleared["overrides"].get("presetId").is_none());

    // 4. Bind p-ws to global, workspace, and session; DELETE p-ws rewrites all 3 to builtin_default
    //    and emits PRESETS, CONFIG, SESSIONS invalidations.
    let (st, _) = srv
        .put("/api/v1/config", json!({ "presetId": "p-ws" }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .put(
            &format!("/api/v1/workspaces/{ws_id}/config"),
            json!({ "presetId": "p-ws" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .put(
            &format!("/api/v1/sessions/{sid}/config"),
            json!({ "presetId": "p-ws" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (_, _, mut sse_rx) = srv.state.event_bus.subscribe(None);
    let (st, del) = srv.delete("/api/v1/presets/p-ws").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(del["ok"], true);

    let invs = drain_invalidates(&mut sse_rx);
    assert!(
        invs.contains(&(invalidate_scopes::PRESETS.to_string(), Some("p-ws".to_string()))),
        "expected PRESETS invalidation, got: {invs:?}"
    );
    assert!(
        invs.contains(&(invalidate_scopes::CONFIG.to_string(), None)),
        "expected CONFIG invalidation, got: {invs:?}"
    );
    assert!(
        invs.contains(&(invalidate_scopes::SESSIONS.to_string(), None)),
        "expected SESSIONS invalidation, got: {invs:?}"
    );

    let (st, g_after) = srv.get("/api/v1/config").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(g_after["presetId"], BUILTIN_PRESET_ID);

    let (st, ws_after) = srv
        .get(&format!("/api/v1/workspaces/{ws_id}/config"))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(ws_after["effective"]["presetId"], BUILTIN_PRESET_ID);
    assert_eq!(ws_after["overrides"]["presetId"], BUILTIN_PRESET_ID);

    let (st, sess_after) = srv.get(&format!("/api/v1/sessions/{sid}")).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(sess_after["config"]["presetId"], BUILTIN_PRESET_ID);

    // 5. POST /api/v1/sessions/new & lazy POST /api/v1/sessions/send reject nonexistent presetId with HTTP 400
    //    and do not persist any dangling session.
    let (st, before_list) = srv.get("/api/v1/sessions").await;
    assert_eq!(st, StatusCode::OK);
    let count_before = before_list.as_array().unwrap().len();

    let (st, _) = srv
        .post(
            "/api/v1/sessions/new",
            json!({ "draftConfig": { "presetId": "nonexistent" } }),
        )
        .await;
    assert_eq!(
        st,
        StatusCode::BAD_REQUEST,
        "POST /sessions/new must reject nonexistent draftConfig.presetId"
    );

    let (st, _) = srv
        .post(
            "/api/v1/sessions/new",
            json!({ "workspace": { "presetId": "nonexistent" } }),
        )
        .await;
    assert_eq!(
        st,
        StatusCode::BAD_REQUEST,
        "POST /sessions/new must reject nonexistent legacy workspace.presetId"
    );

    let (st, _) = srv
        .post(
            "/api/v1/sessions/send",
            json!({
                "newChat": { "draftConfig": { "presetId": "nonexistent" } },
                "parts": [{ "type": "text", "content": "hi" }]
            }),
        )
        .await;
    assert_eq!(
        st,
        StatusCode::BAD_REQUEST,
        "lazy POST /sessions/send must reject nonexistent draftConfig.presetId"
    );

    let (st, after_list) = srv.get("/api/v1/sessions").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(
        after_list.as_array().unwrap().len(),
        count_before,
        "rejected session births must not persist any sessions"
    );

    // Existing custom presetId succeeds on POST /api/v1/sessions/new
    let (st, created_custom) = srv
        .post(
            "/api/v1/sessions/new",
            json!({ "draftConfig": { "presetId": "p-global" } }),
        )
        .await;
    assert_eq!(st, StatusCode::CREATED);
    assert_eq!(created_custom["config"]["presetId"], "p-global");

    let _ = std::fs::remove_dir_all(&ws2_dir);
}
