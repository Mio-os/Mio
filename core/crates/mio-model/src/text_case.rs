//! 全仓统一大小写边界原语（遵循 Postel 原则：外部标准/入口宽容不敏感，内部强类型，出口规范化）。
//!
//! 适用边界（详见 `docs/guides/pitfalls.md`）：
//! 1. 外部标准协议（RFC 3986 URL 协议头、RFC 9110 HTTP 头名/Range/MIME/WWW-Authenticate、环境变量布尔开关）；
//! 2. 文件扩展名与 Windows NTFS 路径/黑名单安全检查；
//! 3. 禁止用于密码、API Key、Token、HMAC、UUID、密文或正文内容比较。

use std::path::{Component, Path};

/// 统一环境变量布尔解析（忽略首尾空白与 ASCII 大小写：`1` / `true` / `yes` / `on` → `true`）。
pub fn parse_env_bool(name: &str) -> bool {
    std::env::var(name)
        .ok()
        .is_some_and(|v| parse_bool_flag(&v))
}

/// 统一布尔开关文本解析（供环境变量与配置复用，忽略首尾空白与 ASCII 大小写）。
pub fn parse_bool_flag(raw: &str) -> bool {
    let t = raw.trim();
    t == "1"
        || t.eq_ignore_ascii_case("true")
        || t.eq_ignore_ascii_case("yes")
        || t.eq_ignore_ascii_case("on")
}

/// 大小写不敏感剥离 ASCII 前缀（字节边界安全，遇多字节 UTF-8 绝不 panic）。
pub fn strip_prefix_ignore_ascii_case<'a>(s: &'a str, prefix: &str) -> Option<&'a str> {
    let plen = prefix.len();
    let head = s.as_bytes().get(..plen)?;
    if !head.eq_ignore_ascii_case(prefix.as_bytes()) {
        return None;
    }
    s.get(plen..)
}

/// 大小写不敏感检查 ASCII 前缀（字节边界安全）。
pub fn starts_with_ignore_ascii_case(s: &str, prefix: &str) -> bool {
    strip_prefix_ignore_ascii_case(s, prefix).is_some()
}

/// 大小写不敏感检查 ASCII 后缀（字节边界安全）。
pub fn ends_with_ignore_ascii_case(s: &str, suffix: &str) -> bool {
    let slen = suffix.len();
    if s.len() < slen {
        return false;
    }
    s.as_bytes()
        .get(s.len() - slen..)
        .is_some_and(|tail| tail.eq_ignore_ascii_case(suffix.as_bytes()))
}

/// 大小写不敏感拆分首次出现的 ASCII 分隔符（保留左右原始大小写）。
pub fn split_once_ignore_ascii_case<'a>(s: &'a str, needle: &str) -> Option<(&'a str, &'a str)> {
    let nbytes = needle.as_bytes();
    if nbytes.is_empty() || s.len() < nbytes.len() {
        return None;
    }
    let sbytes = s.as_bytes();
    for i in 0..=sbytes.len() - nbytes.len() {
        if sbytes[i..i + nbytes.len()].eq_ignore_ascii_case(nbytes)
            && s.is_char_boundary(i)
            && s.is_char_boundary(i + nbytes.len())
        {
            return Some((&s[..i], &s[i + nbytes.len()..]));
        }
    }
    None
}

/// RFC 3986：判断是否以 `http://` 或 `https://` 开头（忽略大小写）。
pub fn has_http_scheme(s: &str) -> bool {
    starts_with_ignore_ascii_case(s, "http://") || starts_with_ignore_ascii_case(s, "https://")
}

/// RFC 3986：判断是否以 `ws://` 或 `wss://` 开头（忽略大小写）。
pub fn has_ws_scheme(s: &str) -> bool {
    starts_with_ignore_ascii_case(s, "ws://") || starts_with_ignore_ascii_case(s, "wss://")
}

/// 判断目录名是否为 `.git`（忽略大小写，防 Windows NTFS `.GIT` 绕过保护）。
pub fn is_git_dir_name(name: &str) -> bool {
    name.eq_ignore_ascii_case(".git")
}

/// 判断目录名是否为常见应跳过的构建/依赖元数据目录（`.git` / `node_modules` / `target`，忽略大小写）。
pub fn is_ignored_repo_dir(name: &str) -> bool {
    name.eq_ignore_ascii_case(".git")
        || name.eq_ignore_ascii_case("node_modules")
        || name.eq_ignore_ascii_case("target")
}

/// 大小写不敏感判断路径扩展名（`ext_no_dot` 不带前导点，如 `"json"`、`"jsonl"`、`"txt"`）。
pub fn path_has_ext_ignore_ascii_case(path: &Path, ext_no_dot: &str) -> bool {
    path.extension()
        .and_then(|s| s.to_str())
        .is_some_and(|e| e.eq_ignore_ascii_case(ext_no_dot))
}

/// 跨平台安全路径包含判断：
/// - Unix（Linux/Android/macOS）：直接沿用 `path.starts_with(base)`；
/// - Windows：剥离 `\\?\` verbatim 前缀并按 ASCII 小写逐组件比对，彻底消除盘符与 NTFS 大小写分歧。
pub fn path_starts_with_os(path: &Path, base: &Path) -> bool {
    if cfg!(windows) {
        let p = normalize_windows_components(path);
        let b = normalize_windows_components(base);
        !b.is_empty() && p.len() >= b.len() && p[..b.len()] == b[..]
    } else {
        path.starts_with(base)
    }
}

/// 跨平台安全路径相等判断（Windows 下剥离 `\\?\` 并忽略 ASCII 大小写）。
pub fn path_eq_os(a: &Path, b: &Path) -> bool {
    if cfg!(windows) {
        normalize_windows_components(a) == normalize_windows_components(b)
    } else {
        a == b
    }
}

fn normalize_windows_components(path: &Path) -> Vec<String> {
    let raw = path.to_string_lossy();
    let stripped = raw.strip_prefix(r"\\?\").unwrap_or(&raw);
    let mut out = Vec::new();
    for comp in Path::new(stripped).components() {
        match comp {
            Component::Prefix(p) => out.push(p.as_os_str().to_string_lossy().to_ascii_lowercase()),
            Component::RootDir => out.push("/".to_string()),
            Component::CurDir => {}
            Component::ParentDir => out.push("..".to_string()),
            Component::Normal(seg) => out.push(seg.to_string_lossy().to_ascii_lowercase()),
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_bool_flag_accepts_all_casings_and_rejects_noise() {
        for truthy in ["1", "true", "True", "TRUE", " yes ", "YES", "On", "ON"] {
            assert!(parse_bool_flag(truthy), "expected true for '{truthy}'");
        }
        for falsy in ["", "0", "false", "FALSE", "no", "off", "maybe", "2"] {
            assert!(!parse_bool_flag(falsy), "expected false for '{falsy}'");
        }
    }

    #[test]
    fn strip_prefix_and_split_once_are_utf8_safe_and_case_insensitive() {
        assert_eq!(
            strip_prefix_ignore_ascii_case("HTTPS://Example.COM/a", "https://"),
            Some("Example.COM/a")
        );
        assert_eq!(strip_prefix_ignore_ascii_case("DATA:image/PNG;BASE64,abc", "data:"), Some("image/PNG;BASE64,abc"));
        // 多字节中文字符边界安全（字节 7 落在中文内部绝不 panic）
        assert_eq!(strip_prefix_ignore_ascii_case("中文测试字符串", "https://"), None);
        assert_eq!(
            split_once_ignore_ascii_case("image/PNG;BASE64,AAAA", ";base64,"),
            Some(("image/PNG", "AAAA"))
        );
        assert_eq!(split_once_ignore_ascii_case("中文;base64,数据", ";BASE64,"), Some(("中文", "数据")));
        assert!(has_http_scheme("HTTP://example.com"));
        assert!(has_ws_scheme("WSS://echo.example.com"));
        assert!(ends_with_ignore_ascii_case("PHOTO.JPG", ".jpg"));
        assert!(path_has_ext_ignore_ascii_case(Path::new("run.JSON"), "json"));
        assert!(is_git_dir_name(".GIT"));
    }

    #[test]
    fn windows_component_normalization_handles_verbatim_and_case() {
        let root = normalize_windows_components(Path::new(r"\\?\D:\Mine\Work"));
        let child = normalize_windows_components(Path::new(r"d:\mine\work\sub\a.txt"));
        let sibling = normalize_windows_components(Path::new(r"d:\mine\work2\a.txt"));
        assert!(child.len() >= root.len() && child[..root.len()] == root[..]);
        assert!(!(sibling.len() >= root.len() && sibling[..root.len()] == root[..]));
    }
}
