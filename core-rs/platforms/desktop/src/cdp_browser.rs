//! 桌面端无头/可见浏览器插头：基于 `tokio-tungstenite` 直连 Chrome/Edge/Chromium DevTools Protocol（CDP JSON-RPC）。
//! - 零重型驱动依赖，持久化 `<data_dir>/browser_profile` 保留登录态与 Cookie；
//! - 支持无头静默运行与 `reveal=true` 弹出真实可见窗口、桌面/移动版 UA 与视口切换；
//! - 也支持通过 `CdpBrowserBackend::with_debug_url(http_url)` 直接挂载既有 CDP 调试端（便于外部托管或自动化测试）。

use crate::cdp_process::{
    detect_chrome_binary, spawn_chrome_cdp, CdpLaunchConfig, CdpProcessHandle,
};
use async_trait::async_trait;
use base64::Engine;
use futures_util::{SinkExt, StreamExt};
use mio_tools::{BrowserBackend, BrowserSessionStatus, BrowserTabInfo};
use serde_json::{json, Value};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};
use tokio::net::TcpStream;
use tokio::sync::Mutex;
use tokio_tungstenite::tungstenite::Message;
use tokio_tungstenite::{MaybeTlsStream, WebSocketStream};

type CdpWsStream = WebSocketStream<MaybeTlsStream<TcpStream>>;

struct CachedTabWs {
    tab_id: String,
    ws_url: String,
    stream: CdpWsStream,
}

const MOBILE_UA: &str = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36";

struct BrowserProcState {
    proc: Option<CdpProcessHandle>,
    active_tab_id: Option<String>,
    desktop_mode: bool,
}

pub struct CdpBrowserBackend {
    chrome_path: Option<PathBuf>,
    profile_dir: PathBuf,
    http: reqwest::Client,
    state: Arc<Mutex<BrowserProcState>>,
    ws_cache: Arc<Mutex<Option<CachedTabWs>>>,
    rpc_id: AtomicU64,
}

fn build_cdp_http_client() -> reqwest::Client {
    reqwest::Client::builder()
        .no_proxy()
        .connect_timeout(Duration::from_millis(500))
        .timeout(Duration::from_secs(15))
        .build()
        .expect("cdp reqwest client")
}

impl CdpBrowserBackend {
    /// 自动探测本机 Chrome / Edge / Chromium 二进制，并将持久配置落入 `<data_dir>/browser_profile`。
    pub fn auto_detect_with_profile_dir(profile_dir: impl Into<PathBuf>) -> Self {
        Self {
            chrome_path: detect_chrome_binary(),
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
        let wanted = match tab_id {
            Some(id) => Some(id.to_string()),
            None => self.state.lock().await.active_tab_id.clone(),
        };
        let picked = wanted
            .as_deref()
            .and_then(|wid| targets.iter().find(|t| t["id"].as_str() == Some(wid)))
            .or_else(|| targets.first())
            .ok_or_else(|| "没有可用的浏览器标签页。".to_string())?;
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

    async fn rpc_on_stream(
        &self,
        ws_stream: &mut CdpWsStream,
        method: &str,
        params: Value,
    ) -> Result<Value, String> {
        let id = self.rpc_id.fetch_add(1, Ordering::SeqCst);
        let req = json!({
            "id": id,
            "method": method,
            "params": params,
        });
        ws_stream
            .send(Message::Text(req.to_string().into()))
            .await
            .map_err(|e| format!("发送 CDP 命令 {method} 失败：{e}"))?;

        tokio::time::timeout(Duration::from_secs(20), async {
            while let Some(msg) = ws_stream.next().await {
                let msg = msg.map_err(|e| format!("读取 CDP 响应失败：{e}"))?;
                if let Message::Text(txt) = msg {
                    if let Ok(val) = serde_json::from_str::<Value>(&txt) {
                        if val.get("id").and_then(Value::as_u64) == Some(id) {
                            if let Some(err) = val.get("error") {
                                return Err(format!("CDP {method} 报错：{err}"));
                            }
                            return Ok(val.get("result").cloned().unwrap_or(Value::Null));
                        }
                    }
                }
            }
            Err(format!("CDP 连接在收到 {method} 回执前关闭"))
        })
        .await
        .map_err(|_| format!("等待 CDP {method} 响应超时"))?
    }

    async fn apply_emulation_on_stream(
        &self,
        ws_stream: &mut CdpWsStream,
        desktop: bool,
        desktop_ua: Option<&str>,
    ) {
        if desktop {
            let _ = self
                .rpc_on_stream(ws_stream, "Emulation.clearDeviceMetricsOverride", json!({}))
                .await;
            if let Some(ua) = desktop_ua {
                let _ = self
                    .rpc_on_stream(
                        ws_stream,
                        "Emulation.setUserAgentOverride",
                        json!({ "userAgent": ua }),
                    )
                    .await;
            }
        } else {
            let _ = self
                .rpc_on_stream(
                    ws_stream,
                    "Emulation.setDeviceMetricsOverride",
                    json!({
                        "width": 390,
                        "height": 844,
                        "deviceScaleFactor": 2,
                        "mobile": true
                    }),
                )
                .await;
            let _ = self
                .rpc_on_stream(
                    ws_stream,
                    "Emulation.setUserAgentOverride",
                    json!({ "userAgent": MOBILE_UA }),
                )
                .await;
        }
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
                self.apply_emulation_on_stream(&mut stream, desktop_mode, desktop_ua.as_deref())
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
            self.rpc_on_stream(&mut entry.stream, method, params.clone())
                .await
        };
        if res.is_ok() {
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
            self.apply_emulation_on_stream(&mut stream, desktop_mode, desktop_ua.as_deref())
                .await;
        }
        let retry_res = self.rpc_on_stream(&mut stream, method, params).await;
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
            let _ = self
                .send_cdp(Some(tab_id), "Emulation.clearDeviceMetricsOverride", json!({}))
                .await;
            if let Some(ua) = desktop_ua {
                let _ = self
                    .send_cdp(
                        Some(tab_id),
                        "Emulation.setUserAgentOverride",
                        json!({ "userAgent": ua }),
                    )
                    .await;
            }
        } else {
            let _ = self
                .send_cdp(
                    Some(tab_id),
                    "Emulation.setDeviceMetricsOverride",
                    json!({
                        "width": 390,
                        "height": 844,
                        "deviceScaleFactor": 2,
                        "mobile": true
                    }),
                )
                .await;
            let _ = self
                .send_cdp(
                    Some(tab_id),
                    "Emulation.setUserAgentOverride",
                    json!({ "userAgent": MOBILE_UA }),
                )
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

    fn targets_to_tabs(targets: Vec<Value>, active: Option<&str>) -> Vec<BrowserTabInfo> {
        targets
            .into_iter()
            .map(|t| {
                let id = t["id"].as_str().unwrap_or("").to_string();
                BrowserTabInfo {
                    active: active == Some(id.as_str()),
                    tab_id: id,
                    title: t["title"].as_str().unwrap_or("").to_string(),
                    url: t["url"].as_str().unwrap_or("").to_string(),
                }
            })
            .collect()
    }
}

#[async_trait]
impl BrowserBackend for CdpBrowserBackend {
    fn is_available(&self) -> bool {
        if self.chrome_path.is_some() {
            return true;
        }
        self.state
            .try_lock()
            .map(|s| s.proc.is_some())
            .unwrap_or(false)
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
        let tabs = self
            .fetch_targets_from_base(&base)
            .await
            .map(|ts| Self::targets_to_tabs(ts, active.as_deref()))
            .unwrap_or_default();
        Ok(BrowserSessionStatus {
            running: true,
            visible,
            desktop_mode,
            backend: self.backend_name().to_string(),
            available: self.is_available(),
            tabs,
        })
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
                    if u != "about:blank" {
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
        let base = self.ensure_debug_url(None).await?;
        let encoded = url.replace(' ', "%20");
        let resp = self
            .http
            .put(format!("{base}/json/new?{encoded}"))
            .send()
            .await
            .map_err(|e| format!("新建标签页失败：{e}"))?;
        let val: Value = if resp.status().is_success() {
            resp.json().await.map_err(|e| e.to_string())?
        } else {
            self.http
                .get(format!("{base}/json/new?{encoded}"))
                .send()
                .await
                .map_err(|e| e.to_string())?
                .json()
                .await
                .map_err(|e| e.to_string())?
        };
        let tab_id = val["id"].as_str().unwrap_or("").to_string();
        self.state.lock().await.active_tab_id = Some(tab_id.clone());
        if !tab_id.is_empty() && url != "about:blank" {
            self.wait_page_settled(&tab_id).await;
        }
        let title = if tab_id.is_empty() || url == "about:blank" {
            val["title"].as_str().unwrap_or("").to_string()
        } else {
            self.eval_string(Some(&tab_id), "document.title || ''")
                .await
                .unwrap_or_else(|_| val["title"].as_str().unwrap_or("").to_string())
        };
        Ok(BrowserTabInfo {
            tab_id,
            title,
            url: val["url"].as_str().unwrap_or(url).to_string(),
            active: true,
        })
    }

    async fn open_with_options(
        &self,
        url: &str,
        desktop: Option<bool>,
    ) -> Result<BrowserTabInfo, String> {
        let tab = self.open(url).await?;
        if let Some(d) = desktop {
            if !tab.tab_id.is_empty() {
                self.apply_desktop_emulation(&tab.tab_id, d).await;
            }
        }
        Ok(tab)
    }

    async fn navigate(&self, tab_id: Option<&str>, url: &str) -> Result<BrowserTabInfo, String> {
        let (id, _) = self.resolve_ws_url(tab_id).await?;
        let _ = self
            .send_cdp(Some(&id), "Page.navigate", json!({ "url": url }))
            .await?;
        self.wait_page_settled(&id).await;
        let title = self
            .eval_string(Some(&id), "document.title || ''")
            .await
            .unwrap_or_default();
        Ok(BrowserTabInfo {
            tab_id: id,
            title,
            url: url.to_string(),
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
        let script = r#"(function(){
            const title = document.title || '';
            const url = location.href || '';
            const text = (document.body ? document.body.innerText : '').slice(0, 16000);
            return '# ' + title + '\nURL: ' + url + '\n\n' + text;
        })()"#;
        self.eval_string(tab_id, script).await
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
                    let _ = self.eval_string(tab_id, crate::cdp_cursor::VISUAL_CURSOR_INSTALL_JS).await;
                }
                let mut all_ok = true;
                for (params, delay_ms) in crate::cdp_cursor::build_click_sequence(loc.x, loc.y, visible) {
                    if self.send_cdp(tab_id, "Input.dispatchMouseEvent", params).await.is_err() {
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
        let sel_json = serde_json::to_string(selector).unwrap_or_else(|_| "\"\"".into());
        let r = self
            .eval_string(
                tab_id,
                &format!("(function(){{const el=document.querySelector({sel_json});if(!el)return 'NOT_FOUND';el.click();return 'CLICKED:'+(el.tagName||'');}})()"),
            )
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
        let res = self
            .send_cdp(tab_id, "Page.captureScreenshot", json!({ "format": "png" }))
            .await?;
        let b64 = res
            .get("data")
            .and_then(Value::as_str)
            .ok_or_else(|| "CDP 截图响应缺少 data 字段".to_string())?;
        base64::engine::general_purpose::STANDARD
            .decode(b64.trim())
            .map_err(|e| format!("解码截图 base64 失败：{e}"))
    }

    async fn list_tabs(&self) -> Result<Vec<BrowserTabInfo>, String> {
        let targets = self.fetch_raw_targets().await?;
        let active = self.state.lock().await.active_tab_id.clone();
        Ok(Self::targets_to_tabs(targets, active.as_deref()))
    }

    async fn back(&self, tab_id: Option<&str>) -> Result<String, String> {
        let _ = self.eval_string(tab_id, "history.back(); 'BACK'").await?;
        Ok("已执行页面后退。".into())
    }

    async fn close(&self, tab_id: Option<&str>) -> Result<String, String> {
        let base = self.ensure_debug_url(None).await?;
        let target_id = match tab_id {
            Some(id) => id.to_string(),
            None => self
                .state
                .lock()
                .await
                .active_tab_id
                .clone()
                .ok_or_else(|| "当前无活跃标签页可关闭。".to_string())?,
        };
        let _ = self
            .http
            .get(format!("{base}/json/close/{target_id}"))
            .send()
            .await;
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
        let clamped = ms.min(10_000);
        tokio::time::sleep(Duration::from_millis(clamped)).await;
        Ok(format!("已等待 {clamped}ms。"))
    }
}
