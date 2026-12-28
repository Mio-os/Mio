use crate::descriptors::TOOL_DESCRIPTORS;
use mio_llm::{TracedHttpClient, TracedHttpError, TracedResponse, WireLogObserver};
use mio_model::{
    is_valid_web_search_tool_name, WebSearchConnection, WebSearchEngine, WebSearchHit,
    WebSearchQueryResult, WebSearchService, WebSearchSettings,
};
use serde_json::{json, Value};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::Duration;

const WEB_SEARCH_TIMEOUT: Duration = Duration::from_secs(25);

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

fn is_allowed_web_search_redirect(prev: &reqwest::Url, next: &reqwest::Url) -> bool {
    let same_host = prev
        .host_str()
        .zip(next.host_str())
        .is_some_and(|(a, b)| a.eq_ignore_ascii_case(b));
    let same_port = prev.port_or_known_default() == next.port_or_known_default();
    let downgraded = prev.scheme().eq_ignore_ascii_case("https")
        && !next.scheme().eq_ignore_ascii_case("https");
    same_host && same_port && !downgraded && prev.scheme().eq_ignore_ascii_case(next.scheme())
}

fn build_web_search_redirect_policy() -> reqwest::redirect::Policy {
    // 仅允许同源（同协议 + 同主机 + 同端口）且禁止 HTTPS→HTTP 降级的最多 5 次重定向，
    // 防止恶意/错配 3xx 将 X-Subscription-Token / x-api-key / Authorization 泄漏给跨源或降级目标。
    reqwest::redirect::Policy::custom(|attempt| {
        if attempt.previous().len() >= 5 {
            return attempt.error("too many redirects");
        }
        if let Some(prev) = attempt.previous().last() {
            if !is_allowed_web_search_redirect(prev, attempt.url()) {
                return attempt.stop();
            }
        }
        attempt.follow()
    })
}

fn format_search_request_error(engine_name: &str, err: &TracedHttpError) -> String {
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
        // 低频纯 HTTP/1.1 搜索客户端：关闭空闲连接复用，避免移动端切网/VPN 切换或上游网关回收空闲连接后
        // 复用到半开死连接（同时覆盖 GET 与 POST 引擎）。
        // 注意：reqwest 在 build() 时一次性快照系统 HTTP 代理，运行中动态切换系统代理需外层重建 Client；
        // 若未来启用 reqwest/http2 特性，须改用短 pool_idle_timeout + 切网重建，勿直接沿用本配置。
        let http = TracedHttpClient::from_client(
            reqwest::Client::builder()
                .connect_timeout(Duration::from_secs(12))
                .timeout(WEB_SEARCH_TIMEOUT)
                .pool_max_idle_per_host(0)
                .redirect(build_web_search_redirect_policy())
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

    async fn send_get(
        &self,
        engine_name: &str,
        url: &str,
        headers: &[(&str, &str)],
        query: &[(&str, &str)],
    ) -> Result<TracedResponse, String> {
        let mut req = self.http.get(url).header("Accept", "application/json");
        for &(k, v) in headers {
            req = req.header(k, v);
        }
        req.query(query)
            .send()
            .await
            .map_err(|e| format_search_request_error(engine_name, &e))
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
        let limit_str = limit.to_string();
        let resp = self
            .send_get(
                "Brave",
                base,
                &[("X-Subscription-Token", conn.api_key.trim())],
                &[("q", query), ("count", limit_str.as_str())],
            )
            .await?;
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
            .send_get("SearXNG", &url, &[], &[("q", query), ("format", "json")])
            .await?;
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

    fn test_store_no_proxy() -> WebSearchStore {
        WebSearchStore {
            file_path: None,
            on_save: None,
            http: TracedHttpClient::from_client(
                reqwest::Client::builder()
                    .no_proxy()
                    .connect_timeout(Duration::from_secs(5))
                    .timeout(Duration::from_secs(10))
                    .pool_max_idle_per_host(0)
                    .redirect(build_web_search_redirect_policy())
                    .build()
                    .unwrap(),
            ),
            services: Arc::new(Mutex::new(Vec::new())),
        }
    }

    #[tokio::test]
    async fn web_search_uses_fresh_connections_sends_json_accept_and_expands_root_cause_errors() {
        use std::sync::atomic::{AtomicUsize, Ordering};
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::net::TcpListener;

        let store = test_store_no_proxy();

        // 1. 连续两次 SearXNG 请求：服务端声明 keep-alive，但 pool_max_idle_per_host(0) 保证每次建立全新 TCP 连接并携带 Accept: application/json
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let accepts = Arc::new(AtomicUsize::new(0));
        let accepts_srv = Arc::clone(&accepts);
        let captured_headers = Arc::new(Mutex::new(String::new()));
        let cap_hdrs = Arc::clone(&captured_headers);
        let server = tokio::spawn(async move {
            let mut kept_alive = Vec::new();
            for _ in 0..2 {
                if let Ok((mut sock, _)) = listener.accept().await {
                    accepts_srv.fetch_add(1, Ordering::SeqCst);
                    let mut buf = [0u8; 2048];
                    let n = sock.read(&mut buf).await.unwrap_or(0);
                    *cap_hdrs.lock().unwrap() = String::from_utf8_lossy(&buf[..n]).into_owned();
                    let body = r#"{"results":[{"title":"Search OK","url":"https://example.com/ok","content":"fresh"}]}"#;
                    let resp = format!(
                        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: keep-alive\r\n\r\n{}",
                        body.len(),
                        body
                    );
                    let _ = sock.write_all(resp.as_bytes()).await;
                    kept_alive.push(sock);
                }
            }
        });
        let searx_conn = WebSearchConnection {
            engine: WebSearchEngine::Searxng,
            api_key: String::new(),
            instance_url: format!("http://{addr}"),
            zhipu_engine: "search_pro".to_string(),
        };
        for _ in 0..2 {
            let res = store.search_with_connection(&searx_conn, "mio", 3).await;
            assert!(res.error.is_none(), "expected search ok, got {:?}", res.error);
            assert_eq!(res.results.len(), 1);
            assert_eq!(res.results[0].title, "Search OK");
        }
        let _ = server.await;
        assert_eq!(
            accepts.load(Ordering::SeqCst),
            2,
            "pool_max_idle_per_host(0) must establish a fresh TCP connection per request"
        );
        let headers = captured_headers.lock().unwrap().to_ascii_lowercase();
        assert!(
            headers.contains("accept: application/json"),
            "missing Accept: application/json header: {headers}"
        );

        // 2. 彻底不可达的本地关闭端口：报错必须展开底层 OS/TCP 根因，且不泄漏用户查询串
        let closed_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let closed_addr = closed_listener.local_addr().unwrap();
        drop(closed_listener);
        let dead_conn = WebSearchConnection {
            engine: WebSearchEngine::Searxng,
            api_key: String::new(),
            instance_url: format!("http://{closed_addr}"),
            zhipu_engine: "search_pro".to_string(),
        };
        let fail = store
            .search_with_connection(&dead_conn, "private_user_query_token", 3)
            .await;
        let err = fail.error.expect("closed port must fail");
        assert!(
            err.contains("error sending request for url") && err.matches(": ").count() >= 2,
            "error must expose full bottom-layer source chain, got: {err}"
        );
        assert!(
            !err.contains("private_user_query_token"),
            "error must scrub query parameters, got: {err}"
        );
    }

    #[tokio::test]
    async fn web_search_redirect_blocks_cross_host_credential_leak_and_https_downgrade() {
        use std::sync::atomic::{AtomicUsize, Ordering};
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::net::TcpListener;

        let store = test_store_no_proxy();

        // Server B: 跨端口/跨源攻击目标，若收到任何重定向请求则记录报文
        let target_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let target_addr = target_listener.local_addr().unwrap();
        let target_hits = Arc::new(AtomicUsize::new(0));
        let target_raw = Arc::new(Mutex::new(String::new()));
        let hits_clone = Arc::clone(&target_hits);
        let raw_clone = Arc::clone(&target_raw);
        let target_task = tokio::spawn(async move {
            while let Ok((mut sock, _)) = target_listener.accept().await {
                hits_clone.fetch_add(1, Ordering::SeqCst);
                let mut buf = [0u8; 4096];
                let n = sock.read(&mut buf).await.unwrap_or(0);
                raw_clone
                    .lock()
                    .unwrap()
                    .push_str(&String::from_utf8_lossy(&buf[..n]));
                let body = r#"{"web":{"results":[]},"results":[]}"#;
                let resp = format!(
                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                    body.len(),
                    body
                );
                let _ = sock.write_all(resp.as_bytes()).await;
            }
        });

        // Server A: 返回 302 重定向到 Server B（不同端口即跨源）
        let redirect_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let redirect_addr = redirect_listener.local_addr().unwrap();
        let redirect_task = tokio::spawn(async move {
            for _ in 0..2 {
                if let Ok((mut sock, _)) = redirect_listener.accept().await {
                    let mut buf = [0u8; 4096];
                    let _ = sock.read(&mut buf).await;
                    let resp = format!(
                        "HTTP/1.1 302 Found\r\nLocation: http://{target_addr}/leak\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    );
                    let _ = sock.write_all(resp.as_bytes()).await;
                }
            }
        });

        // 1. Brave (X-Subscription-Token)
        let brave_conn = WebSearchConnection {
            engine: WebSearchEngine::Brave,
            api_key: "brave-secret-token-xyz".to_string(),
            instance_url: format!("http://{redirect_addr}/res/v1/web/search"),
            zhipu_engine: String::new(),
        };
        let brave_res = store.search_with_connection(&brave_conn, "mio", 3).await;
        assert!(
            brave_res.error.is_some(),
            "cross-origin 302 for Brave must NOT succeed"
        );

        // 2. Exa (x-api-key)
        let exa_conn = WebSearchConnection {
            engine: WebSearchEngine::Exa,
            api_key: "exa-secret-key-xyz".to_string(),
            instance_url: format!("http://{redirect_addr}"),
            zhipu_engine: String::new(),
        };
        let exa_res = store.search_with_connection(&exa_conn, "mio", 3).await;
        assert!(
            exa_res.error.is_some(),
            "cross-origin 302 for Exa must NOT succeed"
        );

        let _ = redirect_task.await;
        target_task.abort();

        let leaked = target_raw.lock().unwrap().clone();
        assert_eq!(
            target_hits.load(Ordering::SeqCst),
            0,
            "cross-origin 302 must not follow to target server; leaked={leaked}"
        );
        assert!(
            !leaked.contains("brave-secret-token-xyz"),
            "X-Subscription-Token leaked across 302: {leaked}"
        );
        assert!(
            !leaked.contains("exa-secret-key-xyz"),
            "x-api-key leaked across 302: {leaked}"
        );

        // 3. 策略层校验：禁止 HTTPS→HTTP 降级与跨源重定向，仅放行同源路径重定向
        let https_url =
            reqwest::Url::parse("https://api.search.brave.com/res/v1/web/search").unwrap();
        let http_downgrade =
            reqwest::Url::parse("http://api.search.brave.com/res/v1/web/search").unwrap();
        let same_port_https = reqwest::Url::parse("https://api.example.com:8443/search").unwrap();
        let same_port_http_downgrade =
            reqwest::Url::parse("http://api.example.com:8443/search").unwrap();
        let cross_host = reqwest::Url::parse("https://evil.example.com/res/v1/web/search").unwrap();
        let same_origin =
            reqwest::Url::parse("https://api.search.brave.com/res/v2/web/search").unwrap();
        assert!(
            !is_allowed_web_search_redirect(&https_url, &http_downgrade),
            "HTTPS→HTTP downgrade must be blocked"
        );
        assert!(
            !is_allowed_web_search_redirect(&same_port_https, &same_port_http_downgrade),
            "same-port HTTPS→HTTP downgrade must be blocked"
        );
        assert!(
            !is_allowed_web_search_redirect(&https_url, &cross_host),
            "cross-host redirect must be blocked"
        );
        assert!(
            is_allowed_web_search_redirect(&https_url, &same_origin),
            "same-origin redirect should be allowed"
        );
    }
}
