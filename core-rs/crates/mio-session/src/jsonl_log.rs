use mio_model::SessionEvent;
use serde_json::Value;
use std::collections::HashMap;
use std::fs::{self, File, OpenOptions};
use std::io::{BufRead, BufReader, Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};

const DEFAULT_MAX_BYTES: u64 = 16 * 1024 * 1024;
const TAIL_BYTES: u64 = 64 * 1024;

/// Append-only 会话轨迹 JSONL 账本：支持重启续号、16MB 自动滚动分片（不重置 seq）与安全尾读。
#[derive(Clone)]
pub struct JsonlSessionLog {
    root: PathBuf,
    max_bytes: u64,
    inner: Arc<Mutex<HashMap<String, i64>>>,
}

impl JsonlSessionLog {
    pub fn open(root: impl Into<PathBuf>) -> Self {
        Self::with_max_bytes(root, DEFAULT_MAX_BYTES)
    }

    pub fn with_max_bytes(root: impl Into<PathBuf>, max_bytes: u64) -> Self {
        let root = root.into();
        let _ = fs::create_dir_all(&root);
        Self {
            root,
            max_bytes: max_bytes.max(1024),
            inner: Arc::new(Mutex::new(HashMap::new())),
        }
    }

    pub fn root(&self) -> &Path {
        &self.root
    }

    /// 同步追加一条会话轨迹事件（返回写入的 `SessionEvent`）；失败静默降级返回 `None`。
    pub fn append(&self, session_id: &str, event_type: &str, payload: Value) -> Option<SessionEvent> {
        let safe_id = sanitize_session_id(session_id)?;
        let mut seq_map = self.inner.lock().ok()?;
        let next_seq = seq_map
            .entry(safe_id.clone())
            .or_insert_with(|| self.last_seq(&safe_id));

        let event = SessionEvent {
            seq: *next_seq,
            ts: now_epoch_ms(),
            session_id: session_id.to_string(),
            event_type: event_type.to_string(),
            payload,
        };
        *next_seq += 1;

        let active = self.root.join(format!("{safe_id}.jsonl"));
        let line = serde_json::to_string(&event).ok()?;
        let mut file = OpenOptions::new()
            .create(true)
            .append(true)
            .open(&active)
            .ok()?;
        writeln!(file, "{line}").ok()?;
        let _ = file.flush();

        if active.metadata().map(|m| m.len()).unwrap_or(0) >= self.max_bytes {
            let _ = self.rotate(&safe_id, &active);
        }
        Some(event)
    }

    /// 后台非阻塞追加（供 `ChatTurnRunner` 热路径使用，零延迟不拖慢流式生成）。
    pub fn append_async(&self, session_id: String, event_type: String, payload: Value) {
        let this = self.clone();
        tokio::task::spawn_blocking(move || {
            let _ = this.append(&session_id, &event_type, payload);
        });
    }

    /// 读取某会话最近 `limit` 条轨迹事件（按时间正序返回）。
    pub fn read_tail(&self, session_id: &str, limit: usize) -> Vec<SessionEvent> {
        let Some(safe_id) = sanitize_session_id(session_id) else {
            return Vec::new();
        };
        let mut files = self.segments(&safe_id);
        files.sort_by_key(|(_, n)| *n);
        let mut paths: Vec<PathBuf> = files.into_iter().map(|(p, _)| p).collect();
        let active = self.root.join(format!("{safe_id}.jsonl"));
        if active.is_file() {
            paths.push(active);
        }

        let mut all = Vec::new();
        for path in paths {
            let Ok(file) = File::open(&path) else {
                continue;
            };
            for line in BufReader::new(file).lines().map_while(Result::ok) {
                let trimmed = line.trim();
                if trimmed.is_empty() {
                    continue;
                }
                if let Ok(ev) = serde_json::from_str::<SessionEvent>(trimmed) {
                    all.push(ev);
                }
            }
        }
        if limit > 0 && all.len() > limit {
            all.drain(0..(all.len() - limit));
        }
        all
    }

    /// 删除指定会话的所有主/滚动 JSONL 日志文件。
    pub fn delete_session(&self, session_id: &str) {
        let Some(safe_id) = sanitize_session_id(session_id) else {
            return;
        };
        if let Ok(mut seq_map) = self.inner.lock() {
            seq_map.remove(&safe_id);
            for (seg, _) in self.segments(&safe_id) {
                let _ = fs::remove_file(seg);
            }
            let active = self.root.join(format!("{safe_id}.jsonl"));
            let _ = fs::remove_file(active);
        }
    }

    fn rotate(&self, safe_id: &str, active: &Path) -> std::io::Result<()> {
        let next_idx = self
            .segments(safe_id)
            .into_iter()
            .map(|(_, n)| n)
            .max()
            .unwrap_or(0)
            + 1;
        let rotated = self.root.join(format!("{safe_id}.{next_idx}.jsonl"));
        fs::rename(active, rotated)
    }

    fn segments(&self, safe_id: &str) -> Vec<(PathBuf, u64)> {
        let prefix = format!("{safe_id}.");
        let Ok(rd) = fs::read_dir(&self.root) else {
            return Vec::new();
        };
        let mut out = Vec::new();
        for entry in rd.flatten() {
            let name = entry.file_name().to_string_lossy().to_string();
            if let Some(rest) = name.strip_prefix(&prefix) {
                if let Some(num_str) = rest.strip_suffix(".jsonl") {
                    if let Ok(n) = num_str.parse::<u64>() {
                        out.push((entry.path(), n));
                    }
                }
            }
        }
        out
    }

    fn last_seq(&self, safe_id: &str) -> i64 {
        let mut max_next = 0i64;
        for (p, _) in self.segments(safe_id) {
            max_next = max_next.max(last_seq_in_file(&p));
        }
        let active = self.root.join(format!("{safe_id}.jsonl"));
        if active.is_file() {
            max_next = max_next.max(last_seq_in_file(&active));
        }
        max_next
    }
}

fn last_seq_in_file(path: &Path) -> i64 {
    let Ok(mut file) = File::open(path) else {
        return 0;
    };
    let len = file.metadata().map(|m| m.len()).unwrap_or(0);
    if len == 0 {
        return 0;
    }
    let tail = len.min(TAIL_BYTES);
    if file.seek(SeekFrom::End(-(tail as i64))).is_err() {
        return 0;
    }
    let mut buf = Vec::with_capacity(tail as usize);
    if file.read_to_end(&mut buf).is_err() {
        return 0;
    }
    let text = String::from_utf8_lossy(&buf);
    for line in text.lines().rev() {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        if let Ok(ev) = serde_json::from_str::<SessionEvent>(trimmed) {
            return ev.seq + 1;
        }
    }
    0
}

fn sanitize_session_id(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty()
        || trimmed.contains('/')
        || trimmed.contains('\\')
        || trimmed.contains("..")
    {
        return None;
    }
    Some(trimmed.to_string())
}

fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}
