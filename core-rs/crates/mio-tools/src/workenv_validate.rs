//! WorkEnv 文件/目录名、相对目录路径与宿主机根目录注册安全校验原语（与桌面端 `validateWorkEnvEntryName` 1:1 对齐）。

use std::fs;
use std::path::{Component, Path, PathBuf, Prefix};

pub const WORKENV_ENTRY_NAME_MAX_CHARS: usize = 255;

/// 校验工作环境当前目录下新建的单个文件或文件夹名：
/// 拒绝空串、超长、`.`/`..`、`/`、`\\`、`:` 与控制字符。
pub fn validate_workenv_entry_name(raw: &str, is_directory: bool) -> Result<&str, String> {
    let label = if is_directory { "文件夹名" } else { "文件名" };
    let clean = raw.trim();
    if clean.is_empty() {
        return Err(format!("请填写{label}"));
    }
    if clean.chars().count() > WORKENV_ENTRY_NAME_MAX_CHARS {
        return Err(format!(
            "{label}长度不能超过 {WORKENV_ENTRY_NAME_MAX_CHARS} 个字符"
        ));
    }
    if clean.chars().any(|c| c.is_control()) {
        return Err(format!("{label}不能包含控制字符"));
    }
    if clean == "."
        || clean == ".."
        || clean.contains('/')
        || clean.contains('\\')
        || clean.contains(':')
    {
        return Err(format!(
            "{label}非法：仅支持当前目录下的单个名称，不能包含 /、\\、: 或 .."
        ));
    }
    Ok(clean)
}

/// 校验工作环境相对目录 `rel_dir`（允许空串表示根目录，拒绝路径穿越 `..`、反斜杠、盘符与控制字符）。
pub fn validate_workenv_rel_dir(raw: &str) -> Result<String, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Ok(String::new());
    }
    if trimmed.chars().any(|c| c.is_control()) {
        return Err("目录路径不能包含控制字符".to_string());
    }
    if trimmed.contains('\\') || trimmed.contains(':') {
        return Err("目录路径非法：不能包含反斜杠（\\）或盘符（:）".to_string());
    }
    let normalized = trimmed.trim_matches('/');
    if normalized.is_empty() {
        return Ok(String::new());
    }
    for seg in normalized.split('/') {
        if seg.is_empty() || seg == "." || seg == ".." {
            return Err("目录路径非法：不能包含空段或上级路径（..）".to_string());
        }
    }
    Ok(normalized.to_string())
}

/// 在任何 `fs::canonicalize` / `is_dir` 之前拦截 Windows UNC、混合斜杠、设备命名空间、`file://` 与 NTFS ADS `:`。
pub fn is_safe_local_host_path(raw: &str) -> bool {
    let trimmed = raw.trim();
    if trimmed.is_empty()
        || trimmed.contains('\0')
        || trimmed.chars().any(char::is_control)
        || trimmed.starts_with(r"\\")
        || trimmed.starts_with("//")
        || trimmed.starts_with(r"\/")
        || trimmed.starts_with(r"/\")
    {
        return false;
    }
    if trimmed
        .as_bytes()
        .get(..7)
        .is_some_and(|p| p.eq_ignore_ascii_case(b"file://"))
    {
        return false;
    }
    let b = trimmed.as_bytes();
    if b.len() > 2
        && b[0].is_ascii_alphabetic()
        && b[1] == b':'
        && !matches!(b[2], b'\\' | b'/')
    {
        return false;
    }
    !Path::new(trimmed).components().any(|c| match c {
        Component::Prefix(p) => matches!(
            p.kind(),
            Prefix::UNC(_, _)
                | Prefix::VerbatimUNC(_, _)
                | Prefix::DeviceNS(_)
                | Prefix::Verbatim(_)
        ),
        Component::Normal(seg) => seg.to_string_lossy().contains(':'),
        _ => false,
    })
}

/// 校验注册为工作区 / 宿主机工作环境的路径：
/// 1. 在触盘前拦截 UNC / 设备 / ADS / 控制字符；
/// 2. 禁止将 Mio `data_dir` 及其任意上级或下级目录（如 `databases/`、`plugins/`、`plugins/.data/`）注册为工作区或宿主机工作环境。
pub fn validate_host_root_registration(
    raw_path: &str,
    protected_dirs: &[&Path],
    label: &str,
) -> Result<PathBuf, String> {
    let trimmed = raw_path.trim();
    if trimmed.is_empty() {
        return Err(format!("{label}路径不能为空"));
    }
    if !is_safe_local_host_path(trimmed) {
        return Err(format!(
            "安全拦截：禁止将网络共享、设备路径或 NTFS 备用数据流注册为{label}"
        ));
    }
    let candidate = PathBuf::from(trimmed);
    let canon_cand = fs::canonicalize(&candidate).ok();
    let lex_cand = normalize_lexical_abs(&candidate);

    for protected in protected_dirs {
        if let (Some(ref cc), Ok(cp)) = (&canon_cand, fs::canonicalize(protected)) {
            if cc.starts_with(&cp) || cp.starts_with(cc) {
                return Err(format!(
                    "安全拦截：禁止将 Mio 数据目录或其上下级目录注册为{label}"
                ));
            }
        }
        let lex_prot = normalize_lexical_abs(protected);
        if lexical_is_ancestor_or_same(&lex_cand, &lex_prot)
            || lexical_is_ancestor_or_same(&lex_prot, &lex_cand)
        {
            return Err(format!(
                "安全拦截：禁止将 Mio 数据目录或其上下级目录注册为{label}"
            ));
        }
    }
    Ok(candidate)
}

fn normalize_lexical_abs(path: &Path) -> Vec<String> {
    let abs = if path.is_absolute() {
        path.to_path_buf()
    } else if let Ok(cwd) = std::env::current_dir() {
        cwd.join(path)
    } else {
        path.to_path_buf()
    };
    let raw = abs.to_string_lossy();
    let stripped = raw.strip_prefix(r"\\?\").unwrap_or(&raw);
    let mut parts: Vec<String> = Vec::new();
    for comp in Path::new(stripped).components() {
        match comp {
            Component::Prefix(p) => {
                parts.push(p.as_os_str().to_string_lossy().to_ascii_lowercase());
            }
            Component::RootDir => {
                parts.push("/".to_string());
            }
            Component::CurDir => {}
            Component::ParentDir => {
                if parts.len() > 1 && parts.last().map(String::as_str) != Some("/") {
                    parts.pop();
                }
            }
            Component::Normal(seg) => {
                let s = seg.to_string_lossy();
                if cfg!(windows) {
                    parts.push(s.to_ascii_lowercase());
                } else {
                    parts.push(s.into_owned());
                }
            }
        }
    }
    parts
}

fn lexical_is_ancestor_or_same(ancestor: &[String], descendant: &[String]) -> bool {
    !ancestor.is_empty()
        && ancestor.len() <= descendant.len()
        && descendant[..ancestor.len()] == ancestor[..]
}

pub(crate) fn looks_binary(bytes: &[u8]) -> bool {
    let sample = &bytes[..bytes.len().min(4096)];
    sample.contains(&0)
}

pub(crate) fn trim_incomplete_utf8_tail(bytes: &[u8]) -> &[u8] {
    match std::str::from_utf8(bytes) {
        Ok(_) => bytes,
        Err(e) if e.error_len().is_none() => &bytes[..e.valid_up_to()],
        Err(_) => bytes,
    }
}

pub(crate) fn encode_text_bytes(content: &str, encoding_name: &str) -> Vec<u8> {
    let norm = encoding_name.trim().to_ascii_uppercase().replace('_', "-");
    match norm.as_str() {
        "UTF-8-BOM" | "UTF8-BOM" => {
            let mut out = Vec::with_capacity(3 + content.len());
            out.extend_from_slice(&[0xEF, 0xBB, 0xBF]);
            out.extend_from_slice(content.as_bytes());
            out
        }
        "UTF-16LE" | "UTF-16" => {
            let mut out = Vec::with_capacity(2 + content.len() * 2);
            out.extend_from_slice(&[0xFF, 0xFE]);
            for u in content.encode_utf16() {
                out.extend_from_slice(&u.to_le_bytes());
            }
            out
        }
        "UTF-16BE" => {
            let mut out = Vec::with_capacity(2 + content.len() * 2);
            out.extend_from_slice(&[0xFE, 0xFF]);
            for u in content.encode_utf16() {
                out.extend_from_slice(&u.to_be_bytes());
            }
            out
        }
        "ISO-8859-1" | "LATIN1" | "LATIN-1" => content
            .chars()
            .map(|c| if (c as u32) <= 0xFF { c as u8 } else { b'?' })
            .collect(),
        _ => content.as_bytes().to_vec(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn workenv_entry_name_and_rel_dir_validation_enforces_boundaries() {
        // 正例边界
        for good in ["hello.py", "README.md", ".env", "中文文件.txt", "a..b.txt"] {
            assert_eq!(validate_workenv_entry_name(good, false).unwrap(), good);
        }
        assert_eq!(validate_workenv_entry_name("  scripts  ", true).unwrap(), "scripts");
        assert_eq!(validate_workenv_rel_dir("").unwrap(), "");
        assert_eq!(validate_workenv_rel_dir("src/utils").unwrap(), "src/utils");
        assert_eq!(validate_workenv_rel_dir("/src/utils/").unwrap(), "src/utils");

        // 反例拦截
        for bad in [
            "",
            "   ",
            ".",
            "..",
            "../escape.py",
            "sub/a.py",
            "sub\\a.py",
            "C:evil.py",
            "bad\nfile.py",
            "bad\0file.py",
        ] {
            assert!(
                validate_workenv_entry_name(bad, false).is_err(),
                "expected invalid entry name rejected: {bad:?}"
            );
        }
        for bad_dir in ["..", "../escape", "a/../b", "a\\b", "C:/tmp", "bad\0dir"] {
            assert!(
                validate_workenv_rel_dir(bad_dir).is_err(),
                "expected invalid rel_dir rejected: {bad_dir:?}"
            );
        }
    }

    #[test]
    fn host_root_registration_blocks_unc_device_ads_and_data_dir_ancestors_or_descendants() {
        let base = std::env::temp_dir().join(format!("mio_host_reg_{}", uuid::Uuid::new_v4()));
        let data_dir = base.join("mio_data");
        let db_dir = data_dir.join("databases");
        let plugins_dir = data_dir.join("plugins");
        let plugins_data_dir = plugins_dir.join(".data");
        let sibling_ws = base.join("user_project");
        fs::create_dir_all(&db_dir).unwrap();
        fs::create_dir_all(&plugins_data_dir).unwrap();
        fs::create_dir_all(&sibling_ws).unwrap();

        // 正例：data_dir 之外的兄弟目录可注册
        assert!(validate_host_root_registration(&sibling_ws.to_string_lossy(), &[&data_dir], "工作区").is_ok());

        // 反例：data_dir 本身、其上级目录与其内部敏感子目录（databases/、plugins/、plugins/.data/）一律禁止注册
        for forbidden in [&data_dir, &base, &db_dir, &plugins_dir, &plugins_data_dir] {
            assert!(
                validate_host_root_registration(&forbidden.to_string_lossy(), &[&data_dir], "工作区")
                    .is_err(),
                "must reject data_dir ancestor/descendant: {}",
                forbidden.display()
            );
        }

        // 反例：UNC / 混合斜杠 / 设备路径 / file:// / NTFS ADS 一律禁止
        for bad in [
            r"\\attacker\share\ws",
            "//attacker/share/ws",
            r"\/attacker\share\ws",
            r"/\attacker/share/ws",
            r"\\.\pipe\ws",
            r"\\?\UNC\attacker\share\ws",
            "file://attacker/share/ws",
            &format!("{}:Zone.Identifier", sibling_ws.to_string_lossy()),
        ] {
            assert!(
                validate_host_root_registration(bad, &[&data_dir], "工作区").is_err(),
                "must reject unsafe host registration path: {bad}"
            );
        }

        let _ = fs::remove_dir_all(&base);
    }
}
