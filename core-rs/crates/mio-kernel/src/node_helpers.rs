//! 节点级外联探测、网关查询与存储孤儿扫描/清理辅助函数。

use crate::node_stores::{now_ms, path_to_file_uri};
use mio_llm::{
    ChatStreamEvent, ChatStreamRequest, LlmClient, LlmRetryConfig, PromptMessage, TracedHttpClient,
};
use mio_model::{
    Modality, ModelInfo, OrphanCategoryReportDto, OrphanCleanResultDto, OrphanScanReportDto,
    Provider, ProviderTestResponseDto, ProviderType, VercelGatewayResponseDto,
};
use std::collections::{BTreeMap, BTreeSet};
use std::fs;
use std::path::Path;
use std::time::Duration;
use tokio::sync::mpsc;
use tokio_util::sync::CancellationToken;

// ── Provider Remote Models & Connection Test ──────────────────────────────────

pub async fn fetch_remote_models(
    http: &TracedHttpClient,
    provider: &Provider,
) -> Result<Vec<ModelInfo>, String> {
    if !provider.base_url.trim().is_empty() {
        mio_llm::validate_http_url(&provider.base_url, "Base URL")?;
    }
    let base = provider.request_base_url();
    let key = provider.api_key.trim();

    let (display_url, req_url) = match provider.provider_type {
        ProviderType::Google | ProviderType::GeminiInteractions => {
            let (base_path, existing_query) = match base.split_once('?') {
                Some((p, q)) => (p.trim_end_matches('/'), Some(q)),
                None => (base.trim_end_matches('/'), None),
            };
            let display_url = format!("{base_path}/models");
            let req_url = match existing_query {
                Some(q) => format!("{base_path}/models?{q}"),
                None => display_url.clone(),
            };
            (display_url, req_url)
        }
        ProviderType::Claude | ProviderType::OpenAI | ProviderType::OpenAIResponses => {
            let url = format!("{base}/models");
            (url.clone(), url)
        }
    };
    // 统一复用 mio_llm::util::auth_headers（避免在内核侧手写各协议鉴权头分支；Google 严禁拼 ?key= 进查询串）
    let mut req_builder = http.get(&req_url);
    for (header_name, header_val) in mio_llm::util::auth_headers(provider) {
        if key.is_empty() && !header_name.eq_ignore_ascii_case("anthropic-version") {
            continue;
        }
        req_builder = req_builder.header(header_name, header_val);
    }

    let mut resp = req_builder
        .timeout(Duration::from_secs(20))
        .send()
        .await
        .map_err(|e| format!("请求 {display_url} 失败：{}", mio_llm::classify_reqwest_error(e)))?;
    let status = resp.status();
    if !status.is_success() {
        let err_text = resp.read_error_body().await;
        return Err(mio_llm::format_http_error(status.as_u16(), &err_text));
    }
    const MAX_MODELS_JSON_BYTES: usize = 8 * 1024 * 1024;
    let mut raw_buf = Vec::new();
    while let Some(chunk) = resp
        .chunk()
        .await
        .map_err(|e| format!("读取模型目录响应失败：{}", mio_llm::classify_reqwest_error(e)))?
    {
        if raw_buf.len().saturating_add(chunk.len()) > MAX_MODELS_JSON_BYTES {
            return Err("上游模型目录响应超过 8 MiB 安全上限".to_string());
        }
        raw_buf.extend_from_slice(&chunk);
    }
    let body_text = String::from_utf8_lossy(&raw_buf).into_owned();
    let json: serde_json::Value =
        serde_json::from_str(&body_text).map_err(|e| format!("解析模型目录 JSON 失败：{e}"))?;

    let mut out = Vec::new();
    match provider.provider_type {
        ProviderType::Google | ProviderType::GeminiInteractions => {
            if let Some(arr) = json.get("models").and_then(|v| v.as_array()) {
                for item in arr {
                    let raw_name = item.get("name").and_then(|v| v.as_str()).unwrap_or("");
                    let wire_id = raw_name.strip_prefix("models/").unwrap_or(raw_name).trim();
                    if wire_id.is_empty() {
                        continue;
                    }
                    let display = item
                        .get("displayName")
                        .and_then(|v| v.as_str())
                        .filter(|s| !s.trim().is_empty())
                        .unwrap_or(wire_id);
                    let context_tokens = item
                        .get("inputTokenLimit")
                        .and_then(|v| v.as_i64())
                        .unwrap_or(0) as i32;
                    out.push(build_discovered_model(provider, wire_id, display, context_tokens));
                }
            }
        }
        ProviderType::Claude | ProviderType::OpenAI | ProviderType::OpenAIResponses => {
            let arr = json
                .get("data")
                .and_then(|v| v.as_array())
                .or_else(|| json.as_array());
            if let Some(items) = arr {
                for item in items {
                    let wire_id = item
                        .get("id")
                        .and_then(|v| v.as_str())
                        .map(str::trim)
                        .unwrap_or("");
                    if wire_id.is_empty() {
                        continue;
                    }
                    let display = item
                        .get("display_name")
                        .or_else(|| item.get("name"))
                        .and_then(|v| v.as_str())
                        .filter(|s| !s.trim().is_empty())
                        .unwrap_or(wire_id);
                    let ctx = item
                        .get("context_length")
                        .or_else(|| item.get("context_window"))
                        .and_then(|v| v.as_i64())
                        .unwrap_or(0) as i32;
                    out.push(build_discovered_model(provider, wire_id, display, ctx));
                }
            }
        }
    }
    out.sort_by(|a, b| a.wire_id.cmp(&b.wire_id));
    Ok(out)
}

fn build_discovered_model(
    provider: &Provider,
    wire_id: &str,
    display_name: &str,
    context_tokens: i32,
) -> ModelInfo {
    let model_type = provider.kind.infer_model_type(wire_id);
    let mut input_modalities = BTreeSet::new();
    input_modalities.insert(Modality::Text);
    let mut output_modalities = BTreeSet::new();
    output_modalities.insert(Modality::Text);
    ModelInfo {
        id: format!("{}::{}", provider.id, wire_id),
        wire_id: wire_id.to_string(),
        name: display_name.to_string(),
        provider_id: provider.id.clone(),
        provider_name: provider.name.clone(),
        model_type,
        input_modalities,
        output_modalities,
        context_tokens,
        temperature: None,
        top_p: None,
        thinking: None,
        capability_config: String::new(),
        max_output_tokens: None,
    }
}

pub async fn test_provider_connection(
    llm: &LlmClient,
    provider: &Provider,
    model_id: &str,
    prompt: &str,
    max_tokens: i32,
) -> ProviderTestResponseDto {
    if let Err(msg) = mio_llm::validate_http_url(&provider.base_url, "Base URL") {
        let err = if msg.starts_with("Base URL 格式无效") {
            msg
        } else {
            format!("Base URL 格式无效：{msg}")
        };
        return ProviderTestResponseDto {
            ok: false,
            text: String::new(),
            error: Some(err),
        };
    }
    let req = ChatStreamRequest {
        messages: vec![PromptMessage::text("user", prompt)],
        model_id: model_id.to_string(),
        provider: provider.clone(),
        max_tokens: Some(max_tokens.max(1)),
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
    };
    let cancel = CancellationToken::new();
    let cancel_child = cancel.clone();
    let (tx, mut rx) = mpsc::channel(32);
    let client = llm.clone();
    let retry = LlmRetryConfig {
        max_retries: 0,
        ..LlmRetryConfig::default()
    };
    let driver = tokio::spawn(async move {
        client
            .stream_with_retry(&req, cancel_child, &retry, &tx, |_, _, _| {})
            .await
    });

    const MAX_TEST_PREVIEW_CHARS: usize = 120;
    const POST_FIRST_CHUNK_WINDOW: Duration = Duration::from_millis(1500);

    let wait = tokio::time::timeout(Duration::from_secs(15), async {
        let mut acc = String::new();
        let mut post_first_deadline: Option<tokio::time::Instant> = None;
        loop {
            let next_ev = if let Some(dl) = post_first_deadline {
                match tokio::time::timeout_at(dl, rx.recv()).await {
                    Ok(ev) => ev,
                    Err(_) => {
                        cancel.cancel();
                        return ProviderTestResponseDto {
                            ok: true,
                            text: acc.trim().to_string(),
                            error: None,
                        };
                    }
                }
            } else {
                rx.recv().await
            };
            let Some(ev) = next_ev else {
                break;
            };
            match ev {
                ChatStreamEvent::TextDelta(t) if !t.is_empty() => {
                    if post_first_deadline.is_none() {
                        post_first_deadline =
                            Some(tokio::time::Instant::now() + POST_FIRST_CHUNK_WINDOW);
                    }
                    acc.push_str(&t);
                    if acc.chars().count() >= MAX_TEST_PREVIEW_CHARS {
                        cancel.cancel();
                        return ProviderTestResponseDto {
                            ok: true,
                            text: acc.trim().to_string(),
                            error: None,
                        };
                    }
                }
                ChatStreamEvent::ThinkingDelta(_) => {}
                ChatStreamEvent::Done { .. } => {
                    return ProviderTestResponseDto {
                        ok: true,
                        text: acc.trim().to_string(),
                        error: None,
                    };
                }
                ChatStreamEvent::Failed { message: msg, .. } => {
                    if !acc.trim().is_empty() {
                        return ProviderTestResponseDto {
                            ok: true,
                            text: acc.trim().to_string(),
                            error: None,
                        };
                    }
                    return ProviderTestResponseDto {
                        ok: false,
                        text: String::new(),
                        error: Some(msg),
                    };
                }
                _ => {}
            }
        }
        if !acc.trim().is_empty() {
            return ProviderTestResponseDto {
                ok: true,
                text: acc.trim().to_string(),
                error: None,
            };
        }
        match driver.await {
            Ok(Ok(())) => ProviderTestResponseDto {
                ok: true,
                text: String::new(),
                error: None,
            },
            Ok(Err(err)) => ProviderTestResponseDto {
                ok: false,
                text: String::new(),
                error: Some(err.to_string()),
            },
            Err(err) => ProviderTestResponseDto {
                ok: false,
                text: String::new(),
                error: Some(err.to_string()),
            },
        }
    })
    .await;

    match wait {
        Ok(res) => res,
        Err(_) => {
            cancel.cancel();
            ProviderTestResponseDto {
                ok: false,
                text: String::new(),
                error: Some("连接超时（15s）".to_string()),
            }
        }
    }
}

// ── Vercel Gateway Helper ─────────────────────────────────────────────────────

pub async fn vercel_gateway_query(
    http: &TracedHttpClient,
    api_key: &str,
    query: Option<&str>,
    url: Option<&str>,
) -> VercelGatewayResponseDto {
    let key = api_key.trim();
    if key.is_empty() {
        return VercelGatewayResponseDto {
            ok: false,
            text: String::new(),
            source_urls: Vec::new(),
            failure: Some("NOT_CONFIGURED".to_string()),
        };
    }
    if key.bytes().any(|b| !(b'!'..=b'~').contains(&b)) {
        return VercelGatewayResponseDto {
            ok: false,
            text: String::new(),
            source_urls: Vec::new(),
            failure: Some("AUTHENTICATION".to_string()),
        };
    }
    // 1:1 对齐 JVM `VercelGatewayProtocol.kt`：使用 Vercel AI Gateway 的 `vercel:deepseek_search` / `vercel:deepseek_fetch` 服务端工具
    let (tool_name, tool_type, input_key, instruction, value, is_search) =
        if let Some(u) = url.map(str::trim).filter(|s| !s.is_empty()) {
            (
                "deepseek_fetch",
                "vercel:deepseek_fetch",
                "url",
                "Read the provided URL and summarize the relevant page content. Preserve the source URL.",
                u,
                false,
            )
        } else if let Some(q) = query.map(str::trim).filter(|s| !s.is_empty()) {
            (
                "deepseek_search",
                "vercel:deepseek_search",
                "query",
                "Search using the provided query. Summarize the findings and include genuine source URLs from the search results.",
                q,
                true,
            )
        } else {
            return VercelGatewayResponseDto {
                ok: false,
                text: String::new(),
                source_urls: Vec::new(),
                failure: Some("INVALID_RESPONSE".to_string()),
            };
        };

    let mut tool_cfg = serde_json::Map::new();
    tool_cfg.insert(input_key.to_string(), serde_json::json!(value));
    if is_search {
        tool_cfg.insert("count".to_string(), serde_json::json!(5));
    }
    let body = serde_json::json!({
        "model": "alibaba/qwen3.7-flash",
        "reasoning": { "effort": "none" },
        "messages": [{
            "role": "user",
            "content": format!("{instruction}\n{input_key}: {value}")
        }],
        "tools": [{
            "type": tool_type,
            "config": serde_json::Value::Object(tool_cfg)
        }],
        "tool_choice": "required",
        "max_tokens": 2048
    });
    match http
        .post("https://ai-gateway.vercel.sh/v1/chat/completions")
        .bearer_auth(key)
        .json(&body)
        .timeout(Duration::from_secs(45))
        .send()
        .await
    {
        Ok(resp) if resp.status().is_success() => {
            let Ok(v) = resp.json_capped::<serde_json::Value>(4 * 1024 * 1024).await else {
                return VercelGatewayResponseDto {
                    ok: false,
                    text: String::new(),
                    source_urls: Vec::new(),
                    failure: Some("INVALID_RESPONSE".to_string()),
                };
            };
            if v.get("error").is_some_and(|e| !e.is_null()) {
                return VercelGatewayResponseDto {
                    ok: false,
                    text: String::new(),
                    source_urls: Vec::new(),
                    failure: Some("UPSTREAM".to_string()),
                };
            }
            let Some(msg) = v
                .get("choices")
                .and_then(|c| c.as_array())
                .and_then(|a| a.first())
                .and_then(|c| c.get("message"))
            else {
                return VercelGatewayResponseDto {
                    ok: false,
                    text: String::new(),
                    source_urls: Vec::new(),
                    failure: Some("INVALID_RESPONSE".to_string()),
                };
            };
            let calls = msg.pointer("/provider_metadata/gateway/gatewayToolCalls");
            let count = calls
                .and_then(|c| c.as_i64())
                .or_else(|| calls.and_then(|c| c.get(tool_name)).and_then(|n| n.as_i64()))
                .or_else(|| calls.and_then(|c| c.get(tool_type)).and_then(|n| n.as_i64()));
            if count.unwrap_or(0) <= 0 {
                return VercelGatewayResponseDto {
                    ok: false,
                    text: String::new(),
                    source_urls: Vec::new(),
                    failure: Some("UNCONFIRMED_EXECUTION".to_string()),
                };
            }
            let text = msg
                .get("content")
                .and_then(|c| c.as_str())
                .map(str::trim)
                .unwrap_or("")
                .to_string();
            if text.is_empty() {
                return VercelGatewayResponseDto {
                    ok: false,
                    text: String::new(),
                    source_urls: Vec::new(),
                    failure: Some("INVALID_RESPONSE".to_string()),
                };
            }
            let mut urls = Vec::new();
            if let Some(anns) = msg.get("annotations").and_then(|a| a.as_array()) {
                for ann in anns {
                    if ann.get("type").and_then(|t| t.as_str()) == Some("url_citation") {
                        if let Some(u) = ann
                            .pointer("/url_citation/url")
                            .and_then(|x| x.as_str())
                            .map(str::trim)
                            .filter(|s| {
                                (s.starts_with("http://") || s.starts_with("https://"))
                                    && !s.contains('@')
                            })
                        {
                            if !urls.iter().any(|e| e == u) {
                                urls.push(u.to_string());
                            }
                        }
                    }
                }
            }
            VercelGatewayResponseDto {
                ok: true,
                text,
                source_urls: urls,
                failure: None,
            }
        }
        Ok(resp) => {
            let failure_code = match resp.status().as_u16() {
                401 => "AUTHENTICATION",
                402 => "BUDGET",
                403 => "ACCESS",
                429 => "RATE_LIMIT",
                _ => "UPSTREAM",
            };
            VercelGatewayResponseDto {
                ok: false,
                text: String::new(),
                source_urls: Vec::new(),
                failure: Some(failure_code.to_string()),
            }
        }
        Err(_) => VercelGatewayResponseDto {
            ok: false,
            text: String::new(),
            source_urls: Vec::new(),
            failure: Some("NETWORK".to_string()),
        },
    }
}

// ── Storage Orphan Scanner & Cleaner (1:1 aligned with JVM OrphanCategory) ───

pub fn scan_storage_orphans<F, S>(
    data_dir: &Path,
    is_attachment_referenced: F,
    session_exists: S,
) -> OrphanScanReportDto
where
    F: Fn(&str) -> bool,
    S: Fn(&str) -> bool,
{
    let mut categories = Vec::new();

    // 1. PLUGIN_RESIDUES（对齐 PluginStore 真实暂存路径 `plugins/.staging` 及孤儿 `plugins/.data`）
    let plugins_dir = data_dir.join("plugins");
    let (mut plug_n, mut plug_b) = count_dir_files(&plugins_dir.join(".staging"));
    let data_sub = plugins_dir.join(".data");
    if let Ok(rd) = fs::read_dir(&data_sub) {
        for e in rd.flatten() {
            let pid = e.file_name().to_string_lossy().to_string();
            if e.path().is_dir() && !plugins_dir.join(&pid).is_dir() {
                let (n, b) = count_dir_files(&e.path());
                plug_n += n.max(1);
                plug_b += b;
            }
        }
    }
    if plug_n > 0 {
        categories.push(OrphanCategoryReportDto {
            category: "PLUGIN_RESIDUES".to_string(),
            item_count: plug_n,
            bytes: plug_b,
        });
    }

    // 2. UPLOAD_ATTACHMENTS（未被引用的文档附件）
    let docs_dir = data_dir.join("attachments").join("documents");
    let mut doc_n = 0i32;
    let mut doc_b = 0i64;
    if let Ok(rd) = fs::read_dir(&docs_dir) {
        for e in rd.flatten() {
            let p = e.path();
            if let Ok(m) = e.metadata() {
                let uri = path_to_file_uri(&p);
                if m.is_file()
                    && !is_attachment_referenced(&p.to_string_lossy())
                    && !is_attachment_referenced(&uri)
                {
                    doc_n += 1;
                    doc_b += m.len() as i64;
                }
            }
        }
    }
    if doc_n > 0 {
        categories.push(OrphanCategoryReportDto {
            category: "UPLOAD_ATTACHMENTS".to_string(),
            item_count: doc_n,
            bytes: doc_b,
        });
    }

    // 3. TEMP_DOWNLOADS（临时下载与缓存目录）
    let (tmp_n, tmp_b) = count_dir_files(&data_dir.join("tmp"));
    if tmp_n > 0 {
        categories.push(OrphanCategoryReportDto {
            category: "TEMP_DOWNLOADS".to_string(),
            item_count: tmp_n,
            bytes: tmp_b,
        });
    }

    // 4. SESSION_LOGS（仅已从数据库删除的会话遗留 JSONL，严禁误判活跃会话！）
    let logs_dir = data_dir.join("session_logs");
    let mut log_n = 0i32;
    let mut log_b = 0i64;
    if let Ok(rd) = fs::read_dir(&logs_dir) {
        for e in rd.flatten() {
            let p = e.path();
            let name = e.file_name().to_string_lossy().to_string();
            if p.is_file() && name.ends_with(".jsonl") {
                if let Some(sid) = extract_log_session_id(&name) {
                    if !session_exists(sid) {
                        log_n += 1;
                        log_b += e.metadata().map(|m| m.len() as i64).unwrap_or(0);
                    }
                }
            }
        }
    }
    if log_n > 0 {
        categories.push(OrphanCategoryReportDto {
            category: "SESSION_LOGS".to_string(),
            item_count: log_n,
            bytes: log_b,
        });
    }

    OrphanScanReportDto {
        categories,
        scanned_at: now_ms(),
    }
}

pub fn clean_storage_orphans<F, S>(
    data_dir: &Path,
    selected: &[String],
    is_attachment_referenced: F,
    session_exists: S,
) -> OrphanCleanResultDto
where
    F: Fn(&str) -> bool,
    S: Fn(&str) -> bool,
{
    let clean_all = selected.is_empty();
    let wants = |cat: &str| clean_all || selected.iter().any(|s| s.eq_ignore_ascii_case(cat));
    let mut deleted_items = 0i32;
    let mut freed_bytes = 0i64;

    if wants("PLUGIN_RESIDUES") {
        let plugins_dir = data_dir.join("plugins");
        let staging = plugins_dir.join(".staging");
        let (n, b) = count_dir_files(&staging);
        if n > 0 && fs::remove_dir_all(&staging).is_ok() {
            let _ = fs::create_dir_all(&staging);
            deleted_items += n;
            freed_bytes += b;
        }
        let data_sub = plugins_dir.join(".data");
        if let Ok(rd) = fs::read_dir(&data_sub) {
            for e in rd.flatten() {
                let pid = e.file_name().to_string_lossy().to_string();
                if e.path().is_dir() && !plugins_dir.join(&pid).is_dir() {
                    let (dn, db) = count_dir_files(&e.path());
                    if fs::remove_dir_all(e.path()).is_ok() {
                        deleted_items += dn.max(1);
                        freed_bytes += db;
                    }
                }
            }
        }
    }

    if wants("UPLOAD_ATTACHMENTS") {
        let docs_dir = data_dir.join("attachments").join("documents");
        if let Ok(rd) = fs::read_dir(&docs_dir) {
            for e in rd.flatten() {
                let p = e.path();
                if let Ok(m) = e.metadata() {
                    let uri = path_to_file_uri(&p);
                    if m.is_file()
                        && !is_attachment_referenced(&p.to_string_lossy())
                        && !is_attachment_referenced(&uri)
                        && fs::remove_file(&p).is_ok()
                    {
                        deleted_items += 1;
                        freed_bytes += m.len() as i64;
                    }
                }
            }
        }
    }

    if wants("TEMP_DOWNLOADS") {
        let tmp = data_dir.join("tmp");
        let (n, b) = count_dir_files(&tmp);
        if n > 0 && fs::remove_dir_all(&tmp).is_ok() {
            deleted_items += n;
            freed_bytes += b;
        }
    }

    if wants("SESSION_LOGS") {
        let logs_dir = data_dir.join("session_logs");
        if let Ok(rd) = fs::read_dir(&logs_dir) {
            for e in rd.flatten() {
                let p = e.path();
                let name = e.file_name().to_string_lossy().to_string();
                if !p.is_file() || !name.ends_with(".jsonl") {
                    continue;
                }
                let Some(sid) = extract_log_session_id(&name) else {
                    continue;
                };
                if session_exists(sid) {
                    continue;
                }
                let len = e.metadata().map(|m| m.len() as i64).unwrap_or(0);
                if fs::remove_file(&p).is_ok() {
                    deleted_items += 1;
                    freed_bytes += len;
                }
            }
        }
    }

    OrphanCleanResultDto {
        deleted_items,
        freed_bytes,
    }
}

/// 从会话 JSONL 文件名（`{sid}.jsonl` 或轮转文件 `{sid}.{n}.jsonl`）剥离后缀还原真实 `session_id`，
/// 防止活跃会话的历史轮转日志被存储清理器误判为孤儿并删除。
fn extract_log_session_id(file_name: &str) -> Option<&str> {
    let stem = file_name.strip_suffix(".jsonl")?;
    let base = match stem.rsplit_once('.') {
        Some((prefix, suffix))
            if !prefix.is_empty()
                && !suffix.is_empty()
                && suffix.bytes().all(|b| b.is_ascii_digit()) =>
        {
            prefix
        }
        _ => stem,
    };
    (!base.is_empty()).then_some(base)
}

fn count_dir_files(dir: &Path) -> (i32, i64) {
    if !dir.is_dir() {
        return (0, 0);
    }
    const MAX_ORPHAN_SCAN_ENTRIES: usize = 50_000;
    let mut count = 0i32;
    let mut bytes = 0i64;
    let mut visited = 0usize;
    let mut stack = vec![dir.to_path_buf()];
    while let Some(cur) = stack.pop() {
        let Ok(rd) = fs::read_dir(&cur) else { continue };
        for item in rd.flatten() {
            visited += 1;
            if visited > MAX_ORPHAN_SCAN_ENTRIES {
                return (count, bytes);
            }
            let p = item.path();
            if let Ok(m) = fs::symlink_metadata(&p) {
                let ft = m.file_type();
                if !ft.is_symlink() && ft.is_dir() {
                    stack.push(p);
                } else {
                    count += 1;
                    bytes += m.len() as i64;
                }
            }
        }
    }
    (count, bytes)
}

#[cfg(test)]
mod tests {
    use super::*;
    use mio_model::{ModelType, ProviderKind};

    fn mk_provider(kind: ProviderKind) -> Provider {
        Provider {
            id: "p-1".into(),
            name: "Mock".into(),
            provider_type: ProviderType::OpenAI,
            base_url: "http://127.0.0.1:9/v1".into(),
            api_key: "sk-test".into(),
            path: String::new(),
            enabled: true,
            kind,
            thinking_passback: true,
            protocol_config: String::new(),
        }
    }

    #[test]
    fn build_discovered_model_aligns_image_inference_and_respects_provider_kind() {
        let model_prov = mk_provider(ProviderKind::Model);
        assert_eq!(build_discovered_model(&model_prov, "gpt-image-1", "gpt-image-1", 0).model_type, ModelType::Image);
        assert_eq!(build_discovered_model(&model_prov, "dall-e-3", "dall-e-3", 0).model_type, ModelType::Image);
        assert_eq!(build_discovered_model(&model_prov, "imagen-3.0", "imagen-3.0", 0).model_type, ModelType::Image);
        assert_eq!(build_discovered_model(&model_prov, "flux-pro", "flux-pro", 0).model_type, ModelType::Image);
        // 反例：通用 Model 提供商不得把 tts/whisper 归为 Tts/Asr
        assert_eq!(build_discovered_model(&model_prov, "gpt-4o-mini-tts", "tts", 0).model_type, ModelType::Chat);
        assert_eq!(build_discovered_model(&model_prov, "whisper-1", "whisper-1", 0).model_type, ModelType::Chat);

        let voice_prov = mk_provider(ProviderKind::Voice);
        assert_eq!(build_discovered_model(&voice_prov, "gpt-4o-mini-tts", "tts", 0).model_type, ModelType::Tts);
        assert_eq!(build_discovered_model(&voice_prov, "whisper-1", "whisper-1", 0).model_type, ModelType::Asr);
        assert_eq!(build_discovered_model(&voice_prov, "gpt-image-1", "img", 0).model_type, ModelType::Tts);
    }
}
