//! 桌面端无头/可见浏览器插头：基于 `tokio-tungstenite` 直连 Chrome/Edge/Chromium DevTools Protocol（CDP JSON-RPC）。
//! - 零重型驱动依赖，持久化 `<data_dir>/browser_profile` 保留登录态与 Cookie；
//! - 支持无头静默运行与 `reveal=true` 弹出真实可见窗口、桌面/移动版 UA 与视口切换；
//! - 也支持通过 `CdpBrowserBackend::with_debug_url(http_url)` 直接挂载既有 CDP 调试端（便于外部托管或自动化测试）。

use crate::cdp_ops::{
    apply_emulation_on_stream, build_cdp_http_client, filter_cookies_for_delete, format_cdp_cookies,
    rpc_on_stream, targets_to_tabs, CdpWsStream, MOBILE_UA,
};
use crate::cdp_process::{
    detect_chrome_binary, spawn_chrome_cdp, CdpLaunchConfig, CdpProcessHandle,
};
use async_trait::async_trait;
use base64::Engine;
use mio_tools::{BrowserBackend, BrowserSessionStatus, BrowserTabInfo};
use serde_json::{json, Value};
use std::path::{Path, PathBuf};
use std::sync::atomic::AtomicU64;
use std::sync::Arc;
use std::time::{Duration, Instant};
use tokio::sync::Mutex;

struct CachedTabWs {
    tab_id: String,
    ws_url: String,
    stream: CdpWsStream,
}

struct BrowserProcState {
    proc: Option<CdpProcessHandle>,
    active_tab_id: Option<String>,
    desktop_mode: bool,
}

pub struct CdpBrowserBackend {
    chrome_path: Option<PathBuf>,
    has_external_url: bool,
    profile_dir: PathBuf,
    http: reqwest::Client,
    state: Arc<Mutex<BrowserProcState>>,
    ws_cache: Arc<Mutex<Option<CachedTabWs>>>,
    rpc_id: AtomicU64,
}

impl CdpBrowserBackend {
    /// 自动探测本机 Chrome / Edge / Chromium 二进制，并将持久配置落入 `<data_dir>/browser_profile`。
    pub fn auto_detect_with_profile_dir(profile_dir: impl Into<PathBuf>) -> Self {
        Self {
            chrome_path: detect_chrome_binary(),
            has_external_url: false,
            profile_dir: profile_dir.into(),
            http: build_cdp_http_client(),
            state: Arc::new(Mutex::new(BrowserProcState {
                proc: None,
                active_tab_id: None,
                desktop_mode: true,
            })),
            ws_cache: Arc::new(Mutex::new(None)),
            rpc_id: AtomicU64::new(1),
        }
    }

    /// 自动探测本机浏览器（无显式 `data_dir` 时的兼容入口，回落可执行文件同级或临时目录）。
    pub fn auto_detect() -> Self {
        let fallback = std::env::current_exe()
            .ok()
            .and_then(|p| p.parent().map(|d| d.join("browser_profile")))
            .unwrap_or_else(|| std::env::temp_dir().join("mio-browser-profile"));
        Self::auto_detect_with_profile_dir(fallback)
    }

    /// 挂载到既有的 CDP HTTP 调试地址（如 `http://127.0.0.1:9222`）。
    pub fn with_debug_url(debug_base_url: impl Into<String>) -> Self {
        Self {
            chrome_path: None,
            has_external_url: true,
            profile_dir: PathBuf::new(),
            http: build_cdp_http_client(),
            state: Arc::new(Mutex::new(BrowserProcState {
                proc: Some(CdpProcessHandle::external(debug_base_url)),
                active_tab_id: None,
                desktop_mode: true,
            })),
            ws_cache: Arc::new(Mutex::new(None)),
            rpc_id: AtomicU64::new(1),
        }
    }

    pub fn profile_dir(&self) -> &Path {
        &self.profile_dir
    }

    async fn ensure_debug_url(&self, want_visible: Option<bool>) -> Result<String, String> {
        let mut st = self.state.lock().await;
        if let Some(proc) = st.proc.as_mut() {
            if !proc.is_alive() {
                st.proc = None;
                st.active_tab_id = None;
                *self.ws_cache.lock().await = None;
            } else if want_visible == Some(true) && !proc.visible && proc.is_managed() {
                // 从无头模式按需切换至可见窗口（复用同一份 browser_profile 保留 Cookie）
                *self.ws_cache.lock().await = None;
                proc.shutdown().await;
                st.proc = None;
                st.active_tab_id = None;
            } else {
                return Ok(proc.debug_base_url.clone());
            }
        }

        let Some(bin) = &self.chrome_path else {
            return Err("当前宿主机未检测到 Chrome / Edge / Chromium 浏览器。".into());
        };
        let cfg = CdpLaunchConfig {
            binary: bin.clone(),
            profile_dir: self.profile_dir.clone(),
            visible: want_visible.unwrap_or(false),
        };
        let handle = spawn_chrome_cdp(&cfg, &self.http).await?;
        let base = handle.debug_base_url.clone();
        st.proc = Some(handle);
        Ok(base)
    }

    async fn fetch_targets_from_base(&self, base: &str) -> Result<Vec<Value>, String> {
        let resp = self
            .http
            .get(format!("{base}/json/list"))
            .send()
            .await
            .map_err(|e| format!("查询 CDP 标签页失败：{e}"))?;
        let arr: Vec<Value> = resp
            .json()
            .await
            .map_err(|e| format!("解析 CDP 标签页列表失败：{e}"))?;
        Ok(arr
            .into_iter()
            .filter(|t| t["type"].as_str().unwrap_or("page") == "page")
            .collect())
    }

    async fn fetch_raw_targets(&self) -> Result<Vec<Value>, String> {
        let base = self.ensure_debug_url(None).await?;
        self.fetch_targets_from_base(&base).await
    }

    async fn resolve_ws_url(&self, tab_id: Option<&str>) -> Result<(String, String), String> {
        let targets = self.fetch_raw_targets().await?;
        if targets.is_empty() {
            let opened = self.open("about:blank").await?;
            return self.resolve_ws_url_inner(Some(&opened.tab_id)).await;
        }
        let picked = match tab_id {
            Some(explicit_id) => targets
                .iter()
                .find(|t| t["id"].as_str() == Some(explicit_id))
                .ok_or_else(|| format!("指定的标签页 '{explicit_id}' 不存在或已关闭。"))?,
            None => {
                let active = self.state.lock().await.active_tab_id.clone();
                active
                    .as_deref()
                    .and_then(|wid| targets.iter().find(|t| t["id"].as_str() == Some(wid)))
                    .or_else(|| targets.first())
                    .ok_or_else(|| "没有可用的浏览器标签页。".to_string())?
            }
        };
        let id = picked["id"].as_str().unwrap_or("").to_string();
        let ws = picked["webSocketDebuggerUrl"]
            .as_str()
            .ok_or_else(|| format!("标签页 {id} 缺少 webSocketDebuggerUrl"))?
            .to_string();
        self.state.lock().await.active_tab_id = Some(id.clone());
        Ok((id, ws))
    }

    async fn resolve_ws_url_inner(&self, tab_id: Option<&str>) -> Result<(String, String), String> {
        let targets = self.fetch_raw_targets().await?;
        let picked = tab_id
            .and_then(|wid| targets.iter().find(|t| t["id"].as_str() == Some(wid)))
            .or_else(|| targets.first())
            .ok_or_else(|| "没有可用的浏览器标签页。".to_string())?;
        let id = picked["id"].as_str().unwrap_or("").to_string();
        let ws = picked["webSocketDebuggerUrl"]
            .as_str()
            .ok_or_else(|| format!("标签页 {id} 缺少 webSocketDebuggerUrl"))?
            .to_string();
        Ok((id, ws))
    }

    async fn send_cdp(
        &self,
        tab_id: Option<&str>,
        method: &str,
        params: Value,
    ) -> Result<Value, String> {
        let (resolved_id, ws_url) = self.resolve_ws_url(tab_id).await?;
        let (desktop_mode, desktop_ua) = {
            let st = self.state.lock().await;
            (
                st.desktop_mode,
                st.proc.as_ref().and_then(|p| p.user_agent.clone()),
            )
        };

        let mut cache = self.ws_cache.lock().await;
        let need_reconnect = cache
            .as_ref()
            .is_none_or(|c| c.tab_id != resolved_id || c.ws_url != ws_url);
        if need_reconnect {
            if let Some(mut old) = cache.take() {
                let _ = old.stream.close(None).await;
            }
            let (mut stream, _) = tokio::time::timeout(
                Duration::from_secs(10),
                tokio_tungstenite::connect_async(&ws_url),
            )
            .await
            .map_err(|_| "连接 CDP WebSocket 超时".to_string())?
            .map_err(|e| format!("连接 CDP WebSocket 失败：{e}"))?;
            // 仅托管 Chrome 需要按当前模式恢复 UA/视口覆盖（外部 Mock 保持零多余 RPC）
            if desktop_ua.is_some() || !desktop_mode {
                apply_emulation_on_stream(&self.rpc_id, &mut stream, desktop_mode, desktop_ua.as_deref())
                    .await;
            }
            *cache = Some(CachedTabWs {
                tab_id: resolved_id.clone(),
                ws_url: ws_url.clone(),
                stream,
            });
        }

        let res = {
            let entry = cache.as_mut().expect("ws_cache populated");
            rpc_on_stream(&self.rpc_id, &mut entry.stream, method, params.clone()).await
        };
        if res.is_ok()
            || need_reconnect
            || res
                .as_ref()
                .is_err_and(|e| crate::cdp_ops::is_cdp_rpc_application_error(e))
        {
            return res;
        }

        // 已有长连接若因页面重载/断开失败，清理缓存并重连重试一次
        *cache = None;
        let (mut stream, _) = tokio::time::timeout(
            Duration::from_secs(10),
            tokio_tungstenite::connect_async(&ws_url),
        )
        .await
        .map_err(|_| "重连 CDP WebSocket 超时".to_string())?
        .map_err(|e| format!("重连 CDP WebSocket 失败：{e}"))?;
        if desktop_ua.is_some() || !desktop_mode {
            apply_emulation_on_stream(&self.rpc_id, &mut stream, desktop_mode, desktop_ua.as_deref())
                .await;
        }
        let retry_res = rpc_on_stream(&self.rpc_id, &mut stream, method, params).await;
        if retry_res.is_ok() {
            *cache = Some(CachedTabWs {
                tab_id: resolved_id,
                ws_url,
                stream,
            });
        }
        retry_res
    }

    async fn eval_string(&self, tab_id: Option<&str>, expr: &str) -> Result<String, String> {
        let res = self
            .send_cdp(
                tab_id,
                "Runtime.evaluate",
                json!({
                    "expression": expr,
                    "returnByValue": true,
                    "awaitPromise": true,
                }),
            )
            .await?;
        if let Some(exc) = res.get("exceptionDetails") {
            return Err(format!("页面脚本异常：{exc}"));
        }
        let val = res.pointer("/result/value").cloned().unwrap_or(Value::Null);
        match val {
            Value::String(s) => Ok(s),
            Value::Null => Ok("null".into()),
            other => Ok(other.to_string()),
        }
    }

    async fn apply_desktop_emulation(&self, tab_id: &str, desktop: bool) {
        let desktop_ua = {
            let mut st = self.state.lock().await;
            st.desktop_mode = desktop;
            st.proc.as_ref().and_then(|p| p.user_agent.clone())
        };
        if desktop {
            let _ = self.send_cdp(Some(tab_id), "Emulation.clearDeviceMetricsOverride", json!({})).await;
            if let Some(ua) = desktop_ua {
                let _ = self.send_cdp(Some(tab_id), "Emulation.setUserAgentOverride", json!({ "userAgent": ua })).await;
            }
        } else {
            let _ = self
                .send_cdp(
                    Some(tab_id),
                    "Emulation.setDeviceMetricsOverride",
                    json!({ "width": 390, "height": 844, "deviceScaleFactor": 2, "mobile": true }),
                )
                .await;
            let _ = self
                .send_cdp(Some(tab_id), "Emulation.setUserAgentOverride", json!({ "userAgent": MOBILE_UA }))
                .await;
        }
    }

    async fn wait_page_settled(&self, tab_id: &str) {
        let deadline = Instant::now() + Duration::from_secs(4);
        while Instant::now() < deadline {
            match self
                .eval_string(Some(tab_id), "document.readyState || ''")
                .await
            {
                Ok(state) if state == "loading" => {
                    tokio::time::sleep(Duration::from_millis(100)).await;
                }
                _ => break,
            }
        }
    }
}

#[async_trait]
impl BrowserBackend for CdpBrowserBackend {
    fn is_available(&self) -> bool {
        self.chrome_path.is_some() || self.has_external_url
    }

    fn backend_name(&self) -> &str {
        "cdp-desktop"
    }

    async fn session_status(&self) -> Result<BrowserSessionStatus, String> {
        let (base_opt, visible, desktop_mode, active) = {
            let mut st = self.state.lock().await;
            if let Some(proc) = st.proc.as_mut() {
                if !proc.is_alive() {
                    st.proc = None;
                    st.active_tab_id = None;
                }
            }
            (
                st.proc.as_ref().map(|p| p.debug_base_url.clone()),
                st.proc.as_ref().is_some_and(|p| p.visible),
                st.desktop_mode,
                st.active_tab_id.clone(),
            )
        };
        let Some(base) = base_opt else {
            return Ok(BrowserSessionStatus {
                running: false,
                visible: false,
                desktop_mode,
                backend: self.backend_name().to_string(),
                available: self.is_available(),
                tabs: Vec::new(),
            });
        };
        match self.fetch_targets_from_base(&base).await {
            Ok(ts) => Ok(BrowserSessionStatus {
                running: true,
                visible,
                desktop_mode,
                backend: self.backend_name().to_string(),
                available: self.is_available(),
                tabs: targets_to_tabs(ts, active.as_deref()),
            }),
            Err(_) => Ok(BrowserSessionStatus {
                running: false,
                visible: false,
                desktop_mode,
                backend: self.backend_name().to_string(),
                available: self.is_available(),
                tabs: Vec::new(),
            }),
        }
    }

    async fn start_session(
        &self,
        url: Option<&str>,
        desktop: Option<bool>,
        reveal: bool,
    ) -> Result<BrowserTabInfo, String> {
        let base = self.ensure_debug_url(Some(reveal)).await?;
        let targets = self.fetch_targets_from_base(&base).await?;
        let target_url = url.map(str::trim).filter(|s| !s.is_empty());

        if let Some(first) = targets.first() {
            let first_id = first["id"].as_str().unwrap_or("").to_string();
            let first_url = first["url"].as_str().unwrap_or("");
            if !first_id.is_empty() {
                self.state.lock().await.active_tab_id = Some(first_id.clone());
                if let Some(d) = desktop {
                    self.apply_desktop_emulation(&first_id, d).await;
                }
                if let Some(u) = target_url {
                    if !u.eq_ignore_ascii_case("about:blank") {
                        return self.navigate(Some(&first_id), u).await;
                    }
                }
                return Ok(BrowserTabInfo {
                    tab_id: first_id,
                    title: first["title"].as_str().unwrap_or("").to_string(),
                    url: first_url.to_string(),
                    active: true,
                });
            }
        }
        self.open_with_options(target_url.unwrap_or("about:blank"), desktop)
            .await
    }

    async fn close_session(&self) -> Result<String, String> {
        if let Some(mut cached) = self.ws_cache.lock().await.take() {
            let _ = cached.stream.close(None).await;
        }
        let proc = {
            let mut st = self.state.lock().await;
            st.active_tab_id = None;
            st.proc.take()
        };
        match proc {
            Some(mut handle) if handle.is_managed() => {
                handle.shutdown().await;
                Ok("已关闭浏览器实例并释放内存（登录态与 Cookie 已保留）。".into())
            }
            Some(handle) => {
                // 外部托管模式：仅关闭标签页，放回句柄
                let tabs = self
                    .fetch_targets_from_base(&handle.debug_base_url)
                    .await
                    .unwrap_or_default();
                for t in &tabs {
                    if let Some(tid) = t["id"].as_str() {
                        let _ = self
                            .http
                            .get(format!("{}/json/close/{tid}", handle.debug_base_url))
                            .send()
                            .await;
                    }
                }
                self.state.lock().await.proc = Some(handle);
                Ok(format!("已关闭全部浏览器标签页（共 {} 个）。", tabs.len()))
            }
            None => Ok("浏览器当前未运行。".into()),
        }
    }

    async fn open(&self, url: &str) -> Result<BrowserTabInfo, String> {
        const MAX_OPEN_TABS: usize = 12;
        let validated = crate::cdp_ops::validate_cdp_open_url(url)?;
        let base = self.ensure_debug_url(None).await?;
        let existing = self.fetch_targets_from_base(&base).await.unwrap_or_default();
        if existing.len() >= MAX_OPEN_TABS {
            return Err(format!(
                "浏览器已打开 {} 个标签页（上限 {MAX_OPEN_TABS}），请先关闭不需要的标签页后再新建。",
                existing.len()
            ));
        }
        // 统一先建空白页再经 CDP `Page.navigate` 跳转目标 URL，彻底避开 `/json/new?{url}` 在 `#`/`&`/`%`/非 ASCII 时的编码截断
        let resp = self
            .http
            .put(format!("{base}/json/new?about:blank"))
            .send()
            .await
            .map_err(|e| format!("新建标签页失败：{e}"))?;
        let val: Value = if resp.status().is_success() {
            resp.json().await.map_err(|e| e.to_string())?
        } else {
            self.http
                .get(format!("{base}/json/new?about:blank"))
                .send()
                .await
                .map_err(|e| e.to_string())?
                .json()
                .await
                .map_err(|e| e.to_string())?
        };
        let tab_id = val["id"].as_str().unwrap_or("").to_string();
        self.state.lock().await.active_tab_id = Some(tab_id.clone());
        if let (false, Some(target)) = (tab_id.is_empty(), validated.as_deref()) {
            return self.navigate(Some(&tab_id), target).await;
        }
        Ok(BrowserTabInfo {
            tab_id,
            title: val["title"].as_str().unwrap_or("").to_string(),
            url: val["url"].as_str().unwrap_or("about:blank").to_string(),
            active: true,
        })
    }

    async fn open_with_options(
        &self,
        url: &str,
        desktop: Option<bool>,
    ) -> Result<BrowserTabInfo, String> {
        let validated = crate::cdp_ops::validate_cdp_open_url(url)?;
        let target = validated.as_deref().unwrap_or("about:blank");
        if desktop == Some(false) && validated.is_some() {
            let blank = self.open("about:blank").await?;
            if !blank.tab_id.is_empty() {
                self.apply_desktop_emulation(&blank.tab_id, false).await;
                return self.navigate(Some(&blank.tab_id), target).await;
            }
        }
        let tab = self.open(target).await?;
        if let Some(d) = desktop {
            if !tab.tab_id.is_empty() {
                self.apply_desktop_emulation(&tab.tab_id, d).await;
            }
        }
        Ok(tab)
    }

    async fn new_tab(
        &self,
        url: Option<&str>,
        desktop: Option<bool>,
    ) -> Result<BrowserTabInfo, String> {
        self.open_with_options(url.unwrap_or("about:blank"), desktop).await
    }

    async fn navigate(&self, tab_id: Option<&str>, url: &str) -> Result<BrowserTabInfo, String> {
        let validated = mio_tools::validate_http_url(url, "url")?;
        let (id, _) = self.resolve_ws_url(tab_id).await?;
        let nav_res = self
            .send_cdp(Some(&id), "Page.navigate", json!({ "url": validated }))
            .await?;
        if let Some(err_text) = nav_res
            .get("errorText")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
        {
            return Err(format!("页面导航失败：{err_text}"));
        }
        self.wait_page_settled(&id).await;
        let title = self
            .eval_string(Some(&id), "document.title || ''")
            .await
            .unwrap_or_default();
        let actual_url = self
            .eval_string(Some(&id), "location.href || ''")
            .await
            .ok()
            .filter(|s| !s.trim().is_empty() && s != "null")
            .unwrap_or(validated);
        Ok(BrowserTabInfo {
            tab_id: id,
            title,
            url: actual_url,
            active: true,
        })
    }

    async fn navigate_with_options(
        &self,
        tab_id: Option<&str>,
        url: &str,
        desktop: Option<bool>,
    ) -> Result<BrowserTabInfo, String> {
        let (id, _) = self.resolve_ws_url(tab_id).await?;
        if let Some(d) = desktop {
            self.apply_desktop_emulation(&id, d).await;
        }
        self.navigate(Some(&id), url).await
    }

    async fn snapshot(&self, tab_id: Option<&str>) -> Result<String, String> {
        self.eval_string(tab_id, crate::cdp_cursor::PAGE_SNAPSHOT_JS)
            .await
    }

    async fn click(&self, tab_id: Option<&str>, selector: &str) -> Result<String, String> {
        let loc_raw = self
            .eval_string(tab_id, &crate::cdp_cursor::locator_center_js(selector))
            .await?;
        if let Some(loc) = crate::cdp_cursor::ElementLocateResult::parse_json(&loc_raw) {
            if loc.found && loc.width > 0.0 && loc.height > 0.0 {
                let visible = self
                    .state
                    .lock()
                    .await
                    .proc
                    .as_ref()
                    .is_some_and(|p| p.visible);
                if visible {
                    let _ = self
                        .eval_string(tab_id, crate::cdp_cursor::VISUAL_CURSOR_INSTALL_JS)
                        .await;
                }
                let mut all_ok = true;
                for (params, delay_ms) in
                    crate::cdp_cursor::build_click_sequence(loc.x, loc.y, visible)
                {
                    if self
                        .send_cdp(tab_id, "Input.dispatchMouseEvent", params)
                        .await
                        .is_err()
                    {
                        all_ok = false;
                        break;
                    }
                    if delay_ms > 0 {
                        tokio::time::sleep(Duration::from_millis(delay_ms)).await;
                    }
                }
                if all_ok {
                    return Ok(format!("CLICKED:{} ({:.0},{:.0})", loc.tag, loc.x, loc.y));
                }
            }
        }
        let r = self
            .eval_string(tab_id, &crate::cdp_cursor::fallback_dom_click_js(selector))
            .await?;
        if r == "NOT_FOUND" {
            Err(format!("未找到元素：{selector}"))
        } else {
            Ok(r)
        }
    }

    async fn type_text(
        &self,
        tab_id: Option<&str>,
        selector: &str,
        text: &str,
    ) -> Result<String, String> {
        let script = crate::cdp_cursor::react_safe_type_js(selector, text);
        let r = self.eval_string(tab_id, &script).await?;
        if r == "NOT_FOUND" {
            Err(format!("未找到输入框：{selector}"))
        } else {
            Ok(format!("已向 {selector} 输入文本。"))
        }
    }

    async fn scroll(&self, tab_id: Option<&str>, delta_y: i32) -> Result<String, String> {
        let script = format!(
            "(function(){{ window.scrollBy(0, {delta_y}); return 'scrollY=' + Math.round(window.scrollY); }})()"
        );
        self.eval_string(tab_id, &script).await
    }

    async fn eval_js(&self, tab_id: Option<&str>, script: &str) -> Result<String, String> {
        self.eval_string(tab_id, script).await
    }

    async fn screenshot(&self, tab_id: Option<&str>) -> Result<Vec<u8>, String> {
        let (bytes, _) = self.screenshot_with_options(tab_id, None).await?;
        Ok(bytes)
    }

    async fn screenshot_with_options(
        &self,
        tab_id: Option<&str>,
        quality: Option<u8>,
    ) -> Result<(Vec<u8>, &'static str), String> {
        let (params, ext) = match quality {
            Some(q) => (json!({ "format": "jpeg", "quality": q.clamp(10, 100) }), "jpg"),
            None => (json!({ "format": "png" }), "png"),
        };
        let res = self.send_cdp(tab_id, "Page.captureScreenshot", params).await?;
        let b64 = res
            .get("data")
            .and_then(Value::as_str)
            .ok_or_else(|| "CDP 截图响应缺少 data 字段".to_string())?;
        let bytes = base64::engine::general_purpose::STANDARD
            .decode(b64.trim())
            .map_err(|e| format!("解码截图 base64 失败：{e}"))?;
        Ok((bytes, ext))
    }

    async fn activate_tab(&self, tab_id: &str) -> Result<String, String> {
        let base = self.ensure_debug_url(None).await?;
        let (id, _) = self.resolve_ws_url(Some(tab_id)).await?;
        crate::cdp_ops::validate_cdp_tab_id(&id)?;
        let resp = self
            .http
            .get(format!("{base}/json/activate/{id}"))
            .send()
            .await
            .map_err(|e| format!("激活标签页 {id} 失败：{e}"))?;
        if !resp.status().is_success() {
            return Err(format!("激活标签页 {id} 失败：HTTP {}", resp.status()));
        }
        self.state.lock().await.active_tab_id = Some(id.clone());
        Ok(format!("已切换并激活标签页 {id}。"))
    }

    async fn list_cookies(
        &self,
        tab_id: Option<&str>,
        domain: Option<&str>,
    ) -> Result<String, String> {
        let res = self.send_cdp(tab_id, "Network.getCookies", json!({})).await?;
        let cookies = res
            .get("cookies")
            .and_then(Value::as_array)
            .map(Vec::as_slice)
            .unwrap_or(&[]);
        Ok(format_cdp_cookies(cookies, domain))
    }

    async fn clear_cookies(
        &self,
        tab_id: Option<&str>,
        domain: Option<&str>,
    ) -> Result<String, String> {
        let res = self.send_cdp(tab_id, "Network.getCookies", json!({})).await?;
        let cookies = res
            .get("cookies")
            .and_then(Value::as_array)
            .map(Vec::as_slice)
            .unwrap_or(&[]);
        let targets = filter_cookies_for_delete(cookies, domain);
        let count = targets.len();
        for (name, dom, path) in targets {
            let _ = self
                .send_cdp(
                    tab_id,
                    "Network.deleteCookies",
                    json!({ "name": name, "domain": dom, "path": path }),
                )
                .await;
        }
        Ok(format!("已清理 {count} 条 Cookie。"))
    }

    async fn list_tabs(&self) -> Result<Vec<BrowserTabInfo>, String> {
        let targets = self.fetch_raw_targets().await?;
        let active = self.state.lock().await.active_tab_id.clone();
        Ok(targets_to_tabs(targets, active.as_deref()))
    }

    async fn back(&self, tab_id: Option<&str>) -> Result<String, String> {
        let _ = self.eval_string(tab_id, "history.back(); 'BACK'").await?;
        Ok("已执行页面后退。".into())
    }

    async fn close(&self, tab_id: Option<&str>) -> Result<String, String> {
        let target_id = match tab_id {
            Some(id) => crate::cdp_ops::validate_cdp_tab_id(id)?.to_string(),
            None => {
                let active = self
                    .state
                    .lock()
                    .await
                    .active_tab_id
                    .clone()
                    .ok_or_else(|| "当前无活跃标签页可关闭。".to_string())?;
                crate::cdp_ops::validate_cdp_tab_id(&active)?;
                active
            }
        };
        let base = self.ensure_debug_url(None).await?;
        let resp = self
            .http
            .get(format!("{base}/json/close/{target_id}"))
            .send()
            .await
            .map_err(|e| format!("关闭标签页 {target_id} 失败：{e}"))?;
        if !resp.status().is_success() {
            return Err(format!("关闭标签页 {target_id} 失败：HTTP {}", resp.status()));
        }
        {
            let mut cache = self.ws_cache.lock().await;
            if cache.as_ref().is_some_and(|c| c.tab_id == target_id) {
                if let Some(mut old) = cache.take() {
                    let _ = old.stream.close(None).await;
                }
            }
        }
        let mut st = self.state.lock().await;
        if st.active_tab_id.as_deref() == Some(target_id.as_str()) {
            st.active_tab_id = None;
        }
        Ok(format!("已关闭标签页 {target_id}。"))
    }

    async fn wait(&self, ms: u64) -> Result<String, String> {
        let clamped = ms.min(15_000);
        tokio::time::sleep(Duration::from_millis(clamped)).await;
        Ok(format!("已等待 {clamped}ms。"))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn close_rejects_traversal_tab_id_before_http_request() {
        let backend = CdpBrowserBackend::with_debug_url("http://127.0.0.1:9");
        let err = backend
            .close(Some("../new?file:///etc/passwd"))
            .await
            .expect_err("path traversal tab_id must be rejected");
        assert!(err.contains("非法的 CDP 标签页 ID"), "err={err}");
    }
}
