use crate::types::{ChatStreamEvent, PromptImage, PromptMessage, PromptVideo, ToolCall};
use base64::Engine;
use mio_model::{Provider, ProviderType, VideoInputFormat};
use serde_json::{Map, Value};
use std::collections::{BTreeMap, HashMap};
use std::path::Path;
use std::sync::{Arc, RwLock};

/// 可选宿主机图片编解码回调（如 Android `AndroidMediaCodec`：EXIF 纠偏 + 1568px/2MP 缩放 + HEIC→JPEG）。
pub type HostImageEncoderFn =
    Arc<dyn Fn(&Path, u32, u64, u8) -> Option<(String, Vec<u8>)> + Send + Sync>;

static HOST_IMAGE_ENCODER: RwLock<Option<HostImageEncoderFn>> = RwLock::new(None);

/// 供宿主平台启动时注册可选图片转码/缩放钩子（零平台分支）。
pub fn install_host_image_encoder(encoder: Option<HostImageEncoderFn>) {
    if let Ok(mut guard) = HOST_IMAGE_ENCODER.write() {
        *guard = encoder;
    }
}

fn try_host_encode_image(path: &Path) -> Option<(String, Vec<u8>)> {
    let encoder = HOST_IMAGE_ENCODER.read().ok()?.as_ref().cloned()?;
    encoder(path, 1568, 2_000_000, 85)
}

/// 单次请求内联原始 MP4 体积预算（4 MB，最新用户轮优先，与 JVM `ChatRequestMedia.kt` 1:1 对齐）。
const MAX_INLINE_VIDEO_BYTES: usize = 4 * 1024 * 1024;
/// 单次请求历史图片固定上限（向后兼容原 `evict_historical_images` 语义）。
pub const MAX_HISTORICAL_IMAGES: usize = 6;
/// 滞回批量逐出高水位：历史旧图累计超过 10 张才触发一次批量清理（0..=10 张期间前缀零变异，100% 命中 KV-Cache）。
pub const HISTORICAL_IMAGE_HIGH_WATER: usize = 10;
/// 滞回批量逐出低水位：触发清理后一次性回落至保留最近 4 张历史旧图，为后续 6 轮留足缓冲。
pub const HISTORICAL_IMAGE_LOW_WATER: usize = 4;
const EVICTED_IMAGE_PLACEHOLDER: &str = "[历史图片已卸载：如需查看请重新截屏或读取原文件]";

/// 历史旧图窗口逐出（固定上限版）：无条件保留最新一条用户消息里的全部图片，其余更早消息最多保留最近 `max_historical` 张。
pub fn evict_historical_images(
    messages: &[PromptMessage],
    max_historical: usize,
) -> Vec<PromptMessage> {
    evict_historical_images_hysteresis(messages, max_historical, max_historical)
}

/// 历史旧图滞回批量逐出（KV-Cache 友好）：
/// - 最新一条用户消息内的全部图片无条件 100% 保留；
/// - 历史图片数 `<= high_water` 时原样返回（绝不逐轮改动前缀破坏 KV-Cache）；
/// - 仅当超过 `high_water` 时一次性批量卸载最早图片回落至 `low_water` 张。
pub fn evict_historical_images_hysteresis(
    messages: &[PromptMessage],
    high_water: usize,
    low_water: usize,
) -> Vec<PromptMessage> {
    let last_user_idx = messages.iter().rposition(|m| m.role == "user");
    let historical_total: usize = messages
        .iter()
        .enumerate()
        .filter(|(i, _)| Some(*i) != last_user_idx)
        .map(|(_, m)| m.images.len())
        .sum();
    if historical_total <= high_water {
        return messages.to_vec();
    }
    let mut keep_budget = low_water.min(high_water);
    let mut out = messages.to_vec();
    for idx in (0..out.len()).rev() {
        if Some(idx) == last_user_idx || out[idx].images.is_empty() {
            continue;
        }
        let img_count = out[idx].images.len();
        if keep_budget >= img_count {
            keep_budget -= img_count;
            continue;
        }
        let drop_count = img_count - keep_budget;
        let kept = out[idx].images.split_off(drop_count);
        out[idx].images = kept;
        keep_budget = 0;
        for _ in 0..drop_count {
            out[idx].texts.push(EVICTED_IMAGE_PLACEHOLDER.to_string());
        }
    }
    out
}

/// Anthropic API 版本号：唯一权威常量。
pub const ANTHROPIC_VERSION: &str = "2023-06-01";

/// extraBody 不得覆写的请求骨架键（覆盖 OpenAI / Responses / Claude / Gemini）。
const RESERVED_REQUEST_KEYS: &[&str] = &[
    "model",
    "messages",
    "stream",
    "stream_options",
    "input",
    "contents",
    "systemInstruction",
];

/// 按协议族生成鉴权 HTTP 头（密钥自动 trim）。
pub fn auth_headers(provider: &Provider) -> Vec<(String, String)> {
    let key = provider.api_key.trim();
    match provider.provider_type {
        ProviderType::OpenAI | ProviderType::OpenAIResponses => {
            vec![("Authorization".to_string(), format!("Bearer {key}"))]
        }
        ProviderType::Claude => vec![
            ("x-api-key".to_string(), key.to_string()),
            ("anthropic-version".to_string(), ANTHROPIC_VERSION.to_string()),
        ],
        ProviderType::Google => vec![("x-goog-api-key".to_string(), key.to_string())],
    }
}

/// HTTP 非 2xx 状态码 → 面向用户的中文可读提示（默认 LLM 服务商语义）。
pub fn http_failure_message(code: u16) -> String {
    crate::wire_trace::http_failure_message_for_domain(
        crate::wire_trace::HttpErrorDomain::LlmProvider,
        code,
    )
}

/// 解析 HTTP `Retry-After` 头（目前支持标准秒数形式，转为毫秒）。
pub fn parse_retry_after_ms(raw: Option<&str>) -> Option<u64> {
    raw?.trim().parse::<u64>().ok().map(|sec| sec.saturating_mul(1000))
}

/// 剥离请求骨架保留键，确保 `extra_body` 只能增改扩展参数。
pub fn without_reserved_keys(overlay: &Map<String, Value>) -> Map<String, Value> {
    overlay
        .iter()
        .filter(|(k, _)| !RESERVED_REQUEST_KEYS.contains(&k.as_str()))
        .map(|(k, v)| (k.clone(), v.clone()))
        .collect()
}

/// 附加请求体片段深度合并：对象递归合并，标量/数组覆盖，`Value::Null` 摘除该键并清理空对象。
pub fn deep_merge_json(mut base: Map<String, Value>, overlay: Option<&Map<String, Value>>) -> Map<String, Value> {
    let Some(overlay) = overlay else {
        return base;
    };
    if overlay.is_empty() {
        return base;
    }
    for (key, value) in overlay {
        match value {
            Value::Null => {
                base.remove(key);
            }
            Value::Object(overlay_obj) => {
                if let Some(Value::Object(existing_obj)) = base.remove(key) {
                    let merged = deep_merge_json(existing_obj, Some(overlay_obj));
                    base.insert(key.clone(), Value::Object(merged));
                } else {
                    let cleaned = deep_merge_json(Map::new(), Some(overlay_obj));
                    if !cleaned.is_empty() {
                        base.insert(key.clone(), Value::Object(cleaned));
                    }
                }
            }
            other => {
                base.insert(key.clone(), other.clone());
            }
        }
    }
    base
}

/// 解析单条 SSE 文本行（与 JVM `SseFrameDecoder` 语义完全一致）。
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SseFrame {
    Data(String),
    Done,
    Ignore,
}

pub fn decode_sse_line(line: &str) -> SseFrame {
    let line = line.trim_end_matches('\r');
    if line.starts_with("event:") || !line.starts_with("data:") {
        return SseFrame::Ignore;
    }
    let payload = line["data:".len()..].trim();
    if payload.is_empty() {
        return SseFrame::Ignore;
    }
    if payload == "[DONE]" {
        return SseFrame::Done;
    }
    SseFrame::Data(payload.to_string())
}

/// 仅抽提对话历史前的连续 system/developer 为顶层系统指令；
/// 尾部/中间的 system/developer 就地转为 `<system-reminder>` user 块，保护 KV 缓存前缀并避免 Claude/Gemini 400。
#[derive(Debug, Clone)]
pub struct PartitionedSystemPrompt {
    pub leading_system: String,
    pub conversation: Vec<PromptMessage>,
}

pub fn is_system_role(role: &str) -> bool {
    role == "system" || role == "developer"
}

pub fn partition_leading_system(messages: &[PromptMessage]) -> PartitionedSystemPrompt {
    let Some(first_conv) = messages.iter().position(|m| !is_system_role(&m.role)) else {
        let leading = messages
            .iter()
            .map(|m| m.texts.join("\n"))
            .collect::<Vec<_>>()
            .join("\n");
        return PartitionedSystemPrompt {
            leading_system: leading,
            conversation: Vec::new(),
        };
    };

    let leading = messages[..first_conv]
        .iter()
        .map(|m| m.texts.join("\n"))
        .collect::<Vec<_>>()
        .join("\n");

    let mut conversation = Vec::with_capacity(messages.len() - first_conv);
    for msg in &messages[first_conv..] {
        if is_system_role(&msg.role) {
            if let Some(reminder) = wrap_inline_system_reminder(&msg.texts) {
                conversation.push(PromptMessage::text("user", reminder));
            }
        } else {
            conversation.push(msg.clone());
        }
    }

    PartitionedSystemPrompt {
        leading_system: leading,
        conversation,
    }
}

pub fn wrap_inline_system_reminder(texts: &[String]) -> Option<String> {
    let joined = texts.join("\n");
    let trimmed = joined.trim();
    if trimmed.is_empty() {
        return None;
    }
    if trimmed.starts_with("<system-reminder>") && trimmed.ends_with("</system-reminder>") {
        Some(trimmed.to_string())
    } else {
        Some(format!("<system-reminder>\n{trimmed}\n</system-reminder>"))
    }
}

/// 将内存图片字节按魔数嗅探 / MIME 提示编码为 `(mime_type, base64_data)`。
pub fn encode_image_bytes(
    bytes: &[u8],
    mime_hint: Option<&str>,
    path_hint: Option<&Path>,
) -> Option<(String, String)> {
    if bytes.is_empty() {
        return None;
    }
    let mime = sniff_image_mime(bytes)
        .or_else(|| {
            mime_hint
                .map(str::trim)
                .filter(|s| s.to_ascii_lowercase().starts_with("image/"))
                .map(ToOwned::to_owned)
        })
        .or_else(|| path_hint.map(guess_image_mime))
        .unwrap_or_else(|| "image/png".to_string());
    let b64 = base64::engine::general_purpose::STANDARD.encode(bytes);
    Some((mime, b64))
}

/// 将已校验的本地图片文件编码为 `(mime_type, base64_data)`：
/// 优先走宿主机编解码器（EXIF 纠偏 + 缩放 + HEIC→JPEG），回落原始读取 + 魔数嗅探。
pub fn encode_image_file(path: &Path, mime_hint: Option<&str>) -> Option<(String, String)> {
    if !path.is_file() {
        return None;
    }
    if let Some((mime, encoded)) = try_host_encode_image(path) {
        if !encoded.is_empty() {
            let b64 = base64::engine::general_purpose::STANDARD.encode(encoded);
            return Some((mime, b64));
        }
    }
    let bytes = std::fs::read(path).ok()?;
    encode_image_bytes(&bytes, mime_hint, Some(path))
}

/// 把 `PromptImage` 提取为 `(mime_type, base64_data)`，供 Claude / Gemini 内联图像使用。
pub fn encode_image_inline(img: &PromptImage) -> Option<(String, String)> {
    if let Some(data) = &img.base64_data {
        if !data.is_empty() {
            let mime = img
                .mime_type
                .clone()
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| "image/png".to_string());
            return Some((mime, data.clone()));
        }
    }
    if let Some(rest) = img.url.strip_prefix("data:") {
        if let Some((meta, data)) = rest.split_once(";base64,") {
            if !data.is_empty() {
                let mime = if meta.is_empty() { "image/png" } else { meta };
                return Some((mime.to_string(), data.to_string()));
            }
        }
        tracing::warn!(
            url = %image_url_log_preview(&img.url),
            "图片 data URI 缺少有效 base64 载荷，发往模型前已跳过"
        );
        return None;
    }
    // 仅允许规范绝对路径（支持 `file:///` 与绝对裸路径），严格拒收相对路径与含 `..` 的路径穿越样本
    let local_str = strip_file_uri(&img.url);
    let path = std::path::Path::new(&local_str);
    let safe_abs_path = path.is_absolute()
        && !path
            .components()
            .any(|c| matches!(c, std::path::Component::ParentDir));
    if safe_abs_path {
        if let Some(encoded) = encode_image_file(path, img.mime_type.as_deref()) {
            return Some(encoded);
        }
    }
    tracing::warn!(
        url = %image_url_log_preview(&img.url),
        "无法解析或编码图片附件，发往模型前已跳过"
    );
    None
}

fn image_url_log_preview(raw: &str) -> String {
    let trimmed = raw.trim();
    if let Some(idx) = trimmed.find(";base64,") {
        let head: String = trimmed[..idx + ";base64,".len()].chars().take(80).collect();
        return format!("{head}<redacted>");
    }
    let mut out: String = trimmed.chars().take(120).collect();
    if trimmed.chars().count() > 120 {
        out.push_str("...");
    }
    out
}

fn sniff_image_mime(bytes: &[u8]) -> Option<String> {
    if bytes.len() >= 3 && bytes[0] == 0xFF && bytes[1] == 0xD8 && bytes[2] == 0xFF {
        return Some("image/jpeg".to_string());
    }
    if bytes.len() >= 8 && &bytes[0..8] == b"\x89PNG\r\n\x1a\n" {
        return Some("image/png".to_string());
    }
    if bytes.len() >= 12 && &bytes[0..4] == b"RIFF" && &bytes[8..12] == b"WEBP" {
        return Some("image/webp".to_string());
    }
    if bytes.len() >= 6 && (&bytes[0..6] == b"GIF87a" || &bytes[0..6] == b"GIF89a") {
        return Some("image/gif".to_string());
    }
    None
}

/// 把 `PromptImage` 规范化为 OpenAI `image_url`（远程 URL / `data:` URI 直接透传，其余转 `data:` URI）。
pub fn image_url_for_openai(img: &PromptImage) -> Option<String> {
    if img.url.starts_with("http://")
        || img.url.starts_with("https://")
        || img.url.starts_with("data:")
    {
        return Some(img.url.clone());
    }
    let (mime, b64) = encode_image_inline(img)?;
    Some(format!("data:{mime};base64,{b64}"))
}

/// 按请求总预算（4 MB）编码用户消息中的本地 `video/mp4` 为 Base64（最新轮优先，保留同轮顺序）。
pub fn encode_videos_for_format(
    messages: &[PromptMessage],
    expected: VideoInputFormat,
    actual: Option<VideoInputFormat>,
) -> HashMap<usize, Vec<String>> {
    if actual != Some(expected) {
        return HashMap::new();
    }
    let mut remaining = MAX_INLINE_VIDEO_BYTES;
    let mut out = HashMap::new();
    for (idx, msg) in messages.iter().enumerate().rev() {
        if msg.role != "user" || msg.videos.is_empty() {
            continue;
        }
        let mut clips = Vec::new();
        for video in &msg.videos {
            if let Some(bytes) = read_inline_video(video, remaining) {
                remaining = remaining.saturating_sub(bytes.len());
                clips.push(base64::engine::general_purpose::STANDARD.encode(bytes));
            }
        }
        if !clips.is_empty() {
            out.insert(idx, clips);
        }
    }
    out
}

fn read_inline_video(video: &PromptVideo, remaining: usize) -> Option<Vec<u8>> {
    if !video.mime.eq_ignore_ascii_case("video/mp4") || remaining == 0 {
        return None;
    }
    let local_path = strip_file_uri(&video.url);
    let path = std::path::Path::new(&local_path);
    let meta = std::fs::metadata(path).ok()?;
    let len = meta.len() as usize;
    if !meta.is_file() || len == 0 || len > remaining {
        return None;
    }
    std::fs::read(path).ok()
}

/// 跨平台剥离 `file://` URI 并解码 `%XX` 百分号转义（Windows `file:///D:/My%20File` -> `D:/My File`）。
pub fn strip_file_uri(raw: &str) -> String {
    let trimmed = raw.trim();
    if let Some(rest) = trimmed.strip_prefix("file:///") {
        let decoded = percent_decode_path(rest);
        let b = decoded.as_bytes();
        if b.len() >= 2 && b[0].is_ascii_alphabetic() && b[1] == b':' {
            return decoded;
        }
        return format!("/{decoded}");
    }
    if let Some(rest) = trimmed.strip_prefix("file://") {
        return percent_decode_path(rest);
    }
    trimmed.to_string()
}

fn percent_decode_path(s: &str) -> String {
    if !s.contains('%') {
        return s.to_string();
    }
    let bytes = s.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let (Some(hi), Some(lo)) = (hex_val(bytes[i + 1]), hex_val(bytes[i + 2])) {
                out.push((hi << 4) | lo);
                i += 3;
                continue;
            }
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8(out).unwrap_or_else(|_| s.to_string())
}

fn hex_val(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

fn guess_image_mime(path: &std::path::Path) -> String {
    match path
        .extension()
        .and_then(|s| s.to_str())
        .map(|s| s.to_ascii_lowercase())
        .as_deref()
    {
        Some("jpg") | Some("jpeg") => "image/jpeg".to_string(),
        Some("webp") => "image/webp".to_string(),
        Some("gif") => "image/gif".to_string(),
        _ => "image/png".to_string(),
    }
}

/// 流式 tool_calls 单槽位累积器。
#[derive(Debug, Default)]
pub struct ToolCallAcc {
    pub id: Option<String>,
    pub name: Option<String>,
    pub arguments: String,
    pub start_emitted: bool,
    pub thought_signature: Option<String>,
}

/// 流式协议专有块单槽位累积器（Claude thinking / server_tool_use / web_search_tool_result / OpenAI Responses 加密推理块）。
#[derive(Debug, Default)]
pub struct NativeBlockAcc {
    pub block_type: Option<String>,
    pub text: String,
    pub signature: Option<String>,
    pub raw_block: Option<Map<String, Value>>,
    pub input_json: String,
}

/// 协议给出终止原因时只放行成功原因；其余一律转 Failed（防止截断回复授权工具执行）。
pub fn stream_end(reason: Option<&str>, successful_reasons: &[&str]) -> Option<ChatStreamEvent> {
    let reason = reason.filter(|s| !s.is_empty())?;
    if successful_reasons.contains(&reason) {
        Some(ChatStreamEvent::done())
    } else {
        Some(incomplete_stream(reason))
    }
}

pub fn incomplete_stream(reason: &str) -> ChatStreamEvent {
    ChatStreamEvent::failed(format!("生成未完成（{reason}）"))
}

/// 仅在成功终态后调用：整批工具参数 JSON 校验通过才允许发出 `ToolCalls`。
pub fn completed_tool_calls(
    accumulated: &BTreeMap<i32, ToolCallAcc>,
) -> Result<Vec<ToolCall>, String> {
    let mut out = Vec::new();
    for (&index, acc) in accumulated {
        let name = acc.name.as_deref().unwrap_or("");
        if name.trim().is_empty() {
            continue;
        }
        let raw = acc.arguments.trim();
        let arguments = if raw.is_empty() {
            Map::new()
        } else {
            let parsed: Value = serde_json::from_str(raw)
                .map_err(|_| format!("工具调用「{name}」参数 JSON 不完整或格式错误"))?;
            match parsed {
                Value::Object(map) => map,
                _ => return Err(format!("工具调用「{name}」参数 JSON 不完整或格式错误")),
            }
        };
        out.push(ToolCall {
            id: acc
                .id
                .clone()
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| format!("call_{index}")),
            name: name.to_string(),
            arguments,
            thought_signature: acc.thought_signature.clone(),
        });
    }
    Ok(out)
}

/// JSON 对象便捷取字符串字段（非字符串或 null 返回 None）。
pub fn json_str<'a>(obj: &'a Map<String, Value>, key: &str) -> Option<&'a str> {
    obj.get(key).and_then(Value::as_str)
}

/// JSON 对象便捷取 i64 字段。
pub fn json_i64(obj: &Map<String, Value>, key: &str) -> Option<i64> {
    obj.get(key).and_then(Value::as_i64)
}

/// JSON 对象便捷取 i32 字段。
pub fn json_i32(obj: &Map<String, Value>, key: &str) -> Option<i32> {
    obj.get(key)
        .and_then(Value::as_i64)
        .and_then(|v| i32::try_from(v).ok())
}

/// 判断单个 URL 路径段是否为 API 版本段（如 `v1`、`v2`、`v3`、`v4`、`v1beta`、`v1alpha`）。
pub fn is_version_segment(seg: &str) -> bool {
    let s = seg.trim().to_ascii_lowercase();
    let Some(rest) = s.strip_prefix('v') else {
        return false;
    };
    let digits_end = rest.bytes().take_while(|b| b.is_ascii_digit()).count();
    if digits_end == 0 {
        return false;
    }
    let tail = &rest[digits_end..];
    tail.is_empty() || tail == "alpha" || tail == "beta"
}

/// 检查 URL 路径部分（排除协议、主机名、查询串与锚点）是否已含版本路径段
/// （兼容 `/v1`、`/v2`、`/v3`、`/v4`、`/v1beta`、`/api/v1`、`/api/v3`、`/compatible-mode/v1` 等）。
pub fn has_version_path_segment(url: &str) -> bool {
    let without_query = url.split(['?', '#']).next().unwrap_or(url);
    let path = if let Some(idx) = without_query.find("://") {
        let after_scheme = &without_query[idx + 3..];
        match after_scheme.find('/') {
            Some(slash) => &after_scheme[slash..],
            None => "",
        }
    } else {
        without_query
    };
    path.split('/')
        .filter(|seg| !seg.is_empty())
        .any(is_version_segment)
}

/// 判断 `provider.path` 是否为空或通用聊天/模型列表默认路径
/// （`/chat/completions`、`/responses`、`/messages`、`/models`，含带版本前缀形式），
/// 此类路径仅供聊天流式请求使用，严禁劫持生图、嵌入、精排、语音或视频等非聊天端点。
pub fn is_default_chat_path(raw_path: &str) -> bool {
    let cleaned = raw_path
        .split(['?', '#'])
        .next()
        .unwrap_or(raw_path)
        .trim()
        .trim_matches('/')
        .to_ascii_lowercase();
    if cleaned.is_empty() {
        return true;
    }
    let mut segs: Vec<&str> = cleaned.split('/').filter(|s| !s.is_empty()).collect();
    if segs.first() == Some(&"api") && segs.get(1).is_some_and(|s| is_version_segment(s)) {
        segs.drain(..2);
    } else if segs.first().is_some_and(|s| is_version_segment(s)) {
        segs.drain(..1);
    }
    matches!(
        segs.as_slice(),
        ["chat", "completions"] | ["responses"] | ["messages"] | ["models"]
    )
}

/// 统一非聊天端点 URL 解析原语（生图 / 嵌入 / 精排 / 语音 / 视频共用）：
/// 1. `provider.path` 为空或属于通用聊天默认路径时自动忽略，按 `suffix` 拼接目标端点；
/// 2. 仅保留显式自定义的非聊天 `provider.path`（如自定义代理转发路径）；
/// 3. 识别任意版本路径段（`/v1`、`/v2`、`/v3`、`/v4`、`/v1beta`、`/api/v3` 等），禁止在已有版本段后重复拼 `/v1`。
pub fn resolve_service_api_url(provider: &Provider, default_base: &str, suffix: &str) -> String {
    let base = provider.base_url.trim().trim_end_matches('/');
    let base = if base.is_empty() {
        default_base.trim().trim_end_matches('/')
    } else {
        base
    };
    let custom_path = provider.path.trim();
    if !is_default_chat_path(custom_path) {
        let p = custom_path.trim_start_matches('/');
        if base.ends_with(&format!("/{p}")) {
            return base.to_string();
        }
        return format!("{base}/{p}");
    }
    let suffix_clean = suffix.trim().trim_start_matches('/');
    if suffix_clean.is_empty() || base.ends_with(&format!("/{suffix_clean}")) {
        return base.to_string();
    }
    if has_version_path_segment(base) {
        format!("{base}/{suffix_clean}")
    } else {
        let default_ver = default_base
            .split(['?', '#'])
            .next()
            .unwrap_or(default_base)
            .split('/')
            .rev()
            .find(|seg| is_version_segment(seg))
            .unwrap_or("v1");
        format!("{base}/{default_ver}/{suffix_clean}")
    }
}
