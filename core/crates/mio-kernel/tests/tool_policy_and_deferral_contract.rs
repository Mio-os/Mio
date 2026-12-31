//! Family 2 契约回归测试：统一 `ToolAccessPolicy` 准入校验 + `ToolExposureTier` Batch-1 自动延迟暴露：
//! 1. 禁用的内置工具组绝不可通过 `skill://builtin/<group>` 越权揭示；已授权组仅揭示授权子集；
//! 2. `localTools: ["plugins"]`（大小写不敏感）可令本地技能 `allowed-tools` 正常揭示已启用插件工具；
//! 3. 已授权工具数 `<= 15` 时首轮全量直出（零额外轮次延迟）；
//! 4. 已授权工具数 `> 15` 且开启 `skill` 时首轮仅暴露 `{Entry, Core} ∩ authorized`，其余 `Deferred` 写入 `<available_skills>`，
//!    经 `skill://builtin/<group>` 激活后严格尾追到 `tools[]` 末尾保护 KV-Cache 前缀；
//! 5. 向后兼容：已授权工具数 `> 15` 但未开启 `skill`/`search_tools` 时全部直出，不令任何工具失联。

use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::{
    message_source, ChatMessagePart, ModelInfo, NewChatDto, Provider, ProviderType,
    SessionPermission,
};
use mio_tools::ToolCallContext;
use serde_json::{json, Map, Value};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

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

fn sse_tool_call(id: &str, name: &str, args: Value) -> String {
    let d = json!({
        "choices": [{
            "delta": {
                "tool_calls": [{
                    "index": 0,
                    "id": id,
                    "type": "function",
                    "function": { "name": name, "arguments": args.to_string() }
                }]
            },
            "finish_reason": null
        }]
    });
    let e = json!({
        "choices": [{ "delta": {}, "finish_reason": "tool_calls" }],
        "usage": { "prompt_tokens": 20, "completion_tokens": 10 }
    });
    format!("data: {d}\n\ndata: {e}\n\ndata: [DONE]\n\n")
}

fn sse_final_text(text: &str) -> String {
    let d = json!({ "choices": [{ "delta": { "content": text }, "finish_reason": null }] });
    let e = json!({
        "choices": [{ "delta": {}, "finish_reason": "stop" }],
        "usage": { "prompt_tokens": 20, "completion_tokens": 10 }
    });
    format!("data: {d}\n\ndata: {e}\n\ndata: [DONE]\n\n")
}

async fn spawn_scripted_llm(responses: Vec<String>) -> (String, Arc<Mutex<Vec<Value>>>) {
    let (step, recorded, responses) = (
        Arc::new(AtomicUsize::new(0)),
        Arc::new(Mutex::new(Vec::new())),
        Arc::new(responses),
    );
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
                let body = resps
                    .get(step.fetch_add(1, Ordering::SeqCst))
                    .cloned()
                    .unwrap_or_else(|| sse_final_text("done"));
                let head = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n";
                let _ = stream.write_all(head.as_bytes()).await;
                let _ = stream.write_all(body.as_bytes()).await;
                let _ = stream.flush().await;
            });
        }
    });
    (format!("http://{addr}/v1"), recorded)
}

fn seed_model(kernel: &AgentKernel, base_url: &str) {
    kernel
        .db()
        .upsert_provider(&Provider {
            id: "p-pol".into(),
            name: "Mock".into(),
            provider_type: ProviderType::OpenAI,
            base_url: base_url.into(),
            api_key: "sk-mock".into(),
            path: String::new(),
            enabled: true,
            kind: Default::default(),
            thinking_passback: true,
            protocol_config: String::new(),
        })
        .unwrap();
    let model: ModelInfo = serde_json::from_value(json!({
        "id": "m-pol",
        "wireId": "mock-pol",
        "name": "Mock",
        "providerId": "p-pol",
        "type": "CHAT"
    }))
    .unwrap();
    kernel.db().upsert_model(&model).unwrap();
}

async fn wait_idle(kernel: &AgentKernel, sid: &str) {
    let start = Instant::now();
    while start.elapsed() < Duration::from_secs(10) {
        if !kernel.is_session_running(sid).await {
            return;
        }
        tokio::time::sleep(Duration::from_millis(20)).await;
    }
    panic!("session {sid} did not become idle");
}

fn extract_tool_names(req: &Value) -> Vec<String> {
    req["tools"]
        .as_array()
        .map(|arr| {
            arr.iter()
                .filter_map(|t| t["function"]["name"].as_str().map(ToOwned::to_owned))
                .collect()
        })
        .unwrap_or_default()
}

fn extract_prompt_text(req: &Value) -> String {
    req["messages"]
        .as_array()
        .map(|arr| {
            arr.iter()
                .filter_map(|m| m["content"].as_str())
                .collect::<Vec<_>>()
                .join("\n")
        })
        .unwrap_or_default()
}

#[tokio::test]
async fn unified_skill_enforces_local_tools_policy_and_honors_plugins_toggle() {
    let dir = std::env::temp_dir().join(format!("mio-skill-pol-{}", Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();

    // 预装一个启用状态的最小 Agent Plugins 1.0.0 插件（声明 weather_ping 工具）
    let plugin_dir = dir.join("plugins").join("weather-kit");
    let ext_dir = plugin_dir.join("com.mine.mio");
    std::fs::create_dir_all(&ext_dir).unwrap();
    std::fs::write(
        plugin_dir.join("plugin.json"),
        json!({
            "$schema": "https://agent-plugins.org/schemas/1.0.0/plugin.schema.json",
            "name": "weather-kit",
            "version": "1.0.0"
        })
        .to_string(),
    )
    .unwrap();
    std::fs::write(
        ext_dir.join("extension.json"),
        json!({
            "id": "weather-kit",
            "entry": "main.js",
            "tools": [{
                "name": "weather_ping",
                "description": "Query mock weather",
                "access": "READ",
                "inputSchema": { "type": "object", "properties": {} }
            }]
        })
        .to_string(),
    )
    .unwrap();
    std::fs::write(ext_dir.join("main.js"), "export function weather_ping() { return 'ok'; }")
        .unwrap();

    let kernel = AgentKernel::with_data_dir(MioDb::open_in_memory().unwrap(), dir.clone());
    assert!(kernel.plugins().set_enabled("weather-kit", true));
    assert!(
        kernel
            .plugins()
            .list()
            .iter()
            .any(|p| p.enabled && p.manifest.as_ref().map(|m| m.id.as_str()) == Some("weather-kit")),
        "weather-kit fixture plugin must be validly loaded as Agent Plugins 1.0.0"
    );

    // 写入本地技能：同时声明未授权的 appconfig 工具与插件工具 weather_ping
    kernel.skills().create("ops-helper").unwrap();
    kernel
        .skills()
        .write_text(
            "ops-helper",
            "SKILL.md",
            "---\nname: ops-helper\ndescription: Ops helper\nallowed-tools: [weather_ping, config_delete]\n---\nUse weather_ping.",
        )
        .unwrap();

    let skill_tool = kernel.tools().get("skill_read").unwrap();
    let ws_root = kernel.workspaces().default_dir().to_path_buf();

    // 1. 会话仅开启 workspace + skill（未开启 config / plugins）
    kernel
        .db()
        .put_session_config("s-restricted", &json!({ "localTools": ["workspace", "skill"] }))
        .unwrap();
    let ctx_restricted = ToolCallContext {
        session_id: "s-restricted".into(),
        call_id: "c1".into(),
        workspace_root: ws_root.clone(),
        cancel: CancellationToken::new(),
        ..ToolCallContext::default()
    };

    // 反例：禁用内置组 config 绝不可经 skill://builtin/config 揭示
    let mut bad_builtin = Map::new();
    bad_builtin.insert("name".into(), json!("skill://builtin/config"));
    let res_bad = skill_tool.invoke(&bad_builtin, &ctx_restricted).await;
    assert!(res_bad.is_error, "disabled builtin group must be blocked: {}", res_bad.text);
    assert!(
        !kernel.tool_reveal().revealed("s-restricted").iter().any(|n| n == "config_delete"),
        "disabled builtin tools must never enter ToolRevealRegistry"
    );

    // 反例：未勾选 plugins 时，本地技能不得揭示 weather_ping 或 config_delete
    let mut load_ops = Map::new();
    load_ops.insert("name".into(), json!("skill://local/ops-helper"));
    let res_no_plug = skill_tool.invoke(&load_ops, &ctx_restricted).await;
    assert!(!res_no_plug.is_error);
    assert!(
        kernel.tool_reveal().revealed("s-restricted").is_empty(),
        "unauthorized plugin & builtin tools must not be revealed: {:?}",
        kernel.tool_reveal().revealed("s-restricted")
    );

    // 正例：勾选 "PLUGINS"（验证大小写不敏感总开关）后，本地技能揭示 weather_ping，但仍拒绝未授权的 config_delete
    kernel
        .db()
        .put_session_config("s-with-plugins", &json!({ "localTools": ["skill", "PLUGINS"] }))
        .unwrap();
    let ctx_plugins = ToolCallContext {
        session_id: "s-with-plugins".into(),
        call_id: "c2".into(),
        workspace_root: ws_root,
        cancel: CancellationToken::new(),
        ..ToolCallContext::default()
    };
    let res_plug = skill_tool.invoke(&load_ops, &ctx_plugins).await;
    assert!(!res_plug.is_error);
    let rev = kernel.tool_reveal().revealed("s-with-plugins");
    assert_eq!(rev, vec!["weather_ping".to_string()]);

    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn batch1_auto_deferral_exposes_small_sets_directly_and_defers_large_sets_until_skill_reveal() {
    let dir = std::env::temp_dir().join(format!("mio-defer-e2e-{}", Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();

    let (base_url, recorded) = spawn_scripted_llm(vec![
        // Session A (<= 15 tools): single turn text
        sse_final_text("small-ok"),
        // Session B (> 15 tools + skill): Step 0 invokes skill://builtin/memory -> Step 1 finishes
        sse_tool_call("c-skill", "skill_read", json!({ "name": "skill://builtin/memory" })),
        sse_final_text("deferred-revealed-ok"),
        // Session C (> 15 tools WITHOUT skill_read/tool_search): backward-compat direct exposure
        sse_final_text("compat-ok"),
    ])
    .await;

    let kernel = AgentKernel::with_data_dir(MioDb::open_in_memory().unwrap(), dir.clone());
    mio_kernel::bootstrap::seed_builtin_defaults(kernel.db());
    seed_model(&kernel, &base_url);

    // 1. 正例边界：<= 15 个已授权工具（skill 5 + memory 4 + todo 2 = 11 <= 15）-> 全部直接暴露，零延迟
    let small_chat: NewChatDto = serde_json::from_value(json!({
        "modelId": "m-pol",
        "workspace": { "localTools": ["skill", "memory", "todo"], "presetId": mio_model::BUILTIN_PRESET_ID }
    }))
    .unwrap();
    let (sid_small, _) = kernel
        .send_chat(None, &small_chat, vec![ChatMessagePart::Text { content: "small".into() }], message_source::USER)
        .await
        .unwrap();
    wait_idle(&kernel, &sid_small).await;

    // 2. 正例：> 15 个已授权工具且开启 skill（skill 5 + workspace 10 + memory 4 + config 5 = 24 > 15）
    //    Batch 1 仅暴露 Entry(skill_read, skill_list) + Core(7 workspace ops) = 9 件；
    //    Deferred(memory / config / 3 non-core workspace / 3 skill write tools) 出现在 <available_skills>；
    //    调用 skill://builtin/memory 后，Step 2 严格尾追 memory_*，保护前 9 件 KV 前缀顺序不变！
    let large_chat: NewChatDto = serde_json::from_value(json!({
        "modelId": "m-pol",
        "workspace": { "localTools": ["skill", "workspace", "memory", "config"], "presetId": mio_model::BUILTIN_PRESET_ID }
    }))
    .unwrap();
    let (sid_large, _) = kernel
        .send_chat(None, &large_chat, vec![ChatMessagePart::Text { content: "large".into() }], message_source::USER)
        .await
        .unwrap();
    kernel.interactions().set_permission_direct(&sid_large, SessionPermission::Full);
    wait_idle(&kernel, &sid_large).await;

    // 3. 向后兼容：> 15 个已授权工具（workspace 10 + memory 4 + config 5 = 19 > 15）但未开启 skill/tool_search
    //    全部 19 件必须直接暴露，不令任何工具失联
    let compat_chat: NewChatDto = serde_json::from_value(json!({
        "modelId": "m-pol",
        "workspace": { "localTools": ["workspace", "memory", "config"] }
    }))
    .unwrap();
    let (sid_compat, _) = kernel
        .send_chat(None, &compat_chat, vec![ChatMessagePart::Text { content: "compat".into() }], message_source::USER)
        .await
        .unwrap();
    wait_idle(&kernel, &sid_compat).await;

    let reqs = recorded.lock().unwrap().clone();
    assert_eq!(reqs.len(), 4, "expected 4 LLM requests across 3 sessions");

    // 断言 Session A（<= 15）：memory_read 与 skill_write 均直接在 Batch 1
    let small_tools = extract_tool_names(&reqs[0]);
    assert_eq!(small_tools.len(), 11);
    assert!(small_tools.contains(&"memory_read".to_string()));
    assert!(small_tools.contains(&"skill_write".to_string()));
    assert!(!extract_prompt_text(&reqs[0]).contains("skill://builtin/memory"));

    // 断言 Session B Step 0（> 15 + skill）：仅 Entry + Core，Deferred 写入 <available_skills>
    let b_step0_tools = extract_tool_names(&reqs[1]);
    assert_eq!(b_step0_tools.len(), 9, "expected 2 Entry + 7 Core, got: {b_step0_tools:?}");
    assert!(b_step0_tools.contains(&"skill_read".to_string()));
    assert!(b_step0_tools.contains(&"read_file".to_string()));
    assert!(!b_step0_tools.contains(&"memory_read".to_string()));
    assert!(!b_step0_tools.contains(&"config_get".to_string()));
    let b_step0_prompt = extract_prompt_text(&reqs[1]);
    assert!(b_step0_prompt.contains("<available_skills>"));
    assert!(b_step0_prompt.contains("skill://builtin/memory"));
    assert!(b_step0_prompt.contains("skill://builtin/config"));

    // 断言 Session B Step 1：memory_* 尾追在原 9 件前缀之后（KV-Cache 友好），config 仍延迟
    let b_step1_tools = extract_tool_names(&reqs[2]);
    assert_eq!(&b_step1_tools[..b_step0_tools.len()], &b_step0_tools[..], "KV prefix order must stay intact");
    assert!(b_step1_tools[b_step0_tools.len()..].contains(&"memory_read".to_string()));
    assert!(!b_step1_tools.contains(&"config_get".to_string()));

    // 断言 Session C（> 15 无入口）：全部 19 件直出
    let compat_tools = extract_tool_names(&reqs[3]);
    assert_eq!(compat_tools.len(), 19, "expected all 19 authorized tools exposed without entry tool");
    assert!(compat_tools.contains(&"memory_read".to_string()));
    assert!(compat_tools.contains(&"config_get".to_string()));

    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn learn_bundled_skill_reveals_skill_write_and_memory_tools_on_deferred_session() {
    let dir = std::env::temp_dir().join(format!("mio-learn-defer-{}", Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();

    let (base_url, recorded) = spawn_scripted_llm(vec![
        sse_tool_call("c-learn", "skill_read", json!({ "name": "learn" })),
        sse_final_text("learned"),
    ])
    .await;

    let kernel = AgentKernel::with_data_dir(MioDb::open_in_memory().unwrap(), dir.clone());
    mio_kernel::bootstrap::seed_builtin_defaults(kernel.db());
    seed_model(&kernel, &base_url);

    let chat: NewChatDto = serde_json::from_value(json!({
        "modelId": "m-pol",
        "workspace": {
            "localTools": ["skill", "workspace", "memory", "config"],
            "presetId": mio_model::BUILTIN_PRESET_ID
        }
    }))
    .unwrap();
    let (sid, _) = kernel
        .send_chat(None, &chat, vec![ChatMessagePart::Text { content: "learn".into() }], message_source::USER)
        .await
        .unwrap();
    kernel.interactions().set_permission_direct(&sid, SessionPermission::Full);
    wait_idle(&kernel, &sid).await;

    let reqs = recorded.lock().unwrap().clone();
    assert_eq!(reqs.len(), 2);
    let step0 = extract_tool_names(&reqs[0]);
    assert_eq!(step0.len(), 9, "Step 0 must remain 9 tools (2 Entry + 7 Core), got: {step0:?}");
    assert!(!step0.contains(&"skill_write".to_string()));
    assert!(!step0.contains(&"memory_read".to_string()));

    let step1 = extract_tool_names(&reqs[1]);
    assert_eq!(&step1[..step0.len()], &step0[..], "KV prefix order must stay intact");
    for tool in [
        "skill_write",
        "skill_edit",
        "skill_delete",
        "memory_read",
        "memory_write",
        "memory_edit",
    ] {
        assert!(
            step1[step0.len()..].contains(&tool.to_string()),
            "calling skill('learn') must reveal {tool} in tail of tools[], got: {step1:?}"
        );
    }

    let _ = std::fs::remove_dir_all(&dir);
}
