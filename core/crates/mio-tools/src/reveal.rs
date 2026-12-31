//! 会话级工具按需揭示注册表（1:1 对齐 JVM `ToolRevealRegistry`）：
//! - 工具组默认受 `localTools` 勾选控制，无隐式常驻例外；
//! - `tool_search`、`skill_read(allowed-tools)` 与大输出溢出落盘可将隐藏工具记入本会话激活集；
//! - 严格按揭示先后顺序尾追，杜绝重排顶层 `tools` 击穿 LLM KV 缓存前缀。

use std::collections::HashMap;
use std::sync::{Arc, Mutex};

pub const MAX_REVEAL_SESSIONS: usize = 512;
pub const MAX_REVEALED_TOOLS_PER_SESSION: usize = 256;

#[derive(Default)]
struct SessionRevealEntry {
    tools: Vec<String>,
    revision: u64,
    last_touched: u64,
}

#[derive(Default)]
struct RevealInner {
    clock: u64,
    by_session: HashMap<String, SessionRevealEntry>,
}

#[derive(Clone, Default)]
pub struct ToolRevealRegistry {
    inner: Arc<Mutex<RevealInner>>,
}

impl ToolRevealRegistry {
    pub fn new() -> Self {
        Self::default()
    }

    /// 将一批工具名按出现顺序尾追至指定会话的揭示激活集（自动去重、有界 LRU，返回本次新揭示的工具名）。
    pub fn reveal(&self, session_id: &str, names: &[String]) -> Vec<String> {
        let sid = session_id.trim();
        if sid.is_empty() || names.is_empty() {
            return Vec::new();
        }
        let mut guard = self.inner.lock().expect("reveal registry lock poisoned");
        guard.clock = guard.clock.saturating_add(1);
        let tick = guard.clock;
        if !guard.by_session.contains_key(sid) && guard.by_session.len() >= MAX_REVEAL_SESSIONS {
            if let Some(oldest) = guard
                .by_session
                .iter()
                .min_by_key(|(_, e)| e.last_touched)
                .map(|(k, _)| k.clone())
            {
                guard.by_session.remove(&oldest);
            }
        }
        let entry = guard.by_session.entry(sid.to_string()).or_default();
        entry.last_touched = tick;
        let mut added = Vec::new();
        for raw in names {
            if entry.tools.len() >= MAX_REVEALED_TOOLS_PER_SESSION {
                break;
            }
            let name = raw.trim();
            if name.is_empty() {
                continue;
            }
            if !entry.tools.iter().any(|existing| existing == name) {
                entry.tools.push(name.to_string());
                added.push(name.to_string());
            }
        }
        if !added.is_empty() {
            entry.revision = entry.revision.saturating_add(1);
        }
        added
    }

    /// 按揭示先后顺序返回该会话已激活的隐藏工具列表。
    pub fn revealed(&self, session_id: &str) -> Vec<String> {
        let sid = session_id.trim();
        if sid.is_empty() {
            return Vec::new();
        }
        let mut guard = self.inner.lock().expect("reveal registry lock poisoned");
        guard.clock = guard.clock.saturating_add(1);
        let tick = guard.clock;
        match guard.by_session.get_mut(sid) {
            Some(entry) => {
                entry.last_touched = tick;
                entry.tools.clone()
            }
            None => Vec::new(),
        }
    }

    /// 返回指定会话揭示集单调递增版本号（供 `prefix_revision()` 感知 `tool_search` 动态变更 `tools[]`）。
    pub fn revision(&self, session_id: &str) -> u64 {
        let sid = session_id.trim();
        if sid.is_empty() {
            return 0;
        }
        self.inner
            .lock()
            .expect("reveal registry lock poisoned")
            .by_session
            .get(sid)
            .map(|e| e.revision)
            .unwrap_or(0)
    }

    pub fn clear_session(&self, session_id: &str) {
        if let Ok(mut guard) = self.inner.lock() {
            guard.by_session.remove(session_id);
        }
    }
}
