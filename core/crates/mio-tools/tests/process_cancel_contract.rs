//! BUG-0010 `mio-tools` 取消与整树强杀正反例回归契约测试：
//! 1. 反例（嵌套子进程整树强杀）：取消前台 `workenv_shell` 嵌套慢命令，立即落定 `cancelled`、触发 `on_change`，
//!    等待超过命令 sleep 时长后绝不产生标记文件或 `STILL_ALIVE` 输出；
//! 2. 反例（外部 Future Drop RAII）：外层 `tokio::time::timeout` 在未取消令牌时强行 drop 前台等待 Future，
//!    `ForegroundKillGuard::drop` 自动整树强杀并收口为 `cancelled`；
//! 3. 反例（预取消令牌零启动）：传入已取消 `CancellationToken` 调用四轨 `workenv_shell`，直接 `is_error=true` 且零进程启动；
//! 4. 正例边界（选择性保留 + 按会话清理）：显式 `run_in_background=true` 与 `wait_seconds` 超时晋升后台进程保持存活，
//!    `stop_all_for_session` 仅精准终止目标会话进程而不误伤其他会话；
//! 5. 正反例（四轨沙箱/容器/特权 + `browser_eval`/`browser_wait` 协作取消）。

use async_trait::async_trait;
use mio_model::SandboxMode;
use mio_tools::{
    register_browser_tools, BrowserBackend, PrivilegedExecOutcome, ProcessManager, ProcessStatus,
    SandboxChildHandle, SandboxError, SandboxExecSpec, SandboxExecutor, SandboxSpawned, Tool,
    ToolCallContext, ToolRegistry, WorkEnvShellTool,
};
use serde_json::{json, Map};
use std::path::Path;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};
use tokio::sync::Notify;
use tokio_util::sync::CancellationToken;

fn nested_sleep_marker_cmd(secs: u64, marker: &Path) -> String {
    #[cfg(target_os = "windows")]
    {
        let escaped = marker.to_string_lossy().replace('\'', "''");
        format!(
            "powershell -NoProfile -NonInteractive -Command \"Start-Sleep -Seconds {secs}; Set-Content -LiteralPath '{escaped}' -Value 'STILL_ALIVE'; Write-Output 'STILL_ALIVE'\""
        )
    }
    #[cfg(not(target_os = "windows"))]
    {
        let escaped = marker.to_string_lossy().replace('\'', "'\\''");
        format!("sh -c \"sleep {secs}; echo STILL_ALIVE > '{escaped}'; echo STILL_ALIVE\"")
    }
}

fn plain_sleep_cmd(secs: u64) -> String {
    #[cfg(target_os = "windows")]
    {
        format!("Start-Sleep -Seconds {secs}")
    }
    #[cfg(not(target_os = "windows"))]
    {
        format!("sleep {secs}")
    }
}

#[tokio::test]
async fn foreground_cancel_kills_nested_process_tree_without_post_sleep_side_effects() {
    let dir = std::env::temp_dir().join(format!("mio-fg-cancel-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let marker = dir.join("still_alive.txt");

    let change_hits = Arc::new(AtomicUsize::new(0));
    let hits_cb = Arc::clone(&change_hits);
    let pm = Arc::new(ProcessManager::new().with_on_change(Arc::new(move || {
        hits_cb.fetch_add(1, Ordering::SeqCst);
    })));
    let tool = WorkEnvShellTool {
        manager: Arc::clone(&pm),
    };

    let cancel = CancellationToken::new();
    let ctx = ToolCallContext {
        session_id: "s-fg-cancel".into(),
        call_id: "c-fg-cancel".into(),
        workspace_root: dir.clone(),
        cancel: cancel.clone(),
        ..ToolCallContext::default()
    };
    let mut args = Map::new();
    args.insert("command".into(), json!(nested_sleep_marker_cmd(3, &marker)));
    args.insert("wait_seconds".into(), json!(30));

    let cancel_bg = cancel.clone();
    let pm_bg = Arc::clone(&pm);
    tokio::spawn(async move {
        let wait_started = Instant::now();
        while wait_started.elapsed() < Duration::from_secs(3) {
            if pm_bg
                .snapshot_jobs()
                .iter()
                .any(|j| j.session_id.as_deref() == Some("s-fg-cancel") && j.state == "running")
            {
                break;
            }
            tokio::time::sleep(Duration::from_millis(30)).await;
        }
        // 给嵌套子进程一点时间完成启动，再触发取消
        tokio::time::sleep(Duration::from_millis(450)).await;
        cancel_bg.cancel();
    });

    let started = Instant::now();
    let res = tool.invoke(&args, &ctx).await;
    let elapsed = started.elapsed();

    assert!(res.is_error, "cancelled foreground shell must return error result");
    assert!(
        elapsed < Duration::from_secs(4),
        "cancellation must not stall for full sleep: elapsed={elapsed:?}"
    );
    assert!(
        change_hits.load(Ordering::SeqCst) >= 2,
        "on_change must fire on both spawn and cancel settlement"
    );

    let jobs = pm.snapshot_jobs();
    assert_eq!(jobs.len(), 1);
    assert_eq!(jobs[0].state, "cancelled", "job must settle immediately to cancelled");
    assert!(jobs[0].finished_at.is_some());
    assert!(jobs[0].exit.is_none());

    // 等待超过子进程 3s sleep，验证嵌套子进程已被彻底整树强杀（既无标记文件，也不翻成 finished 或吐 STILL_ALIVE）
    tokio::time::sleep(Duration::from_millis(3_300)).await;
    assert!(
        !marker.exists(),
        "nested child survived cancellation and created marker file!"
    );
    let jobs_after = pm.snapshot_jobs();
    assert_eq!(jobs_after[0].state, "cancelled");
    assert!(jobs_after[0].exit.is_none());
    assert!(
        !pm.read_job_output(&jobs_after[0].id).contains("STILL_ALIVE"),
        "output must not contain STILL_ALIVE"
    );

    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn external_future_drop_triggers_foreground_kill_guard_raii() {
    let dir = std::env::temp_dir().join(format!("mio-raii-drop-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let marker = dir.join("drop_survived.txt");

    let pm = Arc::new(ProcessManager::new());
    let cmd = nested_sleep_marker_cmd(3, &marker);

    // 不取消 CancellationToken，直接由外层 timeout 强行 drop 前台 Future，验证 ForegroundKillGuard::drop 兜底
    let timed = tokio::time::timeout(
        Duration::from_millis(750),
        pm.spawn_shell("s-drop", &cmd, dir.clone(), 30, false),
    )
    .await;
    assert!(timed.is_err(), "outer timeout must drop foreground future");

    let settle_start = Instant::now();
    while settle_start.elapsed() < Duration::from_secs(4) {
        let jobs = pm.snapshot_jobs();
        if jobs.len() == 1 && jobs[0].state == "cancelled" {
            break;
        }
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
    let jobs = pm.snapshot_jobs();
    assert_eq!(jobs.len(), 1);
    assert_eq!(
        jobs[0].state, "cancelled",
        "dropping foreground future must settle job to cancelled"
    );

    tokio::time::sleep(Duration::from_millis(3_200)).await;
    assert!(
        !marker.exists(),
        "nested child survived RAII future drop and created marker file!"
    );
    let jobs_after = pm.snapshot_jobs();
    assert_eq!(jobs_after[0].state, "cancelled");
    assert!(!pm.read_job_output(&jobs_after[0].id).contains("STILL_ALIVE"));

    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn selective_preservation_and_stop_all_for_session_isolation() {
    let dir = std::env::temp_dir().join(format!("mio-sel-keep-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let pm = Arc::new(ProcessManager::new());

    // 1. 显式 run_in_background=true
    let (bg_id, bg_st, _) = pm
        .spawn_shell("s-keep", &plain_sleep_cmd(20), dir.clone(), 30, true)
        .await
        .unwrap();
    assert_eq!(bg_st, ProcessStatus::Running);

    // 2. 前台限时 wait_seconds=1 健康超时晋升后台（ForegroundKillGuard 必须 disarm 绝不误杀）
    let (promo_id, promo_st, _) = pm
        .spawn_shell("s-keep", &plain_sleep_cmd(20), dir.clone(), 1, false)
        .await
        .unwrap();
    assert_eq!(promo_st, ProcessStatus::Running);

    // 3. 另一无关会话 s-other 的后台进程
    let (other_id, other_st, _) = pm
        .spawn_shell("s-other", &plain_sleep_cmd(20), dir.clone(), 30, true)
        .await
        .unwrap();
    assert_eq!(other_st, ProcessStatus::Running);

    tokio::time::sleep(Duration::from_millis(150)).await;
    let list_keep = pm.list_for_session("s-keep");
    assert_eq!(list_keep.len(), 2);
    assert!(
        list_keep.iter().all(|(_, _, st)| *st == ProcessStatus::Running),
        "both explicit bg and timeout-promoted jobs must remain running"
    );

    // 4. 按会话清理仅终止 s-keep，不误伤 s-other
    let stopped = pm.stop_all_for_session("s-keep").await;
    assert_eq!(stopped, 2);
    let jobs = pm.snapshot_jobs();
    for id in [&bg_id, &promo_id] {
        let row = jobs.iter().find(|j| j.id == *id).unwrap();
        assert_eq!(row.state, "cancelled", "job {id} must be cancelled");
    }
    let other_row = jobs.iter().find(|j| j.id == other_id).unwrap();
    assert_eq!(
        other_row.state, "running",
        "stop_all_for_session must never kill unrelated session jobs"
    );

    assert_eq!(pm.stop_all_for_session("s-other").await, 1);
    let _ = std::fs::remove_dir_all(&dir);
}

struct FakeChildHandle {
    killed: Arc<AtomicBool>,
    done: Arc<Notify>,
}

#[async_trait]
impl SandboxChildHandle for FakeChildHandle {
    async fn wait(&self) -> Result<i32, String> {
        self.done.notified().await;
        Ok(0)
    }

    async fn kill(&self) -> Result<(), String> {
        self.killed.store(true, Ordering::SeqCst);
        self.done.notify_waiters();
        Ok(())
    }
}

struct MockTracksExecutor {
    spawn_calls: Arc<AtomicUsize>,
    last_killed: Arc<AtomicBool>,
}

#[async_trait]
impl SandboxExecutor for MockTracksExecutor {
    fn backend_name(&self) -> &str {
        "mock-tracks"
    }

    fn is_ready(&self) -> bool {
        true
    }

    async fn spawn_sandboxed(&self, _spec: &SandboxExecSpec) -> Result<SandboxSpawned, SandboxError> {
        self.spawn_calls.fetch_add(1, Ordering::SeqCst);
        self.last_killed.store(false, Ordering::SeqCst);
        Ok(SandboxSpawned {
            stdin: None,
            stdout: None,
            stderr: None,
            handle: Box::new(FakeChildHandle {
                killed: Arc::clone(&self.last_killed),
                done: Arc::new(Notify::new()),
            }),
        })
    }

    async fn spawn_container(&self, _spec: &SandboxExecSpec) -> Result<SandboxSpawned, SandboxError> {
        self.spawn_calls.fetch_add(1, Ordering::SeqCst);
        self.last_killed.store(false, Ordering::SeqCst);
        Ok(SandboxSpawned {
            stdin: None,
            stdout: None,
            stderr: None,
            handle: Box::new(FakeChildHandle {
                killed: Arc::clone(&self.last_killed),
                done: Arc::new(Notify::new()),
            }),
        })
    }

    async fn exec_privileged(
        &self,
        _target: &str,
        _spec: &SandboxExecSpec,
        _timeout_secs: u64,
    ) -> Result<PrivilegedExecOutcome, SandboxError> {
        self.spawn_calls.fetch_add(1, Ordering::SeqCst);
        tokio::time::sleep(Duration::from_secs(30)).await;
        Ok(PrivilegedExecOutcome {
            exit_code: 0,
            output: "NEVER".into(),
            timed_out: false,
        })
    }
}

#[tokio::test]
async fn pre_cancelled_and_all_four_shell_tracks_observe_cancellation_cleanly() {
    let dir = std::env::temp_dir().join(format!("mio-tracks-cancel-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();

    let spawn_calls = Arc::new(AtomicUsize::new(0));
    let last_killed = Arc::new(AtomicBool::new(false));
    let exec = Arc::new(MockTracksExecutor {
        spawn_calls: Arc::clone(&spawn_calls),
        last_killed: Arc::clone(&last_killed),
    });
    let pm = Arc::new(ProcessManager::with_sandbox_executor(Some(exec)));
    let tool = WorkEnvShellTool {
        manager: Arc::clone(&pm),
    };

    // 1. 反例：预取消令牌绝不启动任何进程（覆盖四轨）
    let pre = CancellationToken::new();
    pre.cancel();
    for (mode, target, env_id) in [
        (SandboxMode::Off, "native", None),
        (SandboxMode::Strict, "sandbox", None),
        (SandboxMode::Off, "container", Some("env-1")),
        (SandboxMode::Off, "adb", None),
    ] {
        let ctx = ToolCallContext {
            session_id: "s-pre".into(),
            call_id: "c-pre".into(),
            workspace_root: dir.clone(),
            workenv_id: env_id.map(str::to_string),
            sandbox_mode: mode,
            cancel: pre.clone(),
            ..ToolCallContext::default()
        };
        let mut args = Map::new();
        args.insert("command".into(), json!("echo should-not-run"));
        args.insert("target".into(), json!(target));
        let res = tool.invoke(&args, &ctx).await;
        assert!(res.is_error, "pre-cancelled track {target} must error");
    }
    assert_eq!(spawn_calls.load(Ordering::SeqCst), 0, "no executor calls on pre-cancelled");
    assert!(pm.snapshot_jobs().is_empty(), "no process must be spawned on pre-cancelled");

    // 2. 运行中取消 sandbox 与 container 轨
    for (mode, target, env_id) in [
        (SandboxMode::Strict, "sandbox", None),
        (SandboxMode::Off, "container", Some("env-1")),
    ] {
        let cancel = CancellationToken::new();
        let cancel_bg = cancel.clone();
        tokio::spawn(async move {
            tokio::time::sleep(Duration::from_millis(80)).await;
            cancel_bg.cancel();
        });
        let ctx = ToolCallContext {
            session_id: format!("s-{target}"),
            call_id: format!("c-{target}"),
            workspace_root: dir.clone(),
            workenv_id: env_id.map(str::to_string),
            sandbox_mode: mode,
            cancel,
            ..ToolCallContext::default()
        };
        let mut args = Map::new();
        args.insert("command".into(), json!("sleep 30"));
        args.insert("target".into(), json!(target));
        let t0 = Instant::now();
        let res = tool.invoke(&args, &ctx).await;
        assert!(res.is_error, "cancelled {target} track must return error");
        assert!(t0.elapsed() < Duration::from_secs(2));
        assert!(
            last_killed.load(Ordering::SeqCst),
            "cancelled {target} child handle must receive kill()"
        );
    }

    // 3. 运行中取消 privileged (adb) 轨
    let priv_cancel = CancellationToken::new();
    let priv_cancel_bg = priv_cancel.clone();
    tokio::spawn(async move {
        tokio::time::sleep(Duration::from_millis(80)).await;
        priv_cancel_bg.cancel();
    });
    let priv_ctx = ToolCallContext {
        session_id: "s-priv".into(),
        call_id: "c-priv".into(),
        workspace_root: dir.clone(),
        cancel: priv_cancel,
        ..ToolCallContext::default()
    };
    let mut priv_args = Map::new();
    priv_args.insert("command".into(), json!("sleep 30"));
    priv_args.insert("target".into(), json!("adb"));
    let t0 = Instant::now();
    let priv_res = tool.invoke(&priv_args, &priv_ctx).await;
    assert!(priv_res.is_error, "cancelled privileged track must return error");
    assert!(t0.elapsed() < Duration::from_secs(2));

    // 4. 正例边界：未取消的正常 native 命令必须绿灯返回 exit_code=0
    let ok_ctx = ToolCallContext {
        session_id: "s-ok".into(),
        call_id: "c-ok".into(),
        workspace_root: dir.clone(),
        ..ToolCallContext::default()
    };
    let mut ok_args = Map::new();
    ok_args.insert("command".into(), json!("echo MIO_CANCEL_OK"));
    let ok_res = tool.invoke(&ok_args, &ok_ctx).await;
    assert!(!ok_res.is_error, "healthy native command failed: {}", ok_res.text);
    assert!(ok_res.text.contains("exit_code=0"));
    assert!(ok_res.text.contains("MIO_CANCEL_OK"));

    let _ = std::fs::remove_dir_all(&dir);
}

struct SlowMockBrowser {
    delay_ms: u64,
}

#[async_trait]
impl BrowserBackend for SlowMockBrowser {
    fn backend_name(&self) -> &str {
        "slow-mock"
    }
    fn is_available(&self) -> bool {
        true
    }
    async fn open(&self, url: &str) -> Result<mio_tools::BrowserTabInfo, String> {
        Ok(mio_tools::BrowserTabInfo {
            tab_id: "tab-1".into(),
            url: url.into(),
            title: "mock".into(),
            active: true,
        })
    }
    async fn navigate(
        &self,
        _tab_id: Option<&str>,
        url: &str,
    ) -> Result<mio_tools::BrowserTabInfo, String> {
        self.open(url).await
    }
    async fn snapshot(&self, _tab_id: Option<&str>) -> Result<String, String> {
        Ok("snap".into())
    }
    async fn click(&self, _tab_id: Option<&str>, _selector: &str) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn type_text(
        &self,
        _tab_id: Option<&str>,
        _selector: &str,
        _text: &str,
    ) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn scroll(&self, _tab_id: Option<&str>, _delta_y: i32) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn eval_js(&self, _tab_id: Option<&str>, _script: &str) -> Result<String, String> {
        tokio::time::sleep(Duration::from_millis(self.delay_ms)).await;
        Ok("eval-done".into())
    }
    async fn screenshot(&self, _tab_id: Option<&str>) -> Result<Vec<u8>, String> {
        Ok(Vec::new())
    }
    async fn list_tabs(&self) -> Result<Vec<mio_tools::BrowserTabInfo>, String> {
        Ok(Vec::new())
    }
    async fn back(&self, _tab_id: Option<&str>) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn close(&self, _tab_id: Option<&str>) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn wait(&self, ms: u64) -> Result<String, String> {
        tokio::time::sleep(Duration::from_millis(ms)).await;
        Ok("waited".into())
    }
}

#[tokio::test]
async fn browser_eval_and_browser_wait_observe_cancellation_and_preserve_fast_path() {
    let mut slow_reg = ToolRegistry::new();
    register_browser_tools(&mut slow_reg, Arc::new(SlowMockBrowser { delay_ms: 10_000 }));
    let eval_tool = slow_reg.get("browser_eval").unwrap();
    let wait_tool = slow_reg.get("browser_wait").unwrap();

    // 反例：browser_eval 在长超时执行期间被取消必须秒级返回
    let cancel_eval = CancellationToken::new();
    let ce_bg = cancel_eval.clone();
    tokio::spawn(async move {
        tokio::time::sleep(Duration::from_millis(80)).await;
        ce_bg.cancel();
    });
    let ctx_eval = ToolCallContext {
        cancel: cancel_eval,
        ..ToolCallContext::default()
    };
    let mut eval_args = Map::new();
    eval_args.insert("expression".into(), json!("1 + 1"));
    eval_args.insert("timeout_ms".into(), json!(15_000));
    let t0 = Instant::now();
    let res = eval_tool.invoke(&eval_args, &ctx_eval).await;
    assert!(res.is_error, "cancelled browser_eval must error");
    assert!(t0.elapsed() < Duration::from_secs(2));

    // 反例：browser_wait 在长等待期间被取消必须秒级返回
    let cancel_wait = CancellationToken::new();
    let cw_bg = cancel_wait.clone();
    tokio::spawn(async move {
        tokio::time::sleep(Duration::from_millis(80)).await;
        cw_bg.cancel();
    });
    let ctx_wait = ToolCallContext {
        cancel: cancel_wait,
        ..ToolCallContext::default()
    };
    let mut wait_args = Map::new();
    wait_args.insert("condition".into(), json!("ms"));
    wait_args.insert("timeout_ms".into(), json!(15_000));
    let t1 = Instant::now();
    let wres = wait_tool.invoke(&wait_args, &ctx_wait).await;
    assert!(wres.is_error, "cancelled browser_wait must error");
    assert!(t1.elapsed() < Duration::from_secs(2));

    // 正例边界：正常快速 browser_eval 成功返回
    let mut fast_reg = ToolRegistry::new();
    register_browser_tools(&mut fast_reg, Arc::new(SlowMockBrowser { delay_ms: 10 }));
    let fast_eval = fast_reg.get("browser_eval").unwrap();
    let ok = fast_eval
        .invoke(&eval_args, &ToolCallContext::default())
        .await;
    assert!(!ok.is_error);
    assert_eq!(ok.text, "eval-done");
}
