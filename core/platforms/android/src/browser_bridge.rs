//! Android WebView 浏览器桥接适配器（`mio-platform-android`）：
//! 将 `BrowserBackend` 全量操作（含隔离世界 `observe` / `read` / `wait` / `act`、原生 `MotionEvent` `touch`、
//! 与宿主缓存直用截图）经 `AndroidBridgeDispatcher` 委托给 Kotlin `AndroidBrowserHostBridge`。

use crate::{call_bridge, call_bridge_sync, AndroidBridgeDispatcher};
use async_trait::async_trait;
use base64::Engine;
use mio_tools::{
    BrowserBackend, BrowserScreenshotCapture, BrowserSessionStatus, BrowserTabInfo,
};
use serde_json::{json, Map, Value};
use std::path::PathBuf;
use std::sync::Arc;

/// 校验 Android WebView 浏览器入口 URL：仅允许 `http://`、`https://`、`about:blank`（及在 `allow_empty=true` 时允许空字符串），
/// 严禁 `file://`、`content://`、`javascript:`、`intent://`、`data:` 与控制字符穿透到 JNI。
pub(crate) fn validate_android_browser_url(
    url: &str,
    allow_empty: bool,
) -> Result<String, String> {
    if url.chars().any(char::is_control) {
        return Err("url 格式无效：不能包含控制字符".to_string());
    }
    let trimmed = url.trim();
    if trimmed.is_empty() {
        if allow_empty {
            return Ok(String::new());
        }
        return Err("url 不能为空".to_string());
    }
    if trimmed.eq_ignore_ascii_case("about:blank") {
        return Ok("about:blank".to_string());
    }
    mio_tools::validate_http_url(trimmed, "url")
}

fn validate_optional_android_url(url: Option<&str>) -> Result<Option<String>, String> {
    let Some(raw) = url else {
        return Ok(None);
    };
    let validated = validate_android_browser_url(raw, true)?;
    if validated.is_empty() {
        Ok(None)
    } else {
        Ok(Some(validated))
    }
}

pub struct AndroidBrowserBridge {
    dispatcher: Arc<dyn AndroidBridgeDispatcher>,
}

impl AndroidBrowserBridge {
    pub fn new(dispatcher: Arc<dyn AndroidBridgeDispatcher>) -> Self {
        Self { dispatcher }
    }
}

#[async_trait]
impl BrowserBackend for AndroidBrowserBridge {
    fn is_available(&self) -> bool {
        call_bridge_sync::<bool>(self.dispatcher.as_ref(), "browser", "available", "{}")
            .unwrap_or(false)
    }

    fn backend_name(&self) -> &str {
        "android-webview"
    }

    async fn session_status(&self) -> Result<BrowserSessionStatus, String> {
        call_bridge(&self.dispatcher, "browser", "status", json!({})).await
    }

    async fn start_session(
        &self,
        url: Option<&str>,
        desktop: Option<bool>,
        reveal: bool,
    ) -> Result<BrowserTabInfo, String> {
        let checked_url = validate_optional_android_url(url)?;
        call_bridge(
            &self.dispatcher,
            "browser",
            "start",
            json!({ "url": checked_url, "desktop": desktop, "reveal": reveal }),
        )
        .await
    }

    async fn close_session(&self) -> Result<String, String> {
        call_bridge(&self.dispatcher, "browser", "close_session", json!({})).await
    }

    async fn open(&self, url: &str) -> Result<BrowserTabInfo, String> {
        self.open_with_options(url, None).await
    }

    async fn open_with_options(
        &self,
        url: &str,
        desktop: Option<bool>,
    ) -> Result<BrowserTabInfo, String> {
        let checked_url = validate_android_browser_url(url, true)?;
        call_bridge(
            &self.dispatcher,
            "browser",
            "open",
            json!({ "url": checked_url, "desktop": desktop }),
        )
        .await
    }

    async fn new_tab(
        &self,
        url: Option<&str>,
        desktop: Option<bool>,
    ) -> Result<BrowserTabInfo, String> {
        let checked_url = validate_optional_android_url(url)?;
        call_bridge(
            &self.dispatcher,
            "browser",
            "new_tab",
            json!({ "url": checked_url, "desktop": desktop }),
        )
        .await
    }

    async fn navigate(&self, tab_id: Option<&str>, url: &str) -> Result<BrowserTabInfo, String> {
        self.navigate_with_options(tab_id, url, None).await
    }

    async fn navigate_with_options(
        &self,
        tab_id: Option<&str>,
        url: &str,
        desktop: Option<bool>,
    ) -> Result<BrowserTabInfo, String> {
        let checked_url = validate_android_browser_url(url, false)?;
        call_bridge(
            &self.dispatcher,
            "browser",
            "navigate",
            json!({ "tabId": tab_id, "url": checked_url, "desktop": desktop }),
        )
        .await
    }

    async fn snapshot(&self, tab_id: Option<&str>) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "browser",
            "snapshot",
            json!({ "tabId": tab_id }),
        )
        .await
    }

    async fn click(&self, tab_id: Option<&str>, selector: &str) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "browser",
            "click",
            json!({ "tabId": tab_id, "selector": selector }),
        )
        .await
    }

    async fn type_text(
        &self,
        tab_id: Option<&str>,
        selector: &str,
        text: &str,
    ) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "browser",
            "type_text",
            json!({ "tabId": tab_id, "selector": selector, "text": text }),
        )
        .await
    }

    async fn scroll(&self, tab_id: Option<&str>, delta_y: i32) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "browser",
            "scroll",
            json!({ "tabId": tab_id, "deltaY": delta_y }),
        )
        .await
    }

    async fn eval_js(&self, tab_id: Option<&str>, script: &str) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "browser",
            "eval_js",
            json!({ "tabId": tab_id, "script": script }),
        )
        .await
    }

    async fn handoff(&self, reason: &str, kind: &str) -> Result<Value, String> {
        call_bridge(
            &self.dispatcher,
            "browser",
            "handoff",
            json!({ "reason": reason, "kind": kind }),
        )
        .await
    }

    fn supports_native_screenshot_overlay(&self) -> bool {
        true
    }

    async fn screenshot(&self, tab_id: Option<&str>) -> Result<Vec<u8>, String> {
        let cap = self
            .screenshot_captured_to_file(tab_id, false, false, None)
            .await?;
        Ok(cap.bytes)
    }

    async fn screenshot_with_options(
        &self,
        tab_id: Option<&str>,
        quality: Option<u8>,
    ) -> Result<(Vec<u8>, &'static str), String> {
        let cap = self
            .screenshot_captured_to_file(tab_id, false, false, quality)
            .await?;
        Ok((cap.bytes, cap.ext))
    }

    async fn screenshot_captured(
        &self,
        tab_id: Option<&str>,
        grid: bool,
        numbers: bool,
        quality: Option<u8>,
    ) -> Result<(Vec<u8>, &'static str), String> {
        let cap = self
            .screenshot_captured_to_file(tab_id, grid, numbers, quality)
            .await?;
        Ok((cap.bytes, cap.ext))
    }

    async fn screenshot_captured_to_file(
        &self,
        tab_id: Option<&str>,
        grid: bool,
        numbers: bool,
        quality: Option<u8>,
    ) -> Result<BrowserScreenshotCapture, String> {
        let val: Value = call_bridge(
            &self.dispatcher,
            "browser",
            "screenshot",
            json!({
                "tabId": tab_id,
                "grid": grid,
                "numbers": numbers,
                "quality": quality,
            }),
        )
        .await?;
        let (b64, hint_ext, cached_path) = if let Some(s) = val.as_str() {
            (s.to_string(), None, None)
        } else {
            let b64 = val
                .get("base64")
                .and_then(Value::as_str)
                .ok_or_else(|| "Android browser screenshot missing base64 field".to_string())?
                .to_string();
            let ext = val.get("ext").and_then(Value::as_str).map(str::to_string);
            let path = val
                .get("path")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(PathBuf::from);
            (b64, ext, path)
        };
        let bytes = base64::engine::general_purpose::STANDARD
            .decode(b64.trim())
            .map_err(|e| format!("Android browser screenshot base64 decode failed: {e}"))?;
        let ext: &'static str = if bytes.len() >= 3 && bytes[0] == 0xFF && bytes[1] == 0xD8 {
            "jpg"
        } else if bytes.len() >= 8 && &bytes[0..8] == b"\x89PNG\r\n\x1a\n" {
            "png"
        } else if hint_ext
            .as_deref()
            .is_some_and(|e| e.eq_ignore_ascii_case("jpg") || e.eq_ignore_ascii_case("jpeg"))
        {
            "jpg"
        } else {
            "png"
        };
        Ok(BrowserScreenshotCapture {
            bytes,
            ext,
            cached_path,
        })
    }

    async fn native_observe(
        &self,
        tab_id: Option<&str>,
        args: &Map<String, Value>,
    ) -> Option<Result<String, String>> {
        let mut payload = args.clone();
        if let Some(tid) = tab_id {
            payload.insert("tabId".into(), json!(tid));
        }
        Some(call_bridge(&self.dispatcher, "browser", "observe", Value::Object(payload)).await)
    }

    async fn native_read(
        &self,
        tab_id: Option<&str>,
        args: &Map<String, Value>,
    ) -> Option<Result<String, String>> {
        let mut payload = args.clone();
        if let Some(tid) = tab_id {
            payload.insert("tabId".into(), json!(tid));
        }
        Some(call_bridge(&self.dispatcher, "browser", "read", Value::Object(payload)).await)
    }

    async fn native_wait(
        &self,
        tab_id: Option<&str>,
        condition: &str,
        value: Option<&str>,
        timeout_ms: u64,
    ) -> Option<Result<String, String>> {
        Some(
            call_bridge(
                &self.dispatcher,
                "browser",
                "wait",
                json!({
                    "tabId": tab_id,
                    "condition": condition,
                    "value": value,
                    "timeoutMs": timeout_ms,
                }),
            )
            .await,
        )
    }

    async fn native_act(
        &self,
        tab_id: Option<&str>,
        args: &Map<String, Value>,
    ) -> Option<Result<String, String>> {
        let mut payload = args.clone();
        if let Some(tid) = tab_id {
            payload.insert("tabId".into(), json!(tid));
        }
        Some(call_bridge(&self.dispatcher, "browser", "act", Value::Object(payload)).await)
    }

    async fn native_touch(
        &self,
        tab_id: Option<&str>,
        args: &Map<String, Value>,
    ) -> Option<Result<String, String>> {
        let mut payload = args.clone();
        if let Some(tid) = tab_id {
            payload.insert("tabId".into(), json!(tid));
        }
        Some(call_bridge(&self.dispatcher, "browser", "touch", Value::Object(payload)).await)
    }

    async fn list_cookies(
        &self,
        tab_id: Option<&str>,
        domain: Option<&str>,
    ) -> Result<String, String> {
        let v: Value = call_bridge(
            &self.dispatcher,
            "browser",
            "cookies",
            json!({ "tabId": tab_id, "action": "list", "domain": domain }),
        )
        .await?;
        Ok(serde_json::to_string_pretty(&v).unwrap_or_else(|_| v.to_string()))
    }

    async fn clear_cookies(
        &self,
        tab_id: Option<&str>,
        domain: Option<&str>,
    ) -> Result<String, String> {
        let v: Value = call_bridge(
            &self.dispatcher,
            "browser",
            "cookies",
            json!({ "tabId": tab_id, "action": "clear_domain", "domain": domain }),
        )
        .await?;
        Ok(serde_json::to_string_pretty(&v).unwrap_or_else(|_| v.to_string()))
    }

    async fn activate_tab(&self, tab_id: &str) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "browser",
            "activate_tab",
            json!({ "tabId": tab_id }),
        )
        .await
    }

    async fn list_tabs(&self) -> Result<Vec<BrowserTabInfo>, String> {
        call_bridge(&self.dispatcher, "browser", "list_tabs", json!({})).await
    }

    async fn back(&self, tab_id: Option<&str>) -> Result<String, String> {
        call_bridge(&self.dispatcher, "browser", "back", json!({ "tabId": tab_id })).await
    }

    async fn close(&self, tab_id: Option<&str>) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "browser",
            "close",
            json!({ "tabId": tab_id }),
        )
        .await
    }

    async fn wait(&self, ms: u64) -> Result<String, String> {
        tokio::time::sleep(std::time::Duration::from_millis(ms.min(15_000))).await;
        Ok(format!("已等待 {ms}ms"))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicUsize, Ordering};

    struct CountingHost(AtomicUsize);
    impl AndroidBridgeDispatcher for CountingHost {
        fn call(&self, _domain: &str, _op: &str, _payload_json: &str) -> Result<String, String> {
            self.0.fetch_add(1, Ordering::SeqCst);
            Ok(json!({
                "ok": true,
                "data": { "tabId": "t1", "title": "", "url": "about:blank", "active": true }
            })
            .to_string())
        }
    }

    #[tokio::test]
    async fn browser_bridge_rejects_dangerous_urls_before_jni_dispatch() {
        let host = Arc::new(CountingHost(AtomicUsize::new(0)));
        let bridge = AndroidBrowserBridge::new(host.clone());

        for bad in [
            "file:///data/user/0/com.mine.mio/databases/mio.db",
            "javascript:alert(1)",
            "content://com.android.contacts/data",
            "intent://scan/#Intent;scheme=zxing;end",
            "data:text/html,<script>alert(1)</script>",
            "https://example.com/\0evil",
            "https://example.com/\nevil",
        ] {
            assert!(bridge.open(bad).await.is_err(), "open must reject {bad:?}");
            assert!(
                bridge.navigate(None, bad).await.is_err(),
                "navigate must reject {bad:?}"
            );
            assert!(
                bridge.new_tab(Some(bad), None).await.is_err(),
                "new_tab must reject {bad:?}"
            );
            assert!(
                bridge.start_session(Some(bad), None, false).await.is_err(),
                "start_session must reject {bad:?}"
            );
        }
        assert!(
            bridge.navigate(None, "   ").await.is_err(),
            "navigate must reject empty url"
        );
        assert_eq!(
            host.0.load(Ordering::SeqCst),
            0,
            "rejected URLs must never reach JNI dispatcher"
        );

        // 正例：http(s) / about:blank / 空字符串（open/new_tab/start_session）均正常放行
        assert!(bridge.open("https://mio.dev").await.is_ok());
        assert!(bridge.open("about:blank").await.is_ok());
        assert!(bridge.open("").await.is_ok());
        assert!(bridge.navigate(None, "http://127.0.0.1:8080/health").await.is_ok());
        assert!(bridge.navigate(None, "about:blank").await.is_ok());
        assert!(bridge.start_session(None, None, false).await.is_ok());
        assert_eq!(host.0.load(Ordering::SeqCst), 6);
    }
}
