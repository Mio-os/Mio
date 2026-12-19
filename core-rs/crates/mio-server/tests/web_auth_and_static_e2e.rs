use axum::body::Body;
use axum::http::header::{CACHE_CONTROL, CONTENT_TYPE, COOKIE, SET_COOKIE};
use axum::http::{Request, StatusCode};
use http_body_util::BodyExt;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::web_auth::WebRuntimeConfig;
use mio_server::{build_router_with_web, AppState};
use std::sync::Arc;
use tower::ServiceExt;

fn create_temp_web_dir() -> std::path::PathBuf {
    let dir = std::env::temp_dir().join(format!("mio-e2e-web-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(dir.join("assets")).unwrap();
    std::fs::write(
        dir.join("index.html"),
        "<!doctype html><html><body><div id=\"root\">Mio Web Shell</div></body></html>",
    )
    .unwrap();
    std::fs::write(dir.join("assets").join("main-abc.js"), "window.__MIO=1;").unwrap();
    dir
}

#[tokio::test]
async fn web_static_and_cookie_auth_full_lifecycle() {
    let web_dir = create_temp_web_dir();
    let db = MioDb::open_in_memory().unwrap();
    let kernel = AgentKernel::new(db);
    let state = Arc::new(AppState {
        node_id: "node-web-1".to_string(),
        node_name: "Home Lab Rust".to_string(),
        auth: ServerAuth::new("secret-token-999"),
        kernel,
        event_bus: ServerEventBus::new(),
    });
    let app = build_router_with_web(
        state,
        WebRuntimeConfig {
            web_dir: Some(web_dir.clone()),
            web_password: Some("pin-2026".to_string()),
            hide_lock_profile: false,
        },
    );

    // 1. External static UI served at `/` and SPA route
    let index_resp = app
        .clone()
        .oneshot(Request::builder().uri("/").body(Body::empty()).unwrap())
        .await
        .unwrap();
    assert_eq!(index_resp.status(), StatusCode::OK);
    assert_eq!(index_resp.headers().get(CACHE_CONTROL).unwrap(), "no-cache");
    let html = index_resp.into_body().collect().await.unwrap().to_bytes();
    assert!(String::from_utf8_lossy(&html).contains("Mio Web Shell"));

    let asset_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/assets/main-abc.js")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(asset_resp.status(), StatusCode::OK);
    assert_eq!(
        asset_resp.headers().get(CACHE_CONTROL).unwrap(),
        "public, max-age=31536000, immutable"
    );

    // 2. Unauthenticated status is public, protected `/api/v1/info` is blocked
    let st_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/auth/status")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(st_resp.status(), StatusCode::OK);
    let st_json: serde_json::Value =
        serde_json::from_slice(&st_resp.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(st_json["authRequired"], true);
    assert_eq!(st_json["authenticated"], false);
    assert_eq!(st_json["webMode"], true);
    assert_eq!(st_json["hasCustomPassword"], true);

    let blocked = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/info")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(blocked.status(), StatusCode::UNAUTHORIZED);

    // 3. Wrong password returns 401; 5 failures from same real peer IP triggers 429 rate limit
    let bad_peer = axum::extract::ConnectInfo(std::net::SocketAddr::from(([192, 168, 1, 44], 12345)));
    for attempt in 1..=5 {
        let mut req = Request::builder()
            .method("POST")
            .uri("/api/v1/auth/unlock")
            .header(CONTENT_TYPE, "application/json")
            .header("x-real-ip", format!("10.0.0.{attempt}"))
            .body(Body::from(r#"{"passphrase":"wrong","remember":false}"#))
            .unwrap();
        req.extensions_mut().insert(bad_peer);
        let bad = app.clone().oneshot(req).await.unwrap();
        if attempt < 5 {
            assert_eq!(bad.status(), StatusCode::UNAUTHORIZED);
        } else {
            assert_eq!(bad.status(), StatusCode::TOO_MANY_REQUESTS);
        }
    }

    // 3b. Spoofing X-Forwarded-For / X-Real-Ip on the same peer IP must NOT bypass 429
    let mut spoof_req = Request::builder()
        .method("POST")
        .uri("/api/v1/auth/unlock")
        .header(CONTENT_TYPE, "application/json")
        .header("x-forwarded-for", "10.20.30.40")
        .body(Body::from(r#"{"passphrase":"pin-2026","remember":false}"#))
        .unwrap();
    spoof_req.extensions_mut().insert(bad_peer);
    let spoofed = app.clone().oneshot(spoof_req).await.unwrap();
    assert_eq!(spoofed.status(), StatusCode::TOO_MANY_REQUESTS);

    // 4. Unlock from clean peer IP succeeds and issues HttpOnly Cookie;
    //    when MIO_TRUST_PROXY=false (default), untrusted X-Forwarded-Proto MUST NOT set Secure
    let clean_peer = axum::extract::ConnectInfo(std::net::SocketAddr::from(([192, 168, 1, 50], 12346)));
    let mut unlock_req = Request::builder()
        .method("POST")
        .uri("/api/v1/auth/unlock")
        .header(CONTENT_TYPE, "application/json")
        .header("x-forwarded-proto", "https")
        .body(Body::from(r#"{"passphrase":"pin-2026","remember":true}"#))
        .unwrap();
    unlock_req.extensions_mut().insert(clean_peer);
    let unlock = app.clone().oneshot(unlock_req).await.unwrap();
    assert_eq!(unlock.status(), StatusCode::OK);
    let set_cookie = unlock
        .headers()
        .get(SET_COOKIE)
        .unwrap()
        .to_str()
        .unwrap()
        .to_string();
    assert!(set_cookie.contains("mio_session="));
    assert!(set_cookie.contains("HttpOnly"));
    assert!(set_cookie.contains("SameSite=Lax"));
    assert!(set_cookie.contains("Max-Age=604800"));
    assert!(
        !set_cookie.contains("Secure"),
        "MIO_TRUST_PROXY=false must ignore spoofed X-Forwarded-Proto"
    );
    let mut trust_headers = axum::http::HeaderMap::new();
    trust_headers.insert("x-forwarded-proto", axum::http::HeaderValue::from_static("https"));
    assert!(!mio_server::web_auth::is_secure_request_with_trust(&trust_headers, false));
    assert!(mio_server::web_auth::is_secure_request_with_trust(&trust_headers, true));
    let cookie_pair = set_cookie.split(';').next().unwrap().to_string();

    // 5. Protected `/api/v1/info` succeeds using Cookie alone
    let info_ok = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/info")
                .header(COOKIE, &cookie_pair)
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(info_ok.status(), StatusCode::OK);

    // 5b. Unauthenticated `logout?all=true` must return 401 and NOT revoke active sessions
    let unauth_logout_all = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/auth/logout?all=true")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(unauth_logout_all.status(), StatusCode::UNAUTHORIZED);
    let still_ok = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/info")
                .header(COOKIE, &cookie_pair)
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(still_ok.status(), StatusCode::OK);

    // 6. Logout revokes session server-side; replaying old cookie fails with 401
    let logout = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/auth/logout")
                .header(COOKIE, &cookie_pair)
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(logout.status(), StatusCode::OK);
    let cleared = logout
        .headers()
        .get(SET_COOKIE)
        .unwrap()
        .to_str()
        .unwrap();
    assert!(cleared.contains("Max-Age=0"));

    let replayed = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/info")
                .header(COOKIE, &cookie_pair)
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(replayed.status(), StatusCode::UNAUTHORIZED);

    let _ = std::fs::remove_dir_all(web_dir);
}

#[tokio::test]
async fn hide_lock_profile_masks_name_and_avatar() {
    let db = MioDb::open_in_memory().unwrap();
    let kernel = AgentKernel::new(db);
    let _ = kernel.user_profile().save_avatar_bytes(&[0x89, 0x50, 0x4E, 0x47, 1, 2, 3]);
    let state = Arc::new(AppState {
        node_id: "node-stealth".to_string(),
        node_name: "Public Node".to_string(),
        auth: ServerAuth::new("tok-stealth"),
        kernel,
        event_bus: ServerEventBus::new(),
    });
    let app = build_router_with_web(
        state,
        WebRuntimeConfig {
            web_dir: None,
            web_password: None,
            hide_lock_profile: true,
        },
    );

    let st_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/auth/status")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    let json: serde_json::Value =
        serde_json::from_slice(&st_resp.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(json["displayName"], "Mio");
    assert_eq!(json["hasAvatar"], false);
    assert!(json["avatarUrl"].is_null());

    let avatar_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/auth/lock-avatar")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(avatar_resp.status(), StatusCode::NOT_FOUND);

    // Malformed JSON / missing fields to /api/v1/auth/unlock must return normalized ApiError JSON + x-mio-protocol
    for bad_payload in ["{not-valid-json", "{}"] {
        let bad_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri("/api/v1/auth/unlock")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(bad_payload))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(bad_resp.status(), StatusCode::BAD_REQUEST);
        assert_eq!(bad_resp.headers().get("x-mio-protocol").unwrap(), "1");
        let ct = bad_resp
            .headers()
            .get(CONTENT_TYPE)
            .and_then(|v| v.to_str().ok())
            .unwrap_or("");
        assert!(ct.starts_with("application/json"), "got ct={ct}");
        let body_json: serde_json::Value = serde_json::from_slice(
            &bad_resp.into_body().collect().await.unwrap().to_bytes(),
        )
        .unwrap();
        assert_eq!(body_json["code"], "BAD_REQUEST");
        assert!(body_json["message"].is_string());
    }
}

#[tokio::test]
async fn narrowed_cors_allowlist_and_preflight_rules() {
    let db = MioDb::open_in_memory().unwrap();
    let kernel = AgentKernel::new(db);
    let state = Arc::new(AppState {
        node_id: "node-cors".to_string(),
        node_name: "CORS Node".to_string(),
        auth: ServerAuth::new("tok-cors"),
        kernel,
        event_bus: ServerEventBus::new(),
    });
    let app = build_router_with_web(
        state,
        WebRuntimeConfig {
            web_dir: None,
            web_password: None,
            hide_lock_profile: false,
        },
    );

    // 1. Env parser ignores wildcards, trims whitespace/trailing slashes, and lowercases
    assert_eq!(
        mio_server::parse_cors_allowed_origins(" * , https://App.Example.com/ , , http://10.0.0.5:5173/ "),
        vec![
            "https://app.example.com".to_string(),
            "http://10.0.0.5:5173".to_string(),
        ]
    );

    // 2. Reject untrusted / malformed / scheme-smuggled / port-mismatched / path-or-query origins
    for (evil_origin, host_hdr) in [
        ("https://evil.attacker.com", "127.0.0.1:8765"),
        ("https://localhost.evil.com", "127.0.0.1:8765"),
        ("http://127.0.0.1.evil.com", "127.0.0.1:8765"),
        ("http://localhost@evil.com", "127.0.0.1:8765"),
        ("null", "127.0.0.1:8765"),
        ("file:///etc/passwd", "127.0.0.1:8765"),
        ("tauri://localhost:1234", "127.0.0.1:8765"),
        ("https://mio.lan.example/path", "mio.lan.example"),
        ("https://mio.lan.example?a=1", "mio.lan.example"),
        ("https://mio.lan.example#frag", "mio.lan.example"),
        ("https://mio.lan.example:9999", "mio.lan.example:8765"),
        ("http://mio.lan.example:443", "mio.lan.example"),
        ("http://mio.lan.example", "mio.lan.example:443"),
        ("https://mio.lan.example", "mio.lan.example:80"),
    ] {
        let cors_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/api/v1/health")
                    .header("Origin", evil_origin)
                    .header("Host", host_hdr)
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(cors_resp.status(), StatusCode::OK);
        assert!(
            cors_resp.headers().get("access-control-allow-origin").is_none(),
            "untrusted origin must NOT get Access-Control-Allow-Origin: {evil_origin} (Host={host_hdr})"
        );
    }

    // 3. Allow loopback, Tauri shell, exact same-Host, and symmetric default-port same-Host
    for (allowed_origin, host_hdr) in [
        ("http://localhost:5173", "127.0.0.1:8765"),
        ("http://127.0.0.1:8765", "127.0.0.1:8765"),
        ("http://[::1]:8765", "127.0.0.1:8765"),
        ("tauri://localhost", "127.0.0.1:8765"),
        ("http://tauri.localhost", "127.0.0.1:8765"),
        ("https://mio.lan.example:8765", "mio.lan.example:8765"),
        ("https://mio.lan.example:443", "mio.lan.example"),
        ("https://mio.lan.example", "mio.lan.example:443"),
        ("http://mio.lan.example", "mio.lan.example:80"),
    ] {
        let cors_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/api/v1/health")
                    .header("Origin", allowed_origin)
                    .header("Host", host_hdr)
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(cors_resp.status(), StatusCode::OK);
        assert_eq!(
            cors_resp
                .headers()
                .get("access-control-allow-origin")
                .and_then(|v| v.to_str().ok()),
            Some(allowed_origin),
            "trusted origin must be echoed in Access-Control-Allow-Origin: {allowed_origin}"
        );
    }

    // 4. OPTIONS preflight: allowed origin receives ACAO + ACAM; evil origin receives neither
    let ok_preflight = app
        .clone()
        .oneshot(
            Request::builder()
                .method("OPTIONS")
                .uri("/api/v1/health")
                .header("Origin", "http://localhost:5173")
                .header("Host", "127.0.0.1:8765")
                .header("Access-Control-Request-Method", "POST")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(
        ok_preflight
            .headers()
            .get("access-control-allow-origin")
            .and_then(|v| v.to_str().ok()),
        Some("http://localhost:5173")
    );
    assert!(ok_preflight
        .headers()
        .get("access-control-allow-methods")
        .is_some());

    let bad_preflight = app
        .clone()
        .oneshot(
            Request::builder()
                .method("OPTIONS")
                .uri("/api/v1/health")
                .header("Origin", "https://evil.attacker.com")
                .header("Host", "127.0.0.1:8765")
                .header("Access-Control-Request-Method", "POST")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert!(bad_preflight
        .headers()
        .get("access-control-allow-origin")
        .is_none());

    // 5. Explicit allowlist + HTTPS reverse-proxy downgrade rejection
    let extra = mio_server::parse_cors_allowed_origins("https://trusted.example.com/, *");
    assert!(mio_server::is_cors_origin_allowed(
        "https://trusted.example.com",
        Some("127.0.0.1:8765"),
        false,
        &extra,
    ));
    assert!(!mio_server::is_cors_origin_allowed(
        "https://evil.example.com",
        Some("127.0.0.1:8765"),
        false,
        &extra,
    ));
    assert!(!mio_server::is_cors_origin_allowed(
        "http://mio.lan.example",
        Some("mio.lan.example"),
        true,
        &[],
    ));
    assert!(mio_server::is_cors_origin_allowed(
        "https://mio.lan.example",
        Some("mio.lan.example"),
        true,
        &[],
    ));
}
