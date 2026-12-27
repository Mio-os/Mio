//! 全平台统一执行沙箱插座（公共核零 OS 分支）：
//! - 公共核仅定义 `SandboxExecSpec` / `SandboxExecutor` / `SandboxSpawned` 与凭据清洗规则；
//! - 各平台（Android 无外挂 PRoot / Windows Low-IL 受限令牌 + Job Object / Linux `bwrap` / macOS Seatbelt）
//!   各自在 `core-rs/platforms/*` 实现 `SandboxExecutor` 并在启动时经 `PlatformAdapters` 注入。
//! - 铁律（Fail-Closed）：开启 `SandboxMode::Strict` 时，底座不可用一律返回 `SandboxError::BackendUnavailable`，
//!   绝不允许静默降级为宿主机原生裸 Shell。

use async_trait::async_trait;
use std::collections::BTreeMap;
use std::fmt;
use std::path::{Path, PathBuf};
use tokio::io::{AsyncRead, AsyncWrite};
use tokio::sync::Mutex as AsyncMutex;

/// 沙箱与受限子进程一律剥离的高敏凭据环境变量（单源权威）。
pub const SENSITIVE_ENV_VARS: &[&str] = &[
    "OPENAI_API_KEY",
    "ANTHROPIC_API_KEY",
    "GEMINI_API_KEY",
    "GOOGLE_API_KEY",
    "DEEPSEEK_API_KEY",
    "AWS_ACCESS_KEY_ID",
    "AWS_SECRET_ACCESS_KEY",
    "AWS_SESSION_TOKEN",
    "GITHUB_TOKEN",
    "GH_TOKEN",
    "NPM_TOKEN",
    "MIO_SERVER_TOKEN",
];

/// Linux / macOS 沙箱需遮蔽的高敏用户家目录子路径（单源权威）。
pub const SENSITIVE_HOME_DIRS: &[&str] = &[".ssh", ".aws", ".gnupg", ".kube", ".docker"];

/// 单次受限命令启动规格（由公共层校验路径后传给平台插头）。
#[derive(Debug, Clone)]
pub struct SandboxExecSpec {
    /// 沙箱唯一允许读写的根目录（已由 `PathGuard` 规范化并确认存在）。
    pub sandbox_root: PathBuf,
    /// 命令启动工作目录（必位于 `sandbox_root` 内部）。
    pub cwd: PathBuf,
    /// 原始 Shell 命令文本。
    pub command: String,
    /// 可选绑定的工作环境 / 容器 ID（如 Android PRoot 环境 ID）。
    pub workenv_id: Option<String>,
    /// 是否允许外网访问（`false` 时在支持的底座上断网）。
    pub allow_network: bool,
    /// 附加上下文环境变量（绝不含高敏凭据）。
    pub extra_env: BTreeMap<String, String>,
}

/// 平台特权 Shell（Android ADB / Root）单次执行结果。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PrivilegedExecOutcome {
    pub exit_code: i32,
    pub output: String,
    pub timed_out: bool,
}

/// 沙箱启动失败分类（严格区分“底座未就绪/未安装”、“特权未启用”与“运行时拉起错误”）。
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SandboxError {
    BackendUnavailable { backend: String, reason: String },
    PrivilegeUnavailable(String),
    LaunchFailed(String),
}

impl fmt::Display for SandboxError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::BackendUnavailable { backend, reason } => {
                write!(f, "沙箱底座不可用（{backend}）：{reason}")
            }
            Self::PrivilegeUnavailable(msg) => write!(f, "{msg}"),
            Self::LaunchFailed(msg) => write!(f, "沙箱进程启动失败：{msg}"),
        }
    }
}

impl std::error::Error for SandboxError {}

/// 跨平台沙箱子进程生命周期句柄（屏蔽 `tokio::process::Child` 与 Win32 `CreateProcessAsUserW` 句柄差异）。
#[async_trait]
pub trait SandboxChildHandle: Send + Sync {
    async fn wait(&self) -> Result<i32, String>;
    async fn kill(&self) -> Result<(), String>;
}

/// 由平台沙箱插头成功拉起的受管子进程。
pub struct SandboxSpawned {
    pub stdin: Option<Box<dyn AsyncWrite + Unpin + Send>>,
    pub stdout: Option<Box<dyn AsyncRead + Unpin + Send>>,
    pub stderr: Option<Box<dyn AsyncRead + Unpin + Send>>,
    pub handle: Box<dyn SandboxChildHandle>,
}

/// 跨平台强杀指定 PID 的整棵子进程树（Windows 用 `taskkill /PID <pid> /T /F`，Unix 用进程组 + `pkill`）。
pub(crate) async fn kill_process_tree(pid: u32) {
    #[cfg(target_os = "windows")]
    {
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        let mut cmd = tokio::process::Command::new("taskkill");
        cmd.args(["/PID", &pid.to_string(), "/T", "/F"])
            .stdin(std::process::Stdio::null())
            .stdout(std::process::Stdio::null())
            .stderr(std::process::Stdio::null()) // best-effort: 进程可能已先退出，taskkill 返回非零属常态
            .creation_flags(CREATE_NO_WINDOW)
            .kill_on_drop(true);
        let _ = tokio::time::timeout(std::time::Duration::from_secs(2), cmd.status()).await;
    }
    #[cfg(not(target_os = "windows"))]
    {
        let pid_s = pid.to_string();
        // 先清直接子进程，再按进程组（process_group(0) 建立）与主 PID 强杀，杜绝孙进程残留
        for (bin, args) in [
            ("pkill", vec!["-9".to_string(), "-P".to_string(), pid_s.clone()]),
            ("kill", vec!["-9".to_string(), format!("-{pid_s}")]),
            ("kill", vec!["-9".to_string(), pid_s]),
        ] {
            let mut cmd = tokio::process::Command::new(bin);
            cmd.args(&args)
                .stdin(std::process::Stdio::null())
                .stdout(std::process::Stdio::null())
                .stderr(std::process::Stdio::null()) // best-effort: 子进程或进程组可能已先退出
                .kill_on_drop(true);
            let _ = tokio::time::timeout(std::time::Duration::from_secs(1), cmd.status()).await;
        }
    }
}

struct TokioChildHandle {
    child: AsyncMutex<tokio::process::Child>,
    _guard: Option<Box<dyn Send + Sync>>,
}

#[async_trait]
impl SandboxChildHandle for TokioChildHandle {
    async fn wait(&self) -> Result<i32, String> {
        let mut child = self.child.lock().await;
        let status = child
            .wait()
            .await
            .map_err(|e| format!("等待子进程退出失败：{e}"))?;
        Ok(status.code().unwrap_or(-1))
    }

    async fn kill(&self) -> Result<(), String> {
        let mut child = self.child.lock().await;
        if let Some(pid) = child.id() {
            kill_process_tree(pid).await;
        }
        // 确保根进程终止并完成句柄/僵尸进程回收
        if child.try_wait().ok().flatten().is_none() {
            let _ = child.start_kill();
            let _ = tokio::time::timeout(std::time::Duration::from_secs(2), child.wait()).await;
        }
        Ok(())
    }
}

impl SandboxSpawned {
    /// 将标准 `tokio::process::Child`（及可选 OS 资源守卫）包装为统一的 `SandboxSpawned`。
    pub fn from_tokio_child(
        mut child: tokio::process::Child,
        guard: Option<Box<dyn Send + Sync>>,
    ) -> Self {
        let stdin = child
            .stdin
            .take()
            .map(|s| Box::new(s) as Box<dyn AsyncWrite + Unpin + Send>);
        let stdout = child
            .stdout
            .take()
            .map(|s| Box::new(s) as Box<dyn AsyncRead + Unpin + Send>);
        let stderr = child
            .stderr
            .take()
            .map(|s| Box::new(s) as Box<dyn AsyncRead + Unpin + Send>);
        Self {
            stdin,
            stdout,
            stderr,
            handle: Box::new(TokioChildHandle {
                child: AsyncMutex::new(child),
                _guard: guard,
            }),
        }
    }
}

/// 全平台统一隔离执行器插座（由各平台 `core-rs/platforms/*` 实现并在启动时注入）。
#[async_trait]
pub trait SandboxExecutor: Send + Sync {
    /// 底座标识（如 `android-proot` / `windows-low-il` / `linux-bwrap` / `macos-seatbelt`）。
    fn backend_name(&self) -> &str;

    /// 检测底座当前是否具备执行条件（只读探测，绝不触发重型副作用）。
    fn is_ready(&self) -> bool;

    /// 当 `is_ready() == false` 时给出可读修复指引。
    fn unavailable_reason(&self) -> Option<String> {
        None
    }

    /// 可选：当前平台面向模型展示的终端环境摘要（替代公共核内 OS 分支）。
    fn shell_summary(&self) -> Option<String> {
        None
    }

    /// 可选：当前平台显式声明并强制执行的 `workenv_shell` `target` 白名单（`Some` 时 Schema 与执行双端强制生效；`None` 时按默认基础轨展示）。
    fn allowed_shell_targets(&self) -> Option<Vec<&'static str>> {
        None
    }

    /// 单次聚合查询 `shell_summary` 与 `allowed_shell_targets`（Android 覆写可把 `definition()` 的 JNI 往返从 2 次降为 1 次）。
    fn shell_definition_meta(&self) -> (Option<String>, Option<Vec<&'static str>>) {
        (self.shell_summary(), self.allowed_shell_targets())
    }

    /// 可选：面向系统提示词 `{{executionEnvironment}}` 的平台实时存储与权限摘要（`strict=true` 时不得宣告已放行共享存储或特权轨）。
    fn environment_hint(&self, _strict: bool) -> Option<String> {
        None
    }

    /// 可选：当前宿主机配置的默认 Shell 执行轨（如 Android 特权设置下的 `"adb"` / `"root"`；`None` 表示原生轨）。
    fn default_shell_track(&self) -> Option<String> {
        None
    }

    /// 可选：实时探测到的沙箱/容器附加能力标签（如安装或卸载容器后实时刷新 `workenv.proot`，不依赖冷启动快照）。
    fn live_capabilities(&self) -> Vec<String> {
        Vec::new()
    }

    /// 以严格隔离模式拉起命令（只放行 `spec.sandbox_root` 读写，屏蔽外部宿主机目录与高敏凭据）。
    async fn spawn_sandboxed(&self, spec: &SandboxExecSpec) -> Result<SandboxSpawned, SandboxError>;

    /// 可选：非严格沙箱下显式 `target="container"` 的容器启动（如 Android PRoot 常规模式）。
    async fn spawn_container(&self, _spec: &SandboxExecSpec) -> Result<SandboxSpawned, SandboxError> {
        Err(SandboxError::BackendUnavailable {
            backend: self.backend_name().to_string(),
            reason: "当前平台未配置独立容器执行器；如需强隔离请开启会话沙箱模式或使用 target=\"sandbox\"。".to_string(),
        })
    }

    /// 可选：平台特权执行轨（`target = "adb"` 或 `"root"`，由 Android 平台插头接入 Shizuku / su 与防变砖护栏）。
    async fn exec_privileged(
        &self,
        target: &str,
        _spec: &SandboxExecSpec,
        _timeout_secs: u64,
    ) -> Result<PrivilegedExecOutcome, SandboxError> {
        Err(SandboxError::PrivilegeUnavailable(format!(
            "当前平台未启用 target=\"{target}\" 特权执行轨，请使用 target=\"native\"。"
        )))
    }
}

/// 校验 `cwd` 必须真实位于 `sandbox_root` 内部（含规范化与符号链接逃逸拦截）。
pub fn verify_contained_cwd(sandbox_root: &Path, cwd: &Path) -> Result<(PathBuf, PathBuf), SandboxError> {
    let root_canon = std::fs::canonicalize(sandbox_root).map_err(|e| {
        SandboxError::LaunchFailed(format!(
            "沙箱根目录不存在或无法访问（{}）：{e}",
            sandbox_root.display()
        ))
    })?;
    if !root_canon.is_dir() {
        return Err(SandboxError::LaunchFailed(format!(
            "沙箱根目录不是有效目录：{}",
            root_canon.display()
        )));
    }
    let cwd_canon = std::fs::canonicalize(cwd).map_err(|e| {
        SandboxError::LaunchFailed(format!(
            "沙箱工作目录不存在或无法访问（{}）：{e}",
            cwd.display()
        ))
    })?;
    if !cwd_canon.is_dir() {
        return Err(SandboxError::LaunchFailed(format!(
            "沙箱工作目录不是有效目录：{}",
            cwd_canon.display()
        )));
    }
    if !mio_model::path_eq_os(&cwd_canon, &root_canon)
        && !mio_model::path_starts_with_os(&cwd_canon, &root_canon)
    {
        return Err(SandboxError::LaunchFailed(format!(
            "沙箱拒绝越出边界的工作目录：{}（根：{}）",
            cwd_canon.display(),
            root_canon.display()
        )));
    }
    Ok((root_canon, cwd_canon))
}

/// 对标准 `tokio::process::Command` 统一剥离高敏凭据并隔离临时目录。
pub fn apply_scrubbed_env(cmd: &mut tokio::process::Command, sandbox_root: &Path, mode_tag: &str) {
    for key in SENSITIVE_ENV_VARS {
        cmd.env_remove(key);
    }
    let tmp_dir = sandbox_root.join(".mio-sandbox-tmp");
    let _ = std::fs::create_dir_all(&tmp_dir);
    cmd.env("TEMP", &tmp_dir);
    cmd.env("TMP", &tmp_dir);
    cmd.env("MIO_SANDBOX_ROOT", sandbox_root);
    cmd.env("MIO_SANDBOX", mode_tag);
}

/// 仅在 Windows PowerShell 5.1 遇到 `&&` / `||` 解析失败时附一句精确自纠提示，普通报错零噪音。
pub fn append_shell_syntax_hint(
    command: &str,
    exit_code: i32,
    output: &str,
    is_windows_ps5: bool,
) -> String {
    if exit_code == 0 || !is_windows_ps5 || (!command.contains("&&") && !command.contains("||")) {
        return output.to_string();
    }
    let low = output.to_ascii_lowercase();
    let looks_like_ps5_chain_error = low.contains("invalidendofline")
        || low.contains("parsererror")
        || low.contains("unexpectedtoken")
        || low.contains("not a valid statement separator")
        || output.contains("不是有效语句分隔符")
        || output.contains("“&&”")
        || output.contains("'&&'")
        || output.contains("“||”")
        || output.contains("'||'");
    if !looks_like_ps5_chain_error {
        return output.to_string();
    }
    format!(
        "{output}\n[提示] 当前终端为 Windows PowerShell 5.1，不支持 && / || 串联命令，请改用 ; 分隔（例如 cmd1; if ($?) {{ cmd2 }}）。"
    )
}
