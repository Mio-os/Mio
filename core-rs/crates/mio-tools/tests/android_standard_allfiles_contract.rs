//! Android 标准档（仅授「所有文件访问」、无 ADB/Root）全工具契约与安全围栏回归测试：
//! - 覆盖 9 件 `workenv_*` 工具 + `present` 在共享存储下的真实端到端行为；
//! - 覆盖悬空符号链接/Junction 逃逸（Critical #1）、带 `/` glob 在共享存储下匹配（Critical #2）、
//!   动态根目录防删防移（Important #5）、严格沙箱下工作区绝对路径（Important #7）、
//!   未列举系统根路径拦截（Important #8）、真实 `cwd` 执行与禁用 ADB 审批拦截（Important #6）、
//!   以及 `device_adb_shell` / `via_adb` 在目录、揭示与直调层全链路收口（Important #9）。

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
use mio_tools::sandbox::{PrivilegedExecOutcome, SandboxError, SandboxExecSpec, SandboxExecutor, SandboxSpawned};
use mio_tools::{
    ProcessManager, WorkEnvApplyPatchTool, WorkEnvDeleteFileTool, WorkEnvEditFileTool,
    WorkEnvGlobTool, WorkEnvGrepTool, WorkEnvListFilesTool, WorkEnvMoveFileTool,
    WorkEnvReadFileTool, WorkEnvShellTool, WorkEnvWriteFileTool,
};
use serde_json::{json, Map, Value};
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::Arc;

struct StandardAllFilesFs {
    roots: Vec<PathBuf>,
    priv_calls: AtomicUsize,
}

impl StandardAllFilesFs {
    fn new(roots: Vec<PathBuf>) -> Self {
        Self {
            roots,
            priv_calls: AtomicUsize::new(0),
        }
    }
}

#[async_trait]
impl PrivilegedFileBackend for StandardAllFilesFs {
    fn is_active(&self) -> bool {
        false
    }
    fn allowed_host_roots(&self) -> Vec<PathBuf> {
        self.roots.clone()
    }
    async fn list_dir(&self, _: &str, _: usize) -> Result<Vec<PrivilegedDirEntry>, String> {
        self.priv_calls.fetch_add(1, Ordering::SeqCst);
        Err("STANDARD tier must never call privileged bridge".into())
    }
    async fn read_bytes(&self, _: &str, _: usize) -> Result<(Vec<u8>, u64), String> {
        self.priv_calls.fetch_add(1, Ordering::SeqCst);
        Err("STANDARD tier must never call privileged bridge".into())
    }
    async fn write_bytes(&self, _: &str, _: &[u8]) -> Result<(), String> {
        self.priv_calls.fetch_add(1, Ordering::SeqCst);
        Err("STANDARD tier must never call privileged bridge".into())
    }
    async fn delete_path(&self, _: &str) -> Result<(), String> {
        self.priv_calls.fetch_add(1, Ordering::SeqCst);
        Err("STANDARD tier must never call privileged bridge".into())
    }
    async fn move_path(&self, _: &str, _: &str) -> Result<(), String> {
        self.priv_calls.fetch_add(1, Ordering::SeqCst);
        Err("STANDARD tier must never call privileged bridge".into())
    }
}

fn obj(v: Value) -> Map<String, Value> {
    v.as_object().unwrap().clone()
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

#[tokio::test]
async fn all_9_workenv_tools_and_present_work_in_shared_storage_and_enforce_boundaries() {
    let base = std::env::temp_dir().join(format!("mio-std-all9-{}", uuid::Uuid::new_v4()));
    let shared = base.join("shared_storage");
    let ws = shared.join("Mio");
    let dl = shared.join("Download");
    let dl_sub = dl.join("sub");
    let outside = base.join("system_app");
    std::fs::create_dir_all(&ws).unwrap();
    std::fs::create_dir_all(&dl_sub).unwrap();
    std::fs::create_dir_all(&outside).unwrap();
    std::fs::write(ws.join("in_ws.txt"), "inside_workspace").unwrap();
    std::fs::write(ws.join("to_move.txt"), "move_me").unwrap();
    std::fs::write(dl_sub.join("a.txt"), "alpha_needle\n").unwrap();
    std::fs::write(outside.join("secret.apk"), "restricted").unwrap();

    let fs_backend = Arc::new(StandardAllFilesFs::new(vec![shared.clone()]));
    let ctx_off = ToolCallContext {
        workspace_root: ws.clone(),
        sandbox_mode: SandboxMode::Off,
        privileged_files: Some(fs_backend.clone()),
        ..ToolCallContext::default()
    };

    // 1. list: 工作区外共享存储目录可读，且不泄漏 Windows `//?/` 原始前缀
    let listed = WorkEnvListFilesTool
        .invoke(&obj(json!({ "path": dl.to_string_lossy() })), &ctx_off)
        .await;
    assert!(!listed.is_error, "list failed: {}", listed.text);
    assert!(listed.text.contains("sub/"), "got: {}", listed.text);
    assert!(!listed.text.contains("//?/"), "must strip verbatim prefix: {}", listed.text);

    // 工作区内绝对路径 list 应正确去前缀为相对路径
    let ws_listed = WorkEnvListFilesTool
        .invoke(&obj(json!({ "path": ws.to_string_lossy() })), &ctx_off)
        .await;
    assert!(!ws_listed.is_error, "ws list failed: {}", ws_listed.text);
    assert!(ws_listed.text.contains("in_ws.txt") && !ws_listed.text.contains("//?/"));

    // 2. read / write / edit
    let read_a = WorkEnvReadFileTool
        .invoke(&obj(json!({ "path": dl_sub.join("a.txt").to_string_lossy() })), &ctx_off)
        .await;
    assert!(!read_a.is_error && read_a.text.contains("alpha_needle"));

    let b_path = dl_sub.join("b.txt");
    let wrote_b = WorkEnvWriteFileTool
        .invoke(&obj(json!({ "path": b_path.to_string_lossy(), "content": "line1\nneedle_beta\n" })), &ctx_off)
        .await;
    assert!(!wrote_b.is_error, "write failed: {}", wrote_b.text);
    assert!(b_path.is_file());

    let edited_b = WorkEnvEditFileTool
        .invoke(
            &obj(json!({
                "path": b_path.to_string_lossy(),
                "old_string": "needle_beta",
                "new_string": "needle_edited"
            })),
            &ctx_off,
        )
        .await;
    assert!(!edited_b.is_error, "edit failed: {}", edited_b.text);

    // 3. Critical #2: 带 `/` 的 glob 在共享存储下（workenv_glob & workenv_grep）不得返回 0 命中
    let glob_res = WorkEnvGlobTool
        .invoke(
            &obj(json!({ "path": dl.to_string_lossy(), "pattern": "sub/*.txt" })),
            &ctx_off,
        )
        .await;
    assert!(!glob_res.is_error, "glob failed: {}", glob_res.text);
    assert!(glob_res.text.contains("a.txt") && glob_res.text.contains("b.txt"), "glob got: {}", glob_res.text);
    assert!(!glob_res.text.contains("//?/"), "glob leaked verbatim prefix: {}", glob_res.text);

    let grep_res = WorkEnvGrepTool
        .invoke(
            &obj(json!({
                "path": dl.to_string_lossy(),
                "pattern": "needle_edited",
                "glob": "sub/*.txt"
            })),
            &ctx_off,
        )
        .await;
    assert!(!grep_res.is_error, "grep failed: {}", grep_res.text);
    assert!(grep_res.text.contains("needle_edited"), "grep got: {}", grep_res.text);

    // 4. apply_patch
    let patch_text = format!(
        "*** Begin Patch\n*** Update File: {}\n@@\n line1\n-needle_edited\n+needle_patched\n*** End Patch",
        b_path.to_string_lossy()
    );
    let patched = WorkEnvApplyPatchTool
        .invoke(&obj(json!({ "patch": patch_text })), &ctx_off)
        .await;
    assert!(!patched.is_error, "patch failed: {}", patched.text);
    assert!(std::fs::read_to_string(&b_path).unwrap().contains("needle_patched"));

    // 5. move: 工作区 ↔ 共享存储可移动；但严禁移动工作区根或共享存储根
    let moved_dst = dl.join("moved.txt");
    let moved = WorkEnvMoveFileTool
        .invoke(
            &obj(json!({
                "source": "to_move.txt",
                "destination": moved_dst.to_string_lossy()
            })),
            &ctx_off,
        )
        .await;
    assert!(!moved.is_error, "move failed: {}", moved.text);
    assert_eq!(std::fs::read_to_string(&moved_dst).unwrap(), "move_me");

    let move_ws_root = WorkEnvMoveFileTool
        .invoke(
            &obj(json!({
                "source": ws.to_string_lossy(),
                "destination": dl.join("stolen_ws").to_string_lossy()
            })),
            &ctx_off,
        )
        .await;
    assert!(move_ws_root.is_error, "moving workspace root must be rejected");
    assert!(ws.is_dir());

    let move_shared_root = WorkEnvMoveFileTool
        .invoke(
            &obj(json!({
                "source": shared.to_string_lossy(),
                "destination": dl.join("stolen_shared").to_string_lossy()
            })),
            &ctx_off,
        )
        .await;
    assert!(move_shared_root.is_error, "moving allowed_host_root must be rejected");

    // 6. delete: 严禁删除动态 allowed_host_root（共享存储根），普通子文件可删
    let del_shared_root = WorkEnvDeleteFileTool
        .invoke(&obj(json!({ "path": shared.to_string_lossy() })), &ctx_off)
        .await;
    assert!(del_shared_root.is_error, "deleting allowed_host_root must be rejected");
    assert!(shared.is_dir());

    let del_moved = WorkEnvDeleteFileTool
        .invoke(&obj(json!({ "path": moved_dst.to_string_lossy() })), &ctx_off)
        .await;
    assert!(!del_moved.is_error && !moved_dst.exists());

    // 7. Important #8: 未在白名单内的 Unix 系统根路径（如 /private/etc/passwd、/cache/bad.txt）严禁静默落盘工作区
    for bad in ["/private/etc/passwd", "/cache/bad.txt", "/data/app/nope.txt"] {
        let denied = WorkEnvWriteFileTool
            .invoke(&obj(json!({ "path": bad, "content": "nope" })), &ctx_off)
            .await;
        assert!(denied.is_error, "must reject unlisted abs path {bad}");
    }
    assert!(!ws.join("private").exists() && !ws.join("cache").exists() && !ws.join("data").exists());

    // 8. Important #7: 严格沙箱下允许工作区内绝对路径，但强拒共享存储路径
    let ctx_strict = ToolCallContext {
        workspace_root: ws.clone(),
        sandbox_mode: SandboxMode::Strict,
        privileged_files: Some(fs_backend.clone()),
        ..ToolCallContext::default()
    };
    let strict_in_ws = WorkEnvReadFileTool
        .invoke(&obj(json!({ "path": ws.join("in_ws.txt").to_string_lossy() })), &ctx_strict)
        .await;
    assert!(!strict_in_ws.is_error, "strict mode must allow in-ws abs path: {}", strict_in_ws.text);
    let strict_present_ok = PresentTool
        .invoke(
            &obj(json!({ "path": ws.join("in_ws.txt").to_string_lossy(), "description": "ok" })),
            &ctx_strict,
        )
        .await;
    assert!(!strict_present_ok.is_error, "strict present in-ws abs path failed: {}", strict_present_ok.text);
    let strict_shared_blocked = WorkEnvReadFileTool
        .invoke(&obj(json!({ "path": dl_sub.join("a.txt").to_string_lossy() })), &ctx_strict)
        .await;
    assert!(strict_shared_blocked.is_error, "strict mode must block shared storage");
    let strict_present_blocked = PresentTool
        .invoke(
            &obj(json!({ "path": dl_sub.join("a.txt").to_string_lossy(), "description": "nope" })),
            &ctx_strict,
        )
        .await;
    assert!(strict_present_blocked.is_error, "strict present must block shared storage");

    // 标准档全程零特权桥调用
    assert_eq!(fs_backend.priv_calls.load(Ordering::SeqCst), 0);
    let _ = std::fs::remove_dir_all(&base);
}

#[tokio::test]
async fn dangling_symlink_under_workspace_and_shared_storage_is_blocked_fail_closed() {
    let base = std::env::temp_dir().join(format!("mio-dangling-abs-{}", uuid::Uuid::new_v4()));
    let shared = base.join("shared");
    let ws = shared.join("Mio");
    let dl = shared.join("Download");
    let outside = base.join("outside_target");
    std::fs::create_dir_all(&ws).unwrap();
    std::fs::create_dir_all(&dl).unwrap();
    std::fs::create_dir_all(&outside).unwrap();

    let ws_link = ws.join("escape_ws");
    let dl_link = dl.join("escape_dl");
    assert!(create_dir_link(&ws_link, &outside), "create ws link");
    assert!(create_dir_link(&dl_link, &outside), "create dl link");
    // 删除目标目录使其变为悬空链接（Critical #1 复现点）
    std::fs::remove_dir_all(&outside).unwrap();

    let ctx = ToolCallContext {
        workspace_root: ws.clone(),
        sandbox_mode: SandboxMode::Off,
        privileged_files: Some(Arc::new(StandardAllFilesFs::new(vec![shared.clone()]))),
        ..ToolCallContext::default()
    };

    for target in [ws_link.join("pwn.txt"), dl_link.join("pwn.txt")] {
        let res = WorkEnvWriteFileTool
            .invoke(&obj(json!({ "path": target.to_string_lossy(), "content": "pwn" })), &ctx)
            .await;
        assert!(res.is_error, "dangling link write must fail closed for {}", target.display());
    }
    assert!(!outside.exists(), "dangling link must never create files outside");
    let _ = std::fs::remove_dir_all(&base);
}

#[tokio::test]
async fn workenv_shell_runs_in_real_shared_cwd_and_blocks_disabled_adb_without_risk_tag() {
    struct StandardAndroidExec {
        priv_invocations: AtomicUsize,
    }
    #[async_trait]
    impl SandboxExecutor for StandardAndroidExec {
        fn backend_name(&self) -> &str {
            "android-proot"
        }
        fn is_ready(&self) -> bool {
            false
        }
        fn allowed_shell_targets(&self) -> Option<Vec<&'static str>> {
            Some(vec!["auto", "native"])
        }
        async fn spawn_sandboxed(&self, _: &SandboxExecSpec) -> Result<SandboxSpawned, SandboxError> {
            Err(SandboxError::BackendUnavailable {
                backend: "android-proot".into(),
                reason: "not installed".into(),
            })
        }
        async fn exec_privileged(
            &self,
            _: &str,
            _: &SandboxExecSpec,
            _: u64,
        ) -> Result<PrivilegedExecOutcome, SandboxError> {
            self.priv_invocations.fetch_add(1, Ordering::SeqCst);
            Err(SandboxError::PrivilegeUnavailable("should not reach bridge".into()))
        }
    }

    let base = std::env::temp_dir().join(format!("mio-shell-realcwd-{}", uuid::Uuid::new_v4()));
    let shared = base.join("shared");
    let ws = shared.join("Mio");
    let dl = shared.join("Download_Marker_Dir");
    std::fs::create_dir_all(&ws).unwrap();
    std::fs::create_dir_all(&dl).unwrap();

    let exec = Arc::new(StandardAndroidExec {
        priv_invocations: AtomicUsize::new(0),
    });
    let tool = WorkEnvShellTool {
        manager: Arc::new(ProcessManager::with_sandbox_executor(Some(exec.clone()))),
    };
    let ctx = ToolCallContext {
        session_id: "s-real-cwd".into(),
        call_id: "c-real-cwd".into(),
        workspace_root: ws.clone(),
        sandbox_mode: SandboxMode::Off,
        privileged_files: Some(Arc::new(StandardAllFilesFs::new(vec![shared.clone()]))),
        ..ToolCallContext::default()
    };

    // 真实打印当前进程工作目录，验证 cwd 真正落到了 Download_Marker_Dir（防 echo 变异盲）
    let pwd_cmd = if cfg!(windows) { "(Get-Location).Path" } else { "pwd" };
    let ok = tool
        .invoke(&obj(json!({ "command": pwd_cmd, "cwd": dl.to_string_lossy() })), &ctx)
        .await;
    assert!(!ok.is_error, "shell cwd failed: {}", ok.text);
    assert!(ok.text.contains("Download_Marker_Dir"), "real cwd mismatch: {}", ok.text);

    // 标准档强传 target="adb"：审批卡不得标 [adb] 高危前缀，且 invoke 拦截而不穿透到特权桥
    let adb_args = obj(json!({ "command": "id", "target": "adb" }));
    assert!(!tool.approval_display(&adb_args).contains("[adb]"));
    let adb_denied = tool.invoke(&adb_args, &ctx).await;
    assert!(adb_denied.is_error && adb_denied.text.contains("设置 → 权限") && adb_denied.text.contains("target=\"native\""));
    assert_eq!(exec.priv_invocations.load(Ordering::SeqCst), 0);

    // 未知 target 报错不得泄漏未开启的 adb/root
    let bad = tool
        .invoke(&obj(json!({ "command": "id", "target": "bogus" })), &ctx)
        .await;
    assert!(bad.is_error && bad.text.contains("auto, native"));
    assert!(!bad.text.contains("adb") && !bad.text.contains("root"), "leaked disabled tracks: {}", bad.text);

    let _ = std::fs::remove_dir_all(&base);
}

#[tokio::test]
async fn device_adb_shell_hidden_in_catalog_revealed_and_dump_ui_invoke_defense() {
    struct ToggleDevice {
        adb: AtomicBool,
        dump_via_adb_calls: AtomicUsize,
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
        async fn dump_ui(&self, _: bool) -> Result<String, String> {
            Ok("<ui/>".into())
        }
        async fn dump_ui_with_adb(&self, _: bool, via_adb: bool) -> Result<String, String> {
            if via_adb {
                self.dump_via_adb_calls.fetch_add(1, Ordering::SeqCst);
            }
            Ok("<ui/>".into())
        }
        async fn find_elements(&self, _: Option<&str>, _: Option<&str>, _: Option<&str>, _: bool, _: usize) -> Result<DeviceFindOutcome, String> {
            Ok(DeviceFindOutcome::default())
        }
        async fn click_element(&self, _: Option<&str>, _: Option<&str>, _: Option<&str>, _: bool) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn screenshot(&self) -> Result<DeviceScreenshot, String> {
            Err("unauth".into())
        }
        async fn tap(&self, _: i32, _: i32, _: &str, _: bool) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn long_press(&self, _: i32, _: i32, _: u64) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn swipe(&self, _: &str, _: f64) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn system_action(&self, _: &str, _: Option<&str>) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn input_text(&self, _: &str, _: Option<&str>, _: Option<&str>, _: Option<&str>) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn scroll_to_element(&self, _: &str, _: Option<&str>, _: Option<&str>, _: &str, _: usize) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn get_current_app(&self) -> Result<DeviceForegroundApp, String> {
            Ok(DeviceForegroundApp { app_id: "a".into(), activity_or_process: "b".into(), window_title: String::new() })
        }
        async fn list_apps(&self, _: Option<&str>, _: usize) -> Result<Vec<DeviceAppEntry>, String> {
            Ok(vec![])
        }
        async fn get_app_info(&self, _: &str) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn launch_app(&self, _: &str) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn open_url(&self, _: &str) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn clipboard_get(&self) -> Result<Option<String>, String> {
            Ok(None)
        }
        async fn clipboard_set(&self, _: &str) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn wait_for(&self, _: Option<&str>, _: Option<&str>, _: Option<u64>, _: u64) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn run_adb_shell(&self, _: &str, _: u64) -> Result<DeviceShellResult, String> {
            Ok(DeviceShellResult { exit_code: 0, output: "uid=2000".into() })
        }
    }

    let backend = Arc::new(ToggleDevice {
        adb: AtomicBool::new(false),
        dump_via_adb_calls: AtomicUsize::new(0),
    });
    let mut reg = ToolRegistry::new();
    register_device_tools(&mut reg, backend.clone());

    // 目录、已揭示会话过滤、参数闸门、以及直调 invoke 纵深防御全部生效
    assert!(!reg.catalog_metas().iter().any(|(n, _)| n == "device_adb_shell"));
    let exposed = reg.definitions_filtered_with_revealed(
        Some(&["device".to_string()]),
        &["device_adb_shell".to_string()],
        &HashMap::new(),
    );
    assert!(!exposed.iter().any(|d| d.name == "device_adb_shell"));

    let dump_tool = reg.get("device_dump_ui").unwrap();
    let via_adb_args = obj(json!({ "via_adb": true }));
    assert!(validate_known_args(dump_tool.as_ref(), &via_adb_args).is_err());
    let direct_denied = dump_tool.invoke(&via_adb_args, &ToolCallContext::default()).await;
    assert!(direct_denied.is_error, "direct invoke via_adb=true must fail when adb disabled");
    assert_eq!(backend.dump_via_adb_calls.load(Ordering::SeqCst), 0);

    // 开启 -> 关闭往返均实时同步（包括 via_adb 再次消失）
    backend.adb.store(true, Ordering::SeqCst);
    assert!(reg.catalog_metas().iter().any(|(n, _)| n == "device_adb_shell"));
    assert!(dump_tool.definition().input_schema["properties"].get("via_adb").is_some());

    backend.adb.store(false, Ordering::SeqCst);
    assert!(!reg.catalog_metas().iter().any(|(n, _)| n == "device_adb_shell"));
    assert!(dump_tool.definition().input_schema["properties"].get("via_adb").is_none());
}
