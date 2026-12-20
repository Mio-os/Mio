use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

pub mod message_source {
    pub const USER: &str = "user";
    pub const SCHEDULE: &str = "schedule";
    pub const GOAL: &str = "goal";
    pub const SUBAGENT: &str = "subagent";
    pub const JOB: &str = "job";
    pub const EXTERNAL: &str = "external";
    pub const MEMORY: &str = "memory";

    pub fn normalize(raw: Option<&str>) -> String {
        match raw.map(str::trim).filter(|s| !s.is_empty()) {
            Some(s) => s.to_ascii_lowercase(),
            None => USER.to_string(),
        }
    }
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
pub enum ChatRole {
    User,
    Assistant,
}

impl ChatRole {
    pub fn try_parse_db(raw: &str) -> Option<Self> {
        let trimmed = raw.trim();
        if trimmed.eq_ignore_ascii_case("user") {
            Some(Self::User)
        } else if trimmed.eq_ignore_ascii_case("assistant") {
            Some(Self::Assistant)
        } else {
            None
        }
    }

    pub fn parse_db(raw: &str) -> Self {
        Self::try_parse_db(raw).unwrap_or(Self::Assistant)
    }

    pub fn as_db_str(self) -> &'static str {
        match self {
            Self::User => "User",
            Self::Assistant => "Assistant",
        }
    }
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum ReceiptPlacement {
    SameRun,
    NewRun,
}

impl ReceiptPlacement {
    pub fn parse_db(raw: &str) -> Option<Self> {
        let trimmed = raw.trim();
        if trimmed.eq_ignore_ascii_case("SAME_RUN") {
            Some(Self::SameRun)
        } else if trimmed.eq_ignore_ascii_case("NEW_RUN") {
            Some(Self::NewRun)
        } else {
            None
        }
    }

    pub fn as_db_str(self) -> &'static str {
        match self {
            Self::SameRun => "SAME_RUN",
            Self::NewRun => "NEW_RUN",
        }
    }
}

/// 工具调用完整生命周期状态机（权威总契约见 `docs/architecture/tool-execution-semantics.md`）。
/// 旧库或旧客户端省略该字段时，按 `running ? Running : Succeeded` 兼容推导。
#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum ToolCallStatus {
    StreamingArgs,
    AwaitingApproval,
    Running,
    Backgrounded,
    Succeeded,
    Failed,
    TimedOut,
    Cancelled,
    Denied,
    Interrupted,
}

impl ToolCallStatus {
    pub fn is_active(self) -> bool {
        matches!(
            self,
            Self::StreamingArgs | Self::AwaitingApproval | Self::Running | Self::Backgrounded
        )
    }

    pub fn is_terminal(self) -> bool {
        !self.is_active()
    }

    pub fn as_db_str(self) -> &'static str {
        match self {
            Self::StreamingArgs => "STREAMING_ARGS",
            Self::AwaitingApproval => "AWAITING_APPROVAL",
            Self::Running => "RUNNING",
            Self::Backgrounded => "BACKGROUNDED",
            Self::Succeeded => "SUCCEEDED",
            Self::Failed => "FAILED",
            Self::TimedOut => "TIMED_OUT",
            Self::Cancelled => "CANCELLED",
            Self::Denied => "DENIED",
            Self::Interrupted => "INTERRUPTED",
        }
    }

    pub fn parse_db(raw: &str) -> Option<Self> {
        match raw.trim().to_ascii_uppercase().as_str() {
            "STREAMING_ARGS" => Some(Self::StreamingArgs),
            "AWAITING_APPROVAL" => Some(Self::AwaitingApproval),
            "RUNNING" => Some(Self::Running),
            "BACKGROUNDED" => Some(Self::Backgrounded),
            "SUCCEEDED" => Some(Self::Succeeded),
            "FAILED" => Some(Self::Failed),
            "TIMED_OUT" => Some(Self::TimedOut),
            "CANCELLED" => Some(Self::Cancelled),
            "DENIED" => Some(Self::Denied),
            "INTERRUPTED" => Some(Self::Interrupted),
            _ => None,
        }
    }

    pub fn effective(status: Option<Self>, running: bool) -> Self {
        status.unwrap_or(if running { Self::Running } else { Self::Succeeded })
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(tag = "type")]
pub enum ChatMessagePart {
    #[serde(rename = "thinking", rename_all = "camelCase")]
    Thinking {
        content: String,
        #[serde(default)]
        created_at: i64,
        #[serde(skip_serializing_if = "Option::is_none")]
        finished_at: Option<i64>,
        #[serde(skip_serializing_if = "Option::is_none")]
        signature: Option<String>,
    },
    #[serde(rename = "text", rename_all = "camelCase")]
    Text { content: String },
    #[serde(rename = "tool", rename_all = "camelCase")]
    Tool {
        name: String,
        #[serde(default)]
        content: String,
        #[serde(default)]
        arguments: String,
        #[serde(default)]
        running: bool,
        #[serde(skip_serializing_if = "Option::is_none")]
        tool_call_id: Option<String>,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        thought_signature: Option<String>,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        status: Option<ToolCallStatus>,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        job_id: Option<String>,
    },
    #[serde(rename = "image", rename_all = "camelCase")]
    Image { url: String },
    #[serde(rename = "document", rename_all = "camelCase")]
    Document { url: String, file_name: String },
    #[serde(rename = "summary", rename_all = "camelCase")]
    Summary {
        content: String,
        folded_from_id: String,
        folded_to_id: String,
        #[serde(default)]
        created_at: i64,
    },
    #[serde(rename = "deliverable", rename_all = "camelCase")]
    Deliverable { path: String, description: String },
    #[serde(rename = "web_search", rename_all = "camelCase")]
    WebSearch { report: serde_json::Value },
    #[serde(rename = "a2ui", rename_all = "camelCase")]
    A2ui { raw: String },
    #[serde(rename = "mcp_app", rename_all = "camelCase")]
    McpApp {
        server_id: String,
        tool_name: String,
        resource_uri: String,
        #[serde(default)]
        title: String,
        #[serde(default)]
        arguments: String,
        #[serde(default)]
        result_json: String,
    },
    #[serde(rename = "hook", rename_all = "camelCase")]
    Hook {
        hook_id: String,
        stage: String,
        title: String,
        #[serde(default)]
        detail: String,
        #[serde(default = "default_hook_status")]
        status: String,
        #[serde(skip_serializing_if = "Option::is_none")]
        duration_ms: Option<i64>,
        #[serde(default)]
        running: bool,
    },
    #[serde(rename = "native_state", rename_all = "camelCase")]
    NativeState {
        protocol: String,
        #[serde(default)]
        origin_provider_id: String,
        #[serde(default)]
        origin_model_id: String,
        payload: serde_json::Value,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        block_order: Option<Vec<String>>,
    },
}

/// 构造供跨轮 `NativeState` 精确来源匹配使用的规范化 Provider 标识（与 Kotlin `canonicalProviderOrigin` 字节级一致）。
pub fn canonical_provider_origin(provider_id: &str, base_url: &str) -> String {
    let id = provider_id.trim();
    let norm_url = base_url.trim().trim_end_matches('/').to_ascii_lowercase();
    format!("{}:{id}@{norm_url}", id.len())
}

fn default_hook_status() -> String {
    "completed".to_string()
}

impl ChatMessagePart {
    pub fn preview_text(parts: &[Self]) -> String {
        for part in parts {
            match part {
                Self::Text { content } => {
                    let trimmed = content.trim();
                    if !trimmed.is_empty() {
                        return truncate_chars(trimmed, 120);
                    }
                }
                Self::Summary { content, .. } => {
                    let trimmed = content.trim();
                    if !trimmed.is_empty() {
                        return truncate_chars(trimmed, 120);
                    }
                }
                Self::Document { file_name, .. } => {
                    if !file_name.trim().is_empty() {
                        return format!("[文件] {file_name}");
                    }
                }
                Self::Image { .. } => return "[图片]".to_string(),
                Self::Thinking { .. }
                | Self::Tool { .. }
                | Self::Deliverable { .. }
                | Self::WebSearch { .. }
                | Self::A2ui { .. }
                | Self::McpApp { .. }
                | Self::Hook { .. }
                | Self::NativeState { .. } => {}
            }
        }
        String::new()
    }
}

fn truncate_chars(s: &str, max: usize) -> String {
    let mut out = String::new();
    for (idx, ch) in s.chars().enumerate() {
        if idx >= max {
            break;
        }
        out.push(ch);
    }
    out
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct ChatMessage {
    pub id: String,
    pub role: ChatRole,
    pub parts: Vec<ChatMessagePart>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub slot_id: Option<String>,
    #[serde(default)]
    pub slot_order: i64,
    #[serde(default)]
    pub version_index: i32,
    #[serde(default = "default_true")]
    pub is_selected: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub model_id: Option<String>,
    #[serde(default = "default_user_source")]
    pub source: String,
    #[serde(default)]
    pub created_at: i64,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub finished_at: Option<i64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub usage: Option<serde_json::Value>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub last_usage: Option<serde_json::Value>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub stats: Option<serde_json::Value>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub receipt_placement: Option<ReceiptPlacement>,
}

fn default_true() -> bool {
    true
}

fn default_user_source() -> String {
    message_source::USER.to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Default)]
#[serde(rename_all = "camelCase")]
pub struct SessionTimeline {
    pub messages: Vec<ChatMessage>,
    pub versions: BTreeMap<String, Vec<String>>,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
pub enum TimelineWindowMode {
    #[default]
    Around,
    Before,
    After,
    Refresh,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "camelCase")]
pub struct TimelineWindowRequest {
    #[serde(skip_serializing_if = "Option::is_none")]
    pub anchor_id: Option<String>,
    #[serde(default)]
    pub mode: TimelineWindowMode,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub last_id: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub fallback_id: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct TimelineWindow {
    pub timeline: SessionTimeline,
    pub has_older: bool,
    pub newer_count: i32,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub restored_anchor_id: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct Assistant {
    #[serde(default)]
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub avatar: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub personality: String,
    #[serde(default)]
    pub scenario: String,
    #[serde(default)]
    pub first_message: String,
    #[serde(default)]
    pub mes_examples: String,
    #[serde(default)]
    pub alternate_greetings: Vec<String>,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum SessionType {
    #[default]
    Main,
    Subagent,
}

impl SessionType {
    pub fn as_db_str(self) -> &'static str {
        match self {
            Self::Main => "MAIN",
            Self::Subagent => "SUBAGENT",
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct ChatSession {
    pub id: String,
    pub title: String,
    #[serde(default)]
    pub assistant_id: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub model_id: Option<String>,
    #[serde(default)]
    pub created_at: i64,
    #[serde(default)]
    pub updated_at: i64,
    #[serde(default)]
    pub pinned: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub parent_session_id: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub origin_message_id: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub config: Option<serde_json::Value>,
    #[serde(default)]
    pub session_type: SessionType,
    #[serde(default)]
    pub depth: i32,
    #[serde(default)]
    pub dispatched_by_automation: bool,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn chat_role_parse_db_accepts_all_ascii_casings_and_rejects_unknown() {
        for raw in ["User", "USER", "user", "  uSeR  "] {
            assert_eq!(ChatRole::try_parse_db(raw), Some(ChatRole::User), "raw={raw}");
            assert_eq!(ChatRole::parse_db(raw), ChatRole::User, "raw={raw}");
        }
        for raw in ["Assistant", "ASSISTANT", "assistant", " Assistant "] {
            assert_eq!(
                ChatRole::try_parse_db(raw),
                Some(ChatRole::Assistant),
                "raw={raw}"
            );
            assert_eq!(ChatRole::parse_db(raw), ChatRole::Assistant, "raw={raw}");
        }
        for unknown in ["", "   ", "system", "tool", "bogus"] {
            assert_eq!(ChatRole::try_parse_db(unknown), None, "unknown={unknown}");
            assert_eq!(ChatRole::parse_db(unknown), ChatRole::Assistant);
        }
    }

    #[test]
    fn receipt_placement_and_source_normalize_case_insensitively() {
        assert_eq!(ReceiptPlacement::parse_db("SAME_RUN"), Some(ReceiptPlacement::SameRun));
        assert_eq!(ReceiptPlacement::parse_db(" same_run "), Some(ReceiptPlacement::SameRun));
        assert_eq!(ReceiptPlacement::parse_db("new_run"), Some(ReceiptPlacement::NewRun));
        assert_eq!(ReceiptPlacement::parse_db("New_Run"), Some(ReceiptPlacement::NewRun));
        assert_eq!(ReceiptPlacement::parse_db(""), None);
        assert_eq!(ReceiptPlacement::parse_db("INVALID"), None);

        assert_eq!(message_source::normalize(None), "user");
        assert_eq!(message_source::normalize(Some("")), "user");
        assert_eq!(message_source::normalize(Some("   ")), "user");
        assert_eq!(message_source::normalize(Some(" USER ")), "user");
        assert_eq!(message_source::normalize(Some("  GOAL ")), "goal");
        assert_eq!(message_source::normalize(Some("SubAgent")), "subagent");
    }

    #[test]
    fn canonical_provider_origin_is_trimmed_lowercased_and_collision_safe() {
        assert_eq!(
            canonical_provider_origin("  prov-1  ", "  HTTPS://API.OpenAI.COM/v1///  "),
            "6:prov-1@https://api.openai.com/v1"
        );
        // 长度前缀彻底杜绝 provider_id / base_url 含 `@` 或 `|` 时的拼接碰撞
        assert_ne!(
            canonical_provider_origin("a@b", "c"),
            canonical_provider_origin("a", "b@c")
        );
        assert_eq!(canonical_provider_origin("a@b", "c"), "3:a@b@c");
        assert_eq!(canonical_provider_origin("a", "b@c"), "1:a@b@c");
        assert_eq!(canonical_provider_origin("", "   "), "0:@");
    }

    #[test]
    fn tool_thought_signature_serde_roundtrip_and_legacy_omission() {
        let legacy_json = serde_json::json!({
            "type": "tool",
            "name": "read_file",
            "content": "ok",
            "arguments": "{}",
            "running": false,
            "toolCallId": "call_legacy"
        });
        let parsed: ChatMessagePart = serde_json::from_value(legacy_json).unwrap();
        assert_eq!(
            parsed,
            ChatMessagePart::Tool {
                name: "read_file".into(),
                content: "ok".into(),
                arguments: "{}".into(),
                running: false,
                tool_call_id: Some("call_legacy".into()),
                thought_signature: None,
                status: None,
                job_id: None,
            }
        );
        let serialized_none = serde_json::to_value(&parsed).unwrap();
        assert!(serialized_none.get("thoughtSignature").is_none());
        assert!(serialized_none.get("status").is_none());
        assert!(serialized_none.get("jobId").is_none());

        let signed = ChatMessagePart::Tool {
            name: "read_file".into(),
            content: "ok".into(),
            arguments: "{}".into(),
            running: false,
            tool_call_id: Some("call_signed".into()),
            thought_signature: Some("sig-gemini-123".into()),
            status: Some(ToolCallStatus::Succeeded),
            job_id: Some("job-1".into()),
        };
        let v = serde_json::to_value(&signed).unwrap();
        assert_eq!(v["thoughtSignature"], "sig-gemini-123");
        assert_eq!(v["status"], "SUCCEEDED");
        assert_eq!(v["jobId"], "job-1");
        let rt: ChatMessagePart = serde_json::from_value(v).unwrap();
        assert_eq!(rt, signed);
    }

    #[test]
    fn native_state_serde_roundtrip_and_preview_text_isolation() {
        let state = ChatMessagePart::NativeState {
            protocol: "claude".into(),
            origin_provider_id: "5:p|1\"a@https://api.anthropic.com/v1".into(),
            origin_model_id: "claude-opus-4-6".into(),
            payload: serde_json::json!({
                "type": "thinking",
                "thinking": "",
                "signature": "enc\n\"|中文"
            }),
            block_order: Some(vec!["native".into(), "text".into()]),
        };
        let v = serde_json::to_value(&state).unwrap();
        assert_eq!(v["type"], "native_state");
        assert_eq!(v["protocol"], "claude");
        assert_eq!(v["originProviderId"], "5:p|1\"a@https://api.anthropic.com/v1");
        assert_eq!(v["originModelId"], "claude-opus-4-6");
        assert_eq!(v["blockOrder"], serde_json::json!(["native", "text"]));
        let rt: ChatMessagePart = serde_json::from_value(v).unwrap();
        assert_eq!(rt, state);

        // 省略可选字段（originProviderId/originModelId/blockOrder）时安全反序列化
        let minimal_json = serde_json::json!({
            "type": "native_state",
            "protocol": "openai_responses",
            "payload": { "type": "reasoning", "encrypted_content": "abc" }
        });
        let minimal: ChatMessagePart = serde_json::from_value(minimal_json).unwrap();
        assert_eq!(
            minimal,
            ChatMessagePart::NativeState {
                protocol: "openai_responses".into(),
                origin_provider_id: String::new(),
                origin_model_id: String::new(),
                payload: serde_json::json!({ "type": "reasoning", "encrypted_content": "abc" }),
                block_order: None,
            }
        );
        assert!(serde_json::to_value(&minimal).unwrap().get("blockOrder").is_none());

        // preview_text 必须完全忽略 NativeState，零泄露
        assert_eq!(ChatMessagePart::preview_text(std::slice::from_ref(&state)), "");
        assert_eq!(
            ChatMessagePart::preview_text(&[
                state,
                ChatMessagePart::Text {
                    content: "可见正文".into(),
                },
            ]),
            "可见正文"
        );
    }
}
