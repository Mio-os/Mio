use crate::{call_bridge, call_bridge_sync, AndroidBridgeDispatcher};
use async_trait::async_trait;
use mio_tools::{
    DeviceAppEntry, DeviceBackend, DeviceCapabilities, DeviceElementHit, DeviceFindOutcome,
    DeviceForegroundApp, DeviceNotification, DeviceScreenshot, DeviceShellResult,
};
use serde::Deserialize;
use serde_json::json;
use std::sync::Arc;

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct FindOutcomeWire {
    #[serde(default)]
    hits: Vec<DeviceElementHit>,
    #[serde(default)]
    near: Vec<DeviceElementHit>,
}

/// Plug 3：将 Rust 公共 `DeviceBackend`（18 件设备工具）透明桥接到 Android `platform/android/mobile`
///（支持无障碍树、Shizuku/Root shell、以及后台 VirtualDisplay 虚拟副屏）。
pub struct AndroidDeviceBridge {
    dispatcher: Arc<dyn AndroidBridgeDispatcher>,
}

impl AndroidDeviceBridge {
    pub fn new(dispatcher: Arc<dyn AndroidBridgeDispatcher>) -> Self {
        Self { dispatcher }
    }
}

#[async_trait]
impl DeviceBackend for AndroidDeviceBridge {
    fn capabilities(&self) -> DeviceCapabilities {
        call_bridge_sync::<DeviceCapabilities>(self.dispatcher.as_ref(), "device", "capabilities", "{}")
            .unwrap_or_else(|_| DeviceCapabilities {
                platform_name: "Android".to_string(),
                headless: true,
                supports_ui_tree: false,
                supports_screenshot: false,
                supports_notifications: false,
                supports_adb_shell: false,
                supports_right_click: false,
                supports_hotkeys: false,
            })
    }

    async fn dump_ui(&self, full: bool) -> Result<String, String> {
        self.dump_ui_with_adb(full, false).await
    }

    async fn dump_ui_with_adb(&self, full: bool, via_adb: bool) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "device",
            "dump_ui",
            json!({ "full": full, "viaAdb": via_adb }),
        )
        .await
    }

    async fn read_notifications(
        &self,
        limit: usize,
        only_toast: bool,
    ) -> Result<Vec<DeviceNotification>, String> {
        call_bridge(
            &self.dispatcher,
            "device",
            "read_notifications",
            json!({ "limit": limit, "onlyToast": only_toast }),
        )
        .await
    }

    async fn run_adb_shell(
        &self,
        command: &str,
        timeout_ms: u64,
    ) -> Result<DeviceShellResult, String> {
        call_bridge(
            &self.dispatcher,
            "device",
            "run_adb_shell",
            json!({ "command": command, "timeoutMs": timeout_ms }),
        )
        .await
    }

    async fn find_elements(
        &self,
        text: Option<&str>,
        id: Option<&str>,
        desc: Option<&str>,
        exact: bool,
        limit: usize,
    ) -> Result<DeviceFindOutcome, String> {
        let w: FindOutcomeWire = call_bridge(
            &self.dispatcher,
            "device",
            "find_elements",
            json!({
                "text": text,
                "id": id,
                "desc": desc,
                "exact": exact,
                "limit": limit,
            }),
        )
        .await?;
        Ok(DeviceFindOutcome {
            hits: w.hits,
            near: w.near,
        })
    }

    async fn click_element(
        &self,
        text: Option<&str>,
        id: Option<&str>,
        desc: Option<&str>,
        exact: bool,
    ) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "device",
            "click_element",
            json!({ "text": text, "id": id, "desc": desc, "exact": exact }),
        )
        .await
    }

    async fn screenshot(&self) -> Result<DeviceScreenshot, String> {
        call_bridge(&self.dispatcher, "device", "screenshot", json!({})).await
    }

    async fn tap(
        &self,
        x: i32,
        y: i32,
        button: &str,
        double_click: bool,
    ) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "device",
            "tap",
            json!({ "x": x, "y": y, "button": button, "doubleClick": double_click }),
        )
        .await
    }

    async fn long_press(&self, x: i32, y: i32, duration_ms: u64) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "device",
            "long_press",
            json!({ "x": x, "y": y, "durationMs": duration_ms }),
        )
        .await
    }

    async fn swipe(&self, direction: &str, distance: f64) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "device",
            "swipe",
            json!({ "direction": direction, "distance": distance }),
        )
        .await
    }

    async fn system_action(&self, action: &str, hotkey: Option<&str>) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "device",
            "system_action",
            json!({ "action": action, "hotkey": hotkey }),
        )
        .await
    }

    async fn input_text(
        &self,
        text: &str,
        target_text: Option<&str>,
        target_id: Option<&str>,
        target_desc: Option<&str>,
    ) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "device",
            "input_text",
            json!({
                "text": text,
                "targetText": target_text,
                "targetId": target_id,
                "targetDesc": target_desc,
            }),
        )
        .await
    }

    async fn scroll_to_element(
        &self,
        text: &str,
        id: Option<&str>,
        desc: Option<&str>,
        direction: &str,
        max_swipes: usize,
    ) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "device",
            "scroll_to_element",
            json!({
                "text": text,
                "id": id,
                "desc": desc,
                "direction": direction,
                "maxSwipes": max_swipes,
            }),
        )
        .await
    }

    async fn get_current_app(&self) -> Result<DeviceForegroundApp, String> {
        call_bridge(&self.dispatcher, "device", "get_current_app", json!({})).await
    }

    async fn list_apps(
        &self,
        filter: Option<&str>,
        limit: usize,
    ) -> Result<Vec<DeviceAppEntry>, String> {
        call_bridge(
            &self.dispatcher,
            "device",
            "list_apps",
            json!({ "filter": filter, "limit": limit }),
        )
        .await
    }

    async fn get_app_info(&self, app_id: &str) -> Result<String, String> {
        call_bridge(&self.dispatcher, "device", "get_app_info", json!({ "appId": app_id })).await
    }

    async fn launch_app(&self, app_id: &str) -> Result<String, String> {
        call_bridge(&self.dispatcher, "device", "launch_app", json!({ "appId": app_id })).await
    }

    async fn open_url(&self, url: &str) -> Result<String, String> {
        let validated = mio_tools::validate_http_url(url, "url")?;
        call_bridge(
            &self.dispatcher,
            "device",
            "open_url",
            json!({ "url": validated }),
        )
        .await
    }

    async fn clipboard_get(&self) -> Result<Option<String>, String> {
        call_bridge(&self.dispatcher, "device", "clipboard_get", json!({})).await
    }

    async fn clipboard_set(&self, text: &str) -> Result<String, String> {
        call_bridge(&self.dispatcher, "device", "clipboard_set", json!({ "text": text })).await
    }

    async fn wait_for(
        &self,
        element: Option<&str>,
        app_id: Option<&str>,
        duration_ms: Option<u64>,
        timeout_ms: u64,
    ) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "device",
            "wait_for",
            json!({
                "element": element,
                "appId": app_id,
                "durationMs": duration_ms,
                "timeoutMs": timeout_ms,
            }),
        )
        .await
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Mutex;

    struct RecordingDispatcher {
        calls: Mutex<Vec<(String, String, String)>>,
    }

    impl AndroidBridgeDispatcher for RecordingDispatcher {
        fn call(&self, domain: &str, op: &str, payload_json: &str) -> Result<String, String> {
            self.calls
                .lock()
                .unwrap()
                .push((domain.to_string(), op.to_string(), payload_json.to_string()));
            Ok(json!({ "ok": true, "data": "已打开" }).to_string())
        }
    }

    #[tokio::test]
    async fn android_device_bridge_open_url_fails_closed_before_jni_and_forwards_valid_http() {
        let disp = Arc::new(RecordingDispatcher {
            calls: Mutex::new(Vec::new()),
        });
        let bridge = AndroidDeviceBridge::new(disp.clone());

        for bad in [
            "javascript:alert(1)",
            "  JAVASCRIPT:alert(1) ",
            "file:///etc/passwd",
            "data:text/html,<script>alert(1)</script>",
            "vbscript:msgbox(1)",
            "intent://scan",
            "content://com.android.contacts/data",
            "",
            "   ",
            "https://example.com/\0evil",
        ] {
            let err = bridge
                .open_url(bad)
                .await
                .expect_err(&format!("must reject {bad:?}"));
            assert!(!err.is_empty());
        }
        assert!(
            disp.calls.lock().unwrap().is_empty(),
            "rejected URLs must never cross JNI dispatcher"
        );

        let ok = bridge
            .open_url("  https://example.com/path?q=1  ")
            .await
            .expect("valid https url");
        assert_eq!(ok, "已打开");
        let calls = disp.calls.lock().unwrap();
        assert_eq!(calls.len(), 1);
        assert_eq!(calls[0].0, "device");
        assert_eq!(calls[0].1, "open_url");
        assert!(calls[0].2.contains("\"https://example.com/path?q=1\""));
    }
}
