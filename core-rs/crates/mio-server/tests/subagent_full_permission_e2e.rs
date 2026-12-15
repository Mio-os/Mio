//! 真实父子代理权限继承与写文件零死锁 E2E 回归：
//! 复现并永久封死历史 P0：父会话权限为 `FULL` 派遣 `agent_run(require_result=true)`，
//! 子代理自动继承 `FULL` 并立即执行 `workenv_write_file`，不卡审批、不死锁、真实落盘并返回摘要给父会话。

mod common;

use axum::http::{Method, StatusCode};
use axum::routing::post;
use axum::{Json, Router};
use common::FreshServer;
use mio_model::{ServerEvent, SessionPermission};
use serde_json::json;
use std::sync::Arc;
use std::time::Duration;
use tokio::net::TcpListener;

#[tokio::test]
async fn parent_full_permission_subagent_writes_real_file_without_approval_deadlock() {
    let mock_llm = Router::new().route(
        "/chat/completions",
        post(move |Json(payload): Json<serde_json::Value>| async move {
            let msgs = payload
                .get("messages")
                .and_then(|v| v.as_array())
                .cloned()
                .unwrap_or_default();
            let full_dump = serde_json::to_string(&msgs).unwrap_or_default();
            let has_tool_result = msgs
                .iter()
                .any(|m| m.get("role").and_then(|r| r.as_str()) == Some("tool"));

            // 通过 prompt 文本区分父会话 vs 子代理会话（完全真实走同一套 LLM 网关与工具循环）
            let sse = if full_dump.contains("SUBAGENT_WRITE_TASK_MARKER") {
                if !has_tool_result {
                    concat!(
                        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_child_write\",\"type\":\"function\",\"function\":{\"name\":\"workenv_write_file\",\"arguments\":\"{\\\"path\\\":\\\"_subagent_e2e_ok.txt\\\",\\\"content\\\":\\\"inherited-full-permission-verified\\\"}\"}}]},\"finish_reason\":\"tool_calls\"}]}\n\n",
                        "data: [DONE]\n\n"
                    )
                } else {
                    concat!(
                        "data: {\"choices\":[{\"delta\":{\"content\":\"SUBAGENT_DONE_OK\"},\"finish_reason\":\"stop\"}]}\n\n",
                        "data: [DONE]\n\n"
                    )
                }
            } else if !has_tool_result {
                concat!(
                    "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_parent_sub\",\"type\":\"function\",\"function\":{\"name\":\"agent_run\",\"arguments\":\"{\\\"title\\\":\\\"子代理写文件验证\\\",\\\"task\\\":\\\"SUBAGENT_WRITE_TASK_MARKER\\\",\\\"require_result\\\":true}\"}}]},\"finish_reason\":\"tool_calls\"}]}\n\n",
                    "data: [DONE]\n\n"
                )
            } else {
                concat!(
                    "data: {\"choices\":[{\"delta\":{\"content\":\"PARENT_RECEIVED_SUBAGENT_RESULT\"},\"finish_reason\":\"stop\"}]}\n\n",
                    "data: [DONE]\n\n"
                )
            };

            (
                [(axum::http::header::CONTENT_TYPE, "text/event-stream")],
                sse,
            )
        }),
    );

    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let llm_addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        let _ = axum::serve(listener, mock_llm).await;
    });

    let srv = FreshServer::open("subagent_full_e2e");
    let mut rx = srv.state.event_bus.subscribe(None).2;

    // 1. 注册 Mock 提供商与模型，开启 workenv + agent 本地工具组
    let (st, _) = srv
        .send(
            Method::PUT,
            "/api/v1/providers/p-sub",
            Some(json!({
                "id": "p-sub",
                "name": "MockSub",
                "type": "OpenAI",
                "baseUrl": format!("http://{llm_addr}"),
                "apiKey": "sk-sub"
            })),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = srv
        .send(
            Method::POST,
            "/api/v1/models",
            Some(json!({
                "id": "m-sub",
                "wireId": "gpt-sub",
                "name": "GPT Sub",
                "providerId": "p-sub",
                "type": "CHAT"
            })),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    // 2. 新建父会话，配置工具组并授 FULL 权限
    let (st, created) = srv
        .send(
            Method::POST,
            "/api/v1/sessions/new",
            Some(json!({ "assistantId": "a1", "modelId": "m-sub" })),
        )
        .await;
    assert_eq!(st, StatusCode::CREATED);
    let parent_sid = created["id"].as_str().unwrap().to_string();

    let (st, _) = srv
        .send(
            Method::PUT,
            &format!("/api/v1/sessions/{parent_sid}/config"),
            Some(json!({
                "chatModelId": "m-sub",
                "localTools": ["workenv", "agent"]
            })),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    srv.state
        .kernel
        .db()
        .set_session_permission(&parent_sid, SessionPermission::Full, None)
        .unwrap();

    // 3. 发送父会话消息，等待真实父子代理闭环完成（限时 12s，死锁直接超时失败）
    let (st, sent) = srv
        .send(
            Method::POST,
            "/api/v1/sessions/send",
            Some(json!({
                "sessionId": parent_sid,
                "parts": [{ "type": "text", "content": "请派子代理写验证文件并返回结果" }]
            })),
        )
        .await;
    assert_eq!(st, StatusCode::OK, "send failed: {sent}");

    let parent_finished = tokio::time::timeout(Duration::from_secs(12), async {
        while let Ok(env) = rx.recv().await {
            if let ServerEvent::Terminal {
                session_id, kind, ..
            } = env.event
            {
                if session_id == parent_sid {
                    return kind;
                }
            }
        }
        panic!("event bus closed before parent terminal");
    })
    .await
    .expect("父子代理死锁超时：子代理未继承 FULL 权限或 require_result 挂死");

    assert_eq!(parent_finished, "COMPLETED");

    // 4. 验证子代理真实写入的文件已落盘在默认工作区目录
    let written = srv
        .state
        .kernel
        .workspaces()
        .default_dir()
        .join("_subagent_e2e_ok.txt");
    let content = std::fs::read_to_string(&written).unwrap_or_else(|e| {
        panic!("子代理未真实落盘 {:?}: {e}", written)
    });
    assert_eq!(content, "inherited-full-permission-verified");

    // 5. 验证数据库里子会话确实继承了 FULL 权限且挂在父会话下
    let (st, children) = srv
        .send(
            Method::GET,
            &format!("/api/v1/sessions?parentSessionId={parent_sid}"),
            None,
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let child_arr = children.as_array().unwrap();
    assert_eq!(child_arr.len(), 1, "应存在 1 条直属子代理会话");
    let child_id = child_arr[0]["id"].as_str().unwrap();
    assert_eq!(
        srv.state
            .kernel
            .db()
            .get_session_permission(child_id)
            .unwrap(),
        SessionPermission::Full,
        "子代理会话必须继承父会话 FULL 权限"
    );

    let _ = Arc::strong_count(&srv.state);
}
