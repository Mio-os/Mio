//! 全平台共享的 7 件整合 `device_*` 工具壳（对称 `browser_*`，底层直接复用既有 `DeviceBackend`）：
//! 1. `device_observe`（`Read`：`ui_tree | find | notifications | toast`）
//! 2. `device_screenshot`（`Read`：截屏并回灌模型视觉图）
//! 3. `device_act`（`Write`：`click | input | scroll_to | system | hotkey`）
//! 4. `device_touch`（`Write`：`tap | long_press | swipe`）
//! 5. `device_wait`（`Read`, `Exclusive`：`element | app | ms`）
//! 6. `device_apps`（`effective_access`：`current|list|info -> Read`，`launch|open_url` 及任意非法值 Fail-Closed `Write`）
//! 7. `device_clipboard`（`effective_access`：`get -> Read`，`set` 及任意非法值 Fail-Closed `Write`）

use crate::device::{format_device_hits, DeviceBackend, DeviceNotification};
use crate::registry::{arg_bool, arg_str, Tool, ToolCallContext, ToolResult};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{ToolAccess, ToolExecutionMode};
use serde_json::{json, Map, Value};
use std::sync::Arc;

/// 按平台设备能力将全部可用 `device_*` 工具注册进工具表（无头节点自动跳过）。
pub fn register_device_tools(
    registry: &mut crate::registry::ToolRegistry,
    backend: Arc<dyn DeviceBackend>,
) {
    let caps = backend.capabilities();
    if caps.headless {
        return;
    }
    if caps.supports_ui_tree || caps.supports_notifications {
        registry.register(Arc::new(DeviceObserveTool(backend.clone())));
    }
    if caps.supports_screenshot {
        registry.register(Arc::new(DeviceScreenshotTool(backend.clone())));
    }
    registry.register(Arc::new(DeviceActTool(backend.clone())));
    registry.register(Arc::new(DeviceTouchTool(backend.clone())));
    registry.register(Arc::new(DeviceWaitTool(backend.clone())));
    registry.register(Arc::new(DeviceAppsTool(backend.clone())));
    registry.register(Arc::new(DeviceClipboardTool(backend)));
}

fn opt_i32(args: &Map<String, Value>, key: &str) -> Option<i32> {
    args.get(key)
        .and_then(Value::as_i64)
        .and_then(|v| i32::try_from(v).ok())
}

fn opt_u64(args: &Map<String, Value>, key: &str) -> Option<u64> {
    crate::registry::opt_positive_u64(args, key)
}

fn opt_f64(args: &Map<String, Value>, key: &str) -> Option<f64> {
    crate::registry::opt_positive_f64(args, key)
}

fn to_res(r: Result<String, String>) -> ToolResult {
    match r {
        Ok(text) => ToolResult::ok(text),
        Err(e) => ToolResult::err(format!("❌ {e}")),
    }
}

fn format_notifications(items: &[DeviceNotification]) -> String {
    items
        .iter()
        .map(|n| {
            let secs = (n.timestamp / 1000).rem_euclid(86_400);
            let h = secs / 3600;
            let m = (secs % 3600) / 60;
            let s = secs % 60;
            format!("· [{h:02}:{m:02}:{s:02}] {}: {}", n.source, n.text)
        })
        .collect::<Vec<_>>()
        .join("\n")
}

// 1. device_observe
struct DeviceObserveTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceObserveTool {
    fn name(&self) -> &str {
        "device_observe"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }
    fn definition(&self) -> ToolDefinition {
        let caps = self.0.capabilities();
        let os = caps.platform_name;
        let mut modes: Vec<&str> = Vec::new();
        if caps.supports_ui_tree {
            modes.push("ui_tree");
            modes.push("find");
        }
        if caps.supports_notifications {
            modes.push("notifications");
            modes.push("toast");
        }
        let id_desc = if caps.supports_right_click {
            "find：按控件 AutomationId / 资源 id 查找"
        } else {
            "find：按控件资源 id（viewIdResourceName）查找"
        };
        let mut props = Map::new();
        props.insert(
            "mode".into(),
            json!({
                "type": "string",
                "enum": modes,
                "description": format!("观察模式：{}", modes.join(" / "))
            }),
        );
        props.insert(
            "full".into(),
            json!({ "type": "boolean", "description": "ui_tree：true = 不过滤全部节点；缺省 false" }),
        );
        if caps.supports_adb_shell {
            props.insert(
                "via_adb".into(),
                json!({ "type": "boolean", "description": "ui_tree：true = Android 经 uiautomator dump 采集（需 ADB 已授权）；缺省 false" }),
            );
        }
        props.insert(
            "text".into(),
            json!({ "type": "string", "description": "find：按显示文本查找" }),
        );
        props.insert("id".into(), json!({ "type": "string", "description": id_desc }));
        props.insert(
            "desc".into(),
            json!({ "type": "string", "description": "find：按控件类型或描述查找" }),
        );
        props.insert(
            "exact".into(),
            json!({ "type": "boolean", "description": "find：true = 精确全等；缺省 false" }),
        );
        props.insert(
            "limit".into(),
            json!({ "type": "integer", "description": "find/notifications/toast：最多返回条数（1..20）" }),
        );
        ToolDefinition {
            name: self.name().into(),
            description: format!(
                "观察当前{os}界面或系统提示：mode=ui_tree 读取精简控件树 XML；mode=find 按文本/id/描述查控件；mode=notifications/toast 读取系统通知与 Toast（仅支持通知的平台可用）。"
            ),
            input_schema: json!({
                "type": "object",
                "properties": Value::Object(props),
                "required": ["mode"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let caps = self.0.capabilities();
        let Some(mode) = arg_str(args, "mode").map(|s| s.to_ascii_lowercase()) else {
            return ToolResult::err("❌ 缺少参数 mode（可选：ui_tree / find / notifications / toast）");
        };
        match mode.as_str() {
            "ui_tree" => {
                if !caps.supports_ui_tree {
                    return ToolResult::err("❌ 当前平台不支持读取界面控件树。");
                }
                let via_adb = arg_bool(args, "via_adb");
                if via_adb && !caps.supports_adb_shell {
                    return ToolResult::err("❌ 当前未开启 ADB（Shizuku）或 Root 特权，请省略 via_adb 直接使用无障碍读取界面。");
                }
                to_res(self.0.dump_ui_with_adb(arg_bool(args, "full"), via_adb).await)
            }
            "find" => {
                if !caps.supports_ui_tree {
                    return ToolResult::err("❌ 当前平台不支持查找界面控件。");
                }
                let text = arg_str(args, "text");
                let id = arg_str(args, "id");
                let desc = arg_str(args, "desc");
                if text.is_none() && id.is_none() && desc.is_none() {
                    return ToolResult::err("❌ mode=find 至少提供 text / id / desc 之一作为查找条件");
                }
                let exact = arg_bool(args, "exact");
                let limit = opt_u64(args, "limit").unwrap_or(5).clamp(1, 20) as usize;
                match self.0.find_elements(text, id, desc, exact, limit).await {
                    Ok(out) => {
                        if out.hits.is_empty() {
                            let near = if out.near.is_empty() {
                                "没有可用的相近文本候选".to_string()
                            } else {
                                format!("相近候选：\n{}", format_device_hits(&out.near))
                            };
                            ToolResult::ok(format!(
                                "未找到匹配控件。{near}\n可先用 device_observe(mode=\"ui_tree\") 查看当前界面结构。"
                            ))
                        } else {
                            ToolResult::ok(format!(
                                "命中 {} 个：\n{}",
                                out.hits.len(),
                                format_device_hits(&out.hits)
                            ))
                        }
                    }
                    Err(e) => ToolResult::err(format!("❌ {e}")),
                }
            }
            "notifications" => {
                if !caps.supports_notifications {
                    return ToolResult::err("❌ 当前平台不支持读取系统通知。");
                }
                let limit = opt_u64(args, "limit").unwrap_or(10).clamp(1, 20) as usize;
                match self.0.read_notifications(limit, false).await {
                    Ok(items) if items.is_empty() => ToolResult::ok("暂无通知/Toast 记录。"),
                    Ok(items) => ToolResult::ok(format_notifications(&items)),
                    Err(e) => ToolResult::err(format!("❌ {e}")),
                }
            }
            "toast" => {
                if !caps.supports_notifications {
                    return ToolResult::err("❌ 当前平台不支持读取 Toast 提示。");
                }
                let limit = opt_u64(args, "limit").unwrap_or(5).clamp(1, 20) as usize;
                match self.0.read_notifications(limit, true).await {
                    Ok(items) if items.is_empty() => ToolResult::ok("暂无 Toast 记录。"),
                    Ok(items) => ToolResult::ok(format_notifications(&items)),
                    Err(e) => ToolResult::err(format!("❌ {e}")),
                }
            }
            other => ToolResult::err(format!(
                "❌ 不支持的 mode：{other}（可选：ui_tree / find / notifications / toast）"
            )),
        }
    }
}

// 2. device_screenshot
struct DeviceScreenshotTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceScreenshotTool {
    fn name(&self) -> &str {
        "device_screenshot"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }
    fn definition(&self) -> ToolDefinition {
        let os = self.0.capabilities().platform_name;
        ToolDefinition {
            name: self.name().into(),
            description: format!(
                "截取当前{os}屏幕并输出图片路径与坐标换算式（适用于控件树看不到的 Canvas/图片/游戏画面）。"
            ),
            input_schema: json!({ "type": "object", "properties": {} }),
        }
    }
    async fn invoke(&self, _args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        match self.0.screenshot().await {
            Ok(shot) => {
                let uri = shot.file_uri.clone();
                ToolResult::ok(format!(
                    "✅ 已截图（屏幕 {}×{}，图片 {}×{}）：{}\n坐标换算：x_tap = x_img × {} ÷ {}，y_tap = y_img × {} ÷ {}",
                    shot.screen_width,
                    shot.screen_height,
                    shot.image_width,
                    shot.image_height,
                    shot.file_uri,
                    shot.screen_width,
                    shot.image_width,
                    shot.screen_height,
                    shot.image_height
                ))
                .with_model_images(if uri.is_empty() { Vec::new() } else { vec![uri] })
            }
            Err(e) => ToolResult::err(format!("❌ {e}")),
        }
    }
}

// 3. device_act
struct DeviceActTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceActTool {
    fn name(&self) -> &str {
        "device_act"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        let caps = self.0.capabilities();
        let mut actions: Vec<&str> = Vec::new();
        if caps.supports_ui_tree {
            actions.push("click");
        }
        actions.push("input");
        if caps.supports_ui_tree {
            actions.push("scroll_to");
        }
        actions.push("system");
        if caps.supports_hotkeys {
            actions.push("hotkey");
        }
        let mut props = Map::new();
        props.insert(
            "action".into(),
            json!({
                "type": "string",
                "enum": actions,
                "description": format!("操控类型：{}", actions.join(" / "))
            }),
        );
        props.insert(
            "text".into(),
            json!({
                "type": "string",
                "description": if caps.supports_ui_tree {
                    "click/scroll_to：目标文本；input：要输入的文本"
                } else {
                    "input：要输入的文本"
                }
            }),
        );
        if caps.supports_ui_tree {
            props.insert("id".into(), json!({ "type": "string", "description": "click/scroll_to：控件 id" }));
            props.insert("desc".into(), json!({ "type": "string", "description": "click/scroll_to：控件描述" }));
            props.insert("exact".into(), json!({ "type": "boolean", "description": "click：是否精确全等匹配" }));
            props.insert("direction".into(), json!({ "type": "string", "description": "scroll_to：滚动方向 up（默认）/ down / left / right" }));
            props.insert("max_swipes".into(), json!({ "type": "integer", "description": "scroll_to：最大滚动次数 1..15，缺省 6" }));
        }
        props.insert("target_text".into(), json!({ "type": "string", "description": "input：可选，先点击匹配该文本的输入框" }));
        props.insert("target_id".into(), json!({ "type": "string", "description": "input：可选，先点击匹配该 id 的输入框" }));
        props.insert("target_desc".into(), json!({ "type": "string", "description": "input：可选，先点击匹配该描述的输入框" }));
        props.insert("system_action".into(), json!({ "type": "string", "description": "system：系统导航动作 back / home / recents / notifications" }));
        if caps.supports_hotkeys {
            props.insert("hotkey".into(), json!({ "type": "string", "description": "hotkey：组合键（如 ctrl+c、alt+f4、win+d、enter）" }));
        }
        let desc = match (caps.supports_ui_tree, caps.supports_hotkeys) {
            (true, true) => "语义操控界面控件、输入文本、滚动查找控件、执行系统导航（back/home/recents/notifications）或快捷键（hotkey）。",
            (true, false) => "语义操控界面控件、输入文本、滚动查找控件或执行系统导航（back/home/recents/notifications）。",
            (false, true) => "输入文本、执行系统导航（back/home/recents/notifications）或快捷键（hotkey）。",
            (false, false) => "输入文本或执行系统导航（back/home/recents/notifications）。",
        };
        ToolDefinition {
            name: self.name().into(),
            description: desc.into(),
            input_schema: json!({
                "type": "object",
                "properties": props,
                "required": ["action"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let caps = self.0.capabilities();
        let Some(action) = arg_str(args, "action").map(|s| s.to_ascii_lowercase()) else {
            return ToolResult::err("❌ 缺少参数 action（click / input / scroll_to / system / hotkey）");
        };
        match action.as_str() {
            "click" => {
                if !caps.supports_ui_tree {
                    return ToolResult::err("❌ 当前平台不支持按控件树点击元素。");
                }
                let text = arg_str(args, "text");
                let id = arg_str(args, "id");
                let desc = arg_str(args, "desc");
                if text.is_none() && id.is_none() && desc.is_none() {
                    return ToolResult::err("❌ action=click 至少提供 text / id / desc 之一");
                }
                to_res(self.0.click_element(text, id, desc, arg_bool(args, "exact")).await)
            }
            "input" => {
                let Some(text) = args.get("text").and_then(Value::as_str) else {
                    return ToolResult::err("❌ action=input 缺少参数 text");
                };
                to_res(
                    self.0
                        .input_text(
                            text,
                            arg_str(args, "target_text"),
                            arg_str(args, "target_id"),
                            arg_str(args, "target_desc"),
                        )
                        .await,
                )
            }
            "scroll_to" => {
                if !caps.supports_ui_tree {
                    return ToolResult::err("❌ 当前平台不支持按控件树滚动查找元素。");
                }
                let Some(text) = arg_str(args, "text") else {
                    return ToolResult::err("❌ action=scroll_to 缺少参数 text");
                };
                let direction = arg_str(args, "direction").unwrap_or("up").to_lowercase();
                let max_swipes = opt_u64(args, "max_swipes").unwrap_or(6).clamp(1, 15) as usize;
                to_res(
                    self.0
                        .scroll_to_element(
                            text,
                            arg_str(args, "id"),
                            arg_str(args, "desc"),
                            &direction,
                            max_swipes,
                        )
                        .await,
                )
            }
            "system" => {
                let sys_act = arg_str(args, "system_action").unwrap_or("").to_lowercase();
                if sys_act.is_empty() {
                    return ToolResult::err("❌ action=system 缺少参数 system_action（back/home/recents/notifications）");
                }
                to_res(self.0.system_action(&sys_act, None).await)
            }
            "hotkey" => {
                if !caps.supports_hotkeys {
                    return ToolResult::err("❌ 当前平台不支持 hotkey 组合键。");
                }
                let Some(hotkey) = arg_str(args, "hotkey") else {
                    return ToolResult::err("❌ action=hotkey 缺少参数 hotkey（如 ctrl+c）");
                };
                to_res(self.0.system_action("", Some(hotkey)).await)
            }
            other => ToolResult::err(format!(
                "❌ 不支持的 action：{other}（可选：click / input / scroll_to / system / hotkey）"
            )),
        }
    }
}

// 4. device_touch
struct DeviceTouchTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceTouchTool {
    fn name(&self) -> &str {
        "device_touch"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        let caps = self.0.capabilities();
        let mut props = json!({
            "action": {
                "type": "string",
                "enum": ["tap", "long_press", "swipe"],
                "description": "触控/鼠标动作：tap（点击）/ long_press（长按）/ swipe（滑动或滚轮）"
            },
            "x": { "type": "integer", "description": "tap/long_press：横坐标（物理像素）" },
            "y": { "type": "integer", "description": "tap/long_press：纵坐标（物理像素）" },
            "duration_ms": { "type": "integer", "description": "long_press：长按毫秒（200~3000，缺省 800）" },
            "direction": { "type": "string", "description": "swipe：滑动方向 up / down / left / right" },
            "distance": { "type": "number", "description": "swipe：滑动幅度 0.1~1.0，缺省 0.5" }
        });
        if caps.supports_right_click {
            if let Some(map) = props.as_object_mut() {
                map.insert(
                    "button".into(),
                    json!({ "type": "string", "description": "tap：鼠标按键 left（默认）/ right / middle" }),
                );
                map.insert(
                    "double_click".into(),
                    json!({ "type": "boolean", "description": "tap：true = 双击；缺省 false" }),
                );
            }
        }
        ToolDefinition {
            name: self.name().into(),
            description: "基于物理像素坐标执行点击（tap）、长按（long_press）或滑动/滚轮（swipe）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": props,
                "required": ["action"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(action) = arg_str(args, "action").map(|s| s.to_ascii_lowercase()) else {
            return ToolResult::err("❌ 缺少参数 action（tap / long_press / swipe）");
        };
        match action.as_str() {
            "tap" => {
                let Some(x) = opt_i32(args, "x") else {
                    return ToolResult::err("❌ action=tap 缺少参数 x（横坐标像素）");
                };
                let Some(y) = opt_i32(args, "y") else {
                    return ToolResult::err("❌ action=tap 缺少参数 y（纵坐标像素）");
                };
                let button = arg_str(args, "button").unwrap_or("left").to_lowercase();
                let double_click = arg_bool(args, "double_click");
                to_res(self.0.tap(x, y, &button, double_click).await)
            }
            "long_press" => {
                let Some(x) = opt_i32(args, "x") else {
                    return ToolResult::err("❌ action=long_press 缺少参数 x");
                };
                let Some(y) = opt_i32(args, "y") else {
                    return ToolResult::err("❌ action=long_press 缺少参数 y");
                };
                let dur = opt_u64(args, "duration_ms").unwrap_or(800).clamp(200, 3_000);
                to_res(self.0.long_press(x, y, dur).await)
            }
            "swipe" => {
                let Some(dir) = arg_str(args, "direction") else {
                    return ToolResult::err("❌ action=swipe 缺少参数 direction（up/down/left/right）");
                };
                let dist = opt_f64(args, "distance").unwrap_or(0.5).clamp(0.1, 1.0);
                to_res(self.0.swipe(&dir.to_lowercase(), dist).await)
            }
            other => ToolResult::err(format!(
                "❌ 不支持的 action：{other}（可选：tap / long_press / swipe）"
            )),
        }
    }
}

// 5. device_wait
struct DeviceWaitTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceWaitTool {
    fn name(&self) -> &str {
        "device_wait"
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
            description: "等待指定控件出现（condition=element）、指定应用切到前台（condition=app）或纯延时等待（condition=ms）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "condition": {
                        "type": "string",
                        "enum": ["element", "app", "ms"],
                        "description": "等待条件：element / app / ms"
                    },
                    "element": { "type": "string", "description": "condition=element：等待包含该文本的控件出现" },
                    "package": { "type": "string", "description": "condition=app：等待该应用成为前台窗口" },
                    "duration_ms": { "type": "integer", "description": "condition=ms：纯延时毫秒（100~30000）" },
                    "timeout_ms": { "type": "integer", "description": "轮询超时毫秒，缺省 10000（500~60000）" }
                },
                "required": ["condition"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(cond) = arg_str(args, "condition").map(|s| s.to_ascii_lowercase()) else {
            return ToolResult::err("❌ 缺少参数 condition（element / app / ms）");
        };
        let timeout = opt_u64(args, "timeout_ms")
            .unwrap_or(10_000)
            .clamp(500, 60_000);
        match cond.as_str() {
            "element" => {
                let Some(el) = arg_str(args, "element") else {
                    return ToolResult::err("❌ condition=element 缺少参数 element");
                };
                to_res(self.0.wait_for(Some(el), None, None, timeout).await)
            }
            "app" => {
                let Some(pkg) = arg_str(args, "package") else {
                    return ToolResult::err("❌ condition=app 缺少参数 package");
                };
                to_res(self.0.wait_for(None, Some(pkg), None, timeout).await)
            }
            "ms" => {
                let Some(dur) = opt_u64(args, "duration_ms").map(|d| d.clamp(100, 30_000)) else {
                    return ToolResult::err("❌ condition=ms 缺少正整数参数 duration_ms");
                };
                to_res(self.0.wait_for(None, None, Some(dur), timeout).await)
            }
            other => ToolResult::err(format!(
                "❌ 不支持的 condition：{other}（可选：element / app / ms）"
            )),
        }
    }
}

// 6. device_apps（复合权限：current/list/info -> Read；launch/open_url 及非法值一律 Fail-Closed -> Write）
struct DeviceAppsTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceAppsTool {
    fn name(&self) -> &str {
        "device_apps"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn effective_access(&self, args: &Map<String, Value>) -> ToolAccess {
        match args.get("action").and_then(Value::as_str).map(str::trim) {
            Some(a)
                if a.eq_ignore_ascii_case("current")
                    || a.eq_ignore_ascii_case("list")
                    || a.eq_ignore_ascii_case("info") =>
            {
                ToolAccess::Read
            }
            _ => ToolAccess::Write,
        }
    }
    fn definition(&self) -> ToolDefinition {
        let list_desc = if self.0.capabilities().supports_hotkeys {
            "列出可见桌面窗口/可启动应用（支持 filter/limit）"
        } else {
            "列出已安装可启动应用（支持 filter/limit）"
        };
        ToolDefinition {
            name: self.name().into(),
            description: format!(
                "查询或启动应用与网页链接：current（前台应用）、list（{list_desc}）、info（应用详情）、launch（启动/激活应用）、open_url（默认应用打开 http/https 链接）。"
            ),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "action": {
                        "type": "string",
                        "enum": ["current", "list", "info", "launch", "open_url"],
                        "description": "操作类型：current / list / info（只读）或 launch / open_url（写入）"
                    },
                    "filter": { "type": "string", "description": "list：按名称或标识子串过滤" },
                    "limit": { "type": "integer", "description": "list：最多返回条数，缺省 50（1..200）" },
                    "package": { "type": "string", "description": "info/launch：目标应用标识（Android 包名或 Windows 进程名/路径）" },
                    "url": { "type": "string", "description": "open_url：目标 http:// 或 https:// 链接" }
                },
                "required": ["action"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(action) = arg_str(args, "action").map(|s| s.to_ascii_lowercase()) else {
            return ToolResult::err("❌ 缺少参数 action（current / list / info / launch / open_url）");
        };
        match action.as_str() {
            "current" => match self.0.get_current_app().await {
                Ok(fg) => {
                    let mut out = format!("app={}\nactivity={}", fg.app_id, fg.activity_or_process);
                    if !fg.window_title.trim().is_empty() {
                        out.push_str(&format!("\ntitle={}", fg.window_title));
                    }
                    ToolResult::ok(out)
                }
                Err(e) => ToolResult::err(format!("❌ {e}")),
            },
            "list" => {
                let filter = arg_str(args, "filter");
                let limit = opt_u64(args, "limit").unwrap_or(50).clamp(1, 200) as usize;
                match self.0.list_apps(filter, limit).await {
                    Ok(entries) => {
                        if entries.is_empty() {
                            let msg = match filter {
                                Some(f) => format!("没有匹配「{f}」的应用/窗口"),
                                None => "当前没有可列出的应用/窗口".to_string(),
                            };
                            ToolResult::ok(msg)
                        } else {
                            let lines = entries
                                .iter()
                                .map(|e| format!("· {}（{}）", e.label, e.id))
                                .collect::<Vec<_>>()
                                .join("\n");
                            ToolResult::ok(format!("应用/窗口清单（最多 {limit} 条）：\n{lines}"))
                        }
                    }
                    Err(e) => ToolResult::err(format!("❌ {e}")),
                }
            }
            "info" => {
                let Some(pkg) = arg_str(args, "package") else {
                    return ToolResult::err("❌ action=info 缺少参数 package");
                };
                to_res(self.0.get_app_info(pkg).await)
            }
            "launch" => {
                let Some(pkg) = arg_str(args, "package") else {
                    return ToolResult::err("❌ action=launch 缺少参数 package（应用标识）");
                };
                to_res(self.0.launch_app(pkg).await)
            }
            "open_url" => match crate::device::parse_device_open_url_args(args) {
                Ok(url) => to_res(self.0.open_url(&url).await),
                Err(e) => ToolResult::err(format!("❌ {e}")),
            },
            other => ToolResult::err(format!(
                "❌ 不支持的 action：{other}（可选：current / list / info / launch / open_url）"
            )),
        }
    }
}

// 7. device_clipboard（复合权限：get -> Read；set 及非法值一律 Fail-Closed -> Write）
struct DeviceClipboardTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceClipboardTool {
    fn name(&self) -> &str {
        "device_clipboard"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn effective_access(&self, args: &Map<String, Value>) -> ToolAccess {
        match args.get("action").and_then(Value::as_str).map(str::trim) {
            Some(a) if a.eq_ignore_ascii_case("get") => ToolAccess::Read,
            _ => ToolAccess::Write,
        }
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "读取（action=get）或写入（action=set）系统剪贴板文本。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "action": {
                        "type": "string",
                        "enum": ["get", "set"],
                        "description": "操作类型：get（只读）或 set（写入）"
                    },
                    "text": { "type": "string", "description": "action=set：要写入剪贴板的文本" }
                },
                "required": ["action"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(action) = arg_str(args, "action").map(|s| s.to_ascii_lowercase()) else {
            return ToolResult::err("❌ 缺少参数 action（get / set）");
        };
        match action.as_str() {
            "get" => match self.0.clipboard_get().await {
                Ok(Some(text)) if !text.is_empty() => ToolResult::ok(format!(
                    "剪贴板内容（{} 字符）：\n{text}",
                    text.chars().count()
                )),
                Ok(_) => ToolResult::ok("剪贴板为空，或当前不可读。"),
                Err(e) => ToolResult::err(format!("❌ {e}")),
            },
            "set" => {
                let Some(text) = args.get("text").and_then(Value::as_str) else {
                    return ToolResult::err("❌ action=set 缺少参数 text");
                };
                to_res(self.0.clipboard_set(text).await)
            }
            other => ToolResult::err(format!("❌ 不支持的 action：{other}（可选：get / set）")),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::device::{
        DeviceAppEntry, DeviceCapabilities, DeviceFindOutcome, DeviceForegroundApp,
        DeviceScreenshot,
    };
    use crate::registry::ToolRegistry;
    use std::sync::atomic::{AtomicBool, Ordering};

    struct ToggleAdbBackend(AtomicBool);
    #[async_trait]
    impl DeviceBackend for ToggleAdbBackend {
        fn capabilities(&self) -> DeviceCapabilities {
            let mut c = DeviceCapabilities::android();
            c.supports_adb_shell = self.0.load(Ordering::SeqCst);
            c
        }
        async fn dump_ui(&self, _: bool) -> Result<String, String> { Ok("<ui/>".into()) }
        async fn find_elements(&self, _: Option<&str>, _: Option<&str>, _: Option<&str>, _: bool, _: usize) -> Result<DeviceFindOutcome, String> { Ok(DeviceFindOutcome::default()) }
        async fn click_element(&self, _: Option<&str>, _: Option<&str>, _: Option<&str>, _: bool) -> Result<String, String> { Ok("ok".into()) }
        async fn screenshot(&self) -> Result<DeviceScreenshot, String> { Err("unauth".into()) }
        async fn tap(&self, _: i32, _: i32, _: &str, _: bool) -> Result<String, String> { Ok("ok".into()) }
        async fn long_press(&self, _: i32, _: i32, _: u64) -> Result<String, String> { Ok("ok".into()) }
        async fn swipe(&self, _: &str, _: f64) -> Result<String, String> { Ok("ok".into()) }
        async fn system_action(&self, _: &str, _: Option<&str>) -> Result<String, String> { Ok("ok".into()) }
        async fn input_text(&self, _: &str, _: Option<&str>, _: Option<&str>, _: Option<&str>) -> Result<String, String> { Ok("ok".into()) }
        async fn scroll_to_element(&self, _: &str, _: Option<&str>, _: Option<&str>, _: &str, _: usize) -> Result<String, String> { Ok("ok".into()) }
        async fn get_current_app(&self) -> Result<DeviceForegroundApp, String> {
            Ok(DeviceForegroundApp { app_id: "a".into(), activity_or_process: "b".into(), window_title: String::new() })
        }
        async fn list_apps(&self, _: Option<&str>, _: usize) -> Result<Vec<DeviceAppEntry>, String> { Ok(vec![]) }
        async fn get_app_info(&self, _: &str) -> Result<String, String> { Ok("info".into()) }
        async fn launch_app(&self, _: &str) -> Result<String, String> { Ok("ok".into()) }
        async fn open_url(&self, _: &str) -> Result<String, String> { Ok("ok".into()) }
        async fn clipboard_get(&self) -> Result<Option<String>, String> { Ok(None) }
        async fn clipboard_set(&self, _: &str) -> Result<String, String> { Ok("ok".into()) }
        async fn wait_for(&self, _: Option<&str>, _: Option<&str>, _: Option<u64>, _: u64) -> Result<String, String> { Ok("ok".into()) }
    }

    #[test]
    fn observe_via_adb_tracks_live_adb_capability_and_device_adb_shell_is_removed() {
        let backend = Arc::new(ToggleAdbBackend(AtomicBool::new(false)));
        let mut reg = ToolRegistry::new();
        register_device_tools(&mut reg, backend.clone());

        assert!(reg.get("device_adb_shell").is_none());
        let def_off = reg.get("device_observe").unwrap().definition();
        assert!(def_off.input_schema["properties"].get("via_adb").is_none());

        backend.0.store(true, Ordering::SeqCst);
        assert!(reg.get("device_adb_shell").is_none());
        let def_on = reg.get("device_observe").unwrap().definition();
        assert!(def_on.input_schema["properties"].get("via_adb").is_some());
    }
}
