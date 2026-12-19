use crate::history::{
    history_from_timeline, history_from_timeline_for_target, HistoryReplayContext,
};
use crate::macro_engine::{MacroChatMessage, MacroContext, MacroEngine};
use crate::preset::{ChatHistoryLine, DefaultPresetFactory, PresetExpander, PresetTrace};
use mio_llm::{BlockKind, NativeBlock, PromptImage, PromptMessage, PromptVideo, ToolCall};
use mio_model::{Assistant, ChatMessage, TavernPreset};
use regex::Regex;
use std::collections::{BTreeMap, BTreeSet};
use std::sync::LazyLock;

static EXCESS_BLANK_LINES: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"\n{3,}").unwrap());
const SQUASH_EXCLUDE: &[&str] = &["newMainChat", "newChat", "groupNudge"];

#[derive(Debug, Clone, Default)]
pub struct PipelineCard {
    pub name: String,
    pub description: String,
    pub personality: String,
    pub scenario: String,
    pub first_mes: String,
    pub mes_example: String,
}

impl From<&Assistant> for PipelineCard {
    fn from(a: &Assistant) -> Self {
        Self {
            name: a.name.clone(),
            description: a.description.clone(),
            personality: a.personality.clone(),
            scenario: a.scenario.clone(),
            first_mes: a.first_message.clone(),
            mes_example: a.mes_examples.clone(),
        }
    }
}

#[derive(Debug, Clone)]
pub struct PipelineConfig {
    pub model: String,
    pub user_name: String,
    pub persona: String,
    pub system_prompt_override: String,
    pub preset_enabled: bool,
    pub preset_only_enabled: bool,
    pub drop_empty: bool,
    pub squash_system: bool,
    pub tool_names: BTreeSet<String>,
    pub extra_macros: BTreeMap<String, String>,
    pub chat_id: String,
    pub max_context: i32,
    pub max_response: i32,
    pub now_millis: Option<i64>,
}

impl Default for PipelineConfig {
    fn default() -> Self {
        Self {
            model: String::new(),
            user_name: "User".to_string(),
            persona: String::new(),
            system_prompt_override: String::new(),
            preset_enabled: true,
            preset_only_enabled: true,
            drop_empty: true,
            squash_system: false,
            tool_names: BTreeSet::new(),
            extra_macros: BTreeMap::new(),
            chat_id: String::new(),
            max_context: crate::DEFAULT_CONTEXT_WINDOW_TOKENS,
            max_response: 4096,
            now_millis: None,
        }
    }
}

#[derive(Debug, Clone, Default)]
pub struct PipelineMessage {
    pub role: String,
    pub content: String,
    pub slot: String,
    pub reasoning: String,
    pub images: Vec<PromptImage>,
    pub videos: Vec<PromptVideo>,
    pub tool_calls: Vec<ToolCall>,
    pub tool_call_id: Option<String>,
    pub tool_name: Option<String>,
    pub native_blocks: Vec<NativeBlock>,
    pub block_order: Vec<BlockKind>,
}

#[derive(Debug, Clone)]
pub struct PipelineResult {
    pub messages: Vec<PipelineMessage>,
    pub unresolved: Vec<String>,
    pub trace: Vec<PresetTrace>,
}

impl PipelineResult {
    pub fn to_prompt_messages(&self) -> Vec<PromptMessage> {
        self.messages
            .iter()
            .map(|m| PromptMessage {
                role: m.role.clone(),
                texts: if m.content.is_empty()
                    && (!m.images.is_empty()
                        || !m.videos.is_empty()
                        || !m.tool_calls.is_empty()
                        || !m.native_blocks.is_empty())
                {
                    Vec::new()
                } else {
                    vec![m.content.clone()]
                },
                images: m.images.clone(),
                videos: m.videos.clone(),
                tool_calls: m.tool_calls.clone(),
                tool_call_id: m.tool_call_id.clone(),
                tool_name: m.tool_name.clone(),
                reasoning: m.reasoning.clone(),
                native_blocks: m.native_blocks.clone(),
                block_order: m.block_order.clone(),
            })
            .collect()
    }
}

/// 单轨提示词编译器（1:1 对齐 `PromptBuilder.kt`）：
/// 显式预设展开 → 统一宏求值 → 空块自动折合裁剪 → 可选相邻 system 合并（零世界书、零发包侧正则）。
pub struct PromptBuilder;

impl PromptBuilder {
    pub fn build(
        card: &PipelineCard,
        preset: Option<&TavernPreset>,
        history: &[ChatHistoryLine],
        config: &PipelineConfig,
    ) -> PipelineResult {
        // 1. 构造宏上下文并先对角色卡字段过宏
        let mut engine = MacroEngine::new(MacroContext {
            char_name: card.name.clone(),
            user_name: config.user_name.clone(),
            persona: config.persona.clone(),
            model: config.model.clone(),
            max_context: config.max_context,
            max_response: config.max_response,
            chat_id: config.chat_id.clone(),
            tool_names: config.tool_names.clone(),
            extra_macros: config.extra_macros.clone(),
            now_millis: config.now_millis,
            ..MacroContext::default()
        });

        let desc = engine.apply(&card.description);
        let pers = engine.apply(&card.personality);
        let scen = engine.apply(&card.scenario);
        let mes_ex = engine.apply(&card.mes_example);
        let first_mes = engine.apply(&card.first_mes);

        engine.ctx.description = desc.clone();
        engine.ctx.personality = pers;
        engine.ctx.scenario = scen;
        engine.ctx.mes_examples_raw = mes_ex;

        // 2. 构造聊天历史（历史为空且角色卡有开场白时注入首条 assistant）
        let mut hist: Vec<ChatHistoryLine> = history.to_vec();
        if hist.is_empty() && !first_mes.trim().is_empty() {
            hist.push(ChatHistoryLine {
                role: "assistant".to_string(),
                content: first_mes,
                ..ChatHistoryLine::default()
            });
        }
        let last_user = hist
            .iter()
            .rev()
            .find(|h| h.role == "user")
            .map(|h| h.content.clone())
            .unwrap_or_default();

        engine.feed_chat(
            hist.iter()
                .map(|h| MacroChatMessage {
                    role: h.role.clone(),
                    content: h.content.clone(),
                })
                .collect(),
        );

        // 3. 显式预设展开（传 None 时回落默认预设骨架）
        let fallback_preset = DefaultPresetFactory::create_minimal();
        let active_preset = if config.preset_enabled {
            Some(preset.unwrap_or(&fallback_preset))
        } else {
            None
        };

        let (mut msgs, trace) = if let Some(active) = active_preset {
            let mut mounted: Vec<_> = active
                .entries
                .iter()
                .filter(|e| e.mounted)
                .cloned()
                .collect();
            mounted.sort_by_key(|e| e.entry_index);
            let expanded = PresetExpander::expand(&mounted, &hist, config.preset_only_enabled);
            let mapped = expanded
                .msgs
                .into_iter()
                .map(|m| PipelineMessage {
                    role: m.role,
                    content: m.content,
                    slot: m.slot,
                    reasoning: m.reasoning,
                    images: m.images,
                    videos: m.videos,
                    tool_calls: m.tool_calls,
                    tool_call_id: m.tool_call_id,
                    tool_name: m.tool_name,
                    native_blocks: m.native_blocks,
                    block_order: m.block_order,
                })
                .collect();
            (mapped, expanded.trace)
        } else {
            let mut out = Vec::with_capacity(1 + hist.len());
            out.push(PipelineMessage {
                role: "system".to_string(),
                content: desc,
                slot: "charDescription".to_string(),
                ..PipelineMessage::default()
            });
            for h in hist {
                out.push(PipelineMessage {
                    slot: format!("chatHistory·{}", h.role),
                    role: h.role,
                    content: h.content,
                    reasoning: h.reasoning,
                    images: h.images,
                    videos: h.videos,
                    tool_calls: h.tool_calls,
                    tool_call_id: h.tool_call_id,
                    tool_name: h.tool_name,
                    native_blocks: h.native_blocks,
                    block_order: h.block_order,
                });
            }
            (out, Vec::new())
        };

        // 4. 管线级系统覆盖置首
        if !config.system_prompt_override.trim().is_empty() {
            msgs.insert(
                0,
                PipelineMessage {
                    role: "system".to_string(),
                    content: config.system_prompt_override.clone(),
                    slot: "systemOverride".to_string(),
                    ..PipelineMessage::default()
                },
            );
        }

        // 5. 最终宏替换（严格跳过 `chatHistory·*` 用户/助手历史消息，彻底防范 OWASP LLM01 聊天文本宏模板注入）
        engine.ctx.input = last_user.clone();
        for m in &mut msgs {
            if m.slot.starts_with("chatHistory·") {
                continue;
            }
            let evaluated = engine.apply(&m.content);
            m.content = if !config.drop_empty {
                evaluated
            } else {
                EXCESS_BLANK_LINES
                    .replace_all(&evaluated, "\n\n")
                    .trim()
                    .to_string()
            };
        }

        // 6. 丢空（多模态/思考/工具/专有块回传行即使正文空也保留）
        if config.drop_empty {
            msgs.retain(|m| {
                !m.content.trim().is_empty()
                    || !m.reasoning.is_empty()
                    || !m.images.is_empty()
                    || !m.videos.is_empty()
                    || !m.tool_calls.is_empty()
                    || m.tool_call_id.is_some()
                    || !m.native_blocks.is_empty()
            });
        }

        // 7. 可选相邻 system/developer 合并
        let should_squash = config.squash_system
            || active_preset
                .map(|p| p.squash_system_messages)
                .unwrap_or(false);
        let final_msgs = if should_squash { squash(msgs) } else { msgs };

        let joined: String = final_msgs.iter().map(|m| m.content.as_str()).collect();
        let unresolved = MacroEngine::find_unresolved(&joined);

        PipelineResult {
            messages: final_msgs,
            unresolved,
            trace,
        }
    }

    /// 把 `mio-db` 聊天时间线转换为 `ChatHistoryLine`（默认兼容路径，委托 `history.rs`）。
    pub fn history_from_timeline(
        chain: &[ChatMessage],
        thinking_passback: bool,
    ) -> Vec<ChatHistoryLine> {
        history_from_timeline(chain, thinking_passback)
    }

    /// 带目标协议/渠道/模型精确身份校验的时间线回放（自动剥离异源 `NativeState` 与跨模型签名）。
    pub fn history_from_timeline_for_target(
        chain: &[ChatMessage],
        ctx: &HistoryReplayContext,
    ) -> Vec<ChatHistoryLine> {
        history_from_timeline_for_target(chain, ctx)
    }
}

fn squash(msgs: Vec<PipelineMessage>) -> Vec<PipelineMessage> {
    let mut out: Vec<PipelineMessage> = Vec::with_capacity(msgs.len());
    let mut can_merge_prev = false;

    for m in msgs {
        let is_instruction = m.role == "system" || m.role == "developer";
        if is_instruction && m.content.trim().is_empty() {
            continue;
        }
        let can = is_instruction && !SQUASH_EXCLUDE.contains(&m.slot.as_str());
        if can && can_merge_prev {
            if let Some(prev) = out.last_mut() {
                if prev.role == m.role {
                    prev.content.push('\n');
                    prev.content.push_str(&m.content);
                    prev.slot.push('+');
                    prev.slot.push_str(&m.slot);
                    continue;
                }
            }
        }
        can_merge_prev = can;
        out.push(m);
    }
    out
}
