use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet};

// ── Subagents & Step-Level Durable Checkpoints (internal runtime snapshots) ──

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum SubagentStatus {
    Running,
    Completed,
    Aborted,
    Failed,
    Lost,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct SubagentSnapshot {
    pub agent_id: String,
    pub parent_session_id: String,
    pub child_session_id: String,
    pub title: String,
    pub status: SubagentStatus,
    pub require_result: bool,
    pub started_at: i64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub finished_at: Option<i64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub result_summary: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SubagentDispatchDto {
    pub parent_session_id: String,
    pub title: String,
    pub prompt: String,
    #[serde(default = "default_true")]
    pub require_result: bool,
    #[serde(default)]
    pub model_id: Option<String>,
    /// 可选权限收窄档位（`"plan"` / `"guarded"` / `"full"`），只收不放、不得宽于父会话当前权限。
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub permission_mode: Option<String>,
    /// 工作区隔离模式：`"inherit"`（默认共用父工作区）或 `"worktree"`（创建独立 Git Worktree 并行防踩脚）。
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub isolation: Option<String>,
    /// 可选步数上限（缺省 `None` = 无硬上限；指定正整数时达限自动禁用工具并文字软着陆）。
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub max_steps: Option<u32>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct RunCheckpoint {
    pub run_id: String,
    pub session_id: String,
    pub step: u32,
    pub status: String,
    pub updated_at: i64,
    #[serde(default)]
    pub pending_tool_calls: Vec<String>,
    #[serde(default)]
    pub partial_text: String,
    #[serde(default)]
    pub metadata: BTreeMap<String, String>,
}

// ── Automation Tasks (1:1 aligned with JVM `Automation.kt` & `AssetDtos.kt`) ─

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum AutomationKind {
    System,
    #[default]
    User,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum ExecutionKind {
    SessionWake,
    #[default]
    Child,
    Inject,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum AutomationPosition {
    BeforeReply,
    #[default]
    AfterReply,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum AutomationAction {
    #[default]
    Prompt,
    StoryScene,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(tag = "type")]
pub enum AutomationTrigger {
    #[serde(rename = "at", rename_all = "camelCase")]
    At { instant: i64 },
    #[serde(rename = "after", rename_all = "camelCase")]
    After { delay_seconds: i64 },
    #[serde(rename = "every", rename_all = "camelCase")]
    Every { interval_seconds: i64 },
    #[serde(rename = "daily", rename_all = "camelCase")]
    Daily { time: String, zone: String },
    #[serde(rename = "weekly", rename_all = "camelCase")]
    Weekly {
        time: String,
        zone: String,
        weekdays: BTreeSet<u32>,
    },
    #[serde(rename = "cron", rename_all = "camelCase")]
    Cron { expression: String, zone: String },
    #[serde(rename = "rounds", rename_all = "camelCase")]
    Rounds {
        #[serde(rename = "everyNTurns")]
        every_n_turns: i32,
    },
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct AutomationTask {
    pub id: String,
    pub title: String,
    #[serde(default)]
    pub kind: AutomationKind,
    #[serde(default = "default_true")]
    pub enabled: bool,
    #[serde(default)]
    pub triggers: Vec<AutomationTrigger>,
    #[serde(default = "default_global_anchor")]
    pub anchor_type: String,
    #[serde(default)]
    pub anchor_id: String,
    #[serde(default)]
    pub execution: ExecutionKind,
    #[serde(default)]
    pub model_id: String,
    #[serde(default)]
    pub preset_id: String,
    #[serde(default)]
    pub tool_groups: Vec<String>,
    #[serde(default = "default_true")]
    pub recurring: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub max_runs: Option<i32>,
    #[serde(default)]
    pub created_at: i64,
    #[serde(default)]
    pub updated_at: i64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub next_fire_at: Option<i64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub last_run_at: Option<i64>,
    #[serde(default)]
    pub run_count: i32,
    #[serde(default)]
    pub consecutive_misses: i32,
    #[serde(default)]
    pub action: AutomationAction,
    #[serde(default)]
    pub position: AutomationPosition,
    #[serde(default)]
    pub return_result: bool,
    #[serde(default)]
    pub preset_binding_required: bool,
    #[serde(default = "default_binding_overrides")]
    pub binding_overrides: serde_json::Value,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub resolved_config: Option<serde_json::Value>,
    #[serde(default = "default_true")]
    pub scope_available: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub recipe: Option<serde_json::Value>,
    #[serde(default)]
    pub prompt: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub cancel_on_job_id: Option<String>,
}

fn default_global_anchor() -> String {
    "GLOBAL".to_string()
}

fn default_binding_overrides() -> serde_json::Value {
    serde_json::json!({ "fields": {} })
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct AutomationConfigBaseResponseDto {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub baseline: Option<serde_json::Value>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AutomationCreateDto {
    pub task: AutomationTask,
    #[serde(default = "default_binding_overrides")]
    pub overrides: serde_json::Value,
    #[serde(default)]
    pub session_assistant_id: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AutomationScopeDto {
    pub anchor_type: String,
    #[serde(default)]
    pub anchor_id: String,
    #[serde(default)]
    pub assistant_id: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AutomationBindingPatchDto {
    pub field_name: String,
    #[serde(default)]
    pub values: Option<serde_json::Value>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct AutomationManualRunDto {
    #[serde(default)]
    pub session_id: String,
}

// ── Plugins & 3-Tier Installation Fence (Agent Plugins 1.0.0 + Mio `com.mine.mio/` extension) ─

/// 官方开放标准 Agent Plugins 1.0.0 Schema URL（2026-08 规范）。
pub const AGENT_PLUGINS_SCHEMA_V1: &str =
    "https://agent-plugins.org/schemas/1.0.0/plugin.schema.json";

/// Mio 官方反向域名扩展命名空间（存放 `extension.json` / `main.js` / `ui/`）。
pub const MIO_PLUGIN_NAMESPACE: &str = "com.mine.mio";

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, PartialOrd, Ord, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum PluginPermissionTier {
    #[default]
    Tier1Routine,
    Tier2Privacy,
    Tier3HighRisk,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Default)]
#[serde(rename_all = "camelCase")]
pub struct PluginToolSpec {
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default = "default_tool_schema")]
    pub input_schema: serde_json::Value,
    #[serde(default)]
    pub handler: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub access: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub execution_mode: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub timeout_ms: Option<i64>,
    #[serde(flatten)]
    pub extra: serde_json::Map<String, serde_json::Value>,
}

fn default_tool_schema() -> serde_json::Value {
    serde_json::json!({ "type": "object", "properties": {} })
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Default)]
#[serde(rename_all = "camelCase")]
pub struct PluginManifest {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub schema: Option<String>,
    pub id: String,
    pub name: String,
    #[serde(default = "default_version")]
    pub version: String,
    #[serde(default)]
    pub description: String,
    /// `com.mine.mio/` 扩展入口（如 `com.mine.mio/main.js`）；纯社区 Agent Plugin（仅 `skills/` + `mcp.json`）为空串。
    #[serde(default)]
    pub entry: String,
    /// 是否包含 Mio 专属 QuickJS 扩展命名空间 `com.mine.mio/`。
    #[serde(default)]
    pub has_mio_extension: bool,
    /// 来自标准 `mcp.json` 的 MCP 服务器声明（启用插件后自动并入 MCP 运行时）。
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub mcp_servers: Vec<crate::McpServer>,
    #[serde(default)]
    pub permissions: Vec<String>,
    #[serde(default)]
    pub tools: Vec<PluginToolSpec>,
    #[serde(default)]
    pub hooks: Vec<serde_json::Value>,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub settings: Vec<serde_json::Value>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub runtime: Option<serde_json::Value>,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub commands: Vec<serde_json::Value>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub ui: Option<serde_json::Value>,
    #[serde(flatten)]
    pub extra: serde_json::Map<String, serde_json::Value>,
}

fn default_version() -> String {
    "1.0.0".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct PluginRiskReport {
    pub tier: PluginPermissionTier,
    pub requires_second_confirm: bool,
    #[serde(default)]
    pub warnings: Vec<String>,
}

/// 已安装插件 DTO（严格对齐 JVM `InstalledPluginDto`，兼容附带可选 `manifest` + `risk` 供桌面三档围栏展示）。
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct InstalledPluginDto {
    pub manifest_json: String,
    #[serde(default)]
    pub script: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
    #[serde(default)]
    pub dir_path: String,
    #[serde(default)]
    pub skill_names: Vec<String>,
    #[serde(default = "default_true")]
    pub ui_enabled: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub manifest: Option<PluginManifest>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub risk: Option<PluginRiskReport>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct BrokenPluginDto {
    pub id: String,
    #[serde(default)]
    pub dir_path: String,
    #[serde(default)]
    pub reason: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct PluginListResponseDto {
    #[serde(default)]
    pub plugins: Vec<InstalledPluginDto>,
    #[serde(default)]
    pub broken: Vec<BrokenPluginDto>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StagedPluginDto {
    pub manifest_json: String,
    pub staging_path: String,
    #[serde(default)]
    pub keep_source: bool,
    #[serde(default)]
    pub skill_names: Vec<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub manifest: Option<PluginManifest>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub risk: Option<PluginRiskReport>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DevPluginDto {
    pub manifest_json: String,
    pub dir_path: String,
    pub env_name: String,
    #[serde(default)]
    pub skill_names: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginInstallRequestDto {
    pub staging_path: String,
    #[serde(default)]
    pub existing_tool_names: BTreeSet<String>,
    #[serde(default = "default_true")]
    pub remove_source: bool,
    #[serde(default)]
    pub confirm_high_risk: Option<bool>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginStageCleanupDto {
    pub staging_path: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginToggleDto {
    pub enabled: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginConfigValueDto {
    pub value: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct PluginUiInvokeRequestDto {
    #[serde(default)]
    pub args: serde_json::Map<String, serde_json::Value>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginUiInvokeResponseDto {
    pub result: serde_json::Value,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct PluginRuntimeStatusDto {
    pub plugin_id: String,
    pub state: String,
    #[serde(default)]
    pub detail: String,
    #[serde(default)]
    pub last_activity_at: i64,
}

// ── Media, Creations & Cloudflare R2 Settings (1:1 aligned with JVM `AssetDtos.kt`) ──

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum ImageCreationMode {
    Simple,
    Advanced,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum ImageCreationOrigin {
    Library,
    Toolcall,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ImageCreationSource {
    pub mode: ImageCreationMode,
    pub binding_id: String,
    pub origin: ImageCreationOrigin,
    pub prompt: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub session_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub operation_id: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct MediaImageEntryDto {
    pub reference: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub time: Option<i64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub width: Option<i32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub height: Option<i32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub creation: Option<ImageCreationSource>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MediaPublishCreationDto {
    pub base64: String,
    #[serde(default = "default_png_mime")]
    pub mime: String,
    pub source: ImageCreationSource,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "camelCase")]
pub struct MediaSettingsDto {
    #[serde(default)]
    pub cloud_output: bool,
    #[serde(default)]
    pub r2_endpoint: String,
    #[serde(default)]
    pub r2_bucket: String,
    #[serde(default)]
    pub connected: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ConnectR2Dto {
    pub endpoint: String,
    pub bucket: String,
    pub access_key: String,
    pub secret: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CloudOutputDto {
    pub enabled: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MediaUploadDto {
    pub name: String,
    #[serde(default = "default_png_mime")]
    pub mime: String,
    pub base64: String,
}

fn default_png_mime() -> String {
    "image/png".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MediaUploadResponseDto {
    pub reference: String,
    pub signed_path: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SignedMediaUrlDto {
    pub path: String,
    pub expires_at_epoch_sec: i64,
}

// ── Pure Standard Unencrypted ZIP v3 Backup (1:1 aligned with JVM `DataBackup.kt`) ─

pub const DATA_BACKUP_FORMAT_VERSION: i32 = 3;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct BackupDatabaseInfo {
    pub name: String,
    pub schema_version: i32,
    pub identity_hash: String,
    pub bytes: i64,
    pub sha256: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct BackupSection {
    pub name: String,
    pub file_count: i32,
    pub bytes: i64,
    pub sha256: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DataBackupManifest {
    #[serde(default = "default_backup_version")]
    pub format_version: i32,
    #[serde(default)]
    pub app_version_name: String,
    #[serde(default)]
    pub app_version_code: i64,
    #[serde(default)]
    pub exported_at: i64,
    #[serde(default)]
    pub device: String,
    #[serde(default)]
    pub files_dir: String,
    #[serde(default)]
    pub databases: Vec<BackupDatabaseInfo>,
    #[serde(default)]
    pub sections: Vec<BackupSection>,
    #[serde(default)]
    pub refs: BTreeMap<String, i32>,
}

fn default_backup_version() -> i32 {
    DATA_BACKUP_FORMAT_VERSION
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct BackupSectionEstimate {
    pub name: String,
    pub bytes: i64,
    pub file_count: i32,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DataBackupEstimate {
    pub total_bytes: i64,
    #[serde(default)]
    pub sections: Vec<BackupSectionEstimate>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DataBackupInspection {
    pub manifest: DataBackupManifest,
    pub format_version: i32,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(tag = "type")]
pub enum DataBackupResult {
    #[serde(rename = "exported", rename_all = "camelCase")]
    Exported { bytes: i64 },
    #[serde(rename = "needs_restart", rename_all = "camelCase")]
    NeedsRestart {
        #[serde(default, skip_serializing_if = "Option::is_none")]
        message: Option<String>,
    },
    #[serde(rename = "failed", rename_all = "camelCase")]
    Failed { message: String },
}

// ── Host Directory Browser ───────────────────────────────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct HostDirectoryRoot {
    pub id: String,
    pub label: String,
    pub path: String,
    #[serde(default)]
    pub is_default: bool,
    #[serde(default)]
    pub is_workspace: bool,
    #[serde(default = "default_true")]
    pub accessible: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct HostDirectoryRoots {
    #[serde(default)]
    pub os_name: String,
    #[serde(default)]
    pub default_path: String,
    #[serde(default)]
    pub roots: Vec<HostDirectoryRoot>,
    #[serde(default = "default_true")]
    pub host_access_granted: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub permission_hint: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct HostDirectoryEntry {
    pub name: String,
    pub path: String,
    #[serde(default = "default_true")]
    pub is_directory: bool,
    #[serde(default)]
    pub size_bytes: i64,
    #[serde(default)]
    pub has_project_instructions: bool,
    #[serde(default = "default_true")]
    pub writable: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct HostDirectoryListing {
    pub current_path: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub parent_path: Option<String>,
    #[serde(default)]
    pub entries: Vec<HostDirectoryEntry>,
    #[serde(default = "default_true")]
    pub can_create: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct HostDirectoryCreateDto {
    #[serde(default)]
    pub workspace_id: String,
    #[serde(default)]
    pub parent_path: String,
    pub name: String,
}

fn default_true() -> bool {
    true
}
