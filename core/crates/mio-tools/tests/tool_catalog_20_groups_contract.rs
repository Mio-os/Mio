//! T1：20 个标准内置工具组与 76 个静态内置工具目录契约测试（Clean Break 零旧名残留）。

use mio_tools::{
    build_default_registry_with_platform, descriptor_for_tool, group_descriptor,
    is_workspace_mutating_tool, tool_invalidate_scopes, tool_occupancy, tool_resource_lock,
    tool_timeout_class, InteractionHub, ProcessManager, ToolExposureTier, ToolOccupancy,
    ToolResourceLock, ToolTimeoutClass, TOOL_DESCRIPTORS, TOOL_GROUPS,
};
use std::collections::BTreeSet;
use std::sync::Arc;
use tokio::sync::broadcast;

#[test]
fn t1_builtin_tool_groups_and_descriptors_match_20_groups_76_tools_with_zero_legacy_names() {
    let expected_groups: BTreeSet<&str> = [
        "web_search",
        "google",
        "web_fetch",
        "knowledge",
        "workspace",
        "media",
        "memory",
        "skill",
        "agent",
        "session",
        "context",
        "job",
        "interaction",
        "goal",
        "todo",
        "schedule",
        "tool_search",
        "browser",
        "device",
        "config",
    ]
    .into_iter()
    .collect();

    assert_eq!(
        TOOL_GROUPS.len(),
        20,
        "expected exactly 20 builtin tool groups, got {}",
        TOOL_GROUPS.len()
    );
    let actual_groups: BTreeSet<&str> = TOOL_GROUPS.iter().map(|g| g.id).collect();
    assert_eq!(actual_groups, expected_groups);

    // 退役组必须彻底归零
    for retired_group in [
        "web_search_api",
        "vercel_gateway",
        "moegirl",
        "hanime",
        "webgrab",
        "image",
        "image_advanced",
        "video_generation",
        "context_view",
        "search",
        "appconfig",
    ] {
        assert!(
            group_descriptor(retired_group).is_none(),
            "retired group `{retired_group}` must not exist"
        );
    }

    let expected_tools: BTreeSet<&str> = [
        // google (4)
        "google_search",
        "google_news",
        "google_images",
        "google_lens",
        // web_fetch (1)
        "web_fetch",
        // knowledge (1)
        "knowledge_search",
        // workspace (10)
        "list_files",
        "read_file",
        "write_file",
        "edit_file",
        "delete_file",
        "move_file",
        "glob",
        "grep",
        "apply_patch",
        "shell",
        // media (3)
        "media_generate_image",
        "media_generate_image_advanced",
        "media_generate_video",
        // memory (4)
        "memory_read",
        "memory_write",
        "memory_edit",
        "memory_delete",
        // skill (5)
        "skill_list",
        "skill_read",
        "skill_write",
        "skill_edit",
        "skill_delete",
        // agent (5)
        "agent_run",
        "agent_list",
        "agent_send",
        "agent_interrupt",
        "code_exec",
        // session (2)
        "session_search",
        "session_read_output",
        // context (2)
        "context_manage",
        "context_export_file",
        // job (4)
        "job_list",
        "job_output",
        "job_input",
        "job_cancel",
        // interaction (2)
        "ask_user",
        "present_file",
        // goal (2)
        "goal_set",
        "goal_complete",
        // todo (2)
        "todo_write",
        "todo_read",
        // schedule (4)
        "schedule_create",
        "schedule_list",
        "schedule_update",
        "schedule_delete",
        // tool_search (1)
        "tool_search",
        // browser (12)
        "browser_session",
        "browser_tabs",
        "browser_open",
        "browser_handoff",
        "browser_observe",
        "browser_read",
        "browser_screenshot",
        "browser_wait",
        "browser_act",
        "browser_touch",
        "browser_eval",
        "browser_cookies",
        // device (7)
        "device_observe",
        "device_screenshot",
        "device_act",
        "device_touch",
        "device_wait",
        "device_apps",
        "device_clipboard",
        // config (5)
        "config_schema",
        "config_get",
        "config_create",
        "config_patch",
        "config_delete",
    ]
    .into_iter()
    .collect();

    assert_eq!(
        TOOL_DESCRIPTORS.len(),
        76,
        "expected exactly 76 static builtin tool descriptors, got {}",
        TOOL_DESCRIPTORS.len()
    );
    let actual_tools: BTreeSet<&str> = TOOL_DESCRIPTORS.iter().map(|d| d.name).collect();
    assert_eq!(actual_tools, expected_tools);

    // 退役工具 ID 必须彻底归零
    for retired in [
        "moegirl_search",
        "moegirl_page",
        "moegirl_sections",
        "hanime_search",
        "hanime_details",
        "vercel_deepseek_search",
        "vercel_deepseek_fetch",
        "url_content",
        "search_knowledge",
        "read_tool_output",
        "device_adb_shell",
        "device_dump_ui",
        "device_find_element",
        "device_get_current_app",
        "device_tap",
        "device_long_press",
        "device_swipe",
        "device_system_action",
        "device_click_element",
        "device_input_text",
        "device_scroll_to_element",
        "device_launch_app",
        "device_wait_for",
        "device_list_apps",
        "device_get_app_info",
        "device_open_url",
        "device_clipboard_get",
        "device_clipboard_set",
        "device_read_notifications",
        "device_read_toast",
        "get_image_task",
        "get_video_task",
        "generate_image",
        "generate_image_advanced",
        "generate_video",
        "ask_user_question",
        "present",
        "skill",
        "search_tools",
    ] {
        assert!(
            descriptor_for_tool(retired).is_none(),
            "retired tool `{retired}` must not exist in TOOL_DESCRIPTORS"
        );
    }

    // 层级、超时、占用与资源锁契约校验
    for entry in ["skill_list", "skill_read", "tool_search"] {
        assert_eq!(
            descriptor_for_tool(entry).unwrap().exposure_tier,
            ToolExposureTier::Entry,
            "{entry} must be Entry"
        );
    }
    for core in [
        "list_files",
        "read_file",
        "write_file",
        "edit_file",
        "glob",
        "grep",
        "shell",
        "todo_write",
        "todo_read",
    ] {
        assert_eq!(
            descriptor_for_tool(core).unwrap().exposure_tier,
            ToolExposureTier::Core,
            "{core} must be Core"
        );
    }
    for deferred in ["delete_file", "move_file", "apply_patch", "job_input", "device_apps"] {
        assert_eq!(
            descriptor_for_tool(deferred).unwrap().exposure_tier,
            ToolExposureTier::Deferred,
            "{deferred} must be Deferred"
        );
    }

    assert_eq!(tool_occupancy("shell"), ToolOccupancy::BackgroundCapable);
    assert_eq!(tool_occupancy("agent_run"), ToolOccupancy::BackgroundCapable);
    assert_eq!(
        tool_occupancy("media_generate_image_advanced"),
        ToolOccupancy::BackgroundCapable
    );
    assert_eq!(
        tool_occupancy("media_generate_video"),
        ToolOccupancy::BackgroundCapable
    );
    assert_eq!(tool_occupancy("job_input"), ToolOccupancy::ForegroundExclusive);
    assert_eq!(
        tool_occupancy("session_read_output"),
        ToolOccupancy::ForegroundExclusive
    );
    assert_eq!(tool_occupancy("read_file"), ToolOccupancy::ForegroundParallel);
    assert_eq!(tool_timeout_class("shell"), ToolTimeoutClass::LongWait);
    assert!(is_workspace_mutating_tool("shell"));
    assert!(!tool_invalidate_scopes("media_generate_image").is_empty());
    assert_eq!(tool_resource_lock("write_file"), ToolResourceLock::WorkspaceWrite);
    assert_eq!(tool_resource_lock("device_act"), ToolResourceLock::Device);

    // 默认注册表必须直接暴露新名称且零旧名称
    let (tx, _) = broadcast::channel(8);
    let reg = build_default_registry_with_platform(
        Arc::new(ProcessManager::new()),
        Arc::new(InteractionHub::new(tx)),
        None,
        None,
    );
    for expected in [
        "list_files",
        "read_file",
        "write_file",
        "edit_file",
        "delete_file",
        "move_file",
        "glob",
        "grep",
        "apply_patch",
        "shell",
        "web_fetch",
        "ask_user",
        "present_file",
        "todo_read",
        "todo_write",
    ] {
        assert!(reg.get(expected).is_some(), "default registry missing `{expected}`");
    }
    for gone in [
        "url_content",
        "ask_user_question",
        "present",
    ] {
        assert!(reg.get(gone).is_none(), "default registry still has retired `{gone}`");
    }
}
