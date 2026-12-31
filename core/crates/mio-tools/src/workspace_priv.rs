//! 工作区文件工具的跨 UID 特权文件桥透明回退层：
//! - 严格沙箱（`SandboxMode::Strict`）下永不放行外部路径或特权通道（Fail-Closed）；
//! - 非严格沙箱下普通工作区文件 100% 走原生 `std::fs` 零开销直通；
//! - 仅当本地 IO 失败（权限不足 / 跨 UID 路径不可见）且宿主机已激活 `PrivilegedFileBackend` 时自动走特权通道。

use crate::platform::PrivilegedFileBackend;
use crate::registry::{resolve_safe_path, ToolCallContext, ToolResult};
use crate::workspace_files::fmt_bytes;
use mio_model::SandboxMode;
use std::path::{Path, PathBuf};
use std::sync::Arc;

pub(crate) fn active_privileged(ctx: &ToolCallContext) -> Option<Arc<dyn PrivilegedFileBackend>> {
    if ctx.sandbox_mode == SandboxMode::Strict {
        return None;
    }
    let backend = ctx.privileged_files.as_ref()?;
    backend.is_active().then(|| Arc::clone(backend))
}

pub(crate) fn strip_windows_verbatim_prefix(path: PathBuf) -> PathBuf {
    #[cfg(windows)]
    {
        let raw = path.to_string_lossy();
        if let Some(stripped) = raw.strip_prefix(r"\\?\UNC\") {
            return PathBuf::from(format!(r"\\{stripped}"));
        }
        if let Some(stripped) = raw.strip_prefix(r"\\?\") {
            return PathBuf::from(stripped);
        }
    }
    path
}

fn allowed_host_roots(ctx: &ToolCallContext) -> Vec<PathBuf> {
    if ctx.sandbox_mode == SandboxMode::Strict {
        return Vec::new();
    }
    ctx.privileged_files
        .as_deref()
        .map(PrivilegedFileBackend::allowed_host_roots)
        .unwrap_or_default()
}

fn is_reparse_or_symlink(meta: &std::fs::Metadata) -> bool {
    if meta.file_type().is_symlink() {
        return true;
    }
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        const FILE_ATTRIBUTE_REPARSE_POINT: u32 = 0x0400;
        if meta.file_attributes() & FILE_ATTRIBUTE_REPARSE_POINT != 0 {
            return true;
        }
    }
    false
}

fn norm_is_same_or_ancestor(candidate: &str, root: &str) -> bool {
    let c = candidate.trim_end_matches('/');
    let r = root.trim_end_matches('/');
    if c.is_empty() || r.is_empty() {
        return c == r;
    }
    if cfg!(windows) {
        c.eq_ignore_ascii_case(r)
            || r.to_ascii_lowercase()
                .starts_with(&(c.to_ascii_lowercase() + "/"))
    } else {
        c == r || r.starts_with(&(c.to_string() + "/"))
    }
}

fn resolve_under_allowed_root_ex(
    root: &Path,
    candidate: &Path,
    follow_leaf_symlink: bool,
) -> Option<PathBuf> {
    if candidate
        .components()
        .any(|c| matches!(c, std::path::Component::ParentDir))
    {
        return None;
    }
    let root_meta = match std::fs::symlink_metadata(root) {
        Ok(m) => Some(m),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => None,
        Err(_) => return None,
    };
    let canon_root = if let Some(_meta) = root_meta {
        // root 本身存在（含悬空符号链接）：canonicalize 失败必须 Fail-Closed 拒绝，防止悬空根写穿
        std::fs::canonicalize(root).ok()?
    } else {
        // 根尚未落盘：验证词法 containment 且目标/根已存在祖先前缀上无悬空符号链接
        let (norm_root, _) = lexical_normalize_slash(root);
        let (norm_cand, _) = lexical_normalize_slash(candidate);
        if !norm_is_same_or_ancestor(&norm_root, &norm_cand) {
            return None;
        }
        let mut anc = candidate.to_path_buf();
        while let Err(e) = std::fs::symlink_metadata(&anc) {
            if e.kind() != std::io::ErrorKind::NotFound || !anc.pop() {
                return None;
            }
        }
        std::fs::canonicalize(&anc).ok()?;
        return Some(strip_windows_verbatim_prefix(candidate.to_path_buf()));
    };
    if !follow_leaf_symlink {
        if let Ok(leaf_meta) = std::fs::symlink_metadata(candidate) {
            if is_reparse_or_symlink(&leaf_meta) {
                let parent = candidate.parent()?;
                let leaf = candidate.file_name()?;
                let resolved_parent = resolve_under_allowed_root_ex(root, parent, true)?;
                return Some(resolved_parent.join(leaf));
            }
        }
    }
    let mut probe = candidate.to_path_buf();
    let mut tail = Vec::new();
    // 使用 symlink_metadata 爬升：一旦遇到已存在路径（包括悬空符号链接！）立即停止并 canonicalize，
    // 悬空或越界符号链接直接 Fail-Closed 拒绝，杜绝 P0-1 悬空符号链接写穿。
    loop {
        match std::fs::symlink_metadata(&probe) {
            Ok(_) => break,
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => {
                let name = probe.file_name()?.to_os_string();
                tail.push(name);
                if !probe.pop() {
                    return None;
                }
            }
            Err(_) => return None,
        }
    }
    let canon_ancestor = std::fs::canonicalize(&probe).ok()?;
    if !mio_model::path_eq_os(&canon_ancestor, &canon_root)
        && !mio_model::path_starts_with_os(&canon_ancestor, &canon_root)
    {
        return None;
    }
    let mut out = strip_windows_verbatim_prefix(canon_ancestor);
    for part in tail.into_iter().rev() {
        out.push(part);
    }
    Some(out)
}

fn is_host_system_abs_path(trimmed: &str) -> bool {
    if trimmed.is_empty() || trimmed == "/" {
        return false;
    }
    let p = Path::new(trimmed);
    if cfg!(windows) && (p.is_absolute() || trimmed.starts_with('\\')) {
        return true;
    }
    if let Some(rest) = trimmed.strip_prefix('/') {
        // 任意多段 Unix 根路径（如 /private/etc/passwd、/cache/x、/storage/emulated/0）均视为宿主机绝对路径；
        // 单段仅拦常见系统顶层目录，保留 `/README.md` 等单段工作区根相对写法兼容。
        if rest.contains('/') {
            return true;
        }
        return matches!(
            rest,
            "storage"
                | "sdcard"
                | "mnt"
                | "data"
                | "system"
                | "system_ext"
                | "vendor"
                | "product"
                | "odm"
                | "oem"
                | "apex"
                | "acct"
                | "config"
                | "d"
                | "data_mirror"
                | "debug_ramdisk"
                | "linkerconfig"
                | "metadata"
                | "proc"
                | "sys"
                | "dev"
                | "etc"
                | "tmp"
                | "var"
                | "usr"
                | "opt"
                | "root"
                | "home"
                | "Users"
                | "bin"
                | "sbin"
                | "lib"
                | "lib64"
                | "run"
                | "boot"
                | "cache"
                | "persist"
                | "private"
                | "Volumes"
                | "Applications"
                | "Library"
        );
    }
    false
}

/// 词法归一化绝对/POSIX 路径：统一分隔符、折叠重复 `/` 与 `.`、解析 `..`，同时报告是否出现过 `..` 段。
fn lexical_normalize_slash(path: &Path) -> (String, bool) {
    let raw = path.to_string_lossy().replace('\\', "/");
    let stripped = raw.strip_prefix("//?/").unwrap_or(&raw);
    let has_leading_slash = stripped.starts_with('/');
    let mut parts: Vec<&str> = Vec::new();
    let mut has_parent_dir = false;
    for seg in stripped.split('/') {
        match seg {
            "" | "." => {}
            ".." => {
                has_parent_dir = true;
                if parts.len() > 1
                    || (parts.len() == 1 && !parts[0].ends_with(':'))
                {
                    parts.pop();
                }
            }
            other => parts.push(other),
        }
    }
    let norm = if has_leading_slash {
        if parts.is_empty() {
            "/".to_string()
        } else {
            format!("/{}", parts.join("/"))
        }
    } else {
        parts.join("/")
    };
    (norm, has_parent_dir)
}

fn is_protected_normalized_root(norm: &str) -> bool {
    let trimmed = norm.trim_end_matches('/');
    // Windows 盘符根（如 "C:" / "c:"）同样受保护
    if trimmed.len() == 2 && trimmed.as_bytes()[0].is_ascii_alphabetic() && trimmed.as_bytes()[1] == b':' {
        return true;
    }
    matches!(
        trimmed,
        "" | "/"
            | "/system"
            | "/system_ext"
            | "/vendor"
            | "/product"
            | "/odm"
            | "/apex"
            | "/data"
            | "/data/adb"
            | "/data/data"
            | "/data/media"
            | "/data/media/0"
            | "/data/user"
            | "/data/user/0"
            | "/mnt"
            | "/mnt/user"
            | "/mnt/user/0"
            | "/mnt/user/0/primary"
            | "/proc"
            | "/dev"
            | "/sys"
            | "/etc"
            | "/sdcard"
            | "/storage"
            | "/storage/self"
            | "/storage/self/primary"
            | "/storage/emulated"
            | "/storage/emulated/0"
    )
}

pub(crate) fn resolve_tool_path(ctx: &ToolCallContext, rel: &str) -> Result<PathBuf, String> {
    resolve_tool_path_inner(ctx, rel, true)
}

pub(crate) fn resolve_tool_path_no_follow_leaf(
    ctx: &ToolCallContext,
    rel: &str,
) -> Result<PathBuf, String> {
    resolve_tool_path_inner(ctx, rel, false)
}

fn resolve_tool_path_inner(
    ctx: &ToolCallContext,
    rel: &str,
    follow_leaf_symlink: bool,
) -> Result<PathBuf, String> {
    let trimmed = rel.trim();
    if trimmed.contains('\0') {
        return Err("路径包含非法空字节。".to_string());
    }
    if ctx.sandbox_mode == SandboxMode::Strict {
        let p = Path::new(trimmed);
        if p.is_absolute() {
            if let Some(in_ws) =
                resolve_under_allowed_root_ex(&ctx.workspace_root, p, follow_leaf_symlink)
            {
                return Ok(in_ws);
            }
            // Unix/Android 上 `/` 与单段非系统路径（如 `/README.md`）按工作区根相对路径兼容
            if trimmed == "/" || (trimmed.starts_with('/') && !is_host_system_abs_path(trimmed)) {
                return resolve_safe_path(&ctx.workspace_root, rel);
            }
            return Err(format!("严格沙箱模式禁止访问工作区外路径：{trimmed}"));
        }
        if is_host_system_abs_path(trimmed) {
            return Err(format!("严格沙箱模式禁止访问工作区外路径：{trimmed}"));
        }
        return resolve_safe_path(&ctx.workspace_root, rel);
    }
    if !trimmed.is_empty() {
        let p = Path::new(trimmed);
        if active_privileged(ctx).is_some() && p.is_absolute() {
            return Ok(p.to_path_buf());
        }
        if p.is_absolute() {
            if let Some(in_ws) =
                resolve_under_allowed_root_ex(&ctx.workspace_root, p, follow_leaf_symlink)
            {
                return Ok(in_ws);
            }
            let allowed = allowed_host_roots(ctx);
            for root in &allowed {
                if let Some(in_allowed) =
                    resolve_under_allowed_root_ex(root, p, follow_leaf_symlink)
                {
                    return Ok(in_allowed);
                }
            }
            if is_host_system_abs_path(trimmed) {
                if !allowed.is_empty() {
                    let roots = allowed
                        .iter()
                        .map(|r| r.display().to_string())
                        .collect::<Vec<_>>()
                        .join("、");
                    return Err(format!(
                        "路径超出当前可访问目录范围：{trimmed}（当前可访问工作区及已授权目录：{roots}）"
                    ));
                }
                return Err(format!(
                    "路径超出当前可访问目录范围：{trimmed}（仅支持工作区相对路径或已授权目录）"
                ));
            }
        } else if is_host_system_abs_path(trimmed) {
            return Err(format!(
                "路径超出当前可访问目录范围：{trimmed}（仅支持工作区相对路径或已授权目录）"
            ));
        }
    }
    resolve_safe_path(&ctx.workspace_root, rel)
}

pub(crate) fn is_protected_delete_root_for_ctx(target: &Path, ctx: &ToolCallContext) -> bool {
    if is_protected_delete_root(target, &ctx.workspace_root) {
        return true;
    }
    let (norm_target, _) = lexical_normalize_slash(target);
    let target_is_link = std::fs::symlink_metadata(target)
        .map(|m| is_reparse_or_symlink(&m))
        .unwrap_or(false);
    let canon_target = if target_is_link {
        None
    } else {
        std::fs::canonicalize(target).ok()
    };
    for root in allowed_host_roots(ctx) {
        let (norm_root, _) = lexical_normalize_slash(&root);
        if norm_is_same_or_ancestor(&norm_target, &norm_root) {
            return true;
        }
        if let (Some(ct), Ok(cr)) = (canon_target.as_ref(), std::fs::canonicalize(&root)) {
            if mio_model::path_eq_os(ct, &cr) || mio_model::path_starts_with_os(&cr, ct) {
                return true;
            }
        }
    }
    false
}

fn is_cross_device_raw_os_error(code: i32, is_windows: bool) -> bool {
    if is_windows {
        code == 17 // ERROR_NOT_SAME_DEVICE
    } else {
        code == 18 // POSIX EXDEV (17 on Linux/Android is EEXIST!)
    }
}

fn is_cross_device_error(err: &std::io::Error) -> bool {
    if err.kind() == std::io::ErrorKind::CrossesDevices {
        return true;
    }
    err.raw_os_error()
        .is_some_and(|code| is_cross_device_raw_os_error(code, cfg!(windows)))
}

fn copy_dir_recursive_no_symlinks(src: &Path, dst: &Path) -> std::io::Result<()> {
    // 使用 create_dir 独占创建，拒绝已存在目录，防止 EEXIST 冲突下覆写或误删既有目录
    std::fs::create_dir(dst)?;
    let res = (|| -> std::io::Result<()> {
        for entry_res in std::fs::read_dir(src)? {
            let entry = entry_res?;
            let src_path = entry.path();
            let dst_path = dst.join(entry.file_name());
            let ft = entry.file_type()?;
            if ft.is_symlink() {
                return Err(std::io::Error::new(
                    std::io::ErrorKind::Unsupported,
                    format!("跨分区移动目录暂不支持包含符号链接：{}", src_path.display()),
                ));
            } else if ft.is_dir() {
                copy_dir_recursive_no_symlinks(&src_path, &dst_path)?;
            } else {
                copy_file_exclusive(&src_path, &dst_path)?;
            }
        }
        Ok(())
    })();
    if res.is_err() {
        let _ = std::fs::remove_dir_all(dst);
    }
    res
}

fn copy_file_exclusive(src: &Path, dst: &Path) -> std::io::Result<()> {
    let mut reader = std::fs::File::open(src)?;
    let mut writer = std::fs::OpenOptions::new()
        .write(true)
        .create_new(true)
        .open(dst)?;
    if let Err(err) = std::io::copy(&mut reader, &mut writer) {
        drop(writer);
        let _ = std::fs::remove_file(dst);
        return Err(err);
    }
    Ok(())
}

/// 本地移动/重命名文件或目录，跨挂载点遇到 EXDEV（如 Android `/data/user/0` ↔ `/storage/emulated/0`）时安全回退为独占复制后删除。
pub(crate) fn move_path_local_with_exdev_fallback(src: &Path, dst: &Path) -> std::io::Result<()> {
    match std::fs::rename(src, dst) {
        Ok(()) => Ok(()),
        Err(err) if is_cross_device_error(&err) => {
            let meta = std::fs::symlink_metadata(src)?;
            if is_reparse_or_symlink(&meta) {
                return Err(err);
            }
            if meta.is_dir() {
                copy_dir_recursive_no_symlinks(src, dst)?;
                std::fs::remove_dir_all(src)
            } else {
                copy_file_exclusive(src, dst)?;
                std::fs::remove_file(src)
            }
        }
        Err(err) => Err(err),
    }
}

pub(crate) fn is_protected_delete_root(target: &Path, workspace_root: &Path) -> bool {
    if target == workspace_root || target.parent().is_none() {
        return true;
    }
    let (norm_target, has_parent_dir) = lexical_normalize_slash(target);
    // 特权删除路径严禁包含 `..` 段（防止通过符号链接 + `..` 绕过系统根目录守卫）
    if has_parent_dir
        || target
            .components()
            .any(|c| matches!(c, std::path::Component::ParentDir))
    {
        return true;
    }
    if is_protected_normalized_root(&norm_target) {
        return true;
    }
    if !workspace_root.as_os_str().is_empty() {
        let (norm_ws, _) = lexical_normalize_slash(workspace_root);
        if norm_is_same_or_ancestor(&norm_target, &norm_ws) {
            return true;
        }
    }
    let target_is_link = std::fs::symlink_metadata(target)
        .map(|m| is_reparse_or_symlink(&m))
        .unwrap_or(false);
    if !target_is_link {
        if let Ok(canon_target) = std::fs::canonicalize(target) {
            if let Ok(canon_ws) = std::fs::canonicalize(workspace_root) {
                if mio_model::path_eq_os(&canon_target, &canon_ws)
                    || mio_model::path_starts_with_os(&canon_ws, &canon_target)
                {
                    return true;
                }
            }
            let (canon_norm, _) = lexical_normalize_slash(&canon_target);
            if is_protected_normalized_root(&canon_norm) {
                return true;
            }
        }
    }
    false
}

pub(crate) async fn priv_list_files(
    backend: &dyn PrivilegedFileBackend,
    target: &Path,
    rel: &str,
    max_entries: usize,
) -> ToolResult {
    let path_str = target.to_string_lossy();
    match backend.list_dir(&path_str, max_entries + 1).await {
        Ok(mut entries) => {
            entries.sort_by(|a, b| b.is_dir.cmp(&a.is_dir).then_with(|| a.name.cmp(&b.name)));
            let truncated = entries.len() > max_entries;
            entries.truncate(max_entries);
            if entries.is_empty() {
                return ToolResult::ok(format!(
                    "（目录为空：{}）",
                    if rel.is_empty() { "/" } else { rel }
                ));
            }
            let prefix = rel.trim().replace('\\', "/").trim_matches('/').to_string();
            let mut lines = Vec::with_capacity(entries.len() + 1);
            lines.push(format!(
                "目录 {} 共 {} 条{}（特权通道）",
                if rel.is_empty() { "/" } else { rel },
                entries.len(),
                if truncated { "（已截断）" } else { "" }
            ));
            for e in entries {
                let display = if prefix.is_empty() {
                    e.name
                } else {
                    format!("{prefix}/{}", e.name)
                };
                if e.is_dir {
                    lines.push(format!("{display}/"));
                } else {
                    lines.push(format!("{display} ({})", fmt_bytes(e.size)));
                }
            }
            ToolResult::ok(lines.join("\n"))
        }
        Err(e) => ToolResult::err(format!("特权读取目录失败：{e}")),
    }
}

pub(crate) async fn priv_read_file(
    backend: &dyn PrivilegedFileBackend,
    target: &Path,
    offset: Option<usize>,
    limit: Option<usize>,
    max_bytes: usize,
) -> ToolResult {
    let path_str = target.to_string_lossy();
    let (bytes, total) = match backend.read_bytes(&path_str, max_bytes + 1).await {
        Ok(pair) => pair,
        Err(e) => return ToolResult::err(format!("特权读取文件失败：{e}")),
    };
    let text = String::from_utf8_lossy(&bytes);
    if offset.is_some() || limit.is_some() {
        let start_line = offset.unwrap_or(1).max(1);
        let max_lines = limit.unwrap_or(crate::workspace_files::READ_DEFAULT_LIMIT_LINES).max(1);
        let all_lines: Vec<&str> = text.lines().collect();
        let total_lines = all_lines.len();
        let mut out = String::new();
        let mut collected = 0usize;
        for (idx, line) in all_lines.iter().enumerate() {
            let line_no = idx + 1;
            if line_no < start_line {
                continue;
            }
            if collected >= max_lines {
                break;
            }
            let clipped = crate::workspace_files::truncate_long_line(line);
            let formatted = format!("{line_no}: {clipped}\n");
            if out.len() + formatted.len() > max_bytes {
                break;
            }
            out.push_str(&formatted);
            collected += 1;
        }
        let shown_end = start_line.saturating_add(collected).saturating_sub(1);
        out.push_str(&format!(
            "（显示第 {start_line}-{shown_end} 行，共 {total_lines} 行，特权通道）"
        ));
        return ToolResult::ok(out);
    }

    let truncated = bytes.len() > max_bytes || total > max_bytes as u64;
    let body_raw = if truncated {
        String::from_utf8_lossy(&bytes[..bytes.len().min(max_bytes)]).into_owned()
    } else {
        text.into_owned()
    };
    let rendered: String = body_raw
        .lines()
        .map(|l| crate::workspace_files::truncate_long_line(l).into_owned())
        .collect::<Vec<_>>()
        .join("\n");
    if truncated {
        let remain = total.saturating_sub(max_bytes as u64);
        ToolResult::ok(format!(
            "{rendered}\n\n（文件过大，已截断至 512KB，剩余约 {remain} 字节；请用 offset/limit 分段读取）"
        ))
    } else {
        ToolResult::ok(rendered)
    }
}

pub(crate) async fn priv_write_file(
    backend: &dyn PrivilegedFileBackend,
    target: &Path,
    rel: &str,
    content: &str,
    append: bool,
    max_bytes: usize,
) -> ToolResult {
    let path_str = target.to_string_lossy();
    let final_bytes = if append {
        let mut existing = match backend.read_bytes(&path_str, max_bytes).await {
            Ok((b, total)) => {
                if total > max_bytes as u64 || b.len() as u64 != total {
                    return ToolResult::err(format!(
                        "目标文件已超过特权追加上限（{} > {}），已拒绝防截断覆盖。",
                        fmt_bytes(total),
                        fmt_bytes(max_bytes as u64)
                    ));
                }
                b
            }
            Err(e) => {
                let low = e.to_ascii_lowercase();
                if low.contains("not found") || low.contains("no such file") || low.contains("不存在") {
                    Vec::new()
                } else {
                    return ToolResult::err(format!("追加前特权读取原文件失败（已中止防覆盖）：{e}"));
                }
            }
        };
        if existing.len() + content.len() > max_bytes {
            return ToolResult::err("追加后超过 2MB 上限。");
        }
        existing.extend_from_slice(content.as_bytes());
        existing
    } else {
        content.as_bytes().to_vec()
    };
    match backend.write_bytes(&path_str, &final_bytes).await {
        Ok(()) => ToolResult::ok(format!(
            "已{} {rel}（{}，特权通道）",
            if append { "追加写入" } else { "写入" },
            fmt_bytes(content.len() as u64)
        )),
        Err(e) => ToolResult::err(format!("特权写入失败：{e}")),
    }
}

pub(crate) async fn priv_edit_file(
    backend: &dyn PrivilegedFileBackend,
    target: &Path,
    rel: &str,
    old_s: &str,
    new_s: &str,
    replace_all: bool,
    max_bytes: usize,
) -> ToolResult {
    let path_str = target.to_string_lossy();
    let (bytes, total) = match backend.read_bytes(&path_str, max_bytes).await {
        Ok(pair) => pair,
        Err(e) => return ToolResult::err(format!("特权读取文件失败：{e}")),
    };
    if total > max_bytes as u64 || bytes.len() as u64 != total {
        return ToolResult::err(format!(
            "文件 {rel} 体积（{}）超过特权编辑上限（{}），已拒绝写入防止截断毁坏原文件。",
            fmt_bytes(total),
            fmt_bytes(max_bytes as u64)
        ));
    }
    let content = String::from_utf8_lossy(&bytes).into_owned();
    let matches = content.matches(old_s).count();
    if matches == 0 {
        return ToolResult::err(format!("在 {rel} 中未找到匹配的 old_string。"));
    }
    if matches > 1 && !replace_all {
        return ToolResult::err(format!(
            "在 {rel} 中找到 {matches} 处匹配，请提供更长上下文或传 replace_all=true。"
        ));
    }
    let updated = if replace_all {
        content.replace(old_s, new_s)
    } else {
        content.replacen(old_s, new_s, 1)
    };
    match backend.write_bytes(&path_str, updated.as_bytes()).await {
        Ok(()) => ToolResult::ok(format!(
            "已更新 {rel}（替换 {} 处，特权通道）",
            if replace_all { matches } else { 1 }
        )),
        Err(e) => ToolResult::err(format!("特权写入更新失败：{e}")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::platform::PrivilegedDirEntry;
    use crate::registry::Tool;
    use crate::workspace_files::WorkspaceReadFileTool;
    use async_trait::async_trait;
    use serde_json::{json, Map};

    struct MockPrivFs;
    #[async_trait]
    impl PrivilegedFileBackend for MockPrivFs {
        fn is_active(&self) -> bool {
            true
        }
        async fn list_dir(&self, _: &str, _: usize) -> Result<Vec<PrivilegedDirEntry>, String> {
            Ok(vec![])
        }
        async fn read_bytes(&self, path: &str, _: usize) -> Result<(Vec<u8>, u64), String> {
            let s = format!("priv:{path}");
            let len = s.len() as u64;
            Ok((s.into_bytes(), len))
        }
        async fn write_bytes(&self, _: &str, _: &[u8]) -> Result<(), String> {
            Ok(())
        }
        async fn delete_path(&self, _: &str) -> Result<(), String> {
            Ok(())
        }
        async fn move_path(&self, _: &str, _: &str) -> Result<(), String> {
            Ok(())
        }
    }

    #[tokio::test]
    async fn privileged_fallback_works_when_off_and_blocks_in_strict_sandbox() {
        let dir = std::env::temp_dir().join(format!("mio-priv-test-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let tool = WorkspaceReadFileTool;
        let mut args = Map::new();
        args.insert("path".into(), json!("missing_cross_uid.txt"));

        let ctx_off = ToolCallContext {
            workspace_root: dir.clone(),
            sandbox_mode: SandboxMode::Off,
            privileged_files: Some(Arc::new(MockPrivFs)),
            ..ToolCallContext::default()
        };
        let ok = tool.invoke(&args, &ctx_off).await;
        assert!(!ok.is_error, "expected priv fallback ok, got: {}", ok.text);
        assert!(ok.text.contains("priv:"));

        let ctx_strict = ToolCallContext {
            workspace_root: dir.clone(),
            sandbox_mode: SandboxMode::Strict,
            privileged_files: Some(Arc::new(MockPrivFs)),
            ..ToolCallContext::default()
        };
        let blocked = tool.invoke(&args, &ctx_strict).await;
        assert!(blocked.is_error, "strict sandbox must never invoke privileged fallback");
        assert!(is_protected_delete_root(Path::new("/"), &dir));
        assert!(is_protected_delete_root(Path::new("/data"), &dir));
        assert!(is_protected_delete_root(Path::new("/sdcard"), &dir));
        assert!(!is_protected_delete_root(&dir.join("note.txt"), &dir));
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn protected_delete_root_blocks_normalized_bypasses_and_parent_segments() {
        let dir = std::env::temp_dir().join(format!("mio-del-guard-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();

        // 反例：P0-3 所有归一化绕过与 `..` 段必须全部拦截
        for dangerous in [
            "/data/.",
            "//data",
            "///data///",
            "/data/local/..",
            "/storage/emulated/0/.",
            "/data//data/",
            "/data/user/0/.",
            "/data/local/tmp/../other",
            "/system/./",
            "C:\\",
            "C:\\.",
        ] {
            assert!(
                is_protected_delete_root(Path::new(dangerous), &dir),
                "expected protected delete root to reject {dangerous:?}"
            );
        }
        assert!(
            is_protected_delete_root(&dir.join("."), &dir),
            "workspace root with trailing /. must be protected"
        );
        assert!(
            is_protected_delete_root(&dir.join("sub/.."), &dir),
            "workspace root via sub/.. must be protected"
        );

        // 正例：常规子路径放行
        assert!(!is_protected_delete_root(
            Path::new("/data/local/tmp/mio_temp_ok.txt"),
            &dir
        ));
        assert!(!is_protected_delete_root(&dir.join("sub/ok.txt"), &dir));

        let _ = std::fs::remove_dir_all(&dir);
    }

    struct MockStandardAllFilesFs {
        roots: Vec<PathBuf>,
    }

    #[async_trait]
    impl PrivilegedFileBackend for MockStandardAllFilesFs {
        fn is_active(&self) -> bool {
            false
        }
        fn allowed_host_roots(&self) -> Vec<PathBuf> {
            self.roots.clone()
        }
        async fn list_dir(&self, _: &str, _: usize) -> Result<Vec<PrivilegedDirEntry>, String> {
            Err("STANDARD tier must never invoke privileged bridge".into())
        }
        async fn read_bytes(&self, _: &str, _: usize) -> Result<(Vec<u8>, u64), String> {
            Err("STANDARD tier must never invoke privileged bridge".into())
        }
        async fn write_bytes(&self, _: &str, _: &[u8]) -> Result<(), String> {
            Err("STANDARD tier must never invoke privileged bridge".into())
        }
        async fn delete_path(&self, _: &str) -> Result<(), String> {
            Err("STANDARD tier must never invoke privileged bridge".into())
        }
        async fn move_path(&self, _: &str, _: &str) -> Result<(), String> {
            Err("STANDARD tier must never invoke privileged bridge".into())
        }
    }

    #[tokio::test]
    async fn standard_all_files_allows_shared_storage_and_blocks_outside_or_strict() {
        use crate::workspace_files::{WorkspaceListFilesTool, WorkspaceWriteFileTool};

        let base = std::env::temp_dir().join(format!("mio-allfiles-test-{}", uuid::Uuid::new_v4()));
        let shared = base.join("shared_storage");
        let ws = shared.join("Mio");
        let downloads = shared.join("Download");
        let outside = base.join("system_app");
        std::fs::create_dir_all(&ws).unwrap();
        std::fs::create_dir_all(&downloads).unwrap();
        std::fs::create_dir_all(&outside).unwrap();
        std::fs::write(downloads.join("hello.txt"), "from_downloads").unwrap();
        std::fs::write(outside.join("secret.apk"), "restricted").unwrap();

        let backend = Arc::new(MockStandardAllFilesFs {
            roots: vec![shared.clone()],
        });
        let ctx_off = ToolCallContext {
            workspace_root: ws.clone(),
            sandbox_mode: SandboxMode::Off,
            privileged_files: Some(backend.clone()),
            ..ToolCallContext::default()
        };

        // 1. 标准档 + 全文件访问：列出、读取、写入共享存储下的绝对路径（不走 ADB/Root 桥）
        let mut list_args = Map::new();
        list_args.insert("path".into(), json!(downloads.to_string_lossy().to_string()));
        let listed = WorkspaceListFilesTool.invoke(&list_args, &ctx_off).await;
        assert!(!listed.is_error, "list shared dir should succeed: {}", listed.text);
        assert!(listed.text.contains("hello.txt"), "got: {}", listed.text);

        let mut read_args = Map::new();
        read_args.insert(
            "path".into(),
            json!(downloads.join("hello.txt").to_string_lossy().to_string()),
        );
        let read_ok = WorkspaceReadFileTool.invoke(&read_args, &ctx_off).await;
        assert!(!read_ok.is_error, "read shared file should succeed: {}", read_ok.text);
        assert_eq!(read_ok.text.trim(), "from_downloads");

        let out_file = downloads.join("written.txt");
        let mut write_args = Map::new();
        write_args.insert("path".into(), json!(out_file.to_string_lossy().to_string()));
        write_args.insert("content".into(), json!("ok_direct"));
        let write_ok = WorkspaceWriteFileTool.invoke(&write_args, &ctx_off).await;
        assert!(!write_ok.is_error, "write shared file should succeed: {}", write_ok.text);
        assert_eq!(std::fs::read_to_string(&out_file).unwrap(), "ok_direct");

        // 2. 越出共享存储根的系统目录必须明确报错，绝不能静默剥掉 '/' 写进工作区
        let mut outside_read = Map::new();
        outside_read.insert(
            "path".into(),
            json!(outside.join("secret.apk").to_string_lossy().to_string()),
        );
        let read_denied = WorkspaceReadFileTool.invoke(&outside_read, &ctx_off).await;
        assert!(read_denied.is_error, "outside path must be rejected");

        let mut sys_write = Map::new();
        sys_write.insert("path".into(), json!("/data/app/should_not_create.txt"));
        sys_write.insert("content".into(), json!("nope"));
        let write_denied = WorkspaceWriteFileTool.invoke(&sys_write, &ctx_off).await;
        assert!(write_denied.is_error, "disallowed host abs path must be rejected");
        assert!(
            !ws.join("data/app/should_not_create.txt").exists(),
            "must never silently strip leading '/' and write into workspace"
        );

        // 3. 严格沙箱下即使授予全文件访问也必须 Fail-Closed 拒绝访问工作区外目录
        let ctx_strict = ToolCallContext {
            workspace_root: ws.clone(),
            sandbox_mode: SandboxMode::Strict,
            privileged_files: Some(backend),
            ..ToolCallContext::default()
        };
        let strict_denied = WorkspaceReadFileTool.invoke(&read_args, &ctx_strict).await;
        assert!(strict_denied.is_error, "strict sandbox must block shared storage");

        let _ = std::fs::remove_dir_all(&base);
    }

    #[test]
    fn cross_device_raw_os_error_is_platform_gated_and_copy_is_exclusive() {
        // T1-C3: Linux/Android errno 17 is EEXIST, NOT EXDEV (18)
        assert!(!is_cross_device_raw_os_error(17, false));
        assert!(is_cross_device_raw_os_error(18, false));
        assert!(is_cross_device_raw_os_error(17, true));
        assert!(!is_cross_device_raw_os_error(18, true));

        let base = std::env::temp_dir().join(format!("mio-t1c3-{}", uuid::Uuid::new_v4()));
        let src = base.join("src_dir");
        let dst = base.join("existing_dst");
        std::fs::create_dir_all(&src).unwrap();
        std::fs::create_dir_all(&dst).unwrap();
        std::fs::write(src.join("a.txt"), "src").unwrap();
        let precious = dst.join("precious.txt");
        std::fs::write(&precious, "keep").unwrap();

        let err = copy_dir_recursive_no_symlinks(&src, &dst).unwrap_err();
        assert_eq!(err.kind(), std::io::ErrorKind::AlreadyExists);
        assert!(precious.is_file(), "pre-existing dst must NEVER be wiped on collision");

        let src_file = base.join("src.txt");
        std::fs::write(&src_file, "new").unwrap();
        let file_err = copy_file_exclusive(&src_file, &precious).unwrap_err();
        assert_eq!(file_err.kind(), std::io::ErrorKind::AlreadyExists);
        assert_eq!(std::fs::read_to_string(&precious).unwrap(), "keep");

        let _ = std::fs::remove_dir_all(&base);
    }

    #[test]
    fn protected_roots_cover_android_mount_aliases_and_host_top_level_dirs() {
        for p in [
            "/mnt",
            "/mnt/user/0/primary",
            "/data/media/0",
            "/storage/self/primary",
            "/data/adb",
            "/odm",
            "/system_ext",
            "/apex",
        ] {
            assert!(is_protected_normalized_root(p), "must protect {p}");
        }
        for p in [
            "/system_ext",
            "/data_mirror",
            "/acct",
            "/linkerconfig",
            "/metadata",
            "/oem",
            "/config",
            "/d",
            "/debug_ramdisk",
        ] {
            assert!(is_host_system_abs_path(p), "must flag host top-level {p}");
        }
    }

    #[test]
    fn dangling_root_itself_is_rejected_by_resolve_under_allowed_root() {
        let base = std::env::temp_dir().join(format!("mio-t1i1-unit-{}", uuid::Uuid::new_v4()));
        let outside = base.join("outside");
        std::fs::create_dir_all(&outside).unwrap();
        let root_link = base.join("dangling_root");
        #[cfg(unix)]
        let linked = std::os::unix::fs::symlink(&outside, &root_link).is_ok();
        #[cfg(windows)]
        let linked = std::os::windows::fs::symlink_dir(&outside, &root_link).is_ok()
            || std::process::Command::new("cmd")
                .args([
                    "/C",
                    "mklink",
                    "/J",
                    &root_link.to_string_lossy(),
                    &outside.to_string_lossy(),
                ])
                .output()
                .map(|o| o.status.success())
                .unwrap_or(false);
        assert!(linked);
        std::fs::remove_dir_all(&outside).unwrap();

        assert!(
            resolve_under_allowed_root_ex(&root_link, &root_link.join("child.txt"), true).is_none(),
            "T1-I1: dangling root itself must fail closed inside resolve_under_allowed_root_ex"
        );
        let _ = std::fs::remove_dir_all(&base);
    }
}

