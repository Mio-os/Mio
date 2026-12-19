use subtle::ConstantTimeEq;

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
        let expected = self.expected_token.as_bytes();
        let actual = provided.as_bytes();
        expected.len() == actual.len() && bool::from(expected.ct_eq(actual))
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
