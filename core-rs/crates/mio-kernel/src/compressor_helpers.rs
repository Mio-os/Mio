//! 上下文压缩纯计算辅助原语：
//! - RAII `ChildCancelGuard`（早退/超时/panic 自动取消子令牌）；
//! - 饱和数值配置解析 `read_percent` / `read_ratio`（零 `.unwrap()`、零截断回绕）；
//! - 活动窗口 L2 预压缩裁剪与过时锚点累计节余预算扣减；
//! - 步内 KV-Cache 复用压缩的安全工具批边界切片与角色边界拼装。

use crate::context_view_tools::{ContextViewState, ContextViewStore, PrunedToolMeta};
use crate::runner::now_epoch_ms;
use mio_llm::PromptMessage;
use mio_model::{ChatMessage, ChatMessagePart};
use mio_prompt::{ChainWindow, CompressionBudget};
use std::collections::{HashMap, HashSet};
use tokio_util::sync::CancellationToken;

/// RAII 作用域守卫：任意早退（`Err`/`Cancelled`/timeout/panic）自动取消子令牌，不污染父回合令牌。
pub(crate) struct ChildCancelGuard(Option<CancellationToken>);

impl ChildCancelGuard {
    pub(crate) fn new(token: CancellationToken) -> Self {
        Self(Some(token))
    }

    pub(crate) fn disarm(&mut self) {
        self.0 = None;
    }
}

impl Drop for ChildCancelGuard {
    fn drop(&mut self) {
        if let Some(t) = self.0.take() {
            t.cancel();
        }
    }
}

/// L2 遮蔽后扣减真实释放量：防止 `history_tokens` 继续沿用遮蔽前旧锚点 `usage.prompt_tokens`，
/// 且在重试/取消后未产生新锚点（`precompact_freed == 0`）时仍累计扣减活动窗口内针对该旧锚点的已有 L2 节余，
/// 避免 L2 已释放完空间却被误判跨过 L3 触顶线。
pub(crate) fn compute_post_precompact_budget(
    raw_messages: &[ChatMessage],
    effective_messages: &[ChatMessage],
    view_state: &ContextViewState,
    pinned_ids: &HashSet<String>,
    initial_tokens: i32,
    precompact_freed: i32,
) -> i32 {
    let raw_budget = CompressionBudget::history_tokens(effective_messages, "");
    let cumulative_stale_savings =
        cumulative_stale_l2_savings(raw_messages, effective_messages, view_state, pinned_ids);
    if precompact_freed <= 0 && cumulative_stale_savings <= 0 {
        return raw_budget;
    }
    let window_est = CompressionBudget::window_estimate_tokens(effective_messages, "");
    raw_budget
        .saturating_sub(cumulative_stale_savings)
        .min(initial_tokens.saturating_sub(precompact_freed.max(0)))
        .max(window_est)
}

fn cumulative_stale_l2_savings(
    raw_messages: &[ChatMessage],
    effective_messages: &[ChatMessage],
    view_state: &ContextViewState,
    pinned_ids: &HashSet<String>,
) -> i32 {
    if view_state.pruned_tool_outputs.is_empty() {
        return 0;
    }
    let window = ChainWindow::prompt_window(effective_messages);
    let Some(anchor_idx) = CompressionBudget::usage_anchor_index(window) else {
        return 0;
    };
    let anchor = &window[anchor_idx];
    let anchor_ts = CompressionBudget::message_timestamp(anchor);
    let window_pos: HashMap<&str, usize> = window
        .iter()
        .enumerate()
        .map(|(i, m)| (m.id.as_str(), i))
        .collect();
    let raw_by_id: HashMap<&str, &ChatMessage> = raw_messages
        .iter()
        .map(|m| (m.id.as_str(), m))
        .collect();
    let mut total: i32 = 0;

    for msg in &window[..=anchor_idx] {
        if pinned_ids.contains(&msg.id) {
            continue;
        }
        for (pidx, part) in msg.parts.iter().enumerate() {
            let ChatMessagePart::Tool { content: eff_c, .. } = part else {
                continue;
            };
            let key = format!("{}:{pidx}", msg.id);
            if !view_state.pruned_tool_outputs.contains_key(&key) {
                continue;
            }
            let stale_for_anchor = match view_state.pruned_tool_meta.get(&key) {
                Some(meta) => match meta.stale_anchor_id.as_deref() {
                    Some(sid) if sid == anchor.id => true,
                    Some(sid) => match window_pos.get(sid).copied() {
                        Some(s_idx) => anchor_idx <= s_idx,
                        None => anchor_ts < meta.pruned_at_ms,
                    },
                    None => anchor_ts < meta.pruned_at_ms,
                },
                None => true,
            };
            if !stale_for_anchor {
                continue;
            }
            let saved = raw_by_id
                .get(msg.id.as_str())
                .and_then(|rm| rm.parts.get(pidx))
                .and_then(|rp| match rp {
                    ChatMessagePart::Tool { content: raw_c, .. } => Some(
                        (CompressionBudget::estimate_tokens(raw_c)
                            - CompressionBudget::estimate_tokens(eff_c))
                        .max(0),
                    ),
                    _ => None,
                })
                .or_else(|| {
                    view_state
                        .pruned_tool_meta
                        .get(&key)
                        .map(|m| m.freed_tokens.max(0))
                })
                .unwrap_or(0);
            total = total.saturating_add(saved);
        }
    }
    total
}

/// 预压缩裁剪活动窗口（自最新摘要起至倒数第 8 条之前）里超长（>2000 字符）的工具输出，保护最近 8 条与 pinned 消息。
pub(crate) fn precompact_prune_tool_outputs(
    context_views: &ContextViewStore,
    session_id: &str,
    messages: &[ChatMessage],
    pinned_ids: &HashSet<String>,
) -> (i32, i32) {
    const KEEP_TAIL_MESSAGES: usize = 8;
    const MIN_PRUNE_CHARS: usize = 2_000;
    const HEAD_KEEP_CHARS: usize = 320;
    let fold_start = ChainWindow::fold_start_index(messages);
    let prune_end = messages.len().saturating_sub(KEEP_TAIL_MESSAGES);
    if fold_start >= prune_end {
        return (0, 0);
    }
    let window = &messages[fold_start..];
    let stale_anchor_id =
        CompressionBudget::usage_anchor_index(window).map(|idx| window[idx].id.clone());
    let pruned_at_ms = now_epoch_ms();
    let mut updates: Vec<(String, String, i32)> = Vec::new();
    let mut freed_tokens: i32 = 0;

    for msg in &messages[fold_start..prune_end] {
        if pinned_ids.contains(&msg.id) {
            continue;
        }
        for (pidx, part) in msg.parts.iter().enumerate() {
            if let ChatMessagePart::Tool { name, content, .. } = part {
                let char_len = content.chars().count();
                if char_len <= MIN_PRUNE_CHARS {
                    continue;
                }
                let head: String = content.chars().take(HEAD_KEEP_CHARS).collect();
                let pruned = format!(
                    "{head}\n...[预压缩已裁剪工具 `{name}` 原输出 {char_len} 字符]"
                );
                let before_tok = CompressionBudget::estimate_tokens(content);
                let after_tok = CompressionBudget::estimate_tokens(&pruned);
                let delta = (before_tok - after_tok).max(0);
                freed_tokens = freed_tokens.saturating_add(delta);
                updates.push((format!("{}:{pidx}", msg.id), pruned, delta));
            }
        }
    }
    if updates.is_empty() {
        return (0, 0);
    }
    let count = updates.len() as i32;
    context_views.update(session_id, |state| {
        for (k, v, delta) in updates {
            state.pruned_tool_outputs.insert(k.clone(), v);
            state.pruned_tool_meta.insert(
                k,
                PrunedToolMeta {
                    freed_tokens: delta,
                    pruned_at_ms,
                    stale_anchor_id: stale_anchor_id.clone(),
                },
            );
        }
    });
    (count, freed_tokens)
}

fn saturating_i64_to_i32(v: i64) -> i32 {
    v.clamp(i64::from(i32::MIN), i64::from(i32::MAX)) as i32
}

fn saturating_f64_to_i32(f: f64, default_val: i32) -> i32 {
    if !f.is_finite() {
        return default_val;
    }
    let rounded = f.round();
    if rounded <= f64::from(i32::MIN) {
        i32::MIN
    } else if rounded >= f64::from(i32::MAX) {
        i32::MAX
    } else {
        rounded as i32
    }
}

pub(crate) fn read_percent_opt(cfg: &serde_json::Value, key: &str) -> Option<i32> {
    let v = cfg.get(key)?;
    if let Some(i) = v.as_i64() {
        return Some(saturating_i64_to_i32(i));
    }
    if let Some(u) = v.as_u64() {
        return Some(u.min(i32::MAX as u64) as i32);
    }
    if let Some(f) = v.as_f64() {
        if !f.is_finite() {
            return None;
        }
        let scaled = if f > 0.0 && f <= 1.0 { f * 100.0 } else { f };
        return Some(saturating_f64_to_i32(scaled, 0));
    }
    None
}

pub(crate) fn read_percent(cfg: &serde_json::Value, key: &str, default_val: i32) -> i32 {
    read_percent_opt(cfg, key).unwrap_or(default_val)
}

pub(crate) fn read_ratio(cfg: &serde_json::Value, key: &str, default_val: i32) -> i32 {
    let Some(v) = cfg.get(key) else {
        return default_val;
    };
    if let Some(i) = v.as_i64() {
        return saturating_i64_to_i32(i);
    }
    if let Some(u) = v.as_u64() {
        return u.min(i32::MAX as u64) as i32;
    }
    if let Some(f) = v.as_f64() {
        if !f.is_finite() || f < 2.0 {
            return default_val;
        }
        return saturating_f64_to_i32(f, default_val);
    }
    default_val
}

/// 判定 `messages[idx]` 是否属于紧邻前置工具调用批的延续消息（`role == "tool"` 或紧跟 `tool` 的工具图片回灌 `user` 消息）。
pub(crate) fn is_tool_batch_continuation(
    messages: &[PromptMessage],
    idx: usize,
    floor: usize,
) -> bool {
    let Some(msg) = messages.get(idx) else {
        return false;
    };
    if msg.role == "tool" {
        return true;
    }
    if msg.role != "user" || msg.images.is_empty() {
        return false;
    }
    let mut j = idx;
    while j > floor {
        let prev = &messages[j - 1];
        if prev.role == "tool" {
            return true;
        }
        if prev.role == "user" && !prev.images.is_empty() {
            j -= 1;
            continue;
        }
        break;
    }
    false
}

/// 为步内压缩计算安全尾部起切点：严禁把 `assistant(tool_calls)` 与其 `role == "tool"` / 工具图片回灌拆开。
pub(crate) fn resolve_inline_tail_start(
    messages: &[PromptMessage],
    sys_end: usize,
    keep_tail: usize,
) -> Option<usize> {
    if messages.len() <= sys_end + 2 {
        return None;
    }
    let mut tail_start = messages.len().saturating_sub(keep_tail).max(sys_end);
    if tail_start < messages.len() && is_tool_batch_continuation(messages, tail_start, sys_end) {
        let mut back = tail_start;
        while back > sys_end && is_tool_batch_continuation(messages, back, sys_end) {
            back -= 1;
        }
        if back >= sys_end + 2 && messages[back].role != "tool" {
            tail_start = back;
        } else {
            let mut fwd = tail_start;
            while fwd < messages.len() && is_tool_batch_continuation(messages, fwd, sys_end) {
                fwd += 1;
            }
            if fwd >= messages.len() || fwd < sys_end + 2 {
                return None;
            }
            tail_start = fwd;
        }
    }
    if tail_start < sys_end + 2 || tail_start >= messages.len() {
        return None;
    }
    Some(tail_start)
}

/// 将系统前缀、步内摘要与安全尾部拼装为合法角色边界的消息序列（避免连续双 `user` 与孤儿 `tool`）。
pub(crate) fn assemble_inline_compacted(
    messages: &[PromptMessage],
    sys_end: usize,
    tail_start: usize,
    clean_summary: &str,
) -> Vec<PromptMessage> {
    let summary_block = format!("[先前轮次上下文压缩摘要]\n{clean_summary}");
    let tail = &messages[tail_start..];
    let mut compacted = Vec::with_capacity(sys_end + 1 + tail.len());
    compacted.extend_from_slice(&messages[..sys_end]);
    if let Some(first_tail) = tail.first() {
        if first_tail.role == "user" && first_tail.tool_calls.is_empty() {
            let mut merged = first_tail.clone();
            if merged.texts.is_empty() {
                merged.texts.push(summary_block);
            } else {
                merged.texts[0] = format!("{summary_block}\n\n{}", merged.texts[0]);
            }
            compacted.push(merged);
            compacted.extend_from_slice(&tail[1..]);
            return compacted;
        }
    }
    compacted.push(PromptMessage::text("user", summary_block));
    compacted.extend_from_slice(tail);
    compacted
}

#[cfg(test)]
mod tests {
    use super::*;
    use mio_llm::{PromptImage, ToolCall};
    use mio_model::{ChatMessage, ChatMessagePart, ChatRole};
    use serde_json::{json, Map};

    fn make_chat_msg(
        id: &str,
        role: ChatRole,
        parts: Vec<ChatMessagePart>,
        prompt_tokens: Option<i64>,
    ) -> ChatMessage {
        ChatMessage {
            id: id.into(),
            role,
            parts,
            created_at: 1,
            finished_at: Some(2),
            usage: prompt_tokens.map(|pt| json!({ "promptTokens": pt })),
            last_usage: None,
            stats: None,
            model_id: None,
            source: "user".into(),
            receipt_placement: None,
            slot_id: Some(id.into()),
            slot_order: 0,
            version_index: 0,
            is_selected: true,
        }
    }

    fn assistant_with_calls(ids: &[&str]) -> PromptMessage {
        PromptMessage {
            role: "assistant".into(),
            tool_calls: ids
                .iter()
                .map(|id| ToolCall {
                    id: (*id).into(),
                    name: "workenv_read".into(),
                    arguments: Map::new(),
                    thought_signature: None,
                })
                .collect(),
            ..PromptMessage::default()
        }
    }

    fn tool_img_msg() -> PromptMessage {
        PromptMessage {
            role: "user".into(),
            texts: vec!["（tool 返回的图片）".into()],
            images: vec![PromptImage {
                url: "mio-image://v1/img1".into(),
                mime_type: None,
                base64_data: None,
            }],
            ..PromptMessage::default()
        }
    }

    #[test]
    fn inline_tail_start_walks_back_across_tool_batch_and_tool_image_followup() {
        let msgs = vec![
            PromptMessage::text("system", "sys"),
            PromptMessage::text("user", "u1"),
            PromptMessage::text("assistant", "a1"),
            PromptMessage::text("user", "u2"),
            assistant_with_calls(&["c1", "c2", "c3"]),
            PromptMessage::tool_result("c1", "workenv_read", "r1"),
            PromptMessage::tool_result("c2", "workenv_read", "r2"),
            PromptMessage::tool_result("c3", "workenv_read", "r3"),
            tool_img_msg(),
            PromptMessage::text("assistant", "final"),
        ];
        // len=10, keep_tail=4 -> raw=6 (c2 tool_result)；必须回退到 idx=4 的 owning assistant(tool_calls)
        let tail_start = resolve_inline_tail_start(&msgs, 1, 4).expect("must find safe boundary");
        assert_eq!(tail_start, 4);
        let compacted = assemble_inline_compacted(&msgs, 1, tail_start, "summary");
        assert_eq!(compacted[0].role, "system");
        assert_eq!(compacted[1].role, "user");
        assert!(compacted[1].texts[0].contains("summary"));
        assert_eq!(compacted[2].role, "assistant");
        assert_eq!(compacted[2].tool_calls.len(), 3);
        assert_eq!(compacted[3].role, "tool");
        assert_eq!(compacted[6].role, "user");
        assert!(!compacted[6].images.is_empty());

        // 当 raw 恰好落在紧随 tool 之后的 tool-image user 消息上时，同样回退到 owning assistant
        let tail_from_img = resolve_inline_tail_start(&msgs, 1, 2).expect("must walk past tool-image");
        assert_eq!(tail_from_img, 4);
    }

    #[test]
    fn inline_tail_start_advances_past_early_tool_batch_or_returns_none_if_only_batch() {
        // 工具批紧贴 sys_end+1，回退后 back <= sys_end+1，但后面还有普通消息 -> 前进越过整个工具批
        let msgs_with_after = vec![
            PromptMessage::text("system", "sys"),
            PromptMessage::text("user", "u1"),
            assistant_with_calls(&["c1", "c2", "c3", "c4"]),
            PromptMessage::tool_result("c1", "t", "r1"),
            PromptMessage::tool_result("c2", "t", "r2"),
            PromptMessage::tool_result("c3", "t", "r3"),
            PromptMessage::tool_result("c4", "t", "r4"),
            PromptMessage::text("assistant", "done"),
            PromptMessage::text("user", "next"),
        ];
        let tail = resolve_inline_tail_start(&msgs_with_after, 1, 4).expect("should advance past batch");
        assert_eq!(tail, 7);
        assert_eq!(msgs_with_after[tail].role, "assistant");

        // 反例：整段历史只是一个正在进行的工具批（前进后无剩余尾部）-> 返回 None 绝不破坏在飞工具结果
        let only_batch = vec![
            PromptMessage::text("system", "sys"),
            PromptMessage::text("user", "u1"),
            assistant_with_calls(&["c1", "c2", "c3", "c4", "c5"]),
            PromptMessage::tool_result("c1", "t", "r1"),
            PromptMessage::tool_result("c2", "t", "r2"),
            PromptMessage::tool_result("c3", "t", "r3"),
            PromptMessage::tool_result("c4", "t", "r4"),
            PromptMessage::tool_result("c5", "t", "r5"),
        ];
        assert_eq!(resolve_inline_tail_start(&only_batch, 1, 4), None);
    }

    #[test]
    fn assemble_inline_compacted_merges_when_tail_starts_with_user_to_avoid_double_user() {
        let msgs = vec![
            PromptMessage::text("system", "sys"),
            PromptMessage::text("user", "u1"),
            PromptMessage::text("assistant", "a1"),
            PromptMessage::text("user", "u2"),
            PromptMessage::text("assistant", "a2"),
            PromptMessage::text("user", "u3"),
            PromptMessage::text("assistant", "a3"),
        ];
        let compacted = assemble_inline_compacted(&msgs, 1, 5, "s");
        assert_eq!(compacted.len(), 3);
        assert_eq!(compacted[0].role, "system");
        assert_eq!(compacted[1].role, "user");
        assert!(compacted[1].texts[0].contains("[先前轮次上下文压缩摘要]\ns"));
        assert!(compacted[1].texts[0].contains("u3"));
        assert_eq!(compacted[2].role, "assistant");
    }

    #[test]
    fn precompact_ignores_already_folded_messages_before_latest_summary() {
        let views = ContextViewStore::default();
        let huge = "x".repeat(10_000);
        let mut msgs = vec![
            make_chat_msg("old-u", ChatRole::User, vec![ChatMessagePart::Text { content: "hi".into() }], None),
            make_chat_msg(
                "old-tool",
                ChatRole::Assistant,
                vec![ChatMessagePart::Tool {
                    tool_call_id: Some("c0".into()),
                    name: "workenv_read".into(),
                    arguments: "{}".into(),
                    content: huge,
                    running: false,
                    thought_signature: None,
                    status: None,
                    job_id: None,
                }],
                None,
            ),
            make_chat_msg(
                "sum-1",
                ChatRole::Assistant,
                vec![ChatMessagePart::Summary {
                    content: "已折叠摘要".into(),
                    folded_from_id: "old-u".into(),
                    folded_to_id: "old-tool".into(),
                    created_at: 10,
                }],
                None,
            ),
        ];
        for i in 0..8 {
            msgs.push(make_chat_msg(
                &format!("tail-{i}"),
                ChatRole::User,
                vec![ChatMessagePart::Text { content: "ok".into() }],
                None,
            ));
        }
        // fold_start = 2, prune_end = 11 - 8 = 3；索引 0..2 已在摘要前折叠，绝不可被裁剪或计入幽灵 freed_tokens
        let (calls, freed) = precompact_prune_tool_outputs(&views, "s-fold", &msgs, &HashSet::new());
        assert_eq!(calls, 0);
        assert_eq!(freed, 0);
        assert!(views.get("s-fold").pruned_tool_outputs.is_empty());
    }

    #[test]
    fn read_percent_and_ratio_saturate_without_wrapping_or_panicking() {
        let cfg = json!({
            "pctInt": 75,
            "pctFloatFrac": 0.5,
            "pctFloatWhole": 82.6,
            "pctHugeI64": 4_294_967_296_i64,
            "pctNegHugeI64": -8_589_934_592_i64,
            "pctU64Max": u64::MAX,
            "pctStr": "not-a-number",
            "ratioFloatLow": 1.2,
            "ratioFloatOk": 6.4,
            "ratioHuge": 4_294_967_296_i64,
        });
        assert_eq!(read_percent(&cfg, "pctInt", 50), 75);
        assert_eq!(read_percent(&cfg, "pctFloatFrac", 50), 50);
        assert_eq!(read_percent(&cfg, "pctFloatWhole", 50), 83);
        // 反例：4294967296_i64 as i32 旧实现会回绕成 0 关闭压缩；饱和转换必须保持 i32::MAX
        assert_eq!(read_percent(&cfg, "pctHugeI64", 50), i32::MAX);
        assert_eq!(read_percent(&cfg, "pctNegHugeI64", 50), i32::MIN);
        assert_eq!(read_percent(&cfg, "pctU64Max", 50), i32::MAX);
        assert_eq!(read_percent(&cfg, "pctStr", 50), 50);
        assert_eq!(read_percent(&cfg, "missing", 50), 50);

        assert_eq!(read_ratio(&cfg, "ratioFloatLow", 4), 4);
        assert_eq!(read_ratio(&cfg, "ratioFloatOk", 4), 6);
        assert_eq!(read_ratio(&cfg, "ratioHuge", 4), i32::MAX);
        assert_eq!(read_ratio(&cfg, "missing", 4), 4);
    }
}
