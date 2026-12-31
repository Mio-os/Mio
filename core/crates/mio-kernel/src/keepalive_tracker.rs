//! 本机活跃负载单源追踪器（`HostKeepAliveTracker`）与回合 RAII 保活租约（`TurnKeepAliveLease`）：
//! - **零 Tokio 运行时依赖**：`AgentKernel::try_with_full_paths` 在 `mio-ffi` 创建 Tokio Runtime 之前同步执行；
//! - **零 Tokio 工作线程同步 JNI**：使用独立轻量 OS 线程 `"mio-keepalive-sync"` + `Mutex + Condvar`
//!   合并最新 `HostWorkloadSnapshot` 串行回调 `HostKeepAliveBackend::update_workload`；
//! - **100% 保序与零强引用环**：在 `WorkerSync` 单锁内实时采样 `(active_turns, active_subagents, active_background_jobs)`
//!   杜绝旧 `>0` 倒灌覆盖 `0`；内部回调、Actor 与 `kernel_upgrader` 仅持 `WeakKeepAliveTracker`，
//!   外部最后一个 `AgentKernel` 句柄 `Drop` 时立即冲刷全 `0` 快照并干净回收同步线程。

use crate::subagent::SubagentManager;
use mio_tools::{HostKeepAliveBackend, HostWorkloadSnapshot, ProcessManager};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Condvar, Mutex, OnceLock, Weak};
use std::thread::JoinHandle;

#[derive(Default)]
struct WorkerState {
    desired: HostWorkloadSnapshot,
    dirty: bool,
    shutdown: bool,
}

#[derive(Default)]
struct WorkerSync {
    state: Mutex<WorkerState>,
    cv: Condvar,
}

struct KeepAliveShared {
    active_turns: AtomicUsize,
    active_extra_bg_jobs: AtomicUsize,
    sources: OnceLock<(SubagentManager, Arc<ProcessManager>)>,
    sync: Option<Arc<WorkerSync>>,
}

impl KeepAliveShared {
    fn refresh(&self) {
        let Some(ref sync) = self.sync else {
            return;
        };
        let Ok(mut st) = sync.state.lock() else {
            return;
        };
        if st.shutdown {
            return;
        }
        let (active_subagents, proc_jobs) = match self.sources.get() {
            Some((subagents, processes)) => (
                subagents.total_active_count(),
                processes.running_job_count(),
            ),
            None => (0, 0),
        };
        st.desired = HostWorkloadSnapshot {
            active_turns: self.active_turns.load(Ordering::SeqCst),
            active_subagents,
            active_background_jobs: proc_jobs + self.active_extra_bg_jobs.load(Ordering::SeqCst),
        };
        st.dirty = true;
        drop(st);
        sync.cv.notify_one();
    }
}

struct KeepAliveOwner {
    shared: Arc<KeepAliveShared>,
    worker: Option<JoinHandle<()>>,
}

impl Drop for KeepAliveOwner {
    fn drop(&mut self) {
        if let Some(ref sync) = self.shared.sync {
            if let Ok(mut st) = sync.state.lock() {
                st.shutdown = true;
                st.desired = HostWorkloadSnapshot::default();
                st.dirty = true;
            }
            sync.cv.notify_all();
        }
        if let Some(handle) = self.worker.take() {
            let _ = handle.join();
        }
    }
}

#[derive(Clone)]
enum TrackerInner {
    Noop,
    Owner(Arc<KeepAliveOwner>),
    Borrowed(Weak<KeepAliveShared>),
}

/// 内核持有的宿主机保活追踪器句柄。
#[derive(Clone)]
pub struct HostKeepAliveTracker {
    inner: TrackerInner,
}

/// 供 `SessionActor`、`ProcessManager::on_change`、`SubagentManager::on_change` 与 `kernel_upgrader`
/// 持有的零引用环弱句柄。
#[derive(Clone, Default)]
pub struct WeakKeepAliveTracker {
    weak: Option<Weak<KeepAliveShared>>,
}

/// 单回合活跃期 RAII 保活租约：`SessionActor::start_turn` 创建并经 `RunFinished` 移交至下一轮拉起后再释放。
pub struct TurnKeepAliveLease {
    weak: Option<Weak<KeepAliveShared>>,
}

impl std::fmt::Debug for TurnKeepAliveLease {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("TurnKeepAliveLease")
            .field("active", &self.weak.is_some())
            .finish()
    }
}

impl Drop for TurnKeepAliveLease {
    fn drop(&mut self) {
        if let Some(ref w) = self.weak {
            if let Some(shared) = w.upgrade() {
                shared.active_turns.fetch_sub(1, Ordering::SeqCst);
                shared.refresh();
            }
        }
    }
}

/// 后台媒体轮询 Worker（Video / ComfyUI）与后台回执唤醒交接期 RAII 保活租约：
/// 计入 `HostWorkloadSnapshot.active_background_jobs`，离开作用域自动递减并刷新宿主机负载。
pub struct BackgroundJobKeepAliveLease {
    weak: Option<Weak<KeepAliveShared>>,
}

impl std::fmt::Debug for BackgroundJobKeepAliveLease {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("BackgroundJobKeepAliveLease")
            .field("active", &self.weak.is_some())
            .finish()
    }
}

impl Drop for BackgroundJobKeepAliveLease {
    fn drop(&mut self) {
        if let Some(ref w) = self.weak {
            if let Some(shared) = w.upgrade() {
                shared.active_extra_bg_jobs.fetch_sub(1, Ordering::SeqCst);
                shared.refresh();
            }
        }
    }
}

impl HostKeepAliveTracker {
    pub fn new(backend: Option<Arc<dyn HostKeepAliveBackend>>) -> Self {
        let Some(backend) = backend else {
            return Self {
                inner: TrackerInner::Noop,
            };
        };
        let sync = Arc::new(WorkerSync {
            state: Mutex::new(WorkerState {
                desired: HostWorkloadSnapshot::default(),
                dirty: true,
                shutdown: false,
            }),
            cv: Condvar::new(),
        });
        let sync_for_thread = Arc::clone(&sync);
        let worker = match std::thread::Builder::new()
            .name("mio-keepalive-sync".into())
            .spawn(move || run_keepalive_worker(sync_for_thread, backend))
        {
            Ok(handle) => Some(handle),
            Err(err) => {
                tracing::warn!(error = %err, "启动 mio-keepalive-sync 线程失败，退化为空实现");
                return Self {
                    inner: TrackerInner::Noop,
                };
            }
        };
        let shared = Arc::new(KeepAliveShared {
            active_turns: AtomicUsize::new(0),
            active_extra_bg_jobs: AtomicUsize::new(0),
            sources: OnceLock::new(),
            sync: Some(sync),
        });
        Self {
            inner: TrackerInner::Owner(Arc::new(KeepAliveOwner { shared, worker })),
        }
    }

    pub(crate) fn from_weak(weak: WeakKeepAliveTracker) -> Self {
        match weak.weak {
            Some(w) => Self {
                inner: TrackerInner::Borrowed(w),
            },
            None => Self {
                inner: TrackerInner::Noop,
            },
        }
    }

    pub(crate) fn downgrade(&self) -> WeakKeepAliveTracker {
        let weak = match &self.inner {
            TrackerInner::Noop => None,
            TrackerInner::Owner(owner) => Some(Arc::downgrade(&owner.shared)),
            TrackerInner::Borrowed(w) => Some(w.clone()),
        };
        WeakKeepAliveTracker { weak }
    }

    pub(crate) fn bind_sources(
        &self,
        subagents: SubagentManager,
        processes: Arc<ProcessManager>,
    ) {
        if let TrackerInner::Owner(ref owner) = self.inner {
            let _ = owner.shared.sources.set((subagents, processes));
            owner.shared.refresh();
        }
    }
}

impl WeakKeepAliveTracker {
    pub(crate) fn refresh(&self) {
        if let Some(ref w) = self.weak {
            if let Some(shared) = w.upgrade() {
                shared.refresh();
            }
        }
    }

    pub(crate) fn acquire_turn_lease(&self) -> TurnKeepAliveLease {
        if let Some(ref w) = self.weak {
            if let Some(shared) = w.upgrade() {
                shared.active_turns.fetch_add(1, Ordering::SeqCst);
                shared.refresh();
                return TurnKeepAliveLease {
                    weak: Some(w.clone()),
                };
            }
        }
        TurnKeepAliveLease { weak: None }
    }

    pub(crate) fn acquire_background_job_lease(&self) -> BackgroundJobKeepAliveLease {
        if let Some(ref w) = self.weak {
            if let Some(shared) = w.upgrade() {
                shared.active_extra_bg_jobs.fetch_add(1, Ordering::SeqCst);
                shared.refresh();
                return BackgroundJobKeepAliveLease {
                    weak: Some(w.clone()),
                };
            }
        }
        BackgroundJobKeepAliveLease { weak: None }
    }
}

fn run_keepalive_worker(sync: Arc<WorkerSync>, backend: Arc<dyn HostKeepAliveBackend>) {
    let mut last_pushed: Option<HostWorkloadSnapshot> = None;
    loop {
        let next = {
            let mut st = sync.state.lock().expect("keepalive worker lock poisoned");
            while !st.dirty && !st.shutdown {
                st = sync.cv.wait(st).expect("keepalive worker condvar poisoned");
            }
            if st.shutdown {
                break;
            }
            st.dirty = false;
            st.desired
        };
        if last_pushed != Some(next) {
            backend.update_workload(next);
            last_pushed = Some(next);
        }
    }
    backend.update_workload(HostWorkloadSnapshot::default());
}
