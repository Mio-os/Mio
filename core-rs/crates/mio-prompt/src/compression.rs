use mio_model::{ChatMessage, ChatMessagePart, ChatRole};
use std::collections::HashSet;

pub const CHARS_PER_TOKEN_LATIN: usize = 4;
pub const PER_MESSAGE_OVERHEAD_TOKENS: i32 = 4;
pub const COMPRESS_RATIO_MIN: i32 = 2;
pub const COMPRESS_RATIO_MAX: i32 = 100;
pub const COMPRESS_CHUNK_MAX_MESSAGES: usize = 256;
pub const COMPRESS_CHUNK_MIN_TARGET_TOKENS: i32 = 256;
pub const DEFAULT_SUMMARY_TARGET_TOKENS: i32 = 1024;
/// 模型未手填上下文窗口时的默认窗口（162K tokens）；
/// 一旦用户为模型配置了真实正数 `context_tokens`，严格按该真实窗口动态计算，绝不硬编码截断。
pub const DEFAULT_CONTEXT_WINDOW_TOKENS: i32 = 162_000;
/// 兼容旧名别名：等同于 `DEFAULT_CONTEXT_WINDOW_TOKENS`。
pub const FALLBACK_CONTEXT_WINDOW_TOKENS: i32 = DEFAULT_CONTEXT_WINDOW_TOKENS;

/// 解析模型上下文窗口：手填正数用真实窗口，未填（<= 0）回落默认 `162K`。
pub fn resolve_context_window(model_context_tokens: i32) -> i32 {
    if model_context_tokens > 0 {
        model_context_tokens
    } else {
        DEFAULT_CONTEXT_WINDOW_TOKENS
    }
}

/// 计算参与 L2 遮蔽与 L3 摘要触发判定的有效上下文窗口（0 表示未配置不可用；正数原样透传，不做硬编码截断）。
pub fn effective_context_window(raw_window_tokens: i32) -> i32 {
    raw_window_tokens.max(0)
}

/// 选中链的折叠窗口切片原语（对齐 `ChainWindow.kt`）。
pub struct ChainWindow;

impl ChainWindow {
    /// 链上最新一条摘要行的下标；无摘要返 0（全量历史）。
    pub fn fold_start_index(chain: &[ChatMessage]) -> usize {
        chain
            .iter()
            .rposition(|m| m.parts.iter().any(|p| matches!(p, ChatMessagePart::Summary { .. })))
            .unwrap_or(0)
    }

    /// 提示词组装窗口 = 自最新摘要行至链尾。
    pub fn prompt_window(chain: &[ChatMessage]) -> &[ChatMessage] {
        let start = Self::fold_start_index(chain);
        &chain[start..]
    }
}

/// Token 预算尺子（1:1 对齐 `CompressionBudget.kt`）。
pub struct CompressionBudget;

impl CompressionBudget {
    /// CJK 字符按 1 token/字，其余按 4 字符 1 token 向上取整。
    pub fn estimate_tokens(text: &str) -> i32 {
        if text.is_empty() {
            return 0;
        }
        let mut cjk = 0usize;
        let mut other = 0usize;
        for ch in text.chars() {
            if is_cjk(ch) {
                cjk += 1;
            } else {
                other += 1;
            }
        }
        (cjk.saturating_add(other.div_ceil(CHARS_PER_TOKEN_LATIN))).min(i32::MAX as usize) as i32
    }

    pub fn estimate_messages_tokens(messages: &[ChatMessage]) -> i32 {
        messages.iter().fold(0i32, |acc, m| {
            acc.saturating_add(Self::estimate_tokens(&measurable_text(m)))
                .saturating_add(PER_MESSAGE_OVERHEAD_TOKENS)
                .saturating_add(attachment_tokens(m))
        })
    }

    pub fn window_estimate_tokens(chain: &[ChatMessage], pending_input: &str) -> i32 {
        let window = ChainWindow::prompt_window(chain);
        Self::estimate_messages_tokens(window).saturating_add(Self::estimate_tokens(pending_input))
    }

    pub fn summary_timestamp(msg: &ChatMessage) -> i64 {
        let part_ts = msg
            .parts
            .iter()
            .filter_map(|p| match p {
                ChatMessagePart::Summary { created_at, .. } => Some(*created_at),
                _ => None,
            })
            .max()
            .unwrap_or(0);
        if part_ts > 0 {
            part_ts
        } else {
            msg.created_at
        }
    }

    pub fn message_timestamp(msg: &ChatMessage) -> i64 {
        msg.finished_at.unwrap_or(msg.created_at)
    }

    /// 最新摘要行生成时间严格晚于某消息完成时间时，该消息上的旧 `usage` 已过时。
    pub fn is_usage_stale_after_summary(window: &[ChatMessage], msg: &ChatMessage) -> bool {
        let Some(head) = window.first() else {
            return false;
        };
        if !is_summary(head) {
            return false;
        }
        let summary_time = Self::summary_timestamp(head);
        if summary_time <= 0 {
            return false;
        }
        summary_time > Self::message_timestamp(msg)
    }

    /// 定位窗口内最近一条「晚于最新摘要行」且带有效 `promptTokens` 的 usage 锚点下标。
    pub fn usage_anchor_index(window: &[ChatMessage]) -> Option<usize> {
        window.iter().rposition(|m| {
            let prompt_tokens = extract_prompt_tokens(m);
            prompt_tokens > 0 && !Self::is_usage_stale_after_summary(window, m)
        })
    }

    /// 历史规模估算：取窗口内最近一条「晚于最新摘要行」且带真实 usage 的消息为锚点，尾部用字符估算补齐。
    pub fn history_tokens(chain: &[ChatMessage], pending_input: &str) -> i32 {
        let window = ChainWindow::prompt_window(chain);
        let anchor_idx = Self::usage_anchor_index(window);

        let (anchor_tokens, tail) = match anchor_idx {
            None => (0, window),
            Some(idx) => {
                let m = &window[idx];
                let prompt = extract_prompt_tokens(m);
                let output = extract_completion_tokens(m)
                    .filter(|&v| v > 0)
                    .unwrap_or_else(|| Self::estimate_tokens(&trailing_output_text(m)));
                // 锚点消息上的 `last_usage.promptTokens` 已涵盖该回合全部早期工具回灌结果，禁止再次叠加 `tool_tokens` 双重计费
                (prompt.saturating_add(output), &window[idx + 1..])
            }
        };

        anchor_tokens
            .saturating_add(Self::estimate_messages_tokens(tail))
            .saturating_add(Self::estimate_tokens(pending_input))
    }
}

#[derive(Debug, Clone)]
pub struct CompressConfig {
    pub model_id: String,
    pub window_tokens: i32,
    pub trigger_percent: i32,
    pub keep_percent: i32,
    pub ratio: i32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CompressTrigger {
    Auto,
    Manual,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SkipReason {
    ModelNotConfigured,
    WindowNotConfigured,
    AutoOff,
    BelowThreshold,
    NothingToFold,
    FoldNotWorthIt,
}

#[derive(Debug, Clone)]
pub struct FoldPlan {
    pub folded_messages: Vec<ChatMessage>,
    pub folded_from_id: String,
    pub folded_to_id: String,
    pub keep_messages: Vec<ChatMessage>,
    pub model_id: String,
    pub target_tokens: i32,
}

#[derive(Debug, Clone)]
pub enum CompressDecision {
    Skip(SkipReason),
    Compress(FoldPlan),
}

/// 四道门禁折叠规划器（1:1 对齐 `CompressionPlanner.kt`）。
pub struct CompressionPlanner;

impl CompressionPlanner {
    pub fn ruler_tokens(value: i32, percent: i32) -> i32 {
        ((value as i64).saturating_mul(percent as i64) / 100).clamp(i32::MIN as i64, i32::MAX as i64)
            as i32
    }

    pub fn effective_ratio(configured: i32) -> i32 {
        configured.clamp(COMPRESS_RATIO_MIN, COMPRESS_RATIO_MAX)
    }

    pub fn target_tokens_for(ratio: i32, folded_tokens: i32) -> i32 {
        if folded_tokens <= 0 {
            return 0;
        }
        let r = Self::effective_ratio(ratio) as i64;
        ((folded_tokens as i64 + r - 1) / r).min(i32::MAX as i64) as i32
    }

    pub fn decide(
        chain: &[ChatMessage],
        config: &CompressConfig,
        trigger: CompressTrigger,
        budget_tokens: i32,
        pinned_message_ids: &HashSet<String>,
    ) -> CompressDecision {
        if config.model_id.trim().is_empty() {
            return CompressDecision::Skip(SkipReason::ModelNotConfigured);
        }
        if config.window_tokens <= 0 {
            return CompressDecision::Skip(SkipReason::WindowNotConfigured);
        }

        let effective_window = effective_context_window(config.window_tokens);
        let line = Self::ruler_tokens(effective_window, config.trigger_percent);
        if trigger == CompressTrigger::Auto {
            if config.trigger_percent <= 0 {
                return CompressDecision::Skip(SkipReason::AutoOff);
            }
            if budget_tokens <= line {
                return CompressDecision::Skip(SkipReason::BelowThreshold);
            }
        }

        let fold_start = ChainWindow::fold_start_index(chain);
        let mut boundary = resolve_boundary(
            chain,
            fold_start,
            Self::ruler_tokens(budget_tokens, config.keep_percent),
            pinned_message_ids,
        );

        // 若实测锚点虚高导致保留预算吃光整个窗口，回退以窗口消息实际估算重新划界
        if chain[fold_start..boundary].iter().all(is_summary) {
            let window_est = CompressionBudget::estimate_messages_tokens(&chain[fold_start..]);
            if window_est > 0 && window_est < budget_tokens {
                boundary = resolve_boundary(
                    chain,
                    fold_start,
                    Self::ruler_tokens(window_est, config.keep_percent),
                    pinned_message_ids,
                );
            }
        }

        let folded = &chain[fold_start..boundary];
        if folded.iter().all(is_summary) {
            return CompressDecision::Skip(SkipReason::NothingToFold);
        }

        let folded_tokens = CompressionBudget::estimate_messages_tokens(folded);
        let target_tokens = Self::target_tokens_for(config.ratio, folded_tokens);
        if folded_tokens <= target_tokens {
            return CompressDecision::Skip(SkipReason::FoldNotWorthIt);
        }

        let (Some(first), Some(last)) = (folded.first(), folded.last()) else {
            return CompressDecision::Skip(SkipReason::NothingToFold);
        };

        CompressDecision::Compress(FoldPlan {
            folded_messages: folded.to_vec(),
            folded_from_id: first.id.clone(),
            folded_to_id: last.id.clone(),
            keep_messages: chain[boundary..].to_vec(),
            model_id: config.model_id.clone(),
            target_tokens,
        })
    }

    pub fn keep_start_index(
        chain: &[ChatMessage],
        keep_budget_tokens: i32,
        fold_start_index: usize,
    ) -> usize {
        if chain.is_empty() {
            return fold_start_index;
        }
        let last = chain.len() - 1;
        if last <= fold_start_index {
            return fold_start_index;
        }
        let budget = keep_budget_tokens as i64;
        let mut acc = CompressionBudget::estimate_messages_tokens(&chain[last..=last]) as i64;
        let mut i = last - 1;
        while i > fold_start_index {
            let next = CompressionBudget::estimate_messages_tokens(&chain[i..=i]) as i64;
            let sum = acc.saturating_add(next);
            if sum >= budget {
                let keep_it = sum.abs_diff(budget) < acc.abs_diff(budget);
                return if keep_it { i } else { i + 1 };
            }
            acc = sum;
            i -= 1;
        }
        fold_start_index
    }

    /// 把折叠落点对齐到安全工具调用边界：避免把工具结果与发起工具调用拆开。
    pub fn align_fold_start(chain: &[ChatMessage], boundary: usize, floor: usize) -> usize {
        let mut idx = boundary.clamp(floor, chain.len());
        let mut visited = HashSet::new();
        let mut adjust = true;

        while adjust && idx > floor && idx < chain.len() {
            adjust = false;
            if !visited.insert(idx) {
                break;
            }
            if has_completed_tool(&chain[idx]) {
                for i in (floor..idx).rev() {
                    if has_pending_tool(&chain[i]) {
                        idx = i;
                        adjust = true;
                        break;
                    }
                }
            }
            if has_pending_tool(&chain[idx]) {
                for i in (floor..idx).rev() {
                    if chain[i].role == ChatRole::User {
                        idx = i;
                        adjust = true;
                        break;
                    }
                }
            }
        }
        idx
    }

    /// 二分递归分块：每块最多 `max_per_chunk` 条消息，顺序稳定。
    pub fn chunks(messages: &[ChatMessage], max_per_chunk: usize) -> Vec<Vec<ChatMessage>> {
        if messages.is_empty() {
            return Vec::new();
        }
        if max_per_chunk == 0 || messages.len() <= max_per_chunk {
            return vec![messages.to_vec()];
        }
        let mid = messages.len() / 2;
        let mut out = Self::chunks(&messages[..mid], max_per_chunk);
        out.extend(Self::chunks(&messages[mid..], max_per_chunk));
        out
    }

    pub fn chunk_target_tokens(chunk_count: usize, total_target: i32) -> i32 {
        if chunk_count == 0 {
            total_target
        } else {
            let divisor = chunk_count.min(i32::MAX as usize) as i32;
            (total_target / divisor).max(COMPRESS_CHUNK_MIN_TARGET_TOKENS)
        }
    }
}

fn resolve_boundary(
    chain: &[ChatMessage],
    fold_start: usize,
    keep_budget: i32,
    pinned_ids: &HashSet<String>,
) -> usize {
    let kept_start = CompressionPlanner::keep_start_index(chain, keep_budget, fold_start);
    let mut boundary = CompressionPlanner::align_fold_start(chain, kept_start, fold_start);
    if !pinned_ids.is_empty() && boundary > fold_start {
        if let Some(first_pinned) = (fold_start..boundary).find(|&i| pinned_ids.contains(&chain[i].id))
        {
            boundary = CompressionPlanner::align_fold_start(chain, first_pinned, fold_start);
        }
    }
    boundary
}

pub fn is_summary(msg: &ChatMessage) -> bool {
    msg.parts
        .iter()
        .any(|p| matches!(p, ChatMessagePart::Summary { .. }))
}

fn has_completed_tool(msg: &ChatMessage) -> bool {
    msg.parts
        .iter()
        .any(|p| matches!(p, ChatMessagePart::Tool { content, .. } if !content.trim().is_empty()))
}

fn has_pending_tool(msg: &ChatMessage) -> bool {
    msg.parts
        .iter()
        .any(|p| matches!(p, ChatMessagePart::Tool { content, .. } if content.trim().is_empty()))
}

fn extract_prompt_tokens(msg: &ChatMessage) -> i32 {
    msg.last_usage
        .as_ref()
        .or(msg.usage.as_ref())
        .and_then(|u| u.get("promptTokens"))
        .and_then(|v| v.as_i64())
        .map(|v| v.clamp(0, i32::MAX as i64) as i32)
        .unwrap_or(0)
}

fn extract_completion_tokens(msg: &ChatMessage) -> Option<i32> {
    msg.last_usage
        .as_ref()
        .or(msg.usage.as_ref())
        .and_then(|u| u.get("completionTokens"))
        .and_then(|v| v.as_i64())
        .map(|v| v.clamp(0, i32::MAX as i64) as i32)
}

fn measurable_text(msg: &ChatMessage) -> String {
    let mut out = String::new();
    for p in &msg.parts {
        match p {
            ChatMessagePart::Text { content }
            | ChatMessagePart::Summary { content, .. }
            | ChatMessagePart::Thinking { content, .. } => out.push_str(content),
            ChatMessagePart::Tool {
                arguments, content, ..
            } => {
                out.push_str(arguments);
                out.push_str(content);
            }
            _ => {}
        }
    }
    out
}

fn trailing_output_text(msg: &ChatMessage) -> String {
    let start = msg
        .parts
        .iter()
        .rposition(|p| matches!(p, ChatMessagePart::Tool { .. }))
        .map(|i| i + 1)
        .unwrap_or(0);
    let mut out = String::new();
    for p in &msg.parts[start..] {
        match p {
            ChatMessagePart::Text { content } | ChatMessagePart::Summary { content, .. } => {
                out.push_str(content)
            }
            _ => {}
        }
    }
    out
}

fn attachment_tokens(msg: &ChatMessage) -> i32 {
    msg.parts.iter().fold(0i32, |acc, p| {
        acc.saturating_add(match p {
            ChatMessagePart::Image { .. } => 256,
            ChatMessagePart::Document { .. } => 32,
            _ => 0,
        })
    })
}

fn is_cjk(ch: char) -> bool {
    matches!(
        ch as u32,
        0x3000..=0x303F
            | 0x3040..=0x30FF
            | 0x3400..=0x4DBF
            | 0x4E00..=0x9FFF
            | 0xAC00..=0xD7AF
            | 0xF900..=0xFAFF
            | 0xFF00..=0xFF60
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn compression_math_does_not_overflow_on_extreme_budgets_or_usage() {
        assert_eq!(CompressionPlanner::target_tokens_for(10, i32::MAX), 214_748_365);
        assert_eq!(CompressionPlanner::ruler_tokens(i32::MAX, 100), i32::MAX);
        assert_eq!(CompressionPlanner::chunk_target_tokens(usize::MAX, 1024), COMPRESS_CHUNK_MIN_TARGET_TOKENS);

        let mut msg = ChatMessage {
            id: "m1".into(),
            role: ChatRole::Assistant,
            parts: vec![ChatMessagePart::Text { content: "hi".into() }],
            slot_id: Some("sl1".into()),
            slot_order: 1,
            version_index: 0,
            is_selected: true,
            model_id: None,
            source: "user".into(),
            created_at: 1,
            finished_at: Some(2),
            usage: Some(serde_json::json!({
                "promptTokens": 3_000_000_000i64,
                "completionTokens": 3_000_000_000i64
            })),
            last_usage: None,
            stats: None,
            receipt_placement: None,
        };
        assert_eq!(CompressionBudget::history_tokens(&[msg.clone()], "pending"), i32::MAX);
        msg.usage = None;
        let idx = CompressionPlanner::keep_start_index(&[msg.clone(), msg], i32::MIN, 0);
        assert!(idx <= 1);
    }
}
