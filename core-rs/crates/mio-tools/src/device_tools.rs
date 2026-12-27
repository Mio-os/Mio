//! 全平台共享的 18 件 `device_*` 公共工具壳（零平台分支，与 JVM `core:device` 工具名与 Schema 100% 对齐）。

use crate::device::{format_device_hits, DeviceBackend};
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
    if caps.supports_ui_tree {
        registry.register(Arc::new(DeviceDumpUiTool(backend.clone())));
        registry.register(Arc::new(DeviceFindElementTool(backend.clone())));
        registry.register(Arc::new(DeviceClickElementTool(backend.clone())));
        registry.register(Arc::new(DeviceScrollToElementTool(backend.clone())));
    }
    if caps.supports_screenshot {
        registry.register(Arc::new(DeviceScreenshotTool(backend.clone())));
    }
    registry.register(Arc::new(DeviceGetCurrentAppTool(backend.clone())));
    registry.register(Arc::new(DeviceTapTool(backend.clone())));
    registry.register(Arc::new(DeviceLongPressTool(backend.clone())));
    registry.register(Arc::new(DeviceSwipeTool(backend.clone())));
    registry.register(Arc::new(DeviceSystemActionTool(backend.clone())));
    registry.register(Arc::new(DeviceInputTextTool(backend.clone())));
    registry.register(Arc::new(DeviceLaunchAppTool(backend.clone())));
    registry.register(Arc::new(DeviceWaitForTool(backend.clone())));
    registry.register(Arc::new(DeviceListAppsTool(backend.clone())));
    registry.register(Arc::new(DeviceGetAppInfoTool(backend.clone())));
    registry.register(Arc::new(DeviceOpenUrlTool(backend.clone())));
    registry.register(Arc::new(DeviceClipboardGetTool(backend.clone())));
    registry.register(Arc::new(DeviceClipboardSetTool(backend.clone())));
    crate::device_extra_tools::register_extra_device_tools(registry, backend);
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

// 1. device_screenshot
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

// 2. device_dump_ui
struct DeviceDumpUiTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceDumpUiTool {
    fn name(&self) -> &str {
        "device_dump_ui"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }
    fn definition(&self) -> ToolDefinition {
        let caps = self.0.capabilities();
        let os = caps.platform_name;
        let mut props = Map::new();
        props.insert(
            "full".into(),
            json!({ "type": "boolean", "description": "true = 不过滤全部节点；缺省 false" }),
        );
        if caps.supports_adb_shell {
            props.insert(
                "via_adb".into(),
                json!({ "type": "boolean", "description": "true = Android 经 uiautomator dump 采集（需 ADB 已授权）；缺省 false" }),
            );
        }
        ToolDefinition {
            name: self.name().into(),
            description: format!(
                "读取当前{os}屏幕或前台窗口的界面控件树，返回精简 XML（文本/控件 id/类型/物理像素坐标/交互标志）。"
            ),
            input_schema: json!({
                "type": "object",
                "properties": Value::Object(props)
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let via_adb = arg_bool(args, "via_adb");
        if via_adb && !self.0.capabilities().supports_adb_shell {
            return ToolResult::err("❌ 当前未开启 ADB（Shizuku）或 Root 特权，请省略 via_adb 直接使用无障碍读取界面。");
        }
        to_res(self.0.dump_ui_with_adb(arg_bool(args, "full"), via_adb).await)
    }
}

// 3. device_find_element
struct DeviceFindElementTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceFindElementTool {
    fn name(&self) -> &str {
        "device_find_element"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }
    fn definition(&self) -> ToolDefinition {
        let id_desc = if self.0.capabilities().supports_right_click { "按控件 AutomationId / 资源 id 查找" } else { "按控件资源 id（viewIdResourceName）查找" };
        ToolDefinition {
            name: self.name().into(),
            description: "按文本/控件 id/描述查找当前界面控件，返回命中清单（坐标与交互标志）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "text": { "type": "string", "description": "按显示文本查找" },
                    "id": { "type": "string", "description": id_desc },
                    "desc": { "type": "string", "description": "按控件类型或描述查找" },
                    "exact": { "type": "boolean", "description": "true = 精确全等；缺省 false" },
                    "limit": { "type": "integer", "description": "最多返回条数，缺省 5" }
                }
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let text = arg_str(args, "text");
        let id = arg_str(args, "id");
        let desc = arg_str(args, "desc");
        if text.is_none() && id.is_none() && desc.is_none() {
            return ToolResult::err("❌ 至少提供 text / id / desc 之一作为查找条件");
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
                        "未找到匹配控件。{near}\n可先用 device_dump_ui 查看当前界面结构。"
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
}

// 4. device_get_current_app
struct DeviceGetCurrentAppTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceGetCurrentAppTool {
    fn name(&self) -> &str {
        "device_get_current_app"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "获取当前前台应用/进程标识、路径与窗口标题。".into(),
            input_schema: json!({ "type": "object", "properties": {} }),
        }
    }
    async fn invoke(&self, _args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        match self.0.get_current_app().await {
            Ok(fg) => {
                let mut out = format!("app={}\nactivity={}", fg.app_id, fg.activity_or_process);
                if !fg.window_title.trim().is_empty() {
                    out.push_str(&format!("\ntitle={}", fg.window_title));
                }
                ToolResult::ok(out)
            }
            Err(e) => ToolResult::err(format!("❌ {e}")),
        }
    }
}

// 5. device_tap
struct DeviceTapTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceTapTool {
    fn name(&self) -> &str {
        "device_tap"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        let caps = self.0.capabilities();
        let mut props = json!({
            "x": { "type": "integer", "description": "横坐标（物理像素）" },
            "y": { "type": "integer", "description": "纵坐标（物理像素）" }
        });
        if caps.supports_right_click {
            if let Some(map) = props.as_object_mut() {
                map.insert(
                    "button".into(),
                    json!({ "type": "string", "description": "鼠标按键：left（默认）/ right / middle" }),
                );
                map.insert(
                    "double_click".into(),
                    json!({ "type": "boolean", "description": "true = 双击；缺省 false" }),
                );
            }
        }
        let desc = if caps.supports_right_click { "点击屏幕上指定物理像素坐标（支持 button=left/right/middle 与 double_click=true）。" } else { "点击屏幕上指定物理像素坐标。" };
        ToolDefinition {
            name: self.name().into(),
            description: desc.into(),
            input_schema: json!({
                "type": "object",
                "properties": props,
                "required": ["x", "y"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(x) = opt_i32(args, "x") else {
            return ToolResult::err("❌ 缺少参数 x（横坐标像素）");
        };
        let Some(y) = opt_i32(args, "y") else {
            return ToolResult::err("❌ 缺少参数 y（纵坐标像素）");
        };
        let button = arg_str(args, "button").unwrap_or("left").to_lowercase();
        let double_click = arg_bool(args, "double_click");
        to_res(self.0.tap(x, y, &button, double_click).await)
    }
}

// 6. device_long_press
struct DeviceLongPressTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceLongPressTool {
    fn name(&self) -> &str {
        "device_long_press"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "长按屏幕指定坐标（duration_ms 缺省 800，范围 200~3000）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "x": { "type": "integer" },
                    "y": { "type": "integer" },
                    "duration_ms": { "type": "integer" }
                },
                "required": ["x", "y"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(x) = opt_i32(args, "x") else {
            return ToolResult::err("❌ 缺少参数 x");
        };
        let Some(y) = opt_i32(args, "y") else {
            return ToolResult::err("❌ 缺少参数 y");
        };
        let dur = opt_u64(args, "duration_ms").unwrap_or(800).clamp(200, 3_000);
        to_res(self.0.long_press(x, y, dur).await)
    }
}

// 7. device_swipe
struct DeviceSwipeTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceSwipeTool {
    fn name(&self) -> &str {
        "device_swipe"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "滚动或滑动屏幕（direction: up/down/left/right，distance: 0.1~1.0，缺省 0.5）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "direction": { "type": "string", "description": "up / down / left / right" },
                    "distance": { "type": "number", "description": "幅度 0.1~1.0，缺省 0.5" }
                },
                "required": ["direction"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(dir) = arg_str(args, "direction") else {
            return ToolResult::err("❌ 缺少参数 direction（up/down/left/right）");
        };
        let dist = opt_f64(args, "distance").unwrap_or(0.5).clamp(0.1, 1.0);
        to_res(self.0.swipe(&dir.to_lowercase(), dist).await)
    }
}

// 8. device_system_action
struct DeviceSystemActionTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceSystemActionTool {
    fn name(&self) -> &str {
        "device_system_action"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        let caps = self.0.capabilities();
        let mut props = json!({
            "action": { "type": "string", "description": "back / home / recents / notifications" }
        });
        let desc = if caps.supports_hotkeys {
            if let Some(map) = props.as_object_mut() {
                map.insert(
                    "hotkey".into(),
                    json!({ "type": "string", "description": "可选组合键（如 ctrl+c、alt+f4、win+d），传此项优先执行" }),
                );
            }
            "系统导航与快捷键：action 支持 back/home/recents/notifications；支持 hotkey（如 ctrl+c、alt+f4、win+d、enter）。"
        } else {
            "系统导航操作：action 支持 back / home / recents / notifications。"
        };
        ToolDefinition {
            name: self.name().into(),
            description: desc.into(),
            input_schema: json!({
                "type": "object",
                "properties": props
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let action = arg_str(args, "action").unwrap_or("").to_lowercase();
        let hotkey = arg_str(args, "hotkey");
        if action.is_empty() && hotkey.is_none() {
            let msg = if self.0.capabilities().supports_hotkeys { "❌ 请提供 action（back/home/recents/notifications）或 hotkey" } else { "❌ 请提供 action（back/home/recents/notifications）" };
            return ToolResult::err(msg);
        }
        to_res(self.0.system_action(&action, hotkey).await)
    }
}

// 9. device_click_element
struct DeviceClickElementTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceClickElementTool {
    fn name(&self) -> &str {
        "device_click_element"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "按文本/控件 id/描述点击首个匹配控件（优先于坐标点击）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "text": { "type": "string" },
                    "id": { "type": "string" },
                    "desc": { "type": "string" },
                    "exact": { "type": "boolean" }
                }
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let text = arg_str(args, "text");
        let id = arg_str(args, "id");
        let desc = arg_str(args, "desc");
        if text.is_none() && id.is_none() && desc.is_none() {
            return ToolResult::err("❌ 至少提供 text / id / desc 之一作为查找条件");
        }
        to_res(
            self.0
                .click_element(text, id, desc, arg_bool(args, "exact"))
                .await,
        )
    }
}

// 10. device_input_text
struct DeviceInputTextTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceInputTextTool {
    fn name(&self) -> &str {
        "device_input_text"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        let desc = if self.0.capabilities().supports_hotkeys { "向当前聚焦输入框或指定目标控件输入文本（优先 UIA ValuePattern，兜底采用无损剪贴板粘贴并恢复原剪贴板）。" } else { "向当前聚焦输入框或指定目标控件输入文本。" };
        ToolDefinition {
            name: self.name().into(),
            description: desc.into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "text": { "type": "string", "description": "要输入的文本" },
                    "target_text": { "type": "string", "description": "可选：先点击匹配该文本的输入框" },
                    "target_id": { "type": "string", "description": "可选：先点击匹配该 id 的输入框" },
                    "target_desc": { "type": "string", "description": "可选：先点击匹配该描述的输入框" }
                },
                "required": ["text"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(text) = args.get("text").and_then(Value::as_str) else {
            return ToolResult::err("❌ 缺少参数 text");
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
}

// 11. device_scroll_to_element
struct DeviceScrollToElementTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceScrollToElementTool {
    fn name(&self) -> &str {
        "device_scroll_to_element"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "循环滚动页面直到目标控件出现或达到最大滚动次数。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "text": { "type": "string", "description": "要查找的目标文本" },
                    "id": { "type": "string" },
                    "desc": { "type": "string" },
                    "direction": { "type": "string", "description": "滚动方向：up（默认）/ down / left / right" },
                    "max_swipes": { "type": "integer", "description": "最大滚动次数 1~15，缺省 6" }
                },
                "required": ["text"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(text) = arg_str(args, "text") else {
            return ToolResult::err("❌ 缺少参数 text");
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
}

// 12. device_launch_app
struct DeviceLaunchAppTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceLaunchAppTool {
    fn name(&self) -> &str {
        "device_launch_app"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "打开或激活指定应用（Android 传包名，Windows 传进程名/可执行名如 notepad 或完整路径）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "package": { "type": "string", "description": "目标应用标识（包名/进程名/路径）" }
                },
                "required": ["package"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(pkg) = arg_str(args, "package") else {
            return ToolResult::err("❌ 缺少参数 package（应用标识）");
        };
        to_res(self.0.launch_app(pkg).await)
    }
}

// 13. device_wait_for
struct DeviceWaitForTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceWaitForTool {
    fn name(&self) -> &str {
        "device_wait_for"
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
            description: "等待指定控件出现、指定应用切到前台，或纯延时等待。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "element": { "type": "string", "description": "等待包含该文本的控件出现" },
                    "package": { "type": "string", "description": "等待该应用成为前台窗口" },
                    "duration_ms": { "type": "integer", "description": "纯延时毫秒（100~30000）" },
                    "timeout_ms": { "type": "integer", "description": "轮询超时毫秒，缺省 10000" }
                }
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let element = arg_str(args, "element");
        let app_id = arg_str(args, "package");
        let duration = opt_u64(args, "duration_ms").map(|d| d.clamp(100, 30_000));
        if element.is_none() && app_id.is_none() && duration.is_none() {
            return ToolResult::err("❌ 请至少提供 element / package / duration_ms 之一");
        }
        let timeout = opt_u64(args, "timeout_ms")
            .unwrap_or(10_000)
            .clamp(500, 60_000);
        to_res(self.0.wait_for(element, app_id, duration, timeout).await)
    }
}

// 14. device_list_apps
struct DeviceListAppsTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceListAppsTool {
    fn name(&self) -> &str {
        "device_list_apps"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }
    fn definition(&self) -> ToolDefinition {
        let desc = if self.0.capabilities().supports_hotkeys { "列出当前设备上可见桌面窗口或可启动应用（标题 + 进程标识），支持按子串过滤。" } else { "列出当前设备上可启动的已安装应用（应用名 + 包名），支持按子串过滤。" };
        ToolDefinition {
            name: self.name().into(),
            description: desc.into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "filter": { "type": "string" },
                    "limit": { "type": "integer", "description": "最多返回条数，缺省 50" }
                }
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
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
}

// 15. device_get_app_info
struct DeviceGetAppInfoTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceGetAppInfoTool {
    fn name(&self) -> &str {
        "device_get_app_info"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "查询指定应用的详细信息（Android 传包名，Windows 传进程名或窗口标题关键词）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "package": { "type": "string", "description": "目标应用标识（包名或进程名）" }
                },
                "required": ["package"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(pkg) = arg_str(args, "package") else {
            return ToolResult::err("❌ 缺少参数 package");
        };
        to_res(self.0.get_app_info(pkg).await)
    }
}

// 16. device_open_url
struct DeviceOpenUrlTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceOpenUrlTool {
    fn name(&self) -> &str {
        "device_open_url"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "用系统默认应用打开 http:// 或 https:// 网页链接。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "url": { "type": "string", "description": "目标 http:// 或 https:// 链接" }
                },
                "required": ["url"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        match crate::device::parse_device_open_url_args(args) {
            Ok(url) => to_res(self.0.open_url(&url).await),
            Err(e) => ToolResult::err(format!("❌ {e}")),
        }
    }
}

// 17. device_clipboard_get
struct DeviceClipboardGetTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceClipboardGetTool {
    fn name(&self) -> &str {
        "device_clipboard_get"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "读取系统剪贴板文本。".into(),
            input_schema: json!({ "type": "object", "properties": {} }),
        }
    }
    async fn invoke(&self, _args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        match self.0.clipboard_get().await {
            Ok(Some(text)) if !text.is_empty() => ToolResult::ok(format!(
                "剪贴板内容（{} 字符）：\n{text}",
                text.chars().count()
            )),
            Ok(_) => ToolResult::ok("剪贴板为空，或当前不可读。"),
            Err(e) => ToolResult::err(format!("❌ {e}")),
        }
    }
}

// 18. device_clipboard_set
struct DeviceClipboardSetTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceClipboardSetTool {
    fn name(&self) -> &str {
        "device_clipboard_set"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "把文本写入系统剪贴板。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "text": { "type": "string", "description": "要写入剪贴板的文本" }
                },
                "required": ["text"]
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(text) = args.get("text").and_then(Value::as_str) else {
            return ToolResult::err("❌ 缺少参数 text");
        };
        to_res(self.0.clipboard_set(text).await)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::device::{
        DeviceAppEntry, DeviceCapabilities, DeviceElementHit, DeviceFindOutcome,
        DeviceForegroundApp, DeviceScreenshot,
    };
    use crate::registry::ToolRegistry;
    use std::sync::Mutex;
    use tokio_util::sync::CancellationToken;

    struct MockDeviceBackend {
        caps: DeviceCapabilities,
        clipboard: Mutex<Option<String>>,
        last_action: Mutex<String>,
    }

    impl MockDeviceBackend {
        fn windows() -> Self {
            Self {
                caps: DeviceCapabilities::windows(),
                clipboard: Mutex::new(Some("hello".into())),
                last_action: Mutex::new(String::new()),
            }
        }
    }

    #[async_trait]
    impl DeviceBackend for MockDeviceBackend {
        fn capabilities(&self) -> DeviceCapabilities {
            self.caps.clone()
        }
        async fn dump_ui(&self, _full: bool) -> Result<String, String> {
            Ok("<window><node type=\"Button\" text=\"OK\" bounds=\"[0,0][100,40]\" click=\"1\" /></window>".into())
        }
        async fn find_elements(
            &self,
            text: Option<&str>,
            _id: Option<&str>,
            _desc: Option<&str>,
            _exact: bool,
            _limit: usize,
        ) -> Result<DeviceFindOutcome, String> {
            let hits = if text == Some("OK") {
                vec![DeviceElementHit {
                    index: 0,
                    text: "OK".into(),
                    desc: "Button".into(),
                    id: "btn_ok".into(),
                    bounds: [0, 0, 100, 40],
                    clickable: true,
                    editable: false,
                    scrollable: false,
                }]
            } else {
                vec![]
            };
            Ok(DeviceFindOutcome { hits, near: vec![] })
        }
        async fn click_element(
            &self,
            text: Option<&str>,
            _id: Option<&str>,
            _desc: Option<&str>,
            _exact: bool,
        ) -> Result<String, String> {
            Ok(format!("已点击「{}」", text.unwrap_or("")))
        }
        async fn screenshot(&self) -> Result<DeviceScreenshot, String> {
            Ok(DeviceScreenshot {
                file_uri: "file:///tmp/shot.jpg".into(),
                screen_width: 2560,
                screen_height: 1440,
                image_width: 1280,
                image_height: 720,
            })
        }
        async fn tap(&self, x: i32, y: i32, btn: &str, dbl: bool) -> Result<String, String> {
            *self.last_action.lock().unwrap() = format!("tap:{x},{y},{btn},{dbl}");
            Ok(format!("已点击 ({x}, {y})"))
        }
        async fn long_press(&self, x: i32, y: i32, dur: u64) -> Result<String, String> {
            Ok(format!("已长按 ({x}, {y}) {dur}ms"))
        }
        async fn swipe(&self, dir: &str, dist: f64) -> Result<String, String> {
            Ok(format!("已滚动 {dir} {dist}"))
        }
        async fn system_action(&self, action: &str, hotkey: Option<&str>) -> Result<String, String> {
            Ok(format!("已执行 {} {:?}", action, hotkey))
        }
        async fn input_text(
            &self,
            text: &str,
            _tt: Option<&str>,
            _ti: Option<&str>,
            _td: Option<&str>,
        ) -> Result<String, String> {
            Ok(format!("已输入 {text}"))
        }
        async fn scroll_to_element(
            &self,
            text: &str,
            _id: Option<&str>,
            _desc: Option<&str>,
            _dir: &str,
            _max: usize,
        ) -> Result<String, String> {
            Ok(format!("已找到 {text}"))
        }
        async fn get_current_app(&self) -> Result<DeviceForegroundApp, String> {
            Ok(DeviceForegroundApp {
                app_id: "notepad".into(),
                activity_or_process: "C:\\Windows\\notepad.exe".into(),
                window_title: "Untitled - Notepad".into(),
            })
        }
        async fn list_apps(
            &self,
            _filter: Option<&str>,
            _limit: usize,
        ) -> Result<Vec<DeviceAppEntry>, String> {
            Ok(vec![DeviceAppEntry {
                label: "Untitled - Notepad".into(),
                id: "notepad".into(),
            }])
        }
        async fn get_app_info(&self, app_id: &str) -> Result<String, String> {
            Ok(format!("name={app_id} pid=1234"))
        }
        async fn launch_app(&self, app_id: &str) -> Result<String, String> {
            Ok(format!("已启动 {app_id}"))
        }
        async fn open_url(&self, url: &str) -> Result<String, String> {
            Ok(format!("已打开 {url}"))
        }
        async fn clipboard_get(&self) -> Result<Option<String>, String> {
            Ok(self.clipboard.lock().unwrap().clone())
        }
        async fn clipboard_set(&self, text: &str) -> Result<String, String> {
            *self.clipboard.lock().unwrap() = Some(text.to_string());
            Ok("已写入剪贴板".into())
        }
        async fn wait_for(
            &self,
            _el: Option<&str>,
            _app: Option<&str>,
            _dur: Option<u64>,
            _to: u64,
        ) -> Result<String, String> {
            Ok("等待完成".into())
        }
    }

    #[tokio::test]
    async fn registers_all_18_windows_device_tools_and_skips_headless() {
        let mut headless_reg = ToolRegistry::new();
        register_device_tools(
            &mut headless_reg,
            Arc::new(MockDeviceBackend {
                caps: DeviceCapabilities::headless("Linux"),
                clipboard: Mutex::new(None),
                last_action: Mutex::new(String::new()),
            }),
        );
        assert!(headless_reg.names().is_empty());

        let mock = Arc::new(MockDeviceBackend::windows());
        let mut reg = ToolRegistry::new();
        register_device_tools(&mut reg, mock.clone());
        assert_eq!(reg.names().len(), 18);

        let ctx = ToolCallContext {
            session_id: "s1".into(),
            call_id: "c1".into(),
            workspace_root: std::env::temp_dir(),
            cancel: CancellationToken::new(),
            ..ToolCallContext::default()
        };

        let shot = reg
            .get("device_screenshot")
            .unwrap()
            .invoke(&Map::new(), &ctx)
            .await;
        assert!(!shot.is_error);
        assert_eq!(shot.model_images, vec!["file:///tmp/shot.jpg".to_string()]);
        assert!(shot.text.contains("2560×1440"));
        assert!(shot.text.contains("1280×720"));

        let mut set_args = Map::new();
        set_args.insert("text".into(), json!("mio-win-ok"));
        assert!(
            !reg.get("device_clipboard_set")
                .unwrap()
                .invoke(&set_args, &ctx)
                .await
                .is_error
        );
        let got = reg
            .get("device_clipboard_get")
            .unwrap()
            .invoke(&Map::new(), &ctx)
            .await;
        assert!(got.text.contains("mio-win-ok"));

        let mut tap_args = Map::new();
        tap_args.insert("x".into(), json!(420));
        tap_args.insert("y".into(), json!(180));
        tap_args.insert("button".into(), json!("right"));
        tap_args.insert("double_click".into(), json!(false));
        assert!(
            !reg.get("device_tap")
                .unwrap()
                .invoke(&tap_args, &ctx)
                .await
                .is_error
        );
        assert_eq!(*mock.last_action.lock().unwrap(), "tap:420,180,right,false");
    }
}
