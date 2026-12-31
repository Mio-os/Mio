//! `FlowTelemetryHub` 详情字段敏感信息脱敏原语（从 `flow_hub.rs` 拆出，严守 800 行硬门）。
//! 全程按字节前缀匹配并仅在 ASCII token 边界切分，确保对多字节 UTF-8（中文/Emoji）零越界 panic。

const MAX_DETAIL_CHARS: usize = 256;

pub(crate) fn sanitize_detail(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    let single_line: String = trimmed
        .chars()
        .map(|c| if c == '\r' || c == '\n' { ' ' } else { c })
        .collect();
    let redacted = redact_secrets(&single_line);
    if redacted.chars().count() > MAX_DETAIL_CHARS {
        let mut s: String = redacted.chars().take(MAX_DETAIL_CHARS).collect();
        s.push('…');
        Some(s)
    } else {
        Some(redacted)
    }
}

fn is_word_boundary_before(bytes: &[u8], idx: usize) -> bool {
    idx == 0 || !matches!(bytes[idx - 1], b'a'..=b'z' | b'A'..=b'Z' | b'0'..=b'9' | b'_' | b'-')
}

fn is_key_token_byte(b: u8) -> bool {
    b.is_ascii_alphanumeric() || matches!(b, b'_' | b'-')
}

fn is_bearer_token_byte(b: u8) -> bool {
    b.is_ascii_alphanumeric() || matches!(b, b'_' | b'-' | b'.' | b'+' | b'/' | b'=' | b'~')
}

fn is_query_val_byte(b: u8) -> bool {
    b.is_ascii()
        && !b.is_ascii_whitespace()
        && !matches!(b, b'&' | b'#' | b'"' | b'\'' | b')' | b'}' | b']' | b',' | b';' | b'<')
}

fn match_sensitive_query_param(rest: &[u8]) -> Option<usize> {
    for key in [
        b"access_token=".as_slice(),
        b"api_key=",
        b"apikey=",
        b"signature=",
        b"secret=",
        b"token=",
        b"auth=",
        b"key=",
        b"sig=",
    ] {
        if rest.len() > key.len() && rest[..key.len()].eq_ignore_ascii_case(key) {
            return Some(key.len());
        }
    }
    None
}

fn match_prefixed_secret_len(bytes: &[u8]) -> Option<usize> {
    const PREFIXES: &[(&[u8], bool)] = &[
        (b"sk-", true),
        (b"AIza", false),
        (b"nvapi-", true),
        (b"github_pat_", false),
        (b"ghp_", false),
        (b"gho_", false),
        (b"xoxb-", false),
        (b"xoxp-", false),
    ];
    let prefix_len = PREFIXES.iter().find_map(|(prefix, ignore_case)| {
        let matched = if *ignore_case {
            bytes
                .get(..prefix.len())
                .is_some_and(|p| p.eq_ignore_ascii_case(prefix))
        } else {
            bytes.starts_with(prefix)
        };
        matched.then_some(prefix.len())
    })?;
    let mut end = prefix_len;
    while end < bytes.len() && is_key_token_byte(bytes[end]) {
        end += 1;
    }
    (end - prefix_len >= 8).then_some(end)
}

pub(crate) fn redact_secrets(input: &str) -> String {
    let bytes = input.as_bytes();
    let mut out = String::with_capacity(input.len());
    let mut i = 0usize;
    while i < bytes.len() {
        let rest_bytes = &bytes[i..];

        // 1. URL 查询串敏感参数值（?key=... / &api_key=... / &token=...）
        if matches!(bytes[i], b'?' | b'&') {
            if let Some(klen) = match_sensitive_query_param(&rest_bytes[1..]) {
                let val_start = i + 1 + klen;
                let mut val_end = val_start;
                while val_end < bytes.len() && is_query_val_byte(bytes[val_end]) {
                    val_end += 1;
                }
                if val_end > val_start {
                    out.push_str(&input[i..val_start]);
                    out.push_str("[REDACTED]");
                    i = val_end;
                    continue;
                }
            }
        }

        // 2. 词边界处的 Bearer <token>
        if is_word_boundary_before(bytes, i)
            && rest_bytes
                .get(..6)
                .is_some_and(|p| p.eq_ignore_ascii_case(b"bearer"))
            && rest_bytes
                .get(6)
                .is_some_and(|&b| matches!(b, b' ' | b'\t'))
        {
            let mut tok_start = i + 6;
            while tok_start < bytes.len() && matches!(bytes[tok_start], b' ' | b'\t') {
                tok_start += 1;
            }
            let mut tok_end = tok_start;
            while tok_end < bytes.len() && is_bearer_token_byte(bytes[tok_end]) {
                tok_end += 1;
            }
            if tok_end > tok_start {
                out.push_str("[REDACTED]");
                i = tok_end;
                continue;
            }
        }

        // 3. 词边界处的已知密钥前缀（sk-... / AIza... / nvapi-... / ghp_... / xoxb-...）
        if is_word_boundary_before(bytes, i) {
            if let Some(span) = match_prefixed_secret_len(rest_bytes) {
                out.push_str("[REDACTED]");
                i += span;
                continue;
            }
        }

        let ch = input[i..].chars().next().unwrap();
        out.push(ch);
        i += ch.len_utf8();
    }
    out
}
