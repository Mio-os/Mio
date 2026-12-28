//! 全仓内置工具「LLM 脏入参四件套」契约测试：
//! 1. 校验 `AgentKernel` 注册表中全部内置工具的 JSON Schema 结构完整（`type=object`、`required` 均在 `properties` 内）；
//! 2. 省略参数 `{}` / 全部可选字段显式 `null` 轰炸所有内置工具，严禁 Panic、死等或把 `null` 误报为反序列化类型错；
//! 3. 可选正整数参数传 `0`（`offset=0` / `limit=0` / `head_limit=0` / `tail_chars=0`）回归验证绝不被夹断成 `1`；
//! 4. 强类型入参工具对未知幻觉字段 `__mio_unknown_probe__` 必须明确报错并附合法参数清单。

use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_tools::{ToolCallContext, ToolRegistry};
use serde_json::{json, Map, Value};
use std::fs;
use std::time::Duration;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

fn make_ctx(session_id: &str, workspace_root: std::path::PathBuf) -> ToolCallContext {
    ToolCallContext {
        session_id: session_id.to_string(),
        call_id: format!("call-{}", Uuid::new_v4()),
        workspace_root,
        workspace_id: Some("default".into()),
        cancel: CancellationToken::new(),
        ..ToolCallContext::default()
    }
}

fn build_all_null_optional_args(schema: &Value) -> Map<String, Value> {
    let required: Vec<&str> = schema
        .get("required")
        .and_then(Value::as_array)
        .map(|arr| arr.iter().filter_map(Value::as_str).collect())
        .unwrap_or_default();
    let mut map = Map::new();
    if let Some(props) = schema.get("properties").and_then(Value::as_object) {
        for key in props.keys() {
            if !required.contains(&key.as_str()) {
                map.insert(key.clone(), Value::Null);
            }
        }
    }
    map
}

#[tokio::test]
async fn all_registered_tools_have_valid_schema_and_survive_empty_and_null_optional_args() {
    let dir = std::env::temp_dir().join(format!("mio-dirty-args-all-{}", Uuid::new_v4()));
    let ws = dir.join("workspace");
    fs::create_dir_all(&ws).expect("mkdir ws");
    let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).expect("open db");
    let kernel = AgentKernel::with_data_dir(db, dir.clone());
    let registry: &ToolRegistry = kernel.tools();
    let defs = registry.definitions();
    assert!(defs.len() >= 25, "expected >= 25 built-in tools, got {}", defs.len());

    let ctx = make_ctx("sess-dirty-1", ws.clone());
    let mut violations: Vec<String> = Vec::new();

    for def in &defs {
        let name = def.name.as_str();
        if def.input_schema.get("type").and_then(Value::as_str) != Some("object") {
            violations.push(format!("tool `{name}` schema missing type=object"));
            continue;
        }
        let Some(props) = def.input_schema.get("properties").and_then(Value::as_object) else {
            violations.push(format!("tool `{name}` schema missing `properties` object"));
            continue;
        };
        let required: Vec<&str> = def
            .input_schema
            .get("required")
            .and_then(Value::as_array)
            .map(|a| a.iter().filter_map(Value::as_str).collect())
            .unwrap_or_default();
        for req in &required {
            if !props.contains_key(*req) {
                violations.push(format!(
                    "tool `{name}` lists `{req}` in `required` but omits it from `properties`"
                ));
            }
        }

        let tool = registry.get(name).expect("registered tool");

        // 跳过无需必填参数但会触发外网/阻塞交互的工具；有必填参数的工具必须秒级拦截空入参
        let skip_live_invoke = matches!(
            name,
            "ask_user_question" | "present" | "web_search" | "google_search" | "google_news"
                | "google_images" | "google_lens" | "web_grab" | "image_generate"
                | "video_generate" | "video_status" | "hanime_search"
        ) && required.is_empty();
        if skip_live_invoke {
            continue;
        }

        // 1. 空对象 `{}`：有必填参数的必须返回明确错误，且绝不能 Panic 或超时阻塞
        match tokio::time::timeout(Duration::from_secs(3), tool.invoke(&Map::new(), &ctx)).await {
            Err(_) => violations.push(format!("tool `{name}` timed out on empty args {{}}")),
            Ok(empty_res) => {
                if !required.is_empty() && !empty_res.is_error {
                    violations.push(format!(
                        "tool `{name}` declares required={required:?} yet succeeded on empty args: {}",
                        empty_res.text.chars().take(120).collect::<String>()
                    ));
                }
            }
        }

        // 2. 全部可选字段显式传 `null`：严禁因 serde 非 Option 字段报 `invalid type: null`
        let null_opts = build_all_null_optional_args(&def.input_schema);
        match tokio::time::timeout(Duration::from_secs(3), tool.invoke(&null_opts, &ctx)).await {
            Err(_) => violations.push(format!(
                "tool `{name}` timed out on explicit-null optional args"
            )),
            Ok(null_res) => {
                let lower = null_res.text.to_ascii_lowercase();
                if lower.contains("invalid type: null") {
                    violations.push(format!(
                        "tool `{name}` rejected explicit JSON `null` on optional field: {}",
                        null_res.text
                    ));
                }
            }
        }
    }

    let _ = fs::remove_dir_all(&dir);
    assert!(
        violations.is_empty(),
        "LLM dirty-args contract violations across {} tools:\n- {}",
        defs.len(),
        violations.join("\n- ")
    );
}

#[tokio::test]
async fn dirty_zero_limits_and_strict_unknown_field_rejection_hold_on_core_tools() {
    let dir = std::env::temp_dir().join(format!("mio-dirty-args-core-{}", Uuid::new_v4()));
    let ws = dir.join("workspace");
    fs::create_dir_all(&ws).expect("mkdir ws");
    for i in 1..=5 {
        fs::write(
            ws.join(format!("sample_{i}.txt")),
            (1..=10)
                .map(|ln| format!("file{i}_needle_line_{ln}"))
                .collect::<Vec<_>>()
                .join("\n"),
        )
        .expect("write fixture");
    }

    let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).expect("open db");
    let kernel = AgentKernel::with_data_dir(db, dir.clone());
    let reg = kernel.tools();
    let ctx = make_ctx("sess-dirty-2", ws.clone());

    // 1. workenv_read_file: offset=0, limit=0 不得把 10 行文件误截成 1 行
    let read_tool = reg.get("workenv_read_file").expect("workenv_read_file");
    let read_zero = read_tool
        .invoke(
            json!({ "path": "sample_1.txt", "offset": 0, "limit": 0 })
                .as_object()
                .unwrap(),
            &ctx,
        )
        .await;
    assert!(!read_zero.is_error, "read_file error: {}", read_zero.text);
    assert!(
        read_zero.text.contains("file1_needle_line_10"),
        "offset=0,limit=0 must not truncate to 1 line, got: {}",
        read_zero.text
    );

    // 2. workenv_glob: head_limit=0, offset=null, hidden=null 必须返回全部 5 个文件
    let glob_tool = reg.get("workenv_glob").expect("workenv_glob");
    let glob_zero = glob_tool
        .invoke(
            json!({ "pattern": "*.txt", "head_limit": 0, "offset": null, "hidden": null })
                .as_object()
                .unwrap(),
            &ctx,
        )
        .await;
    assert!(!glob_zero.is_error, "glob error: {}", glob_zero.text);
    for i in 1..=5 {
        assert!(
            glob_zero.text.contains(&format!("sample_{i}.txt")),
            "head_limit=0 must not clamp to 1 match, got: {}",
            glob_zero.text
        );
    }

    // 3. workenv_grep: head_limit=0, case_insensitive=null 必须返回全部 5 个文件命中
    let grep_tool = reg.get("workenv_grep").expect("workenv_grep");
    let grep_zero = grep_tool
        .invoke(
            json!({ "pattern": "needle_line_10", "head_limit": 0, "case_insensitive": null })
                .as_object()
                .unwrap(),
            &ctx,
        )
        .await;
    assert!(!grep_zero.is_error, "grep error: {}", grep_zero.text);
    for i in 1..=5 {
        assert!(
            grep_zero.text.contains(&format!("file{i}_needle_line_10")),
            "grep head_limit=0 must not clamp to 1 match, got: {}",
            grep_zero.text
        );
    }

    // 4. read_tool_output: offset=0, limit=0, tail_chars=0 必须从头返回完整默认窗口（绝不夹成 1 字符）
    let big_payload = format!("HEAD_MARKER_0001{}TAIL_MARKER_9999", "z".repeat(33_000));
    let (spill_id, _) = kernel
        .tool_spills()
        .maybe_spill("sess-dirty-2", "shell", &big_payload)
        .expect("spilled");
    let spill_tool = reg.get("read_tool_output").expect("read_tool_output");
    let spill_zero = spill_tool
        .invoke(
            json!({ "spill_id": spill_id, "offset": 0, "limit": 0, "tail_chars": 0 })
                .as_object()
                .unwrap(),
            &ctx,
        )
        .await;
    assert!(!spill_zero.is_error, "spill error: {}", spill_zero.text);
    assert!(
        spill_zero.text.contains("HEAD_MARKER_0001") && spill_zero.text.contains("chars 0..8000"),
        "limit=0,tail_chars=0 must fall back to default 8000 head slice, got: {}",
        spill_zero.text
    );

    // 5. workenv_shell: 全可选 null 放行，未知幻觉字段必报错并列合法参数
    let shell_tool = reg.get("workenv_shell").expect("workenv_shell");
    let shell_null = shell_tool
        .invoke(
            json!({
                "command": "echo mio_dirty_null_ok",
                "description": null,
                "cwd": null,
                "wait_seconds": null,
                "run_in_background": null,
                "target": null
            })
            .as_object()
            .unwrap(),
            &ctx,
        )
        .await;
    assert!(!shell_null.is_error, "shell explicit null failed: {}", shell_null.text);
    assert!(shell_null.text.contains("mio_dirty_null_ok"));

    let shell_unknown = shell_tool
        .invoke(
            json!({ "command": "echo hi", "__mio_unknown_probe__": 1 })
                .as_object()
                .unwrap(),
            &ctx,
        )
        .await;
    assert!(shell_unknown.is_error);
    assert!(
        shell_unknown.text.contains("__mio_unknown_probe__")
            && shell_unknown.text.contains("支持参数"),
        "unexpected error: {}",
        shell_unknown.text
    );

    // 6. agent_run: 全可选 null 不得报 serde null 错，未知字段必报错并列合法参数
    let agent_tool = reg.get("agent_run").expect("agent_run");
    let agent_null = agent_tool
        .invoke(
            json!({
                "task": "",
                "title": null,
                "model_id": null,
                "require_result": null,
                "permission_mode": null,
                "isolation": null,
                "max_steps": null
            })
            .as_object()
            .unwrap(),
            &ctx,
        )
        .await;
    assert!(agent_null.is_error);
    assert!(
        agent_null.text.contains("task 必填"),
        "explicit null must not fail serde before empty-task check: {}",
        agent_null.text
    );

    let agent_unknown = agent_tool
        .invoke(
            json!({ "task": "audit", "__mio_unknown_probe__": true })
                .as_object()
                .unwrap(),
            &ctx,
        )
        .await;
    assert!(agent_unknown.is_error);
    assert!(
        agent_unknown.text.contains("__mio_unknown_probe__")
            && agent_unknown.text.contains("支持参数"),
        "unexpected error: {}",
        agent_unknown.text
    );

    // 7. search_tools: limit=0 不得夹成 1（应按默认 5 条返回多个 workenv 工具）
    let search_tool = reg.get("search_tools").expect("search_tools");
    let search_zero = search_tool
        .invoke(
            json!({ "query": "workenv", "limit": 0 }).as_object().unwrap(),
            &ctx,
        )
        .await;
    assert!(!search_zero.is_error, "search_tools error: {}", search_zero.text);
    assert!(
        search_zero.text.contains("命中 5 件"),
        "search_tools limit=0 must fall back to default 5 hits, got: {}",
        search_zero.text
    );

    // 8. job_cancel: 空对象/显式 null/空白串统一报缺少 job_id（绝不报 serde null 错），未知字段必拦截并列 job_id
    let cancel_tool = reg.get("job_cancel").expect("job_cancel");
    for payload in [json!({}), json!({ "job_id": null }), json!({ "job_id": "   " })] {
        let res = cancel_tool
            .invoke(payload.as_object().unwrap(), &ctx)
            .await;
        assert!(res.is_error, "job_cancel must fail on {payload}");
        assert_eq!(res.text, "缺少参数 job_id。");
    }
    let cancel_unknown = cancel_tool
        .invoke(
            json!({ "job_id": "proc_x", "__mio_unknown_probe__": true })
                .as_object()
                .unwrap(),
            &ctx,
        )
        .await;
    assert!(cancel_unknown.is_error);
    assert!(
        cancel_unknown.text.contains("__mio_unknown_probe__")
            && cancel_unknown.text.contains("job_id"),
        "unexpected job_cancel unknown-field error: {}",
        cancel_unknown.text
    );

    let _ = fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn security_guards_reject_privilege_escalation_and_allow_valid_boundaries() {
    let dir = std::env::temp_dir().join(format!("mio-sec-guards-{}", Uuid::new_v4()));
    let ws = dir.join("workspace");
    fs::create_dir_all(&ws).expect("mkdir ws");
    let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).expect("open db");
    let session_id = format!("sess-guard-{}", Uuid::new_v4());
    db.upsert_session(&mio_model::ChatSession {
        id: session_id.clone(),
        assistant_id: String::new(),
        title: "guard-test".into(),
        created_at: 1_700_000_000_000,
        updated_at: 1_700_000_000_000,
        pinned: false,
        model_id: None,
        parent_session_id: None,
        origin_message_id: None,
        session_type: mio_model::SessionType::Main,
        depth: 0,
        config: None,
        dispatched_by_automation: false,
    })
    .expect("create session");
    let kernel = AgentKernel::with_data_dir(db.clone(), dir.clone());
    let reg = kernel.tools();
    let ctx = make_ctx(&session_id, ws.clone());

    // 1. config_patch: 反例拦截提权键与跨会话篡改；正例放行当前会话安全字段
    let patch_tool = reg.get("config_patch").expect("config_patch");
    for blocked in ["localTools", "workenvId", "sandboxMode", "sandboxNetwork"] {
        let res = patch_tool
            .invoke(
                json!({ "domain": "session_config", "fields": { blocked: "hijack" } })
                    .as_object()
                    .unwrap(),
                &ctx,
            )
            .await;
        assert!(
            res.is_error,
            "config_patch must block `{blocked}`, got ok: {}",
            res.text
        );
    }
    let cross_res = patch_tool
        .invoke(
            json!({
                "domain": "session_config",
                "id": "other-session-id",
                "fields": { "regexEnabled": true }
            })
            .as_object()
            .unwrap(),
            &ctx,
        )
        .await;
    assert!(
        cross_res.is_error && cross_res.text.contains("跨会话"),
        "config_patch must reject cross-session mutation, got: {}",
        cross_res.text
    );
    let safe_res = patch_tool
        .invoke(
            json!({
                "domain": "session_config",
                "fields": { "regexEnabled": false }
            })
            .as_object()
            .unwrap(),
            &ctx,
        )
        .await;
    assert!(
        !safe_res.is_error,
        "config_patch must allow safe key on own session, got: {}",
        safe_res.text
    );

    // 2. code_exec: 反例在未开放任何会话工具时对嵌套工具调用失败关闭；正例放行纯 JS 计算
    let code_tool = reg.get("code_exec").expect("code_exec");
    let unexposed = code_tool
        .invoke(
            json!({
                "code": "return await mio.callTool('workenv_list_dir', { path: '.' });"
            })
            .as_object()
            .unwrap(),
            &ctx,
        )
        .await;
    assert!(
        unexposed.is_error,
        "code_exec must fail closed when session exposes no tools, got: {}",
        unexposed.text
    );
    let pure_js = code_tool
        .invoke(
            json!({ "code": "return { sum: 20 + 22 };" })
                .as_object()
                .unwrap(),
            &ctx,
        )
        .await;
    assert!(
        !pure_js.is_error && pure_js.text.contains("42"),
        "code_exec must allow pure JS computation, got: {}",
        pure_js.text
    );

    // 3. unfold_summary: 反例拒绝非摘要消息（防任意删消息）；正例成功展开真实摘要消息
    let normal_msg = db
        .append_user(
            &session_id,
            "msg-normal-1",
            &[mio_model::ChatMessagePart::Text { content: "hi".into() }],
            "USER",
        )
        .expect("append normal msg");
    let err = db
        .unfold_summary(&normal_msg.id)
        .expect_err("unfold_summary must reject non-summary message");
    assert!(
        matches!(err, mio_db::DbError::Rejected(_)),
        "expected DbError::Rejected, got: {err:?}"
    );
    assert!(
        db.get_message(&normal_msg.id).expect("read").is_some(),
        "rejected unfold_summary must not delete normal message"
    );

    let summary_part = mio_model::ChatMessagePart::Summary {
        content: "summary body".into(),
        folded_from_id: normal_msg.id.clone(),
        folded_to_id: normal_msg.id.clone(),
        created_at: 1_700_000_000_000,
    };
    let summary_msg = db
        .insert_summary_after(
            &session_id,
            "msg-summary-1",
            &summary_part,
            None,
            1_700_000_000_000,
            &normal_msg.id,
        )
        .expect("insert summary");
    db.unfold_summary(&summary_msg.id)
        .expect("unfold real summary");
    assert!(
        db.get_message(&summary_msg.id).expect("read").is_none(),
        "valid summary message must be removed on unfold"
    );

    let _ = fs::remove_dir_all(&dir);
}
