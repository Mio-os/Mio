//! BUG-0015 工具并发执行模式（`ToolExecutionMode`）与串行屏障核心契约测试：
//! 1. `ToolExecutionMode` `as_str()` / serde `SCREAMING_SNAKE_CASE` / `effective(ToolAccess)` 全真值表正反例；
//! 2. `ToolRegistry::catalog()` 暴露 8 个有状态/阻塞 `Read` 工具（含 `mio-tools::SkillTool` 与 `UnifiedSkillTool`）
//!    为 `access=READ, executionMode=EXCLUSIVE`，纯只读工具保持 `access=READ, executionMode=AUTO`；
//! 3. 真实 `AgentKernel` 工具批执行引擎（`execute_tools_batch`）：
//!    - 连续 2+ 个 `Read+Auto` 工具经 `Barrier(2)` 证明真实并发且受 `Semaphore(6)` 限流；
//!    - 穿插 `Read+Exclusive` 工具拆分为串行屏障（慢调用必先于快调用落定），并保原调用序回灌；
//!    - 反例：`Write+Parallel` 工具仍因 `access != Read` 强制串行执行；
//! 4. 权限保持：`context_manage` 保持 `Read`，`PLAN` 与 `GUARDED` 无审批直跑，`context_export_file` 在 `PLAN` 仍被拒。

use async_trait::async_trait;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_llm::ToolDefinition;
use mio_model::{
    message_source, ChatMessagePart, ModelInfo, NewChatDto, Provider, ProviderType,
    SessionPermission, ToolAccess, ToolExecutionMode,
};
use mio_tools::{
    BrowserBackend, BrowserTabInfo, DeviceAppEntry, DeviceBackend, DeviceCapabilities,
    DeviceFindOutcome, DeviceForegroundApp, DeviceScreenshot, PlatformAdapters, SkillStore,
    SkillTool, Tool, ToolCallContext, ToolCatalogMeta, ToolRegistry, ToolResult,
    ToolRevealRegistry,
};
use serde_json::{json, Map, Value};
use std::collections::HashMap;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio::sync::Barrier;
use uuid::Uuid;

struct StubBrowserBackend;

#[async_trait]
impl BrowserBackend for StubBrowserBackend {
    fn is_available(&self) -> bool { true }
    fn backend_name(&self) -> &str { "stub-browser" }
    async fn open(&self, u: &str) -> Result<BrowserTabInfo, String> {
        Ok(BrowserTabInfo { tab_id: "t1".into(), title: "s".into(), url: u.into(), active: true })
    }
    async fn navigate(&self, _: Option<&str>, u: &str) -> Result<BrowserTabInfo, String> { self.open(u).await }
    async fn snapshot(&self, _: Option<&str>) -> Result<String, String> { Ok(String::new()) }
    async fn click(&self, _: Option<&str>, _: &str) -> Result<String, String> { Ok("ok".into()) }
    async fn type_text(&self, _: Option<&str>, _: &str, _: &str) -> Result<String, String> { Ok("ok".into()) }
    async fn scroll(&self, _: Option<&str>, _: i32) -> Result<String, String> { Ok("ok".into()) }
    async fn eval_js(&self, _: Option<&str>, _: &str) -> Result<String, String> { Ok("null".into()) }
    async fn screenshot(&self, _: Option<&str>) -> Result<Vec<u8>, String> { Ok(vec![0u8; 4]) }
    async fn list_tabs(&self) -> Result<Vec<BrowserTabInfo>, String> { Ok(Vec::new()) }
    async fn back(&self, _: Option<&str>) -> Result<String, String> { Ok("ok".into()) }
    async fn close(&self, _: Option<&str>) -> Result<String, String> { Ok("ok".into()) }
    async fn wait(&self, _: u64) -> Result<String, String> { Ok("ok".into()) }
}

struct StubDeviceBackend;

#[async_trait]
impl DeviceBackend for StubDeviceBackend {
    fn capabilities(&self) -> DeviceCapabilities { DeviceCapabilities::windows() }
    async fn dump_ui(&self, _: bool) -> Result<String, String> { Ok(String::new()) }
    async fn find_elements(&self, _: Option<&str>, _: Option<&str>, _: Option<&str>, _: bool, _: usize) -> Result<DeviceFindOutcome, String> { Ok(DeviceFindOutcome::default()) }
    async fn click_element(&self, _: Option<&str>, _: Option<&str>, _: Option<&str>, _: bool) -> Result<String, String> { Ok("ok".into()) }
    async fn screenshot(&self) -> Result<DeviceScreenshot, String> {
        Ok(DeviceScreenshot { file_uri: "file:///tmp/a.png".into(), screen_width: 100, screen_height: 100, image_width: 100, image_height: 100 })
    }
    async fn tap(&self, _: i32, _: i32, _: &str, _: bool) -> Result<String, String> { Ok("ok".into()) }
    async fn long_press(&self, _: i32, _: i32, _: u64) -> Result<String, String> { Ok("ok".into()) }
    async fn swipe(&self, _: &str, _: f64) -> Result<String, String> { Ok("ok".into()) }
    async fn system_action(&self, _: &str, _: Option<&str>) -> Result<String, String> { Ok("ok".into()) }
    async fn input_text(&self, _: &str, _: Option<&str>, _: Option<&str>, _: Option<&str>) -> Result<String, String> { Ok("ok".into()) }
    async fn scroll_to_element(&self, _: &str, _: Option<&str>, _: Option<&str>, _: &str, _: usize) -> Result<String, String> { Ok("ok".into()) }
    async fn get_current_app(&self) -> Result<DeviceForegroundApp, String> {
        Ok(DeviceForegroundApp { app_id: "s".into(), activity_or_process: "s".into(), window_title: "s".into() })
    }
    async fn list_apps(&self, _: Option<&str>, _: usize) -> Result<Vec<DeviceAppEntry>, String> { Ok(Vec::new()) }
    async fn get_app_info(&self, _: &str) -> Result<String, String> { Ok("ok".into()) }
    async fn launch_app(&self, _: &str) -> Result<String, String> { Ok("ok".into()) }
    async fn open_url(&self, _: &str) -> Result<String, String> { Ok("ok".into()) }
    async fn clipboard_get(&self) -> Result<Option<String>, String> { Ok(None) }
    async fn clipboard_set(&self, _: &str) -> Result<String, String> { Ok("ok".into()) }
    async fn wait_for(&self, _: Option<&str>, _: Option<&str>, _: Option<u64>, _: u64) -> Result<String, String> { Ok("ok".into()) }
}

// ── Test 1: ToolExecutionMode truth table & serialization ────────────────────

#[test]
fn tool_execution_mode_serde_as_str_and_effective_truth_table() {
    assert_eq!(ToolExecutionMode::default(), ToolExecutionMode::Auto);
    assert_eq!(ToolExecutionMode::Auto.as_str(), "AUTO");
    assert_eq!(ToolExecutionMode::Parallel.as_str(), "PARALLEL");
    assert_eq!(ToolExecutionMode::Exclusive.as_str(), "EXCLUSIVE");

    for (mode, expected_json) in [
        (ToolExecutionMode::Auto, "\"AUTO\""),
        (ToolExecutionMode::Parallel, "\"PARALLEL\""),
        (ToolExecutionMode::Exclusive, "\"EXCLUSIVE\""),
    ] {
        let encoded = serde_json::to_string(&mode).unwrap();
        assert_eq!(encoded, expected_json);
        assert_eq!(serde_json::from_str::<ToolExecutionMode>(&encoded).unwrap(), mode);
    }

    assert_eq!(ToolExecutionMode::Auto.effective(ToolAccess::Read), ToolExecutionMode::Parallel);
    for non_read in [
        ToolAccess::Write,
        ToolAccess::Change,
        ToolAccess::Shell,
        ToolAccess::Native,
        ToolAccess::AlwaysAsk,
        ToolAccess::Unknown,
    ] {
        assert_eq!(
            ToolExecutionMode::Auto.effective(non_read),
            ToolExecutionMode::Exclusive,
            "Auto must fail-closed to Exclusive for {non_read:?}"
        );
    }
    // Counterexample: Exclusive overrides Read; Parallel stays Parallel
    assert_eq!(ToolExecutionMode::Exclusive.effective(ToolAccess::Read), ToolExecutionMode::Exclusive);
    assert_eq!(ToolExecutionMode::Parallel.effective(ToolAccess::Write), ToolExecutionMode::Parallel);
}

// ── Test 2: Full catalog contract (8 Exclusive Read tools vs Pure Read tools) ─

#[test]
fn registry_and_catalog_expose_exact_execution_modes_for_exclusive_and_pure_read_tools() {
    let dir = std::env::temp_dir().join(format!("mio-exec-mode-cat-{}", Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let mut platform = PlatformAdapters::minimal(std::env::consts::OS);
    platform.browser = Some(Arc::new(StubBrowserBackend));
    platform.device = Some(Arc::new(StubDeviceBackend));

    let kernel = AgentKernel::with_adapters(MioDb::open_in_memory().unwrap(), dir.clone(), platform);
    let reg = kernel.tools();
    let catalog: HashMap<String, _> = reg
        .catalog(&HashMap::new())
        .into_iter()
        .map(|d| (d.name.clone(), d))
        .collect();

    for name in [
        "context_manage",
        "search_tools",
        "skill",
        "read_tool_output",
        "ask_user_question",
        "browser_screenshot",
        "browser_wait",
        "device_wait_for",
    ] {
        let tool = reg.get(name).unwrap_or_else(|| panic!("missing tool '{name}'"));
        assert_eq!(tool.access(), ToolAccess::Read, "{name} must keep ToolAccess::Read");
        assert_eq!(tool.execution_mode(), ToolExecutionMode::Exclusive, "{name} must be Exclusive");
        assert_eq!(tool.effective_execution_mode(), ToolExecutionMode::Exclusive);
        let dto = catalog.get(name).unwrap_or_else(|| panic!("missing '{name}' in catalog"));
        assert_eq!(dto.access, ToolAccess::Read);
        assert_eq!(dto.execution_mode, "EXCLUSIVE", "catalog executionMode mismatch for {name}");
    }

    // Explicitly verify standalone mio_tools::SkillTool in addition to UnifiedSkillTool
    let standalone_skill = SkillTool {
        store: Arc::new(SkillStore::new(dir.join("standalone_skills"))),
        reveal: ToolRevealRegistry::new(),
        available_tools: Arc::new(Vec::new),
    };
    assert_eq!(standalone_skill.access(), ToolAccess::Read);
    assert_eq!(standalone_skill.execution_mode(), ToolExecutionMode::Exclusive);
    assert_eq!(standalone_skill.effective_execution_mode(), ToolExecutionMode::Exclusive);
    let mut standalone_reg = ToolRegistry::new();
    standalone_reg.register(Arc::new(standalone_skill));
    let standalone_dto = standalone_reg
        .catalog(&HashMap::new())
        .into_iter()
        .find(|d| d.name == "skill")
        .expect("standalone skill in catalog");
    assert_eq!(standalone_dto.execution_mode, "EXCLUSIVE");

    for name in [
        "workenv_read_file",
        "workenv_glob",
        "workenv_grep",
        "workenv_list_files",
        "memory_read",
        "todo_read",
        "agent_list",
        "job_list",
        "skill_list",
        "browser_observe",
        "browser_read",
        "device_list_apps",
    ] {
        let tool = reg.get(name).unwrap_or_else(|| panic!("missing pure read tool '{name}'"));
        assert_eq!(tool.access(), ToolAccess::Read);
        assert_eq!(tool.execution_mode(), ToolExecutionMode::Auto);
        assert_eq!(tool.effective_execution_mode(), ToolExecutionMode::Parallel);
        let dto = catalog.get(name).expect("pure read tool in catalog");
        assert_eq!(dto.access, ToolAccess::Read);
        assert_eq!(dto.execution_mode, "AUTO");
    }

    let export_tool = reg.get("context_export_file").expect("context_export_file");
    assert_eq!(export_tool.access(), ToolAccess::Write);
    assert_eq!(export_tool.effective_execution_mode(), ToolExecutionMode::Exclusive);

    let _ = std::fs::remove_dir_all(&dir);
}

// ── Test 3: Real AgentKernel batch execution concurrency + serial barriers ───

fn test_meta(name: &str) -> ToolCatalogMeta {
    ToolCatalogMeta {
        group_id: "test_exec_mode".into(),
        group_title: "Test".into(),
        display_name: name.into(),
        exposure_tier: mio_tools::ToolExposureTier::Core,
        source: "LOCAL".into(),
    }
}

struct SharedBatchProbe {
    parallel_in_flight: AtomicUsize,
    parallel_peak: AtomicUsize,
    exclusive_in_flight: AtomicUsize,
    timeline: Mutex<Vec<String>>,
    barrier_pair_1: Arc<Barrier>,
    barrier_pair_2: Arc<Barrier>,
}

struct BarrierParallelReadTool {
    name: &'static str,
    probe: Arc<SharedBatchProbe>,
}

#[async_trait]
impl Tool for BarrierParallelReadTool {
    fn name(&self) -> &str { self.name }
    fn access(&self) -> ToolAccess { ToolAccess::Read }
    fn catalog_meta(&self) -> ToolCatalogMeta { test_meta(self.name) }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name.into(),
            description: "Barrier-synchronized pure read test tool".into(),
            input_schema: json!({
                "type": "object",
                "properties": { "label": { "type": "string" }, "phase": { "type": "integer" } },
                "required": ["label", "phase"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _: &ToolCallContext) -> ToolResult {
        let label = args.get("label").and_then(Value::as_str).unwrap_or("?");
        let phase = args.get("phase").and_then(Value::as_u64).unwrap_or(1);
        assert_eq!(self.probe.exclusive_in_flight.load(Ordering::SeqCst), 0);
        self.probe.timeline.lock().unwrap().push(format!("start:{label}"));
        let cur = self.probe.parallel_in_flight.fetch_add(1, Ordering::SeqCst) + 1;
        self.probe.parallel_peak.fetch_max(cur, Ordering::SeqCst);
        let barrier = if phase == 1 { &self.probe.barrier_pair_1 } else { &self.probe.barrier_pair_2 };
        if tokio::time::timeout(Duration::from_secs(3), barrier.wait()).await.is_err() {
            self.probe.parallel_in_flight.fetch_sub(1, Ordering::SeqCst);
            return ToolResult::err(format!("BARRIER_TIMEOUT: {label} was serialized instead of concurrent"));
        }
        self.probe.parallel_in_flight.fetch_sub(1, Ordering::SeqCst);
        self.probe.timeline.lock().unwrap().push(format!("end:{label}"));
        ToolResult::ok(format!("par-ok:{label}"))
    }
}

struct SerialCheckTool {
    name: &'static str,
    access: ToolAccess,
    mode: ToolExecutionMode,
    prefix: &'static str,
    probe: Arc<SharedBatchProbe>,
}

#[async_trait]
impl Tool for SerialCheckTool {
    fn name(&self) -> &str { self.name }
    fn access(&self) -> ToolAccess { self.access }
    fn execution_mode(&self) -> ToolExecutionMode { self.mode }
    fn catalog_meta(&self) -> ToolCatalogMeta { test_meta(self.name) }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name.into(),
            description: "Serial barrier verification tool".into(),
            input_schema: json!({
                "type": "object",
                "properties": { "label": { "type": "string" }, "delay_ms": { "type": "integer" } },
                "required": ["label"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _: &ToolCallContext) -> ToolResult {
        let label = args.get("label").and_then(Value::as_str).unwrap_or("?");
        let delay_ms = args.get("delay_ms").and_then(Value::as_u64).unwrap_or(10);
        assert_eq!(self.probe.parallel_in_flight.load(Ordering::SeqCst), 0, "{label} overlapped parallel read");
        assert_eq!(self.probe.exclusive_in_flight.fetch_add(1, Ordering::SeqCst), 0, "{label} overlapped exclusive tool");
        self.probe.timeline.lock().unwrap().push(format!("start:{label}"));
        tokio::time::sleep(Duration::from_millis(delay_ms)).await;
        self.probe.timeline.lock().unwrap().push(format!("end:{label}"));
        self.probe.exclusive_in_flight.fetch_sub(1, Ordering::SeqCst);
        ToolResult::ok(format!("{}:{label}", self.prefix))
    }
}

struct SemaphoreCapReadTool {
    in_flight: Arc<AtomicUsize>,
    peak: Arc<AtomicUsize>,
}

#[async_trait]
impl Tool for SemaphoreCapReadTool {
    fn name(&self) -> &str { "test_sem_read" }
    fn access(&self) -> ToolAccess { ToolAccess::Read }
    fn catalog_meta(&self) -> ToolCatalogMeta { test_meta("test_sem_read") }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: "test_sem_read".into(),
            description: "Read tool measuring Semaphore(6) concurrency".into(),
            input_schema: json!({ "type": "object", "properties": { "idx": { "type": "integer" } }, "required": ["idx"] }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _: &ToolCallContext) -> ToolResult {
        let idx = args.get("idx").and_then(Value::as_u64).unwrap_or(0);
        let cur = self.in_flight.fetch_add(1, Ordering::SeqCst) + 1;
        self.peak.fetch_max(cur, Ordering::SeqCst);
        tokio::time::sleep(Duration::from_millis(60)).await;
        self.in_flight.fetch_sub(1, Ordering::SeqCst);
        ToolResult::ok(format!("sem-ok:{idx}"))
    }
}

async fn read_full_http_body(stream: &mut tokio::net::TcpStream) -> Vec<u8> {
    let (mut buf, mut tmp, mut header_end, mut content_len) = (Vec::new(), [0u8; 4096], None, 0usize);
    let deadline = Instant::now() + Duration::from_secs(3);
    while Instant::now() < deadline {
        match tokio::time::timeout(Duration::from_millis(200), stream.read(&mut tmp)).await {
            Ok(Ok(0)) => break,
            Ok(Ok(n)) => {
                buf.extend_from_slice(&tmp[..n]);
                if header_end.is_none() {
                    if let Some(pos) = buf.windows(4).position(|w| w == b"\r\n\r\n") {
                        header_end = Some(pos + 4);
                        for line in String::from_utf8_lossy(&buf[..pos]).lines() {
                            if let Some((k, v)) = line.split_once(':') {
                                if k.trim().eq_ignore_ascii_case("content-length") {
                                    content_len = v.trim().parse().unwrap_or(0);
                                }
                            }
                        }
                    }
                }
                if let Some(he) = header_end {
                    if buf.len() >= he + content_len {
                        return buf[he..he + content_len].to_vec();
                    }
                }
            }
            _ => break,
        }
    }
    header_end.map(|he| buf[he..].to_vec()).unwrap_or_default()
}

fn sse_tool_calls_batch(calls: &[(&str, &str, Value)]) -> String {
    let items: Vec<Value> = calls
        .iter()
        .enumerate()
        .map(|(i, (id, name, args))| json!({ "index": i, "id": id, "type": "function", "function": { "name": name, "arguments": args.to_string() } }))
        .collect();
    let d = json!({ "choices": [{ "delta": { "tool_calls": items }, "finish_reason": null }] });
    let e = json!({ "choices": [{ "delta": {}, "finish_reason": "tool_calls" }], "usage": { "prompt_tokens": 20, "completion_tokens": 10 } });
    format!("data: {d}\n\ndata: {e}\n\ndata: [DONE]\n\n")
}

fn sse_final_text(text: &str) -> String {
    let d = json!({ "choices": [{ "delta": { "content": text }, "finish_reason": null }] });
    let e = json!({ "choices": [{ "delta": {}, "finish_reason": "stop" }], "usage": { "prompt_tokens": 20, "completion_tokens": 10 } });
    format!("data: {d}\n\ndata: {e}\n\ndata: [DONE]\n\n")
}

async fn spawn_scripted_sse_llm(responses: Vec<String>) -> (String, Arc<Mutex<Vec<Value>>>) {
    let (step, recorded, responses) = (Arc::new(AtomicUsize::new(0)), Arc::new(Mutex::new(Vec::new())), Arc::new(responses));
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let rec_c = Arc::clone(&recorded);
    tokio::spawn(async move {
        while let Ok((mut stream, _)) = listener.accept().await {
            let (step, rec, resps) = (Arc::clone(&step), Arc::clone(&rec_c), Arc::clone(&responses));
            tokio::spawn(async move {
                let raw = read_full_http_body(&mut stream).await;
                if let Ok(v) = serde_json::from_slice::<Value>(&raw) {
                    rec.lock().unwrap().push(v);
                }
                let body = resps.get(step.fetch_add(1, Ordering::SeqCst)).cloned().unwrap_or_else(|| sse_final_text("done"));
                let head = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n";
                let _ = stream.write_all(head.as_bytes()).await;
                let _ = stream.write_all(body.as_bytes()).await;
                let _ = stream.flush().await;
            });
        }
    });
    (format!("http://{addr}/v1"), recorded)
}

fn seed_provider_and_model(kernel: &AgentKernel, base_url: &str) {
    kernel.db().upsert_provider(&Provider {
        id: "p-exec-mode".into(),
        name: "Mock OpenAI".into(),
        provider_type: ProviderType::OpenAI,
        base_url: base_url.into(),
        api_key: "sk-mock".into(),
        path: String::new(),
        enabled: true,
        kind: Default::default(),
        thinking_passback: true,
        protocol_config: String::new(),
    }).unwrap();
    let model: ModelInfo = serde_json::from_value(json!({
        "id": "m-exec-mode", "wireId": "mock-exec-mode", "name": "Mock", "providerId": "p-exec-mode", "type": "CHAT"
    })).unwrap();
    kernel.db().upsert_model(&model).unwrap();
}

async fn wait_idle(kernel: &AgentKernel, sid: &str) {
    let start = Instant::now();
    while start.elapsed() < Duration::from_secs(10) {
        if !kernel.is_session_running(sid).await { return; }
        tokio::time::sleep(Duration::from_millis(20)).await;
    }
    panic!("session {sid} did not become idle within 10s");
}

#[tokio::test]
async fn mixed_batch_runs_pure_reads_concurrently_and_splits_on_exclusive_barriers_preserving_order() {
    let probe = Arc::new(SharedBatchProbe {
        parallel_in_flight: AtomicUsize::new(0),
        parallel_peak: AtomicUsize::new(0),
        exclusive_in_flight: AtomicUsize::new(0),
        timeline: Mutex::new(Vec::new()),
        barrier_pair_1: Arc::new(Barrier::new(2)),
        barrier_pair_2: Arc::new(Barrier::new(2)),
    });
    let (sem_in_flight, sem_peak) = (Arc::new(AtomicUsize::new(0)), Arc::new(AtomicUsize::new(0)));

    let batch1 = sse_tool_calls_batch(&[
        ("c0", "test_par_read_a", json!({ "label": "p1a", "phase": 1 })),
        ("c1", "test_par_read_b", json!({ "label": "p1b", "phase": 1 })),
        ("c2", "test_excl_read", json!({ "label": "e1_slow", "delay_ms": 80 })),
        ("c3", "test_excl_read", json!({ "label": "e2_fast", "delay_ms": 5 })),
        ("c4", "test_par_read_a", json!({ "label": "p2a", "phase": 2 })),
        ("c5", "test_par_read_b", json!({ "label": "p2b", "phase": 2 })),
    ]);
    let batch2 = sse_tool_calls_batch(&[
        ("w0", "test_write_claims_parallel", json!({ "label": "w1_slow", "delay_ms": 70 })),
        ("w1", "test_write_claims_parallel", json!({ "label": "w2_fast", "delay_ms": 5 })),
    ]);
    let batch3 = sse_tool_calls_batch(&[
        ("s0", "test_sem_read", json!({ "idx": 0 })), ("s1", "test_sem_read", json!({ "idx": 1 })),
        ("s2", "test_sem_read", json!({ "idx": 2 })), ("s3", "test_sem_read", json!({ "idx": 3 })),
        ("s4", "test_sem_read", json!({ "idx": 4 })), ("s5", "test_sem_read", json!({ "idx": 5 })),
        ("s6", "test_sem_read", json!({ "idx": 6 })), ("s7", "test_sem_read", json!({ "idx": 7 })),
    ]);

    let (base_url, recorded_reqs) = spawn_scripted_sse_llm(vec![
        batch1, sse_final_text("turn1-ok"),
        batch2, sse_final_text("turn2-ok"),
        batch3, sse_final_text("turn3-ok"),
    ]).await;

    let dir = std::env::temp_dir().join(format!("mio-exec-mode-batch-{}", Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let mut platform = PlatformAdapters::minimal(std::env::consts::OS);
    platform.extra_tools = vec![
        Arc::new(BarrierParallelReadTool { name: "test_par_read_a", probe: Arc::clone(&probe) }),
        Arc::new(BarrierParallelReadTool { name: "test_par_read_b", probe: Arc::clone(&probe) }),
        Arc::new(SerialCheckTool {
            name: "test_excl_read", access: ToolAccess::Read, mode: ToolExecutionMode::Exclusive,
            prefix: "excl-ok", probe: Arc::clone(&probe),
        }),
        Arc::new(SerialCheckTool {
            name: "test_write_claims_parallel", access: ToolAccess::Write, mode: ToolExecutionMode::Parallel,
            prefix: "write-ok", probe: Arc::clone(&probe),
        }),
        Arc::new(SemaphoreCapReadTool { in_flight: Arc::clone(&sem_in_flight), peak: Arc::clone(&sem_peak) }),
    ];
    let kernel = AgentKernel::with_adapters(MioDb::open_in_memory().unwrap(), dir.clone(), platform);
    seed_provider_and_model(&kernel, &base_url);
    let new_chat: NewChatDto = serde_json::from_value(json!({
        "modelId": "m-exec-mode", "workspace": { "localTools": ["test_exec_mode"] }
    })).unwrap();

    // Turn 1: mixed parallel + exclusive read batch in default GUARDED mode (zero approvals)
    let (sid, _) = kernel
        .send_chat(None, &new_chat, vec![ChatMessagePart::Text { content: "run mixed".into() }], message_source::USER)
        .await
        .unwrap();
    wait_idle(&kernel, &sid).await;

    assert!(probe.parallel_peak.load(Ordering::SeqCst) >= 2, "pure reads must run concurrently");
    let tl = probe.timeline.lock().unwrap().clone();
    let idx = |ev: &str| tl.iter().position(|e| e == ev).unwrap_or_else(|| panic!("missing '{ev}' in {tl:?}"));
    assert!(idx("end:p1a") < idx("start:e1_slow") && idx("end:p1b") < idx("start:e1_slow"));
    assert!(idx("end:e1_slow") < idx("start:e2_fast"), "slow Exclusive read must finish before fast one: {tl:?}");
    assert!(idx("end:e2_fast") < idx("start:p2a") && idx("end:e2_fast") < idx("start:p2b"));

    {
        let reqs = recorded_reqs.lock().unwrap();
        let tool_results: Vec<&str> = reqs[1]["messages"]
            .as_array()
            .unwrap()
            .iter()
            .filter(|m| m["role"] == "tool")
            .filter_map(|m| m["content"].as_str())
            .collect();
        assert_eq!(tool_results, vec!["par-ok:p1a", "par-ok:p1b", "excl-ok:e1_slow", "excl-ok:e2_fast", "par-ok:p2a", "par-ok:p2b"]);
    }

    // Turn 2: Counterexample — Write tool declaring Parallel still runs serially
    kernel.interactions().set_permission_direct(&sid, SessionPermission::Full);
    kernel.send_chat(Some(sid.clone()), &new_chat, vec![ChatMessagePart::Text { content: "write par".into() }], message_source::USER).await.unwrap();
    wait_idle(&kernel, &sid).await;
    let tl2 = probe.timeline.lock().unwrap().clone();
    assert!(tl2.iter().position(|e| e == "end:w1_slow").unwrap() < tl2.iter().position(|e| e == "start:w2_fast").unwrap());

    // Turn 3: 8 consecutive pure Read+Auto tools bounded by Semaphore(6)
    kernel.send_chat(Some(sid.clone()), &new_chat, vec![ChatMessagePart::Text { content: "sem 8".into() }], message_source::USER).await.unwrap();
    wait_idle(&kernel, &sid).await;
    let peak = sem_peak.load(Ordering::SeqCst);
    assert!((2..=6).contains(&peak), "expected Semaphore(6) concurrency 2..=6, got {peak}");

    let _ = std::fs::remove_dir_all(&dir);
}

// ── Test 4: Permission preservation in PLAN and GUARDED modes ────────────────

#[tokio::test]
async fn context_manage_executes_without_approval_in_plan_and_guarded_modes_while_write_is_blocked() {
    let dir = std::env::temp_dir().join(format!("mio-exec-mode-perm-{}", Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let kernel = AgentKernel::with_data_dir(MioDb::open_in_memory().unwrap(), dir.clone());
    let ctx_tool = kernel.tools().get("context_manage").expect("context_manage");
    let export_tool = kernel.tools().get("context_export_file").expect("context_export_file");

    assert_eq!(ctx_tool.access(), ToolAccess::Read);
    assert_eq!(ctx_tool.execution_mode(), ToolExecutionMode::Exclusive);

    for (sid, mode) in [("s-plan-perm", SessionPermission::Plan), ("s-guarded-perm", SessionPermission::Guarded)] {
        kernel.interactions().set_permission_direct(sid, mode);
        assert!(!kernel.interactions().would_wait_for_approval(sid, ctx_tool.access(), None));
        let approval = tokio::time::timeout(
            Duration::from_millis(200),
            kernel.interactions().check_and_approve(
                sid, ctx_tool.name(), ctx_tool.access(), "context_manage".into(), None, tokio_util::sync::CancellationToken::new(),
            ),
        )
        .await
        .expect("context_manage must not block awaiting approval");
        assert!(approval.is_ok(), "context_manage must pass in {mode:?}: {approval:?}");
        assert!(kernel.interactions().snapshot_interactions(sid).0.is_empty());
    }

    let plan_write = kernel
        .interactions()
        .check_and_approve(
            "s-plan-perm", export_tool.name(), export_tool.access(), "export".into(), None, tokio_util::sync::CancellationToken::new(),
        )
        .await;
    assert!(plan_write.is_err(), "context_export_file (Write) must still be rejected in PLAN mode");

    let _ = std::fs::remove_dir_all(&dir);
}
