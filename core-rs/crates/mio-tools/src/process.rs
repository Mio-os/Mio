use crate::registry::{
    arg_bool, arg_raw_str, arg_str, arg_usize, resolve_safe_path, Tool, ToolCallContext, ToolResult,
};
use crate::sandbox::{
    apply_scrubbed_env, SandboxExecSpec, SandboxExecutor, SandboxSpawned,
};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{SandboxMode, ToolAccess};
use serde_json::{json, Map, Value};
use std::collections::{BTreeMap, HashMap};
use std::path::PathBuf;
use std::process::Stdio;
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::process::Command;
use tokio::sync::Notify;
use uuid::Uuid;

const DEFAULT_WAIT_SECONDS: u64 = 15;
const MAX_WAIT_SECONDS: u64 = 120;
const MAX_LOG_BYTES: usize = 512 * 1024;
const MAX_FINISHED_PROCESSES_PER_SESSION: usize = 30;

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

/// 跨平台异步终端进程管理器（支持宿主机原生终端 + 统一平台沙箱插头 `SandboxExecutor`，前台限时等待 + 自动后台晋升）。
#[derive(Default)]
pub struct ProcessManager {
    processes: Mutex<HashMap<String, Arc<ManagedProcess>>>,
    sandbox_executor: Option<Arc<dyn SandboxExecutor>>,
}

impl ProcessManager {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn with_sandbox_executor(executor: Option<Arc<dyn SandboxExecutor>>) -> Self {
        Self {
            processes: Mutex::new(HashMap::new()),
            sandbox_executor: executor,
        }
    }

    pub fn sandbox_executor(&self) -> Option<&Arc<dyn SandboxExecutor>> {
        self.sandbox_executor.as_ref()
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
        let mut cmd = build_os_shell(command);
        cmd.current_dir(&cwd)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .kill_on_drop(true);
        if sandboxed {
            apply_scrubbed_env(&mut cmd, workspace_root.unwrap_or(&cwd), "env_scrubbed");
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

        if let Some(mut stdout) = spawned.stdout.take() {
            let m = managed.clone();
            tokio::spawn(async move {
                let mut buf = [0u8; 4096];
                while let Ok(n) = stdout.read(&mut buf).await {
                    if n == 0 {
                        break;
                    }
                    m.append_output(&String::from_utf8_lossy(&buf[..n]));
                }
            });
        }

        if let Some(mut stderr) = spawned.stderr.take() {
            let m = managed.clone();
            tokio::spawn(async move {
                let mut buf = [0u8; 4096];
                while let Ok(n) = stderr.read(&mut buf).await {
                    if n == 0 {
                        break;
                    }
                    m.append_output(&String::from_utf8_lossy(&buf[..n]));
                }
            });
        }

        let m_wait = managed.clone();
        let child_handle = spawned.handle;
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
            *m_wait.status.lock().unwrap() = final_status;
            *m_wait.finished_at.lock().unwrap() = Some(
                std::time::SystemTime::now()
                    .duration_since(std::time::UNIX_EPOCH)
                    .map(|d| d.as_millis() as i64)
                    .unwrap_or(0),
            );
            *m_wait.stdin_tx.lock().unwrap() = None;
            m_wait.done_notify.notify_waiters();
        });

        if !run_in_background && wait_seconds > 0 {
            let _ = tokio::time::timeout(
                Duration::from_secs(wait_seconds.min(MAX_WAIT_SECONDS)),
                managed.done_notify.notified(),
            )
            .await;
            // 给 stdout/stderr 收集协程一点收尾时间
            tokio::time::sleep(Duration::from_millis(25)).await;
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
        if let Some(tail) = tail_chars {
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
                    ProcessStatus::Running => ("RUNNING".to_string(), None),
                    ProcessStatus::Exited(0) => ("COMPLETED".to_string(), Some(0)),
                    ProcessStatus::Exited(code) => ("FAILED".to_string(), Some(code)),
                    ProcessStatus::Killed => ("CANCELLED".to_string(), None),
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
fn detect_windows_shell() -> &'static str {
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

// ---- workenv_shell & workenv_process ----

pub struct WorkEnvShellTool {
    pub manager: Arc<ProcessManager>,
}

#[async_trait]
impl Tool for WorkEnvShellTool {
    fn name(&self) -> &str {
        "workenv_shell"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Shell
    }

    fn definition(&self) -> ToolDefinition {
        let description = self
            .manager
            .sandbox_executor()
            .and_then(|s| s.shell_summary())
            .unwrap_or_else(shell_runtime_summary);
        ToolDefinition {
            name: self.name().into(),
            description,
            input_schema: json!({
                "type": "object",
                "properties": {
                    "command": { "type": "string", "description": "要执行的命令文本" },
                    "description": { "type": "string", "description": "简短说明（审批卡片展示用）" },
                    "cwd": { "type": "string", "description": "工作目录（相对工作区，省略 = 根目录）" },
                    "wait_seconds": { "type": "integer", "description": "前台等待秒数（默认 15，上限 120）" },
                    "run_in_background": { "type": "boolean", "description": "true = 立即转后台返回 process_id" },
                    "target": { "type": "string", "description": "执行环境：auto / native / sandbox / container（严格沙箱模式开启时强制走 OS 沙箱，忽略 native）" }
                },
                "required": ["command"]
            }),
        }
    }

    fn approval_display(&self, args: &Map<String, Value>) -> String {
        let cmd = arg_str(args, "command").unwrap_or("");
        if let Some(desc) = arg_str(args, "description") {
            format!("{desc}\n$ {cmd}")
        } else {
            cmd.to_string()
        }
    }

    fn remember_pattern(&self, args: &Map<String, Value>) -> Option<(String, String)> {
        let cmd = arg_str(args, "command")?;
        let first_word = cmd.split_whitespace().next()?;
        Some((
            format!("shell:{first_word}"),
            format!("本会话允许执行 {first_word} 命令"),
        ))
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(command) = arg_str(args, "command") else {
            return ToolResult::err("缺少命令参数 command。");
        };
        let cwd = match arg_str(args, "cwd") {
            Some(rel) => match resolve_safe_path(&ctx.workspace_root, rel) {
                Ok(p) => p,
                Err(e) => return ToolResult::err(e),
            },
            None => ctx.workspace_root.clone(),
        };
        let wait_secs = arg_usize(args, "wait_seconds")
            .map(|v| v as u64)
            .unwrap_or(DEFAULT_WAIT_SECONDS);
        let bg = arg_bool(args, "run_in_background");
        let target_arg = arg_str(args, "target").unwrap_or("auto");
        let spawn_result = if ctx.sandbox_mode == SandboxMode::Strict {
            // 严格沙箱铁律：无论模型传 auto / native / container / sandbox，一律强制走平台沙箱插头，绝不降级裸 Shell。
            let spec = SandboxExecSpec {
                sandbox_root: ctx.workspace_root.clone(),
                cwd,
                command: command.to_string(),
                workenv_id: ctx.workenv_id.clone(),
                allow_network: ctx.sandbox_allow_network,
                extra_env: BTreeMap::new(),
            };
            self.manager
                .spawn_sandboxed_exec(&ctx.session_id, &spec, wait_secs, bg)
                .await
        } else if target_arg.eq_ignore_ascii_case("sandbox") {
            let spec = SandboxExecSpec {
                sandbox_root: ctx.workspace_root.clone(),
                cwd,
                command: command.to_string(),
                workenv_id: ctx.workenv_id.clone(),
                allow_network: ctx.sandbox_allow_network,
                extra_env: BTreeMap::new(),
            };
            self.manager
                .spawn_sandboxed_exec(&ctx.session_id, &spec, wait_secs, bg)
                .await
        } else if target_arg.eq_ignore_ascii_case("container") {
            let spec = SandboxExecSpec {
                sandbox_root: ctx.workspace_root.clone(),
                cwd,
                command: command.to_string(),
                workenv_id: ctx.workenv_id.clone(),
                allow_network: ctx.sandbox_allow_network,
                extra_env: BTreeMap::new(),
            };
            self.manager
                .spawn_container_exec(&ctx.session_id, &spec, wait_secs, bg)
                .await
        } else {
            self.manager
                .spawn_shell_with_options(
                    &ctx.session_id,
                    command,
                    cwd,
                    wait_secs,
                    bg,
                    false,
                    Some(&ctx.workspace_root),
                )
                .await
        };

        match spawn_result {
            Ok((_id, ProcessStatus::Exited(code), out)) => {
                #[cfg(target_os = "windows")]
                let is_ps5 = !detect_windows_shell().eq_ignore_ascii_case("pwsh.exe");
                #[cfg(not(target_os = "windows"))]
                let is_ps5 = false;
                let final_out = append_shell_syntax_hint(command, code, &out, is_ps5);
                let text = format!("exit_code={code}\n{final_out}");
                ToolResult {
                    text,
                    is_error: code != 0,
                    deliverables: Vec::new(),
                }
            }
            Ok((id, ProcessStatus::Running, tail)) => ToolResult::ok(format!(
                "命令已转后台运行：process_id={id}（可用 workenv_process read/input/stop 控制）\n当前输出：\n{tail}"
            )),
            Ok((id, ProcessStatus::Killed, tail)) => {
                ToolResult::err(format!("进程 {id} 已终止。\n{tail}"))
            }
            Err(e) => ToolResult::err(e),
        }
    }
}

pub struct WorkEnvProcessTool {
    pub manager: Arc<ProcessManager>,
}

#[async_trait]
impl Tool for WorkEnvProcessTool {
    fn name(&self) -> &str {
        "workenv_process"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "控制后台进程：list（列进程）/ read（读日志）/ input（发 stdin 或 ctrl_c/eof）/ stop（终止）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "action": { "type": "string", "enum": ["list", "read", "input", "stop"] },
                    "process_id": { "type": "string" },
                    "offset": { "type": "integer" },
                    "tail_chars": { "type": "integer" },
                    "limit": { "type": "integer" },
                    "input": { "type": "string" },
                    "signal": { "type": "string", "enum": ["ctrl_c", "eof"] }
                },
                "required": ["action"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(action) = arg_str(args, "action") else {
            return ToolResult::err("缺少参数 action。");
        };
        match action {
            "list" => {
                let list = self.manager.list_for_session(&ctx.session_id);
                if list.is_empty() {
                    return ToolResult::ok("当前会话无托管进程。");
                }
                let lines: Vec<String> = list
                    .into_iter()
                    .map(|(id, cmd, st)| format!("{id} [{st:?}] $ {cmd}"))
                    .collect();
                ToolResult::ok(lines.join("\n"))
            }
            "read" => {
                let Some(pid) = arg_str(args, "process_id") else {
                    return ToolResult::err("缺少 process_id。");
                };
                let offset = arg_usize(args, "offset").unwrap_or(0);
                let tail = arg_usize(args, "tail_chars");
                let limit = arg_usize(args, "limit").unwrap_or(8000);
                match self
                    .manager
                    .read_log(&ctx.session_id, pid, offset, tail, limit)
                {
                    Ok((st, chunk, next)) => {
                        ToolResult::ok(format!("status={st:?} nextOffset={next}\n{chunk}"))
                    }
                    Err(e) => ToolResult::err(e),
                }
            }
            "input" => {
                let Some(pid) = arg_str(args, "process_id") else {
                    return ToolResult::err("缺少 process_id。");
                };
                let sig = arg_str(args, "signal");
                if sig == Some("ctrl_c") {
                    return match self.manager.stop(&ctx.session_id, pid) {
                        Ok(()) => ToolResult::ok(format!("已向进程 {pid} 发送中断/终止信号。")),
                        Err(e) => ToolResult::err(e),
                    };
                }
                let (bytes, close) = match sig {
                    Some("eof") => (Vec::new(), true),
                    _ => {
                        let raw = arg_raw_str(args, "input").unwrap_or("");
                        (format!("{raw}\n").into_bytes(), false)
                    }
                };
                match self
                    .manager
                    .send_input(&ctx.session_id, pid, bytes, close)
                    .await
                {
                    Ok(()) => ToolResult::ok("已向进程发送输入。"),
                    Err(e) => ToolResult::err(e),
                }
            }
            "stop" => {
                let Some(pid) = arg_str(args, "process_id") else {
                    return ToolResult::err("缺少 process_id。");
                };
                match self.manager.stop(&ctx.session_id, pid) {
                    Ok(()) => ToolResult::ok(format!("已发送终止信号给进程 {pid}。")),
                    Err(e) => ToolResult::err(e),
                }
            }
            other => ToolResult::err(format!("不支持的 action：{other}")),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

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
