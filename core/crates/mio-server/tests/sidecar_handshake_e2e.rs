//! 真实子进程 Sidecar 握手与端到端连通测试：
//! 模拟 Tauri 2 `src-tauri` 宿主拉起独立 `mio-server-rs` 二进制：
//! 1. 传入 `--host 127.0.0.1 --port 0 --token <rand> --data-dir <tmp> --ready-json`；
//! 2. 校验 `stdout` 首行即为纯净 `MIO_READY <json>`（不混入 tracing 日志、绝不泄露 token）；
//! 3. 经解析出的真实 `baseUrl` 走 TCP 回环验证 `/health`、`/info`（12 项核心能力全齐）、
//!    会话创建/读回与 `/events` SSE 实时流握手；
//! 4. 无论断言成功或失败均由 Drop 守卫回收子进程与临时目录，杜绝孤儿进程。

use mio_model::{capabilities, PROTOCOL_VERSION};
use mio_server::config::{ReadyAnnouncement, READY_LINE_PREFIX};
use serde_json::json;
use std::collections::BTreeSet;
use std::io::{BufRead, BufReader};
use std::path::PathBuf;
use std::process::{Child, Command, Stdio};
use std::time::{Duration, Instant};

struct ChildGuard {
    child: Child,
    temp_dir: PathBuf,
}

impl Drop for ChildGuard {
    fn drop(&mut self) {
        let _ = self.child.kill();
        let _ = self.child.wait();
        let _ = std::fs::remove_dir_all(&self.temp_dir);
    }
}

#[tokio::test]
async fn live_sidecar_process_handshakes_and_serves_http_and_sse() {
    let temp_dir =
        std::env::temp_dir().join(format!("mio-sidecar-e2e-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&temp_dir).unwrap();
    let token = format!("sidecar-tok-{}", uuid::Uuid::new_v4());
    let bin = env!("CARGO_BIN_EXE_mio-server-rs");

    let start = Instant::now();
    let mut child = Command::new(bin)
        .args([
            "--host",
            "127.0.0.1",
            "--port",
            "0",
            "--token",
            &token,
            "--name",
            "SidecarE2eNode",
            "--data-dir",
            temp_dir.to_str().unwrap(),
            "--ready-json",
        ])
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .expect("failed to spawn mio-server-rs binary");

    let stdout = child.stdout.take().expect("stdout piped");
    let _guard = ChildGuard {
        child,
        temp_dir: temp_dir.clone(),
    };

    // 1. 在后台阻塞线程读首行 stdout（带超时防死等），校验纯净单行 `MIO_READY <json>`
    let ready_line = tokio::time::timeout(
        Duration::from_secs(10),
        tokio::task::spawn_blocking(move || {
            let mut reader = BufReader::new(stdout);
            let mut line = String::new();
            reader.read_line(&mut line).expect("read stdout line");
            line
        }),
    )
    .await
    .expect("timed out waiting for MIO_READY handshake")
    .expect("stdout reader panicked");

    let trimmed = ready_line.trim_end_matches(['\r', '\n']);
    assert!(
        trimmed.starts_with(READY_LINE_PREFIX),
        "first stdout line must be pure MIO_READY handshake, got: {trimmed:?}"
    );
    assert!(
        !trimmed.contains(&token),
        "MIO_READY stdout line must never leak bearer token"
    );

    let ready: ReadyAnnouncement = serde_json::from_str(
        trimmed
            .strip_prefix(READY_LINE_PREFIX)
            .expect("prefix checked"),
    )
    .expect("parse ReadyAnnouncement JSON");

    let handshake_ms = start.elapsed().as_millis();
    assert!(ready.port > 0, "ephemeral port must be > 0");
    assert_eq!(ready.host, "127.0.0.1");
    assert_eq!(ready.base_url, format!("http://127.0.0.1:{}", ready.port));
    assert_eq!(ready.name, "SidecarE2eNode");
    assert_eq!(ready.protocol_version, PROTOCOL_VERSION);
    assert!(
        handshake_ms < 5_000,
        "sidecar startup too slow: {handshake_ms}ms"
    );

    // 2. 经真实 TCP 回环验证 /health、401 鉴权拦截与 /info 12 项核心能力
    let http = reqwest::Client::builder()
        .timeout(Duration::from_secs(10))
        .no_proxy()
        .build()
        .unwrap();

    let health_resp = http
        .get(format!("{}/api/v1/health", ready.base_url))
        .send()
        .await
        .unwrap();
    assert_eq!(health_resp.status(), 200);
    let health_json: serde_json::Value = health_resp.json().await.unwrap();
    assert_eq!(health_json["ok"], true);
    assert_eq!(health_json["protocolVersion"], PROTOCOL_VERSION);

    let unauth_resp = http
        .get(format!("{}/api/v1/info", ready.base_url))
        .send()
        .await
        .unwrap();
    assert_eq!(unauth_resp.status(), 401);

    let info_resp = http
        .get(format!("{}/api/v1/info", ready.base_url))
        .bearer_auth(&token)
        .send()
        .await
        .unwrap();
    assert_eq!(info_resp.status(), 200);
    let info_json: serde_json::Value = info_resp.json().await.unwrap();
    assert_eq!(info_json["nodeId"], ready.node_id);
    assert_eq!(info_json["name"], "SidecarE2eNode");

    let caps: BTreeSet<String> = info_json["capabilities"]
        .as_array()
        .unwrap()
        .iter()
        .filter_map(|v| v.as_str().map(str::to_string))
        .collect();
    for required in [
        capabilities::CORE_CHAT,
        capabilities::WORKSPACE,
        capabilities::KNOWLEDGE,
        capabilities::MEMORY,
        capabilities::SKILLS,
        capabilities::PLUGINS,
        capabilities::AUTOMATION,
        capabilities::MEDIA,
        capabilities::STATS,
        capabilities::WEB_SEARCH,
        capabilities::VOICE,
        capabilities::CREATION,
        capabilities::OBSERVABILITY_FLOW,
    ] {
        assert!(caps.contains(required), "missing capability: {required}");
    }
    assert!(
        !caps.contains(capabilities::LINUX_CONTAINER),
        "desktop sidecar must not claim Linux container capability"
    );
    assert!(
        !caps.contains(capabilities::LINUX_CONTAINER_PROOT),
        "desktop sidecar must not claim Android PRoot capability"
    );
    assert!(
        !caps.contains(capabilities::MOBILE),
        "desktop sidecar must not claim Android mobile capability"
    );
    #[cfg(target_os = "windows")]
    assert!(
        caps.contains(capabilities::DEVICE),
        "Windows desktop sidecar must advertise `device` capability"
    );

    // 2.5 验证 Windows 下 DPAPI 主密钥 + `enc:v1:` 加密落库与透明回读
    let put_prov = http
        .put(format!("{}/api/v1/providers/p-dpapi", ready.base_url))
        .bearer_auth(&token)
        .json(&json!({
            "id": "p-dpapi",
            "name": "DPAPI Test",
            "type": "OpenAI",
            "baseUrl": "https://api.openai.com/v1",
            "apiKey": "sk-win-dpapi-secret-42",
            "path": "/chat/completions",
            "enabled": true
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(put_prov.status(), 200);
    let prov_list: Vec<serde_json::Value> = http
        .get(format!("{}/api/v1/providers", ready.base_url))
        .bearer_auth(&token)
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    let p_back = prov_list.iter().find(|p| p["id"] == "p-dpapi").unwrap();
    assert_eq!(p_back["apiKey"], "sk-win-dpapi-secret-42");
    #[cfg(target_os = "windows")]
    assert!(
        temp_dir.join("no-backup").join("master.key.dpapi").is_file(),
        "Windows sidecar must persist master key via DPAPI"
    );

    // 3. 创建会话并回读列表，验证真实数据库落盘与读写
    let create_resp = http
        .post(format!("{}/api/v1/sessions/new", ready.base_url))
        .bearer_auth(&token)
        .json(&json!({ "title": "Sidecar Hello" }))
        .send()
        .await
        .unwrap();
    assert_eq!(create_resp.status(), 201);
    let created: serde_json::Value = create_resp.json().await.unwrap();
    let sid = created["id"].as_str().expect("session id").to_string();

    let list_resp = http
        .get(format!("{}/api/v1/sessions", ready.base_url))
        .bearer_auth(&token)
        .send()
        .await
        .unwrap();
    assert_eq!(list_resp.status(), 200);
    let sessions: Vec<serde_json::Value> = list_resp.json().await.unwrap();
    assert!(sessions.iter().any(|s| s["id"] == sid));

    // 4. 验证唯一 SSE 事件流 `/api/v1/events` 可正常建连返回 text/event-stream
    let sse_resp = http
        .get(format!("{}/api/v1/events", ready.base_url))
        .bearer_auth(&token)
        .send()
        .await
        .unwrap();
    assert_eq!(sse_resp.status(), 200);
    let ct = sse_resp
        .headers()
        .get(reqwest::header::CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("");
    assert!(
        ct.contains("text/event-stream"),
        "expected text/event-stream, got: {ct}"
    );
}
