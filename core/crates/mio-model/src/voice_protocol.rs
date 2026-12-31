//! 全 11 种语音协议族单一权威表（TTS / ASR 共享协议解析、默认格式、鉴权样式与基址路径）。
//! 1:1 对齐 JVM `core/model/VoiceProtocol.kt`，供 `mio-db` 与 `mio-llm` 共同消费，消除各处字符串散落匹配。

use serde::{Deserialize, Serialize};

/// 语音协议鉴权头样式（声明式元数据，避免在各请求拼装处手写协议特判）。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum VoiceAuthStyle {
    /// 复用通用 `Authorization: Bearer <key>` 鉴权头。
    Bearer,
    /// ElevenLabs：`xi-api-key: <key>`。
    XiApiKey,
    /// Gemini：`x-goog-api-key: <key>`。
    GoogleApiKey,
    /// 豆包语音：`X-Api-Key` + `X-Api-Resource-Id` + `X-Api-Request-Id`。
    DoubaoHeaders,
}

/// 语音协议族声明式规格描述符。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct VoiceProtocolSpec {
    pub protocol: VoiceProtocol,
    pub canonical_name: &'static str,
    pub label: &'static str,
    pub default_tts_base_url: &'static str,
    pub default_tts_path: &'static str,
    pub default_tts_format: &'static str,
    pub fixed_tts_format: bool,
    pub default_voice: &'static str,
    pub default_asr_base_url: &'static str,
    pub default_asr_path: &'static str,
    pub tts_auth_style: VoiceAuthStyle,
    pub asr_auth_style: VoiceAuthStyle,
    pub supports_streaming_pcm: bool,
}

/// 全 11 种语音协议族（大小写/连字符/下划线不敏感归一化，支持全部厂商别名）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize, Default)]
pub enum VoiceProtocol {
    #[default]
    OpenAICompat,
    MiMo,
    Gemini,
    DeepSeek,
    MiniMax,
    Qwen,
    Grok,
    ElevenLabs,
    StepFun,
    FishAudio,
    Doubao,
}

impl VoiceProtocol {
    /// 严格解析协议名或已知别名（未知或空字符串返回 `None`）。
    pub fn try_parse(raw: &str) -> Option<Self> {
        let key = raw.trim().to_ascii_lowercase().replace(['-', '_', ' '], "");
        match key.as_str() {
            "openaicompat" | "openai" => Some(Self::OpenAICompat),
            "mimo" | "xiaomimimo" => Some(Self::MiMo),
            "gemini" | "geminitts" | "google" => Some(Self::Gemini),
            "deepseek" => Some(Self::DeepSeek),
            "minimax" => Some(Self::MiniMax),
            "qwen" | "aliyun" | "dashscope" => Some(Self::Qwen),
            "grok" | "xai" => Some(Self::Grok),
            "elevenlabs" => Some(Self::ElevenLabs),
            "stepfun" => Some(Self::StepFun),
            "fishaudio" | "fish" => Some(Self::FishAudio),
            "doubao" | "volcengine" | "bytedance" => Some(Self::Doubao),
            _ => None,
        }
    }

    /// 宽容解析协议名（未知值回落 `OpenAICompat`，用于兼容历史自定义协议配置）。
    pub fn parse(raw: &str) -> Self {
        Self::try_parse(raw).unwrap_or(Self::OpenAICompat)
    }

    pub const fn spec(self) -> VoiceProtocolSpec {
        match self {
            Self::OpenAICompat => VoiceProtocolSpec {
                protocol: Self::OpenAICompat,
                canonical_name: "OpenAICompat",
                label: "OpenAI 兼容",
                default_tts_base_url: "https://api.openai.com/v1",
                default_tts_path: "/audio/speech",
                default_tts_format: "mp3",
                fixed_tts_format: false,
                default_voice: "",
                default_asr_base_url: "https://api.openai.com/v1",
                default_asr_path: "/audio/transcriptions",
                tts_auth_style: VoiceAuthStyle::Bearer,
                asr_auth_style: VoiceAuthStyle::Bearer,
                supports_streaming_pcm: true,
            },
            Self::MiMo => VoiceProtocolSpec {
                protocol: Self::MiMo,
                canonical_name: "MiMo",
                label: "小米 MiMo",
                default_tts_base_url: "https://api.xiaomimimo.com/v1",
                default_tts_path: "/chat/completions",
                default_tts_format: "wav",
                fixed_tts_format: false,
                default_voice: "",
                default_asr_base_url: "https://api.xiaomimimo.com/v1",
                default_asr_path: "/chat/completions",
                tts_auth_style: VoiceAuthStyle::Bearer,
                asr_auth_style: VoiceAuthStyle::Bearer,
                supports_streaming_pcm: true,
            },
            Self::Gemini => VoiceProtocolSpec {
                protocol: Self::Gemini,
                canonical_name: "Gemini",
                label: "Gemini TTS",
                default_tts_base_url: "https://generativelanguage.googleapis.com",
                default_tts_path: "/v1beta/interactions",
                default_tts_format: "wav",
                fixed_tts_format: true,
                default_voice: "Kore",
                default_asr_base_url: "",
                default_asr_path: "",
                tts_auth_style: VoiceAuthStyle::GoogleApiKey,
                asr_auth_style: VoiceAuthStyle::GoogleApiKey,
                supports_streaming_pcm: true,
            },
            Self::DeepSeek => VoiceProtocolSpec {
                protocol: Self::DeepSeek,
                canonical_name: "DeepSeek",
                label: "DeepSeek",
                default_tts_base_url: "https://api.deepseek.com/v1",
                default_tts_path: "/tools/tts",
                default_tts_format: "wav",
                fixed_tts_format: true,
                default_voice: "stella",
                default_asr_base_url: "https://api.deepseek.com/v1",
                default_asr_path: "/tools/asr",
                tts_auth_style: VoiceAuthStyle::Bearer,
                asr_auth_style: VoiceAuthStyle::Bearer,
                supports_streaming_pcm: false,
            },
            Self::MiniMax => VoiceProtocolSpec {
                protocol: Self::MiniMax,
                canonical_name: "MiniMax",
                label: "MiniMax",
                default_tts_base_url: "https://api.minimax.cn/v1",
                default_tts_path: "/t2a_v2",
                default_tts_format: "mp3",
                fixed_tts_format: true,
                default_voice: "male-qn-qingse",
                default_asr_base_url: "",
                default_asr_path: "",
                tts_auth_style: VoiceAuthStyle::Bearer,
                asr_auth_style: VoiceAuthStyle::Bearer,
                supports_streaming_pcm: false,
            },
            Self::Qwen => VoiceProtocolSpec {
                protocol: Self::Qwen,
                canonical_name: "Qwen",
                label: "阿里云",
                default_tts_base_url: "https://dashscope.aliyuncs.com/api/v1",
                default_tts_path: "/services/aigc/multimodal-generation/generation",
                default_tts_format: "wav",
                fixed_tts_format: true,
                default_voice: "Cherry",
                default_asr_base_url: "https://dashscope.aliyuncs.com/compatible-mode/v1",
                default_asr_path: "/chat/completions",
                tts_auth_style: VoiceAuthStyle::Bearer,
                asr_auth_style: VoiceAuthStyle::Bearer,
                supports_streaming_pcm: false,
            },
            Self::Grok => VoiceProtocolSpec {
                protocol: Self::Grok,
                canonical_name: "Grok",
                label: "Grok",
                default_tts_base_url: "https://api.x.ai/v1",
                default_tts_path: "/tts",
                default_tts_format: "mp3",
                fixed_tts_format: true,
                default_voice: "eve",
                default_asr_base_url: "",
                default_asr_path: "",
                tts_auth_style: VoiceAuthStyle::Bearer,
                asr_auth_style: VoiceAuthStyle::Bearer,
                supports_streaming_pcm: false,
            },
            Self::ElevenLabs => VoiceProtocolSpec {
                protocol: Self::ElevenLabs,
                canonical_name: "ElevenLabs",
                label: "ElevenLabs",
                default_tts_base_url: "https://api.elevenlabs.io/v1",
                default_tts_path: "/text-to-speech/{voice_id}",
                default_tts_format: "mp3",
                fixed_tts_format: true,
                default_voice: "",
                default_asr_base_url: "",
                default_asr_path: "",
                tts_auth_style: VoiceAuthStyle::XiApiKey,
                asr_auth_style: VoiceAuthStyle::XiApiKey,
                supports_streaming_pcm: false,
            },
            Self::StepFun => VoiceProtocolSpec {
                protocol: Self::StepFun,
                canonical_name: "StepFun",
                label: "StepFun",
                default_tts_base_url: "https://api.stepfun.com/v1",
                default_tts_path: "/audio/speech",
                default_tts_format: "wav",
                fixed_tts_format: true,
                default_voice: "zixinnansheng",
                default_asr_base_url: "https://api.stepfun.com/v1",
                default_asr_path: "/audio/asr/sse",
                tts_auth_style: VoiceAuthStyle::Bearer,
                asr_auth_style: VoiceAuthStyle::Bearer,
                supports_streaming_pcm: false,
            },
            Self::FishAudio => VoiceProtocolSpec {
                protocol: Self::FishAudio,
                canonical_name: "FishAudio",
                label: "Fish Audio",
                default_tts_base_url: "https://api.fish.audio/v1",
                default_tts_path: "/tts",
                default_tts_format: "mp3",
                fixed_tts_format: true,
                default_voice: "",
                default_asr_base_url: "",
                default_asr_path: "",
                tts_auth_style: VoiceAuthStyle::Bearer,
                asr_auth_style: VoiceAuthStyle::Bearer,
                supports_streaming_pcm: false,
            },
            Self::Doubao => VoiceProtocolSpec {
                protocol: Self::Doubao,
                canonical_name: "Doubao",
                label: "豆包语音",
                default_tts_base_url: "https://openspeech.bytedance.com/api/v3",
                default_tts_path: "/tts/unidirectional",
                default_tts_format: "mp3",
                fixed_tts_format: true,
                default_voice: "",
                default_asr_base_url: "https://openspeech.bytedance.com/api/v3",
                default_asr_path: "/auc/bigmodel/recognize/flash",
                tts_auth_style: VoiceAuthStyle::DoubaoHeaders,
                asr_auth_style: VoiceAuthStyle::DoubaoHeaders,
                supports_streaming_pcm: false,
            },
        }
    }

    pub const fn canonical_name(self) -> &'static str {
        self.spec().canonical_name
    }

    pub const fn label(self) -> &'static str {
        self.spec().label
    }

    pub const fn default_tts_base_url(self) -> &'static str {
        self.spec().default_tts_base_url
    }

    pub const fn default_tts_path(self) -> &'static str {
        self.spec().default_tts_path
    }

    pub const fn default_tts_format(self) -> &'static str {
        self.spec().default_tts_format
    }

    pub const fn fixed_tts_format(self) -> bool {
        self.spec().fixed_tts_format
    }

    pub const fn default_voice(self) -> &'static str {
        self.spec().default_voice
    }

    pub const fn default_asr_base_url(self) -> &'static str {
        self.spec().default_asr_base_url
    }

    pub const fn default_asr_path(self) -> &'static str {
        self.spec().default_asr_path
    }

    pub const fn tts_auth_style(self) -> VoiceAuthStyle {
        self.spec().tts_auth_style
    }

    pub const fn asr_auth_style(self) -> VoiceAuthStyle {
        self.spec().asr_auth_style
    }

    pub const fn supports_streaming_pcm(self) -> bool {
        self.spec().supports_streaming_pcm
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_canonical_names_and_case_insensitive_aliases() {
        assert_eq!(VoiceProtocol::parse("geminitts"), VoiceProtocol::Gemini);
        assert_eq!(VoiceProtocol::parse("Google"), VoiceProtocol::Gemini);
        assert_eq!(VoiceProtocol::parse("gemini-tts"), VoiceProtocol::Gemini);
        assert_eq!(VoiceProtocol::parse("aliyun"), VoiceProtocol::Qwen);
        assert_eq!(VoiceProtocol::parse("DashScope"), VoiceProtocol::Qwen);
        assert_eq!(VoiceProtocol::parse("xiaomimimo"), VoiceProtocol::MiMo);
        assert_eq!(VoiceProtocol::parse("xiaomi_mimo"), VoiceProtocol::MiMo);
        assert_eq!(VoiceProtocol::parse("STEP-FUN"), VoiceProtocol::StepFun);
        assert_eq!(VoiceProtocol::parse("volcengine"), VoiceProtocol::Doubao);
        assert_eq!(VoiceProtocol::parse("xai"), VoiceProtocol::Grok);
        assert_eq!(VoiceProtocol::parse("fish"), VoiceProtocol::FishAudio);
        assert_eq!(VoiceProtocol::parse("unknown_proto"), VoiceProtocol::OpenAICompat);
    }

    #[test]
    fn try_parse_rejects_unknown_or_empty_protocols_while_specs_match_format_and_auth() {
        assert_eq!(VoiceProtocol::try_parse(""), None);
        assert_eq!(VoiceProtocol::try_parse("bogus_voice_vendor"), None);
        assert_eq!(VoiceProtocol::try_parse("gemini_tts"), Some(VoiceProtocol::Gemini));

        assert_eq!(VoiceProtocol::parse("geminitts").default_tts_format(), "wav");
        assert_eq!(VoiceProtocol::parse("dashscope").default_tts_format(), "wav");
        assert_eq!(VoiceProtocol::parse("xiaomimimo").default_tts_format(), "wav");
        assert_eq!(VoiceProtocol::parse("elevenlabs").default_tts_format(), "mp3");
        assert_eq!(VoiceProtocol::ElevenLabs.tts_auth_style(), VoiceAuthStyle::XiApiKey);
        assert_eq!(VoiceProtocol::Gemini.tts_auth_style(), VoiceAuthStyle::GoogleApiKey);
        assert_eq!(VoiceProtocol::Doubao.asr_auth_style(), VoiceAuthStyle::DoubaoHeaders);
        assert_eq!(VoiceProtocol::OpenAICompat.tts_auth_style(), VoiceAuthStyle::Bearer);
    }
}
