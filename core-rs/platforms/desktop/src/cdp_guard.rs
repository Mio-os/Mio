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

/// 定向回收占用当前节点专属 `profile_dir` 的历史孤儿浏览器进程（绝不触碰用户个人 Chrome）。
pub async fn reclaim_stale_profile_holders(profile_dir: &Path) {
    // 1. 先清理本节点上次记录的 .mio-cdp.pid
    let pid_file = profile_dir.join(OWNER_PID_FILE);
    if let Ok(raw) = std::fs::read_to_string(&pid_file) {
        if let Ok(old_pid) = raw.trim().parse::<u32>() {
            if old_pid > 0 && old_pid != std::process::id() {
                tracing::warn!(
                    old_pid,
                    profile = %profile_dir.display(),
                    "清理历史遗留的 Mio 托管浏览器进程"
                );
                kill_process_tree(old_pid);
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
        // 通过环境变量传路径，避免路径中的特殊字符破坏脚本语法
        let script = r#"
$target = $env:MIO_PROFILE_NEEDLE
if (-not $target) { exit 0 }
Get-CimInstance Win32_Process -Filter "Name='chrome.exe' OR Name='msedge.exe'" |
  Where-Object { $_.CommandLine -and $_.CommandLine.IndexOf($target, [System.StringComparison]::OrdinalIgnoreCase) -ge 0 } |
  ForEach-Object { Write-Output $_.ProcessId }
"#;
        if let Ok(out) = std::process::Command::new("powershell.exe")
            .args(["-NoProfile", "-NonInteractive", "-Command", script])
            .env("MIO_PROFILE_NEEDLE", &needle)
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
                if let Ok(pid) = line.trim().parse::<u32>() {
                    if pid > 0 && pid != std::process::id() {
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
    #[cfg(not(target_os = "windows"))]
    {
        let _ = std::process::Command::new("pkill")
            .args(["-f", &format!("--user-data-dir={needle}")])
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null()) // best-effort: 无匹配孤儿进程时 pkill 返回非零属常态
            .status();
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
}
