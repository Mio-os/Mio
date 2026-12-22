//! 独立宿主机认证数据库（`<data_dir>/auth.db`，与 `server.json` 同级、绝不纳入 ZIP v3 聊天备份）：
//! - 单管理员账号（用户名 + Argon2id PHC 慢哈希 + 可选 `enc:v1:` 加密 TOTP 密钥与防重放步长）；
//! - 持久化 Web / 原生管理员会话表（库内仅存不可逆 SHA-256 哈希，服务重启免重登、支持单台踢下线）；
//! - 多设备可命名 API 令牌表（PAT，库内仅存 SHA-256 哈希 + 安全展示前缀，单把吊销互不影响）；
//! - 一次性 OOBE Setup Code 哈希与独立媒体 HMAC 签名主密钥（`enc:v1:` 加密持久化）。

use crate::auth::{constant_time_digest_eq, hash_secret_hex};
use crate::auth_store_tokens::{
    derive_session_label, generate_setup_code, harden_file_permissions, normalize_setup_code,
    truncate_chars, verify_dummy_argon2,
};
pub use crate::auth_store_tokens::{
    generate_random_b64, hash_password_argon2, validate_password, validate_username,
    verify_password_argon2,
};
use crate::event_bus::now_epoch_ms;
use anyhow::{anyhow, Context, Result};
use mio_db::ApiKeyCipher;
use mio_model::AuthSessionItemDto;
use rusqlite::{params, Connection, OptionalExtension};
use std::path::Path;
use std::sync::{Arc, Mutex};
use uuid::Uuid;

const AUTH_SCHEMA_VERSION: i64 = 1;
const MAX_PERSISTED_SESSIONS: usize = 256;
const MAX_SESSIONS_PER_IP: usize = 16;
pub(crate) const MAX_ACTIVE_API_TOKENS: usize = 64;
pub(crate) const LAST_SEEN_THROTTLE_MS: i64 = 60_000;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum AuthStoreError {
    BadRequest(String),
    Unauthorized(String),
    Forbidden(String),
    Conflict(String),
    Internal(String),
}

impl std::fmt::Display for AuthStoreError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::BadRequest(m)
            | Self::Unauthorized(m)
            | Self::Forbidden(m)
            | Self::Conflict(m)
            | Self::Internal(m) => f.write_str(m),
        }
    }
}

#[derive(Debug, Clone)]
pub struct AdminSummary {
    pub username: String,
    pub totp_enabled: bool,
}

#[derive(Debug, Clone)]
pub struct ValidatedSession {
    pub session_id: String,
    pub username: String,
    pub expires_at: i64,
}

#[derive(Clone)]
pub struct AuthStore {
    pub(crate) conn: Arc<Mutex<Connection>>,
    pub(crate) cipher: ApiKeyCipher,
    pub(crate) cached_media_secret: Arc<Mutex<Option<String>>>,
}

impl AuthStore {
    pub fn open(path: &Path, cipher: ApiKeyCipher) -> Result<Self> {
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent)?;
        }
        let conn = Connection::open(path)
            .with_context(|| format!("failed to open auth.db at {}", path.display()))?;
        harden_file_permissions(path);
        let store = Self {
            conn: Arc::new(Mutex::new(conn)),
            cipher,
            cached_media_secret: Arc::new(Mutex::new(None)),
        };
        store.init_schema()?;
        harden_file_permissions(path);
        Ok(store)
    }

    pub fn open_in_memory() -> Result<Self> {
        let conn = Connection::open_in_memory()?;
        let store = Self {
            conn: Arc::new(Mutex::new(conn)),
            cipher: ApiKeyCipher::in_memory(),
            cached_media_secret: Arc::new(Mutex::new(None)),
        };
        store.init_schema()?;
        Ok(store)
    }

    fn init_schema(&self) -> Result<()> {
        let conn = self.conn.lock().map_err(|_| anyhow!("auth db poisoned"))?;
        conn.execute_batch(
            "
            PRAGMA journal_mode = WAL;
            PRAGMA foreign_keys = ON;
            PRAGMA synchronous = NORMAL;
            PRAGMA busy_timeout = 5000;

            CREATE TABLE IF NOT EXISTS auth_meta (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS auth_admin (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                username TEXT NOT NULL,
                username_lower TEXT NOT NULL UNIQUE,
                password_hash TEXT NOT NULL,
                totp_enabled INTEGER NOT NULL DEFAULT 0,
                totp_secret_enc TEXT,
                totp_pending_secret_enc TEXT,
                totp_last_step INTEGER,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            );

            CREATE TABLE IF NOT EXISTS auth_sessions (
                id TEXT PRIMARY KEY,
                token_hash TEXT NOT NULL UNIQUE,
                label TEXT NOT NULL,
                user_agent TEXT NOT NULL,
                ip_addr TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                last_seen_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                revoked_at INTEGER
            );
            CREATE INDEX IF NOT EXISTS idx_auth_sessions_active
                ON auth_sessions(revoked_at, expires_at);

            CREATE TABLE IF NOT EXISTS auth_tokens (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                prefix TEXT NOT NULL,
                token_hash TEXT NOT NULL UNIQUE,
                created_at INTEGER NOT NULL,
                last_used_at INTEGER,
                expires_at INTEGER,
                revoked_at INTEGER
            );
            CREATE INDEX IF NOT EXISTS idx_auth_tokens_active
                ON auth_tokens(revoked_at, expires_at);

            CREATE TABLE IF NOT EXISTS auth_recovery_codes (
                id TEXT PRIMARY KEY,
                code_hash TEXT NOT NULL UNIQUE,
                used_at INTEGER,
                created_at INTEGER NOT NULL
            );

            CREATE TABLE IF NOT EXISTS auth_totp_challenges (
                id TEXT PRIMARY KEY,
                challenge_hash TEXT NOT NULL UNIQUE,
                ip_addr TEXT NOT NULL,
                user_agent TEXT NOT NULL,
                remember INTEGER NOT NULL DEFAULT 0,
                is_scoped_admin INTEGER NOT NULL DEFAULT 0,
                attempts INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL
            );
            ",
        )?;
        conn.execute(
            "INSERT OR IGNORE INTO auth_meta (key, value) VALUES ('schema_version', ?1)",
            params![AUTH_SCHEMA_VERSION.to_string()],
        )?;
        Ok(())
    }

    pub fn has_admin(&self) -> bool {
        let Ok(conn) = self.conn.lock() else {
            return false;
        };
        conn.query_row("SELECT 1 FROM auth_admin WHERE id = 1", [], |_| Ok(1i64))
            .optional()
            .ok()
            .flatten()
            .is_some()
    }

    pub fn admin_summary(&self) -> Option<AdminSummary> {
        let conn = self.conn.lock().ok()?;
        conn.query_row(
            "SELECT username, totp_enabled FROM auth_admin WHERE id = 1",
            [],
            |row| {
                Ok(AdminSummary {
                    username: row.get(0)?,
                    totp_enabled: row.get::<_, i64>(1)? != 0,
                })
            },
        )
        .optional()
        .ok()
        .flatten()
    }

    /// 尚无管理员时生成（或写入显式）一次性 OOBE Setup Code，仅落库 SHA-256 哈希；
    /// - 若显式传入 `explicit`，写入 `setup_code_preset = '1'`，下次启动无参调用时保留不覆盖；
    /// - 若无显式传参且未设置 `setup_code_preset`，每次重启在 OOBE 完成前自动轮换并打印新引导码，避免首启失败后永久锁死。
    pub fn ensure_setup_code(&self, explicit: Option<&str>) -> Result<Option<String>> {
        if self.has_admin() {
            let conn = self.conn.lock().map_err(|_| anyhow!("auth db poisoned"))?;
            let _ = conn.execute(
                "DELETE FROM auth_meta WHERE key IN ('setup_code_hash', 'setup_code_preset')",
                [],
            );
            return Ok(None);
        }
        let clean_explicit = explicit.map(str::trim).filter(|s| !s.is_empty());
        if clean_explicit.is_none() && self.is_setup_code_preset() && self.has_setup_code() {
            return Ok(None);
        }
        let (code, is_preset) = if let Some(raw) = clean_explicit {
            let norm = normalize_setup_code(raw);
            if norm.is_empty() {
                anyhow::bail!("--setup-code 必须包含至少一个字母或数字");
            }
            (raw.to_ascii_uppercase(), true)
        } else {
            (generate_setup_code(), false)
        };
        let code_hash = hash_secret_hex(&normalize_setup_code(&code));
        let mut conn = self.conn.lock().map_err(|_| anyhow!("auth db poisoned"))?;
        let tx = conn.transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
        tx.execute(
            "INSERT INTO auth_meta (key, value) VALUES ('setup_code_hash', ?1)
             ON CONFLICT(key) DO UPDATE SET value = excluded.value",
            params![code_hash],
        )?;
        if is_preset {
            tx.execute(
                "INSERT INTO auth_meta (key, value) VALUES ('setup_code_preset', '1')
                 ON CONFLICT(key) DO UPDATE SET value = '1'",
                [],
            )?;
        } else {
            tx.execute("DELETE FROM auth_meta WHERE key = 'setup_code_preset'", [])?;
        }
        tx.commit()?;
        Ok(Some(code))
    }

    pub fn is_setup_code_preset(&self) -> bool {
        let Ok(conn) = self.conn.lock() else {
            return false;
        };
        conn.query_row(
            "SELECT value FROM auth_meta WHERE key = 'setup_code_preset'",
            [],
            |r| r.get::<_, String>(0),
        )
        .optional()
        .ok()
        .flatten()
        .is_some_and(|v| v == "1")
    }

    pub fn has_setup_code(&self) -> bool {
        let Ok(conn) = self.conn.lock() else {
            return false;
        };
        conn.query_row(
            "SELECT value FROM auth_meta WHERE key = 'setup_code_hash'",
            [],
            |r| r.get::<_, String>(0),
        )
        .optional()
        .ok()
        .flatten()
        .is_some_and(|v| !v.is_empty())
    }

    /// 兼容旧版 `--web-password` 启动参数：仅在数据库尚无管理员时以 `username="admin"` 一次性初始化（严格校验密码强度）。
    pub fn seed_admin_if_missing(&self, username: &str, password: &str) -> Result<bool> {
        if self.has_admin() {
            return Ok(false);
        }
        let clean_user = validate_username(username).map_err(|e| anyhow!("{e}"))?;
        validate_password(password).map_err(|e| anyhow!("{e}"))?;
        let hash = hash_password_argon2(password).map_err(|e| anyhow!("{e}"))?;
        let now = now_epoch_ms();
        let conn = self.conn.lock().map_err(|_| anyhow!("auth db poisoned"))?;
        let inserted = conn.execute(
            "INSERT OR IGNORE INTO auth_admin
             (id, username, username_lower, password_hash, totp_enabled, created_at, updated_at)
             VALUES (1, ?1, ?2, ?3, 0, ?4, ?4)",
            params![clean_user, clean_user.to_ascii_lowercase(), hash, now],
        )?;
        if inserted > 0 {
            let _ = conn.execute(
                "DELETE FROM auth_meta WHERE key IN ('setup_code_hash', 'setup_code_preset')",
                [],
            );
            return Ok(true);
        }
        Ok(false)
    }

    /// 首次部署初始化管理员账号（带原子防抢注检查：非回环必须核验一次性 Setup Code）。
    pub fn setup_admin(
        &self,
        username: &str,
        password: &str,
        setup_code: &str,
        require_setup_code: bool,
    ) -> Result<String, AuthStoreError> {
        let clean_user = validate_username(username)?;
        validate_password(password)?;

        // 前置快速拦截（在昂贵 Argon2id 哈希前执行），防止已初始化节点或无效引导码遭受 CPU/RAM 耗尽 DoS
        {
            let conn = self
                .conn
                .lock()
                .map_err(|_| AuthStoreError::Internal("auth db poisoned".to_string()))?;
            let already: Option<i64> = conn
                .query_row("SELECT 1 FROM auth_admin WHERE id = 1", [], |r| r.get(0))
                .optional()
                .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
            if already.is_some() {
                return Err(AuthStoreError::Conflict("管理员账号已初始化，请直接登录".to_string()));
            }
            if require_setup_code {
                verify_setup_code_query(&conn, setup_code)?;
            }
        }

        let hash = hash_password_argon2(password)?;
        let now = now_epoch_ms();

        let mut conn = self
            .conn
            .lock()
            .map_err(|_| AuthStoreError::Internal("auth db poisoned".to_string()))?;
        let tx = conn
            .transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;

        let exists: Option<i64> = tx
            .query_row("SELECT 1 FROM auth_admin WHERE id = 1", [], |r| r.get(0))
            .optional()
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        if exists.is_some() {
            return Err(AuthStoreError::Conflict("管理员账号已初始化，请直接登录".to_string()));
        }

        if require_setup_code {
            verify_setup_code_query(&tx, setup_code)?;
        }

        tx.execute(
            "INSERT INTO auth_admin
             (id, username, username_lower, password_hash, totp_enabled, created_at, updated_at)
             VALUES (1, ?1, ?2, ?3, 0, ?4, ?4)",
            params![clean_user, clean_user.to_ascii_lowercase(), hash, now],
        )
        .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        tx.execute(
            "DELETE FROM auth_meta WHERE key IN ('setup_code_hash', 'setup_code_preset')",
            [],
        )
        .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        tx.commit()
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        Ok(clean_user)
    }

    /// 校验管理员用户名与密码（恒定耗时，防账号枚举）。
    pub fn verify_admin_credentials(
        &self,
        username: &str,
        password: &str,
    ) -> Result<AdminSummary, AuthStoreError> {
        let user_lower = username.trim().to_ascii_lowercase();
        let row: Option<(String, String, String, i64)> = {
            let conn = self
                .conn
                .lock()
                .map_err(|_| AuthStoreError::Internal("auth db poisoned".to_string()))?;
            conn.query_row(
                "SELECT username, username_lower, password_hash, totp_enabled FROM auth_admin WHERE id = 1",
                [],
                |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
            )
            .optional()
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?
        };

        let Some((stored_name, stored_lower, stored_hash, totp_enabled)) = row else {
            verify_dummy_argon2(password);
            return Err(AuthStoreError::Unauthorized("用户名或密码不正确".to_string()));
        };

        let user_ok = !user_lower.is_empty() && constant_time_digest_eq(&stored_lower, &user_lower);
        let pwd_ok = verify_password_argon2(&stored_hash, password);
        if !(user_ok && pwd_ok) {
            return Err(AuthStoreError::Unauthorized("用户名或密码不正确".to_string()));
        }
        Ok(AdminSummary {
            username: stored_name,
            totp_enabled: totp_enabled != 0,
        })
    }

    pub fn verify_current_password(&self, password: &str) -> Result<bool, AuthStoreError> {
        let stored_hash: Option<String> = {
            let conn = self
                .conn
                .lock()
                .map_err(|_| AuthStoreError::Internal("auth db poisoned".to_string()))?;
            conn.query_row(
                "SELECT password_hash FROM auth_admin WHERE id = 1",
                [],
                |r| r.get(0),
            )
            .optional()
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?
        };
        let Some(hash) = stored_hash else {
            verify_dummy_argon2(password);
            return Ok(false);
        };
        Ok(verify_password_argon2(&hash, password))
    }

    pub fn change_password(
        &self,
        current_password: &str,
        new_password: &str,
        keep_session_id: Option<&str>,
        revoke_other_sessions: bool,
    ) -> Result<(), AuthStoreError> {
        if !self.verify_current_password(current_password)? {
            return Err(AuthStoreError::Unauthorized("当前密码不正确".to_string()));
        }
        validate_password(new_password)?;
        let next_hash = hash_password_argon2(new_password)?;
        let now = now_epoch_ms();
        let mut conn = self
            .conn
            .lock()
            .map_err(|_| AuthStoreError::Internal("auth db poisoned".to_string()))?;
        let tx = conn
            .transaction()
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        tx.execute(
            "UPDATE auth_admin SET password_hash = ?1, updated_at = ?2 WHERE id = 1",
            params![next_hash, now],
        )
        .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        // 改密后一律作废进行中的两步登录挑战，防止旧密码一步挑战在 5 分钟内继续完成登录
        tx.execute("DELETE FROM auth_totp_challenges", [])
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        if revoke_other_sessions {
            if let Some(keep_id) = keep_session_id {
                tx.execute(
                    "UPDATE auth_sessions SET revoked_at = ?1 WHERE revoked_at IS NULL AND id != ?2",
                    params![now, keep_id],
                )
                .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
            } else {
                tx.execute(
                    "UPDATE auth_sessions SET revoked_at = ?1 WHERE revoked_at IS NULL",
                    params![now],
                )
                .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
            }
        }
        tx.commit()
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        Ok(())
    }

    /// 创建持久化会话，仅将 `token_hash` 落库并返回 `(session_id, raw_token, expires_at_ms)`。
    pub fn create_session(
        &self,
        label: &str,
        user_agent: &str,
        ip_addr: &str,
        ttl_secs: u64,
    ) -> Result<(String, String, i64), AuthStoreError> {
        let raw_token = generate_random_b64(32);
        let token_hash = hash_secret_hex(&raw_token);
        let session_id = format!("sess_{}", Uuid::new_v4().simple());
        let now = now_epoch_ms();
        let expires_at = now.saturating_add((ttl_secs as i64).saturating_mul(1000));
        let clean_ip = truncate_chars(ip_addr.trim(), 96);
        let clean_ip = if clean_ip.is_empty() {
            "unknown".to_string()
        } else {
            clean_ip
        };
        let clean_ua = truncate_chars(user_agent.trim(), 240);
        let clean_label = truncate_chars(label.trim(), 96);
        let clean_label = if clean_label.is_empty() {
            derive_session_label(&clean_ua)
        } else {
            clean_label
        };

        let mut conn = self
            .conn
            .lock()
            .map_err(|_| AuthStoreError::Internal("auth db poisoned".to_string()))?;
        let tx = conn
            .transaction()
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        tx.execute(
            "DELETE FROM auth_sessions WHERE expires_at <= ?1 OR (revoked_at IS NOT NULL AND revoked_at < ?2)",
            params![now, now - 7 * 24 * 3600 * 1000],
        )
        .map_err(|e| AuthStoreError::Internal(e.to_string()))?;

        // 单 IP 会话封顶：淘汰本 IP 最旧会话，避免洪水刷爆踢掉合法设备
        let ip_ids: Vec<String> = {
            let mut stmt = tx
                .prepare(
                    "SELECT id FROM auth_sessions WHERE revoked_at IS NULL AND ip_addr = ?1 ORDER BY created_at ASC",
                )
                .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
            let collected: Vec<String> = stmt
                .query_map(params![clean_ip], |r| r.get::<_, String>(0))
                .map_err(|e| AuthStoreError::Internal(e.to_string()))?
                .filter_map(Result::ok)
                .collect();
            collected
        };
        if ip_ids.len() >= MAX_SESSIONS_PER_IP {
            let drop_count = ip_ids.len() + 1 - MAX_SESSIONS_PER_IP;
            for old_id in ip_ids.into_iter().take(drop_count) {
                let _ = tx.execute(
                    "UPDATE auth_sessions SET revoked_at = ?1 WHERE id = ?2",
                    params![now, old_id],
                );
            }
        }

        let total_active: i64 = tx
            .query_row(
                "SELECT COUNT(*) FROM auth_sessions WHERE revoked_at IS NULL AND expires_at > ?1",
                params![now],
                |r| r.get(0),
            )
            .unwrap_or(0);
        if total_active as usize >= MAX_PERSISTED_SESSIONS {
            if let Ok(Some(victim_id)) = tx
                .query_row(
                    "SELECT id FROM auth_sessions WHERE revoked_at IS NULL ORDER BY last_seen_at ASC LIMIT 1",
                    [],
                    |r| r.get::<_, String>(0),
                )
                .optional()
            {
                let _ = tx.execute(
                    "UPDATE auth_sessions SET revoked_at = ?1 WHERE id = ?2",
                    params![now, victim_id],
                );
            }
        }

        tx.execute(
            "INSERT INTO auth_sessions
             (id, token_hash, label, user_agent, ip_addr, created_at, last_seen_at, expires_at, revoked_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?6, ?7, NULL)",
            params![session_id, token_hash, clean_label, clean_ua, clean_ip, now, expires_at],
        )
        .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        tx.commit()
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;

        Ok((session_id, raw_token, expires_at))
    }

    pub fn validate_session(&self, raw_token: &str) -> Option<ValidatedSession> {
        let trimmed = raw_token.trim();
        if trimmed.is_empty() {
            return None;
        }
        let token_hash = hash_secret_hex(trimmed);
        let now = now_epoch_ms();
        let conn = self.conn.lock().ok()?;
        let row: Option<(String, i64, i64)> = conn
            .query_row(
                "SELECT id, last_seen_at, expires_at FROM auth_sessions
                 WHERE token_hash = ?1 AND revoked_at IS NULL AND expires_at > ?2",
                params![token_hash, now],
                |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
            )
            .optional()
            .ok()
            .flatten();
        let (session_id, last_seen_at, expires_at) = row?;
        let username: String = conn
            .query_row("SELECT username FROM auth_admin WHERE id = 1", [], |r| r.get(0))
            .optional()
            .ok()
            .flatten()?;
        if now.saturating_sub(last_seen_at) >= LAST_SEEN_THROTTLE_MS {
            let _ = conn.execute(
                "UPDATE auth_sessions SET last_seen_at = ?1 WHERE id = ?2",
                params![now, session_id],
            );
        }
        Some(ValidatedSession {
            session_id,
            username,
            expires_at,
        })
    }

    pub fn list_sessions(&self, current_session_id: Option<&str>) -> Vec<AuthSessionItemDto> {
        let now = now_epoch_ms();
        let Ok(conn) = self.conn.lock() else {
            return Vec::new();
        };
        let Ok(mut stmt) = conn.prepare(
            "SELECT id, label, user_agent, ip_addr, created_at, last_seen_at, expires_at
             FROM auth_sessions
             WHERE revoked_at IS NULL AND expires_at > ?1
             ORDER BY last_seen_at DESC",
        ) else {
            return Vec::new();
        };
        stmt.query_map(params![now], |r| {
            let id: String = r.get(0)?;
            Ok(AuthSessionItemDto {
                current: current_session_id == Some(id.as_str()),
                id,
                label: r.get(1)?,
                user_agent: r.get(2)?,
                ip_addr: r.get(3)?,
                created_at: r.get(4)?,
                last_seen_at: r.get(5)?,
                expires_at: r.get(6)?,
            })
        })
        .ok()
        .map(|rows| rows.filter_map(Result::ok).collect())
        .unwrap_or_default()
    }

    pub fn revoke_session_by_token(&self, raw_token: &str) -> Result<(), AuthStoreError> {
        let trimmed = raw_token.trim();
        if trimmed.is_empty() {
            return Ok(());
        }
        let token_hash = hash_secret_hex(trimmed);
        let now = now_epoch_ms();
        let conn = self
            .conn
            .lock()
            .map_err(|_| AuthStoreError::Internal("auth db poisoned".to_string()))?;
        conn.execute(
            "UPDATE auth_sessions SET revoked_at = ?1 WHERE token_hash = ?2 AND revoked_at IS NULL",
            params![now, token_hash],
        )
        .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        Ok(())
    }

    pub fn revoke_session_by_id(&self, id: &str) -> Result<bool, AuthStoreError> {
        let now = now_epoch_ms();
        let conn = self
            .conn
            .lock()
            .map_err(|_| AuthStoreError::Internal("auth db poisoned".to_string()))?;
        let n = conn
            .execute(
                "UPDATE auth_sessions SET revoked_at = ?1 WHERE id = ?2 AND revoked_at IS NULL",
                params![now, id.trim()],
            )
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        Ok(n > 0)
    }

    pub fn revoke_all_sessions(&self, keep_id: Option<&str>) -> Result<(), AuthStoreError> {
        let now = now_epoch_ms();
        let conn = self
            .conn
            .lock()
            .map_err(|_| AuthStoreError::Internal("auth db poisoned".to_string()))?;
        if let Some(keep) = keep_id {
            conn.execute(
                "UPDATE auth_sessions SET revoked_at = ?1 WHERE revoked_at IS NULL AND id != ?2",
                params![now, keep],
            )
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        } else {
            conn.execute(
                "UPDATE auth_sessions SET revoked_at = ?1 WHERE revoked_at IS NULL",
                params![now],
            )
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        }
        Ok(())
    }
}

fn verify_setup_code_query(
    conn: &rusqlite::Connection,
    setup_code: &str,
) -> Result<(), AuthStoreError> {
    let stored_hash: Option<String> = conn
        .query_row(
            "SELECT value FROM auth_meta WHERE key = 'setup_code_hash'",
            [],
            |r| r.get(0),
        )
        .optional()
        .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
    let Some(expected_hash) = stored_hash.filter(|s| !s.is_empty()) else {
        return Err(AuthStoreError::Forbidden(
            "服务端未开启首次初始化引导码，请在服务器本机或重启查看引导码".to_string(),
        ));
    };
    let normalized = normalize_setup_code(setup_code);
    if normalized.is_empty()
        || !constant_time_digest_eq(&expected_hash, &hash_secret_hex(&normalized))
    {
        return Err(AuthStoreError::Forbidden(
            "首次初始化引导码不正确，请查看服务端启动终端输出".to_string(),
        ));
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn oobe_setup_code_argon2_sessions_and_hashed_pat_lifecycle() {
        let dir = std::env::temp_dir().join(format!("mio-auth-store-{}", Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db_path = dir.join("auth.db");
        let store = AuthStore::open(&db_path, ApiKeyCipher::in_memory()).unwrap();

        assert!(!store.has_admin());
        let code = store.ensure_setup_code(None).unwrap().expect("setup code");
        assert!(code.starts_with("MIO-"));

        // 错误 Setup Code 必被 403 拦截
        let err = store
            .setup_admin("mine", "StrongPass!2026", "MIO-0000-0000", true)
            .unwrap_err();
        assert!(matches!(err, AuthStoreError::Forbidden(_)));

        // 正确 Setup Code（忽略连字符与大小写）初始化成功，且二次初始化被 409 拦截
        let ok_user = store
            .setup_admin("mine", "StrongPass!2026", &code.to_lowercase(), true)
            .unwrap();
        assert_eq!(ok_user, "mine");
        assert!(matches!(
            store.setup_admin("other", "StrongPass!2026", &code, false),
            Err(AuthStoreError::Conflict(_))
        ));

        // 验证登录（大小写不敏感用户名 + Argon2id 慢哈希）
        let verified = store
            .verify_admin_credentials("MINE", "StrongPass!2026")
            .unwrap();
        assert_eq!(verified.username, "mine");
        assert!(store.verify_admin_credentials("mine", "WrongPass!").is_err());

        // 创建持久化会话 & 重开 auth.db 后仍然有效
        let (sid, raw_sess, _) = store
            .create_session("Test Browser", "Mozilla/5.0 Chrome/130", "10.0.0.5", 3600)
            .unwrap();
        let pat = store.create_api_token("我的主力手机", None).unwrap();
        assert!(pat.token.starts_with("mio_pat_"));

        let reopened = AuthStore::open(&db_path, ApiKeyCipher::in_memory()).unwrap();
        let validated = reopened
            .validate_session(&raw_sess)
            .expect("persisted session survives restart");
        assert_eq!(validated.session_id, sid);
        assert_eq!(validated.username, "mine");

        // 库内严禁保存明文 PAT 与明文会话
        let raw_db_bytes = std::fs::read(&db_path).unwrap();
        let raw_db_text = String::from_utf8_lossy(&raw_db_bytes);
        assert!(!raw_db_text.contains(&pat.token));
        assert!(!raw_db_text.contains(&raw_sess));
        assert!(!raw_db_text.contains("StrongPass!2026"));

        // 校验与吊销 PAT
        let (tok_id, tok_name) = reopened.verify_api_token(&pat.token).expect("valid PAT");
        assert_eq!(tok_id, pat.item.id);
        assert_eq!(tok_name, "我的主力手机");
        assert!(reopened.revoke_api_token(&tok_id).unwrap());
        assert!(reopened.verify_api_token(&pat.token).is_none());

        // 改密并吊销会话
        reopened
            .change_password("StrongPass!2026", "NewStrongPass!99", None, true)
            .unwrap();
        assert!(reopened.validate_session(&raw_sess).is_none());
        assert!(reopened
            .verify_admin_credentials("mine", "NewStrongPass!99")
            .is_ok());

        let _ = std::fs::remove_dir_all(&dir);
    }
}
