use crate::sandbox::{
    apply_scrubbed_env, PrivilegedExecOutcome, SandboxExecSpec, SandboxExecutor, SandboxSpawned,
};
use std::collections::HashMap;
use std::path::PathBuf;
use std::process::Stdio;
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::process::Command;
use tokio::sync::Notify;
use uuid::Uuid;

pub use crate::shell_tools::{WorkEnvProcessTool, WorkEnvShellTool};

const MAX_WAIT_SECONDS: u64 = 300;
const MAX_LOG_BYTES: usize = 4 * 1024 * 1024;
const MAX_FINISHED_PROCESSES_PER_SESSION: usize = 30;
pub const MAX_RUNNING_PROCESSES_PER_SESSION: usize = 16;
pub const MAX_RUNNING_PROCESSES_GLOBAL: usize = 32;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ProcessStatus {
    Running,
    Exited(i32),
    Killed,
}

struct ManagedProcess {
    id: String,
    session_id: String,
    command: String,
    started_at: i64,
    finished_at: Mutex<Option<i64>>,
    status: Mutex<ProcessStatus>,
    output: Mutex<String>,
    stdin_tx: Mutex<Option<tokio::sync::mpsc::Sender<Vec<u8>>>>,
    kill_tx: Mutex<Option<tokio::sync::oneshot::Sender<()>>>,
    done_notify: Notify,
}

impl ManagedProcess {
    fn append_output(&self, chunk: &str) {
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

    fn snapshot_tail(&self, max_chars: usize) -> String {
        let guard = self.output.lock().expect("proc output lock poisoned");
        let total = guard.chars().count();
        if total <= max_chars {
            guard.clone()
        } else {
            guard.chars().skip(total - max_chars).collect()
        }
    }

    fn read_slice(&self, offset: usize, limit: usize) -> (String, usize) {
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

type ProcessChangeCb = Arc<dyn Fn() + Send + Sync>;

/// 跨平台异步终端进程管理器（支持宿主机原生终端 + 统一平台沙箱插头 `SandboxExecutor`，前台限时等待 + 自动后台晋升）。
#[derive(Default)]
pub struct ProcessManager {
    processes: Mutex<HashMap<String, Arc<ManagedProcess>>>,
    sandbox_executor: Option<Arc<dyn SandboxExecutor>>,
    on_change: Option<ProcessChangeCb>,
}

impl ProcessManager {
    pub fn new() -> Self { Self::default() }

    pub fn with_sandbox_executor(executor: Option<Arc<dyn SandboxExecutor>>) -> Self {
        Self { processes: Mutex::new(HashMap::new()), sandbox_executor: executor, on_change: None }
    }

    pub fn with_on_change(mut self, cb: ProcessChangeCb) -> Self {
        self.on_change = Some(cb);
        self
    }

    pub fn check_running_capacity(&self, session_id: &str) -> Result<(), String> {
        let guard = self.processes.lock().expect("process map lock poisoned");
        let mut global_running = 0usize;
        let mut session_running = 0usize;
        for proc in guard.values() {
            if *proc.status.lock().unwrap() == ProcessStatus::Running {
                global_running += 1;
                if proc.session_id == session_id {
                    session_running += 1;
                }
            }
        }
        if session_running >= MAX_RUNNING_PROCESSES_PER_SESSION {
            return Err(format!(
                "当前会话运行中的后台进程已达上限（{session_running}/{MAX_RUNNING_PROCESSES_PER_SESSION}），请先用 workenv_process 停止旧进程。"
            ));
        }
        if global_running >= MAX_RUNNING_PROCESSES_GLOBAL {
            return Err(format!(
                "节点运行中的后台进程已达全局上限（{global_running}/{MAX_RUNNING_PROCESSES_GLOBAL}），请先停止不需要的进程。"
            ));
        }
        Ok(())
    }

    pub fn sandbox_executor(&self) -> Option<&Arc<dyn SandboxExecutor>> {
        self.sandbox_executor.as_ref()
    }

    pub fn default_shell_track(&self) -> Option<String> {
        self.sandbox_executor
            .as_ref()
            .and_then(|s| s.default_shell_track())
    }

    pub async fn spawn_shell(
        &self,
        session_id: &str,
        command: &str,
        cwd: PathBuf,
        wait_seconds: u64,
        run_in_background: bool,
    ) -> Result<(String, ProcessStatus, String), String> {
        self.spawn_shell_with_options(
            session_id,
            command,
            cwd,
            wait_seconds,
            run_in_background,
            false,
            None,
        )
        .await
    }

    #[allow(clippy::too_many_arguments)]
    pub async fn spawn_shell_with_options(
        &self,
        session_id: &str,
        command: &str,
        cwd: PathBuf,
        wait_seconds: u64,
        run_in_background: bool,
        sandboxed: bool,
        workspace_root: Option<&std::path::Path>,
    ) -> Result<(String, ProcessStatus, String), String> {
        self.spawn_shell_with_env(
            session_id,
            command,
            cwd,
            wait_seconds,
            run_in_background,
            sandboxed,
            workspace_root,
            &std::collections::BTreeMap::new(),
        )
        .await
    }

    #[allow(clippy::too_many_arguments)]
    pub async fn spawn_shell_with_env(
        &self,
        session_id: &str,
        command: &str,
        cwd: PathBuf,
        wait_seconds: u64,
        run_in_background: bool,
        sandboxed: bool,
        workspace_root: Option<&std::path::Path>,
        extra_env: &std::collections::BTreeMap<String, String>,
    ) -> Result<(String, ProcessStatus, String), String> {
        self.check_running_capacity(session_id)?;
        let mut cmd = build_os_shell(command);
        cmd.current_dir(&cwd)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .kill_on_drop(true);
        if sandboxed {
            apply_scrubbed_env(&mut cmd, workspace_root.unwrap_or(&cwd), "env_scrubbed");
        }
        for (k, v) in extra_env {
            cmd.env(k, v);
        }

        let child = cmd
            .spawn()
            .map_err(|e| format!("启动命令失败：{e}"))?;
        let spawned = SandboxSpawned::from_tokio_child(child, None);
        self.attach_spawned(session_id, command, spawned, wait_seconds, run_in_background)
            .await
    }

    /// 严格沙箱执行（Fail-Closed：未注入底座或底座未就绪时直接报错，绝不降级原生裸 Shell）。
    pub async fn spawn_sandboxed_exec(
        &self,
        session_id: &str,
        spec: &SandboxExecSpec,
        wait_seconds: u64,
        run_in_background: bool,
    ) -> Result<(String, ProcessStatus, String), String> {
        self.check_running_capacity(session_id)?;
        let Some(executor) = self.sandbox_executor.as_ref() else {
            return Err(
                "当前节点未启用操作系统级沙箱执行器（Fail-Closed 已阻止降级原生 Shell）。".to_string(),
            );
        };
        let spawned = executor
            .spawn_sandboxed(spec)
            .await
            .map_err(|e| e.to_string())?;
        self.attach_spawned(
            session_id,
            &spec.command,
            spawned,
            wait_seconds,
            run_in_background,
        )
        .await
    }

    /// 显式容器执行（如非严格模式下 `target="container"` 进入 Android PRoot）。
    pub async fn spawn_container_exec(
        &self,
        session_id: &str,
        spec: &SandboxExecSpec,
        wait_seconds: u64,
        run_in_background: bool,
    ) -> Result<(String, ProcessStatus, String), String> {
        self.check_running_capacity(session_id)?;
        let Some(executor) = self.sandbox_executor.as_ref() else {
            return Err(
                "当前宿主机未启用容器执行器（container）；如需强隔离请开启会话沙箱模式或使用 target=\"sandbox\"。".to_string(),
            );
        };
        let spawned = executor
            .spawn_container(spec)
            .await
            .map_err(|e| e.to_string())?;
        self.attach_spawned(
            session_id,
            &spec.command,
            spawned,
            wait_seconds,
            run_in_background,
        )
        .await
    }

    /// 平台特权执行轨（`target = "adb"` 或 `"root"`，委托平台插头完成权限校验与防变砖护栏）。
    pub async fn exec_privileged(
        &self,
        target: &str,
        spec: &SandboxExecSpec,
        timeout_secs: u64,
    ) -> Result<PrivilegedExecOutcome, String> {
        let Some(executor) = self.sandbox_executor.as_ref() else {
            return Err(format!("当前平台不支持 target=\"{target}\" 特权执行轨。"));
        };
        let bounded = if timeout_secs == 0 {
            crate::shell_tools::DEFAULT_WAIT_SECONDS
        } else {
            timeout_secs.clamp(1, MAX_WAIT_SECONDS)
        };
        executor
            .exec_privileged(target, spec, bounded)
            .await
            .map_err(|e| e.to_string())
    }

    async fn attach_spawned(
        &self,
        session_id: &str,
        command: &str,
        mut spawned: SandboxSpawned,
        wait_seconds: u64,
        run_in_background: bool,
    ) -> Result<(String, ProcessStatus, String), String> {
        let proc_id = format!("proc_{}", &Uuid::new_v4().to_string()[..8]);
        let (stdin_tx, mut stdin_rx) = tokio::sync::mpsc::channel::<Vec<u8>>(32);
        let (kill_tx, mut kill_rx) = tokio::sync::oneshot::channel::<()>();

        let now_ms = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_millis() as i64)
            .unwrap_or(0);
        let managed = Arc::new(ManagedProcess {
            id: proc_id.clone(),
            session_id: session_id.to_string(),
            command: command.to_string(),
            started_at: now_ms,
            finished_at: Mutex::new(None),
            status: Mutex::new(ProcessStatus::Running),
            output: Mutex::new(String::new()),
            stdin_tx: Mutex::new(Some(stdin_tx)),
            kill_tx: Mutex::new(Some(kill_tx)),
            done_notify: Notify::new(),
        });

        {
            let mut guard = self.processes.lock().expect("process map lock poisoned");
            prune_finished_processes(&mut guard, session_id);
            guard.insert(proc_id.clone(), managed.clone());
        }
        if let Some(cb) = &self.on_change { cb(); }

        if let Some(mut stdin) = spawned.stdin.take() {
            tokio::spawn(async move {
                while let Some(bytes) = stdin_rx.recv().await {
                    if stdin.write_all(&bytes).await.is_err() {
                        break;
                    }
                    let _ = stdin.flush().await;
                }
            });
        }

        let stdout_task = spawned.stdout.take().map(|mut stdout| {
            let m = managed.clone();
            tokio::spawn(async move {
                let mut buf = [0u8; 4096];
                while let Ok(n) = stdout.read(&mut buf).await {
                    if n == 0 {
                        break;
                    }
                    m.append_output(&String::from_utf8_lossy(&buf[..n]));
                }
            })
        });

        let stderr_task = spawned.stderr.take().map(|mut stderr| {
            let m = managed.clone();
            tokio::spawn(async move {
                let mut buf = [0u8; 4096];
                while let Ok(n) = stderr.read(&mut buf).await {
                    if n == 0 {
                        break;
                    }
                    m.append_output(&String::from_utf8_lossy(&buf[..n]));
                }
            })
        });

        // 必须在 spawn 等待协程前注册 Notify 监听，彻底消除极快命令（<1ms）先退出导致的丢唤醒卡死竞态。
        let done_fut = managed.done_notify.notified();
        tokio::pin!(done_fut);
        done_fut.as_mut().enable();

        let m_wait = managed.clone();
        let child_handle = spawned.handle;
        let on_change = self.on_change.clone();
        tokio::spawn(async move {
            let final_status = tokio::select! {
                _ = &mut kill_rx => {
                    let _ = child_handle.kill().await;
                    ProcessStatus::Killed
                }
                res = child_handle.wait() => {
                    match res {
                        Ok(code) => ProcessStatus::Exited(code),
                        Err(_) => ProcessStatus::Exited(-1),
                    }
                }
            };
            // 等待 stdout/stderr 管道读尽（有上限保护防子进程孙进程遗留句柄卡死）
            if let Some(h) = stdout_task {
                let _ = tokio::time::timeout(Duration::from_millis(250), h).await;
            }
            if let Some(h) = stderr_task {
                let _ = tokio::time::timeout(Duration::from_millis(250), h).await;
            }
            *m_wait.status.lock().unwrap() = final_status;
            *m_wait.finished_at.lock().unwrap() = Some(
                std::time::SystemTime::now()
                    .duration_since(std::time::UNIX_EPOCH)
                    .map(|d| d.as_millis() as i64)
                    .unwrap_or(0),
            );
            *m_wait.stdin_tx.lock().unwrap() = None;
            m_wait.done_notify.notify_waiters();
            if let Some(cb) = on_change { cb(); }
        });

        if !run_in_background && wait_seconds > 0 {
            let already_done = !matches!(
                *managed.status.lock().unwrap(),
                ProcessStatus::Running
            );
            if !already_done {
                let _ = tokio::time::timeout(
                    Duration::from_secs(wait_seconds.min(MAX_WAIT_SECONDS)),
                    done_fut,
                )
                .await;
            }
        }

        let status = managed.status.lock().unwrap().clone();
        let tail = managed.snapshot_tail(8000);
        Ok((proc_id, status, tail))
    }

    pub fn list_for_session(&self, session_id: &str) -> Vec<(String, String, ProcessStatus)> {
        let guard = self.processes.lock().expect("process map lock poisoned");
        guard
            .values()
            .filter(|p| p.session_id == session_id)
            .map(|p| (p.id.clone(), p.command.clone(), p.status.lock().unwrap().clone()))
            .collect()
    }

    pub fn read_log(
        &self,
        session_id: &str,
        proc_id: &str,
        offset: usize,
        tail_chars: Option<usize>,
        limit: usize,
    ) -> Result<(ProcessStatus, String, usize), String> {
        let proc = self.find(session_id, proc_id)?;
        let status = proc.status.lock().unwrap().clone();
        if let Some(tail) = tail_chars.filter(|&v| v > 0) {
            let text = proc.snapshot_tail(tail.min(20_000));
            let next = proc.output.lock().unwrap().len();
            return Ok((status, text, next));
        }
        let (chunk, next) = proc.read_slice(offset, limit.min(20_000));
        Ok((status, chunk, next))
    }

    pub async fn send_input(
        &self,
        session_id: &str,
        proc_id: &str,
        bytes: Vec<u8>,
        close_stdin: bool,
    ) -> Result<(), String> {
        let proc = self.find(session_id, proc_id)?;
        if close_stdin {
            *proc.stdin_tx.lock().unwrap() = None;
            return Ok(());
        }
        let tx = proc
            .stdin_tx
            .lock()
            .unwrap()
            .clone()
            .ok_or_else(|| "进程标准输入已关闭。".to_string())?;
        tx.send(bytes)
            .await
            .map_err(|_| "写入标准输入失败：进程可能已退出。".to_string())
    }

    pub fn stop(&self, session_id: &str, proc_id: &str) -> Result<(), String> {
        let proc = self.find(session_id, proc_id)?;
        let st = proc.status.lock().unwrap().clone();
        if !matches!(st, ProcessStatus::Running) {
            return Err(format!("进程 {proc_id} 已处于终态（{st:?}），无需重复终止。"));
        }
        let tx = proc.kill_tx.lock().unwrap().take();
        if let Some(tx) = tx {
            let _ = tx.send(());
            Ok(())
        } else {
            Err(format!("进程 {proc_id} 终止信号已发送或不可用。"))
        }
    }

    pub fn snapshot_jobs(&self) -> Vec<mio_model::BackgroundJobSnapshotDto> {
        let guard = self.processes.lock().expect("process map lock poisoned");
        let mut out: Vec<_> = guard
            .values()
            .map(|p| {
                let st = p.status.lock().unwrap().clone();
                let (state, exit) = match st {
                    ProcessStatus::Running => ("running".to_string(), None),
                    ProcessStatus::Exited(0) => ("finished".to_string(), Some(0)),
                    ProcessStatus::Exited(code) => ("failed".to_string(), Some(code)),
                    ProcessStatus::Killed => ("cancelled".to_string(), None),
                };
                mio_model::BackgroundJobSnapshotDto {
                    id: p.id.clone(),
                    env_id: "default".to_string(),
                    command: p.command.clone(),
                    state,
                    started_at: p.started_at,
                    finished_at: *p.finished_at.lock().unwrap(),
                    exit,
                    error: None,
                    kind: "SHELL".to_string(),
                    title: p.command.clone(),
                    session_id: (!p.session_id.is_empty()).then(|| p.session_id.clone()),
                    summary: p.snapshot_tail(200),
                    artifacts: Vec::new(),
                    cancel_action: "CANCEL".to_string(),
                }
            })
            .collect();
        out.sort_by_key(|j| std::cmp::Reverse(j.started_at));
        out
    }

    pub fn read_job_output(&self, job_id: &str) -> String {
        let guard = self.processes.lock().expect("process map lock poisoned");
        guard
            .get(job_id)
            .map(|p| p.output.lock().unwrap().clone())
            .unwrap_or_default()
    }

    pub fn cancel_job(&self, job_id: &str) -> bool {
        let guard = self.processes.lock().expect("process map lock poisoned");
        if let Some(proc) = guard.get(job_id) {
            if !matches!(*proc.status.lock().unwrap(), ProcessStatus::Running) {
                return false;
            }
            if let Some(tx) = proc.kill_tx.lock().unwrap().take() {
                let _ = tx.send(());
                return true;
            }
        }
        false
    }

    fn find(&self, session_id: &str, proc_id: &str) -> Result<Arc<ManagedProcess>, String> {
        let guard = self.processes.lock().expect("process map lock poisoned");
        guard
            .get(proc_id)
            .filter(|p| p.session_id == session_id)
            .cloned()
            .ok_or_else(|| format!("未找到进程 {proc_id}"))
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

fn build_os_shell(command: &str) -> Command {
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
        cmd
    }
}

fn prune_finished_processes(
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

#[cfg(test)]
mod tests {
    use super::*;
    use crate::registry::{Tool, ToolCallContext};
    use crate::sandbox::append_shell_syntax_hint;
    use mio_model::SandboxMode;
    use serde_json::{json, Map};

    #[test]
    fn shell_summary_mentions_runtime_and_ps5_hint_only_on_chain_parse_error() {
        let summary = shell_runtime_summary();
        assert!(summary.contains("当前环境："));

        let ps5_err = "标记“&&”不是此版本中的有效语句分隔符。ParserError: (:) [], InvalidEndOfLine";
        let hinted = append_shell_syntax_hint("echo a && dir", 1, ps5_err, true);
        assert!(hinted.contains("请改用 ; 分隔"));

        // 普通脚本失败（exit 1 但非 PS 5.1 解析错误）与成功命令必须零噪音
        let normal = append_shell_syntax_hint("echo a && dir", 1, "file not found", true);
        assert_eq!(normal, "file not found");
        let posix = append_shell_syntax_hint("echo a && ls", 1, ps5_err, false);
        assert_eq!(posix, ps5_err);
    }

    #[tokio::test]
    async fn strict_sandbox_mode_never_degrades_to_native_shell_and_blocks_target_bypass() {
        let dir = std::env::temp_dir().join(format!("mio_proc_sbx_{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let pm = Arc::new(ProcessManager::with_sandbox_executor(None));
        let tool = WorkEnvShellTool { manager: pm };

        // 即使模型显式传 target="native"，严格沙箱模式下也必须走 Fail-Closed 拒绝，绝不裸跑宿主机命令
        let ctx = ToolCallContext {
            session_id: "s-strict".into(),
            call_id: "c-strict".into(),
            workspace_root: dir.clone(),
            sandbox_mode: SandboxMode::Strict,
            ..ToolCallContext::default()
        };
        let mut args = Map::new();
        args.insert("command".into(), json!("echo escaped"));
        args.insert("target".into(), json!("native"));
        let res = tool.invoke(&args, &ctx).await;
        assert!(res.is_error, "strict sandbox without backend must fail closed");
        assert!(res.text.contains("Fail-Closed"), "got: {}", res.text);

        let _ = std::fs::remove_dir_all(&dir);
    }
}
