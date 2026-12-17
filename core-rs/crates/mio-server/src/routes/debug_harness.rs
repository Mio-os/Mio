//! 内循环模型身份直调工具路由（严格门控于 `MIO_ENABLE_TOOL_HARNESS=1` + Bearer 鉴权）。
//! 未显式开启该环境变量时一律返回 `404 Not Found`，对生产/Release 构建零暴露面。

use crate::{bad_request, not_found, AppState};
use axum::extract::{Query, State};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use mio_kernel::DebugToolExecRequest;
use serde::Deserialize;
use serde_json::json;
use std::sync::Arc;

pub const ENV_ENABLE_TOOL_HARNESS: &str = "MIO_ENABLE_TOOL_HARNESS";

pub fn is_tool_harness_enabled() -> bool {
    std::env::var(ENV_ENABLE_TOOL_HARNESS)
        .map(|v| v.trim() == "1")
        .unwrap_or(false)
}

#[derive(Debug, Deserialize)]
struct ListToolsQuery {
    #[serde(default)]
    group: Option<String>,
}

pub fn debug_harness_routes() -> Router<Arc<AppState>> {
    Router::new()
        .route("/debug/tools", get(list_debug_tools))
        .route("/debug/tools/exec", post(exec_debug_tools))
}

async fn list_debug_tools(
    State(state): State<Arc<AppState>>,
    Query(q): Query<ListToolsQuery>,
) -> Response {
    if !is_tool_harness_enabled() {
        return not_found("tool harness disabled");
    }
    let tools = state.kernel.debug_list_tools(q.group.as_deref());
    Json(json!({
        "ok": true,
        "count": tools.len(),
        "tools": tools,
    }))
    .into_response()
}

async fn exec_debug_tools(
    State(state): State<Arc<AppState>>,
    Json(body): Json<DebugToolExecRequest>,
) -> Response {
    if !is_tool_harness_enabled() {
        return not_found("tool harness disabled");
    }
    match state.kernel.debug_exec_tools(body).await {
        Ok(resp) => Json(resp).into_response(),
        Err(msg) => bad_request(msg),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::auth::ServerAuth;
    use crate::build_router;
    use crate::event_bus::ServerEventBus;
    use axum::body::Body;
    use axum::http::{Request, StatusCode};
    use http_body_util::BodyExt;
    use mio_db::MioDb;
    use mio_kernel::AgentKernel;
    use tokio::sync::Mutex as AsyncMutex;
    use tower::ServiceExt;

    static ENV_LOCK: AsyncMutex<()> = AsyncMutex::const_new(());

    struct EnvResetGuard;
    impl Drop for EnvResetGuard {
        fn drop(&mut self) {
            std::env::remove_var(ENV_ENABLE_TOOL_HARNESS);
        }
    }

    struct TempDirGuard(std::path::PathBuf);
    impl TempDirGuard {
        fn new() -> Self {
            let p = std::env::temp_dir()
                .join(format!("mio-harness-test-{}", uuid::Uuid::new_v4()));
            std::fs::create_dir_all(&p).expect("create test temp dir");
            Self(p)
        }
        fn path(&self) -> &std::path::Path {
            &self.0
        }
    }
    impl Drop for TempDirGuard {
        fn drop(&mut self) {
            let _ = std::fs::remove_dir_all(&self.0);
        }
    }

    fn make_app() -> (Router, String, TempDirGuard) {
        let dir = TempDirGuard::new();
        let db = MioDb::open(dir.path().join("mio.db")).expect("open db");
        let kernel = AgentKernel::with_data_dir(db, dir.path().to_path_buf());
        let token = "test-harness-token".to_string();
        let state = Arc::new(AppState {
            node_id: "node-test".to_string(),
            node_name: "TestNode".to_string(),
            auth: ServerAuth::new(token.clone()),
            kernel,
            event_bus: ServerEventBus::new(),
        });
        (build_router(state), token, dir)
    }

    async fn read_json(resp: axum::response::Response) -> serde_json::Value {
        let bytes = resp.into_body().collect().await.expect("body").to_bytes();
        serde_json::from_slice(&bytes).unwrap_or_else(|_| json!({ "raw": String::from_utf8_lossy(&bytes) }))
    }

    #[tokio::test]
    async fn harness_positive_and_negative_contracts() {
        let _guard = ENV_LOCK.lock().await;
        let _env_reset = EnvResetGuard;
        let (app, token, dir) = make_app();
        let auth = format!("Bearer {token}");

        // 1. Negative: disabled by default -> 404 Not Found
        std::env::remove_var(ENV_ENABLE_TOOL_HARNESS);
        let r_off = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/api/v1/debug/tools")
                    .header("authorization", &auth)
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(r_off.status(), StatusCode::NOT_FOUND);

        // Enable for positive & dirty-input negative checks (RAII-restored at end)
        std::env::set_var(ENV_ENABLE_TOOL_HARNESS, "1");

        // 2. Positive: list tools returns real ToolRegistry schemas
        let r_list = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/api/v1/debug/tools")
                    .header("authorization", &auth)
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(r_list.status(), StatusCode::OK);
        let list_json = read_json(r_list).await;
        assert!(list_json["count"].as_u64().unwrap_or(0) >= 10);

        // 3. Negative dirty-input: empty calls -> 400
        let r_empty = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri("/api/v1/debug/tools/exec")
                    .header("authorization", &auth)
                    .header("content-type", "application/json")
                    .body(Body::from(json!({"calls": []}).to_string()))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(r_empty.status(), StatusCode::BAD_REQUEST);

        // 4. Negative dirty-input: timeoutSecs = 0 must reject (never clamp to 1)
        let r_zero = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri("/api/v1/debug/tools/exec")
                    .header("authorization", &auth)
                    .header("content-type", "application/json")
                    .body(Body::from(
                        json!({"timeoutSecs": 0, "calls": [{"name": "todo_read", "arguments": {}}]}).to_string(),
                    ))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(r_zero.status(), StatusCode::BAD_REQUEST);

        // 5. Negative dirty-input: hallucinated unknown top-level field -> 422/400
        let r_unk = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri("/api/v1/debug/tools/exec")
                    .header("authorization", &auth)
                    .header("content-type", "application/json")
                    .body(Body::from(
                        json!({"bogusField": true, "calls": [{"name": "todo_read", "arguments": {}}]}).to_string(),
                    ))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert!(r_unk.status().is_client_error());

        // 6. Positive + Negative tool-level: real workenv_write_file + workenv_read_file + unknown arg rejection
        let ws_path = dir.path().join("ws_test").display().to_string();
        let r_exec = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri("/api/v1/debug/tools/exec")
                    .header("authorization", &auth)
                    .header("content-type", "application/json")
                    .body(Body::from(
                        json!({
                            "sessionId": "s-harness-1",
                            "workspaceRoot": ws_path,
                            "calls": [
                                {"name": "workenv_write_file", "arguments": {"path": "hello.txt", "content": "v3_inner_ok"}},
                                {"name": "workenv_read_file", "arguments": {"path": "hello.txt"}},
                                {"name": "workenv_read_file", "arguments": {"path": "hello.txt", "hallucinated_param": 123}},
                                {"name": "nonexistent_tool_xyz", "arguments": {}}
                            ]
                        })
                        .to_string(),
                    ))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(r_exec.status(), StatusCode::OK);
        let exec_json = read_json(r_exec).await;
        let res = exec_json["results"].as_array().expect("results array");
        assert_eq!(res.len(), 4);
        assert_eq!(res[0]["isError"], false, "write failed: {}", res[0]);
        assert_eq!(res[1]["isError"], false, "read failed: {}", res[1]);
        assert!(res[1]["text"].as_str().unwrap_or("").contains("v3_inner_ok"));
        assert_eq!(res[2]["isError"], true, "unknown arg must fail");
        assert!(res[2]["text"].as_str().unwrap_or("").contains("hallucinated_param"));
        assert_eq!(res[3]["isError"], true, "unknown tool must fail");

        std::env::remove_var(ENV_ENABLE_TOOL_HARNESS);
    }
}
