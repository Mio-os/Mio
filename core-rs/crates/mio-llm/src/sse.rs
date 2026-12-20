//! SSE 逐行帧组装器与流式事件/工具调用累积原语。

use crate::types::{ChatStreamEvent, ToolCall};
use serde_json::{Map, Value};
use std::collections::BTreeMap;

/// 组装完成的一条完整 SSE 事件帧（保留 `event:` 与 `id:` 元数据，供断线续传与事件路由使用）。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SseEvent {
    pub event: Option<String>,
    pub id: Option<String>,
    pub data: String,
}

impl SseEvent {
    /// 判断该帧是否为 OpenAI 等协议约定的 `[DONE]` 终止哨兵。
    pub fn is_done(&self) -> bool {
        self.data.trim() == "[DONE]"
    }
}

/// 逐行 SSE 帧组装器：按 WHATWG EventSource 规范缓冲 `event:` / `id:` / 多行 `data:`，
/// 遇到空行或 EOF（`finish()`）时冲刷出完整 `SseEvent`；`last_event_id` 跨空行持久保留，
/// 仅在收到显式空 `id:` 时清空（含 NUL 字节的 `id:` 忽略）；注释行（`:` 开头）与多余空行自动忽略。
#[derive(Debug, Default, Clone)]
pub struct SseLineAssembler {
    event: Option<String>,
    last_event_id: Option<String>,
    data_lines: Vec<String>,
}

impl SseLineAssembler {
    pub fn new() -> Self {
        Self::default()
    }

    /// 返回当前按 WHATWG EventSource 规范持久保存的最近事件 ID。
    pub fn last_event_id(&self) -> Option<&str> {
        self.last_event_id.as_deref()
    }

    /// 喂入一行原始 SSE 文本（自动剥离末尾 `\r`）。
    /// - 遇到空行：若已累积 `data:` 行则冲刷并返回 `Some(SseEvent)`，否则仅重置当前 `event:`（保留 `last_event_id`）并返回 `None`；
    /// - 遇到 `:` 开头注释行：忽略并返回 `None`；
    /// - 遇到 `event:` / `id:` / `data:`：写入缓冲并返回 `None`。
    pub fn push_line(&mut self, raw_line: &str) -> Option<SseEvent> {
        let line = raw_line.trim_end_matches('\r');
        if line.is_empty() {
            return self.flush();
        }
        if line.starts_with(':') {
            return None;
        }
        let (field, value) = match line.split_once(':') {
            Some((f, v)) => (f, v.strip_prefix(' ').unwrap_or(v)),
            None => (line, ""),
        };
        match field {
            "event" => {
                let trimmed = value.trim();
                self.event = (!trimmed.is_empty()).then(|| trimmed.to_string());
            }
            "id" => {
                // 按 WHATWG EventSource 规范：含 NUL 字节的 id 忽略（不覆盖已有值）；
                // 显式空 `id:` 清空 last_event_id；非空值立即更新并跨空行保留。
                if !value.contains('\0') {
                    let trimmed = value.trim();
                    self.last_event_id = (!trimmed.is_empty()).then(|| trimmed.to_string());
                }
            }
            "data" => {
                self.data_lines.push(value.to_string());
            }
            _ => {}
        }
        None
    }

    /// 流结束（EOF）时冲刷尾部尚未遇到空行的事件（若存在）。
    pub fn finish(&mut self) -> Option<SseEvent> {
        self.flush()
    }

    fn flush(&mut self) -> Option<SseEvent> {
        let event = self.event.take();
        if self.data_lines.is_empty() {
            return None;
        }
        let data = self.data_lines.join("\n");
        self.data_lines.clear();
        Some(SseEvent {
            event,
            id: self.last_event_id.clone(),
            data,
        })
    }
}

/// 一次性将完整 SSE 文本组装为事件列表（含尾部无空行的 EOF 帧）。
pub fn assemble_sse_events(text: &str) -> Vec<SseEvent> {
    let mut assembler = SseLineAssembler::new();
    let mut out = Vec::new();
    for line in text.lines() {
        if let Some(ev) = assembler.push_line(line) {
            out.push(ev);
        }
    }
    if let Some(ev) = assembler.finish() {
        out.push(ev);
    }
    out
}

/// 解析单条 SSE 文本行（与 JVM `SseFrameDecoder` 兼容单行模式语义一致）。
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SseFrame {
    Data(String),
    Done,
    Ignore,
}

pub fn decode_sse_line(line: &str) -> SseFrame {
    let line = line.trim_end_matches('\r');
    if line.starts_with("event:") || !line.starts_with("data:") {
        return SseFrame::Ignore;
    }
    let payload = line["data:".len()..].trim();
    if payload.is_empty() {
        return SseFrame::Ignore;
    }
    if payload == "[DONE]" {
        return SseFrame::Done;
    }
    SseFrame::Data(payload.to_string())
}

/// 流式 tool_calls 单槽位累积器。
#[derive(Debug, Default)]
pub struct ToolCallAcc {
    pub id: Option<String>,
    pub name: Option<String>,
    pub arguments: String,
    pub start_emitted: bool,
    pub emitted_args_len: usize,
    pub thought_signature: Option<String>,
}

/// 流式协议专有块单槽位累积器（Claude thinking / server_tool_use / web_search_tool_result / OpenAI Responses 加密推理块）。
#[derive(Debug, Default)]
pub struct NativeBlockAcc {
    pub block_type: Option<String>,
    pub text: String,
    pub signature: Option<String>,
    pub raw_block: Option<Map<String, Value>>,
    pub input_json: String,
}

/// 协议给出终止原因时只放行成功原因；其余一律转 Failed（防止截断回复授权工具执行）。
pub fn stream_end(reason: Option<&str>, successful_reasons: &[&str]) -> Option<ChatStreamEvent> {
    let reason = reason.filter(|s| !s.is_empty())?;
    if successful_reasons.contains(&reason) {
        Some(ChatStreamEvent::done())
    } else {
        Some(incomplete_stream(reason))
    }
}

pub fn incomplete_stream(reason: &str) -> ChatStreamEvent {
    ChatStreamEvent::failed(format!("生成未完成（{reason}）"))
}

/// 仅在成功终态后调用：整批工具参数 JSON 校验通过才允许发出 `ToolCalls`。
pub fn completed_tool_calls(
    accumulated: &BTreeMap<i32, ToolCallAcc>,
) -> Result<Vec<ToolCall>, String> {
    let mut out = Vec::new();
    for (&index, acc) in accumulated {
        let name = acc.name.as_deref().unwrap_or("");
        if name.trim().is_empty() {
            continue;
        }
        let raw = acc.arguments.trim();
        let arguments = if raw.is_empty() {
            Map::new()
        } else {
            let parsed: Value = serde_json::from_str(raw)
                .map_err(|_| format!("工具调用「{name}」参数 JSON 不完整或格式错误"))?;
            match parsed {
                Value::Object(map) => map,
                _ => return Err(format!("工具调用「{name}」参数 JSON 不完整或格式错误")),
            }
        };
        out.push(ToolCall {
            id: acc
                .id
                .clone()
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| format!("call_{index}")),
            name: name.to_string(),
            arguments,
            thought_signature: acc.thought_signature.clone(),
        });
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn assembler_combines_multiline_event_id_and_data_until_blank_or_eof() {
        let raw = concat!(
            ": keep-alive comment\r\n",
            "\r\n",
            "event: step.delta\r\n",
            "id: evt_101\r\n",
            ": inline comment\r\n",
            "data: {\"type\":\"step.delta\",\r\n",
            "data: \"text\":\"hello\"}\r\n",
            "\r\n",
            "event: interaction.completed\n",
            "id: evt_102\n",
            "data: {\"type\":\"interaction.completed\"}"
        );
        let events = assemble_sse_events(raw);
        assert_eq!(events.len(), 2);

        assert_eq!(events[0].event.as_deref(), Some("step.delta"));
        assert_eq!(events[0].id.as_deref(), Some("evt_101"));
        assert_eq!(events[0].data, "{\"type\":\"step.delta\",\n\"text\":\"hello\"}");
        assert!(!events[0].is_done());

        assert_eq!(events[1].event.as_deref(), Some("interaction.completed"));
        assert_eq!(events[1].id.as_deref(), Some("evt_102"));
        assert_eq!(events[1].data, "{\"type\":\"interaction.completed\"}");
        assert!(!events[1].is_done());
    }

    #[test]
    fn assembler_handles_done_sentinel_retains_last_event_id_and_ignores_nul_id() {
        let mut asm = SseLineAssembler::new();
        // 元数据空帧：event 不得泄漏到下一帧，但 last_event_id 按规范跨空行持久更新
        assert!(asm.push_line("event: orphan").is_none());
        assert!(asm.push_line("id: evt_x").is_none());
        assert!(asm.push_line("").is_none());
        assert_eq!(asm.last_event_id(), Some("evt_x"));

        // 反例：包含 NUL 字节的 id 必须按规范忽略，不得破坏已有 last_event_id
        assert!(asm.push_line("id: bad\0id").is_none());
        assert!(asm.push_line("data: {\"ok\":true}").is_none());
        let ev = asm.push_line("").expect("expected frame");
        assert_eq!(ev.event, None);
        assert_eq!(ev.id.as_deref(), Some("evt_x"));
        assert_eq!(ev.data, "{\"ok\":true}");

        // 显式空 id: 才清空 last_event_id
        assert!(asm.push_line("id:").is_none());
        assert!(asm.push_line("data: {\"cleared\":true}").is_none());
        let cleared = asm.push_line("").expect("expected cleared frame");
        assert_eq!(cleared.id, None);
        assert_eq!(asm.last_event_id(), None);

        // 正例：[DONE] 哨兵在 EOF 下可被正确冲刷识别
        assert!(asm.push_line("data: [DONE]").is_none());
        let done = asm.finish().expect("expected EOF [DONE] frame");
        assert!(done.is_done());
        assert_eq!(done.data, "[DONE]");
    }

    #[test]
    fn decode_sse_line_preserves_legacy_single_line_semantics() {
        assert_eq!(decode_sse_line("data: [DONE]\r"), SseFrame::Done);
        assert_eq!(
            decode_sse_line("data: {\"a\":1}"),
            SseFrame::Data("{\"a\":1}".to_string())
        );
        assert_eq!(decode_sse_line("event: ping"), SseFrame::Ignore);
        assert_eq!(decode_sse_line("id: 1"), SseFrame::Ignore);
        assert_eq!(decode_sse_line(": comment"), SseFrame::Ignore);
        assert_eq!(decode_sse_line("data:   "), SseFrame::Ignore);
    }
}
