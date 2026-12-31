//! T3：`job_input` stdin/eof 写入交互子进程 + `job_output` 主动轮询 ComfyUI 返回 `media_refs` + 插件硬阻断 `job_input`/`shell` 契约测试。

use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::AdvancedImageAccessDto;
use mio_tools::ToolCallContext;
use serde_json::{json, Map, Value};
use std::sync::{Arc, Mutex as StdMutex};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use uuid::Uuid;

fn obj(v: Value) -> Map<String, Value> {
    v.as_object().cloned().unwrap()
}

#[tokio::test]
async fn t3_shell_background_job_input_stdin_eof_and_job_output_roundtrip() {
    let dir = std::env::temp_dir().join(format!("mio-t3-job-input-{}", Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
    let kernel = AgentKernel::with_data_dir(db, dir.clone());

    let shell = kernel.tools().get("shell").expect("shell tool must be registered");
    let job_input = kernel.tools().get("job_input").expect("job_input tool must be registered");
    let job_output = kernel.tools().get("job_output").expect("job_output tool must be registered");
    let job_list = kernel.tools().get("job_list").expect("job_list tool must be registered");

    let ctx = ToolCallContext {
        session_id: "s-t3-stdin".into(),
        call_id: "c-t3-1".into(),
        workspace_root: dir.clone(),
        ..ToolCallContext::default()
    };

    #[cfg(target_os = "windows")]
    let interactive_cmd = "$line = [Console]::In.ReadLine(); Write-Output ('STDIN_OK:' + $line)";
    #[cfg(not(target_os = "windows"))]
    let interactive_cmd = "IFS= read -r line; echo \"STDIN_OK:$line\"";

    let spawn_res = shell
        .invoke(
            &obj(json!({
                "command": interactive_cmd,
                "run_in_background": true
            })),
            &ctx,
        )
        .await;
    assert!(!spawn_res.is_error, "shell bg spawn failed: {}", spawn_res.text);
    let job_id = spawn_res
        .background_job_id
        .clone()
        .expect("shell run_in_background must return background_job_id");

    let list_res = job_list.invoke(&Map::new(), &ctx).await;
    assert!(!list_res.is_error && list_res.text.contains(&job_id));

    let in_res = job_input
        .invoke(
            &obj(json!({
                "job_id": job_id,
                "input": "hello_from_job_input",
                "eof": true
            })),
            &ctx,
        )
        .await;
    assert!(!in_res.is_error, "job_input failed: {}", in_res.text);

    let out_res = job_output
        .invoke(
            &obj(json!({
                "job_id": job_id,
                "wait_seconds": 15
            })),
            &ctx,
        )
        .await;
    assert!(!out_res.is_error, "job_output failed: {}", out_res.text);
    assert!(
        out_res.text.contains("STDIN_OK:hello_from_job_input"),
        "expected echoed stdin in job_output, got: {}",
        out_res.text
    );

    // 反例：向已退出进程继续写 stdin 必须返回清晰错误而非 panic
    let after_exit = job_input
        .invoke(
            &obj(json!({
                "job_id": job_id,
                "input": "late"
            })),
            &ctx,
        )
        .await;
    assert!(
        after_exit.is_error,
        "writing stdin to exited job must error cleanly, got: {}",
        after_exit.text
    );

    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn t3_job_output_actively_polls_comfyui_and_returns_structured_media_refs() {
    let dir = std::env::temp_dir().join(format!("mio-t3-comfy-{}", Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
    let kernel = AgentKernel::with_data_dir(db, dir.clone());

    const PNG_1X1: &[u8] = &[
        0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, b'I', b'H', b'D',
        b'R', 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
    ];
    let hit_paths = Arc::new(StdMutex::new(Vec::<String>::new()));
    let hit_clone = Arc::clone(&hit_paths);
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let srv = tokio::spawn(async move {
        while let Ok((mut sock, _)) = listener.accept().await {
            let mut buf = [0u8; 4096];
            let n = sock.read(&mut buf).await.unwrap_or(0);
            let req = String::from_utf8_lossy(&buf[..n]).to_string();
            let first = req.lines().next().unwrap_or("").to_string();
            hit_clone.lock().unwrap().push(first.clone());
            if first.starts_with("POST /prompt") {
                let body = r#"{"prompt_id":"p-t3-1"}"#;
                let resp = format!(
                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                    body.len(),
                    body
                );
                let _ = sock.write_all(resp.as_bytes()).await;
            } else if first.starts_with("GET /history/") {
                let body = r#"{"p-t3-1":{"status":{"completed":true,"status_str":"success"},"outputs":{"1":{"images":[{"filename":"t3.png","subfolder":"","type":"output"}]}}}}"#;
                let resp = format!(
                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                    body.len(),
                    body
                );
                let _ = sock.write_all(resp.as_bytes()).await;
            } else if first.starts_with("GET /view") {
                let mut resp = format!(
                    "HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    PNG_1X1.len()
                )
                .into_bytes();
                resp.extend_from_slice(PNG_1X1);
                let _ = sock.write_all(&resp).await;
            }
        }
    });

    kernel
        .creation_profiles()
        .save_image_profile(AdvancedImageAccessDto {
            profile: json!({
                "id": "prof-t3",
                "name": "Comfy T3",
                "baseUrl": format!("http://{addr}"),
                "workflow": { "1": { "class_type": "SaveImage", "inputs": {} } }
            }),
            api_key: "sk-t3".into(),
        })
        .unwrap();

    // 旧查询工具必须已退役
    assert!(kernel.tools().get("get_image_task").is_none());
    assert!(kernel.tools().get("get_video_task").is_none());

    let adv = kernel
        .tools()
        .get("media_generate_image_advanced")
        .expect("media_generate_image_advanced must be registered");
    let job_output = kernel.tools().get("job_output").expect("job_output registered");
    let ctx = ToolCallContext {
        session_id: "s-t3-comfy".into(),
        call_id: "c-t3-comfy".into(),
        workspace_root: dir.clone(),
        ..ToolCallContext::default()
    };

    let sub = adv.invoke(&obj(json!({"profile_id": "prof-t3"})), &ctx).await;
    assert!(!sub.is_error, "submit failed: {}", sub.text);
    let task_id = sub
        .background_job_id
        .clone()
        .expect("media_generate_image_advanced must return background_job_id");

    let polled = job_output
        .invoke(&obj(json!({"job_id": task_id, "wait_seconds": 5})), &ctx)
        .await;
    assert!(!polled.is_error, "job_output comfy poll failed: {}", polled.text);
    let parsed: Value = serde_json::from_str(&polled.text)
        .expect("job_output comfy result must be structured JSON");
    assert_eq!(parsed["status"], "completed");
    let refs = parsed["mediaRefs"]
        .as_array()
        .expect("structured JSON must contain mediaRefs array");
    assert!(
        !refs.is_empty()
            && refs[0]
                .as_str()
                .is_some_and(|r| r.starts_with("media_") || r.starts_with("mio-image://v1/")),
        "expected media ref in mediaRefs, got: {parsed}"
    );
    assert!(
        hit_paths.lock().unwrap().iter().any(|p| p.starts_with("GET /history/")),
        "job_output must actively poll ComfyUI /history"
    );

    srv.abort();
    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn p2_3_job_output_comfy_poll_cancels_promptly_on_ctx_cancel() {
    use std::time::Duration;
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    use tokio::net::TcpListener;
    use tokio_util::sync::CancellationToken;

    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let srv = tokio::spawn(async move {
        while let Ok((mut sock, _)) = listener.accept().await {
            tokio::spawn(async move {
                let mut buf = [0u8; 4096];
                let n = sock.read(&mut buf).await.unwrap_or(0);
                let req = String::from_utf8_lossy(&buf[..n]);
                let first_line = req.lines().next().unwrap_or("");
                if first_line.starts_with("POST /prompt") {
                    let body = json!({"prompt_id": "p-slow-cancel"}).to_string();
                    let resp = format!(
                        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                        body.len(),
                        body
                    );
                    let _ = sock.write_all(resp.as_bytes()).await;
                } else {
                    // 故意挂起 /history 10 秒，验证 job_output 经 tokio::select! 秒级响应 ctx.cancel
                    tokio::time::sleep(Duration::from_secs(10)).await;
                }
            });
        }
    });

    let dir = std::env::temp_dir().join(format!("mio-t3-comfy-cancel-{}", Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
    let kernel = AgentKernel::with_data_dir(db, dir.clone());
    kernel
        .creation_profiles()
        .save_image_profile(AdvancedImageAccessDto {
            profile: json!({
                "id": "prof-slow",
                "name": "Slow Comfy",
                "baseUrl": format!("http://{addr}"),
                "workflow": { "1": { "class_type": "SaveImage", "inputs": {} } }
            }),
            api_key: String::new(),
        })
        .unwrap();

    let adv = kernel.tools().get("media_generate_image_advanced").unwrap();
    let job_output = kernel.tools().get("job_output").unwrap();
    let submit_ctx = ToolCallContext {
        session_id: "s-t3-cancel".into(),
        call_id: "c-sub".into(),
        workspace_root: dir.clone(),
        ..ToolCallContext::default()
    };
    let sub = adv.invoke(&obj(json!({"profile_id": "prof-slow"})), &submit_ctx).await;
    assert!(!sub.is_error, "submit failed: {}", sub.text);
    let task_id = sub.background_job_id.clone().unwrap();

    let cancel = CancellationToken::new();
    let cancel_trigger = cancel.clone();
    tokio::spawn(async move {
        tokio::time::sleep(Duration::from_millis(80)).await;
        cancel_trigger.cancel();
    });
    let poll_ctx = ToolCallContext {
        session_id: "s-t3-cancel".into(),
        call_id: "c-poll".into(),
        workspace_root: dir.clone(),
        cancel,
        ..ToolCallContext::default()
    };
    let started = std::time::Instant::now();
    let res = job_output
        .invoke(&obj(json!({"job_id": task_id, "wait_seconds": 10})), &poll_ctx)
        .await;
    assert!(res.is_error && res.text.contains("已取消"), "expected cancel error, got: {}", res.text);
    assert!(
        started.elapsed() < Duration::from_secs(2),
        "job_output ComfyUI poll must cancel promptly, took {:?}",
        started.elapsed()
    );

    srv.abort();
    let _ = std::fs::remove_dir_all(&dir);
}
