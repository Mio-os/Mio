use mio_llm::{BlockKind, ChatStreamEvent, NativeBlock, TokenUsage, ToolCall};
use mio_model::{ChatMessagePart, GenerationStats, PartPatch, WireTokenUsage};
use std::time::{SystemTime, UNIX_EPOCH};

pub const LIVE_STATS_THROTTLE_MS: i64 = 150;

/// 单轮流式事件应用器（对齐 JVM `RoundStreamApplier.kt`）：
/// - `ThinkingDelta` / `TextDelta` 直接以 O(delta) 产出 `PartPatch`，零全量拷贝；
/// - 跟踪首字耗时（TTFT）、总时长、输出速率，并按 150ms 节流推送 `GenerationStats`；
/// - 不拆 `<a2ui-json>`（纯无头内核只忠实保留原始正文，桌面端对接官方 A2UI TS SDK，Android 端在表现层解析）。
#[derive(Debug)]
pub struct RoundStreamApplier {
    parts: Vec<ChatMessagePart>,
    texts: Vec<String>,
    thinking: String,
    tool_calls: Vec<ToolCall>,
    native_blocks: Vec<NativeBlock>,
    block_order: Vec<BlockKind>,
    usage: Option<TokenUsage>,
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
        Self {
            parts: initial_parts,
            texts: Vec::new(),
            thinking: String::new(),
            tool_calls: Vec::new(),
            native_blocks: Vec::new(),
            block_order: Vec::new(),
            usage: None,
            started_at_ms: now_ms(),
            first_token_at_ms: None,
            last_stats_emit_ms: 0,
            approx_output_chars: 0,
        }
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
        self.usage
    }

    pub fn into_parts(mut self) -> Vec<ChatMessagePart> {
        self.close_open_thinking(now_ms());
        self.parts
    }

    pub fn current_stats(&self, now: i64) -> (WireTokenUsage, GenerationStats) {
        let wire_usage = self
            .usage
            .map(|u| WireTokenUsage {
                prompt_tokens: u.prompt_tokens,
                cached_tokens: u.cached_tokens,
                completion_tokens: u.completion_tokens,
            })
            .unwrap_or_default();
        let duration_ms = (now - self.started_at_ms).max(0);
        let first_token_ms = self
            .first_token_at_ms
            .map(|ft| (ft - self.started_at_ms).max(0))
            .unwrap_or(0);
        let output_tokens = if wire_usage.completion_tokens > 0 {
            wire_usage.completion_tokens as f64
        } else {
            (self.approx_output_chars as f64 / 3.2).max(0.0)
        };
        let gen_ms = self
            .first_token_at_ms
            .map(|ft| (now - ft).max(1))
            .unwrap_or(duration_ms.max(1));
        let tokens_per_second = if output_tokens > 0.0 {
            (output_tokens * 1000.0 / gen_ms as f64 * 10.0).round() / 10.0
        } else {
            0.0
        };
        (
            wire_usage,
            GenerationStats {
                first_token_ms,
                duration_ms,
                tokens_per_second,
            },
        )
    }

    /// 应用单条 `ChatStreamEvent`，返回 O(delta) 增量补丁与节流后的统计快照。
    pub fn apply(&mut self, event: ChatStreamEvent) -> Result<AppliedDelta, String> {
        let now = now_ms();
        let mut out = AppliedDelta::default();

        match event {
            ChatStreamEvent::ThinkingDelta(delta) => {
                if self.first_token_at_ms.is_none() {
                    self.first_token_at_ms = Some(now);
                }
                self.approx_output_chars += delta.chars().count();
                self.thinking.push_str(&delta);
                let patch = self.append_thinking(&delta, now);
                out.patches.push(patch);
                out.stats_update = self.maybe_stats(now, false);
            }
            ChatStreamEvent::TextDelta(delta) => {
                if self.first_token_at_ms.is_none() {
                    self.first_token_at_ms = Some(now);
                }
                self.approx_output_chars += delta.chars().count();
                self.texts.push(delta.clone());
                if let Some(close_patch) = self.close_open_thinking(now) {
                    out.patches.push(close_patch);
                }
                out.patches.push(self.append_text(&delta));
                out.stats_update = self.maybe_stats(now, false);
            }
            ChatStreamEvent::ToolCallStart(name) => {
                if self.first_token_at_ms.is_none() {
                    self.first_token_at_ms = Some(now);
                }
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
                self.block_order = order;
            }
            ChatStreamEvent::Done { usage, .. } => {
                if let Some(close_patch) = self.close_open_thinking(now) {
                    out.patches.push(close_patch);
                }
                self.usage = usage;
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
