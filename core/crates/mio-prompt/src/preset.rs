use crate::builtin_presets::{
    ENTRY_GEN_UI, ENTRY_GEN_UI_NAME, ENTRY_PLUGIN_DEV, ENTRY_PLUGIN_DEV_NAME, GEN_UI_TEXT,
    PLUGIN_DEV_TEXT,
};
use mio_llm::{BlockKind, NativeBlock, PromptImage, PromptVideo, ToolCall};
use mio_model::{PresetEntry, TavernPreset};
use std::collections::{HashMap, HashSet};

pub const DEFAULT_PRESET_ID: &str = "00000000-0000-0000-0000-000000000000";
pub const DEFAULT_PRESET_NAME: &str = "默认预设";
pub const SLOT_CHAT_HISTORY: &str = "chatHistory";
pub const INJECTION_IN_CHAT: i32 = 1;

pub const ENTRY_USER_PROFILE: &str = "userProfile";
pub const ENTRY_LONG_TERM_MEMORY: &str = "longTermMemory";
pub const ENTRY_RUNTIME_CONTEXT: &str = "runtimeContext";

const DEFAULT_ORDER: &[&str] = &[
    "main",
    "personaDescription",
    "charDescription",
    "charPersonality",
    "scenario",
    ENTRY_USER_PROFILE,
    ENTRY_LONG_TERM_MEMORY,
    ENTRY_RUNTIME_CONTEXT,
    "dialogueExamples",
    SLOT_CHAT_HISTORY,
    "jailbreak",
    ENTRY_GEN_UI,
    ENTRY_PLUGIN_DEV,
];

/// 默认预设工厂（1:1 对齐 JVM `DefaultPresetFactory`，零世界书、全显式 KV-Cache 友好排布）。
pub struct DefaultPresetFactory;

impl DefaultPresetFactory {
    pub fn create_minimal() -> TavernPreset {
        let entries = DEFAULT_ORDER
            .iter()
            .enumerate()
            .map(|(idx, &id)| PresetEntry {
                entry_index: idx as i32,
                identifier: id.to_string(),
                name: default_name_of(id).to_string(),
                enabled: id != ENTRY_GEN_UI && id != ENTRY_PLUGIN_DEV,
                role: "system".to_string(),
                content: default_content_of(id).to_string(),
                injection_position: None,
                injection_depth: None,
                injection_order: None,
                system_prompt: true,
                marker: id == SLOT_CHAT_HISTORY,
                forbid_overrides: false,
                mounted: true,
            })
            .collect();
        TavernPreset {
            id: DEFAULT_PRESET_ID.to_string(),
            name: DEFAULT_PRESET_NAME.to_string(),
            squash_system_messages: false,
            entries,
        }
    }
}

fn default_content_of(identifier: &str) -> &'static str {
    match identifier {
        "charDescription" => "{{description}}",
        "charPersonality" => "{{personality}}",
        "scenario" => "{{scenario}}",
        "personaDescription" => "{{persona}}",
        "dialogueExamples" => "{{mesExamplesRaw}}",
        ENTRY_USER_PROFILE => "{{profile_global}}\n\n{{profile_workspace}}",
        ENTRY_LONG_TERM_MEMORY => "{{memory_global}}\n\n{{memory_workspace}}",
        ENTRY_RUNTIME_CONTEXT => "{{executionEnvironment}}\n\n{{project_instructions}}\n\n{{skill}}",
        ENTRY_GEN_UI => GEN_UI_TEXT,
        ENTRY_PLUGIN_DEV => PLUGIN_DEV_TEXT,
        _ => "",
    }
}

fn default_name_of(identifier: &str) -> &str {
    match identifier {
        "main" => "Main Prompt",
        "dialogueExamples" => "Chat Examples",
        "jailbreak" => "Post-History Instructions",
        SLOT_CHAT_HISTORY => "Chat History",
        "charDescription" => "Char Description",
        "charPersonality" => "Char Personality",
        "scenario" => "Scenario",
        "personaDescription" => "Persona Description",
        ENTRY_USER_PROFILE => "用户画像",
        ENTRY_LONG_TERM_MEMORY => "长期记忆",
        ENTRY_RUNTIME_CONTEXT => "运行上下文",
        ENTRY_GEN_UI => ENTRY_GEN_UI_NAME,
        ENTRY_PLUGIN_DEV => ENTRY_PLUGIN_DEV_NAME,
        other => other,
    }
}

#[derive(Debug, Clone, Default)]
pub struct ChatHistoryLine {
    pub role: String,
    pub content: String,
    pub reasoning: String,
    pub images: Vec<PromptImage>,
    pub videos: Vec<PromptVideo>,
    pub tool_calls: Vec<ToolCall>,
    pub tool_call_id: Option<String>,
    pub tool_name: Option<String>,
    pub native_blocks: Vec<NativeBlock>,
    pub block_order: Vec<BlockKind>,
}

#[derive(Debug, Clone, Default)]
pub struct PresetMsg {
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

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PresetTrace {
    pub idx: i32,
    pub identifier: String,
    pub result: String,
}

#[derive(Debug, Clone)]
pub struct ExpansionResult {
    pub msgs: Vec<PresetMsg>,
    pub trace: Vec<PresetTrace>,
}

/// 预设展开器（对齐 `PresetExpander.kt`）：
/// - `chatHistory` 为唯一结构性占位槽；
/// - `injection_position == 1` 且带 `injection_depth` 的普通条目按深度插入聊天历史中（按 `injection_order` + `entry_index` 排序）。
pub struct PresetExpander;

impl PresetExpander {
    pub const SKIP_DISABLED: &'static str = "跳过·预设未启用";
    pub const SKIP_EMPTY: &'static str = "跳过·空内容";

    pub fn expand(
        entries: &[PresetEntry],
        history: &[ChatHistoryLine],
        only_enabled: bool,
    ) -> ExpansionResult {
        let mut msgs = Vec::new();
        let mut trace = Vec::new();

        let mut depth_injections: Vec<&PresetEntry> = entries
            .iter()
            .filter(|e| {
                (!only_enabled || e.enabled)
                    && !e.marker
                    && e.identifier != SLOT_CHAT_HISTORY
                    && e.injection_position == Some(INJECTION_IN_CHAT)
                    && e.injection_depth.is_some()
                    && !e.content.trim().is_empty()
            })
            .collect();
        depth_injections.sort_by_key(|e| (e.injection_order.unwrap_or(i32::MAX), e.entry_index));

        let depth_ids: HashSet<&str> = depth_injections
            .iter()
            .map(|e| e.identifier.as_str())
            .collect();

        let mut history_injected = false;

        for e in entries {
            if only_enabled && !e.enabled {
                trace.push(PresetTrace {
                    idx: e.entry_index,
                    identifier: e.identifier.clone(),
                    result: Self::SKIP_DISABLED.to_string(),
                });
                continue;
            }
            if e.identifier == SLOT_CHAT_HISTORY {
                inject_history(e, history, &depth_injections, &mut msgs, &mut trace, false);
                history_injected = true;
                continue;
            }
            if depth_ids.contains(e.identifier.as_str()) {
                continue;
            }
            if e.marker || e.content.trim().is_empty() {
                trace.push(PresetTrace {
                    idx: e.entry_index,
                    identifier: e.identifier.clone(),
                    result: Self::SKIP_EMPTY.to_string(),
                });
                continue;
            }
            msgs.push(PresetMsg {
                role: e.role.clone(),
                content: e.content.clone(),
                slot: e.identifier.clone(),
                ..PresetMsg::default()
            });
            trace.push(PresetTrace {
                idx: e.entry_index,
                identifier: e.identifier.clone(),
                result: format!("OK role={} {}字符", e.role, e.content.chars().count()),
            });
        }

        // 兜底防丢：若预设缺失、未挂载或停用了 chatHistory 占位槽且历史非空，末尾自动补注历史，绝不静默丢弃用户消息。
        if !history_injected && !history.is_empty() {
            let fallback_slot = PresetEntry {
                entry_index: entries.len() as i32,
                identifier: SLOT_CHAT_HISTORY.to_string(),
                name: default_name_of(SLOT_CHAT_HISTORY).to_string(),
                enabled: true,
                role: "system".to_string(),
                content: String::new(),
                injection_position: None,
                injection_depth: None,
                injection_order: None,
                system_prompt: true,
                marker: true,
                forbid_overrides: false,
                mounted: true,
            };
            inject_history(
                &fallback_slot,
                history,
                &depth_injections,
                &mut msgs,
                &mut trace,
                true,
            );
        }

        ExpansionResult { msgs, trace }
    }
}

fn inject_history(
    slot_entry: &PresetEntry,
    history: &[ChatHistoryLine],
    depth_entries: &[&PresetEntry],
    msgs: &mut Vec<PresetMsg>,
    trace: &mut Vec<PresetTrace>,
    is_fallback: bool,
) {
    let mut at: HashMap<usize, Vec<&PresetEntry>> = HashMap::new();
    for d in depth_entries {
        let depth = d.injection_depth.unwrap_or(0).max(0) as usize;
        let pos = history.len().saturating_sub(depth);
        at.entry(pos).or_default().push(*d);
    }

    let verb = if is_fallback { "兜底展开" } else { "展开" };

    for k in 0..=history.len() {
        if let Some(list) = at.get(&k) {
            for d in list {
                let depth = d.injection_depth.unwrap_or(0).max(0);
                msgs.push(PresetMsg {
                    role: d.role.clone(),
                    content: d.content.clone(),
                    slot: format!("{}·d{depth}", d.identifier),
                    ..PresetMsg::default()
                });
                trace.push(PresetTrace {
                    idx: d.entry_index,
                    identifier: d.identifier.clone(),
                    result: format!("深度注入 d{depth}@{k} {}字符", d.content.chars().count()),
                });
            }
        }
        if k < history.len() {
            let h = &history[k];
            msgs.push(PresetMsg {
                role: h.role.clone(),
                content: h.content.clone(),
                slot: format!("chatHistory·{}", h.role),
                reasoning: h.reasoning.clone(),
                images: h.images.clone(),
                videos: h.videos.clone(),
                tool_calls: h.tool_calls.clone(),
                tool_call_id: h.tool_call_id.clone(),
                tool_name: h.tool_name.clone(),
                native_blocks: h.native_blocks.clone(),
                block_order: h.block_order.clone(),
            });
            trace.push(PresetTrace {
                idx: slot_entry.entry_index,
                identifier: slot_entry.identifier.clone(),
                result: format!("{verb}·{} {}字符", h.role, h.content.chars().count()),
            });
        }
    }
}
