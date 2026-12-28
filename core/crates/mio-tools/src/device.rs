//! 跨平台统一设备操控后端插座（零平台分支，与 JVM `core:device` `DeviceBackend` 100% 语义对齐）：
//! - Windows：`mio-platform-windows` 以原生 Win32/COM UIA + SendInput + GDI 截屏 + Clipboard 实现；
//! - Android（远期）：`mio-platform-android` 经 `mio-ffi` 回调 Android 无障碍/截屏/Shizuku；
//! - Linux 无头服务器：`headless = true`，不注册任何图形设备工具。

use async_trait::async_trait;
use serde::{Deserialize, Serialize};

/// 平台设备能力快照：决定挂载哪些 `device_*` 工具以及描述文案。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DeviceCapabilities {
    pub platform_name: String,
    pub headless: bool,
    pub supports_ui_tree: bool,
    pub supports_screenshot: bool,
    pub supports_notifications: bool,
    pub supports_adb_shell: bool,
    pub supports_right_click: bool,
    pub supports_hotkeys: bool,
}

impl DeviceCapabilities {
    pub fn windows() -> Self {
        Self {
            platform_name: "Windows".to_string(),
            headless: false,
            supports_ui_tree: true,
            supports_screenshot: true,
            supports_notifications: false,
            supports_adb_shell: false,
            supports_right_click: true,
            supports_hotkeys: true,
        }
    }

    pub fn android() -> Self {
        Self {
            platform_name: "Android".to_string(),
            headless: false,
            supports_ui_tree: true,
            supports_screenshot: true,
            supports_notifications: true,
            supports_adb_shell: true,
            supports_right_click: false,
            supports_hotkeys: false,
        }
    }

    pub fn headless(platform_name: impl Into<String>) -> Self {
        Self {
            platform_name: platform_name.into(),
            headless: true,
            supports_ui_tree: false,
            supports_screenshot: false,
            supports_notifications: false,
            supports_adb_shell: false,
            supports_right_click: false,
            supports_hotkeys: false,
        }
    }
}

/// 界面控件命中项（坐标系 = 物理像素，与截屏和点击完全统一）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DeviceElementHit {
    pub index: usize,
    pub text: String,
    pub desc: String,
    pub id: String,
    pub bounds: [i32; 4],
    pub clickable: bool,
    pub editable: bool,
    pub scrollable: bool,
}

impl DeviceElementHit {
    pub fn center_x(&self) -> i32 {
        (self.bounds[0] + self.bounds[2]) / 2
    }

    pub fn center_y(&self) -> i32 {
        (self.bounds[1] + self.bounds[3]) / 2
    }
}

/// 截屏落盘产物与缩放坐标换算元数据。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DeviceScreenshot {
    pub file_uri: String,
    pub screen_width: u32,
    pub screen_height: u32,
    pub image_width: u32,
    pub image_height: u32,
}

/// 当前前台窗口/应用摘要。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DeviceForegroundApp {
    pub app_id: String,
    pub activity_or_process: String,
    pub window_title: String,
}

/// 可见窗口或可启动应用条目。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DeviceAppEntry {
    pub label: String,
    pub id: String,
}

/// 查找控件返回值：(精准/包含命中列表, 未命中时的相近候选列表)。
#[derive(Debug, Clone, Default)]
pub struct DeviceFindOutcome {
    pub hits: Vec<DeviceElementHit>,
    pub near: Vec<DeviceElementHit>,
}

/// 捕获到的系统通知或 Toast 条目（Android 专属能力）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DeviceNotification {
    pub timestamp: i64,
    pub source: String,
    pub text: String,
}

/// ADB Shell 执行结果（Android 专属能力）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DeviceShellResult {
    pub exit_code: i32,
    pub output: String,
}

/// 跨平台设备操控统一后端 trait。
#[async_trait]
pub trait DeviceBackend: Send + Sync {
    fn capabilities(&self) -> DeviceCapabilities;

    async fn dump_ui(&self, full: bool) -> Result<String, String>;

    /// 支持可选 `via_adb`（如 Android `uiautomator dump` 兜底）；默认平台直接走 `dump_ui(full)`。
    async fn dump_ui_with_adb(&self, full: bool, _via_adb: bool) -> Result<String, String> {
        self.dump_ui(full).await
    }

    async fn read_notifications(
        &self,
        _limit: usize,
        _only_toast: bool,
    ) -> Result<Vec<DeviceNotification>, String> {
        Err("当前平台不支持系统通知/Toast 读取".to_string())
    }

    async fn run_adb_shell(
        &self,
        _command: &str,
        _timeout_ms: u64,
    ) -> Result<DeviceShellResult, String> {
        Err("当前平台不支持 ADB Shell 命令".to_string())
    }

    async fn find_elements(
        &self,
        text: Option<&str>,
        id: Option<&str>,
        desc: Option<&str>,
        exact: bool,
        limit: usize,
    ) -> Result<DeviceFindOutcome, String>;

    async fn click_element(
        &self,
        text: Option<&str>,
        id: Option<&str>,
        desc: Option<&str>,
        exact: bool,
    ) -> Result<String, String>;

    async fn screenshot(&self) -> Result<DeviceScreenshot, String>;

    async fn tap(
        &self,
        x: i32,
        y: i32,
        button: &str,
        double_click: bool,
    ) -> Result<String, String>;

    async fn long_press(&self, x: i32, y: i32, duration_ms: u64) -> Result<String, String>;

    async fn swipe(&self, direction: &str, distance: f64) -> Result<String, String>;

    async fn system_action(&self, action: &str, hotkey: Option<&str>) -> Result<String, String>;

    async fn input_text(
        &self,
        text: &str,
        target_text: Option<&str>,
        target_id: Option<&str>,
        target_desc: Option<&str>,
    ) -> Result<String, String>;

    async fn scroll_to_element(
        &self,
        text: &str,
        id: Option<&str>,
        desc: Option<&str>,
        direction: &str,
        max_swipes: usize,
    ) -> Result<String, String>;

    async fn get_current_app(&self) -> Result<DeviceForegroundApp, String>;

    async fn list_apps(
        &self,
        filter: Option<&str>,
        limit: usize,
    ) -> Result<Vec<DeviceAppEntry>, String>;

    async fn get_app_info(&self, app_id: &str) -> Result<String, String>;

    async fn launch_app(&self, app_id: &str) -> Result<String, String>;

    async fn open_url(&self, url: &str) -> Result<String, String>;

    async fn clipboard_get(&self) -> Result<Option<String>, String>;

    async fn clipboard_set(&self, text: &str) -> Result<String, String>;

    async fn wait_for(
        &self,
        element: Option<&str>,
        app_id: Option<&str>,
        duration_ms: Option<u64>,
        timeout_ms: u64,
    ) -> Result<String, String>;
}

/// 格式化控件命中清单（与 JVM `DeviceTools.formatHits` 输出口径一致）。
pub fn format_device_hits(hits: &[DeviceElementHit]) -> String {
    hits.iter()
        .map(|h| {
            let mut s = format!("[{}] ", h.index);
            if !h.text.trim().is_empty() {
                s.push_str(&format!("text={} ", h.text));
            }
            if !h.desc.trim().is_empty() {
                s.push_str(&format!("desc={} ", h.desc));
            }
            if !h.id.trim().is_empty() {
                s.push_str(&format!("id={} ", h.id));
            }
            s.push_str(&format!(
                "bounds=[{},{}][{},{}] center=({},{})",
                h.bounds[0],
                h.bounds[1],
                h.bounds[2],
                h.bounds[3],
                h.center_x(),
                h.center_y()
            ));
            let mut flags = Vec::new();
            if h.clickable {
                flags.push("click");
            }
            if h.editable {
                flags.push("edit");
            }
            if h.scrollable {
                flags.push("scroll");
            }
            if !flags.is_empty() {
                s.push(' ');
                s.push_str(&flags.join(","));
            }
            s
        })
        .collect::<Vec<_>>()
        .join("\n")
}

/// XML 属性转义（供各平台 UIA/无障碍树精简输出共用）。
pub fn escape_xml_attr(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    for ch in raw.chars() {
        match ch {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            '\'' => out.push_str("&apos;"),
            '\r' | '\n' | '\t' => out.push(' '),
            c if c.is_control() => {}
            c => out.push(c),
        }
    }
    out
}

/// 文本匹配工具（精确全等 / 忽略大小写包含）。
pub fn match_text(candidate: &str, needle: &str, exact: bool) -> bool {
    let c = candidate.trim().to_lowercase();
    let n = needle.trim().to_lowercase();
    if n.is_empty() {
        return true;
    }
    if exact {
        c == n
    } else {
        c.contains(&n)
    }
}

/// 简易字符重合度评分（未精准命中时用于排序相近候选）。
pub fn text_overlap_score(candidate: &str, needle: &str) -> usize {
    let c_lower = candidate.to_lowercase();
    let n_lower = needle.to_lowercase();
    n_lower
        .chars()
        .filter(|ch| !ch.is_whitespace() && c_lower.contains(*ch))
        .count()
}

#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
struct DeviceOpenUrlArgs {
    #[serde(default)]
    url: Option<String>,
}

/// 严格解析并校验 `device_open_url` 入参（脏入参四件套 + `http://`/`https://` 失败关闭校验）。
pub fn parse_device_open_url_args(
    args: &serde_json::Map<String, serde_json::Value>,
) -> Result<String, String> {
    let parsed: DeviceOpenUrlArgs =
        serde_json::from_value(serde_json::Value::Object(args.clone())).map_err(|e| {
            format!("device_open_url 参数格式错误：{e}（合法参数列表：[url]）")
        })?;
    let Some(raw_url) = parsed.url.as_deref().filter(|s| !s.trim().is_empty()) else {
        return Err("缺少参数 url".to_string());
    };
    mio_llm::validate_http_url(raw_url, "url")
}
