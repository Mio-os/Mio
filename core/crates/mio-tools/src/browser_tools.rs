//! 全平台共享的 12 件 `browser_*` 公共工具壳（1:1 对齐 JVM `core:browser-core`）：
//! `browser_session`、`browser_tabs`、`browser_open`、`browser_handoff`、
//! `browser_observe`、`browser_read`、`browser_screenshot`、`browser_wait`、
//! `browser_act`、`browser_touch`、`browser_eval`、`browser_cookies`。

use crate::browser_action_tools::register_browser_action_tools;
use crate::browser_helpers::{
    build_observe_js, capture_with_overlay_cleanup, parse_opt_enum, parse_opt_positive_int,
    write_ephemeral_browser_screenshot,
};
use crate::platform::BrowserBackend;
use crate::registry::{
    arg_bool, arg_str, resolve_safe_path, Tool, ToolCallContext, ToolResult,
};
use crate::web_grab::{apply_script_filter, apply_slice, html_to_markdown, html_to_plain_text};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{ToolAccess, ToolExecutionMode};
use serde::Deserialize;
use serde_json::{json, Map, Value};
use std::path::Path;
use std::sync::Arc;

/// 将 12 件与 JVM 同名同契约的浏览器操控工具注册进工具表。
pub fn register_browser_tools(
    registry: &mut crate::registry::ToolRegistry,
    backend: Arc<dyn BrowserBackend>,
) {
    registry.register(Arc::new(BrowserSessionTool(backend.clone())));
    registry.register(Arc::new(BrowserTabsTool(backend.clone())));
    registry.register(Arc::new(BrowserOpenTool(backend.clone())));
    registry.register(Arc::new(BrowserHandoffTool(backend.clone())));
    registry.register(Arc::new(BrowserObserveTool(backend.clone())));
    registry.register(Arc::new(BrowserReadTool(backend.clone())));
    registry.register(Arc::new(BrowserScreenshotTool(backend.clone())));
    register_browser_action_tools(registry, backend);
}

fn opt_tab(args: &Map<String, Value>) -> Option<&str> {
    arg_str(args, "tab_id")
}

fn normalize_optional_new_tab_url(raw: Option<&str>) -> Result<Option<String>, String> {
    let Some(raw) = raw else {
        return Ok(None);
    };
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.eq_ignore_ascii_case("about:blank") {
        if raw.chars().any(char::is_control) {
            return Err("url 格式无效：不能包含控制字符".to_string());
        }
        return Ok(None);
    }
    mio_llm::validate_http_url(raw, "url").map(Some)
}

#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
struct BrowserOpenArgs {
    #[serde(default)]
    url: Option<String>,
    #[serde(default)]
    new_tab: Option<bool>,
    #[serde(default)]
    desktop: Option<bool>,
    #[serde(default)]
    tab_id: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
struct BrowserTabsArgs {
    #[serde(default)]
    action: Option<String>,
    #[serde(default)]
    tab_id: Option<String>,
    #[serde(default)]
    url: Option<String>,
    #[serde(default)]
    desktop: Option<bool>,
}

#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
struct BrowserSessionArgs {
    #[serde(default)]
    action: Option<String>,
    #[serde(default)]
    url: Option<String>,
    #[serde(default)]
    desktop: Option<bool>,
    #[serde(default)]
    reveal: Option<bool>,
}

// 1. browser_session
struct BrowserSessionTool(Arc<dyn BrowserBackend>);
#[async_trait]
impl Tool for BrowserSessionTool {
    fn name(&self) -> &str {
        "browser_session"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn effective_access(&self, args: &Map<String, Value>) -> ToolAccess {
        if arg_str(args, "action")
            .map(|s| s.trim().to_ascii_lowercase())
            .as_deref()
            == Some("status")
        {
            ToolAccess::Read
        } else {
            ToolAccess::Write
        }
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "管理全局浏览器实例生命周期：start 启动实例，status 查询运行态与全部标签页，close 关闭全部页面释放内存。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "action": { "type": "string", "enum": ["start", "status", "close"] },
                    "url": { "type": "string", "description": "仅 start 可选：启动后直达的网址" },
                    "desktop": { "type": "boolean", "description": "仅 start 可选：是否以桌面版 UA 与视口启动（false 为移动端）" },
                    "reveal": { "type": "boolean", "description": "仅 start 可选：是否弹出真实可见浏览器窗口供用户查看/接管" }
                },
                "required": ["action"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let parsed: BrowserSessionArgs = match serde_json::from_value(Value::Object(args.clone())) {
            Ok(v) => v,
            Err(e) => {
                return ToolResult::err(format!(
                    "browser_session 参数格式错误：{e}（支持参数：action, url, desktop, reveal）"
                ))
            }
        };
        let url = match normalize_optional_new_tab_url(parsed.url.as_deref()) {
            Ok(u) => u,
            Err(e) => return ToolResult::err(e),
        };
        let reveal = parsed.reveal.unwrap_or(false);
        match parsed
            .action
            .as_deref()
            .unwrap_or("")
            .trim()
            .to_ascii_lowercase()
            .as_str()
        {
            "status" => match self.0.session_status().await {
                Ok(st) => ToolResult::ok(
                    serde_json::to_string_pretty(&json!({
                        "status": if st.running { "ready" } else { "stopped" },
                        "running": st.running,
                        "visible": st.visible,
                        "desktopMode": st.desktop_mode,
                        "backend": st.backend,
                        "available": st.available,
                        "tabs": st.tabs,
                    }))
                    .unwrap_or_default(),
                ),
                Err(e) => ToolResult::err(e),
            },
            "start" => {
                match self
                    .0
                    .start_session(url.as_deref(), parsed.desktop, reveal)
                    .await
                {
                    Ok(tab) => ToolResult::ok(
                        serde_json::to_string_pretty(&json!({
                            "status": "started",
                            "visible": reveal,
                            "tab": tab,
                        }))
                        .unwrap_or_default(),
                    ),
                    Err(e) => ToolResult::err(e),
                }
            }
            "close" => match self.0.close_session().await {
                Ok(msg) => ToolResult::ok(msg),
                Err(e) => ToolResult::err(e),
            },
            _ => ToolResult::err("action 仅支持 start / status / close。"),
        }
    }
}

// 2. browser_tabs
struct BrowserTabsTool(Arc<dyn BrowserBackend>);
#[async_trait]
impl Tool for BrowserTabsTool {
    fn name(&self) -> &str {
        "browser_tabs"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn effective_access(&self, args: &Map<String, Value>) -> ToolAccess {
        if arg_str(args, "action")
            .map(|s| s.trim().to_ascii_lowercase())
            .as_deref()
            == Some("list")
        {
            ToolAccess::Read
        } else {
            ToolAccess::Write
        }
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "管理浏览器标签页：list 列出全部标签页，new 新建标签页，switch 切换活跃页，close 关闭指定标签（或 all 清空）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "action": { "type": "string", "enum": ["list", "new", "switch", "close"] },
                    "tab_id": { "type": "string", "description": "switch 或 close 必填的目标 tab_id；close 传 all 关闭全部" },
                    "url": { "type": "string", "description": "仅 new 可选：新标签页直达网址" },
                    "desktop": { "type": "boolean" }
                },
                "required": ["action"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let parsed: BrowserTabsArgs = match serde_json::from_value(Value::Object(args.clone())) {
            Ok(v) => v,
            Err(e) => {
                return ToolResult::err(format!(
                    "browser_tabs 参数格式错误：{e}（支持参数：action, tab_id, url, desktop）"
                ))
            }
        };
        let Some(action) = parsed
            .action
            .as_deref()
            .map(|s| s.trim().to_ascii_lowercase())
            .filter(|s| !s.is_empty())
        else {
            return ToolResult::err("缺少参数 action（支持：list / new / switch / close）。");
        };
        let tab_id = parsed.tab_id.as_deref().map(str::trim).filter(|s| !s.is_empty());
        match action.as_str() {
            "list" => match self.0.session_status().await {
                Ok(st) => ToolResult::ok(serde_json::to_string_pretty(&st.tabs).unwrap_or_default()),
                Err(e) => ToolResult::err(e),
            },
            "new" => {
                let target_url = match normalize_optional_new_tab_url(parsed.url.as_deref()) {
                    Ok(u) => u,
                    Err(e) => return ToolResult::err(e),
                };
                match self.0.new_tab(target_url.as_deref(), parsed.desktop).await {
                    Ok(tab) => ToolResult::ok(serde_json::to_string_pretty(&tab).unwrap_or_default()),
                    Err(e) => ToolResult::err(e),
                }
            }
            "switch" => {
                let Some(tid) = tab_id else {
                    return ToolResult::err("switch 缺少参数 tab_id。");
                };
                map_res(self.0.activate_tab(tid).await)
            }
            "close" => {
                let Some(tid) = tab_id else {
                    return ToolResult::err("close 缺少参数 tab_id。");
                };
                if tid.eq_ignore_ascii_case("all") {
                    let tabs = match self.0.list_tabs().await {
                        Ok(t) => t,
                        Err(e) => return ToolResult::err(format!("列出待关闭标签页失败：{e}")),
                    };
                    let mut closed = 0usize;
                    let mut failed = Vec::new();
                    for t in &tabs {
                        match self.0.close(Some(&t.tab_id)).await {
                            Ok(_) => closed += 1,
                            Err(e) => failed.push(format!("{}: {e}", t.tab_id)),
                        }
                    }
                    if !failed.is_empty() {
                        return ToolResult::err(format!(
                            "关闭全部标签页时部分失败（成功 {closed}/{}）：{}",
                            tabs.len(),
                            failed.join("；")
                        ));
                    }
                    return ToolResult::ok(format!("已关闭全部 {closed} 个标签页。"));
                }
                match self.0.close(Some(tid)).await {
                    Ok(msg) => ToolResult::ok(msg),
                    Err(e) => ToolResult::err(e),
                }
            }
            other => ToolResult::err(format!(
                "不支持的 browser_tabs action：{other}（支持：list / new / switch / close）"
            )),
        }
    }
}

// 3. browser_open
struct BrowserOpenTool(Arc<dyn BrowserBackend>);
#[async_trait]
impl Tool for BrowserOpenTool {
    fn name(&self) -> &str {
        "browser_open"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "在全局浏览器中打开 HTTP(S) 网页（未启动时自动懒启动），保留登录态与 Cookie；可选新开标签。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "url": { "type": "string", "description": "网页地址" },
                    "new_tab": { "type": "boolean", "description": "设为 true 在新标签页打开" },
                    "desktop": { "type": "boolean" },
                    "tab_id": { "type": "string", "description": "可选目标标签页 ID（new_tab=false 时生效）" }
                },
                "required": ["url"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let parsed: BrowserOpenArgs = match serde_json::from_value(Value::Object(args.clone())) {
            Ok(v) => v,
            Err(e) => {
                return ToolResult::err(format!(
                    "browser_open 参数格式错误：{e}（支持参数：url, new_tab, desktop, tab_id）"
                ))
            }
        };
        let Some(raw_url) = parsed.url.as_deref().filter(|s| !s.trim().is_empty()) else {
            return ToolResult::err("缺少参数 url。");
        };
        let url = match mio_llm::validate_http_url(raw_url, "url") {
            Ok(u) => u,
            Err(e) => return ToolResult::err(e),
        };
        let desktop = parsed.desktop;
        let tab = parsed
            .tab_id
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty());
        let res = if parsed.new_tab.unwrap_or(false) {
            self.0.open_with_options(&url, desktop).await
        } else {
            match self.0.navigate_with_options(tab, &url, desktop).await {
                Ok(tab_info) => Ok(tab_info),
                Err(e) if tab.is_none() && should_fallback_open_new_tab(&e) => {
                    self.0.open_with_options(&url, desktop).await
                }
                Err(e) => Err(e),
            }
        };
        match res {
            Ok(tab) => ToolResult::ok(serde_json::to_string_pretty(&tab).unwrap_or_default()),
            Err(e) => ToolResult::err(e),
        }
    }
}

// 4. browser_handoff
struct BrowserHandoffTool(Arc<dyn BrowserBackend>);
#[async_trait]
impl Tool for BrowserHandoffTool {
    fn name(&self) -> &str {
        "browser_handoff"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "遇到登录、二步验证、人机验证码（CAPTCHA）、支付确认或权限授权时调用：切换为手动接管交给用户操作。绝不尝试绕过验证码。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "reason": { "type": "string", "description": "简明告知用户需要在浏览器中完成的操作" },
                    "kind": { "type": "string", "enum": ["login", "captcha", "payment", "permission", "other"] }
                },
                "required": ["reason"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(reason) = arg_str(args, "reason") else {
            return ToolResult::err("缺少参数 reason。");
        };
        let kind = match parse_opt_enum(
            args,
            "kind",
            &["login", "captcha", "payment", "permission", "other"],
            Some("other"),
        ) {
            Ok(Some(k)) => k,
            Ok(None) => "other".to_string(),
            Err(e) => return ToolResult::err(e),
        };
        match self.0.handoff(reason, &kind).await {
            Ok(payload) => ToolResult::ok(serde_json::to_string_pretty(&payload).unwrap_or_default()),
            Err(e) => ToolResult::err(e),
        }
    }
}

// 5. browser_observe
struct BrowserObserveTool(Arc<dyn BrowserBackend>);
#[async_trait]
impl Tool for BrowserObserveTool {
    fn name(&self) -> &str {
        "browser_observe"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "扫描当前页可交互控件、结构化表格与摘要正文。需要完整 Markdown/HTML 源码请改用 browser_read。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "query": { "type": "string", "description": "控件名称、区域或关键词过滤" },
                    "kind": { "type": "string", "enum": ["input", "button", "link", "select", "toggle", "checkbox", "radio", "switch"] },
                    "region": { "type": "string" },
                    "scope": { "type": "string", "enum": ["viewport", "loaded"] },
                    "offset": { "type": "integer" },
                    "text_offset": { "type": "integer" },
                    "tab_id": { "type": "string" }
                }
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        if let Err(e) = parse_opt_enum(
            args,
            "kind",
            &["input", "button", "link", "select", "toggle", "checkbox", "radio", "switch"],
            None,
        ) {
            return ToolResult::err(e);
        }
        if let Err(e) = parse_opt_enum(args, "scope", &["viewport", "loaded"], None) {
            return ToolResult::err(e);
        }
        if let Some(res) = self.0.native_observe(opt_tab(args), args).await {
            return map_res(res);
        }
        let js = build_observe_js(args);
        match self.0.eval_js(opt_tab(args), &js).await {
            Ok(raw) => match serde_json::from_str::<Value>(&raw) {
                Ok(v) if v.get("ok").and_then(Value::as_bool) == Some(false) => ToolResult::err(
                    v.get("error")
                        .and_then(Value::as_str)
                        .unwrap_or("页面观察失败"),
                ),
                Ok(v) => {
                    let has_query = arg_str(args, "query").is_some();
                    let count = v
                        .get("controls")
                        .and_then(Value::as_array)
                        .map(|a| a.len())
                        .unwrap_or(0);
                    if has_query && count == 0 {
                        return ToolResult::ok(format!(
                            "未找到匹配「{}」的可见交互控件（可换关键词或省略 query 查看完整控件表）。",
                            arg_str(args, "query").unwrap_or("")
                        ));
                    }
                    ToolResult::ok(serde_json::to_string_pretty(&v).unwrap_or(raw))
                }
                Err(_) => ToolResult::ok(raw),
            },
            Err(e) => ToolResult::err(e),
        }
    }
}

// 6. browser_read
struct BrowserReadTool(Arc<dyn BrowserBackend>);
#[async_trait]
impl Tool for BrowserReadTool {
    fn name(&self) -> &str {
        "browser_read"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "读取当前已打开活页（带登录态与 SPA 动态渲染结果）：支持 Markdown、HTML DOM 或纯文本，可按 selector/slice/script 筛选。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "format": { "type": "string", "enum": ["markdown", "html", "text"], "description": "输出格式，默认 markdown" },
                    "selector": { "type": "string", "description": "可选 CSS 选择器，不确定请省略" },
                    "slice": { "type": "string", "description": "可选字符截取：2000 或 1000-3000" },
                    "script": { "type": "string", "description": "可选筛选：line:10-30、/正则/ 或 regex:正则" },
                    "max_chars": { "type": "integer", "description": "正文上限（默认 24000）" },
                    "tab_id": { "type": "string" }
                }
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let format = match parse_opt_enum(args, "format", &["markdown", "html", "text"], Some("markdown")) {
            Ok(Some(f)) => f,
            Ok(None) => "markdown".to_string(),
            Err(e) => return ToolResult::err(e),
        };
        let max_chars = match parse_opt_positive_int(args, "max_chars", None) {
            Ok(v) => v.unwrap_or(24_000).clamp(500, 80_000),
            Err(e) => return ToolResult::err(e),
        };
        if let Some(res) = self.0.native_read(opt_tab(args), args).await {
            return map_res(res);
        }
        let selector = arg_str(args, "selector");
        let js = if let Some(sel) = selector {
            let sel_json = serde_json::to_string(sel).unwrap_or_else(|_| "\"body\"".into());
            format!(
                "(() => {{ const el = document.querySelector({sel_json}); if (!el) return '__MIO_SEL_MISS__'; return el.innerHTML; }})()"
            )
        } else {
            "document.documentElement ? document.documentElement.outerHTML : ''".to_string()
        };
        let raw_html = match self.0.eval_js(opt_tab(args), &js).await {
            Ok(h) if h == "__MIO_SEL_MISS__" => {
                return ToolResult::err(format!(
                    "页面中未找到匹配选择器「{}」的元素（可省略 selector 读取整页）。",
                    selector.unwrap_or("")
                ));
            }
            Ok(h) => h,
            Err(e) if selector.is_some() => return ToolResult::err(e),
            Err(_) => match self.0.snapshot(opt_tab(args)).await {
                Ok(s) => s,
                Err(e) => return ToolResult::err(e),
            },
        };
        let rendered = match format.as_str() {
            "html" => raw_html,
            "text" => html_to_plain_text(&raw_html),
            _ => html_to_markdown(&raw_html),
        };
        let sliced = match arg_str(args, "slice") {
            Some(sp) => match apply_slice(&rendered, sp) {
                Ok(v) => v,
                Err(e) => return ToolResult::err(e),
            },
            None => rendered,
        };
        let filtered = match arg_str(args, "script") {
            Some(sc) => match apply_script_filter(&sliced, sc) {
                Ok(v) => v,
                Err(e) => return ToolResult::err(e),
            },
            None => sliced,
        };
        let out: String = filtered.chars().take(max_chars).collect();
        ToolResult::ok(out)
    }
}

// 7. browser_screenshot
struct BrowserScreenshotTool(Arc<dyn BrowserBackend>);
#[async_trait]
impl Tool for BrowserScreenshotTool {
    fn name(&self) -> &str {
        "browser_screenshot"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }
    fn effective_access(&self, args: &Map<String, Value>) -> ToolAccess {
        if arg_str(args, "save_path").is_some() {
            ToolAccess::Write
        } else {
            ToolAccess::Read
        }
    }
    fn execution_mode(&self) -> ToolExecutionMode {
        ToolExecutionMode::Exclusive
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "截取当前浏览器可视画面并回填给视觉模型（可配合 browser_touch 按坐标定位操作；可选 save_path 仅将截图另存到指定路径，不生成外部交付卡）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "grid": { "type": "boolean" },
                    "numbers": { "type": "boolean" },
                    "quality": { "type": "integer" },
                    "save_path": { "type": "string", "description": "可选保存路径（仅落盘保存，不对外暴露交付卡）" },
                    "tab_id": { "type": "string" }
                }
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if ctx.cancel.is_cancelled() {
            return ToolResult::err("已取消 browser_screenshot 截屏。");
        }
        let tab = opt_tab(args);
        let grid = arg_bool(args, "grid");
        let numbers = arg_bool(args, "numbers");
        let quality = match parse_opt_positive_int(args, "quality", Some(100)) {
            Ok(v) => v.map(|q| q.clamp(10, 100) as u8),
            Err(e) => return ToolResult::err(e),
        };
        // Read 工具安全边界：save_path 严格限定于当前 workspace_root 内相对路径，绝不经由特权文件桥写宿主机任意文件。
        if args
            .get("save_path")
            .is_some_and(|v| !v.is_null() && !v.is_string())
        {
            return ToolResult::err("参数 save_path 必须是字符串路径。");
        }
        let resolved_save = if let Some(save_path) = arg_str(args, "save_path") {
            if ctx.workspace_root.as_os_str().is_empty() {
                return ToolResult::err("当前会话未绑定工作区目录，无法写入 save_path。");
            }
            if Path::new(save_path).is_absolute()
                || save_path.starts_with('/')
                || save_path.starts_with('\\')
            {
                return ToolResult::err(format!(
                    "browser_screenshot 仅允许相对工作区的 save_path，禁止写入绝对路径：{save_path}"
                ));
            }
            let dest = match resolve_safe_path(&ctx.workspace_root, save_path) {
                Ok(p) => p,
                Err(e) => return ToolResult::err(e),
            };
            Some((save_path, dest))
        } else {
            None
        };

        let shot_res = if self.0.supports_native_screenshot_overlay() {
            tokio::select! {
                biased;
                _ = ctx.cancel.cancelled() => Err("已取消 browser_screenshot 截屏。".to_string()),
                res = self.0.screenshot_captured_to_file(tab, grid, numbers, quality) => res,
            }
        } else {
            capture_with_overlay_cleanup(&self.0, tab, grid, numbers, quality, &ctx.cancel).await
        };
        let cap = match shot_res {
            Ok(c) => c,
            Err(e) => return ToolResult::err(e),
        };
        let ext_upper = cap.ext.to_ascii_uppercase();
        let byte_len = cap.bytes.len();
        if let Some((save_path, dest)) = resolved_save {
            if let Some(parent) = dest.parent() {
                if let Err(err) = tokio::fs::create_dir_all(parent).await {
                    return ToolResult::err(format!("保存截图至 {save_path} 失败：{err}"));
                }
            }
            if let Err(err) = tokio::fs::write(&dest, &cap.bytes).await {
                return ToolResult::err(format!("保存截图至 {save_path} 失败：{err}"));
            }
            let dest_str = dest.to_string_lossy().to_string();
            return ToolResult::ok(format!(
                "已截取当前页面并保存至 {save_path}（{ext_upper}，{byte_len} 字节）。"
            ))
            .with_model_images(vec![dest_str]);
        }

        let cached_path = match cap.cached_path {
            Some(p)
                if tokio::fs::metadata(&p)
                    .await
                    .map(|m| m.is_file())
                    .unwrap_or(false) =>
            {
                Some(p)
            }
            _ => None,
        };
        let img_path = if let Some(cached) = cached_path {
            cached
        } else {
            match write_ephemeral_browser_screenshot(cap.bytes, cap.ext).await {
                Ok(p) => p,
                Err(e) => return ToolResult::err(format!("缓存页面截图失败：{e}")),
            }
        };
        ToolResult::ok(format!("已截取当前页面（{ext_upper}，{byte_len} 字节）。"))
            .with_model_images(vec![img_path.to_string_lossy().to_string()])
    }
}

fn should_fallback_open_new_tab(err: &str) -> bool {
    let low = err.to_ascii_lowercase();
    low.contains("no_page")
        || low.contains("没有可用的浏览器标签页")
        || low.contains("no active tab")
}

fn map_res(res: Result<String, String>) -> ToolResult {
    match res {
        Ok(s) => ToolResult::ok(s),
        Err(e) => ToolResult::err(e),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn browser_session_args_accepts_explicit_nulls_and_rejects_unknown_fields() {
        let ok: BrowserSessionArgs = serde_json::from_value(json!({
            "action": "start",
            "url": null,
            "desktop": null,
            "reveal": null
        }))
        .expect("explicit null on optional fields must deserialize cleanly");
        assert_eq!(ok.action.as_deref(), Some("start"));
        assert_eq!(ok.reveal, None);

        let err = serde_json::from_value::<BrowserSessionArgs>(json!({
            "action": "start",
            "headless": false
        }))
        .expect_err("unknown field must be rejected");
        assert!(err.to_string().contains("unknown field `headless`"), "got: {err}");
    }

    struct DummyBrowserBackend;

    #[async_trait]
    impl BrowserBackend for DummyBrowserBackend {
        fn is_available(&self) -> bool {
            true
        }
        fn backend_name(&self) -> &str {
            "dummy"
        }
        async fn open(&self, _url: &str) -> Result<crate::platform::BrowserTabInfo, String> {
            Err("noop".into())
        }
        async fn navigate(
            &self,
            _tab_id: Option<&str>,
            _url: &str,
        ) -> Result<crate::platform::BrowserTabInfo, String> {
            Err("noop".into())
        }
        async fn snapshot(&self, _tab_id: Option<&str>) -> Result<String, String> {
            Err("noop".into())
        }
        async fn click(&self, _tab_id: Option<&str>, _selector: &str) -> Result<String, String> {
            Err("noop".into())
        }
        async fn type_text(
            &self,
            _tab_id: Option<&str>,
            _selector: &str,
            _text: &str,
        ) -> Result<String, String> {
            Err("noop".into())
        }
        async fn scroll(&self, _tab_id: Option<&str>, _delta_y: i32) -> Result<String, String> {
            Err("noop".into())
        }
        async fn eval_js(&self, _tab_id: Option<&str>, _script: &str) -> Result<String, String> {
            Err("noop".into())
        }
        async fn screenshot(&self, _tab_id: Option<&str>) -> Result<Vec<u8>, String> {
            Err("noop".into())
        }
        async fn list_tabs(&self) -> Result<Vec<crate::platform::BrowserTabInfo>, String> {
            Ok(Vec::new())
        }
        async fn back(&self, _tab_id: Option<&str>) -> Result<String, String> {
            Err("noop".into())
        }
        async fn close(&self, _tab_id: Option<&str>) -> Result<String, String> {
            Err("noop".into())
        }
        async fn wait(&self, _ms: u64) -> Result<String, String> {
            Ok("ok".into())
        }
    }

    #[test]
    fn browser_tools_effective_access_distinguishes_read_vs_write_actions() {
        let mut reg = crate::registry::ToolRegistry::new();
        register_browser_tools(&mut reg, Arc::new(DummyBrowserBackend));
        let obj = |v: Value| v.as_object().unwrap().clone();

        let screenshot = reg.get("browser_screenshot").unwrap();
        assert_eq!(screenshot.effective_access(&obj(json!({}))), ToolAccess::Read);
        assert_eq!(
            screenshot.effective_access(&obj(json!({ "save_path": "  " }))),
            ToolAccess::Read
        );
        assert_eq!(
            screenshot.effective_access(&obj(json!({ "save_path": "shot.png" }))),
            ToolAccess::Write
        );

        let session = reg.get("browser_session").unwrap();
        assert_eq!(
            session.effective_access(&obj(json!({ "action": " STATUS " }))),
            ToolAccess::Read
        );
        assert_eq!(
            session.effective_access(&obj(json!({ "action": "start" }))),
            ToolAccess::Write
        );
        assert_eq!(
            session.effective_access(&obj(json!({ "action": "close" }))),
            ToolAccess::Write
        );
        assert_eq!(session.effective_access(&obj(json!({}))), ToolAccess::Write);

        let tabs = reg.get("browser_tabs").unwrap();
        assert_eq!(
            tabs.effective_access(&obj(json!({ "action": "List" }))),
            ToolAccess::Read
        );
        assert_eq!(
            tabs.effective_access(&obj(json!({ "action": "new" }))),
            ToolAccess::Write
        );
        assert_eq!(
            tabs.effective_access(&obj(json!({ "action": "close", "tab_id": "t1" }))),
            ToolAccess::Write
        );

        let cookies = reg.get("browser_cookies").unwrap();
        assert_eq!(cookies.effective_access(&obj(json!({}))), ToolAccess::Read);
        assert_eq!(
            cookies.effective_access(&obj(json!({ "action": " LIST " }))),
            ToolAccess::Read
        );
        assert_eq!(
            cookies.effective_access(&obj(json!({ "action": "clear_domain" }))),
            ToolAccess::Write
        );
        assert_eq!(
            cookies.effective_access(&obj(json!({ "action": 123 }))),
            ToolAccess::Write
        );
    }
}
