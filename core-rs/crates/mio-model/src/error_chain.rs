//! 全仓共享的纯标准库错误链展开与令牌打码原语（零外部网络依赖）：
//! - 沿 `std::error::Error::source()` 逐层追溯底层根因并去重；
//! - 超长错误链优先裁剪中间段、严格保头保尾，绝不截断最底层叶子根因；
//! - 敏感令牌保留尾 4 位（≤ 8 字符完全遮蔽为 `••••`）。

use std::error::Error as StdError;

/// 错误链最大遍历深度（防病态循环或过深嵌套）。
pub const MAX_ERROR_CHAIN_DEPTH: usize = 16;
/// 错误链拼接最大字符数（超限时优先裁剪中间段并保留首段上下文与最底层叶子根因）。
pub const MAX_ERROR_CHAIN_CHARS: usize = 2048;

/// 对敏感令牌做尾 4 位保留脱敏（≤ 8 字符完全遮蔽为 `••••`）。
pub fn mask_secret_token(token: &str) -> String {
    let chars: Vec<char> = token.chars().collect();
    if chars.len() <= 8 {
        "••••".to_string()
    } else {
        let tail: String = chars[chars.len() - 4..].iter().collect();
        format!("••••{tail}")
    }
}

/// 展开任意 `std::error::Error` 的完整底层根因链（不含 URL 扫描；网络错误须先在 `reqwest` 边界做结构化清洗）。
pub fn format_error_chain(err: &(dyn StdError + 'static)) -> String {
    let mut parts: Vec<String> = Vec::new();
    let mut cur: Option<&(dyn StdError + 'static)> = Some(err);
    let mut depth = 0usize;
    while let Some(e) = cur {
        if depth >= MAX_ERROR_CHAIN_DEPTH {
            break;
        }
        push_error_chain_part(&mut parts, &e.to_string());
        cur = e.source();
        depth += 1;
    }
    join_error_chain_parts(&parts)
}

/// 追加单层错误文本（自动裁剪首尾空白并去除与前一段完全一致或后缀重复的冗余层）。
pub fn push_error_chain_part(parts: &mut Vec<String>, raw: &str) {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return;
    }
    if !parts
        .last()
        .is_some_and(|prev| prev == trimmed || prev.ends_with(trimmed))
    {
        parts.push(trimmed.to_string());
    }
}

/// 将已去重的错误链各层拼接为单行字符串，超出 `MAX_ERROR_CHAIN_CHARS` 时优先裁剪中间层并保留头尾。
pub fn join_error_chain_parts(parts: &[String]) -> String {
    cap_error_chain_preserving_leaf(parts, MAX_ERROR_CHAIN_CHARS)
}

fn cap_error_chain_preserving_leaf(parts: &[String], max_chars: usize) -> String {
    let joined = parts.join(": ");
    if joined.chars().count() <= max_chars {
        return joined;
    }
    if parts.len() <= 1 || max_chars < 32 {
        return take_head_and_tail(&joined, max_chars);
    }
    let head = &parts[0];
    let leaf = parts.last().expect("parts non-empty");
    let sep = ": … : ";
    let sep_len = sep.chars().count();
    let leaf_budget = (max_chars / 2)
        .max(64)
        .min(max_chars.saturating_sub(sep_len + 16));
    let leaf_kept = take_tail_chars(leaf, leaf_budget);
    let head_budget = max_chars.saturating_sub(sep_len + leaf_kept.chars().count());
    let head_kept = take_head_chars(head, head_budget);
    format!("{head_kept}{sep}{leaf_kept}")
}

fn take_head_chars(s: &str, max_chars: usize) -> String {
    let count = s.chars().count();
    if count <= max_chars {
        s.to_string()
    } else if max_chars <= 1 {
        "…".to_string()
    } else {
        let mut out: String = s.chars().take(max_chars - 1).collect();
        out.push('…');
        out
    }
}

fn take_tail_chars(s: &str, max_chars: usize) -> String {
    let count = s.chars().count();
    if count <= max_chars {
        s.to_string()
    } else if max_chars <= 1 {
        "…".to_string()
    } else {
        let skip = count - (max_chars - 1);
        let tail: String = s.chars().skip(skip).collect();
        format!("…{tail}")
    }
}

fn take_head_and_tail(s: &str, max_chars: usize) -> String {
    let count = s.chars().count();
    if count <= max_chars {
        return s.to_string();
    }
    let sep = " … ";
    let sep_len = sep.chars().count();
    if max_chars <= sep_len + 2 {
        return s.chars().take(max_chars).collect();
    }
    let avail = max_chars - sep_len;
    let tail_len = avail / 2;
    let head_len = avail - tail_len;
    let head: String = s.chars().take(head_len).collect();
    let tail: String = s.chars().skip(count - tail_len).collect();
    format!("{head}{sep}{tail}")
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fmt;

    #[derive(Debug)]
    struct ChainErr {
        msg: String,
        src: Option<Box<dyn StdError + 'static>>,
    }

    impl fmt::Display for ChainErr {
        fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
            f.write_str(&self.msg)
        }
    }

    impl StdError for ChainErr {
        fn source(&self) -> Option<&(dyn StdError + 'static)> {
            self.src.as_deref()
        }
    }

    #[test]
    fn format_error_chain_deduplicates_suffixes_skips_empty_and_caps_depth() {
        let leaf = ChainErr {
            msg: "Connection refused (os error 111)".into(),
            src: None,
        };
        let dup_parent = ChainErr {
            msg: "tcp connect error: Connection refused (os error 111)".into(),
            src: Some(Box::new(leaf)),
        };
        let empty_mid = ChainErr {
            msg: "   ".into(),
            src: Some(Box::new(dup_parent)),
        };
        let top = ChainErr {
            msg: "error sending request for url (https://example.com)".into(),
            src: Some(Box::new(empty_mid)),
        };
        assert_eq!(
            format_error_chain(&top),
            "error sending request for url (https://example.com): tcp connect error: Connection refused (os error 111)"
        );

        let mut deep = ChainErr {
            msg: "level_20".into(),
            src: None,
        };
        for i in (0..20).rev() {
            deep = ChainErr {
                msg: format!("level_{i}"),
                src: Some(Box::new(deep)),
            };
        }
        let rendered = format_error_chain(&deep);
        assert!(rendered.contains("level_0"));
        assert!(rendered.contains("level_15"));
        assert!(!rendered.contains("level_16"));
    }

    #[test]
    fn format_error_chain_length_cap_preserves_head_and_bottom_leaf() {
        let leaf = ChainErr {
            msg: "ROOT_CAUSE_OS_ERROR_104".into(),
            src: None,
        };
        let bloated_mid = ChainErr {
            msg: "M".repeat(3000),
            src: Some(Box::new(leaf)),
        };
        let top = ChainErr {
            msg: "error sending request for url (https://example.com/search)".into(),
            src: Some(Box::new(bloated_mid)),
        };
        let rendered = format_error_chain(&top);
        assert!(rendered.chars().count() <= MAX_ERROR_CHAIN_CHARS);
        assert!(rendered.starts_with("error sending request for url (https://example.com/search)"));
        assert!(rendered.ends_with("ROOT_CAUSE_OS_ERROR_104"));
    }

    #[test]
    fn mask_secret_token_masks_short_and_long_values() {
        assert_eq!(mask_secret_token("short"), "••••");
        assert_eq!(mask_secret_token("12345678"), "••••");
        assert_eq!(mask_secret_token("sk-1234567890abcd"), "••••abcd");
    }
}
