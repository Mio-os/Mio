use serde::{Deserialize, Serialize};
use std::collections::VecDeque;
use std::io::{BufRead, BufReader, Read};
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

const READY_PREFIX: &str = "MIO_READY ";
const HANDSHAKE_TIMEOUT_SECS: u64 = 15;
const MAX_LOG_LINES: usize = 60;
const MAX_PIPE_LINE_BYTES: usize = 64 * 1024;

/// 由桌面外壳（如 Tauri）显式注入的宿主路径上下文，避免在核心库中硬编码 crate 物理位置假设。
#[derive(Debug, Clone, Default)]
pub struct SidecarHostPaths {
    /// 打包资源目录（Tauri `app.path().resource_dir().ok()`）。
    pub resource_dir: Option<PathBuf>,
    /// 非便携模式应用数据根目录（Tauri `app.path().app_data_dir().ok()`）。
    pub app_data_dir: Option<PathBuf>,
    /// 开发态桌面壳清单目录（由桌面壳传入 `option_env!("CARGO_MANIFEST_DIR").map(PathBuf::from)`），
    /// 用于依次推导 `<tauri_manifest>/binaries` 与 `<repo_root>/core/target/{release,debug}`。
    pub dev_manifest_dir: Option<PathBuf>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ReadyWirePayload {
    base_url: String,
    port: u16,
    node_id: String,
    name: String,
    protocol_version: u32,
    state_file: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SidecarSessionInfo {
    pub base_url: String,
    pub token: String,
    pub port: u16,
    pub node_id: String,
    pub name: String,
    pub protocol_version: u32,
    pub state_file: String,
    pub binary_path: String,
    pub data_dir: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SidecarStatus {
    pub running: bool,
    pub available: bool,
    pub binary_path: Option<String>,
    pub info: Option<SidecarSessionInfo>,
    pub recent_logs: Vec<String>,
}

struct RunningSidecar {
    child: Child,
    info: SidecarSessionInfo,
}

impl Drop for RunningSidecar {
    fn drop(&mut self) {
        let _ = self.child.kill();
        let _ = self.child.wait();
    }
}

struct ChildKillGuard(Option<Child>);

impl ChildKillGuard {
    fn new(child: Child) -> Self {
        Self(Some(child))
    }

    fn as_mut(&mut self) -> Option<&mut Child> {
        self.0.as_mut()
    }

    fn disarm(mut self) -> Child {
        self.0.take().expect("ChildKillGuard already disarmed")
    }
}

impl Drop for ChildKillGuard {
    fn drop(&mut self) {
        if let Some(mut child) = self.0.take() {
            let _ = child.kill();
            let _ = child.wait();
        }
    }
}

pub struct SidecarManager {
    start_lock: Mutex<()>,
    stopping: AtomicBool,
    exiting: AtomicBool,
    claimed: AtomicBool,
    pre_spawned_unclaimed: AtomicBool,
    inner: Mutex<Option<RunningSidecar>>,
    logs: Arc<Mutex<VecDeque<String>>>,
}

impl Default for SidecarManager {
    fn default() -> Self {
        Self {
            start_lock: Mutex::new(()),
            stopping: AtomicBool::new(false),
            exiting: AtomicBool::new(false),
            claimed: AtomicBool::new(false),
            pre_spawned_unclaimed: AtomicBool::new(false),
            inner: Mutex::new(None),
            logs: Arc::new(Mutex::new(VecDeque::with_capacity(MAX_LOG_LINES))),
        }
    }
}

impl Drop for SidecarManager {
    fn drop(&mut self) {
        self.shutdown();
    }
}

fn generate_random_token() -> Result<String, String> {
    let mut bytes = [0u8; 32];
    getrandom::fill(&mut bytes).map_err(|e| format!("生成随机鉴权凭据失败: {e}"))?;
    let mut hex = String::with_capacity(64);
    for b in bytes {
        use std::fmt::Write as _;
        let _ = write!(&mut hex, "{b:02x}");
    }
    Ok(hex)
}

fn binary_candidates_names() -> Vec<&'static str> {
    #[cfg(all(target_os = "windows", target_arch = "x86_64"))]
    {
        vec!["mio-server-rs-x86_64-pc-windows-msvc.exe", "mio-server-rs.exe"]
    }
    #[cfg(all(target_os = "windows", target_arch = "aarch64"))]
    {
        vec!["mio-server-rs-aarch64-pc-windows-msvc.exe", "mio-server-rs.exe"]
    }
    #[cfg(all(target_os = "macos", target_arch = "aarch64"))]
    {
        vec!["mio-server-rs-aarch64-apple-darwin", "mio-server-rs"]
    }
    #[cfg(all(target_os = "macos", target_arch = "x86_64"))]
    {
        vec!["mio-server-rs-x86_64-apple-darwin", "mio-server-rs"]
    }
    #[cfg(all(target_os = "linux", target_arch = "x86_64"))]
    {
        vec!["mio-server-rs-x86_64-unknown-linux-gnu", "mio-server-rs"]
    }
    #[cfg(all(target_os = "linux", target_arch = "aarch64"))]
    {
        vec!["mio-server-rs-aarch64-unknown-linux-gnu", "mio-server-rs"]
    }
    #[cfg(not(any(
        all(target_os = "windows", target_arch = "x86_64"),
        all(target_os = "windows", target_arch = "aarch64"),
        all(target_os = "macos", target_arch = "aarch64"),
        all(target_os = "macos", target_arch = "x86_64"),
        all(target_os = "linux", target_arch = "x86_64"),
        all(target_os = "linux", target_arch = "aarch64"),
    )))]
    {
        vec!["mio-server-rs"]
    }
}

fn find_in_dir(dir: &Path, names: &[&str]) -> Option<PathBuf> {
    for name in names {
        let candidate = dir.join(name);
        if candidate.is_file() {
            return Some(candidate);
        }
    }
    None
}

/// 按环境变量覆盖 → 可执行同级 → 资源目录 → CARGO_TARGET_DIR → 开发态 binaries → core 构建产物顺序查找 `mio-server-rs`。
pub fn find_sidecar_binary(paths: &SidecarHostPaths) -> Option<PathBuf> {
    let env_override = std::env::var("MIO_SERVER_RS_PATH").ok();
    let cargo_target_dir = std::env::var("CARGO_TARGET_DIR").ok();
    let current_exe_dir = std::env::current_exe()
        .ok()
        .and_then(|p| p.parent().map(PathBuf::from));
    find_sidecar_binary_with_inputs(
        paths,
        env_override.as_deref(),
        current_exe_dir.as_deref(),
        cargo_target_dir.as_deref(),
    )
}

fn find_sidecar_binary_with_inputs(
    paths: &SidecarHostPaths,
    env_override: Option<&str>,
    exe_dir: Option<&Path>,
    cargo_target_dir: Option<&str>,
) -> Option<PathBuf> {
    if let Some(env_path) = env_override.map(str::trim).filter(|s| !s.is_empty()) {
        let p = PathBuf::from(env_path);
        if p.is_file() {
            return Some(p);
        }
    }

    let names = binary_candidates_names();

    if let Some(dir) = exe_dir {
        if let Some(found) = find_in_dir(dir, &names) {
            return Some(found);
        }
        if let Some(found) = find_in_dir(&dir.join("binaries"), &names) {
            return Some(found);
        }
    }

    if let Some(res_dir) = paths.resource_dir.as_deref() {
        if let Some(found) = find_in_dir(&res_dir.join("binaries"), &names) {
            return Some(found);
        }
        if let Some(found) = find_in_dir(res_dir, &names) {
            return Some(found);
        }
    }

    if let Some(target_dir) = cargo_target_dir.map(str::trim).filter(|s| !s.is_empty()) {
        let root = PathBuf::from(target_dir);
        for sub in ["release", "debug", "core/release", "core/debug"] {
            if let Some(found) = find_in_dir(&root.join(sub), &names) {
                return Some(found);
            }
        }
    }

    if let Some(manifest) = paths.dev_manifest_dir.as_deref() {
        if let Some(found) = find_in_dir(&manifest.join("binaries"), &names) {
            return Some(found);
        }
        if let Some(repo_root) = manifest.parent().and_then(Path::parent) {
            let core_target = repo_root.join("core").join("target");
            if let Some(found) = find_in_dir(&core_target.join("release"), &names) {
                return Some(found);
            }
            if let Some(found) = find_in_dir(&core_target.join("debug"), &names) {
                return Some(found);
            }
        }
    }

    None
}

/// 若可执行文件同级存在 `portable.flag` 或 `data/` 目录，返回便携根目录 `<exe_dir>/data`。
pub fn resolve_portable_root_for_exe(exe_dir: &Path) -> Option<PathBuf> {
    if exe_dir.join("portable.flag").is_file() || exe_dir.join("data").is_dir() {
        Some(exe_dir.join("data"))
    } else {
        None
    }
}

/// 若当前进程处于便携模式，返回 `<exe_dir>/data`。
pub fn current_portable_root() -> Option<PathBuf> {
    let exe = std::env::current_exe().ok()?;
    let dir = exe.parent()?;
    resolve_portable_root_for_exe(dir)
}

fn resolve_data_dir(paths: &SidecarHostPaths) -> Result<PathBuf, String> {
    if let Some(root) = current_portable_root() {
        return Ok(root.join("mio-core"));
    }
    paths
        .app_data_dir
        .as_ref()
        .map(|dir| dir.join("mio-core"))
        .ok_or_else(|| "无法获取应用数据目录".to_string())
}

fn push_log_line(logs: &Arc<Mutex<VecDeque<String>>>, line: String) {
    if let Ok(mut guard) = logs.lock() {
        if guard.len() >= MAX_LOG_LINES {
            guard.pop_front();
        }
        guard.push_back(line);
    }
}

/// 有界按行读取字节流并做 UTF-8 宽容解码：遇到非 UTF-8 字节绝不中断管道排空，超长单行也会持续排空剩余字节防死锁与 OOM。
fn read_lossy_line_bounded<R: BufRead>(
    reader: &mut R,
    buf: &mut Vec<u8>,
    max_bytes: usize,
) -> std::io::Result<Option<String>> {
    buf.clear();
    let n = reader.by_ref().take(max_bytes as u64).read_until(b'\n', buf)?;
    if n == 0 {
        return Ok(None);
    }
    if !buf.ends_with(b"\n") {
        let mut discard = Vec::new();
        loop {
            discard.clear();
            let skipped = reader.by_ref().take(8192).read_until(b'\n', &mut discard)?;
            if skipped == 0 || discard.ends_with(b"\n") {
                break;
            }
        }
    }
    while matches!(buf.last(), Some(b'\n' | b'\r')) {
        buf.pop();
    }
    Ok(Some(String::from_utf8_lossy(buf).into_owned()))
}

fn build_sidecar_command(binary_path: &Path, data_dir: &Path, token: &str) -> Command {
    let mut cmd = Command::new(binary_path);
    // 鉴权凭据仅经环境变量 MIO_SERVER_TOKEN 传递，绝不写入进程命令行参数防止本机其他进程窃取
    cmd.arg("--host")
        .arg("127.0.0.1")
        .arg("--port")
        .arg("0")
        .arg("--data-dir")
        .arg(data_dir)
        .arg("--ready-json")
        .env("MIO_SERVER_TOKEN", token)
        .stdout(Stdio::piped())
        .stderr(Stdio::piped());

    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        cmd.creation_flags(CREATE_NO_WINDOW);
    }
    cmd
}

impl SidecarManager {
    pub fn status(&self, paths: &SidecarHostPaths) -> SidecarStatus {
        let mut guard = match self.inner.lock() {
            Ok(g) => g,
            Err(e) => e.into_inner(),
        };

        if let Some(running) = guard.as_mut() {
            match running.child.try_wait() {
                Ok(None) => {}
                _ => {
                    *guard = None;
                }
            }
        }

        let info = guard.as_ref().map(|r| r.info.clone());
        let running = info.is_some();
        let binary = find_sidecar_binary(paths).map(|p| p.to_string_lossy().into_owned());
        let recent_logs = self
            .logs
            .lock()
            .map(|l| l.iter().cloned().collect())
            .unwrap_or_default();

        SidecarStatus {
            running,
            available: binary.is_some(),
            binary_path: binary,
            info,
            recent_logs,
        }
    }

    pub fn stop(&self) {
        self.claimed.store(false, Ordering::SeqCst);
        self.pre_spawned_unclaimed.store(false, Ordering::SeqCst);
        self.stopping.store(true, Ordering::SeqCst);
        let mut guard = match self.inner.lock() {
            Ok(g) => g,
            Err(e) => e.into_inner(),
        };
        if let Some(mut running) = guard.take() {
            let _ = running.child.kill();
            let _ = running.child.wait();
        }
    }

    pub fn mark_claimed(&self) {
        self.claimed.store(true, Ordering::SeqCst);
        self.pre_spawned_unclaimed.store(false, Ordering::SeqCst);
    }

    /// 仅停止由启动期并行预拉起且尚未被前端 `sidecar_start` 认领的本机 Sidecar（避免远端节点用户泄漏后台进程）。
    pub fn stop_if_unclaimed(&self) -> bool {
        if self.pre_spawned_unclaimed.swap(false, Ordering::SeqCst) {
            self.stop();
            true
        } else {
            false
        }
    }

    pub fn pre_spawn(&self, paths: &SidecarHostPaths) -> Result<SidecarSessionInfo, String> {
        self.start_internal(paths, true)
    }

    pub fn shutdown(&self) {
        self.exiting.store(true, Ordering::SeqCst);
        self.stopping.store(true, Ordering::SeqCst);
        // 按与 start() 一致的锁序（start_lock -> inner）等待在途启动在 150ms 切片内中止并回收，避免退出瞬间残留孤儿
        let _start_guard = self
            .start_lock
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        self.stop();
    }

    pub fn start(&self, paths: &SidecarHostPaths) -> Result<SidecarSessionInfo, String> {
        self.mark_claimed();
        self.start_internal(paths, false)
    }

    fn start_internal(
        &self,
        paths: &SidecarHostPaths,
        is_pre_spawn: bool,
    ) -> Result<SidecarSessionInfo, String> {
        let _start_guard = self
            .start_lock
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        if self.exiting.load(Ordering::SeqCst) {
            return Err("应用正在退出，已拒绝启动 Sidecar".to_string());
        }
        if is_pre_spawn && self.stopping.load(Ordering::SeqCst) {
            return Err("预拉起 Sidecar 已被取消".to_string());
        }
        {
            let mut guard = self.inner.lock().map_err(|_| "Sidecar 状态锁异常".to_string())?;
            if let Some(running) = guard.as_mut() {
                if matches!(running.child.try_wait(), Ok(None)) {
                    if !is_pre_spawn {
                        self.mark_claimed();
                    }
                    return Ok(running.info.clone());
                }
                *guard = None;
            }
        }
        if is_pre_spawn {
            if !self.claimed.load(Ordering::SeqCst) {
                self.pre_spawned_unclaimed.store(true, Ordering::SeqCst);
            }
        } else {
            self.mark_claimed();
            self.stopping.store(false, Ordering::SeqCst);
        }

        let binary_path = find_sidecar_binary(paths).ok_or_else(|| {
            "未找到本机 Rust 内核可执行文件（mio-server-rs），请构建后放至 desktop/src-tauri/binaries/ 或 core/target/release/".to_string()
        })?;

        let data_dir = resolve_data_dir(paths)?;
        std::fs::create_dir_all(&data_dir)
            .map_err(|e| format!("创建内核数据目录失败: {e}"))?;

        let token = generate_random_token()?;
        if let Ok(mut logs) = self.logs.lock() {
            logs.clear();
        }

        let mut cmd = build_sidecar_command(&binary_path, &data_dir, &token);
        let spawned = cmd
            .spawn()
            .map_err(|e| format!("启动 mio-server-rs 失败: {e}"))?;
        // spawn 后立即由 RAII 守卫接管：任何错误/panic/并发 stop() 都必杀必回收，杜绝孤儿进程
        let mut child_guard = ChildKillGuard::new(spawned);

        if let Some(stderr) = child_guard.as_mut().and_then(|c| c.stderr.take()) {
            let logs = Arc::clone(&self.logs);
            std::thread::spawn(move || {
                let mut reader = BufReader::new(stderr);
                let mut buf = Vec::with_capacity(512);
                while let Ok(Some(line)) =
                    read_lossy_line_bounded(&mut reader, &mut buf, MAX_PIPE_LINE_BYTES)
                {
                    push_log_line(&logs, line);
                }
            });
        }

        let stdout = child_guard
            .as_mut()
            .and_then(|c| c.stdout.take())
            .ok_or_else(|| "无法读取 mio-server-rs 标准输出".to_string())?;
        let (tx, rx) = mpsc::channel::<Result<ReadyWirePayload, String>>();
        let logs_stdout = Arc::clone(&self.logs);

        std::thread::spawn(move || {
            let mut reader = BufReader::new(stdout);
            let mut buf = Vec::with_capacity(512);
            let mut announced = false;
            while let Ok(Some(line)) =
                read_lossy_line_bounded(&mut reader, &mut buf, MAX_PIPE_LINE_BYTES)
            {
                if !announced {
                    if let Some(json_str) = line.strip_prefix(READY_PREFIX) {
                        let parsed = serde_json::from_str::<ReadyWirePayload>(json_str.trim())
                            .map_err(|e| format!("解析 MIO_READY 握手 JSON 失败: {e}"));
                        let _ = tx.send(parsed);
                        announced = true;
                        continue;
                    }
                }
                push_log_line(&logs_stdout, line);
            }
            if !announced {
                let _ = tx.send(Err("mio-server-rs 在输出 MIO_READY 握手前已退出".to_string()));
            }
        });

        let deadline = Instant::now() + Duration::from_secs(HANDSHAKE_TIMEOUT_SECS);
        let ready = loop {
            if self.stopping.load(Ordering::SeqCst) || self.exiting.load(Ordering::SeqCst) {
                return Err("Sidecar 启动已取消（收到停止指令）".to_string());
            }
            let remain = deadline.saturating_duration_since(Instant::now());
            if remain.is_zero() {
                return Err(self.format_error_with_logs(format!(
                    "等待 mio-server-rs 就绪握手超时（{HANDSHAKE_TIMEOUT_SECS}s）"
                )));
            }
            let slice = remain.min(Duration::from_millis(150));
            match rx.recv_timeout(slice) {
                Ok(Ok(payload)) => break payload,
                Ok(Err(msg)) => return Err(self.format_error_with_logs(msg)),
                Err(mpsc::RecvTimeoutError::Timeout) => continue,
                Err(mpsc::RecvTimeoutError::Disconnected) => {
                    return Err(self.format_error_with_logs(
                        "mio-server-rs 在输出 MIO_READY 握手前已退出".to_string(),
                    ));
                }
            }
        };

        let info = SidecarSessionInfo {
            base_url: ready.base_url,
            token,
            port: ready.port,
            node_id: ready.node_id,
            name: ready.name,
            protocol_version: ready.protocol_version,
            state_file: ready.state_file,
            binary_path: binary_path.to_string_lossy().into_owned(),
            data_dir: data_dir.to_string_lossy().into_owned(),
        };

        let mut guard = self.inner.lock().map_err(|_| "Sidecar 状态锁异常".to_string())?;
        // 持锁二次核对 stopping/exiting，确保与并发 stop() 严格线性化，杜绝入库后漏杀
        if self.stopping.load(Ordering::SeqCst) || self.exiting.load(Ordering::SeqCst) {
            return Err("Sidecar 启动期间收到停止指令，已安全终止".to_string());
        }
        let child = child_guard.disarm();
        *guard = Some(RunningSidecar {
            child,
            info: info.clone(),
        });
        Ok(info)
    }

    fn format_error_with_logs(&self, base: String) -> String {
        let tail = self
            .logs
            .lock()
            .map(|l| {
                l.iter()
                    .rev()
                    .take(5)
                    .cloned()
                    .collect::<Vec<_>>()
                    .into_iter()
                    .rev()
                    .collect::<Vec<_>>()
                    .join(" | ")
            })
            .unwrap_or_default();
        if tail.is_empty() {
            base
        } else {
            format!("{base}（{tail}）")
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::AtomicU64;

    impl SidecarManager {
        fn mark_pre_spawned_for_test(&self) {
            self.claimed.store(false, Ordering::SeqCst);
            self.pre_spawned_unclaimed.store(true, Ordering::SeqCst);
        }
    }

    static ENV_LOCK: Mutex<()> = Mutex::new(());
    static SEQ: AtomicU64 = AtomicU64::new(0);

    struct EnvVarGuard {
        key: &'static str,
        prev: Option<std::ffi::OsString>,
    }

    impl EnvVarGuard {
        fn set(key: &'static str, value: Option<&std::ffi::OsStr>) -> Self {
            let prev = std::env::var_os(key);
            match value {
                Some(v) => std::env::set_var(key, v),
                None => std::env::remove_var(key),
            }
            Self { key, prev }
        }
    }

    impl Drop for EnvVarGuard {
        fn drop(&mut self) {
            match &self.prev {
                Some(v) => std::env::set_var(self.key, v),
                None => std::env::remove_var(self.key),
            }
        }
    }

    fn mk_tmp(label: &str) -> PathBuf {
        let n = SEQ.fetch_add(1, Ordering::Relaxed);
        let dir = std::env::temp_dir().join(format!(
            "mio-desktop-host-sidecar-{label}-{}-{n}",
            std::process::id()
        ));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).expect("mkdir");
        dir
    }

    #[test]
    fn random_token_is_64_hex_and_unique() {
        let a = generate_random_token().expect("token a");
        let b = generate_random_token().expect("token b");
        assert_eq!(a.len(), 64);
        assert_eq!(b.len(), 64);
        assert!(a.chars().all(|c| c.is_ascii_hexdigit()));
        assert_ne!(a, b);
    }

    #[test]
    fn stop_if_unclaimed_only_triggers_when_pre_spawned_and_not_claimed() {
        let mgr = SidecarManager::default();
        assert!(!mgr.stop_if_unclaimed());

        mgr.mark_pre_spawned_for_test();
        assert!(mgr.stop_if_unclaimed());
        assert!(!mgr.stop_if_unclaimed());

        mgr.mark_pre_spawned_for_test();
        mgr.mark_claimed();
        assert!(!mgr.stop_if_unclaimed());
    }

    #[test]
    fn parses_contract_mio_ready_line() {
        let line = r#"MIO_READY {"baseUrl":"http://127.0.0.1:54321","host":"127.0.0.1","port":54321,"nodeId":"n-1","name":"Mio Rust","protocolVersion":1,"stateFile":"state.json"}"#;
        let json_part = line.strip_prefix(READY_PREFIX).expect("prefix");
        let parsed: ReadyWirePayload = serde_json::from_str(json_part).expect("valid ready json");
        assert_eq!(parsed.base_url, "http://127.0.0.1:54321");
        assert_eq!(parsed.port, 54321);
        assert_eq!(parsed.node_id, "n-1");
        assert_eq!(parsed.protocol_version, 1);
    }

    #[test]
    fn portable_data_dir_triggers_on_flag_or_data_folder() {
        let base = mk_tmp("portable");
        assert!(resolve_portable_root_for_exe(&base).is_none());

        std::fs::write(base.join("portable.flag"), b"portable").expect("write flag");
        let resolved = resolve_portable_root_for_exe(&base).expect("portable root");
        assert_eq!(resolved, base.join("data"));

        let _ = std::fs::remove_dir_all(&base);
    }

    #[test]
    fn sidecar_command_passes_token_via_env_not_cmdline() {
        let secret = "deadbeef0123456789secret";
        let cmd = build_sidecar_command(Path::new("mio-server-rs.exe"), Path::new("data"), secret);
        let args: Vec<String> = cmd
            .get_args()
            .map(|a| a.to_string_lossy().into_owned())
            .collect();
        assert!(!args.iter().any(|a| a == "--token" || a.contains(secret)));
        let token_env = cmd
            .get_envs()
            .find(|(k, _)| k.to_string_lossy() == "MIO_SERVER_TOKEN")
            .and_then(|(_, v)| v.map(|s| s.to_string_lossy().into_owned()));
        assert_eq!(token_env.as_deref(), Some(secret));
    }

    #[test]
    fn read_lossy_line_bounded_survives_non_utf8_and_oversized_lines() {
        let mut raw = Vec::new();
        raw.extend_from_slice(b"warn \xff\xfe gbk-bytes\r\n");
        raw.extend_from_slice(&[b'A'; 128]);
        raw.extend_from_slice(b"\n");
        raw.extend_from_slice(b"MIO_READY {\"ok\":true}\n");

        let mut reader = BufReader::new(std::io::Cursor::new(raw));
        let mut buf = Vec::new();

        let l1 = read_lossy_line_bounded(&mut reader, &mut buf, 32)
            .unwrap()
            .unwrap();
        assert!(l1.starts_with("warn ") && l1.contains("gbk-bytes"));

        let l2 = read_lossy_line_bounded(&mut reader, &mut buf, 32)
            .unwrap()
            .unwrap();
        assert_eq!(l2.len(), 32);

        let l3 = read_lossy_line_bounded(&mut reader, &mut buf, 64)
            .unwrap()
            .unwrap();
        assert_eq!(l3, "MIO_READY {\"ok\":true}");

        assert!(read_lossy_line_bounded(&mut reader, &mut buf, 64)
            .unwrap()
            .is_none());
    }

    #[test]
    fn find_sidecar_binary_resolves_dev_manifest_binaries_and_core_target_priority() {
        let _lock = ENV_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        let _g1 = EnvVarGuard::set("MIO_SERVER_RS_PATH", None);
        let _g2 = EnvVarGuard::set("CARGO_TARGET_DIR", None);

        let root = mk_tmp("priority");
        let exe_dir = root.join("exe");
        let tauri_manifest = root.join("desktop").join("src-tauri");
        let core_debug = root.join("core").join("target").join("debug");
        let core_release = root.join("core").join("target").join("release");
        let tauri_bins = tauri_manifest.join("binaries");
        let cargo_target = root.join("cargo-target");
        let cargo_target_rel = cargo_target.join("release");
        let res_bins = root.join("resources").join("binaries");
        for d in [
            &exe_dir,
            &core_debug,
            &core_release,
            &tauri_bins,
            &cargo_target_rel,
            &res_bins,
        ] {
            std::fs::create_dir_all(d).expect("mkdir");
        }
        let names = binary_candidates_names();
        let triple_name = names[0];
        let bare_name = *names.last().unwrap();

        let paths = SidecarHostPaths {
            resource_dir: Some(root.join("resources")),
            app_data_dir: Some(root.join("appdata")),
            dev_manifest_dir: Some(tauri_manifest.clone()),
        };

        // 7: <repo>/core/target/debug
        let dbg_bin = core_debug.join(bare_name);
        std::fs::write(&dbg_bin, b"dbg").expect("write dbg");
        assert_eq!(find_sidecar_binary(&paths), Some(dbg_bin));

        // 6: <repo>/core/target/release beats debug
        let rel_bin = core_release.join(bare_name);
        std::fs::write(&rel_bin, b"rel").expect("write rel");
        assert_eq!(find_sidecar_binary(&paths), Some(rel_bin));

        // 5: <dev_manifest>/binaries beats core/target/release (and triple beats bare)
        let manifest_bare = tauri_bins.join(bare_name);
        std::fs::write(&manifest_bare, b"manifest-bare").expect("write manifest bare");
        assert_eq!(find_sidecar_binary(&paths), Some(manifest_bare));
        if triple_name != bare_name {
            let manifest_triple = tauri_bins.join(triple_name);
            std::fs::write(&manifest_triple, b"manifest-triple").expect("write manifest triple");
            assert_eq!(find_sidecar_binary(&paths), Some(manifest_triple));
        }

        // 4: CARGO_TARGET_DIR beats dev_manifest (verify both public find_sidecar_binary and whitespace guard)
        let ct_bin = cargo_target_rel.join(bare_name);
        std::fs::write(&ct_bin, b"ct").expect("write ct");
        {
            let _g_ws = EnvVarGuard::set("CARGO_TARGET_DIR", Some(std::ffi::OsStr::new("   ")));
            let found = find_sidecar_binary(&paths);
            assert_ne!(found.as_ref(), Some(&ct_bin));
        }
        {
            let _g_ct = EnvVarGuard::set("CARGO_TARGET_DIR", Some(cargo_target.as_os_str()));
            assert_eq!(find_sidecar_binary(&paths), Some(ct_bin.clone()));
        }
        assert_eq!(
            find_sidecar_binary_with_inputs(
                &paths,
                None,
                Some(&exe_dir),
                Some(&cargo_target.to_string_lossy()),
            ),
            Some(ct_bin)
        );

        // 3: resource_dir/binaries beats CARGO_TARGET_DIR
        let res_bin = res_bins.join(bare_name);
        std::fs::write(&res_bin, b"res").expect("write res");
        assert_eq!(
            find_sidecar_binary_with_inputs(
                &paths,
                None,
                Some(&exe_dir),
                Some(&cargo_target.to_string_lossy()),
            ),
            Some(res_bin)
        );

        // 2: exe_dir beats resource_dir
        let exe_bin = exe_dir.join(bare_name);
        std::fs::write(&exe_bin, b"exe").expect("write exe");
        assert_eq!(
            find_sidecar_binary_with_inputs(
                &paths,
                None,
                Some(&exe_dir),
                Some(&cargo_target.to_string_lossy()),
            ),
            Some(exe_bin)
        );

        // 1: MIO_SERVER_RS_PATH beats all
        let override_bin = root.join("override-server");
        std::fs::write(&override_bin, b"override").expect("write override");
        assert_eq!(
            find_sidecar_binary_with_inputs(
                &paths,
                Some(&override_bin.to_string_lossy()),
                Some(&exe_dir),
                Some(&cargo_target.to_string_lossy()),
            ),
            Some(override_bin)
        );

        let _ = std::fs::remove_dir_all(&root);
    }

    #[test]
    fn sidecar_manager_handshake_shutdown_and_drop_lifecycle() {
        let _lock = ENV_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        let root = mk_tmp("handshake");
        let app_data = root.join("appdata");
        std::fs::create_dir_all(&app_data).expect("mkdir appdata");
        let lock_file = root.join("child.lock");
        let stop_file = root.join("child.stop");
        let pid_file = root.join("child.pid");

        #[cfg(windows)]
        let fake_bin = {
            let p = root.join("fake-sidecar.cmd");
            let lock_str = lock_file.to_string_lossy();
            let stop_str = stop_file.to_string_lossy();
            let script = format!(
                "@echo off\r\n\
                 setlocal EnableDelayedExpansion\r\n\
                 if \"!MIO_SERVER_TOKEN!\"==\"\" exit /b 9\r\n\
                 for %%A in (%*) do (\r\n\
                   set \"ARG=%%~A\"\r\n\
                   if \"!ARG!\"==\"--token\" exit /b 12\r\n\
                   if not \"!ARG:%MIO_SERVER_TOKEN%=!\"==\"!ARG!\" exit /b 11\r\n\
                 )\r\n\
                 call :hold 9>\"{lock_str}\"\r\n\
                 exit /b 0\r\n\
                 :hold\r\n\
                 echo MIO_READY {{\"baseUrl\":\"http://127.0.0.1:51234\",\"host\":\"127.0.0.1\",\"port\":51234,\"nodeId\":\"fake-node\",\"name\":\"Fake Mio\",\"protocolVersion\":1,\"stateFile\":\"state.json\"}}\r\n\
                 for /L %%i in (1,1,200000) do @if exist \"{stop_str}\" exit /b 0\r\n\
                 exit /b 0\r\n"
            );
            std::fs::write(&p, script).expect("write fake cmd");
            p
        };
        #[cfg(not(windows))]
        let fake_bin = {
            use std::os::unix::fs::PermissionsExt;
            let p = root.join("fake-sidecar.sh");
            let pid_str = pid_file.to_string_lossy();
            let script = format!(
                "#!/bin/sh\n\
                 if [ -z \"$MIO_SERVER_TOKEN\" ]; then exit 9; fi\n\
                 for a in \"$@\"; do\n\
                   case \"$a\" in\n\
                     --token|*\"$MIO_SERVER_TOKEN\"*) exit 11 ;;\n\
                   esac\n\
                 done\n\
                 printf '%s\\n' \"$$\" > \"{pid_str}\"\n\
                 printf '%s\\n' 'MIO_READY {{\"baseUrl\":\"http://127.0.0.1:51234\",\"host\":\"127.0.0.1\",\"port\":51234,\"nodeId\":\"fake-node\",\"name\":\"Fake Mio\",\"protocolVersion\":1,\"stateFile\":\"state.json\"}}'\n\
                 exec sleep 30\n"
            );
            std::fs::write(&p, script).expect("write fake sh");
            std::fs::set_permissions(&p, std::fs::Permissions::from_mode(0o755)).expect("chmod");
            p
        };

        let _guard = EnvVarGuard::set("MIO_SERVER_RS_PATH", Some(fake_bin.as_os_str()));
        let paths = SidecarHostPaths {
            resource_dir: None,
            app_data_dir: Some(app_data),
            dev_manifest_dir: None,
        };

        // 1. Drop 生命周期：存活子进程在 Drop 时必须被真正杀掉并回收
        {
            let mgr_drop = SidecarManager::default();
            let info = mgr_drop
                .start(&paths)
                .expect("fake sidecar handshake should succeed");
            assert_eq!(info.base_url, "http://127.0.0.1:51234");
            assert_eq!(info.port, 51234);
            assert_eq!(info.node_id, "fake-node");
            assert_eq!(info.token.len(), 64);

            std::thread::sleep(Duration::from_millis(80));
            let st = mgr_drop.status(&paths);
            assert!(st.running, "live sidecar must report running=true before Drop");

            #[cfg(windows)]
            assert!(
                std::fs::remove_file(&lock_file).is_err(),
                "live child must still hold exclusive lock before Drop"
            );
            #[cfg(not(windows))]
            let drop_pid: i32 = std::fs::read_to_string(&pid_file)
                .expect("read pid")
                .trim()
                .parse()
                .expect("parse pid");

            drop(mgr_drop);

            #[cfg(windows)]
            assert!(
                std::fs::remove_file(&lock_file).is_ok(),
                "Drop must kill and reap live child so lock file can be removed immediately"
            );
            #[cfg(not(windows))]
            {
                extern "C" {
                    fn kill(pid: i32, sig: i32) -> i32;
                }
                assert_ne!(
                    unsafe { kill(drop_pid, 0) },
                    0,
                    "Drop must terminate live Unix sidecar"
                );
            }
        }

        // 2. shutdown() 生命周期：立即终止存活子进程并拒绝后续 start()
        let mgr = SidecarManager::default();
        let _info = mgr
            .start(&paths)
            .expect("second fake sidecar handshake should succeed");
        std::thread::sleep(Duration::from_millis(80));
        assert!(mgr.status(&paths).running, "sidecar must be running before shutdown");

        mgr.shutdown();
        assert!(!mgr.status(&paths).running, "shutdown must stop running sidecar");
        #[cfg(windows)]
        assert!(
            std::fs::remove_file(&lock_file).is_ok(),
            "shutdown must release lock held by live child"
        );
        let after_shutdown = mgr.start(&paths);
        assert!(after_shutdown.is_err(), "shutdown must reject subsequent start");

        let _ = std::fs::write(&stop_file, b"stop");
        let _ = std::fs::remove_file(&pid_file);
        let _ = std::fs::remove_dir_all(&root);
    }
}
