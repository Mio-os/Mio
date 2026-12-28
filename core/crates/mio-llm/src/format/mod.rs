pub mod claude;
pub mod claude_request;
pub mod gemini;
pub mod gemini_interactions;
pub mod gemini_interactions_ops;
pub mod openai;
pub mod registry;
pub mod responses;
pub mod responses_ext;
pub mod transport;

pub use registry::ProtocolRegistry;
pub use transport::TransportRequest;

use crate::sse::{completed_tool_calls, NativeBlockAcc, SseLineAssembler, ToolCallAcc};
use crate::types::{
    BlockKind, ChatStreamEvent, ChatStreamRequest, NativeBlock, TokenUsage,
};
use crate::util::HostImageEncoderFn;
use mio_model::ProviderType;
use serde_json::{Map, Value};
use std::collections::BTreeMap;
use std::sync::{Arc, OnceLock};

/// 协议层生成的纯 HTTP 请求描述，与传输客户端解耦，方便离线单测校验。
#[derive(Debug, Clone)]
pub struct HttpRequestSpec {
    pub url: String,
    pub headers: Vec<(String, String)>,
    pub body: Value,
}

/// 五家大模型协议的统一流式适配接口。
pub trait ChatStreamFormat: Send + Sync {
    fn build_request(&self, request: &ChatStreamRequest) -> HttpRequestSpec;

    /// 支持实例级宿主机图片编解码器透传的请求构造入口（默认委托 `build_request` 以兼容外部与测试实现）。
    fn build_request_with_encoder(
        &self,
        request: &ChatStreamRequest,
        _host_image_encoder: Option<&HostImageEncoderFn>,
    ) -> HttpRequestSpec {
        self.build_request(request)
    }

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

    /// 带 SSE `event:` 与 `id:` 元数据的帧解析入口；默认委托 `parse_delta` 以保持既有协议驱动向后兼容。
    fn parse_sse_frame(
        &self,
        _event: Option<&str>,
        _id: Option<&str>,
        frame: &Map<String, Value>,
    ) -> Vec<ChatStreamEvent> {
        self.parse_delta(frame)
    }

    fn parse_usage(&self, frame: &Map<String, Value>) -> Option<TokenUsage>;
}

static BUILTIN_REGISTRY: OnceLock<ProtocolRegistry> = OnceLock::new();

/// 按 `ProviderType` 从内置 `ProtocolRegistry` 分派对应的协议格式化实现。
pub fn format_for(provider_type: ProviderType) -> Arc<dyn ChatStreamFormat> {
    BUILTIN_REGISTRY
        .get_or_init(ProtocolRegistry::with_builtins)
        .find(provider_type.as_db_str())
        .expect("all built-in ProviderType variants must be registered in ProtocolRegistry")
}

/// 统一的 SSE 流式帧驱动状态机：每帧仅做一次 JSON 解析，按严格顺序产出增量、工具调用与终态。
pub struct StreamDriver {
    format: Arc<dyn ChatStreamFormat>,
    assembler: SseLineAssembler,
    pub last_event_id: Option<String>,
    terminal: Option<ChatStreamEvent>,
    usage: Option<TokenUsage>,
    tool_calls_acc: BTreeMap<i32, ToolCallAcc>,
    native_blocks_acc: BTreeMap<i32, NativeBlockAcc>,
    block_order: BTreeMap<i32, BlockKind>,
}

impl StreamDriver {
    pub fn new(format: Arc<dyn ChatStreamFormat>) -> Self {
        Self {
            format,
            assembler: SseLineAssembler::new(),
            last_event_id: None,
            terminal: None,
            usage: None,
            tool_calls_acc: BTreeMap::new(),
            native_blocks_acc: BTreeMap::new(),
            block_order: BTreeMap::new(),
        }
    }

    /// 处理一条原始 SSE 文本行（经 `SseLineAssembler` 组装多行 `data:` 与跨空行 `id:`，适合单元测试与纯文本流回放）。
    /// 返回 `(本帧应发出的增量事件, 是否应提前结束读流)`。
    pub fn feed_sse_line(&mut self, line: &str) -> (Vec<ChatStreamEvent>, bool) {
        let maybe_event = self.assembler.push_line(line);
        self.last_event_id = self.assembler.last_event_id().map(ToOwned::to_owned);
        match maybe_event {
            Some(ev) => self.feed_sse_event(ev.event.as_deref(), ev.id.as_deref(), &ev.data),
            None => (Vec::new(), false),
        }
    }

    /// 处理已解包的 SSE `data` 负载（向后兼容入口，委托 `feed_sse_event(None, None, payload)`）。
    pub fn feed_data(&mut self, payload: &str) -> (Vec<ChatStreamEvent>, bool) {
        self.feed_sse_event(None, None, payload)
    }

    /// 处理携带可选 `event:` / `id:` 元数据的完整 SSE 事件帧（配合 `eventsource-stream` 与 `SseLineAssembler` 使用）。
    /// 自动将默认事件名 `"message"` 归一化为 `None`，并按 WHATWG 规范将持久化 `last_event_id` 透传给 `parse_sse_frame`。
    pub fn feed_sse_event(
        &mut self,
        event: Option<&str>,
        id: Option<&str>,
        data: &str,
    ) -> (Vec<ChatStreamEvent>, bool) {
        let effective_event = event
            .map(str::trim)
            .filter(|s| !s.is_empty() && *s != "message");
        if let Some(ev_id) = id.map(str::trim).filter(|s| !s.is_empty()) {
            self.last_event_id = Some(ev_id.to_string());
        }
        let trimmed = data.trim();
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

        let effective_id = self.last_event_id.as_deref();
        let mut out = Vec::new();
        for ev in self
            .format
            .parse_sse_frame(effective_event, effective_id, &frame)
        {
            match ev {
                ChatStreamEvent::Failed { .. } => {
                    self.terminal = Some(ev);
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

        // 工具开始行与参数增量必须晚于本帧正文/思考增量，且按字节偏移 O(delta) 透出、流期绝不做 JSON.parse。
        for (&idx, acc) in self.tool_calls_acc.iter_mut() {
            if let Some(name) = acc.name.as_ref().filter(|n| !n.is_empty()) {
                if !acc.start_emitted {
                    acc.start_emitted = true;
                    out.push(ChatStreamEvent::ToolCallStart {
                        index: idx,
                        id: acc.id.clone(),
                        name: name.clone(),
                    });
                }
                if acc.arguments.len() > acc.emitted_args_len {
                    let delta = acc.arguments[acc.emitted_args_len..].to_string();
                    acc.emitted_args_len = acc.arguments.len();
                    out.push(ChatStreamEvent::ToolCallArgsDelta {
                        index: idx,
                        id: acc.id.clone(),
                        delta,
                    });
                }
            }
        }

        let should_stop = matches!(self.terminal, Some(ChatStreamEvent::Failed { .. }))
            || (matches!(self.terminal, Some(ChatStreamEvent::Done { .. }))
                && !self.format.reads_past_completion());

        (out, should_stop)
    }

    /// 读流结束时收口：先冲刷 `SseLineAssembler` 尾部无空行的残余帧，仅在成功终态后整批校验工具参数并发出尾事件；EOF/失败绝不伪造 Done。
    pub fn finish(mut self) -> Vec<ChatStreamEvent> {
        let mut out = Vec::new();
        if let Some(ev) = self.assembler.finish() {
            self.last_event_id = self.assembler.last_event_id().map(ToOwned::to_owned);
            let (flushed, _) =
                self.feed_sse_event(ev.event.as_deref(), ev.id.as_deref(), &ev.data);
            out.extend(flushed);
        }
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

/// 离线回放完整 SSE 文本（用于单测验证五协议解析逻辑）。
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

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    use std::sync::Mutex;

    type SeenSseMeta = Arc<Mutex<Vec<(Option<String>, Option<String>)>>>;

    struct RecordingFormat {
        seen: SeenSseMeta,
    }

    impl ChatStreamFormat for RecordingFormat {
        fn build_request(&self, _request: &ChatStreamRequest) -> HttpRequestSpec {
            HttpRequestSpec {
                url: "https://rec.local".into(),
                headers: Vec::new(),
                body: json!({}),
            }
        }

        fn parse_delta(&self, _frame: &Map<String, Value>) -> Vec<ChatStreamEvent> {
            Vec::new()
        }

        fn parse_sse_frame(
            &self,
            event: Option<&str>,
            id: Option<&str>,
            frame: &Map<String, Value>,
        ) -> Vec<ChatStreamEvent> {
            self.seen
                .lock()
                .unwrap()
                .push((event.map(ToOwned::to_owned), id.map(ToOwned::to_owned)));
            let mut out = Vec::new();
            if let Some(t) = frame.get("text").and_then(Value::as_str) {
                out.push(ChatStreamEvent::TextDelta(t.to_string()));
            }
            if frame.get("done").and_then(Value::as_bool) == Some(true) {
                out.push(ChatStreamEvent::done());
            }
            out
        }

        fn parse_usage(&self, _frame: &Map<String, Value>) -> Option<TokenUsage> {
            None
        }
    }

    #[test]
    fn stream_driver_normalizes_message_event_and_persists_last_event_id_across_frames() {
        let seen = Arc::new(Mutex::new(Vec::new()));
        let mut driver = StreamDriver::new(Arc::new(RecordingFormat { seen: seen.clone() }));

        // 帧 1 携带默认事件名 "message" 与 id: id-100 -> event 必须归一化为 None
        let (evs1, stop1) = driver.feed_sse_event(Some("message"), Some("id-100"), r#"{"text":"a"}"#);
        assert_eq!(evs1, vec![ChatStreamEvent::TextDelta("a".into())]);
        assert!(!stop1);

        // 帧 2 省略 id -> 仍必须收到持久化后的 Some("id-100")
        let (evs2, stop2) = driver.feed_sse_event(Some("custom.ev"), None, r#"{"text":"b","done":true}"#);
        assert_eq!(evs2, vec![ChatStreamEvent::TextDelta("b".into())]);
        assert!(stop2);
        assert_eq!(driver.last_event_id.as_deref(), Some("id-100"));

        let recorded = seen.lock().unwrap().clone();
        assert_eq!(
            recorded,
            vec![
                (None, Some("id-100".to_string())),
                (Some("custom.ev".to_string()), Some("id-100".to_string())),
            ]
        );
    }

    #[test]
    fn stream_driver_updates_last_event_id_on_metadata_only_frame_and_reassembles_multiline_json() {
        let seen = Arc::new(Mutex::new(Vec::new()));
        let mut driver = StreamDriver::new(Arc::new(RecordingFormat { seen: seen.clone() }));

        // 仅含 id 的元数据空帧更新 last_event_id，且不产生业务事件
        for line in ["id: evt_x", ""] {
            let (evs, stop) = driver.feed_sse_line(line);
            assert!(evs.is_empty() && !stop);
        }
        assert_eq!(driver.last_event_id.as_deref(), Some("evt_x"));

        // 尾部无空行的多行 JSON 在 finish() 时经 EOF 冲刷并继承 evt_x
        for line in ["event: message", r#"data: {"text":"multi","#, r#"data: "done":true}"#] {
            let (evs, stop) = driver.feed_sse_line(line);
            assert!(evs.is_empty() && !stop);
        }
        let tail = driver.finish();
        assert!(tail
            .iter()
            .any(|e| matches!(e, ChatStreamEvent::TextDelta(t) if t == "multi")));
        assert!(matches!(tail.last(), Some(ChatStreamEvent::Done { .. })));
        assert_eq!(
            *seen.lock().unwrap(),
            vec![(None, Some("evt_x".to_string()))]
        );

        // replay_sse_lines 端到端重组跨行 JSON 帧（含末尾无空行 EOF）
        let multi_sse = concat!(
            "event: step.delta\n",
            "id: gi_ml_1\n",
            "data: {\"delta\":{\n",
            "data: \"type\":\"text\",\"text\":\"跨行成功\"}}\n\n",
            "event: interaction.completed\n",
            "data: {\"interaction\":{\"status\":\"completed\"}}"
        );
        let events = replay_sse_lines(ProviderType::GeminiInteractions, multi_sse);
        assert!(events
            .iter()
            .any(|e| matches!(e, ChatStreamEvent::TextDelta(t) if t == "跨行成功")));
        assert!(matches!(events.last(), Some(ChatStreamEvent::Done { .. })));
    }
}
