use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use hmac::{Hmac, Mac};
use mio_model::MediaImageEntryDto;
use sha2::{Digest, Sha256};
use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};
use subtle::ConstantTimeEq;

type HmacSha256 = Hmac<Sha256>;

/// 内容寻址本地媒体仓库（`<data_dir>/media/`）+ HMAC-SHA256 签名 URL + HTTP Range 解析。
#[derive(Clone)]
pub struct MediaStore {
    root: PathBuf,
    meta_file: PathBuf,
    entries: Arc<Mutex<HashMap<String, MediaImageEntryDto>>>,
}

impl MediaStore {
    pub fn open(root: impl Into<PathBuf>) -> Self {
        let root = root.into();
        let _ = fs::create_dir_all(&root);
        let meta_file = root.join("index.json");
        let entries: HashMap<String, MediaImageEntryDto> = fs::read_to_string(&meta_file)
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default();
        Self {
            root,
            meta_file,
            entries: Arc::new(Mutex::new(entries)),
        }
    }

    pub fn upload(&self, name: &str, mime: &str, bytes: &[u8]) -> Result<MediaImageEntryDto, String> {
        let hash = sha256_hex(bytes);
        let ext = extension_for(name, mime);
        let reference = format!("media_{}.{}", &hash[..16], ext);
        let target = self.root.join(&reference);
        fs::create_dir_all(&self.root).map_err(|e| e.to_string())?;
        fs::write(&target, bytes).map_err(|e| e.to_string())?;

        let entry = MediaImageEntryDto {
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
        };

        let mut guard = self.entries.lock().expect("media lock poisoned");
        guard.insert(reference, entry.clone());
        let _ = persist_index(&self.meta_file, &guard);
        Ok(entry)
    }

    pub fn list(&self) -> Vec<MediaImageEntryDto> {
        let mut out: Vec<MediaImageEntryDto> = self
            .entries
            .lock()
            .expect("media lock poisoned")
            .values()
            .cloned()
            .collect();
        out.sort_by_key(|a| std::cmp::Reverse(a.time));
        out
    }

    pub fn get(&self, reference: &str) -> Option<(MediaImageEntryDto, PathBuf)> {
        if !is_safe_ref(reference) {
            return None;
        }
        let guard = self.entries.lock().expect("media lock poisoned");
        let meta = guard.get(reference)?.clone();
        let path = self.root.join(reference);
        if path.is_file() {
            Some((meta, path))
        } else {
            None
        }
    }

    pub fn delete(&self, refs: &[String]) -> usize {
        let mut guard = self.entries.lock().expect("media lock poisoned");
        let mut count = 0;
        for r in refs {
            if !is_safe_ref(r) {
                continue;
            }
            if guard.remove(r).is_some() {
                let _ = fs::remove_file(self.root.join(r));
                count += 1;
            }
        }
        if count > 0 {
            let _ = persist_index(&self.meta_file, &guard);
        }
        count
    }

    /// 用服务端密钥生成限时 HMAC-SHA256 签名串（供 `<img>`/`<video>` 直链访问）。
    pub fn sign_token(secret: &str, reference: &str, exp_epoch_sec: i64) -> String {
        let mut mac =
            HmacSha256::new_from_slice(secret.as_bytes()).expect("HMAC accepts any key size");
        mac.update(format!("{reference}:{exp_epoch_sec}").as_bytes());
        let sig = mac.finalize().into_bytes();
        URL_SAFE_NO_PAD.encode(sig)
    }

    /// 常量时间校验媒体签名与有效期。
    pub fn verify_token(secret: &str, reference: &str, exp_epoch_sec: i64, sig: &str) -> bool {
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

fn is_safe_ref(r: &str) -> bool {
    !r.is_empty() && !r.contains('/') && !r.contains('\\') && !r.contains("..")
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
        "video/mp4" => "mp4",
        "audio/mpeg" => "mp3",
        _ => "bin",
    }
}

fn persist_index(path: &Path, map: &HashMap<String, MediaImageEntryDto>) -> Result<(), String> {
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
