use crate::process_os::{
    build_os_shell, prune_finished_processes, spawn_pipe_reader, spawn_via_executor,
    trigger_managed_kill, CapacitySlotGuard, ForegroundKillGuard, ManagedProcess, OutputBuffer,
    ProcessMapState,
};
use crate::sandbox::{
    apply_scrubbed_env, PrivilegedExecOutcome, SandboxExecSpec, SandboxExecutor, SandboxSpawned,
};
use std::path::PathBuf;
use std::process::Stdio;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::io::AsyncWriteExt;
use tokio::sync::Notify;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

#[cfg(target_os = "windows")]
pub(crate) use crate::process_os::detect_windows_shell;
pub use crate::process_os::shell_runtime_summary;
pub use crate::shell_tools::WorkspaceShellTool;

const MAX_WAIT_SECONDS: u64 = 300;
pub const MAX_RUNNING_PROCESSES_PER_SESSION: usize = 16;
pub const MAX_RUNNING_PROCESSES_GLOBAL: usize = 32;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ProcessStatus {
    Running,
    Exited(i32),
    Killed,
}

impl ProcessStatus {
    /// 统一小写状态标签（1:1 对齐后台作业快照与 `job_*` 工具文案）。
    pub fn state_label(&self) -> &'static str {
        match self {
            ProcessStatus::Running => "running",
            ProcessStatus::Exited(0) => "finished",
            ProcessStatus::Exited(_) => "failed",
            ProcessStatus::Killed => "cancelled",
        }
    }
}

/// 停止托管进程的结构化回执（防止调用方丢弃错误细节而把终态误判为“未找到”）。
#[must_use]
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ProcessStopOutcome {
    /// 已向仍在运行的进程发出终止信号。
    Signalled,
    /// 已有终止信号在飞，进程正在收口终止中。
    AlreadyStopping,
    /// 进程已处于终态（`finished` / `failed` / `cancelled`），无需重复终止。
    AlreadyTerminal(ProcessStatus),
    /// 未找到目标进程，或该进程不属于当前会话。
    NotFound,
}

/// 已转入后台托管的进程终态事件（由 `ProcessManager` 线性化发射，供内核回填工具卡并投递异步完成回执）。
#[derive(Debug, Clone)]
pub struct ProcessTerminalEvent {
    pub id: String,
    pub session_id: String,
    pub command: String,
    pub status: ProcessStatus,
    pub output_tail: String,
    pub silent: bool,
}

type ProcessChangeCb = Arc<dyn Fn() + Send + Sync>;
type ProcessTerminalCb = Arc<dyn Fn(ProcessTerminalEvent) + Send + Sync>;

/// 跨平台异步终端进程管理器（支持宿主机原生终端 + 统一平台沙箱插头 `SandboxExecutor`，前台限时等待 + 自动后台晋升）。
#[derive(Default)]
pub struct ProcessManager {
    state: Arc<Mutex<ProcessMapState>>,
    sandbox_executor: Option<Arc<dyn SandboxExecutor>>,
    on_change: Option<ProcessChangeCb>,
    on_terminal: Arc<Mutex<Option<ProcessTerminalCb>>>,
}

impl ProcessManager {
    pub fn new() -> Self { Self::default() }

    pub fn with_sandbox_executor(executor: Option<Arc<dyn SandboxExecutor>>) -> Self {
        Self {
            state: Arc::new(Mutex::new(ProcessMapState::default())),
            sandbox_executor: executor,
            on_change: None,
            on_terminal: Arc::new(Mutex::new(None)),
        }
    }

    pub fn with_on_change(mut self, cb: ProcessChangeCb) -> Self {
        self.on_change = Some(cb);
        self
    }

    /// 绑定后台进程终态回调（仅对已正式进入后台托管态的进程在进入终态时触发一次，支持在 `Arc<ProcessManager>` 构建后挂载）。
    pub fn set_on_terminal(&self, cb: ProcessTerminalCb) {
        *self.on_terminal.lock().expect("on_terminal lock poisoned") = Some(cb);
    }

    pub fn check_running_capacity(&self, session_id: &str) -> Result<(), String> {
        let guard = self.state.lock().expect("process map lock poisoned");
        guard.check_capacity(session_id)
    }

    fn reserve_running_slot(&self, session_id: &str) -> Result<CapacitySlotGuard, String> {
        CapacitySlotGuard::reserve(&self.state, session_id)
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
        self.spawn_shell_with_options(session_id, command, cwd, wait_seconds, run_in_background, false, None).await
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
        let empty = std::collections::BTreeMap::new();
        self.spawn_shell_with_env(session_id, command, cwd, wait_seconds, run_in_background, sandboxed, workspace_root, &empty).await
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
        self.spawn_shell_with_env_cancellable(session_id, command, cwd, wait_seconds, run_in_background, sandboxed, workspace_root, extra_env, None).await
    }

    #[allow(clippy::too_many_arguments)]
    pub async fn spawn_shell_with_env_cancellable(
        &self,
        session_id: &str,
        command: &str,
        cwd: PathBuf,
        wait_seconds: u64,
        run_in_background: bool,
        sandboxed: bool,
        workspace_root: Option<&std::path::Path>,
        extra_env: &std::collections::BTreeMap<String, String>,
        cancel: Option<&CancellationToken>,
    ) -> Result<(String, ProcessStatus, String), String> {
        self.spawn_shell_inner(session_id, command, cwd, wait_seconds, run_in_background, false, sandboxed, workspace_root, extra_env, cancel).await
    }

    #[allow(clippy::too_many_arguments)]
    pub(crate) async fn spawn_shell_inner(
        &self,
        session_id: &str,
        command: &str,
        cwd: PathBuf,
        wait_seconds: u64,
        run_in_background: bool,
        silent: bool,
        sandboxed: bool,
        workspace_root: Option<&std::path::Path>,
        extra_env: &std::collections::BTreeMap<String, String>,
        cancel: Option<&CancellationToken>,
    ) -> Result<(String, ProcessStatus, String), String> {
        if cancel.is_some_and(CancellationToken::is_cancelled) {
            return Err("命令执行已取消。".to_string());
        }
        let slot_guard = self.reserve_running_slot(session_id)?;
        let mut cmd = build_os_shell(command);
        cmd.current_dir(&cwd)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .kill_on_drop(true);
        for (k, v) in extra_env {
            if sandboxed
                && (k.is_empty()
                    || k.contains('\0')
                    || k.contains('=')
                    || v.contains('\0')
                    || crate::sandbox::SENSITIVE_ENV_VARS
                        .iter()
                        .any(|s| s.eq_ignore_ascii_case(k)))
            {
                continue;
            }
            cmd.env(k, v);
        }
        if sandboxed {
            apply_scrubbed_env(&mut cmd, workspace_root.unwrap_or(&cwd), "env_scrubbed");
        }
        let child = cmd
            .spawn()
            .map_err(|e| format!("启动命令失败：{e}"))?;
        let spawned = SandboxSpawned::from_tokio_child(child, None);
        self.attach_spawned(
            session_id,
            command,
            spawned,
            slot_guard,
            wait_seconds,
            run_in_background,
            silent,
            cancel,
        )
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
        self.spawn_sandboxed_exec_cancellable(session_id, spec, wait_seconds, run_in_background, None)
            .await
    }

    pub async fn spawn_sandboxed_exec_cancellable(
        &self,
        session_id: &str,
        spec: &SandboxExecSpec,
        wait_seconds: u64,
        run_in_background: bool,
        cancel: Option<&CancellationToken>,
    ) -> Result<(String, ProcessStatus, String), String> {
        self.spawn_sandboxed_exec_inner(session_id, spec, wait_seconds, run_in_background, false, cancel).await
    }

    pub(crate) async fn spawn_sandboxed_exec_inner(
        &self,
        session_id: &str,
        spec: &SandboxExecSpec,
        wait_seconds: u64,
        run_in_background: bool,
        silent: bool,
        cancel: Option<&CancellationToken>,
    ) -> Result<(String, ProcessStatus, String), String> {
        if cancel.is_some_and(CancellationToken::is_cancelled) {
            return Err("命令执行已取消。".to_string());
        }
        let Some(executor) = self.sandbox_executor.as_ref() else {
            return Err(
                "当前节点未启用操作系统级沙箱执行器（Fail-Closed 已阻止降级原生 Shell）。".to_string(),
            );
        };
        let slot_guard = self.reserve_running_slot(session_id)?;
        let spawned = spawn_via_executor(executor.spawn_sandboxed(spec), cancel).await?;
        self.attach_spawned(session_id, &spec.command, spawned, slot_guard, wait_seconds, run_in_background, silent, cancel).await
    }

    /// 显式容器执行（如非严格模式下 `target="container"` 进入 Android PRoot）。
    pub async fn spawn_container_exec(
        &self,
        session_id: &str,
        spec: &SandboxExecSpec,
        wait_seconds: u64,
        run_in_background: bool,
    ) -> Result<(String, ProcessStatus, String), String> {
        self.spawn_container_exec_cancellable(session_id, spec, wait_seconds, run_in_background, None)
            .await
    }

    pub async fn spawn_container_exec_cancellable(
        &self,
        session_id: &str,
        spec: &SandboxExecSpec,
        wait_seconds: u64,
        run_in_background: bool,
        cancel: Option<&CancellationToken>,
    ) -> Result<(String, ProcessStatus, String), String> {
        self.spawn_container_exec_inner(session_id, spec, wait_seconds, run_in_background, false, cancel).await
    }

    pub(crate) async fn spawn_container_exec_inner(
        &self,
        session_id: &str,
        spec: &SandboxExecSpec,
        wait_seconds: u64,
        run_in_background: bool,
        silent: bool,
        cancel: Option<&CancellationToken>,
    ) -> Result<(String, ProcessStatus, String), String> {
        if cancel.is_some_and(CancellationToken::is_cancelled) {
            return Err("命令执行已取消。".to_string());
        }
        let Some(executor) = self.sandbox_executor.as_ref() else {
            return Err(
                "当前宿主机未启用容器执行器（container）；如需强隔离请开启会话沙箱模式或使用 target=\"sandbox\"。".to_string(),
            );
        };
        let slot_guard = self.reserve_running_slot(session_id)?;
        let spawned = spawn_via_executor(executor.spawn_container(spec), cancel).await?;
        self.attach_spawned(session_id, &spec.command, spawned, slot_guard, wait_seconds, run_in_background, silent, cancel).await
    }

    /// 平台特权执行轨（`target = "adb"` 或 `"root"`，委托平台插头完成权限校验与防变砖护栏）。
    pub async fn exec_privileged(
        &self,
        target: &str,
        spec: &SandboxExecSpec,
        timeout_secs: u64,
    ) -> Result<PrivilegedExecOutcome, String> {
        self.exec_privileged_cancellable(target, spec, timeout_secs, None)
            .await
    }

    pub async fn exec_privileged_cancellable(
        &self,
        target: &str,
        spec: &SandboxExecSpec,
        timeout_secs: u64,
        cancel: Option<&CancellationToken>,
    ) -> Result<PrivilegedExecOutcome, String> {
        if cancel.is_some_and(CancellationToken::is_cancelled) {
            return Err("特权命令已取消。".to_string());
        }
        let Some(executor) = self.sandbox_executor.as_ref() else {
            return Err(format!("当前平台不支持 target=\"{target}\" 特权执行轨。"));
        };
        let bounded = if timeout_secs == 0 {
            crate::shell_tools::DEFAULT_WAIT_SECONDS
        } else {
            timeout_secs.clamp(1, MAX_WAIT_SECONDS)
        };
        match cancel {
            Some(tok) => {
                tokio::select! {
                    biased;
                    _ = tok.cancelled() => Err("特权命令已取消。".to_string()),
                    res = executor.exec_privileged(target, spec, bounded) => res.map_err(|e| e.to_string()),
                }
            }
            None => executor
                .exec_privileged(target, spec, bounded)
                .await
                .map_err(|e| e.to_string()),
        }
    }

    #[allow(clippy::too_many_arguments)]
    async fn attach_spawned(
        &self,
        session_id: &str,
        command: &str,
        mut spawned: SandboxSpawned,
        slot_guard: CapacitySlotGuard,
        wait_seconds: u64,
        run_in_background: bool,
        silent: bool,
        cancel: Option<&CancellationToken>,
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
            backgrounded: AtomicBool::new(false),
            silent,
            output: Mutex::new(OutputBuffer::default()),
            stdin_tx: Mutex::new(Some(stdin_tx)),
            kill_tx: Mutex::new(Some(kill_tx)),
            done_notify: Arc::new(Notify::new()),
        });

        {
            let mut guard = self.state.lock().expect("process map lock poisoned");
            prune_finished_processes(&mut guard.processes, session_id);
            guard.processes.insert(proc_id.clone(), managed.clone());
            slot_guard.commit_under_lock(&mut guard);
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

        let stdout_task = spawned
            .stdout
            .take()
            .map(|stdout| spawn_pipe_reader(stdout, managed.clone()));
        let stderr_task = spawned
            .stderr
            .take()
            .map(|stderr| spawn_pipe_reader(stderr, managed.clone()));

        // 必须在 spawn 等待协程前注册 Notify 监听，彻底消除极快命令（<1ms）先退出导致的丢唤醒卡死竞态。
        let done_fut = managed.done_notify.notified();
        tokio::pin!(done_fut);
        done_fut.as_mut().enable();

        let m_wait = managed.clone();
        let child_handle = spawned.handle;
        let on_change = self.on_change.clone();
        let on_terminal = self.on_terminal.clone();
        tokio::spawn(async move {
            let final_status = tokio::select! {
                biased;
                _ = &mut kill_rx => {
                    *m_wait.stdin_tx.lock().unwrap() = None;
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
            // 等待 stdout/stderr 管道读尽（有上限保护并在超时后中止读任务，防孙进程遗留句柄卡死或迟到写入）
            if let Some(mut h) = stdout_task {
                if tokio::time::timeout(Duration::from_millis(250), &mut h)
                    .await
                    .is_err()
                {
                    h.abort();
                }
            }
            if let Some(mut h) = stderr_task {
                if tokio::time::timeout(Duration::from_millis(250), &mut h)
                    .await
                    .is_err()
                {
                    h.abort();
                }
            }
            let emit_terminal = {
                let mut st = m_wait.status.lock().unwrap();
                *st = final_status.clone();
                m_wait.backgrounded.load(Ordering::SeqCst)
            };
            *m_wait.finished_at.lock().unwrap() = Some(
                std::time::SystemTime::now()
                    .duration_since(std::time::UNIX_EPOCH)
                    .map(|d| d.as_millis() as i64)
                    .unwrap_or(0),
            );
            *m_wait.stdin_tx.lock().unwrap() = None;
            // 先触发后台终态回调（让内核在 running_job_count 归零刷新前无缝接管回执保活租约），再发射 background_jobs 失效事件与唤醒前台等待者。
            if emit_terminal {
                if let Some(cb) = on_terminal.lock().ok().and_then(|g| g.clone()) {
                    cb(ProcessTerminalEvent {
                        id: m_wait.id.clone(),
                        session_id: m_wait.session_id.clone(),
                        command: m_wait.command.clone(),
                        status: final_status,
                        output_tail: m_wait.snapshot_tail(4000),
                        silent: m_wait.silent,
                    });
                }
            }
            if let Some(cb) = on_change {
                cb();
            }
            m_wait.done_notify.notify_waiters();
        });

        if !run_in_background && wait_seconds > 0 {
            let mut fg_guard = ForegroundKillGuard::new(managed.clone());
            let already_done = !matches!(
                *managed.status.lock().unwrap(),
                ProcessStatus::Running
            );
            if already_done {
                fg_guard.disarm();
            } else {
                let wait_sleep =
                    tokio::time::sleep(Duration::from_secs(wait_seconds.min(MAX_WAIT_SECONDS)));
                tokio::pin!(wait_sleep);
                let cancelled = match cancel {
                    Some(tok) => {
                        tokio::select! {
                            biased;
                            _ = tok.cancelled() => true,
                            _ = &mut done_fut => false,
                            _ = &mut wait_sleep => false,
                        }
                    }
                    None => {
                        tokio::select! {
                            _ = &mut done_fut => false,
                            _ = &mut wait_sleep => false,
                        }
                    }
                };
                if cancelled {
                    fg_guard.trigger_kill_now();
                    if matches!(*managed.status.lock().unwrap(), ProcessStatus::Running) {
                        let _ = tokio::time::timeout(Duration::from_millis(2500), &mut done_fut)
                            .await;
                    }
                } else {
                    // 正常退出或 wait_seconds 到期健康转后台：解除守卫，绝不误杀已晋升的后台作业。
                    fg_guard.disarm();
                }
            }
        }

        let status = {
            let guard = managed.status.lock().unwrap();
            let st = guard.clone();
            if matches!(st, ProcessStatus::Running) {
                managed.backgrounded.store(true, Ordering::SeqCst);
            }
            st
        };
        let tail = managed.snapshot_tail(8000);
        Ok((proc_id, status, tail))
    }

    pub fn list_for_session(&self, session_id: &str) -> Vec<(String, String, ProcessStatus)> {
        let guard = self.state.lock().expect("process map lock poisoned");
        guard
            .processes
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
            let next = proc.output_end_offset();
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
        let st = proc.status.lock().unwrap().clone();
        if !matches!(st, ProcessStatus::Running) {
            return Err(format!(
                "写入标准输入失败：进程 {proc_id} 已处于终态（{}）。",
                st.state_label()
            ));
        }
        let wrote_bytes = !bytes.is_empty();
        if wrote_bytes {
            let tx = proc
                .stdin_tx
                .lock()
                .unwrap()
                .clone()
                .ok_or_else(|| "进程标准输入已关闭。".to_string())?;
            tx.send(bytes)
                .await
                .map_err(|_| "写入标准输入失败：进程可能已退出。".to_string())?;
        }
        if close_stdin {
            let had_stdin = proc.stdin_tx.lock().unwrap().take().is_some();
            if !had_stdin && !wrote_bytes {
                return Err("进程标准输入已关闭。".to_string());
            }
        }
        Ok(())
    }

    pub fn stop(&self, session_id: &str, proc_id: &str) -> ProcessStopOutcome {
        let Ok(proc) = self.find(session_id, proc_id) else {
            return ProcessStopOutcome::NotFound;
        };
        let st = proc.status.lock().unwrap().clone();
        if !matches!(st, ProcessStatus::Running) {
            return ProcessStopOutcome::AlreadyTerminal(st);
        }
        let tx = proc.kill_tx.lock().unwrap().take();
        if let Some(tx) = tx {
            if tx.send(()).is_ok() {
                return ProcessStopOutcome::Signalled;
            }
        }
        let st_after = proc.status.lock().unwrap().clone();
        if !matches!(st_after, ProcessStatus::Running) {
            ProcessStopOutcome::AlreadyTerminal(st_after)
        } else {
            ProcessStopOutcome::AlreadyStopping
        }
    }

    pub fn snapshot_jobs(&self) -> Vec<mio_model::BackgroundJobSnapshotDto> {
        let guard = self.state.lock().expect("process map lock poisoned");
        let mut out: Vec<_> = guard
            .processes
            .values()
            .map(|p| {
                let st = p.status.lock().unwrap().clone();
                let state = st.state_label();
                debug_assert!(matches!(
                    state,
                    "running" | "finished" | "failed" | "cancelled"
                ));
                let exit = match st {
                    ProcessStatus::Exited(code) => Some(code),
                    ProcessStatus::Running | ProcessStatus::Killed => None,
                };
                mio_model::BackgroundJobSnapshotDto {
                    id: p.id.clone(),
                    env_id: "default".to_string(),
                    command: p.command.clone(),
                    state: state.to_string(),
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

    /// 统计当前处于 `Running` 状态的后台作业数量。
    pub fn running_job_count(&self) -> usize {
        let guard = self.state.lock().expect("process map lock poisoned");
        guard
            .processes
            .values()
            .filter(|p| matches!(*p.status.lock().unwrap(), ProcessStatus::Running))
            .count()
    }

    pub fn read_job_output(&self, job_id: &str) -> String {
        let guard = self.state.lock().expect("process map lock poisoned");
        guard
            .processes
            .get(job_id)
            .map(|p| p.full_output_clone())
            .unwrap_or_default()
    }

    pub fn cancel_job(&self, job_id: &str) -> bool {
        let guard = self.state.lock().expect("process map lock poisoned");
        guard
            .processes
            .get(job_id)
            .is_some_and(|proc| trigger_managed_kill(proc))
    }

    /// 终止全部运行中的受管子进程（供服务关闭/退出清理使用）。
    pub fn stop_all(&self) {
        let targets: Vec<Arc<ManagedProcess>> = {
            let guard = self.state.lock().expect("process map lock poisoned");
            guard
                .processes
                .values()
                .filter(|p| matches!(*p.status.lock().unwrap(), ProcessStatus::Running))
                .cloned()
                .collect()
        };
        for proc in targets {
            trigger_managed_kill(&proc);
        }
    }

    /// 终止并等待归属指定会话的全部运行中受管 Shell 进程收口（供删除会话级联清理使用，绝不误伤其他会话）。
    pub async fn stop_all_for_session(&self, session_id: &str) -> usize {
        let targets: Vec<Arc<ManagedProcess>> = {
            let guard = self.state.lock().expect("process map lock poisoned");
            guard
                .processes
                .values()
                .filter(|p| {
                    p.session_id == session_id
                        && matches!(*p.status.lock().unwrap(), ProcessStatus::Running)
                })
                .cloned()
                .collect()
        };
        let mut waiters = Vec::with_capacity(targets.len());
        let mut stopped = 0usize;
        for proc in targets {
            let mut notified = Box::pin(Arc::clone(&proc.done_notify).notified_owned());
            notified.as_mut().enable();
            if trigger_managed_kill(&proc) {
                stopped += 1;
                waiters.push((proc, notified));
            }
        }
        let deadline = tokio::time::Instant::now() + Duration::from_secs(3);
        for (proc, notified) in waiters {
            if !matches!(*proc.status.lock().unwrap(), ProcessStatus::Running) {
                continue;
            }
            let remain = deadline.saturating_duration_since(tokio::time::Instant::now());
            if remain.is_zero() {
                break;
            }
            let _ = tokio::time::timeout(remain, notified).await;
        }
        stopped
    }

    fn find(&self, session_id: &str, proc_id: &str) -> Result<Arc<ManagedProcess>, String> {
        let guard = self.state.lock().expect("process map lock poisoned");
        guard
            .processes
            .get(proc_id)
            .filter(|p| p.session_id == session_id)
            .cloned()
            .ok_or_else(|| format!("未找到进程 {proc_id}"))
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
    async fn running_job_count_tracks_live_background_processes_to_zero() {
        let dir = std::env::temp_dir().join(format!("mio_proc_cnt_{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let pm = ProcessManager::new();
        assert_eq!(pm.running_job_count(), 0);

        #[cfg(target_os = "windows")]
        let cmd = "Start-Sleep -Seconds 5";
        #[cfg(not(target_os = "windows"))]
        let cmd = "sleep 5";

        let (proc_id, status, _) = pm
            .spawn_shell("s-cnt", cmd, dir.clone(), 0, true)
            .await
            .unwrap();
        assert_eq!(status, ProcessStatus::Running);
        assert_eq!(pm.running_job_count(), 1);

        let _ = pm.stop("s-cnt", &proc_id);
        for _ in 0..40 {
            if pm.running_job_count() == 0 {
                break;
            }
            tokio::time::sleep(Duration::from_millis(25)).await;
        }
        assert_eq!(pm.running_job_count(), 0);
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn strict_sandbox_mode_never_degrades_to_native_shell_and_blocks_target_bypass() {
        let dir = std::env::temp_dir().join(format!("mio_proc_sbx_{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let pm = Arc::new(ProcessManager::with_sandbox_executor(None));
        let tool = WorkspaceShellTool { manager: pm };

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

    struct SlowSlotChild(Arc<Notify>);
    #[async_trait::async_trait]
    impl crate::sandbox::SandboxChildHandle for SlowSlotChild {
        async fn wait(&self) -> Result<i32, String> {
            self.0.notified().await;
            Ok(0)
        }
        async fn kill(&self) -> Result<(), String> {
            self.0.notify_waiters();
            Ok(())
        }
    }

    struct SlowCapacityExecutor {
        fail_launch: bool,
    }
    #[async_trait::async_trait]
    impl SandboxExecutor for SlowCapacityExecutor {
        fn backend_name(&self) -> &str {
            "slow-cap-mock"
        }
        fn is_ready(&self) -> bool {
            true
        }
        async fn spawn_sandboxed(
            &self,
            _spec: &SandboxExecSpec,
        ) -> Result<SandboxSpawned, crate::sandbox::SandboxError> {
            tokio::time::sleep(Duration::from_millis(40)).await;
            if self.fail_launch {
                return Err(crate::sandbox::SandboxError::LaunchFailed("boom".into()));
            }
            Ok(SandboxSpawned {
                stdin: None,
                stdout: None,
                stderr: None,
                handle: Box::new(SlowSlotChild(Arc::new(Notify::new()))),
            })
        }
    }

    #[tokio::test]
    async fn capacity_slot_reservation_prevents_concurrent_toctou_and_stop_all_cleans_up() {
        let dir = std::env::temp_dir().join(format!("mio_proc_cap_{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let pm = Arc::new(ProcessManager::with_sandbox_executor(Some(Arc::new(
            SlowCapacityExecutor { fail_launch: false },
        ))));

        let spec = SandboxExecSpec {
            sandbox_root: dir.clone(),
            cwd: dir.clone(),
            command: "sleep".into(),
            container_id: None,
            allow_network: false,
            extra_env: Default::default(),
        };

        // 同时并发发起 20 次启动，受单会话上限 16 原子预占槽位约束，绝不允许并发 TOCTOU 突破 16
        let mut handles = Vec::new();
        for _ in 0..20 {
            let pm_c = Arc::clone(&pm);
            let spec_c = spec.clone();
            handles.push(tokio::spawn(async move {
                pm_c.spawn_sandboxed_exec("s-cap", &spec_c, 30, true).await
            }));
        }
        let mut ok_count = 0usize;
        let mut err_count = 0usize;
        for h in handles {
            match h.await.unwrap() {
                Ok(_) => ok_count += 1,
                Err(_) => err_count += 1,
            }
        }
        assert_eq!(ok_count, MAX_RUNNING_PROCESSES_PER_SESSION);
        assert_eq!(err_count, 4);

        // 另一会话再启动 1 个，然后 stop_all() 应一次性终止全部会话的所有进程
        let (other_id, _, _) = pm
            .spawn_sandboxed_exec("s-other", &spec, 30, true)
            .await
            .expect("other session spawn ok");
        pm.stop_all();
        tokio::time::sleep(Duration::from_millis(80)).await;
        assert!(
            pm.list_for_session("s-cap")
                .iter()
                .all(|(_, _, st)| *st == ProcessStatus::Killed),
            "stop_all must kill all s-cap processes"
        );
        assert!(
            pm.list_for_session("s-other")
                .iter()
                .any(|(id, _, st)| id == &other_id && *st == ProcessStatus::Killed),
            "stop_all must kill s-other process"
        );

        // 失败启动的槽位必须由 RAII Drop 自动释放，不泄漏配额
        let pm_fail = Arc::new(ProcessManager::with_sandbox_executor(Some(Arc::new(
            SlowCapacityExecutor { fail_launch: true },
        ))));
        for _ in 0..(MAX_RUNNING_PROCESSES_PER_SESSION + 2) {
            let err = pm_fail
                .spawn_sandboxed_exec("s-fail", &spec, 30, true)
                .await
                .expect_err("expected launch failure");
            assert!(err.contains("boom"), "slot leaked instead of launch err: {err}");
        }

        let _ = std::fs::remove_dir_all(&dir);
    }
}
