//! Wave 2 后端双端校验、未分组正则统一、MCP 400 拦截与流式连通性测试 E2E 回归。

mod common;

use axum::body::Body;
use axum::http::{header, StatusCode};
use axum::response::IntoResponse;
use axum::routing::{get, post};
use axum::Router;
use common::FreshServer;
use serde_json::json;
use std::sync::atomic::{AtomicU8, Ordering};
use std::sync::Arc;
use tokio::net::TcpListener;

#[tokio::test]
async fn wave2_provider_validation_and_connectivity_streaming_contract() {
    // 启动模拟多块 SSE 回复的上游 OpenAI Mock 服务，验证连通性测试不再首块硬截断
    let mock_app = Router::new().route(
        "/v1/chat/completions",
        post(|| async {
            let sse = concat!(
                "data: {\"choices\":[{\"delta\":{\"content\":\"[Mio-Mock 回复\"},\"finish_reason\":null}]}\n\n",
                "data: {\"choices\":[{\"delta\":{\"content\":\"] 你好，服务连通正常！\"},\"finish_reason\":\"stop\"}]}\n\n",
                "data: [DONE]\n\n"
            );
            axum::response::Response::builder()
                .status(StatusCode::OK)
                .header(header::CONTENT_TYPE, "text/event-stream")
                .body(Body::from(sse))
                .unwrap()
                .into_response()
        }),
    );
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let mock_addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        axum::serve(listener, mock_app).await.unwrap();
    });

    let srv = FreshServer::open("wave2_providers");

    // 反例 #11：空名 / 纯空格名必须 400 拦截
    for bad_name in ["", "   "] {
        let (st, body) = srv
            .put(
                "/api/v1/providers/p-empty-name",
                json!({
                    "id": "p-empty-name",
                    "name": bad_name,
                    "type": "OpenAI",
                    "baseUrl": format!("http://{mock_addr}/v1"),
                    "apiKey": "sk-test"
                }),
            )
            .await;
        assert_eq!(st, StatusCode::BAD_REQUEST);
        assert!(body["message"].as_str().unwrap_or("").contains("名称"));
    }

    // 反例 #10：非法 Base URL 必须 400 拦截
    for bad_url in ["not-a-url-at-all", "ftp://example.com/v1", "http://", ""] {
        let (st, body) = srv
            .put(
                "/api/v1/providers/p-bad-url",
                json!({
                    "id": "p-bad-url",
                    "name": "BadUrlProv",
                    "type": "OpenAI",
                    "baseUrl": bad_url,
                    "apiKey": "sk-test"
                }),
            )
            .await;
        assert_eq!(st, StatusCode::BAD_REQUEST, "expected 400 for url={bad_url:?}");
        assert!(body["message"].as_str().unwrap_or("").contains("Base URL"));
    }

    // 反例 #10：test-connection 传入非法 URL 返回清晰“Base URL 格式无效”，绝不误报“网络断开：builder error”
    let (st, bad_conn) = srv
        .post(
            "/api/v1/providers/test-connection",
            json!({
                "provider": {
                    "id": "p-bad-conn",
                    "name": "BadConn",
                    "type": "OpenAI",
                    "baseUrl": "not-a-url-at-all",
                    "apiKey": "sk-test"
                },
                "modelId": "gpt-4o-mini",
                "prompt": "hi",
                "maxTokens": 16
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(bad_conn["ok"], false);
    let err_msg = bad_conn["error"].as_str().unwrap_or("");
    assert!(err_msg.contains("Base URL 格式无效"), "got {err_msg}");
    assert!(!err_msg.contains("网络断开"), "must not report network error: {err_msg}");
    assert!(!err_msg.contains("builder error"), "must not leak builder error: {err_msg}");

    // 正例 #5 + #10 + #11：合法提供商落库 + 连通性测试完整拼合多块回复不被截断成半句
    let valid_prov = json!({
        "id": "p-mock-ok",
        "name": "MockLocal",
        "type": "OpenAI",
        "baseUrl": format!("http://{mock_addr}/v1"),
        "apiKey": "sk-mio-mock"
    });
    let (st, saved) = srv.put("/api/v1/providers/p-mock-ok", valid_prov.clone()).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(saved["name"], "MockLocal");

    let (st, ok_conn) = srv
        .post(
            "/api/v1/providers/test-connection",
            json!({
                "provider": valid_prov,
                "modelId": "mio-mock-chat",
                "prompt": "ping",
                "maxTokens": 32
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(ok_conn["ok"], true);
    assert_eq!(ok_conn["text"], "[Mio-Mock 回复] 你好，服务连通正常！");
}

#[tokio::test]
async fn wave2_media_voice_regex_and_mcp_validation_contracts() {
    let srv = FreshServer::open("wave2_media_regex_mcp");

    // 1. Image / Video / Voice Profile 校验（#10 & #11）
    let (st, _) = srv
        .put(
            "/api/v1/creation/image-profiles",
            json!({
                "profile": { "id": "img-bad", "name": "BadImg", "baseUrl": "not-a-valid-url" },
                "apiKey": ""
            }),
        )
        .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    let (st, _) = srv
        .put(
            "/api/v1/creation/image-profiles",
            json!({
                "profile": { "id": "img-ok", "name": "GoodImg", "baseUrl": "https://api.openai.com/v1" },
                "apiKey": "sk-img"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = srv
        .put(
            "/api/v1/creation/video-profiles",
            json!({
                "profile": { "id": "vid-bad", "name": "BadVid", "baseUrl": "not-a-valid-url" },
                "apiKey": ""
            }),
        )
        .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    let (st, _) = srv
        .put(
            "/api/v1/creation/video-profiles",
            json!({
                "profile": { "id": "vid-ok", "name": "GoodVid", "baseUrl": "https://ark.cn-beijing.volces.com/api/v3" },
                "apiKey": "sk-vid"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    // Voice 允许空 baseUrl（协议默认），拒绝畸形非空 baseUrl 与空名称
    let (st, _) = srv
        .put(
            "/api/v1/voice/profiles",
            json!([{ "id": "v-bad", "name": "BadVoice", "kind": "ASR", "protocol": "OpenAICompat", "baseUrl": "not-a-valid-url" }]),
        )
        .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    let (st, _) = srv
        .put(
            "/api/v1/voice/profiles",
            json!([{ "id": "v-noname", "name": "   ", "kind": "TTS", "protocol": "OpenAICompat", "baseUrl": "" }]),
        )
        .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    let (st, _) = srv
        .put(
            "/api/v1/voice/profiles",
            json!([{ "id": "v-ok", "name": "DefaultASR", "kind": "ASR", "protocol": "OpenAICompat", "baseUrl": "" }]),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    // 2. Display Regex 校验与未分组统一（#8 & #9）
    for bad_rx in ["[unclosed(", "/abc/z", ""] {
        let (st, body) = srv
            .put(
                "/api/v1/regex/rx-bad",
                json!({
                    "id": "rx-bad",
                    "name": "BadRegex",
                    "findRegex": bad_rx,
                    "replaceString": ""
                }),
            )
            .await;
        assert_eq!(st, StatusCode::BAD_REQUEST, "expected 400 for regex={bad_rx:?}");
        assert!(!body["message"].as_str().unwrap_or("").is_empty());
    }

    let (st, _) = srv
        .put(
            "/api/v1/regex/rx-good",
            json!({
                "id": "rx-good",
                "name": "StripThink",
                "findRegex": "/<think>[\\s\\S]*?<\\/think>/gi",
                "replaceString": "",
                "groupId": null
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let (st, got_rx) = srv.get("/api/v1/regex/rx-good").await;
    assert_eq!(st, StatusCode::OK);
    assert!(got_rx["groupId"].is_null());

    let (st, groups) = srv.get("/api/v1/regex-groups").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(groups.as_array().unwrap().len(), 0);

    // 3. MCP 保存与运行时端点 400 拦截（#7，绝不返回 502）
    for (transport, url, cmd, headers) in [
        ("HTTP", "bad-url", "", ""),
        ("SSE", "ftp://example.com/sse", "", ""),
        ("HTTP", "http://", "", ""),
        ("HTTP", "http://127.0.0.1:3100/mcp", "", "[1,2,3]"),
        ("STDIO", "", "   ", ""),
    ] {
        let (st, _) = srv
            .put(
                "/api/v1/mcp-servers/mcp-bad",
                json!({
                    "id": "mcp-bad",
                    "name": "BadMCP",
                    "transport": transport,
                    "url": url,
                    "command": cmd,
                    "args": [],
                    "headersJson": headers,
                    "enabled": true
                }),
            )
            .await;
        assert_eq!(st, StatusCode::BAD_REQUEST);
    }

    let (st, _) = srv
        .put(
            "/api/v1/mcp-servers/mcp-ok",
            json!({
                "id": "mcp-ok",
                "name": "GoodMCP",
                "transport": "HTTP",
                "url": "http://127.0.0.1:3100/mcp",
                "command": "",
                "args": [],
                "headersJson": "{\"X-Test\":\"1\"}",
                "enabled": true
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    let bad_mcp = json!({
        "id": "mcp-bad-rt",
        "name": "BadRt",
        "transport": "HTTP",
        "url": "bad-url",
        "command": "",
        "args": [],
        "headersJson": "",
        "enabled": true
    });
    for (path, payload) in [
        ("/api/v1/mcp-runtime/list-tools", json!({ "server": bad_mcp })),
        ("/api/v1/mcp-runtime/list-prompts", json!({ "server": bad_mcp })),
        ("/api/v1/mcp-runtime/list-resources", json!({ "server": bad_mcp })),
        ("/api/v1/mcp-runtime/list-skills", json!({ "server": bad_mcp })),
        ("/api/v1/mcp-runtime/oauth/start", json!({ "server": bad_mcp })),
    ] {
        let (st, body) = srv.post(path, payload).await;
        assert_eq!(
            st,
            StatusCode::BAD_REQUEST,
            "MCP runtime {path} with invalid URL must return HTTP 400 (never 502), got {st}"
        );
        assert!(
            body["message"].as_str().unwrap_or("").contains("MCP 服务 URL 格式无效"),
            "unexpected error on {path}: {body}"
        );
    }
}

#[tokio::test]
async fn remote_models_formats_upstream_http_errors_caps_body_and_validates_url() {
    // mode: 0 = 200 OK, 1 = 500 JSON msg, 2 = 429 JSON msg, 3 = 500 opaque JSON,
    //       4 = 502 HTML page, 5 = 500 oversized (> 64 KiB) truncated JSON
    let mode = Arc::new(AtomicU8::new(1));
    let mode_handler = mode.clone();
    let mock_app = Router::new().route(
        "/v1/models",
        get(move || {
            let m = mode_handler.load(Ordering::SeqCst);
            async move {
                match m {
                    0 => (
                        StatusCode::OK,
                        [(header::CONTENT_TYPE, "application/json")],
                        r#"{"data":[{"id":"mock-gpt-4o"},{"id":"mock-embed-v1"}]}"#.to_string(),
                    ),
                    1 => (
                        StatusCode::INTERNAL_SERVER_ERROR,
                        [(header::CONTENT_TYPE, "application/json")],
                        r#"{"error":{"message":"Injected Mock HTTP 500 on /v1/models","type":"mock_fault"}}"#
                            .to_string(),
                    ),
                    2 => (
                        StatusCode::TOO_MANY_REQUESTS,
                        [(header::CONTENT_TYPE, "application/json")],
                        r#"{"error":{"message":"Injected Mock Rate Limit 429 on /v1/models","type":"rate_limit_error"}}"#
                            .to_string(),
                    ),
                    3 => (
                        StatusCode::INTERNAL_SERVER_ERROR,
                        [(header::CONTENT_TYPE, "application/json")],
                        r#"{"error":{"type":"mock_fault","code":500}}"#.to_string(),
                    ),
                    4 => (
                        StatusCode::BAD_GATEWAY,
                        [(header::CONTENT_TYPE, "text/html")],
                        "<!DOCTYPE html><html><body><h1>502 Bad Gateway</h1></body></html>"
                            .to_string(),
                    ),
                    _ => (
                        StatusCode::INTERNAL_SERVER_ERROR,
                        [(header::CONTENT_TYPE, "application/json")],
                        format!(r#"{{"error":{{"type":"oversized","blob":"{}"}}}}"#, "x".repeat(96 * 1024)),
                    ),
                }
            }
        }),
    );

    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let mock_addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        axum::serve(listener, mock_app).await.unwrap();
    });

    let srv = FreshServer::open("remote_models_errors");

    // 1. 反例：非法 baseUrl 返回 HTTP 400 BAD_REQUEST（绝不返回 502）
    for bad_url in ["not-a-url", "ftp://example.com/v1", "http://"] {
        let (st, body) = srv
            .post(
                "/api/v1/providers/remote-models",
                json!({
                    "provider": {
                        "id": "p-bad",
                        "name": "BadProv",
                        "type": "OpenAI",
                        "baseUrl": bad_url,
                        "apiKey": "sk-test"
                    }
                }),
            )
            .await;
        assert_eq!(st, StatusCode::BAD_REQUEST, "expected 400 for url={bad_url:?}");
        assert_eq!(body["code"], "BAD_REQUEST");
        assert!(body["message"].as_str().unwrap_or("").contains("Base URL 格式无效"));
    }

    let prov_payload = json!({
        "provider": {
            "id": "p-mock",
            "name": "MockLocal",
            "type": "OpenAI",
            "baseUrl": format!("http://{mock_addr}/v1"),
            "apiKey": "sk-test"
        }
    });

    // 2. 反例：上游 500 JSON 错误体 -> 中文状态文案 + 提取 message，零裸 JSON
    mode.store(1, Ordering::SeqCst);
    let (st, b500) = srv.post("/api/v1/providers/remote-models", prov_payload.clone()).await;
    assert_eq!(st, StatusCode::BAD_GATEWAY);
    assert_eq!(b500["code"], "REMOTE_MODELS_FAILED");
    assert_eq!(
        b500["message"],
        "服务端错误（500）：服务暂时不可用，请稍后重试：Injected Mock HTTP 500 on /v1/models"
    );

    // 3. 反例：上游 429 JSON 错误体 -> 中文限流文案 + 提取 message，零裸 JSON
    mode.store(2, Ordering::SeqCst);
    let (st, b429) = srv.post("/api/v1/providers/remote-models", prov_payload.clone()).await;
    assert_eq!(st, StatusCode::BAD_GATEWAY);
    assert_eq!(b429["code"], "REMOTE_MODELS_FAILED");
    assert_eq!(
        b429["message"],
        "触发限流（429）：请求过频或余额不足，请稍后重试：Injected Mock Rate Limit 429 on /v1/models"
    );

    // 4. 反例：上游 500 无可读文本 JSON -> 仅状态文案，零 `{` / `mock_fault`
    mode.store(3, Ordering::SeqCst);
    let (st, b_opaque) = srv.post("/api/v1/providers/remote-models", prov_payload.clone()).await;
    assert_eq!(st, StatusCode::BAD_GATEWAY);
    assert_eq!(b_opaque["message"], "服务端错误（500）：服务暂时不可用，请稍后重试");

    // 5. 反例：上游 502 HTML 错误页 -> 仅状态文案，零 HTML 标签
    mode.store(4, Ordering::SeqCst);
    let (st, b_html) = srv.post("/api/v1/providers/remote-models", prov_payload.clone()).await;
    assert_eq!(st, StatusCode::BAD_GATEWAY);
    assert_eq!(b_html["message"], "服务端错误（502）：服务暂时不可用，请稍后重试");

    // 6. 反例：上游 500 超大 (> 64 KiB) 截断 JSON -> 封顶读取不漏截断 JSON，不误报 8 MiB
    mode.store(5, Ordering::SeqCst);
    let (st, b_big) = srv.post("/api/v1/providers/remote-models", prov_payload.clone()).await;
    assert_eq!(st, StatusCode::BAD_GATEWAY);
    assert_eq!(b_big["message"], "服务端错误（500）：服务暂时不可用，请稍后重试");

    // 7. 正例：恢复 200 OK -> 正常返回远端模型列表
    mode.store(0, Ordering::SeqCst);
    let (st, models) = srv.post("/api/v1/providers/remote-models", prov_payload).await;
    assert_eq!(st, StatusCode::OK);
    let arr = models.as_array().expect("models array");
    assert_eq!(arr.len(), 2);
    assert_eq!(arr[0]["wireId"], "mock-embed-v1");
    assert_eq!(arr[1]["wireId"], "mock-gpt-4o");
}

#[tokio::test]
async fn put_provider_strictly_validates_protocol_config_and_roundtrips_gemini_interactions() {
    let srv = FreshServer::open("wave2_protocol_config_strict");

    // 1. 反例矩阵：未知幻觉键、正整数 0/""、非法 presetId、空白 anthropicVersion、空/越界状态码、非对象 JSON -> 均返回 HTTP 400 且绝不落库
    let invalid_configs = [
        r#"{"hallucinatedFlag":true}"#,
        r#"{"sendStreamOptions":false,"futureFlag2027":1}"#,
        r#"{"thinkingBudgetTokens":0}"#,
        r#"{"thinkingBudgetTokens":""}"#,
        r#"{"fallbackMaxTokens":0}"#,
        r#"{"fallbackMaxTokens":""}"#,
        r#"{"schemaVersion":0}"#,
        r#"{"serverStateMaxAgeDays":0}"#,
        r#"{"presetId":"unknown_preset_2099"}"#,
        r#"{"anthropicVersion":"   "}"#,
        r#"{"retryableHttpStatuses":[]}"#,
        r#"{"retryableHttpStatuses":[99]}"#,
        "null",
        "[]",
        "{broken",
    ];
    for (idx, bad_cfg) in invalid_configs.iter().enumerate() {
        let pid = format!("p-bad-cfg-{idx}");
        let (st, body) = srv
            .put(
                &format!("/api/v1/providers/{pid}"),
                json!({
                    "id": pid,
                    "name": "BadDialectProvider",
                    "type": "OpenAI",
                    "baseUrl": "https://api.openai.com/v1",
                    "apiKey": "sk-test",
                    "protocolConfig": bad_cfg
                }),
            )
            .await;
        assert_eq!(
            st,
            StatusCode::BAD_REQUEST,
            "expected HTTP 400 for invalid protocolConfig={bad_cfg}, got {st}: {body}"
        );
        assert_eq!(body["code"], "BAD_REQUEST");
        let (get_st, _) = srv.get(&format!("/api/v1/providers/{pid}")).await;
        assert_eq!(get_st, StatusCode::NOT_FOUND, "rejected provider must not be persisted");
    }

    // 2. 正例：空字符串 ""、省略字段与显式 null 均返回 HTTP 200 并持久化
    let (st, p_empty) = srv
        .put(
            "/api/v1/providers/p-empty-cfg",
            json!({
                "id": "p-empty-cfg",
                "name": "EmptyCfg",
                "type": "OpenAI",
                "baseUrl": "https://api.openai.com/v1",
                "apiKey": "sk-ok",
                "protocolConfig": ""
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(p_empty["protocolConfig"], "");

    let (st, p_omitted) = srv
        .put(
            "/api/v1/providers/p-omit-cfg",
            json!({
                "id": "p-omit-cfg",
                "name": "OmitCfg",
                "type": "OpenAI",
                "baseUrl": "https://api.openai.com/v1",
                "apiKey": "sk-ok"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(p_omitted["protocolConfig"], "");

    let null_cfg = r#"{"thinkingBudgetTokens":null,"fallbackMaxTokens":null}"#;
    let (st, p_null) = srv
        .put(
            "/api/v1/providers/p-null-cfg",
            json!({
                "id": "p-null-cfg",
                "name": "NullCfg",
                "type": "OpenAI",
                "baseUrl": "https://api.openai.com/v1",
                "apiKey": "sk-ok",
                "protocolConfig": null_cfg
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(p_null["protocolConfig"], null_cfg);

    // 3. 正例：合法完整 protocolConfig 与 GeminiInteractions 协议端到端落库读回
    let valid_cfg = r#"{"presetId":"gemini_interactions_ga","fallbackMaxTokens":8192,"retryableHttpStatuses":[408,429,529]}"#;
    let (st, saved) = srv
        .put(
            "/api/v1/providers/p-gi-valid",
            json!({
                "id": "p-gi-valid",
                "name": "Gemini Interactions",
                "type": "GeminiInteractions",
                "baseUrl": "https://generativelanguage.googleapis.com/v1",
                "apiKey": "sk-gi",
                "protocolConfig": valid_cfg
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK, "expected 200, got {st}: {saved}");
    assert_eq!(saved["type"], "GeminiInteractions");
    assert_eq!(saved["protocolConfig"], valid_cfg);

    let (get_st, fetched) = srv.get("/api/v1/providers/p-gi-valid").await;
    assert_eq!(get_st, StatusCode::OK);
    assert_eq!(fetched["type"], "GeminiInteractions");
    assert_eq!(fetched["protocolConfig"], valid_cfg);
}

#[tokio::test]
async fn put_and_post_model_strictly_validates_capability_config_dialect() {
    let srv = FreshServer::open("model-dialect-val");
    let (st, _) = srv
        .put(
            "/api/v1/providers/p-model-val",
            json!({
                "id": "p-model-val",
                "name": "ModelValProvider",
                "type": "Claude",
                "baseUrl": "https://api.anthropic.com/v1",
                "apiKey": "sk-ok"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    // 1. 反例：非法 JSON / 非对象根 / 非对象 dialect / 未知键 / 0 正整数，PUT 与 POST 均必返 400 且不落库
    let bad_caps = [
        "{broken",
        "[1,2]",
        "null",
        r#"{"dialect":"bad"}"#,
        r#"{"dialect":{"unknownKey":1}}"#,
        r#"{"dialect":{"fallbackMaxTokens":0}}"#,
        r#"{"dialect":{"thinkingWireMode":{"mode":"omit","bogus":true}}}"#,
    ];
    for (idx, bad) in bad_caps.iter().enumerate() {
        let model_id = format!("m-bad-put-{idx}");
        let payload = json!({
            "id": model_id,
            "wireId": "claude-sonnet-4-6",
            "name": "BadModel",
            "providerId": "p-model-val",
            "modelType": "CHAT",
            "capabilityConfig": bad
        });
        let (put_st, put_body) = srv.put(&format!("/api/v1/models/{model_id}"), payload.clone()).await;
        assert_eq!(put_st, StatusCode::BAD_REQUEST, "PUT should reject {bad}: {put_body}");
        let put_msg = put_body["message"].as_str().unwrap_or("");
        assert!(
            put_msg.contains("capabilityConfig") || put_msg.contains("protocolConfig"),
            "PUT rejection must originate from dialect validator, got: {put_msg}"
        );

        let post_payload = json!({
            "id": format!("m-bad-post-{idx}"),
            "wireId": "claude-sonnet-4-6",
            "name": "BadPostModel",
            "providerId": "p-model-val",
            "modelType": "CHAT",
            "capabilityConfig": bad
        });
        let (post_st, post_body) = srv.post("/api/v1/models", post_payload).await;
        assert_eq!(post_st, StatusCode::BAD_REQUEST, "POST should reject {bad}: {post_body}");
        let post_msg = post_body["message"].as_str().unwrap_or("");
        assert!(
            post_msg.contains("capabilityConfig") || post_msg.contains("protocolConfig"),
            "POST rejection must originate from dialect validator, got: {post_msg}"
        );
    }
    let (list_st, list_body) = srv.get("/api/v1/models?providerId=p-model-val").await;
    assert_eq!(list_st, StatusCode::OK);
    assert_eq!(list_body.as_array().map(Vec::len), Some(0), "rejected models must not persist");

    // 2. 正例：合法 dialect 子对象 PUT & POST 均返回 200 并无损落库
    let valid_cap = r#"{"nativeWebSearch":true,"dialect":{"presetId":"claude_2026_10","fallbackMaxTokens":4096}}"#;
    let (st, saved_put) = srv
        .put(
            "/api/v1/models/m-good-put",
            json!({
                "id": "m-good-put",
                "wireId": "claude-sonnet-4-6",
                "name": "GoodPut",
                "providerId": "p-model-val",
                "modelType": "CHAT",
                "capabilityConfig": valid_cap
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK, "PUT valid failed: {saved_put}");
    assert_eq!(saved_put["capabilityConfig"], valid_cap);

    let (st, saved_post) = srv
        .post(
            "/api/v1/models",
            json!({
                "id": "m-good-post",
                "wireId": "claude-sonnet-4-6",
                "name": "GoodPost",
                "providerId": "p-model-val",
                "modelType": "CHAT",
                "capabilityConfig": valid_cap
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK, "POST valid failed: {saved_post}");
    assert_eq!(saved_post["capabilityConfig"], valid_cap);
}
