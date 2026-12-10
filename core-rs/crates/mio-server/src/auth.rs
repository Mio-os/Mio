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
        if raw.len() < 7 || !raw[..7].eq_ignore_ascii_case("Bearer ") {
            return false;
        }
        let provided = raw[7..].trim();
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
}
