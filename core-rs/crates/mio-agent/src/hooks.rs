//! Agent 全生命周期事件钩子总线（10 个标准钩子点），供插件拦截、审计、改写参数与后台扩展监听。

use async_trait::async_trait;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::sync::{Arc, RwLock};
use std::time::Instant;

/// Agent 生命周期 10 处标准钩子事件。
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(tag = "hook", rename_all = "snake_case")]
pub enum HookEvent {
    TurnBefore {
        session_id: String,
        run_id: String,
    },
    TurnAfter {
        session_id: String,
        run_id: String,
        state: String,
    },
    TurnCommitted {
        session_id: String,
        run_id: String,
        message_id: String,
    },
    StepBefore {
        session_id: String,
        run_id: String,
        step: u32,
    },
    RequestBefore {
        session_id: String,
        run_id: String,
        step: u32,
        model_id: String,
        message_count: usize,
    },
    ToolBefore {
        session_id: String,
        run_id: String,
        call_id: String,
        tool_name: String,
        arguments: Value,
    },
    ToolAfter {
        session_id: String,
        run_id: String,
        call_id: String,
        tool_name: String,
        is_error: bool,
        output_preview: String,
    },
    CompactBefore {
        session_id: String,
        estimated_tokens: usize,
    },
    SubagentStart {
        parent_session_id: String,
        child_session_id: String,
        agent_id: String,
    },
    SubagentEnd {
        parent_session_id: String,
        child_session_id: String,
        agent_id: String,
        status: String,
    },
}

impl HookEvent {
    pub fn event_name(&self) -> &'static str {
        match self {
            Self::TurnBefore { .. } => "turn_before",
            Self::TurnAfter { .. } => "turn_after",
            Self::TurnCommitted { .. } => "turn_committed",
            Self::StepBefore { .. } => "step_before",
            Self::RequestBefore { .. } => "request_before",
            Self::ToolBefore { .. } => "tool_before",
            Self::ToolAfter { .. } => "tool_after",
            Self::CompactBefore { .. } => "compact_before",
            Self::SubagentStart { .. } => "subagent_start",
            Self::SubagentEnd { .. } => "subagent_end",
        }
    }

    pub fn session_id(&self) -> &str {
        match self {
            Self::TurnBefore { session_id, .. }
            | Self::TurnAfter { session_id, .. }
            | Self::TurnCommitted { session_id, .. }
            | Self::StepBefore { session_id, .. }
            | Self::RequestBefore { session_id, .. }
            | Self::ToolBefore { session_id, .. }
            | Self::ToolAfter { session_id, .. }
            | Self::CompactBefore { session_id, .. } => session_id.as_str(),
            Self::SubagentStart {
                parent_session_id, ..
            }
            | Self::SubagentEnd {
                parent_session_id, ..
            } => parent_session_id.as_str(),
        }
    }

    pub fn run_id(&self) -> Option<&str> {
        match self {
            Self::TurnBefore { run_id, .. }
            | Self::TurnAfter { run_id, .. }
            | Self::TurnCommitted { run_id, .. }
            | Self::StepBefore { run_id, .. }
            | Self::RequestBefore { run_id, .. }
            | Self::ToolBefore { run_id, .. }
            | Self::ToolAfter { run_id, .. } => Some(run_id.as_str()),
            Self::CompactBefore { .. }
            | Self::SubagentStart { .. }
            | Self::SubagentEnd { .. } => None,
        }
    }
}

pub type HookObserver = Arc<dyn Fn(&str, &HookEvent, &HookVerdict, i64) + Send + Sync>;

/// 钩子裁决：放行、改写载荷或阻断（仅拦截点如 `ToolBefore` 生效）。
#[derive(Debug, Clone, PartialEq)]
pub enum HookVerdict {
    Allow,
    Modify(Value),
    Block(String),
}

#[async_trait]
pub trait AgentHook: Send + Sync {
    fn id(&self) -> &str;
    async fn on_event(&self, event: &HookEvent) -> HookVerdict;
}

/// 进程级异步钩子总线（无锁读优先，支持运行期热插拔插件钩子与零侵入审计观察回调）。
#[derive(Clone, Default)]
pub struct AgentHookBus {
    hooks: Arc<RwLock<Vec<Arc<dyn AgentHook>>>>,
    observer: Arc<RwLock<Option<HookObserver>>>,
}

impl AgentHookBus {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn set_observer(&self, observer: HookObserver) {
        if let Ok(mut guard) = self.observer.write() {
            *guard = Some(observer);
        }
    }

    fn notify_observer(&self, hook_id: &str, event: &HookEvent, verdict: &HookVerdict, dur_ms: i64) {
        let obs = self.observer.read().ok().and_then(|g| g.clone());
        if let Some(cb) = obs {
            cb(hook_id, event, verdict, dur_ms);
        }
    }

    pub fn register(&self, hook: Arc<dyn AgentHook>) {
        let mut guard = self.hooks.write().expect("hook bus poisoned");
        guard.retain(|h| h.id() != hook.id());
        guard.push(hook);
    }

    pub fn unregister(&self, id: &str) {
        let mut guard = self.hooks.write().expect("hook bus poisoned");
        guard.retain(|h| h.id() != id);
    }

    pub fn len(&self) -> usize {
        self.hooks.read().expect("hook bus poisoned").len()
    }

    pub fn is_empty(&self) -> bool {
        self.len() == 0
    }

    /// 广播通知型钩子（忽略返回值，串行保序）。
    pub async fn emit(&self, event: HookEvent) {
        let snapshot = self.hooks.read().expect("hook bus poisoned").clone();
        for hook in snapshot {
            let started = Instant::now();
            let verdict = hook.on_event(&event).await;
            let dur_ms = started.elapsed().as_millis() as i64;
            self.notify_observer(hook.id(), &event, &verdict, dur_ms);
        }
    }

    /// 拦截型钩子分发：遇首个 `Block(reason)` 立即阻断；多钩子 `Modify(val)` 顺序串联，使后续钩子看见前序改写结果。
    pub async fn dispatch_intercept(&self, mut event: HookEvent) -> HookVerdict {
        let snapshot = self.hooks.read().expect("hook bus poisoned").clone();
        let mut modified: Option<Value> = None;
        for hook in snapshot {
            let started = Instant::now();
            let verdict = hook.on_event(&event).await;
            let dur_ms = started.elapsed().as_millis() as i64;
            self.notify_observer(hook.id(), &event, &verdict, dur_ms);
            match verdict {
                HookVerdict::Allow => {}
                HookVerdict::Modify(v) => {
                    if let HookEvent::ToolBefore {
                        ref mut arguments, ..
                    } = event
                    {
                        *arguments = v.clone();
                    }
                    modified = Some(v);
                }
                HookVerdict::Block(reason) => return HookVerdict::Block(reason),
            }
        }
        match modified {
            Some(v) => HookVerdict::Modify(v),
            None => HookVerdict::Allow,
        }
    }
}
