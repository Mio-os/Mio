use serde::{Deserialize, Serialize};
use std::collections::BTreeSet;

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
pub enum ProviderType {
    OpenAI,
    OpenAIResponses,
    Google,
    GeminiInteractions,
    Claude,
}

impl ProviderType {
    pub fn parse_db(raw: &str) -> Self {
        match raw.trim().to_ascii_lowercase().as_str() {
            "openairesponses" | "openai_responses" | "openai-responses" => Self::OpenAIResponses,
            "google" | "gemini" => Self::Google,
            "geminiinteractions" | "gemini_interactions" | "gemini-interactions" => {
                Self::GeminiInteractions
            }
            "claude" | "anthropic" => Self::Claude,
            _ => Self::OpenAI,
        }
    }

    pub fn as_db_str(self) -> &'static str {
        match self {
            Self::OpenAI => "OpenAI",
            Self::OpenAIResponses => "OpenAIResponses",
            Self::Google => "Google",
            Self::GeminiInteractions => "GeminiInteractions",
            Self::Claude => "Claude",
        }
    }

    pub fn default_base_url(self) -> &'static str {
        match self {
            Self::OpenAI | Self::OpenAIResponses => "https://api.openai.com/v1",
            Self::Google => "https://generativelanguage.googleapis.com/v1beta",
            Self::GeminiInteractions => "https://generativelanguage.googleapis.com/v1",
            Self::Claude => "https://api.anthropic.com/v1",
        }
    }

    pub fn default_path(self) -> &'static str {
        match self {
            Self::OpenAI => "/chat/completions",
            Self::OpenAIResponses => "/responses",
            Self::Google => "/models",
            Self::GeminiInteractions => "/interactions",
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

    /// 对齐 JVM `ProviderKind.allows(ModelType)`：区分通用模型提供商与语音专用渠道允许挂载的模型类型。
    pub fn allows(self, model_type: ModelType) -> bool {
        match self {
            Self::Model => matches!(
                model_type,
                ModelType::Chat | ModelType::Embedding | ModelType::Image | ModelType::Rerank
            ),
            Self::Voice => matches!(model_type, ModelType::Tts | ModelType::Asr),
        }
    }

    /// 远端模型目录启发式定型（双核单一口径，严格遵守 `ProviderKind::allows` 边界）：
    /// - 通用模型提供商（`Model`）绝不将远端条目误判为 `Tts`/`Asr`；
    /// - 语音渠道（`Voice`）仅产出 `Tts`/`Asr`。
    pub fn infer_model_type(self, wire_id: &str) -> ModelType {
        const RULES: &[(&[&str], ModelType)] = &[
            (&["embed"], ModelType::Embedding),
            (&["rerank"], ModelType::Rerank),
            (&["tts"], ModelType::Tts),
            (&["whisper", "transcribe", "asr"], ModelType::Asr),
            (&["image", "dall-e", "imagen", "flux"], ModelType::Image),
        ];
        let lower = wire_id.trim().to_ascii_lowercase();
        let candidate = RULES
            .iter()
            .find_map(|(keywords, kind)| {
                keywords
                    .iter()
                    .any(|kw| lower.contains(kw))
                    .then_some(*kind)
            })
            .unwrap_or(ModelType::Chat);
        if self.allows(candidate) {
            candidate
        } else {
            match self {
                Self::Model => ModelType::Chat,
                Self::Voice => ModelType::Tts,
            }
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct Provider {
    #[serde(default)]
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
    #[serde(default)]
    pub protocol_config: String,
}

impl Default for Provider {
    fn default() -> Self {
        Self {
            id: String::new(),
            name: String::new(),
            provider_type: ProviderType::OpenAI,
            base_url: String::new(),
            api_key: String::new(),
            path: String::new(),
            enabled: true,
            kind: ProviderKind::Model,
            thinking_passback: true,
            protocol_config: String::new(),
        }
    }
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
    #[serde(default)]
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn provider_kind_allows_and_infers_model_types_within_bounds() {
        assert!(ProviderKind::Model.allows(ModelType::Chat));
        assert!(ProviderKind::Model.allows(ModelType::Embedding));
        assert!(ProviderKind::Model.allows(ModelType::Image));
        assert!(ProviderKind::Model.allows(ModelType::Rerank));
        assert!(!ProviderKind::Model.allows(ModelType::Tts));
        assert!(!ProviderKind::Model.allows(ModelType::Asr));

        assert!(ProviderKind::Voice.allows(ModelType::Tts));
        assert!(ProviderKind::Voice.allows(ModelType::Asr));
        assert!(!ProviderKind::Voice.allows(ModelType::Chat));
        assert!(!ProviderKind::Voice.allows(ModelType::Image));

        // 正例：图像、嵌入、重排与聊天模型在通用 MODEL 提供商下精准定型
        assert_eq!(ProviderKind::Model.infer_model_type("gpt-image-1"), ModelType::Image);
        assert_eq!(ProviderKind::Model.infer_model_type("dall-e-3"), ModelType::Image);
        assert_eq!(ProviderKind::Model.infer_model_type("imagen-3.0-generate-002"), ModelType::Image);
        assert_eq!(ProviderKind::Model.infer_model_type("flux-1.1-pro"), ModelType::Image);
        assert_eq!(ProviderKind::Model.infer_model_type("text-embedding-3-large"), ModelType::Embedding);
        assert_eq!(ProviderKind::Model.infer_model_type("bge-reranker-v2"), ModelType::Rerank);
        assert_eq!(ProviderKind::Model.infer_model_type("gpt-5"), ModelType::Chat);

        // 反例：通用 MODEL 提供商遇到 tts/whisper/asr 绝不可越界归为 Tts/Asr
        assert_eq!(ProviderKind::Model.infer_model_type("gpt-4o-mini-tts"), ModelType::Chat);
        assert_eq!(ProviderKind::Model.infer_model_type("whisper-1"), ModelType::Chat);
        assert_eq!(ProviderKind::Model.infer_model_type("gpt-4o-transcribe"), ModelType::Chat);

        // 正反例：VOICE 渠道仅允许 Tts/Asr，其余回退 Tts
        assert_eq!(ProviderKind::Voice.infer_model_type("tts-1-hd"), ModelType::Tts);
        assert_eq!(ProviderKind::Voice.infer_model_type("whisper-large-v3"), ModelType::Asr);
        assert_eq!(ProviderKind::Voice.infer_model_type("paraformer-asr"), ModelType::Asr);
        assert_eq!(ProviderKind::Voice.infer_model_type("cosyvoice-v2"), ModelType::Tts);
    }

    #[test]
    fn gemini_interactions_provider_type_and_protocol_config_default_roundtrip() {
        assert_eq!(
            ProviderType::parse_db("GeminiInteractions"),
            ProviderType::GeminiInteractions
        );
        assert_eq!(
            ProviderType::GeminiInteractions.as_db_str(),
            "GeminiInteractions"
        );
        assert_eq!(
            ProviderType::GeminiInteractions.default_base_url(),
            "https://generativelanguage.googleapis.com/v1"
        );
        assert_eq!(
            ProviderType::GeminiInteractions.default_path(),
            "/interactions"
        );

        // 大小写与下划线变体均可宽容解析，未知值仍安全回退 OpenAI
        assert_eq!(ProviderType::parse_db("claude"), ProviderType::Claude);
        assert_eq!(ProviderType::parse_db("CLAUDE"), ProviderType::Claude);
        assert_eq!(
            ProviderType::parse_db("openai_responses"),
            ProviderType::OpenAIResponses
        );
        assert_eq!(
            ProviderType::parse_db("GEMINI_INTERACTIONS"),
            ProviderType::GeminiInteractions
        );
        assert_eq!(ProviderType::parse_db("google"), ProviderType::Google);
        assert_eq!(ProviderType::parse_db("UnknownProto"), ProviderType::OpenAI);

        let p = Provider {
            id: "p_gi".into(),
            name: "Gemini GA".into(),
            provider_type: ProviderType::GeminiInteractions,
            ..Default::default()
        };
        assert_eq!(
            p.request_endpoint(),
            "https://generativelanguage.googleapis.com/v1/interactions"
        );
        assert_eq!(p.protocol_config, "");

        // 省略 protocolConfig 字段的旧 JSON 可无损反序列化为空串
        let legacy_json = r#"{"id":"p1","name":"Legacy","type":"GeminiInteractions"}"#;
        let parsed: Provider = serde_json::from_str(legacy_json).unwrap();
        assert_eq!(parsed.provider_type, ProviderType::GeminiInteractions);
        assert_eq!(parsed.protocol_config, "");
        assert!(parsed.enabled);
        assert!(parsed.thinking_passback);
    }
}
