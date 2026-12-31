//! 桌面/服务端宿主机文件系统 OS 原语实现（Windows 盘符与 USERPROFILE / Unix `/` 与 HOME）。

use mio_model::HostDirectoryRoot;
use mio_tools::HostOsFsEnv;
use std::path::PathBuf;

/// 桌面与独立服务端默认的宿主机文件系统 OS 原语插头。
#[derive(Debug, Default, Clone, Copy)]
pub struct DesktopHostOsFsEnv;

impl HostOsFsEnv for DesktopHostOsFsEnv {
    fn os_display_name(&self) -> &'static str {
        match std::env::consts::OS {
            "windows" => "Windows",
            "macos" => "macOS",
            "linux" => "Linux",
            "android" => "Android",
            other => other,
        }
    }

    fn home_dir(&self) -> Option<PathBuf> {
        #[cfg(target_os = "windows")]
        {
            std::env::var_os("USERPROFILE")
                .or_else(|| std::env::var_os("HOME"))
                .map(PathBuf::from)
        }
        #[cfg(not(target_os = "windows"))]
        {
            std::env::var_os("HOME").map(PathBuf::from)
        }
    }

    fn system_roots(&self) -> Vec<HostDirectoryRoot> {
        #[cfg(target_os = "windows")]
        {
            let mut roots = Vec::new();
            for letter in b'A'..=b'Z' {
                let drive = format!("{}:\\", letter as char);
                let p = std::path::Path::new(&drive);
                if p.is_dir() && std::fs::read_dir(p).is_ok() {
                    let display = format!("{}:/", letter as char);
                    let label = format!("{}:", letter as char);
                    roots.push(HostDirectoryRoot {
                        id: format!("drive_{label}"),
                        label,
                        path: display,
                        is_default: false,
                        is_workspace: false,
                        accessible: true,
                    });
                }
            }
            roots
        }
        #[cfg(not(target_os = "windows"))]
        {
            vec![HostDirectoryRoot {
                id: "host_root".to_string(),
                label: "根目录 (/)".to_string(),
                path: "/".to_string(),
                is_default: false,
                is_workspace: false,
                accessible: true,
            }]
        }
    }

    fn normalize_bare_drive(&self, trimmed: &str) -> String {
        #[cfg(target_os = "windows")]
        {
            let b = trimmed.as_bytes();
            if b.len() == 2 && b[0].is_ascii_alphabetic() && b[1] == b':' {
                return format!("{trimmed}\\");
            }
        }
        trimmed.to_string()
    }

    fn path_eq_ignore_case(&self) -> bool {
        cfg!(target_os = "windows")
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn desktop_host_os_fs_env_exposes_os_roots_and_drive_normalization() {
        let env = DesktopHostOsFsEnv;
        assert!(!env.os_display_name().is_empty());
        let roots = env.system_roots();
        assert!(!roots.is_empty());

        #[cfg(target_os = "windows")]
        {
            assert_eq!(env.os_display_name(), "Windows");
            assert!(env.path_eq_ignore_case());
            assert_eq!(env.normalize_bare_drive("C:"), r"C:\");
            assert_eq!(env.normalize_bare_drive("c:"), r"c:\");
            assert_eq!(env.normalize_bare_drive("C:/Users"), "C:/Users");
            assert!(roots.iter().any(|r| r.id.starts_with("drive_")));
            if std::env::var_os("USERPROFILE").is_some() || std::env::var_os("HOME").is_some() {
                assert!(env.home_dir().is_some());
            }
        }
        #[cfg(not(target_os = "windows"))]
        {
            assert!(!env.path_eq_ignore_case());
            assert_eq!(env.normalize_bare_drive("C:"), "C:");
            assert_eq!(env.normalize_bare_drive("c:"), "c:");
            assert!(roots.iter().any(|r| r.id == "host_root" && r.path == "/"));
            if std::env::var_os("HOME").is_some() {
                assert!(env.home_dir().is_some());
            }
        }
    }
}
