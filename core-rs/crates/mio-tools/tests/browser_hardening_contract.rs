//! Wave 2D [P0-2] + [P2-1] + [P2-2] 浏览器工具安全边界、脏入参四件套、叠层清理与超时透传契约测试。

use async_trait::async_trait;
use mio_model::{SandboxMode, ToolAccess};
use mio_tools::browser_helpers::SCREENSHOT_OVERLAY_REMOVE_JS;
use mio_tools::{
    register_browser_tools, BrowserBackend, BrowserScreenshotCapture, BrowserTabInfo,
    PrivilegedDirEntry, PrivilegedFileBackend, ToolCallContext, ToolRegistry,
};
use serde_json::{json, Map, Value};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio_util::sync::CancellationToken;

struct HardeningBrowser {
    eval_scripts: Mutex<Vec<String>>,
    eval_timeout_calls: Mutex<Vec<u64>>,
    shot_err: Option<String>,
    shot_delay_ms: u64,
    fail_list_tabs: bool,
    fail_close: bool,
}

impl HardeningBrowser {
    fn new() -> Self {
        Self {
            eval_scripts: Mutex::new(Vec::new()),
            eval_timeout_calls: Mutex::new(Vec::new()),
            shot_err: None,
            shot_delay_ms: 0,
            fail_list_tabs: false,
            fail_close: false,
        }
    }
}

#[async_trait]
impl BrowserBackend for HardeningBrowser {
    fn is_available(&self) -> bool {
        true
    }
    fn backend_name(&self) -> &str {
        "hardening-mock"
    }
    fn supports_native_screenshot_overlay(&self) -> bool {
        false
    }
    async fn open(&self, url: &str) -> Result<BrowserTabInfo, String> {
        Ok(BrowserTabInfo {
            tab_id: "t1".into(),
            title: "t".into(),
            url: url.into(),
            active: true,
        })
    }
    async fn navigate(&self, _: Option<&str>, url: &str) -> Result<BrowserTabInfo, String> {
        self.open(url).await
    }
    async fn snapshot(&self, _: Option<&str>) -> Result<String, String> {
        Ok("<p>hello</p>".into())
    }
    async fn click(&self, _: Option<&str>, sel: &str) -> Result<String, String> {
        Ok(format!("clicked:{sel}"))
    }
    async fn type_text(&self, _: Option<&str>, sel: &str, txt: &str) -> Result<String, String> {
        Ok(format!("typed:{sel}:{txt}"))
    }
    async fn scroll(&self, _: Option<&str>, dy: i32) -> Result<String, String> {
        Ok(format!("scrolled:{dy}"))
    }
    async fn eval_js(&self, _: Option<&str>, script: &str) -> Result<String, String> {
        self.eval_scripts.lock().unwrap().push(script.to_string());
        if script.contains("outerHTML") {
            return Ok("<h1>Body</h1>".into());
        }
        Ok(r#"{"ok":true,"message":"ok"}"#.into())
    }
    async fn eval_js_with_timeout(
        &self,
        tab_id: Option<&str>,
        script: &str,
        timeout_ms: u64,
    ) -> Result<String, String> {
        self.eval_timeout_calls.lock().unwrap().push(timeout_ms);
        self.eval_js(tab_id, script).await
    }
    async fn screenshot(&self, _: Option<&str>) -> Result<Vec<u8>, String> {
        if self.shot_delay_ms > 0 {
            tokio::time::sleep(Duration::from_millis(self.shot_delay_ms)).await;
        }
        if let Some(ref e) = self.shot_err {
            return Err(e.clone());
        }
        Ok(vec![0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2])
    }
    async fn screenshot_captured_to_file(
        &self,
        tab_id: Option<&str>,
        _: bool,
        _: bool,
        _: Option<u8>,
    ) -> Result<BrowserScreenshotCapture, String> {
        let bytes = self.screenshot(tab_id).await?;
        Ok(BrowserScreenshotCapture {
            bytes,
            ext: "png",
            cached_path: None,
        })
    }
    async fn list_tabs(&self) -> Result<Vec<BrowserTabInfo>, String> {
        if self.fail_list_tabs {
            return Err("cdp list_tabs disconnected".into());
        }
        Ok(vec![BrowserTabInfo {
            tab_id: "tab-1".into(),
            title: "One".into(),
            url: "https://example.com".into(),
            active: true,
        }])
    }
    async fn back(&self, _: Option<&str>) -> Result<String, String> {
        Ok("back".into())
    }
    async fn close(&self, tab_id: Option<&str>) -> Result<String, String> {
        if self.fail_close {
            return Err(format!("failed closing {:?}", tab_id));
        }
        Ok("closed".into())
    }
    async fn wait(&self, _: u64) -> Result<String, String> {
        Ok("waited".into())
    }
}

struct SpyPrivFs {
    write_calls: AtomicUsize,
}

#[async_trait]
impl PrivilegedFileBackend for SpyPrivFs {
    fn is_active(&self) -> bool {
        true
    }
    async fn list_dir(&self, _: &str, _: usize) -> Result<Vec<PrivilegedDirEntry>, String> {
        Ok(vec![])
    }
    async fn read_bytes(&self, _: &str, _: usize) -> Result<(Vec<u8>, u64), String> {
        Ok((vec![], 0))
    }
    async fn write_bytes(&self, _: &str, _: &[u8]) -> Result<(), String> {
        self.write_calls.fetch_add(1, Ordering::SeqCst);
        Ok(())
    }
    async fn delete_path(&self, _: &str) -> Result<(), String> {
        Ok(())
    }
    async fn move_path(&self, _: &str, _: &str) -> Result<(), String> {
        Ok(())
    }
}

fn obj(v: Value) -> Map<String, Value> {
    v.as_object().cloned().unwrap()
}

#[tokio::test]
async fn browser_screenshot_blocks_privileged_and_absolute_writes_and_keeps_workspace_clean() {
    let ws = std::env::temp_dir().join(format!("mio-shot-sec-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&ws).unwrap();

    let priv_fs = Arc::new(SpyPrivFs {
        write_calls: AtomicUsize::new(0),
    });
    let backend = Arc::new(HardeningBrowser::new());
    let mut reg = ToolRegistry::new();
    register_browser_tools(&mut reg, backend);
    let shot = reg.get("browser_screenshot").unwrap();
    assert_eq!(shot.access(), ToolAccess::Read);

    let ctx = ToolCallContext {
        workspace_root: ws.clone(),
        sandbox_mode: SandboxMode::Off,
        privileged_files: Some(priv_fs.clone()),
        ..ToolCallContext::default()
    };

    // 反例：即使配置了 active_privileged + SandboxMode::Off，绝不允许通过 Read 工具写绝对路径或越界路径
    for bad in [
        json!({ "save_path": "/etc/pwn.png" }),
        json!({ "save_path": "/data/local/tmp/pwn.png" }),
        json!({ "save_path": "C:\\Windows\\Temp\\pwn.png" }),
        json!({ "save_path": "../../escape.png" }),
        json!({ "save_path": 12345 }),
        json!({ "quality": -5 }),
        json!({ "quality": 101 }),
        json!({ "quality": 12.5 }),
        json!({ "quality": "high" }),
    ] {
        let res = shot.invoke(&obj(bad.clone()), &ctx).await;
        assert!(res.is_error, "must reject {bad}, got: {}", res.text);
    }
    assert_eq!(
        priv_fs.write_calls.load(Ordering::SeqCst),
        0,
        "browser_screenshot MUST NEVER invoke PrivilegedFileBackend::write_bytes"
    );

    // 正例：无 save_path 且无 cached_path 时落入系统临时目录，绝不污染 workspace_root/.mio-tmp
    let ephem = shot.invoke(&obj(json!({ "quality": 0 })), &ctx).await;
    assert!(!ephem.is_error, "{}", ephem.text);
    assert_eq!(ephem.model_images.len(), 1);
    let shot_file = std::path::PathBuf::from(&ephem.model_images[0]);
    assert!(shot_file.is_file());
    assert!(
        !ws.join(".mio-tmp").exists(),
        "ephemeral screenshot MUST NOT mutate workspace_root/.mio-tmp"
    );
    let _ = std::fs::remove_file(&shot_file);
    let _ = std::fs::remove_dir_all(&ws);
}

#[tokio::test]
async fn browser_screenshot_always_cleans_overlay_on_error_and_cancel() {
    // 1. 截图后端报错时必须清理 #__mio_shot_overlay__
    let mut b_err = HardeningBrowser::new();
    b_err.shot_err = Some("cdp capture failed".into());
    let b_err = Arc::new(b_err);
    let mut reg_err = ToolRegistry::new();
    register_browser_tools(&mut reg_err, b_err.clone());
    let res = reg_err
        .get("browser_screenshot")
        .unwrap()
        .invoke(&obj(json!({ "grid": true, "numbers": true })), &ToolCallContext::default())
        .await;
    assert!(res.is_error);
    let scripts_err = b_err.eval_scripts.lock().unwrap().clone();
    assert!(
        scripts_err.iter().any(|s| s == SCREENSHOT_OVERLAY_REMOVE_JS),
        "overlay cleanup JS must run on screenshot error: {scripts_err:?}"
    );

    // 2. 截图中途被取消时同样必须清理 #__mio_shot_overlay__
    let mut b_slow = HardeningBrowser::new();
    b_slow.shot_delay_ms = 5_000;
    let b_slow = Arc::new(b_slow);
    let mut reg_slow = ToolRegistry::new();
    register_browser_tools(&mut reg_slow, b_slow.clone());
    let cancel = CancellationToken::new();
    let cancel_bg = cancel.clone();
    tokio::spawn(async move {
        tokio::time::sleep(Duration::from_millis(60)).await;
        cancel_bg.cancel();
    });
    let ctx = ToolCallContext {
        cancel,
        ..ToolCallContext::default()
    };
    let res_cancel = reg_slow
        .get("browser_screenshot")
        .unwrap()
        .invoke(&obj(json!({ "grid": true })), &ctx)
        .await;
    assert!(res_cancel.is_error);
    let scripts_cancel = b_slow.eval_scripts.lock().unwrap().clone();
    assert!(
        scripts_cancel.iter().any(|s| s == SCREENSHOT_OVERLAY_REMOVE_JS),
        "overlay cleanup JS must run on screenshot cancellation: {scripts_cancel:?}"
    );
}

#[tokio::test]
async fn browser_tools_reject_dirty_inputs_dead_shims_and_propagate_tab_errors() {
    let backend = Arc::new(HardeningBrowser::new());
    let mut reg = ToolRegistry::new();
    register_browser_tools(&mut reg, backend.clone());
    let ctx = ToolCallContext::default();

    // 1. browser_touch：缺失/null/非整数/越界坐标必须拒绝（绝不静默默认到 500,500）
    let touch = reg.get("browser_touch").unwrap();
    for bad in [
        json!({ "action": "tap" }),
        json!({ "action": "tap", "x": 100 }),
        json!({ "action": "tap", "x": null, "y": 200 }),
        json!({ "action": "tap", "x": "500", "y": 500 }),
        json!({ "action": "tap", "x": -1, "y": 500 }),
        json!({ "action": "tap", "x": 1001, "y": 500 }),
        json!({ "action": "long_press" }),
        json!({ "action": "long_press", "x": 200, "y": null }),
        json!({ "action": "swipe", "from_x": 100, "from_y": 200 }),
        json!({ "action": "swipe", "from_x": 100, "from_y": 200, "to_x": null, "to_y": 300 }),
    ] {
        let r = touch.invoke(&obj(bad.clone()), &ctx).await;
        assert!(r.is_error, "browser_touch must reject {bad}, got: {}", r.text);
    }
    let touch_ok = touch
        .invoke(&obj(json!({ "action": "swipe", "from_x": 100, "from_y": 700, "to_x": 100, "to_y": 200 })), &ctx)
        .await;
    assert!(!touch_ok.is_error, "{}", touch_ok.text);

    // 2. browser_eval：移除死 script 兼容垫片，合法调用透传 eval_js_with_timeout
    let eval = reg.get("browser_eval").unwrap();
    assert!(
        eval.invoke(&obj(json!({ "script": "1+1" })), &ctx).await.is_error,
        "dead 'script' shim must be rejected"
    );
    assert!(
        eval.invoke(&obj(json!({ "expression": "1+1", "timeout_ms": -1 })), &ctx)
            .await
            .is_error
    );
    let eval_ok = eval
        .invoke(&obj(json!({ "expression": "1+1", "timeout_ms": 2500 })), &ctx)
        .await;
    assert!(!eval_ok.is_error, "{}", eval_ok.text);
    assert_eq!(backend.eval_timeout_calls.lock().unwrap().as_slice(), &[2500]);

    // 3. browser_act：移除死 selector 垫片、拒非法 direction、拒空 press_key value
    let act = reg.get("browser_act").unwrap();
    for bad in [
        json!({ "action": "click", "selector": "#btn" }),
        json!({ "action": "scroll", "direction": "sideways" }),
        json!({ "action": "scroll", "direction": 123 }),
        json!({ "action": "press_key" }),
        json!({ "action": "press_key", "value": "" }),
        json!({ "action": "press_key", "value": "   " }),
        json!({ "action": "press_key", "value": null }),
    ] {
        let r = act.invoke(&obj(bad.clone()), &ctx).await;
        assert!(r.is_error, "browser_act must reject {bad}, got: {}", r.text);
    }
    assert!(
        !act.invoke(&obj(json!({ "action": "scroll", "direction": "up" })), &ctx)
            .await
            .is_error
    );
    assert!(
        !act.invoke(&obj(json!({ "action": "press_key", "value": "Enter" })), &ctx)
            .await
            .is_error
    );

    // 4. browser_handoff / browser_observe / browser_read 严格拒非法枚举与负/非整数 max_chars
    let handoff = reg.get("browser_handoff").unwrap();
    assert!(
        handoff
            .invoke(&obj(json!({ "reason": "need login", "kind": "bogus" })), &ctx)
            .await
            .is_error
    );
    assert!(
        !handoff
            .invoke(&obj(json!({ "reason": "need captcha", "kind": "captcha" })), &ctx)
            .await
            .is_error
    );

    let observe = reg.get("browser_observe").unwrap();
    assert!(
        observe
            .invoke(&obj(json!({ "kind": "invalid_kind" })), &ctx)
            .await
            .is_error
    );
    assert!(
        observe
            .invoke(&obj(json!({ "scope": "everywhere" })), &ctx)
            .await
            .is_error
    );

    let read = reg.get("browser_read").unwrap();
    for bad in [
        json!({ "format": "xml" }),
        json!({ "max_chars": -10 }),
        json!({ "max_chars": 12.5 }),
        json!({ "max_chars": "500" }),
    ] {
        let r = read.invoke(&obj(bad.clone()), &ctx).await;
        assert!(r.is_error, "browser_read must reject {bad}, got: {}", r.text);
    }
    assert!(
        !read
            .invoke(&obj(json!({ "format": "text", "max_chars": 0 })), &ctx)
            .await
            .is_error
    );

    // 5. list_tabs 与 close 错误必须如实向上传播（绝不 unwrap_or_default / let _ = 吞错）
    let mut b_list_err = HardeningBrowser::new();
    b_list_err.fail_list_tabs = true;
    let b_list_err = Arc::new(b_list_err);
    assert!(b_list_err.session_status().await.is_err());
    assert!(b_list_err.close_session().await.is_err());
    let mut reg_le = ToolRegistry::new();
    register_browser_tools(&mut reg_le, b_list_err);
    let close_all_err = reg_le
        .get("browser_tabs")
        .unwrap()
        .invoke(&obj(json!({ "action": "close", "tab_id": "all" })), &ctx)
        .await;
    assert!(
        close_all_err.is_error,
        "list_tabs error during close all must propagate"
    );

    let mut b_close_err = HardeningBrowser::new();
    b_close_err.fail_close = true;
    let b_close_err = Arc::new(b_close_err);
    assert!(b_close_err.close_session().await.is_err());
    let mut reg_ce = ToolRegistry::new();
    register_browser_tools(&mut reg_ce, b_close_err);
    let close_one_err = reg_ce
        .get("browser_tabs")
        .unwrap()
        .invoke(&obj(json!({ "action": "close", "tab_id": "all" })), &ctx)
        .await;
    assert!(
        close_one_err.is_error,
        "per-tab close error during close all must propagate"
    );
}
