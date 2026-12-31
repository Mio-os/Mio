pub mod assets;
pub mod automations;
pub mod containers;
pub mod core;
pub mod creation;
pub mod debug_harness;
pub mod files;
pub mod host_fs;
pub mod knowledge_memory;
pub mod mcp_runtime;
mod mcp_servers;
pub mod node_background;
pub mod observability;
pub mod ops;
pub mod ops_backup;
pub mod plugins;
pub mod runtime;
pub mod sessions;
pub mod sync;
pub mod workspace_assets;

/// 统一路由侧 Base64 有界异步解码：先在进入线程池前拒绝超长输入，再下沉 `spawn_blocking` 解码并二次核对解码后字节上限，
/// 杜绝超大 Base64 载荷在 Axum 异步工作线程同步占用 CPU 或引发 OOM。
pub(crate) async fn decode_base64_bounded(
    raw: String,
    max_decoded_bytes: usize,
    invalid_msg: &'static str,
) -> Result<Vec<u8>, (axum::http::StatusCode, String)> {
    use axum::http::StatusCode;
    use base64::Engine as _;

    let trimmed_len = raw.trim().len();
    let max_b64_len = (max_decoded_bytes / 3 + 1).saturating_mul(4).saturating_add(64);
    if trimmed_len > max_b64_len {
        return Err((
            StatusCode::BAD_REQUEST,
            format!("上传内容超出安全上限（最大 {} MiB）", (max_decoded_bytes / (1024 * 1024)).max(1)),
        ));
    }
    tokio::task::spawn_blocking(move || {
        base64::engine::general_purpose::STANDARD
            .decode(raw.trim())
            .map_err(|_| (StatusCode::BAD_REQUEST, invalid_msg.to_string()))
            .and_then(|bytes| {
                if bytes.len() > max_decoded_bytes {
                    Err((
                        StatusCode::BAD_REQUEST,
                        format!(
                            "上传内容超出安全上限（最大 {} MiB）",
                            (max_decoded_bytes / (1024 * 1024)).max(1)
                        ),
                    ))
                } else {
                    Ok(bytes)
                }
            })
    })
    .await
    .map_err(|e| (StatusCode::INTERNAL_SERVER_ERROR, e.to_string()))?
}

#[cfg(test)]
mod route_base64_tests {
    use super::*;
    use base64::Engine as _;

    #[tokio::test]
    async fn decode_base64_bounded_accepts_valid_and_rejects_oversized_or_malformed() {
        let ok = decode_base64_bounded(
            base64::engine::general_purpose::STANDARD.encode(b"hello"),
            16,
            "Invalid base64 payload",
        )
        .await
        .expect("valid base64 must decode");
        assert_eq!(ok, b"hello");

        let (status, msg) = decode_base64_bounded("A".repeat(128), 16, "Invalid base64 payload")
            .await
            .expect_err("oversized base64 must fail before decode");
        assert_eq!(status, axum::http::StatusCode::BAD_REQUEST);
        assert!(msg.contains("超出安全上限"), "got: {msg}");

        let (bad_status, bad_msg) =
            decode_base64_bounded("!!!not-b64!!!".to_string(), 16, "Invalid base64 payload")
                .await
                .expect_err("malformed base64 must fail");
        assert_eq!(bad_status, axum::http::StatusCode::BAD_REQUEST);
        assert_eq!(bad_msg, "Invalid base64 payload");
    }
}
