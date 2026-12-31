use crate::knowledge_db::KnowledgeStore;
use crate::memory_db::MemoryStore;
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{
    KnowledgeSearchResult, MemoryCategory, MemoryFile, MemoryScope, MemoryScopeType,
    MemoryWriteResult, ToolAccess,
};
use mio_tools::{Tool, ToolCallContext, ToolResult};
use serde_json::{json, Map, Value};
use std::sync::Arc;

/// 可插拔异步知识库检索器（允许 `mio-kernel` 注入带远端向量嵌入与 `/rerank` 精排的检索管线）。
#[async_trait]
pub trait KnowledgeSearcher: Send + Sync {
    async fn search(&self, kb_id: &str, query: &str) -> Result<KnowledgeSearchResult, String>;
}

/// 显式知识库检索工具 `knowledge_search`（全失败态返回可读文本，绝不抛异常）。
pub struct SearchKnowledgeTool {
    pub store: KnowledgeStore,
    pub searcher: Option<Arc<dyn KnowledgeSearcher>>,
}

#[async_trait]
impl Tool for SearchKnowledgeTool {
    fn name(&self) -> &str {
        "knowledge_search"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "在指定知识库中执行全文与语义混合检索，返回最相关的原文段落。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "kb_id": { "type": "string", "description": "目标知识库 ID（留空则使用当前会话绑定的知识库）" },
                    "query": { "type": "string", "description": "检索关键词或自然语言问题" }
                },
                "required": ["query"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(query) = args
            .get("query")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
        else {
            return ToolResult::err("缺少检索参数 query。");
        };
        let requested_kb = args
            .get("kb_id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(str::to_string)
            .or_else(|| {
                ctx.knowledge_base_id
                    .as_deref()
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .map(str::to_string)
            });
        let q = query.to_string();

        let Some(kb_id) = requested_kb else {
            return ToolResult::err(
                "当前会话未绑定知识库，且调用未指定 kb_id；请先绑定知识库或显式传入目标 kb_id。",
            );
        };
        let check_id = kb_id.clone();
        match self.store.run_blocking(move |s| s.get_base(&check_id)).await {
            Ok(Some(_)) => {}
            Ok(None) => {
                return ToolResult::err(format!("指定的知识库「{kb_id}」不存在或已被删除。"));
            }
            Err(e) => return ToolResult::err(format!("校验知识库失败：{e}")),
        }

        let res: Result<KnowledgeSearchResult, String> = if let Some(searcher) = &self.searcher {
            searcher.search(&kb_id, &q).await
        } else {
            let kb_clone = kb_id.clone();
            let q_clone = q.clone();
            self.store
                .run_blocking(move |s| s.search(&kb_clone, &q_clone, None))
                .await
                .map_err(|e| e.to_string())
        };

        match res {
            Ok(result) if result.hits.is_empty() => {
                ToolResult::ok(format!("知识库中未检索到与「{query}」相关的内容。"))
            }
            Ok(result) => {
                let mut lines = Vec::with_capacity(result.hits.len());
                for (i, hit) in result.hits.iter().enumerate() {
                    lines.push(format!(
                        "[{}] 《{}》(score={:.3})\n{}",
                        i + 1,
                        hit.doc_name,
                        hit.score,
                        hit.text
                    ));
                }
                ToolResult::ok(lines.join("\n\n"))
            }
            Err(e) => ToolResult::err(format!("知识库检索失败：{e}")),
        }
    }
}

// ── 长期记忆四件套（1:1 对齐 JVM `MemoryReadTool` & `MemoryWriteTools`）────────

/// `memory_read`：不传 `names` 返回清单（按用户画像/综合记忆分组）；传 `names` 读取全文与 version。
pub struct MemoryReadTool {
    pub store: MemoryStore,
}

#[async_trait]
impl Tool for MemoryReadTool {
    fn name(&self) -> &str {
        "memory_read"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "读取记忆。不带 names 参数时返回记忆文件清单（按「用户画像 / 综合记忆」两栏分组）；带 names 时读取具体文件全文与乐观锁 version。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "names": {
                        "type": "array",
                        "items": { "type": "string" },
                        "maxItems": 20,
                        "description": "要读取的文件名列表；缺省返回记忆清单"
                    },
                    "scope": {
                        "type": "string",
                        "enum": ["workspace", "global"],
                        "description": "级：workspace = 工作区记忆 / global = 用户全局记忆"
                    },
                    "category": {
                        "type": "string",
                        "enum": ["comprehensive", "profile"],
                        "description": "栏：comprehensive = 综合记忆（缺省）/ profile = 用户画像"
                    }
                }
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let names = parse_names(args);
        let explicit_scope = match parse_optional_scope(args) {
            Ok(sc) => sc,
            Err(e) => return ToolResult::err(e),
        };
        let category_filter = match parse_optional_category(args) {
            Ok(cat) => cat,
            Err(e) => return ToolResult::err(e),
        };
        if names.is_empty() {
            let mut out = String::new();
            let ws_scope = match explicit_scope {
                Some(MemoryScopeType::Workspace) => match parse_scope(args, ctx) {
                    Ok(sc) => Some(sc),
                    Err(e) => return ToolResult::err(e),
                },
                None => ctx
                    .workspace_id
                    .as_deref()
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .map(MemoryScope::workspace),
                Some(MemoryScopeType::Global) => None,
            };
            if let Some(ws) = ws_scope {
                let ws_files = match self.store.run_blocking(move |s| s.get_files(&ws)).await {
                    Ok(files) => files,
                    Err(e) => return ToolResult::err(format!("读取工作区记忆清单失败：{e}")),
                };
                out.push_str("<memory_workspace_listing>\n");
                append_listing(&mut out, &ws_files, category_filter);
                out.push_str("</memory_workspace_listing>\n\n");
            }
            if explicit_scope != Some(MemoryScopeType::Workspace) {
                let global_files = match self
                    .store
                    .run_blocking(|s| s.get_files(&MemoryScope::global()))
                    .await
                {
                    Ok(files) => files,
                    Err(e) => return ToolResult::err(format!("读取全局记忆清单失败：{e}")),
                };
                out.push_str("<memory_listing>\n");
                append_listing(&mut out, &global_files, category_filter);
                out.push_str("</memory_listing>");
            }
            return ToolResult::ok(out.trim().to_string());
        }

        let scope = match parse_scope(args, ctx) {
            Ok(sc) => sc,
            Err(e) => return ToolResult::err(e),
        };
        let cat = category_filter.unwrap_or(MemoryCategory::Comprehensive);
        let mut out = String::new();
        let mut not_found = Vec::new();
        for raw in names {
            let sc = scope.clone();
            let name_owned = raw.clone();
            match self
                .store
                .run_blocking(move |s| s.get_file(&sc, cat, &name_owned))
                .await
            {
                Ok(Some(f)) => {
                    let src = format!(
                        "{}/{}/{}/{}@{}",
                        scope.scope_type.as_db_str(),
                        scope.id,
                        f.category.as_db_str(),
                        f.name,
                        f.version
                    );
                    out.push_str(&format!(
                        "<memory_file source=\"{src}\" name=\"{}\" version=\"{}\">\n{}\n</memory_file>\n\n",
                        f.name,
                        f.version,
                        f.content.trim()
                    ));
                }
                Ok(None) => not_found.push(raw),
                Err(e) => return ToolResult::err(format!("读取记忆失败：{e}")),
            }
        }
        if !not_found.is_empty() {
            out.push_str(&format!("not_found: {}", not_found.join(", ")));
        }
        ToolResult::ok(out.trim().to_string())
    }
}

/// `memory_write`：新建或整体覆写一份长期记忆文件（支持 `if_version` 乐观锁）。
pub struct MemoryWriteTool {
    pub store: MemoryStore,
}

#[async_trait]
impl Tool for MemoryWriteTool {
    fn name(&self) -> &str {
        "memory_write"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Change
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "新建或整体覆写一份长期记忆文件（局部修改请用 memory_edit）；支持 scope / category / if_version 乐观锁。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "name": { "type": "string", "description": "文件名（简洁主题词，同主题合并进已有文件）" },
                    "content": { "type": "string", "description": "完整新内容（markdown）" },
                    "scope": { "type": "string", "enum": ["workspace", "global"] },
                    "category": { "type": "string", "enum": ["comprehensive", "profile"] },
                    "if_version": { "type": "string", "description": "最近读到的版本号，新建传 \"new\"" },
                    "source": { "type": "string" },
                    "forget": { "type": "boolean" }
                },
                "required": ["name", "content"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(name) = args.get("name").and_then(Value::as_str).filter(|s| !s.trim().is_empty())
        else {
            return ToolResult::err("❌ 缺少参数 name。");
        };
        let Some(content) = args.get("content").and_then(Value::as_str) else {
            return ToolResult::err("❌ 缺少参数 content。");
        };
        let scope = match parse_scope(args, ctx) {
            Ok(sc) => sc,
            Err(e) => return ToolResult::err(e),
        };
        let cat = match parse_category(args) {
            Ok(c) => c,
            Err(e) => return ToolResult::err(e),
        };
        let if_ver = args.get("if_version").and_then(Value::as_str).map(str::to_string);
        let source = args.get("source").and_then(Value::as_str).unwrap_or("").to_string();
        let forget = args.get("forget").and_then(Value::as_bool).unwrap_or(false);
        let sid = ctx.session_id.clone();
        let cid = ctx.call_id.clone();
        let n = name.to_string();
        let c = content.to_string();
        let res = self
            .store
            .run_blocking(move |s| {
                let out = s.write_file(&scope, cat, &n, &c, if_ver.as_deref())?;
                if matches!(out, MemoryWriteResult::Success { .. }) {
                    s.record_change_with_meta(
                        &cid, &scope, cat, &n, "write", "tool:memory_write", &sid, "", &source, forget,
                    )?;
                }
                Ok(out)
            })
            .await;
        format_memory_write_result(name, res, "写入记忆失败")
    }
}

/// `memory_edit`：精确替换记忆文件中的唯一片段（`new_str` 留空时删除匹配片段）。
pub struct MemoryEditTool {
    pub store: MemoryStore,
}

#[async_trait]
impl Tool for MemoryEditTool {
    fn name(&self) -> &str {
        "memory_edit"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "在记忆文件里做一处精确替换（old_str 必须在文件中唯一）。new_str 留空时删除匹配片段。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "name": { "type": "string", "description": "文件名" },
                    "old_str": { "type": "string", "description": "要替换的原文（须唯一）" },
                    "new_str": { "type": "string", "description": "替换后的文本；留空时删除 old_str 匹配的片段" },
                    "scope": { "type": "string", "enum": ["workspace", "global"] },
                    "category": { "type": "string", "enum": ["comprehensive", "profile"] },
                    "if_version": { "type": "string", "description": "最近一次读到的 version" },
                    "source": { "type": "string" },
                    "forget": { "type": "boolean" }
                },
                "required": ["name", "old_str"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(name) = args.get("name").and_then(Value::as_str).filter(|s| !s.trim().is_empty())
        else {
            return ToolResult::err("❌ 缺少参数 name。");
        };
        let Some(old_str) = args.get("old_str").and_then(Value::as_str).filter(|s| !s.is_empty())
        else {
            return ToolResult::err("❌ 缺少参数 old_str。");
        };
        let new_str = args.get("new_str").and_then(Value::as_str).unwrap_or("");
        let scope = match parse_scope(args, ctx) {
            Ok(sc) => sc,
            Err(e) => return ToolResult::err(e),
        };
        let cat = match parse_category(args) {
            Ok(c) => c,
            Err(e) => return ToolResult::err(e),
        };
        let if_ver = args.get("if_version").and_then(Value::as_str).map(str::to_string);
        let source = args.get("source").and_then(Value::as_str).unwrap_or("").to_string();
        let forget = args.get("forget").and_then(Value::as_bool).unwrap_or(false);
        let sid = ctx.session_id.clone();
        let cid = ctx.call_id.clone();
        let n = name.to_string();
        let o = old_str.to_string();
        let nw = new_str.to_string();
        let res = self
            .store
            .run_blocking(move |s| {
                let out = s.replace_in_file(&scope, cat, &n, &o, &nw, if_ver.as_deref())?;
                if matches!(out, MemoryWriteResult::Success { .. }) {
                    s.record_change_with_meta(
                        &cid, &scope, cat, &n, "edit", "tool:memory_edit", &sid, "", &source, forget,
                    )?;
                }
                Ok(out)
            })
            .await;
        format_memory_write_result(name, res, "编辑记忆失败")
    }
}

/// `memory_delete`：删除指定记忆文件（支持 `if_version` 乐观锁）。
pub struct MemoryDeleteTool {
    pub store: MemoryStore,
}

#[async_trait]
impl Tool for MemoryDeleteTool {
    fn name(&self) -> &str {
        "memory_delete"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Change
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "删除一份记忆文件（支持 if_version 乐观锁防误删）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "name": { "type": "string", "description": "文件名" },
                    "scope": { "type": "string", "enum": ["workspace", "global"] },
                    "category": { "type": "string", "enum": ["comprehensive", "profile"] },
                    "if_version": { "type": "string" },
                    "forget": { "type": "boolean" }
                },
                "required": ["name"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(name) = args.get("name").and_then(Value::as_str).filter(|s| !s.trim().is_empty())
        else {
            return ToolResult::err("❌ 缺少参数 name。");
        };
        let scope = match parse_scope(args, ctx) {
            Ok(sc) => sc,
            Err(e) => return ToolResult::err(e),
        };
        let cat = match parse_category(args) {
            Ok(c) => c,
            Err(e) => return ToolResult::err(e),
        };
        let if_ver = args.get("if_version").and_then(Value::as_str).map(str::to_string);
        let forget = args.get("forget").and_then(Value::as_bool).unwrap_or(true);
        let sid = ctx.session_id.clone();
        let cid = ctx.call_id.clone();
        let n = name.to_string();
        let res = self
            .store
            .run_blocking(move |s| {
                let out = s.delete_file(&scope, cat, &n, if_ver.as_deref())?;
                if matches!(out, MemoryWriteResult::Success { .. }) {
                    s.record_change_with_meta(
                        &cid, &scope, cat, &n, "delete", "tool:memory_delete", &sid, "", "", forget,
                    )?;
                }
                Ok(out)
            })
            .await;
        format_memory_write_result(name, res, "删除记忆失败")
    }
}

fn append_listing(out: &mut String, files: &[MemoryFile], filter: Option<MemoryCategory>) {
    if files.is_empty() {
        out.push_str("(no files yet)\n");
        return;
    }
    let mut wrote = false;
    for (cat, label) in [
        (MemoryCategory::Profile, "用户画像"),
        (MemoryCategory::Comprehensive, "综合记忆"),
    ] {
        if filter.is_some_and(|want| want != cat) {
            continue;
        }
        let subset: Vec<&MemoryFile> = files.iter().filter(|f| f.category == cat).collect();
        if subset.is_empty() {
            continue;
        }
        wrote = true;
        out.push_str(&format!("[{label}]\n"));
        for f in subset {
            let desc = if f.description.trim().is_empty() {
                String::new()
            } else {
                format!(" | {}", f.description.trim())
            };
            out.push_str(&format!("{}{desc} | version: {}\n", f.name, f.version));
        }
    }
    if !wrote {
        out.push_str("(no files in selected category)\n");
    }
}

fn parse_names(args: &Map<String, Value>) -> Vec<String> {
    if let Some(v) = args.get("names") {
        match v {
            Value::Array(arr) => {
                return arr
                    .iter()
                    .filter_map(|i| i.as_str().map(str::trim).filter(|s| !s.is_empty()).map(ToOwned::to_owned))
                    .take(20)
                    .collect();
            }
            Value::String(s) if !s.trim().is_empty() => return vec![s.trim().to_string()],
            _ => {}
        }
    }
    if let Some(single) = args.get("name").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty()) {
        return vec![single.to_string()];
    }
    Vec::new()
}

fn format_memory_write_result(
    name: &str,
    res: Result<MemoryWriteResult, crate::knowledge_db::KnowledgeError>,
    err_prefix: &str,
) -> ToolResult {
    match res {
        Ok(MemoryWriteResult::Success { file: Some(f) }) => {
            ToolResult::ok(format!("已写入 {}（version={}）。", f.name, f.version))
        }
        Ok(MemoryWriteResult::Success { file: None }) => ToolResult::ok(format!("已删除 {name}。")),
        Ok(MemoryWriteResult::Conflict { current }) => match current {
            Some(c) => ToolResult::err(format!(
                "❌ 版本冲突：{name} 已被修改。请把你的改动合并进最新内容后重试。\ncurrent_version: {}\ncurrent_content:\n{}",
                c.version, c.content
            )),
            None => ToolResult::err(format!(
                "❌ 版本冲突：{name} 不存在。请先用 memory_write 新建（if_version=\"new\"）。"
            )),
        },
        Ok(MemoryWriteResult::Rejected { reason }) => ToolResult::err(format!("❌ {reason}")),
        Err(e) => ToolResult::err(format!("{err_prefix}：{e}")),
    }
}

/// 将知识库与标准 4 件套记忆工具注册进 `mio_tools::ToolRegistry`（1:1 对齐 JVM）。
pub fn register_knowledge_and_memory_tools(
    registry: &mut mio_tools::ToolRegistry,
    knowledge: KnowledgeStore,
    memory: MemoryStore,
) {
    register_knowledge_and_memory_tools_with_searcher(registry, knowledge, memory, None);
}

pub fn register_knowledge_and_memory_tools_with_searcher(
    registry: &mut mio_tools::ToolRegistry,
    knowledge: KnowledgeStore,
    memory: MemoryStore,
    searcher: Option<Arc<dyn KnowledgeSearcher>>,
) {
    registry.register(Arc::new(SearchKnowledgeTool {
        store: knowledge,
        searcher,
    }));
    registry.register(Arc::new(MemoryReadTool {
        store: memory.clone(),
    }));
    registry.register(Arc::new(MemoryWriteTool {
        store: memory.clone(),
    }));
    registry.register(Arc::new(MemoryEditTool {
        store: memory.clone(),
    }));
    registry.register(Arc::new(MemoryDeleteTool { store: memory }));
}

fn parse_optional_scope(args: &Map<String, Value>) -> Result<Option<MemoryScopeType>, String> {
    let Some(val) = args.get("scope").or_else(|| args.get("scope_type")) else {
        return Ok(None);
    };
    if val.is_null() {
        return Ok(None);
    }
    let Some(raw) = val.as_str() else {
        return Err(format!(
            "❌ 无效的 scope 参数类型（{val}），仅支持 \"global\" 或 \"workspace\"。"
        ));
    };
    let trimmed = raw.trim();
    if trimmed.eq_ignore_ascii_case("global") {
        Ok(Some(MemoryScopeType::Global))
    } else if trimmed.eq_ignore_ascii_case("workspace") {
        Ok(Some(MemoryScopeType::Workspace))
    } else {
        Err(format!(
            "❌ 无效的 scope 参数「{trimmed}」，仅支持 \"global\" 或 \"workspace\"。"
        ))
    }
}

fn parse_scope(args: &Map<String, Value>, ctx: &ToolCallContext) -> Result<MemoryScope, String> {
    let scope_type = parse_optional_scope(args)?.unwrap_or(MemoryScopeType::Global);
    if scope_type == MemoryScopeType::Workspace {
        // 严格锁定当前会话绑定的 workspace_id，绝不接受模型入参中的未文档化 scope_id 跨工作区越权
        if let Some(req_id) = args
            .get("scope_id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            let bound = ctx.workspace_id.as_deref().map(str::trim).unwrap_or("");
            if req_id != bound {
                return Err(
                    "❌ 禁止通过 scope_id 跨工作区读写记忆；workspace 作用域仅允许访问当前会话绑定的工作区。"
                        .to_string(),
                );
            }
        }
        let sid = ctx
            .workspace_id
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .ok_or_else(|| {
                "❌ 当前会话未绑定工作区，无法读写 workspace 记忆；请改用 scope=\"global\" 或先绑定工作区。"
                    .to_string()
            })?;
        return Ok(MemoryScope::workspace(sid));
    }
    Ok(MemoryScope::global())
}

fn parse_optional_category(args: &Map<String, Value>) -> Result<Option<MemoryCategory>, String> {
    let Some(val) = args.get("category") else {
        return Ok(None);
    };
    if val.is_null() {
        return Ok(None);
    }
    let Some(raw) = val.as_str() else {
        return Err(format!(
            "❌ 无效的 category 参数类型（{val}），仅支持 \"comprehensive\" 或 \"profile\"。"
        ));
    };
    match raw.trim().to_ascii_lowercase().as_str() {
        "profile" => Ok(Some(MemoryCategory::Profile)),
        "comprehensive" => Ok(Some(MemoryCategory::Comprehensive)),
        other => Err(format!(
            "❌ 无效的 category 参数「{other}」，仅支持 \"comprehensive\" 或 \"profile\"。"
        )),
    }
}

fn parse_category(args: &Map<String, Value>) -> Result<MemoryCategory, String> {
    Ok(parse_optional_category(args)?.unwrap_or(MemoryCategory::Comprehensive))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn memory_tools_reject_cross_workspace_scope_id_override() {
        let dir = std::env::temp_dir().join(format!("mio_mem_scope_{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let store = MemoryStore::open(dir.join("memory.db")).unwrap();

        // 在 workspace-b 写入秘密记忆
        let write_tool = MemoryWriteTool { store: store.clone() };
        let read_tool = MemoryReadTool { store: store.clone() };
        let delete_tool = MemoryDeleteTool { store: store.clone() };

        let ctx_b = ToolCallContext {
            session_id: "s-b".into(),
            workspace_id: Some("ws-b".into()),
            ..ToolCallContext::default()
        };
        let mut w_args = Map::new();
        w_args.insert("scope".into(), json!("workspace"));
        w_args.insert("name".into(), json!("secret"));
        w_args.insert("content".into(), json!("ws-b-only-secret"));
        w_args.insert("if_version".into(), json!("new"));
        assert!(!write_tool.invoke(&w_args, &ctx_b).await.is_error);

        // 会话 A 绑定 ws-a，试图通过 scope_id="ws-b" 越权读/写/删，必须全部拒收
        let ctx_a = ToolCallContext {
            session_id: "s-a".into(),
            workspace_id: Some("ws-a".into()),
            ..ToolCallContext::default()
        };
        let mut bad_read = Map::new();
        bad_read.insert("scope".into(), json!("workspace"));
        bad_read.insert("scope_id".into(), json!("ws-b"));
        bad_read.insert("names".into(), json!(["secret"]));
        let res = read_tool.invoke(&bad_read, &ctx_a).await;
        assert!(res.is_error && res.text.contains("跨工作区"), "got: {}", res.text);

        // 不带 names 的列表模式也必须拦截越权 scope_id
        let mut bad_list = Map::new();
        bad_list.insert("scope".into(), json!("workspace"));
        bad_list.insert("scope_id".into(), json!("ws-b"));
        let res_list = read_tool.invoke(&bad_list, &ctx_a).await;
        assert!(res_list.is_error && res_list.text.contains("跨工作区"));

        let mut bad_del = Map::new();
        bad_del.insert("scope".into(), json!("workspace"));
        bad_del.insert("scope_id".into(), json!("ws-b"));
        bad_del.insert("name".into(), json!("secret"));
        let res_del = delete_tool.invoke(&bad_del, &ctx_a).await;
        assert!(res_del.is_error && res_del.text.contains("跨工作区"));

        // 正例：同一工作区（省略 scope_id 或传与绑定一致的 ws-b）应正常读出
        let mut ok_read = Map::new();
        ok_read.insert("scope".into(), json!("workspace"));
        ok_read.insert("names".into(), json!(["secret"]));
        let res_ok = read_tool.invoke(&ok_read, &ctx_b).await;
        assert!(!res_ok.is_error && res_ok.text.contains("ws-b-only-secret"));

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn memory_tools_reject_unknown_scope_or_category_and_propagate_db_errors() {
        let dir = std::env::temp_dir().join(format!("mio_mem_dirty_{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db_path = dir.join("memory.db");
        let store = MemoryStore::open(&db_path).unwrap();

        let read_tool = MemoryReadTool { store: store.clone() };
        let write_tool = MemoryWriteTool { store: store.clone() };
        let edit_tool = MemoryEditTool { store: store.clone() };
        let delete_tool = MemoryDeleteTool { store: store.clone() };
        let ctx = ToolCallContext {
            session_id: "s1".into(),
            workspace_id: Some("ws-1".into()),
            ..ToolCallContext::default()
        };

        // 正例：省略或显式 null 时默认 global + comprehensive
        let mut null_write = Map::new();
        null_write.insert("name".into(), json!("prefs"));
        null_write.insert("content".into(), json!("likes rust"));
        null_write.insert("scope".into(), Value::Null);
        null_write.insert("category".into(), Value::Null);
        assert!(!write_tool.invoke(&null_write, &ctx).await.is_error);

        // 反例：拼错 scope ("workspcae") / category ("profiel") / 空串 / 非字符串一律报错拒收
        for (bad_scope, bad_cat) in [
            (Some(json!("workspcae")), None),
            (Some(json!("")), None),
            (Some(json!(123)), None),
            (None, Some(json!("profiel"))),
            (None, Some(json!(""))),
            (None, Some(json!(true))),
        ] {
            let mut list_args = Map::new();
            if let Some(s) = bad_scope.clone() {
                list_args.insert("scope".into(), s);
            }
            if let Some(c) = bad_cat.clone() {
                list_args.insert("category".into(), c);
            }
            let r_list = read_tool.invoke(&list_args, &ctx).await;
            assert!(r_list.is_error, "memory_read listing must reject {list_args:?}");

            let mut w_args = list_args.clone();
            w_args.insert("name".into(), json!("prefs"));
            w_args.insert("content".into(), json!("x"));
            assert!(
                write_tool.invoke(&w_args, &ctx).await.is_error,
                "memory_write must reject {w_args:?}"
            );

            let mut e_args = list_args.clone();
            e_args.insert("name".into(), json!("prefs"));
            e_args.insert("old_str".into(), json!("likes"));
            assert!(
                edit_tool.invoke(&e_args, &ctx).await.is_error,
                "memory_edit must reject {e_args:?}"
            );

            let mut d_args = list_args;
            d_args.insert("name".into(), json!("prefs"));
            assert!(
                delete_tool.invoke(&d_args, &ctx).await.is_error,
                "memory_delete must reject {d_args:?}"
            );
        }

        // 反例：memory_changes 写入失败时 memory_delete(forget=true) 必须向上报错，绝不静默吞错
        {
            let raw_conn = rusqlite::Connection::open(&db_path).unwrap();
            raw_conn.execute_batch("DROP TABLE memory_changes;").unwrap();
        }
        let mut del_args = Map::new();
        del_args.insert("name".into(), json!("prefs"));
        del_args.insert("forget".into(), json!(true));
        let del_res = delete_tool.invoke(&del_args, &ctx).await;
        assert!(
            del_res.is_error && del_res.text.contains("删除记忆失败"),
            "memory_delete must propagate record_change_with_meta DB error, got: {}",
            del_res.text
        );

        // 反例：memory_file 表故障时 memory_read 清单必须报错，不得伪装空清单
        {
            let raw_conn = rusqlite::Connection::open(&db_path).unwrap();
            raw_conn.execute_batch("DROP TABLE memory_file;").unwrap();
        }
        let broken_list = read_tool.invoke(&Map::new(), &ctx).await;
        assert!(
            broken_list.is_error,
            "memory_read must propagate DB failure instead of returning empty listing: {}",
            broken_list.text
        );

        let _ = std::fs::remove_dir_all(&dir);
    }
}
