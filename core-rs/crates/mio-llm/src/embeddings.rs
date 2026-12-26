//! 远端向量嵌入（`/embeddings`、Gemini `batchEmbedContents`）与精排（`/rerank`）纯异步 HTTP 适配。

use crate::client::{classify_reqwest_error, read_capped_error_body};
use crate::retry::parse_should_retry_header;
use crate::types::LlmError;
use crate::util::{auth_headers, resolve_service_api_url};
use crate::wire_trace::{build_dedup_json_headers, format_http_error, HttpWireTrace, WireLogObserver};
use mio_model::{provider_catalog, Provider, ProviderType};
use serde_json::{json, Value};
use std::time::{Duration, Instant};

const EMBEDDING_BATCH_SIZE: usize = 32;
const EMBEDDING_TIMEOUT: Duration = Duration::from_secs(60);
const RERANK_TIMEOUT: Duration = Duration::from_secs(45);
/// 单批嵌入/精排 JSON 响应体上限（16 MiB，防异常大响应 OOM）。
const MAX_EMBEDDING_RESPONSE_BYTES: usize = 16 * 1024 * 1024;

/// 嵌入语义角色（区分文档入库与检索查询，兼容 NVIDIA NIM / Cohere / Jina / Gemini 非对称模型）。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum EmbeddingInputType {
    Passage,
    Query,
}

impl EmbeddingInputType {
    pub fn as_openai_str(self) -> &'static str {
        match self {
            Self::Passage => "passage",
            Self::Query => "query",
        }
    }

    pub fn as_gemini_task_type(self) -> &'static str {
        match self {
            Self::Passage => "RETRIEVAL_DOCUMENT",
            Self::Query => "RETRIEVAL_QUERY",
        }
    }
}

/// 单条精排结果。
#[derive(Debug, Clone)]
pub struct RerankItem {
    pub index: usize,
    pub relevance_score: f32,
}

/// 批量计算文本向量（自动分批防超限；兼容 OpenAI `/embeddings` 与 Gemini `batchEmbedContents`）。
pub async fn embed_texts(
    http: &reqwest::Client,
    provider: &Provider,
    model_wire_id: &str,
    inputs: &[String],
    dimensions: Option<i32>,
) -> Result<Vec<Vec<f32>>, LlmError> {
    embed_texts_with_type(http, provider, model_wire_id, inputs, dimensions, None).await
}

/// 批量计算文本向量（支持显式 `EmbeddingInputType`，自动适配 NVIDIA NIM 等非对称嵌入模型）。
pub async fn embed_texts_with_type(
    http: &reqwest::Client,
    provider: &Provider,
    model_wire_id: &str,
    inputs: &[String],
    dimensions: Option<i32>,
    input_type: Option<EmbeddingInputType>,
) -> Result<Vec<Vec<f32>>, LlmError> {
    embed_texts_with_observer(http, provider, model_wire_id, inputs, dimensions, input_type, None)
        .await
}

pub async fn embed_texts_with_observer(
    http: &reqwest::Client,
    provider: &Provider,
    model_wire_id: &str,
    inputs: &[String],
    dimensions: Option<i32>,
    input_type: Option<EmbeddingInputType>,
    observer: Option<&WireLogObserver>,
) -> Result<Vec<Vec<f32>>, LlmError> {
    if inputs.is_empty() {
        return Ok(Vec::new());
    }
    let mut all = Vec::with_capacity(inputs.len());
    for chunk in inputs.chunks(EMBEDDING_BATCH_SIZE) {
        let mut batch_vecs = match provider.provider_type {
            ProviderType::Google | ProviderType::GeminiInteractions => {
                embed_batch_gemini(http, provider, model_wire_id, chunk, dimensions, input_type, observer)
                    .await?
            }
            ProviderType::OpenAI | ProviderType::OpenAIResponses | ProviderType::Claude => {
                embed_batch_openai(http, provider, model_wire_id, chunk, dimensions, input_type, observer)
                    .await?
            }
        };
        all.append(&mut batch_vecs);
    }
    Ok(all)
}

/// 远端精排重打分（兼容 Cohere / Jina / SiliconFlow / BGE / OpenAI 兼容 `/rerank` 协议）。
pub async fn rerank_documents(
    http: &reqwest::Client,
    provider: &Provider,
    model_wire_id: &str,
    query: &str,
    documents: &[String],
    top_n: usize,
) -> Result<Vec<RerankItem>, LlmError> {
    rerank_documents_with_observer(http, provider, model_wire_id, query, documents, top_n, None)
        .await
}

pub async fn rerank_documents_with_observer(
    http: &reqwest::Client,
    provider: &Provider,
    model_wire_id: &str,
    query: &str,
    documents: &[String],
    top_n: usize,
    observer: Option<&WireLogObserver>,
) -> Result<Vec<RerankItem>, LlmError> {
    if documents.is_empty() {
        return Ok(Vec::new());
    }
    let url = resolve_service_api_url(
        provider,
        provider_catalog::protocol_default_base_url(ProviderType::OpenAI),
        "rerank",
    );
    let body = json!({
        "model": model_wire_id,
        "query": query,
        "documents": documents,
        "top_n": top_n.max(1).min(documents.len()),
        "return_documents": false,
    });
    let resp = send_json_post(http, provider, &url, &body, RERANK_TIMEOUT, observer).await?;
    let arr = resp
        .get("results")
        .or_else(|| resp.get("data"))
        .and_then(Value::as_array)
        .ok_or_else(|| LlmError::Protocol("Rerank 响应缺少 results/data 字段".into()))?;

    let mut out = Vec::with_capacity(arr.len());
    for item in arr {
        let Some(index) = item.get("index").and_then(Value::as_u64) else {
            continue;
        };
        let score = item
            .get("relevance_score")
            .or_else(|| item.get("score"))
            .and_then(Value::as_f64)
            .unwrap_or(0.0) as f32;
        if (index as usize) < documents.len() {
            out.push(RerankItem {
                index: index as usize,
                relevance_score: score,
            });
        }
    }
    out.sort_by(|a, b| b.relevance_score.total_cmp(&a.relevance_score));
    Ok(out)
}

async fn embed_batch_openai(
    http: &reqwest::Client,
    provider: &Provider,
    model_wire_id: &str,
    inputs: &[String],
    dimensions: Option<i32>,
    input_type: Option<EmbeddingInputType>,
    observer: Option<&WireLogObserver>,
) -> Result<Vec<Vec<f32>>, LlmError> {
    let url = resolve_service_api_url(
        provider,
        provider_catalog::protocol_default_base_url(ProviderType::OpenAI),
        "embeddings",
    );
    let mut body = json!({
        "model": model_wire_id,
        "input": inputs,
        "encoding_format": "float",
    });
    if let Some(dim) = dimensions.filter(|d| *d > 0) {
        body["dimensions"] = json!(dim);
    }
    let proactive_asymmetric = needs_asymmetric_input_type(&provider.base_url, model_wire_id);
    let sent_input_type = if proactive_asymmetric {
        let role = input_type.unwrap_or(EmbeddingInputType::Passage);
        body["input_type"] = json!(role.as_openai_str());
        body["truncate"] = json!("END");
        true
    } else {
        false
    };
    let resp = match send_json_post(http, provider, &url, &body, EMBEDDING_TIMEOUT, observer).await {
        Ok(r) => r,
        Err(LlmError::HttpStatus {
            status_code: 400 | 422,
            ref message,
            ..
        }) if sent_input_type && message.to_ascii_lowercase().contains("input_type") => {
            if let Some(obj) = body.as_object_mut() {
                obj.remove("input_type");
                obj.remove("truncate");
            }
            send_json_post(http, provider, &url, &body, EMBEDDING_TIMEOUT, observer).await?
        }
        Err(LlmError::HttpStatus {
            status_code: 400 | 422,
            ref message,
            ..
        }) if !sent_input_type && message.to_ascii_lowercase().contains("input_type") => {
            let role = input_type.unwrap_or(EmbeddingInputType::Passage);
            body["input_type"] = json!(role.as_openai_str());
            send_json_post(http, provider, &url, &body, EMBEDDING_TIMEOUT, observer).await?
        }
        Err(err) => return Err(err),
    };
    let data = resp
        .get("data")
        .and_then(Value::as_array)
        .ok_or_else(|| LlmError::Protocol("Embeddings 响应缺少 data 数组".into()))?;
    if data.len() != inputs.len() {
        return Err(LlmError::Protocol(format!(
            "Embeddings 返回向量数量（{}）与输入条数（{}）不一致",
            data.len(),
            inputs.len()
        )));
    }

    let mut indexed: Vec<(usize, Vec<f32>)> = Vec::with_capacity(data.len());
    for (fallback_idx, item) in data.iter().enumerate() {
        let idx = item
            .get("index")
            .and_then(Value::as_u64)
            .map(|n| n as usize)
            .unwrap_or(fallback_idx);
        let vec = parse_f32_array(item.get("embedding"))?;
        indexed.push((idx, vec));
    }
    indexed.sort_by_key(|(idx, _)| *idx);
    Ok(indexed.into_iter().map(|(_, v)| v).collect())
}

fn needs_asymmetric_input_type(base_url: &str, model_wire_id: &str) -> bool {
    provider_catalog::needs_asymmetric_embedding_input_type(base_url, model_wire_id)
}

async fn embed_batch_gemini(
    http: &reqwest::Client,
    provider: &Provider,
    model_wire_id: &str,
    inputs: &[String],
    dimensions: Option<i32>,
    input_type: Option<EmbeddingInputType>,
    observer: Option<&WireLogObserver>,
) -> Result<Vec<Vec<f32>>, LlmError> {
    let model_path = if model_wire_id.starts_with("models/") {
        model_wire_id.to_string()
    } else {
        format!("models/{model_wire_id}")
    };
    let url = resolve_service_api_url(
        provider,
        provider_catalog::protocol_default_base_url(ProviderType::Google),
        &format!("{model_path}:batchEmbedContents"),
    );
    let requests: Vec<Value> = inputs
        .iter()
        .map(|text| {
            let mut r = json!({
                "model": model_path,
                "content": { "parts": [{ "text": text }] }
            });
            if let Some(dim) = dimensions.filter(|d| *d > 0) {
                r["outputDimensionality"] = json!(dim);
            }
            if let Some(role) = input_type {
                r["taskType"] = json!(role.as_gemini_task_type());
            }
            r
        })
        .collect();
    let body = json!({ "requests": requests });
    let resp = send_json_post(http, provider, &url, &body, EMBEDDING_TIMEOUT, observer).await?;
    let embeddings = resp
        .get("embeddings")
        .and_then(Value::as_array)
        .ok_or_else(|| LlmError::Protocol("Gemini Embeddings 响应缺少 embeddings 数组".into()))?;
    if embeddings.len() != inputs.len() {
        return Err(LlmError::Protocol(format!(
            "Gemini Embeddings 返回数量（{}）与输入（{}）不一致",
            embeddings.len(),
            inputs.len()
        )));
    }
    let mut out = Vec::with_capacity(embeddings.len());
    for item in embeddings {
        out.push(parse_f32_array(item.get("values"))?);
    }
    Ok(out)
}

async fn send_json_post(
    http: &reqwest::Client,
    provider: &Provider,
    url: &str,
    body: &Value,
    timeout: Duration,
    observer: Option<&WireLogObserver>,
) -> Result<Value, LlmError> {
    let started = Instant::now();
    let headers = build_dedup_json_headers(&auth_headers(provider));
    let body_bytes = serde_json::to_vec(body)
        .map_err(|e| LlmError::Protocol(format!("序列化请求体失败：{e}")))?;
    let mut trace = observer.map(|_| {
        let mut wt = HttpWireTrace::default();
        wt.record_request("POST", url, &headers, &body_bytes);
        wt
    });
    let resp = match http
        .post(url)
        .timeout(timeout)
        .headers(headers)
        .body(body_bytes)
        .send()
        .await
    {
        Ok(r) => r,
        Err(e) => {
            let err = if e.is_timeout() {
                LlmError::Timeout(format!(
                    "远端模型接口请求超时：{}",
                    crate::traced_http::format_reqwest_error(&e)
                ))
            } else {
                classify_reqwest_error(e)
            };
            if let (Some(obs), Some(wt)) = (observer, trace) {
                let msg = err.to_string();
                obs(wt, started.elapsed().as_millis() as i64, Some(&msg));
            }
            return Err(err);
        }
    };
    let status = resp.status();
    if let Some(ref mut wt) = trace {
        wt.record_response_head(status.as_u16(), resp.headers());
    }
    if !status.is_success() {
        let code = status.as_u16();
        let should_retry = parse_should_retry_header(resp.headers());
        let text = read_capped_error_body(resp).await;
        if let Some(ref mut wt) = trace {
            wt.append_response_chunk(&text);
        }
        let msg = format_http_error(code, &text);
        if let (Some(obs), Some(wt)) = (observer, trace) {
            obs(wt, started.elapsed().as_millis() as i64, Some(&msg));
        }
        return Err(LlmError::HttpStatus {
            status_code: code,
            message: msg,
            retry_after_ms: None,
            should_retry,
            body: (!text.is_empty()).then_some(text),
        });
    }
    let text = match read_capped_json_text(resp, MAX_EMBEDDING_RESPONSE_BYTES).await {
        Ok(t) => t,
        Err(err) => {
            if let (Some(obs), Some(wt)) = (observer, trace) {
                let msg = err.to_string();
                obs(wt, started.elapsed().as_millis() as i64, Some(&msg));
            }
            return Err(err);
        }
    };
    if let Some(ref mut wt) = trace {
        wt.append_response_chunk(&text);
    }
    if let (Some(obs), Some(wt)) = (observer, trace) {
        obs(wt, started.elapsed().as_millis() as i64, None);
    }
    serde_json::from_str::<Value>(&text)
        .map_err(|e| LlmError::Protocol(format!("解析远端 JSON 响应失败：{e}")))
}

async fn read_capped_json_text(
    mut resp: reqwest::Response,
    max_bytes: usize,
) -> Result<String, LlmError> {
    if let Some(cl) = resp.content_length() {
        if cl > max_bytes as u64 {
            return Err(LlmError::Protocol(format!(
                "远端 JSON 响应体积（{cl} 字节）超过上限（{max_bytes} 字节）"
            )));
        }
    }
    let mut buf = Vec::new();
    while let Some(chunk) = resp.chunk().await.map_err(classify_reqwest_error)? {
        if buf.len().saturating_add(chunk.len()) > max_bytes {
            return Err(LlmError::Protocol(format!(
                "远端 JSON 响应体积超过上限（{max_bytes} 字节）"
            )));
        }
        buf.extend_from_slice(&chunk);
    }
    String::from_utf8(buf)
        .map_err(|e| LlmError::Protocol(format!("远端响应不是有效的 UTF-8 JSON：{e}")))
}

fn parse_f32_array(val: Option<&Value>) -> Result<Vec<f32>, LlmError> {
    let arr = val
        .and_then(Value::as_array)
        .ok_or_else(|| LlmError::Protocol("嵌入向量字段缺失或非数组".into()))?;
    let mut out = Vec::with_capacity(arr.len());
    for n in arr {
        let Some(f) = n.as_f64() else {
            return Err(LlmError::Protocol("嵌入向量包含非数字元素".into()));
        };
        out.push(f as f32);
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::needs_asymmetric_input_type;
    use mio_model::provider_catalog;

    #[test]
    fn asymmetric_embedding_detection_delegates_to_provider_catalog() {
        for (base_url, model_id, expected) in [
            ("https://proxy.example.com/v1", "custom-nv-embed-v2", true),
            ("https://proxy.example.com/v1", "Nemotron-Embed-70B", true),
            ("https://proxy.example.com/v1", "text-embedding-3-large", false),
            ("https://proxy.example.com/v1", "day0-future-embed-v9", false),
        ] {
            let actual = needs_asymmetric_input_type(base_url, model_id);
            assert_eq!(actual, expected, "unexpected asymmetric flag for {model_id}");
            assert_eq!(
                actual,
                provider_catalog::needs_asymmetric_embedding_input_type(base_url, model_id)
            );
        }
    }
}
