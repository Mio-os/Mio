use crate::registry::{arg_str, arg_usize, Tool, ToolCallContext, ToolResult};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{
    ToolAccess, WebSearchEngine, WebSearchHitDto, WebSearchResultDto, WebSearchServiceConfig,
    WebSearchSettingsDto,
};
use serde_json::{json, Map, Value};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::Duration;

/// 联网搜索引擎配置与执行仓库（`<data_dir>/web_search.json`）：
/// 支持 Tavily / Brave / Google Custom Search / SearXNG / Exa 五大主流引擎。
#[derive(Clone)]
pub struct WebSearchStore {
    file_path: PathBuf,
    http: reqwest::Client,
    services: Arc<Mutex<Vec<WebSearchServiceConfig>>>,
}

impl WebSearchStore {
    pub fn open(file_path: impl Into<PathBuf>) -> Self {
        let file_path = file_path.into();
        let list: Vec<WebSearchServiceConfig> = fs::read_to_string(&file_path)
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default();
        let http = reqwest::Client::builder()
            .connect_timeout(Duration::from_secs(12))
            .timeout(Duration::from_secs(25))
            .build()
            .expect("failed to build web search HTTP client");
        Self {
            file_path,
            http,
            services: Arc::new(Mutex::new(list)),
        }
    }

    pub fn settings(&self) -> WebSearchSettingsDto {
        WebSearchSettingsDto {
            services: self.services.lock().expect("web search lock poisoned").clone(),
        }
    }

    pub fn save(&self, mut svc: WebSearchServiceConfig) -> Result<WebSearchServiceConfig, String> {
        if svc.id.trim().is_empty() {
            svc.id = uuid::Uuid::new_v4().to_string();
        }
        let mut guard = self.services.lock().expect("web search lock poisoned");
        if let Some(existing) = guard.iter_mut().find(|s| s.id == svc.id) {
            *existing = svc.clone();
        } else {
            guard.push(svc.clone());
        }
        persist(&self.file_path, &guard)?;
        Ok(svc)
    }

    pub fn set_enabled(&self, id: &str, enabled: bool) -> Result<bool, String> {
        let mut guard = self.services.lock().expect("web search lock poisoned");
        if let Some(s) = guard.iter_mut().find(|x| x.id == id) {
            s.enabled = enabled;
            persist(&self.file_path, &guard)?;
            return Ok(true);
        }
        Ok(false)
    }

    pub fn remove(&self, id: &str) -> Result<bool, String> {
        let mut guard = self.services.lock().expect("web search lock poisoned");
        let before = guard.len();
        guard.retain(|x| x.id != id);
        if guard.len() != before {
            persist(&self.file_path, &guard)?;
            return Ok(true);
        }
        Ok(false)
    }

    /// 执行一次联网搜索（优先指定 `service_id`，否则自动挑选首个已启用的搜索引擎）。
    pub async fn search(
        &self,
        service_id: Option<&str>,
        query: &str,
        limit: usize,
    ) -> Result<WebSearchResultDto, String> {
        let trimmed_q = query.trim();
        if trimmed_q.is_empty() {
            return Err("搜索关键词不能为空。".to_string());
        }
        let cap = limit.clamp(1, 20);
        let svc = {
            let guard = self.services.lock().expect("web search lock poisoned");
            if let Some(id) = service_id.filter(|s| !s.trim().is_empty()) {
                guard.iter().find(|s| s.id == id).cloned()
            } else {
                guard.iter().find(|s| s.enabled).cloned()
            }
        }
        .ok_or_else(|| "尚未配置或启用任何联网搜索引擎，请先在设置中添加。".to_string())?;

        let hits = match svc.engine {
            WebSearchEngine::Tavily => self.search_tavily(&svc, trimmed_q, cap).await?,
            WebSearchEngine::Brave => self.search_brave(&svc, trimmed_q, cap).await?,
            WebSearchEngine::Google => self.search_google(&svc, trimmed_q, cap).await?,
            WebSearchEngine::Searxng => self.search_searxng(&svc, trimmed_q, cap).await?,
            WebSearchEngine::Exa => self.search_exa(&svc, trimmed_q, cap).await?,
        };

        Ok(WebSearchResultDto {
            engine: svc.name,
            query: trimmed_q.to_string(),
            hits,
        })
    }

    async fn search_tavily(
        &self,
        svc: &WebSearchServiceConfig,
        query: &str,
        limit: usize,
    ) -> Result<Vec<WebSearchHitDto>, String> {
        let url = if svc.base_url.trim().is_empty() {
            "https://api.tavily.com/search".to_string()
        } else {
            format!("{}/search", svc.base_url.trim().trim_end_matches('/'))
        };
        let resp = self
            .http
            .post(&url)
            .json(&json!({
                "api_key": svc.api_key,
                "query": query,
                "max_results": limit,
                "search_depth": "basic",
            }))
            .send()
            .await
            .map_err(|e| format!("Tavily 搜索请求失败：{e}"))?;
        if !resp.status().is_success() {
            return Err(format!("Tavily 返回异常状态：{}", resp.status()));
        }
        let body: Value = resp.json().await.map_err(|e| e.to_string())?;
        Ok(parse_generic_hits(body.get("results"), "title", "url", "content", limit))
    }

    async fn search_brave(
        &self,
        svc: &WebSearchServiceConfig,
        query: &str,
        limit: usize,
    ) -> Result<Vec<WebSearchHitDto>, String> {
        let base = if svc.base_url.trim().is_empty() {
            "https://api.search.brave.com/res/v1/web/search"
        } else {
            svc.base_url.trim()
        };
        let resp = self
            .http
            .get(base)
            .header("Accept", "application/json")
            .header("X-Subscription-Token", svc.api_key.trim())
            .query(&[("q", query), ("count", &limit.to_string())])
            .send()
            .await
            .map_err(|e| format!("Brave 搜索请求失败：{e}"))?;
        if !resp.status().is_success() {
            return Err(format!("Brave 返回异常状态：{}", resp.status()));
        }
        let body: Value = resp.json().await.map_err(|e| e.to_string())?;
        let arr = body.get("web").and_then(|w| w.get("results"));
        Ok(parse_generic_hits(arr, "title", "url", "description", limit))
    }

    async fn search_google(
        &self,
        svc: &WebSearchServiceConfig,
        query: &str,
        limit: usize,
    ) -> Result<Vec<WebSearchHitDto>, String> {
        let base = if svc.base_url.trim().is_empty() {
            "https://www.googleapis.com/customsearch/v1"
        } else {
            svc.base_url.trim()
        };
        let num = limit.min(10).to_string();
        let resp = self
            .http
            .get(base)
            .query(&[
                ("key", svc.api_key.trim()),
                ("cx", svc.search_engine_id.trim()),
                ("q", query),
                ("num", &num),
            ])
            .send()
            .await
            .map_err(|e| format!("Google 搜索请求失败：{e}"))?;
        if !resp.status().is_success() {
            return Err(format!("Google 搜索返回异常状态：{}", resp.status()));
        }
        let body: Value = resp.json().await.map_err(|e| e.to_string())?;
        Ok(parse_generic_hits(body.get("items"), "title", "link", "snippet", limit))
    }

    async fn search_searxng(
        &self,
        svc: &WebSearchServiceConfig,
        query: &str,
        limit: usize,
    ) -> Result<Vec<WebSearchHitDto>, String> {
        if svc.base_url.trim().is_empty() {
            return Err("SearXNG 服务未配置 baseUrl。".to_string());
        }
        let url = format!("{}/search", svc.base_url.trim().trim_end_matches('/'));
        let resp = self
            .http
            .get(&url)
            .query(&[("q", query), ("format", "json")])
            .send()
            .await
            .map_err(|e| format!("SearXNG 搜索请求失败：{e}"))?;
        if !resp.status().is_success() {
            return Err(format!("SearXNG 返回异常状态：{}", resp.status()));
        }
        let body: Value = resp.json().await.map_err(|e| e.to_string())?;
        Ok(parse_generic_hits(body.get("results"), "title", "url", "content", limit))
    }

    async fn search_exa(
        &self,
        svc: &WebSearchServiceConfig,
        query: &str,
        limit: usize,
    ) -> Result<Vec<WebSearchHitDto>, String> {
        let url = if svc.base_url.trim().is_empty() {
            "https://api.exa.ai/search".to_string()
        } else {
            format!("{}/search", svc.base_url.trim().trim_end_matches('/'))
        };
        let resp = self
            .http
            .post(&url)
            .header("x-api-key", svc.api_key.trim())
            .json(&json!({
                "query": query,
                "numResults": limit,
                "contents": { "text": { "maxCharacters": 500 } }
            }))
            .send()
            .await
            .map_err(|e| format!("Exa 搜索请求失败：{e}"))?;
        if !resp.status().is_success() {
            return Err(format!("Exa 返回异常状态：{}", resp.status()));
        }
        let body: Value = resp.json().await.map_err(|e| e.to_string())?;
        Ok(parse_generic_hits(body.get("results"), "title", "url", "text", limit))
    }
}

fn parse_generic_hits(
    arr: Option<&Value>,
    title_key: &str,
    url_key: &str,
    snippet_key: &str,
    limit: usize,
) -> Vec<WebSearchHitDto> {
    let Some(items) = arr.and_then(Value::as_array) else {
        return Vec::new();
    };
    items
        .iter()
        .take(limit)
        .filter_map(|item| {
            let obj = item.as_object()?;
            let url = obj.get(url_key).and_then(Value::as_str)?.trim().to_string();
            if url.is_empty() {
                return None;
            }
            let title = obj
                .get(title_key)
                .and_then(Value::as_str)
                .unwrap_or(&url)
                .trim()
                .to_string();
            let snippet = obj
                .get(snippet_key)
                .and_then(Value::as_str)
                .unwrap_or("")
                .trim()
                .chars()
                .take(400)
                .collect();
            Some(WebSearchHitDto { title, url, snippet })
        })
        .collect()
}

fn persist(path: &Path, list: &[WebSearchServiceConfig]) -> Result<(), String> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    let json = serde_json::to_string_pretty(list).map_err(|e| e.to_string())?;
    fs::write(path, json).map_err(|e| e.to_string())
}

/// 公共联网搜索工具 `web_search`。
pub struct WebSearchTool {
    pub store: WebSearchStore,
}

#[async_trait]
impl Tool for WebSearchTool {
    fn name(&self) -> &str {
        "web_search"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "调用已配置的联网搜索引擎检索实时网页信息，返回标题、链接与摘要。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "query": { "type": "string", "description": "搜索关键词或问题" },
                    "limit": { "type": "integer", "description": "返回条数（1-10，默认 5）" },
                    "service_id": { "type": "string", "description": "可选指定搜索引擎 ID" }
                },
                "required": ["query"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(query) = arg_str(args, "query") else {
            return ToolResult::err("缺少搜索关键词 query。");
        };
        let limit = arg_usize(args, "limit").unwrap_or(5);
        let svc_id = arg_str(args, "service_id");

        match self.store.search(svc_id, query, limit).await {
            Ok(res) if res.hits.is_empty() => {
                ToolResult::ok(format!("未通过「{}」搜到与「{}」相关的结果。", res.engine, res.query))
            }
            Ok(res) => {
                let mut lines = vec![format!("搜索来源：{}（共 {} 条）", res.engine, res.hits.len())];
                for (i, hit) in res.hits.iter().enumerate() {
                    lines.push(format!(
                        "{}. {}\n   URL: {}\n   {}",
                        i + 1,
                        hit.title,
                        hit.url,
                        hit.snippet
                    ));
                }
                ToolResult::ok(lines.join("\n\n"))
            }
            Err(e) => ToolResult::err(e),
        }
    }
}
