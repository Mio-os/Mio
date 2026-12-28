//! 浏览器交互与控制工具（8..12：`browser_wait`、`browser_act`、`browser_touch`、`browser_eval`、`browser_cookies`）。

use crate::browser_helpers::{build_touch_js, parse_opt_enum, parse_opt_positive_int};
use crate::browser_locator::{
    build_resolve_locator_js, extract_act_target, format_locator_miss, new_locator_marker,
    parse_locator_outcome, ActTarget,
};
use crate::platform::BrowserBackend;
use crate::registry::{arg_str, Tool, ToolCallContext, ToolRegistry, ToolResult};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{ToolAccess, ToolExecutionMode};
use serde::Deserialize;
use serde_json::{json, Map, Value};
use std::sync::Arc;

pub(crate) fn register_browser_action_tools(
    registry: &mut ToolRegistry,
    backend: Arc<dyn BrowserBackend>,
) {
    registry.register(Arc::new(BrowserWaitTool(backend.clone())));
    registry.register(Arc::new(BrowserActTool(backend.clone())));
    registry.register(Arc::new(BrowserTouchTool(backend.clone())));
    registry.register(Arc::new(BrowserEvalTool(backend.clone())));
    registry.register(Arc::new(BrowserCookiesTool(backend)));
}

fn opt_tab(args: &Map<String, Value>) -> Option<&str> {
    arg_str(args, "tab_id")
}

fn map_res(res: Result<String, String>) -> ToolResult {
    match res {
        Ok(s) => ToolResult::ok(s),
        Err(e) => ToolResult::err(e),
    }
}

const WAIT_MIN_MS: u64 = 50;
const WAIT_MAX_MS: u64 = 15_000;
const WAIT_DEFAULT_MS_DELAY: u64 = 1_000;
const WAIT_DEFAULT_CONDITION_MS: u64 = 5_000;

#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
struct BrowserWaitArgs {
    #[serde(default)]
    condition: Option<String>,
    #[serde(default)]
    value: Option<String>,
    #[serde(default)]
    timeout_ms: Option<Value>,
    #[serde(default)]
    tab_id: Option<String>,
}

fn parse_wait_timeout_ms(cond: &str, raw: Option<&Value>) -> Result<u64, String> {
    let default_ms = if cond == "ms" {
        WAIT_DEFAULT_MS_DELAY
    } else {
        WAIT_DEFAULT_CONDITION_MS
    };
    let Some(val) = raw else {
        return Ok(default_ms);
    };
    if val.is_null() {
        return Ok(default_ms);
    }
    let parsed_i128 = if let Some(u) = val.as_u64() {
        i128::from(u)
    } else if let Some(i) = val.as_i64() {
        i128::from(i)
    } else {
        return Err(format!(
            "timeout_ms 必须是 50..15000 范围内的整数毫秒（当前值：{val}）。"
        ));
    };
    if cond != "ms" && parsed_i128 == 0 {
        return Ok(WAIT_DEFAULT_CONDITION_MS);
    }
    if parsed_i128 < i128::from(WAIT_MIN_MS) || parsed_i128 > i128::from(WAIT_MAX_MS) {
        return Err(format!(
            "timeout_ms 超出合法范围 50..15000（当前值：{parsed_i128}ms），请传入 50 到 15000 之间的整数毫秒。"
        ));
    }
    Ok(parsed_i128 as u64)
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
    fn execution_mode(&self) -> ToolExecutionMode {
        ToolExecutionMode::Exclusive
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
                    "timeout_ms": { "type": "integer", "description": "超时或等待毫秒数（50..15000；条件等待默认 5000，ms 默认 1000）" },
                    "tab_id": { "type": "string" }
                },
                "required": ["condition"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if ctx.cancel.is_cancelled() {
            return ToolResult::err("已取消 browser_wait 等待。");
        }
        let parsed: BrowserWaitArgs = match serde_json::from_value(Value::Object(args.clone())) {
            Ok(v) => v,
            Err(e) => {
                return ToolResult::err(format!(
                    "browser_wait 参数格式错误：{e}（支持参数：condition, value, timeout_ms, tab_id）"
                ))
            }
        };
        let Some(cond) = parsed
            .condition
            .as_deref()
            .map(|s| s.trim().to_ascii_lowercase())
            .filter(|s| !s.is_empty())
        else {
            return ToolResult::err(
                "缺少参数 condition（支持：text_appear / text_disappear / selector_appear / selector_disappear / url_contains / ms）。",
            );
        };
        let cond = cond.as_str();
        if !matches!(
            cond,
            "text_appear"
                | "text_disappear"
                | "selector_appear"
                | "selector_disappear"
                | "url_contains"
                | "ms"
        ) {
            return ToolResult::err(format!(
                "不支持的等待条件：{cond}（支持：text_appear / text_disappear / selector_appear / selector_disappear / url_contains / ms）。"
            ));
        }
        let val = parsed.value.as_deref().map(str::trim).filter(|s| !s.is_empty());
        if cond != "ms" && val.is_none() {
            return ToolResult::err("条件等待缺少参数 value。");
        }
        let timeout = match parse_wait_timeout_ms(cond, parsed.timeout_ms.as_ref()) {
            Ok(ms) => ms,
            Err(e) => return ToolResult::err(e),
        };
        let tab = parsed.tab_id.as_deref().map(str::trim).filter(|s| !s.is_empty());
        let native_res = tokio::select! {
            biased;
            _ = ctx.cancel.cancelled() => return ToolResult::err("已取消 browser_wait 等待。"),
            res = self.0.native_wait(tab, cond, val, timeout) => res,
        };
        if let Some(res) = native_res {
            return map_res(res);
        }
        if cond == "ms" {
            return tokio::select! {
                biased;
                _ = ctx.cancel.cancelled() => ToolResult::err("已取消 browser_wait 等待。"),
                res = self.0.wait(timeout) => map_res(res),
            };
        }
        let val = val.expect("validated above");
        let deadline = std::time::Instant::now() + std::time::Duration::from_millis(timeout);
        let val_json = serde_json::to_string(val).unwrap_or_else(|_| "\"\"".into());
        let check_js = match cond {
            "text_appear" => format!("((document.body && document.body.innerText) || '').includes({val_json})"),
            "text_disappear" => format!("!((document.body && document.body.innerText) || '').includes({val_json})"),
            "selector_appear" => format!("Boolean(document.querySelector({val_json}))"),
            "selector_disappear" => format!("!document.querySelector({val_json})"),
            "url_contains" => format!("location.href.includes({val_json})"),
            other => return ToolResult::err(format!("不支持的等待条件：{other}")),
        };
        loop {
            if ctx.cancel.is_cancelled() {
                return ToolResult::err("已取消 browser_wait 等待。");
            }
            let eval_res = tokio::select! {
                biased;
                _ = ctx.cancel.cancelled() => return ToolResult::err("已取消 browser_wait 等待。"),
                res = self.0.eval_js(tab, &check_js) => res,
            };
            if let Ok(res) = eval_res {
                if res.trim() == "true" {
                    return ToolResult::ok(format!("等待条件已满足：{cond} ({val})"));
                }
            }
            if std::time::Instant::now() >= deadline {
                return ToolResult::err(format!("等待超时（{timeout}ms）：条件 {cond} ({val}) 未满足。"));
            }
            tokio::select! {
                biased;
                _ = ctx.cancel.cancelled() => return ToolResult::err("已取消 browser_wait 等待。"),
                _ = self.0.wait(250) => {}
            }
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
            description: "对当前页执行高级语义操作：click / fill / select / clear / hover / press_key / scroll / scroll_to / back / forward / reload。定位元素优先用 locator（语义定位），或用 target（纯 CSS 选择器简写）；两者二选一（同时传入时 locator 优先）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "action": {
                        "type": "string",
                        "enum": ["click", "fill", "select", "clear", "hover", "press_key", "scroll", "scroll_to", "back", "forward", "reload"]
                    },
                    "locator": {
                        "type": "object",
                        "description": "推荐：语义定位对象（与 target 二选一，同时传入时优先使用 locator）",
                        "properties": {
                            "by": { "type": "string", "enum": ["role", "text", "label", "placeholder", "css"] },
                            "value": { "type": "string" },
                            "role": { "type": "string" },
                            "exact": { "type": "boolean" },
                            "index": { "type": "integer" },
                            "within": { "type": "string" }
                        }
                    },
                    "target": { "type": "string", "description": "简写：browser_observe 返回的控件引用（documentId:id）或纯 CSS 选择器（与 locator 二选一）" },
                    "value": { "type": "string", "description": "fill/select 的输入值或 press_key 的按键名" },
                    "direction": { "type": "string", "enum": ["up", "down", "top", "bottom"] },
                    "wait_text": { "type": "string", "description": "可选：动作执行后等待新出现的页面文字" },
                    "tab_id": { "type": "string" }
                },
                "required": ["action"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(raw_action) = arg_str(args, "action") else {
            return ToolResult::err("缺少参数 action。");
        };
        let action_norm = raw_action.trim().to_ascii_lowercase();
        let action = action_norm.as_str();
        if !matches!(
            action,
            "click"
                | "fill"
                | "select"
                | "clear"
                | "hover"
                | "press_key"
                | "scroll"
                | "scroll_to"
                | "back"
                | "forward"
                | "reload"
        ) {
            return ToolResult::err(format!("不支持的 browser_act action：{raw_action}"));
        }
        let scroll_dir = if action == "scroll" {
            match parse_opt_enum(args, "direction", &["up", "down", "top", "bottom"], Some("down")) {
                Ok(dir) => dir,
                Err(e) => return ToolResult::err(e),
            }
        } else {
            None
        };
        let press_key_val = if action == "press_key" {
            match arg_str(args, "value") {
                Some(k) => Some(k),
                None => return ToolResult::err("press_key 缺少非空按键名参数 value。"),
            }
        } else {
            None
        };
        let tab = opt_tab(args);
        let mut native_args = args.clone();
        native_args.insert("action".to_string(), Value::String(action_norm.clone()));
        if let Some(ref dir) = scroll_dir {
            native_args.insert("direction".to_string(), Value::String(dir.clone()));
        }
        if let Some(res) = self.0.native_act(tab, &native_args).await {
            return map_res(res);
        }
        let selector = match resolve_act_target_selector(self.0.as_ref(), tab, args).await {
            Ok(sel) => sel,
            Err(err_msg) => return ToolResult::err(err_msg),
        };
        match action {
            "back" => map_res(self.0.back(tab).await),
            "forward" => map_res(self.0.eval_js(tab, "history.forward(); 'forward'").await),
            "reload" => map_res(self.0.eval_js(tab, "location.reload(); 'reloaded'").await),
            "scroll" => {
                let dy = match scroll_dir.as_deref().unwrap_or("down") {
                    "up" => -600,
                    "top" => -100_000,
                    "bottom" => 100_000,
                    "down" => 600,
                    other => return ToolResult::err(format!("不支持的滚动方向 direction：{other}")),
                };
                map_res(self.0.scroll(tab, dy).await)
            }
            "scroll_to" => match selector {
                Some(sel) => {
                    let sj = serde_json::to_string(&sel).unwrap_or_default();
                    let js = format!(
                        "(() => {{ const e = document.querySelector({sj}); if(!e) return 'not_found'; e.scrollIntoView({{behavior:'instant', block:'center'}}); return 'scrolled_to:' + e.tagName; }})()"
                    );
                    match self.0.eval_js(tab, &js).await {
                        Ok(r) if r == "not_found" => ToolResult::err(format!("未找到待滚动元素：{sel}")),
                        other => map_res(other),
                    }
                }
                None => ToolResult::err("scroll_to 需要提供 locator 或 target。"),
            },
            "press_key" => {
                let key = press_key_val.expect("validated above");
                let kj = serde_json::to_string(key).unwrap_or_else(|_| "\"Enter\"".into());
                let js = if let Some(sel) = selector {
                    let sj = serde_json::to_string(&sel).unwrap_or_default();
                    format!(
                        "(() => {{ const el = document.querySelector({sj}); if (!el) return 'not_found'; if (el.focus) el.focus(); el.dispatchEvent(new KeyboardEvent('keydown', {{key:{kj}, bubbles:true}})); el.dispatchEvent(new KeyboardEvent('keyup', {{key:{kj}, bubbles:true}})); return 'pressed:' + {kj}; }})()"
                    )
                } else {
                    format!(
                        "(() => {{ const el = document.activeElement || document.body; el.dispatchEvent(new KeyboardEvent('keydown', {{key:{kj}, bubbles:true}})); el.dispatchEvent(new KeyboardEvent('keyup', {{key:{kj}, bubbles:true}})); return 'pressed:' + {kj}; }})()"
                    )
                };
                match self.0.eval_js(tab, &js).await {
                    Ok(r) if r == "not_found" => ToolResult::err("未找到按键目标元素。"),
                    other => map_res(other),
                }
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
                match self.0.eval_js(tab, &js).await {
                    Ok(r) if r == "not_found" => ToolResult::err(format!("未找到元素：{sel}")),
                    other => map_res(other),
                }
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
        let Some(raw_action) = arg_str(args, "action") else {
            return ToolResult::err("缺少参数 action。");
        };
        let action = raw_action.trim().to_ascii_lowercase();
        let js = match build_touch_js(&action, args) {
            Ok(s) => s,
            Err(e) => return ToolResult::err(e),
        };
        let mut native_args = args.clone();
        native_args.insert("action".to_string(), Value::String(action));
        if let Some(res) = self.0.native_touch(opt_tab(args), &native_args).await {
            return map_res(res);
        }
        match self.0.eval_js(opt_tab(args), &js).await {
            Ok(raw) => match serde_json::from_str::<Value>(&raw) {
                Ok(v) if v.get("ok").and_then(Value::as_bool) == Some(false) => ToolResult::err(
                    v.get("error")
                        .and_then(Value::as_str)
                        .unwrap_or("触控操作失败"),
                ),
                Ok(v) => ToolResult::ok(
                    v.get("message")
                        .and_then(Value::as_str)
                        .unwrap_or(&raw)
                        .to_string(),
                ),
                Err(_) => ToolResult::ok(raw),
            },
            Err(e) => ToolResult::err(e),
        }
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
    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if ctx.cancel.is_cancelled() {
            return ToolResult::err("已取消 browser_eval 执行。");
        }
        const MAX_EVAL_EXPR_CHARS: usize = 16_000;
        let Some(expr) = arg_str(args, "expression") else {
            return ToolResult::err("缺少参数 expression。");
        };
        let char_len = expr.chars().count();
        if char_len > MAX_EVAL_EXPR_CHARS {
            return ToolResult::err(format!(
                "browser_eval 脚本过长（{char_len} 字符，上限 {MAX_EVAL_EXPR_CHARS} 字符），请精简或拆分执行。"
            ));
        }
        let timeout_ms = match parse_opt_positive_int(args, "timeout_ms", None) {
            Ok(v) => v.map(|n| n as u64).unwrap_or(15_000).clamp(100, 30_000),
            Err(e) => return ToolResult::err(e),
        };
        tokio::select! {
            biased;
            _ = ctx.cancel.cancelled() => ToolResult::err("已取消 browser_eval 执行。"),
            res = tokio::time::timeout(
                std::time::Duration::from_millis(timeout_ms),
                self.0.eval_js_with_timeout(opt_tab(args), expr, timeout_ms),
            ) => match res {
                Ok(inner) => map_res(inner),
                Err(_) => ToolResult::err(format!("browser_eval 执行超时（超过 {timeout_ms}ms）。")),
            }
        }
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
    fn effective_access(&self, args: &Map<String, Value>) -> ToolAccess {
        match args.get("action") {
            None | Some(Value::Null) => ToolAccess::Read,
            Some(Value::String(s)) => {
                let act = s.trim().to_ascii_lowercase();
                if act.is_empty() || act == "list" {
                    ToolAccess::Read
                } else {
                    ToolAccess::Write
                }
            }
            _ => ToolAccess::Write,
        }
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
        let domain = arg_str(args, "domain");
        let action = arg_str(args, "action")
            .unwrap_or("list")
            .trim()
            .to_ascii_lowercase();
        match action.as_str() {
            "list" => map_res(self.0.list_cookies(tab, domain).await),
            "clear_domain" => map_res(self.0.clear_cookies(tab, domain).await),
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
