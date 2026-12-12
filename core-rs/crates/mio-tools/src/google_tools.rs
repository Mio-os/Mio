//! 谷歌搜索公共工具组（1:1 对齐 JVM `GoogleSearchTools`/`GoogleImageTools`/`GoogleLensTool`）：
//! `google` 组：`google_search`、`google_news`、`google_images`、`google_lens`。
//! 桌面端存在 CDP 无头浏览器时优先走真浏览器页面提取（绕过静态 HTML 空白），否则自动回落纯 HTTP 抓取。

use crate::platform::BrowserBackend;
use crate::registry::{arg_str, arg_usize, Tool, ToolCallContext, ToolRegistry, ToolResult};
use crate::web_grab::html_to_markdown;
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::ToolAccess;
use serde_json::{json, Map, Value};
use std::sync::Arc;
use std::time::Duration;

const BROWSER_UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36";

pub fn register_google_tools(
    registry: &mut ToolRegistry,
    browser: Option<Arc<dyn BrowserBackend>>,
) {
    let grabber = Arc::new(GoogleGrabber::new(browser));
    registry.register(Arc::new(GoogleSearchTool {
        grabber: grabber.clone(),
    }));
    registry.register(Arc::new(GoogleNewsTool {
        grabber: grabber.clone(),
    }));
    registry.register(Arc::new(GoogleImagesTool {
        grabber: grabber.clone(),
    }));
    registry.register(Arc::new(GoogleLensTool { grabber }));
}

struct GoogleGrabber {
    browser: Option<Arc<dyn BrowserBackend>>,
    http: reqwest::Client,
}

impl GoogleGrabber {
    fn new(browser: Option<Arc<dyn BrowserBackend>>) -> Self {
        let http = reqwest::Client::builder()
            .connect_timeout(Duration::from_secs(12))
            .timeout(Duration::from_secs(25))
            .redirect(reqwest::redirect::Policy::limited(6))
            .build()
            .expect("failed to build google HTTP client");
        Self { browser, http }
    }

    async fn fetch_serp(&self, url: &str, eval_script: &str, fallback_title: &str) -> ToolResult {
        if let Some(ref browser) = self.browser {
            if browser.is_available() {
                if let Ok(tab) = browser.open(url).await {
                    let _ = browser.wait(1500).await;
                    let eval_res = browser.eval_js(Some(&tab.tab_id), eval_script).await;
                    let _ = browser.close(Some(&tab.tab_id)).await;
                    if let Ok(text) = eval_res {
                        let trimmed = text.trim();
                        if !trimmed.is_empty() && trimmed != "[]" && trimmed != "null" {
                            return ToolResult::ok(format!("{fallback_title}\n\n{trimmed}"));
                        }
                    }
                }
            }
        }
        // 回落纯 HTTP 请求提取
        match self
            .http
            .get(url)
            .header("User-Agent", BROWSER_UA)
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .send()
            .await
        {
            Ok(resp) if resp.status().is_success() => {
                let html = resp.text().await.unwrap_or_default();
                if html.contains("unusual traffic") || html.contains("/sorry/") {
                    return ToolResult::err(
                        "❌ Google 触发反爬校验（需在浏览器环境或代理网络下访问）。",
                    );
                }
                let md = html_to_markdown(&html);
                let cut: String = md.chars().take(6000).collect();
                if cut.trim().is_empty() {
                    ToolResult::ok(format!("{fallback_title}\n（未提取到有效条目）"))
                } else {
                    ToolResult::ok(format!("{fallback_title}\n\n{cut}"))
                }
            }
            Ok(resp) => ToolResult::err(format!("❌ Google 返回 HTTP {}", resp.status().as_u16())),
            Err(e) => ToolResult::err(format!("❌ 访问 Google 失败：{e}")),
        }
    }
}

fn url_encode(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    for b in raw.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                out.push(b as char);
            }
            b' ' => out.push('+'),
            _ => out.push_str(&format!("%{b:02X}")),
        }
    }
    out
}

fn serp_js(limit: usize) -> String {
    format!(
        r#"(() => {{
            const items = [];
            document.querySelectorAll('div.g, article, [data-hveid]').forEach(el => {{
                const a = el.querySelector('a[href^="http"]');
                const h = el.querySelector('h3, h4, [role="heading"]');
                if (!a || !h) return;
                const title = (h.innerText || '').trim();
                const href = a.href;
                if (!title || href.includes('google.com/search')) return;
                const snip = (el.innerText || '').replace(title, '').trim().slice(0, 220);
                if (!items.some(x => x.href === href)) items.push({{ title, href, snip }});
            }});
            return items.slice(0, {limit}).map((x, i) => `${{i+1}}. ${{x.title}}\n   ${{x.href}}\n   ${{x.snip}}`).join('\n\n');
        }})()"#
    )
}

fn images_js(limit: usize) -> String {
    format!(
        r#"(() => {{
            const out = [];
            document.querySelectorAll('img').forEach(img => {{
                const src = img.src || img.getAttribute('data-src') || '';
                const alt = (img.alt || '').trim();
                if (src.startsWith('http') && !src.includes('gstatic.com/ui') && img.width >= 60) {{
                    out.push(`${{out.length+1}}. ${{alt || 'Image'}} — ${{src}}`);
                }}
            }});
            return out.slice(0, {limit}).join('\n');
        }})()"#
    )
}

struct GoogleSearchTool {
    grabber: Arc<GoogleGrabber>,
}

#[async_trait]
impl Tool for GoogleSearchTool {
    fn name(&self) -> &str {
        "google_search"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "搜索 Google 网页，返回标题、链接和摘要，支持时间、站点、分页及语言地区筛选。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "query": { "type": "string", "description": "搜索关键词" },
                    "num_results": { "type": "integer", "description": "返回条数 1-10，默认 5" },
                    "time_range": { "type": "string", "enum": ["past_hour", "past_day", "past_week", "past_month", "past_year"] },
                    "site": { "type": "string", "description": "限定站点域名（如 github.com）" },
                    "page": { "type": "integer", "description": "结果页码 1-10，默认 1" },
                    "language": { "type": "string", "description": "语言代码（如 en/zh/ja）" },
                    "region": { "type": "string", "description": "地区代码（如 us/jp）" }
                },
                "required": ["query"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(query) = arg_str(args, "query") else {
            return ToolResult::err("❌ 未提供 query");
        };
        let num = arg_usize(args, "num_results").unwrap_or(5).clamp(1, 10);
        let page = arg_usize(args, "page").unwrap_or(1).clamp(1, 10);
        let effective_q = match arg_str(args, "site") {
            Some(site) => format!("site:{site} {query}"),
            None => query.to_string(),
        };
        let mut url = format!(
            "https://www.google.com/search?q={}&num={num}&start={}",
            url_encode(&effective_q),
            (page - 1) * num
        );
        if let Some(tr) = arg_str(args, "time_range") {
            let tbs = match tr {
                "past_hour" => Some("qdr:h"),
                "past_day" => Some("qdr:d"),
                "past_week" => Some("qdr:w"),
                "past_month" => Some("qdr:m"),
                "past_year" => Some("qdr:y"),
                _ => None,
            };
            if let Some(t) = tbs {
                url.push_str(&format!("&tbs={t}"));
            }
        }
        if let Some(lang) = arg_str(args, "language") {
            url.push_str(&format!("&hl={}", url_encode(lang)));
        }
        if let Some(reg) = arg_str(args, "region") {
            url.push_str(&format!("&gl={}", url_encode(reg)));
        }
        self.grabber
            .fetch_serp(&url, &serp_js(num), &format!("🔍 Google 网页搜索：{query}"))
            .await
    }
}

struct GoogleNewsTool {
    grabber: Arc<GoogleGrabber>,
}

#[async_trait]
impl Tool for GoogleNewsTool {
    fn name(&self) -> &str {
        "google_news"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "谷歌新闻搜索：返回近期相关新闻的标题、来源、时间与链接。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "query": { "type": "string", "description": "新闻搜索关键词" },
                    "num_results": { "type": "integer", "description": "返回条数 1-10，默认 5" }
                },
                "required": ["query"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(query) = arg_str(args, "query") else {
            return ToolResult::err("❌ 未提供 query");
        };
        let num = arg_usize(args, "num_results").unwrap_or(5).clamp(1, 10);
        let url = format!(
            "https://www.google.com/search?q={}&tbm=nws&num={num}",
            url_encode(query)
        );
        self.grabber
            .fetch_serp(&url, &serp_js(num), &format!("📰 Google 新闻搜索：{query}"))
            .await
    }
}

struct GoogleImagesTool {
    grabber: Arc<GoogleGrabber>,
}

#[async_trait]
impl Tool for GoogleImagesTool {
    fn name(&self) -> &str {
        "google_images"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "搜索 Google 图片，返回缩略图与原图链接，不返回图片本体。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "query": { "type": "string", "description": "图片搜索关键词" },
                    "num_results": { "type": "integer", "description": "返回条数 1-10，默认 5" }
                },
                "required": ["query"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(query) = arg_str(args, "query") else {
            return ToolResult::err("❌ 未提供 query");
        };
        let num = arg_usize(args, "num_results").unwrap_or(5).clamp(1, 10);
        let url = format!(
            "https://www.google.com/search?q={}&udm=2",
            url_encode(query)
        );
        self.grabber
            .fetch_serp(&url, &images_js(num), &format!("🖼️ Google 图片搜索：{query}"))
            .await
    }
}

struct GoogleLensTool {
    grabber: Arc<GoogleGrabber>,
}

#[async_trait]
impl Tool for GoogleLensTool {
    fn name(&self) -> &str {
        "google_lens"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "使用 Google Lens 以图搜索，返回图像概览、视觉匹配和商品结果（支持公网图片 URL）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "image_source": {
                        "type": "string",
                        "description": "公网图片 URL（http/https）"
                    }
                }
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(src) = arg_str(args, "image_source") else {
            return ToolResult::err("❌ 请提供公网图片 URL（image_source）。");
        };
        if !src.starts_with("http://") && !src.starts_with("https://") {
            return ToolResult::err(format!(
                "❌ 当前节点 google_lens 需提供公网 http(s) 图片链接，收到：{src}"
            ));
        }
        let url = format!("https://lens.google.com/uploadbyurl?url={}", url_encode(src));
        self.grabber
            .fetch_serp(&url, &serp_js(8), &format!("🔎 Google Lens 识图：{src}"))
            .await
    }
}
