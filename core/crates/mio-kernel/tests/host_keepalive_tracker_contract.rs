//! Track A 前置测试题 T05 真入口契约测试：
//! 验证 `HostKeepAliveTracker` 在非 Tokio 线程同步构造安全、经独立 `"mio-keepalive-sync"` OS 线程
//! 串行合并推送 `(active_turns, active_subagents, active_background_jobs)`，且在 `AgentKernel` Drop 时归零。

use async_trait::async_trait;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_llm::ToolDefinition;
use mio_model::{
    ChatMessagePart, ModelInfo, ModelType, NewChatDto, Provider, ProviderKind, ProviderType,
    ServerEvent, SessionPermission, ToolAccess,
};
use mio_tools::{
    HostKeepAliveBackend, HostWorkloadSnapshot, PlatformAdapters, Tool, ToolCallContext,
    ToolCatalogMeta, ToolExposureTier, ToolResult,
};
use serde_json::{json, Map, Value};
use std::collections::BTreeSet;
use std::fs;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};
use tokio::sync::Notify;
use uuid::Uuid;

struct TempDirGuard(PathBuf);
impl TempDirGuard {
    fn new(prefix: &str) -> Self {
        let dir = std::env::temp_dir().join(format!("{prefix}_{}", Uuid::new_v4()));
        fs::create_dir_all(&dir).unwrap();
        Self(dir)
    }
}
impl Drop for TempDirGuard {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

struct BarrierTool {
    name: &'static str,
    entered: Arc<Notify>,
    release: Arc<Notify>,
}

#[async_trait]
impl Tool for BarrierTool {
    fn name(&self) -> &str {
        self.name
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name.to_string(),
            description: format!("barrier {}", self.name),
            input_schema: json!({ "type": "object", "properties": {} }),
        }
    }
    fn catalog_meta(&self) -> ToolCatalogMeta {
        ToolCatalogMeta {
            group_id: "custom_test".into(),
            group_title: "CustomTest".into(),
            display_name: self.name.into(),
            exposure_tier: ToolExposureTier::Core,
            source: "LOCAL".into(),
        }
    }
    async fn invoke(&self, _args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        self.entered.notify_waiters();
        tokio::select! {
            _ = self.release.notified() => ToolResult::ok("ok"),
            _ = ctx.cancel.cancelled() => ToolResult::err("cancelled"),
        }
    }
}

async fn read_http_json_body(sock: &mut TcpStream) -> Value {
    let mut buf = Vec::with_capacity(4096);
    let mut header_end = None;
    let mut content_len = 0usize;
    let mut tmp = [0u8; 4096];
    loop {
        let n = sock.read(&mut tmp).await.unwrap_or(0);
        if n == 0 {
            break;
        }
        buf.extend_from_slice(&tmp[..n]);
        if header_end.is_none() {
            if let Some(pos) = buf.windows(4).position(|w| w == b"\r\n\r\n") {
                for line in String::from_utf8_lossy(&buf[..pos]).lines() {
                    if let Some((k, v)) = line.split_once(':') {
                        if k.trim().eq_ignore_ascii_case("content-length") {
                            content_len = v.trim().parse().unwrap_or(0);
                        }
                    }
                }
                header_end = Some(pos + 4);
            }
        }
        if let Some(start) = header_end {
            if buf.len() >= start + content_len {
                return serde_json::from_slice(&buf[start..start + content_len])
                    .unwrap_or(Value::Null);
            }
        }
    }
    Value::Null
}

async fn write_sse(sock: &mut TcpStream, text: Option<&str>, call: Option<(&str, &str, Value)>) {
    let mut body = String::new();
    if let Some(t) = text {
        let f = json!({ "choices": [{ "index": 0, "delta": { "content": t }, "finish_reason": Value::Null }] });
        body.push_str(&format!("data: {f}\n\n"));
    }
    if let Some((id, name, args)) = call {
        let args_str = serde_json::to_string(&args).unwrap();
        let f = json!({
            "choices": [{
                "index": 0,
                "delta": { "tool_calls": [{ "index": 0, "id": id, "type": "function", "function": { "name": name, "arguments": args_str } }] },
                "finish_reason": "tool_calls"
            }]
        });
        body.push_str(&format!("data: {f}\n\n"));
    } else {
        let f = json!({ "choices": [{ "index": 0, "delta": {}, "finish_reason": "stop" }] });
        body.push_str(&format!("data: {f}\n\n"));
    }
    body.push_str("data: [DONE]\n\n");
    let http = format!(
        "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
        body.len(),
        body
    );
    let _ = sock.write_all(http.as_bytes()).await;
}

#[test]
fn t05_host_keepalive_tracker_coalesces_turns_subagents_and_bg_jobs_in_order_outside_tokio_and_zeros_on_drop() {
    struct RecordingKeepAlive {
        events: Arc<Mutex<Vec<(HostWorkloadSnapshot, String)>>>,
    }
    impl HostKeepAliveBackend for RecordingKeepAlive {
        fn update_workload(&self, workload: HostWorkloadSnapshot) {
            let tname = std::thread::current().name().unwrap_or("").to_string();
            self.events.lock().unwrap().push((workload, tname));
        }
    }

    let tmp = TempDirGuard::new("mio_t05_keepalive");
    let data_dir = tmp.0.join("data");
    let db_dir = data_dir.join("databases");
    fs::create_dir_all(&db_dir).unwrap();

    let events = Arc::new(Mutex::new(Vec::<(HostWorkloadSnapshot, String)>::new()));
    let sub_entered = Arc::new(Notify::new());
    let sub_release = Arc::new(Notify::new());
    let hold_entered = Arc::new(Notify::new());
    let hold_release = Arc::new(Notify::new());

    let sub_tool = Arc::new(BarrierTool {
        name: "subagent_hold_gate",
        entered: Arc::clone(&sub_entered),
        release: Arc::clone(&sub_release),
    });
    let main_hold_tool = Arc::new(BarrierTool {
        name: "main_drop_hold_gate",
        entered: Arc::clone(&hold_entered),
        release: Arc::clone(&hold_release),
    });

    // 1. 必须在无任何 Tokio Runtime 的纯 OS 线程同步构造 AgentKernel（复现 mio-ffi 启动序列）
    let data_c = data_dir.clone();
    let db_c = db_dir.clone();
    let ev_c = Arc::clone(&events);
    let kernel = std::thread::spawn(move || {
        assert!(
            tokio::runtime::Handle::try_current().is_err(),
            "must construct outside Tokio runtime"
        );
        let db = MioDb::open_with_paths(
            db_c.join("mio.db"),
            data_c.join("part_blobs"),
            data_c.join("no-backup"),
            None,
        )
        .unwrap();
        let mut adapters = PlatformAdapters::minimal("android");
        adapters.host_keepalive = Some(Arc::new(RecordingKeepAlive { events: ev_c }));
        adapters.extra_tools = vec![sub_tool, main_hold_tool];
        AgentKernel::try_with_adapters_and_db_dir(db, data_c, db_c, adapters).unwrap()
    })
    .join()
    .expect("AgentKernel sync construction outside Tokio must never panic");

    // 2. 进入 Tokio Runtime 驱动完整生命周期
    let rt = tokio::runtime::Builder::new_multi_thread()
        .worker_threads(2)
        .enable_all()
        .build()
        .unwrap();
    let events_rt = Arc::clone(&events);
    let bg_cwd = tmp.0.clone();
    rt.block_on(async move {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let smart_srv = tokio::spawn(async move {
            while let Ok((mut sock, _)) = listener.accept().await {
                let body = read_http_json_body(&mut sock).await;
                let raw = serde_json::to_string(&body["messages"]).unwrap_or_default();
                let has_tool_res = body["messages"]
                    .as_array()
                    .is_some_and(|arr| arr.iter().any(|m| m["role"] == "tool"));
                if raw.contains("HOLD_FOR_DROP") {
                    write_sse(&mut sock, None, Some(("c_hold", "main_drop_hold_gate", json!({})))).await;
                } else if raw.contains("run subagent gate") {
                    if !has_tool_res {
                        write_sse(&mut sock, None, Some(("c_sub", "subagent_hold_gate", json!({})))).await;
                    } else {
                        write_sse(&mut sock, Some("subagent done"), None).await;
                    }
                } else if !has_tool_res {
                    write_sse(
                        &mut sock,
                        Some("dispatching"),
                        Some((
                            "call_sub_1",
                            "agent_run",
                            json!({
                                "task": "run subagent gate",
                                "title": "bg-sub",
                                "require_result": false,
                                "permission_mode": "full"
                            }),
                        )),
                    )
                    .await;
                } else {
                    write_sse(&mut sock, Some("main turn finished early"), None).await;
                }
            }
        });

        let sess = kernel.create_session(&NewChatDto::default()).await.unwrap();
        kernel
            .db()
            .upsert_provider(&Provider {
                id: "p-ka".into(),
                name: "Mock".into(),
                provider_type: ProviderType::OpenAI,
                base_url: format!("http://{addr}"),
                api_key: "sk".into(),
                path: String::new(),
                enabled: true,
                kind: ProviderKind::Model,
                thinking_passback: false,
                protocol_config: String::new(),
            })
            .unwrap();
        kernel
            .db()
            .upsert_model(&ModelInfo {
                id: "m-ka".into(),
                wire_id: "gpt-ka".into(),
                name: "GPT".into(),
                provider_id: "p-ka".into(),
                provider_name: "Mock".into(),
                model_type: ModelType::Chat,
                input_modalities: BTreeSet::new(),
                output_modalities: BTreeSet::new(),
                context_tokens: 128_000,
                temperature: None,
                top_p: None,
                thinking: None,
                capability_config: String::new(),
                max_output_tokens: Some(1024),
            })
            .unwrap();
        kernel.choose_model(Some(&sess.id), "", "m-ka").await.unwrap();
        let mut cfg = kernel.db().get_session_config(&sess.id).unwrap().unwrap_or_else(|| json!({}));
        cfg.as_object_mut()
            .unwrap()
            .insert("localTools".into(), json!(["agent", "workspace", "custom_test"]));
        kernel.db().put_session_config(&sess.id, &cfg).unwrap();
        kernel
            .interactions()
            .set_permission_direct(&sess.id, SessionPermission::Full);

        #[cfg(target_os = "windows")]
        let bg_cmd = "Start-Sleep -Seconds 10";
        #[cfg(not(target_os = "windows"))]
        let bg_cmd = "sleep 10";
        let (bg_proc_id, _, _) = kernel
            .processes()
            .spawn_shell(&sess.id, bg_cmd, bg_cwd, 0, true)
            .await
            .unwrap();

        let mut rx = kernel.subscribe_events();
        let (_, sub_main) = kernel
            .send_chat(
                Some(sess.id.clone()),
                &NewChatDto::default(),
                vec![ChatMessagePart::Text {
                    content: "start parent".into(),
                }],
                "user",
            )
            .await
            .unwrap();

        tokio::time::timeout(Duration::from_secs(6), sub_entered.notified())
            .await
            .expect("subagent should enter subagent_hold_gate");
        let deadline = Instant::now() + Duration::from_secs(8);
        loop {
            if let Ok(Ok(ServerEvent::Terminal { run_id, .. })) =
                tokio::time::timeout(Duration::from_millis(100), rx.recv()).await
            {
                if run_id == sub_main.run_id {
                    break;
                }
            }
            assert!(Instant::now() < deadline, "main turn terminal timeout");
        }

        let _ = kernel.processes().stop(&sess.id, &bg_proc_id);
        sub_release.notify_waiters();

        let wait_zero = Instant::now() + Duration::from_secs(8);
        loop {
            let settled = {
                let snap_vec = events_rt.lock().unwrap();
                snap_vec.last().is_some_and(|(s, _)| *s == HostWorkloadSnapshot::default())
                    && snap_vec.iter().any(|(s, _)| s.active_subagents > 0)
                    && snap_vec.iter().any(|(s, _)| s.active_background_jobs > 0)
            };
            if settled {
                break;
            }
            assert!(
                Instant::now() < wait_zero,
                "timed out waiting for workload to settle to 0, events={:?}",
                *events_rt.lock().unwrap()
            );
            tokio::time::sleep(Duration::from_millis(25)).await;
        }

        let _ = kernel
            .send_chat(
                Some(sess.id.clone()),
                &NewChatDto::default(),
                vec![ChatMessagePart::Text {
                    content: "HOLD_FOR_DROP".into(),
                }],
                "user",
            )
            .await
            .unwrap();
        tokio::time::timeout(Duration::from_secs(5), hold_entered.notified())
            .await
            .expect("hold turn entered");
        let wait_active = Instant::now() + Duration::from_secs(3);
        while !events_rt
            .lock()
            .unwrap()
            .last()
            .is_some_and(|(s, _)| s.active_turns > 0)
        {
            assert!(Instant::now() < wait_active, "expected active_turns > 0 before Drop");
            tokio::time::sleep(Duration::from_millis(15)).await;
        }

        drop(kernel);
        smart_srv.abort();
    });

    let recorded = events.lock().unwrap().clone();
    assert!(!recorded.is_empty(), "keepalive backend received zero updates");
    for (_, tname) in &recorded {
        assert_eq!(
            tname, "mio-keepalive-sync",
            "update_workload MUST execute exclusively on dedicated OS thread 'mio-keepalive-sync'"
        );
    }
    assert!(recorded.iter().any(|(s, _)| s.active_turns > 0));
    assert!(recorded.iter().any(|(s, _)| s.active_subagents > 0));
    assert!(recorded.iter().any(|(s, _)| s.active_background_jobs > 0));
    assert_eq!(recorded.first().unwrap().0, HostWorkloadSnapshot::default());
    assert_eq!(recorded.last().unwrap().0, HostWorkloadSnapshot::default());
}

#[tokio::test]
async fn consecutive_queued_turns_and_bg_receipt_wakeup_never_drop_workload_to_zero() {
    struct RecordingKeepAlive(Arc<Mutex<Vec<HostWorkloadSnapshot>>>);
    impl HostKeepAliveBackend for RecordingKeepAlive {
        fn update_workload(&self, workload: HostWorkloadSnapshot) {
            if let Ok(mut g) = self.0.lock() {
                g.push(workload);
            }
        }
    }

    let tmp = TempDirGuard::new("mio_ka_no_gap");
    let data_dir = tmp.0.join("data");
    let db_dir = data_dir.join("databases");
    fs::create_dir_all(&db_dir).unwrap();

    let events = Arc::new(Mutex::new(Vec::<HostWorkloadSnapshot>::new()));
    let turn1_entered = Arc::new(Notify::new());
    let turn1_release = Arc::new(Notify::new());
    let gate_tool = Arc::new(BarrierTool {
        name: "turn1_gate",
        entered: Arc::clone(&turn1_entered),
        release: Arc::clone(&turn1_release),
    });

    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let srv = tokio::spawn(async move {
        while let Ok((mut sock, _)) = listener.accept().await {
            let body = read_http_json_body(&mut sock).await;
            let raw = serde_json::to_string(&body["messages"]).unwrap_or_default();
            let has_tool_res = body["messages"]
                .as_array()
                .is_some_and(|arr| arr.iter().any(|m| m["role"] == "tool"));
            if raw.contains("TURN_ONE_BLOCK") && !has_tool_res && !raw.contains("TURN_TWO_QUEUED") {
                write_sse(&mut sock, None, Some(("c_t1", "turn1_gate", json!({})))).await;
            } else {
                write_sse(&mut sock, Some("done_ok"), None).await;
            }
        }
    });

    let db = MioDb::open_with_paths(
        db_dir.join("mio.db"),
        data_dir.join("part_blobs"),
        data_dir.join("no-backup"),
        None,
    )
    .unwrap();
    let mut adapters = PlatformAdapters::minimal("android");
    adapters.host_keepalive = Some(Arc::new(RecordingKeepAlive(Arc::clone(&events))));
    adapters.extra_tools = vec![gate_tool];
    let kernel = AgentKernel::with_adapters_and_db_dir(db, data_dir, db_dir, adapters);

    let sess = kernel.create_session(&NewChatDto::default()).await.unwrap();
    kernel
        .db()
        .upsert_provider(&Provider {
            id: "p-gap".into(),
            name: "Mock".into(),
            provider_type: ProviderType::OpenAI,
            base_url: format!("http://{addr}"),
            api_key: "sk".into(),
            path: String::new(),
            enabled: true,
            kind: ProviderKind::Model,
            thinking_passback: false,
            protocol_config: String::new(),
        })
        .unwrap();
    kernel
        .db()
        .upsert_model(&ModelInfo {
            id: "m-gap".into(),
            wire_id: "gpt-gap".into(),
            name: "GPT".into(),
            provider_id: "p-gap".into(),
            provider_name: "Mock".into(),
            model_type: ModelType::Chat,
            input_modalities: BTreeSet::new(),
            output_modalities: BTreeSet::new(),
            context_tokens: 128_000,
            temperature: None,
            top_p: None,
            thinking: None,
            capability_config: String::new(),
            max_output_tokens: Some(1024),
        })
        .unwrap();
    kernel.choose_model(Some(&sess.id), "", "m-gap").await.unwrap();
    let mut cfg = kernel.db().get_session_config(&sess.id).unwrap().unwrap_or_else(|| json!({}));
    cfg.as_object_mut()
        .unwrap()
        .insert("localTools".into(), json!(["workspace", "custom_test"]));
    kernel.db().put_session_config(&sess.id, &cfg).unwrap();
    kernel
        .interactions()
        .set_permission_direct(&sess.id, SessionPermission::Full);

    // ── 1. 连续排队回合交接：Turn 1 阻塞期间入队 Turn 2，放行后两轮全部跑完前绝不可出现全 0 空窗 ──
    let mut rx = kernel.subscribe_events();
    let (_, sub1) = kernel
        .send_chat(
            Some(sess.id.clone()),
            &NewChatDto::default(),
            vec![ChatMessagePart::Text { content: "TURN_ONE_BLOCK".into() }],
            "user",
        )
        .await
        .unwrap();
    tokio::time::timeout(Duration::from_secs(5), turn1_entered.notified())
        .await
        .unwrap();
    let (_, sub2) = kernel
        .send_chat(
            Some(sess.id.clone()),
            &NewChatDto::default(),
            vec![ChatMessagePart::Text { content: "TURN_TWO_QUEUED".into() }],
            "user",
        )
        .await
        .unwrap();
    assert!(sub2.queued);

    // 确保 worker 已推送首个 active_turns > 0 快照后清空历史，专门观察 Turn 1 -> Turn 2 交接区间
    let wait_t1 = Instant::now() + Duration::from_secs(3);
    while !events.lock().unwrap().iter().any(|s| s.active_turns > 0) {
        assert!(Instant::now() < wait_t1);
        tokio::time::sleep(Duration::from_millis(10)).await;
    }
    events.lock().unwrap().clear();

    turn1_release.notify_waiters();
    let mut terminal_count = 0usize;
    let deadline = Instant::now() + Duration::from_secs(8);
    while terminal_count < 2 {
        if let Ok(Ok(ServerEvent::Terminal { session_id, .. })) =
            tokio::time::timeout(Duration::from_millis(100), rx.recv()).await
        {
            if session_id == sess.id {
                terminal_count += 1;
            }
        }
        assert!(Instant::now() < deadline, "timed out waiting for 2 terminals, sub1={}", sub1.run_id);
    }
    let wait_idle = Instant::now() + Duration::from_secs(3);
    while events.lock().unwrap().last().copied() != Some(HostWorkloadSnapshot::default()) {
        assert!(Instant::now() < wait_idle);
        tokio::time::sleep(Duration::from_millis(10)).await;
    }
    {
        let handoff_snaps = events.lock().unwrap().clone();
        // 交接完成后最后一个快照为全 0，但最后一个快照之前的交接中途绝不能提前跌回全 0！
        let before_final = &handoff_snaps[..handoff_snaps.len().saturating_sub(1)];
        assert!(
            !before_final.contains(&HostWorkloadSnapshot::default()),
            "Turn 1 -> Turn 2 handoff dropped workload to 0 prematurely: {handoff_snaps:?}"
        );
    }

    // ── 2. 后台 Shell 结束 -> bg_receipts 写库 -> DeliverReceipt 唤醒空闲会话拉起回执回合：交接期零空窗 ──
    events.lock().unwrap().clear();
    #[cfg(target_os = "windows")]
    let short_bg = "Start-Sleep -Milliseconds 250; Write-Output 'BG_DONE'";
    #[cfg(not(target_os = "windows"))]
    let short_bg = "sleep 0.25; echo BG_DONE";
    let (_, st, _) = kernel
        .processes()
        .spawn_shell(&sess.id, short_bg, tmp.0.clone(), 0, true)
        .await
        .unwrap();
    assert_eq!(st, mio_tools::ProcessStatus::Running);

    // 等待后台作业触发的回执回合执行完毕（收到新的 Terminal）
    let deadline2 = Instant::now() + Duration::from_secs(8);
    loop {
        if let Ok(Ok(ServerEvent::Terminal { session_id, .. })) =
            tokio::time::timeout(Duration::from_millis(100), rx.recv()).await
        {
            if session_id == sess.id {
                break;
            }
        }
        assert!(Instant::now() < deadline2, "timed out waiting for bg receipt wakeup turn");
    }
    let wait_idle2 = Instant::now() + Duration::from_secs(3);
    while events.lock().unwrap().last().copied() != Some(HostWorkloadSnapshot::default()) {
        assert!(Instant::now() < wait_idle2);
        tokio::time::sleep(Duration::from_millis(10)).await;
    }
    let receipt_snaps = events.lock().unwrap().clone();
    let first_active_pos = receipt_snaps
        .iter()
        .position(|s| *s != HostWorkloadSnapshot::default())
        .expect("must record active bg/turn snapshots");
    let active_until_end = &receipt_snaps[first_active_pos..receipt_snaps.len() - 1];
    assert!(
        !active_until_end.contains(&HostWorkloadSnapshot::default()),
        "bg job completion -> DeliverReceipt -> receipt turn had a 1->0->1 keepalive gap: {receipt_snaps:?}"
    );
    srv.abort();
}

#[tokio::test]
async fn creation_comfy_and_video_background_workers_keep_workload_active_after_turn_ends() {
    use mio_model::{VideoAccessDto, VideoSubmitDto};
    use std::collections::HashMap;

    struct RecordingKeepAlive(Arc<Mutex<Vec<HostWorkloadSnapshot>>>);
    impl HostKeepAliveBackend for RecordingKeepAlive {
        fn update_workload(&self, workload: HostWorkloadSnapshot) {
            if let Ok(mut g) = self.0.lock() {
                g.push(workload);
            }
        }
    }

    let tmp = TempDirGuard::new("mio_ka_media_workers");
    let data_dir = tmp.0.join("data");
    let db_dir = data_dir.join("databases");
    fs::create_dir_all(&db_dir).unwrap();

    let events = Arc::new(Mutex::new(Vec::<HostWorkloadSnapshot>::new()));
    let comfy_release = Arc::new(Notify::new());
    let video_release = Arc::new(Notify::new());

    // 本地 Mock ComfyUI + 视频生成 HTTP 服务端
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let cr = Arc::clone(&comfy_release);
    let vr = Arc::clone(&video_release);
    let media_srv = tokio::spawn(async move {
        while let Ok((mut sock, _)) = listener.accept().await {
            let cr = Arc::clone(&cr);
            let vr = Arc::clone(&vr);
            tokio::spawn(async move {
                let mut buf = [0u8; 4096];
                let n = sock.read(&mut buf).await.unwrap_or(0);
                let req_line = String::from_utf8_lossy(&buf[..n])
                    .lines()
                    .next()
                    .unwrap_or("")
                    .to_string();
                let body_json = if req_line.contains("POST /prompt") {
                    json!({ "prompt_id": "pid_comfy_1" }).to_string()
                } else if req_line.contains("GET /history/") {
                    cr.notified().await;
                    // 返回显式执行错误使轮询立即进入终态退出（无需伪造图片下载路由）
                    json!({
                        "pid_comfy_1": {
                            "status": { "status_str": "error", "completed": false, "messages": [["execution_error", {"exception_message": "done_stop"}]] }
                        }
                    })
                    .to_string()
                } else if req_line.contains("POST /v1/videos") {
                    json!({ "id": "vid_rem_1", "status": "in_progress" }).to_string()
                } else {
                    vr.notified().await;
                    json!({ "id": "vid_rem_1", "status": "failed", "error": { "message": "done_stop" } }).to_string()
                };
                let resp = format!(
                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                    body_json.len(),
                    body_json
                );
                let _ = sock.write_all(resp.as_bytes()).await;
            });
        }
    });

    let db = MioDb::open_with_paths(
        db_dir.join("mio.db"),
        data_dir.join("part_blobs"),
        data_dir.join("no-backup"),
        None,
    )
    .unwrap();
    let mut adapters = PlatformAdapters::minimal("android");
    adapters.host_keepalive = Some(Arc::new(RecordingKeepAlive(Arc::clone(&events))));
    let kernel = AgentKernel::with_adapters_and_db_dir(db, data_dir, db_dir, adapters);

    // 1. CreationService::submit_comfy 启动后台轮询 Worker
    let base_url = format!("http://{addr}");
    let workflow = json!({ "1": { "class_type": "KSampler", "inputs": {} } });
    let _comfy_task = kernel
        .creation()
        .submit_comfy(&base_url, workflow, &HashMap::new())
        .await
        .unwrap();

    // 2. CreationProfileStore::submit_video_task 启动后台视频轮询 Worker
    kernel
        .creation_profiles()
        .save_video_profile(VideoAccessDto {
            profile: json!({
                "id": "vp-test",
                "name": "MockVideo",
                "protocol": "OpenAI",
                "baseUrl": format!("http://{addr}/v1"),
                "wireId": "sora-2"
            }),
            api_key: "sk-v".into(),
        })
        .unwrap();
    let _vid_task = kernel
        .creation_profiles()
        .submit_video_task(VideoSubmitDto {
            profile_id: "vp-test".into(),
            prompt: "test video".into(),
            owner: String::new(),
            operation: "gen".into(),
            arguments: None,
            offer: None,
        })
        .unwrap();

    // 断言无活跃对话回合（active_turns == 0）时，两个后台创作 Worker 均计入 active_background_jobs == 2
    let deadline = Instant::now() + Duration::from_secs(5);
    while events.lock().unwrap().last().map(|s| s.active_background_jobs) != Some(2) {
        assert!(
            Instant::now() < deadline,
            "expected active_background_jobs == 2 for Comfy + Video workers, got {:?}",
            *events.lock().unwrap()
        );
        tokio::time::sleep(Duration::from_millis(20)).await;
    }

    // 依次放行 ComfyUI 与 Video Worker（使用 notify_one 存储许可，避免首次 1.5s 轮询前调用 notify_waiters 丢信号），断言严格按 2 -> 1 -> 0 归零
    comfy_release.notify_one();
    let deadline_1 = Instant::now() + Duration::from_secs(8);
    while events.lock().unwrap().last().map(|s| s.active_background_jobs) != Some(1) {
        assert!(
            Instant::now() < deadline_1,
            "expected active_background_jobs == 1 after Comfy finishes, got {:?}",
            *events.lock().unwrap()
        );
        tokio::time::sleep(Duration::from_millis(20)).await;
    }

    video_release.notify_one();
    let deadline_0 = Instant::now() + Duration::from_secs(8);
    while events.lock().unwrap().last() != Some(&HostWorkloadSnapshot::default()) {
        assert!(
            Instant::now() < deadline_0,
            "expected workload to return to 0 after Video finishes, got {:?}",
            *events.lock().unwrap()
        );
        tokio::time::sleep(Duration::from_millis(20)).await;
    }
    media_srv.abort();
}
