pub use crate::headers::{
    auth_headers, auth_headers_for_profile, http_failure_message, parse_retry_after_ms,
    ANTHROPIC_VERSION,
};
pub use crate::media_io::{
    is_denied_internal_file, parse_safe_local_media_path, read_authorized_local_document_snippet,
    sniff_valid_video_mime, strip_file_uri,
};
pub use crate::sse::{
    assemble_sse_events, completed_tool_calls, decode_sse_line, incomplete_stream, stream_end,
    NativeBlockAcc, SseEvent, SseFrame, SseLineAssembler, ToolCallAcc,
};

use crate::media_io::{has_unsafe_local_media_components, read_bounded_file, read_file_header};
use crate::types::{PromptImage, PromptMessage, PromptVideo};
use base64::Engine;
use mio_model::{Provider, VideoInputFormat};
use serde_json::{Map, Value};
use std::collections::HashMap;
use std::path::Path;
use std::sync::Arc;

/// 可选宿主机图片编解码回调（如 Android `AndroidMediaCodec`：EXIF 纠偏 + 1568px/2MP 缩放 + HEIC→JPEG）。
pub type HostImageEncoderFn =
    Arc<dyn Fn(&Path, u32, u64, u8) -> Option<(String, Vec<u8>)> + Send + Sync>;

/// 单张本地/内联图片硬体积上限（20 MiB，防 OOM 与恶意超大文件读取）。
pub const MAX_INLINE_IMAGE_BYTES: usize = 20 * 1024 * 1024;
/// 单次请求内联原始 MP4 体积预算（4 MB，最新用户轮优先，与 JVM `ChatRequestMedia.kt` 1:1 对齐）。
pub const MAX_INLINE_VIDEO_BYTES: usize = 4 * 1024 * 1024;
const MAX_INLINE_IMAGE_B64_LEN: usize = (MAX_INLINE_IMAGE_BYTES / 3 + 1) * 4 + 64;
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

/// extraBody 不得覆写的请求骨架键（覆盖 OpenAI / Responses / Claude / Gemini / Gemini Interactions）。
const RESERVED_REQUEST_KEYS: &[&str] = &[
    "model",
    "messages",
    "stream",
    "input",
    "contents",
    "system",
    "systemInstruction",
    "system_instruction",
    "system_input",
];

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

/// 将内存图片字节按严格魔数嗅探编码为 `(mime_type, base64_data)`；
/// 强制校验 20 MiB 上限与合法图片魔数，严禁对非图片任意字节回落伪装为 `"image/png"`。
pub fn encode_image_bytes(
    bytes: &[u8],
    _mime_hint: Option<&str>,
    _path_hint: Option<&Path>,
) -> Option<(String, String)> {
    if bytes.is_empty() || bytes.len() > MAX_INLINE_IMAGE_BYTES {
        return None;
    }
    let mime = sniff_image_mime(bytes)?;
    let b64 = base64::engine::general_purpose::STANDARD.encode(bytes);
    Some((mime, b64))
}

/// 将已校验的本地图片文件编码为 `(mime_type, base64_data)`：
/// 先执行 `..` 路径防穿越、20 MiB 体积硬上限与文件头魔数白名单校验，
/// 再优先走宿主机编解码器（EXIF 纠偏 + 缩放 + HEIC→JPEG），回落有界读取 + 魔数嗅探。
pub fn encode_image_file(path: &Path, mime_hint: Option<&str>) -> Option<(String, String)> {
    encode_image_file_with(path, mime_hint, None)
}

pub fn encode_image_file_with(
    path: &Path,
    mime_hint: Option<&str>,
    encoder: Option<&HostImageEncoderFn>,
) -> Option<(String, String)> {
    if has_unsafe_local_media_components(path) {
        return None;
    }
    let meta = std::fs::metadata(path).ok()?;
    if !meta.is_file() || meta.len() == 0 || meta.len() > MAX_INLINE_IMAGE_BYTES as u64 {
        return None;
    }
    let header = read_file_header(path, 32)?;
    sniff_image_mime(&header)?;
    if let Some(enc) = encoder {
        if let Some((_, encoded)) = enc(path, 1568, 2_000_000, 85) {
            if let Some(pair) = encode_image_bytes(&encoded, mime_hint, Some(path)) {
                return Some(pair);
            }
        }
    }
    let bytes = read_bounded_file(path, MAX_INLINE_IMAGE_BYTES)?;
    encode_image_bytes(&bytes, mime_hint, Some(path))
}

/// 把 `PromptImage` 提取为 `(mime_type, base64_data)`，供 Claude / Gemini 内联图像使用。
pub fn encode_image_inline(img: &PromptImage) -> Option<(String, String)> {
    encode_image_inline_with(img, None)
}

pub fn encode_image_inline_with(
    img: &PromptImage,
    encoder: Option<&HostImageEncoderFn>,
) -> Option<(String, String)> {
    if let Some(data) = &img.base64_data {
        if !data.is_empty() && data.len() <= MAX_INLINE_IMAGE_B64_LEN {
            let mime = img
                .mime_type
                .clone()
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| "image/png".to_string());
            return Some((mime, data.clone()));
        }
        if data.len() > MAX_INLINE_IMAGE_B64_LEN {
            tracing::warn!("内联图片 base64 超过 20 MiB 安全上限，发往模型前已跳过");
            return None;
        }
    }
    if let Some(rest) = mio_model::strip_prefix_ignore_ascii_case(&img.url, "data:") {
        if let Some((meta, data)) = mio_model::split_once_ignore_ascii_case(rest, ";base64,") {
            let media_type = meta.split(';').next().unwrap_or("").trim();
            let mime_ok = media_type.is_empty()
                || media_type
                    .to_ascii_lowercase()
                    .starts_with("image/");
            if mime_ok && !data.is_empty() && data.len() <= MAX_INLINE_IMAGE_B64_LEN {
                let mime = if media_type.is_empty() {
                    "image/png"
                } else {
                    media_type
                };
                return Some((mime.to_string(), data.to_string()));
            }
        }
        tracing::warn!(
            url = %image_url_log_preview(&img.url),
            "图片 data URI 缺少有效 image/* base64 载荷或超过体积上限，发往模型前已跳过"
        );
        return None;
    }
    // 仅允许规范绝对本地路径（拒绝 UNC / 非空 authority `file://` / 设备路径 / NTFS ADS / `..`）
    if let Some(path) = parse_safe_local_media_path(&img.url) {
        if let Some(encoded) = encode_image_file_with(&path, img.mime_type.as_deref(), encoder) {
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
    crate::multimodal::sniff_valid_image_mime(bytes).map(ToOwned::to_owned)
}

/// 把 `PromptImage` 规范化为 OpenAI `image_url`（远程 HTTP(S) URL 直接透传；`data:` 与本地路径统一经 `encode_image_inline` 校验 MIME 与 20 MiB 上限）。
pub fn image_url_for_openai(img: &PromptImage) -> Option<String> {
    image_url_for_openai_with(img, None)
}

pub fn image_url_for_openai_with(
    img: &PromptImage,
    encoder: Option<&HostImageEncoderFn>,
) -> Option<String> {
    if mio_model::has_http_scheme(&img.url) {
        return Some(img.url.clone());
    }
    let (mime, b64) = encode_image_inline_with(img, encoder)?;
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
    let Some(path) = parse_safe_local_media_path(&video.url) else {
        tracing::warn!(
            url = %image_url_log_preview(&video.url),
            "视频附件路径非安全本地绝对路径（拦截 UNC/设备/ADS/路径穿越），发往模型前已跳过"
        );
        return None;
    };
    let cap = remaining.min(MAX_INLINE_VIDEO_BYTES);
    let bytes = read_bounded_file(&path, cap)?;
    if sniff_valid_video_mime(&bytes).is_none() {
        tracing::warn!(
            url = %image_url_log_preview(&video.url),
            "视频附件缺少合法 MP4/WebM/MOV 魔数头，发往模型前已跳过"
        );
        return None;
    }
    Some(bytes)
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
/// （`/chat/completions`、`/responses`、`/messages`、`/models`、`/interactions`，含带版本前缀形式），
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
        ["chat", "completions"] | ["responses"] | ["messages"] | ["models"] | ["interactions"]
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

#[cfg(test)]
mod tests {
    use super::*;

    const MINIMAL_PNG: &[u8] = b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR";
    const MINIMAL_MP4: &[u8] = b"\x00\x00\x00\x18ftypmp42\x00\x00\x00\x00";
    const MINIMAL_MOV: &[u8] = b"\x00\x00\x00\x14ftypqt  \x00\x00\x00\x00";
    const MINIMAL_WEBM: &[u8] = b"\x1A\x45\xDF\xA3\x9F\x42\x86\x81\x01";

    #[test]
    fn encode_image_rejects_non_image_files_traversal_and_oversized_payloads() {
        let dir = std::env::temp_dir().join(format!("mio_llm_img_sec_{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();

        // 正例：合法 PNG 文件与合法字节通过魔数校验
        let png_path = dir.join("valid.png");
        std::fs::write(&png_path, MINIMAL_PNG).unwrap();
        let (mime, b64) = encode_image_file(&png_path, None).expect("valid PNG must encode");
        assert_eq!(mime, "image/png");
        assert!(!b64.is_empty());

        let img_ok = PromptImage {
            url: png_path.to_string_lossy().to_string(),
            mime_type: None,
            base64_data: None,
        };
        assert!(encode_image_inline(&img_ok).is_some());

        // 反例：api_key.key / mio.db / JSON / 纯文本即使给 mime_hint="image/png" 也必须拒收
        for (name, payload) in [
            ("api_key.key", b"sk-live-supersecret-123456".as_slice()),
            ("mio.db", b"SQLite format 3\0\x10\x00\x01\x01".as_slice()),
            ("config.json", br#"{"apiKey":"sk-secret"}"#.as_slice()),
            ("notes.txt", b"plain text pretending to be png".as_slice()),
        ] {
            let p = dir.join(name);
            std::fs::write(&p, payload).unwrap();
            assert!(
                encode_image_file(&p, Some("image/png")).is_none(),
                "non-image file {name} must be rejected"
            );
            assert!(
                encode_image_bytes(payload, Some("image/png"), Some(&p)).is_none(),
                "non-image bytes for {name} must never fall back to image/png"
            );
            let inline = PromptImage {
                url: p.to_string_lossy().to_string(),
                mime_type: Some("image/png".into()),
                base64_data: None,
            };
            assert!(encode_image_inline(&inline).is_none());
        }

        // 反例：路径穿越（含 `..`）与相对路径必须拒收
        let traversal = dir.join("sub").join("..").join("valid.png");
        assert!(encode_image_file(&traversal, None).is_none());
        let rel_img = PromptImage {
            url: "../secret.png".into(),
            mime_type: None,
            base64_data: None,
        };
        assert!(encode_image_inline(&rel_img).is_none());

        // 反例：超过 20 MiB 上限的图片文件（即使携带 PNG 魔数头）必须拒收
        let big_path = dir.join("too_big.png");
        let mut big_bytes = vec![0u8; MAX_INLINE_IMAGE_BYTES + 1];
        big_bytes[..MINIMAL_PNG.len()].copy_from_slice(MINIMAL_PNG);
        std::fs::write(&big_path, &big_bytes).unwrap();
        assert!(encode_image_file(&big_path, Some("image/png")).is_none());
        assert!(encode_image_bytes(&big_bytes, Some("image/png"), None).is_none());

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn image_url_for_openai_and_inline_reject_oversized_or_non_image_data_uris() {
        // 正例：合法 image/png data URI 正常通过
        let ok_img = PromptImage {
            url: "data:image/png;base64,iVBORw0KGgo=".into(),
            mime_type: None,
            base64_data: None,
        };
        assert_eq!(
            image_url_for_openai(&ok_img).as_deref(),
            Some("data:image/png;base64,iVBORw0KGgo=")
        );

        // 反例 1：非 image/* MIME（如 text/html）必须拒收
        let html_img = PromptImage {
            url: "data:text/html;base64,PHNjcmlwdD5hbGVydCgxKTwvc2NyaXB0Pg==".into(),
            mime_type: None,
            base64_data: None,
        };
        assert!(encode_image_inline(&html_img).is_none());
        assert!(image_url_for_openai(&html_img).is_none());

        // 反例 2：超 20 MiB 上限的 data URI 在 OpenAI 路径同样必须被拦截（不再绕过）
        let huge_b64 = "A".repeat(MAX_INLINE_IMAGE_B64_LEN + 1);
        let huge_img = PromptImage {
            url: format!("data:image/png;base64,{huge_b64}"),
            mime_type: None,
            base64_data: None,
        };
        assert!(encode_image_inline(&huge_img).is_none());
        assert!(image_url_for_openai(&huge_img).is_none());
    }

    #[test]
    fn read_inline_video_enforces_abs_path_magic_header_and_4mib_cap() {
        let dir = std::env::temp_dir().join(format!("mio_llm_vid_sec_{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();

        // 正例：MP4 / MOV / WebM 魔数识别与绝对路径读取
        assert_eq!(sniff_valid_video_mime(MINIMAL_MP4), Some("video/mp4"));
        assert_eq!(sniff_valid_video_mime(MINIMAL_MOV), Some("video/quicktime"));
        assert_eq!(sniff_valid_video_mime(MINIMAL_WEBM), Some("video/webm"));
        assert_eq!(sniff_valid_video_mime(b"sk-secret-key-plain"), None);
        assert_eq!(sniff_valid_video_mime(b"\x00\x00\x00\x18ftypavif\x00\x00\x00\x00"), None);

        let mp4_path = dir.join("clip.mp4");
        std::fs::write(&mp4_path, MINIMAL_MP4).unwrap();
        let valid_vid = PromptVideo {
            url: mp4_path.to_string_lossy().to_string(),
            mime: "video/mp4".into(),
        };
        assert_eq!(
            read_inline_video(&valid_vid, MAX_INLINE_VIDEO_BYTES).as_deref(),
            Some(MINIMAL_MP4)
        );

        // 反例：伪装成 video/mp4 的 api_key.key / 纯文本必须拒收
        let key_path = dir.join("api_key.key");
        std::fs::write(&key_path, b"sk-live-secret-video-exfil").unwrap();
        let fake_vid = PromptVideo {
            url: key_path.to_string_lossy().to_string(),
            mime: "video/mp4".into(),
        };
        assert!(read_inline_video(&fake_vid, MAX_INLINE_VIDEO_BYTES).is_none());

        // 反例：相对路径与含 `..` 的路径穿越必须拒收
        let rel_vid = PromptVideo {
            url: "clip.mp4".into(),
            mime: "video/mp4".into(),
        };
        assert!(read_inline_video(&rel_vid, MAX_INLINE_VIDEO_BYTES).is_none());
        let trav_vid = PromptVideo {
            url: dir.join("sub").join("..").join("clip.mp4").to_string_lossy().to_string(),
            mime: "video/mp4".into(),
        };
        assert!(read_inline_video(&trav_vid, MAX_INLINE_VIDEO_BYTES).is_none());

        // 反例：超过 4 MiB 硬上限的 MP4 即使调用方传入更大 remaining 也必须拒收
        let big_mp4 = dir.join("big.mp4");
        let mut big = vec![0u8; MAX_INLINE_VIDEO_BYTES + 1];
        big[..MINIMAL_MP4.len()].copy_from_slice(MINIMAL_MP4);
        std::fs::write(&big_mp4, &big).unwrap();
        let big_vid = PromptVideo {
            url: big_mp4.to_string_lossy().to_string(),
            mime: "video/mp4".into(),
        };
        assert!(read_inline_video(&big_vid, MAX_INLINE_VIDEO_BYTES * 2).is_none());

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn strip_file_uri_and_media_loaders_reject_unc_authority_device_and_ads_paths() {
        for unsafe_uri in [
            r"\\attacker\share\x.png",
            "//attacker/share/x.png",
            r"\/attacker\share\x.png",
            r"/\attacker/share/x.png",
            r"\\.\pipe\x.png",
            r"\\?\UNC\attacker\share\x.png",
            "file://attacker/share/x.png",
            "FILE://attacker/share/x.png",
            "file:////attacker/share/x.png",
            "file:///%5cattacker/share/x.png",
            r"D:\tmp\x.png:Zone.Identifier",
        ] {
            assert!(
                strip_file_uri(unsafe_uri).is_empty(),
                "strip_file_uri must reject {unsafe_uri}"
            );
            assert!(
                parse_safe_local_media_path(unsafe_uri).is_none(),
                "parse_safe_local_media_path must reject {unsafe_uri}"
            );
            let img = PromptImage {
                url: unsafe_uri.to_string(),
                mime_type: Some("image/png".into()),
                base64_data: None,
            };
            assert!(
                encode_image_inline(&img).is_none(),
                "encode_image_inline must reject {unsafe_uri}"
            );
            let vid = PromptVideo {
                url: unsafe_uri.to_string(),
                mime: "video/mp4".into(),
            };
            assert!(
                read_inline_video(&vid, MAX_INLINE_VIDEO_BYTES).is_none(),
                "read_inline_video must reject {unsafe_uri}"
            );
        }

        // 正例：标准本地 file:/// 与 canonicalize 产出的本地盘符路径仍正常放行
        assert_eq!(strip_file_uri("file:///D:/My%20File/a.png"), "D:/My File/a.png");
        assert_eq!(strip_file_uri("file:///tmp/a.png"), "/tmp/a.png");
    }

    #[test]
    fn is_default_chat_path_recognizes_interactions_and_rejects_non_chat_paths() {
        for chat_path in [
            "",
            "/chat/completions",
            "/v1/chat/completions",
            "/responses",
            "/v1/responses",
            "/messages",
            "/models",
            "/interactions",
            "/v1/interactions",
            "/v1beta/interactions",
            "/api/v1/interactions",
        ] {
            assert!(
                is_default_chat_path(chat_path),
                "expected default chat path: {chat_path}"
            );
        }
        for custom_path in [
            "/embeddings",
            "/v1/audio/speech",
            "/custom/proxy",
            "/interactions/custom",
        ] {
            assert!(
                !is_default_chat_path(custom_path),
                "must preserve non-chat custom path: {custom_path}"
            );
        }
    }

    #[test]
    fn encode_image_file_with_enforces_security_fence_against_adversarial_paths_and_bad_encoder() {
        use std::sync::atomic::{AtomicUsize, Ordering};

        const PNG_HDR: &[u8] = &[
            0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, 0x49, 0x48,
            0x44, 0x52,
        ];
        const GOOD_JPEG: &[u8] = &[0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, b'O', b'K'];

        let dir = std::env::temp_dir().join(format!("mio-util-enc-{}", uuid::Uuid::new_v4()));
        let sub = dir.join("sub");
        std::fs::create_dir_all(&sub).unwrap();
        let valid_png = dir.join("valid.png");
        let fake_png = dir.join("evil.png");
        std::fs::write(&valid_png, PNG_HDR).unwrap();
        std::fs::write(&fake_png, b"<html><script>alert(1)</script></html>").unwrap();

        // 1. 敌对路径（含 ..）与非图片魔数文件必须在调用编码器之前就拦截（编码器调用次数必须为 0）
        let calls = Arc::new(AtomicUsize::new(0));
        let calls_ref = Arc::clone(&calls);
        let good_enc: HostImageEncoderFn = Arc::new(move |_p, _e, _px, _q| {
            calls_ref.fetch_add(1, Ordering::SeqCst);
            Some(("image/jpeg".to_string(), GOOD_JPEG.to_vec()))
        });

        let trav = sub.join("..").join("valid.png");
        let oversized_png = dir.join("oversized.png");
        let mut huge = vec![0u8; MAX_INLINE_IMAGE_BYTES + 1];
        huge[..PNG_HDR.len()].copy_from_slice(PNG_HDR);
        std::fs::write(&oversized_png, &huge).unwrap();

        assert!(encode_image_file_with(&trav, None, Some(&good_enc)).is_none());
        assert!(encode_image_file_with(&fake_png, Some("image/png"), Some(&good_enc)).is_none());
        assert!(encode_image_file_with(&oversized_png, Some("image/png"), Some(&good_enc)).is_none());
        assert_eq!(
            calls.load(Ordering::SeqCst),
            0,
            "host image encoder must NEVER be called for traversal, non-image, or oversized (>20 MiB) files"
        );

        // 2. 合法 PNG 传入正常编码器必须返回编码器生成的 JPEG
        let (mime, b64) = encode_image_file_with(&valid_png, None, Some(&good_enc))
            .expect("valid png with host encoder");
        assert_eq!(mime, "image/jpeg");
        assert_eq!(
            base64::engine::general_purpose::STANDARD
                .decode(b64)
                .unwrap(),
            GOOD_JPEG
        );
        assert_eq!(calls.load(Ordering::SeqCst), 1);

        // 3. 异常编码器返回非图片 HTML 字节或超 20 MiB 载荷时必须被拦截并安全回落原 PNG
        let bad_bytes_enc: HostImageEncoderFn =
            Arc::new(|_p, _e, _px, _q| Some(("image/jpeg".to_string(), b"<script>xss</script>".to_vec())));
        let (fb_mime, fb_b64) = encode_image_file_with(&valid_png, None, Some(&bad_bytes_enc))
            .expect("fallback to bounded original png");
        assert_eq!(fb_mime, "image/png");
        assert_eq!(
            base64::engine::general_purpose::STANDARD
                .decode(fb_b64)
                .unwrap(),
            PNG_HDR
        );

        let oversized_enc: HostImageEncoderFn = Arc::new(|_p, _e, _px, _q| {
            let mut big = vec![0u8; MAX_INLINE_IMAGE_BYTES + 16];
            big[0] = 0xFF;
            big[1] = 0xD8;
            big[2] = 0xFF;
            Some(("image/jpeg".to_string(), big))
        });
        let (ov_mime, ov_b64) = encode_image_file_with(&valid_png, None, Some(&oversized_enc))
            .expect("oversized encoder output must fall back to original png");
        assert_eq!(ov_mime, "image/png");
        assert_eq!(
            base64::engine::general_purpose::STANDARD
                .decode(ov_b64)
                .unwrap(),
            PNG_HDR
        );

        let _ = std::fs::remove_dir_all(&dir);
    }
}
