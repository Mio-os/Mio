//! BUG-0011 端到端回归：MCP 与 OAuth 上游 HTTP 错误按业务域隔离文案（严禁混入 LLM 术语或原始 JSON/HTML）、
//! 保留 401 `authRequired` / `authChallenge` 契约、保障 LLM `remote-models` 404 向后兼容，以及 200 完整恢复。

mod common;

use axum::http::{header, HeaderMap, HeaderValue, StatusCode};
use axum::response::IntoResponse;
use axum::routing::{get, post};
use axum::{Json, Router};
use common::FreshServer;
use serde_json::{json, Value};
use std::sync::atomic::{AtomicU8, Ordering};
use std::sync::Arc;
use tokio::net::TcpListener;

const FORBIDDEN_LLM_TERMS: &[&str] = &[
    "模型 ID",
    "API 密钥",
    "提供商设置",
    "该模型",
    "余额不足",
];

fn assert_no_llm_terms_or_raw_markup(msg: &str, context: &str) {
    for term in FORBIDDEN_LLM_TERMS {
        assert!(
            !msg.contains(term),
            "{context}: leaked LLM term {term:?} in {msg:?}"
        );
    }
    assert!(
        !msg.contains('{') && !msg.contains('<'),
        "{context}: leaked raw JSON/HTML in {msg:?}"
    );
}

#[tokio::test]
async fn mcp_runtime_and_oauth_http_errors_isolate_domain_copy_and_recover_on_200() {
    // mcp_mode:
    //   0 = 404 plain text ("Unknown POST path: /mcp")
    //   1 = 401 + WWW-Authenticate + opaque JSON
    //   2 = 403 empty
    //   3 = 429 empty
    //   4 = 400 JSON message
    //   5 = 500 opaque JSON
    //   6 = 502 HTML page
    //   7 = 500 oversized (>64 KiB) truncated JSON
    //   8 = 200 valid JSON-RPC (initialize / tools/list / prompts/list / resources/list / skills/list)
    let mcp_mode = Arc::new(AtomicU8::new(0));
    let oauth_mode = Arc::new(AtomicU8::new(0));
    // oauth_mode: 0 = 404, 1 = 401, 2 = 403, 3 = 429, 4 = 500 opaque JSON, 5 = 502 HTML, 6 = 200 register + 404 token

    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let mock_addr = listener.local_addr().unwrap();
    let base_origin = format!("http://{mock_addr}");

    let mcp_mode_h = mcp_mode.clone();
    let oauth_mode_reg = oauth_mode.clone();
    let oauth_mode_tok = oauth_mode.clone();
    let origin_meta = base_origin.clone();

    let mock_app = Router::new()
        .route(
            "/mcp",
            post(move |Json(req): Json<Value>| {
                let m = mcp_mode_h.load(Ordering::SeqCst);
                async move {
                    match m {
                        0 => (
                            StatusCode::NOT_FOUND,
                            [(header::CONTENT_TYPE, "text/plain")],
                            "Unknown POST path: /mcp".to_string(),
                        )
                            .into_response(),
                        1 => {
                            let mut headers = HeaderMap::new();
                            headers.insert(
                                header::CONTENT_TYPE,
                                HeaderValue::from_static("application/json"),
                            );
                            headers.insert(
                                header::WWW_AUTHENTICATE,
                                HeaderValue::from_static(
                                    r#"Bearer resource_metadata="http://127.0.0.1/prm", scope="tools:read""#,
                                ),
                            );
                            (
                                StatusCode::UNAUTHORIZED,
                                headers,
                                r#"{"error":{"type":"auth_fail"}}"#.to_string(),
                            )
                                .into_response()
                        }
                        2 => (StatusCode::FORBIDDEN, String::new()).into_response(),
                        3 => (StatusCode::TOO_MANY_REQUESTS, String::new()).into_response(),
                        4 => (
                            StatusCode::BAD_REQUEST,
                            [(header::CONTENT_TYPE, "application/json")],
                            r#"{"message":"invalid rpc payload"}"#.to_string(),
                        )
                            .into_response(),
                        5 => (
                            StatusCode::INTERNAL_SERVER_ERROR,
                            [(header::CONTENT_TYPE, "application/json")],
                            r#"{"error":{"type":"mock_fault","code":500}}"#.to_string(),
                        )
                            .into_response(),
                        6 => (
                            StatusCode::BAD_GATEWAY,
                            [(header::CONTENT_TYPE, "text/html")],
                            "<!DOCTYPE html><html><body><h1>502 Bad Gateway</h1></body></html>"
                                .to_string(),
                        )
                            .into_response(),
                        7 => (
                            StatusCode::INTERNAL_SERVER_ERROR,
                            [(header::CONTENT_TYPE, "application/json")],
                            format!(
                                r#"{{"error":{{"type":"oversized","blob":"{}"}}}}"#,
                                "x".repeat(96 * 1024)
                            ),
                        )
                            .into_response(),
                        _ => {
                            let method = req
                                .get("method")
                                .and_then(Value::as_str)
                                .unwrap_or_default();
                            let id = req.get("id").cloned().unwrap_or_else(|| json!(1));
                            if method == "server/discover" {
                                return (StatusCode::NOT_FOUND, "use initialize").into_response();
                            }
                            let result = match method {
                                "initialize" => json!({
                                    "protocolVersion": "2025-11-25",
                                    "serverInfo": { "name": "MockMcp200" },
                                    "capabilities": {
                                        "tools": {},
                                        "prompts": {},
                                        "resources": {},
                                        "extensions": { "io.modelcontextprotocol/skills": {} }
                                    }
                                }),
                                "notifications/initialized" => json!({}),
                                "tools/list" => json!({
                                    "tools": [{
                                        "name": "probe_echo",
                                        "description": "Echo probe tool",
                                        "inputSchema": { "type": "object", "properties": {} }
                                    }]
                                }),
                                "prompts/list" => json!({
                                    "prompts": [{
                                        "name": "release_notes",
                                        "description": "Draft release notes",
                                        "arguments": []
                                    }]
                                }),
                                "resources/list" => json!({
                                    "resources": [{
                                        "uri": "file:///GUIDE.md",
                                        "name": "GUIDE.md",
                                        "mimeType": "text/markdown"
                                    }]
                                }),
                                "skills/list" => json!({
                                    "skills": [{
                                        "uri": "skill://mock/deploy_check",
                                        "name": "deploy_check",
                                        "description": "Verify deploy readiness",
                                        "files": []
                                    }]
                                }),
                                _ => json!({}),
                            };
                            Json(json!({ "jsonrpc": "2.0", "id": id, "result": result }))
                                .into_response()
                        }
                    }
                }
            }),
        )
        .route(
            "/.well-known/oauth-authorization-server",
            get(move || {
                let origin = origin_meta.clone();
                async move {
                    Json(json!({
                        "issuer": origin,
                        "authorization_endpoint": format!("{origin}/oauth/authorize"),
                        "token_endpoint": format!("{origin}/oauth/token"),
                        "registration_endpoint": format!("{origin}/oauth/register")
                    }))
                }
            }),
        )
        .route(
            "/oauth/register",
            post(move || {
                let m = oauth_mode_reg.load(Ordering::SeqCst);
                async move {
                    match m {
                        0 => (
                            StatusCode::NOT_FOUND,
                            [(header::CONTENT_TYPE, "text/plain")],
                            "Unknown POST path: /oauth/register".to_string(),
                        )
                            .into_response(),
                        1 => (
                            StatusCode::UNAUTHORIZED,
                            [(header::CONTENT_TYPE, "application/json")],
                            r#"{"error":"invalid_client","error_description":"Rejected client"}"#
                                .to_string(),
                        )
                            .into_response(),
                        2 => (StatusCode::FORBIDDEN, String::new()).into_response(),
                        3 => (StatusCode::TOO_MANY_REQUESTS, String::new()).into_response(),
                        4 => (
                            StatusCode::INTERNAL_SERVER_ERROR,
                            [(header::CONTENT_TYPE, "application/json")],
                            r#"{"error":{"type":"mock_fault","code":500}}"#.to_string(),
                        )
                            .into_response(),
                        5 => (
                            StatusCode::BAD_GATEWAY,
                            [(header::CONTENT_TYPE, "text/html")],
                            "<!DOCTYPE html><html><body>502 Bad Gateway</body></html>".to_string(),
                        )
                            .into_response(),
                        _ => Json(json!({ "client_id": "cid-mock-1" })).into_response(),
                    }
                }
            }),
        )
        .route(
            "/oauth/token",
            post(move || {
                let m = oauth_mode_tok.load(Ordering::SeqCst);
                async move {
                    if m == 6 {
                        (
                            StatusCode::NOT_FOUND,
                            [(header::CONTENT_TYPE, "text/plain")],
                            "Unknown POST path: /oauth/token".to_string(),
                        )
                            .into_response()
                    } else {
                        Json(json!({ "access_token": "tok-ok", "expires_in": 3600 })).into_response()
                    }
                }
            }),
        )
        .route(
            "/v1/models",
            get(|| async {
                (
                    StatusCode::NOT_FOUND,
                    [(header::CONTENT_TYPE, "text/plain")],
                    "model endpoint missing",
                )
            }),
        );

    tokio::spawn(async move {
        let _ = axum::serve(listener, mock_app).await;
    });

    let srv = FreshServer::open("mcp_http_error_domain");
    let mcp_srv = json!({
        "id": "mcp-404-probe",
        "name": "Mcp404Probe",
        "transport": "HTTP",
        "url": format!("{base_origin}/mcp"),
        "command": "",
        "args": [],
        "headersJson": "",
        "enabled": true
    });
    let (st, _) = srv
        .put("/api/v1/mcp-servers/mcp-404-probe", mcp_srv.clone())
        .await;
    assert_eq!(st, StatusCode::OK);

    // 1. 反例：HTTP 404 ("Unknown POST path: /mcp") 覆盖 check / list-tools / list-prompts / list-resources / list-skills
    let expected_404 =
        "MCP 接口不存在（404）：请检查 MCP 服务 URL 与路径是否正确：Unknown POST path: /mcp";
    mcp_mode.store(0, Ordering::SeqCst);

    let (st, chk_404) = srv
        .post("/api/v1/mcp-runtime/check", json!({ "server": mcp_srv }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(chk_404["connectionStates"]["mcp-404-probe"], "Failed");
    assert_eq!(
        chk_404["serverStatuses"]["mcp-404-probe"]["authRequired"],
        false
    );
    let chk_msg = chk_404["serverStatuses"]["mcp-404-probe"]["errorMessage"]
        .as_str()
        .expect("check 404 must populate errorMessage");
    assert_eq!(chk_msg, expected_404);
    assert_no_llm_terms_or_raw_markup(chk_msg, "mcp check 404");

    for path in [
        "/api/v1/mcp-runtime/list-tools",
        "/api/v1/mcp-runtime/list-prompts",
        "/api/v1/mcp-runtime/list-resources",
        "/api/v1/mcp-runtime/list-skills",
    ] {
        let (st, body) = srv.post(path, json!({ "server": mcp_srv })).await;
        assert_eq!(
            st,
            StatusCode::BAD_REQUEST,
            "upstream MCP 404 on {path} must map to 400 BAD_REQUEST (never 502), got {st}"
        );
        assert_eq!(body["code"], "BAD_REQUEST", "path={path}");
        let msg = body["message"].as_str().unwrap_or("");
        assert_eq!(msg, expected_404, "path={path}");
        assert_no_llm_terms_or_raw_markup(msg, path);
    }

    // 2. 反例：HTTP 401 -> 保留 authRequired=true 与 authChallenge，展示 MCP 401 文案；
    //    且 list-prompts 映射为 400 BAD_REQUEST（绝不返 502，也绝不返 401 误锁 Web 端）
    mcp_mode.store(1, Ordering::SeqCst);
    let (st, chk_401) = srv
        .post("/api/v1/mcp-runtime/check", json!({ "server": mcp_srv }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let st_401 = &chk_401["serverStatuses"]["mcp-404-probe"];
    assert_eq!(st_401["authRequired"], true);
    assert_eq!(
        st_401["authChallenge"],
        r#"Bearer resource_metadata="http://127.0.0.1/prm", scope="tools:read""#
    );
    let msg_401 = st_401["errorMessage"].as_str().unwrap_or("");
    assert_eq!(
        msg_401,
        "MCP 认证失败（401）：凭据无效或已过期，请检查 OAuth 授权或自定义请求头"
    );
    assert_no_llm_terms_or_raw_markup(msg_401, "mcp check 401");

    let (st, lp_401) = srv
        .post("/api/v1/mcp-runtime/list-prompts", json!({ "server": mcp_srv }))
        .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);
    assert_eq!(lp_401["code"], "BAD_REQUEST");
    assert_eq!(lp_401["message"], msg_401);

    // 3. 反例：403 / 429 / 400（-> list-prompts 返 400）与 500 opaque JSON / 502 HTML / 500 oversized（-> list-prompts 返 502）
    for (m, expected, expected_list_status) in [
        (
            2,
            "MCP 无访问权限（403）：当前凭据被拒绝，请检查 OAuth 授权或自定义请求头",
            StatusCode::BAD_REQUEST,
        ),
        (
            3,
            "MCP 触发限流（429）：请求过于频繁，请稍后重试",
            StatusCode::BAD_REQUEST,
        ),
        (
            4,
            "MCP 请求被拒绝（400）：请求参数不符合服务端要求：invalid rpc payload",
            StatusCode::BAD_REQUEST,
        ),
        (
            5,
            "MCP 服务端错误（500）：服务暂时不可用，请稍后重试",
            StatusCode::BAD_GATEWAY,
        ),
        (
            6,
            "MCP 服务端错误（502）：服务暂时不可用，请稍后重试",
            StatusCode::BAD_GATEWAY,
        ),
        (
            7,
            "MCP 服务端错误（500）：服务暂时不可用，请稍后重试",
            StatusCode::BAD_GATEWAY,
        ),
    ] {
        mcp_mode.store(m, Ordering::SeqCst);
        let (st, chk) = srv
            .post("/api/v1/mcp-runtime/check", json!({ "server": mcp_srv }))
            .await;
        assert_eq!(st, StatusCode::OK);
        let msg = chk["serverStatuses"]["mcp-404-probe"]["errorMessage"]
            .as_str()
            .unwrap_or("");
        assert_eq!(msg, expected, "mode={m}");
        assert_no_llm_terms_or_raw_markup(msg, &format!("mcp mode={m}"));

        let (lp_st, lp_body) = srv
            .post("/api/v1/mcp-runtime/list-prompts", json!({ "server": mcp_srv }))
            .await;
        assert_eq!(lp_st, expected_list_status, "list-prompts status mode={m}");
        assert_eq!(lp_body["message"], expected, "list-prompts msg mode={m}");
    }

    // 4. 正例恢复：同一 MCP 服务切回 HTTP 200 合法 JSON-RPC -> check 恢复 Connected 且 errorMessage 为空，三子页签正常返回数据
    mcp_mode.store(8, Ordering::SeqCst);
    let (st, chk_ok) = srv
        .post("/api/v1/mcp-runtime/check", json!({ "server": mcp_srv }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(chk_ok["connectionStates"]["mcp-404-probe"], "Connected");
    assert!(chk_ok["serverStatuses"]["mcp-404-probe"]["errorMessage"].is_null());
    assert_eq!(
        chk_ok["serverStatuses"]["mcp-404-probe"]["authRequired"],
        false
    );

    let (st, prompts) = srv
        .post("/api/v1/mcp-runtime/list-prompts", json!({ "server": mcp_srv }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(prompts[0]["name"], "release_notes");

    let (st, resources) = srv
        .post("/api/v1/mcp-runtime/list-resources", json!({ "server": mcp_srv }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(resources[0]["uri"], "file:///GUIDE.md");

    let (st, skills) = srv
        .post("/api/v1/mcp-runtime/list-skills", json!({ "server": mcp_srv }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(skills["skills"][0]["name"], "deploy_check");

    // 5. 兄弟域 OAuth HTTP 错误（register_client 404/401/403/429/opaque/HTML + exchange_code 404）
    for (om, expected) in [
        (
            0,
            "OAuth 接口不存在（404）：请检查 MCP 服务 URL 或授权端点地址：Unknown POST path: /oauth/register",
        ),
        (
            1,
            "OAuth 认证失败（401）：授权凭据无效或已过期，请重新发起 OAuth 授权：Rejected client",
        ),
        (
            2,
            "OAuth 无访问权限（403）：当前请求被授权服务拒绝，请检查 OAuth 授权配置",
        ),
        (3, "OAuth 触发限流（429）：请求过于频繁，请稍后重试"),
        (4, "OAuth 服务端错误（500）：授权服务暂时不可用，请稍后重试"),
        (5, "OAuth 服务端错误（502）：授权服务暂时不可用，请稍后重试"),
    ] {
        oauth_mode.store(om, Ordering::SeqCst);
        let (st, body) = srv
            .post("/api/v1/mcp-runtime/oauth/start", json!({ "server": mcp_srv }))
            .await;
        assert_eq!(st, StatusCode::BAD_REQUEST, "oauth_mode={om}");
        let msg = body["message"].as_str().unwrap_or("");
        assert_eq!(msg, expected, "oauth_mode={om}");
        assert_no_llm_terms_or_raw_markup(msg, &format!("oauth register mode={om}"));
    }

    oauth_mode.store(6, Ordering::SeqCst);
    let (st, started) = srv
        .post("/api/v1/mcp-runtime/oauth/start", json!({ "server": mcp_srv }))
        .await;
    assert_eq!(st, StatusCode::OK);
    let auth_url = started["authorizeUrl"].as_str().unwrap();
    let state_param = reqwest::Url::parse(auth_url)
        .unwrap()
        .query_pairs()
        .find(|(k, _)| k == "state")
        .unwrap()
        .1
        .into_owned();
    let (st, cb_404) = srv
        .post(
            "/api/v1/mcp-runtime/oauth/callback",
            json!({ "uri": format!("mio://mcp-oauth/callback?code=c1&state={state_param}") }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(cb_404["success"], false);
    let cb_msg = cb_404["errorMessage"].as_str().unwrap_or("");
    assert_eq!(
        cb_msg,
        "OAuth 接口不存在（404）：请检查 MCP 服务 URL 或授权端点地址：Unknown POST path: /oauth/token"
    );
    assert_no_llm_terms_or_raw_markup(cb_msg, "oauth callback 404");

    // 6. 向后兼容正例：LLM remote-models 404 保持「接口不存在（404）：请检查基础地址与模型 ID」
    let (st, llm_404) = srv
        .post(
            "/api/v1/providers/remote-models",
            json!({
                "provider": {
                    "id": "p-llm-404",
                    "name": "Llm404",
                    "type": "OpenAI",
                    "baseUrl": format!("{base_origin}/v1"),
                    "apiKey": "sk-test"
                }
            }),
        )
        .await;
    assert_eq!(st, StatusCode::BAD_GATEWAY);
    assert_eq!(
        llm_404["message"],
        "接口不存在（404）：请检查基础地址与模型 ID：model endpoint missing"
    );
}
