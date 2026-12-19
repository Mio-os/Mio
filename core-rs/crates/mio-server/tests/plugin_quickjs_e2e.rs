//! Phase 2 全量端到端验证：内嵌常驻 QuickJS 插件运行时 + 全量 `mio.*` 宿主桥 +
//! 官方真实样例插件（`qq_bot.zip` / `telegram_bot.zip` / `parallel_review.zip`）+
//! `PluginWebSocketHub` / `PluginDaemonRunner` 统一信号灯守护 + `.mio/hooks.json` 零信任门。

mod common;

use axum::http::StatusCode;
use axum::routing::post;
use axum::Router;
use common::FreshServer;
use futures_util::{SinkExt, StreamExt};
use serde_json::{json, Map, Value};
use std::io::Write;
use std::path::PathBuf;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use tokio::net::TcpListener;
use tokio_tungstenite::tungstenite::Message as WsMsg;

fn sample_plugin_zip(name: &str) -> PathBuf {
    let manifest_dir = std::env::var("CARGO_MANIFEST_DIR")
        .ok()
        .filter(|s| !s.trim().is_empty())
        .unwrap_or_else(|| env!("CARGO_MANIFEST_DIR").to_string());
    PathBuf::from(manifest_dir)
        .join("../../..")
        .join("examples")
        .join("plugins")
        .join(name)
}

async fn spawn_mock_openai_sse() -> (String, Arc<AtomicUsize>) {
    let calls = Arc::new(AtomicUsize::new(0));
    let calls_c = Arc::clone(&calls);
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let app = Router::new().route(
        "/v1/chat/completions",
        post(move |body: String| {
            let calls_inner = Arc::clone(&calls_c);
            async move {
                let n = calls_inner.fetch_add(1, Ordering::SeqCst) + 1;
                let reply = if body.contains("质量审校员") {
                    "请补充边界错误处理说明。"
                } else {
                    "要点A：验证并行调用成功"
                };
                let chunk = json!({
                    "id": format!("chatcmpl-{n}"),
                    "choices": [{
                        "index": 0,
                        "delta": { "content": reply },
                        "finish_reason": "stop"
                    }]
                });
                let sse = format!("data: {chunk}\n\ndata: [DONE]\n\n");
                ([(axum::http::header::CONTENT_TYPE, "text/event-stream")], sse)
            }
        }),
    );
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    (format!("http://{addr}/v1"), calls)
}

async fn spawn_mock_ws_echo_server() -> String {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        while let Ok((stream, _)) = listener.accept().await {
            tokio::spawn(async move {
                let Ok(mut ws) = tokio_tungstenite::accept_async(stream).await else {
                    return;
                };
                while let Some(Ok(msg)) = ws.next().await {
                    if let WsMsg::Text(txt) = msg {
                        let _ = ws.send(WsMsg::Text(format!("echo:{txt}").into())).await;
                    }
                }
            });
        }
    });
    format!("ws://{addr}/gateway")
}

fn build_ws_daemon_plugin_zip(ws_url: &str) -> Vec<u8> {
    let mut buf = std::io::Cursor::new(Vec::new());
    {
        let mut zip = zip::ZipWriter::new(&mut buf);
        let opts = zip::write::SimpleFileOptions::default();
        zip.start_file("plugin.json", opts).unwrap();
        let plugin_json = json!({
            "$schema": mio_model::AGENT_PLUGINS_SCHEMA_V1,
            "name": "WS Echo Daemon",
            "version": "1.0.0",
            "description": "WebSocket echo daemon plugin"
        });
        zip.write_all(plugin_json.to_string().as_bytes()).unwrap();
        zip.start_file("com.mine.mio/extension.json", opts).unwrap();
        let ext = json!({
            "id": "ws_echo_daemon",
            "entry": "main.js",
            "permissions": ["ws:127.0.0.1", "runtime"],
            "settings": [
                { "key": "ws_url", "label": "WS URL", "type": "text", "default": ws_url }
            ],
            "runtime": {
                "onStart": "on_start",
                "onEvent": "on_event",
                "events": ["ws.open", "ws.message", "ws.error"]
            },
            "tools": [
                {
                    "name": "ws_echo_state",
                    "description": "Read last WS echo from KV",
                    "access": "read",
                    "inputSchema": { "type": "object", "properties": {} }
                }
            ]
        });
        zip.write_all(ext.to_string().as_bytes()).unwrap();
        zip.start_file("com.mine.mio/main.js", opts).unwrap();
        let js = r#"
async function on_start() {
  const url = await mio.config.get("ws_url");
  await mio.ws.connect(url, { connectionId: "main" });
  await mio.kv.set("started", "yes");
}

async function on_event(ev) {
  if (ev.event === "ws.open") {
    await mio.ws.send("ping-from-quickjs", "main");
  } else if (ev.event === "ws.message") {
    await mio.kv.setJson("last_ws", { text: ev.text, connId: ev.connectionId });
  }
}

async function ws_echo_state() {
  const started = await mio.kv.get("started");
  const last = await mio.kv.getJson("last_ws");
  return JSON.stringify({ started, last });
}
"#;
        zip.write_all(js.as_bytes()).unwrap();
        zip.finish().unwrap();
    }
    buf.into_inner()
}

async fn install_zip_via_http(srv: &FreshServer, bytes: Vec<u8>, expect_high_risk: bool) -> Value {
    let (st, raw) = srv
        .send_bytes(
            axum::http::Method::POST,
            "/api/v1/plugins/stage-zip",
            "application/zip",
            bytes,
        )
        .await;
    assert_eq!(st, StatusCode::OK, "stage-zip failed: {}", String::from_utf8_lossy(&raw));
    let staged: Value = serde_json::from_slice(&raw).unwrap();
    let staging_path = staged["stagingPath"].as_str().unwrap().to_string();

    if expect_high_risk {
        let (st_deny, _) = srv
            .post(
                "/api/v1/plugins/install",
                json!({
                    "stagingPath": staging_path,
                    "confirmHighRisk": false,
                    "removeSource": false
                }),
            )
            .await;
        assert_eq!(
            st_deny,
            StatusCode::BAD_REQUEST,
            "high-risk plugin must require confirmHighRisk=true"
        );
    }

    let (st_ok, installed) = srv
        .post(
            "/api/v1/plugins/install",
            json!({
                "stagingPath": staging_path,
                "confirmHighRisk": true,
                "removeSource": true
            }),
        )
        .await;
    assert_eq!(st_ok, StatusCode::OK, "install failed: {installed}");
    installed
}

#[tokio::test]
async fn real_sample_plugins_run_in_embedded_quickjs_without_nodejs() {
    let srv = FreshServer::open("plugin_quickjs");
    let (mock_base_url, llm_calls) = spawn_mock_openai_sse().await;

    // 1. 注册本地 Mock OpenAI 提供商与模型，供 parallel_review 的 mio.llm.complete 使用
    let (st, prov) = srv
        .put(
            "/api/v1/providers/mock-openai",
            json!({
                "id": "mock-openai",
                "name": "MockOpenAI",
                "type": "OpenAI",
                "baseUrl": mock_base_url,
                "apiKey": "sk-test-secret",
                "enabled": true
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK, "upsert provider failed: {prov}");
    let provider_id = "mock-openai".to_string();

    let (st, model) = srv
        .post(
            "/api/v1/models",
            json!({
                "id": "mock-gpt",
                "wireId": "mock-gpt",
                "name": "Mock GPT",
                "providerId": provider_id,
                "modelType": "CHAT",
                "enabled": true
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK, "create model failed: {model}");

    // 2. 安装官方三款真实样例插件（qq_bot / telegram_bot / parallel_review）
    for (zip_name, high_risk) in [
        ("qq_bot.zip", true),
        ("telegram_bot.zip", true),
        ("parallel_review.zip", true),
    ] {
        let zip_path = sample_plugin_zip(zip_name);
        let bytes = std::fs::read(&zip_path)
            .unwrap_or_else(|e| panic!("missing sample zip {}: {e}", zip_path.display()));
        install_zip_via_http(&srv, bytes, high_risk).await;
    }

    // 3. 验证工具目录已注册 qq_list_targets / telegram_list_chats
    let (st, catalog) = srv.get("/api/v1/tools/catalog").await;
    assert_eq!(st, StatusCode::OK);
    let names: Vec<String> = catalog
        .as_array()
        .unwrap()
        .iter()
        .filter_map(|t| t["name"].as_str().map(ToOwned::to_owned))
        .collect();
    assert!(names.iter().any(|n| n == "qq_list_targets"));
    assert!(names.iter().any(|n| n == "telegram_list_chats"));

    // 4. 在内嵌 QuickJS 中直接运行 qq_bot（1200+行生产 JS）与 telegram_bot（1200+行生产 JS）工具
    for (plugin_id, fn_name, expected_key) in [
        ("qq_bot", "qq_list_targets", "targets"),
        ("telegram_bot", "telegram_list_chats", "chats"),
    ] {
        let plugin = srv
            .state
            .kernel
            .plugins()
            .list()
            .into_iter()
            .find(|p| p.manifest.as_ref().map(|m| m.id.as_str()) == Some(plugin_id))
            .unwrap();
        let out = srv
            .state
            .kernel
            .invoke_plugin_handler(
                std::path::Path::new(&plugin.dir_path),
                &plugin.manifest.as_ref().unwrap().entry,
                fn_name,
                &Map::new(),
                &json!({}),
            )
            .await
            .unwrap_or_else(|e| panic!("{plugin_id}.{fn_name} failed in QuickJS: {e}"));
        let parsed: Value = serde_json::from_str(&out).unwrap_or_else(|e| {
            panic!("{plugin_id}.{fn_name} returned non-JSON `{out}`: {e}")
        });
        assert_eq!(parsed["count"], 0);
        assert!(parsed[expected_key].is_array());
    }

    // 5. 运行 parallel_review 的 on_before_turn（Promise.all 双路并发 mio.llm.complete）与 on_after_turn
    let pr = srv
        .state
        .kernel
        .plugins()
        .list()
        .into_iter()
        .find(|p| p.manifest.as_ref().map(|m| m.id.as_str()) == Some("parallel_review"))
        .unwrap();
    let mut before_args = Map::new();
    before_args.insert("inputText".into(), json!("请帮我设计一个跨端沙箱方案"));
    let before_raw = srv
        .state
        .kernel
        .invoke_plugin_handler(
            std::path::Path::new(&pr.dir_path),
            &pr.manifest.as_ref().unwrap().entry,
            "on_before_turn",
            &before_args,
            &json!({}),
        )
        .await
        .expect("parallel_review.on_before_turn failed");
    let before_val: Value = serde_json::from_str(&before_raw).unwrap();
    let additions = before_val["promptAdditions"].as_array().unwrap();
    assert_eq!(additions.len(), 1);
    assert!(additions[0].as_str().unwrap().contains("前置并行分析"));
    assert_eq!(llm_calls.load(Ordering::SeqCst), 2, "Promise.all must fire 2 concurrent LLM calls");

    let mut after_args = Map::new();
    after_args.insert(
        "candidateText".into(),
        json!("这是一段超过二十个字的完整回复内容，用于触发质量审校钩子。"),
    );
    let after_raw = srv
        .state
        .kernel
        .invoke_plugin_handler(
            std::path::Path::new(&pr.dir_path),
            &pr.manifest.as_ref().unwrap().entry,
            "on_after_turn",
            &after_args,
            &json!({}),
        )
        .await
        .expect("parallel_review.on_after_turn failed");
    let after_val: Value = serde_json::from_str(&after_raw).unwrap();
    assert_eq!(after_val["action"], "append");
    assert!(after_val["text"].as_str().unwrap().contains("审校提示"));
    assert_eq!(llm_calls.load(Ordering::SeqCst), 3);

    // 6. 停用自带后台轮询的样例插件，确保测试退出干净
    for pid in ["qq_bot", "telegram_bot", "parallel_review"] {
        srv.state.kernel.stop_plugin(pid);
    }
}

#[tokio::test]
async fn daemon_plugin_websocket_roundtrip_and_workspace_hooks_zero_trust() {
    let srv = FreshServer::open("plugin_ws_hooks");
    let ws_url = spawn_mock_ws_echo_server().await;

    // 1. 安装声明 manifest.runtime + 域名白名单 ws:127.0.0.1 的守护插件
    let zip_bytes = build_ws_daemon_plugin_zip(&ws_url);
    install_zip_via_http(&srv, zip_bytes, false).await;

    // 2. 等待 onStart -> ws.open -> mio.ws.send -> ws.message -> mio.kv.setJson 全链路闭环
    let plugin = srv
        .state
        .kernel
        .plugins()
        .list()
        .into_iter()
        .find(|p| p.manifest.as_ref().map(|m| m.id.as_str()) == Some("ws_echo_daemon"))
        .unwrap();
    let mut matched = false;
    for _ in 0..40 {
        let raw = srv
            .state
            .kernel
            .invoke_plugin_handler(
                std::path::Path::new(&plugin.dir_path),
                &plugin.manifest.as_ref().unwrap().entry,
                "ws_echo_state",
                &Map::new(),
                &json!({}),
            )
            .await
            .unwrap();
        let val: Value = serde_json::from_str(&raw).unwrap();
        if val["last"]["text"] == "echo:ping-from-quickjs" && val["started"] == "yes" {
            matched = true;
            break;
        }
        tokio::time::sleep(std::time::Duration::from_millis(50)).await;
    }
    assert!(matched, "WS daemon plugin never received echo:ping-from-quickjs");
    srv.state.kernel.stop_plugin("ws_echo_daemon");

    // 3. 验证工作区 .mio/hooks.json 零信任 HTTP 接口（未信任 -> 错指纹拒绝 -> 信任 -> 篡改自动失效 -> 撤销）
    let ws_root = srv.state.kernel.workspaces().default_dir().to_path_buf();
    let hooks_file = ws_root.join(".mio").join("hooks.json");
    std::fs::create_dir_all(hooks_file.parent().unwrap()).unwrap();
    std::fs::write(
        &hooks_file,
        r#"{"hooks":[{"event":"tool.before","command":"echo check","matcher":"workenv_*"}]}"#,
    )
    .unwrap();

    let (st, info) = srv.get("/api/v1/workspaces/default/hooks").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(info["exists"], true);
    assert_eq!(info["trusted"], false);
    let sha = info["sha256"].as_str().unwrap().to_string();
    assert_eq!(sha.len(), 64);

    // 错指纹必须 400 拒绝
    let (st_bad, _) = srv
        .post(
            "/api/v1/workspaces/default/hooks/trust",
            json!({ "sha256": "0000000000000000" }),
        )
        .await;
    assert_eq!(st_bad, StatusCode::BAD_REQUEST);

    // 正确指纹信任放行
    let (st_trust, trusted) = srv
        .post(
            "/api/v1/workspaces/default/hooks/trust",
            json!({ "sha256": sha }),
        )
        .await;
    assert_eq!(st_trust, StatusCode::OK);
    assert_eq!(trusted["trusted"], true);

    // 文件内容被篡改后自动失信
    std::fs::write(
        &hooks_file,
        r#"{"hooks":[{"event":"tool.before","command":"echo tampered"}]}"#,
    )
    .unwrap();
    let (st_after, info_after) = srv.get("/api/v1/workspaces/default/hooks").await;
    assert_eq!(st_after, StatusCode::OK);
    assert_eq!(info_after["trusted"], false);

    // 显式撤销信任
    let (st_del, del_val) = srv.delete("/api/v1/workspaces/default/hooks/trust").await;
    assert_eq!(st_del, StatusCode::OK);
    assert_eq!(del_val["ok"], true);

    // 反例：不存在的工作区 ID 必须 404，严禁悄悄回退到 default_dir 误验或误信默认工作区 hooks
    let (st_missing_get, _) = srv.get("/api/v1/workspaces/nonexistent-ws-id/hooks").await;
    assert_eq!(st_missing_get, StatusCode::NOT_FOUND);
    let (st_missing_trust, _) = srv
        .post(
            "/api/v1/workspaces/nonexistent-ws-id/hooks/trust",
            json!({ "sha256": sha }),
        )
        .await;
    assert_eq!(st_missing_trust, StatusCode::NOT_FOUND);
}
