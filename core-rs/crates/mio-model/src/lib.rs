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
    "server".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct Assistant {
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

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
pub enum ProviderType {
    OpenAI,
    OpenAIResponses,
    Google,
    Claude,
}

impl ProviderType {
    pub fn parse_db(raw: &str) -> Self {
        match raw.trim() {
            "OpenAIResponses" => Self::OpenAIResponses,
            "Google" => Self::Google,
            "Claude" => Self::Claude,
            _ => Self::OpenAI,
        }
    }
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum ProviderKind {
    #[default]
    Model,
    Voice,
}

impl ProviderKind {
    pub fn parse_db(raw: &str) -> Self {
        match raw.trim().to_ascii_uppercase().as_str() {
            "VOICE" => Self::Voice,
            _ => Self::Model,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct Provider {
    pub id: String,
    pub name: String,
    #[serde(rename = "type")]
    pub provider_type: ProviderType,
    #[serde(default)]
    pub base_url: String,
    #[serde(default)]
    pub api_key: String,
    #[serde(default)]
    pub path: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
    #[serde(default)]
    pub kind: ProviderKind,
    #[serde(default = "default_true")]
    pub thinking_passback: bool,
}

fn default_true() -> bool {
    true
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum ModelType {
    #[default]
    Chat,
    Embedding,
    Image,
    Rerank,
    Tts,
    Asr,
}

impl ModelType {
    pub fn parse_db(raw: &str) -> Self {
        match raw.trim().to_ascii_uppercase().as_str() {
            "EMBEDDING" => Self::Embedding,
            "IMAGE" => Self::Image,
            "RERANK" => Self::Rerank,
            "TTS" => Self::Tts,
            "ASR" => Self::Asr,
            _ => Self::Chat,
        }
    }
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, PartialOrd, Ord)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Modality {
    Text,
    Image,
    Audio,
}

impl Modality {
    pub fn parse_list(raw: &str) -> BTreeSet<Self> {
        let mut out = BTreeSet::new();
        for token in raw.split(',').map(str::trim).filter(|s| !s.is_empty()) {
            match token.to_ascii_uppercase().as_str() {
                "TEXT" => {
                    out.insert(Self::Text);
                }
                "IMAGE" => {
                    out.insert(Self::Image);
                }
                "AUDIO" => {
                    out.insert(Self::Audio);
                }
                _ => {}
            }
        }
        if out.is_empty() {
            out.insert(Self::Text);
        }
        out
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct ModelInfo {
    pub id: String,
    pub wire_id: String,
    pub name: String,
    pub provider_id: String,
    #[serde(default)]
    pub provider_name: String,
    #[serde(rename = "type", default)]
    pub model_type: ModelType,
    #[serde(default)]
    pub input_modalities: BTreeSet<Modality>,
    #[serde(default)]
    pub output_modalities: BTreeSet<Modality>,
    #[serde(default)]
    pub context_tokens: i32,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub temperature: Option<f32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub top_p: Option<f32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub thinking: Option<serde_json::Value>,
    #[serde(default)]
    pub capability_config: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub max_output_tokens: Option<i32>,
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
    },
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn heartbeat_envelope_matches_kotlin_wire_shape() {
        let env = ServerEventEnvelope {
            seq: 0,
            timestamp_ms: 1700000000000,
            event: ServerEvent::Heartbeat {
                server_time_ms: 1700000000000,
                resumed: true,
            },
        };
        let v: serde_json::Value = serde_json::to_value(&env).unwrap();
        assert_eq!(v["seq"], 0);
        assert_eq!(v["timestampMs"], 1700000000000_i64);
        assert_eq!(v["event"]["type"], "heartbeat");
        assert_eq!(v["event"]["serverTimeMs"], 1700000000000_i64);
        assert_eq!(v["event"]["resumed"], true);
    }
}
