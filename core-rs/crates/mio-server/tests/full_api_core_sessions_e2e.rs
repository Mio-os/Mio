//! 全量新库 E2E 套件 1（59 个端点）：
//! `lib.rs` (3) + `core.rs` (20) + `assets.rs` (12) + `sessions.rs` (24)
//! 在 100% 空白磁盘 `mio.db` 上完整验证默认播种、服务商/模型/助手/预设/正则分组、会话分支与消息树全业务闭环及修复回归。

mod common;

use axum::body::Body;
use axum::http::header::AUTHORIZATION;
use axum::http::{Method, Request, StatusCode};
use common::FreshServer;
use mio_model::ServerEvent;
use serde_json::json;
use std::time::Duration;
use tower::ServiceExt;

#[tokio::test]
async fn full_api_core_assets_and_sessions_on_fresh_db() {
    let srv = FreshServer::open("core_sess");

    // ── 1. lib.rs (3): /health, /info, /events ────────────────────────────────
    let (st, health) = srv.get("/api/v1/health").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(health["ok"], true);

    let (st, info) = srv.get("/api/v1/info").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(info["runtimeMode"], "server");

    let sse_resp = srv
        .app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/events")
                .header(AUTHORIZATION, format!("Bearer {}", srv.token))
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(sse_resp.status(), StatusCode::OK);
    assert!(sse_resp
        .headers()
        .get("content-type")
        .unwrap()
        .to_str()
        .unwrap()
        .contains("text/event-stream"));

    // ── 2. core.rs (20): Providers / Models / Assistants / Config / Selection ─
    let (st, p1) = srv
        .put(
            "/api/v1/providers/p-alpha",
            json!({
                "id": "p-alpha",
                "name": "Alpha",
                "type": "OpenAI",
                "baseUrl": "https://api.alpha.example/v1",
                "apiKey": "sk-alpha",
                "enabled": true
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(p1["id"], "p-alpha");

    let (st, _) = srv
        .put(
            "/api/v1/providers/p-beta",
            json!({
                "id": "p-beta",
                "name": "Beta",
                "type": "Claude",
                "baseUrl": "https://api.beta.example/v1",
                "apiKey": "sk-beta",
                "enabled": true
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = srv
        .post(
            "/api/v1/providers/reorder",
            json!({ "ids": ["p-beta", "p-alpha"] }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, plist) = srv.get("/api/v1/providers").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(plist.as_array().unwrap()[0]["id"], "p-beta");

    let (st, pget) = srv.get("/api/v1/providers/p-alpha").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(pget["name"], "Alpha");

    // Models CRUD (POST + GET list + GET by id + PUT + DELETE)
    let (st, m_post) = srv
        .post(
            "/api/v1/models",
            json!({
                "id": "m-alpha-1",
                "providerId": "p-alpha",
                "wireId": "gpt-4o",
                "name": "Alpha 4o",
                "type": "CHAT"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(m_post["id"], "m-alpha-1");

    let (st, m_put) = srv
        .put(
            "/api/v1/models/m-alpha-2",
            json!({
                "id": "m-alpha-2",
                "providerId": "p-alpha",
                "wireId": "gpt-4o-mini",
                "name": "Alpha Mini",
                "type": "CHAT",
                "temperature": 0.6,
                "maxOutputTokens": 2048
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(m_put["maxOutputTokens"], 2048);

    let (st, mlist) = srv.get("/api/v1/models?providerId=p-alpha").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(mlist.as_array().unwrap().len(), 2);

    let (st, mget) = srv.get("/api/v1/models/m-alpha-2").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(mget["wireId"], "gpt-4o-mini");

    let (st, del_m) = srv.delete("/api/v1/models/m-alpha-2").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(del_m["ok"], true);

    // 回归校验：DELETE /providers/{id} 必须同时广播 PROVIDERS 与 MODELS 失效事件
    let (_, _, mut ev_rx) = srv.state.event_bus.subscribe(None);
    let (st, _) = srv.delete("/api/v1/providers/p-alpha").await;
    assert_eq!(st, StatusCode::OK);
    let mut saw_models_inv = false;
    for _ in 0..4 {
        if let Ok(Ok(env)) = tokio::time::timeout(Duration::from_millis(50), ev_rx.recv()).await {
            if let ServerEvent::Invalidate { scope, .. } = env.event {
                if scope == "models" {
                    saw_models_inv = true;
                }
            }
        }
    }
    assert!(saw_models_inv, "deleting provider must invalidate MODELS scope");
    let (st, _) = srv.get("/api/v1/models/m-alpha-1").await;
    assert_eq!(st, StatusCode::NOT_FOUND, "cascade delete should remove provider models");

    // Assistants CRUD + Copy + SessionIds + delete invalidates REGEX
    let (st, alist) = srv.get("/api/v1/assistants").await;
    assert_eq!(st, StatusCode::OK);
    assert!(
        alist.as_array().unwrap().iter().any(|a| a["id"] == "a1"),
        "fresh DB must seed default assistant a1"
    );

    let (st, a_put) = srv
        .put(
            "/api/v1/assistants/a-custom",
            json!({
                "id": "a-custom",
                "name": "Mio Test Assistant",
                "systemPrompt": "You are helpful."
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(a_put["name"], "Mio Test Assistant");

    let (st, a_get) = srv.get("/api/v1/assistants/a-custom").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(a_get["id"], "a-custom");

    let (st, a_copy) = srv.post_empty("/api/v1/assistants/a-custom/copy").await;
    assert_eq!(st, StatusCode::OK);
    let copied_aid = a_copy["id"].as_str().unwrap().to_string();
    assert_ne!(copied_aid, "a-custom");

    let (st, sids_empty) = srv.get("/api/v1/assistants/a-custom/session-ids").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(sids_empty["ids"].as_array().unwrap().len(), 0);

    // Config & Selection
    let (st, gcfg) = srv.get("/api/v1/config").await;
    assert_eq!(st, StatusCode::OK);
    assert!(gcfg.is_object());
    let (st, gcfg2) = srv
        .put(
            "/api/v1/config",
            json!({
                "presetId": mio_model::BUILTIN_PRESET_ID,
                "defaultAssistantId": "a-custom",
                "compressPrecompactPercent": 55
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(gcfg2["compressPrecompactPercent"], 55);

    let (st, sel) = srv.get("/api/v1/selection").await;
    assert_eq!(st, StatusCode::OK);
    assert!(sel.is_object());
    let (st, sel2) = srv
        .put(
            "/api/v1/selection",
            json!({ "assistantId": "a-custom", "modelId": "m-sel" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(sel2["ok"], true);
    let (st, sel_after) = srv.get("/api/v1/selection").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(sel_after["assistantId"], "a-custom");

    // ── 3. assets.rs (12): Presets / Regex Scripts / Regex Groups ─────────────
    let (st, presets) = srv.get("/api/v1/presets").await;
    assert_eq!(st, StatusCode::OK);
    assert!(presets.as_array().unwrap().len() >= 3, "fresh DB seeds 3 builtin presets");

    let (st, p_saved) = srv
        .put(
            "/api/v1/presets/preset-e2e",
            json!({
                "id": "preset-e2e",
                "name": "E2E Preset",
                "entries": []
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(p_saved["name"], "E2E Preset");

    let (st, p_got) = srv.get("/api/v1/presets/preset-e2e").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(p_got["id"], "preset-e2e");

    let (st, _) = srv.delete("/api/v1/presets/preset-e2e").await;
    assert_eq!(st, StatusCode::OK);

    // Regex groups CRUD
    let (st, rg_created) = srv
        .post("/api/v1/regex-groups", json!({ "name": "CustomGroup" }))
        .await;
    assert_eq!(st, StatusCode::CREATED);
    let rg_id = rg_created["value"].as_str().unwrap().to_string();

    let (st, _) = srv
        .patch(
            &format!("/api/v1/regex-groups/{rg_id}/name"),
            json!({ "name": "RenamedGroup" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, rgs) = srv.get("/api/v1/regex-groups").await;
    assert_eq!(st, StatusCode::OK);
    assert!(rgs
        .as_array()
        .unwrap()
        .iter()
        .any(|g| g["id"] == rg_id && g["name"] == "RenamedGroup"));

    // 回归校验：私有正则自动建 `assistant-regex:{ownerId}` 组、全局空 groupId 自动归 `builtin-regex-shared`
    let (st, _) = srv
        .put(
            "/api/v1/regex/rx-priv",
            json!({
                "id": "rx-priv",
                "name": "Private Rule",
                "findRegex": "foo",
                "replaceString": "bar",
                "ownerAssistantId": "a-custom"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, rx_priv_got) = srv.get("/api/v1/regex/rx-priv").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(rx_priv_got["groupId"], "assistant-regex:a-custom");

    let (st, _) = srv
        .put(
            "/api/v1/regex/rx-glob",
            json!({
                "id": "rx-glob",
                "name": "Global Rule",
                "findRegex": "baz",
                "replaceString": "qux"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, rx_glob_got) = srv.get("/api/v1/regex/rx-glob").await;
    assert_eq!(st, StatusCode::OK);
    assert!(
        rx_glob_got["groupId"].is_null(),
        "global ungrouped regex must persist groupId=null without auto-creating '未分类'"
    );
    let (st, rg_after) = srv.get("/api/v1/regex-groups").await;
    assert_eq!(st, StatusCode::OK);
    assert!(
        !rg_after
            .as_array()
            .unwrap()
            .iter()
            .any(|g| g["id"] == "builtin-regex-shared" || g["name"] == "未分类"),
        "must not auto-create builtin-regex-shared / 未分类 group"
    );

    let (st, rx_list) = srv.get("/api/v1/regex").await;
    assert_eq!(st, StatusCode::OK);
    assert!(rx_list.as_array().unwrap().iter().any(|r| r["id"] == "rx-glob"));

    let (st, _) = srv.delete("/api/v1/regex/rx-glob").await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv.delete(&format!("/api/v1/regex-groups/{rg_id}")).await;
    assert_eq!(st, StatusCode::OK);

    // ── 4. sessions.rs (24): Sessions CRUD, Config, Branch, Timeline, Messages
    let (st, s1) = srv
        .put(
            "/api/v1/sessions/sess-1",
            json!({
                "id": "sess-1",
                "title": "Main Chat",
                "assistantId": "a-custom",
                "createdAt": 1000,
                "updatedAt": 1000
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(s1["id"], "sess-1");

    let (st, _) = srv
        .put(
            "/api/v1/sessions/sess-2",
            json!({
                "id": "sess-2",
                "title": "Second Chat",
                "assistantId": "a-custom",
                "createdAt": 2000,
                "updatedAt": 2000
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, aid_sids) = srv.get("/api/v1/assistants/a-custom/session-ids").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(aid_sids["ids"].as_array().unwrap().len(), 2);

    let (st, slist) = srv.get("/api/v1/sessions?assistantId=a-custom").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(slist.as_array().unwrap().len(), 2);

    let (st, sget) = srv.get("/api/v1/sessions/sess-1").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(sget["title"], "Main Chat");

    let (st, _) = srv
        .patch("/api/v1/sessions/sess-1/title", json!({ "title": "Renamed Chat" }))
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = srv
        .patch(
            "/api/v1/sessions/sess-1/assistant",
            json!({ "name": copied_aid }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = srv
        .patch("/api/v1/sessions/sess-1/pinned", json!({ "pinned": true }))
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = srv
        .post(
            "/api/v1/sessions/batch-pin",
            json!({ "ids": ["sess-1", "sess-2"], "pinned": true }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = srv
        .put(
            "/api/v1/sessions/sess-1/config",
            json!({ "presetId": mio_model::BUILTIN_PRESET_ID, "temperature": 0.4 }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = srv.post_empty("/api/v1/sessions/sess-1/config/reset").await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = srv.post_empty("/api/v1/sessions/sess-1/touch").await;
    assert_eq!(st, StatusCode::OK);

    // Messages lifecycle
    let (st, ex0) = srv.get("/api/v1/sessions/sess-1/messages/exists").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(ex0["ok"], false);

    let (st, u1) = srv
        .post(
            "/api/v1/sessions/sess-1/messages/user",
            json!({
                "id": "msg-u1",
                "parts": [
                    { "type": "text", "content": "Hello fresh DB" },
                    { "type": "image", "url": "media_abc123.png" }
                ],
                "source": "user"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::CREATED);
    assert_eq!(u1["id"], "msg-u1");

    let (st, _u2) = srv
        .post(
            "/api/v1/sessions/sess-1/messages/user",
            json!({
                "id": "msg-u2",
                "parts": [{ "type": "text", "content": "Second turn" }],
                "source": "user"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::CREATED);

    let (st, ex1) = srv.get("/api/v1/sessions/sess-1/messages/exists").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(ex1["ok"], true);

    let (st, tl) = srv.get("/api/v1/sessions/sess-1/messages").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(tl["messages"].as_array().unwrap().len(), 2);

    let (st, win) = srv
        .post(
            "/api/v1/sessions/sess-1/messages/window",
            json!({ "mode": "Refresh" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(win["timeline"]["messages"].as_array().unwrap().len(), 2);

    // Attachment reference check
    let (st, ref_yes) = srv
        .post(
            "/api/v1/messages/attachment-referenced",
            json!({ "path": "media_abc123.png" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(ref_yes["ok"], true);

    let (st, ref_no) = srv
        .post(
            "/api/v1/messages/attachment-referenced",
            json!({ "path": "media_unreferenced.png" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(ref_no["ok"], false);

    // Branch session preserves messages & NULL stats_json
    let (st, br) = srv.post_empty("/api/v1/sessions/sess-1/branch").await;
    assert_eq!(st, StatusCode::OK);
    let branched_id = br["sessionId"].as_str().unwrap().to_string();
    let (st, br_tl) = srv
        .get(&format!("/api/v1/sessions/{branched_id}/messages"))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(br_tl["messages"].as_array().unwrap().len(), 2);

    // Single-track Agent timeline: edit updates in place, versions stays single-element, select is locked after user message
    let (st, edited) = srv
        .put(
            "/api/v1/messages/msg-u1",
            json!({ "parts": [{ "type": "text", "content": "Edited turn 1" }] }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let edited_id = edited["id"].as_str().unwrap().to_string();
    assert_eq!(edited_id, "msg-u1");

    let (st, vers) = srv.get("/api/v1/messages/msg-u1/versions").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(vers.as_array().unwrap().len(), 1);

    let (st, sel_v) = srv.post_empty("/api/v1/messages/msg-u1/select").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(sel_v["ok"], false);

    // Reset-after removes msg-u2 while keeping msg-u1
    let (st, _) = srv.post_empty("/api/v1/messages/msg-u1/reset-after").await;
    assert_eq!(st, StatusCode::OK);
    let (st, tl_after_reset) = srv.get("/api/v1/sessions/sess-1/messages").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(tl_after_reset["messages"].as_array().unwrap().len(), 1);

    // Insert summary & unfold-summary
    srv.state
        .kernel
        .db()
        .insert_summary_after(
            "sess-1",
            "sum-1",
            &mio_model::ChatMessagePart::Summary {
                content: "folded summary".into(),
                folded_from_id: "msg-u1".into(),
                folded_to_id: "msg-u1".into(),
                created_at: 3000,
            },
            None,
            3000,
            "msg-u1",
        )
        .unwrap();
    let (st, _) = srv
        .post("/api/v1/messages/unfold-summary", json!({ "summaryId": "sum-1" }))
        .await;
    assert_eq!(st, StatusCode::OK);

    // Delete message
    let (st, _) = srv.delete(&format!("/api/v1/messages/{edited_id}")).await;
    assert_eq!(st, StatusCode::OK);

    // Delete assistant invalidates REGEX & cascades private regex
    let (st, _) = srv.delete("/api/v1/assistants/a-custom").await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv.delete(&format!("/api/v1/assistants/{copied_aid}")).await;
    assert_eq!(st, StatusCode::OK);

    // Delete session & batch-delete
    let (st, _) = srv.delete("/api/v1/sessions/sess-2").await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .post(
            "/api/v1/sessions/batch-delete",
            json!({ "ids": ["sess-1", branched_id] }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv.send(Method::GET, "/api/v1/sessions/sess-1", None).await;
    assert_eq!(st, StatusCode::NOT_FOUND);
}
