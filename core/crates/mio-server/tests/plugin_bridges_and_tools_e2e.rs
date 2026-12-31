//! 核心 `mio.*` 宿主桥全家族 + 插件工具十态状态机（`AwaitingApproval`/`Running`/`Denied`/`Succeeded`）
//! + `initiatedBySelf` 竞态与排队归属 + `finish_with_error -> turn.error` + 生命周期钩子端到端测试。

mod common;

use axum::http::StatusCode;
use axum::routing::post;
use axum::Router;
use common::{tiny_png_b64, FreshServer};
use mio_model::{ServerEvent, SessionPermission, ToolCallStatus};
use serde_json::{json, Value};
use std::io::{Cursor, Write};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::net::TcpListener;

fn build_plugin_zip(plugin_json: Value, ext_json: Value, main_js: &str) -> Vec<u8> {
    let mut buf = Cursor::new(Vec::new());
    {
        let mut zip = zip::ZipWriter::new(&mut buf);
        let opts = zip::write::SimpleFileOptions::default();
        zip.start_file("plugin.json", opts).unwrap();
        zip.write_all(plugin_json.to_string().as_bytes()).unwrap();
        zip.start_file("com.mine.mio/extension.json", opts).unwrap();
        zip.write_all(ext_json.to_string().as_bytes()).unwrap();
        zip.start_file("com.mine.mio/main.js", opts).unwrap();
        zip.write_all(main_js.as_bytes()).unwrap();
        zip.finish().unwrap();
    }
    buf.into_inner()
}

async fn install_zip(srv: &FreshServer, zip_bytes: Vec<u8>) {
    let (st, raw) = srv
        .send_bytes(
            axum::http::Method::POST,
            "/api/v1/plugins/stage-zip",
            "application/zip",
            zip_bytes,
        )
        .await;
    assert_eq!(st, StatusCode::OK, "stage-zip failed: {}", String::from_utf8_lossy(&raw));
    let staged: Value = serde_json::from_slice(&raw).unwrap();
    let (ist, iresp) = srv
        .post(
            "/api/v1/plugins/install",
            json!({
                "stagingPath": staged["stagingPath"].as_str().unwrap(),
                "confirmHighRisk": true,
                "existingToolNames": [],
                "removeSource": true,
            }),
        )
        .await;
    assert_eq!(ist, StatusCode::OK, "install failed: {iresp}");
}

async fn wait_until<F: Fn() -> bool>(label: &str, timeout: Duration, cond: F) {
    let deadline = tokio::time::Instant::now() + timeout;
    while tokio::time::Instant::now() < deadline {
        if cond() {
            return;
        }
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
    panic!("timeout waiting for: {label}");
}

async fn spawn_controllable_openai(delay_first_ms: u64) -> String {
    let turn_idx = Arc::new(std::sync::atomic::AtomicUsize::new(0));
    let app = Router::new().route(
        "/v1/chat/completions",
        post(move |body: String| {
            let idx = Arc::clone(&turn_idx);
            async move {
                let n = idx.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
                if n == 0 && delay_first_ms > 0 {
                    tokio::time::sleep(Duration::from_millis(delay_first_ms)).await;
                }
                let req: Value = serde_json::from_str(&body).unwrap_or_else(|_| json!({}));
                let msgs = req["messages"].as_array().cloned().unwrap_or_default();
                let last_user_idx = msgs
                    .iter()
                    .rposition(|m| m["role"].as_str() == Some("user"))
                    .unwrap_or(0);
                let has_tool_result = msgs[last_user_idx..]
                    .iter()
                    .any(|m| m["role"].as_str() == Some("tool"));
                let last_user = msgs
                    .iter()
                    .rev()
                    .find(|m| m["role"].as_str() == Some("user"))
                    .and_then(|m| m["content"].as_str())
                    .unwrap_or("");
                if last_user.contains("CALL_PLUGIN_TOOL") && !has_tool_result {
                    let chunk = json!({
                        "id": "chatcmpl-ptool",
                        "choices": [{
                            "index": 0,
                            "delta": {
                                "tool_calls": [{
                                    "index": 0,
                                    "id": "call_plug_1",
                                    "type": "function",
                                    "function": {
                                        "name": "demo_plugin_action",
                                        "arguments": "{\"note\":\"hello\"}"
                                    }
                                }]
                            },
                            "finish_reason": "tool_calls"
                        }]
                    });
                    return (
                        [("content-type", "text/event-stream")],
                        format!("data: {chunk}\n\ndata: [DONE]\n\n"),
                    );
                }
                let reply = if has_tool_result {
                    let tool_txt = msgs
                        .iter()
                        .rev()
                        .find(|m| m["role"].as_str() == Some("tool"))
                        .and_then(|m| m["content"].as_str())
                        .unwrap_or("");
                    format!("DONE:{tool_txt}")
                } else {
                    format!("ECHO:{last_user}")
                };
                let chunk = json!({
                    "id": format!("chatcmpl-{n}"),
                    "choices": [{
                        "index": 0,
                        "delta": { "content": reply },
                        "finish_reason": "stop"
                    }]
                });
                (
                    [("content-type", "text/event-stream")],
                    format!("data: {chunk}\n\ndata: [DONE]\n\n"),
                )
            }
        }),
    );
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    format!("http://{addr}/v1")
}

/// 回归 Bug #1（`record_plugin_run_owner` 竞态 + 排队回合归属丢失）与 Bug #2（`finish_with_error` 漏发 `turn.error`）：
/// 插件**不持有 `messages.read`**，因此只有 `initiatedBySelf === true` 才能通过隐私隔离门禁收到信号！
#[tokio::test]
async fn plugin_without_messages_read_gets_initiated_by_self_on_instant_error_and_queued_turns() {
    let srv = FreshServer::open("plg_self_owner");
    let zip = build_plugin_zip(
        json!({ "$schema": mio_model::AGENT_PLUGINS_SCHEMA_V1, "name": "Self Owner Probe", "version": "1.0.0" }),
        json!({
            "id": "self_owner_probe",
            "entry": "main.js",
            "permissions": ["runtime", "agent.send", "sessions.read", "sessions.write"],
            "runtime": {
                "onEvent": "on_event",
                "events": ["turn.before", "output.ready", "turn.error"]
            },
            "tools": [
                { "name": "probe_send", "description": "send", "access": "change", "inputSchema": { "type": "object", "properties": {} } }
            ]
        }),
        r#"
        async function on_event(ev) {
          const log = (await mio.kv.getJson("events", [])) || [];
          log.push({ type: ev.type, self: Boolean(ev.initiatedBySelf), text: ev.text || "", err: ev.error || "" });
          await mio.kv.setJson("events", log);
        }
        async function probe_send(args) {
          let sid = args.sessionId;
          if (!sid) {
            const s = await mio.sessions.create({ title: "Probe" });
            sid = s.id;
          }
          const r = await mio.agent.send(sid, { text: args.text || "hi" });
          return JSON.stringify({ sessionId: sid, runId: r.runId, queued: r.queued });
        }
        module.exports = { on_event, probe_send };
        "#,
    );
    install_zip(&srv, zip).await;

    let plugin = srv
        .state
        .kernel
        .plugins()
        .list()
        .into_iter()
        .find(|p| p.manifest.as_ref().map(|m| m.id.as_str()) == Some("self_owner_probe"))
        .unwrap();
    let call_probe = |args: Value| {
        let k = srv.state.kernel.clone();
        let dir = std::path::PathBuf::from(&plugin.dir_path);
        async move {
            let map = args.as_object().cloned().unwrap_or_default();
            let out = k
                .invoke_plugin_handler(&dir, "com.mine.mio/main.js", "probe_send", &map, &json!({}))
                .await
                .unwrap();
            serde_json::from_str::<Value>(&out).unwrap()
        }
    };

    // 1. 零模型配置时的毫秒级前置失败 -> finish_with_error 必须触发 turn.error 且 initiatedBySelf=true
    let r0 = call_probe(json!({ "text": "no model yet" })).await;
    let sid = r0["sessionId"].as_str().unwrap().to_string();
    wait_until("instant finish_with_error emits turn.error with initiatedBySelf=true", Duration::from_secs(6), || {
        let raw = srv
            .state
            .kernel
            .plugin_runtime()
            .kv
            .get("self_owner_probe", "events")
            .unwrap_or_default();
        let evs: Vec<Value> = serde_json::from_str(&raw).unwrap_or_default();
        evs.iter().any(|e| e["type"] == "turn.error" && e["self"] == true)
    })
    .await;

    // 2. 配置慢速首回合 Mock OpenAI，连续发 2 条消息（第 2 条 queued=true），两条都必须收到 initiatedBySelf=true 的 output.ready
    let ai_v1 = spawn_controllable_openai(350).await;
    let _ = srv
        .put(
            "/api/v1/providers/p-own",
            json!({ "id": "p-own", "name": "Own", "type": "OpenAI", "baseUrl": ai_v1, "apiKey": "k", "enabled": true }),
        )
        .await;
    let _ = srv
        .post(
            "/api/v1/models",
            json!({ "id": "m-own", "wireId": "m-own", "name": "m-own", "providerId": "p-own", "modelType": "CHAT" }),
        )
        .await;
    let _ = srv.put("/api/v1/config", json!({ "chatModelId": "m-own" })).await;

    let r1 = call_probe(json!({ "sessionId": sid, "text": "FIRST_TURN" })).await;
    assert_eq!(r1["queued"], false);
    let r2 = call_probe(json!({ "sessionId": sid, "text": "QUEUED_SECOND_TURN" })).await;
    assert_eq!(r2["queued"], true, "second send while first is in-flight must be queued");

    wait_until("both first and queued turns deliver output.ready with initiatedBySelf=true", Duration::from_secs(10), || {
        let raw = srv
            .state
            .kernel
            .plugin_runtime()
            .kv
            .get("self_owner_probe", "events")
            .unwrap_or_default();
        let evs: Vec<Value> = serde_json::from_str(&raw).unwrap_or_default();
        let got_first = evs.iter().any(|e| {
            e["type"] == "output.ready"
                && e["self"] == true
                && e["text"].as_str().unwrap_or("").contains("ECHO:FIRST_TURN")
        });
        let got_second = evs.iter().any(|e| {
            e["type"] == "output.ready"
                && e["self"] == true
                && e["text"].as_str().unwrap_or("").contains("ECHO:QUEUED_SECOND_TURN")
        });
        got_first && got_second
    })
    .await;

    srv.state.kernel.stop_plugin("self_owner_probe");
}

/// 回归 Bug #4：插件工具在 Guarded 会话中审批放行与审批拒绝必须发射完整十态
/// （`AwaitingApproval -> Running -> Succeeded` 与 `AwaitingApproval -> Denied`，严禁把拒绝误标成 `Failed`）。
#[tokio::test]
async fn plugin_tool_emits_awaiting_approval_running_denied_and_succeeded_statuses() {
    let srv = FreshServer::open("plg_tool_states");
    let ai_v1 = spawn_controllable_openai(0).await;
    let _ = srv
        .put(
            "/api/v1/providers/p-st",
            json!({ "id": "p-st", "name": "ST", "type": "OpenAI", "baseUrl": ai_v1, "apiKey": "k", "enabled": true }),
        )
        .await;
    let _ = srv
        .post(
            "/api/v1/models",
            json!({ "id": "m-st", "wireId": "m-st", "name": "m-st", "providerId": "p-st", "modelType": "CHAT" }),
        )
        .await;
    let _ = srv
        .put(
            "/api/v1/config",
            json!({ "chatModelId": "m-st", "permissionMode": "GUARDED", "localTools": ["plugins"] }),
        )
        .await;

    let zip = build_plugin_zip(
        json!({ "$schema": mio_model::AGENT_PLUGINS_SCHEMA_V1, "name": "Action Plugin", "version": "1.0.0" }),
        json!({
            "id": "action_plugin",
            "entry": "main.js",
            "permissions": [],
            "tools": [{
                "name": "demo_plugin_action",
                "description": "Demo mutating plugin tool",
                "access": "change",
                "inputSchema": {
                    "type": "object",
                    "properties": { "note": { "type": "string" } }
                }
            }]
        }),
        r#"module.exports = { demo_plugin_action: (args) => "RAN:" + (args.note || "") };"#,
    );
    install_zip(&srv, zip).await;

    let sess = srv
        .state
        .kernel
        .create_session(&mio_model::NewChatDto::default())
        .await
        .unwrap();
    srv.state
        .kernel
        .interactions()
        .set_permission_direct(&sess.id, SessionPermission::Guarded);
    // 揭示延迟插件工具以便模型直接调用
    srv.state
        .kernel
        .tool_reveal()
        .reveal(&sess.id, &["demo_plugin_action".to_string()]);

    let run_and_collect_statuses = |approve: bool| {
        let kernel = srv.state.kernel.clone();
        let sid = sess.id.clone();
        async move {
            let mut rx = kernel.subscribe_events();
            let statuses = Arc::new(Mutex::new(Vec::<ToolCallStatus>::new()));
            let statuses_bg = Arc::clone(&statuses);
            let done = Arc::new(std::sync::atomic::AtomicBool::new(false));
            let done_bg = Arc::clone(&done);
            let k_bg = kernel.clone();
            let sid_bg = sid.clone();
            let watcher = tokio::spawn(async move {
                while let Ok(ev) = rx.recv().await {
                    match ev {
                        ServerEvent::DisplayPartsDelta { session_id, ops, .. } if session_id == sid_bg => {
                            for p in ops {
                                match p {
                                    mio_model::PartPatch::AppendPart {
                                        part: mio_model::ChatMessagePart::Tool { status: Some(st), .. },
                                    }
                                    | mio_model::PartPatch::ReplacePart {
                                        part: mio_model::ChatMessagePart::Tool { status: Some(st), .. },
                                        ..
                                    } => {
                                        statuses_bg.lock().unwrap().push(st);
                                    }
                                    _ => {}
                                }
                            }
                        }
                        ServerEvent::InteractionsSnapshot { session_id, approvals, .. } if session_id == sid_bg => {
                            for req in approvals {
                                let _ = k_bg.interactions().resolve_approval(&sid_bg, &req.id, approve, None);
                            }
                        }
                        ServerEvent::Terminal { session_id, .. } if session_id == sid_bg => {
                            done_bg.store(true, std::sync::atomic::Ordering::SeqCst);
                            break;
                        }
                        _ => {}
                    }
                }
            });

            let _ = kernel
                .send_chat(
                    Some(sid),
                    &mio_model::NewChatDto::default(),
                    vec![mio_model::ChatMessagePart::Text {
                        content: "CALL_PLUGIN_TOOL".into(),
                    }],
                    "user",
                )
                .await
                .unwrap();

            wait_until("turn terminal", Duration::from_secs(10), || {
                done.load(std::sync::atomic::Ordering::SeqCst)
            })
            .await;
            let _ = watcher.await;
            let collected = statuses.lock().unwrap().clone();
            collected
        }
    };

    let approved_seq = run_and_collect_statuses(true).await;
    let ap_wait_idx = approved_seq
        .iter()
        .position(|s| *s == ToolCallStatus::AwaitingApproval)
        .unwrap_or_else(|| panic!("approved plugin tool must emit AwaitingApproval, got: {approved_seq:?}"));
    assert!(
        approved_seq[ap_wait_idx + 1..].contains(&ToolCallStatus::Running),
        "approved plugin tool must re-enter Running after AwaitingApproval, got: {approved_seq:?}"
    );
    assert_eq!(
        approved_seq.last().copied(),
        Some(ToolCallStatus::Succeeded),
        "approved plugin tool must finish Succeeded, got: {approved_seq:?}"
    );

    let denied_seq = run_and_collect_statuses(false).await;
    let dn_wait_idx = denied_seq
        .iter()
        .position(|s| *s == ToolCallStatus::AwaitingApproval)
        .unwrap_or_else(|| panic!("denied plugin tool must emit AwaitingApproval, got: {denied_seq:?}"));
    assert!(
        !denied_seq[dn_wait_idx + 1..].contains(&ToolCallStatus::Running),
        "denied plugin tool must never enter Running after AwaitingApproval, got: {denied_seq:?}"
    );
    assert_eq!(
        denied_seq.last().copied(),
        Some(ToolCallStatus::Denied),
        "denied plugin tool must finish Denied (not Failed), got: {denied_seq:?}"
    );
}

/// 覆盖核心 `mio.*` 宿主桥全家族（KV/Config/Sessions/Messages/Assistants/Models/Presets/Memory/
/// Knowledge/Workspace/Automation/Media/Settings/Stats/Providers/MCP/Backup/Storage/Device/Events）
/// 与未授权命名空间隐藏隔离。
#[tokio::test]
async fn core_mio_host_bridges_full_roundtrip_and_permission_isolation() {
    let srv = FreshServer::open("plg_all_bridges");
    let full_zip = build_plugin_zip(
        json!({ "$schema": mio_model::AGENT_PLUGINS_SCHEMA_V1, "name": "Bridge Suite", "version": "1.0.0" }),
        json!({
            "id": "bridge_suite",
            "entry": "main.js",
            "permissions": [
                "runtime", "sessions.read", "sessions.write", "sessions.fork",
                "messages.read", "messages.write", "assistants.read", "assistants.write",
                "models.read", "presets.read", "presets.write", "memory.read", "memory.write",
                "knowledge.read", "knowledge.write", "workspace.read", "workspace.write",
                "automation.read", "automation.write", "media.read", "media.write",
                "settings.read", "settings.write", "stats.read", "providers.read",
                "mcp.read", "backup.manage", "storage.clean", "device.control"
            ],
            "runtime": { "onEvent": "on_event", "events": ["custom.*"] },
            "tools": [
                { "name": "run_suite", "description": "run all bridges", "access": "change", "inputSchema": { "type": "object", "properties": {} } }
            ]
        }),
        r#"
        async function on_event(ev) {
          if (ev.type === "custom.ping") {
            await mio.kv.setJson("last_custom", { seq: ev.seq, msg: ev.payload?.msg || ev.msg || "" });
          }
        }
        async function run_suite(args) {
          // KV
          await mio.kv.set("k1", "v1");
          await mio.kv.setJson("k2", { n: 42 });
          const kvOk = (await mio.kv.get("k1")) === "v1" && (await mio.kv.getJson("k2")).n === 42;
          await mio.kv.remove("k1");

          // Assistants + Sessions + Fork + Messages
          const asst = await mio.assistants.create({ name: "BridgeAsst" });
          const sess = await mio.sessions.create({ assistantId: asst.id, title: "BridgeSess" });
          await mio.sessions.update(sess.id, { title: "BridgeSess2" });
          const updatedSess = await mio.sessions.get(sess.id);
          await mio.sessions.updateConfig(sess.id, { compressRatio: 6 });
          const scfg = await mio.sessions.getConfig(sess.id);
          const m1 = await mio.messages.append(sess.id, { role: "user", text: "hello bridge" });
          const mlist = await mio.messages.list(sess.id, { limit: 10 });
          const mget = await mio.messages.get(sess.id, m1.id);
          const forked = await mio.sessions.fork(sess.id);
          const mdel = await mio.messages.delete(sess.id, m1.id);
          const sdel1 = await mio.sessions.delete(forked.sessionId);
          const sdel2 = await mio.sessions.delete(sess.id);
          const adel = await mio.assistants.delete(asst.id);

          // Presets
          const preset = await mio.presets.upsert({ id: "pre-1", name: "BridgePreset", prompts: [], promptOrder: [] });
          const pget = await mio.presets.get(preset.id);
          const pdel = await mio.presets.delete(preset.id);

          // Memory
          await mio.memory.write({ name: "bridge_mem.md", content: "remember-42" });
          const mread = await mio.memory.read({ name: "bridge_mem.md" });
          const mfiles = await mio.memory.list({});
          await mio.memory.delete({ name: "bridge_mem.md" });

          // Knowledge
          const kb = await mio.knowledge.createBase({ name: "BridgeKB" });
          const kdoc = await mio.knowledge.importText(kb.id, { fileName: "a.md", text: "Rust QuickJS plugin host bridge test." });
          const kdocs = await mio.knowledge.listDocuments(kb.id);
          const kddel = await mio.knowledge.deleteDocument(kdoc.id);
          const kbdel = await mio.knowledge.deleteBase(kb.id);

          // Workspace
          await mio.workspace.write({ path: "bridge_dir/a.txt", content: "workspace-ok" });
          const wread = await mio.workspace.read({ path: "bridge_dir/a.txt" });
          const wlist = await mio.workspace.list({ path: "bridge_dir" });
          const wdel = await mio.workspace.delete({ path: "bridge_dir" });

          // Media
          const imgRef = await mio.media.importImage(args.pngB64, "tiny.png");
          const finfo = await mio.media.fileInfo(imgRef);
          const digest = await mio.media.fileDigest(imgRef, 0, finfo.sizeBytes);
          const b64Obj = await mio.media.toBase64(imgRef);
          const imgDel = await mio.media.delete([imgRef]);

          // Settings / Stats / Providers / MCP / Backup / Storage / Device / Events
          const setUp = await mio.settings.update({ compressRatio: 7 });
          const stats = await mio.stats.summary();
          const stor = await mio.stats.storage();
          const provs = await mio.providers.list();
          const mcps = await mio.mcp.list();
          const bsum = await mio.backup.summary();
          const scan = await mio.storage.scanOrphans();
          const dperm = await mio.device.permissions();
          const petUp = await mio.device.updatePetSettings({ enabled: true, scale: 1.25 });
          const evRes = await mio.events.emit("custom.ping", { msg: "pong-bridge" });

          return JSON.stringify({
            kvOk,
            sessTitle: updatedSess.title,
            scfgRatio: scfg.compressRatio,
            msgCount: mlist.length,
            mgetOk: mget?.id === m1.id,
            cleanup: mdel && sdel1 && sdel2 && adel && pdel && kddel && kbdel && wdel,
            presetName: pget?.name,
            memOk: String(mread?.content || "").includes("remember-42") && mfiles.length >= 1,
            kbDocs: kdocs.length,
            workspaceOk: wread.content === "workspace-ok" && wlist.length === 1,
            mediaOk: finfo.sizeBytes > 0 && digest === finfo.md5 && b64Obj.base64 === args.pngB64 && imgDel === 1,
            settingsRatio: setUp.compressRatio,
            metaOk: Boolean(stats && stor && Array.isArray(provs) && Array.isArray(mcps) && bsum && scan && dperm),
            petEnabled: petUp.enabled === true,
            evOk: evRes.ok === true
          });
        }
        module.exports = { on_event, run_suite };
        "#,
    );
    install_zip(&srv, full_zip).await;

    let min_zip = build_plugin_zip(
        json!({ "$schema": mio_model::AGENT_PLUGINS_SCHEMA_V1, "name": "Minimal Plugin", "version": "1.0.0" }),
        json!({
            "id": "minimal_perm_plugin",
            "entry": "main.js",
            "permissions": [],
            "tools": [
                { "name": "check_isolation", "description": "check", "access": "read", "inputSchema": { "type": "object", "properties": {} } }
            ]
        }),
        r#"
        module.exports = {
          check_isolation: () => JSON.stringify({
            http: typeof mio.http,
            ws: typeof mio.ws,
            sessions: typeof mio.sessions,
            memory: typeof mio.memory,
            workspace: typeof mio.workspace,
            settings: typeof mio.settings,
            kv: typeof mio.kv
          })
        };
        "#,
    );
    install_zip(&srv, min_zip).await;

    let plugins = srv.state.kernel.plugins().list();
    let suite = plugins
        .iter()
        .find(|p| p.manifest.as_ref().map(|m| m.id.as_str()) == Some("bridge_suite"))
        .unwrap();
    let mut args = serde_json::Map::new();
    args.insert("pngB64".into(), json!(tiny_png_b64()));
    let out_raw = srv
        .state
        .kernel
        .invoke_plugin_handler(
            std::path::Path::new(&suite.dir_path),
            "com.mine.mio/main.js",
            "run_suite",
            &args,
            &json!({}),
        )
        .await
        .expect("run_suite failed");
    let res: Value = serde_json::from_str(&out_raw).unwrap();
    assert_eq!(res["kvOk"], true, "{res}");
    assert_eq!(res["sessTitle"], "BridgeSess2", "{res}");
    assert_eq!(res["scfgRatio"], 6, "{res}");
    assert_eq!(res["msgCount"], 1, "{res}");
    assert_eq!(res["mgetOk"], true, "{res}");
    assert_eq!(res["cleanup"], true, "{res}");
    assert_eq!(res["presetName"], "BridgePreset", "{res}");
    assert_eq!(res["memOk"], true, "{res}");
    assert_eq!(res["kbDocs"], 1, "{res}");
    assert_eq!(res["workspaceOk"], true, "{res}");
    assert_eq!(res["mediaOk"], true, "{res}");
    assert_eq!(res["settingsRatio"], 7, "{res}");
    assert_eq!(res["metaOk"], true, "{res}");
    assert_eq!(res["petEnabled"], true, "{res}");
    assert_eq!(res["evOk"], true, "{res}");

    wait_until("custom.ping event delivered to daemon", Duration::from_secs(5), || {
        let raw = srv
            .state
            .kernel
            .plugin_runtime()
            .kv
            .get("bridge_suite", "last_custom")
            .unwrap_or_default();
        raw.contains("pong-bridge")
    })
    .await;

    // 未声明权限的插件不得看到任何敏感命名空间
    let minp = plugins
        .iter()
        .find(|p| p.manifest.as_ref().map(|m| m.id.as_str()) == Some("minimal_perm_plugin"))
        .unwrap();
    let iso_raw = srv
        .state
        .kernel
        .invoke_plugin_handler(
            std::path::Path::new(&minp.dir_path),
            "com.mine.mio/main.js",
            "check_isolation",
            &serde_json::Map::new(),
            &json!({}),
        )
        .await
        .unwrap();
    let iso: Value = serde_json::from_str(&iso_raw).unwrap();
    assert_eq!(iso["http"], "undefined");
    assert_eq!(iso["ws"], "undefined");
    assert_eq!(iso["sessions"], "undefined");
    assert_eq!(iso["memory"], "undefined");
    assert_eq!(iso["workspace"], "undefined");
    assert_eq!(iso["settings"], "undefined");
    assert_eq!(iso["kv"], "object");

    srv.state.kernel.stop_plugin("bridge_suite");
}
