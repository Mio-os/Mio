use mio_model::{flow_phase, FlowSignal, FlowSnapshot};
use std::collections::{BTreeMap, VecDeque};
use std::sync::atomic::{AtomicI64, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};
use tokio::sync::broadcast;

pub const DEFAULT_THROTTLE_MS: i64 = 150;
pub const DEFAULT_RECENT_CAPACITY: usize = 256;
pub const DEFAULT_STALE_TTL_MS: i64 = 300_000;
const MAX_DETAIL_CHARS: usize = 256;

/// 可选数据流扩展元数据（端口针脚、父会话谱系与负载统计）。
#[derive(Debug, Default, Clone)]
pub struct FlowMeta<'a> {
    pub session_id: Option<&'a str>,
    pub parent_session_id: Option<&'a str>,
    pub run_id: Option<&'a str>,
    pub from_port: Option<&'a str>,
    pub to_port: Option<&'a str>,
    pub sub_target: Option<&'a str>,
    pub bytes: Option<i64>,
    pub count: Option<i64>,
    pub duration_ms: Option<i64>,
    pub detail: Option<&'a str>,
}

struct HubState {
    active: BTreeMap<String, FlowSignal>,
    recent: VecDeque<FlowSignal>,
}

/// 内核外挂式流量探针中心（与 JVM `FlowTelemetryHub` 1:1 对称）：
/// - 无人订阅时高频 `stream` 脉冲与详情构造经原子门控零分配跳过；
/// - 维护小型活跃流表与 64 槽近期环形快照，保证中途打开观测页即刻呈现当下在飞连线；
/// - `FlowGuard` 实现 `Drop` 自动收口，杜绝任何异常/取消遗留僵尸连线。
#[derive(Clone)]
pub struct FlowTelemetryHub {
    seq_gen: Arc<AtomicI64>,
    flow_id_gen: Arc<AtomicI64>,
    subscribers: Arc<AtomicUsize>,
    throttle_ms: i64,
    recent_capacity: usize,
    stale_ttl_ms: i64,
    state: Arc<Mutex<HubState>>,
    tx: broadcast::Sender<FlowSignal>,
}

impl Default for FlowTelemetryHub {
    fn default() -> Self {
        Self::new()
    }
}

impl FlowTelemetryHub {
    pub fn new() -> Self {
        Self::with_config(DEFAULT_THROTTLE_MS, DEFAULT_RECENT_CAPACITY, DEFAULT_STALE_TTL_MS)
    }

    pub fn with_config(throttle_ms: i64, recent_capacity: usize, stale_ttl_ms: i64) -> Self {
        let (tx, _) = broadcast::channel(512);
        Self {
            seq_gen: Arc::new(AtomicI64::new(0)),
            flow_id_gen: Arc::new(AtomicI64::new(0)),
            subscribers: Arc::new(AtomicUsize::new(0)),
            throttle_ms: throttle_ms.max(0),
            recent_capacity: recent_capacity.max(1),
            stale_ttl_ms: stale_ttl_ms.max(1_000),
            state: Arc::new(Mutex::new(HubState {
                active: BTreeMap::new(),
                recent: VecDeque::with_capacity(recent_capacity.max(1)),
            })),
            tx,
        }
    }

    #[inline]
    pub fn has_subscribers(&self) -> bool {
        self.subscribers.load(Ordering::Relaxed) > 0
    }

    pub fn active_subscribers(&self) -> usize {
        self.subscribers.load(Ordering::Relaxed)
    }

    pub fn begin(
        &self,
        from: &'static str,
        to: &'static str,
        label: impl Into<String>,
        session_id: Option<&str>,
        run_id: Option<&str>,
        sub_target: Option<&str>,
    ) -> FlowGuard {
        self.begin_meta(
            from,
            to,
            label,
            FlowMeta {
                session_id,
                run_id,
                sub_target,
                ..FlowMeta::default()
            },
        )
    }

    pub fn begin_meta(
        &self,
        from: &'static str,
        to: &'static str,
        label: impl Into<String>,
        meta: FlowMeta<'_>,
    ) -> FlowGuard {
        self.begin_meta_with_detail(from, to, label, meta, || None)
    }

    #[allow(clippy::too_many_arguments)]
    pub fn begin_with_detail<F>(
        &self,
        from: &'static str,
        to: &'static str,
        label: impl Into<String>,
        session_id: Option<&str>,
        run_id: Option<&str>,
        sub_target: Option<&str>,
        detail_fn: F,
    ) -> FlowGuard
    where
        F: FnOnce() -> Option<String>,
    {
        self.begin_meta_with_detail(
            from,
            to,
            label,
            FlowMeta {
                session_id,
                run_id,
                sub_target,
                ..FlowMeta::default()
            },
            detail_fn,
        )
    }

    pub fn begin_meta_with_detail<F>(
        &self,
        from: &'static str,
        to: &'static str,
        label: impl Into<String>,
        meta: FlowMeta<'_>,
        detail_fn: F,
    ) -> FlowGuard
    where
        F: FnOnce() -> Option<String>,
    {
        let now = now_epoch_ms();
        let fid_num = self.flow_id_gen.fetch_add(1, Ordering::Relaxed) + 1;
        let flow_id = format!("fl-{fid_num:x}");
        let seq = self.seq_gen.fetch_add(1, Ordering::Relaxed) + 1;
        let label = label.into();
        let sess = normalize_opt(meta.session_id);
        let parent_sess = normalize_opt(meta.parent_session_id);
        let run = normalize_opt(meta.run_id);
        let from_port = normalize_opt(meta.from_port);
        let to_port = normalize_opt(meta.to_port);
        let sub = normalize_opt(meta.sub_target);
        let detail = if self.has_subscribers() {
            meta.detail
                .map(ToString::to_string)
                .or_else(detail_fn)
                .and_then(|s| sanitize_detail(&s))
        } else {
            None
        };

        let signal = FlowSignal {
            flow_id: flow_id.clone(),
            seq,
            ts: now,
            session_id: sess.clone(),
            parent_session_id: parent_sess.clone(),
            run_id: run.clone(),
            from: from.to_string(),
            to: to.to_string(),
            from_port: from_port.clone(),
            to_port: to_port.clone(),
            sub_target: sub.clone(),
            phase: flow_phase::START.to_string(),
            label: label.clone(),
            bytes: meta.bytes,
            count: meta.count,
            duration_ms: Some(0),
            detail,
        };

        if let Ok(mut guard) = self.state.lock() {
            prune_stale(&mut guard.active, now, self.stale_ttl_ms);
            guard.active.insert(flow_id.clone(), signal.clone());
        }
        if self.has_subscribers() {
            let _ = self.tx.send(signal);
        }

        FlowGuard {
            hub: self.clone(),
            flow_id,
            from,
            to,
            session_id: sess,
            parent_session_id: parent_sess,
            run_id: run,
            from_port,
            to_port,
            sub_target: sub,
            default_label: label,
            started_at_ms: now,
            last_pulse_ms: 0,
            closed: false,
        }
    }

    pub fn emit_meta(
        &self,
        from: &'static str,
        to: &'static str,
        label: impl Into<String>,
        phase: &'static str,
        meta: FlowMeta<'_>,
    ) {
        let now = now_epoch_ms();
        let fid_num = self.flow_id_gen.fetch_add(1, Ordering::Relaxed) + 1;
        let flow_id = format!("fl-{fid_num:x}");
        let seq = self.seq_gen.fetch_add(1, Ordering::Relaxed) + 1;
        let safe_detail = if self.has_subscribers() {
            meta.detail.and_then(sanitize_detail)
        } else {
            None
        };
        let signal = FlowSignal {
            flow_id,
            seq,
            ts: now,
            session_id: normalize_opt(meta.session_id),
            parent_session_id: normalize_opt(meta.parent_session_id),
            run_id: normalize_opt(meta.run_id),
            from: from.to_string(),
            to: to.to_string(),
            from_port: normalize_opt(meta.from_port),
            to_port: normalize_opt(meta.to_port),
            sub_target: normalize_opt(meta.sub_target),
            phase: phase.to_string(),
            label: label.into(),
            bytes: meta.bytes,
            count: meta.count,
            duration_ms: meta.duration_ms.or(Some(0)),
            detail: safe_detail,
        };
        if let Ok(mut guard) = self.state.lock() {
            push_recent(&mut guard.recent, signal.clone(), self.recent_capacity);
        }
        if self.has_subscribers() {
            let _ = self.tx.send(signal);
        }
    }

    #[allow(clippy::too_many_arguments)]
    pub fn emit_instant(
        &self,
        from: &'static str,
        to: &'static str,
        label: impl Into<String>,
        phase: &'static str,
        session_id: Option<&str>,
        run_id: Option<&str>,
        sub_target: Option<&str>,
        bytes: Option<i64>,
        count: Option<i64>,
        duration_ms: Option<i64>,
        detail: Option<&str>,
    ) {
        self.emit_meta(
            from,
            to,
            label,
            phase,
            FlowMeta {
                session_id,
                run_id,
                sub_target,
                bytes,
                count,
                duration_ms,
                detail,
                ..FlowMeta::default()
            },
        );
    }

    pub fn snapshot(&self, session_id: Option<&str>) -> FlowSnapshot {
        let now = now_epoch_ms();
        let scope = normalize_opt(session_id);
        let (active_flows, recent_flows) = match self.state.lock() {
            Ok(mut guard) => {
                prune_stale(&mut guard.active, now, self.stale_ttl_ms);
                let active = guard
                    .active
                    .values()
                    .filter(|s| matches_session(s, scope.as_deref()))
                    .cloned()
                    .collect();
                let recent = guard
                    .recent
                    .iter()
                    .filter(|s| matches_session(s, scope.as_deref()))
                    .cloned()
                    .collect();
                (active, recent)
            }
            Err(_) => (Vec::new(), Vec::new()),
        };
        FlowSnapshot {
            topology_version: 1,
            server_time_ms: now,
            active_flows,
            recent_flows,
        }
    }

    /// 订阅实时流：先挂接收器再拍快照，返回 `(首帧快照, RAII 订阅句柄)`；断开即自动递减订阅数。
    pub fn subscribe(&self, session_id: Option<String>) -> (FlowSnapshot, FlowSubscription) {
        let scope = session_id.and_then(|s| normalize_opt(Some(&s)));
        self.subscribers.fetch_add(1, Ordering::Relaxed);
        let rx = self.tx.subscribe();
        let snap = self.snapshot(scope.as_deref());
        let max_seq = snap
            .active_flows
            .iter()
            .chain(snap.recent_flows.iter())
            .map(|s| s.seq)
            .max()
            .unwrap_or(0);
        let sub = FlowSubscription {
            subscribers: self.subscribers.clone(),
            rx,
            cutoff_seq: max_seq,
            session_filter: scope,
        };
        (snap, sub)
    }

    #[allow(clippy::too_many_arguments)]
    fn emit_update(
        &self,
        guard: &FlowGuard,
        phase: &str,
        label: Option<&str>,
        bytes: Option<i64>,
        count: Option<i64>,
        detail: Option<&str>,
        terminal: bool,
    ) {
        let now = now_epoch_ms();
        let seq = self.seq_gen.fetch_add(1, Ordering::Relaxed) + 1;
        let safe_detail = if self.has_subscribers() {
            detail.and_then(sanitize_detail)
        } else {
            None
        };
        let signal = FlowSignal {
            flow_id: guard.flow_id.clone(),
            seq,
            ts: now,
            session_id: guard.session_id.clone(),
            parent_session_id: guard.parent_session_id.clone(),
            run_id: guard.run_id.clone(),
            from: guard.from.to_string(),
            to: guard.to.to_string(),
            from_port: guard.from_port.clone(),
            to_port: guard.to_port.clone(),
            sub_target: guard.sub_target.clone(),
            phase: phase.to_string(),
            label: label.unwrap_or(&guard.default_label).to_string(),
            bytes,
            count,
            duration_ms: Some((now - guard.started_at_ms).max(0)),
            detail: safe_detail,
        };
        if let Ok(mut state) = self.state.lock() {
            if terminal {
                state.active.remove(&guard.flow_id);
                push_recent(&mut state.recent, signal.clone(), self.recent_capacity);
            } else if state.active.contains_key(&guard.flow_id) {
                state.active.insert(guard.flow_id.clone(), signal.clone());
            }
        }
        if self.has_subscribers() {
            let _ = self.tx.send(signal);
        }
    }
}

/// 活跃流 RAII 守卫：支持 150ms 节流流式脉冲、等待态切换；离开作用域若未显式收口则自动发 `cancelled`。
pub struct FlowGuard {
    hub: FlowTelemetryHub,
    flow_id: String,
    from: &'static str,
    to: &'static str,
    session_id: Option<String>,
    parent_session_id: Option<String>,
    run_id: Option<String>,
    from_port: Option<String>,
    to_port: Option<String>,
    sub_target: Option<String>,
    default_label: String,
    started_at_ms: i64,
    last_pulse_ms: i64,
    closed: bool,
}

impl FlowGuard {
    pub fn flow_id(&self) -> &str {
        &self.flow_id
    }

    /// 流式脉冲（无人订阅时零分配直返；150ms 窗口自动节流合并）。
    pub fn pulse(&mut self, label: Option<&str>, bytes: Option<i64>, count: Option<i64>) {
        if self.closed || !self.hub.has_subscribers() {
            return;
        }
        let now = now_epoch_ms();
        if self.last_pulse_ms != 0 && now - self.last_pulse_ms < self.hub.throttle_ms {
            return;
        }
        self.last_pulse_ms = now;
        self.hub
            .emit_update(self, flow_phase::STREAM, label, bytes, count, None, false);
    }

    /// 显式切换为挂起等待态（如人工审批/退避重试），不受流式节流抑制。
    pub fn mark_waiting(&mut self, label: &str, detail: Option<&str>) {
        if self.closed {
            return;
        }
        self.hub
            .emit_update(self, flow_phase::WAIT, Some(label), None, None, detail, false);
    }

    pub fn finish_ok(self, label: Option<&str>, bytes: Option<i64>, count: Option<i64>) {
        self.finish(flow_phase::OK, label, bytes, count, None);
    }

    pub fn finish_err(self, label: Option<&str>, err: &str) {
        self.finish(flow_phase::ERROR, label, None, None, Some(err));
    }

    pub fn finish_deny(self, label: Option<&str>, reason: &str) {
        self.finish(flow_phase::DENY, label, None, None, Some(reason));
    }

    pub fn finish(
        mut self,
        phase: &str,
        label: Option<&str>,
        bytes: Option<i64>,
        count: Option<i64>,
        detail: Option<&str>,
    ) {
        if self.closed {
            return;
        }
        self.closed = true;
        self.hub
            .emit_update(&self, phase, label, bytes, count, detail, true);
    }
}

impl Drop for FlowGuard {
    fn drop(&mut self) {
        if !self.closed {
            self.closed = true;
            self.hub.emit_update(
                self,
                flow_phase::CANCELLED,
                None,
                None,
                None,
                Some("已取消"),
                true,
            );
        }
    }
}

/// 实时流订阅句柄：按 `cutoff_seq` 去重、按 `session_filter` 过滤，断开即自动归还订阅计数。
pub struct FlowSubscription {
    subscribers: Arc<AtomicUsize>,
    rx: broadcast::Receiver<FlowSignal>,
    cutoff_seq: i64,
    session_filter: Option<String>,
}

impl FlowSubscription {
    pub async fn recv(&mut self) -> Option<FlowSignal> {
        loop {
            match self.rx.recv().await {
                Ok(sig) => {
                    if sig.seq <= self.cutoff_seq {
                        continue;
                    }
                    if matches_session(&sig, self.session_filter.as_deref()) {
                        return Some(sig);
                    }
                }
                Err(broadcast::error::RecvError::Lagged(_)) => continue,
                Err(broadcast::error::RecvError::Closed) => return None,
            }
        }
    }
}

impl Drop for FlowSubscription {
    fn drop(&mut self) {
        self.subscribers.fetch_sub(1, Ordering::Relaxed);
    }
}

fn push_recent(recent: &mut VecDeque<FlowSignal>, sig: FlowSignal, cap: usize) {
    while recent.len() >= cap {
        recent.pop_front();
    }
    recent.push_back(sig);
}

fn prune_stale(active: &mut BTreeMap<String, FlowSignal>, now: i64, ttl_ms: i64) {
    active.retain(|_, sig| now - sig.ts <= ttl_ms);
}

fn matches_session(sig: &FlowSignal, scope: Option<&str>) -> bool {
    match scope {
        None => true,
        Some(expected) => {
            sig.session_id.as_deref() == Some(expected)
                || sig.parent_session_id.as_deref() == Some(expected)
        }
    }
}

fn normalize_opt(raw: Option<&str>) -> Option<String> {
    raw.map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToString::to_string)
}

fn sanitize_detail(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    let single_line: String = trimmed
        .chars()
        .map(|c| if c == '\r' || c == '\n' { ' ' } else { c })
        .collect();
    let redacted = redact_secrets(&single_line);
    if redacted.chars().count() > MAX_DETAIL_CHARS {
        let mut s: String = redacted.chars().take(MAX_DETAIL_CHARS).collect();
        s.push('…');
        Some(s)
    } else {
        Some(redacted)
    }
}

fn redact_secrets(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let mut words = input.split_whitespace().peekable();
    while let Some(word) = words.next() {
        if !out.is_empty() {
            out.push(' ');
        }
        if word.eq_ignore_ascii_case("bearer") && words.peek().is_some() {
            let _ = words.next();
            out.push_str("[REDACTED]");
        } else if word.len() >= 11
            && (word.starts_with("sk-") || word.starts_with("SK-"))
            && word[3..]
                .chars()
                .all(|c| c.is_ascii_alphanumeric() || c == '_' || c == '-')
        {
            out.push_str("[REDACTED]");
        } else {
            out.push_str(word);
        }
    }
    out
}

fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

#[cfg(test)]
mod tests {
    use super::*;
    use mio_model::flow_modules;
    use std::sync::atomic::AtomicBool;

    #[test]
    fn zero_cost_skips_detail_and_stream_pulses_without_subscribers() {
        let hub = FlowTelemetryHub::new();
        let detail_called = Arc::new(AtomicBool::new(false));
        let flag = detail_called.clone();
        let mut g = hub.begin_with_detail(
            flow_modules::LLM,
            flow_modules::CLIENT,
            "流式推送",
            Some("s1"),
            Some("r1"),
            Some("text_stream"),
            move || {
                flag.store(true, Ordering::Relaxed);
                Some("secret".to_string())
            },
        );
        assert!(!detail_called.load(Ordering::Relaxed));
        // 无订阅者时 pulse 零分配跳过，但活跃表仍包含该流以便中途打开可见
        g.pulse(Some("48 tok/s"), Some(120), Some(10));
        let snap = hub.snapshot(Some("s1"));
        assert_eq!(snap.active_flows.len(), 1);
        assert_eq!(snap.active_flows[0].phase, flow_phase::START);
        g.finish_ok(None, Some(240), Some(20));
        let snap2 = hub.snapshot(Some("s1"));
        assert!(snap2.active_flows.is_empty());
        assert_eq!(snap2.recent_flows.len(), 1);
        assert_eq!(snap2.recent_flows[0].phase, flow_phase::OK);
    }

    #[test]
    fn drop_guard_auto_closes_as_cancelled_preventing_zombie_edges() {
        let hub = FlowTelemetryHub::new();
        {
            let _g = hub.begin(
                flow_modules::TOOLS,
                flow_modules::RUNTIME,
                "执行 Shell",
                Some("s2"),
                None,
                Some("workenv.shell"),
            );
            assert_eq!(hub.snapshot(Some("s2")).active_flows.len(), 1);
        }
        let snap = hub.snapshot(Some("s2"));
        assert!(snap.active_flows.is_empty());
        assert_eq!(snap.recent_flows.len(), 1);
        assert_eq!(snap.recent_flows[0].phase, flow_phase::CANCELLED);
    }

    #[tokio::test]
    async fn subscription_filters_session_throttles_pulses_and_tracks_count() {
        let hub = FlowTelemetryHub::with_config(60_000, 16, 60_000);
        let (_snap, mut sub) = hub.subscribe(Some("s-target".to_string()));
        assert_eq!(hub.active_subscribers(), 1);

        // 其他会话的流必须被过滤
        hub.emit_instant(
            flow_modules::CLIENT,
            flow_modules::INBOX,
            "其他会话",
            flow_phase::OK,
            Some("s-other"),
            None,
            None,
            None,
            None,
            Some(1),
            None,
        );

        let mut g = hub.begin_with_detail(
            flow_modules::LLM,
            flow_modules::CLIENT,
            "推送回复",
            Some("s-target"),
            Some("run-1"),
            Some("text_stream"),
            || Some("Bearer supersecret123456".to_string()),
        );
        // 连续两次 pulse，第二次因 60s 节流窗被合并
        g.pulse(Some("p1"), Some(10), Some(1));
        g.pulse(Some("p2"), Some(20), Some(2));
        g.finish_ok(Some("完成"), Some(30), Some(3));

        let s1 = sub.recv().await.unwrap();
        assert_eq!(s1.phase, flow_phase::START);
        assert_eq!(s1.detail.as_deref(), Some("[REDACTED]"));

        let s2 = sub.recv().await.unwrap();
        assert_eq!(s2.phase, flow_phase::STREAM);
        assert_eq!(s2.label, "p1");

        let s3 = sub.recv().await.unwrap();
        assert_eq!(s3.phase, flow_phase::OK);
        assert_eq!(s3.label, "完成");

        drop(sub);
        assert_eq!(hub.active_subscribers(), 0);
    }

    #[tokio::test]
    async fn parent_session_subscription_includes_child_subagent_signals_and_ports() {
        let hub = FlowTelemetryHub::with_config(0, 32, 60_000);
        let (_snap, mut sub) = hub.subscribe(Some("s-parent".to_string()));

        let child_guard = hub.begin_meta(
            flow_modules::PROMPT,
            flow_modules::LLM,
            "子代理推理",
            FlowMeta {
                session_id: Some("s-child-1"),
                parent_session_id: Some("s-parent"),
                run_id: Some("run-c1"),
                from_port: Some("bus.out"),
                to_port: Some("llm.request"),
                sub_target: Some("openai"),
                ..FlowMeta::default()
            },
        );
        child_guard.finish_ok(Some("完成"), Some(128), Some(32));

        let s1 = sub.recv().await.unwrap();
        assert_eq!(s1.session_id.as_deref(), Some("s-child-1"));
        assert_eq!(s1.parent_session_id.as_deref(), Some("s-parent"));
        assert_eq!(s1.from_port.as_deref(), Some("bus.out"));
        assert_eq!(s1.to_port.as_deref(), Some("llm.request"));

        let s2 = sub.recv().await.unwrap();
        assert_eq!(s2.phase, flow_phase::OK);
        assert_eq!(s2.to_port.as_deref(), Some("llm.request"));
    }
}
