//! 聊天时间线 → `ChatHistoryLine` 精确来源回放（从 `builder.rs` 抽离）。
//!
//! 核心护栏（P4）：
//! - 仅当 `(protocol, origin_provider_id, origin_model_id)` 与目标完全一致时放行 `ChatMessagePart::NativeState` 与 `Tool.thought_signature`；
//! - 跨模型 / 跨渠道 / 跨摘要 checkpoint 自动剥离异源签名与专有块；
//! - 支持尾插 `NativeState` 回绑至前驱工具段（防流式 `PartPatch` 下标漂移）并避免与旧 `Thinking.signature` 双重回放；
//! - 内置 Gemini `"skip_thought_signature_validator"` 跨协议工具兜底、Claude 未签名 `tool_use` 历史检测与 DeepSeek 同源带工具全助手轮 `reasoning_content` 保活。

use crate::compression::ChainWindow;
use crate::preset::ChatHistoryLine;
use crate::server_state::is_server_state_anchor;
use mio_llm::{BlockKind, NativeBlock, PromptImage, PromptMessage, PromptVideo, ToolCall};
use mio_model::{ChatMessage, ChatMessagePart, ChatRole, ProviderType};
use serde_json::Value;
use std::path::PathBuf;

/// Gemini 跨模型/跨协议历史函数调用缺失 `thoughtSignature` 时的官方绕过哨兵。
pub const GEMINI_SKIP_THOUGHT_SIGNATURE: &str = "skip_thought_signature_validator";

/// 目标回放上下文：决定哪些 `NativeState` 与 `Tool.thought_signature` 可原样回放。
#[derive(Debug, Clone, Default)]
pub struct HistoryReplayContext {
    pub target_protocol: Option<ProviderType>,
    pub target_provider_origin: String,
    pub target_model_id: String,
    pub has_tools: bool,
    pub thinking_passback: bool,
    /// 允许内联读取本地文档附件的受控根目录白名单（为空时 Fail-Closed，绝不读盘）。
    pub allowed_attachment_roots: Vec<PathBuf>,
}

impl HistoryReplayContext {
    pub fn legacy(thinking_passback: bool) -> Self {
        Self {
            target_protocol: None,
            target_provider_origin: String::new(),
            target_model_id: String::new(),
            has_tools: false,
            thinking_passback,
            allowed_attachment_roots: Vec::new(),
        }
    }

    pub fn for_target(
        protocol: ProviderType,
        provider_origin: impl Into<String>,
        model_id: impl Into<String>,
        has_tools: bool,
        thinking_passback: bool,
    ) -> Self {
        Self {
            target_protocol: Some(protocol),
            target_provider_origin: provider_origin.into(),
            target_model_id: model_id.into(),
            has_tools,
            thinking_passback,
            allowed_attachment_roots: Vec::new(),
        }
    }

    pub fn with_allowed_attachment_roots(mut self, roots: Vec<PathBuf>) -> Self {
        self.allowed_attachment_roots = roots;
        self
    }

    fn matches_origin(&self, protocol: &str, provider_origin: &str, model_id: &str) -> bool {
        let Some(target) = self.target_protocol else {
            return false;
        };
        if self.target_provider_origin.is_empty() || self.target_model_id.is_empty() {
            return false;
        }
        let proto_ok = protocol
            .replace('_', "")
            .eq_ignore_ascii_case(target.as_db_str());
        proto_ok
            && provider_origin == self.target_provider_origin
            && model_id == self.target_model_id
    }

    fn is_gemini_target(&self) -> bool {
        matches!(
            self.target_protocol,
            Some(ProviderType::Google | ProviderType::GeminiInteractions)
        )
    }

    fn allow_legacy_claude_signature(&self) -> bool {
        matches!(self.target_protocol, None | Some(ProviderType::Claude))
    }
}

/// 检测历史消息中是否存在「缺少 Claude 签名思考块的 `assistant(tool_calls)` 段」：
/// Claude 启用 thinking 时若历史工具段缺签名会直接 400，上游可据此剥离本轮 thinking 防炸。
pub fn has_unsigned_claude_tool_history(messages: &[PromptMessage]) -> bool {
    messages.iter().any(|m| {
        m.role == "assistant"
            && !m.tool_calls.is_empty()
            && !m.native_blocks.iter().any(is_signed_claude_thinking_block)
    })
}

fn is_signed_claude_thinking_block(nb: &NativeBlock) -> bool {
    if nb.protocol != ProviderType::Claude {
        return false;
    }
    match nb.payload.get("type").and_then(Value::as_str) {
        Some("redacted_thinking") => true,
        Some("thinking") => nb
            .payload
            .get("signature")
            .and_then(Value::as_str)
            .is_some_and(|s| !s.trim().is_empty()),
        _ => false,
    }
}

pub fn history_from_timeline(
    chain: &[ChatMessage],
    thinking_passback: bool,
) -> Vec<ChatHistoryLine> {
    history_from_timeline_for_target(chain, &HistoryReplayContext::legacy(thinking_passback))
}

pub fn history_from_timeline_for_target(
    chain: &[ChatMessage],
    ctx: &HistoryReplayContext,
) -> Vec<ChatHistoryLine> {
    let window = ChainWindow::prompt_window(chain);
    let session_has_tools = ctx.has_tools
        || window
            .iter()
            .any(|m| m.parts.iter().any(|p| matches!(p, ChatMessagePart::Tool { .. })));
    let keep_reasoning = ctx.thinking_passback || (session_has_tools && is_deepseek_like(ctx));
    let mut out: Vec<ChatHistoryLine> = Vec::with_capacity(window.len());

    for msg in window {
        if msg.role == ChatRole::User {
            out.push(build_user_history_line(msg, &ctx.allowed_attachment_roots));
            continue;
        }
        append_assistant_history_lines(msg, ctx, keep_reasoning, &mut out);
    }
    out
}

fn is_deepseek_like(ctx: &HistoryReplayContext) -> bool {
    let model_low = ctx.target_model_id.to_ascii_lowercase();
    let origin_low = ctx.target_provider_origin.to_ascii_lowercase();
    model_low.contains("deepseek") || origin_low.contains("deepseek")
}

fn build_user_history_line(msg: &ChatMessage, allowed_roots: &[PathBuf]) -> ChatHistoryLine {
    let mut texts: Vec<String> = Vec::new();
    let mut images = Vec::new();
    let mut videos = Vec::new();
    for part in &msg.parts {
        match part {
            ChatMessagePart::Text { content } | ChatMessagePart::Summary { content, .. } => {
                texts.push(content.clone());
            }
            ChatMessagePart::Image { url } => images.push(PromptImage {
                url: url.clone(),
                mime_type: None,
                base64_data: None,
            }),
            ChatMessagePart::Document { url, file_name } if is_mp4(url, file_name) => {
                videos.push(PromptVideo {
                    url: url.clone(),
                    mime: "video/mp4".to_string(),
                });
            }
            ChatMessagePart::Document { url, file_name } => {
                texts.push(render_document_part_for_prompt(
                    url,
                    file_name,
                    allowed_roots,
                ));
            }
            _ => {}
        }
    }
    ChatHistoryLine {
        role: "user".to_string(),
        content: texts.join("\n"),
        images,
        videos,
        ..ChatHistoryLine::default()
    }
}

#[derive(Default)]
struct AssistantSegmentAcc {
    texts: Vec<String>,
    reasoning: String,
    native_blocks: Vec<NativeBlock>,
    block_order: Vec<BlockKind>,
    images: Vec<PromptImage>,
    videos: Vec<PromptVideo>,
    pending_calls: Vec<ToolCall>,
    pending_results: Vec<(String, String, String)>,
    has_exact_native_thinking: bool,
}

impl AssistantSegmentAcc {
    fn flush_tool_batch(&mut self, out: &mut Vec<ChatHistoryLine>) -> Option<usize> {
        if self.pending_calls.is_empty() {
            return None;
        }
        let assistant_idx = out.len();
        out.push(ChatHistoryLine {
            role: "assistant".to_string(),
            content: std::mem::take(&mut self.texts).join("\n"),
            reasoning: std::mem::take(&mut self.reasoning),
            images: std::mem::take(&mut self.images),
            videos: std::mem::take(&mut self.videos),
            tool_calls: std::mem::take(&mut self.pending_calls),
            native_blocks: std::mem::take(&mut self.native_blocks),
            block_order: std::mem::take(&mut self.block_order),
            ..ChatHistoryLine::default()
        });
        for (cid, tname, res_text) in std::mem::take(&mut self.pending_results) {
            out.push(ChatHistoryLine {
                role: "tool".to_string(),
                content: res_text,
                tool_call_id: Some(cid),
                tool_name: Some(tname),
                ..ChatHistoryLine::default()
            });
        }
        self.has_exact_native_thinking = false;
        Some(assistant_idx)
    }

    fn has_content(&self) -> bool {
        !self.texts.is_empty()
            || !self.reasoning.is_empty()
            || !self.native_blocks.is_empty()
            || !self.images.is_empty()
            || !self.videos.is_empty()
    }
}

fn append_assistant_history_lines(
    msg: &ChatMessage,
    ctx: &HistoryReplayContext,
    keep_reasoning: bool,
    out: &mut Vec<ChatHistoryLine>,
) {
    let msg_has_any_origin_native = msg
        .parts
        .iter()
        .any(|p| matches!(p, ChatMessagePart::NativeState { .. }));
    let msg_origin_matches_for_tools = if msg_has_any_origin_native {
        msg.parts.iter().any(|p| match p {
            ChatMessagePart::NativeState {
                protocol,
                origin_provider_id,
                origin_model_id,
                ..
            } => ctx.matches_origin(protocol, origin_provider_id, origin_model_id),
            _ => false,
        })
    } else {
        // 旧消息无 NativeState 标记时：若目标协议未指定或为 Google/GeminiInteractions 则放行既有 signature
        ctx.target_protocol.is_none() || ctx.is_gemini_target()
    };

    let mut acc = AssistantSegmentAcc::default();
    let mut last_tool_assistant_idx: Option<usize> = None;
    let mut tool_seq = 0usize;

    for part in &msg.parts {
        match part {
            ChatMessagePart::Tool {
                name,
                arguments,
                content,
                tool_call_id,
                thought_signature,
                status,
                ..
            } => {
                // 流式参数中途断流/损坏的工具卡仅作 UI 留痕，严禁编码成孤儿 tool_use 送往上游 API
                if matches!(
                    status,
                    Some(
                        mio_model::ToolCallStatus::Interrupted
                            | mio_model::ToolCallStatus::StreamingArgs
                    )
                ) {
                    continue;
                }
                tool_seq += 1;
                let cid = tool_call_id
                    .as_deref()
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .map(ToOwned::to_owned)
                    .unwrap_or_else(|| format!("hist_{}_{}", msg.id, tool_seq));
                let args_map = serde_json::from_str::<Value>(arguments)
                    .ok()
                    .and_then(|v| v.as_object().cloned())
                    .unwrap_or_default();
                let sig = resolve_tool_thought_signature(
                    thought_signature.as_deref(),
                    msg_origin_matches_for_tools,
                    ctx,
                );
                acc.pending_calls.push(ToolCall {
                    id: cid.clone(),
                    name: name.clone(),
                    arguments: args_map,
                    thought_signature: sig,
                });
                acc.pending_results.push((cid, name.clone(), content.clone()));
                last_tool_assistant_idx = None;
            }
            ChatMessagePart::NativeState {
                protocol,
                origin_provider_id,
                origin_model_id,
                payload,
                block_order,
            } => {
                if is_server_state_anchor(payload) {
                    continue;
                }
                if !ctx.matches_origin(protocol, origin_provider_id, origin_model_id) {
                    continue;
                }
                if !ctx.thinking_passback && is_thinking_native_payload(payload) {
                    continue;
                }
                let Some(obj) = payload.as_object().cloned() else {
                    continue;
                };
                let Some(proto) = ctx.target_protocol else {
                    continue;
                };
                let nb = NativeBlock {
                    protocol: proto,
                    payload: obj,
                };
                let parsed_order = block_order
                    .as_deref()
                    .map(parse_block_order)
                    .unwrap_or_default();
                // 尾插 NativeState 紧随工具批时：归属到当前 pending_calls 批，或若刚冲刷完则补挂到前驱工具段
                if !acc.pending_calls.is_empty() || last_tool_assistant_idx.is_none() {
                    if is_thinking_native_payload(payload) {
                        acc.has_exact_native_thinking = true;
                    }
                    acc.native_blocks.push(nb);
                    if acc.block_order.is_empty() && !parsed_order.is_empty() {
                        acc.block_order = parsed_order;
                    }
                } else if let Some(idx) = last_tool_assistant_idx {
                    if let Some(prev) = out.get_mut(idx) {
                        prev.native_blocks.push(nb);
                        if prev.block_order.is_empty() && !parsed_order.is_empty() {
                            prev.block_order = parsed_order;
                        }
                    }
                }
            }
            other => {
                if !acc.pending_calls.is_empty() {
                    last_tool_assistant_idx = acc.flush_tool_batch(out);
                } else {
                    last_tool_assistant_idx = None;
                }
                match other {
                    ChatMessagePart::Text { content }
                    | ChatMessagePart::Summary { content, .. } => acc.texts.push(content.clone()),
                    ChatMessagePart::Thinking {
                        content, signature, ..
                    } if keep_reasoning => {
                        if !acc.reasoning.is_empty() && !content.is_empty() {
                            acc.reasoning.push('\n');
                        }
                        acc.reasoning.push_str(content);
                        // 仅当旧消息无任何 NativeState 源标且目标允许 Claude 旧签名时兜底合成，杜绝跨模型泄露与双重回放
                        if ctx.thinking_passback
                            && !msg_has_any_origin_native
                            && !acc.has_exact_native_thinking
                            && ctx.allow_legacy_claude_signature()
                        {
                            if let Some(sig) =
                                signature.as_deref().map(str::trim).filter(|s| !s.is_empty())
                            {
                                let mut payload = serde_json::Map::new();
                                payload.insert(
                                    "type".to_string(),
                                    Value::String("thinking".to_string()),
                                );
                                payload.insert(
                                    "thinking".to_string(),
                                    Value::String(content.clone()),
                                );
                                payload.insert(
                                    "signature".to_string(),
                                    Value::String(sig.to_string()),
                                );
                                acc.native_blocks.push(NativeBlock {
                                    protocol: ProviderType::Claude,
                                    payload,
                                });
                            }
                        }
                    }
                    ChatMessagePart::Image { url } => acc.images.push(PromptImage {
                        url: url.clone(),
                        mime_type: None,
                        base64_data: None,
                    }),
                    ChatMessagePart::Document { url, file_name } if is_mp4(url, file_name) => {
                        acc.videos.push(PromptVideo {
                            url: url.clone(),
                            mime: "video/mp4".to_string(),
                        });
                    }
                    ChatMessagePart::Document { url, file_name } => {
                        acc.texts.push(render_document_part_for_prompt(
                            url,
                            file_name,
                            &ctx.allowed_attachment_roots,
                        ));
                    }
                    ChatMessagePart::Deliverable {
                        description, path, ..
                    } => {
                        acc.texts
                            .push(format!("[交付文件: {description} ({path})]"));
                    }
                    ChatMessagePart::A2ui { raw } => {
                        let preview: String = raw.trim().chars().take(400).collect();
                        if !preview.is_empty() {
                            acc.texts.push(format!("[交互卡片 A2UI: {preview}]"));
                        }
                    }
                    _ => {}
                }
            }
        }
    }

    if !acc.pending_calls.is_empty() {
        acc.flush_tool_batch(out);
    }
    if acc.has_content() || out.last().is_none_or(|m| m.role != "tool") {
        let is_interrupted = msg
            .stats
            .as_ref()
            .and_then(|s| s.get("interrupted"))
            .and_then(Value::as_bool)
            .unwrap_or(false);
        let content = if acc.texts.is_empty()
            && acc.images.is_empty()
            && acc.videos.is_empty()
            && acc.native_blocks.is_empty()
            && (!acc.reasoning.is_empty()
                || (out.last().is_none_or(|m| m.role != "tool") && is_interrupted))
        {
            "[生成已中断]".to_string()
        } else {
            acc.texts.join("\n")
        };
        out.push(ChatHistoryLine {
            role: "assistant".to_string(),
            content,
            reasoning: acc.reasoning,
            images: acc.images,
            videos: acc.videos,
            native_blocks: acc.native_blocks,
            block_order: acc.block_order,
            ..ChatHistoryLine::default()
        });
    }
}

fn resolve_tool_thought_signature(
    raw_sig: Option<&str>,
    origin_matches: bool,
    ctx: &HistoryReplayContext,
) -> Option<String> {
    let trimmed = raw_sig.map(str::trim).filter(|s| !s.is_empty());
    if origin_matches {
        if let Some(sig) = trimmed {
            return Some(sig.to_string());
        }
    }
    if ctx.is_gemini_target() {
        return Some(GEMINI_SKIP_THOUGHT_SIGNATURE.to_string());
    }
    None
}

fn is_thinking_native_payload(payload: &Value) -> bool {
    matches!(
        payload.get("type").and_then(Value::as_str),
        Some("thinking" | "redacted_thinking" | "reasoning" | "thought")
    )
}

fn parse_block_order(items: &[String]) -> Vec<BlockKind> {
    items
        .iter()
        .filter_map(|s| match s.to_ascii_uppercase().as_str() {
            "NATIVE" => Some(BlockKind::Native),
            "TEXT" => Some(BlockKind::Text),
            "TOOL" => Some(BlockKind::Tool),
            _ => None,
        })
        .collect()
}

fn is_mp4(url: &str, file_name: &str) -> bool {
    file_name.to_ascii_lowercase().ends_with(".mp4") || url.to_ascii_lowercase().ends_with(".mp4")
}

pub(crate) fn render_document_part_for_prompt(
    url: &str,
    file_name: &str,
    allowed_roots: &[PathBuf],
) -> String {
    const MAX_DOC_CHARS: usize = 12_000;
    const MAX_DOC_READ_BYTES: usize = 128 * 1024;
    if let Some((canonical, body, truncated)) = mio_llm::util::read_authorized_local_document_snippet(
        url,
        allowed_roots,
        MAX_DOC_READ_BYTES,
        MAX_DOC_CHARS,
    ) {
        let local_str = canonical.to_string_lossy();
        let suffix = if truncated {
            "\n...(文档较长已截断，完整内容可用工作区文件工具读取)"
        } else {
            ""
        };
        return format!(
            "<attached_document name=\"{file_name}\" path=\"{local_str}\">\n{body}{suffix}\n</attached_document>"
        );
    }
    format!("[附件文档: {file_name} (路径: {url})]")
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn asst_msg(id: &str, parts: Vec<ChatMessagePart>) -> ChatMessage {
        ChatMessage {
            id: id.into(),
            role: ChatRole::Assistant,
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
    fn exact_origin_native_state_replays_with_block_order_and_strips_foreign_models() {
        let origin = "2:p1@https://api.anthropic.com/v1";
        let msg = asst_msg(
            "m1",
            vec![
                ChatMessagePart::Thinking {
                    content: "".into(),
                    created_at: 1,
                    finished_at: Some(2),
                    signature: Some("sig_omitted".into()),
                },
                ChatMessagePart::Text {
                    content: "Answer".into(),
                },
                ChatMessagePart::NativeState {
                    protocol: "claude".into(),
                    origin_provider_id: origin.into(),
                    origin_model_id: "claude-opus-4-7".into(),
                    payload: json!({"type": "thinking", "thinking": "", "signature": "sig_omitted"}),
                    block_order: Some(vec!["NATIVE".into(), "TEXT".into()]),
                },
            ],
        );

        // 同源同模型：精确回放 1 次（不与旧 Thinking.signature 重复），并带 block_order
        let same_ctx = HistoryReplayContext::for_target(
            ProviderType::Claude,
            origin,
            "claude-opus-4-7",
            false,
            true,
        );
        let same = history_from_timeline_for_target(std::slice::from_ref(&msg), &same_ctx);
        assert_eq!(same.len(), 1);
        assert_eq!(same[0].native_blocks.len(), 1);
        assert_eq!(same[0].block_order, vec![BlockKind::Native, BlockKind::Text]);

        // 异模型：自动剥离异源 NativeState，且不得泄漏旧签名
        let diff_model = HistoryReplayContext::for_target(
            ProviderType::Claude,
            origin,
            "claude-sonnet-4-6",
            false,
            true,
        );
        let stripped = history_from_timeline_for_target(&[msg], &diff_model);
        assert_eq!(stripped.len(), 1);
        assert!(stripped[0].native_blocks.is_empty());
        assert!(stripped[0].block_order.is_empty());
    }

    #[test]
    fn gemini_cross_protocol_tool_call_injects_skip_thought_signature_sentinel() {
        let msg = asst_msg(
            "m1",
            vec![ChatMessagePart::Tool {
                name: "search".into(),
                content: "ok".into(),
                arguments: "{}".into(),
                running: false,
                tool_call_id: Some("call_1".into()),
                thought_signature: None,
                status: None,
                job_id: None,
            }],
        );
        let gemini_ctx = HistoryReplayContext::for_target(
            ProviderType::Google,
            "1:g@https://generativelanguage.googleapis.com/v1beta",
            "gemini-3-pro",
            true,
            true,
        );
        let lines = history_from_timeline_for_target(&[msg], &gemini_ctx);
        assert_eq!(
            lines[0].tool_calls[0].thought_signature.as_deref(),
            Some(GEMINI_SKIP_THOUGHT_SIGNATURE)
        );
    }

    #[test]
    fn deepseek_tool_session_preserves_reasoning_across_all_assistant_turns() {
        let m1 = asst_msg(
            "m1",
            vec![
                ChatMessagePart::Thinking {
                    content: "step 1 thought".into(),
                    created_at: 1,
                    finished_at: Some(2),
                    signature: None,
                },
                ChatMessagePart::Text {
                    content: "no tool call on turn 1".into(),
                },
            ],
        );
        let m2 = asst_msg(
            "m2",
            vec![ChatMessagePart::Tool {
                name: "calc".into(),
                content: "42".into(),
                arguments: "{}".into(),
                running: false,
                tool_call_id: Some("t1".into()),
                thought_signature: None,
                status: None,
                job_id: None,
            }],
        );
        let ds_ctx = HistoryReplayContext::for_target(
            ProviderType::OpenAI,
            "2:ds@https://api.deepseek.com/v1",
            "deepseek-reasoner",
            true,
            true,
        );
        let lines = history_from_timeline_for_target(&[m1, m2], &ds_ctx);
        assert_eq!(lines[0].reasoning, "step 1 thought");
    }

    #[test]
    fn interrupted_streaming_tool_is_never_replayed_as_orphan_tool_use() {
        let msg = asst_msg(
            "m-intr",
            vec![
                ChatMessagePart::Text {
                    content: "准备写文件".into(),
                },
                ChatMessagePart::Tool {
                    name: "workenv_write_file".into(),
                    content: "流式生成中断，未执行".into(),
                    arguments: r#"{"path":"broken"#.into(),
                    running: false,
                    tool_call_id: Some("tc_intr".into()),
                    thought_signature: None,
                    status: Some(mio_model::ToolCallStatus::Interrupted),
                    job_id: None,
                },
            ],
        );
        let lines = history_from_timeline(&[msg], true);
        assert_eq!(lines.len(), 1);
        assert_eq!(lines[0].role, "assistant");
        assert!(lines[0].tool_calls.is_empty());
        assert_eq!(lines[0].content, "准备写文件");
    }

    #[test]
    fn t03_pure_thinking_and_streaming_args_interrupted_message_synthesizes_non_empty_placeholder() {
        let mut msg = asst_msg(
            "m-think-crash",
            vec![
                ChatMessagePart::Thinking {
                    content: "正在思考复杂架构...".into(),
                    created_at: 1,
                    finished_at: Some(2),
                    signature: None,
                },
                ChatMessagePart::Tool {
                    name: "workenv_write_file".into(),
                    content: String::new(),
                    arguments: r#"{"path":"half"#.into(),
                    running: false,
                    tool_call_id: Some("tc_half_1".into()),
                    thought_signature: None,
                    status: Some(mio_model::ToolCallStatus::Interrupted),
                    job_id: None,
                },
                ChatMessagePart::Tool {
                    name: "workenv_shell".into(),
                    content: String::new(),
                    arguments: r#"{"command":"ec"#.into(),
                    running: true,
                    tool_call_id: Some("tc_half_2".into()),
                    thought_signature: None,
                    status: Some(mio_model::ToolCallStatus::StreamingArgs),
                    job_id: None,
                },
            ],
        );
        msg.stats = Some(json!({
            "requestCount": 1,
            "interrupted": true,
        }));

        for (proto, passback) in [
            (ProviderType::Claude, true),
            (ProviderType::Claude, false),
            (ProviderType::Google, true),
            (ProviderType::GeminiInteractions, false),
            (ProviderType::OpenAI, true),
            (ProviderType::OpenAIResponses, false),
        ] {
            let ctx = HistoryReplayContext::for_target(
                proto,
                "2:p1@https://api.example.com/v1",
                "model-x",
                true,
                passback,
            );
            let lines = history_from_timeline_for_target(std::slice::from_ref(&msg), &ctx);
            assert_eq!(lines.len(), 1, "proto={proto:?} passback={passback}");
            assert_eq!(lines[0].role, "assistant");
            assert!(
                lines[0].tool_calls.is_empty(),
                "Interrupted and StreamingArgs tools must never leak as orphan tool_calls: {lines:?}"
            );
            assert_eq!(
                lines[0].content, "[生成已中断]",
                "proto={proto:?} passback={passback} must synthesize non-empty placeholder"
            );
        }
    }

    #[test]
    fn unsigned_claude_tool_history_detector_catches_missing_signatures() {
        let unsigned = vec![PromptMessage {
            role: "assistant".into(),
            tool_calls: vec![ToolCall {
                id: "t1".into(),
                name: "ls".into(),
                arguments: Default::default(),
                thought_signature: None,
            }],
            ..Default::default()
        }];
        assert!(has_unsigned_claude_tool_history(&unsigned));
    }

    #[test]
    fn render_document_part_reads_bounded_utf8_even_when_multibyte_straddles_cap() {
        let nanos = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        let dir = std::env::temp_dir().join(format!("mio-doc-cap-{}-{nanos}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let file = dir.join("big_utf8.txt");
        // "A" + 60,000 × 3-byte Chinese chars (180,001 bytes > 128 KiB cap, with multibyte char straddling 131072)
        let mut content = String::with_capacity(180_010);
        content.push('A');
        for _ in 0..60_000 {
            content.push('中');
        }
        std::fs::write(&file, &content).unwrap();

        let allowed = vec![dir.clone()];
        let rendered =
            render_document_part_for_prompt(file.to_str().unwrap(), "big_utf8.txt", &allowed);
        assert!(rendered.contains("<attached_document name=\"big_utf8.txt\""));
        assert!(rendered.contains("A中中"));
        assert!(rendered.contains("文档较长已截断"));

        // 反例 1：未配置允许根目录时必须 Fail-Closed，绝不读取任意绝对路径
        let empty_roots =
            render_document_part_for_prompt(file.to_str().unwrap(), "big_utf8.txt", &[]);
        assert!(empty_roots.starts_with("[附件文档: big_utf8.txt"));

        // 反例 2：白名单之外的宿主机文件与内部敏感文件（.key/.env/server.json）一律禁止读盘
        let outside_dir = std::env::temp_dir().join(format!(
            "mio-doc-outside-{}-{nanos}",
            std::process::id()
        ));
        std::fs::create_dir_all(&outside_dir).unwrap();
        let outside_file = outside_dir.join("secret.txt");
        std::fs::write(&outside_file, "TOP_SECRET_OUTSIDE").unwrap();
        let outside_rendered = render_document_part_for_prompt(
            outside_file.to_str().unwrap(),
            "secret.txt",
            &allowed,
        );
        assert!(!outside_rendered.contains("TOP_SECRET_OUTSIDE"));
        assert!(outside_rendered.starts_with("[附件文档: secret.txt"));

        let denied_inside = dir.join("api_key.key");
        std::fs::write(&denied_inside, "SECRET_KEY_MATERIAL").unwrap();
        let denied_rendered = render_document_part_for_prompt(
            denied_inside.to_str().unwrap(),
            "api_key.key",
            &allowed,
        );
        assert!(!denied_rendered.contains("SECRET_KEY_MATERIAL"));
        assert!(denied_rendered.starts_with("[附件文档: api_key.key"));

        // 反例 3：相对路径、UNC 与 traversal 绝不从磁盘读取
        let rel = render_document_part_for_prompt("Cargo.toml", "Cargo.toml", &allowed);
        assert!(rel.starts_with("[附件文档: Cargo.toml"));

        let _ = std::fs::remove_dir_all(&dir);
        let _ = std::fs::remove_dir_all(&outside_dir);
    }
}
