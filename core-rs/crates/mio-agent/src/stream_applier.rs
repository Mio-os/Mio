use mio_llm::{BlockKind, ChatStreamEvent, NativeBlock, PromptMessage, TokenUsage, ToolCall};
use mio_model::{ChatMessagePart, GenerationStats, PartPatch, WireTokenUsage};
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
        }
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
        self.step_block_order.clear();
        self.started_at_ms = now_ms();
        std::mem::take(&mut self.parts)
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
    pub fn apply_tool_result(
        &mut self,
        call_id: &str,
        tool_name: &str,
        output: &str,
    ) -> Option<PartPatch> {
        let pos = self
            .parts
            .iter()
            .position(|p| match p {
                ChatMessagePart::Tool {
                    tool_call_id: Some(id),
                    ..
                } => id == call_id,
                ChatMessagePart::Tool {
                    name,
                    running: true,
                    ..
                } => name == tool_name,
                _ => false,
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

fn canonicalize_search_report(val: &mut serde_json::Value) {
    let Some(obj) = val.as_object_mut() else {
        return;
    };
    if !obj.contains_key("channel") {
        let provider = obj
            .get("provider")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_ascii_lowercase();
        let channel = match provider.as_str() {
            "claude" | "anthropic" => "CLAUDE",
            "gemini" | "google" => "GEMINI",
            _ => "OPENAI",
        };
        obj.insert(
            "channel".to_string(),
            serde_json::Value::String(channel.to_string()),
        );
    }
    if !obj.contains_key("used") {
        obj.insert("used".to_string(), serde_json::Value::Bool(true));
    }
    let status = obj
        .get("status")
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .to_ascii_lowercase();
    if !status.is_empty() || !obj.contains_key("running") {
        let running = status == "searching" || status == "running";
        obj.insert("running".to_string(), serde_json::Value::Bool(running));
    }
    // 同步 sources → canonical citations，确保 Kotlin `NativeSearchReport` 与桌面端均可零损耗解析。
    if let Some(sources) = obj.get("sources").and_then(|v| v.as_array()).cloned() {
        let citations: Vec<serde_json::Value> = sources
            .iter()
            .filter_map(|item| {
                let url = item.get("url").and_then(|v| v.as_str()).unwrap_or("").trim();
                let title = item
                    .get("title")
                    .and_then(|v| v.as_str())
                    .unwrap_or(url)
                    .trim();
                if url.is_empty() && title.is_empty() {
                    return None;
                }
                let mut m = serde_json::Map::new();
                m.insert("url".to_string(), serde_json::Value::String(url.to_string()));
                m.insert(
                    "title".to_string(),
                    serde_json::Value::String(if title.is_empty() { url } else { title }.to_string()),
                );
                if let Some(q) = item.get("quote").and_then(|v| v.as_str()) {
                    m.insert("quote".to_string(), serde_json::Value::String(q.to_string()));
                }
                Some(serde_json::Value::Object(m))
            })
            .collect();
        obj.insert("citations".to_string(), serde_json::Value::Array(citations));
    } else if !obj.contains_key("citations") {
        obj.insert("citations".to_string(), serde_json::Value::Array(Vec::new()));
    }
}

fn merge_search_reports(dst: &mut serde_json::Value, src: &serde_json::Value) {
    let (Some(d), Some(s)) = (dst.as_object_mut(), src.as_object()) else {
        return;
    };
    if let Some(st) = s.get("status").and_then(|v| v.as_str()) {
        d.insert("status".to_string(), serde_json::Value::String(st.to_string()));
    }
    if let Some(in_q) = s.get("queries").and_then(|v| v.as_array()) {
        let entry = d
            .entry("queries".to_string())
            .or_insert_with(|| serde_json::Value::Array(Vec::new()));
        if let Some(arr) = entry.as_array_mut() {
            for q in in_q {
                if !arr.contains(q) {
                    arr.push(q.clone());
                }
            }
        }
    }
    if let Some(in_src) = s.get("sources").and_then(|v| v.as_array()) {
        let entry = d
            .entry("sources".to_string())
            .or_insert_with(|| serde_json::Value::Array(Vec::new()));
        if let Some(arr) = entry.as_array_mut() {
            for item in in_src {
                let url = item.get("url").and_then(|v| v.as_str()).unwrap_or("");
                let dup = !url.is_empty()
                    && arr
                        .iter()
                        .any(|e| e.get("url").and_then(|v| v.as_str()) == Some(url));
                if !dup {
                    arr.push(item.clone());
                }
            }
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
}
