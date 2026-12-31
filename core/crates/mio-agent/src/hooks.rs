//! Agent 全生命周期事件钩子总线（28 个全平台标准钩子点，1:1 对齐 JVM `PluginSignalEvents`），
//! 同时支持标准点分信号名（`turn.before` / `output.ready`）与旧下划线别名（`turn_before`），
//! 供插件拦截、审计、改写参数、后台守护订阅与 `.mio/hooks.json` 工作区钩子监听。

use async_trait::async_trait;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::sync::{Arc, RwLock};
use std::time::Instant;

/// Agent 生命周期 28 处全量标准钩子事件（字段统一序列化为 camelCase，与官方插件契约对齐）。
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(tag = "hook", rename_all = "snake_case", rename_all_fields = "camelCase")]
pub enum HookEvent {
    TurnBefore {
        session_id: String,
        run_id: String,
        #[serde(default)]
        input_text: String,
    },
    TurnAfter {
        session_id: String,
        run_id: String,
        state: String,
        #[serde(default)]
        candidate_text: String,
    },
    TurnStopping {
        session_id: String,
        run_id: String,
        reason: String,
    },
    TurnCommitted {
        session_id: String,
        run_id: String,
        message_id: String,
    },
    TurnError {
        session_id: String,
        run_id: String,
        error: String,
    },
    StepBefore {
        session_id: String,
        run_id: String,
        step: u32,
    },
    StepAfter {
        session_id: String,
        run_id: String,
        step: u32,
        tool_call_count: usize,
    },
    PromptTransform {
        session_id: String,
        run_id: String,
        step: u32,
        payload: Value,
    },
    PromptPrefixRevision {
        session_id: String,
        run_id: String,
        prefix: String,
    },
    PromptMacros {
        session_id: String,
        run_id: String,
        macros: Value,
    },
    RequestBefore {
        session_id: String,
        run_id: String,
        step: u32,
        model_id: String,
        message_count: usize,
    },
    RequestAfter {
        session_id: String,
        run_id: String,
        step: u32,
        model_id: String,
        text_chars: usize,
        tool_calls: usize,
    },
    RequestError {
        session_id: String,
        run_id: String,
        step: u32,
        model_id: String,
        error: String,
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
    ToolError {
        session_id: String,
        run_id: String,
        call_id: String,
        tool_name: String,
        error: String,
    },
    PermissionRequest {
        session_id: String,
        run_id: String,
        tool_name: String,
        display: String,
    },
    CompactBefore {
        session_id: String,
        estimated_tokens: usize,
    },
    CompactAfter {
        session_id: String,
        folded_count: usize,
        freed_tokens: i32,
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
    OutputReady {
        session_id: String,
        run_id: String,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        origin_run_id: Option<String>,
        output_id: String,
        text: String,
        artifacts: Value,
    },
    SessionCreated {
        session_id: String,
    },
    SessionUpdated {
        session_id: String,
    },
    SessionDeleted {
        session_id: String,
    },
    SessionStartup {
        session_id: String,
    },
    SessionResume {
        session_id: String,
    },
    SessionCompact {
        session_id: String,
    },
}

impl HookEvent {
    /// 旧下划线事件名（兼容历史钩子声明）。
    pub fn event_name(&self) -> &'static str {
        match self {
            Self::TurnBefore { .. } => "turn_before",
            Self::TurnAfter { .. } => "turn_after",
            Self::TurnStopping { .. } => "turn_stopping",
            Self::TurnCommitted { .. } => "turn_committed",
            Self::TurnError { .. } => "turn_error",
            Self::StepBefore { .. } => "step_before",
            Self::StepAfter { .. } => "step_after",
            Self::PromptTransform { .. } => "prompt_transform",
            Self::PromptPrefixRevision { .. } => "prompt_prefix_revision",
            Self::PromptMacros { .. } => "prompt_macros",
            Self::RequestBefore { .. } => "request_before",
            Self::RequestAfter { .. } => "request_after",
            Self::RequestError { .. } => "request_error",
            Self::ToolBefore { .. } => "tool_before",
            Self::ToolAfter { .. } => "tool_after",
            Self::ToolError { .. } => "tool_error",
            Self::PermissionRequest { .. } => "permission_request",
            Self::CompactBefore { .. } => "compact_before",
            Self::CompactAfter { .. } => "compact_after",
            Self::SubagentStart { .. } => "subagent_start",
            Self::SubagentEnd { .. } => "subagent_end",
            Self::OutputReady { .. } => "output_ready",
            Self::SessionCreated { .. } => "session_created",
            Self::SessionUpdated { .. } => "session_updated",
            Self::SessionDeleted { .. } => "session_deleted",
            Self::SessionStartup { .. } => "session_startup",
            Self::SessionResume { .. } => "session_resume",
            Self::SessionCompact { .. } => "session_compact",
        }
    }

    /// JVM 统一信号灯标准点分名（如 `turn.before` / `output.ready` / `tool.before`）。
    pub fn signal_name(&self) -> &'static str {
        match self {
            Self::TurnBefore { .. } => "turn.before",
            Self::TurnAfter { .. } => "turn.after",
            Self::TurnStopping { .. } => "turn.stopping",
            Self::TurnCommitted { .. } => "turn.committed",
            Self::TurnError { .. } => "turn.error",
            Self::StepBefore { .. } => "step.before",
            Self::StepAfter { .. } => "step.after",
            Self::PromptTransform { .. } => "prompt.transform",
            Self::PromptPrefixRevision { .. } => "prompt.prefix_revision",
            Self::PromptMacros { .. } => "prompt.macros",
            Self::RequestBefore { .. } => "request.before",
            Self::RequestAfter { .. } => "request.after",
            Self::RequestError { .. } => "request.error",
            Self::ToolBefore { .. } => "tool.before",
            Self::ToolAfter { .. } => "tool.after",
            Self::ToolError { .. } => "tool.error",
            Self::PermissionRequest { .. } => "permission.request",
            Self::CompactBefore { .. } => "compact.before",
            Self::CompactAfter { .. } => "compact.after",
            Self::SubagentStart { .. } => "subagent.start",
            Self::SubagentEnd { .. } => "subagent.end",
            Self::OutputReady { .. } => "output.ready",
            Self::SessionCreated { .. } => "session.created",
            Self::SessionUpdated { .. } => "session.updated",
            Self::SessionDeleted { .. } => "session.deleted",
            Self::SessionStartup { .. } => "session.startup",
            Self::SessionResume { .. } => "session.resume",
            Self::SessionCompact { .. } => "session.compact",
        }
    }

    /// 归一化匹配任意事件声明（同时兼容 `"turn.before"` 与 `"turn_before"`）。
    pub fn matches_declared(&self, declared: &str) -> bool {
        let d = declared.trim();
        d.eq_ignore_ascii_case(self.signal_name()) || d.eq_ignore_ascii_case(self.event_name())
    }

    pub fn session_id(&self) -> &str {
        match self {
            Self::TurnBefore { session_id, .. }
            | Self::TurnAfter { session_id, .. }
            | Self::TurnStopping { session_id, .. }
            | Self::TurnCommitted { session_id, .. }
            | Self::TurnError { session_id, .. }
            | Self::StepBefore { session_id, .. }
            | Self::StepAfter { session_id, .. }
            | Self::PromptTransform { session_id, .. }
            | Self::PromptPrefixRevision { session_id, .. }
            | Self::PromptMacros { session_id, .. }
            | Self::RequestBefore { session_id, .. }
            | Self::RequestAfter { session_id, .. }
            | Self::RequestError { session_id, .. }
            | Self::ToolBefore { session_id, .. }
            | Self::ToolAfter { session_id, .. }
            | Self::ToolError { session_id, .. }
            | Self::PermissionRequest { session_id, .. }
            | Self::CompactBefore { session_id, .. }
            | Self::CompactAfter { session_id, .. }
            | Self::OutputReady { session_id, .. }
            | Self::SessionCreated { session_id }
            | Self::SessionUpdated { session_id }
            | Self::SessionDeleted { session_id }
            | Self::SessionStartup { session_id }
            | Self::SessionResume { session_id }
            | Self::SessionCompact { session_id } => session_id.as_str(),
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
            | Self::TurnStopping { run_id, .. }
            | Self::TurnCommitted { run_id, .. }
            | Self::TurnError { run_id, .. }
            | Self::StepBefore { run_id, .. }
            | Self::StepAfter { run_id, .. }
            | Self::PromptTransform { run_id, .. }
            | Self::PromptPrefixRevision { run_id, .. }
            | Self::PromptMacros { run_id, .. }
            | Self::RequestBefore { run_id, .. }
            | Self::RequestAfter { run_id, .. }
            | Self::RequestError { run_id, .. }
            | Self::ToolBefore { run_id, .. }
            | Self::ToolAfter { run_id, .. }
            | Self::ToolError { run_id, .. }
            | Self::PermissionRequest { run_id, .. }
            | Self::OutputReady { run_id, .. } => Some(run_id.as_str()),
            Self::CompactBefore { .. }
            | Self::CompactAfter { .. }
            | Self::SubagentStart { .. }
            | Self::SubagentEnd { .. }
            | Self::SessionCreated { .. }
            | Self::SessionUpdated { .. }
            | Self::SessionDeleted { .. }
            | Self::SessionStartup { .. }
            | Self::SessionResume { .. }
            | Self::SessionCompact { .. } => None,
        }
    }
}

pub type HookObserver = Arc<dyn Fn(&str, &HookEvent, &HookVerdict, i64) + Send + Sync>;

/// 钩子裁决：放行、改写载荷或阻断（拦截点如 `ToolBefore` / `PromptTransform` 生效）。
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

    /// 拦截型钩子分发：遇首个 `Block(reason)` 立即阻断；多钩子 `Modify(val)` 顺序串联，使后续钩子看见前序改写结果，
    /// 并合并同类增量修改（如 `TurnBefore.promptAdditions`、`TurnAfter` 连续 `append`/`replace`），避免后序钩子静默覆盖前序结果。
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
                    apply_hook_modification(&mut event, &mut modified, v);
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

fn apply_hook_modification(event: &mut HookEvent, acc: &mut Option<Value>, next: Value) {
    match event {
        HookEvent::ToolBefore {
            ref mut arguments, ..
        } => {
            *arguments = next.clone();
            *acc = Some(next);
        }
        HookEvent::PromptTransform {
            ref mut payload, ..
        } => {
            *payload = next.clone();
            *acc = Some(next);
        }
        HookEvent::PromptMacros { ref mut macros, .. } => {
            *macros = next.clone();
            *acc = Some(next);
        }
        HookEvent::TurnBefore { .. } => {
            if let (Some(Value::Object(prev_obj)), Value::Object(mut next_obj)) =
                (acc.as_mut(), next.clone())
            {
                if let Some(Value::Array(next_adds)) = next_obj.remove("promptAdditions") {
                    let entry = prev_obj
                        .entry("promptAdditions".to_string())
                        .or_insert_with(|| Value::Array(Vec::new()));
                    if let Value::Array(prev_adds) = entry {
                        prev_adds.extend(next_adds);
                    } else {
                        *entry = Value::Array(next_adds);
                    }
                }
                for (k, v) in next_obj {
                    prev_obj.insert(k, v);
                }
            } else {
                *acc = Some(next);
            }
        }
        HookEvent::TurnAfter {
            ref mut candidate_text,
            ..
        } => {
            let next_action = next.get("action").and_then(Value::as_str).unwrap_or("");
            let next_text = next.get("text").and_then(Value::as_str).unwrap_or("");
            match next_action {
                "replace" if !next_text.is_empty() => {
                    *candidate_text = next_text.to_string();
                    *acc = Some(next);
                }
                "append" if !next_text.is_empty() => {
                    candidate_text.push_str(next_text);
                    if let Some(Value::Object(prev_obj)) = acc.as_mut() {
                        let prev_action = prev_obj
                            .get("action")
                            .and_then(Value::as_str)
                            .unwrap_or("")
                            .to_string();
                        if prev_action == "append" || prev_action == "replace" {
                            let prev_text = prev_obj
                                .get("text")
                                .and_then(Value::as_str)
                                .unwrap_or("");
                            let combined = format!("{prev_text}{next_text}");
                            prev_obj.insert("text".to_string(), Value::String(combined));
                            return;
                        }
                    }
                    *acc = Some(next);
                }
                _ => {
                    *acc = Some(next);
                }
            }
        }
        _ => {
            *acc = Some(next);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    use std::sync::Mutex;

    struct FnHook {
        id: String,
        seen: Arc<Mutex<Vec<HookEvent>>>,
        verdict: HookVerdict,
    }

    #[async_trait]
    impl AgentHook for FnHook {
        fn id(&self) -> &str {
            &self.id
        }

        async fn on_event(&self, event: &HookEvent) -> HookVerdict {
            self.seen.lock().expect("seen lock").push(event.clone());
            self.verdict.clone()
        }
    }

    #[tokio::test]
    async fn dispatch_intercept_merges_turn_before_prompt_additions_across_hooks() {
        let bus = AgentHookBus::new();
        let seen = Arc::new(Mutex::new(Vec::new()));
        bus.register(Arc::new(FnHook {
            id: "h1".into(),
            seen: seen.clone(),
            verdict: HookVerdict::Modify(json!({ "promptAdditions": ["rule-a"] })),
        }));
        bus.register(Arc::new(FnHook {
            id: "h2".into(),
            seen: seen.clone(),
            verdict: HookVerdict::Modify(json!({ "promptAdditions": ["rule-b"] })),
        }));
        let res = bus
            .dispatch_intercept(HookEvent::TurnBefore {
                session_id: "s1".into(),
                run_id: "r1".into(),
                input_text: "hi".into(),
            })
            .await;
        assert_eq!(
            res,
            HookVerdict::Modify(json!({ "promptAdditions": ["rule-a", "rule-b"] }))
        );
    }

    #[tokio::test]
    async fn dispatch_intercept_chains_turn_after_replace_and_append_with_updated_candidate() {
        let bus = AgentHookBus::new();
        let seen = Arc::new(Mutex::new(Vec::new()));
        bus.register(Arc::new(FnHook {
            id: "h1".into(),
            seen: seen.clone(),
            verdict: HookVerdict::Modify(json!({ "action": "replace", "text": "clean" })),
        }));
        bus.register(Arc::new(FnHook {
            id: "h2".into(),
            seen: seen.clone(),
            verdict: HookVerdict::Modify(json!({ "action": "append", "text": " + footer" })),
        }));
        let res = bus
            .dispatch_intercept(HookEvent::TurnAfter {
                session_id: "s1".into(),
                run_id: "r1".into(),
                state: "COMPLETED".into(),
                candidate_text: "raw".into(),
            })
            .await;
        assert_eq!(
            res,
            HookVerdict::Modify(json!({ "action": "replace", "text": "clean + footer" }))
        );
        let events = seen.lock().expect("seen lock");
        assert_eq!(events.len(), 2);
        match &events[1] {
            HookEvent::TurnAfter { candidate_text, .. } => assert_eq!(candidate_text, "clean"),
            other => panic!("unexpected event: {other:?}"),
        }
    }

    #[tokio::test]
    async fn dispatch_intercept_propagates_prompt_transform_payload_to_next_hook() {
        let bus = AgentHookBus::new();
        let seen = Arc::new(Mutex::new(Vec::new()));
        bus.register(Arc::new(FnHook {
            id: "h1".into(),
            seen: seen.clone(),
            verdict: HookVerdict::Modify(json!({ "step": 1 })),
        }));
        bus.register(Arc::new(FnHook {
            id: "h2".into(),
            seen: seen.clone(),
            verdict: HookVerdict::Allow,
        }));
        let res = bus
            .dispatch_intercept(HookEvent::PromptTransform {
                session_id: "s1".into(),
                run_id: "r1".into(),
                step: 1,
                payload: json!({ "step": 0 }),
            })
            .await;
        assert_eq!(res, HookVerdict::Modify(json!({ "step": 1 })));
        let events = seen.lock().expect("seen lock");
        match &events[1] {
            HookEvent::PromptTransform { payload, .. } => assert_eq!(*payload, json!({ "step": 1 })),
            other => panic!("unexpected event: {other:?}"),
        }
    }
}
