//! 提示词单轨编译管线：显式预设展开、宏引擎、`fancy-regex` 显示正则与上下文四门禁压缩。

pub mod builder;
pub mod builtin_presets;
pub mod compression;
pub mod history;
pub mod macro_engine;
mod macro_vars;
pub mod preset;
pub mod regex_engine;
pub mod server_state;

pub use builder::{PipelineCard, PipelineConfig, PipelineMessage, PipelineResult, PromptBuilder};
pub use builtin_presets::{
    builtin_seed_presets, create_default_builtin_preset, create_memory_preset, create_zcode_preset,
};
pub use compression::{
    effective_context_window, resolve_context_window, ChainWindow, CompressConfig,
    CompressDecision, CompressTrigger, CompressionBudget, CompressionPlanner, FoldPlan,
    SkipReason, COMPRESS_CHUNK_MAX_MESSAGES, DEFAULT_CONTEXT_WINDOW_TOKENS,
    FALLBACK_CONTEXT_WINDOW_TOKENS,
};
pub use history::{
    has_unsigned_claude_tool_history, history_from_timeline, history_from_timeline_for_target,
    HistoryReplayContext, GEMINI_SKIP_THOUGHT_SIGNATURE,
};
pub use macro_engine::{MacroChatMessage, MacroContext, MacroEngine};
pub use preset::{
    ChatHistoryLine, DefaultPresetFactory, ExpansionResult, PresetExpander, PresetMsg, PresetTrace,
};
pub use regex_engine::{
    validate_regex_pattern, RegexApplied, RegexEngine, RegexRunBudget, RegexRunResult,
};
pub use server_state::{
    build_server_state_anchor_payload, compute_ancestor_hash, is_server_state_anchor,
    resolve_server_state_resume, server_state_ttl_ms, GEMINI_SERVER_STATE_TTL_MS,
    OPENAI_SERVER_STATE_TTL_MS, SERVER_STATE_ANCHOR_KIND,
};

pub const CRATE_NAME: &str = "mio-prompt";

#[cfg(test)]
mod tests {
    use super::*;
    use mio_model::{
        ChatMessage, ChatMessagePart, ChatRole, PresetEntry, RegexPlacement, RegexScope,
        RegexScript, TavernPreset,
    };
    use serde_json::json;
    use std::collections::{BTreeSet, HashSet};

    fn make_msg(id: &str, role: ChatRole, text: &str, created_at: i64) -> ChatMessage {
        ChatMessage {
            id: id.into(),
            role,
            parts: vec![ChatMessagePart::Text {
                content: text.into(),
            }],
            slot_id: Some(id.into()),
            slot_order: 0,
            version_index: 0,
            is_selected: true,
            model_id: None,
            source: "user".into(),
            created_at,
            finished_at: Some(created_at),
            usage: None,
            last_usage: None,
            stats: None,
            receipt_placement: None,
        }
    }

    #[test]
    fn prompt_builder_expands_preset_depth_macros_and_squashes_system() {
        let preset = TavernPreset {
            id: "p1".into(),
            name: "Custom".into(),
            squash_system_messages: true,
            entries: vec![
                PresetEntry {
                    entry_index: 0,
                    identifier: "main".into(),
                    name: "Main".into(),
                    enabled: true,
                    role: "system".into(),
                    content: "You are {{char}} talking to {{user}}. {{setvar::mood::happy}}{{if {{hasTool::todo_write}}}}Use todo_write!{{else}}No todo.{{/if}}".into(),
                    injection_position: None,
                    injection_depth: None,
                    injection_order: None,
                    system_prompt: true,
                    marker: false,
                    forbid_overrides: false,
                    mounted: true,
                },
                PresetEntry {
                    entry_index: 1,
                    identifier: "charDescription".into(),
                    name: "Desc".into(),
                    enabled: true,
                    role: "system".into(),
                    content: "{{description}} Mood={{getvar::mood}}".into(),
                    injection_position: None,
                    injection_depth: None,
                    injection_order: None,
                    system_prompt: true,
                    marker: false,
                    forbid_overrides: false,
                    mounted: true,
                },
                PresetEntry {
                    entry_index: 2,
                    identifier: "chatHistory".into(),
                    name: "History".into(),
                    enabled: true,
                    role: "system".into(),
                    content: String::new(),
                    injection_position: None,
                    injection_depth: None,
                    injection_order: None,
                    system_prompt: true,
                    marker: true,
                    forbid_overrides: false,
                    mounted: true,
                },
                PresetEntry {
                    entry_index: 3,
                    identifier: "reminder".into(),
                    name: "Depth1".into(),
                    enabled: true,
                    role: "system".into(),
                    content: "Stay concise for {{user}}.".into(),
                    injection_position: Some(1),
                    injection_depth: Some(1),
                    injection_order: Some(10),
                    system_prompt: false,
                    marker: false,
                    forbid_overrides: false,
                    mounted: true,
                },
            ],
        };

        let card = PipelineCard {
            name: "Mio".into(),
            description: "A fast Rust assistant for {{user}}.".into(),
            ..PipelineCard::default()
        };
        let history = vec![
            ChatHistoryLine {
                role: "user".into(),
                content: "First question".into(),
                ..ChatHistoryLine::default()
            },
            ChatHistoryLine {
                role: "assistant".into(),
                content: "First answer".into(),
                ..ChatHistoryLine::default()
            },
            ChatHistoryLine {
                role: "user".into(),
                content: "Second question".into(),
                ..ChatHistoryLine::default()
            },
        ];
        let mut tool_names = BTreeSet::new();
        tool_names.insert("TODO_WRITE".into());
        let cfg = PipelineConfig {
            user_name: "Alice".into(),
            tool_names,
            ..PipelineConfig::default()
        };

        let res = PromptBuilder::build(&card, Some(&preset), &history, &cfg);
        assert!(res.unresolved.is_empty(), "unresolved: {:?}", res.unresolved);
        // main + charDescription 被合并为第 0 条 system
        assert_eq!(res.messages[0].role, "system");
        assert!(res.messages[0]
            .content
            .contains("You are Mio talking to Alice. Use todo_write!"));
        assert!(res.messages[0]
            .content
            .contains("A fast Rust assistant for Alice. Mood=happy"));
        // depth=1 插入在最后一条 user 消息之前（索引 3）
        assert_eq!(res.messages[3].role, "system");
        assert_eq!(res.messages[3].content, "Stay concise for Alice.");
        assert_eq!(res.messages[4].role, "user");
        assert_eq!(res.messages[4].content, "Second question");
    }

    #[test]
    fn prompt_builder_without_preset_passes_pure_chat_history_without_fallback_or_card_injection() {
        let card = PipelineCard {
            name: "Mio".into(),
            description: "Should not be injected without preset.".into(),
            personality: "Calm".into(),
            scenario: "Lab".into(),
            first_mes: "Hello from card".into(),
            mes_example: String::new(),
        };
        let history = vec![ChatHistoryLine {
            role: "user".into(),
            content: "Hi".into(),
            ..ChatHistoryLine::default()
        }];
        let cfg = PipelineConfig {
            user_name: "Alice".into(),
            ..PipelineConfig::default()
        };

        let res = PromptBuilder::build(&card, None, &history, &cfg);
        assert!(res.trace.is_empty());
        assert_eq!(res.messages.len(), 1);
        assert_eq!(res.messages[0].role, "user");
        assert_eq!(res.messages[0].content, "Hi");
        assert_eq!(res.messages[0].slot, "chatHistory·user");

        // 历史为空且无预设时也不偷塞角色卡开场白或默认预设
        let empty_res = PromptBuilder::build(&card, None, &[], &cfg);
        assert!(empty_res.messages.is_empty());
    }

    #[test]
    fn fancy_regex_engine_supports_lookahead_captures_and_trim_strings() {
        let script = RegexScript {
            id: "r1".into(),
            name: "TagCleaner".into(),
            owner_assistant_id: None,
            group_id: None,
            scope: RegexScope::Global,
            // 含正向前瞻与捕获组
            find_regex: r"/<note>(.+?)</note>(?=\s|$)/gi".into(),
            replace_string: "[$1]".into(),
            trim_strings: vec!["SECRET:".into()],
            placement: vec![RegexPlacement::AiOutput],
            disabled: false,
            min_depth: Some(0),
            max_depth: Some(5),
            sort_order: 0,
        };
        let res = RegexEngine::run(
            "Hello <note>SECRET:hello world</note> end",
            &[script],
            Some(&[RegexPlacement::AiOutput]),
            Some(0),
            Some(RegexRunBudget::default()),
            Option::<fn(&str) -> String>::None,
        );
        assert_eq!(res.text, "Hello [hello world] end");
        assert!(res.applied[0].ok);
    }

    #[test]
    fn compression_planner_respects_four_gates_and_post_summary_staleness() {
        let mut chain = vec![
            make_msg("u1", ChatRole::User, &"长内容测试".repeat(80), 100),
            make_msg("a1", ChatRole::Assistant, &"回复内容测试".repeat(80), 200),
            make_msg("u2", ChatRole::User, &"第二轮提问".repeat(80), 300),
            make_msg("a2", ChatRole::Assistant, &"第二轮回答".repeat(80), 400),
            make_msg("u3", ChatRole::User, "最新一句", 500),
        ];
        // 给 a1 挂上真实 usage
        chain[1].last_usage = Some(json!({ "promptTokens": 1200, "completionTokens": 300 }));

        let cfg = CompressConfig {
            model_id: "m-summary".into(),
            window_tokens: 2000,
            trigger_percent: 50,
            keep_percent: 30,
            ratio: 4,
        };
        let budget = CompressionBudget::history_tokens(&chain, "");
        assert!(budget > 1000);

        let decision = CompressionPlanner::decide(
            &chain,
            &cfg,
            CompressTrigger::Auto,
            budget,
            &HashSet::new(),
        );
        match decision {
            CompressDecision::Compress(plan) => {
                assert!(!plan.folded_messages.is_empty());
                assert!(plan.target_tokens < CompressionBudget::estimate_messages_tokens(&plan.folded_messages));
            }
            other => panic!("expected Compress, got {other:?}"),
        }

        // 若头部插入较新的摘要行（created_at=600），早于摘要的旧消息 usage 应被判为过时
        let summary = ChatMessage {
            id: "sum-1".into(),
            role: ChatRole::Assistant,
            parts: vec![ChatMessagePart::Summary {
                content: "精简摘要".into(),
                folded_from_id: "u1".into(),
                folded_to_id: "a1".into(),
                created_at: 600,
            }],
            ..make_msg("sum-1", ChatRole::Assistant, "", 600)
        };
        let post_chain = vec![summary, chain[1].clone(), chain[4].clone()];
        assert!(CompressionBudget::is_usage_stale_after_summary(
            &post_chain,
            &post_chain[1]
        ));
    }

    #[test]
    fn context_window_defaults_to_162k_when_unset_and_respects_real_model_window_without_clamping() {
        assert_eq!(DEFAULT_CONTEXT_WINDOW_TOKENS, 162_000);
        assert_eq!(resolve_context_window(0), 162_000);
        assert_eq!(resolve_context_window(-1), 162_000);
        assert_eq!(resolve_context_window(64_000), 64_000);
        assert_eq!(resolve_context_window(200_000), 200_000);
        assert_eq!(resolve_context_window(1_000_000), 1_000_000);
        assert_eq!(effective_context_window(0), 0);
        assert_eq!(effective_context_window(1_000_000), 1_000_000);

        let chain: Vec<ChatMessage> = (0..10)
            .map(|i| {
                let role = if i % 2 == 0 { ChatRole::User } else { ChatRole::Assistant };
                make_msg(&format!("m{i}"), role, &"字".repeat(400), (i as i64 + 1) * 100)
            })
            .collect();
        let cfg = CompressConfig {
            model_id: "m-1m".into(),
            window_tokens: 1_000_000,
            trigger_percent: 75,
            keep_percent: 20,
            ratio: 4,
        };
        // 反例：配置了 1M 真实窗口时，绝不能在旧 162K×75%=121_501 处被误压；须按 1M×75%=750_000 动态触发
        assert!(matches!(
            CompressionPlanner::decide(&chain, &cfg, CompressTrigger::Auto, 121_501, &HashSet::new()),
            CompressDecision::Skip(SkipReason::BelowThreshold)
        ));
        assert!(matches!(
            CompressionPlanner::decide(&chain, &cfg, CompressTrigger::Auto, 750_000, &HashSet::new()),
            CompressDecision::Skip(SkipReason::BelowThreshold)
        ));
        // 正例：越过真实窗口 75% (750_001) 才触发摘要
        assert!(matches!(
            CompressionPlanner::decide(&chain, &cfg, CompressTrigger::Auto, 750_001, &HashSet::new()),
            CompressDecision::Compress(_)
        ));
    }

    #[test]
    fn preset_expander_fail_safe_preserves_history_when_chat_history_missing_or_disabled() {
        let history = vec![
            ChatHistoryLine {
                role: "user".into(),
                content: "第一句提问".into(),
                ..ChatHistoryLine::default()
            },
            ChatHistoryLine {
                role: "assistant".into(),
                content: "第一句回答".into(),
                ..ChatHistoryLine::default()
            },
            ChatHistoryLine {
                role: "user".into(),
                content: "最新用户消息".into(),
                ..ChatHistoryLine::default()
            },
        ];

        // 反例 1：预设完全遗漏 chatHistory 槽位，仍必须兜底保留全部历史与深度注入，绝不静默吞掉用户消息
        let entries_missing = vec![
            PresetEntry {
                entry_index: 0,
                identifier: "main".into(),
                name: "主指令".into(),
                enabled: true,
                role: "system".into(),
                content: "保持简洁".into(),
                injection_position: None,
                injection_depth: None,
                injection_order: None,
                system_prompt: true,
                marker: false,
                forbid_overrides: false,
                mounted: true,
            },
            PresetEntry {
                entry_index: 1,
                identifier: "depth_hint".into(),
                name: "深度提醒".into(),
                enabled: true,
                role: "system".into(),
                content: "深插提示".into(),
                injection_position: Some(1),
                injection_depth: Some(1),
                injection_order: Some(10),
                system_prompt: false,
                marker: false,
                forbid_overrides: false,
                mounted: true,
            },
        ];
        let expanded = PresetExpander::expand(&entries_missing, &history, true);
        let roles_and_contents: Vec<(&str, &str)> = expanded
            .msgs
            .iter()
            .map(|m| (m.role.as_str(), m.content.as_str()))
            .collect();
        assert_eq!(
            roles_and_contents,
            vec![
                ("system", "保持简洁"),
                ("user", "第一句提问"),
                ("assistant", "第一句回答"),
                ("system", "深插提示"),
                ("user", "最新用户消息"),
            ]
        );
        assert!(expanded
            .trace
            .iter()
            .any(|t| t.identifier == "chatHistory" && t.result.starts_with("兜底展开·user")));

        // 反例 2：chatHistory 槽位被停用时同样兜底保留历史
        let entries_disabled = vec![
            entries_missing[0].clone(),
            PresetEntry {
                entry_index: 1,
                identifier: "chatHistory".into(),
                name: "对话历史".into(),
                enabled: false,
                role: "system".into(),
                content: String::new(),
                injection_position: None,
                injection_depth: None,
                injection_order: None,
                system_prompt: true,
                marker: true,
                forbid_overrides: false,
                mounted: true,
            },
        ];
        let disabled_expanded = PresetExpander::expand(&entries_disabled, &history, true);
        assert_eq!(
            disabled_expanded
                .msgs
                .iter()
                .filter(|m| m.slot.starts_with("chatHistory·"))
                .count(),
            3
        );

        // 边界：历史本身为空时不产生幽灵消息
        let empty_expanded = PresetExpander::expand(&entries_missing[..1], &[], true);
        assert_eq!(empty_expanded.msgs.len(), 1);
        assert_eq!(empty_expanded.msgs[0].slot, "main");
    }

    #[test]
    fn preset_expander_with_explicit_chat_history_injects_at_exact_marker_position() {
        let entries = vec![
            PresetEntry {
                entry_index: 0,
                identifier: "main".into(),
                name: "主指令".into(),
                enabled: true,
                role: "system".into(),
                content: "前置指令".into(),
                injection_position: None,
                injection_depth: None,
                injection_order: None,
                system_prompt: true,
                marker: false,
                forbid_overrides: false,
                mounted: true,
            },
            PresetEntry {
                entry_index: 1,
                identifier: "chatHistory".into(),
                name: "对话历史".into(),
                enabled: true,
                role: "system".into(),
                content: String::new(),
                injection_position: None,
                injection_depth: None,
                injection_order: None,
                system_prompt: true,
                marker: true,
                forbid_overrides: false,
                mounted: true,
            },
            PresetEntry {
                entry_index: 2,
                identifier: "jailbreak".into(),
                name: "后置指令".into(),
                enabled: true,
                role: "system".into(),
                content: "后置尾注".into(),
                injection_position: None,
                injection_depth: None,
                injection_order: None,
                system_prompt: true,
                marker: false,
                forbid_overrides: false,
                mounted: true,
            },
        ];
        let history = vec![ChatHistoryLine {
            role: "user".into(),
            content: "你好".into(),
            ..ChatHistoryLine::default()
        }];
        let res = PresetExpander::expand(&entries, &history, true);
        assert_eq!(
            res.msgs.iter().map(|m| m.content.as_str()).collect::<Vec<_>>(),
            vec!["前置指令", "你好", "后置尾注"]
        );
        assert!(res
            .trace
            .iter()
            .any(|t| t.identifier == "chatHistory" && t.result == "展开·user 2字符"));
    }

    #[test]
    fn compression_budget_and_preview_text_completely_ignore_native_state() {
        let base_msg = make_msg("a1", ChatRole::Assistant, "你好世界", 100);
        let mut with_native = base_msg.clone();
        with_native.parts.push(ChatMessagePart::NativeState {
            protocol: "openai_responses".into(),
            origin_provider_id: "2:p1@https://api.openai.com/v1".into(),
            origin_model_id: "gpt-5.4".into(),
            payload: json!({
                "type": "reasoning",
                "encrypted_content": "z".repeat(40_000)
            }),
            block_order: Some(vec!["native".into(), "text".into()]),
        });

        assert_eq!(
            CompressionBudget::estimate_messages_tokens(std::slice::from_ref(&with_native)),
            CompressionBudget::estimate_messages_tokens(std::slice::from_ref(&base_msg))
        );
        assert_eq!(ChatMessagePart::preview_text(&with_native.parts), "你好世界");

        let only_native = ChatMessage {
            parts: vec![with_native.parts.pop().unwrap()],
            ..make_msg("a2", ChatRole::Assistant, "", 200)
        };
        assert_eq!(
            CompressionBudget::estimate_messages_tokens(std::slice::from_ref(&only_native)),
            compression::PER_MESSAGE_OVERHEAD_TOKENS
        );
        assert_eq!(ChatMessagePart::preview_text(&only_native.parts), "");
    }
}
