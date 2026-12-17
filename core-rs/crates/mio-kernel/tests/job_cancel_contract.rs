//! BUG-0014 `mio-kernel` 后台作业取消全矩阵正反例契约测试：
//! 1. 主复现（finished 后台 Shell 作业）：`workenv_shell(run_in_background=true)` 结束后，`job_list` 显示 `[finished]`、
//!    `job_output` 返回完整输出，`job_cancel` 必须返回 `is_error=false` 与精确文案「作业 <id> 已处于 finished，无需取消。」；
//! 2. 全终态变体与并发双取消竞态：`failed`/`cancelled` 终态、`running` 连调两次 `job_cancel`（含确定性 `AlreadyStopping`）
//!    及 `job_list`/`snapshot_all_background_jobs` 最终落定 `state='cancelled'` + `exit=None`；
//! 3. 反例四件套与跨会话隔离：不存在 ID、跨会话运行中/终态作业、`{}`/`{"job_id": null}`/`{"job_id": "   "}` 与未知幻觉字段；
//! 4. 兄弟媒体作业（视频/ComfyUI）统一可见性、终态幂等、运行中 ComfyUI 拒取消、`stop_video_task` 不篡改终态（内存 + SQLite）
//!    与 `AgentKernel::cancel_any_background_job` 布尔返回值直通契约。

use async_trait::async_trait;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::{ComfyImageJobDto, SandboxMode, VideoTaskDto};
use mio_tools::{
    PlatformAdapters, PrivilegedExecOutcome, ProcessStatus, SandboxChildHandle, SandboxError,
    SandboxExecSpec, SandboxExecutor, SandboxSpawned, ToolCallContext,
};
use serde_json::{json, Map};
use std::fs;
use std::path::PathBuf;
use std::sync::Arc;
use std::time::{Duration, Instant};
use tokio::sync::Notify;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

fn make_ctx(session_id: &str, workspace_root: PathBuf) -> ToolCallContext {
    ToolCallContext {
        session_id: session_id.to_string(),
        call_id: format!("call-{}", Uuid::new_v4()),
        workspace_root,
        workspace_id: Some("default".into()),
        cancel: CancellationToken::new(),
        ..ToolCallContext::default()
    }
}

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

async fn wait_proc_terminal(kernel: &AgentKernel, session_id: &str, proc_id: &str) -> ProcessStatus {
    let start = Instant::now();
    while start.elapsed() < Duration::from_secs(8) {
        if let Some((_, _, st)) = kernel
            .processes()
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
    panic!("process {proc_id} did not settle to terminal within 8s");
}

struct BarrierKillChild {
    kill_entered: Arc<Notify>,
    release_kill: Arc<Notify>,
    done: Arc<Notify>,
}

#[async_trait]
impl SandboxChildHandle for BarrierKillChild {
    async fn wait(&self) -> Result<i32, String> {
        self.done.notified().await;
        Ok(0)
    }

    async fn kill(&self) -> Result<(), String> {
        self.kill_entered.notify_waiters();
        self.release_kill.notified().await;
        self.done.notify_waiters();
        Ok(())
    }
}

struct BarrierExecutor {
    kill_entered: Arc<Notify>,
    release_kill: Arc<Notify>,
}

#[async_trait]
impl SandboxExecutor for BarrierExecutor {
    fn backend_name(&self) -> &str {
        "barrier-mock"
    }

    fn is_ready(&self) -> bool {
        true
    }

    async fn spawn_sandboxed(&self, _spec: &SandboxExecSpec) -> Result<SandboxSpawned, SandboxError> {
        Ok(SandboxSpawned {
            stdin: None,
            stdout: None,
            stderr: None,
            handle: Box::new(BarrierKillChild {
                kill_entered: Arc::clone(&self.kill_entered),
                release_kill: Arc::clone(&self.release_kill),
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

#[tokio::test]
async fn job_cancel_primary_repro_terminal_variants_and_double_cancel_race() {
    let dir = std::env::temp_dir().join(format!("mio-job-cancel-shell-{}", Uuid::new_v4()));
    let ws = dir.join("workspace");
    fs::create_dir_all(&ws).unwrap();

    let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
    let kernel = AgentKernel::with_data_dir(db, dir.clone());
    let reg = kernel.tools();
    let shell_tool = reg.get("workenv_shell").expect("workenv_shell");
    let job_list = reg.get("job_list").expect("job_list");
    let job_output = reg.get("job_output").expect("job_output");
    let job_cancel = reg.get("job_cancel").expect("job_cancel");
    let ctx = make_ctx("sess-main", ws.clone());

    // 1. BUG-0014 主复现：后台短命令自然退出（finished, exit=0）
    let bg_res = shell_tool
        .invoke(
            json!({ "command": "echo bug0014_finished_payload", "run_in_background": true })
                .as_object()
                .unwrap(),
            &ctx,
        )
        .await;
    assert!(!bg_res.is_error, "{}", bg_res.text);
    let fin_id = kernel
        .processes()
        .list_for_session("sess-main")
        .into_iter()
        .next()
        .map(|(id, _, _)| id)
        .expect("spawned bg job");
    assert_eq!(
        wait_proc_terminal(&kernel, "sess-main", &fin_id).await,
        ProcessStatus::Exited(0)
    );

    let list_res = job_list.invoke(&Map::new(), &ctx).await;
    assert!(!list_res.is_error, "{}", list_res.text);
    assert!(
        list_res.text.contains(&format!("{fin_id} [finished] (命令)"))
            && list_res.text.contains("（exit=0）"),
        "unexpected job_list: {}",
        list_res.text
    );

    let out_res = job_output
        .invoke(json!({ "job_id": fin_id }).as_object().unwrap(), &ctx)
        .await;
    assert!(!out_res.is_error, "{}", out_res.text);
    assert!(
        out_res.text.contains("bug0014_finished_payload"),
        "unexpected job_output: {}",
        out_res.text
    );

    let cancel_fin = job_cancel
        .invoke(json!({ "job_id": fin_id }).as_object().unwrap(), &ctx)
        .await;
    assert!(!cancel_fin.is_error, "finished job_cancel must not error: {}", cancel_fin.text);
    assert_eq!(
        cancel_fin.text,
        format!("作业 {fin_id} 已处于 finished，无需取消。")
    );
    assert!(!cancel_fin.text.contains("未找到后台作业"));

    // 2. 非零退出（failed）
    let (fail_id, _, _) = kernel
        .processes()
        .spawn_shell("sess-main", "exit 5", ws.clone(), 30, true)
        .await
        .expect("spawn fail");
    let fail_st = wait_proc_terminal(&kernel, "sess-main", &fail_id).await;
    assert!(matches!(fail_st, ProcessStatus::Exited(c) if c != 0));
    let cancel_fail = job_cancel
        .invoke(json!({ "job_id": fail_id }).as_object().unwrap(), &ctx)
        .await;
    assert!(!cancel_fail.is_error, "{}", cancel_fail.text);
    assert_eq!(
        cancel_fail.text,
        format!("作业 {fail_id} 已处于 failed，无需取消。")
    );

    // 3. 运行中进程连调两次 job_cancel（真实双取消竞态 + 落定 cancelled & exit=None）
    let (run_id, _, _) = kernel
        .processes()
        .spawn_shell("sess-main", &slow_sleep_cmd(25), ws.clone(), 30, true)
        .await
        .expect("spawn slow");
    let first = job_cancel
        .invoke(json!({ "job_id": run_id }).as_object().unwrap(), &ctx)
        .await;
    let second = job_cancel
        .invoke(json!({ "job_id": run_id }).as_object().unwrap(), &ctx)
        .await;
    assert!(!first.is_error, "{}", first.text);
    assert_eq!(first.text, format!("已请求取消后台进程作业 {run_id}。"));
    assert!(!second.is_error, "{}", second.text);
    assert!(
        second.text == format!("作业 {run_id} 正在终止中，无需重复取消。")
            || second.text == format!("作业 {run_id} 已处于 cancelled，无需取消。"),
        "unexpected second cancel text: {}",
        second.text
    );

    assert_eq!(
        wait_proc_terminal(&kernel, "sess-main", &run_id).await,
        ProcessStatus::Killed
    );
    let after_settled = job_cancel
        .invoke(json!({ "job_id": run_id }).as_object().unwrap(), &ctx)
        .await;
    assert!(!after_settled.is_error, "{}", after_settled.text);
    assert_eq!(
        after_settled.text,
        format!("作业 {run_id} 已处于 cancelled，无需取消。")
    );

    let list_after = job_list.invoke(&Map::new(), &ctx).await;
    assert!(
        list_after.text.contains(&format!("{run_id} [cancelled]")),
        "job_list must settle to cancelled: {}",
        list_after.text
    );
    let snap = kernel
        .snapshot_all_background_jobs()
        .into_iter()
        .find(|j| j.id == run_id)
        .expect("snapshot");
    assert_eq!(snap.state, "cancelled");
    assert_eq!(snap.exit, None);

    // 4. 确定性验证 AlreadyStopping 精确文案
    let kill_entered = Arc::new(Notify::new());
    let release_kill = Arc::new(Notify::new());
    let dir2 = std::env::temp_dir().join(format!("mio-job-cancel-gate-{}", Uuid::new_v4()));
    fs::create_dir_all(&dir2).unwrap();
    let db2 = MioDb::open_with_paths(dir2.join("mio.db"), &dir2, &dir2, None).unwrap();
    let adapters = PlatformAdapters {
        sandbox_executor: Some(Arc::new(BarrierExecutor {
            kill_entered: Arc::clone(&kill_entered),
            release_kill: Arc::clone(&release_kill),
        })),
        ..PlatformAdapters::default()
    };
    let kernel2 = AgentKernel::with_adapters(db2, dir2.clone(), adapters);
    let mut ctx2 = make_ctx("sess-gate", dir2.clone());
    ctx2.sandbox_mode = SandboxMode::Strict;
    let spec = SandboxExecSpec {
        sandbox_root: dir2.clone(),
        cwd: dir2.clone(),
        command: "gated".into(),
        workenv_id: None,
        allow_network: false,
        extra_env: Default::default(),
    };
    let (gate_id, _, _) = kernel2
        .processes()
        .spawn_sandboxed_exec("sess-gate", &spec, 30, true)
        .await
        .expect("spawn gated");
    let cancel2 = kernel2.tools().get("job_cancel").expect("job_cancel");
    let entered = kill_entered.notified();
    tokio::pin!(entered);
    entered.as_mut().enable();
    let r1 = cancel2
        .invoke(json!({ "job_id": gate_id }).as_object().unwrap(), &ctx2)
        .await;
    assert!(!r1.is_error);
    assert_eq!(r1.text, format!("已请求取消后台进程作业 {gate_id}。"));
    tokio::time::timeout(Duration::from_secs(2), entered)
        .await
        .expect("kill entered");

    let r2 = cancel2
        .invoke(json!({ "job_id": gate_id }).as_object().unwrap(), &ctx2)
        .await;
    assert!(!r2.is_error);
    assert_eq!(r2.text, format!("作业 {gate_id} 正在终止中，无需重复取消。"));

    release_kill.notify_waiters();
    assert_eq!(
        wait_proc_terminal(&kernel2, "sess-gate", &gate_id).await,
        ProcessStatus::Killed
    );
    let r3 = cancel2
        .invoke(json!({ "job_id": gate_id }).as_object().unwrap(), &ctx2)
        .await;
    assert!(!r3.is_error);
    assert_eq!(r3.text, format!("作业 {gate_id} 已处于 cancelled，无需取消。"));

    let _ = fs::remove_dir_all(&dir);
    let _ = fs::remove_dir_all(&dir2);
}

#[tokio::test]
async fn job_cancel_negative_missing_cross_session_and_dirty_args_contract() {
    let dir = std::env::temp_dir().join(format!("mio-job-cancel-neg-{}", Uuid::new_v4()));
    let ws = dir.join("workspace");
    fs::create_dir_all(&ws).unwrap();
    let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
    let kernel = AgentKernel::with_data_dir(db, dir.clone());
    let job_cancel = kernel.tools().get("job_cancel").expect("job_cancel");

    let ctx_a = make_ctx("sess-a", ws.clone());
    let ctx_b = make_ctx("sess-b", ws.clone());

    // 1. 不存在的作业 ID
    let missing = job_cancel
        .invoke(
            json!({ "job_id": "proc_not_exists" }).as_object().unwrap(),
            &ctx_a,
        )
        .await;
    assert!(missing.is_error);
    assert_eq!(missing.text, "未找到后台作业 proc_not_exists。");

    // 2. 跨会话反例：会话 B 不能取消/窥探会话 A 的运行中或已结束进程
    let (a_run, _, _) = kernel
        .processes()
        .spawn_shell("sess-a", &slow_sleep_cmd(25), ws.clone(), 30, true)
        .await
        .expect("spawn a_run");
    let (a_fin, _, _) = kernel
        .processes()
        .spawn_shell("sess-a", "echo sess_a_done", ws.clone(), 30, true)
        .await
        .expect("spawn a_fin");
    assert_eq!(
        wait_proc_terminal(&kernel, "sess-a", &a_fin).await,
        ProcessStatus::Exited(0)
    );

    for target in [&a_run, &a_fin] {
        let cross = job_cancel
            .invoke(json!({ "job_id": target }).as_object().unwrap(), &ctx_b)
            .await;
        assert!(cross.is_error, "cross-session cancel must fail: {}", cross.text);
        assert_eq!(cross.text, format!("未找到后台作业 {target}。"));
    }
    assert!(
        kernel
            .processes()
            .list_for_session("sess-a")
            .iter()
            .any(|(id, _, st)| id == &a_run && *st == ProcessStatus::Running),
        "session B must not kill session A's running job"
    );
    let _ = kernel.processes().stop_all_for_session("sess-a").await;

    // 3. 脏入参四件套（直调 JobCancelTool::invoke 绕过 tool_exec 亦必须生效）
    for empty_payload in [
        json!({}),
        json!({ "job_id": null }),
        json!({ "job_id": "   " }),
    ] {
        let res = job_cancel
            .invoke(empty_payload.as_object().unwrap(), &ctx_a)
            .await;
        assert!(res.is_error, "payload {empty_payload} must fail");
        assert_eq!(res.text, "缺少参数 job_id。");
        assert!(
            !res.text.to_ascii_lowercase().contains("invalid type: null"),
            "must never leak serde null error: {}",
            res.text
        );
    }

    for (key, payload) in [
        (
            "__mio_unknown_probe__",
            json!({ "job_id": "proc_x", "__mio_unknown_probe__": true }),
        ),
        ("force", json!({ "job_id": "proc_x", "force": true })),
    ] {
        let res = job_cancel.invoke(payload.as_object().unwrap(), &ctx_a).await;
        assert!(res.is_error, "unknown key `{key}` must be rejected");
        assert!(
            res.text.contains(key) && res.text.contains("job_id"),
            "error must name both `{key}` and allowed `job_id`, got: {}",
            res.text
        );
        let gate_err = mio_tools::validate_known_args(job_cancel.as_ref(), payload.as_object().unwrap())
            .expect_err("tool_exec validate_known_args must also reject unknown key");
        assert!(gate_err.contains(key) && gate_err.contains("job_id"));
    }

    let _ = fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn media_job_visibility_terminal_cancel_and_stop_video_task_safety() {
    let dir = std::env::temp_dir().join(format!("mio-job-cancel-media-{}", Uuid::new_v4()));
    let ws = dir.join("workspace");
    let creation_dir = dir.join("creation");
    fs::create_dir_all(&ws).unwrap();
    fs::create_dir_all(&creation_dir).unwrap();

    let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
    let seed_video = |id: &str, owner: &str, phase: &str, updated: i64| VideoTaskDto {
        id: id.to_string(),
        owner: owner.to_string(),
        prompt: format!("video prompt {id}"),
        profile_name: "vp-test".to_string(),
        phase: phase.to_string(),
        detail: format!("detail {id}"),
        updated,
        duration_ms: 0,
        width: 0,
        height: 0,
    };

    let seeded_videos = [
        seed_video("vid-queued", "session:s1", "QUEUED", 1001),
        seed_video("vid-running", "s1", "RUNNING", 1002),
        seed_video("vid-done", "session:s1", "DONE", 1003),
        seed_video("vid-completed", "", "COMPLETED", 1004),
        seed_video("vid-failed", "session:s1", "FAILED", 1005),
        seed_video("vid-cancelled", "session:s1", "CANCELLED", 1006),
        seed_video("vid-paused", "session:s1", "PAUSED", 1007),
        seed_video("vid-other", "session:s2", "RUNNING", 1008),
        seed_video("vid-lib", "library", "RUNNING", 1009),
    ];
    for vt in &seeded_videos {
        db.upsert_video_task(vt, "vp-test").unwrap();
    }

    let seeded_comfy = vec![
        ComfyImageJobDto {
            id: "comfy-run".into(),
            owner: "session:s1".into(),
            state: "生成中".into(),
            detail: "running workflow".into(),
            image: None,
        },
        ComfyImageJobDto {
            id: "comfy-done".into(),
            owner: "s1".into(),
            state: "完成".into(),
            detail: "done workflow".into(),
            image: Some("media://img1".into()),
        },
        ComfyImageJobDto {
            id: "comfy-failed".into(),
            owner: "session:s1".into(),
            state: "失败".into(),
            detail: "oom".into(),
            image: None,
        },
        ComfyImageJobDto {
            id: "comfy-paused".into(),
            owner: String::new(),
            state: "已暂停".into(),
            detail: "paused workflow".into(),
            image: None,
        },
        ComfyImageJobDto {
            id: "comfy-other".into(),
            owner: "session:s2".into(),
            state: "生成中".into(),
            detail: "other session".into(),
            image: None,
        },
    ];
    fs::write(
        creation_dir.join("comfy_jobs.json"),
        serde_json::to_string_pretty(&seeded_comfy).unwrap(),
    )
    .unwrap();

    let kernel = AgentKernel::with_data_dir(db.clone(), dir.clone());
    let reg = kernel.tools();
    let job_list = reg.get("job_list").expect("job_list");
    let job_output = reg.get("job_output").expect("job_output");
    let job_cancel = reg.get("job_cancel").expect("job_cancel");
    let ctx_s1 = make_ctx("s1", ws.clone());

    // 1. job_list 与 snapshot_all_background_jobs 状态映射与可见性一致
    let list_s1 = job_list.invoke(&Map::new(), &ctx_s1).await;
    assert!(!list_s1.is_error, "{}", list_s1.text);
    for expected in [
        "vid-queued [running]",
        "vid-running [running]",
        "vid-done [finished]",
        "vid-completed [finished]",
        "vid-failed [failed]",
        "vid-cancelled [cancelled]",
        "vid-paused [cancelled]",
        "comfy-run [running]",
        "comfy-done [finished]",
        "comfy-failed [failed]",
        "comfy-paused [cancelled]",
    ] {
        assert!(
            list_s1.text.contains(expected),
            "job_list missing `{expected}`, got:\n{}",
            list_s1.text
        );
    }
    for hidden in ["vid-other", "vid-lib", "comfy-other"] {
        assert!(
            !list_s1.text.contains(hidden),
            "job_list leaked foreign/library job `{hidden}`:\n{}",
            list_s1.text
        );
    }

    let snaps = kernel.snapshot_all_background_jobs();
    let snap_state = |id: &str| {
        snaps
            .iter()
            .find(|j| j.id == id)
            .map(|j| j.state.as_str())
            .unwrap_or("")
    };
    assert_eq!(snap_state("vid-done"), "finished");
    assert_eq!(snap_state("vid-paused"), "cancelled");
    assert_eq!(snap_state("comfy-done"), "finished");
    assert_eq!(snap_state("comfy-paused"), "cancelled");
    assert_eq!(snap_state("comfy-failed"), "failed");

    // 2. job_output 共享同一 is_media_owner_visible 规则（空 owner 与裸 session_id 可读，跨会话/library 拒绝）
    for visible_id in ["vid-running", "vid-completed", "comfy-done", "comfy-paused"] {
        let out = job_output
            .invoke(json!({ "job_id": visible_id }).as_object().unwrap(), &ctx_s1)
            .await;
        assert!(!out.is_error, "job_output should find `{visible_id}`: {}", out.text);
    }
    for foreign_id in ["vid-other", "vid-lib", "comfy-other"] {
        let out = job_output
            .invoke(json!({ "job_id": foreign_id }).as_object().unwrap(), &ctx_s1)
            .await;
        assert!(out.is_error, "job_output must hide `{foreign_id}`: {}", out.text);
    }

    // 3. 终态视频作业取消：返回 is_error=false + 精确终态提示，且内存与 SQLite 绝不被覆写为 PAUSED
    for (id, orig_phase, orig_updated, expected_state) in [
        ("vid-done", "DONE", 1003i64, "finished"),
        ("vid-completed", "COMPLETED", 1004, "finished"),
        ("vid-failed", "FAILED", 1005, "failed"),
        ("vid-cancelled", "CANCELLED", 1006, "cancelled"),
        ("vid-paused", "PAUSED", 1007, "cancelled"),
    ] {
        let res = job_cancel
            .invoke(json!({ "job_id": id }).as_object().unwrap(), &ctx_s1)
            .await;
        assert!(!res.is_error, "terminal video `{id}` must not error: {}", res.text);
        assert_eq!(res.text, format!("作业 {id} 已处于 {expected_state}，无需取消。"));

        // stop_video_task 与 cancel_any_background_job 对终态一律返回 false 且零篡改
        assert!(
            !kernel.creation_profiles().stop_video_task(id),
            "stop_video_task must return false for terminal `{id}` ({orig_phase})"
        );
        assert!(
            !kernel.cancel_any_background_job(id),
            "cancel_any_background_job must return false for terminal `{id}`"
        );
        let mem = kernel.creation_profiles().get_video_task(id).unwrap();
        assert_eq!(mem.phase, orig_phase);
        assert_eq!(mem.updated, orig_updated);
        let persisted = db
            .list_video_tasks()
            .unwrap()
            .into_iter()
            .find(|t| t.id == id)
            .unwrap();
        assert_eq!(persisted.phase, orig_phase, "SQLite phase mutated for `{id}`");
        assert_eq!(persisted.updated, orig_updated, "SQLite updated mutated for `{id}`");
    }

    // 4. 运行中/排队中视频作业：job_cancel 调用 stop_video_task 转为 PAUSED（内存 + SQLite），再次取消走终态幂等
    for id in ["vid-queued", "vid-running"] {
        let res = job_cancel
            .invoke(json!({ "job_id": id }).as_object().unwrap(), &ctx_s1)
            .await;
        assert!(!res.is_error, "{}", res.text);
        assert_eq!(res.text, format!("已停止跟踪视频作业 {id}，远端生成不会因此取消。"));

        let mem = kernel.creation_profiles().get_video_task(id).unwrap();
        assert_eq!(mem.phase, "PAUSED");
        let persisted = db
            .list_video_tasks()
            .unwrap()
            .into_iter()
            .find(|t| t.id == id)
            .unwrap();
        assert_eq!(persisted.phase, "PAUSED");

        let again = job_cancel
            .invoke(json!({ "job_id": id }).as_object().unwrap(), &ctx_s1)
            .await;
        assert!(!again.is_error, "{}", again.text);
        assert_eq!(again.text, format!("作业 {id} 已处于 cancelled，无需取消。"));
    }

    // 5. ComfyUI 作业：运行中拒取消（is_error=true），终态返回幂等非错文案
    let comfy_run_res = job_cancel
        .invoke(json!({ "job_id": "comfy-run" }).as_object().unwrap(), &ctx_s1)
        .await;
    assert!(comfy_run_res.is_error);
    assert_eq!(comfy_run_res.text, "作业 comfy-run 当前不支持取消，未发送取消请求。");

    for (id, expected_state) in [
        ("comfy-done", "finished"),
        ("comfy-failed", "failed"),
        ("comfy-paused", "cancelled"),
    ] {
        let res = job_cancel
            .invoke(json!({ "job_id": id }).as_object().unwrap(), &ctx_s1)
            .await;
        assert!(!res.is_error, "terminal comfy `{id}` must not error: {}", res.text);
        assert_eq!(res.text, format!("作业 {id} 已处于 {expected_state}，无需取消。"));
    }

    // 6. 跨会话/创作库媒体作业：返回未找到且不篡改原任务状态
    for foreign_id in ["vid-other", "vid-lib", "comfy-other"] {
        let res = job_cancel
            .invoke(json!({ "job_id": foreign_id }).as_object().unwrap(), &ctx_s1)
            .await;
        assert!(res.is_error);
        assert_eq!(res.text, format!("未找到后台作业 {foreign_id}。"));
    }
    assert_eq!(
        kernel.creation_profiles().get_video_task("vid-other").unwrap().phase,
        "RUNNING"
    );
    assert_eq!(
        kernel.creation_profiles().get_video_task("vid-lib").unwrap().phase,
        "RUNNING"
    );

    // 7. AgentKernel::cancel_any_background_job 直通 stop_video_task 布尔返回值
    assert!(kernel.cancel_any_background_job("vid-other"));
    assert_eq!(
        kernel.creation_profiles().get_video_task("vid-other").unwrap().phase,
        "PAUSED"
    );
    assert!(!kernel.cancel_any_background_job("vid-other"));
    assert!(!kernel.cancel_any_background_job("non-existent-job"));

    let _ = fs::remove_dir_all(&dir);
}
