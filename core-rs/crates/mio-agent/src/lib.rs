//! Agent 异步主循环、收件箱与 O(delta) 流式分片应用器（对齐 JVM `core:agent`）。

pub mod hooks;
pub mod inbox;
pub mod loop_runner;
pub mod ports;
pub mod stream_applier;

pub use hooks::{AgentHook, AgentHookBus, HookEvent, HookVerdict};
pub use inbox::{PendingInput, PendingKind, SessionInbox};
pub use loop_runner::{AgentLoop, DEFAULT_MAX_STEPS};
pub use ports::{
    AgentLoopError, AgentPorts, AgentRunResult, AgentSessionInfo, AgentStatus, AgentStepResult,
    ToolBatchOutput, ToolOutcome,
};
pub use stream_applier::{AppliedDelta, RoundStreamApplier, LIVE_STATS_THROTTLE_MS};

pub const CRATE_NAME: &str = "mio-agent";

#[cfg(test)]
mod tests {
    use super::*;
    use async_trait::async_trait;
    use mio_llm::{ChatStreamEvent, PromptMessage, ToolCall};
    use mio_model::{ChatMessagePart, PartPatch, PartPatchCodec};
    use serde_json::{json, Map};
    use std::sync::atomic::{AtomicU32, Ordering};
    use std::sync::{Arc, Mutex};
    use tokio_util::sync::CancellationToken;

    struct ScriptedPorts {
        assemble_calls: Arc<AtomicU32>,
        step_calls: Arc<AtomicU32>,
        injected_steers: Arc<Mutex<Vec<String>>>,
        inbox: SessionInbox,
    }

    #[async_trait]
    impl AgentPorts for ScriptedPorts {
        async fn assemble(&self, _step: u32) -> Result<Vec<PromptMessage>, AgentLoopError> {
            self.assemble_calls.fetch_add(1, Ordering::SeqCst);
            Ok(vec![PromptMessage::text("user", "start")])
        }

        fn prefix_revision(&self) -> Option<u64> {
            Some(42) // 固定指纹：验证 KV 前缀锁定不会在步间重复 assemble
        }

        async fn request(
            &self,
            step: u32,
            messages: &[PromptMessage],
            _cancel: CancellationToken,
        ) -> Result<AgentStepResult, AgentLoopError> {
            self.step_calls.fetch_add(1, Ordering::SeqCst);
            if step == 1 {
                // 模拟用户在第一步运行期间投递一条立即插话
                self.inbox.offer_steer(
                    vec![ChatMessagePart::Text {
                        content: "顺便改用简洁口吻".into(),
                    }],
                    "user",
                );
                let mut args = Map::new();
                args.insert("city".into(), json!("Beijing"));
                return Ok(AgentStepResult {
                    text: "我去查天气".into(),
                    tool_calls: vec![ToolCall {
                        id: "tc-1".into(),
                        name: "weather".into(),
                        arguments: args,
                        thought_signature: None,
                    }],
                    ..AgentStepResult::default()
                });
            }
            // 第 2 步应当同时看到工具结果与步边界注入的立即插话
            assert!(messages.iter().any(|m| m.role == "tool"));
            assert!(messages
                .iter()
                .any(|m| m.texts.iter().any(|t| t.contains("顺便改用简洁口吻"))));
            Ok(AgentStepResult {
                text: "北京晴，22度。".into(),
                ..AgentStepResult::default()
            })
        }

        async fn execute_tools(
            &self,
            _step: u32,
            calls: &[ToolCall],
            _cancel: CancellationToken,
        ) -> Result<ToolBatchOutput, AgentLoopError> {
            let mut outcomes = Vec::new();
            let mut messages = Vec::new();
            for c in calls {
                outcomes.push(ToolOutcome {
                    call_id: c.id.clone(),
                    tool_name: c.name.clone(),
                    text: "Sunny 22C".into(),
                    is_error: false,
                });
                messages.push(PromptMessage::tool_result(
                    c.id.clone(),
                    c.name.clone(),
                    "Sunny 22C",
                ));
            }
            Ok(ToolBatchOutput { outcomes, messages })
        }

        async fn on_step_inputs(&self, inputs: &[PendingInput]) -> Result<bool, AgentLoopError> {
            let mut guard = self.injected_steers.lock().unwrap();
            for i in inputs {
                guard.push(i.preview.clone());
            }
            Ok(true)
        }
    }

    #[tokio::test]
    async fn agent_loop_locks_kv_prefix_runs_tools_and_injects_steer() {
        let inbox = SessionInbox::new();
        let assemble_calls = Arc::new(AtomicU32::new(0));
        let step_calls = Arc::new(AtomicU32::new(0));
        let injected_steers = Arc::new(Mutex::new(Vec::new()));

        let ports = ScriptedPorts {
            assemble_calls: assemble_calls.clone(),
            step_calls: step_calls.clone(),
            injected_steers: injected_steers.clone(),
            inbox: inbox.clone(),
        };
        let info = AgentSessionInfo {
            session_id: "s-1".into(),
            run_id: "r-1".into(),
            assistant_id: String::new(),
            model_wire_id: "gpt-4o".into(),
        };
        let loop_runner = AgentLoop::new(ports, info, inbox.clone());
        let res = loop_runner.run(CancellationToken::new()).await.unwrap();

        assert_eq!(res.status, AgentStatus::Completed);
        assert_eq!(res.steps, 2);
        // KV 前缀锁定：全程只 assemble 了一次
        assert_eq!(assemble_calls.load(Ordering::SeqCst), 1);
        assert_eq!(step_calls.load(Ordering::SeqCst), 2);
        assert_eq!(
            injected_steers.lock().unwrap().as_slice(),
            &["顺便改用简洁口吻".to_string()]
        );
        assert!(!inbox.has_steer());
    }

    #[test]
    fn round_stream_applier_produces_exact_part_patches() {
        let mut applier = RoundStreamApplier::new(Vec::new());
        let mut client_parts: Vec<ChatMessagePart> = Vec::new();

        let d1 = applier
            .apply(ChatStreamEvent::ThinkingDelta("思考1".into()))
            .unwrap();
        PartPatchCodec::apply(&mut client_parts, &d1.patches);

        let d2 = applier
            .apply(ChatStreamEvent::ThinkingDelta("思考2".into()))
            .unwrap();
        PartPatchCodec::apply(&mut client_parts, &d2.patches);
        assert!(matches!(
            d2.patches.first(),
            Some(PartPatch::AppendThinking { index: 0, delta, .. }) if delta == "思考2"
        ));

        let d3 = applier
            .apply(ChatStreamEvent::TextDelta("你好".into()))
            .unwrap();
        PartPatchCodec::apply(&mut client_parts, &d3.patches);

        let d4 = applier
            .apply(ChatStreamEvent::TextDelta("世界".into()))
            .unwrap();
        PartPatchCodec::apply(&mut client_parts, &d4.patches);

        let d5 = applier.apply(ChatStreamEvent::done()).unwrap();
        PartPatchCodec::apply(&mut client_parts, &d5.patches);

        assert_eq!(client_parts.len(), 2);
        assert!(matches!(
            &client_parts[0],
            ChatMessagePart::Thinking { content, finished_at: Some(_), .. } if content == "思考1思考2"
        ));
        assert_eq!(
            client_parts[1],
            ChatMessagePart::Text {
                content: "你好世界".into()
            }
        );
    }
}
