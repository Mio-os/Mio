//! BUG-0022 `device_open_url` 正反例与脏入参四件套契约测试：
//! - 拒绝危险协议（`javascript:` / `JAVASCRIPT:` / `file:` / `data:` / `vbscript:` / `intent:` / `content:`）、
//!   无主机名/非法端口/空白/控制字符/引号注入、缺失/null/空串/非字符串 `url` 及未知多余字段，且绝不触发后端 `open_url`；
//! - 放行合法 `http://` / `https://` 边界 URL（含首尾空格裁剪、查询参数、IPv4/IPv6 与端口）并透传规范化地址给后端。

use async_trait::async_trait;
use mio_tools::{
    register_device_tools, DeviceAppEntry, DeviceBackend, DeviceCapabilities, DeviceElementHit,
    DeviceFindOutcome, DeviceForegroundApp, DeviceScreenshot, ToolCallContext, ToolRegistry,
};
use serde_json::{json, Map, Value};
use std::sync::{Arc, Mutex};

struct RecordingOpenUrlBackend {
    opened_urls: Mutex<Vec<String>>,
}

impl RecordingOpenUrlBackend {
    fn new() -> Self {
        Self {
            opened_urls: Mutex::new(Vec::new()),
        }
    }
}

#[async_trait]
impl DeviceBackend for RecordingOpenUrlBackend {
    fn capabilities(&self) -> DeviceCapabilities {
        DeviceCapabilities::windows()
    }
    async fn dump_ui(&self, _: bool) -> Result<String, String> {
        Ok(String::new())
    }
    async fn find_elements(
        &self,
        _: Option<&str>,
        _: Option<&str>,
        _: Option<&str>,
        _: bool,
        _: usize,
    ) -> Result<DeviceFindOutcome, String> {
        Ok(DeviceFindOutcome {
            hits: Vec::<DeviceElementHit>::new(),
            near: Vec::new(),
        })
    }
    async fn click_element(
        &self,
        _: Option<&str>,
        _: Option<&str>,
        _: Option<&str>,
        _: bool,
    ) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn screenshot(&self) -> Result<DeviceScreenshot, String> {
        Ok(DeviceScreenshot {
            file_uri: "file:///tmp/s.jpg".into(),
            screen_width: 100,
            screen_height: 100,
            image_width: 100,
            image_height: 100,
        })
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
    async fn input_text(
        &self,
        _: &str,
        _: Option<&str>,
        _: Option<&str>,
        _: Option<&str>,
    ) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn scroll_to_element(
        &self,
        _: &str,
        _: Option<&str>,
        _: Option<&str>,
        _: &str,
        _: usize,
    ) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn get_current_app(&self) -> Result<DeviceForegroundApp, String> {
        Ok(DeviceForegroundApp {
            app_id: "app".into(),
            activity_or_process: "proc".into(),
            window_title: "title".into(),
        })
    }
    async fn list_apps(&self, _: Option<&str>, _: usize) -> Result<Vec<DeviceAppEntry>, String> {
        Ok(vec![])
    }
    async fn get_app_info(&self, _: &str) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn launch_app(&self, _: &str) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn open_url(&self, url: &str) -> Result<String, String> {
        self.opened_urls.lock().unwrap().push(url.to_string());
        Ok(format!("已打开：{url}"))
    }
    async fn clipboard_get(&self) -> Result<Option<String>, String> {
        Ok(None)
    }
    async fn clipboard_set(&self, _: &str) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn wait_for(
        &self,
        _: Option<&str>,
        _: Option<&str>,
        _: Option<u64>,
        _: u64,
    ) -> Result<String, String> {
        Ok("ok".into())
    }
}

fn obj(v: Value) -> Map<String, Value> {
    v.as_object().cloned().expect("json object")
}

#[tokio::test]
async fn device_open_url_rejects_dangerous_schemes_and_dirty_inputs_without_calling_backend() {
    let backend = Arc::new(RecordingOpenUrlBackend::new());
    let mut reg = ToolRegistry::new();
    register_device_tools(&mut reg, backend.clone());
    let tool = reg.get("device_apps").expect("device_apps registered");
    let ctx = ToolCallContext::default();

    // 反例 1：危险协议、空白/控制字符、无主机名、非法端口、Shell 引号注入全部失败关闭
    for bad_url in [
        "javascript:alert(1)",
        "  JAVASCRIPT:alert(1) ",
        "file:///etc/passwd",
        "file:///C:/Windows/win.ini",
        "data:text/html,<script>alert(1)</script>",
        "vbscript:msgbox(1)",
        "intent://scan",
        "content://com.android.contacts/data",
        "ftp://example.com/file",
        "http://",
        "https://",
        "http:///v1",
        "http:example.com",
        "http://127.0.0.1:0/test",
        "https://example.com/a b",
        "https://example.com/\0evil",
        "https://example.com/\x07",
        "\nhttps://example.com",
        "https://example.com/\"--gpu-launcher=calc",
        "https://example.com\\evil",
        "",
        "   ",
    ] {
        let res = tool
            .invoke(&obj(json!({ "action": "open_url", "url": bad_url })), &ctx)
            .await;
        assert!(
            res.is_error,
            "device_apps(open_url) must reject {bad_url:?}, got ok: {}",
            res.text
        );
    }

    // 反例 2：脏入参四件套（省略 / 显式 null / 非字符串 / 未知幻觉字段）
    for dirty in [
        json!({ "action": "open_url" }),
        json!({ "action": "open_url", "url": null }),
        json!({ "action": "open_url", "url": 123 }),
        json!({ "action": "open_url", "url": true }),
        json!({ "action": "open_url", "url": ["https://example.com"] }),
    ] {
        let res = tool.invoke(&obj(dirty.clone()), &ctx).await;
        assert!(res.is_error, "must reject dirty payload {dirty}, got: {}", res.text);
    }

    let unknown = tool
        .invoke(
            &obj(json!({ "action": "open_url", "url": "https://example.com", "foo": 1 })),
            &ctx,
        )
        .await;
    assert!(unknown.is_error, "must reject unknown extra field `foo`");
    assert!(
        unknown.text.contains("foo") && unknown.text.contains("url"),
        "unknown field error must cite unknown key and allowed list, got: {}",
        unknown.text
    );

    assert!(
        backend.opened_urls.lock().unwrap().is_empty(),
        "rejected payloads must NEVER reach DeviceBackend::open_url"
    );
}

#[tokio::test]
async fn device_open_url_accepts_valid_http_and_https_boundaries() {
    let backend = Arc::new(RecordingOpenUrlBackend::new());
    let mut reg = ToolRegistry::new();
    register_device_tools(&mut reg, backend.clone());
    let tool = reg.get("device_apps").expect("device_apps registered");
    let ctx = ToolCallContext::default();

    let valid_cases = [
        ("https://example.com/path?q=1", "https://example.com/path?q=1"),
        ("http://127.0.0.1:8080/test", "http://127.0.0.1:8080/test"),
        (
            "  HTTPS://example.com:8443/a?b=1#frag  ",
            "HTTPS://example.com:8443/a?b=1#frag",
        ),
        ("http://[::1]:18080/health", "http://[::1]:18080/health"),
    ];
    for (input, expected) in valid_cases {
        let res = tool
            .invoke(&obj(json!({ "action": "open_url", "url": input })), &ctx)
            .await;
        assert!(
            !res.is_error,
            "device_apps(open_url) must accept {input:?}, got error: {}",
            res.text
        );
        assert!(res.text.contains(expected));
    }

    let recorded = backend.opened_urls.lock().unwrap().clone();
    assert_eq!(
        recorded,
        valid_cases
            .iter()
            .map(|(_, expected)| (*expected).to_string())
            .collect::<Vec<_>>()
    );
}
