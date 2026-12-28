use crate::format::{ProtocolRegistry, StreamDriver};
use crate::headers::parse_retry_after_ms;
use crate::retry::{
    classify_retry, parse_should_retry_header, retry_reason, LlmRetryConfig, RetryDecision,
    DEFAULT_FIRST_BYTE_TIMEOUT, DEFAULT_STREAM_IDLE_TIMEOUT,
};
use crate::types::{ChatStreamEvent, ChatStreamRequest, LlmError};
use crate::util::HostImageEncoderFn;
use crate::wire_trace::{
    build_dedup_json_headers, extract_error_detail, format_http_error, HttpWireTrace,
    SharedWireTrace, WireLogObserver, MAX_ERROR_BODY_BYTES,
};
use eventsource_stream::Eventsource;
use futures_util::StreamExt;
use mio_model::StreamTransportKind;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tokio::sync::mpsc;
use tokio_util::sync::CancellationToken;

fn request_has_unencoded_local_media(request: &ChatStreamRequest) -> bool {
    request.messages.iter().any(|msg| {
        msg.images.iter().any(|img| {
            let has_b64 = img
                .base64_data
                .as_deref()
                .is_some_and(|s| !s.is_empty());
            !has_b64
                && !mio_model::has_http_scheme(&img.url)
                && !mio_model::starts_with_ignore_ascii_case(&img.url, "data:")
        }) || msg.videos.iter().any(|vid| {
            !mio_model::has_http_scheme(&vid.url)
                && !mio_model::starts_with_ignore_ascii_case(&vid.url, "data:")
        })
    })
}

/// 通用异步 LLM 流式客户端：
/// - 共享 `reqwest::Client`（rustls-tls + 连接池）
/// - 双段停滞看门狗（首字节前默认 120s，进流后默认 60s）
/// - `CancellationToken` 协作取消（取消立即中断 socket）
/// - 内置 `LlmRetryPolicy` 瞬态退避重试（已发出内容后绝不重复重试）
#[derive(Clone)]
pub struct LlmClient {
    http: reqwest::Client,
    first_byte_timeout: Duration,
    stream_idle_timeout: Duration,
    wire_observer: Option<WireLogObserver>,
    registry: Arc<ProtocolRegistry>,
    host_image_encoder: Option<HostImageEncoderFn>,
}

impl std::fmt::Debug for LlmClient {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("LlmClient")
            .field("first_byte_timeout", &self.first_byte_timeout)
            .field("stream_idle_timeout", &self.stream_idle_timeout)
            .field("has_wire_observer", &self.wire_observer.is_some())
            .field("has_host_image_encoder", &self.host_image_encoder.is_some())
            .field("registry", &self.registry)
            .finish()
    }
}

impl Default for LlmClient {
    fn default() -> Self {
        Self::new().expect("failed to initialize default reqwest client")
    }
}

impl LlmClient {
    pub fn new() -> Result<Self, LlmError> {
        // 仅允许同源（同主机 + 同端口）且不降级 HTTPS→HTTP 的最多 5 次重定向，
        // 防止恶意/错配 3xx 将 x-goog-api-key / x-api-key 泄漏给跨域名或跨端口主机
        let redirect_policy = reqwest::redirect::Policy::custom(|attempt| {
            if attempt.previous().len() >= 5 {
                return attempt.error("too many redirects");
            }
            if let Some(prev) = attempt.previous().last() {
                let same_host = prev.host_str().zip(attempt.url().host_str()).is_some_and(
                    |(a, b)| a.eq_ignore_ascii_case(b),
                );
                let same_port =
                    prev.port_or_known_default() == attempt.url().port_or_known_default();
                let downgraded = prev.scheme() == "https" && attempt.url().scheme() != "https";
                if !same_host || !same_port || downgraded {
                    return attempt.stop();
                }
            }
            attempt.follow()
        });
        let http = reqwest::Client::builder()
            .connect_timeout(Duration::from_secs(30))
            .pool_idle_timeout(Duration::from_secs(90))
            .tcp_keepalive(Duration::from_secs(30))
            .redirect(redirect_policy)
            .build()
            .map_err(|e| LlmError::Network(crate::traced_http::format_reqwest_error(&e)))?;
        Ok(Self {
            http,
            first_byte_timeout: DEFAULT_FIRST_BYTE_TIMEOUT,
            stream_idle_timeout: DEFAULT_STREAM_IDLE_TIMEOUT,
            wire_observer: None,
            registry: Arc::new(ProtocolRegistry::with_builtins()),
            host_image_encoder: None,
        })
    }

    pub fn with_host_image_encoder(mut self, encoder: Option<HostImageEncoderFn>) -> Self {
        self.host_image_encoder = encoder;
        self
    }

    pub fn host_image_encoder(&self) -> Option<&HostImageEncoderFn> {
        self.host_image_encoder.as_ref()
    }

    pub fn with_registry(mut self, registry: Arc<ProtocolRegistry>) -> Self {
        self.registry = registry;
        self
    }

    pub fn registry(&self) -> &Arc<ProtocolRegistry> {
        &self.registry
    }

    pub fn with_wire_observer(mut self, observer: WireLogObserver) -> Self {
        self.wire_observer = Some(observer);
        self
    }

    pub fn wire_observer(&self) -> Option<&WireLogObserver> {
        self.wire_observer.as_ref()
    }

    pub fn with_timeouts(
        mut self,
        first_byte_timeout: Duration,
        stream_idle_timeout: Duration,
    ) -> Self {
        self.first_byte_timeout = first_byte_timeout;
        self.stream_idle_timeout = stream_idle_timeout;
        self
    }

    pub fn http_client(&self) -> &reqwest::Client {
        &self.http
    }

    /// 返回绑定同一连接池与全局线抓包观察器的统一出站 HTTP 客户端。
    pub fn traced_http(&self) -> crate::traced_http::TracedHttpClient {
        crate::traced_http::TracedHttpClient::new(self.http.clone(), self.wire_observer.clone())
    }

    /// 远端批量文本向量嵌入（OpenAI `/embeddings` 与 Gemini `batchEmbedContents`）。
    pub async fn embed_texts(
        &self,
        provider: &mio_model::Provider,
        model_wire_id: &str,
        inputs: &[String],
        dimensions: Option<i32>,
    ) -> Result<Vec<Vec<f32>>, LlmError> {
        crate::embeddings::embed_texts_with_observer(
            &self.http,
            provider,
            model_wire_id,
            inputs,
            dimensions,
            None,
            self.wire_observer.as_ref(),
        )
        .await
    }

    /// 远端批量文本向量嵌入（支持显式 `EmbeddingInputType` 区分文档入库与查询检索）。
    pub async fn embed_texts_with_type(
        &self,
        provider: &mio_model::Provider,
        model_wire_id: &str,
        inputs: &[String],
        dimensions: Option<i32>,
        input_type: Option<crate::embeddings::EmbeddingInputType>,
    ) -> Result<Vec<Vec<f32>>, LlmError> {
        crate::embeddings::embed_texts_with_observer(
            &self.http,
            provider,
            model_wire_id,
            inputs,
            dimensions,
            input_type,
            self.wire_observer.as_ref(),
        )
        .await
    }

    /// 远端文档精排打分（Cohere / Jina / SiliconFlow / BGE 兼容 `/rerank`）。
    pub async fn rerank_documents(
        &self,
        provider: &mio_model::Provider,
        model_wire_id: &str,
        query: &str,
        documents: &[String],
        top_n: usize,
    ) -> Result<Vec<crate::embeddings::RerankItem>, LlmError> {
        crate::embeddings::rerank_documents_with_observer(
            &self.http,
            provider,
            model_wire_id,
            query,
            documents,
            top_n,
            self.wire_observer.as_ref(),
        )
        .await
    }

    /// 便捷后台单次文本补全（复用全四家流式协议与重试，聚合最终输出正文）。
    pub async fn collect_text(
        &self,
        request: &ChatStreamRequest,
        cancel: CancellationToken,
        retry_config: &LlmRetryConfig,
    ) -> Result<String, LlmError> {
        let (tx, mut rx) = mpsc::channel(128);
        let req = request.clone();
        let client = self.clone();
        let retry = retry_config.clone();
        let handle = tokio::spawn(async move {
            client
                .stream_with_retry(&req, cancel, &retry, &tx, |_, _, _| {})
                .await
        });
        let mut out = String::new();
        let mut stream_err: Option<String> = None;
        while let Some(ev) = rx.recv().await {
            match ev {
                ChatStreamEvent::TextDelta(t) => out.push_str(&t),
                ChatStreamEvent::Failed { message, .. } => {
                    stream_err = Some(message);
                }
                _ => {}
            }
        }
        handle
            .await
            .map_err(|e| LlmError::Network(e.to_string()))??;
        if let Some(msg) = stream_err {
            return Err(LlmError::Protocol(msg));
        }
        Ok(out)
    }

    /// 启动带瞬态重试的异步流，通过 `mpsc::Receiver<ChatStreamEvent>` 持续吐出归一化事件。
    pub fn stream(
        &self,
        request: ChatStreamRequest,
        cancel: CancellationToken,
        retry_config: LlmRetryConfig,
    ) -> mpsc::Receiver<ChatStreamEvent> {
        let client = self.clone();
        let (tx, rx) = mpsc::channel(128);
        tokio::spawn(async move {
            let _ = client
                .stream_with_retry(&request, cancel, &retry_config, &tx, |_, _, _| {})
                .await;
        });
        rx
    }

    /// 执行带自动瞬态重试的流式补全，支持传入 `on_retry(attempt, reason, delay)` 回调用于 UI 展示。
    pub async fn stream_with_retry<F>(
        &self,
        request: &ChatStreamRequest,
        cancel: CancellationToken,
        retry_config: &LlmRetryConfig,
        tx: &mpsc::Sender<ChatStreamEvent>,
        on_retry: F,
    ) -> Result<(), LlmError>
    where
        F: FnMut(u32, String, Duration),
    {
        self.stream_with_retry_traced(request, cancel, retry_config, tx, None, on_retry)
            .await
    }

    /// 执行带自动瞬态重试与真实 HTTP 线协议抓包的流式补全。
    pub async fn stream_with_retry_traced<F>(
        &self,
        request: &ChatStreamRequest,
        cancel: CancellationToken,
        retry_config: &LlmRetryConfig,
        tx: &mpsc::Sender<ChatStreamEvent>,
        wire_trace: Option<SharedWireTrace>,
        mut on_retry: F,
    ) -> Result<(), LlmError>
    where
        F: FnMut(u32, String, Duration),
    {
        let caller_traced = wire_trace.is_some();
        let effective_trace: Option<SharedWireTrace> = wire_trace.or_else(|| {
            self.wire_observer
                .as_ref()
                .map(|_| Arc::new(Mutex::new(HttpWireTrace::default())))
        });
        let mut retries_so_far: u32 = 0;
        loop {
            let mut emitted_content = false;
            let attempt_started = Instant::now();
            match self
                .stream_once_inner(
                    request,
                    cancel.clone(),
                    tx,
                    &mut emitted_content,
                    effective_trace.as_ref(),
                )
                .await
            {
                Ok(()) => {
                    if !caller_traced {
                        if let (Some(obs), Some(wt)) = (&self.wire_observer, &effective_trace) {
                            if let Ok(snap) = wt.lock().map(|g| g.clone()) {
                                obs(snap, attempt_started.elapsed().as_millis() as i64, None);
                            }
                        }
                    }
                    return Ok(());
                }
                Err(LlmError::Cancelled) => {
                    if !caller_traced {
                        if let (Some(obs), Some(wt)) = (&self.wire_observer, &effective_trace) {
                            if let Ok(snap) = wt.lock().map(|g| g.clone()) {
                                obs(
                                    snap,
                                    attempt_started.elapsed().as_millis() as i64,
                                    Some("cancelled"),
                                );
                            }
                        }
                    }
                    return Err(LlmError::Cancelled);
                }
                Err(err) => match classify_retry(&err, emitted_content, retries_so_far, retry_config)
                {
                    RetryDecision::Retry(delay) => {
                        // 重试前将本次失败尝试写入全局抓包，避免被下一次重试覆盖丢失 429/5xx 现场
                        if let (Some(obs), Some(wt)) = (&self.wire_observer, &effective_trace) {
                            if let Ok(snap) = wt.lock().map(|g| g.clone()) {
                                let err_text = err.to_string();
                                obs(
                                    snap,
                                    attempt_started.elapsed().as_millis() as i64,
                                    Some(&err_text),
                                );
                            }
                        }
                        retries_so_far += 1;
                        let reason = retry_reason(&err);
                        tracing::warn!(
                            attempt = retries_so_far,
                            delay_ms = delay.as_millis() as u64,
                            reason = %reason,
                            "LLM 请求瞬态失败，准备重试"
                        );
                        on_retry(retries_so_far, reason, delay);
                        tokio::select! {
                            _ = cancel.cancelled() => return Err(LlmError::Cancelled),
                            _ = tokio::time::sleep(delay) => {}
                        }
                    }
                    RetryDecision::Stop => {
                        if !caller_traced {
                            if let (Some(obs), Some(wt)) = (&self.wire_observer, &effective_trace) {
                                if let Ok(snap) = wt.lock().map(|g| g.clone()) {
                                    let err_text = err.to_string();
                                    obs(
                                        snap,
                                        attempt_started.elapsed().as_millis() as i64,
                                        Some(&err_text),
                                    );
                                }
                            }
                        }
                        let fail_event = error_to_failed_event(&err);
                        let _ = tx.send(fail_event).await;
                        return Err(err);
                    }
                },
            }
        }
    }

    /// 单次 HTTP + SSE 流式拉取（不做重试），实时追踪 `emitted_content` 守卫。
    pub async fn stream_once(
        &self,
        request: &ChatStreamRequest,
        cancel: CancellationToken,
        tx: &mpsc::Sender<ChatStreamEvent>,
        emitted_content: &mut bool,
    ) -> Result<(), LlmError> {
        self.stream_once_inner(request, cancel, tx, emitted_content, None)
            .await
    }

    async fn stream_once_inner(
        &self,
        request: &ChatStreamRequest,
        cancel: CancellationToken,
        tx: &mpsc::Sender<ChatStreamEvent>,
        emitted_content: &mut bool,
        wire_trace: Option<&SharedWireTrace>,
    ) -> Result<(), LlmError> {
        let profile = request.effective_profile();
        if profile.transport == StreamTransportKind::WebSocket {
            return Err(LlmError::UnsupportedTransport(
                "WebSocket 传输模式当前仅提供离线帧构造，尚未启用运行时连接".into(),
            ));
        }
        let format = self.registry.resolve(request).ok_or_else(|| {
            LlmError::Protocol(format!(
                "未注册的协议驱动：{}",
                request.provider.provider_type.as_db_str()
            ))
        })?;
        let spec = if request_has_unencoded_local_media(request) {
            let fmt = Arc::clone(&format);
            let req_owned = request.clone();
            let enc = self.host_image_encoder.clone();
            tokio::task::spawn_blocking(move || {
                fmt.build_request_with_encoder(&req_owned, enc.as_ref())
            })
            .await
            .map_err(|e| LlmError::Protocol(format!("编码本地媒体请求失败：{e}")))?
        } else {
            format.build_request_with_encoder(request, self.host_image_encoder.as_ref())
        };

        let headers = build_dedup_json_headers(&spec.headers);
        let body_bytes = serde_json::to_vec(&spec.body)
            .map_err(|e| LlmError::Protocol(format!("序列化请求体失败：{e}")))?;

        if let Some(wt) = wire_trace {
            if let Ok(mut guard) = wt.lock() {
                guard.record_request("POST", &spec.url, &headers, &body_bytes);
            }
        }

        let req_builder = self.http.post(&spec.url).headers(headers).body(body_bytes);

        let response = tokio::select! {
            biased;
            _ = cancel.cancelled() => return Err(LlmError::Cancelled),
            res = tokio::time::timeout(self.first_byte_timeout, req_builder.send()) => {
                match res {
                    Ok(Ok(resp)) => resp,
                    Ok(Err(err)) => return Err(classify_reqwest_error(err)),
                    Err(_) => return Err(LlmError::Timeout("等待模型首字节超时".to_string())),
                }
            }
        };

        let status = response.status();
        if let Some(wt) = wire_trace {
            if let Ok(mut guard) = wt.lock() {
                guard.record_response_head(status.as_u16(), response.headers());
            }
        }

        if !status.is_success() {
            let code = status.as_u16();
            let retry_after_ms = parse_retry_after_ms(
                response
                    .headers()
                    .get("retry-after")
                    .and_then(|v| v.to_str().ok()),
            );
            let should_retry = parse_should_retry_header(response.headers());
            let err_body = read_capped_error_body(response).await;
            if let Some(wt) = wire_trace {
                if let Ok(mut guard) = wt.lock() {
                    guard.append_response_chunk(&err_body);
                }
            }
            let message = format_http_error(code, &err_body);
            return Err(LlmError::HttpStatus {
                status_code: code,
                message,
                retry_after_ms,
                should_retry,
                body: (!err_body.is_empty()).then_some(err_body),
            });
        }

        let mut driver = StreamDriver::new(format);
        // 仅采样前 4 KiB 原始响应字节：当代理网关返回 HTTP 200 非 SSE 载荷（如 JSON 错误体或 HTML 502 页）
        // 导致 eventsource 未解析出任何帧时，还原真实错误并写入抓包，不中断正常流式解析。
        const RAW_HEAD_PEEK_CAP: usize = 4096;
        let raw_head: Arc<Mutex<Vec<u8>>> = Arc::new(Mutex::new(Vec::new()));
        let raw_head_tap = Arc::clone(&raw_head);
        let mut es_stream = response
            .bytes_stream()
            .inspect(move |res| {
                if let Ok(bytes) = res {
                    if let Ok(mut buf) = raw_head_tap.lock() {
                        if buf.len() < RAW_HEAD_PEEK_CAP {
                            let take = (RAW_HEAD_PEEK_CAP - buf.len()).min(bytes.len());
                            buf.extend_from_slice(&bytes[..take]);
                        }
                    }
                }
            })
            .eventsource();
        let mut saw_first_event = false;

        loop {
            let timeout = if saw_first_event {
                self.stream_idle_timeout
            } else {
                self.first_byte_timeout
            };

            let next_item = tokio::select! {
                biased;
                _ = cancel.cancelled() => return Err(LlmError::Cancelled),
                res = tokio::time::timeout(timeout, es_stream.next()) => {
                    match res {
                        Ok(item) => item,
                        Err(_) => {
                            let label = if saw_first_event {
                                "流式响应长时间停滞"
                            } else {
                                "等待模型首字节超时"
                            };
                            return Err(LlmError::Timeout(label.to_string()));
                        }
                    }
                }
            };

            let Some(item) = next_item else {
                break;
            };

            let sse = item.map_err(|err| {
                let detail = match &err {
                    eventsource_stream::EventStreamError::Transport(re) => {
                        crate::traced_http::format_reqwest_error(re)
                    }
                    other => crate::traced_http::format_std_error(other),
                };
                LlmError::Network(detail)
            })?;
            saw_first_event = true;

            if let Some(wt) = wire_trace {
                if let Ok(mut guard) = wt.lock() {
                    if !sse.event.is_empty() && sse.event != "message" {
                        guard.append_response_chunk("event: ");
                        guard.append_response_chunk(&sse.event);
                        guard.append_response_chunk("\n");
                    }
                    if !sse.id.is_empty() {
                        guard.append_response_chunk("id: ");
                        guard.append_response_chunk(&sse.id);
                        guard.append_response_chunk("\n");
                    }
                    guard.append_response_chunk("data: ");
                    guard.append_response_chunk(&sse.data);
                    guard.append_response_chunk("\n\n");
                }
            }

            let event_name =
                (!sse.event.is_empty() && sse.event != "message").then_some(sse.event.as_str());
            let event_id = (!sse.id.is_empty()).then_some(sse.id.as_str());
            let (events, should_stop) = driver.feed_sse_event(event_name, event_id, &sse.data);
            for ev in events {
                if ev.is_emitted_content() {
                    *emitted_content = true;
                }
                if tx.send(ev).await.is_err() {
                    return Err(LlmError::Cancelled);
                }
            }
            if should_stop {
                break;
            }
        }

        if !saw_first_event {
            let head_bytes = raw_head
                .lock()
                .map(|g| g.clone())
                .unwrap_or_default();
            if !head_bytes.is_empty() {
                let head_text = String::from_utf8_lossy(&head_bytes);
                if let Some(wt) = wire_trace {
                    if let Ok(mut guard) = wt.lock() {
                        guard.append_response_chunk(&head_text);
                    }
                }
                if let Some(detail) = extract_error_detail(&head_text) {
                    return Err(LlmError::Protocol(format!("上游返回非流式错误：{detail}")));
                }
                let snippet: String = head_text.trim().chars().take(200).collect();
                if !snippet.is_empty() {
                    return Err(LlmError::Protocol(format!(
                        "上游返回非 SSE 响应：{snippet}"
                    )));
                }
            }
        }

        for ev in driver.finish() {
            match ev {
                ChatStreamEvent::Failed {
                    message,
                    status_code: Some(code),
                    retry_after_ms,
                } => {
                    return Err(LlmError::HttpStatus {
                        status_code: code,
                        message,
                        retry_after_ms,
                        should_retry: None,
                        body: None,
                    });
                }
                ChatStreamEvent::Failed { message, .. } => {
                    return Err(LlmError::Protocol(message));
                }
                other => {
                    if other.is_emitted_content() {
                        *emitted_content = true;
                    }
                    if tx.send(other).await.is_err() {
                        return Err(LlmError::Cancelled);
                    }
                }
            }
        }

        Ok(())
    }
}

pub fn classify_reqwest_error(err: impl Into<crate::traced_http::TracedHttpError>) -> LlmError {
    let err = err.into();
    let detail = crate::traced_http::format_reqwest_error(err.as_reqwest());
    if err.is_builder() {
        LlmError::InvalidUrl(detail)
    } else if err.is_timeout() {
        LlmError::Timeout(detail)
    } else if err.is_connect() {
        LlmError::Connect(detail)
    } else {
        LlmError::Network(detail)
    }
}

pub(crate) async fn read_capped_error_body(mut response: reqwest::Response) -> String {
    let mut buf = Vec::new();
    let deadline = tokio::time::Instant::now() + Duration::from_secs(5);
    while buf.len() < MAX_ERROR_BODY_BYTES {
        let remain = deadline.saturating_duration_since(tokio::time::Instant::now());
        if remain.is_zero() {
            break;
        }
        match tokio::time::timeout(remain, response.chunk()).await {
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

fn error_to_failed_event(err: &LlmError) -> ChatStreamEvent {
    match err {
        LlmError::HttpStatus {
            status_code,
            message,
            retry_after_ms,
            ..
        } => ChatStreamEvent::Failed {
            message: message.clone(),
            status_code: Some(*status_code),
            retry_after_ms: *retry_after_ms,
        },
        LlmError::UnsupportedTransport(reason) => {
            ChatStreamEvent::failed(format!("不支持的传输模式: {reason}"))
        }
        other => ChatStreamEvent::failed(other.to_string()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::types::PromptMessage;
    use axum::body::Body;
    use axum::http::{header, StatusCode};
    use axum::response::{IntoResponse, Response};
    use axum::routing::post;
    use axum::Router;
    use mio_model::{Provider, ProviderKind, ProviderType};
    use std::collections::BTreeMap;
    use std::sync::atomic::{AtomicU32, Ordering};
    use tokio::net::TcpListener;

    fn test_claude_request(base_url: String) -> ChatStreamRequest {
        ChatStreamRequest {
            messages: vec![PromptMessage::text("user", "ping")],
            model_id: "claude-sonnet-4-5".into(),
            provider: Provider {
                id: "prov-claude".into(),
                name: "Claude Mock".into(),
                provider_type: ProviderType::Claude,
                base_url,
                api_key: "sk-ant-mock".into(),
                path: String::new(),
                enabled: true,
                kind: ProviderKind::Model,
                thinking_passback: true,
                protocol_config: String::new(),
            },
            max_tokens: Some(128),
            tools: Vec::new(),
            temperature: None,
            top_p: None,
            extra_body: None,
            extra_headers: BTreeMap::new(),
            video_input_format: None,
            native_web_search: None,
            disable_tool_calls: false,
            stream: true,
            resolved_profile: None,
            server_state_resume: None,
        }
    }

    fn fast_retry_config() -> LlmRetryConfig {
        LlmRetryConfig {
            max_retries: 2,
            backoff_base_ms: 10,
            backoff_cap_ms: 30,
            ..LlmRetryConfig::default()
        }
    }

    fn test_client() -> LlmClient {
        LlmClient::new()
            .unwrap()
            .with_timeouts(Duration::from_secs(5), Duration::from_secs(5))
    }

    #[tokio::test]
    async fn mock_server_529_with_should_retry_false_stops_without_retry() {
        let attempts = Arc::new(AtomicU32::new(0));
        let counter = attempts.clone();

        let app = Router::new().route(
            "/messages",
            post(move || {
                let counter = counter.clone();
                async move {
                    counter.fetch_add(1, Ordering::SeqCst);
                    Response::builder()
                        .status(StatusCode::from_u16(529).unwrap())
                        .header("x-should-retry", "false")
                        .body(Body::from(
                            r#"{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}"#,
                        ))
                        .unwrap()
                }
            }),
        );

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });

        let req = test_claude_request(format!("http://{addr}"));
        let (tx, _rx) = mpsc::channel(16);
        let mut retry_callbacks = 0u32;
        let err = test_client()
            .stream_with_retry(
                &req,
                CancellationToken::new(),
                &fast_retry_config(),
                &tx,
                |_, _, _| retry_callbacks += 1,
            )
            .await
            .expect_err("529 with x-should-retry: false must fail immediately");
        assert!(matches!(
            err,
            LlmError::HttpStatus {
                status_code: 529,
                should_retry: Some(false),
                ..
            }
        ));
        assert_eq!(attempts.load(Ordering::SeqCst), 1, "must make exact 1 request");
        assert_eq!(retry_callbacks, 0, "must perform 0 retries");
    }

    #[tokio::test]
    async fn mock_server_529_without_should_retry_retries_and_succeeds() {
        let attempts = Arc::new(AtomicU32::new(0));
        let counter = attempts.clone();

        let app = Router::new().route(
            "/messages",
            post(move || {
                let counter = counter.clone();
                async move {
                    let n = counter.fetch_add(1, Ordering::SeqCst);
                    if n == 0 {
                        return Response::builder()
                            .status(StatusCode::from_u16(529).unwrap())
                            .body(Body::from(
                                r#"{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}"#,
                            ))
                            .unwrap();
                    }
                    let sse = concat!(
                        "data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}\n\n",
                        "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"已恢复\"}}\n\n",
                        "data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"},\"usage\":{\"output_tokens\":3}}\n\n",
                        "data: {\"type\":\"message_stop\"}\n\n"
                    );
                    Response::builder()
                        .status(StatusCode::OK)
                        .header(header::CONTENT_TYPE, "text/event-stream")
                        .body(Body::from(sse))
                        .unwrap()
                        .into_response()
                }
            }),
        );

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });

        let req = test_claude_request(format!("http://{addr}"));
        let (tx, mut rx) = mpsc::channel(16);
        let mut reasons = Vec::new();
        test_client()
            .stream_with_retry(
                &req,
                CancellationToken::new(),
                &fast_retry_config(),
                &tx,
                |_, reason, _| reasons.push(reason),
            )
            .await
            .expect("529 without x-should-retry must retry and succeed on attempt 2");
        drop(tx);

        let mut text = String::new();
        let mut saw_done = false;
        while let Some(ev) = rx.recv().await {
            match ev {
                ChatStreamEvent::TextDelta(t) => text.push_str(&t),
                ChatStreamEvent::Done { .. } => saw_done = true,
                _ => {}
            }
        }
        assert_eq!(attempts.load(Ordering::SeqCst), 2, "must succeed on attempt 2");
        assert_eq!(reasons, vec!["529 服务过载".to_string()]);
        assert_eq!(text, "已恢复");
        assert!(saw_done);
    }

    #[tokio::test]
    async fn mock_server_429_spend_limit_stops_even_with_should_retry_true() {
        let attempts = Arc::new(AtomicU32::new(0));
        let counter = attempts.clone();

        let app = Router::new().route(
            "/messages",
            post(move || {
                let counter = counter.clone();
                async move {
                    counter.fetch_add(1, Ordering::SeqCst);
                    Response::builder()
                        .status(StatusCode::TOO_MANY_REQUESTS)
                        .header("x-should-retry", "true")
                        .header("retry-after", "0")
                        .body(Body::from(
                            r#"{"type":"error","error":{"type":"rate_limit_error","code":"enforced_spend_limit_reached","message":"spend limit"}}"#,
                        ))
                        .unwrap()
                }
            }),
        );

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });

        let req = test_claude_request(format!("http://{addr}"));
        let (tx, _rx) = mpsc::channel(16);
        let mut retry_callbacks = 0u32;
        let err = test_client()
            .stream_with_retry(
                &req,
                CancellationToken::new(),
                &fast_retry_config(),
                &tx,
                |_, _, _| retry_callbacks += 1,
            )
            .await
            .expect_err("429 enforced_spend_limit_reached must fail without retrying");
        assert!(matches!(
            err,
            LlmError::HttpStatus {
                status_code: 429,
                should_retry: Some(true),
                body: Some(_),
                ..
            }
        ));
        let displayed = err.to_string();
        assert!(
            !displayed.contains('{') && !displayed.contains("enforced_spend_limit_reached"),
            "Display must not leak raw JSON body: {displayed}"
        );
        assert_eq!(attempts.load(Ordering::SeqCst), 1, "must make exact 1 request");
        assert_eq!(retry_callbacks, 0, "must perform 0 retries");
    }

    #[tokio::test]
    async fn mock_server_429_with_should_retry_false_stops_without_retry() {
        let attempts = Arc::new(AtomicU32::new(0));
        let counter = attempts.clone();

        let app = Router::new().route(
            "/messages",
            post(move || {
                let counter = counter.clone();
                async move {
                    counter.fetch_add(1, Ordering::SeqCst);
                    Response::builder()
                        .status(StatusCode::TOO_MANY_REQUESTS)
                        .header("x-should-retry", "FALSE")
                        .body(Body::from(
                            r#"{"type":"error","error":{"type":"rate_limit_error","message":"hard limit"}}"#,
                        ))
                        .unwrap()
                }
            }),
        );

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });

        let req = test_claude_request(format!("http://{addr}"));
        let (tx, _rx) = mpsc::channel(16);
        let err = test_client()
            .stream_with_retry(
                &req,
                CancellationToken::new(),
                &fast_retry_config(),
                &tx,
                |_, _, _| {},
            )
            .await
            .expect_err("429 with x-should-retry: FALSE must fail without retrying");
        assert!(matches!(err, LlmError::HttpStatus { status_code: 429, .. }));
        assert_eq!(attempts.load(Ordering::SeqCst), 1, "must make exact 1 request");
    }

    #[tokio::test]
    async fn websocket_transport_returns_unsupported_transport_without_retry() {
        let mut req_profile = test_claude_request("http://127.0.0.1:9".into());
        let mut ws_prof = mio_model::DialectProfile::default_for(ProviderType::Claude);
        ws_prof.transport = StreamTransportKind::WebSocket;
        req_profile.resolved_profile = Some(ws_prof);

        let (tx, mut rx) = mpsc::channel(8);
        let mut retries = 0u32;
        let err = test_client()
            .stream_with_retry(
                &req_profile,
                CancellationToken::new(),
                &fast_retry_config(),
                &tx,
                |_, _, _| retries += 1,
            )
            .await
            .expect_err("WebSocket transport must return UnsupportedTransport");
        assert!(matches!(err, LlmError::UnsupportedTransport(_)));
        assert_eq!(retries, 0);
        let ev = rx.recv().await.expect("must emit Failed event");
        assert!(matches!(
            ev,
            ChatStreamEvent::Failed { message, status_code: None, .. }
                if message.contains("不支持的传输模式")
        ));

        // 同步验证未预解析 resolved_profile 时，从 provider.protocol_config 解析到的 WebSocket 同样阻断
        let mut req_raw = test_claude_request("http://127.0.0.1:9".into());
        req_raw.provider.protocol_config = r#"{"transport":"web_socket"}"#.into();
        let (tx2, _rx2) = mpsc::channel(8);
        let err2 = test_client()
            .stream_with_retry(
                &req_raw,
                CancellationToken::new(),
                &fast_retry_config(),
                &tx2,
                |_, _, _| {},
            )
            .await
            .expect_err("protocol_config web_socket must also fail");
        assert!(matches!(err2, LlmError::UnsupportedTransport(_)));
    }

    #[tokio::test]
    async fn custom_protocol_registry_injection_forwards_sse_event_and_id() {
        use crate::format::{ChatStreamFormat, HttpRequestSpec};
        use crate::types::TokenUsage;
        use serde_json::{json, Map, Value};

        struct CustomSseFormat;
        impl ChatStreamFormat for CustomSseFormat {
            fn build_request(&self, request: &ChatStreamRequest) -> HttpRequestSpec {
                HttpRequestSpec {
                    url: format!("{}/custom-stream", request.provider.request_base_url()),
                    headers: vec![("Content-Type".into(), "application/json".into())],
                    body: json!({ "model": request.model_id }),
                }
            }

            fn parse_delta(&self, _frame: &Map<String, Value>) -> Vec<ChatStreamEvent> {
                Vec::new()
            }

            fn parse_sse_frame(
                &self,
                event: Option<&str>,
                id: Option<&str>,
                frame: &Map<String, Value>,
            ) -> Vec<ChatStreamEvent> {
                match event {
                    Some("custom.chunk") => {
                        let txt = frame.get("msg").and_then(Value::as_str).unwrap_or("");
                        let tag = id.unwrap_or("no-id");
                        vec![ChatStreamEvent::TextDelta(format!("{tag}:{txt}"))]
                    }
                    Some("custom.done") => vec![ChatStreamEvent::done()],
                    _ => Vec::new(),
                }
            }

            fn parse_usage(&self, _frame: &Map<String, Value>) -> Option<TokenUsage> {
                None
            }
        }

        let app = Router::new().route(
            "/custom-stream",
            post(|| async {
                let sse = concat!(
                    "event: custom.chunk\n",
                    "id: evt-77\n",
                    "data: {\"msg\":\"ok\"}\n\n",
                    "event: custom.done\n",
                    "id: evt-78\n",
                    "data: {}\n\n"
                );
                Response::builder()
                    .status(StatusCode::OK)
                    .header(header::CONTENT_TYPE, "text/event-stream")
                    .body(Body::from(sse))
                    .unwrap()
                    .into_response()
            }),
        );

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });

        let registry = ProtocolRegistry::with_builtins();
        registry.register("custom_sse", Arc::new(CustomSseFormat));
        registry.register_matcher(50, "custom_sse", |r| r.model_id == "custom-model");

        let client = test_client().with_registry(Arc::new(registry));
        let mut req = test_claude_request(format!("http://{addr}"));
        req.model_id = "custom-model".into();

        let text = client
            .collect_text(&req, CancellationToken::new(), &fast_retry_config())
            .await
            .expect("custom registry stream must succeed");
        assert_eq!(text, "evt-77:ok");
    }

    #[tokio::test]
    async fn http_200_non_sse_json_error_surfaces_upstream_error_and_records_wire_trace() {
        let app = Router::new().route(
            "/messages",
            post(|| async {
                Response::builder()
                    .status(StatusCode::OK)
                    .header(header::CONTENT_TYPE, "application/json")
                    .body(Body::from(r#"{"error":{"message":"Quota exceeded on proxy"}}"#))
                    .unwrap()
                    .into_response()
            }),
        );
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });

        let client = test_client();
        let req = test_claude_request(format!("http://{addr}"));
        let trace = Arc::new(Mutex::new(HttpWireTrace::default()));
        let (tx, _rx) = mpsc::channel(16);
        let err = client
            .stream_with_retry_traced(
                &req,
                CancellationToken::new(),
                &fast_retry_config(),
                &tx,
                Some(Arc::clone(&trace)),
                |_, _, _| {},
            )
            .await
            .expect_err("HTTP 200 JSON error must fail with upstream detail");

        let msg = err.to_string();
        assert!(
            msg.contains("Quota exceeded on proxy"),
            "expected upstream error message, got: {msg}"
        );
        let recorded = trace.lock().unwrap().response_body.clone().unwrap_or_default();
        assert!(
            recorded.contains("Quota exceeded on proxy"),
            "expected wire_trace to capture non-SSE body, got: {recorded}"
        );
    }

    #[tokio::test]
    async fn collect_text_returns_err_when_sse_stream_emits_partial_text_then_failed_event() {
        let sse_body = concat!(
            "event: content_block_delta\n",
            "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"partial summary\"}}\n\n",
            "event: message_delta\n",
            "data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"max_tokens\"}}\n\n",
            "event: message_stop\n",
            "data: {\"type\":\"message_stop\"}\n\n"
        );
        let app = Router::new().route(
            "/messages",
            post(move || async move {
                Response::builder()
                    .status(StatusCode::OK)
                    .header(header::CONTENT_TYPE, "text/event-stream")
                    .body(Body::from(sse_body))
                    .unwrap()
                    .into_response()
            }),
        );
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });

        let client = test_client();
        let req = test_claude_request(format!("http://{addr}"));
        let err = client
            .collect_text(&req, CancellationToken::new(), &fast_retry_config())
            .await
            .expect_err("truncated max_tokens SSE stream must fail collect_text instead of returning partial text");
        assert!(
            err.to_string().contains("max_tokens"),
            "expected max_tokens reason, got: {err}"
        );
    }
}
