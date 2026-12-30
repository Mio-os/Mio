//! 工作区文件八件套、ripgrep 级检索、异步终端进程、三档权限审批与 MCP/技能加载（M2 核心）。

pub mod approval_format;
pub mod browser_action_tools;
pub mod browser_helpers;
pub mod browser_locator;
pub mod browser_tools;
pub mod checkpoint;
pub mod descriptors;
pub mod device;
pub mod device_extra_tools;
pub mod device_tools;
pub mod google_tools;
pub mod interaction;
pub mod mcp;
pub mod mcp_apps;
mod mcp_http;
mod mcp_skills;
mod mcp_sse;
mod mcp_transport;
pub mod patch_git;
mod patch_parser;
pub mod platform;
pub mod policy;
pub mod present_tool;
pub mod process;
mod process_os;
pub mod registry;
pub mod reveal;
pub mod sandbox;
pub mod search;
mod search_priv;
pub mod search_tools;
pub mod shell_tools;
pub mod skill_ops;
pub mod skill_tools;
pub mod skills;
mod todo_store;
pub mod vertical_search_tools;
pub mod web_grab;
pub mod web_search;
pub mod web_search_tool;
pub mod workenv_files;
mod workenv_priv;
pub mod workenv_store;
pub mod workenv_validate;
pub mod workspace;
pub mod worktree;

pub use mio_llm::{validate_http_url, validate_optional_http_url};
pub use approval_format::{format_compact_approval_display, infer_approval_risk_warning};
pub use browser_tools::register_browser_tools;
pub use checkpoint::{
    is_workspace_mutating_tool, CaptureCheckpointRequest, ShadowGitCheckpointManager,
    MAX_CHECKPOINTS_PER_WORKSPACE, MAX_CHECKPOINT_FILE_BYTES,
};
pub use descriptors::{
    builtin_group_summary, descriptor_for_tool, group_descriptor, infer_default_catalog_meta,
    tool_invalidate_scopes, tool_occupancy, tool_resource_lock, tool_timeout_class, ToolDescriptor,
    ToolExposureTier, ToolGroupDescriptor, ToolOccupancy, ToolResourceLock, ToolTimeoutClass,
    TOOL_DESCRIPTORS, TOOL_GROUPS,
};
pub use policy::{
    resolve_tool_visibility, DeferredToolInfo, ToolAccessPolicy, ToolSourceKind,
    ToolVisibilityCandidate, ToolVisibilityPlan, DEFAULT_AUTO_DEFER_THRESHOLD,
};
pub use worktree::{SubagentWorktreeManager, WorktreeGuard, WorktreeLease, WorktreeSummary};
pub use device::{
    escape_xml_attr, format_device_hits, match_text, text_overlap_score, DeviceAppEntry,
    DeviceBackend, DeviceCapabilities, DeviceElementHit, DeviceFindOutcome, DeviceForegroundApp,
    DeviceNotification, DeviceScreenshot, DeviceShellResult,
};
pub use device_tools::register_device_tools;
pub use google_tools::{
    register_google_tools, register_google_tools_with_backends, register_google_tools_with_observer,
    LensImageResolver,
};
pub use interaction::{
    evaluate_approval, ApprovalDecision, AskUserTool, InteractionHub, PresentTool, TodoReadTool,
    TodoWriteTool,
};
pub use mcp::{
    build_mcp_app_part, parse_tool_call_result, McpCallOptions, McpClient, McpRemoteTool,
    McpRpcError, McpToolAdapter, NegotiatedHttpSession,
};
pub use patch_git::{apply_unified_patch_atomic, export_workspace_zip, WorkEnvApplyPatchTool};
pub use platform::{
    BrowserBackend, BrowserScreenshotCapture, BrowserSessionStatus, BrowserTabInfo, HostFsBackend,
    HostKeepAliveBackend, HostMediaCodecBackend, HostOsFsEnv, HostWorkloadSnapshot,
    LinuxEnvBackend, PlatformAdapters, PrivilegedDirEntry, PrivilegedFileBackend, VideoInspection,
    WakeupSchedulerBackend, WebGrabBackend,
};
pub use process::{
    ProcessManager, ProcessStatus, ProcessStopOutcome, ProcessTerminalEvent, WorkEnvProcessTool,
    WorkEnvShellTool,
};
pub use registry::{
    opt_positive_f64, opt_positive_u64, opt_positive_usize, resolve_safe_path, tool_groups,
    validate_known_args, DynamicToolProvider, Tool, ToolCallContext, ToolCatalogMeta,
    ToolDescriptionStore, ToolRegistry, ToolResult,
};
pub use reveal::ToolRevealRegistry;
pub use sandbox::{
    apply_scrubbed_env, verify_contained_cwd, PrivilegedExecOutcome, SandboxChildHandle,
    SandboxError, SandboxExecSpec, SandboxExecutor, SandboxSpawned, SENSITIVE_ENV_VARS,
    SENSITIVE_HOME_DIRS,
};
pub use search::{WorkEnvGlobTool, WorkEnvGrepTool};
pub use search_tools::{CatalogLookup, SearchToolsTool};
pub use skill_ops::{
    compute_skill_dir_bundle_sha256, delete_skill_in_base, edit_skill_file_in_base,
    has_internal_skill_temp_segment, is_internal_skill_temp_name, list_skill_auxiliary_files,
    skill_file_sha256, write_skill_file_in_base, SkillDeleteOutcome, SkillMutationOutcome,
};
pub use skill_tools::{parse_allowed_tools, SkillAllowedToolLookup, SkillListTool, SkillTool};
pub use skills::{
    parse_skill_frontmatter, validate_new_skill_name, validate_skill_md_content, ParsedSkillMeta,
    SkillStore, CANONICAL_PROJECT_SKILL_SUBDIR, MAX_SKILL_DESCRIPTION_CHARS, PROJECT_SKILL_SUBDIRS,
};
pub use vertical_search_tools::{
    register_vertical_search_tools, register_vertical_search_tools_with_observer, CookieProvider,
};
pub use web_grab::{
    html_to_markdown, html_to_plain_text, normalize_web_url, WebGrabClient, WebGrabTool,
};
pub use web_search::{
    is_web_search_connection_configured, is_web_search_service_available,
    validate_web_search_instance_url, WebSearchStore,
};
pub use web_search_tool::WebSearchToolProvider;
pub use workenv_files::{
    WorkEnvDeleteFileTool, WorkEnvEditFileTool, WorkEnvListFilesTool, WorkEnvMoveFileTool,
    WorkEnvReadFileTool, WorkEnvWriteFileTool,
};
pub use workenv_store::WorkEnvStore;
pub use workenv_validate::{validate_workenv_entry_name, validate_workenv_rel_dir};
pub use workspace::{WorkspaceStore, DEFAULT_WORKSPACE_ID};

use std::sync::Arc;

pub const CRATE_NAME: &str = "mio-tools";

/// 构建内置全套核心工具注册表并绑定出站抓包观察器与可选宿主机 WebView 网页抓取后端。
pub fn build_default_registry_with_platform(
    processes: Arc<ProcessManager>,
    interactions: Arc<InteractionHub>,
    observer: Option<mio_llm::WireLogObserver>,
    web_grab_backend: Option<Arc<dyn WebGrabBackend>>,
) -> ToolRegistry {
    let mut reg = ToolRegistry::new();
    reg.register(Arc::new(WorkEnvListFilesTool));
    reg.register(Arc::new(WorkEnvReadFileTool));
    reg.register(Arc::new(WorkEnvWriteFileTool));
    reg.register(Arc::new(WorkEnvEditFileTool));
    reg.register(Arc::new(WorkEnvDeleteFileTool));
    reg.register(Arc::new(WorkEnvMoveFileTool));
    reg.register(Arc::new(WorkEnvGlobTool));
    reg.register(Arc::new(WorkEnvGrepTool));
    reg.register(Arc::new(WorkEnvApplyPatchTool));
    reg.register(Arc::new(WorkEnvShellTool {
        manager: processes.clone(),
    }));
    reg.register(Arc::new(WorkEnvProcessTool { manager: processes }));
    reg.register(Arc::new(TodoWriteTool {
        hub: interactions.clone(),
    }));
    reg.register(Arc::new(TodoReadTool {
        hub: interactions.clone(),
    }));
    reg.register(Arc::new(AskUserTool { hub: interactions }));
    reg.register(Arc::new(PresentTool));
    reg.register(Arc::new(WebGrabTool {
        client: WebGrabClient::new().with_wire_observer(observer),
        backend: web_grab_backend,
    }));
    reg
}

#[cfg(test)]
mod tests {
    use super::*;
    use mio_model::{SessionPermission, ToolAccess};
    use serde_json::{json, Map};
    use tokio::sync::broadcast;
    use tokio_util::sync::CancellationToken;

    fn temp_dir(label: &str) -> std::path::PathBuf {
        let dir = std::env::temp_dir().join(format!("mio_tools_{label}_{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn make_ctx(root: std::path::PathBuf) -> ToolCallContext {
        ToolCallContext {
            session_id: "s-test".into(),
            call_id: "c-1".into(),
            workspace_root: root,
            workspace_id: Some("ws-test".into()),
            cancel: CancellationToken::new(),
            ..ToolCallContext::default()
        }
    }

    #[tokio::test]
    async fn workenv_file_tools_and_ripgrep_search_roundtrip() {
        let dir = temp_dir("files");
        let ctx = make_ctx(dir.clone());

        // 1. 路径逃逸拦截
        assert!(resolve_safe_path(&dir, "../../etc/passwd").is_err());

        // 2. write -> read -> edit -> glob -> grep
        let mut w_args = Map::new();
        w_args.insert("path".into(), json!("src/hello.txt"));
        w_args.insert("content".into(), json!("line1\nhello world\nline3\n"));
        let w = WorkEnvWriteFileTool.invoke(&w_args, &ctx).await;
        assert!(!w.is_error, "{}", w.text);

        let mut e_args = Map::new();
        e_args.insert("path".into(), json!("src/hello.txt"));
        e_args.insert("old_string".into(), json!("hello world"));
        e_args.insert("new_string".into(), json!("hello mio-rs"));
        let e = WorkEnvEditFileTool.invoke(&e_args, &ctx).await;
        assert!(!e.is_error, "{}", e.text);

        let mut r_args = Map::new();
        r_args.insert("path".into(), json!("src/hello.txt"));
        r_args.insert("offset".into(), json!(2));
        r_args.insert("limit".into(), json!(1));
        let r = WorkEnvReadFileTool.invoke(&r_args, &ctx).await;
        assert!(!r.is_error);
        assert!(r.text.contains("2: hello mio-rs"));

        let mut g_args = Map::new();
        g_args.insert("pattern".into(), json!("*.txt"));
        let g = WorkEnvGlobTool.invoke(&g_args, &ctx).await;
        assert!(!g.is_error);
        assert!(g.text.contains("src/hello.txt"));

        let mut grep_args = Map::new();
        grep_args.insert("pattern".into(), json!("mio-rs"));
        let gr = WorkEnvGrepTool.invoke(&grep_args, &ctx).await;
        assert!(!gr.is_error);
        assert!(gr.text.contains("src/hello.txt:2: hello mio-rs"));

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn shell_tool_executes_native_os_command() {
        let dir = temp_dir("shell");
        let ctx = make_ctx(dir.clone());
        let pm = Arc::new(ProcessManager::new());
        let tool = WorkEnvShellTool { manager: pm };

        let mut args = Map::new();
        args.insert("command".into(), json!("echo hello_from_rust_shell"));
        let res = tool.invoke(&args, &ctx).await;
        assert!(!res.is_error, "{}", res.text);
        assert!(res.text.contains("hello_from_rust_shell"));

        // 验证 UTF-8 中文输出正常
        let mut utf8_args = Map::new();
        #[cfg(target_os = "windows")]
        utf8_args.insert("command".into(), json!("Write-Output 'UTF8:你好Mio'"));
        #[cfg(not(target_os = "windows"))]
        utf8_args.insert("command".into(), json!("echo 'UTF8:你好Mio'"));
        let utf8_res = tool.invoke(&utf8_args, &ctx).await;
        assert!(!utf8_res.is_error, "{}", utf8_res.text);
        assert!(utf8_res.text.contains("你好Mio"), "UTF-8 garbled: {}", utf8_res.text);

        // 未注入真实 OS 沙箱执行器时，target="sandbox" 与 target="container" 一律 Fail-Closed 拒跑，绝不静默降级裸 Shell
        let mut sb_args = Map::new();
        sb_args.insert("command".into(), json!("echo hi"));
        sb_args.insert("target".into(), json!("sandbox"));
        let sb_res = tool.invoke(&sb_args, &ctx).await;
        assert!(sb_res.is_error, "expected Fail-Closed sandbox rejection, got: {}", sb_res.text);
        assert!(sb_res.text.contains("Fail-Closed"), "got: {}", sb_res.text);

        let mut ct_args = Map::new();
        ct_args.insert("command".into(), json!("echo hi"));
        ct_args.insert("target".into(), json!("container"));
        let ct_res = tool.invoke(&ct_args, &ctx).await;
        assert!(ct_res.is_error, "expected container rejection, got: {}", ct_res.text);

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn interaction_hub_enforces_three_tier_permissions_and_approval_flow() {
        let (tx, _rx) = broadcast::channel(64);
        let hub = Arc::new(InteractionHub::new(tx));

        // 1. PLAN 模式拒绝写入
        hub.set_permission_direct("s-plan", SessionPermission::Plan);
        let denied = hub
            .check_and_approve(
                "s-plan",
                "workenv_write_file",
                ToolAccess::Write,
                "write a.txt".into(),
                None,
                CancellationToken::new(),
            )
            .await;
        assert!(denied.is_err());

        // 2. GUARDED 模式等待人工放行，并支持记住模式
        let hub_bg = hub.clone();
        let wait_task = tokio::spawn(async move {
            hub_bg
                .check_and_approve(
                    "s-guard",
                    "workenv_shell",
                    ToolAccess::Shell,
                    "echo hi".into(),
                    Some(("shell:echo".into(), "allow echo".into())),
                    CancellationToken::new(),
                )
                .await
        });
        tokio::time::sleep(std::time::Duration::from_millis(20)).await;
        let (approvals, _) = hub.snapshot_interactions("s-guard");
        assert_eq!(approvals.len(), 1);
        assert!(hub.resolve_approval(
            "s-guard",
            &approvals[0].id,
            true,
            Some("shell:echo".into())
        ));
        assert!(wait_task.await.unwrap().is_ok());

        // 第二次同模式自动放行
        assert!(hub
            .check_and_approve(
                "s-guard",
                "workenv_shell",
                ToolAccess::Shell,
                "echo hi again".into(),
                Some(("shell:echo".into(), "allow echo".into())),
                CancellationToken::new(),
            )
            .await
            .is_ok());

        // 反例：审批卡片无 remember_option 时，调用方伪造 remember_pattern 必须被忽略
        let hub_forge = hub.clone();
        let forge_wait = tokio::spawn(async move {
            hub_forge
                .check_and_approve(
                    "s-guard",
                    "workenv_shell",
                    ToolAccess::Shell,
                    "rm -rf /tmp/x".into(),
                    None,
                    CancellationToken::new(),
                )
                .await
        });
        tokio::time::sleep(std::time::Duration::from_millis(20)).await;
        let (approvals2, _) = hub.snapshot_interactions("s-guard");
        assert_eq!(approvals2.len(), 1);
        assert!(hub.resolve_approval(
            "s-guard",
            &approvals2[0].id,
            true,
            Some("shell:auto:rm".into())
        ));
        assert!(forge_wait.await.unwrap().is_ok());
        assert!(
            hub.would_wait_for_approval(
                "s-guard",
                ToolAccess::Shell,
                Some(&("shell:auto:rm".into(), "forged".into()))
            ),
            "调用方伪造的 remember_pattern 绝不可被记入白名单"
        );

        // 3. 升至 FULL 必须走两步二次确认
        let pending_full = hub.request_permission_change("s-guard", SessionPermission::Full);
        assert_eq!(pending_full.mode, SessionPermission::Guarded);
        let cid = pending_full.challenge_id.expect("expected challenge_id");
        let confirmed = hub.confirm_permission_change("s-guard", &cid);
        assert_eq!(confirmed.mode, SessionPermission::Full);
    }

    #[test]
    fn skill_store_and_workspace_store_work_cleanly() {
        let dir = temp_dir("skills_ws");
        let skills = SkillStore::new(dir.join("skills"));
        // 技能创建名称 kebab-case 正反例校验
        for bad in ["../evil-path", "Bad_Skill", "Bad Name", "bundled", "-lead", "trail-", "a--b", ""] {
            assert!(skills.create(bad).is_err(), "expected invalid skill name rejected: {bad:?}");
        }
        assert!(skills.create("rust-helper").unwrap());
        skills
            .write_text(
                "rust-helper",
                "SKILL.md",
                "---\nname: rust-helper\ndescription: Helps with Rust\n---\nBody",
            )
            .unwrap();
        let list = skills.list();
        assert_eq!(list.len(), 1);
        assert_eq!(list[0].description, "Helps with Rust");
        assert!(skills.prompt_catalog().contains("rust-helper"));

        let data_dir = dir.join("data");
        std::fs::create_dir_all(data_dir.join("databases")).unwrap();
        let ws_store = WorkspaceStore::open(
            data_dir.join("workspaces.json"),
            data_dir.join("default_ws"),
        )
        .with_data_dir(&data_dir);
        assert_eq!(ws_store.list().len(), 1);
        let project_a = dir.join("project_a");
        std::fs::create_dir_all(&project_a).unwrap();
        assert!(ws_store.create("BadDataDir", &data_dir.to_string_lossy()).is_err());
        assert!(ws_store.create("BadAncestor", &dir.to_string_lossy()).is_err());
        assert!(ws_store
            .create("BadSubDir", &data_dir.join("databases").to_string_lossy())
            .is_err());
        assert!(ws_store.create("BadUnc", r"\\attacker\share\ws").is_err());
        let created = ws_store.create("ProjectA", &project_a.to_string_lossy()).unwrap();
        assert_eq!(ws_store.list().len(), 2);
        assert!(ws_store.delete(&created.id).unwrap());
        // 删记录绝不删磁盘目录
        assert!(project_a.exists());

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn read_file_streams_past_512kb_and_plain_text_has_no_markdown() {
        let dir = temp_dir("stream_read");
        let ctx = make_ctx(dir.clone());
        let big = dir.join("big.log");
        let mut content = String::new();
        for i in 1..=12_000 {
            content.push_str(&format!("line-{i:05}-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx\n"));
        }
        assert!(content.len() > 512 * 1024);
        std::fs::write(&big, &content).unwrap();

        let mut args = Map::new();
        args.insert("path".into(), json!("big.log"));
        args.insert("offset".into(), json!(11_998));
        args.insert("limit".into(), json!(3));
        let res = WorkEnvReadFileTool.invoke(&args, &ctx).await;
        assert!(!res.is_error, "{}", res.text);
        assert!(res.text.contains("11998: line-11998-"));
        assert!(res.text.contains("12000: line-12000-"));

        let plain = html_to_plain_text("<h1>Title</h1><p>Click <a href=\"https://a.test\">here</a></p>");
        assert!(plain.contains("Title"));
        assert!(plain.contains("Click here"));
        assert!(!plain.contains("# Title"));
        assert!(!plain.contains("[here]("));

        assert!(browser_helpers::build_touch_js("invalid_gesture", &Map::new()).is_err());
        assert!(
            browser_helpers::build_touch_js("long_press", &Map::new()).is_err(),
            "long_press without explicit x/y must be rejected"
        );
        let mut lp_args = Map::new();
        lp_args.insert("x".into(), json!(300));
        lp_args.insert("y".into(), json!(400));
        let lp = browser_helpers::build_touch_js("long_press", &lp_args).unwrap();
        assert!(lp.contains("contextmenu"));

        let _ = std::fs::remove_dir_all(&dir);
    }
}
