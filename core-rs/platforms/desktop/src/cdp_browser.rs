//! 桌面端无头浏览器插头：基于 `tokio-tungstenite` 直连 Chrome/Edge/Chromium DevTools Protocol（CDP JSON-RPC）。
//! - 零重型驱动依赖，支持 Windows / macOS / Linux 自动探测本机 Chrome / Edge；
//! - 也支持通过 `CdpBrowserBackend::with_debug_url(http_url)` 直接挂载既有 CDP 调试端（便于外部托管或自动化测试）。

use async_trait::async_trait;
use base64::Engine;
use futures_util::{SinkExt, StreamExt};
use mio_tools::{BrowserBackend, BrowserTabInfo};
use serde_json::{json, Value};
use std::path::PathBuf;
use std::process::Stdio;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Arc;
use std::time::Duration;
use tokio::process::{Child, Command};
use tokio::sync::Mutex;
use tokio_tungstenite::tungstenite::Message;

struct BrowserProcState {
    debug_base_url: Option<String>,
    child: Option<Child>,
    active_tab_id: Option<String>,
}

pub struct CdpBrowserBackend {
    chrome_path: Option<PathBuf>,
    http: reqwest::Client,
    state: Arc<Mutex<BrowserProcState>>,
    rpc_id: AtomicU64,
}

impl CdpBrowserBackend {
    /// 自动探测本机 Chrome / Edge / Chromium 二进制（惰性拉起，未调用浏览器工具时不占任何内存）。
    pub fn auto_detect() -> Self {
        Self {
            chrome_path: detect_chrome_binary(),
            http: reqwest::Client::builder()
                .timeout(Duration::from_secs(20))
                .build()
                .expect("cdp reqwest client"),
            state: Arc::new(Mutex::new(BrowserProcState {
                debug_base_url: None,
                child: None,
                active_tab_id: None,
            })),
            rpc_id: AtomicU64::new(1),
        }
    }

    /// 挂载到既有的 CDP HTTP 调试地址（如 `http://127.0.0.1:9222`）。
    pub fn with_debug_url(debug_base_url: impl Into<String>) -> Self {
        Self {
            chrome_path: None,
            http: reqwest::Client::builder()
                .timeout(Duration::from_secs(20))
                .build()
                .expect("cdp reqwest client"),
            state: Arc::new(Mutex::new(BrowserProcState {
                debug_base_url: Some(debug_base_url.into().trim_end_matches('/').to_string()),
                child: None,
                active_tab_id: None,
            })),
            rpc_id: AtomicU64::new(1),
        }
    }

    async fn ensure_debug_url(&self) -> Result<String, String> {
        let mut st = self.state.lock().await;
        if let Some(url) = &st.debug_base_url {
            return Ok(url.clone());
        }
        let Some(bin) = &self.chrome_path else {
            return Err("当前宿主机未检测到 Chrome / Edge / Chromium 浏览器。".into());
        };
        let port = pick_free_port()?;
        let profile_dir = std::env::temp_dir().join(format!("mio-cdp-profile-{port}"));
        let _ = std::fs::create_dir_all(&profile_dir);

        let child = Command::new(bin)
            .arg("--headless=new")
            .arg("--disable-gpu")
            .arg("--no-first-run")
            .arg("--no-default-browser-check")
            .arg(format!("--remote-debugging-port={port}"))
            .arg(format!("--user-data-dir={}", profile_dir.display()))
            .arg("about:blank")
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .kill_on_drop(true)
            .spawn()
            .map_err(|e| format!("启动无头浏览器失败：{e}"))?;

        let base = format!("http://127.0.0.1:{port}");
        // 等待 CDP 端口就绪（最长 5 秒）
        let version_url = format!("{base}/json/version");
        let mut ready = false;
        for _ in 0..50 {
            if let Ok(resp) = self.http.get(&version_url).send().await {
                if resp.status().is_success() {
                    ready = true;
                    break;
                }
            }
            tokio::time::sleep(Duration::from_millis(100)).await;
        }
        if !ready {
            return Err("无头浏览器启动超时，CDP 端口未就绪。".into());
        }
        st.child = Some(child);
        st.debug_base_url = Some(base.clone());
        Ok(base)
    }

    async fn fetch_raw_targets(&self) -> Result<Vec<Value>, String> {
        let base = self.ensure_debug_url().await?;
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

    async fn send_cdp(
        &self,
        tab_id: Option<&str>,
        method: &str,
        params: Value,
    ) -> Result<Value, String> {
        let (_, ws_url) = self.resolve_ws_url(tab_id).await?;
        let (mut ws_stream, _) = tokio::time::timeout(
            Duration::from_secs(10),
            tokio_tungstenite::connect_async(&ws_url),
        )
        .await
        .map_err(|_| "连接 CDP WebSocket 超时".to_string())?
        .map_err(|e| format!("连接 CDP WebSocket 失败：{e}"))?;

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

        let result = tokio::time::timeout(Duration::from_secs(20), async {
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
        .map_err(|_| format!("等待 CDP {method} 响应超时"))??;

        let _ = ws_stream.close(None).await;
        Ok(result)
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
}

#[async_trait]
impl BrowserBackend for CdpBrowserBackend {
    fn is_available(&self) -> bool {
        if self.chrome_path.is_some() {
            return true;
        }
        self.state
            .try_lock()
            .map(|s| s.debug_base_url.is_some())
            .unwrap_or(false)
    }

    fn backend_name(&self) -> &str {
        "cdp-desktop"
    }

    async fn open(&self, url: &str) -> Result<BrowserTabInfo, String> {
        let base = self.ensure_debug_url().await?;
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
            // 某些旧版 Chrome 仅支持 GET /json/new?...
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
        Ok(BrowserTabInfo {
            tab_id,
            title: val["title"].as_str().unwrap_or("").to_string(),
            url: val["url"].as_str().unwrap_or(url).to_string(),
            active: true,
        })
    }

    async fn navigate(&self, tab_id: Option<&str>, url: &str) -> Result<BrowserTabInfo, String> {
        let (id, _) = self.resolve_ws_url(tab_id).await?;
        let _ = self
            .send_cdp(Some(&id), "Page.navigate", json!({ "url": url }))
            .await?;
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
        let sel_json = serde_json::to_string(selector).unwrap_or_else(|_| "\"\"".into());
        let script = format!(
            "(function(){{ const el = document.querySelector({sel_json}); if(!el) return 'NOT_FOUND'; el.click(); return 'CLICKED:' + (el.tagName || ''); }})()"
        );
        let r = self.eval_string(tab_id, &script).await?;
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
        let sel_json = serde_json::to_string(selector).unwrap_or_else(|_| "\"\"".into());
        let txt_json = serde_json::to_string(text).unwrap_or_else(|_| "\"\"".into());
        let script = format!(
            "(function(){{ const el = document.querySelector({sel_json}); if(!el) return 'NOT_FOUND'; el.focus(); el.value = {txt_json}; el.dispatchEvent(new Event('input', {{bubbles:true}})); el.dispatchEvent(new Event('change', {{bubbles:true}})); return 'TYPED'; }})()"
        );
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
        Ok(targets
            .into_iter()
            .map(|t| {
                let id = t["id"].as_str().unwrap_or("").to_string();
                BrowserTabInfo {
                    active: active.as_deref() == Some(id.as_str()),
                    tab_id: id,
                    title: t["title"].as_str().unwrap_or("").to_string(),
                    url: t["url"].as_str().unwrap_or("").to_string(),
                }
            })
            .collect())
    }

    async fn back(&self, tab_id: Option<&str>) -> Result<String, String> {
        let _ = self.eval_string(tab_id, "history.back(); 'BACK'").await?;
        Ok("已执行页面后退。".into())
    }

    async fn close(&self, tab_id: Option<&str>) -> Result<String, String> {
        let base = self.ensure_debug_url().await?;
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

fn pick_free_port() -> Result<u16, String> {
    let listener = std::net::TcpListener::bind("127.0.0.1:0").map_err(|e| e.to_string())?;
    Ok(listener.local_addr().map_err(|e| e.to_string())?.port())
}

/// 跨桌面平台自动探测已安装的 Chrome / Edge / Chromium 二进制。
pub fn detect_chrome_binary() -> Option<PathBuf> {
    if let Ok(custom) = std::env::var("MIO_CHROME_PATH") {
        let p = PathBuf::from(custom.trim());
        if p.is_file() {
            return Some(p);
        }
    }

    let mut candidates: Vec<PathBuf> = Vec::new();
    #[cfg(target_os = "windows")]
    {
        for env_key in ["PROGRAMFILES", "PROGRAMFILES(X86)", "LOCALAPPDATA"] {
            if let Ok(root) = std::env::var(env_key) {
                let base = PathBuf::from(root);
                candidates.push(base.join("Google\\Chrome\\Application\\chrome.exe"));
                candidates.push(base.join("Microsoft\\Edge\\Application\\msedge.exe"));
                candidates.push(base.join("Chromium\\Application\\chrome.exe"));
            }
        }
    }
    #[cfg(target_os = "macos")]
    {
        candidates.push(PathBuf::from(
            "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
        ));
        candidates.push(PathBuf::from(
            "/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge",
        ));
        candidates.push(PathBuf::from(
            "/Applications/Chromium.app/Contents/MacOS/Chromium",
        ));
    }
    #[cfg(target_os = "linux")]
    {
        for bin in [
            "/usr/bin/google-chrome",
            "/usr/bin/google-chrome-stable",
            "/usr/bin/chromium",
            "/usr/bin/chromium-browser",
            "/usr/bin/microsoft-edge",
        ] {
            candidates.push(PathBuf::from(bin));
        }
    }

    candidates.into_iter().find(|p| p.is_file())
}
