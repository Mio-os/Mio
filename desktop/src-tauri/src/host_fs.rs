use serde::Serialize;
use std::collections::HashSet;
use std::fs;
use std::path::{Path, PathBuf};
use tauri::{AppHandle, Manager};

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct HostDirectoryRootDto {
    pub id: String,
    pub label: String,
    pub path: String,
    pub is_default: bool,
    pub is_workspace: bool,
    pub accessible: bool,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct HostDirectoryRootsDto {
    pub os_name: String,
    pub default_path: String,
    pub roots: Vec<HostDirectoryRootDto>,
    pub host_access_granted: bool,
    pub permission_hint: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct HostDirectoryEntryDto {
    pub name: String,
    pub path: String,
    pub is_directory: bool,
    pub size_bytes: Option<u64>,
    pub has_project_instructions: bool,
    pub writable: bool,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct HostDirectoryListingDto {
    pub current_path: String,
    pub parent_path: Option<String>,
    pub entries: Vec<HostDirectoryEntryDto>,
    pub can_create: bool,
    pub error: Option<String>,
}

/// 规范化宿主机目录路径：把 Windows 裸盘符 `D:` 自动补齐为 `D:\`。
pub fn normalize_dir_path(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.len() == 2
        && trimmed.as_bytes()[0].is_ascii_alphabetic()
        && trimmed.as_bytes()[1] == b':'
    {
        return format!("{trimmed}\\");
    }
    trimmed.to_string()
}

fn push_root(
    roots: &mut Vec<HostDirectoryRootDto>,
    seen: &mut HashSet<String>,
    id: &str,
    label: &str,
    path: PathBuf,
    is_default: bool,
) {
    if !path.is_dir() {
        return;
    }
    let text = path.to_string_lossy().into_owned();
    let key = text.to_ascii_lowercase();
    if !seen.insert(key) {
        return;
    }
    roots.push(HostDirectoryRootDto {
        id: id.to_string(),
        label: label.to_string(),
        path: text,
        is_default,
        is_workspace: false,
        accessible: true,
    });
}

fn has_project_marker(dir: &Path) -> bool {
    dir.join("AGENTS.md").is_file()
        || dir.join("CLAUDE.md").is_file()
        || dir.join(".git").exists()
}

pub fn browse_roots(app: &AppHandle) -> HostDirectoryRootsDto {
    let mut roots = Vec::new();
    let mut seen = HashSet::new();

    if let Ok(home) = app.path().home_dir() {
        push_root(&mut roots, &mut seen, "home", "用户主目录", home, true);
    }
    if let Ok(desktop) = app.path().desktop_dir() {
        push_root(&mut roots, &mut seen, "desktop", "桌面", desktop, false);
    }
    if let Ok(docs) = app.path().document_dir() {
        push_root(&mut roots, &mut seen, "documents", "文档", docs, false);
    }
    if let Ok(downloads) = app.path().download_dir() {
        push_root(&mut roots, &mut seen, "downloads", "下载", downloads, false);
    }

    #[cfg(windows)]
    {
        for letter in b'A'..=b'Z' {
            let drive = format!("{}:\\", letter as char);
            let p = PathBuf::from(&drive);
            if p.is_dir() {
                let is_default = roots.is_empty();
                push_root(
                    &mut roots,
                    &mut seen,
                    &format!("drive-{}", (letter as char).to_ascii_lowercase()),
                    &format!("{}: 盘", letter as char),
                    p,
                    is_default,
                );
            }
        }
    }

    #[cfg(not(windows))]
    {
        let is_default = roots.is_empty();
        push_root(
            &mut roots,
            &mut seen,
            "root",
            "根目录 /",
            PathBuf::from("/"),
            is_default,
        );
    }

    let default_path = roots
        .iter()
        .find(|r| r.is_default)
        .or_else(|| roots.first())
        .map(|r| r.path.clone())
        .unwrap_or_default();

    HostDirectoryRootsDto {
        os_name: std::env::consts::OS.to_string(),
        default_path,
        roots,
        host_access_granted: true,
        permission_hint: None,
    }
}

pub fn list_dirs(app: &AppHandle, raw_path: &str, include_files: bool) -> HostDirectoryListingDto {
    let normalized = normalize_dir_path(raw_path);
    let target = if normalized.is_empty() {
        app.path()
            .home_dir()
            .unwrap_or_else(|_| PathBuf::from("."))
    } else {
        PathBuf::from(&normalized)
    };

    let current_path = target.to_string_lossy().into_owned();
    let parent_path = target
        .parent()
        .map(|p| p.to_string_lossy().into_owned())
        .filter(|p| !p.is_empty() && p != &current_path);

    let read_res = match fs::read_dir(&target) {
        Ok(rd) => rd,
        Err(err) => {
            return HostDirectoryListingDto {
                current_path,
                parent_path,
                entries: Vec::new(),
                can_create: false,
                error: Some(format!("无法读取目录：{err}")),
            };
        }
    };

    let mut entries = Vec::new();
    for item in read_res.flatten() {
        let p = item.path();
        let meta = match item.metadata() {
            Ok(m) => m,
            Err(_) => continue,
        };
        let is_dir = meta.is_dir();
        if !is_dir && !include_files {
            continue;
        }
        let name = item.file_name().to_string_lossy().into_owned();
        if name.is_empty() {
            continue;
        }
        let size_bytes = if is_dir { None } else { Some(meta.len()) };
        let has_proj = is_dir && has_project_marker(&p);
        entries.push(HostDirectoryEntryDto {
            name,
            path: p.to_string_lossy().into_owned(),
            is_directory: is_dir,
            size_bytes,
            has_project_instructions: has_proj,
            writable: !meta.permissions().readonly(),
        });
    }

    entries.sort_by(|a, b| {
        b.is_directory
            .cmp(&a.is_directory)
            .then_with(|| a.name.to_lowercase().cmp(&b.name.to_lowercase()))
    });

    HostDirectoryListingDto {
        current_path,
        parent_path,
        entries,
        can_create: true,
        error: None,
    }
}

pub fn create_dir(parent_path: &str, name: &str) -> Result<String, String> {
    let clean_name = name.trim();
    if clean_name.is_empty()
        || clean_name == "."
        || clean_name == ".."
        || clean_name.contains('/')
        || clean_name.contains('\\')
        || clean_name.contains('\0')
    {
        return Err("文件夹名称不合法".to_string());
    }
    let parent = PathBuf::from(normalize_dir_path(parent_path));
    if !parent.is_dir() {
        return Err("父目录不存在".to_string());
    }
    let next = parent.join(clean_name);
    fs::create_dir(&next).map_err(|e| format!("创建文件夹失败：{e}"))?;
    Ok(next.to_string_lossy().into_owned())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalizes_bare_windows_drive() {
        assert_eq!(normalize_dir_path("D:"), "D:\\");
        assert_eq!(normalize_dir_path(" c: "), "c:\\");
        assert_eq!(normalize_dir_path("D:\\Mine"), "D:\\Mine");
    }

    #[test]
    fn rejects_unsafe_mkdir_names() {
        assert!(create_dir(".", "..").is_err());
        assert!(create_dir(".", "a/b").is_err());
        assert!(create_dir(".", "a\\b").is_err());
    }
}
