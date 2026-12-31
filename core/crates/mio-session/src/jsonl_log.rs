use mio_model::SessionEvent;
use serde_json::Value;
use std::collections::{HashMap, VecDeque};
use std::fs::{self, File, OpenOptions};
use std::io::{BufRead, BufReader, Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};

const DEFAULT_MAX_BYTES: u64 = 16 * 1024 * 1024;
const MAX_ROTATED_SEGMENTS: usize = 5;
const TAIL_BYTES: u64 = 64 * 1024;
pub(crate) const MAX_LOG_LINE_BYTES: usize = 4 * 1024 * 1024;

/// 有界读取一行 JSONL 字节（不含 OOM 风险）：
/// 返回 `Ok(None)` 表示 EOF；`Ok(Some((total_bytes, truncated)))` 给出该行在文件中占用的精确字节数
/// （含换行符），当行长超过 `max_bytes` 时零分配跳过剩余字节直至 `\n`，保证后续行 `offset` 依然精确。
pub(crate) fn read_jsonl_line_bounded<R: BufRead>(
    reader: &mut R,
    buf: &mut Vec<u8>,
    max_bytes: usize,
) -> std::io::Result<Option<(usize, bool)>> {
    buf.clear();
    let mut total = 0usize;
    let mut truncated = false;
    loop {
        let available = reader.fill_buf()?;
        if available.is_empty() {
            return if total == 0 {
                Ok(None)
            } else {
                Ok(Some((total, truncated)))
            };
        }
        let (consume, found_nl) = match available.iter().position(|&b| b == b'\n') {
            Some(pos) => (pos + 1, true),
            None => (available.len(), false),
        };
        if !truncated {
            let remaining = max_bytes.saturating_sub(buf.len());
            if consume <= remaining {
                buf.extend_from_slice(&available[..consume]);
            } else {
                buf.clear();
                truncated = true;
            }
        }
        reader.consume(consume);
        total = total.saturating_add(consume);
        if found_nl {
            return Ok(Some((total, truncated)));
        }
    }
}

#[derive(Default)]
struct SessionLogEntry {
    seq: Option<i64>,
    generation: u64,
    in_flight: usize,
}

/// Append-only 会话轨迹 JSONL 账本：支持重启续号、16MB 自动滚动分片（不重置 seq）、安全尾读与删会话代际防重建。
#[derive(Clone)]
pub struct JsonlSessionLog {
    root: PathBuf,
    max_bytes: u64,
    inner: Arc<Mutex<HashMap<String, SessionLogEntry>>>,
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
        let mut map = self.inner.lock().ok()?;
        let entry = map.entry(safe_id.clone()).or_default();
        self.append_locked(&safe_id, session_id, event_type, payload, entry)
    }

    fn append_locked(
        &self,
        safe_id: &str,
        session_id: &str,
        event_type: &str,
        payload: Value,
        entry: &mut SessionLogEntry,
    ) -> Option<SessionEvent> {
        let next_seq = entry.seq.get_or_insert_with(|| self.last_seq(safe_id));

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
            let _ = self.rotate(safe_id, &active);
        }
        Some(event)
    }

    /// 后台非阻塞追加（供 `ChatTurnRunner` 热路径使用，零延迟不拖慢流式生成）；
    /// 入队前采样会话代际号，若阻塞任务落地前已触发 `delete_session` 则自动放弃写入，杜绝幽灵重建 `.jsonl`。
    pub fn append_async(&self, session_id: String, event_type: String, payload: Value) {
        let Some(safe_id) = sanitize_session_id(&session_id) else {
            return;
        };
        let captured_gen = {
            let Ok(mut map) = self.inner.lock() else {
                return;
            };
            let entry = map.entry(safe_id.clone()).or_default();
            entry.in_flight += 1;
            entry.generation
        };
        let this = self.clone();
        tokio::task::spawn_blocking(move || {
            let Ok(mut map) = this.inner.lock() else {
                return;
            };
            let should_remove = if let Some(entry) = map.get_mut(&safe_id) {
                if entry.generation == captured_gen {
                    let _ = this.append_locked(&safe_id, &session_id, &event_type, payload, entry);
                }
                entry.in_flight = entry.in_flight.saturating_sub(1);
                entry.in_flight == 0 && entry.seq.is_none()
            } else {
                false
            };
            if should_remove {
                map.remove(&safe_id);
            }
        });
    }

    /// 读取某会话最近 `limit` 条轨迹事件（按时间正序返回）。
    pub fn read_tail(&self, session_id: &str, limit: usize) -> Vec<SessionEvent> {
        let Some(safe_id) = sanitize_session_id(session_id) else {
            return Vec::new();
        };
        if limit == 0 {
            return Vec::new();
        }
        let mut files = self.segments(&safe_id);
        files.sort_by_key(|(_, n)| *n);
        let mut paths: Vec<PathBuf> = files.into_iter().map(|(p, _)| p).collect();
        let active = self.root.join(format!("{safe_id}.jsonl"));
        if active.is_file() {
            paths.push(active);
        }

        let mut ring = VecDeque::with_capacity(limit.min(4096));
        let mut line_buf = Vec::new();
        for path in paths {
            let Ok(file) = File::open(&path) else {
                continue;
            };
            let mut reader = BufReader::new(file);
            while let Ok(Some((_, truncated))) =
                read_jsonl_line_bounded(&mut reader, &mut line_buf, MAX_LOG_LINE_BYTES)
            {
                if truncated {
                    continue;
                }
                let Ok(text) = std::str::from_utf8(&line_buf) else {
                    continue;
                };
                let trimmed = text.trim();
                if trimmed.is_empty() {
                    continue;
                }
                if let Ok(ev) = serde_json::from_str::<SessionEvent>(trimmed) {
                    if ring.len() == limit {
                        ring.pop_front();
                    }
                    ring.push_back(ev);
                }
            }
        }
        ring.into_iter().collect()
    }

    /// 读取带分段与字节偏移索引的会话事件（对齐 JVM `SessionLogStore.observe` / `pageBefore` / `detail`）。
    pub fn read_indexed(&self, session_id: &str) -> Vec<mio_model::IndexedSessionEventDto> {
        let Some(safe_id) = sanitize_session_id(session_id) else {
            return Vec::new();
        };
        let mut files = self.segments(&safe_id);
        files.sort_by_key(|(_, n)| *n);
        let mut ordered: Vec<(PathBuf, i32)> = files
            .into_iter()
            .map(|(p, n)| (p, n as i32))
            .collect();
        let active = self.root.join(format!("{safe_id}.jsonl"));
        if active.is_file() {
            ordered.push((active, 0));
        }

        let mut out = Vec::new();
        let mut line_buf = Vec::new();
        for (path, segment) in ordered {
            let Ok(file) = File::open(&path) else {
                continue;
            };
            let mut reader = BufReader::new(file);
            let mut offset = 0i64;
            while let Ok(Some((read_bytes, truncated))) =
                read_jsonl_line_bounded(&mut reader, &mut line_buf, MAX_LOG_LINE_BYTES)
            {
                if !truncated {
                    if let Ok(text) = std::str::from_utf8(&line_buf) {
                        let trimmed = text.trim();
                        if !trimmed.is_empty() {
                            if let Ok(event) = serde_json::from_str::<SessionEvent>(trimmed) {
                                out.push(mio_model::IndexedSessionEventDto {
                                    event,
                                    segment,
                                    offset,
                                    bytes: read_bytes.min(i32::MAX as usize) as i32,
                                });
                            }
                        }
                    }
                }
                offset = offset.saturating_add(read_bytes as i64);
            }
        }
        out
    }

    /// 按游标向前翻页读取会话轨迹事件。
    pub fn page_before(
        &self,
        session_id: &str,
        before: Option<&mio_model::IndexedSessionEventDto>,
        limit: usize,
    ) -> Vec<mio_model::IndexedSessionEventDto> {
        let all = self.read_indexed(session_id);
        let filtered: Vec<_> = match before {
            Some(cursor) => all
                .into_iter()
                .filter(|item| item.event.seq < cursor.event.seq)
                .collect(),
            None => all,
        };
        if limit == 0 {
            return Vec::new();
        }
        if filtered.len() > limit {
            filtered[filtered.len() - limit..].to_vec()
        } else {
            filtered
        }
    }

    /// 按 `(segment, offset, bytes)` 精确读取单条完整会话事件详情（校验长度上限与 `seq` 一致性，找不到或轮转漂移时按 `seq` 兜底定位）。
    pub fn read_detail(
        &self,
        session_id: &str,
        entry: &mio_model::IndexedSessionEventDto,
    ) -> Option<SessionEvent> {
        let safe_id = sanitize_session_id(session_id)?;
        if let Some(ev) = self.read_detail_at_offset(&safe_id, entry) {
            return Some(ev);
        }
        self.read_indexed(session_id)
            .into_iter()
            .find(|e| e.event.seq == entry.event.seq)
            .map(|e| e.event)
    }

    fn read_detail_at_offset(
        &self,
        safe_id: &str,
        entry: &mio_model::IndexedSessionEventDto,
    ) -> Option<SessionEvent> {
        const MAX_DETAIL_BYTES: u64 = 4 * 1024 * 1024;
        if entry.segment < 0 || entry.bytes <= 0 || entry.offset < 0 {
            return None;
        }
        let wanted = entry.bytes as u64;
        let offset = entry.offset as u64;
        if wanted > MAX_DETAIL_BYTES {
            return None;
        }
        let path = if entry.segment == 0 {
            self.root.join(format!("{safe_id}.jsonl"))
        } else {
            self.root.join(format!("{safe_id}.{}.jsonl", entry.segment))
        };
        let mut file = File::open(&path).ok()?;
        let file_len = file.metadata().ok()?.len();
        if !offset.checked_add(wanted).is_some_and(|end| end <= file_len) {
            return None;
        }
        file.seek(SeekFrom::Start(offset)).ok()?;
        let mut buf = vec![0u8; wanted as usize];
        file.read_exact(&mut buf).ok()?;
        let text = std::str::from_utf8(&buf).ok()?;
        let ev = serde_json::from_str::<SessionEvent>(text.trim()).ok()?;
        (ev.seq == entry.event.seq).then_some(ev)
    }

    /// 删除指定会话的所有主/滚动 JSONL 日志文件，并推进代际号使更早入队的异步追加自动失效。
    pub fn delete_session(&self, session_id: &str) {
        let Some(safe_id) = sanitize_session_id(session_id) else {
            return;
        };
        if let Ok(mut map) = self.inner.lock() {
            if let Some(entry) = map.get_mut(&safe_id) {
                entry.seq = None;
                entry.generation = entry.generation.wrapping_add(1);
                if entry.in_flight == 0 {
                    map.remove(&safe_id);
                }
            }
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
        fs::rename(active, rotated)?;
        // 仅保留最新 5 个归档分片，防止超长会话 JSONL 无限写爆磁盘
        let mut segs = self.segments(safe_id);
        if segs.len() > MAX_ROTATED_SEGMENTS {
            segs.sort_by_key(|(_, n)| *n);
            let drop_n = segs.len() - MAX_ROTATED_SEGMENTS;
            for (p, _) in segs.into_iter().take(drop_n) {
                let _ = fs::remove_file(p);
            }
        }
        Ok(())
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

pub(crate) fn sanitize_session_id(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty()
        || trimmed == "."
        || trimmed == ".."
        || trimmed.contains('/')
        || trimmed.contains('\\')
        || trimmed.contains("..")
        || trimmed.contains(':')
        || trimmed.contains('.')
        || trimmed.contains('\0')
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

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;

    #[test]
    fn bounded_jsonl_reader_skips_oversized_line_and_preserves_subsequent_offsets() {
        let dir = std::env::temp_dir().join(format!(
            "mio_jsonl_bounded_{}",
            SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        let log = JsonlSessionLog::open(&dir);
        let ev1 = log
            .append("s-bound", "turn/start", serde_json::json!({"i": 1}))
            .expect("ev1");
        // 手动注入一条超过 MAX_LOG_LINE_BYTES 的超大损坏行（5 MiB）
        let active = dir.join("s-bound.jsonl");
        {
            let mut f = OpenOptions::new().append(true).open(&active).unwrap();
            let giant = vec![b'x'; MAX_LOG_LINE_BYTES + 128];
            f.write_all(&giant).unwrap();
            f.write_all(b"\n").unwrap();
        }
        let ev2 = log
            .append("s-bound", "turn/end", serde_json::json!({"i": 2}))
            .expect("ev2");

        let indexed = log.read_indexed("s-bound");
        assert_eq!(indexed.len(), 2);
        assert_eq!(indexed[0].event.seq, ev1.seq);
        assert_eq!(indexed[1].event.seq, ev2.seq);
        // 校验后续行字节偏移精确，read_detail 可直接按 offset 命中
        let detail = log.read_detail("s-bound", &indexed[1]).expect("detail");
        assert_eq!(detail.seq, ev2.seq);
        assert_eq!(detail.event_type, "turn/end");

        let tail = log.read_tail("s-bound", 1);
        assert_eq!(tail.len(), 1);
        assert_eq!(tail[0].seq, ev2.seq);

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn read_jsonl_line_bounded_tracks_exact_bytes_when_truncated() {
        let data = b"1234567890\nabc\n";
        let mut cursor = Cursor::new(&data[..]);
        let mut buf = Vec::new();
        let (n1, trunc1) = read_jsonl_line_bounded(&mut cursor, &mut buf, 5)
            .unwrap()
            .unwrap();
        assert_eq!(n1, 11);
        assert!(trunc1);
        assert!(buf.is_empty());

        let (n2, trunc2) = read_jsonl_line_bounded(&mut cursor, &mut buf, 5)
            .unwrap()
            .unwrap();
        assert_eq!(n2, 4);
        assert!(!trunc2);
        assert_eq!(&buf, b"abc\n");
        assert!(read_jsonl_line_bounded(&mut cursor, &mut buf, 5)
            .unwrap()
            .is_none());
    }
}
