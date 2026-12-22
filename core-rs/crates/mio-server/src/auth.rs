use sha2::{Digest, Sha256};
use subtle::ConstantTimeEq;

/// 对两个口令/令牌先计算定长 SHA-256 摘要再用 `subtle::ConstantTimeEq` 恒定时间比对，彻底消除长度侧信道泄漏。
pub(crate) fn constant_time_digest_eq(expected: &str, actual: &str) -> bool {
    let expected_digest = Sha256::digest(expected.as_bytes());
    let actual_digest = Sha256::digest(actual.as_bytes());
    bool::from(expected_digest.as_slice().ct_eq(actual_digest.as_slice()))
}

/// 将任意高熵令牌/会话值计算为小写十六进制 SHA-256 摘要（数据库只落哈希、绝不落明文）。
pub fn hash_secret_hex(raw: &str) -> String {
    let digest = Sha256::digest(raw.as_bytes());
    let mut out = String::with_capacity(digest.len() * 2);
    for b in digest {
        use std::fmt::Write;
        let _ = write!(&mut out, "{b:02x}");
    }
    out
}

/// UTF-8 字节安全提取 `Authorization: Bearer <token>`（不区分 `Bearer` 大小写，防止多字节非 ASCII 切片 panic）。
pub fn extract_bearer_token(header_value: Option<&str>) -> Option<&str> {
    let raw = header_value?.trim();
    if !raw
        .as_bytes()
        .get(..7)
        .is_some_and(|p| p.eq_ignore_ascii_case(b"Bearer "))
    {
        return None;
    }
    raw.get(7..).map(str::trim).filter(|s| !s.is_empty())
}

/// 已鉴权请求的身份主体（由中间件统一挂载至 `Request::extensions()`，实现三层权限隔离）：
/// - `AdminSession`：经用户名+密码（+可选 TOTP）签发的管理员会话（Cookie 或跨端原生短期安全会话），唯一有权修改密码、管理会话/PAT 与开关 2FA；
/// - `ApiToken`：设备连接用 PAT 或显式 `--token`，仅可调用业务 API，严禁登录 Web 或篡改管理员安全设置（403 `FORBIDDEN`）；
/// - `SidecarToken`：Tauri Sidecar / 本机嵌入式托管内核专属临时令牌；
/// - `OpenLocal`：无密码无令牌的纯本地开放测试模式。
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum RequestPrincipal {
    AdminSession {
        session_id: String,
        username: String,
        via_cookie: bool,
    },
    ApiToken {
        token_id: String,
        name: String,
    },
    SidecarToken,
    OpenLocal,
}

impl RequestPrincipal {
    pub fn kind_str(&self) -> &'static str {
        match self {
            Self::AdminSession { .. } => "admin_session",
            Self::ApiToken { .. } => "api_token",
            Self::SidecarToken => "sidecar",
            Self::OpenLocal => "open_local",
        }
    }

    pub fn is_admin_session(&self) -> bool {
        matches!(self, Self::AdminSession { .. })
    }

    pub fn session_id(&self) -> Option<&str> {
        match self {
            Self::AdminSession { session_id, .. } => Some(session_id.as_str()),
            _ => None,
        }
    }
}

#[derive(Clone)]
pub struct ServerAuth {
    expected_token: String,
}

impl ServerAuth {
    pub fn new(token: impl Into<String>) -> Self {
        Self {
            expected_token: token.into().trim().to_string(),
        }
    }

    pub fn secret_token(&self) -> &str {
        &self.expected_token
    }

    pub fn is_token_required(&self) -> bool {
        !self.expected_token.trim().is_empty()
    }

    pub fn verify_bearer_header(&self, header_value: Option<&str>) -> bool {
        if !self.is_token_required() {
            return true;
        }
        let Some(provided) = extract_bearer_token(header_value) else {
            return false;
        };
        self.constant_time_equals(provided)
    }

    pub fn constant_time_equals(&self, provided: &str) -> bool {
        if !self.is_token_required() {
            return true;
        }
        if provided.is_empty() {
            return false;
        }
        constant_time_digest_eq(&self.expected_token, provided)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn verifies_bearer_token_case_insensitive_prefix() {
        let auth = ServerAuth::new("secret-token");
        assert!(auth.verify_bearer_header(Some("Bearer secret-token")));
        assert!(auth.verify_bearer_header(Some("bearer secret-token")));
        assert!(!auth.verify_bearer_header(Some("Bearer wrong")));
        assert!(!auth.verify_bearer_header(None));
    }

    #[test]
    fn non_ascii_bearer_headers_return_false_without_panicking() {
        let auth = ServerAuth::new("secret-token");
        for mid_char in ["中文测试密钥", "Bearer中文", "你好世界"] {
            assert!(!mid_char.trim().is_char_boundary(7));
            assert!(!auth.verify_bearer_header(Some(mid_char)));
        }
        for bad in [
            "测试Bearer字符串",
            "测试",
            "Bearer ",
            "Bearer   ",
            "Basic secret-token",
            "密钥 secret-token",
        ] {
            assert!(!auth.verify_bearer_header(Some(bad)));
        }
    }
}
