use mio_model::NetworkLogEntry;
use std::collections::VecDeque;
use std::sync::{Arc, Mutex};

const DEFAULT_MAX_ENTRIES: usize = 128;
const MAX_BODY_BYTES: usize = 256 * 1024;

struct StoredEntry {
    entry: NetworkLogEntry,
    request_body: Option<String>,
}

/// 轻量内存网络抓包环形缓冲（128 槽，不写盘、不膨胀），1:1 对齐 JVM `/api/v1/network-logs`。
#[derive(Clone)]
pub struct NetworkLogRing {
    max_entries: usize,
    entries: Arc<Mutex<VecDeque<StoredEntry>>>,
}

impl Default for NetworkLogRing {
    fn default() -> Self {
        Self::new()
    }
}

impl NetworkLogRing {
    pub fn new() -> Self {
        Self::with_capacity(DEFAULT_MAX_ENTRIES)
    }

    pub fn with_capacity(max_entries: usize) -> Self {
        let cap = max_entries.max(1);
        Self {
            max_entries: cap,
            entries: Arc::new(Mutex::new(VecDeque::with_capacity(cap))),
        }
    }

    pub fn record(&self, entry: NetworkLogEntry, request_body: Option<String>) {
        let capped_body = request_body.map(|s| {
            if s.len() > MAX_BODY_BYTES {
                let mut end = MAX_BODY_BYTES;
                while end > 0 && !s.is_char_boundary(end) {
                    end -= 1;
                }
                s[..end].to_string()
            } else {
                s
            }
        });
        if let Ok(mut guard) = self.entries.lock() {
            while guard.len() >= self.max_entries {
                guard.pop_back();
            }
            guard.push_front(StoredEntry {
                entry,
                request_body: capped_body,
            });
        }
    }

    pub fn list(&self) -> Vec<NetworkLogEntry> {
        self.entries
            .lock()
            .map(|g| g.iter().map(|s| s.entry.clone()).collect())
            .unwrap_or_default()
    }

    pub fn request_body(&self, id: &str) -> Option<String> {
        self.entries.lock().ok().and_then(|g| {
            g.iter()
                .find(|s| s.entry.id == id)
                .and_then(|s| s.request_body.clone())
        })
    }

    pub fn clear(&self) {
        if let Ok(mut guard) = self.entries.lock() {
            guard.clear();
        }
    }
}
