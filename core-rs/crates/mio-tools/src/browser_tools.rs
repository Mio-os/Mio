//! 全平台共享的 12 件 `browser_*` 公共工具壳（1:1 对齐 JVM `core:browser-core`）：
//! `browser_session`、`browser_tabs`、`browser_open`、`browser_handoff`、
//! `browser_observe`、`browser_read`、`browser_screenshot`、`browser_wait`、
//! `browser_act`、`browser_touch`、`browser_eval`、`browser_cookies`。

use crate::browser_action_tools::register_browser_action_tools;
use crate::browser_helpers::{
    build_observe_js, build_screenshot_overlay_js, SCREENSHOT_OVERLAY_REMOVE_JS,
};
use crate::platform::BrowserBackend;
use crate::registry::{
    arg_bool, arg_str, opt_positive_usize, Tool, ToolCallContext, ToolResult,
};
use crate::web_grab::{apply_script_filter, apply_slice, html_to_markdown, html_to_plain_text};
use crate::workenv_priv::{active_privileged, resolve_tool_path};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{ToolAccess, ToolExecutionMode};
use serde::Deserialize;
use serde_json::{json, Map, Value};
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
        match parsed.action.as_deref().unwrap_or("").trim() {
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
        let Some(action) = parsed.action.as_deref().map(str::trim).filter(|s| !s.is_empty()) else {
            return ToolResult::err("缺少参数 action（支持：list / new / switch / close）。");
        };
        let tab_id = parsed.tab_id.as_deref().map(str::trim).filter(|s| !s.is_empty());
        match action {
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
                    let tabs = self.0.list_tabs().await.unwrap_or_default();
                    for t in &tabs {
                        let _ = self.0.close(Some(&t.tab_id)).await;
                    }
                    return ToolResult::ok(format!("已关闭全部 {} 个标签页。", tabs.len()));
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
        let kind = arg_str(args, "kind").unwrap_or("other");
        match self.0.handoff(reason, kind).await {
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
        if let Some(res) = self.0.native_read(opt_tab(args), args).await {
            return map_res(res);
        }
        let format = arg_str(args, "format").unwrap_or("markdown");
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
        let rendered = match format.to_ascii_lowercase().as_str() {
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
        let max_chars = opt_positive_usize(args, "max_chars")
            .unwrap_or(24_000)
            .clamp(500, 80_000);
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
        let tab = opt_tab(args);
        let grid = arg_bool(args, "grid");
        let numbers = arg_bool(args, "numbers");
        let quality = opt_positive_usize(args, "quality").map(|q| q.clamp(10, 100) as u8);
        let shot_res = if self.0.supports_native_screenshot_overlay() {
            self.0
                .screenshot_captured_to_file(tab, grid, numbers, quality)
                .await
        } else {
            if grid || numbers {
                let _ = self
                    .0
                    .eval_js(tab, &build_screenshot_overlay_js(grid, numbers))
                    .await;
            }
            let res = self
                .0
                .screenshot_captured_to_file(tab, false, false, quality)
                .await;
            if grid || numbers {
                let _ = self.0.eval_js(tab, SCREENSHOT_OVERLAY_REMOVE_JS).await;
            }
            res
        };
        let cap = match shot_res {
            Ok(c) => c,
            Err(e) => return ToolResult::err(e),
        };
        let ext_upper = cap.ext.to_ascii_uppercase();
        let byte_len = cap.bytes.len();
        if let Some(save_path) = arg_str(args, "save_path") {
            let dest = match resolve_tool_path(ctx, save_path) {
                Ok(p) => p,
                Err(e) => return ToolResult::err(e),
            };
            let local_err = dest
                .parent()
                .map(std::fs::create_dir_all)
                .transpose()
                .and_then(|_| std::fs::write(&dest, &cap.bytes))
                .err();
            if let Some(err) = local_err {
                if let Some(priv_fs) = active_privileged(ctx) {
                    if let Err(pe) = priv_fs
                        .write_bytes(&dest.to_string_lossy(), &cap.bytes)
                        .await
                    {
                        return ToolResult::err(format!("保存截图失败（特权通道亦失败）：{pe}"));
                    }
                } else {
                    return ToolResult::err(format!("保存截图至 {save_path} 失败：{err}"));
                }
            }
            let dest_str = dest.to_string_lossy().to_string();
            return ToolResult::ok(format!(
                "已截取当前页面并保存至 {save_path}（{ext_upper}，{byte_len} 字节）。"
            ))
            .with_model_images(vec![dest_str]);
        }

        let img_path = if let Some(cached) = cap.cached_path.filter(|p| p.is_file()) {
            cached
        } else {
            match write_ephemeral_browser_screenshot(&ctx.workspace_root, &cap.bytes, cap.ext) {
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

fn write_ephemeral_browser_screenshot(
    workspace_root: &std::path::Path,
    bytes: &[u8],
    ext: &str,
) -> std::io::Result<std::path::PathBuf> {
    const MAX_KEEP: usize = 20;
    let base = if !workspace_root.as_os_str().is_empty() && workspace_root.is_dir() {
        workspace_root.join(".mio-tmp")
    } else if let Some(td) = std::env::var("TMPDIR").ok().filter(|s| !s.trim().is_empty()) {
        std::path::PathBuf::from(td)
    } else {
        std::env::temp_dir() // temp-dir-ok: 仅无 workspace_root 与 TMPDIR 时的兜底
    };
    let dir = base.join("mio-browser-shots");
    std::fs::create_dir_all(&dir)?;
    if let Ok(entries) = std::fs::read_dir(&dir) {
        let mut files: Vec<(std::path::PathBuf, std::time::SystemTime)> = entries
            .flatten()
            .filter_map(|e| {
                let p = e.path();
                let m = e.metadata().ok()?;
                if !m.is_file() {
                    return None;
                }
                Some((p, m.modified().unwrap_or(std::time::SystemTime::UNIX_EPOCH)))
            })
            .collect();
        if files.len() >= MAX_KEEP {
            files.sort_by_key(|a| std::cmp::Reverse(a.1));
            for (old, _) in files.into_iter().skip(MAX_KEEP - 1) {
                let _ = std::fs::remove_file(old);
            }
        }
    }
    let ts = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    let dest = dir.join(format!("browser_{ts}.{ext}"));
    std::fs::write(&dest, bytes)?;
    Ok(dest)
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
}
