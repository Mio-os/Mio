//! 按平台能力条件挂载的设备扩展工具：`device_read_notifications`、`device_read_toast`、`device_adb_shell`。
//! 1:1 对齐 JVM `core:device` `DeviceReadTools.kt` & `DeviceSystemTools.kt`。

use crate::device::{DeviceBackend, DeviceNotification};
use crate::registry::{arg_str, DynamicToolProvider, Tool, ToolCallContext, ToolResult};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::ToolAccess;
use serde_json::{json, Map, Value};
use std::sync::Arc;

struct DynamicAdbShellProvider(Arc<dyn DeviceBackend>);

impl DynamicToolProvider for DynamicAdbShellProvider {
    fn list_tools(&self) -> Vec<Arc<dyn Tool>> {
        if self.0.capabilities().supports_adb_shell {
            vec![Arc::new(DeviceAdbShellTool(self.0.clone()))]
        } else {
            Vec::new()
        }
    }

    fn get_tool(&self, name: &str) -> Option<Arc<dyn Tool>> {
        if name == "device_adb_shell" && self.0.capabilities().supports_adb_shell {
            Some(Arc::new(DeviceAdbShellTool(self.0.clone())))
        } else {
            None
        }
    }
}

pub(crate) fn register_extra_device_tools(
    registry: &mut crate::registry::ToolRegistry,
    backend: Arc<dyn DeviceBackend>,
) {
    let caps = backend.capabilities();
    if caps.supports_notifications {
        registry.register(Arc::new(DeviceReadNotificationsTool(backend.clone())));
        registry.register(Arc::new(DeviceReadToastTool(backend.clone())));
    }
    // `device_adb_shell` 随实时 `supports_adb_shell` 动态显隐：标准档默认不暴露，用户开启 ADB/Root 后免重启生效。
    registry.register_dynamic_provider(Arc::new(DynamicAdbShellProvider(backend)));
}

fn opt_u64(args: &Map<String, Value>, key: &str) -> Option<u64> {
    crate::registry::opt_positive_u64(args, key)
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

struct DeviceReadNotificationsTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceReadNotificationsTool {
    fn name(&self) -> &str {
        "device_read_notifications"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "读取最近收到的系统通知与 Toast 文案（进程内缓冲，最多 20 条，新在下）。"
                .into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "limit": { "type": "integer", "description": "最多返回条数，缺省 10" }
                }
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let limit = opt_u64(args, "limit").unwrap_or(10).clamp(1, 20) as usize;
        match self.0.read_notifications(limit, false).await {
            Ok(items) if items.is_empty() => ToolResult::ok("暂无通知/Toast 记录。"),
            Ok(items) => ToolResult::ok(format_notifications(&items)),
            Err(e) => ToolResult::err(format!("❌ {e}")),
        }
    }
}

struct DeviceReadToastTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceReadToastTool {
    fn name(&self) -> &str {
        "device_read_toast"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "读取最近的 Toast 提示文案（进程内缓冲，新在下）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "limit": { "type": "integer", "description": "最多返回条数，缺省 5" }
                }
            }),
        }
    }
    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let limit = opt_u64(args, "limit").unwrap_or(5).clamp(1, 20) as usize;
        match self.0.read_notifications(limit, true).await {
            Ok(items) if items.is_empty() => ToolResult::ok("暂无 Toast 记录。"),
            Ok(items) => ToolResult::ok(format_notifications(&items)),
            Err(e) => ToolResult::err(format!("❌ {e}")),
        }
    }
}

struct DeviceAdbShellTool(Arc<dyn DeviceBackend>);
#[async_trait]
impl Tool for DeviceAdbShellTool {
    fn name(&self) -> &str {
        "device_adb_shell"
    }
    fn access(&self) -> ToolAccess {
        ToolAccess::Shell
    }
    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "在 Android 设备上以 ADB（Shizuku shell）或 Root 权限执行一条系统级命令（调用审批按会话权限档位执行）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "command": { "type": "string", "description": "要执行的 shell 命令（单条，非交互）" },
                    "timeout_ms": { "type": "integer", "description": "超时毫秒，缺省 15000（1000~60000）" }
                },
                "required": ["command"]
            }),
        }
    }
    fn validate_before_approval(&self, _args: &Map<String, Value>) -> Result<(), String> {
        if !self.0.capabilities().supports_adb_shell {
            return Err("当前未开启 ADB（Shizuku）或 Root 特权，禁止调用 device_adb_shell（请先在「设置 → 权限」开启）。".into());
        }
        Ok(())
    }
    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if ctx.sandbox_mode.is_strict() {
            return ToolResult::err("❌ 严格沙箱模式下禁止执行 device_adb_shell 系统级特权命令。");
        }
        if !self.0.capabilities().supports_adb_shell {
            return ToolResult::err("❌ 当前未开启 ADB（Shizuku）或 Root 特权，请前往「设置 → 权限」开启后再试。");
        }
        let Some(cmd) = arg_str(args, "command") else {
            return ToolResult::err("❌ 缺少参数 command（要执行的命令）");
        };
        let timeout = opt_u64(args, "timeout_ms").unwrap_or(15_000).clamp(1_000, 60_000);
        match self.0.run_adb_shell(cmd, timeout).await {
            Ok(res) => {
                let body = if res.output.trim().is_empty() {
                    "（无输出）"
                } else {
                    res.output.as_str()
                };
                ToolResult::ok(format!("exit={}\n{body}", res.exit_code))
            }
            Err(e) => ToolResult::err(format!("❌ {e}")),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::device::{
        DeviceAppEntry, DeviceCapabilities, DeviceFindOutcome, DeviceForegroundApp,
        DeviceScreenshot, DeviceShellResult,
    };
    use crate::device_tools::register_device_tools;
    use crate::registry::ToolRegistry;
    use std::sync::atomic::{AtomicBool, Ordering};

    struct ToggleAdbDeviceBackend {
        adb_enabled: AtomicBool,
    }

    #[async_trait]
    impl DeviceBackend for ToggleAdbDeviceBackend {
        fn capabilities(&self) -> DeviceCapabilities {
            DeviceCapabilities {
                platform_name: "Android".to_string(),
                headless: false,
                supports_ui_tree: true,
                supports_screenshot: true,
                supports_notifications: true,
                supports_adb_shell: self.adb_enabled.load(Ordering::SeqCst),
                supports_right_click: false,
                supports_hotkeys: false,
            }
        }
        async fn dump_ui(&self, _: bool) -> Result<String, String> {
            Ok("<ui/>".into())
        }
        async fn find_elements(&self, _: Option<&str>, _: Option<&str>, _: Option<&str>, _: bool, _: usize) -> Result<DeviceFindOutcome, String> {
            Ok(DeviceFindOutcome::default())
        }
        async fn click_element(&self, _: Option<&str>, _: Option<&str>, _: Option<&str>, _: bool) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn screenshot(&self) -> Result<DeviceScreenshot, String> {
            Err("unauth".into())
        }
        async fn tap(&self, _: i32, _: i32, _: &str, _: bool) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn long_press(&self, _: i32, _: i32, _: u64) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn swipe(&self, _: &str, _: f64) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn system_action(&self, _: &str, _: Option<&str>) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn input_text(&self, _: &str, _: Option<&str>, _: Option<&str>, _: Option<&str>) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn scroll_to_element(&self, _: &str, _: Option<&str>, _: Option<&str>, _: &str, _: usize) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn get_current_app(&self) -> Result<DeviceForegroundApp, String> {
            Ok(DeviceForegroundApp {
                app_id: "com.mine.mio".into(),
                activity_or_process: "MainActivity".into(),
                window_title: String::new(),
            })
        }
        async fn list_apps(&self, _: Option<&str>, _: usize) -> Result<Vec<DeviceAppEntry>, String> {
            Ok(vec![])
        }
        async fn get_app_info(&self, _: &str) -> Result<String, String> {
            Ok("info".into())
        }
        async fn launch_app(&self, _: &str) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn open_url(&self, _: &str) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn clipboard_get(&self) -> Result<Option<String>, String> {
            Ok(None)
        }
        async fn clipboard_set(&self, _: &str) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn wait_for(&self, _: Option<&str>, _: Option<&str>, _: Option<u64>, _: u64) -> Result<String, String> {
            Ok("ok".into())
        }
        async fn run_adb_shell(&self, _: &str, _: u64) -> Result<DeviceShellResult, String> {
            Ok(DeviceShellResult { exit_code: 0, output: "uid=2000".into() })
        }
    }

    #[test]
    fn adb_shell_tool_and_via_adb_param_track_live_adb_capability() {
        let backend = Arc::new(ToggleAdbDeviceBackend {
            adb_enabled: AtomicBool::new(false),
        });
        let mut reg = ToolRegistry::new();
        register_device_tools(&mut reg, backend.clone());

        // 标准档（ADB 关闭）：既不暴露 device_adb_shell，也不在 device_dump_ui 暴露 via_adb
        assert!(reg.get("device_adb_shell").is_none());
        let dump_def = reg.get("device_dump_ui").unwrap().definition();
        assert!(dump_def.input_schema["properties"].get("via_adb").is_none());

        // 用户在设置中开启 ADB 后无需重启即可动态暴露
        backend.adb_enabled.store(true, Ordering::SeqCst);
        assert!(reg.get("device_adb_shell").is_some());
        let dump_def_adb = reg.get("device_dump_ui").unwrap().definition();
        assert!(dump_def_adb.input_schema["properties"].get("via_adb").is_some());

        // 关闭后立刻隐藏
        backend.adb_enabled.store(false, Ordering::SeqCst);
        assert!(reg.get("device_adb_shell").is_none());
    }
}
