//! 无损上下文视图与工具超长输出外置回查（1:1 对齐 JVM `ContextViewTools.kt` & `ReadToolOutputTool.kt`）：
//! - `ContextViewStore`：按会话维护 `hidden_ids` / `pinned_ids` / `collapsed_spans` / `revision`，组装提示词前无损投影；
//! - `ToolOutputSpillStore`：单次工具输出超 16,000 字符自动落盘并返回首尾摘要 + `spill_id`；
//! - `context_view` 组：`context_manage`、`context_export_file`；`session` 组：`read_tool_output`。

use async_trait::async_trait;
use mio_db::MioDb;
use mio_llm::ToolDefinition;
use mio_model::{ChatMessage, ChatMessagePart, ChatRole, ToolAccess};
use mio_prompt::ChainWindow;
use mio_tools::{resolve_safe_path, Tool, ToolCallContext, ToolRegistry, ToolResult};
use serde_json::{json, Map, Value};
use std::collections::{BTreeMap, BTreeSet, HashMap, HashSet};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use uuid::Uuid;

pub const SPILL_THRESHOLD_CHARS: usize = 16_000;
const SPILL_HEAD_CHARS: usize = 4_000;
const SPILL_TAIL_CHARS: usize = 2_000;
const DEFAULT_READ_LIMIT: usize = 8_000;
const MAX_READ_LIMIT: usize = 20_000;
const MAX_EXPORT_BYTES: usize = 4 * 1024 * 1024;

// ── ContextViewStore ──────────────────────────────────────────────────────────

#[derive(Debug, Clone)]
pub struct ContextCollapseSpan {
    pub from_message_id: String,
    pub to_message_id: String,
    pub summary: String,
}

#[derive(Debug, Clone, Default)]
pub struct ContextViewState {
    pub hidden_ids: BTreeSet<String>,
    pub pinned_ids: BTreeSet<String>,
    pub collapsed_spans: Vec<ContextCollapseSpan>,
    /// 预压缩阶段无损裁剪的旧工具输出：键为 `"{message_id}:{part_index}"`，值为简短占位摘要。
    pub pruned_tool_outputs: BTreeMap<String, String>,
    pub revision: u64,
}

#[derive(Clone, Default)]
pub struct ContextViewStore {
    by_session: Arc<Mutex<HashMap<String, ContextViewState>>>,
}

impl ContextViewStore {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn get(&self, session_id: &str) -> ContextViewState {
        self.by_session
            .lock()
            .expect("context view lock poisoned")
            .get(session_id)
            .cloned()
            .unwrap_or_default()
    }

    pub fn update<F>(&self, session_id: &str, f: F) -> ContextViewState
    where
        F: FnOnce(&mut ContextViewState),
    {
        let mut guard = self.by_session.lock().expect("context view lock poisoned");
        let entry = guard.entry(session_id.to_string()).or_default();
        f(entry);
        entry.revision = entry.revision.saturating_add(1);
        entry.clone()
    }

    pub fn clear_session(&self, session_id: &str) {
        if let Ok(mut guard) = self.by_session.lock() {
            guard.remove(session_id);
        }
    }

    /// 无损投影：在发往 LLM 前应用隐藏、折叠段与预压缩裁剪，绝不篡改 `mio.db` 原始消息树。
    pub fn project(&self, session_id: &str, messages: &[ChatMessage]) -> Vec<ChatMessage> {
        let view = self.get(session_id);
        if view.hidden_ids.is_empty()
            && view.collapsed_spans.is_empty()
            && view.pruned_tool_outputs.is_empty()
        {
            return messages.to_vec();
        }
        let idx_by_id: HashMap<&str, usize> = messages
            .iter()
            .enumerate()
            .map(|(i, m)| (m.id.as_str(), i))
            .collect();
        let mut span_starts: HashMap<usize, (usize, &str)> = HashMap::new();
        for span in &view.collapsed_spans {
            if let (Some(&s), Some(&e)) = (
                idx_by_id.get(span.from_message_id.as_str()),
                idx_by_id.get(span.to_message_id.as_str()),
            ) {
                if s <= e {
                    span_starts.insert(s, (e, span.summary.as_str()));
                }
            }
        }
        let mut out = Vec::with_capacity(messages.len());
        let mut i = 0usize;
        while i < messages.len() {
            if let Some(&(end_idx, summary)) = span_starts.get(&i) {
                let mut folded = messages[i].clone();
                folded.role = ChatRole::Assistant;
                folded.parts = vec![ChatMessagePart::Text {
                    content: format!("[已折叠 {} 条历史消息摘要] {summary}", end_idx - i + 1),
                }];
                out.push(folded);
                i = end_idx + 1;
                continue;
            }
            let msg = &messages[i];
            if view.pinned_ids.contains(&msg.id) || !view.hidden_ids.contains(&msg.id) {
                let mut cloned = msg.clone();
                if !view.pruned_tool_outputs.is_empty() && !view.pinned_ids.contains(&msg.id) {
                    for (pidx, part) in cloned.parts.iter_mut().enumerate() {
                        if let ChatMessagePart::Tool { content, .. } = part {
                            let key = format!("{}:{pidx}", cloned.id);
                            if let Some(replacement) = view.pruned_tool_outputs.get(&key) {
                                *content = replacement.clone();
                            }
                        }
                    }
                }
                out.push(cloned);
            }
            i += 1;
        }
        out
    }
}

// ── ToolOutputSpillStore ──────────────────────────────────────────────────────

#[derive(Clone)]
pub struct ToolOutputSpillStore {
    root: PathBuf,
}

impl ToolOutputSpillStore {
    pub fn open(data_dir: &Path) -> Self {
        Self {
            root: data_dir.join("tool_spills"),
        }
    }

    /// 若文本超过阈值则落盘并返回 `(spill_id, 截断提示正文)`；未超阈返回 `None`。
    pub fn maybe_spill(&self, session_id: &str, tool_name: &str, text: &str) -> Option<(String, String)> {
        let total_chars = text.chars().count();
        if total_chars <= SPILL_THRESHOLD_CHARS || session_id.trim().is_empty() {
            return None;
        }
        let spill_id = format!("sp_{}", &Uuid::new_v4().simple().to_string()[..12]);
        let dir = self.root.join(sanitize_seg(session_id));
        fs::create_dir_all(&dir).ok()?;
        fs::write(dir.join(format!("{spill_id}.txt")), text.as_bytes()).ok()?;

        let head: String = text.chars().take(SPILL_HEAD_CHARS).collect();
        let tail: String = text
            .chars()
            .skip(total_chars.saturating_sub(SPILL_TAIL_CHARS))
            .collect();
        let notice = format!(
            "{head}\n\n... [工具 `{tool_name}` 输出共 {total_chars} 字符，已外置落盘 spill_id={spill_id}；可调用 `read_tool_output(spill_id=\"{spill_id}\", offset=..., limit=...)` 分段回查完整原文] ...\n\n{tail}"
        );
        Some((spill_id, notice))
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
        let raw = fs::read_to_string(path).ok()?;
        let chars: Vec<char> = raw.chars().collect();
        let total_chars = chars.len();
        let total_lines = raw.lines().count();
        let (start, end) = if let Some(tail) = tail_chars {
            let s = total_chars.saturating_sub(tail);
            (s, total_chars)
        } else {
            let s = offset_chars.min(total_chars);
            let e = (s + limit_chars).min(total_chars);
            (s, e)
        };
        let content: String = chars[start..end].iter().collect();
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

pub fn register_context_view_and_spill_tools(
    registry: &mut ToolRegistry,
    db: MioDb,
    views: ContextViewStore,
    spills: ToolOutputSpillStore,
) {
    registry.register(Arc::new(ReadToolOutputTool { spills }));
    registry.register(Arc::new(ContextManageTool {
        db: db.clone(),
        views,
    }));
    registry.register(Arc::new(ContextExportFileTool { db }));
}

// ── read_tool_output（session 组）─────────────────────────────────────────────

struct ReadToolOutputTool {
    spills: ToolOutputSpillStore,
}

#[async_trait]
impl Tool for ReadToolOutputTool {
    fn name(&self) -> &str {
        "read_tool_output"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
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
        let limit = args
            .get("limit")
            .and_then(Value::as_u64)
            .unwrap_or(DEFAULT_READ_LIMIT as u64)
            .clamp(1, MAX_READ_LIMIT as u64) as usize;
        let tail = args
            .get("tail_chars")
            .and_then(Value::as_u64)
            .map(|v| v.clamp(1, MAX_READ_LIMIT as u64) as usize);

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

// ── context_manage（context_view 组）──────────────────────────────────────────

struct ContextManageTool {
    db: MioDb,
    views: ContextViewStore,
}

#[async_trait]
impl Tool for ContextManageTool {
    fn name(&self) -> &str {
        "context_manage"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "无损查看或操控当前会话上下文视图（不改聊天记录，随时可还原）：支持 list / hide / collapse / pin / restore / read_message。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "action": {
                        "type": "string",
                        "enum": ["list", "hide", "collapse", "pin", "restore", "read_message"],
                        "description": "操作类型"
                    },
                    "message_ids": { "type": "array", "items": { "type": "string" } },
                    "message_id": { "type": "string" },
                    "from_message_id": { "type": "string" },
                    "to_message_id": { "type": "string" },
                    "summary": { "type": "string" },
                    "block_index": { "type": "integer" },
                    "start_line": { "type": "integer" },
                    "end_line": { "type": "integer" }
                },
                "required": ["action"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if ctx.session_id.trim().is_empty() {
            return ToolResult::err("缺少会话 ID，无法操作上下文视图。");
        }
        let action = args
            .get("action")
            .and_then(Value::as_str)
            .unwrap_or("")
            .trim()
            .to_ascii_lowercase();
        let sid = ctx.session_id.clone();

        let str_list = |key: &str| -> Vec<String> {
            args.get(key)
                .and_then(Value::as_array)
                .map(|a| {
                    a.iter()
                        .filter_map(|v| v.as_str().map(str::trim).filter(|s| !s.is_empty()))
                        .map(ToOwned::to_owned)
                        .collect()
                })
                .unwrap_or_default()
        };

        match action.as_str() {
            "list" => {
                let msgs = load_window(&self.db, &sid).await;
                if msgs.is_empty() {
                    return ToolResult::ok("当前上下文窗口暂无消息。");
                }
                let view = self.views.get(&sid);
                let collapsed = collapsed_id_set(&msgs, &view);
                let mut out = format!(
                    "当前窗口共 {} 条消息（revision={}，隐藏={}，折叠段={}，钉选={}）：\n",
                    msgs.len(),
                    view.revision,
                    view.hidden_ids.len(),
                    view.collapsed_spans.len(),
                    view.pinned_ids.len()
                );
                for (idx, msg) in msgs.iter().enumerate() {
                    let raw = plain_text_of(msg);
                    let blocks = extract_code_blocks(&raw).len();
                    let status = if view.pinned_ids.contains(&msg.id) {
                        "pinned"
                    } else if collapsed.contains(&msg.id) {
                        "collapsed"
                    } else if view.hidden_ids.contains(&msg.id) {
                        "hidden"
                    } else {
                        "visible"
                    };
                    let preview: String = raw.replace('\n', " ").trim().chars().take(60).collect();
                    out.push_str(&format!(
                        "{}. id={} | role={:?} | chars={} | code_blocks={} | status={} | {}\n",
                        idx + 1,
                        msg.id,
                        msg.role,
                        raw.chars().count(),
                        blocks,
                        status,
                        preview
                    ));
                }
                ToolResult::ok(out.trim_end().to_string())
            }
            "hide" => {
                let ids = str_list("message_ids");
                if ids.is_empty() {
                    return ToolResult::err("请提供要隐藏的 message_ids。");
                }
                let next = self.views.update(&sid, |cur| {
                    for id in ids {
                        if !cur.pinned_ids.contains(&id) {
                            cur.hidden_ids.insert(id);
                        }
                    }
                });
                ToolResult::ok(format!(
                    "已更新无损隐藏列表（当前隐藏 {} 条，钉选消息自动豁免，revision={}）。",
                    next.hidden_ids.len(),
                    next.revision
                ))
            }
            "pin" => {
                let ids = str_list("message_ids");
                if ids.is_empty() {
                    return ToolResult::err("请提供要钉选的 message_ids。");
                }
                let next = self.views.update(&sid, |cur| {
                    for id in ids {
                        cur.hidden_ids.remove(&id);
                        cur.pinned_ids.insert(id);
                    }
                });
                ToolResult::ok(format!(
                    "已更新钉选列表（当前钉选 {} 条，revision={}）。",
                    next.pinned_ids.len(),
                    next.revision
                ))
            }
            "collapse" => {
                let from_id = args.get("from_message_id").and_then(Value::as_str).unwrap_or("").trim();
                let to_id = args.get("to_message_id").and_then(Value::as_str).unwrap_or("").trim();
                let summary = args.get("summary").and_then(Value::as_str).unwrap_or("").trim();
                if from_id.is_empty() || to_id.is_empty() || summary.is_empty() {
                    return ToolResult::err("collapse 需要提供 from_message_id、to_message_id 和 summary。");
                }
                let msgs = load_window(&self.db, &sid).await;
                let fi = msgs.iter().position(|m| m.id == from_id);
                let ti = msgs.iter().position(|m| m.id == to_id);
                let (Some(s), Some(e)) = (fi, ti) else {
                    return ToolResult::err(format!("折叠起止消息 ID 无效：{from_id} .. {to_id}。"));
                };
                if s > e {
                    return ToolResult::err("折叠起始消息晚于结束消息。");
                }
                let next = self.views.update(&sid, |cur| {
                    cur.collapsed_spans.push(ContextCollapseSpan {
                        from_message_id: from_id.to_string(),
                        to_message_id: to_id.to_string(),
                        summary: summary.to_string(),
                    });
                });
                ToolResult::ok(format!(
                    "已无损折叠 {} 条消息（{}..{}，revision={}）。",
                    e - s + 1,
                    from_id,
                    to_id,
                    next.revision
                ))
            }
            "restore" => {
                let ids = str_list("message_ids");
                let next = self.views.update(&sid, |cur| {
                    if ids.is_empty() {
                        cur.hidden_ids.clear();
                        cur.collapsed_spans.clear();
                    } else {
                        for id in &ids {
                            cur.hidden_ids.remove(id);
                            cur.pinned_ids.remove(id);
                        }
                        cur.collapsed_spans.retain(|sp| {
                            !ids.contains(&sp.from_message_id) && !ids.contains(&sp.to_message_id)
                        });
                    }
                });
                ToolResult::ok(format!(
                    "已恢复上下文视图（剩余隐藏={}，折叠段={}，revision={}）。",
                    next.hidden_ids.len(),
                    next.collapsed_spans.len(),
                    next.revision
                ))
            }
            "read_message" => {
                let Some(mid) = args.get("message_id").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty()) else {
                    return ToolResult::err("read_message 需要提供 message_id。");
                };
                let msgs = load_all(&self.db, &sid).await;
                let Some(msg) = msgs.iter().find(|m| m.id == mid) else {
                    return ToolResult::err(format!("未找到消息：{mid}。"));
                };
                match extract_selected_content(&plain_text_of(msg), args) {
                    Some(text) => ToolResult::ok(text),
                    None => ToolResult::err(format!("消息 {mid} 中不存在指定编号的 Markdown 代码块。")),
                }
            }
            _ => ToolResult::err(format!(
                "不支持的 action：{action}。可选：list / hide / collapse / pin / restore / read_message。"
            )),
        }
    }
}

// ── context_export_file（context_view 组）─────────────────────────────────────

struct ContextExportFileTool {
    db: MioDb,
}

#[async_trait]
impl Tool for ContextExportFileTool {
    fn name(&self) -> &str {
        "context_export_file"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "直接从本会话历史消息中提取原文、指定编号的 Markdown 代码块（block_index，1-based）或行区间，零重吐写入工作区文件。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "message_id": { "type": "string", "description": "历史消息 ID" },
                    "target_path": { "type": "string", "description": "工作区相对目标路径" },
                    "block_index": { "type": "integer", "description": "可选：第几个 Markdown 代码块（1-based）" },
                    "start_line": { "type": "integer", "description": "可选：起始行号（1-based）" },
                    "end_line": { "type": "integer", "description": "可选：结束行号（1-based，含）" }
                },
                "required": ["message_id", "target_path"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(mid) = args.get("message_id").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty()) else {
            return ToolResult::err("需要提供有效的 message_id。");
        };
        let Some(target) = args.get("target_path").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty()) else {
            return ToolResult::err("需要提供有效的 target_path。");
        };
        let dest = match resolve_safe_path(&ctx.workspace_root, target) {
            Ok(p) => p,
            Err(e) => return ToolResult::err(e),
        };
        let msgs = load_all(&self.db, &ctx.session_id).await;
        let Some(msg) = msgs.iter().find(|m| m.id == mid) else {
            return ToolResult::err(format!("未找到消息：{mid}。"));
        };
        let Some(content) = extract_selected_content(&plain_text_of(msg), args) else {
            return ToolResult::err(format!("消息 {mid} 中不存在指定编号的 Markdown 代码块。"));
        };
        if content.len() > MAX_EXPORT_BYTES {
            return ToolResult::err("导出内容超过 4MB 上限，请缩小范围。");
        }
        if dest.is_dir() {
            return ToolResult::err(format!("目标是目录，无法导出为文件：{target}。"));
        }
        if let Some(parent) = dest.parent() {
            if let Err(e) = fs::create_dir_all(parent) {
                return ToolResult::err(format!("创建目录失败：{e}"));
            }
        }
        if let Err(e) = fs::write(&dest, content.as_bytes()) {
            return ToolResult::err(format!("导出文件失败：{e}"));
        }
        ToolResult::ok(format!(
            "已从消息 {mid} 零重吐导出至 `{target}`（{} 字符 / {} 行）。",
            content.chars().count(),
            content.lines().count()
        ))
    }
}

async fn load_all(db: &MioDb, sid: &str) -> Vec<ChatMessage> {
    let s = sid.to_string();
    db.run_blocking(move |d| Ok(d.get_timeline(&s)?.messages))
        .await
        .unwrap_or_default()
}

async fn load_window(db: &MioDb, sid: &str) -> Vec<ChatMessage> {
    let all = load_all(db, sid).await;
    ChainWindow::prompt_window(&all).to_vec()
}

fn plain_text_of(msg: &ChatMessage) -> String {
    msg.parts
        .iter()
        .filter_map(|p| match p {
            ChatMessagePart::Text { content } => Some(content.as_str()),
            ChatMessagePart::Summary { content, .. } => Some(content.as_str()),
            _ => None,
        })
        .collect::<Vec<_>>()
        .join("\n")
}

fn extract_code_blocks(text: &str) -> Vec<String> {
    let mut blocks = Vec::new();
    let mut in_fence = false;
    let mut buf = Vec::new();
    for line in text.lines() {
        if line.trim_start().starts_with("```") {
            if in_fence {
                blocks.push(buf.join("\n"));
                buf.clear();
                in_fence = false;
            } else {
                in_fence = true;
            }
        } else if in_fence {
            buf.push(line);
        }
    }
    blocks
}

fn extract_selected_content(raw: &str, args: &Map<String, Value>) -> Option<String> {
    let base = if let Some(bi) = args.get("block_index").and_then(Value::as_u64) {
        let blocks = extract_code_blocks(raw);
        let idx = (bi as usize).checked_sub(1)?;
        blocks.get(idx)?.clone()
    } else {
        raw.to_string()
    };
    let start_line = args.get("start_line").and_then(Value::as_u64);
    let end_line = args.get("end_line").and_then(Value::as_u64);
    if start_line.is_none() && end_line.is_none() {
        return Some(base);
    }
    let lines: Vec<&str> = base.lines().collect();
    let s = start_line.unwrap_or(1).max(1) as usize;
    let e = end_line.unwrap_or(lines.len() as u64).max(s as u64) as usize;
    if s > lines.len() {
        return Some(String::new());
    }
    Some(lines[(s - 1)..e.min(lines.len())].join("\n"))
}

fn collapsed_id_set(window: &[ChatMessage], view: &ContextViewState) -> HashSet<String> {
    let idx_by_id: HashMap<&str, usize> = window
        .iter()
        .enumerate()
        .map(|(i, m)| (m.id.as_str(), i))
        .collect();
    let mut set = HashSet::new();
    for sp in &view.collapsed_spans {
        if let (Some(&s), Some(&e)) = (
            idx_by_id.get(sp.from_message_id.as_str()),
            idx_by_id.get(sp.to_message_id.as_str()),
        ) {
            if s <= e {
                for m in &window[s..=e] {
                    set.insert(m.id.clone());
                }
            }
        }
    }
    set
}
