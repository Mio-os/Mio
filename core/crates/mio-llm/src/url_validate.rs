//! 统一 HTTP/HTTPS URL 格式校验原语（覆盖 Provider / 图像 / 视频 / 语音 / MCP / 浏览器与设备打开链接）。

/// 校验必填 HTTP/HTTPS URL：禁止空串、空白/控制字符、非 http/https 协议、隐式无 `//` 协议、
/// 非法未转义字符、缺少主机名或非法端口（与 Kotlin `HttpUrlValidation.kt` 1:1 对齐）。
pub fn validate_http_url(raw: &str, label: &str) -> Result<String, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Err(format!("请填写 {label}"));
    }
    if trimmed.chars().any(char::is_whitespace) {
        return Err(format!("{label} 格式无效：不能包含空格或换行"));
    }
    if raw.chars().any(char::is_control) {
        return Err(format!("{label} 格式无效：不能包含控制字符"));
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
    let lower = trimmed.to_ascii_lowercase();
    let after_scheme = if lower.starts_with("https://") {
        &trimmed[8..]
    } else if lower.starts_with("http://") {
        &trimmed[7..]
    } else {
        return Err(format!(
            "{label} 格式无效：必须是以 http:// 或 https:// 开头的完整地址"
        ));
    };
    if after_scheme.starts_with('/') || after_scheme.starts_with('\\') {
        return Err(format!("{label} 格式无效：缺少有效的主机名"));
    }
    if trimmed
        .chars()
        .any(|c| matches!(c, '"' | '<' | '>' | '`' | '\\'))
    {
        return Err(format!("{label} 格式无效：包含非法字符（请先进行 URL 编码）"));
    }
    let has_host = parsed
        .host_str()
        .map(str::trim)
        .is_some_and(|h| !h.is_empty());
    if !has_host {
        return Err(format!("{label} 格式无效：缺少有效的主机名"));
    }
    if parsed.port() == Some(0) {
        return Err(format!(
            "{label} 格式无效：端口号无效（必须在 1 到 65535 之间）"
        ));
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
            "javascript:alert(1)",
            "  JAVASCRIPT:alert(1) ",
            "file:///etc/passwd",
            "data:text/html,<script>alert(1)</script>",
            "vbscript:msgbox(1)",
            "intent://scan",
            "content://com.android.contacts/data",
            "http:foo",
            "http:/foo",
            "http:\\\\example.com",
            "http://",
            "https://",
            "http://:8080",
            "http:///v1",
            "http://127.0.0.1:0/v1",
            "https://api.openai.com/v1 bad",
            "https://a b.com/v1",
            "https://example.com/\0evil",
            "https://example.com/\x07",
            "\nhttps://example.com",
            "https://example.com/\nfoo",
            "https://example.com/\"--gpu-launcher=calc",
            "https://example.com\\evil",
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
