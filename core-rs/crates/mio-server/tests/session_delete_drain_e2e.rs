//! BUG-0008 E2E 回归测试：
//! 1. 反例（批量删除 & 单删）：会话在 `workenv_shell` 工具审批处挂起时删除会话，返回 HTTP 200、无 SQLite FK 错误、
//!    无 Rust ERROR 日志、且删后不重建 `session_logs/{sid}.jsonl` 或 checkpoints；
//! 2. 反例（子代理回执竞态）：删除带活跃 `require_result=true` 子代理的父会话，不留孤儿任务、无 FK 错误、
//!    `deliver_subagent_receipt` 绝不复活幽灵父 `SessionActor`；
//! 3. 正例回归（非删除 `/stop`）：在 `workenv_shell` 审批处调用 `/stop` 仍持久化半成品并将工具卡置为 `running=false`。

use axum::body::Body;
use axum::http::{Request, StatusCode};
use axum::routing::post;
use axum::Router;
use http_body_util::BodyExt;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::{ChatMessagePart, NewChatDto, ServerEvent, SubagentDispatchDto};
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use serde_json::{json, Value};
use std::path::PathBuf;
use std::sync::{Arc, Mutex, OnceLock};
use std::time::Duration;
use tokio::net::TcpListener;
use tower::ServiceExt;
use tracing_subscriber::layer::SubscriberExt;

const TOKEN: &str = "tok-bug0008";

static CAPTURED_ERRORS: OnceLock<Mutex<Vec<String>>> = OnceLock::new();

struct ErrorCaptureLayer;

impl<S: tracing::Subscriber> tracing_subscriber::Layer<S> for ErrorCaptureLayer {
    fn on_event(
        &self,
        event: &tracing::Event<'_>,
        _ctx: tracing_subscriber::layer::Context<'_, S>,
    ) {
        if *event.metadata().level() == tracing::Level::ERROR {
            struct MsgVisitor(String);
            impl tracing::field::Visit for MsgVisitor {
                fn record_debug(&mut self, field: &tracing::field::Field, value: &dyn std::fmt::Debug) {
                    if !self.0.is_empty() {
                        self.0.push(' ');
                    }
                    self.0.push_str(&format!("{}={:?}", field.name(), value));
                }
            }
            let mut v = MsgVisitor(String::new());
            event.record(&mut v);
            if let Some(buf) = CAPTURED_ERRORS.get() {
                if let Ok(mut g) = buf.lock() {
                    g.push(format!("{}: {}", event.metadata().target(), v.0));
                }
            }
        }
    }
}

fn init_error_capture() -> usize {
    let buf = CAPTURED_ERRORS.get_or_init(|| {
        let sub = tracing_subscriber::registry().with(ErrorCaptureLayer);
        let _ = tracing::subscriber::set_global_default(sub);
        Mutex::new(Vec::new())
    });
    buf.lock().map(|g| g.len()).unwrap_or(0)
}

fn errors_since(mark: usize) -> Vec<String> {
    CAPTURED_ERRORS
        .get()
        .and_then(|b| b.lock().ok())
        .map(|g| g[mark.min(g.len())..].to_vec())
        .unwrap_or_default()
}

async fn spawn_tool_call_mock_llm() -> std::net::SocketAddr {
    let mock = Router::new().route(
        "/chat/completions",
        post(|| async {
            let sse = concat!(
                "data: {\"id\":\"chatcmpl-1\",\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"tool_calls\":[{\"index\":0,\"id\":\"call_shell_1\",\"type\":\"function\",\"function\":{\"name\":\"workenv_shell\",\"arguments\":\"{\\\"command\\\":\\\"echo hello_mio\\\"}\"}}]},\"finish_reason\":null}]}\n\n",
                "data: {\"id\":\"chatcmpl-1\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"tool_calls\"}]}\n\n",
                "data: [DONE]\n\n"
            );
            axum::response::Response::builder()
                .status(StatusCode::OK)
                .header("content-type", "text/event-stream")
                .body(Body::from(sse))
                .unwrap()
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
        std::env::temp_dir().join(format!("mio-bug0008-e2e-{}", uuid::Uuid::new_v4()));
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
        node_id: "node-bug0008".to_string(),
        node_name: "Bug0008 Test Node".to_string(),
        auth: ServerAuth::new(TOKEN.to_string()),
        kernel: kernel.clone(),
        event_bus: bus.clone(),
    });
    let app = build_router(state);

    // 注册 Mock 提供商、模型并启用 workenv_shell 工具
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
            "localTools": ["workenv_shell"]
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

async fn send_and_wait_approval(env: &TestEnv, request_id: &str) -> String {
    let mut rx = env.bus.subscribe(None).2;
    let (status, send_json) = req_json(
        &env.app,
        "POST",
        "/api/v1/sessions/send",
        Some(json!({
            "sessionId": null,
            "newChat": { "assistantId": "", "modelId": "m-mock" },
            "parts": [{ "type": "text", "content": "请运行 echo hello_mio" }],
            "requestId": request_id
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let sid = send_json["sessionId"].as_str().unwrap().to_string();

    tokio::time::timeout(Duration::from_secs(5), async {
        loop {
            let ev = rx.recv().await.unwrap();
            if let ServerEvent::InteractionsSnapshot {
                session_id,
                approvals,
                ..
            } = ev.event
            {
                if session_id == sid && approvals.iter().any(|a| a.tool_name == "workenv_shell") {
                    break;
                }
            }
        }
    })
    .await
    .expect("expected workenv_shell approval card");
    sid
}

#[tokio::test]
async fn batch_and_single_delete_during_tool_approval_drains_cleanly_without_fk_or_sidecar_resurrection() {
    let err_mark = init_error_capture();
    let llm_addr = spawn_tool_call_mock_llm().await;
    let env = make_env(llm_addr).await;

    // 1. 反例（批量删除正在审批挂起的会话）
    let sid_batch = send_and_wait_approval(&env, "req-batch-del").await;
    let (status, body) = req_json(
        &env.app,
        "POST",
        "/api/v1/sessions/batch-delete",
        Some(json!({ "ids": [sid_batch] })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(body["ok"], true);

    // 2. 反例（单会话删除正在审批挂起的会话）
    let sid_single = send_and_wait_approval(&env, "req-single-del").await;
    let (status2, body2) = req_json(
        &env.app,
        "DELETE",
        &format!("/api/v1/sessions/{sid_single}"),
        None,
    )
    .await;
    assert_eq!(status2, StatusCode::OK);
    assert_eq!(body2["ok"], true);

    // 留出时间窗口确认后台任务绝不会回写或重建 JSONL / checkpoint
    tokio::time::sleep(Duration::from_millis(120)).await;

    for sid in [&sid_batch, &sid_single] {
        assert!(env.kernel.db().get_session(sid).unwrap().is_none(), "会话行必须彻底删除");
        assert!(!env.kernel.is_session_running(sid).await, "删后不得残留运行态");
        let (approvals, questions) = env.kernel.interactions().snapshot_interactions(sid);
        assert!(approvals.is_empty() && questions.is_empty(), "删后不得残留审批或问答");
        assert!(
            !env.data_dir.join("session_logs").join(format!("{sid}.jsonl")).exists(),
            "删后绝不得重建 session_logs/{sid}.jsonl"
        );
        assert!(
            env.kernel.trace().checkpoints.latest_for_session(sid).is_none(),
            "删后绝不得残留或重建 checkpoint"
        );
    }

    let errs = errors_since(err_mark);
    assert!(
        errs.is_empty(),
        "删除审批挂起会话期间严禁出现任何 Rust ERROR（含 SQLite FK 报错），实际: {errs:?}"
    );
    let _ = std::fs::remove_dir_all(&env.data_dir);
}

#[tokio::test]
async fn deleting_parent_with_active_require_result_subagent_leaves_no_orphans_or_ghost_actor() {
    let err_mark = init_error_capture();
    let llm_addr = spawn_tool_call_mock_llm().await;
    let env = make_env(llm_addr).await;

    // 1. 直接反例：向不存在/已删父会话投递子代理回执，绝不能通过 ensure_session_actor 复活幽灵父 Actor
    env.kernel
        .deliver_subagent_receipt("ghost-parent-deleted", "rcpt-ghost".into(), "摘要".into())
        .await;
    let ghost_snap = env.kernel.snapshot("ghost-parent-deleted").await;
    assert!(!ghost_snap.running);
    assert!(env.kernel.pending("ghost-parent-deleted").await.is_empty());

    // 2. 完整父子会话树：创建父会话并派发 require_result=true 异步子代理（子代理同样挂在 workenv_shell 审批处）
    let parent = env
        .kernel
        .create_session(&NewChatDto {
            model_id: "m-mock".into(),
            ..NewChatDto::default()
        })
        .await
        .unwrap();
    let mut rx = env.bus.subscribe(None).2;
    let sub_snap = env
        .kernel
        .dispatch_subagent_async(SubagentDispatchDto {
            parent_session_id: parent.id.clone(),
            title: "子代理审批测试".into(),
            prompt: "请运行 echo hello_mio".into(),
            model_id: Some("m-mock".into()),
            require_result: true,
            max_steps: None,
            permission_mode: Some("guarded".into()),
            isolation: None,
        })
        .await
        .unwrap();
    let child_sid = sub_snap.child_session_id.clone();

    tokio::time::timeout(Duration::from_secs(5), async {
        loop {
            let ev = rx.recv().await.unwrap();
            if let ServerEvent::InteractionsSnapshot {
                session_id,
                approvals,
                ..
            } = ev.event
            {
                if session_id == child_sid && approvals.iter().any(|a| a.tool_name == "workenv_shell")
                {
                    break;
                }
            }
        }
    })
    .await
    .expect("expected child subagent paused on workenv_shell approval");

    // 删除父会话：必须同步排空并删除父与子，子代理 monitor 取消收尾时绝不复活父 Actor
    let (status, body) = req_json(
        &env.app,
        "DELETE",
        &format!("/api/v1/sessions/{}", parent.id),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(body["ok"], true);

    tokio::time::sleep(Duration::from_millis(150)).await;

    assert!(env.kernel.db().get_session(&parent.id).unwrap().is_none());
    assert!(env.kernel.db().get_session(&child_sid).unwrap().is_none());
    assert!(!env.kernel.is_session_running(&parent.id).await);
    assert!(!env.kernel.is_session_running(&child_sid).await);
    assert!(env.kernel.pending(&parent.id).await.is_empty());
    assert!(
        !env.data_dir
            .join("session_logs")
            .join(format!("{}.jsonl", parent.id))
            .exists()
    );
    assert!(
        !env.data_dir
            .join("session_logs")
            .join(format!("{child_sid}.jsonl"))
            .exists()
    );
    assert!(env.kernel.subagents().get(&sub_snap.agent_id).is_none());
    let errs = errors_since(err_mark);
    assert!(
        errs.is_empty(),
        "删除带活跃子代理的父会话严禁产生任何 Rust ERROR，实际: {errs:?}"
    );

    let _ = std::fs::remove_dir_all(&env.data_dir);
}

#[tokio::test]
async fn stop_during_tool_approval_without_deletion_persists_partial_reply_with_running_false() {
    let llm_addr = spawn_tool_call_mock_llm().await;
    let env = make_env(llm_addr).await;

    let mut rx = env.bus.subscribe(None).2;
    let sid = send_and_wait_approval(&env, "req-stop-keep").await;

    let (status, body) = req_json(&env.app, "POST", &format!("/api/v1/sessions/{sid}/stop"), None).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(body["ok"], true);

    tokio::time::timeout(Duration::from_secs(5), async {
        loop {
            let ev = rx.recv().await.unwrap();
            if let ServerEvent::Terminal {
                session_id, kind, ..
            } = ev.event
            {
                if session_id == sid && kind == "CANCELLED" {
                    break;
                }
            }
        }
    })
    .await
    .expect("expected Terminal(CANCELLED)");

    let tl = env.kernel.db().get_timeline(&sid).unwrap();
    assert_eq!(tl.messages.len(), 2, "非删除 /stop 必须持久化用户消息与半成品助手回复");
    let assistant = &tl.messages[1];
    assert!(
        assistant.parts.iter().any(|p| matches!(
            p,
            ChatMessagePart::Tool { name, running: false, .. } if name == "workenv_shell"
        )),
        "非删除 /stop 必须把未完成工具卡置为 running=false 落库，实际: {:?}",
        assistant.parts
    );

    let _ = std::fs::remove_dir_all(&env.data_dir);
}
