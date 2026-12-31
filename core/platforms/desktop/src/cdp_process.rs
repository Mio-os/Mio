//! 桌面端 Chromium/Chrome/Edge CDP 进程生命周期管理器（1:1 对齐 JVM `CdpBrowserProcess.kt`）。
//!
//! 关键不变量：
//! - 持久化 `--user-data-dir` 落盘于节点自有 `<data_dir>/browser_profile`（绝不吞掉建目录错误）；
//! - 采用 `--remote-debugging-port=0`（绝不开启 `--remote-allow-origins=*` 防跨站劫持），通过 `stderr` 的
//!   `DevTools listening on ws://...` 与 `DevToolsActivePort` 双通道实时捕获真实端口；
//! - 全程以真实墙上时钟（15s）限时，子进程提前退出立即中止并返回退出码与 `stderr` 摘要；
//! - 关闭与 `Drop` 时优先发送 CDP `Browser.close` 刷盘 Cookie，再按进程树兜底清理并保证释放 Job 与 PID 标记。

use crate::cdp_guard::{
    attach_process_job, clear_owner_pid, is_profile_in_use_exit, is_profile_locked,
    kill_process_tree, reclaim_stale_profile_holders, write_owner_pid, ProcessJobGuard,
};
use futures_util::{SinkExt, StreamExt};
use serde_json::json;
use std::path::{Path, PathBuf};
use std::process::Stdio;
use std::time::{Duration, Instant};
use tokio::io::{AsyncBufReadExt, AsyncReadExt, BufReader};
use tokio::process::{Child, Command};
use tokio_tungstenite::tungstenite::Message;

const LAUNCH_TIMEOUT: Duration = Duration::from_secs(15);
const MAX_STDERR_BYTES: usize = 4096;
const MAX_STDERR_LINE_BYTES: usize = 16 * 1024;

#[derive(Debug, Clone)]
pub struct CdpLaunchConfig {
    pub binary: PathBuf,
    pub profile_dir: PathBuf,
    pub visible: bool,
}

pub struct CdpProcessHandle {
    pub debug_base_url: String,
    pub browser_ws_url: Option<String>,
    pub visible: bool,
    pub user_agent: Option<String>,
    profile_dir: Option<PathBuf>,
    child: Option<Child>,
    pid: Option<u32>,
    _job: Option<ProcessJobGuard>,
}

impl CdpProcessHandle {
    /// 挂载到外部既有 CDP HTTP 调试地址（不拥有子进程生命周期）。
    pub fn external(debug_base_url: impl Into<String>) -> Self {
        Self {
            debug_base_url: debug_base_url.into().trim_end_matches('/').to_string(),
            browser_ws_url: None,
            visible: false,
            user_agent: None,
            profile_dir: None,
            child: None,
            pid: None,
            _job: None,
        }
    }

    pub fn is_managed(&self) -> bool {
        self.child.is_some()
    }

    /// 检查托管子进程是否仍在存活（外部托管模式恒返回 `true`）。
    pub fn is_alive(&mut self) -> bool {
        let Some(child) = self.child.as_mut() else {
            return true;
        };
        matches!(child.try_wait(), Ok(None))
    }

    /// 优雅停机：先发 CDP `Browser.close` 保 Cookie 落盘，超时则按进程树强制清理；所有退出路径一律清理 Job 与 PID 文件。
    pub async fn shutdown(&mut self) {
        if let Some(ws_url) = self.browser_ws_url.clone() {
            let _ = tokio::time::timeout(Duration::from_millis(1200), send_browser_close(&ws_url))
                .await;
        }
        if let Some(mut child) = self.child.take() {
            let pid = self.pid.take();
            let mut exited = false;
            let deadline = Instant::now() + Duration::from_millis(1500);
            loop {
                match child.try_wait() {
                    Ok(Some(_)) => {
                        exited = true;
                        break;
                    }
                    Ok(None) if Instant::now() < deadline => {
                        tokio::time::sleep(Duration::from_millis(60)).await;
                    }
                    _ => break,
                }
            }
            if !exited {
                if let Some(id) = pid {
                    kill_process_tree(id);
                }
                let _ = child.start_kill();
                let _ = tokio::time::timeout(Duration::from_secs(2), child.wait()).await;
            }
        }
        self._job.take();
        if let Some(dir) = &self.profile_dir {
            clear_owner_pid(dir);
        }
    }
}

impl Drop for CdpProcessHandle {
    fn drop(&mut self) {
        if let Some(mut child) = self.child.take() {
            let alive = matches!(child.try_wait(), Ok(None));
            if alive {
                if let Some(id) = self.pid.take() {
                    kill_process_tree(id);
                }
                let _ = child.start_kill();
            }
        }
        self._job.take();
        if let Some(dir) = &self.profile_dir {
            clear_owner_pid(dir);
        }
    }
}

/// 组装跨平台 Chromium/Chrome/Edge 启动参数（1:1 对齐 JVM `CdpBrowserProcess.buildLaunchArgs`）。
pub fn build_launch_args(cfg: &CdpLaunchConfig) -> Vec<String> {
    build_launch_args_inner(cfg, false)
}

fn build_launch_args_inner(cfg: &CdpLaunchConfig, no_sandbox: bool) -> Vec<String> {
    let mut args = Vec::with_capacity(20);
    if !cfg.visible {
        args.push("--headless=new".to_string());
    }
    args.push("--remote-debugging-port=0".to_string());
    args.push(format!("--user-data-dir={}", cfg.profile_dir.display()));
    args.push("--no-first-run".to_string());
    args.push("--no-default-browser-check".to_string());
    args.push("--disable-background-networking".to_string());
    args.push("--disable-sync".to_string());
    args.push("--disable-default-apps".to_string());
    args.push("--disable-extensions".to_string());
    args.push("--disable-crash-reporter".to_string());
    args.push("--disable-breakpad".to_string());
    args.push("--disable-dev-shm-usage".to_string());
    args.push("--disable-blink-features=AutomationControlled".to_string());
    args.push("--window-size=1280,800".to_string());
    if no_sandbox {
        args.push("--no-sandbox".to_string());
        args.push("--disable-gpu-sandbox".to_string());
    }
    #[cfg(target_os = "linux")]
    {
        args.push("--disable-gpu".to_string());
        if !no_sandbox {
            args.push("--no-sandbox".to_string());
        }
        args.push("--disable-setuid-sandbox".to_string());
    }
    args.push("about:blank".to_string());
    args
}

/// Windows 环境下 Chromium 沙箱 `CreateAlternateDesktop(kAlternateWinstation)` 返回
/// `SBOX_ERROR_CANNOT_CREATE_WINSTATION (12)` 触发 `base::ImmediateCrash()` 的退出码（`0x80000003`）。
const WIN_STATUS_BREAKPOINT_CODE: i32 = 0x8000_0003_u32 as i32; // -2147483645

pub fn is_sandbox_init_crash(exit_code: Option<i32>, detail: &str) -> bool {
    if exit_code == Some(WIN_STATUS_BREAKPOINT_CODE) {
        return true;
    }
    let lower = detail.to_ascii_lowercase();
    lower.contains("sbox_error") || lower.contains("cannot_create_winstation")
}

/// 启动阶段 RAII 守卫：在握手、URL 解析或 `/json/version` 就绪校验任一步失败或被取消时自动强杀进程树并清理 Job 与 PID 文件。
struct SpawnProcessGuard {
    armed: bool,
    child: Option<Child>,
    pid: Option<u32>,
    job: Option<ProcessJobGuard>,
    profile_dir: PathBuf,
}

impl SpawnProcessGuard {
    fn new(child: Child, pid: Option<u32>, job: Option<ProcessJobGuard>, profile_dir: PathBuf) -> Self {
        Self {
            armed: true,
            child: Some(child),
            pid,
            job,
            profile_dir,
        }
    }

    fn child_mut(&mut self) -> &mut Child {
        self.child.as_mut().expect("SpawnProcessGuard child")
    }

    fn disarm(mut self) -> (Child, Option<u32>, Option<ProcessJobGuard>) {
        self.armed = false;
        (
            self.child.take().expect("SpawnProcessGuard child"),
            self.pid.take(),
            self.job.take(),
        )
    }
}

impl Drop for SpawnProcessGuard {
    fn drop(&mut self) {
        if !self.armed {
            return;
        }
        if let Some(mut child) = self.child.take() {
            if let Some(id) = self.pid.take() {
                kill_process_tree(id);
            }
            let _ = child.start_kill();
        }
        self.job.take();
        clear_owner_pid(&self.profile_dir);
    }
}

struct SpawnAttemptError {
    message: String,
    exit_code: Option<i32>,
}

/// 启动托管浏览器进程并等待 CDP 调试端点就绪（15s 真实墙上时钟上限，零盲等）。
///
/// 1. 启动前自动检测并回收占用同一 `profile_dir` 的历史孤儿浏览器进程（防止退出码 21 `RESULT_CODE_PROFILE_IN_USE`）；
/// 2. 优先使用 Chromium 完整默认沙箱启动；若在受限宿主机上下文（如桌面壳子进程）遭遇
///    `0x80000003`（`SBOX_ERROR_CANNOT_CREATE_WINSTATION`）等沙箱初始化崩溃，自动带
///    `--no-sandbox --disable-gpu-sandbox` 秒级回退重试；
/// 3. 若仍遇退出码 `21`（配置目录被占），定点回收孤儿进程后再重试一次。
pub async fn spawn_chrome_cdp(
    cfg: &CdpLaunchConfig,
    http: &reqwest::Client,
) -> Result<CdpProcessHandle, String> {
    if is_profile_locked(&cfg.profile_dir) {
        reclaim_stale_profile_holders(&cfg.profile_dir).await;
    }
    match spawn_chrome_once(cfg, http, false).await {
        Ok(handle) => Ok(handle),
        Err(first) if is_profile_in_use_exit(first.exit_code) => {
            tracing::warn!("Chrome 报告配置目录被占用（退出码 21），回收残留孤儿进程后重试");
            reclaim_stale_profile_holders(&cfg.profile_dir).await;
            match spawn_chrome_once(cfg, http, false).await {
                Ok(h) => Ok(h),
                Err(second) if is_sandbox_init_crash(second.exit_code, &second.message) => {
                    spawn_chrome_once(cfg, http, true).await.map_err(|third| third.message)
                }
                Err(second) => Err(second.message),
            }
        }
        Err(first) if is_sandbox_init_crash(first.exit_code, &first.message) => {
            tracing::warn!(
                exit_code = ?first.exit_code,
                "Chrome 默认沙箱初始化失败，自动以 --no-sandbox 回退重试"
            );
            if is_profile_locked(&cfg.profile_dir) {
                reclaim_stale_profile_holders(&cfg.profile_dir).await;
            }
            match spawn_chrome_once(cfg, http, true).await {
                Ok(h) => Ok(h),
                Err(second) if is_profile_in_use_exit(second.exit_code) => {
                    tracing::warn!("沙箱回退重试遇退出码 21（配置目录被占用），回收孤儿进程后再重试");
                    reclaim_stale_profile_holders(&cfg.profile_dir).await;
                    spawn_chrome_once(cfg, http, true)
                        .await
                        .map_err(|third| format!("{}；回收孤儿锁后重试仍失败：{}", first.message, third.message))
                }
                Err(second) => {
                    Err(format!("{}；沙箱回退重试仍失败：{}", first.message, second.message))
                }
            }
        }
        Err(first) => Err(first.message),
    }
}

async fn spawn_chrome_once(
    cfg: &CdpLaunchConfig,
    http: &reqwest::Client,
    no_sandbox: bool,
) -> Result<CdpProcessHandle, SpawnAttemptError> {
    std::fs::create_dir_all(&cfg.profile_dir).map_err(|e| SpawnAttemptError {
        message: format!(
            "创建浏览器配置目录失败（{}）：{e}",
            cfg.profile_dir.display()
        ),
        exit_code: None,
    })?;

    // 清理上次遗留的 DevToolsActivePort，避免误读旧端口
    let active_port_file = cfg.profile_dir.join("DevToolsActivePort");
    let _ = std::fs::remove_file(&active_port_file);

    let args = build_launch_args_inner(cfg, no_sandbox);
    let mut cmd = Command::new(&cfg.binary);
    // 注意：Windows 下 Chrome/Edge 本身是 GUI 子系统程序（不会闪控制台黑框），
    // 禁止叠加 `CREATE_NO_WINDOW` 以免剥离桌面 WindowStation 上下文触发沙箱崩溃。
    cmd.args(&args)
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::piped())
        .kill_on_drop(true);

    let child = cmd.spawn().map_err(|e| SpawnAttemptError {
        message: format!("启动浏览器失败（{}）：{e}", cfg.binary.display()),
        exit_code: None,
    })?;
    let pid = child.id();
    let job = pid.and_then(attach_process_job);
    if let Some(p) = pid {
        write_owner_pid(&cfg.profile_dir, p);
    }
    let mut spawn_guard = SpawnProcessGuard::new(child, pid, job, cfg.profile_dir.clone());

    let stderr = spawn_guard
        .child_mut()
        .stderr
        .take()
        .ok_or_else(|| SpawnAttemptError {
            message: "无法捕获浏览器 stderr 输出通道。".to_string(),
            exit_code: None,
        })?;
    let mut reader = BufReader::new(stderr);
    let mut raw_line: Vec<u8> = Vec::with_capacity(512);
    let mut stderr_buf = String::new();
    let deadline = Instant::now() + LAUNCH_TIMEOUT;
    let mut tick = tokio::time::interval(Duration::from_millis(120));
    tick.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Skip);

    let mut discovered_ws: Option<String> = None;
    let mut stderr_eof = false;

    while Instant::now() < deadline {
        if let Some(ws) = read_devtools_active_port(&active_port_file) {
            discovered_ws = Some(ws);
            break;
        }
        let remain = deadline.saturating_duration_since(Instant::now());
        if remain.is_zero() {
            break;
        }

        tokio::select! {
            res = read_lossy_line_bounded_async(&mut reader, &mut raw_line, MAX_STDERR_LINE_BYTES), if !stderr_eof => {
                match res {
                    Ok(None) | Err(_) => {
                        stderr_eof = true;
                        // 某些平台上 stderr 结束稍早于 DevToolsActivePort 落盘，短暂复查一次
                        tokio::time::sleep(Duration::from_millis(150)).await;
                        if let Some(ws) = read_devtools_active_port(&active_port_file) {
                            discovered_ws = Some(ws);
                            break;
                        }
                        if let Ok(Some(status)) = spawn_guard.child_mut().try_wait() {
                            return Err(SpawnAttemptError {
                                message: format_early_exit(status.code(), &stderr_buf, &cfg.profile_dir),
                                exit_code: status.code(),
                            });
                        }
                    }
                    Ok(Some(line)) => {
                        append_stderr(&mut stderr_buf, &line);
                        if let Some(ws) = parse_devtools_ws_url(&line) {
                            discovered_ws = Some(ws);
                            break;
                        }
                    }
                }
            }
            _ = tick.tick() => {
                if let Some(ws) = read_devtools_active_port(&active_port_file) {
                    discovered_ws = Some(ws);
                    break;
                }
                if let Ok(Some(status)) = spawn_guard.child_mut().try_wait() {
                    if let Some(ws) = read_devtools_active_port(&active_port_file) {
                        discovered_ws = Some(ws);
                        break;
                    }
                    return Err(SpawnAttemptError {
                        message: format_early_exit(status.code(), &stderr_buf, &cfg.profile_dir),
                        exit_code: status.code(),
                    });
                }
            }
        }
    }

    let Some(ws_url) = discovered_ws else {
        let detail = summarize_stderr(&stderr_buf);
        return Err(SpawnAttemptError {
            message: if detail.is_empty() {
                format!(
                    "浏览器启动超时（{}s），未捕获到 CDP 调试端口（配置目录：{}）。",
                    LAUNCH_TIMEOUT.as_secs(),
                    cfg.profile_dir.display()
                )
            } else {
                format!(
                    "浏览器启动超时（{}s），未捕获到 CDP 调试端口；stderr 摘要：{detail}",
                    LAUNCH_TIMEOUT.as_secs()
                )
            },
            exit_code: None,
        });
    };

    // 后台以有界 read_until + 字节宽容排空 stderr，非 UTF-8 字节与超长无换行输出绝不导致 OOM 或管道阻塞
    if !stderr_eof {
        tokio::spawn(async move {
            let mut drain_buf = Vec::with_capacity(512);
            while let Ok(Some(_)) =
                read_lossy_line_bounded_async(&mut reader, &mut drain_buf, MAX_STDERR_LINE_BYTES)
                    .await
            {}
        });
    }

    let debug_base_url = ws_to_http_base(&ws_url).ok_or_else(|| SpawnAttemptError {
        message: format!("解析浏览器 CDP 调试地址失败：{ws_url}"),
        exit_code: None,
    })?;

    // 用短超时无代理 HTTP 客户端确认 /json/version 已就绪，失败时由 SpawnProcessGuard 自动强杀并清理 PID
    let user_agent = verify_cdp_http_ready(http, &debug_base_url, deadline)
        .await
        .map_err(|message| SpawnAttemptError {
            message,
            exit_code: None,
        })?;

    let (child, pid, job) = spawn_guard.disarm();
    Ok(CdpProcessHandle {
        debug_base_url,
        browser_ws_url: Some(ws_url),
        visible: cfg.visible,
        user_agent,
        profile_dir: Some(cfg.profile_dir.clone()),
        child: Some(child),
        pid,
        _job: job,
    })
}

/// 异步有界按行读取并做 UTF-8 宽容解码：
/// - 兼容 `tokio::select!` 取消安全（仅在完整行或 EOF 返回时清空 `buf`）；
/// - 单行超过 `max_bytes` 且无换行符时有界丢弃本行剩余字节直至 `\n` 或 EOF，防止 OOM 同时不丢失下一行。
async fn read_lossy_line_bounded_async<R: tokio::io::AsyncBufRead + Unpin>(
    reader: &mut R,
    buf: &mut Vec<u8>,
    max_bytes: usize,
) -> std::io::Result<Option<String>> {
    if buf.len() < max_bytes && !buf.ends_with(b"\n") {
        let remain = (max_bytes - buf.len()) as u64;
        let n = (&mut *reader).take(remain).read_until(b'\n', buf).await?;
        if n == 0 {
            if buf.is_empty() {
                return Ok(None);
            }
            return Ok(Some(decode_lossy_line(buf, max_bytes)));
        }
    }
    if !buf.ends_with(b"\n") {
        let mut discard = Vec::with_capacity(1024);
        loop {
            discard.clear();
            let skipped = (&mut *reader)
                .take(8192)
                .read_until(b'\n', &mut discard)
                .await?;
            if skipped == 0 || discard.ends_with(b"\n") {
                break;
            }
        }
    }
    Ok(Some(decode_lossy_line(buf, max_bytes)))
}

fn decode_lossy_line(raw: &mut Vec<u8>, max_bytes: usize) -> String {
    while matches!(raw.last(), Some(b'\n' | b'\r')) {
        raw.pop();
    }
    let slice = if raw.len() > max_bytes {
        &raw[..max_bytes]
    } else {
        raw.as_slice()
    };
    let out = String::from_utf8_lossy(slice).into_owned();
    raw.clear();
    if raw.capacity() > max_bytes.saturating_mul(2) {
        *raw = Vec::with_capacity(512);
    }
    out
}

async fn verify_cdp_http_ready(
    http: &reqwest::Client,
    debug_base_url: &str,
    deadline: Instant,
) -> Result<Option<String>, String> {
    let version_url = format!("{debug_base_url}/json/version");
    let mut last_err = String::new();
    while Instant::now() < deadline {
        match http
            .get(&version_url)
            .timeout(Duration::from_millis(800))
            .send()
            .await
        {
            Ok(resp) if resp.status().is_success() => {
                let ua = resp
                    .json::<serde_json::Value>()
                    .await
                    .ok()
                    .and_then(|v| v["User-Agent"].as_str().map(str::to_string))
                    .map(|s| s.replace("HeadlessChrome/", "Chrome/"));
                return Ok(ua);
            }
            Ok(resp) => {
                last_err = format!("HTTP {}", resp.status().as_u16());
            }
            Err(e) => {
                last_err = mio_http::format_reqwest_error(&e);
            }
        }
        tokio::time::sleep(Duration::from_millis(100)).await;
    }
    Err(format!(
        "浏览器 CDP HTTP 端点（{version_url}）在限定时间内未就绪：{last_err}"
    ))
}

async fn send_browser_close(ws_url: &str) {
    let _ = tokio::time::timeout(Duration::from_secs(3), async {
        let Ok((mut ws, _)) = tokio_tungstenite::connect_async(ws_url).await else {
            return;
        };
        let req = json!({ "id": 1, "method": "Browser.close", "params": {} });
        let _ = ws.send(Message::Text(req.to_string().into())).await;
        let _ = ws.next().await;
        let _ = ws.close(None).await;
    })
    .await;
}

fn append_stderr(buf: &mut String, line: &str) {
    if buf.len() >= MAX_STDERR_BYTES {
        return;
    }
    if !buf.is_empty() {
        buf.push('\n');
    }
    let remain = MAX_STDERR_BYTES.saturating_sub(buf.len());
    let clipped: String = line.chars().take(remain).collect();
    buf.push_str(&clipped);
}

fn summarize_stderr(raw: &str) -> String {
    let lines: Vec<&str> = raw
        .lines()
        .map(str::trim)
        .filter(|l| !l.is_empty())
        .collect();
    let tail_start = lines.len().saturating_sub(6);
    lines[tail_start..].join(" | ")
}

fn format_early_exit(code: Option<i32>, stderr_buf: &str, profile_dir: &Path) -> String {
    let code_str = match code {
        Some(WIN_STATUS_BREAKPOINT_CODE) => {
            format!("{WIN_STATUS_BREAKPOINT_CODE}（Chromium 沙箱初始化受限）")
        }
        Some(21) => "21（配置目录被另一浏览器进程独占锁定）".to_string(),
        Some(c) => c.to_string(),
        None => "unknown".to_string(),
    };
    let summary = summarize_stderr(stderr_buf);
    if summary.is_empty() {
        format!(
            "浏览器进程提前退出（退出码：{code_str}，配置目录：{}），未开放 CDP 端口。",
            profile_dir.display()
        )
    } else {
        format!("浏览器进程提前退出（退出码：{code_str}）：{summary}")
    }
}

/// 从 Chrome stderr 行中提取 `DevTools listening on ws://...`。
pub fn parse_devtools_ws_url(line: &str) -> Option<String> {
    let idx = line.find("DevTools listening on ")?;
    let rest = line[idx + "DevTools listening on ".len()..].trim();
    let url = rest.split_whitespace().next()?;
    if mio_model::has_ws_scheme(url) {
        Some(url.to_string())
    } else {
        None
    }
}

/// 从 `<profile_dir>/DevToolsActivePort` 解析 `ws://127.0.0.1:<port><ws_path>`。
pub fn read_devtools_active_port(path: &Path) -> Option<String> {
    let raw = std::fs::read_to_string(path).ok()?;
    let mut it = raw.lines().map(str::trim).filter(|l| !l.is_empty());
    let port: u16 = it.next()?.parse().ok()?;
    let ws_path = it.next().unwrap_or("/devtools/browser");
    if port == 0 {
        return None;
    }
    let normalized = if ws_path.starts_with('/') {
        ws_path.to_string()
    } else {
        format!("/{ws_path}")
    };
    Some(format!("ws://127.0.0.1:{port}{normalized}"))
}

/// 从 `ws://host:port/devtools/...` 提取对应的 `http://host:port`。
pub fn ws_to_http_base(ws_url: &str) -> Option<String> {
    let (scheme, rest) = if let Some(r) = mio_model::strip_prefix_ignore_ascii_case(ws_url, "ws://") {
        ("http://", r)
    } else {
        let r = mio_model::strip_prefix_ignore_ascii_case(ws_url, "wss://")?;
        ("https://", r)
    };
    let authority = rest.split('/').next()?;
    if authority.is_empty() || !authority.contains(':') {
        return None;
    }
    Some(format!("{scheme}{authority}"))
}

/// 跨桌面平台自动探测已安装的 Chrome / Edge / Chromium 二进制。
pub fn detect_chrome_binary() -> Option<PathBuf> {
    if let Ok(custom) = std::env::var("MIO_CHROME_PATH") {
        let p = PathBuf::from(custom.trim());
        if p.is_file() {
            return Some(p);
        }
    }

    let mut candidates: Vec<PathBuf> = Vec::new();
    #[cfg(target_os = "windows")]
    {
        for env_key in ["PROGRAMFILES", "PROGRAMFILES(X86)", "LOCALAPPDATA"] {
            if let Ok(root) = std::env::var(env_key) {
                let base = PathBuf::from(root);
                candidates.push(base.join("Google\\Chrome\\Application\\chrome.exe"));
                candidates.push(base.join("Microsoft\\Edge\\Application\\msedge.exe"));
                candidates.push(base.join("Chromium\\Application\\chrome.exe"));
            }
        }
    }
    #[cfg(target_os = "macos")]
    {
        candidates.push(PathBuf::from(
            "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
        ));
        candidates.push(PathBuf::from(
            "/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge",
        ));
        candidates.push(PathBuf::from(
            "/Applications/Chromium.app/Contents/MacOS/Chromium",
        ));
    }
    #[cfg(target_os = "linux")]
    {
        for bin in [
            "/usr/bin/google-chrome",
            "/usr/bin/google-chrome-stable",
            "/usr/bin/chromium",
            "/usr/bin/chromium-browser",
            "/usr/bin/microsoft-edge",
        ] {
            candidates.push(PathBuf::from(bin));
        }
    }

    candidates.into_iter().find(|p| p.is_file())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_devtools_ws_and_http_base() {
        let line = "\nDevTools listening on ws://127.0.0.1:60039/devtools/browser/167eba2c-b7c1";
        let ws = parse_devtools_ws_url(line).expect("ws url");
        assert_eq!(ws, "ws://127.0.0.1:60039/devtools/browser/167eba2c-b7c1");
        assert_eq!(
            ws_to_http_base(&ws).as_deref(),
            Some("http://127.0.0.1:60039")
        );
    }

    #[test]
    fn launch_args_toggle_headless_by_visible_flag() {
        let dir = PathBuf::from("browser_profile");
        let headless = build_launch_args(&CdpLaunchConfig {
            binary: PathBuf::from("chrome"),
            profile_dir: dir.clone(),
            visible: false,
        });
        assert!(headless.iter().any(|a| a == "--headless=new"));
        assert!(headless.iter().any(|a| a == "--remote-debugging-port=0"));
        assert!(
            !headless
                .iter()
                .any(|a| a.starts_with("--remote-allow-origins")),
            "must NOT pass --remote-allow-origins=* to Chrome"
        );

        let visible = build_launch_args(&CdpLaunchConfig {
            binary: PathBuf::from("chrome"),
            profile_dir: dir,
            visible: true,
        });
        assert!(!visible.iter().any(|a| a.starts_with("--headless")));
        assert!(visible.iter().any(|a| a == "--remote-debugging-port=0"));
        assert!(
            !visible
                .iter()
                .any(|a| a.starts_with("--remote-allow-origins")),
            "visible launch must also omit --remote-allow-origins"
        );

        let fallback = build_launch_args_inner(
            &CdpLaunchConfig {
                binary: PathBuf::from("chrome"),
                profile_dir: PathBuf::from("browser_profile"),
                visible: false,
            },
            true,
        );
        assert!(fallback.iter().any(|a| a == "--no-sandbox"));
        assert!(fallback.iter().any(|a| a == "--disable-gpu-sandbox"));
        assert!(is_sandbox_init_crash(Some(-2147483645), ""));
        assert!(is_sandbox_init_crash(
            Some(1),
            "SBOX_ERROR_CANNOT_CREATE_WINSTATION (12)"
        ));
        assert!(is_sandbox_init_crash(
            Some(1),
            "fatal: cannot_create_winstation"
        ));
        assert!(!is_sandbox_init_crash(Some(1), "generic error"));
        assert!(!is_sandbox_init_crash(
            Some(1),
            "error opening /tmp/sandbox/profile"
        ));
        assert!(!is_sandbox_init_crash(
            Some(1),
            "hint: try --no-sandbox flag"
        ));
    }

    #[tokio::test]
    async fn shutdown_clears_owner_pid_even_without_live_child() {
        let dir = std::env::temp_dir().join(format!("mio-cdp-shutdown-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        write_owner_pid(&dir, 999_999);
        assert!(dir.join(".mio-cdp.pid").exists());
        let mut handle = CdpProcessHandle {
            debug_base_url: "http://127.0.0.1:1".to_string(),
            browser_ws_url: None,
            visible: false,
            user_agent: None,
            profile_dir: Some(dir.clone()),
            child: None,
            pid: None,
            _job: None,
        };
        handle.shutdown().await;
        assert!(
            !dir.join(".mio-cdp.pid").exists(),
            "shutdown must clear .mio-cdp.pid on every exit path"
        );
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn decode_lossy_line_handles_non_utf8_bytes_cleanly() {
        let mut buf = b"gbk \xff\xfe DevTools listening on ws://127.0.0.1:9222/devtools/browser/abc\r\n".to_vec();
        let line = decode_lossy_line(&mut buf, MAX_STDERR_LINE_BYTES);
        assert!(buf.is_empty());
        assert_eq!(
            parse_devtools_ws_url(&line).as_deref(),
            Some("ws://127.0.0.1:9222/devtools/browser/abc")
        );
    }

    #[tokio::test]
    async fn read_lossy_line_bounded_async_caps_oversized_line_and_reads_next_line() {
        let mut data = vec![b'X'; MAX_STDERR_LINE_BYTES + 4096];
        data.push(b'\n');
        data.extend_from_slice(
            b"bad \xff\xfe DevTools listening on ws://127.0.0.1:9333/devtools/browser/xyz\r\n",
        );

        let mut reader = BufReader::new(std::io::Cursor::new(data));
        let mut buf = Vec::with_capacity(512);

        let l1 = read_lossy_line_bounded_async(&mut reader, &mut buf, MAX_STDERR_LINE_BYTES)
            .await
            .unwrap()
            .expect("first oversized line");
        assert_eq!(l1.len(), MAX_STDERR_LINE_BYTES);
        assert!(buf.capacity() <= MAX_STDERR_LINE_BYTES * 2);

        let l2 = read_lossy_line_bounded_async(&mut reader, &mut buf, MAX_STDERR_LINE_BYTES)
            .await
            .unwrap()
            .expect("second line after oversized line");
        assert_eq!(
            parse_devtools_ws_url(&l2).as_deref(),
            Some("ws://127.0.0.1:9333/devtools/browser/xyz")
        );

        assert!(
            read_lossy_line_bounded_async(&mut reader, &mut buf, MAX_STDERR_LINE_BYTES)
                .await
                .unwrap()
                .is_none()
        );
    }
}
