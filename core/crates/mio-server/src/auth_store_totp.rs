//! `AuthStore` 阶段三 TOTP 二步验证（RFC 6238）、8 组一次性恢复码、5 分钟两步登录挑战与本机 CLI 应急解救实现。

use crate::auth::hash_secret_hex;
use crate::auth_store::{AuthStore, AuthStoreError};
use crate::auth_store_tokens::{generate_random_b64, normalize_setup_code, truncate_chars};
use crate::event_bus::now_epoch_ms;
use crate::totp::{
    build_otpauth_uri, decode_totp_secret, encode_qr_matrix, generate_recovery_codes,
    generate_totp_secret, normalize_recovery_code, verify_totp_code,
};
use anyhow::{anyhow, Result};
use mio_model::{
    AuthRecoveryCodesResponseDto, AuthTotpEnableResponseDto, AuthTotpSetupResponseDto,
};
use rusqlite::{params, OptionalExtension, Transaction, TransactionBehavior};
use uuid::Uuid;

const TOTP_CHALLENGE_TTL_MS: i64 = 5 * 60 * 1000;
const MAX_TOTP_CHALLENGE_ATTEMPTS: i64 = 5;
const MAX_ACTIVE_CHALLENGES: usize = 64;

#[derive(Debug, Clone)]
pub struct CompletedTotpChallenge {
    pub username: String,
    pub ip_addr: String,
    pub user_agent: String,
    pub remember: bool,
    pub is_scoped_admin: bool,
    pub used_recovery_code: bool,
}

impl AuthStore {
    /// 第一步绑定 TOTP：校验当前管理员密码 + 拒绝在已启用 2FA 时直接覆写（防会话劫持绕过旧验证器）。
    pub fn begin_totp_setup(
        &self,
        current_password: &str,
    ) -> Result<AuthTotpSetupResponseDto, AuthStoreError> {
        if !self.verify_current_password(current_password)? {
            return Err(AuthStoreError::Unauthorized(
                "当前管理员密码不正确，拒绝开启二步验证绑定".to_string(),
            ));
        }
        let summary = self
            .admin_summary()
            .ok_or_else(|| AuthStoreError::Conflict("尚未初始化管理员账号".to_string()))?;
        if summary.totp_enabled {
            return Err(AuthStoreError::Conflict(
                "二步验证已开启，请先停用现有验证器后再重新绑定".to_string(),
            ));
        }
        let (_raw, secret_b32) = generate_totp_secret();
        let encrypted = self
            .cipher
            .try_encrypt(&secret_b32)
            .map_err(|e| AuthStoreError::Internal(format!("加密 TOTP 密钥失败: {e}")))?;
        let otpauth_uri = build_otpauth_uri("Mio", &summary.username, &secret_b32);
        let (qr_size, qr_modules) =
            encode_qr_matrix(&otpauth_uri).map_err(AuthStoreError::Internal)?;

        let now = now_epoch_ms();
        let conn = self
            .conn
            .lock()
            .map_err(|_| AuthStoreError::Internal("auth db poisoned".to_string()))?;
        let updated = conn
            .execute(
                "UPDATE auth_admin SET totp_pending_secret_enc = ?1, updated_at = ?2
                 WHERE id = 1 AND totp_enabled = 0",
                params![encrypted, now],
            )
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        if updated == 0 {
            return Err(AuthStoreError::Conflict(
                "二步验证已开启，请先停用现有验证器后再重新绑定".to_string(),
            ));
        }

        Ok(AuthTotpSetupResponseDto {
            secret_base32: secret_b32,
            otpauth_uri,
            qr_size,
            qr_modules,
        })
    }

    /// 第二步激活 TOTP：校验验证器 6 位动态码 → 在 `IMMEDIATE` 事务内原子启用（强检 `totp_enabled = 0`）并生成 8 个一次性应急恢复码。
    pub fn enable_totp(&self, code: &str) -> Result<AuthTotpEnableResponseDto, AuthStoreError> {
        let now_ms = now_epoch_ms();
        let now_secs = (now_ms.max(0) / 1000) as u64;
        let mut conn = self
            .conn
            .lock()
            .map_err(|_| AuthStoreError::Internal("auth db poisoned".to_string()))?;
        let tx = conn
            .transaction_with_behavior(TransactionBehavior::Immediate)
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        let row: Option<(i64, Option<String>)> = tx
            .query_row(
                "SELECT totp_enabled, totp_pending_secret_enc FROM auth_admin WHERE id = 1",
                [],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .optional()
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        let Some((enabled, pending_enc)) = row else {
            return Err(AuthStoreError::Conflict("尚未初始化管理员账号".to_string()));
        };
        if enabled != 0 {
            return Err(AuthStoreError::Conflict(
                "二步验证已开启，请先停用现有验证器后再重新绑定".to_string(),
            ));
        }
        let Some(pending_enc) = pending_enc.filter(|s| !s.trim().is_empty()) else {
            return Err(AuthStoreError::BadRequest(
                "尚未生成二步验证绑定二维码，请先点击「开启二步验证」".to_string(),
            ));
        };
        let plain_b32 = self.cipher.decrypt(&pending_enc);
        let secret_bytes = decode_totp_secret(&plain_b32)
            .ok_or_else(|| AuthStoreError::Internal("待绑定 TOTP 密钥解密失败".to_string()))?;
        let Some(matched_step) = verify_totp_code(&secret_bytes, code, now_secs, None) else {
            return Err(AuthStoreError::Unauthorized(
                "6 位动态码不正确，请确认手机与服务器时间已同步后重试".to_string(),
            ));
        };

        let recovery_codes = generate_recovery_codes();
        let changed = tx
            .execute(
                "UPDATE auth_admin
                 SET totp_enabled = 1,
                     totp_secret_enc = totp_pending_secret_enc,
                     totp_pending_secret_enc = NULL,
                     totp_last_step = ?1,
                     updated_at = ?2
                 WHERE id = 1 AND totp_enabled = 0",
                params![matched_step, now_ms],
            )
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        if changed == 0 {
            return Err(AuthStoreError::Conflict("二步验证已开启".to_string()));
        }
        replace_recovery_codes_tx(&tx, &recovery_codes, now_ms)?;
        tx.commit()
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;

        Ok(AuthTotpEnableResponseDto {
            ok: true,
            recovery_codes,
        })
    }

    /// 停用二步验证：校验密码后在单一 `IMMEDIATE` 事务内原子验证动态码/恢复码并清空密文与恢复码。
    pub fn disable_totp(
        &self,
        current_password: &str,
        code: &str,
    ) -> Result<(), AuthStoreError> {
        if !self.verify_current_password(current_password)? {
            return Err(AuthStoreError::Unauthorized(
                "当前管理员密码不正确".to_string(),
            ));
        }
        let now_ms = now_epoch_ms();
        let mut conn = self
            .conn
            .lock()
            .map_err(|_| AuthStoreError::Internal("auth db poisoned".to_string()))?;
        let tx = conn
            .transaction_with_behavior(TransactionBehavior::Immediate)
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        let _ = verify_totp_or_recovery_tx(&tx, &self.cipher, code, true, now_ms)?;
        tx.execute(
            "UPDATE auth_admin
             SET totp_enabled = 0,
                 totp_secret_enc = NULL,
                 totp_pending_secret_enc = NULL,
                 totp_last_step = NULL,
                 updated_at = ?1
             WHERE id = 1",
            params![now_ms],
        )
        .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        tx.execute("DELETE FROM auth_recovery_codes", [])
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        tx.execute("DELETE FROM auth_totp_challenges", [])
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        tx.commit()
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        Ok(())
    }

    /// 重置 8 个应急恢复码：在单一 `IMMEDIATE` 事务内校验当前 6 位验证器动态码（禁止旧恢复码再生）并原子替换。
    pub fn regenerate_recovery_codes(
        &self,
        current_password: &str,
        totp_code: &str,
    ) -> Result<AuthRecoveryCodesResponseDto, AuthStoreError> {
        if !self.verify_current_password(current_password)? {
            return Err(AuthStoreError::Unauthorized(
                "当前管理员密码不正确".to_string(),
            ));
        }
        let now_ms = now_epoch_ms();
        let recovery_codes = generate_recovery_codes();
        let mut conn = self
            .conn
            .lock()
            .map_err(|_| AuthStoreError::Internal("auth db poisoned".to_string()))?;
        let tx = conn
            .transaction_with_behavior(TransactionBehavior::Immediate)
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        let _ = verify_totp_or_recovery_tx(&tx, &self.cipher, totp_code, false, now_ms)?;
        replace_recovery_codes_tx(&tx, &recovery_codes, now_ms)?;
        tx.commit()
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        Ok(AuthRecoveryCodesResponseDto {
            ok: true,
            remaining: recovery_codes.len(),
            recovery_codes,
        })
    }

    pub fn totp_status(&self) -> AuthRecoveryCodesResponseDto {
        let enabled = self.admin_summary().is_some_and(|a| a.totp_enabled);
        let remaining = self.remaining_recovery_codes();
        AuthRecoveryCodesResponseDto {
            ok: enabled,
            remaining,
            recovery_codes: Vec::new(),
        }
    }

    pub fn remaining_recovery_codes(&self) -> usize {
        let Ok(conn) = self.conn.lock() else {
            return 0;
        };
        conn.query_row(
            "SELECT COUNT(*) FROM auth_recovery_codes WHERE used_at IS NULL",
            [],
            |r| r.get::<_, i64>(0),
        )
        .unwrap_or(0)
        .max(0) as usize
    }

    // ── Two-Step Login Challenge Lifecycle (5 min TTL, max 5 attempts, atomic IMMEDIATE tx) ──

    pub fn create_totp_challenge(
        &self,
        ip_addr: &str,
        user_agent: &str,
        remember: bool,
        is_scoped_admin: bool,
    ) -> Result<String, AuthStoreError> {
        let now = now_epoch_ms();
        let expires_at = now.saturating_add(TOTP_CHALLENGE_TTL_MS);
        let raw_token = format!("mio_chal_{}", generate_random_b64(32));
        let challenge_hash = hash_secret_hex(&raw_token);
        let id = format!("chal_{}", Uuid::new_v4().simple());
        let ip = truncate_chars(ip_addr.trim(), 96);
        let ua = truncate_chars(user_agent.trim(), 256);

        let mut conn = self
            .conn
            .lock()
            .map_err(|_| AuthStoreError::Internal("auth db poisoned".to_string()))?;
        let tx = conn
            .transaction_with_behavior(TransactionBehavior::Immediate)
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        tx.execute(
            "DELETE FROM auth_totp_challenges WHERE expires_at <= ?1",
            params![now],
        )
        .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        let old_ids: Vec<String> = {
            let mut stmt = tx
                .prepare("SELECT id FROM auth_totp_challenges ORDER BY created_at DESC LIMIT -1 OFFSET ?1")
                .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
            let collected: Vec<String> = stmt
                .query_map(params![(MAX_ACTIVE_CHALLENGES - 1) as i64], |r| r.get(0))
                .map_err(|e| AuthStoreError::Internal(e.to_string()))?
                .filter_map(Result::ok)
                .collect();
            collected
        };
        for old_id in old_ids {
            tx.execute("DELETE FROM auth_totp_challenges WHERE id = ?1", params![old_id])
                .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        }
        tx.execute(
            "INSERT INTO auth_totp_challenges
             (id, challenge_hash, ip_addr, user_agent, remember, is_scoped_admin, attempts, created_at, expires_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, 0, ?7, ?8)",
            params![
                id,
                challenge_hash,
                ip,
                ua,
                i64::from(remember),
                i64::from(is_scoped_admin),
                now,
                expires_at
            ],
        )
        .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        tx.commit()
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        Ok(raw_token)
    }

    /// 原子核销两步登录挑战（单 `IMMEDIATE` 事务内完成查询、失败计数递增、动态码/恢复码校验与挑战删除，杜绝并发双消费）。
    pub fn consume_totp_challenge(
        &self,
        raw_challenge: &str,
        code: &str,
    ) -> Result<CompletedTotpChallenge, AuthStoreError> {
        let trimmed = raw_challenge.trim();
        if trimmed.is_empty() {
            return Err(AuthStoreError::BadRequest("缺少二步验证挑战令牌".to_string()));
        }
        let now = now_epoch_ms();
        let challenge_hash = hash_secret_hex(trimmed);

        let mut conn = self
            .conn
            .lock()
            .map_err(|_| AuthStoreError::Internal("auth db poisoned".to_string()))?;
        let tx = conn
            .transaction_with_behavior(TransactionBehavior::Immediate)
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        tx.execute(
            "DELETE FROM auth_totp_challenges WHERE expires_at <= ?1",
            params![now],
        )
        .map_err(|e| AuthStoreError::Internal(e.to_string()))?;

        let row: Option<(String, String, String, bool, bool, i64)> = tx
            .query_row(
                "SELECT id, ip_addr, user_agent, remember, is_scoped_admin, attempts
                 FROM auth_totp_challenges
                 WHERE challenge_hash = ?1 AND expires_at > ?2",
                params![challenge_hash, now],
                |r| {
                    Ok((
                        r.get::<_, String>(0)?,
                        r.get::<_, String>(1)?,
                        r.get::<_, String>(2)?,
                        r.get::<_, i64>(3)? != 0,
                        r.get::<_, i64>(4)? != 0,
                        r.get::<_, i64>(5)?,
                    ))
                },
            )
            .optional()
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        let Some((chal_id, ip_addr, user_agent, remember, is_scoped_admin, attempts)) = row else {
            tx.commit()
                .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
            return Err(AuthStoreError::Unauthorized(
                "二步验证已超时失效，请返回重新输入账号密码".to_string(),
            ));
        };
        if attempts >= MAX_TOTP_CHALLENGE_ATTEMPTS {
            tx.execute(
                "DELETE FROM auth_totp_challenges WHERE id = ?1",
                params![chal_id],
            )
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
            tx.commit()
                .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
            return Err(AuthStoreError::Unauthorized(
                "二步验证失败次数过多，请重新输入账号密码".to_string(),
            ));
        }

        match verify_totp_or_recovery_tx(&tx, &self.cipher, code, true, now) {
            Ok(used_recovery_code) => {
                let deleted = tx
                    .execute(
                        "DELETE FROM auth_totp_challenges WHERE id = ?1",
                        params![chal_id],
                    )
                    .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
                if deleted != 1 {
                    return Err(AuthStoreError::Unauthorized(
                        "二步验证挑战已被使用或失效，请重新登录".to_string(),
                    ));
                }
                let username: String = tx
                    .query_row("SELECT username FROM auth_admin WHERE id = 1", [], |r| r.get(0))
                    .optional()
                    .map_err(|e| AuthStoreError::Internal(e.to_string()))?
                    .ok_or_else(|| AuthStoreError::Unauthorized("管理员账号不存在".to_string()))?;
                tx.commit()
                    .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
                Ok(CompletedTotpChallenge {
                    username,
                    ip_addr,
                    user_agent,
                    remember,
                    is_scoped_admin,
                    used_recovery_code,
                })
            }
            Err(err) => {
                if attempts + 1 >= MAX_TOTP_CHALLENGE_ATTEMPTS {
                    tx.execute(
                        "DELETE FROM auth_totp_challenges WHERE id = ?1",
                        params![chal_id],
                    )
                    .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
                } else {
                    tx.execute(
                        "UPDATE auth_totp_challenges SET attempts = attempts + 1 WHERE id = ?1",
                        params![chal_id],
                    )
                    .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
                }
                tx.commit()
                    .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
                Err(err)
            }
        }
    }

    // ── Local CLI Rescue Commands (`--reset-2fa` & `--reset-admin`) ───────────

    /// 本机运维解救：`--reset-2fa`，清除 TOTP 密钥、防重放步长与恢复码（不删除管理员账号与 API 令牌）。
    pub fn cli_reset_2fa(&self) -> Result<bool> {
        let now = now_epoch_ms();
        let mut conn = self.conn.lock().map_err(|_| anyhow!("auth db poisoned"))?;
        let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        let updated = tx.execute(
            "UPDATE auth_admin
             SET totp_enabled = 0,
                 totp_secret_enc = NULL,
                 totp_pending_secret_enc = NULL,
                 totp_last_step = NULL,
                 updated_at = ?1
             WHERE id = 1",
            params![now],
        )?;
        tx.execute("DELETE FROM auth_recovery_codes", [])?;
        tx.execute("DELETE FROM auth_totp_challenges", [])?;
        tx.commit()?;
        Ok(updated > 0)
    }

    /// 本机运维解救：`--reset-admin`，删除管理员账号并强制下线全部网页会话。
    /// 若传入 `explicit_setup_code`，先校验再在同一事务内原子写入预置引导码（杜绝非法参数先清库后报错）；
    /// 否则清空旧引导码哈希，由下次启动时生成并打印有效引导码。
    pub fn cli_reset_admin(&self, explicit_setup_code: Option<&str>) -> Result<Option<String>> {
        let prepared_setup = if let Some(raw) = explicit_setup_code.map(str::trim).filter(|s| !s.is_empty()) {
            let norm = normalize_setup_code(raw);
            if norm.is_empty() {
                return Err(anyhow!("--setup-code 必须包含至少一个字母或数字"));
            }
            Some((raw.to_string(), hash_secret_hex(&norm)))
        } else {
            None
        };
        let now = now_epoch_ms();
        let mut conn = self.conn.lock().map_err(|_| anyhow!("auth db poisoned"))?;
        let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        tx.execute("DELETE FROM auth_admin", [])?;
        tx.execute(
            "UPDATE auth_sessions SET revoked_at = ?1 WHERE revoked_at IS NULL",
            params![now],
        )?;
        tx.execute("DELETE FROM auth_recovery_codes", [])?;
        tx.execute("DELETE FROM auth_totp_challenges", [])?;
        tx.execute(
            "DELETE FROM auth_meta WHERE key IN ('setup_code_hash', 'setup_code_preset')",
            [],
        )?;
        if let Some((_, ref hash)) = prepared_setup {
            tx.execute(
                "INSERT INTO auth_meta (key, value) VALUES ('setup_code_hash', ?1)
                 ON CONFLICT(key) DO UPDATE SET value = excluded.value",
                params![hash],
            )?;
            tx.execute(
                "INSERT INTO auth_meta (key, value) VALUES ('setup_code_preset', '1')
                 ON CONFLICT(key) DO UPDATE SET value = '1'",
                [],
            )?;
        }
        tx.commit()?;
        Ok(prepared_setup.map(|(raw, _)| raw))
    }
}

fn replace_recovery_codes_tx(
    tx: &Transaction<'_>,
    recovery_codes: &[String],
    now_ms: i64,
) -> Result<(), AuthStoreError> {
    tx.execute("DELETE FROM auth_recovery_codes", [])
        .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
    for raw in recovery_codes {
        let id = format!("rc_{}", Uuid::new_v4().simple());
        let hash = hash_secret_hex(&normalize_recovery_code(raw));
        tx.execute(
            "INSERT INTO auth_recovery_codes (id, code_hash, used_at, created_at)
             VALUES (?1, ?2, NULL, ?3)",
            params![id, hash, now_ms],
        )
        .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
    }
    Ok(())
}

fn verify_totp_or_recovery_tx(
    tx: &Transaction<'_>,
    cipher: &mio_db::ApiKeyCipher,
    code: &str,
    allow_recovery: bool,
    now_ms: i64,
) -> Result<bool, AuthStoreError> {
    let now_secs = (now_ms.max(0) / 1000) as u64;
    let row: Option<(i64, Option<String>, Option<i64>)> = tx
        .query_row(
            "SELECT totp_enabled, totp_secret_enc, totp_last_step FROM auth_admin WHERE id = 1",
            [],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
        )
        .optional()
        .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
    let Some((enabled, Some(secret_enc), last_step)) = row else {
        return Err(AuthStoreError::BadRequest("当前未启用二步验证".to_string()));
    };
    if enabled == 0 || secret_enc.trim().is_empty() {
        return Err(AuthStoreError::BadRequest("当前未启用二步验证".to_string()));
    }

    let plain_b32 = cipher.decrypt(&secret_enc);
    let secret_bytes = decode_totp_secret(&plain_b32)
        .ok_or_else(|| AuthStoreError::Internal("TOTP 密钥解密失败".to_string()))?;

    if let Some(matched_step) = verify_totp_code(&secret_bytes, code, now_secs, last_step) {
        let updated = tx
            .execute(
                "UPDATE auth_admin
                 SET totp_last_step = ?1, updated_at = ?2
                 WHERE id = 1 AND (totp_last_step IS NULL OR totp_last_step < ?1)",
                params![matched_step, now_ms],
            )
            .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
        if updated == 1 {
            return Ok(false);
        }
    }

    if allow_recovery {
        let norm = normalize_recovery_code(code);
        if norm.len() >= 8 {
            let code_hash = hash_secret_hex(&norm);
            let consumed = tx
                .execute(
                    "UPDATE auth_recovery_codes SET used_at = ?1 WHERE code_hash = ?2 AND used_at IS NULL",
                    params![now_ms, code_hash],
                )
                .map_err(|e| AuthStoreError::Internal(e.to_string()))?;
            if consumed == 1 {
                return Ok(true);
            }
        }
    }

    Err(AuthStoreError::Unauthorized(if allow_recovery {
        "动态码或应急恢复码无效（同一 30 秒动态码不可重复使用）".to_string()
    } else {
        "6 位身份验证器动态码无效（同一 30 秒内不可重复使用）".to_string()
    }))
}
