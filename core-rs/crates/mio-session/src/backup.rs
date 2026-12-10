use aes_gcm::aead::Aead;
use aes_gcm::{Aes256Gcm, KeyInit, Nonce};
use mio_model::{BackupFileEntry, BackupManifest, BACKUP_FORMAT_VERSION};
use rand::RngCore;
use sha2::{Digest, Sha256};
use std::fs;
use std::io::{Cursor, Read, Write};
use std::path::{Component, Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, ZipArchive, ZipWriter};

const MAGIC_ENCRYPTED: &[u8; 4] = b"MCB1";
const SALT_LEN: usize = 16;
const NONCE_LEN: usize = 12;
const KDF_ROUNDS: u32 = 100_000;
const MANIFEST_NAME: &str = "manifest.json";

/// `.mcb` 备份引擎：标准 ZIP（`manifest.json` 置首 + 每文件 SHA-256 校验 + Zip-Slip 防逃逸），
/// 传入密码时外层再包 `MCB1` + 16B Salt + 12B Nonce + AES-256-GCM 认证密文。
pub struct BackupEngine;

impl BackupEngine {
    /// 将 `data_dir` 下核心子目录（`databases/`、`skills/`、`plugins/`、`workenv/workspaces/`、`media/`、`automations.json`）打包为 `.mcb` 字节。
    pub fn export(
        data_dir: &Path,
        node_id: &str,
        password: Option<&str>,
    ) -> Result<(Vec<u8>, BackupManifest), String> {
        let mut collected: Vec<(String, PathBuf)> = Vec::new();
        for rel_dir in ["databases", "skills", "plugins", "media"] {
            let full = data_dir.join(rel_dir);
            if full.is_dir() {
                collect_files(data_dir, &full, &mut collected);
            }
        }
        let ws_meta = data_dir.join("workenv").join("workspaces").join("workspaces.json");
        if ws_meta.is_file() {
            collected.push(("workenv/workspaces/workspaces.json".to_string(), ws_meta));
        }
        let auto_file = data_dir.join("automations.json");
        if auto_file.is_file() {
            collected.push(("automations.json".to_string(), auto_file));
        }
        collected.sort_by(|a, b| a.0.cmp(&b.0));

        let mut entries = Vec::with_capacity(collected.len());
        let mut payloads = Vec::with_capacity(collected.len());
        for (rel, path) in collected {
            // 跳过 SQLite WAL/SHM 临时文件
            if rel.ends_with("-wal") || rel.ends_with("-shm") {
                continue;
            }
            let bytes = fs::read(&path).map_err(|e| format!("读取备份文件 {rel} 失败：{e}"))?;
            let hash = sha256_hex(&bytes);
            entries.push(BackupFileEntry {
                path: rel.clone(),
                bytes: bytes.len() as u64,
                sha256: hash,
            });
            payloads.push((rel, bytes));
        }

        let encrypted = password.map(|p| !p.is_empty()).unwrap_or(false);
        let manifest = BackupManifest {
            format_version: BACKUP_FORMAT_VERSION,
            created_at: now_epoch_ms(),
            node_id: node_id.to_string(),
            encrypted,
            files: entries,
        };

        let mut zip_buf = Cursor::new(Vec::new());
        {
            let mut zip = ZipWriter::new(&mut zip_buf);
            let opts = SimpleFileOptions::default().compression_method(CompressionMethod::Deflated);

            // manifest.json 必须为第一个条目（对齐 JVM BackupZip）
            zip.start_file(MANIFEST_NAME, opts)
                .map_err(|e| e.to_string())?;
            let manifest_json =
                serde_json::to_vec_pretty(&manifest).map_err(|e| e.to_string())?;
            zip.write_all(&manifest_json).map_err(|e| e.to_string())?;

            for (rel, bytes) in payloads {
                zip.start_file(&rel, opts).map_err(|e| e.to_string())?;
                zip.write_all(&bytes).map_err(|e| e.to_string())?;
            }
            zip.finish().map_err(|e| e.to_string())?;
        }
        let plain_zip = zip_buf.into_inner();

        let final_bytes = match password.filter(|p| !p.is_empty()) {
            Some(pwd) => encrypt_payload(&plain_zip, pwd)?,
            None => plain_zip,
        };
        Ok((final_bytes, manifest))
    }

    /// 校验并还原 `.mcb` 备份包至 `target_dir`（严格 Zip-Slip 拦截与每文件 SHA-256 核验）。
    pub fn restore(
        archive_bytes: &[u8],
        target_dir: &Path,
        password: Option<&str>,
    ) -> Result<(usize, BackupManifest), String> {
        let zip_bytes = if archive_bytes.starts_with(MAGIC_ENCRYPTED) {
            let pwd = password
                .filter(|p| !p.is_empty())
                .ok_or_else(|| "该备份已加密，请提供解密密码。".to_string())?;
            decrypt_payload(archive_bytes, pwd)?
        } else {
            archive_bytes.to_vec()
        };

        let mut archive = ZipArchive::new(Cursor::new(zip_bytes))
            .map_err(|e| format!("不是有效的 Mio ZIP 备份包：{e}"))?;
        if archive.is_empty() {
            return Err("备份包为空。".to_string());
        }

        // 1. 首条目必须是 manifest.json
        let manifest: BackupManifest = {
            let mut first = archive.by_index(0).map_err(|e| e.to_string())?;
            if first.name() != MANIFEST_NAME {
                return Err("备份格式错误：manifest.json 必须是第一个条目。".to_string());
            }
            let mut raw = Vec::new();
            first.read_to_end(&mut raw).map_err(|e| e.to_string())?;
            serde_json::from_slice(&raw)
                .map_err(|e| format!("manifest.json 解析失败：{e}"))?
        };
        if manifest.format_version != BACKUP_FORMAT_VERSION {
            return Err(format!(
                "不支持的备份格式版本：v{}",
                manifest.format_version
            ));
        }

        let expected_hashes: std::collections::HashMap<&str, &str> = manifest
            .files
            .iter()
            .map(|f| (f.path.as_str(), f.sha256.as_str()))
            .collect();

        // 2. 解包并逐文件核验 SHA-256 与安全路径
        let mut restored = 0usize;
        for idx in 1..archive.len() {
            let mut entry = archive.by_index(idx).map_err(|e| e.to_string())?;
            let name = entry.name().to_string();
            let dest = safe_join(target_dir, &name)?;
            let mut buf = Vec::new();
            entry.read_to_end(&mut buf).map_err(|e| e.to_string())?;

            if let Some(&want_hash) = expected_hashes.get(name.as_str()) {
                let actual = sha256_hex(&buf);
                if actual != want_hash {
                    return Err(format!("文件校验失败（SHA-256 不匹配）：{name}"));
                }
            }
            if let Some(parent) = dest.parent() {
                fs::create_dir_all(parent).map_err(|e| e.to_string())?;
            }
            fs::write(&dest, &buf).map_err(|e| e.to_string())?;
            restored += 1;
        }

        Ok((restored, manifest))
    }
}

fn encrypt_payload(plain: &[u8], password: &str) -> Result<Vec<u8>, String> {
    let mut salt = [0u8; SALT_LEN];
    let mut nonce_bytes = [0u8; NONCE_LEN];
    let mut rng = rand::rng();
    rng.fill_bytes(&mut salt);
    rng.fill_bytes(&mut nonce_bytes);

    let key = derive_key(password, &salt);
    let cipher = Aes256Gcm::new_from_slice(&key).map_err(|e| e.to_string())?;
    let nonce = Nonce::from_slice(&nonce_bytes);
    let ciphertext = cipher
        .encrypt(nonce, plain)
        .map_err(|e| format!("备份加密失败：{e}"))?;

    let mut out = Vec::with_capacity(4 + SALT_LEN + NONCE_LEN + ciphertext.len());
    out.extend_from_slice(MAGIC_ENCRYPTED);
    out.extend_from_slice(&salt);
    out.extend_from_slice(&nonce_bytes);
    out.extend_from_slice(&ciphertext);
    Ok(out)
}

fn decrypt_payload(raw: &[u8], password: &str) -> Result<Vec<u8>, String> {
    let header_len = 4 + SALT_LEN + NONCE_LEN;
    if raw.len() <= header_len || &raw[..4] != MAGIC_ENCRYPTED {
        return Err("加密备份头无效。".to_string());
    }
    let salt = &raw[4..4 + SALT_LEN];
    let nonce_bytes = &raw[4 + SALT_LEN..header_len];
    let ciphertext = &raw[header_len..];

    let key = derive_key(password, salt);
    let cipher = Aes256Gcm::new_from_slice(&key).map_err(|e| e.to_string())?;
    let nonce = Nonce::from_slice(nonce_bytes);
    cipher
        .decrypt(nonce, ciphertext)
        .map_err(|_| "备份解密失败：密码错误或文件已损坏。".to_string())
}

/// 迭代 SHA-256 密钥派生（纯 Rust 零额外依赖，100k 轮防暴力破解）。
fn derive_key(password: &str, salt: &[u8]) -> [u8; 32] {
    let mut state = {
        let mut h = Sha256::new();
        h.update(salt);
        h.update(password.as_bytes());
        let out: [u8; 32] = h.finalize().into();
        out
    };
    for _ in 0..KDF_ROUNDS {
        let mut h = Sha256::new();
        h.update(state);
        h.update(salt);
        state = h.finalize().into();
    }
    state
}

fn collect_files(base: &Path, dir: &Path, out: &mut Vec<(String, PathBuf)>) {
    let Ok(rd) = fs::read_dir(dir) else {
        return;
    };
    for entry in rd.flatten() {
        let path = entry.path();
        if path.is_dir() {
            collect_files(base, &path, out);
        } else if path.is_file() {
            if let Ok(rel) = path.strip_prefix(base) {
                let norm = rel.to_string_lossy().replace('\\', "/");
                out.push((norm, path));
            }
        }
    }
}

fn safe_join(root: &Path, rel: &str) -> Result<PathBuf, String> {
    let p = Path::new(rel);
    if p.is_absolute() {
        return Err(format!("非法备份路径（绝对路径）：{rel}"));
    }
    let mut out = root.to_path_buf();
    for comp in p.components() {
        match comp {
            Component::Normal(seg) => out.push(seg),
            Component::CurDir => {}
            _ => return Err(format!("非法备份路径（目录穿越）：{rel}")),
        }
    }
    Ok(out)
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
