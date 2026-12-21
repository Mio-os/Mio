#![allow(dead_code)]

use axum::body::Body;
use axum::http::header::{AUTHORIZATION, CONTENT_TYPE};
use axum::http::{Method, Request, StatusCode};
use axum::Router;
use http_body_util::BodyExt;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use serde_json::Value;
use std::path::PathBuf;
use std::sync::Arc;
use tower::ServiceExt;

pub struct FreshServer {
    pub dir: PathBuf,
    pub token: String,
    pub state: Arc<AppState>,
    pub app: Router,
}

impl FreshServer {
    /// 打开全新空白磁盘数据库（零旧库残留），与真实线上冷启动完全一致。
    pub fn open(prefix: &str) -> Self {
        let dir = std::env::temp_dir().join(format!("mio_{prefix}_{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(dir.join("databases")).unwrap();
        let db = MioDb::open(dir.join("databases").join("mio.db")).unwrap();
        let token = format!("tok-{prefix}");
        let bus = ServerEventBus::new();
        let kernel = AgentKernel::with_data_dir(db, dir.clone());
        let state = Arc::new(AppState {
            node_id: format!("node-{prefix}"),
            node_name: format!("Fresh Node {prefix}"),
            auth: ServerAuth::new(token.clone()),
            kernel,
            event_bus: bus,
        });
        let app = build_router(state.clone());
        Self {
            dir,
            token,
            state,
            app,
        }
    }

    pub async fn send(
        &self,
        method: Method,
        uri: &str,
        body: Option<Value>,
    ) -> (StatusCode, Value) {
        let (status, bytes) = self.send_raw(method, uri, body, &[]).await;
        let json = serde_json::from_slice(&bytes).unwrap_or(Value::Null);
        (status, json)
    }

    pub async fn send_raw(
        &self,
        method: Method,
        uri: &str,
        body: Option<Value>,
        extra_headers: &[(&str, &str)],
    ) -> (StatusCode, Vec<u8>) {
        let mut builder = Request::builder()
            .method(method)
            .uri(uri)
            .header(AUTHORIZATION, format!("Bearer {}", self.token));
        for (k, v) in extra_headers {
            builder = builder.header(*k, *v);
        }
        let req = match body {
            Some(v) => builder
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(v.to_string()))
                .unwrap(),
            None => builder.body(Body::empty()).unwrap(),
        };
        let resp = self.app.clone().oneshot(req).await.unwrap();
        let status = resp.status();
        let bytes = resp.into_body().collect().await.unwrap().to_bytes().to_vec();
        (status, bytes)
    }

    pub async fn send_bytes(
        &self,
        method: Method,
        uri: &str,
        content_type: &str,
        bytes: Vec<u8>,
    ) -> (StatusCode, Vec<u8>) {
        let req = Request::builder()
            .method(method)
            .uri(uri)
            .header(AUTHORIZATION, format!("Bearer {}", self.token))
            .header(CONTENT_TYPE, content_type)
            .body(Body::from(bytes))
            .unwrap();
        let resp = self.app.clone().oneshot(req).await.unwrap();
        let status = resp.status();
        let out = resp.into_body().collect().await.unwrap().to_bytes().to_vec();
        (status, out)
    }

    pub async fn get(&self, uri: &str) -> (StatusCode, Value) {
        self.send(Method::GET, uri, None).await
    }

    pub async fn post(&self, uri: &str, body: Value) -> (StatusCode, Value) {
        self.send(Method::POST, uri, Some(body)).await
    }

    pub async fn post_empty(&self, uri: &str) -> (StatusCode, Value) {
        self.send(Method::POST, uri, None).await
    }

    pub async fn put(&self, uri: &str, body: Value) -> (StatusCode, Value) {
        self.send(Method::PUT, uri, Some(body)).await
    }

    pub async fn patch(&self, uri: &str, body: Value) -> (StatusCode, Value) {
        self.send(Method::PATCH, uri, Some(body)).await
    }

    pub async fn delete(&self, uri: &str) -> (StatusCode, Value) {
        self.send(Method::DELETE, uri, None).await
    }
}

impl Drop for FreshServer {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.dir);
    }
}

/// 合法 1×1 PNG 二进制，供图片上传 / 头像 / 生图 / 创作库测试复用。
pub fn tiny_png_bytes() -> Vec<u8> {
    use base64::Engine;
    base64::engine::general_purpose::STANDARD
        .decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+X2dIAAAAASUVORK5CYII=",
        )
        .unwrap()
}

pub fn tiny_png_b64() -> &'static str {
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+X2dIAAAAASUVORK5CYII="
}

pub fn url_encode(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    for b in raw.bytes() {
        if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~') {
            out.push(b as char);
        } else {
            out.push_str(&format!("%{b:02X}"));
        }
    }
    out
}

pub fn sample_plugin_zip(name: &str) -> PathBuf {
    let manifest_dir = std::env::var("CARGO_MANIFEST_DIR")
        .ok()
        .filter(|s| !s.trim().is_empty())
        .unwrap_or_else(|| env!("CARGO_MANIFEST_DIR").to_string());
    PathBuf::from(manifest_dir)
        .join("../../..")
        .join("examples")
        .join("plugins")
        .join(name)
}

/// 克隆官方真实插件 ZIP，原字保留 `main.js` / `plugin.json`，仅将 `extension.json` 中泛化
/// `"http"`/`"ws"` 替换为显式回环白名单（并可缩短轮询间隔）以供本机模拟服务器端到端测试。
pub fn clone_sample_zip_for_loopback(name: &str, poll_ms: u64) -> Vec<u8> {
    use std::io::{Cursor, Read, Write};
    let raw = std::fs::read(sample_plugin_zip(name)).unwrap();
    let mut reader = zip::ZipArchive::new(Cursor::new(raw)).unwrap();
    let mut out = Cursor::new(Vec::new());
    {
        let mut writer = zip::ZipWriter::new(&mut out);
        let opts = zip::write::SimpleFileOptions::default();
        for i in 0..reader.len() {
            let mut file = reader.by_index(i).unwrap();
            let entry_name = file.name().unwrap().into_owned();
            if file.is_dir() {
                continue;
            }
            let mut bytes = Vec::new();
            file.read_to_end(&mut bytes).unwrap();
            if entry_name == "com.mine.mio/extension.json" {
                let mut ext: Value = serde_json::from_slice(&bytes).unwrap();
                if let Some(perms) = ext.get_mut("permissions").and_then(Value::as_array_mut) {
                    for p in perms.iter_mut() {
                        if p.as_str() == Some("http") {
                            *p = serde_json::json!("http:127.0.0.1");
                        } else if p.as_str() == Some("ws") {
                            *p = serde_json::json!("ws:127.0.0.1");
                        }
                    }
                }
                if let Some(rt) = ext.get_mut("runtime").and_then(Value::as_object_mut) {
                    rt.insert("pollIntervalMs".into(), serde_json::json!(poll_ms));
                }
                bytes = serde_json::to_vec_pretty(&ext).unwrap();
            }
            writer.start_file(&entry_name, opts).unwrap();
            writer.write_all(&bytes).unwrap();
        }
        writer.finish().unwrap();
    }
    out.into_inner()
}

pub async fn install_plugin_zip(srv: &FreshServer, zip_bytes: Vec<u8>) {
    let (st, raw) = srv
        .send_bytes(
            Method::POST,
            "/api/v1/plugins/stage-zip",
            "application/zip",
            zip_bytes,
        )
        .await;
    assert_eq!(st, StatusCode::OK, "stage-zip failed: {}", String::from_utf8_lossy(&raw));
    let staged: Value = serde_json::from_slice(&raw).unwrap();
    let (ist, iresp) = srv
        .post(
            "/api/v1/plugins/install",
            serde_json::json!({
                "stagingPath": staged["stagingPath"].as_str().unwrap(),
                "confirmHighRisk": true,
                "existingToolNames": [],
                "removeSource": true,
            }),
        )
        .await;
    assert_eq!(ist, StatusCode::OK, "install failed: {iresp}");
}

pub async fn wait_until<F: Fn() -> bool>(label: &str, timeout: std::time::Duration, cond: F) {
    let deadline = tokio::time::Instant::now() + timeout;
    while tokio::time::Instant::now() < deadline {
        if cond() {
            return;
        }
        tokio::time::sleep(std::time::Duration::from_millis(60)).await;
    }
    panic!("timeout waiting for: {label}");
}
