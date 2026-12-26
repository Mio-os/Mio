//! TTS 响应解析、SSE 真流式 PCM 泵与 WAV 头部自修复校验。
//! 从 `voice_tts.rs` 拆出，1:1 对齐 JVM `TtsAudioResponse` / `GeminiTtsResponse` / `MiMoPcmStream` / `TtsWave`。

use crate::util::{decode_sse_line, SseFrame};
use crate::voice_tts::MAX_TTS_STREAM_PCM_BYTES;
use base64::Engine;
use futures_util::StreamExt;
use serde_json::Value;
use tokio::sync::mpsc;

/// 单条 SSE 缓冲安全上限（16 MiB，防畸形流无限撑爆内存）。
const MAX_SSE_BUFFER_BYTES: usize = 16 * 1024 * 1024;

pub(crate) async fn pump_mimo_pcm_stream<S, B>(
    stream: &mut S,
    tx: &mpsc::Sender<Result<Vec<u8>, String>>,
) -> Result<(), String>
where
    S: futures_util::Stream<Item = Result<B, reqwest::Error>> + Unpin,
    B: AsRef<[u8]>,
{
    let mut byte_buf: Vec<u8> = Vec::new();
    let mut has_audio = false;
    let mut total_pcm_bytes: usize = 0;
    while let Some(item) = stream.next().await {
        let chunk = item.map_err(|e| {
            format!(
                "小米 MiMo：语音连接失败或响应提前断开（{}）",
                crate::traced_http::format_reqwest_error(&e)
            )
        })?;
        let slice = chunk.as_ref();
        if byte_buf.len().saturating_add(slice.len()) > MAX_SSE_BUFFER_BYTES {
            return Err("MiMo 流式语音单帧超过 16 MiB 安全上限".to_string());
        }
        byte_buf.extend_from_slice(slice);
        while let Some(pos) = byte_buf.iter().position(|&b| b == b'\n') {
            let mut raw_line = byte_buf.drain(..=pos).collect::<Vec<u8>>();
            raw_line.pop();
            if raw_line.last() == Some(&b'\r') {
                raw_line.pop();
            }
            let line = String::from_utf8_lossy(&raw_line);
            if process_mimo_sse_line(&line, &mut has_audio, &mut total_pcm_bytes, tx).await? {
                return Ok(());
            }
        }
    }
    if !byte_buf.is_empty() {
        let tail = String::from_utf8_lossy(&byte_buf);
        if !tail.trim().is_empty()
            && process_mimo_sse_line(tail.trim(), &mut has_audio, &mut total_pcm_bytes, tx).await?
        {
            return Ok(());
        }
    }
    Err("MiMo 音频连接提前结束".to_string())
}

async fn process_mimo_sse_line(
    line: &str,
    has_audio: &mut bool,
    total_pcm_bytes: &mut usize,
    tx: &mpsc::Sender<Result<Vec<u8>, String>>,
) -> Result<bool, String> {
    match decode_sse_line(line) {
        SseFrame::Ignore => Ok(false),
        SseFrame::Done => {
            if !*has_audio {
                return Err("MiMo 没有返回可播放的音频".to_string());
            }
            Ok(true)
        }
        SseFrame::Data(payload) => {
            let event: Value = serde_json::from_str(&payload)
                .map_err(|_| "MiMo 返回无效的流式语音事件".to_string())?;
            if let Some(err) = event.get("error").and_then(Value::as_object) {
                let msg = err
                    .get("message")
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .chars()
                    .take(200)
                    .collect::<String>();
                return Err(format!("MiMo 流式语音合成失败：{msg}"));
            }
            let Some(choice) = event
                .get("choices")
                .and_then(Value::as_array)
                .and_then(|a| a.first())
            else {
                return Ok(false);
            };
            let reason = choice.get("finish_reason").and_then(Value::as_str);
            if let Some(r) = reason {
                if r != "stop" {
                    return Err(format!("MiMo 流式语音合成提前终止（{r}）"));
                }
            }
            if let Some(data) = choice
                .pointer("/delta/audio/data")
                .and_then(Value::as_str)
                .filter(|s| !s.is_empty())
            {
                let pcm = base64::engine::general_purpose::STANDARD
                    .decode(data)
                    .map_err(|_| "MiMo 返回无效的 Base64 音频块".to_string())?;
                if pcm.len() % 2 != 0 {
                    return Err("MiMo PCM 音频块未按采样帧对齐".to_string());
                }
                *total_pcm_bytes = total_pcm_bytes.saturating_add(pcm.len());
                if *total_pcm_bytes > MAX_TTS_STREAM_PCM_BYTES {
                    return Err("MiMo 流式语音累计音频超过 64 MiB 安全上限".to_string());
                }
                *has_audio = true;
                if tx.send(Ok(pcm)).await.is_err() {
                    return Ok(true);
                }
            }
            if reason == Some("stop") {
                if !*has_audio {
                    return Err("MiMo 没有返回可播放的音频".to_string());
                }
                return Ok(true);
            }
            Ok(false)
        }
    }
}

pub(crate) async fn pump_gemini_pcm_stream<S, B>(
    stream: &mut S,
    tx: &mpsc::Sender<Result<Vec<u8>, String>>,
) -> Result<(), String>
where
    S: futures_util::Stream<Item = Result<B, reqwest::Error>> + Unpin,
    B: AsRef<[u8]>,
{
    let mut byte_buf: Vec<u8> = Vec::new();
    let mut data_buf = String::new();
    let mut carry_byte: Option<u8> = None;
    let mut has_audio = false;
    let mut total_pcm_bytes: usize = 0;

    while let Some(item) = stream.next().await {
        let chunk = item.map_err(|e| {
            format!(
                "Gemini TTS：语音连接失败或响应提前断开（{}）",
                crate::traced_http::format_reqwest_error(&e)
            )
        })?;
        let slice = chunk.as_ref();
        if byte_buf.len().saturating_add(slice.len()) > MAX_SSE_BUFFER_BYTES {
            return Err("Gemini TTS 流式单帧超过 16 MiB 安全上限".to_string());
        }
        byte_buf.extend_from_slice(slice);
        while let Some(pos) = byte_buf.iter().position(|&b| b == b'\n') {
            let mut raw_line = byte_buf.drain(..=pos).collect::<Vec<u8>>();
            raw_line.pop();
            if raw_line.last() == Some(&b'\r') {
                raw_line.pop();
            }
            let line = String::from_utf8_lossy(&raw_line);
            if let Some(rest) = line.strip_prefix("data:") {
                if data_buf.len().saturating_add(rest.len()) > MAX_SSE_BUFFER_BYTES {
                    return Err("Gemini TTS 事件载荷超过 16 MiB 安全上限".to_string());
                }
                if !data_buf.is_empty() {
                    data_buf.push('\n');
                }
                data_buf.push_str(rest.strip_prefix(' ').unwrap_or(rest));
                continue;
            }
            if !line.is_empty() || data_buf.is_empty() {
                continue;
            }
            let event_raw = std::mem::take(&mut data_buf);
            if process_gemini_sse_event(
                &event_raw,
                &mut carry_byte,
                &mut has_audio,
                &mut total_pcm_bytes,
                tx,
            )
            .await?
            {
                return Ok(());
            }
        }
    }
    if !byte_buf.is_empty() {
        let tail = String::from_utf8_lossy(&byte_buf);
        if let Some(rest) = tail.trim_end_matches('\r').strip_prefix("data:") {
            if data_buf.len().saturating_add(rest.len()) > MAX_SSE_BUFFER_BYTES {
                return Err("Gemini TTS 事件载荷超过 16 MiB 安全上限".to_string());
            }
            if !data_buf.is_empty() {
                data_buf.push('\n');
            }
            data_buf.push_str(rest.strip_prefix(' ').unwrap_or(rest));
        }
    }
    if !data_buf.is_empty()
        && process_gemini_sse_event(
            &data_buf,
            &mut carry_byte,
            &mut has_audio,
            &mut total_pcm_bytes,
            tx,
        )
        .await?
    {
        return Ok(());
    }
    Err("Gemini 音频连接提前结束".to_string())
}

async fn process_gemini_sse_event(
    raw: &str,
    carry_byte: &mut Option<u8>,
    has_audio: &mut bool,
    total_pcm_bytes: &mut usize,
    tx: &mpsc::Sender<Result<Vec<u8>, String>>,
) -> Result<bool, String> {
    let event: Value =
        serde_json::from_str(raw).map_err(|_| "Gemini 返回无效的语音响应".to_string())?;
    let kind = event
        .get("event_type")
        .or_else(|| event.get("type"))
        .and_then(Value::as_str)
        .unwrap_or("");
    match kind {
        "error" | "interaction.failed" | "interaction.cancelled" => {
            Err("Gemini 语音合成失败，请检查模型、音色及项目权限".to_string())
        }
        "interaction.completed" => {
            let status = event.pointer("/interaction/status").and_then(Value::as_str);
            if let Some(st) = status {
                if st != "completed" {
                    return Err("Gemini 合成未完成".to_string());
                }
            }
            if !*has_audio || carry_byte.is_some() {
                return Err("Gemini 未返回完整音频".to_string());
            }
            Ok(true)
        }
        "step.delta" => {
            let Some(delta) = event.get("delta").and_then(Value::as_object) else {
                return Ok(false);
            };
            if delta.get("type").and_then(Value::as_str) != Some("audio") {
                return Ok(false);
            }
            let Some(encoded) = delta.get("data").and_then(Value::as_str) else {
                return Ok(false);
            };
            let bytes = base64::engine::general_purpose::STANDARD
                .decode(encoded)
                .map_err(|_| "Gemini 返回无效的音频编码".to_string())?;
            let mut joined = Vec::with_capacity(bytes.len() + usize::from(carry_byte.is_some()));
            if let Some(b) = carry_byte.take() {
                joined.push(b);
            }
            joined.extend_from_slice(&bytes);
            let aligned = joined.len() & !1;
            if joined.len() > aligned {
                *carry_byte = Some(joined[aligned]);
                joined.truncate(aligned);
            }
            if !joined.is_empty() {
                *total_pcm_bytes = total_pcm_bytes.saturating_add(joined.len());
                if *total_pcm_bytes > MAX_TTS_STREAM_PCM_BYTES {
                    return Err("Gemini 流式语音累计音频超过 64 MiB 安全上限".to_string());
                }
                *has_audio = true;
                if tx.send(Ok(joined)).await.is_err() {
                    return Ok(true);
                }
            }
            Ok(false)
        }
        _ => Ok(false),
    }
}

pub fn parse_mimo_tts_audio(raw: &[u8]) -> Result<Vec<u8>, String> {
    let root: Value = serde_json::from_slice(raw)
        .map_err(|_| "MiMo 语音合成响应不是 JSON（检查该服务的端点与协议是否匹配）".to_string())?;
    let data = root
        .pointer("/choices/0/message/audio/data")
        .and_then(Value::as_str)
        .ok_or_else(|| "MiMo 语音合成响应缺音频字段（choices[0].message.audio.data）".to_string())?;
    base64::engine::general_purpose::STANDARD
        .decode(data)
        .map_err(|_| "MiMo 语音合成的音频不是合法 base64（响应可能被网关截断）".to_string())
}

pub fn parse_minimax_audio(raw: &str) -> Result<Vec<u8>, String> {
    let root: Value = serde_json::from_str(raw)
        .map_err(|_| "MiniMax 返回了无法识别的合成响应".to_string())?;
    let status = root
        .get("base_resp")
        .and_then(Value::as_object)
        .ok_or_else(|| "MiniMax 响应缺少业务状态".to_string())?;
    let code = status
        .get("status_code")
        .and_then(Value::as_i64)
        .ok_or_else(|| "MiniMax 响应缺少状态码".to_string())?;
    if code != 0 {
        let msg = status.get("status_msg").and_then(Value::as_str).unwrap_or("");
        return Err(format!("MiniMax 合成失败（{code}）：{msg}"));
    }
    let hex = root
        .pointer("/data/audio")
        .and_then(Value::as_str)
        .ok_or_else(|| "MiniMax 响应缺少音频".to_string())?;
    if hex.len() % 2 != 0 {
        return Err("MiniMax 音频不是合法十六进制".to_string());
    }
    let mut out = Vec::with_capacity(hex.len() / 2);
    let bytes = hex.as_bytes();
    let (pairs, _) = bytes.as_chunks::<2>();
    for pair in pairs {
        let hi = (pair[0] as char).to_digit(16);
        let lo = (pair[1] as char).to_digit(16);
        match (hi, lo) {
            (Some(h), Some(l)) => out.push(((h << 4) | l) as u8),
            _ => return Err("MiniMax 音频不是合法十六进制".to_string()),
        }
    }
    Ok(out)
}

pub fn parse_qwen_audio_url(raw: &str) -> Result<String, String> {
    let root: Value = serde_json::from_str(raw)
        .map_err(|_| "阿里云返回了无法识别的合成响应".to_string())?;
    let code = root.get("code").and_then(Value::as_str).unwrap_or("");
    if !code.is_empty() {
        return Err(format!("Qwen 合成失败（{code}）"));
    }
    let raw_url = root
        .pointer("/output/audio/url")
        .and_then(Value::as_str)
        .ok_or_else(|| "Qwen 响应缺少有效的音频链接".to_string())?;
    let mut parsed =
        reqwest::Url::parse(raw_url).map_err(|_| "Qwen 响应缺少有效的音频链接".to_string())?;
    if !parsed.username().is_empty() || parsed.password().is_some() {
        return Err("Qwen 音频链接格式无效".to_string());
    }
    let host = parsed
        .host_str()
        .filter(|h| !h.trim().is_empty())
        .ok_or_else(|| "Qwen 响应缺少有效的音频链接".to_string())?;
    if crate::multimodal::is_blocked_ssrf_host(host) {
        return Err(format!("安全策略拦截 Qwen 音频链接指向内网或回环地址：{host}"));
    }
    match parsed.scheme() {
        "https" => {}
        "http" => {
            let is_official_oss = host.starts_with("dashscope-result-")
                && host.contains(".oss-")
                && host.ends_with(".aliyuncs.com")
                && host.bytes().all(|b| {
                    b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-' || b == b'.'
                });
            if !is_official_oss {
                return Err("Qwen 返回了不支持的明文音频链接".to_string());
            }
            parsed
                .set_scheme("https")
                .map_err(|_| "Qwen 音频链接升级 HTTPS 失败".to_string())?;
        }
        _ => return Err("Qwen 音频链接协议不受支持".to_string()),
    }
    Ok(parsed.to_string())
}

pub fn read_doubao_audio(raw: &[u8]) -> Result<Vec<u8>, String> {
    let mut audio = Vec::new();
    let de = serde_json::Deserializer::from_slice(raw).into_iter::<Value>();
    for item in de {
        let obj = item
            .ok()
            .and_then(|v| v.as_object().cloned())
            .ok_or_else(|| "豆包语音返回了无效的音频帧".to_string())?;
        let code = obj
            .get("code")
            .and_then(Value::as_i64)
            .ok_or_else(|| "豆包语音返回了无效的音频帧".to_string())?;
        if code != 0 && code != 20_000_000 {
            let msg: String = obj
                .get("message")
                .and_then(Value::as_str)
                .unwrap_or("")
                .chars()
                .take(200)
                .collect();
            return Err(format!("豆包语音合成失败（{code}）：{msg}"));
        }
        if let Some(b64) = obj
            .get("data")
            .and_then(Value::as_str)
            .filter(|s| !s.is_empty())
        {
            let decoded = base64::engine::general_purpose::STANDARD
                .decode(b64)
                .map_err(|_| "豆包语音返回了无效的 Base64 音频".to_string())?;
            audio.extend_from_slice(&decoded);
        }
        if code == 20_000_000 {
            return Ok(audio);
        }
    }
    Err("豆包语音响应提前结束，未收到合成完成标记".to_string())
}

pub fn read_gemini_wav(raw: &str) -> Result<Vec<u8>, String> {
    let root: Value =
        serde_json::from_str(raw).map_err(|_| "Gemini 返回无效的语音响应".to_string())?;
    let steps = root
        .get("steps")
        .and_then(Value::as_array)
        .ok_or_else(|| "Gemini 缺少语音输出".to_string())?;
    let mut last_data: Option<&str> = None;
    for step in steps {
        if step.get("type").and_then(Value::as_str) != Some("model_output") {
            continue;
        }
        if let Some(content) = step.get("content").and_then(Value::as_array) {
            for part in content {
                if part.get("type").and_then(Value::as_str) == Some("audio") {
                    if let Some(d) = part.get("data").and_then(Value::as_str) {
                        last_data = Some(d);
                    }
                }
            }
        }
    }
    let data = last_data.ok_or_else(|| "Gemini 缺少音频数据".to_string())?;
    let bytes = base64::engine::general_purpose::STANDARD
        .decode(data)
        .map_err(|_| "Gemini 返回无效的音频编码".to_string())?;
    check_tts_wav(bytes, "Gemini", false)
}

/// 校验并修补流式 WAV 头（1:1 对齐 JVM `TtsWave.kt`）。
pub fn check_tts_wav(mut bytes: Vec<u8>, label: &str, streamed: bool) -> Result<Vec<u8>, String> {
    let invalid = || format!("{label} 返回的 WAV 无效或不完整");
    if bytes.len() < 12 || &bytes[0..4] != b"RIFF" || &bytes[8..12] != b"WAVE" {
        return Err(invalid());
    }
    let riff_size = u32::from_le_bytes([bytes[4], bytes[5], bytes[6], bytes[7]]) as u64;
    let is_streaming = |v: u64| v == 0 || v == 0xFFFF_FFFF || v == 0x7FFF_FFFF;
    let patch_riff = streamed && is_streaming(riff_size);
    if !patch_riff && riff_size != (bytes.len() - 8) as u64 {
        return Err(invalid());
    }

    let mut p = 12usize;
    let mut frame_size = 0usize;
    let mut has_audio = false;
    while p + 8 <= bytes.len() {
        let declared =
            u32::from_le_bytes([bytes[p + 4], bytes[p + 5], bytes[p + 6], bytes[p + 7]]) as u64;
        let start = p + 8;
        let is_data = &bytes[p..p + 4] == b"data";
        let patch_data = is_data && streamed && is_streaming(declared);
        let size = if patch_data {
            (bytes.len() - start) as u64
        } else {
            declared
        };
        if size > (bytes.len() - start) as u64 {
            return Err(invalid());
        }
        if &bytes[p..p + 4] == b"fmt " {
            if size < 16 {
                return Err(invalid());
            }
            frame_size = u16::from_le_bytes([bytes[start + 12], bytes[start + 13]]) as usize;
        } else if is_data {
            if frame_size == 0 || size == 0 || size % (frame_size as u64) != 0 {
                return Err(invalid());
            }
            if patch_data {
                let patched = (size as u32).to_le_bytes();
                bytes[p + 4..p + 8].copy_from_slice(&patched);
            }
            has_audio = true;
        }
        let end = start as u64 + size + (size & 1);
        if end > bytes.len() as u64 {
            return Err(invalid());
        }
        p = end as usize;
    }
    if !has_audio || p != bytes.len() {
        return Err(invalid());
    }
    if patch_riff {
        let patched = ((bytes.len() - 8) as u32).to_le_bytes();
        bytes[4..8].copy_from_slice(&patched);
    }
    Ok(bytes)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn minimal_wav(pcm: &[u8], streaming_sentinel: bool) -> Vec<u8> {
        let data_len = pcm.len() as u32;
        let riff_len = 36 + data_len;
        let mut out = Vec::new();
        out.extend_from_slice(b"RIFF");
        out.extend_from_slice(
            &(if streaming_sentinel { 0xFFFF_FFFF } else { riff_len }).to_le_bytes(),
        );
        out.extend_from_slice(b"WAVE");
        out.extend_from_slice(b"fmt ");
        out.extend_from_slice(&16u32.to_le_bytes());
        out.extend_from_slice(&1u16.to_le_bytes());
        out.extend_from_slice(&1u16.to_le_bytes());
        out.extend_from_slice(&24000u32.to_le_bytes());
        out.extend_from_slice(&48000u32.to_le_bytes());
        out.extend_from_slice(&2u16.to_le_bytes());
        out.extend_from_slice(&16u16.to_le_bytes());
        out.extend_from_slice(b"data");
        out.extend_from_slice(&(if streaming_sentinel { 0 } else { data_len }).to_le_bytes());
        out.extend_from_slice(pcm);
        out
    }

    #[test]
    fn check_tts_wav_patches_streaming_headers() {
        let raw = minimal_wav(&[1, 2, 3, 4], true);
        let patched = check_tts_wav(raw, "DeepSeek", true).unwrap();
        assert_eq!(
            u32::from_le_bytes([patched[4], patched[5], patched[6], patched[7]]),
            40
        );
        assert_eq!(
            u32::from_le_bytes([patched[40], patched[41], patched[42], patched[43]]),
            4
        );
    }

    #[test]
    fn parses_minimax_hex_and_doubao_frames_and_mimo_and_gemini() {
        let mm = r#"{"base_resp":{"status_code":0,"status_msg":""},"data":{"audio":"deadbeef"}}"#;
        assert_eq!(parse_minimax_audio(mm).unwrap(), vec![0xDE, 0xAD, 0xBE, 0xEF]);

        let db = format!(
            "{{\"code\":0,\"data\":\"{}\"}}{{\"code\":20000000,\"data\":\"\"}}",
            base64::engine::general_purpose::STANDARD.encode(b"abc")
        );
        assert_eq!(read_doubao_audio(db.as_bytes()).unwrap(), b"abc");

        let mimo = format!(
            "{{\"choices\":[{{\"message\":{{\"audio\":{{\"data\":\"{}\"}}}}}}]}}",
            base64::engine::general_purpose::STANDARD.encode(b"mimo")
        );
        assert_eq!(parse_mimo_tts_audio(mimo.as_bytes()).unwrap(), b"mimo");

        let wav = minimal_wav(&[0, 1, 2, 3], false);
        let gemini = format!(
            "{{\"steps\":[{{\"type\":\"model_output\",\"content\":[{{\"type\":\"audio\",\"data\":\"{}\"}}]}}]}}",
            base64::engine::general_purpose::STANDARD.encode(&wav)
        );
        assert_eq!(read_gemini_wav(&gemini).unwrap(), wav);

        let qwen =
            r#"{"output":{"audio":{"url":"http://dashscope-result-bj.oss-cn-beijing.aliyuncs.com/a.wav?sig=1"}}}"#;
        assert!(parse_qwen_audio_url(qwen)
            .unwrap()
            .starts_with("https://dashscope-result-bj"));
    }

    #[test]
    fn parse_qwen_audio_url_blocks_https_and_ipv6_ssrf_targets() {
        // 正例：公网 HTTPS 音频链接正常放行
        let ok = r#"{"output":{"audio":{"url":"https://dashscope-result-bj.oss-cn-beijing.aliyuncs.com/ok.wav"}}}"#;
        assert_eq!(
            parse_qwen_audio_url(ok).unwrap(),
            "https://dashscope-result-bj.oss-cn-beijing.aliyuncs.com/ok.wav"
        );

        // 反例：即使 scheme == "https"，仍必须拦死 loopback / IMDS / 私网 / 保留网段 / IPv4-mapped & compatible IPv6 / userinfo
        for bad_url in [
            "https://127.0.0.1/secret.wav",
            "https://0.1.2.3/secret.wav",
            "https://240.0.0.1/secret.wav",
            "https://169.254.169.254/latest/meta-data/",
            "https://[::1]/secret.wav",
            "https://[::127.0.0.1]/secret.wav",
            "https://[::ffff:127.0.0.1]/secret.wav",
            "https://[::ffff:169.254.169.254]/meta",
            "https://localhost/secret.wav",
            "https://localhost.localdomain/secret.wav",
            "https://metadata.google.internal/computeMetadata/v1/",
            "https://metadata.goog/computeMetadata/v1/",
            "https://instance-data/latest/meta-data/",
            "https://10.0.0.1/internal.wav",
            "https://user:pass@dashscope-result-bj.oss-cn-beijing.aliyuncs.com/a.wav",
            "file:///etc/passwd",
        ] {
            let payload = format!(r#"{{"output":{{"audio":{{"url":"{bad_url}"}}}}}}"#);
            let err = parse_qwen_audio_url(&payload)
                .expect_err(&format!("expected SSRF block for {bad_url}"));
            assert!(
                err.contains("安全策略拦截")
                    || err.contains("协议不受支持")
                    || err.contains("缺少有效")
                    || err.contains("格式无效"),
                "unexpected error for {bad_url}: {err}"
            );
        }
    }
}
