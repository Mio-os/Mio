use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

/// 活体数据流可观测性（Flow Tap）的 12 个标准内核模块 ID（与 JVM `FlowModules` 逐字对齐）。
pub mod flow_modules {
    pub const CLIENT: &str = "client";
    pub const INBOX: &str = "inbox";
    pub const PROMPT: &str = "prompt";
    pub const MEMORY: &str = "memory";
    pub const KNOWLEDGE: &str = "knowledge";
    pub const COMPACTION: &str = "compaction";
    pub const GUARD: &str = "guard";
    pub const LLM: &str = "llm";
    pub const TOOLS: &str = "tools";
    pub const RUNTIME: &str = "runtime";
    pub const SUBAGENT: &str = "subagent";
    pub const STORAGE: &str = "storage";

    pub const ALL: &[&str] = &[
        CLIENT,
        INBOX,
        PROMPT,
        MEMORY,
        KNOWLEDGE,
        COMPACTION,
        GUARD,
        LLM,
        TOOLS,
        RUNTIME,
        SUBAGENT,
        STORAGE,
    ];
}

/// 单次数据流传输的 7 态生命周期（与 JVM `FlowPhase` 逐字对齐）。
pub mod flow_phase {
    pub const START: &str = "start";
    pub const STREAM: &str = "stream";
    pub const WAIT: &str = "wait";
    pub const OK: &str = "ok";
    pub const DENY: &str = "deny";
    pub const ERROR: &str = "error";
    pub const CANCELLED: &str = "cancelled";

    pub fn is_terminal(phase: &str) -> bool {
        matches!(phase, OK | DENY | ERROR | CANCELLED)
    }
}

/// 模块卡片输入/输出端口针脚（Port Pin）标准命名（与 JVM `FlowPorts` 逐字对齐）。
pub mod flow_ports {
    // 左侧数据源针脚 → 中央上下文总线（prompt）
    pub const STORAGE_PRESET: &str = "preset";
    pub const STORAGE_HISTORY: &str = "history";
    pub const STORAGE_SKILLS: &str = "skills";
    pub const STORAGE_MESSAGES: &str = "storage.messages";
    pub const MEMORY_RECALL: &str = "recall";
    pub const KNOWLEDGE_SEARCH: &str = "search";
    pub const TOOLS_CATALOG: &str = "catalog";
    pub const TOOLS_RESULT: &str = "results";

    pub const BUS_ASSEMBLE: &str = "bus.assemble";
    pub const BUS_PRESET: &str = "bus.preset";
    pub const BUS_HISTORY: &str = "bus.history";
    pub const BUS_MEMORY: &str = "bus.memory";
    pub const BUS_SKILLS: &str = "bus.skills";
    pub const BUS_TOOLS: &str = "bus.tools";
    pub const BUS_KNOWLEDGE: &str = "bus.knowledge";
    pub const BUS_TOOL_RESULT: &str = "bus.tool_result";
    pub const BUS_OUT: &str = "bus.out";

    // 入队、模型推理、客户端流式输出与落库
    pub const CLIENT_SEND: &str = "client.send";
    pub const INBOX_INGRESS: &str = "inbox.ingress";
    pub const INBOX_TURN: &str = "inbox.turn";
    pub const LLM_REQUEST: &str = "llm.request";
    pub const LLM_THINKING: &str = "llm.thinking";
    pub const LLM_REPLY: &str = "llm.reply";
    pub const LLM_TOOL_CALL: &str = "llm.tool_call";
    pub const LLM_COMMIT: &str = "llm.commit";
    pub const CLIENT_THINKING: &str = "client.thinking";
    pub const CLIENT_REPLY: &str = "client.reply";

    // 工具分发、门禁与执行舱
    pub const TOOLS_DISPATCH: &str = "tools.dispatch";
    pub const TOOLS_EXEC: &str = "tools.exec";
    pub const TOOLS_SUBAGENT_RESULT: &str = "tools.subagent_result";
    pub const GUARD_APPROVAL: &str = "guard.approval";
    pub const GUARD_PERMISSION: &str = "guard.permission";
    pub const GUARD_HOOK: &str = "guard.hook";
    pub const COMPACTION_FOLD: &str = "compaction.fold";
}

/// 单条模块间实时数据流脉冲/边界信号。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct FlowSignal {
    pub flow_id: String,
    pub seq: i64,
    pub ts: i64,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub session_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub parent_session_id: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub run_id: Option<String>,
    pub from: String,
    pub to: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub from_port: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub to_port: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub sub_target: Option<String>,
    pub phase: String,
    pub label: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub bytes: Option<i64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub count: Option<i64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub duration_ms: Option<i64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub detail: Option<String>,
}

/// 订阅 `/api/v1/flow/stream` 首帧推送快照（保证中途打开实况页立即可见正在运行的连线）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct FlowSnapshot {
    pub topology_version: u32,
    pub server_time_ms: i64,
    #[serde(default)]
    pub active_flows: Vec<FlowSignal>,
    #[serde(default)]
    pub recent_flows: Vec<FlowSignal>,
}

/// 与 JVM `core:model` `NetworkLogEntry` 字段逐字对齐的网络抓包记录。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct NetworkLogEntry {
    pub id: String,
    pub timestamp: i64,
    pub method: String,
    pub url: String,
    #[serde(default)]
    pub request_headers: BTreeMap<String, String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub request_body_bytes: Option<i64>,
    #[serde(default)]
    pub request_body_capture_failed: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub response_code: Option<i32>,
    #[serde(default)]
    pub response_headers: BTreeMap<String, String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub response_body: Option<String>,
    #[serde(default)]
    pub response_body_truncated: bool,
    #[serde(default)]
    pub response_body_bytes: i64,
    #[serde(default)]
    pub response_body_done: bool,
    #[serde(default = "default_body_status")]
    pub response_body_status: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub response_body_error: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub last_byte_at: Option<i64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub cancel_source: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub run_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub session_id: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub duration_ms: Option<i64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

fn default_body_status() -> String {
    "PENDING".to_string()
}

const EXACT_SUB_TARGETS: &[(&str, &str)] = &[
    ("shell", "workspace.shell"),
    ("list_files", "workspace.file"),
    ("read_file", "workspace.file"),
    ("write_file", "workspace.file"),
    ("edit_file", "workspace.file"),
    ("delete_file", "workspace.file"),
    ("move_file", "workspace.file"),
    ("glob", "workspace.file"),
    ("grep", "workspace.file"),
    ("apply_patch", "workspace.file"),
    ("knowledge_search", "knowledge"),
    ("code_exec", "subagent"),
    ("dispatch_subagent", "subagent"),
    ("web_fetch", "web_search"),
    ("fetch_url", "web_search"),
];

const PREFIX_SUB_TARGETS: &[(&str, &str)] = &[
    ("browser_", "browser.cdp"),
    ("device_", "device.desktop"),
    ("mobile_", "device.mobile"),
    ("android_", "device.mobile"),
    ("google_", "web_search"),
    ("media_", "creation"),
    ("memory_", "memory"),
    ("knowledge_", "knowledge"),
    ("agent_", "subagent"),
    ("subagent", "subagent"),
];

const CONTAINS_SUB_TARGETS: &[(&str, &str)] = &[
    ("web_search", "web_search"),
    ("shell", "workspace.shell"),
    ("terminal", "workspace.shell"),
    ("image", "creation"),
    ("video", "creation"),
    ("comfy", "creation"),
];

/// 根据工具名统一归类执行舱细分标识（声明式有序查表，与 JVM `classifyToolSubTarget` 1:1 完全一致）。
pub fn classify_tool_sub_target(tool_name: &str) -> String {
    let name = tool_name.trim();
    if name.is_empty() {
        return "tool.unknown".to_string();
    }
    let lower = name.to_ascii_lowercase();
    if let Some((_, target)) = EXACT_SUB_TARGETS.iter().find(|(k, _)| *k == lower) {
        return (*target).to_string();
    }
    if lower.starts_with("mcp__") || lower.starts_with("mcp_") {
        let suffix = name
            .strip_prefix("mcp__")
            .or_else(|| name.strip_prefix("mcp_"))
            .unwrap_or(name);
        let server = suffix
            .split("__")
            .next()
            .unwrap_or("")
            .split('_')
            .next()
            .filter(|s| !s.is_empty())
            .unwrap_or("server");
        return format!("mcp.{server}");
    }
    if lower.starts_with("plugin_") || lower.starts_with("plugin:") {
        let rest = name
            .split_once('_')
            .or_else(|| name.split_once(':'))
            .map(|(_, r)| r)
            .unwrap_or("");
        let id = rest
            .split('_')
            .next()
            .filter(|s| !s.is_empty())
            .unwrap_or("sandbox");
        return format!("plugin.{id}");
    }
    if let Some((_, target)) = PREFIX_SUB_TARGETS
        .iter()
        .find(|(prefix, _)| lower.starts_with(*prefix))
    {
        return (*target).to_string();
    }
    if let Some((_, target)) = CONTAINS_SUB_TARGETS
        .iter()
        .find(|(needle, _)| lower.contains(*needle))
    {
        return (*target).to_string();
    }
    format!("tool.{name}")
}

/// 生成工具目标卡片的具体端口针脚 ID（保留精确工具名/MCP 服务名，与 JVM `classifyToolPort` 完全一致）。
pub fn classify_tool_port(tool_name: &str) -> String {
    let name = tool_name.trim();
    if name.is_empty() {
        return "tool.unknown".to_string();
    }
    let lower = name.to_ascii_lowercase();
    if lower.starts_with("mcp__") || lower.starts_with("mcp_") {
        let suffix = name
            .strip_prefix("mcp__")
            .or_else(|| name.strip_prefix("mcp_"))
            .unwrap_or(name);
        let (server, tool) = suffix
            .split_once("__")
            .or_else(|| suffix.split_once('_'))
            .unwrap_or(("server", suffix));
        let server = if server.is_empty() { "server" } else { server };
        let tool = if tool.is_empty() { name } else { tool };
        format!("mcp.{server}.{tool}")
    } else {
        format!("tool.{name}")
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn network_log_entry_session_id_roundtrip_and_backward_compat() {
        let with_session = NetworkLogEntry {
            id: "req-1".to_string(),
            timestamp: 1000,
            method: "POST".to_string(),
            url: "http://127.0.0.1/v1/chat/completions".to_string(),
            request_headers: BTreeMap::new(),
            request_body_bytes: Some(42),
            request_body_capture_failed: false,
            response_code: Some(200),
            response_headers: BTreeMap::new(),
            response_body: None,
            response_body_truncated: false,
            response_body_bytes: 10,
            response_body_done: true,
            response_body_status: "EOF".to_string(),
            response_body_error: None,
            last_byte_at: Some(1020),
            cancel_source: None,
            run_id: Some("run-1".to_string()),
            session_id: Some("sess-1".to_string()),
            duration_ms: Some(20),
            error: None,
        };
        let encoded = serde_json::to_value(&with_session).unwrap();
        assert_eq!(encoded.get("sessionId").and_then(|v| v.as_str()), Some("sess-1"));
        assert_eq!(encoded.get("runId").and_then(|v| v.as_str()), Some("run-1"));

        // 反例：全局请求（session_id = None）序列化时省略 sessionId，避免误归属会话
        let mut global_entry = with_session.clone();
        global_entry.session_id = None;
        global_entry.run_id = None;
        let global_encoded = serde_json::to_value(&global_entry).unwrap();
        assert!(global_encoded.get("sessionId").is_none());

        // 向后兼容：旧版无 sessionId 字段的 JSON 可反序列化为 session_id: None
        let decoded: NetworkLogEntry = serde_json::from_value(global_encoded).unwrap();
        assert_eq!(decoded.session_id, None);
    }

    #[test]
    fn classify_tool_sub_target_maps_new_builtin_tool_names_and_drops_retired_prefixes() {
        // 新短名与域前缀精准分类（T6）
        assert_eq!(classify_tool_sub_target("shell"), "workspace.shell");
        for ftool in [
            "list_files",
            "read_file",
            "write_file",
            "edit_file",
            "delete_file",
            "move_file",
            "glob",
            "grep",
            "apply_patch",
        ] {
            assert_eq!(
                classify_tool_sub_target(ftool),
                "workspace.file",
                "expected workspace.file for {ftool}"
            );
        }
        assert_eq!(classify_tool_sub_target("web_fetch"), "web_search");
        assert_eq!(classify_tool_sub_target("google_search"), "web_search");
        assert_eq!(classify_tool_sub_target("google_images"), "web_search");
        assert_ne!(classify_tool_sub_target("google_images"), "creation");
        assert_eq!(classify_tool_sub_target("knowledge_search"), "knowledge");
        for sub in ["agent_run", "agent_list", "agent_send", "agent_interrupt", "code_exec"] {
            assert_eq!(classify_tool_sub_target(sub), "subagent", "expected subagent for {sub}");
        }
        for dev in [
            "device_observe",
            "device_screenshot",
            "device_act",
            "device_touch",
            "device_wait",
            "device_apps",
            "device_clipboard",
        ] {
            assert_eq!(classify_tool_sub_target(dev), "device.desktop", "expected device.desktop for {dev}");
        }
        assert_eq!(classify_tool_sub_target("mobile_shell"), "device.mobile");
        assert_eq!(classify_tool_sub_target("android_shell"), "device.mobile");
        assert_eq!(classify_tool_sub_target("browser_open"), "browser.cdp");
        assert_eq!(classify_tool_sub_target("memory_write"), "memory");
        assert_eq!(classify_tool_sub_target("media_generate_image"), "creation");
        assert_eq!(classify_tool_sub_target("media_generate_image_advanced"), "creation");
        assert_eq!(classify_tool_sub_target("media_generate_video"), "creation");
        assert_eq!(classify_tool_sub_target("mcp__github__list_issues"), "mcp.github");
        assert_eq!(classify_tool_sub_target("plugin_weather_ping"), "plugin.weather");
        assert_eq!(classify_tool_sub_target("todo_write"), "tool.todo_write");
        assert_eq!(classify_tool_sub_target("   "), "tool.unknown");

        // 反例：已退役的小众/旧前缀工具名不再命中特判规则
        for retired in [
            "vercel_deepseek_search",
            "moegirl_search",
            "hanime_search",
            "url_content",
            "search_knowledge",
        ] {
            assert_eq!(
                classify_tool_sub_target(retired),
                format!("tool.{retired}"),
                "retired tool `{retired}` must not have legacy classification"
            );
        }
    }
}
