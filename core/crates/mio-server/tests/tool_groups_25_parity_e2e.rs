//! 25 组本地工具全量对齐端到端测试（第一批 + 第二批）：
//! 1. `/api/v1/tools/catalog` 完整覆盖 JVM 25 个标准分组（零旧粗组名 `web`/`creation`/`terminal`/`core`/`other`）；
//! 2. `search_tools` 动态按需揭示 + `todo_write`/`todo_read` + `present` 交付卡落盘；
//! 3. `skill_list`/`skill(allowed-tools)`、`schedule_*` CRUD、`session_search`、`generate_video`/`get_video_task`、`agent_list`；
//! 4. `context_manage` 6 大操作无损投影 + `context_export_file` 零重吐导出；
//! 5. 超长输出（>16,000 字符）自动外置落盘 + 自动揭示 `read_tool_output` 分段回查；
//! 6. `job_list`/`job_output`/`job_cancel` 跨引擎后台作业管理；
//! 7. `goal_set` 自动续跑下一轮（`source="goal"`）+ `goal_complete` 收尾闭环。

use async_trait::async_trait;
use axum::body::Body;
use axum::http::{Method, Request, StatusCode};
use axum::routing::post;
use axum::{Json, Router};
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use mio_tools::{tool_groups, BrowserBackend, BrowserTabInfo, ToolCallContext};
use serde_json::{json, Map, Value};
use std::collections::{BTreeMap, BTreeSet};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use tokio::net::TcpListener;
use tokio_util::sync::CancellationToken;
use tower::ServiceExt;

struct StubBrowser;

#[async_trait]
impl BrowserBackend for StubBrowser {
    fn is_available(&self) -> bool {
        true
    }
    fn backend_name(&self) -> &str {
        "stub-cdp"
    }
    async fn open(&self, url: &str) -> Result<BrowserTabInfo, String> {
        Ok(BrowserTabInfo {
            tab_id: "t1".into(),
            title: "Stub".into(),
            url: url.into(),
            active: true,
        })
    }
    async fn navigate(&self, _tab: Option<&str>, url: &str) -> Result<BrowserTabInfo, String> {
        self.open(url).await
    }
    async fn snapshot(&self, _tab: Option<&str>) -> Result<String, String> {
        Ok("stub snapshot".into())
    }
    async fn click(&self, _tab: Option<&str>, _sel: &str) -> Result<String, String> {
        Ok("clicked".into())
    }
    async fn type_text(&self, _tab: Option<&str>, _s: &str, _t: &str) -> Result<String, String> {
        Ok("typed".into())
    }
    async fn scroll(&self, _tab: Option<&str>, _dy: i32) -> Result<String, String> {
        Ok("scrolled".into())
    }
    async fn eval_js(&self, _tab: Option<&str>, _js: &str) -> Result<String, String> {
        Ok("1. Stub Result — https://example.com".into())
    }
    async fn screenshot(&self, _tab: Option<&str>) -> Result<Vec<u8>, String> {
        Ok(vec![0x89, b'P', b'N', b'G'])
    }
    async fn list_tabs(&self) -> Result<Vec<BrowserTabInfo>, String> {
        Ok(vec![])
    }
    async fn back(&self, _tab: Option<&str>) -> Result<String, String> {
        Ok("back".into())
    }
    async fn close(&self, _tab: Option<&str>) -> Result<String, String> {
        Ok("closed".into())
    }
    async fn wait(&self, _ms: u64) -> Result<String, String> {
        Ok("waited".into())
    }
}

async fn api_json(app: &Router, method: Method, uri: &str, body: Option<Value>) -> (StatusCode, Value) {
    let req_body = body.map(|v| Body::from(v.to_string())).unwrap_or_else(Body::empty);
    let req = Request::builder()
        .method(method)
        .uri(uri)
        .header("authorization", "Bearer tok")
        .header("content-type", "application/json")
        .body(req_body)
        .unwrap();
    let resp = app.clone().oneshot(req).await.unwrap();
    let status = resp.status();
    let bytes = axum::body::to_bytes(resp.into_body(), 4 * 1024 * 1024).await.unwrap();
    let parsed = serde_json::from_slice(&bytes).unwrap_or(Value::Null);
    (status, parsed)
}

async fn wait_session_idle(app: &Router, session_id: &str) -> Value {
    for _ in 0..80 {
        let (st, snap) = api_json(app, Method::GET, &format!("/api/v1/sessions/{session_id}/snapshot"), None).await;
        assert_eq!(st, StatusCode::OK);
        if !snap["running"].as_bool().unwrap_or(false) {
            return snap;
        }
        tokio::time::sleep(std::time::Duration::from_millis(30)).await;
    }
    panic!("session {session_id} remained running after timeout");
}

fn sse_tool_call(call_id: &str, name: &str, args_json: &str) -> String {
    let delta = json!({
        "choices": [{
            "delta": {
                "tool_calls": [{
                    "index": 0,
                    "id": call_id,
                    "type": "function",
                    "function": { "name": name, "arguments": args_json }
                }]
            },
            "finish_reason": null
        }]
    });
    let done = json!({
        "choices": [{"delta": {}, "finish_reason": "tool_calls"}],
        "usage": {"prompt_tokens": 12, "completion_tokens": 6}
    });
    format!("data: {delta}\n\ndata: {done}\n\ndata: [DONE]\n\n")
}

fn sse_text(content: &str) -> String {
    let d = json!({"choices": [{"delta": {"content": content}, "finish_reason": null}]});
    let e = json!({"choices": [{"delta": {}, "finish_reason": "stop"}], "usage": {"prompt_tokens": 10, "completion_tokens": 5}});
    format!("data: {d}\n\ndata: {e}\n\ndata: [DONE]\n\n")
}

async fn spawn_scripted_llm(script: Vec<String>) -> (String, Arc<Mutex<Vec<Value>>>) {
    let captured = Arc::new(Mutex::new(Vec::<Value>::new()));
    let cap_c = captured.clone();
    let idx = Arc::new(AtomicUsize::new(0));
    let script = Arc::new(script);
    let app = Router::new().route(
        "/v1/chat/completions",
        post(move |Json(body): Json<Value>| {
            let cap = cap_c.clone();
            let idx = idx.clone();
            let script = script.clone();
            async move {
                cap.lock().unwrap().push(body);
                let i = idx.fetch_add(1, Ordering::SeqCst);
                let sse = script
                    .get(i)
                    .cloned()
                    .unwrap_or_else(|| sse_text("默认收尾"));
                axum::response::Response::builder()
                    .status(200)
                    .header("content-type", "text/event-stream")
                    .body(Body::from(sse))
                    .unwrap()
            }
        }),
    );
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    (format!("http://{addr}/v1"), captured)
}

#[tokio::test]
async fn all_25_standard_groups_catalog_and_tools_parity() {
    let data_dir = std::env::temp_dir().join(format!("mio_25g_{}", uuid::Uuid::new_v4()));
    let mut adapters = mio_platform_desktop::desktop_adapters();
    // 始终在单测中注入 StubBrowser，避免离线/代理测试触发真实外网请求
    adapters.browser = Some(Arc::new(StubBrowser));
    let kernel = AgentKernel::with_adapters(MioDb::open_in_memory().unwrap(), data_dir.clone(), adapters);
    let state = Arc::new(AppState {
        node_id: "node-25".into(),
        node_name: "Parity25".into(),
        auth: ServerAuth::new("tok"),
        kernel: kernel.clone(),
        event_bus: ServerEventBus::new(),
    });
    let app = build_router(state);

    let (st, catalog) = api_json(&app, Method::GET, "/api/v1/tools/catalog", None).await;
    assert_eq!(st, StatusCode::OK);
    let items = catalog.as_array().expect("catalog array");

    let mut by_group: BTreeMap<String, BTreeSet<String>> = BTreeMap::new();
    for item in items {
        let g = item["group"].as_str().unwrap().to_string();
        let n = item["name"].as_str().unwrap().to_string();
        by_group.entry(g).or_default().insert(n);
    }

    // 严禁出现历史废弃粗组名与 Rust 早期自造/歪名工具
    for banned in ["web", "creation", "terminal", "core", "other"] {
        assert!(!by_group.contains_key(banned), "unexpected legacy group: {banned}");
    }
    let all_names: BTreeSet<String> = items
        .iter()
        .filter_map(|i| i["name"].as_str().map(ToOwned::to_owned))
        .collect();
    for removed in [
        "read_image",
        "web_grab",
        "url_content",
        "ask_user_question",
        "present",
        "search_tools",
        "read_tool_output",
        "search_knowledge",
        "get_image_task",
        "get_video_task",
        "moegirl_search",
        "hanime_search",
        "vercel_deepseek_search",
        "device_adb_shell",
        "memory_list",
        "memory_replace",
        "memory_append",
        "appconfig_list",
        "appconfig_get",
        "appconfig_upsert",
        "appconfig_patch_config",
        "appconfig_delete",
        "browser_navigate",
        "browser_snapshot",
        "browser_click",
        "browser_type",
        "browser_scroll",
        "browser_back",
        "browser_close",
    ] {
        assert!(!all_names.contains(removed), "legacy/divergent tool still present: {removed}");
    }

    // 初始未配置联网搜索服务时，web_search 为动态空组（0 个工具），严禁暴露硬编码 web_search
    assert!(
        !by_group.contains_key(tool_groups::WEB_SEARCH),
        "web_search must be empty until a web search service is configured"
    );
    assert!(
        !all_names.contains("web_search"),
        "hardcoded static web_search must not exist"
    );

    // 动态添加一条配置完备的搜索服务 -> 立刻注入 web_search 分组，齐聚全部 20 组
    let (st, _) = api_json(
        &app,
        Method::PUT,
        "/api/v1/web-search/services",
        Some(json!({
            "service": {
                "id": "ws-parity-1",
                "displayName": "智谱搜索",
                "toolName": "zhipu_parity_search",
                "enabled": true,
                "connection": { "engine": "ZHIPU", "apiKey": "sk-parity", "zhipuEngine": "search_pro" }
            },
            "creating": true
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, catalog2) = api_json(&app, Method::GET, "/api/v1/tools/catalog", None).await;
    assert_eq!(st, StatusCode::OK);
    let mut by_group: BTreeMap<String, BTreeSet<String>> = BTreeMap::new();
    for item in catalog2.as_array().expect("catalog array") {
        let g = item["group"].as_str().unwrap().to_string();
        let n = item["name"].as_str().unwrap().to_string();
        by_group.entry(g).or_default().insert(n);
    }

    // 20 组（Windows 上 device 与 browser 全部到齐；非 Windows 校验全部 19 组）
    let mut expected_groups = vec![
        tool_groups::WEB_SEARCH,
        tool_groups::GOOGLE,
        tool_groups::WEB_FETCH,
        tool_groups::KNOWLEDGE,
        tool_groups::WORKSPACE,
        tool_groups::MEDIA,
        tool_groups::MEMORY,
        tool_groups::SKILL,
        tool_groups::AGENT,
        tool_groups::SESSION,
        tool_groups::CONTEXT,
        tool_groups::JOB,
        tool_groups::INTERACTION,
        tool_groups::GOAL,
        tool_groups::TODO,
        tool_groups::SCHEDULE,
        tool_groups::TOOL_SEARCH,
        tool_groups::BROWSER,
        tool_groups::CONFIG,
    ];
    if cfg!(target_os = "windows") {
        expected_groups.push(tool_groups::DEVICE);
    }
    for g in &expected_groups {
        assert!(by_group.contains_key(*g), "missing standard group: {g}");
    }
    assert!(by_group[tool_groups::WEB_SEARCH].contains("zhipu_parity_search"));

    // 停用搜索服务后，动态工具立即从目录消失
    let (st, _) = api_json(
        &app,
        Method::PATCH,
        "/api/v1/web-search/services/ws-parity-1/enabled",
        Some(json!({ "enabled": false })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let (st, catalog3) = api_json(&app, Method::GET, "/api/v1/tools/catalog", None).await;
    assert_eq!(st, StatusCode::OK);
    assert!(
        !catalog3
            .as_array()
            .unwrap()
            .iter()
            .any(|item| item["name"] == "zhipu_parity_search"),
        "disabled web search service must disappear from catalog immediately"
    );

    // 抽核关键工具落组 1:1 匹配 20 组 76 静态工具标准契约
    assert!(by_group[tool_groups::SESSION].contains("session_search"));
    assert!(by_group[tool_groups::SESSION].contains("session_read_output"));
    assert!(by_group[tool_groups::CONTEXT].contains("context_manage"));
    assert!(by_group[tool_groups::CONTEXT].contains("context_export_file"));
    assert_eq!(by_group[tool_groups::JOB].len(), 4);
    assert!(by_group[tool_groups::JOB].contains("job_list"));
    assert!(by_group[tool_groups::JOB].contains("job_output"));
    assert!(by_group[tool_groups::JOB].contains("job_input"));
    assert!(by_group[tool_groups::JOB].contains("job_cancel"));
    assert!(by_group[tool_groups::GOAL].contains("goal_set"));
    assert!(by_group[tool_groups::GOAL].contains("goal_complete"));
    assert!(by_group[tool_groups::INTERACTION].contains("ask_user"));
    assert!(by_group[tool_groups::INTERACTION].contains("present_file"));
    assert!(by_group[tool_groups::WEB_FETCH].contains("web_fetch"));
    assert_eq!(by_group[tool_groups::WORKSPACE].len(), 10);
    assert_eq!(by_group[tool_groups::MEDIA].len(), 3);
    assert!(by_group[tool_groups::MEDIA].contains("media_generate_image"));
    assert!(by_group[tool_groups::MEDIA].contains("media_generate_image_advanced"));
    assert!(by_group[tool_groups::MEDIA].contains("media_generate_video"));
    assert_eq!(by_group[tool_groups::MEMORY].len(), 4);
    assert!(by_group[tool_groups::MEMORY].contains("memory_edit"));
    assert_eq!(by_group[tool_groups::CONFIG].len(), 5);
    assert!(by_group[tool_groups::CONFIG].contains("config_schema"));
    assert!(by_group[tool_groups::CONFIG].contains("config_patch"));
    assert_eq!(by_group[tool_groups::BROWSER].len(), 12);
    for b in [
        "browser_session", "browser_tabs", "browser_open", "browser_handoff",
        "browser_observe", "browser_read", "browser_screenshot", "browser_wait",
        "browser_act", "browser_touch", "browser_eval", "browser_cookies",
    ] {
        assert!(by_group[tool_groups::BROWSER].contains(b), "missing browser tool {b}");
    }
    assert!(by_group[tool_groups::TODO].contains("todo_write"));
    assert!(by_group[tool_groups::TODO].contains("todo_read"));
    assert!(by_group[tool_groups::GOOGLE].contains("google_search"));

    // 校验 Batch 1/2 工具直接执行闭环（skill、schedule、video、context、job、agent）
    let ws_dir = data_dir.join("ws");
    std::fs::create_dir_all(&ws_dir).unwrap();
    let skill_dir = data_dir.join("skills").join("demo-skill");
    std::fs::create_dir_all(&skill_dir).unwrap();
    std::fs::write(
        skill_dir.join("SKILL.md"),
        "---\nname: demo-skill\ndescription: 示例技能\nallowed-tools: [read_file]\n---\n\n这是技能正文。\n",
    )
    .unwrap();

    let session = kernel.create_session(&mio_model::NewChatDto::default()).await.unwrap();
    kernel
        .db()
        .append_user(
            &session.id,
            "m-u1",
            &[mio_model::ChatMessagePart::Text { content: "第一条历史消息 alpha".into() }],
            "user",
        )
        .unwrap();
    kernel
        .db()
        .append_user(
            &session.id,
            "m-u2",
            &[mio_model::ChatMessagePart::Text { content: "第二条历史消息 beta".into() }],
            "user",
        )
        .unwrap();

    let ctx = ToolCallContext {
        session_id: session.id.clone(),
        call_id: "c-1".into(),
        workspace_root: ws_dir.clone(),
        cancel: CancellationToken::new(),
        ..ToolCallContext::default()
    };

    // skill_list & skill
    let sl = kernel.tools().get("skill_list").unwrap().invoke(&Map::new(), &ctx).await;
    assert!(!sl.is_error && sl.text.contains("demo-skill"), "{}", sl.text);
    let mut args = Map::new();
    args.insert("name".into(), json!("demo-skill"));
    let sk = kernel.tools().get("skill_read").unwrap().invoke(&args, &ctx).await;
    assert!(!sk.is_error && sk.text.contains("这是技能正文"), "{}", sk.text);

    // schedule CRUD
    let mut sc_args = Map::new();
    sc_args.insert("name".into(), json!("提醒任务"));
    sc_args.insert("prompt".into(), json!("汇报进度"));
    sc_args.insert("after_seconds".into(), json!(120));
    let sc = kernel.tools().get("schedule_create").unwrap().invoke(&sc_args, &ctx).await;
    assert!(!sc.is_error && sc.text.contains("已创建定时唤醒"), "{}", sc.text);
    let slist = kernel.tools().get("schedule_list").unwrap().invoke(&Map::new(), &ctx).await;
    assert!(!slist.is_error && slist.text.contains("汇报进度"), "{}", slist.text);

    // session_search
    let mut ss_args = Map::new();
    ss_args.insert("query".into(), json!("alpha"));
    ss_args.insert("scope".into(), json!("messages"));
    let ss = kernel.tools().get("session_search").unwrap().invoke(&ss_args, &ctx).await;
    assert!(!ss.is_error && ss.text.contains("第一条历史消息 alpha"), "{}", ss.text);

    // video_generation + job_list / job_output / job_cancel（先落库合法视频配置 vp-1）
    kernel
        .creation_profiles()
        .save_video_profile(mio_model::VideoAccessDto {
            profile: json!({
                "id": "vp-1",
                "name": "测试视频配置",
                "baseUrl": "http://127.0.0.1:9",
                "wireId": "sora-2"
            }),
            api_key: "sk-video-test".into(),
        })
        .unwrap();
    let mut v_args = Map::new();
    v_args.insert("prompt".into(), json!("赛博霓虹城市夜景"));
    v_args.insert("profile_id".into(), json!("vp-1"));
    let vr = kernel.tools().get("media_generate_video").unwrap().invoke(&v_args, &ctx).await;
    assert!(!vr.is_error && vr.text.contains("已提交后台视频生成任务"), "{}", vr.text);
    let jl = kernel.tools().get("job_list").unwrap().invoke(&Map::new(), &ctx).await;
    assert!(!jl.is_error && jl.text.contains("赛博霓虹城市夜景"), "{}", jl.text);
    let vid = kernel.creation_profiles().list_video_tasks()[0].id.clone();
    let mut jo_args = Map::new();
    jo_args.insert("job_id".into(), json!(vid));
    let jo = kernel.tools().get("job_output").unwrap().invoke(&jo_args, &ctx).await;
    assert!(!jo.is_error && jo.text.contains("赛博霓虹城市夜景"), "{}", jo.text);
    let jc = kernel.tools().get("job_cancel").unwrap().invoke(&jo_args, &ctx).await;
    assert!(!jc.is_error, "{}", jc.text);

    // context_manage（list/hide/pin/collapse/read_message/restore）+ context_export_file
    let mut cm_args = Map::new();
    cm_args.insert("action".into(), json!("list"));
    let cm_list = kernel.tools().get("context_manage").unwrap().invoke(&cm_args, &ctx).await;
    assert!(!cm_list.is_error && cm_list.text.contains("m-u1") && cm_list.text.contains("m-u2"));

    cm_args.insert("action".into(), json!("hide"));
    cm_args.insert("message_ids".into(), json!(["m-u1"]));
    assert!(!kernel.tools().get("context_manage").unwrap().invoke(&cm_args, &ctx).await.is_error);
    let raw_tl = kernel.db().get_timeline(&session.id).unwrap();
    let projected = kernel.context_views().project(&session.id, &raw_tl.messages);
    assert_eq!(raw_tl.messages.len(), 2, "mio.db must remain lossless");
    assert_eq!(projected.len(), 1);
    assert_eq!(projected[0].id, "m-u2");

    cm_args.insert("action".into(), json!("restore"));
    assert!(!kernel.tools().get("context_manage").unwrap().invoke(&cm_args, &ctx).await.is_error);
    assert_eq!(kernel.context_views().project(&session.id, &raw_tl.messages).len(), 2);

    let mut exp_args = Map::new();
    exp_args.insert("message_id".into(), json!("m-u2"));
    exp_args.insert("target_path".into(), json!("exported/beta.txt"));
    let exp = kernel.tools().get("context_export_file").unwrap().invoke(&exp_args, &ctx).await;
    assert!(!exp.is_error, "{}", exp.text);
    assert_eq!(std::fs::read_to_string(ws_dir.join("exported/beta.txt")).unwrap(), "第二条历史消息 beta");

    // agent_list & google_search（走 StubBrowser）
    let al = kernel.tools().get("agent_list").unwrap().invoke(&Map::new(), &ctx).await;
    assert!(!al.is_error, "{}", al.text);
    let mut g_args = Map::new();
    g_args.insert("query".into(), json!("Rust async"));
    let gr = kernel.tools().get("google_search").unwrap().invoke(&g_args, &ctx).await;
    assert!(!gr.is_error && gr.text.contains("Stub Result"), "{}", gr.text);

    let _ = std::fs::remove_dir_all(&data_dir);
}

#[tokio::test]
async fn search_tools_reveal_spill_present_and_goal_auto_continuation_e2e() {
    // 编排 7 次模型调用验证完整运行时闭环：
    // Call 1 (Turn 1 Step 0): 仅见 tool_search + read_file → 调 tool_search 揭示 todo_write/todo_read/present_file/goal_set/goal_complete
    // Call 2 (Turn 1 Step 1): 已见 present_file/goal_set → 调 read_file 读取 >25KB 真实文件触发 >16k 自动落盘并自动揭示 session_read_output
    // Call 3 (Turn 1 Step 2): 已见 read_tool_output → 调 present 产出 Deliverable 卡片
    // Call 4 (Turn 1 Step 3): 调 goal_set(max_turns=3)
    // Call 5 (Turn 1 Step 4): 结束 Turn 1 → SessionActor 自动起 Turn 2 (source=goal)
    // Call 6 (Turn 2 Step 0): 收到 goal 续跑提示 → 调 goal_complete 收尾
    // Call 7 (Turn 2 Step 1): 输出最终文本，不再起 Turn 3
    let script = vec![
        sse_tool_call("c1", "tool_search", r#"{"query":"select:todo_write,todo_read,present_file,goal_set,goal_complete"}"#),
        sse_tool_call("c2", "read_file", r#"{"path":"giant.txt","offset":1,"limit":1000}"#),
        sse_tool_call("c3", "present_file", r#"{"path":"report.md","description":"验收交付报告"}"#),
        sse_tool_call("c4", "goal_set", r#"{"text":"完成双轮目标续跑验证","max_turns":3}"#),
        sse_text("第一轮阶段收尾"),
        sse_tool_call("c5", "goal_complete", r#"{"summary":"目标已闭环"}"#),
        sse_text("全部目标完成"),
    ];
    let (mock_base, captured) = spawn_scripted_llm(script).await;

    let data_dir = std::env::temp_dir().join(format!("mio_loop25_{}", uuid::Uuid::new_v4()));
    let default_ws = data_dir.join("workspaces").join("default");
    std::fs::create_dir_all(&default_ws).unwrap();
    let mut giant = String::from("HEAD_MARKER_ALPHA\n");
    for i in 0..900 {
        giant.push_str(&format!("LINE_{i:04}: payload_chunk_0123456789\n"));
    }
    giant.push_str("TAIL_MARKER_OMEGA");
    std::fs::write(default_ws.join("giant.txt"), giant).unwrap();
    std::fs::write(default_ws.join("report.md"), "# 验收报告\n一切正常\n").unwrap();

    let adapters = mio_platform_desktop::desktop_adapters();
    let kernel = AgentKernel::with_adapters(MioDb::open_in_memory().unwrap(), data_dir.clone(), adapters);
    let state = Arc::new(AppState {
        node_id: "node-loop".into(),
        node_name: "Loop25".into(),
        auth: ServerAuth::new("tok"),
        kernel: kernel.clone(),
        event_bus: ServerEventBus::new(),
    });
    let app = build_router(state);

    // 写 provider + chat model + 会话（仅勾选 search 与 read_file）
    let (st, _) = api_json(
        &app,
        Method::PUT,
        "/api/v1/providers/pm",
        Some(json!({
            "id": "pm",
            "name": "Mock",
            "type": "OpenAI",
            "baseUrl": mock_base,
            "apiKey": "k",
            "path": "/chat/completions",
            "enabled": true
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = api_json(
        &app,
        Method::PUT,
        "/api/v1/models/mm",
        Some(json!({
            "id": "mm",
            "providerId": "pm",
            "wireId": "mock-1",
            "name": "Mock",
            "type": "CHAT"
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, created) = api_json(
        &app,
        Method::POST,
        "/api/v1/sessions/new",
        Some(json!({"modelId":"mm","workspace":{"localTools":["tool_search","read_file"]}})),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let sid = created["id"].as_str().unwrap().to_string();
    // goal_set 为 ToolAccess::Change，测试会话置为 Full 以放行自主续跑
    kernel
        .interactions()
        .set_permission_direct(&sid, mio_model::SessionPermission::Full);

    let (st, send_resp) = api_json(
        &app,
        Method::POST,
        "/api/v1/sessions/send",
        Some(json!({"sessionId":sid,"parts":[{"type":"text","content":"开始验收"}]})),
    )
    .await;
    assert!(st.is_success(), "send failed: {st}");
    assert!(send_resp["accepted"].as_bool().unwrap());

    // 等待两轮（用户首轮 + Goal 自动续跑二轮）全部完成
    let mut final_snap = Value::Null;
    for _ in 0..120 {
        let snap = wait_session_idle(&app, &sid).await;
        if snap["goal"]["status"].as_str() == Some("COMPLETED") {
            final_snap = snap;
            break;
        }
        tokio::time::sleep(std::time::Duration::from_millis(40)).await;
    }
    assert_eq!(final_snap["goal"]["status"], "COMPLETED");

    let reqs = captured.lock().unwrap().clone();
    assert_eq!(reqs.len(), 7, "expected exact 7 LLM calls across 2 turns, got {}", reqs.len());

    // Call 1 仅暴露勾选的 tool_search 与 read_file（无泄露未勾工具）
    let tools_call1: Vec<&str> = reqs[0]["tools"]
        .as_array()
        .unwrap()
        .iter()
        .filter_map(|t| t["function"]["name"].as_str())
        .collect();
    assert_eq!(tools_call1.len(), 2, "call1 tools: {tools_call1:?}");
    assert!(tools_call1.contains(&"tool_search"));
    assert!(tools_call1.contains(&"read_file"));

    // Call 2 已动态揭示 todo_write / present_file / goal_set / goal_complete
    let tools_call2: Vec<&str> = reqs[1]["tools"]
        .as_array()
        .unwrap()
        .iter()
        .filter_map(|t| t["function"]["name"].as_str())
        .collect();
    assert!(tools_call2.contains(&"present_file"));
    assert!(tools_call2.contains(&"goal_set"));
    assert!(!tools_call2.contains(&"session_read_output"));

    // Call 3 因 read_file > 16k 字符自动落盘，已自动揭示 session_read_output，且工具结果含 spill_id
    let tools_call3: Vec<&str> = reqs[2]["tools"]
        .as_array()
        .unwrap()
        .iter()
        .filter_map(|t| t["function"]["name"].as_str())
        .collect();
    assert!(tools_call3.contains(&"session_read_output"), "session_read_output must auto-reveal on spill");

    let spill_msg = reqs[2]["messages"]
        .as_array()
        .unwrap()
        .iter()
        .rev()
        .find(|m| m["role"] == "tool")
        .and_then(|m| m["content"].as_str())
        .unwrap();
    assert!(spill_msg.contains("spill_id=sp_"), "spill notice missing: {spill_msg}");
    let spill_id = spill_msg
        .split("spill_id=")
        .nth(1)
        .unwrap()
        .split(|c: char| !c.is_ascii_alphanumeric() && c != '_')
        .next()
        .unwrap();
    let slice = kernel.tool_spills().read(&sid, spill_id, 0, 120, None).unwrap();
    assert!(slice.content.contains("HEAD_MARKER_ALPHA"), "head slice: {}", slice.content);
    let tail = kernel.tool_spills().read(&sid, spill_id, 0, 120, Some(40)).unwrap();
    assert!(tail.content.contains("TAIL_MARKER_OMEGA"), "tail slice: {}", tail.content);

    // 校验时间线：包含 Deliverable 交付卡 + goal 续跑用户消息
    let tl = kernel.db().get_timeline(&sid).unwrap();
    let has_deliverable = tl.messages.iter().any(|m| {
        m.parts.iter().any(|p| {
            matches!(p, mio_model::ChatMessagePart::Deliverable { path, description } if path.ends_with("report.md") && description == "验收交付报告")
        })
    });
    assert!(has_deliverable, "present tool must persist Deliverable part");
    let has_goal_turn = tl.messages.iter().any(|m| m.source == "goal");
    assert!(has_goal_turn, "SessionActor must auto-continue with source=goal");

    let _ = std::fs::remove_dir_all(&data_dir);
}

#[tokio::test]
async fn subagent_inherits_parent_full_permission_emits_sessions_invalidate_and_avoids_deadlock() {
    // 还原线上真实死锁场景：父会话在 FULL 权限下调 agent_run(require_result=true)，
    // 子代理执行 write_file 写文件 → 必须直接继承 FULL 放行（零卡死），
    // 同时广播 invalidate: sessions 且 GET /api/v1/sessions?parentSessionId=<parent> 可立即查到子会话。
    let script = vec![
        // Call 1 (父会话 Step 0): 调 agent_run(require_result=true)
        sse_tool_call("p1", "agent_run", r#"{"task":"写测试文件","title":"子代理文件测试","require_result":true}"#),
        // Call 2 (子会话 Step 0): 调 write_file（WRITE 级别，若未继承 FULL 会当场死锁）
        sse_tool_call("c1", "write_file", r#"{"path":"_agent_test.txt","content":"inherited full ok"}"#),
        // Call 3 (子会话 Step 1): 子代理收尾汇报
        sse_text("已写入 _agent_test.txt"),
        // Call 4 (父会话 Step 1): 父会话收到子代理报告后收尾
        sse_text("子代理文件写入全部验收通过"),
    ];
    let (mock_base, _captured) = spawn_scripted_llm(script).await;

    let data_dir = std::env::temp_dir().join(format!("mio_subperm_{}", uuid::Uuid::new_v4()));
    let default_ws = data_dir.join("workspaces").join("default");
    std::fs::create_dir_all(&default_ws).unwrap();

    let kernel = AgentKernel::with_data_dir(MioDb::open_in_memory().unwrap(), data_dir.clone());
    let state = Arc::new(AppState {
        node_id: "node-sub".into(),
        node_name: "SubPerm".into(),
        auth: ServerAuth::new("tok"),
        kernel: kernel.clone(),
        event_bus: ServerEventBus::new(),
    });
    let app = build_router(state);

    let (st, _) = api_json(
        &app,
        Method::PUT,
        "/api/v1/providers/ps",
        Some(json!({"id":"ps","name":"Mock","type":"OpenAI","baseUrl":mock_base,"apiKey":"k","path":"/chat/completions","enabled":true})),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = api_json(
        &app,
        Method::PUT,
        "/api/v1/models/ms",
        Some(json!({"id":"ms","providerId":"ps","wireId":"mock-sub","name":"Mock","type":"CHAT"})),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, created) = api_json(
        &app,
        Method::POST,
        "/api/v1/sessions/new",
        Some(json!({"modelId":"ms","workspace":{"localTools":["agent","workspace"]}})),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let parent_id = created["id"].as_str().unwrap().to_string();

    // 父会话切到 FULL 并持久化到 SQLite（模拟真实用户操作）
    let st1 = kernel
        .request_permission_change(&parent_id, mio_model::SessionPermission::Full)
        .await;
    let cid = st1.challenge_id.expect("FULL requires challenge");
    let st2 = kernel.confirm_permission_change(&parent_id, &cid).await;
    assert_eq!(st2.mode, mio_model::SessionPermission::Full);

    let mut ev_rx = kernel.subscribe_events();

    let (st, _) = api_json(
        &app,
        Method::POST,
        "/api/v1/sessions/send",
        Some(json!({"sessionId":parent_id,"parts":[{"type":"text","content":"派子代理写文件"}]})),
    )
    .await;
    assert!(st.is_success());

    // 若发生死锁会在 wait_session_idle 超时报错；继承 FULL 则在 100ms 内完成
    let _ = wait_session_idle(&app, &parent_id).await;

    // 校验文件已由子代理真实写入
    assert_eq!(
        std::fs::read_to_string(default_ws.join("_agent_test.txt")).unwrap(),
        "inherited full ok"
    );

    // 校验 GET /api/v1/sessions?parentSessionId=<parent> 查得出子会话且其持久权限为 FULL
    let (st, subs) = api_json(
        &app,
        Method::GET,
        &format!("/api/v1/sessions?parentSessionId={parent_id}"),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let sub_arr = subs.as_array().unwrap();
    assert_eq!(sub_arr.len(), 1, "expected 1 child subagent session");
    let child_id = sub_arr[0]["id"].as_str().unwrap().to_string();
    assert_eq!(
        kernel.db().get_session_permission(&child_id).unwrap(),
        mio_model::SessionPermission::Full,
        "child session must persist inherited FULL permission"
    );

    // 校验广播了 invalidate: sessions（指向 child_id）
    let mut saw_sessions_invalidate = false;
    while let Ok(ev) = ev_rx.try_recv() {
        if let mio_model::ServerEvent::Invalidate { scope, id, .. } = ev {
            if scope == mio_model::invalidate_scopes::SESSIONS && id.as_deref() == Some(child_id.as_str()) {
                saw_sessions_invalidate = true;
            }
        }
    }
    assert!(saw_sessions_invalidate, "dispatch_subagent must emit invalidate: sessions");

    let _ = std::fs::remove_dir_all(&data_dir);
}
