//! 端到端实时可观测性验证（Flow Tap + Session Logs + Prompt Snapshot + Network Logs + HookExecuted + 大写 Phase）：
//! 1. 起一台真实本地 HTTP/SSE `mio-server` 与一台模拟 OpenAI SSE（首步触发工具调用、次步流式吐思考与正文）；
//! 2. 注册测试钩子验证 `hook_executed` SSE 与 `hook/run` JSONL；
//! 3. 建立独立 `/api/v1/flow/stream` 长连接，校验首帧 `flow_snapshot` 与全链路 `flow_signal`
//!    （`client->inbox`、`inbox->storage`、`inbox->prompt`、`prompt->llm`、`llm->client`、`llm->tools`、
//!    `tools->guard`、`tools->runtime`、`tools->prompt`、`llm->storage`），并断言回合结束后零僵尸活跃线；
//! 4. 校验 `/api/v1/session-logs/{id}`、`/api/v1/session-logs/snapshots/{hash}`、`/api/v1/network-logs`、
//!    大写 `live_state.live.phase` 以及断开 SSE 后订阅计数归零。

use async_trait::async_trait;
use axum::body::Body;
use axum::http::header::CONTENT_TYPE;
use axum::http::StatusCode;
use axum::routing::post;
use axum::Router;
use mio_agent::{AgentHook, HookEvent, HookVerdict};
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::{
    capabilities, flow_modules, flow_phase, flow_ports, FlowSignal, FlowSnapshot, ServerEvent,
    SubagentDispatchDto,
};
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use serde_json::json;
use std::collections::BTreeSet;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::Duration;
use tokio::net::TcpListener;

struct AuditTestHook;

#[async_trait]
impl AgentHook for AuditTestHook {
    fn id(&self) -> &str {
        "test.audit_hook"
    }

    async fn on_event(&self, _event: &HookEvent) -> HookVerdict {
        HookVerdict::Allow
    }
}

#[tokio::test]
async fn full_observability_flow_logs_network_and_hooks_work_end_to_end() {
    let temp_dir =
        std::env::temp_dir().join(format!("mio-obs-e2e-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&temp_dir).unwrap();

    // 1. Mock OpenAI：第 1 步触发 `tool_search`（纯读工具自动放行），第 2 步吐思考+正文
    let call_counter = Arc::new(AtomicUsize::new(0));
    let counter_clone = call_counter.clone();
    let mock_llm = Router::new().route(
        "/chat/completions",
        post(move || {
            let step_idx = counter_clone.fetch_add(1, Ordering::SeqCst);
            async move {
                let sse = if step_idx == 0 {
                    concat!(
                        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_obs_1\",\"type\":\"function\",\"function\":{\"name\":\"tool_search\",\"arguments\":\"{\\\"query\\\":\\\"shell\\\"}\"}}]},\"finish_reason\":\"tool_calls\"}]}\n\n",
                        "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":40,\"completion_tokens\":10}}\n\n",
                        "data: [DONE]\n\n"
                    )
                } else {
                    concat!(
                        "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"确认观测链路正常\"},\"finish_reason\":null}]}\n\n",
                        "data: {\"choices\":[{\"delta\":{\"content\":\"全部模块运转流畅！\"},\"finish_reason\":\"stop\"}]}\n\n",
                        "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":60,\"completion_tokens\":18}}\n\n",
                        "data: [DONE]\n\n"
                    )
                };
                axum::response::Response::builder()
                    .status(StatusCode::OK)
                    .header(CONTENT_TYPE, "text/event-stream")
                    .body(Body::from(sse))
                    .unwrap()
            }
        }),
    );
    let llm_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let llm_addr = llm_listener.local_addr().unwrap();
    tokio::spawn(async move {
        axum::serve(llm_listener, mock_llm).await.unwrap();
    });

    // 2. 启动真实本地 mio-server
    let db = MioDb::open_in_memory().unwrap();
    let kernel = AgentKernel::with_data_dir(db, temp_dir.clone());
    kernel.hooks().register(Arc::new(AuditTestHook));
    let bus = ServerEventBus::new();
    let state = Arc::new(AppState {
        node_id: "node-obs-e2e".to_string(),
        node_name: "Obs Test Node".to_string(),
        auth: ServerAuth::new("obs-tok"),
        kernel: kernel.clone(),
        event_bus: bus.clone(),
    });
    let app = build_router(state);
    let srv_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let srv_addr = srv_listener.local_addr().unwrap();
    let srv_handle = tokio::spawn(async move {
        axum::serve(srv_listener, app).await.unwrap();
    });
    let base = format!("http://{srv_addr}/api/v1");
    let http = reqwest::Client::builder()
        .timeout(Duration::from_secs(10))
        .no_proxy()
        .build()
        .unwrap();

    // 3. 校验 /info 宣告 observability.flow
    let info: serde_json::Value = http
        .get(format!("{base}/info"))
        .bearer_auth("obs-tok")
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    let caps: Vec<&str> = info["capabilities"]
        .as_array()
        .unwrap()
        .iter()
        .filter_map(|v| v.as_str())
        .collect();
    assert!(
        caps.contains(&capabilities::OBSERVABILITY_FLOW),
        "missing observability.flow capability"
    );

    // 4. 注册 Mock Provider + Model
    http.put(format!("{base}/providers/p-obs"))
        .bearer_auth("obs-tok")
        .json(&json!({
            "id": "p-obs",
            "name": "MockObs",
            "type": "OpenAI",
            "baseUrl": format!("http://{llm_addr}"),
            "apiKey": "sk-test-obs-123456"
        }))
        .send()
        .await
        .unwrap();
    http.post(format!("{base}/models"))
        .bearer_auth("obs-tok")
        .json(&json!({
            "id": "m-obs",
            "wireId": "gpt-obs",
            "name": "GPT Obs",
            "providerId": "p-obs",
            "type": "CHAT"
        }))
        .send()
        .await
        .unwrap();

    // 5. 先订阅独立 /flow/stream（同时验证订阅数 +1）和主事件总线
    let mut main_rx = bus.subscribe(None).2;
    let (init_snap, mut flow_sub) = kernel.trace().flow.subscribe(None);
    assert_eq!(init_snap.topology_version, 1);
    assert_eq!(kernel.trace().flow.active_subscribers(), 1);

    // 同时验证真实 HTTP SSE `/api/v1/flow/stream` 返回首帧 `event: flow_snapshot`
    let sse_resp = http
        .get(format!("{base}/flow/stream"))
        .bearer_auth("obs-tok")
        .send()
        .await
        .unwrap();
    assert_eq!(sse_resp.status(), 200);
    assert_eq!(kernel.trace().flow.active_subscribers(), 2);
    drop(sse_resp);

    // 6. 发起一轮真实对话（含工具调用 + 思考 + 正文）
    let send_json: serde_json::Value = http
        .post(format!("{base}/sessions/send"))
        .bearer_auth("obs-tok")
        .json(&json!({
            "sessionId": null,
            "newChat": { "assistantId": "", "modelId": "m-obs", "workspace": { "localTools": ["tool_search"] } },
            "parts": [{ "type": "text", "content": "查一下工具然后回复我" }],
            "requestId": "obs-req-1"
        }))
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    let session_id = send_json["sessionId"].as_str().unwrap().to_string();

    // 7. 等待主总线到达 Terminal(completed)，同时收集 LiveState 阶段名与 HookExecuted
    let mut live_phases = BTreeSet::new();
    let mut saw_hook_executed = false;
    tokio::time::timeout(Duration::from_secs(10), async {
        loop {
            let env = main_rx.recv().await.unwrap();
            match env.event {
                ServerEvent::LiveState {
                    session_id: s,
                    live: Some(lv),
                    ..
                } if s == session_id => {
                    live_phases.insert(lv.phase);
                }
                ServerEvent::HookExecuted {
                    session_id: s,
                    hook_id,
                    ..
                } if s == session_id && hook_id == "test.audit_hook" => {
                    saw_hook_executed = true;
                }
                ServerEvent::Terminal {
                    session_id: s,
                    kind,
                    ..
                } if s == session_id && kind == "COMPLETED" => break,
                _ => {}
            }
        }
    })
    .await
    .expect("timed out waiting for completed terminal");

    assert!(saw_hook_executed, "must broadcast hook_executed SSE event");
    for expected_phase in ["ASSEMBLING", "AWAITING_FIRST", "STREAMING", "TOOL_EXECUTING", "AWAITING_ROUND"] {
        assert!(
            live_phases.contains(expected_phase),
            "missing uppercase phase {expected_phase}, saw: {live_phases:?}"
        );
    }

    // 8. 排空本轮收到的实时 FlowSignal，核验关键数据流边全部亮起
    let mut signals: Vec<FlowSignal> = Vec::new();
    while let Ok(Some(sig)) = tokio::time::timeout(Duration::from_millis(80), flow_sub.recv()).await {
        signals.push(sig);
    }
    let edges: BTreeSet<(String, String)> = signals
        .iter()
        .map(|s| (s.from.clone(), s.to.clone()))
        .collect();
    for (from, to) in [
        (flow_modules::CLIENT, flow_modules::INBOX),
        (flow_modules::INBOX, flow_modules::STORAGE),
        (flow_modules::INBOX, flow_modules::PROMPT),
        (flow_modules::PROMPT, flow_modules::LLM),
        (flow_modules::LLM, flow_modules::CLIENT),
        (flow_modules::LLM, flow_modules::TOOLS),
        (flow_modules::TOOLS, flow_modules::GUARD),
        (flow_modules::TOOLS, flow_modules::RUNTIME),
        (flow_modules::TOOLS, flow_modules::PROMPT),
        (flow_modules::LLM, flow_modules::STORAGE),
    ] {
        assert!(
            edges.contains(&(from.to_string(), to.to_string())),
            "missing flow edge {from} -> {to}; saw: {edges:?}"
        );
    }
    assert!(
        signals.iter().any(|s| s.from == flow_modules::LLM
            && s.to == flow_modules::CLIENT
            && s.sub_target.as_deref() == Some("thinking_stream")
            && s.from_port.as_deref() == Some(flow_ports::LLM_THINKING)
            && s.to_port.as_deref() == Some(flow_ports::CLIENT_THINKING)
            && s.phase == flow_phase::STREAM),
        "llm -> client must emit live thinking_stream pulse with thinking port pins"
    );
    assert!(
        signals.iter().any(|s| s.from == flow_modules::LLM
            && s.to == flow_modules::CLIENT
            && s.sub_target.as_deref() == Some("text_stream")
            && s.from_port.as_deref() == Some(flow_ports::LLM_REPLY)
            && s.to_port.as_deref() == Some(flow_ports::CLIENT_REPLY)
            && s.phase == flow_phase::STREAM),
        "llm -> client must emit live text_stream pulse for REPLY deltas"
    );
    assert!(
        signals.iter().any(|s| s.from == flow_modules::STORAGE
            && s.to == flow_modules::PROMPT
            && s.from_port.as_deref() == Some(flow_ports::STORAGE_HISTORY)
            && s.to_port.as_deref() == Some(flow_ports::BUS_HISTORY)
            && s.sub_target.as_deref() == Some("context.history")),
        "missing fine-grained context.history -> bus.history fiber"
    );
    assert!(
        signals.iter().any(|s| s.from == flow_modules::TOOLS
            && s.to == flow_modules::PROMPT
            && s.from_port.as_deref() == Some(flow_ports::TOOLS_CATALOG)
            && s.to_port.as_deref() == Some(flow_ports::BUS_TOOLS)
            && s.sub_target.as_deref() == Some("context.tools")
            && s.count.unwrap_or(0) > 0),
        "missing fine-grained context.tools -> bus.tools fiber"
    );
    assert!(
        signals.iter().any(|s| s.from == flow_modules::TOOLS
            && s.to == flow_modules::RUNTIME
            && s.from_port.as_deref() == Some(flow_ports::TOOLS_EXEC)
            && s.to_port.as_deref() == Some("tool.tool_search")),
        "tool execution fiber must carry exact tool.tool_search port pin"
    );

    // 9. 通过 REST `/api/v1/flow/snapshot` 校验无任何僵尸活跃线
    let final_snap: FlowSnapshot = http
        .get(format!("{base}/flow/snapshot?sessionId={session_id}"))
        .bearer_auth("obs-tok")
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert!(
        final_snap.active_flows.is_empty(),
        "no zombie active flows allowed after turn finishes: {:?}",
        final_snap.active_flows
    );
    assert!(!final_snap.recent_flows.is_empty());

    // 10. 校验 `/api/v1/session-logs/{id}` 全套轨迹与 `/snapshots/{hash}` Prompt 快照
    // 给 spawn_blocking 写盘留一小段宽裕窗口
    tokio::time::sleep(Duration::from_millis(120)).await;
    let logs: Vec<serde_json::Value> = http
        .get(format!("{base}/session-logs/{session_id}"))
        .bearer_auth("obs-tok")
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    let log_types: BTreeSet<&str> = logs
        .iter()
        .filter_map(|v| v["type"].as_str())
        .collect();
    for expected in [
        "turn/start",
        "step/start",
        "prompt/assembled",
        "request/start",
        "request/first",
        "request/end",
        "tool/call",
        "tool/result",
        "hook/run",
        "step/end",
        "turn/end",
    ] {
        assert!(
            log_types.contains(expected),
            "missing JSONL log type `{expected}`, saw: {log_types:?}"
        );
    }

    let snap_hash = logs
        .iter()
        .find(|v| v["type"] == "prompt/assembled")
        .and_then(|v| v["payload"]["snapshotHash"].as_str())
        .expect("prompt/assembled must include snapshotHash");
    let snap_resp: serde_json::Value = http
        .get(format!("{base}/session-logs/snapshots/{snap_hash}"))
        .bearer_auth("obs-tok")
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert!(
        snap_resp["value"]
            .as_str()
            .unwrap_or_default()
            .contains("查一下工具然后回复我"),
        "prompt snapshot must contain user message"
    );

    // 11. 校验 `/api/v1/network-logs`、request-body 与 DELETE 清空
    let net_logs: Vec<serde_json::Value> = http
        .get(format!("{base}/network-logs"))
        .bearer_auth("obs-tok")
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert!(net_logs.len() >= 2, "expected >= 2 LLM requests logged");
    let first_req_id = net_logs[0]["id"].as_str().unwrap();
    let body_text = http
        .get(format!("{base}/network-logs/{first_req_id}/request-body"))
        .bearer_auth("obs-tok")
        .send()
        .await
        .unwrap()
        .text()
        .await
        .unwrap();
    assert!(!body_text.is_empty());

    let del_resp: serde_json::Value = http
        .delete(format!("{base}/network-logs"))
        .bearer_auth("obs-tok")
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert_eq!(del_resp["ok"], true);
    let after_del: Vec<serde_json::Value> = http
        .get(format!("{base}/network-logs"))
        .bearer_auth("obs-tok")
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert!(after_del.is_empty());

    // 12. 断开订阅后，订阅数归零
    drop(flow_sub);
    tokio::time::sleep(Duration::from_millis(50)).await;
    assert_eq!(kernel.trace().flow.active_subscribers(), 0);

    srv_handle.abort();
    let _ = std::fs::remove_dir_all(&temp_dir);
}

#[tokio::test]
async fn plain_text_reply_and_subagent_lineage_emit_port_pinned_flows() {
    let temp_dir =
        std::env::temp_dir().join(format!("mio-obs-subagent-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&temp_dir).unwrap();

    // 纯正文流（不含任何 thinking），验证 REPLY 流式探针 Bug 已根治 + 子代理父子谱系聚合
    let mock_llm = Router::new().route(
        "/chat/completions",
        post(|| async {
            let sse = concat!(
                "data: {\"choices\":[{\"delta\":{\"content\":\"纯文本流式回复正常\"},\"finish_reason\":\"stop\"}]}\n\n",
                "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":20,\"completion_tokens\":8}}\n\n",
                "data: [DONE]\n\n"
            );
            axum::response::Response::builder()
                .status(StatusCode::OK)
                .header(CONTENT_TYPE, "text/event-stream")
                .body(Body::from(sse))
                .unwrap()
        }),
    );
    let llm_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let llm_addr = llm_listener.local_addr().unwrap();
    tokio::spawn(async move {
        axum::serve(llm_listener, mock_llm).await.unwrap();
    });

    let db = MioDb::open_in_memory().unwrap();
    let kernel = AgentKernel::with_data_dir(db, temp_dir.clone());
    let bus = ServerEventBus::new();
    let state = Arc::new(AppState {
        node_id: "node-obs-sub".to_string(),
        node_name: "Obs Subagent Node".to_string(),
        auth: ServerAuth::new("sub-tok"),
        kernel: kernel.clone(),
        event_bus: bus.clone(),
    });
    let app = build_router(state);
    let srv_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let srv_addr = srv_listener.local_addr().unwrap();
    let srv_handle = tokio::spawn(async move {
        axum::serve(srv_listener, app).await.unwrap();
    });
    let base = format!("http://{srv_addr}/api/v1");
    let http = reqwest::Client::builder()
        .timeout(Duration::from_secs(10))
        .no_proxy()
        .build()
        .unwrap();

    http.put(format!("{base}/providers/p-sub"))
        .bearer_auth("sub-tok")
        .json(&json!({
            "id": "p-sub",
            "name": "MockSub",
            "type": "OpenAI",
            "baseUrl": format!("http://{llm_addr}"),
            "apiKey": "sk-sub-test"
        }))
        .send()
        .await
        .unwrap();
    http.post(format!("{base}/models"))
        .bearer_auth("sub-tok")
        .json(&json!({
            "id": "m-sub",
            "wireId": "gpt-sub",
            "name": "GPT Sub",
            "providerId": "p-sub",
            "type": "CHAT"
        }))
        .send()
        .await
        .unwrap();

    // 1. 先经 /sessions/send 建立父会话并完成首轮热身，再订阅父会话专属流
    let mut main_rx = bus.subscribe(None).2;
    let init_send: serde_json::Value = http
        .post(format!("{base}/sessions/send"))
        .bearer_auth("sub-tok")
        .json(&json!({
            "sessionId": null,
            "newChat": { "assistantId": "", "modelId": "m-sub" },
            "parts": [{ "type": "text", "content": "建立父会话" }],
            "requestId": "sub-req-init"
        }))
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    let parent_id = init_send["sessionId"].as_str().unwrap().to_string();
    tokio::time::timeout(Duration::from_secs(10), async {
        loop {
            let env = main_rx.recv().await.unwrap();
            if let ServerEvent::Terminal {
                session_id,
                kind,
                ..
            } = env.event
            {
                if session_id == parent_id && kind == "COMPLETED" {
                    break;
                }
            }
        }
    })
    .await
    .expect("init parent turn timed out");

    let (_snap, mut flow_sub) = kernel.trace().flow.subscribe(Some(parent_id.clone()));

    // 2. 在父会话发一轮纯正文回复（不含 thinking）
    http.post(format!("{base}/sessions/send"))
        .bearer_auth("sub-tok")
        .json(&json!({
            "sessionId": parent_id,
            "parts": [{ "type": "text", "content": "你好" }],
            "requestId": "sub-req-parent"
        }))
        .send()
        .await
        .unwrap();
    tokio::time::timeout(Duration::from_secs(10), async {
        loop {
            let env = main_rx.recv().await.unwrap();
            if let ServerEvent::Terminal {
                session_id,
                kind,
                ..
            } = env.event
            {
                if session_id == parent_id && kind == "COMPLETED" {
                    break;
                }
            }
        }
    })
    .await
    .expect("parent turn timed out");

    // 3. 同步委派一个子代理，验证子代理内部连线经 parentSessionId 聚合到父会话流，且回执闭环
    let disp = kernel
        .dispatch_subagent(SubagentDispatchDto {
            parent_session_id: parent_id.clone(),
            title: "侦察兵 #1".to_string(),
            prompt: "汇报状态".to_string(),
            model_id: Some("m-sub".to_string()),
            require_result: true,
            permission_mode: None,
            isolation: None,
            max_steps: None,
        })
        .await
        .unwrap();
    let child_session_id = disp.child_session_id;
    let agent_id = disp.agent_id;
    let expected_sub_port = format!("subagent.{agent_id}");

    let mut signals = Vec::new();
    while let Ok(Some(sig)) = tokio::time::timeout(Duration::from_millis(100), flow_sub.recv()).await {
        signals.push(sig);
    }

    assert!(
        signals.iter().any(|s| s.session_id.as_deref() == Some(parent_id.as_str())
            && s.from == flow_modules::LLM
            && s.to == flow_modules::CLIENT
            && s.sub_target.as_deref() == Some("text_stream")
            && s.phase == flow_phase::STREAM),
        "plain text turn must emit llm -> client text_stream pulse"
    );
    assert!(
        signals.iter().any(|s| s.from == flow_modules::TOOLS
            && s.to == flow_modules::SUBAGENT
            && s.to_port.as_deref() == Some(expected_sub_port.as_str())
            && s.phase == flow_phase::OK),
        "subagent dispatch fiber must finish OK with subagent.<agentId> port"
    );
    assert!(
        signals.iter().any(|s| s.from == flow_modules::SUBAGENT
            && s.to == flow_modules::TOOLS
            && s.from_port.as_deref() == Some(expected_sub_port.as_str())
            && s.to_port.as_deref() == Some(flow_ports::TOOLS_SUBAGENT_RESULT)),
        "subagent return receipt fiber missing"
    );
    assert!(
        signals.iter().any(|s| s.session_id.as_deref() == Some(child_session_id.as_str())
            && s.parent_session_id.as_deref() == Some(parent_id.as_str())
            && s.from == flow_modules::PROMPT
            && s.to == flow_modules::LLM),
        "parent session flow stream must include child subagent internal fibers via parentSessionId"
    );

    let final_snap = kernel.trace().flow.snapshot(Some(&parent_id));
    assert!(
        final_snap.active_flows.is_empty(),
        "no zombie active flows allowed after parent + subagent complete: {:?}",
        final_snap.active_flows
    );

    drop(flow_sub);
    srv_handle.abort();
    let _ = std::fs::remove_dir_all(&temp_dir);
}
