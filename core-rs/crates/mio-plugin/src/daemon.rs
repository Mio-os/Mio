//! 统一信号灯插件守护调度器（`PluginDaemonRunner`，对齐 JVM `PluginDaemonRunner` + `UnifiedSignalBridge`）：
//! - 管理所有声明了 `manifest.runtime` 的已启用插件（`onStart` / `onPoll` ≥500ms / `onEvent`）；
//! - 每插件独立 FIFO 队列严格串行派发事件，防止并发写脏 `mio.kv`，不同插件间完全并行；
//! - 严格隐私隔离：无 `messages.read` 权限的插件仅接收 `initiated_by_self == true` 的回合/输出信号；
//!   `ws.*` 仅定向发给所属插件；`session.*` 要求 `sessions.read`/`sessions.write`；
//!   `custom.*` 广播受最大嵌套深度 4 防环护栏保护。

use crate::host_bridge::has_permission;
use crate::quickjs_engine::{PluginInvokeOptions, QuickJsPluginRuntime, DEFAULT_TIMEOUT_MS, MAX_TIMEOUT_MS};
use crate::store::PluginStore;
use crate::ws_hub::{PluginWebSocketHub, PluginWsEvent};
use mio_model::InstalledPluginDto;
use serde::{Deserialize, Serialize};
use serde_json::{json, Map, Value};
use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use tokio::sync::mpsc;
use tokio_util::sync::CancellationToken;

pub const MAX_CUSTOM_EVENT_DEPTH: u8 = 4;
pub const MIN_POLL_INTERVAL_MS: u64 = 500;

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginRuntimeSpec {
    #[serde(default)]
    pub on_start: Option<String>,
    #[serde(default)]
    pub on_poll: Option<String>,
    #[serde(default)]
    pub poll_interval_ms: Option<u64>,
    #[serde(default)]
    pub on_event: Option<String>,
    #[serde(default)]
    pub events: Vec<String>,
}

/// 统一轻信号事件信封（与 JVM `PluginSignalEvents` 字段语义一致）。
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginSignalEvent {
    pub seq: u64,
    pub timestamp: i64,
    pub event: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub target_plugin_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub initiated_by_plugin_id: Option<String>,
    #[serde(default)]
    pub depth: u8,
    pub payload: Value,
}

/// 检查信号名是否匹配订阅规则（支持精确灯号、前缀通配如 `turn.*` / `ws.*` / `custom.order.*` 以及 `*`）。
pub fn matches_signal_pattern(pattern: &str, event_name: &str) -> bool {
    let p = pattern.trim();
    if p.is_empty() {
        return false;
    }
    if p == "*" || p == event_name {
        return true;
    }
    if let Some(prefix) = p.strip_suffix(".*") {
        return event_name == prefix || event_name.starts_with(&format!("{prefix}."));
    }
    if let Some(prefix) = p.strip_suffix('*') {
        return event_name.starts_with(prefix);
    }
    false
}

/// 隐私隔离门禁：决定指定插件是否有权接收某条信号。
pub fn plugin_can_receive_signal(
    plugin_id: &str,
    permissions: &[String],
    subscriptions: &[String],
    signal: &PluginSignalEvent,
) -> bool {
    if !subscriptions
        .iter()
        .any(|pat| matches_signal_pattern(pat, &signal.event))
    {
        return false;
    }
    if let Some(target) = signal.target_plugin_id.as_deref() {
        if target != plugin_id {
            return false;
        }
    }
    if signal.event.starts_with("ws.") {
        return has_permission(permissions, "ws")
            && signal.target_plugin_id.as_deref() == Some(plugin_id);
    }
    if signal.event.starts_with("session.") {
        return has_permission(permissions, "sessions.read")
            || has_permission(permissions, "sessions.write");
    }
    if signal.event.starts_with("custom.") {
        return signal.depth <= MAX_CUSTOM_EVENT_DEPTH;
    }
    // 回合/工具/输出信号：未授权 messages.read 时仅接收本插件发起的请求信号
    let initiated_by_self = signal.initiated_by_plugin_id.as_deref() == Some(plugin_id);
    initiated_by_self || has_permission(permissions, "messages.read")
}

pub const PLUGIN_EVENT_QUEUE_CAPACITY: usize = 512;

struct RunningPluginWorker {
    cancel: CancellationToken,
    event_tx: mpsc::Sender<PluginSignalEvent>,
    permissions: Vec<String>,
    subscriptions: Vec<String>,
    worker_fingerprint: String,
}

fn compute_worker_fingerprint(plugin: &InstalledPluginDto, spec: &PluginRuntimeSpec) -> String {
    use sha2::{Digest, Sha256};
    let mut h = Sha256::new();
    h.update(plugin.dir_path.as_bytes());
    h.update(b"\0");
    h.update(plugin.script.as_bytes());
    h.update(b"\0");
    if let Some(ref m) = plugin.manifest {
        h.update(m.entry.as_bytes());
        h.update(b"\0");
        let mut perms = m.permissions.clone();
        perms.sort();
        for p in perms {
            h.update(p.as_bytes());
            h.update(b",");
        }
    }
    h.update(b"\0");
    for opt in [&spec.on_start, &spec.on_poll, &spec.on_event] {
        if let Some(s) = opt {
            h.update(s.as_bytes());
        }
        h.update(b"\0");
    }
    h.update(spec.poll_interval_ms.unwrap_or(0).to_le_bytes());
    h.update(b"\0");
    for ev in &spec.events {
        h.update(ev.as_bytes());
        h.update(b",");
    }
    format!("{:x}", h.finalize())
}

/// 插件后台守护与事件队列总控器。
#[derive(Clone)]
pub struct PluginDaemonRunner {
    store: Arc<PluginStore>,
    runtime: QuickJsPluginRuntime,
    ws_hub: PluginWebSocketHub,
    workers: Arc<Mutex<HashMap<String, RunningPluginWorker>>>,
    current_depths: Arc<Mutex<HashMap<String, u8>>>,
    ws_rx_slot: Arc<Mutex<Option<mpsc::Receiver<PluginWsEvent>>>>,
    seq: Arc<AtomicU64>,
}

impl PluginDaemonRunner {
    pub fn new(
        store: Arc<PluginStore>,
        runtime: QuickJsPluginRuntime,
        ws_hub: PluginWebSocketHub,
    ) -> Self {
        let (ws_tx, ws_rx) = mpsc::channel::<PluginWsEvent>(PLUGIN_EVENT_QUEUE_CAPACITY);
        ws_hub.set_event_sink(ws_tx);
        let runner = Self {
            store,
            runtime,
            ws_hub,
            workers: Arc::new(Mutex::new(HashMap::new())),
            current_depths: Arc::new(Mutex::new(HashMap::new())),
            ws_rx_slot: Arc::new(Mutex::new(Some(ws_rx))),
            seq: Arc::new(AtomicU64::new(1)),
        };
        runner.ensure_ws_forwarder();
        runner
    }

    fn ensure_ws_forwarder(&self) {
        let Ok(handle) = tokio::runtime::Handle::try_current() else {
            return;
        };
        let maybe_rx = self
            .ws_rx_slot
            .lock()
            .expect("plugin daemon ws_rx lock poisoned")
            .take();
        if let Some(mut ws_rx) = maybe_rx {
            let r_clone = self.clone();
            handle.spawn(async move {
                while let Some(ev) = ws_rx.recv().await {
                    r_clone.publish_ws_event(ev);
                }
            });
        }
    }

    pub fn ws_hub(&self) -> &PluginWebSocketHub {
        &self.ws_hub
    }

    pub fn current_event_depth(&self, plugin_id: &str) -> u8 {
        self.current_depths
            .lock()
            .ok()
            .and_then(|m| m.get(plugin_id).copied())
            .unwrap_or(0)
    }

    fn next_seq(&self) -> u64 {
        self.seq.fetch_add(1, Ordering::Relaxed)
    }

    fn now_ms() -> i64 {
        SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_millis() as i64)
            .unwrap_or(0)
    }

    /// 广播统一信号灯事件至所有匹配且通过隐私隔离门禁的插件 FIFO 队列。
    pub fn publish_signal(
        &self,
        event_name: impl Into<String>,
        payload: Value,
        initiated_by_plugin_id: Option<String>,
        target_plugin_id: Option<String>,
        depth: u8,
    ) -> Result<u64, String> {
        let ev_name = event_name.into();
        if ev_name.starts_with("custom.") && depth > MAX_CUSTOM_EVENT_DEPTH {
            return Err(format!(
                "custom.* 事件嵌套深度超过上限（{MAX_CUSTOM_EVENT_DEPTH}），已阻断防环"
            ));
        }
        let seq = self.next_seq();
        let signal = PluginSignalEvent {
            seq,
            timestamp: Self::now_ms(),
            event: ev_name,
            target_plugin_id,
            initiated_by_plugin_id,
            depth,
            payload,
        };
        let guard = self.workers.lock().expect("plugin daemon lock poisoned");
        for (pid, worker) in guard.iter() {
            if plugin_can_receive_signal(pid, &worker.permissions, &worker.subscriptions, &signal) {
                if let Err(mpsc::error::TrySendError::Full(_)) = worker.event_tx.try_send(signal.clone()) {
                    tracing::warn!(
                        plugin_id = %pid,
                        event = %signal.event,
                        "plugin signal queue full, dropping event to prevent OOM"
                    );
                }
            }
        }
        Ok(seq)
    }

    fn publish_ws_event(&self, ev: PluginWsEvent) {
        let _ = self.publish_signal(
            ev.event_name,
            ev.payload,
            Some(ev.plugin_id.clone()),
            Some(ev.plugin_id),
            0,
        );
    }

    /// 同步所有已安装插件的守护工作协程：启动新启用且声明 `runtime` 的插件，停止已停用/卸载的插件。
    pub fn reconcile(&self) {
        self.ensure_ws_forwarder();
        let installed = self.store.list();
        let mut desired: HashMap<String, (InstalledPluginDto, PluginRuntimeSpec)> = HashMap::new();
        for p in installed {
            if !p.enabled {
                continue;
            }
            let Some(ref m) = p.manifest else {
                continue;
            };
            if !has_permission(&m.permissions, "runtime") {
                continue;
            }
            let Some(ref rt_val) = m.runtime else {
                continue;
            };
            if let Ok(spec) = serde_json::from_value::<PluginRuntimeSpec>(rt_val.clone()) {
                desired.insert(m.id.clone(), (p, spec));
            }
        }

        let to_stop: Vec<String> = {
            let guard = self.workers.lock().expect("plugin daemon lock poisoned");
            guard
                .keys()
                .filter(|pid| !desired.contains_key(*pid))
                .cloned()
                .collect()
        };
        for pid in to_stop {
            self.stop_plugin(&pid);
        }

        for (pid, (plugin, spec)) in desired {
            let next_fp = compute_worker_fingerprint(&plugin, &spec);
            let existing_fp = self
                .workers
                .lock()
                .expect("plugin daemon lock poisoned")
                .get(&pid)
                .map(|w| w.worker_fingerprint.clone());
            match existing_fp {
                Some(cur_fp) if cur_fp == next_fp => {}
                Some(_) => {
                    self.stop_plugin(&pid);
                    self.start_plugin(plugin, spec, next_fp);
                }
                None => {
                    self.start_plugin(plugin, spec, next_fp);
                }
            }
        }
    }

    pub fn stop_plugin(&self, plugin_id: &str) {
        let removed = self
            .workers
            .lock()
            .expect("plugin daemon lock poisoned")
            .remove(plugin_id);
        if let Some(worker) = removed {
            worker.cancel.cancel();
        }
        self.ws_hub.disconnect_all(plugin_id);
        self.runtime.evict(plugin_id);
    }

    pub fn restart_plugin(&self, plugin_id: &str) {
        self.stop_plugin(plugin_id);
        self.reconcile();
    }

    /// 优雅停止全部运行中的插件守护任务并释放对应 WebSocket 与 QuickJS 上下文。
    pub fn stop_all(&self) {
        let ids: Vec<String> = self
            .workers
            .lock()
            .map(|g| g.keys().cloned().collect())
            .unwrap_or_default();
        for pid in ids {
            self.stop_plugin(&pid);
        }
    }

    fn start_plugin(
        &self,
        plugin: InstalledPluginDto,
        spec: PluginRuntimeSpec,
        worker_fingerprint: String,
    ) {
        let Some(manifest) = plugin.manifest.clone() else {
            return;
        };
        let pid = manifest.id.clone();
        let perms = manifest.permissions.clone();
        let entry = manifest.entry.clone();
        let dir = PathBuf::from(&plugin.dir_path);
        let cancel = CancellationToken::new();
        let (event_tx, mut event_rx) = mpsc::channel::<PluginSignalEvent>(PLUGIN_EVENT_QUEUE_CAPACITY);

        {
            let mut guard = self.workers.lock().expect("plugin daemon lock poisoned");
            guard.insert(
                pid.clone(),
                RunningPluginWorker {
                    cancel: cancel.clone(),
                    event_tx,
                    permissions: perms.clone(),
                    subscriptions: spec.events.clone(),
                    worker_fingerprint,
                },
            );
        }

        let store = Arc::clone(&self.store);
        let runtime = self.runtime.clone();
        let current_depths = Arc::clone(&self.current_depths);
        let cancel_worker = cancel.clone();

        tokio::spawn(async move {
            let invoke_once = |handler: String, args: Map<String, Value>, timeout_ms: u64| {
                let store_c = Arc::clone(&store);
                let runtime_c = runtime.clone();
                let pid_c = pid.clone();
                let perms_c = perms.clone();
                let dir_c = dir.clone();
                let entry_c = entry.clone();
                let cancel_c = cancel_worker.clone();
                async move {
                    let cfg = serde_json::to_value(store_c.config_values(&pid_c))
                        .unwrap_or(Value::Object(Map::new()));
                    let opts = PluginInvokeOptions {
                        plugin_id: pid_c.clone(),
                        permissions: perms_c,
                        timeout_ms,
                        cancel: cancel_c,
                    };
                    store_c.record_runtime_activity(
                        &pid_c,
                        "RUNNING",
                        format!("runtime:{handler}"),
                        Self::now_ms(),
                    );
                    let res = runtime_c
                        .invoke_handler_with_options(&dir_c, &entry_c, &handler, &args, &cfg, &opts)
                        .await;
                    match &res {
                        Ok(_) => store_c.record_runtime_activity(
                            &pid_c,
                            "IDLE",
                            format!("完成 runtime:{handler}"),
                            Self::now_ms(),
                        ),
                        Err(e) => store_c.record_runtime_activity(
                            &pid_c,
                            "ERROR",
                            e.chars().take(200).collect::<String>(),
                            Self::now_ms(),
                        ),
                    }
                    res
                }
            };

            if let Some(ref on_start) = spec.on_start {
                if !on_start.trim().is_empty() {
                    let _ = invoke_once(on_start.clone(), Map::new(), DEFAULT_TIMEOUT_MS).await;
                }
            }

            let poll_interval = spec
                .on_poll
                .as_deref()
                .filter(|s| !s.trim().is_empty())
                .map(|_| Duration::from_millis(spec.poll_interval_ms.unwrap_or(5000).max(MIN_POLL_INTERVAL_MS)));

            let mut poll_ticker = poll_interval.map(tokio::time::interval);
            if let Some(ref mut t) = poll_ticker {
                t.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
                t.tick().await; // 跳过首拍，避免与 onStart 重叠
            }

            loop {
                tokio::select! {
                    _ = cancel_worker.cancelled() => break,
                    maybe_sig = event_rx.recv() => {
                        let Some(sig) = maybe_sig else { break; };
                        if let Some(ref on_event) = spec.on_event {
                            if !on_event.trim().is_empty() {
                                let mut ev_args = Map::new();
                                ev_args.insert("seq".into(), json!(sig.seq));
                                ev_args.insert("timestamp".into(), json!(sig.timestamp));
                                ev_args.insert("event".into(), json!(sig.event));
                                ev_args.insert("type".into(), json!(sig.event));
                                let initiated_by_self = sig
                                    .initiated_by_plugin_id
                                    .as_deref()
                                    == Some(pid.as_str());
                                ev_args.insert("initiatedBySelf".into(), json!(initiated_by_self));
                                ev_args.insert("payload".into(), sig.payload.clone());
                                if let Value::Object(pm) = sig.payload {
                                    for (k, v) in pm {
                                        ev_args.entry(k).or_insert(v);
                                    }
                                }
                                // 带成品的 output.ready 上限 300s，其余普通事件 35s
                                let timeout_ms = if sig.event == "output.ready" {
                                    MAX_TIMEOUT_MS
                                } else {
                                    DEFAULT_TIMEOUT_MS
                                };
                                if let Ok(mut d) = current_depths.lock() {
                                    d.insert(pid.clone(), sig.depth);
                                }
                                let _ = invoke_once(on_event.clone(), ev_args, timeout_ms).await;
                                if let Ok(mut d) = current_depths.lock() {
                                    d.remove(&pid);
                                }
                            }
                        }
                    }
                    _ = async {
                        if let Some(ref mut t) = poll_ticker {
                            t.tick().await;
                        } else {
                            std::future::pending::<()>().await;
                        }
                    } => {
                        if let Some(ref on_poll) = spec.on_poll {
                            let _ = invoke_once(on_poll.clone(), Map::new(), DEFAULT_TIMEOUT_MS).await;
                        }
                    }
                }
            }
        });
    }
}

#[cfg(test)]
mod daemon_reconcile_tests {
    use super::*;

    #[tokio::test]
    async fn reconcile_restarts_running_worker_when_permissions_or_subscriptions_change() {
        let base = std::env::temp_dir().join(format!("mio-daemon-reconcile-{}", uuid::Uuid::new_v4()));
        let plugins_root = base.join("plugins");
        let pdir = plugins_root.join("reconcile-demo");
        let ns_dir = pdir.join(mio_model::MIO_PLUGIN_NAMESPACE);
        std::fs::create_dir_all(&ns_dir).unwrap();
        std::fs::write(
            pdir.join("plugin.json"),
            json!({
                "$schema": mio_model::AGENT_PLUGINS_SCHEMA_V1,
                "name": "Reconcile Demo",
                "version": "1.0.0"
            })
            .to_string(),
        )
        .unwrap();
        let write_ext = |perms: &[&str], events: &[&str]| {
            std::fs::write(
                ns_dir.join("extension.json"),
                json!({
                    "id": "reconcile-demo",
                    "entry": "main.js",
                    "permissions": perms,
                    "runtime": {
                        "onEvent": "onEvent",
                        "events": events
                    }
                })
                .to_string(),
            )
            .unwrap();
        };
        std::fs::write(ns_dir.join("main.js"), "module.exports = { onEvent: () => 'ok' };").unwrap();
        write_ext(&["runtime", "messages.read"], &["turn.*"]);

        let store = Arc::new(PluginStore::open(&plugins_root));
        let rt = QuickJsPluginRuntime::standalone(&base);
        let ws = PluginWebSocketHub::new();
        let daemon = PluginDaemonRunner::new(store, rt, ws);

        daemon.reconcile();
        {
            let guard = daemon.workers.lock().unwrap();
            let w = guard.get("reconcile-demo").expect("worker must start");
            assert!(w.permissions.iter().any(|p| p == "messages.read"));
            assert_eq!(w.subscriptions, vec!["turn.*".to_string()]);
        }

        // 热升级降权：撤回 messages.read 并修改订阅列表，调用 reconcile 必须重启 worker 立刻生效
        write_ext(&["runtime"], &["custom.ping"]);
        daemon.reconcile();
        {
            let guard = daemon.workers.lock().unwrap();
            let w = guard.get("reconcile-demo").expect("worker must restart");
            assert!(
                !w.permissions.iter().any(|p| p == "messages.read"),
                "revoked permission must not survive hot upgrade reconcile"
            );
            assert_eq!(w.subscriptions, vec!["custom.ping".to_string()]);
        }

        daemon.stop_all();
        let _ = std::fs::remove_dir_all(&base);
    }
}
