//! `search_tools`：按关键词或分组按需发现已注册工具的详细说明与参数结构，减少首轮提示词体积。

use crate::registry::{Tool, ToolCallContext, ToolResult};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{ToolAccess, ToolCatalogEntryDto};
use serde_json::{json, Map, Value};
use std::sync::Arc;

pub type CatalogLookup = Arc<dyn Fn() -> Vec<(ToolCatalogEntryDto, ToolDefinition)> + Send + Sync>;

pub struct SearchToolsTool {
    lookup: CatalogLookup,
}

impl SearchToolsTool {
    pub fn new(lookup: CatalogLookup) -> Self {
        Self { lookup }
    }
}

#[async_trait]
impl Tool for SearchToolsTool {
    fn name(&self) -> &str {
        "search_tools"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "按关键词或分组名搜索当前节点可用工具的名称、用途及完整 JSON 参数 Schema（支持按需发现扩展/插件/MCP 工具）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "query": {
                        "type": "string",
                        "description": "关键词（如 memory / browser / git / image / appconfig；留空则按分组列出总览）"
                    },
                    "limit": {
                        "type": "integer",
                        "description": "最多返回条数（默认 12，最大 30）"
                    }
                }
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let query = args
            .get("query")
            .and_then(Value::as_str)
            .unwrap_or("")
            .trim()
            .to_ascii_lowercase();
        let limit = args
            .get("limit")
            .and_then(Value::as_u64)
            .unwrap_or(12)
            .clamp(1, 30) as usize;

        let all = (self.lookup)();
        let tokens: Vec<&str> = query.split_whitespace().collect();

        let mut scored: Vec<(usize, &ToolCatalogEntryDto, &ToolDefinition)> = Vec::new();
        for (meta, def) in &all {
            if tokens.is_empty() {
                scored.push((1, meta, def));
                continue;
            }
            let haystack = format!(
                "{} {} {} {} {}",
                meta.name, meta.display_name, meta.group_id, meta.group_title, meta.description
            )
            .to_ascii_lowercase();
            let mut score = 0usize;
            for tok in &tokens {
                if meta.name.to_ascii_lowercase().contains(tok) {
                    score += 4;
                } else if meta.group_id.to_ascii_lowercase().contains(tok) {
                    score += 3;
                } else if haystack.contains(tok) {
                    score += 1;
                }
            }
            if score > 0 {
                scored.push((score, meta, def));
            }
        }
        scored.sort_by(|a, b| b.0.cmp(&a.0).then_with(|| a.1.name.cmp(&b.1.name)));
        scored.truncate(limit);

        if scored.is_empty() {
            return ToolResult::ok(format!("未找到与「{query}」匹配的工具。"));
        }

        let mut blocks = Vec::with_capacity(scored.len());
        for (_, meta, def) in scored {
            let schema_str = serde_json::to_string(&def.input_schema).unwrap_or_default();
            blocks.push(format!(
                "- `{}` [{} / {}]: {}\n  schema: {}",
                meta.name, meta.group_title, meta.source, meta.description, schema_str
            ));
        }
        ToolResult::ok(blocks.join("\n"))
    }
}
