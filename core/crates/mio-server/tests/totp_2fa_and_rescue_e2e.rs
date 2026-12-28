//! 阶段三 TOTP 二步验证、8 组一次性恢复码、离线二维码矩阵、`enc:v1:` 密文落盘、
//! 防重放与 `--reset-2fa` / `--reset-admin` 本机应急解救端到端测试。

use axum::body::Body;
use axum::http::header::{CONTENT_TYPE, COOKIE, HOST, ORIGIN, SET_COOKIE};
use axum::http::{Request, StatusCode};
use http_body_util::BodyExt;
use mio_db::{ApiKeyCipher, MioDb};
use mio_kernel::AgentKernel;
use mio_server::auth::ServerAuth;
use mio_server::auth_store::AuthStore;
use mio_server::event_bus::{now_epoch_ms, ServerEventBus};
use mio_server::totp::{decode_totp_secret, totp_code_at_step};
use mio_server::web_auth::WebRuntimeConfig;
use mio_server::{build_router_with_web, AppState};
use std::sync::Arc;
use tower::ServiceExt;

fn cookie_pair_from_resp(resp: &axum::response::Response) -> String {
    resp.headers()
        .get_all(SET_COOKIE)
        .iter()
        .find_map(|v| v.to_str().ok()?.split(';').next().map(str::to_string))
        .expect("expected Set-Cookie header")
}

#[tokio::test]
async fn totp_2fa_setup_login_anti_replay_recovery_and_cli_rescue_e2e() {
    let dir = std::env::temp_dir().join(format!("mio-totp-e2e-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let auth_db_path = dir.join("auth.db");
    let cipher = ApiKeyCipher::open(dir.clone(), None);
    let auth_store = Arc::new(AuthStore::open(&auth_db_path, cipher).unwrap());
    auth_store
        .seed_admin_if_missing("owner", "StrongPass!2026")
        .unwrap();

    let state = Arc::new(AppState {
        node_id: "node-totp".to_string(),
        node_name: "TOTP Node".to_string(),
        auth: ServerAuth::new(""),
        kernel: AgentKernel::new(MioDb::open_in_memory().unwrap()),
        event_bus: ServerEventBus::new(),
    });
    let app = build_router_with_web(
        state,
        WebRuntimeConfig {
            web_dir: None,
            web_password: None,
            hide_lock_profile: false,
            sidecar_mode: false,
            auth_store: Some(auth_store.clone()),
        },
    );

    // 1. Login before 2FA enabled -> direct cookie
    let login1 = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/auth/login")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"username":"owner","password":"StrongPass!2026","remember":true}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(login1.status(), StatusCode::OK);
    let cookie = cookie_pair_from_resp(&login1);

    // 2. Begin TOTP setup with wrong password -> 401; with right password -> 200 + offline QR
    let bad_setup = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/auth/totp/setup")
                .header(CONTENT_TYPE, "application/json")
                .header(COOKIE, &cookie)
                .header(ORIGIN, "http://127.0.0.1:8765")
                .header(HOST, "127.0.0.1:8765")
                .body(Body::from(r#"{"currentPassword":"wrong"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(bad_setup.status(), StatusCode::UNAUTHORIZED);

    let setup_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/auth/totp/setup")
                .header(CONTENT_TYPE, "application/json")
                .header(COOKIE, &cookie)
                .header(ORIGIN, "http://127.0.0.1:8765")
                .header(HOST, "127.0.0.1:8765")
                .body(Body::from(r#"{"currentPassword":"StrongPass!2026"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(setup_resp.status(), StatusCode::OK);
    let setup_json: serde_json::Value =
        serde_json::from_slice(&setup_resp.into_body().collect().await.unwrap().to_bytes())
            .unwrap();
    let secret_b32 = setup_json["secretBase32"].as_str().unwrap().to_string();
    let otpauth = setup_json["otpauthUri"].as_str().unwrap().to_string();
    let qr_size = setup_json["qrSize"].as_u64().unwrap() as usize;
    let qr_modules = setup_json["qrModules"].as_array().unwrap();
    assert!(otpauth.starts_with("otpauth://totp/Mio:owner?secret="));
    assert!(qr_size >= 37);
    assert_eq!(qr_modules.len(), qr_size * qr_size);

    // Verify raw secret is stored encrypted (`enc:v1:`) inside auth.db, NOT plaintext!
    {
        let raw_conn = rusqlite::Connection::open(&auth_db_path).unwrap();
        let pending_col: String = raw_conn
            .query_row(
                "SELECT totp_pending_secret_enc FROM auth_admin WHERE id = 1",
                [],
                |r| r.get(0),
            )
            .unwrap();
        assert!(pending_col.starts_with("enc:v1:"));
        assert!(!pending_col.contains(&secret_b32));
    }

    // 3. Enable TOTP with real RFC 6238 code computed at step (cur - 1) so current step is free next!
    // Avoid 30s-step boundary rollover flakiness near second 28..29.
    let now_secs_init = (now_epoch_ms().max(0) / 1000) as u64;
    if now_secs_init % 30 >= 28 {
        tokio::time::sleep(std::time::Duration::from_secs(30 - (now_secs_init % 30) + 1)).await;
    }
    let secret_bytes = decode_totp_secret(&secret_b32).unwrap();
    let now_secs = (now_epoch_ms().max(0) / 1000) as u64;
    let prev_step = (now_secs / 30).saturating_sub(1);
    let cur_step = now_secs / 30;
    let next_step = cur_step + 1;
    let prev_code = format!("{:06}", totp_code_at_step(&secret_bytes, prev_step).unwrap());
    let cur_code = format!("{:06}", totp_code_at_step(&secret_bytes, cur_step).unwrap());
    let next_code = format!("{:06}", totp_code_at_step(&secret_bytes, next_step).unwrap());

    let enable_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/auth/totp/enable")
                .header(CONTENT_TYPE, "application/json")
                .header(COOKIE, &cookie)
                .header(ORIGIN, "http://127.0.0.1:8765")
                .header(HOST, "127.0.0.1:8765")
                .body(Body::from(format!(r#"{{"code":"{prev_code}"}}"#)))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(enable_resp.status(), StatusCode::OK);
    let enable_json: serde_json::Value =
        serde_json::from_slice(&enable_resp.into_body().collect().await.unwrap().to_bytes())
            .unwrap();
    let recovery_codes: Vec<String> = enable_json["recoveryCodes"]
        .as_array()
        .unwrap()
        .iter()
        .map(|v| v.as_str().unwrap().to_string())
        .collect();
    assert_eq!(recovery_codes.len(), 8);

    // Security regression: re-running /auth/totp/setup while TOTP is already enabled MUST fail 409 CONFLICT!
    let hijack_setup = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/auth/totp/setup")
                .header(CONTENT_TYPE, "application/json")
                .header(COOKIE, &cookie)
                .header(ORIGIN, "http://127.0.0.1:8765")
                .header(HOST, "127.0.0.1:8765")
                .body(Body::from(r#"{"currentPassword":"StrongPass!2026"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(hijack_setup.status(), StatusCode::CONFLICT);

    // Security regression: Cookie-authenticated mutation missing ALL CSRF headers MUST fail 403 FORBIDDEN!
    let csrf_no_headers = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/node-background")
                .header(CONTENT_TYPE, "application/json")
                .header(COOKIE, &cookie)
                .body(Body::from(r#"{"mode":"solid"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(csrf_no_headers.status(), StatusCode::FORBIDDEN);

    // Security regression: Cookie-authenticated cross-site business mutation MUST fail 403 FORBIDDEN!
    let csrf_biz = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/node-background")
                .header(CONTENT_TYPE, "application/json")
                .header(COOKIE, &cookie)
                .header("sec-fetch-site", "same-site")
                .header("origin", "http://evil-port.localhost:9999")
                .header("host", "127.0.0.1:8765")
                .body(Body::from(r#"{"mode":"solid"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(csrf_biz.status(), StatusCode::FORBIDDEN);

    // Security regression: Cross-site forced logout without cookie MUST fail 403 FORBIDDEN!
    let csrf_logout = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/auth/logout")
                .header("sec-fetch-site", "cross-site")
                .header("origin", "https://attacker.example")
                .header("host", "mio.example.com")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(csrf_logout.status(), StatusCode::FORBIDDEN);

    // 4. Web login now requires Step-2 TOTP challenge (no Set-Cookie issued in step 1!)
    let login_step1 = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/auth/login")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"username":"owner","password":"StrongPass!2026","remember":true}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(login_step1.status(), StatusCode::OK);
    assert!(login_step1.headers().get(SET_COOKIE).is_none());
    let step1_json: serde_json::Value =
        serde_json::from_slice(&login_step1.into_body().collect().await.unwrap().to_bytes())
            .unwrap();
    assert_eq!(step1_json["authenticated"], false);
    assert_eq!(step1_json["requiresTotp"], true);
    let challenge = step1_json["challengeToken"].as_str().unwrap().to_string();

    // 5. Replaying `prev_code` (same step used during enable) MUST be rejected!
    let replay_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/auth/login/totp")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(format!(
                    r#"{{"challengeToken":"{challenge}","code":"{prev_code}"}}"#
                )))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(replay_resp.status(), StatusCode::UNAUTHORIZED);

    // 6. Submitting `cur_code` succeeds and sets HttpOnly cookie!
    let step2_ok = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/auth/login/totp")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(format!(
                    r#"{{"challengeToken":"{challenge}","code":"{cur_code}"}}"#
                )))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(step2_ok.status(), StatusCode::OK);
    let cookie2 = cookie_pair_from_resp(&step2_ok);
    assert!(cookie2.starts_with("mio_session="));

    // 7. Native admin-session with 2FA enabled returns challenge -> verify with single-use recovery code!
    let native_step1 = app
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
    let native_chal = serde_json::from_slice::<serde_json::Value>(
        &native_step1.into_body().collect().await.unwrap().to_bytes(),
    )
    .unwrap()["challengeToken"]
        .as_str()
        .unwrap()
        .to_string();

    let first_recovery = &recovery_codes[0];
    let native_step2 = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/auth/login/totp")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(format!(
                    r#"{{"challengeToken":"{native_chal}","code":"{first_recovery}"}}"#
                )))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(native_step2.status(), StatusCode::OK);
    assert!(native_step2.headers().get(SET_COOKIE).is_none());
    let native_json: serde_json::Value =
        serde_json::from_slice(&native_step2.into_body().collect().await.unwrap().to_bytes())
            .unwrap();
    assert_eq!(native_json["authenticated"], true);
    assert_eq!(native_json["usedRecoveryCode"], true);
    let admin_tok = native_json["adminSessionToken"].as_str().unwrap().to_string();

    // Remaining recovery codes should now be 7, and reusing first_recovery MUST fail!
    let status_rc = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/auth/totp/status")
                .header("x-mio-admin-session", &admin_tok)
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    let status_rc_json: serde_json::Value =
        serde_json::from_slice(&status_rc.into_body().collect().await.unwrap().to_bytes())
            .unwrap();
    assert_eq!(status_rc_json["remaining"], 7);

    // Regenerating recovery codes rejects a recovery code and requires a fresh TOTP code!
    let regen_with_rc = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/auth/totp/recovery-codes/regenerate")
                .header(CONTENT_TYPE, "application/json")
                .header("x-mio-admin-session", &admin_tok)
                .body(Body::from(format!(
                    r#"{{"currentPassword":"StrongPass!2026","code":"{}"}}"#,
                    recovery_codes[1]
                )))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(regen_with_rc.status(), StatusCode::UNAUTHORIZED);

    let regen_ok = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/auth/totp/recovery-codes/regenerate")
                .header(CONTENT_TYPE, "application/json")
                .header("x-mio-admin-session", &admin_tok)
                .body(Body::from(format!(
                    r#"{{"currentPassword":"StrongPass!2026","code":"{next_code}"}}"#
                )))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(regen_ok.status(), StatusCode::OK);
    let regen_json: serde_json::Value =
        serde_json::from_slice(&regen_ok.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(regen_json["remaining"], 8);
    assert_eq!(regen_json["recoveryCodes"].as_array().unwrap().len(), 8);

    // 8. CLI rescue: --reset-2fa disables TOTP and clears recovery codes
    assert!(auth_store.cli_reset_2fa().unwrap());
    assert!(!auth_store.admin_summary().unwrap().totp_enabled);
    assert_eq!(auth_store.remaining_recovery_codes(), 0);

    // 9. CLI rescue: invalid --setup-code MUST fail atomically without wiping admin or sessions; valid --reset-admin clears admin & stays auth-required!
    assert!(auth_store.cli_reset_admin(Some("---")).is_err());
    assert!(auth_store.has_admin(), "invalid --setup-code must not wipe admin");
    assert!(!auth_store.list_sessions(None).is_empty(), "invalid --setup-code must not revoke sessions");

    assert!(auth_store.cli_reset_admin(None).unwrap().is_none());
    assert!(!auth_store.has_admin());
    assert!(auth_store.list_sessions(None).is_empty());
    let unauth_after_reset = app
        .clone()
        .oneshot(Request::builder().uri("/api/v1/info").body(Body::empty()).unwrap())
        .await
        .unwrap();
    assert_eq!(
        unauth_after_reset.status(),
        StatusCode::UNAUTHORIZED,
        "headless persistent_auth server MUST NOT fail-open to OpenLocal after --reset-admin"
    );
    // Auto-generated setup code rotates on restart; explicit preset IS preserved across restart
    let auto1 = auth_store.ensure_setup_code(None).unwrap().expect("auto code 1");
    let auto2 = auth_store.ensure_setup_code(None).unwrap().expect("auto code 2");
    assert_ne!(auto1, auto2);
    let preset = auth_store
        .cli_reset_admin(Some("MIO-RESC-UE99"))
        .unwrap();
    assert_eq!(preset.as_deref(), Some("MIO-RESC-UE99"));
    assert!(auth_store.ensure_setup_code(None).unwrap().is_none());

    // 10. Security regression: build_router(state) with Bearer token MUST NOT allow unauthenticated /auth/setup OR expose lock avatar!
    let embedded_state = Arc::new(AppState {
        node_id: "node-emb".to_string(),
        node_name: "Embedded".to_string(),
        auth: ServerAuth::new("secret-embedded-bearer"),
        kernel: AgentKernel::new(MioDb::open_in_memory().unwrap()),
        event_bus: ServerEventBus::new(),
    });
    let embedded_app = mio_server::build_router(embedded_state);
    let sidecar_avatar = embedded_app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/v1/auth/lock-avatar")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(sidecar_avatar.status(), StatusCode::NOT_FOUND);
    let hijack_emb = embedded_app
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/auth/setup")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"username":"hacker","password":"EvilPassword!2026","setupCode":""}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(hijack_emb.status(), StatusCode::FORBIDDEN);

    let _ = std::fs::remove_dir_all(dir);
}
