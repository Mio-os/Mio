use crate::search_report::{canonicalize_search_report, merge_search_reports};
use mio_llm::{BlockKind, ChatStreamEvent, NativeBlock, PromptMessage, TokenUsage, ToolCall};
use mio_model::{ChatMessagePart, GenerationStats, PartPatch, ProviderType, WireTokenUsage};
use std::time::{SystemTime, UNIX_EPOCH};

pub const LIVE_STATS_THROTTLE_MS: i64 = 150;

/// 单轮流式事件应用器（对齐 JVM `RoundStreamApplier.kt`）：
/// - `ThinkingDelta` / `TextDelta` 直接以 O(delta) 产出 `PartPatch`，零全量拷贝；
/// - 真实累计多步回合的 `request_count`、`total_usage`、`last_usage`、`tool_time_ms`、`ttft` 与 `interrupted`；
/// - 记录每步局部切片，保证多步工具调用向 Claude/DeepSeek/Responses 完整回放思考签名与块序。
#[derive(Debug)]
pub struct RoundStreamApplier {
    parts: Vec<ChatMessagePart>,
    texts: Vec<String>,
    thinking: String,
    tool_calls: Vec<ToolCall>,
    native_blocks: Vec<NativeBlock>,
    block_order: Vec<BlockKind>,
    step_texts_start: usize,
    step_thinking_start: usize,
    step_native_blocks_start: usize,
    step_block_order: Vec<BlockKind>,
    step_started_at_ms: i64,
    step_first_token_at_ms: Option<i64>,
    last_step_usage: Option<TokenUsage>,
    total_usage: Option<TokenUsage>,
    request_count: i32,
    tool_time_ms: i64,
    ttft_sum_ms: i64,
    ttft_count: i32,
    interrupted: bool,
    paused: bool,
    started_at_ms: i64,
    first_token_at_ms: Option<i64>,
    last_stats_emit_ms: i64,
    approx_output_chars: usize,
    origin_protocol: Option<ProviderType>,
    origin_provider_id: String,
    origin_model_id: String,
    flushed_native_blocks_len: usize,
    /// 待落库尾插的协议专有块（如 Claude thinking 签名 / Responses 加密推理 / 服务端状态锚点）。
    /// 严禁在多步流式期间直接插入 `self.parts`，否则会与未收到该块 `PartPatch` 的客户端产生下标偏移。
    native_state_parts: Vec<ChatMessagePart>,
}

#[derive(Debug, Default)]
pub struct AppliedDelta {
    pub patches: Vec<PartPatch>,
    pub stats_update: Option<(WireTokenUsage, GenerationStats)>,
}

impl RoundStreamApplier {
    pub fn new(initial_parts: Vec<ChatMessagePart>) -> Self {
        let now = now_ms();
        Self {
            parts: initial_parts,
            texts: Vec::new(),
            thinking: String::new(),
            tool_calls: Vec::new(),
            native_blocks: Vec::new(),
            block_order: Vec::new(),
            step_texts_start: 0,
            step_thinking_start: 0,
            step_native_blocks_start: 0,
            step_block_order: Vec::new(),
            step_started_at_ms: now,
            step_first_token_at_ms: None,
            last_step_usage: None,
            total_usage: None,
            request_count: 0,
            tool_time_ms: 0,
            ttft_sum_ms: 0,
            ttft_count: 0,
            interrupted: false,
            paused: false,
            started_at_ms: now,
            first_token_at_ms: None,
            last_stats_emit_ms: 0,
            approx_output_chars: 0,
            origin_protocol: None,
            origin_provider_id: String::new(),
            origin_model_id: String::new(),
            flushed_native_blocks_len: 0,
            native_state_parts: Vec::new(),
        }
    }

    /// 绑定当前回合的精确生成身份，供步尾尾插 `ChatMessagePart::NativeState` 持久化防串台。
    pub fn set_origin(
        &mut self,
        protocol: ProviderType,
        origin_provider_id: impl Into<String>,
        origin_model_id: impl Into<String>,
    ) {
        self.origin_protocol = Some(protocol);
        self.origin_provider_id = origin_provider_id.into();
        self.origin_model_id = origin_model_id.into();
    }

    /// 尾插服务端状态链锚点（不改任何前序下标，零 `PartPatch` 漂移）。
    pub fn record_server_state_anchor(
        &mut self,
        protocol: ProviderType,
        payload: serde_json::Value,
    ) {
        if self.origin_provider_id.is_empty() || self.origin_model_id.is_empty() {
            return;
        }
        self.native_state_parts.push(ChatMessagePart::NativeState {
            protocol: protocol.as_db_str().to_string(),
            origin_provider_id: self.origin_provider_id.clone(),
            origin_model_id: self.origin_model_id.clone(),
            payload,
            block_order: None,
        });
    }

    /// 为本步刚落入 `native_state_parts` 的最新 `server_state_anchor` 补齐 `createdAtMs` 与 `ancestorHash`，
    /// 并剔除同回合更早步留下的旧锚点，确保落盘锚点与跨回合续传校验契约 100% 匹配。
    pub fn stamp_latest_server_state_anchor(
        &mut self,
        created_at_ms: i64,
        ancestor_hash: &str,
    ) -> bool {
        if created_at_ms <= 0 || ancestor_hash.is_empty() {
            return false;
        }
        let Some(latest_idx) = self.native_state_parts.iter().rposition(|p| {
            matches!(
                p,
                ChatMessagePart::NativeState { payload, .. }
                    if payload
                        .get("kind")
                        .and_then(|v| v.as_str())
                        .is_some_and(|k| k == "server_state_anchor")
            )
        }) else {
            return false;
        };
        if let ChatMessagePart::NativeState { payload, .. } = &mut self.native_state_parts[latest_idx] {
            if let Some(obj) = payload.as_object_mut() {
                obj.insert("createdAtMs".to_string(), serde_json::json!(created_at_ms));
                obj.insert(
                    "ancestorHash".to_string(),
                    serde_json::Value::String(ancestor_hash.to_string()),
                );
            }
        }
        let mut idx = 0usize;
        self.native_state_parts.retain(|p| {
            let keep = if idx == latest_idx {
                true
            } else {
                !matches!(
                    p,
                    ChatMessagePart::NativeState { payload, .. }
                        if payload
                            .get("kind")
                            .and_then(|v| v.as_str())
                            .is_some_and(|k| k == "server_state_anchor")
                )
            };
            idx += 1;
            keep
        });
        true
    }

    /// 把本步收到的 `NativeBlock` 尾插为持久化 `ChatMessagePart::NativeState`（零流式下标漂移，完整保活 Claude `display: "omitted"` 空文本签名块）。
    fn flush_step_native_states(&mut self) {
        if self.flushed_native_blocks_len >= self.native_blocks.len() {
            return;
        }
        let step_order: Option<Vec<String>> = if self.step_block_order.is_empty() {
            None
        } else {
            Some(
                self.step_block_order
                    .iter()
                    .map(|k| match k {
                        BlockKind::Native => "NATIVE".to_string(),
                        BlockKind::Text => "TEXT".to_string(),
                        BlockKind::Tool => "TOOL".to_string(),
                    })
                    .collect(),
            )
        };
        let mut order_attached = false;
        for nb in &self.native_blocks[self.flushed_native_blocks_len..] {
            let proto = self.origin_protocol.unwrap_or(nb.protocol);
            let is_anchor = nb
                .payload
                .get("kind")
                .and_then(|v| v.as_str())
                .is_some_and(|k| k == "server_state_anchor");
            let block_order = if !is_anchor && !order_attached {
                order_attached = true;
                step_order.clone()
            } else {
                None
            };
            self.native_state_parts.push(ChatMessagePart::NativeState {
                protocol: proto.as_db_str().to_string(),
                origin_provider_id: self.origin_provider_id.clone(),
                origin_model_id: self.origin_model_id.clone(),
                payload: serde_json::Value::Object(nb.payload.clone()),
                block_order,
            });
        }
        self.flushed_native_blocks_len = self.native_blocks.len();
    }

    /// 开始新一轮 LLM 请求步：记录步边界偏移、累计请求次数并重置步级状态。
    pub fn begin_step(&mut self) {
        self.request_count += 1;
        self.step_texts_start = self.texts.len();
        self.step_thinking_start = self.thinking.len();
        self.step_native_blocks_start = self.native_blocks.len();
        self.step_block_order.clear();
        self.step_started_at_ms = now_ms();
        self.step_first_token_at_ms = None;
        self.last_step_usage = None;
        self.paused = false;
    }

    pub fn record_tool_duration(&mut self, duration_ms: i64) {
        if duration_ms > 0 {
            self.tool_time_ms += duration_ms;
        }
    }

    pub fn mark_interrupted(&mut self) {
        self.interrupted = true;
    }

    pub fn paused(&self) -> bool {
        self.paused
    }

    pub fn step_usage(&self) -> Option<TokenUsage> {
        self.last_step_usage
    }

    pub fn last_usage(&self) -> Option<TokenUsage> {
        self.last_step_usage.or(self.total_usage)
    }

    /// 构造本步完整助手消息（保留本步思考文本、`native_blocks` 签名块与 `block_order`），供多步工具循环原样回放。
    pub fn build_step_assistant_message(
        &self,
        step_calls: Vec<ToolCall>,
        include_thinking: bool,
    ) -> PromptMessage {
        let step_text: String = self
            .texts
            .get(self.step_texts_start..)
            .map(|s| s.concat())
            .unwrap_or_default();
        let texts = if step_text.is_empty() {
            Vec::new()
        } else {
            vec![step_text]
        };
        let reasoning = if include_thinking {
            self.thinking
                .get(self.step_thinking_start..)
                .unwrap_or_default()
                .to_string()
        } else {
            String::new()
        };
        let native_blocks = if include_thinking {
            self.native_blocks
                .get(self.step_native_blocks_start..)
                .map(|s| s.to_vec())
                .unwrap_or_default()
        } else {
            Vec::new()
        };
        let block_order = if include_thinking {
            self.step_block_order.clone()
        } else {
            Vec::new()
        };
        PromptMessage {
            role: "assistant".to_string(),
            texts,
            tool_calls: step_calls,
            reasoning,
            native_blocks,
            block_order,
            ..PromptMessage::default()
        }
    }

    /// 分段落库后重置可视化 parts 与全部累计文本/工具/思维缓冲，为插话后的新回复段做准备。
    pub fn take_segment_parts(&mut self) -> Vec<ChatMessagePart> {
        self.close_open_thinking(now_ms());
        self.texts.clear();
        self.thinking.clear();
        self.tool_calls.clear();
        self.native_blocks.clear();
        self.block_order.clear();
        self.step_texts_start = 0;
        self.step_thinking_start = 0;
        self.step_native_blocks_start = 0;
        self.flushed_native_blocks_len = 0;
        self.step_block_order.clear();
        self.started_at_ms = now_ms();
        let mut out = std::mem::take(&mut self.parts);
        out.extend(std::mem::take(&mut self.native_state_parts));
        out
    }

    /// 构造带关闭思考时间戳与尾部 `NativeState` 的持久化快照（不破坏流式中的 `self.parts` 下标）。
    pub fn snapshot_parts_for_persist(&self) -> Vec<ChatMessagePart> {
        let mut out = self.parts.clone();
        if let Some(ChatMessagePart::Thinking { finished_at, .. }) = out.last_mut() {
            if finished_at.is_none() {
                *finished_at = Some(now_ms());
            }
        }
        out.extend(self.native_state_parts.iter().cloned());
        out
    }

    pub fn started_at_ms(&self) -> i64 {
        self.started_at_ms
    }

    pub fn parts(&self) -> &[ChatMessagePart] {
        &self.parts
    }

    pub fn text(&self) -> String {
        self.texts.concat()
    }

    pub fn thinking(&self) -> &str {
        &self.thinking
    }

    pub fn tool_calls(&self) -> &[ToolCall] {
        &self.tool_calls
    }

    pub fn native_blocks(&self) -> &[NativeBlock] {
        &self.native_blocks
    }

    pub fn block_order(&self) -> &[BlockKind] {
        &self.block_order
    }

    pub fn usage(&self) -> Option<TokenUsage> {
        self.total_usage
    }

    pub fn into_parts(mut self) -> Vec<ChatMessagePart> {
        self.close_open_thinking(now_ms());
        self.parts.extend(self.native_state_parts);
        self.parts
    }

    pub fn current_stats(&self, now: i64) -> (WireTokenUsage, GenerationStats) {
        let wire_usage = self
            .total_usage
            .map(|u| WireTokenUsage {
                prompt_tokens: u.prompt_tokens,
                cached_tokens: u.cached_tokens,
                completion_tokens: u.completion_tokens,
                reported: None,
            })
            .unwrap_or_default();
        let total_elapsed = (now - self.started_at_ms).max(0);
        let model_time_ms = (total_elapsed - self.tool_time_ms).max(0);
        (
            wire_usage,
            GenerationStats {
                request_count: self.request_count.max(1),
                model_time_ms,
                tool_time_ms: self.tool_time_ms,
                ttft_sum_ms: self.ttft_sum_ms,
                ttft_count: self.ttft_count,
                interrupted: self.interrupted,
                context_budget: None,
            },
        )
    }

    pub fn last_wire_usage(&self) -> WireTokenUsage {
        self.last_usage()
            .map(|u| WireTokenUsage {
                prompt_tokens: u.prompt_tokens,
                cached_tokens: u.cached_tokens,
                completion_tokens: u.completion_tokens,
                reported: None,
            })
            .unwrap_or_default()
    }

    fn note_first_token(&mut self, now: i64) {
        if self.first_token_at_ms.is_none() {
            self.first_token_at_ms = Some(now);
        }
        if self.step_first_token_at_ms.is_none() {
            self.step_first_token_at_ms = Some(now);
            self.ttft_sum_ms += (now - self.step_started_at_ms).max(0);
            self.ttft_count += 1;
        }
    }

    /// 应用单条 `ChatStreamEvent`，返回 O(delta) 增量补丁与节流后的统计快照。
    pub fn apply(&mut self, event: ChatStreamEvent) -> Result<AppliedDelta, String> {
        let now = now_ms();
        let mut out = AppliedDelta::default();

        match event {
            ChatStreamEvent::ThinkingDelta(delta) => {
                self.note_first_token(now);
                self.approx_output_chars += delta.chars().count();
                self.thinking.push_str(&delta);
                let patch = self.append_thinking(&delta, now);
                out.patches.push(patch);
                out.stats_update = self.maybe_stats(now, false);
            }
            ChatStreamEvent::TextDelta(delta) => {
                self.note_first_token(now);
                self.approx_output_chars += delta.chars().count();
                self.texts.push(delta.clone());
                if let Some(close_patch) = self.close_open_thinking(now) {
                    out.patches.push(close_patch);
                }
                out.patches.push(self.append_text(&delta));
                out.stats_update = self.maybe_stats(now, false);
            }
            ChatStreamEvent::ToolCallStart(name) => {
                self.note_first_token(now);
                if let Some(close_patch) = self.close_open_thinking(now) {
                    out.patches.push(close_patch);
                }
                let part = ChatMessagePart::Tool {
                    name,
                    content: String::new(),
                    arguments: String::new(),
                    running: true,
                    tool_call_id: None,
                    thought_signature: None,
                };
                self.parts.push(part.clone());
                out.patches.push(PartPatch::AppendPart { part });
            }
            ChatStreamEvent::ToolCalls(calls) => {
                self.tool_calls.extend(calls.iter().cloned());
                for call in &calls {
                    let args_str = serde_json::to_string(&serde_json::Value::Object(
                        call.arguments.clone(),
                    ))
                    .unwrap_or_else(|_| "{}".to_string());
                    if let Some((idx, slot)) =
                        self.parts.iter_mut().enumerate().find(|(_, p)| {
                            matches!(
                                p,
                                ChatMessagePart::Tool {
                                    running: true,
                                    tool_call_id: None,
                                    ..
                                }
                            )
                        })
                    {
                        *slot = ChatMessagePart::Tool {
                            name: call.name.clone(),
                            content: String::new(),
                            arguments: args_str,
                            running: true,
                            tool_call_id: Some(call.id.clone()),
                            thought_signature: call.thought_signature.clone(),
                        };
                        out.patches.push(PartPatch::ReplacePart {
                            index: idx,
                            part: slot.clone(),
                        });
                    } else {
                        let part = ChatMessagePart::Tool {
                            name: call.name.clone(),
                            content: String::new(),
                            arguments: args_str,
                            running: true,
                            tool_call_id: Some(call.id.clone()),
                            thought_signature: call.thought_signature.clone(),
                        };
                        self.parts.push(part.clone());
                        out.patches.push(PartPatch::AppendPart { part });
                    }
                }
            }
            ChatStreamEvent::NativeBlockReceived(nb) => {
                if let Some(sig) = nb.payload.get("signature").and_then(|v| v.as_str()) {
                    if let Some(ChatMessagePart::Thinking { signature, .. }) =
                        self.parts.iter_mut().rev().find(|p| {
                            matches!(p, ChatMessagePart::Thinking { signature: None, .. })
                        })
                    {
                        *signature = Some(sig.to_string());
                    }
                }
                self.native_blocks.push(nb);
            }
            ChatStreamEvent::ContentOrder(order) => {
                self.step_block_order = order.clone();
                self.block_order = order;
            }
            ChatStreamEvent::SearchUpdate(mut incoming) => {
                self.note_first_token(now);
                canonicalize_search_report(&mut incoming);
                if let Some((idx, ChatMessagePart::WebSearch { report })) = self
                    .parts
                    .iter_mut()
                    .enumerate()
                    .rev()
                    .find(|(_, p)| matches!(p, ChatMessagePart::WebSearch { .. }))
                {
                    merge_search_reports(report, &incoming);
                    canonicalize_search_report(report);
                    out.patches.push(PartPatch::ReplacePart {
                        index: idx,
                        part: ChatMessagePart::WebSearch {
                            report: report.clone(),
                        },
                    });
                } else {
                    let part = ChatMessagePart::WebSearch { report: incoming };
                    self.parts.push(part.clone());
                    out.patches.push(PartPatch::AppendPart { part });
                }
            }
            ChatStreamEvent::Done { usage, paused } => {
                if let Some(close_patch) = self.close_open_thinking(now) {
                    out.patches.push(close_patch);
                }
                self.flush_step_native_states();
                self.paused = paused;
                if let Some(u) = usage {
                    self.last_step_usage = Some(u);
                    self.total_usage = Some(match self.total_usage {
                        Some(prev) => TokenUsage {
                            prompt_tokens: prev.prompt_tokens + u.prompt_tokens,
                            cached_tokens: prev.cached_tokens + u.cached_tokens,
                            completion_tokens: prev.completion_tokens + u.completion_tokens,
                            reported: u.reported,
                        },
                        None => u,
                    });
                }
                out.stats_update = self.maybe_stats(now, true);
            }
            ChatStreamEvent::Failed { message, .. } => {
                if let Some(close_patch) = self.close_open_thinking(now) {
                    out.patches.push(close_patch);
                }
                return Err(message);
            }
        }

        Ok(out)
    }

    /// 把工具执行结果回写到对应 `ChatMessagePart::Tool`，产出 `ReplacePart` 补丁。
    /// 优先匹配仍在运行中的精确 `tool_call_id` 槽位，避免 Gemini 等缺唯一 ID 协议在多步同名调用时误覆写前序已完成卡片。
    pub fn apply_tool_result(
        &mut self,
        call_id: &str,
        tool_name: &str,
        output: &str,
    ) -> Option<PartPatch> {
        let pos = self
            .parts
            .iter()
            .position(|p| {
                matches!(
                    p,
                    ChatMessagePart::Tool {
                        running: true,
                        tool_call_id: Some(id),
                        ..
                    } if id == call_id
                )
            })
            .or_else(|| {
                self.parts.iter().position(|p| {
                    matches!(
                        p,
                        ChatMessagePart::Tool {
                            name,
                            running: true,
                            tool_call_id: None,
                            ..
                        } if name == tool_name
                    )
                })
            })
            .or_else(|| {
                self.parts.iter().rposition(|p| {
                    matches!(
                        p,
                        ChatMessagePart::Tool {
                            tool_call_id: Some(id),
                            ..
                        } if id == call_id
                    )
                })
            })?;
        if let ChatMessagePart::Tool {
            content, running, ..
        } = &mut self.parts[pos]
        {
            *content = output.to_string();
            *running = false;
        }
        Some(PartPatch::ReplacePart {
            index: pos,
            part: self.parts[pos].clone(),
        })
    }

    /// 尾部追加任意展示分片（如 `present` 产出的 `ChatMessagePart::Deliverable` 交付卡）。
    pub fn append_part(&mut self, part: ChatMessagePart) -> PartPatch {
        self.parts.push(part.clone());
        PartPatch::AppendPart { part }
    }

    fn append_thinking(&mut self, delta: &str, now: i64) -> PartPatch {
        if let Some((idx, ChatMessagePart::Thinking {
            content,
            finished_at: None,
            ..
        })) = self.parts.iter_mut().enumerate().last()
        {
            content.push_str(delta);
            return PartPatch::AppendThinking {
                index: idx,
                delta: delta.to_string(),
                finished_at: None,
            };
        }
        let part = ChatMessagePart::Thinking {
            content: delta.to_string(),
            created_at: now,
            finished_at: None,
            signature: None,
        };
        self.parts.push(part.clone());
        PartPatch::AppendPart { part }
    }

    fn append_text(&mut self, delta: &str) -> PartPatch {
        if let Some((idx, ChatMessagePart::Text { content })) =
            self.parts.iter_mut().enumerate().last()
        {
            content.push_str(delta);
            return PartPatch::AppendText {
                index: idx,
                delta: delta.to_string(),
            };
        }
        let part = ChatMessagePart::Text {
            content: delta.to_string(),
        };
        self.parts.push(part.clone());
        PartPatch::AppendPart { part }
    }

    fn close_open_thinking(&mut self, now: i64) -> Option<PartPatch> {
        if let Some((idx, ChatMessagePart::Thinking { finished_at, .. })) =
            self.parts.iter_mut().enumerate().last()
        {
            if finished_at.is_none() {
                *finished_at = Some(now);
                return Some(PartPatch::AppendThinking {
                    index: idx,
                    delta: String::new(),
                    finished_at: Some(now),
                });
            }
        }
        None
    }

    fn maybe_stats(
        &mut self,
        now: i64,
        force: bool,
    ) -> Option<(WireTokenUsage, GenerationStats)> {
        if force
            || self.last_stats_emit_ms == 0
            || now - self.last_stats_emit_ms >= LIVE_STATS_THROTTLE_MS
        {
            self.last_stats_emit_ms = now;
            Some(self.current_stats(now))
        } else {
            None
        }
    }
}

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn build_step_assistant_message_handles_non_char_boundary_thinking_offset_safely() {
        let mut applier = RoundStreamApplier::new(Vec::new());
        applier.thinking = "深度思考推理内容".to_string();
        // 字节索引 1 位于三字节中文字符“深”内部，绝不能触发 char-boundary panic
        applier.step_thinking_start = 1;
        applier.step_texts_start = 99;
        applier.step_native_blocks_start = 99;

        let msg = applier.build_step_assistant_message(Vec::new(), true);
        assert!(msg.reasoning.is_empty());
        assert!(msg.texts.is_empty());
        assert!(msg.native_blocks.is_empty());

        // 正例：合法字符边界偏移正常切出本步推理文本
        applier.step_thinking_start = "深度".len();
        let ok_msg = applier.build_step_assistant_message(Vec::new(), true);
        assert_eq!(ok_msg.reasoning, "思考推理内容");
    }

    #[test]
    fn tool_calls_propagate_thought_signature_and_tool_result_preserves_it() {
        let mut applier = RoundStreamApplier::new(Vec::new());
        applier
            .apply(ChatStreamEvent::ToolCallStart("read_file".into()))
            .unwrap();
        let calls = vec![
            ToolCall {
                id: "tc_1".into(),
                name: "read_file".into(),
                arguments: serde_json::Map::new(),
                thought_signature: Some("sig-slot-1".into()),
            },
            ToolCall {
                id: "tc_2".into(),
                name: "search".into(),
                arguments: serde_json::Map::new(),
                thought_signature: Some("sig-append-2".into()),
            },
        ];
        applier.apply(ChatStreamEvent::ToolCalls(calls)).unwrap();
        let patch = applier.apply_tool_result("tc_1", "read_file", "file-body");
        assert!(patch.is_some());

        let sigs: Vec<Option<String>> = applier
            .parts()
            .iter()
            .map(|p| match p {
                ChatMessagePart::Tool {
                    thought_signature, ..
                } => thought_signature.clone(),
                other => panic!("unexpected part: {other:?}"),
            })
            .collect();
        assert_eq!(
            sigs,
            vec![Some("sig-slot-1".into()), Some("sig-append-2".into())]
        );
    }

    #[test]
    fn native_state_flush_does_not_shift_part_patch_indices_across_multistep_turn() {
        let mut applier = RoundStreamApplier::new(Vec::new());
        applier.set_origin(ProviderType::Claude, "p-claude", "claude-sonnet");
        let mut client_parts: Vec<ChatMessagePart> = Vec::new();

        // Step 1: thinking + tool call + NativeBlock + Done (triggers flush_step_native_states)
        applier.begin_step();
        let d1 = applier
            .apply(ChatStreamEvent::ThinkingDelta("plan".into()))
            .unwrap();
        mio_model::PartPatchCodec::apply(&mut client_parts, &d1.patches);
        let d2 = applier
            .apply(ChatStreamEvent::ToolCallStart("read_file".into()))
            .unwrap();
        mio_model::PartPatchCodec::apply(&mut client_parts, &d2.patches);
        let d3 = applier
            .apply(ChatStreamEvent::ToolCalls(vec![ToolCall {
                id: "tc_1".into(),
                name: "read_file".into(),
                arguments: serde_json::Map::new(),
                thought_signature: None,
            }]))
            .unwrap();
        mio_model::PartPatchCodec::apply(&mut client_parts, &d3.patches);
        let mut payload = serde_json::Map::new();
        payload.insert("type".into(), serde_json::Value::String("thinking".into()));
        payload.insert("signature".into(), serde_json::Value::String("sig-abc".into()));
        let d4 = applier
            .apply(ChatStreamEvent::NativeBlockReceived(NativeBlock {
                protocol: ProviderType::Claude,
                payload,
            }))
            .unwrap();
        mio_model::PartPatchCodec::apply(&mut client_parts, &d4.patches);
        let d5 = applier.apply(ChatStreamEvent::done()).unwrap();
        mio_model::PartPatchCodec::apply(&mut client_parts, &d5.patches);

        let tool_patch = applier
            .apply_tool_result("tc_1", "read_file", "ok")
            .unwrap();
        mio_model::PartPatchCodec::apply(&mut client_parts, &[tool_patch]);

        // Step 2: text streaming MUST stay 1:1 index-aligned with client_parts (no split text bubbles!)
        applier.begin_step();
        let d6 = applier
            .apply(ChatStreamEvent::TextDelta("Hello".into()))
            .unwrap();
        mio_model::PartPatchCodec::apply(&mut client_parts, &d6.patches);
        let d7 = applier
            .apply(ChatStreamEvent::TextDelta(" world".into()))
            .unwrap();
        mio_model::PartPatchCodec::apply(&mut client_parts, &d7.patches);

        assert_eq!(client_parts.len(), 3);
        assert_eq!(applier.parts().len(), 3);
        assert!(matches!(
            &client_parts[2],
            ChatMessagePart::Text { content } if content == "Hello world"
        ));

        // Persisted snapshot and into_parts MUST still include the NativeState block at the tail
        let snap = applier.snapshot_parts_for_persist();
        assert_eq!(snap.len(), 4);
        assert!(matches!(&snap[3], ChatMessagePart::NativeState { .. }));
        let final_parts = applier.into_parts();
        assert_eq!(final_parts.len(), 4);
        assert!(matches!(&final_parts[3], ChatMessagePart::NativeState { .. }));
    }

    #[test]
    fn apply_tool_result_matches_running_slot_when_tool_call_id_reused_across_steps() {
        let mut applier = RoundStreamApplier::new(Vec::new());
        // Step 1: Gemini 2.5 style call where call_id == tool_name
        applier.begin_step();
        applier
            .apply(ChatStreamEvent::ToolCalls(vec![ToolCall {
                id: "read_file".into(),
                name: "read_file".into(),
                arguments: serde_json::Map::new(),
                thought_signature: None,
            }]))
            .unwrap();
        let p1 = applier
            .apply_tool_result("read_file", "read_file", "first-file")
            .unwrap();
        assert!(matches!(p1, PartPatch::ReplacePart { index: 0, .. }));

        // Step 2: Same call_id == tool_name again
        applier.begin_step();
        applier
            .apply(ChatStreamEvent::ToolCalls(vec![ToolCall {
                id: "read_file".into(),
                name: "read_file".into(),
                arguments: serde_json::Map::new(),
                thought_signature: None,
            }]))
            .unwrap();
        let p2 = applier
            .apply_tool_result("read_file", "read_file", "second-file")
            .unwrap();
        assert!(matches!(p2, PartPatch::ReplacePart { index: 1, .. }));

        match &applier.parts()[0] {
            ChatMessagePart::Tool { content, running, .. } => {
                assert_eq!(content, "first-file");
                assert!(!running);
            }
            other => panic!("unexpected part 0: {other:?}"),
        }
        match &applier.parts()[1] {
            ChatMessagePart::Tool { content, running, .. } => {
                assert_eq!(content, "second-file");
                assert!(!running);
            }
            other => panic!("unexpected part 1: {other:?}"),
        }
    }
}
