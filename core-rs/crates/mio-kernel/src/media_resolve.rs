//! 内核到 LLM 线协议边界的内部媒体引用统一解析器：
//! 将 `media_<hash>.<ext>`、`mio-image://v1/<ref>` 与 `/api/v1/media/content?ref=...`
//! 经权威 `MediaStore`（含 `R2MediaStore` 云端回源）解析并内联为 `PromptImage { mime_type, base64_data }`，
//! 供 OpenAI Chat / OpenAI Responses / Claude / Gemini 四协议一致发包；
//! 对路径穿越与缺失引用严格失败关闭并发出结构化 `tracing::warn!`。

use crate::media::MediaStore;
use crate::r2_media::R2MediaStore;
use mio_llm::{PromptImage, PromptMessage};
use mio_model::Modality;
use std::collections::{BTreeSet, HashMap};

const UNAVAILABLE_IMAGE_PLACEHOLDER: &str = "[图片附件不可用或已删除]";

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
}

impl MediaResolver {
    pub fn new(media: MediaStore, r2_media: R2MediaStore) -> Self {
        Self { media, r2_media }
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
        if !messages.iter().any(|m| !m.images.is_empty()) {
            return messages.to_vec();
        }
        let mut cache: HashMap<String, Option<(String, String)>> = HashMap::new();
        let mut out = Vec::with_capacity(messages.len());

        for msg in messages {
            if msg.images.is_empty() {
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
                        resolved_images.push(img.clone());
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
            let encoded = tokio::task::spawn_blocking(move || {
                mio_llm::util::encode_image_file(&path_for_read, Some(&mime_hint))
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
                let encoded = tokio::task::spawn_blocking(move || {
                    if let Ok(restored_path) = media.restore_local_bytes(&key_owned, &bytes) {
                        if let Some(enc) =
                            mio_llm::util::encode_image_file(&restored_path, Some(&mime_hint))
                        {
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
}
