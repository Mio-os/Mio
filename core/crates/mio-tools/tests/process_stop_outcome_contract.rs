//! BUG-0014 `mio-tools` 正反例契约测试：
//! 1. `ProcessStatus::state_label()` 与 `ProcessManager::snapshot_jobs()` 状态口径一致；
//! 2. `ProcessManager::stop()` 结构化返回 `ProcessStopOutcome`（`Signalled` / `AlreadyStopping` / `AlreadyTerminal` / `NotFound`），
//!    含并发双停窗口的确定性 `AlreadyStopping` 验证；
//! 3. `ProcessManager::stop` 在运行中、终止中、`finished`/`failed`/`cancelled` 终态、不存在与跨会话场景下的精确正反例契约。

use async_trait::async_trait;
use mio_tools::{
    PrivilegedExecOutcome, ProcessManager, ProcessStatus, ProcessStopOutcome, SandboxChildHandle,
    SandboxError, SandboxExecSpec, SandboxExecutor, SandboxSpawned, Tool, ToolCallContext,
    WorkspaceShellTool,
};
use serde_json::{json, Map};
use std::sync::Arc;
use std::time::{Duration, Instant};
use tokio::sync::Notify;

fn slow_sleep_cmd(secs: u64) -> String {
    #[cfg(target_os = "windows")]
    {
        format!("Start-Sleep -Seconds {secs}")
    }
    #[cfg(not(target_os = "windows"))]
    {
        format!("sleep {secs}")
    }
}

fn exit_nonzero_cmd(code: i32) -> String {
    #[cfg(target_os = "windows")]
    {
        format!("exit {code}")
    }
    #[cfg(not(target_os = "windows"))]
    {
        format!("exit {code}")
    }
}

async fn wait_until_terminal(pm: &ProcessManager, session_id: &str, proc_id: &str) -> ProcessStatus {
    let start = Instant::now();
    while start.elapsed() < Duration::from_secs(8) {
        if let Some((_, _, st)) = pm
            .list_for_session(session_id)
            .into_iter()
            .find(|(id, _, _)| id == proc_id)
        {
            if !matches!(st, ProcessStatus::Running) {
                return st;
            }
        }
        tokio::time::sleep(Duration::from_millis(30)).await;
    }
    panic!("process {proc_id} did not reach terminal state within 8s");
}

struct GatedKillChild {
    kill_started: Arc<Notify>,
    allow_kill_finish: Arc<Notify>,
    done: Arc<Notify>,
}

#[async_trait]
impl SandboxChildHandle for GatedKillChild {
    async fn wait(&self) -> Result<i32, String> {
        self.done.notified().await;
        Ok(0)
    }

    async fn kill(&self) -> Result<(), String> {
        self.kill_started.notify_waiters();
        self.allow_kill_finish.notified().await;
        self.done.notify_waiters();
        Ok(())
    }
}

struct GatedKillExecutor {
    kill_started: Arc<Notify>,
    allow_kill_finish: Arc<Notify>,
}

#[async_trait]
impl SandboxExecutor for GatedKillExecutor {
    fn backend_name(&self) -> &str {
        "gated-kill-mock"
    }

    fn is_ready(&self) -> bool {
        true
    }

    async fn spawn_sandboxed(&self, _spec: &SandboxExecSpec) -> Result<SandboxSpawned, SandboxError> {
        Ok(SandboxSpawned {
            stdin: None,
            stdout: None,
            stderr: None,
            handle: Box::new(GatedKillChild {
                kill_started: Arc::clone(&self.kill_started),
                allow_kill_finish: Arc::clone(&self.allow_kill_finish),
                done: Arc::new(Notify::new()),
            }),
        })
    }

    async fn spawn_container(&self, spec: &SandboxExecSpec) -> Result<SandboxSpawned, SandboxError> {
        self.spawn_sandboxed(spec).await
    }

    async fn exec_privileged(
        &self,
        _target: &str,
        _spec: &SandboxExecSpec,
        _timeout_secs: u64,
    ) -> Result<PrivilegedExecOutcome, SandboxError> {
        Ok(PrivilegedExecOutcome {
            exit_code: 0,
            output: String::new(),
            timed_out: false,
        })
    }
}

#[test]
fn process_status_state_label_maps_all_variants() {
    assert_eq!(ProcessStatus::Running.state_label(), "running");
    assert_eq!(ProcessStatus::Exited(0).state_label(), "finished");
    assert_eq!(ProcessStatus::Exited(1).state_label(), "failed");
    assert_eq!(ProcessStatus::Exited(-1).state_label(), "failed");
    assert_eq!(ProcessStatus::Killed.state_label(), "cancelled");
}

#[tokio::test]
async fn stop_returns_already_stopping_deterministically_during_in_flight_kill() {
    let dir = std::env::temp_dir().join(format!("mio-stop-gate-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();

    let kill_started = Arc::new(Notify::new());
    let allow_kill_finish = Arc::new(Notify::new());
    let exec = Arc::new(GatedKillExecutor {
        kill_started: Arc::clone(&kill_started),
        allow_kill_finish: Arc::clone(&allow_kill_finish),
    });
    let pm = Arc::new(ProcessManager::with_sandbox_executor(Some(exec)));

    let spec = SandboxExecSpec {
        sandbox_root: dir.clone(),
        cwd: dir.clone(),
        command: "long-task".into(),
        container_id: None,
        allow_network: false,
        extra_env: Default::default(),
    };
    let (pid, st, _) = pm
        .spawn_sandboxed_exec("s1", &spec, 30, true)
        .await
        .expect("spawn sandboxed");
    assert_eq!(st, ProcessStatus::Running);

    // 1. 跨会话反例：s2 无法停止 s1 的运行中进程
    assert_eq!(pm.stop("s2", &pid), ProcessStopOutcome::NotFound);

    // 2. 首次停止：进入 Signalled，后台 kill() 卡在 gate 上
    let kill_notified = kill_started.notified();
    tokio::pin!(kill_notified);
    kill_notified.as_mut().enable();
    assert_eq!(pm.stop("s1", &pid), ProcessStopOutcome::Signalled);
    tokio::time::timeout(Duration::from_secs(2), kill_notified)
        .await
        .expect("kill() should start promptly");

    // 3. 终止进行中：二次 stop 必须精确返回 AlreadyStopping
    assert_eq!(pm.stop("s1", &pid), ProcessStopOutcome::AlreadyStopping);
    assert_eq!(pm.stop("s1", &pid), ProcessStopOutcome::AlreadyStopping);

    // 4. 放行 kill() 收尾：落定为 AlreadyTerminal(Killed)，snapshot_jobs state='cancelled' 且 exit=None
    allow_kill_finish.notify_waiters();
    let final_st = wait_until_terminal(&pm, "s1", &pid).await;
    assert_eq!(final_st, ProcessStatus::Killed);
    assert_eq!(
        pm.stop("s1", &pid),
        ProcessStopOutcome::AlreadyTerminal(ProcessStatus::Killed)
    );
    let snap = pm
        .snapshot_jobs()
        .into_iter()
        .find(|j| j.id == pid)
        .expect("snapshot");
    assert_eq!(snap.state, "cancelled");
    assert_eq!(snap.exit, None);

    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn process_manager_stop_handles_all_terminal_and_cross_session_negative_cases() {
    let dir = std::env::temp_dir().join(format!("mio-proc-parity-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();

    let pm = Arc::new(ProcessManager::new());
    let shell_tool = WorkspaceShellTool {
        manager: Arc::clone(&pm),
    };
    let ctx_a = ToolCallContext {
        session_id: "sess-a".into(),
        call_id: "c-a".into(),
        workspace_root: dir.clone(),
        ..ToolCallContext::default()
    };

    // 1. 正常退出（finished / exit=0）
    let (fin_id, _, _) = pm
        .spawn_shell("sess-a", "echo proc_ok", dir.clone(), 30, true)
        .await
        .expect("spawn ok");
    assert_eq!(
        wait_until_terminal(&pm, "sess-a", &fin_id).await,
        ProcessStatus::Exited(0)
    );
    assert_eq!(
        pm.stop("sess-a", &fin_id),
        ProcessStopOutcome::AlreadyTerminal(ProcessStatus::Exited(0))
    );

    // 2. 非零退出（failed / exit=7）
    let (fail_id, _, _) = pm
        .spawn_shell("sess-a", &exit_nonzero_cmd(7), dir.clone(), 30, true)
        .await
        .expect("spawn fail");
    let fail_st = wait_until_terminal(&pm, "sess-a", &fail_id).await;
    assert!(matches!(fail_st, ProcessStatus::Exited(c) if c != 0), "got: {fail_st:?}");
    assert!(matches!(
        pm.stop("sess-a", &fail_id),
        ProcessStopOutcome::AlreadyTerminal(ProcessStatus::Exited(c)) if c != 0
    ));

    // 3. 运行中进程：先验证跨会话反例，再验证 stop 正常终止与 cancelled 终态
    let mut sh_args = Map::new();
    sh_args.insert("command".into(), json!(slow_sleep_cmd(25)));
    sh_args.insert("run_in_background".into(), json!(true));
    let sh_res = shell_tool.invoke(&sh_args, &ctx_a).await;
    assert!(!sh_res.is_error, "{}", sh_res.text);
    let run_id = pm
        .list_for_session("sess-a")
        .into_iter()
        .find(|(_, _, st)| *st == ProcessStatus::Running)
        .map(|(id, _, _)| id)
        .expect("running proc");

    // 跨会话反例（运行中 + 已结束）均须返回 NotFound，且绝不终止 sess-a 的运行中进程
    for target_id in [&run_id, &fin_id] {
        assert_eq!(pm.stop("sess-b", target_id), ProcessStopOutcome::NotFound);
    }
    assert!(
        pm.list_for_session("sess-a")
            .iter()
            .any(|(id, _, st)| id == &run_id && *st == ProcessStatus::Running),
        "cross-session stop must never mutate session A's running process"
    );

    // 未知进程 ID 反例
    assert_eq!(pm.stop("sess-a", "proc_missing"), ProcessStopOutcome::NotFound);

    // 正例：同会话 stop 终止运行中进程 -> 终态 cancelled 后再 stop 返回 AlreadyTerminal(Killed)
    assert_eq!(pm.stop("sess-a", &run_id), ProcessStopOutcome::Signalled);
    assert_eq!(
        wait_until_terminal(&pm, "sess-a", &run_id).await,
        ProcessStatus::Killed
    );
    assert_eq!(
        pm.stop("sess-a", &run_id),
        ProcessStopOutcome::AlreadyTerminal(ProcessStatus::Killed)
    );

    let _ = std::fs::remove_dir_all(&dir);
}
