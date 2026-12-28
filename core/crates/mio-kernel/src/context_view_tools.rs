//! 无损上下文视图与工具超长输出外置回查（1:1 对齐 JVM `ContextViewTools.kt` & `ReadToolOutputTool.kt`）：
//! - `ContextViewStore`：按会话维护 `hidden_ids` / `pinned_ids` / `collapsed_spans` / `revision`，组装提示词前无损投影；
//! - `ToolOutputSpillStore`：单次工具输出超 16,000 字符自动落盘并返回首尾摘要 + `spill_id`；
//! - `context_view` 组：`context_manage`、`context_export_file`；`session` 组：`read_tool_output`。

use crate::tool_spills::ReadToolOutputTool;
pub use crate::tool_spills::{
    SpillSlice, ToolOutputSpillStore, SPILL_MAX_FILES_PER_SESSION, SPILL_MAX_TOTAL_BYTES,
    SPILL_THRESHOLD_CHARS,
};
use async_trait::async_trait;
use mio_db::MioDb;
use mio_llm::ToolDefinition;
use mio_model::{ChatMessage, ChatMessagePart, ChatRole, ToolAccess, ToolExecutionMode};
use mio_prompt::ChainWindow;
use mio_tools::{resolve_safe_path, Tool, ToolCallContext, ToolRegistry, ToolResult};
use serde_json::{json, Map, Value};
use std::collections::{BTreeMap, BTreeSet, HashMap, HashSet};
use std::sync::{Arc, Mutex};

const COMPACTION_BREAKER_THRESHOLD: u32 = 3;
const MAX_EXPORT_BYTES: usize = 4 * 1024 * 1024;

// ── ContextViewStore ──────────────────────────────────────────────────────────

#[derive(Debug, Clone)]
pub struct ContextCollapseSpan {
    pub from_message_id: String,
    pub to_message_id: String,
    pub summary: String,
}

#[derive(Debug, Clone)]
pub struct PrunedToolMeta {
    pub freed_tokens: i32,
    pub pruned_at_ms: i64,
    /// 裁剪发生时窗口内最新 usage 锚点消息 ID（用于识别重试/取消回合的过时锚点并防止新锚点重复扣减）。
    pub stale_anchor_id: Option<String>,
}

#[derive(Debug, Clone, Default)]
pub struct ContextViewState {
    pub hidden_ids: BTreeSet<String>,
    pub pinned_ids: BTreeSet<String>,
    pub collapsed_spans: Vec<ContextCollapseSpan>,
    /// 预压缩阶段无损裁剪的旧工具输出：键为 `"{message_id}:{part_index}"`，值为简短占位摘要。
    pub pruned_tool_outputs: BTreeMap<String, String>,
    /// 预压缩裁剪元信息（与 `pruned_tool_outputs` 同键）：记录单条释放量、裁剪时间与过时锚点 ID。
    pub pruned_tool_meta: BTreeMap<String, PrunedToolMeta>,
    pub revision: u64,
}

/// 每会话上下文压缩并发互斥守卫（RAII Drop 自动释放）。
pub struct SessionCompressGuard {
    compressing: Arc<Mutex<HashSet<String>>>,
    session_id: String,
}

impl Drop for SessionCompressGuard {
    fn drop(&mut self) {
        if let Ok(mut guard) = self.compressing.lock() {
            guard.remove(&self.session_id);
        }
    }
}

#[derive(Clone, Default)]
pub struct ContextViewStore {
    by_session: Arc<Mutex<HashMap<String, ContextViewState>>>,
    compaction_failures: Arc<Mutex<HashMap<String, u32>>>,
    compressing_sessions: Arc<Mutex<HashSet<String>>>,
}

impl ContextViewStore {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn try_acquire_compress_guard(&self, session_id: &str) -> Option<SessionCompressGuard> {
        let mut guard = self
            .compressing_sessions
            .lock()
            .expect("compressing sessions lock poisoned");
        if guard.insert(session_id.to_string()) {
            Some(SessionCompressGuard {
                compressing: self.compressing_sessions.clone(),
                session_id: session_id.to_string(),
            })
        } else {
            None
        }
    }

    pub fn is_compaction_breaker_open(&self, session_id: &str) -> bool {
        self.compaction_failures
            .lock()
            .ok()
            .and_then(|g| g.get(session_id).copied())
            .unwrap_or(0)
            >= COMPACTION_BREAKER_THRESHOLD
    }

    pub fn record_compaction_failure(&self, session_id: &str) -> u32 {
        let mut guard = self.compaction_failures.lock().expect("compaction breaker lock poisoned");
        let count = guard.entry(session_id.to_string()).or_insert(0);
        *count = count.saturating_add(1);
        *count
    }

    pub fn record_compaction_success(&self, session_id: &str) {
        if let Ok(mut guard) = self.compaction_failures.lock() {
            guard.remove(session_id);
        }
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
        if let Ok(mut guard) = self.compaction_failures.lock() {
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
                // 钉选消息优先级高于折叠段：保留折叠区间内的 pinned 消息原样输出，仅折叠相邻非 pinned 片段
                let mut run_start: Option<usize> = None;
                for j in i..=end_idx {
                    if view.pinned_ids.contains(&messages[j].id) {
                        if let Some(rs) = run_start.take() {
                            let mut folded = messages[rs].clone();
                            folded.role = ChatRole::Assistant;
                            folded.parts = vec![ChatMessagePart::Text {
                                content: format!("[已折叠 {} 条历史消息摘要] {summary}", j - rs),
                            }];
                            out.push(folded);
                        }
                        out.push(messages[j].clone());
                    } else if run_start.is_none() {
                        run_start = Some(j);
                    }
                }
                if let Some(rs) = run_start.take() {
                    let mut folded = messages[rs].clone();
                    folded.role = ChatRole::Assistant;
                    folded.parts = vec![ChatMessagePart::Text {
                        content: format!("[已折叠 {} 条历史消息摘要] {summary}", end_idx - rs + 1),
                    }];
                    out.push(folded);
                }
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

    fn execution_mode(&self) -> ToolExecutionMode {
        ToolExecutionMode::Exclusive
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
                let msgs = if ids.is_empty() {
                    Vec::new()
                } else {
                    load_window(&self.db, &sid).await
                };
                let idx_by_id: HashMap<&str, usize> = msgs
                    .iter()
                    .enumerate()
                    .map(|(i, m)| (m.id.as_str(), i))
                    .collect();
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
                            if let (Some(&s), Some(&e)) = (
                                idx_by_id.get(sp.from_message_id.as_str()),
                                idx_by_id.get(sp.to_message_id.as_str()),
                            ) {
                                if s <= e {
                                    return !msgs[s..=e].iter().any(|m| ids.contains(&m.id));
                                }
                            }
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
        if tokio::fs::metadata(&dest)
            .await
            .map(|m| m.is_dir())
            .unwrap_or(false)
        {
            return ToolResult::err(format!("目标是目录，无法导出为文件：{target}。"));
        }
        if let Some(parent) = dest.parent() {
            if let Err(e) = tokio::fs::create_dir_all(parent).await {
                return ToolResult::err(format!("创建目录失败：{e}"));
            }
        }
        if let Err(e) = tokio::fs::write(&dest, content.as_bytes()).await {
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
    let base = if let Some(bi) = mio_tools::opt_positive_usize(args, "block_index") {
        let blocks = extract_code_blocks(raw);
        blocks.get(bi - 1)?.clone()
    } else {
        raw.to_string()
    };
    let start_line = mio_tools::opt_positive_usize(args, "start_line");
    let end_line = mio_tools::opt_positive_usize(args, "end_line");
    if start_line.is_none() && end_line.is_none() {
        return Some(base);
    }
    let lines: Vec<&str> = base.lines().collect();
    let s = start_line.unwrap_or(1);
    let e = end_line.unwrap_or(lines.len()).max(s);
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn compaction_breaker_opens_after_3_failures_and_resets_on_success() {
        let store = ContextViewStore::new();
        assert!(!store.is_compaction_breaker_open("s1"));
        assert_eq!(store.record_compaction_failure("s1"), 1);
        assert_eq!(store.record_compaction_failure("s1"), 2);
        assert!(!store.is_compaction_breaker_open("s1"));
        assert_eq!(store.record_compaction_failure("s1"), 3);
        assert!(store.is_compaction_breaker_open("s1"));
        assert!(!store.is_compaction_breaker_open("s2"));

        store.record_compaction_success("s1");
        assert!(!store.is_compaction_breaker_open("s1"));
    }

    #[test]
    fn compress_guard_enforces_per_session_exclusion_and_releases_on_drop() {
        let store = ContextViewStore::new();
        let g1 = store.try_acquire_compress_guard("s1");
        assert!(g1.is_some());
        // 反例：同一会话并发重入必须被拒
        assert!(store.try_acquire_compress_guard("s1").is_none());
        // 正例：其他会话互不阻塞
        let g2 = store.try_acquire_compress_guard("s2");
        assert!(g2.is_some());
        // 守卫 Drop 后立刻自动归还
        drop(g1);
        assert!(store.try_acquire_compress_guard("s1").is_some());
        drop(g2);
    }

    fn make_msg(id: &str, text: &str) -> ChatMessage {
        ChatMessage {
            id: id.into(),
            role: ChatRole::User,
            parts: vec![ChatMessagePart::Text {
                content: text.into(),
            }],
            slot_id: Some(id.into()),
            slot_order: 0,
            version_index: 0,
            is_selected: true,
            model_id: None,
            source: "user".into(),
            created_at: 0,
            finished_at: None,
            usage: None,
            last_usage: None,
            stats: None,
            receipt_placement: None,
        }
    }

    #[test]
    fn project_preserves_pinned_messages_inside_collapsed_span() {
        let store = ContextViewStore::new();
        let msgs = vec![
            make_msg("m1", "one"),
            make_msg("m2", "important pinned"),
            make_msg("m3", "three"),
            make_msg("m4", "four"),
        ];
        store.update("s-ctx", |cur| {
            cur.pinned_ids.insert("m2".into());
            cur.collapsed_spans.push(ContextCollapseSpan {
                from_message_id: "m1".into(),
                to_message_id: "m4".into(),
                summary: "old chatter".into(),
            });
        });

        let projected = store.project("s-ctx", &msgs);
        assert_eq!(projected.len(), 3);
        assert!(plain_text_of(&projected[0]).contains("[已折叠 1 条历史消息摘要] old chatter"));
        assert_eq!(projected[1].id, "m2");
        assert_eq!(plain_text_of(&projected[1]), "important pinned");
        assert!(plain_text_of(&projected[2]).contains("[已折叠 2 条历史消息摘要] old chatter"));
    }

    #[tokio::test]
    async fn restore_expands_collapsed_span_by_interior_message_id() {
        let db = MioDb::open_in_memory().unwrap();
        let sid = "s-restore";
        db.upsert_session(&mio_model::ChatSession {
            id: sid.into(),
            title: "restore test".into(),
            assistant_id: String::new(),
            model_id: None,
            created_at: 0,
            updated_at: 0,
            pinned: false,
            parent_session_id: None,
            origin_message_id: None,
            config: None,
            session_type: mio_model::SessionType::Main,
            depth: 0,
            dispatched_by_automation: false,
        })
        .unwrap();
        for (id, body) in [("m1", "first"), ("m2", "middle"), ("m3", "last")] {
            db.append_user(
                sid,
                id,
                &[ChatMessagePart::Text {
                    content: body.into(),
                }],
                "user",
            )
            .unwrap();
        }

        let views = ContextViewStore::new();
        let tool = ContextManageTool {
            db,
            views: views.clone(),
        };
        let ctx = ToolCallContext {
            session_id: sid.into(),
            call_id: "c1".into(),
            workspace_root: std::path::PathBuf::from("."),
            workspace_id: None,
            workenv_id: None,
            sandbox_mode: mio_model::SandboxMode::Off,
            sandbox_allow_network: true,
            cancel: tokio_util::sync::CancellationToken::new(),
            knowledge_base_id: None,
            privileged_files: None,
        };

        let mut col = Map::new();
        col.insert("action".into(), json!("collapse"));
        col.insert("from_message_id".into(), json!("m1"));
        col.insert("to_message_id".into(), json!("m3"));
        col.insert("summary".into(), json!("bundled"));
        assert!(!tool.invoke(&col, &ctx).await.is_error);
        assert_eq!(views.get(sid).collapsed_spans.len(), 1);

        // 传入区间中间消息 m2 必须能展开整段折叠
        let mut rest = Map::new();
        rest.insert("action".into(), json!("restore"));
        rest.insert("message_ids".into(), json!(["m2"]));
        let res = tool.invoke(&rest, &ctx).await;
        assert!(!res.is_error, "restore failed: {}", res.text);
        assert!(views.get(sid).collapsed_spans.is_empty());
    }
}
