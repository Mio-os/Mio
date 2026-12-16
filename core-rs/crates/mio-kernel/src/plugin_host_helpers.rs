//! 插件宿主桥辅助实现：`mio.llm.complete`、`mio.agent.runTask`（深度 1 隔离受限子循环）、
//! 媒体文件读取与 MD5/SHA-1 分片摘要（兼容 QQ Bot 官方分片上传）及云端语音 TTS/ASR。

use crate::plugin_host::req_arg;
use crate::plugin_host_extra::resolve_global_sandbox;
use crate::AgentKernel;
use base64::Engine;
use mio_knowledge::KnowledgeSearcher;
use mio_llm::{ChatStreamEvent, ChatStreamRequest, LlmRetryConfig, PromptMessage};
use mio_model::{invalidate_scopes, MemoryScope, ModelInfo, ModelType, Provider, ServerEvent};
use mio_tools::{resolve_safe_path, ToolCallContext};
use serde_json::{json, Map, Value};
use std::collections::BTreeMap;
use std::fs::File;
use std::io::{Read, Seek, SeekFrom};
use std::path::PathBuf;
use std::time::Duration;
use tokio_util::sync::CancellationToken;

const MAX_FIRST_PART_BYTES: usize = 10_002_432;

/// 解析插件请求的目标聊天模型与服务商（绝不向插件暴露 API Key）。
pub async fn resolve_plugin_model(
    kernel: &AgentKernel,
    model_id: Option<&str>,
) -> Result<(ModelInfo, Provider), String> {
    let db = kernel.db().clone();
    let wanted = model_id.map(str::trim).filter(|s| !s.is_empty()).map(ToOwned::to_owned);
    db.run_blocking(move |d| {
        let models = d.list_models(None)?;
        let providers = d.list_providers()?;
        let sel = d.get_selection().unwrap_or_default();
        let chosen = wanted
            .as_deref()
            .and_then(|id| models.iter().find(|m| m.id == id || m.wire_id == id))
            .or_else(|| {
                (!sel.model_id.is_empty())
                    .then(|| models.iter().find(|m| m.id == sel.model_id || m.wire_id == sel.model_id))
                    .flatten()
            })
            .or_else(|| models.iter().find(|m| m.model_type == ModelType::Chat))
            .cloned()
            .ok_or_else(|| mio_db::DbError::Rejected("尚未配置可用的聊天模型".to_string()))?;
        let provider = providers
            .into_iter()
            .find(|p| p.id == chosen.provider_id && p.enabled)
            .ok_or_else(|| {
                mio_db::DbError::Rejected(format!("模型 '{}' 关联的提供商不可用", chosen.name))
            })?;
        Ok((chosen, provider))
    })
    .await
    .map_err(|e| e.to_string())
}

/// 轻量无会话模型补全（`mio.llm.complete`，走统一 `LlmClient` 与取消控制、绝不暴露 API Key）。
pub async fn run_llm_complete(kernel: &AgentKernel, input: &Value) -> Result<Value, String> {
    let model_id = input.get("modelId").and_then(Value::as_str);
    let system_prompt = input
        .get("systemPrompt")
        .and_then(Value::as_str)
        .unwrap_or("");
    let prompt = input.get("prompt").and_then(Value::as_str).unwrap_or("");
    if prompt.trim().is_empty() {
        return Err("mio.llm.complete 缺少 prompt".to_string());
    }
    let temperature = input
        .get("temperature")
        .and_then(Value::as_f64)
        .map(|f| f as f32);
    let max_tokens = input.get("maxTokens").and_then(Value::as_i64).filter(|&n| n > 0).map(|n| n.clamp(1, 32_768) as i32);

    let (model, provider) = resolve_plugin_model(kernel, model_id).await?;
    let mut messages = Vec::new();
    if !system_prompt.trim().is_empty() {
        messages.push(PromptMessage::text("system", system_prompt));
    }
    messages.push(PromptMessage::text("user", prompt));

    let req = ChatStreamRequest {
        messages,
        model_id: model.wire_id.clone(),
        provider,
        max_tokens: max_tokens.or(model.max_output_tokens),
        tools: Vec::new(),
        temperature: temperature.or(model.temperature),
        top_p: model.top_p,
        extra_body: None,
        extra_headers: BTreeMap::new(),
        video_input_format: None,
        native_web_search: None,
        disable_tool_calls: false,
    };

    let cancel = CancellationToken::new();
    let mut rx = kernel.llm().stream(req, cancel, LlmRetryConfig::default());

    let mut text = String::new();
    let mut usage_val = json!(null);
    let mut stream_err: Option<String> = None;
    while let Some(ev) = rx.recv().await {
        match ev {
            ChatStreamEvent::TextDelta(chunk) => text.push_str(&chunk),
            ChatStreamEvent::Done { usage: Some(u), .. } => {
                usage_val = serde_json::to_value(u).unwrap_or(Value::Null);
            }
            ChatStreamEvent::Failed { message, .. } => {
                stream_err = Some(message);
            }
            _ => {}
        }
    }
    if let Some(e) = stream_err {
        return Err(format!("llm.complete 请求失败：{e}"));
    }

    Ok(json!({
        "text": text,
        "modelId": model.id,
        "usage": usage_val,
    }))
}

/// 隔离受限小 `AgentLoop`（`mio.agent.runTask`）：
/// 四重生产护栏——最大递归深度 1（不走 `AgentHookBus` 防自激）、1..120s 超时、最小工具授权（永久剔除 `agent` 组）。
pub async fn run_isolated_agent_task(
    kernel: &AgentKernel,
    input: &Value,
    allow_tools: bool,
) -> Result<Value, String> {
    let model_id = input.get("modelId").and_then(Value::as_str);
    let system_prompt = input
        .get("systemPrompt")
        .and_then(Value::as_str)
        .unwrap_or("");
    let prompt = input.get("prompt").and_then(Value::as_str).unwrap_or("");
    if prompt.trim().is_empty() {
        return Err("mio.agent.runTask 缺少 prompt".to_string());
    }
    let max_steps = input.get("maxSteps").and_then(Value::as_u64).filter(|&n| n > 0).unwrap_or(4).clamp(1, 10) as usize;
    let timeout_ms = input.get("timeoutMs").and_then(Value::as_u64).filter(|&n| n > 0).unwrap_or(60_000).clamp(1_000, 120_000);
    let temperature = input
        .get("temperature")
        .and_then(Value::as_f64)
        .map(|f| f as f32);
    let max_tokens = input.get("maxTokens").and_then(Value::as_i64).filter(|&n| n > 0).map(|n| n.clamp(1, 32_768) as i32);

    let (model, provider) = resolve_plugin_model(kernel, model_id).await?;
    let mut messages = Vec::new();
    if !system_prompt.trim().is_empty() {
        messages.push(PromptMessage::text("system", system_prompt));
    }
    messages.push(PromptMessage::text("user", prompt));

    let tool_defs = if allow_tools {
        let overrides = kernel.tool_descriptions().all();
        kernel
            .tools()
            .catalog(&overrides)
            .into_iter()
            .filter(|meta| meta.group != mio_tools::tool_groups::AGENT)
            .filter_map(|meta| kernel.tools().get(&meta.name).map(|t| t.definition()))
            .collect()
    } else {
        Vec::new()
    };

    let cancel = CancellationToken::new();
    let deadline = Duration::from_millis(timeout_ms);
    let fut = async {
        let mut final_text = String::new();
        let mut steps_used = 0usize;
        for step in 0..max_steps {
            steps_used = step + 1;
            let req = ChatStreamRequest {
                messages: messages.clone(),
                model_id: model.wire_id.clone(),
                provider: provider.clone(),
                max_tokens: max_tokens.or(model.max_output_tokens),
                tools: tool_defs.clone(),
                temperature: temperature.or(model.temperature),
                top_p: model.top_p,
                extra_body: None,
                extra_headers: BTreeMap::new(),
                video_input_format: None,
                native_web_search: None,
                disable_tool_calls: false,
            };
            let mut rx = kernel
                .llm()
                .stream(req, cancel.clone(), LlmRetryConfig::default());
            let mut step_text = String::new();
            let mut calls = Vec::new();
            let mut step_err: Option<String> = None;
            while let Some(ev) = rx.recv().await {
                match ev {
                    ChatStreamEvent::TextDelta(c) => step_text.push_str(&c),
                    ChatStreamEvent::ToolCalls(list) => calls.extend(list),
                    ChatStreamEvent::Failed { message, .. } => step_err = Some(message),
                    _ => {}
                }
            }
            if let Some(e) = step_err {
                return Err(format!("runTask 请求失败：{e}"));
            }

            if !step_text.is_empty() {
                final_text = step_text.clone();
            }
            if calls.is_empty() || !allow_tools {
                break;
            }
            let mut assistant_msg = PromptMessage::text("assistant", step_text);
            assistant_msg.tool_calls = calls.clone();
            messages.push(assistant_msg);

            let (sandbox_mode, sandbox_allow_network) = resolve_global_sandbox(kernel).await;
            for tc in calls {
                let result_text = if let Some(tool) = kernel.tools().get(&tc.name) {
                    if tool.catalog_meta().group_id == mio_tools::tool_groups::AGENT {
                        "安全护栏：隔离任务禁止递归调用 agent 组工具。".to_string()
                    } else if tool.access() != mio_model::ToolAccess::Read {
                        "安全护栏：隔离插件任务仅允许只读工具，写入/终端操作已被拦截。".to_string()
                    } else {
                        let ctx = ToolCallContext {
                            session_id: "plugin-run-task".into(),
                            call_id: tc.id.clone(),
                            workspace_root: kernel.workspaces().default_dir().to_path_buf(),
                            sandbox_mode,
                            sandbox_allow_network,
                            cancel: cancel.clone(),
                            ..ToolCallContext::default()
                        };
                        tool.invoke(&tc.arguments, &ctx).await.text
                    }
                } else {
                    format!("工具 '{}' 不存在或不可用", tc.name)
                };
                messages.push(PromptMessage::tool_result(tc.id, tc.name, result_text));
            }
        }
        Ok::<Value, String>(json!({
            "text": final_text,
            "steps": steps_used,
            "modelId": model.id,
        }))
    };

    match tokio::time::timeout(deadline, fut).await {
        Ok(res) => res,
        Err(_) => {
            cancel.cancel();
            Err(format!("mio.agent.runTask 超时（>{timeout_ms}ms）"))
        }
    }
}

/// 仅接受标准 `mio-image://v1/...` 或 `mio-video://v1/...` 引用，解析为本地真实文件路径与文件名/MIME。
pub fn resolve_media_file(
    kernel: &AgentKernel,
    reference: &str,
) -> Result<(PathBuf, String, String, u64), String> {
    let trimmed = reference.trim();
    if trimmed.starts_with("mio-image://v1/") {
        let (rec, path) = kernel
            .media()
            .get(trimmed)
            .ok_or_else(|| format!("图库图片不存在：{trimmed}"))?;
        let size = std::fs::metadata(&path).map(|m| m.len()).unwrap_or(rec.size_bytes);
        return Ok((path, rec.name, rec.mime, size));
    }
    if trimmed.starts_with("mio-video://v1/") {
        let task_id = trimmed.trim_start_matches("mio-video://v1/");
        let path = kernel
            .creation_profiles()
            .video_file_path(task_id)
            .ok_or_else(|| format!("视频文件不存在：{trimmed}"))?;
        let size = std::fs::metadata(&path).map(|m| m.len()).unwrap_or(0);
        let name = path
            .file_name()
            .and_then(|s| s.to_str())
            .unwrap_or("video.mp4")
            .to_string();
        return Ok((path, name, "video/mp4".to_string(), size));
    }
    Err(format!(
        "安全拒绝：仅接受 mio-image://v1/ 或 mio-video://v1/ 媒体引用（拒绝磁盘路径：{trimmed}）"
    ))
}

pub fn media_file_info_json(kernel: &AgentKernel, reference: &str) -> Result<Value, String> {
    let (path, name, mime, size) = resolve_media_file(kernel, reference)?;
    let bytes = std::fs::read(&path).map_err(|e| format!("读取媒体文件失败：{e}"))?;
    let md5 = md5_hex(&bytes);
    let sha1 = sha1_hex(&bytes);
    let first_part = &bytes[..bytes.len().min(MAX_FIRST_PART_BYTES)];
    let first_part_md5 = md5_hex(first_part);
    Ok(json!({
        "reference": reference,
        "fileName": name,
        "mime": mime,
        "mimeType": mime,
        "sizeBytes": size,
        "md5": md5,
        "sha1": sha1,
        "firstPartMd5": first_part_md5,
        "md5First10m": first_part_md5,
    }))
}

pub fn media_file_slice(
    kernel: &AgentKernel,
    reference: &str,
    offset: u64,
    length: Option<u64>,
) -> Result<(Vec<u8>, String), String> {
    let (path, _name, mime, total) = resolve_media_file(kernel, reference)?;
    if offset > total {
        return Err(format!("分片偏移越界：{offset} > {total}"));
    }
    let to_read = length.unwrap_or(total - offset).min(total - offset) as usize;
    let mut file = File::open(&path).map_err(|e| format!("打开媒体文件失败：{e}"))?;
    file.seek(SeekFrom::Start(offset))
        .map_err(|e| format!("定位媒体偏移失败：{e}"))?;
    let mut buf = vec![0u8; to_read];
    file.read_exact(&mut buf)
        .map_err(|e| format!("读取媒体分片失败：{e}"))?;
    Ok((buf, mime))
}

pub fn media_to_base64_json(kernel: &AgentKernel, reference: &str) -> Result<Value, String> {
    let (path, name, mime, size) = resolve_media_file(kernel, reference)?;
    let bytes = std::fs::read(&path).map_err(|e| format!("读取媒体失败：{e}"))?;
    let b64 = base64::engine::general_purpose::STANDARD.encode(&bytes);
    Ok(json!({
        "reference": reference,
        "fileName": name,
        "mime": mime,
        "mimeType": mime,
        "sizeBytes": size,
        "base64": b64,
    }))
}

/// 纯 Rust RFC 1321 MD5（供 QQ Bot 官方媒体分片上传校验，零额外依赖）。
pub fn md5_hex(data: &[u8]) -> String {
    const S: [u32; 64] = [
        7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 5, 9, 14, 20, 5, 9, 14, 20, 5,
        9, 14, 20, 5, 9, 14, 20, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 6, 10,
        15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21,
    ];
    const K: [u32; 64] = [
        0xd76aa478, 0xe8c7b756, 0x242070db, 0xc1bdceee, 0xf57c0faf, 0x4787c62a, 0xa8304613,
        0xfd469501, 0x698098d8, 0x8b44f7af, 0xffff5bb1, 0x895cd7be, 0x6b901122, 0xfd987193,
        0xa679438e, 0x49b40821, 0xf61e2562, 0xc040b340, 0x265e5a51, 0xe9b6c7aa, 0xd62f105d,
        0x02441453, 0xd8a1e681, 0xe7d3fbc8, 0x21e1cde6, 0xc33707d6, 0xf4d50d87, 0x455a14ed,
        0xa9e3e905, 0xfcefa3f8, 0x676f02d9, 0x8d2a4c8a, 0xfffa3942, 0x8771f681, 0x6d9d6122,
        0xfde5380c, 0xa4beea44, 0x4bdecfa9, 0xf6bb4b60, 0xbebfbc70, 0x289b7ec6, 0xeaa127fa,
        0xd4ef3085, 0x04881d05, 0xd9d4d039, 0xe6db99e5, 0x1fa27cf8, 0xc4ac5665, 0xf4292244,
        0x432aff97, 0xab9423a7, 0xfc93a039, 0x655b59c3, 0x8f0ccc92, 0xffeff47d, 0x85845dd1,
        0x6fa87e4f, 0xfe2ce6e0, 0xa3014314, 0x4e0811a1, 0xf7537e82, 0xbd3af235, 0x2ad7d2bb,
        0xeb86d391,
    ];
    let mut msg = data.to_vec();
    let bit_len = (data.len() as u64).wrapping_mul(8);
    msg.push(0x80);
    while msg.len() % 64 != 56 {
        msg.push(0);
    }
    msg.extend_from_slice(&bit_len.to_le_bytes());

    let (mut a0, mut b0, mut c0, mut d0): (u32, u32, u32, u32) =
        (0x67452301, 0xefcdab89, 0x98badcfe, 0x10325476);
    for chunk in msg.as_chunks::<64>().0 {
        let mut m = [0u32; 16];
        for (i, w) in m.iter_mut().enumerate() {
            *w = u32::from_le_bytes([
                chunk[i * 4],
                chunk[i * 4 + 1],
                chunk[i * 4 + 2],
                chunk[i * 4 + 3],
            ]);
        }
        let (mut a, mut b, mut c, mut d) = (a0, b0, c0, d0);
        for i in 0..64 {
            let (f, g) = match i {
                0..=15 => ((b & c) | ((!b) & d), i),
                16..=31 => ((d & b) | ((!d) & c), (5 * i + 1) % 16),
                32..=47 => (b ^ c ^ d, (3 * i + 5) % 16),
                _ => (c ^ (b | (!d)), (7 * i) % 16),
            };
            let tmp = d;
            d = c;
            c = b;
            b = b.wrapping_add(
                a.wrapping_add(f)
                    .wrapping_add(K[i])
                    .wrapping_add(m[g])
                    .rotate_left(S[i]),
            );
            a = tmp;
        }
        a0 = a0.wrapping_add(a);
        b0 = b0.wrapping_add(b);
        c0 = c0.wrapping_add(c);
        d0 = d0.wrapping_add(d);
    }
    let mut out = String::with_capacity(32);
    for word in [a0, b0, c0, d0] {
        for byte in word.to_le_bytes() {
            use std::fmt::Write;
            let _ = write!(&mut out, "{byte:02x}");
        }
    }
    out
}

/// 纯 Rust FIPS 180-4 SHA-1（供媒体摘要对齐 JVM `mio.media.fileInfo`，零额外依赖）。
pub fn sha1_hex(data: &[u8]) -> String {
    let mut msg = data.to_vec();
    let bit_len = (data.len() as u64).wrapping_mul(8);
    msg.push(0x80);
    while msg.len() % 64 != 56 {
        msg.push(0);
    }
    msg.extend_from_slice(&bit_len.to_be_bytes());

    let (mut h0, mut h1, mut h2, mut h3, mut h4): (u32, u32, u32, u32, u32) = (
        0x67452301, 0xefcdab89, 0x98badcfe, 0x10325476, 0xc3d2e1f0,
    );
    for chunk in msg.as_chunks::<64>().0 {
        let mut w = [0u32; 80];
        for i in 0..16 {
            w[i] = u32::from_be_bytes([
                chunk[i * 4],
                chunk[i * 4 + 1],
                chunk[i * 4 + 2],
                chunk[i * 4 + 3],
            ]);
        }
        for i in 16..80 {
            w[i] = (w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16]).rotate_left(1);
        }
        let (mut a, mut b, mut c, mut d, mut e) = (h0, h1, h2, h3, h4);
        for (i, &wi) in w.iter().enumerate() {
            let (f, k) = match i {
                0..=19 => ((b & c) | ((!b) & d), 0x5a827999u32),
                20..=39 => (b ^ c ^ d, 0x6ed9eba1u32),
                40..=59 => ((b & c) | (b & d) | (c & d), 0x8f1bbcdcu32),
                _ => (b ^ c ^ d, 0xca62c1d6u32),
            };
            let temp = a
                .rotate_left(5)
                .wrapping_add(f)
                .wrapping_add(e)
                .wrapping_add(k)
                .wrapping_add(wi);
            e = d;
            d = c;
            c = b.rotate_left(30);
            b = a;
            a = temp;
        }
        h0 = h0.wrapping_add(a);
        h1 = h1.wrapping_add(b);
        h2 = h2.wrapping_add(c);
        h3 = h3.wrapping_add(d);
        h4 = h4.wrapping_add(e);
    }
    format!("{h0:08x}{h1:08x}{h2:08x}{h3:08x}{h4:08x}")
}

#[allow(dead_code)]
pub fn parse_json_obj(raw: Option<&String>) -> Map<String, Value> {
    raw.and_then(|s| serde_json::from_str::<Value>(s).ok())
        .and_then(|v| v.as_object().cloned())
        .unwrap_or_default()
}

pub(crate) async fn handle_media_voice_tools_data(
    kernel: &AgentKernel,
    plugin_id: &str,
    bridge_name: &str,
    args: &[String],
) -> Result<Option<String>, String> {
    match bridge_name {
        "__mio_media_info" => {
            let r = req_arg(args, 0, "reference")?;
            let info = kernel
                .media()
                .info(&r)
                .ok_or_else(|| format!("媒体不存在：{r}"))?;
            Ok(Some(serde_json::to_string(&info).map_err(|e| e.to_string())?))
        }
        "__mio_media_outbound_url" => {
            let r = req_arg(args, 0, "reference")?;
            let cfg = kernel.r2_media().settings();
            let url = kernel
                .media()
                .get_record(&r)
                .and_then(|rec| rec.r2_key)
                .filter(|_| cfg.connected && !cfg.r2_endpoint.trim().is_empty())
                .map(|key| {
                    format!(
                        "{}/{}/{}",
                        cfg.r2_endpoint.trim_end_matches('/'),
                        cfg.r2_bucket.trim(),
                        key.trim_start_matches('/')
                    )
                });
            Ok(Some(serde_json::to_string(&url).map_err(|e| e.to_string())?))
        }
        "__mio_media_to_base64" | "__mio_media_video_to_base64" => {
            let r = req_arg(args, 0, "reference")?;
            Ok(Some(media_to_base64_json(kernel, &r)?.to_string()))
        }
        "__mio_media_file_info" => {
            let r = req_arg(args, 0, "reference")?;
            Ok(Some(media_file_info_json(kernel, &r)?.to_string()))
        }
        "__mio_media_file_digest" => {
            let r = req_arg(args, 0, "reference")?;
            let off: u64 = args.get(1).and_then(|s| s.parse().ok()).unwrap_or(0);
            let len: Option<u64> = args
                .get(2)
                .map(|s| s.trim())
                .filter(|s| !s.is_empty())
                .map(|s| s.parse::<u64>().map_err(|_| format!("非法的 length 参数：{s}")))
                .transpose()?;
            let (slice, _) = media_file_slice(kernel, &r, off, len)?;
            Ok(Some(md5_hex(&slice)))
        }
        "__mio_media_video_info" => {
            let r = req_arg(args, 0, "reference")?;
            Ok(Some(
                media_file_info_json(kernel, &r)
                    .map(|v| v.to_string())
                    .unwrap_or_else(|_| "null".to_string()),
            ))
        }
        "__mio_media_import_image" => {
            let v: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let b64 = v.get("base64").and_then(Value::as_str).unwrap_or("");
            let name = v.get("name").and_then(Value::as_str).unwrap_or("plugin.png");
            let bytes = base64::engine::general_purpose::STANDARD
                .decode(b64.trim())
                .map_err(|e| format!("base64 解码失败：{e}"))?;
            let rec = kernel.media().upload(name, "image/png", &bytes)?;
            Ok(Some(rec.reference))
        }
        "__mio_media_delete" => {
            let refs: Vec<String> = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_default();
            let deleted = kernel.media().delete(&refs);
            Ok(Some(deleted.to_string()))
        }
        "__mio_voice_profiles" => {
            let mut list = kernel
                .db()
                .run_blocking(|d| d.list_voice_profiles())
                .await
                .map_err(|e| e.to_string())?;
            for item in &mut list {
                if let Some(obj) = item.as_object_mut() {
                    let enabled = obj.get("enabled").and_then(Value::as_bool).unwrap_or(false);
                    let has_key = obj
                        .get("apiKey")
                        .and_then(Value::as_str)
                        .is_some_and(|s| !s.trim().is_empty());
                    let has_model = obj
                        .get("model")
                        .and_then(Value::as_str)
                        .is_some_and(|s| !s.trim().is_empty());
                    obj.insert("ready".to_string(), json!(enabled && has_key && has_model));
                    obj.insert("apiKey".to_string(), json!(""));
                }
            }
            Ok(Some(serde_json::to_string(&list).map_err(|e| e.to_string())?))
        }
        "__mio_tools_list" => {
            let list = kernel.tool_catalog();
            Ok(Some(serde_json::to_string(&list).map_err(|e| e.to_string())?))
        }
        "__mio_tools_call" => {
            let name = req_arg(args, 0, "name")?;
            if matches!(
                name.as_str(),
                "config_patch" | "config_create" | "config_delete" | "agent_run" | "code_exec"
            ) {
                return Err(format!("安全拦截：禁止插件经 tools.call 调用高危工具 '{name}'"));
            }
            let tool = kernel
                .tools()
                .get(&name)
                .ok_or_else(|| format!("内置工具 '{}' 不存在（禁止插件递归调用插件工具）", name))?;
            let map: Map<String, Value> = args
                .get(1)
                .and_then(|s| serde_json::from_str::<Value>(s).ok())
                .and_then(|v| v.as_object().cloned())
                .unwrap_or_default();
            mio_tools::validate_known_args(tool.as_ref(), &map)?;
            // 严禁信任插件入参 session_id（防借壳任意 FULL 会话免审跑 Shell），恒绑定隔离插件域（默认 GUARDED）
            let sid = format!("plugin:{}", plugin_id.trim());
            let access = tool.access();
            if access != mio_model::ToolAccess::Read {
                let display = format!("[plugin:{plugin_id}] {}", tool.approval_display(&map));
                kernel
                    .interactions()
                    .check_and_approve(&sid, &name, access, display, None, CancellationToken::new())
                    .await?;
            }
            let (sandbox_mode, sandbox_allow_network) = resolve_global_sandbox(kernel).await;
            let ctx = ToolCallContext {
                session_id: sid,
                call_id: uuid::Uuid::new_v4().to_string(),
                workspace_root: kernel.workspaces().default_dir().to_path_buf(),
                sandbox_mode,
                sandbox_allow_network,
                privileged_files: kernel.tools().privileged_files(),
                ..ToolCallContext::default()
            };
            let res = tool.invoke(&map, &ctx).await;
            Ok(Some(json!({ "text": res.text, "isError": res.is_error }).to_string()))
        }
        "__mio_memory_list" => {
            let q: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let st = q.get("scopeType").and_then(Value::as_str).unwrap_or("global");
            let sid = q.get("scopeId").and_then(Value::as_str).unwrap_or("").to_string();
            let scope = if st.eq_ignore_ascii_case("workspace") && !sid.is_empty() {
                MemoryScope::workspace(sid)
            } else {
                MemoryScope::global()
            };
            let list = kernel
                .memory()
                .run_blocking(move |m| m.get_files(&scope))
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&list).map_err(|e| e.to_string())?))
        }
        "__mio_knowledge_list" => {
            let list = kernel
                .knowledge()
                .run_blocking(|k| k.list_bases())
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&list).map_err(|e| e.to_string())?))
        }
        "__mio_knowledge_search" => {
            let q: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let kb_id = q.get("kbId").and_then(Value::as_str).unwrap_or("").to_string();
            let query = q.get("query").and_then(Value::as_str).unwrap_or("").to_string();
            let hits = kernel
                .knowledge_pipeline()
                .search(&kb_id, &query)
                .await?;
            Ok(Some(serde_json::to_string(&hits).map_err(|e| e.to_string())?))
        }
        "__mio_skills_list" => {
            let list = kernel.skills().list();
            Ok(Some(serde_json::to_string(&list).map_err(|e| e.to_string())?))
        }
        "__mio_skills_read" => {
            let name = req_arg(args, 0, "name")?;
            let body = kernel
                .skills()
                .read_text(&name, "SKILL.md")
                .ok_or_else(|| format!("技能 '{}' 不存在", name))?;
            Ok(Some(json!({ "name": name, "content": body }).to_string()))
        }
        "__mio_automation_list" => {
            let list = kernel.automations().list();
            Ok(Some(serde_json::to_string(&list).map_err(|e| e.to_string())?))
        }
        "__mio_workenv_read" => {
            let q: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let rel = q.get("path").and_then(Value::as_str).unwrap_or("");
            let root = kernel.workspaces().default_dir().to_path_buf();
            let target = resolve_safe_path(&root, rel)?;
            let text = std::fs::read_to_string(&target).map_err(|e| format!("读取工作区文件失败：{e}"))?;
            Ok(Some(json!({ "path": rel, "content": text }).to_string()))
        }
        "__mio_workenv_write" => {
            let q: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let rel = q.get("path").and_then(Value::as_str).unwrap_or("");
            let content = q.get("content").and_then(Value::as_str).unwrap_or("");
            let root = kernel.workspaces().default_dir().to_path_buf();
            let target = resolve_safe_path(&root, rel)?;
            if let Some(parent) = target.parent() {
                std::fs::create_dir_all(parent).map_err(|e| e.to_string())?;
            }
            std::fs::write(&target, content.as_bytes()).map_err(|e| e.to_string())?;
            let _ = kernel.events_sender().send(ServerEvent::Invalidate {
                scope: invalidate_scopes::WORKENV.to_string(),
                id: None,
                reply_id: None,
                message: None,
                versions: None,
            });
            Ok(Some(json!({ "ok": true, "path": rel }).to_string()))
        }
        other => Err(format!("暂未实现或未授权的桥接方法：{other}")),
    }
}

/// 插件 JS 宿主桥写操作成功后的统一 `ServerEvent::Invalidate` 广播（覆盖会话/消息/助手/预设/设置/媒体/工作区）。
pub(crate) fn emit_plugin_write_invalidate(
    kernel: &AgentKernel,
    bridge_name: &str,
    args: &[String],
) {
    let first_id = args
        .first()
        .map(|s| s.trim())
        .filter(|s| !s.is_empty() && !s.starts_with('{'))
        .map(ToOwned::to_owned);
    let send = |scope: &str, id: Option<String>| {
        let _ = kernel.events_sender().send(ServerEvent::Invalidate {
            scope: scope.to_string(),
            id,
            reply_id: None,
            message: None,
            versions: None,
        });
    };
    match bridge_name {
        "__mio_sessions_create"
        | "__mio_sessions_update"
        | "__mio_sessions_update_config"
        | "__mio_sessions_delete"
        | "__mio_sessions_fork" => send(invalidate_scopes::SESSIONS, first_id),
        "__mio_messages_append" | "__mio_messages_delete" => {
            send(invalidate_scopes::MESSAGES, first_id);
            send(invalidate_scopes::SESSIONS, None);
        }
        "__mio_assistants_create" | "__mio_assistants_update" | "__mio_assistants_delete" => {
            send(invalidate_scopes::ASSISTANTS, first_id);
        }
        "__mio_presets_upsert" | "__mio_presets_delete" => {
            send(invalidate_scopes::PRESETS, first_id);
        }
        "__mio_settings_update" => send(invalidate_scopes::CONFIG, None),
        "__mio_media_import_image" | "__mio_media_delete" => {
            send(invalidate_scopes::MEDIA, first_id);
        }
        "__mio_workenv_write" | "__mio_workenv_delete" => send(invalidate_scopes::WORKSPACE, None),
        "__mio_memory_write" | "__mio_memory_delete" => send(invalidate_scopes::MEMORY, None),
        "__mio_knowledge_create_base"
        | "__mio_knowledge_delete_base"
        | "__mio_knowledge_import_text"
        | "__mio_knowledge_delete_doc" => send(invalidate_scopes::KNOWLEDGE, first_id),
        "__mio_automation_upsert" | "__mio_automation_delete" => {
            send(invalidate_scopes::AUTOMATIONS, first_id);
        }
        _ => {}
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn md5_and_sha1_match_rfc_test_vectors() {
        assert_eq!(md5_hex(b""), "d41d8cd98f00b204e9800998ecf8427e");
        assert_eq!(md5_hex(b"abc"), "900150983cd24fb0d6963f7d28e17f72");
        assert_eq!(sha1_hex(b""), "da39a3ee5e6b4b0d3255bfef95601890afd80709");
        assert_eq!(
            sha1_hex(b"abc"),
            "a9993e364706816aba3e25717850c26c9cd0d89d"
        );
    }
}
