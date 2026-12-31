//! T2（mio-tools 侧）：device 组 21→7 整合与复合工具 effective_access Fail-Closed 契约测试。

use async_trait::async_trait;
use mio_model::{ToolAccess, ToolExecutionMode};
use mio_tools::{
    register_device_tools, DeviceAppEntry, DeviceBackend, DeviceCapabilities, DeviceElementHit,
    DeviceFindOutcome, DeviceForegroundApp, DeviceNotification, DeviceScreenshot, ToolCallContext,
    ToolRegistry,
};
use serde_json::{json, Map, Value};
use std::collections::BTreeSet;
use std::sync::{Arc, Mutex};

struct FullMockDevice {
    caps: DeviceCapabilities,
    calls: Mutex<Vec<String>>,
    clipboard: Mutex<Option<String>>,
}

impl FullMockDevice {
    fn new(caps: DeviceCapabilities) -> Self {
        Self {
            caps,
            calls: Mutex::new(Vec::new()),
            clipboard: Mutex::new(Some("hello_clip".into())),
        }
    }
    fn record(&self, tag: impl Into<String>) {
        self.calls.lock().unwrap().push(tag.into());
    }
    fn recorded(&self) -> Vec<String> {
        self.calls.lock().unwrap().clone()
    }
}

#[async_trait]
impl DeviceBackend for FullMockDevice {
    fn capabilities(&self) -> DeviceCapabilities {
        self.caps.clone()
    }
    async fn dump_ui(&self, full: bool) -> Result<String, String> {
        self.record(format!("dump_ui:{full}"));
        Ok(format!("<ui full=\"{full}\"/>"))
    }
    async fn dump_ui_with_adb(&self, full: bool, via_adb: bool) -> Result<String, String> {
        self.record(format!("dump_ui_adb:{full}:{via_adb}"));
        Ok(format!("<ui full=\"{full}\" via_adb=\"{via_adb}\"/>"))
    }
    async fn read_notifications(
        &self,
        limit: usize,
        only_toast: bool,
    ) -> Result<Vec<DeviceNotification>, String> {
        self.record(format!("notifications:{limit}:{only_toast}"));
        Ok(vec![DeviceNotification {
            timestamp: 1000,
            source: "sys".into(),
            text: if only_toast { "toast_msg" } else { "notif_msg" }.into(),
        }])
    }
    async fn find_elements(
        &self,
        text: Option<&str>,
        id: Option<&str>,
        desc: Option<&str>,
        exact: bool,
        limit: usize,
    ) -> Result<DeviceFindOutcome, String> {
        self.record(format!("find:{text:?}:{id:?}:{desc:?}:{exact}:{limit}"));
        Ok(DeviceFindOutcome {
            hits: vec![DeviceElementHit {
                index: 0,
                text: text.unwrap_or("btn").into(),
                desc: desc.unwrap_or("").into(),
                id: id.unwrap_or("ok_btn").into(),
                bounds: [0, 0, 100, 40],
                clickable: true,
                editable: false,
                scrollable: false,
            }],
            near: Vec::new(),
        })
    }
    async fn click_element(
        &self,
        text: Option<&str>,
        id: Option<&str>,
        desc: Option<&str>,
        exact: bool,
    ) -> Result<String, String> {
        self.record(format!("click:{text:?}:{id:?}:{desc:?}:{exact}"));
        Ok("clicked".into())
    }
    async fn screenshot(&self) -> Result<DeviceScreenshot, String> {
        self.record("screenshot");
        Ok(DeviceScreenshot {
            file_uri: "file:///tmp/shot.png".into(),
            screen_width: 1080,
            screen_height: 2400,
            image_width: 540,
            image_height: 1200,
        })
    }
    async fn tap(&self, x: i32, y: i32, button: &str, double_click: bool) -> Result<String, String> {
        self.record(format!("tap:{x}:{y}:{button}:{double_click}"));
        Ok("tapped".into())
    }
    async fn long_press(&self, x: i32, y: i32, duration_ms: u64) -> Result<String, String> {
        self.record(format!("long_press:{x}:{y}:{duration_ms}"));
        Ok("long_pressed".into())
    }
    async fn swipe(&self, direction: &str, distance: f64) -> Result<String, String> {
        self.record(format!("swipe:{direction}:{distance:.1}"));
        Ok("swiped".into())
    }
    async fn system_action(&self, action: &str, hotkey: Option<&str>) -> Result<String, String> {
        self.record(format!("system:{action}:{hotkey:?}"));
        Ok("system_ok".into())
    }
    async fn input_text(
        &self,
        text: &str,
        target_text: Option<&str>,
        target_id: Option<&str>,
        target_desc: Option<&str>,
    ) -> Result<String, String> {
        self.record(format!("input:{text}:{target_text:?}:{target_id:?}:{target_desc:?}"));
        Ok("input_ok".into())
    }
    async fn scroll_to_element(
        &self,
        text: &str,
        id: Option<&str>,
        desc: Option<&str>,
        direction: &str,
        max_swipes: usize,
    ) -> Result<String, String> {
        self.record(format!("scroll_to:{text}:{id:?}:{desc:?}:{direction}:{max_swipes}"));
        Ok("scrolled_ok".into())
    }
    async fn get_current_app(&self) -> Result<DeviceForegroundApp, String> {
        self.record("current_app");
        Ok(DeviceForegroundApp {
            app_id: "com.example.app".into(),
            activity_or_process: "Main".into(),
            window_title: "Home".into(),
        })
    }
    async fn list_apps(&self, filter: Option<&str>, limit: usize) -> Result<Vec<DeviceAppEntry>, String> {
        self.record(format!("list_apps:{filter:?}:{limit}"));
        Ok(vec![DeviceAppEntry {
            label: "Browser".into(),
            id: "com.browser".into(),
        }])
    }
    async fn get_app_info(&self, app_id: &str) -> Result<String, String> {
        self.record(format!("app_info:{app_id}"));
        Ok(format!("info:{app_id}"))
    }
    async fn launch_app(&self, app_id: &str) -> Result<String, String> {
        self.record(format!("launch:{app_id}"));
        Ok(format!("launched:{app_id}"))
    }
    async fn open_url(&self, url: &str) -> Result<String, String> {
        self.record(format!("open_url:{url}"));
        Ok(format!("opened:{url}"))
    }
    async fn clipboard_get(&self) -> Result<Option<String>, String> {
        self.record("clip_get");
        Ok(self.clipboard.lock().unwrap().clone())
    }
    async fn clipboard_set(&self, text: &str) -> Result<String, String> {
        self.record(format!("clip_set:{text}"));
        *self.clipboard.lock().unwrap() = Some(text.to_string());
        Ok("clip_saved".into())
    }
    async fn wait_for(
        &self,
        element: Option<&str>,
        app_id: Option<&str>,
        duration_ms: Option<u64>,
        timeout_ms: u64,
    ) -> Result<String, String> {
        self.record(format!("wait:{element:?}:{app_id:?}:{duration_ms:?}:{timeout_ms}"));
        Ok("waited".into())
    }
}

fn obj(v: Value) -> Map<String, Value> {
    v.as_object().cloned().unwrap()
}

#[tokio::test]
async fn t2_device_tools_consolidate_to_7_and_map_all_modes_and_actions() {
    let backend = Arc::new(FullMockDevice::new(DeviceCapabilities::android()));
    let mut reg = ToolRegistry::new();
    register_device_tools(&mut reg, backend.clone());

    let expected: BTreeSet<String> = [
        "device_observe",
        "device_screenshot",
        "device_act",
        "device_touch",
        "device_wait",
        "device_apps",
        "device_clipboard",
    ]
    .into_iter()
    .map(str::to_string)
    .collect();
    assert_eq!(reg.names(), expected);
    assert!(reg.get("device_adb_shell").is_none());

    let ctx = ToolCallContext::default();

    // 1. device_observe: ui_tree / find / notifications / toast
    let obs = reg.get("device_observe").unwrap();
    assert_eq!(obs.access(), ToolAccess::Read);
    assert!(!obs.invoke(&obj(json!({"mode": "ui_tree", "full": true, "via_adb": true})), &ctx).await.is_error);
    assert!(!obs.invoke(&obj(json!({"mode": "find", "text": "Submit", "exact": true})), &ctx).await.is_error);
    let n = obs.invoke(&obj(json!({"mode": "notifications", "limit": 5})), &ctx).await;
    assert!(!n.is_error && n.text.contains("notif_msg"));
    let t = obs.invoke(&obj(json!({"mode": "toast", "limit": 3})), &ctx).await;
    assert!(!t.is_error && t.text.contains("toast_msg"));

    // 2. device_screenshot
    let shot = reg.get("device_screenshot").unwrap();
    let sr = shot.invoke(&obj(json!({})), &ctx).await;
    assert!(!sr.is_error && sr.model_images == vec!["file:///tmp/shot.png"]);

    // 3. device_act: click / input / scroll_to / system / hotkey
    let act = reg.get("device_act").unwrap();
    assert_eq!(act.access(), ToolAccess::Write);
    assert!(!act.invoke(&obj(json!({"action": "click", "text": "OK"})), &ctx).await.is_error);
    assert!(!act.invoke(&obj(json!({"action": "input", "text": "hi", "target_id": "ed"})), &ctx).await.is_error);
    assert!(!act.invoke(&obj(json!({"action": "scroll_to", "text": "Bottom", "direction": "down", "max_swipes": 4})), &ctx).await.is_error);
    assert!(!act.invoke(&obj(json!({"action": "system", "system_action": "back"})), &ctx).await.is_error);

    // 4. device_touch: tap / long_press / swipe
    let touch = reg.get("device_touch").unwrap();
    assert_eq!(touch.access(), ToolAccess::Write);
    assert!(!touch.invoke(&obj(json!({"action": "tap", "x": 10, "y": 20})), &ctx).await.is_error);
    assert!(!touch.invoke(&obj(json!({"action": "long_press", "x": 30, "y": 40, "duration_ms": 900})), &ctx).await.is_error);
    assert!(!touch.invoke(&obj(json!({"action": "swipe", "direction": "up", "distance": 0.6})), &ctx).await.is_error);

    // 5. device_wait: element / app / ms + Exclusive
    let wait = reg.get("device_wait").unwrap();
    assert_eq!(wait.access(), ToolAccess::Read);
    assert_eq!(wait.execution_mode(), ToolExecutionMode::Exclusive);
    assert!(!wait.invoke(&obj(json!({"condition": "element", "element": "Done"})), &ctx).await.is_error);
    assert!(!wait.invoke(&obj(json!({"condition": "app", "package": "com.x"})), &ctx).await.is_error);
    assert!(!wait.invoke(&obj(json!({"condition": "ms", "duration_ms": 200})), &ctx).await.is_error);

    // 6. device_apps: current / list / info (Read) + launch / open_url (Write)
    let apps = reg.get("device_apps").unwrap();
    for read_act in ["current", "list", "info"] {
        assert_eq!(
            apps.effective_access(&obj(json!({"action": read_act}))),
            ToolAccess::Read,
            "device_apps action={read_act} must be Read"
        );
    }
    for write_act in ["launch", "open_url"] {
        assert_eq!(
            apps.effective_access(&obj(json!({"action": write_act}))),
            ToolAccess::Write,
            "device_apps action={write_act} must be Write"
        );
    }
    assert!(!apps.invoke(&obj(json!({"action": "current"})), &ctx).await.is_error);
    assert!(!apps.invoke(&obj(json!({"action": "list", "filter": "Br"})), &ctx).await.is_error);
    assert!(!apps.invoke(&obj(json!({"action": "info", "package": "com.browser"})), &ctx).await.is_error);
    assert!(!apps.invoke(&obj(json!({"action": "launch", "package": "com.browser"})), &ctx).await.is_error);
    assert!(!apps.invoke(&obj(json!({"action": "open_url", "url": "https://example.com"})), &ctx).await.is_error);

    // 7. device_clipboard: get (Read) + set (Write)
    let clip = reg.get("device_clipboard").unwrap();
    assert_eq!(clip.effective_access(&obj(json!({"action": "get"}))), ToolAccess::Read);
    assert_eq!(clip.effective_access(&obj(json!({"action": "set"}))), ToolAccess::Write);
    let cg = clip.invoke(&obj(json!({"action": "get"})), &ctx).await;
    assert!(!cg.is_error && cg.text.contains("hello_clip"));
    assert!(!clip.invoke(&obj(json!({"action": "set", "text": "new_clip"})), &ctx).await.is_error);

    let recorded = backend.recorded();
    assert!(recorded.iter().any(|c| c == "dump_ui_adb:true:true"));
    assert!(recorded.iter().any(|c| c == "open_url:https://example.com"));
    assert!(recorded.iter().any(|c| c == "clip_set:new_clip"));
}

#[tokio::test]
async fn t2_device_apps_and_clipboard_fail_closed_on_missing_unknown_or_non_string_action() {
    let backend = Arc::new(FullMockDevice::new(DeviceCapabilities::windows()));
    let mut reg = ToolRegistry::new();
    register_device_tools(&mut reg, backend.clone());
    let ctx = ToolCallContext::default();

    let apps = reg.get("device_apps").unwrap();
    let clip = reg.get("device_clipboard").unwrap();

    for bad_args in [
        json!({}),
        json!({"action": ""}),
        json!({"action": "   "}),
        json!({"action": "bogus"}),
        json!({"action": 123}),
        json!({"action": true}),
        json!({"action": null}),
        json!({"action": ["get"]}),
    ] {
        let map = obj(bad_args.clone());
        assert_eq!(
            apps.effective_access(&map),
            ToolAccess::Write,
            "device_apps must Fail-Closed to Write for {bad_args}"
        );
        assert!(
            apps.invoke(&map, &ctx).await.is_error,
            "device_apps must error on {bad_args}"
        );
        assert_eq!(
            clip.effective_access(&map),
            ToolAccess::Write,
            "device_clipboard must Fail-Closed to Write for {bad_args}"
        );
        assert!(
            clip.invoke(&map, &ctx).await.is_error,
            "device_clipboard must error on {bad_args}"
        );
    }

    // 额外校验：Windows 平台支持 hotkey 且不支持 notifications/toast
    let act = reg.get("device_act").unwrap();
    assert!(!act.invoke(&obj(json!({"action": "hotkey", "hotkey": "ctrl+c"})), &ctx).await.is_error);
    let obs = reg.get("device_observe").unwrap();
    assert!(obs.invoke(&obj(json!({"mode": "notifications"})), &ctx).await.is_error);
    assert!(obs.invoke(&obj(json!({"mode": "toast"})), &ctx).await.is_error);

    // 任何失败的 bad_args 绝不得触达后端 app/clipboard 方法
    let recorded = backend.recorded();
    assert!(!recorded.iter().any(|c| c.starts_with("clip_") || c.starts_with("launch") || c.starts_with("open_url")));
}

#[tokio::test]
async fn p2_2_device_act_enforces_capability_gating_and_never_forwards_hotkey_via_system() {
    // 1. Android 能力（supports_hotkeys=false, supports_ui_tree=true）
    let android_backend = Arc::new(FullMockDevice::new(DeviceCapabilities::android()));
    let mut reg = ToolRegistry::new();
    register_device_tools(&mut reg, android_backend.clone());
    let act = reg.get("device_act").unwrap();
    let def = act.definition();
    let actions: Vec<&str> = def.input_schema["properties"]["action"]["enum"]
        .as_array()
        .unwrap()
        .iter()
        .filter_map(Value::as_str)
        .collect();
    assert!(!actions.contains(&"hotkey"), "Android device_act schema must omit hotkey: {actions:?}");
    assert!(
        def.input_schema["properties"].get("hotkey").is_none(),
        "Android device_act schema must omit hotkey property"
    );

    let ctx = ToolCallContext::default();
    // 显式尝试经 action="system" 夹带 hotkey="ctrl+c"：不得转发 hotkey
    let sys_with_hk = act
        .invoke(&obj(json!({"action": "system", "system_action": "back", "hotkey": "ctrl+c"})), &ctx)
        .await;
    assert!(!sys_with_hk.is_error, "{}", sys_with_hk.text);
    assert!(
        android_backend.recorded().iter().any(|c| c == "system:back:None"),
        "action=system must always pass hotkey=None, got: {:?}",
        android_backend.recorded()
    );
    assert!(
        !android_backend.recorded().iter().any(|c| c.contains("ctrl+c")),
        "action=system must NEVER forward hotkey, got: {:?}",
        android_backend.recorded()
    );

    // 省略 system_action 仅传 hotkey 必须拒绝
    let sys_only_hk = act
        .invoke(&obj(json!({"action": "system", "hotkey": "ctrl+c"})), &ctx)
        .await;
    assert!(sys_only_hk.is_error, "action=system without system_action must fail");

    // 直接调 action="hotkey" 必须拒绝
    let direct_hk = act
        .invoke(&obj(json!({"action": "hotkey", "hotkey": "ctrl+c"})), &ctx)
        .await;
    assert!(direct_hk.is_error, "action=hotkey must fail when supports_hotkeys=false");

    // 2. 无 UI 树且无热键能力时，definition 不暴露 click / scroll_to / hotkey
    let mut no_tree_caps = DeviceCapabilities::android();
    no_tree_caps.supports_ui_tree = false;
    no_tree_caps.supports_hotkeys = false;
    let no_tree_backend = Arc::new(FullMockDevice::new(no_tree_caps));
    let mut reg2 = ToolRegistry::new();
    register_device_tools(&mut reg2, no_tree_backend);
    let act2_def = reg2.get("device_act").unwrap().definition();
    let actions2: Vec<&str> = act2_def.input_schema["properties"]["action"]["enum"]
        .as_array()
        .unwrap()
        .iter()
        .filter_map(Value::as_str)
        .collect();
    assert_eq!(actions2, vec!["input", "system"]);
    assert!(act2_def.input_schema["properties"].get("hotkey").is_none());
    assert!(act2_def.input_schema["properties"].get("direction").is_none());
}
