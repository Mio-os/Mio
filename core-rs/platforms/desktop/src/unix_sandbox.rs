//! Linux（优先 Bubblewrap `bwrap`，缺省自动采用内核原生 **Landlock LSM** 零外部依赖）
//! 与 macOS（Seatbelt `sandbox-exec`）OS 级执行沙箱插头：
//! - 纯规则构造器（`build_bwrap_args`、`LinuxLandlockPolicy::build`、`build_seatbelt_profile`）全平台编译并单测验证；
//! - 严格遵循 Fail-Closed 铁律：既无 `bwrap` 且内核不支持 Landlock，或缺少 `/usr/bin/sandbox-exec` 时，
//!   一律返回 `BackendUnavailable`，绝不静默退回宿主机原生裸 Shell。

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
/// `check_exists == true` 时仅对宿主机上实际存在的高敏目录加 `--tmpfs` 遮蔽，避免只读 `/` 下 `mkdir` 失败。
pub fn build_bwrap_args_checked(
    sandbox_root: &Path,
    cwd: &Path,
    command: &str,
    home_dir: Option<&Path>,
    allow_network: bool,
    check_exists: bool,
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
            if target != sandbox_root
                && !target.starts_with(sandbox_root)
                && (!check_exists || target.exists())
            {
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

/// 构造 Linux `bwrap` 隔离参数表（纯规则构造器，不检查宿主机目录存在性）。
pub fn build_bwrap_args(
    sandbox_root: &Path,
    cwd: &Path,
    command: &str,
    home_dir: Option<&Path>,
    allow_network: bool,
) -> Vec<String> {
    build_bwrap_args_checked(sandbox_root, cwd, command, home_dir, allow_network, false)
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

/// Linux 内核原生 Landlock LSM 沙箱策略（全平台可测；运行时由 `pre_exec` 在 Linux 5.13+ 内核中直接强制执行，零外部依赖）：
/// - 只读放行标准系统目录（`/usr`, `/bin`, `/sbin`, `/lib`, `/lib64`, `/etc`, `/dev`, `/proc`），
///   **隐式拒绝** 读取或写入 `$HOME` 下任何沙箱外敏感文件（如 `~/.ssh`、`~/.aws`、`~/.gnupg`）；
/// - 仅对 `sandbox_root` 与 `/tmp` 授读写权限；
/// - `deny_network == true` 时在 Landlock ABI v4+ 上拦截出站 TCP 连接。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LinuxLandlockPolicy {
    pub read_only_paths: Vec<String>,
    pub read_write_paths: Vec<String>,
    pub deny_network: bool,
}

impl LinuxLandlockPolicy {
    pub fn build(sandbox_root: &Path, allow_network: bool) -> Self {
        let root_s = posix_path_str(sandbox_root);
        let read_only_paths = vec![
            "/usr".to_string(),
            "/bin".to_string(),
            "/sbin".to_string(),
            "/lib".to_string(),
            "/lib64".to_string(),
            "/etc".to_string(),
            "/dev".to_string(),
            "/proc".to_string(),
        ];
        let mut read_write_paths = vec![root_s, "/tmp".to_string(), "/dev/null".to_string()];
        read_write_paths.dedup();
        Self {
            read_only_paths,
            read_write_paths,
            deny_network: !allow_network,
        }
    }
}

#[cfg(target_os = "linux")]
fn probe_linux_landlock_supported() -> bool {
    use landlock::{Access, AccessFs, Ruleset, RulesetAttr, ABI};
    let abi = ABI::V5;
    Ruleset::default()
        .handle_access(AccessFs::from_all(abi))
        .and_then(|r| r.create())
        .is_ok()
}

#[cfg(not(target_os = "linux"))]
fn probe_linux_landlock_supported() -> bool {
    false
}

#[cfg(target_os = "linux")]
fn apply_linux_landlock(policy: &LinuxLandlockPolicy) -> std::io::Result<()> {
    use landlock::{
        path_beneath_rules, Access, AccessFs, AccessNet, Ruleset, RulesetAttr,
        RulesetCreatedAttr, RulesetStatus, ABI,
    };
    let abi = ABI::V5;
    let mut ruleset = Ruleset::default()
        .handle_access(AccessFs::from_all(abi))
        .map_err(|e| std::io::Error::other(format!("landlock handle fs failed: {e}")))?;
    if policy.deny_network {
        ruleset = ruleset
            .handle_access(AccessNet::from_all(abi))
            .map_err(|e| std::io::Error::other(format!("landlock handle net failed: {e}")))?;
    }
    let ro_access = AccessFs::from_read(abi);
    let rw_dir_access = AccessFs::from_all(abi);
    let rw_file_access = AccessFs::ReadFile | AccessFs::WriteFile;
    let ro_existing: Vec<&str> = policy
        .read_only_paths
        .iter()
        .map(String::as_str)
        .filter(|p| Path::new(p).exists())
        .collect();
    let mut rw_dirs: Vec<&str> = Vec::new();
    let mut rw_files: Vec<&str> = Vec::new();
    for p in policy.read_write_paths.iter().map(String::as_str) {
        let path = Path::new(p);
        if path.is_dir() {
            rw_dirs.push(p);
        } else if path.exists() {
            rw_files.push(p);
        }
    }
    let status = ruleset
        .create()
        .map_err(|e| std::io::Error::other(format!("landlock create failed: {e}")))?
        .add_rules(path_beneath_rules(ro_existing, ro_access))
        .map_err(|e| std::io::Error::other(format!("landlock ro rules failed: {e}")))?
        .add_rules(path_beneath_rules(rw_dirs, rw_dir_access))
        .map_err(|e| std::io::Error::other(format!("landlock rw dir rules failed: {e}")))?
        .add_rules(path_beneath_rules(rw_files, rw_file_access))
        .map_err(|e| std::io::Error::other(format!("landlock rw file rules failed: {e}")))?
        .restrict_self()
        .map_err(|e| std::io::Error::other(format!("landlock restrict_self failed: {e}")))?;
    if matches!(status.ruleset, RulesetStatus::NotEnforced) {
        return Err(std::io::Error::other(
            "Linux 内核未启用 Landlock LSM，拒绝降级执行",
        ));
    }
    if policy.deny_network && matches!(status.ruleset, RulesetStatus::PartiallyEnforced) {
        return Err(std::io::Error::other(
            "Linux 内核 Landlock 版本不支持断网隔离（需 ABI v4+ / Linux 6.7+），拒绝降级放行联网",
        ));
    }
    Ok(())
}

/// Linux 隔离沙箱执行器：优先 Bubblewrap (`bwrap`)，若未安装则自动采用内核原生 Landlock LSM（零外部依赖）；
/// 二者均不可用时严格 Fail-Closed。
#[derive(Debug, Clone)]
pub struct LinuxBwrapSandboxExecutor {
    bwrap_bin: Option<PathBuf>,
    landlock_supported: bool,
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
            landlock_supported: probe_linux_landlock_supported(),
        }
    }

    pub fn with_binary(bin: Option<PathBuf>) -> Self {
        Self {
            bwrap_bin: bin,
            landlock_supported: false,
        }
    }

    pub fn with_capabilities(bwrap_bin: Option<PathBuf>, landlock_supported: bool) -> Self {
        Self {
            bwrap_bin,
            landlock_supported,
        }
    }
}

#[async_trait]
impl SandboxExecutor for LinuxBwrapSandboxExecutor {
    fn backend_name(&self) -> &str {
        if self.bwrap_bin.is_some() {
            "linux-bwrap"
        } else if self.landlock_supported {
            "linux-landlock"
        } else {
            "linux-bwrap"
        }
    }

    fn is_ready(&self) -> bool {
        self.bwrap_bin.is_some() || self.landlock_supported
    }

    fn unavailable_reason(&self) -> Option<String> {
        if self.is_ready() {
            None
        } else {
            Some("宿主机未安装 bubblewrap (bwrap) 且内核未启用 Landlock LSM（需 Linux 5.13+），请安装 bubblewrap 或升级内核后重试。".to_string())
        }
    }

    fn shell_summary(&self) -> Option<String> {
        let mode = if self.bwrap_bin.is_some() {
            "Bubblewrap bwrap 内核命名空间沙箱"
        } else {
            "Linux Landlock LSM 原生内核沙箱"
        };
        Some(format!("在工作区执行终端命令（当前环境：Linux POSIX sh，支持 {mode}；读写/搜索文件优先用 workenv_read_file/grep/glob/edit_file/apply_patch；支持前台限时等待与超时自动转后台并返回 process_id）。"))
    }

    async fn spawn_sandboxed(&self, spec: &SandboxExecSpec) -> Result<SandboxSpawned, SandboxError> {
        let (root_canon, cwd_canon) = verify_contained_cwd(&spec.sandbox_root, &spec.cwd)?;
        if let Some(bwrap) = self.bwrap_bin.as_ref() {
            let home = current_home_dir();
            let args = build_bwrap_args_checked(
                &root_canon,
                &cwd_canon,
                &spec.command,
                home.as_deref(),
                spec.allow_network,
                true,
            );
            let mut cmd = Command::new(bwrap);
            cmd.args(&args)
                .current_dir(&cwd_canon)
                .stdin(Stdio::piped())
                .stdout(Stdio::piped())
                .stderr(Stdio::piped())
                .kill_on_drop(true);
            #[cfg(unix)]
            {
                cmd.process_group(0);
            }
            apply_scrubbed_env(&mut cmd, &root_canon, "linux_bwrap");
            for (k, v) in &spec.extra_env {
                if !SENSITIVE_ENV_VARS.iter().any(|s| s.eq_ignore_ascii_case(k)) {
                    cmd.env(k, v);
                }
            }
            let child = cmd
                .spawn()
                .map_err(|e| SandboxError::LaunchFailed(format!("启动 bwrap 沙箱失败：{e}")))?;
            return Ok(SandboxSpawned::from_tokio_child(child, None));
        }

        if self.landlock_supported {
            #[cfg(target_os = "linux")]
            {
                let policy = LinuxLandlockPolicy::build(&root_canon, spec.allow_network);
                let mut cmd = Command::new("sh");
                cmd.args(["-c", &spec.command])
                    .current_dir(&cwd_canon)
                    .stdin(Stdio::piped())
                    .stdout(Stdio::piped())
                    .stderr(Stdio::piped())
                    .kill_on_drop(true);
                cmd.process_group(0);
                apply_scrubbed_env(&mut cmd, &root_canon, "linux_landlock");
                for (k, v) in &spec.extra_env {
                    if !SENSITIVE_ENV_VARS.iter().any(|s| s.eq_ignore_ascii_case(k)) {
                        cmd.env(k, v);
                    }
                }
                unsafe {
                    cmd.pre_exec(move || apply_linux_landlock(&policy));
                }
                let child = cmd.spawn().map_err(|e| {
                    SandboxError::LaunchFailed(format!("启动 Landlock 原生沙箱失败：{e}"))
                })?;
                return Ok(SandboxSpawned::from_tokio_child(child, None));
            }
        }

        Err(SandboxError::BackendUnavailable {
            backend: self.backend_name().to_string(),
            reason: self.unavailable_reason().unwrap_or_default(),
        })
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
        #[cfg(unix)]
        {
            cmd.process_group(0);
        }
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

    #[test]
    fn landlock_policy_allows_system_ro_sandbox_rw_and_omits_home_secrets() {
        let policy = LinuxLandlockPolicy::build(Path::new("/srv/mio/ws1"), false);
        assert!(policy.read_only_paths.iter().any(|p| p == "/usr"));
        assert!(policy.read_write_paths.iter().any(|p| p == "/srv/mio/ws1"));
        assert!(policy.read_write_paths.iter().any(|p| p == "/dev/null"));
        assert!(!policy.read_only_paths.iter().any(|p| p.contains("home")));
        assert!(policy.deny_network);

        let missing_home = std::env::temp_dir().join(format!("mio_bwrap_missing_{}", std::process::id()));
        let checked = build_bwrap_args_checked(
            Path::new("/srv/mio/ws1"),
            Path::new("/srv/mio/ws1"),
            "echo ok",
            Some(&missing_home),
            true,
            true,
        );
        assert!(
            !checked.iter().any(|a| a.contains(".ssh")),
            "check_exists=true must skip non-existent sensitive dirs under read-only root"
        );

        let ll_exec = LinuxBwrapSandboxExecutor::with_capabilities(None, true);
        assert_eq!(ll_exec.backend_name(), "linux-landlock");
        assert!(ll_exec.is_ready());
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
