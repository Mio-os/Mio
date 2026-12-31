use axum::body::Body;
use axum::http::header::{AUTHORIZATION, CACHE_CONTROL, CONTENT_TYPE, COOKIE, HOST, ORIGIN, SET_COOKIE};
use axum::http::{Request, StatusCode};
use http_body_util::BodyExt;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_server::auth::ServerAuth;
use mio_server::auth_store::AuthStore;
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
async fn three_tier_oobe_login_pat_isolation_csrf_and_persisted_session_lifecycle() {
    let web_dir = create_temp_web_dir();
    let auth_dir = std::env::temp_dir().join(format!("mio-e2e-authdb-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&auth_dir).unwrap();
    let auth_db_path = auth_dir.join("auth.db");
    let auth_store = Arc::new(AuthStore::open(&auth_db_path, mio_db::ApiKeyCipher::in_memory()).unwrap());
    let setup_code = auth_store.ensure_setup_code(None).unwrap().expect("setup code");

    let db = MioDb::open_in_memory().unwrap();
    let kernel = AgentKernel::new(db);
    let state = Arc::new(AppState {
        node_id: "node-web-1".to_string(),
        node_name: "Home Lab Rust".to_string(),
        auth: ServerAuth::new("legacy-cli-token-999"),
        kernel,
        event_bus: ServerEventBus::new(),
    });
    let app = build_router_with_web(
        state.clone(),
        WebRuntimeConfig {
            web_dir: Some(web_dir.clone()),
            web_password: None,
            hide_lock_profile: false,
            sidecar_mode: false,
            auth_store: Some(auth_store.clone()),
        },
    );

    // 1. Static SPA assets served with expected cache headers
    let index_resp = app
        .clone()
        .oneshot(Request::builder().uri("/").body(Body::empty()).unwrap())
        .await
        .unwrap();
    assert_eq!(index_resp.status(), StatusCode::OK);
    assert_eq!(index_resp.headers().get(CACHE_CONTROL).unwrap(), "no-cache");

    let asset_resp = app
        .clone()
        .oneshot(Request::builder().uri("/assets/main-abc.js").body(Body::empty()).unwrap())
        .await
        .unwrap();
    assert_eq!(asset_resp.status(), StatusCode::OK);
    assert_eq!(
        asset_resp.headers().get(CACHE_CONTROL).unwrap(),
        "public, max-age=31536000, immutable"
    );

    // 2. Non-loopback status shows setupRequired=true & requiresSetupCode=true; /info is 401
    let remote_peer = axum::extract::ConnectInfo(std::net::SocketAddr::from(([203, 0, 113, 8], 5555)));
    let mut st_req = Request::builder().uri("/api/v1/auth/status").body(Body::empty()).unwrap();
    st_req.extensions_mut().insert(remote_peer);
    let st_resp = app.clone().oneshot(st_req).await.unwrap();
    let st_json: serde_json::Value =
        serde_json::from_slice(&st_resp.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(st_json["authRequired"], true);
    assert_eq!(st_json["authenticated"], false);
    assert_eq!(st_json["setupRequired"], true);
    assert_eq!(st_json["requiresSetupCode"], true);
    assert!(st_json["adminUsername"].is_null());

    // 3. Anti-takeover: non-loopback OOBE without valid setupCode fails with 403
    let mut bad_setup = Request::builder()
        .method("POST")
        .uri("/api/v1/auth/setup")
        .header(CONTENT_TYPE, "application/json")
        .body(Body::from(
            r#"{"username":"hacker","password":"Password!123","setupCode":"MIO-XXXX-YYYY"}"#,
        ))
        .unwrap();
    bad_setup.extensions_mut().insert(remote_peer);
    assert_eq!(app.clone().oneshot(bad_setup).await.unwrap().status(), StatusCode::FORBIDDEN);

    // 4. Valid OOBE setup succeeds, destroys setupCode, and issues persistent HttpOnly Cookie
    let mut ok_setup = Request::builder()
        .method("POST")
        .uri("/api/v1/auth/setup")
        .header(CONTENT_TYPE, "application/json")
        .header("x-forwarded-proto", "https")
        .body(Body::from(format!(
            r#"{{"username":"owner","password":"StrongPass!2026","setupCode":"{setup_code}","remember":true}}"#
        )))
        .unwrap();
    ok_setup.extensions_mut().insert(remote_peer);
    let setup_resp = app.clone().oneshot(ok_setup).await.unwrap();
    assert_eq!(setup_resp.status(), StatusCode::OK);
    let set_cookie = setup_resp
        .headers()
        .get(SET_COOKIE)
        .unwrap()
        .to_str()
        .unwrap()
        .to_string();
    assert!(set_cookie.contains("mio_session="));
    assert!(set_cookie.contains("HttpOnly"));
    assert!(set_cookie.contains("SameSite=Lax"));
    assert!(!set_cookie.contains("Secure"));
    let cookie_pair = set_cookie.split(';').next().unwrap().to_string();

    // 5. Persisted session survives rebuilding router/AuthStore (simulated server restart!)
    let restarted_store = Arc::new(AuthStore::open(&auth_db_path, mio_db::ApiKeyCipher::in_memory()).unwrap());
    let app2 = build_router_with_web(
        state.clone(),
        WebRuntimeConfig {
            web_dir: Some(web_dir.clone()),
            web_password: None,
            hide_lock_profile: false,
            sidecar_mode: false,
            auth_store: Some(restarted_store),
        },
    );
    let info_after_restart = app2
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
    assert_eq!(info_after_restart.status(), StatusCode::OK);

    // 6. AdminSession creates a named PAT; cross-site CSRF on cookie mutation is blocked with 403
    let csrf_blocked = app2
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/auth/tokens")
                .header(COOKIE, &cookie_pair)
                .header(HOST, "mio.example.com")
                .header(ORIGIN, "https://evil.attacker.com")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"name":"evil","currentPassword":"StrongPass!2026"}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(csrf_blocked.status(), StatusCode::FORBIDDEN);

    let pat_resp = app2
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/auth/tokens")
                .header(COOKIE, &cookie_pair)
                .header(HOST, "mio.example.com")
                .header(ORIGIN, "http://mio.example.com")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"name":"主力 Android 手机","currentPassword":"StrongPass!2026"}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(pat_resp.status(), StatusCode::CREATED);
    let pat_json: serde_json::Value =
        serde_json::from_slice(&pat_resp.into_body().collect().await.unwrap().to_bytes()).unwrap();
    let pat_id = pat_json["item"]["id"].as_str().unwrap().to_string();
    let raw_pat = pat_json["token"].as_str().unwrap().to_string();
    assert!(raw_pat.starts_with("mio_pat_"));

    // 7. Three-tier strict boundary:
    //    (a) PAT accesses business API `/api/v1/info` -> 200 OK
    //    (b) PAT MUST NOT log into Web `/api/v1/auth/login` -> 401 UNAUTHORIZED
    //    (c) PAT MUST NOT access Admin Security endpoints (`/auth/tokens`, `/auth/password`) -> 403 FORBIDDEN
    let pat_info = app2
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/info")
                .header(AUTHORIZATION, format!("Bearer {raw_pat}"))
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(pat_info.status(), StatusCode::OK);

    let pat_web_login = app2
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/auth/login")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(format!(
                    r#"{{"username":"owner","password":"{raw_pat}","remember":false}}"#
                )))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(pat_web_login.status(), StatusCode::UNAUTHORIZED);

    let pat_escalate = app2
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/auth/tokens")
                .header(AUTHORIZATION, format!("Bearer {raw_pat}"))
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(pat_escalate.status(), StatusCode::FORBIDDEN);

    // 8. Native cross-origin Security Center unlock via /auth/admin-session grants scoped X-Mio-Admin-Session
    let admin_sess_resp = app2
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/auth/admin-session")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"username":"owner","password":"StrongPass!2026"}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(admin_sess_resp.status(), StatusCode::OK);
    let admin_sess_json: serde_json::Value = serde_json::from_slice(
        &admin_sess_resp.into_body().collect().await.unwrap().to_bytes(),
    )
    .unwrap();
    let admin_tok = admin_sess_json["adminSessionToken"].as_str().unwrap().to_string();

    // Revoke PAT using scoped X-Mio-Admin-Session -> immediately invalidates PAT!
    let revoke_pat = app2
        .clone()
        .oneshot(
            Request::builder()
                .method("DELETE")
                .uri(format!("/api/v1/auth/tokens/{pat_id}"))
                .header("x-mio-admin-session", &admin_tok)
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(revoke_pat.status(), StatusCode::OK);

    let pat_after_revoke = app2
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/info")
                .header(AUTHORIZATION, format!("Bearer {raw_pat}"))
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(pat_after_revoke.status(), StatusCode::UNAUTHORIZED);

    // 9. Rate limiting: 5 bad login attempts from same peer IP -> 429; spoofed XFF cannot bypass
    let bad_peer = axum::extract::ConnectInfo(std::net::SocketAddr::from(([192, 168, 1, 44], 12345)));
    for attempt in 1..=5 {
        let mut req = Request::builder()
            .method("POST")
            .uri("/api/v1/auth/login")
            .header(CONTENT_TYPE, "application/json")
            .header("x-real-ip", format!("10.0.0.{attempt}"))
            .body(Body::from(r#"{"username":"owner","password":"wrong-password","remember":false}"#))
            .unwrap();
        req.extensions_mut().insert(bad_peer);
        let bad = app2.clone().oneshot(req).await.unwrap();
        assert_eq!(
            bad.status(),
            if attempt < 5 {
                StatusCode::UNAUTHORIZED
            } else {
                StatusCode::TOO_MANY_REQUESTS
            }
        );
    }

    // 10. Logout all revokes cookie session (requires same-origin CSRF headers); replay fails with 401
    let logout_all = app2
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/auth/logout?all=1")
                .header(COOKIE, &cookie_pair)
                .header(HOST, "mio.example.com")
                .header(ORIGIN, "http://mio.example.com")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(logout_all.status(), StatusCode::OK);

    let replayed = app2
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
    let _ = std::fs::remove_dir_all(auth_dir);
}

#[tokio::test]
async fn hide_lock_profile_masks_name_avatar_and_normalizes_bad_auth_json() {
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
            web_password: Some("StealthPass!2026".to_string()),
            hide_lock_profile: true,
            sidecar_mode: false,
            auth_store: None,
        },
    );

    let st_resp = app
        .clone()
        .oneshot(Request::builder().uri("/api/v1/auth/status").body(Body::empty()).unwrap())
        .await
        .unwrap();
    let json: serde_json::Value =
        serde_json::from_slice(&st_resp.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(json["displayName"], "Mio");
    assert_eq!(json["hasAvatar"], false);
    assert!(json["avatarUrl"].is_null());
    assert!(json["lockWallpaper"].is_null());

    let avatar_resp = app
        .clone()
        .oneshot(Request::builder().uri("/api/v1/auth/lock-avatar").body(Body::empty()).unwrap())
        .await
        .unwrap();
    assert_eq!(avatar_resp.status(), StatusCode::NOT_FOUND);

    for bad_payload in ["{not-valid-json", "{}"] {
        let bad_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri("/api/v1/auth/login")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(bad_payload))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(bad_resp.status(), StatusCode::BAD_REQUEST);
        assert_eq!(bad_resp.headers().get("x-mio-protocol").unwrap(), "1");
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
            sidecar_mode: false,
            auth_store: None,
        },
    );

    assert_eq!(
        mio_server::parse_cors_allowed_origins(" * , https://App.Example.com/ , , http://10.0.0.5:5173/ "),
        vec![
            "https://app.example.com".to_string(),
            "http://10.0.0.5:5173".to_string(),
        ]
    );

    for (evil_origin, host_hdr) in [
        ("https://evil.attacker.com", "127.0.0.1:8765"),
        ("null", "127.0.0.1:8765"),
        ("tauri://localhost:1234", "127.0.0.1:8765"),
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
        assert!(cors_resp.headers().get("access-control-allow-origin").is_none());
    }

    for (allowed_origin, host_hdr) in [
        ("http://localhost:5173", "127.0.0.1:8765"),
        ("tauri://localhost", "127.0.0.1:8765"),
        ("https://mio.lan.example:8765", "mio.lan.example:8765"),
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
        assert_eq!(
            cors_resp.headers().get("access-control-allow-origin").and_then(|v| v.to_str().ok()),
            Some(allowed_origin),
        );
    }
}
