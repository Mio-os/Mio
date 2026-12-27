//! 垂直搜索公共工具组（1:1 对齐 JVM `MoegirlTools.kt` & `HanimeTools.kt`）：
//! - `moegirl` 组：`moegirl_search`、`moegirl_page`、`moegirl_sections`（MediaWiki API）
//! - `hanime` 组：`hanime_search`、`hanime_details`（支持实时读取 `ToolSettingsStore::hanime_cookie`）

use crate::registry::{
    arg_str, opt_positive_usize, Tool, ToolCallContext, ToolRegistry, ToolResult,
};
use async_trait::async_trait;
use mio_llm::{ToolDefinition, TracedHttpClient, WireLogObserver};
use mio_model::ToolAccess;
use regex::{Regex, RegexBuilder};
use serde_json::{json, Map, Value};
use std::sync::{Arc, OnceLock};
use std::time::Duration;

const MOEGIRL_API_BASE: &str = "https://moegirl.icu/api.php";
const MOEGIRL_SITE_BASE: &str = "https://moegirl.icu";
const HANIME_BASE_URL: &str = "https://hanime1.me";
const BROWSER_UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36";

pub type CookieProvider = Arc<dyn Fn() -> String + Send + Sync>;

pub fn register_vertical_search_tools(registry: &mut ToolRegistry, hanime_cookie: CookieProvider) {
    register_vertical_search_tools_with_observer(registry, hanime_cookie, None);
}

pub fn register_vertical_search_tools_with_observer(
    registry: &mut ToolRegistry,
    hanime_cookie: CookieProvider,
    observer: Option<WireLogObserver>,
) {
    let http = TracedHttpClient::new(
        reqwest::Client::builder()
            .connect_timeout(Duration::from_secs(15))
            .timeout(Duration::from_secs(20))
            .redirect(reqwest::redirect::Policy::limited(6))
            .build()
            .expect("failed to build vertical search HTTP client"),
        observer,
    );

    registry.register(Arc::new(MoegirlSearchTool { http: http.clone() }));
    registry.register(Arc::new(MoegirlPageTool { http: http.clone() }));
    registry.register(Arc::new(MoegirlSectionsTool { http: http.clone() }));
    registry.register(Arc::new(HanimeSearchTool {
        http: http.clone(),
        cookie: hanime_cookie.clone(),
    }));
    registry.register(Arc::new(HanimeDetailsTool {
        http,
        cookie: hanime_cookie,
    }));
}

// ── moegirl 组（3 件）─────────────────────────────────────────────────────────

struct MoegirlSearchTool {
    http: TracedHttpClient,
}

#[async_trait]
impl Tool for MoegirlSearchTool {
    fn name(&self) -> &str {
        "moegirl_search"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "搜索萌娘百科条目，返回标题、链接和摘要。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "keyword": { "type": "string", "description": "搜索关键词" },
                    "limit": { "type": "integer", "description": "返回结果数量，默认 5", "default": 5 }
                },
                "required": ["keyword"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(keyword) = arg_str(args, "keyword") else {
            return ToolResult::err("❌ 未提供搜索关键词");
        };
        let limit = opt_positive_usize(args, "limit").unwrap_or(5).clamp(1, 20);
        let raw = match moegirl_get(
            &self.http,
            &[
                ("action", "query"),
                ("format", "json"),
                ("list", "search"),
                ("srsearch", keyword),
                ("srlimit", &limit.to_string()),
                ("srprop", "snippet"),
            ],
        )
        .await
        {
            Ok(v) => v,
            Err(e) => return ToolResult::err(format!("❌ 请求萌娘百科失败：{e}")),
        };
        let data: Value = serde_json::from_str(&raw).unwrap_or_default();
        if data.get("error").is_some() {
            return ToolResult::err(format!("❌ API 错误: {raw}"));
        }
        let Some(items) = data["query"]["search"].as_array() else {
            return ToolResult::ok("❌ 未找到相关条目");
        };
        if items.is_empty() {
            return ToolResult::ok("❌ 未找到相关条目");
        }
        let mut out = String::from("🔍 萌娘百科搜索结果\n====================\n");
        for (i, item) in items.iter().enumerate() {
            let title = item["title"].as_str().unwrap_or("");
            let pageid = item["pageid"].as_i64().unwrap_or(0);
            let snippet = strip_html_tags(item["snippet"].as_str().unwrap_or(""));
            out.push_str(&format!(
                "\n{}. {}\n   页面ID: {}\n   链接: {}/index.php?curid={}\n   摘要: {}\n",
                i + 1,
                title,
                pageid,
                MOEGIRL_SITE_BASE,
                pageid,
                snippet
            ));
        }
        ToolResult::ok(out)
    }
}

struct MoegirlPageTool {
    http: TracedHttpClient,
}

#[async_trait]
impl Tool for MoegirlPageTool {
    fn name(&self) -> &str {
        "moegirl_page"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "读取萌娘百科页面内容和目录，按 max_length 限制正文长度。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "pageid": { "type": "integer", "description": "页面ID（与 title 二选一）" },
                    "title": { "type": "string", "description": "页面标题（与 pageid 二选一）" },
                    "max_length": { "type": "integer", "description": "最大返回字符数，默认 2000", "default": 2000 }
                }
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let pageid = args.get("pageid").and_then(Value::as_i64).unwrap_or(0);
        let title = arg_str(args, "title").unwrap_or("");
        let max_len = opt_positive_usize(args, "max_length").unwrap_or(2000).clamp(200, 32_000);
        if pageid == 0 && title.is_empty() {
            return ToolResult::err("❌ 请提供 pageid 或 title");
        }
        let pid_str = pageid.to_string();
        let mut params = vec![("action", "parse"), ("format", "json"), ("prop", "wikitext")];
        if pageid != 0 {
            params.push(("pageid", &pid_str));
        } else {
            params.push(("page", title));
        }
        let raw = match moegirl_get(&self.http, &params).await {
            Ok(v) => v,
            Err(e) => return ToolResult::err(format!("❌ 请求萌娘百科失败：{e}")),
        };
        let data: Value = serde_json::from_str(&raw).unwrap_or_default();
        if data.get("error").is_some() {
            return ToolResult::err(format!("❌ API 错误: {raw}"));
        }
        let Some(parse) = data.get("parse") else {
            return ToolResult::err("❌ 获取页面失败: 无 parse 数据");
        };
        let page_title = parse["title"]
            .as_str()
            .filter(|s| !s.is_empty())
            .unwrap_or(if !title.is_empty() { title } else { &pid_str });
        let content = parse["wikitext"]["*"].as_str().unwrap_or("");
        let cleaned = clean_wikitext(content);
        let toc = extract_headings(&cleaned);
        let total = cleaned.chars().count();
        let body: String = cleaned.chars().take(max_len).collect();
        let suffix = if total > max_len {
            format!("\n\n... (剩余 {} 字符)", total - max_len)
        } else {
            format!("\n\n(完整内容，共 {total} 字符)")
        };
        ToolResult::ok(format!("{toc}📖 {page_title}\n====================\n\n{body}{suffix}"))
    }
}

struct MoegirlSectionsTool {
    http: TracedHttpClient,
}

#[async_trait]
impl Tool for MoegirlSectionsTool {
    fn name(&self) -> &str {
        "moegirl_sections"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "读取萌娘百科页面中指定段落或模板的内容。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "pageid": { "type": "integer", "description": "页面ID" },
                    "title": { "type": "string", "description": "页面标题" },
                    "section_titles": { "type": "array", "items": { "type": "string" }, "description": "要提取的段落标题列表" },
                    "template_names": { "type": "array", "items": { "type": "string" }, "description": "要提取的模板名称列表" },
                    "max_length": { "type": "integer", "description": "最大返回字符数，默认 5000", "default": 5000 }
                }
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let pageid = args.get("pageid").and_then(Value::as_i64).unwrap_or(0);
        let title = arg_str(args, "title").unwrap_or("");
        let section_titles: Vec<String> = args
            .get("section_titles")
            .and_then(Value::as_array)
            .map(|a| a.iter().filter_map(|v| v.as_str().map(ToOwned::to_owned)).collect())
            .unwrap_or_default();
        let template_names: Vec<String> = args
            .get("template_names")
            .and_then(Value::as_array)
            .map(|a| a.iter().filter_map(|v| v.as_str().map(ToOwned::to_owned)).collect())
            .unwrap_or_default();
        let max_len = opt_positive_usize(args, "max_length").unwrap_or(5000).clamp(200, 32_000);

        if section_titles.is_empty() && template_names.is_empty() {
            return ToolResult::err("❌ 请提供 section_titles 或 template_names");
        }
        if pageid == 0 && title.is_empty() {
            return ToolResult::err("❌ 请提供 pageid 或 title");
        }
        let pid_str = pageid.to_string();
        let mut params = vec![("action", "parse"), ("format", "json"), ("prop", "wikitext")];
        if pageid != 0 {
            params.push(("pageid", &pid_str));
        } else {
            params.push(("page", title));
        }
        let raw = match moegirl_get(&self.http, &params).await {
            Ok(v) => v,
            Err(e) => return ToolResult::err(format!("❌ 请求萌娘百科失败：{e}")),
        };
        let data: Value = serde_json::from_str(&raw).unwrap_or_default();
        if data.get("error").is_some() {
            return ToolResult::err(format!("❌ API 错误: {raw}"));
        }
        let content = data["parse"]["wikitext"]["*"].as_str().unwrap_or("");
        let lines: Vec<&str> = content.lines().collect();
        static HEADING_RE: OnceLock<Regex> = OnceLock::new();
        let heading_re = HEADING_RE.get_or_init(|| Regex::new(r"^(=+)\s*(.*?)\s*=+\s*$").unwrap());
        let mut results = Vec::new();

        for st in &section_titles {
            let needle = st.to_ascii_lowercase();
            let mut found = false;
            let mut level = 0usize;
            let mut buf = Vec::new();
            for line in &lines {
                if let Some(caps) = heading_re.captures(line) {
                    let lvl = caps[1].len();
                    let h = caps[2].trim();
                    if !found && h.to_ascii_lowercase().contains(&needle) {
                        found = true;
                        level = lvl;
                        buf.push(format!("📖 {h}\n===================="));
                        continue;
                    }
                    if found && lvl <= level {
                        break;
                    }
                }
                if found {
                    buf.push((*line).to_string());
                }
            }
            if found {
                results.push(buf.join("\n"));
            }
        }
        for tn in template_names.iter().take(32) {
            let trimmed = tn.trim();
            if trimmed.is_empty() || trimmed.len() > 256 {
                continue;
            }
            let pat = format!(r"(?s)\{{\{{\s*{}.*?\}}\}}", regex::escape(trimmed));
            if let Ok(re) = RegexBuilder::new(&pat)
                .size_limit(256 * 1024)
                .dfa_size_limit(256 * 1024)
                .build()
            {
                for m in re.find_iter(content) {
                    results.push(format!("🔧 模板: {trimmed}\n====================\n\n{}", m.as_str()));
                }
            }
        }
        if results.is_empty() {
            return ToolResult::err("❌ 未找到匹配的标题或模板");
        }
        let combined = results.join("\n\n--------------------------------------------------\n\n");
        let total = combined.chars().count();
        if total > max_len {
            let cut: String = combined.chars().take(max_len).collect();
            ToolResult::ok(format!("{cut}\n\n... (剩余 {} 字符)", total - max_len))
        } else {
            ToolResult::ok(combined)
        }
    }
}

async fn moegirl_get(http: &TracedHttpClient, params: &[(&str, &str)]) -> Result<String, String> {
    let resp = http
        .get(MOEGIRL_API_BASE)
        .query(params)
        .header("User-Agent", BROWSER_UA)
        .header("Accept", "*/*")
        .send()
        .await
        .map_err(|e| e.to_string())?;
    resp.text_capped(4 * 1024 * 1024).await
}

fn clean_wikitext(text: &str) -> String {
    static RE_REF: OnceLock<Regex> = OnceLock::new();
    static RE_BOLD: OnceLock<Regex> = OnceLock::new();
    static RE_ITAL: OnceLock<Regex> = OnceLock::new();
    static RE_LINK2: OnceLock<Regex> = OnceLock::new();
    static RE_LINK1: OnceLock<Regex> = OnceLock::new();
    static RE_H2: OnceLock<Regex> = OnceLock::new();
    static RE_H3: OnceLock<Regex> = OnceLock::new();

    let s = RE_REF
        .get_or_init(|| Regex::new(r"(?s)<ref[^>]*>.*?</ref>").unwrap())
        .replace_all(text, "");
    let s = RE_BOLD
        .get_or_init(|| Regex::new(r"'''(.*?)'''").unwrap())
        .replace_all(&s, "**$1**");
    let s = RE_ITAL
        .get_or_init(|| Regex::new(r"''(.*?)''").unwrap())
        .replace_all(&s, "*$1*");
    let s = RE_LINK2
        .get_or_init(|| Regex::new(r"\[\[([^|\]]+)\|([^\]]+)\]\]").unwrap())
        .replace_all(&s, "[$2]($1)");
    let s = RE_LINK1
        .get_or_init(|| Regex::new(r"\[\[([^\]]+)\]\]").unwrap())
        .replace_all(&s, "[$1]($1)");
    let s = RE_H2
        .get_or_init(|| Regex::new(r"(?m)^==\s*(.*?)\s*==$").unwrap())
        .replace_all(&s, "## $1");
    RE_H3
        .get_or_init(|| Regex::new(r"(?m)^===\s*(.*?)\s*===$").unwrap())
        .replace_all(&s, "### $1")
        .into_owned()
}

fn extract_headings(text: &str) -> String {
    static RE_H: OnceLock<Regex> = OnceLock::new();
    let re = RE_H.get_or_init(|| Regex::new(r"(?m)^(#{1,6})\s+(.+)$").unwrap());
    let hits: Vec<_> = re.captures_iter(text).collect();
    if hits.is_empty() {
        return String::new();
    }
    let mut out = String::from("📋 页面目录\n====================\n");
    for caps in hits {
        let lvl = caps[1].len().saturating_sub(1);
        out.push_str(&format!("{}• {}\n", "  ".repeat(lvl), caps[2].trim()));
    }
    out.push('\n');
    out
}

fn strip_html_tags(raw: &str) -> String {
    static RE_TAG: OnceLock<Regex> = OnceLock::new();
    RE_TAG
        .get_or_init(|| Regex::new(r"<[^>]*>").unwrap())
        .replace_all(raw, "")
        .into_owned()
}

// ── hanime 组（2 件）──────────────────────────────────────────────────────────

struct HanimeSearchTool {
    http: TracedHttpClient,
    cookie: CookieProvider,
}

#[async_trait]
impl Tool for HanimeSearchTool {
    fn name(&self) -> &str {
        "hanime_search"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "Hanime 平台动漫搜索，支持按关键词、类型、排序、时长与分页筛选返回列表。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "query": { "type": "string", "description": "搜索关键词，留空 = 按筛选条件浏览" },
                    "genre": { "type": "string", "description": "影片类型，默认不限" },
                    "sort": { "type": "string", "description": "排序方式，默认站点排序" },
                    "duration": { "type": "string", "description": "影片时长，默认不限" },
                    "page": { "type": "integer", "description": "页码，默认 1", "default": 1 }
                }
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let query = arg_str(args, "query").unwrap_or("");
        let genre = arg_str(args, "genre").filter(|s| *s != "全部").unwrap_or("");
        let sort = arg_str(args, "sort").filter(|s| *s != "全部").unwrap_or("");
        let duration = arg_str(args, "duration").filter(|s| *s != "全部").unwrap_or("");
        let page = opt_positive_usize(args, "page").unwrap_or(1);
        let page_str = page.to_string();
        let cookie = (self.cookie)();

        let html = match hanime_get(
            &self.http,
            &format!("{HANIME_BASE_URL}/search"),
            &[
                ("query", query),
                ("genre", genre),
                ("sort", sort),
                ("duration", duration),
                ("page", &page_str),
            ],
            &cookie,
        )
        .await
        {
            Ok(h) => h,
            Err(e) => return ToolResult::err(format!("❌ 抓取失败: {e}")),
        };

        let items = parse_hanime_search(&html);
        if items.is_empty() {
            return ToolResult::ok("未找到符合条件的视频。");
        }
        let mut out = format!("🔍 Hanime1 搜索结果（第 {page} 页，共 {} 部）\n====================\n", items.len());
        for (i, (vid, title)) in items.iter().enumerate() {
            out.push_str(&format!(
                "\n{}. {}\n   视频ID: {}\n   链接: {}/watch?v={}\n",
                i + 1,
                title,
                vid,
                HANIME_BASE_URL,
                vid
            ));
        }
        out.push_str("\n（获取详情：调用 hanime_details，传入上面的链接或视频ID）");
        ToolResult::ok(out)
    }
}

struct HanimeDetailsTool {
    http: TracedHttpClient,
    cookie: CookieProvider,
}

#[async_trait]
impl Tool for HanimeDetailsTool {
    fn name(&self) -> &str {
        "hanime_details"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "按视频链接或 ID 获取 Hanime1 视频详情、播放链接及标签信息。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "video": { "type": "string", "description": "视频链接或纯数字 ID" }
                },
                "required": ["video"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(raw) = arg_str(args, "video") else {
            return ToolResult::err("❌ 缺少参数 video。");
        };
        let Some(vid) = extract_hanime_vid(raw) else {
            return ToolResult::err("❌ 无法识别视频 ID，请传入有效的视频链接或纯数字 ID。");
        };
        let cookie = (self.cookie)();
        let watch_url = format!("{HANIME_BASE_URL}/watch?v={vid}");
        let html = match hanime_get(&self.http, &watch_url, &[], &cookie).await {
            Ok(h) => h,
            Err(e) => return ToolResult::err(format!("❌ 详情解析失败: {e}")),
        };
        let title = extract_html_title(&html).unwrap_or_else(|| format!("Video #{vid}"));
        let desc = extract_meta_content(&html, "description").unwrap_or_default();
        let sources = extract_video_sources(&html);
        let mut out = format!(
            "📺 {title}\n====================\n视频ID: {vid}\n页面链接: {watch_url}\n"
        );
        if !sources.is_empty() {
            out.push_str("\n【播放直链】\n");
            for (res, url) in sources {
                out.push_str(&format!("  {res}: {url}\n"));
            }
        }
        if !desc.is_empty() {
            out.push_str(&format!("\n【简介】{desc}\n"));
        }
        ToolResult::ok(out)
    }
}

async fn hanime_get(
    http: &TracedHttpClient,
    url: &str,
    params: &[(&str, &str)],
    cookie: &str,
) -> Result<String, String> {
    let mut req = http
        .get(url)
        .query(params)
        .header("User-Agent", BROWSER_UA)
        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
        .header("Referer", format!("{HANIME_BASE_URL}/"));
    let clean_cookie: String = cookie
        .trim()
        .chars()
        .filter(|c| !matches!(c, '\r' | '\n' | '\0'))
        .collect();
    if !clean_cookie.is_empty() {
        req = req.header("Cookie", clean_cookie);
    }
    let resp = req.send().await.map_err(|e| e.to_string())?;
    let status = resp.status().as_u16();
    let body = resp.text_capped(4 * 1024 * 1024).await.unwrap_or_default();
    if status == 403 || status == 503 || body.contains("Just a moment") || body.contains("cf-chl") {
        return Err(format!(
            "被 Cloudflare 拦截（HTTP {status}）。请在「设置 → 工具集合 → 本地工具 → Hanime1」配置中粘贴浏览器 Cookie（含 cf_clearance）后重试"
        ));
    }
    if status >= 400 {
        return Err(format!("HTTP {status}"));
    }
    Ok(body)
}

fn parse_hanime_search(html: &str) -> Vec<(String, String)> {
    static RE_CARD: OnceLock<Regex> = OnceLock::new();
    let re = RE_CARD.get_or_init(|| {
        Regex::new(r#"href="[^"]*?/watch\?v=(\d+)"[^>]*?(?:title="([^"]+)")?"#).unwrap()
    });
    let mut seen = std::collections::HashSet::new();
    let mut out = Vec::new();
    for caps in re.captures_iter(html) {
        let vid = caps[1].to_string();
        if !seen.insert(vid.clone()) {
            continue;
        }
        let title = caps
            .get(2)
            .map(|m| m.as_str().trim().to_string())
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| format!("Video #{vid}"));
        out.push((vid, title));
        if out.len() >= 24 {
            break;
        }
    }
    out
}

fn extract_hanime_vid(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.chars().all(|c| c.is_ascii_digit()) && !trimmed.is_empty() {
        return Some(trimmed.to_string());
    }
    static RE_VID: OnceLock<Regex> = OnceLock::new();
    RE_VID
        .get_or_init(|| Regex::new(r"[?&]v=(\d+)").unwrap())
        .captures(trimmed)
        .map(|c| c[1].to_string())
}

fn extract_html_title(html: &str) -> Option<String> {
    static RE: OnceLock<Regex> = OnceLock::new();
    RE.get_or_init(|| Regex::new(r"(?is)<title[^>]*>(.*?)</title>").unwrap())
        .captures(html)
        .map(|c| strip_html_tags(&c[1]).trim().to_string())
        .filter(|s| !s.is_empty())
}

fn extract_meta_content(html: &str, name: &str) -> Option<String> {
    let pat = format!(r#"(?is)<meta[^>]+name=["']{}["'][^>]+content=["']([^"']+)["']"#, regex::escape(name));
    Regex::new(&pat)
        .ok()?
        .captures(html)
        .map(|c| c[1].trim().to_string())
        .filter(|s| !s.is_empty())
}

fn extract_video_sources(html: &str) -> Vec<(String, String)> {
    static RE_SRC: OnceLock<Regex> = OnceLock::new();
    let re = RE_SRC.get_or_init(|| {
        Regex::new(r#"(?is)<source[^>]+src=["']([^"']+)["'](?:[^>]+size=["'](\d+)["'])?"#).unwrap()
    });
    re.captures_iter(html)
        .map(|c| {
            let res = c
                .get(2)
                .map(|m| format!("{}p", m.as_str()))
                .unwrap_or_else(|| "default".to_string());
            (res, c[1].to_string())
        })
        .collect()
}
