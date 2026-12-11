//! 插件轻量 WebSocket 双向桥（基于 `tokio-tungstenite`，支持插件主动发送消息并拉取回包）。

use futures_util::{SinkExt, StreamExt};
use std::time::Duration;
use tokio_tungstenite::tungstenite::Message;

/// 建立单次 WebSocket 交互：连接目标 `ws://` / `wss://`，可选发送文本帧，等待首条文本回包。
pub async fn ws_exchange(
    url: &str,
    outbound_text: Option<&str>,
    timeout_ms: u64,
) -> Result<Option<String>, String> {
    if !url.starts_with("ws://") && !url.starts_with("wss://") {
        return Err("仅允许 ws:// 或 wss:// 协议。".into());
    }
    let timeout = Duration::from_millis(timeout_ms.clamp(500, 30_000));
    let (mut ws, _) = tokio::time::timeout(timeout, tokio_tungstenite::connect_async(url))
        .await
        .map_err(|_| "WebSocket 连接超时".to_string())?
        .map_err(|e| format!("WebSocket 连接失败：{e}"))?;

    if let Some(msg) = outbound_text {
        ws.send(Message::Text(msg.to_string().into()))
            .await
            .map_err(|e| format!("WebSocket 发送失败：{e}"))?;
    }

    let reply = tokio::time::timeout(timeout, async {
        while let Some(frame) = ws.next().await {
            match frame {
                Ok(Message::Text(t)) => return Ok(Some(t.to_string())),
                Ok(Message::Close(_)) => return Ok(None),
                Ok(_) => {}
                Err(e) => return Err(format!("WebSocket 接收异常：{e}")),
            }
        }
        Ok(None)
    })
    .await
    .map_err(|_| "WebSocket 等待回复超时".to_string())??;

    let _ = ws.close(None).await;
    Ok(reply)
}
