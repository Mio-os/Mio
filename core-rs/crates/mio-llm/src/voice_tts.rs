//! 全 11 种协议族 TTS 语音合成与真流式 PCM（MiMo / Gemini SSE + OpenAI 兼容）。
//! 1:1 对齐 JVM `core/network/voice/{TtsWireRequest,TtsRepositoryImpl,TtsAudioResponse,GeminiTtsWire,GeminiTtsResponse,MiMoPcmStream,TtsWave}.kt`。

use crate::client::read_capped_error_body;
use crate::traced_http::TracedHttpClient;
use crate::util::{auth_headers, http_failure_message};
use crate::voice_tts_parse::{pump_gemini_pcm_stream, pump_mimo_pcm_stream};
use crate::wire_trace::extract_error_detail;
pub use crate::voice_tts_parse::{
    check_tts_wav, parse_mimo_tts_audio, parse_minimax_audio, parse_qwen_audio_url,
    read_doubao_audio, read_gemini_wav,
};
use futures_util::StreamExt;
use mio_model::{Provider, ProviderType};
use reqwest::header::{HeaderName, HeaderValue, ACCEPT, CONTENT_TYPE};
use serde_json::{json, Value};
use std::time::Duration;
use tokio::sync::mpsc;
use uuid::Uuid;

const TTS_TIMEOUT: Duration = Duration::from_secs(60);

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum VoiceProtocol {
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
    pub fn parse(raw: &str) -> Self {
        let key = raw.trim().to_ascii_lowercase().replace(['-', '_', ' '], "");
        match key.as_str() {
            "mimo" | "xiaomimimo" => Self::MiMo,
            "gemini" | "geminitts" | "google" => Self::Gemini,
            "deepseek" => Self::DeepSeek,
            "minimax" => Self::MiniMax,
            "qwen" | "aliyun" | "dashscope" => Self::Qwen,
            "grok" | "xai" => Self::Grok,
            "elevenlabs" => Self::ElevenLabs,
            "stepfun" => Self::StepFun,
            "fishaudio" | "fish" => Self::FishAudio,
            "doubao" | "volcengine" | "bytedance" => Self::Doubao,
            _ => Self::OpenAICompat,
        }
    }

    pub fn label(self) -> &'static str {
        match self {
            Self::OpenAICompat => "OpenAI 兼容",
            Self::MiMo => "小米 MiMo",
            Self::Gemini => "Gemini TTS",
            Self::DeepSeek => "DeepSeek",
            Self::MiniMax => "MiniMax",
            Self::Qwen => "阿里云",
            Self::Grok => "Grok",
            Self::ElevenLabs => "ElevenLabs",
            Self::StepFun => "StepFun",
            Self::FishAudio => "Fish Audio",
            Self::Doubao => "豆包语音",
        }
    }

    pub fn default_tts_base_url(self) -> &'static str {
        match self {
            Self::OpenAICompat => "https://api.openai.com/v1",
            Self::MiMo => "https://api.xiaomimimo.com/v1",
            Self::Gemini => "https://generativelanguage.googleapis.com",
            Self::DeepSeek => "https://api.deepseek.com/v1",
            Self::MiniMax => "https://api.minimax.cn/v1",
            Self::Qwen => "https://dashscope.aliyuncs.com/api/v1",
            Self::Grok => "https://api.x.ai/v1",
            Self::ElevenLabs => "https://api.elevenlabs.io/v1",
            Self::StepFun => "https://api.stepfun.com/v1",
            Self::FishAudio => "https://api.fish.audio/v1",
            Self::Doubao => "https://openspeech.bytedance.com/api/v3",
        }
    }

    pub fn default_tts_path(self) -> &'static str {
        match self {
            Self::OpenAICompat | Self::StepFun => "/audio/speech",
            Self::MiMo => "/chat/completions",
            Self::Gemini => "/v1beta/interactions",
            Self::DeepSeek => "/tools/tts",
            Self::MiniMax => "/t2a_v2",
            Self::Qwen => "/services/aigc/multimodal-generation/generation",
            Self::Grok | Self::FishAudio => "/tts",
            Self::ElevenLabs => "/text-to-speech/{voice_id}",
            Self::Doubao => "/tts/unidirectional",
        }
    }

    pub fn default_tts_format(self) -> &'static str {
        match self {
            Self::MiMo | Self::Gemini | Self::DeepSeek | Self::Qwen | Self::StepFun => "wav",
            _ => "mp3",
        }
    }

    pub fn fixed_tts_format(self) -> bool {
        !matches!(self, Self::OpenAICompat | Self::MiMo)
    }

    pub fn default_voice(self) -> &'static str {
        match self {
            Self::Gemini => "Kore",
            Self::DeepSeek => "stella",
            Self::MiniMax => "male-qn-qingse",
            Self::Qwen => "Cherry",
            Self::Grok => "eve",
            Self::StepFun => "zixinnansheng",
            _ => "",
        }
    }

    pub fn default_asr_base_url(self) -> &'static str {
        match self {
            Self::OpenAICompat => "https://api.openai.com/v1",
            Self::MiMo => "https://api.xiaomimimo.com/v1",
            Self::DeepSeek => "https://api.deepseek.com/v1",
            Self::Qwen => "https://dashscope.aliyuncs.com/compatible-mode/v1",
            Self::StepFun => "https://api.stepfun.com/v1",
            Self::Doubao => "https://openspeech.bytedance.com/api/v3",
            _ => "",
        }
    }

    pub fn default_asr_path(self) -> &'static str {
        match self {
            Self::OpenAICompat => "/audio/transcriptions",
            Self::MiMo | Self::Qwen => "/chat/completions",
            Self::DeepSeek => "/tools/asr",
            Self::Doubao => "/auc/bigmodel/recognize/flash",
            Self::StepFun => "/audio/asr/sse",
            _ => "",
        }
    }
}

pub(crate) fn resolve_voice_url(
    provider: &Provider,
    default_base: &str,
    default_path: &str,
) -> String {
    let base = provider.base_url.trim().trim_end_matches('/');
    let base = if base.is_empty() { default_base } else { base };
    let path_raw = if !provider.path.trim().is_empty() {
        provider.path.trim()
    } else {
        default_path
    };
    let clean = path_raw.trim_start_matches('/');
    if clean.is_empty() || base.ends_with(&format!("/{clean}")) {
        base.to_string()
    } else {
        format!("{base}/{clean}")
    }
}

struct BuiltTtsRequest {
    url: String,
    headers: Vec<(String, String)>,
    body_bytes: Vec<u8>,
}

#[allow(clippy::too_many_arguments)]
fn build_tts_request(
    provider: &Provider,
    protocol: VoiceProtocol,
    model: &str,
    voice: &str,
    text: &str,
    format: &str,
    instruction: &str,
    stream: bool,
) -> Result<BuiltTtsRequest, String> {
    if text.trim().is_empty() {
        return Err("待合成文本为空".to_string());
    }
    if provider.provider_type != ProviderType::OpenAI {
        return Err("语音合成需要专用语音配置".to_string());
    }

    let mut url = resolve_voice_url(
        provider,
        protocol.default_tts_base_url(),
        protocol.default_tts_path(),
    );
    let mut headers: Vec<(String, String)> = Vec::new();
    let api_key = provider.api_key.trim();

    match protocol {
        VoiceProtocol::ElevenLabs => {
            if !url.contains("{voice_id}") {
                return Err("ElevenLabs 端点路径须包含 {voice_id}".to_string());
            }
            if voice.trim().is_empty() {
                return Err("ElevenLabs 未填音色 ID".to_string());
            }
            let encoded_voice: String = voice
                .trim()
                .bytes()
                .flat_map(|b| {
                    if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~') {
                        vec![b as char]
                    } else {
                        format!("%{b:02X}").chars().collect()
                    }
                })
                .collect();
            url = url.replace("{voice_id}", &encoded_voice);
            let sep = if url.contains('?') { '&' } else { '?' };
            url.push_str(&format!("{sep}output_format=mp3_44100_128"));
            headers.push(("xi-api-key".into(), api_key.into()));
        }
        VoiceProtocol::Gemini => {
            headers.push(("x-goog-api-key".into(), api_key.into()));
        }
        VoiceProtocol::Doubao => {
            headers.push(("X-Api-Key".into(), api_key.into()));
            headers.push(("X-Api-Resource-Id".into(), model.into()));
            headers.push(("X-Api-Request-Id".into(), Uuid::new_v4().to_string()));
        }
        _ => {
            headers.extend(auth_headers(provider));
            if protocol == VoiceProtocol::FishAudio {
                headers.push(("model".into(), model.into()));
            }
        }
    }
    if stream {
        headers.push((ACCEPT.as_str().into(), "text/event-stream".into()));
    }

    let effective_voice = if voice.trim().is_empty() {
        protocol.default_voice()
    } else {
        voice.trim()
    };
    let effective_format = if stream {
        format
    } else if protocol.fixed_tts_format() || format.trim().is_empty() {
        protocol.default_tts_format()
    } else {
        format.trim()
    };

    let payload = build_tts_payload(
        protocol,
        model,
        effective_voice,
        text,
        effective_format,
        instruction,
        stream,
    );
    let body_bytes =
        serde_json::to_vec(&payload).map_err(|e| format!("序列化 TTS 请求失败：{e}"))?;

    if protocol == VoiceProtocol::DeepSeek
        && (text.chars().count() > 5_000 || body_bytes.len() > 64 * 1024)
    {
        return Err("DeepSeek 单段文本超长，请缩短文本".to_string());
    }

    Ok(BuiltTtsRequest {
        url,
        headers,
        body_bytes,
    })
}

fn build_tts_payload(
    protocol: VoiceProtocol,
    model: &str,
    voice: &str,
    text: &str,
    format: &str,
    instruction: &str,
    stream: bool,
) -> Value {
    match protocol {
        VoiceProtocol::Gemini => {
            let mut text_part = json!({ "type": "text", "text": text });
            if !instruction.trim().is_empty() {
                text_part["annotations"] =
                    json!([{ "type": "speech_metadata", "style": instruction }]);
            }
            json!({
                "model": model,
                "stream": stream,
                "input": [{ "type": "user_input", "content": [text_part] }],
                "response_format": { "type": "audio" },
                "generation_config": { "speech_config": [{ "voice": voice }] }
            })
        }
        VoiceProtocol::OpenAICompat => {
            let mut obj = json!({
                "model": model,
                "input": text,
                "response_format": format,
            });
            if !voice.is_empty() {
                obj["voice"] = json!(voice);
            }
            obj
        }
        VoiceProtocol::StepFun => {
            let mut obj = json!({
                "model": model,
                "input": text,
                "response_format": format,
                "language": "zh",
            });
            if !voice.is_empty() {
                obj["voice"] = json!(voice);
            }
            obj
        }
        VoiceProtocol::MiMo => {
            let mut messages = Vec::new();
            if !instruction.trim().is_empty() {
                messages.push(json!({ "role": "user", "content": instruction }));
            }
            messages.push(json!({ "role": "assistant", "content": text }));
            let mut audio = json!({ "format": format });
            if !voice.is_empty() {
                audio["voice"] = json!(voice);
            }
            json!({
                "model": model,
                "messages": messages,
                "audio": audio,
                "stream": stream,
            })
        }
        VoiceProtocol::DeepSeek => json!({
            "text": text,
            "voice_id": voice,
            "format": format,
            "filter_markdown": true,
        }),
        VoiceProtocol::MiniMax => json!({
            "text": text,
            "model": model,
            "stream": false,
            "output_format": "hex",
            "voice_setting": { "voice_id": voice },
            "audio_setting": { "format": format },
        }),
        VoiceProtocol::Qwen => json!({
            "model": model,
            "input": { "text": text, "voice": voice },
        }),
        VoiceProtocol::Grok => json!({
            "text": text,
            "voice_id": voice,
            "language": "auto",
            "output_format": { "codec": format },
        }),
        VoiceProtocol::ElevenLabs => json!({
            "text": text,
            "model_id": model,
        }),
        VoiceProtocol::FishAudio => json!({
            "text": text,
            "reference_id": voice,
            "format": format,
        }),
        VoiceProtocol::Doubao => json!({
            "req_params": {
                "text": text,
                "speaker": voice,
                "audio_params": { "format": format },
            }
        }),
    }
}

fn tts_http_error(protocol: VoiceProtocol, status: u16, detail: &str) -> String {
    if protocol == VoiceProtocol::Gemini && matches!(status, 400 | 404) {
        return format!(
            "Gemini TTS HTTP {status}，请检查模型与音色；云端音色可重新获取后选用"
        );
    }
    let msg = if protocol == VoiceProtocol::DeepSeek {
        match status {
            400 => {
                if detail.contains("Content Exists Risk") {
                    "文本未通过内容审核".to_string()
                } else {
                    "没有可朗读的文本或请求参数无效".to_string()
                }
            }
            429 => "语音合成并发已达上限".to_string(),
            503 => "语音合成服务繁忙".to_string(),
            504 => "语音合成超时".to_string(),
            _ => http_failure_message(status),
        }
    } else {
        http_failure_message(status)
    };
    let snippet = if matches!(protocol, VoiceProtocol::Qwen | VoiceProtocol::Gemini) {
        None
    } else {
        extract_error_detail(detail)
    };
    match snippet {
        Some(s) => format!("{}：{msg}｜{s}", protocol.label()),
        None => format!("{}：{msg}", protocol.label()),
    }
}

/// 全协议一次性 TTS 语音合成（11 协议完整对齐 JVM）。
#[allow(clippy::too_many_arguments)]
pub async fn synthesize_tts_protocol(
    http: &TracedHttpClient,
    provider: &Provider,
    protocol_str: &str,
    model: &str,
    voice: &str,
    text: &str,
    response_format: &str,
    instruction: &str,
) -> Result<Vec<u8>, String> {
    let protocol = VoiceProtocol::parse(protocol_str);
    let built = build_tts_request(
        provider,
        protocol,
        model,
        voice,
        text,
        response_format,
        instruction,
        false,
    )?;

    let raw_bytes = if matches!(protocol, VoiceProtocol::Qwen | VoiceProtocol::Gemini) {
        send_private_post(http.inner(), &built, protocol).await?
    } else {
        send_traced_post(http, &built, protocol).await?
    };

    let audio = match protocol {
        VoiceProtocol::Qwen => {
            let text_body = String::from_utf8(raw_bytes)
                .map_err(|_| "阿里云返回了无法识别的合成响应".to_string())?;
            let download_url = parse_qwen_audio_url(&text_body)?;
            let resp = http
                .inner()
                .get(&download_url)
                .timeout(TTS_TIMEOUT)
                .send()
                .await
                .map_err(|e| format!("阿里云：语音连接失败或响应提前断开（{e}）"))?;
            if !resp.status().is_success() {
                return Err(tts_http_error(protocol, resp.status().as_u16(), ""));
            }
            let wav = resp
                .bytes()
                .await
                .map_err(|e| format!("阿里云：读取音频流失败（{e}）"))?
                .to_vec();
            check_tts_wav(wav, protocol.label(), false)?
        }
        VoiceProtocol::Gemini => {
            let text_body = String::from_utf8(raw_bytes)
                .map_err(|_| "Gemini 返回无效的语音响应".to_string())?;
            read_gemini_wav(&text_body)?
        }
        VoiceProtocol::MiMo => parse_mimo_tts_audio(&raw_bytes)?,
        VoiceProtocol::DeepSeek => check_tts_wav(raw_bytes, protocol.label(), true)?,
        VoiceProtocol::MiniMax => {
            let text_body = String::from_utf8(raw_bytes)
                .map_err(|_| "MiniMax 返回了无法识别的合成响应".to_string())?;
            parse_minimax_audio(&text_body)?
        }
        VoiceProtocol::Doubao => read_doubao_audio(&raw_bytes)?,
        _ => raw_bytes,
    };

    if audio.is_empty() {
        return Err(format!("{} 返回空音频", protocol.label()));
    }
    Ok(audio)
}

/// 真流式 PCM 合成：MiMo SSE、Gemini SSE（16-bit 帧对齐）、以及 OpenAI 兼容原始 PCM 流。
pub async fn stream_tts_pcm_protocol(
    http: &TracedHttpClient,
    provider: &Provider,
    protocol_str: &str,
    model: &str,
    voice: &str,
    text: &str,
    instruction: &str,
) -> Result<mpsc::Receiver<Result<Vec<u8>, String>>, String> {
    let protocol = VoiceProtocol::parse(protocol_str);
    let is_sse_pcm = matches!(protocol, VoiceProtocol::MiMo | VoiceProtocol::Gemini);
    if !is_sse_pcm && protocol != VoiceProtocol::OpenAICompat {
        return Err("此语音配置不支持流式朗读".to_string());
    }

    let fmt = if is_sse_pcm { "pcm16" } else { "pcm" };
    let built = build_tts_request(
        provider,
        protocol,
        model,
        voice,
        text,
        fmt,
        instruction,
        is_sse_pcm,
    )?;

    let mut req = http
        .inner()
        .post(&built.url)
        .timeout(TTS_TIMEOUT)
        .header(CONTENT_TYPE, "application/json")
        .body(built.body_bytes);
    for (k, v) in &built.headers {
        if let (Ok(name), Ok(val)) = (
            HeaderName::from_bytes(k.as_bytes()),
            HeaderValue::from_str(v),
        ) {
            req = req.header(name, val);
        }
    }

    let resp = req
        .send()
        .await
        .map_err(|e| format!("{}：语音连接失败或响应提前断开（{e}）", protocol.label()))?;
    if !resp.status().is_success() {
        let code = resp.status().as_u16();
        let detail = read_capped_error_body(resp).await;
        return Err(tts_http_error(protocol, code, &detail));
    }

    let (tx, rx) = mpsc::channel::<Result<Vec<u8>, String>>(16);
    tokio::spawn(async move {
        let mut byte_stream = resp.bytes_stream();
        if protocol == VoiceProtocol::OpenAICompat {
            let mut any = false;
            while let Some(item) = byte_stream.next().await {
                match item {
                    Ok(chunk) if !chunk.is_empty() => {
                        any = true;
                        if tx.send(Ok(chunk.to_vec())).await.is_err() {
                            return;
                        }
                    }
                    Ok(_) => {}
                    Err(e) => {
                        let _ = tx.send(Err(format!("OpenAI 兼容流式音频中断：{e}"))).await;
                        return;
                    }
                }
            }
            if !any {
                let _ = tx.send(Err("OpenAI 兼容未返回音频数据".to_string())).await;
            }
            return;
        }

        let res = if protocol == VoiceProtocol::Gemini {
            pump_gemini_pcm_stream(&mut byte_stream, &tx).await
        } else {
            pump_mimo_pcm_stream(&mut byte_stream, &tx).await
        };
        if let Err(e) = res {
            let _ = tx.send(Err(e)).await;
        }
    });

    Ok(rx)
}

async fn send_traced_post(
    http: &TracedHttpClient,
    built: &BuiltTtsRequest,
    protocol: VoiceProtocol,
) -> Result<Vec<u8>, String> {
    let mut req = http
        .post(&built.url)
        .timeout(TTS_TIMEOUT)
        .header(CONTENT_TYPE, "application/json")
        .body(built.body_bytes.clone());
    for (k, v) in &built.headers {
        if let (Ok(name), Ok(val)) = (
            HeaderName::from_bytes(k.as_bytes()),
            HeaderValue::from_str(v),
        ) {
            req = req.header(name, val);
        }
    }
    let resp = req
        .send()
        .await
        .map_err(|e| format!("{}：语音连接失败或响应提前断开（{e}）", protocol.label()))?;
    if !resp.status().is_success() {
        let code = resp.status().as_u16();
        let detail = resp.read_error_body().await;
        return Err(tts_http_error(protocol, code, &detail));
    }
    resp.bytes()
        .await
        .map_err(|e| format!("{}：语音响应读取失败（{e}）", protocol.label()))
}

async fn send_private_post(
    client: &reqwest::Client,
    built: &BuiltTtsRequest,
    protocol: VoiceProtocol,
) -> Result<Vec<u8>, String> {
    let mut req = client
        .post(&built.url)
        .timeout(TTS_TIMEOUT)
        .header(CONTENT_TYPE, "application/json")
        .body(built.body_bytes.clone());
    for (k, v) in &built.headers {
        if let (Ok(name), Ok(val)) = (
            HeaderName::from_bytes(k.as_bytes()),
            HeaderValue::from_str(v),
        ) {
            req = req.header(name, val);
        }
    }
    let resp = req
        .send()
        .await
        .map_err(|e| format!("{}：语音连接失败或响应提前断开（{e}）", protocol.label()))?;
    if !resp.status().is_success() {
        let code = resp.status().as_u16();
        let detail = read_capped_error_body(resp).await;
        return Err(tts_http_error(protocol, code, &detail));
    }
    resp.bytes()
        .await
        .map(|b| b.to_vec())
        .map_err(|e| format!("{}：语音响应读取失败（{e}）", protocol.label()))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tts_request_builders_match_protocol_wire_shapes() {
        let p = Provider {
            id: "v".into(),
            name: "V".into(),
            provider_type: ProviderType::OpenAI,
            base_url: String::new(),
            api_key: "sk-1".into(),
            path: String::new(),
            enabled: true,
            kind: mio_model::ProviderKind::Voice,
            thinking_passback: false,
        };
        let el = build_tts_request(&p, VoiceProtocol::ElevenLabs, "eleven_v2", "v123", "hi", "mp3", "", false).unwrap();
        assert!(el.url.contains("/text-to-speech/v123?output_format=mp3_44100_128"));
        assert!(el.headers.iter().any(|(k, v)| k == "xi-api-key" && v == "sk-1"));

        let mimo = build_tts_request(&p, VoiceProtocol::MiMo, "mimo-tts", "cherry", "hello", "wav", "happy tone", true).unwrap();
        let body: Value = serde_json::from_slice(&mimo.body_bytes).unwrap();
        assert_eq!(body["messages"][0]["role"], "user");
        assert_eq!(body["messages"][0]["content"], "happy tone");
        assert_eq!(body["messages"][1]["role"], "assistant");
        assert_eq!(body["messages"][1]["content"], "hello");
        assert_eq!(body["stream"], true);
    }

    #[test]
    fn tts_http_error_preserves_content_exists_risk_and_strips_raw_json_or_html() {
        let risk = tts_http_error(
            VoiceProtocol::DeepSeek,
            400,
            r#"{"error":{"message":"Content Exists Risk: blocked"}}"#,
        );
        assert!(risk.contains("文本未通过内容审核"), "got: {risk}");
        assert!(risk.contains("Content Exists Risk: blocked"), "got: {risk}");
        assert!(!risk.contains('{'), "must not leak raw JSON: {risk}");

        let opaque_risk = tts_http_error(
            VoiceProtocol::DeepSeek,
            400,
            r#"{"code":"Content Exists Risk"}"#,
        );
        assert!(opaque_risk.contains("文本未通过内容审核"), "got: {opaque_risk}");
        assert!(!opaque_risk.contains('{'), "must not leak raw JSON: {opaque_risk}");

        let opaque_500 = tts_http_error(
            VoiceProtocol::OpenAICompat,
            500,
            r#"{"error":{"type":"mock_fault","code":500}}"#,
        );
        assert_eq!(
            opaque_500,
            "OpenAI 兼容：服务端错误（500）：服务暂时不可用，请稍后重试"
        );
        assert!(!opaque_500.contains('{'));

        let html_502 = tts_http_error(
            VoiceProtocol::OpenAICompat,
            502,
            "<!DOCTYPE html><html><body>502 Bad Gateway</body></html>",
        );
        assert_eq!(
            html_502,
            "OpenAI 兼容：服务端错误（502）：服务暂时不可用，请稍后重试"
        );
        assert!(!html_502.contains('<'));
    }
}
