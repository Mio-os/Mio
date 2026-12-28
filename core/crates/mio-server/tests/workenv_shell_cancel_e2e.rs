//! BUG-0010 全链路 E2E 回归测试（HTTP + SSE + AgentKernel + ProcessManager）：
//! 1. 反例（3 入口取消前台 `workenv_shell`）：`POST /sessions/{id}/stop`、`/sessions/{id}/cancel`、`/runs/{runId}/cancel`
//!    均在 `< 5s` 内完成取消，触发 `Terminal(CANCELLED)` 与 `Invalidate(background_jobs)`，持久化助手消息
//!    `stats.interrupted=true` 且工具卡 `running=false`，同批后续工具绝不执行，`GET /background-jobs`
//!    立即归零运行中任务并落定 `state="cancelled"`，等待超过嵌套子进程 sleep 时长后绝不翻成 `finished`
//!    且不生成标记文件或 `STILL_ALIVE` 输出；
//! 2. 正反例（选择性保留 + 删会话清理）：回合 `/stop` 不误杀已存在的 `run_in_background=true` 与
//!    `wait_seconds` 超时晋升后台作业，而 `DELETE /api/v1/sessions/{id}` 通过 `teardown_session_runtime`
//!    精准终止归属被删会话的全部后台 Shell 作业且不影响其他会话；
//! 3. 正反例（同源兄弟取消）：`job_output(wait_seconds=30)` 观察 `CancellationToken` 秒退且不杀后台作业，
//!    `invoke_plugin_with_tracking` 观察 `CancellationToken` 中止慢 QuickJS 插件且不卡死 `RUNNING`/`ERROR`。

use axum::body::Body;
use axum::http::{Request, StatusCode};
use axum::routing::post;
use axum::Router;
use http_body_util::BodyExt;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::{ChatMessagePart, ServerEvent};
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use mio_tools::ToolCallContext;
use serde_json::{json, Map, Value};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tokio::net::TcpListener;
use tokio_util::sync::CancellationToken;
use tower::ServiceExt;

const TOKEN: &str = "tok-bug0010";

fn nested_sleep_cmd(secs: u64, marker: &Path) -> String {
    #[cfg(target_os = "windows")]
    {
        let escaped = marker.to_string_lossy().replace('\'', "''");
        format!(
            "powershell -NoProfile -NonInteractive -Command \"Start-Sleep -Seconds {secs}; Set-Content -LiteralPath '{escaped}' -Value 'STILL_ALIVE'; Write-Output 'STILL_ALIVE'\""
        )
    }
    #[cfg(not(target_os = "windows"))]
    {
        let escaped = marker.to_string_lossy().replace('\'', "'\\''");
        format!("sh -c \"sleep {secs}; echo STILL_ALIVE > '{escaped}'; echo STILL_ALIVE\"")
    }
}

fn plain_sleep_cmd(secs: u64) -> String {
    #[cfg(target_os = "windows")]
    {
        format!("Start-Sleep -Seconds {secs}")
    }
    #[cfg(not(target_os = "windows"))]
    {
        format!("sleep {secs}")
    }
}

async fn spawn_mock_llm_with_batch(
    next_tool_calls: Arc<Mutex<Vec<Value>>>,
) -> std::net::SocketAddr {
    let mock = Router::new().route(
        "/chat/completions",
        post(move || {
            let queue = Arc::clone(&next_tool_calls);
            async move {
                let calls = {
                    let mut g = queue.lock().unwrap();
                    if g.is_empty() {
                        Vec::new()
                    } else {
                        vec![g.remove(0)]
                    }
                };
                let sse = if let Some(tool_calls_arr) = calls.into_iter().next() {
                    let chunk1 = json!({
                        "id": "chatcmpl-bug0010",
                        "choices": [{
                            "index": 0,
                            "delta": {
                                "role": "assistant",
                                "tool_calls": tool_calls_arr
                            },
                            "finish_reason": null
                        }]
                    });
                    let chunk2 = json!({
                        "id": "chatcmpl-bug0010",
                        "choices": [{
                            "index": 0,
                            "delta": {},
                            "finish_reason": "tool_calls"
                        }]
                    });
                    format!("data: {chunk1}\n\ndata: {chunk2}\n\ndata: [DONE]\n\n")
                } else {
                    "data: {\"id\":\"chatcmpl-done\",\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":\"done\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n".to_string()
                };
                axum::response::Response::builder()
                    .status(StatusCode::OK)
                    .header("content-type", "text/event-stream")
                    .body(Body::from(sse))
                    .unwrap()
            }
        }),
    );
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        axum::serve(listener, mock).await.unwrap();
    });
    addr
}

struct TestEnv {
    app: Router,
    kernel: AgentKernel,
    bus: ServerEventBus,
    data_dir: PathBuf,
}

async fn make_env(llm_addr: std::net::SocketAddr) -> TestEnv {
    let data_dir =
        std::env::temp_dir().join(format!("mio-bug0010-e2e-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&data_dir).unwrap();
    let db = MioDb::open_with_paths(
        data_dir.join("databases").join("mio.db"),
        data_dir.join("part_blobs"),
        data_dir.join("no-backup"),
        None,
    )
    .unwrap();
    let kernel = AgentKernel::with_data_dir(db, data_dir.clone());
    let bus = ServerEventBus::new();
    let bus_fwd = bus.clone();
    let mut rx = kernel.events_sender().subscribe();
    tokio::spawn(async move {
        while let Ok(ev) = rx.recv().await {
            bus_fwd.publish(ev);
        }
    });
    let state = Arc::new(AppState {
        node_id: "node-bug0010".to_string(),
        node_name: "Bug0010 Test Node".to_string(),
        auth: ServerAuth::new(TOKEN.to_string()),
        kernel: kernel.clone(),
        event_bus: bus.clone(),
    });
    let app = build_router(state);

    let (s1, _) = req_json(
        &app,
        "PUT",
        "/api/v1/providers/p-mock",
        Some(json!({
            "id": "p-mock",
            "name": "Mock",
            "type": "OpenAI",
            "baseUrl": format!("http://{llm_addr}"),
            "apiKey": "sk-mock"
        })),
    )
    .await;
    assert_eq!(s1, StatusCode::OK);
    let (s2, _) = req_json(
        &app,
        "POST",
        "/api/v1/models",
        Some(json!({
            "id": "m-mock",
            "wireId": "mio-mock-chat",
            "name": "Mock Chat",
            "providerId": "p-mock",
            "type": "CHAT"
        })),
    )
    .await;
    assert_eq!(s2, StatusCode::OK);
    let (s3, _) = req_json(
        &app,
        "PUT",
        "/api/v1/config",
        Some(json!({
            "chatModelId": "m-mock",
            "localTools": ["workenv_shell", "workenv_write_file", "job_output"]
        })),
    )
    .await;
    assert_eq!(s3, StatusCode::OK);

    TestEnv {
        app,
        kernel,
        bus,
        data_dir,
    }
}

async fn req_json(app: &Router, method: &str, uri: &str, body: Option<Value>) -> (StatusCode, Value) {
    let mut builder = Request::builder()
        .method(method)
        .uri(uri)
        .header("authorization", format!("Bearer {TOKEN}"));
    let body_stream = if let Some(v) = body {
        builder = builder.header("content-type", "application/json");
        Body::from(v.to_string())
    } else {
        Body::empty()
    };
    let resp = app.clone().oneshot(builder.body(body_stream).unwrap()).await.unwrap();
    let status = resp.status();
    let bytes = resp.into_body().collect().await.unwrap().to_bytes();
    let parsed = serde_json::from_slice(&bytes).unwrap_or(Value::Null);
    (status, parsed)
}

async fn wait_for_running_shell_job(app: &Router, sid: &str) -> String {
    let start = Instant::now();
    while start.elapsed() < Duration::from_secs(5) {
        let (st, jobs) = req_json(app, "GET", "/api/v1/background-jobs", None).await;
        assert_eq!(st, StatusCode::OK);
        if let Some(arr) = jobs.as_array() {
            if let Some(job) = arr
                .iter()
                .find(|j| j["sessionId"].as_str() == Some(sid) && j["state"].as_str() == Some("running"))
            {
                return job["id"].as_str().unwrap().to_string();
            }
        }
        tokio::time::sleep(Duration::from_millis(40)).await;
    }
    panic!("expected running background job for session {sid}");
}

#[tokio::test]
async fn stop_cancel_and_run_cancel_kill_foreground_workenv_shell_and_settle_jobs() {
    let queue: Arc<Mutex<Vec<Value>>> = Arc::new(Mutex::new(Vec::new()));
    let llm_addr = spawn_mock_llm_with_batch(Arc::clone(&queue)).await;
    let env = make_env(llm_addr).await;

    let cases: [(&str, u64, bool); 3] = [
        ("stop", 3, true),         // 3s sleep + 等待 3.4s 确认嵌套子进程未复活
        ("cancel", 30, false),     // 30s sleep 验证 /sessions/{id}/cancel < 5s
        ("run_cancel", 30, false), // 30s sleep 验证 /runs/{runId}/cancel < 5s
    ];

    for (idx, (mode, sleep_secs, verify_past_sleep)) in cases.into_iter().enumerate() {
        let marker = env.data_dir.join(format!("marker_{mode}_{idx}.txt"));
        let skipped_file = format!("should_never_exist_{mode}_{idx}.txt");
        let cmd = nested_sleep_cmd(sleep_secs, &marker);
        let shell_args = serde_json::to_string(&json!({
            "command": cmd,
            "wait_seconds": 30
        }))
        .unwrap();
        let write_args = serde_json::to_string(&json!({
            "path": skipped_file,
            "content": "SHOULD_NOT_RUN"
        }))
        .unwrap();
        queue.lock().unwrap().push(json!([
            {
                "index": 0,
                "id": format!("call_shell_{mode}"),
                "type": "function",
                "function": { "name": "workenv_shell", "arguments": shell_args }
            },
            {
                "index": 1,
                "id": format!("call_write_{mode}"),
                "type": "function",
                "function": { "name": "workenv_write_file", "arguments": write_args }
            }
        ]));

        let mut ev_rx = env.bus.subscribe(None).2;
        let (st_send, send_json) = req_json(
            &env.app,
            "POST",
            "/api/v1/sessions/send",
            Some(json!({
                "sessionId": null,
                "newChat": { "assistantId": "", "modelId": "m-mock" },
                "parts": [{ "type": "text", "content": format!("run slow shell ({mode})") }],
                "requestId": format!("req-{mode}-{idx}")
            })),
        )
        .await;
        assert_eq!(st_send, StatusCode::OK);
        let sid = send_json["sessionId"].as_str().unwrap().to_string();
        let run_id = send_json["runId"].as_str().unwrap().to_string();

        // 等待审批卡并点击「允许本次」
        let approval_id = tokio::time::timeout(Duration::from_secs(5), async {
            loop {
                let ev = ev_rx.recv().await.unwrap();
                if let ServerEvent::InteractionsSnapshot {
                    session_id,
                    approvals,
                    ..
                } = ev.event
                {
                    if session_id == sid {
                        if let Some(a) = approvals.iter().find(|a| a.tool_name == "workenv_shell") {
                            break a.id.clone();
                        }
                    }
                }
            }
        })
        .await
        .expect("expected workenv_shell approval card");

        let (st_app, app_res) = req_json(
            &env.app,
            "POST",
            &format!("/api/v1/approvals/{approval_id}"),
            Some(json!({ "sessionId": sid, "allow": true })),
        )
        .await;
        assert_eq!(st_app, StatusCode::OK);
        assert_eq!(app_res["ok"], Value::Bool(true));

        let job_id = wait_for_running_shell_job(&env.app, &sid).await;
        // 给嵌套子进程一点启动时间，还原用户 1s 后点停止的真实时序
        tokio::time::sleep(Duration::from_millis(450)).await;

        let abort_start = Instant::now();
        let abort_uri = match mode {
            "stop" => format!("/api/v1/sessions/{sid}/stop"),
            "cancel" => format!("/api/v1/sessions/{sid}/cancel"),
            "run_cancel" => format!("/api/v1/runs/{run_id}/cancel"),
            _ => unreachable!(),
        };
        let (st_abort, abort_json) = req_json(&env.app, "POST", &abort_uri, None).await;
        assert_eq!(st_abort, StatusCode::OK);
        assert_eq!(abort_json["ok"], Value::Bool(true), "abort {mode} must return ok=true");

        let mut saw_bg_invalidate = false;
        tokio::time::timeout(Duration::from_secs(5), async {
            loop {
                let ev = ev_rx.recv().await.unwrap();
                match ev.event {
                    ServerEvent::Invalidate { scope, .. }
                        if scope == mio_model::invalidate_scopes::BACKGROUND_JOBS =>
                    {
                        saw_bg_invalidate = true;
                    }
                    ServerEvent::Terminal {
                        session_id, kind, ..
                    } if session_id == sid => {
                        assert_eq!(kind, mio_model::terminal_kind::CANCELLED);
                        break;
                    }
                    _ => {}
                }
            }
        })
        .await
        .expect("turn must emit Terminal(CANCELLED) within 5s");

        let elapsed = abort_start.elapsed();
        assert!(
            elapsed < Duration::from_secs(5),
            "abort {mode} took too long: {elapsed:?}"
        );
        assert!(
            saw_bg_invalidate,
            "abort {mode} must emit ServerEvent::Invalidate(background_jobs)"
        );

        // Terminal(CANCELLED) 到达瞬间立刻查询 GET /api/v1/background-jobs：该会话必须 0 个 running 且目标为 cancelled
        let (st_jobs, jobs_json) = req_json(&env.app, "GET", "/api/v1/background-jobs", None).await;
        assert_eq!(st_jobs, StatusCode::OK);
        let jobs_arr = jobs_json.as_array().unwrap();
        let running_for_sid = jobs_arr
            .iter()
            .filter(|j| j["sessionId"].as_str() == Some(&sid) && j["state"].as_str() == Some("running"))
            .count();
        assert_eq!(running_for_sid, 0, "{mode}: must have 0 running jobs immediately");
        let job_row = jobs_arr
            .iter()
            .find(|j| j["id"].as_str() == Some(&job_id))
            .expect("aborted job row must exist");
        assert_eq!(job_row["state"].as_str(), Some("cancelled"));
        assert!(job_row["exit"].is_null());
        assert!(job_row["finishedAt"].as_i64().is_some());

        // 校验落盘助手消息：stats.interrupted=true、tool card running=false，且同批第二个写文件工具未执行
        let tl = env.kernel.db().get_timeline(&sid).unwrap();
        let assistant_msg = tl
            .messages
            .iter()
            .rev()
            .find(|m| m.role == mio_model::ChatRole::Assistant)
            .expect("partial interrupted assistant message must persist");
        let stats = assistant_msg
            .stats
            .as_ref()
            .expect("stats must persist");
        assert_eq!(stats["interrupted"].as_bool(), Some(true));
        assert!(stats["requestCount"].as_i64().unwrap_or(0) >= 1);
        assert!(assistant_msg.parts.iter().any(|p| matches!(
            p,
            ChatMessagePart::Tool { name, running: false, .. } if name == "workenv_shell"
        )));
        assert!(
            !env.kernel
                .workspaces()
                .default_dir()
                .join(&skipped_file)
                .exists(),
            "remaining batch tool call must not execute after cancellation"
        );

        if verify_past_sleep {
            tokio::time::sleep(Duration::from_millis(3_400)).await;
            assert!(
                !marker.exists(),
                "nested powershell survived stop and created marker file!"
            );
            let (_, jobs_after) = req_json(&env.app, "GET", "/api/v1/background-jobs", None).await;
            let row_after = jobs_after
                .as_array()
                .unwrap()
                .iter()
                .find(|j| j["id"].as_str() == Some(&job_id))
                .unwrap();
            assert_eq!(row_after["state"].as_str(), Some("cancelled"));
            assert!(row_after["exit"].is_null());
            let (_, out_json) = req_json(
                &env.app,
                "GET",
                &format!("/api/v1/background-jobs/{job_id}/output"),
                None,
            )
            .await;
            assert!(
                !out_json["output"].as_str().unwrap_or("").contains("STILL_ALIVE"),
                "job output must not contain STILL_ALIVE"
            );
        }
    }

    let _ = std::fs::remove_dir_all(&env.data_dir);
}

#[tokio::test]
async fn stop_preserves_background_jobs_while_delete_session_terminates_them() {
    let queue: Arc<Mutex<Vec<Value>>> = Arc::new(Mutex::new(Vec::new()));
    let llm_addr = spawn_mock_llm_with_batch(Arc::clone(&queue)).await;
    let env = make_env(llm_addr).await;

    let s1 = env
        .kernel
        .create_session(&mio_model::NewChatDto {
            model_id: "m-mock".into(),
            ..Default::default()
        })
        .await
        .unwrap();
    let s2 = env
        .kernel
        .create_session(&mio_model::NewChatDto {
            model_id: "m-mock".into(),
            ..Default::default()
        })
        .await
        .unwrap();

    let ws_dir = env.kernel.workspaces().default_dir().to_path_buf();
    std::fs::create_dir_all(&ws_dir).unwrap();

    // s1 预先有一个显式后台任务 + 一个 wait_seconds=1 超时晋升的后台任务；s2 有一个无关后台任务
    let (s1_bg, _, _) = env
        .kernel
        .processes()
        .spawn_shell(&s1.id, &plain_sleep_cmd(30), ws_dir.clone(), 30, true)
        .await
        .unwrap();
    let (s1_promo, _, _) = env
        .kernel
        .processes()
        .spawn_shell(&s1.id, &plain_sleep_cmd(30), ws_dir.clone(), 1, false)
        .await
        .unwrap();
    let (s2_bg, _, _) = env
        .kernel
        .processes()
        .spawn_shell(&s2.id, &plain_sleep_cmd(30), ws_dir.clone(), 30, true)
        .await
        .unwrap();

    // 在 s1 发起一条前台 workenv_shell 回合，审批后点 /stop
    let fg_args = serde_json::to_string(&json!({
        "command": plain_sleep_cmd(30),
        "wait_seconds": 30
    }))
    .unwrap();
    queue.lock().unwrap().push(json!([{
        "index": 0,
        "id": "call_fg_s1",
        "type": "function",
        "function": { "name": "workenv_shell", "arguments": fg_args }
    }]));

    let mut ev_rx = env.bus.subscribe(None).2;
    let (st, _) = req_json(
        &env.app,
        "POST",
        "/api/v1/sessions/send",
        Some(json!({
            "sessionId": s1.id,
            "parts": [{ "type": "text", "content": "run fg shell" }],
            "requestId": "req-fg-keep-bg"
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let approval_id = tokio::time::timeout(Duration::from_secs(5), async {
        loop {
            let ev = ev_rx.recv().await.unwrap();
            if let ServerEvent::InteractionsSnapshot {
                session_id,
                approvals,
                ..
            } = ev.event
            {
                if session_id == s1.id {
                    if let Some(a) = approvals.iter().find(|a| a.tool_name == "workenv_shell") {
                        break a.id.clone();
                    }
                }
            }
        }
    })
    .await
    .unwrap();
    let (st_app, _) = req_json(
        &env.app,
        "POST",
        &format!("/api/v1/approvals/{approval_id}"),
        Some(json!({ "sessionId": s1.id, "allow": true })),
    )
    .await;
    assert_eq!(st_app, StatusCode::OK);

    // 等前台任务出现在 s1（总共 3 个 running 任务）
    let fg_id = tokio::time::timeout(Duration::from_secs(5), async {
        loop {
            let (_, jobs) = req_json(&env.app, "GET", "/api/v1/background-jobs", None).await;
            if let Some(found) = jobs.as_array().and_then(|arr| {
                arr.iter().find(|j| {
                    j["sessionId"].as_str() == Some(&s1.id)
                        && j["state"].as_str() == Some("running")
                        && j["id"].as_str() != Some(&s1_bg)
                        && j["id"].as_str() != Some(&s1_promo)
                })
            }) {
                break found["id"].as_str().unwrap().to_string();
            }
            tokio::time::sleep(Duration::from_millis(40)).await;
        }
    })
    .await
    .unwrap();

    let (st_stop, _) = req_json(&env.app, "POST", &format!("/api/v1/sessions/{}/stop", s1.id), None).await;
    assert_eq!(st_stop, StatusCode::OK);
    tokio::time::timeout(Duration::from_secs(5), async {
        loop {
            let ev = ev_rx.recv().await.unwrap();
            if matches!(ev.event, ServerEvent::Terminal { session_id, .. } if session_id == s1.id) {
                break;
            }
        }
    })
    .await
    .unwrap();

    let (_, jobs_after_stop) = req_json(&env.app, "GET", "/api/v1/background-jobs", None).await;
    let arr = jobs_after_stop.as_array().unwrap();
    let state_of = |id: &str| {
        arr.iter()
            .find(|j| j["id"].as_str() == Some(id))
            .and_then(|j| j["state"].as_str())
            .unwrap_or("")
    };
    assert_eq!(state_of(&fg_id), "cancelled", "foreground shell must be cancelled on /stop");
    assert_eq!(state_of(&s1_bg), "running", "explicit run_in_background=true must survive /stop");
    assert_eq!(state_of(&s1_promo), "running", "timeout-promoted job must survive /stop");
    assert_eq!(state_of(&s2_bg), "running", "other session job must survive /stop");

    // 现在删除 s1：teardown_session_runtime 必须调用 ProcessManager::stop_all_for_session(s1) 终止 s1 剩余后台任务，不误伤 s2
    let (st_del, _) = req_json(&env.app, "DELETE", &format!("/api/v1/sessions/{}", s1.id), None).await;
    assert_eq!(st_del, StatusCode::OK);

    let (_, jobs_after_del) = req_json(&env.app, "GET", "/api/v1/background-jobs", None).await;
    let arr2 = jobs_after_del.as_array().unwrap();
    let state_after_del = |id: &str| {
        arr2.iter()
            .find(|j| j["id"].as_str() == Some(id))
            .and_then(|j| j["state"].as_str())
            .unwrap_or("")
    };
    assert_eq!(state_after_del(&s1_bg), "cancelled", "DELETE session must kill s1 bg job");
    assert_eq!(state_after_del(&s1_promo), "cancelled", "DELETE session must kill s1 promoted job");
    assert_eq!(state_after_del(&s2_bg), "running", "DELETE s1 must never kill s2 job");

    // 清理 s2
    let (st_del2, _) = req_json(&env.app, "DELETE", &format!("/api/v1/sessions/{}", s2.id), None).await;
    assert_eq!(st_del2, StatusCode::OK);
    let _ = std::fs::remove_dir_all(&env.data_dir);
}

#[tokio::test]
async fn job_output_wait_loop_and_plugin_invocation_observe_cancellation() {
    let data_dir =
        std::env::temp_dir().join(format!("mio-sibling-cancel-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&data_dir).unwrap();
    let db = MioDb::open_with_paths(
        data_dir.join("databases").join("mio.db"),
        data_dir.join("part_blobs"),
        data_dir.join("no-backup"),
        None,
    )
    .unwrap();
    let kernel = AgentKernel::with_data_dir(db, data_dir.clone());
    let ws_dir = kernel.workspaces().default_dir().to_path_buf();
    std::fs::create_dir_all(&ws_dir).unwrap();

    // 1. JobOutputTool 等待循环观察 CancellationToken 秒退，且绝不误杀所观察的后台进程
    let (bg_id, _, _) = kernel
        .processes()
        .spawn_shell("s-job-wait", &plain_sleep_cmd(20), ws_dir.clone(), 30, true)
        .await
        .unwrap();
    let job_output = kernel.tools().get("job_output").expect("job_output registered");
    let cancel = CancellationToken::new();
    let cancel_bg = cancel.clone();
    tokio::spawn(async move {
        tokio::time::sleep(Duration::from_millis(120)).await;
        cancel_bg.cancel();
    });
    let ctx = ToolCallContext {
        session_id: "s-job-wait".into(),
        call_id: "c-job-out".into(),
        workspace_root: ws_dir,
        cancel,
        ..ToolCallContext::default()
    };
    let mut args = Map::new();
    args.insert("job_id".into(), json!(bg_id));
    args.insert("wait_seconds".into(), json!(30));
    let t0 = Instant::now();
    let res = job_output.invoke(&args, &ctx).await;
    assert!(res.is_error, "cancelled job_output wait must return error");
    assert!(t0.elapsed() < Duration::from_secs(2));
    assert!(
        kernel
            .processes()
            .snapshot_jobs()
            .iter()
            .any(|j| j.id == bg_id && j.state == "running"),
        "cancelling job_output wait must NOT kill the background job"
    );
    kernel.processes().stop_all_for_session("s-job-wait").await;

    // 2. invoke_plugin_with_tracking 观察 CancellationToken：预取消立即返回 Err 且运行中取消秒退并归位 IDLE
    let plugin_dir = data_dir.join("plugins").join("slow-plug");
    std::fs::create_dir_all(&plugin_dir).unwrap();
    std::fs::write(
        plugin_dir.join("index.js"),
        "export function spin() { while (true) {} }",
    )
    .unwrap();
    let pre = CancellationToken::new();
    pre.cancel();
    let pre_err = mio_kernel::plugin_bridge::invoke_plugin_with_tracking(
        kernel.plugins(),
        &kernel.plugin_runtime().quickjs,
        "slow-plug",
        &[],
        &plugin_dir,
        "index.js",
        "spin",
        &Map::new(),
        &Value::Null,
        Some(10_000),
        pre,
    )
    .await
    .expect_err("pre-cancelled plugin call must error immediately");
    assert!(pre_err.contains("取消"));

    let live_cancel = CancellationToken::new();
    let live_bg = live_cancel.clone();
    tokio::spawn(async move {
        tokio::time::sleep(Duration::from_millis(120)).await;
        live_bg.cancel();
    });
    let t_plug = Instant::now();
    let live_res = mio_kernel::plugin_bridge::invoke_plugin_with_tracking(
        kernel.plugins(),
        &kernel.plugin_runtime().quickjs,
        "slow-plug",
        &[],
        &plugin_dir,
        "index.js",
        "spin",
        &Map::new(),
        &Value::Null,
        Some(10_000),
        live_cancel,
    )
    .await;
    assert!(live_res.is_err(), "cancelled spinning plugin must abort");
    assert!(
        t_plug.elapsed() < Duration::from_secs(3),
        "plugin cancel must not wait out 10s timeout: {:?}",
        t_plug.elapsed()
    );

    let _ = std::fs::remove_dir_all(&data_dir);
}
