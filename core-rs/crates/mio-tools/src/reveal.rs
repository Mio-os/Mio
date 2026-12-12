//! 会话级工具按需揭示注册表（1:1 对齐 JVM `ToolRevealRegistry`）：
//! - 工具组默认受 `localTools` 勾选控制，无隐式常驻例外；
//! - `search_tools`、`skill(allowed-tools)` 与大输出溢出落盘可将隐藏工具记入本会话激活集；
//! - 严格按揭示先后顺序尾追，杜绝重排顶层 `tools` 击穿 LLM KV 缓存前缀。

use std::collections::HashMap;
use std::sync::{Arc, Mutex};

#[derive(Clone, Default)]
pub struct ToolRevealRegistry {
    by_session: Arc<Mutex<HashMap<String, Vec<String>>>>,
}

impl ToolRevealRegistry {
    pub fn new() -> Self {
        Self::default()
    }

    /// 将一批工具名按出现顺序尾追至指定会话的揭示激活集（自动去重，返回本次新揭示的工具名）。
    pub fn reveal(&self, session_id: &str, names: &[String]) -> Vec<String> {
        let sid = session_id.trim();
        if sid.is_empty() || names.is_empty() {
            return Vec::new();
        }
        let mut guard = self.by_session.lock().expect("reveal registry lock poisoned");
        let list = guard.entry(sid.to_string()).or_default();
        let mut added = Vec::new();
        for raw in names {
            let name = raw.trim();
            if name.is_empty() {
                continue;
            }
            if !list.iter().any(|existing| existing == name) {
                list.push(name.to_string());
                added.push(name.to_string());
            }
        }
        added
    }

    /// 按揭示先后顺序返回该会话已激活的隐藏工具列表。
    pub fn revealed(&self, session_id: &str) -> Vec<String> {
        let sid = session_id.trim();
        if sid.is_empty() {
            return Vec::new();
        }
        self.by_session
            .lock()
            .expect("reveal registry lock poisoned")
            .get(sid)
            .cloned()
            .unwrap_or_default()
    }

    pub fn clear_session(&self, session_id: &str) {
        if let Ok(mut guard) = self.by_session.lock() {
            guard.remove(session_id);
        }
    }
}
