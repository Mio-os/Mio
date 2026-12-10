use crate::chat::{ChatMessage, ChatMessagePart};
use serde::{Deserialize, Serialize};
use std::collections::BTreeSet;

pub const PROTOCOL_VERSION: u32 = 1;
pub const HEADER_PROTOCOL: &str = "X-Mio-Protocol";
pub const API_PREFIX: &str = "/api/v1";

pub mod capabilities {
    pub const CORE_CHAT: &str = "core.chat";
    pub const WORKENV: &str = "workenv";
    pub const KNOWLEDGE: &str = "knowledge";
    pub const MEMORY: &str = "memory";
    pub const SKILLS: &str = "skills";
    pub const PLUGINS: &str = "plugins";
    pub const AUTOMATION: &str = "automation";
    pub const MEDIA: &str = "media";
    pub const STATS: &str = "stats";
    pub const BROWSER: &str = "browser";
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
}

pub mod error_codes {
    pub const UNAUTHORIZED: &str = "UNAUTHORIZED";
    pub const NOT_FOUND: &str = "NOT_FOUND";
    pub const BAD_REQUEST: &str = "BAD_REQUEST";
    pub const CONFLICT: &str = "CONFLICT";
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
}

fn default_runtime_mode() -> String {
    "server-rs".to_string()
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
