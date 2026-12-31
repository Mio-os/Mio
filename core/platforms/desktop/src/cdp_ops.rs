//! CDP 协议辅助函数（HTTP/WS 传输、标签页转换、设备视口仿真与 Cookie 读写清理），减轻 `cdp_browser.rs` 体积。

use base64::Engine;
use futures_util::{SinkExt, StreamExt};
use mio_tools::BrowserTabInfo;
use serde_json::{json, Value};
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::Duration;
use tokio::net::TcpStream;
use tokio_tungstenite::tungstenite::Message;
use tokio_tungstenite::{MaybeTlsStream, WebSocketStream};

pub type CdpWsStream = WebSocketStream<MaybeTlsStream<TcpStream>>;

pub const MOBILE_UA: &str = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36";

/// 严格校验 CDP 标签页 ID，防止 `/json/close/{id}` 等路径穿越与查询串注入（如 `../new?file:///...`）。
pub fn validate_cdp_tab_id(tab_id: &str) -> Result<&str, String> {
    if tab_id.is_empty()
        || tab_id.len() > 128
        || !tab_id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
    {
        return Err(format!("非法的 CDP 标签页 ID：{tab_id:?}"));
    }
    Ok(tab_id)
}

/// 校验 CDP `open`/`new_tab` 网址：空白或 `about:blank` 返回 `Ok(None)`，非空网址强制走 `validate_http_url`。
pub fn validate_cdp_open_url(url: &str) -> Result<Option<String>, String> {
    let trimmed = url.trim();
    if trimmed.is_empty() || trimmed.eq_ignore_ascii_case("about:blank") {
        if url.chars().any(char::is_control) {
            return Err("url 格式无效：不能包含控制字符".to_string());
        }
        return Ok(None);
    }
    mio_tools::validate_http_url(url, "url").map(Some)
}

pub fn build_cdp_http_client() -> reqwest::Client {
    reqwest::Client::builder()
        .no_proxy()
        .connect_timeout(Duration::from_millis(500))
        .timeout(Duration::from_secs(15))
        .build()
        .expect("cdp reqwest client")
}

/// 判断错误是否来自健康 CDP WebSocket 返回的 JSON-RPC 应用层报错（此类报错不应断开重连并重放非幂等命令）。
pub fn is_cdp_rpc_application_error(err: &str) -> bool {
    err.starts_with("CDP ") && err.contains("报错：")
}

pub async fn rpc_on_stream(
    rpc_id: &AtomicU64,
    ws_stream: &mut CdpWsStream,
    method: &str,
    params: Value,
) -> Result<Value, String> {
    let id = rpc_id.fetch_add(1, Ordering::SeqCst);
    let req = json!({
        "id": id,
        "method": method,
        "params": params,
    });
    tokio::time::timeout(
        Duration::from_secs(10),
        ws_stream.send(Message::Text(req.to_string().into())),
    )
    .await
    .map_err(|_| format!("发送 CDP 命令 {method} 超时"))?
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

pub async fn apply_emulation_on_stream(
    rpc_id: &AtomicU64,
    ws_stream: &mut CdpWsStream,
    desktop: bool,
    desktop_ua: Option<&str>,
) {
    if desktop {
        let _ = rpc_on_stream(rpc_id, ws_stream, "Emulation.clearDeviceMetricsOverride", json!({})).await;
        if let Some(ua) = desktop_ua {
            let _ = rpc_on_stream(rpc_id, ws_stream, "Emulation.setUserAgentOverride", json!({ "userAgent": ua })).await;
        }
    } else {
        let _ = rpc_on_stream(
            rpc_id,
            ws_stream,
            "Emulation.setDeviceMetricsOverride",
            json!({ "width": 390, "height": 844, "deviceScaleFactor": 2, "mobile": true }),
        )
        .await;
        let _ = rpc_on_stream(
            rpc_id,
            ws_stream,
            "Emulation.setUserAgentOverride",
            json!({ "userAgent": MOBILE_UA }),
        )
        .await;
    }
}

pub fn targets_to_tabs(targets: Vec<Value>, active: Option<&str>) -> Vec<BrowserTabInfo> {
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

/// 过滤 CDP `Network.getCookies` 返回的 Cookie 数组（仅输出脱敏后的 domain + name，绝不泄露 value）。
pub fn format_cdp_cookies(cookies: &[Value], domain_filter: Option<&str>) -> String {
    let filter = domain_filter
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(|s| s.trim_start_matches('.').to_ascii_lowercase());
    let mut items = Vec::new();
    for c in cookies {
        let name = c["name"].as_str().unwrap_or("").trim();
        let domain = c["domain"].as_str().unwrap_or("").trim();
        if name.is_empty() {
            continue;
        }
        if let Some(ref f) = filter {
            let d = domain.trim_start_matches('.').to_ascii_lowercase();
            if !(d == *f || d.ends_with(&format!(".{f}"))) {
                continue;
            }
        }
        let http_only = c["httpOnly"].as_bool().unwrap_or(false);
        let tag = if http_only { " [HttpOnly]" } else { "" };
        items.push(format!("{domain}: {name}{tag}"));
    }
    if items.is_empty() {
        "(无匹配 Cookie)".to_string()
    } else {
        items.join("\n")
    }
}

/// 筛出待清理的 `(name, domain, path)` 元组列表供 `Network.deleteCookies` 调用。
pub fn filter_cookies_for_delete(
    cookies: &[Value],
    domain_filter: Option<&str>,
) -> Vec<(String, String, String)> {
    let filter = domain_filter
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(|s| s.trim_start_matches('.').to_ascii_lowercase());
    let mut out = Vec::new();
    for c in cookies {
        let name = c["name"].as_str().unwrap_or("").trim();
        let domain = c["domain"].as_str().unwrap_or("").trim();
        let path = c["path"].as_str().unwrap_or("/").trim();
        if name.is_empty() || domain.is_empty() {
            continue;
        }
        if let Some(ref f) = filter {
            let d = domain.trim_start_matches('.').to_ascii_lowercase();
            if !(d == *f || d.ends_with(&format!(".{f}"))) {
                continue;
            }
        }
        out.push((name.to_string(), domain.to_string(), path.to_string()));
    }
    out
}

pub async fn fetch_page_targets(http: &reqwest::Client, base: &str) -> Result<Vec<Value>, String> {
    let resp = http
        .get(format!("{base}/json/list"))
        .send()
        .await
        .map_err(|e| {
            format!(
                "查询 CDP 标签页失败：{}",
                mio_http::format_reqwest_error(&e)
            )
        })?;
    let arr: Vec<Value> = resp.json().await.map_err(|e| {
        format!(
            "解析 CDP 标签页列表失败：{}",
            mio_http::format_reqwest_error(&e)
        )
    })?;
    Ok(arr
        .into_iter()
        .filter(|t| t["type"].as_str().unwrap_or("page") == "page")
        .collect())
}

pub async fn open_blank_target(http: &reqwest::Client, base: &str) -> Result<Value, String> {
    let resp = http
        .put(format!("{base}/json/new?about:blank"))
        .send()
        .await
        .map_err(|e| {
            format!(
                "新建标签页失败：{}",
                mio_http::format_reqwest_error(&e)
            )
        })?;
    if resp.status().is_success() {
        resp.json()
            .await
            .map_err(|e| mio_http::format_reqwest_error(&e))
    } else {
        http.get(format!("{base}/json/new?about:blank"))
            .send()
            .await
            .map_err(|e| mio_http::format_reqwest_error(&e))?
            .json()
            .await
            .map_err(|e| mio_http::format_reqwest_error(&e))
    }
}

pub fn parse_eval_result(res: &Value) -> Result<String, String> {
    if let Some(exc) = res.get("exceptionDetails") {
        return Err(format!("页面脚本异常：{exc}"));
    }
    match res.pointer("/result/value").cloned().unwrap_or(Value::Null) {
        Value::String(s) => Ok(s),
        Value::Null => Ok("null".into()),
        other => Ok(other.to_string()),
    }
}

pub fn decode_cdp_screenshot(res: &Value) -> Result<Vec<u8>, String> {
    let b64 = res
        .get("data")
        .and_then(Value::as_str)
        .ok_or_else(|| "CDP 截图响应缺少 data 字段".to_string())?;
    base64::engine::general_purpose::STANDARD
        .decode(b64.trim())
        .map_err(|e| format!("解码截图 base64 失败：{e}"))
}

pub fn extract_target_ws(picked: &Value) -> Result<(String, String), String> {
    let id = picked["id"].as_str().unwrap_or("").to_string();
    let ws = picked["webSocketDebuggerUrl"]
        .as_str()
        .ok_or_else(|| format!("标签页 {id} 缺少 webSocketDebuggerUrl"))?
        .to_string();
    Ok((id, ws))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn validate_cdp_tab_id_blocks_path_traversal_and_accepts_hex_ids() {
        for bad in [
            "",
            "../new?file:///etc/passwd",
            "../new?file:///C:/Windows/win.ini",
            "abc/def",
            "abc?x=1",
            "abc#frag",
            "abc def",
            "tab\0id",
            &"A".repeat(129),
        ] {
            assert!(
                validate_cdp_tab_id(bad).is_err(),
                "validate_cdp_tab_id must reject {bad:?}"
            );
        }
        assert_eq!(
            validate_cdp_tab_id("9A3F12B4_C5-D6").unwrap(),
            "9A3F12B4_C5-D6"
        );
        assert_eq!(validate_cdp_tab_id(&"F".repeat(128)).unwrap().len(), 128);
    }

    #[test]
    fn cdp_rpc_application_error_distinguishes_protocol_errors_from_transport_drops() {
        assert!(is_cdp_rpc_application_error("CDP Runtime.evaluate 报错：{\"code\":-32000}"));
        assert!(!is_cdp_rpc_application_error("读取 CDP 响应失败：Connection reset"));
        assert!(!is_cdp_rpc_application_error("CDP 连接在收到 Page.navigate 回执前关闭"));
    }
}
