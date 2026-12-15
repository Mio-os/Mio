use serde::{Deserialize, Serialize};

pub const WORKENV_READ_MAX_BYTES: usize = 512 * 1024;
pub const NODE_FILE_READ_MAX_BYTES: usize = 2 * 1024 * 1024;

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum WorkEnvKind {
    AndroidProot,
    #[default]
    HostSandbox,
    HostDirect,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WorkEnv {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub created_at: i64,
    #[serde(default)]
    pub updated_at: i64,
    #[serde(default)]
    pub kind: WorkEnvKind,
    #[serde(default)]
    pub host_path: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WorkEnvExtension {
    #[serde(default)]
    pub global: bool,
    #[serde(default)]
    pub native_shell: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WorkEnvCapability {
    pub abi: String,
    pub ripgrep: bool,
    pub toybox: bool,
    #[serde(default)]
    pub detail: String,
    #[serde(default)]
    pub proot: bool,
    #[serde(default)]
    pub rootfs_status: String,
    #[serde(default)]
    pub os_name: String,
    #[serde(default)]
    pub shell_name: String,
    #[serde(default = "default_true")]
    pub supports_container: bool,
}

fn default_true() -> bool {
    true
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WorkEnvStats {
    pub file_count: i32,
    pub total_bytes: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WorkEnvFileEntry {
    pub name: String,
    pub rel_path: String,
    pub is_directory: bool,
    #[serde(default)]
    pub size_bytes: i64,
    #[serde(default)]
    pub last_modified: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WorkEnvFileText {
    pub text: String,
    #[serde(default)]
    pub truncated: bool,
    #[serde(default)]
    pub total_bytes: i64,
    #[serde(default)]
    pub binary: bool,
    #[serde(default = "default_utf8")]
    pub encoding: String,
}

fn default_utf8() -> String {
    "UTF-8".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CreateHostWorkEnvDto {
    pub name: String,
    pub host_path: String,
    #[serde(default)]
    pub direct_access: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkEnvWriteTextDto {
    pub rel_path: String,
    pub content: String,
    #[serde(default = "default_utf8")]
    pub encoding_name: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkEnvCreateEntryDto {
    pub rel_dir: String,
    pub name: String,
    pub is_directory: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkEnvImportDto {
    pub rel_dir: String,
    pub name: String,
    pub base64: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct NodeFileStat {
    pub path: String,
    pub name: String,
    pub size_bytes: i64,
    pub mime_type: String,
    pub is_text: bool,
    #[serde(default)]
    pub last_modified: i64,
    #[serde(default)]
    pub etag: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct NodeFileText {
    pub path: String,
    pub name: String,
    pub text: String,
    #[serde(default = "default_utf8")]
    pub encoding: String,
    #[serde(default)]
    pub total_bytes: i64,
    #[serde(default)]
    pub truncated: bool,
}

// ── PRoot Linux 容器管理 DTO（1:1 对齐 Kotlin `PlatformDtos.kt`）────────────────

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct LinuxEnvSnapshotDto {
    #[serde(default)]
    pub default_container_url: String,
    #[serde(default)]
    pub statuses: std::collections::BTreeMap<String, serde_json::Value>,
    #[serde(default)]
    pub install_failures: std::collections::BTreeMap<String, String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct LinuxEnvActionRequestDto {
    #[serde(default)]
    pub url: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct LinuxEnvActionResponseDto {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
    #[serde(default)]
    pub accepted: bool,
    #[serde(default)]
    pub path: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub image_info: Option<serde_json::Value>,
}
