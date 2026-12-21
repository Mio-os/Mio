//! 按用户已配置且启用的联网搜索服务实时动态注册独立工具（归属 `web_search_api` 分组）。

use crate::descriptors::ToolExposureTier;
use crate::registry::{
    arg_str, opt_positive_usize, tool_groups, DynamicToolProvider, Tool, ToolCallContext,
    ToolCatalogMeta, ToolResult,
};
use crate::web_search::WebSearchStore;
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{ToolAccess, ToolExecutionMode, WebSearchQueryResult, WebSearchService};
use serde_json::{json, Map, Value};
use std::sync::Arc;

/// 动态联网搜索工具提供者：将 `WebSearchStore` 中每条「已启用且配置完备」的服务实时注册为独立工具。
pub struct WebSearchToolProvider {
    store: WebSearchStore,
}

impl WebSearchToolProvider {
    pub fn new(store: WebSearchStore) -> Self {
        Self { store }
    }
}

impl DynamicToolProvider for WebSearchToolProvider {
    fn list_tools(&self) -> Vec<Arc<dyn Tool>> {
        self.store
            .available_services()
            .into_iter()
            .map(|service| -> Arc<dyn Tool> {
                Arc::new(DynamicWebSearchTool {
                    store: self.store.clone(),
                    service,
                })
            })
            .collect()
    }

    fn get_tool(&self, name: &str) -> Option<Arc<dyn Tool>> {
        self.store.find_available_by_tool_name(name).map(|service| {
            Arc::new(DynamicWebSearchTool {
                store: self.store.clone(),
                service,
            }) as Arc<dyn Tool>
        })
    }
}

struct DynamicWebSearchTool {
    store: WebSearchStore,
    service: WebSearchService,
}

fn extract_search_queries(args: &Map<String, Value>) -> Vec<String> {
    if let Some(q) = arg_str(args, "query") {
        return vec![q.to_string()];
    }
    if let Some(arr) = args.get("queries").and_then(Value::as_array) {
        return arr
            .iter()
            .filter_map(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .take(4)
            .map(ToOwned::to_owned)
            .collect();
    }
    Vec::new()
}

fn format_single_query_hits(engine_name: &str, res: &WebSearchQueryResult) -> String {
    if res.results.is_empty() {
        return format!("未通过「{engine_name}」搜到与「{}」相关的结果。", res.query);
    }
    let mut lines = vec![format!(
        "搜索来源：{engine_name}（共 {} 条）",
        res.results.len()
    )];
    for (i, hit) in res.results.iter().enumerate() {
        let date_line = hit
            .published_at
            .as_deref()
            .map(|d| format!("\n   发布时间: {d}"))
            .unwrap_or_default();
        lines.push(format!(
            "{}. {}\n   URL: {}{date_line}\n   {}",
            i + 1,
            hit.title,
            hit.url,
            hit.snippet
        ));
    }
    lines.join("\n\n")
}

#[async_trait]
impl Tool for DynamicWebSearchTool {
    fn name(&self) -> &str {
        &self.service.tool_name
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn execution_mode(&self) -> ToolExecutionMode {
        ToolExecutionMode::Auto
    }

    fn catalog_meta(&self) -> ToolCatalogMeta {
        ToolCatalogMeta {
            group_id: tool_groups::WEB_SEARCH_API.to_string(),
            group_title: "网络搜索".to_string(),
            display_name: self.service.display_name.clone(),
            exposure_tier: ToolExposureTier::Deferred,
            source: "LOCAL".to_string(),
        }
    }

    fn extra_allowed_arg_keys(&self) -> &'static [&'static str] {
        &["queries", "limit_per_query"]
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.service.tool_name.clone(),
            description: self.service.tool_description(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "query": { "type": "string", "description": "搜索关键词或问题" },
                    "limit": { "type": "integer", "description": "返回条数（1-20，默认 5）" }
                },
                "required": ["query"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let queries = extract_search_queries(args);
        if queries.is_empty() {
            return ToolResult::err("缺少搜索关键词 query。");
        }
        let Some(live) = self.store.find_available_by_id(&self.service.id) else {
            return ToolResult::err(format!(
                "搜索服务「{}」当前不可用、未配置完整或已停用。",
                self.service.display_name
            ));
        };
        let limit = opt_positive_usize(args, "limit")
            .or_else(|| opt_positive_usize(args, "limit_per_query"))
            .unwrap_or(5)
            .clamp(1, 20);
        if queries.len() == 1 {
            let res = self
                .store
                .search_with_connection(&live.connection, &queries[0], limit)
                .await;
            if let Some(err) = res.error {
                return ToolResult::err(err);
            }
            return ToolResult::ok(format_single_query_hits(&live.display_name, &res));
        }
        let mut sections = Vec::with_capacity(queries.len());
        let mut any_ok = false;
        for q in &queries {
            let res = self
                .store
                .search_with_connection(&live.connection, q, limit)
                .await;
            if let Some(err) = res.error {
                sections.push(format!("## {q}\n搜索失败：{err}"));
            } else {
                any_ok = true;
                sections.push(format!(
                    "## {q}\n{}",
                    format_single_query_hits(&live.display_name, &res)
                ));
            }
        }
        let joined = sections.join("\n\n");
        if any_ok {
            ToolResult::ok(joined)
        } else {
            ToolResult::err(joined)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::registry::{validate_known_args, ToolRegistry};
    use mio_model::{WebSearchConnection, WebSearchEngine};
    use std::collections::HashMap;

    fn mk_service(
        id: &str,
        tool_name: &str,
        display_name: &str,
        engine: WebSearchEngine,
        api_key: &str,
        instance_url: &str,
        enabled: bool,
    ) -> WebSearchService {
        WebSearchService {
            id: id.to_string(),
            tool_name: tool_name.to_string(),
            display_name: display_name.to_string(),
            description: String::new(),
            enabled,
            connection: WebSearchConnection {
                engine,
                api_key: api_key.to_string(),
                instance_url: instance_url.to_string(),
                zhipu_engine: "search_pro".to_string(),
            },
        }
    }

    #[tokio::test]
    async fn dynamic_provider_reflects_add_toggle_delete_and_guards_collisions() {
        let store = WebSearchStore::open_with_backend(Vec::new(), Arc::new(|_| Ok(())));
        let mut reg = ToolRegistry::new();
        reg.register_dynamic_provider(Arc::new(WebSearchToolProvider::new(store.clone())));

        // 1. 零服务时目录中没有任何 web_search_api 工具
        assert!(reg.catalog(&HashMap::new()).is_empty());
        assert!(reg.get("zhipu_news").is_none());

        // 2. 反例：非法工具名、内置工具重名均拒绝
        for bad_name in ["1bad", "中文工具", "a b", "workenv_shell", "search_tools"] {
            let err = store
                .save(mk_service(
                    "bad-id",
                    bad_name,
                    "Bad",
                    WebSearchEngine::Zhipu,
                    "sk-1",
                    "",
                    true,
                ))
                .expect_err(&format!("must reject tool_name={bad_name:?}"));
            assert!(err.starts_with("INVALID_WEB_SEARCH: "), "got {err}");
        }

        // 3. 未配置完备（智谱空 API Key）的服务允许落盘但绝不动态注册为可用工具
        store
            .save(mk_service(
                "s-unconfigured",
                "zhipu_draft",
                "未填密钥的智谱",
                WebSearchEngine::Zhipu,
                "",
                "",
                true,
            ))
            .unwrap();
        assert!(reg.get("zhipu_draft").is_none());
        assert!(reg.catalog(&HashMap::new()).is_empty());

        // 4. 添加两个配置完备服务 -> 均作为独立 LOCAL 工具出现在 web_search_api 组
        store
            .save(mk_service(
                "s-zhipu",
                "zhipu_news",
                "智谱资讯",
                WebSearchEngine::Zhipu,
                "sk-zhipu",
                "",
                true,
            ))
            .unwrap();
        store
            .save(mk_service(
                "s-searx",
                "my_searx",
                "自建 SearXNG",
                WebSearchEngine::Searxng,
                "",
                "https://searx.example.com",
                true,
            ))
            .unwrap();

        // 5. 反例：不同服务重复 tool_name（大小写不敏感）必须拒绝
        let dup_err = store
            .save(mk_service(
                "s-dup",
                "ZHIPU_NEWS",
                "重复工具名",
                WebSearchEngine::Brave,
                "sk-brave",
                "",
                true,
            ))
            .expect_err("duplicate tool_name must be rejected");
        assert!(dup_err.contains("已被其他搜索服务占用"), "got {dup_err}");

        let cat = reg.catalog(&HashMap::new());
        assert_eq!(cat.len(), 2);
        let names: Vec<&str> = cat.iter().map(|t| t.name.as_str()).collect();
        assert_eq!(names, vec!["my_searx", "zhipu_news"]);
        assert!(cat.iter().all(|t| t.group == tool_groups::WEB_SEARCH_API && t.source == "LOCAL"));

        // 6. 自定义描述覆写对动态工具同样生效
        let mut overrides = HashMap::new();
        overrides.insert("zhipu_news".to_string(), "专查中文财经新闻".to_string());
        let def = reg.definition_with_override("zhipu_news", &overrides).unwrap();
        assert_eq!(def.description, "专查中文财经新闻");

        // 7. 脏入参四件套验证：空入参与显式 null 可选字段均快速返回且不崩溃
        let tool = reg.get("zhipu_news").unwrap();
        let ctx = ToolCallContext::default();
        let empty_res = tool.invoke(&Map::new(), &ctx).await;
        assert!(empty_res.is_error);
        let mut null_limit = Map::new();
        null_limit.insert("limit".into(), Value::Null);
        let null_res = tool.invoke(&null_limit, &ctx).await;
        assert!(null_res.is_error);
        assert!(!null_res.text.contains("invalid type: null"));
        assert!(validate_known_args(tool.as_ref(), &null_limit).is_ok());

        // 8. 停用后立即从目录移除，且旧句柄调用也 fail-closed
        assert!(store.set_enabled("s-zhipu", false).unwrap());
        assert!(reg.get("zhipu_news").is_none());
        let mut q_args = Map::new();
        q_args.insert("query".into(), json!("Rust"));
        let disabled_res = tool.invoke(&q_args, &ctx).await;
        assert!(disabled_res.is_error);
        assert!(disabled_res.text.contains("不可用"));

        // 9. 删除后目录彻底清零
        assert!(store.remove("s-searx").unwrap());
        assert!(reg.catalog(&HashMap::new()).is_empty());
    }
}
