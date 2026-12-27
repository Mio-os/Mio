use async_trait::async_trait;
use mio_model::SandboxMode;
use mio_tools::device::{
    DeviceAppEntry, DeviceBackend, DeviceCapabilities, DeviceFindOutcome, DeviceForegroundApp,
    DeviceScreenshot, DeviceShellResult,
};
use mio_tools::device_tools::register_device_tools;
use mio_tools::platform::{PrivilegedDirEntry, PrivilegedFileBackend};
use mio_tools::present_tool::PresentTool;
use mio_tools::registry::{validate_known_args, Tool, ToolCallContext, ToolRegistry};
use mio_tools::sandbox::{SandboxError, SandboxExecSpec, SandboxExecutor, SandboxSpawned};
use mio_tools::{
    ProcessManager, WorkEnvDeleteFileTool, WorkEnvGlobTool, WorkEnvMoveFileTool, WorkEnvShellTool,
    WorkEnvWriteFileTool,
};
use serde_json::{json, Map, Value};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::Arc;

fn obj(v: Value) -> Map<String, Value> {
    v.as_object().cloned().unwrap_or_default()
}

struct StandardAllFilesFs {
    allowed: Vec<PathBuf>,
}

#[async_trait]
impl PrivilegedFileBackend for StandardAllFilesFs {
    fn is_active(&self) -> bool {
        false
    }
    fn allowed_host_roots(&self) -> Vec<PathBuf> {
        self.allowed.clone()
    }
    async fn list_dir(&self, _: &str, _: usize) -> Result<Vec<PrivilegedDirEntry>, String> {
        Err("inactive".into())
    }
    async fn read_bytes(&self, _: &str, _: usize) -> Result<(Vec<u8>, u64), String> {
        Err("inactive".into())
    }
    async fn write_bytes(&self, _: &str, _: &[u8]) -> Result<(), String> {
        Err("inactive".into())
    }
    async fn delete_path(&self, _: &str) -> Result<(), String> {
        Err("inactive".into())
    }
    async fn move_path(&self, _: &str, _: &str) -> Result<(), String> {
        Err("inactive".into())
    }
}

fn create_dir_link(link: &Path, target: &Path) -> bool {
    #[cfg(unix)]
    {
        std::os::unix::fs::symlink(target, link).is_ok()
    }
    #[cfg(windows)]
    {
        if std::os::windows::fs::symlink_dir(target, link).is_ok() {
            return true;
        }
        std::process::Command::new("cmd")
            .args([
                "/C",
                "mklink",
                "/J",
                &link.to_string_lossy(),
                &target.to_string_lossy(),
            ])
            .output()
            .map(|o| o.status.success())
            .unwrap_or(false)
    }
}

// T1-C1: PresentTool must NOT bypass resolve_tool_path in SandboxMode::Off for abs/file:// paths,
// and MUST accept in-workspace file:// URIs in SandboxMode::Strict.
#[tokio::test]
async fn present_tool_enforces_storage_boundary_in_off_mode_and_file_uri_in_strict() {
    let base = std::env::temp_dir().join(format!("mio-t1c1-{}", uuid::Uuid::new_v4()));
    let shared = base.join("shared");
    let ws = shared.join("Mio");
    let dl = shared.join("Download");
    let outside = base.join("app_private");
    std::fs::create_dir_all(&ws).unwrap();
    std::fs::create_dir_all(&dl).unwrap();
    std::fs::create_dir_all(&outside).unwrap();

    let secret = outside.join("mio.db");
    std::fs::write(&secret, "SECRET_DB").unwrap();
    let in_ws = ws.join("report.txt");
    std::fs::write(&in_ws, "ok ws").unwrap();
    let in_dl = dl.join("deliver.txt");
    std::fs::write(&in_dl, "ok dl").unwrap();

    let escape_link = dl.join("link_private");
    assert!(create_dir_link(&escape_link, &outside));

    let fs_backend = Arc::new(StandardAllFilesFs {
        allowed: vec![shared.clone()],
    });
    let ctx_off = ToolCallContext {
        workspace_root: ws.clone(),
        sandbox_mode: SandboxMode::Off,
        privileged_files: Some(fs_backend.clone()),
        ..ToolCallContext::default()
    };

    // 1. Bare absolute path outside allowed roots must be blocked in Off mode
    let bare_blocked = PresentTool
        .invoke(
            &obj(json!({ "path": secret.to_string_lossy(), "description": "db" })),
            &ctx_off,
        )
        .await;
    assert!(
        bare_blocked.is_error,
        "T1-C1: PresentTool must reject outside abs path in Off mode: {}",
        bare_blocked.text
    );

    // 2. file:// URI outside allowed roots must be blocked in Off mode
    let secret_uri = format!(
        "file:///{}",
        secret.to_string_lossy().replace('\\', "/").trim_start_matches('/')
    );
    let uri_blocked = PresentTool
        .invoke(
            &obj(json!({ "path": secret_uri, "description": "db uri" })),
            &ctx_off,
        )
        .await;
    assert!(
        uri_blocked.is_error,
        "T1-C1: PresentTool must reject outside file:// URI in Off mode: {}",
        uri_blocked.text
    );

    // 3. Symlink under shared storage pointing outside must be blocked in Off mode
    let link_secret = escape_link.join("mio.db");
    let link_blocked = PresentTool
        .invoke(
            &obj(json!({ "path": link_secret.to_string_lossy(), "description": "link" })),
            &ctx_off,
        )
        .await;
    assert!(
        link_blocked.is_error,
        "T1-C1: PresentTool must reject symlink escape in Off mode: {}",
        link_blocked.text
    );

    // 4. Legitimate shared storage file still succeeds in Off mode
    let dl_ok = PresentTool
        .invoke(
            &obj(json!({ "path": in_dl.to_string_lossy(), "description": "dl" })),
            &ctx_off,
        )
        .await;
    assert!(!dl_ok.is_error, "allowed shared file should succeed: {}", dl_ok.text);

    // 5. Strict mode accepts in-workspace file:// URI
    let ctx_strict = ToolCallContext {
        workspace_root: ws.clone(),
        sandbox_mode: SandboxMode::Strict,
        privileged_files: Some(fs_backend),
        ..ToolCallContext::default()
    };
    let ws_uri = format!(
        "file:///{}",
        in_ws.to_string_lossy().replace('\\', "/").trim_start_matches('/')
    );
    let strict_uri_ok = PresentTool
        .invoke(
            &obj(json!({ "path": ws_uri, "description": "ws uri" })),
            &ctx_strict,
        )
        .await;
    assert!(
        !strict_uri_ok.is_error,
        "T1-C1: Strict PresentTool should accept in-ws file:// URI: {}",
        strict_uri_ok.text
    );

    let _ = std::fs::remove_dir_all(&base);
}

// T1-C2: Deleting an absolute symlink path MUST unlink only the symlink and preserve target contents.
#[tokio::test]
async fn delete_absolute_symlink_unlinks_link_without_wiping_target_directory() {
    let base = std::env::temp_dir().join(format!("mio-t1c2-{}", uuid::Uuid::new_v4()));
    let shared = base.join("shared");
    let ws = shared.join("Mio");
    let dl = shared.join("Download");
    let real_dir = dl.join("real_dir");
    std::fs::create_dir_all(&ws).unwrap();
    std::fs::create_dir_all(&real_dir).unwrap();
    let precious = real_dir.join("precious.txt");
    std::fs::write(&precious, "DO_NOT_DELETE").unwrap();

    let alias_dir = dl.join("alias_dir");
    assert!(create_dir_link(&alias_dir, &real_dir));

    let ctx = ToolCallContext {
        workspace_root: ws.clone(),
        sandbox_mode: SandboxMode::Off,
        privileged_files: Some(Arc::new(StandardAllFilesFs {
            allowed: vec![shared.clone()],
        })),
        ..ToolCallContext::default()
    };

    let del = WorkEnvDeleteFileTool
        .invoke(&obj(json!({ "path": alias_dir.to_string_lossy() })), &ctx)
        .await;
    assert!(!del.is_error, "deleting absolute symlink should succeed: {}", del.text);
    assert!(
        std::fs::symlink_metadata(&alias_dir).is_err(),
        "T1-C2: symlink itself must be unlinked"
    );
    assert!(
        precious.is_file(),
        "T1-C2: target directory contents must NOT be deleted when unlinking absolute symlink"
    );

    let _ = std::fs::remove_dir_all(&base);
}

// T1-C5: Nested workspace ancestor delete/move and moving onto a protected root must be rejected.
#[tokio::test]
async fn nested_workspace_ancestor_delete_move_and_dst_root_are_blocked() {
    let base = std::env::temp_dir().join(format!("mio-t1c5-{}", uuid::Uuid::new_v4()));
    let shared = base.join("shared");
    let projects = shared.join("Projects");
    let ws = projects.join("MyApp");
    std::fs::create_dir_all(&ws).unwrap();
    let marker = ws.join("keep.txt");
    std::fs::write(&marker, "keep").unwrap();
    let moved_dst = shared.join("MovedProjects");
    let dummy_file = ws.join("a.txt");
    std::fs::write(&dummy_file, "a").unwrap();

    let ctx = ToolCallContext {
        workspace_root: ws.clone(),
        sandbox_mode: SandboxMode::Off,
        privileged_files: Some(Arc::new(StandardAllFilesFs {
            allowed: vec![shared.clone()],
        })),
        ..ToolCallContext::default()
    };

    let del_anc = WorkEnvDeleteFileTool
        .invoke(&obj(json!({ "path": projects.to_string_lossy() })), &ctx)
        .await;
    assert!(
        del_anc.is_error,
        "T1-C5: deleting ancestor of workspace_root must be blocked: {}",
        del_anc.text
    );
    assert!(marker.is_file(), "workspace must survive ancestor delete attempt");

    let mv_anc = WorkEnvMoveFileTool
        .invoke(
            &obj(json!({
                "source": projects.to_string_lossy(),
                "destination": moved_dst.to_string_lossy()
            })),
            &ctx,
        )
        .await;
    assert!(
        mv_anc.is_error,
        "T1-C5: moving ancestor of workspace_root must be blocked: {}",
        mv_anc.text
    );
    assert!(marker.is_file(), "workspace must survive ancestor move attempt");

    let mv_onto_root = WorkEnvMoveFileTool
        .invoke(
            &obj(json!({
                "source": dummy_file.to_string_lossy(),
                "destination": shared.to_string_lossy()
            })),
            &ctx,
        )
        .await;
    assert!(
        mv_onto_root.is_error && mv_onto_root.text.contains("禁止移动"),
        "T1-C5: moving onto protected root must be blocked by root guard: {}",
        mv_onto_root.text
    );

    let _ = std::fs::remove_dir_all(&base);
}

// T1-I1: Dangling symlink AT allowed_host_root itself must fail closed.
#[tokio::test]
async fn dangling_symlink_at_allowed_root_itself_fails_closed() {
    let base = std::env::temp_dir().join(format!("mio-t1i1-{}", uuid::Uuid::new_v4()));
    let ws = base.join("ws");
    let outside = base.join("outside");
    std::fs::create_dir_all(&ws).unwrap();
    std::fs::create_dir_all(&outside).unwrap();

    let dangling_root = base.join("dangling_shared");
    assert!(create_dir_link(&dangling_root, &outside));
    std::fs::remove_dir_all(&outside).unwrap();

    let ctx = ToolCallContext {
        workspace_root: ws.clone(),
        sandbox_mode: SandboxMode::Off,
        privileged_files: Some(Arc::new(StandardAllFilesFs {
            allowed: vec![dangling_root.clone()],
        })),
        ..ToolCallContext::default()
    };

    let target = dangling_root.join("pwn.txt");
    let res = WorkEnvWriteFileTool
        .invoke(
            &obj(json!({ "path": target.to_string_lossy(), "content": "pwn" })),
            &ctx,
        )
        .await;
    assert!(
        res.is_error,
        "T1-I1: writing under dangling allowed_host_root must fail closed: {}",
        res.text
    );
    assert!(!outside.exists(), "must never create outside dir via dangling root");
    let _ = std::fs::remove_dir_all(&base);
}

// T1-I3 & T1-C4 (Rust): Pre-approval rejection of unpermitted shell target, no false desktop [root],
// and DeviceAdbShellTool live re-check + Strict sandbox block.
#[tokio::test]
async fn shell_target_blocked_before_approval_and_device_adb_shell_rechecks_capability_and_strict() {
    struct StandardOnlyExec;
    #[async_trait]
    impl SandboxExecutor for StandardOnlyExec {
        fn backend_name(&self) -> &str { "android-proot" }
        fn is_ready(&self) -> bool { false }
        fn allowed_shell_targets(&self) -> Option<Vec<&'static str>> {
            Some(vec!["auto", "native"])
        }
        async fn spawn_sandboxed(&self, _: &SandboxExecSpec) -> Result<SandboxSpawned, SandboxError> {
            Err(SandboxError::BackendUnavailable { backend: "android-proot".into(), reason: "off".into() })
        }
    }

    let android_shell = WorkEnvShellTool {
        manager: Arc::new(ProcessManager::with_sandbox_executor(Some(Arc::new(StandardOnlyExec)))),
    };
    let adb_args = obj(json!({ "command": "id", "target": "adb" }));
    assert!(
        validate_known_args(&android_shell, &adb_args).is_err(),
        "T1-I3: unpermitted target='adb' must be rejected in validate_known_args BEFORE approval dialog"
    );

    let desktop_shell = WorkEnvShellTool {
        manager: Arc::new(ProcessManager::new()),
    };
    let root_args = obj(json!({ "command": "id", "target": "root" }));
    assert!(
        !desktop_shell.approval_display(&root_args).contains("[root]"),
        "T1-I3: desktop approval_display must not show false [root] prefix"
    );
    assert!(
        validate_known_args(&desktop_shell, &root_args).is_err(),
        "T1-I3: desktop validate_known_args must reject unsupported target='root'"
    );

    struct ToggleDevice {
        adb: AtomicBool,
        adb_calls: AtomicUsize,
    }
    #[async_trait]
    impl DeviceBackend for ToggleDevice {
        fn capabilities(&self) -> DeviceCapabilities {
            DeviceCapabilities {
                platform_name: "Android".into(),
                headless: false,
                supports_ui_tree: true,
                supports_screenshot: true,
                supports_notifications: true,
                supports_adb_shell: self.adb.load(Ordering::SeqCst),
                supports_right_click: false,
                supports_hotkeys: false,
            }
        }
        async fn dump_ui(&self, _: bool) -> Result<String, String> { Ok("<ui/>".into()) }
        async fn find_elements(&self, _: Option<&str>, _: Option<&str>, _: Option<&str>, _: bool, _: usize) -> Result<DeviceFindOutcome, String> { Ok(DeviceFindOutcome::default()) }
        async fn click_element(&self, _: Option<&str>, _: Option<&str>, _: Option<&str>, _: bool) -> Result<String, String> { Ok("ok".into()) }
        async fn screenshot(&self) -> Result<DeviceScreenshot, String> { Err("no".into()) }
        async fn tap(&self, _: i32, _: i32, _: &str, _: bool) -> Result<String, String> { Ok("ok".into()) }
        async fn long_press(&self, _: i32, _: i32, _: u64) -> Result<String, String> { Ok("ok".into()) }
        async fn swipe(&self, _: &str, _: f64) -> Result<String, String> { Ok("ok".into()) }
        async fn system_action(&self, _: &str, _: Option<&str>) -> Result<String, String> { Ok("ok".into()) }
        async fn input_text(&self, _: &str, _: Option<&str>, _: Option<&str>, _: Option<&str>) -> Result<String, String> { Ok("ok".into()) }
        async fn scroll_to_element(&self, _: &str, _: Option<&str>, _: Option<&str>, _: &str, _: usize) -> Result<String, String> { Ok("ok".into()) }
        async fn get_current_app(&self) -> Result<DeviceForegroundApp, String> {
            Ok(DeviceForegroundApp { app_id: "a".into(), activity_or_process: "b".into(), window_title: String::new() })
        }
        async fn list_apps(&self, _: Option<&str>, _: usize) -> Result<Vec<DeviceAppEntry>, String> { Ok(vec![]) }
        async fn get_app_info(&self, _: &str) -> Result<String, String> { Ok("ok".into()) }
        async fn launch_app(&self, _: &str) -> Result<String, String> { Ok("ok".into()) }
        async fn open_url(&self, _: &str) -> Result<String, String> { Ok("ok".into()) }
        async fn clipboard_get(&self) -> Result<Option<String>, String> { Ok(None) }
        async fn clipboard_set(&self, _: &str) -> Result<String, String> { Ok("ok".into()) }
        async fn wait_for(&self, _: Option<&str>, _: Option<&str>, _: Option<u64>, _: u64) -> Result<String, String> { Ok("ok".into()) }
        async fn run_adb_shell(&self, _: &str, _: u64) -> Result<DeviceShellResult, String> {
            self.adb_calls.fetch_add(1, Ordering::SeqCst);
            Ok(DeviceShellResult { exit_code: 0, output: "uid=0".into() })
        }
    }

    let dev = Arc::new(ToggleDevice {
        adb: AtomicBool::new(true),
        adb_calls: AtomicUsize::new(0),
    });
    let mut reg = ToolRegistry::new();
    register_device_tools(&mut reg, dev.clone());
    let adb_tool = reg.get("device_adb_shell").expect("registered when adb=true");

    // Strict sandbox must block device_adb_shell even when adb=true
    let strict_ctx = ToolCallContext {
        sandbox_mode: SandboxMode::Strict,
        ..ToolCallContext::default()
    };
    let strict_res = adb_tool
        .invoke(&obj(json!({ "command": "id" })), &strict_ctx)
        .await;
    assert!(
        strict_res.is_error,
        "T1-C4: device_adb_shell must be blocked in Strict sandbox: {}",
        strict_res.text
    );

    // Revoking adb after tool handle was acquired must fail closed on invoke (TOCTOU defense)
    dev.adb.store(false, Ordering::SeqCst);
    let revoked_res = adb_tool
        .invoke(&obj(json!({ "command": "id" })), &ToolCallContext::default())
        .await;
    assert!(
        revoked_res.is_error,
        "T1-I3: device_adb_shell must re-check supports_adb_shell at invoke time: {}",
        revoked_res.text
    );
    assert_eq!(dev.adb_calls.load(Ordering::SeqCst), 0);
}

// T1-I4: Glob must normalize ./, leading /, \, and single * must NOT cross directory boundaries.
#[tokio::test]
async fn glob_normalizes_dot_slash_backslash_and_respects_literal_separator() {
    let base = std::env::temp_dir().join(format!("mio-t1i4-{}", uuid::Uuid::new_v4()));
    let shared = base.join("shared");
    let ws = shared.join("Mio");
    let dl = shared.join("Download");
    std::fs::create_dir_all(&ws).unwrap();
    std::fs::create_dir_all(dl.join("sub").join("nested")).unwrap();
    std::fs::write(dl.join("sub").join("a.txt"), "a").unwrap();
    std::fs::write(dl.join("sub").join("nested").join("deep.txt"), "deep").unwrap();

    let ctx = ToolCallContext {
        workspace_root: ws.clone(),
        sandbox_mode: SandboxMode::Off,
        privileged_files: Some(Arc::new(StandardAllFilesFs {
            allowed: vec![shared.clone()],
        })),
        ..ToolCallContext::default()
    };

    for pat in ["sub/*.txt", "./sub/*.txt", "sub\\*.txt"] {
        let res = WorkEnvGlobTool
            .invoke(
                &obj(json!({ "path": dl.to_string_lossy(), "pattern": pat })),
                &ctx,
            )
            .await;
        assert!(!res.is_error, "pattern {pat} errored: {}", res.text);
        assert!(
            res.text.contains("a.txt"),
            "T1-I4: pattern `{pat}` should match sub/a.txt: {}",
            res.text
        );
        assert!(
            !res.text.contains("deep.txt"),
            "T1-I4: single `*` in `{pat}` must NOT cross directory boundary to deep.txt: {}",
            res.text
        );
    }

    let _ = std::fs::remove_dir_all(&base);
}
