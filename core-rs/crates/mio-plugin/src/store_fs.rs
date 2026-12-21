//! 插件目录与路径安全原语：插件 ID 校验、UNC/设备/ADS 前置拦截、安全路径拼接与防符号链接递归拷贝。

use std::collections::HashMap;
use std::fs;
use std::path::{Component, Path, PathBuf, Prefix};

pub(crate) fn validate_plugin_id(id: &str) -> Result<(), String> {
    if id.is_empty()
        || id != id.trim()
        || id == "."
        || id == ".."
        || id.starts_with('.')
        || id.ends_with('.')
        || id.contains('/')
        || id.contains('\\')
        || id.contains("..")
        || id.contains(':')
        || id.contains('\0')
        || id.chars().any(char::is_control)
    {
        return Err("非法插件 ID".to_string());
    }
    let lower = id.to_ascii_lowercase();
    if matches!(
        lower.as_str(),
        "state.json" | "enabled.json" | "ui_enabled.json"
    ) || lower.ends_with(".installing")
        || is_windows_reserved_device_name(id)
    {
        return Err("非法插件 ID".to_string());
    }
    Ok(())
}

fn is_windows_reserved_device_name(name: &str) -> bool {
    let base = name
        .trim_end_matches(['.', ' '])
        .split('.')
        .next()
        .unwrap_or("")
        .trim_end_matches(' ');
    let upper = base.to_ascii_uppercase();
    matches!(
        upper.as_str(),
        "CON"
            | "PRN"
            | "AUX"
            | "NUL"
            | "COM1"
            | "COM2"
            | "COM3"
            | "COM4"
            | "COM5"
            | "COM6"
            | "COM7"
            | "COM8"
            | "COM9"
            | "LPT1"
            | "LPT2"
            | "LPT3"
            | "LPT4"
            | "LPT5"
            | "LPT6"
            | "LPT7"
            | "LPT8"
            | "LPT9"
    )
}

fn is_verbatim_local_drive_str(s: &str) -> bool {
    let Some(rest) = s.strip_prefix(r"\\?\") else {
        return false;
    };
    let b = rest.as_bytes();
    b.len() >= 3 && b[0].is_ascii_alphabetic() && b[1] == b':' && matches!(b[2], b'\\' | b'/')
}

/// 在任何 `fs::canonicalize` 之前拦截 Windows UNC、混合斜杠、设备命名空间、Verbatim 非盘符前缀与 NTFS ADS `:`。
pub(crate) fn is_safe_local_fs_path(path: &Path) -> bool {
    let raw = path.to_string_lossy();
    let trimmed = raw.trim();
    if trimmed.is_empty()
        || trimmed.contains('\0')
        || trimmed.starts_with("//")
        || trimmed.starts_with(r"\/")
        || trimmed.starts_with(r"/\")
        || (trimmed.starts_with(r"\\") && !is_verbatim_local_drive_str(trimmed))
    {
        return false;
    }
    !path.components().any(|c| match c {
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

pub(crate) fn safe_join(root: &Path, rel: &str) -> Result<PathBuf, String> {
    if rel.contains('\0') || rel.contains(':') {
        return Err(format!("插件包包含非法路径字符：{rel}"));
    }
    let p = Path::new(rel);
    if p.is_absolute() {
        return Err(format!("插件包包含非法绝对路径：{rel}"));
    }
    let mut out = root.to_path_buf();
    for comp in p.components() {
        match comp {
            Component::Normal(seg) => {
                let s = seg.to_string_lossy();
                if s.contains(':') || s.ends_with('.') || s.ends_with(' ') {
                    return Err(format!("插件包包含非法路径段：{rel}"));
                }
                if s.trim().trim_end_matches(['.', ' ']).eq_ignore_ascii_case(".data") {
                    return Err(format!("安全拦截：禁止访问插件私有数据目录：{rel}"));
                }
                out.push(seg);
            }
            Component::CurDir => {}
            _ => return Err(format!("插件包包含非法目录穿越：{rel}")),
        }
    }
    Ok(out)
}

pub(crate) fn has_forbidden_plugin_data_segment(rel: &str) -> bool {
    if rel.contains('\0') || rel.contains(':') {
        return true;
    }
    rel.split(['/', '\\']).any(|seg| {
        let norm = seg.trim().trim_end_matches(['.', ' ']);
        norm.eq_ignore_ascii_case(".data")
            || (!seg.is_empty() && seg != "." && (seg.ends_with('.') || seg.ends_with(' ')))
    })
}

pub(crate) fn resolve_safe_ui_asset_target(
    canon_root: &Path,
    candidates: &[PathBuf],
    rel: &str,
) -> Result<PathBuf, String> {
    for candidate in candidates {
        if fs::symlink_metadata(candidate).is_err() {
            continue;
        }
        let canon = fs::canonicalize(candidate)
            .map_err(|_| format!("安全拦截：插件静态资源不可访问或包含失效符号链接：{rel}"))?;
        if !mio_model::path_starts_with_os(&canon, canon_root) {
            return Err(format!("安全拦截：插件静态资源越界逃逸：{rel}"));
        }
        let rel_inside = canon
            .strip_prefix(canon_root)
            .map_err(|_| format!("安全拦截：插件静态资源越界逃逸：{rel}"))?;
        if rel_inside.components().any(|c| match c {
            Component::Normal(seg) => {
                let s = seg.to_string_lossy();
                s.contains(':')
                    || s.trim()
                        .trim_end_matches(['.', ' '])
                        .eq_ignore_ascii_case(".data")
            }
            _ => false,
        }) {
            return Err(format!("安全拦截：禁止访问插件私有数据目录：{rel}"));
        }
        if canon.is_file() {
            return Ok(canon);
        }
    }
    Err(format!("插件静态资源不存在：{rel}"))
}

pub(crate) fn plugin_ui_asset_mime(target: &Path) -> &'static str {
    match target
        .extension()
        .and_then(|e| e.to_str())
        .unwrap_or("")
        .to_ascii_lowercase()
        .as_str()
    {
        "html" | "htm" => "text/html; charset=utf-8",
        "js" | "mjs" => "application/javascript; charset=utf-8",
        "css" => "text/css; charset=utf-8",
        "json" => "application/json; charset=utf-8",
        "svg" => "image/svg+xml",
        "png" => "image/png",
        "jpg" | "jpeg" => "image/jpeg",
        "webp" => "image/webp",
        _ => "application/octet-stream",
    }
}

pub(crate) fn scan_plugin_skills(dir: &Path) -> Vec<String> {
    let skills_dir = dir.join("skills");
    let Ok(rd) = fs::read_dir(&skills_dir) else {
        return Vec::new();
    };
    let mut names = Vec::new();
    for entry in rd.flatten() {
        if entry.file_type().map(|t| t.is_dir()).unwrap_or(false) {
            names.push(entry.file_name().to_string_lossy().to_string());
        }
    }
    names.sort();
    names
}

pub(crate) const MAX_PLUGIN_TEXT_FILE_BYTES: u64 = 2 * 1024 * 1024;

pub(crate) fn read_to_string_bounded(path: &Path, max_bytes: u64) -> Result<String, String> {
    use std::io::Read as _;
    let file = fs::File::open(path).map_err(|e| e.to_string())?;
    if let Ok(meta) = file.metadata() {
        if meta.len() > max_bytes {
            return Err(format!(
                "文件超过读取上限（{} > {} 字节）",
                meta.len(),
                max_bytes
            ));
        }
    }
    let mut buf = Vec::new();
    file.take(max_bytes.saturating_add(1))
        .read_to_end(&mut buf)
        .map_err(|e| e.to_string())?;
    if buf.len() as u64 > max_bytes {
        return Err(format!("文件超过读取上限（>{max_bytes} 字节）"));
    }
    String::from_utf8(buf).map_err(|e| e.to_string())
}

pub(crate) fn atomic_write_bytes(path: &Path, bytes: &[u8]) -> Result<(), String> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    let file_name = path
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("data.json");
    let tmp = path.with_file_name(format!(".{file_name}.{}.tmp", uuid::Uuid::new_v4()));
    if let Err(e) = fs::write(&tmp, bytes) {
        let _ = fs::remove_file(&tmp);
        return Err(e.to_string());
    }
    if let Err(e) = fs::rename(&tmp, path) {
        let _ = fs::remove_file(&tmp);
        return Err(e.to_string());
    }
    Ok(())
}

pub(crate) fn load_bool_map(path: &Path) -> HashMap<String, bool> {
    read_to_string_bounded(path, MAX_PLUGIN_TEXT_FILE_BYTES)
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default()
}

pub(crate) fn save_bool_map(path: &Path, map: &HashMap<String, bool>) {
    if let Ok(text) = serde_json::to_string_pretty(map) {
        if let Err(err) = atomic_write_bytes(path, text.as_bytes()) {
            tracing::warn!(path = %path.display(), error = %err, "插件开关状态原子落盘失败");
        }
    }
}

const MAX_DEV_PLUGIN_DEPTH: usize = 16;
const MAX_DEV_PLUGIN_FILES: usize = 2_000;
const MAX_DEV_PLUGIN_TOTAL_BYTES: u64 = 64 * 1024 * 1024;

pub(crate) fn copy_dir_recursive(src: &Path, dst: &Path) -> Result<(), String> {
    copy_dir_recursive_with_limits(
        src,
        dst,
        MAX_DEV_PLUGIN_DEPTH,
        MAX_DEV_PLUGIN_FILES,
        MAX_DEV_PLUGIN_TOTAL_BYTES,
    )
}

fn copy_dir_recursive_with_limits(
    src: &Path,
    dst: &Path,
    max_depth: usize,
    max_files: usize,
    max_total_bytes: u64,
) -> Result<(), String> {
    let canon_src_root = fs::canonicalize(src).map_err(|e| e.to_string())?;
    let mut file_count = 0usize;
    let mut total_bytes = 0u64;
    copy_dir_recursive_inner(
        src,
        dst,
        &canon_src_root,
        0,
        max_depth,
        max_files,
        max_total_bytes,
        &mut file_count,
        &mut total_bytes,
    )
}

#[allow(clippy::too_many_arguments)]
fn copy_dir_recursive_inner(
    src: &Path,
    dst: &Path,
    canon_src_root: &Path,
    depth: usize,
    max_depth: usize,
    max_files: usize,
    max_total_bytes: u64,
    file_count: &mut usize,
    total_bytes: &mut u64,
) -> Result<(), String> {
    if depth > max_depth {
        return Err(format!("安全拦截：插件目录嵌套深度超过上限（>{max_depth} 层）"));
    }
    fs::create_dir_all(dst).map_err(|e| e.to_string())?;
    let rd = fs::read_dir(src).map_err(|e| e.to_string())?;
    for entry_res in rd {
        let entry = entry_res.map_err(|e| e.to_string())?;
        let from = entry.path();
        let meta = fs::symlink_metadata(&from).map_err(|e| e.to_string())?;
        let ft = meta.file_type();
        if ft.is_symlink() {
            return Err(format!(
                "安全拦截：插件目录禁止包含符号链接 '{}'",
                entry.file_name().to_string_lossy()
            ));
        }
        let canon_from = fs::canonicalize(&from).map_err(|e| e.to_string())?;
        if !mio_model::path_starts_with_os(&canon_from, canon_src_root) {
            return Err(format!(
                "安全拦截：插件目录包含越界链接 '{}'",
                entry.file_name().to_string_lossy()
            ));
        }
        let to = dst.join(entry.file_name());
        if ft.is_dir() {
            copy_dir_recursive_inner(
                &from,
                &to,
                canon_src_root,
                depth + 1,
                max_depth,
                max_files,
                max_total_bytes,
                file_count,
                total_bytes,
            )?;
        } else if ft.is_file() {
            *file_count += 1;
            if *file_count > max_files {
                return Err(format!("安全拦截：插件目录文件数超过上限（>{max_files}）"));
            }
            *total_bytes = total_bytes.saturating_add(meta.len());
            if *total_bytes > max_total_bytes {
                return Err(format!(
                    "安全拦截：插件目录总大小超过上限（>{max_total_bytes} 字节）"
                ));
            }
            fs::copy(&from, &to).map_err(|e| e.to_string())?;
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn copy_dir_recursive_enforces_depth_file_count_and_byte_caps() {
        let base = std::env::temp_dir().join(format!("mio-plg-copy-{}", uuid::Uuid::new_v4()));
        let src = base.join("src");
        let dst = base.join("dst");
        fs::create_dir_all(src.join("a").join("b").join("c")).unwrap();
        fs::write(src.join("a").join("b").join("c").join("x.txt"), b"123456").unwrap();

        assert!(copy_dir_recursive_with_limits(&src, &dst, 2, 100, 1024).is_err());
        let _ = fs::remove_dir_all(&dst);
        assert!(copy_dir_recursive_with_limits(&src, &dst, 5, 100, 4).is_err());
        let _ = fs::remove_dir_all(&dst);
        fs::write(src.join("one.txt"), b"1").unwrap();
        assert!(copy_dir_recursive_with_limits(&src, &dst, 5, 1, 1024).is_err());
        let _ = fs::remove_dir_all(&dst);
        assert!(copy_dir_recursive_with_limits(&src, &dst, 5, 10, 1024).is_ok());

        let _ = fs::remove_dir_all(&base);
    }
}
