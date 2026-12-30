use mio_db::MioDb;
use mio_model::{ChatMessagePart, ChatSession, SessionType, ToolCallStatus, VideoTaskDto};
use serde_json::json;

struct TempDirGuard(std::path::PathBuf);

impl TempDirGuard {
    fn new(prefix: &str) -> Self {
        let dir = std::env::temp_dir().join(format!("{prefix}_{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        Self(dir)
    }
}

impl Drop for TempDirGuard {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.0);
    }
}

fn make_session(id: &str) -> ChatSession {
    ChatSession {
        id: id.into(),
        title: id.into(),
        assistant_id: String::new(),
        model_id: Some("m1".into()),
        created_at: 100,
        updated_at: 100,
        pinned: false,
        parent_session_id: None,
        origin_message_id: None,
        config: None,
        session_type: SessionType::Main,
        depth: 0,
        dispatched_by_automation: false,
    }
}

#[test]
fn t04_save_assistant_reply_preserves_backfilled_terminal_background_job_and_overflow_blob() {
    let tmp = TempDirGuard::new("mio_db_bg_backfill");
    let db = MioDb::open_with_paths(
        tmp.0.join("mio.db"),
        tmp.0.join("part_blobs"),
        tmp.0.join("keys"),
        None,
    )
    .unwrap();
    let sid = "s-bg-guard";
    db.upsert_session(&make_session(sid)).unwrap();
    db.append_user(
        sid,
        "u1",
        &[ChatMessagePart::Text {
            content: "start bg tasks".into(),
        }],
        "user",
    )
    .unwrap();

    let step1_parts = vec![
        ChatMessagePart::Tool {
            name: "workenv_shell".into(),
            content: "进程已在后台运行".into(),
            arguments: r#"{"command":"long_build"}"#.into(),
            running: true,
            tool_call_id: Some("tc_bg_ok".into()),
            thought_signature: None,
            status: Some(ToolCallStatus::Backgrounded),
            job_id: Some("proc_ok".into()),
        },
        ChatMessagePart::Tool {
            name: "workenv_shell".into(),
            content: "进程2后台运行".into(),
            arguments: r#"{"command":"fail_job"}"#.into(),
            running: true,
            tool_call_id: Some("tc_bg_fail".into()),
            thought_signature: None,
            status: Some(ToolCallStatus::Backgrounded),
            job_id: Some("proc_fail".into()),
        },
        ChatMessagePart::Tool {
            name: "workenv_shell".into(),
            content: "进程3仍在跑".into(),
            arguments: r#"{"command":"still_running"}"#.into(),
            running: true,
            tool_call_id: Some("tc_bg_live".into()),
            thought_signature: None,
            status: Some(ToolCallStatus::Backgrounded),
            job_id: Some("proc_live".into()),
        },
    ];
    db.save_assistant_reply(
        sid,
        "rep_1",
        &step1_parts,
        Some("m1"),
        1000,
        None,
        None,
        r#"{"stats":{"requestCount":1,"interrupted":false}}"#,
    )
    .unwrap();

    // 模拟后台作业在下一步步级落盘前已完成并原地回填（包含 >131K 溢出大文本哨兵场景）
    let huge_summary = format!("BUILD_DONE_{}", "X".repeat(140_000));
    assert_eq!(
        db.update_tool_part_by_job_id(
            sid,
            "proc_ok",
            ToolCallStatus::Succeeded,
            Some(&huge_summary),
        )
        .unwrap()
        .as_deref(),
        Some("rep_1")
    );
    assert_eq!(
        db.update_tool_part_by_job_id(
            sid,
            "proc_fail",
            ToolCallStatus::Failed,
            Some("exit code 1"),
        )
        .unwrap()
        .as_deref(),
        Some("rep_1")
    );

    // 第 2 步步级写库传入的内存快照仍持有旧的 Backgrounded(running=true) 状态
    let mut step2_stale_parts = step1_parts.clone();
    step2_stale_parts.push(ChatMessagePart::Text {
        content: "继续执行第 2 步总结".into(),
    });
    let (saved_ret, _) = db
        .save_assistant_reply(
            sid,
            "rep_1",
            &step2_stale_parts,
            Some("m1"),
            1000,
            Some(2000),
            None,
            r#"{"stats":{"requestCount":2,"interrupted":false}}"#,
        )
        .unwrap();

    for msg in [
        saved_ret,
        db.get_timeline(sid)
            .unwrap()
            .messages
            .into_iter()
            .find(|m| m.id == "rep_1")
            .unwrap(),
    ] {
        match &msg.parts[0] {
            ChatMessagePart::Tool {
                status,
                running,
                content,
                ..
            } => {
                assert_eq!(*status, Some(ToolCallStatus::Succeeded));
                assert!(!*running);
                assert!(
                    !content.starts_with("mio-blob://"),
                    "returned/loaded content must decode blob sentinel"
                );
                assert!(content.contains("进程已在后台运行"));
                assert!(content.contains("BUILD_DONE_"));
                assert!(content.len() > 140_000);
            }
            other => panic!("expected tool 0, got {other:?}"),
        }
        match &msg.parts[1] {
            ChatMessagePart::Tool {
                status,
                running,
                content,
                ..
            } => {
                assert_eq!(*status, Some(ToolCallStatus::Failed));
                assert!(!*running);
                assert!(content.contains("exit code 1"));
            }
            other => panic!("expected tool 1, got {other:?}"),
        }
        // 仍在运行的后台作业不得被误改动
        match &msg.parts[2] {
            ChatMessagePart::Tool {
                status, running, ..
            } => {
                assert_eq!(*status, Some(ToolCallStatus::Backgrounded));
                assert!(*running);
            }
            other => panic!("expected tool 2, got {other:?}"),
        }
    }
}

#[test]
fn t03_reconcile_unfinished_assistant_messages_closes_all_part_kinds_preserves_resumable_video_and_blobs() {
    let tmp = TempDirGuard::new("mio_db_crash_reconcile");
    let db = MioDb::open_with_paths(
        tmp.0.join("mio.db"),
        tmp.0.join("part_blobs"),
        tmp.0.join("keys"),
        None,
    )
    .unwrap();
    let sid = "s-crash";
    db.upsert_session(&make_session(sid)).unwrap();

    // 注册一条可恢复 RUNNING 视频任务与一条已完结 SUCCEEDED 视频任务
    db.upsert_video_task(
        &VideoTaskDto {
            id: "vid_resumable".into(),
            profile_name: "Veo".into(),
            prompt: "ocean".into(),
            phase: "RUNNING".into(),
            detail: "polling".into(),
            updated: 1000,
            owner: sid.into(),
            duration_ms: 0,
            width: 0,
            height: 0,
        },
        "prof-1",
    )
    .unwrap();
    db.upsert_video_task(
        &VideoTaskDto {
            id: "vid_finished".into(),
            profile_name: "Veo".into(),
            prompt: "done".into(),
            phase: "SUCCEEDED".into(),
            detail: "ok".into(),
            updated: 1000,
            owner: sid.into(),
            duration_ms: 0,
            width: 0,
            height: 0,
        },
        "prof-1",
    )
    .unwrap();

    // 对照组：已正常完结的助手消息（finished_at = Some(900)），冷启动对账严禁触碰
    db.save_assistant_reply(
        sid,
        "rep_done_ctrl",
        &[ChatMessagePart::Text {
            content: "already finished".into(),
        }],
        Some("m1"),
        800,
        Some(900),
        None,
        r#"{"stats":{"requestCount":1,"modelTimeMs":50,"toolTimeMs":0,"ttftSumMs":10,"ttftCount":1,"interrupted":false}}"#,
    )
    .unwrap();

    // 待自愈组：模拟 SIGKILL 遗留的 finished_at IS NULL 助手行（含 >131K 溢出 Thinking 与全状态分支）
    let huge_thinking = format!("DEEP_THOUGHT_{}", "T".repeat(138_000));
    let crash_parts = vec![
        ChatMessagePart::Thinking {
            content: huge_thinking.clone(),
            created_at: 1100,
            finished_at: None,
            signature: None,
        },
        ChatMessagePart::Hook {
            hook_id: "hk_1".into(),
            stage: "ToolBefore".into(),
            title: "guard".into(),
            detail: String::new(),
            status: "running".into(),
            duration_ms: None,
            running: true,
        },
        ChatMessagePart::Tool {
            name: "workenv_write_file".into(),
            content: String::new(),
            arguments: r#"{"path":"half"#.into(),
            running: true,
            tool_call_id: Some("tc_stream".into()),
            thought_signature: None,
            status: Some(ToolCallStatus::StreamingArgs),
            job_id: None,
        },
        ChatMessagePart::Tool {
            name: "workenv_delete_file".into(),
            content: String::new(),
            arguments: r#"{"path":"a.txt"}"#.into(),
            running: true,
            tool_call_id: Some("tc_approve".into()),
            thought_signature: None,
            status: Some(ToolCallStatus::AwaitingApproval),
            job_id: None,
        },
        ChatMessagePart::Tool {
            name: "workenv_shell".into(),
            content: String::new(),
            arguments: r#"{"command":"cargo build"}"#.into(),
            running: true,
            tool_call_id: Some("tc_run".into()),
            thought_signature: None,
            status: Some(ToolCallStatus::Running),
            job_id: None,
        },
        ChatMessagePart::Tool {
            name: "video_generate".into(),
            content: "视频任务已转后台".into(),
            arguments: "{}".into(),
            running: true,
            tool_call_id: Some("tc_vid_alive".into()),
            thought_signature: None,
            status: Some(ToolCallStatus::Backgrounded),
            job_id: Some("vid_resumable".into()),
        },
        ChatMessagePart::Tool {
            name: "workenv_shell".into(),
            content: "后台编译中".into(),
            arguments: "{}".into(),
            running: true,
            tool_call_id: Some("tc_bg_dead".into()),
            thought_signature: None,
            status: Some(ToolCallStatus::Backgrounded),
            job_id: Some("proc_dead_99".into()),
        },
        ChatMessagePart::Tool {
            name: "workenv_read_file".into(),
            content: "ok content".into(),
            arguments: "{}".into(),
            running: false,
            tool_call_id: Some("tc_done".into()),
            thought_signature: None,
            status: Some(ToolCallStatus::Succeeded),
            job_id: None,
        },
        ChatMessagePart::NativeState {
            protocol: "openai_responses".into(),
            origin_provider_id: "2:p1@https://api.openai.com/v1".into(),
            origin_model_id: "gpt-5".into(),
            payload: json!({
                "kind": "server_state_anchor",
                "remoteId": "resp_unfinished_1",
                "createdAtMs": 1200,
                "ancestorHash": "abc"
            }),
            block_order: None,
        },
        ChatMessagePart::NativeState {
            protocol: "claude".into(),
            origin_provider_id: "2:p2@https://api.anthropic.com/v1".into(),
            origin_model_id: "claude-sonnet-4-6".into(),
            payload: json!({
                "type": "thinking",
                "thinking": "step 1",
                "signature": "sig_step_1"
            }),
            block_order: Some(vec!["NATIVE".into()]),
        },
    ];
    db.save_assistant_reply(
        sid,
        "rep_crashed",
        &crash_parts,
        Some("m1"),
        1100,
        None,
        None,
        "",
    )
    .unwrap();

    let reconciled = db.reconcile_unfinished_assistant_messages(5555).unwrap();
    assert_eq!(reconciled, 1);
    // 幂等性校验：再次调用应返回 0
    assert_eq!(db.reconcile_unfinished_assistant_messages(6666).unwrap(), 0);

    let tl = db.get_timeline(sid).unwrap();
    let ctrl = tl.messages.iter().find(|m| m.id == "rep_done_ctrl").unwrap();
    assert_eq!(ctrl.finished_at, Some(900));
    assert_eq!(ctrl.stats.as_ref().unwrap()["interrupted"], json!(false));

    let fixed = tl.messages.iter().find(|m| m.id == "rep_crashed").unwrap();
    assert_eq!(fixed.finished_at, Some(5555));
    let st = fixed.stats.as_ref().expect("patched stats");
    assert_eq!(st["interrupted"], json!(true));
    assert_eq!(st["requestCount"], json!(1));

    // server_state_anchor 已剥离，共剩 9 个分片
    assert_eq!(fixed.parts.len(), 9);
    match &fixed.parts[0] {
        ChatMessagePart::Thinking {
            content,
            finished_at,
            ..
        } => {
            assert_eq!(*finished_at, Some(5555));
            assert_eq!(content.len(), huge_thinking.len());
            assert!(content.starts_with("DEEP_THOUGHT_"));
        }
        other => panic!("expected Thinking, got {other:?}"),
    }
    match &fixed.parts[1] {
        ChatMessagePart::Hook {
            running, status, ..
        } => {
            assert!(!*running);
            assert_eq!(status, "interrupted");
        }
        other => panic!("expected Hook, got {other:?}"),
    }
    match &fixed.parts[2] {
        ChatMessagePart::Tool {
            status,
            running,
            content,
            ..
        } => {
            assert_eq!(*status, Some(ToolCallStatus::Interrupted));
            assert!(!*running);
            assert!(
                content.is_empty(),
                "StreamingArgs interrupted must keep empty content for dedicated UI hint, got {content:?}"
            );
        }
        other => panic!("expected StreamingArgs->Interrupted tool, got {other:?}"),
    }
    for idx in [3usize, 4usize] {
        match &fixed.parts[idx] {
            ChatMessagePart::Tool {
                status,
                running,
                content,
                ..
            } => {
                assert_eq!(*status, Some(ToolCallStatus::Cancelled));
                assert!(!*running);
                assert_eq!(
                    content,
                    "应用进程在后台被系统终止，该工具执行已中断（未确认完成）。"
                );
            }
            other => panic!("expected Cancelled tool at {idx}, got {other:?}"),
        }
    }
    match &fixed.parts[5] {
        ChatMessagePart::Tool {
            status, running, ..
        } => {
            assert_eq!(*status, Some(ToolCallStatus::Backgrounded));
            assert!(*running, "resumable video_task must remain Backgrounded");
        }
        other => panic!("expected Backgrounded video tool, got {other:?}"),
    }
    match &fixed.parts[6] {
        ChatMessagePart::Tool {
            status,
            running,
            content,
            ..
        } => {
            assert_eq!(*status, Some(ToolCallStatus::Interrupted));
            assert!(!*running);
            assert!(content.contains("后台编译中"));
            assert!(content.contains("应用进程在后台被系统终止，后台进程已中断。"));
        }
        other => panic!("expected dead bg shell tool->Interrupted, got {other:?}"),
    }
    match &fixed.parts[7] {
        ChatMessagePart::Tool {
            status,
            running,
            content,
            ..
        } => {
            assert_eq!(*status, Some(ToolCallStatus::Succeeded));
            assert!(!*running);
            assert_eq!(content, "ok content");
        }
        other => panic!("expected Succeeded tool, got {other:?}"),
    }
    match &fixed.parts[8] {
        ChatMessagePart::NativeState { payload, .. } => {
            assert_eq!(payload["signature"], json!("sig_step_1"));
        }
        other => panic!("expected preserved NativeState, got {other:?}"),
    }
}

#[test]
fn finished_message_orphan_backgrounded_tools_reconcile_while_resumable_comfy_jobs_stay_backgrounded() {
    use std::collections::HashSet;

    let tmp = TempDirGuard::new("mio_db_orphan_bg");
    let db = MioDb::open_with_paths(
        tmp.0.join("mio.db"),
        tmp.0.join("part_blobs"),
        tmp.0.join("keys"),
        None,
    )
    .unwrap();
    let sid = "s-finished-orphan";
    db.upsert_session(&make_session(sid)).unwrap();

    let huge_prefix = format!("SHELL_OUT_{}", "L".repeat(136_000));
    let parts = vec![
        ChatMessagePart::Text {
            content: "任务已转入后台执行".into(),
        },
        ChatMessagePart::Tool {
            name: "workenv_shell".into(),
            content: huge_prefix.clone(),
            arguments: r#"{"command":"sleep 999","run_in_background":true}"#.into(),
            running: true,
            tool_call_id: Some("tc_orphan_shell".into()),
            thought_signature: None,
            status: Some(ToolCallStatus::Backgrounded),
            job_id: Some("proc_orphan_dead".into()),
        },
        ChatMessagePart::Tool {
            name: "comfy_submit".into(),
            content: "ComfyUI 生成中".into(),
            arguments: "{}".into(),
            running: true,
            tool_call_id: Some("tc_comfy_live".into()),
            thought_signature: None,
            status: Some(ToolCallStatus::Backgrounded),
            job_id: Some("comfy_resumable_42".into()),
        },
        ChatMessagePart::Tool {
            name: "workenv_read_file".into(),
            content: "done".into(),
            arguments: "{}".into(),
            running: false,
            tool_call_id: Some("tc_ok".into()),
            thought_signature: None,
            status: Some(ToolCallStatus::Succeeded),
            job_id: None,
        },
    ];
    db.save_assistant_reply(
        sid,
        "rep_finished_with_bg",
        &parts,
        Some("m1"),
        1000,
        Some(1500),
        None,
        r#"{"stats":{"requestCount":1,"modelTimeMs":80,"toolTimeMs":10,"ttftSumMs":20,"ttftCount":1,"interrupted":false}}"#,
    )
    .unwrap();

    let extra_resumable = HashSet::from(["comfy_resumable_42".to_string()]);
    let count = db
        .reconcile_unfinished_assistant_messages_with_resumable(9000, &extra_resumable)
        .unwrap();
    assert_eq!(count, 1, "exactly 1 orphan BACKGROUNDED tool part must be reconciled");
    assert_eq!(
        db.reconcile_unfinished_assistant_messages_with_resumable(9500, &extra_resumable)
            .unwrap(),
        0,
        "second reconcile must be idempotent"
    );

    let msg = db
        .get_timeline(sid)
        .unwrap()
        .messages
        .into_iter()
        .find(|m| m.id == "rep_finished_with_bg")
        .unwrap();
    // 原已完结消息的 finished_at 与 stats.interrupted 绝不可被篡改
    assert_eq!(msg.finished_at, Some(1500));
    assert_eq!(msg.stats.as_ref().unwrap()["interrupted"], json!(false));

    match &msg.parts[1] {
        ChatMessagePart::Tool {
            status,
            running,
            content,
            ..
        } => {
            assert_eq!(*status, Some(ToolCallStatus::Interrupted));
            assert!(!*running);
            assert!(!content.starts_with("mio-blob://"));
            assert!(content.starts_with("SHELL_OUT_"));
            assert!(content.contains("应用进程在后台被系统终止，后台进程已中断。"));
        }
        other => panic!("expected reconciled orphan shell tool, got {other:?}"),
    }
    match &msg.parts[2] {
        ChatMessagePart::Tool {
            status, running, ..
        } => {
            assert_eq!(*status, Some(ToolCallStatus::Backgrounded));
            assert!(*running, "resumable comfy job must stay BACKGROUNDED");
        }
        other => panic!("expected preserved comfy tool, got {other:?}"),
    }
}
