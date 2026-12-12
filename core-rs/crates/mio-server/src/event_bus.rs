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

/// 事件总线订阅结果：与 JVM `ServerEventBus.kt` 断线续传/越界全量失效语义完全对齐。
pub struct SubscribeResult {
    pub resumed: bool,
    pub need_full_invalidate: bool,
    pub latest_seq: i64,
    pub replay: Vec<ServerEventEnvelope>,
    pub rx: broadcast::Receiver<ServerEventEnvelope>,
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
        // broadcast::Sender::send 为无锁 O(1) 写入；必须在锁内发送，确保并发发布时线上 seq 严格单调递增且与 subscribe_resync 线性一致
        let _ = self.tx.send(env.clone());
        env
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

    /// 完整续传判定（对齐 JVM `ServerEventBus.kt`）：
    /// - 首次连接（`after_seq` 为空或 <= 0）：`resumed = false, need_full_invalidate = false`；
    /// - 服务端重启导致 `last > latest`：强制 `need_full_invalidate = true`；
    /// - 环形缓冲溢出导致 `last + 1 < oldest`：强制 `need_full_invalidate = true`；
    /// - 缺口仍在 1024 槽内：`resumed = true` 并按序补发。
    pub fn latest_seq(&self) -> i64 {
        let guard = self.inner.lock().expect("event bus lock poisoned");
        (guard.next_seq - 1).max(0)
    }

    pub fn subscribe_resync(&self, after_seq: Option<i64>) -> SubscribeResult {
        let guard = self.inner.lock().expect("event bus lock poisoned");
        let rx = self.tx.subscribe();
        let latest = (guard.next_seq - 1).max(0);
        let Some(last) = after_seq.filter(|&v| v > 0) else {
            return SubscribeResult {
                resumed: false,
                need_full_invalidate: false,
                latest_seq: latest,
                replay: Vec::new(),
                rx,
            };
        };
        let oldest = guard.history.front().map(|e| e.seq);
        if last > latest {
            // 服务端已重启（新进程 seq 回到起点），必须通知客户端全量刷新并推进 Last-Event-ID
            return SubscribeResult {
                resumed: true,
                need_full_invalidate: true,
                latest_seq: latest,
                replay: Vec::new(),
                rx,
            };
        }
        if last == latest {
            return SubscribeResult {
                resumed: true,
                need_full_invalidate: false,
                latest_seq: latest,
                replay: Vec::new(),
                rx,
            };
        }
        let can_resume = oldest.map(|o| last + 1 >= o).unwrap_or(true);
        if !can_resume {
            return SubscribeResult {
                resumed: true,
                need_full_invalidate: true,
                latest_seq: latest,
                replay: Vec::new(),
                rx,
            };
        }
        let replay = guard
            .history
            .iter()
            .filter(|e| e.seq > last)
            .cloned()
            .collect();
        SubscribeResult {
            resumed: true,
            need_full_invalidate: false,
            latest_seq: latest,
            replay,
            rx,
        }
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
        let res = self.subscribe_resync(after_seq);
        (res.resumed, res.replay, res.rx)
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

    #[test]
    fn concurrent_publishers_deliver_strictly_monotonic_seqs() {
        let bus = ServerEventBus::new();
        let (_, _, mut rx) = bus.subscribe(None);
        std::thread::scope(|s| {
            for t in 0..8 {
                let b = bus.clone();
                s.spawn(move || {
                    for i in 0..64 {
                        b.invalidate("messages", Some(format!("s-{t}-{i}")));
                    }
                });
            }
        });
        let mut prev = 0i64;
        let mut count = 0usize;
        while let Ok(env) = rx.try_recv() {
            assert!(
                env.seq > prev,
                "non-monotonic seq detected: {} followed by {}",
                prev,
                env.seq
            );
            prev = env.seq;
            count += 1;
        }
        assert_eq!(count, 8 * 64);
    }
}
