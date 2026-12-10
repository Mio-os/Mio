use mio_model::{ServerEvent, ServerEventEnvelope};
use std::collections::VecDeque;
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};
use tokio::sync::broadcast;

pub const RING_BUFFER_CAPACITY: usize = 1024;

struct BusInner {
    next_seq: i64,
    history: VecDeque<ServerEventEnvelope>,
}

/// 与现役 Kotlin `ServerEventBus` 严格对齐的 1024 槽单调递增事件总线：
/// - 写事件同时落环形历史与 `broadcast` 热通道；
/// - 断线重连带 `Last-Event-ID` 时，缺口仍在 1024 槽内则按序补发并通告 `resumed = true`。
#[derive(Clone)]
pub struct ServerEventBus {
    inner: Arc<Mutex<BusInner>>,
    tx: broadcast::Sender<ServerEventEnvelope>,
}

impl Default for ServerEventBus {
    fn default() -> Self {
        Self::new()
    }
}

impl ServerEventBus {
    pub fn new() -> Self {
        let (tx, _) = broadcast::channel(RING_BUFFER_CAPACITY);
        Self {
            inner: Arc::new(Mutex::new(BusInner {
                next_seq: 1,
                history: VecDeque::with_capacity(RING_BUFFER_CAPACITY),
            })),
            tx,
        }
    }

    pub fn publish(&self, event: ServerEvent) -> ServerEventEnvelope {
        let envelope = {
            let mut guard = self.inner.lock().expect("event bus lock poisoned");
            let seq = guard.next_seq;
            guard.next_seq += 1;
            let env = ServerEventEnvelope {
                seq,
                timestamp_ms: now_epoch_ms(),
                event,
            };
            if guard.history.len() >= RING_BUFFER_CAPACITY {
                guard.history.pop_front();
            }
            guard.history.push_back(env.clone());
            env
        };
        let _ = self.tx.send(envelope.clone());
        envelope
    }

    pub fn invalidate(&self, scope: &str, id: Option<String>) -> ServerEventEnvelope {
        self.publish(ServerEvent::Invalidate {
            scope: scope.to_string(),
            id,
            reply_id: None,
            message: None,
            versions: None,
        })
    }

    /// 返回 `(能否无损续传, 需补发的历史事件列表, 实时广播接收器)`。
    pub fn subscribe(
        &self,
        after_seq: Option<i64>,
    ) -> (
        bool,
        Vec<ServerEventEnvelope>,
        broadcast::Receiver<ServerEventEnvelope>,
    ) {
        let guard = self.inner.lock().expect("event bus lock poisoned");
        let rx = self.tx.subscribe();
        let Some(last) = after_seq.filter(|&v| v > 0) else {
            return (false, Vec::new(), rx);
        };
        let oldest = guard.history.front().map(|e| e.seq);
        let latest = guard.next_seq - 1;
        if last >= latest {
            return (true, Vec::new(), rx);
        }
        let can_resume = oldest.map(|o| last + 1 >= o).unwrap_or(true);
        if !can_resume {
            return (false, Vec::new(), rx);
        }
        let replay = guard
            .history
            .iter()
            .filter(|e| e.seq > last)
            .cloned()
            .collect();
        (true, replay, rx)
    }
}

pub fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn replays_missed_events_within_ring_window() {
        let bus = ServerEventBus::new();
        let e1 = bus.invalidate("sessions", Some("s1".into()));
        let e2 = bus.invalidate("messages", Some("s1".into()));
        assert_eq!(e1.seq, 1);
        assert_eq!(e2.seq, 2);

        let (resumed, replay, _rx) = bus.subscribe(Some(1));
        assert!(resumed);
        assert_eq!(replay.len(), 1);
        assert_eq!(replay[0].seq, 2);
    }
}
