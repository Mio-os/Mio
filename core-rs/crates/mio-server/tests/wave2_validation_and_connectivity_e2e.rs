//! Wave 2 后端双端校验、未分组正则统一、MCP 400 拦截与流式连通性测试 E2E 回归。

mod common;

use axum::body::Body;
use axum::http::{header, StatusCode};
use axum::response::IntoResponse;
use axum::routing::post;
use axum::Router;
use common::FreshServer;
use serde_json::json;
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
