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
pub use mio_model::{VoiceAuthStyle, VoiceProtocol, VoiceProtocolSpec};
use mio_model::{Provider, ProviderType};
use reqwest::header::{HeaderName, HeaderValue, ACCEPT, CONTENT_TYPE};
use serde_json::{json, Value};
use std::time::Duration;
use tokio::sync::mpsc;
use uuid::Uuid;

const TTS_TIMEOUT: Duration = Duration::from_secs(60);
/// TTS 语音下载字节硬上限（20 MiB，防恶意超大响应 OOM）。
const MAX_TTS_AUDIO_BYTES: usize = 20 * 1024 * 1024;
/// 流式 PCM 累计发射字节硬上限（64 MiB，防异常/恶意无限流耗尽内存或磁盘缓存）。
pub(crate) const MAX_TTS_STREAM_PCM_BYTES: usize = 64 * 1024 * 1024;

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

    match protocol.tts_auth_style() {
        VoiceAuthStyle::XiApiKey => {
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
        VoiceAuthStyle::GoogleApiKey => {
            headers.push(("x-goog-api-key".into(), api_key.into()));
        }
        VoiceAuthStyle::DoubaoHeaders => {
            headers.push(("X-Api-Key".into(), api_key.into()));
            headers.push(("X-Api-Resource-Id".into(), model.into()));
            headers.push(("X-Api-Request-Id".into(), Uuid::new_v4().to_string()));
        }
        VoiceAuthStyle::Bearer => {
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
            let mut resp = crate::ssrf::fetch_url_with_safe_redirects(
                None,
                &download_url,
                None,
                None,
                TTS_TIMEOUT,
                "阿里云音频下载",
            )
            .await
            .map_err(|e| match e {
                crate::types::LlmError::Protocol(msg) => msg,
                other => format!("阿里云：语音连接失败或响应提前断开（{other}）"),
            })?
            .response;
            if !resp.status().is_success() {
                return Err(tts_http_error(protocol, resp.status().as_u16(), ""));
            }
            let wav = crate::multimodal::read_traced_response_bounded(
                &mut resp,
                MAX_TTS_AUDIO_BYTES,
                protocol.label(),
            )
            .await
            .map_err(|e| e.to_string())?;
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
    if !protocol.supports_streaming_pcm() {
        return Err("此语音配置不支持流式朗读".to_string());
    }
    let is_sse_pcm = matches!(protocol, VoiceProtocol::MiMo | VoiceProtocol::Gemini);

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

    let resp = req.send().await.map_err(|e| {
        format!(
            "{}：语音连接失败或响应提前断开（{}）",
            protocol.label(),
            crate::traced_http::format_reqwest_error(&e)
        )
    })?;
    if !resp.status().is_success() {
        let code = resp.status().as_u16();
        let detail = read_capped_error_body(resp).await;
        return Err(tts_http_error(protocol, code, &detail));
    }

    let (tx, rx) = mpsc::channel::<Result<Vec<u8>, String>>(16);
    tokio::spawn(async move {
        let mut byte_stream = resp.bytes_stream();
        if protocol == VoiceProtocol::OpenAICompat {
            if let Err(e) = pump_raw_pcm_stream(&mut byte_stream, &tx).await {
                let _ = tx.send(Err(e)).await;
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

/// OpenAI 兼容原始 16-bit PCM 流帧对齐泵：保留跨 TCP 分包的奇字节尾数 `carry_byte`，
/// 确保下游 AudioTrack / Web Audio `Int16Array` 收到的每个分片严格 2 字节对齐，杜绝声道错位爆音。
async fn pump_raw_pcm_stream<S, B, E>(
    stream: &mut S,
    tx: &mpsc::Sender<Result<Vec<u8>, String>>,
) -> Result<(), String>
where
    S: futures_util::Stream<Item = Result<B, E>> + Unpin,
    B: AsRef<[u8]>,
    E: std::error::Error + 'static,
{
    let mut carry_byte: Option<u8> = None;
    let mut any = false;
    let mut total_bytes: usize = 0;
    while let Some(item) = stream.next().await {
        let chunk = item.map_err(|e| {
            format!(
                "OpenAI 兼容流式音频中断：{}",
                crate::traced_http::format_std_error(&e)
            )
        })?;
        let slice = chunk.as_ref();
        if slice.is_empty() {
            continue;
        }
        total_bytes = total_bytes.saturating_add(slice.len());
        if total_bytes > MAX_TTS_STREAM_PCM_BYTES {
            return Err("OpenAI 兼容流式音频超过 64 MiB 安全上限".to_string());
        }
        let mut joined = Vec::with_capacity(slice.len() + usize::from(carry_byte.is_some()));
        if let Some(b) = carry_byte.take() {
            joined.push(b);
        }
        joined.extend_from_slice(slice);
        let aligned = joined.len() & !1;
        if joined.len() > aligned {
            carry_byte = Some(joined[aligned]);
            joined.truncate(aligned);
        }
        if !joined.is_empty() {
            any = true;
            if tx.send(Ok(joined)).await.is_err() {
                return Ok(());
            }
        }
    }
    if !any {
        return Err("OpenAI 兼容未返回音频数据".to_string());
    }
    if carry_byte.is_some() {
        return Err("OpenAI 兼容流式音频尾帧未按 16-bit 采样对齐".to_string());
    }
    Ok(())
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
    let mut resp = req
        .send()
        .await
        .map_err(|e| format!("{}：语音连接失败或响应提前断开（{e}）", protocol.label()))?;
    if !resp.status().is_success() {
        let code = resp.status().as_u16();
        let detail = resp.read_error_body().await;
        return Err(tts_http_error(protocol, code, &detail));
    }
    crate::multimodal::read_traced_response_bounded(
        &mut resp,
        MAX_TTS_AUDIO_BYTES,
        protocol.label(),
    )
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
    let mut resp = req
        .send()
        .await
        .map_err(|e| {
            format!(
                "{}：语音连接失败或响应提前断开（{}）",
                protocol.label(),
                crate::format_reqwest_error(&e)
            )
        })?;
    if !resp.status().is_success() {
        let code = resp.status().as_u16();
        let detail = read_capped_error_body(resp).await;
        return Err(tts_http_error(protocol, code, &detail));
    }
    read_reqwest_response_bounded(&mut resp, MAX_TTS_AUDIO_BYTES, protocol.label()).await
}

async fn read_reqwest_response_bounded(
    resp: &mut reqwest::Response,
    max_bytes: usize,
    label: &str,
) -> Result<Vec<u8>, String> {
    let limit_msg = || {
        if max_bytes >= 1024 * 1024 {
            format!("{label}：音频流超过 {} MiB 安全上限", max_bytes / (1024 * 1024))
        } else {
            format!("{label}：音频流超过 {max_bytes} 字节安全上限")
        }
    };
    if let Some(cl) = resp.content_length() {
        if cl > max_bytes as u64 {
            return Err(limit_msg());
        }
    }
    let mut out = Vec::new();
    while let Some(chunk) = resp
        .chunk()
        .await
        .map_err(|e| {
            format!(
                "{label}：读取音频流失败（{}）",
                crate::traced_http::format_reqwest_error(&e)
            )
        })?
    {
        if out.len().saturating_add(chunk.len()) > max_bytes {
            return Err(limit_msg());
        }
        out.extend_from_slice(&chunk);
    }
    Ok(out)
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
            protocol_config: String::new(),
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

    #[tokio::test]
    async fn qwen_tts_download_stream_enforces_byte_cap() {
        use axum::routing::get;
        use axum::Router;
        use tokio::net::TcpListener;

        let app = Router::new()
            .route("/ok.wav", get(|| async { vec![1u8; 256] }))
            .route("/huge.wav", get(|| async { vec![2u8; 4096] }));
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });

        let client = reqwest::Client::builder().no_proxy().build().unwrap();
        let mut ok_resp = client.get(format!("http://{addr}/ok.wav")).send().await.unwrap();
        let ok_bytes = read_reqwest_response_bounded(&mut ok_resp, 1024, "阿里云")
            .await
            .expect("audio within cap must succeed");
        assert_eq!(ok_bytes.len(), 256);

        let mut big_resp = client
            .get(format!("http://{addr}/huge.wav"))
            .send()
            .await
            .unwrap();
        let err = read_reqwest_response_bounded(&mut big_resp, 1024, "阿里云")
            .await
            .expect_err("oversized audio stream must be rejected");
        assert!(err.contains("安全上限"), "unexpected error: {err}");
    }

    #[tokio::test]
    async fn raw_pcm_stream_aligns_odd_chunk_boundaries_and_rejects_dangling_byte() {
        let mut stream = futures_util::stream::iter(vec![
            Ok::<Vec<u8>, std::io::Error>(vec![1, 2, 3]),
            Ok(vec![4, 5, 6]),
        ]);
        let (tx, mut rx) = mpsc::channel(8);
        pump_raw_pcm_stream(&mut stream, &tx)
            .await
            .expect("even total bytes split across odd TCP chunks must align cleanly");
        drop(tx);
        let mut chunks = Vec::new();
        while let Some(item) = rx.recv().await {
            chunks.push(item.unwrap());
        }
        assert_eq!(chunks, vec![vec![1, 2], vec![3, 4, 5, 6]]);

        let mut odd_stream =
            futures_util::stream::iter(vec![Ok::<Vec<u8>, std::io::Error>(vec![1, 2, 3])]);
        let (tx2, _rx2) = mpsc::channel(8);
        let err = pump_raw_pcm_stream(&mut odd_stream, &tx2)
            .await
            .expect_err("dangling odd trailing byte must fail");
        assert!(err.contains("16-bit"), "unexpected error: {err}");
    }

    #[tokio::test]
    async fn send_private_post_expands_root_cause_and_redacts_url_credentials() {
        use tokio::net::TcpListener;

        let closed = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = closed.local_addr().unwrap();
        drop(closed);

        let client = reqwest::Client::builder().no_proxy().build().unwrap();
        let built = BuiltTtsRequest {
            url: format!("http://u:SecretPass@{addr}/tts?api_key=sk-secret"),
            headers: Vec::new(),
            body_bytes: b"{}".to_vec(),
        };
        let err = send_private_post(&client, &built, VoiceProtocol::OpenAICompat)
            .await
            .expect_err("closed port must fail");
        assert!(
            err.matches(": ").count() >= 1,
            "error must expand underlying root cause: {err}"
        );
        assert!(
            !err.contains("SecretPass"),
            "error must redact URL password: {err}"
        );
        assert!(
            !err.contains("sk-secret"),
            "error must redact URL query secret: {err}"
        );
    }
}
