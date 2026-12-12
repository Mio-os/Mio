use crate::knowledge_db::KnowledgeStore;
use crate::memory_db::MemoryStore;
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{
    KnowledgeSearchResult, MemoryCategory, MemoryScope, MemoryScopeType, MemoryWriteResult,
    ToolAccess,
};
use mio_tools::{Tool, ToolCallContext, ToolResult};
use serde_json::{json, Map, Value};
use std::sync::Arc;

/// 可插拔异步知识库检索器（允许 `mio-kernel` 注入带远端向量嵌入与 `/rerank` 精排的检索管线）。
#[async_trait]
pub trait KnowledgeSearcher: Send + Sync {
    async fn search(&self, kb_id: &str, query: &str) -> Result<KnowledgeSearchResult, String>;
}

/// 显式知识库检索工具 `search_knowledge`（全失败态返回可读文本，绝不抛异常）。
pub struct SearchKnowledgeTool {
    pub store: KnowledgeStore,
    pub searcher: Option<Arc<dyn KnowledgeSearcher>>,
}

#[async_trait]
impl Tool for SearchKnowledgeTool {
    fn name(&self) -> &str {
        "search_knowledge"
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
                    "kb_id": { "type": "string", "description": "目标知识库 ID（留空则自动匹配首个可用知识库）" },
                    "query": { "type": "string", "description": "检索关键词或自然语言问题" }
                },
                "required": ["query"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(query) = args.get("query").and_then(Value::as_str).filter(|s| !s.trim().is_empty())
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

        let kb_id_opt = match requested_kb {
            Some(id) => Some(id),
            None => self
                .store
                .run_blocking(|s| Ok(s.list_bases()?.into_iter().next().map(|b| b.id)))
                .await
                .unwrap_or(None),
        };
        let Some(kb_id) = kb_id_opt else {
            return ToolResult::ok("当前节点尚未创建任何知识库。");
        };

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

/// 列出两层记忆文件（`GLOBAL` / `WORKSPACE`）。
pub struct MemoryListTool {
    pub store: MemoryStore,
}

#[async_trait]
impl Tool for MemoryListTool {
    fn name(&self) -> &str {
        "memory_list"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "列出全局或指定工作区下的记忆文件摘要与版本号。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "scope_type": { "type": "string", "enum": ["GLOBAL", "WORKSPACE"], "default": "GLOBAL" },
                    "scope_id": { "type": "string", "description": "工作区 ID（GLOBAL 时留空）" }
                }
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let scope = parse_scope(args);
        match self.store.run_blocking(move |s| s.get_files(&scope)).await {
            Ok(files) if files.is_empty() => ToolResult::ok("暂无记忆文件。"),
            Ok(files) => {
                let lines: Vec<String> = files
                    .into_iter()
                    .map(|f| {
                        let pin = if f.pinned { " [常驻]" } else { "" };
                        format!(
                            "- [{}] {}{} (ver={}) {}",
                            f.category.as_db_str(),
                            f.name,
                            pin,
                            f.version,
                            f.description
                        )
                    })
                    .collect();
                ToolResult::ok(lines.join("\n"))
            }
            Err(e) => ToolResult::err(format!("读取记忆列表失败：{e}")),
        }
    }
}

/// 读取单个记忆文件正文与乐观锁版本号。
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
            description: "读取指定记忆文件完整内容与乐观锁 version。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "scope_type": { "type": "string", "enum": ["GLOBAL", "WORKSPACE"], "default": "GLOBAL" },
                    "scope_id": { "type": "string" },
                    "category": { "type": "string", "enum": ["PROFILE", "COMPREHENSIVE"], "default": "COMPREHENSIVE" },
                    "name": { "type": "string" }
                },
                "required": ["name"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(name) = args.get("name").and_then(Value::as_str).filter(|s| !s.trim().is_empty())
        else {
            return ToolResult::err("缺少参数 name。");
        };
        let scope = parse_scope(args);
        let cat = parse_category(args);
        let name_owned = name.to_string();
        match self
            .store
            .run_blocking(move |s| s.get_file(&scope, cat, &name_owned))
            .await
        {
            Ok(Some(f)) => ToolResult::ok(format!("version: {}\n\n{}", f.version, f.content)),
            Ok(None) => ToolResult::err(format!("记忆文件「{name}」不存在。")),
            Err(e) => ToolResult::err(format!("读取记忆失败：{e}")),
        }
    }
}

/// 写入记忆文件（支持 `if_version` 乐观锁防并发覆盖）。
pub struct MemoryWriteTool {
    pub store: MemoryStore,
}

#[async_trait]
impl Tool for MemoryWriteTool {
    fn name(&self) -> &str {
        "memory_write"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "创建或覆盖指定作用域的记忆文件（支持 if_version 乐观锁）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "scope_type": { "type": "string", "enum": ["GLOBAL", "WORKSPACE"], "default": "GLOBAL" },
                    "scope_id": { "type": "string" },
                    "category": { "type": "string", "enum": ["PROFILE", "COMPREHENSIVE"], "default": "COMPREHENSIVE" },
                    "name": { "type": "string" },
                    "content": { "type": "string" },
                    "if_version": { "type": "string" }
                },
                "required": ["name", "content"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(name) = args.get("name").and_then(Value::as_str) else {
            return ToolResult::err("缺少参数 name。");
        };
        let Some(content) = args.get("content").and_then(Value::as_str) else {
            return ToolResult::err("缺少参数 content。");
        };
        let scope = parse_scope(args);
        let cat = parse_category(args);
        let if_ver = args
            .get("if_version")
            .and_then(Value::as_str)
            .map(str::to_string);
        let name_owned = name.to_string();
        let content_owned = content.to_string();

        match self
            .store
            .run_blocking(move |s| {
                s.write_file(&scope, cat, &name_owned, &content_owned, if_ver.as_deref())
            })
            .await
        {
            Ok(MemoryWriteResult::Success { file: Some(f) }) => {
                ToolResult::ok(format!("已保存记忆「{}」(ver={})。", f.name, f.version))
            }
            Ok(MemoryWriteResult::Success { file: None }) => ToolResult::ok("记忆已更新。"),
            Ok(MemoryWriteResult::Conflict { current }) => ToolResult::err(format!(
                "版本冲突：当前最新版本为 {}，请重新读取后合并重试。",
                current.map(|c| c.version).unwrap_or_else(|| "不存在".into())
            )),
            Ok(MemoryWriteResult::Rejected { reason }) => ToolResult::err(reason),
            Err(e) => ToolResult::err(format!("写入记忆失败：{e}")),
        }
    }
}

/// 局部替换记忆文件中的精确片段（支持 `if_version` 乐观锁）。
pub struct MemoryReplaceTool {
    pub store: MemoryStore,
}

#[async_trait]
impl Tool for MemoryReplaceTool {
    fn name(&self) -> &str {
        "memory_replace"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "精确替换记忆文件中的唯一片段（支持 if_version 乐观锁）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "scope_type": { "type": "string", "enum": ["GLOBAL", "WORKSPACE"], "default": "GLOBAL" },
                    "scope_id": { "type": "string" },
                    "category": { "type": "string", "enum": ["PROFILE", "COMPREHENSIVE"], "default": "COMPREHENSIVE" },
                    "name": { "type": "string" },
                    "old_str": { "type": "string" },
                    "new_str": { "type": "string" },
                    "if_version": { "type": "string" }
                },
                "required": ["name", "old_str", "new_str"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(name) = args.get("name").and_then(Value::as_str) else {
            return ToolResult::err("缺少参数 name。");
        };
        let Some(old_str) = args.get("old_str").and_then(Value::as_str) else {
            return ToolResult::err("缺少参数 old_str。");
        };
        let Some(new_str) = args.get("new_str").and_then(Value::as_str) else {
            return ToolResult::err("缺少参数 new_str。");
        };
        let scope = parse_scope(args);
        let cat = parse_category(args);
        let if_ver = args
            .get("if_version")
            .and_then(Value::as_str)
            .map(str::to_string);
        let n = name.to_string();
        let o = old_str.to_string();
        let nw = new_str.to_string();
        format_memory_write_result(
            self.store
                .run_blocking(move |s| s.replace_in_file(&scope, cat, &n, &o, &nw, if_ver.as_deref()))
                .await,
            "替换记忆失败",
        )
    }
}

/// 向记忆文件末尾追加一行事实（不存在时自动新建，支持 `if_version` 乐观锁）。
pub struct MemoryAppendTool {
    pub store: MemoryStore,
}

#[async_trait]
impl Tool for MemoryAppendTool {
    fn name(&self) -> &str {
        "memory_append"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "向指定记忆文件末尾追加一条新事实（文件不存在时自动创建）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "scope_type": { "type": "string", "enum": ["GLOBAL", "WORKSPACE"], "default": "GLOBAL" },
                    "scope_id": { "type": "string" },
                    "category": { "type": "string", "enum": ["PROFILE", "COMPREHENSIVE"], "default": "COMPREHENSIVE" },
                    "name": { "type": "string" },
                    "line": { "type": "string" },
                    "if_version": { "type": "string" }
                },
                "required": ["name", "line"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(name) = args.get("name").and_then(Value::as_str) else {
            return ToolResult::err("缺少参数 name。");
        };
        let Some(line) = args.get("line").and_then(Value::as_str) else {
            return ToolResult::err("缺少参数 line。");
        };
        let scope = parse_scope(args);
        let cat = parse_category(args);
        let if_ver = args
            .get("if_version")
            .and_then(Value::as_str)
            .map(str::to_string);
        let n = name.to_string();
        let l = line.to_string();
        format_memory_write_result(
            self.store
                .run_blocking(move |s| s.append_to_file(&scope, cat, &n, &l, if_ver.as_deref()))
                .await,
            "追加记忆失败",
        )
    }
}

/// 删除指定记忆文件（支持 `if_version` 乐观锁）。
pub struct MemoryDeleteTool {
    pub store: MemoryStore,
}

#[async_trait]
impl Tool for MemoryDeleteTool {
    fn name(&self) -> &str {
        "memory_delete"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "删除不再需要的记忆文件（支持 if_version 乐观锁防误删）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "scope_type": { "type": "string", "enum": ["GLOBAL", "WORKSPACE"], "default": "GLOBAL" },
                    "scope_id": { "type": "string" },
                    "category": { "type": "string", "enum": ["PROFILE", "COMPREHENSIVE"], "default": "COMPREHENSIVE" },
                    "name": { "type": "string" },
                    "if_version": { "type": "string" }
                },
                "required": ["name"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(name) = args.get("name").and_then(Value::as_str) else {
            return ToolResult::err("缺少参数 name。");
        };
        let scope = parse_scope(args);
        let cat = parse_category(args);
        let if_ver = args
            .get("if_version")
            .and_then(Value::as_str)
            .map(str::to_string);
        let n = name.to_string();
        format_memory_write_result(
            self.store
                .run_blocking(move |s| s.delete_file(&scope, cat, &n, if_ver.as_deref()))
                .await,
            "删除记忆失败",
        )
    }
}

fn format_memory_write_result(
    res: Result<MemoryWriteResult, crate::knowledge_db::KnowledgeError>,
    err_prefix: &str,
) -> ToolResult {
    match res {
        Ok(MemoryWriteResult::Success { file: Some(f) }) => {
            ToolResult::ok(format!("已保存记忆「{}」(ver={})。", f.name, f.version))
        }
        Ok(MemoryWriteResult::Success { file: None }) => ToolResult::ok("记忆已更新。"),
        Ok(MemoryWriteResult::Conflict { current }) => ToolResult::err(format!(
            "版本冲突：当前最新版本为 {}，请重新读取后合并重试。",
            current.map(|c| c.version).unwrap_or_else(|| "不存在".into())
        )),
        Ok(MemoryWriteResult::Rejected { reason }) => ToolResult::err(reason),
        Err(e) => ToolResult::err(format!("{err_prefix}：{e}")),
    }
}

/// 将知识库与完整 6 件套记忆工具注册进 `mio_tools::ToolRegistry`。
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
    registry.register(Arc::new(MemoryListTool {
        store: memory.clone(),
    }));
    registry.register(Arc::new(MemoryReadTool {
        store: memory.clone(),
    }));
    registry.register(Arc::new(MemoryWriteTool {
        store: memory.clone(),
    }));
    registry.register(Arc::new(MemoryReplaceTool {
        store: memory.clone(),
    }));
    registry.register(Arc::new(MemoryAppendTool {
        store: memory.clone(),
    }));
    registry.register(Arc::new(MemoryDeleteTool { store: memory }));
}

fn parse_scope(args: &Map<String, Value>) -> MemoryScope {
    let st = args
        .get("scope_type")
        .and_then(Value::as_str)
        .map(MemoryScopeType::parse_db)
        .unwrap_or(MemoryScopeType::Global);
    let sid = args
        .get("scope_id")
        .and_then(Value::as_str)
        .unwrap_or("")
        .to_string();
    MemoryScope {
        scope_type: st,
        id: sid,
    }
    .normalized()
}

fn parse_category(args: &Map<String, Value>) -> MemoryCategory {
    args.get("category")
        .and_then(Value::as_str)
        .map(MemoryCategory::parse_db)
        .unwrap_or(MemoryCategory::Comprehensive)
}
