//! MCP 运行时探测、资源读取、工具调用、目录刷新与 OAuth 2.1 路由（1:1 对齐 JVM `RuntimeSyncRoutes.kt`）。

use crate::{bad_request, AppState};
use axum::extract::{Path, State};
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, post};
use axum::{Json, Router};
use mio_model::{
    error_codes, invalidate_scopes, ApiError, BoolResponseDto, IdListDto, McpCallAppToolDto,
    McpCallAppToolResponseDto, McpGetPromptRequestDto, McpGetSkillRequestDto,
    McpListSkillsRequestDto, McpOAuthCallbackRequestDto, McpOAuthStartRequestDto,
    McpOAuthStartResponseDto, McpReadDirectoryRequestDto, McpReadResourceDto,
    McpReadSkillFileRequestDto, McpServer, McpServerActionDto, McpTransport,
};
use mio_tools::McpRpcError;
use std::sync::Arc;

/// 将上游 MCP 调用错误映射为准确的客户端 HTTP 状态码：
/// - 上游明确返回 4xx（400/401/403/404/429 等：用户配置的 MCP 服务 URL 路径、凭据或参数被目标服务端拒绝）→
///   返回 `400 BAD_REQUEST`（与同文件 `mcp_oauth_start` 口径统一，既避免误返 `401` 触发 Web 端锁屏，
///   也绝不把目标端 4xx 错判为 `502 Bad Gateway` / `INTERNAL_ERROR` 污染 5xx 服务告警）；
/// - 上游 5xx、网络/超时、无效响应或 SHA-256 完整性篡改（`status` 为 `None` 或 `>= 500`）→
///   返回 `502 BAD_GATEWAY`。
fn mcp_rpc_error_response(err: McpRpcError) -> Response {
    match err.status {
        Some(400..=499) => bad_request(err.message),
        _ => (
            StatusCode::BAD_GATEWAY,
            Json(ApiError::new(error_codes::INTERNAL_ERROR, err.message)),
        )
            .into_response(),
    }
}

fn validate_mcp_server_target(server: &McpServer) -> Result<(), String> {
    match server.transport {
        McpTransport::Http | McpTransport::Sse => {
            mio_kernel::validate_http_url(&server.url, "MCP 服务 URL").map(|_| ())
        }
        McpTransport::Stdio => {
            if server.command.trim().is_empty() {
                Err("请填写 STDIO 启动命令".to_string())
            } else {
                Ok(())
            }
        }
    }
}

pub fn mcp_runtime_routes() -> Router<Arc<AppState>> {
    Router::new()
        .route("/tools/catalog/refresh-mcp", post(refresh_mcp_catalog))
        .route("/mcp-runtime/snapshot", get(mcp_snapshot))
        .route("/mcp-runtime/list-tools", post(mcp_list_tools))
        .route("/mcp-runtime/check", post(mcp_check))
        .route("/mcp-runtime/invalidate/{serverId}", post(mcp_invalidate))
        .route("/mcp-runtime/read-resource", post(mcp_read_resource))
        .route("/mcp-runtime/list-resources", post(mcp_list_resources))
        .route("/mcp-runtime/read-directory", post(mcp_read_directory))
        .route("/mcp-runtime/list-skills", post(mcp_list_skills))
        .route("/mcp-runtime/get-skill", post(mcp_get_skill))
        .route("/mcp-runtime/read-skill-file", post(mcp_read_skill_file))
        .route("/mcp-runtime/list-prompts", post(mcp_list_prompts))
        .route("/mcp-runtime/get-prompt", post(mcp_get_prompt))
        .route("/mcp-runtime/call-app-tool", post(mcp_call_app_tool))
        .route("/mcp-runtime/oauth/state", get(mcp_oauth_state))
        .route("/mcp-runtime/oauth/start", post(mcp_oauth_start))
        .route("/mcp-runtime/oauth/callback", post(mcp_oauth_callback))
        .route("/mcp-runtime/oauth/{serverId}", delete(mcp_oauth_clear))
}

async fn refresh_mcp_catalog(
    State(state): State<Arc<AppState>>,
    Json(body): Json<IdListDto>,
) -> Response {
    let tools = state.kernel.refresh_mcp_catalog(&body.ids).await;
    state
        .event_bus
        .invalidate(invalidate_scopes::MCP_RUNTIME, None);
    state
        .event_bus
        .invalidate(invalidate_scopes::TOOL_CATALOG, None);
    state
        .event_bus
        .invalidate(invalidate_scopes::SKILLS, None);
    Json(tools).into_response()
}

async fn mcp_snapshot(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.mcp_runtime().snapshot()).into_response()
}

async fn mcp_list_tools(
    State(state): State<Arc<AppState>>,
    Json(body): Json<McpServerActionDto>,
) -> Response {
    if let Err(msg) = validate_mcp_server_target(&body.server) {
        return bad_request(msg);
    }
    let sid = body.server.id.clone();
    match state.kernel.mcp_runtime().list_tools(&body.server).await {
        Ok(tools) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MCP_RUNTIME, Some(sid));
            state
                .event_bus
                .invalidate(invalidate_scopes::TOOL_CATALOG, None);
            state
                .event_bus
                .invalidate(invalidate_scopes::SKILLS, None);
            Json(tools).into_response()
        }
        Err(e) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MCP_RUNTIME, Some(sid));
            mcp_rpc_error_response(e)
        }
    }
}

async fn mcp_check(
    State(state): State<Arc<AppState>>,
    Json(body): Json<McpServerActionDto>,
) -> Response {
    if let Err(msg) = validate_mcp_server_target(&body.server) {
        return bad_request(msg);
    }
    let sid = body.server.id.clone();
    let snap = state.kernel.mcp_runtime().check(&body.server).await;
    state
        .event_bus
        .invalidate(invalidate_scopes::MCP_RUNTIME, Some(sid));
    state
        .event_bus
        .invalidate(invalidate_scopes::SKILLS, None);
    Json(snap).into_response()
}

async fn mcp_invalidate(
    State(state): State<Arc<AppState>>,
    Path(server_id): Path<String>,
) -> Response {
    state.kernel.mcp_runtime().invalidate(&server_id);
    state
        .event_bus
        .invalidate(invalidate_scopes::MCP_RUNTIME, Some(server_id));
    state
        .event_bus
        .invalidate(invalidate_scopes::TOOL_CATALOG, None);
    state
        .event_bus
        .invalidate(invalidate_scopes::SKILLS, None);
    Json(BoolResponseDto { ok: true }).into_response()
}

async fn mcp_read_resource(
    State(state): State<Arc<AppState>>,
    Json(body): Json<McpReadResourceDto>,
) -> Response {
    if let Err(msg) = validate_mcp_server_target(&body.server) {
        return bad_request(msg);
    }
    match state
        .kernel
        .mcp_runtime()
        .read_resource(&body.server, &body.uri)
        .await
    {
        Ok(res) => Json(res).into_response(),
        Err(e) => mcp_rpc_error_response(e),
    }
}

async fn mcp_list_resources(
    State(state): State<Arc<AppState>>,
    Json(body): Json<McpServerActionDto>,
) -> Response {
    if let Err(msg) = validate_mcp_server_target(&body.server) {
        return bad_request(msg);
    }
    match state.kernel.mcp_runtime().list_resources(&body.server).await {
        Ok(items) => Json(items).into_response(),
        Err(e) => mcp_rpc_error_response(e),
    }
}

async fn mcp_read_directory(
    State(state): State<Arc<AppState>>,
    Json(body): Json<McpReadDirectoryRequestDto>,
) -> Response {
    if let Err(msg) = validate_mcp_server_target(&body.server) {
        return bad_request(msg);
    }
    match state
        .kernel
        .mcp_runtime()
        .read_directory(&body.server, &body.uri)
        .await
    {
        Ok(items) => Json(items).into_response(),
        Err(e) => mcp_rpc_error_response(e),
    }
}

async fn mcp_list_skills(
    State(state): State<Arc<AppState>>,
    Json(body): Json<McpListSkillsRequestDto>,
) -> Response {
    if let Err(msg) = validate_mcp_server_target(&body.server) {
        return bad_request(msg);
    }
    match state
        .kernel
        .mcp_runtime()
        .list_skills(&body.server, body.cursor.as_deref())
        .await
    {
        Ok(page) => {
            state
                .event_bus
                .invalidate(invalidate_scopes::MCP_RUNTIME, Some(body.server.id));
            state
                .event_bus
                .invalidate(invalidate_scopes::SKILLS, None);
            Json(page).into_response()
        }
        Err(e) => mcp_rpc_error_response(e),
    }
}

async fn mcp_get_skill(
    State(state): State<Arc<AppState>>,
    Json(body): Json<McpGetSkillRequestDto>,
) -> Response {
    if let Err(msg) = validate_mcp_server_target(&body.server) {
        return bad_request(msg);
    }
    match state
        .kernel
        .mcp_runtime()
        .get_skill(&body.server, &body.uri)
        .await
    {
        Ok(item) => Json(item).into_response(),
        Err(e) => mcp_rpc_error_response(e),
    }
}

async fn mcp_read_skill_file(
    State(state): State<Arc<AppState>>,
    Json(body): Json<McpReadSkillFileRequestDto>,
) -> Response {
    if let Err(msg) = validate_mcp_server_target(&body.server) {
        return bad_request(msg);
    }
    match state
        .kernel
        .mcp_runtime()
        .read_skill_file_verified(&body.server, &body.uri, body.expected_sha256.as_deref())
        .await
    {
        Ok(file) => Json(file).into_response(),
        Err(e) => mcp_rpc_error_response(e),
    }
}

async fn mcp_list_prompts(
    State(state): State<Arc<AppState>>,
    Json(body): Json<McpServerActionDto>,
) -> Response {
    if let Err(msg) = validate_mcp_server_target(&body.server) {
        return bad_request(msg);
    }
    match state.kernel.mcp_runtime().list_prompts(&body.server).await {
        Ok(items) => Json(items).into_response(),
        Err(e) => mcp_rpc_error_response(e),
    }
}

async fn mcp_get_prompt(
    State(state): State<Arc<AppState>>,
    Json(body): Json<McpGetPromptRequestDto>,
) -> Response {
    if let Err(msg) = validate_mcp_server_target(&body.server) {
        return bad_request(msg);
    }
    match state
        .kernel
        .mcp_runtime()
        .get_prompt(&body.server, &body.name, &body.arguments)
        .await
    {
        Ok(res) => Json(res).into_response(),
        Err(e) => mcp_rpc_error_response(e),
    }
}

async fn mcp_call_app_tool(
    State(state): State<Arc<AppState>>,
    Json(body): Json<McpCallAppToolDto>,
) -> Response {
    if let Err(msg) = validate_mcp_server_target(&body.server) {
        return bad_request(msg);
    }
    match state
        .kernel
        .mcp_runtime()
        .call_app_tool(&body.server, &body.name, &body.arguments)
        .await
    {
        Ok(result) => Json(McpCallAppToolResponseDto { result }).into_response(),
        Err(e) => mcp_rpc_error_response(e),
    }
}

async fn mcp_oauth_state(State(state): State<Arc<AppState>>) -> Response {
    Json(state.kernel.mcp_runtime().oauth_state()).into_response()
}

async fn mcp_oauth_start(
    State(state): State<Arc<AppState>>,
    Json(body): Json<McpOAuthStartRequestDto>,
) -> Response {
    if let Err(msg) = mio_kernel::validate_http_url(&body.server.url, "MCP 服务 URL") {
        return bad_request(msg);
    }
    match state
        .kernel
        .mcp_runtime()
        .start_oauth(&body.server, body.www_authenticate.as_deref())
        .await
    {
        Ok(authorize_url) => Json(McpOAuthStartResponseDto { authorize_url }).into_response(),
        Err(e) => bad_request(e),
    }
}

async fn mcp_oauth_callback(
    State(state): State<Arc<AppState>>,
    Json(body): Json<McpOAuthCallbackRequestDto>,
) -> Response {
    let resp = state
        .kernel
        .mcp_runtime()
        .handle_oauth_callback(&body.uri)
        .await;
    if resp.handled {
        state
            .event_bus
            .invalidate(invalidate_scopes::MCP_RUNTIME, None);
    }
    Json(resp).into_response()
}

async fn mcp_oauth_clear(
    State(state): State<Arc<AppState>>,
    Path(server_id): Path<String>,
) -> Response {
    state.kernel.mcp_runtime().clear_oauth(&server_id);
    state
        .event_bus
        .invalidate(invalidate_scopes::MCP_RUNTIME, Some(server_id));
    Json(BoolResponseDto { ok: true }).into_response()
}
