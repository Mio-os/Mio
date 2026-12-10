//! 会话事件 append-only JSONL 账本与内容寻址 Prompt 快照存储。

pub mod jsonl_log;
pub mod snapshot_store;

pub use jsonl_log::JsonlSessionLog;
pub use snapshot_store::PromptSnapshotStore;

use mio_model::{PromptSnapshot, SessionEvent};
use serde_json::{json, Value};
use std::path::Path;

pub const CRATE_NAME: &str = "mio-session";

/// 统一的会话轨迹与 Prompt 快照门面。
#[derive(Clone)]
pub struct SessionTraceStore {
    pub log: JsonlSessionLog,
    pub snapshots: PromptSnapshotStore,
}

impl SessionTraceStore {
    pub fn open(root: impl AsRef<Path>) -> Self {
        let root_ref = root.as_ref();
        Self {
            log: JsonlSessionLog::open(root_ref),
            snapshots: PromptSnapshotStore::open(root_ref),
        }
    }

    /// 一步记录本轮发包 Prompt 快照（异步落盘 + 异步记事件，零阻塞）。
    pub fn record_prompt_snapshot_async(
        &self,
        session_id: String,
        run_id: String,
        model_id: String,
        prompt_json: String,
    ) -> PromptSnapshot {
        let snap = self.snapshots.prepare(&prompt_json);
        self.snapshots.write_async(prompt_json, snap.clone());
        self.log.append_async(
            session_id,
            "prompt_sent".to_string(),
            json!({
                "runId": run_id,
                "modelId": model_id,
                "snapshotHash": snap.hash,
                "snapshotBytes": snap.bytes,
                "snapshotGzip": snap.gzip,
            }),
        );
        snap
    }

    pub fn record_event_async(&self, session_id: String, event_type: &str, payload: Value) {
        self.log
            .append_async(session_id, event_type.to_string(), payload);
    }

    pub fn read_tail(&self, session_id: &str, limit: usize) -> Vec<SessionEvent> {
        self.log.read_tail(session_id, limit)
    }

    pub fn read_snapshot(&self, hash: &str) -> Option<String> {
        self.snapshots.get(hash)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn jsonl_log_rotates_and_preserves_monotonic_seq_across_reopen() {
        let dir = std::env::temp_dir().join(format!(
            "mio_session_log_{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        let log = JsonlSessionLog::with_max_bytes(&dir, 1024);
        let big = "x".repeat(600);
        let e0 = log.append("s-1", "turn_start", json!({"d": big})).unwrap();
        let e1 = log.append("s-1", "turn_mid", json!({"d": big})).unwrap();
        let e2 = log.append("s-1", "turn_end", json!({"d": "ok"})).unwrap();
        assert_eq!((e0.seq, e1.seq, e2.seq), (0, 1, 2));

        // 模拟进程重启后重新打开，seq 必须从 3 续接
        let reopened = JsonlSessionLog::with_max_bytes(&dir, 1024);
        let e3 = reopened.append("s-1", "after_restart", json!({})).unwrap();
        assert_eq!(e3.seq, 3);

        let all = reopened.read_tail("s-1", 10);
        assert_eq!(all.len(), 4);
        assert_eq!(all[3].event_type, "after_restart");

        reopened.delete_session("s-1");
        assert!(reopened.read_tail("s-1", 10).is_empty());
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn prompt_snapshot_store_handles_plain_and_gzip_dedup() {
        let dir = std::env::temp_dir().join(format!(
            "mio_session_snap_{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        let store = PromptSnapshotStore::open(&dir);

        let small = r#"{"messages":[{"role":"user","content":"hi"}]}"#;
        let s1 = store.put(small);
        assert!(!s1.gzip);
        assert_eq!(store.get(&s1.hash).as_deref(), Some(small));

        let large = "长提示词内容".repeat(2000);
        let s2 = store.put(&large);
        assert!(s2.gzip);
        assert_eq!(store.get(&s2.hash).as_deref(), Some(large.as_str()));

        let _ = std::fs::remove_dir_all(&dir);
    }
}
