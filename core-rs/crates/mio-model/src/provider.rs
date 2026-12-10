use serde::{Deserialize, Serialize};
use std::collections::BTreeSet;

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

    pub fn as_db_str(self) -> &'static str {
        match self {
            Self::OpenAI => "OpenAI",
            Self::OpenAIResponses => "OpenAIResponses",
            Self::Google => "Google",
            Self::Claude => "Claude",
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

    pub fn as_db_str(self) -> &'static str {
        match self {
            Self::Model => "MODEL",
            Self::Voice => "VOICE",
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

    pub fn as_db_str(self) -> &'static str {
        match self {
            Self::Chat => "CHAT",
            Self::Embedding => "EMBEDDING",
            Self::Image => "IMAGE",
            Self::Rerank => "RERANK",
            Self::Tts => "TTS",
            Self::Asr => "ASR",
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

    pub fn encode_list(set: &BTreeSet<Self>) -> String {
        if set.is_empty() {
            return "TEXT".to_string();
        }
        set.iter()
            .map(|m| match m {
                Self::Text => "TEXT",
                Self::Image => "IMAGE",
                Self::Audio => "AUDIO",
            })
            .collect::<Vec<_>>()
            .join(",")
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
