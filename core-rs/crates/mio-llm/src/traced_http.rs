//! 统一出站 HTTP 线协议抓包客户端（1:1 对齐 JVM `HttpClients` + `NetworkDebugInterceptor`）。
//!
//! 所有非流式 LLM 及常规出站 HTTP 请求（获取模型目录 `GET /models`、多模态生图/视频/ASR/TTS/ComfyUI、
//! Cloudflare R2、MCP HTTP/SSE/OAuth、联网搜索、网页抓取、谷歌/垂直搜索等）均经由此包装发出，
//! 在 `reqwest::RequestBuilder::build()` 真实线请求阶段自动采集：
//! - 精确 HTTP 方法（`GET` / `POST` / `PUT` / `DELETE` / `HEAD` 等）
//! - 查询串敏感参数已打码的完整 URL
//! - 敏感请求头/响应头已打码的头部映射
//! - 文本请求/响应体（上限 256 KB）与二进制载荷字节数摘要
//! - 即使调用方仅检查 `status()` 后直接丢弃响应或发生传输错误，仍保证精确上报一次抓包记录。

use crate::wire_trace::{
    is_textual_content_type, HttpWireTrace, WireLogObserver, MAX_ERROR_BODY_BYTES,
};
use reqwest::header::{HeaderMap, HeaderName, HeaderValue, CONTENT_TYPE};
use reqwest::{IntoUrl, Method, StatusCode};
use serde::de::DeserializeOwned;
use serde::Serialize;
use std::fmt;
use std::time::{Duration, Instant};

/// 轻量出站 HTTP 客户端包装：共享底层 `reqwest::Client` 连接池，并自动上报 `WireLogObserver`。
#[derive(Clone)]
pub struct TracedHttpClient {
    inner: reqwest::Client,
    observer: Option<WireLogObserver>,
}

impl fmt::Debug for TracedHttpClient {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("TracedHttpClient")
            .field("has_observer", &self.observer.is_some())
            .finish()
    }
}

impl TracedHttpClient {
    pub fn new(inner: reqwest::Client, observer: Option<WireLogObserver>) -> Self {
        Self { inner, observer }
    }

    pub fn from_client(inner: reqwest::Client) -> Self {
        Self {
            inner,
            observer: None,
        }
    }

    pub fn with_observer(mut self, observer: Option<WireLogObserver>) -> Self {
        self.observer = observer;
        self
    }

    pub fn inner(&self) -> &reqwest::Client {
        &self.inner
    }

    pub fn observer(&self) -> Option<&WireLogObserver> {
        self.observer.as_ref()
    }

    pub fn request(&self, method: Method, url: impl IntoUrl) -> TracedRequestBuilder {
        TracedRequestBuilder {
            client: self.inner.clone(),
            builder: self.inner.request(method, url),
            observer: self.observer.clone(),
        }
    }

    pub fn get(&self, url: impl IntoUrl) -> TracedRequestBuilder {
        self.request(Method::GET, url)
    }

    pub fn post(&self, url: impl IntoUrl) -> TracedRequestBuilder {
        self.request(Method::POST, url)
    }

    pub fn put(&self, url: impl IntoUrl) -> TracedRequestBuilder {
        self.request(Method::PUT, url)
    }

    pub fn delete(&self, url: impl IntoUrl) -> TracedRequestBuilder {
        self.request(Method::DELETE, url)
    }

    pub fn head(&self, url: impl IntoUrl) -> TracedRequestBuilder {
        self.request(Method::HEAD, url)
    }
}

/// 兼容 `&str` / `String` / `HeaderName` 的头部键转换，避免外露 `http` crate 依赖。
pub trait IntoHeaderKey {
    fn into_header_name(self) -> Option<HeaderName>;
}

impl IntoHeaderKey for HeaderName {
    fn into_header_name(self) -> Option<HeaderName> {
        Some(self)
    }
}

impl IntoHeaderKey for &HeaderName {
    fn into_header_name(self) -> Option<HeaderName> {
        Some(self.clone())
    }
}

impl IntoHeaderKey for &str {
    fn into_header_name(self) -> Option<HeaderName> {
        HeaderName::from_bytes(self.as_bytes()).ok()
    }
}

impl IntoHeaderKey for String {
    fn into_header_name(self) -> Option<HeaderName> {
        HeaderName::from_bytes(self.as_bytes()).ok()
    }
}

impl IntoHeaderKey for &String {
    fn into_header_name(self) -> Option<HeaderName> {
        HeaderName::from_bytes(self.as_bytes()).ok()
    }
}

/// 兼容 `&str` / `String` / `HeaderValue` 的头部值转换。
pub trait IntoHeaderVal {
    fn into_header_value(self) -> Option<HeaderValue>;
}

impl IntoHeaderVal for HeaderValue {
    fn into_header_value(self) -> Option<HeaderValue> {
        Some(self)
    }
}

impl IntoHeaderVal for &HeaderValue {
    fn into_header_value(self) -> Option<HeaderValue> {
        Some(self.clone())
    }
}

impl IntoHeaderVal for &str {
    fn into_header_value(self) -> Option<HeaderValue> {
        HeaderValue::from_str(self).ok()
    }
}

impl IntoHeaderVal for String {
    fn into_header_value(self) -> Option<HeaderValue> {
        HeaderValue::from_str(&self).ok()
    }
}

impl IntoHeaderVal for &String {
    fn into_header_value(self) -> Option<HeaderValue> {
        HeaderValue::from_str(self).ok()
    }
}

/// 透传 `reqwest::RequestBuilder` 常用链式接口，并在 `.send()` 前精确抓取最终线请求。
pub struct TracedRequestBuilder {
    client: reqwest::Client,
    builder: reqwest::RequestBuilder,
    observer: Option<WireLogObserver>,
}

impl TracedRequestBuilder {
    pub fn header<K: IntoHeaderKey, V: IntoHeaderVal>(mut self, key: K, value: V) -> Self {
        if let (Some(k), Some(v)) = (key.into_header_name(), value.into_header_value()) {
            self.builder = self.builder.header(k, v);
        }
        self
    }

    pub fn headers(mut self, headers: HeaderMap) -> Self {
        self.builder = self.builder.headers(headers);
        self
    }

    pub fn bearer_auth<T: fmt::Display>(mut self, token: T) -> Self {
        self.builder = self.builder.bearer_auth(token);
        self
    }

    pub fn query<T: Serialize + ?Sized>(mut self, query: &T) -> Self {
        self.builder = self.builder.query(query);
        self
    }

    pub fn timeout(mut self, timeout: Duration) -> Self {
        self.builder = self.builder.timeout(timeout);
        self
    }

    pub fn json<T: Serialize + ?Sized>(mut self, json: &T) -> Self {
        self.builder = self.builder.json(json);
        self
    }

    pub fn form<T: Serialize + ?Sized>(mut self, form: &T) -> Self {
        self.builder = self.builder.form(form);
        self
    }

    pub fn body<T: Into<reqwest::Body>>(mut self, body: T) -> Self {
        self.builder = self.builder.body(body);
        self
    }

    pub async fn send(self) -> Result<TracedResponse, reqwest::Error> {
        let req = self.builder.build()?;
        let mut trace = HttpWireTrace::default();
        if self.observer.is_some() {
            let body_bytes = req.body().and_then(|b| b.as_bytes());
            trace.record_request_opt_body(
                req.method().as_str(),
                req.url().as_str(),
                req.headers(),
                body_bytes,
            );
        }
        let started = Instant::now();
        match self.client.execute(req).await {
            Ok(resp) => {
                if self.observer.is_some() {
                    trace.record_response_head(resp.status().as_u16(), resp.headers());
                }
                Ok(TracedResponse {
                    inner: Some(resp),
                    observer: self.observer,
                    trace,
                    started,
                    emitted: false,
                })
            }
            Err(err) => {
                if let Some(obs) = &self.observer {
                    let msg = err.to_string();
                    obs(trace, started.elapsed().as_millis() as i64, Some(&msg));
                }
                Err(err)
            }
        }
    }
}

/// 已附带线抓包上下文的响应包装：无论消费 `text`/`json`/`bytes`/`chunk` 还是仅查 `status()` 后直接丢弃，均精确上报一次。
pub struct TracedResponse {
    inner: Option<reqwest::Response>,
    observer: Option<WireLogObserver>,
    trace: HttpWireTrace,
    started: Instant,
    emitted: bool,
}

impl TracedResponse {
    pub fn status(&self) -> StatusCode {
        self.inner
            .as_ref()
            .expect("TracedResponse already consumed")
            .status()
    }

    pub fn headers(&self) -> &HeaderMap {
        self.inner
            .as_ref()
            .expect("TracedResponse already consumed")
            .headers()
    }

    pub fn url(&self) -> &reqwest::Url {
        self.inner
            .as_ref()
            .expect("TracedResponse already consumed")
            .url()
    }

    /// 读取非 2xx 错误响应体（封顶 `MAX_ERROR_BODY_BYTES` = 64 KiB + 5s 读超时，防大错误页撑爆内存）。
    pub async fn read_error_body(mut self) -> String {
        let mut buf = Vec::new();
        let deadline = tokio::time::Instant::now() + Duration::from_secs(5);
        while buf.len() < MAX_ERROR_BODY_BYTES {
            let remain = deadline.saturating_duration_since(tokio::time::Instant::now());
            if remain.is_zero() {
                break;
            }
            match tokio::time::timeout(remain, self.chunk()).await {
                Ok(Ok(Some(chunk))) => {
                    let take = (MAX_ERROR_BODY_BYTES - buf.len()).min(chunk.len());
                    buf.extend_from_slice(&chunk[..take]);
                    if take < chunk.len() {
                        break;
                    }
                }
                _ => break,
            }
        }
        String::from_utf8_lossy(&buf).into_owned()
    }

    /// 按字节上限流式读取文本响应体（超出 `max_bytes` 时安全截断并停止接收，防外部 HTML/接口响应撑爆内存）。
    pub async fn text_capped(mut self, max_bytes: usize) -> Result<String, String> {
        let mut buf = Vec::new();
        while buf.len() < max_bytes {
            match self.chunk().await {
                Ok(Some(chunk)) => {
                    let take = (max_bytes - buf.len()).min(chunk.len());
                    buf.extend_from_slice(&chunk[..take]);
                    if take < chunk.len() {
                        self.emit_once(None);
                        break;
                    }
                }
                Ok(None) => break,
                Err(err) => return Err(err.to_string()),
            }
        }
        Ok(String::from_utf8_lossy(&buf).into_owned())
    }

    /// 按字节上限流式读取并反序列化 JSON 响应体；若 `Content-Length` 或实际接收超过 `max_bytes` 则失败关闭拒收。
    pub async fn json_capped<T: DeserializeOwned>(mut self, max_bytes: usize) -> Result<T, String> {
        if let Some(cl) = self
            .headers()
            .get(reqwest::header::CONTENT_LENGTH)
            .and_then(|v| v.to_str().ok())
            .and_then(|s| s.trim().parse::<usize>().ok())
        {
            if cl > max_bytes {
                let msg = format!("上游 JSON 响应过大（{cl} 字节，超过上限 {max_bytes} 字节）");
                self.emit_once(Some(&msg));
                return Err(msg);
            }
        }
        let mut buf = Vec::new();
        loop {
            match self.chunk().await {
                Ok(Some(chunk)) => {
                    if buf.len().saturating_add(chunk.len()) > max_bytes {
                        let msg = format!("上游 JSON 响应超过上限（{max_bytes} 字节），已拒绝加载");
                        self.emit_once(Some(&msg));
                        return Err(msg);
                    }
                    buf.extend_from_slice(&chunk);
                }
                Ok(None) => break,
                Err(err) => return Err(err.to_string()),
            }
        }
        serde_json::from_slice::<T>(&buf).map_err(|e| e.to_string())
    }

    pub async fn text(mut self) -> Result<String, reqwest::Error> {
        let resp = self.inner.take().expect("TracedResponse already consumed");
        match resp.text().await {
            Ok(text) => {
                if self.observer.is_some() {
                    self.trace.append_response_chunk(&text);
                    self.emit_once(None);
                }
                Ok(text)
            }
            Err(err) => {
                let msg = err.to_string();
                self.emit_once(Some(&msg));
                Err(err)
            }
        }
    }

    pub async fn json<T: DeserializeOwned>(mut self) -> Result<T, String> {
        let resp = self.inner.take().expect("TracedResponse already consumed");
        let text = match resp.text().await {
            Ok(t) => {
                if self.observer.is_some() {
                    self.trace.append_response_chunk(&t);
                    self.emit_once(None);
                }
                t
            }
            Err(err) => {
                let msg = err.to_string();
                self.emit_once(Some(&msg));
                return Err(msg);
            }
        };
        serde_json::from_str::<T>(&text).map_err(|e| e.to_string())
    }

    pub async fn bytes(mut self) -> Result<Vec<u8>, reqwest::Error> {
        let resp = self.inner.take().expect("TracedResponse already consumed");
        let content_type = resp
            .headers()
            .get(CONTENT_TYPE)
            .and_then(|v| v.to_str().ok())
            .map(ToOwned::to_owned);
        match resp.bytes().await {
            Ok(raw) => {
                let bytes = raw.to_vec();
                if self.observer.is_some() {
                    if is_textual_content_type(content_type.as_deref()) {
                        let lossy = String::from_utf8_lossy(&bytes);
                        self.trace.append_response_chunk(&lossy);
                    } else {
                        self.trace.record_binary_response_bytes(bytes.len());
                    }
                    self.emit_once(None);
                }
                Ok(bytes)
            }
            Err(err) => {
                let msg = err.to_string();
                self.emit_once(Some(&msg));
                Err(err)
            }
        }
    }

    pub async fn chunk(&mut self) -> Result<Option<Vec<u8>>, reqwest::Error> {
        let Some(resp) = self.inner.as_mut() else {
            return Ok(None);
        };
        let is_textual = is_textual_content_type(
            resp.headers()
                .get(CONTENT_TYPE)
                .and_then(|v| v.to_str().ok()),
        );
        match resp.chunk().await {
            Ok(Some(chunk)) => {
                let bytes = chunk.to_vec();
                if self.observer.is_some() {
                    if is_textual {
                        let lossy = String::from_utf8_lossy(&bytes);
                        self.trace.append_response_chunk(&lossy);
                    } else {
                        self.trace.record_binary_response_bytes(bytes.len());
                    }
                }
                Ok(Some(bytes))
            }
            Ok(None) => {
                self.emit_once(None);
                Ok(None)
            }
            Err(err) => {
                let msg = err.to_string();
                self.emit_once(Some(&msg));
                Err(err)
            }
        }
    }

    fn emit_once(&mut self, err: Option<&str>) {
        if self.emitted {
            return;
        }
        self.emitted = true;
        if let Some(obs) = &self.observer {
            let snap = std::mem::take(&mut self.trace);
            obs(snap, self.started.elapsed().as_millis() as i64, err);
        }
    }
}

impl Drop for TracedResponse {
    fn drop(&mut self) {
        self.emit_once(None);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::http::header;
    use axum::routing::{delete, get, post, put};
    use axum::{Json, Router};
    use serde_json::json;
    use std::sync::{Arc, Mutex};
    use tokio::net::TcpListener;

    #[tokio::test]
    async fn captures_get_post_put_delete_binary_and_masks_secrets() {
        let app = Router::new()
            .route(
                "/models",
                get(|| async {
                    Json(json!({ "data": [{ "id": "gpt-4o" }, { "id": "deepseek-chat" }] }))
                }),
            )
            .route(
                "/echo",
                post(|body: String| async move {
                    ([(header::CONTENT_TYPE, "application/json")], body)
                }),
            )
            .route("/item", put(|| async { StatusCode::NO_CONTENT }))
            .route("/item", delete(|| async { StatusCode::OK }))
            .route(
                "/img.png",
                get(|| async {
                    (
                        [(header::CONTENT_TYPE, "image/png")],
                        vec![0x89u8, 0x50, 0x4E, 0x47, 0x0D, 0x0A],
                    )
                }),
            );

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });

        type CapturedLog = (HttpWireTrace, i64, Option<String>);
        let captured: Arc<Mutex<Vec<CapturedLog>>> = Arc::new(Mutex::new(Vec::new()));
        let cap_clone = captured.clone();
        let observer: WireLogObserver = Arc::new(move |wire, dur, err| {
            cap_clone
                .lock()
                .unwrap()
                .push((wire, dur, err.map(ToString::to_string)));
        });
        let http = TracedHttpClient::new(reqwest::Client::new(), Some(observer));

        // 1. GET /models?key=AIzaSySecret1234 with Bearer auth
        let resp = http
            .get(format!("http://{addr}/models?key=AIzaSySecret1234&page=1"))
            .bearer_auth("sk-supersecret-9876")
            .send()
            .await
            .unwrap();
        assert_eq!(resp.status(), StatusCode::OK);
        let body = resp.text().await.unwrap();
        assert!(body.contains("gpt-4o"));

        // 2. POST JSON
        let resp = http
            .post(format!("http://{addr}/echo"))
            .json(&json!({ "hello": "world" }))
            .send()
            .await
            .unwrap();
        let echoed: serde_json::Value = resp.json().await.unwrap();
        assert_eq!(echoed["hello"], "world");

        // 3. PUT status-only (response dropped without reading body)
        {
            let resp = http
                .put(format!("http://{addr}/item"))
                .header(CONTENT_TYPE, "image/png")
                .body(vec![1u8, 2, 3, 4])
                .send()
                .await
                .unwrap();
            assert_eq!(resp.status(), StatusCode::NO_CONTENT);
        }

        // 4. DELETE status-only
        {
            let resp = http
                .delete(format!("http://{addr}/item"))
                .send()
                .await
                .unwrap();
            assert_eq!(resp.status(), StatusCode::OK);
        }

        // 5. Binary PNG GET
        let bytes = http
            .get(format!("http://{addr}/img.png"))
            .send()
            .await
            .unwrap()
            .bytes()
            .await
            .unwrap();
        assert_eq!(bytes.len(), 6);

        let logs = captured.lock().unwrap();
        assert_eq!(logs.len(), 5, "all 5 HTTP methods must be recorded");

        // Verify GET /models
        assert_eq!(logs[0].0.method, "GET");
        assert!(
            logs[0].0.url.contains("key=••••1234") && logs[0].0.url.contains("page=1"),
            "query key must be masked: {}",
            logs[0].0.url
        );
        assert_eq!(
            logs[0].0.request_headers.get("authorization").map(String::as_str),
            Some("Bearer ••••9876")
        );
        assert_eq!(logs[0].0.request_body, None);
        assert_eq!(logs[0].0.request_body_bytes, None);
        assert_eq!(logs[0].0.response_code, Some(200));
        assert!(logs[0]
            .0
            .response_body
            .as_deref()
            .unwrap_or("")
            .contains("deepseek-chat"));
        assert!(logs[0].2.is_none());

        // Verify POST JSON
        assert_eq!(logs[1].0.method, "POST");
        assert!(logs[1]
            .0
            .request_body
            .as_deref()
            .unwrap_or("")
            .contains("hello"));
        assert_eq!(logs[1].0.response_code, Some(200));

        // Verify PUT (binary request body + dropped response)
        assert_eq!(logs[2].0.method, "PUT");
        assert_eq!(logs[2].0.request_body_bytes, Some(4));
        assert!(logs[2]
            .0
            .request_body
            .as_deref()
            .unwrap_or("")
            .contains("<binary image/png, 4 bytes>"));
        assert_eq!(logs[2].0.response_code, Some(204));

        // Verify DELETE (dropped response)
        assert_eq!(logs[3].0.method, "DELETE");
        assert_eq!(logs[3].0.response_code, Some(200));

        // Verify Binary PNG GET (no binary garbage in response_body, exact byte count)
        assert_eq!(logs[4].0.method, "GET");
        assert_eq!(logs[4].0.response_code, Some(200));
        assert_eq!(logs[4].0.response_body, None);
        assert_eq!(logs[4].0.response_body_bytes, 6);
    }

    #[tokio::test]
    async fn read_error_body_caps_non_2xx_payload_at_64_kib() {
        let app = Router::new().route(
            "/huge-err",
            get(|| async {
                let huge = format!(r#"{{"error":{{"blob":"{}"}}}}"#, "A".repeat(128 * 1024));
                (StatusCode::INTERNAL_SERVER_ERROR, huge)
            }),
        );
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });

        let http = TracedHttpClient::from_client(
            reqwest::Client::builder().no_proxy().build().unwrap(),
        );
        let resp = http
            .get(format!("http://{addr}/huge-err"))
            .send()
            .await
            .unwrap();
        assert_eq!(resp.status(), StatusCode::INTERNAL_SERVER_ERROR);
        let body = resp.read_error_body().await;
        assert_eq!(body.len(), MAX_ERROR_BODY_BYTES);
        assert_eq!(crate::wire_trace::extract_error_detail(&body), None);
    }

    #[tokio::test]
    async fn text_capped_truncates_and_json_capped_rejects_oversized_payload() {
        let app = Router::new()
            .route("/big-html", get(|| async { "X".repeat(2048) }))
            .route(
                "/big-json",
                get(|| async { format!(r#"{{"data":"{}"}}"#, "Y".repeat(2048)) }),
            )
            .route("/ok-json", get(|| async { r#"{"ok":true}"# }));
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });

        let http = TracedHttpClient::from_client(
            reqwest::Client::builder().no_proxy().build().unwrap(),
        );

        let html = http
            .get(format!("http://{addr}/big-html"))
            .send()
            .await
            .unwrap()
            .text_capped(512)
            .await
            .unwrap();
        assert_eq!(html.len(), 512);

        let err = http
            .get(format!("http://{addr}/big-json"))
            .send()
            .await
            .unwrap()
            .json_capped::<serde_json::Value>(512)
            .await
            .unwrap_err();
        assert!(err.contains("超过上限"), "unexpected error: {err}");

        let ok: serde_json::Value = http
            .get(format!("http://{addr}/ok-json"))
            .send()
            .await
            .unwrap()
            .json_capped(512)
            .await
            .unwrap();
        assert_eq!(ok["ok"], json!(true));
    }
}
