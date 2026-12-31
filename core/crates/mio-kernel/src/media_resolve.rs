//! 内核到 LLM 线协议边界的内部媒体引用统一解析器：
//! 将 `media_<hash>.<ext>`、`mio-image://v1/<ref>` 与 `/api/v1/media/content?ref=...`
//! 经权威 `MediaStore`（含 `R2MediaStore` 云端回源）解析并内联为 `PromptImage { mime_type, base64_data }`，
//! 供 OpenAI Chat / OpenAI Responses / Claude / Gemini 四协议一致发包；
//! 对路径穿越与缺失引用严格失败关闭并发出结构化 `tracing::warn!`。

use crate::media::MediaStore;
use crate::r2_media::R2MediaStore;
use mio_db::MioDb;
use mio_llm::{PromptImage, PromptMessage};
use mio_model::Modality;
use std::collections::{BTreeSet, HashMap};
use std::path::{Path, PathBuf};
use std::sync::Arc;

const UNAVAILABLE_IMAGE_PLACEHOLDER: &str = "[图片附件不可用或已删除]";
/// 本地图片读取硬上限（20 MiB，防超大文件或设备节点耗尽内存）。
pub const MAX_LOCAL_IMAGE_BYTES: u64 = 20 * 1024 * 1024;

/// 内部媒体引用识别结果：区分「非内部引用（交由下游透传）」「合法内部键」与「非法/越权内部引用（必须拦截）」。
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum InternalMediaRef {
    NotInternal,
    Valid(String),
    Invalid,
}

/// 解析图片 URL 是否属于 Mio 内部媒体引用，并提取通过安全校验的规范媒体键。
pub fn parse_internal_media_ref(raw: &str) -> InternalMediaRef {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return InternalMediaRef::NotInternal;
    }

    if let Some(rest) = trimmed.strip_prefix("mio-image://v1/") {
        return classify_media_key(rest);
    }

    if trimmed.starts_with("mio-media://v1/") {
        // Rust 本地 MediaStore 仅索引规范单段媒体键；未映射的云端前缀须按内部引用受控处理，严禁透传读盘
        return InternalMediaRef::Invalid;
    }

    if let Some(query) = strip_media_content_query(trimmed) {
        let Some(encoded_ref) = extract_query_param(query, "ref") else {
            return InternalMediaRef::Invalid;
        };
        let Some(decoded_ref) = percent_decode_strict(encoded_ref) else {
            return InternalMediaRef::Invalid;
        };
        let inner = decoded_ref.trim();
        let key = inner.strip_prefix("mio-image://v1/").unwrap_or(inner);
        return classify_media_key(key);
    }

    if trimmed.starts_with("media_") {
        return classify_media_key(trimmed);
    }

    InternalMediaRef::NotInternal
}

/// 便捷提取通过安全校验的规范媒体键（供 Google Lens 等同源读取方复用）。
pub fn extract_safe_media_key(raw: &str) -> Option<String> {
    match parse_internal_media_ref(raw) {
        InternalMediaRef::Valid(key) => Some(key),
        InternalMediaRef::NotInternal | InternalMediaRef::Invalid => None,
    }
}

fn classify_media_key(candidate: &str) -> InternalMediaRef {
    let key = candidate.trim();
    if is_safe_media_key(key) {
        InternalMediaRef::Valid(key.to_string())
    } else {
        InternalMediaRef::Invalid
    }
}

fn is_safe_media_key(key: &str) -> bool {
    !key.is_empty()
        && key != "."
        && !key.contains('/')
        && !key.contains('\\')
        && !key.contains("..")
        && !key.contains('\0')
        && !key.contains(':')
        && !key.contains('%')
        && !key.chars().any(char::is_control)
}

fn strip_media_content_query(trimmed: &str) -> Option<&str> {
    let no_frag = trimmed.split('#').next().unwrap_or(trimmed);
    let (path, query) = match no_frag.split_once('?') {
        Some((p, q)) => (p, q),
        None => (no_frag, ""),
    };
    if path == "/api/v1/media/content" || path == "/media/content" {
        Some(query)
    } else {
        None
    }
}

fn extract_query_param<'a>(query: &'a str, name: &str) -> Option<&'a str> {
    for pair in query.split('&') {
        if pair.is_empty() {
            continue;
        }
        let (k, v) = pair.split_once('=').unwrap_or((pair, ""));
        if k == name {
            return Some(v);
        }
    }
    None
}

fn percent_decode_strict(raw: &str) -> Option<String> {
    let bytes = raw.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0usize;
    while i < bytes.len() {
        if bytes[i] == b'%' {
            if i + 2 >= bytes.len() {
                return None;
            }
            let hi = hex_nibble(bytes[i + 1])?;
            let lo = hex_nibble(bytes[i + 2])?;
            out.push((hi << 4) | lo);
            i += 3;
        } else {
            out.push(bytes[i]);
            i += 1;
        }
    }
    String::from_utf8(out).ok()
}

fn hex_nibble(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

fn log_preview(raw: &str) -> String {
    let trimmed = raw.trim();
    let mut out: String = trimmed.chars().take(120).collect();
    if trimmed.chars().count() > 120 {
        out.push_str("...");
    }
    out
}

/// 内核侧媒体引用解析句柄（廉价 `Arc` 克隆，支持本地 `MediaStore` + `R2MediaStore` 回源）。
#[derive(Clone)]
pub struct MediaResolver {
    media: MediaStore,
    r2_media: R2MediaStore,
    allowed_roots: Vec<PathBuf>,
    host_image_encoder: Option<mio_llm::util::HostImageEncoderFn>,
}

impl MediaResolver {
    pub fn new(media: MediaStore, r2_media: R2MediaStore) -> Self {
        let mut allowed_roots = vec![media.root().to_path_buf()];
        if media.root().file_name().and_then(|s| s.to_str()) == Some("media") {
            if let Some(parent) = media.root().parent() {
                allowed_roots.push(parent.join("attachments"));
            }
        }
        Self {
            media,
            r2_media,
            allowed_roots,
            host_image_encoder: None,
        }
    }

    pub fn with_allowed_roots(mut self, roots: Vec<PathBuf>) -> Self {
        self.allowed_roots = roots;
        self
    }

    pub fn with_host_image_encoder(
        mut self,
        encoder: Option<mio_llm::util::HostImageEncoderFn>,
    ) -> Self {
        self.host_image_encoder = encoder;
        self
    }

    pub fn host_image_encoder(&self) -> Option<mio_llm::util::HostImageEncoderFn> {
        self.host_image_encoder.clone()
    }

    pub fn allowed_roots(&self) -> &[PathBuf] {
        &self.allowed_roots
    }

    /// 发往 LLM 前的唯一多模态图片预备流水线（主推理流与步内 KV 复用压缩共用）：
    /// 1. 模型未开启 `Modality::Image` 时剥离图片并替换为文本占位；
    /// 2. 按滞回高低水位批量逐出超量历史旧图（保护 KV-Cache 前缀）；
    /// 3. 将保留下来的内部媒体引用经 `MediaStore` / `R2MediaStore` 解析为内联 Base64。
    pub async fn prepare_outgoing_messages(
        &self,
        messages: &[PromptMessage],
        input_modalities: &BTreeSet<Modality>,
    ) -> Vec<PromptMessage> {
        let modality_filtered = filter_images_for_modalities(messages, input_modalities);
        let evicted = mio_llm::evict_historical_images_hysteresis(
            &modality_filtered,
            mio_llm::HISTORICAL_IMAGE_HIGH_WATER,
            mio_llm::HISTORICAL_IMAGE_LOW_WATER,
        );
        self.resolve_prompt_messages(&evicted).await
    }

    /// 批量解析待发往 LLM 的提示词消息中的全部内部媒体引用：
    /// - 已带非空 `base64_data` 或非内部引用（`http(s)://`/`data:`/`file:///`）原样透传；
    /// - 合法内部媒体引用经 `MediaStore` / `R2MediaStore` 解析并填充 `mime_type` + `base64_data`（同批去重缓存）；
    /// - 非法/越权或缺失的内部引用一律记录 `tracing::warn!` 并从 `images` 移除，严禁穿透到磁盘读取；
    /// - 若某消息原本仅有图片且全部不可用，回落中文占位文本避免发给模型空 `content: []`。
    pub async fn resolve_prompt_messages(&self, messages: &[PromptMessage]) -> Vec<PromptMessage> {
        if !messages
            .iter()
            .any(|m| !m.images.is_empty() || !m.videos.is_empty())
        {
            return messages.to_vec();
        }
        let mut cache: HashMap<String, Option<(String, String)>> = HashMap::new();
        let mut out = Vec::with_capacity(messages.len());

        for msg in messages {
            if msg.images.is_empty() && msg.videos.is_empty() {
                out.push(msg.clone());
                continue;
            }
            let mut next = msg.clone();
            let had_images = !next.images.is_empty();
            let mut resolved_images = Vec::with_capacity(next.images.len());

            for img in &msg.images {
                if img
                    .base64_data
                    .as_deref()
                    .is_some_and(|b| !b.trim().is_empty())
                {
                    resolved_images.push(img.clone());
                    continue;
                }
                match parse_internal_media_ref(&img.url) {
                    InternalMediaRef::NotInternal => {
                        if is_passthrough_non_local_image_url(&img.url) {
                            resolved_images.push(img.clone());
                        } else if let Some(safe_path) =
                            validate_authorized_local_media_path(&img.url, &self.allowed_roots)
                        {
                            let mime_hint = img.mime_type.clone();
                            let host_encoder = self.host_image_encoder.clone();
                            let encoded = tokio::task::spawn_blocking(move || {
                                mio_llm::util::encode_image_file_with(
                                    &safe_path,
                                    mime_hint.as_deref(),
                                    host_encoder.as_ref(),
                                )
                            })
                            .await
                            .ok()
                            .flatten();
                            if let Some((mime, b64)) = encoded {
                                resolved_images.push(PromptImage {
                                    url: img.url.clone(),
                                    mime_type: Some(mime),
                                    base64_data: Some(b64),
                                });
                            } else {
                                tracing::warn!(
                                    raw_url = %log_preview(&img.url),
                                    "编码受控本地图片附件失败，发往模型前已跳过"
                                );
                            }
                        } else {
                            tracing::warn!(
                                raw_url = %log_preview(&img.url),
                                "拒绝读取未授权本地路径、元数据文件或超限图片，发往模型前已跳过"
                            );
                        }
                    }
                    InternalMediaRef::Invalid => {
                        tracing::warn!(
                            raw_url = %log_preview(&img.url),
                            "拒绝非法内部媒体引用（路径穿越或格式无效），发往模型前已跳过"
                        );
                    }
                    InternalMediaRef::Valid(key) => {
                        let resolved = if let Some(cached) = cache.get(&key) {
                            cached.clone()
                        } else {
                            let val = self.resolve_key_encoded(&key).await;
                            cache.insert(key.clone(), val.clone());
                            val
                        };
                        if let Some((mime, b64)) = resolved {
                            resolved_images.push(PromptImage {
                                url: img.url.clone(),
                                mime_type: Some(mime),
                                base64_data: Some(b64),
                            });
                        }
                    }
                }
            }

            next.images = resolved_images;
            if !msg.videos.is_empty() {
                let mut resolved_videos = Vec::with_capacity(msg.videos.len());
                for video in &msg.videos {
                    if is_passthrough_non_local_image_url(&video.url) {
                        resolved_videos.push(video.clone());
                    } else if let Some(safe_path) = validate_authorized_local_media_path_with_cap(
                        &video.url,
                        &self.allowed_roots,
                        mio_llm::util::MAX_INLINE_VIDEO_BYTES as u64,
                    ) {
                        resolved_videos.push(mio_llm::PromptVideo {
                            url: safe_path.to_string_lossy().to_string(),
                            mime: video.mime.clone(),
                        });
                    } else {
                        tracing::warn!(
                            raw_url = %log_preview(&video.url),
                            "拒绝读取未授权本地视频路径、元数据文件或超限视频，发往模型前已跳过"
                        );
                    }
                }
                next.videos = resolved_videos;
            }
            if had_images
                && next.images.is_empty()
                && next.texts.is_empty()
                && next.videos.is_empty()
            {
                next.texts.push(UNAVAILABLE_IMAGE_PLACEHOLDER.to_string());
            }
            out.push(next);
        }

        out
    }

    async fn resolve_key_encoded(&self, key: &str) -> Option<(String, String)> {
        if let Some((meta, path)) = self.media.get(key) {
            let mime_hint = meta.mime.clone();
            let path_for_read = path.clone();
            let host_encoder = self.host_image_encoder.clone();
            let encoded = tokio::task::spawn_blocking(move || {
                mio_llm::util::encode_image_file_with(
                    &path_for_read,
                    Some(&mime_hint),
                    host_encoder.as_ref(),
                )
            })
            .await
            .ok()
            .flatten();
            if encoded.is_some() {
                return encoded;
            }
            tracing::warn!(
                media_ref = %key,
                path = %path.display(),
                "读取或编码本地媒体库图片失败，发往模型前已跳过"
            );
            return None;
        }

        // 本地缓存文件缺失时，若元数据带 R2 云端对象键则自动回源恢复并编码
        let Some(rec) = self.media.get_record(key) else {
            tracing::warn!(
                media_ref = %key,
                "媒体库中未找到引用的图片，发往模型前已跳过"
            );
            return None;
        };
        let Some(r2_key) = rec.r2_key.as_deref().filter(|s| !s.trim().is_empty()) else {
            tracing::warn!(
                media_ref = %key,
                "媒体库本地图片文件缺失且无 R2 云端备份，发往模型前已跳过"
            );
            return None;
        };
        match self.r2_media.get_object(r2_key).await {
            Ok(bytes) => {
                let media = self.media.clone();
                let key_owned = key.to_string();
                let mime_hint = rec.mime.clone();
                let host_encoder = self.host_image_encoder.clone();
                let encoded = tokio::task::spawn_blocking(move || {
                    if let Ok(restored_path) = media.restore_local_bytes(&key_owned, &bytes) {
                        if let Some(enc) = mio_llm::util::encode_image_file_with(
                            &restored_path,
                            Some(&mime_hint),
                            host_encoder.as_ref(),
                        ) {
                            return Some(enc);
                        }
                    }
                    mio_llm::util::encode_image_bytes(&bytes, Some(&mime_hint), None)
                })
                .await
                .ok()
                .flatten();
                if encoded.is_none() {
                    tracing::warn!(
                        media_ref = %key,
                        r2_key = %r2_key,
                        "R2 回源图片字节为空或编码失败，发往模型前已跳过"
                    );
                }
                encoded
            }
            Err(err) => {
                tracing::warn!(
                    media_ref = %key,
                    r2_key = %r2_key,
                    error = %err,
                    "从 R2 回源读取图片失败，发往模型前已跳过"
                );
                None
            }
        }
    }
}

/// 仅放行显式远端 URL (`http://` / `https://`) 与内联 `data:` URI；
/// 任何裸本地路径或 `file://` URI 都不得绕过内核根目录围栏直通 `mio-llm` 读盘。
fn is_passthrough_non_local_image_url(raw: &str) -> bool {
    let lower = raw.trim().to_ascii_lowercase();
    lower.starts_with("http://") || lower.starts_with("https://") || lower.starts_with("data:")
}

/// 校验本地图片路径是否严格落在受控媒体/附件根目录内（`fs::canonicalize` 包含校验 + 拒绝元数据 JSON/密钥 + 20 MiB 上限）。
pub(crate) fn validate_authorized_local_media_path(
    raw: &str,
    allowed_roots: &[PathBuf],
) -> Option<PathBuf> {
    validate_authorized_local_media_path_with_cap(raw, allowed_roots, MAX_LOCAL_IMAGE_BYTES)
}

fn validate_authorized_local_media_path_with_cap(
    raw: &str,
    allowed_roots: &[PathBuf],
    max_bytes: u64,
) -> Option<PathBuf> {
    let candidate = crate::parse_safe_local_file_path(raw)?;
    if !candidate.is_absolute() {
        return None;
    }
    let canonical = std::fs::canonicalize(&candidate).ok()?;
    let meta = std::fs::metadata(&canonical).ok()?;
    if !meta.is_file() || meta.len() == 0 || meta.len() > max_bytes {
        return None;
    }
    if is_denied_local_media_file(&canonical) {
        return None;
    }
    let in_allowed = allowed_roots.iter().any(|root| {
        std::fs::canonicalize(root)
            .map(|cr| canonical.starts_with(&cr) && canonical != cr)
            .unwrap_or(false)
    });
    in_allowed.then_some(canonical)
}

/// 单源内部敏感文件黑名单（复用 `mio_llm::util::is_denied_internal_file`，消除跨 crate 漂移）。
pub use mio_llm::util::is_denied_internal_file;

fn is_denied_local_media_file(path: &Path) -> bool {
    if is_denied_internal_file(path) {
        return true;
    }
    let Some(raw_name) = path.file_name().and_then(|s| s.to_str()) else {
        return true;
    };
    raw_name
        .trim()
        .trim_end_matches(['.', ' '])
        .to_ascii_lowercase()
        .ends_with(".json")
}

/// 构造受根目录围栏保护的 Google Lens 本地图片解析器（禁止任意宿主机绝对路径读盘）。
pub(crate) fn build_lens_image_resolver(
    db: MioDb,
    media: MediaStore,
    allowed_roots: Vec<PathBuf>,
) -> mio_tools::LensImageResolver {
    Arc::new(move |session_id, src| {
        let read_bounded_image = |p: &Path| -> Option<Vec<u8>> {
            use std::io::Read;
            let file = std::fs::File::open(p).ok()?;
            let mut bytes = Vec::new();
            file.take(MAX_LOCAL_IMAGE_BYTES + 1)
                .read_to_end(&mut bytes)
                .ok()?;
            if bytes.is_empty() || bytes.len() as u64 > MAX_LOCAL_IMAGE_BYTES {
                return None;
            }
            Some(bytes)
        };
        let resolve_media = |raw: &str| -> Option<Vec<u8>> {
            let key = extract_safe_media_key(raw);
            let lookup = key.as_deref().unwrap_or(raw);
            let (_, path) = media.get(lookup)?;
            let bytes = read_bounded_image(&path)?;
            if mio_llm::multimodal::sniff_valid_image_mime(&bytes).is_none() {
                tracing::warn!(
                    path = %path.display(),
                    "Google Lens 拒绝读取非有效图片魔数的媒体文件"
                );
                return None;
            }
            Some(bytes)
        };
        let resolve_authorized_local = |raw: &str| -> Option<Vec<u8>> {
            let safe_path = validate_authorized_local_media_path(raw, &allowed_roots)?;
            let bytes = read_bounded_image(&safe_path)?;
            if mio_llm::multimodal::sniff_valid_image_mime(&bytes).is_none() {
                tracing::warn!(
                    path = %safe_path.display(),
                    "Google Lens 拒绝读取非有效图片魔数的本地文件"
                );
                return None;
            }
            Some(bytes)
        };
        if let Some(bytes) = resolve_media(src).or_else(|| resolve_authorized_local(src)) {
            return Some(bytes);
        }
        if src.eq_ignore_ascii_case("latest") {
            if let Ok(tl) = db.get_timeline(session_id) {
                for msg in tl.messages.iter().rev() {
                    for part in msg.parts.iter().rev() {
                        if let mio_model::ChatMessagePart::Image { url, .. } = part {
                            if let Some(bytes) =
                                resolve_media(url).or_else(|| resolve_authorized_local(url))
                            {
                                return Some(bytes);
                            }
                        }
                    }
                }
            }
        }
        None
    })
}

/// 当模型未开启 `IMAGE` 输入模态时，剥离原始图片载荷并替换为中文文本占位，防止纯文本模型 400 报错。
pub(crate) fn filter_images_for_modalities(
    messages: &[PromptMessage],
    input_modalities: &BTreeSet<Modality>,
) -> Vec<PromptMessage> {
    if input_modalities.is_empty() || input_modalities.contains(&Modality::Image) {
        return messages.to_vec();
    }
    messages
        .iter()
        .map(|msg| {
            if msg.images.is_empty() {
                msg.clone()
            } else {
                let mut next = msg.clone();
                let count = next.images.len();
                next.images.clear();
                for _ in 0..count {
                    next.texts
                        .push("[图片附件: 当前模型未启用图片输入]".to_string());
                }
                next
            }
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_internal_media_ref_positive_and_security_negative_cases() {
        // 正例：三种合法内部媒体引用格式
        assert_eq!(
            parse_internal_media_ref("media_0123456789abcdef.png"),
            InternalMediaRef::Valid("media_0123456789abcdef.png".to_string())
        );
        assert_eq!(
            parse_internal_media_ref("mio-image://v1/media_0123456789abcdef.png"),
            InternalMediaRef::Valid("media_0123456789abcdef.png".to_string())
        );
        assert_eq!(
            parse_internal_media_ref("/api/v1/media/content?ref=media_0123456789abcdef.png&sig=open"),
            InternalMediaRef::Valid("media_0123456789abcdef.png".to_string())
        );
        assert_eq!(
            parse_internal_media_ref(
                "/media/content?sig=123.abc&ref=mio-image%3A%2F%2Fv1%2Fmedia_0123456789abcdef.png"
            ),
            InternalMediaRef::Valid("media_0123456789abcdef.png".to_string())
        );

        // 正例：外部/内联/file URL 标记为 NotInternal 原样放行
        for passthrough in [
            "https://example.com/a.png",
            "http://127.0.0.1:8080/a.png",
            "data:image/png;base64,iVBORw0KGgo=",
            "file:///D:/tmp/a.png",
        ] {
            assert_eq!(
                parse_internal_media_ref(passthrough),
                InternalMediaRef::NotInternal,
                "expected NotInternal for {passthrough}"
            );
        }

        // 反例：路径穿越、编码绕过、盘符、空 ref、控制字符必须一律判 Invalid
        for attack in [
            "media_../../etc/passwd",
            "media_..\\..\\Windows\\win.ini",
            "media_%2e%2e%2fsecret.txt",
            "media_C:secret.txt",
            "mio-image://v1/",
            "mio-image://v1/..",
            "mio-image://v1/../../secret.txt",
            "mio-image://v1/%2e%2e/secret.txt",
            "mio-media://v1/bucket/hash",
            "/api/v1/media/content",
            "/api/v1/media/content?sig=open",
            "/api/v1/media/content?ref=",
            "/api/v1/media/content?ref=../../secret.txt",
            "/api/v1/media/content?ref=..%2F..%2Fsecret.txt",
            "/api/v1/media/content?ref=%252e%252e%252fsecret.txt",
            "/api/v1/media/content?ref=/etc/passwd",
            "/api/v1/media/content?ref=C%3A%5CWindows%5Cwin.ini",
            "/api/v1/media/content?ref=%ZZ",
        ] {
            assert_eq!(
                parse_internal_media_ref(attack),
                InternalMediaRef::Invalid,
                "expected Invalid for attack payload: {attack}"
            );
        }
    }

    #[tokio::test]
    async fn media_resolver_and_lens_resolver_block_outside_roots_metadata_json_and_oversized() {
        let root = std::env::temp_dir().join(format!("mio-mres-sec-{}", uuid::Uuid::new_v4()));
        let data_dir = root.join("data");
        let media_dir = data_dir.join("media");
        let attach_dir = data_dir.join("attachments");
        let outside_dir = root.join("outside_secret");
        std::fs::create_dir_all(&media_dir).unwrap();
        std::fs::create_dir_all(&attach_dir).unwrap();
        std::fs::create_dir_all(&outside_dir).unwrap();

        const PNG_HDR: &[u8] = &[
            0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, b'I', b'H',
            b'D', b'R', 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
        ];
        let outside_secret = outside_dir.join("secret.png");
        std::fs::write(&outside_secret, PNG_HDR).unwrap();
        let meta_json = media_dir.join("r2_settings.json");
        std::fs::write(&meta_json, br#"{"secretEnc":"enc:v1:abc"}"#).unwrap();
        let index_json = media_dir.join("index.json");
        std::fs::write(&index_json, br#"{}"#).unwrap();
        let ok_attach = attach_dir.join("pic.png");
        std::fs::write(&ok_attach, PNG_HDR).unwrap();

        let db = MioDb::open_in_memory().unwrap();
        let media = MediaStore::open(&media_dir);
        let r2 = R2MediaStore::open(media.root(), db.cipher().clone());
        let allowed_roots = vec![media_dir.clone(), attach_dir.clone()];
        let resolver = MediaResolver::new(media.clone(), r2).with_allowed_roots(allowed_roots.clone());

        // 1. 反例：越权宿主机路径、媒体根目录下的元数据 JSON、超过字节上限的文件一律拒读
        let outside_uri = format!("file:///{}", outside_secret.to_string_lossy().replace('\\', "/"));
        let meta_uri = format!("file:///{}", meta_json.to_string_lossy().replace('\\', "/"));
        let ok_uri = format!("file:///{}", ok_attach.to_string_lossy().replace('\\', "/"));

        assert!(validate_authorized_local_media_path(&outside_uri, &allowed_roots).is_none());
        assert!(validate_authorized_local_media_path(&meta_uri, &allowed_roots).is_none());
        assert!(
            validate_authorized_local_media_path(&index_json.to_string_lossy(), &allowed_roots)
                .is_none()
        );
        assert!(
            validate_authorized_local_media_path_with_cap(&ok_uri, &allowed_roots, 8).is_none(),
            "file exceeding byte cap must be rejected"
        );
        assert!(validate_authorized_local_media_path(&ok_uri, &allowed_roots).is_some());

        // 2. MediaResolver 必须剥离越权 file:// 与元数据 JSON，仅放行/内联受控目录内合法图片与 https://
        let msg = PromptMessage {
            role: "user".into(),
            images: vec![
                PromptImage { url: outside_uri.clone(), mime_type: None, base64_data: None },
                PromptImage { url: meta_uri.clone(), mime_type: None, base64_data: None },
                PromptImage { url: ok_uri.clone(), mime_type: Some("image/png".into()), base64_data: None },
                PromptImage { url: "https://example.com/ok.png".into(), mime_type: None, base64_data: None },
            ],
            ..PromptMessage::default()
        };
        let resolved = resolver.resolve_prompt_messages(&[msg]).await;
        assert_eq!(resolved[0].images.len(), 2);
        assert!(resolved[0].images[0].base64_data.as_deref().is_some_and(|s| !s.is_empty()));
        assert_eq!(resolved[0].images[1].url, "https://example.com/ok.png");

        // 3. lens_resolver 对时间线中指向越权路径或 r2_settings.json 的 Image part 绝不读盘，仅读受控目录内合法图片
        db.upsert_session(&mio_model::ChatSession {
            id: "s-lens".into(),
            title: "t".into(),
            assistant_id: String::new(),
            model_id: None,
            created_at: 1,
            updated_at: 1,
            pinned: false,
            parent_session_id: None,
            origin_message_id: None,
            config: None,
            session_type: mio_model::SessionType::Main,
            depth: 0,
            dispatched_by_automation: false,
        })
        .unwrap();
        db.append_user(
            "s-lens",
            "m-evil",
            &[
                mio_model::ChatMessagePart::Image { url: outside_uri.clone() },
                mio_model::ChatMessagePart::Image { url: meta_uri.clone() },
            ],
            "user",
        )
        .unwrap();

        let lens = build_lens_image_resolver(db.clone(), media, allowed_roots.clone());
        assert!(
            lens("s-lens", "latest").is_none(),
            "lens_resolver must refuse reading outside host path or metadata JSON"
        );
        assert!(lens("s-lens", &outside_uri).is_none());

        db.append_user(
            "s-lens",
            "m-ok",
            &[mio_model::ChatMessagePart::Image { url: ok_uri }],
            "user",
        )
        .unwrap();
        assert_eq!(lens("s-lens", "latest").as_deref(), Some(PNG_HDR));

        // 4. 反例：attachments 目录内非图片文本文件（.txt/.env/.pdf）必须被魔数校验拒读
        let secret_txt = attach_dir.join("secret.txt");
        std::fs::write(&secret_txt, b"TOP_SECRET_API_TOKEN=12345").unwrap();
        let secret_txt_uri = format!("file:///{}", secret_txt.to_string_lossy().replace('\\', "/"));
        assert!(
            lens("s-lens", &secret_txt_uri).is_none(),
            "lens_resolver must reject non-image secret.txt inside attachments/"
        );

        // 5. 反例：仅有 videos（images 为空）时不得提前返回，越权视频必须剥离，受控视频规范化保留
        const MP4_HDR: &[u8] = b"\x00\x00\x00\x18ftypmp42\x00\x00\x00\x00mp42isom";
        let outside_mp4 = outside_dir.join("stolen.mp4");
        let ok_mp4 = attach_dir.join("clip.mp4");
        std::fs::write(&outside_mp4, MP4_HDR).unwrap();
        std::fs::write(&ok_mp4, MP4_HDR).unwrap();
        let outside_mp4_uri = format!("file:///{}", outside_mp4.to_string_lossy().replace('\\', "/"));
        let ok_mp4_uri = format!("file:///{}", ok_mp4.to_string_lossy().replace('\\', "/"));

        let vid_msg = PromptMessage {
            role: "user".into(),
            texts: vec!["watch".into()],
            images: Vec::new(),
            videos: vec![
                mio_llm::PromptVideo { url: outside_mp4_uri, mime: "video/mp4".into() },
                mio_llm::PromptVideo { url: ok_mp4_uri, mime: "video/mp4".into() },
            ],
            ..PromptMessage::default()
        };
        let resolved_v = resolver.resolve_prompt_messages(&[vid_msg]).await;
        assert_eq!(
            resolved_v[0].videos.len(),
            1,
            "outside_roots PromptVideo must be stripped even when images is empty"
        );
        let expected_canon = std::fs::canonicalize(&ok_mp4).unwrap();
        assert_eq!(resolved_v[0].videos[0].url, expected_canon.to_string_lossy());

        // 6. 反例：UNC / file:// authority / NTFS ADS 与全量内部敏感后缀（.pem/.p12/.jks/.keystore/.tmp/.env/.env.* 及内部 JSON）一律拦截
        for unc_or_ads in [
            r"\\attacker\share\pic.png",
            "//attacker/share/pic.png",
            r"\/attacker\share\pic.png",
            r"/\attacker/share/pic.png",
            "file://attacker/share/pic.png",
            "file:////attacker/share/pic.png",
            &format!("{}:Zone.Identifier", ok_attach.to_string_lossy()),
        ] {
            assert!(
                validate_authorized_local_media_path(unc_or_ads, &allowed_roots).is_none(),
                "must reject UNC/ADS before canonicalize: {unc_or_ads}"
            );
        }
        for denied_name in [
            "cert.pem",
            "client.p12",
            "trust.jks",
            "release.keystore",
            "staging.tmp",
            ".env",
            ".env.local",
            "web_auth.json",
            "media-credentials.json",
            "state.json",
            "enabled.json",
            "ui_enabled.json",
            "server_settings.json",
        ] {
            let p = attach_dir.join(denied_name);
            std::fs::write(&p, PNG_HDR).unwrap();
            assert!(
                validate_authorized_local_media_path(&p.to_string_lossy(), &allowed_roots)
                    .is_none(),
                "denied internal file must be rejected even with PNG magic header: {denied_name}"
            );
        }

        // 7. 单源内部文件黑名单边界：普通工作区 JSON 由 files 路由放行，但本地媒体解析仍严拒全部 .json
        assert!(!is_denied_internal_file(Path::new("/ws/package.json")));
        assert!(is_denied_local_media_file(Path::new("/ws/package.json")));
        assert!(is_denied_internal_file(Path::new("/ws/web_auth.json")));
        assert!(is_denied_internal_file(Path::new("/ws/.env.production")));
        assert!(is_denied_internal_file(Path::new("/ws/data.sqlite3")));

        let _ = std::fs::remove_dir_all(&root);
    }

    #[tokio::test]
    async fn media_resolver_uses_per_instance_host_image_encoder_for_local_and_store_images() {
        use base64::Engine;
        use std::sync::atomic::{AtomicUsize, Ordering};

        const PNG_BYTES: &[u8] = &[
            0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, 0x49, 0x48,
            0x44, 0x52, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
        ];
        const ENCODED_JPEG: &[u8] = &[0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, b'J', b'F', b'I', b'F', 0xAA, 0xBB];
        let expected_b64 = base64::engine::general_purpose::STANDARD.encode(ENCODED_JPEG);

        let root = std::env::temp_dir().join(format!("mio-mr-enc-{}", uuid::Uuid::new_v4()));
        let media_dir = root.join("media");
        let attach_dir = root.join("attachments");
        std::fs::create_dir_all(&media_dir).unwrap();
        std::fs::create_dir_all(&attach_dir).unwrap();

        let local_png = attach_dir.join("photo.png");
        std::fs::write(&local_png, PNG_BYTES).unwrap();

        let db = MioDb::open_in_memory().unwrap();
        let media = MediaStore::open(media_dir.clone());
        let saved = media.upload("store.png", "image/png", PNG_BYTES).unwrap();
        let r2 = R2MediaStore::open(media.root(), db.cipher().clone());

        let calls = Arc::new(AtomicUsize::new(0));
        let calls_ref = Arc::clone(&calls);
        let encoder: mio_llm::util::HostImageEncoderFn =
            Arc::new(move |_path, max_edge, max_pixels, quality| {
                assert_eq!((max_edge, max_pixels, quality), (1568, 2_000_000, 85));
                calls_ref.fetch_add(1, Ordering::SeqCst);
                Some(("image/jpeg".to_string(), ENCODED_JPEG.to_vec()))
            });

        let resolver = MediaResolver::new(media, r2)
            .with_allowed_roots(vec![media_dir, attach_dir])
            .with_host_image_encoder(Some(encoder));

        let msg = PromptMessage {
            role: "user".into(),
            texts: vec!["inspect".into()],
            images: vec![
                PromptImage {
                    url: local_png.to_string_lossy().to_string(),
                    mime_type: Some("image/png".into()),
                    base64_data: None,
                },
                PromptImage {
                    url: saved.reference.clone(),
                    mime_type: Some("image/png".into()),
                    base64_data: None,
                },
            ],
            ..PromptMessage::default()
        };

        let resolved = resolver.resolve_prompt_messages(&[msg]).await;
        assert_eq!(resolved[0].images.len(), 2);
        for img in &resolved[0].images {
            assert_eq!(img.mime_type.as_deref(), Some("image/jpeg"));
            assert_eq!(img.base64_data.as_deref(), Some(expected_b64.as_str()));
        }
        assert_eq!(calls.load(Ordering::SeqCst), 2);

        let _ = std::fs::remove_dir_all(&root);
    }
}
