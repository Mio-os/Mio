mod common;

use axum::body::Body;
use axum::http::{header, Request, StatusCode};
use base64::Engine;
use common::FreshServer;
use http_body_util::BodyExt;
use tower::ServiceExt;

#[tokio::test]
async fn multi_chunk_file_and_media_streaming_preserves_exact_bytes_ranges_and_etag() {
    let srv = FreshServer::open("stream_e2e");
    let app = srv.app.clone();
    let token = srv.token.clone();
    let kernel = &srv.state.kernel;

    // 300 KiB deterministic payload (> 4x 64 KiB stream chunks) with valid PNG header
    let mut payload = vec![0x89u8, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A];
    for i in 0..(300 * 1024 - 8) {
        payload.push(((i * 31 + 17) % 251) as u8);
    }

    // 1. Upload via /api/v1/media/upload and stream back via /api/v1/media/content (200 + 206 + 416 + 304)
    let upload_body = serde_json::json!({
        "base64": base64::engine::general_purpose::STANDARD.encode(&payload),
        "name": "big.png"
    });
    let up_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/media/upload")
                .header(header::AUTHORIZATION, format!("Bearer {token}"))
                .header(header::CONTENT_TYPE, "application/json")
                .body(Body::from(upload_body.to_string()))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(up_resp.status(), StatusCode::CREATED);
    let up_bytes = up_resp.into_body().collect().await.unwrap().to_bytes();
    let up_json: serde_json::Value = serde_json::from_slice(&up_bytes).unwrap();
    let media_ref = up_json["reference"].as_str().unwrap().to_string();

    // 200 OK full stream
    let full_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .uri(format!("/api/v1/media/content?ref={media_ref}"))
                .header(header::AUTHORIZATION, format!("Bearer {token}"))
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(full_resp.status(), StatusCode::OK);
    assert_eq!(
        full_resp.headers().get(header::CONTENT_TYPE).unwrap(),
        "image/png"
    );
    let etag = full_resp
        .headers()
        .get(header::ETAG)
        .unwrap()
        .to_str()
        .unwrap()
        .to_string();
    let full_bytes = full_resp.into_body().collect().await.unwrap().to_bytes();
    assert_eq!(full_bytes.as_ref(), payload.as_slice());

    // 304 Not Modified via If-None-Match
    let not_mod = app
        .clone()
        .oneshot(
            Request::builder()
                .uri(format!("/api/v1/media/content?ref={media_ref}"))
                .header(header::AUTHORIZATION, format!("Bearer {token}"))
                .header(header::IF_NONE_MATCH, &etag)
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(not_mod.status(), StatusCode::NOT_MODIFIED);

    // 206 Partial Content across chunk boundary (bytes 60000..=150000)
    let range_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .uri(format!("/api/v1/media/content?ref={media_ref}"))
                .header(header::AUTHORIZATION, format!("Bearer {token}"))
                .header(header::RANGE, "bytes=60000-150000")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(range_resp.status(), StatusCode::PARTIAL_CONTENT);
    let range_bytes = range_resp.into_body().collect().await.unwrap().to_bytes();
    assert_eq!(range_bytes.as_ref(), &payload[60000..=150000]);

    // 416 Invalid Range
    let bad_range = app
        .clone()
        .oneshot(
            Request::builder()
                .uri(format!("/api/v1/media/content?ref={media_ref}"))
                .header(header::AUTHORIZATION, format!("Bearer {token}"))
                .header(header::RANGE, "bytes=99999999-")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(bad_range.status(), StatusCode::RANGE_NOT_SATISFIABLE);

    // 2. Stream via /api/v1/containers/{id}/files/raw & /api/v1/files/raw
    let ctr = kernel.containers().create("stream-ctr").unwrap();
    std::fs::create_dir_all(kernel.data_dir().join("containers").join(&ctr.id).join("rootfs")).unwrap();
    let imported_rel = kernel
        .containers()
        .import_file(&ctr.id, "", "sample.bin", &payload)
        .unwrap();
    let abs_file = kernel
        .containers()
        .resolve_file(&ctr.id, &imported_rel)
        .unwrap();

    let we_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .uri(format!(
                    "/api/v1/containers/{}/files/raw?path={}",
                    ctr.id, imported_rel
                ))
                .header(header::AUTHORIZATION, format!("Bearer {token}"))
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(we_resp.status(), StatusCode::OK);
    let we_bytes = we_resp.into_body().collect().await.unwrap().to_bytes();
    assert_eq!(we_bytes.as_ref(), payload.as_slice());

    let encoded_abs: String = abs_file
        .to_string_lossy()
        .bytes()
        .map(|b| {
            if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~') {
                (b as char).to_string()
            } else {
                format!("%{b:02X}")
            }
        })
        .collect();
    let raw_range = app
        .oneshot(
            Request::builder()
                .uri(format!("/api/v1/files/raw?path={encoded_abs}"))
                .header(header::AUTHORIZATION, format!("Bearer {token}"))
                .header(header::RANGE, "bytes=1000-135000")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(raw_range.status(), StatusCode::PARTIAL_CONTENT);
    let raw_range_bytes = raw_range.into_body().collect().await.unwrap().to_bytes();
    assert_eq!(raw_range_bytes.as_ref(), &payload[1000..=135000]);

    let _ = std::fs::remove_dir_all(&srv.dir);
}
