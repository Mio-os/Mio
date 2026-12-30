//! Track A 前置测试题单 T01..T04 真入口集成测试（T05 位于 `host_keepalive_tracker_contract.rs`）。

use async_trait::async_trait;
use mio_db::MioDb;
use mio_kernel::{AgentKernel, SessionCommand};
use mio_llm::{format_for, ChatStreamRequest, ToolDefinition};
use mio_model::{
    invalidate_scopes, ChatMessagePart, ModelInfo, ModelType, NewChatDto, Provider, ProviderKind,
    ProviderType, ServerEvent, SessionPermission, ToolAccess, ToolCallStatus,
};
use mio_prompt::{HistoryReplayContext, PipelineCard, PipelineConfig, PromptBuilder};
use mio_tools::{
    PlatformAdapters, Tool, ToolCallContext, ToolCatalogMeta, ToolExposureTier, ToolResult,
};
use serde_json::{json, Map, Value};
use std::collections::{BTreeMap, BTreeSet, VecDeque};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};
use tokio::sync::{oneshot, Notify};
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

fn open_disk_db(data_dir: &Path, db_dir: &Path) -> MioDb {
    MioDb::open_with_paths(
        db_dir.join("mio.db"),
        data_dir.join("part_blobs"),
        data_dir.join("no-backup"),
        None,
    )
    .unwrap()
}

fn text_part(s: &str) -> Vec<ChatMessagePart> {
    vec![ChatMessagePart::Text { content: s.into() }]
}

struct BarrierTool {
    name: &'static str,
    access: ToolAccess,
    tier: ToolExposureTier,
    entered: Arc<Notify>,
    release: Arc<Notify>,
}

#[async_trait]
impl Tool for BarrierTool {
    fn name(&self) -> &str {
        self.name
    }

    fn access(&self) -> ToolAccess {
        self.access
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name.to_string(),
            description: format!("barrier tool {}", self.name),
            input_schema: json!({ "type": "object", "properties": {} }),
        }
    }

    fn catalog_meta(&self) -> ToolCatalogMeta {
        ToolCatalogMeta {
            group_id: "custom_test".into(),
            group_title: "CustomTest".into(),
            display_name: self.name.into(),
            exposure_tier: self.tier,
            source: "LOCAL".into(),
        }
    }

    async fn invoke(&self, _args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        self.entered.notify_waiters();
        tokio::select! {
            _ = self.release.notified() => ToolResult::ok(format!("{}_done", self.name)),
            _ = ctx.cancel.cancelled() => ToolResult::err("cancelled"),
        }
    }
}

#[derive(Clone)]
struct MockReply {
    thinking: Option<String>,
    text: Option<String>,
    tool_call: Option<(String, String, Value)>,
}

async fn read_http_json_body(sock: &mut TcpStream) -> Value {
    let mut buf = Vec::with_capacity(8192);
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
                let hdr_str = String::from_utf8_lossy(&buf[..pos]);
                for line in hdr_str.lines() {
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

async fn write_openai_sse(sock: &mut TcpStream, spec: &MockReply) {
    let mut body = String::new();
    if let Some(ref th) = spec.thinking {
        let frame = json!({ "choices": [{ "index": 0, "delta": { "reasoning_content": th }, "finish_reason": Value::Null }] });
        body.push_str(&format!("data: {frame}\n\n"));
    }
    if let Some(ref txt) = spec.text {
        let frame = json!({ "choices": [{ "index": 0, "delta": { "content": txt }, "finish_reason": Value::Null }] });
        body.push_str(&format!("data: {frame}\n\n"));
    }
    if let Some((ref id, ref name, ref args)) = spec.tool_call {
        let args_str = serde_json::to_string(args).unwrap();
        let frame = json!({
            "choices": [{
                "index": 0,
                "delta": {
                    "tool_calls": [{
                        "index": 0,
                        "id": id,
                        "type": "function",
                        "function": { "name": name, "arguments": args_str }
                    }]
                },
                "finish_reason": "tool_calls"
            }]
        });
        body.push_str(&format!("data: {frame}\n\n"));
    } else {
        let frame = json!({ "choices": [{ "index": 0, "delta": {}, "finish_reason": "stop" }] });
        body.push_str(&format!("data: {frame}\n\n"));
    }
    body.push_str("data: [DONE]\n\n");
    let http = format!(
        "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
        body.len(),
        body
    );
    let _ = sock.write_all(http.as_bytes()).await;
}

async fn spawn_scripted_llm(
    replies: Vec<MockReply>,
) -> (String, Arc<Mutex<Vec<Value>>>, tokio::task::JoinHandle<()>) {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let queue = Arc::new(Mutex::new(VecDeque::from(replies)));
    let captured = Arc::new(Mutex::new(Vec::new()));
    let cap_c = Arc::clone(&captured);
    let handle = tokio::spawn(async move {
        while let Ok((mut sock, _)) = listener.accept().await {
            let body = read_http_json_body(&mut sock).await;
            cap_c.lock().unwrap().push(body);
            let next = queue.lock().unwrap().pop_front().unwrap_or(MockReply {
                thinking: None,
                text: Some("fallback_ok".into()),
                tool_call: None,
            });
            write_openai_sse(&mut sock, &next).await;
        }
    });
    (format!("http://{addr}"), captured, handle)
}

async fn configure_openai_model(kernel: &AgentKernel, base_url: &str, session_id: &str, tools: Value) {
    kernel
        .db()
        .upsert_provider(&Provider {
            id: "p-mock".into(),
            name: "MockOpenAI".into(),
            provider_type: ProviderType::OpenAI,
            base_url: base_url.into(),
            api_key: "sk-mock".into(),
            path: String::new(),
            enabled: true,
            kind: ProviderKind::Model,
            thinking_passback: true,
            protocol_config: String::new(),
        })
        .unwrap();
    kernel
        .db()
        .upsert_model(&ModelInfo {
            id: "m-mock".into(),
            wire_id: "gpt-mock".into(),
            name: "GPT-Mock".into(),
            provider_id: "p-mock".into(),
            provider_name: "MockOpenAI".into(),
            model_type: ModelType::Chat,
            input_modalities: BTreeSet::new(),
            output_modalities: BTreeSet::new(),
            context_tokens: 128_000,
            temperature: None,
            top_p: None,
            thinking: None,
            capability_config: String::new(),
            max_output_tokens: Some(2048),
        })
        .unwrap();
    kernel.choose_model(Some(session_id), "", "m-mock").await.unwrap();
    let mut cfg = kernel
        .db()
        .get_session_config(session_id)
        .unwrap()
        .unwrap_or_else(|| json!({}));
    cfg.as_object_mut()
        .unwrap()
        .insert("localTools".into(), tools);
    kernel.db().put_session_config(session_id, &cfg).unwrap();
}

async fn wait_for_terminal(rx: &mut tokio::sync::broadcast::Receiver<ServerEvent>, run_id: &str) {
    let deadline = Instant::now() + Duration::from_secs(10);
    while Instant::now() < deadline {
        if let Ok(Ok(ServerEvent::Terminal { run_id: r, .. })) =
            tokio::time::timeout(Duration::from_millis(100), rx.recv()).await
        {
            if r == run_id {
                return;
            }
        }
    }
    panic!("timed out waiting for Terminal on run_id={run_id}");
}

#[test]
fn t01_multistep_turn_persists_each_step_silently_recovers_from_sigkill_and_resumes_with_continue() {
    let tmp = TempDirGuard::new("mio_t01_sigkill");
    let data_dir = tmp.0.join("data");
    let db_dir = data_dir.join("databases");
    let ws_dir = data_dir.join("workenv").join("default");
    fs::create_dir_all(&db_dir).unwrap();
    fs::create_dir_all(&ws_dir).unwrap();
    fs::write(ws_dir.join("seed.txt"), "SEED_PAYLOAD_42").unwrap();

    let step2_entered = Arc::new(Notify::new());
    let step2_never = Arc::new(Notify::new());
    let barrier_tool = Arc::new(BarrierTool {
        name: "guarded_write_op",
        access: ToolAccess::Write,
        tier: ToolExposureTier::Core,
        entered: Arc::clone(&step2_entered),
        release: Arc::clone(&step2_never),
    });

    // 独立 Mock LLM Runtime（跨 kernel1 SIGKILL 与 kernel2 冷启动存活）
    let llm_rt = tokio::runtime::Builder::new_multi_thread()
        .worker_threads(2)
        .enable_all()
        .build()
        .unwrap();
    let (base_url, captured_reqs, llm_srv) = llm_rt.block_on(spawn_scripted_llm(vec![
        MockReply {
            thinking: Some("第1步思考：先读取种子文件".into()),
            text: Some("正在读取 seed.txt".into()),
            tool_call: Some((
                "call_read_1".into(),
                "workenv_read_file".into(),
                json!({ "path": "seed.txt" }),
            )),
        },
        MockReply {
            thinking: Some("第2步思考：准备写入受保护文件".into()),
            text: Some("即将执行写操作".into()),
            tool_call: Some(("call_write_2".into(), "guarded_write_op".into(), json!({}))),
        },
        MockReply {
            thinking: None,
            text: Some("已从断点无缝续跑完成".into()),
            tool_call: None,
        },
    ]));

    // ── 进程 1：真实运行第 1 步完成 → 第 2 步 AwaitingApproval → 放行后执行中直接强断模拟 SIGKILL ──
    let rt1 = tokio::runtime::Builder::new_multi_thread()
        .worker_threads(2)
        .enable_all()
        .build()
        .unwrap();
    let sid = rt1.block_on(async {
        let db1 = open_disk_db(&data_dir, &db_dir);
        let mut adapters = PlatformAdapters::minimal("test");
        adapters.extra_tools = vec![barrier_tool.clone()];
        let kernel1 =
            AgentKernel::with_adapters_and_db_dir(db1, data_dir.clone(), db_dir.clone(), adapters);
        let sess = kernel1.create_session(&NewChatDto::default()).await.unwrap();
        configure_openai_model(&kernel1, &base_url, &sess.id, json!(["workenv", "custom_test"])).await;
        kernel1.interactions().set_permission_direct(&sess.id, SessionPermission::Guarded);

        let mut ev_rx = kernel1.subscribe_events();
        let (_, sub) = kernel1
            .send_chat_with_request_id(
                Some(sess.id.clone()),
                &NewChatDto::default(),
                text_part("开始两步任务"),
                "user",
                Some("rep_t01".into()),
            )
            .await
            .unwrap();
        assert!(!sub.queued);

        let deadline = Instant::now() + Duration::from_secs(8);
        let approval_id = loop {
            let (approvals, _) = kernel1.interactions().snapshot_interactions(&sess.id);
            if let Some(a) = approvals.first() {
                break a.id.clone();
            }
            assert!(Instant::now() < deadline, "timed out waiting for AwaitingApproval");
            tokio::time::sleep(Duration::from_millis(20)).await;
        };

        let tl_mid = kernel1.db().get_timeline(&sess.id).unwrap();
        let in_flight = tl_mid
            .messages
            .iter()
            .find(|m| m.id == "rep_t01")
            .expect("step 1 & awaiting approval must already be persisted in mio.db");
        assert!(in_flight.finished_at.is_none());
        assert!(in_flight.parts.iter().any(|p| matches!(
            p,
            ChatMessagePart::Tool { name, status: Some(ToolCallStatus::Succeeded), content, .. }
                if name == "workenv_read_file" && content.contains("SEED_PAYLOAD_42")
        )));
        assert!(in_flight.parts.iter().any(|p| matches!(
            p,
            ChatMessagePart::Tool { name, status: Some(ToolCallStatus::AwaitingApproval), running: true, .. }
                if name == "guarded_write_op"
        )));

        while let Ok(ev) = ev_rx.try_recv() {
            if let ServerEvent::Invalidate { scope, reply_id, .. } = ev {
                assert!(
                    !(scope == invalidate_scopes::MESSAGES && reply_id.as_deref() == Some("rep_t01")),
                    "persist_in_flight_step must NEVER emit Invalidate(MESSAGES) for active reply"
                );
            }
        }

        assert!(kernel1.resolve_approval(&sess.id, &approval_id, true, None));
        tokio::time::timeout(Duration::from_secs(5), step2_entered.notified()).await.unwrap();
        sess.id
    });
    rt1.shutdown_background();

    {
        let raw_db = open_disk_db(&data_dir, &db_dir);
        let raw_msg = raw_db
            .get_timeline(&sid)
            .unwrap()
            .messages
            .into_iter()
            .find(|m| m.id == "rep_t01")
            .expect("in-flight row must survive SIGKILL on disk");
        assert!(raw_msg.finished_at.is_none());
    }

    llm_rt.block_on(async {
        let db2 = open_disk_db(&data_dir, &db_dir);
        let kernel2 = AgentKernel::with_adapters_and_db_dir(
            db2,
            data_dir.clone(),
            db_dir.clone(),
            PlatformAdapters::minimal("test"),
        );
        let healed = kernel2
            .db()
            .get_timeline(&sid)
            .unwrap()
            .messages
            .into_iter()
            .find(|m| m.id == "rep_t01")
            .expect("reconciled message");
        assert!(healed.finished_at.is_some());
        assert_eq!(healed.stats.as_ref().unwrap()["interrupted"], json!(true));
        assert!(healed.parts.iter().any(|p| matches!(p, ChatMessagePart::Thinking { finished_at: Some(_), .. })));
        assert!(healed.parts.iter().any(|p| matches!(
            p,
            ChatMessagePart::Tool { name, status: Some(ToolCallStatus::Cancelled), running: false, .. }
                if name == "guarded_write_op"
        )));

        let mut rx2 = kernel2.subscribe_events();
        let (_, sub2) = kernel2
            .send_chat(Some(sid.clone()), &NewChatDto::default(), text_part("继续"), "user")
            .await
            .unwrap();
        wait_for_terminal(&mut rx2, &sub2.run_id).await;

        let reqs = captured_reqs.lock().unwrap();
        assert_eq!(reqs.len(), 3);
        let resume_body = serde_json::to_string(&reqs[2]).unwrap();
        assert!(resume_body.contains("SEED_PAYLOAD_42"), "{resume_body}");
        assert!(resume_body.contains("正在读取 seed.txt"), "{resume_body}");
        assert!(resume_body.contains("继续"));
    });
    llm_srv.abort();
}

#[tokio::test]
async fn t02_prefix_revision_change_and_regenerate_steer_never_duplicate_in_flight_or_drop_prior_segment() {
    let tmp = TempDirGuard::new("mio_t02_assemble");
    let data_dir = tmp.0.join("data");
    let db_dir = data_dir.join("databases");
    fs::create_dir_all(&db_dir).unwrap();

    let steer_gate_entered = Arc::new(Notify::new());
    let steer_gate_release = Arc::new(Notify::new());
    let gate_read = Arc::new(BarrierTool {
        name: "gate_read_probe",
        access: ToolAccess::Read,
        tier: ToolExposureTier::Core,
        entered: Arc::clone(&steer_gate_entered),
        release: Arc::clone(&steer_gate_release),
    });
    let deferred_op = Arc::new(BarrierTool {
        name: "deferred_alpha_op",
        access: ToolAccess::Read,
        tier: ToolExposureTier::Deferred,
        entered: Arc::new(Notify::new()),
        release: Arc::new(Notify::new()),
    });

    let (base_url, captured_reqs, llm_srv) = spawn_scripted_llm(vec![
        // Sub-case A (turn 1): Step 1 reveals deferred_alpha_op -> triggers prefix_revision change -> Step 2 finishes
        MockReply {
            thinking: None,
            text: Some("检索延迟工具".into()),
            tool_call: Some((
                "call_reveal_1".into(),
                "search_tools".into(),
                json!({ "query": "deferred_alpha_op" }),
            )),
        },
        MockReply {
            thinking: None,
            text: Some("首轮回答完毕".into()),
            tool_call: None,
        },
        // Sub-case B (Regenerate from u1): Step 1 outputs Segment1_Text + gate_read_probe (while Steer is injected)
        MockReply {
            thinking: None,
            text: Some("Segment1_Text".into()),
            tool_call: Some(("call_gate_seg1".into(), "gate_read_probe".into(), json!({}))),
        },
        // After Steer switches segment -> Step 2 calls search_tools revealing deferred_alpha_op (changing prefix_revision)
        MockReply {
            thinking: None,
            text: Some("Segment2_Before_Reveal".into()),
            tool_call: Some((
                "call_ctx_seg2".into(),
                "search_tools".into(),
                json!({ "query": "deferred_alpha_op" }),
            )),
        },
        MockReply {
            thinking: None,
            text: Some("Segment2_Final".into()),
            tool_call: None,
        },
    ])
    .await;

    let db = open_disk_db(&data_dir, &db_dir);
    let mut adapters = PlatformAdapters::minimal("test");
    adapters.extra_tools = vec![gate_read, deferred_op];
    let kernel =
        AgentKernel::with_adapters_and_db_dir(db, data_dir.clone(), db_dir.clone(), adapters);
    let sess = kernel.create_session(&NewChatDto::default()).await.unwrap();
    configure_openai_model(
        &kernel,
        &base_url,
        &sess.id,
        json!(["workenv", "agent", "memory", "knowledge", "schedule", "context", "skill", "search_tools", "custom_test"]),
    )
    .await;
    kernel.interactions().set_permission_direct(&sess.id, SessionPermission::Full);

    let mut rx = kernel.subscribe_events();
    let (_, sub1) = kernel
        .send_chat_with_request_id(Some(sess.id.clone()), &NewChatDto::default(), text_part("问题一"), "user", Some("req_u1".into()))
        .await
        .unwrap();
    wait_for_terminal(&mut rx, &sub1.run_id).await;

    {
        let reqs = captured_reqs.lock().unwrap();
        assert_eq!(reqs.len(), 2);
        let step2_msgs = reqs[1]["messages"].as_array().unwrap();
        let asst_tc_hits = step2_msgs
            .iter()
            .filter(|m| {
                m["role"] == "assistant"
                    && m["tool_calls"]
                        .as_array()
                        .is_some_and(|arr| arr.iter().any(|tc| tc["id"] == "call_reveal_1"))
            })
            .count();
        let tool_res_hits = step2_msgs
            .iter()
            .filter(|m| m["role"] == "tool" && m["tool_call_id"] == "call_reveal_1")
            .count();
        assert_eq!(
            asst_tc_hits, 1,
            "assistant tool_call 'call_reveal_1' must appear strictly ONCE after assemble(1), got {asst_tc_hits}"
        );
        assert_eq!(
            tool_res_hits, 1,
            "tool result 'call_reveal_1' must appear strictly ONCE after assemble(1), got {tool_res_hits}"
        );
    }

    // ── Sub-case B: Regenerate(truncate_after_message_id=Some("user_req_u1")) + Steer 切段 + prefix_revision 变更 ──
    // 清空前轮已揭示状态以便在切段后再次通过 tool_reveal 推进 prefix_revision
    kernel.tool_reveal().clear_session(&sess.id);
    let regen_run_id = kernel
        .regenerate(&sess.id, "user_req_u1", "regen_seg_1")
        .await
        .unwrap()
        .expect("regenerate started");
    tokio::time::timeout(Duration::from_secs(5), steer_gate_entered.notified())
        .await
        .expect("regenerate step 1 entered gate_read_probe");

    // 在第 1 步工具执行期间压入 Steer 插话
    let actor = kernel.ensure_session_actor(&sess.id).await;
    let (stx, srx) = oneshot::channel();
    actor
        .send(SessionCommand::EnqueueSteer {
            parts: vec![ChatMessagePart::Text {
                content: "Steer_Followup_Instruction".into(),
            }],
            source: "user".into(),
            reply: stx,
        })
        .await
        .unwrap();
    assert!(srx.await.unwrap());
    // 推进 context_views revision，确保切段后的第 2 步完成工具调用后再次触发 assemble
    steer_gate_release.notify_waiters();

    // 等第 4 次 LLM 请求发出前（或在 context_manage 后推进 tool_reveal 强制下一步重拼）
    // 为 100% 确定性触发切段后 step > 1 的 assemble，我们在收到第 4 个请求时揭示 deferred_alpha_op
    let deadline = Instant::now() + Duration::from_secs(8);
    while captured_reqs.lock().unwrap().len() < 4 {
        assert!(Instant::now() < deadline, "timed out waiting for req 4");
        tokio::time::sleep(Duration::from_millis(15)).await;
    }
    kernel
        .tool_reveal()
        .reveal(&sess.id, &["deferred_alpha_op".to_string()]);
    wait_for_terminal(&mut rx, &regen_run_id).await;

    let reqs = captured_reqs.lock().unwrap();
    assert_eq!(reqs.len(), 5);
    let req5_raw = serde_json::to_string(&reqs[4]["messages"]).unwrap();
    assert!(
        req5_raw.contains("Segment1_Text"),
        "post-Steer assemble must NOT truncate Segment1_Text at old truncate_after_message_id: {req5_raw}"
    );
    assert!(
        req5_raw.contains("Steer_Followup_Instruction"),
        "post-Steer assemble must NOT truncate Steer message: {req5_raw}"
    );
    let req5_msgs = reqs[4]["messages"].as_array().unwrap();
    let seg2_tc_hits = req5_msgs
        .iter()
        .filter(|m| {
            m["role"] == "assistant"
                && m["tool_calls"]
                    .as_array()
                    .is_some_and(|arr| arr.iter().any(|tc| tc["id"] == "call_ctx_seg2"))
        })
        .count();
    assert_eq!(
        seg2_tc_hits, 1,
        "in-flight segment 2 tool_call must NOT be duplicated on post-Steer assemble"
    );
    llm_srv.abort();
}

#[test]
fn t03_pure_thinking_and_streaming_args_crash_replays_valid_non_empty_bodies_across_all_five_protocols() {
    let tmp = TempDirGuard::new("mio_t03_five_proto");
    let db = open_disk_db(&tmp.0, &tmp.0);
    db.upsert_session(&mio_model::ChatSession {
        id: "s-5p".into(),
        title: "5p".into(),
        assistant_id: String::new(),
        model_id: Some("m1".into()),
        created_at: 100,
        updated_at: 100,
        pinned: false,
        parent_session_id: None,
        origin_message_id: None,
        config: None,
        session_type: mio_model::SessionType::Main,
        depth: 0,
        dispatched_by_automation: false,
    })
    .unwrap();
    db.append_user("s-5p", "u1", &text_part("写一个快排"), "user").unwrap();
    db.save_assistant_reply(
        "s-5p",
        "rep_half",
        &[
            ChatMessagePart::Thinking {
                content: "先考虑基准选择与原地分区...".into(),
                created_at: 200,
                finished_at: None,
                signature: None,
            },
            ChatMessagePart::Tool {
                name: "workenv_write_file".into(),
                content: String::new(),
                arguments: r#"{"path":"qsort.rs","content":"fn "#.into(),
                running: true,
                tool_call_id: Some("tc_orphan".into()),
                thought_signature: None,
                status: Some(ToolCallStatus::StreamingArgs),
                job_id: None,
            },
        ],
        Some("m1"),
        200,
        None,
        None,
        "",
    )
    .unwrap();
    assert_eq!(db.reconcile_unfinished_assistant_messages(300).unwrap(), 1);
    db.append_user("s-5p", "u2", &text_part("继续"), "user").unwrap();
    let chain = db.get_timeline("s-5p").unwrap().messages;

    for (proto, model_id) in [
        (ProviderType::Claude, "claude-sonnet-4-6"),
        (ProviderType::Google, "gemini-2.5-pro"),
        (ProviderType::GeminiInteractions, "gemini-2.5-pro"),
        (ProviderType::OpenAI, "gpt-5"),
        (ProviderType::OpenAIResponses, "gpt-5"),
    ] {
        let ctx = HistoryReplayContext::for_target(proto, "2:p1@https://api.example.com/v1", model_id, true, true);
        let lines = PromptBuilder::history_from_timeline_for_target(&chain, &ctx);
        let cfg = PipelineConfig {
            model: model_id.into(),
            user_name: "User".into(),
            max_context: 128_000,
            max_response: 2048,
            ..PipelineConfig::default()
        };
        let built = PromptBuilder::build(&PipelineCard::default(), None, &lines, &cfg);
        let req = ChatStreamRequest {
            messages: built.to_prompt_messages(),
            model_id: model_id.into(),
            provider: Provider {
                id: "p1".into(),
                name: "P".into(),
                provider_type: proto,
                base_url: "https://api.example.com/v1".into(),
                api_key: "sk-test".into(),
                path: String::new(),
                enabled: true,
                kind: ProviderKind::Model,
                thinking_passback: true,
                protocol_config: String::new(),
            },
            max_tokens: Some(1024),
            tools: Vec::new(),
            temperature: None,
            top_p: None,
            extra_body: None,
            extra_headers: BTreeMap::new(),
            video_input_format: None,
            native_web_search: None,
            disable_tool_calls: false,
            stream: true,
            resolved_profile: None,
            server_state_resume: None,
        };
        let raw = serde_json::to_string(&format_for(proto).build_request(&req).body).unwrap();
        assert!(!raw.contains("tc_orphan") && !raw.contains("workenv_write_file"), "{proto:?}: {raw}");
        assert!(raw.contains("[生成已中断]"), "{proto:?} missing placeholder: {raw}");
    }
}

#[tokio::test]
async fn t04_concurrent_session_delete_during_in_flight_persist_never_triggers_fk_error() {
    let tmp = TempDirGuard::new("mio_t04_del_fk");
    let (data_dir, db_dir) = (tmp.0.join("data"), tmp.0.join("data/databases"));
    fs::create_dir_all(&db_dir).unwrap();

    let (entered, release) = (Arc::new(Notify::new()), Arc::new(Notify::new()));
    let gate = Arc::new(BarrierTool {
        name: "block_for_delete",
        access: ToolAccess::Read,
        tier: ToolExposureTier::Core,
        entered: Arc::clone(&entered),
        release: Arc::clone(&release),
    });
    let (base_url, _, llm_srv) = spawn_scripted_llm(vec![MockReply {
        thinking: None,
        text: Some("step before delete".into()),
        tool_call: Some(("call_del_1".into(), "block_for_delete".into(), json!({}))),
    }])
    .await;

    let db = open_disk_db(&data_dir, &db_dir);
    let mut adapters = PlatformAdapters::minimal("test");
    adapters.extra_tools = vec![gate];
    let kernel = AgentKernel::with_adapters_and_db_dir(db.clone(), data_dir, db_dir, adapters);
    let sess = kernel.create_session(&NewChatDto::default()).await.unwrap();
    configure_openai_model(&kernel, &base_url, &sess.id, json!(["custom_test"])).await;

    let _ = kernel
        .send_chat_with_request_id(Some(sess.id.clone()), &NewChatDto::default(), text_part("delete me"), "user", Some("rep_del".into()))
        .await
        .unwrap();
    tokio::time::timeout(Duration::from_secs(5), entered.notified()).await.unwrap();

    kernel.delete_session_clean(&sess.id).await.unwrap();
    assert!(db.get_session(&sess.id).unwrap().is_none());
    assert!(db
        .save_assistant_reply_if_session_exists(&sess.id, "rep_del", &text_part("late write"), Some("m-mock"), 100, None, None, "")
        .unwrap()
        .is_none());
    llm_srv.abort();
}
