use crate::registry::{arg_str, arg_usize, Tool, ToolCallContext, ToolResult};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::ToolAccess;
use regex::Regex;
use serde_json::{json, Map, Value};
use std::sync::OnceLock;
use std::time::Duration;

const DEFAULT_UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36";
const ACCEPT_LANGUAGE: &str = "zh-CN,zh;q=0.9,en;q=0.8";
const DEFAULT_MAX_CHARS: usize = 16_000;

/// 全平台公共网页抓取与正文 Markdown 提取客户端（对齐 JVM `WebGrab` URL 闸门 + 403/429/503 预热重试）。
#[derive(Clone)]
pub struct WebGrabClient {
    http: reqwest::Client,
}

impl Default for WebGrabClient {
    fn default() -> Self {
        Self::new()
    }
}

impl WebGrabClient {
    pub fn new() -> Self {
        let http = reqwest::Client::builder()
            .connect_timeout(Duration::from_secs(12))
            .timeout(Duration::from_secs(25))
            .redirect(reqwest::redirect::Policy::limited(6))
            .build()
            .expect("failed to build web grab HTTP client");
        Self { http }
    }

    /// 抓取指定 URL 并将 HTML 清洗为可读 Markdown 正文（若遇 403/429/503 自动先访站点根拿 Cookie 重试一次）。
    pub async fn fetch_markdown(&self, raw_url: &str, max_chars: usize) -> Result<String, String> {
        let url = normalize_web_url(raw_url)
            .ok_or_else(|| format!("非法或不支持的网页地址（仅允许 http/https）：{raw_url}"))?;

        let (status, body, content_type) = self.fetch_once(&url, None).await?;
        let (final_status, final_body, final_ct) = if is_rejected_status(status) {
            if let Some(origin) = origin_of(&url) {
                let cookies = self.warm_up_origin(&origin).await;
                self.fetch_once(&url, cookies.as_deref()).await?
            } else {
                (status, body, content_type)
            }
        } else {
            (status, body, content_type)
        };

        if final_status >= 400 {
            return Err(rejection_hint(final_status));
        }

        let is_html = final_ct.to_ascii_lowercase().contains("html")
            || final_body.trim_start().starts_with('<');
        let cleaned = if is_html {
            html_to_markdown(&final_body)
        } else {
            final_body
        };

        let limit = max_chars.clamp(500, 64_000);
        let char_count = cleaned.chars().count();
        if char_count > limit {
            let truncated: String = cleaned.chars().take(limit).collect();
            Ok(format!(
                "{truncated}\n\n...（正文共 {char_count} 字符，已按上限 {limit} 字符截断）"
            ))
        } else {
            Ok(cleaned)
        }
    }

    async fn fetch_once(
        &self,
        url: &str,
        cookie_header: Option<&str>,
    ) -> Result<(u16, String, String), String> {
        let mut req = self
            .http
            .get(url)
            .header("User-Agent", DEFAULT_UA)
            .header("Accept-Language", ACCEPT_LANGUAGE)
            .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.8");
        if let Some(origin) = origin_of(url) {
            req = req.header("Referer", origin);
        }
        if let Some(cookie) = cookie_header.filter(|c| !c.is_empty()) {
            req = req.header("Cookie", cookie);
        }

        let resp = req
            .send()
            .await
            .map_err(|e| format!("网页抓取连接失败：{e}"))?;
        let status = resp.status().as_u16();
        let ct = resp
            .headers()
            .get(reqwest::header::CONTENT_TYPE)
            .and_then(|v| v.to_str().ok())
            .unwrap_or("")
            .to_string();
        let text = resp.text().await.unwrap_or_default();
        Ok((status, text, ct))
    }

    /// 预热站点根（不带 Referer 模拟地址栏首次进入），收集 `Set-Cookie` 供单次重试。
    async fn warm_up_origin(&self, origin: &str) -> Option<String> {
        let resp = self
            .http
            .get(origin)
            .header("User-Agent", DEFAULT_UA)
            .header("Accept-Language", ACCEPT_LANGUAGE)
            .send()
            .await
            .ok()?;
        let mut pairs = Vec::new();
        for val in resp.headers().get_all(reqwest::header::SET_COOKIE) {
            if let Ok(raw) = val.to_str() {
                if let Some(kv) = raw.split(';').next().map(str::trim) {
                    if !kv.is_empty() {
                        pairs.push(kv.to_string());
                    }
                }
            }
        }
        (!pairs.is_empty()).then(|| pairs.join("; "))
    }
}

/// URL 安全规范化闸门：仅放行 http/https，无协议默认补 https://，拒绝 javascript:/file:/data:。
pub fn normalize_web_url(raw: &str) -> Option<String> {
    let t = raw.trim();
    if t.is_empty() {
        return None;
    }
    let with_scheme = if t.len() >= 7 && t[..7].eq_ignore_ascii_case("http://")
        || t.len() >= 8 && t[..8].eq_ignore_ascii_case("https://")
    {
        t.to_string()
    } else if t.contains("://") || t.split('/').next().unwrap_or("").contains(':') {
        return None;
    } else {
        format!("https://{t}")
    };
    let (scheme, rest) = with_scheme.split_once("://")?;
    if rest.trim().is_empty() {
        return None;
    }
    Some(format!("{}://{}", scheme.to_ascii_lowercase(), rest))
}

pub fn origin_of(url: &str) -> Option<String> {
    let (scheme, rest) = url.split_once("://")?;
    let host_port = rest.split(['/', '?', '#']).next()?;
    if host_port.is_empty() {
        return None;
    }
    Some(format!("{}://{host_port}/", scheme.to_ascii_lowercase()))
}

fn is_rejected_status(status: u16) -> bool {
    matches!(status, 403 | 429 | 503)
}

fn rejection_hint(status: u16) -> String {
    match status {
        429 => "HTTP 429 请求过多：站点限流拦截了这次访问。".to_string(),
        403 => "HTTP 403 拒绝访问：站点的反爬策略拦住了这次访问。".to_string(),
        503 => "HTTP 503 服务不可用：站点前置防护（盾墙/人机校验）拦住了这次访问。".to_string(),
        _ => format!("HTTP {status}：站点未返回正常页面。"),
    }
}

/// 轻量纯 Rust HTML → 干净 Markdown 正文提取（剥离脚本/样式/导航/页脚，保留标题、列表、代码与链接）。
pub fn html_to_markdown(html: &str) -> String {
    static RE_STRIP_NOISE: OnceLock<Regex> = OnceLock::new();
    static RE_TITLE: OnceLock<Regex> = OnceLock::new();
    static RE_HEADING: OnceLock<Regex> = OnceLock::new();
    static RE_LINK: OnceLock<Regex> = OnceLock::new();
    static RE_LI: OnceLock<Regex> = OnceLock::new();
    static RE_BLOCK: OnceLock<Regex> = OnceLock::new();
    static RE_TAG: OnceLock<Regex> = OnceLock::new();
    static RE_BLANKS: OnceLock<Regex> = OnceLock::new();

    let title = RE_TITLE
        .get_or_init(|| Regex::new(r"(?is)<title[^>]*>(.*?)</title>").unwrap())
        .captures(html)
        .and_then(|c| c.get(1))
        .map(|m| decode_entities(m.as_str()).trim().to_string())
        .filter(|s| !s.is_empty());

    let mut text = RE_STRIP_NOISE
        .get_or_init(|| {
            Regex::new(r"(?is)<(script|style|noscript|svg|nav|footer|iframe)[^>]*>.*?</(script|style|noscript|svg|nav|footer|iframe)>")
                .unwrap()
        })
        .replace_all(html, "\n")
        .into_owned();

    // 标题 h1-h6
    text = RE_HEADING
        .get_or_init(|| Regex::new(r"(?is)<h([1-6])[^>]*>(.*?)</h[1-6]>").unwrap())
        .replace_all(&text, |caps: &regex::Captures<'_>| {
            let level = caps[1].parse::<usize>().unwrap_or(2).clamp(1, 6);
            let hashes = "#".repeat(level);
            format!("\n\n{hashes} {}\n\n", strip_tags(&caps[2]).trim())
        })
        .into_owned();

    // 超链接 <a href="...">text</a>
    text = RE_LINK
        .get_or_init(|| Regex::new(r#"(?is)<a[^>]*href=["']([^"']+)["'][^>]*>(.*?)</a>"#).unwrap())
        .replace_all(&text, |caps: &regex::Captures<'_>| {
            let href = caps[1].trim();
            let label = strip_tags(&caps[2]).trim().to_string();
            if label.is_empty() || href.starts_with("javascript:") {
                label
            } else {
                format!("[{label}]({href})")
            }
        })
        .into_owned();

    // 列表项
    text = RE_LI
        .get_or_init(|| Regex::new(r"(?is)<li[^>]*>(.*?)</li>").unwrap())
        .replace_all(&text, |caps: &regex::Captures<'_>| {
            format!("\n- {}", strip_tags(&caps[1]).trim())
        })
        .into_owned();

    // 段落/换行块级分隔
    text = RE_BLOCK
        .get_or_init(|| Regex::new(r"(?is)</?(p|div|section|article|br|tr|blockquote|pre)[^>]*>").unwrap())
        .replace_all(&text, "\n")
        .into_owned();

    // 清除剩余标签并解码 HTML 实体
    text = RE_TAG
        .get_or_init(|| Regex::new(r"(?s)<[^>]+>").unwrap())
        .replace_all(&text, "")
        .into_owned();
    text = decode_entities(&text);

    // 规范化空行
    let lines: Vec<&str> = text.lines().map(str::trim).collect();
    let joined = lines.join("\n");
    let compact = RE_BLANKS
        .get_or_init(|| Regex::new(r"\n{3,}").unwrap())
        .replace_all(joined.trim(), "\n\n")
        .into_owned();

    match title {
        Some(t) if !compact.starts_with(&format!("# {t}")) => format!("# {t}\n\n{compact}"),
        _ => compact,
    }
}

fn strip_tags(raw: &str) -> String {
    static RE: OnceLock<Regex> = OnceLock::new();
    let stripped = RE
        .get_or_init(|| Regex::new(r"(?s)<[^>]+>").unwrap())
        .replace_all(raw, "");
    decode_entities(&stripped)
}

fn decode_entities(s: &str) -> String {
    s.replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
}

/// 公共网页抓正文工具 `web_grab`。
pub struct WebGrabTool {
    pub client: WebGrabClient,
}

#[async_trait]
impl Tool for WebGrabTool {
    fn name(&self) -> &str {
        "web_grab"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "抓取指定 http/https 网页并将主体内容清洗为易读 Markdown 正文（自带 403/429 站点预热重试）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "url": { "type": "string", "description": "要抓取的网页 URL" },
                    "max_chars": { "type": "integer", "description": "最大返回字符数（默认 16000）" }
                },
                "required": ["url"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(url) = arg_str(args, "url") else {
            return ToolResult::err("缺少参数 url。");
        };
        let max_chars = arg_usize(args, "max_chars").unwrap_or(DEFAULT_MAX_CHARS);
        match self.client.fetch_markdown(url, max_chars).await {
            Ok(md) if md.trim().is_empty() => ToolResult::ok("页面可访问但未提取到可读文本内容。"),
            Ok(md) => ToolResult::ok(md),
            Err(e) => ToolResult::err(e),
        }
    }
}
