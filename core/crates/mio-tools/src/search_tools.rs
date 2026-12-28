//! `search_tools`：按关键词、中文二元组或 `select:a,b` 搜索工具池，并将命中工具记入本会话揭示激活集
//! （1:1 对齐 JVM `SearchToolsTool.kt`：下一轮起正式声明进 `tools` 列表，绝不破坏顶层 KV 缓存前缀）。

use crate::registry::{opt_positive_usize, Tool, ToolCallContext, ToolResult};
use crate::reveal::ToolRevealRegistry;
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{ToolAccess, ToolDefinitionDto, ToolExecutionMode};
use serde_json::{json, Map, Value};
use std::collections::BTreeSet;
use std::sync::Arc;

pub type CatalogLookup = Arc<dyn Fn() -> Vec<(ToolDefinitionDto, ToolDefinition)> + Send + Sync>;

pub struct SearchToolsTool {
    lookup: CatalogLookup,
    reveal: ToolRevealRegistry,
}

impl SearchToolsTool {
    pub fn new(lookup: CatalogLookup, reveal: ToolRevealRegistry) -> Self {
        Self { lookup, reveal }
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

    fn execution_mode(&self) -> ToolExecutionMode {
        ToolExecutionMode::Exclusive
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "按关键词搜索可用工具池并将命中工具激活进后续调用列表。当需求涉及当前未声明的能力（如搜索、网页抓取、记忆、知识库、技能、无损上下文、浏览器、设备操控、生图/视频、配置管理或 MCP）时，先调用本工具搜索并激活再执行。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "query": {
                        "type": "string",
                        "description": "搜索关键词：工具名、能力、用途皆可（中英文均可）；也支持 select:toolA,toolB 精确批量激活"
                    },
                    "limit": {
                        "type": "integer",
                        "description": "返回条数上限，默认 5，最大 10"
                    }
                },
                "required": ["query"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let raw_query = args
            .get("query")
            .and_then(Value::as_str)
            .unwrap_or("")
            .trim();
        if raw_query.is_empty() {
            return ToolResult::err(
                "缺少搜索关键词 query（可传工具名、用途，或 select:toolA,toolB）。",
            );
        }
        let limit = opt_positive_usize(args, "limit").unwrap_or(5).clamp(1, 10);

        let all = (self.lookup)();
        let lower_q = raw_query.to_ascii_lowercase();
        let mut scored: Vec<(usize, &ToolDefinitionDto, &ToolDefinition)> = Vec::new();

        if let Some(rest) = lower_q.strip_prefix("select:") {
            let wanted: BTreeSet<String> = rest
                .split([',', ' ', '，'])
                .map(|s| s.trim().to_ascii_lowercase())
                .filter(|s| !s.is_empty())
                .collect();
            for (meta, def) in &all {
                if wanted.contains(&meta.name.to_ascii_lowercase()) {
                    scored.push((100, meta, def));
                }
            }
        } else {
            for (meta, def) in &all {
                let s = score_tool(meta, raw_query, &lower_q);
                if s > 0 {
                    scored.push((s, meta, def));
                }
            }
        }

        scored.sort_by(|a, b| b.0.cmp(&a.0).then_with(|| a.1.name.cmp(&b.1.name)));
        scored.truncate(limit);

        if scored.is_empty() {
            return ToolResult::ok(format!("没有匹配「{raw_query}」的工具。可换关键词。"));
        }

        let hit_names: Vec<String> = scored.iter().map(|(_, m, _)| m.name.clone()).collect();
        if !ctx.session_id.trim().is_empty() {
            self.reveal.reveal(&ctx.session_id, &hit_names);
        }

        let mut blocks = Vec::with_capacity(scored.len());
        for (_, meta, _) in &scored {
            let first_line: String = meta
                .description
                .lines()
                .next()
                .unwrap_or("")
                .chars()
                .take(200)
                .collect();
            blocks.push(format!(
                "· {}（组：{}）\n  {}\n  已加入本会话可用工具列表，下一步即可发起调用（参数以其工具定义为准）。",
                meta.name, meta.group, first_line
            ));
        }
        ToolResult::ok(format!(
            "搜索「{raw_query}」命中 {} 件：\n\n{}",
            scored.len(),
            blocks.join("\n\n")
        ))
    }
}

fn score_tool(meta: &ToolDefinitionDto, raw_query: &str, lower_q: &str) -> usize {
    let name_l = meta.name.to_ascii_lowercase();
    let group_l = meta.group.to_ascii_lowercase();
    let desc_l = meta.description.to_ascii_lowercase();
    let mut score = 0usize;
    if name_l == lower_q {
        score = 100;
    } else if name_l.contains(lower_q) {
        score = 80;
    } else if group_l.contains(lower_q) {
        score += 60;
    }
    if score < 80 {
        let tokens: Vec<String> = raw_query
            .split(|c: char| c.is_whitespace() || matches!(c, ',' | '，' | '、' | '/'))
            .map(|t| t.trim().to_ascii_lowercase())
            .filter(|t| !t.is_empty())
            .collect();
        let hit_count = tokens
            .iter()
            .filter(|tok| {
                desc_l.contains(tok.as_str())
                    || name_l.contains(tok.as_str())
                    || group_l.contains(tok.as_str())
            })
            .count();
        score += (hit_count * 10).min(40);
        if hit_count == 0 {
            let bigrams = cjk_bigrams(raw_query);
            if !bigrams.is_empty() {
                let bg_hits = bigrams
                    .iter()
                    .filter(|bg| meta.description.contains(bg.as_str()))
                    .count();
                score += (bg_hits * 12).min(36);
            }
        }
    }
    score
}

fn cjk_bigrams(text: &str) -> Vec<String> {
    let chars: Vec<char> = text.chars().collect();
    let mut seen = BTreeSet::new();
    let mut out = Vec::new();
    for win in chars.windows(2) {
        if is_cjk(win[0]) && is_cjk(win[1]) {
            let bg: String = win.iter().collect();
            if seen.insert(bg.clone()) {
                out.push(bg);
            }
        }
    }
    out
}

fn is_cjk(c: char) -> bool {
    matches!(c as u32, 0x4E00..=0x9FFF | 0x3400..=0x4DBF)
}
