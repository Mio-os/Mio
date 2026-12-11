use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

// ── Subagents & Step-Level Durable Checkpoints ────────────────────────────────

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
}

/// 步级持久化检查点：支持长程 Agent 任务在进程崩溃或重启后识别中断点并续跑。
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

// ── Automation Tasks ──────────────────────────────────────────────────────────

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum AutomationTriggerKind {
    Cron,
    Interval,
    #[default]
    Manual,
    OnTurnComplete,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct AutomationTask {
    pub id: String,
    pub name: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
    #[serde(default)]
    pub trigger_kind: AutomationTriggerKind,
    #[serde(default)]
    pub cron_expr: String,
    #[serde(default)]
    pub interval_sec: u64,
    #[serde(default)]
    pub prompt: String,
    #[serde(default)]
    pub target_session_id: String,
    #[serde(default)]
    pub model_id: String,
    #[serde(default)]
    pub last_run_at: Option<i64>,
    #[serde(default)]
    pub next_run_at: Option<i64>,
    #[serde(default)]
    pub last_error: Option<String>,
    #[serde(default)]
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AutomationManualRunDto {
    #[serde(default)]
    pub session_id: String,
}

// ── Plugins & 3-Tier Installation Fence ───────────────────────────────────────

/// 插件安装期三档围栏（对齐 AGENTS.md §1.4）：一级常规 / 二级隐私提醒 / 三级高敏强制二次确认。
#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, PartialOrd, Ord, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum PluginPermissionTier {
    #[default]
    Tier1Routine,
    Tier2Privacy,
    Tier3HighRisk,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct PluginToolSpec {
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default = "default_tool_schema")]
    pub input_schema: serde_json::Value,
    #[serde(default)]
    pub handler: String,
}

fn default_tool_schema() -> serde_json::Value {
    serde_json::json!({ "type": "object", "properties": {} })
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct PluginManifest {
    pub id: String,
    pub name: String,
    #[serde(default = "default_version")]
    pub version: String,
    #[serde(default)]
    pub description: String,
    #[serde(default = "default_entry")]
    pub entry: String,
    #[serde(default)]
    pub permissions: Vec<String>,
    #[serde(default)]
    pub tools: Vec<PluginToolSpec>,
    #[serde(default)]
    pub hooks: Vec<String>,
}

fn default_version() -> String {
    "1.0.0".to_string()
}

fn default_entry() -> String {
    "main.js".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct PluginRiskReport {
    pub tier: PluginPermissionTier,
    pub requires_second_confirm: bool,
    #[serde(default)]
    pub warnings: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct InstalledPluginDto {
    pub manifest: PluginManifest,
    pub enabled: bool,
    pub dir_path: String,
    pub risk: PluginRiskReport,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StagedPluginDto {
    pub manifest: PluginManifest,
    pub staging_path: String,
    pub risk: PluginRiskReport,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginInstallRequestDto {
    pub staging_path: String,
    #[serde(default)]
    pub confirm_high_risk: bool,
    #[serde(default = "default_true")]
    pub remove_source: bool,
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

// ── Media & Signed URLs ───────────────────────────────────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct MediaImageEntryDto {
    pub reference: String,
    pub name: String,
    pub mime: String,
    pub size_bytes: u64,
    pub time: i64,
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

// ── Encrypted .mcb Backup ─────────────────────────────────────────────────────

pub const BACKUP_FORMAT_VERSION: u32 = 1;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct BackupFileEntry {
    pub path: String,
    pub bytes: u64,
    pub sha256: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct BackupManifest {
    pub format_version: u32,
    pub created_at: i64,
    pub node_id: String,
    pub encrypted: bool,
    pub files: Vec<BackupFileEntry>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct BackupExportDto {
    #[serde(default)]
    pub password: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BackupRestoreDto {
    pub base64: String,
    #[serde(default)]
    pub password: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BackupRestoreResultDto {
    pub ok: bool,
    pub restored_files: usize,
    pub manifest: BackupManifest,
}

// ── Host Directory Browser（1:1 对齐 JVM WorkEnv.kt / AssetDtos.kt）────────────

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
    pub workenv_id: String,
    #[serde(default)]
    pub parent_path: String,
    pub name: String,
}

fn default_true() -> bool {
    true
}
