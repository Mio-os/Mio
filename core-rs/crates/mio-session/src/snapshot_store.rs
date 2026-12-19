use flate2::read::GzDecoder;
use flate2::write::GzEncoder;
use flate2::Compression;
use mio_model::PromptSnapshot;
use sha2::{Digest, Sha256};
use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};

const GZIP_THRESHOLD: usize = 8 * 1024;
const MAX_SNAPSHOT_READ_BYTES: usize = 32 * 1024 * 1024;

/// Prompt 快照的内容寻址存储（`<root>/blobs/<sha256>.json[.gz]`），同内容天然去重，写失败不拖累主流程。
#[derive(Debug, Clone)]
pub struct PromptSnapshotStore {
    blobs_dir: PathBuf,
}

impl PromptSnapshotStore {
    pub fn open(root: impl AsRef<Path>) -> Self {
        let blobs_dir = root.as_ref().join("blobs");
        let _ = fs::create_dir_all(&blobs_dir);
        Self { blobs_dir }
    }

    pub fn blobs_dir(&self) -> &Path {
        &self.blobs_dir
    }

    /// 仅计算引用不碰磁盘，供发送热路径立刻拿到 `hash` 落事件，正文交给 `write_async` 后台写盘。
    pub fn prepare(&self, text: &str) -> PromptSnapshot {
        let raw = text.as_bytes();
        PromptSnapshot {
            hash: sha256_hex(raw),
            bytes: raw.len(),
            gzip: raw.len() > GZIP_THRESHOLD,
        }
    }

    /// 同步落盘并返回快照引用（幂等：同内容已存在则跳过）。
    pub fn put(&self, text: &str) -> PromptSnapshot {
        let snap = self.prepare(text);
        let _ = self.write_to_disk(text.as_bytes(), &snap);
        snap
    }

    /// 后台异步落盘（fire-and-forget，不阻塞生成流）。
    pub fn write_async(&self, text: String, snap: PromptSnapshot) {
        let this = self.clone();
        tokio::task::spawn_blocking(move || {
            if let Err(err) = this.write_to_disk(text.as_bytes(), &snap) {
                tracing::warn!(hash = %snap.hash, error = %err, "prompt snapshot write failed");
            }
        });
    }

    /// 读回快照原文；不存在、超限或格式损坏返回 `None` 不抛错。
    pub fn get(&self, hash: &str) -> Option<String> {
        if hash.len() != 64 || !hash.bytes().all(|b| matches!(b, b'0'..=b'9' | b'a'..=b'f')) {
            return None;
        }
        let plain = self.blobs_dir.join(format!("{hash}.json"));
        if plain.is_file() {
            let file = File::open(plain).ok()?;
            let mut buf = Vec::new();
            file.take((MAX_SNAPSHOT_READ_BYTES as u64) + 1)
                .read_to_end(&mut buf)
                .ok()?;
            if buf.len() > MAX_SNAPSHOT_READ_BYTES {
                return None;
            }
            return String::from_utf8(buf).ok();
        }
        let gz = self.blobs_dir.join(format!("{hash}.json.gz"));
        if gz.is_file() {
            let file = File::open(gz).ok()?;
            let decoder = GzDecoder::new(file);
            let mut buf = Vec::new();
            decoder
                .take((MAX_SNAPSHOT_READ_BYTES as u64) + 1)
                .read_to_end(&mut buf)
                .ok()?;
            if buf.len() > MAX_SNAPSHOT_READ_BYTES {
                return None;
            }
            return String::from_utf8(buf).ok();
        }
        None
    }

    fn write_to_disk(&self, raw: &[u8], snap: &PromptSnapshot) -> std::io::Result<()> {
        let target = self.blobs_dir.join(if snap.gzip {
            format!("{}.json.gz", snap.hash)
        } else {
            format!("{}.json", snap.hash)
        });
        if target.exists() {
            return Ok(());
        }
        fs::create_dir_all(&self.blobs_dir)?;
        static TMP_SEQ: AtomicU64 = AtomicU64::new(1);
        let seq = TMP_SEQ.fetch_add(1, Ordering::Relaxed);
        let tmp = self
            .blobs_dir
            .join(format!("{}.{}.{seq}.tmp", snap.hash, std::process::id()));
        {
            let mut file = File::create(&tmp)?;
            if snap.gzip {
                let mut encoder = GzEncoder::new(file, Compression::default());
                encoder.write_all(raw)?;
                encoder.finish()?;
            } else {
                file.write_all(raw)?;
            }
        }
        if fs::rename(&tmp, &target).is_err() {
            let _ = fs::remove_file(&tmp);
        }
        Ok(())
    }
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
