use crate::descriptors::TOOL_DESCRIPTORS;
use mio_llm::{TracedHttpClient, WireLogObserver};
use mio_model::{
    is_valid_web_search_tool_name, WebSearchConnection, WebSearchEngine, WebSearchHit,
    WebSearchQueryResult, WebSearchService, WebSearchSettings,
};
use serde_json::{json, Value};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::Duration;

/// 校验联网搜索引擎实例地址：SEARXNG 必填合法 HTTP/HTTPS URL，其余引擎留空走官方默认端点、非空严格按 HTTP/HTTPS 校验。
pub fn validate_web_search_instance_url(
    engine: WebSearchEngine,
    raw_url: &str,
) -> Result<String, String> {
    match engine {
        WebSearchEngine::Searxng => mio_llm::validate_http_url(raw_url, "SearXNG 实例地址"),
        WebSearchEngine::Zhipu
        | WebSearchEngine::Brave
        | WebSearchEngine::Exa
        | WebSearchEngine::Deepseek => {
            mio_llm::validate_optional_http_url(raw_url, "搜索引擎实例地址")
        }
    }
}

/// 判断联网搜索连接配置是否已完备（1:1 对齐 Kotlin `WebSearchConnection.isConfigured()`）。
pub fn is_web_search_connection_configured(conn: &WebSearchConnection) -> bool {
    match conn.engine {
        WebSearchEngine::Searxng => {
            let Ok(normalized) =
                validate_web_search_instance_url(WebSearchEngine::Searxng, &conn.instance_url)
            else {
                return false;
            };
            let Ok(parsed) = reqwest::Url::parse(&normalized) else {
                return false;
            };
            parsed.username().is_empty()
                && parsed.password().is_none()
                && parsed.query().is_none()
                && parsed.fragment().is_none()
        }
        WebSearchEngine::Zhipu => {
            !conn.api_key.trim().is_empty() && !conn.zhipu_engine.trim().is_empty()
        }
        WebSearchEngine::Brave | WebSearchEngine::Exa | WebSearchEngine::Deepseek => {
            !conn.api_key.trim().is_empty()
        }
    }
}

/// 判断单条联网搜索服务是否可作为独立工具动态注入（1:1 对齐 Kotlin `WebSearchService.isAvailable`）。
pub fn is_web_search_service_available(svc: &WebSearchService) -> bool {
    svc.enabled
        && is_valid_web_search_tool_name(svc.tool_name.trim())
        && is_web_search_connection_configured(&svc.connection)
}

fn format_search_request_error(engine_name: &str, err: &reqwest::Error) -> String {
    if err.is_builder() {
        format!("{engine_name} 搜索请求配置无效，请检查实例地址或 API Key 格式")
    } else {
        format!("{engine_name} 搜索请求失败：{err}")
    }
}

type WebSearchPersistFn = Arc<dyn Fn(&[WebSearchService]) -> Result<(), String> + Send + Sync>;

/// 联网搜索引擎配置与执行仓库（优先落盘 `mio.db` `server_setting`，兼容旧 `<data_dir>/web_search.json`，1:1 对齐 JVM `WebSearch.kt`）：
/// 支持 ZHIPU / BRAVE / EXA / DEEPSEEK / SEARXNG 五大引擎。
#[derive(Clone)]
pub struct WebSearchStore {
    file_path: Option<PathBuf>,
    on_save: Option<WebSearchPersistFn>,
    http: TracedHttpClient,
    services: Arc<Mutex<Vec<WebSearchService>>>,
}

impl WebSearchStore {
    pub fn open(file_path: impl Into<PathBuf>) -> Self {
        let file_path = file_path.into();
        let list: Vec<WebSearchService> =
            crate::workspace::read_json_bounded(&file_path).unwrap_or_default();
        Self::new_inner(Some(file_path), None, list)
    }

    pub fn open_with_backend(
        initial: Vec<WebSearchService>,
        on_save: WebSearchPersistFn,
    ) -> Self {
        Self::new_inner(None, Some(on_save), initial)
    }

    fn new_inner(
        file_path: Option<PathBuf>,
        on_save: Option<WebSearchPersistFn>,
        list: Vec<WebSearchService>,
    ) -> Self {
        let http = TracedHttpClient::from_client(
            reqwest::Client::builder()
                .connect_timeout(Duration::from_secs(12))
                .timeout(Duration::from_secs(25))
                .build()
                .expect("failed to build web search HTTP client"),
        );
        Self {
            file_path,
            on_save,
            http,
            services: Arc::new(Mutex::new(list)),
        }
    }

    pub fn with_wire_observer(mut self, observer: Option<WireLogObserver>) -> Self {
        self.http = self.http.with_observer(observer);
        self
    }

    fn save_locked(&self, list: &[WebSearchService]) -> Result<(), String> {
        if let Some(ref cb) = self.on_save {
            return cb(list);
        }
        if let Some(ref path) = self.file_path {
            return persist(path, list);
        }
        Ok(())
    }

    pub fn settings(&self) -> WebSearchSettings {
        WebSearchSettings {
            services: self.services.lock().expect("web search lock poisoned").clone(),
        }
    }

    pub fn save(&self, mut svc: WebSearchService) -> Result<WebSearchService, String> {
        let mut display_name = svc.display_name.trim().to_string();
        let tool_name = svc.tool_name.trim().to_string();
        if display_name.is_empty() && tool_name.is_empty() {
            return Err("INVALID_WEB_SEARCH: 搜索服务名称与工具名不能同时为空".to_string());
        }
        if !is_valid_web_search_tool_name(&tool_name) {
            return Err(
                "INVALID_WEB_SEARCH: 工具名须以英文字母开头，仅含字母、数字、下划线或连字符（最长 64 字符）"
                    .to_string(),
            );
        }
        if TOOL_DESCRIPTORS
            .iter()
            .any(|d| d.name.eq_ignore_ascii_case(&tool_name))
        {
            return Err(format!(
                "INVALID_WEB_SEARCH: 工具名 '{tool_name}' 与内置工具重名，请更换其他名称"
            ));
        }
        if display_name.is_empty() {
            display_name = tool_name.clone();
        }
        let normalized_url =
            validate_web_search_instance_url(svc.connection.engine, &svc.connection.instance_url)
                .map_err(|msg| format!("INVALID_WEB_SEARCH: {msg}"))?;
        svc.display_name = display_name;
        svc.tool_name = tool_name;
        svc.description = svc.description.trim().to_string();
        svc.connection.instance_url = normalized_url;
        if svc.id.trim().is_empty() {
            svc.id = uuid::Uuid::new_v4().to_string();
        } else {
            svc.id = svc.id.trim().to_string();
        }
        let mut guard = self.services.lock().expect("web search lock poisoned");
        if guard
            .iter()
            .any(|other| other.id != svc.id && other.tool_name.eq_ignore_ascii_case(&svc.tool_name))
        {
            return Err(format!(
                "INVALID_WEB_SEARCH: 工具名 '{}' 已被其他搜索服务占用，请更换名称",
                svc.tool_name
            ));
        }
        let mut next = guard.clone();
        if let Some(existing) = next.iter_mut().find(|s| s.id == svc.id) {
            *existing = svc.clone();
        } else {
            next.push(svc.clone());
        }
        self.save_locked(&next)?;
        *guard = next;
        Ok(svc)
    }

    pub fn available_services(&self) -> Vec<WebSearchService> {
        self.services
            .lock()
            .expect("web search lock poisoned")
            .iter()
            .filter(|s| is_web_search_service_available(s))
            .cloned()
            .collect()
    }

    pub fn find_available_by_tool_name(&self, tool_name: &str) -> Option<WebSearchService> {
        self.services
            .lock()
            .expect("web search lock poisoned")
            .iter()
            .find(|s| s.tool_name == tool_name && is_web_search_service_available(s))
            .cloned()
    }

    pub fn find_available_by_id(&self, id: &str) -> Option<WebSearchService> {
        self.services
            .lock()
            .expect("web search lock poisoned")
            .iter()
            .find(|s| s.id == id && is_web_search_service_available(s))
            .cloned()
    }

    pub fn set_enabled(&self, id: &str, enabled: bool) -> Result<bool, String> {
        let mut guard = self.services.lock().expect("web search lock poisoned");
        let mut next = guard.clone();
        if let Some(s) = next.iter_mut().find(|x| x.id == id) {
            s.enabled = enabled;
            self.save_locked(&next)?;
            *guard = next;
            return Ok(true);
        }
        Ok(false)
    }

    pub fn remove(&self, id: &str) -> Result<bool, String> {
        let mut guard = self.services.lock().expect("web search lock poisoned");
        let mut next = guard.clone();
        let before = next.len();
        next.retain(|x| x.id != id);
        if next.len() != before {
            self.save_locked(&next)?;
            *guard = next;
            return Ok(true);
        }
        Ok(false)
    }

    /// 直接按 `WebSearchConnection` 执行一次搜索（1:1 对齐 JVM `POST /api/v1/web-search/query`）。
    pub async fn search_with_connection(
        &self,
        conn: &WebSearchConnection,
        query: &str,
        limit: usize,
    ) -> WebSearchQueryResult {
        let trimmed_q = query.trim();
        if trimmed_q.is_empty() {
            return WebSearchQueryResult {
                query: String::new(),
                results: Vec::new(),
                error: Some("搜索关键词不能为空。".to_string()),
            };
        }
        let normalized_url =
            match validate_web_search_instance_url(conn.engine, &conn.instance_url) {
                Ok(url) => url,
                Err(err) => {
                    return WebSearchQueryResult {
                        query: trimmed_q.to_string(),
                        results: Vec::new(),
                        error: Some(err),
                    };
                }
            };
        let mut normalized_conn = conn.clone();
        normalized_conn.instance_url = normalized_url;
        let cap = limit.clamp(1, 20);
        let outcome = match normalized_conn.engine {
            WebSearchEngine::Zhipu => self.search_zhipu(&normalized_conn, trimmed_q, cap).await,
            WebSearchEngine::Brave => self.search_brave(&normalized_conn, trimmed_q, cap).await,
            WebSearchEngine::Exa => self.search_exa(&normalized_conn, trimmed_q, cap).await,
            WebSearchEngine::Deepseek => {
                self.search_deepseek(&normalized_conn, trimmed_q, cap).await
            }
            WebSearchEngine::Searxng => {
                self.search_searxng(&normalized_conn, trimmed_q, cap).await
            }
        };
        match outcome {
            Ok(results) => WebSearchQueryResult {
                query: trimmed_q.to_string(),
                results,
                error: None,
            },
            Err(err) => WebSearchQueryResult {
                query: trimmed_q.to_string(),
                results: Vec::new(),
                error: Some(err),
            },
        }
    }

    async fn search_zhipu(
        &self,
        conn: &WebSearchConnection,
        query: &str,
        limit: usize,
    ) -> Result<Vec<WebSearchHit>, String> {
        let url = if conn.instance_url.trim().is_empty() {
            "https://open.bigmodel.cn/api/paas/v4/web_search".to_string()
        } else {
            conn.instance_url.trim().to_string()
        };
        let engine = if conn.zhipu_engine.trim().is_empty() {
            "search_pro"
        } else {
            conn.zhipu_engine.trim()
        };
        let resp = self
            .http
            .post(&url)
            .bearer_auth(conn.api_key.trim())
            .json(&json!({
                "search_query": query,
                "search_engine": engine,
                "count": limit,
            }))
            .send()
            .await
            .map_err(|e| format_search_request_error("智谱", &e))?;
        if !resp.status().is_success() {
            return Err(format!("智谱搜索返回异常状态：{}", resp.status()));
        }
        let body: Value = resp.json_capped(8 * 1024 * 1024).await?;
        Ok(parse_hits(
            body.get("search_result"),
            "title",
            "link",
            "content",
            Some("publish_date"),
            limit,
        ))
    }

    async fn search_brave(
        &self,
        conn: &WebSearchConnection,
        query: &str,
        limit: usize,
    ) -> Result<Vec<WebSearchHit>, String> {
        let base = if conn.instance_url.trim().is_empty() {
            "https://api.search.brave.com/res/v1/web/search"
        } else {
            conn.instance_url.trim()
        };
        let resp = self
            .http
            .get(base)
            .header("Accept", "application/json")
            .header("X-Subscription-Token", conn.api_key.trim())
            .query(&[("q", query), ("count", &limit.to_string())])
            .send()
            .await
            .map_err(|e| format_search_request_error("Brave", &e))?;
        if !resp.status().is_success() {
            return Err(format!("Brave 返回异常状态：{}", resp.status()));
        }
        let body: Value = resp.json_capped(8 * 1024 * 1024).await?;
        let arr = body.get("web").and_then(|w| w.get("results"));
        Ok(parse_hits(arr, "title", "url", "description", Some("age"), limit))
    }

    async fn search_exa(
        &self,
        conn: &WebSearchConnection,
        query: &str,
        limit: usize,
    ) -> Result<Vec<WebSearchHit>, String> {
        let url = if conn.instance_url.trim().is_empty() {
            "https://api.exa.ai/search".to_string()
        } else {
            let trimmed = conn.instance_url.trim().trim_end_matches('/');
            if trimmed.ends_with("/search") {
                trimmed.to_string()
            } else {
                format!("{trimmed}/search")
            }
        };
        let resp = self
            .http
            .post(&url)
            .header("x-api-key", conn.api_key.trim())
            .json(&json!({
                "query": query,
                "numResults": limit,
                "contents": { "text": { "maxCharacters": 500 } }
            }))
            .send()
            .await
            .map_err(|e| format_search_request_error("Exa", &e))?;
        if !resp.status().is_success() {
            return Err(format!("Exa 返回异常状态：{}", resp.status()));
        }
        let body: Value = resp.json_capped(8 * 1024 * 1024).await?;
        Ok(parse_hits(
            body.get("results"),
            "title",
            "url",
            "text",
            Some("publishedDate"),
            limit,
        ))
    }

    async fn search_deepseek(
        &self,
        conn: &WebSearchConnection,
        query: &str,
        limit: usize,
    ) -> Result<Vec<WebSearchHit>, String> {
        let url = if conn.instance_url.trim().is_empty() {
            "https://api.deepseek.com/v1/tools/search".to_string()
        } else {
            conn.instance_url.trim().to_string()
        };
        let resp = self
            .http
            .post(&url)
            .bearer_auth(conn.api_key.trim())
            .json(&json!({ "query": query, "count": limit }))
            .send()
            .await
            .map_err(|e| format_search_request_error("DeepSeek", &e))?;
        if !resp.status().is_success() {
            return Err(format!("DeepSeek 返回异常状态：{}", resp.status()));
        }
        let body: Value = resp.json_capped(8 * 1024 * 1024).await?;
        if body.get("error").is_some_and(|v| !v.is_null()) {
            let detail = mio_llm::extract_error_detail(&body.to_string())
                .unwrap_or_else(|| "上游服务返回错误".to_string());
            return Err(format!("DeepSeek 搜索接口报错：{detail}"));
        }
        Ok(parse_hits(
            body.get("results").or_else(|| body.get("data")),
            "title",
            "url",
            "snippet",
            Some("date"),
            limit,
        ))
    }

    async fn search_searxng(
        &self,
        conn: &WebSearchConnection,
        query: &str,
        limit: usize,
    ) -> Result<Vec<WebSearchHit>, String> {
        let validated =
            validate_web_search_instance_url(WebSearchEngine::Searxng, &conn.instance_url)?;
        let trimmed = validated.trim_end_matches('/');
        let url = if trimmed.ends_with("/search") {
            trimmed.to_string()
        } else {
            format!("{trimmed}/search")
        };
        let resp = self
            .http
            .get(&url)
            .query(&[("q", query), ("format", "json")])
            .send()
            .await
            .map_err(|e| format_search_request_error("SearXNG", &e))?;
        if !resp.status().is_success() {
            return Err(format!("SearXNG 返回异常状态：{}", resp.status()));
        }
        let body: Value = resp.json_capped(8 * 1024 * 1024).await?;
        Ok(parse_hits(
            body.get("results"),
            "title",
            "url",
            "content",
            Some("publishedDate"),
            limit,
        ))
    }
}

fn parse_hits(
    arr: Option<&Value>,
    title_key: &str,
    url_key: &str,
    snippet_key: &str,
    published_key: Option<&str>,
    limit: usize,
) -> Vec<WebSearchHit> {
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
            let published_at = published_key
                .and_then(|k| obj.get(k))
                .and_then(Value::as_str)
                .map(|s| s.trim().to_string())
                .filter(|s| !s.is_empty());
            Some(WebSearchHit {
                title,
                url,
                snippet,
                published_at,
            })
        })
        .collect()
}

fn persist(path: &Path, list: &[WebSearchService]) -> Result<(), String> {
    let json = serde_json::to_string_pretty(list).map_err(|e| e.to_string())?;
    crate::workspace::atomic_write_bytes(path, json.as_bytes())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_service(id: &str, engine: WebSearchEngine, instance_url: &str) -> WebSearchService {
        WebSearchService {
            id: id.to_string(),
            display_name: "测试搜索".to_string(),
            tool_name: format!("ws_{id}"),
            description: "desc".to_string(),
            enabled: true,
            connection: WebSearchConnection {
                engine,
                api_key: String::new(),
                instance_url: instance_url.to_string(),
                zhipu_engine: "search_pro".to_string(),
            },
        }
    }

    #[test]
    fn validate_web_search_instance_url_accepts_valid_boundaries() {
        assert_eq!(
            validate_web_search_instance_url(
                WebSearchEngine::Searxng,
                "  https://searx.example.com  "
            )
            .unwrap(),
            "https://searx.example.com"
        );
        for valid in [
            "http://127.0.0.1:8080",
            "http://localhost:8080/search",
            "http://[::1]:8080",
        ] {
            assert_eq!(
                validate_web_search_instance_url(WebSearchEngine::Searxng, valid).unwrap(),
                valid
            );
        }
        for engine in [
            WebSearchEngine::Zhipu,
            WebSearchEngine::Brave,
            WebSearchEngine::Exa,
            WebSearchEngine::Deepseek,
        ] {
            assert_eq!(validate_web_search_instance_url(engine, "").unwrap(), "");
            assert_eq!(validate_web_search_instance_url(engine, "   ").unwrap(), "");
            assert_eq!(
                validate_web_search_instance_url(engine, "  https://proxy.example.com/search  ")
                    .unwrap(),
                "https://proxy.example.com/search"
            );
        }
    }

    #[test]
    fn validate_web_search_instance_url_rejects_malformed_counterexamples() {
        assert_eq!(
            validate_web_search_instance_url(WebSearchEngine::Searxng, "").unwrap_err(),
            "请填写 SearXNG 实例地址"
        );
        assert_eq!(
            validate_web_search_instance_url(WebSearchEngine::Searxng, "   ").unwrap_err(),
            "请填写 SearXNG 实例地址"
        );
        assert_eq!(
            validate_web_search_instance_url(WebSearchEngine::Searxng, "invalid-url").unwrap_err(),
            "SearXNG 实例地址 格式无效：必须是以 http:// 或 https:// 开头的完整地址"
        );
        assert_eq!(
            validate_web_search_instance_url(WebSearchEngine::Searxng, "ftp://searx.example.com")
                .unwrap_err(),
            "SearXNG 实例地址 格式无效：仅支持 http:// 或 https:// 协议（当前为 ftp://）"
        );
        assert_eq!(
            validate_web_search_instance_url(WebSearchEngine::Searxng, "https://a b.com")
                .unwrap_err(),
            "SearXNG 实例地址 格式无效：不能包含空格或换行"
        );
        let empty_host =
            validate_web_search_instance_url(WebSearchEngine::Searxng, "http://").unwrap_err();
        assert!(empty_host.contains("SearXNG 实例地址 格式无效"), "got {empty_host}");

        for engine in [
            WebSearchEngine::Zhipu,
            WebSearchEngine::Brave,
            WebSearchEngine::Exa,
            WebSearchEngine::Deepseek,
        ] {
            let err = validate_web_search_instance_url(engine, "invalid-url").unwrap_err();
            assert_eq!(
                err,
                "搜索引擎实例地址 格式无效：必须是以 http:// 或 https:// 开头的完整地址"
            );
        }
    }

    #[test]
    fn store_save_rejects_malformed_and_persists_trimmed_urls() {
        let store = WebSearchStore::open_with_backend(Vec::new(), Arc::new(|_| Ok(())));
        for bad in [
            "",
            "   ",
            "invalid-url",
            "ftp://searx.example.com",
            "http://",
            "https://a b.com",
        ] {
            let err = store
                .save(sample_service("bad", WebSearchEngine::Searxng, bad))
                .expect_err(&format!("must reject {bad:?}"));
            assert!(err.starts_with("INVALID_WEB_SEARCH: "), "got {err}");
        }
        let err = store
            .save(sample_service("bad-zhipu", WebSearchEngine::Zhipu, "invalid-url"))
            .expect_err("must reject non-searxng invalid custom URL");
        assert!(err.contains("搜索引擎实例地址 格式无效"), "got {err}");
        assert!(
            store.settings().services.is_empty(),
            "rejected saves must not mutate store"
        );

        let saved = store
            .save(sample_service(
                "ok-searx",
                WebSearchEngine::Searxng,
                "  https://searx.example.com  ",
            ))
            .unwrap();
        assert_eq!(saved.connection.instance_url, "https://searx.example.com");
        assert_eq!(
            store.settings().services[0].connection.instance_url,
            "https://searx.example.com"
        );
    }

    #[tokio::test]
    async fn search_with_connection_rejects_invalid_urls_without_builder_error() {
        let store = WebSearchStore::open_with_backend(Vec::new(), Arc::new(|_| Ok(())));
        for (engine, url, expected_fragment) in [
            (WebSearchEngine::Searxng, "", "请填写 SearXNG 实例地址"),
            (
                WebSearchEngine::Searxng,
                "invalid-url",
                "SearXNG 实例地址 格式无效",
            ),
            (
                WebSearchEngine::Searxng,
                "ftp://searx.example.com",
                "仅支持 http:// 或 https:// 协议",
            ),
            (
                WebSearchEngine::Zhipu,
                "invalid-url",
                "搜索引擎实例地址 格式无效",
            ),
        ] {
            let conn = WebSearchConnection {
                engine,
                api_key: String::new(),
                instance_url: url.to_string(),
                zhipu_engine: "search_pro".to_string(),
            };
            let res = store.search_with_connection(&conn, "mio", 3).await;
            assert!(res.results.is_empty());
            let err = res.error.expect("expected validation error");
            assert!(err.contains(expected_fragment), "got {err}");
            assert!(!err.contains("builder error"), "must not leak builder error: {err}");
        }
    }

    #[test]
    fn set_enabled_and_remove_preserve_memory_on_persist_failure() {
        let initial = vec![sample_service("s1", WebSearchEngine::Brave, "")];
        let store = WebSearchStore::open_with_backend(
            initial,
            Arc::new(|_| Err("disk full".to_string())),
        );
        assert!(store.set_enabled("s1", false).is_err());
        assert!(store.settings().services[0].enabled);

        assert!(store.remove("s1").is_err());
        assert_eq!(store.settings().services.len(), 1);
    }
}
