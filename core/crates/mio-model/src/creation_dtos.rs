//! 语音与多模态创作 DTO（1:1 对齐 JVM `MediaGenDtos.kt` & `VoiceAndCreationRoutes.kt`）。

use crate::provider::Provider;
use serde::{Deserialize, Serialize};
use serde_json::{Map, Value};

// ── Voice (ASR / TTS / Gemini) ────────────────────────────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AsrTranscribeRequestDto {
    pub provider: Provider,
    pub model_name: String,
    pub audio_base64: String,
    #[serde(default = "default_audio_name")]
    pub file_name: String,
    #[serde(default)]
    pub language: String,
    #[serde(default)]
    pub prompt: String,
    #[serde(default = "default_voice_protocol")]
    pub protocol: String,
}

fn default_audio_name() -> String {
    "audio.wav".to_string()
}

fn default_voice_protocol() -> String {
    "OpenAICompat".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TtsSynthesizeRequestDto {
    pub provider: Provider,
    pub model_name: String,
    pub voice: String,
    pub text: String,
    #[serde(default = "default_tts_format")]
    pub response_format: String,
    #[serde(default = "default_voice_protocol")]
    pub protocol: String,
    #[serde(default)]
    pub instruction: String,
}

fn default_tts_format() -> String {
    "mp3".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct GeminiVoiceDto {
    pub id: String,
    pub display_name: String,
    #[serde(rename = "type")]
    pub voice_type: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct GeminiVoicesListRequestDto {
    pub profile: Value,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct GeminiVoiceReplicateRequestDto {
    pub profile: Value,
    pub name: String,
    pub sample_base64: String,
    pub consent_base64: String,
}

// ── Image / ComfyUI / Video Profiles & Tasks ──────────────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AdvancedImageAccessDto {
    pub profile: Value,
    #[serde(default)]
    pub api_key: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct VideoAccessDto {
    pub profile: Value,
    #[serde(default)]
    pub api_key: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SimpleImageGenRequestDto {
    pub provider: Provider,
    pub model_name: String,
    pub prompt: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AdvancedImageGenRequestDto {
    pub profile: Value,
    #[serde(default)]
    pub api_key: String,
    pub prompt: String,
    #[serde(default)]
    pub aspect_ratio: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComfyDefinitionsRequestDto {
    pub base: String,
    #[serde(default)]
    pub key: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComfyProfileTestRequestDto {
    pub base: String,
    #[serde(default)]
    pub key: String,
    pub graph: Value,
    #[serde(default)]
    pub args: Map<String, Value>,
    #[serde(default)]
    pub video: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ComfyImageJobDto {
    pub id: String,
    pub owner: String,
    pub state: String,
    #[serde(default)]
    pub detail: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub image: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComfyImageJobSubmitDto {
    pub source: Value,
    #[serde(default)]
    pub args: Map<String, Value>,
    #[serde(default)]
    pub owner: String,
    #[serde(default)]
    pub operation: String,
    #[serde(default)]
    pub offer: Option<Value>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct VideoTaskDto {
    pub id: String,
    pub owner: String,
    pub prompt: String,
    pub profile_name: String,
    pub phase: String,
    #[serde(default)]
    pub detail: String,
    #[serde(default)]
    pub updated: i64,
    #[serde(default)]
    pub duration_ms: i64,
    #[serde(default)]
    pub width: i32,
    #[serde(default)]
    pub height: i32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct VideoSubmitDto {
    pub profile_id: String,
    #[serde(default)]
    pub prompt: String,
    #[serde(default)]
    pub owner: String,
    #[serde(default)]
    pub operation: String,
    #[serde(default)]
    pub arguments: Option<Map<String, Value>>,
    #[serde(default)]
    pub offer: Option<Value>,
}
