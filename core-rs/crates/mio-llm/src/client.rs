use crate::format::{format_for, StreamDriver};
use crate::retry::{
    classify_retry, retry_reason, LlmRetryConfig, RetryDecision, DEFAULT_FIRST_BYTE_TIMEOUT,
    DEFAULT_STREAM_IDLE_TIMEOUT,
};
use crate::types::{ChatStreamEvent, ChatStreamRequest, LlmError};
use crate::util::{http_failure_message, parse_retry_after_ms};
use crate::wire_trace::{
    build_dedup_json_headers, extract_error_detail, HttpWireTrace, SharedWireTrace,
    WireLogObserver, MAX_ERROR_BODY_BYTES,
};
use eventsource_stream::Eventsource;
use futures_util::StreamExt;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tokio::sync::mpsc;
use tokio_util::sync::CancellationToken;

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
}

impl std::fmt::Debug for LlmClient {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("LlmClient")
            .field("first_byte_timeout", &self.first_byte_timeout)
            .field("stream_idle_timeout", &self.stream_idle_timeout)
            .field("has_wire_observer", &self.wire_observer.is_some())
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
        // 仅允许同主机且不降级 HTTPS→HTTP 的最多 5 次重定向，防止恶意/错配 3xx 将 x-goog-api-key / x-api-key 泄漏给跨域名主机
        let redirect_policy = reqwest::redirect::Policy::custom(|attempt| {
            if attempt.previous().len() >= 5 {
                return attempt.error("too many redirects");
            }
            if let Some(prev) = attempt.previous().last() {
                let same_host = prev.host_str().zip(attempt.url().host_str()).is_some_and(
                    |(a, b)| a.eq_ignore_ascii_case(b),
                );
                let downgraded = prev.scheme() == "https" && attempt.url().scheme() != "https";
                if !same_host || downgraded {
                    return attempt.stop();
                }
            }
            attempt.follow()
        });
        let http = reqwest::Client::builder()
            .connect_timeout(Duration::from_secs(30))
            .pool_idle_timeout(Duration::from_secs(90))
            .redirect(redirect_policy)
            .build()
            .map_err(|e| LlmError::Network(e.to_string()))?;
        Ok(Self {
            http,
            first_byte_timeout: DEFAULT_FIRST_BYTE_TIMEOUT,
            stream_idle_timeout: DEFAULT_STREAM_IDLE_TIMEOUT,
            wire_observer: None,
        })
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
        while let Some(ev) = rx.recv().await {
            if let ChatStreamEvent::TextDelta(t) = ev {
                out.push_str(&t);
            }
        }
        handle
            .await
            .map_err(|e| LlmError::Network(e.to_string()))??;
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
        let format = format_for(request.provider.provider_type);
        let spec = format.build_request(request);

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
            let err_body = read_capped_error_body(response).await;
            if let Some(wt) = wire_trace {
                if let Ok(mut guard) = wt.lock() {
                    guard.append_response_chunk(&err_body);
                }
            }
            let base_msg = http_failure_message(code);
            let message = match extract_error_detail(&err_body) {
                Some(detail) => format!("{base_msg}：{detail}"),
                None => base_msg,
            };
            return Err(LlmError::HttpStatus {
                status_code: code,
                message,
                retry_after_ms,
            });
        }

        let mut driver = StreamDriver::new(format);
        let mut es_stream = response.bytes_stream().eventsource();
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

            let sse = item.map_err(|err| LlmError::Network(err.to_string()))?;
            saw_first_event = true;

            if let Some(wt) = wire_trace {
                if let Ok(mut guard) = wt.lock() {
                    guard.append_response_chunk("data: ");
                    guard.append_response_chunk(&sse.data);
                    guard.append_response_chunk("\n\n");
                }
            }

            let (events, should_stop) = driver.feed_data(&sse.data);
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

pub fn classify_reqwest_error(err: reqwest::Error) -> LlmError {
    if err.is_builder() {
        LlmError::InvalidUrl(err.to_string())
    } else if err.is_timeout() {
        LlmError::Timeout(err.to_string())
    } else if err.is_connect() {
        LlmError::Connect(err.to_string())
    } else {
        LlmError::Network(err.to_string())
    }
}

async fn read_capped_error_body(mut response: reqwest::Response) -> String {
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
        } => ChatStreamEvent::Failed {
            message: message.clone(),
            status_code: Some(*status_code),
            retry_after_ms: *retry_after_ms,
        },
        other => ChatStreamEvent::failed(other.to_string()),
    }
}
