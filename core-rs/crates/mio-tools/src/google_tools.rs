//! 谷歌搜索公共工具组（1:1 对齐 JVM `GoogleSearchTools`/`GoogleImageTools`/`GoogleLensTool`）：
//! `google` 组：`google_search`、`google_news`、`google_images`、`google_lens`。
//! 桌面端存在 CDP 无头浏览器时优先走真浏览器页面提取（绕过静态 HTML 空白），否则自动回落纯 HTTP 抓取。

use crate::platform::{BrowserBackend, WebGrabBackend};
use crate::registry::{
    arg_str, opt_positive_usize, Tool, ToolCallContext, ToolRegistry, ToolResult,
};
use crate::web_grab::html_to_markdown;
use async_trait::async_trait;
use base64::Engine;
use mio_llm::{ToolDefinition, TracedHttpClient, WireLogObserver};
use mio_model::ToolAccess;
use serde_json::{json, Map, Value};
use std::path::Path;
use std::sync::Arc;
use std::time::Duration;

/// 按会话 ID 与来源标识解析本地/图库/会话最新图片字节（供 `google_lens` 上传本地图）。
pub type LensImageResolver = Arc<dyn Fn(&str, &str) -> Option<Vec<u8>> + Send + Sync>;

const BROWSER_UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36";

pub fn register_google_tools(
    registry: &mut ToolRegistry,
    browser: Option<Arc<dyn BrowserBackend>>,
) {
    register_google_tools_with_backends(registry, browser, None, None, None);
}

pub fn register_google_tools_with_observer(
    registry: &mut ToolRegistry,
    browser: Option<Arc<dyn BrowserBackend>>,
    observer: Option<WireLogObserver>,
) {
    register_google_tools_with_backends(registry, browser, None, None, observer);
}

pub fn register_google_tools_with_backends(
    registry: &mut ToolRegistry,
    browser: Option<Arc<dyn BrowserBackend>>,
    web_grab: Option<Arc<dyn WebGrabBackend>>,
    image_resolver: Option<LensImageResolver>,
    observer: Option<WireLogObserver>,
) {
    let grabber = Arc::new(GoogleGrabber::new(browser, observer));
    registry.register(Arc::new(GoogleSearchTool {
        grabber: grabber.clone(),
    }));
    registry.register(Arc::new(GoogleNewsTool {
        grabber: grabber.clone(),
    }));
    registry.register(Arc::new(GoogleImagesTool {
        grabber: grabber.clone(),
    }));
    registry.register(Arc::new(GoogleLensTool {
        grabber,
        web_grab,
        image_resolver,
    }));
}

struct GoogleGrabber {
    browser: Option<Arc<dyn BrowserBackend>>,
    http: TracedHttpClient,
}

impl GoogleGrabber {
    fn new(browser: Option<Arc<dyn BrowserBackend>>, observer: Option<WireLogObserver>) -> Self {
        let http = TracedHttpClient::new(
            reqwest::Client::builder()
                .connect_timeout(Duration::from_secs(12))
                .timeout(Duration::from_secs(25))
                .redirect(reqwest::redirect::Policy::limited(6))
                .build()
                .expect("failed to build google HTTP client"),
            observer,
        );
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
                        let cleaned = unwrap_eval_text(&text);
                        if is_non_empty_serp_text(&cleaned) {
                            return ToolResult::ok(format!("{fallback_title}\n\n{cleaned}"));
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
                let html = resp.text_capped(4 * 1024 * 1024).await.unwrap_or_default();
                if is_google_antibot_text(&html) {
                    return ToolResult::err(
                        "❌ Google 触发反爬/人机校验（需在浏览器环境或代理网络下访问）。",
                    );
                }
                let md = html_to_markdown(&html);
                let cut: String = md.chars().take(6000).collect();
                if cut.trim().is_empty() {
                    ToolResult::err(format!(
                        "❌ {fallback_title} 未提取到有效结果（页面可能需要 JS 渲染或触发地区同意页）。"
                    ))
                } else {
                    ToolResult::ok(format!("{fallback_title}\n\n{cut}"))
                }
            }
            Ok(resp) => ToolResult::err(format!("❌ Google 返回 HTTP {}", resp.status().as_u16())),
            Err(e) => ToolResult::err(format!("❌ 访问 Google 失败：{e}")),
        }
    }

    async fn fetch_images(&self, url: &str, query: &str, limit: usize) -> ToolResult {
        let mut browser_reason: Option<String> = None;
        if let Some(ref browser) = self.browser {
            if browser.is_available() {
                match browser.open(url).await {
                    Ok(tab) => {
                        let _ = browser.wait(1800).await;
                        let eval_res = browser
                            .eval_js(Some(&tab.tab_id), &images_js(limit))
                            .await;
                        let _ = browser.close(Some(&tab.tab_id)).await;
                        match eval_res {
                            Ok(raw) => match format_images_payload(query, &raw) {
                                Ok(formatted) => return ToolResult::ok(formatted),
                                Err(reason) => browser_reason = Some(reason),
                            },
                            Err(e) => browser_reason = Some(format!("浏览器提取脚本失败：{e}")),
                        }
                    }
                    Err(e) => browser_reason = Some(format!("浏览器打开失败：{e}")),
                }
            }
        }
        // 浏览器不可用或未提取到时回落纯 HTTP 解析原图链接；仍为空则诚实返回错误而非静默空结果
        match self
            .http
            .get(url)
            .header("User-Agent", BROWSER_UA)
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .send()
            .await
        {
            Ok(resp) if resp.status().is_success() => {
                let html = resp.text_capped(4 * 1024 * 1024).await.unwrap_or_default();
                if is_google_antibot_text(&html) {
                    return ToolResult::err(
                        "❌ Google 图片触发反爬/人机校验（需在浏览器环境或代理网络下访问）。",
                    );
                }
                let urls = extract_http_image_urls_from_html(&html, limit);
                if !urls.is_empty() {
                    let lines: Vec<String> = urls
                        .into_iter()
                        .enumerate()
                        .map(|(i, u)| format!("{}. {u}", i + 1))
                        .collect();
                    return ToolResult::ok(format!(
                        "🖼️ Google 图片搜索：{query}\n\n{}",
                        lines.join("\n")
                    ));
                }
                let detail = browser_reason
                    .map(|r| format!("（{r}）"))
                    .unwrap_or_else(|| "（页面未返回可解析的 http 图片链接，可能触发同意页或仅返回加密缩略图）".into());
                ToolResult::err(format!("❌ Google 图片搜索「{query}」未提取到结果{detail}"))
            }
            Ok(resp) => ToolResult::err(format!("❌ Google 图片返回 HTTP {}", resp.status().as_u16())),
            Err(e) => {
                let extra = browser_reason.map(|r| format!("；浏览器：{r}")).unwrap_or_default();
                ToolResult::err(format!("❌ 访问 Google 图片失败：{e}{extra}"))
            }
        }
    }
}

fn unwrap_eval_text(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.starts_with('"') && trimmed.ends_with('"') {
        if let Ok(s) = serde_json::from_str::<String>(trimmed) {
            return s.trim().to_string();
        }
    }
    trimmed.to_string()
}

fn is_non_empty_serp_text(cleaned: &str) -> bool {
    !cleaned.is_empty() && cleaned != "[]" && cleaned != "null" && cleaned != "{}"
}

fn is_google_antibot_text(text: &str) -> bool {
    let lower = text.to_ascii_lowercase();
    lower.contains("unusual traffic")
        || lower.contains("/sorry/")
        || lower.contains("detected unusual traffic")
        || lower.contains("before you continue to google")
}

fn format_images_payload(query: &str, raw: &str) -> Result<String, String> {
    let cleaned = unwrap_eval_text(raw);
    if !is_non_empty_serp_text(&cleaned) {
        return Err("浏览器提取结果为空".into());
    }
    if let Ok(v) = serde_json::from_str::<Value>(&cleaned) {
        if let Some(items) = v.get("results").and_then(Value::as_array) {
            if !items.is_empty() {
                let mut lines = Vec::with_capacity(items.len());
                for (idx, item) in items.iter().enumerate() {
                    let title = item
                        .get("title")
                        .and_then(Value::as_str)
                        .map(str::trim)
                        .filter(|s| !s.is_empty())
                        .unwrap_or("Image");
                    let full = item.get("url").and_then(Value::as_str).unwrap_or("");
                    let thumb = item.get("thumbnail").and_then(Value::as_str).unwrap_or("");
                    if !full.is_empty() && !thumb.is_empty() && full != thumb {
                        lines.push(format!("{}. {title}\n   原图：{full}\n   缩略图：{thumb}", idx + 1));
                    } else {
                        let link = if !full.is_empty() { full } else { thumb };
                        lines.push(format!("{}. {title} — {link}", idx + 1));
                    }
                }
                return Ok(format!("🖼️ Google 图片搜索：{query}\n\n{}", lines.join("\n")));
            }
        }
        let raw_text = v.get("raw").and_then(Value::as_str).unwrap_or("");
        if is_google_antibot_text(raw_text) {
            return Err("Google 触发反爬校验或地区同意页".into());
        }
        let preview: String = raw_text.trim().chars().take(120).collect();
        return Err(if preview.is_empty() {
            "页面未包含可解析的图片结果".into()
        } else {
            format!("未匹配到图片元素（页面摘录：{preview}）")
        });
    }
    Ok(format!("🖼️ Google 图片搜索：{query}\n\n{cleaned}"))
}

fn extract_http_image_urls_from_html(html: &str, limit: usize) -> Vec<String> {
    let mut out = Vec::new();
    let mut rest = html;
    while let Some(pos) = rest.find("https://") {
        let slice = &rest[pos..];
        let end = slice
            .find(['"', '\'', '<', '>', ' ', '\\', ')', ']'])
            .unwrap_or(slice.len());
        let candidate = &slice[..end];
        let lower = candidate.to_ascii_lowercase();
        let is_img = lower.contains(".jpg")
            || lower.contains(".jpeg")
            || lower.contains(".png")
            || lower.contains(".webp")
            || lower.contains("encrypted-tbn0.gstatic.com/images");
        let is_ui = lower.contains("gstatic.com/ui")
            || lower.contains("google.com/images/branding")
            || lower.contains("favicon");
        if is_img && !is_ui && !out.iter().any(|x| x == candidate) {
            out.push(candidate.to_string());
            if out.len() >= limit {
                break;
            }
        }
        rest = &slice[end.max(8)..];
    }
    out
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
            const out = {{ results: [], raw: '' }};
            const seen = new Set();
            const push = (title, thumb, full) => {{
                const key = full || thumb;
                if (!key || seen.has(key) || out.results.length >= {limit}) return;
                seen.add(key);
                out.results.push({{ title: (title || '').trim(), thumbnail: thumb || '', url: full || thumb }});
            }};
            // 1. 优先提取 Google 图片卡片链接（对齐 JVM GoogleScript.images：解码 /imgres?imgurl= 原图链接）
            document.querySelectorAll('div[data-id] a[href*="/imgres"], a[href*="/imgres"]').forEach(a => {{
                if (out.results.length >= {limit}) return;
                const img = a.querySelector('img');
                const thumb = img ? (img.src || img.getAttribute('data-src') || img.getAttribute('data-iurl') || '') : '';
                let full = '';
                try {{
                    const u = new URL(a.href, location.origin);
                    full = u.searchParams.get('imgurl') || '';
                }} catch (_) {{}}
                const httpThumb = thumb.startsWith('http') ? thumb : '';
                if (full.startsWith('http') || httpThumb) {{
                    push(img ? img.alt : (a.innerText || ''), httpThumb, full.startsWith('http') ? full : httpThumb);
                }}
            }});
            // 2. 回退提取主图区可见 http(s) 图片（兼容 udm=2 新版 DOM）
            if (out.results.length === 0) {{
                document.querySelectorAll('#islrg img, #search img, #rso img, div[data-attrid] img, img').forEach(img => {{
                    if (out.results.length >= {limit}) return;
                    const src = img.src || img.getAttribute('data-src') || img.getAttribute('data-iurl') || '';
                    if (!src.startsWith('http') || src.includes('gstatic.com/ui') || src.includes('google.com/images/branding')) return;
                    const w = img.naturalWidth || img.width || 0;
                    const h = img.naturalHeight || img.height || 0;
                    if (w < 50 || h < 50) return;
                    push(img.alt || '', src, src);
                }});
            }}
            if (out.results.length === 0) {{
                const main = document.querySelector('#islrg, #search, [role="main"], body');
                if (main) out.raw = (main.innerText || '').slice(0, 600);
            }}
            return JSON.stringify(out);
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
        let num = opt_positive_usize(args, "num_results").unwrap_or(5).clamp(1, 10);
        let page = opt_positive_usize(args, "page").unwrap_or(1).clamp(1, 10);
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
            let tbs = match tr.trim().to_ascii_lowercase().as_str() {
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
        let num = opt_positive_usize(args, "num_results").unwrap_or(5).clamp(1, 10);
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
        let num = opt_positive_usize(args, "num_results").unwrap_or(5).clamp(1, 10);
        let url = format!(
            "https://www.google.com/search?q={}&udm=2",
            url_encode(query)
        );
        self.grabber.fetch_images(&url, query, num).await
    }
}

struct GoogleLensTool {
    grabber: Arc<GoogleGrabber>,
    web_grab: Option<Arc<dyn WebGrabBackend>>,
    image_resolver: Option<LensImageResolver>,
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
        let supports_upload = self.web_grab.is_some();
        let desc = if supports_upload {
            "使用 Google Lens 以图搜索，返回图像概览、视觉匹配和商品结果（支持公网图片 URL、latest 会话最新图、图库引用、本地路径或 data:image Base64）。"
        } else {
            "使用 Google Lens 以图搜索，返回图像概览、视觉匹配和商品结果（支持公网图片 URL）。"
        };
        ToolDefinition {
            name: self.name().into(),
            description: desc.into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "image_source": {
                        "type": "string",
                        "description": if supports_upload {
                            "图片源：公网 http(s) URL、latest（当前会话最新图片）、图库引用、本地路径或 data:image Base64（省略默认为 latest）"
                        } else {
                            "公网图片 URL（http/https）"
                        }
                    }
                }
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let raw_src = arg_str(args, "image_source").unwrap_or("latest");
        if mio_model::has_http_scheme(raw_src) {
            let url = format!(
                "https://lens.google.com/uploadbyurl?url={}",
                url_encode(raw_src)
            );
            return self
                .grabber
                .fetch_serp(&url, &serp_js(8), &format!("🔎 Google Lens 识图：{raw_src}"))
                .await;
        }
        let Some(ref uploader) = self.web_grab else {
            return ToolResult::err(format!(
                "❌ 当前节点 google_lens 需提供公网 http(s) 图片链接，收到：{raw_src}"
            ));
        };
        let bytes = match resolve_lens_image_bytes(
            raw_src,
            ctx,
            self.image_resolver.as_ref(),
        ) {
            Ok(b) => b,
            Err(e) => return ToolResult::err(format!("❌ {e}")),
        };
        match uploader.google_lens_upload(&bytes).await {
            Ok(text) if !text.trim().is_empty() => {
                ToolResult::ok(format!("🔎 Google Lens 识图（{raw_src}）：\n\n{text}"))
            }
            Ok(_) => ToolResult::ok("🔎 Google Lens 未返回可识别结果。"),
            Err(e) => ToolResult::err(format!("❌ Google Lens 上传识图失败：{e}")),
        }
    }
}

fn resolve_lens_image_bytes(
    src: &str,
    ctx: &ToolCallContext,
    resolver: Option<&LensImageResolver>,
) -> Result<Vec<u8>, String> {
    const MAX_BYTES: usize = 8 * 1024 * 1024;
    if let Some(rest) = mio_model::strip_prefix_ignore_ascii_case(src, "data:") {
        let (_, b64) = mio_model::split_once_ignore_ascii_case(rest, ";base64,")
            .ok_or_else(|| "data: URI 缺少 ;base64, 段".to_string())?;
        let trimmed = b64.trim();
        let max_b64_len = (MAX_BYTES / 3 + 2) * 4;
        if trimmed.is_empty() || trimmed.len() > max_b64_len {
            return Err("图片大小不合法或超过 8MB 上限".to_string());
        }
        let bytes = base64::engine::general_purpose::STANDARD
            .decode(trimmed)
            .map_err(|e| format!("图片 Base64 解码失败：{e}"))?;
        if bytes.is_empty() || bytes.len() > MAX_BYTES {
            return Err("图片大小不合法或超过 8MB 上限".to_string());
        }
        if mio_llm::multimodal::sniff_valid_image_mime(&bytes).is_none() {
            return Err("data: URI 内容不是有效的图片格式".to_string());
        }
        return Ok(bytes);
    }
    if let Some(res) = resolver {
        if let Some(bytes) = res(&ctx.session_id, src) {
            if !bytes.is_empty() && bytes.len() <= MAX_BYTES {
                return Ok(bytes);
            }
        }
    }
    let stripped = mio_llm::util::strip_file_uri(src);
    if stripped.is_empty() {
        return Err(format!(
            "无法解析图片来源「{src}」（支持公网 URL、latest、图库引用、工作区内图片路径或 data:image Base64）"
        ));
    }
    let raw_path = Path::new(&stripped);
    let candidate = if raw_path.is_absolute() {
        raw_path.to_path_buf()
    } else {
        ctx.workspace_root.join(raw_path)
    };
    // 严格锁定工作区根目录围栏：canonicalize 消解 .. 与符号链接，禁止读取工作区外任意宿主机文件。
    if let (Ok(canon_ws), Ok(canon_cand)) = (
        std::fs::canonicalize(&ctx.workspace_root),
        std::fs::canonicalize(&candidate),
    ) {
        if mio_model::path_starts_with_os(&canon_cand, &canon_ws) && canon_cand.is_file() {
            use std::io::Read;
            let file = std::fs::File::open(&canon_cand)
                .map_err(|e| format!("读取工作区图片失败：{e}"))?;
            let mut bytes = Vec::new();
            file.take((MAX_BYTES as u64) + 1)
                .read_to_end(&mut bytes)
                .map_err(|e| format!("读取工作区图片失败：{e}"))?;
            if bytes.is_empty() || bytes.len() > MAX_BYTES {
                return Err("本地图片为空或超过 8MB 上限".to_string());
            }
            if mio_llm::multimodal::sniff_valid_image_mime(&bytes).is_none() {
                return Err("拒绝读取非有效图片魔数的本地文件".to_string());
            }
            return Ok(bytes);
        }
    }
    Err(format!(
        "无法解析图片来源「{src}」（支持公网 URL、latest、图库引用、工作区内图片路径或 data:image Base64）"
    ))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn format_images_payload_extracts_imgurl_and_errors_honestly_on_empty_or_blocked() {
        let ok_raw = r#"{"results":[{"title":"Rust Logo","thumbnail":"https://encrypted-tbn0.gstatic.com/images?q=1","url":"https://example.com/rust.png"}],"raw":""}"#;
        let out = format_images_payload("rust", ok_raw).expect("should parse valid image results");
        assert!(out.contains("Rust Logo"));
        assert!(out.contains("https://example.com/rust.png"));

        // 双重引号空串必须判定为失败而非静默空成功
        assert!(format_images_payload("rust", "\"\"").is_err());

        // 空 results + 反爬文本必须明确报反爬错误
        let blocked = r#"{"results":[],"raw":"Our systems have detected unusual traffic from your computer network"}"#;
        let err = format_images_payload("rust", blocked).unwrap_err();
        assert!(err.contains("反爬"), "unexpected error: {err}");
    }

    #[test]
    fn html_fallback_extracts_real_images_and_skips_branding() {
        let html = r#"<img src="https://www.google.com/images/branding/logo.png"><img src="https://encrypted-tbn0.gstatic.com/images?q=tbn:abc"><img src="https://cdn.example.com/cat.jpg">"#;
        let urls = extract_http_image_urls_from_html(html, 5);
        assert_eq!(
            urls,
            vec![
                "https://encrypted-tbn0.gstatic.com/images?q=tbn:abc",
                "https://cdn.example.com/cat.jpg",
            ]
        );
    }

    #[test]
    fn resolve_lens_image_bytes_enforces_workspace_containment_and_magic_bytes() {
        const MINIMAL_PNG: &[u8] = &[
            0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, b'I', b'H',
            b'D', b'R',
        ];
        let root = std::env::temp_dir().join(format!("mio-lens-sec-{}", uuid::Uuid::new_v4()));
        let ws = root.join("ws");
        std::fs::create_dir_all(&ws).unwrap();
        let outside_png = root.join("outside.png");
        let inside_png = ws.join("ok.png");
        let inside_secret = ws.join("secret.env");
        std::fs::write(&outside_png, MINIMAL_PNG).unwrap();
        std::fs::write(&inside_png, MINIMAL_PNG).unwrap();
        std::fs::write(&inside_secret, b"API_KEY=super-secret-value").unwrap();

        let ctx = ToolCallContext {
            workspace_root: ws.clone(),
            ..ToolCallContext::default()
        };

        // 1. 绝对路径逃逸工作区（哪怕是合法 PNG）必须拒绝
        assert!(
            resolve_lens_image_bytes(outside_png.to_str().unwrap(), &ctx, None).is_err(),
            "outside-workspace absolute path must be rejected"
        );
        // 2. 相对路径 `..` 穿越出工作区必须拒绝
        assert!(
            resolve_lens_image_bytes("../outside.png", &ctx, None).is_err(),
            "parent traversal escaping workspace must be rejected"
        );
        // 3. 工作区内非图片密钥文件必须因魔数校验拒绝
        let secret_err = resolve_lens_image_bytes("secret.env", &ctx, None).unwrap_err();
        assert!(secret_err.contains("魔数"), "unexpected err: {secret_err}");
        // 4. 工作区内合法 PNG 放行
        let ok = resolve_lens_image_bytes("ok.png", &ctx, None).expect("valid workspace png");
        assert_eq!(ok, MINIMAL_PNG);

        let _ = std::fs::remove_dir_all(&root);
    }
}
