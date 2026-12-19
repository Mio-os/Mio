//! Chromium 托管进程生命周期守卫与孤儿锁自愈：
//! 1. Windows 绑定 `JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE` 作业对象，杜绝宿主被 `TerminateProcess` 强杀后遗留僵尸 Chrome；
//! 2. 持久化 `<profile_dir>/.mio-cdp.pid`，启动前检测 `lockfile` 占用或遭遇退出码 `21`（`RESULT_CODE_PROFILE_IN_USE`）时，
//!    仅定向回收命令行精准匹配当前节点自有 `profile_dir` 的残留孤儿浏览器进程（绝不触碰用户个人浏览器）。

use std::path::Path;
use std::process::Stdio;
use std::time::{Duration, Instant};

/// Chromium `chrome::RESULT_CODE_PROFILE_IN_USE`（配置目录被另一浏览器进程独占锁定）。
pub const CHROME_PROFILE_IN_USE_CODE: i32 = 21;

const OWNER_PID_FILE: &str = ".mio-cdp.pid";

#[cfg(target_os = "windows")]
pub type ProcessJobGuard = mio_platform_windows::ChildJobGuard;

#[cfg(not(target_os = "windows"))]
pub struct ProcessJobGuard;

pub fn attach_process_job(pid: u32) -> Option<ProcessJobGuard> {
    #[cfg(target_os = "windows")]
    {
        mio_platform_windows::ChildJobGuard::attach_pid(pid)
    }
    #[cfg(not(target_os = "windows"))]
    {
        let _ = pid;
        None
    }
}

pub fn is_profile_in_use_exit(code: Option<i32>) -> bool {
    code == Some(CHROME_PROFILE_IN_USE_CODE)
}

pub fn write_owner_pid(profile_dir: &Path, pid: u32) {
    let _ = std::fs::write(profile_dir.join(OWNER_PID_FILE), pid.to_string());
}

pub fn clear_owner_pid(profile_dir: &Path) {
    let _ = std::fs::remove_file(profile_dir.join(OWNER_PID_FILE));
}

/// 零外部进程快速检测 `profile_dir` 是否正被其他浏览器进程独占锁定。
pub fn is_profile_locked(profile_dir: &Path) -> bool {
    #[cfg(target_os = "windows")]
    {
        use std::os::windows::fs::OpenOptionsExt;
        let lock = profile_dir.join("lockfile");
        if !lock.exists() {
            return false;
        }
        // share_mode(0) 尝试独占打开：若报错 ERROR_SHARING_VIOLATION (32)，说明确有活跃进程持有锁
        match std::fs::OpenOptions::new()
            .read(true)
            .write(true)
            .share_mode(0)
            .open(&lock)
        {
            Ok(_) => false,
            Err(e) => e.raw_os_error() == Some(32) || e.kind() == std::io::ErrorKind::PermissionDenied,
        }
    }
    #[cfg(not(target_os = "windows"))]
    {
        let lock = profile_dir.join("SingletonLock");
        lock.symlink_metadata().is_ok()
    }
}

fn normalize_dir_token(raw: &str) -> String {
    let trimmed = raw
        .trim()
        .strip_prefix(r"\\?\")
        .unwrap_or(raw.trim())
        .trim_end_matches(['/', '\\']);
    #[cfg(target_os = "windows")]
    {
        trimmed.replace('/', "\\").to_ascii_lowercase()
    }
    #[cfg(not(target_os = "windows"))]
    {
        trimmed.to_string()
    }
}

/// 精确提取命令行中的 `--user-data-dir` 参数值，并与 `profile_dir` 做严格目录相等比对，
/// 彻底避免前缀碰撞（如 `browser_profile` 误杀 `browser_profile_2`）或 URL 参数携带路径误杀个人浏览器。
pub fn cmdline_matches_user_data_dir(cmdline: &str, profile_dir: &Path) -> bool {
    let target = normalize_dir_token(&profile_dir.to_string_lossy());
    if target.len() < 8 {
        return false;
    }
    let lower = cmdline.to_ascii_lowercase();
    let flag = "--user-data-dir";
    let mut offset = 0usize;
    while let Some(rel) = lower[offset..].find(flag) {
        let idx = offset + rel;
        let boundary_before = idx == 0
            || cmdline.as_bytes()[idx - 1].is_ascii_whitespace()
            || cmdline.as_bytes()[idx - 1] == b'"';
        let after_flag = idx + flag.len();
        offset = after_flag;
        if !boundary_before || after_flag >= cmdline.len() {
            continue;
        }
        let rest = &cmdline[after_flag..];
        let val_slice = if let Some(after_eq) = rest.strip_prefix('=') {
            after_eq
        } else if rest.starts_with(char::is_whitespace) {
            rest.trim_start()
        } else {
            continue;
        };
        let extracted = if let Some(quoted) = val_slice.strip_prefix('"') {
            match quoted.find('"') {
                Some(end) => &quoted[..end],
                None => quoted,
            }
        } else if let Some(quoted) = val_slice.strip_prefix('\'') {
            match quoted.find('\'') {
                Some(end) => &quoted[..end],
                None => quoted,
            }
        } else {
            // 未加引号时兼容路径中间带空格（如 `C:\Program Files\... --flag`）：截取到下一个 ` --` 或结尾，
            // 若内部无 `--` 则再按空白截断与整体比较两者兼顾。
            if let Some(next_flag) = val_slice.find(" --") {
                val_slice[..next_flag].trim_end()
            } else {
                val_slice.trim_end()
            }
        };
        let first_tok = extracted.split_whitespace().next().unwrap_or("");
        if normalize_dir_token(extracted) == target || normalize_dir_token(first_tok) == target {
            return true;
        }
    }
    false
}

/// 校验进程镜像名与命令行是否确实为挂载当前 `profile_dir` 的 Chromium / Chrome / Edge 实例（精确解析 `--user-data-dir`，防 PID 复用误杀、前缀碰撞与正则注入）。
pub fn is_managed_browser_cmdline(image_name: &str, cmdline: &str, profile_dir: &Path) -> bool {
    let base = image_name
        .trim()
        .trim_matches('"')
        .rsplit(['/', '\\'])
        .next()
        .unwrap_or("")
        .to_ascii_lowercase();
    let is_browser = matches!(
        base.as_str(),
        "chrome.exe"
            | "msedge.exe"
            | "chromium.exe"
            | "chrome"
            | "chromium"
            | "chromium-browser"
            | "google-chrome"
            | "google-chrome-stable"
            | "msedge"
            | "microsoft-edge"
            | "google chrome"
            | "microsoft edge"
    );
    if !is_browser {
        return false;
    }
    cmdline_matches_user_data_dir(cmdline, profile_dir)
}

/// 从 `ps -ww -axo pid=,args=` 输出中按纯字面量筛选匹配指定 `profile_dir` 的浏览器进程 PID（零 `pkill -f` 正则注入）。
pub fn parse_ps_matching_pids(ps_output: &str, profile_dir: &Path, self_pid: u32) -> Vec<u32> {
    let mut pids = Vec::new();
    for line in ps_output.lines() {
        let trimmed = line.trim_start();
        let Some(ws_idx) = trimmed.find(char::is_whitespace) else {
            continue;
        };
        let Ok(pid) = trimmed[..ws_idx].parse::<u32>() else {
            continue;
        };
        if pid == 0 || pid == self_pid {
            continue;
        }
        let args = trimmed[ws_idx..].trim_start();
        if args.is_empty() {
            continue;
        }
        let image = extract_argv0_image(args);
        if is_managed_browser_cmdline(image, args, profile_dir) {
            pids.push(pid);
        }
    }
    pids
}

fn extract_argv0_image(cmdline: &str) -> &str {
    // 兼容 macOS `/Applications/Google Chrome.app/Contents/MacOS/Google Chrome --user-data-dir=...` 含空格路径
    if let Some(flag_idx) = cmdline.find(" --") {
        return cmdline[..flag_idx].trim();
    }
    cmdline.split_whitespace().next().unwrap_or("")
}

#[cfg(target_os = "windows")]
fn resolve_system_powershell() -> std::path::PathBuf {
    let sys_root = std::env::var_os("SystemRoot")
        .or_else(|| std::env::var_os("WINDIR"))
        .map(std::path::PathBuf::from)
        .unwrap_or_else(|| std::path::PathBuf::from(r"C:\Windows"));
    sys_root
        .join("System32")
        .join("WindowsPowerShell")
        .join("v1.0")
        .join("powershell.exe")
}

fn process_matches_profile(pid: u32, profile_dir: &Path) -> bool {
    #[cfg(target_os = "windows")]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        let script = format!(
            "$p = Get-CimInstance Win32_Process -Filter \"ProcessId={pid}\" -ErrorAction SilentlyContinue; if ($p) {{ Write-Output $p.Name; Write-Output $p.CommandLine }}"
        );
        let Ok(out) = std::process::Command::new(resolve_system_powershell())
            .args(["-NoProfile", "-NonInteractive", "-Command", &script])
            .stdin(Stdio::null())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .creation_flags(CREATE_NO_WINDOW)
            .output()
        else {
            return false;
        };
        if !out.status.success() {
            return false;
        }
        let text = String::from_utf8_lossy(&out.stdout);
        let mut lines = text.lines();
        let name = lines.next().unwrap_or("").trim();
        let cmdline = lines.collect::<Vec<_>>().join(" ");
        is_managed_browser_cmdline(name, &cmdline, profile_dir)
    }
    #[cfg(target_os = "linux")]
    {
        let Ok(bytes) = std::fs::read(format!("/proc/{pid}/cmdline")) else {
            return false;
        };
        let parts: Vec<String> = bytes
            .split(|&b| b == 0)
            .filter(|s| !s.is_empty())
            .map(|s| String::from_utf8_lossy(s).into_owned())
            .collect();
        let Some(argv0) = parts.first() else {
            return false;
        };
        let cmdline = parts.join(" ");
        is_managed_browser_cmdline(argv0, &cmdline, profile_dir)
    }
    #[cfg(all(not(target_os = "windows"), not(target_os = "linux")))]
    {
        let Ok(out) = std::process::Command::new("ps")
            .args(["-ww", "-p", &pid.to_string(), "-o", "args="])
            .stdin(Stdio::null())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .output()
        else {
            return false;
        };
        if !out.status.success() {
            return false;
        }
        let cmdline = String::from_utf8_lossy(&out.stdout);
        let trimmed = cmdline.trim();
        if trimmed.is_empty() {
            return false;
        }
        let image = extract_argv0_image(trimmed);
        is_managed_browser_cmdline(image, trimmed, profile_dir)
    }
}

/// 定向回收占用当前节点专属 `profile_dir` 的历史孤儿浏览器进程（绝不触碰用户个人 Chrome 或已复用的无关 PID）。
pub async fn reclaim_stale_profile_holders(profile_dir: &Path) {
    // 1. 先核验并清理本节点上次记录的 .mio-cdp.pid（必须匹配浏览器镜像与 profile_dir 才允许强杀）
    let pid_file = profile_dir.join(OWNER_PID_FILE);
    if let Ok(raw) = std::fs::read_to_string(&pid_file) {
        if let Ok(old_pid) = raw.trim().parse::<u32>() {
            if old_pid > 0 && old_pid != std::process::id() {
                let dir_check = profile_dir.to_path_buf();
                let verified = tokio::task::spawn_blocking(move || {
                    process_matches_profile(old_pid, &dir_check)
                })
                .await
                .unwrap_or(false);
                if verified {
                    tracing::warn!(
                        old_pid,
                        profile = %profile_dir.display(),
                        "清理历史遗留的 Mio 托管浏览器进程"
                    );
                    let _ = tokio::task::spawn_blocking(move || kill_process_tree(old_pid)).await;
                } else {
                    tracing::info!(
                        old_pid,
                        profile = %profile_dir.display(),
                        "跳过非浏览器或已复用 PID（安全拒绝误杀）"
                    );
                }
            }
        }
        let _ = std::fs::remove_file(&pid_file);
    }

    // 2. 若 lockfile 仍被更早版本遗留的孤儿 Chrome 锁定，按精准 profile_dir 路径定点清理
    if is_profile_locked(profile_dir) {
        let dir_owned = profile_dir.to_path_buf();
        let _ = tokio::task::spawn_blocking(move || kill_orphans_for_profile_dir(&dir_owned)).await;
    }

    // 3. 限时等待锁释放并移除陈旧锁文件
    let deadline = Instant::now() + Duration::from_millis(1200);
    while Instant::now() < deadline && is_profile_locked(profile_dir) {
        tokio::time::sleep(Duration::from_millis(60)).await;
    }
    let _ = std::fs::remove_file(profile_dir.join("lockfile"));
    let _ = std::fs::remove_file(profile_dir.join("SingletonLock"));
    let _ = std::fs::remove_file(profile_dir.join("DevToolsActivePort"));
}

/// 跨平台清理 Chromium 进程树，杜绝 GPU/Renderer/Crashpad 孤儿进程。
pub fn kill_process_tree(pid: u32) {
    #[cfg(target_os = "windows")]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        let _ = std::process::Command::new("taskkill")
            .args(["/PID", &pid.to_string(), "/T", "/F"])
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null()) // best-effort: 进程可能已退出，taskkill 失败属常态
            .creation_flags(CREATE_NO_WINDOW)
            .status();
    }
    #[cfg(not(target_os = "windows"))]
    {
        let pid_s = pid.to_string();
        // 先清直接子进程（GPU/Renderer/Crashpad）再清进程组与主进程，避免孤儿残留锁死 SingletonLock
        let _ = std::process::Command::new("pkill")
            .args(["-9", "-P", &pid_s])
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null()) // best-effort: 子进程可能已全部退出
            .status();
        let _ = std::process::Command::new("kill")
            .args(["-9", &format!("-{pid_s}")])
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null()) // best-effort: 进程组可能已退出
            .status();
        let _ = std::process::Command::new("kill")
            .args(["-9", &pid_s])
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null()) // best-effort: 主进程可能已退出
            .status();
    }
}

fn kill_orphans_for_profile_dir(profile_dir: &Path) {
    let needle = profile_dir.to_string_lossy().to_string();
    if needle.trim().len() < 8 {
        return;
    }
    #[cfg(target_os = "windows")]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        // 仅向系统查询候选浏览器进程的 PID/Name/CommandLine，统一交由 Rust 侧 `is_managed_browser_cmdline` 精确比对，
        // 彻底杜绝子串前缀碰撞误杀其他节点的浏览器或个人浏览器。
        let script = r#"
Get-CimInstance Win32_Process -Filter "Name='chrome.exe' OR Name='msedge.exe' OR Name='chromium.exe'" |
  Where-Object { $_.CommandLine } |
  ForEach-Object {
    $cmd = $_.CommandLine -replace "[\r\n]+", " "
    Write-Output "$($_.ProcessId)`t$($_.Name)`t$cmd"
  }
"#;
        if let Ok(out) = std::process::Command::new(resolve_system_powershell())
            .args(["-NoProfile", "-NonInteractive", "-Command", script])
            .stdin(Stdio::null())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .creation_flags(CREATE_NO_WINDOW)
            .output()
        {
            if !out.status.success() {
                let err_tail = String::from_utf8_lossy(&out.stderr);
                let trimmed = err_tail.trim();
                if !trimmed.is_empty() {
                    tracing::warn!(
                        profile = %needle,
                        stderr = %trimmed.chars().take(240).collect::<String>(),
                        "查询孤儿浏览器进程失败"
                    );
                }
            }
            let text = String::from_utf8_lossy(&out.stdout);
            for line in text.lines() {
                let mut parts = line.splitn(3, '\t');
                let Some(pid_s) = parts.next() else { continue };
                let Some(name) = parts.next() else { continue };
                let Some(cmdline) = parts.next() else { continue };
                if let Ok(pid) = pid_s.trim().parse::<u32>() {
                    if pid > 0
                        && pid != std::process::id()
                        && is_managed_browser_cmdline(name, cmdline, profile_dir)
                    {
                        tracing::warn!(
                            orphan_pid = pid,
                            profile = %needle,
                            "回收占用 Mio browser_profile 的孤儿浏览器进程"
                        );
                        kill_process_tree(pid);
                    }
                }
            }
        }
    }
    #[cfg(target_os = "linux")]
    {
        let self_pid = std::process::id();
        if let Ok(entries) = std::fs::read_dir("/proc") {
            for entry in entries.flatten() {
                let Ok(pid) = entry.file_name().to_string_lossy().parse::<u32>() else {
                    continue;
                };
                if pid == 0 || pid == self_pid {
                    continue;
                }
                if process_matches_profile(pid, profile_dir) {
                    tracing::warn!(
                        orphan_pid = pid,
                        profile = %needle,
                        "回收占用 Mio browser_profile 的孤儿浏览器进程"
                    );
                    kill_process_tree(pid);
                }
            }
        }
    }
    #[cfg(all(not(target_os = "windows"), not(target_os = "linux")))]
    {
        if let Ok(out) = std::process::Command::new("ps")
            .args(["-ww", "-axo", "pid=,args="])
            .stdin(Stdio::null())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .output()
        {
            if out.status.success() {
                let text = String::from_utf8_lossy(&out.stdout);
                for pid in parse_ps_matching_pids(&text, profile_dir, std::process::id()) {
                    tracing::warn!(
                        orphan_pid = pid,
                        profile = %needle,
                        "回收占用 Mio browser_profile 的孤儿浏览器进程"
                    );
                    kill_process_tree(pid);
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn recognizes_chrome_profile_in_use_exit_code() {
        assert!(is_profile_in_use_exit(Some(21)));
        assert!(!is_profile_in_use_exit(Some(0)));
        assert!(!is_profile_in_use_exit(None));
    }

    #[test]
    fn detects_unlocked_nonexistent_profile_fast() {
        let dir = std::env::temp_dir().join(format!("mio-lock-test-{}", std::process::id()));
        assert!(!is_profile_locked(&dir));
    }

    #[test]
    fn managed_browser_matcher_blocks_recycled_pids_and_regex_metachars() {
        let profile = Path::new("/tmp/mio.(prod)+[1]/browser_profile");
        assert!(is_managed_browser_cmdline(
            "/usr/bin/google-chrome",
            "/usr/bin/google-chrome --headless=new --user-data-dir=/tmp/mio.(prod)+[1]/browser_profile",
            profile,
        ));
        assert!(is_managed_browser_cmdline(
            "msedge.exe",
            "\"C:\\Program Files\\msedge.exe\" --user-data-dir=/tmp/mio.(prod)+[1]/browser_profile",
            profile,
        ));
        // PID 复用为无关进程：即使命令行包含路径也必须拒绝
        assert!(!is_managed_browser_cmdline(
            "notepad.exe",
            "notepad.exe --user-data-dir=/tmp/mio.(prod)+[1]/browser_profile",
            profile,
        ));
        // 个人 Chrome 未挂载该 --user-data-dir 必须拒绝
        assert!(!is_managed_browser_cmdline(
            "chrome.exe",
            "chrome.exe https://example.com/?p=/tmp/mio.(prod)+[1]/browser_profile",
            profile,
        ));
        // 纯字面量匹配：不能将 (prod)+ 当作正则去匹配 /tmp/mio.prodprod1/browser_profile
        let ps_out = "\
 1001 /usr/bin/chromium --user-data-dir=/tmp/mio.prod1/browser_profile
 1002 /usr/bin/chromium --user-data-dir=/tmp/mio.(prod)+[1]/browser_profile
 1003 /usr/bin/python3 --user-data-dir=/tmp/mio.(prod)+[1]/browser_profile
 1004 /Applications/Google Chrome.app/Contents/MacOS/Google Chrome --headless=new --user-data-dir=/tmp/mio.(prod)+[1]/browser_profile
 1005 /usr/bin/chromium --user-data-dir=/tmp/mio.(prod)+[1]/browser_profile_2
 1006 /usr/bin/chromium --user-data-dir=/Users/me/PersonalChrome https://example.com/?ref=/tmp/mio.(prod)+[1]/browser_profile
";
        let matched = parse_ps_matching_pids(ps_out, profile, 9999);
        assert_eq!(matched, vec![1002, 1004]);

        // 带空格与引号的路径及尾部斜杠兼容，同时拒绝前缀碰撞
        let spaced = Path::new("/tmp/mio data/browser_profile");
        assert!(is_managed_browser_cmdline(
            "chrome.exe",
            "\"C:\\Program Files\\chrome.exe\" --user-data-dir=\"/tmp/mio data/browser_profile/\" --headless=new",
            spaced,
        ));
        assert!(!is_managed_browser_cmdline(
            "chrome.exe",
            "\"C:\\Program Files\\chrome.exe\" --user-data-dir=\"/tmp/mio data/browser_profile_other\" --headless=new",
            spaced,
        ));
        assert!(!is_managed_browser_cmdline(
            "chrome.exe",
            "\"C:\\Program Files\\chrome.exe\" --user-data-dir=\"/Users/me/Chrome\" \"/tmp/mio data/browser_profile\"",
            spaced,
        ));
    }
}
