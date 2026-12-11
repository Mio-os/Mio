//! 远端向量嵌入（`/embeddings`、Gemini `batchEmbedContents`）与精排（`/rerank`）纯异步 HTTP 适配。

use crate::types::LlmError;
use crate::util::{auth_headers, http_failure_message};
use mio_model::{Provider, ProviderType};
use reqwest::header::{HeaderName, HeaderValue};
use serde_json::{json, Value};
use std::time::Duration;

const EMBEDDING_BATCH_SIZE: usize = 32;
const EMBEDDING_TIMEOUT: Duration = Duration::from_secs(60);
const RERANK_TIMEOUT: Duration = Duration::from_secs(45);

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
    if inputs.is_empty() {
        return Ok(Vec::new());
    }
    let mut all = Vec::with_capacity(inputs.len());
    for chunk in inputs.chunks(EMBEDDING_BATCH_SIZE) {
        let mut batch_vecs = match provider.provider_type {
            ProviderType::Google => {
                embed_batch_gemini(http, provider, model_wire_id, chunk, dimensions).await?
            }
            _ => embed_batch_openai(http, provider, model_wire_id, chunk, dimensions).await?,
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
    if documents.is_empty() {
        return Ok(Vec::new());
    }
    let url = resolve_endpoint_url(provider, "https://api.openai.com/v1", "rerank");
    let body = json!({
        "model": model_wire_id,
        "query": query,
        "documents": documents,
        "top_n": top_n.max(1).min(documents.len()),
        "return_documents": false,
    });
    let resp = send_json_post(http, provider, &url, &body, RERANK_TIMEOUT).await?;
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
) -> Result<Vec<Vec<f32>>, LlmError> {
    let url = resolve_endpoint_url(provider, "https://api.openai.com/v1", "embeddings");
    let mut body = json!({
        "model": model_wire_id,
        "input": inputs,
        "encoding_format": "float",
    });
    if let Some(dim) = dimensions.filter(|d| *d > 0) {
        body["dimensions"] = json!(dim);
    }
    let resp = send_json_post(http, provider, &url, &body, EMBEDDING_TIMEOUT).await?;
    let data = resp
        .get("data")
        .and_then(Value::as_array)
        .ok_or_else(|| LlmError::Protocol("Embeddings 响应缺少 data 数组".into()))?;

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

async fn embed_batch_gemini(
    http: &reqwest::Client,
    provider: &Provider,
    model_wire_id: &str,
    inputs: &[String],
    dimensions: Option<i32>,
) -> Result<Vec<Vec<f32>>, LlmError> {
    let base = provider.base_url.trim().trim_end_matches('/');
    let base = if base.is_empty() {
        "https://generativelanguage.googleapis.com/v1beta"
    } else {
        base
    };
    let model_path = if model_wire_id.starts_with("models/") {
        model_wire_id.to_string()
    } else {
        format!("models/{model_wire_id}")
    };
    let url = format!("{base}/{model_path}:batchEmbedContents");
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
            r
        })
        .collect();
    let body = json!({ "requests": requests });
    let resp = send_json_post(http, provider, &url, &body, EMBEDDING_TIMEOUT).await?;
    let embeddings = resp
        .get("embeddings")
        .and_then(Value::as_array)
        .ok_or_else(|| LlmError::Protocol("Gemini Embeddings 响应缺少 embeddings 数组".into()))?;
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
) -> Result<Value, LlmError> {
    let mut req = http.post(url).timeout(timeout).json(body);
    for (k, v) in auth_headers(provider) {
        if let (Ok(name), Ok(val)) = (
            HeaderName::from_bytes(k.as_bytes()),
            HeaderValue::from_str(&v),
        ) {
            req = req.header(name, val);
        }
    }
    let resp = req.send().await.map_err(|e| {
        if e.is_timeout() {
            LlmError::Timeout("远端模型接口请求超时".into())
        } else {
            LlmError::Network(e.to_string())
        }
    })?;
    let status = resp.status();
    if !status.is_success() {
        let code = status.as_u16();
        let detail = resp.text().await.unwrap_or_default();
        let msg = if detail.trim().is_empty() {
            http_failure_message(code)
        } else {
            format!(
                "{} ({})",
                http_failure_message(code),
                detail.chars().take(200).collect::<String>()
            )
        };
        return Err(LlmError::HttpStatus {
            status_code: code,
            message: msg,
            retry_after_ms: None,
        });
    }
    resp.json::<Value>()
        .await
        .map_err(|e| LlmError::Protocol(format!("解析远端 JSON 响应失败：{e}")))
}

fn resolve_endpoint_url(provider: &Provider, default_base: &str, suffix: &str) -> String {
    let base = provider.base_url.trim().trim_end_matches('/');
    let base = if base.is_empty() { default_base } else { base };
    if base.ends_with(&format!("/{suffix}")) {
        return base.to_string();
    }
    if base.ends_with("/v1") || base.contains("/v1/") || base.ends_with("/v2") {
        format!("{base}/{suffix}")
    } else {
        format!("{base}/v1/{suffix}")
    }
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
