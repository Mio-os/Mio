//! 受管进程内部状态、RAII 强杀守卫、OS Shell 构造与环境摘要辅助（与 `process.rs` 协作）。

use crate::process::ProcessStatus;
use crate::sandbox::{SandboxError, SandboxSpawned};
use std::collections::HashMap;
use std::future::Future;
use std::sync::{Arc, Mutex};
use tokio::process::Command;
use tokio::sync::Notify;
use tokio_util::sync::CancellationToken;

pub(crate) const MAX_LOG_BYTES: usize = 4 * 1024 * 1024;
pub(crate) const MAX_FINISHED_PROCESSES_PER_SESSION: usize = 30;

pub(crate) struct ManagedProcess {
    pub(crate) id: String,
    pub(crate) session_id: String,
    pub(crate) command: String,
    pub(crate) started_at: i64,
    pub(crate) finished_at: Mutex<Option<i64>>,
    pub(crate) status: Mutex<ProcessStatus>,
    pub(crate) output: Mutex<String>,
    pub(crate) stdin_tx: Mutex<Option<tokio::sync::mpsc::Sender<Vec<u8>>>>,
    pub(crate) kill_tx: Mutex<Option<tokio::sync::oneshot::Sender<()>>>,
    pub(crate) done_notify: Arc<Notify>,
}

impl ManagedProcess {
    pub(crate) fn append_output(&self, chunk: &str) {
        let mut guard = self.output.lock().expect("proc output lock poisoned");
        guard.push_str(chunk);
        if guard.len() > MAX_LOG_BYTES {
            let cut = guard.len() - MAX_LOG_BYTES;
            let mut safe_cut = cut;
            while !guard.is_char_boundary(safe_cut) && safe_cut < guard.len() {
                safe_cut += 1;
            }
            guard.drain(..safe_cut);
        }
    }

    pub(crate) fn snapshot_tail(&self, max_chars: usize) -> String {
        let guard = self.output.lock().expect("proc output lock poisoned");
        let total = guard.chars().count();
        if total <= max_chars {
            guard.clone()
        } else {
            guard.chars().skip(total - max_chars).collect()
        }
    }

    pub(crate) fn read_slice(&self, offset: usize, limit: usize) -> (String, usize) {
        let guard = self.output.lock().expect("proc output lock poisoned");
        let bytes = guard.as_bytes();
        let start = offset.min(bytes.len());
        let mut end = (start + limit).min(bytes.len());
        while end < bytes.len() && !guard.is_char_boundary(end) {
            end += 1;
        }
        let mut safe_start = start;
        while safe_start < end && !guard.is_char_boundary(safe_start) {
            safe_start += 1;
        }
        (guard[safe_start..end].to_string(), end)
    }
}

pub(crate) fn trigger_managed_kill(proc: &ManagedProcess) -> bool {
    if !matches!(*proc.status.lock().unwrap(), ProcessStatus::Running) {
        return false;
    }
    if let Some(tx) = proc.kill_tx.lock().unwrap().take() {
        let _ = tx.send(());
        true
    } else {
        false
    }
}

/// 前台等待作用域守卫：
/// - 仅在命令自然退出或达到 `wait_seconds` 健康晋升后台时显式 `.disarm()`；
/// - 若前台等待 Future 被取消或被外部（如外层超时）强行 drop，`Drop` 自动触发整树强杀，杜绝孤儿进程泄漏。
pub(crate) struct ForegroundKillGuard {
    managed: Option<Arc<ManagedProcess>>,
}

impl ForegroundKillGuard {
    pub(crate) fn new(managed: Arc<ManagedProcess>) -> Self {
        Self {
            managed: Some(managed),
        }
    }

    pub(crate) fn disarm(&mut self) {
        self.managed = None;
    }

    pub(crate) fn trigger_kill_now(&mut self) {
        if let Some(m) = self.managed.take() {
            trigger_managed_kill(&m);
        }
    }
}

impl Drop for ForegroundKillGuard {
    fn drop(&mut self) {
        self.trigger_kill_now();
    }
}

pub(crate) async fn spawn_via_executor<F>(
    fut: F,
    cancel: Option<&CancellationToken>,
) -> Result<SandboxSpawned, String>
where
    F: Future<Output = Result<SandboxSpawned, SandboxError>>,
{
    if cancel.is_some_and(CancellationToken::is_cancelled) {
        return Err("命令执行已取消。".to_string());
    }
    let spawned = match cancel {
        Some(tok) => {
            tokio::select! {
                biased;
                _ = tok.cancelled() => return Err("命令执行已取消。".to_string()),
                res = fut => res.map_err(|e| e.to_string())?,
            }
        }
        None => fut.await.map_err(|e| e.to_string())?,
    };
    if cancel.is_some_and(CancellationToken::is_cancelled) {
        let _ = spawned.handle.kill().await;
        return Err("命令执行已取消。".to_string());
    }
    Ok(spawned)
}

pub(crate) fn prune_finished_processes(
    map: &mut HashMap<String, Arc<ManagedProcess>>,
    session_id: &str,
) {
    let mut finished: Vec<(String, i64)> = map
        .iter()
        .filter(|(_, p)| {
            p.session_id == session_id
                && !matches!(*p.status.lock().unwrap(), ProcessStatus::Running)
        })
        .map(|(id, p)| (id.clone(), p.started_at))
        .collect();
    if finished.len() <= MAX_FINISHED_PROCESSES_PER_SESSION {
        return;
    }
    finished.sort_by_key(|(_, ts)| *ts);
    let drop_n = finished.len() - MAX_FINISHED_PROCESSES_PER_SESSION;
    for (id, _) in finished.into_iter().take(drop_n) {
        map.remove(&id);
    }
}

#[cfg(target_os = "windows")]
pub(crate) fn detect_windows_shell() -> &'static str {
    use std::sync::OnceLock;
    static SHELL: OnceLock<&'static str> = OnceLock::new();
    SHELL.get_or_init(|| {
        if let Ok(path_var) = std::env::var("PATH") {
            for dir in std::env::split_paths(&path_var) {
                if dir.join("pwsh.exe").is_file() {
                    return "pwsh.exe";
                }
            }
        }
        "powershell.exe"
    })
}

pub(crate) fn build_os_shell(command: &str) -> Command {
    #[cfg(target_os = "windows")]
    {
        let shell = detect_windows_shell();
        // 统一强制 UTF-8 控制台编码，杜绝简体中文 Windows 下回显 GBK 乱码。
        let wrapped = format!(
            "$ProgressPreference='SilentlyContinue'; [Console]::InputEncoding=[System.Text.Encoding]::UTF8; [Console]::OutputEncoding=[System.Text.Encoding]::UTF8; $OutputEncoding=[System.Text.Encoding]::UTF8; {command}"
        );
        let mut cmd = Command::new(shell);
        cmd.args(["-NoProfile", "-NonInteractive", "-Command", &wrapped]);
        cmd
    }
    #[cfg(not(target_os = "windows"))]
    {
        let mut cmd = Command::new("sh");
        cmd.args(["-c", command]);
        #[cfg(unix)]
        {
            // 独立进程组（PGID = 子进程 PID），便于取消/强杀时整树回收子孙进程。
            cmd.process_group(0);
        }
        cmd
    }
}

/// 按当前宿主 OS 与实际检测到的 Shell 生成简洁、零冗余的工具环境说明（优先听平台插头自报）。
pub fn shell_runtime_summary() -> String {
    #[cfg(target_os = "windows")]
    {
        if detect_windows_shell().eq_ignore_ascii_case("pwsh.exe") {
            "在工作区执行终端命令（当前环境：Windows PowerShell 7 / pwsh；读写/搜索文件优先用 workenv_read_file/grep/glob/edit_file/apply_patch；支持前台限时等待与超时自动转后台并返回 process_id）。".to_string()
        } else {
            "在工作区执行终端命令（当前环境：Windows PowerShell 5.1，不支持 &&/|| 串联，多条命令请用 ; 分隔并结合 $?/$LASTEXITCODE；读写/搜索文件优先用 workenv_read_file/grep/glob/edit_file/apply_patch；支持前台限时等待与超时自动转后台并返回 process_id）。".to_string()
        }
    }
    #[cfg(not(target_os = "windows"))]
    {
        "在工作区执行终端命令（当前环境：POSIX sh；读写/搜索文件优先用 workenv_read_file/grep/glob/edit_file/apply_patch；支持前台限时等待与超时自动转后台并返回 process_id）。".to_string()
    }
}
