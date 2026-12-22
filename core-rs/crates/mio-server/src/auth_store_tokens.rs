//! `AuthStore` 多设备 PAT 令牌管理、媒体签名主密钥持久化与密码/用户名校验辅件（从 `auth_store.rs` 拆出以严守 800 行硬门）。

use crate::auth::hash_secret_hex;
use crate::auth_store::{AuthStore, AuthStoreError, LAST_SEEN_THROTTLE_MS, MAX_ACTIVE_API_TOKENS};
use crate::event_bus::now_epoch_ms;
use anyhow::{anyhow, Result};
use argon2::password_hash::SaltString;
use argon2::{Argon2, PasswordHash, PasswordHasher, PasswordVerifier};
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use mio_model::{ApiTokenItemDto, CreateApiTokenResponseDto};
use rand::RngCore;
use rusqlite::{params, OptionalExtension};
use std::path::Path;
use std::sync::OnceLock;
use uuid::Uuid;

const SETUP_CODE_ALPHABET: &[u8] = b"23456789ABCDEFGHJKLMNPQRSTUVWXYZ";

impl AuthStore {
    // ── Multi-Device Personal Access Tokens (PAT, Hash-Only Storage) ──────────

    pub fn create_api_token(
        &self,
        name: &str,
        expires_in_days: Option<u32>,
    ) -> Result<CreateApiTokenResponseDto, AuthStoreError> {
        let clean_name = name.trim();
        if clean_name.is_empty() || clean_name.chars().count() > 64 {
            return Err(AuthStoreError::BadRequest(
                "令牌名称需为 1~64 个字符".to_string(),
            ));
        }
        let now = now_epoch_ms();
        let expires_at = expires_in_days
            .filter(|&d| d > 0)
            .map(|d| now.saturating_add((d as i64).saturating_mul(86_400_000)));
        let raw_token = format!("mio_pat_{}", generate_random_b64(32));
        let prefix = token_display_prefix(&raw_token);
        let token_hash = hash_secret_hex(&raw_token);
        let id = format!("tok_{}", Uuid::new_v4().simple());

        let conn = self
            .conn
            .lock()
            .map_err(|_| AuthStoreError::Internal("auth db poisoned".to_string()))?;
        let active_count: i64 = conn
            .query_row(
                "SELECT COUNT(*) FROM auth_tokens WHERE revoked_at IS NULL AND (expires_at IS NULL OR expires_at > ?1)",
                params![now],
                |r| r.get(0),
            )
            .unwrap_or(0);
        if active_count as usize >= MAX_ACTIVE_API_TOKENS {
            return Err(AuthStoreError::BadRequest(format!(
                "活跃设备令牌数量已达上限（{MAX_ACTIVE_API_TOKENS}），请先吊销不再使用的令牌"
            )));
        }

        conn.execute(
            "INSERT INTO auth_tokens (id, name, prefix, token_hash, created_at, last_used_at, expires_at, revoked_at)
             VALUES (?1, ?2, ?3, ?4, ?5, NULL, ?6, NULL)",
            params![id, clean_name, prefix, token_hash, now, expires_at],
        )
        .map_err(|e| AuthStoreError::Internal(e.to_string()))?;

        Ok(CreateApiTokenResponseDto {
            item: ApiTokenItemDto {
                id,
                name: clean_name.to_string(),
                prefix,
                created_at: now,
                last_used_at: None,
                expires_at,
            },
            token: raw_token,
        })
    }

    /// 供首次部署或旧版 `server.json` 平滑升级导入首把令牌（幂等按 `token_hash` 去重，库内仅存哈希）。
    pub fn seed_raw_api_token_if_missing(&self, name: &str, raw_token: &str) -> Result<bool> {
        let trimmed = raw_token.trim();
        if trimmed.is_empty() {
            return Ok(false);
        }
        let token_hash = hash_secret_hex(trimmed);
        let prefix = token_display_prefix(trimmed);
        let id = format!("tok_{}", Uuid::new_v4().simple());
        let now = now_epoch_ms();
        let conn = self.conn.lock().map_err(|_| anyhow!("auth db poisoned"))?;
        let n = conn.execute(
            "INSERT OR IGNORE INTO auth_tokens (id, name, prefix, token_hash, created_at, last_used_at, expires_at, revoked_at)
             VALUES (?1, ?2, ?3, ?4, ?5, NULL, NULL, NULL)",
            params![id, name.trim(), prefix, token_hash, now],
        )?;
        Ok(n > 0)
    }

    pub fn has_any_active_token(&self) -> bool {
        let now = now_epoch_ms();
        let Ok(conn) = self.conn.lock() else {
            return false;
        };
        conn.query_row(
            "SELECT 1 FROM auth_tokens WHERE revoked_at IS NULL AND (expires_at IS NULL OR expires_at > ?1) LIMIT 1",
            params![now],
            |_| Ok(1i64),
        )
        .optional()
        .ok()
        .flatten()
        .is_some()
    }

    /// 判断是否曾完成过初始设备令牌引导（含历史上曾签发但后来被管理员主动全部吊销的场景，防止重启又重新签发打印明文 PAT）。
    pub fn is_initial_pat_bootstrapped(&self) -> bool {
        let Ok(conn) = self.conn.lock() else {
            return false;
        };
        let flag = conn
            .query_row(
                "SELECT value FROM auth_meta WHERE key = 'initial_pat_bootstrapped'",
                [],
                |r| r.get::<_, String>(0),
            )
            .optional()
            .ok()
            .flatten()
            .is_some_and(|v| v == "1");
        if flag {
            return true;
        }
        conn.query_row("SELECT 1 FROM auth_tokens LIMIT 1", [], |_| Ok(1i64))
            .optional()
            .ok()
            .flatten()
            .is_some()
    }

    pub fn mark_initial_pat_bootstrapped(&self) -> Result<()> {
        let conn = self.conn.lock().map_err(|_| anyhow!("auth db poisoned"))?;
        conn.execute(
            "INSERT INTO auth_meta (key, value) VALUES ('initial_pat_bootstrapped', '1')
             ON CONFLICT(key) DO UPDATE SET value = '1'",
            [],
        )?;
        Ok(())
    }

    pub fn verify_api_token(&self, raw_token: &str) -> Option<(String, String)> {
        let trimmed = raw_token.trim();
        if trimmed.is_empty() {
            return None;
        }
        let token_hash = hash_secret_hex(trimmed);
        let now = now_epoch_ms();
        let conn = self.conn.lock().ok()?;
        let row: Option<(String, String, Option<i64>)> = conn
            .query_row(
                "SELECT id, name, last_used_at FROM auth_tokens
                 WHERE token_hash = ?1 AND revoked_at IS NULL AND (expires_at IS NULL OR expires_at > ?2)",
                params![token_hash, now],
                |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
            )
            .optional()
            .ok()
            .flatten();
        let (id, name, last_used) = row?;
        if last_used.is_none_or(|ts| now.saturating_sub(ts) >= LAST_SEEN_THROTTLE_MS) {
            let _ = conn.execute(
                "UPDATE auth_tokens SET last_used_at = ?1 WHERE id = ?2",
                params![now, id],
            );
        }
        Some((id, name))
    }

    pub fn list_api_tokens(&self) -> Vec<ApiTokenItemDto> {
        let now = now_epoch_ms();
        let Ok(conn) = self.conn.lock() else {
            return Vec::new();
        };
        let Ok(mut stmt) = conn.prepare(
            "SELECT id, name, prefix, created_at, last_used_at, expires_at
             FROM auth_tokens
             WHERE revoked_at IS NULL AND (expires_at IS NULL OR expires_at > ?1)
             ORDER BY created_at DESC",
        ) else {
            return Vec::new();
        };
        let collected = stmt
            .query_map(params![now], |r| {
                Ok(ApiTokenItemDto {
                    id: r.get(0)?,
                    name: r.get(1)?,
                    prefix: r.get(2)?,
                    created_at: r.get(3)?,
                    last_used_at: r.get(4)?,
                    expires_at: r.get(5)?,
                })
            })
            .ok()
            .map(|rows| rows.filter_map(Result::ok).collect())
            .unwrap_or_default();
        collected
    }

    pub fn revoke_api_token(&self, id: &str) -> Result<bool, AuthStoreError> {
        let now = now_epoch_ms();
        let conn = self
            .conn
            .lock()
            .map_err(|_| AuthStoreError::Internal("auth db poisoned".to_string()))?;
        let n = conn
            .execute(
                "UPDATE auth_tokens SET revoked_at = ?1 WHERE id = ?2 AND revoked_at IS NULL",
                params![now, id.trim()],
            )
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        Ok(n > 0)
    }

    /// 持久化并按 `enc:v1:` 加密存储媒体直链 HMAC 签名主密钥（进程内缓存避免每次请求锁库解密，重启稳定且不依赖明文 API Token）。
    pub fn media_signing_secret(&self) -> String {
        if let Ok(cache) = self.cached_media_secret.lock() {
            if let Some(ref secret) = *cache {
                return secret.clone();
            }
        }
        let loaded = (|| -> Option<String> {
            let conn = self.conn.lock().ok()?;
            if let Ok(Some(stored)) = conn
                .query_row(
                    "SELECT value FROM auth_meta WHERE key = 'media_signing_secret_enc'",
                    [],
                    |r| r.get::<_, String>(0),
                )
                .optional()
            {
                let plain = self.cipher.decrypt(&stored);
                if !plain.trim().is_empty() {
                    return Some(plain);
                }
            }
            let fresh = generate_random_b64(32);
            match self.cipher.try_encrypt(&fresh) {
                Ok(enc) => {
                    if let Err(e) = conn.execute(
                        "INSERT INTO auth_meta (key, value) VALUES ('media_signing_secret_enc', ?1)
                         ON CONFLICT(key) DO UPDATE SET value = excluded.value",
                        params![enc],
                    ) {
                        tracing::error!(error = %e, "持久化 media_signing_secret_enc 失败，当前进程将使用内存密钥");
                    }
                }
                Err(e) => {
                    tracing::error!(error = %e, "加密 media_signing_secret 失败，当前进程将使用内存密钥");
                }
            }
            Some(fresh)
        })()
        .unwrap_or_else(|| generate_random_b64(32));

        if let Ok(mut cache) = self.cached_media_secret.lock() {
            if let Some(ref existing) = *cache {
                return existing.clone();
            }
            *cache = Some(loaded.clone());
        }
        loaded
    }
}

pub fn generate_random_b64(byte_len: usize) -> String {
    let mut bytes = vec![0u8; byte_len];
    rand::rng().fill_bytes(&mut bytes);
    URL_SAFE_NO_PAD.encode(bytes)
}

pub(crate) fn generate_setup_code() -> String {
    let mut raw = [0u8; 8];
    rand::rng().fill_bytes(&mut raw);
    let chars: String = raw
        .iter()
        .map(|b| SETUP_CODE_ALPHABET[(*b as usize) % SETUP_CODE_ALPHABET.len()] as char)
        .collect();
    format!("MIO-{}-{}", &chars[..4], &chars[4..8])
}

pub(crate) fn normalize_setup_code(raw: &str) -> String {
    raw.trim()
        .chars()
        .filter(|c| !c.is_whitespace() && *c != '-')
        .map(|c| c.to_ascii_uppercase())
        .collect()
}

fn token_display_prefix(raw: &str) -> String {
    let char_len = raw.chars().count();
    if raw.starts_with("mio_pat_") && char_len > 16 {
        let head: String = raw.chars().take(12).collect();
        return format!("{head}…");
    }
    if char_len < 12 {
        return "****…".to_string();
    }
    let keep = (char_len / 3).min(4);
    let head: String = raw.chars().take(keep).collect();
    format!("{head}…")
}

pub fn validate_username(raw: &str) -> Result<String, AuthStoreError> {
    let trimmed = raw.trim();
    let len = trimmed.chars().count();
    if !(2..=32).contains(&len) {
        return Err(AuthStoreError::BadRequest(
            "用户名需为 2~32 个字符".to_string(),
        ));
    }
    if !trimmed
        .chars()
        .all(|c| c.is_ascii_alphanumeric() || matches!(c, '_' | '-' | '.'))
    {
        return Err(AuthStoreError::BadRequest(
            "用户名仅支持英文字母、数字、下划线、连字符和点号".to_string(),
        ));
    }
    Ok(trimmed.to_string())
}

pub fn validate_password(raw: &str) -> Result<(), AuthStoreError> {
    let len = raw.chars().count();
    if len < 8 || raw.trim().is_empty() {
        return Err(AuthStoreError::BadRequest(
            "密码长度至少 8 位且不能全为空白".to_string(),
        ));
    }
    if len > 128 {
        return Err(AuthStoreError::BadRequest(
            "密码长度不能超过 128 位".to_string(),
        ));
    }
    Ok(())
}

pub fn hash_password_argon2(password: &str) -> Result<String, AuthStoreError> {
    let mut salt_bytes = [0u8; 16];
    rand::rng().fill_bytes(&mut salt_bytes);
    let salt = SaltString::encode_b64(&salt_bytes)
        .map_err(|e| AuthStoreError::Internal(format!("salt encode failed: {e}")))?;
    Argon2::default()
        .hash_password(password.as_bytes(), &salt)
        .map(|h| h.to_string())
        .map_err(|e| AuthStoreError::Internal(format!("argon2 hash failed: {e}")))
}

pub fn verify_password_argon2(stored_phc: &str, candidate: &str) -> bool {
    let Ok(parsed) = PasswordHash::new(stored_phc) else {
        return false;
    };
    Argon2::default()
        .verify_password(candidate.as_bytes(), &parsed)
        .is_ok()
}

pub(crate) fn verify_dummy_argon2(candidate: &str) {
    static DUMMY: OnceLock<String> = OnceLock::new();
    let hash = DUMMY.get_or_init(|| {
        hash_password_argon2("mio-dummy-anti-enumeration-secret").unwrap_or_else(|_| {
            "$argon2id$v=19$m=19456,t=2,p=1$AAAAAAAAAAAAAAAAAAAAAA$AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA".to_string()
        })
    });
    let _ = verify_password_argon2(hash, candidate);
}

pub(crate) fn derive_session_label(ua: &str) -> String {
    let lc = ua.to_ascii_lowercase();
    let os = if lc.contains("iphone") || lc.contains("ipad") {
        "iOS"
    } else if lc.contains("android") {
        "Android"
    } else if lc.contains("windows") {
        "Windows"
    } else if lc.contains("mac os") || lc.contains("macintosh") {
        "macOS"
    } else if lc.contains("linux") {
        "Linux"
    } else {
        "未知设备"
    };
    let browser = if lc.contains("edg/") {
        "Edge"
    } else if lc.contains("chrome/") || lc.contains("crios/") {
        "Chrome"
    } else if lc.contains("firefox/") {
        "Firefox"
    } else if lc.contains("safari/") {
        "Safari"
    } else if lc.contains("mio") || lc.contains("okhttp") {
        "Mio 客户端"
    } else {
        "浏览器"
    };
    format!("{os} · {browser}")
}

pub(crate) fn truncate_chars(raw: &str, max_chars: usize) -> String {
    raw.chars().take(max_chars).collect()
}

pub(crate) fn harden_file_permissions(path: &Path) {
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let mode = std::fs::Permissions::from_mode(0o600);
        let _ = std::fs::set_permissions(path, mode.clone());
        let wal = std::path::PathBuf::from(format!("{}-wal", path.display()));
        let shm = std::path::PathBuf::from(format!("{}-shm", path.display()));
        if wal.exists() {
            let _ = std::fs::set_permissions(&wal, mode.clone());
        }
        if shm.exists() {
            let _ = std::fs::set_permissions(&shm, mode);
        }
    }
    #[cfg(not(unix))]
    {
        let _ = path;
    }
}
