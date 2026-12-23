use axum::body::{Body, Bytes};
use axum::extract::State;
use axum::http::header::{
    ACCEPT_ENCODING, CACHE_CONTROL, CONTENT_ENCODING, CONTENT_LENGTH, CONTENT_SECURITY_POLICY,
    CONTENT_TYPE, VARY, X_CONTENT_TYPE_OPTIONS,
};
use axum::http::{HeaderMap, HeaderValue, Method, Request, StatusCode};
use axum::response::{IntoResponse, Response};
use flate2::write::GzEncoder;
use flate2::Compression;
use std::collections::HashMap;
use std::io::Write;
use std::path::{Component, Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::SystemTime;

const SVG_STATIC_CSP_HEADER: &str = "default-src 'none'; sandbox";
const MIN_GZIP_SOURCE_BYTES: u64 = 1024;
const MAX_GZIP_SOURCE_BYTES: u64 = 8 * 1024 * 1024;
const MAX_GZIP_CACHE_BYTES: usize = 16 * 1024 * 1024;

struct CompressedFile {
    gz_bytes: Bytes,
    source_len: u64,
    modified: Option<SystemTime>,
    file_id: Option<(u64, u64)>,
}

struct CachedGzipEntry {
    source_len: u64,
    modified: SystemTime,
    file_id: Option<(u64, u64)>,
    gz_bytes: Bytes,
}

#[derive(Default)]
struct GzipCache {
    entries: HashMap<PathBuf, CachedGzipEntry>,
    total_bytes: usize,
}

/// 外置 Web UI 静态资源根目录（启动时完成规范化，运行时零路径穿越风险，内置有界 Gzip 内存缓存）。
#[derive(Clone)]
pub struct StaticWebDir {
    root: Arc<PathBuf>,
    gzip_cache: Arc<Mutex<GzipCache>>,
}

impl StaticWebDir {
    pub fn new(dir: &Path) -> Option<Self> {
        let canonical = std::fs::canonicalize(dir).ok()?;
        let index_canon = std::fs::canonicalize(canonical.join("index.html")).ok()?;
        if !canonical.is_dir()
            || !mio_model::path_starts_with_os(&index_canon, &canonical)
            || !index_canon.is_file()
        {
            return None;
        }
        Some(Self {
            root: Arc::new(canonical),
            gzip_cache: Arc::new(Mutex::new(GzipCache::default())),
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
    let client_accepts_gzip = accepts_gzip(req.headers());

    let raw_path = req.uri().path();
    if raw_path == "/api" || raw_path.starts_with("/api/") {
        return StatusCode::NOT_FOUND.into_response();
    }

    let trimmed = raw_path.trim_start_matches('/');
    if !trimmed.is_empty() {
        if let Some(rel) = sanitize_relative_path(trimmed) {
            let candidate = web_dir.root().join(&rel);
            if let Ok(canonical) = tokio::fs::canonicalize(&candidate).await {
                if mio_model::path_starts_with_os(&canonical, web_dir.root())
                    && tokio::fs::metadata(&canonical)
                        .await
                        .map(|m| m.is_file())
                        .unwrap_or(false)
                {
                    let is_immutable_asset = trimmed.starts_with("assets/");
                    return respond_file(
                        &web_dir,
                        &canonical,
                        method == Method::HEAD,
                        is_immutable_asset,
                        client_accepts_gzip,
                    )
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

    let index_candidate = web_dir.root().join("index.html");
    let Ok(canon_index) = tokio::fs::canonicalize(&index_candidate).await else {
        return StatusCode::NOT_FOUND.into_response();
    };
    if !mio_model::path_starts_with_os(&canon_index, web_dir.root())
        || !tokio::fs::metadata(&canon_index)
            .await
            .map(|m| m.is_file())
            .unwrap_or(false)
    {
        return StatusCode::NOT_FOUND.into_response();
    }
    respond_file(
        &web_dir,
        &canon_index,
        method == Method::HEAD,
        false,
        client_accepts_gzip,
    )
    .await
}

fn sanitize_relative_path(raw: &str) -> Option<PathBuf> {
    if raw.contains('\\') || raw.contains('\0') || raw.contains(':') {
        return None;
    }
    let mut out = PathBuf::new();
    for segment in raw.split('/') {
        if segment.is_empty() {
            continue;
        }
        let decoded = percent_decode(segment)?;
        if decoded.contains('/')
            || decoded.contains('\\')
            || decoded.contains('\0')
            || decoded.contains(':')
            || decoded.ends_with('.')
            || decoded.ends_with(' ')
            || decoded.chars().any(char::is_control)
        {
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

fn metadata_file_id(meta: &std::fs::Metadata) -> Option<(u64, u64)> {
    #[cfg(unix)]
    {
        use std::os::unix::fs::MetadataExt;
        Some((meta.dev(), meta.ino()))
    }
    #[cfg(not(unix))]
    {
        let _ = meta;
        None
    }
}

fn accepts_gzip(headers: &HeaderMap) -> bool {
    let mut saw_positive = false;
    let mut saw_explicit_zero = false;
    for part in headers
        .get_all(ACCEPT_ENCODING)
        .iter()
        .filter_map(|v| v.to_str().ok())
        .flat_map(|s| s.split(','))
    {
        let mut segs = part.split(';');
        let coding = segs.next().map(str::trim).unwrap_or("");
        if !coding.eq_ignore_ascii_case("gzip") && !coding.eq_ignore_ascii_case("x-gzip") {
            continue;
        }
        let mut q_val: Option<f32> = None;
        let mut invalid = false;
        for param in segs {
            let trimmed = param.trim();
            if trimmed.is_empty() {
                continue;
            }
            if let Some((k, v)) = trimmed.split_once('=') {
                if k.trim().eq_ignore_ascii_case("q") {
                    match v.trim().parse::<f32>() {
                        Ok(q) if q.is_finite() && (0.0..=1.0).contains(&q) => q_val = Some(q),
                        _ => {
                            invalid = true;
                            break;
                        }
                    }
                }
            } else if trimmed.eq_ignore_ascii_case("q") {
                invalid = true;
                break;
            }
        }
        if invalid {
            continue;
        }
        match q_val {
            Some(0.0) => saw_explicit_zero = true,
            _ => saw_positive = true,
        }
    }
    saw_positive && !saw_explicit_zero
}

fn is_compressible_mime(mime: &str) -> bool {
    mime.starts_with("text/")
        || mime.starts_with("application/javascript")
        || mime.starts_with("application/json")
        || mime.starts_with("application/manifest+json")
        || mime == "image/svg+xml"
        || mime == "application/wasm"
}

async fn load_or_compress_gzip(
    web_dir: &StaticWebDir,
    path: &Path,
    source_len: u64,
    modified: Option<SystemTime>,
    file_id: Option<(u64, u64)>,
) -> Option<Bytes> {
    if let Some(mtime) = modified {
        if let Ok(cache) = web_dir.gzip_cache.lock() {
            if let Some(entry) = cache.entries.get(path) {
                if entry.source_len == source_len
                    && entry.modified == mtime
                    && entry.file_id == file_id
                {
                    return Some(entry.gz_bytes.clone());
                }
            }
        }
    }
    let path_owned = path.to_path_buf();
    let compressed =
        tokio::task::spawn_blocking(move || -> Option<CompressedFile> {
            use std::io::Read;
            let file = std::fs::File::open(&path_owned).ok()?;
            let fmeta = file.metadata().ok()?;
            if !fmeta.is_file() {
                return None;
            }
            let actual_len = fmeta.len();
            if !(MIN_GZIP_SOURCE_BYTES..=MAX_GZIP_SOURCE_BYTES).contains(&actual_len) {
                return None;
            }
            let mut raw = Vec::with_capacity(actual_len as usize);
            file.take(MAX_GZIP_SOURCE_BYTES + 1)
                .read_to_end(&mut raw)
                .ok()?;
            // 并发写/截断导致读到的字节数与同一 fd 的 metadata 不一致时直接放弃压缩，绝不缓存污染
            if raw.len() as u64 != actual_len {
                return None;
            }
            let mut encoder = GzEncoder::new(Vec::with_capacity(raw.len() / 3), Compression::fast());
            encoder.write_all(&raw).ok()?;
            let gz_vec = encoder.finish().ok()?;
            if gz_vec.len() as u64 >= actual_len {
                return None;
            }
            Some(CompressedFile {
                gz_bytes: Bytes::from(gz_vec),
                source_len: actual_len,
                modified: fmeta.modified().ok(),
                file_id: metadata_file_id(&fmeta),
            })
        })
        .await
        .ok()??;
    if let Some(mtime) = compressed.modified {
        if compressed.gz_bytes.len() <= MAX_GZIP_CACHE_BYTES {
            if let Ok(mut cache) = web_dir.gzip_cache.lock() {
                if let Some(old) = cache.entries.remove(path) {
                    cache.total_bytes = cache.total_bytes.saturating_sub(old.gz_bytes.len());
                }
                if cache.total_bytes.saturating_add(compressed.gz_bytes.len()) > MAX_GZIP_CACHE_BYTES {
                    cache.entries.clear();
                    cache.total_bytes = 0;
                }
                cache.total_bytes += compressed.gz_bytes.len();
                cache.entries.insert(
                    path.to_path_buf(),
                    CachedGzipEntry {
                        source_len: compressed.source_len,
                        modified: mtime,
                        file_id: compressed.file_id,
                        gz_bytes: compressed.gz_bytes.clone(),
                    },
                );
            }
        }
    }
    Some(compressed.gz_bytes)
}

async fn respond_file(
    web_dir: &StaticWebDir,
    path: &Path,
    head_only: bool,
    immutable: bool,
    client_accepts_gzip: bool,
) -> Response {
    let Ok(meta) = tokio::fs::metadata(path).await else {
        return StatusCode::NOT_FOUND.into_response();
    };
    if !meta.is_file() {
        return StatusCode::NOT_FOUND.into_response();
    }
    let content_len = meta.len();
    let modified = meta.modified().ok();
    let file_id = metadata_file_id(&meta);
    let mime = mime_for_path(path);
    let compressible = is_compressible_mime(mime);
    let cache = if immutable {
        "public, max-age=31536000, immutable"
    } else {
        "no-cache"
    };

    if compressible
        && client_accepts_gzip
        && (MIN_GZIP_SOURCE_BYTES..=MAX_GZIP_SOURCE_BYTES).contains(&content_len)
    {
        if let Some(gz) =
            load_or_compress_gzip(web_dir, path, content_len, modified, file_id).await
        {
            let gz_len = gz.len();
            let body = if head_only {
                Body::empty()
            } else {
                Body::from(gz)
            };
            let mut resp = match Response::builder()
                .status(StatusCode::OK)
                .header(CONTENT_TYPE, HeaderValue::from_static(mime))
                .header(CACHE_CONTROL, HeaderValue::from_static(cache))
                .header(CONTENT_ENCODING, HeaderValue::from_static("gzip"))
                .header(VARY, HeaderValue::from_static("Accept-Encoding"))
                .header(CONTENT_LENGTH, gz_len.to_string())
                .body(body)
            {
                Ok(r) => r,
                Err(_) => return StatusCode::INTERNAL_SERVER_ERROR.into_response(),
            };
            resp.headers_mut()
                .insert(X_CONTENT_TYPE_OPTIONS, HeaderValue::from_static("nosniff"));
            if mime == "image/svg+xml" {
                resp.headers_mut().insert(
                    CONTENT_SECURITY_POLICY,
                    HeaderValue::from_static(SVG_STATIC_CSP_HEADER),
                );
            }
            return resp;
        }
    }

    let body = if head_only {
        Body::empty()
    } else {
        match crate::routes::files::stream_file_range(path.to_path_buf(), 0, content_len).await {
            Ok(stream_body) => stream_body,
            Err(_) => return StatusCode::NOT_FOUND.into_response(),
        }
    };
    let mut resp = match Response::builder()
        .status(StatusCode::OK)
        .header(CONTENT_TYPE, HeaderValue::from_static(mime))
        .header(CACHE_CONTROL, HeaderValue::from_static(cache))
        .header(CONTENT_LENGTH, content_len.to_string())
        .body(body)
    {
        Ok(r) => r,
        Err(_) => return StatusCode::INTERNAL_SERVER_ERROR.into_response(),
    };
    if compressible {
        resp.headers_mut()
            .insert(VARY, HeaderValue::from_static("Accept-Encoding"));
    }
    // 禁止浏览器 MIME 嗅探；独立 .svg 强制沙箱 CSP 防脚本执行
    resp.headers_mut()
        .insert(X_CONTENT_TYPE_OPTIONS, HeaderValue::from_static("nosniff"));
    if mime == "image/svg+xml" {
        resp.headers_mut().insert(
            CONTENT_SECURITY_POLICY,
            HeaderValue::from_static(SVG_STATIC_CSP_HEADER),
        );
    }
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

        // 4. Path traversal, ADS `:`, and trailing dot/space rejected
        for bad_uri in [
            "/%2e%2e/secret.txt",
            "/index.html:Zone.Identifier",
            "/index.html%3AZone.Identifier",
            "/index.html.",
            "/index.html%20",
        ] {
            let bad_resp = app
                .clone()
                .oneshot(Request::builder().uri(bad_uri).body(Body::empty()).unwrap())
                .await
                .unwrap();
            assert_eq!(
                bad_resp.status(),
                StatusCode::BAD_REQUEST,
                "expected 400 for unsafe static path {bad_uri}"
            );
        }

        // 5. Standalone .svg emits sandbox CSP; HEAD returns exact Content-Length with empty body
        std::fs::write(
            dir.join("logo.svg"),
            "<svg xmlns='http://www.w3.org/2000/svg'/>",
        )
        .unwrap();
        let svg_resp = app
            .clone()
            .oneshot(Request::builder().uri("/logo.svg").body(Body::empty()).unwrap())
            .await
            .unwrap();
        assert_eq!(svg_resp.status(), StatusCode::OK);
        assert_eq!(
            svg_resp.headers().get(CONTENT_SECURITY_POLICY).unwrap(),
            "default-src 'none'; sandbox"
        );
        assert_eq!(svg_resp.headers().get(X_CONTENT_TYPE_OPTIONS).unwrap(), "nosniff");

        let head_resp = app
            .oneshot(
                Request::builder()
                    .method(Method::HEAD)
                    .uri("/assets/app-123.js")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(head_resp.status(), StatusCode::OK);
        assert_eq!(
            head_resp.headers().get(CONTENT_LENGTH).unwrap(),
            "19"
        );
        let head_body = head_resp.into_body().collect().await.unwrap().to_bytes();
        assert!(head_body.is_empty());

        let _ = std::fs::remove_dir_all(dir);
    }

    #[tokio::test]
    async fn compresses_large_js_with_gzip_and_respects_q0_and_binary_bypass() {
        use flate2::read::GzDecoder;
        use std::io::Read;

        let dir = std::env::temp_dir().join(format!("mio-web-gzip-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(dir.join("assets")).unwrap();
        std::fs::write(dir.join("index.html"), "<!doctype html><h1>Gzip</h1>").unwrap();
        let big_js = "export const mio='hello world';\n".repeat(400);
        std::fs::write(dir.join("assets").join("bundle-abc.js"), &big_js).unwrap();
        let png_bytes = vec![0x89u8; 4096];
        std::fs::write(dir.join("assets").join("pic-1.png"), &png_bytes).unwrap();

        let web_dir = StaticWebDir::new(&dir).unwrap();
        let app = Router::new().fallback(serve_web_fallback).with_state(web_dir);

        // 1. Accept-Encoding: gzip -> compressed response with Vary: Accept-Encoding
        let gz_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/assets/bundle-abc.js")
                    .header(ACCEPT_ENCODING, "br, gzip, deflate")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(gz_resp.status(), StatusCode::OK);
        assert_eq!(gz_resp.headers().get(CONTENT_ENCODING).unwrap(), "gzip");
        assert_eq!(gz_resp.headers().get(VARY).unwrap(), "Accept-Encoding");
        let gz_body = gz_resp.into_body().collect().await.unwrap().to_bytes();
        assert!(gz_body.len() < big_js.len() / 5);
        let mut decoded = String::new();
        GzDecoder::new(&gz_body[..])
            .read_to_string(&mut decoded)
            .unwrap();
        assert_eq!(decoded, big_js);

        // 2. HEAD with gzip reports exact compressed Content-Length
        let head_gz = app
            .clone()
            .oneshot(
                Request::builder()
                    .method(Method::HEAD)
                    .uri("/assets/bundle-abc.js")
                    .header(ACCEPT_ENCODING, "gzip")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(head_gz.headers().get(CONTENT_ENCODING).unwrap(), "gzip");
        assert_eq!(
            head_gz.headers().get(CONTENT_LENGTH).unwrap().to_str().unwrap(),
            gz_body.len().to_string()
        );

        // 3. gzip;q=0 / gzip, gzip;q=0 / 非法 q 值（inf / 2.0 / 无值）均不得压缩；x-gzip 合法放行
        for bad_ae in ["gzip;q=0", "gzip, gzip;q=0", "gzip;q=inf", "gzip;q=2.0", "gzip;q"] {
            let no_gz = app
                .clone()
                .oneshot(
                    Request::builder()
                        .uri("/assets/bundle-abc.js")
                        .header(ACCEPT_ENCODING, bad_ae)
                        .body(Body::empty())
                        .unwrap(),
                )
                .await
                .unwrap();
            assert!(
                no_gz.headers().get(CONTENT_ENCODING).is_none(),
                "expected uncompressed for Accept-Encoding: {bad_ae}"
            );
            assert_eq!(no_gz.headers().get(VARY).unwrap(), "Accept-Encoding");
        }
        let xgz = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/assets/bundle-abc.js")
                    .header(ACCEPT_ENCODING, "x-gzip;q=0.8")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(xgz.headers().get(CONTENT_ENCODING).unwrap(), "gzip");

        // 4. Binary PNG skips gzip
        let png_resp = app
            .oneshot(
                Request::builder()
                    .uri("/assets/pic-1.png")
                    .header(ACCEPT_ENCODING, "gzip")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert!(png_resp.headers().get(CONTENT_ENCODING).is_none());

        let _ = std::fs::remove_dir_all(dir);
    }
}
