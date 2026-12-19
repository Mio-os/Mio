//! 全 6 种协议族 ASR 语音识别（OpenAI 兼容 / MiMo / Qwen / DeepSeek / Doubao / StepFun）。
//! 1:1 对齐 JVM `core/network/voice/{AsrRepositoryImpl,AsrRequestShape,NativeAsrFormats}.kt`。

use crate::multimodal::sanitize_multipart_header_token;
use crate::traced_http::TracedHttpClient;
use crate::util::{auth_headers, decode_sse_line, http_failure_message, SseFrame};
use crate::voice_tts::{resolve_voice_url, VoiceAuthStyle, VoiceProtocol};
use crate::wire_trace::extract_error_detail;
use base64::Engine;
use mio_model::{Provider, ProviderType};
use reqwest::header::{HeaderName, HeaderValue, ACCEPT, CONTENT_TYPE};
use serde_json::{json, Value};
use std::time::Duration;
use uuid::Uuid;

const ASR_TIMEOUT: Duration = Duration::from_secs(120);

/// 全协议 ASR 语音识别转写。
#[allow(clippy::too_many_arguments)]
pub async fn transcribe_asr_protocol(
    http: &TracedHttpClient,
    provider: &Provider,
    protocol_str: &str,
    model: &str,
    audio: &[u8],
    file_name: &str,
    language: &str,
    prompt: &str,
) -> Result<String, String> {
    if audio.is_empty() {
        return Err("待识别音频为空".to_string());
    }
    if provider.provider_type != ProviderType::OpenAI {
        return Err("语音识别需要专用语音配置".to_string());
    }
    let protocol = VoiceProtocol::parse(protocol_str);
    if protocol.default_asr_path().is_empty() {
        return Err(format!("协议「{}」不支持语音识别", protocol.label()));
    }

    let clean_name = sanitize_multipart_header_token(file_name, "audio.wav");
    let fixed_name = if clean_name.contains('.') {
        clean_name
    } else {
        format!("{clean_name}.wav")
    };
    let norm_lang = normalize_asr_language(protocol, language)?;
    let url = resolve_voice_url(
        provider,
        protocol.default_asr_base_url(),
        protocol.default_asr_path(),
    );

    let (content_type, body_bytes) =
        build_asr_body(protocol, model, audio, &fixed_name, &norm_lang, prompt)?;

    let mut req = http
        .post(&url)
        .timeout(ASR_TIMEOUT)
        .header(CONTENT_TYPE, content_type)
        .body(body_bytes);

    if protocol.asr_auth_style() == VoiceAuthStyle::DoubaoHeaders {
        req = req
            .header("X-Api-Key", provider.api_key.trim())
            .header("X-Api-Resource-Id", model)
            .header("X-Api-Request-Id", Uuid::new_v4().to_string())
            .header("X-Api-Sequence", "-1");
    } else {
        for (k, v) in auth_headers(provider) {
            if let (Ok(name), Ok(val)) = (
                HeaderName::from_bytes(k.as_bytes()),
                HeaderValue::from_str(&v),
            ) {
                req = req.header(name, val);
            }
        }
        if protocol == VoiceProtocol::StepFun {
            req = req.header(ACCEPT, "text/event-stream");
        }
    }

    let resp = req
        .send()
        .await
        .map_err(|e| format!("{} 语音识别连接失败：{e}", protocol.label()))?;
    let status = resp.status();
    let resp_headers = resp.headers().clone();
    if !status.is_success() {
        let raw = resp.read_error_body().await;
        let base = format!(
            "{}｜语音识别（{}）",
            http_failure_message(status.as_u16()),
            protocol.label()
        );
        return Err(match extract_error_detail(&raw) {
            Some(detail) => format!("{base}：{detail}"),
            None => base,
        });
    }
    let raw = resp
        .text_capped(8 * 1024 * 1024)
        .await
        .map_err(|e| format!("{} 读取识别响应失败：{e}", protocol.label()))?;

    match protocol {
        VoiceProtocol::OpenAICompat => Ok(parse_openai_compat_asr(&raw)),
        VoiceProtocol::MiMo | VoiceProtocol::Qwen => Ok(parse_chat_completion_text(&raw)),
        VoiceProtocol::DeepSeek => parse_deepseek_asr(&raw),
        VoiceProtocol::Doubao => parse_doubao_asr(&resp_headers, &raw),
        VoiceProtocol::StepFun => parse_stepfun_asr_sse(&raw),
        _ => Err(format!("协议「{}」不支持语音识别", protocol.label())),
    }
}

fn normalize_asr_language(protocol: VoiceProtocol, language: &str) -> Result<String, String> {
    let lower = language.trim().to_ascii_lowercase();
    Ok(match protocol {
        VoiceProtocol::MiMo => match lower.get(..2) {
            Some("zh") => "zh".to_string(),
            Some("en") => "en".to_string(),
            _ => "auto".to_string(),
        },
        VoiceProtocol::OpenAICompat => language.trim().to_string(),
        VoiceProtocol::DeepSeek | VoiceProtocol::Qwen | VoiceProtocol::Doubao => String::new(),
        VoiceProtocol::StepFun => {
            let prefix = lower.split('-').next().unwrap_or("");
            if matches!(prefix, "zh" | "en" | "ja" | "ko" | "fr" | "es") {
                prefix.to_string()
            } else {
                "zh".to_string()
            }
        }
        _ => return Err("所选协议不支持语音识别".to_string()),
    })
}

fn build_asr_body(
    protocol: VoiceProtocol,
    model: &str,
    audio: &[u8],
    file_name: &str,
    language: &str,
    prompt: &str,
) -> Result<(String, Vec<u8>), String> {
    match protocol {
        VoiceProtocol::OpenAICompat => {
            let boundary = format!("----MioAsr{}", Uuid::new_v4().simple());
            let mut body = Vec::with_capacity(audio.len() + 512);
            let safe_name = sanitize_multipart_header_token(file_name, "audio.wav");
            let mime = mime_for_audio(&safe_name);
            body.extend_from_slice(
                format!(
                    "--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"{safe_name}\"\r\nContent-Type: {mime}\r\n\r\n"
                )
                .as_bytes(),
            );
            body.extend_from_slice(audio);
            body.extend_from_slice(b"\r\n");
            append_part(&mut body, &boundary, "model", model);
            if !language.trim().is_empty() {
                append_part(&mut body, &boundary, "language", language.trim());
            }
            if !prompt.trim().is_empty() {
                append_part(&mut body, &boundary, "prompt", prompt.trim());
            }
            body.extend_from_slice(format!("--{boundary}--\r\n").as_bytes());
            Ok((format!("multipart/form-data; boundary={boundary}"), body))
        }
        VoiceProtocol::MiMo | VoiceProtocol::Qwen => {
            let ext = file_ext(file_name);
            let mime = match ext.as_str() {
                "wav" => "audio/wav",
                "mp3" => "audio/mpeg",
                _ => {
                    return Err(format!(
                        "该协议仅支持 wav / mp3 音频（当前：{}）",
                        if ext.is_empty() { "无扩展名" } else { &ext }
                    ))
                }
            };
            let limit = if protocol == VoiceProtocol::Qwen {
                10_000_000
            } else {
                10 * 1024 * 1024
            };
            let encoded_len = audio.len().div_ceil(3).saturating_mul(4);
            if encoded_len > limit {
                return Err(format!(
                    "音频过大：Base64 后 {:.1}MB，该协议上限 {:.0}MB",
                    encoded_len as f64 / 1024.0 / 1024.0,
                    limit as f64 / 1024.0 / 1024.0
                ));
            }
            let b64 = base64::engine::general_purpose::STANDARD.encode(audio);
            let mut payload = json!({
                "model": model,
                "messages": [{
                    "role": "user",
                    "content": [{
                        "type": "input_audio",
                        "input_audio": { "data": format!("data:{mime};base64,{b64}") }
                    }]
                }],
                "stream": false
            });
            if !language.trim().is_empty() {
                payload["asr_options"] = json!({ "language": language });
            }
            let bytes = serde_json::to_vec(&payload).map_err(|e| e.to_string())?;
            Ok(("application/json".to_string(), bytes))
        }
        VoiceProtocol::DeepSeek => {
            if audio.len() > 8 * 1024 * 1024 {
                return Err("DeepSeek 语音识别单段音频不能超过 8 MiB".to_string());
            }
            let safe_name = sanitize_multipart_header_token(file_name, "audio.wav");
            let ext = file_ext(&safe_name);
            if !matches!(ext.as_str(), "wav" | "ogg" | "opus") {
                return Err("DeepSeek 语音识别只接受 PCM WAV 或 Ogg Opus".to_string());
            }
            if ext == "wav" {
                require_deepseek_wav_duration(audio)?;
            }
            let boundary = format!("----MioDsAsr{}", Uuid::new_v4().simple());
            let mime = mime_for_audio(&safe_name);
            let mut body = Vec::with_capacity(audio.len() + 256);
            body.extend_from_slice(
                format!(
                    "--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"{safe_name}\"\r\nContent-Type: {mime}\r\n\r\n"
                )
                .as_bytes(),
            );
            body.extend_from_slice(audio);
            body.extend_from_slice(format!("\r\n--{boundary}--\r\n").as_bytes());
            Ok((format!("multipart/form-data; boundary={boundary}"), body))
        }
        VoiceProtocol::Doubao => {
            const MAX_RAW_AUDIO_BYTES: usize = 32 * 1024 * 1024;
            if audio.len() > MAX_RAW_AUDIO_BYTES {
                return Err("豆包语音识别单段音频不能超过 32 MiB".to_string());
            }
            let payload = json!({
                "user": { "uid": "mio" },
                "audio": { "data": base64::engine::general_purpose::STANDARD.encode(audio) },
                "request": {
                    "model_name": "bigmodel",
                    "enable_itn": true,
                    "enable_punc": true,
                }
            });
            let bytes = serde_json::to_vec(&payload).map_err(|e| e.to_string())?;
            Ok(("application/json".to_string(), bytes))
        }
        VoiceProtocol::StepFun => {
            const MAX_RAW_AUDIO_BYTES: usize = 32 * 1024 * 1024;
            if audio.len() > MAX_RAW_AUDIO_BYTES {
                return Err("阶跃语音识别单段音频不能超过 32 MiB".to_string());
            }
            let ext = file_ext(file_name);
            if !matches!(ext.as_str(), "wav" | "ogg" | "mp3" | "m4a") {
                return Err("阶跃语音识别只接受 WAV、OGG、MP3 或 M4A".to_string());
            }
            let payload = json!({
                "audio": {
                    "data": base64::engine::general_purpose::STANDARD.encode(audio),
                    "input": {
                        "transcription": { "language": language, "model": model },
                        "format": { "type": ext }
                    }
                }
            });
            let bytes = serde_json::to_vec(&payload).map_err(|e| e.to_string())?;
            Ok(("application/json".to_string(), bytes))
        }
        _ => Err(format!("协议「{}」不支持语音识别", protocol.label())),
    }
}

fn require_deepseek_wav_duration(audio: &[u8]) -> Result<(), String> {
    let invalid = || "DeepSeek 语音识别需要有效的 16 位 PCM WAV".to_string();
    if audio.len() < 12 || &audio[0..4] != b"RIFF" || &audio[8..12] != b"WAVE" {
        return Err(invalid());
    }
    let mut bytes_per_sec = 0u64;
    let mut offset = 12usize;
    while offset + 8 <= audio.len() {
        let kind = &audio[offset..offset + 4];
        let count = u32::from_le_bytes([
            audio[offset + 4],
            audio[offset + 5],
            audio[offset + 6],
            audio[offset + 7],
        ]) as usize;
        let start = offset + 8;
        if count > audio.len() - start {
            return Err(invalid());
        }
        if kind == b"fmt " {
            if count < 16 {
                return Err(invalid());
            }
            let pcm_fmt = u16::from_le_bytes([audio[start], audio[start + 1]]);
            let bits = u16::from_le_bytes([audio[start + 14], audio[start + 15]]);
            if pcm_fmt != 1 || bits != 16 {
                return Err(invalid());
            }
            bytes_per_sec = u32::from_le_bytes([
                audio[start + 8],
                audio[start + 9],
                audio[start + 10],
                audio[start + 11],
            ]) as u64;
        } else if kind == b"data" {
            if bytes_per_sec == 0 || count == 0 {
                return Err(invalid());
            }
            if (count as u64) > 120 * bytes_per_sec {
                return Err("DeepSeek 语音识别单段音频不能超过 120 秒".to_string());
            }
            return Ok(());
        }
        offset = start + count + (count & 1);
    }
    Err(invalid())
}

pub fn parse_openai_compat_asr(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    if let Ok(Value::Object(map)) = serde_json::from_str::<Value>(trimmed) {
        if let Some(t) = map.get("text").and_then(Value::as_str) {
            return t.trim().to_string();
        }
    }
    trimmed.to_string()
}

pub fn parse_chat_completion_text(raw: &str) -> String {
    let Ok(root) = serde_json::from_str::<Value>(raw.trim()) else {
        return String::new();
    };
    let Some(content) = root.pointer("/choices/0/message/content") else {
        return String::new();
    };
    if let Some(s) = content.as_str() {
        return s.trim().to_string();
    }
    if let Some(arr) = content.as_array() {
        let mut out = String::new();
        for block in arr {
            if let Some(t) = block.get("text").and_then(Value::as_str) {
                out.push_str(t);
            }
        }
        return out.trim().to_string();
    }
    String::new()
}

fn parse_deepseek_asr(raw: &str) -> Result<String, String> {
    let obj: Value = serde_json::from_str(raw)
        .map_err(|_| "DeepSeek 返回了无法识别的转写响应".to_string())?;
    obj.get("text")
        .and_then(Value::as_str)
        .map(|s| s.trim().to_string())
        .ok_or_else(|| "DeepSeek 响应缺少转写文本".to_string())
}

fn parse_doubao_asr(headers: &reqwest::header::HeaderMap, raw: &str) -> Result<String, String> {
    let code = headers
        .get("X-Api-Status-Code")
        .and_then(|v| v.to_str().ok());
    match code {
        Some("20000003") => Ok(String::new()),
        Some("20000000") => {
            let root: Value = serde_json::from_str(raw)
                .map_err(|_| "豆包语音返回了无法识别的转写响应".to_string())?;
            root.pointer("/result/text")
                .and_then(Value::as_str)
                .map(|s| s.trim().to_string())
                .ok_or_else(|| "豆包语音响应缺少识别结果".to_string())
        }
        other => {
            let msg: String = headers
                .get("X-Api-Message")
                .and_then(|v| v.to_str().ok())
                .unwrap_or("")
                .chars()
                .take(200)
                .collect();
            Err(format!(
                "豆包语音识别失败（{}）：{msg}",
                other.unwrap_or("缺少业务状态码")
            ))
        }
    }
}

pub fn parse_stepfun_asr_sse(raw: &str) -> Result<String, String> {
    for line in raw.lines() {
        match decode_sse_line(line) {
            SseFrame::Data(payload) => {
                let event: Value = serde_json::from_str(&payload)
                    .map_err(|_| "阶跃星辰返回了无法识别的转写响应".to_string())?;
                match event.get("type").and_then(Value::as_str) {
                    Some("transcript.text.done") => {
                        return event
                            .get("text")
                            .and_then(Value::as_str)
                            .map(|s| s.trim().to_string())
                            .ok_or_else(|| "阶跃星辰响应缺少转写文本".to_string());
                    }
                    Some("error") => {
                        let msg: String = event
                            .get("message")
                            .and_then(Value::as_str)
                            .unwrap_or("")
                            .chars()
                            .take(200)
                            .collect();
                        return Err(format!("阶跃语音识别失败：{msg}"));
                    }
                    _ => {}
                }
            }
            SseFrame::Done => break,
            SseFrame::Ignore => {}
        }
    }
    Err("阶跃语音识别提前结束，未收到完整转写".to_string())
}

fn append_part(buf: &mut Vec<u8>, boundary: &str, name: &str, val: &str) {
    buf.extend_from_slice(
        format!("--{boundary}\r\nContent-Disposition: form-data; name=\"{name}\"\r\n\r\n{val}\r\n")
            .as_bytes(),
    );
}

fn file_ext(name: &str) -> String {
    name.rsplit_once('.')
        .map(|(_, e)| e.to_ascii_lowercase())
        .unwrap_or_default()
}

fn mime_for_audio(file_name: &str) -> &'static str {
    match file_ext(file_name).as_str() {
        "mp3" => "audio/mpeg",
        "m4a" => "audio/mp4",
        "ogg" | "opus" => "audio/ogg",
        "flac" => "audio/flac",
        _ => "audio/wav",
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_stepfun_sse_and_mimo_chat_completion_asr() {
        let sse = "data: {\"type\":\"transcript.text.delta\",\"delta\":\"你好\"}\n\ndata: {\"type\":\"transcript.text.done\",\"text\":\"你好世界\"}\n\n";
        assert_eq!(parse_stepfun_asr_sse(sse).unwrap(), "你好世界");

        let mimo = r#"{"choices":[{"message":{"content":[{"type":"text","text":"测试识别"}]}}]}"#;
        assert_eq!(parse_chat_completion_text(mimo), "测试识别");

        assert_eq!(normalize_asr_language(VoiceProtocol::MiMo, "zh-CN").unwrap(), "zh");
        assert_eq!(normalize_asr_language(VoiceProtocol::MiMo, "ja").unwrap(), "auto");
        assert_eq!(normalize_asr_language(VoiceProtocol::StepFun, "ja-JP").unwrap(), "ja");
    }

    #[test]
    fn builds_doubao_and_stepfun_and_mimo_asr_bodies() {
        let (ct, body) = build_asr_body(VoiceProtocol::MiMo, "mimo-asr", b"RIFF", "clip.wav", "zh", "").unwrap();
        assert_eq!(ct, "application/json");
        let v: Value = serde_json::from_slice(&body).unwrap();
        assert_eq!(v["asr_options"]["language"], "zh");
        assert!(v["messages"][0]["content"][0]["input_audio"]["data"].as_str().unwrap().starts_with("data:audio/wav;base64,"));

        let (_, db_body) = build_asr_body(VoiceProtocol::Doubao, "volc.bigasr", b"abc", "a.wav", "", "").unwrap();
        let dv: Value = serde_json::from_slice(&db_body).unwrap();
        assert_eq!(dv["request"]["model_name"], "bigmodel");
    }

    #[test]
    fn asr_multipart_sanitizes_header_injection_characters_in_filename() {
        let evil_name = "clip\"\r\nX-Injected: evil\r\n.ogg";
        let (_, openai_body) = build_asr_body(
            VoiceProtocol::OpenAICompat,
            "whisper-1",
            b"OggS",
            evil_name,
            "zh",
            "",
        )
        .unwrap();
        let head = String::from_utf8_lossy(&openai_body);
        assert!(
            !head.contains("\r\nX-Injected:"),
            "CRLF header injection leaked into OpenAI multipart: {head}"
        );
        let disp_line = head
            .lines()
            .find(|l| l.starts_with("Content-Disposition: form-data; name=\"file\";"))
            .expect("missing Content-Disposition header");
        assert_eq!(
            disp_line.matches('"').count(),
            4,
            "injected quote must be stripped from Content-Disposition: {disp_line}"
        );

        let (_, ds_body) = build_asr_body(
            VoiceProtocol::DeepSeek,
            "ds-asr",
            b"OggS",
            evil_name,
            "",
            "",
        )
        .unwrap();
        let ds_head = String::from_utf8_lossy(&ds_body);
        assert!(
            !ds_head.contains("\r\nX-Injected:"),
            "CRLF header injection leaked into DeepSeek multipart: {ds_head}"
        );
        let ds_disp = ds_head
            .lines()
            .find(|l| l.starts_with("Content-Disposition: form-data; name=\"file\";"))
            .expect("missing DeepSeek Content-Disposition header");
        assert_eq!(ds_disp.matches('"').count(), 4);
    }
}
