use crate::stream_applier::RoundStreamApplier;
use mio_llm::ToolCall;
use mio_model::{ChatMessagePart, PartPatch, ToolCallStatus};

impl RoundStreamApplier {
    pub(crate) fn apply_tool_call_start(
        &mut self,
        index: i32,
        id: Option<String>,
        name: String,
    ) -> PartPatch {
        let part = ChatMessagePart::Tool {
            name,
            content: String::new(),
            arguments: String::new(),
            running: true,
            tool_call_id: id,
            thought_signature: None,
            status: Some(ToolCallStatus::StreamingArgs),
            job_id: None,
        };
        let part_idx = self.parts.len();
        self.parts.push(part.clone());
        self.streaming_tool_slots.insert(index, part_idx);
        PartPatch::AppendPart { part }
    }

    pub(crate) fn apply_tool_call_args_delta(
        &mut self,
        index: i32,
        id: Option<&str>,
        delta: String,
    ) -> Option<PartPatch> {
        let target_idx = self.streaming_tool_slots.get(&index).copied().or_else(|| {
            let cid = id?;
            self.parts.iter().rposition(|p| {
                matches!(
                    p,
                    ChatMessagePart::Tool {
                        status: Some(ToolCallStatus::StreamingArgs),
                        tool_call_id: Some(existing),
                        ..
                    } if existing == cid
                )
            })
        })?;
        if let Some(ChatMessagePart::Tool { arguments, .. }) = self.parts.get_mut(target_idx) {
            arguments.push_str(&delta);
            return Some(PartPatch::AppendToolArguments {
                index: target_idx,
                delta,
            });
        }
        None
    }

    pub(crate) fn apply_tool_calls_final(&mut self, calls: &[ToolCall]) -> Vec<PartPatch> {
        self.tool_calls.extend(calls.iter().cloned());
        self.streaming_tool_slots.clear();
        let mut patches = Vec::with_capacity(calls.len());
        for call in calls {
            let args_str = serde_json::to_string(&serde_json::Value::Object(
                call.arguments.clone(),
            ))
            .unwrap_or_else(|_| "{}".to_string());
            let matched_idx = self
                .parts
                .iter()
                .position(|p| {
                    matches!(
                        p,
                        ChatMessagePart::Tool {
                            status: Some(ToolCallStatus::StreamingArgs),
                            tool_call_id: Some(id),
                            ..
                        } if id == &call.id
                    )
                })
                .or_else(|| {
                    self.parts.iter().position(|p| {
                        matches!(
                            p,
                            ChatMessagePart::Tool {
                                status: Some(ToolCallStatus::StreamingArgs),
                                ..
                            }
                        ) || matches!(
                            p,
                            ChatMessagePart::Tool {
                                running: true,
                                tool_call_id: None,
                                status: None,
                                ..
                            }
                        )
                    })
                });
            let finalized = ChatMessagePart::Tool {
                name: call.name.clone(),
                content: String::new(),
                arguments: args_str,
                running: true,
                tool_call_id: Some(call.id.clone()),
                thought_signature: call.thought_signature.clone(),
                status: Some(ToolCallStatus::Running),
                job_id: None,
            };
            if let Some(idx) = matched_idx {
                self.parts[idx] = finalized.clone();
                patches.push(PartPatch::ReplacePart {
                    index: idx,
                    part: finalized,
                });
            } else {
                self.parts.push(finalized.clone());
                patches.push(PartPatch::AppendPart { part: finalized });
            }
        }
        patches
    }

    /// 把工具执行结果回写到对应 `ChatMessagePart::Tool`，产出 `ReplacePart` 补丁。
    /// 优先匹配仍在运行中的精确 `tool_call_id` 槽位，避免 Gemini 等缺唯一 ID 协议在多步同名调用时误覆写前序已完成卡片。
    pub fn apply_tool_result(
        &mut self,
        call_id: &str,
        tool_name: &str,
        output: &str,
    ) -> Option<PartPatch> {
        self.apply_tool_result_with_status(
            call_id,
            tool_name,
            output,
            ToolCallStatus::Succeeded,
            None,
        )
    }

    pub fn apply_tool_result_with_status(
        &mut self,
        call_id: &str,
        tool_name: &str,
        output: &str,
        next_status: ToolCallStatus,
        next_job_id: Option<&str>,
    ) -> Option<PartPatch> {
        let pos = self.find_tool_slot(call_id, tool_name)?;
        if let ChatMessagePart::Tool {
            content,
            running,
            status,
            job_id,
            ..
        } = &mut self.parts[pos]
        {
            *content = output.to_string();
            *status = Some(next_status);
            *running = next_status.is_active();
            if let Some(jid) = next_job_id.map(str::trim).filter(|s| !s.is_empty()) {
                *job_id = Some(jid.to_string());
            }
        }
        Some(PartPatch::ReplacePart {
            index: pos,
            part: self.parts[pos].clone(),
        })
    }

    pub fn set_tool_status(
        &mut self,
        call_id: &str,
        tool_name: &str,
        next_status: ToolCallStatus,
    ) -> Option<PartPatch> {
        let pos = self.find_tool_slot(call_id, tool_name)?;
        if let ChatMessagePart::Tool {
            running, status, ..
        } = &mut self.parts[pos]
        {
            if *status == Some(next_status) {
                return None;
            }
            *status = Some(next_status);
            *running = next_status.is_active();
        }
        Some(PartPatch::ReplacePart {
            index: pos,
            part: self.parts[pos].clone(),
        })
    }

    /// 流式生成参数中途断流/失败/取消时，把仍处于 `STREAMING_ARGS` 的工具卡定格为 `INTERRUPTED` 并保留已吐参数。
    pub fn finalize_interrupted_streaming_tools(&mut self, reason: &str) -> Vec<PartPatch> {
        self.streaming_tool_slots.clear();
        let mut patches = Vec::new();
        for (idx, part) in self.parts.iter_mut().enumerate() {
            if let ChatMessagePart::Tool {
                content,
                running,
                status,
                ..
            } = part
            {
                if *status == Some(ToolCallStatus::StreamingArgs) {
                    *status = Some(ToolCallStatus::Interrupted);
                    *running = false;
                    if content.trim().is_empty() {
                        *content = reason.to_string();
                    }
                    patches.push(PartPatch::ReplacePart {
                        index: idx,
                        part: part.clone(),
                    });
                }
            }
        }
        patches
    }

    fn find_tool_slot(&self, call_id: &str, tool_name: &str) -> Option<usize> {
        self.parts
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
            })
    }
}
