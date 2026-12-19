use axum::http::header::CONTENT_TYPE;
use axum::http::StatusCode;
use axum::routing::{get, post};
use axum::{Json, Router};
use base64::Engine;
use mio_llm::multimodal::{
    comfy_poll_history_auth, generate_image, sniff_valid_image_mime, validate_generated_image_bytes,
};
use mio_llm::{LlmError, TracedHttpClient};
use mio_model::{Provider, ProviderKind, ProviderType};
use serde_json::json;
use tokio::net::TcpListener;

const TINY_PNG: &[u8] = &[
    0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, b'I', b'H', b'D',
    b'R',
];
const TINY_JPEG: &[u8] = &[0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, b'J', b'F', b'I', b'F'];
const TINY_GIF87: &[u8] = b"GIF87a\x01\x00\x01\x00";
const TINY_GIF89: &[u8] = b"GIF89a\x01\x00\x01\x00";
const TINY_WEBP: &[u8] = b"RIFF\x18\x00\x00\x00WEBPVP8 ";
const TINY_AVIF: &[u8] = &[
    0x00, 0x00, 0x00, 0x1C, b'f', b't', b'y', b'p', b'a', b'v', b'i', b'f', 0x00, 0x00, 0x00, 0x00,
];
const TINY_HEIC: &[u8] = &[
    0x00, 0x00, 0x00, 0x18, b'f', b't', b'y', b'p', b'h', b'e', b'i', b'c', 0x00, 0x00, 0x00, 0x00,
];

fn sample_bmp_bytes() -> Vec<u8> {
    let mut bmp = vec![0u8; 58];
    bmp[0] = b'B';
    bmp[1] = b'M';
    bmp[2..6].copy_from_slice(&(58u32).to_le_bytes()); // file size
    bmp[10..14].copy_from_slice(&(54u32).to_le_bytes()); // pixel offset
    bmp[14..18].copy_from_slice(&(40u32).to_le_bytes()); // BITMAPINFOHEADER size
    bmp
}

fn make_provider(provider_type: ProviderType, base_url: &str) -> Provider {
    Provider {
        id: "p-img-val".into(),
        name: "MockImg".into(),
        provider_type,
        base_url: base_url.into(),
        api_key: "sk-test".into(),
        path: String::new(),
        enabled: true,
        kind: ProviderKind::Model,
        thinking_passback: false,
        protocol_config: String::new(),
    }
}

#[test]
fn sniff_valid_image_mime_accepts_genuine_headers_and_rejects_corrupt_payloads() {
    // 正例：全部合法图片魔数
    assert_eq!(sniff_valid_image_mime(TINY_PNG), Some("image/png"));
    assert_eq!(sniff_valid_image_mime(TINY_JPEG), Some("image/jpeg"));
    assert_eq!(sniff_valid_image_mime(TINY_GIF87), Some("image/gif"));
    assert_eq!(sniff_valid_image_mime(TINY_GIF89), Some("image/gif"));
    assert_eq!(sniff_valid_image_mime(TINY_WEBP), Some("image/webp"));
    assert_eq!(sniff_valid_image_mime(&sample_bmp_bytes()), Some("image/bmp"));
    assert_eq!(sniff_valid_image_mime(TINY_AVIF), Some("image/avif"));
    assert_eq!(sniff_valid_image_mime(TINY_HEIC), Some("image/heic"));
    assert_eq!(validate_generated_image_bytes(TINY_PNG).unwrap(), "image/png");

    // 反例：损坏文本、空字节、伪装成 200 的 HTML 错误页、截断魔数、伪 BM 文本、音视频容器
    let bad_samples: &[&[u8]] = &[
        b"",
        b"NOT_A_REAL_PNG_CORRUPT_BYTES",
        b"<html><body>502 Bad Gateway</body></html>",
        b"{\"error\":{\"message\":\"upstream boom\"}}",
        &[0x89, 0x50, 0x4E, 0x47], // 仅 4 字节截断 PNG 头
        b"BM_NOT_A_BMP_JUST_PLAIN_TEXT_CONTENT_1234567890",
        b"RIFF\x24\x00\x00\x00WAVEfmt ",
        &[0x00, 0x00, 0x00, 0x18, b'f', b't', b'y', b'p', b'i', b's', b'o', b'm'],
    ];
    for sample in bad_samples {
        assert_eq!(
            sniff_valid_image_mime(sample),
            None,
            "corrupt/non-image sample must be rejected: {:?}",
            String::from_utf8_lossy(sample)
        );
        let err = validate_generated_image_bytes(sample).unwrap_err();
        match err {
            LlmError::Protocol(msg) => {
                assert!(
                    msg.contains("上游返回的图片数据损坏或格式不受支持"),
                    "unexpected error message: {msg}"
                );
            }
            other => panic!("expected LlmError::Protocol, got {other:?}"),
        }
    }
}

#[tokio::test]
async fn generate_image_rejects_corrupt_b64_and_html_url_and_accepts_valid_images() {
    let corrupt_b64 =
        base64::engine::general_purpose::STANDARD.encode(b"NOT_A_REAL_PNG_CORRUPT_BYTES");

    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let base = format!("http://{addr}");
    let base_for_html = base.clone();
    let base_for_jpg = base.clone();

    let app = Router::new()
        .route(
            "/corrupt-b64/v1/images/generations",
            post(move || {
                let b64 = corrupt_b64.clone();
                async move { Json(json!({ "data": [{ "b64_json": b64 }] })) }
            }),
        )
        .route(
            "/empty-b64/v1/images/generations",
            post(|| async { Json(json!({ "data": [{ "b64_json": "" }] })) }),
        )
        .route(
            "/html-url/v1/images/generations",
            post(move || {
                let b = base_for_html.clone();
                async move { Json(json!({ "data": [{ "url": format!("{b}/dl/fake.png") }] })) }
            }),
        )
        .route(
            "/dl/fake.png",
            get(|| async {
                (
                    [(CONTENT_TYPE, "image/png")],
                    b"<html>502 Bad Gateway</html>".to_vec(),
                )
            }),
        )
        .route(
            "/valid-url/v1/images/generations",
            post(move || {
                let b = base_for_jpg.clone();
                async move { Json(json!({ "data": [{ "url": format!("{b}/dl/real.bin") }] })) }
            }),
        )
        .route(
            "/dl/real.bin",
            get(|| async { ([(CONTENT_TYPE, "application/octet-stream")], TINY_JPEG.to_vec()) }),
        )
        .route(
            "/gemini-corrupt/v1beta/models/imagen-3:predict",
            post(|| async {
                let bad =
                    base64::engine::general_purpose::STANDARD.encode(b"NOT_A_REAL_PNG_CORRUPT_BYTES");
                Json(json!({
                    "predictions": [{ "bytesBase64Encoded": bad, "mimeType": "image/png" }]
                }))
            }),
        )
        .route(
            "/gemini-ok/v1beta/models/imagen-3:predict",
            post(|| async {
                let ok = base64::engine::general_purpose::STANDARD.encode(TINY_WEBP);
                Json(json!({
                    "predictions": [{ "bytesBase64Encoded": ok, "mimeType": "image/png" }]
                }))
            }),
        );

    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });

    let http = TracedHttpClient::from_client(
        reqwest::Client::builder().no_proxy().build().unwrap(),
    );

    // 1. OpenAI corrupt b64_json 必须返回 LlmError::Protocol 拒收
    let p_corrupt = make_provider(ProviderType::OpenAI, &format!("{base}/corrupt-b64/v1"));
    let err = generate_image(&http, &p_corrupt, "gpt-image-1", "cat", None, 1)
        .await
        .unwrap_err();
    assert!(matches!(err, LlmError::Protocol(ref m) if m.contains("图片数据损坏或格式不受支持")));

    // 2. OpenAI empty b64_json 必须拒收
    let p_empty = make_provider(ProviderType::OpenAI, &format!("{base}/empty-b64/v1"));
    let err = generate_image(&http, &p_empty, "gpt-image-1", "cat", None, 1)
        .await
        .unwrap_err();
    assert!(matches!(err, LlmError::Protocol(ref m) if m.contains("图片数据损坏或格式不受支持")));

    // 3. OpenAI url 返回 HTTP 200 + 伪造 Content-Type: image/png 但正文是 HTML 错误页 -> 必须拒收
    let p_html = make_provider(ProviderType::OpenAI, &format!("{base}/html-url/v1"));
    let err = generate_image(&http, &p_html, "dall-e-3", "cat", None, 1)
        .await
        .unwrap_err();
    assert!(matches!(err, LlmError::Protocol(ref m) if m.contains("图片数据损坏或格式不受支持")));

    // 4. OpenAI url 返回合法 JPEG（即使响应头为 octet-stream）-> 通过并按魔数定为 image/jpeg
    let p_ok_url = make_provider(ProviderType::OpenAI, &format!("{base}/valid-url/v1"));
    let imgs = generate_image(&http, &p_ok_url, "dall-e-3", "cat", None, 1)
        .await
        .expect("valid downloaded JPEG must succeed");
    assert_eq!(imgs.len(), 1);
    assert_eq!(imgs[0].mime, "image/jpeg");
    assert_eq!(imgs[0].bytes, TINY_JPEG);

    // 5. Gemini corrupt bytes 即使带 mimeType: image/png -> 必须拒收
    let p_gem_bad = make_provider(ProviderType::Google, &format!("{base}/gemini-corrupt/v1beta"));
    let err = generate_image(&http, &p_gem_bad, "imagen-3", "cat", None, 1)
        .await
        .unwrap_err();
    assert!(matches!(err, LlmError::Protocol(ref m) if m.contains("图片数据损坏或格式不受支持")));

    // 6. Gemini 合法 WebP -> 通过并按魔数修正 MIME 为 image/webp
    let p_gem_ok = make_provider(ProviderType::Google, &format!("{base}/gemini-ok/v1beta"));
    let imgs = generate_image(&http, &p_gem_ok, "imagen-3", "cat", None, 1)
        .await
        .expect("valid Gemini WebP must succeed");
    assert_eq!(imgs.len(), 1);
    assert_eq!(imgs[0].mime, "image/webp");
}

#[tokio::test]
async fn comfy_poll_rejects_corrupt_view_bytes_and_classifies_avif_as_image() {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let base = format!("http://{addr}");

    let app = Router::new()
        .route(
            "/bad/history/job-bad",
            get(|| async {
                Json(json!({
                    "job-bad": {
                        "status": { "status_str": "success", "completed": true },
                        "outputs": { "9": { "images": [{ "filename": "out.png", "subfolder": "", "type": "output" }] } }
                    }
                }))
            }),
        )
        .route(
            "/bad/view",
            get(|| async {
                (
                    StatusCode::OK,
                    [(CONTENT_TYPE, "image/png")],
                    b"<html>502</html>".to_vec(),
                )
            }),
        )
        .route(
            "/avif/history/job-avif",
            get(|| async {
                Json(json!({
                    "job-avif": {
                        "status": { "status_str": "success", "completed": true },
                        "outputs": { "9": { "images": [{ "filename": "out.avif", "subfolder": "", "type": "output" }] } }
                    }
                }))
            }),
        )
        .route(
            "/avif/view",
            get(|| async { (StatusCode::OK, TINY_AVIF.to_vec()) }),
        );

    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });

    let http = TracedHttpClient::from_client(
        reqwest::Client::builder().no_proxy().build().unwrap(),
    );

    let err = comfy_poll_history_auth(&http, &format!("{base}/bad"), None, "job-bad")
        .await
        .unwrap_err();
    assert!(matches!(err, LlmError::Protocol(ref m) if m.contains("图片数据损坏或格式不受支持")));

    let ok = comfy_poll_history_auth(&http, &format!("{base}/avif"), None, "job-avif")
        .await
        .expect("valid ComfyUI AVIF output must succeed");
    assert!(ok.done && !ok.failed);
    assert_eq!(ok.images.len(), 1);
    assert_eq!(ok.images[0].mime, "image/avif");
}
