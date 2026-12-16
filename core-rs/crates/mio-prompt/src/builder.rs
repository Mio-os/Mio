use crate::compression::ChainWindow;
use crate::macro_engine::{MacroChatMessage, MacroContext, MacroEngine};
use crate::preset::{ChatHistoryLine, DefaultPresetFactory, PresetExpander, PresetTrace};
use mio_llm::{NativeBlock, PromptImage, PromptMessage, PromptVideo, ToolCall};
use mio_model::{Assistant, ChatMessage, ChatMessagePart, ChatRole, ProviderType, TavernPreset};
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
                ..PromptMessage::default()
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

    /// 把 `mio-db` 聊天时间线转换为 `ChatHistoryLine`：
    /// 原生回放历史 `Tool` 调用与配对 `role: tool` 结果、保留 `Thinking.signature` 专有块及 `A2ui` 卡片摘要。
    pub fn history_from_timeline(
        chain: &[ChatMessage],
        thinking_passback: bool,
    ) -> Vec<ChatHistoryLine> {
        let window = ChainWindow::prompt_window(chain);
        let mut out: Vec<ChatHistoryLine> = Vec::with_capacity(window.len());
        for msg in window {
            if msg.role == ChatRole::User {
                let mut texts: Vec<String> = Vec::new();
                let mut images = Vec::new();
                let mut videos = Vec::new();
                for part in &msg.parts {
                    match part {
                        ChatMessagePart::Text { content } => texts.push(content.clone()),
                        ChatMessagePart::Summary { content, .. } => texts.push(content.clone()),
                        ChatMessagePart::Image { url } => images.push(PromptImage {
                            url: url.clone(),
                            mime_type: None,
                            base64_data: None,
                        }),
                        ChatMessagePart::Document { url, file_name }
                            if file_name.to_ascii_lowercase().ends_with(".mp4")
                                || url.to_ascii_lowercase().ends_with(".mp4") =>
                        {
                            videos.push(PromptVideo {
                                url: url.clone(),
                                mime: "video/mp4".to_string(),
                            });
                        }
                        ChatMessagePart::Document { url, file_name } => {
                            texts.push(render_document_part_for_prompt(url, file_name));
                        }
                        _ => {}
                    }
                }
                out.push(ChatHistoryLine {
                    role: "user".to_string(),
                    content: texts.join("\n"),
                    images,
                    videos,
                    ..ChatHistoryLine::default()
                });
                continue;
            }

            // Assistant 消息：按分段顺序原生回放 Thinking(+signature)、Text、Tool(assistant tool_calls + role:tool 结果)、A2ui
            let mut seg_texts: Vec<String> = Vec::new();
            let mut seg_reasoning = String::new();
            let mut seg_native: Vec<NativeBlock> = Vec::new();
            let mut seg_images: Vec<PromptImage> = Vec::new();
            let mut seg_videos: Vec<PromptVideo> = Vec::new();
            let mut pending_calls: Vec<ToolCall> = Vec::new();
            let mut pending_results: Vec<(String, String, String)> = Vec::new();
            let mut tool_seq = 0usize;

            let flush_tool_batch = |out: &mut Vec<ChatHistoryLine>,
                                    seg_texts: &mut Vec<String>,
                                    seg_reasoning: &mut String,
                                    seg_native: &mut Vec<NativeBlock>,
                                    seg_images: &mut Vec<PromptImage>,
                                    seg_videos: &mut Vec<PromptVideo>,
                                    pending_calls: &mut Vec<ToolCall>,
                                    pending_results: &mut Vec<(String, String, String)>| {
                if pending_calls.is_empty() {
                    return;
                }
                out.push(ChatHistoryLine {
                    role: "assistant".to_string(),
                    content: std::mem::take(seg_texts).join("\n"),
                    reasoning: std::mem::take(seg_reasoning),
                    images: std::mem::take(seg_images),
                    videos: std::mem::take(seg_videos),
                    tool_calls: std::mem::take(pending_calls),
                    native_blocks: std::mem::take(seg_native),
                    ..ChatHistoryLine::default()
                });
                for (cid, tname, res_text) in std::mem::take(pending_results) {
                    out.push(ChatHistoryLine {
                        role: "tool".to_string(),
                        content: res_text,
                        tool_call_id: Some(cid),
                        tool_name: Some(tname),
                        ..ChatHistoryLine::default()
                    });
                }
            };

            for part in &msg.parts {
                match part {
                    ChatMessagePart::Tool {
                        name,
                        arguments,
                        content,
                        tool_call_id,
                        ..
                    } => {
                        tool_seq += 1;
                        let cid = tool_call_id
                            .as_deref()
                            .map(str::trim)
                            .filter(|s| !s.is_empty())
                            .map(ToOwned::to_owned)
                            .unwrap_or_else(|| format!("hist_{}_{}", msg.id, tool_seq));
                        let args_map = serde_json::from_str::<serde_json::Value>(arguments)
                            .ok()
                            .and_then(|v| v.as_object().cloned())
                            .unwrap_or_default();
                        pending_calls.push(ToolCall {
                            id: cid.clone(),
                            name: name.clone(),
                            arguments: args_map,
                            thought_signature: None,
                        });
                        pending_results.push((cid, name.clone(), content.clone()));
                    }
                    other => {
                        if !pending_calls.is_empty() {
                            flush_tool_batch(
                                &mut out,
                                &mut seg_texts,
                                &mut seg_reasoning,
                                &mut seg_native,
                                &mut seg_images,
                                &mut seg_videos,
                                &mut pending_calls,
                                &mut pending_results,
                            );
                        }
                        match other {
                            ChatMessagePart::Text { content } => seg_texts.push(content.clone()),
                            ChatMessagePart::Summary { content, .. } => {
                                seg_texts.push(content.clone());
                            }
                            ChatMessagePart::Thinking {
                                content, signature, ..
                            } if thinking_passback => {
                                if !seg_reasoning.is_empty() {
                                    seg_reasoning.push('\n');
                                }
                                seg_reasoning.push_str(content);
                                if let Some(sig) =
                                    signature.as_deref().map(str::trim).filter(|s| !s.is_empty())
                                {
                                    let mut payload = serde_json::Map::new();
                                    payload.insert(
                                        "type".to_string(),
                                        serde_json::Value::String("thinking".to_string()),
                                    );
                                    payload.insert(
                                        "thinking".to_string(),
                                        serde_json::Value::String(content.clone()),
                                    );
                                    payload.insert(
                                        "signature".to_string(),
                                        serde_json::Value::String(sig.to_string()),
                                    );
                                    seg_native.push(NativeBlock {
                                        protocol: ProviderType::Claude,
                                        payload,
                                    });
                                }
                            }
                            ChatMessagePart::Image { url } => seg_images.push(PromptImage {
                                url: url.clone(),
                                mime_type: None,
                                base64_data: None,
                            }),
                            ChatMessagePart::Document { url, file_name }
                                if file_name.to_ascii_lowercase().ends_with(".mp4")
                                    || url.to_ascii_lowercase().ends_with(".mp4") =>
                            {
                                seg_videos.push(PromptVideo {
                                    url: url.clone(),
                                    mime: "video/mp4".to_string(),
                                });
                            }
                            ChatMessagePart::Document { url, file_name } => {
                                seg_texts.push(render_document_part_for_prompt(url, file_name));
                            }
                            ChatMessagePart::Deliverable {
                                description, path, ..
                            } => {
                                seg_texts.push(format!("[交付文件: {description} ({path})]"));
                            }
                            ChatMessagePart::A2ui { raw } => {
                                let preview: String = raw.trim().chars().take(400).collect();
                                if !preview.is_empty() {
                                    seg_texts.push(format!("[交互卡片 A2UI: {preview}]"));
                                }
                            }
                            _ => {}
                        }
                    }
                }
            }

            if !pending_calls.is_empty() {
                flush_tool_batch(
                    &mut out,
                    &mut seg_texts,
                    &mut seg_reasoning,
                    &mut seg_native,
                    &mut seg_images,
                    &mut seg_videos,
                    &mut pending_calls,
                    &mut pending_results,
                );
            }
            if !seg_texts.is_empty()
                || !seg_reasoning.is_empty()
                || !seg_native.is_empty()
                || !seg_images.is_empty()
                || !seg_videos.is_empty()
                || out.last().is_none_or(|m| m.role != "tool")
            {
                out.push(ChatHistoryLine {
                    role: "assistant".to_string(),
                    content: seg_texts.join("\n"),
                    reasoning: seg_reasoning,
                    images: seg_images,
                    videos: seg_videos,
                    native_blocks: seg_native,
                    ..ChatHistoryLine::default()
                });
            }
        }
        out
    }
}

fn render_document_part_for_prompt(url: &str, file_name: &str) -> String {
    const MAX_DOC_CHARS: usize = 12_000;
    let local_str = mio_llm::util::strip_file_uri(url);
    let path = std::path::Path::new(&local_str);
    if path.is_file() {
        if let Ok(bytes) = std::fs::read(path) {
            if let Ok(text) = std::str::from_utf8(&bytes) {
                let trimmed = text.trim();
                if !trimmed.is_empty() {
                    let count = trimmed.chars().count();
                    let body: String = trimmed.chars().take(MAX_DOC_CHARS).collect();
                    let suffix = if count > MAX_DOC_CHARS {
                        "\n...(文档较长已截断，完整内容可用工作区文件工具读取)"
                    } else {
                        ""
                    };
                    return format!(
                        "<attached_document name=\"{file_name}\" path=\"{local_str}\">\n{body}{suffix}\n</attached_document>"
                    );
                }
            }
        }
    }
    format!("[附件文档: {file_name} (路径: {local_str})]")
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
