use crate::chat::ChatMessagePart;
use serde::{Deserialize, Serialize};

const MAX_INPLACE_PATCHES: usize = 3;

/// 增量分片补丁原语（与 Kotlin `PartPatch` 线协议 1:1 对齐）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(tag = "type")]
pub enum PartPatch {
    #[serde(rename = "append_text", rename_all = "camelCase")]
    AppendText { index: usize, delta: String },
    #[serde(rename = "append_thinking", rename_all = "camelCase")]
    AppendThinking {
        index: usize,
        delta: String,
        #[serde(skip_serializing_if = "Option::is_none")]
        finished_at: Option<i64>,
    },
    #[serde(rename = "append_tool_arguments", rename_all = "camelCase")]
    AppendToolArguments { index: usize, delta: String },
    #[serde(rename = "append_part", rename_all = "camelCase")]
    AppendPart { part: ChatMessagePart },
    #[serde(rename = "replace_part", rename_all = "camelCase")]
    ReplacePart { index: usize, part: ChatMessagePart },
    #[serde(rename = "reset", rename_all = "camelCase")]
    Reset { parts: Vec<ChatMessagePart> },
}

/// 流式分片差量编码、背压合并与客户端重放纯函数（对齐 `PartPatchCodec.kt`）。
pub struct PartPatchCodec;

impl PartPatchCodec {
    /// 计算 `prev -> next` 的最小补丁集；无变化返回空，结构缩小或大面积改写直接回退 `Reset`。
    pub fn compute(prev: &[ChatMessagePart], next: &[ChatMessagePart]) -> Vec<PartPatch> {
        if prev == next {
            return Vec::new();
        }
        if prev.is_empty() || next.len() < prev.len() {
            return vec![PartPatch::Reset {
                parts: next.to_vec(),
            }];
        }
        let mut ops = Vec::with_capacity(4);
        let mut changed_existing = 0usize;
        for i in 0..prev.len() {
            if prev[i] == next[i] {
                continue;
            }
            changed_existing += 1;
            if changed_existing > MAX_INPLACE_PATCHES {
                return vec![PartPatch::Reset {
                    parts: next.to_vec(),
                }];
            }
            ops.push(diff_single_part(i, &prev[i], &next[i]));
        }
        for part in &next[prev.len()..] {
            ops.push(PartPatch::AppendPart { part: part.clone() });
        }
        ops
    }

    /// 将相邻补丁合并为单一连续补丁集，保持与依次重放完全等价。
    pub fn merge(first: Vec<PartPatch>, second: Vec<PartPatch>) -> Vec<PartPatch> {
        if first.is_empty() {
            return second;
        }
        if second.is_empty() {
            return first;
        }
        if let Some(reset_idx) = second
            .iter()
            .rposition(|p| matches!(p, PartPatch::Reset { .. }))
        {
            return compact(second.into_iter().skip(reset_idx));
        }
        let mut combined = Vec::with_capacity(first.len() + second.len());
        combined.extend(first);
        for op in second {
            append_merged(&mut combined, op);
        }
        combined
    }

    /// 将一组补丁原位重放到分片列表上（O(delta)）。
    pub fn apply(parts: &mut Vec<ChatMessagePart>, ops: &[PartPatch]) {
        for op in ops {
            match op {
                PartPatch::Reset { parts: next } => {
                    parts.clear();
                    parts.extend(next.iter().cloned());
                }
                PartPatch::AppendPart { part } => {
                    parts.push(part.clone());
                }
                PartPatch::ReplacePart { index, part } => {
                    if *index < parts.len() {
                        parts[*index] = part.clone();
                    } else if *index == parts.len() {
                        parts.push(part.clone());
                    }
                }
                PartPatch::AppendText { index, delta } => {
                    if let Some(ChatMessagePart::Text { content }) = parts.get_mut(*index) {
                        content.push_str(delta);
                    }
                }
                PartPatch::AppendThinking {
                    index,
                    delta,
                    finished_at,
                } => {
                    if let Some(ChatMessagePart::Thinking {
                        content,
                        finished_at: fin,
                        ..
                    }) = parts.get_mut(*index)
                    {
                        content.push_str(delta);
                        if let Some(ts) = finished_at {
                            *fin = Some(*ts);
                        }
                    }
                }
                PartPatch::AppendToolArguments { index, delta } => {
                    if let Some(ChatMessagePart::Tool { arguments, .. }) = parts.get_mut(*index) {
                        arguments.push_str(delta);
                    }
                }
            }
        }
    }
}

fn compact(iter: impl Iterator<Item = PartPatch>) -> Vec<PartPatch> {
    let mut out = Vec::new();
    for op in iter {
        append_merged(&mut out, op);
    }
    out
}

fn append_merged(acc: &mut Vec<PartPatch>, incoming: PartPatch) {
    if matches!(incoming, PartPatch::Reset { .. }) {
        acc.clear();
        acc.push(incoming);
        return;
    }
    match (acc.last_mut(), incoming) {
        (
            Some(PartPatch::AppendText {
                index: idx1,
                delta: d1,
            }),
            PartPatch::AppendText {
                index: idx2,
                delta: d2,
            },
        ) if *idx1 == idx2 => {
            d1.push_str(&d2);
        }
        (
            Some(PartPatch::AppendThinking {
                index: idx1,
                delta: d1,
                finished_at: f1,
            }),
            PartPatch::AppendThinking {
                index: idx2,
                delta: d2,
                finished_at: f2,
            },
        ) if *idx1 == idx2 => {
            d1.push_str(&d2);
            if f2.is_some() {
                *f1 = f2;
            }
        }
        (
            Some(PartPatch::ReplacePart {
                index: idx1,
                part: p1,
            }),
            PartPatch::ReplacePart {
                index: idx2,
                part: p2,
            },
        ) if *idx1 == idx2 => {
            *p1 = p2;
        }
        (
            Some(PartPatch::ReplacePart {
                index: idx1,
                part: ChatMessagePart::Text { content },
            }),
            PartPatch::AppendText {
                index: idx2,
                delta,
            },
        ) if *idx1 == idx2 => {
            content.push_str(&delta);
        }
        (
            Some(PartPatch::ReplacePart {
                index: idx1,
                part:
                    ChatMessagePart::Thinking {
                        content,
                        finished_at,
                        ..
                    },
            }),
            PartPatch::AppendThinking {
                index: idx2,
                delta,
                finished_at: f2,
            },
        ) if *idx1 == idx2 => {
            content.push_str(&delta);
            if f2.is_some() {
                *finished_at = f2;
            }
        }
        (
            Some(PartPatch::AppendToolArguments {
                index: idx1,
                delta: d1,
            }),
            PartPatch::AppendToolArguments {
                index: idx2,
                delta: d2,
            },
        ) if *idx1 == idx2 => {
            d1.push_str(&d2);
        }
        (
            Some(PartPatch::ReplacePart {
                index: idx1,
                part: ChatMessagePart::Tool { arguments, .. },
            }),
            PartPatch::AppendToolArguments {
                index: idx2,
                delta,
            },
        ) if *idx1 == idx2 => {
            arguments.push_str(&delta);
        }
        (_, other) => acc.push(other),
    }
}

fn diff_single_part(index: usize, old_part: &ChatMessagePart, new_part: &ChatMessagePart) -> PartPatch {
    match (old_part, new_part) {
        (ChatMessagePart::Text { content: old }, ChatMessagePart::Text { content: new })
            if new.starts_with(old.as_str()) && new.len() > old.len() =>
        {
            PartPatch::AppendText {
                index,
                delta: new[old.len()..].to_string(),
            }
        }
        (
            ChatMessagePart::Thinking {
                content: old,
                created_at: c1,
                finished_at: f1,
                ..
            },
            ChatMessagePart::Thinking {
                content: new,
                created_at: c2,
                finished_at: f2,
                ..
            },
        ) if c1 == c2 && new.starts_with(old.as_str()) => PartPatch::AppendThinking {
            index,
            delta: new[old.len()..].to_string(),
            finished_at: (*f2 != *f1).then_some(*f2).flatten(),
        },
        (
            ChatMessagePart::Tool {
                name: n1,
                content: c1,
                arguments: a1,
                running: r1,
                tool_call_id: id1,
                thought_signature: s1,
                status: st1,
                job_id: j1,
            },
            ChatMessagePart::Tool {
                name: n2,
                content: c2,
                arguments: a2,
                running: r2,
                tool_call_id: id2,
                thought_signature: s2,
                status: st2,
                job_id: j2,
            },
        ) if n1 == n2
            && c1 == c2
            && r1 == r2
            && id1 == id2
            && s1 == s2
            && st1 == st2
            && j1 == j2
            && a2.starts_with(a1.as_str())
            && a2.len() > a1.len() =>
        {
            PartPatch::AppendToolArguments {
                index,
                delta: a2[a1.len()..].to_string(),
            }
        }
        _ => PartPatch::ReplacePart {
            index,
            part: new_part.clone(),
        },
    }
}
