//! 服务端状态链锚点与 5 不变式续传校验（OpenAI Responses `previous_response_id` / Gemini Interactions `previous_interaction_id`）。

use crate::compression::ChainWindow;
use mio_llm::{PromptMessage, ServerStateResume, ToolDefinition};
use mio_model::{ChatMessage, ChatMessagePart, ProviderType};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};

/// 存储在 `ChatMessagePart::NativeState.payload["kind"]` 中的服务端状态链锚点标记。
pub const SERVER_STATE_ANCHOR_KIND: &str = "server_state_anchor";
/// OpenAI Responses API 服务端保留 30 天，门禁设 29 天防止临界过期 404。
pub const OPENAI_SERVER_STATE_TTL_MS: i64 = 29 * 86_400_000;
/// Gemini Interactions API 服务端保留 7 天，门禁设 6 天防止临界过期 404。
pub const GEMINI_SERVER_STATE_TTL_MS: i64 = 6 * 86_400_000;

/// 返回协议对应的服务端状态链 TTL（毫秒）；不支持服务端状态链的协议返回 `None`。
pub fn server_state_ttl_ms(protocol: ProviderType) -> Option<i64> {
    match protocol {
        ProviderType::OpenAIResponses => Some(OPENAI_SERVER_STATE_TTL_MS),
        ProviderType::GeminiInteractions => Some(GEMINI_SERVER_STATE_TTL_MS),
        ProviderType::OpenAI | ProviderType::Claude | ProviderType::Google => None,
    }
}

/// 构造 `server_state_anchor` 专有载荷（存入 `ChatMessagePart::NativeState.payload`）。
pub fn build_server_state_anchor_payload(
    remote_id: &str,
    created_at_ms: i64,
    ancestor_hash: &str,
) -> Value {
    json!({
        "kind": SERVER_STATE_ANCHOR_KIND,
        "remoteId": remote_id,
        "createdAtMs": created_at_ms,
        "ancestorHash": ancestor_hash,
    })
}

/// 判断某 `NativeState.payload` 是否为服务端状态链锚点（回放普通块时须跳过）。
pub fn is_server_state_anchor(payload: &Value) -> bool {
    payload
        .get("kind")
        .and_then(Value::as_str)
        .is_some_and(|k| k == SERVER_STATE_ANCHOR_KIND)
}

/// 计算确定性前缀 SHA-256 指纹：任意系统提示、工具定义、历史编辑、分叉或删改都会改变指纹。
pub fn compute_ancestor_hash(
    messages: &[PromptMessage],
    tools: &[ToolDefinition],
    system_hint: &str,
) -> String {
    let mut h = Sha256::new();
    h.update(b"mio-ancestor-v1\n");
    h.update((system_hint.len() as u64).to_le_bytes());
    h.update(system_hint.as_bytes());
    h.update((tools.len() as u64).to_le_bytes());
    for t in tools {
        h.update((t.name.len() as u64).to_le_bytes());
        h.update(t.name.as_bytes());
        h.update((t.description.len() as u64).to_le_bytes());
        h.update(t.description.as_bytes());
        let schema = canonical_json(&t.input_schema);
        h.update((schema.len() as u64).to_le_bytes());
        h.update(schema.as_bytes());
    }
    h.update((messages.len() as u64).to_le_bytes());
    for m in messages {
        h.update((m.role.len() as u64).to_le_bytes());
        h.update(m.role.as_bytes());
        h.update((m.texts.len() as u64).to_le_bytes());
        for txt in &m.texts {
            h.update((txt.len() as u64).to_le_bytes());
            h.update(txt.as_bytes());
        }
        h.update((m.images.len() as u64).to_le_bytes());
        for img in &m.images {
            h.update((img.url.len() as u64).to_le_bytes());
            h.update(img.url.as_bytes());
            if let Some(mt) = &img.mime_type {
                h.update([1u8]);
                h.update((mt.len() as u64).to_le_bytes());
                h.update(mt.as_bytes());
            } else {
                h.update([0u8]);
            }
            if let Some(b64) = &img.base64_data {
                h.update([1u8]);
                h.update((b64.len() as u64).to_le_bytes());
                h.update(b64.as_bytes());
            } else {
                h.update([0u8]);
            }
        }
        h.update((m.videos.len() as u64).to_le_bytes());
        for vid in &m.videos {
            h.update((vid.url.len() as u64).to_le_bytes());
            h.update(vid.url.as_bytes());
            h.update((vid.mime.len() as u64).to_le_bytes());
            h.update(vid.mime.as_bytes());
        }
        h.update((m.tool_calls.len() as u64).to_le_bytes());
        for tc in &m.tool_calls {
            h.update((tc.id.len() as u64).to_le_bytes());
            h.update(tc.id.as_bytes());
            h.update((tc.name.len() as u64).to_le_bytes());
            h.update(tc.name.as_bytes());
            let args = canonical_json(&Value::Object(tc.arguments.clone()));
            h.update((args.len() as u64).to_le_bytes());
            h.update(args.as_bytes());
        }
        if let Some(cid) = &m.tool_call_id {
            h.update([1u8]);
            h.update((cid.len() as u64).to_le_bytes());
            h.update(cid.as_bytes());
        } else {
            h.update([0u8]);
        }
        if let Some(tname) = &m.tool_name {
            h.update([1u8]);
            h.update((tname.len() as u64).to_le_bytes());
            h.update(tname.as_bytes());
        } else {
            h.update([0u8]);
        }
    }
    let digest = h.finalize();
    let mut out = String::with_capacity(64);
    for b in digest {
        use std::fmt::Write;
        let _ = write!(&mut out, "{b:02x}");
    }
    out
}

/// 严格 5 不变式检查，决定本轮能否启用服务端状态链增量续传：
/// 1. 目标协议支持服务端状态链（OpenAI Responses / Gemini Interactions）；
/// 2. 锚点位于当前最新摘要 checkpoint 之后的活跃窗口内；
/// 3. `(protocol, origin_provider_id, origin_model_id)` 与当前目标 100% 精确一致；
/// 4. 锚点在 TTL 窗口内（OpenAI < 29d / Gemini < 6d）；
/// 5. `anchor.ancestorHash == current_ancestor_hash`（任何历史编辑、分叉、系统提示或工具变更即自动失效）。
pub fn resolve_server_state_resume(
    chain: &[ChatMessage],
    target_protocol: ProviderType,
    target_provider_origin: &str,
    target_model_id: &str,
    now_ms: i64,
    current_ancestor_hash: &str,
) -> Option<ServerStateResume> {
    let ttl_ms = server_state_ttl_ms(target_protocol)?;
    if target_provider_origin.is_empty()
        || target_model_id.is_empty()
        || current_ancestor_hash.is_empty()
    {
        return None;
    }
    let window = ChainWindow::prompt_window(chain);
    let target_db = target_protocol.as_db_str();

    // 仅查找活跃窗口内最后一条助手消息（若其后又发生摘要或换模，最新助手锚点不匹配即返回 None）。
    for msg in window.iter().rev() {
        for part in msg.parts.iter().rev() {
            let ChatMessagePart::NativeState {
                protocol,
                origin_provider_id,
                origin_model_id,
                payload,
                ..
            } = part
            else {
                continue;
            };
            if !is_server_state_anchor(payload) {
                continue;
            }
            let proto_ok = protocol.replace('_', "").eq_ignore_ascii_case(target_db);
            if !proto_ok
                || origin_provider_id != target_provider_origin
                || origin_model_id != target_model_id
            {
                return None;
            }
            let remote_id = payload
                .get("remoteId")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())?;
            let created_at_ms = payload.get("createdAtMs").and_then(Value::as_i64)?;
            let ancestor_hash = payload
                .get("ancestorHash")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())?;
            if created_at_ms <= 0 || now_ms < created_at_ms || (now_ms - created_at_ms) >= ttl_ms {
                return None;
            }
            if ancestor_hash != current_ancestor_hash {
                return None;
            }
            return Some(ServerStateResume {
                previous_id: remote_id.to_string(),
                ancestor_hash: ancestor_hash.to_string(),
            });
        }
    }
    None
}

fn canonical_json(val: &Value) -> String {
    match val {
        Value::Object(map) => {
            let mut keys: Vec<&String> = map.keys().collect();
            keys.sort();
            let mut out = String::from("{");
            for (idx, k) in keys.iter().enumerate() {
                if idx > 0 {
                    out.push(',');
                }
                out.push_str(&serde_json::to_string(k).unwrap_or_default());
                out.push(':');
                out.push_str(&canonical_json(&map[*k]));
            }
            out.push('}');
            out
        }
        Value::Array(arr) => {
            let mut out = String::from("[");
            for (idx, item) in arr.iter().enumerate() {
                if idx > 0 {
                    out.push(',');
                }
                out.push_str(&canonical_json(item));
            }
            out.push(']');
            out
        }
        other => serde_json::to_string(other).unwrap_or_default(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use mio_model::ChatRole;

    fn msg_with_parts(id: &str, role: ChatRole, parts: Vec<ChatMessagePart>) -> ChatMessage {
        ChatMessage {
            id: id.into(),
            role,
            parts,
            slot_id: Some(id.into()),
            slot_order: 0,
            version_index: 0,
            is_selected: true,
            model_id: None,
            source: "assistant".into(),
            created_at: 1000,
            finished_at: Some(1000),
            usage: None,
            last_usage: None,
            stats: None,
            receipt_placement: None,
        }
    }

    #[test]
    fn ancestor_hash_is_deterministic_and_sensitive_to_any_prefix_mutation() {
        let m1 = vec![PromptMessage::text("user", "hello")];
        let m2 = vec![PromptMessage::text("user", "hello!")];
        let t1 = vec![ToolDefinition {
            name: "read".into(),
            description: "Read file".into(),
            input_schema: json!({"b": 1, "a": 2}),
        }];
        let t1_reordered = vec![ToolDefinition {
            name: "read".into(),
            description: "Read file".into(),
            input_schema: json!({"a": 2, "b": 1}),
        }];
        let h1 = compute_ancestor_hash(&m1, &t1, "sys");
        let h1_re = compute_ancestor_hash(&m1, &t1_reordered, "sys");
        assert_eq!(h1, h1_re, "键序不同的 JSON schema 须哈希一致");
        assert_ne!(h1, compute_ancestor_hash(&m2, &t1, "sys"));
        assert_ne!(h1, compute_ancestor_hash(&m1, &t1, "sys2"));

        // 替换图片或视频附件须使 ancestorHash 失效，避免复用旧多模态服务端状态链
        let mut m_img1 = PromptMessage::text("user", "");
        m_img1.images.push(mio_llm::PromptImage {
            url: "mio-img://cat".into(),
            mime_type: Some("image/png".into()),
            base64_data: None,
        });
        let mut m_img2 = PromptMessage::text("user", "");
        m_img2.images.push(mio_llm::PromptImage {
            url: "mio-img://dog".into(),
            mime_type: Some("image/png".into()),
            base64_data: None,
        });
        assert_ne!(
            compute_ancestor_hash(&[m_img1], &t1, "sys"),
            compute_ancestor_hash(&[m_img2], &t1, "sys"),
        );

        let mut m_vid1 = PromptMessage::text("user", "");
        m_vid1.videos.push(mio_llm::PromptVideo {
            url: "mio-video://a".into(),
            mime: "video/mp4".into(),
        });
        let mut m_vid2 = PromptMessage::text("user", "");
        m_vid2.videos.push(mio_llm::PromptVideo {
            url: "mio-video://b".into(),
            mime: "video/mp4".into(),
        });
        assert_ne!(
            compute_ancestor_hash(&[m_vid1], &t1, "sys"),
            compute_ancestor_hash(&[m_vid2], &t1, "sys"),
        );
    }

    #[test]
    fn resolve_server_state_resume_enforces_all_five_invariants() {
        let now = 10_000_000_000i64;
        let hash = "abc123";
        let origin = "2:p1@https://api.openai.com/v1";
        let anchor_msg = msg_with_parts(
            "a1",
            ChatRole::Assistant,
            vec![
                ChatMessagePart::Text {
                    content: "ok".into(),
                },
                ChatMessagePart::NativeState {
                    protocol: "openai_responses".into(),
                    origin_provider_id: origin.into(),
                    origin_model_id: "gpt-5.4".into(),
                    payload: build_server_state_anchor_payload("resp_1", now - 1000, hash),
                    block_order: None,
                },
            ],
        );

        // 正例：5 不变式全满足
        let ok = resolve_server_state_resume(
            std::slice::from_ref(&anchor_msg),
            ProviderType::OpenAIResponses,
            origin,
            "gpt-5.4",
            now,
            hash,
        );
        assert_eq!(
            ok.as_ref().map(|r| r.previous_id.as_str()),
            Some("resp_1")
        );

        // 反例 1：换模型或换 origin
        assert!(resolve_server_state_resume(
            std::slice::from_ref(&anchor_msg),
            ProviderType::OpenAIResponses,
            origin,
            "gpt-5.5",
            now,
            hash
        )
        .is_none());

        // 反例 2：超 TTL（>= 29d）
        assert!(resolve_server_state_resume(
            std::slice::from_ref(&anchor_msg),
            ProviderType::OpenAIResponses,
            origin,
            "gpt-5.4",
            now + OPENAI_SERVER_STATE_TTL_MS,
            hash
        )
        .is_none());

        // 反例 3：ancestorHash 变动（编辑/分叉/改系统提示）
        assert!(resolve_server_state_resume(
            std::slice::from_ref(&anchor_msg),
            ProviderType::OpenAIResponses,
            origin,
            "gpt-5.4",
            now,
            "mutated_hash"
        )
        .is_none());

        // 反例 4：锚点后出现摘要 checkpoint
        let summary = msg_with_parts(
            "s1",
            ChatRole::Assistant,
            vec![ChatMessagePart::Summary {
                content: "sum".into(),
                folded_from_id: "a1".into(),
                folded_to_id: "a1".into(),
                created_at: now,
            }],
        );
        assert!(resolve_server_state_resume(
            &[anchor_msg, summary],
            ProviderType::OpenAIResponses,
            origin,
            "gpt-5.4",
            now,
            hash
        )
        .is_none());
    }
}
