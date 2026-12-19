//! 子代理静默卡顿看护器（`SubagentStallMonitor`）：
//! 15m → 30m → 60m → 120m → 240m 指数退避巡检长时间无进展的存活子代理；
//! 当子代理正在等待用户审批或问答交互时自动暂停卡顿计时，杜绝把人工等待误判为卡死。

use async_trait::async_trait;
use mio_agent::{AgentHook, HookEvent, HookVerdict};
use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};

pub const STALL_BACKOFF_MS: &[i64] = &[
    15 * 60_000,
    30 * 60_000,
    60 * 60_000,
    120 * 60_000,
    240 * 60_000,
];

#[derive(Debug, Clone)]
pub struct StallNotice {
    pub parent_session_id: String,
    pub child_session_id: String,
    pub agent_id: String,
    pub title: String,
    pub elapsed_minutes: i64,
    pub stage: usize,
}

#[derive(Debug, Clone)]
struct StallEntry {
    parent_session_id: String,
    agent_id: String,
    title: String,
    last_progress_ms: i64,
    stage: usize,
}

#[derive(Clone, Default)]
pub struct SubagentStallMonitor {
    entries: Arc<Mutex<HashMap<String, StallEntry>>>,
}

impl SubagentStallMonitor {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn register(
        &self,
        child_session_id: String,
        parent_session_id: String,
        agent_id: String,
        title: String,
        now_ms: i64,
    ) {
        if let Ok(mut g) = self.entries.lock() {
            g.insert(
                child_session_id,
                StallEntry {
                    parent_session_id,
                    agent_id,
                    title,
                    last_progress_ms: now_ms,
                    stage: 0,
                },
            );
        }
    }

    pub fn touch(&self, child_session_id: &str, now_ms: i64) {
        if let Ok(mut g) = self.entries.lock() {
            if let Some(entry) = g.get_mut(child_session_id) {
                entry.last_progress_ms = now_ms;
                entry.stage = 0;
            }
        }
    }

    pub fn unregister(&self, child_session_id: &str) {
        if let Ok(mut g) = self.entries.lock() {
            g.remove(child_session_id);
        }
    }

    #[cfg(test)]
    pub fn is_registered(&self, child_session_id: &str) -> bool {
        self.entries
            .lock()
            .ok()
            .is_some_and(|g| g.contains_key(child_session_id))
    }

    /// 扫描所有在飞子代理：对处于人工审批/问答阻塞中的子代理暂停计时，其余按退避表输出卡顿提醒。
    pub fn poll_stalled<F>(&self, now_ms: i64, is_waiting_for_human: F) -> Vec<StallNotice>
    where
        F: Fn(&str) -> bool,
    {
        let mut notices = Vec::new();
        let Ok(mut g) = self.entries.lock() else {
            return notices;
        };
        for (child_sid, entry) in g.iter_mut() {
            if is_waiting_for_human(child_sid) {
                entry.last_progress_ms = now_ms;
                continue;
            }
            let threshold = STALL_BACKOFF_MS[entry.stage.min(STALL_BACKOFF_MS.len() - 1)];
            let elapsed = now_ms.saturating_sub(entry.last_progress_ms);
            if elapsed >= threshold {
                let current_stage = entry.stage;
                entry.last_progress_ms = now_ms;
                entry.stage = (entry.stage + 1).min(STALL_BACKOFF_MS.len() - 1);
                notices.push(StallNotice {
                    parent_session_id: entry.parent_session_id.clone(),
                    child_session_id: child_sid.clone(),
                    agent_id: entry.agent_id.clone(),
                    title: entry.title.clone(),
                    elapsed_minutes: (elapsed / 60_000).max(1),
                    stage: current_stage,
                });
            }
        }
        notices
    }
}

/// 零侵入活动钩子：自动记录任意在飞子代理的步进/请求/工具活动，重置静默计时。
pub struct StallActivityHook {
    monitor: SubagentStallMonitor,
}

impl StallActivityHook {
    pub fn new(monitor: SubagentStallMonitor) -> Self {
        Self { monitor }
    }
}

#[async_trait]
impl AgentHook for StallActivityHook {
    fn id(&self) -> &str {
        "builtin:subagent-stall-activity"
    }

    async fn on_event(&self, event: &HookEvent) -> HookVerdict {
        let now = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_millis() as i64)
            .unwrap_or(0);
        self.monitor.touch(event.session_id(), now);
        HookVerdict::Allow
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn stall_monitor_applies_backoff_and_pauses_while_waiting_for_human() {
        let mon = SubagentStallMonitor::new();
        let t0 = 1_000_000i64;
        mon.register("child-1".into(), "parent-1".into(), "ag-1".into(), "代码审计".into(), t0);

        // 等待审批期间绝不报卡顿，且暂停计时
        assert!(mon.poll_stalled(t0 + 20 * 60_000, |_| true).is_empty());
        // 审批结束后 10 分钟仍未到 15m 门槛
        assert!(mon.poll_stalled(t0 + 30 * 60_000, |_| false).is_empty());
        // 审批结束后 15 分钟触发第 0 档（15m）
        let n0 = mon.poll_stalled(t0 + 35 * 60_000, |_| false);
        assert_eq!(n0.len(), 1);
        assert_eq!(n0[0].stage, 0);
        // 第 1 档需满 30 分钟
        assert!(mon.poll_stalled(t0 + 60 * 60_000, |_| false).is_empty());
        let n1 = mon.poll_stalled(t0 + 65 * 60_000, |_| false);
        assert_eq!(n1.len(), 1);
        assert_eq!(n1[0].stage, 1);

        // 新进展重置退避档位
        mon.touch("child-1", t0 + 66 * 60_000);
        let n_reset = mon.poll_stalled(t0 + 81 * 60_000, |_| false);
        assert_eq!(n_reset.len(), 1);
        assert_eq!(n_reset[0].stage, 0);
    }
}
