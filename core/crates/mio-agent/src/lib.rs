//! Agent 异步主循环、收件箱与 O(delta) 流式分片应用器（对齐 JVM `core:agent`）。

pub mod doom_loop;
pub mod hooks;
pub mod inbox;
pub mod loop_runner;
pub mod ports;
mod search_report;
pub mod stream_applier;
mod stream_applier_tools;

pub use doom_loop::{DoomLoopAction, DoomLoopDetector};
pub use hooks::{AgentHook, AgentHookBus, HookEvent, HookVerdict};
pub use inbox::{PendingInput, PendingKind, SessionInbox};
pub use loop_runner::AgentLoop;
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
                    required_receipt_id: None,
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

    #[test]
    fn applier_tracks_multistep_usage_signatures_and_tool_time() {
        let mut applier = RoundStreamApplier::new(Vec::new());
        applier.begin_step();
        applier
            .apply(ChatStreamEvent::ThinkingDelta("思".into()))
            .unwrap();
        let mut nb_payload = Map::new();
        nb_payload.insert("type".into(), json!("thinking"));
        nb_payload.insert("thinking".into(), json!("思"));
        nb_payload.insert("signature".into(), json!("sig_abc"));
        applier
            .apply(ChatStreamEvent::NativeBlockReceived(mio_llm::NativeBlock {
                protocol: mio_model::ProviderType::Claude,
                payload: nb_payload,
            }))
            .unwrap();
        applier
            .apply(ChatStreamEvent::Done {
                usage: Some(mio_llm::TokenUsage {
                    prompt_tokens: 100,
                    cached_tokens: 20,
                    completion_tokens: 30,
                    reported: None,
                }),
                paused: false,
            })
            .unwrap();
        let step1_msg = applier.build_step_assistant_message(Vec::new(), true);
        assert_eq!(step1_msg.native_blocks.len(), 1);
        assert_eq!(step1_msg.reasoning, "思");

        applier.record_tool_duration(450);
        applier.begin_step();
        applier
            .apply(ChatStreamEvent::TextDelta("答".into()))
            .unwrap();
        applier
            .apply(ChatStreamEvent::Done {
                usage: Some(mio_llm::TokenUsage {
                    prompt_tokens: 200,
                    cached_tokens: 50,
                    completion_tokens: 40,
                    reported: None,
                }),
                paused: true,
            })
            .unwrap();
        assert!(applier.paused());
        let (total, stats) = applier.current_stats(applier.started_at_ms() + 1000);
        assert_eq!(total.prompt_tokens, 300);
        assert_eq!(total.completion_tokens, 70);
        assert_eq!(applier.last_wire_usage().prompt_tokens, 200);
        assert_eq!(stats.request_count, 2);
        assert_eq!(stats.tool_time_ms, 450);
    }

    #[test]
    fn inbox_preserves_multimodal_parts_and_dequeues_receipts() {
        let inbox = SessionInbox::new();
        inbox.offer_receipt(
            "rc-1".into(),
            vec![ChatMessagePart::Text {
                content: "子代理完成".into(),
            }],
            "external",
        );
        inbox.offer_turn(
            vec![
                ChatMessagePart::Text {
                    content: "看图".into(),
                },
                ChatMessagePart::Image {
                    url: "file:///tmp/a.png".into(),
                },
            ],
            "user",
        );
        let first = inbox.take_next_turn().expect("turn first");
        assert_eq!(first.kind, PendingKind::Turn);
        assert_eq!(first.message.images.len(), 1);
        let second = inbox.take_next_turn().expect("receipt second");
        assert_eq!(second.kind, PendingKind::Receipt);
        assert_eq!(second.id, "rc-1");

        // 队列 64 条上限测试：满 64 条后 try_offer_turn 显式拒绝
        for i in 0..inbox::MAX_INBOX_ITEMS {
            assert!(
                inbox
                    .try_offer_turn(vec![ChatMessagePart::Text { content: format!("m-{i}") }], "user")
                    .is_ok()
            );
        }
        assert!(
            inbox
                .try_offer_turn(vec![ChatMessagePart::Text { content: "overflow".into() }], "user")
                .is_err()
        );
    }

    #[tokio::test]
    async fn hook_bus_chains_sequential_modify_verdicts() {
        struct AppendArgHook {
            id: &'static str,
            key: &'static str,
        }
        #[async_trait]
        impl AgentHook for AppendArgHook {
            fn id(&self) -> &str {
                self.id
            }
            async fn on_event(&self, event: &HookEvent) -> HookVerdict {
                if let HookEvent::ToolBefore { arguments, .. } = event {
                    let mut next = arguments.clone();
                    if let Some(obj) = next.as_object_mut() {
                        obj.insert(self.key.to_string(), json!(true));
                    }
                    return HookVerdict::Modify(next);
                }
                HookVerdict::Allow
            }
        }
        let bus = AgentHookBus::new();
        bus.register(Arc::new(AppendArgHook { id: "h1", key: "a" }));
        bus.register(Arc::new(AppendArgHook { id: "h2", key: "b" }));
        let v = bus
            .dispatch_intercept(HookEvent::ToolBefore {
                session_id: "s".into(),
                run_id: "r".into(),
                call_id: "c".into(),
                tool_name: "t".into(),
                arguments: json!({}),
            })
            .await;
        match v {
            HookVerdict::Modify(val) => {
                assert_eq!(val["a"], true);
                assert_eq!(val["b"], true);
            }
            other => panic!("expected chained Modify, got {other:?}"),
        }
    }

    #[tokio::test]
    async fn agent_loop_runs_past_64_steps_by_default_without_hard_cap() {
        struct ManyStepPorts {
            steps: Arc<AtomicU32>,
        }
        #[async_trait]
        impl AgentPorts for ManyStepPorts {
            async fn assemble(&self, _step: u32) -> Result<Vec<PromptMessage>, AgentLoopError> {
                Ok(vec![PromptMessage::text("user", "long task")])
            }
            fn prefix_revision(&self) -> Option<u64> {
                Some(1)
            }
            async fn request(
                &self,
                step: u32,
                _messages: &[PromptMessage],
                _cancel: CancellationToken,
            ) -> Result<AgentStepResult, AgentLoopError> {
                self.steps.fetch_add(1, Ordering::SeqCst);
                if step <= 70 {
                    let mut args = Map::new();
                    args.insert("idx".into(), json!(step));
                    return Ok(AgentStepResult {
                        tool_calls: vec![ToolCall {
                            id: format!("c-{step}"),
                            name: "work".into(),
                            arguments: args,
                            thought_signature: None,
                        }],
                        ..Default::default()
                    });
                }
                Ok(AgentStepResult {
                    text: "all 70 steps done".into(),
                    ..Default::default()
                })
            }
            async fn execute_tools(
                &self,
                step: u32,
                calls: &[ToolCall],
                _cancel: CancellationToken,
            ) -> Result<ToolBatchOutput, AgentLoopError> {
                Ok(ToolBatchOutput {
                    outcomes: vec![ToolOutcome {
                        call_id: calls[0].id.clone(),
                        tool_name: calls[0].name.clone(),
                        text: format!("ok-{step}"),
                        is_error: false,
                        required_receipt_id: None,
                    }],
                    messages: vec![PromptMessage::tool_result(&calls[0].id, &calls[0].name, format!("ok-{step}"))],
                })
            }
        }
        let steps = Arc::new(AtomicU32::new(0));
        let loop_runner = AgentLoop::new(
            ManyStepPorts { steps: steps.clone() },
            AgentSessionInfo {
                session_id: "s-long".into(),
                run_id: "r-long".into(),
                assistant_id: String::new(),
                model_wire_id: "m".into(),
            },
            SessionInbox::new(),
        );
        let res = loop_runner.run(CancellationToken::new()).await.unwrap();
        assert_eq!(res.status, AgentStatus::Completed);
        assert_eq!(res.steps, 71);
        assert_eq!(steps.load(Ordering::SeqCst), 71);
    }

    #[tokio::test]
    async fn agent_loop_soft_lands_with_final_summary_when_optional_max_steps_reached() {
        struct SoftLandPorts {
            final_called: Arc<AtomicU32>,
            finished: Arc<AtomicU32>,
        }
        #[async_trait]
        impl AgentPorts for SoftLandPorts {
            async fn assemble(&self, _step: u32) -> Result<Vec<PromptMessage>, AgentLoopError> {
                Ok(vec![PromptMessage::text("user", "bounded task")])
            }
            async fn request(
                &self,
                step: u32,
                _messages: &[PromptMessage],
                _cancel: CancellationToken,
            ) -> Result<AgentStepResult, AgentLoopError> {
                let mut args = Map::new();
                args.insert("i".into(), json!(step));
                Ok(AgentStepResult {
                    tool_calls: vec![ToolCall {
                        id: format!("tc-{step}"),
                        name: "step_tool".into(),
                        arguments: args,
                        thought_signature: None,
                    }],
                    ..Default::default()
                })
            }
            async fn request_final_summary(
                &self,
                _step: u32,
                messages: &[PromptMessage],
                _cancel: CancellationToken,
            ) -> Result<AgentStepResult, AgentLoopError> {
                self.final_called.fetch_add(1, Ordering::SeqCst);
                let last_text = messages.last().and_then(|m| m.texts.first()).cloned().unwrap_or_default();
                assert!(last_text.contains("软着陆"));
                Ok(AgentStepResult {
                    text: "总结进展".into(),
                    ..Default::default()
                })
            }
            async fn execute_tools(
                &self,
                step: u32,
                calls: &[ToolCall],
                _cancel: CancellationToken,
            ) -> Result<ToolBatchOutput, AgentLoopError> {
                Ok(ToolBatchOutput {
                    outcomes: vec![ToolOutcome {
                        call_id: calls[0].id.clone(),
                        tool_name: calls[0].name.clone(),
                        text: format!("res-{step}"),
                        is_error: false,
                        required_receipt_id: None,
                    }],
                    messages: vec![PromptMessage::tool_result(&calls[0].id, &calls[0].name, format!("res-{step}"))],
                })
            }
            async fn finish(&self, _result: &AgentRunResult) -> Result<(), AgentLoopError> {
                self.finished.fetch_add(1, Ordering::SeqCst);
                Ok(())
            }
        }
        let final_called = Arc::new(AtomicU32::new(0));
        let finished = Arc::new(AtomicU32::new(0));
        let loop_runner = AgentLoop::new(
            SoftLandPorts {
                final_called: final_called.clone(),
                finished: finished.clone(),
            },
            AgentSessionInfo {
                session_id: "s-soft".into(),
                run_id: "r-soft".into(),
                assistant_id: String::new(),
                model_wire_id: "m".into(),
            },
            SessionInbox::new(),
        )
        .with_max_steps(2);
        let res = loop_runner.run(CancellationToken::new()).await.unwrap();
        assert_eq!(res.status, AgentStatus::Completed);
        assert_eq!(res.steps, 2, "软着陆返回步数应与 JVM 统一为 limit");
        assert_eq!(final_called.load(Ordering::SeqCst), 1);
        assert_eq!(finished.load(Ordering::SeqCst), 1);
    }

    #[tokio::test]
    async fn consecutive_pause_turns_are_capped_while_finite_pauses_succeed() {
        struct PausePorts {
            pauses_before_done: u32,
            calls: Arc<AtomicU32>,
        }
        #[async_trait]
        impl AgentPorts for PausePorts {
            async fn assemble(&self, _step: u32) -> Result<Vec<PromptMessage>, AgentLoopError> {
                Ok(vec![PromptMessage::text("user", "search")])
            }
            async fn request(
                &self,
                _step: u32,
                _messages: &[PromptMessage],
                _cancel: CancellationToken,
            ) -> Result<AgentStepResult, AgentLoopError> {
                let n = self.calls.fetch_add(1, Ordering::SeqCst) + 1;
                if n <= self.pauses_before_done {
                    Ok(AgentStepResult {
                        text: format!("part-{n}"),
                        paused: true,
                        ..Default::default()
                    })
                } else {
                    Ok(AgentStepResult {
                        text: "final answer".into(),
                        paused: false,
                        ..Default::default()
                    })
                }
            }
            async fn execute_tools(
                &self,
                _step: u32,
                _calls: &[ToolCall],
                _cancel: CancellationToken,
            ) -> Result<ToolBatchOutput, AgentLoopError> {
                Ok(ToolBatchOutput::default())
            }
            async fn finish(&self, _result: &AgentRunResult) -> Result<(), AgentLoopError> {
                Ok(())
            }
        }

        // 正例：连续 2 次 pause_turn 后正常输出最终答案，成功完成
        let ok_calls = Arc::new(AtomicU32::new(0));
        let ok_loop = AgentLoop::new(
            PausePorts {
                pauses_before_done: 2,
                calls: ok_calls.clone(),
            },
            AgentSessionInfo {
                session_id: "s-pause-ok".into(),
                run_id: "r-ok".into(),
                assistant_id: String::new(),
                model_wire_id: "claude".into(),
            },
            SessionInbox::new(),
        );
        let ok_res = ok_loop.run(CancellationToken::new()).await.unwrap();
        assert_eq!(ok_res.status, AgentStatus::Completed);
        assert_eq!(ok_calls.load(Ordering::SeqCst), 3);

        // 反例：无限连续 pause_turn 必须在第 9 次触发熔断报错，绝不死循环
        let bad_calls = Arc::new(AtomicU32::new(0));
        let bad_loop = AgentLoop::new(
            PausePorts {
                pauses_before_done: 100,
                calls: bad_calls.clone(),
            },
            AgentSessionInfo {
                session_id: "s-pause-inf".into(),
                run_id: "r-inf".into(),
                assistant_id: String::new(),
                model_wire_id: "claude".into(),
            },
            SessionInbox::new(),
        );
        let err = bad_loop
            .run(CancellationToken::new())
            .await
            .expect_err("infinite pause_turn must trip cap");
        assert!(err.to_string().contains("pause_turn"), "unexpected err: {err}");
        assert_eq!(bad_calls.load(Ordering::SeqCst), 9);
    }

    #[test]
    fn search_update_canonicalizes_and_merges_for_dual_core_wire_compat() {
        let mut applier = RoundStreamApplier::new(Vec::new());
        let d1 = applier
            .apply(ChatStreamEvent::SearchUpdate(json!({
                "provider": "claude",
                "status": "searching",
                "queries": ["mio single track"],
                "sources": []
            })))
            .unwrap();
        assert_eq!(d1.patches.len(), 1);
        let d2 = applier
            .apply(ChatStreamEvent::SearchUpdate(json!({
                "provider": "claude",
                "status": "completed",
                "queries": ["mio single track", "rust"],
                "sources": [{"title": "Rust", "url": "https://rust-lang.org"}]
            })))
            .unwrap();
        assert_eq!(d2.patches.len(), 1);
        let ChatMessagePart::WebSearch { report } = &applier.parts()[0] else {
            panic!("expected WebSearch part");
        };
        assert_eq!(report["channel"], json!("CLAUDE"));
        assert_eq!(report["used"], json!(true));
        assert_eq!(report["running"], json!(false));
        assert_eq!(report["queries"], json!(["mio single track", "rust"]));
        assert_eq!(
            report["citations"],
            json!([{"url": "https://rust-lang.org", "title": "Rust"}])
        );
    }
}
