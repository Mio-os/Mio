//! 会话事件 append-only JSONL 账本与内容寻址 Prompt 快照存储。

pub mod backup;
pub(crate) mod backup_restore;
pub mod checkpoint;
pub mod eval;
pub mod flow_hub;
mod flow_redact;
pub mod jsonl_log;
pub mod network_log;
pub mod snapshot_store;

pub use backup::BackupEngine;
pub use checkpoint::CheckpointStore;
pub use flow_hub::{FlowGuard, FlowMeta, FlowStreamItem, FlowSubscription, FlowTelemetryHub};
pub use jsonl_log::JsonlSessionLog;
pub use network_log::NetworkLogRing;
pub use snapshot_store::PromptSnapshotStore;

use mio_model::{PromptSnapshot, SessionEvent};
use serde_json::{json, Value};
use std::path::Path;

pub const CRATE_NAME: &str = "mio-session";

/// 统一的会话轨迹、Prompt 快照、步级检查点、网络抓包与活体数据流探针门面。
#[derive(Clone)]
pub struct SessionTraceStore {
    pub log: JsonlSessionLog,
    pub snapshots: PromptSnapshotStore,
    pub checkpoints: CheckpointStore,
    pub flow: FlowTelemetryHub,
    pub network_logs: NetworkLogRing,
}

impl SessionTraceStore {
    pub fn open(root: impl AsRef<Path>) -> Self {
        let root_ref = root.as_ref();
        Self {
            log: JsonlSessionLog::open(root_ref),
            snapshots: PromptSnapshotStore::open(root_ref),
            checkpoints: CheckpointStore::open(root_ref),
            flow: FlowTelemetryHub::new(),
            network_logs: NetworkLogRing::new(),
        }
    }

    /// 一步记录本轮发包 Prompt 快照（异步落盘 + 异步记 `prompt/assembled` 轨迹，对齐 JVM 契约）。
    pub fn record_prompt_snapshot_async(
        &self,
        session_id: String,
        run_id: String,
        step: u32,
        model_id: String,
        message_count: usize,
        prompt_json: String,
    ) -> PromptSnapshot {
        let bytes = prompt_json.len();
        let snap = self.snapshots.prepare(&prompt_json);
        self.snapshots.write_async(prompt_json, snap.clone());
        self.log.append_async(
            session_id,
            "prompt/assembled".to_string(),
            json!({
                "runId": run_id,
                "step": step,
                "modelId": model_id,
                "messageCount": message_count,
                "bytes": bytes,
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

    pub fn read_indexed(&self, session_id: &str) -> Vec<mio_model::IndexedSessionEventDto> {
        self.log.read_indexed(session_id)
    }

    pub fn page_before(
        &self,
        session_id: &str,
        before: Option<&mio_model::IndexedSessionEventDto>,
        limit: usize,
    ) -> Vec<mio_model::IndexedSessionEventDto> {
        self.log.page_before(session_id, before, limit)
    }

    pub fn read_detail(
        &self,
        session_id: &str,
        entry: &mio_model::IndexedSessionEventDto,
    ) -> Option<SessionEvent> {
        self.log.read_detail(session_id, entry)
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

    #[tokio::test]
    async fn jsonl_append_async_does_not_recreate_file_after_delete_session() {
        let dir = std::env::temp_dir().join(format!(
            "mio_session_log_del_race_{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        let log = JsonlSessionLog::open(&dir);
        // 反例：入队一批后台异步日志后立刻删除会话，滞留的 blocking 任务不得在删后重建 jsonl 文件
        for i in 0..32 {
            log.append_async("s-del-race".into(), "tool/call".into(), json!({ "i": i }));
        }
        log.delete_session("s-del-race");
        tokio::time::sleep(std::time::Duration::from_millis(80)).await;
        assert!(
            !dir.join("s-del-race.jsonl").exists(),
            "删会话后更早入队的 append_async 绝不能重建 session_logs/<sid>.jsonl"
        );

        // 正例边界：删除之后重新写入的新事件仍可正常落盘
        log.append_async("s-del-race".into(), "fresh".into(), json!({ "ok": true }));
        tokio::time::sleep(std::time::Duration::from_millis(80)).await;
        let tail = log.read_tail("s-del-race", 10);
        assert_eq!(tail.len(), 1);
        assert_eq!(tail[0].event_type, "fresh");
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn jsonl_log_retains_at_most_5_rotated_segments() {
        let dir = std::env::temp_dir().join(format!(
            "mio_session_log_cap_{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        let log = JsonlSessionLog::with_max_bytes(&dir, 1024);
        let big = "y".repeat(900);
        for i in 0..16 {
            log.append("s-cap", "ev", json!({"i": i, "d": big})).unwrap();
        }
        let rotated_count = std::fs::read_dir(&dir)
            .unwrap()
            .flatten()
            .filter(|e| {
                let n = e.file_name().to_string_lossy().to_string();
                n.starts_with("s-cap.") && n.ends_with(".jsonl") && n != "s-cap.jsonl"
            })
            .count();
        assert!(rotated_count <= 5, "expected <= 5 rotated segments, got {rotated_count}");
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

    #[test]
    fn standard_zip_v3_backup_and_checkpoint_roundtrip() {
        let src = std::env::temp_dir().join(format!(
            "mio_backup_src_{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        let dst = std::env::temp_dir().join(format!(
            "mio_backup_dst_{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        std::fs::create_dir_all(src.join("databases")).unwrap();
        {
            let conn = rusqlite::Connection::open(src.join("databases").join("mio.db")).unwrap();
            conn.execute_batch(
                "PRAGMA user_version = 1;
                 CREATE TABLE t (v TEXT);
                 INSERT INTO t VALUES ('real-sqlite-row');",
            )
            .unwrap();
        }

        let est = BackupEngine::estimate(&src);
        assert!(est.total_bytes >= 1024);
        assert!(!est.sections.is_empty());

        let (archive, exported_manifest) = BackupEngine::export(&src, "mio-test").unwrap();
        assert_eq!(exported_manifest.device, "mio-test");
        let inspection = BackupEngine::inspect(&archive).unwrap();
        assert_eq!(
            inspection.manifest.format_version,
            mio_model::DATA_BACKUP_FORMAT_VERSION
        );
        assert_eq!(inspection.format_version, mio_model::DATA_BACKUP_FORMAT_VERSION);
        assert_eq!(inspection.manifest.device, "mio-test");

        let result = BackupEngine::import(&archive, &dst).unwrap();
        assert!(matches!(result, mio_model::DataBackupResult::NeedsRestart { .. }));
        {
            let restored = rusqlite::Connection::open(dst.join("databases").join("mio.db")).unwrap();
            let v: String = restored
                .query_row("SELECT v FROM t LIMIT 1", [], |r| r.get(0))
                .unwrap();
            assert_eq!(v, "real-sqlite-row");
        }

        // 步级检查点存取与未完成扫描
        let cps = CheckpointStore::open(&src);
        cps.save(&mio_model::RunCheckpoint {
            run_id: "run-99".into(),
            session_id: "s-1".into(),
            step: 3,
            status: "RUNNING".into(),
            updated_at: 1000,
            pending_tool_calls: vec!["workenv_shell".into()],
            partial_text: "doing work".into(),
            metadata: Default::default(),
        })
        .unwrap();
        assert_eq!(cps.list_incomplete().len(), 1);
        cps.mark_terminal("run-99", "COMPLETED", 2000);
        assert!(cps.list_incomplete().is_empty());

        let _ = std::fs::remove_dir_all(&src);
        let _ = std::fs::remove_dir_all(&dst);
    }
}
