//! Linux（Bubblewrap `bwrap`）与 macOS（Seatbelt `sandbox-exec`）OS 级执行沙箱插头：
//! - 纯参数构造器（`build_bwrap_args`、`build_seatbelt_profile`）全平台编译并单测验证；
//! - 严格遵循 Fail-Closed 铁律：未安装 `bwrap` 或缺少 `/usr/bin/sandbox-exec` 时一律返回 `BackendUnavailable`，
//!   绝不静默退回宿主机原生裸 Shell。

use async_trait::async_trait;
use mio_tools::{
    apply_scrubbed_env, verify_contained_cwd, SandboxError, SandboxExecSpec, SandboxExecutor,
    SandboxSpawned, SENSITIVE_ENV_VARS, SENSITIVE_HOME_DIRS,
};
use std::path::{Path, PathBuf};
use std::process::Stdio;
use tokio::process::Command;

fn posix_path_str(p: &Path) -> String {
    p.to_string_lossy().replace('\\', "/")
}

/// 构造 Linux `bwrap` 隔离参数表：只读挂载系统根，仅放行 `sandbox_root` 读写，遮蔽高敏用户目录与凭据，支持一键断网。
pub fn build_bwrap_args(
    sandbox_root: &Path,
    cwd: &Path,
    command: &str,
    home_dir: Option<&Path>,
    allow_network: bool,
) -> Vec<String> {
    let root_s = posix_path_str(sandbox_root);
    let cwd_s = posix_path_str(cwd);
    let mut args = vec![
        "--die-with-parent".to_string(),
        "--unshare-pid".to_string(),
        "--ro-bind".to_string(),
        "/".to_string(),
        "/".to_string(),
        "--dev".to_string(),
        "/dev".to_string(),
        "--proc".to_string(),
        "/proc".to_string(),
        "--tmpfs".to_string(),
        "/tmp".to_string(),
        "--bind".to_string(),
        root_s.clone(),
        root_s,
    ];

    if !allow_network {
        args.push("--unshare-net".to_string());
    }

    if let Some(home) = home_dir {
        for rel in SENSITIVE_HOME_DIRS {
            let target = home.join(rel);
            if target != sandbox_root && !target.starts_with(sandbox_root) {
                args.push("--tmpfs".to_string());
                args.push(posix_path_str(&target));
            }
        }
    }

    for key in SENSITIVE_ENV_VARS {
        args.push("--unsetenv".to_string());
        args.push((*key).to_string());
    }

    args.push("--chdir".to_string());
    args.push(cwd_s);
    args.push("--".to_string());
    args.push("sh".to_string());
    args.push("-c".to_string());
    args.push(command.to_string());
    args
}

/// 构造 macOS Seatbelt（`.sbpl`）策略：默认禁写全盘，仅放行 `sandbox_root` 与 `/tmp`，屏蔽敏感用户凭据目录，可选断网。
pub fn build_seatbelt_profile(
    sandbox_root: &Path,
    home_dir: Option<&Path>,
    allow_network: bool,
) -> String {
    let esc = |p: &Path| {
        posix_path_str(p)
            .replace('\\', "\\\\")
            .replace('"', "\\\"")
    };
    let mut lines = vec![
        "(version 1)".to_string(),
        "(allow default)".to_string(),
        "(deny file-write*)".to_string(),
        format!(
            "(allow file-write* (subpath \"{}\") (subpath \"/tmp\") (subpath \"/private/tmp\") (literal \"/dev/null\"))",
            esc(sandbox_root)
        ),
    ];
    if !allow_network {
        lines.push("(deny network*)".to_string());
    }
    if let Some(home) = home_dir {
        for rel in SENSITIVE_HOME_DIRS {
            let target = home.join(rel);
            if target != sandbox_root && !target.starts_with(sandbox_root) {
                lines.push(format!("(deny file-read* (subpath \"{}\"))", esc(&target)));
            }
        }
    }
    lines.join("\n")
}

fn find_in_path(binary: &str, fixed_candidates: &[&str]) -> Option<PathBuf> {
    for p in fixed_candidates {
        let pb = PathBuf::from(p);
        if pb.is_file() {
            return Some(pb);
        }
    }
    if let Ok(path_var) = std::env::var("PATH") {
        for dir in std::env::split_paths(&path_var) {
            let candidate = dir.join(binary);
            if candidate.is_file() {
                return Some(candidate);
            }
        }
    }
    None
}

fn current_home_dir() -> Option<PathBuf> {
    std::env::var_os("HOME")
        .map(PathBuf::from)
        .filter(|p| p.is_dir())
}

/// Linux Bubblewrap (`bwrap`) 隔离沙箱执行器。
#[derive(Debug, Clone)]
pub struct LinuxBwrapSandboxExecutor {
    bwrap_bin: Option<PathBuf>,
}

impl Default for LinuxBwrapSandboxExecutor {
    fn default() -> Self {
        Self::detect()
    }
}

impl LinuxBwrapSandboxExecutor {
    pub fn detect() -> Self {
        Self {
            bwrap_bin: find_in_path("bwrap", &["/usr/bin/bwrap", "/bin/bwrap"]),
        }
    }

    pub fn with_binary(bin: Option<PathBuf>) -> Self {
        Self { bwrap_bin: bin }
    }
}

#[async_trait]
impl SandboxExecutor for LinuxBwrapSandboxExecutor {
    fn backend_name(&self) -> &str {
        "linux-bwrap"
    }

    fn is_ready(&self) -> bool {
        self.bwrap_bin.is_some()
    }

    fn unavailable_reason(&self) -> Option<String> {
        if self.bwrap_bin.is_some() {
            None
        } else {
            Some("宿主机未安装 bubblewrap (bwrap)，请执行 apt/dnf/pacman install bubblewrap 后重试。".to_string())
        }
    }

    fn shell_summary(&self) -> Option<String> {
        Some("在工作区执行终端命令（当前环境：Linux POSIX sh，支持 Bubblewrap bwrap 内核命名空间沙箱；读写/搜索文件优先用 workenv_read_file/grep/glob/edit_file/apply_patch；支持前台限时等待与超时自动转后台并返回 process_id）。".to_string())
    }

    async fn spawn_sandboxed(&self, spec: &SandboxExecSpec) -> Result<SandboxSpawned, SandboxError> {
        let Some(bwrap) = self.bwrap_bin.as_ref() else {
            return Err(SandboxError::BackendUnavailable {
                backend: self.backend_name().to_string(),
                reason: self.unavailable_reason().unwrap_or_default(),
            });
        };
        let (root_canon, cwd_canon) = verify_contained_cwd(&spec.sandbox_root, &spec.cwd)?;
        let home = current_home_dir();
        let args = build_bwrap_args(
            &root_canon,
            &cwd_canon,
            &spec.command,
            home.as_deref(),
            spec.allow_network,
        );
        let mut cmd = Command::new(bwrap);
        cmd.args(&args)
            .current_dir(&cwd_canon)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .kill_on_drop(true);
        apply_scrubbed_env(&mut cmd, &root_canon, "linux_bwrap");
        for (k, v) in &spec.extra_env {
            if !SENSITIVE_ENV_VARS.iter().any(|s| s.eq_ignore_ascii_case(k)) {
                cmd.env(k, v);
            }
        }
        let child = cmd
            .spawn()
            .map_err(|e| SandboxError::LaunchFailed(format!("启动 bwrap 沙箱失败：{e}")))?;
        Ok(SandboxSpawned::from_tokio_child(child, None))
    }
}

/// macOS Seatbelt (`/usr/bin/sandbox-exec`) 隔离沙箱执行器。
#[derive(Debug, Clone)]
pub struct MacOsSeatbeltSandboxExecutor {
    sandbox_exec_bin: Option<PathBuf>,
}

impl Default for MacOsSeatbeltSandboxExecutor {
    fn default() -> Self {
        Self::detect()
    }
}

impl MacOsSeatbeltSandboxExecutor {
    pub fn detect() -> Self {
        Self {
            sandbox_exec_bin: find_in_path("sandbox-exec", &["/usr/bin/sandbox-exec"]),
        }
    }

    pub fn with_binary(bin: Option<PathBuf>) -> Self {
        Self {
            sandbox_exec_bin: bin,
        }
    }
}

#[async_trait]
impl SandboxExecutor for MacOsSeatbeltSandboxExecutor {
    fn backend_name(&self) -> &str {
        "macos-seatbelt"
    }

    fn is_ready(&self) -> bool {
        self.sandbox_exec_bin.is_some()
    }

    fn unavailable_reason(&self) -> Option<String> {
        if self.sandbox_exec_bin.is_some() {
            None
        } else {
            Some("当前系统缺少 /usr/bin/sandbox-exec，无法启用 macOS Seatbelt 沙箱。".to_string())
        }
    }

    fn shell_summary(&self) -> Option<String> {
        Some("在工作区执行终端命令（当前环境：macOS POSIX sh，支持 Seatbelt 内核沙箱；读写/搜索文件优先用 workenv_read_file/grep/glob/edit_file/apply_patch；支持前台限时等待与超时自动转后台并返回 process_id）。".to_string())
    }

    async fn spawn_sandboxed(&self, spec: &SandboxExecSpec) -> Result<SandboxSpawned, SandboxError> {
        let Some(bin) = self.sandbox_exec_bin.as_ref() else {
            return Err(SandboxError::BackendUnavailable {
                backend: self.backend_name().to_string(),
                reason: self.unavailable_reason().unwrap_or_default(),
            });
        };
        let (root_canon, cwd_canon) = verify_contained_cwd(&spec.sandbox_root, &spec.cwd)?;
        let home = current_home_dir();
        let profile = build_seatbelt_profile(&root_canon, home.as_deref(), spec.allow_network);
        let mut cmd = Command::new(bin);
        cmd.args(["-p", &profile, "sh", "-c", &spec.command])
            .current_dir(&cwd_canon)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .kill_on_drop(true);
        apply_scrubbed_env(&mut cmd, &root_canon, "macos_seatbelt");
        for (k, v) in &spec.extra_env {
            if !SENSITIVE_ENV_VARS.iter().any(|s| s.eq_ignore_ascii_case(k)) {
                cmd.env(k, v);
            }
        }
        let child = cmd
            .spawn()
            .map_err(|e| SandboxError::LaunchFailed(format!("启动 Seatbelt 沙箱失败：{e}")))?;
        Ok(SandboxSpawned::from_tokio_child(child, None))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bwrap_args_enforce_ro_root_rw_sandbox_and_network_isolation() {
        let args = build_bwrap_args(
            Path::new("/srv/mio/ws1"),
            Path::new("/srv/mio/ws1/sub"),
            "ls -la",
            Some(Path::new("/home/ubuntu")),
            false,
        );
        assert!(args.contains(&"--ro-bind".to_string()));
        assert!(args.contains(&"--unshare-net".to_string()));
        assert!(args.contains(&"--die-with-parent".to_string()));
        assert!(args.contains(&"/srv/mio/ws1".to_string()));
        assert!(args.contains(&"/home/ubuntu/.ssh".to_string()));
        assert!(args.contains(&"OPENAI_API_KEY".to_string()));
        assert_eq!(args.last().map(String::as_str), Some("ls -la"));
    }

    #[test]
    fn seatbelt_profile_denies_write_network_and_sensitive_home_dirs() {
        let profile = build_seatbelt_profile(
            Path::new("/Users/dev/project"),
            Some(Path::new("/Users/dev")),
            false,
        );
        assert!(profile.contains("(deny file-write*)"));
        assert!(profile.contains("(allow file-write* (subpath \"/Users/dev/project\")"));
        assert!(profile.contains("(deny network*)"));
        assert!(profile.contains("(deny file-read* (subpath \"/Users/dev/.ssh\"))"));
    }

    #[tokio::test]
    async fn missing_bwrap_or_seatbelt_fails_closed() {
        let linux = LinuxBwrapSandboxExecutor::with_binary(None);
        assert!(!linux.is_ready());
        let spec = SandboxExecSpec {
            sandbox_root: std::env::temp_dir(),
            cwd: std::env::temp_dir(),
            command: "echo hi".to_string(),
            workenv_id: None,
            allow_network: true,
            extra_env: Default::default(),
        };
        let err = linux.spawn_sandboxed(&spec).await.err().expect("must fail closed");
        assert!(matches!(err, SandboxError::BackendUnavailable { .. }));

        let mac = MacOsSeatbeltSandboxExecutor::with_binary(None);
        assert!(!mac.is_ready());
        let err2 = mac.spawn_sandboxed(&spec).await.err().expect("must fail closed");
        assert!(matches!(err2, SandboxError::BackendUnavailable { .. }));
    }
}
