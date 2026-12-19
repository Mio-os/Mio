use crate::platform::WebGrabBackend;
use crate::registry::{arg_str, opt_positive_usize, Tool, ToolCallContext, ToolResult};
use async_trait::async_trait;
use mio_llm::{ToolDefinition, TracedHttpClient, WireLogObserver};
use mio_model::ToolAccess;
use regex::{Regex, RegexBuilder};
use serde_json::{json, Map, Value};
use std::sync::{Arc, OnceLock};
use std::time::Duration;

const DEFAULT_UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36";
const ACCEPT_LANGUAGE: &str = "zh-CN,zh;q=0.9,en;q=0.8";
const DEFAULT_MAX_CHARS: usize = 24_000;
/// 原始网页流式下载物理上限（10 MiB，防超大二进制响应 OOM，见 `docs/specs/agent-limits.md`）。
const MAX_DOWNLOAD_BYTES: usize = 10 * 1024 * 1024;

/// 全平台公共网页抓取与正文 Markdown 提取客户端（对齐 JVM `WebGrab` URL 闸门 + 403/429/503 预热重试）。
#[derive(Clone)]
pub struct WebGrabClient {
    http: TracedHttpClient,
}

impl Default for WebGrabClient {
    fn default() -> Self {
        Self::new()
    }
}

impl WebGrabClient {
    pub fn new() -> Self {
        // 禁用自动重定向，逐跳执行公网 SSRF 校验，阻断 302 跳转至 127.0.0.1 / 169.254.169.254。
        let http = TracedHttpClient::from_client(
            reqwest::Client::builder()
                .connect_timeout(Duration::from_secs(12))
                .timeout(Duration::from_secs(25))
                .redirect(reqwest::redirect::Policy::none())
                .build()
                .expect("failed to build web grab HTTP client"),
        );
        Self { http }
    }

    pub fn with_wire_observer(mut self, observer: Option<WireLogObserver>) -> Self {
        self.http = self.http.with_observer(observer);
        self
    }

    /// 抓取指定 URL 并按 format（`markdown`/`html`/`text`）返回正文（若遇 403/429/503 自动先访站点根拿 Cookie 重试一次）。
    pub async fn fetch_formatted(
        &self,
        raw_url: &str,
        format: &str,
        max_chars: usize,
    ) -> Result<String, String> {
        self.fetch_formatted_impl(raw_url, format, max_chars, true).await
    }

    async fn fetch_formatted_impl(
        &self,
        raw_url: &str,
        format: &str,
        max_chars: usize,
        enforce_ssrf: bool,
    ) -> Result<String, String> {
        let url = normalize_web_url(raw_url)
            .ok_or_else(|| format!("非法或不支持的网页地址（仅允许 http/https）：{raw_url}"))?;

        let (status, body, content_type) = self.fetch_once(&url, None, enforce_ssrf).await?;
        let (final_status, final_body, final_ct) = if is_rejected_status(status) {
            if let Some(origin) = origin_of(&url) {
                let cookies = self.warm_up_origin(&origin, enforce_ssrf).await;
                self.fetch_once(&url, cookies.as_deref(), enforce_ssrf).await?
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
        let cleaned = match format.trim().to_ascii_lowercase().as_str() {
            "html" => final_body,
            "text" => {
                if is_html {
                    html_to_plain_text(&final_body)
                } else {
                    final_body
                }
            }
            _ => {
                if is_html {
                    html_to_markdown(&final_body)
                } else {
                    final_body
                }
            }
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

    pub async fn fetch_markdown(&self, raw_url: &str, max_chars: usize) -> Result<String, String> {
        self.fetch_formatted(raw_url, "markdown", max_chars).await
    }

    async fn fetch_once(
        &self,
        url: &str,
        cookie_header: Option<&str>,
        enforce_ssrf: bool,
    ) -> Result<(u16, String, String), String> {
        let mut current = reqwest::Url::parse(url)
            .map_err(|e| format!("网页地址解析失败（{url}）：{e}"))?;
        if enforce_ssrf {
            validate_public_web_url(&current).await?;
        }
        let mut active_cookie = cookie_header.filter(|c| !c.is_empty()).map(str::to_string);
        let mut resp = None;
        for hop in 0..=6 {
            let mut req = self
                .http
                .get(current.as_str())
                .header("User-Agent", DEFAULT_UA)
                .header("Accept-Language", ACCEPT_LANGUAGE)
                .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.8");
            if let Some(origin) = origin_of(current.as_str()) {
                req = req.header("Referer", origin);
            }
            if let Some(cookie) = active_cookie.as_deref() {
                req = req.header("Cookie", cookie);
            }
            let r = req
                .send()
                .await
                .map_err(|e| format!("网页抓取连接失败：{e}"))?;
            if r.status().is_redirection() {
                if hop == 6 {
                    return Err("网页重定向次数过多（>6 次）".to_string());
                }
                let loc = r
                    .headers()
                    .get(reqwest::header::LOCATION)
                    .and_then(|v| v.to_str().ok())
                    .ok_or_else(|| "网页重定向缺少 Location 头".to_string())?;
                let next = current
                    .join(loc.trim())
                    .map_err(|e| format!("网页重定向目标非法（{loc}）：{e}"))?;
                if enforce_ssrf {
                    validate_public_web_url(&next).await?;
                }
                if next.origin() != current.origin() {
                    active_cookie = None;
                }
                current = next;
                continue;
            }
            resp = Some(r);
            break;
        }
        let mut resp = resp.ok_or_else(|| "网页抓取未收到响应".to_string())?;
        let status = resp.status().as_u16();
        let ct = resp
            .headers()
            .get(reqwest::header::CONTENT_TYPE)
            .and_then(|v| v.to_str().ok())
            .unwrap_or("")
            .to_string();
        if let Some(cl) = resp
            .headers()
            .get(reqwest::header::CONTENT_LENGTH)
            .and_then(|v| v.to_str().ok())
            .and_then(|s| s.trim().parse::<usize>().ok())
        {
            if cl > MAX_DOWNLOAD_BYTES {
                return Err(format!(
                    "网页响应体过大（{cl} 字节，超过 10 MiB 物理下载上限），已拒绝加载。"
                ));
            }
        }
        let mut buf = Vec::new();
        while let Some(chunk) = resp
            .chunk()
            .await
            .map_err(|e| format!("读取网页内容中断：{e}"))?
        {
            let remaining = MAX_DOWNLOAD_BYTES.saturating_sub(buf.len());
            if remaining == 0 {
                break;
            }
            if chunk.len() <= remaining {
                buf.extend_from_slice(&chunk);
            } else {
                buf.extend_from_slice(&chunk[..remaining]);
                break;
            }
        }
        let text = String::from_utf8_lossy(&buf).into_owned();
        Ok((status, text, ct))
    }

    /// 预热站点根（不带 Referer 模拟地址栏首次进入），收集 `Set-Cookie` 供单次重试。
    async fn warm_up_origin(&self, origin: &str, enforce_ssrf: bool) -> Option<String> {
        let parsed = reqwest::Url::parse(origin).ok()?;
        if enforce_ssrf {
            validate_public_web_url(&parsed).await.ok()?;
        }
        let resp = self
            .http
            .get(parsed.as_str())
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
    let bytes = t.as_bytes();
    let with_scheme = if bytes
        .get(..7)
        .is_some_and(|p| p.eq_ignore_ascii_case(b"http://"))
        || bytes
            .get(..8)
            .is_some_and(|p| p.eq_ignore_ascii_case(b"https://"))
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
            let lower = href.to_ascii_lowercase();
            let unsafe_scheme = lower.starts_with("javascript:")
                || lower.starts_with("vbscript:")
                || lower.starts_with("data:");
            if label.is_empty() || unsafe_scheme {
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

/// 纯 Rust HTML → 干净纯文本提取（不注入任何 `#` / `[text](url)` / `- ` Markdown 语法）。
pub fn html_to_plain_text(html: &str) -> String {
    static RE_NOISE: OnceLock<Regex> = OnceLock::new();
    static RE_BLOCK: OnceLock<Regex> = OnceLock::new();
    static RE_TAG: OnceLock<Regex> = OnceLock::new();
    static RE_BLANKS: OnceLock<Regex> = OnceLock::new();

    let mut text = RE_NOISE
        .get_or_init(|| {
            Regex::new(r"(?is)<(script|style|noscript|svg|nav|footer|iframe)[^>]*>.*?</(script|style|noscript|svg|nav|footer|iframe)>")
                .unwrap()
        })
        .replace_all(html, "\n")
        .into_owned();
    text = RE_BLOCK
        .get_or_init(|| Regex::new(r"(?is)</?(p|div|section|article|br|tr|li|h[1-6]|blockquote|pre)[^>]*>").unwrap())
        .replace_all(&text, "\n")
        .into_owned();
    text = RE_TAG
        .get_or_init(|| Regex::new(r"(?s)<[^>]+>").unwrap())
        .replace_all(&text, "")
        .into_owned();
    text = decode_entities(&text);
    let lines: Vec<&str> = text.lines().map(str::trim).collect();
    let joined = lines.join("\n");
    RE_BLANKS
        .get_or_init(|| Regex::new(r"\n{3,}").unwrap())
        .replace_all(joined.trim(), "\n\n")
        .into_owned()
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

/// 公共网页抓正文工具 `url_content`（1:1 对齐 JVM `WebPageFetcher.kt`；注入宿主机离屏浏览器抓取后端时优先走真 JS 渲染）。
pub struct WebGrabTool {
    pub client: WebGrabClient,
    pub backend: Option<Arc<dyn WebGrabBackend>>,
}

#[async_trait]
impl Tool for WebGrabTool {
    fn name(&self) -> &str {
        "url_content"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "读取已知具体 URL 的网页正文（返回 Markdown/HTML/纯文本，支持截取与筛选）。只做单页抓取；找网址或查资料请先用搜索工具。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "url": { "type": "string", "description": "要抓取的网址（可省略 https://）" },
                    "format": {
                        "type": "string",
                        "enum": ["markdown", "html", "text"],
                        "description": "返回格式，默认 markdown"
                    },
                    "slice": {
                        "type": "string",
                        "description": "截取范围：2000 = 从头取 2000 字符；1000-3000 = 区间。省略 = 全文"
                    },
                    "script": {
                        "type": "string",
                        "description": "对截取后的文本再做筛选：line:10-20 取行区间；/正则/ 或 regex:正则 取匹配"
                    }
                },
                "required": ["url"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(url) = arg_str(args, "url") else {
            return ToolResult::err("缺少参数 url。");
        };
        let format = arg_str(args, "format").unwrap_or("markdown");
        if !matches!(format.to_ascii_lowercase().as_str(), "markdown" | "html" | "text") {
            return ToolResult::err(format!("format 只支持 markdown / html / text，收到：{format}"));
        }
        let max_chars = opt_positive_usize(args, "max_chars").unwrap_or(DEFAULT_MAX_CHARS);
        let raw = if let Some(ref backend) = self.backend {
            let normalized = normalize_web_url(url)
                .ok_or_else(|| format!("非法或不支持的网页地址（仅允许 http/https）：{url}"));
            let url_ok = match normalized {
                Ok(u) => u,
                Err(e) => return ToolResult::err(e),
            };
            let parsed_url = match reqwest::Url::parse(&url_ok) {
                Ok(u) => u,
                Err(e) => return ToolResult::err(format!("网页地址解析失败（{url_ok}）：{e}")),
            };
            // 离屏 WebView / 宿主机后端前同样强制走统一公网 SSRF 闸门，防内网/回环/云元数据探测。
            if let Err(e) = validate_public_web_url(&parsed_url).await {
                return ToolResult::err(e);
            }
            match backend.fetch_page(&url_ok, format).await {
                Ok(rendered) if !rendered.trim().is_empty() => {
                    let limit = max_chars.clamp(500, 64_000);
                    let count = rendered.chars().count();
                    if count > limit {
                        let truncated: String = rendered.chars().take(limit).collect();
                        format!("{truncated}\n\n...（正文共 {count} 字符，已按上限 {limit} 字符截断）")
                    } else {
                        rendered
                    }
                }
                _ => match self.client.fetch_formatted(url, format, max_chars).await {
                    Ok(t) => t,
                    Err(e) => return ToolResult::err(e),
                },
            }
        } else {
            match self.client.fetch_formatted(url, format, max_chars).await {
                Ok(t) => t,
                Err(e) => return ToolResult::err(e),
            }
        };
        let sliced = match arg_str(args, "slice") {
            Some(spec) => match apply_slice(&raw, spec) {
                Ok(v) => v,
                Err(e) => return ToolResult::err(e),
            },
            None => raw,
        };
        let final_text = match arg_str(args, "script") {
            Some(sc) => match apply_script_filter(&sliced, sc) {
                Ok(v) => v,
                Err(e) => return ToolResult::err(e),
            },
            None => sliced,
        };
        if final_text.trim().is_empty() {
            ToolResult::ok("页面可访问但未提取到可读文本内容。")
        } else {
            ToolResult::ok(final_text)
        }
    }
}

pub fn apply_slice(text: &str, spec: &str) -> Result<String, String> {
    let s = spec.trim();
    if s.is_empty() {
        return Ok(text.to_string());
    }
    let chars: Vec<char> = text.chars().collect();
    let total = chars.len();
    if let Some((a, b)) = s.split_once('-') {
        let start = if a.trim().is_empty() {
            0
        } else {
            a.trim()
                .parse::<usize>()
                .map_err(|_| format!("slice 参数非法：{spec}"))?
        };
        let end = if b.trim().is_empty() {
            total
        } else {
            b.trim()
                .parse::<usize>()
                .map_err(|_| format!("slice 参数非法：{spec}"))?
        };
        let lo = start.min(total);
        let hi = end.min(total).max(lo);
        Ok(chars[lo..hi].iter().collect())
    } else {
        let count = s
            .parse::<usize>()
            .map_err(|_| format!("slice 参数非法：{spec}"))?;
        Ok(chars[..count.min(total)].iter().collect())
    }
}

pub fn apply_script_filter(text: &str, script: &str) -> Result<String, String> {
    let sc = script.trim();
    if sc.is_empty() {
        return Ok(text.to_string());
    }
    if let Some(rest) = sc.strip_prefix("line:") {
        let (a, b) = rest
            .split_once('-')
            .ok_or_else(|| format!("line 筛选格式应为 line:起-止，收到：{sc}"))?;
        let start = a
            .trim()
            .parse::<usize>()
            .map_err(|_| format!("line 起始行非法：{sc}"))?
            .max(1);
        let end = if b.trim().is_empty() {
            usize::MAX
        } else {
            b.trim()
                .parse::<usize>()
                .map_err(|_| format!("line 结束行非法：{sc}"))?
        };
        let lines: Vec<&str> = text
            .lines()
            .enumerate()
            .filter_map(|(i, l)| {
                let ln = i + 1;
                (ln >= start && ln <= end).then_some(l)
            })
            .collect();
        return Ok(lines.join("\n"));
    }
    let pattern = if let Some(rest) = sc.strip_prefix("regex:") {
        let p = rest.trim();
        if p.is_empty() {
            return Err(format!("regex 筛选表达式不能为空：{sc}"));
        }
        p.to_string()
    } else if sc.starts_with('/') {
        let Some(last) = sc.rfind('/').filter(|&i| i > 0) else {
            return Err(format!(
                "script 仅支持 line:起-止、/正则/ 或 regex:正则，收到：{sc}"
            ));
        };
        let body = &sc[1..last];
        if body.is_empty() {
            return Err(format!("正则筛选内容不能为空：{sc}"));
        }
        let flags = &sc[last + 1..];
        if flags.contains('i') {
            format!("(?i){body}")
        } else {
            body.to_string()
        }
    } else {
        return Err(format!(
            "script 仅支持 line:起-止、/正则/ 或 regex:正则，收到：{sc}"
        ));
    };
    if pattern.len() > 512 {
        return Err("正则表达式长度不能超过 512 字节".to_string());
    }
    let re = RegexBuilder::new(&pattern)
        .size_limit(256 * 1024)
        .dfa_size_limit(256 * 1024)
        .build()
        .map_err(|e| format!("正则表达式无效或过于复杂：{e}"))?;
    let matched: Vec<&str> = text.lines().filter(|l| re.is_match(l)).collect();
    Ok(matched.join("\n"))
}

/// 网页抓取专用 SSRF 公网闸门：复用 `mio_llm::validate_outbound_url_async` 单一真相，
/// 只允许无 userinfo 的 http/https 公网地址，拦截回环/私网/云元数据/IPv4-mapped/IPv4-compatible/NAT64（含 DNS 解析复核）。
pub async fn validate_public_web_url(url: &reqwest::Url) -> Result<(), String> {
    mio_llm::validate_outbound_url_async(url.as_str(), None, "网页抓取")
        .await
        .map(|_| ())
        .map_err(|e| format!("SSRF 防护：{e}"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn web_grab_ssrf_blocks_private_loopback_imds_and_allows_public_ip() {
        for blocked in [
            "http://127.0.0.1:8765/api/v1/config",
            "http://localhost:8765/",
            "http://a.localhost/",
            "http://169.254.169.254/latest/meta-data/",
            "http://metadata.google.internal/computeMetadata/v1/",
            "http://10.0.0.1/",
            "http://172.16.0.1/",
            "http://192.168.1.10/",
            "http://100.64.0.1/",
            "http://[::1]:8765/",
            "http://[::ffff:127.0.0.1]:8765/",
            "http://[64:ff9b::127.0.0.1]/",
            "http://[64:ff9b::169.254.169.254]/latest/meta-data/",
            "http://metadata.goog/",
            "https://user:pass@93.184.216.34/",
            "http://0.0.0.0/",
            "file:///etc/passwd",
        ] {
            let parsed = reqwest::Url::parse(blocked).unwrap();
            let err = validate_public_web_url(&parsed)
                .await
                .expect_err(&format!("expected SSRF block for {blocked}"));
            assert!(err.contains("SSRF"), "unexpected error for {blocked}: {err}");
        }
        let ok_url = reqwest::Url::parse("https://93.184.216.34/docs").unwrap();
        assert!(validate_public_web_url(&ok_url).await.is_ok());
    }

    #[tokio::test]
    async fn web_grab_tool_blocks_ssrf_before_invoking_offscreen_backend() {
        use std::sync::atomic::{AtomicUsize, Ordering};

        struct CountingBackend(Arc<AtomicUsize>);
        #[async_trait]
        impl WebGrabBackend for CountingBackend {
            async fn fetch_page(&self, _url: &str, _format: &str) -> Result<String, String> {
                self.0.fetch_add(1, Ordering::SeqCst);
                Ok("should never be reached".to_string())
            }
            async fn google_lens_upload(&self, _image_bytes: &[u8]) -> Result<String, String> {
                Ok(String::new())
            }
        }

        let hits = Arc::new(AtomicUsize::new(0));
        let tool = WebGrabTool {
            client: WebGrabClient::new(),
            backend: Some(Arc::new(CountingBackend(hits.clone()))),
        };
        let ctx = ToolCallContext::default();
        for blocked in [
            "http://127.0.0.1:8765/api/v1/config",
            "http://169.254.169.254/latest/meta-data/",
            "http://[64:ff9b::127.0.0.1]/secret",
        ] {
            let mut args = Map::new();
            args.insert("url".into(), json!(blocked));
            let res = tool.invoke(&args, &ctx).await;
            assert!(res.is_error, "expected SSRF rejection for {blocked}");
            assert!(res.text.contains("SSRF"), "unexpected text for {blocked}: {}", res.text);
        }
        assert_eq!(
            hits.load(Ordering::SeqCst),
            0,
            "offscreen WebGrabBackend must NEVER be called for SSRF-blocked URLs"
        );
    }

    #[tokio::test]
    async fn antibot_403_warmup_cookie_retry_extracts_clean_markdown() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::net::TcpListener;

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server = tokio::spawn(async move {
            for _ in 0..3 {
                let Ok((mut sock, _)) = listener.accept().await else { break };
                let mut buf = [0u8; 2048];
                let n = sock.read(&mut buf).await.unwrap_or(0);
                let req = String::from_utf8_lossy(&buf[..n]);
                let resp = if req.starts_with("GET / ") {
                    "HTTP/1.1 200 OK\r\nSet-Cookie: mio_guard=pass123; Path=/\r\nContent-Type: text/html\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok".to_string()
                } else if req.contains("mio_guard=pass123") {
                    let body = "<html><head><title>Mio News</title><script>alert(1)</script></head><body><h1>Rust Core Live</h1><p>Hello <a href=\"https://mio.dev\">Mio</a>!</p></body></html>";
                    format!("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}", body.len())
                } else {
                    "HTTP/1.1 403 Forbidden\r\nContent-Length: 7\r\nConnection: close\r\n\r\nBlocked".to_string()
                };
                let _ = sock.write_all(resp.as_bytes()).await;
            }
        });

        let client = WebGrabClient::new();
        let url = format!("http://{addr}/article");
        let blocked = client.fetch_formatted(&url, "markdown", 8000).await.unwrap_err();
        assert!(blocked.contains("SSRF"));

        let md = client
            .fetch_formatted_impl(&url, "markdown", 8000, false)
            .await
            .unwrap();
        assert!(md.contains("# Mio News"));
        assert!(md.contains("[Mio](https://mio.dev)"));
        assert!(!md.contains("alert(1)"));
        let _ = server.await;
    }

    #[test]
    fn normalize_web_url_and_script_filter_handle_non_ascii_and_malformed_regex_without_panicking() {
        // 正例：大小写协议与含非 ASCII 路径/主机规范化
        assert_eq!(
            normalize_web_url("HTTP://Example.com/path").as_deref(),
            Some("http://Example.com/path")
        );
        assert_eq!(
            normalize_web_url("https://测试.example.com/a").as_deref(),
            Some("https://测试.example.com/a")
        );
        // 反例：非 ASCII 裸输入绝不触发 UTF-8 字符边界 panic，危险协议一律拒绝
        assert_eq!(
            normalize_web_url("测试网址").as_deref(),
            Some("https://测试网址")
        );
        assert_eq!(normalize_web_url("测试").as_deref(), Some("https://测试"));
        assert!(normalize_web_url("javascript:alert(1)").is_none());
        assert!(normalize_web_url("file:///etc/passwd").is_none());
        assert!(normalize_web_url("   ").is_none());

        // 正例：合法 /正则/、/正则/i 与 regex:
        let sample = "Alpha\n中文第一行\nBeta\n";
        assert_eq!(apply_script_filter(sample, "/beta/i").unwrap(), "Beta");
        assert_eq!(apply_script_filter(sample, "/中文/").unwrap(), "中文第一行");
        assert_eq!(apply_script_filter(sample, "regex:^Alpha$").unwrap(), "Alpha");

        // 反例：未闭合斜杠、非 ASCII 单斜杠、空正则体绝不触发 &sc[1..0] panic
        for bad in ["/abc", "/测试", "/", "//", "//i", "regex:", "regex:   "] {
            assert!(
                apply_script_filter(sample, bad).is_err(),
                "malformed script '{bad}' must return Err instead of panicking"
            );
        }
        // 反例：超长与高复杂度编译炸弹正则必须拒绝
        let long_pat = format!("regex:{}", "a".repeat(600));
        assert!(apply_script_filter(sample, &long_pat).is_err());
        assert!(apply_script_filter(sample, "regex:a{100000}").is_err());
    }
}
