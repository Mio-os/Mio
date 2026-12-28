//! QuickJS 常驻 Isolate 引擎内部辅助原语：运行期 RAII 守卫、取消看门狗、保留名封禁、缓存指纹与异常格式化。

use sha2::{Digest, Sha256};
use std::collections::BTreeSet;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::Arc;
use tokio_util::sync::CancellationToken;

pub(crate) struct IsolateRunGuard {
    abort_flag: Arc<AtomicBool>,
    deadline_rel_ms: Arc<AtomicU64>,
    watchdog_done: Arc<AtomicBool>,
    watchdog: Option<tokio::task::JoinHandle<()>>,
    disarmed: bool,
}

impl IsolateRunGuard {
    pub(crate) fn new(
        abort_flag: Arc<AtomicBool>,
        deadline_rel_ms: Arc<AtomicU64>,
        watchdog_done: Arc<AtomicBool>,
        watchdog: tokio::task::JoinHandle<()>,
    ) -> Self {
        Self {
            abort_flag,
            deadline_rel_ms,
            watchdog_done,
            watchdog: Some(watchdog),
            disarmed: false,
        }
    }

    pub(crate) fn disarm(mut self) {
        self.disarmed = true;
        self.watchdog_done.store(true, Ordering::Relaxed);
        if let Some(handle) = self.watchdog.take() {
            handle.abort();
        }
        self.deadline_rel_ms.store(u64::MAX, Ordering::Relaxed);
    }
}

impl Drop for IsolateRunGuard {
    fn drop(&mut self) {
        self.watchdog_done.store(true, Ordering::Relaxed);
        if let Some(handle) = self.watchdog.take() {
            handle.abort();
        }
        if !self.disarmed {
            self.abort_flag.store(true, Ordering::Relaxed);
            self.deadline_rel_ms.store(u64::MAX, Ordering::Relaxed);
        }
    }
}

pub(crate) fn spawn_cancel_watchdog(
    cancel: CancellationToken,
    watchdog_done: Arc<AtomicBool>,
    cancelled: Arc<AtomicBool>,
    abort_flag: Arc<AtomicBool>,
) -> tokio::task::JoinHandle<()> {
    tokio::spawn(async move {
        cancel.cancelled().await;
        if !watchdog_done.load(Ordering::Relaxed) {
            cancelled.store(true, Ordering::Relaxed);
            abort_flag.store(true, Ordering::Relaxed);
        }
    })
}

pub(crate) fn is_forbidden_handler_name(name: &str) -> bool {
    let trimmed = name.trim();
    trimmed.is_empty()
        || matches!(
            trimmed,
            "__proto__"
                | "constructor"
                | "prototype"
                | "toString"
                | "valueOf"
                | "hasOwnProperty"
                | "isPrototypeOf"
                | "propertyIsEnumerable"
                | "toLocaleString"
                | "eval"
                | "Function"
                | "globalThis"
                | "mio"
                | "__mio_call"
                | "__mio_call_raw"
                | "__mio_has"
                | "__mio_builtin_globals"
        )
}

pub(crate) fn compute_fingerprint(
    script: &str,
    granted: &BTreeSet<String>,
    permissions: &[String],
) -> String {
    let mut hasher = Sha256::new();
    hasher.update(script.as_bytes());
    hasher.update(b"\0");
    for g in granted {
        hasher.update(g.as_bytes());
        hasher.update(b",");
    }
    // 同时把规范化后的细粒度权限列表纳入指纹：避免 `http` 降权为 `http:a.com` 时命中旧 Isolate 闭包缓存
    hasher.update(b"\0");
    let normalized_perms: BTreeSet<String> = permissions
        .iter()
        .map(|p| p.trim().to_ascii_lowercase())
        .filter(|p| !p.is_empty())
        .collect();
    for p in normalized_perms {
        hasher.update(p.as_bytes());
        hasher.update(b",");
    }
    format!("{:x}", hasher.finalize())
}

pub(crate) fn format_js_error(
    ctx: &rquickjs::Ctx<'_>,
    prefix: &str,
    err: rquickjs::Error,
) -> String {
    if matches!(err, rquickjs::Error::Exception) {
        let exc = ctx.catch();
        if let Some(obj) = exc.as_object() {
            let msg: String = obj.get("message").unwrap_or_default();
            let stack: String = obj.get("stack").unwrap_or_default();
            if !msg.is_empty() {
                return if stack.is_empty() {
                    format!("{prefix}：{msg}")
                } else {
                    format!("{prefix}：{msg} ({})", stack.lines().next().unwrap_or(""))
                };
            }
        }
        if let Ok(s) = exc.get::<String>() {
            return format!("{prefix}：{s}");
        }
    }
    format!("{prefix}：{err}")
}
