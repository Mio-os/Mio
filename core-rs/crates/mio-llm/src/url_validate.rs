//! 统一 HTTP/HTTPS URL 格式校验原语（覆盖 Provider / 图像 / 视频 / 语音 / MCP 端点）。

/// 校验必填 HTTP/HTTPS URL：禁止空串、首尾外空白字符、非 http/https 协议或缺少主机名。
pub fn validate_http_url(raw: &str, label: &str) -> Result<String, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Err(format!("请填写 {label}"));
    }
    if trimmed.chars().any(char::is_whitespace) {
        return Err(format!("{label} 格式无效：不能包含空格或换行"));
    }
    let parsed = reqwest::Url::parse(trimmed).map_err(|_| {
        format!("{label} 格式无效：必须是以 http:// 或 https:// 开头的完整地址")
    })?;
    let scheme = parsed.scheme();
    if scheme != "http" && scheme != "https" {
        return Err(format!(
            "{label} 格式无效：仅支持 http:// 或 https:// 协议（当前为 {scheme}://）"
        ));
    }
    let has_host = parsed
        .host_str()
        .map(str::trim)
        .is_some_and(|h| !h.is_empty());
    if !has_host {
        return Err(format!("{label} 格式无效：缺少有效的主机名"));
    }
    Ok(trimmed.to_string())
}

/// 校验可选 HTTP/HTTPS URL（空串允许走协议默认地址，非空时严格按 `validate_http_url` 校验）。
pub fn validate_optional_http_url(raw: &str, label: &str) -> Result<String, String> {
    if raw.trim().is_empty() {
        return Ok(String::new());
    }
    validate_http_url(raw, label)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn validate_http_url_accepts_valid_boundaries() {
        assert_eq!(
            validate_http_url("  https://api.openai.com/v1  ", "Base URL").unwrap(),
            "https://api.openai.com/v1"
        );
        assert_eq!(
            validate_http_url("http://127.0.0.1:8080/v1", "Base URL").unwrap(),
            "http://127.0.0.1:8080/v1"
        );
        assert_eq!(
            validate_http_url("http://localhost:3100/mcp", "MCP 服务 URL").unwrap(),
            "http://localhost:3100/mcp"
        );
        assert_eq!(
            validate_http_url("http://[::1]:18080/v1", "Base URL").unwrap(),
            "http://[::1]:18080/v1"
        );
        assert_eq!(validate_optional_http_url("   ", "Base URL").unwrap(), "");
        assert_eq!(
            validate_optional_http_url("https://api.deepseek.com/v1", "Base URL").unwrap(),
            "https://api.deepseek.com/v1"
        );
    }

    #[test]
    fn validate_http_url_rejects_malformed_counterexamples() {
        for bad in [
            "",
            "   ",
            "bad-url",
            "not-a-valid-url",
            "not-a-url-at-all",
            "ftp://example.com/v1",
            "ws://127.0.0.1:8080",
            "http://",
            "https://",
            "http://:8080",
            "https://api.openai.com/v1 bad",
            "https://a b.com/v1",
        ] {
            let err = validate_http_url(bad, "Base URL")
                .expect_err(&format!("expected invalid URL for {bad:?}"));
            assert!(
                !err.is_empty(),
                "error message must not be empty for {bad:?}"
            );
        }

        // 可选 URL 对非空非法值同样必须拦截
        let opt_err = validate_optional_http_url("not-a-valid-url", "Base URL")
            .expect_err("optional URL must still reject malformed non-empty URL");
        assert!(opt_err.contains("Base URL 格式无效"));
    }
}
