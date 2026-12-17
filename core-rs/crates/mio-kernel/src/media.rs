use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use hmac::{Hmac, Mac};
use mio_model::{
    GalleryImageStorageDto, ImageCreationSource, MediaImageEntryDto, MediaImageInfoDto,
};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};
use subtle::ConstantTimeEq;

type HmacSha256 = Hmac<Sha256>;

/// 本地媒体元数据记录（磁盘持久化；对外按 JVM `MediaImageEntryDto` 投影 `{reference, time, width, height}`）。
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MediaRecord {
    pub reference: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub mime: String,
    #[serde(default)]
    pub size_bytes: u64,
    #[serde(default)]
    pub time: i64,
    #[serde(default)]
    pub width: Option<i32>,
    #[serde(default)]
    pub height: Option<i32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub creation: Option<ImageCreationSource>,
    #[serde(default)]
    pub has_cloud_object: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub r2_key: Option<String>,
}

/// 内容寻址本地媒体仓库（`<data_dir>/media/`）+ JVM 对齐 HMAC-SHA256 签名（`{exp}.{b64url(HMAC(secret, "{ref}|{exp}"))}`）。
#[derive(Clone)]
pub struct MediaStore {
    root: PathBuf,
    meta_file: PathBuf,
    entries: Arc<Mutex<HashMap<String, MediaRecord>>>,
}

impl MediaStore {
    pub fn open(root: impl Into<PathBuf>) -> Self {
        let root = root.into();
        let _ = fs::create_dir_all(&root);
        let meta_file = root.join("index.json");
        let entries: HashMap<String, MediaRecord> = fs::read_to_string(&meta_file)
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default();
        Self {
            root,
            meta_file,
            entries: Arc::new(Mutex::new(entries)),
        }
    }

    pub fn upload(&self, name: &str, mime: &str, bytes: &[u8]) -> Result<MediaRecord, String> {
        self.store_inner(name, mime, bytes, None, false, None)
    }

    pub fn publish_creation(
        &self,
        mime: &str,
        bytes: &[u8],
        source: ImageCreationSource,
        has_cloud_object: bool,
    ) -> Result<MediaRecord, String> {
        let fname = format!("creation.{}", extension_for("", mime));
        self.store_inner(
            &fname,
            mime,
            bytes,
            Some(source),
            has_cloud_object,
            None,
        )
    }

    pub fn publish_creation_with_r2_key(
        &self,
        mime: &str,
        bytes: &[u8],
        source: ImageCreationSource,
        r2_key: Option<String>,
    ) -> Result<MediaRecord, String> {
        let has_cloud = r2_key.is_some();
        let fname = format!("creation.{}", extension_for("", mime));
        self.store_inner(
            &fname,
            mime,
            bytes,
            Some(source),
            has_cloud,
            r2_key,
        )
    }

    fn store_inner(
        &self,
        name: &str,
        mime: &str,
        bytes: &[u8],
        creation: Option<ImageCreationSource>,
        has_cloud_object: bool,
        r2_key: Option<String>,
    ) -> Result<MediaRecord, String> {
        let hash = sha256_hex(bytes);
        let ext = extension_for(name, mime);
        let reference = format!("media_{}.{}", &hash[..16], ext);
        let target = self.root.join(&reference);
        fs::create_dir_all(&self.root).map_err(|e| e.to_string())?;
        fs::write(&target, bytes).map_err(|e| e.to_string())?;

        let (width, height) = probe_image_dimensions(bytes);
        let mut guard = self.entries.lock().expect("media lock poisoned");
        let existing = guard.get(&reference).cloned();
        let merged_creation = creation.or_else(|| existing.as_ref().and_then(|e| e.creation.clone()));
        let merged_r2_key = r2_key.or_else(|| existing.as_ref().and_then(|e| e.r2_key.clone()));
        let merged_cloud = has_cloud_object
            || existing.as_ref().is_some_and(|e| e.has_cloud_object)
            || merged_r2_key.is_some();
        let record = MediaRecord {
            reference: reference.clone(),
            name: if name.trim().is_empty() {
                reference.clone()
            } else {
                name.trim().to_string()
            },
            mime: if mime.trim().is_empty() {
                "application/octet-stream".to_string()
            } else {
                mime.trim().to_string()
            },
            size_bytes: bytes.len() as u64,
            time: now_epoch_ms(),
            width,
            height,
            creation: merged_creation,
            has_cloud_object: merged_cloud,
            r2_key: merged_r2_key,
        };

        guard.insert(reference, record.clone());
        let _ = persist_index(&self.meta_file, &guard);
        Ok(record)
    }

    pub fn list(&self) -> Vec<MediaImageEntryDto> {
        let mut records: Vec<MediaRecord> = self
            .entries
            .lock()
            .expect("media lock poisoned")
            .values()
            .cloned()
            .collect();
        records.sort_by_key(|a| std::cmp::Reverse(a.time));
        records
            .into_iter()
            .map(|r| {
                let (w, h) = if r.width.is_some() || r.height.is_some() || !r.mime.starts_with("image/") {
                    (r.width, r.height)
                } else {
                    fs::read(self.root.join(&r.reference))
                        .ok()
                        .map(|b| probe_image_dimensions(&b))
                        .unwrap_or((None, None))
                };
                MediaImageEntryDto {
                    reference: r.reference,
                    time: Some(r.time),
                    width: w,
                    height: h,
                    creation: r.creation,
                }
            })
            .collect()
    }

    pub fn get(&self, reference: &str) -> Option<(MediaRecord, PathBuf)> {
        let key = normalize_media_ref(reference)?;
        let guard = self.entries.lock().expect("media lock poisoned");
        let meta = guard.get(key)?.clone();
        let path = self.root.join(key);
        if path.is_file() {
            Some((meta, path))
        } else {
            None
        }
    }

    pub fn get_record(&self, reference: &str) -> Option<MediaRecord> {
        let key = normalize_media_ref(reference)?;
        self.entries
            .lock()
            .expect("media lock poisoned")
            .get(key)
            .cloned()
    }

    pub fn restore_local_bytes(&self, reference: &str, bytes: &[u8]) -> Result<PathBuf, String> {
        let key = normalize_media_ref(reference).ok_or_else(|| "非法媒体引用".to_string())?;
        let target = self.root.join(key);
        fs::create_dir_all(&self.root).map_err(|e| e.to_string())?;
        fs::write(&target, bytes).map_err(|e| e.to_string())?;
        Ok(target)
    }

    pub fn delete(&self, refs: &[String]) -> usize {
        self.delete_returning_r2_keys(refs).0
    }

    pub fn delete_returning_r2_keys(&self, refs: &[String]) -> (usize, Vec<String>) {
        let mut guard = self.entries.lock().expect("media lock poisoned");
        let mut count = 0;
        let mut r2_keys = Vec::new();
        for r in refs {
            let Some(key) = normalize_media_ref(r) else {
                continue;
            };
            if let Some(removed) = guard.remove(key) {
                let _ = fs::remove_file(self.root.join(key));
                if let Some(k) = removed.r2_key.filter(|s| !s.trim().is_empty()) {
                    r2_keys.push(k);
                }
                count += 1;
            }
        }
        if count > 0 {
            let _ = persist_index(&self.meta_file, &guard);
        }
        (count, r2_keys)
    }

    pub fn storage_summary(&self) -> GalleryImageStorageDto {
        let guard = self.entries.lock().expect("media lock poisoned");
        let mut count = 0i32;
        let mut local_bytes = 0i64;
        for entry in guard.values() {
            let path = self.root.join(&entry.reference);
            if let Ok(meta) = fs::metadata(&path) {
                count += 1;
                local_bytes += meta.len() as i64;
            }
        }
        GalleryImageStorageDto { count, local_bytes }
    }

    pub fn info(&self, reference: &str) -> Option<MediaImageInfoDto> {
        let key = normalize_media_ref(reference)?;
        let meta = self.get_record(key)?;
        let path = self.root.join(key);
        if let Ok(bytes) = fs::read(&path) {
            let sha = sha256_hex(&bytes);
            let (width, height) = if meta.width.is_some() || meta.height.is_some() {
                (meta.width, meta.height)
            } else {
                probe_image_dimensions(&bytes)
            };
            return Some(MediaImageInfoDto {
                title: meta.name.clone(),
                sha256: Some(sha),
                mime: Some(meta.mime),
                size_bytes: Some(bytes.len() as i64),
                width,
                height,
                time: Some(meta.time),
                description: meta.creation.as_ref().map(|c| c.prompt.clone()),
                has_cloud_object: meta.has_cloud_object,
                source_url: None,
                deleted: false,
                original_file_name: Some(meta.name),
            });
        }
        if meta.has_cloud_object || meta.r2_key.as_deref().is_some_and(|s| !s.trim().is_empty()) {
            return Some(MediaImageInfoDto {
                title: meta.name.clone(),
                sha256: None,
                mime: Some(meta.mime),
                size_bytes: Some(meta.size_bytes as i64),
                width: meta.width,
                height: meta.height,
                time: Some(meta.time),
                description: meta.creation.as_ref().map(|c| c.prompt.clone()),
                has_cloud_object: true,
                source_url: None,
                deleted: false,
                original_file_name: Some(meta.name),
            });
        }
        None
    }

    pub fn root(&self) -> &Path {
        &self.root
    }

    /// 1:1 对齐 JVM `ServerAuth.signMediaToken`：
    /// - 密钥为空返回 `"open"`；
    /// - 否则返回 `"{exp}.{b64url(HMAC-SHA256(secret, \"{ref}|{exp}\"))}"`。
    pub fn sign_token(secret: &str, reference: &str, exp_epoch_sec: i64) -> String {
        if secret.trim().is_empty() {
            return "open".to_string();
        }
        let mut mac =
            HmacSha256::new_from_slice(secret.as_bytes()).expect("HMAC accepts any key size");
        mac.update(format!("{reference}|{exp_epoch_sec}").as_bytes());
        let sig = mac.finalize().into_bytes();
        format!("{exp_epoch_sec}.{}", URL_SAFE_NO_PAD.encode(sig))
    }

    /// 1:1 对齐 JVM `ServerAuth.verifyMediaToken`：校验 `sig = "{exp}.{hmac}"`。
    pub fn verify_token(secret: &str, reference: &str, sig: &str) -> bool {
        if secret.trim().is_empty() {
            return true;
        }
        let Some((exp_str, _)) = sig.split_once('.') else {
            return false;
        };
        let Ok(exp_epoch_sec) = exp_str.parse::<i64>() else {
            return false;
        };
        let now_sec = now_epoch_ms() / 1000;
        if exp_epoch_sec < now_sec {
            return false;
        }
        let expected = Self::sign_token(secret, reference, exp_epoch_sec);
        expected.as_bytes().ct_eq(sig.as_bytes()).into()
    }
}

/// 解析 HTTP `Range: bytes=start-end` 单段字节区间（对齐 JVM `parseSingleByteRange`）。
pub fn parse_single_byte_range(header: &str, total_len: u64) -> Option<(u64, u64)> {
    if total_len == 0 {
        return None;
    }
    let spec = header.strip_prefix("bytes=")?.split(',').next()?.trim();
    let (start_str, end_str) = spec.split_once('-')?;
    let start_s = start_str.trim();
    let end_s = end_str.trim();

    let (start, end) = if start_s.is_empty() {
        let suffix: u64 = end_s.parse().ok()?;
        if suffix == 0 {
            return None;
        }
        (total_len.saturating_sub(suffix), total_len - 1)
    } else {
        let s: u64 = start_s.parse().ok()?;
        let e: u64 = if end_s.is_empty() {
            total_len - 1
        } else {
            end_s.parse::<u64>().ok()?.min(total_len - 1)
        };
        (s, e)
    };

    if start <= end && end < total_len {
        Some((start, end))
    } else {
        None
    }
}

fn normalize_media_ref(r: &str) -> Option<&str> {
    let key = r.trim().strip_prefix("mio-image://v1/").unwrap_or(r.trim());
    is_safe_ref(key).then_some(key)
}

fn is_safe_ref(r: &str) -> bool {
    !r.is_empty()
        && r != "."
        && !r.contains('/')
        && !r.contains('\\')
        && !r.contains("..")
        && !r.contains('\0')
        && !r.contains(':')
        && !r.contains('%')
}

fn extension_for(name: &str, mime: &str) -> &'static str {
    if let Some((_, ext)) = name.rsplit_once('.') {
        match ext.to_ascii_lowercase().as_str() {
            "png" => return "png",
            "jpg" | "jpeg" => return "jpg",
            "webp" => return "webp",
            "gif" => return "gif",
            "mp4" => return "mp4",
            "mp3" => return "mp3",
            "wav" => return "wav",
            "pdf" => return "pdf",
            _ => {}
        }
    }
    match mime.to_ascii_lowercase().as_str() {
        "image/png" => "png",
        "image/jpeg" => "jpg",
        "image/webp" => "webp",
        "image/gif" => "gif",
        "image/bmp" => "bmp",
        "image/avif" => "avif",
        "image/heic" | "image/heif" => "heic",
        "video/mp4" => "mp4",
        "audio/mpeg" => "mp3",
        _ => "bin",
    }
}

fn persist_index(path: &Path, map: &HashMap<String, MediaRecord>) -> Result<(), String> {
    let text = serde_json::to_string_pretty(map).map_err(|e| e.to_string())?;
    fs::write(path, text).map_err(|e| e.to_string())
}

fn sha256_hex(bytes: &[u8]) -> String {
    let digest = Sha256::digest(bytes);
    let mut out = String::with_capacity(64);
    for b in digest {
        use std::fmt::Write;
        let _ = write!(&mut out, "{b:02x}");
    }
    out
}

fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

/// 零依赖轻探 PNG / GIF / JPEG 头获取图片宽高（供图库列表与信息卡片）。
pub fn probe_image_dimensions(bytes: &[u8]) -> (Option<i32>, Option<i32>) {
    if bytes.len() >= 24 && &bytes[0..8] == b"\x89PNG\r\n\x1a\n" {
        let w = u32::from_be_bytes([bytes[16], bytes[17], bytes[18], bytes[19]]) as i32;
        let h = u32::from_be_bytes([bytes[20], bytes[21], bytes[22], bytes[23]]) as i32;
        return (Some(w), Some(h));
    }
    if bytes.len() >= 10 && (&bytes[0..6] == b"GIF87a" || &bytes[0..6] == b"GIF89a") {
        let w = u16::from_le_bytes([bytes[6], bytes[7]]) as i32;
        let h = u16::from_le_bytes([bytes[8], bytes[9]]) as i32;
        return (Some(w), Some(h));
    }
    if bytes.len() >= 4 && bytes[0] == 0xFF && bytes[1] == 0xD8 {
        let mut i = 2usize;
        while i + 9 < bytes.len() {
            if bytes[i] != 0xFF {
                break;
            }
            let marker = bytes[i + 1];
            if marker == 0xD9 || marker == 0xDA {
                break;
            }
            let seg_len = u16::from_be_bytes([bytes[i + 2], bytes[i + 3]]) as usize;
            if matches!(marker, 0xC0..=0xC3) && i + 8 < bytes.len() {
                let h = u16::from_be_bytes([bytes[i + 5], bytes[i + 6]]) as i32;
                let w = u16::from_be_bytes([bytes[i + 7], bytes[i + 8]]) as i32;
                return (Some(w), Some(h));
            }
            if seg_len < 2 {
                break;
            }
            i += 2 + seg_len;
        }
    }
    (None, None)
}
