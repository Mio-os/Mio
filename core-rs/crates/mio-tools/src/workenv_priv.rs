//! 工作区文件工具的跨 UID 特权文件桥透明回退层：
//! - 严格沙箱（`SandboxMode::Strict`）下永不放行外部路径或特权通道（Fail-Closed）；
//! - 非严格沙箱下普通工作区文件 100% 走原生 `std::fs` 零开销直通；
//! - 仅当本地 IO 失败（权限不足 / 跨 UID 路径不可见）且宿主机已激活 `PrivilegedFileBackend` 时自动走特权通道。

use crate::platform::PrivilegedFileBackend;
use crate::registry::{resolve_safe_path, ToolCallContext, ToolResult};
use crate::workenv_files::fmt_bytes;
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
            | "/vendor"
            | "/product"
            | "/data"
            | "/data/data"
            | "/data/user"
            | "/data/user/0"
            | "/proc"
            | "/dev"
            | "/sys"
            | "/etc"
            | "/sdcard"
            | "/storage"
            | "/storage/emulated"
            | "/storage/emulated/0"
    )
}

pub(crate) fn resolve_tool_path(ctx: &ToolCallContext, rel: &str) -> Result<PathBuf, String> {
    let trimmed = rel.trim();
    if trimmed.contains('\0') {
        return Err("路径包含非法空字节。".to_string());
    }
    if active_privileged(ctx).is_some() && !trimmed.is_empty() {
        let p = Path::new(trimmed);
        if p.is_absolute() {
            return Ok(p.to_path_buf());
        }
    }
    resolve_safe_path(&ctx.workspace_root, rel)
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
        if norm_target == norm_ws
            || (cfg!(windows) && norm_target.eq_ignore_ascii_case(&norm_ws))
        {
            return true;
        }
    }
    if let Ok(canon_target) = std::fs::canonicalize(target) {
        if let Ok(canon_ws) = std::fs::canonicalize(workspace_root) {
            if canon_target == canon_ws {
                return true;
            }
        }
        let (canon_norm, _) = lexical_normalize_slash(&canon_target);
        if is_protected_normalized_root(&canon_norm) {
            return true;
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
        let max_lines = limit.unwrap_or(crate::workenv_files::READ_DEFAULT_LIMIT_LINES).max(1);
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
            let clipped = crate::workenv_files::truncate_long_line(line);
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
        .map(|l| crate::workenv_files::truncate_long_line(l).into_owned())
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
    use crate::workenv_files::WorkEnvReadFileTool;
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
        let tool = WorkEnvReadFileTool;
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
}

