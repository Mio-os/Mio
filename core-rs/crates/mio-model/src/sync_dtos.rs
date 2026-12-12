use crate::chat::{ChatMessage, ChatMessagePart};
use crate::provider::Provider;
use crate::tools::{McpServer, ToolDefinitionDto};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet};

// ── Provider Network Helpers ──────────────────────────────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RemoteModelsRequestDto {
    pub provider: Provider,
    #[serde(default)]
    pub force_refresh: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProviderTestRequestDto {
    pub provider: Provider,
    pub model_id: String,
    #[serde(default = "default_ping")]
    pub prompt: String,
    #[serde(default = "default_test_max_tokens")]
    pub max_tokens: i32,
}

fn default_ping() -> String {
    "ping".to_string()
}

fn default_test_max_tokens() -> i32 {
    16
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ProviderTestResponseDto {
    pub ok: bool,
    #[serde(default)]
    pub text: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

// ── Session & Runtime Command DTOs ────────────────────────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SessionBranchResponseDto {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub session_id: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ChooseModelDto {
    #[serde(default)]
    pub session_id: Option<String>,
    #[serde(default)]
    pub assistant_id: String,
    pub model_id: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StopAndSendPendingDto {
    pub expected_run_id: String,
    pub pending_id: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SubmitCardDto {
    pub text: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct TakePendingResponseDto {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub parts: Option<Vec<ChatMessagePart>>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CompressResponseDto {
    pub outcome: String,
    #[serde(default)]
    pub folded_count: i32,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub reason: Option<String>,
    #[serde(default)]
    pub chain: Vec<ChatMessage>,
    #[serde(default)]
    pub pruned_calls: i32,
    #[serde(default)]
    pub freed_tokens: i32,
}

// ── Background Jobs & Active Automations ──────────────────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct JobArtifactDto {
    pub kind: String,
    pub uri: String,
    #[serde(default)]
    pub label: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct BackgroundJobSnapshotDto {
    pub id: String,
    #[serde(default)]
    pub env_id: String,
    #[serde(default)]
    pub command: String,
    pub state: String,
    pub started_at: i64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub finished_at: Option<i64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub exit: Option<i32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
    #[serde(default = "default_shell_kind")]
    pub kind: String,
    #[serde(default)]
    pub title: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub session_id: Option<String>,
    #[serde(default)]
    pub summary: String,
    #[serde(default)]
    pub artifacts: Vec<JobArtifactDto>,
    #[serde(default = "default_cancel_action")]
    pub cancel_action: String,
}

fn default_shell_kind() -> String {
    "SHELL".to_string()
}

fn default_cancel_action() -> String {
    "CANCEL".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct JobOutputResponseDto {
    #[serde(default)]
    pub output: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ActiveBackgroundRunDto {
    pub run_id: String,
    pub session_id: String,
    pub title: String,
    pub started_at: i64,
}

// ── User Profile ──────────────────────────────────────────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct UserProfileDto {
    pub name: String,
    #[serde(default)]
    pub persona: String,
    #[serde(default)]
    pub avatar_version: String,
    #[serde(default)]
    pub has_avatar: bool,
}

impl Default for UserProfileDto {
    fn default() -> Self {
        Self {
            name: "Mio 用户".to_string(),
            persona: String::new(),
            avatar_version: String::new(),
            has_avatar: false,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct UserProfilePatchDto {
    #[serde(default)]
    pub name: Option<String>,
    #[serde(default)]
    pub persona: Option<String>,
    #[serde(default)]
    pub clear_avatar: bool,
}

// ── Tool Settings & Vercel Gateway ────────────────────────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ToolSettingsDto {
    #[serde(default)]
    pub vercel_gateway_api_key: String,
    #[serde(default)]
    pub hanime_cookie: String,
    #[serde(default)]
    pub mcp_long_task_server_ids: BTreeSet<String>,
    #[serde(default, rename = "mcpOAuthTokens")]
    pub mcp_o_auth_tokens: BTreeMap<String, String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct McpLongTaskToggleDto {
    pub server_id: String,
    pub enabled: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct McpOAuthTokenDto {
    pub server_id: String,
    #[serde(default)]
    pub token_json: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct VercelGatewayRequestDto {
    #[serde(default)]
    pub query: Option<String>,
    #[serde(default)]
    pub url: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct VercelGatewayResponseDto {
    pub ok: bool,
    #[serde(default)]
    pub text: String,
    #[serde(default)]
    pub source_urls: Vec<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub failure: Option<String>,
}

// ── Permission Environment & Workspace Sources ────────────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct PermissionEnvironmentDto {
    #[serde(default)]
    pub workspace_id: String,
    #[serde(default = "default_none_storage")]
    pub storage: String,
    #[serde(default)]
    pub external_path: String,
    #[serde(default)]
    pub native_shell: bool,
    #[serde(default)]
    pub binding_id: String,
    #[serde(default)]
    pub workspace_path: String,
}

fn default_none_storage() -> String {
    "NONE".to_string()
}

impl Default for PermissionEnvironmentDto {
    fn default() -> Self {
        Self {
            workspace_id: String::new(),
            storage: "NONE".to_string(),
            external_path: String::new(),
            native_shell: false,
            binding_id: String::new(),
            workspace_path: String::new(),
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct WorkspaceSourcesRequestDto {
    #[serde(default)]
    pub session_id: String,
    #[serde(default)]
    pub config: serde_json::Value,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WorkspaceInstructionEntryDto {
    pub path: String,
    pub enabled: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WorkspaceNoticeDto {
    pub path: String,
    pub reason: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WorkspaceSourcesResponseDto {
    #[serde(default = "default_true")]
    pub available: bool,
    #[serde(default)]
    pub instructions: Vec<WorkspaceInstructionEntryDto>,
    #[serde(default)]
    pub skills: Vec<String>,
    #[serde(default)]
    pub notices: Vec<WorkspaceNoticeDto>,
}

fn default_true() -> bool {
    true
}

// ── Usage Stats & Storage Stats ───────────────────────────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct UsageMetrics {
    #[serde(default)]
    pub prompt_tokens: i64,
    #[serde(default)]
    pub completion_tokens: i64,
    #[serde(default)]
    pub cached_tokens: i64,
    #[serde(default)]
    pub user_messages: i64,
    #[serde(default)]
    pub assistant_messages: i64,
    #[serde(default)]
    pub request_count: i64,
    #[serde(default)]
    pub model_time_ms: i64,
    #[serde(default)]
    pub tool_time_ms: i64,
    #[serde(default)]
    pub ttft_sum_ms: i64,
    #[serde(default)]
    pub ttft_count: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DailyUsagePoint {
    pub day: String,
    #[serde(default)]
    pub prompt_tokens: i64,
    #[serde(default)]
    pub completion_tokens: i64,
    #[serde(default)]
    pub cached_tokens: i64,
    #[serde(default)]
    pub user_messages: i64,
    #[serde(default)]
    pub assistant_messages: i64,
    #[serde(default)]
    pub request_count: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct AssistantUsageSummary {
    pub assistant_id: String,
    pub name: String,
    #[serde(default)]
    pub avatar: String,
    #[serde(default)]
    pub prompt_tokens: i64,
    #[serde(default)]
    pub completion_tokens: i64,
    #[serde(default)]
    pub cached_tokens: i64,
    #[serde(default)]
    pub user_messages: i64,
    #[serde(default)]
    pub assistant_messages: i64,
    #[serde(default)]
    pub request_count: i64,
    #[serde(default)]
    pub session_count: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ModelUsageSummary {
    pub model_wire_id: String,
    #[serde(default)]
    pub display_name: String,
    #[serde(default)]
    pub provider_type: String,
    #[serde(default)]
    pub prompt_tokens: i64,
    #[serde(default)]
    pub completion_tokens: i64,
    #[serde(default)]
    pub cached_tokens: i64,
    #[serde(default)]
    pub assistant_messages: i64,
    #[serde(default)]
    pub request_count: i64,
    #[serde(default)]
    pub model_time_ms: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct UsageNodeProfile {
    #[serde(default)]
    pub first_used_at: i64,
    #[serde(default)]
    pub active_days: i32,
    #[serde(default)]
    pub total_sessions_created: i64,
    #[serde(default)]
    pub current_main_sessions: i32,
    #[serde(default)]
    pub current_subagent_sessions: i32,
    #[serde(default)]
    pub assistant_count: i32,
    #[serde(default)]
    pub model_count: i32,
    #[serde(default)]
    pub provider_count: i32,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct UsageStats {
    #[serde(default)]
    pub today: UsageMetrics,
    #[serde(default)]
    pub last7_days: UsageMetrics,
    #[serde(default)]
    pub last30_days: UsageMetrics,
    #[serde(default)]
    pub total: UsageMetrics,
    #[serde(default)]
    pub daily_series: Vec<DailyUsagePoint>,
    #[serde(default)]
    pub by_assistant: Vec<AssistantUsageSummary>,
    #[serde(default)]
    pub by_model: Vec<ModelUsageSummary>,
    #[serde(default)]
    pub by_assistant_today: Vec<AssistantUsageSummary>,
    #[serde(default)]
    pub by_model_today: Vec<ModelUsageSummary>,
    #[serde(default)]
    pub by_assistant7d: Vec<AssistantUsageSummary>,
    #[serde(default)]
    pub by_model7d: Vec<ModelUsageSummary>,
    #[serde(default)]
    pub by_assistant30d: Vec<AssistantUsageSummary>,
    #[serde(default)]
    pub by_model30d: Vec<ModelUsageSummary>,
    #[serde(default)]
    pub node_profile: UsageNodeProfile,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct AssistantUsage {
    pub assistant_id: String,
    pub assistant_name: String,
    #[serde(default)]
    pub assistant_avatar: String,
    #[serde(default)]
    pub text_bytes: i64,
    #[serde(default)]
    pub image_bytes: i64,
    #[serde(default)]
    pub document_bytes: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct StorageStats {
    #[serde(default)]
    pub text_bytes: i64,
    #[serde(default)]
    pub image_bytes: i64,
    #[serde(default)]
    pub document_bytes: i64,
    #[serde(default)]
    pub text_char_count: i64,
    #[serde(default)]
    pub image_count: i32,
    #[serde(default)]
    pub document_count: i32,
    #[serde(default)]
    pub assistant_usages: Vec<AssistantUsage>,
}

// ── Storage Cleaner, Media Info & Attachments ─────────────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct OrphanCategoryReportDto {
    pub category: String,
    pub item_count: i32,
    pub bytes: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct OrphanScanReportDto {
    #[serde(default)]
    pub categories: Vec<OrphanCategoryReportDto>,
    #[serde(default)]
    pub scanned_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct OrphanCleanRequestDto {
    #[serde(default)]
    pub categories: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct OrphanCleanResultDto {
    #[serde(default)]
    pub deleted_items: i32,
    #[serde(default)]
    pub freed_bytes: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct GalleryImageStorageDto {
    pub count: i32,
    pub local_bytes: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct MediaImageInfoDto {
    pub title: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub sha256: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub mime: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub size_bytes: Option<i64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub width: Option<i32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub height: Option<i32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub time: Option<i64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub description: Option<String>,
    #[serde(default)]
    pub has_cloud_object: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub source_url: Option<String>,
    #[serde(default)]
    pub deleted: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub original_file_name: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SweepOrphansRequestDto {
    #[serde(default = "default_keep_younger_ms")]
    pub keep_younger_than_ms: i64,
}

fn default_keep_younger_ms() -> i64 {
    5 * 60 * 1000
}

impl Default for SweepOrphansRequestDto {
    fn default() -> Self {
        Self {
            keep_younger_than_ms: default_keep_younger_ms(),
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct SweepOrphansResponseDto {
    #[serde(default)]
    pub deleted: i32,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct StoredDocumentDto {
    pub url: String,
    pub name: String,
    pub size_bytes: i64,
    pub last_modified: i64,
}

// ── MCP Runtime & OAuth 2.1 DTOs ──────────────────────────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct McpServerStatusDto {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub protocol_version: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub mode: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub server_name: Option<String>,
    #[serde(default)]
    pub supports_tasks: bool,
    #[serde(default)]
    pub auth_required: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub auth_challenge: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub error_message: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct McpRuntimeSnapshotDto {
    #[serde(default)]
    pub connection_states: BTreeMap<String, String>,
    #[serde(default)]
    pub server_statuses: BTreeMap<String, McpServerStatusDto>,
    #[serde(default)]
    pub cached_tool_counts: BTreeMap<String, i32>,
    #[serde(default)]
    pub cached_tools: Vec<ToolDefinitionDto>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct McpServerActionDto {
    pub server: McpServer,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct McpAppResourceDto {
    pub uri: String,
    pub html: String,
    #[serde(default = "default_mcp_app_mime")]
    pub mime_type: String,
    #[serde(default)]
    pub connect_domains: BTreeSet<String>,
    #[serde(default)]
    pub resource_domains: BTreeSet<String>,
}

fn default_mcp_app_mime() -> String {
    "text/html;profile=mcp-app".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct McpReadResourceDto {
    pub server: McpServer,
    pub uri: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct McpCallAppToolDto {
    pub server: McpServer,
    pub name: String,
    #[serde(default)]
    pub arguments: serde_json::Map<String, serde_json::Value>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct McpCallAppToolResponseDto {
    pub result: serde_json::Value,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct McpOAuthStateDto {
    #[serde(default)]
    pub authorized_server_ids: BTreeSet<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct McpOAuthStartRequestDto {
    pub server: McpServer,
    #[serde(default)]
    pub www_authenticate: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct McpOAuthStartResponseDto {
    pub authorize_url: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct McpOAuthCallbackRequestDto {
    pub uri: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct McpOAuthCallbackResponseDto {
    pub handled: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub server_id: Option<String>,
    #[serde(default)]
    pub success: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub error_message: Option<String>,
}

// ── Indexed Session Logs ──────────────────────────────────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct IndexedSessionEventDto {
    pub event: crate::knowledge::SessionEvent,
    pub segment: i32,
    pub offset: i64,
    pub bytes: i32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SessionLogPageRequestDto {
    #[serde(default)]
    pub before: Option<IndexedSessionEventDto>,
    #[serde(default = "default_log_page_limit")]
    pub limit: usize,
}

fn default_log_page_limit() -> usize {
    100
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SessionLogDetailRequestDto {
    pub entry: IndexedSessionEventDto,
}
