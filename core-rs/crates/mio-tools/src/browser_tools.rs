//! 全平台共享的 12 件 `browser_*` 公共工具壳（零平台分支）：
//! 桌面端由 `mio-platform-desktop`（Chrome/Edge CDP）驱动，未来安卓端由 `mio-platform-android`（WebView）驱动，
//! 两端共享完全一致的工具名称、参数 Schema 与权限等级。

use crate::platform::BrowserBackend;
use crate::registry::{Tool, ToolCallContext, ToolResult};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::ToolAccess;
use serde_json::{json, Map, Value};
use std::sync::Arc;

/// 将 12 件标准浏览器操控工具注册进工具表（仅当平台注入的 `BrowserBackend` 可用时调用）。
pub fn register_browser_tools(
    registry: &mut crate::registry::ToolRegistry,
    backend: Arc<dyn BrowserBackend>,
) {
    registry.register(Arc::new(BrowserOpenTool(backend.clone())));
    registry.register(Arc::new(BrowserNavigateTool(backend.clone())));
    registry.register(Arc::new(BrowserSnapshotTool(backend.clone())));
    registry.register(Arc::new(BrowserClickTool(backend.clone())));
    registry.register(Arc::new(BrowserTypeTool(backend.clone())));
    registry.register(Arc::new(BrowserScrollTool(backend.clone())));
    registry.register(Arc::new(BrowserEvalTool(backend.clone())));
    registry.register(Arc::new(BrowserScreenshotTool(backend.clone())));
    registry.register(Arc::new(BrowserTabsTool(backend.clone())));
    registry.register(Arc::new(BrowserBackTool(backend.clone())));
    registry.register(Arc::new(BrowserCloseTool(backend.clone())));
    registry.register(Arc::new(BrowserWaitTool(backend)));
}

fn opt_tab(args: &Map<String, Value>) -> Option<&str> {
    args.get("tab_id")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
}

// 1. browser_open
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
            description: "打开新浏览器标签页并访问指定 URL。".into(),
            input_schema: json!({
                "type": "object",
                "properties": { "url": { "type": "string", "description": "目标网址" } },
                "required": ["url"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(url) = args.get("url").and_then(Value::as_str).filter(|s| !s.trim().is_empty())
        else {
            return ToolResult::err("缺少参数 url。");
        };
        match self.0.open(url).await {
            Ok(tab) => ToolResult::ok(serde_json::to_string_pretty(&tab).unwrap_or_default()),
            Err(e) => ToolResult::err(e),
        }
    }
}

// 2. browser_navigate
struct BrowserNavigateTool(Arc<dyn BrowserBackend>);
#[async_trait]
impl Tool for BrowserNavigateTool {
    fn name(&self) -> &str {
        "browser_navigate"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "在当前或指定标签页导航到新 URL。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "url": { "type": "string" },
                    "tab_id": { "type": "string" }
                },
                "required": ["url"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(url) = args.get("url").and_then(Value::as_str).filter(|s| !s.trim().is_empty())
        else {
            return ToolResult::err("缺少参数 url。");
        };
        match self.0.navigate(opt_tab(args), url).await {
            Ok(tab) => ToolResult::ok(serde_json::to_string_pretty(&tab).unwrap_or_default()),
            Err(e) => ToolResult::err(e),
        }
    }
}

// 3. browser_snapshot
struct BrowserSnapshotTool(Arc<dyn BrowserBackend>);
#[async_trait]
impl Tool for BrowserSnapshotTool {
    fn name(&self) -> &str {
        "browser_snapshot"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "获取当前页面的可读文本快照与可交互元素索引。".into(),
            input_schema: json!({
                "type": "object",
                "properties": { "tab_id": { "type": "string" } }
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        match self.0.snapshot(opt_tab(args)).await {
            Ok(s) => ToolResult::ok(s),
            Err(e) => ToolResult::err(e),
        }
    }
}

// 4. browser_click
struct BrowserClickTool(Arc<dyn BrowserBackend>);
#[async_trait]
impl Tool for BrowserClickTool {
    fn name(&self) -> &str {
        "browser_click"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "点击页面上匹配 CSS 选择器的元素。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "selector": { "type": "string" },
                    "tab_id": { "type": "string" }
                },
                "required": ["selector"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(sel) = args
            .get("selector")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
        else {
            return ToolResult::err("缺少参数 selector。");
        };
        match self.0.click(opt_tab(args), sel).await {
            Ok(s) => ToolResult::ok(s),
            Err(e) => ToolResult::err(e),
        }
    }
}

// 5. browser_type
struct BrowserTypeTool(Arc<dyn BrowserBackend>);
#[async_trait]
impl Tool for BrowserTypeTool {
    fn name(&self) -> &str {
        "browser_type"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "向匹配 CSS 选择器的输入框写入文本并触发 input/change 事件。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "selector": { "type": "string" },
                    "text": { "type": "string" },
                    "tab_id": { "type": "string" }
                },
                "required": ["selector", "text"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(sel) = args.get("selector").and_then(Value::as_str) else {
            return ToolResult::err("缺少参数 selector。");
        };
        let Some(text) = args.get("text").and_then(Value::as_str) else {
            return ToolResult::err("缺少参数 text。");
        };
        match self.0.type_text(opt_tab(args), sel, text).await {
            Ok(s) => ToolResult::ok(s),
            Err(e) => ToolResult::err(e),
        }
    }
}

// 6. browser_scroll
struct BrowserScrollTool(Arc<dyn BrowserBackend>);
#[async_trait]
impl Tool for BrowserScrollTool {
    fn name(&self) -> &str {
        "browser_scroll"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "垂直滚动当前页面（正数向下，负数向上）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "delta_y": { "type": "integer", "default": 600 },
                    "tab_id": { "type": "string" }
                }
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let dy = args.get("delta_y").and_then(Value::as_i64).unwrap_or(600) as i32;
        match self.0.scroll(opt_tab(args), dy).await {
            Ok(s) => ToolResult::ok(s),
            Err(e) => ToolResult::err(e),
        }
    }
}

// 7. browser_eval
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
            description: "在当前页面上下文执行一段 JavaScript 表达式并返回序列化结果。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "script": { "type": "string" },
                    "tab_id": { "type": "string" }
                },
                "required": ["script"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(script) = args
            .get("script")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
        else {
            return ToolResult::err("缺少参数 script。");
        };
        match self.0.eval_js(opt_tab(args), script).await {
            Ok(s) => ToolResult::ok(s),
            Err(e) => ToolResult::err(e),
        }
    }
}

// 8. browser_screenshot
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
            description: "截取当前页面 PNG 截图并返回字节大小摘要（可选保存到工作区路径）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "tab_id": { "type": "string" },
                    "save_path": { "type": "string", "description": "可选工作区相对保存路径" }
                }
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        match self.0.screenshot(opt_tab(args)).await {
            Ok(bytes) => {
                if let Some(rel) = args
                    .get("save_path")
                    .and_then(Value::as_str)
                    .filter(|s| !s.trim().is_empty())
                {
                    match crate::registry::resolve_safe_path(&ctx.workspace_root, rel) {
                        Ok(dest) => {
                            if let Some(p) = dest.parent() {
                                let _ = std::fs::create_dir_all(p);
                            }
                            if let Err(e) = std::fs::write(&dest, &bytes) {
                                return ToolResult::err(format!("保存截图失败：{e}"));
                            }
                            return ToolResult::ok(format!(
                                "已保存页面截图至 {rel}（{} 字节）。",
                                bytes.len()
                            ));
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

// 9. browser_tabs
struct BrowserTabsTool(Arc<dyn BrowserBackend>);
#[async_trait]
impl Tool for BrowserTabsTool {
    fn name(&self) -> &str {
        "browser_tabs"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "列出当前打开的所有浏览器标签页（ID、标题与 URL）。".into(),
            input_schema: json!({ "type": "object", "properties": {} }),
        }
    }
    async fn invoke(&self, _args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        match self.0.list_tabs().await {
            Ok(tabs) => ToolResult::ok(serde_json::to_string_pretty(&tabs).unwrap_or_default()),
            Err(e) => ToolResult::err(e),
        }
    }
}

// 10. browser_back
struct BrowserBackTool(Arc<dyn BrowserBackend>);
#[async_trait]
impl Tool for BrowserBackTool {
    fn name(&self) -> &str {
        "browser_back"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "在当前或指定标签页中后退一页。".into(),
            input_schema: json!({
                "type": "object",
                "properties": { "tab_id": { "type": "string" } }
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        match self.0.back(opt_tab(args)).await {
            Ok(s) => ToolResult::ok(s),
            Err(e) => ToolResult::err(e),
        }
    }
}

// 11. browser_close
struct BrowserCloseTool(Arc<dyn BrowserBackend>);
#[async_trait]
impl Tool for BrowserCloseTool {
    fn name(&self) -> &str {
        "browser_close"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "关闭指定或当前浏览器标签页。".into(),
            input_schema: json!({
                "type": "object",
                "properties": { "tab_id": { "type": "string" } }
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        match self.0.close(opt_tab(args)).await {
            Ok(s) => ToolResult::ok(s),
            Err(e) => ToolResult::err(e),
        }
    }
}

// 12. browser_wait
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
            description: "等待指定毫秒数（上限 10000ms）以等待动态页面渲染完成。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "ms": { "type": "integer", "default": 1000 }
                }
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let ms = args
            .get("ms")
            .and_then(Value::as_u64)
            .unwrap_or(1000)
            .min(10_000);
        match self.0.wait(ms).await {
            Ok(s) => ToolResult::ok(s),
            Err(e) => ToolResult::err(e),
        }
    }
}
