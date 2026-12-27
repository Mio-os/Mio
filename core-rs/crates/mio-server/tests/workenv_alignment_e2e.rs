//! WorkEnv 全量对齐端到端回归测试（对照 `docs/core/workspace-and-workenv.md` 全部 4 项）：
//! 1. 容器节点 WorkEnv 文件视图严格指向已安装容器 `envs/<id>/rootfs/`，未安装返 404/0 统计，绝不泄露空 `files/`；
//! 2. `HostFsBackend` 平台插槽驱动默认工作目录（如手机 `/storage/emulated/0/Mio`）与全部 `/api/v1/workenvs/fs/*` 路由；
//! 3. `runner` 工作区目录优先级永远高于 WorkEnv，且彻底移除废弃 `nativeShell=false` 对 `workenv_shell` 的误拦截；
//! 4. `workenv_shell` 未绑 `workenvId` 调 `target="container"` 明确报错，支持 `adb`/`root` 特权轨，且严格沙箱下禁止特权轨绕过。

mod common;

use async_trait::async_trait;
use axum::http::StatusCode;
use axum::routing::post;
use axum::Router;
use mio_kernel::AgentKernel;
use mio_model::{
    HostDirectoryEntry, HostDirectoryListing, HostDirectoryRoot, HostDirectoryRoots,
    LinuxEnvSnapshotDto, SandboxMode, WorkEnvCapability,
};
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use mio_tools::{
    HostFsBackend, LinuxEnvBackend, PlatformAdapters, PrivilegedExecOutcome, ProcessManager,
    SandboxError, SandboxExecSpec, SandboxExecutor, SandboxSpawned, Tool, ToolCallContext,
    WorkEnvShellTool,
};
use serde_json::{json, Map, Value};
use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use tokio::net::TcpListener;

struct MockContainerLinuxEnv {
    installed_rootfs: Arc<Mutex<HashMap<String, PathBuf>>>,
}

#[async_trait]
impl LinuxEnvBackend for MockContainerLinuxEnv {
    fn workenv_capability(&self) -> Option<WorkEnvCapability> {
        Some(WorkEnvCapability {
            abi: "arm64-v8a".into(),
            ripgrep: true,
            toybox: true,
            detail: "android-proot-mock".into(),
            proot: true,
            rootfs_status: "INSTALLED".into(),
            os_name: "Android".into(),
            shell_name: "sh".into(),
            supports_container: true,
        })
    }

    fn container_rootfs_dir(&self, env_id: &str) -> Option<PathBuf> {
        self.installed_rootfs.lock().unwrap().get(env_id).cloned()
    }

    async fn snapshot(&self, _env_ids: &[String]) -> Result<LinuxEnvSnapshotDto, String> {
        Ok(LinuxEnvSnapshotDto::default())
    }
    async fn install(&self, _env_id: &str, _url: &str) -> Result<Option<String>, String> {
        Ok(None)
    }
    async fn start_install(&self, _env_id: &str, _url: &str) -> Result<bool, String> {
        Ok(true)
    }
    async fn reinstall(&self, _env_id: &str, _url: &str) -> Result<Option<String>, String> {
        Ok(None)
    }
    async fn uninstall(&self, _env_id: &str) -> Result<Option<String>, String> {
        Ok(None)
    }
    async fn image_info(&self, _env_id: &str) -> Result<Option<Value>, String> {
        Ok(None)
    }
    async fn container_path(&self, env_id: &str) -> Result<String, String> {
        Ok(format!("/mock/envs/{env_id}"))
    }
    async fn clear_install_failure(&self, _env_id: &str) -> Result<(), String> {
        Ok(())
    }
}

struct MockAndroidHostFs {
    default_dir: PathBuf,
}

#[async_trait]
impl HostFsBackend for MockAndroidHostFs {
    fn default_workspace_dir(&self) -> Option<PathBuf> {
        Some(self.default_dir.clone())
    }

    async fn browse_roots(&self, _workenv_id: &str) -> Result<HostDirectoryRoots, String> {
        Ok(HostDirectoryRoots {
            os_name: "Android".into(),
            default_path: self.default_dir.to_string_lossy().replace('\\', "/"),
            roots: vec![
                HostDirectoryRoot {
                    id: "default".into(),
                    label: "默认工作目录".into(),
                    path: self.default_dir.to_string_lossy().replace('\\', "/"),
                    is_default: true,
                    is_workspace: false,
                    accessible: true,
                },
                HostDirectoryRoot {
                    id: "android_storage".into(),
                    label: "手机存储".into(),
                    path: "/storage/emulated/0".into(),
                    is_default: false,
                    is_workspace: false,
                    accessible: true,
                },
            ],
            host_access_granted: true,
            permission_hint: None,
        })
    }

    async fn list_directories(
        &self,
        _workenv_id: &str,
        path: &str,
        _include_files: bool,
    ) -> Result<HostDirectoryListing, String> {
        Ok(HostDirectoryListing {
            current_path: path.to_string(),
            parent_path: Some("/storage/emulated/0".into()),
            entries: vec![HostDirectoryEntry {
                name: "Projects".into(),
                path: format!("{}/Projects", path.trim_end_matches('/')),
                is_directory: true,
                has_project_instructions: true,
                writable: true,
                size_bytes: 0,
            }],
            can_create: true,
            error: None,
        })
    }

    async fn create_directory(
        &self,
        _workenv_id: &str,
        parent_path: &str,
        name: &str,
    ) -> Result<Option<String>, String> {
        Ok(Some(format!("{}/{}", parent_path.trim_end_matches('/'), name)))
    }

    async fn resolve_default_dir(&self, raw_path: &str) -> Result<Option<String>, String> {
        let base = self.default_dir.to_string_lossy().replace('\\', "/");
        if raw_path.trim().is_empty() {
            Ok(Some(base))
        } else {
            Ok(Some(format!("{base}/{}", raw_path.trim_start_matches('/'))))
        }
    }
}

struct MockPrivilegedSandbox {
    called_tracks: Arc<Mutex<Vec<String>>>,
}

#[async_trait]
impl SandboxExecutor for MockPrivilegedSandbox {
    fn backend_name(&self) -> &str {
        "android-proot"
    }

    fn is_ready(&self) -> bool {
        false
    }

    fn allowed_shell_targets(&self) -> Option<Vec<&'static str>> {
        Some(vec!["auto", "native", "sandbox", "container", "adb", "root"])
    }

    async fn spawn_sandboxed(&self, _spec: &SandboxExecSpec) -> Result<SandboxSpawned, SandboxError> {
        self.called_tracks.lock().unwrap().push("sandbox".into());
        Err(SandboxError::BackendUnavailable {
            backend: "android-proot".into(),
            reason: "mock-fail-closed".into(),
        })
    }

    async fn spawn_container(&self, _spec: &SandboxExecSpec) -> Result<SandboxSpawned, SandboxError> {
        self.called_tracks.lock().unwrap().push("container".into());
        Err(SandboxError::BackendUnavailable {
            backend: "android-proot".into(),
            reason: "mock-container".into(),
        })
    }

    async fn exec_privileged(
        &self,
        target: &str,
        spec: &SandboxExecSpec,
        _timeout_secs: u64,
    ) -> Result<PrivilegedExecOutcome, SandboxError> {
        self.called_tracks
            .lock()
            .unwrap()
            .push(format!("priv:{target}"));
        Ok(PrivilegedExecOutcome {
            exit_code: 0,
            output: format!("ran[{target}]:{}", spec.command),
            timed_out: false,
        })
    }
}

async fn send_req(
    app: &Router,
    method: &str,
    uri: &str,
    body: Option<Value>,
) -> (StatusCode, Value) {
    use axum::body::Body;
    use axum::http::{Method, Request};
    use tower::ServiceExt;

    let mut builder = Request::builder()
        .method(method.parse::<Method>().unwrap())
        .uri(uri)
        .header("Authorization", "Bearer tok");
    let req_body = if let Some(v) = body {
        builder = builder.header("Content-Type", "application/json");
        Body::from(v.to_string())
    } else {
        Body::empty()
    };
    let resp = app
        .clone()
        .oneshot(builder.body(req_body).unwrap())
        .await
        .unwrap();
    let status = resp.status();
    let bytes = axum::body::to_bytes(resp.into_body(), 10 * 1024 * 1024)
        .await
        .unwrap();
    let val = serde_json::from_slice(&bytes).unwrap_or(Value::Null);
    (status, val)
}

#[tokio::test]
async fn workenv_rootfs_hostfs_and_privileged_tracks_alignment_e2e() {
    let base = std::env::temp_dir().join(format!("mio_we_align_{}", uuid::Uuid::new_v4()));
    let custom_default_dir = base.join("android_shared_Mio");
    std::fs::create_dir_all(&custom_default_dir).unwrap();

    let installed_rootfs = Arc::new(Mutex::new(HashMap::new()));
    let called_tracks = Arc::new(Mutex::new(Vec::new()));
    let adapters = PlatformAdapters {
        platform_name: "android".into(),
        linux_env: Some(Arc::new(MockContainerLinuxEnv {
            installed_rootfs: Arc::clone(&installed_rootfs),
        })),
        host_fs: Some(Arc::new(MockAndroidHostFs {
            default_dir: custom_default_dir.clone(),
        })),
        sandbox_executor: Some(Arc::new(MockPrivilegedSandbox {
            called_tracks: Arc::clone(&called_tracks),
        })),
        ..PlatformAdapters::default()
    };

    let data_dir = base.join("data");
    std::fs::create_dir_all(&data_dir).unwrap();
    let kernel = AgentKernel::with_adapters(
        mio_db::MioDb::open_in_memory().unwrap(),
        data_dir.clone(),
        adapters,
    );
    assert_eq!(kernel.workspaces().default_dir(), custom_default_dir.as_path());

    let state = Arc::new(AppState {
        node_id: "android-align-node".into(),
        node_name: "AndroidAlign".into(),
        auth: ServerAuth::new("tok"),
        kernel: kernel.clone(),
        event_bus: ServerEventBus::new(),
    });
    let app = build_router(state);

    // ── 1. 容器未安装时文件列表 404、统计为 0，绝不回落空 files/ ──
    let (st, created) = send_req(&app, "POST", "/api/v1/workenvs", Some(json!({ "name": "alpine" }))).await;
    assert_eq!(st, StatusCode::CREATED);
    let env_id = created["id"].as_str().unwrap().to_string();
    assert_eq!(created["kind"], "ANDROID_PROOT");
    assert!(!data_dir.join("workenv/envs").join(&env_id).join("files").exists());

    let (st, _) = send_req(&app, "GET", &format!("/api/v1/workenvs/{env_id}/files"), None).await;
    assert_eq!(st, StatusCode::NOT_FOUND);
    let (st, stats) = send_req(&app, "GET", &format!("/api/v1/workenvs/{env_id}/stats"), None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(stats["fileCount"], 0);

    // 模拟安装容器落盘到 envs/<id>/rootfs/，验证文件列表、读取、统计均指向 rootfs/
    let rootfs_dir = data_dir.join("workenv/envs").join(&env_id).join("rootfs");
    std::fs::create_dir_all(rootfs_dir.join("etc")).unwrap();
    std::fs::write(rootfs_dir.join("etc/os-release"), "NAME=\"Alpine Linux\"\n").unwrap();
    installed_rootfs
        .lock()
        .unwrap()
        .insert(env_id.clone(), rootfs_dir.clone());

    let (st, entries) = send_req(&app, "GET", &format!("/api/v1/workenvs/{env_id}/files"), None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(entries.as_array().unwrap()[0]["name"], "etc");

    let (st, text) = send_req(
        &app,
        "GET",
        &format!("/api/v1/workenvs/{env_id}/files/text?path=etc/os-release"),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert!(text["text"].as_str().unwrap().contains("Alpine Linux"));

    let (st, stats) = send_req(&app, "GET", &format!("/api/v1/workenvs/{env_id}/stats"), None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(stats["fileCount"], 1);

    // ── 2. /api/v1/workenvs/fs/* 经 HostFsBackend 透传 Android 根目录 ──
    let (st, roots) = send_req(&app, "GET", "/api/v1/workenvs/fs/roots", None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(roots["osName"], "Android");
    assert!(roots["roots"]
        .as_array()
        .unwrap()
        .iter()
        .any(|r| r["id"] == "android_storage"));

    let (st, listing) = send_req(
        &app,
        "GET",
        "/api/v1/workenvs/fs/dirs?path=/storage/emulated/0",
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(listing["entries"][0]["name"], "Projects");

    let (st, mk) = send_req(
        &app,
        "POST",
        "/api/v1/workenvs/fs/mkdir",
        Some(json!({ "workenvId": "", "parentPath": "/storage/emulated/0", "name": "Demo" })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(mk["value"], "/storage/emulated/0/Demo");

    // ── 3. WorkEnvShellTool 未绑 workenvId 调 target="container" 报错 + adb/root 特权轨 + 严格沙箱禁绕过 ──
    let pm = Arc::new(ProcessManager::with_sandbox_executor(Some(Arc::new(
        MockPrivilegedSandbox {
            called_tracks: Arc::clone(&called_tracks),
        },
    ))));
    let shell_tool = WorkEnvShellTool { manager: pm };

    let unbound_ctx = ToolCallContext {
        session_id: "s1".into(),
        call_id: "c1".into(),
        workspace_root: custom_default_dir.clone(),
        workenv_id: None,
        sandbox_mode: SandboxMode::Off,
        ..ToolCallContext::default()
    };
    let mut c_args = Map::new();
    c_args.insert("command".into(), json!("uname -a"));
    c_args.insert("target".into(), json!("container"));
    let res = shell_tool.invoke(&c_args, &unbound_ctx).await;
    assert!(res.is_error);
    assert!(res.text.contains("当前会话未绑定工作环境（容器）"));
    assert!(called_tracks.lock().unwrap().is_empty(), "must fail before touching container executor");

    for track in ["adb", "root"] {
        let mut p_args = Map::new();
        p_args.insert("command".into(), json!("id"));
        p_args.insert("target".into(), json!(track));
        let res = shell_tool.invoke(&p_args, &unbound_ctx).await;
        assert!(!res.is_error, "track {track} failed: {}", res.text);
        assert!(res.text.contains(&format!("ran[{track}]:id")));
    }

    let strict_ctx = ToolCallContext {
        sandbox_mode: SandboxMode::Strict,
        ..unbound_ctx.clone()
    };
    let mut bypass_args = Map::new();
    bypass_args.insert("command".into(), json!("id"));
    bypass_args.insert("target".into(), json!("root"));
    let res = shell_tool.invoke(&bypass_args, &strict_ctx).await;
    assert!(res.is_error);
    assert_eq!(called_tracks.lock().unwrap().last().unwrap(), "sandbox");

    // ── 4. 验证 runner：工作区目录优先于 workenv.host_path，且 nativeShell=false 不再误拦 workenv_shell ──
    let ws_dir = base.join("real_project_ws");
    let env_host_dir = base.join("other_workenv_host");
    std::fs::create_dir_all(&ws_dir).unwrap();
    std::fs::create_dir_all(&env_host_dir).unwrap();
    std::fs::write(ws_dir.join("MARKER_WS.txt"), "from-workspace").unwrap();

    // 起一个极简 Mock OpenAI SSE 服务：第 1 轮调 workenv_shell 读取当前目录标记文件，第 2 轮把工具输出原样答复
    let step_counter = Arc::new(std::sync::atomic::AtomicUsize::new(0));
    let sc = Arc::clone(&step_counter);
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let mock_addr = listener.local_addr().unwrap();
    let mock_llm = Router::new().route(
        "/v1/chat/completions",
        post(move |body: String| {
            let sc = Arc::clone(&sc);
            async move {
                let n = sc.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
                let sse = if n == 0 {
                    let cmd = if cfg!(target_os = "windows") {
                        "Get-Content MARKER_WS.txt"
                    } else {
                        "cat MARKER_WS.txt"
                    };
                    let args_str = serde_json::to_string(&json!({ "command": cmd })).unwrap();
                    let chunk = json!({
                        "id": "c1",
                        "choices": [{
                            "delta": {
                                "tool_calls": [{
                                    "index": 0,
                                    "id": "tc-1",
                                    "type": "function",
                                    "function": { "name": "workenv_shell", "arguments": args_str }
                                }]
                            },
                            "finish_reason": "tool_calls"
                        }]
                    });
                    format!("data: {chunk}\n\ndata: [DONE]\n\n")
                } else {
                    let ok = body.contains("from-workspace");
                    let reply = if ok { "WORKSPACE_WINS_AND_SHELL_OK" } else { "FAILED_MARKER" };
                    let chunk = json!({
                        "id": "c2",
                        "choices": [{ "delta": { "content": reply }, "finish_reason": "stop" }]
                    });
                    format!("data: {chunk}\n\ndata: [DONE]\n\n")
                };
                ([("content-type", "text/event-stream")], sse)
            }
        }),
    );
    let llm_task = tokio::spawn(async move {
        axum::serve(listener, mock_llm).await.unwrap();
    });

    let (st, r) = send_req(
        &app,
        "PUT",
        "/api/v1/providers/p-mock",
        Some(json!({
            "id": "p-mock",
            "name": "Mock",
            "type": "OpenAI",
            "baseUrl": format!("http://{mock_addr}/v1"),
            "apiKey": "sk-test",
            "path": "/chat/completions",
            "enabled": true
        })),
    )
    .await;
    assert!(st.is_success(), "put provider failed: {st} {r}");
    let (st, r) = send_req(
        &app,
        "PUT",
        "/api/v1/models/m-mock",
        Some(json!({
            "id": "m-mock",
            "providerId": "p-mock",
            "wireId": "mock-1",
            "name": "Mock 1",
            "type": "CHAT"
        })),
    )
    .await;
    assert!(st.is_success(), "put model failed: {st} {r}");
    let (st, ws_created) = send_req(
        &app,
        "POST",
        "/api/v1/workspaces",
        Some(json!({ "name": "MyProj", "path": ws_dir.to_string_lossy() })),
    )
    .await;
    assert!(st.is_success(), "create workspace failed: {st} {ws_created}");
    let ws_id = ws_created["id"].as_str().unwrap().to_string();

    let (st, host_env) = send_req(
        &app,
        "POST",
        "/api/v1/workenvs/host",
        Some(json!({
            "name": "OtherHost",
            "hostPath": env_host_dir.to_string_lossy(),
            "directAccess": false
        })),
    )
    .await;
    assert!(st.is_success(), "create host workenv failed: {st} {host_env}");
    let host_env_id = host_env["id"].as_str().unwrap().to_string();
    // 刻意写入废弃的 nativeShell=false，验证不再阻断 workenv_shell
    let (_, _) = send_req(
        &app,
        "PUT",
        &format!("/api/v1/workenvs/{host_env_id}/extension"),
        Some(json!({ "global": false, "nativeShell": false })),
    )
    .await;

    let sid = "sess-ws-precedence";
    let (_, _) = send_req(
        &app,
        "PUT",
        &format!("/api/v1/sessions/{sid}"),
        Some(json!({
            "id": sid,
            "title": "ws-precedence",
            "assistantId": "",
            "createdAt": 1,
            "updatedAt": 1
        })),
    )
    .await;
    let (_, _) = send_req(
        &app,
        "PUT",
        &format!("/api/v1/sessions/{sid}/config"),
        Some(json!({
            "chatModelId": "m-mock",
            "workspaceId": ws_id,
            "workenvId": host_env_id,
            "localTools": ["workenv_shell"]
        })),
    )
    .await;
    kernel
        .interactions()
        .set_permission_direct(sid, mio_model::SessionPermission::Full);

    let (st, send_resp) = send_req(
        &app,
        "POST",
        "/api/v1/sessions/send",
        Some(json!({
            "sessionId": sid,
            "parts": [{ "type": "text", "content": "read marker" }]
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK, "send_resp={send_resp}");
    assert_eq!(send_resp["accepted"], true, "send_resp={send_resp}");

    let mut found_ok = false;
    let mut last_tl = Value::Null;
    for _ in 0..80 {
        tokio::time::sleep(std::time::Duration::from_millis(50)).await;
        let (_, tl) = send_req(&app, "GET", &format!("/api/v1/sessions/{sid}/messages"), None).await;
        if tl.to_string().contains("WORKSPACE_WINS_AND_SHELL_OK") {
            found_ok = true;
            break;
        }
        last_tl = tl;
    }
    let (_, snap) = send_req(&app, "GET", &format!("/api/v1/sessions/{sid}/snapshot"), None).await;
    llm_task.abort();
    assert!(found_ok, "workspace precedence or workenv_shell execution failed; snap={snap}; tl={last_tl}");
    let _ = std::fs::remove_dir_all(&base);
}

#[tokio::test]
async fn rename_workenv_and_workspace_blank_name_returns_400_instead_of_500() {
    let base = std::env::temp_dir().join(format!("mio_rename_400_{}", uuid::Uuid::new_v4()));
    let data_dir = base.join("data");
    let ws_dir = base.join("ws_dir");
    std::fs::create_dir_all(&data_dir).unwrap();
    std::fs::create_dir_all(&ws_dir).unwrap();

    let db = mio_db::MioDb::open_in_memory().unwrap();
    let kernel = AgentKernel::with_data_dir(db, data_dir);
    let state = Arc::new(AppState {
        node_id: "node-rename".into(),
        node_name: "RenameTest".into(),
        auth: ServerAuth::new("tok"),
        kernel,
        event_bus: ServerEventBus::new(),
    });
    let app = build_router(state);

    // 1. 创建 WorkEnv 并验证空名/纯空白名 PATCH /workenvs/{id}/name 必返 400（严禁 500）
    let (st, created_we) = send_req(
        &app,
        "POST",
        "/api/v1/workenvs",
        Some(json!({ "name": "EnvAlpha" })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED, "created_we={created_we}");
    let we_id = created_we["id"].as_str().unwrap().to_string();

    for bad_name in ["", "   \t\n  "] {
        let (st, err_body) = send_req(
            &app,
            "PATCH",
            &format!("/api/v1/workenvs/{we_id}/name"),
            Some(json!({ "name": bad_name })),
        )
        .await;
        assert_eq!(
            st,
            StatusCode::BAD_REQUEST,
            "blank workenv rename {bad_name:?} must return 400, got {st} body={err_body}"
        );
        assert_eq!(err_body["code"], "BAD_REQUEST");
    }

    // 正例：合法名称正常改名并落盘
    let (st, ok_body) = send_req(
        &app,
        "PATCH",
        &format!("/api/v1/workenvs/{we_id}/name"),
        Some(json!({ "name": "  EnvBeta  " })),
    )
    .await;
    assert_eq!(st, StatusCode::OK, "ok_body={ok_body}");
    assert_eq!(ok_body["ok"], true);
    let (st, fetched_we) = send_req(&app, "GET", &format!("/api/v1/workenvs/{we_id}"), None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(fetched_we["name"], "EnvBeta");

    // 2. 创建 Workspace 并验证空名/纯空白名 PATCH /workspaces/{id}/name 必返 400（严禁 500）
    let (st, created_ws) = send_req(
        &app,
        "POST",
        "/api/v1/workspaces",
        Some(json!({
            "name": "WsAlpha",
            "path": ws_dir.to_string_lossy()
        })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED, "created_ws={created_ws}");
    let ws_id = created_ws["id"].as_str().unwrap().to_string();

    for bad_name in ["", "   "] {
        let (st, err_body) = send_req(
            &app,
            "PATCH",
            &format!("/api/v1/workspaces/{ws_id}/name"),
            Some(json!({ "name": bad_name })),
        )
        .await;
        assert_eq!(
            st,
            StatusCode::BAD_REQUEST,
            "blank workspace rename {bad_name:?} must return 400, got {st} body={err_body}"
        );
        assert_eq!(err_body["code"], "BAD_REQUEST");
    }

    // 正例：合法名称正常改名并落盘
    let (st, ok_body) = send_req(
        &app,
        "PATCH",
        &format!("/api/v1/workspaces/{ws_id}/name"),
        Some(json!({ "name": "  WsBeta  " })),
    )
    .await;
    assert_eq!(st, StatusCode::OK, "ok_body={ok_body}");
    assert_eq!(ok_body["ok"], true);
    let (st, fetched_ws) = send_req(&app, "GET", &format!("/api/v1/workspaces/{ws_id}"), None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(fetched_ws["name"], "WsBeta");

    let _ = std::fs::remove_dir_all(&base);
}
