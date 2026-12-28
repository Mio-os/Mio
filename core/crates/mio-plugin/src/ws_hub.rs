//! 通用托管 WebSocket 长连接中心（`PluginWebSocketHub`，对齐 JVM `PluginWebSocketHub`）：
//! - 按 `(pluginId, connectionId)` 隔离，单插件最多 4 条长连接；
//! - 代次令牌（`generation`）屏蔽已关闭/被替换旧连接的迟到回调；
//! - 校验 `ws` 权限与可选域名白名单；帧与生命周期事件统一发出 `PluginWsEvent` 交 `PluginDaemonRunner` 串行派发；
//! - 插件停用、卸载或改配置时调用 `disconnect_all(plugin_id)` 一键释放全部长连接。

use crate::host_bridge::validate_url_permission;
use futures_util::{SinkExt, StreamExt};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, HashMap};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::sync::mpsc;
use tokio_tungstenite::tungstenite::client::IntoClientRequest;
use tokio_tungstenite::tungstenite::http::{HeaderName, HeaderValue};
use tokio_tungstenite::tungstenite::protocol::frame::coding::CloseCode;
use tokio_tungstenite::tungstenite::protocol::{CloseFrame, WebSocketConfig};
use tokio_tungstenite::tungstenite::Message;

pub const MAX_CONNECTIONS_PER_PLUGIN: usize = 4;
pub const WS_CMD_QUEUE_CAPACITY: usize = 256;
pub const WS_CONNECT_TIMEOUT: Duration = Duration::from_secs(20);
pub const WS_CONTROL_SEND_TIMEOUT: Duration = Duration::from_secs(2);
pub const WS_MAX_MESSAGE_BYTES: usize = 4 * 1024 * 1024;
pub const WS_MAX_FRAME_BYTES: usize = 2 * 1024 * 1024;

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginWsConnectRequest {
    pub url: String,
    #[serde(default)]
    pub headers: BTreeMap<String, String>,
    #[serde(default = "default_conn_id")]
    pub connection_id: String,
}

fn default_conn_id() -> String {
    "default".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginWsStatus {
    pub connection_id: String,
    pub url: String,
    pub connected: bool,
    pub state: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub last_error: Option<String>,
}

/// 托管长连接产出的标准化信号事件（定向路由给所属插件的 `onEvent`）。
#[derive(Debug, Clone)]
pub struct PluginWsEvent {
    pub plugin_id: String,
    pub event_name: &'static str,
    pub connection_id: String,
    pub payload: serde_json::Value,
}

enum WsCommand {
    SendText(String),
    Close { code: u16, reason: String },
}

struct ActiveConn {
    generation: u64,
    url: String,
    state: String,
    connected: bool,
    last_error: Option<String>,
    cmd_tx: mpsc::Sender<WsCommand>,
    cancel: tokio_util::sync::CancellationToken,
}

/// 进程级插件长连接托管中心。
#[derive(Clone)]
pub struct PluginWebSocketHub {
    conns: Arc<Mutex<HashMap<(String, String), ActiveConn>>>,
    next_gen: Arc<AtomicU64>,
    event_tx: Arc<Mutex<Option<mpsc::Sender<PluginWsEvent>>>>,
}

impl Default for PluginWebSocketHub {
    fn default() -> Self {
        Self::new()
    }
}

impl PluginWebSocketHub {
    pub fn new() -> Self {
        Self {
            conns: Arc::new(Mutex::new(HashMap::new())),
            next_gen: Arc::new(AtomicU64::new(1)),
            event_tx: Arc::new(Mutex::new(None)),
        }
    }

    pub fn set_event_sink(&self, tx: mpsc::Sender<PluginWsEvent>) {
        if let Ok(mut g) = self.event_tx.lock() {
            *g = Some(tx);
        }
    }

    fn emit(&self, ev: PluginWsEvent) {
        if let Ok(g) = self.event_tx.lock() {
            if let Some(tx) = g.as_ref() {
                if let Err(mpsc::error::TrySendError::Full(dropped)) = tx.try_send(ev) {
                    tracing::warn!(
                        plugin_id = %dropped.plugin_id,
                        event = dropped.event_name,
                        "plugin ws event queue full, dropping event to prevent OOM"
                    );
                }
            }
        }
    }

    pub async fn connect(
        &self,
        plugin_id: &str,
        permissions: &[String],
        req: PluginWsConnectRequest,
    ) -> Result<PluginWsStatus, String> {
        let parsed = validate_url_permission(permissions, "ws", &req.url, &["ws", "wss"])?;
        crate::ssrf::validate_resolved_dns_ssrf(&parsed, permissions, "ws").await?;
        let conn_id = if req.connection_id.trim().is_empty() {
            "default".to_string()
        } else {
            req.connection_id.trim().to_string()
        };

        // 限制单插件最多 4 条独立连接
        {
            let guard = self.conns.lock().expect("ws hub lock poisoned");
            let existing_key = (plugin_id.to_string(), conn_id.clone());
            if !guard.contains_key(&existing_key) {
                let count = guard.keys().filter(|(pid, _)| pid == plugin_id).count();
                if count >= MAX_CONNECTIONS_PER_PLUGIN {
                    return Err(format!(
                        "单个插件最多维持 {MAX_CONNECTIONS_PER_PLUGIN} 条 WebSocket 长连接"
                    ));
                }
            }
        }

        let mut ws_req = parsed
            .as_str()
            .into_client_request()
            .map_err(|e| format!("构造 WebSocket 请求失败：{e}"))?;
        for (k, v) in &req.headers {
            if let (Ok(hn), Ok(hv)) = (
                HeaderName::from_bytes(k.as_bytes()),
                HeaderValue::from_str(v),
            ) {
                ws_req.headers_mut().insert(hn, hv);
            }
        }

        let mut ws_cfg = WebSocketConfig::default();
        ws_cfg.max_message_size = Some(WS_MAX_MESSAGE_BYTES);
        ws_cfg.max_frame_size = Some(WS_MAX_FRAME_BYTES);
        let (stream, _) = tokio::time::timeout(
            WS_CONNECT_TIMEOUT,
            tokio_tungstenite::connect_async_with_config(ws_req, Some(ws_cfg), false),
        )
        .await
        .map_err(|_| format!("WebSocket 连接超时（>{}s）", WS_CONNECT_TIMEOUT.as_secs()))?
        .map_err(|e| format!("WebSocket 连接失败：{e}"))?;

        let gen = self.next_gen.fetch_add(1, Ordering::Relaxed);
        let (cmd_tx, mut cmd_rx) = mpsc::channel::<WsCommand>(WS_CMD_QUEUE_CAPACITY);
        let cancel = tokio_util::sync::CancellationToken::new();
        let cancel_worker = cancel.clone();
        let key = (plugin_id.to_string(), conn_id.clone());
        let url_str = parsed.to_string();

        // 若存在旧连接，关闭之并替换为新代次；并在锁内复检并发上限，杜绝并发 connect 绕过配额
        {
            let mut guard = self.conns.lock().expect("ws hub lock poisoned");
            if !guard.contains_key(&key) {
                let count = guard.keys().filter(|(pid, _)| pid == plugin_id).count();
                if count >= MAX_CONNECTIONS_PER_PLUGIN {
                    return Err(format!(
                        "单个插件最多维持 {MAX_CONNECTIONS_PER_PLUGIN} 条 WebSocket 长连接"
                    ));
                }
            }
            if let Some(old) = guard.remove(&key) {
                let _ = old.cmd_tx.try_send(WsCommand::Close {
                    code: 1000,
                    reason: "replaced".to_string(),
                });
                old.cancel.cancel();
            }
            guard.insert(
                key.clone(),
                ActiveConn {
                    generation: gen,
                    url: url_str.clone(),
                    state: "open".to_string(),
                    connected: true,
                    last_error: None,
                    cmd_tx,
                    cancel,
                },
            );
        }

        self.emit(PluginWsEvent {
            plugin_id: plugin_id.to_string(),
            event_name: "ws.open",
            connection_id: conn_id.clone(),
            payload: serde_json::json!({
                "connectionId": conn_id,
                "url": url_str,
            }),
        });

        let hub = self.clone();
        let pid_owned = plugin_id.to_string();
        let cid_owned = conn_id.clone();
        tokio::spawn(async move {
            let (mut write, mut read) = stream.split();
            let mut close_code: u16 = 1000;
            let mut close_reason = String::new();
            let mut err_msg: Option<String> = None;

            loop {
                tokio::select! {
                    biased;
                    _ = cancel_worker.cancelled() => {
                        let _ = tokio::time::timeout(
                            WS_CONTROL_SEND_TIMEOUT,
                            write.send(Message::Close(Some(CloseFrame {
                                code: CloseCode::Normal,
                                reason: "closed".into(),
                            }))),
                        )
                        .await;
                        break;
                    }
                    maybe_cmd = cmd_rx.recv() => {
                        match maybe_cmd {
                            Some(WsCommand::SendText(txt)) => {
                                if let Err(e) = write.send(Message::Text(txt.into())).await {
                                    err_msg = Some(e.to_string());
                                    break;
                                }
                            }
                            Some(WsCommand::Close { code, reason }) => {
                                close_code = code;
                                close_reason = reason.clone();
                                let _ = tokio::time::timeout(
                                    WS_CONTROL_SEND_TIMEOUT,
                                    write.send(Message::Close(Some(CloseFrame {
                                        code: CloseCode::from(code),
                                        reason: reason.into(),
                                    }))),
                                )
                                .await;
                                break;
                            }
                            None => break,
                        }
                    }
                    maybe_frame = read.next() => {
                        match maybe_frame {
                            Some(Ok(Message::Text(txt))) => {
                                if hub.is_current_generation(&pid_owned, &cid_owned, gen) {
                                    hub.emit(PluginWsEvent {
                                        plugin_id: pid_owned.clone(),
                                        event_name: "ws.message",
                                        connection_id: cid_owned.clone(),
                                        payload: serde_json::json!({
                                            "connectionId": cid_owned,
                                            "data": txt.to_string(),
                                            "text": txt.to_string(),
                                        }),
                                    });
                                }
                            }
                            Some(Ok(Message::Ping(p))) => {
                                let _ = tokio::time::timeout(
                                    WS_CONTROL_SEND_TIMEOUT,
                                    write.send(Message::Pong(p)),
                                )
                                .await;
                            }
                            Some(Ok(Message::Close(frame))) => {
                                if let Some(f) = frame {
                                    close_code = u16::from(f.code);
                                    close_reason = f.reason.to_string();
                                }
                                break;
                            }
                            Some(Ok(_)) => {}
                            Some(Err(e)) => {
                                err_msg = Some(e.to_string());
                                break;
                            }
                            None => break,
                        }
                    }
                }
            }

            // 仅当本连接仍是当前代次时才移除槽位（立即释放 4 连接配额防永久耗尽与表泄漏）并广播关闭/错误事件
            let is_current = {
                let mut guard = hub.conns.lock().expect("ws hub lock poisoned");
                let key = (pid_owned.clone(), cid_owned.clone());
                if guard.get(&key).is_some_and(|c| c.generation == gen) {
                    guard.remove(&key);
                    true
                } else {
                    false
                }
            };

            if is_current {
                if let Some(err) = err_msg {
                    hub.emit(PluginWsEvent {
                        plugin_id: pid_owned.clone(),
                        event_name: "ws.error",
                        connection_id: cid_owned.clone(),
                        payload: serde_json::json!({
                            "connectionId": cid_owned,
                            "error": err,
                        }),
                    });
                }
                hub.emit(PluginWsEvent {
                    plugin_id: pid_owned,
                    event_name: "ws.closed",
                    connection_id: cid_owned.clone(),
                    payload: serde_json::json!({
                        "connectionId": cid_owned,
                        "code": close_code,
                        "reason": close_reason,
                    }),
                });
            }
        });

        Ok(PluginWsStatus {
            connection_id: conn_id,
            url: url_str,
            connected: true,
            state: "open".to_string(),
            last_error: None,
        })
    }

    fn is_current_generation(&self, plugin_id: &str, conn_id: &str, gen: u64) -> bool {
        self.conns
            .lock()
            .ok()
            .and_then(|g| {
                g.get(&(plugin_id.to_string(), conn_id.to_string()))
                    .map(|c| c.generation == gen)
            })
            .unwrap_or(false)
    }

    pub fn send(&self, plugin_id: &str, conn_id: &str, text: String) -> bool {
        let cid = if conn_id.trim().is_empty() {
            "default"
        } else {
            conn_id.trim()
        };
        let guard = self.conns.lock().expect("ws hub lock poisoned");
        guard
            .get(&(plugin_id.to_string(), cid.to_string()))
            .filter(|c| c.connected)
            .is_some_and(|c| c.cmd_tx.try_send(WsCommand::SendText(text)).is_ok())
    }

    pub fn close(&self, plugin_id: &str, conn_id: &str, code: u16, reason: String) -> bool {
        let cid = if conn_id.trim().is_empty() {
            "default"
        } else {
            conn_id.trim()
        };
        let mut guard = self.conns.lock().expect("ws hub lock poisoned");
        if let Some(conn) = guard.remove(&(plugin_id.to_string(), cid.to_string())) {
            let _ = conn.cmd_tx.try_send(WsCommand::Close { code, reason });
            conn.cancel.cancel();
            true
        } else {
            false
        }
    }

    pub fn disconnect_all(&self, plugin_id: &str) {
        let mut guard = self.conns.lock().expect("ws hub lock poisoned");
        let keys: Vec<(String, String)> = guard
            .keys()
            .filter(|(pid, _)| pid == plugin_id)
            .cloned()
            .collect();
        for k in keys {
            if let Some(conn) = guard.remove(&k) {
                let _ = conn.cmd_tx.try_send(WsCommand::Close {
                    code: 1000,
                    reason: "plugin stopped".to_string(),
                });
                conn.cancel.cancel();
            }
        }
    }

    pub fn status(&self, plugin_id: &str, conn_id: &str) -> PluginWsStatus {
        let cid = if conn_id.trim().is_empty() {
            "default"
        } else {
            conn_id.trim()
        };
        let guard = self.conns.lock().expect("ws hub lock poisoned");
        guard
            .get(&(plugin_id.to_string(), cid.to_string()))
            .map(|c| PluginWsStatus {
                connection_id: cid.to_string(),
                url: c.url.clone(),
                connected: c.connected,
                state: c.state.clone(),
                last_error: c.last_error.clone(),
            })
            .unwrap_or_else(|| PluginWsStatus {
                connection_id: cid.to_string(),
                url: String::new(),
                connected: false,
                state: "closed".to_string(),
                last_error: None,
            })
    }

    pub fn list(&self, plugin_id: &str) -> Vec<PluginWsStatus> {
        let guard = self.conns.lock().expect("ws hub lock poisoned");
        guard
            .iter()
            .filter(|((pid, _), _)| pid == plugin_id)
            .map(|((_, cid), c)| PluginWsStatus {
                connection_id: cid.clone(),
                url: c.url.clone(),
                connected: c.connected,
                state: c.state.clone(),
                last_error: c.last_error.clone(),
            })
            .collect()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bounded_cmd_queue_rejects_overflow_and_close_still_cancels() {
        let hub = PluginWebSocketHub::new();
        let (cmd_tx, _cmd_rx) = mpsc::channel(WS_CMD_QUEUE_CAPACITY);
        let cancel = tokio_util::sync::CancellationToken::new();
        {
            let mut guard = hub.conns.lock().expect("ws hub lock poisoned");
            guard.insert(
                ("p1".to_string(), "c1".to_string()),
                ActiveConn {
                    generation: 1,
                    url: "wss://example.com/ws".to_string(),
                    connected: true,
                    state: "open".to_string(),
                    last_error: None,
                    cmd_tx,
                    cancel: cancel.clone(),
                },
            );
        }

        // Fill outbound command queue to exact bounded capacity
        for i in 0..WS_CMD_QUEUE_CAPACITY {
            assert!(
                hub.send("p1", "c1", format!("msg-{i}")),
                "send #{i} within bounded capacity should succeed"
            );
        }
        // Overflow must fail fast without blocking or growing unboundedly
        assert!(
            !hub.send("p1", "c1", "overflow".to_string()),
            "send beyond WS_CMD_QUEUE_CAPACITY must return false"
        );

        // Even with a 100% saturated command queue, close() must still cancel and remove the slot
        assert!(hub.close("p1", "c1", 1000, "bye".to_string()));
        assert!(cancel.is_cancelled());
        assert!(!hub.status("p1", "c1").connected);
    }

    #[test]
    fn bounded_event_sink_drops_excess_without_blocking() {
        let hub = PluginWebSocketHub::new();
        let (tx, mut rx) = mpsc::channel(2);
        hub.set_event_sink(tx);
        for i in 0..10 {
            hub.emit(PluginWsEvent {
                plugin_id: "p1".to_string(),
                event_name: "ws.message",
                connection_id: "c1".to_string(),
                payload: serde_json::json!({ "idx": i }),
            });
        }
        let mut received = 0;
        while rx.try_recv().is_ok() {
            received += 1;
        }
        assert_eq!(received, 2);
    }
}
