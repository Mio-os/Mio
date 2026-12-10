use crate::knowledge_db::KnowledgeStore;
use crate::memory_db::MemoryStore;
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{MemoryCategory, MemoryScope, MemoryScopeType, MemoryWriteResult, ToolAccess};
use mio_tools::{Tool, ToolCallContext, ToolResult};
use serde_json::{json, Map, Value};
use std::sync::Arc;

/// 显式知识库检索工具 `search_knowledge`（全失败态返回可读文本，绝不抛异常）。
pub struct SearchKnowledgeTool {
    pub store: KnowledgeStore,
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

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(query) = args.get("query").and_then(Value::as_str).filter(|s| !s.trim().is_empty())
        else {
            return ToolResult::err("缺少检索参数 query。");
        };
        let requested_kb = args
            .get("kb_id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(str::to_string);
        let q = query.to_string();

        let res = self
            .store
            .run_blocking(move |s| {
                let kb_id = match requested_kb {
                    Some(id) => id,
                    None => {
                        let bases = s.list_bases()?;
                        match bases.first() {
                            Some(first) => first.id.clone(),
                            None => return Ok(None),
                        }
                    }
                };
                Ok(Some(s.search(&kb_id, &q, None)?))
            })
            .await;

        match res {
            Ok(None) => ToolResult::ok("当前节点尚未创建任何知识库。"),
            Ok(Some(result)) if result.hits.is_empty() => {
                ToolResult::ok(format!("知识库中未检索到与「{query}」相关的内容。"))
            }
            Ok(Some(result)) => {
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

/// 将知识库与记忆内置工具注册进 `mio_tools::ToolRegistry`。
pub fn register_knowledge_and_memory_tools(
    registry: &mut mio_tools::ToolRegistry,
    knowledge: KnowledgeStore,
    memory: MemoryStore,
) {
    registry.register(Arc::new(SearchKnowledgeTool { store: knowledge }));
    registry.register(Arc::new(MemoryListTool {
        store: memory.clone(),
    }));
    registry.register(Arc::new(MemoryReadTool {
        store: memory.clone(),
    }));
    registry.register(Arc::new(MemoryWriteTool { store: memory }));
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
