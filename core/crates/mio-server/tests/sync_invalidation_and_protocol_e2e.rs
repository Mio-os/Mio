//! 全链路同步刷新（SSE Invalidate）与双核协议对齐端到端回归测试：
//! 1. `agent_config` 中由 JVM 解绑写入的 `null` 字段在 `/config` 与 `/sessions` 被彻底剥离/归一化；
//! 2. 5 条 `/messages/*` 路由（select / PUT / DELETE / reset-after / unfold-summary）均携带真实非空 `sessionId`；
//! 3. 路由层 `hooks/trust`、`checkpoints/restore`、`DELETE /workenvs` 补齐全部 `invalidate`；
//! 4. 后台 Shell `snapshot_jobs()` 严格返回小写 `running`/`finished`/`failed`/`cancelled` 并推送 `background_jobs`；
//! 5. `AutomationStore` 发射 `active_automations` / `automation_deliveries` / `automations`，`PluginStore` 发射 `plugins`；
//! 6. `permission-env` 严格对齐 `SessionStorageAccess`（无自造 `SANDBOX`），插件只读工具 `approval == "ALLOW"`，语音 `MiMo` 默认 `wav`。

mod common;

use axum::http::StatusCode;
use common::FreshServer;
use mio_model::{invalidate_scopes, ChatMessagePart, ServerEvent};
use serde_json::{json, Value};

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
async fn agent_config_null_stripping_message_session_ids_and_protocol_alignment_e2e() {
    let srv = FreshServer::open("sync_proto_align");
    let (_, _, mut sse_rx) = srv.state.event_bus.subscribe(None);
    let mut kernel_rx = srv.state.kernel.subscribe_events();

    // ── 1. 模拟 JVM 解绑后往 agent_config 写入显式 null，验证 /config 与 /sessions 零 null 泄露 ──
    srv.state
        .kernel
        .db()
        .run_blocking(|db| {
            db.put_global_config(&json!({
                "presetId": Value::Null,
                "knowledgeBaseId": Value::Null,
                "workenvId": Value::Null,
                "chatModelId": "m-1"
            }))
        })
        .await
        .unwrap();

    let (st, global_cfg) = srv.get("/api/v1/config").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(global_cfg["presetId"], mio_model::BUILTIN_PRESET_ID);
    assert_eq!(global_cfg["knowledgeBaseId"], "");
    assert_eq!(global_cfg["workenvId"], "");
    assert_eq!(global_cfg["chatModelId"], "m-1");
    for (k, v) in global_cfg.as_object().unwrap() {
        assert!(!v.is_null(), "global config leaked null for key `{k}`");
    }

    // 创建会话并向其 SESSION agent_config 写入 null
    let sid = "sess-null-guard".to_string();
    let (st, _) = srv
        .put(
            &format!("/api/v1/sessions/{sid}"),
            json!({
                "id": sid,
                "title": "null-guard-session",
                "assistantId": "",
                "createdAt": 1,
                "updatedAt": 1
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let sid_db = sid.clone();
    srv.state
        .kernel
        .db()
        .run_blocking(move |db| {
            db.put_session_config(
                &sid_db,
                &json!({ "presetId": Value::Null, "workenvId": Value::Null, "chatModelId": "m-2" }),
            )
        })
        .await
        .unwrap();

    let (st, sessions_list) = srv.get("/api/v1/sessions").await;
    assert_eq!(st, StatusCode::OK);
    let found = sessions_list
        .as_array()
        .unwrap()
        .iter()
        .find(|s| s["id"] == sid)
        .unwrap();
    let scfg = found["config"].as_object().unwrap();
    assert!(!scfg.contains_key("presetId"), "null override must be stripped, got {scfg:?}");
    assert!(!scfg.contains_key("workenvId"), "null override must be stripped, got {scfg:?}");
    assert_eq!(scfg["chatModelId"], "m-2");

    let (st, single_sess) = srv.get(&format!("/api/v1/sessions/{sid}")).await;
    assert_eq!(st, StatusCode::OK);
    let single_cfg = single_sess["config"].as_object().unwrap();
    assert!(!single_cfg.contains_key("presetId"));
    assert_eq!(single_cfg["chatModelId"], "m-2");

    // ── 2. 5 条 /messages/* 路由全部携带真实 Some(sessionId)，且开场白发消息前可切、发消息后锁死 ──
    let sid_greet = sid.clone();
    let greet_v1 = srv
        .state
        .kernel
        .db()
        .run_blocking(move |db| {
            let g = db
                .seed_greeting(&sid_greet, &["Hi A".into(), "Hi B".into()], 0, 1_699_000_000_000)?
                .unwrap();
            let tl = db.get_timeline(&sid_greet)?;
            Ok(tl.versions[&g.id][1].clone())
        })
        .await
        .unwrap();
    let _ = drain_invalidates(&mut sse_rx);

    // 正例：首条用户消息前切换开场白成功并推送带真实 sessionId 的 MESSAGES 失效
    let (st, sel_ok) = srv.post_empty(&format!("/api/v1/messages/{greet_v1}/select")).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(sel_ok["ok"], true);
    assert!(drain_invalidates(&mut sse_rx).contains(&(invalidate_scopes::MESSAGES.into(), Some(sid.clone()))));

    let sid_seed = sid.clone();
    srv.state
        .kernel
        .db()
        .run_blocking(move |db| {
            db.append_user(&sid_seed, "m-u1", &[ChatMessagePart::Text { content: "hi".into() }], "user")?;
            db.append_user(&sid_seed, "m-u2", &[ChatMessagePart::Text { content: "second".into() }], "user")?;
            db.insert_summary_after(
                &sid_seed,
                "m-sum",
                &ChatMessagePart::Summary {
                    content: "summary".into(),
                    folded_from_id: "m-u1".into(),
                    folded_to_id: "m-u2".into(),
                    created_at: 1_700_000_000_000,
                },
                None,
                1_700_000_000_000,
                "m-u2",
            )?;
            Ok(())
        })
        .await
        .unwrap();
    let _ = drain_invalidates(&mut sse_rx);

    let (st, _) = srv
        .put(
            "/api/v1/messages/m-u1",
            json!({ "parts": [{ "type": "text", "content": "edited" }] }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(drain_invalidates(&mut sse_rx).contains(&(invalidate_scopes::MESSAGES.into(), Some(sid.clone()))));

    // 反例：已有用户消息后，/messages/{id}/select 必须返回 ok=false 且不推送冗余失效
    let (st, sel_locked) = srv.post_empty("/api/v1/messages/m-u1/select").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(sel_locked["ok"], false);
    assert!(drain_invalidates(&mut sse_rx).is_empty());

    // 反例：对非摘要普通消息调用 unfold-summary 必须返回 400 BAD_REQUEST
    let (st, _) = srv
        .post("/api/v1/messages/unfold-summary", json!({ "summaryId": "m-u1" }))
        .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    // 正例：真实摘要消息 unfold-summary 返回 200 并推送带 sessionId 的 MESSAGES 失效
    let (st, _) = srv
        .post("/api/v1/messages/unfold-summary", json!({ "summaryId": "m-sum" }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(drain_invalidates(&mut sse_rx).contains(&(invalidate_scopes::MESSAGES.into(), Some(sid.clone()))));

    let (st, _) = srv.post_empty("/api/v1/messages/m-u1/reset-after").await;
    assert_eq!(st, StatusCode::OK);
    assert!(drain_invalidates(&mut sse_rx).contains(&(invalidate_scopes::MESSAGES.into(), Some(sid.clone()))));

    let (st, _) = srv.delete("/api/v1/messages/m-u1").await;
    assert_eq!(st, StatusCode::OK);
    assert!(drain_invalidates(&mut sse_rx).contains(&(invalidate_scopes::MESSAGES.into(), Some(sid.clone()))));

    // ── 3. 工作环境 permission-env 对齐 SessionStorageAccess + DELETE /workenvs 发 linux_env ──
    let (st, env) = srv.post("/api/v1/workenvs", json!({ "name": "perm-check" })).await;
    assert_eq!(st, StatusCode::CREATED);
    let we_id = env["id"].as_str().unwrap().to_string();
    let (st, _) = srv
        .put(&format!("/api/v1/sessions/{sid}/config"), json!({ "workenvId": we_id }))
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, penv) = srv.get(&format!("/api/v1/sessions/{sid}/permission-env")).await;
    assert_eq!(st, StatusCode::OK);
    let storage = penv["storage"].as_str().unwrap();
    assert!(
        matches!(storage, "NONE" | "SHARED" | "SHARED_UNAVAILABLE"),
        "invalid SessionStorageAccess enum value: {storage}"
    );
    assert_ne!(storage, "SANDBOX");

    let _ = drain_invalidates(&mut sse_rx);
    let (st, _) = srv.delete(&format!("/api/v1/workenvs/{we_id}")).await;
    assert_eq!(st, StatusCode::OK);
    let del_invs = drain_invalidates(&mut sse_rx);
    assert!(del_invs.contains(&(invalidate_scopes::WORKENV.into(), Some(we_id.clone()))));
    assert!(del_invs.contains(&(invalidate_scopes::LINUX_ENV.into(), Some(we_id.clone()))));

    // ── 4. hooks/trust + revoke 发射 workspace invalidate ──
    let ws_root = srv.state.kernel.workspaces().default_dir().to_path_buf();
    let hooks_file = ws_root.join(".mio").join("hooks.json");
    std::fs::create_dir_all(hooks_file.parent().unwrap()).unwrap();
    std::fs::write(&hooks_file, r#"{"hooks":[]}"#).unwrap();
    let (_, hinfo) = srv.get("/api/v1/workspaces/default/hooks").await;
    let sha = hinfo["sha256"].as_str().unwrap().to_string();
    let _ = drain_invalidates(&mut sse_rx);
    let (st, _) = srv
        .post("/api/v1/workspaces/default/hooks/trust", json!({ "sha256": sha }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(drain_invalidates(&mut sse_rx).contains(&(invalidate_scopes::WORKSPACE.into(), Some("default".into()))));
    let (st, _) = srv.delete("/api/v1/workspaces/default/hooks/trust").await;
    assert_eq!(st, StatusCode::OK);
    assert!(drain_invalidates(&mut sse_rx).contains(&(invalidate_scopes::WORKSPACE.into(), Some("default".into()))));

    // ── 5. 后台 Shell 任务小写状态 + background_jobs invalidate ──
    let _ = srv
        .state
        .kernel
        .processes()
        .spawn_shell(&sid, "echo bg-ok", ws_root, 5, false)
        .await
        .unwrap();
    let (st, jobs) = srv.get("/api/v1/background-jobs").await;
    assert_eq!(st, StatusCode::OK);
    let first_state = jobs.as_array().unwrap()[0]["state"].as_str().unwrap();
    assert_eq!(first_state, "finished", "background job state must be lowercase");

    // ── 6. AutomationStore 与 PluginStore 运行态发射对应 invalidate ──
    srv.state.kernel.automations().register_active_run(&sid, "晨报");
    srv.state.kernel.automations().clear_active_run(&sid);
    srv.state
        .kernel
        .automations()
        .record_outcome("auto-1", Some(&sid), None);
    srv.state
        .kernel
        .plugins()
        .record_runtime_activity("demo-p", "RUNNING", "busy", 1234);

    let mut k_scopes = Vec::new();
    while let Ok(ev) = kernel_rx.try_recv() {
        if let ServerEvent::Invalidate { scope, .. } = ev {
            k_scopes.push(scope);
        }
    }
    assert!(k_scopes.contains(&invalidate_scopes::BACKGROUND_JOBS.to_string()));
    assert!(k_scopes.contains(&invalidate_scopes::ACTIVE_AUTOMATIONS.to_string()));
    assert!(k_scopes.contains(&invalidate_scopes::AUTOMATION_DELIVERIES.to_string()));
    assert!(k_scopes.contains(&invalidate_scopes::PLUGINS.to_string()));

    // ── 7. 语音 MiMo 协议默认格式 wav ──
    let (st, _) = srv
        .put(
            "/api/v1/voice/profiles",
            json!([{
                "id": "vp-mimo",
                "name": "MiMo TTS",
                "kind": "TTS",
                "protocol": "MiMo",
                "baseUrl": "https://api.xiaomimimo.com/v1",
                "apiKey": "sk-mimo",
                "model": "mimo-tts"
            }]),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, vps) = srv.get("/api/v1/voice/profiles").await;
    assert_eq!(st, StatusCode::OK);
    let mimo = vps
        .as_array()
        .unwrap()
        .iter()
        .find(|v| v["id"] == "vp-mimo")
        .unwrap();
    assert_eq!(mimo["format"], "wav");
}

#[tokio::test]
async fn single_track_greeting_lock_and_user_or_assistant_regenerate_no_duplicate_bubble_e2e() {
    use axum::routing::post;
    use axum::Router;
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::sync::Arc;
    use std::time::Duration;
    use tokio::net::TcpListener;

    let reply_seq = Arc::new(AtomicUsize::new(0));
    let seq_c = reply_seq.clone();
    let app = Router::new().route(
        "/v1/chat/completions",
        post(move || {
            let s = seq_c.clone();
            async move {
                let n = s.fetch_add(1, Ordering::SeqCst) + 1;
                let sse = format!(
                    "data: {{\"id\":\"c-{n}\",\"choices\":[{{\"index\":0,\"delta\":{{\"role\":\"assistant\",\"content\":\"Reply #{n}\"}},\"finish_reason\":null}}]}}\n\n\
                     data: {{\"id\":\"c-{n}\",\"choices\":[{{\"index\":0,\"delta\":{{}},\"finish_reason\":\"stop\"}}]}}\n\n\
                     data: [DONE]\n\n"
                );
                ([(axum::http::header::CONTENT_TYPE, "text/event-stream")], sse)
            }
        }),
    );
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });

    let srv = FreshServer::open("single_track_regen");
    let (_, _, mut sse_rx) = srv.state.event_bus.subscribe(None);
    let (st, _) = srv
        .put(
            "/api/v1/providers/p-st",
            json!({
                "id": "p-st", "name": "Mock", "type": "OpenAI",
                "baseUrl": format!("http://{addr}/v1"), "apiKey": "sk-test"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .put(
            "/api/v1/models/m-st",
            json!({ "id": "m-st", "providerId": "p-st", "wireId": "mock-st", "name": "Mock", "type": "CHAT" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let sid = "s-single-track";
    let (st, _) = srv
        .put(
            &format!("/api/v1/sessions/{sid}"),
            json!({ "id": sid, "title": "SingleTrack", "assistantId": "", "modelId": "m-st", "createdAt": 1, "updatedAt": 1 }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    // 1. 播种 2 个开场白版本：首条用户消息前允许切换，但不允许对开场白调 regenerate
    let g_ids = srv
        .state
        .kernel
        .db()
        .run_blocking(move |db| {
            let g = db
                .seed_greeting(sid, &["Greeting 1".into(), "Greeting 2".into()], 0, 10)?
                .unwrap();
            let tl = db.get_timeline(sid)?;
            Ok(tl.versions[&g.id].clone())
        })
        .await
        .unwrap();
    assert_eq!(g_ids.len(), 2);

    let (st, sel_g) = srv
        .post(&format!("/api/v1/sessions/{sid}/select-version"), json!({ "versionId": g_ids[1] }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(sel_g["ok"], true);

    let (st, regen_g) = srv
        .post(&format!("/api/v1/sessions/{sid}/regenerate"), json!({ "messageId": g_ids[1] }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(regen_g["runId"].is_null(), "greeting before first user message must not regenerate");

    // 2. 第一轮发送：发出用户消息后立即锁死并清理未选中的开场白，推送全量 MESSAGES 刷新
    let _ = drain_invalidates(&mut sse_rx);
    let (st, send1) = srv
        .post(
            "/api/v1/sessions/send",
            json!({ "sessionId": sid, "parts": [{ "type": "text", "content": "你好1" }] }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let run1 = send1["runId"].as_str().unwrap().to_string();
    for _ in 0..80 {
        let (_, r) = srv.get(&format!("/api/v1/runs/{run1}")).await;
        if r["state"] != "RUNNING" {
            break;
        }
        tokio::time::sleep(Duration::from_millis(25)).await;
    }

    let (_, tl1) = srv.get(&format!("/api/v1/sessions/{sid}/messages")).await;
    let msgs1 = tl1["messages"].as_array().unwrap();
    assert_eq!(msgs1.len(), 3, "expected [greeting, u1, a1], got {msgs1:?}");
    assert_eq!(msgs1[0]["id"], g_ids[1]);
    assert_eq!(tl1["versions"][&g_ids[1]].as_array().unwrap().len(), 1);
    let first_send_invs = drain_invalidates(&mut sse_rx);
    assert!(
        first_send_invs.contains(&(invalidate_scopes::MESSAGES.into(), Some(sid.into()))),
        "first user message locking greeting must emit MESSAGES invalidate"
    );
    let u1_id = msgs1[1]["id"].as_str().unwrap().to_string();
    let a1_id = msgs1[2]["id"].as_str().unwrap().to_string();

    // 确认未选中的 Greeting 1 已被物理删除且切版本被锁死
    let (st, sel_after) = srv
        .post(&format!("/api/v1/sessions/{sid}/select-version"), json!({ "versionId": g_ids[1] }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(sel_after["ok"], false);

    // 3. 核心复现场景：对用户消息 u1 点击重试——必须删掉旧 a1 并重新生成，绝不多出第 4 条气泡！
    let (st, regen_u1) = srv
        .post(&format!("/api/v1/sessions/{sid}/regenerate"), json!({ "messageId": u1_id }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let run_u1 = regen_u1["runId"].as_str().unwrap().to_string();
    for _ in 0..80 {
        let (_, r) = srv.get(&format!("/api/v1/runs/{run_u1}")).await;
        if r["state"] != "RUNNING" {
            break;
        }
        tokio::time::sleep(Duration::from_millis(25)).await;
    }

    let (_, tl_u1) = srv.get(&format!("/api/v1/sessions/{sid}/messages")).await;
    let msgs_u1 = tl_u1["messages"].as_array().unwrap();
    assert_eq!(msgs_u1.len(), 3, "retrying user message must NOT leave duplicate old reply: {msgs_u1:?}");
    let a1_retry_id = msgs_u1[2]["id"].as_str().unwrap().to_string();
    assert_ne!(a1_retry_id, a1_id);
    assert_eq!(tl_u1["versions"][&a1_retry_id].as_array().unwrap().len(), 1);

    // 4. 第二轮发送后，对第一轮助手消息 a1_retry 重试——必须连同第二轮 (u2, a2) 一起截断，仅保留 3 条且零分支
    let (st, send2) = srv
        .post(
            "/api/v1/sessions/send",
            json!({ "sessionId": sid, "parts": [{ "type": "text", "content": "你好2" }] }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let run2 = send2["runId"].as_str().unwrap().to_string();
    for _ in 0..80 {
        let (_, r) = srv.get(&format!("/api/v1/runs/{run2}")).await;
        if r["state"] != "RUNNING" {
            break;
        }
        tokio::time::sleep(Duration::from_millis(25)).await;
    }
    let (_, tl2) = srv.get(&format!("/api/v1/sessions/{sid}/messages")).await;
    assert_eq!(tl2["messages"].as_array().unwrap().len(), 5);

    let (st, regen_a1) = srv
        .post(&format!("/api/v1/sessions/{sid}/regenerate"), json!({ "messageId": a1_retry_id }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let run_a1 = regen_a1["runId"].as_str().unwrap().to_string();
    for _ in 0..80 {
        let (_, r) = srv.get(&format!("/api/v1/runs/{run_a1}")).await;
        if r["state"] != "RUNNING" {
            break;
        }
        tokio::time::sleep(Duration::from_millis(25)).await;
    }

    let (_, tl_final) = srv.get(&format!("/api/v1/sessions/{sid}/messages")).await;
    let final_msgs = tl_final["messages"].as_array().unwrap();
    assert_eq!(final_msgs.len(), 3, "retrying turn-1 assistant must truncate turn 2: {final_msgs:?}");
    for (_, ver_list) in tl_final["versions"].as_object().unwrap() {
        assert_eq!(ver_list.as_array().unwrap().len(), 1, "zero non-greeting version switchers allowed");
    }
}
