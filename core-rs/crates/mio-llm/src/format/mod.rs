pub mod claude;
pub mod gemini;
pub mod openai;
pub mod responses;

use crate::types::{
    BlockKind, ChatStreamEvent, ChatStreamRequest, NativeBlock, TokenUsage,
};
use crate::util::{
    completed_tool_calls, decode_sse_line, NativeBlockAcc, SseFrame, ToolCallAcc,
};
use mio_model::ProviderType;
use serde_json::{Map, Value};
use std::collections::BTreeMap;

/// 协议层生成的纯 HTTP 请求描述，与传输客户端解耦，方便离线单测校验。
#[derive(Debug, Clone)]
pub struct HttpRequestSpec {
    pub url: String,
    pub headers: Vec<(String, String)>,
    pub body: Value,
}

/// 四家大模型协议的统一流式适配接口。
pub trait ChatStreamFormat: Send + Sync {
    fn build_request(&self, request: &ChatStreamRequest) -> HttpRequestSpec;

    /// OpenAI / Gemini 在收到成功 finish_reason 后可能还有独立的 usage 帧。
    fn reads_past_completion(&self) -> bool {
        false
    }

    fn accumulate_tool_calls(
        &self,
        _frame: &Map<String, Value>,
        _acc: &mut BTreeMap<i32, ToolCallAcc>,
    ) {
    }

    fn accumulate_native_blocks(
        &self,
        _frame: &Map<String, Value>,
        _acc: &mut BTreeMap<i32, NativeBlockAcc>,
    ) {
    }

    fn build_native_block(&self, _acc: &NativeBlockAcc) -> Option<NativeBlock> {
        None
    }

    fn accumulate_block_order(
        &self,
        _frame: &Map<String, Value>,
        _order: &mut BTreeMap<i32, BlockKind>,
    ) {
    }

    fn parse_delta(&self, frame: &Map<String, Value>) -> Vec<ChatStreamEvent>;

    fn parse_usage(&self, frame: &Map<String, Value>) -> Option<TokenUsage>;
}

/// 按 `ProviderType` 分派对应的协议格式化实现。
pub fn format_for(provider_type: ProviderType) -> &'static dyn ChatStreamFormat {
    match provider_type {
        ProviderType::OpenAI => &openai::OpenAiFormat,
        ProviderType::OpenAIResponses => &responses::OpenAiResponsesFormat,
        ProviderType::Claude => &claude::ClaudeFormat,
        ProviderType::Google => &gemini::GeminiFormat,
    }
}

/// 统一的 SSE 流式帧驱动状态机：每帧仅做一次 JSON 解析，按严格顺序产出增量、工具调用与终态。
pub struct StreamDriver {
    format: &'static dyn ChatStreamFormat,
    terminal: Option<ChatStreamEvent>,
    usage: Option<TokenUsage>,
    tool_calls_acc: BTreeMap<i32, ToolCallAcc>,
    native_blocks_acc: BTreeMap<i32, NativeBlockAcc>,
    block_order: BTreeMap<i32, BlockKind>,
}

impl StreamDriver {
    pub fn new(format: &'static dyn ChatStreamFormat) -> Self {
        Self {
            format,
            terminal: None,
            usage: None,
            tool_calls_acc: BTreeMap::new(),
            native_blocks_acc: BTreeMap::new(),
            block_order: BTreeMap::new(),
        }
    }

    /// 处理一条原始 SSE 文本行（适合单元测试与纯文本流回放）。
    /// 返回 `(本帧应发出的增量事件, 是否应提前结束读流)`。
    pub fn feed_sse_line(&mut self, line: &str) -> (Vec<ChatStreamEvent>, bool) {
        match decode_sse_line(line) {
            SseFrame::Ignore => (Vec::new(), false),
            SseFrame::Done => {
                if self.terminal.is_none() {
                    self.terminal = Some(ChatStreamEvent::done());
                }
                (Vec::new(), true)
            }
            SseFrame::Data(payload) => self.feed_data(&payload),
        }
    }

    /// 处理已解包的 SSE `data` 负载（配合 `eventsource-stream` 使用）。
    pub fn feed_data(&mut self, payload: &str) -> (Vec<ChatStreamEvent>, bool) {
        let trimmed = payload.trim();
        if trimmed.is_empty() {
            return (Vec::new(), false);
        }
        if trimmed == "[DONE]" {
            if self.terminal.is_none() {
                self.terminal = Some(ChatStreamEvent::done());
            }
            return (Vec::new(), true);
        }

        let Ok(Value::Object(frame)) = serde_json::from_str::<Value>(trimmed) else {
            return (Vec::new(), false);
        };

        if let Some(next_usage) = self.format.parse_usage(&frame) {
            self.usage = match (self.usage.and_then(|u| u.reported), next_usage.reported) {
                (Some(prev), Some(next)) => Some(prev.merge(next).to_usage()),
                _ => Some(next_usage),
            };
        }

        self.format
            .accumulate_tool_calls(&frame, &mut self.tool_calls_acc);
        self.format
            .accumulate_native_blocks(&frame, &mut self.native_blocks_acc);
        self.format
            .accumulate_block_order(&frame, &mut self.block_order);

        let mut out = Vec::new();
        for event in self.format.parse_delta(&frame) {
            match event {
                ChatStreamEvent::Failed { .. } => {
                    self.terminal = Some(event);
                }
                ChatStreamEvent::Done { usage, paused } => {
                    if !matches!(self.terminal, Some(ChatStreamEvent::Failed { .. })) {
                        let prev_paused = matches!(
                            self.terminal,
                            Some(ChatStreamEvent::Done { paused: true, .. })
                        );
                        self.terminal = Some(ChatStreamEvent::Done {
                            usage,
                            paused: prev_paused || paused,
                        });
                    }
                }
                other => out.push(other),
            }
        }

        // 工具开始行必须晚于本帧正文/思考增量，且每个调用只发一次。
        for acc in self.tool_calls_acc.values_mut() {
            if let Some(name) = acc.name.as_ref().filter(|n| !n.is_empty()) {
                if !acc.start_emitted {
                    acc.start_emitted = true;
                    out.push(ChatStreamEvent::ToolCallStart(name.clone()));
                }
            }
        }

        let should_stop = matches!(self.terminal, Some(ChatStreamEvent::Failed { .. }))
            || (matches!(self.terminal, Some(ChatStreamEvent::Done { .. }))
                && !self.format.reads_past_completion());

        (out, should_stop)
    }

    /// 读流结束时收口：仅在成功终态后整批校验工具参数并发出尾事件；EOF/失败绝不伪造 Done。
    pub fn finish(self) -> Vec<ChatStreamEvent> {
        let mut out = Vec::new();
        match self.terminal {
            Some(err @ ChatStreamEvent::Failed { .. }) => {
                out.push(err);
            }
            Some(ChatStreamEvent::Done { paused, .. }) => {
                match completed_tool_calls(&self.tool_calls_acc) {
                    Ok(calls) => {
                        if !calls.is_empty() {
                            out.push(ChatStreamEvent::ToolCalls(calls));
                        }
                    }
                    Err(msg) => {
                        out.push(ChatStreamEvent::failed(msg));
                        return out;
                    }
                }
                if !self.block_order.is_empty() {
                    out.push(ChatStreamEvent::ContentOrder(
                        self.block_order.into_values().collect(),
                    ));
                }
                for acc in self.native_blocks_acc.values() {
                    if let Some(nb) = self.format.build_native_block(acc) {
                        out.push(ChatStreamEvent::NativeBlockReceived(nb));
                    }
                }
                out.push(ChatStreamEvent::Done {
                    usage: self.usage,
                    paused,
                });
            }
            _ => {
                out.push(ChatStreamEvent::failed("连接提前断开，未收到生成结束标记"));
            }
        }
        out
    }
}

/// 离线回放完整 SSE 文本（用于单测验证四协议解析逻辑）。
pub fn replay_sse_lines(
    provider_type: ProviderType,
    sse_text: &str,
) -> Vec<ChatStreamEvent> {
    let mut driver = StreamDriver::new(format_for(provider_type));
    let mut events = Vec::new();
    for line in sse_text.lines() {
        let (chunk_events, stop) = driver.feed_sse_line(line);
        events.extend(chunk_events);
        if stop {
            break;
        }
    }
    events.extend(driver.finish());
    events
}
