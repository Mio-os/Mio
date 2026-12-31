use crate::chat::{ChatMessage, ChatMessagePart};
use crate::part_patch::PartPatch;
use crate::tools::{PendingQuestionDto, SessionPermissionState, TodoItem, ToolApprovalDto};
use serde::{Deserialize, Serialize};
use std::collections::BTreeSet;

pub const PROTOCOL_VERSION: u32 = 1;
pub const HEADER_PROTOCOL: &str = "X-Mio-Protocol";
pub const API_PREFIX: &str = "/api/v1";

/// `/api/v1/info` 下发的标准节点能力词典（与 JVM `ServerCapabilities` 100% 对齐）。
/// 仅描述「当前所连节点」的后端业务与宿主机工具能力；UI 壳自身能力（托盘/桌宠/流体云等）由客户端本地维护。
pub mod capabilities {
    // ── 通用核心能力（JVM 与 Rust 双核常态宣告）──
    pub const CORE_CHAT: &str = "core.chat";
    pub const WORKSPACE: &str = "workspace";
    pub const KNOWLEDGE: &str = "knowledge";
    pub const MEMORY: &str = "memory";
    pub const SKILLS: &str = "skills";
    pub const PLUGINS: &str = "plugins";
    pub const AUTOMATION: &str = "automation";
    pub const MEDIA: &str = "media";
    pub const STATS: &str = "stats";
    pub const WEB_SEARCH: &str = "web_search";
    pub const VOICE: &str = "voice";
    pub const CREATION: &str = "creation";
    pub const OBSERVABILITY_FLOW: &str = "observability.flow";

    // ── 平台插头专属能力（按注入插头与本机探测动态宣告）──
    pub const BROWSER: &str = "browser";
    pub const MOBILE: &str = "mobile";
    pub const DEVICE: &str = "device";
    pub const LINUX_CONTAINER: &str = "linux_container";
    pub const LINUX_CONTAINER_PROOT: &str = "linux_container.proot";
    pub const LOCAL_AUDIO: &str = "local_audio";
    pub const SANDBOX: &str = "sandbox";
}

/// 全平台统一执行沙箱模式（公共核唯一真相，四端按此决定是否强制走隔离插头）：
/// - `Off`：宿主机直通（按 PLAN / GUARDED / FULL 会话权限审批）；
/// - `Strict`：严格沙箱（文件工具硬锁 `sandbox_root`，`shell` 强制走平台隔离底座、拒绝降级原生裸 Shell）。
#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "lowercase")]
pub enum SandboxMode {
    #[default]
    Off,
    Strict,
}

impl SandboxMode {
    pub fn parse_wire(raw: &str) -> Self {
        match raw.trim().to_ascii_lowercase().as_str() {
            "strict" | "on" | "true" | "sandbox" | "container_only" => Self::Strict,
            _ => Self::Off,
        }
    }

    pub fn is_strict(self) -> bool {
        matches!(self, Self::Strict)
    }

    pub fn as_wire_str(self) -> &'static str {
        match self {
            Self::Off => "off",
            Self::Strict => "strict",
        }
    }
}

/// 严格沙箱模式下的网络策略（`Inherit` 允许联网，`Deny` 在支持的底座上断网）。
#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "lowercase")]
pub enum SandboxNetworkPolicy {
    #[default]
    Inherit,
    Deny,
}

impl SandboxNetworkPolicy {
    pub fn parse_wire(raw: &str) -> Self {
        match raw.trim().to_ascii_lowercase().as_str() {
            "deny" | "off" | "none" | "disabled" => Self::Deny,
            _ => Self::Inherit,
        }
    }

    pub fn allows_network(self) -> bool {
        matches!(self, Self::Inherit)
    }
}

pub mod invalidate_scopes {
    pub const ALL: &str = "all";
    pub const PROVIDERS: &str = "providers";
    pub const MODELS: &str = "models";
    pub const ASSISTANTS: &str = "assistants";
    pub const SESSIONS: &str = "sessions";
    pub const MESSAGES: &str = "messages";
    pub const CONFIG: &str = "config";
    pub const SELECTION: &str = "selection";
    pub const CONTAINERS: &str = "containers";
    pub const WORKSPACE: &str = "workspace";
    pub const KNOWLEDGE: &str = "knowledge";
    pub const MEMORY: &str = "memory";
    pub const PRESETS: &str = "presets";
    pub const REGEX: &str = "regex";
    pub const SKILLS: &str = "skills";
    pub const MCP: &str = "mcp";
    pub const AUTOMATIONS: &str = "automations";
    pub const AUTOMATION_DELIVERIES: &str = "automation_deliveries";
    pub const PLUGINS: &str = "plugins";
    pub const MEDIA: &str = "media";
    pub const TOOLS: &str = "tools";
    pub const WEB_SEARCH: &str = "web_search";
    pub const NET_LOG: &str = "net_log";
    pub const VOICE: &str = "voice";
    pub const IMAGE_GEN: &str = "image_gen";
    pub const VIDEO_GEN: &str = "video_gen";
    pub const BACKGROUND_JOBS: &str = "background_jobs";
    pub const ACTIVE_AUTOMATIONS: &str = "active_automations";
    pub const USER_PROFILE: &str = "user_profile";
    pub const NODE_BACKGROUND: &str = "node_background";
    pub const MCP_RUNTIME: &str = "mcp_runtime";
    pub const TOOL_CATALOG: &str = "tool_catalog";
}

/// 终端事件结果常量（严格对齐 JVM `AgentTerminalKind.name` 全大写口径）。
pub mod terminal_kind {
    pub const COMPLETED: &str = "COMPLETED";
    pub const FAILED: &str = "FAILED";
    pub const CANCELLED: &str = "CANCELLED";
    pub const INTERRUPTED: &str = "INTERRUPTED";
}

/// 运行触发来源枚举（严格对齐 JVM `RunSource` 全大写枚举）。
#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum RunSource {
    #[default]
    User,
    Schedule,
    Job,
    Subagent,
    External,
    Goal,
    Memory,
}

impl RunSource {
    pub fn parse_wire(raw: &str) -> Self {
        match raw.trim().to_ascii_uppercase().as_str() {
            "SCHEDULE" => Self::Schedule,
            "JOB" => Self::Job,
            "SUBAGENT" => Self::Subagent,
            "EXTERNAL" => Self::External,
            "GOAL" => Self::Goal,
            "MEMORY" => Self::Memory,
            _ => Self::User,
        }
    }

    pub fn as_wire_str(self) -> &'static str {
        match self {
            Self::User => "USER",
            Self::Schedule => "SCHEDULE",
            Self::Job => "JOB",
            Self::Subagent => "SUBAGENT",
            Self::External => "EXTERNAL",
            Self::Goal => "GOAL",
            Self::Memory => "MEMORY",
        }
    }
}

pub mod error_codes {
    pub const UNAUTHORIZED: &str = "UNAUTHORIZED";
    pub const FORBIDDEN: &str = "FORBIDDEN";
    pub const NOT_FOUND: &str = "NOT_FOUND";
    pub const BAD_REQUEST: &str = "BAD_REQUEST";
    pub const CONFLICT: &str = "CONFLICT";
    pub const TOO_MANY_REQUESTS: &str = "TOO_MANY_REQUESTS";
    pub const NOT_IMPLEMENTED: &str = "NOT_IMPLEMENTED";
    pub const INTERNAL_ERROR: &str = "INTERNAL_ERROR";
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ApiError {
    pub code: String,
    pub message: String,
    #[serde(default)]
    pub retryable: bool,
}

impl ApiError {
    pub fn new(code: impl Into<String>, message: impl Into<String>) -> Self {
        Self {
            code: code.into(),
            message: message.into(),
            retryable: false,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct HealthResponse {
    pub ok: bool,
    pub protocol_version: u32,
}

impl Default for HealthResponse {
    fn default() -> Self {
        Self {
            ok: true,
            protocol_version: PROTOCOL_VERSION,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ServerInfoResponse {
    pub node_id: String,
    pub name: String,
    pub os_name: String,
    pub arch: String,
    pub protocol_version: u32,
    #[serde(default)]
    pub capabilities: BTreeSet<String>,
    #[serde(default)]
    pub platform: String,
    #[serde(default = "default_runtime_mode")]
    pub runtime_mode: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub sandbox_backend: Option<String>,
    #[serde(default)]
    pub sandbox_ready: bool,
}

fn default_runtime_mode() -> String {
    "server".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct ServerEventEnvelope {
    pub seq: i64,
    pub timestamp_ms: i64,
    pub event: ServerEvent,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(tag = "type")]
pub enum ServerEvent {
    #[serde(rename = "heartbeat", rename_all = "camelCase")]
    Heartbeat {
        server_time_ms: i64,
        #[serde(default)]
        resumed: bool,
    },
    #[serde(rename = "invalidate", rename_all = "camelCase")]
    Invalidate {
        scope: String,
        #[serde(skip_serializing_if = "Option::is_none")]
        id: Option<String>,
        #[serde(skip_serializing_if = "Option::is_none")]
        reply_id: Option<String>,
        #[serde(skip_serializing_if = "Option::is_none")]
        message: Option<ChatMessage>,
        #[serde(skip_serializing_if = "Option::is_none")]
        versions: Option<Vec<String>>,
    },
    #[serde(rename = "display_started", rename_all = "camelCase")]
    DisplayStarted {
        session_id: String,
        #[serde(skip_serializing_if = "Option::is_none")]
        reply_id: Option<String>,
    },
    #[serde(rename = "display_ended", rename_all = "camelCase")]
    DisplayEnded {
        session_id: String,
        #[serde(skip_serializing_if = "Option::is_none")]
        reply_id: Option<String>,
    },
    #[serde(rename = "display_failed", rename_all = "camelCase")]
    DisplayFailed {
        session_id: String,
        message: String,
        #[serde(skip_serializing_if = "Option::is_none")]
        run_id: Option<String>,
    },
    #[serde(rename = "display_parts", rename_all = "camelCase")]
    DisplayParts {
        session_id: String,
        #[serde(skip_serializing_if = "Option::is_none")]
        reply_id: Option<String>,
        parts: Vec<ChatMessagePart>,
    },
    #[serde(rename = "display_parts_delta", rename_all = "camelCase")]
    DisplayPartsDelta {
        session_id: String,
        #[serde(skip_serializing_if = "Option::is_none")]
        reply_id: Option<String>,
        base_rev: i64,
        rev: i64,
        ops: Vec<PartPatch>,
    },
    #[serde(rename = "display_stats", rename_all = "camelCase")]
    DisplayStats {
        session_id: String,
        #[serde(skip_serializing_if = "Option::is_none")]
        reply_id: Option<String>,
        usage: WireTokenUsage,
        stats: GenerationStats,
    },
    #[serde(rename = "terminal", rename_all = "camelCase")]
    Terminal {
        session_id: String,
        run_id: String,
        kind: String,
        #[serde(skip_serializing_if = "Option::is_none")]
        reply_id: Option<String>,
        #[serde(skip_serializing_if = "Option::is_none")]
        message: Option<String>,
    },
    #[serde(rename = "live_state", rename_all = "camelCase")]
    LiveState {
        session_id: String,
        running: bool,
        #[serde(skip_serializing_if = "Option::is_none")]
        live: Option<LiveViewDto>,
        #[serde(skip_serializing_if = "Option::is_none")]
        goal: Option<serde_json::Value>,
    },
    #[serde(rename = "pending_queue", rename_all = "camelCase")]
    PendingQueueState {
        session_id: String,
        #[serde(default)]
        items: Vec<PendingMessageDto>,
    },
    #[serde(rename = "interactions", rename_all = "camelCase")]
    InteractionsSnapshot {
        session_id: String,
        #[serde(default)]
        approvals: Vec<ToolApprovalDto>,
        #[serde(default)]
        questions: Vec<PendingQuestionDto>,
    },
    #[serde(rename = "permission_state", rename_all = "camelCase")]
    PermissionState {
        session_id: String,
        state: SessionPermissionState,
    },
    #[serde(rename = "todo_state", rename_all = "camelCase")]
    TodoState {
        session_id: String,
        #[serde(default)]
        items: Vec<TodoItem>,
    },
    #[serde(rename = "session_snapshot", rename_all = "camelCase")]
    SessionSnapshot { snapshot: SessionSnapshotDto },
    #[serde(rename = "hook_executed", rename_all = "camelCase")]
    HookExecuted {
        session_id: String,
        hook_id: String,
        event: String,
        outcome: String,
        duration_ms: i64,
        #[serde(skip_serializing_if = "Option::is_none")]
        detail: Option<String>,
        #[serde(skip_serializing_if = "Option::is_none")]
        run_id: Option<String>,
    },
}

impl ServerEvent {
    pub fn session_id(&self) -> Option<&str> {
        match self {
            Self::Invalidate { scope, id, .. } => {
                if scope == invalidate_scopes::MESSAGES || scope == invalidate_scopes::SESSIONS {
                    id.as_deref()
                } else {
                    None
                }
            }
            Self::DisplayStarted { session_id, .. }
            | Self::DisplayEnded { session_id, .. }
            | Self::DisplayFailed { session_id, .. }
            | Self::DisplayParts { session_id, .. }
            | Self::DisplayPartsDelta { session_id, .. }
            | Self::DisplayStats { session_id, .. }
            | Self::Terminal { session_id, .. }
            | Self::LiveState { session_id, .. }
            | Self::PendingQueueState { session_id, .. }
            | Self::InteractionsSnapshot { session_id, .. }
            | Self::PermissionState { session_id, .. }
            | Self::TodoState { session_id, .. }
            | Self::HookExecuted { session_id, .. } => Some(session_id.as_str()),
            Self::SessionSnapshot { snapshot } => Some(snapshot.session_id.as_str()),
            Self::Heartbeat { .. } => None,
        }
    }
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "camelCase")]
pub struct ReportedTokens {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub input: Option<i64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub output: Option<i64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub read: Option<i64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub write: Option<i64>,
    #[serde(default)]
    pub exclusive_input: bool,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "camelCase")]
pub struct WireTokenUsage {
    #[serde(default)]
    pub prompt_tokens: i64,
    #[serde(default)]
    pub cached_tokens: i64,
    #[serde(default)]
    pub completion_tokens: i64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub reported: Option<ReportedTokens>,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "camelCase")]
pub struct ReplyContextBudget {
    #[serde(default)]
    pub prompt_tokens: i64,
    #[serde(default)]
    pub completion_tokens: i64,
    #[serde(default)]
    pub covered_reply_tokens: i64,
}

/// 任务级生成统计（严格对齐 JVM `GenerationStats` 7 字段）。
#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "camelCase")]
pub struct GenerationStats {
    #[serde(default)]
    pub request_count: i32,
    #[serde(default)]
    pub model_time_ms: i64,
    #[serde(default)]
    pub tool_time_ms: i64,
    #[serde(default)]
    pub ttft_sum_ms: i64,
    #[serde(default)]
    pub ttft_count: i32,
    #[serde(default)]
    pub interrupted: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub context_budget: Option<ReplyContextBudget>,
}

// ---- Core REST DTOs（严格对齐 core/server-api CoreDtos.kt）----

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct IdListDto {
    pub ids: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BoolResponseDto {
    pub ok: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenameDto {
    pub title: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NameDto {
    pub name: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct StringValueDto {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub value: Option<String>,
}

impl StringValueDto {
    pub fn some(value: impl Into<String>) -> Self {
        Self {
            value: Some(value.into()),
        }
    }

    pub fn none() -> Self {
        Self { value: None }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SetPinnedDto {
    pub pinned: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BatchPinnedDto {
    pub ids: Vec<String>,
    pub pinned: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AppendUserDto {
    pub id: String,
    pub parts: Vec<ChatMessagePart>,
    #[serde(default = "default_user_source")]
    pub source: String,
}

fn default_user_source() -> String {
    "user".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EditPartsDto {
    pub parts: Vec<ChatMessagePart>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UnfoldSummaryDto {
    pub summary_id: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AttachmentRefQueryDto {
    pub path: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct SelectionDto {
    #[serde(default)]
    pub model_id: String,
    #[serde(default)]
    pub assistant_id: String,
    #[serde(default)]
    pub session_id: String,
    #[serde(default = "default_true")]
    pub restore_last_session: bool,
}

impl Default for SelectionDto {
    fn default() -> Self {
        Self {
            model_id: String::new(),
            assistant_id: String::new(),
            session_id: String::new(),
            restore_last_session: true,
        }
    }
}

fn default_true() -> bool {
    true
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct SetSelectionDto {
    pub model_id: Option<String>,
    pub assistant_id: Option<String>,
    pub session_id: Option<String>,
}

// ---- Runtime & Live Chat DTOs（严格对齐 CoreDtos.kt）----

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct NewChatDto {
    #[serde(default)]
    pub assistant_id: String,
    #[serde(default)]
    pub model_id: String,
    /// 目标工作区 ID（优先于兼容字段 `workspace`）。
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub workspace_id: Option<String>,
    /// 未落户新会话页里用户显式修改过的稀疏 Class A 草稿补丁（仅含已改键，空数组/空串/false 均为显式有效覆写）。
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub draft_config: Option<serde_json::Value>,
    /// 兼容旧调用方传入工作区定位字段（不再接受全量默认 SessionConfig 冲毁全局/工作区默认）。
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub workspace: Option<serde_json::Value>,
    /// 未落户新会话软配置中用户显式选定的初始权限档位（仅作用于本会话，绝不落入全局或工作区默认）。
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub permission_mode: Option<crate::SessionPermission>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct GreetingPreviewDto {
    #[serde(default)]
    pub texts: Vec<String>,
    #[serde(default)]
    pub selected_index: i32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SendChatDto {
    #[serde(default)]
    pub session_id: Option<String>,
    #[serde(default)]
    pub new_chat: NewChatDto,
    pub parts: Vec<ChatMessagePart>,
    #[serde(default)]
    pub request_id: String,
    #[serde(default)]
    pub greeting: Option<GreetingPreviewDto>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SendChatResponseDto {
    pub accepted: bool,
    #[serde(default)]
    pub session_id: String,
    #[serde(default)]
    pub run_id: String,
    #[serde(default)]
    pub queued: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub message: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SubmitExternalDto {
    pub parts: Vec<ChatMessagePart>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RunIdResponseDto {
    pub run_id: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RegenerateDto {
    pub message_id: String,
    #[serde(default)]
    pub reply_id: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RegenerateResponseDto {
    #[serde(skip_serializing_if = "Option::is_none")]
    pub run_id: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EditMessageDto {
    pub message_id: String,
    pub text: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DeleteMessageDto {
    pub message_id: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SelectVersionDto {
    pub version_id: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct RetryDto {
    pub attempt: u32,
    pub max_attempts: u32,
    pub reason: String,
    pub delay_ms: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ActivityDto {
    pub hook_id: String,
    pub stage: String,
    pub label: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct LiveViewDto {
    #[serde(skip_serializing_if = "Option::is_none")]
    pub reply_id: Option<String>,
    pub phase: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub flow_node: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub retry: Option<RetryDto>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub run_id: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub output: Option<String>,
    #[serde(default)]
    pub awaiting_confirmation: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub activity: Option<ActivityDto>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct RunViewDto {
    pub run_id: String,
    pub session_id: String,
    pub source: RunSource,
    pub state: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub result_message_id: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub failure_code: Option<String>,
    #[serde(default)]
    pub started_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct PendingMessageDto {
    pub id: String,
    pub preview: String,
    pub kind: String,
    pub source: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub parts: Option<Vec<ChatMessagePart>>,
    #[serde(default)]
    pub texts: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Default)]
#[serde(rename_all = "camelCase")]
pub struct SessionSnapshotDto {
    pub session_id: String,
    #[serde(default)]
    pub running: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub live: Option<LiveViewDto>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub goal: Option<serde_json::Value>,
    #[serde(default)]
    pub approvals: Vec<ToolApprovalDto>,
    #[serde(default)]
    pub questions: Vec<PendingQuestionDto>,
    #[serde(default)]
    pub permission: SessionPermissionState,
    #[serde(default)]
    pub pending: Vec<PendingMessageDto>,
    #[serde(default)]
    pub todos: Vec<TodoItem>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub live_reply_id: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub live_reply_parts: Option<Vec<ChatMessagePart>>,
    #[serde(default)]
    pub live_reply_rev: i64,
}
