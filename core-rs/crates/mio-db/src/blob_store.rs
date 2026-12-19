use sha2::{Digest, Sha256};
use std::fs;
use std::io::Read;
use std::path::{Path, PathBuf};

pub const DIR_NAME: &str = "part_blobs";
pub const SENTINEL_PREFIX: &str = "mio-blob://v1/";
pub const OVERFLOW_THRESHOLD_CHARS: usize = 131_072;
pub const PREVIEW_MAX_CHARS: usize = 2_048;
const MAX_BLOB_READ_BYTES: u64 = 32 * 1024 * 1024;
const BLOB_EXT: &str = ".utf8";
const SHA256_HEX_LEN: usize = 64;

/// 与现役 Kotlin `MessagePartBlobStore` 字节级兼容的溢出分片存储：
/// 超过 `131,072` 字符的正文自动落 `<root_dir>/<sha256>.utf8`，SQLite 仅存哨兵 + 2048 字符预览。
#[derive(Debug, Clone)]
pub struct MessagePartBlobStore {
    root_dir: PathBuf,
    threshold_chars: usize,
}

impl MessagePartBlobStore {
    pub fn new(root_dir: impl AsRef<Path>) -> Self {
        Self {
            root_dir: root_dir.as_ref().to_path_buf(),
            threshold_chars: OVERFLOW_THRESHOLD_CHARS,
        }
    }

    pub fn with_threshold(root_dir: impl AsRef<Path>, threshold_chars: usize) -> Self {
        Self {
            root_dir: root_dir.as_ref().to_path_buf(),
            threshold_chars,
        }
    }

    pub fn root_dir(&self) -> &Path {
        &self.root_dir
    }

    pub fn encode_if_overflow(&self, content: &str) -> std::io::Result<String> {
        let char_len = content.chars().count();
        if char_len <= self.threshold_chars || content.starts_with(SENTINEL_PREFIX) {
            return Ok(content.to_string());
        }
        let bytes = content.as_bytes();
        let hash = sha256_hex(bytes);
        let target = self.blob_file(&hash);
        let already_valid = target
            .metadata()
            .map(|m| m.is_file() && m.len() == bytes.len() as u64)
            .unwrap_or(false);
        if !already_valid {
            self.write_atomic(&target, bytes)?;
        }
        let preview = truncate_chars(content, PREVIEW_MAX_CHARS);
        Ok(format!("{SENTINEL_PREFIX}{hash}?chars={char_len}\n{preview}"))
    }

    pub fn decode_if_sentinel(&self, stored: &str) -> String {
        if !stored.starts_with(SENTINEL_PREFIX) {
            return stored.to_string();
        }
        let Some(hash) = extract_blob_hash(stored) else {
            return stored.to_string();
        };
        let file = self.blob_file(&hash);
        if let Ok(f) = fs::File::open(&file) {
            let mut raw = Vec::new();
            if f.take(MAX_BLOB_READ_BYTES + 1).read_to_end(&mut raw).is_ok() {
                if raw.len() as u64 <= MAX_BLOB_READ_BYTES {
                    if let Ok(full) = String::from_utf8(raw) {
                        return full;
                    }
                } else {
                    tracing::warn!(
                        hash = %hash,
                        cap_bytes = MAX_BLOB_READ_BYTES,
                        "message part blob exceeded safety cap, falling back to preview"
                    );
                }
            }
        }
        extract_preview(stored).to_string()
    }

    fn blob_file(&self, hash: &str) -> PathBuf {
        self.root_dir.join(format!("{hash}{BLOB_EXT}"))
    }

    fn write_atomic(&self, target: &Path, bytes: &[u8]) -> std::io::Result<()> {
        fs::create_dir_all(&self.root_dir)?;
        let tmp_name = format!(
            "{}.tmp.{}.{}",
            target.file_name().and_then(|s| s.to_str()).unwrap_or("blob"),
            std::process::id(),
            uuid::Uuid::new_v4()
        );
        let tmp = self.root_dir.join(tmp_name);
        if let Err(err) = fs::write(&tmp, bytes) {
            let _ = fs::remove_file(&tmp);
            return Err(err);
        }
        if let Err(err) = fs::rename(&tmp, target) {
            let _ = fs::remove_file(&tmp);
            return Err(err);
        }
        Ok(())
    }
}

pub fn extract_blob_hash(stored: &str) -> Option<String> {
    let rest = stored.strip_prefix(SENTINEL_PREFIX)?;
    let prefix = rest.as_bytes().get(..SHA256_HEX_LEN)?;
    if !prefix
        .iter()
        .all(|b| b.is_ascii_digit() || (b'a'..=b'f').contains(b))
    {
        return None;
    }
    // 全部 64 字节均为 ASCII hex，故索引 64 必定是合法 UTF-8 字符边界，绝不因多字节中文/Emoji panic
    let (hash, tail) = rest.split_at(SHA256_HEX_LEN);
    if let Some(ch) = tail.chars().next() {
        if ch != '?' && ch != '\n' {
            return None;
        }
    }
    Some(hash.to_string())
}

fn extract_preview(stored: &str) -> &str {
    stored.split_once('\n').map(|(_, p)| p).unwrap_or("")
}

fn truncate_chars(s: &str, max_chars: usize) -> &str {
    match s.char_indices().nth(max_chars) {
        Some((idx, _)) => &s[..idx],
        None => s,
    }
}

fn sha256_hex(bytes: &[u8]) -> String {
    let digest = Sha256::digest(bytes);
    let mut out = String::with_capacity(SHA256_HEX_LEN);
    for b in digest {
        use std::fmt::Write;
        let _ = write!(&mut out, "{b:02x}");
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn encodes_and_decodes_overflow_blob_with_kotlin_sentinel_format() {
        let dir = std::env::temp_dir().join(format!("mio_blob_test_{}", uuid::Uuid::new_v4()));
        let store = MessagePartBlobStore::with_threshold(&dir, 32);
        let huge = "你好世界-".repeat(20);
        let stored = store.encode_if_overflow(&huge).unwrap();
        assert!(stored.starts_with(SENTINEL_PREFIX));
        assert!(extract_blob_hash(&stored).is_some());
        assert_eq!(store.decode_if_sentinel(&stored), huge);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn extract_blob_hash_never_panics_on_multibyte_utf8_after_sentinel_prefix() {
        // 64 字节边界恰好落在 3 字节中文字符中间，旧 split_at(64) 会直接 panic
        let malicious = format!("{SENTINEL_PREFIX}{}", "你".repeat(30));
        assert_eq!(extract_blob_hash(&malicious), None);
        let dir = std::env::temp_dir().join(format!("mio_blob_utf8_{}", uuid::Uuid::new_v4()));
        let store = MessagePartBlobStore::new(&dir);
        assert_eq!(store.decode_if_sentinel(&malicious), malicious);
    }
}
