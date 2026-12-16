//! 死循环熔断器（`DoomLoopDetector`）：
//! 追踪滑动窗口（8 步）内工具调用批次的规范化指纹 `(tool_name, canonical_args_hash, is_error, output_prefix_hash)`：
//! - 连续 3 次相同失败调用，或连续 3 次同参同输出零进展调用，或 2 轮 `A -> B -> A -> B` 往复振荡：
//!   1. 首次触发返回 `DoomLoopAction::Nudge`，向模型注入结构化纠偏提示，给一次自救机会；
//!   2. 提示后再次命中死循环，返回 `DoomLoopAction::Break`，优雅熔断当前回合，防止烧光 Token 与步数。

use crate::ports::ToolOutcome;
use mio_llm::ToolCall;
use serde_json::Value;
use std::collections::{BTreeMap, VecDeque};

pub const DOOM_LOOP_WINDOW: usize = 8;
pub const REPEAT_THRESHOLD: usize = 3;
pub const OSCILLATION_CYCLES: usize = 2;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum DoomLoopAction {
    Continue,
    Nudge { reason: String, prompt: String },
    Break { reason: String },
}

#[derive(Debug, Clone, PartialEq, Eq)]
struct StepFingerprint {
    summary: String,
    batch_hash: u64,
    all_error: bool,
    any_error: bool,
}

#[derive(Debug, Clone)]
pub struct DoomLoopDetector {
    window: VecDeque<StepFingerprint>,
    nudged: bool,
    trips: u32,
}

impl Default for DoomLoopDetector {
    fn default() -> Self {
        Self::new()
    }
}

impl DoomLoopDetector {
    pub fn new() -> Self {
        Self {
            window: VecDeque::with_capacity(DOOM_LOOP_WINDOW + 1),
            nudged: false,
            trips: 0,
        }
    }

    pub fn trip_count(&self) -> u32 {
        self.trips
    }

    pub fn observe_batch(&mut self, calls: &[ToolCall], outcomes: &[ToolOutcome]) -> DoomLoopAction {
        if calls.is_empty() {
            return DoomLoopAction::Continue;
        }
        let fp = build_batch_fingerprint(calls, outcomes);
        let matches_recent = self
            .window
            .iter()
            .rev()
            .take(2)
            .any(|prev| prev.batch_hash == fp.batch_hash);

        if self.window.len() >= DOOM_LOOP_WINDOW {
            self.window.pop_front();
        }
        self.window.push_back(fp.clone());

        // 若本步无错且产生了全新指纹，说明模型已经成功跳出泥潭，重置提示锁存
        if !fp.any_error && !matches_recent {
            self.nudged = false;
            return DoomLoopAction::Continue;
        }

        if let Some(reason) = self.detect_pattern(&fp) {
            self.trips += 1;
            if !self.nudged {
                self.nudged = true;
                let prompt = format!(
                    "[系统熔断提醒] {reason}。请立即停止重复相同调用，换用完全不同的排查/实现策略，或直接向用户如实说明卡点。"
                );
                return DoomLoopAction::Nudge { reason, prompt };
            }
            return DoomLoopAction::Break { reason };
        }

        DoomLoopAction::Continue
    }

    fn detect_pattern(&self, latest: &StepFingerprint) -> Option<String> {
        let len = self.window.len();
        // 1. 连续 REPEAT_THRESHOLD 次相同批次（相同工具 + 同规范参数 + 同错误状态 + 同输出前缀）
        if len >= REPEAT_THRESHOLD {
            let tail_same = self
                .window
                .iter()
                .rev()
                .take(REPEAT_THRESHOLD)
                .all(|f| f.batch_hash == latest.batch_hash);
            if tail_same {
                let kind = if latest.all_error {
                    "连续失败"
                } else {
                    "连续无进展重复"
                };
                return Some(format!(
                    "检测到工具「{}」{kind}达 {REPEAT_THRESHOLD} 次",
                    latest.summary
                ));
            }
        }

        // 2. 往复振荡：A -> B -> A -> B（至少 OSCILLATION_CYCLES 轮，A != B）
        let osc_len = OSCILLATION_CYCLES * 2;
        if len >= osc_len {
            let a = &self.window[len - 4];
            let b = &self.window[len - 3];
            let a2 = &self.window[len - 2];
            let b2 = &self.window[len - 1];
            if a.batch_hash != b.batch_hash
                && a.batch_hash == a2.batch_hash
                && b.batch_hash == b2.batch_hash
            {
                return Some(format!(
                    "检测到工具「{}」与「{}」陷入 {OSCILLATION_CYCLES} 轮往复振荡",
                    a.summary, b.summary
                ));
            }
        }

        None
    }
}

fn build_batch_fingerprint(calls: &[ToolCall], outcomes: &[ToolOutcome]) -> StepFingerprint {
    let mut h: u64 = 0xcbf29ce484222325;
    let mut names = Vec::with_capacity(calls.len());
    let mut any_error = false;
    let mut all_error = true;

    for (idx, call) in calls.iter().enumerate() {
        names.push(call.name.as_str());
        let outcome = outcomes
            .iter()
            .find(|o| o.call_id == call.id)
            .or_else(|| outcomes.get(idx));
        let is_err = outcome.map(|o| o.is_error).unwrap_or(false);
        any_error |= is_err;
        all_error &= is_err;

        fnv_update(&mut h, call.name.as_bytes());
        fnv_update(&mut h, &[0x1f]);
        let canon = canonicalize_value(&Value::Object(call.arguments.clone()));
        let canon_str = serde_json::to_string(&canon).unwrap_or_default();
        fnv_update(&mut h, canon_str.as_bytes());
        fnv_update(&mut h, &[if is_err { 1 } else { 0 }]);
        if let Some(o) = outcome {
            let prefix: String = o.text.trim().chars().take(256).collect();
            fnv_update(&mut h, prefix.as_bytes());
        }
        fnv_update(&mut h, &[0x1e]);
    }

    StepFingerprint {
        summary: names.join(", "),
        batch_hash: h,
        all_error,
        any_error,
    }
}

fn canonicalize_value(val: &Value) -> Value {
    match val {
        Value::Object(map) => {
            let sorted: BTreeMap<String, Value> = map
                .iter()
                .map(|(k, v)| (k.clone(), canonicalize_value(v)))
                .collect();
            let mut out = serde_json::Map::new();
            for (k, v) in sorted {
                out.insert(k, v);
            }
            Value::Object(out)
        }
        Value::Array(arr) => Value::Array(arr.iter().map(canonicalize_value).collect()),
        other => other.clone(),
    }
}

fn fnv_update(hash: &mut u64, bytes: &[u8]) {
    for &b in bytes {
        *hash ^= u64::from(b);
        *hash = hash.wrapping_mul(0x100000001b3);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::{json, Map};

    fn tc(id: &str, name: &str, args: Value) -> ToolCall {
        let map = args.as_object().cloned().unwrap_or_else(Map::new);
        ToolCall {
            id: id.into(),
            name: name.into(),
            arguments: map,
            thought_signature: None,
        }
    }

    fn out(id: &str, name: &str, text: &str, is_error: bool) -> ToolOutcome {
        ToolOutcome {
            call_id: id.into(),
            tool_name: name.into(),
            text: text.into(),
            is_error,
            required_receipt_id: None,
        }
    }

    #[test]
    fn three_identical_failures_nudge_then_break() {
        let mut det = DoomLoopDetector::new();
        // 故意打乱 JSON key 顺序，验证规范化指纹防绕过
        let c1 = tc("1", "workenv_shell", json!({"command": "bad", "cwd": "."}));
        let c2 = tc("2", "workenv_shell", json!({"cwd": ".", "command": "bad"}));
        let o1 = out("1", "workenv_shell", "exit 1: syntax error", true);
        let o2 = out("2", "workenv_shell", "exit 1: syntax error", true);

        assert_eq!(
            det.observe_batch(std::slice::from_ref(&c1), std::slice::from_ref(&o1)),
            DoomLoopAction::Continue
        );
        assert_eq!(
            det.observe_batch(std::slice::from_ref(&c2), std::slice::from_ref(&o2)),
            DoomLoopAction::Continue
        );
        assert!(matches!(
            det.observe_batch(std::slice::from_ref(&c1), std::slice::from_ref(&o1)),
            DoomLoopAction::Nudge { .. }
        ));
        assert!(matches!(
            det.observe_batch(std::slice::from_ref(&c2), std::slice::from_ref(&o2)),
            DoomLoopAction::Break { .. }
        ));
    }

    #[test]
    fn oscillation_ab_ab_nudges_and_recovery_clears_latch() {
        let mut det = DoomLoopDetector::new();
        let a = tc("a", "workenv_read_file", json!({"path": "a.rs"}));
        let b = tc("b", "workenv_read_file", json!({"path": "b.rs"}));
        let oa = out("a", "workenv_read_file", "same A", false);
        let ob = out("b", "workenv_read_file", "same B", false);

        assert_eq!(
            det.observe_batch(std::slice::from_ref(&a), std::slice::from_ref(&oa)),
            DoomLoopAction::Continue
        );
        assert_eq!(
            det.observe_batch(std::slice::from_ref(&b), std::slice::from_ref(&ob)),
            DoomLoopAction::Continue
        );
        assert_eq!(
            det.observe_batch(std::slice::from_ref(&a), std::slice::from_ref(&oa)),
            DoomLoopAction::Continue
        );
        assert!(matches!(
            det.observe_batch(std::slice::from_ref(&b), std::slice::from_ref(&ob)),
            DoomLoopAction::Nudge { .. }
        ));

        // 一旦产生全新有效进展，恢复正常并清除已提示状态
        let c = tc("c", "workenv_edit_file", json!({"path": "a.rs", "old": "x", "new": "y"}));
        let oc = out("c", "workenv_edit_file", "patched 1 line", false);
        assert_eq!(det.observe_batch(&[c], &[oc]), DoomLoopAction::Continue);
        assert!(!det.nudged);
    }
}
