//! WorkEnv 文件/目录名与相对目录路径校验原语（与桌面端 `validateWorkEnvEntryName` 1:1 对齐）。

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
}
