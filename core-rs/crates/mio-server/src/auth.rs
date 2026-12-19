use sha2::{Digest, Sha256};
use subtle::ConstantTimeEq;

/// 对两个口令/令牌先计算定长 SHA-256 摘要再用 `subtle::ConstantTimeEq` 恒定时间比对，彻底消除长度侧信道泄漏。
pub(crate) fn constant_time_digest_eq(expected: &str, actual: &str) -> bool {
    let expected_digest = Sha256::digest(expected.as_bytes());
    let actual_digest = Sha256::digest(actual.as_bytes());
    bool::from(expected_digest.as_slice().ct_eq(actual_digest.as_slice()))
}

#[derive(Clone)]
pub struct ServerAuth {
    expected_token: String,
}

impl ServerAuth {
    pub fn new(token: impl Into<String>) -> Self {
        Self {
            expected_token: token.into(),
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
        let Some(raw) = header_value.map(str::trim) else {
            return false;
        };
        if !raw
            .as_bytes()
            .get(..7)
            .is_some_and(|p| p.eq_ignore_ascii_case(b"Bearer "))
        {
            return false;
        }
        let Some(provided) = raw.get(7..).map(str::trim) else {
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
        // 核心必红反例：字节索引 7 严格落在多字节 UTF-8 字符内部，若回退为 raw[..7] 必 panic
        for mid_char in ["中文测试密钥", "Bearer中文", "你好世界"] {
            assert!(
                !mid_char.trim().is_char_boundary(7),
                "test fixture '{mid_char}' must have non-char-boundary byte index 7"
            );
            assert!(
                !auth.verify_bearer_header(Some(mid_char)),
                "unexpected auth acceptance for '{mid_char}'"
            );
        }
        for bad in [
            "测试Bearer字符串",
            "测试",
            "Bearer ",
            "Bearer   ",
            "Basic secret-token",
            "密钥 secret-token",
        ] {
            assert!(
                !auth.verify_bearer_header(Some(bad)),
                "unexpected auth acceptance for '{bad}'"
            );
        }
    }
}
