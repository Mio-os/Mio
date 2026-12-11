//! Agent 全生命周期事件钩子总线（10 个标准钩子点），供插件拦截、审计、改写参数与后台扩展监听。

use async_trait::async_trait;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::sync::{Arc, RwLock};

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

/// 进程级异步钩子总线（无锁读优先，支持运行期热插拔插件钩子）。
#[derive(Clone, Default)]
pub struct AgentHookBus {
    hooks: Arc<RwLock<Vec<Arc<dyn AgentHook>>>>,
}

impl AgentHookBus {
    pub fn new() -> Self {
        Self::default()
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
            let _ = hook.on_event(&event).await;
        }
    }

    /// 拦截型钩子分发：遇首个 `Block(reason)` 立即阻断；若返回 `Modify(val)` 则返回修改后载荷。
    pub async fn dispatch_intercept(&self, event: HookEvent) -> HookVerdict {
        let snapshot = self.hooks.read().expect("hook bus poisoned").clone();
        let mut modified: Option<Value> = None;
        for hook in snapshot {
            match hook.on_event(&event).await {
                HookVerdict::Allow => {}
                HookVerdict::Modify(v) => modified = Some(v),
                HookVerdict::Block(reason) => return HookVerdict::Block(reason),
            }
        }
        match modified {
            Some(v) => HookVerdict::Modify(v),
            None => HookVerdict::Allow,
        }
    }
}
