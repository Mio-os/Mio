//! BUG-0014 `mio-tools` 正反例契约测试：
//! 1. `ProcessStatus::state_label()` 与 `ProcessManager::snapshot_jobs()` 状态口径一致；
//! 2. `ProcessManager::stop()` 结构化返回 `ProcessStopOutcome`（`Signalled` / `AlreadyStopping` / `AlreadyTerminal` / `NotFound`），
//!    含并发双停窗口的确定性 `AlreadyStopping` 验证；
//! 3. `WorkEnvProcessTool` 的 `action="stop"` 与 `action="input" + signal="ctrl_c"` 在运行中、终止中、
//!    `finished`/`failed`/`cancelled` 终态、不存在与跨会话场景下的精确正反例契约。

use async_trait::async_trait;
use mio_model::SandboxMode;
use mio_tools::{
    PrivilegedExecOutcome, ProcessManager, ProcessStatus, ProcessStopOutcome, SandboxChildHandle,
    SandboxError, SandboxExecSpec, SandboxExecutor, SandboxSpawned, Tool, ToolCallContext,
    WorkEnvProcessTool, WorkEnvShellTool,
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
    let proc_tool = WorkEnvProcessTool {
        manager: Arc::clone(&pm),
    };

    let spec = SandboxExecSpec {
        sandbox_root: dir.clone(),
        cwd: dir.clone(),
        command: "long-task".into(),
        workenv_id: None,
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

    // 3. 终止进行中：二次 stop 必须精确返回 AlreadyStopping，WorkEnvProcessTool 两种入口均非报错幂等返回
    assert_eq!(pm.stop("s1", &pid), ProcessStopOutcome::AlreadyStopping);

    let ctx_s1 = ToolCallContext {
        session_id: "s1".into(),
        call_id: "c-stopping".into(),
        workspace_root: dir.clone(),
        sandbox_mode: SandboxMode::Strict,
        ..ToolCallContext::default()
    };
    let stop_while_stopping = proc_tool
        .invoke(
            json!({ "action": "stop", "process_id": pid }).as_object().unwrap(),
            &ctx_s1,
        )
        .await;
    assert!(!stop_while_stopping.is_error, "{}", stop_while_stopping.text);
    assert_eq!(
        stop_while_stopping.text,
        format!("进程 {pid} 正在终止中，无需重复停止。")
    );

    let ctrl_c_while_stopping = proc_tool
        .invoke(
            json!({ "action": "input", "process_id": pid, "signal": "ctrl_c" })
                .as_object()
                .unwrap(),
            &ctx_s1,
        )
        .await;
    assert!(!ctrl_c_while_stopping.is_error, "{}", ctrl_c_while_stopping.text);
    assert!(
        ctrl_c_while_stopping.text.contains("正在终止中"),
        "got: {}",
        ctrl_c_while_stopping.text
    );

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
async fn workenv_process_stop_and_ctrl_c_handle_all_terminal_and_negative_cases() {
    let dir = std::env::temp_dir().join(format!("mio-proc-parity-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();

    let pm = Arc::new(ProcessManager::new());
    let shell_tool = WorkEnvShellTool {
        manager: Arc::clone(&pm),
    };
    let proc_tool = WorkEnvProcessTool {
        manager: Arc::clone(&pm),
    };
    let ctx_a = ToolCallContext {
        session_id: "sess-a".into(),
        call_id: "c-a".into(),
        workspace_root: dir.clone(),
        ..ToolCallContext::default()
    };
    let ctx_b = ToolCallContext {
        session_id: "sess-b".into(),
        call_id: "c-b".into(),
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
    let stop_fin = proc_tool
        .invoke(
            json!({ "action": "stop", "process_id": fin_id }).as_object().unwrap(),
            &ctx_a,
        )
        .await;
    assert!(!stop_fin.is_error, "{}", stop_fin.text);
    assert_eq!(
        stop_fin.text,
        format!("进程 {fin_id} 已处于终态（finished），无需重复停止。")
    );
    let ctrl_fin = proc_tool
        .invoke(
            json!({ "action": "input", "process_id": fin_id, "signal": "ctrl_c" })
                .as_object()
                .unwrap(),
            &ctx_a,
        )
        .await;
    assert!(ctrl_fin.is_error, "ctrl_c on terminal must be is_error=true");
    assert_eq!(
        ctrl_fin.text,
        format!("进程 {fin_id} 已处于终态（finished），无法发送中断信号。")
    );
    assert!(!ctrl_fin.text.contains("未找到进程"));

    // 2. 非零退出（failed / exit=7）
    let (fail_id, _, _) = pm
        .spawn_shell("sess-a", &exit_nonzero_cmd(7), dir.clone(), 30, true)
        .await
        .expect("spawn fail");
    let fail_st = wait_until_terminal(&pm, "sess-a", &fail_id).await;
    assert!(matches!(fail_st, ProcessStatus::Exited(c) if c != 0), "got: {fail_st:?}");
    let stop_fail = proc_tool
        .invoke(
            json!({ "action": "stop", "process_id": fail_id }).as_object().unwrap(),
            &ctx_a,
        )
        .await;
    assert!(!stop_fail.is_error, "{}", stop_fail.text);
    assert_eq!(
        stop_fail.text,
        format!("进程 {fail_id} 已处于终态（failed），无需重复停止。")
    );
    let ctrl_fail = proc_tool
        .invoke(
            json!({ "action": "input", "process_id": fail_id, "signal": "ctrl_c" })
                .as_object()
                .unwrap(),
            &ctx_a,
        )
        .await;
    assert!(ctrl_fail.is_error);
    assert_eq!(
        ctrl_fail.text,
        format!("进程 {fail_id} 已处于终态（failed），无法发送中断信号。")
    );

    // 3. 运行中进程：先验证跨会话反例，再验证 action='stop' 正常终止与 cancelled 终态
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

    // 跨会话反例（运行中 + 已结束）均须返回“未找到进程”，且绝不终止 sess-a 的运行中进程
    for target_id in [&run_id, &fin_id] {
        let cross_stop = proc_tool
            .invoke(
                json!({ "action": "stop", "process_id": target_id }).as_object().unwrap(),
                &ctx_b,
            )
            .await;
        assert!(cross_stop.is_error);
        assert_eq!(cross_stop.text, format!("未找到进程 {target_id}。"));

        let cross_ctrl = proc_tool
            .invoke(
                json!({ "action": "input", "process_id": target_id, "signal": "ctrl_c" })
                    .as_object()
                    .unwrap(),
                &ctx_b,
            )
            .await;
        assert!(cross_ctrl.is_error);
        assert_eq!(cross_ctrl.text, format!("未找到进程 {target_id}。"));
    }
    assert!(
        pm.list_for_session("sess-a")
            .iter()
            .any(|(id, _, st)| id == &run_id && *st == ProcessStatus::Running),
        "cross-session stop/ctrl_c must never mutate session A's running process"
    );

    // 未知进程 ID 反例
    let missing_stop = proc_tool
        .invoke(
            json!({ "action": "stop", "process_id": "proc_missing" })
                .as_object()
                .unwrap(),
            &ctx_a,
        )
        .await;
    assert!(missing_stop.is_error);
    assert_eq!(missing_stop.text, "未找到进程 proc_missing。");

    let missing_ctrl = proc_tool
        .invoke(
            json!({ "action": "input", "process_id": "proc_missing", "signal": "ctrl_c" })
                .as_object()
                .unwrap(),
            &ctx_a,
        )
        .await;
    assert!(missing_ctrl.is_error);
    assert_eq!(missing_ctrl.text, "未找到进程 proc_missing。");

    // 正例：同会话 action='stop' 终止运行中进程 -> 终态 cancelled 后再 stop / ctrl_c
    let stop_run = proc_tool
        .invoke(
            json!({ "action": "stop", "process_id": run_id }).as_object().unwrap(),
            &ctx_a,
        )
        .await;
    assert!(!stop_run.is_error, "{}", stop_run.text);
    assert_eq!(stop_run.text, format!("已发送终止信号给进程 {run_id}。"));
    assert_eq!(
        wait_until_terminal(&pm, "sess-a", &run_id).await,
        ProcessStatus::Killed
    );

    let stop_cancelled = proc_tool
        .invoke(
            json!({ "action": "stop", "process_id": run_id }).as_object().unwrap(),
            &ctx_a,
        )
        .await;
    assert!(!stop_cancelled.is_error, "{}", stop_cancelled.text);
    assert_eq!(
        stop_cancelled.text,
        format!("进程 {run_id} 已处于终态（cancelled），无需重复停止。")
    );

    let ctrl_cancelled = proc_tool
        .invoke(
            json!({ "action": "input", "process_id": run_id, "signal": "ctrl_c" })
                .as_object()
                .unwrap(),
            &ctx_a,
        )
        .await;
    assert!(ctrl_cancelled.is_error);
    assert_eq!(
        ctrl_cancelled.text,
        format!("进程 {run_id} 已处于终态（cancelled），无法发送中断信号。")
    );

    // 4. 正例：同会话 ctrl_c 终止运行中进程
    let (run_id2, _, _) = pm
        .spawn_shell("sess-a", &slow_sleep_cmd(25), dir.clone(), 30, true)
        .await
        .expect("spawn slow 2");
    let ctrl_run = proc_tool
        .invoke(
            json!({ "action": "input", "process_id": run_id2, "signal": "ctrl_c" })
                .as_object()
                .unwrap(),
            &ctx_a,
        )
        .await;
    assert!(!ctrl_run.is_error, "{}", ctrl_run.text);
    assert_eq!(
        ctrl_run.text,
        format!("已向进程 {run_id2} 发送中断/终止信号。")
    );
    assert_eq!(
        wait_until_terminal(&pm, "sess-a", &run_id2).await,
        ProcessStatus::Killed
    );

    let _ = std::fs::remove_dir_all(&dir);
}
