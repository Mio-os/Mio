//! T5：4 条小众外移工具路由（vercel-key / hanime-cookie / vercel/search / vercel/fetch）返回 404，
//! 且 GET /api/v1/tools/settings 不再返回 vercelGatewayApiKey / hanimeCookie。

mod common;

use axum::http::{Method, StatusCode};
use serde_json::json;

#[tokio::test]
async fn t5_niche_vercel_and_hanime_routes_return_404_and_tool_settings_omits_legacy_fields() {
    let srv = common::FreshServer::open("t5_niche_routes");

    for (method, path, body) in [
        (Method::PUT, "/api/v1/tools/settings/vercel-key", json!({"value": "vck_1"})),
        (Method::PUT, "/api/v1/tools/settings/hanime-cookie", json!({"value": "c=1"})),
        (Method::POST, "/api/v1/tools/vercel/search", json!({"query": "rust"})),
        (Method::POST, "/api/v1/tools/vercel/fetch", json!({"url": "https://example.com"})),
    ] {
        let (status, _) = srv.send(method.clone(), path, Some(body)).await;
        assert_eq!(
            status,
            StatusCode::NOT_FOUND,
            "retired route {method} {path} must return 404"
        );
    }

    let (status, body) = srv.send(Method::GET, "/api/v1/tools/settings", None).await;
    assert_eq!(status, StatusCode::OK);
    let obj = body.as_object().expect("tool settings must be JSON object");
    assert!(
        obj.contains_key("mcpLongTaskServerIds"),
        "must retain mcpLongTaskServerIds: {body}"
    );
    assert!(
        !obj.contains_key("vercelGatewayApiKey"),
        "must not return vercelGatewayApiKey: {body}"
    );
    assert!(
        !obj.contains_key("hanimeCookie"),
        "must not return hanimeCookie: {body}"
    );
}
