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

    pub fn default_base_url(self) -> &'static str {
        match self {
            Self::OpenAI | Self::OpenAIResponses => "https://api.openai.com/v1",
            Self::Google => "https://generativelanguage.googleapis.com/v1beta",
            Self::Claude => "https://api.anthropic.com/v1",
        }
    }

    pub fn default_path(self) -> &'static str {
        match self {
            Self::OpenAI => "/chat/completions",
            Self::OpenAIResponses => "/responses",
            Self::Google => "/models",
            Self::Claude => "/messages",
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

impl Provider {
    /// 基址：配置优先、协议默认兜底，去尾斜杠。
    pub fn request_base_url(&self) -> String {
        let base = if self.base_url.trim().is_empty() {
            self.provider_type.default_base_url()
        } else {
            self.base_url.trim()
        };
        base.trim_end_matches('/').to_string()
    }

    /// 端点路径：配置优先、协议默认兜底，规范前导斜杠（空路径返回空串）。
    pub fn request_path(&self) -> String {
        let raw = if self.path.trim().is_empty() {
            self.provider_type.default_path()
        } else {
            self.path.trim()
        };
        let route = raw.trim_start_matches('/');
        if route.is_empty() {
            String::new()
        } else {
            format!("/{route}")
        }
    }

    /// 完整请求地址：`{baseUrl}{path}`。
    pub fn request_endpoint(&self) -> String {
        format!("{}{}", self.request_base_url(), self.request_path())
    }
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
    Video,
    Rerank,
    Tts,
    Asr,
}

impl ModelType {
    pub fn parse_db(raw: &str) -> Self {
        match raw.trim().to_ascii_uppercase().as_str() {
            "EMBEDDING" => Self::Embedding,
            "IMAGE" => Self::Image,
            "VIDEO" => Self::Video,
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
            Self::Video => "VIDEO",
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
