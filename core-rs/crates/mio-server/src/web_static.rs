use axum::body::Body;
use axum::extract::State;
use axum::http::header::{CACHE_CONTROL, CONTENT_TYPE};
use axum::http::{HeaderValue, Method, Request, StatusCode};
use axum::response::{IntoResponse, Response};
use std::path::{Component, Path, PathBuf};
use std::sync::Arc;

/// 外置 Web UI 静态资源根目录（启动时完成规范化，运行时零路径穿越风险）。
#[derive(Clone)]
pub struct StaticWebDir {
    root: Arc<PathBuf>,
}

impl StaticWebDir {
    pub fn new(dir: &Path) -> Option<Self> {
        let canonical = std::fs::canonicalize(dir).ok()?;
        if !canonical.is_dir() || !canonical.join("index.html").is_file() {
            return None;
        }
        Some(Self {
            root: Arc::new(canonical),
        })
    }

    pub fn root(&self) -> &Path {
        self.root.as_path()
    }
}

/// 挂载于根路径的外部静态 Web UI 兜底处理器：
/// - 放行已命中的静态文件（Vite hashed `/assets/*` 强缓存，`index.html`/manifest 禁止强缓存以支持热替换）；
/// - 任何非 `/api/` 且无缺失文件扩展名的前端路由自动回退 `index.html`；
/// - 严格拦截 `..`、反斜杠与越界符号链接，防止目录穿越。
pub async fn serve_web_fallback(State(web_dir): State<StaticWebDir>, req: Request<Body>) -> Response {
    let method = req.method().clone();
    if method != Method::GET && method != Method::HEAD {
        return StatusCode::METHOD_NOT_ALLOWED.into_response();
    }

    let raw_path = req.uri().path();
    if raw_path == "/api" || raw_path.starts_with("/api/") {
        return StatusCode::NOT_FOUND.into_response();
    }

    let trimmed = raw_path.trim_start_matches('/');
    if !trimmed.is_empty() {
        if let Some(rel) = sanitize_relative_path(trimmed) {
            let candidate = web_dir.root().join(&rel);
            if let Ok(canonical) = tokio::fs::canonicalize(&candidate).await {
                if canonical.starts_with(web_dir.root())
                    && tokio::fs::metadata(&canonical)
                        .await
                        .map(|m| m.is_file())
                        .unwrap_or(false)
                {
                    let is_immutable_asset = trimmed.starts_with("assets/");
                    return respond_file(&canonical, method == Method::HEAD, is_immutable_asset)
                        .await;
                }
            }
            // 显式请求了带扩展名的静态资源（如缺失的 .js/.css/.png）时直接 404，避免把 HTML 当 JS 返回
            if rel.extension().is_some() {
                return StatusCode::NOT_FOUND.into_response();
            }
        } else {
            return StatusCode::BAD_REQUEST.into_response();
        }
    }

    let index_path = web_dir.root().join("index.html");
    respond_file(&index_path, method == Method::HEAD, false).await
}

fn sanitize_relative_path(raw: &str) -> Option<PathBuf> {
    if raw.contains('\\') || raw.contains('\0') {
        return None;
    }
    let mut out = PathBuf::new();
    for segment in raw.split('/') {
        if segment.is_empty() {
            continue;
        }
        let decoded = percent_decode(segment)?;
        if decoded.contains('/') || decoded.contains('\\') || decoded.contains('\0') {
            return None;
        }
        let p = Path::new(&decoded);
        let mut comps = p.components();
        match (comps.next(), comps.next()) {
            (Some(Component::Normal(os)), None) => out.push(os),
            _ => return None,
        }
    }
    Some(out)
}

fn percent_decode(input: &str) -> Option<String> {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' {
            if i + 2 >= bytes.len() {
                return None;
            }
            let hi = (bytes[i + 1] as char).to_digit(16)?;
            let lo = (bytes[i + 2] as char).to_digit(16)?;
            out.push(((hi << 4) | lo) as u8);
            i += 3;
        } else {
            out.push(bytes[i]);
            i += 1;
        }
    }
    String::from_utf8(out).ok()
}

async fn respond_file(path: &Path, head_only: bool, immutable: bool) -> Response {
    let bytes = match tokio::fs::read(path).await {
        Ok(b) => b,
        Err(_) => return StatusCode::NOT_FOUND.into_response(),
    };
    let mime = mime_for_path(path);
    let cache = if immutable {
        "public, max-age=31536000, immutable"
    } else {
        "no-cache"
    };
    let body = if head_only {
        Body::empty()
    } else {
        Body::from(bytes)
    };
    let mut resp = Response::builder()
        .status(StatusCode::OK)
        .header(CONTENT_TYPE, HeaderValue::from_static(mime))
        .header(CACHE_CONTROL, HeaderValue::from_static(cache))
        .body(body)
        .unwrap();
    // 禁止浏览器 MIME 嗅探
    resp.headers_mut().insert(
        axum::http::header::X_CONTENT_TYPE_OPTIONS,
        HeaderValue::from_static("nosniff"),
    );
    resp
}

fn mime_for_path(path: &Path) -> &'static str {
    match path
        .extension()
        .and_then(|e| e.to_str())
        .map(|s| s.to_ascii_lowercase())
        .as_deref()
    {
        Some("html") | Some("htm") => "text/html; charset=utf-8",
        Some("js") | Some("mjs") => "application/javascript; charset=utf-8",
        Some("css") => "text/css; charset=utf-8",
        Some("json") => "application/json; charset=utf-8",
        Some("webmanifest") => "application/manifest+json; charset=utf-8",
        Some("svg") => "image/svg+xml",
        Some("png") => "image/png",
        Some("jpg") | Some("jpeg") => "image/jpeg",
        Some("webp") => "image/webp",
        Some("gif") => "image/gif",
        Some("ico") => "image/x-icon",
        Some("woff2") => "font/woff2",
        Some("woff") => "font/woff",
        Some("ttf") => "font/ttf",
        Some("wasm") => "application/wasm",
        Some("txt") => "text/plain; charset=utf-8",
        _ => "application/octet-stream",
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::Router;
    use http_body_util::BodyExt;
    use tower::ServiceExt;

    #[tokio::test]
    async fn serves_index_assets_spa_fallback_and_blocks_traversal() {
        let dir = std::env::temp_dir().join(format!("mio-web-static-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(dir.join("assets")).unwrap();
        std::fs::write(dir.join("index.html"), "<!doctype html><h1>Mio Web</h1>").unwrap();
        std::fs::write(dir.join("assets").join("app-123.js"), "console.log('mio');").unwrap();

        let web_dir = StaticWebDir::new(&dir).unwrap();
        let app = Router::new().fallback(serve_web_fallback).with_state(web_dir);

        // 1. Root serves index.html with no-cache
        let root = app
            .clone()
            .oneshot(Request::builder().uri("/").body(Body::empty()).unwrap())
            .await
            .unwrap();
        assert_eq!(root.status(), StatusCode::OK);
        assert_eq!(root.headers().get(CACHE_CONTROL).unwrap(), "no-cache");
        let root_body = root.into_body().collect().await.unwrap().to_bytes();
        assert!(String::from_utf8_lossy(&root_body).contains("Mio Web"));

        // 2. Hashed asset gets immutable cache header
        let js = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/assets/app-123.js")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(js.status(), StatusCode::OK);
        assert_eq!(
            js.headers().get(CACHE_CONTROL).unwrap(),
            "public, max-age=31536000, immutable"
        );

        // 3. SPA route falls back to index.html, missing asset returns 404
        let spa = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/settings/appearance")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(spa.status(), StatusCode::OK);

        let missing_js = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/assets/missing.js")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(missing_js.status(), StatusCode::NOT_FOUND);

        // 4. Path traversal rejected
        let traversal = app
            .oneshot(
                Request::builder()
                    .uri("/%2e%2e/secret.txt")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(traversal.status(), StatusCode::BAD_REQUEST);

        let _ = std::fs::remove_dir_all(dir);
    }
}
