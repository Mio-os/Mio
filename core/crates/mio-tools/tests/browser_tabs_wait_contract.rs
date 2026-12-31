use async_trait::async_trait;
use mio_tools::{
    register_browser_tools, BrowserBackend, BrowserTabInfo, ToolCallContext, ToolRegistry,
};
use serde_json::{json, Map, Value};
use std::sync::{Arc, Mutex};

struct TabsAndWaitMockBrowser {
    tabs: Mutex<Vec<BrowserTabInfo>>,
    new_tab_calls: Mutex<Vec<(Option<String>, Option<bool>)>>,
    native_wait_calls: Mutex<Vec<(String, Option<String>, u64)>>,
    generic_wait_calls: Mutex<Vec<u64>>,
    use_native_wait: bool,
}

impl TabsAndWaitMockBrowser {
    fn new(use_native_wait: bool) -> Self {
        Self {
            tabs: Mutex::new(vec![BrowserTabInfo {
                tab_id: "tab-1".into(),
                title: "Initial".into(),
                url: "https://initial.test/".into(),
                active: true,
            }]),
            new_tab_calls: Mutex::new(Vec::new()),
            native_wait_calls: Mutex::new(Vec::new()),
            generic_wait_calls: Mutex::new(Vec::new()),
            use_native_wait,
        }
    }
}

#[async_trait]
impl BrowserBackend for TabsAndWaitMockBrowser {
    fn is_available(&self) -> bool {
        true
    }
    fn backend_name(&self) -> &str {
        "tabs-wait-mock"
    }
    async fn open(&self, url: &str) -> Result<BrowserTabInfo, String> {
        self.new_tab(Some(url), None).await
    }
    async fn new_tab(
        &self,
        url: Option<&str>,
        desktop: Option<bool>,
    ) -> Result<BrowserTabInfo, String> {
        self.new_tab_calls
            .lock()
            .unwrap()
            .push((url.map(str::to_string), desktop));
        let mut tabs = self.tabs.lock().unwrap();
        for t in tabs.iter_mut() {
            t.active = false;
        }
        let id = format!("tab-{}", tabs.len() + 1);
        let tab = BrowserTabInfo {
            tab_id: id,
            title: String::new(),
            url: url.unwrap_or("about:blank").to_string(),
            active: true,
        };
        tabs.push(tab.clone());
        Ok(tab)
    }
    async fn navigate(&self, _: Option<&str>, url: &str) -> Result<BrowserTabInfo, String> {
        Ok(BrowserTabInfo {
            tab_id: "tab-1".into(),
            title: String::new(),
            url: url.into(),
            active: true,
        })
    }
    async fn snapshot(&self, _: Option<&str>) -> Result<String, String> {
        Ok("snap".into())
    }
    async fn click(&self, _: Option<&str>, _: &str) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn type_text(&self, _: Option<&str>, _: &str, _: &str) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn scroll(&self, _: Option<&str>, _: i32) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn eval_js(&self, _: Option<&str>, _: &str) -> Result<String, String> {
        Ok("true".into())
    }
    async fn screenshot(&self, _: Option<&str>) -> Result<Vec<u8>, String> {
        Ok(vec![])
    }
    async fn list_tabs(&self) -> Result<Vec<BrowserTabInfo>, String> {
        Ok(self.tabs.lock().unwrap().clone())
    }
    async fn back(&self, _: Option<&str>) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn close(&self, _: Option<&str>) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn wait(&self, ms: u64) -> Result<String, String> {
        self.generic_wait_calls.lock().unwrap().push(ms);
        Ok(format!("已等待 {ms}ms"))
    }
    async fn native_wait(
        &self,
        _: Option<&str>,
        condition: &str,
        value: Option<&str>,
        timeout_ms: u64,
    ) -> Option<Result<String, String>> {
        if !self.use_native_wait {
            return None;
        }
        self.native_wait_calls.lock().unwrap().push((
            condition.to_string(),
            value.map(str::to_string),
            timeout_ms,
        ));
        Some(Ok(format!(r#"{{"status":"condition_met","timeout_ms":{timeout_ms}}}"#)))
    }
}

fn obj(v: Value) -> Map<String, Value> {
    v.as_object().cloned().unwrap()
}

#[tokio::test]
async fn browser_tabs_new_accepts_all_blank_forms_and_rejects_dirty_and_dangerous_inputs() {
    let backend = Arc::new(TabsAndWaitMockBrowser::new(true));
    let mut reg = ToolRegistry::new();
    register_browser_tools(&mut reg, backend.clone());
    let tabs_tool = reg.get("browser_tabs").unwrap();
    let ctx = ToolCallContext::default();

    // 正例：省略 url / null / 空串 / 纯空白 / about:blank（大小写不敏感）均新建空白标签页且数量递增
    let blank_payloads = [
        json!({ "action": "new" }),
        json!({ "action": "new", "url": null }),
        json!({ "action": "new", "url": "" }),
        json!({ "action": "new", "url": "   " }),
        json!({ "action": "new", "url": "about:blank" }),
        json!({ "action": "new", "url": "ABOUT:BLANK" }),
    ];
    let mut expected_count = 1usize;
    for payload in blank_payloads {
        let res = tabs_tool.invoke(&obj(payload.clone()), &ctx).await;
        assert!(!res.is_error, "expected ok for {payload}, got: {}", res.text);
        expected_count += 1;
        let parsed: Value = serde_json::from_str(&res.text).expect("tab json");
        assert_eq!(parsed["tabId"].as_str(), Some(format!("tab-{expected_count}").as_str()));
        assert_eq!(parsed["active"].as_bool(), Some(true));
        assert_eq!(parsed["url"].as_str(), Some("about:blank"));
    }
    assert_eq!(backend.tabs.lock().unwrap().len(), expected_count);
    assert!(backend
        .new_tab_calls
        .lock()
        .unwrap()
        .iter()
        .all(|(url, _)| url.is_none()));

    // 正例：合法 HTTPS URL + desktop=true 透传
    let nav_res = tabs_tool
        .invoke(
            &obj(json!({ "action": "new", "url": "https://example.com/docs", "desktop": true })),
            &ctx,
        )
        .await;
    assert!(!nav_res.is_error, "{}", nav_res.text);
    expected_count += 1;
    assert_eq!(
        backend.new_tab_calls.lock().unwrap().last().cloned(),
        Some((Some("https://example.com/docs".into()), Some(true)))
    );

    // 反例 1：缺少 action / null / 空白绝不静默回落 list
    for bad_action in [
        json!({}),
        json!({ "action": null }),
        json!({ "action": "   " }),
        json!({ "action": "unknown_op" }),
    ] {
        let err = tabs_tool.invoke(&obj(bad_action.clone()), &ctx).await;
        assert!(err.is_error, "must reject {bad_action}, got ok: {}", err.text);
        assert!(!err.text.contains("tab-1"), "must not leak tab list on {bad_action}");
    }

    // 反例 2：未知幻觉字段必拒收并提示合法参数
    for unknown_payload in [
        json!({ "action": "list", "headless": true }),
        json!({ "action": "new", "bogus_field": 123 }),
    ] {
        let err = tabs_tool.invoke(&obj(unknown_payload.clone()), &ctx).await;
        assert!(err.is_error, "must reject unknown field in {unknown_payload}");
        assert!(err.text.contains("支持参数"), "got: {}", err.text);
    }

    // 反例 3：危险协议或畸形 URL 必拦截且不新建标签页
    for bad_url in [
        "javascript:alert(1)",
        "JAVASCRIPT:void(0)",
        "file:///etc/passwd",
        "data:text/html,<script>alert(1)</script>",
        "ftp://example.com/file",
        "not-a-valid-url",
    ] {
        let err = tabs_tool
            .invoke(&obj(json!({ "action": "new", "url": bad_url })), &ctx)
            .await;
        assert!(err.is_error, "must reject dangerous url {bad_url}, got ok: {}", err.text);
    }
    assert_eq!(
        backend.tabs.lock().unwrap().len(),
        expected_count,
        "rejected URLs must never leak tabs"
    );
}

#[tokio::test]
async fn browser_wait_enforces_strict_50_to_15000ms_bounds_for_ms_and_conditions() {
    for use_native in [true, false] {
        let backend = Arc::new(TabsAndWaitMockBrowser::new(use_native));
        let mut reg = ToolRegistry::new();
        register_browser_tools(&mut reg, backend.clone());
        let wait_tool = reg.get("browser_wait").unwrap();
        let ctx = ToolCallContext::default();

        // 正例：condition=ms 省略/null 默认 1000ms，50ms 与 15000ms 原样生效（绝不截断为 5000ms）
        for (payload, expected_ms) in [
            (json!({ "condition": "ms" }), 1_000u64),
            (json!({ "condition": "ms", "timeout_ms": null }), 1_000u64),
            (json!({ "condition": "ms", "timeout_ms": 50 }), 50u64),
            (json!({ "condition": "ms", "timeout_ms": 15_000 }), 15_000u64),
        ] {
            let res = wait_tool.invoke(&obj(payload.clone()), &ctx).await;
            assert!(!res.is_error, "expected ok for {payload} (native={use_native}): {}", res.text);
            if use_native {
                assert_eq!(
                    backend.native_wait_calls.lock().unwrap().last().map(|x| x.2),
                    Some(expected_ms),
                    "native_wait timeout mismatch for {payload}"
                );
            } else {
                assert_eq!(
                    backend.generic_wait_calls.lock().unwrap().last().copied(),
                    Some(expected_ms),
                    "generic wait timeout mismatch for {payload}"
                );
            }
        }

        // 反例：condition=ms 显式 0 / 负数 / <50 / >15000 / 64 位溢出 / 非整数 / 未知字段均立即红灯拦截
        let calls_before_bad = if use_native {
            backend.native_wait_calls.lock().unwrap().len()
        } else {
            backend.generic_wait_calls.lock().unwrap().len()
        };
        for bad_payload in [
            json!({ "condition": "ms", "timeout_ms": 0 }),
            json!({ "condition": "ms", "timeout_ms": -100 }),
            json!({ "condition": "ms", "timeout_ms": 49 }),
            json!({ "condition": "ms", "timeout_ms": 15_001 }),
            json!({ "condition": "ms", "timeout_ms": 999_999 }),
            json!({ "condition": "ms", "timeout_ms": 99_999_999_999i64 }),
            json!({ "condition": "ms", "timeout_ms": 100.5 }),
            json!({ "condition": "ms", "timeout_ms": "1000" }),
            json!({ "condition": "ms", "timeout_ms": true }),
            json!({ "condition": "ms", "ms": 500 }),
            json!({ "condition": "ms", "unknown_probe": 1 }),
            json!({}),
            json!({ "condition": null }),
            json!({ "condition": "bogus_cond", "value": "x" }),
        ] {
            let err = wait_tool.invoke(&obj(bad_payload.clone()), &ctx).await;
            assert!(err.is_error, "must reject {bad_payload} (native={use_native}), got: {}", err.text);
            if bad_payload.get("timeout_ms").is_some() {
                assert!(
                    err.text.contains("50..15000"),
                    "error for {bad_payload} must state legal range 50..15000, got: {}",
                    err.text
                );
            }
        }
        let calls_after_bad = if use_native {
            backend.native_wait_calls.lock().unwrap().len()
        } else {
            backend.generic_wait_calls.lock().unwrap().len()
        };
        assert_eq!(calls_before_bad, calls_after_bad, "invalid inputs must never hit backend");

        // 正例：条件等待省略 / null / 显式 0 保留默认 5000ms，50 与 15000 合法
        for (payload, expected_ms) in [
            (json!({ "condition": "text_appear", "value": "Ready" }), 5_000u64),
            (json!({ "condition": "text_appear", "value": "Ready", "timeout_ms": null }), 5_000u64),
            (json!({ "condition": "text_appear", "value": "Ready", "timeout_ms": 0 }), 5_000u64),
            (json!({ "condition": "url_contains", "value": "home", "timeout_ms": 50 }), 50u64),
            (json!({ "condition": "url_contains", "value": "home", "timeout_ms": 15_000 }), 15_000u64),
        ] {
            let res = wait_tool.invoke(&obj(payload.clone()), &ctx).await;
            assert!(!res.is_error, "expected ok for {payload}: {}", res.text);
            if use_native {
                assert_eq!(
                    backend.native_wait_calls.lock().unwrap().last().map(|x| x.2),
                    Some(expected_ms)
                );
            }
        }

        // 反例：条件等待负数、1..49、>15000、64 位溢出、缺 value 必拦截
        for bad_cond in [
            json!({ "condition": "text_appear", "value": "Ready", "timeout_ms": -1 }),
            json!({ "condition": "text_appear", "value": "Ready", "timeout_ms": 1 }),
            json!({ "condition": "text_appear", "value": "Ready", "timeout_ms": 49 }),
            json!({ "condition": "text_appear", "value": "Ready", "timeout_ms": 15_001 }),
            json!({ "condition": "url_contains", "value": "home", "timeout_ms": 99_999_999_999i64 }),
            json!({ "condition": "text_appear", "timeout_ms": 1000 }),
        ] {
            let err = wait_tool.invoke(&obj(bad_cond.clone()), &ctx).await;
            assert!(err.is_error, "must reject {bad_cond}, got: {}", err.text);
        }
    }
}

#[tokio::test]
async fn browser_open_rejects_dangerous_schemes_and_unknown_fields_and_accepts_valid_http() {
    let backend = Arc::new(TabsAndWaitMockBrowser::new(false));
    let mut reg = ToolRegistry::new();
    register_browser_tools(&mut reg, backend.clone());
    let open_tool = reg.get("browser_open").expect("browser_open");
    let ctx = ToolCallContext::default();

    for bad in [
        json!({ "url": "javascript:alert(1)" }),
        json!({ "url": "  JAVASCRIPT:alert(1) " }),
        json!({ "url": "file:///etc/passwd" }),
        json!({ "url": "data:text/html,<script>alert(1)</script>" }),
        json!({ "url": "vbscript:msgbox(1)" }),
        json!({ "url": "intent://scan" }),
        json!({ "url": "https://example.com/\0evil" }),
        json!({ "url": "" }),
        json!({ "url": "   " }),
        json!({ "url": null }),
        json!({}),
        json!({ "url": "https://example.com", "foo": 1 }),
    ] {
        let res = open_tool.invoke(&obj(bad.clone()), &ctx).await;
        assert!(res.is_error, "browser_open must reject {bad}, got: {}", res.text);
    }
    assert!(
        backend.new_tab_calls.lock().unwrap().is_empty(),
        "rejected browser_open calls must never hit backend"
    );

    let ok = open_tool
        .invoke(&obj(json!({ "url": "  https://example.com/path?q=1  ", "new_tab": true })), &ctx)
        .await;
    assert!(!ok.is_error, "browser_open must accept valid https url: {}", ok.text);
    assert_eq!(
        backend.new_tab_calls.lock().unwrap().as_slice(),
        &[(Some("https://example.com/path?q=1".to_string()), None)]
    );
}
