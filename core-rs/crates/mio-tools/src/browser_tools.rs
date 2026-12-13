//! 全平台共享的 12 件 `browser_*` 公共工具壳（1:1 对齐 JVM `core:browser-core`）：
//! `browser_session`、`browser_tabs`、`browser_open`、`browser_handoff`、
//! `browser_observe`、`browser_read`、`browser_screenshot`、`browser_wait`、
//! `browser_act`、`browser_touch`、`browser_eval`、`browser_cookies`。

use crate::browser_locator::{
    build_resolve_locator_js, extract_act_target, format_locator_miss, new_locator_marker,
    parse_locator_outcome, ActTarget,
};
use crate::platform::BrowserBackend;
use crate::registry::{arg_bool, arg_str, arg_usize, resolve_safe_path, Tool, ToolCallContext, ToolResult};
use crate::web_grab::{apply_script_filter, apply_slice, html_to_markdown};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::ToolAccess;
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
    registry.register(Arc::new(BrowserWaitTool(backend.clone())));
    registry.register(Arc::new(BrowserActTool(backend.clone())));
    registry.register(Arc::new(BrowserTouchTool(backend.clone())));
    registry.register(Arc::new(BrowserEvalTool(backend.clone())));
    registry.register(Arc::new(BrowserCookiesTool(backend)));
}

fn opt_tab(args: &Map<String, Value>) -> Option<&str> {
    arg_str(args, "tab_id")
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
        match arg_str(args, "action") {
            Some("status") => match self.0.session_status().await {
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
            Some("start") => {
                let desktop = args.get("desktop").and_then(Value::as_bool);
                let reveal = arg_bool(args, "reveal");
                match self.0.start_session(arg_str(args, "url"), desktop, reveal).await {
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
            Some("close") => match self.0.close_session().await {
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
        match arg_str(args, "action").unwrap_or("list") {
            "list" => match self.0.session_status().await {
                Ok(st) => ToolResult::ok(serde_json::to_string_pretty(&st.tabs).unwrap_or_default()),
                Err(e) => ToolResult::err(e),
            },
            "new" => {
                let desktop = args.get("desktop").and_then(Value::as_bool);
                match self
                    .0
                    .open_with_options(arg_str(args, "url").unwrap_or("about:blank"), desktop)
                    .await
                {
                    Ok(tab) => ToolResult::ok(serde_json::to_string_pretty(&tab).unwrap_or_default()),
                    Err(e) => ToolResult::err(e),
                }
            }
            "switch" => {
                let Some(tid) = arg_str(args, "tab_id") else {
                    return ToolResult::err("switch 缺少参数 tab_id。");
                };
                match self.0.snapshot(Some(tid)).await {
                    Ok(_) => ToolResult::ok(format!("已切换并激活标签页 {tid}。")),
                    Err(e) => ToolResult::err(e),
                }
            }
            "close" => {
                let Some(tid) = arg_str(args, "tab_id") else {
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
            other => ToolResult::err(format!("不支持的 browser_tabs action：{other}")),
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
                    "trace_history": { "type": "boolean" }
                },
                "required": ["url"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(url) = arg_str(args, "url") else {
            return ToolResult::err("缺少参数 url。");
        };
        let desktop = args.get("desktop").and_then(Value::as_bool);
        let res = if arg_bool(args, "new_tab") {
            self.0.open_with_options(url, desktop).await
        } else {
            match self.0.navigate_with_options(opt_tab(args), url, desktop).await {
                Ok(tab) => Ok(tab),
                Err(_) => self.0.open_with_options(url, desktop).await,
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
        let st = self.0.session_status().await.ok();
        let active_url = st
            .as_ref()
            .and_then(|s| s.tabs.iter().find(|t| t.active).or_else(|| s.tabs.first()))
            .map(|t| t.url.clone())
            .unwrap_or_default();
        let visible = st.as_ref().is_some_and(|s| s.visible);
        let hint = if visible {
            format!("请由用户在当前可见浏览器窗口中手动完成（{kind}）：{reason}")
        } else {
            format!("请由用户手动完成（{kind}）：{reason}（如需弹出可见浏览器窗口供用户操作，可调用 browser_session(action=\"start\", reveal=true, url=...)）")
        };
        ToolResult::ok(
            serde_json::to_string_pretty(&json!({
                "status": "handoff_requested",
                "kind": kind,
                "reason": reason,
                "url": active_url,
                "visible": visible,
                "message": hint,
            }))
            .unwrap_or_default(),
        )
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
        match self.0.snapshot(opt_tab(args)).await {
            Ok(snap) => {
                if let Some(q) = arg_str(args, "query") {
                    let ql = q.to_ascii_lowercase();
                    let filtered: Vec<&str> = snap
                        .lines()
                        .filter(|l| l.to_ascii_lowercase().contains(&ql))
                        .collect();
                    if !filtered.is_empty() {
                        return ToolResult::ok(filtered.join("\n"));
                    }
                }
                ToolResult::ok(snap)
            }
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
        let format = arg_str(args, "format").unwrap_or("markdown");
        let selector = arg_str(args, "selector");
        let js = if let Some(sel) = selector {
            let sel_json = serde_json::to_string(sel).unwrap_or_else(|_| "\"body\"".into());
            format!(
                "(() => {{ const el = document.querySelector({sel_json}) || document.body; return el ? el.innerHTML : ''; }})()"
            )
        } else {
            "document.documentElement ? document.documentElement.outerHTML : ''".to_string()
        };
        let raw_html = match self.0.eval_js(opt_tab(args), &js).await {
            Ok(h) => h,
            Err(_) => match self.0.snapshot(opt_tab(args)).await {
                Ok(s) => s,
                Err(e) => return ToolResult::err(e),
            },
        };
        let rendered = match format.to_ascii_lowercase().as_str() {
            "html" => raw_html,
            "text" => html_to_markdown(&raw_html),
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
        let max_chars = arg_usize(args, "max_chars").unwrap_or(24_000).clamp(500, 80_000);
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
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "截取当前浏览器可视画面并保存（可配合 browser_touch 按坐标定位操作）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "grid": { "type": "boolean" },
                    "numbers": { "type": "boolean" },
                    "quality": { "type": "integer" },
                    "save_path": { "type": "string", "description": "可选工作区相对保存路径" },
                    "tab_id": { "type": "string" }
                }
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        match self.0.screenshot(opt_tab(args)).await {
            Ok(bytes) => {
                if let Some(rel) = arg_str(args, "save_path") {
                    match resolve_safe_path(&ctx.workspace_root, rel) {
                        Ok(dest) => {
                            if let Some(p) = dest.parent() {
                                let _ = std::fs::create_dir_all(p);
                            }
                            if let Err(e) = std::fs::write(&dest, &bytes) {
                                return ToolResult::err(format!("保存截图失败：{e}"));
                            }
                            return ToolResult::ok(format!("已保存页面截图至 {rel}（{} 字节）。", bytes.len()));
                        }
                        Err(e) => return ToolResult::err(e),
                    }
                }
                ToolResult::ok(format!("页面截图完成（PNG，{} 字节）。", bytes.len()))
            }
            Err(e) => ToolResult::err(e),
        }
    }
}

// 8. browser_wait
struct BrowserWaitTool(Arc<dyn BrowserBackend>);
#[async_trait]
impl Tool for BrowserWaitTool {
    fn name(&self) -> &str {
        "browser_wait"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "等待当前网页满足指定条件（text_appear / text_disappear / selector_appear / selector_disappear / url_contains / ms）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "condition": {
                        "type": "string",
                        "enum": ["text_appear", "text_disappear", "selector_appear", "selector_disappear", "url_contains", "ms"]
                    },
                    "value": { "type": "string" },
                    "timeout_ms": { "type": "integer", "description": "超时或等待毫秒数（50..15000）" },
                    "tab_id": { "type": "string" }
                },
                "required": ["condition"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let cond = arg_str(args, "condition").unwrap_or("ms");
        let timeout = args
            .get("timeout_ms")
            .or_else(|| args.get("ms"))
            .and_then(Value::as_u64)
            .unwrap_or(if cond == "ms" { 1000 } else { 5000 })
            .clamp(50, 15_000);
        if cond == "ms" {
            return match self.0.wait(timeout).await {
                Ok(s) => ToolResult::ok(s),
                Err(e) => ToolResult::err(e),
            };
        }
        let Some(val) = arg_str(args, "value") else {
            return ToolResult::err("条件等待缺少参数 value。");
        };
        let deadline = std::time::Instant::now() + std::time::Duration::from_millis(timeout);
        let val_json = serde_json::to_string(val).unwrap_or_else(|_| "\"\"".into());
        let check_js = match cond {
            "text_appear" => format!("(document.body?.innerText || '').includes({val_json})"),
            "text_disappear" => format!("!(document.body?.innerText || '').includes({val_json})"),
            "selector_appear" => format!("Boolean(document.querySelector({val_json}))"),
            "selector_disappear" => format!("!document.querySelector({val_json})"),
            "url_contains" => format!("location.href.includes({val_json})"),
            other => return ToolResult::err(format!("不支持的等待条件：{other}")),
        };
        loop {
            if let Ok(res) = self.0.eval_js(opt_tab(args), &check_js).await {
                if res.trim() == "true" {
                    return ToolResult::ok(format!("等待条件已满足：{cond} ({val})"));
                }
            }
            if std::time::Instant::now() >= deadline {
                return ToolResult::err(format!("等待超时（{timeout}ms）：条件 {cond} ({val}) 未满足。"));
            }
            let _ = self.0.wait(250).await;
        }
    }
}

// 9. browser_act
struct BrowserActTool(Arc<dyn BrowserBackend>);
#[async_trait]
impl Tool for BrowserActTool {
    fn name(&self) -> &str {
        "browser_act"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "对当前页执行高级语义操作：click / fill / select / clear / hover / press_key / scroll / scroll_to / back / forward / reload。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "action": {
                        "type": "string",
                        "enum": ["click", "fill", "select", "clear", "hover", "press_key", "scroll", "scroll_to", "back", "forward", "reload"]
                    },
                    "target": { "type": "string", "description": "控件引用或 CSS 选择器" },
                    "locator": {
                        "type": "object",
                        "properties": {
                            "by": { "type": "string", "enum": ["role", "text", "label", "placeholder", "css"] },
                            "value": { "type": "string" },
                            "role": { "type": "string" },
                            "exact": { "type": "boolean" },
                            "index": { "type": "integer" },
                            "within": { "type": "string" }
                        }
                    },
                    "value": { "type": "string" },
                    "direction": { "type": "string", "enum": ["up", "down", "top", "bottom"] },
                    "tab_id": { "type": "string" }
                },
                "required": ["action"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(action) = arg_str(args, "action") else {
            return ToolResult::err("缺少参数 action。");
        };
        let tab = opt_tab(args);
        let selector = match resolve_act_target_selector(self.0.as_ref(), tab, args).await {
            Ok(sel) => sel,
            Err(err_msg) => return ToolResult::err(err_msg),
        };
        match action {
            "back" => map_res(self.0.back(tab).await),
            "forward" => map_res(self.0.eval_js(tab, "history.forward(); 'forward'").await),
            "reload" => map_res(self.0.eval_js(tab, "location.reload(); 'reloaded'").await),
            "scroll" | "scroll_to" => {
                let dy = match arg_str(args, "direction").unwrap_or("down") {
                    "up" => -600,
                    "top" => -100_000,
                    "bottom" => 100_000,
                    _ => 600,
                };
                map_res(self.0.scroll(tab, dy).await)
            }
            "press_key" => {
                let key = arg_str(args, "value").unwrap_or("Enter");
                let kj = serde_json::to_string(key).unwrap_or_else(|_| "\"Enter\"".into());
                let js = format!(
                    "(() => {{ const el = document.activeElement || document.body; el.dispatchEvent(new KeyboardEvent('keydown', {{key:{kj}, bubbles:true}})); el.dispatchEvent(new KeyboardEvent('keyup', {{key:{kj}, bubbles:true}})); return 'pressed:' + {kj}; }})()"
                );
                map_res(self.0.eval_js(tab, &js).await)
            }
            "click" => match selector {
                Some(sel) => map_res(self.0.click(tab, &sel).await),
                None => ToolResult::err("click 需要提供 locator 或 target。"),
            },
            "fill" => match (selector, args.get("value").and_then(Value::as_str)) {
                (Some(sel), Some(val)) => map_res(self.0.type_text(tab, &sel, val).await),
                _ => ToolResult::err("fill 需要提供 locator/target 与 value。"),
            },
            "clear" => match selector {
                Some(sel) => map_res(self.0.type_text(tab, &sel, "").await),
                None => ToolResult::err("clear 需要提供 locator 或 target。"),
            },
            "hover" | "select" => {
                let Some(sel) = selector else {
                    return ToolResult::err(format!("{action} 需要提供 locator 或 target。"));
                };
                let sj = serde_json::to_string(&sel).unwrap_or_default();
                let vj = serde_json::to_string(arg_str(args, "value").unwrap_or("")).unwrap_or_default();
                let js = if action == "hover" {
                    format!("(() => {{ const e = document.querySelector({sj}); if(!e) return 'not_found'; e.dispatchEvent(new MouseEvent('mouseover', {{bubbles:true}})); return 'hovered'; }})()")
                } else {
                    format!("(() => {{ const e = document.querySelector({sj}); if(!e) return 'not_found'; e.value = {vj}; e.dispatchEvent(new Event('change', {{bubbles:true}})); return 'selected'; }})()")
                };
                map_res(self.0.eval_js(tab, &js).await)
            }
            other => ToolResult::err(format!("不支持的 browser_act action：{other}")),
        }
    }
}

// 10. browser_touch
struct BrowserTouchTool(Arc<dyn BrowserBackend>);
#[async_trait]
impl Tool for BrowserTouchTool {
    fn name(&self) -> &str {
        "browser_touch"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "按 0..1000 归一化可视区坐标派发指针/触控事件（tap / double_tap / long_press / swipe）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "action": { "type": "string", "enum": ["tap", "double_tap", "long_press", "swipe"] },
                    "x": { "type": "integer" },
                    "y": { "type": "integer" },
                    "from_x": { "type": "integer" },
                    "from_y": { "type": "integer" },
                    "to_x": { "type": "integer" },
                    "to_y": { "type": "integer" },
                    "duration_ms": { "type": "integer" },
                    "tab_id": { "type": "string" }
                },
                "required": ["action"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(action) = arg_str(args, "action") else {
            return ToolResult::err("缺少参数 action。");
        };
        let tab = opt_tab(args);
        if action == "swipe" {
            let fy = args.get("from_y").and_then(Value::as_i64).unwrap_or(500);
            let ty = args.get("to_y").and_then(Value::as_i64).unwrap_or(200);
            let dy = ((fy - ty) as i32).clamp(-2000, 2000);
            return map_res(self.0.scroll(tab, dy).await);
        }
        let x = args.get("x").and_then(Value::as_i64).unwrap_or(500).clamp(0, 1000);
        let y = args.get("y").and_then(Value::as_i64).unwrap_or(500).clamp(0, 1000);
        let js = format!(
            "(() => {{ const px = Math.round(window.innerWidth * {x} / 1000); const py = Math.round(window.innerHeight * {y} / 1000); const el = document.elementFromPoint(px, py); if (!el) return 'no_element_at_point'; el.click(); return 'tapped:' + el.tagName; }})()"
        );
        map_res(self.0.eval_js(tab, &js).await)
    }
}

// 11. browser_eval
struct BrowserEvalTool(Arc<dyn BrowserBackend>);
#[async_trait]
impl Tool for BrowserEvalTool {
    fn name(&self) -> &str {
        "browser_eval"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "在当前页主 JS 世界执行受控表达式或异步脚本并返回序列化结果。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "expression": { "type": "string", "description": "要执行的 JavaScript 表达式或 IIFE（上限 16000 字符）" },
                    "timeout_ms": { "type": "integer" },
                    "tab_id": { "type": "string" }
                },
                "required": ["expression"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(expr) = arg_str(args, "expression").or_else(|| arg_str(args, "script")) else {
            return ToolResult::err("缺少参数 expression。");
        };
        map_res(self.0.eval_js(opt_tab(args), expr).await)
    }
}

// 12. browser_cookies
struct BrowserCookiesTool(Arc<dyn BrowserBackend>);
#[async_trait]
impl Tool for BrowserCookiesTool {
    fn name(&self) -> &str {
        "browser_cookies"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "读取或清理当前页面可见的 Cookie（list 返回脱敏键名摘要；clear_domain 清理当前页可见 Cookie）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "action": { "type": "string", "enum": ["list", "clear_domain"] },
                    "domain": { "type": "string" },
                    "tab_id": { "type": "string" }
                },
                "required": ["action"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let tab = opt_tab(args);
        match arg_str(args, "action").unwrap_or("list") {
            "list" => map_res(
                self.0
                    .eval_js(
                        tab,
                        "document.cookie.split(';').map(s => s.trim().split('=')[0]).filter(Boolean).join(', ') || '(无可见 Cookie)'",
                    )
                    .await,
            ),
            "clear_domain" => map_res(
                self.0
                    .eval_js(
                        tab,
                        "(() => { document.cookie.split(';').forEach(c => { const k = c.split('=')[0].trim(); if (k) document.cookie = k + '=;expires=Thu, 01 Jan 1970 00:00:00 GMT;path=/'; }); return 'cleared'; })()",
                    )
                    .await,
            ),
            other => ToolResult::err(format!("不支持的 browser_cookies action：{other}")),
        }
    }
}

async fn resolve_act_target_selector(
    backend: &dyn BrowserBackend,
    tab: Option<&str>,
    args: &Map<String, Value>,
) -> Result<Option<String>, String> {
    match extract_act_target(args) {
        ActTarget::Missing => Ok(None),
        ActTarget::DirectCss(sel) => Ok(Some(sel)),
        ActTarget::Semantic(loc) => {
            let marker = new_locator_marker();
            let js = build_resolve_locator_js(&loc, &marker);
            let raw = backend.eval_js(tab, &js).await?;
            let outcome = parse_locator_outcome(&raw)
                .ok_or_else(|| format!("解析页面元素定位结果失败：{raw}"))?;
            if outcome.ok && !outcome.selector.is_empty() {
                Ok(Some(outcome.selector))
            } else {
                Err(format_locator_miss(&loc, &outcome))
            }
        }
    }
}

fn map_res(res: Result<String, String>) -> ToolResult {
    match res {
        Ok(s) => ToolResult::ok(s),
        Err(e) => ToolResult::err(e),
    }
}
