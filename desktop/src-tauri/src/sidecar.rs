use serde::{Deserialize, Serialize};
use std::collections::VecDeque;
use std::io::{BufRead, BufReader};
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::mpsc;
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tauri::{AppHandle, Manager};

const READY_PREFIX: &str = "MIO_READY ";
const HANDSHAKE_TIMEOUT_SECS: u64 = 15;
const MAX_LOG_LINES: usize = 60;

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

pub struct SidecarManager {
    start_lock: Mutex<()>,
    inner: Mutex<Option<RunningSidecar>>,
    logs: Arc<Mutex<VecDeque<String>>>,
}

impl Default for SidecarManager {
    fn default() -> Self {
        Self {
            start_lock: Mutex::new(()),
            inner: Mutex::new(None),
            logs: Arc::new(Mutex::new(VecDeque::with_capacity(MAX_LOG_LINES))),
        }
    }
}

impl Drop for SidecarManager {
    fn drop(&mut self) {
        self.stop();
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

/// 按正式安装包 → 资源目录 → 开发态 binaries → core-rs 构建产物顺序自动查找 `mio-server-rs`。
pub fn find_sidecar_binary(app: &AppHandle) -> Option<PathBuf> {
    if let Ok(env_path) = std::env::var("MIO_SERVER_RS_PATH") {
        let p = PathBuf::from(env_path.trim());
        if p.is_file() {
            return Some(p);
        }
    }

    let names = binary_candidates_names();

    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            if let Some(found) = find_in_dir(dir, &names) {
                return Some(found);
            }
            if let Some(found) = find_in_dir(&dir.join("binaries"), &names) {
                return Some(found);
            }
        }
    }

    if let Ok(res_dir) = app.path().resource_dir() {
        if let Some(found) = find_in_dir(&res_dir.join("binaries"), &names) {
            return Some(found);
        }
        if let Some(found) = find_in_dir(&res_dir, &names) {
            return Some(found);
        }
    }

    if let Ok(target_dir) = std::env::var("CARGO_TARGET_DIR") {
        let root = PathBuf::from(target_dir.trim());
        for sub in ["release", "debug", "core-rs/release", "core-rs/debug"] {
            if let Some(found) = find_in_dir(&root.join(sub), &names) {
                return Some(found);
            }
        }
    }

    if let Some(manifest_dir) = option_env!("CARGO_MANIFEST_DIR") {
        let manifest = PathBuf::from(manifest_dir);
        if let Some(found) = find_in_dir(&manifest.join("binaries"), &names) {
            return Some(found);
        }
        if let Some(repo_root) = manifest.parent().and_then(Path::parent) {
            let core_target = repo_root.join("core-rs").join("target");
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

fn resolve_data_dir(app: &AppHandle) -> Result<PathBuf, String> {
    if let Some(root) = current_portable_root() {
        return Ok(root.join("mio-core"));
    }
    Ok(app
        .path()
        .app_data_dir()
        .map_err(|e| format!("无法获取应用数据目录: {e}"))?
        .join("mio-core"))
}

fn push_log_line(logs: &Arc<Mutex<VecDeque<String>>>, line: String) {
    if let Ok(mut guard) = logs.lock() {
        if guard.len() >= MAX_LOG_LINES {
            guard.pop_front();
        }
        guard.push_back(line);
    }
}

impl SidecarManager {
    pub fn status(&self, app: &AppHandle) -> SidecarStatus {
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
        let binary = find_sidecar_binary(app).map(|p| p.to_string_lossy().into_owned());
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
        let mut guard = match self.inner.lock() {
            Ok(g) => g,
            Err(e) => e.into_inner(),
        };
        if let Some(mut running) = guard.take() {
            let _ = running.child.kill();
            let _ = running.child.wait();
        }
    }

    pub fn start(&self, app: &AppHandle) -> Result<SidecarSessionInfo, String> {
        let _start_guard = self
            .start_lock
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        {
            let mut guard = self.inner.lock().map_err(|_| "Sidecar 状态锁异常".to_string())?;
            if let Some(running) = guard.as_mut() {
                if matches!(running.child.try_wait(), Ok(None)) {
                    return Ok(running.info.clone());
                }
                *guard = None;
            }
        }

        let binary_path = find_sidecar_binary(app).ok_or_else(|| {
            "未找到本机 Rust 内核可执行文件（mio-server-rs），请构建后放至 desktop/src-tauri/binaries/ 或 core-rs/target/release/".to_string()
        })?;

        let data_dir = resolve_data_dir(app)?;
        std::fs::create_dir_all(&data_dir)
            .map_err(|e| format!("创建内核数据目录失败: {e}"))?;

        let token = generate_random_token()?;
        if let Ok(mut logs) = self.logs.lock() {
            logs.clear();
        }

        let mut cmd = Command::new(&binary_path);
        cmd.arg("--host")
            .arg("127.0.0.1")
            .arg("--port")
            .arg("0")
            .arg("--token")
            .arg(&token)
            .arg("--data-dir")
            .arg(&data_dir)
            .arg("--ready-json")
            .stdout(Stdio::piped())
            .stderr(Stdio::piped());

        #[cfg(windows)]
        {
            use std::os::windows::process::CommandExt;
            const CREATE_NO_WINDOW: u32 = 0x0800_0000;
            cmd.creation_flags(CREATE_NO_WINDOW);
        }

        let mut child = cmd
            .spawn()
            .map_err(|e| format!("启动 mio-server-rs 失败: {e}"))?;

        if let Some(stderr) = child.stderr.take() {
            let logs = Arc::clone(&self.logs);
            std::thread::spawn(move || {
                let reader = BufReader::new(stderr);
                for line in reader.lines().map_while(Result::ok) {
                    push_log_line(&logs, line);
                }
            });
        }

        let stdout = child
            .stdout
            .take()
            .ok_or_else(|| "无法读取 mio-server-rs 标准输出".to_string())?;
        let (tx, rx) = mpsc::channel::<Result<ReadyWirePayload, String>>();
        let logs_stdout = Arc::clone(&self.logs);

        std::thread::spawn(move || {
            let reader = BufReader::new(stdout);
            let mut announced = false;
            for line in reader.lines().map_while(Result::ok) {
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

        let ready = match rx.recv_timeout(Duration::from_secs(HANDSHAKE_TIMEOUT_SECS)) {
            Ok(Ok(payload)) => payload,
            Ok(Err(msg)) => {
                let _ = child.kill();
                let _ = child.wait();
                return Err(self.format_error_with_logs(msg));
            }
            Err(_) => {
                let _ = child.kill();
                let _ = child.wait();
                return Err(self.format_error_with_logs(format!(
                    "等待 mio-server-rs 就绪握手超时（{HANDSHAKE_TIMEOUT_SECS}s）"
                )));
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
        let base = std::env::temp_dir().join(format!(
            "mio-portable-test-{}",
            generate_random_token().expect("rand")
        ));
        std::fs::create_dir_all(&base).expect("mkdir");
        assert!(resolve_portable_root_for_exe(&base).is_none());

        std::fs::write(base.join("portable.flag"), b"portable").expect("write flag");
        let resolved = resolve_portable_root_for_exe(&base).expect("portable root");
        assert_eq!(resolved, base.join("data"));

        let _ = std::fs::remove_dir_all(&base);
    }
}
