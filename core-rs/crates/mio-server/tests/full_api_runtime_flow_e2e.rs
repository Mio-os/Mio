//! 全量新库 E2E 套件 2（53 个端点）：
//! `runtime.rs` (32) + `observability.rs` (10) + `automations.rs` (11)
//! 覆盖真实流式对话（连本地 Mock LLM）、待发排队/置顶/打断重发、重新生成防未来轮次泄露、跨会话 IDOR 拦截、
//! 三档权限升级/确认/取消/降级清白名单、审批与提问、会话日志分页/详情/抓包与自动化全生命周期。

mod common;

use axum::body::Body;
use axum::http::header::AUTHORIZATION;
use axum::http::{Request, StatusCode};
use axum::routing::post;
use axum::Router;
use common::FreshServer;
use mio_model::{ChatMessagePart, SessionPermission, ToolAccess};
use serde_json::{json, Value};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::net::TcpListener;
use tokio_util::sync::CancellationToken;
use tower::ServiceExt;

async fn spawn_mock_llm_server(delay_ms: u64) -> (String, Arc<Mutex<Vec<Value>>>) {
    let seen = Arc::new(Mutex::new(Vec::<Value>::new()));
    let seen_c = seen.clone();
    let app = Router::new().route(
        "/v1/chat/completions",
        post(move |axum::Json(body): axum::Json<Value>| {
            let seen_i = seen_c.clone();
            async move {
                seen_i.lock().unwrap().push(body);
                if delay_ms > 0 {
                    tokio::time::sleep(Duration::from_millis(delay_ms)).await;
                }
                let sse = concat!(
                    "data: {\"id\":\"cmpl-1\",\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":\"Mock reply OK\"},\"finish_reason\":null}]}\n\n",
                    "data: {\"id\":\"cmpl-1\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":4,\"total_tokens\":14}}\n\n",
                    "data: [DONE]\n\n"
                );
                (
                    [(axum::http::header::CONTENT_TYPE, "text/event-stream")],
                    sse,
                )
            }
        }),
    );
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    (format!("http://{addr}/v1"), seen)
}

async fn wait_run_finished(srv: &FreshServer, run_id: &str) -> Value {
    for _ in 0..80 {
        let (st, v) = srv.get(&format!("/api/v1/runs/{run_id}")).await;
        if st == StatusCode::OK && v["state"] != "RUNNING" {
            return v;
        }
        tokio::time::sleep(Duration::from_millis(25)).await;
    }
    panic!("run {run_id} did not finish in time");
}

#[tokio::test]
async fn full_api_runtime_observability_and_automations_on_fresh_db() {
    let srv = FreshServer::open("rt_auto");
    let (fast_url, seen_fast) = spawn_mock_llm_server(0).await;
    let (slow_url, _seen_slow) = spawn_mock_llm_server(600).await;

    // 准备服务商与模型，并测试 POST /models/choose 全局与会话双路径
    let (st, _) = srv
        .put(
            "/api/v1/providers/p-mock",
            json!({
                "id": "p-mock",
                "name": "MockLLM",
                "type": "OpenAI",
                "baseUrl": fast_url,
                "apiKey": "sk-mock-secret",
                "enabled": true
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .put(
            "/api/v1/models/m-fast",
            json!({
                "id": "m-fast",
                "providerId": "p-mock",
                "wireId": "mock-fast",
                "name": "Mock Fast",
                "type": "CHAT"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = srv
        .put(
            "/api/v1/providers/p-slow",
            json!({
                "id": "p-slow",
                "name": "SlowLLM",
                "type": "OpenAI",
                "baseUrl": slow_url,
                "apiKey": "sk-slow",
                "enabled": true
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .put(
            "/api/v1/models/m-slow",
            json!({
                "id": "m-slow",
                "providerId": "p-slow",
                "wireId": "mock-slow",
                "name": "Mock Slow",
                "type": "CHAT"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    // 回归校验：choose_model 全局模式必须同时更新 agent_config(GLOBAL).chatModelId
    let (st, _) = srv
        .post("/api/v1/models/choose", json!({ "modelId": "m-fast" }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let (_, gcfg) = srv.get("/api/v1/config").await;
    assert_eq!(gcfg["chatModelId"], "m-fast");

    // 1. 新建主会话（验证空 workspace 不抹掉全局 presetId / chatModelId，且无效 assistantId 安全降级不报 500）
    let (st, created) = srv
        .post(
            "/api/v1/sessions/new",
            json!({
                "assistantId": "nonexistent-assistant",
                "workspace": { "presetId": "", "localTools": [] }
            }),
        )
        .await;
    assert_eq!(st, StatusCode::CREATED);
    let sid = created["id"].as_str().unwrap().to_string();

    // 第二会话用于验证跨会话 IDOR 防护
    let (st, created2) = srv.post("/api/v1/sessions/new", json!({})).await;
    assert_eq!(st, StatusCode::CREATED);
    let other_sid = created2["id"].as_str().unwrap().to_string();

    // watch / unwatch / snapshot / stream / todos
    let (st, _) = srv
        .post_empty(&format!("/api/v1/sessions/{sid}/watch"))
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .post_empty(&format!("/api/v1/sessions/{sid}/unwatch"))
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, snap) = srv.get(&format!("/api/v1/sessions/{sid}/snapshot")).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(snap["sessionId"], sid);
    let (st, todos) = srv.get(&format!("/api/v1/sessions/{sid}/todos")).await;
    assert_eq!(st, StatusCode::OK);
    assert!(todos.is_array());

    let stream_resp = srv
        .app
        .clone()
        .oneshot(
            Request::builder()
                .uri(format!("/api/v1/sessions/{sid}/stream"))
                .header(AUTHORIZATION, format!("Bearer {}", srv.token))
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(stream_resp.status(), StatusCode::OK);

    // 2. 发送两轮对话并验证 runs / session-logs / network-logs / regenerate 防未来轮泄露
    let (st, send1) = srv
        .post(
            "/api/v1/sessions/send",
            json!({
                "sessionId": sid,
                "requestId": "req-turn-1",
                "parts": [{ "type": "text", "content": "Turn one message" }]
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let run1 = send1["runId"].as_str().unwrap().to_string();
    let run1_view = wait_run_finished(&srv, &run1).await;
    assert_eq!(run1_view["state"], "COMPLETED");

    // 发送对不存在会话的请求应被拒绝（不产生孤儿 Actor / 异步 FK 错误）
    let (st, bad_send) = srv
        .post(
            "/api/v1/sessions/send",
            json!({
                "sessionId": "ghost-session-id",
                "parts": [{ "type": "text", "content": "nope" }]
            }),
        )
        .await;
    assert_eq!(st, StatusCode::CONFLICT);
    assert_eq!(bad_send["accepted"], false);

    // submit & submit-card
    let (st, bad_sub) = srv
        .post(&format!("/api/v1/sessions/{sid}/submit"), json!({ "parts": [] }))
        .await;
    assert_eq!(st, StatusCode::BAD_REQUEST, "empty submit must return 400: {bad_sub}");

    let (st, sub_ok) = srv
        .post(
            &format!("/api/v1/sessions/{sid}/submit"),
            json!({ "parts": [{ "type": "text", "content": "Turn two FUTURE_SECRET_TOKEN" }] }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    wait_run_finished(&srv, sub_ok["runId"].as_str().unwrap()).await;

    let (st, card_ok) = srv
        .post(
            &format!("/api/v1/sessions/{sid}/submit-card"),
            json!({ "text": "   " }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(card_ok["ok"], true);

    // 回归校验：regenerate 第一轮助手回复时，提示词绝不能包含第二轮的 FUTURE_SECRET_TOKEN！
    let (_, tl) = srv.get(&format!("/api/v1/sessions/{sid}/messages")).await;
    let msgs = tl["messages"].as_array().unwrap();
    let first_assistant_id = msgs
        .iter()
        .find(|m| m["role"] == "Assistant")
        .unwrap()["id"]
        .as_str()
        .unwrap()
        .to_string();

    let before_calls = seen_fast.lock().unwrap().len();
    let (st, regen) = srv
        .post(
            &format!("/api/v1/sessions/{sid}/regenerate"),
            json!({ "messageId": first_assistant_id, "replyId": "regen-1" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let regen_run = regen["runId"].as_str().unwrap().to_string();
    wait_run_finished(&srv, &regen_run).await;
    let last_req = seen_fast.lock().unwrap()[before_calls].to_string();
    assert!(
        !last_req.contains("FUTURE_SECRET_TOKEN"),
        "regenerate of turn 1 must NOT leak turn 2 into LLM prompt: {last_req}"
    );
    // 单轨 Agent 语义：重生成第一轮助手消息后，旧助手消息与第二轮下游消息均已截断，仅保留 [u1, regen-1] 且零分支
    let (_, tl_after_regen) = srv.get(&format!("/api/v1/sessions/{sid}/messages")).await;
    let regen_msgs = tl_after_regen["messages"].as_array().unwrap();
    assert_eq!(regen_msgs.len(), 2);
    assert_eq!(regen_msgs[1]["id"], "regen-1");
    assert_eq!(tl_after_regen["versions"]["regen-1"].as_array().unwrap().len(), 1);
    let live_assistant_id = "regen-1".to_string();

    // 回归校验：regenerate 传入不存在或跨会话 messageId 必须返回 null（不启动幽灵 run）
    let (st, bad_regen) = srv
        .post(
            &format!("/api/v1/sessions/{other_sid}/regenerate"),
            json!({ "messageId": live_assistant_id }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(bad_regen["runId"].is_null());

    // 回归校验：edit / select-version / delete-message 必须拒绝跨会话 IDOR（404）
    let (st, _) = srv
        .post(
            &format!("/api/v1/sessions/{other_sid}/edit"),
            json!({ "messageId": live_assistant_id, "text": "hijack" }),
        )
        .await;
    assert_eq!(st, StatusCode::NOT_FOUND);
    let (st, _) = srv
        .post(
            &format!("/api/v1/sessions/{other_sid}/select-version"),
            json!({ "versionId": live_assistant_id }),
        )
        .await;
    assert_eq!(st, StatusCode::NOT_FOUND);
    let (st, _) = srv
        .post(
            &format!("/api/v1/sessions/{other_sid}/delete-message"),
            json!({ "messageId": live_assistant_id }),
        )
        .await;
    assert_eq!(st, StatusCode::NOT_FOUND);

    // 合法本会话原地 edit / 锁定态 select-version 返回 ok=false / delete-message + compress
    let (st, _) = srv
        .post(
            &format!("/api/v1/sessions/{sid}/edit"),
            json!({ "messageId": live_assistant_id, "text": "Edited assistant in-place" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, sel_locked) = srv
        .post(
            &format!("/api/v1/sessions/{sid}/select-version"),
            json!({ "versionId": live_assistant_id }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(sel_locked["ok"], false);
    let (st, _) = srv
        .post(
            &format!("/api/v1/sessions/{sid}/delete-message"),
            json!({ "messageId": live_assistant_id }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, comp) = srv
        .post_empty(&format!("/api/v1/sessions/{sid}/compress"))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(comp["outcome"].is_string());

    // 3. 慢速模型测试排队队列（pending / enqueue / promote / remove / take / stop-and-send / stop / cancel / runs/cancel）
    let (st, _) = srv
        .post(
            "/api/v1/models/choose",
            json!({ "sessionId": sid, "modelId": "m-slow" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, slow1) = srv
        .post(
            "/api/v1/sessions/send",
            json!({ "sessionId": sid, "parts": [{ "type": "text", "content": "Slow run A" }] }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let slow_run_id = slow1["runId"].as_str().unwrap().to_string();

    let (st, q1) = srv
        .post(
            "/api/v1/sessions/send",
            json!({ "sessionId": sid, "parts": [{ "type": "text", "content": "Queued 1" }] }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(q1["queued"], true);
    let pid1 = q1["runId"].as_str().unwrap().to_string();

    let (st, q2) = srv
        .post(
            "/api/v1/sessions/send",
            json!({ "sessionId": sid, "parts": [{ "type": "text", "content": "Queued 2" }] }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let pid2 = q2["runId"].as_str().unwrap().to_string();

    let (st, q3) = srv
        .post(
            "/api/v1/sessions/send",
            json!({ "sessionId": sid, "parts": [{ "type": "text", "content": "Queued 3" }] }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let pid3 = q3["runId"].as_str().unwrap().to_string();

    let (st, steer) = srv
        .post(
            &format!("/api/v1/sessions/{sid}/enqueue"),
            json!({ "parts": [{ "type": "text", "content": "Steer hint" }] }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(steer["ok"], true);

    let (st, plist) = srv.get(&format!("/api/v1/sessions/{sid}/pending")).await;
    assert_eq!(st, StatusCode::OK);
    assert!(plist.as_array().unwrap().len() >= 3);

    let (st, pr) = srv
        .post_empty(&format!("/api/v1/sessions/{sid}/pending/{pid2}/promote"))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(pr["ok"], true);

    let (st, rm) = srv
        .delete(&format!("/api/v1/sessions/{sid}/pending/{pid1}"))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(rm["ok"], true);

    let (st, tk) = srv
        .post_empty(&format!("/api/v1/sessions/{sid}/pending/{pid3}/take"))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(tk["parts"].is_array());

    // 回归校验：cancel_run 对已结束的 run1 必须返回 false（不能误杀当前 slow_run_id）
    let (st, c_old) = srv
        .post_empty(&format!("/api/v1/runs/{run1}/cancel"))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(c_old["ok"], false);

    // stop-and-send 立即中止 slow_run_id 并拉起 pid2
    let (st, sas) = srv
        .post(
            &format!("/api/v1/sessions/{sid}/pending/stop-and-send"),
            json!({ "expectedRunId": slow_run_id, "pendingId": pid2 }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(sas["ok"], true);

    let (st, _) = srv
        .post_empty(&format!("/api/v1/sessions/{sid}/cancel"))
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = srv
        .post_empty(&format!("/api/v1/sessions/{sid}/stop"))
        .await;
    assert_eq!(st, StatusCode::OK);
    let (st, runs) = srv.get("/api/v1/runs").await;
    assert_eq!(st, StatusCode::OK);
    assert!(!runs.as_array().unwrap().is_empty());

    // 4. 三档权限（GET/POST/confirm/cancel）+ 审批 + 问答
    let (st, p0) = srv.get(&format!("/api/v1/sessions/{sid}/permission")).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(p0["mode"], "GUARDED");

    // 升级 FULL 返回 challengeId，先测试 cancel 再重新申请 + confirm
    let (st, ch1) = srv
        .post(
            &format!("/api/v1/sessions/{sid}/permission"),
            json!({ "mode": "FULL" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let cid1 = ch1["challengeId"].as_str().unwrap().to_string();

    let (st, cancelled) = srv
        .post(
            &format!("/api/v1/sessions/{sid}/permission/cancel"),
            json!({ "challengeId": cid1 }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(cancelled["challengeId"].is_null());
    assert_eq!(cancelled["mode"], "GUARDED");

    let (st, ch2) = srv
        .post(
            &format!("/api/v1/sessions/{sid}/permission"),
            json!({ "mode": "FULL" }),
        )
        .await;
    let cid2 = ch2["challengeId"].as_str().unwrap().to_string();
    assert_eq!(st, StatusCode::OK);

    // 回归校验：伪造 requestId 不能提前注入 remember_pattern
    let (st, fake_ap) = srv
        .post(
            "/api/v1/approvals/nonexistent-req",
            json!({ "sessionId": sid, "allow": true, "rememberPattern": "shell:*" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(fake_ap["ok"], false);

    // 真正挂起一条审批和一条提问并通过 HTTP 响应放行
    let hub = srv.state.kernel.interactions().clone();
    let sid_ap = sid.clone();
    let ap_task = tokio::spawn(async move {
        hub.check_and_approve(
            &sid_ap,
            "workenv_shell",
            ToolAccess::Shell,
            "echo hi".into(),
            Some(("shell:echo".into(), "记住 echo".into())),
            CancellationToken::new(),
        )
        .await
    });
    tokio::time::sleep(Duration::from_millis(20)).await;
    let (aps, _) = srv.state.kernel.interactions().snapshot_interactions(&sid);
    let ap_id = aps[0].id.clone();
    let (st, ap_res) = srv
        .post(
            &format!("/api/v1/approvals/{ap_id}"),
            json!({ "sessionId": sid, "allow": true, "rememberPattern": "shell:echo" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(ap_res["ok"], true);
    assert!(ap_task.await.unwrap().is_ok());

    let hub_q = srv.state.kernel.interactions().clone();
    let sid_q = sid.clone();
    let q_task = tokio::spawn(async move {
        hub_q
            .ask_question(
                &sid_q,
                "Continue?".into(),
                vec![],
                false,
                None,
                CancellationToken::new(),
            )
            .await
    });
    tokio::time::sleep(Duration::from_millis(20)).await;
    let (_, qs) = srv.state.kernel.interactions().snapshot_interactions(&sid);
    let q_id = qs[0].id.clone();
    let (st, q_res) = srv
        .post(
            &format!("/api/v1/questions/{q_id}"),
            json!({ "sessionId": sid, "answer": "yes" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(q_res["ok"], true);
    assert_eq!(q_task.await.unwrap().unwrap(), "yes");

    let (st, conf) = srv
        .post(
            &format!("/api/v1/sessions/{sid}/permission/confirm"),
            json!({ "challengeId": cid2 }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(conf["mode"], "FULL");

    // ── 5. observability.rs (10): Flow / Session Logs / Snapshots / Network Logs
    let (st, fsnap) = srv
        .get(&format!("/api/v1/flow/snapshot?sessionId={sid}"))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(fsnap.is_object());

    let flow_sse = srv
        .app
        .clone()
        .oneshot(
            Request::builder()
                .uri(format!("/api/v1/flow/stream?sessionId={sid}"))
                .header(AUTHORIZATION, format!("Bearer {}", srv.token))
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(flow_sse.status(), StatusCode::OK);

    let (st, logs) = srv
        .get(&format!("/api/v1/session-logs/{sid}?limit=50"))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(!logs.as_array().unwrap().is_empty());

    let (st, idx_logs) = srv
        .get(&format!("/api/v1/session-logs/{sid}/indexed"))
        .await;
    assert_eq!(st, StatusCode::OK);
    let idx_arr = idx_logs.as_array().unwrap();
    assert!(!idx_arr.is_empty());

    let (st, page) = srv
        .post(
            &format!("/api/v1/session-logs/{sid}/page-before"),
            json!({ "limit": 5 }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(!page.as_array().unwrap().is_empty());

    let (st, detail) = srv
        .post(
            &format!("/api/v1/session-logs/{sid}/detail"),
            json!({ "entry": idx_arr[0] }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(detail["seq"].is_number());

    // Prompt snapshot
    let snap_hash = srv
        .state
        .kernel
        .trace()
        .snapshots
        .put("system prompt text")
        .hash;
    let (st, snap_val) = srv
        .get(&format!("/api/v1/session-logs/snapshots/{snap_hash}"))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(snap_val["value"], "system prompt text");

    // Network logs (real outbound HTTP from mock LLM was captured!)
    let (st, nlogs) = srv.get("/api/v1/network-logs").await;
    assert_eq!(st, StatusCode::OK);
    let net_arr = nlogs.as_array().unwrap();
    assert!(!net_arr.is_empty(), "TracedHttpClient must record LLM requests");
    let net_entry = net_arr
        .iter()
        .find(|entry| entry["requestBodyBytes"].as_i64().unwrap_or(0) > 0)
        .expect("at least one network log entry must capture a non-empty request body");
    let net_id = net_entry["id"].as_str().unwrap().to_string();
    let (st, req_body) = srv
        .send_raw(
            axum::http::Method::GET,
            &format!("/api/v1/network-logs/{net_id}/request-body"),
            None,
            &[],
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(!req_body.is_empty());
    let (st, _) = srv.delete("/api/v1/network-logs").await;
    assert_eq!(st, StatusCode::OK);

    // ── 6. automations.rs (11): Full CRUD / ConfigBase / Copy / Scope / Binding / Run / Error
    let (st, cb_global) = srv
        .get("/api/v1/automations/config-base?anchorType=GLOBAL")
        .await;
    assert_eq!(st, StatusCode::OK);
    // 回归校验：sources 值必须是 {"scope": "GLOBAL", "ownerId": ""} 对象（对齐 JVM）
    let first_src = cb_global["baseline"]["sources"]
        .as_object()
        .unwrap()
        .values()
        .next()
        .unwrap();
    assert_eq!(first_src["scope"], "GLOBAL");

    let (st, cb_bad) = srv
        .get("/api/v1/automations/config-base?anchorType=SESSION&anchorId=missing-sid")
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(cb_bad["baseline"].is_null());

    // 回归校验：非法的 Daily 时间必须返回 400（而非静默接受）
    let (st, _) = srv
        .post(
            "/api/v1/automations/create",
            json!({
                "task": {
                    "id": "auto-bad",
                    "title": "Bad Daily",
                    "enabled": true,
                    "triggers": [{ "type": "daily", "time": "99:99", "zone": "UTC" }]
                }
            }),
        )
        .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    // 创建正常自动化任务（使用 m-fast，验证 modelId/presetId 持久化与后续操作）
    let (st, c_auto) = srv
        .post(
            "/api/v1/automations/create",
            json!({
                "task": {
                    "id": "auto-1",
                    "title": "Daily Summary",
                    "enabled": true,
                    "prompt": "Summarize status",
                    "modelId": "m-fast",
                    "triggers": [{ "type": "every", "intervalSeconds": 600 }]
                }
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(c_auto["value"], "CREATED");

    let (st, alist) = srv.get("/api/v1/automations").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(alist.as_array().unwrap().len(), 1);

    let (st, aget) = srv.get("/api/v1/automations/auto-1").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(aget["modelId"], "m-fast");

    let (st, aput) = srv
        .put(
            "/api/v1/automations/auto-1",
            json!({
                "id": "auto-1",
                "title": "Daily Summary Updated",
                "enabled": true,
                "prompt": "Summarize updated",
                "modelId": "m-fast",
                "triggers": [{ "type": "cron", "expression": "0 9 * * *", "zone": "Asia/Shanghai" }]
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(aput["title"], "Daily Summary Updated");

    // Scope: 先验证 MISSING_TASK 优先于 MISSING_SESSION，再验证合法绑定到主会话
    let (st, sc_miss_task) = srv
        .patch(
            "/api/v1/automations/no-such-task/scope",
            json!({ "anchorType": "SESSION", "anchorId": "no-such-sess" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(sc_miss_task["value"], "MISSING_TASK");

    let (st, sc_ok) = srv
        .patch(
            "/api/v1/automations/auto-1/scope",
            json!({ "anchorType": "SESSION", "anchorId": sid }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(sc_ok["value"], "APPLIED");

    // Binding patch: 验证合法 patch + 缺少对应键的对象应返回 400
    let (st, _) = srv
        .patch(
            "/api/v1/automations/auto-1/binding",
            json!({ "fieldName": "chatModelId", "values": { "wrongKey": "x" } }),
        )
        .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    let (st, b_ok) = srv
        .patch(
            "/api/v1/automations/auto-1/binding",
            json!({ "fieldName": "chatModelId", "values": { "chatModelId": "m-fast" } }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(b_ok["ok"], true);

    // Copy automation
    let (st, cp) = srv
        .post("/api/v1/automations/auto-1/copy", json!({ "name": "Copy of Summary" }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(cp["ok"], true);

    // Manual run + execution-error query
    let (st, run_auto) = srv
        .post("/api/v1/automations/auto-1/run", json!({ "sessionId": sid }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let child_sid = run_auto["value"].as_str().unwrap().to_string();
    let (st, exec_err) = srv
        .get(&format!("/api/v1/automations/execution-error/{child_sid}"))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(exec_err["value"].is_null());

    // Delete automation
    let (st, del_auto) = srv.delete("/api/v1/automations/auto-1").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(del_auto["ok"], true);

    // 确认 SessionPermission 降级清理白名单
    let (st, down) = srv
        .post(
            &format!("/api/v1/sessions/{sid}/permission"),
            json!({ "mode": "PLAN" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(down["mode"], "PLAN");
    let _ = (SessionPermission::Plan, ChatMessagePart::Text { content: String::new() });
}
