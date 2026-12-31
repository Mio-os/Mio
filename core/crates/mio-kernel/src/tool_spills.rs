//! 工具超长输出唯一入场外置膜与磁盘 LRU 留存（对齐 `docs/specs/agent-limits.md`）：
//! - 工具输出 `> 32,000` 字符落盘外置，内联留 `8,000` 头 + `16,000` 尾（尾多头少保报错堆栈）；
//! - 落盘目录受单会话 `32` 份与全局 `32 MiB` 双重磁盘 LRU 约束，超限自动淘汰最旧文件；
//! - 注册 `session_read_output`（`session` 组）供按 `spill_id` 分段或尾读回查完整原文。

use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{ToolAccess, ToolExecutionMode};
use mio_tools::{Tool, ToolCallContext, ToolResult};
use serde_json::{json, Map, Value};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use uuid::Uuid;

pub const SPILL_THRESHOLD_CHARS: usize = 32_000;
const SPILL_HEAD_CHARS: usize = 8_000;
const SPILL_TAIL_CHARS: usize = 16_000;
pub const SPILL_MAX_FILES_PER_SESSION: usize = 32;
pub const SPILL_MAX_TOTAL_BYTES: u64 = 32 * 1024 * 1024;
const DEFAULT_READ_LIMIT: usize = 8_000;
const MAX_READ_LIMIT: usize = 20_000;

#[derive(Clone)]
pub struct ToolOutputSpillStore {
    root: PathBuf,
    max_files_per_session: usize,
    max_total_bytes: u64,
    io_lock: Arc<Mutex<()>>,
}

impl ToolOutputSpillStore {
    pub fn open(data_dir: &Path) -> Self {
        Self::with_limits(
            data_dir.join("tool_spills"),
            SPILL_MAX_FILES_PER_SESSION,
            SPILL_MAX_TOTAL_BYTES,
        )
    }

    pub fn with_limits(root: PathBuf, max_files_per_session: usize, max_total_bytes: u64) -> Self {
        Self {
            root,
            max_files_per_session: max_files_per_session.max(1),
            max_total_bytes: max_total_bytes.max(1),
            io_lock: Arc::new(Mutex::new(())),
        }
    }

    /// 若文本超过阈值则落盘并返回 `(Some(spill_id), 截断提示正文)`；
    /// 若落盘磁盘写失败则仍返回 `(None, 首尾内联截断正文)` 防止数 MB 原文直接撑爆上下文；未超阈返回 `None`。
    pub fn maybe_spill(
        &self,
        session_id: &str,
        tool_name: &str,
        text: &str,
    ) -> Option<(Option<String>, String)> {
        let total_chars = text.chars().count();
        if total_chars <= SPILL_THRESHOLD_CHARS || session_id.trim().is_empty() {
            return None;
        }
        let head: String = text.chars().take(SPILL_HEAD_CHARS).collect();
        let tail: String = text
            .chars()
            .skip(total_chars.saturating_sub(SPILL_TAIL_CHARS))
            .collect();

        let spill_id = format!("sp_{}", &Uuid::new_v4().simple().to_string()[..12]);
        let dir = self.root.join(sanitize_seg(session_id));
        let write_ok = {
            let _guard = self.io_lock.lock().expect("spill io lock poisoned");
            match fs::create_dir_all(&dir)
                .and_then(|()| fs::write(dir.join(format!("{spill_id}.txt")), text.as_bytes()))
            {
                Ok(()) => {
                    self.evict_session(&dir);
                    self.evict_global();
                    true
                }
                Err(err) => {
                    tracing::warn!(
                        session_id = %session_id,
                        tool = %tool_name,
                        error = %err,
                        "工具输出外置落盘失败，已退回首尾内联截断保护上下文"
                    );
                    false
                }
            }
        };

        if write_ok {
            let notice = format!(
                "{head}\n\n... [工具 `{tool_name}` 输出共 {total_chars} 字符，已外置落盘 spill_id={spill_id}；可调用 `session_read_output(spill_id=\"{spill_id}\", offset=..., limit=...)` 分段回查完整原文] ...\n\n{tail}"
            );
            Some((Some(spill_id), notice))
        } else {
            let notice = format!(
                "{head}\n\n... [工具 `{tool_name}` 输出共 {total_chars} 字符，外置落盘失败已自动内联截断仅保留首尾] ...\n\n{tail}"
            );
            Some((None, notice))
        }
    }

    pub fn delete_session(&self, session_id: &str) {
        if session_id.trim().is_empty() {
            return;
        }
        let _guard = self.io_lock.lock().expect("spill io lock poisoned");
        let _ = fs::remove_dir_all(self.root.join(sanitize_seg(session_id)));
    }

    fn evict_session(&self, dir: &Path) {
        let Ok(rd) = fs::read_dir(dir) else { return };
        let mut files: Vec<(PathBuf, std::time::SystemTime)> = rd
            .flatten()
            .filter_map(|e| {
                let p = e.path();
                if !mio_model::path_has_ext_ignore_ascii_case(&p, "txt") {
                    return None;
                }
                let m = e.metadata().ok()?;
                if !m.is_file() {
                    return None;
                }
                Some((p, m.modified().unwrap_or(std::time::UNIX_EPOCH)))
            })
            .collect();
        if files.len() <= self.max_files_per_session {
            return;
        }
        files.sort_by_key(|(_, t)| *t);
        let excess = files.len() - self.max_files_per_session;
        for (p, _) in files.into_iter().take(excess) {
            let _ = fs::remove_file(p);
        }
    }

    fn evict_global(&self) {
        let Ok(dirs) = fs::read_dir(&self.root) else { return };
        let mut all: Vec<(PathBuf, u64, std::time::SystemTime)> = Vec::new();
        let mut total: u64 = 0;
        for entry in dirs.flatten() {
            let d = entry.path();
            if !d.is_dir() {
                continue;
            }
            if let Ok(files) = fs::read_dir(&d) {
                for f in files.flatten() {
                    let p = f.path();
                    if !mio_model::path_has_ext_ignore_ascii_case(&p, "txt") {
                        continue;
                    }
                    if let Ok(m) = f.metadata() {
                        if m.is_file() {
                            let len = m.len();
                            total = total.saturating_add(len);
                            all.push((p, len, m.modified().unwrap_or(std::time::UNIX_EPOCH)));
                        }
                    }
                }
            }
        }
        if total <= self.max_total_bytes {
            return;
        }
        all.sort_by_key(|(_, _, t)| *t);
        for (p, len, _) in all {
            if total <= self.max_total_bytes {
                break;
            }
            if fs::remove_file(p).is_ok() {
                total = total.saturating_sub(len);
            }
        }
    }

    pub fn read(
        &self,
        session_id: &str,
        spill_id: &str,
        offset_chars: usize,
        limit_chars: usize,
        tail_chars: Option<usize>,
    ) -> Option<SpillSlice> {
        let safe_sid = sanitize_seg(session_id);
        let safe_id = sanitize_seg(spill_id);
        let path = self.root.join(safe_sid).join(format!("{safe_id}.txt"));
        let max_bytes = self.max_total_bytes.max(16 * 1024 * 1024);
        let mut raw_bytes = Vec::new();
        {
            use std::io::Read;
            let file = fs::File::open(&path).ok()?;
            file.take(max_bytes + 1).read_to_end(&mut raw_bytes).ok()?;
        }
        if raw_bytes.len() as u64 > max_bytes {
            return None;
        }
        let raw = String::from_utf8(raw_bytes).ok()?;
        let total_chars = raw.chars().count();
        let total_lines = raw.lines().count();
        let (start, end) = if let Some(tail) = tail_chars.filter(|&v| v > 0) {
            let s = total_chars.saturating_sub(tail);
            (s, total_chars)
        } else {
            let s = offset_chars.min(total_chars);
            let e = s.saturating_add(limit_chars).min(total_chars);
            (s, e)
        };
        let start_byte = raw
            .char_indices()
            .nth(start)
            .map(|(idx, _)| idx)
            .unwrap_or(raw.len());
        let end_byte = raw
            .char_indices()
            .nth(end)
            .map(|(idx, _)| idx)
            .unwrap_or(raw.len());
        let content = raw[start_byte..end_byte].to_string();
        Some(SpillSlice {
            spill_id: spill_id.to_string(),
            offset_chars: start,
            returned_chars: end - start,
            total_chars,
            total_lines,
            has_more: end < total_chars,
            content,
        })
    }
}

pub struct SpillSlice {
    pub spill_id: String,
    pub offset_chars: usize,
    pub returned_chars: usize,
    pub total_chars: usize,
    pub total_lines: usize,
    pub has_more: bool,
    pub content: String,
}

fn sanitize_seg(raw: &str) -> String {
    raw.chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || c == '-' || c == '_' {
                c
            } else {
                '_'
            }
        })
        .collect()
}

pub(crate) struct ReadToolOutputTool {
    pub(crate) spills: ToolOutputSpillStore,
}

#[async_trait]
impl Tool for ReadToolOutputTool {
    fn name(&self) -> &str {
        "session_read_output"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn execution_mode(&self) -> ToolExecutionMode {
        ToolExecutionMode::Exclusive
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "按 spill_id 分段回查当前会话中因超长而被落盘外置的工具输出原文。支持 offset+limit 切片或 tail_chars 尾读。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "spill_id": { "type": "string", "description": "截断提示里返回的 spill_id" },
                    "offset": { "type": "integer", "description": "起始字符偏移（默认 0）" },
                    "limit": { "type": "integer", "description": "返回字符上限（1..20000，默认 8000）" },
                    "tail_chars": { "type": "integer", "description": "可选：直接读取末尾 N 字符（1..20000；设置后忽略 offset/limit）" }
                },
                "required": ["spill_id"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(spill_id) = args
            .get("spill_id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        else {
            return ToolResult::err("❌ 缺少参数 spill_id。");
        };
        let offset = args.get("offset").and_then(Value::as_u64).unwrap_or(0) as usize;
        let limit = mio_tools::opt_positive_usize(args, "limit")
            .unwrap_or(DEFAULT_READ_LIMIT)
            .clamp(1, MAX_READ_LIMIT);
        let tail = mio_tools::opt_positive_usize(args, "tail_chars")
            .map(|v| v.clamp(1, MAX_READ_LIMIT));

        let Some(slice) = self
            .spills
            .read(&ctx.session_id, spill_id, offset, limit, tail)
        else {
            return ToolResult::err(format!(
                "❌ 未找到当前会话下的工具输出记录 '{spill_id}'（可能已被清理或不属于当前会话）。"
            ));
        };
        let end = slice.offset_chars + slice.returned_chars;
        let more = if slice.has_more {
            format!(" | next_offset={end}")
        } else {
            String::new()
        };
        ToolResult::ok(format!(
            "[spill_id={} | chars {}..{} / {} | lines={}{}]\n{}",
            slice.spill_id,
            slice.offset_chars,
            end,
            slice.total_chars,
            slice.total_lines,
            more,
            slice.content
        ))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn spill_uses_32k_threshold_tail_heavy_and_enforces_lru() {
        let root = std::env::temp_dir().join(format!("mio-spill-lru-{}", Uuid::new_v4()));
        let store = ToolOutputSpillStore::with_limits(root.clone(), 2, 120_000);
        // 32_000 字符边界以内不外置
        assert!(store.maybe_spill("s1", "shell", &"a".repeat(32_000)).is_none());

        let payload = format!(
            "{}MIDDLE_NEEDLE{}",
            "H".repeat(8_500),
            "T".repeat(24_000)
        );
        let (id1_opt, notice1) = store.maybe_spill("s1", "shell", &payload).expect("should spill");
        let id1 = id1_opt.expect("spill file written");
        assert!(notice1.starts_with(&"H".repeat(8_000)));
        assert!(notice1.ends_with(&"T".repeat(16_000)));
        assert!(!notice1.contains("MIDDLE_NEEDLE"));

        let slice = store.read("s1", &id1, 8_500, 32, None).expect("readable");
        assert!(slice.content.starts_with("MIDDLE_NEEDLE"));

        // 写满 3 份，按每会话最多 2 份淘汰最旧文件
        std::thread::sleep(std::time::Duration::from_millis(20));
        let (_id2, _) = store.maybe_spill("s1", "shell", &payload).unwrap();
        std::thread::sleep(std::time::Duration::from_millis(20));
        let (_id3, _) = store.maybe_spill("s1", "shell", &payload).unwrap();
        let remaining = fs::read_dir(root.join("s1")).unwrap().count();
        assert_eq!(remaining, 2, "per-session LRU cap must evict oldest");

        // 跨会话写超出 120KB 全局预算后，总字节数必须回到上限以内
        std::thread::sleep(std::time::Duration::from_millis(20));
        let _ = store.maybe_spill("s2", "shell", &payload).unwrap();
        std::thread::sleep(std::time::Duration::from_millis(20));
        let _ = store.maybe_spill("s3", "shell", &payload).unwrap();
        let total_bytes: u64 = ["s1", "s2", "s3"]
            .iter()
            .filter_map(|s| fs::read_dir(root.join(s)).ok())
            .flatten()
            .flatten()
            .filter_map(|e| e.metadata().ok().map(|m| m.len()))
            .sum();
        assert!(total_bytes <= 120_000, "global LRU cap exceeded: {total_bytes}");
        let _ = fs::remove_dir_all(&root);
    }

    #[tokio::test]
    async fn read_tool_output_tail_chars_zero_falls_back_to_forward_offset_read() {
        let root = std::env::temp_dir().join(format!("mio-spill-tail0-{}", Uuid::new_v4()));
        let store = ToolOutputSpillStore::open(&root);
        let payload = format!("HEADER_START_1234567890{}TAIL_END", "x".repeat(33_000));
        let (spill_id_opt, _) = store.maybe_spill("s1", "shell", &payload).expect("should spill");
        let spill_id = spill_id_opt.expect("spill file written");

        // 直接调用 store.read(..., Some(0)) 应视同未开启尾读，从 offset=0 顺序读取
        let slice = store.read("s1", &spill_id, 0, 23, Some(0)).expect("readable");
        assert_eq!(slice.offset_chars, 0);
        assert_eq!(slice.content, "HEADER_START_1234567890");

        // 经工具入口传 tail_chars=0 也必须按正向 offset=0, limit=23 返回头部，而非返回末尾 1 字符
        let tool = ReadToolOutputTool { spills: store };
        let args = json!({
            "spill_id": spill_id,
            "offset": 0,
            "limit": 23,
            "tail_chars": 0
        });
        let ctx = ToolCallContext {
            session_id: "s1".into(),
            ..ToolCallContext::default()
        };
        let res = tool.invoke(args.as_object().unwrap(), &ctx).await;
        assert!(!res.is_error, "unexpected error: {}", res.text);
        assert!(res.text.contains("chars 0..23"), "got: {}", res.text);
        assert!(res.text.contains("HEADER_START_1234567890"), "got: {}", res.text);
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn read_saturates_overflowing_limit_and_slices_multibyte_utf8() {
        let root = std::env::temp_dir().join(format!("mio-spill-utf8-{}", Uuid::new_v4()));
        let store = ToolOutputSpillStore::open(&root);
        let payload = format!("甲乙🚀丙丁{}", "z".repeat(33_000));
        let (spill_id_opt, _) = store.maybe_spill("s1", "shell", &payload).expect("should spill");
        let spill_id = spill_id_opt.expect("spill file written");

        let slice = store
            .read("s1", &spill_id, 1, 3, None)
            .expect("multibyte slice");
        assert_eq!(slice.content, "乙🚀丙");

        let saturated = store
            .read("s1", &spill_id, 2, usize::MAX, None)
            .expect("overflowing limit must saturate");
        assert!(saturated.content.starts_with("🚀丙丁"));
        assert!(!saturated.has_more);
        let _ = fs::remove_dir_all(&root);
    }
}
