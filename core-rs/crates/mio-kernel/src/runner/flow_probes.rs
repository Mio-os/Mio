//! 中央上下文总线（Central Context Bus）左侧数据源探针：
//! 在组装提示词时把预设/角色卡、历史消息、长期记忆、技能目录与工具声明以独立端口脉冲注入 `prompt`，
//! 供可观测性拓扑实时呈现左侧数据源卡片 → 中央总线针脚连线。

use mio_llm::ToolDefinition;
use mio_model::{flow_modules, flow_phase, flow_ports, TavernPreset};
use mio_prompt::{ChatHistoryLine, PipelineCard};
use mio_session::{FlowMeta, FlowTelemetryHub};

pub(super) struct ContextProbeInput<'a> {
    pub session_id: &'a str,
    pub parent_session_id: Option<&'a str>,
    pub run_id: &'a str,
    pub card: &'a PipelineCard,
    pub preset: Option<&'a TavernPreset>,
    pub history: &'a [ChatHistoryLine],
    pub memory_bytes: i64,
    pub memory_count: i64,
    pub skill_catalog_bytes: i64,
    pub active_tools: &'a [ToolDefinition],
}

/// 发射左侧各上下文数据源汇聚至中央 `prompt` 总线的端口脉冲。
pub(super) fn emit_context_source_probes(flow: &FlowTelemetryHub, input: &ContextProbeInput<'_>) {
    // 1. 预设与角色卡（storage:preset -> prompt:bus.preset）
    let mut preset_bytes: i64 = (input.card.name.len()
        + input.card.description.len()
        + input.card.personality.len()
        + input.card.scenario.len()
        + input.card.first_mes.len()
        + input.card.mes_example.len()) as i64;
    let mut preset_entries: i64 = 0;
    let mut preset_name = "默认预设";
    if let Some(p) = input.preset {
        if !p.name.trim().is_empty() {
            preset_name = p.name.trim();
        }
        for entry in &p.entries {
            if entry.mounted && entry.enabled && !entry.marker {
                preset_entries += 1;
                preset_bytes += entry.content.len() as i64;
            }
        }
    }
    if preset_bytes > 0 || preset_entries > 0 {
        flow.emit_meta(
            flow_modules::STORAGE,
            flow_modules::PROMPT,
            format!("挂载预设 · {preset_name}"),
            flow_phase::OK,
            FlowMeta {
                session_id: Some(input.session_id),
                parent_session_id: input.parent_session_id,
                run_id: Some(input.run_id),
                from_port: Some(flow_ports::STORAGE_PRESET),
                to_port: Some(flow_ports::BUS_PRESET),
                sub_target: Some("context.preset"),
                bytes: Some(preset_bytes),
                count: Some(preset_entries.max(1)),
                duration_ms: Some(0),
                detail: Some(preset_name),
            },
        );
    }

    // 2. 会话历史链（storage:history -> prompt:bus.history）
    if !input.history.is_empty() {
        let hist_bytes: i64 = input.history.iter().map(|h| h.content.len() as i64).sum();
        let hist_count = input.history.len() as i64;
        flow.emit_meta(
            flow_modules::STORAGE,
            flow_modules::PROMPT,
            format!("加载历史 · {hist_count} 条"),
            flow_phase::OK,
            FlowMeta {
                session_id: Some(input.session_id),
                parent_session_id: input.parent_session_id,
                run_id: Some(input.run_id),
                from_port: Some(flow_ports::STORAGE_HISTORY),
                to_port: Some(flow_ports::BUS_HISTORY),
                sub_target: Some("context.history"),
                bytes: Some(hist_bytes),
                count: Some(hist_count),
                duration_ms: Some(0),
                detail: None,
            },
        );
    }

    // 3. 长期记忆召回（memory:recall -> prompt:bus.memory）
    if input.memory_bytes > 0 {
        flow.emit_meta(
            flow_modules::MEMORY,
            flow_modules::PROMPT,
            "长期记忆召回注入",
            flow_phase::OK,
            FlowMeta {
                session_id: Some(input.session_id),
                parent_session_id: input.parent_session_id,
                run_id: Some(input.run_id),
                from_port: Some(flow_ports::MEMORY_RECALL),
                to_port: Some(flow_ports::BUS_MEMORY),
                sub_target: Some("context.memory"),
                bytes: Some(input.memory_bytes),
                count: (input.memory_count > 0).then_some(input.memory_count),
                duration_ms: Some(0),
                detail: None,
            },
        );
    }

    // 4. 技能目录（storage:skills -> prompt:bus.skills）
    if input.skill_catalog_bytes > 0 {
        flow.emit_meta(
            flow_modules::STORAGE,
            flow_modules::PROMPT,
            "挂载技能目录",
            flow_phase::OK,
            FlowMeta {
                session_id: Some(input.session_id),
                parent_session_id: input.parent_session_id,
                run_id: Some(input.run_id),
                from_port: Some(flow_ports::STORAGE_SKILLS),
                to_port: Some(flow_ports::BUS_SKILLS),
                sub_target: Some("context.skills"),
                bytes: Some(input.skill_catalog_bytes),
                count: None,
                duration_ms: Some(0),
                detail: None,
            },
        );
    }

    // 5. 活跃工具声明表（tools:catalog -> prompt:bus.tools）
    if !input.active_tools.is_empty() {
        let tool_count = input.active_tools.len() as i64;
        let schema_bytes: i64 = input
            .active_tools
            .iter()
            .map(|t| {
                (t.name.len()
                    + t.description.len()
                    + serde_json::to_string(&t.input_schema)
                        .map(|s| s.len())
                        .unwrap_or(0)) as i64
            })
            .sum();
        flow.emit_meta(
            flow_modules::TOOLS,
            flow_modules::PROMPT,
            format!("挂载 {tool_count} 项工具声明"),
            flow_phase::OK,
            FlowMeta {
                session_id: Some(input.session_id),
                parent_session_id: input.parent_session_id,
                run_id: Some(input.run_id),
                from_port: Some(flow_ports::TOOLS_CATALOG),
                to_port: Some(flow_ports::BUS_TOOLS),
                sub_target: Some("context.tools"),
                bytes: Some(schema_bytes),
                count: Some(tool_count),
                duration_ms: Some(0),
                detail: None,
            },
        );
    }
}
