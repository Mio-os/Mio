//! BUG-0012 联网搜索引擎 URL 格式双端校验与防御纵深 E2E 回归（正反例边界 + 去内部前缀 + 落盘持久化）。

mod common;

use axum::http::StatusCode;
use common::FreshServer;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use serde_json::json;

#[tokio::test]
async fn web_search_save_and_query_reject_malformed_urls_with_clean_messages() {
    let srv = FreshServer::open("web_search_url_neg");

    // 1. SEARXNG 各类非法 URL 必返 HTTP 400 且禁止泄露 INVALID_WEB_SEARCH: 前缀，绝不落库
    let bad_searxng_cases = [
        ("", "请填写 SearXNG 实例地址"),
        ("   ", "请填写 SearXNG 实例地址"),
        (
            "invalid-url",
            "SearXNG 实例地址 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
        ),
        (
            "ftp://searx.example.com",
            "SearXNG 实例地址 格式无效：仅支持 http:// 或 https:// 协议（当前为 ftp://）",
        ),
        ("http://", "SearXNG 实例地址 格式无效"),
        (
            "https://a b.com",
            "SearXNG 实例地址 格式无效：不能包含空格或换行",
        ),
    ];

    for (idx, (bad_url, expected_msg)) in bad_searxng_cases.iter().enumerate() {
        let (st, body) = srv
            .put(
                "/api/v1/web-search/services",
                json!({
                    "service": {
                        "id": format!("bad-searx-{idx}"),
                        "displayName": "测试SearXNG",
                        "toolName": format!("searx_{idx}"),
                        "enabled": true,
                        "connection": {
                            "engine": "SEARXNG",
                            "apiKey": "",
                            "instanceUrl": bad_url,
                            "zhipuEngine": "search_pro"
                        }
                    },
                    "creating": true
                }),
            )
            .await;
        assert_eq!(st, StatusCode::BAD_REQUEST, "url={bad_url:?} body={body}");
        let msg = body["message"].as_str().unwrap_or("");
        assert!(
            msg.contains(expected_msg),
            "url={bad_url:?}: expected {expected_msg:?}, got {msg:?}"
        );
        assert!(
            !msg.contains("INVALID_WEB_SEARCH:"),
            "must not leak internal prefix: {msg:?}"
        );
    }

    // 2. 非 SEARXNG 引擎（ZHIPU/BRAVE/EXA/DEEPSEEK）非空非法 instanceUrl 同样返 HTTP 400 且无内部前缀
    for engine in ["ZHIPU", "BRAVE", "EXA", "DEEPSEEK"] {
        let (st, body) = srv
            .put(
                "/api/v1/web-search/services",
                json!({
                    "service": {
                        "id": format!("bad-{engine}"),
                        "displayName": format!("Bad {engine}"),
                        "toolName": format!("bad_{}", engine.to_lowercase()),
                        "enabled": true,
                        "connection": {
                            "engine": engine,
                            "apiKey": "key-1",
                            "instanceUrl": "invalid-url",
                            "zhipuEngine": "search_pro"
                        }
                    },
                    "creating": true
                }),
            )
            .await;
        assert_eq!(st, StatusCode::BAD_REQUEST, "engine={engine} body={body}");
        let msg = body["message"].as_str().unwrap_or("");
        assert!(
            msg.contains("搜索引擎实例地址 格式无效"),
            "engine={engine}: got {msg:?}"
        );
        assert!(
            !msg.contains("INVALID_WEB_SEARCH:"),
            "engine={engine}: must not leak internal prefix: {msg:?}"
        );
    }

    // 3. 空名称与空工具名同样返 HTTP 400 且不泄露 INVALID_WEB_SEARCH: 前缀
    let (st, body) = srv
        .put(
            "/api/v1/web-search/services",
            json!({
                "service": {
                    "id": "bad-blank",
                    "displayName": "",
                    "toolName": "",
                    "enabled": true,
                    "connection": { "engine": "ZHIPU" }
                },
                "creating": true
            }),
        )
        .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);
    let blank_msg = body["message"].as_str().unwrap_or("");
    assert!(!blank_msg.contains("INVALID_WEB_SEARCH:"), "got {blank_msg:?}");
    assert!(blank_msg.contains("不能同时为空"), "got {blank_msg:?}");

    // 4. 确认 SQLite 中未落入任何畸形记录
    let (st, settings) = srv.get("/api/v1/web-search/settings").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(settings["services"].as_array().unwrap().len(), 0);

    // 5. POST /api/v1/web-search/query 传入非法 URL 返 HTTP 200 + results=[] + 清晰中文错误，绝不泄露 builder error
    for (engine, bad_url, expected_fragment) in [
        ("SEARXNG", "", "请填写 SearXNG 实例地址"),
        ("SEARXNG", "invalid-url", "SearXNG 实例地址 格式无效"),
        (
            "SEARXNG",
            "ftp://searx.example.com",
            "SearXNG 实例地址 格式无效：仅支持 http:// 或 https:// 协议（当前为 ftp://）",
        ),
        ("ZHIPU", "invalid-url", "搜索引擎实例地址 格式无效"),
    ] {
        let (st, qres) = srv
            .post(
                "/api/v1/web-search/query",
                json!({
                    "connection": {
                        "engine": engine,
                        "apiKey": "",
                        "instanceUrl": bad_url,
                        "zhipuEngine": "search_pro"
                    },
                    "query": "最新 AI 进展",
                    "limit": 5
                }),
            )
            .await;
        assert_eq!(st, StatusCode::OK, "engine={engine} url={bad_url:?}");
        assert_eq!(qres["results"].as_array().unwrap().len(), 0);
        let err = qres["error"].as_str().unwrap_or("");
        assert!(
            err.contains(expected_fragment),
            "engine={engine} url={bad_url:?}: expected {expected_fragment:?}, got {err:?}"
        );
        assert!(
            !err.contains("builder error"),
            "engine={engine} url={bad_url:?}: must not leak builder error: {err:?}"
        );
    }
}

#[tokio::test]
async fn web_search_save_accepts_valid_boundaries_trims_and_persists_across_reopen() {
    let srv = FreshServer::open("web_search_url_pos");

    let valid_searxng_cases = [
        ("ws-s1", "  https://searx.example.com  ", "https://searx.example.com"),
        ("ws-s2", "http://127.0.0.1:8080", "http://127.0.0.1:8080"),
        ("ws-s3", "http://localhost:8080/search", "http://localhost:8080/search"),
        ("ws-s4", "http://[::1]:8080", "http://[::1]:8080"),
    ];
    for (id, raw_url, expected_url) in valid_searxng_cases {
        let (st, body) = srv
            .put(
                "/api/v1/web-search/services",
                json!({
                    "service": {
                        "id": id,
                        "displayName": format!("SearXNG {id}"),
                        "toolName": format!("tool_{id}"),
                        "enabled": true,
                        "connection": {
                            "engine": "SEARXNG",
                            "apiKey": "",
                            "instanceUrl": raw_url,
                            "zhipuEngine": "search_pro"
                        }
                    },
                    "creating": true
                }),
            )
            .await;
        assert_eq!(st, StatusCode::OK, "id={id} body={body}");
        assert_eq!(body["ok"], true);

        let (st, settings) = srv.get("/api/v1/web-search/settings").await;
        assert_eq!(st, StatusCode::OK);
        let found = settings["services"]
            .as_array()
            .unwrap()
            .iter()
            .find(|s| s["id"] == id)
            .expect("saved service must exist");
        assert_eq!(found["connection"]["instanceUrl"], expected_url);
    }

    // 非 SEARXNG 引擎接受空 instanceUrl 或合法自定义 HTTP(S) instanceUrl
    for (idx, (engine, raw_url, expected_url)) in [
        ("ZHIPU", "", ""),
        ("BRAVE", "   ", ""),
        ("EXA", "  https://exa.proxy.example.com  ", "https://exa.proxy.example.com"),
        ("DEEPSEEK", "http://127.0.0.1:19000/search", "http://127.0.0.1:19000/search"),
    ]
    .iter()
    .enumerate()
    {
        let id = format!("ws-other-{idx}");
        let (st, body) = srv
            .put(
                "/api/v1/web-search/services",
                json!({
                    "service": {
                        "id": id,
                        "displayName": format!("{engine} Search"),
                        "toolName": format!("tool_{}", engine.to_lowercase()),
                        "enabled": true,
                        "connection": {
                            "engine": engine,
                            "apiKey": "test-key",
                            "instanceUrl": raw_url,
                            "zhipuEngine": "search_pro"
                        }
                    },
                    "creating": true
                }),
            )
            .await;
        assert_eq!(st, StatusCode::OK, "engine={engine} body={body}");
        let (st, settings) = srv.get("/api/v1/web-search/settings").await;
        assert_eq!(st, StatusCode::OK);
        let found = settings["services"]
            .as_array()
            .unwrap()
            .iter()
            .find(|s| s["id"] == id)
            .expect("saved non-searxng service must exist");
        assert_eq!(found["connection"]["instanceUrl"], *expected_url);
    }

    // 重新打开同一磁盘 SQLite mio.db，验证 trimmed instanceUrl 已真实落盘持久化
    let reopened_db = MioDb::open(srv.dir.join("databases").join("mio.db")).unwrap();
    let reopened_kernel = AgentKernel::with_data_dir(reopened_db, srv.dir.clone());
    let persisted = reopened_kernel.web_search().settings().services;
    let s1 = persisted.iter().find(|s| s.id == "ws-s1").unwrap();
    assert_eq!(s1.connection.instance_url, "https://searx.example.com");
    assert_eq!(persisted.len(), 8);
    drop(reopened_kernel);
}
